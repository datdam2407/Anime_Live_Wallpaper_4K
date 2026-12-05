package com.example.ads

import android.app.Activity
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.google.android.gms.ads.MobileAds
import com.google.android.gms.ads.RequestConfiguration
import com.google.android.ump.ConsentDebugSettings
import com.google.android.ump.ConsentInformation
import com.google.android.ump.ConsentRequestParameters
import com.google.android.ump.FormError
import com.google.android.ump.UserMessagingPlatform
import com.kuroanimelivewallpapers.app.BuildConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.lang.ref.WeakReference
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Manages Google User Messaging Platform (UMP) GDPR/CCPA consent flow and gates
 * MobileAds SDK initialization + ad preloading until consent allows ad requests.
 *
 * Hardened against Activity rotation & initialization race conditions:
 * - Tracks in-flight and completed consent gathering so configuration changes never re-run
 *   redundant UMP network requests; if a request is in flight across rotation, [latestActivityRef]
 *   is updated so any required consent form attaches to the newly recreated Activity.
 * - Queues [onAdsReady] callbacks whenever [MobileAds.initialize] is already in progress
 *   (`isMobileAdsInitializeStarted == true && !isMobileAdsInitialized`) and flushes them all
 *   upon initialization completion so no caller callback is ever swallowed.
 */
class GoogleMobileAdsConsentManager(
    context: Context?,
    private val onConsentRevoked: () -> Unit = {},
) {
    internal constructor(
        onConsentRevoked: () -> Unit,
        initialCanRequestAds: Boolean = false,
    ) : this(
        context = null,
        onConsentRevoked = onConsentRevoked,
    ) {
        _canRequestAds.value = initialCanRequestAds
        if (initialCanRequestAds) {
            isMobileAdsInitializeStarted.set(true)
            isMobileAdsInitialized.set(true)
        }
    }

    private val appContext: Context? = context?.applicationContext

    companion object {
        private const val TAG = "AdsConsentManager"
    }

    private val consentInformation: ConsentInformation by lazy {
        UserMessagingPlatform.getConsentInformation(requireNotNull(appContext))
    }
    private val mainHandler: Handler by lazy { Handler(Looper.getMainLooper()) }
    private val initScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val callbackLock = Any()
    private val pendingAdsReadyCallbacks = mutableListOf<() -> Unit>()
    private val pendingConsentCompleteCallbacks = mutableListOf<(FormError?) -> Unit>()

    private val isMobileAdsInitializeStarted = AtomicBoolean(false)
    private val isMobileAdsInitialized = AtomicBoolean(false)
    private val isConsentGatheringInFlight = AtomicBoolean(false)
    private val hasCompletedConsentGathering = AtomicBoolean(false)

    @Volatile
    private var latestActivityRef: WeakReference<Activity>? = null

    private val configuredTestDeviceIds: List<String> by lazy {
        if (!BuildConfig.DEBUG) {
            emptyList()
        } else {
            BuildConfig.ADMOB_TEST_DEVICE_IDS
                .split(',', ';', ' ')
                .map { it.trim() }
                .filter { it.isNotEmpty() }
        }
    }

    private val _canRequestAds = MutableStateFlow(false)
    val canRequestAds: StateFlow<Boolean> = _canRequestAds.asStateFlow()

    private val _privacyOptionsRequired = MutableStateFlow(false)
    val privacyOptionsRequired: StateFlow<Boolean> = _privacyOptionsRequired.asStateFlow()

    val isPrivacyOptionsRequired: Boolean
        get() = appContext != null &&
                consentInformation.privacyOptionsRequirementStatus ==
                ConsentInformation.PrivacyOptionsRequirementStatus.REQUIRED

    fun refreshPrivacyOptionsStatus() {
        _privacyOptionsRequired.value = isPrivacyOptionsRequired
    }

    /**
     * Requests fresh consent info from UMP and displays the GDPR/CCPA consent form when required
     * (e.g., for users in EEA/UK). Calls [onAdsReady] once [ConsentInformation.canRequestAds] is
     * true and [MobileAds.initialize] has completed.
     *
     * Safe to invoke from `Activity.onCreate`: avoids duplicate UMP calls across rotations and
     * updates [latestActivityRef] so an in-flight consent check attaches to the live Activity.
     */
    fun gatherConsentAndInitializeAds(
        activity: Activity,
        onAdsReady: () -> Unit = {},
        onConsentGatheringComplete: (FormError?) -> Unit = {},
    ) {
        val safeAppContext = appContext ?: return
        latestActivityRef = WeakReference(activity)
        refreshPrivacyOptionsStatus()

        // Already completed in this process (e.g., Activity recreated on screen rotation):
        // skip redundant UMP network call and deliver current state directly.
        if (hasCompletedConsentGathering.get()) {
            handleConsentUpdateOutcome(
                canRequestNow = consentInformation.canRequestAds(),
                onAdsReady = onAdsReady,
            )
            onConsentGatheringComplete(null)
            return
        }

        // Another request is already in flight (e.g., rotated while UMP info update was pending):
        // register callbacks so the recreated Activity receives completion without duplicate calls.
        if (!isConsentGatheringInFlight.compareAndSet(false, true)) {
            synchronized(callbackLock) {
                pendingConsentCompleteCallbacks += onConsentGatheringComplete
            }
            if (consentInformation.canRequestAds()) {
                initializeMobileAdsIfAllowed(onAdsReady)
            } else {
                synchronized(callbackLock) {
                    pendingAdsReadyCallbacks += onAdsReady
                }
            }
            return
        }

        val paramsBuilder = ConsentRequestParameters.Builder()
        if (BuildConfig.DEBUG) {
            val forceDebugEea = BuildConfig.UMP_DEBUG_GEOGRAPHY_EEA
            if (forceDebugEea || configuredTestDeviceIds.isNotEmpty()) {
                val debugSettingsBuilder = ConsentDebugSettings.Builder(safeAppContext)
                if (forceDebugEea) {
                    debugSettingsBuilder.setDebugGeography(
                        ConsentDebugSettings.DebugGeography.DEBUG_GEOGRAPHY_EEA,
                    )
                }
                configuredTestDeviceIds.forEach { hashedId ->
                    debugSettingsBuilder.addTestDeviceHashedId(hashedId)
                }
                paramsBuilder.setConsentDebugSettings(debugSettingsBuilder.build())
            }
        }
        val params = paramsBuilder.build()

        // If consent was already satisfied in a prior session, we can start initializing right away.
        if (consentInformation.canRequestAds()) {
            initializeMobileAdsIfAllowed(onAdsReady)
        }

        consentInformation.requestConsentInfoUpdate(
            activity,
            params,
            {
                refreshPrivacyOptionsStatus()
                val canRequestBeforeForm = consentInformation.canRequestAds()
                if (!canRequestBeforeForm) {
                    revokeConsentIfNeeded()
                }
                val safeActivity = latestActivityRef?.get()?.takeIf { !it.isFinishing && !it.isDestroyed }
                if (safeActivity == null) {
                    isConsentGatheringInFlight.set(false)
                    flushConsentCompleteCallbacks(null, primary = onConsentGatheringComplete)
                    return@requestConsentInfoUpdate
                }
                UserMessagingPlatform.loadAndShowConsentFormIfRequired(safeActivity) { formError ->
                    if (formError != null) {
                        logW("UMP form error (${formError.errorCode}): ${formError.message}")
                    }
                    hasCompletedConsentGathering.set(true)
                    isConsentGatheringInFlight.set(false)
                    refreshPrivacyOptionsStatus()
                    handleConsentUpdateOutcome(
                        canRequestNow = consentInformation.canRequestAds(),
                        onAdsReady = onAdsReady,
                    )
                    flushConsentCompleteCallbacks(formError, primary = onConsentGatheringComplete)
                }
            },
            { requestConsentError ->
                logW("UMP info update error (${requestConsentError.errorCode}): ${requestConsentError.message}")
                isConsentGatheringInFlight.set(false)
                refreshPrivacyOptionsStatus()
                handleConsentUpdateOutcome(
                    canRequestNow = consentInformation.canRequestAds(),
                    onAdsReady = onAdsReady,
                )
                flushConsentCompleteCallbacks(requestConsentError, primary = onConsentGatheringComplete)
            },
        )
    }

    private fun flushConsentCompleteCallbacks(
        formError: FormError?,
        primary: (FormError?) -> Unit,
    ) {
        val queued = synchronized(callbackLock) {
            val copy = pendingConsentCompleteCallbacks.toList()
            pendingConsentCompleteCallbacks.clear()
            copy
        }
        primary(formError)
        queued.forEach { callback -> callback(formError) }
    }

    fun showPrivacyOptionsForm(
        activity: Activity,
        onDismissed: (FormError?) -> Unit,
    ) {
        latestActivityRef = WeakReference(activity)
        UserMessagingPlatform.showPrivacyOptionsForm(activity) { formError ->
            refreshPrivacyOptionsStatus()
            handlePrivacyOptionsOutcome(canRequestNow = consentInformation.canRequestAds())
            onDismissed(formError)
        }
    }

    internal fun handlePrivacyOptionsOutcome(
        canRequestNow: Boolean,
        onAdsReady: () -> Unit = {},
    ) {
        handleConsentUpdateOutcome(
            canRequestNow = canRequestNow,
            onAdsReady = onAdsReady,
        )
    }

    internal fun handleConsentUpdateOutcome(
        canRequestNow: Boolean,
        onAdsReady: () -> Unit = {},
    ) {
        if (canRequestNow) {
            if (appContext != null) {
                initializeMobileAdsIfAllowed(onAdsReady)
            } else {
                val shouldDispatchNow: Boolean
                synchronized(callbackLock) {
                    if (isMobileAdsInitialized.get()) {
                        shouldDispatchNow = true
                    } else if (isMobileAdsInitializeStarted.get()) {
                        // In-flight initialization: queue callback instead of swallowing it.
                        pendingAdsReadyCallbacks += onAdsReady
                        shouldDispatchNow = false
                    } else {
                        isMobileAdsInitializeStarted.set(true)
                        isMobileAdsInitialized.set(true)
                        shouldDispatchNow = true
                    }
                }
                if (shouldDispatchNow) {
                    _canRequestAds.value = true
                    val drained = drainPendingAdsReadyCallbacks()
                    onAdsReady()
                    drained.forEach { it() }
                }
            }
        } else {
            revokeConsentIfNeeded()
        }
    }

    /**
     * Test seam for simulating an in-flight `MobileAds.initialize` call in JVM unit tests
     * to verify that queued `onAdsReady` callbacks are flushed instead of swallowed.
     */
    internal fun beginSimulatedMobileAdsInitForTest() {
        synchronized(callbackLock) {
            isMobileAdsInitializeStarted.set(true)
            isMobileAdsInitialized.set(false)
        }
    }

    internal fun completeSimulatedMobileAdsInitForTest(canRequestNow: Boolean) {
        val drained: List<() -> Unit>
        synchronized(callbackLock) {
            isMobileAdsInitialized.set(true)
            drained = pendingAdsReadyCallbacks.toList()
            pendingAdsReadyCallbacks.clear()
        }
        if (canRequestNow) {
            _canRequestAds.value = true
            drained.forEach { it() }
        } else {
            revokeConsentIfNeeded()
        }
    }

    private fun drainPendingAdsReadyCallbacks(): List<() -> Unit> {
        return synchronized(callbackLock) {
            val copy = pendingAdsReadyCallbacks.toList()
            pendingAdsReadyCallbacks.clear()
            copy
        }
    }

    private fun revokeConsentIfNeeded() {
        synchronized(callbackLock) {
            pendingAdsReadyCallbacks.clear()
        }
        val transitionedToFalse = _canRequestAds.compareAndSet(expect = true, update = false)
        if (transitionedToFalse) {
            if (appContext != null) {
                runOnMain(onConsentRevoked)
            } else {
                onConsentRevoked()
            }
        } else {
            _canRequestAds.value = false
        }
    }

    private fun initializeMobileAdsIfAllowed(onAdsReady: () -> Unit) {
        val safeAppContext = appContext ?: return
        if (!consentInformation.canRequestAds()) {
            revokeConsentIfNeeded()
            return
        }

        val action = synchronized(callbackLock) {
            when {
                isMobileAdsInitialized.get() -> InitAction.DISPATCH_NOW
                isMobileAdsInitializeStarted.get() -> {
                    // MobileAds.initialize is currently in flight: queue callback so it is never swallowed.
                    pendingAdsReadyCallbacks += onAdsReady
                    InitAction.QUEUED
                }
                else -> {
                    isMobileAdsInitializeStarted.set(true)
                    pendingAdsReadyCallbacks += onAdsReady
                    InitAction.START_INIT
                }
            }
        }

        when (action) {
            InitAction.QUEUED -> return
            InitAction.DISPATCH_NOW -> {
                if (consentInformation.canRequestAds()) {
                    _canRequestAds.value = true
                    val drained = drainPendingAdsReadyCallbacks()
                    runOnMain {
                        onAdsReady()
                        drained.forEach { it() }
                    }
                } else {
                    revokeConsentIfNeeded()
                }
                return
            }
            InitAction.START_INIT -> {
                initScope.launch {
                    runCatching {
                        if (BuildConfig.DEBUG && configuredTestDeviceIds.isNotEmpty()) {
                            MobileAds.setRequestConfiguration(
                                RequestConfiguration.Builder()
                                    .setTestDeviceIds(configuredTestDeviceIds)
                                    .build(),
                            )
                        }
                        MobileAds.initialize(safeAppContext) {
                            val callbacksToFlush = synchronized(callbackLock) {
                                isMobileAdsInitialized.set(true)
                                val copy = pendingAdsReadyCallbacks.toList()
                                pendingAdsReadyCallbacks.clear()
                                copy
                            }
                            if (consentInformation.canRequestAds()) {
                                _canRequestAds.value = true
                                runOnMain {
                                    callbacksToFlush.forEach { it() }
                                }
                            } else {
                                revokeConsentIfNeeded()
                            }
                        }
                    }.onFailure { error ->
                        synchronized(callbackLock) {
                            isMobileAdsInitializeStarted.set(false)
                            pendingAdsReadyCallbacks.clear()
                        }
                        logW("MobileAds initialization failed: ${error.message}")
                    }
                }
            }
        }
    }

    private enum class InitAction {
        DISPATCH_NOW,
        QUEUED,
        START_INIT,
    }

    private fun runOnMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            block()
        } else {
            mainHandler.post(block)
        }
    }

    private fun logW(message: String) {
        runCatching { Log.w(TAG, message) }
    }
}
