# KURO — 4K, Live, Double & 3D Spatial Wallpapers


A high-performance, offline-first Android wallpaper application built with **Kotlin** and **Jetpack Compose (Material 3)**. KURO delivers 6,000+ curated static artworks, 60fps looping live wallpapers, synchronized Lock/Home screen pairs (**Double**), multi-device **Matching** sets, and gyroscope-driven **3D Spatial** wallpapers


---


## Key Features


**8-Tab Discovery Experience:** Smooth horizontal swipe and tab navigation across **Discover**, **Artworks**, **3D Spatial**, **Live**, **Double**, **Matching**, **AI Art**, and **Rating**.
**3D Spatial & Gyroscope Depth:** Hardware-accelerated OpenGL ES 2.0 shader and graphicsLayer perspective engine responding to device tilt (TYPE_ROTATION_VECTOR) and home screen page offsets.
**Double & Matching Collections:**
  - **Double:** Synchronized Lockscreen and Homescreen pairs with GPU-accelerated live transition previews and one-tap dual-screen installation (FLAG_LOCK & FLAG_SYSTEM).
  - **Matching:** 2-phone (Couple / 2 Friends) and 3-phone (3 Friends) coordinated wallpaper sets.
**Live Wallpaper Engine:** Dual-service alternating picker architecture ensuring reliable OEM compatibility (Samsung, Xiaomi/HyperOS, Oppo/ColorOS, Pixel) with automatic MediaCodec release when backgrounded.
**Custom Wallpaper Studio (Set up wallpaper):** Real-time Lockscreen/Homescreen mockup preview, brightness slider, 8 ColorMatrix filters (Original, B&W, Lordkelvin, Amaro, Lomofi, Xpro2, Brannan, Hefe), and Portrait / Original gallery downloads.
**Collection & Instant Search:** Curated collections, 400+ Anime Series grouped with smart Other fallback, and zero-latency per-CDN search with HSV color filtering.
---


## Tech Stack & Architecture


**UI & Architecture:** Jetpack Compose, Material 3, MVVM, Kotlin Coroutines & StateFlow, Android 15/16 Edge-to-Edge (targetSdk 36, minSdk 24).
**Media & Graphics:** Coil (Hardware Bitmaps + memory/disk caching), Media3 ExoPlayer, OpenGL ES 2.0, Android WallpaperManager.
**Networking & Storage:** OkHttp (shared HTTP/2 connection pool), Moshi KSP Codegen, Okio streaming disk cache, Room Database, Preferences DataStore.
**Monetization:** Google Mobile Ads SDK (Adaptive Banner, Interstitial with cooldown guard, Rewarded Ads, UMP Consent).
---


## Run Locally


1. **Clone the repository** and open the root folder in **Android Studio** (Ladybug or newer).
2. **Sync Gradle** and allow Android Studio to download dependencies.
3. **Configure AdMob / Local Keys** in your root local.properties file (do not commit this file):
   
properties
   sdk.dir=/path/to/your/Android/sdk
   ADMOB_USE_PROD=false