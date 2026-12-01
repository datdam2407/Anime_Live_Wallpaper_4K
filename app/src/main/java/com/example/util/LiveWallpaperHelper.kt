package com.example.util

import android.app.Activity
import android.app.WallpaperManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import com.example.service.AnimeLiveWallpaperAlternateService
import com.example.service.AnimeLiveWallpaperService
import com.example.service.SpatialLiveWallpaperService

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
object LiveWallpaperHelper {

    fun isAnimeLiveWallpaperActive(context: Context): Boolean {
        val wm = runCatching { WallpaperManager.getInstance(context) }.getOrNull() ?: return false
        val expectedPackage = context.packageName

        val homeInfo = wm.wallpaperInfo
        if (homeInfo != null &&
            isKnownAnimeService(homeInfo.packageName, homeInfo.serviceName, expectedPackage)
        ) {
            return true
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val lockInfo = runCatching { wm.getWallpaperInfo(WallpaperManager.FLAG_LOCK) }.getOrNull()
            if (lockInfo != null &&
                isKnownAnimeService(lockInfo.packageName, lockInfo.serviceName, expectedPackage)
            ) {
                return true
            }
        }

        return false
    }

    /**
     * Picks the WallpaperService component that is NOT currently active on the Home/Lock screen.
     * Because Android's system LiveWallpaperPreview suppresses the "Home screen / Home screen and
     * lock screen" destination dialog when the requested ComponentName matches the already-active
     * wallpaper service, alternating between [AnimeLiveWallpaperService] and
     * [AnimeLiveWallpaperAlternateService] ensures the system destination dialog is presented every time.
     */
    fun getNextLiveWallpaperComponent(context: Context): ComponentName {
        val wm = runCatching { WallpaperManager.getInstance(context) }.getOrNull()
        val serviceA = ComponentName(context, AnimeLiveWallpaperService::class.java)
        val serviceB = ComponentName(context, AnimeLiveWallpaperAlternateService::class.java)

        val homeInfo = wm?.wallpaperInfo
        val homeClass = if (homeInfo?.packageName == context.packageName) homeInfo.serviceName else null
        val lockInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            runCatching { wm?.getWallpaperInfo(WallpaperManager.FLAG_LOCK) }.getOrNull()
        } else {
            null
        }
        val lockClass = if (lockInfo?.packageName == context.packageName) lockInfo.serviceName else null

        return chooseAlternateComponent(
            homeServiceName = homeClass,
            lockServiceName = lockClass,
            primaryComponent = serviceA,
            alternateComponent = serviceB,
        )
    }

    internal fun chooseAlternateComponent(
        homeServiceName: String?,
        lockServiceName: String?,
        primaryComponent: ComponentName,
        alternateComponent: ComponentName,
    ): ComponentName {
        val primaryName = primaryComponent.className
        val alternateName = alternateComponent.className
        return when {
            homeServiceName == primaryName -> alternateComponent
            homeServiceName == alternateName -> primaryComponent
            lockServiceName == primaryName -> alternateComponent
            else -> primaryComponent
        }
    }

    fun createChangeLiveWallpaperIntent(targetComponent: ComponentName): Intent {
        return Intent(WallpaperManager.ACTION_CHANGE_LIVE_WALLPAPER).apply {
            putExtra(WallpaperManager.EXTRA_LIVE_WALLPAPER_COMPONENT, targetComponent)
        }
    }

    fun createLiveWallpaperChooserIntent(): Intent {
        return Intent(WallpaperManager.ACTION_LIVE_WALLPAPER_CHOOSER)
    }

    fun getSpatialLiveWallpaperComponent(context: Context): ComponentName {
        return ComponentName(context, SpatialLiveWallpaperService::class.java)
    }

    fun createSpatialLiveWallpaperIntent(context: Context): Intent {
        return createChangeLiveWallpaperIntent(getSpatialLiveWallpaperComponent(context))
    }

    fun isComponentCurrentlyActive(
        context: Context,
        component: ComponentName,
    ): Boolean {
        val wm = runCatching { WallpaperManager.getInstance(context) }.getOrNull() ?: return false
        val homeInfo = wm.wallpaperInfo
        if (homeInfo != null &&
            matchesComponent(homeInfo.packageName, homeInfo.serviceName, component.packageName, component.className)
        ) {
            return true
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val lockInfo = runCatching { wm.getWallpaperInfo(WallpaperManager.FLAG_LOCK) }.getOrNull()
            if (lockInfo != null &&
                matchesComponent(lockInfo.packageName, lockInfo.serviceName, component.packageName, component.className)
            ) {
                return true
            }
        }
        return false
    }

    fun wasLiveWallpaperApplied(
        context: Context,
        resultCode: Int,
        expectedComponent: ComponentName?,
        wasAlreadyActiveBeforeLaunch: Boolean = false,
    ): Boolean {
        if (resultCode == Activity.RESULT_OK) return true
        if (wasAlreadyActiveBeforeLaunch) return false
        return expectedComponent != null && isComponentCurrentlyActive(context, expectedComponent)
    }

    internal fun isKnownAnimeService(
        infoPackage: String?,
        infoService: String?,
        expectedPackage: String,
    ): Boolean = matchesComponent(
        infoPackage,
        infoService,
        expectedPackage,
        AnimeLiveWallpaperService::class.java.name,
    ) || matchesComponent(
        infoPackage,
        infoService,
        expectedPackage,
        AnimeLiveWallpaperAlternateService::class.java.name,
    ) || matchesComponent(
        infoPackage,
        infoService,
        expectedPackage,
        SpatialLiveWallpaperService::class.java.name,
    )

    internal fun matchesComponent(
        infoPackage: String?,
        infoService: String?,
        expectedPackage: String,
        expectedService: String,
    ): Boolean = infoPackage == expectedPackage && infoService == expectedService
}
