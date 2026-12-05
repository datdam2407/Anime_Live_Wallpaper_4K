package com.example.ads

import android.content.Context
import android.content.SharedPreferences
import android.os.SystemClock

/**
 * Shared cross-format gate preventing disruptive back-to-back full-screen ads
 * (e.g. showing an Interstitial immediately after a Rewarded Ad completes).
 *
 * Persists wall-clock timestamps via asynchronous `apply()` so process death does not
 * reset the cooldown window, while maintaining a monotonic elapsed-realtime timestamp
 * for clock-skew immunity within the active process.
 *
 * Fail-closed clock-rollback protection: if wall clock moves backwards relative to a persisted
 * timestamp (`nowEpochMs < epochAnchor`), the gate re-anchors monotonically using `elapsedRealtime`
 * and enforces the full [minGapMillis] instead of bypassing cooldown.
 */
class FullScreenAdGate(
    appContext: Context? = null,
    private val minGapMillis: Long = AdMobConstants.FULL_SCREEN_AD_MIN_GAP_MS,
    private val elapsedClockMillis: () -> Long = { SystemClock.elapsedRealtime() },
    private val wallClockMillis: () -> Long = { System.currentTimeMillis() },
    private val sharedPrefsProvider: (() -> SharedPreferences?)? = null,
    private val minGapMillisProvider: () -> Long = { minGapMillis },
) {
    companion object {
        private const val PREFS_NAME = "kuro_fullscreen_ad_gate"
        private const val KEY_LAST_FULLSCREEN_EPOCH_MS = "last_fullscreen_epoch_ms"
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
    private var lastShownElapsedMs: Long? = null

    @Volatile
    private var lastShownEpochMs: Long = 0L

    /**
     * Preloads SharedPreferences off the Main thread during startup so subsequent checks on Main
     * are pure memory reads with zero disk I/O.
     */
    fun warmUp() {
        ensurePrefsLoaded()
    }

    private fun ensurePrefsLoaded() {
        if (prefsLoaded) return
        synchronized(stateLock) {
            if (prefsLoaded) return
            val persisted = prefs?.getLong(KEY_LAST_FULLSCREEN_EPOCH_MS, 0L) ?: 0L
            if (lastShownEpochMs == 0L && persisted > 0L) {
                lastShownEpochMs = persisted
            }
            prefsLoaded = true
        }
    }

    fun recordFullScreenAdShown(
        nowElapsedMs: Long = elapsedClockMillis(),
        nowEpochMs: Long = wallClockMillis(),
    ) {
        synchronized(stateLock) {
            lastShownElapsedMs = nowElapsedMs
            lastShownEpochMs = nowEpochMs
            prefsLoaded = true
        }
        prefs?.edit()?.putLong(KEY_LAST_FULLSCREEN_EPOCH_MS, nowEpochMs)?.apply()
    }

    fun canShowInterstitialAfterAnyFullScreen(
        nowElapsedMs: Long = elapsedClockMillis(),
        nowEpochMs: Long = wallClockMillis(),
    ): Boolean {
        return remainingGapMillis(nowElapsedMs = nowElapsedMs, nowEpochMs = nowEpochMs) == 0L
    }

    fun remainingGapSeconds(
        nowElapsedMs: Long = elapsedClockMillis(),
        nowEpochMs: Long = wallClockMillis(),
    ): Long {
        val remainingMs = remainingGapMillis(nowElapsedMs = nowElapsedMs, nowEpochMs = nowEpochMs)
        return if (remainingMs > 0L) (remainingMs + 999L) / 1000L else 0L
    }

    private fun remainingGapMillis(
        nowElapsedMs: Long,
        nowEpochMs: Long,
    ): Long {
        val activeMinGapMs = minGapMillisProvider().coerceAtLeast(0L)
        if (activeMinGapMs <= 0L) return 0L
        ensurePrefsLoaded()
        var persistAdjustedEpoch: Long? = null
        val remaining = synchronized(stateLock) {
            val elapsedAnchor = lastShownElapsedMs
            if (elapsedAnchor != null) {
                if (nowElapsedMs < elapsedAnchor) {
                    // Monotonic anomaly (fail-closed): re-anchor to nowElapsedMs
                    lastShownElapsedMs = nowElapsedMs
                    return@synchronized activeMinGapMs
                }
                return@synchronized (activeMinGapMs - (nowElapsedMs - elapsedAnchor)).coerceAtLeast(0L)
            }

            val epochAnchor = lastShownEpochMs
            if (epochAnchor > 0L) {
                if (nowEpochMs < epochAnchor) {
                    // System/NTP clock moved backwards (fail-closed): re-anchor monotonically
                    lastShownElapsedMs = nowElapsedMs
                    lastShownEpochMs = nowEpochMs
                    persistAdjustedEpoch = nowEpochMs
                    return@synchronized activeMinGapMs
                }
                return@synchronized (activeMinGapMs - (nowEpochMs - epochAnchor)).coerceAtLeast(0L)
            }
            0L
        }
        persistAdjustedEpoch?.let { adjusted ->
            prefs?.edit()?.putLong(KEY_LAST_FULLSCREEN_EPOCH_MS, adjusted)?.apply()
        }
        return remaining
    }
}
