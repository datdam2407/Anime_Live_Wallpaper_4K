package com.example.ads

/**
 * Official Google AdMob Test IDs & Google Play Policy Frequency Constants.
 * NEVER ship production apps with test IDs, and NEVER use real IDs during development/testing.
 */
object AdMobConstants {
    // Google Official Test IDs
    const val TEST_APP_ID = "ca-app-pub-3940256099942544~3347511713"
    const val TEST_ADAPTIVE_BANNER_UNIT_ID = "ca-app-pub-3940256099942544/9214589741"
    const val TEST_INTERSTITIAL_UNIT_ID = "ca-app-pub-3940256099942544/1033173712"
    const val TEST_NATIVE_ADVANCED_UNIT_ID = "ca-app-pub-3940256099942544/2247696110"
    const val TEST_REWARDED_UNIT_ID = "ca-app-pub-3940256099942544/5224354917"
    const val TEST_APP_OPEN_UNIT_ID = "ca-app-pub-3940256099942544/9257395921"

    // Strict Frequency Capping & Placement Policy Intervals (Phase 3)
    const val INTERSTITIAL_MIN_COOLDOWN_MS = 90_000L // 90s minimum cooldown between 2 Interstitials (never < 60s)
    const val INTERSTITIAL_COOLDOWN_FLOOR_MS = 60_000L // Hard floor to prevent policy-violating spam intervals
    const val FULL_SCREEN_AD_MIN_GAP_MS = 120_000L // >= 120s minimum gap after any full-screen ad (Rewarded -> Interstitial)
    const val FIRST_INSTALL_GRACE_MS = 60_000L // 60s first-install grace period on initial install
    const val SESSION_WARMUP_GRACE_MS = 30_000L // 30s warm-up after entering Home in each new session
    const val INTERSTITIAL_SESSION_CAP = 6 // Max 6 interstitials per active session
    const val INTERSTITIAL_SESSION_RESET_IDLE_MS = 30L * 60L * 1000L // Reset session cap after >= 30 min background
    const val INTERSTITIAL_DAILY_CAP = 15 // Max 15 interstitials per rolling 24 hours
    const val INTERSTITIAL_DAILY_WINDOW_MS = 24L * 60L * 60L * 1000L // Rolling 24-hour window
    const val INTERSTITIAL_MAX_AGE_MS = 50L * 60L * 1000L // 50 minutes (safely under 1-hour AdMob expiry)
    const val INTERSTITIAL_AD_MAX_AGE_MS = INTERSTITIAL_MAX_AGE_MS
    const val INTERSTITIAL_SMART_PRELOAD_WINDOW_SECONDS = 20L // Only preload when remaining cooldown <= 20s
    const val GRID_NATIVE_AD_INTERVAL = 6 // Default builder interval (Home 3-col tabs explicitly use 9)
    const val DETAIL_PAGER_NATIVE_AD_INTERVAL = 5 // Every 5 wallpaper images swiped in HorizontalPager

    // Anime 200 Progressive Ad Intervals (6 -> +8 -> +10 -> +12...)
    const val ANIME_200_INITIAL_AD_GAP = 6
    const val ANIME_200_AD_GAP_STEP = 2

    // Native Ad Preload Queue / Buffer (keep at 1 initially to maintain high AdMob Show Rate)
    const val NATIVE_AD_BUFFER_SIZE = 1
    const val NATIVE_AD_MAX_AGE_MS = 50L * 60L * 1000L // 50 minutes (safely under 1-hour AdMob expiry)
    const val REWARDED_AD_MAX_AGE_MS = 55L * 60L * 1000L // 55 minutes (safely under 1-hour AdMob expiry)

    // App Open Ad Policy Constants (4h AdMob expiry, default cold launch >= 2, cooldown, daily cap)
    const val APP_OPEN_AD_MAX_AGE_MS = 3L * 60L * 60L * 1000L + 50L * 60L * 1000L // 3h 50m (safely under 4h expiry)
    const val APP_OPEN_MIN_LAUNCH_COUNT = 2 // Default: skip 1st cold launch; show from 2nd cold launch onward
    const val APP_OPEN_DEFAULT_COOLDOWN_MS = 180_000L // 180s (3 min) default cooldown between App Open ads
    const val APP_OPEN_DEFAULT_DAILY_CAP = 6 // Max 6 App Open ads per rolling 24 hours
    const val APP_OPEN_MIN_BACKGROUND_MS = 10_000L // Require >= 10s in background before warm-resume App Open
    const val APP_OPEN_COLD_START_WAIT_TIMEOUT_MS = 2_500L // Max wait on Splash for cold-start App Open ad load
}
