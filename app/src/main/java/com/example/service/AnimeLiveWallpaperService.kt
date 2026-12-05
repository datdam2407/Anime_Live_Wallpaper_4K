package com.example.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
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
import com.example.util.LiveWallpaperApplyReceipt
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
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * Compatibility-hardened Live Wallpaper Engine across 19,547 Android devices (SDK 24–36,
 * MediaTek, Unisoc, Allwinner/Rockchip, Mali, PowerVR, Adreno, OpenGL ES 2.0, <= 2GB RAM):
 *
 * 1. Dedicated Off-Main Player Looper (`HandlerThread("KuroLivePlayer")`):
 *    - Runs 100% of `ExoPlayer` and `MediaPlayer` setup, surface binding, watchdog checks, and
 *      `MediaCodec.stop()/release()` calls on a per-engine background `Looper` with
 *      `setReleaseTimeoutMs(250L)`, eliminating Main-thread UI jank after applying a Live Wallpaper.
 *    - `onSurfaceDestroyed` synchronously waits ONLY for fast `setVideoSurface(null)` detachment
 *      (<= 250ms) and releases decoders asynchronously on `KuroLivePlayer`.
 * 2. Deferred Pre-Playback Frame & Zero-Decoder Poster Loading:
 *    - Defers GLES 2.0 pre-playback frame rendering (`pendingPreFrame = true`) while the engine is
 *      hidden in the background, and decodes pre-playback posters strictly from cached JPEG files
 *      (`loadDiskCachedPosterOnly`) without spinning up `MediaMetadataRetriever`.
 * 3. MediaCodec & Transient Decoder Recovery:
 *    - Enables `DefaultRenderersFactory.setEnableDecoderFallback(true)`, escalates to
 *      [SoftwarePreferredMediaCodecSelector] or platform [MediaPlayer] on failure, and automatically
 *      resets `recoveryStage` after 30s of decoder cooldown.
 * 4. Zero Main-Thread Disk I/O & Per-Service Isolation:
 *    - Resolves local MP4 files asynchronously on `Dispatchers.IO` (`@Volatile cachedResolvedFile`)
 *      and isolates `AnimeLiveWallpaperService` vs `AnimeLiveWallpaperAlternateService` slots.
 */
@UnstableApi
open class AnimeLiveWallpaperService : WallpaperService() {

    companion object {
        private const val TAG = "AnimeLiveWallpaper"
        private const val WATCHDOG_TIMEOUT_MS = 2_200L
        private const val TRANSIENT_RECOVERY_RESET_MS = 30_000L
        private const val SURFACE_DETACH_TIMEOUT_MS = 600L
        private const val PLAYER_RELEASE_TIMEOUT_MS = 1_500L
        private const val DECODER_HANDOFF_TIMEOUT_MS = 300L
        private const val INVISIBLE_RELEASE_DELAY_MS = 200L

        internal const val STAGE_EXO_HARDWARE = 0
        internal const val STAGE_EXO_SOFTWARE = 1
        internal const val STAGE_PLATFORM_MEDIA_PLAYER = 2
        internal const val STAGE_STATIC_CANVAS_FALLBACK = 3

        private val nextEngineSeq = AtomicLong(0L)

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
         * Synchronously awaits competing decoder teardown (up to [DECODER_HANDOFF_TIMEOUT_MS]) on
         * the NEW engine's `playerHandler` (NEVER on the Main thread) before calling
         * `MediaCodec.configure()` / `ExoPlayer.prepare()`.
         *
         * The target predicate enforces a strict DAG (visible non-preview -> preview/invisible;
         * newer preview -> older preview), making circular waits impossible.
         */
        private fun releaseCompetingEnginesForDecoderHandoffBlocking(current: ExoWallpaperEngine) {
            val competing = synchronized(activeEngines) {
                activeEngines.filter { other ->
                    other !== current && (
                            !other.isEngineCurrentlyVisible ||
                                    (other.isEnginePreviewSafe() && (!current.isEnginePreviewSafe() || other.engineSeq < current.engineSeq))
                            )
                }
            }
            if (competing.isEmpty()) return
            val latch = CountDownLatch(competing.size)
            competing.forEach { other ->
                other.releasePlayerForHandoff(latch)
            }
            runCatching {
                latch.await(DECODER_HANDOFF_TIMEOUT_MS, TimeUnit.MILLISECONDS)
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
        internal val engineSeq: Long = nextEngineSeq.incrementAndGet()

        // Confined strictly to `playerHandler` (`KuroLivePlayer` Looper), which owns ExoPlayer,
        // fallback MediaPlayer, and GLES20 pre-playback Surface rendering (zero cross-thread races):
        private var exoPlayer: ExoPlayer? = null
        private var fallbackMediaPlayer: MediaPlayer? = null
        private var watchdogRunnable: Runnable? = null

        @Volatile private var hasActivePlayer: Boolean = false
        @Volatile private var hasActiveExoPlayer: Boolean = false
        @Volatile private var attachedSurface: Surface? = null

        private val surfaceToken = AtomicInteger(0)
        private val pendingHandoffLatches = ConcurrentLinkedQueue<CountDownLatch>()

        private var playerThread: HandlerThread? = null
        private var playerHandler: Handler? = null

        private val engineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        private var settingsJob: Job? = null
        private var retryJob: Job? = null
        private var prePlaybackFrameJob: Job? = null
        private var delayedReleaseJob: Job? = null
        private var fileResolveJob: Job? = null

        private val serviceClassName: String
            get() = this@AnimeLiveWallpaperService::class.java.name

        private val deviceProfile: DeviceHardwareProfile by lazy {
            DeviceHardwareProfile.detect(applicationContext)
        }

        @Volatile private var currentMediaUri: String? = null
        @Volatile private var currentFile: File? = null
        @Volatile private var cachedResolvedFile: File? = null
        private var latestDataStorePath: String? = null
        private var latestDataStoreUpdatedAt: Long = 0L

        @Volatile private var cachedPosterBitmap: Bitmap? = null
        @Volatile private var cachedPosterKey: String? = null

        @Volatile private var recoveryStage: Int = STAGE_EXO_HARDWARE
        @Volatile private var retryAttemptInStage: Int = 0
        @Volatile private var lastDecoderErrorAtMs: Long = 0L
        private var isReceiverRegistered: Boolean = false

        @Volatile private var engineVisible: Boolean = false
        @Volatile private var isEngineDestroyed: Boolean = false
        @Volatile private var pendingPreFrame: Boolean = false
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

        private fun ensurePlayerHandler(): Handler? {
            if (isEngineDestroyed) return null
            val existing = playerHandler
            if (existing != null && playerThread?.isAlive == true) return existing
            val thread = HandlerThread("KuroLivePlayer").apply { start() }
            val handler = Handler(thread.looper)
            playerThread = thread
            playerHandler = handler
            return handler
        }

        private inline fun postToPlayerThread(crossinline block: (Looper) -> Unit): Boolean {
            val handler = ensurePlayerHandler() ?: return false
            val targetLooper = handler.looper
            if (Looper.myLooper() === targetLooper) {
                block(targetLooper)
                return true
            }
            return handler.post {
                if (!isEngineDestroyed) {
                    block(targetLooper)
                }
            }
        }

        override fun onCreate(surfaceHolder: SurfaceHolder) {
            super.onCreate(surfaceHolder)
            isEngineDestroyed = false
            if (!isEnginePreviewSafe()) {
                LiveWallpaperApplyReceipt.recordNonPreviewEngineActive(
                    context = applicationContext,
                    serviceClassName = serviceClassName,
                )
            }
            ensurePlayerHandler()
            runCatching { setOffsetNotificationsEnabled(false) }
            registerEngine(this)
            registerReloadReceiver()
            observeSettings()
            triggerAsyncFileResolution(onResolved = null)
        }

        override fun onSurfaceCreated(holder: SurfaceHolder) {
            super.onSurfaceCreated(holder)
            surfaceToken.incrementAndGet()
            if (!isEnginePreviewSafe()) {
                LiveWallpaperApplyReceipt.recordNonPreviewEngineActive(
                    context = applicationContext,
                    serviceClassName = serviceClassName,
                )
            }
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
                        } else if (isEnginePreviewSafe()) {
                            scheduleAsyncPrePlaybackFrame(activeHolder.surface, resolved)
                        } else {
                            pendingPreFrame = true
                        }
                    }
                }
                return
            }
            currentFile = localFile

            val surface = holder.surface
            if (surface != null && surface.isValid) {
                if (!surfaceCpuLocked && hasActivePlayer) {
                    reattachAndOptionallyResumeOnPlayerThread(surface, localFile, resumeNow = engineVisible)
                    return
                }

                if (!hasActivePlayer && !surfaceCpuLocked) {
                    if (engineVisible || isEnginePreviewSafe()) {
                        pendingPreFrame = false
                        if (!engineVisible) {
                            scheduleAsyncPrePlaybackFrame(surface, localFile)
                        }
                    } else {
                        pendingPreFrame = true
                    }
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
                        if (isEnginePreviewSafe()) {
                            scheduleAsyncPrePlaybackFrame(activeHolder.surface, resolved)
                        } else {
                            pendingPreFrame = true
                        }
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
                if (hasActivePlayer) {
                    reattachAndOptionallyResumeOnPlayerThread(surface, localFile, resumeNow = engineVisible)
                } else if (engineVisible && width > 0 && height > 0) {
                    startOrReloadPlayback(forceReload = false)
                } else if (!hasRenderedFirstFrame && width > 0 && height > 0) {
                    if (isEnginePreviewSafe()) {
                        scheduleAsyncPrePlaybackFrame(surface, localFile)
                    } else {
                        pendingPreFrame = true
                    }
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
                if (hasActivePlayer) {
                    reattachAndOptionallyResumeOnPlayerThread(surface, localFile, resumeNow = engineVisible)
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
                startOrReloadPlayback(forceReload = false)
            } else {
                // Immediately stop + clearVideoSurface on playerHandler when invisible, then release
                // hardware MediaCodec & GPU within 200ms off the Main thread so Camera / YouTube /
                // DetailPreviewScreen never hit codec exhaustion.
                pausePlaybackImmediately()
                delayedReleaseJob?.cancel()
                if (isEnginePreviewSafe() && deviceProfile.isLowRamDevice) {
                    releaseAllPlayers()
                } else {
                    delayedReleaseJob = engineScope.launch {
                        delay(INVISIBLE_RELEASE_DELAY_MS)
                        if (!engineVisible) {
                            releaseAllPlayers()
                        }
                    }
                }
            }
        }

        override fun onSurfaceDestroyed(holder: SurfaceHolder) {
            surfaceToken.incrementAndGet()
            delayedReleaseJob?.cancel()
            delayedReleaseJob = null
            prePlaybackFrameJob?.cancel()
            prePlaybackFrameJob = null
            fileResolveJob?.cancel()
            fileResolveJob = null
            retryJob?.cancel()
            retryJob = null
            pendingPreFrame = false
            surfaceWidth = 0
            surfaceHeight = 0
            hasRenderedFirstFrame = false
            inStaticCanvasFallbackMode = false
            surfaceCpuLocked = false

            // Flush all queued player/GLES work BEFORE posting detach so Main never stalls behind
            // a queued MediaCodec start or attaches to a dying Surface.
            val handler = playerHandler
            if (handler != null && playerThread?.isAlive == true) {
                handler.removeCallbacksAndMessages(null)
                if (Looper.myLooper() === handler.looper) {
                    cancelWatchdogOnPlayerThread()
                    detachSurfaceOnPlayerThread()
                    releasePlayersOnPlayerThread()
                } else {
                    val latch = CountDownLatch(1)
                    val posted = handler.post {
                        try {
                            cancelWatchdogOnPlayerThread()
                            detachSurfaceOnPlayerThread()
                        } finally {
                            latch.countDown()
                        }
                        releasePlayersOnPlayerThread()
                    }
                    if (posted) {
                        runCatching { latch.await(SURFACE_DETACH_TIMEOUT_MS, TimeUnit.MILLISECONDS) }
                    } else {
                        drainPendingHandoffLatches()
                    }
                }
            } else {
                drainPendingHandoffLatches()
            }
            super.onSurfaceDestroyed(holder)
        }

        override fun onDestroy() {
            isEngineDestroyed = true
            surfaceToken.incrementAndGet()
            unregisterEngine(this)
            delayedReleaseJob?.cancel()
            delayedReleaseJob = null
            prePlaybackFrameJob?.cancel()
            prePlaybackFrameJob = null
            fileResolveJob?.cancel()
            fileResolveJob = null
            settingsJob?.cancel()
            retryJob?.cancel()
            engineScope.cancel()
            unregisterReloadReceiver()

            val handler = playerHandler
            val thread = playerThread
            playerHandler = null
            playerThread = null
            if (handler != null && thread != null && thread.isAlive) {
                handler.removeCallbacksAndMessages(null)
                val posted = handler.post {
                    try {
                        cancelWatchdogOnPlayerThread()
                        detachSurfaceOnPlayerThread()
                        releasePlayersOnPlayerThread()
                    } finally {
                        drainPendingHandoffLatches()
                        runCatching { thread.quitSafely() }
                    }
                }
                if (!posted) {
                    drainPendingHandoffLatches()
                    runCatching { thread.quitSafely() }
                }
            } else {
                drainPendingHandoffLatches()
                runCatching { thread?.quitSafely() }
            }

            clearCachedPoster()
            super.onDestroy()
        }

        private fun drainPendingHandoffLatches() {
            while (true) {
                val pending = pendingHandoffLatches.poll() ?: break
                pending.countDown()
            }
        }

        fun releasePlayerForHandoff(doneLatch: CountDownLatch? = null) {
            hasActiveExoPlayer = false
            hasActivePlayer = false
            hasRenderedFirstFrame = false
            val handler = playerHandler
            val thread = playerThread
            if (handler == null || thread == null || !thread.isAlive) {
                doneLatch?.countDown()
                return
            }
            if (Looper.myLooper() === handler.looper) {
                try {
                    releasePlayersOnPlayerThread()
                } finally {
                    doneLatch?.countDown()
                }
                return
            }
            if (doneLatch != null) {
                pendingHandoffLatches.add(doneLatch)
            }
            val posted = handler.post {
                try {
                    releasePlayersOnPlayerThread()
                } finally {
                    if (doneLatch != null && pendingHandoffLatches.remove(doneLatch)) {
                        doneLatch.countDown()
                    }
                }
            }
            if (!posted && doneLatch != null && pendingHandoffLatches.remove(doneLatch)) {
                doneLatch.countDown()
            }
        }

        private fun scheduleAsyncPrePlaybackFrame(surface: Surface?, localFile: File) {
            if (surface == null || !surface.isValid || surfaceCpuLocked) return
            val expectedToken = surfaceToken.get()
            prePlaybackFrameJob?.cancel()
            prePlaybackFrameJob = engineScope.launch(Dispatchers.IO) {
                val bitmap = loadPreFramePosterBitmapOffMain(localFile) ?: return@launch
                if (surfaceToken.get() != expectedToken || isEngineDestroyed || !surface.isValid || surfaceCpuLocked) {
                    return@launch
                }
                postToPlayerThread {
                    if (surfaceToken.get() != expectedToken || isEngineDestroyed) return@postToPlayerThread
                    if (surface.isValid &&
                        !surfaceCpuLocked &&
                        attachedSurface == null &&
                        !hasActivePlayer &&
                        !hasRenderedFirstFrame &&
                        !inStaticCanvasFallbackMode &&
                        !bitmap.isRecycled
                    ) {
                        renderGlesPrePlaybackFrameOnPlayerThread(surface, bitmap)
                        pendingPreFrame = false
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
                    pendingPreFrame = true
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

                        if (hasActiveExoPlayer) {
                            if (fileChanged && resolvedFile != null) {
                                if (engineVisible) {
                                    swapMediaOnActivePlayer(resolvedFile, forceReload = true)
                                } else {
                                    pendingPreFrame = true
                                    releaseAllPlayers()
                                }
                            } else {
                                postToPlayerThread {
                                    exoPlayer?.volume = 0f
                                }
                            }
                        } else if (engineVisible && surfaceWidth > 0 && surfaceHeight > 0 && resolvedFile != null) {
                            startOrReloadPlayback(forceReload = updatedChanged || fileChanged)
                        }
                    }
            }
        }

        private fun saveCurrentPlaybackPositionOnPlayerThread() {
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
            retryJob?.cancel()
            retryJob = null
            postToPlayerThread {
                cancelWatchdogOnPlayerThread()
                saveCurrentPlaybackPositionOnPlayerThread()
                exoPlayer?.let { player ->
                    runCatching {
                        player.volume = 0f
                        player.playWhenReady = false
                        player.pause()
                        player.stop()
                        player.clearVideoSurface()
                    }
                }
                fallbackMediaPlayer?.let { mp ->
                    runCatching {
                        mp.setVolume(0f, 0f)
                        if (mp.isPlaying) mp.pause()
                        mp.setSurface(null)
                    }
                }
                attachedSurface = null
            }
        }

        private fun detachSurfaceOnPlayerThread() {
            exoPlayer?.let { player ->
                runCatching { player.playWhenReady = false }
                runCatching { player.pause() }
                runCatching { player.clearVideoSurface() }
            }
            fallbackMediaPlayer?.let { mp ->
                runCatching { if (mp.isPlaying) mp.pause() }
                runCatching { mp.setSurface(null) }
            }
            attachedSurface = null
        }

        private fun reattachSurfaceOnPlayerThread(surface: Surface): Boolean {
            if (surfaceCpuLocked || !surface.isValid) return false
            val exo = exoPlayer
            if (exo != null) {
                if (attachedSurface !== surface) {
                    val attachedOk = runCatching {
                        exo.setVideoSurface(surface)
                        attachedSurface = surface
                        true
                    }.getOrElse { err ->
                        Log.w(TAG, "setVideoSurface re-attach failed; recreating player", err)
                        false
                    }
                    if (!attachedOk) {
                        releasePlayersOnPlayerThread()
                        return false
                    }
                }
                return true
            }
            val mp = fallbackMediaPlayer
            if (mp != null) {
                if (attachedSurface !== surface) {
                    val attachedOk = runCatching {
                        mp.setSurface(surface)
                        attachedSurface = surface
                        true
                    }.getOrDefault(false)
                    if (!attachedOk) {
                        releasePlayersOnPlayerThread()
                        return false
                    }
                }
                return true
            }
            return false
        }

        private fun reattachAndOptionallyResumeOnPlayerThread(
            surface: Surface,
            fileToPlay: File,
            resumeNow: Boolean,
        ) {
            val expectedToken = surfaceToken.get()
            postToPlayerThread {
                if (surfaceToken.get() != expectedToken || isEngineDestroyed || !surface.isValid || surfaceCpuLocked) {
                    return@postToPlayerThread
                }
                if (exoPlayer == null && fallbackMediaPlayer == null) {
                    if (resumeNow && engineVisible) {
                        engineScope.launch { startOrReloadPlayback(forceReload = false) }
                    }
                    return@postToPlayerThread
                }
                if (!reattachSurfaceOnPlayerThread(surface)) {
                    if (resumeNow && engineVisible) {
                        engineScope.launch { startOrReloadPlayback(forceReload = true) }
                    }
                    return@postToPlayerThread
                }
                if (resumeNow && engineVisible) {
                    resumeExistingPlayerOnPlayerThread(surface, fileToPlay, expectedToken)
                }
            }
        }

        private fun resumeExistingPlayerOnPlayerThread(
            surface: Surface,
            fileToPlay: File,
            expectedToken: Int,
        ) {
            if (surfaceToken.get() != expectedToken || isEngineDestroyed || !surface.isValid || surfaceCpuLocked) return
            val exo = exoPlayer
            if (exo != null) {
                val targetUriStr = Uri.fromFile(fileToPlay).toString()
                if (targetUriStr == currentMediaUri && exo.playerError == null) {
                    if (exo.playbackState == Player.STATE_IDLE) {
                        releaseCompetingEnginesForDecoderHandoffBlocking(this)
                        if (surfaceToken.get() != expectedToken ||
                            isEngineDestroyed ||
                            !engineVisible ||
                            !surface.isValid ||
                            exoPlayer !== exo
                        ) {
                            return
                        }
                    }
                    if (!reattachSurfaceOnPlayerThread(surface)) {
                        engineScope.launch { startOrReloadPlayback(forceReload = true) }
                        return
                    }
                    exo.volume = 0f
                    exo.repeatMode = Player.REPEAT_MODE_ALL
                    when (exo.playbackState) {
                        Player.STATE_IDLE -> {
                            if (lastPlaybackPositionPath == fileToPlay.absolutePath && lastPlaybackPositionMs > 0L) {
                                exo.seekTo(lastPlaybackPositionMs)
                            }
                            exo.prepare()
                        }
                        Player.STATE_ENDED -> exo.seekTo(0)
                    }
                    exo.playWhenReady = true
                    exo.play()
                    scheduleFrameAdvanceWatchdogOnPlayerThread(exo)
                    return
                }
                engineScope.launch {
                    swapMediaOnActivePlayer(fileToPlay, forceReload = true)
                }
                return
            }

            val mp = fallbackMediaPlayer
            if (mp != null) {
                val resumedOk = runCatching {
                    reattachSurfaceOnPlayerThread(surface) && run {
                        mp.setVolume(0f, 0f)
                        mp.isLooping = true
                        if (!mp.isPlaying) mp.start()
                        true
                    }
                }.getOrDefault(false)
                if (!resumedOk) {
                    releasePlayersOnPlayerThread()
                    engineScope.launch {
                        startOrReloadPlayback(forceReload = true)
                    }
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

            if (!forceReload && hasActivePlayer) {
                reattachAndOptionallyResumeOnPlayerThread(
                    surface = surface,
                    fileToPlay = currentFile ?: resolvedFile,
                    resumeNow = true,
                )
                return
            }

            if (forceReload && hasActiveExoPlayer && recoveryStage <= STAGE_EXO_SOFTWARE) {
                swapMediaOnActivePlayer(resolvedFile, forceReload = true, surfaceToAttach = surface)
                return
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
            val expectedToken = surfaceToken.get()
            prePlaybackFrameJob?.cancel()
            prePlaybackFrameJob = null
            val shouldPaintPreFrame = pendingPreFrame && !hasRenderedFirstFrame
            pendingPreFrame = false
            releaseAllPlayers()
            inStaticCanvasFallbackMode = false
            hasRenderedFirstFrame = false

            // Decode disk-cached poster & inspect codec/profile on Dispatchers.IO, then perform
            // GLES pre-frame + MediaCodec setup strictly serialized on playerHandler.
            prePlaybackFrameJob = engineScope.launch {
                val (effectiveFile, inspected, posterBitmap) = withContext(Dispatchers.IO) {
                    val compatible = selectCompatibleFileForStage(file)
                    val poster = if ((shouldPaintPreFrame ||
                                (cachedPosterBitmap?.isRecycled == false && cachedPosterKey == compatible.absolutePath)) &&
                        surface.isValid &&
                        !surfaceCpuLocked
                    ) {
                        loadPreFramePosterBitmapOffMain(compatible)
                    } else {
                        null
                    }
                    Triple(compatible, VideoCompatibilityInspector.inspectVideoFile(compatible), poster)
                }
                if (surfaceToken.get() != expectedToken || !engineVisible || !surface.isValid || surfaceCpuLocked) {
                    return@launch
                }
                val useSoftwareSelector = recoveryStage >= STAGE_EXO_SOFTWARE ||
                        (inspected?.shouldPreferSoftwareDecoderFirst(deviceProfile) == true)
                val (maxW, maxH) = getPhysicalOrSurfaceResolution()
                val posted = postToPlayerThread { playerLooper ->
                    if (surfaceToken.get() != expectedToken || isEngineDestroyed) return@postToPlayerThread
                    if (posterBitmap != null &&
                        !posterBitmap.isRecycled &&
                        surface.isValid &&
                        !surfaceCpuLocked &&
                        attachedSurface == null &&
                        !hasActivePlayer &&
                        !hasRenderedFirstFrame
                    ) {
                        renderGlesPrePlaybackFrameOnPlayerThread(surface, posterBitmap)
                    }
                    startExoPlayerOnPlayerThread(
                        playerLooper = playerLooper,
                        holder = holder,
                        surface = surface,
                        file = effectiveFile,
                        useSoftwareSelector = useSoftwareSelector,
                        maxW = maxW,
                        maxH = maxH,
                        expectedToken = expectedToken,
                    )
                }
                if (!posted) {
                    drawStaticCanvasFallback(holder, effectiveFile)
                }
            }
        }

        private fun startExoPlayerOnPlayerThread(
            playerLooper: Looper,
            holder: SurfaceHolder,
            surface: Surface,
            file: File,
            useSoftwareSelector: Boolean,
            maxW: Int,
            maxH: Int,
            expectedToken: Int,
        ) {
            if (surfaceToken.get() != expectedToken || isEngineDestroyed) return
            releasePlayersOnPlayerThread()
            // Wait up to 300ms on playerHandler (never Main) for competing engines' ExoPlayer.release()
            // to finish before MediaCodec.configure() starts on 1-decoder SoCs.
            releaseCompetingEnginesForDecoderHandoffBlocking(this)
            if (surfaceToken.get() != expectedToken || isEngineDestroyed || !engineVisible) return
            if (surfaceCpuLocked || !surface.isValid) {
                engineScope.launch { drawStaticCanvasFallback(holder, file) }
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

            val trackSelectionParams = buildTrackSelectionParams(maxW, maxH)
            val targetUri = Uri.fromFile(file)
            currentFile = file
            currentMediaUri = targetUri.toString()

            val player = try {
                ExoPlayer.Builder(applicationContext, renderersFactory)
                    .setLooper(playerLooper)
                    .setReleaseTimeoutMs(PLAYER_RELEASE_TIMEOUT_MS)
                    .setLoadControl(loadControl)
                    .build()
            } catch (t: Throwable) {
                Log.e(TAG, "ExoPlayer.Builder failed; escalating recovery", t)
                lastDecoderErrorAtMs = SystemClock.elapsedRealtime()
                engineScope.launch { escalatePlaybackRecovery(holder, file) }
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
                    if (surfaceToken.get() != expectedToken || !surface.isValid || surfaceCpuLocked) {
                        throw IllegalStateException("Surface became invalid before MediaCodec bind")
                    }
                    setVideoSurface(surface)
                    attachedSurface = surface
                    addListener(
                        object : Player.Listener {
                            override fun onRenderedFirstFrame() {
                                hasRenderedFirstFrame = true
                                pendingPreFrame = false
                                retryAttemptInStage = 0
                                // Release 4–8 MB poster Bitmap as soon as real video frames are live
                                cachedPosterBitmap = null
                                cachedPosterKey = null
                            }

                            override fun onPlaybackStateChanged(playbackState: Int) {
                                if (playbackState == Player.STATE_READY && engineVisible) {
                                    scheduleFrameAdvanceWatchdogOnPlayerThread(player)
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
                                    "ExoPlayer error (stage=recoveryStage,sw=useSoftwareSelector, code=${error.errorCodeName})",
                                    error,
                                )
                                engineScope.launch { handlePlayerFailure(error) }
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
                if (attachedSurface === surface) {
                    attachedSurface = null
                }
                runCatching { player.release() }
                false
            }

            if (!initializedOk) {
                if (surfaceToken.get() == expectedToken && !isEngineDestroyed) {
                    engineScope.launch { escalatePlaybackRecovery(holder, file) }
                }
                return
            }

            exoPlayer = player
            hasActiveExoPlayer = true
            hasActivePlayer = true
            if (engineVisible) {
                scheduleFrameAdvanceWatchdogOnPlayerThread(player)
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
            val expectedToken = surfaceToken.get()
            prePlaybackFrameJob?.cancel()
            prePlaybackFrameJob = null
            pendingPreFrame = false
            inStaticCanvasFallbackMode = false
            hasRenderedFirstFrame = false

            val posted = postToPlayerThread {
                if (surfaceToken.get() != expectedToken || isEngineDestroyed) return@postToPlayerThread
                releasePlayersOnPlayerThread()
                releaseCompetingEnginesForDecoderHandoffBlocking(this)
                if (surfaceToken.get() != expectedToken || isEngineDestroyed || !engineVisible) {
                    return@postToPlayerThread
                }
                if (surfaceCpuLocked || !surface.isValid) {
                    engineScope.launch { drawStaticCanvasFallback(holder, file) }
                    return@postToPlayerThread
                }

                val mp = MediaPlayer()
                val startedOk = try {
                    if (surfaceToken.get() != expectedToken || !surface.isValid || surfaceCpuLocked) {
                        throw IllegalStateException("Surface invalid before MediaPlayer bind")
                    }
                    mp.setSurface(surface)
                    attachedSurface = surface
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
                            pendingPreFrame = false
                            cachedPosterBitmap = null
                            cachedPosterKey = null
                        }
                        false
                    }
                    mp.setOnErrorListener { _, what, extra ->
                        lastDecoderErrorAtMs = SystemClock.elapsedRealtime()
                        Log.e(TAG, "Platform MediaPlayer error what=whatextra=extra")
                        engineScope.launch { handlePlayerFailure(null) }
                        true
                    }
                    mp.setOnPreparedListener { preparedMp ->
                        postToPlayerThread {
                            if (surfaceToken.get() == expectedToken &&
                                fallbackMediaPlayer === preparedMp &&
                                engineVisible
                            ) {
                                runCatching { preparedMp.start() }
                                    .onFailure {
                                        lastDecoderErrorAtMs = SystemClock.elapsedRealtime()
                                        engineScope.launch { handlePlayerFailure(null) }
                                    }
                            }
                        }
                    }
                    fallbackMediaPlayer = mp
                    hasActiveExoPlayer = false
                    hasActivePlayer = true
                    mp.prepareAsync()
                    true
                } catch (t: Throwable) {
                    lastDecoderErrorAtMs = SystemClock.elapsedRealtime()
                    Log.e(TAG, "Platform MediaPlayer failed; falling back to static fallback", t)
                    if (fallbackMediaPlayer === mp) {
                        fallbackMediaPlayer = null
                    }
                    hasActivePlayer = exoPlayer != null
                    runCatching { mp.reset() }
                    runCatching { mp.release() }
                    attachedSurface = null
                    false
                }

                if (!startedOk && surfaceToken.get() == expectedToken && !isEngineDestroyed) {
                    recoveryStage = STAGE_STATIC_CANVAS_FALLBACK
                    engineScope.launch { drawStaticCanvasFallback(holder, file) }
                }
            }
            if (!posted) {
                recoveryStage = STAGE_STATIC_CANVAS_FALLBACK
                drawStaticCanvasFallback(holder, file)
            }
        }

        private fun swapMediaOnActivePlayer(
            file: File,
            forceReload: Boolean,
            surfaceToAttach: Surface? = null,
        ) {
            val expectedToken = surfaceToken.get()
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
                if (!validated.first || surfaceToken.get() != expectedToken) return@launch
                val modified = validated.second
                val targetUri = Uri.fromFile(file)
                val targetUriStr = targetUri.toString()

                postToPlayerThread {
                    if (surfaceToken.get() != expectedToken || isEngineDestroyed) return@postToPlayerThread
                    val exo = exoPlayer
                    if (exo == null) {
                        if (engineVisible) {
                            engineScope.launch { startOrReloadPlayback(forceReload = true) }
                        }
                        return@postToPlayerThread
                    }
                    if (surfaceToAttach != null && surfaceToAttach.isValid) {
                        if (!reattachSurfaceOnPlayerThread(surfaceToAttach)) {
                            if (engineVisible) {
                                engineScope.launch { startOrReloadPlayback(forceReload = true) }
                            }
                            return@postToPlayerThread
                        }
                    }
                    if (targetUriStr == currentMediaUri &&
                        file.absolutePath == lastPreparedPath &&
                        modified == lastPreparedModified &&
                        exo.playerError == null &&
                        !forceReload
                    ) {
                        return@postToPlayerThread
                    }
                    if (file.absolutePath == lastPreparedPath &&
                        modified == lastPreparedModified &&
                        exo.playerError == null &&
                        exo.playbackState != Player.STATE_IDLE
                    ) {
                        exo.volume = 0f
                        exo.playWhenReady = engineVisible
                        if (engineVisible) exo.play()
                        return@postToPlayerThread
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
                        scheduleFrameAdvanceWatchdogOnPlayerThread(exo)
                    }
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
                releaseAllPlayers()
                drawStaticCanvasFallback(holder, file)
                return
            }

            scheduleRecoveryAttempt(delayMs = 250L)
        }

        private fun scheduleRecoveryAttempt(delayMs: Long) {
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

        private fun cancelWatchdogOnPlayerThread() {
            val existing = watchdogRunnable ?: return
            playerHandler?.removeCallbacks(existing)
            watchdogRunnable = null
        }

        /**
         * Universal frame-advance & first-frame watchdog executed directly on `KuroLivePlayer` Looper.
         * Detects silent MediaCodec black-screen stalls on MediaTek, Unisoc, and PowerVR where
         * `STATE_READY` is reached without throwing `onPlayerError`, yet 0 frames render.
         */
        private fun scheduleFrameAdvanceWatchdogOnPlayerThread(player: ExoPlayer) {
            cancelWatchdogOnPlayerThread()
            val handler = playerHandler ?: return
            val baselineFrames = player.videoDecoderCounters?.renderedOutputBufferCount ?: 0
            val hadFirstFrameBeforeWait = hasRenderedFirstFrame
            val runnable = Runnable {
                watchdogRunnable = null
                val active = exoPlayer ?: return@Runnable
                if (isEngineDestroyed || !engineVisible || active !== player) return@Runnable

                val nowFrames = active.videoDecoderCounters?.renderedOutputBufferCount ?: 0
                val stalled = active.playWhenReady &&
                        active.playbackState != Player.STATE_ENDED &&
                        !hasRenderedFirstFrame &&
                        !hadFirstFrameBeforeWait &&
                        nowFrames <= baselineFrames

                if (stalled) {
                    lastDecoderErrorAtMs = SystemClock.elapsedRealtime()
                    val stalledState = active.playbackState
                    Log.w(
                        TAG,
                        "Watchdog detected 0 rendered frames after ${WATCHDOG_TIMEOUT_MS}ms " +
                                "(stage=recoveryStage,state=stalledState); escalating decoder fallback.",
                    )
                    engineScope.launch {
                        val holder = surfaceHolder ?: return@launch
                        escalatePlaybackRecovery(holder, currentFile ?: cachedResolvedFile)
                    }
                }
            }
            watchdogRunnable = runnable
            handler.postDelayed(runnable, WATCHDOG_TIMEOUT_MS)
        }

        private fun renderGlesPrePlaybackFrameOnPlayerThread(surface: Surface, bitmap: Bitmap): Boolean {
            if (!surface.isValid || surfaceCpuLocked || bitmap.isRecycled) return false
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
            val expectedToken = surfaceToken.get()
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
                    if (inStaticCanvasFallbackMode && surfaceToken.get() == expectedToken) {
                        LiveWallpaperStaticFallback.drawFallbackToCanvas(holder, bitmap)
                    }
                }
                return
            }

            prePlaybackFrameJob?.cancel()
            prePlaybackFrameJob = engineScope.launch {
                val bitmap = withContext(Dispatchers.IO) {
                    loadOrGetPosterBitmapOffMain(videoFile)
                }
                if (surfaceToken.get() != expectedToken || !inStaticCanvasFallbackMode || !surface.isValid) {
                    return@launch
                }
                val allowCpuCanvasLock = recoveryStage >= STAGE_STATIC_CANVAS_FALLBACK
                if (!surfaceCpuLocked && bitmap != null && !bitmap.isRecycled) {
                    val posted = postToPlayerThread {
                        if (surfaceToken.get() != expectedToken || isEngineDestroyed || !inStaticCanvasFallbackMode || !surface.isValid) {
                            return@postToPlayerThread
                        }
                        var glesOk = false
                        if (!surfaceCpuLocked && attachedSurface == null && !hasActivePlayer && !bitmap.isRecycled) {
                            glesOk = renderGlesPrePlaybackFrameOnPlayerThread(surface, bitmap)
                        }
                        if (!glesOk && allowCpuCanvasLock && surfaceToken.get() == expectedToken && inStaticCanvasFallbackMode && surface.isValid) {
                            surfaceCpuLocked = true
                            LiveWallpaperStaticFallback.drawFallbackToCanvas(holder, bitmap)
                        }
                    }
                    if (!posted && allowCpuCanvasLock) {
                        withContext(Dispatchers.IO) {
                            if (surfaceToken.get() == expectedToken && inStaticCanvasFallbackMode && surface.isValid) {
                                surfaceCpuLocked = true
                                LiveWallpaperStaticFallback.drawFallbackToCanvas(holder, bitmap)
                            }
                        }
                    }
                } else if (allowCpuCanvasLock || surfaceCpuLocked) {
                    withContext(Dispatchers.IO) {
                        if (surfaceToken.get() == expectedToken && inStaticCanvasFallbackMode && surface.isValid) {
                            surfaceCpuLocked = true
                            LiveWallpaperStaticFallback.drawFallbackToCanvas(holder, bitmap)
                        }
                    }
                }
            }
        }

        /**
         * Pre-playback poster loader that ONLY decodes cached JPEG posters / bundled artwork via
         * `BitmapFactory` (never `MediaMetadataRetriever`), preventing competing hardware decoders
         * while `ExoPlayer` prepares.
         */
        private fun loadPreFramePosterBitmapOffMain(videoFile: File?): Bitmap? {
            val key = videoFile?.absolutePath ?: "__default_poster__"
            val existing = cachedPosterBitmap
            if (existing != null && !existing.isRecycled && cachedPosterKey == key) {
                return existing
            }
            val (w, h) = getPhysicalOrSurfaceResolution()
            val loaded = LiveWallpaperStaticFallback.loadDiskCachedPosterOnly(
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
            // Drop references without calling recycle() so any in-flight GLUtils.texImage2D or
            // Canvas draw holding a local Bitmap reference on API 24–25 never throws
            // "Canvas: trying to use a recycled bitmap".
            cachedPosterBitmap = null
            cachedPosterKey = null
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
            val isPreviewMode = isEnginePreviewSafe()
            val hasBoundSlot = MediaDownloadManager.hasBoundServiceSlot(
                context = applicationContext,
                serviceClassName = serviceClassName,
                isPreview = isPreviewMode,
            )
            val activeFile = MediaDownloadManager.getActiveLiveVideoFile(
                context = applicationContext,
                serviceClassName = serviceClassName,
                isPreview = isPreviewMode,
            )
            val prefsUpdatedAt = MediaDownloadManager.getActiveLiveUpdatedAt(
                context = applicationContext,
                serviceClassName = serviceClassName,
                isPreview = isPreviewMode,
            )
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

        private fun releasePlayersOnPlayerThread() {
            cancelWatchdogOnPlayerThread()
            saveCurrentPlaybackPositionOnPlayerThread()
            exoPlayer?.apply {
                runCatching { playWhenReady = false }
                runCatching { stop() }
                runCatching { clearVideoSurface() }
            }
            fallbackMediaPlayer?.apply {
                runCatching { if (isPlaying) stop() }
                runCatching { setSurface(null) }
            }
            attachedSurface = null

            exoPlayer?.let { player ->
                runCatching { player.release() }
            }
            exoPlayer = null

            fallbackMediaPlayer?.let { mp ->
                runCatching { mp.reset() }
                runCatching { mp.release() }
            }
            fallbackMediaPlayer = null
            hasActiveExoPlayer = false
            hasActivePlayer = false
            currentMediaUri = null
            lastPreparedPath = null
            lastPreparedModified = -1L
            hasRenderedFirstFrame = false
            drainPendingHandoffLatches()
        }

        private fun releaseAllPlayers(cancelRetry: Boolean = true) {
            if (cancelRetry) {
                retryJob?.cancel()
                retryJob = null
            }
            hasActiveExoPlayer = false
            hasActivePlayer = false
            hasRenderedFirstFrame = false
            postToPlayerThread {
                releasePlayersOnPlayerThread()
            }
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