package com.example

import android.app.Application
import android.content.ComponentCallbacks2
import android.os.StrictMode
import coil.ImageLoader
import coil.ImageLoaderFactory
import com.example.di.AppContainer
import com.kuroanimelivewallpapers.app.BuildConfig

class KuroWallApplication : Application(), ImageLoaderFactory {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        if (BuildConfig.DEBUG) {
            StrictMode.setThreadPolicy(
                StrictMode.ThreadPolicy.Builder()
                    .detectDiskReads()
                    .detectDiskWrites()
                    .detectNetwork()
                    .penaltyLog()
                    .build(),
            )
        }
        container = AppContainer(this)
        // Startup catalog prefetch is triggered from MainActivity.onCreate() so OS/Launcher
        // binding of WallpaperService in the background never wakes the network stack or Coil.
        // MobileAds.initialize() and ad preloading remain deferred until UMP GDPR/CCPA completes.
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (::container.isInitialized && level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) {
            container.trimImageMemoryCache(level)
        }
    }

    override fun newImageLoader(): ImageLoader = container.imageLoader
}
