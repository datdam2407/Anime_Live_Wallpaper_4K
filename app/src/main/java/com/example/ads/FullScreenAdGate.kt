package com.example.ads

import android.content.Context
import android.os.SystemClock

/**
 * Shared cross-format gate preventing disruptive back-to-back full-screen ads
 * (e.g. showing an Interstitial immediately after a Rewarded Ad completes).
 *
 * Persists wall-clock timestamps via asynchronous `apply()` so process death does not
 * reset the cooldown window, while maintaining a monotonic elapsed-realtime timestamp
 * for clock-skew immunity within the active process.
 */
class FullScreenAdGate(
    appContext: Context? = null,
    private val minGapMillis: Long = AdMobConstants.FULL_SCREEN_AD_MIN_GAP_MS,
    private val elapsedClockMillis: () -> Long = { SystemClock.elapsedRealtime() },
    private val wallClockMillis: () -> Long = { System.currentTimeMillis() },
) {
    companion object {
        private const val PREFS_NAME = "kuro_fullscreen_ad_gate"
        private const val KEY_LAST_FULLSCREEN_EPOCH_MS = "last_fullscreen_epoch_ms"
    }

    private val prefs = appContext?.applicationContext?.getSharedPreferences(
        PREFS_NAME,
        Context.MODE_PRIVATE,
    )

    @Volatile
    private var lastShownElapsedMs: Long? = null

    @Volatile
    private var lastShownEpochMs: Long = prefs?.getLong(KEY_LAST_FULLSCREEN_EPOCH_MS, 0L) ?: 0L

    fun recordFullScreenAdShown(
        nowElapsedMs: Long = elapsedClockMillis(),
        nowEpochMs: Long = wallClockMillis(),
    ) {
        lastShownElapsedMs = nowElapsedMs
        lastShownEpochMs = nowEpochMs
        prefs?.edit()?.putLong(KEY_LAST_FULLSCREEN_EPOCH_MS, nowEpochMs)?.apply()
    }

    fun canShowInterstitialAfterAnyFullScreen(
        nowElapsedMs: Long = elapsedClockMillis(),
        nowEpochMs: Long = wallClockMillis(),
    ): Boolean {
        val elapsedAnchor = lastShownElapsedMs
        if (elapsedAnchor != null) {
            return (nowElapsedMs - elapsedAnchor) >= minGapMillis
        }
        val epochAnchor = lastShownEpochMs
        if (epochAnchor > 0L && nowEpochMs >= epochAnchor) {
            return (nowEpochMs - epochAnchor) >= minGapMillis
        }
        return true
    }

    fun remainingGapSeconds(
        nowElapsedMs: Long = elapsedClockMillis(),
        nowEpochMs: Long = wallClockMillis(),
    ): Long {
        val elapsedAnchor = lastShownElapsedMs
        if (elapsedAnchor != null) {
            val remainingMs = (minGapMillis - (nowElapsedMs - elapsedAnchor)).coerceAtLeast(0L)
            return (remainingMs + 999L) / 1000L
        }
        val epochAnchor = lastShownEpochMs
        if (epochAnchor > 0L && nowEpochMs >= epochAnchor) {
            val remainingMs = (minGapMillis - (nowEpochMs - epochAnchor)).coerceAtLeast(0L)
            return (remainingMs + 999L) / 1000L
        }
        return 0L
    }
}
