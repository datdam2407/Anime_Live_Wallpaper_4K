package com.example.ads

import android.app.Activity
import android.content.Context
import android.util.Log
import com.google.android.gms.ads.AdError
import com.google.android.gms.ads.AdRequest
import com.google.android.gms.ads.FullScreenContentCallback
import com.google.android.gms.ads.LoadAdError
import com.google.android.gms.ads.rewarded.RewardedAd
import com.google.android.gms.ads.rewarded.RewardedAdLoadCallback
import com.kuroanimelivewallpapers.app.BuildConfig
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Manages AdMob Rewarded Ads for unlocking full Original-resolution wallpaper downloads.
 *
 * Completely independent from [InterstitialAdManager]'s 200-second cooldown policy.
 * Always provides a graceful fallback: if no ad is loaded, or if the ad fails to show,
 * [onGrantDownload] is triggered immediately so the user is never blocked from downloading.
 */
class RewardedAdManager(
    private val appContext: Context?,
    private val adUnitId: String = BuildConfig.ADMOB_REWARDED_AD_UNIT_ID,
    private val fullScreenAdGate: FullScreenAdGate? = null,
) {
    private var rewardedAd: RewardedAd? = null
    private var isLoading: Boolean = false

    val isAdReady: Boolean
        get() = rewardedAd != null

    fun preload(context: Context? = appContext) {
        val ctx = context?.applicationContext ?: appContext ?: return
        if (rewardedAd != null || isLoading) return
        if (adUnitId.isBlank()) return

        isLoading = true
        try {
            val request = AdRequest.Builder().build()
            RewardedAd.load(
                ctx,
                adUnitId,
                request,
                object : RewardedAdLoadCallback() {
                    override fun onAdLoaded(ad: RewardedAd) {
                        isLoading = false
                        rewardedAd = ad
                    }

                    override fun onAdFailedToLoad(loadError: LoadAdError) {
                        isLoading = false
                        rewardedAd = null
                        runCatching {
                            Log.w(
                                TAG,
                                "Rewarded ad failed to load (code=${loadError.code}): ${loadError.message}",
                            )
                        }
                    }
                },
            )
        } catch (err: Exception) {
            isLoading = false
            rewardedAd = null
            runCatching { Log.w(TAG, "Rewarded ad preload exception: ${err.message}") }
        }
    }

    /**
     * Shows a preloaded [RewardedAd] when available:
     * - If the user earns the reward, [onRewardEarned] runs automatically once the ad closes.
     * - If no ad is ready, the Activity is unavailable, or showing fails, [onFallback] runs
     *   immediately (graceful fallback) and a background preload is scheduled for next time.
     * - Does NOT interact with or reset [InterstitialAdManager]'s cooldown timer.
     */
    fun show(
        activity: Activity?,
        onRewardEarned: () -> Unit,
        onFallback: () -> Unit,
        onDismissedWithoutReward: () -> Unit = {},
    ) {
        val ad = rewardedAd
        if (ad == null || activity == null || activity.isFinishing || activity.isDestroyed) {
            preload(appContext)
            onFallback()
            return
        }

        rewardedAd = null
        val rewardEarned = AtomicBoolean(false)
        val callbackDispatched = AtomicBoolean(false)

        fun dispatchRewardOnce() {
            if (callbackDispatched.compareAndSet(false, true)) {
                onRewardEarned()
            }
        }

        fun dispatchFallbackOnce() {
            if (callbackDispatched.compareAndSet(false, true)) {
                onFallback()
            }
        }

        ad.fullScreenContentCallback = object : FullScreenContentCallback() {
            override fun onAdShowedFullScreenContent() {
                fullScreenAdGate?.recordFullScreenAdShown()
            }

            override fun onAdDismissedFullScreenContent() {
                fullScreenAdGate?.recordFullScreenAdShown()
                preload(appContext)
                if (rewardEarned.get()) {
                    dispatchRewardOnce()
                } else if (callbackDispatched.compareAndSet(false, true)) {
                    onDismissedWithoutReward()
                }
            }

            override fun onAdFailedToShowFullScreenContent(adError: AdError) {
                runCatching {
                    Log.w(TAG, "Rewarded ad failed to show (code=${adError.code}): ${adError.message}")
                }
                preload(appContext)
                dispatchFallbackOnce()
            }
        }

        try {
            ad.show(activity) {
                rewardEarned.set(true)
            }
        } catch (err: Exception) {
            runCatching { Log.w(TAG, "Rewarded ad show exception: ${err.message}") }
            preload(appContext)
            dispatchFallbackOnce()
        }
    }

    /**
     * Convenience overload where reward completion and ad-unavailable fallback share [onGrantDownload].
     */
    fun showOrFallback(
        activity: Activity?,
        onGrantDownload: () -> Unit,
        onDismissedWithoutReward: () -> Unit = {},
    ) {
        show(
            activity = activity,
            onRewardEarned = onGrantDownload,
            onFallback = onGrantDownload,
            onDismissedWithoutReward = onDismissedWithoutReward,
        )
    }

    companion object {
        private const val TAG = "RewardedAdManager"
    }
}
