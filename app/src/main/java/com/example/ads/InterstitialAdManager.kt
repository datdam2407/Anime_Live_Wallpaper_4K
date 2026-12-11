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
import com.google.android.gms.ads.interstitial.InterstitialAd
import com.google.android.gms.ads.interstitial.InterstitialAdLoadCallback
import com.kuroanimelivewallpapers.app.BuildConfig
import java.util.concurrent.atomic.AtomicBoolean




/**
 * Policy-safe AdMob Interstitial Manager (Phase 3 Architecture):
 *
 * Anti-Fatigue & Policy Protection Layers:
 * 1. Grace Periods:
 *    - First-Install Grace: 60s from the very first app open (persisted in SharedPreferences).
 *    - Session Warm-up Grace: 30s after entering Home in each new session.
 * 2. Interstitial Cooldown & Cross-Format Gap:
 *    - Minimum 90s cooldown between 2 Interstitials (hard floor >= 60s, persisted across restarts).
 *    - Minimum 120s gap after any Rewarded Ad via [FullScreenAdGate].
 * 3. Persisted Frequency Caps:
 *    - Session Cap: max 6 interstitials/session, persisted in SharedPreferences with
 *      `lastBackgroundEpochMs` and reset ONLY after >= 30 minutes in background (via
 *      `ProcessLifecycleOwner`, never reset by process death or screen rotation).
 *    - Daily Cap: max 15 interstitials per rolling 24 hours (persisted in SharedPreferences).
 * 4. Smart Preloading & RAM Hygiene:
 *    - Preloads ONLY when UMP consent allows ads, caps are not reached, not currently showing,
 *      and `remainingCooldownSeconds() <= 20s`.
 *    - Discards cached ads older than 50 minutes (safely under AdMob's 1-hour expiry).
 * 5. Operational Hardening:
 *    - Re-entrancy guard ([isShowing]) prevents double-tap from executing [onProceed] twice.
 *    - Fail-closed clock rollback protection prevents bypassing grace/cooldown/caps if device
 *      clock moves backwards.
 *    - Zero-delay non-blocking fallback: if ineligible or no ad is ready, invokes [onProceed]
 *      synchronously without stalling the user.
 */
class InterstitialAdManager(
    private val appContext: Context?,
    private val adUnitId: String = BuildConfig.ADMOB_INTERSTITIAL_AD_UNIT_ID,
    cooldownMillis: Long = AdMobConstants.INTERSTITIAL_MIN_COOLDOWN_MS,
    private val firstInstallGraceMillis: Long = AdMobConstants.FIRST_INSTALL_GRACE_MS,
    private val sessionWarmupGraceMillis: Long = AdMobConstants.SESSION_WARMUP_GRACE_MS,
    private val maxPerSession: Int = AdMobConstants.INTERSTITIAL_SESSION_CAP,
    private val sessionResetIdleMillis: Long = AdMobConstants.INTERSTITIAL_SESSION_RESET_IDLE_MS,
    private val maxPerDay: Int = AdMobConstants.INTERSTITIAL_DAILY_CAP,
    private val dailyWindowMillis: Long = AdMobConstants.INTERSTITIAL_DAILY_WINDOW_MS,
    private val adMaxAgeMillis: Long = AdMobConstants.INTERSTITIAL_MAX_AGE_MS,
    private val smartPreloadWindowSeconds: Long = AdMobConstants.INTERSTITIAL_SMART_PRELOAD_WINDOW_SECONDS,
    private val clockMillis: () -> Long = { SystemClock.elapsedRealtime() },
    private val wallClockMillis: () -> Long = { System.currentTimeMillis() },
    private val fullScreenAdGate: FullScreenAdGate? = null,
    private val sharedPrefsProvider: (() -> SharedPreferences?)? = null,
    private val canRequestAds: () -> Boolean = { true },
    private val customAdLoader: ((String, (InterstitialAd) -> Unit, (LoadAdError?) -> Unit) -> Unit)? = null,
    private val customAdShower: ((InterstitialAd, Activity, FullScreenContentCallback) -> Unit)? = null,
    private val adConfigProvider: (() -> RemoteAdConfig)? = null,
    private val analytics: KuroAnalytics = NoOpKuroAnalytics,
) {
    companion object {
        private const val TAG = "InterstitialAdManager"
        private const val PREFS_NAME = "kuro_interstitial_ad_prefs"
        private const val KEY_LAST_INTERSTITIAL_EPOCH_MS = "last_interstitial_epoch_ms"
        private const val KEY_FIRST_OPEN_EPOCH_MS = "first_open_epoch_ms"
        private const val KEY_DAILY_SHOWN_TIMESTAMPS_CSV = "daily_shown_timestamps_csv"
        private const val KEY_SESSION_SHOWN_COUNT = "session_shown_count"
        private const val KEY_LAST_BACKGROUND_EPOCH_MS = "last_background_epoch_ms"
    }




    // Policy floor: never permit interstitial cooldown below 60 seconds
    private val effectiveCooldownMillis: Long = cooldownMillis.coerceAtLeast(
        AdMobConstants.INTERSTITIAL_COOLDOWN_FLOOR_MS,
    )




    private fun currentConfig(): RemoteAdConfig? = adConfigProvider?.invoke()




    private fun activeCooldownMillis(): Long {
        val configuredMs = currentConfig()?.interstitialCooldownMs ?: effectiveCooldownMillis
        return configuredMs.coerceAtLeast(AdMobConstants.INTERSTITIAL_COOLDOWN_FLOOR_MS)
    }




    private fun activeFirstInstallGraceMillis(): Long {
        return currentConfig()?.firstInstallGraceMs ?: firstInstallGraceMillis
    }




    private fun activeSessionWarmupGraceMillis(): Long {
        return currentConfig()?.sessionWarmupMs ?: sessionWarmupGraceMillis
    }




    private fun activeMaxPerSession(): Int {
        return currentConfig()?.interstitialSessionCap ?: maxPerSession
    }




    private fun activeMaxPerDay(): Int {
        return currentConfig()?.interstitialDailyCap ?: maxPerDay
    }




    private fun activeSmartPreloadWindowSeconds(): Long {
        return currentConfig()?.interstitialPreloadWindowSec ?: smartPreloadWindowSeconds
    }




    private fun isInterstitialEnabledByRemote(): Boolean {
        return currentConfig()?.isInterstitialActive ?: true
    }




    private fun isTriggerEnabledByRemote(triggerName: String): Boolean {
        return currentConfig()?.isTriggerEnabled(triggerName) ?: true
    }




    private val applicationContext: Context? = appContext?.applicationContext
    private val stateLock = Any()




    private val prefs by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        sharedPrefsProvider?.invoke()
            ?: applicationContext?.getSharedPreferences(
                PREFS_NAME,
                Context.MODE_PRIVATE,
            )
    }




    @Volatile
    private var prefsLoaded: Boolean = appContext == null && sharedPrefsProvider == null




    @Volatile
    private var interstitialAd: InterstitialAd? = null




    @Volatile
    private var interstitialLoadedAtMs: Long = 0L




    @Volatile
    private var isLoading: Boolean = false




    private val isShowing = AtomicBoolean(false)




    val isAdShowing: Boolean
        get() = isShowing.get()




    @Volatile
    private var lastAdShownAtMs: Long? = null




    @Volatile
    private var lastAdShownEpochMs: Long = 0L




    @Volatile
    private var firstOpenEpochMs: Long = 0L




    @Volatile
    private var firstInstallGraceFallbackElapsedMs: Long? = null




    @Volatile
    private var homeEnteredAtElapsedMs: Long? = null




    @Volatile
    private var lastBackgroundedAtElapsedMs: Long? = null




    @Volatile
    private var lastBackgroundEpochMs: Long = 0L




    @Volatile
    var sessionShownCount: Int = 0
        private set




    private val dailyShownEpochTimestamps = mutableListOf<Long>()




    @Volatile
    private var isAppInBackground: Boolean = false




    private val mainHandler: Handler? by lazy {
        runCatching { Looper.getMainLooper()?.let { Handler(it) } }.getOrNull()
    }




    private var scheduledPreloadRunnable: Runnable? = null




    /**
     * Warms up underlying full-screen ad gate and persisted interstitial state on background I/O.
     */
    fun warmUp() {
        ensurePrefsLoaded()
        fullScreenAdGate?.warmUp()
    }




    private fun ensurePrefsLoaded(nowEpochMs: Long = wallClockMillis()) {
        if (prefsLoaded) return
        val editorUpdates = mutableListOf<(SharedPreferences.Editor) -> Unit>()
        synchronized(stateLock) {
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
                    firstOpenEpochMs = nowEpochMs
                    editorUpdates += { ed -> ed.putLong(KEY_FIRST_OPEN_EPOCH_MS, nowEpochMs) }
                }




                val persistedSessionCount = storage.getInt(KEY_SESSION_SHOWN_COUNT, 0).coerceAtLeast(0)
                val persistedLastBg = storage.getLong(KEY_LAST_BACKGROUND_EPOCH_MS, 0L)
                if (persistedLastBg > 0L &&
                    nowEpochMs >= persistedLastBg &&
                    (nowEpochMs - persistedLastBg) >= sessionResetIdleMillis
                ) {
                    // Process restarted after >= 30m in background -> start a fresh session
                    sessionShownCount = 0
                    lastBackgroundEpochMs = 0L
                    editorUpdates += { ed ->
                        ed.putInt(KEY_SESSION_SHOWN_COUNT, 0)
                        ed.putLong(KEY_LAST_BACKGROUND_EPOCH_MS, 0L)
                    }
                } else {
                    // Preserves session count across process death/rotation (and fail-closes on clock rollback)
                    if (sessionShownCount == 0 && persistedSessionCount > 0) {
                        sessionShownCount = persistedSessionCount
                    }
                    if (lastBackgroundEpochMs == 0L && persistedLastBg > 0L) {
                        lastBackgroundEpochMs = persistedLastBg
                    }
                }




                val csv = storage.getString(KEY_DAILY_SHOWN_TIMESTAMPS_CSV, null).orEmpty()
                if (csv.isNotBlank()) {
                    val cutoff = nowEpochMs - dailyWindowMillis
                    dailyShownEpochTimestamps.clear()
                    // Keep timestamps > cutoff (including timestamps >= nowEpochMs if clock moved backwards)
                    csv.split(',')
                        .mapNotNull { it.trim().toLongOrNull() }
                        .filter { ts -> ts > cutoff }
                        .sorted()
                        .forEach { dailyShownEpochTimestamps += it }
                }
            }
            prefsLoaded = true
        }
        if (editorUpdates.isNotEmpty()) {
            prefs?.edit()?.apply {
                editorUpdates.forEach { applyOp -> applyOp(this) }
                apply()
            }
        }
    }




    /**
     * Records the timestamp when the user enters Home to start the Session Warm-up Grace window.
     * Idempotent within the same active session.
     */
    fun onHomeEntered(nowElapsedMs: Long = clockMillis()) {
        synchronized(stateLock) {
            if (homeEnteredAtElapsedMs == null) {
                homeEnteredAtElapsedMs = nowElapsedMs
            }
        }
    }




    /**
     * Called from ProcessLifecycleOwner ON_STOP when the entire app moves to background.
     * Persists [lastBackgroundEpochMs] so session cap survives process death unless idle >= 30 min.
     */
    fun onAppBackgrounded(
        nowElapsedMs: Long = clockMillis(),
        nowEpochMs: Long = wallClockMillis(),
    ) {
        isAppInBackground = true
        cancelScheduledPreload()
        ensurePrefsLoaded(nowEpochMs)
        synchronized(stateLock) {
            lastBackgroundedAtElapsedMs = nowElapsedMs
            lastBackgroundEpochMs = nowEpochMs
        }
        prefs?.edit()?.putLong(KEY_LAST_BACKGROUND_EPOCH_MS, nowEpochMs)?.apply()
    }




    /**
     * Called from ProcessLifecycleOwner ON_START when the app returns to foreground.
     * Resets [sessionShownCount] and session warm-up ONLY if the app remained in background
     * for >= [sessionResetIdleMillis] (30 minutes). Fails closed if the wall clock moved backwards.
     */
    fun onAppForegrounded(
        nowElapsedMs: Long = clockMillis(),
        nowEpochMs: Long = wallClockMillis(),
    ) {
        isAppInBackground = false
        ensurePrefsLoaded(nowEpochMs)
        var shouldResetSession = false
        synchronized(stateLock) {
            val bgElapsed = lastBackgroundedAtElapsedMs
            val bgEpoch = lastBackgroundEpochMs
            lastBackgroundedAtElapsedMs = null
            lastBackgroundEpochMs = 0L




            shouldResetSession = when {
                bgElapsed != null -> {
                    nowElapsedMs >= bgElapsed && (nowElapsedMs - bgElapsed) >= sessionResetIdleMillis
                }
                bgEpoch > 0L -> {
                    // Fail-closed: if nowEpochMs < bgEpoch (clock rollback), do NOT reset session cap
                    nowEpochMs >= bgEpoch && (nowEpochMs - bgEpoch) >= sessionResetIdleMillis
                }
                else -> false
            }




            if (shouldResetSession) {
                sessionShownCount = 0
                homeEnteredAtElapsedMs = nowElapsedMs
            }
        }
        prefs?.edit()?.apply {
            if (shouldResetSession) {
                putInt(KEY_SESSION_SHOWN_COUNT, 0)
            }
            putLong(KEY_LAST_BACKGROUND_EPOCH_MS, 0L)
            apply()
        }
        if (shouldResetSession) {
            logD("Session cap reset after >= " + (sessionResetIdleMillis / 60_000L) + "m background idle")
        }
        if (homeEnteredAtElapsedMs != null && applicationContext != null && customAdLoader == null) {
            preload(applicationContext)
        }
    }




    fun dailyShownCount(nowEpochMs: Long = wallClockMillis()): Int {
        ensurePrefsLoaded(nowEpochMs)
        return synchronized(stateLock) {
            pruneDailyTimestampsLocked(nowEpochMs)
            dailyShownEpochTimestamps.size
        }
    }




    fun isAtSessionOrDailyCap(nowEpochMs: Long = wallClockMillis()): Boolean {
        ensurePrefsLoaded(nowEpochMs)
        val sessionCap = activeMaxPerSession()
        val dailyCap = activeMaxPerDay()
        return synchronized(stateLock) {
            if (sessionShownCount >= sessionCap) return@synchronized true
            pruneDailyTimestampsLocked(nowEpochMs)
            dailyShownEpochTimestamps.size >= dailyCap
        }
    }




    private fun pruneDailyTimestampsLocked(nowEpochMs: Long) {
        val cutoff = nowEpochMs - dailyWindowMillis
        // Fail-closed on clock rollback: only prune entries strictly older than the 24h rolling cutoff
        dailyShownEpochTimestamps.removeAll { ts -> ts <= cutoff }
    }




    private fun recordImpressionShown(
        nowElapsedMs: Long = clockMillis(),
        nowEpochMs: Long = wallClockMillis(),
    ) {
        ensurePrefsLoaded(nowEpochMs)
        val persistedSessionCount: Int
        val persistedCsv: String
        synchronized(stateLock) {
            sessionShownCount += 1
            persistedSessionCount = sessionShownCount
            pruneDailyTimestampsLocked(nowEpochMs)
            dailyShownEpochTimestamps += nowEpochMs
            persistedCsv = dailyShownEpochTimestamps.joinToString(",")
            lastAdShownAtMs = nowElapsedMs
            lastAdShownEpochMs = nowEpochMs
            prefsLoaded = true
        }
        prefs?.edit()?.apply {
            putInt(KEY_SESSION_SHOWN_COUNT, persistedSessionCount)
            putString(KEY_DAILY_SHOWN_TIMESTAMPS_CSV, persistedCsv)
            putLong(KEY_LAST_INTERSTITIAL_EPOCH_MS, nowEpochMs)
            apply()
        }
        fullScreenAdGate?.recordFullScreenAdShown(nowElapsedMs = nowElapsedMs, nowEpochMs = nowEpochMs)
    }




    private fun updateCooldownAnchors(
        nowElapsedMs: Long = clockMillis(),
        nowEpochMs: Long = wallClockMillis(),
    ) {
        synchronized(stateLock) {
            lastAdShownAtMs = nowElapsedMs
            lastAdShownEpochMs = nowEpochMs
            prefsLoaded = true
        }
        prefs?.edit()?.putLong(KEY_LAST_INTERSTITIAL_EPOCH_MS, nowEpochMs)?.apply()
        fullScreenAdGate?.recordFullScreenAdShown(nowElapsedMs = nowElapsedMs, nowEpochMs = nowEpochMs)
    }




    internal fun isCachedAdExpired(nowMs: Long = clockMillis()): Boolean {
        val loadedAt = interstitialLoadedAtMs
        if (loadedAt <= 0L) return false
        return (nowMs - loadedAt) >= adMaxAgeMillis
    }




    private fun discardExpiredAdIfNeeded(nowMs: Long = clockMillis()) {
        val expiredAd: InterstitialAd? = synchronized(stateLock) {
            if (interstitialAd != null && isCachedAdExpired(nowMs)) {
                val stale = interstitialAd
                interstitialAd = null
                interstitialLoadedAtMs = 0L
                stale
            } else {
                null
            }
        }
        if (expiredAd != null) {
            expiredAd.fullScreenContentCallback = null
            logD("Discarding expired InterstitialAd cached > ${adMaxAgeMillis / 60_000L}m ago")
        }
    }




    private fun cancelScheduledPreload() {
        synchronized(stateLock) {
            val pending = scheduledPreloadRunnable
            if (pending != null) {
                mainHandler?.removeCallbacks(pending)
                scheduledPreloadRunnable = null
            }
        }
    }




    private fun scheduleSmartPreload(delayMs: Long) {
        val safeContext = applicationContext ?: return
        if (customAdLoader != null || isAppInBackground) return
        val handler = mainHandler ?: return
        val safeDelayMs = delayMs.coerceAtLeast(300L)
        synchronized(stateLock) {
            scheduledPreloadRunnable?.let { handler.removeCallbacks(it) }
            var runnableRef: Runnable? = null
            val runnable = Runnable {
                synchronized(stateLock) {
                    if (scheduledPreloadRunnable === runnableRef) {
                        scheduledPreloadRunnable = null
                    }
                }
                if (!isAppInBackground) {
                    preload(safeContext)
                }
            }
            runnableRef = runnable
            scheduledPreloadRunnable = runnable
            handler.postDelayed(runnable, safeDelayMs)
        }
        logD("Scheduled smart interstitial preload in " + safeDelayMs + "ms")
    }




    /**
     * Clears any cached InterstitialAd and resets load state (e.g., on UMP consent revocation).
     */
    fun clearCachedAds() {
        cancelScheduledPreload()
        val clearedAd: InterstitialAd? = synchronized(stateLock) {
            val existing = interstitialAd
            interstitialAd = null
            interstitialLoadedAtMs = 0L
            isLoading = false
            existing
        }
        clearedAd?.fullScreenContentCallback = null
    }




    /**
     * Evaluates whether Smart Preloading is permitted right now:
     * - UMP consent allows ad requests
     * - No interstitial is currently showing
     * - Neither session cap (6) nor daily cap (15) is reached
     * - Remaining cooldown/grace/gap is <= [smartPreloadWindowSeconds] (20s)
     */
    fun shouldPreloadNow(
        nowMs: Long = clockMillis(),
        nowEpochMs: Long = wallClockMillis(),
    ): Boolean {
        if (!isInterstitialEnabledByRemote()) return false
        if (!canRequestAds()) return false
        if (isShowing.get()) return false
        if (isAtSessionOrDailyCap(nowEpochMs)) return false
        val remainingSec = remainingCooldownSeconds(nowMs = nowMs, nowEpochMs = nowEpochMs)
        return remainingSec <= activeSmartPreloadWindowSeconds()
    }




    /**
     * Smart Preloading: preloads an interstitial ad in the background ONLY when:
     * - Remote Config enables interstitial ads,
     * - UMP consent currently allows ad requests,
     * - No ad is currently showing,
     * - Neither Session Cap nor Daily Cap has been reached,
     * - Remaining cooldown/grace/gap is <= smart preload window (prevents wasted unused loads),
     * - No fresh ad is already loaded or currently loading.
     */
    fun preload(context: Context? = appContext) {
        if (!isInterstitialEnabledByRemote()) {
            cancelScheduledPreload()
            clearCachedAds()
            logD("Skipping interstitial preload: disabled via Remote Config")
            return
        }
        if (!canRequestAds()) {
            cancelScheduledPreload()
            logD("Skipping interstitial preload: UMP consent does not allow ad requests")
            return
        }
        if (isShowing.get()) {
            cancelScheduledPreload()
            logD("Skipping interstitial preload: interstitial currently showing")
            return
        }
        val nowMs = clockMillis()
        val nowEpochMs = wallClockMillis()
        discardExpiredAdIfNeeded(nowMs)
        if (isAtSessionOrDailyCap(nowEpochMs)) {
            cancelScheduledPreload()
            logD(
                "Skipping interstitial preload: frequency cap reached " +
                        "(session=" + sessionShownCount + "/" + activeMaxPerSession() +
                        ", daily=" + dailyShownCount(nowEpochMs) + "/" + activeMaxPerDay() + ")",
            )
            return
        }
        val preloadWindowSec = activeSmartPreloadWindowSeconds()
        val remainingSec = remainingCooldownSeconds(nowMs = nowMs, nowEpochMs = nowEpochMs)
        if (remainingSec > preloadWindowSec) {
            val waitMs = (remainingSec - preloadWindowSec) * 1000L + 300L
            logD(
                "Skipping interstitial preload (smart window): remaining=" + remainingSec +
                        "s > " + preloadWindowSec + "s; scheduling in " + waitMs + "ms",
            )
            scheduleSmartPreload(waitMs)
            return
        }




        val shouldStartLoad = synchronized(stateLock) {
            if (interstitialAd != null || isLoading) {
                false
            } else {
                isLoading = true
                true
            }
        }
        if (!shouldStartLoad) return
        cancelScheduledPreload()




        val loader = customAdLoader
        if (loader != null) {
            loader(
                adUnitId,
                { ad ->
                    synchronized(stateLock) {
                        isLoading = false
                        if (!canRequestAds() || !isInterstitialEnabledByRemote()) {
                            interstitialAd = null
                            interstitialLoadedAtMs = 0L
                        } else {
                            interstitialAd = ad
                            interstitialLoadedAtMs = clockMillis()
                        }
                    }
                },
                { _ ->
                    synchronized(stateLock) {
                        isLoading = false
                        interstitialAd = null
                        interstitialLoadedAtMs = 0L
                    }
                },
            )
            return
        }




        val safeContext = context?.applicationContext ?: applicationContext
        if (safeContext == null) {
            synchronized(stateLock) { isLoading = false }
            return
        }




        val adRequest = AdRequest.Builder().build()
        runCatching {
            InterstitialAd.load(
                safeContext,
                adUnitId,
                adRequest,
                object : InterstitialAdLoadCallback() {
                    override fun onAdLoaded(ad: InterstitialAd) {
                        synchronized(stateLock) {
                            isLoading = false
                            if (!canRequestAds() || !isInterstitialEnabledByRemote()) {
                                interstitialAd = null
                                interstitialLoadedAtMs = 0L
                                return
                            }
                            interstitialAd = ad
                            interstitialLoadedAtMs = clockMillis()
                        }
                        logD("Interstitial preloaded and ready")
                    }




                    override fun onAdFailedToLoad(error: LoadAdError) {
                        synchronized(stateLock) {
                            isLoading = false
                            interstitialAd = null
                            interstitialLoadedAtMs = 0L
                        }
                        logW("Interstitial failed to load: ${error.message}")
                    }
                },
            )
        }.onFailure {
            synchronized(stateLock) {
                isLoading = false
                interstitialAd = null
                interstitialLoadedAtMs = 0L
            }
        }
    }




    /**
     * Evaluates all policy & anti-fatigue layers:
     * 1. UMP consent & not currently showing
     * 2. First-Install Grace (60s) & Session Warm-up Grace (30s)
     * 3. Cross-Format Rewarded -> Interstitial Gap (120s via [FullScreenAdGate])
     * 4. Session Cap (6) & Rolling 24h Daily Cap (15)
     * 5. Interstitial Cooldown (90s, hard floor >= 60s) with fail-closed clock-rollback protection
     */
    fun canShowAd(
        nowMs: Long = clockMillis(),
        nowEpochMs: Long = wallClockMillis(),
    ): Boolean {
        if (!isInterstitialEnabledByRemote()) return false
        if (!canRequestAds()) return false
        if (isShowing.get()) return false
        ensurePrefsLoaded(nowEpochMs)
        if (isAtSessionOrDailyCap(nowEpochMs)) return false
        return remainingCooldownSeconds(nowMs = nowMs, nowEpochMs = nowEpochMs) == 0L
    }




    private data class CooldownBreakdown(
        val firstInstallRemMs: Long,
        val sessionWarmupRemMs: Long,
        val cooldownRemMs: Long,
        val gateRemSec: Long,
        val maxRemainingSec: Long,
    )




    private fun evaluateCooldownBreakdown(
        nowMs: Long,
        nowEpochMs: Long,
    ): CooldownBreakdown {
        ensurePrefsLoaded(nowEpochMs)
        val firstInstallGraceMs = activeFirstInstallGraceMillis()
        val sessionWarmupMs = activeSessionWarmupGraceMillis()
        val cooldownMs = activeCooldownMillis()
        var persistFirstOpenEpoch: Long? = null
        var persistLastShownEpoch: Long? = null




        var firstInstallRem = 0L
        var sessionWarmupRem = 0L
        var cooldownRem = 0L




        val maxRemainingMs = synchronized(stateLock) {
            var remainingMs = 0L




            // Layer 1a: First-Install Grace Period (fail-closed on rollback)
            if (firstInstallGraceMs > 0L && firstOpenEpochMs > 0L) {
                val fallbackElapsed = firstInstallGraceFallbackElapsedMs
                firstInstallRem = if (fallbackElapsed != null) {
                    if (nowMs < fallbackElapsed) {
                        firstInstallGraceFallbackElapsedMs = nowMs
                        firstInstallGraceMs
                    } else {
                        (firstInstallGraceMs - (nowMs - fallbackElapsed)).coerceAtLeast(0L)
                    }
                } else if (nowEpochMs < firstOpenEpochMs) {
                    // System/NTP clock rolled backwards -> fail-closed with monotonic re-anchor
                    firstInstallGraceFallbackElapsedMs = nowMs
                    firstOpenEpochMs = nowEpochMs
                    persistFirstOpenEpoch = nowEpochMs
                    firstInstallGraceMs
                } else {
                    (firstInstallGraceMs - (nowEpochMs - firstOpenEpochMs)).coerceAtLeast(0L)
                }
                if (firstInstallRem > remainingMs) remainingMs = firstInstallRem
            }




            // Layer 1b: Session Warm-up Grace Period (after entering Home)
            val homeEnteredAt = homeEnteredAtElapsedMs
            if (homeEnteredAt != null && sessionWarmupMs > 0L) {
                sessionWarmupRem = if (nowMs < homeEnteredAt) {
                    homeEnteredAtElapsedMs = nowMs
                    sessionWarmupMs
                } else {
                    (sessionWarmupMs - (nowMs - homeEnteredAt)).coerceAtLeast(0L)
                }
                if (sessionWarmupRem > remainingMs) remainingMs = sessionWarmupRem
            }




            // Layer 3: Persisted Interstitial Cooldown (hard floor >= 60s; fail-closed on rollback)
            val lastShownElapsed = lastAdShownAtMs
            cooldownRem = if (lastShownElapsed != null) {
                if (nowMs < lastShownElapsed) {
                    lastAdShownAtMs = nowMs
                    cooldownMs
                } else {
                    (cooldownMs - (nowMs - lastShownElapsed)).coerceAtLeast(0L)
                }
            } else {
                val epochAnchor = lastAdShownEpochMs
                if (epochAnchor > 0L) {
                    if (nowEpochMs < epochAnchor) {
                        // System/NTP clock rolled backwards -> fail-closed with monotonic re-anchor
                        lastAdShownAtMs = nowMs
                        lastAdShownEpochMs = nowEpochMs
                        persistLastShownEpoch = nowEpochMs
                        cooldownMs
                    } else {
                        (cooldownMs - (nowEpochMs - epochAnchor)).coerceAtLeast(0L)
                    }
                } else {
                    0L
                }
            }
            if (cooldownRem > remainingMs) remainingMs = cooldownRem




            remainingMs
        }




        if (persistFirstOpenEpoch != null || persistLastShownEpoch != null) {
            prefs?.edit()?.apply {
                persistFirstOpenEpoch?.let { putLong(KEY_FIRST_OPEN_EPOCH_MS, it) }
                persistLastShownEpoch?.let { putLong(KEY_LAST_INTERSTITIAL_EPOCH_MS, it) }
                apply()
            }
        }




        val gateRemainingSec = fullScreenAdGate?.remainingGapSeconds(
            nowElapsedMs = nowMs,
            nowEpochMs = nowEpochMs,
        ) ?: 0L
        val selfRemainingSec = if (maxRemainingMs > 0L) (maxRemainingMs + 999L) / 1000L else 0L
        return CooldownBreakdown(
            firstInstallRemMs = firstInstallRem,
            sessionWarmupRemMs = sessionWarmupRem,
            cooldownRemMs = cooldownRem,
            gateRemSec = gateRemainingSec,
            maxRemainingSec = maxOf(selfRemainingSec, gateRemainingSec),
        )
    }




    fun remainingCooldownSeconds(
        nowMs: Long = clockMillis(),
        nowEpochMs: Long = wallClockMillis(),
    ): Long {
        return evaluateCooldownBreakdown(nowMs = nowMs, nowEpochMs = nowEpochMs).maxRemainingSec
    }




    /**
     * Unified entry point for all 7 Phase 3 high-intent trigger points.
     *
     * - Re-entrancy guard: if an interstitial is ALREADY showing (`isShowing == true`), returns
     *   `false` immediately WITHOUT calling [onProceed] again (prevents double-tap duplicate actions).
     * - Remote Config kill-switch & per-trigger guard: if disabled remotely, invokes [onProceed]
     *   immediately without preloading and logs `blockedReason = "remote_disabled"`.
     * - Zero-Delay / Non-Blocking: if consent denies ads, cooldown/grace/cap blocks, or no cached
     *   ad is ready, invokes [onProceed] synchronously with 0ms delay (and triggers smart [preload]
     *   if within the smart preload window).
     * - When shown: runs [onProceed] exactly once when the ad is dismissed or fails to show.
     */
    fun tryShowInterstitial(
        activity: Activity?,
        triggerName: String,
        onProceed: () -> Unit,
    ): Boolean {
        // Re-entrancy guard: ignore double-tap while an ad is already being presented
        if (isShowing.get()) {
            logD("Ignored re-entrant trigger '$triggerName': interstitial already showing")
            analytics.logInterstitialDecision(
                trigger = triggerName,
                shown = false,
                blockedReason = "already_showing",
                cooldownSec = 0L,
            )
            return false
        }




        if (!isInterstitialEnabledByRemote() || !isTriggerEnabledByRemote(triggerName)) {
            if (!isInterstitialEnabledByRemote()) {
                clearCachedAds()
            }
            logD("Proceeding immediately on '$triggerName': disabled via Remote Config")
            analytics.logInterstitialDecision(
                trigger = triggerName,
                shown = false,
                blockedReason = "remote_disabled",
                cooldownSec = 0L,
            )
            onProceed()
            return false
        }




        if (!canRequestAds()) {
            logD("Proceeding immediately on '$triggerName': UMP consent forbids ad requests")
            analytics.logInterstitialDecision(
                trigger = triggerName,
                shown = false,
                blockedReason = "no_consent",
                cooldownSec = 0L,
            )
            onProceed()
            return false
        }




        val nowMs = clockMillis()
        val nowEpochMs = wallClockMillis()
        discardExpiredAdIfNeeded(nowMs)




        ensurePrefsLoaded(nowEpochMs)
        val sessionCap = activeMaxPerSession()
        val dailyCap = activeMaxPerDay()
        val currentDailyCount = dailyShownCount(nowEpochMs)
        val breakdown = evaluateCooldownBreakdown(nowMs = nowMs, nowEpochMs = nowEpochMs)




        val blockedReason = when {
            sessionShownCount >= sessionCap -> "session_cap"
            currentDailyCount >= dailyCap -> "daily_cap"
            breakdown.firstInstallRemMs > 0L -> "first_install_grace"
            breakdown.sessionWarmupRemMs > 0L -> "session_warmup"
            breakdown.gateRemSec > 0L && breakdown.gateRemSec >= breakdown.maxRemainingSec -> "after_rewarded_gap"
            breakdown.cooldownRemMs > 0L -> "cooldown"
            breakdown.gateRemSec > 0L -> "after_rewarded_gap"
            else -> null
        }




        if (blockedReason != null) {
            logD(
                "Proceeding immediately on 'triggerName':reason=blockedReason, " +
                        "remaining=${breakdown.maxRemainingSec}s, " +
                        "session=sessionShownCount/sessionCap, daily=currentDailyCount/dailyCap",
            )
            analytics.logInterstitialDecision(
                trigger = triggerName,
                shown = false,
                blockedReason = blockedReason,
                cooldownSec = breakdown.maxRemainingSec,
            )
            preload(appContext)
            onProceed()
            return false
        }




        if (activity == null || activity.isFinishing || activity.isDestroyed) {
            logD("Proceeding immediately on '$triggerName': activity unavailable")
            analytics.logInterstitialDecision(
                trigger = triggerName,
                shown = false,
                blockedReason = "not_ready",
                cooldownSec = 0L,
            )
            preload(appContext)
            onProceed()
            return false
        }




        val ad: InterstitialAd? = synchronized(stateLock) {
            val cached = interstitialAd
            if (cached != null) {
                interstitialAd = null
                interstitialLoadedAtMs = 0L
            }
            cached
        }




        if (ad == null) {
            logD("Proceeding immediately on '$triggerName': preloaded ad unavailable")
            analytics.logInterstitialDecision(
                trigger = triggerName,
                shown = false,
                blockedReason = "not_ready",
                cooldownSec = 0L,
            )
            preload(appContext)
            onProceed()
            return false
        }




        // Atomically claim the showing lock to block any concurrent second tap
        if (!isShowing.compareAndSet(false, true)) {
            synchronized(stateLock) {
                if (interstitialAd == null) {
                    interstitialAd = ad
                    interstitialLoadedAtMs = nowMs
                }
            }
            logD("Ignored concurrent trigger '$triggerName': another interstitial claimed show lock")
            analytics.logInterstitialDecision(
                trigger = triggerName,
                shown = false,
                blockedReason = "already_showing",
                cooldownSec = 0L,
            )
            return false
        }




        val impressionRecorded = AtomicBoolean(false)
        val completionFired = AtomicBoolean(false)
        val decisionLogged = AtomicBoolean(false)
        val completeOnce = {
            if (completionFired.compareAndSet(false, true)) {
                onProceed()
            }
        }
        val logDecisionOnce: (Boolean, String) -> Unit = { didShow, reason ->
            if (decisionLogged.compareAndSet(false, true)) {
                analytics.logInterstitialDecision(
                    trigger = triggerName,
                    shown = didShow,
                    blockedReason = reason,
                    cooldownSec = 0L,
                )
            }
        }




        val callback = object : FullScreenContentCallback() {
            override fun onAdShowedFullScreenContent() {
                if (impressionRecorded.compareAndSet(false, true)) {
                    recordImpressionShown(nowElapsedMs = clockMillis(), nowEpochMs = wallClockMillis())
                }
                logDecisionOnce(true, "shown")
            }




            override fun onAdDismissedFullScreenContent() {
                ad.fullScreenContentCallback = null
                isShowing.set(false)
                if (impressionRecorded.compareAndSet(false, true)) {
                    recordImpressionShown(nowElapsedMs = clockMillis(), nowEpochMs = wallClockMillis())
                } else {
                    updateCooldownAnchors(nowElapsedMs = clockMillis(), nowEpochMs = wallClockMillis())
                }
                logDecisionOnce(true, "shown")
                preload(appContext)
                completeOnce()
            }




            override fun onAdFailedToShowFullScreenContent(adError: AdError) {
                ad.fullScreenContentCallback = null
                isShowing.set(false)
                logW("Failed to show interstitial on '$triggerName': ${adError.message}")
                logDecisionOnce(false, "not_ready")
                preload(appContext)
                completeOnce()
            }
        }




        val shower = customAdShower
        val shown = runCatching {
            if (shower != null) {
                shower(ad, activity, callback)
            } else {
                ad.fullScreenContentCallback = callback
                ad.show(activity)
            }
        }.onFailure { err ->
            ad.fullScreenContentCallback = null
            isShowing.set(false)
            logW("Unexpected error showing interstitial on '$triggerName': ${err.message}")
            logDecisionOnce(false, "not_ready")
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
        synchronized(stateLock) {
            interstitialLoadedAtMs = loadedAtMs
        }
    }




    internal val loadedTimestampForTest: Long
        get() = interstitialLoadedAtMs




    internal fun setCachedAdForTest(ad: InterstitialAd?, loadedAtMs: Long = clockMillis()) {
        synchronized(stateLock) {
            interstitialAd = ad
            interstitialLoadedAtMs = if (ad != null) loadedAtMs else 0L
        }
    }




    internal val hasCachedAdForTest: Boolean
        get() = interstitialAd != null




    internal val effectiveCooldownMillisForTest: Long
        get() = effectiveCooldownMillis
}
