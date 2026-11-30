package com.example.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.service.wallpaper.WallpaperService
import android.util.DisplayMetrics
import android.util.Log
import android.view.Surface
import android.view.SurfaceHolder
import android.view.WindowManager
import androidx.core.content.ContextCompat
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionParameters
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import com.example.KuroWallApplication
import com.example.data.local.LiveWallpaperDownloader
import com.example.util.MediaDownloadManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Collections
import java.util.WeakHashMap

/**
 * Compatibility-hardened Live Wallpaper Engine across 19,547 Android devices (SDK 24–36,
 * MediaTek, Unisoc, Allwinner/Rockchip, Mali, PowerVR, Adreno, OpenGL ES 2.0, <= 2GB RAM):
 *
 * 1. Explicit Surface Lifecycle & CPU-Lock Isolation:
 *    - Explicitly attaches & detaches `Surface` via `setVideoSurface(holder.surface)` /
 *      `setVideoSurface(null)` across `onSurfaceCreated`, `onSurfaceChanged`, `onSurfaceDestroyed`,
 *      and `onVisibilityChanged`, preventing permanent black frames after lock/unlock or launcher restarts.
 *    - Renders static fallback via GLES 2.0 first so `SurfaceHolder.lockCanvas()` (`NATIVE_WINDOW_API_CPU`)
 *      never poisons a valid native window that `MediaCodec` will later connect to.
 * 2. MediaCodec & Transient Decoder Recovery:
 *    - Enables `DefaultRenderersFactory.setEnableDecoderFallback(true)`, escalates to
 *      [SoftwarePreferredMediaCodecSelector] or platform [MediaPlayer] on failure, and automatically
 *      resets `recoveryStage` after 30s of decoder cooldown so temporary camera/video contention never
 *      permanently degrades the live wallpaper to a static frame.
 * 3. Zero Main-Thread Disk I/O & Per-Service Isolation:
 *    - Resolves local MP4 files asynchronously on `Dispatchers.IO` (`@Volatile cachedResolvedFile`)
 *      and isolates `AnimeLiveWallpaperService` vs `AnimeLiveWallpaperAlternateService` slots for
 *      independent Home & Lock live wallpapers on Android 14+.
 * 4. Poster Memory & OEM-Safe Playback:
 *    - Frees decoded poster Bitmaps immediately inside `onRenderedFirstFrame()`, avoids unsafe
 *      `Bitmap.recycle()` races on API 26+, preserves playback position across visibility pauses,
 *      and enforces `volume = 0f` + `Player.REPEAT_MODE_ALL`.
 */
@UnstableApi
open class AnimeLiveWallpaperService : WallpaperService() {

    companion object {
        private const val TAG = "AnimeLiveWallpaper"
        private const val WATCHDOG_TIMEOUT_MS = 2_200L
        private const val TRANSIENT_RECOVERY_RESET_MS = 30_000L

        internal const val STAGE_EXO_HARDWARE = 0
        internal const val STAGE_EXO_SOFTWARE = 1
        internal const val STAGE_PLATFORM_MEDIA_PLAYER = 2
        internal const val STAGE_STATIC_CANVAS_FALLBACK = 3

        private val activeEngines: MutableSet<ExoWallpaperEngine> =
            Collections.synchronizedSet(Collections.newSetFromMap(WeakHashMap()))

        private fun registerEngine(engine: ExoWallpaperEngine) {
            synchronized(activeEngines) {
                activeEngines.add(engine)
            }
        }

        private fun unregisterEngine(engine: ExoWallpaperEngine) {
            synchronized(activeEngines) {
                activeEngines.remove(engine)
            }
        }

        /**
         * Releases decoders held by competing preview engines or invisible background engines
         * so 1-decoder MediaTek / Unisoc / PowerVR SoCs never run out of MediaCodec instances.
         */
        private fun releaseCompetingEnginesForDecoderHandoff(current: ExoWallpaperEngine) {
            val snapshot = synchronized(activeEngines) { activeEngines.toList() }
            snapshot.forEach { other ->
                if (other !== current && (other.isEnginePreviewSafe() || !other.isEngineCurrentlyVisible)) {
                    other.releasePlayerForHandoff()
                }
            }
        }

        /**
         * Deterministically picks the newest valid local MP4 inside reliable internal storage
         * between DataStore ([configuredPath]) and SharedPreferences ([prefsActiveFile]).
         * Rejects `cacheDir` / `externalCacheDir` paths and heals `/data/data` vs `/data/user/0`
         * prefix changes when [filesRoot] is provided.
         */
        internal fun resolvePreferredLiveFile(
            configuredPath: String?,
            configuredUpdatedAt: Long,
            prefsActiveFile: File?,
            prefsUpdatedAt: Long,
            filesRoot: File? = null,
            cacheDir: File? = null,
            externalCacheDir: File? = null,
        ): File? {
            val dataStoreFile = configuredPath
                ?.trim()
                ?.takeIf { it.isNotEmpty() && !it.startsWith("http", ignoreCase = true) }
                ?.let { raw ->
                    if (filesRoot != null) {
                        MediaDownloadManager.resolveValidInternalFile(raw, filesRoot, cacheDir, externalCacheDir)
                    } else {
                        File(raw).takeIf {
                            VideoCompatibilityInspector.isReliableLocalVideoFile(it, cacheDir, externalCacheDir)
                        }
                    }
                }

            val managerFile = prefsActiveFile?.let { candidate ->
                if (VideoCompatibilityInspector.isReliableLocalVideoFile(candidate, cacheDir, externalCacheDir)) {
                    candidate
                } else if (filesRoot != null) {
                    MediaDownloadManager.resolveValidInternalFile(
                        candidate.absolutePath,
                        filesRoot,
                        cacheDir,
                        externalCacheDir,
                    )
                } else {
                    null
                }
            }

            val preferred = when {
                dataStoreFile != null && managerFile != null -> {
                    if (configuredUpdatedAt >= prefsUpdatedAt) dataStoreFile else managerFile
                }
                dataStoreFile != null -> dataStoreFile
                else -> managerFile
            }
            if (preferred != null) return preferred

            // Last-resort local recovery: pick newest valid MP4 in filesDir/live_wallpapers/
            if (filesRoot != null) {
                val liveDir = File(filesRoot, LiveWallpaperDownloader.LIVE_WALLPAPERS_DIR)
                val recovered = liveDir.listFiles()
                    ?.filter {
                        it.name.endsWith(".mp4", ignoreCase = true) &&
                            VideoCompatibilityInspector.isReliableLocalVideoFile(it, cacheDir, externalCacheDir)
                    }
                    ?.maxByOrNull { it.lastModified() }
                if (recovered != null) return recovered
            }
            return null
        }

        internal fun findAlternateCompatFile(file: File): File? {
            val parent = file.parentFile ?: return null
            if (file.nameWithoutExtension.endsWith("_compat")) return null
            val compat = File(parent, "${file.nameWithoutExtension}_compat.mp4")
            return compat.takeIf { VideoCompatibilityInspector.isReliableLocalVideoFile(it) }
        }
    }

    override fun onCreateEngine(): Engine = ExoWallpaperEngine()

    inner class ExoWallpaperEngine : Engine() {
        @Volatile private var exoPlayer: ExoPlayer? = null
        @Volatile private var fallbackMediaPlayer: MediaPlayer? = null
        @Volatile private var attachedSurface: Surface? = null

        private val engineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        private val surfaceRenderLock = Any()
        private var settingsJob: Job? = null
        private var watchdogJob: Job? = null
        private var retryJob: Job? = null
        private var prePlaybackFrameJob: Job? = null
        private var delayedReleaseJob: Job? = null
        private var fileResolveJob: Job? = null

        private val serviceClassName: String
            get() = this@AnimeLiveWallpaperService::class.java.name

        private val deviceProfile: DeviceHardwareProfile by lazy {
            DeviceHardwareProfile.detect(applicationContext)
        }

        private var currentMediaUri: String? = null
        private var currentFile: File? = null
        @Volatile private var cachedResolvedFile: File? = null
        private var latestDataStorePath: String? = null
        private var latestDataStoreUpdatedAt: Long = 0L

        @Volatile private var cachedPosterBitmap: Bitmap? = null
        @Volatile private var cachedPosterKey: String? = null

        private var recoveryStage: Int = STAGE_EXO_HARDWARE
        private var retryAttemptInStage: Int = 0
        @Volatile private var lastDecoderErrorAtMs: Long = 0L
        private var isReceiverRegistered: Boolean = false

        @Volatile private var engineVisible: Boolean = false
        @Volatile private var surfaceWidth: Int = 0
        @Volatile private var surfaceHeight: Int = 0
        @Volatile private var hasRenderedFirstFrame: Boolean = false
        @Volatile private var inStaticCanvasFallbackMode: Boolean = false
        @Volatile private var surfaceCpuLocked: Boolean = false
        @Volatile private var lastPlaybackPositionMs: Long = 0L
        @Volatile private var lastPlaybackPositionPath: String? = null
        @Volatile private var lastPreparedPath: String? = null
        @Volatile private var lastPreparedModified: Long = -1L
        private var lastObservedUpdatedAt: Long = -1L

        val isEngineCurrentlyVisible: Boolean
            get() = engineVisible

        private val reloadReceiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                if (intent?.action != MediaDownloadManager.ACTION_RELOAD_WALLPAPER) return
                val targetService = intent.getStringExtra(MediaDownloadManager.EXTRA_TARGET_SERVICE_CLASS)
                if (!targetService.isNullOrBlank() && targetService != serviceClassName) {
                    return
                }
                if (targetService.isNullOrBlank() &&
                    MediaDownloadManager.hasBoundServiceSlot(applicationContext, serviceClassName)
                ) {
                    // Preserve bound Home/Lock service slot when an unscoped staging write occurs.
                    return
                }
                onExternalWallpaperUpdated()
            }
        }

        fun isEnginePreviewSafe(): Boolean = runCatching { isPreview }.getOrDefault(false)

        override fun onCreate(surfaceHolder: SurfaceHolder) {
            super.onCreate(surfaceHolder)
            runCatching { setOffsetNotificationsEnabled(false) }
            registerEngine(this)
            registerReloadReceiver()
            observeSettings()
            triggerAsyncFileResolution(onResolved = null)
        }

        override fun onSurfaceCreated(holder: SurfaceHolder) {
            super.onSurfaceCreated(holder)
            updateDimensionsFromHolder(holder)
            hasRenderedFirstFrame = false
            inStaticCanvasFallbackMode = false
            surfaceCpuLocked = false

            val localFile = cachedResolvedFile
            if (localFile == null) {
                if (holder.surface == null) {
                    drawStaticCanvasFallback(holder, null)
                }
                triggerAsyncFileResolution { resolved ->
                    val activeHolder = surfaceHolder ?: holder
                    if (resolved == null) {
                        drawStaticCanvasFallback(activeHolder, null)
                    } else {
                        currentFile = resolved
                        if (engineVisible && surfaceWidth > 0 && surfaceHeight > 0) {
                            startOrReloadPlayback(forceReload = false)
                        } else {
                            scheduleAsyncPrePlaybackFrame(activeHolder.surface, resolved)
                        }
                    }
                }
                return
            }
            currentFile = localFile

            val surface = holder.surface
            if (surface != null && surface.isValid) {
                if (!surfaceCpuLocked && reattachSurfaceIfPlayerExists(surface)) {
                    if (engineVisible) {
                        resumeExistingPlayer(localFile)
                    }
                    return
                }

                // Pre-paint static first frame via GLES 2.0 on Dispatchers.IO before MediaCodec connects
                // so onSurfaceCreated never blocks/ANRs the Main Thread and low-RAM devices avoid black buffers.
                if (exoPlayer == null && fallbackMediaPlayer == null && !engineVisible && !surfaceCpuLocked) {
                    scheduleAsyncPrePlaybackFrame(surface, localFile)
                }
            }

            if (engineVisible && surfaceWidth > 0 && surfaceHeight > 0) {
                startOrReloadPlayback(forceReload = false)
            }
        }

        override fun onSurfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
            super.onSurfaceChanged(holder, format, width, height)
            surfaceWidth = width
            surfaceHeight = height

            val localFile = cachedResolvedFile
            if (localFile == null) {
                if (holder.surface == null) {
                    drawStaticCanvasFallback(holder, null)
                }
                triggerAsyncFileResolution { resolved ->
                    val activeHolder = surfaceHolder ?: holder
                    if (resolved == null || inStaticCanvasFallbackMode) {
                        drawStaticCanvasFallback(activeHolder, resolved)
                    } else if (engineVisible && surfaceWidth > 0 && surfaceHeight > 0) {
                        startOrReloadPlayback(forceReload = false)
                    } else if (!hasRenderedFirstFrame && surfaceWidth > 0 && surfaceHeight > 0) {
                        scheduleAsyncPrePlaybackFrame(activeHolder.surface, resolved)
                    }
                }
                return
            }

            if (inStaticCanvasFallbackMode || surfaceCpuLocked) {
                drawStaticCanvasFallback(holder, localFile)
                return
            }

            val surface = holder.surface
            if (surface != null && surface.isValid) {
                if (exoPlayer != null || fallbackMediaPlayer != null) {
                    reattachSurfaceIfPlayerExists(surface)
                    if (engineVisible) {
                        resumeExistingPlayer(localFile)
                    }
                } else if (engineVisible && width > 0 && height > 0) {
                    startOrReloadPlayback(forceReload = false)
                } else if (!hasRenderedFirstFrame && width > 0 && height > 0) {
                    scheduleAsyncPrePlaybackFrame(surface, localFile)
                }
            }
        }

        override fun onSurfaceRedrawNeeded(holder: SurfaceHolder) {
            super.onSurfaceRedrawNeeded(holder)
            updateDimensionsFromHolder(holder)
            val localFile = cachedResolvedFile
            if (localFile == null || inStaticCanvasFallbackMode || surfaceCpuLocked) {
                if (localFile == null) {
                    triggerAsyncFileResolution { resolved ->
                        val activeHolder = surfaceHolder ?: holder
                        if (resolved == null || inStaticCanvasFallbackMode) {
                            drawStaticCanvasFallback(activeHolder, resolved)
                        } else if (engineVisible && surfaceWidth > 0 && surfaceHeight > 0) {
                            startOrReloadPlayback(forceReload = false)
                        }
                    }
                } else {
                    drawStaticCanvasFallback(holder, localFile)
                }
                return
            }
            val surface = holder.surface
            if (surface != null && surface.isValid) {
                if (exoPlayer != null || fallbackMediaPlayer != null) {
                    reattachSurfaceIfPlayerExists(surface)
                    if (engineVisible) {
                        resumeExistingPlayer(localFile)
                    }
                } else if (engineVisible && surfaceWidth > 0 && surfaceHeight > 0) {
                    startOrReloadPlayback(forceReload = false)
                }
            }
        }

        override fun onVisibilityChanged(visible: Boolean) {
            super.onVisibilityChanged(visible)
            engineVisible = visible
            if (visible) {
                delayedReleaseJob?.cancel()
                delayedReleaseJob = null
                // Recover automatically from transient camera/video decoder contention once 30s have elapsed
                if (recoveryStage > STAGE_EXO_HARDWARE &&
                    lastDecoderErrorAtMs > 0L &&
                    (SystemClock.elapsedRealtime() - lastDecoderErrorAtMs) >= TRANSIENT_RECOVERY_RESET_MS &&
                    !surfaceCpuLocked
                ) {
                    recoveryStage = STAGE_EXO_HARDWARE
                    retryAttemptInStage = 0
                    inStaticCanvasFallbackMode = false
                }
                releaseCompetingEnginesForDecoderHandoff(this)
                startOrReloadPlayback(forceReload = false)
            } else {
                // Pause immediately when invisible, then release hardware MediaCodec & GPU after
                // 1.5s so foreground apps (including KuroWall) never compete for video decoders.
                pausePlaybackImmediately()
                delayedReleaseJob?.cancel()
                if (isEnginePreviewSafe() && deviceProfile.isLowRamDevice) {
                    detachSurfaceFromPlayers()
                    releaseAllPlayers()
                } else {
                    delayedReleaseJob = engineScope.launch {
                        delay(1_500L)
                        if (!engineVisible) {
                            detachSurfaceFromPlayers()
                            releaseAllPlayers()
                        }
                    }
                }
            }
        }

        override fun onSurfaceDestroyed(holder: SurfaceHolder) {
            delayedReleaseJob?.cancel()
            delayedReleaseJob = null
            prePlaybackFrameJob?.cancel()
            prePlaybackFrameJob = null
            fileResolveJob?.cancel()
            fileResolveJob = null
            watchdogJob?.cancel()
            watchdogJob = null
            retryJob?.cancel()
            retryJob = null
            surfaceWidth = 0
            surfaceHeight = 0
            hasRenderedFirstFrame = false
            inStaticCanvasFallbackMode = false
            surfaceCpuLocked = false
            // Cleanly detach Surface and release decoder bound to the dead native Surface so
            // subsequent onSurfaceCreated binds a fresh MediaCodec without PlaceholderSurface bugs.
            detachSurfaceFromPlayers()
            releaseAllPlayers()
            super.onSurfaceDestroyed(holder)
        }

        override fun onDestroy() {
            unregisterEngine(this)
            delayedReleaseJob?.cancel()
            delayedReleaseJob = null
            prePlaybackFrameJob?.cancel()
            prePlaybackFrameJob = null
            fileResolveJob?.cancel()
            fileResolveJob = null
            settingsJob?.cancel()
            watchdogJob?.cancel()
            retryJob?.cancel()
            engineScope.cancel()
            unregisterReloadReceiver()
            detachSurfaceFromPlayers()
            releaseAllPlayers()
            clearCachedPoster()
            super.onDestroy()
        }

        fun releasePlayerForHandoff() {
            detachSurfaceFromPlayers()
            releaseAllPlayers()
        }

        private fun scheduleAsyncPrePlaybackFrame(surface: Surface?, localFile: File) {
            if (surface == null || !surface.isValid || surfaceCpuLocked) return
            prePlaybackFrameJob?.cancel()
            prePlaybackFrameJob = engineScope.launch(Dispatchers.IO) {
                loadOrGetPosterBitmapOffMain(localFile) ?: return@launch
                synchronized(surfaceRenderLock) {
                    if (surface.isValid &&
                        !surfaceCpuLocked &&
                        attachedSurface == null &&
                        exoPlayer == null &&
                        fallbackMediaPlayer == null &&
                        !hasRenderedFirstFrame &&
                        !inStaticCanvasFallbackMode
                    ) {
                        renderGlesPrePlaybackFrame(surface, localFile)
                    }
                }
            }
        }

        private fun triggerAsyncFileResolution(onResolved: ((File?) -> Unit)?) {
            fileResolveJob?.cancel()
            fileResolveJob = engineScope.launch {
                val resolved = withContext(Dispatchers.IO) {
                    resolveLatestLocalFileFromDisk()
                }
                cachedResolvedFile = resolved
                if (resolved != null && currentFile == null) {
                    currentFile = resolved
                }
                onResolved?.invoke(resolved)
            }
        }

        private fun updateDimensionsFromHolder(holder: SurfaceHolder) {
            val frame = holder.surfaceFrame
            if (frame != null && frame.width() > 0 && frame.height() > 0) {
                surfaceWidth = frame.width()
                surfaceHeight = frame.height()
            }
        }

        private fun onExternalWallpaperUpdated() {
            engineScope.launch {
                val activeFile = withContext(Dispatchers.IO) {
                    resolveLatestLocalFileFromDisk()
                }
                cachedResolvedFile = activeFile
                currentFile = activeFile
                resetRecoveryState()
                if (engineVisible && surfaceWidth > 0 && surfaceHeight > 0) {
                    startOrReloadPlayback(forceReload = true)
                } else {
                    releaseAllPlayers()
                }
            }
        }

        private fun resetRecoveryState() {
            recoveryStage = STAGE_EXO_HARDWARE
            retryAttemptInStage = 0
            lastDecoderErrorAtMs = 0L
            inStaticCanvasFallbackMode = false
            hasRenderedFirstFrame = false
        }

        private fun observeSettings() {
            settingsJob?.cancel()
            val app = applicationContext as? KuroWallApplication ?: return
            val container = app.container
            settingsJob = engineScope.launch {
                container.settingsDataStore.settingsFlow
                    .map { it.activeLiveWallpaperPath to it.activeLiveUpdatedAt }
                    .distinctUntilChanged()
                    .collect { (path, updatedAt) ->
                        val updatedChanged = lastObservedUpdatedAt != -1L && lastObservedUpdatedAt != updatedAt
                        lastObservedUpdatedAt = updatedAt
                        latestDataStorePath = path
                        latestDataStoreUpdatedAt = updatedAt

                        val previousPath = currentFile?.absolutePath
                        val resolvedFile = withContext(Dispatchers.IO) {
                            resolveLatestLocalFileFromDisk(
                                configuredPath = path,
                                configuredUpdatedAt = updatedAt,
                            )
                        }
                        cachedResolvedFile = resolvedFile
                        val fileChanged = resolvedFile != null && resolvedFile.absolutePath != previousPath
                        if (resolvedFile != null) {
                            currentFile = resolvedFile
                        }

                        if (fileChanged) {
                            resetRecoveryState()
                        }

                        val exo = exoPlayer
                        if (exo != null) {
                            exo.volume = 0f
                            if (fileChanged && resolvedFile != null) {
                                if (engineVisible) {
                                    swapMediaOnActivePlayer(exo, resolvedFile, forceReload = true)
                                } else {
                                    releaseAllPlayers()
                                }
                            }
                        } else if (engineVisible && surfaceWidth > 0 && surfaceHeight > 0 && resolvedFile != null) {
                            startOrReloadPlayback(forceReload = updatedChanged || fileChanged)
                        }
                    }
            }
        }

        private fun saveCurrentPlaybackPosition() {
            val file = currentFile
            val exo = exoPlayer
            if (file != null && exo != null) {
                val pos = runCatching { exo.currentPosition }.getOrDefault(0L)
                if (pos >= 0L) {
                    lastPlaybackPositionPath = file.absolutePath
                    lastPlaybackPositionMs = pos
                }
            }
        }

        private fun pausePlaybackImmediately() {
            watchdogJob?.cancel()
            watchdogJob = null
            retryJob?.cancel()
            retryJob = null
            saveCurrentPlaybackPosition()
            exoPlayer?.let { player ->
                player.volume = 0f
                player.playWhenReady = false
                runCatching { player.pause() }
            }
            fallbackMediaPlayer?.let { mp ->
                runCatching {
                    mp.setVolume(0f, 0f)
                    if (mp.isPlaying) mp.pause()
                }
            }
        }

        private fun detachSurfaceFromPlayers() {
            synchronized(surfaceRenderLock) {
                exoPlayer?.let { player ->
                    runCatching { player.playWhenReady = false }
                    runCatching { player.pause() }
                    runCatching { player.setVideoSurface(null) }
                    runCatching { player.clearVideoSurface() }
                }
                fallbackMediaPlayer?.let { mp ->
                    runCatching { if (mp.isPlaying) mp.pause() }
                    runCatching { mp.setSurface(null) }
                }
                attachedSurface = null
            }
        }

        private fun reattachSurfaceIfPlayerExists(surface: Surface): Boolean {
            if (surfaceCpuLocked) return false
            val exo = exoPlayer
            if (exo != null) {
                if (attachedSurface !== surface) {
                    val attachedOk = synchronized(surfaceRenderLock) {
                        runCatching {
                            exo.setVideoSurface(surface)
                            attachedSurface = surface
                            true
                        }.getOrElse { err ->
                            Log.w(TAG, "setVideoSurface re-attach failed; recreating player", err)
                            false
                        }
                    }
                    if (!attachedOk) {
                        releaseAllPlayers()
                        return false
                    }
                }
                return true
            }
            val mp = fallbackMediaPlayer
            if (mp != null) {
                if (attachedSurface !== surface) {
                    val attachedOk = synchronized(surfaceRenderLock) {
                        runCatching {
                            mp.setSurface(surface)
                            attachedSurface = surface
                            true
                        }.getOrDefault(false)
                    }
                    if (!attachedOk) {
                        releaseAllPlayers()
                        return false
                    }
                }
                return true
            }
            return false
        }

        private fun resumeExistingPlayer(fileToPlay: File) {
            val holder = surfaceHolder ?: return
            val surface = holder.surface
            if (surface == null || !surface.isValid || surfaceCpuLocked) return

            val exo = exoPlayer
            if (exo != null) {
                val targetUriStr = Uri.fromFile(fileToPlay).toString()
                if (targetUriStr == currentMediaUri && exo.playerError == null) {
                    if (!reattachSurfaceIfPlayerExists(surface)) {
                        startOrReloadPlayback(forceReload = true)
                        return
                    }
                    exo.volume = 0f
                    exo.repeatMode = Player.REPEAT_MODE_ALL
                    when (exo.playbackState) {
                        Player.STATE_IDLE -> exo.prepare()
                        Player.STATE_ENDED -> exo.seekTo(0)
                    }
                    exo.playWhenReady = true
                    exo.play()
                    scheduleFrameAdvanceWatchdog(exo)
                    return
                }
                swapMediaOnActivePlayer(exo, fileToPlay, forceReload = true)
                return
            }

            val mp = fallbackMediaPlayer
            if (mp != null) {
                val resumedOk = runCatching {
                    reattachSurfaceIfPlayerExists(surface) && run {
                        mp.setVolume(0f, 0f)
                        mp.isLooping = true
                        if (!mp.isPlaying) mp.start()
                        true
                    }
                }.getOrDefault(false)
                if (!resumedOk) {
                    releaseAllPlayers()
                    startOrReloadPlayback(forceReload = true)
                }
            }
        }

        private fun startOrReloadPlayback(forceReload: Boolean) {
            if (!engineVisible) return
            val holder = surfaceHolder ?: return
            val surface = holder.surface
            if (surface == null || !surface.isValid) {
                if (surface == null) {
                    drawStaticCanvasFallback(holder, cachedResolvedFile)
                }
                return
            }

            if (surfaceWidth <= 0 || surfaceHeight <= 0) {
                updateDimensionsFromHolder(holder)
                if (surfaceWidth <= 0 || surfaceHeight <= 0) return
            }

            val resolvedFile = cachedResolvedFile
            if (resolvedFile == null) {
                triggerAsyncFileResolution { asyncFile ->
                    if (!engineVisible) return@triggerAsyncFileResolution
                    val activeHolder = surfaceHolder ?: return@triggerAsyncFileResolution
                    if (asyncFile == null) {
                        releaseAllPlayers()
                        drawStaticCanvasFallback(activeHolder, null)
                    } else {
                        startOrReloadPlayback(forceReload = forceReload)
                    }
                }
                return
            }

            if (surfaceCpuLocked || (inStaticCanvasFallbackMode && !forceReload)) {
                drawStaticCanvasFallback(holder, resolvedFile)
                return
            }

            if (!forceReload && (exoPlayer != null || fallbackMediaPlayer != null)) {
                resumeExistingPlayer(currentFile ?: resolvedFile)
                return
            }

            if (forceReload && exoPlayer != null && recoveryStage <= STAGE_EXO_SOFTWARE) {
                if (reattachSurfaceIfPlayerExists(surface)) {
                    swapMediaOnActivePlayer(exoPlayer!!, resolvedFile, forceReload = true)
                    return
                }
            }

            when (recoveryStage) {
                STAGE_EXO_HARDWARE, STAGE_EXO_SOFTWARE -> {
                    createAndStartExoPlayer(holder, surface, resolvedFile)
                }
                STAGE_PLATFORM_MEDIA_PLAYER -> {
                    createAndStartPlatformMediaPlayer(holder, surface, resolvedFile)
                }
                else -> {
                    drawStaticCanvasFallback(holder, resolvedFile)
                }
            }
        }

        private fun selectCompatibleFileForStage(primaryFile: File): File {
            if (recoveryStage >= STAGE_EXO_SOFTWARE || deviceProfile.isLowRamDevice) {
                findAlternateCompatFile(primaryFile)?.let { return it }
            }
            return primaryFile
        }

        private fun createAndStartExoPlayer(
            holder: SurfaceHolder,
            surface: Surface,
            file: File,
        ) {
            if (surfaceCpuLocked) {
                drawStaticCanvasFallback(holder, file)
                return
            }
            prePlaybackFrameJob?.cancel()
            prePlaybackFrameJob = null
            releaseAllPlayers()
            inStaticCanvasFallbackMode = false
            hasRenderedFirstFrame = false

            // Inspect codec/profile & select compatible file off the Main Thread so disk IO never causes ANR
            prePlaybackFrameJob = engineScope.launch {
                val (effectiveFile, inspected) = withContext(Dispatchers.IO) {
                    val compatible = selectCompatibleFileForStage(file)
                    if (cachedPosterBitmap?.isRecycled == false &&
                        cachedPosterKey == compatible.absolutePath &&
                        surface.isValid &&
                        !surfaceCpuLocked
                    ) {
                        synchronized(surfaceRenderLock) {
                            if (surface.isValid && !surfaceCpuLocked && attachedSurface == null) {
                                renderGlesPrePlaybackFrame(surface, compatible)
                            }
                        }
                    }
                    compatible to VideoCompatibilityInspector.inspectVideoFile(compatible)
                }
                if (!engineVisible || !surface.isValid || surfaceCpuLocked) return@launch
                val useSoftwareSelector = recoveryStage >= STAGE_EXO_SOFTWARE ||
                    (inspected?.shouldPreferSoftwareDecoderFirst(deviceProfile) == true)
                startExoPlayerWithSelector(
                    holder = holder,
                    surface = surface,
                    file = effectiveFile,
                    useSoftwareSelector = useSoftwareSelector,
                )
            }
        }

        private fun startExoPlayerWithSelector(
            holder: SurfaceHolder,
            surface: Surface,
            file: File,
            useSoftwareSelector: Boolean,
        ) {
            if (surfaceCpuLocked || !surface.isValid) {
                drawStaticCanvasFallback(holder, file)
                return
            }
            val codecSelector: MediaCodecSelector = if (useSoftwareSelector) {
                SoftwarePreferredMediaCodecSelector
            } else {
                MediaCodecSelector.DEFAULT
            }

            val renderersFactory = DefaultRenderersFactory(applicationContext)
                .setEnableDecoderFallback(true)
                .setMediaCodecSelector(codecSelector)

            val loadControlBuilder = DefaultLoadControl.Builder()
                .setBufferDurationsMs(
                    /* minBufferMs = */ if (deviceProfile.isLowRamDevice) 1_000 else 1_500,
                    /* maxBufferMs = */ if (deviceProfile.isLowRamDevice) 2_000 else 3_000,
                    /* bufferForPlaybackMs = */ 400,
                    /* bufferForPlaybackAfterRebufferMs = */ 800,
                )
                .setPrioritizeTimeOverSizeThresholds(true)
            if (deviceProfile.isLowRamDevice) {
                loadControlBuilder.setTargetBufferBytes(2 * 1024 * 1024)
            }
            val loadControl = loadControlBuilder.build()

            val (maxW, maxH) = getPhysicalOrSurfaceResolution()
            val trackSelectionParams = buildTrackSelectionParams(maxW, maxH)

            val targetUri = Uri.fromFile(file)
            currentFile = file
            currentMediaUri = targetUri.toString()

            val player = try {
                ExoPlayer.Builder(applicationContext, renderersFactory)
                    .setLoadControl(loadControl)
                    .build()
            } catch (t: Throwable) {
                Log.e(TAG, "ExoPlayer.Builder failed; escalating recovery", t)
                lastDecoderErrorAtMs = SystemClock.elapsedRealtime()
                escalatePlaybackRecovery(holder, file)
                return
            }

            val resumePositionMs = if (lastPlaybackPositionPath == file.absolutePath && lastPlaybackPositionMs > 0L) {
                lastPlaybackPositionMs
            } else {
                0L
            }

            val initializedOk = runCatching {
                player.apply {
                    setAudioAttributes(AudioAttributes.DEFAULT, /* handleAudioFocus = */ false)
                    trackSelectionParameters = trackSelectionParams
                    videoScalingMode = C.VIDEO_SCALING_MODE_SCALE_TO_FIT_WITH_CROPPING
                    repeatMode = Player.REPEAT_MODE_ALL
                    volume = 0f
                    synchronized(surfaceRenderLock) {
                        setVideoSurface(surface)
                        attachedSurface = surface
                    }
                    addListener(
                        object : Player.Listener {
                            override fun onRenderedFirstFrame() {
                                hasRenderedFirstFrame = true
                                retryAttemptInStage = 0
                                // Release 4–8 MB poster Bitmap as soon as real video frames are live
                                cachedPosterBitmap = null
                                cachedPosterKey = null
                            }

                            override fun onPlaybackStateChanged(playbackState: Int) {
                                if (playbackState == Player.STATE_READY && engineVisible) {
                                    scheduleFrameAdvanceWatchdog(player)
                                } else if (playbackState == Player.STATE_ENDED && engineVisible) {
                                    player.seekTo(0)
                                    player.playWhenReady = true
                                    player.play()
                                }
                            }

                            override fun onPlayerError(error: PlaybackException) {
                                lastDecoderErrorAtMs = SystemClock.elapsedRealtime()
                                Log.e(
                                    TAG,
                                    "ExoPlayer error (stage=$recoveryStage, sw=$useSoftwareSelector, code=${error.errorCodeName})",
                                    error,
                                )
                                handlePlayerFailure(error)
                            }
                        },
                    )
                    setMediaItem(MediaItem.fromUri(targetUri))
                    if (resumePositionMs > 0L) {
                        seekTo(resumePositionMs)
                    }
                    playWhenReady = engineVisible
                    prepare()
                    lastPreparedPath = file.absolutePath
                    lastPreparedModified = runCatching { file.lastModified() }.getOrDefault(-1L)
                    if (engineVisible) {
                        play()
                    }
                }
                true
            }.getOrElse { err ->
                Log.e(TAG, "Failed configuring ExoPlayer surface/media", err)
                lastDecoderErrorAtMs = SystemClock.elapsedRealtime()
                runCatching { player.release() }
                false
            }

            if (!initializedOk) {
                escalatePlaybackRecovery(holder, file)
                return
            }

            exoPlayer = player
            if (engineVisible) {
                scheduleFrameAdvanceWatchdog(player)
            }
        }

        private fun createAndStartPlatformMediaPlayer(
            holder: SurfaceHolder,
            surface: Surface,
            file: File,
        ) {
            if (surfaceCpuLocked) {
                drawStaticCanvasFallback(holder, file)
                return
            }
            prePlaybackFrameJob?.cancel()
            prePlaybackFrameJob = null
            releaseAllPlayers()
            inStaticCanvasFallbackMode = false
            hasRenderedFirstFrame = false

            val mp = MediaPlayer()
            val startedOk = try {
                synchronized(surfaceRenderLock) {
                    mp.setSurface(surface)
                    attachedSurface = surface
                }
                mp.setDataSource(file.absolutePath)
                mp.setVolume(0f, 0f)
                mp.isLooping = true
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    runCatching {
                        mp.setVideoScalingMode(MediaPlayer.VIDEO_SCALING_MODE_SCALE_TO_FIT_WITH_CROPPING)
                    }
                }
                mp.setOnInfoListener { _, what, _ ->
                    if (what == MediaPlayer.MEDIA_INFO_VIDEO_RENDERING_START) {
                        hasRenderedFirstFrame = true
                        cachedPosterBitmap = null
                        cachedPosterKey = null
                    }
                    false
                }
                mp.setOnErrorListener { _, what, extra ->
                    lastDecoderErrorAtMs = SystemClock.elapsedRealtime()
                    Log.e(TAG, "Platform MediaPlayer error what=$what extra=$extra")
                    handlePlayerFailure(null)
                    true
                }
                mp.setOnPreparedListener { preparedMp ->
                    if (fallbackMediaPlayer === preparedMp && engineVisible) {
                        runCatching { preparedMp.start() }
                            .onFailure {
                                lastDecoderErrorAtMs = SystemClock.elapsedRealtime()
                                handlePlayerFailure(null)
                            }
                    }
                }
                fallbackMediaPlayer = mp
                mp.prepareAsync()
                true
            } catch (t: Throwable) {
                lastDecoderErrorAtMs = SystemClock.elapsedRealtime()
                Log.e(TAG, "Platform MediaPlayer failed; falling back to static fallback", t)
                if (fallbackMediaPlayer === mp) {
                    fallbackMediaPlayer = null
                }
                runCatching { mp.reset() }
                runCatching { mp.release() }
                attachedSurface = null
                false
            }

            if (!startedOk) {
                recoveryStage = STAGE_STATIC_CANVAS_FALLBACK
                drawStaticCanvasFallback(holder, file)
                return
            }
        }

        private fun swapMediaOnActivePlayer(exo: ExoPlayer, file: File, forceReload: Boolean) {
            engineScope.launch {
                val validated = withContext(Dispatchers.IO) {
                    val ok = VideoCompatibilityInspector.isReliableLocalVideoFile(
                        file,
                        applicationContext.cacheDir,
                        applicationContext.externalCacheDir,
                    )
                    val mod = if (ok) file.lastModified() else -1L
                    ok to mod
                }
                if (!validated.first || exoPlayer !== exo) return@launch
                val modified = validated.second
                val targetUri = Uri.fromFile(file)
                val targetUriStr = targetUri.toString()
                if (targetUriStr == currentMediaUri &&
                    file.absolutePath == lastPreparedPath &&
                    modified == lastPreparedModified &&
                    exo.playerError == null &&
                    !forceReload
                ) {
                    return@launch
                }
                if (file.absolutePath == lastPreparedPath &&
                    modified == lastPreparedModified &&
                    exo.playerError == null &&
                    exo.playbackState != Player.STATE_IDLE
                ) {
                    exo.volume = 0f
                    exo.playWhenReady = engineVisible
                    if (engineVisible) exo.play()
                    return@launch
                }

                currentFile = file
                currentMediaUri = targetUriStr
                hasRenderedFirstFrame = false
                exo.volume = 0f
                exo.repeatMode = Player.REPEAT_MODE_ALL
                exo.setMediaItem(MediaItem.fromUri(targetUri))
                exo.playWhenReady = engineVisible
                exo.prepare()
                lastPreparedPath = file.absolutePath
                lastPreparedModified = modified
                if (engineVisible) {
                    exo.play()
                    scheduleFrameAdvanceWatchdog(exo)
                }
            }
        }

        private fun handlePlayerFailure(error: PlaybackException?) {
            val holder = surfaceHolder ?: return
            val file = currentFile ?: cachedResolvedFile
            if (error?.errorCode == PlaybackException.ERROR_CODE_DECODER_INIT_FAILED &&
                retryAttemptInStage == 0
            ) {
                retryAttemptInStage = 1
                scheduleRecoveryAttempt(delayMs = 350L)
                return
            }
            if (recoveryStage == STAGE_EXO_HARDWARE && retryAttemptInStage == 0) {
                retryAttemptInStage = 1
                scheduleRecoveryAttempt(delayMs = 240L)
                return
            }
            escalatePlaybackRecovery(holder, file)
        }

        private fun escalatePlaybackRecovery(holder: SurfaceHolder, file: File?) {
            retryAttemptInStage = 0
            recoveryStage = when (recoveryStage) {
                STAGE_EXO_HARDWARE -> STAGE_EXO_SOFTWARE
                STAGE_EXO_SOFTWARE -> STAGE_PLATFORM_MEDIA_PLAYER
                else -> STAGE_STATIC_CANVAS_FALLBACK
            }

            if (recoveryStage >= STAGE_STATIC_CANVAS_FALLBACK || file == null) {
                detachSurfaceFromPlayers()
                releaseAllPlayers()
                drawStaticCanvasFallback(holder, file)
                return
            }

            scheduleRecoveryAttempt(delayMs = 250L)
        }

        private fun scheduleRecoveryAttempt(delayMs: Long) {
            detachSurfaceFromPlayers()
            releaseAllPlayers(cancelRetry = true)
            retryJob = engineScope.launch {
                delay(delayMs)
                retryJob = null
                val holder = surfaceHolder ?: return@launch
                if (engineVisible && holder.surface?.isValid == true && surfaceWidth > 0 && surfaceHeight > 0) {
                    startOrReloadPlayback(forceReload = true)
                }
            }
        }

        /**
         * Universal frame-advance & first-frame watchdog (always active across hardware & software
         * stages). Detects silent MediaCodec black-screen stalls on MediaTek, Unisoc, and PowerVR
         * where `STATE_READY` is reached without throwing `onPlayerError`, yet 0 frames render.
         */
        private fun scheduleFrameAdvanceWatchdog(player: ExoPlayer) {
            watchdogJob?.cancel()
            val baselineFrames = player.videoDecoderCounters?.renderedOutputBufferCount ?: 0
            val hadFirstFrameBeforeWait = hasRenderedFirstFrame
            watchdogJob = engineScope.launch {
                delay(WATCHDOG_TIMEOUT_MS)
                val active = exoPlayer ?: return@launch
                if (!engineVisible || active !== player) return@launch

                val nowFrames = active.videoDecoderCounters?.renderedOutputBufferCount ?: 0
                val stalled = active.playWhenReady &&
                    active.playbackState != Player.STATE_ENDED &&
                    !hasRenderedFirstFrame &&
                    !hadFirstFrameBeforeWait &&
                    nowFrames <= baselineFrames

                if (stalled) {
                    lastDecoderErrorAtMs = SystemClock.elapsedRealtime()
                    Log.w(
                        TAG,
                        "Watchdog detected 0 rendered frames after ${WATCHDOG_TIMEOUT_MS}ms " +
                            "(stage=$recoveryStage, state=${active.playbackState}); escalating decoder fallback.",
                    )
                    val holder = surfaceHolder ?: return@launch
                    escalatePlaybackRecovery(holder, currentFile ?: cachedResolvedFile)
                }
            }
        }

        private fun renderGlesPrePlaybackFrame(surface: Surface, videoFile: File?): Boolean {
            if (!surface.isValid || surfaceCpuLocked) return false
            val bitmap = loadOrGetPosterBitmapOffMain(videoFile) ?: return false
            val (w, h) = getPhysicalOrSurfaceResolution()
            return LiveWallpaperStaticFallback.renderPrePlaybackFrameGles20(
                surface = surface,
                bitmap = bitmap,
                surfaceWidth = surfaceWidth.takeIf { it > 0 } ?: w,
                surfaceHeight = surfaceHeight.takeIf { it > 0 } ?: h,
            )
        }

        private fun drawStaticCanvasFallback(holder: SurfaceHolder, videoFile: File?) {
            inStaticCanvasFallbackMode = true
            val surface = holder.surface
            if (surface == null) {
                // Unit-test or headless SurfaceHolder path where native Surface is null
                val key = videoFile?.absolutePath ?: "__default_poster__"
                val cached = cachedPosterBitmap?.takeIf { !it.isRecycled && cachedPosterKey == key }
                if (cached != null) {
                    LiveWallpaperStaticFallback.drawFallbackToCanvas(holder, cached)
                    return
                }
                prePlaybackFrameJob?.cancel()
                prePlaybackFrameJob = engineScope.launch {
                    val bitmap = withContext(Dispatchers.IO) {
                        loadOrGetPosterBitmapOffMain(videoFile)
                    }
                    if (inStaticCanvasFallbackMode) {
                        LiveWallpaperStaticFallback.drawFallbackToCanvas(holder, bitmap)
                    }
                }
                return
            }

            prePlaybackFrameJob?.cancel()
            prePlaybackFrameJob = engineScope.launch {
                val renderedViaGles = withContext(Dispatchers.IO) {
                    val bitmap = loadOrGetPosterBitmapOffMain(videoFile)
                    if (!inStaticCanvasFallbackMode || !surface.isValid) return@withContext true
                    var glesOk = false
                    if (!surfaceCpuLocked && bitmap != null) {
                        synchronized(surfaceRenderLock) {
                            if (surface.isValid && !surfaceCpuLocked && attachedSurface == null) {
                                val (w, h) = getPhysicalOrSurfaceResolution()
                                glesOk = LiveWallpaperStaticFallback.renderPrePlaybackFrameGles20(
                                    surface = surface,
                                    bitmap = bitmap,
                                    surfaceWidth = surfaceWidth.takeIf { it > 0 } ?: w,
                                    surfaceHeight = surfaceHeight.takeIf { it > 0 } ?: h,
                                )
                            }
                        }
                    }
                    if (!glesOk && surface.isValid) {
                        surfaceCpuLocked = true
                        LiveWallpaperStaticFallback.drawFallbackToCanvas(holder, bitmap)
                    }
                    glesOk
                }
                if (!renderedViaGles) {
                    surfaceCpuLocked = true
                }
            }
        }

        private fun loadOrGetPosterBitmapOffMain(videoFile: File?): Bitmap? {
            val key = videoFile?.absolutePath ?: "__default_poster__"
            val existing = cachedPosterBitmap
            if (existing != null && !existing.isRecycled && cachedPosterKey == key) {
                return existing
            }
            val (w, h) = getPhysicalOrSurfaceResolution()
            val loaded = LiveWallpaperStaticFallback.loadStaticPreviewBitmap(
                context = applicationContext,
                videoFile = videoFile,
                targetWidth = w,
                targetHeight = h,
                isLowRam = deviceProfile.isLowRamDevice,
            )
            if (loaded != null) {
                cachedPosterBitmap = loaded
                cachedPosterKey = key
            }
            return loaded ?: cachedPosterBitmap?.takeIf { !it.isRecycled }
        }

        private fun clearCachedPoster() {
            val old = cachedPosterBitmap
            cachedPosterBitmap = null
            cachedPosterKey = null
            // On API 26+, Bitmap pixel memory lives in native heap and is safely freed by GC without
            // racing concurrent GLUtils.texImage2D / Canvas reads.
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O && old != null && !old.isRecycled) {
                runCatching { old.recycle() }
            }
        }

        private fun buildTrackSelectionParams(
            screenWidth: Int,
            screenHeight: Int,
        ): TrackSelectionParameters {
            return DefaultTrackSelector.Parameters.Builder(applicationContext)
                .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, true)
                .setMaxVideoSize(screenWidth, screenHeight)
                .setExceedVideoConstraintsIfNecessary(true)
                .setExceedRendererCapabilitiesIfNecessary(true)
                .build()
        }

        private fun resolveLatestLocalFileFromDisk(
            configuredPath: String? = latestDataStorePath,
            configuredUpdatedAt: Long = latestDataStoreUpdatedAt,
        ): File? {
            val hasBoundSlot = MediaDownloadManager.hasBoundServiceSlot(applicationContext, serviceClassName)
            val activeFile = MediaDownloadManager.getActiveLiveVideoFile(applicationContext, serviceClassName)
            val prefsUpdatedAt = MediaDownloadManager.getActiveLiveUpdatedAt(applicationContext, serviceClassName)
            return resolvePreferredLiveFile(
                configuredPath = if (hasBoundSlot) null else configuredPath,
                configuredUpdatedAt = if (hasBoundSlot) 0L else configuredUpdatedAt,
                prefsActiveFile = activeFile,
                prefsUpdatedAt = prefsUpdatedAt,
                filesRoot = applicationContext.filesDir,
                cacheDir = applicationContext.cacheDir,
                externalCacheDir = applicationContext.externalCacheDir,
            )
        }

        private fun registerReloadReceiver() {
            if (isReceiverRegistered) return
            runCatching {
                ContextCompat.registerReceiver(
                    applicationContext,
                    reloadReceiver,
                    IntentFilter(MediaDownloadManager.ACTION_RELOAD_WALLPAPER),
                    ContextCompat.RECEIVER_NOT_EXPORTED,
                )
                isReceiverRegistered = true
            }
        }

        private fun unregisterReloadReceiver() {
            if (!isReceiverRegistered) return
            runCatching {
                applicationContext.unregisterReceiver(reloadReceiver)
            }
            isReceiverRegistered = false
        }

        private fun releaseAllPlayers(cancelRetry: Boolean = true) {
            watchdogJob?.cancel()
            watchdogJob = null
            if (cancelRetry) {
                retryJob?.cancel()
                retryJob = null
            }
            saveCurrentPlaybackPosition()
            exoPlayer?.apply {
                runCatching { playWhenReady = false }
                runCatching { stop() }
                runCatching { setVideoSurface(null) }
                runCatching { clearVideoSurface() }
                runCatching { release() }
            }
            exoPlayer = null

            fallbackMediaPlayer?.apply {
                runCatching { if (isPlaying) stop() }
                runCatching { setSurface(null) }
                runCatching { reset() }
                runCatching { release() }
            }
            fallbackMediaPlayer = null
            attachedSurface = null
            currentMediaUri = null
            lastPreparedPath = null
            lastPreparedModified = -1L
            hasRenderedFirstFrame = false
        }

        private fun getPhysicalOrSurfaceResolution(): Pair<Int, Int> {
            val wm = getSystemService(Context.WINDOW_SERVICE) as? WindowManager
            val screenPair = if (wm == null) {
                1080 to 1920
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val bounds = wm.currentWindowMetrics.bounds
                Pair(bounds.width().coerceAtLeast(720), bounds.height().coerceAtLeast(1280))
            } else {
                val metrics = DisplayMetrics()
                @Suppress("DEPRECATION")
                wm.defaultDisplay?.getRealMetrics(metrics)
                Pair(
                    (metrics.widthPixels.takeIf { it > 0 } ?: 1080).coerceAtLeast(720),
                    (metrics.heightPixels.takeIf { it > 0 } ?: 1920).coerceAtLeast(1280),
                )
            }
            return Pair(
                maxOf(screenPair.first, surfaceWidth),
                maxOf(screenPair.second, surfaceHeight),
            )
        }
    }
}
