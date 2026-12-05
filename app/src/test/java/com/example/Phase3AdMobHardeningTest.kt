package com.example

import android.app.Activity
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.ads.AdMobConstants
import com.example.ads.InterstitialAdManager
import com.example.ads.NativeAdManager
import com.google.android.gms.ads.FullScreenContentCallback
import com.google.android.gms.ads.OnPaidEventListener
import com.google.android.gms.ads.ResponseInfo
import com.google.android.gms.ads.interstitial.InterstitialAd
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class Phase3AdMobHardeningTest {

    private class FakeInterstitialAd : InterstitialAd() {
        private var callback: FullScreenContentCallback? = null
        private var paidListener: OnPaidEventListener? = null
        private var placementIdValue: Long = 0L

        override fun getAdUnitId(): String = AdMobConstants.TEST_INTERSTITIAL_UNIT_ID
        override fun getFullScreenContentCallback(): FullScreenContentCallback? = callback
        override fun getOnPaidEventListener(): OnPaidEventListener? = paidListener
        override fun getPlacementId(): Long = placementIdValue
        override fun getResponseInfo(): ResponseInfo = throw UnsupportedOperationException("Not needed")
        override fun setFullScreenContentCallback(cb: FullScreenContentCallback?) {
            callback = cb
        }
        override fun setImmersiveMode(immersiveMode: Boolean) = Unit
        override fun setOnPaidEventListener(listener: OnPaidEventListener?) {
            paidListener = listener
        }
        override fun setPlacementId(placementId: Long) {
            placementIdValue = placementId
        }
        override fun show(activity: Activity) = Unit
    }

    @Test
    fun `interstitial re-entrancy guard ignores double tap while showing so onProceed fires only once`() {
        val activity = Robolectric.buildActivity(Activity::class.java).create().get()
        var elapsed = 1_000_000L
        var epoch = 1_760_000_000_000L
        var activeCallback: FullScreenContentCallback? = null

        val manager = InterstitialAdManager(
            appContext = null,
            firstInstallGraceMillis = 0L,
            clockMillis = { elapsed },
            wallClockMillis = { epoch },
            customAdShower = { _, _, cb ->
                activeCallback = cb
                cb.onAdShowedFullScreenContent()
            },
        )
        manager.setCachedAdForTest(FakeInterstitialAd(), loadedAtMs = elapsed)

        var firstTapProceeds = 0
        var secondTapProceeds = 0

        // First tap claims isShowing lock and presents the interstitial
        val firstShown = manager.tryShowInterstitial(activity, "apply_static_setup") {
            firstTapProceeds++
        }
        assertTrue(firstShown)
        assertTrue(manager.isAdShowing)
        assertNotNull(activeCallback)
        assertEquals(0, firstTapProceeds)

        // Rapid double-tap while interstitial is open MUST be ignored without firing onProceed()
        val secondShown = manager.tryShowInterstitial(activity, "apply_static_setup") {
            secondTapProceeds++
        }
        assertFalse(secondShown)
        assertEquals(0, secondTapProceeds)
        assertEquals(0, firstTapProceeds)

        // Dismissing the ad releases isShowing and invokes firstTapProceeds exactly once
        activeCallback?.onAdDismissedFullScreenContent()
        assertFalse(manager.isAdShowing)
        assertEquals(1, firstTapProceeds)
        assertEquals(0, secondTapProceeds)
        assertEquals(1, manager.sessionShownCount)
        assertEquals(90L, manager.remainingCooldownSeconds())
    }

    @Test
    fun `native ad manager initializes maxCachedSlots at 5 on standard Android context`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val manager = NativeAdManager(appContext = context)
        assertEquals(5, manager.maxCachedSlots)
    }
}
