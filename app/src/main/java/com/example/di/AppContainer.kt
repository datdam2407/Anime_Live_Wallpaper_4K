package com.example.di

import android.app.ActivityManager
import android.content.Context
import android.util.Log
import coil.EventListener
import coil.ImageLoader
import com.kuroanimelivewallpapers.app.BuildConfig
import coil.disk.DiskCache
import coil.memory.MemoryCache
import coil.request.CachePolicy
import coil.request.ErrorResult
import coil.request.ImageRequest
import coil.size.Precision
import coil.size.Scale
import com.example.ads.AppOpenAdManager
import com.example.ads.FullScreenAdGate
import com.example.ads.GoogleMobileAdsConsentManager
import com.example.ads.InterstitialAdManager
import com.example.ads.NativeAdManager
import com.example.ads.RemoteAdConfigManager
import com.example.ads.RewardedAdManager
import com.example.analytics.FirebaseKuroAnalytics
import com.example.analytics.KuroAnalytics
import com.example.data.local.FileWallpaperLocalCache
import com.example.data.local.KuroWallDatabase
import com.example.data.local.LiveWallpaperDownloader
import com.example.data.local.SettingsDataStore
import com.example.data.local.WallpaperLocalCache
import com.example.data.remote.LiveCatalogApi
import com.example.data.remote.NetworkClient
import com.example.data.remote.NetworkModule
import com.example.data.repository.AiWallpaperRepository
import com.example.data.repository.DoubleWallpaperRepository
import com.example.data.repository.LiveWallpaperRepository
import com.example.data.repository.MatchingWallpaperRepository
import com.example.data.repository.RatingWallpaperRepository
import com.example.data.repository.SpatialWallpaperRepository
import com.example.data.repository.StaticCatalogRepository
import com.example.data.repository.WallpaperRepository
import com.example.util.BitmapCropper
import com.example.util.MediaDownloadManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

class AppContainer(context: Context) {
    private val appContext = context.applicationContext
    private val startupIoScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val startupPrefetchTriggered = AtomicBoolean(false)
    private val discoverThumbnailsPrefetched = AtomicBoolean(false)
    @Volatile
    private var imageLoaderInitialized = false

    val database: KuroWallDatabase by lazy {
        KuroWallDatabase.build(appContext)
    }

    val settingsDataStore: SettingsDataStore by lazy {
        SettingsDataStore(appContext)
    }

    val liveCatalogApi: LiveCatalogApi by lazy {
        NetworkClient.createLiveCatalogApi(appContext)
    }

    val liveWallpaperDownloader: LiveWallpaperDownloader by lazy {
        LiveWallpaperDownloader(
            context = appContext,
            downloadClient = NetworkModule.mediaOkHttpClient,
        )
    }

    val liveWallpaperRepository: LiveWallpaperRepository by lazy {
        LiveWallpaperRepository(
            api = liveCatalogApi,
            downloader = liveWallpaperDownloader,
            catalogCacheFile = File(appContext.filesDir, "live_catalog_cache_v1.json"),
        )
    }

    /**
     * File-backed JSON cache for the 6,167-item static catalog (~3-4 MB).
     * Avoids Preferences DataStore protobuf heap spikes on low-RAM devices.
     */
    val wallpaperLocalCache: WallpaperLocalCache by lazy {
        FileWallpaperLocalCache(
            file = File(appContext.filesDir, StaticCatalogRepository.DEFAULT_DISK_CACHE_FILE_NAME),
        )
    }

    private val catalogHttpClient by lazy {
        NetworkClient.getCatalogOkHttpClient(appContext)
    }

    val staticCatalogRepository: StaticCatalogRepository by lazy {
        StaticCatalogRepository(
            localCache = wallpaperLocalCache,
            okHttpClient = catalogHttpClient,
        )
    }

    val doubleWallpaperRepository: DoubleWallpaperRepository by lazy {
        DoubleWallpaperRepository(
            cacheFile = File(appContext.filesDir, DoubleWallpaperRepository.DEFAULT_DISK_CACHE_FILE_NAME),
            okHttpClient = catalogHttpClient,
        )
    }

    val matchingWallpaperRepository: MatchingWallpaperRepository by lazy {
        MatchingWallpaperRepository(
            cacheFile = File(appContext.filesDir, MatchingWallpaperRepository.DEFAULT_DISK_CACHE_FILE_NAME),
            okHttpClient = catalogHttpClient,
        )
    }

    val spatialWallpaperRepository: SpatialWallpaperRepository by lazy {
        SpatialWallpaperRepository(
            cacheFile = File(appContext.filesDir, SpatialWallpaperRepository.DEFAULT_DISK_CACHE_FILE_NAME),
            okHttpClient = catalogHttpClient,
        )
    }

    val ratingWallpaperRepository: RatingWallpaperRepository by lazy {
        RatingWallpaperRepository(
            cacheFile = File(appContext.filesDir, RatingWallpaperRepository.DEFAULT_DISK_CACHE_FILE_NAME),
            okHttpClient = catalogHttpClient,
        )
    }

    val aiWallpaperRepository: AiWallpaperRepository by lazy {
        AiWallpaperRepository(
            cacheFile = File(appContext.filesDir, AiWallpaperRepository.DEFAULT_DISK_CACHE_FILE_NAME),
            okHttpClient = catalogHttpClient,
        )
    }

    /**
     * Startup CDN prefetch triggered once from MainActivity.onCreate() completely off the Main thread:
     * - Prioritizes Static + Live catalogs first so Discover hydrates immediately during Splash.
     * - Enqueues Coil preloads for the first 12 Discover 360x640 thumbnails as soon as Static emits.
     * - Staggers secondary tab catalogs (Spatial, Double, Matching, Rating) after 350ms to prevent
     *   cold-start CPU/GC/disk spikes on 2GB RAM devices.
     */
    fun prefetchCatalogsOnStartup() {
        if (!startupPrefetchTriggered.compareAndSet(false, true)) return
        startupIoScope.launch {
            runCatching { remoteAdConfigManager.fetchAndActivateAsync() }
            runCatching { fullScreenAdGate.warmUp() }
            runCatching { interstitialAdManager.warmUp() }
            runCatching { appOpenAdManager.warmUp() }
            runCatching { com.example.ui.screens.DetailVideoPreviewCache.warmUp(appContext) }
            runCatching { MediaDownloadManager.warmUp(appContext) }
            staticCatalogRepository.prefetchCatalog(startupIoScope)
            liveWallpaperRepository.prefetchCatalog(startupIoScope)

            launch {
                runCatching {
                    val firstBatch = staticCatalogRepository.catalogUpdates.first { it.isNotEmpty() }
                    if (discoverThumbnailsPrefetched.compareAndSet(false, true)) {
                        firstBatch.take(12).forEach { wallpaper ->
                            val url = wallpaper.thumbnailUrl.ifBlank { wallpaper.imageUrl }.trim()
                            if (url.isNotEmpty()) {
                                imageLoader.enqueue(
                                    ImageRequest.Builder(appContext)
                                        .data(url)
                                        .size(360, 640)
                                        .precision(Precision.INEXACT)
                                        .scale(Scale.FILL)
                                        .memoryCachePolicy(CachePolicy.ENABLED)
                                        .diskCachePolicy(CachePolicy.ENABLED)
                                        .crossfade(false)
                                        .build(),
                                )
                            }
                        }
                    }
                }
            }

            delay(350L)
            aiWallpaperRepository.prefetchCatalog(startupIoScope)
            spatialWallpaperRepository.prefetchCatalog(startupIoScope)
            doubleWallpaperRepository.prefetchCatalog(startupIoScope)
            matchingWallpaperRepository.prefetchCatalog(startupIoScope)
            ratingWallpaperRepository.prefetchCatalog(startupIoScope)
        }
    }

    fun trimImageMemoryCache(level: Int) {
        if (!imageLoaderInitialized) return
        runCatching {
            imageLoader.memoryCache?.trimMemory(level)
        }
    }

    val imageLoader: ImageLoader by lazy {
        imageLoaderInitialized = true
        val am = appContext.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val isLowRamDevice = am?.isLowRamDevice == true
        ImageLoader.Builder(appContext)
            .okHttpClient { NetworkModule.mediaOkHttpClient }
            .eventListener(
                object : EventListener {
                    override fun onError(request: ImageRequest, result: ErrorResult) {
                        if (BuildConfig.DEBUG) {
                            runCatching {
                                Log.e(
                                    "COIL_IMAGE_ERROR",
                                    "Failed to load image data=${request.data}: ${result.throwable.javaClass.simpleName}: ${result.throwable.message}",
                                    result.throwable,
                                )
                            }
                        }
                    }
                },
            )
            .memoryCache {
                MemoryCache.Builder(appContext)
                    .maxSizePercent(if (isLowRamDevice) 0.15 else 0.22)
                    .strongReferencesEnabled(true)
                    .weakReferencesEnabled(true)
                    .build()
            }
            .diskCache {
                DiskCache.Builder()
                    .directory(appContext.cacheDir.resolve("coil_image_cache"))
                    .maxSizeBytes(256L * 1024L * 1024L)
                    .build()
            }
            .respectCacheHeaders(false)
            .allowRgb565(isLowRamDevice)
            .crossfade(false)
            .build()
    }

    val wallpaperRepository: WallpaperRepository by lazy {
        WallpaperRepository(
            redditApi = NetworkModule.redditService,
            wallpaperDao = database.wallpaperDao(),
            liveWallpaperRepository = liveWallpaperRepository,
            staticCatalogRepository = staticCatalogRepository,
        )
    }

    val bitmapCropper: BitmapCropper by lazy {
        BitmapCropper(
            context = appContext,
            okHttpClient = NetworkModule.mediaOkHttpClient,
        )
    }

    val mediaDownloadManager: MediaDownloadManager by lazy {
        MediaDownloadManager(
            context = appContext,
            mediaOkHttpClient = NetworkModule.mediaOkHttpClient,
        )
    }

    val analytics: KuroAnalytics by lazy {
        FirebaseKuroAnalytics(appContext)
    }

    val remoteAdConfigManager: RemoteAdConfigManager by lazy {
        RemoteAdConfigManager(
            context = appContext,
            analytics = analytics,
        )
    }

    val consentManager: GoogleMobileAdsConsentManager by lazy {
        GoogleMobileAdsConsentManager(
            context = appContext,
            onConsentRevoked = {
                analytics.onAdConsentRevoked()
                interstitialAdManager.clearCachedAds()
                rewardedAdManager.clearCachedAds()
                nativeAdManager.clearCachedAds()
                appOpenAdManager.clearCachedAds()
            },
        )
    }

    val fullScreenAdGate: FullScreenAdGate by lazy {
        FullScreenAdGate(
            appContext = appContext,
            minGapMillisProvider = { remoteAdConfigManager.current.afterRewardedGapMs },
        )
    }

    val interstitialAdManager: InterstitialAdManager by lazy {
        InterstitialAdManager(
            appContext = appContext,
            fullScreenAdGate = fullScreenAdGate,
            canRequestAds = { consentManager.canRequestAds.value },
            adConfigProvider = { remoteAdConfigManager.current },
            analytics = analytics,
        )
    }

    val nativeAdManager: NativeAdManager by lazy {
        NativeAdManager(
            appContext = appContext,
            canRequestAds = { consentManager.canRequestAds.value },
            adConfigProvider = { remoteAdConfigManager.current },
        )
    }

    val rewardedAdManager: RewardedAdManager by lazy {
        RewardedAdManager(
            appContext = appContext,
            fullScreenAdGate = fullScreenAdGate,
            canRequestAds = { consentManager.canRequestAds.value },
            adConfigProvider = { remoteAdConfigManager.current },
            analytics = analytics,
        )
    }

    val appOpenAdManager: AppOpenAdManager by lazy {
        AppOpenAdManager(
            appContext = appContext,
            fullScreenAdGate = fullScreenAdGate,
            canRequestAds = { consentManager.canRequestAds.value },
            isOtherFullScreenAdShowing = {
                interstitialAdManager.isAdShowing || rewardedAdManager.isAdShowing
            },
            adConfigProvider = { remoteAdConfigManager.current },
            analytics = analytics,
        )
    }
}
