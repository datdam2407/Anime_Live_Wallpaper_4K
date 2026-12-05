package com.example

import android.app.Application
import android.content.ComponentCallbacks2
import android.os.StrictMode
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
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
        // Track process-wide foreground/background transitions via ProcessLifecycleOwner so
        // Activity configuration changes (screen rotation) never reset or falsify session caps.
        ProcessLifecycleOwner.get().lifecycle.addObserver(
            object : DefaultLifecycleObserver {
                override fun onStart(owner: LifecycleOwner) {
                    container.interstitialAdManager.onAppForegrounded()
                }

                override fun onStop(owner: LifecycleOwner) {
                    container.interstitialAdManager.onAppBackgrounded()
                }
            },
        )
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
