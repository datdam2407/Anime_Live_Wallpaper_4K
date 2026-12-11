package com.example.ads


import android.content.Context
import android.util.Log
import androidx.compose.runtime.Immutable
import com.example.analytics.KuroAnalytics
import com.example.analytics.NoOpKuroAnalytics
import com.google.firebase.Firebase
import com.google.firebase.FirebaseApp
import com.google.firebase.remoteconfig.FirebaseRemoteConfig
import com.google.firebase.remoteconfig.remoteConfig
import com.google.firebase.remoteconfig.remoteConfigSettings
import com.kuroanimelivewallpapers.app.BuildConfig
import com.kuroanimelivewallpapers.app.R
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject


/**
 * Per-trigger enable/disable flags controlled by Remote Config key `interstitial_triggers_json`.
 * Any missing key or malformed JSON safely defaults to `true` so partial remote edits never
 * accidentally silence unrelated placements.
 */
@Immutable
data class RemoteInterstitialTriggers(
    val applyStatic: Boolean = true,
    val applyLive: Boolean = true,
    val spatial3d: Boolean = true,
    val matching: Boolean = true,
    val rating: Boolean = true,
    val discover3d: Boolean = true,
    val collectionMatching: Boolean = true,
) {
    fun isTriggerEnabled(triggerKey: String): Boolean {
        return when (triggerKey.trim().lowercase()) {
            "apply_static",
            "apply_static_detail",
            "apply_static_setup",
            "apply_double_wallpaper",
                -> applyStatic


            "apply_live",
            "apply_live_wallpaper",
            "apply_spatial_3d_wallpaper",
                -> applyLive


            "spatial_3d",
            "open_spatial_3d_tab",
                -> spatial3d


            "matching",
            "open_matching_tab",
                -> matching


            "rating",
            "open_rating_tab",
                -> rating


            "discover_3d",
            "open_discover_3d",
            "open_discover_3d_featured",
                -> discover3d


            "collection_matching",
            "open_collection_matching",
                -> collectionMatching


            else -> true
        }
    }


    companion object {
        val ALL_ENABLED = RemoteInterstitialTriggers()


        fun fromJson(rawJson: String?): RemoteInterstitialTriggers {
            if (rawJson.isNullOrBlank()) return ALL_ENABLED
            return runCatching {
                val obj = JSONObject(rawJson)
                RemoteInterstitialTriggers(
                    applyStatic = obj.optBooleanSafe("apply_static", defaultValue = true),
                    applyLive = obj.optBooleanSafe("apply_live", defaultValue = true),
                    spatial3d = obj.optBooleanSafe("spatial_3d", defaultValue = true),
                    matching = obj.optBooleanSafe("matching", defaultValue = true),
                    rating = obj.optBooleanSafe("rating", defaultValue = true),
                    discover3d = obj.optBooleanSafe("discover_3d", defaultValue = true),
                    collectionMatching = obj.optBooleanSafe("collection_matching", defaultValue = true),
                )
            }.getOrDefault(ALL_ENABLED)
        }


        private fun JSONObject.optBooleanSafe(key: String, defaultValue: Boolean): Boolean {
            if (!has(key) || isNull(key)) return defaultValue
            return when (val value = opt(key)) {
                is Boolean -> value
                is String -> when {
                    value.equals("true", ignoreCase = true) -> true
                    value.equals("false", ignoreCase = true) -> false
                    else -> defaultValue
                }
                else -> defaultValue
            }
        }
    }
}


/**
 * Policy-safe snapshot of AdMob Remote Config parameters.
 * All timing and cap fields are hard-clamped inside [parse] so a misconfigured remote value
 * can NEVER violate AdMob / Google Play anti-spam thresholds (e.g., cooldown < 60s).
 */
@Immutable
data class RemoteAdConfig(
    val adsMasterEnabled: Boolean = true,
    val bannerEnabled: Boolean = true,
    val nativeEnabled: Boolean = true,
    val rewardedEnabled: Boolean = true,
    val interstitialEnabled: Boolean = true,
    val interstitialCooldownSec: Long = 90L,
    val interstitialAfterRewardedSec: Long = 120L,
    val interstitialFirstInstallGraceSec: Long = 60L,
    val interstitialSessionWarmupSec: Long = 30L,
    val interstitialSessionCap: Int = 6,
    val interstitialDailyCap: Int = 15,
    val interstitialPreloadWindowSec: Long = 20L,
    val interstitialTriggers: RemoteInterstitialTriggers = RemoteInterstitialTriggers.ALL_ENABLED,
    val nativeGridInterval: Int = 9,
    val detailPagerNativeInterval: Int = 5,
    val appOpenEnabled: Boolean = true,
    val appOpenMinLaunchCount: Int = 2,
    val appOpenCooldownSec: Long = 180L,
    val appOpenDailyCap: Int = 6,
    val appOpenShowOnWarmResume: Boolean = true,
) {
    val isBannerActive: Boolean
        get() = adsMasterEnabled && bannerEnabled


    val isNativeActive: Boolean
        get() = adsMasterEnabled && nativeEnabled


    val isRewardedActive: Boolean
        get() = adsMasterEnabled && rewardedEnabled


    val isInterstitialActive: Boolean
        get() = adsMasterEnabled && interstitialEnabled


    val isAppOpenActive: Boolean
        get() = adsMasterEnabled && appOpenEnabled


    val appOpenCooldownMs: Long
        get() = appOpenCooldownSec * 1_000L


    val interstitialCooldownMs: Long
        get() = interstitialCooldownSec * 1_000L


    val afterRewardedGapMs: Long
        get() = interstitialAfterRewardedSec * 1_000L


    val firstInstallGraceMs: Long
        get() = interstitialFirstInstallGraceSec * 1_000L


    val sessionWarmupMs: Long
        get() = interstitialSessionWarmupSec * 1_000L


    fun isTriggerEnabled(triggerName: String): Boolean {
        return isInterstitialActive && interstitialTriggers.isTriggerEnabled(triggerName)
    }


    companion object {
        const val KEY_ADS_MASTER_ENABLED = "ads_master_enabled"
        const val KEY_BANNER_ENABLED = "banner_enabled"
        const val KEY_NATIVE_ENABLED = "native_enabled"
        const val KEY_REWARDED_ENABLED = "rewarded_enabled"
        const val KEY_INTERSTITIAL_ENABLED = "interstitial_enabled"
        const val KEY_INTERSTITIAL_COOLDOWN_SEC = "interstitial_cooldown_sec"
        const val KEY_INTERSTITIAL_AFTER_REWARDED_SEC = "interstitial_after_rewarded_sec"
        const val KEY_INTERSTITIAL_FIRST_INSTALL_GRACE_SEC = "interstitial_first_install_grace_sec"
        const val KEY_INTERSTITIAL_SESSION_WARMUP_SEC = "interstitial_session_warmup_sec"
        const val KEY_INTERSTITIAL_SESSION_CAP = "interstitial_session_cap"
        const val KEY_INTERSTITIAL_DAILY_CAP = "interstitial_daily_cap"
        const val KEY_INTERSTITIAL_PRELOAD_WINDOW_SEC = "interstitial_preload_window_sec"
        const val KEY_INTERSTITIAL_TRIGGERS_JSON = "interstitial_triggers_json"
        const val KEY_NATIVE_GRID_INTERVAL = "native_grid_interval"
        const val KEY_DETAIL_PAGER_NATIVE_INTERVAL = "detail_pager_native_interval"
        const val KEY_APP_OPEN_ENABLED = "app_open_enabled"
        const val KEY_APP_OPEN_MIN_LAUNCH_COUNT = "app_open_min_launch_count"
        const val KEY_APP_OPEN_COOLDOWN_SEC = "app_open_cooldown_sec"
        const val KEY_APP_OPEN_DAILY_CAP = "app_open_daily_cap"
        const val KEY_APP_OPEN_SHOW_ON_WARM_RESUME = "app_open_show_on_warm_resume"


        const val MIN_INTERSTITIAL_COOLDOWN_SEC = 60L
        const val MAX_INTERSTITIAL_COOLDOWN_SEC = 600L
        const val MIN_AFTER_REWARDED_SEC = 60L
        const val MAX_AFTER_REWARDED_SEC = 600L
        const val MIN_FIRST_INSTALL_GRACE_SEC = 0L
        const val MAX_FIRST_INSTALL_GRACE_SEC = 600L
        const val MIN_SESSION_WARMUP_SEC = 0L
        const val MAX_SESSION_WARMUP_SEC = 300L
        const val MIN_SESSION_CAP = 0L
        const val MAX_SESSION_CAP = 20L
        const val MIN_DAILY_CAP = 0L
        const val MAX_DAILY_CAP = 50L
        const val MIN_PRELOAD_WINDOW_SEC = 5L
        const val MAX_PRELOAD_WINDOW_SEC = 60L
        const val MIN_NATIVE_GRID_INTERVAL = 4L
        const val MAX_NATIVE_GRID_INTERVAL = 30L
        const val MIN_DETAIL_PAGER_NATIVE_INTERVAL = 3L
        const val MAX_DETAIL_PAGER_NATIVE_INTERVAL = 20L
        const val MIN_APP_OPEN_MIN_LAUNCH_COUNT = 1L
        const val MAX_APP_OPEN_MIN_LAUNCH_COUNT = 10L
        const val MIN_APP_OPEN_COOLDOWN_SEC = 60L
        const val MAX_APP_OPEN_COOLDOWN_SEC = 3600L
        const val MIN_APP_OPEN_DAILY_CAP = 0L
        const val MAX_APP_OPEN_DAILY_CAP = 30L


        val DEFAULT = RemoteAdConfig()


        /**
         * Pure parser + policy hard-clamper. Safe to call in JVM unit tests without Firebase.
         */
        fun parse(
            getBoolean: (String) -> Boolean,
            getLong: (String) -> Long,
            getString: (String) -> String,
        ): RemoteAdConfig {
            return RemoteAdConfig(
                adsMasterEnabled = getBoolean(KEY_ADS_MASTER_ENABLED),
                bannerEnabled = getBoolean(KEY_BANNER_ENABLED),
                nativeEnabled = getBoolean(KEY_NATIVE_ENABLED),
                rewardedEnabled = getBoolean(KEY_REWARDED_ENABLED),
                interstitialEnabled = getBoolean(KEY_INTERSTITIAL_ENABLED),
                interstitialCooldownSec = getLong(KEY_INTERSTITIAL_COOLDOWN_SEC)
                    .coerceIn(MIN_INTERSTITIAL_COOLDOWN_SEC, MAX_INTERSTITIAL_COOLDOWN_SEC),
                interstitialAfterRewardedSec = getLong(KEY_INTERSTITIAL_AFTER_REWARDED_SEC)
                    .coerceIn(MIN_AFTER_REWARDED_SEC, MAX_AFTER_REWARDED_SEC),
                interstitialFirstInstallGraceSec = getLong(KEY_INTERSTITIAL_FIRST_INSTALL_GRACE_SEC)
                    .coerceIn(MIN_FIRST_INSTALL_GRACE_SEC, MAX_FIRST_INSTALL_GRACE_SEC),
                interstitialSessionWarmupSec = getLong(KEY_INTERSTITIAL_SESSION_WARMUP_SEC)
                    .coerceIn(MIN_SESSION_WARMUP_SEC, MAX_SESSION_WARMUP_SEC),
                interstitialSessionCap = getLong(KEY_INTERSTITIAL_SESSION_CAP)
                    .coerceIn(MIN_SESSION_CAP, MAX_SESSION_CAP)
                    .toInt(),
                interstitialDailyCap = getLong(KEY_INTERSTITIAL_DAILY_CAP)
                    .coerceIn(MIN_DAILY_CAP, MAX_DAILY_CAP)
                    .toInt(),
                interstitialPreloadWindowSec = getLong(KEY_INTERSTITIAL_PRELOAD_WINDOW_SEC)
                    .coerceIn(MIN_PRELOAD_WINDOW_SEC, MAX_PRELOAD_WINDOW_SEC),
                interstitialTriggers = RemoteInterstitialTriggers.fromJson(
                    getString(KEY_INTERSTITIAL_TRIGGERS_JSON),
                ),
                nativeGridInterval = getLong(KEY_NATIVE_GRID_INTERVAL)
                    .coerceIn(MIN_NATIVE_GRID_INTERVAL, MAX_NATIVE_GRID_INTERVAL)
                    .toInt(),
                detailPagerNativeInterval = getLong(KEY_DETAIL_PAGER_NATIVE_INTERVAL)
                    .coerceIn(MIN_DETAIL_PAGER_NATIVE_INTERVAL, MAX_DETAIL_PAGER_NATIVE_INTERVAL)
                    .toInt(),
                appOpenEnabled = getBoolean(KEY_APP_OPEN_ENABLED),
                appOpenMinLaunchCount = getLong(KEY_APP_OPEN_MIN_LAUNCH_COUNT)
                    .coerceIn(MIN_APP_OPEN_MIN_LAUNCH_COUNT, MAX_APP_OPEN_MIN_LAUNCH_COUNT)
                    .toInt(),
                appOpenCooldownSec = getLong(KEY_APP_OPEN_COOLDOWN_SEC)
                    .coerceIn(MIN_APP_OPEN_COOLDOWN_SEC, MAX_APP_OPEN_COOLDOWN_SEC),
                appOpenDailyCap = getLong(KEY_APP_OPEN_DAILY_CAP)
                    .coerceIn(MIN_APP_OPEN_DAILY_CAP, MAX_APP_OPEN_DAILY_CAP)
                    .toInt(),
                appOpenShowOnWarmResume = getBoolean(KEY_APP_OPEN_SHOW_ON_WARM_RESUME),
            )
        }


        /**
         * Pure parser + policy hard-clamper that falls back to [DEFAULT] whenever a key is
         * unresolved (`null`, e.g. [FirebaseRemoteConfig.VALUE_SOURCE_STATIC] before XML defaults
         * finish loading or when a key is omitted on the server).
         */
        internal fun parseWithDefaults(
            getBooleanOrNull: (String) -> Boolean?,
            getLongOrNull: (String) -> Long?,
            getStringOrNull: (String) -> String?,
        ): RemoteAdConfig {
            return parse(
                getBoolean = { key ->
                    getBooleanOrNull(key) ?: when (key) {
                        KEY_ADS_MASTER_ENABLED -> DEFAULT.adsMasterEnabled
                        KEY_BANNER_ENABLED -> DEFAULT.bannerEnabled
                        KEY_NATIVE_ENABLED -> DEFAULT.nativeEnabled
                        KEY_REWARDED_ENABLED -> DEFAULT.rewardedEnabled
                        KEY_INTERSTITIAL_ENABLED -> DEFAULT.interstitialEnabled
                        KEY_APP_OPEN_ENABLED -> DEFAULT.appOpenEnabled
                        KEY_APP_OPEN_SHOW_ON_WARM_RESUME -> DEFAULT.appOpenShowOnWarmResume
                        else -> true
                    }
                },
                getLong = { key ->
                    getLongOrNull(key) ?: when (key) {
                        KEY_INTERSTITIAL_COOLDOWN_SEC -> DEFAULT.interstitialCooldownSec
                        KEY_INTERSTITIAL_AFTER_REWARDED_SEC -> DEFAULT.interstitialAfterRewardedSec
                        KEY_INTERSTITIAL_FIRST_INSTALL_GRACE_SEC -> DEFAULT.interstitialFirstInstallGraceSec
                        KEY_INTERSTITIAL_SESSION_WARMUP_SEC -> DEFAULT.interstitialSessionWarmupSec
                        KEY_INTERSTITIAL_SESSION_CAP -> DEFAULT.interstitialSessionCap.toLong()
                        KEY_INTERSTITIAL_DAILY_CAP -> DEFAULT.interstitialDailyCap.toLong()
                        KEY_INTERSTITIAL_PRELOAD_WINDOW_SEC -> DEFAULT.interstitialPreloadWindowSec
                        KEY_NATIVE_GRID_INTERVAL -> DEFAULT.nativeGridInterval.toLong()
                        KEY_DETAIL_PAGER_NATIVE_INTERVAL -> DEFAULT.detailPagerNativeInterval.toLong()
                        KEY_APP_OPEN_MIN_LAUNCH_COUNT -> DEFAULT.appOpenMinLaunchCount.toLong()
                        KEY_APP_OPEN_COOLDOWN_SEC -> DEFAULT.appOpenCooldownSec
                        KEY_APP_OPEN_DAILY_CAP -> DEFAULT.appOpenDailyCap.toLong()
                        else -> 0L
                    }
                },
                getString = { key ->
                    getStringOrNull(key) ?: when (key) {
                        KEY_INTERSTITIAL_TRIGGERS_JSON -> ""
                        else -> ""
                    }
                },
            )
        }
    }
}


/**
 * Manages Firebase Remote Config lifecycle for AdMob flags & thresholds.
 *
 * - Never triggered from `Application.onCreate()` so WallpaperService processes never wake
 *   the network stack. Always call [fetchAndActivateAsync] from UI startup (`AppContainer.prefetchCatalogsOnStartup`).
 * - Safe when `google-services.json` is absent (Robolectric / JVM tests / Compose Previews):
 *   falls back silently to [RemoteAdConfig.DEFAULT].
 */
class RemoteAdConfigManager(
    context: Context,
    private val analytics: KuroAnalytics = NoOpKuroAnalytics,
) {
    private val appContext: Context = context.applicationContext
    private val initLock = Any()


    @Volatile
    private var remoteConfigInstance: FirebaseRemoteConfig? = null


    private val _config = MutableStateFlow(RemoteAdConfig.DEFAULT)
    val config: StateFlow<RemoteAdConfig> = _config.asStateFlow()


    val current: RemoteAdConfig
        get() = _config.value


    private fun resolveRemoteConfig(): FirebaseRemoteConfig? {
        remoteConfigInstance?.let { return it }
        return synchronized(initLock) {
            remoteConfigInstance?.let { return@synchronized it }
            runCatching {
                if (FirebaseApp.getApps(appContext).isEmpty()) {
                    return@runCatching null
                }
                val rc = Firebase.remoteConfig
                val settings = remoteConfigSettings {
                    minimumFetchIntervalInSeconds = if (BuildConfig.DEBUG) 0L else PROD_MIN_FETCH_INTERVAL_SEC
                    fetchTimeoutInSeconds = FETCH_TIMEOUT_SEC
                }
                rc.setConfigSettingsAsync(settings)
                rc.setDefaultsAsync(R.xml.remote_config_defaults).addOnCompleteListener {
                    refreshFromSnapshot(rc)
                }
                remoteConfigInstance = rc
                rc
            }.onFailure { err ->
                if (BuildConfig.DEBUG) {
                    runCatching { Log.w(TAG, "Firebase Remote Config unavailable: ${err.message}") }
                }
            }.getOrNull()
        }
    }


    /**
     * Fetches and activates fresh Remote Config values off the critical UI path.
     * Safe to invoke from `AppContainer.prefetchCatalogsOnStartup()` (called by `MainActivity.onCreate`).
     */
    fun fetchAndActivateAsync() {
        runCatching {
            val rc = resolveRemoteConfig() ?: return
            rc.fetchAndActivate().addOnCompleteListener { task ->
                if (task.isSuccessful) {
                    val updated = task.result == true
                    val latest = refreshFromSnapshot(rc)
                    analytics.logRemoteConfigActivated(
                        updated = updated,
                        adsMasterEnabled = latest.adsMasterEnabled,
                        interstitialCooldownSec = latest.interstitialCooldownSec,
                    )
                    if (BuildConfig.DEBUG) {
                        runCatching {
                            Log.d(
                                TAG,
                                "Remote Config activated (updated=$updated, master=${latest.adsMasterEnabled}, " +
                                        "cooldown=${latest.interstitialCooldownSec}s, gridInterval=${latest.nativeGridInterval})",
                            )
                        }
                    }
                } else if (BuildConfig.DEBUG) {
                    runCatching {
                        Log.w(TAG, "Remote Config fetchAndActivate failed: ${task.exception?.message}")
                    }
                }
            }
        }
    }


    private fun refreshFromSnapshot(rc: FirebaseRemoteConfig): RemoteAdConfig {
        val parsed = runCatching {
            RemoteAdConfig.parseWithDefaults(
                getBooleanOrNull = { key ->
                    val value = rc.getValue(key)
                    if (value.source == FirebaseRemoteConfig.VALUE_SOURCE_STATIC) {
                        null
                    } else {
                        runCatching { value.asBoolean() }.getOrNull()
                    }
                },
                getLongOrNull = { key ->
                    val value = rc.getValue(key)
                    if (value.source == FirebaseRemoteConfig.VALUE_SOURCE_STATIC) {
                        null
                    } else {
                        runCatching { value.asLong() }.getOrNull()
                    }
                },
                getStringOrNull = { key ->
                    val value = rc.getValue(key)
                    if (value.source == FirebaseRemoteConfig.VALUE_SOURCE_STATIC) {
                        null
                    } else {
                        value.asString()
                    }
                },
            )
        }.getOrDefault(RemoteAdConfig.DEFAULT)
        _config.value = parsed
        return parsed
    }


    internal fun setConfigForTest(newConfig: RemoteAdConfig) {
        _config.value = newConfig
    }


    companion object {
        private const val TAG = "RemoteAdConfigManager"
        private const val PROD_MIN_FETCH_INTERVAL_SEC = 3_600L
        private const val FETCH_TIMEOUT_SEC = 10L
    }
}
