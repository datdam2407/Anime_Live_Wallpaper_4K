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
    private val isMobileAdsInitializeStarted = AtomicBoolean(false)
    private val isMobileAdsInitialized = AtomicBoolean(false)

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
     */
    fun gatherConsentAndInitializeAds(
        activity: Activity,
        onAdsReady: () -> Unit = {},
        onConsentGatheringComplete: (FormError?) -> Unit = {},
    ) {
        val safeAppContext = appContext ?: return
        val activityRef = WeakReference(activity)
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
        refreshPrivacyOptionsStatus()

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
                val safeActivity = activityRef.get()?.takeIf { !it.isFinishing && !it.isDestroyed }
                    ?: return@requestConsentInfoUpdate
                UserMessagingPlatform.loadAndShowConsentFormIfRequired(safeActivity) { formError ->
                    if (formError != null) {
                        logW("UMP form error (${formError.errorCode}): ${formError.message}")
                    }
                    refreshPrivacyOptionsStatus()
                    handleConsentUpdateOutcome(
                        canRequestNow = consentInformation.canRequestAds(),
                        onAdsReady = onAdsReady,
                    )
                    onConsentGatheringComplete(formError)
                }
            },
            { requestConsentError ->
                logW("UMP info update error (${requestConsentError.errorCode}): ${requestConsentError.message}")
                refreshPrivacyOptionsStatus()
                handleConsentUpdateOutcome(
                    canRequestNow = consentInformation.canRequestAds(),
                    onAdsReady = onAdsReady,
                )
                onConsentGatheringComplete(requestConsentError)
            },
        )
    }

    fun showPrivacyOptionsForm(
        activity: Activity,
        onDismissed: (FormError?) -> Unit,
    ) {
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
                if (isMobileAdsInitializeStarted.getAndSet(true)) {
                    if (isMobileAdsInitialized.get()) {
                        _canRequestAds.value = true
                        onAdsReady()
                    }
                } else {
                    isMobileAdsInitialized.set(true)
                    _canRequestAds.value = true
                    onAdsReady()
                }
            }
        } else {
            revokeConsentIfNeeded()
        }
    }

    private fun revokeConsentIfNeeded() {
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

        if (isMobileAdsInitializeStarted.getAndSet(true)) {
            if (isMobileAdsInitialized.get() && consentInformation.canRequestAds()) {
                _canRequestAds.value = true
                runOnMain(onAdsReady)
            }
            return
        }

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
                    isMobileAdsInitialized.set(true)
                    if (consentInformation.canRequestAds()) {
                        _canRequestAds.value = true
                        runOnMain(onAdsReady)
                    } else {
                        revokeConsentIfNeeded()
                    }
                }
            }.onFailure { error ->
                isMobileAdsInitializeStarted.set(false)
                logW("MobileAds initialization failed: ${error.message}")
            }
        }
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
