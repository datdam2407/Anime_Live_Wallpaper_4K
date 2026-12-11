package com.example

import android.app.Activity
import androidx.test.core.app.ApplicationProvider
import com.example.ads.FullScreenAdGate
import com.example.ads.InterstitialAdManager
import com.example.ads.RemoteAdConfig
import com.example.ads.RemoteAdConfigManager
import com.example.ads.RemoteInterstitialTriggers
import com.example.ads.RewardedAdManager
import com.example.analytics.FirebaseKuroAnalytics
import com.example.analytics.KuroAnalytics
import com.google.android.gms.ads.AdRequest
import com.google.android.gms.ads.FullScreenContentCallback
import com.google.android.gms.ads.OnPaidEventListener
import com.google.android.gms.ads.ResponseInfo
import com.google.android.gms.ads.interstitial.InterstitialAd
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class RemoteAdConfigTest {

    private data class LoggedInterstitialDecision(
        val trigger: String,
        val shown: Boolean,
        val blockedReason: String,
        val cooldownSec: Long,
    )

    private class RecordingAnalytics : KuroAnalytics {
        val decisions = mutableListOf<LoggedInterstitialDecision>()
        val rewardedFeatures = mutableListOf<String>()

        override fun logInterstitialDecision(
            trigger: String,
            shown: Boolean,
            blockedReason: String,
            cooldownSec: Long,
        ) {
            decisions += LoggedInterstitialDecision(
                trigger = trigger,
                shown = shown,
                blockedReason = blockedReason,
                cooldownSec = cooldownSec,
            )
        }

        override fun logRewardedCompleted(feature: String) {
            rewardedFeatures += feature
        }
    }

    private class FakeInterstitialAd : InterstitialAd() {
        private var callback: FullScreenContentCallback? = null
        override fun getAdUnitId(): String = "ca-app-pub-3940256099942544/1033173712"
        override fun getFullScreenContentCallback(): FullScreenContentCallback? = callback
        override fun setFullScreenContentCallback(cb: FullScreenContentCallback?) {
            callback = cb
        }
        override fun getOnPaidEventListener(): OnPaidEventListener? = null
        override fun setOnPaidEventListener(listener: OnPaidEventListener?) = Unit
        override fun getPlacementId(): Long = 0L
        override fun setPlacementId(placementId: Long) = Unit
        override fun getResponseInfo(): ResponseInfo = throw UnsupportedOperationException()
        override fun setImmersiveMode(immersiveMode: Boolean) = Unit
        override fun show(activity: Activity) {
            callback?.onAdShowedFullScreenContent()
            callback?.onAdDismissedFullScreenContent()
        }
    }

    @Test
    fun defaults_matchPolicySafeInAppDefaults() {
        val cfg = RemoteAdConfig.DEFAULT
        assertTrue(cfg.adsMasterEnabled)
        assertTrue(cfg.isBannerActive)
        assertTrue(cfg.isNativeActive)
        assertTrue(cfg.isRewardedActive)
        assertTrue(cfg.isInterstitialActive)
        assertEquals(90L, cfg.interstitialCooldownSec)
        assertEquals(120L, cfg.interstitialAfterRewardedSec)
        assertEquals(60L, cfg.interstitialFirstInstallGraceSec)
        assertEquals(30L, cfg.interstitialSessionWarmupSec)
        assertEquals(6, cfg.interstitialSessionCap)
        assertEquals(15, cfg.interstitialDailyCap)
        assertEquals(20L, cfg.interstitialPreloadWindowSec)
        assertEquals(9, cfg.nativeGridInterval)
        assertEquals(5, cfg.detailPagerNativeInterval)
        assertTrue(cfg.appOpenEnabled)
        assertTrue(cfg.isAppOpenActive)
        assertEquals(2, cfg.appOpenMinLaunchCount)
        assertEquals(180L, cfg.appOpenCooldownSec)
        assertEquals(180_000L, cfg.appOpenCooldownMs)
        assertEquals(6, cfg.appOpenDailyCap)
        assertTrue(cfg.appOpenShowOnWarmResume)
        assertTrue(cfg.isTriggerEnabled("apply_static_detail"))
        assertTrue(cfg.isTriggerEnabled("apply_live_wallpaper"))
        assertTrue(cfg.isTriggerEnabled("open_spatial_3d_tab"))
        assertTrue(cfg.isTriggerEnabled("open_matching_tab"))
        assertTrue(cfg.isTriggerEnabled("open_rating_tab"))
        assertTrue(cfg.isTriggerEnabled("open_discover_3d"))
        assertTrue(cfg.isTriggerEnabled("open_collection_matching"))
    }

    @Test
    fun parse_hardClampsBelowPolicyFloorAndAboveMaximum() {
        val belowFloor = RemoteAdConfig.parse(
            getBoolean = { true },
            getLong = { key ->
                when (key) {
                    RemoteAdConfig.KEY_INTERSTITIAL_COOLDOWN_SEC -> 5L
                    RemoteAdConfig.KEY_INTERSTITIAL_AFTER_REWARDED_SEC -> 10L
                    RemoteAdConfig.KEY_INTERSTITIAL_FIRST_INSTALL_GRACE_SEC -> -15L
                    RemoteAdConfig.KEY_INTERSTITIAL_SESSION_WARMUP_SEC -> -10L
                    RemoteAdConfig.KEY_INTERSTITIAL_SESSION_CAP -> -3L
                    RemoteAdConfig.KEY_INTERSTITIAL_DAILY_CAP -> -1L
                    RemoteAdConfig.KEY_INTERSTITIAL_PRELOAD_WINDOW_SEC -> 1L
                    RemoteAdConfig.KEY_NATIVE_GRID_INTERVAL -> 1L
                    RemoteAdConfig.KEY_DETAIL_PAGER_NATIVE_INTERVAL -> 0L
                    RemoteAdConfig.KEY_APP_OPEN_MIN_LAUNCH_COUNT -> 0L
                    RemoteAdConfig.KEY_APP_OPEN_COOLDOWN_SEC -> 10L
                    RemoteAdConfig.KEY_APP_OPEN_DAILY_CAP -> -5L
                    else -> 0L
                }
            },
            getString = { "" },
        )
        assertEquals(60L, belowFloor.interstitialCooldownSec)
        assertEquals(60L, belowFloor.interstitialAfterRewardedSec)
        assertEquals(0L, belowFloor.interstitialFirstInstallGraceSec)
        assertEquals(0L, belowFloor.interstitialSessionWarmupSec)
        assertEquals(0, belowFloor.interstitialSessionCap)
        assertEquals(0, belowFloor.interstitialDailyCap)
        assertEquals(5L, belowFloor.interstitialPreloadWindowSec)
        assertEquals(4, belowFloor.nativeGridInterval)
        assertEquals(3, belowFloor.detailPagerNativeInterval)
        assertEquals(1, belowFloor.appOpenMinLaunchCount)
        assertEquals(60L, belowFloor.appOpenCooldownSec)
        assertEquals(0, belowFloor.appOpenDailyCap)

        val aboveCeiling = RemoteAdConfig.parse(
            getBoolean = { true },
            getLong = { 99_999L },
            getString = { "" },
        )
        assertEquals(600L, aboveCeiling.interstitialCooldownSec)
        assertEquals(600L, aboveCeiling.interstitialAfterRewardedSec)
        assertEquals(600L, aboveCeiling.interstitialFirstInstallGraceSec)
        assertEquals(300L, aboveCeiling.interstitialSessionWarmupSec)
        assertEquals(20, aboveCeiling.interstitialSessionCap)
        assertEquals(50, aboveCeiling.interstitialDailyCap)
        assertEquals(60L, aboveCeiling.interstitialPreloadWindowSec)
        assertEquals(30, aboveCeiling.nativeGridInterval)
        assertEquals(20, aboveCeiling.detailPagerNativeInterval)
        assertEquals(10, aboveCeiling.appOpenMinLaunchCount)
        assertEquals(3600L, aboveCeiling.appOpenCooldownSec)
        assertEquals(30, aboveCeiling.appOpenDailyCap)
    }

    @Test
    fun triggersJson_partialOverrideOnlyDisablesListedKeys() {
        val triggers = RemoteInterstitialTriggers.fromJson(
            """{"rating":false,"discover_3d":false,"apply_static":false}""",
        )
        assertFalse(triggers.rating)
        assertFalse(triggers.isTriggerEnabled("open_rating_tab"))
        assertFalse(triggers.discover3d)
        assertFalse(triggers.isTriggerEnabled("open_discover_3d"))
        assertFalse(triggers.isTriggerEnabled("open_discover_3d_featured"))
        assertFalse(triggers.applyStatic)
        assertFalse(triggers.isTriggerEnabled("apply_static_detail"))
        assertFalse(triggers.isTriggerEnabled("apply_static_setup"))
        assertFalse(triggers.isTriggerEnabled("apply_double_wallpaper"))

        // Unspecified keys stay safely enabled
        assertTrue(triggers.applyLive)
        assertTrue(triggers.isTriggerEnabled("apply_live_wallpaper"))
        assertTrue(triggers.isTriggerEnabled("apply_spatial_3d_wallpaper"))
        assertTrue(triggers.spatial3d)
        assertTrue(triggers.isTriggerEnabled("open_spatial_3d_tab"))
        assertTrue(triggers.matching)
        assertTrue(triggers.isTriggerEnabled("open_matching_tab"))
        assertTrue(triggers.collectionMatching)
        assertTrue(triggers.isTriggerEnabled("open_collection_matching"))
    }

    @Test
    fun triggersJson_malformedOrBlankFallsBackToAllEnabled() {
        val malformed = RemoteInterstitialTriggers.fromJson("{not-valid-json!!!")
        val blank = RemoteInterstitialTriggers.fromJson("   ")
        val nullJson = RemoteInterstitialTriggers.fromJson(null)
        assertEquals(RemoteInterstitialTriggers.ALL_ENABLED, malformed)
        assertEquals(RemoteInterstitialTriggers.ALL_ENABLED, blank)
        assertEquals(RemoteInterstitialTriggers.ALL_ENABLED, nullJson)
    }

    @Test
    fun interstitialManager_respectsKillSwitchPerTriggerDisableAndDynamicCooldown() {
        var nowElapsed = 500_000L
        var nowEpoch = 1_750_000_000_000L
        var loaderCalls = 0
        var activeConfig = RemoteAdConfig(
            adsMasterEnabled = false,
            interstitialFirstInstallGraceSec = 0L,
            interstitialSessionWarmupSec = 0L,
        )
        val analytics = RecordingAnalytics()
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val manager = InterstitialAdManager(
            appContext = null,
            clockMillis = { nowElapsed },
            wallClockMillis = { nowEpoch },
            canRequestAds = { true },
            customAdLoader = { _, onLoaded, _ ->
                loaderCalls += 1
                onLoaded(FakeInterstitialAd())
            },
            customAdShower = { ad, act, cb ->
                ad.fullScreenContentCallback = cb
                ad.show(act)
            },
            adConfigProvider = { activeConfig },
            analytics = analytics,
        )

        // 1. Master kill-switch blocks preload and immediately calls onProceed with remote_disabled
        manager.setCachedAdForTest(FakeInterstitialAd(), nowElapsed)
        assertFalse(manager.shouldPreloadNow())
        assertFalse(manager.canShowAd())
        manager.preload()
        assertEquals(0, loaderCalls)
        assertFalse(manager.hasCachedAdForTest)

        var proceededCount = 0
        val shownWhenMasterOff = manager.tryShowInterstitial(
            activity = activity,
            triggerName = "open_rating_tab",
            onProceed = { proceededCount += 1 },
        )
        assertFalse(shownWhenMasterOff)
        assertEquals(1, proceededCount)
        assertEquals("remote_disabled", analytics.decisions.last().blockedReason)
        assertFalse(analytics.decisions.last().shown)

        // 2. Per-trigger disable blocks rating but allows matching
        activeConfig = RemoteAdConfig(
            adsMasterEnabled = true,
            interstitialEnabled = true,
            interstitialCooldownSec = 150L,
            interstitialFirstInstallGraceSec = 0L,
            interstitialSessionWarmupSec = 0L,
            interstitialTriggers = RemoteInterstitialTriggers(rating = false),
        )
        manager.preload()
        assertEquals(1, loaderCalls)
        assertTrue(manager.hasCachedAdForTest)

        val shownForDisabledTrigger = manager.tryShowInterstitial(
            activity = activity,
            triggerName = "open_rating_tab",
            onProceed = { proceededCount += 1 },
        )
        assertFalse(shownForDisabledTrigger)
        assertEquals(2, proceededCount)
        assertEquals("remote_disabled", analytics.decisions.last().blockedReason)
        // Cached ad should remain available for enabled triggers
        assertTrue(manager.hasCachedAdForTest)

        val shownForEnabledTrigger = manager.tryShowInterstitial(
            activity = activity,
            triggerName = "open_matching_tab",
            onProceed = { proceededCount += 1 },
        )
        assertTrue(shownForEnabledTrigger)
        assertEquals(3, proceededCount)
        assertTrue(analytics.decisions.last().shown)
        assertEquals("shown", analytics.decisions.last().blockedReason)

        // 3. Dynamic 150s cooldown from Remote Config is enforced immediately
        nowElapsed += 100_000L
        nowEpoch += 100_000L
        assertFalse(manager.canShowAd())
        assertEquals(50L, manager.remainingCooldownSeconds())

        nowElapsed += 50_000L
        nowEpoch += 50_000L
        assertTrue(manager.canShowAd())
    }

    @Test
    fun rewardedManager_killSwitchSkipsPreloadAndRunsFallbackImmediately() {
        var loaderCalls = 0
        var activeConfig = RemoteAdConfig(adsMasterEnabled = true, rewardedEnabled = false)
        val manager = RewardedAdManager(
            appContext = null,
            canRequestAds = { true },
            customAdLoader = { _, _, _ -> loaderCalls += 1 },
            adConfigProvider = { activeConfig },
        )

        assertFalse(manager.isAdReady)
        manager.preload()
        assertEquals(0, loaderCalls)

        var fallbackCount = 0
        var rewardCount = 0
        manager.show(
            activity = null,
            onRewardEarned = { rewardCount += 1 },
            onFallback = { fallbackCount += 1 },
            featureName = "original_download",
        )
        assertEquals(1, fallbackCount)
        assertEquals(0, rewardCount)
        assertEquals(0, loaderCalls)

        // Master kill-switch also disables rewarded ads
        activeConfig = RemoteAdConfig(adsMasterEnabled = false, rewardedEnabled = true)
        assertFalse(manager.isAdReady)
        manager.show(
            activity = null,
            onRewardEarned = { rewardCount += 1 },
            onFallback = { fallbackCount += 1 },
        )
        assertEquals(2, fallbackCount)
        assertEquals(0, loaderCalls)
    }

    @Test
    fun fullScreenAdGate_readsDynamicAfterRewardedGapFromProvider() {
        var nowElapsed = 100_000L
        var nowEpoch = 1_750_000_000_000L
        var remoteGapMs = 120_000L
        val gate = FullScreenAdGate(
            appContext = null,
            elapsedClockMillis = { nowElapsed },
            wallClockMillis = { nowEpoch },
            minGapMillisProvider = { remoteGapMs },
        )

        gate.recordFullScreenAdShown()
        nowElapsed += 90_000L
        nowEpoch += 90_000L
        assertEquals(30L, gate.remainingGapSeconds())

        // Remote Config increases gap to 180s -> gate reflects 90s remaining dynamically
        remoteGapMs = 180_000L
        assertEquals(90L, gate.remainingGapSeconds())
    }

    @Test
    fun firebaseAnalyticsAndRemoteConfigManager_safeWhenFirebaseNotInitialized() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val analytics = FirebaseKuroAnalytics(context)
        analytics.warmUp()
        analytics.logScreenView("home")
        analytics.logTabSelected("discover")
        analytics.logWallpaperViewed("Anime", is3D = false, isLive = false, sourceTab = "discover")
        analytics.logWallpaperApplied("static", "both", success = true)
        analytics.logSearchPerformed("search", resultCount = 12, fromSuggestion = true)
        analytics.logInterstitialDecision("open_rating_tab", shown = false, blockedReason = "cooldown", cooldownSec = 45L)
        analytics.logAppOpenDecision("cold_start", shown = false, blockedReason = "launch_count_below_min")
        analytics.logRewardedCompleted("original_download")
        analytics.logRemoteConfigActivated(updated = false, adsMasterEnabled = true, interstitialCooldownSec = 90L)
        analytics.onAdConsentRevoked()

        val configManager = RemoteAdConfigManager(context, analytics)
        configManager.fetchAndActivateAsync()
        assertEquals(RemoteAdConfig.DEFAULT, configManager.current)
    }

    @Test
    fun parseWithDefaults_allStaticSourcesPreserveSafeDefaults() {
        val parsed = RemoteAdConfig.parseWithDefaults(
            getBooleanOrNull = { null },
            getLongOrNull = { null },
            getStringOrNull = { null },
        )

        assertEquals(RemoteAdConfig.DEFAULT, parsed)
        assertTrue(parsed.adsMasterEnabled)
        assertTrue(parsed.bannerEnabled)
        assertTrue(parsed.nativeEnabled)
        assertTrue(parsed.rewardedEnabled)
        assertTrue(parsed.interstitialEnabled)
        assertEquals(90L, parsed.interstitialCooldownSec)
        assertEquals(120L, parsed.interstitialAfterRewardedSec)
        assertEquals(60L, parsed.interstitialFirstInstallGraceSec)
        assertEquals(30L, parsed.interstitialSessionWarmupSec)
        assertEquals(6, parsed.interstitialSessionCap)
        assertEquals(15, parsed.interstitialDailyCap)
        assertEquals(20L, parsed.interstitialPreloadWindowSec)
        assertEquals(9, parsed.nativeGridInterval)
        assertEquals(5, parsed.detailPagerNativeInterval)
        assertTrue(parsed.appOpenEnabled)
        assertEquals(2, parsed.appOpenMinLaunchCount)
        assertEquals(180L, parsed.appOpenCooldownSec)
        assertEquals(6, parsed.appOpenDailyCap)
        assertTrue(parsed.appOpenShowOnWarmResume)
        assertTrue(parsed.isTriggerEnabled("apply_static_detail"))
        assertTrue(parsed.isTriggerEnabled("apply_live_wallpaper"))
        assertTrue(parsed.isTriggerEnabled("open_spatial_3d_tab"))
        assertTrue(parsed.isTriggerEnabled("open_matching_tab"))
        assertTrue(parsed.isTriggerEnabled("open_rating_tab"))
        assertTrue(parsed.isTriggerEnabled("open_discover_3d"))
        assertTrue(parsed.isTriggerEnabled("open_collection_matching"))
    }

    @Test
    fun parseWithDefaults_partialRemoteOnlyOverridesProvidedKeys() {
        val parsed = RemoteAdConfig.parseWithDefaults(
            getBooleanOrNull = { null },
            getLongOrNull = { key ->
                if (key == RemoteAdConfig.KEY_INTERSTITIAL_COOLDOWN_SEC) 120L else null
            },
            getStringOrNull = { null },
        )

        assertEquals(
            RemoteAdConfig.DEFAULT.copy(interstitialCooldownSec = 120L),
            parsed,
        )
        assertEquals(120L, parsed.interstitialCooldownSec)
        assertTrue(parsed.adsMasterEnabled)
        assertTrue(parsed.bannerEnabled)
        assertTrue(parsed.nativeEnabled)
        assertTrue(parsed.rewardedEnabled)
        assertTrue(parsed.interstitialEnabled)
        assertEquals(6, parsed.interstitialSessionCap)
        assertEquals(15, parsed.interstitialDailyCap)
        assertEquals(9, parsed.nativeGridInterval)
        assertEquals(5, parsed.detailPagerNativeInterval)
        assertEquals(RemoteInterstitialTriggers.ALL_ENABLED, parsed.interstitialTriggers)
    }
}
