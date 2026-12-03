package com.example.ads

import android.app.Activity
import android.content.Context
import android.os.SystemClock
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
 * Completely independent from [InterstitialAdManager]'s cooldown policy.
 * Always provides a graceful fallback: if no ad is loaded, consent is denied, or if the ad fails
 * to show, [onFallback] is triggered immediately so the user is never blocked from downloading.
 */
class RewardedAdManager(
    private val appContext: Context?,
    private val adUnitId: String = BuildConfig.ADMOB_REWARDED_AD_UNIT_ID,
    private val fullScreenAdGate: FullScreenAdGate? = null,
    private val canRequestAds: () -> Boolean = { true },
    private val adMaxAgeMillis: Long = AdMobConstants.REWARDED_AD_MAX_AGE_MS,
    private val clockMillis: () -> Long = { SystemClock.elapsedRealtime() },
    private val customAdLoader: ((String, (RewardedAd) -> Unit, (LoadAdError?) -> Unit) -> Unit)? = null,
) {
    private var rewardedAd: RewardedAd? = null
    private var rewardedLoadedAtMs: Long = 0L
    private var isLoading: Boolean = false

    val isAdReady: Boolean
        get() {
            if (!canRequestAds()) return false
            discardExpiredAdIfNeeded()
            return rewardedAd != null
        }

    internal fun isCachedAdExpired(
        nowMs: Long = if (rewardedLoadedAtMs > 0L) clockMillis() else 0L,
    ): Boolean {
        if (rewardedLoadedAtMs <= 0L) return false
        return (nowMs - rewardedLoadedAtMs) >= adMaxAgeMillis
    }

    private fun discardExpiredAdIfNeeded() {
        if (rewardedLoadedAtMs <= 0L) return
        val nowMs = clockMillis()
        if (isCachedAdExpired(nowMs)) {
            if (rewardedAd != null) {
                runCatching {
                    Log.d(TAG, "Discarding expired RewardedAd cached >= ${adMaxAgeMillis / 60_000L}m ago")
                }
                rewardedAd?.fullScreenContentCallback = null
                rewardedAd = null
            }
            rewardedLoadedAtMs = 0L
        }
    }

    /**
     * Clears any cached RewardedAd and resets load state (e.g., on UMP consent revocation).
     */
    fun clearCachedAds() {
        rewardedAd?.fullScreenContentCallback = null
        rewardedAd = null
        rewardedLoadedAtMs = 0L
        isLoading = false
    }

    fun preload(context: Context? = appContext) {
        if (!canRequestAds()) return
        discardExpiredAdIfNeeded()
        if (rewardedAd != null || isLoading) return
        if (adUnitId.isBlank()) return

        val loader = customAdLoader
        if (loader != null) {
            isLoading = true
            loader(
                adUnitId,
                { ad ->
                    isLoading = false
                    if (!canRequestAds()) {
                        rewardedAd = null
                        rewardedLoadedAtMs = 0L
                    } else {
                        rewardedAd = ad
                        rewardedLoadedAtMs = clockMillis()
                    }
                },
                { _ ->
                    isLoading = false
                    rewardedAd = null
                    rewardedLoadedAtMs = 0L
                },
            )
            return
        }

        val ctx = context?.applicationContext ?: appContext ?: return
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
                        if (!canRequestAds()) {
                            rewardedAd = null
                            rewardedLoadedAtMs = 0L
                            return
                        }
                        rewardedAd = ad
                        rewardedLoadedAtMs = clockMillis()
                    }

                    override fun onAdFailedToLoad(loadError: LoadAdError) {
                        isLoading = false
                        rewardedAd = null
                        rewardedLoadedAtMs = 0L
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
            rewardedLoadedAtMs = 0L
            runCatching { Log.w(TAG, "Rewarded ad preload exception: ${err.message}") }
        }
    }

    /**
     * Shows a preloaded [RewardedAd] when available:
     * - If UMP consent forbids ad requests, [onFallback] runs immediately without calling [preload].
     * - Discards cached ads older than 55 minutes before showing.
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
        if (!canRequestAds()) {
            onFallback()
            return
        }
        discardExpiredAdIfNeeded()
        val ad = rewardedAd
        if (ad == null || activity == null || activity.isFinishing || activity.isDestroyed) {
            preload(appContext)
            onFallback()
            return
        }

        rewardedAd = null
        rewardedLoadedAtMs = 0L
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
                ad.fullScreenContentCallback = null
                fullScreenAdGate?.recordFullScreenAdShown()
                preload(appContext)
                if (rewardEarned.get()) {
                    dispatchRewardOnce()
                } else if (callbackDispatched.compareAndSet(false, true)) {
                    onDismissedWithoutReward()
                }
            }

            override fun onAdFailedToShowFullScreenContent(adError: AdError) {
                ad.fullScreenContentCallback = null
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
            ad.fullScreenContentCallback = null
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

    internal fun setLoadedTimestampForTest(loadedAtMs: Long) {
        rewardedLoadedAtMs = loadedAtMs
    }

    internal fun setCachedAdForTest(ad: RewardedAd?, loadedAtMs: Long = clockMillis()) {
        rewardedAd = ad
        rewardedLoadedAtMs = if (ad != null) loadedAtMs else 0L
    }

    internal val loadedTimestampForTest: Long
        get() = rewardedLoadedAtMs

    companion object {
        private const val TAG = "RewardedAdManager"
    }
}
