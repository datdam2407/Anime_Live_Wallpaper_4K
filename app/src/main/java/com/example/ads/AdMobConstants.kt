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

    // Strict Frequency Capping & Placement Policy Intervals
    const val INTERSTITIAL_COOLDOWN_MS = 120_000L // 120s Post-Apply Exit cooldown (persisted)
    const val INTERSTITIAL_POST_APPLY_COOLDOWN_MS = 120_000L // 120s between interstitials on Post-Apply Exit
    const val INTERSTITIAL_BROWSE_COOLDOWN_MS = 150_000L // 150s between interstitials on Browse Exit
    const val FULL_SCREEN_AD_MIN_GAP_MS = 120_000L // >= 120s minimum gap after any full-screen ad (Rewarded -> Interstitial)
    const val FIRST_INSTALL_GRACE_MS = 120_000L // 120s first-install grace period for Day-1 retention
    const val SESSION_WARMUP_BROWSE_GRACE_MS = 45_000L // 45s warm-up after entering Home for Browse Exit
    const val SESSION_WARMUP_APPLY_GRACE_MS = 30_000L // 30s warm-up after entering Home for Post-Apply Exit
    const val INTERSTITIAL_SESSION_CAP = 4 // Max 4 interstitials per active session
    const val INTERSTITIAL_SESSION_RESET_IDLE_MS = 30L * 60L * 1000L // Reset session cap after >= 30 min background
    const val INTERSTITIAL_DAILY_CAP = 10 // Max 10 interstitials per rolling 24 hours
    const val INTERSTITIAL_DAILY_WINDOW_MS = 24L * 60L * 60L * 1000L // Rolling 24-hour window
    const val INTERSTITIAL_AD_MAX_AGE_MS = 50L * 60L * 1000L // 50 minutes (safely under 1-hour AdMob expiry)
    const val DETAIL_VIEW_BACK_THRESHOLD = 6 // Unified detail views across Detail / Spatial / Double / Matching
    const val SERIES_LIST_FALLBACK_VIEW_THRESHOLD = 8 // Fallback drain threshold when exiting AllAnimeSeriesRoute
    const val GRID_NATIVE_AD_INTERVAL = 6 // Default builder interval (Home 3-col tabs explicitly use 9)
    const val DETAIL_PAGER_NATIVE_AD_INTERVAL = 5 // Every 5 wallpaper images swiped in HorizontalPager

    // Anime 200 Progressive Ad Intervals (6 -> +8 -> +10 -> +12...)
    const val ANIME_200_INITIAL_AD_GAP = 6
    const val ANIME_200_AD_GAP_STEP = 2

    // Native Ad Preload Queue / Buffer (keep at 1 initially to maintain high AdMob Show Rate)
    const val NATIVE_AD_BUFFER_SIZE = 1
    const val NATIVE_AD_MAX_AGE_MS = 50L * 60L * 1000L // 50 minutes (safely under 1-hour AdMob expiry)
    const val REWARDED_AD_MAX_AGE_MS = 55L * 60L * 1000L // 55 minutes (safely under 1-hour AdMob expiry)
}
