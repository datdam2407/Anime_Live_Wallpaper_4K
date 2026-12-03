package com.example.ads

import android.app.Activity
import android.content.Context
import android.content.SharedPreferences
import android.os.SystemClock
import android.util.Log
import com.google.android.gms.ads.AdError
import com.google.android.gms.ads.AdRequest
import com.google.android.gms.ads.FullScreenContentCallback
import com.google.android.gms.ads.LoadAdError
import com.google.android.gms.ads.interstitial.InterstitialAd
import com.google.android.gms.ads.interstitial.InterstitialAdLoadCallback
import com.kuroanimelivewallpapers.app.BuildConfig
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Policy-compliant AdMob Interstitial Manager with 4-Layer Anti-Fatigue Protection:
 * 1. Grace Period:
 *    - First-Install Grace: 120s from the very first app open (persisted in SharedPreferences).
 *    - Session Warm-up Grace: 45s after entering HomeRoute for Browse Exit (30s for Post-Apply Exit).
 * 2. Cross-Format Rewarded Gap & Same-Flow Immunity:
 *    - Enforces >= 120s gap after any Rewarded Ad via [FullScreenAdGate].
 *    - Completely suppresses Interstitial on natural exit when [watchedRewardedInThisScreen] is true.
 * 3. Differentiated Persisted Cooldown:
 *    - 120s for Post-Apply Exit, 150s for Browse Exit (persisted across cold restarts + monotonic elapsed anchor).
 * 4. Frequency Caps & Preload/Expiry Hygiene:
 *    - Max 4 Interstitials per session (resets after >= 30 minutes in background).
 *    - Max 10 Interstitials per rolling 24 hours (persisted in SharedPreferences).
 *    - Stops preloading once session or daily cap is reached to protect AdMob Show Rate.
 *    - Discards cached ads older than 50 minutes (safely under AdMob's 1-hour expiry).
 *
 * Screen-scoped Apply & Non-Destructive View Counter:
 * - [appliedInThisScreen] is passed per-screen into [onNaturalExit], eliminating stale carry-over flags.
 * - [detailViewCount] is unified across Detail / Spatial / Double / Matching and ONLY resets when
 *   an Interstitial is actually shown (never lost when blocked by cooldown, cap, grace, or no-fill).
 */
class InterstitialAdManager(
    private val appContext: Context?,
    private val adUnitId: String = BuildConfig.ADMOB_INTERSTITIAL_AD_UNIT_ID,
    private val cooldownMillis: Long = AdMobConstants.INTERSTITIAL_POST_APPLY_COOLDOWN_MS,
    private val browseCooldownMillis: Long = AdMobConstants.INTERSTITIAL_BROWSE_COOLDOWN_MS,
    private val firstInstallGraceMillis: Long = AdMobConstants.FIRST_INSTALL_GRACE_MS,
    private val sessionWarmupBrowseGraceMillis: Long = AdMobConstants.SESSION_WARMUP_BROWSE_GRACE_MS,
    private val sessionWarmupApplyGraceMillis: Long = AdMobConstants.SESSION_WARMUP_APPLY_GRACE_MS,
    private val maxPerSession: Int = AdMobConstants.INTERSTITIAL_SESSION_CAP,
    private val sessionResetIdleMillis: Long = AdMobConstants.INTERSTITIAL_SESSION_RESET_IDLE_MS,
    private val maxPerDay: Int = AdMobConstants.INTERSTITIAL_DAILY_CAP,
    private val dailyWindowMillis: Long = AdMobConstants.INTERSTITIAL_DAILY_WINDOW_MS,
    private val adMaxAgeMillis: Long = AdMobConstants.INTERSTITIAL_AD_MAX_AGE_MS,
    private val clockMillis: () -> Long = { SystemClock.elapsedRealtime() },
    private val wallClockMillis: () -> Long = { System.currentTimeMillis() },
    private val fullScreenAdGate: FullScreenAdGate? = null,
    private val sharedPrefsProvider: (() -> SharedPreferences?)? = null,
    private val canRequestAds: () -> Boolean = { true },
    private val customAdLoader: ((String, (InterstitialAd) -> Unit, (LoadAdError?) -> Unit) -> Unit)? = null,
) {
    companion object {
        private const val TAG = "InterstitialAdManager"
        private const val PREFS_NAME = "kuro_interstitial_ad_prefs"
        private const val KEY_LAST_INTERSTITIAL_EPOCH_MS = "last_interstitial_epoch_ms"
        private const val KEY_FIRST_OPEN_EPOCH_MS = "first_open_epoch_ms"
        private const val KEY_DAILY_SHOWN_TIMESTAMPS_CSV = "daily_shown_timestamps_csv"
    }

    private val applicationContext: Context? = appContext?.applicationContext

    private val prefs by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        sharedPrefsProvider?.invoke()
            ?: applicationContext?.getSharedPreferences(
                PREFS_NAME,
                Context.MODE_PRIVATE,
            )
    }

    @Volatile
    private var prefsLoaded: Boolean = appContext == null && sharedPrefsProvider == null

    private var interstitialAd: InterstitialAd? = null
    private var interstitialLoadedAtMs: Long = 0L
    private var isLoading: Boolean = false

    @Volatile
    private var lastAdShownAtMs: Long? = null

    @Volatile
    private var lastAdShownEpochMs: Long = 0L

    @Volatile
    private var firstOpenEpochMs: Long = 0L

    @Volatile
    private var homeEnteredAtElapsedMs: Long? = null

    @Volatile
    private var lastBackgroundedAtElapsedMs: Long? = null

    @Volatile
    var sessionShownCount: Int = 0
        private set

    private val dailyShownEpochTimestamps = mutableListOf<Long>()

    var detailViewCount: Int = 0
        private set

    private var lastViewedWallpaperId: String? = null

    /**
     * Warms up underlying full-screen ad gate and persisted interstitial state on background I/O.
     */
    fun warmUp() {
        ensurePrefsLoaded()
        fullScreenAdGate?.warmUp()
    }

    private fun ensurePrefsLoaded() {
        if (prefsLoaded) return
        synchronized(this) {
            if (prefsLoaded) return
            val storage = prefs
            if (storage != null) {
                val persistedLast = storage.getLong(KEY_LAST_INTERSTITIAL_EPOCH_MS, 0L)
                if (lastAdShownEpochMs == 0L && persistedLast > 0L) {
                    lastAdShownEpochMs = persistedLast
                }

                val persistedFirstOpen = storage.getLong(KEY_FIRST_OPEN_EPOCH_MS, 0L)
                if (persistedFirstOpen > 0L) {
                    firstOpenEpochMs = persistedFirstOpen
                } else {
                    val nowEpoch = wallClockMillis()
                    firstOpenEpochMs = nowEpoch
                    storage.edit().putLong(KEY_FIRST_OPEN_EPOCH_MS, nowEpoch).apply()
                }

                val csv = storage.getString(KEY_DAILY_SHOWN_TIMESTAMPS_CSV, null).orEmpty()
                if (csv.isNotBlank()) {
                    val nowEpoch = wallClockMillis()
                    val cutoff = nowEpoch - dailyWindowMillis
                    dailyShownEpochTimestamps.clear()
                    csv.split(',')
                        .mapNotNull { it.trim().toLongOrNull() }
                        .filter { ts -> ts > cutoff && ts <= nowEpoch + 60_000L }
                        .sorted()
                        .forEach { dailyShownEpochTimestamps += it }
                }
            }
            prefsLoaded = true
        }
    }

    /**
     * Records the timestamp when the user enters HomeRoute to start the Session Warm-up Grace window.
     * Idempotent within the same active session.
     */
    fun onHomeEntered(nowElapsedMs: Long = clockMillis()) {
        if (homeEnteredAtElapsedMs == null) {
            homeEnteredAtElapsedMs = nowElapsedMs
        }
    }

    /**
     * Called on Activity ON_STOP to track idle background duration for session cap resets.
     */
    fun onAppBackgrounded(nowElapsedMs: Long = clockMillis()) {
        lastBackgroundedAtElapsedMs = nowElapsedMs
    }

    /**
     * Called on Activity ON_START. Resets [sessionShownCount] and session warm-up if the app
     * remained in background for >= [sessionResetIdleMillis] (default 30 minutes).
     */
    fun onAppForegrounded(nowElapsedMs: Long = clockMillis()) {
        val bgAt = lastBackgroundedAtElapsedMs
        lastBackgroundedAtElapsedMs = null
        if (bgAt != null && (nowElapsedMs - bgAt) >= sessionResetIdleMillis) {
            sessionShownCount = 0
            homeEnteredAtElapsedMs = nowElapsedMs
            logD("Session cap reset after >= ${sessionResetIdleMillis / 60_000L}m background idle")
        }
    }

    fun dailyShownCount(nowEpochMs: Long = wallClockMillis()): Int {
        ensurePrefsLoaded()
        return synchronized(this) {
            pruneDailyTimestampsLocked(nowEpochMs)
            dailyShownEpochTimestamps.size
        }
    }

    fun isAtSessionOrDailyCap(nowEpochMs: Long = wallClockMillis()): Boolean {
        if (sessionShownCount >= maxPerSession) return true
        return dailyShownCount(nowEpochMs) >= maxPerDay
    }

    private fun pruneDailyTimestampsLocked(nowEpochMs: Long) {
        val cutoff = nowEpochMs - dailyWindowMillis
        dailyShownEpochTimestamps.removeAll { ts -> ts <= cutoff }
    }

    private fun persistDailyTimestampsLocked() {
        val csv = dailyShownEpochTimestamps.joinToString(",")
        prefs?.edit()?.putString(KEY_DAILY_SHOWN_TIMESTAMPS_CSV, csv)?.apply()
    }

    private fun recordImpressionShown(
        nowElapsedMs: Long = clockMillis(),
        nowEpochMs: Long = wallClockMillis(),
    ) {
        ensurePrefsLoaded()
        synchronized(this) {
            sessionShownCount += 1
            pruneDailyTimestampsLocked(nowEpochMs)
            dailyShownEpochTimestamps += nowEpochMs
            persistDailyTimestampsLocked()
        }
        detailViewCount = 0
        lastViewedWallpaperId = null
        updateCooldownAnchors(nowElapsedMs = nowElapsedMs, nowEpochMs = nowEpochMs)
    }

    private fun updateCooldownAnchors(
        nowElapsedMs: Long = clockMillis(),
        nowEpochMs: Long = wallClockMillis(),
    ) {
        lastAdShownAtMs = nowElapsedMs
        lastAdShownEpochMs = nowEpochMs
        prefsLoaded = true
        prefs?.edit()?.putLong(KEY_LAST_INTERSTITIAL_EPOCH_MS, nowEpochMs)?.apply()
        fullScreenAdGate?.recordFullScreenAdShown(nowElapsedMs = nowElapsedMs, nowEpochMs = nowEpochMs)
    }

    internal fun isCachedAdExpired(nowMs: Long = clockMillis()): Boolean {
        if (interstitialLoadedAtMs <= 0L) return false
        return (nowMs - interstitialLoadedAtMs) >= adMaxAgeMillis
    }

    private fun discardExpiredAdIfNeeded(nowMs: Long = clockMillis()) {
        if (interstitialAd != null && isCachedAdExpired(nowMs)) {
            logD("Discarding expired InterstitialAd cached > ${adMaxAgeMillis / 60_000L}m ago")
            interstitialAd = null
            interstitialLoadedAtMs = 0L
        }
    }

    /**
     * Clears any cached InterstitialAd and resets load state (e.g., on UMP consent revocation).
     */
    fun clearCachedAds() {
        interstitialAd?.fullScreenContentCallback = null
        interstitialAd = null
        interstitialLoadedAtMs = 0L
        isLoading = false
    }

    /**
     * Pre-loads an interstitial ad in the background ONLY if:
     * - UMP consent currently allows ad requests,
     * - No fresh ad is already loaded or currently loading, AND
     * - Neither Session Cap (4) nor Daily Cap (10) has been reached (Show Rate protection).
     */
    fun preload(context: Context? = appContext) {
        if (!canRequestAds()) {
            logD("Skipping interstitial preload: UMP consent does not allow ad requests")
            return
        }
        val nowMs = clockMillis()
        val nowEpochMs = wallClockMillis()
        discardExpiredAdIfNeeded(nowMs)
        if (isAtSessionOrDailyCap(nowEpochMs)) {
            logD("Skipping interstitial preload: frequency cap reached (session=$sessionShownCount/$maxPerSession, daily=${dailyShownCount(nowEpochMs)}/$maxPerDay)")
            return
        }
        if (interstitialAd != null || isLoading) return
        val loader = customAdLoader
        if (loader != null) {
            isLoading = true
            loader(
                adUnitId,
                { ad ->
                    isLoading = false
                    if (!canRequestAds()) {
                        interstitialAd = null
                        interstitialLoadedAtMs = 0L
                    } else {
                        interstitialAd = ad
                        interstitialLoadedAtMs = clockMillis()
                    }
                },
                { _ ->
                    isLoading = false
                    interstitialAd = null
                    interstitialLoadedAtMs = 0L
                },
            )
            return
        }
        val safeContext = context?.applicationContext ?: return
        isLoading = true

        val adRequest = AdRequest.Builder().build()

        runCatching {
            InterstitialAd.load(
                safeContext,
                adUnitId,
                adRequest,
                object : InterstitialAdLoadCallback() {
                    override fun onAdLoaded(ad: InterstitialAd) {
                        isLoading = false
                        if (!canRequestAds()) {
                            interstitialAd = null
                            interstitialLoadedAtMs = 0L
                            return
                        }
                        interstitialAd = ad
                        interstitialLoadedAtMs = clockMillis()
                        logD("Interstitial preloaded and ready")
                    }

                    override fun onAdFailedToLoad(error: LoadAdError) {
                        isLoading = false
                        interstitialAd = null
                        interstitialLoadedAtMs = 0L
                        logW("Interstitial failed to load: ${error.message}")
                    }
                },
            )
        }.onFailure {
            isLoading = false
            interstitialAd = null
            interstitialLoadedAtMs = 0L
        }
    }

    /**
     * Evaluates all 4 Anti-Fatigue protection layers:
     * 1. First-Install Grace (120s) & Session Warm-up Grace (30s Post-Apply / 45s Browse)
     * 2. Cross-Format Rewarded -> Interstitial Gap (120s via [FullScreenAdGate])
     * 3. Differentiated Persisted Cooldown (120s Post-Apply / 150s Browse)
     * 4. Session Cap (4) & Rolling 24h Daily Cap (10)
     */
    fun canShowAd(
        nowMs: Long = clockMillis(),
        nowEpochMs: Long = wallClockMillis(),
        isPostApply: Boolean = true,
    ): Boolean {
        if (!canRequestAds()) return false
        ensurePrefsLoaded()

        // Layer 1a: First-Install Grace Period (120s from first app open)
        val firstOpen = firstOpenEpochMs
        if (firstInstallGraceMillis > 0L &&
            firstOpen > 0L &&
            nowEpochMs >= firstOpen &&
            (nowEpochMs - firstOpen) < firstInstallGraceMillis
        ) {
            return false
        }

        // Layer 1b: Session Warm-up Grace Period (30s Post-Apply / 45s Browse after entering Home)
        val homeEnteredAt = homeEnteredAtElapsedMs
        val requiredWarmup = if (isPostApply) sessionWarmupApplyGraceMillis else sessionWarmupBrowseGraceMillis
        if (homeEnteredAt != null && requiredWarmup > 0L && (nowMs - homeEnteredAt) < requiredWarmup) {
            return false
        }

        // Layer 2: Cross-Format Rewarded -> Interstitial Gap (120s)
        if (fullScreenAdGate != null &&
            !fullScreenAdGate.canShowInterstitialAfterAnyFullScreen(nowElapsedMs = nowMs, nowEpochMs = nowEpochMs)
        ) {
            return false
        }

        // Layer 4: Session & Rolling 24h Daily Caps
        if (isAtSessionOrDailyCap(nowEpochMs)) {
            return false
        }

        // Layer 3: Differentiated Interstitial Cooldown (120s Post-Apply / 150s Browse)
        val requiredCooldown = if (isPostApply) cooldownMillis else browseCooldownMillis
        val lastShown = lastAdShownAtMs
        if (lastShown != null) {
            return (nowMs - lastShown) >= requiredCooldown
        }
        val epochAnchor = lastAdShownEpochMs
        if (epochAnchor > 0L && nowEpochMs >= epochAnchor) {
            return (nowEpochMs - epochAnchor) >= requiredCooldown
        }
        return true
    }

    fun remainingCooldownSeconds(
        nowMs: Long = clockMillis(),
        nowEpochMs: Long = wallClockMillis(),
        isPostApply: Boolean = true,
    ): Long {
        ensurePrefsLoaded()
        var maxRemainingMs = 0L

        val firstOpen = firstOpenEpochMs
        if (firstInstallGraceMillis > 0L && firstOpen > 0L && nowEpochMs >= firstOpen) {
            val rem = (firstInstallGraceMillis - (nowEpochMs - firstOpen)).coerceAtLeast(0L)
            if (rem > maxRemainingMs) maxRemainingMs = rem
        }

        val homeEnteredAt = homeEnteredAtElapsedMs
        val requiredWarmup = if (isPostApply) sessionWarmupApplyGraceMillis else sessionWarmupBrowseGraceMillis
        if (homeEnteredAt != null && requiredWarmup > 0L) {
            val rem = (requiredWarmup - (nowMs - homeEnteredAt)).coerceAtLeast(0L)
            if (rem > maxRemainingMs) maxRemainingMs = rem
        }

        val gateRemainingSec = fullScreenAdGate?.remainingGapSeconds(nowElapsedMs = nowMs, nowEpochMs = nowEpochMs) ?: 0L
        val requiredCooldown = if (isPostApply) cooldownMillis else browseCooldownMillis
        val lastShown = lastAdShownAtMs
        if (lastShown != null) {
            val rem = (requiredCooldown - (nowMs - lastShown)).coerceAtLeast(0L)
            if (rem > maxRemainingMs) maxRemainingMs = rem
        } else {
            val epochAnchor = lastAdShownEpochMs
            if (epochAnchor > 0L && nowEpochMs >= epochAnchor) {
                val rem = (requiredCooldown - (nowEpochMs - epochAnchor)).coerceAtLeast(0L)
                if (rem > maxRemainingMs) maxRemainingMs = rem
            }
        }

        val selfRemainingSec = if (maxRemainingMs > 0L) (maxRemainingMs + 999L) / 1000L else 0L
        return maxOf(selfRemainingSec, gateRemainingSec)
    }

    /**
     * Records a distinct detail item view (unified across Detail / Spatial / Double / Matching).
     * Deduplicated against consecutive identical IDs. Never triggers an ad on its own.
     */
    fun onDetailImageViewed(wallpaperId: String) {
        if (wallpaperId.isNotBlank() && wallpaperId != lastViewedWallpaperId) {
            lastViewedWallpaperId = wallpaperId
            detailViewCount++
        }
    }

    /**
     * Evaluates a natural transition exit (Post-Apply Done/Back or Detail/Series Browse Back):
     * - [watchedRewardedInThisScreen]: Same-Flow Immunity — suppresses Interstitial 100% if the user
     *   already watched a Rewarded Ad during this screen visit (preserves [detailViewCount]).
     * - [appliedInThisScreen]: Screen-scoped apply flag — eliminates stale cross-screen carry-over.
     * - [viewThreshold]: Minimum unified detail views required for Browse Exit (default 6; 8 for AllAnimeSeries fallback).
     * - Never resets [detailViewCount] when blocked by cooldown, grace, cap, or unavailable ad.
     */
    fun onNaturalExit(
        activity: Activity?,
        appliedInThisScreen: Boolean = false,
        watchedRewardedInThisScreen: Boolean = false,
        viewThreshold: Int = AdMobConstants.DETAIL_VIEW_BACK_THRESHOLD,
        triggerLabel: String = "natural_exit",
        onNavigate: () -> Unit,
    ): Boolean {
        // Always reset consecutive-ID deduplication across separate screen visits
        lastViewedWallpaperId = null

        if (watchedRewardedInThisScreen) {
            logD("Skipped '$triggerLabel': same-flow Rewarded Ad immunity active")
            onNavigate()
            return false
        }

        val metApply = appliedInThisScreen
        val metViewThreshold = detailViewCount >= viewThreshold
        if (!metApply && !metViewThreshold) {
            onNavigate()
            return false
        }

        val triggerName = if (metApply) {
            "${triggerLabel}_post_apply"
        } else {
            "${triggerLabel}_after_${viewThreshold}_views"
        }
        return showIfEligible(
            activity = activity,
            triggerName = triggerName,
            isPostApply = metApply,
            onComplete = onNavigate,
        )
    }

    internal fun showIfEligible(
        activity: Activity?,
        triggerName: String,
        isPostApply: Boolean = true,
        onComplete: () -> Unit = {},
    ): Boolean {
        if (!canRequestAds()) {
            logD("Blocked '$triggerName': UMP consent does not allow ad requests")
            onComplete()
            return false
        }
        val nowMs = clockMillis()
        val nowEpochMs = wallClockMillis()
        discardExpiredAdIfNeeded(nowMs)

        if (!canShowAd(nowMs = nowMs, nowEpochMs = nowEpochMs, isPostApply = isPostApply)) {
            logD(
                "Blocked '$triggerName' (postApply=$isPostApply): " +
                    "remaining=${remainingCooldownSeconds(nowMs, nowEpochMs, isPostApply)}s, " +
                    "session=$sessionShownCount/$maxPerSession, daily=${dailyShownCount(nowEpochMs)}/$maxPerDay",
            )
            preload(appContext)
            onComplete()
            return false
        }

        val ad = interstitialAd
        if (ad == null || activity == null || activity.isFinishing || activity.isDestroyed) {
            logD("Skipped '$triggerName': preloaded ad unavailable or activity invalid (preserving detailViewCount=$detailViewCount)")
            preload(appContext)
            onComplete()
            return false
        }

        interstitialAd = null
        interstitialLoadedAtMs = 0L

        val impressionRecorded = AtomicBoolean(false)
        val completionFired = AtomicBoolean(false)
        val completeOnce = {
            if (completionFired.compareAndSet(false, true)) {
                onComplete()
            }
        }

        ad.fullScreenContentCallback = object : FullScreenContentCallback() {
            override fun onAdShowedFullScreenContent() {
                if (impressionRecorded.compareAndSet(false, true)) {
                    recordImpressionShown(nowElapsedMs = clockMillis(), nowEpochMs = wallClockMillis())
                }
            }

            override fun onAdDismissedFullScreenContent() {
                ad.fullScreenContentCallback = null
                if (impressionRecorded.compareAndSet(false, true)) {
                    recordImpressionShown(nowElapsedMs = clockMillis(), nowEpochMs = wallClockMillis())
                } else {
                    updateCooldownAnchors(nowElapsedMs = clockMillis(), nowEpochMs = wallClockMillis())
                }
                preload(appContext)
                completeOnce()
            }

            override fun onAdFailedToShowFullScreenContent(adError: AdError) {
                ad.fullScreenContentCallback = null
                logW("Failed to show interstitial: ${adError.message}")
                preload(appContext)
                completeOnce()
            }
        }

        val shown = runCatching {
            ad.show(activity)
        }.onFailure { err ->
            ad.fullScreenContentCallback = null
            logW("Unexpected error showing interstitial: ${err.message}")
            preload(appContext)
            completeOnce()
        }.isSuccess
        return shown
    }

    private fun logD(message: String) {
        if (BuildConfig.DEBUG) {
            runCatching { Log.d(TAG, message) }
        }
    }

    private fun logW(message: String) {
        if (BuildConfig.DEBUG) {
            runCatching { Log.w(TAG, message) }
        }
    }

    internal fun markShownNowForTest() {
        recordImpressionShown(nowElapsedMs = clockMillis(), nowEpochMs = wallClockMillis())
    }

    internal fun setLoadedTimestampForTest(loadedAtMs: Long) {
        interstitialLoadedAtMs = loadedAtMs
    }

    internal val loadedTimestampForTest: Long
        get() = interstitialLoadedAtMs

    internal fun setCachedAdForTest(ad: InterstitialAd?, loadedAtMs: Long = clockMillis()) {
        interstitialAd = ad
        interstitialLoadedAtMs = if (ad != null) loadedAtMs else 0L
    }

    internal val hasCachedAdForTest: Boolean
        get() = interstitialAd != null
}
