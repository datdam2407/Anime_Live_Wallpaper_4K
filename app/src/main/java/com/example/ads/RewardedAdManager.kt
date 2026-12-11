package com.example.ads

import android.app.Activity
import android.content.Context
import android.os.SystemClock
import android.util.Log
import com.example.analytics.KuroAnalytics
import com.example.analytics.NoOpKuroAnalytics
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
 * Completely independent from [InterstitialAdManager]'s cooldown policy (still records full-screen
 * impressions into [FullScreenAdGate] to enforce >= 120s gap before any subsequent Interstitial).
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
    private val adConfigProvider: () -> RemoteAdConfig = { RemoteAdConfig.DEFAULT },
    private val analytics: KuroAnalytics = NoOpKuroAnalytics,
) {
    private val stateLock = Any()

    @Volatile
    private var rewardedAd: RewardedAd? = null

    @Volatile
    private var rewardedLoadedAtMs: Long = 0L

    @Volatile
    private var isLoading: Boolean = false

    private val isShowing = AtomicBoolean(false)

    val isAdShowing: Boolean
        get() = isShowing.get()

    private fun isRewardedActiveByRemote(): Boolean = adConfigProvider().isRewardedActive

    val isAdReady: Boolean
        get() {
            if (!isRewardedActiveByRemote() || !canRequestAds()) return false
            discardExpiredAdIfNeeded()
            return rewardedAd != null
        }

    internal fun isCachedAdExpired(
        nowMs: Long = if (rewardedLoadedAtMs > 0L) clockMillis() else 0L,
    ): Boolean {
        val loadedAt = rewardedLoadedAtMs
        if (loadedAt <= 0L) return false
        return (nowMs - loadedAt) >= adMaxAgeMillis
    }

    private fun discardExpiredAdIfNeeded() {
        val expiredAd: RewardedAd? = synchronized(stateLock) {
            if (rewardedLoadedAtMs <= 0L) return@synchronized null
            val nowMs = clockMillis()
            if (isCachedAdExpired(nowMs)) {
                val stale = rewardedAd
                rewardedAd = null
                rewardedLoadedAtMs = 0L
                stale
            } else {
                null
            }
        }
        if (expiredAd != null) {
            runCatching {
                Log.d(TAG, "Discarding expired RewardedAd cached >= ${adMaxAgeMillis / 60_000L}m ago")
            }
            expiredAd.fullScreenContentCallback = null
        }
    }

    /**
     * Clears any cached RewardedAd and resets load state (e.g., on UMP consent revocation).
     */
    fun clearCachedAds() {
        val clearedAd: RewardedAd? = synchronized(stateLock) {
            val existing = rewardedAd
            rewardedAd = null
            rewardedLoadedAtMs = 0L
            isLoading = false
            existing
        }
        clearedAd?.fullScreenContentCallback = null
    }

    fun preload(context: Context? = appContext) {
        if (!isRewardedActiveByRemote()) {
            clearCachedAds()
            return
        }
        if (!canRequestAds()) return
        if (adUnitId.isBlank()) return
        discardExpiredAdIfNeeded()

        val shouldStartLoad = synchronized(stateLock) {
            if (rewardedAd != null || isLoading) {
                false
            } else {
                isLoading = true
                true
            }
        }
        if (!shouldStartLoad) return

        val loader = customAdLoader
        if (loader != null) {
            loader(
                adUnitId,
                { ad ->
                    synchronized(stateLock) {
                        isLoading = false
                        if (!canRequestAds() || !isRewardedActiveByRemote()) {
                            rewardedAd = null
                            rewardedLoadedAtMs = 0L
                        } else {
                            rewardedAd = ad
                            rewardedLoadedAtMs = clockMillis()
                        }
                    }
                },
                { _ ->
                    synchronized(stateLock) {
                        isLoading = false
                        rewardedAd = null
                        rewardedLoadedAtMs = 0L
                    }
                },
            )
            return
        }

        val ctx = context?.applicationContext ?: appContext
        if (ctx == null) {
            synchronized(stateLock) { isLoading = false }
            return
        }
        try {
            val request = AdRequest.Builder().build()
            RewardedAd.load(
                ctx,
                adUnitId,
                request,
                object : RewardedAdLoadCallback() {
                    override fun onAdLoaded(ad: RewardedAd) {
                        synchronized(stateLock) {
                            isLoading = false
                            if (!canRequestAds() || !isRewardedActiveByRemote()) {
                                rewardedAd = null
                                rewardedLoadedAtMs = 0L
                                return
                            }
                            rewardedAd = ad
                            rewardedLoadedAtMs = clockMillis()
                        }
                    }

                    override fun onAdFailedToLoad(loadError: LoadAdError) {
                        synchronized(stateLock) {
                            isLoading = false
                            rewardedAd = null
                            rewardedLoadedAtMs = 0L
                        }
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
            synchronized(stateLock) {
                isLoading = false
                rewardedAd = null
                rewardedLoadedAtMs = 0L
            }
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
        featureName: String = "original_download",
    ) {
        if (!isRewardedActiveByRemote()) {
            clearCachedAds()
            onFallback()
            return
        }
        if (!canRequestAds()) {
            onFallback()
            return
        }
        discardExpiredAdIfNeeded()
        val ad: RewardedAd? = synchronized(stateLock) {
            val cached = rewardedAd
            if (cached == null || activity == null || activity.isFinishing || activity.isDestroyed) {
                null
            } else {
                rewardedAd = null
                rewardedLoadedAtMs = 0L
                cached
            }
        }
        if (ad == null || activity == null || activity.isFinishing || activity.isDestroyed) {
            preload(appContext)
            onFallback()
            return
        }

        val rewardEarned = AtomicBoolean(false)
        val callbackDispatched = AtomicBoolean(false)

        fun dispatchRewardOnce() {
            if (callbackDispatched.compareAndSet(false, true)) {
                analytics.logRewardedCompleted(featureName)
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
                isShowing.set(false)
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
                isShowing.set(false)
                ad.fullScreenContentCallback = null
                runCatching {
                    Log.w(TAG, "Rewarded ad failed to show (code=" + adError.code + "): " + adError.message)
                }
                preload(appContext)
                dispatchFallbackOnce()
            }
        }

        try {
            isShowing.set(true)
            ad.show(activity) {
                rewardEarned.set(true)
            }
        } catch (err: Exception) {
            isShowing.set(false)
            ad.fullScreenContentCallback = null
            runCatching { Log.w(TAG, "Rewarded ad show exception: " + err.message) }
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
        featureName: String = "original_download",
    ) {
        show(
            activity = activity,
            onRewardEarned = onGrantDownload,
            onFallback = onGrantDownload,
            onDismissedWithoutReward = onDismissedWithoutReward,
            featureName = featureName,
        )
    }

    internal fun setLoadedTimestampForTest(loadedAtMs: Long) {
        synchronized(stateLock) {
            rewardedLoadedAtMs = loadedAtMs
        }
    }

    internal fun setCachedAdForTest(ad: RewardedAd?, loadedAtMs: Long = clockMillis()) {
        synchronized(stateLock) {
            rewardedAd = ad
            rewardedLoadedAtMs = if (ad != null) loadedAtMs else 0L
        }
    }

    internal val loadedTimestampForTest: Long
        get() = rewardedLoadedAtMs

    companion object {
        private const val TAG = "RewardedAdManager"
    }
}
