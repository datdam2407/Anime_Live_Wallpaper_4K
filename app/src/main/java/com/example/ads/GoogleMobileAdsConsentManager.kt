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
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Manages Google User Messaging Platform (UMP) GDPR/CCPA consent flow and gates
 * MobileAds SDK initialization + ad preloading until consent allows ad requests.
 */
class GoogleMobileAdsConsentManager(
    context: Context,
) {
    companion object {
        private const val TAG = "AdsConsentManager"
    }

    private val appContext = context.applicationContext
    private val consentInformation: ConsentInformation =
        UserMessagingPlatform.getConsentInformation(appContext)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val initScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val isMobileAdsInitializeStarted = AtomicBoolean(false)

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
        get() = consentInformation.privacyOptionsRequirementStatus ==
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
        val paramsBuilder = ConsentRequestParameters.Builder()
        if (BuildConfig.DEBUG) {
            val forceDebugEea = BuildConfig.UMP_DEBUG_GEOGRAPHY_EEA
            if (forceDebugEea || configuredTestDeviceIds.isNotEmpty()) {
                val debugSettingsBuilder = ConsentDebugSettings.Builder(appContext)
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
                UserMessagingPlatform.loadAndShowConsentFormIfRequired(activity) { formError ->
                    if (formError != null) {
                        logW("UMP form error (${formError.errorCode}): ${formError.message}")
                    }
                    refreshPrivacyOptionsStatus()
                    if (consentInformation.canRequestAds()) {
                        initializeMobileAdsIfAllowed(onAdsReady)
                    } else {
                        _canRequestAds.value = false
                    }
                    onConsentGatheringComplete(formError)
                }
            },
            { requestConsentError ->
                logW("UMP info update error (${requestConsentError.errorCode}): ${requestConsentError.message}")
                refreshPrivacyOptionsStatus()
                if (consentInformation.canRequestAds()) {
                    initializeMobileAdsIfAllowed(onAdsReady)
                } else {
                    _canRequestAds.value = false
                }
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
            if (consentInformation.canRequestAds()) {
                initializeMobileAdsIfAllowed {}
            } else {
                _canRequestAds.value = false
            }
            onDismissed(formError)
        }
    }

    private fun initializeMobileAdsIfAllowed(onAdsReady: () -> Unit) {
        if (!consentInformation.canRequestAds()) return

        if (isMobileAdsInitializeStarted.getAndSet(true)) {
            if (_canRequestAds.value) {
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
                MobileAds.initialize(appContext) {
                    _canRequestAds.value = true
                    runOnMain(onAdsReady)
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
