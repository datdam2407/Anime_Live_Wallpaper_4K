package com.example

import android.app.Activity
import android.content.Context
import android.content.SharedPreferences
import androidx.test.core.app.ApplicationProvider
import com.example.ads.AdMobConstants
import com.example.ads.AppOpenAdManager
import com.example.ads.FullScreenAdGate
import com.example.ads.RemoteAdConfig
import com.example.analytics.KuroAnalytics
import com.google.android.gms.ads.FullScreenContentCallback
import com.google.android.gms.ads.OnPaidEventListener
import com.google.android.gms.ads.ResponseInfo
import com.google.android.gms.ads.appopen.AppOpenAd
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AppOpenAdManagerTest {

    private data class LoggedDecision(
        val origin: String,
        val shown: Boolean,
        val blockedReason: String,
    )

    private class RecordingAnalytics : KuroAnalytics {
        val decisions = mutableListOf<LoggedDecision>()

        override fun logAppOpenDecision(
            origin: String,
            shown: Boolean,
            blockedReason: String,
        ) {
            decisions += LoggedDecision(
                origin = origin,
                shown = shown,
                blockedReason = blockedReason,
            )
        }
    }

    private class FakeAppOpenAd(
        private val autoDismissOnShow: Boolean = true,
    ) : AppOpenAd() {
        private var callback: FullScreenContentCallback? = null
        var showCalls: Int = 0
            private set

        override fun getAdUnitId(): String = AdMobConstants.TEST_APP_OPEN_UNIT_ID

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
            showCalls += 1
            callback?.onAdShowedFullScreenContent()
            if (autoDismissOnShow) {
                callback?.onAdDismissedFullScreenContent()
            }
        }

        fun dismissNow() {
            callback?.onAdDismissedFullScreenContent()
        }
    }

    private lateinit var context: Context
    private lateinit var prefs: SharedPreferences
    private lateinit var activity: Activity

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        prefs = context.getSharedPreferences("test_app_open_ads", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        activity = Robolectric.buildActivity(Activity::class.java).setup().get()
    }

    @Test
    fun firstLaunch_withDefaultMinLaunchCount2_skipsAdAndCompletesImmediately() {
        var loaderCalls = 0
        var completeCalls = 0
        val analytics = RecordingAnalytics()
        val manager = AppOpenAdManager(
            appContext = context,
            canRequestAds = { true },
            adConfigProvider = { RemoteAdConfig.DEFAULT },
            analytics = analytics,
            sharedPrefsProvider = { prefs },
            customAdLoader = { _, onLoaded, _ ->
                loaderCalls += 1
                onLoaded(FakeAppOpenAd())
            },
        )

        val count = manager.onColdAppLaunch()
        assertEquals(1, count)
        assertEquals(1, manager.coldLaunchCount)

        manager.preload(context)
        assertEquals(0, loaderCalls)

        manager.showForColdLaunchIfEligible(activity = activity) {
            completeCalls += 1
        }
        assertEquals(1, completeCalls)
        assertEquals(0, loaderCalls)
        assertEquals(1, analytics.decisions.size)
        assertFalse(analytics.decisions.last().shown)
        assertEquals("launch_count_below_min", analytics.decisions.last().blockedReason)
    }

    @Test
    fun secondColdLaunch_afterSimulatedProcessKill_showsAdCompletesAfterDismissAndRecordsFullScreenGate() {
        var nowElapsed = 500_000L
        var nowEpoch = 1_750_000_000_000L
        val analytics = RecordingAnalytics()
        val fullScreenGate = FullScreenAdGate(
            appContext = null,
            elapsedClockMillis = { nowElapsed },
            wallClockMillis = { nowEpoch },
        )

        // Process 1 (1st cold launch) -> increments persisted count to 1, skips showing
        val process1Manager = AppOpenAdManager(
            appContext = context,
            fullScreenAdGate = fullScreenGate,
            canRequestAds = { true },
            adConfigProvider = { RemoteAdConfig.DEFAULT },
            analytics = analytics,
            clockMillis = { nowElapsed },
            wallClockMillis = { nowEpoch },
            sharedPrefsProvider = { prefs },
        )
        assertEquals(1, process1Manager.onColdAppLaunch())
        var p1Completed = 0
        process1Manager.showForColdLaunchIfEligible(activity = activity) { p1Completed += 1 }
        assertEquals(1, p1Completed)
        assertTrue(fullScreenGate.canShowInterstitialAfterAnyFullScreen())

        // Simulate process kill & Process 2 (2nd cold launch) with same SharedPreferences
        nowElapsed += 60_000L
        nowEpoch += 60_000L
        val fakeAd = FakeAppOpenAd(autoDismissOnShow = false)
        var loaderCalls = 0
        val process2Manager = AppOpenAdManager(
            appContext = context,
            fullScreenAdGate = fullScreenGate,
            canRequestAds = { true },
            adConfigProvider = { RemoteAdConfig.DEFAULT },
            analytics = analytics,
            clockMillis = { nowElapsed },
            wallClockMillis = { nowEpoch },
            sharedPrefsProvider = { prefs },
            customAdLoader = { _, onLoaded, _ ->
                loaderCalls += 1
                onLoaded(fakeAd)
            },
            customAdShower = { ad, act, cb ->
                ad.fullScreenContentCallback = cb
                ad.show(act)
            },
        )
        assertEquals(2, process2Manager.onColdAppLaunch())
        process2Manager.preload(context)
        assertEquals(1, loaderCalls)
        assertTrue(process2Manager.hasCachedAdForTest)

        var p2Completed = 0
        process2Manager.showForColdLaunchIfEligible(activity = activity) {
            p2Completed += 1
        }
        assertEquals(1, fakeAd.showCalls)
        assertTrue(process2Manager.isAdShowing)
        assertEquals(0, p2Completed)

        // After ad dismisses, onComplete fires exactly once and FullScreenAdGate blocks immediate Interstitial
        fakeAd.dismissNow()
        assertFalse(process2Manager.isAdShowing)
        assertEquals(1, p2Completed)
        assertTrue(analytics.decisions.last().shown)
        assertEquals("shown", analytics.decisions.last().blockedReason)
        assertFalse(fullScreenGate.canShowInterstitialAfterAnyFullScreen())
    }

    @Test
    fun firstLaunch_whenRemoteConfigSetsMinLaunchCount1_showsAdImmediately() {
        val nowElapsed = 500_000L
        val nowEpoch = 1_750_000_000_000L
        val analytics = RecordingAnalytics()
        val fakeAd = FakeAppOpenAd(autoDismissOnShow = true)
        var loaderCalls = 0
        val remoteConfig = RemoteAdConfig(
            adsMasterEnabled = true,
            appOpenEnabled = true,
            appOpenMinLaunchCount = 1,
            appOpenShowOnWarmResume = false,
        )
        val manager = AppOpenAdManager(
            appContext = context,
            canRequestAds = { true },
            adConfigProvider = { remoteConfig },
            analytics = analytics,
            clockMillis = { nowElapsed },
            wallClockMillis = { nowEpoch },
            sharedPrefsProvider = { prefs },
            customAdLoader = { _, onLoaded, _ ->
                loaderCalls += 1
                onLoaded(fakeAd)
            },
            customAdShower = { ad, act, cb ->
                ad.fullScreenContentCallback = cb
                ad.show(act)
            },
        )

        assertEquals(1, manager.onColdAppLaunch())
        var completed = 0
        manager.showForColdLaunchIfEligible(activity = activity) {
            completed += 1
        }
        assertEquals(1, loaderCalls)
        assertEquals(1, fakeAd.showCalls)
        assertEquals(1, completed)
        assertTrue(analytics.decisions.last().shown)
        assertEquals("shown", analytics.decisions.last().blockedReason)
    }

    @Test
    fun screenRotation_callingOnColdAppLaunchTwiceOnSameInstance_doesNotIncrementCount() {
        val manager = AppOpenAdManager(
            appContext = context,
            sharedPrefsProvider = { prefs },
        )

        val firstCall = manager.onColdAppLaunch()
        val afterRotation = manager.onColdAppLaunch()
        val afterSecondRotation = manager.onColdAppLaunch()

        assertEquals(1, firstCall)
        assertEquals(1, afterRotation)
        assertEquals(1, afterSecondRotation)
        assertEquals(1, manager.coldLaunchCount)
        assertEquals(1, prefs.getInt(AppOpenAdManager.KEY_COLD_LAUNCH_COUNT, 0))
    }

    @Test
    fun suppressNextWarmResumeOnce_blocksExactlyOneForegroundAndAllowsNext() {
        var nowElapsed = 1_000_000L
        var nowEpoch = 1_750_000_000_000L
        val analytics = RecordingAnalytics()
        val fakeAd = FakeAppOpenAd(autoDismissOnShow = true)
        val manager = AppOpenAdManager(
            appContext = context,
            canRequestAds = { true },
            adConfigProvider = {
                RemoteAdConfig(
                    appOpenMinLaunchCount = 1,
                    appOpenCooldownSec = 60L,
                    appOpenShowOnWarmResume = true,
                )
            },
            analytics = analytics,
            clockMillis = { nowElapsed },
            wallClockMillis = { nowEpoch },
            sharedPrefsProvider = { prefs },
            customAdShower = { ad, act, cb ->
                ad.fullScreenContentCallback = cb
                ad.show(act)
            },
        )

        manager.onColdAppLaunch()
        manager.setOnSplashRoute(false)
        manager.setCachedAdForTest(fakeAd, nowElapsed)

        // 1. Suppress before external flow (e.g. Live Wallpaper Picker) -> blocked once
        manager.suppressNextWarmResumeOnce()
        manager.onAppBackgrounded()
        nowElapsed += 20_000L
        nowEpoch += 20_000L
        manager.onAppForegrounded(activity)

        assertEquals(0, fakeAd.showCalls)
        assertEquals("suppressed_external_flow", analytics.decisions.last().blockedReason)
        assertTrue(manager.hasCachedAdForTest)

        // 2. Subsequent genuine background >= 10s -> allowed and shown
        manager.onAppBackgrounded()
        nowElapsed += 20_000L
        nowEpoch += 20_000L
        manager.onAppForegrounded(activity)

        assertEquals(1, fakeAd.showCalls)
        assertTrue(analytics.decisions.last().shown)
        assertEquals("shown", analytics.decisions.last().blockedReason)
    }

    @Test
    fun blocksWhenRemoteDisabledMasterOffCooldownDailyCapOrExpiredAd() {
        var nowElapsed = 2_000_000L
        var nowEpoch = 1_750_000_000_000L
        val analytics = RecordingAnalytics()
        var activeConfig = RemoteAdConfig(
            adsMasterEnabled = true,
            appOpenEnabled = false,
            appOpenMinLaunchCount = 1,
            appOpenCooldownSec = 180L,
            appOpenDailyCap = 2,
            appOpenShowOnWarmResume = true,
        )
        val manager = AppOpenAdManager(
            appContext = context,
            canRequestAds = { true },
            adConfigProvider = { activeConfig },
            analytics = analytics,
            clockMillis = { nowElapsed },
            wallClockMillis = { nowEpoch },
            sharedPrefsProvider = { prefs },
            customAdShower = { ad, act, cb ->
                ad.fullScreenContentCallback = cb
                ad.show(act)
            },
        )
        manager.onColdAppLaunch()
        manager.setOnSplashRoute(false)

        // 1. appOpenEnabled = false -> blocked
        manager.setCachedAdForTest(FakeAppOpenAd(), nowElapsed)
        manager.onAppBackgrounded()
        nowElapsed += 15_000L
        nowEpoch += 15_000L
        manager.onAppForegrounded(activity)
        assertEquals("remote_disabled", analytics.decisions.last().blockedReason)

        // 2. adsMasterEnabled = false -> blocked
        activeConfig = activeConfig.copy(adsMasterEnabled = false, appOpenEnabled = true)
        manager.onAppBackgrounded()
        nowElapsed += 15_000L
        nowEpoch += 15_000L
        manager.onAppForegrounded(activity)
        assertEquals("remote_disabled", analytics.decisions.last().blockedReason)

        // 3. Re-enable -> expired ad (>= 3h50m) is discarded and not shown
        activeConfig = activeConfig.copy(adsMasterEnabled = true, appOpenEnabled = true)
        val expiredAd = FakeAppOpenAd()
        manager.setCachedAdForTest(expiredAd, nowElapsed)
        manager.onAppBackgrounded()
        nowElapsed += AdMobConstants.APP_OPEN_AD_MAX_AGE_MS
        nowEpoch += AdMobConstants.APP_OPEN_AD_MAX_AGE_MS
        manager.onAppForegrounded(activity)
        assertEquals(0, expiredAd.showCalls)
        assertEquals("not_ready", analytics.decisions.last().blockedReason)

        // 4. Fresh ad #1 shows -> immediate second warm resume within 180s blocked by cooldown
        val freshAd1 = FakeAppOpenAd()
        manager.setCachedAdForTest(freshAd1, nowElapsed)
        manager.onAppBackgrounded()
        nowElapsed += 15_000L
        nowEpoch += 15_000L
        manager.onAppForegrounded(activity)
        assertEquals(1, freshAd1.showCalls)
        assertTrue(analytics.decisions.last().shown)

        val freshAdDuringCooldown = FakeAppOpenAd()
        manager.setCachedAdForTest(freshAdDuringCooldown, nowElapsed)
        manager.onAppBackgrounded()
        nowElapsed += 60_000L
        nowEpoch += 60_000L
        manager.onAppForegrounded(activity)
        assertEquals(0, freshAdDuringCooldown.showCalls)
        assertEquals("cooldown", analytics.decisions.last().blockedReason)

        // 5. After cooldown expires -> fresh ad #2 shows -> hits dailyCap = 2 -> ad #3 blocked by daily_cap
        nowElapsed += 120_000L
        nowEpoch += 120_000L
        manager.onAppBackgrounded()
        nowElapsed += 15_000L
        nowEpoch += 15_000L
        manager.onAppForegrounded(activity)
        assertEquals(1, freshAdDuringCooldown.showCalls)
        assertTrue(analytics.decisions.last().shown)

        val freshAdAtCap = FakeAppOpenAd()
        manager.setCachedAdForTest(freshAdAtCap, nowElapsed)
        manager.onAppBackgrounded()
        nowElapsed += 200_000L
        nowEpoch += 200_000L
        manager.onAppForegrounded(activity)
        assertEquals(0, freshAdAtCap.showCalls)
        assertEquals("daily_cap", analytics.decisions.last().blockedReason)
    }
}
