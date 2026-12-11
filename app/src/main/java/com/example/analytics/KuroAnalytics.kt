package com.example.analytics

import android.content.Context
import android.os.Bundle
import com.google.firebase.Firebase
import com.google.firebase.FirebaseApp
import com.google.firebase.analytics.FirebaseAnalytics
import com.google.firebase.analytics.analytics

/**
 * Privacy-safe analytics abstraction for traffic, navigation funnel, wallpaper engagement,
 * and AdMob monetization telemetry.
 *
 * Strict privacy guarantees:
 * - Never collects PII (email addresses, personal user IDs, or device owner identifiers).
 * - Never logs raw search query text — only tab name, result count, and suggestion origin.
 * - Safe in unit tests, Robolectric, and Compose Preview when FirebaseApp is not initialized.
 */
interface KuroAnalytics {
    fun warmUp() = Unit

    fun onAdConsentRevoked() = Unit

    fun logScreenView(
        screenName: String,
        screenClass: String = "MainActivity",
    ) = Unit

    fun logTabSelected(tabName: String) = Unit

    fun logWallpaperViewed(
        category: String,
        is3D: Boolean,
        isLive: Boolean,
        sourceTab: String,
    ) = Unit

    fun logWallpaperApplied(
        wallpaperType: String,
        target: String,
        success: Boolean,
    ) = Unit

    fun logSearchPerformed(
        tabName: String,
        resultCount: Int,
        fromSuggestion: Boolean,
    ) = Unit

    fun logInterstitialDecision(
        trigger: String,
        shown: Boolean,
        blockedReason: String,
        cooldownSec: Long,
    ) = Unit

    fun logAppOpenDecision(
        origin: String,
        shown: Boolean,
        blockedReason: String,
    ) = Unit

    fun logRewardedCompleted(feature: String) = Unit

    fun logRemoteConfigActivated(
        updated: Boolean,
        adsMasterEnabled: Boolean,
        interstitialCooldownSec: Long,
    ) = Unit
}

object NoOpKuroAnalytics : KuroAnalytics

/**
 * Firebase Analytics implementation using Firebase BoM 34.17.0 main-module Kotlin extensions
 * (`com.google.firebase.Firebase` + `com.google.firebase.analytics.analytics`, no `-ktx`).
 */
class FirebaseKuroAnalytics(
    context: Context,
) : KuroAnalytics {

    private val appContext: Context = context.applicationContext

    @Volatile
    private var cachedAnalytics: FirebaseAnalytics? = null

    private fun resolveAnalytics(): FirebaseAnalytics? {
        cachedAnalytics?.let { return it }
        return runCatching {
            if (FirebaseApp.getApps(appContext).isEmpty()) {
                return@runCatching null
            }
            Firebase.analytics.also { instance ->
                cachedAnalytics = instance
            }
        }.getOrNull()
    }

    override fun warmUp() {
        resolveAnalytics()
    }

    override fun onAdConsentRevoked() {
        runCatching {
            val analytics = resolveAnalytics() ?: return
            analytics.setConsent(
                mapOf(
                    FirebaseAnalytics.ConsentType.AD_STORAGE to FirebaseAnalytics.ConsentStatus.DENIED,
                    FirebaseAnalytics.ConsentType.AD_USER_DATA to FirebaseAnalytics.ConsentStatus.DENIED,
                    FirebaseAnalytics.ConsentType.AD_PERSONALIZATION to FirebaseAnalytics.ConsentStatus.DENIED,
                ),
            )
        }
    }

    override fun logScreenView(
        screenName: String,
        screenClass: String,
    ) {
        logEvent(FirebaseAnalytics.Event.SCREEN_VIEW) {
            putString(FirebaseAnalytics.Param.SCREEN_NAME, sanitizeParamValue(screenName))
            putString(FirebaseAnalytics.Param.SCREEN_CLASS, sanitizeParamValue(screenClass))
        }
    }

    override fun logTabSelected(tabName: String) {
        logEvent("tab_selected") {
            putString("tab_name", sanitizeParamValue(tabName))
        }
    }

    override fun logWallpaperViewed(
        category: String,
        is3D: Boolean,
        isLive: Boolean,
        sourceTab: String,
    ) {
        logEvent("wallpaper_viewed") {
            putString("category", sanitizeParamValue(category))
            putLong("is_3d", if (is3D) 1L else 0L)
            putLong("is_live", if (isLive) 1L else 0L)
            putString("source_tab", sanitizeParamValue(sourceTab))
        }
    }

    override fun logWallpaperApplied(
        wallpaperType: String,
        target: String,
        success: Boolean,
    ) {
        logEvent("wallpaper_applied") {
            putString("wallpaper_type", sanitizeParamValue(wallpaperType))
            putString("target", sanitizeParamValue(target))
            putLong("success", if (success) 1L else 0L)
        }
    }

    override fun logSearchPerformed(
        tabName: String,
        resultCount: Int,
        fromSuggestion: Boolean,
    ) {
        logEvent("search_performed") {
            putString("tab_name", sanitizeParamValue(tabName))
            putLong("result_count", resultCount.coerceAtLeast(0).toLong())
            putLong("from_suggestion", if (fromSuggestion) 1L else 0L)
        }
    }

    override fun logInterstitialDecision(
        trigger: String,
        shown: Boolean,
        blockedReason: String,
        cooldownSec: Long,
    ) {
        logEvent("interstitial_decision") {
            putString("trigger", sanitizeParamValue(trigger))
            putLong("shown", if (shown) 1L else 0L)
            putString("blocked_reason", sanitizeParamValue(blockedReason))
            putLong("cooldown_sec", cooldownSec.coerceAtLeast(0L))
        }
    }

    override fun logAppOpenDecision(
        origin: String,
        shown: Boolean,
        blockedReason: String,
    ) {
        logEvent("app_open_decision") {
            putString("origin", sanitizeParamValue(origin))
            putLong("shown", if (shown) 1L else 0L)
            putString("blocked_reason", sanitizeParamValue(blockedReason))
        }
    }

    override fun logRewardedCompleted(feature: String) {
        logEvent("rewarded_completed") {
            putString("feature", sanitizeParamValue(feature))
        }
    }

    override fun logRemoteConfigActivated(
        updated: Boolean,
        adsMasterEnabled: Boolean,
        interstitialCooldownSec: Long,
    ) {
        logEvent("remote_config_activated") {
            putLong("updated", if (updated) 1L else 0L)
            putLong("ads_master_enabled", if (adsMasterEnabled) 1L else 0L)
            putLong("interstitial_cooldown_sec", interstitialCooldownSec.coerceAtLeast(0L))
        }
    }

    private inline fun logEvent(
        eventName: String,
        fillParams: Bundle.() -> Unit,
    ) {
        runCatching {
            val analytics = resolveAnalytics() ?: return
            val bundle = Bundle().apply(fillParams)
            analytics.logEvent(eventName, bundle)
        }
    }

    private fun sanitizeParamValue(raw: String): String {
        val cleaned = raw.trim().take(MAX_PARAM_VALUE_LENGTH)
        return cleaned.ifEmpty { "unknown" }
    }

    private companion object {
        const val MAX_PARAM_VALUE_LENGTH = 100
    }
}
