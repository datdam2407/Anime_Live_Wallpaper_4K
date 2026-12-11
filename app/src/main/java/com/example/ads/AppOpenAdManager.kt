package com.example.ads

import android.app.Activity
import android.content.Context
import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import com.example.analytics.KuroAnalytics
import com.example.analytics.NoOpKuroAnalytics
import com.google.android.gms.ads.AdError
import com.google.android.gms.ads.AdRequest
import com.google.android.gms.ads.FullScreenContentCallback
import com.google.android.gms.ads.LoadAdError
import com.google.android.gms.ads.appopen.AppOpenAd
import com.kuroanimelivewallpapers.app.BuildConfig
import java.lang.ref.WeakReference
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Policy-compliant Google AdMob App Open Ad manager controlled by [RemoteAdConfig].
 *
 * Key guarantees:
 * - Default policy: skips 1st cold launch (`appOpenMinLaunchCount = 2`); user must kill the
 *   process and re-open the app (2nd cold launch onward) before App Open Ads are requested/shown.
 *   Remotely overridable to `1` via Firebase Remote Config (`app_open_min_launch_count`).
 * - Uses the 4-argument `AppOpenAd.load(context, adUnitId, adRequest, callback)` API required by
 *   `play-services-ads 25.5.0`.
 * - Enforces AdMob 4-hour expiry (3h 50m safety window), cooldown, rolling 24h daily cap,
 *   cross-format [FullScreenAdGate], UMP consent, Splash route protection, >= 10s background
 *   threshold for warm resume, and one-shot external-flow suppression (system pickers, share sheet,
 *   permission dialogs, browser/UMP forms).
 * - Never overlaps with an active Interstitial or Rewarded Ad.
 */
class AppOpenAdManager(
    private val appContext: Context?,
    private val adUnitId: String = BuildConfig.ADMOB_APP_OPEN_AD_UNIT_ID,
    private val fullScreenAdGate: FullScreenAdGate? = null,
    private val canRequestAds: () -> Boolean = { true },
    private val isOtherFullScreenAdShowing: () -> Boolean = { false },
    private val adConfigProvider: () -> RemoteAdConfig = { RemoteAdConfig.DEFAULT },
    private val analytics: KuroAnalytics = NoOpKuroAnalytics,
    private val clockMillis: () -> Long = { SystemClock.elapsedRealtime() },
    private val wallClockMillis: () -> Long = { System.currentTimeMillis() },
    private val sharedPrefsProvider: (() -> SharedPreferences?)? = null,
    private val customAdLoader: ((String, (AppOpenAd) -> Unit, (LoadAdError?) -> Unit) -> Unit)? = null,
    private val customAdShower: ((AppOpenAd, Activity, FullScreenContentCallback) -> Unit)? = null,
) {
    private data class PendingColdStartWait(
        val activityRef: WeakReference<Activity>,
        val onComplete: () -> Unit,
        val timeoutRunnable: Runnable?,
    )

    private val applicationContext: Context? = appContext?.applicationContext
    private val stateLock = Any()

    private val prefs: SharedPreferences? by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        sharedPrefsProvider?.invoke()
            ?: applicationContext?.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }

    private val mainHandler: Handler? by lazy {
        runCatching { Looper.getMainLooper()?.let { Handler(it) } }.getOrNull()
    }

    @Volatile
    private var prefsLoaded: Boolean = appContext == null && sharedPrefsProvider == null

    private var persistedColdLaunchCount: Int = 0

    @Volatile
    private var lastShownElapsedMs: Long? = null

    @Volatile
    private var lastShownEpochMs: Long = 0L

    private val dailyTimestamps = ArrayDeque<Long>()

    @Volatile
    private var cachedAd: AppOpenAd? = null

    @Volatile
    private var cachedAdLoadedAtMs: Long = 0L

    @Volatile
    private var isLoading: Boolean = false

    private val isShowing = AtomicBoolean(false)
    private val coldLaunchRecorded = AtomicBoolean(false)
    private val coldStartHandled = AtomicBoolean(false)
    private val suppressNextWarmResume = AtomicBoolean(false)

    @Volatile
    private var isOnSplashRoute: Boolean = false

    @Volatile
    private var lastBackgroundedAtElapsedMs: Long? = null

    private var pendingColdStartWait: PendingColdStartWait? = null

    val coldLaunchCount: Int
        get() {
            ensurePrefsLoaded()
            return synchronized(stateLock) { persistedColdLaunchCount }
        }

    val isAdShowing: Boolean
        get() = isShowing.get()

    internal val hasCachedAdForTest: Boolean
        get() = synchronized(stateLock) { cachedAd != null }

    /**
     * Preloads SharedPreferences off the Main thread during startup so subsequent checks on Main
     * are pure memory reads without StrictMode disk violations.
     */
    fun warmUp() {
        ensurePrefsLoaded()
    }

    private fun ensurePrefsLoaded() {
        if (prefsLoaded) return
        synchronized(stateLock) {
            if (prefsLoaded) return
            val sp = prefs
            if (sp != null) {
                val storedLaunchCount = sp.getInt(KEY_COLD_LAUNCH_COUNT, 0).coerceAtLeast(0)
                if (persistedColdLaunchCount == 0 && storedLaunchCount > 0) {
                    persistedColdLaunchCount = storedLaunchCount
                }
                val storedLastEpoch = sp.getLong(KEY_LAST_APP_OPEN_EPOCH_MS, 0L)
                if (lastShownEpochMs == 0L && storedLastEpoch > 0L) {
                    lastShownEpochMs = storedLastEpoch
                }
                val rawCsv = sp.getString(KEY_DAILY_TIMESTAMPS_CSV, "").orEmpty()
                if (rawCsv.isNotBlank() && dailyTimestamps.isEmpty()) {
                    rawCsv.split(",")
                        .asSequence()
                        .mapNotNull { token -> token.trim().toLongOrNull() }
                        .filter { ts -> ts > 0L }
                        .sorted()
                        .forEach { ts -> dailyTimestamps.addLast(ts) }
                }
            }
            prefsLoaded = true
        }
    }

    /**
     * Records a cold process launch once per process lifetime.
     * Calling this again on Activity recreation (e.g. screen rotation) is a no-op and returns
     * the existing persisted count without incrementing.
     */
    fun onColdAppLaunch(): Int {
        ensurePrefsLoaded()
        if (!coldLaunchRecorded.compareAndSet(false, true)) {
            return coldLaunchCount
        }
        val updatedCount = synchronized(stateLock) {
            persistedColdLaunchCount = (persistedColdLaunchCount + 1).coerceAtLeast(1)
            persistedColdLaunchCount
        }
        prefs?.edit()?.putInt(KEY_COLD_LAUNCH_COUNT, updatedCount)?.apply()
        return updatedCount
    }

    fun setOnSplashRoute(onSplash: Boolean) {
        isOnSplashRoute = onSplash
    }

    /**
     * Suppresses the very next warm-resume App Open Ad check (e.g. when returning from a system
     * wallpaper picker, share sheet, permission dialog, browser, or UMP privacy form).
     */
    fun suppressNextWarmResumeOnce() {
        suppressNextWarmResume.set(true)
    }

    /**
     * Clears any cached App Open Ad and resets load state (e.g., on UMP consent revocation or
     * Remote Config kill-switch).
     */
    fun clearCachedAds() {
        val clearedAd: AppOpenAd?
        val canceledWait: PendingColdStartWait?
        synchronized(stateLock) {
            clearedAd = cachedAd
            cachedAd = null
            cachedAdLoadedAtMs = 0L
            isLoading = false
            canceledWait = pendingColdStartWait
            pendingColdStartWait = null
        }
        clearedAd?.fullScreenContentCallback = null
        if (canceledWait != null) {
            canceledWait.timeoutRunnable?.let { runnable ->
                mainHandler?.removeCallbacks(runnable)
            }
            canceledWait.onComplete()
        }
    }

    private fun isCachedAdExpiredLocked(nowElapsedMs: Long): Boolean {
        val loadedAt = cachedAdLoadedAtMs
        if (loadedAt <= 0L) return false
        return nowElapsedMs < loadedAt || (nowElapsedMs - loadedAt) >= AdMobConstants.APP_OPEN_AD_MAX_AGE_MS
    }

    private fun discardExpiredAdIfNeeded(nowElapsedMs: Long = clockMillis()) {
        val expiredAd: AppOpenAd? = synchronized(stateLock) {
            if (cachedAd == null) return@synchronized null
            if (isCachedAdExpiredLocked(nowElapsedMs)) {
                val stale = cachedAd
                cachedAd = null
                cachedAdLoadedAtMs = 0L
                stale
            } else {
                null
            }
        }
        if (expiredAd != null) {
            runCatching { Log.d(TAG, "Discarded expired AppOpenAd cached >= 3h50m ago") }
            expiredAd.fullScreenContentCallback = null
        }
    }

    private fun pruneDailyTimestampsLocked(nowEpochMs: Long) {
        while (dailyTimestamps.isNotEmpty()) {
            val oldest = dailyTimestamps.first()
            // Fail-closed: only prune timestamps strictly older than 24h in the past.
            // If wall clock rolled backwards (oldest > nowEpochMs), keep the entry.
            if (nowEpochMs >= oldest && (nowEpochMs - oldest) >= DAILY_WINDOW_MS) {
                dailyTimestamps.removeFirst()
            } else {
                break
            }
        }
    }

    private fun isAtDailyCapLocked(nowEpochMs: Long, dailyCap: Int): Boolean {
        if (dailyCap <= 0) return true
        pruneDailyTimestampsLocked(nowEpochMs)
        return dailyTimestamps.size >= dailyCap
    }

    private fun remainingCooldownMillis(
        nowElapsedMs: Long,
        nowEpochMs: Long,
        cooldownMs: Long,
    ): Long {
        if (cooldownMs <= 0L) return 0L
        ensurePrefsLoaded()
        var persistAdjustedEpoch: Long? = null
        val remaining = synchronized(stateLock) {
            val elapsedAnchor = lastShownElapsedMs
            if (elapsedAnchor != null) {
                if (nowElapsedMs < elapsedAnchor) {
                    lastShownElapsedMs = nowElapsedMs
                    return@synchronized cooldownMs
                }
                return@synchronized (cooldownMs - (nowElapsedMs - elapsedAnchor)).coerceAtLeast(0L)
            }

            val epochAnchor = lastShownEpochMs
            if (epochAnchor > 0L) {
                if (nowEpochMs < epochAnchor) {
                    // Fail-closed on NTP/system clock rollback
                    lastShownElapsedMs = nowElapsedMs
                    lastShownEpochMs = nowEpochMs
                    persistAdjustedEpoch = nowEpochMs
                    return@synchronized cooldownMs
                }
                return@synchronized (cooldownMs - (nowEpochMs - epochAnchor)).coerceAtLeast(0L)
            }
            0L
        }
        persistAdjustedEpoch?.let { adjusted ->
            prefs?.edit()?.putLong(KEY_LAST_APP_OPEN_EPOCH_MS, adjusted)?.apply()
        }
        return remaining
    }

    private fun recordImpression(
        nowElapsedMs: Long,
        nowEpochMs: Long,
    ) {
        val serializedCsv: String = synchronized(stateLock) {
            lastShownElapsedMs = nowElapsedMs
            lastShownEpochMs = nowEpochMs
            prefsLoaded = true
            pruneDailyTimestampsLocked(nowEpochMs)
            dailyTimestamps.addLast(nowEpochMs)
            while (dailyTimestamps.size > MAX_PERSISTED_TIMESTAMPS) {
                dailyTimestamps.removeFirst()
            }
            dailyTimestamps.joinToString(",")
        }
        prefs?.edit()
            ?.putLong(KEY_LAST_APP_OPEN_EPOCH_MS, nowEpochMs)
            ?.putString(KEY_DAILY_TIMESTAMPS_CSV, serializedCsv)
            ?.apply()
        fullScreenAdGate?.recordFullScreenAdShown(
            nowElapsedMs = nowElapsedMs,
            nowEpochMs = nowEpochMs,
        )
    }

    private fun evaluateCommonEligibility(
        activity: Activity?,
        nowElapsedMs: Long,
        nowEpochMs: Long,
        config: RemoteAdConfig,
    ): String? {
        ensurePrefsLoaded()
        if (!config.isAppOpenActive) return "remote_disabled"
        if (!canRequestAds()) return "no_consent"
        val currentLaunches = synchronized(stateLock) { persistedColdLaunchCount }
        if (currentLaunches < config.appOpenMinLaunchCount) return "launch_count_below_min"
        if (activity == null || activity.isFinishing || activity.isDestroyed) return "invalid_activity"
        if (isShowing.get() || isOtherFullScreenAdShowing()) return "other_ad_showing"
        if (fullScreenAdGate?.canShowInterstitialAfterAnyFullScreen(
                nowElapsedMs = nowElapsedMs,
                nowEpochMs = nowEpochMs,
            ) == false
        ) {
            return "fullscreen_gate"
        }
        if (remainingCooldownMillis(nowElapsedMs, nowEpochMs, config.appOpenCooldownMs) > 0L) {
            return "cooldown"
        }
        val atDailyCap = synchronized(stateLock) {
            isAtDailyCapLocked(nowEpochMs, config.appOpenDailyCap)
        }
        if (atDailyCap) return "daily_cap"
        return null
    }

    /**
     * Preloads an [AppOpenAd] when eligible.
     * Skips network requests if disabled remotely, consent is missing, launch count has not
     * reached `appOpenMinLaunchCount`, or the rolling 24h daily cap is already reached.
     */
    fun preload(context: Context? = appContext) {
        ensurePrefsLoaded()
        val config = adConfigProvider()
        if (!config.isAppOpenActive) {
            clearCachedAds()
            return
        }
        if (!canRequestAds()) return
        if (adUnitId.isBlank()) return
        val nowElapsedMs = clockMillis()
        val nowEpochMs = wallClockMillis()
        val currentLaunches = synchronized(stateLock) { persistedColdLaunchCount }
        if (currentLaunches < config.appOpenMinLaunchCount) return
        val atDailyCap = synchronized(stateLock) {
            isAtDailyCapLocked(nowEpochMs, config.appOpenDailyCap)
        }
        if (atDailyCap) return

        discardExpiredAdIfNeeded(nowElapsedMs)

        val shouldStartLoad = synchronized(stateLock) {
            if (cachedAd != null || isLoading || isShowing.get()) {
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
                { ad -> onAdLoadedInternal(ad) },
                { err -> onAdFailedToLoadInternal(err) },
            )
            return
        }

        val safeContext = context?.applicationContext ?: applicationContext
        if (safeContext == null) {
            synchronized(stateLock) { isLoading = false }
            return
        }

        try {
            val adRequest = AdRequest.Builder().build()
            AppOpenAd.load(
                safeContext,
                adUnitId,
                adRequest,
                object : AppOpenAd.AppOpenAdLoadCallback() {
                    override fun onAdLoaded(ad: AppOpenAd) {
                        onAdLoadedInternal(ad)
                    }

                    override fun onAdFailedToLoad(loadError: LoadAdError) {
                        onAdFailedToLoadInternal(loadError)
                    }
                },
            )
        } catch (err: Exception) {
            runCatching { Log.w(TAG, "App Open ad preload exception: " + err.message) }
            onAdFailedToLoadInternal(null)
        }
    }

    private fun onAdLoadedInternal(ad: AppOpenAd) {
        val waiter: PendingColdStartWait?
        val stored: Boolean
        synchronized(stateLock) {
            isLoading = false
            if (!canRequestAds() || !adConfigProvider().isAppOpenActive) {
                cachedAd = null
                cachedAdLoadedAtMs = 0L
                stored = false
            } else {
                cachedAd = ad
                cachedAdLoadedAtMs = clockMillis()
                stored = true
            }
            waiter = pendingColdStartWait
            pendingColdStartWait = null
        }

        if (waiter != null) {
            waiter.timeoutRunnable?.let { runnable -> mainHandler?.removeCallbacks(runnable) }
            if (!stored) {
                analytics.logAppOpenDecision(ORIGIN_COLD_START, shown = false, blockedReason = "remote_disabled")
                waiter.onComplete()
                return
            }
            val act = waiter.activityRef.get()
            val nowElapsed = clockMillis()
            val nowEpoch = wallClockMillis()
            val blockedReason = evaluateCommonEligibility(act, nowElapsed, nowEpoch, adConfigProvider())
            if (blockedReason != null || act == null) {
                analytics.logAppOpenDecision(
                    ORIGIN_COLD_START,
                    shown = false,
                    blockedReason = blockedReason ?: "invalid_activity",
                )
                waiter.onComplete()
                return
            }
            showAdInternal(
                activity = act,
                origin = ORIGIN_COLD_START,
                onAfterFlow = waiter.onComplete,
            )
        }
    }

    private fun onAdFailedToLoadInternal(loadError: LoadAdError?) {
        val waiter: PendingColdStartWait?
        synchronized(stateLock) {
            isLoading = false
            cachedAd = null
            cachedAdLoadedAtMs = 0L
            waiter = pendingColdStartWait
            pendingColdStartWait = null
        }
        if (loadError != null) {
            runCatching {
                Log.w(TAG, "App Open ad failed to load (code=" + loadError.code + "): " + loadError.message)
            }
        }
        if (waiter != null) {
            waiter.timeoutRunnable?.let { runnable -> mainHandler?.removeCallbacks(runnable) }
            analytics.logAppOpenDecision(ORIGIN_COLD_START, shown = false, blockedReason = "load_failed")
            waiter.onComplete()
        }
    }

    /**
     * Attempts to show an App Open Ad at the end of Splash on cold start.
     *
     * Guarantees [onComplete] is invoked **exactly once** on every code path:
     * - If ineligible (e.g., 1st launch with default `min_launch_count = 2`, disabled remotely,
     *   cooldown, daily cap, no consent): invokes [onComplete] immediately (0ms wait).
     * - If eligible and ad is already cached and fresh: shows immediately and invokes [onComplete]
     *   after ad dismissal/failure.
     * - If eligible and ad is still loading: waits up to [maxWaitMs] (default 2.5s), then proceeds
     *   to Home if not yet loaded.
     */
    fun showForColdLaunchIfEligible(
        activity: Activity?,
        maxWaitMs: Long = AdMobConstants.APP_OPEN_COLD_START_WAIT_TIMEOUT_MS,
        onComplete: () -> Unit,
    ) {
        val dispatched = AtomicBoolean(false)
        fun completeOnce() {
            if (dispatched.compareAndSet(false, true)) {
                onComplete()
            }
        }

        if (!coldStartHandled.compareAndSet(false, true)) {
            completeOnce()
            return
        }

        val config = adConfigProvider()
        val nowElapsed = clockMillis()
        val nowEpoch = wallClockMillis()
        val blockedReason = evaluateCommonEligibility(activity, nowElapsed, nowEpoch, config)
        if (blockedReason != null || activity == null) {
            analytics.logAppOpenDecision(
                origin = ORIGIN_COLD_START,
                shown = false,
                blockedReason = blockedReason ?: "invalid_activity",
            )
            completeOnce()
            return
        }

        discardExpiredAdIfNeeded(nowElapsed)

        val hasFreshAd = synchronized(stateLock) { cachedAd != null }
        if (hasFreshAd) {
            showAdInternal(
                activity = activity,
                origin = ORIGIN_COLD_START,
                onAfterFlow = ::completeOnce,
            )
            return
        }

        if (maxWaitMs <= 0L) {
            analytics.logAppOpenDecision(ORIGIN_COLD_START, shown = false, blockedReason = "not_ready")
            preload(appContext)
            completeOnce()
            return
        }

        val timeoutRunnable = Runnable {
            val timedOutWaiter = synchronized(stateLock) {
                val current = pendingColdStartWait
                pendingColdStartWait = null
                current
            }
            if (timedOutWaiter != null) {
                analytics.logAppOpenDecision(
                    origin = ORIGIN_COLD_START,
                    shown = false,
                    blockedReason = "cold_start_timeout",
                )
                timedOutWaiter.onComplete()
            }
        }

        val waiter = PendingColdStartWait(
            activityRef = WeakReference(activity),
            onComplete = ::completeOnce,
            timeoutRunnable = timeoutRunnable,
        )
        synchronized(stateLock) {
            pendingColdStartWait = waiter
        }

        preload(appContext)

        // If customAdLoader resolved synchronously inside preload(), pendingColdStartWait is already null.
        val stillWaiting = synchronized(stateLock) { pendingColdStartWait === waiter }
        if (!stillWaiting) return

        val handler = mainHandler
        if (handler != null) {
            handler.postDelayed(timeoutRunnable, maxWaitMs)
        } else {
            // No Main Looper available (pure JVM test without async handler): fail fast without hanging.
            val cleared = synchronized(stateLock) {
                if (pendingColdStartWait === waiter) {
                    pendingColdStartWait = null
                    true
                } else {
                    false
                }
            }
            if (cleared) {
                analytics.logAppOpenDecision(ORIGIN_COLD_START, shown = false, blockedReason = "not_ready")
                completeOnce()
            }
        }
    }

    /**
     * Records when the app process moved to background (`ProcessLifecycleOwner.ON_STOP`).
     */
    fun onAppBackgrounded() {
        lastBackgroundedAtElapsedMs = clockMillis()
    }

    /**
     * Evaluates whether a warm-resume App Open Ad should be shown when the app returns to
     * foreground (`ProcessLifecycleOwner.ON_START`).
     */
    fun onAppForegrounded(activity: Activity?) {
        val backgroundedAt = lastBackgroundedAtElapsedMs ?: return
        lastBackgroundedAtElapsedMs = null

        if (suppressNextWarmResume.getAndSet(false)) {
            analytics.logAppOpenDecision(
                origin = ORIGIN_WARM_RESUME,
                shown = false,
                blockedReason = "suppressed_external_flow",
            )
            return
        }

        if (isOnSplashRoute) {
            analytics.logAppOpenDecision(
                origin = ORIGIN_WARM_RESUME,
                shown = false,
                blockedReason = "on_splash",
            )
            return
        }

        val config = adConfigProvider()
        if (!config.appOpenShowOnWarmResume) {
            analytics.logAppOpenDecision(
                origin = ORIGIN_WARM_RESUME,
                shown = false,
                blockedReason = "warm_resume_disabled",
            )
            return
        }

        val nowElapsed = clockMillis()
        val nowEpoch = wallClockMillis()
        val backgroundDurationMs = nowElapsed - backgroundedAt
        if (backgroundDurationMs < AdMobConstants.APP_OPEN_MIN_BACKGROUND_MS) {
            analytics.logAppOpenDecision(
                origin = ORIGIN_WARM_RESUME,
                shown = false,
                blockedReason = "short_background",
            )
            return
        }

        val blockedReason = evaluateCommonEligibility(activity, nowElapsed, nowEpoch, config)
        if (blockedReason != null || activity == null) {
            analytics.logAppOpenDecision(
                origin = ORIGIN_WARM_RESUME,
                shown = false,
                blockedReason = blockedReason ?: "invalid_activity",
            )
            return
        }

        discardExpiredAdIfNeeded(nowElapsed)

        val hasFreshAd = synchronized(stateLock) { cachedAd != null }
        if (hasFreshAd) {
            showAdInternal(
                activity = activity,
                origin = ORIGIN_WARM_RESUME,
                onAfterFlow = {},
            )
        } else {
            analytics.logAppOpenDecision(
                origin = ORIGIN_WARM_RESUME,
                shown = false,
                blockedReason = "not_ready",
            )
            preload(appContext)
        }
    }

    private fun showAdInternal(
        activity: Activity,
        origin: String,
        onAfterFlow: () -> Unit,
    ) {
        val afterDispatched = AtomicBoolean(false)
        fun finishFlowOnce() {
            if (afterDispatched.compareAndSet(false, true)) {
                onAfterFlow()
            }
        }

        if (!isShowing.compareAndSet(false, true)) {
            analytics.logAppOpenDecision(origin, shown = false, blockedReason = "other_ad_showing")
            finishFlowOnce()
            return
        }

        val adToShow: AppOpenAd? = synchronized(stateLock) {
            val ad = cachedAd
            if (ad == null || isCachedAdExpiredLocked(clockMillis())) {
                cachedAd = null
                cachedAdLoadedAtMs = 0L
                null
            } else {
                cachedAd = null
                cachedAdLoadedAtMs = 0L
                ad
            }
        }

        if (adToShow == null) {
            isShowing.set(false)
            analytics.logAppOpenDecision(origin, shown = false, blockedReason = "not_ready")
            preload(appContext)
            finishFlowOnce()
            return
        }

        val impressionLogged = AtomicBoolean(false)
        fun recordShownOnce() {
            if (impressionLogged.compareAndSet(false, true)) {
                val shownElapsed = clockMillis()
                val shownEpoch = wallClockMillis()
                recordImpression(nowElapsedMs = shownElapsed, nowEpochMs = shownEpoch)
                analytics.logAppOpenDecision(origin, shown = true, blockedReason = "shown")
            }
        }

        val callback = object : FullScreenContentCallback() {
            override fun onAdShowedFullScreenContent() {
                recordShownOnce()
            }

            override fun onAdDismissedFullScreenContent() {
                isShowing.set(false)
                adToShow.fullScreenContentCallback = null
                recordShownOnce()
                fullScreenAdGate?.recordFullScreenAdShown(
                    nowElapsedMs = clockMillis(),
                    nowEpochMs = wallClockMillis(),
                )
                finishFlowOnce()
                val latestConfig = adConfigProvider()
                val atDailyCap = synchronized(stateLock) {
                    isAtDailyCapLocked(wallClockMillis(), latestConfig.appOpenDailyCap)
                }
                if (latestConfig.appOpenShowOnWarmResume && latestConfig.isAppOpenActive && canRequestAds() && !atDailyCap) {
                    preload(appContext)
                }
            }

            override fun onAdFailedToShowFullScreenContent(adError: AdError) {
                isShowing.set(false)
                adToShow.fullScreenContentCallback = null
                runCatching {
                    Log.w(TAG, "App Open ad failed to show (code=" + adError.code + "): " + adError.message)
                }
                analytics.logAppOpenDecision(origin, shown = false, blockedReason = "show_failed")
                finishFlowOnce()
                preload(appContext)
            }
        }

        try {
            val shower = customAdShower
            if (shower != null) {
                shower(adToShow, activity, callback)
            } else {
                adToShow.fullScreenContentCallback = callback
                adToShow.show(activity)
            }
        } catch (err: Exception) {
            isShowing.set(false)
            adToShow.fullScreenContentCallback = null
            runCatching { Log.w(TAG, "App Open ad show exception: " + err.message) }
            analytics.logAppOpenDecision(origin, shown = false, blockedReason = "show_exception")
            finishFlowOnce()
        }
    }

    internal fun setCachedAdForTest(ad: AppOpenAd?, loadedAtMs: Long = clockMillis()) {
        synchronized(stateLock) {
            cachedAd = ad
            cachedAdLoadedAtMs = if (ad != null) loadedAtMs else 0L
        }
    }

    companion object {
        private const val TAG = "AppOpenAdManager"
        internal const val PREFS_NAME = "kuro_app_open_ads"
        internal const val KEY_COLD_LAUNCH_COUNT = "cold_launch_count"
        internal const val KEY_LAST_APP_OPEN_EPOCH_MS = "last_app_open_epoch_ms"
        internal const val KEY_DAILY_TIMESTAMPS_CSV = "daily_timestamps_csv"
        internal const val ORIGIN_COLD_START = "cold_start"
        internal const val ORIGIN_WARM_RESUME = "warm_resume"
        private const val DAILY_WINDOW_MS = 24L * 60L * 60L * 1000L
        private const val MAX_PERSISTED_TIMESTAMPS = 60
    }
}
