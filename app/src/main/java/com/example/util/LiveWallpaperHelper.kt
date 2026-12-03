package com.example.util

import android.app.Activity
import android.app.WallpaperManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import com.example.service.AnimeLiveWallpaperAlternateService
import com.example.service.AnimeLiveWallpaperService
import com.example.service.SpatialLiveWallpaperAlternateService
import com.example.service.SpatialLiveWallpaperService
import java.util.concurrent.ConcurrentHashMap

/**
 * Lightweight timestamp/nonce receipt persisted whenever a non-preview KURO WallpaperService
 * engine starts (`onCreate` / `onSurfaceCreated` with `!isPreview`).
 *
 * Used by [LiveWallpaperHelper.wasLiveWallpaperApplied] to confirm wallpaper application even on
 * OEMs (Samsung One UI, Xiaomi HyperOS, Oppo ColorOS, Pixel Home+Lock conflicts) that return
 * `RESULT_CANCELED` from the system live wallpaper preview activity after applying the wallpaper.
 */
object LiveWallpaperApplyReceipt {
    private const val PREFS_NAME = "kuro_live_wallpaper_apply_receipts"
    private const val KEY_PREFIX_SERVICE = "service_ts_"
    private const val KEY_ANY_KURO_TS = "any_kuro_ts"

    private val inMemoryTimestamps = ConcurrentHashMap<String, Long>()

    @Volatile
    private var inMemoryAnyKuroTimestamp: Long = 0L

    fun recordNonPreviewEngineActive(
        context: Context,
        serviceClassName: String,
        timestampMs: Long = System.currentTimeMillis(),
    ) {
        if (serviceClassName.isBlank()) return
        inMemoryTimestamps.merge(serviceClassName, timestampMs, ::maxOf)
        if (timestampMs > inMemoryAnyKuroTimestamp) {
            inMemoryAnyKuroTimestamp = timestampMs
        }
        runCatching {
            val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val key = KEY_PREFIX_SERVICE + serviceClassName
            val prevService = prefs.getLong(key, 0L)
            val prevAny = prefs.getLong(KEY_ANY_KURO_TS, 0L)
            prefs.edit()
                .putLong(key, maxOf(prevService, timestampMs))
                .putLong(KEY_ANY_KURO_TS, maxOf(prevAny, timestampMs))
                .apply()
        }
    }

    fun getLastActiveTimestamp(context: Context, serviceClassName: String): Long {
        if (serviceClassName.isBlank()) return 0L
        val memTs = inMemoryTimestamps[serviceClassName] ?: 0L
        val diskTs = runCatching {
            context.applicationContext
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getLong(KEY_PREFIX_SERVICE + serviceClassName, 0L)
        }.getOrDefault(0L)
        return maxOf(memTs, diskTs)
    }

    fun getAnyKuroServiceLastActiveTimestamp(context: Context): Long {
        val memTs = inMemoryAnyKuroTimestamp
        val diskTs = runCatching {
            context.applicationContext
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getLong(KEY_ANY_KURO_TS, 0L)
        }.getOrDefault(0L)
        return maxOf(memTs, diskTs)
    }

    fun clear(context: Context) {
        inMemoryTimestamps.clear()
        inMemoryAnyKuroTimestamp = 0L
        runCatching {
            context.applicationContext
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .clear()
                .commit()
        }
    }
}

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

    /**
     * Picks the 3D Spatial WallpaperService component that is NOT currently active on the
     * Home/Lock screen so repeated 3D Spatial wallpaper switches always trigger a fresh system
     * preview and non-preview engine handoff.
     */
    fun getNextSpatialLiveWallpaperComponent(context: Context): ComponentName {
        val wm = runCatching { WallpaperManager.getInstance(context) }.getOrNull()
        val serviceA = ComponentName(context, SpatialLiveWallpaperService::class.java)
        val serviceB = ComponentName(context, SpatialLiveWallpaperAlternateService::class.java)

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

    fun isSpatialServiceComponent(component: ComponentName?): Boolean {
        val name = component?.className ?: return false
        return name == SpatialLiveWallpaperService::class.java.name ||
            name == SpatialLiveWallpaperAlternateService::class.java.name
    }

    fun createSpatialLiveWallpaperIntent(context: Context): Intent {
        return createChangeLiveWallpaperIntent(getNextSpatialLiveWallpaperComponent(context))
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
        pickerLaunchTimeMs: Long = 0L,
        usedChooserFallback: Boolean = false,
    ): Boolean {
        if (resultCode == Activity.RESULT_OK) return true

        if (pickerLaunchTimeMs > 0L) {
            if (usedChooserFallback) {
                if (LiveWallpaperApplyReceipt.getAnyKuroServiceLastActiveTimestamp(context) >= pickerLaunchTimeMs) {
                    return true
                }
            } else if (expectedComponent != null) {
                if (LiveWallpaperApplyReceipt.getLastActiveTimestamp(context, expectedComponent.className) >= pickerLaunchTimeMs) {
                    return true
                }
                // On OEM pickers that reuse an active spatial engine or switch between spatial aliases
                if (isSpatialServiceComponent(expectedComponent)) {
                    val primaryTs = LiveWallpaperApplyReceipt.getLastActiveTimestamp(
                        context,
                        SpatialLiveWallpaperService::class.java.name,
                    )
                    val altTs = LiveWallpaperApplyReceipt.getLastActiveTimestamp(
                        context,
                        SpatialLiveWallpaperAlternateService::class.java.name,
                    )
                    if (maxOf(primaryTs, altTs) >= pickerLaunchTimeMs) {
                        return true
                    }
                }
            }
        }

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
    ) || matchesComponent(
        infoPackage,
        infoService,
        expectedPackage,
        SpatialLiveWallpaperAlternateService::class.java.name,
    )

    internal fun matchesComponent(
        infoPackage: String?,
        infoService: String?,
        expectedPackage: String,
        expectedService: String,
    ): Boolean = infoPackage == expectedPackage && infoService == expectedService
}
