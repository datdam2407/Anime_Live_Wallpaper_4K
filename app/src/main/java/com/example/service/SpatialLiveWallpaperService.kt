package com.example.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLSurface
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.PowerManager
import android.service.wallpaper.WallpaperService
import android.util.Log
import android.view.Choreographer
import android.view.SurfaceHolder
import androidx.core.content.ContextCompat
import com.example.spatial.SpatialDepthGlProgram
import com.example.spatial.SpatialWallpaperStorage
import com.kuroanimelivewallpapers.app.R
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.math.abs

/**
 * OpenGL ES 2.0 3D Spatial Live Wallpaper Service driven by Gyroscope (`TYPE_GAME_ROTATION_VECTOR`
 * -> `TYPE_ROTATION_VECTOR` -> `TYPE_ACCELEROMETER`) and VSYNC-aligned `Choreographer`.
 *
 * Stability, Zero Foreground Lag & Battery safety:
 * - Never calls `EGL14.eglTerminate` on `EGL_DEFAULT_DISPLAY` (process-wide shared display).
 * - Defers 2048px Bitmap decoding & GL texture upload (`texturesDirty = true`) while the engine is
 *   hidden (`!isVisibleEngine`), and performs all `BitmapFactory` I/O on a dedicated daemon decode
 *   thread (`KuroSpatialDecode`) so `KuroSpatialGlEngine` and the app Main thread never stall.
 * - Clears pending render queue callbacks before `CountDownLatch` teardown in `onSurfaceDestroyed`
 *   (250ms ceiling) to avoid blocking SurfaceFlinger or Activity transitions.
 * - Uses `Choreographer.FrameCallback` on `KuroSpatialGlEngine` throttled to ~30 fps (20 fps in
 *   Battery Saver / thermal throttling) and completely halts `postFrameCallback` once tilt &
 *   homescreen swipe converge to rest (0% idle GPU/battery drain when stationary).
 */
class SpatialLiveWallpaperService : WallpaperService() {

    override fun onCreateEngine(): Engine = SpatialGlEngine()

    inner class SpatialGlEngine : Engine(), SensorEventListener {
        private var renderThread: HandlerThread? = null
        private var renderHandler: Handler? = null
        private var renderChoreographer: Choreographer? = null

        private val decodeExecutor = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "KuroSpatialDecode").apply { isDaemon = true }
        }

        private var eglDisplay: EGLDisplay = EGL14.EGL_NO_DISPLAY
        private var eglContext: EGLContext = EGL14.EGL_NO_CONTEXT
        private var eglSurface: EGLSurface = EGL14.EGL_NO_SURFACE
        private var glProgram: SpatialDepthGlProgram? = null

        private var sensorManager: SensorManager? = null
        private var activeSensor: Sensor? = null
        private var isSensorRegistered: Boolean = false
        private var powerManager: PowerManager? = null
        private var isReloadReceiverRegistered: Boolean = false
        private var isPowerSaveReceiverRegistered: Boolean = false
        private var thermalListener: Any? = null

        @Volatile
        private var isVisibleEngine: Boolean = false

        @Volatile
        private var texturesDirty: Boolean = true

        @Volatile
        private var decodeGeneration: Int = 0

        @Volatile
        private var isPowerSaveActive: Boolean = false

        @Volatile
        private var isThermalThrottled: Boolean = false

        private var isFrameLoopScheduled: Boolean = false
        private var lastRenderedFrameTimeNs: Long = 0L

        @Volatile
        private var targetTiltX: Float = 0f

        @Volatile
        private var targetTiltY: Float = 0f

        @Volatile
        private var targetHomeOffsetX: Float = 0f

        private var smoothedTiltX: Float = 0f
        private var smoothedTiltY: Float = 0f
        private var smoothedHomeOffsetX: Float = 0f

        @Volatile
        private var lastLoadedImageStamp: Long = -1L

        @Volatile
        private var lastLoadedDepthStamp: Long = -1L

        @Volatile
        private var lastLoadedImagePath: String = ""

        private val rotationMatrix = FloatArray(9)
        private val orientationAngles = FloatArray(3)
        private var baselinePitch: Float? = null
        private var baselineRoll: Float? = null

        private fun isPreviewSafe(): Boolean = runCatching { isPreview }.getOrDefault(false)

        private val reloadReceiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                if (intent?.action != ACTION_RELOAD_SPATIAL_WALLPAPER) return
                texturesDirty = true
                if (isVisibleEngine || isPreviewSafe()) {
                    renderHandler?.post {
                        if (isVisibleEngine || isPreviewSafe()) {
                            requestAsyncTextureUpload(force = true)
                        }
                    }
                }
            }
        }

        private val powerSaveReceiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                if (intent?.action != PowerManager.ACTION_POWER_SAVE_MODE_CHANGED) return
                isPowerSaveActive = powerManager?.isPowerSaveMode == true
                if (isVisibleEngine) {
                    unregisterSensor()
                    registerSensor()
                }
            }
        }

        private val frameCallback = object : Choreographer.FrameCallback {
            override fun doFrame(frameTimeNanos: Long) {
                isFrameLoopScheduled = false
                if (!isVisibleEngine || eglSurface == EGL14.EGL_NO_SURFACE) return

                val lowPower = isPowerSaveActive || isThermalThrottled
                val minIntervalNs = if (lowPower) MIN_FRAME_INTERVAL_POWER_SAVE_NS else MIN_FRAME_INTERVAL_NS
                if (lastRenderedFrameTimeNs != 0L && (frameTimeNanos - lastRenderedFrameTimeNs) < minIntervalNs) {
                    scheduleNextFrameOnRenderThread()
                    return
                }
                lastRenderedFrameTimeNs = frameTimeNanos

                val stillMoving = renderSingleFrame()
                if (stillMoving && isVisibleEngine && eglSurface != EGL14.EGL_NO_SURFACE) {
                    scheduleNextFrameOnRenderThread()
                }
            }
        }

        override fun onCreate(surfaceHolder: SurfaceHolder?) {
            super.onCreate(surfaceHolder)
            sensorManager = getSystemService(Context.SENSOR_SERVICE) as? SensorManager
            powerManager = getSystemService(Context.POWER_SERVICE) as? PowerManager
            isPowerSaveActive = powerManager?.isPowerSaveMode == true
            activeSensor = sensorManager?.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR)
                ?: sensorManager?.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
                ?: sensorManager?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)

            val thread = HandlerThread("KuroSpatialGlEngine").apply { start() }
            renderThread = thread
            val handler = Handler(thread.looper)
            renderHandler = handler
            handler.post {
                renderChoreographer = Choreographer.getInstance()
            }

            runCatching {
                ContextCompat.registerReceiver(
                    applicationContext,
                    reloadReceiver,
                    IntentFilter(ACTION_RELOAD_SPATIAL_WALLPAPER),
                    ContextCompat.RECEIVER_NOT_EXPORTED,
                )
                isReloadReceiverRegistered = true
            }

            runCatching {
                ContextCompat.registerReceiver(
                    applicationContext,
                    powerSaveReceiver,
                    IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED),
                    ContextCompat.RECEIVER_NOT_EXPORTED,
                )
                isPowerSaveReceiverRegistered = true
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val pm = powerManager
                if (pm != null) {
                    isThermalThrottled = pm.currentThermalStatus >= PowerManager.THERMAL_STATUS_MODERATE
                    val listener = PowerManager.OnThermalStatusChangedListener { status ->
                        val throttled = status >= PowerManager.THERMAL_STATUS_MODERATE
                        if (isThermalThrottled != throttled) {
                            isThermalThrottled = throttled
                            if (isVisibleEngine) {
                                unregisterSensor()
                                registerSensor()
                            }
                        }
                    }
                    val registered = runCatching {
                        pm.addThermalStatusListener(listener)
                        true
                    }.getOrDefault(false)
                    if (registered) {
                        thermalListener = listener
                    }
                }
            }
        }

        override fun onSurfaceCreated(holder: SurfaceHolder) {
            super.onSurfaceCreated(holder)
            val currentlyVisible = isVisible
            if (currentlyVisible) {
                isVisibleEngine = true
                registerSensor()
            } else {
                texturesDirty = true
            }
            renderHandler?.post {
                initEglAndGl(holder)
                if (isVisible || isVisibleEngine || isPreviewSafe()) {
                    if (isVisible) isVisibleEngine = true
                    requestAsyncTextureUpload(force = true)
                } else {
                    texturesDirty = true
                }
            }
        }

        override fun onSurfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
            super.onSurfaceChanged(holder, format, width, height)
            renderHandler?.post {
                if (eglSurface == EGL14.EGL_NO_SURFACE || glProgram == null) {
                    initEglAndGl(holder)
                }
                val program = glProgram
                if (program != null) {
                    program.setViewport(width, height)
                    if (isVisible || isVisibleEngine || isPreviewSafe()) {
                        if (texturesDirty || !program.hasColorTexture) {
                            requestAsyncTextureUpload(force = !program.hasColorTexture)
                        } else {
                            renderSingleFrame()
                            if (isVisibleEngine) {
                                scheduleNextFrameOnRenderThread()
                            }
                        }
                    } else {
                        texturesDirty = true
                    }
                }
            }
        }

        override fun onVisibilityChanged(visible: Boolean) {
            super.onVisibilityChanged(visible)
            isVisibleEngine = visible
            if (visible) {
                isPowerSaveActive = powerManager?.isPowerSaveMode == true
                baselinePitch = null
                baselineRoll = null
                registerSensor()
                renderHandler?.post {
                    val program = glProgram
                    if (texturesDirty || program?.hasColorTexture != true) {
                        requestAsyncTextureUpload(force = program?.hasColorTexture != true)
                    } else {
                        renderSingleFrame()
                        scheduleNextFrameOnRenderThread()
                    }
                }
            } else {
                unregisterSensor()
                renderHandler?.post {
                    stopFrameLoopOnRenderThread()
                }
            }
        }

        override fun onOffsetsChanged(
            xOffset: Float,
            yOffset: Float,
            xOffsetStep: Float,
            yOffsetStep: Float,
            xPixelOffset: Int,
            yPixelOffset: Int,
        ) {
            super.onOffsetsChanged(xOffset, yOffset, xOffsetStep, yOffsetStep, xPixelOffset, yPixelOffset)
            val newOffset = (xOffset - 0.5f) * SpatialDepthGlProgram.HOMESCREEN_OFFSET_WEIGHT
            if (abs(newOffset - targetHomeOffsetX) > WAKE_DELTA_THRESHOLD) {
                targetHomeOffsetX = newOffset
                wakeRenderLoopIfVisible()
            } else {
                targetHomeOffsetX = newOffset
            }
        }

        override fun onSurfaceDestroyed(holder: SurfaceHolder) {
            isVisibleEngine = false
            decodeGeneration += 1
            texturesDirty = true
            unregisterSensor()
            val handler = renderHandler
            if (handler != null) {
                handler.removeCallbacksAndMessages(null)
                val latch = CountDownLatch(1)
                val posted = handler.post {
                    try {
                        stopFrameLoopOnRenderThread()
                        releaseEglAndGl()
                    } finally {
                        latch.countDown()
                    }
                }
                if (posted) {
                    runCatching {
                        latch.await(SURFACE_DESTROY_TIMEOUT_MS, TimeUnit.MILLISECONDS)
                    }
                }
            }
            super.onSurfaceDestroyed(holder)
        }

        override fun onDestroy() {
            isVisibleEngine = false
            decodeGeneration += 1
            unregisterSensor()
            runCatching { decodeExecutor.shutdownNow() }
            if (isReloadReceiverRegistered) {
                runCatching { applicationContext.unregisterReceiver(reloadReceiver) }
                isReloadReceiverRegistered = false
            }
            if (isPowerSaveReceiverRegistered) {
                runCatching { applicationContext.unregisterReceiver(powerSaveReceiver) }
                isPowerSaveReceiverRegistered = false
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val listener = thermalListener as? PowerManager.OnThermalStatusChangedListener
                if (listener != null) {
                    runCatching { powerManager?.removeThermalStatusListener(listener) }
                }
                thermalListener = null
            }
            val handler = renderHandler
            if (handler != null) {
                handler.removeCallbacksAndMessages(null)
                val latch = CountDownLatch(1)
                val posted = handler.post {
                    try {
                        stopFrameLoopOnRenderThread()
                        releaseEglAndGl()
                    } finally {
                        latch.countDown()
                    }
                }
                if (posted) {
                    runCatching { latch.await(SURFACE_DESTROY_TIMEOUT_MS, TimeUnit.MILLISECONDS) }
                }
            }
            renderThread?.quitSafely()
            renderThread = null
            renderHandler = null
            renderChoreographer = null
            super.onDestroy()
        }

        override fun onSensorChanged(event: SensorEvent) {
            val computedX: Float
            val computedY: Float
            when (event.sensor.type) {
                Sensor.TYPE_GAME_ROTATION_VECTOR,
                Sensor.TYPE_ROTATION_VECTOR -> {
                    SensorManager.getRotationMatrixFromVector(rotationMatrix, event.values)
                    SensorManager.getOrientation(rotationMatrix, orientationAngles)
                    val pitch = orientationAngles[1]
                    val roll = orientationAngles[2]
                    if (baselinePitch == null || baselineRoll == null) {
                        baselinePitch = pitch
                        baselineRoll = roll
                    }
                    // Slowly adapt baseline so holding phone at any angle remains centered
                    val baseP = baselinePitch ?: pitch
                    val baseR = baselineRoll ?: roll
                    baselinePitch = baseP + (pitch - baseP) * 0.012f
                    baselineRoll = baseR + (roll - baseR) * 0.012f

                    val deltaRoll = (roll - (baselineRoll ?: roll)) * SpatialDepthGlProgram.GYRO_SENSITIVITY
                    val deltaPitch = (pitch - (baselinePitch ?: pitch)) * SpatialDepthGlProgram.GYRO_SENSITIVITY
                    computedX = deltaRoll.coerceIn(-1f, 1f)
                    computedY = deltaPitch.coerceIn(-1f, 1f)
                }

                Sensor.TYPE_ACCELEROMETER -> {
                    computedX = (-event.values[0] / 9.81f * SpatialDepthGlProgram.GYRO_SENSITIVITY).coerceIn(-1f, 1f)
                    computedY = ((event.values[1] - 5.2f) / 9.81f * SpatialDepthGlProgram.GYRO_SENSITIVITY).coerceIn(-1f, 1f)
                }

                else -> return
            }

            val movedEnough = abs(computedX - targetTiltX) > WAKE_DELTA_THRESHOLD ||
                abs(computedY - targetTiltY) > WAKE_DELTA_THRESHOLD
            targetTiltX = computedX
            targetTiltY = computedY
            if (movedEnough) {
                wakeRenderLoopIfVisible()
            }
        }

        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

        private fun wakeRenderLoopIfVisible() {
            if (!isVisibleEngine) return
            renderHandler?.post {
                if (isVisibleEngine && eglSurface != EGL14.EGL_NO_SURFACE && !isFrameLoopScheduled) {
                    scheduleNextFrameOnRenderThread()
                }
            }
        }

        private fun scheduleNextFrameOnRenderThread() {
            if (isFrameLoopScheduled || !isVisibleEngine || eglSurface == EGL14.EGL_NO_SURFACE) return
            val choreographer = renderChoreographer ?: Choreographer.getInstance().also {
                renderChoreographer = it
            }
            isFrameLoopScheduled = true
            choreographer.postFrameCallback(frameCallback)
        }

        private fun stopFrameLoopOnRenderThread() {
            if (isFrameLoopScheduled) {
                renderChoreographer?.removeFrameCallback(frameCallback)
                isFrameLoopScheduled = false
            }
            lastRenderedFrameTimeNs = 0L
        }

        private fun registerSensor() {
            if (isSensorRegistered) return
            val manager = sensorManager ?: return
            val sensor = activeSensor ?: return
            val lowPower = isPowerSaveActive || isThermalThrottled
            val samplingPeriodUs = if (lowPower) SENSOR_SAMPLING_LOW_POWER_US else SENSOR_SAMPLING_NORMAL_US
            isSensorRegistered = runCatching {
                manager.registerListener(
                    this,
                    sensor,
                    samplingPeriodUs,
                    SENSOR_MAX_REPORT_LATENCY_US,
                    renderHandler,
                )
            }.getOrDefault(false)
        }

        private fun unregisterSensor() {
            if (!isSensorRegistered) return
            runCatching { sensorManager?.unregisterListener(this) }
            isSensorRegistered = false
        }

        private fun initEglAndGl(holder: SurfaceHolder) {
            releaseEglAndGl()
            val surfaceObj = holder.surface
            if (surfaceObj == null || !surfaceObj.isValid) return

            val display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
            if (display == EGL14.EGL_NO_DISPLAY) return

            val version = IntArray(2)
            if (!EGL14.eglInitialize(display, version, 0, version, 1)) return

            val chosenConfig = chooseGles20Config(display) ?: return

            val contextAttribs = intArrayOf(
                EGL14.EGL_CONTEXT_CLIENT_VERSION, 2,
                EGL14.EGL_NONE,
            )
            val context = EGL14.eglCreateContext(
                display,
                chosenConfig,
                EGL14.EGL_NO_CONTEXT,
                contextAttribs,
                0,
            )
            if (context == EGL14.EGL_NO_CONTEXT) {
                return
            }

            val surfaceAttribs = intArrayOf(EGL14.EGL_NONE)
            val surface = EGL14.eglCreateWindowSurface(
                display,
                chosenConfig,
                surfaceObj,
                surfaceAttribs,
                0,
            )
            if (surface == EGL14.EGL_NO_SURFACE) {
                EGL14.eglDestroyContext(display, context)
                return
            }

            if (!EGL14.eglMakeCurrent(display, surface, surface, context)) {
                EGL14.eglDestroySurface(display, surface)
                EGL14.eglDestroyContext(display, context)
                return
            }

            eglDisplay = display
            eglContext = context
            eglSurface = surface

            val program = SpatialDepthGlProgram()
            if (program.initGl()) {
                val frame = holder.surfaceFrame
                program.setViewport(frame.width(), frame.height())
                glProgram = program
            }
        }

        private fun chooseGles20Config(display: EGLDisplay): EGLConfig? {
            val candidates = listOf(
                intArrayOf(
                    EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                    EGL14.EGL_RED_SIZE, 8,
                    EGL14.EGL_GREEN_SIZE, 8,
                    EGL14.EGL_BLUE_SIZE, 8,
                    EGL14.EGL_ALPHA_SIZE, 8,
                    EGL14.EGL_NONE,
                ),
                intArrayOf(
                    EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                    EGL14.EGL_RED_SIZE, 5,
                    EGL14.EGL_GREEN_SIZE, 6,
                    EGL14.EGL_BLUE_SIZE, 5,
                    EGL14.EGL_NONE,
                ),
            )
            val configs = arrayOfNulls<EGLConfig>(1)
            val numConfigs = IntArray(1)
            for (attribs in candidates) {
                if (EGL14.eglChooseConfig(display, attribs, 0, configs, 0, 1, numConfigs, 0) &&
                    numConfigs[0] > 0 &&
                    configs[0] != null
                ) {
                    return configs[0]
                }
            }
            return null
        }

        /**
         * Must be called on `renderHandler`. Offloads all disk reads & `BitmapFactory` decoding onto
         * `decodeExecutor` (`KuroSpatialDecode`) and posts decoded bitmaps back to `renderHandler`
         * exclusively for `glTexImage2D` upload + frame rendering.
         */
        private fun requestAsyncTextureUpload(force: Boolean) {
            val programSnapshot = glProgram ?: return
            val maxTexEdge = programSnapshot.maxTextureSize.coerceAtLeast(512)
            val hadColorTexture = programSnapshot.hasColorTexture
            val prevImgStamp = lastLoadedImageStamp
            val prevDepthStamp = lastLoadedDepthStamp
            val prevImgPath = lastLoadedImagePath
            val isPreviewEngine = isPreviewSafe()
            val gen = ++decodeGeneration

            runCatching {
                decodeExecutor.execute {
                    if (gen != decodeGeneration) return@execute

                    val useStaged = isPreviewEngine && SpatialWallpaperStorage.hasStagedPreview(applicationContext)
                    val imageFile = if (useStaged) {
                        SpatialWallpaperStorage.getStagedImageFile(applicationContext)
                    } else {
                        SpatialWallpaperStorage.getActiveImageFile(applicationContext)
                    }
                    val hasSourceFile = imageFile.exists() && imageFile.length() > 0L

                    if (!hasSourceFile) {
                        if (!force && hadColorTexture) {
                            renderHandler?.post {
                                if (gen != decodeGeneration) return@post
                                texturesDirty = false
                                if (isVisibleEngine && eglSurface != EGL14.EGL_NO_SURFACE) {
                                    renderSingleFrame()
                                    scheduleNextFrameOnRenderThread()
                                }
                            }
                            return@execute
                        }
                        val fallbackBitmap = decodeFallbackSplashBitmap(maxTexEdge) ?: return@execute
                        postDecodedTexturesToRenderThread(
                            gen = gen,
                            colorBitmap = fallbackBitmap,
                            depthBitmap = null,
                            imgStamp = -1L,
                            depthStamp = 0L,
                            imgPath = "",
                        )
                        return@execute
                    }

                    val depthFile = if (useStaged) {
                        SpatialWallpaperStorage.getStagedDepthFile(applicationContext)
                    } else {
                        SpatialWallpaperStorage.getActiveDepthFile(applicationContext)
                    }
                    val imgStamp = imageFile.lastModified()
                    val depthStamp = if (depthFile.exists() && depthFile.length() > 0L) depthFile.lastModified() else 0L
                    val currentImgPath = imageFile.absolutePath

                    if (!force &&
                        hadColorTexture &&
                        currentImgPath == prevImgPath &&
                        imgStamp == prevImgStamp &&
                        depthStamp == prevDepthStamp
                    ) {
                        renderHandler?.post {
                            if (gen != decodeGeneration) return@post
                            texturesDirty = false
                            if (isVisibleEngine && eglSurface != EGL14.EGL_NO_SURFACE) {
                                renderSingleFrame()
                                scheduleNextFrameOnRenderThread()
                            }
                        }
                        return@execute
                    }

                    val colorBitmap = decodeSampledBitmap(imageFile, maxDimension = maxTexEdge)
                        ?: decodeFallbackSplashBitmap(maxTexEdge)
                        ?: return@execute
                    if (gen != decodeGeneration) {
                        runCatching { colorBitmap.recycle() }
                        return@execute
                    }
                    val depthBitmap = if (depthStamp > 0L) {
                        decodeSampledBitmap(depthFile, maxDimension = minOf(1024, maxTexEdge))
                    } else {
                        null
                    }
                    if (gen != decodeGeneration) {
                        runCatching { colorBitmap.recycle() }
                        runCatching { depthBitmap?.recycle() }
                        return@execute
                    }

                    postDecodedTexturesToRenderThread(
                        gen = gen,
                        colorBitmap = colorBitmap,
                        depthBitmap = depthBitmap,
                        imgStamp = imgStamp,
                        depthStamp = depthStamp,
                        imgPath = currentImgPath,
                    )
                }
            }
        }

        private fun postDecodedTexturesToRenderThread(
            gen: Int,
            colorBitmap: Bitmap,
            depthBitmap: Bitmap?,
            imgStamp: Long,
            depthStamp: Long,
            imgPath: String,
        ) {
            val handler = renderHandler
            val posted = handler?.post {
                try {
                    val program = glProgram
                    if (gen == decodeGeneration && program != null && eglSurface != EGL14.EGL_NO_SURFACE) {
                        program.uploadTextures(colorBitmap, depthBitmap)
                        lastLoadedImageStamp = imgStamp
                        lastLoadedDepthStamp = depthStamp
                        lastLoadedImagePath = imgPath
                        texturesDirty = false
                        if (isVisibleEngine || isPreviewSafe()) {
                            renderSingleFrame()
                            if (isVisibleEngine) {
                                scheduleNextFrameOnRenderThread()
                            }
                        }
                    }
                } catch (err: Exception) {
                    runCatching { Log.w(TAG, "Failed uploading spatial textures: ${err.message}") }
                } finally {
                    runCatching { colorBitmap.recycle() }
                    runCatching { depthBitmap?.recycle() }
                }
            } ?: false

            if (!posted) {
                runCatching { colorBitmap.recycle() }
                runCatching { depthBitmap?.recycle() }
            }
        }

        private fun decodeFallbackSplashBitmap(maxDimension: Int): Bitmap? {
            return runCatching {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeResource(applicationContext.resources, R.drawable.img_splash_bg, bounds)
                var sampleSize = 1
                val maxSide = maxOf(bounds.outWidth, bounds.outHeight)
                while (maxSide / (sampleSize * 2) >= maxDimension) {
                    sampleSize *= 2
                }
                val opts = BitmapFactory.Options().apply {
                    inSampleSize = sampleSize
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                }
                BitmapFactory.decodeResource(applicationContext.resources, R.drawable.img_splash_bg, opts)
            }.getOrNull()
        }

        /**
         * Renders one frame and returns `true` if tilt/offset is still converging toward target,
         * or `false` once settled so `Choreographer` halts cleanly when the phone rests stationary.
         */
        private fun renderSingleFrame(): Boolean {
            val program = glProgram ?: return false
            if (eglDisplay == EGL14.EGL_NO_DISPLAY || eglSurface == EGL14.EGL_NO_SURFACE) return false
            if (!program.hasColorTexture) {
                requestAsyncTextureUpload(force = true)
                return false
            }

            val txTarget = targetTiltX
            val tyTarget = targetTiltY
            val homeTarget = targetHomeOffsetX

            smoothedTiltX += (txTarget - smoothedTiltX) * SMOOTHING_ALPHA
            smoothedTiltY += (tyTarget - smoothedTiltY) * SMOOTHING_ALPHA
            smoothedHomeOffsetX += (homeTarget - smoothedHomeOffsetX) * SMOOTHING_ALPHA

            val settled = abs(txTarget - smoothedTiltX) < SETTLED_EPSILON &&
                abs(tyTarget - smoothedTiltY) < SETTLED_EPSILON &&
                abs(homeTarget - smoothedHomeOffsetX) < SETTLED_EPSILON

            if (settled) {
                smoothedTiltX = txTarget
                smoothedTiltY = tyTarget
                smoothedHomeOffsetX = homeTarget
            }

            val finalTiltX = (smoothedTiltX + smoothedHomeOffsetX).coerceIn(-1f, 1f)
            val finalTiltY = smoothedTiltY.coerceIn(-1f, 1f)

            program.drawFrame(
                tiltX = finalTiltX,
                tiltY = finalTiltY,
                intensity = SpatialDepthGlProgram.DEPTH_MAP_INTENSITY,
                maxOffset = SpatialDepthGlProgram.PAN_MAX_OFFSET,
                zoom = SpatialDepthGlProgram.DEFAULT_ZOOM,
            )
            EGL14.eglSwapBuffers(eglDisplay, eglSurface)
            return !settled
        }

        private fun releaseEglAndGl() {
            lastLoadedImageStamp = -1L
            lastLoadedDepthStamp = -1L
            lastLoadedImagePath = ""
            runCatching { glProgram?.releaseGl() }
            glProgram = null
            if (eglDisplay != EGL14.EGL_NO_DISPLAY) {
                runCatching {
                    EGL14.eglMakeCurrent(
                        eglDisplay,
                        EGL14.EGL_NO_SURFACE,
                        EGL14.EGL_NO_SURFACE,
                        EGL14.EGL_NO_CONTEXT,
                    )
                }
                if (eglSurface != EGL14.EGL_NO_SURFACE) {
                    runCatching { EGL14.eglDestroySurface(eglDisplay, eglSurface) }
                }
                if (eglContext != EGL14.EGL_NO_CONTEXT) {
                    runCatching { EGL14.eglDestroyContext(eglDisplay, eglContext) }
                }
                // Never call EGL14.eglTerminate on EGL_DEFAULT_DISPLAY: Android shares it process-wide.
            }
            eglSurface = EGL14.EGL_NO_SURFACE
            eglContext = EGL14.EGL_NO_CONTEXT
            eglDisplay = EGL14.EGL_NO_DISPLAY
        }

        private fun decodeSampledBitmap(file: File, maxDimension: Int): Bitmap? {
            return try {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(file.absolutePath, bounds)
                var sampleSize = 1
                val maxSide = maxOf(bounds.outWidth, bounds.outHeight)
                while (maxSide / (sampleSize * 2) >= maxDimension) {
                    sampleSize *= 2
                }
                val decodeOpts = BitmapFactory.Options().apply {
                    inSampleSize = sampleSize
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                }
                try {
                    BitmapFactory.decodeFile(file.absolutePath, decodeOpts)
                } catch (_: OutOfMemoryError) {
                    decodeOpts.inSampleSize = (decodeOpts.inSampleSize * 2).coerceAtLeast(2)
                    BitmapFactory.decodeFile(file.absolutePath, decodeOpts)
                }
            } catch (_: Throwable) {
                null
            }
        }
    }

    companion object {
        private const val TAG = "SpatialLiveWallpaper"
        const val ACTION_RELOAD_SPATIAL_WALLPAPER =
            "com.kuroanimelivewallpapers.app.action.RELOAD_SPATIAL_WALLPAPER"
        private const val MIN_FRAME_INTERVAL_NS = 32_000_000L // ~30 fps VSYNC-paced
        private const val MIN_FRAME_INTERVAL_POWER_SAVE_NS = 48_000_000L // ~20 fps in Battery Saver / thermal
        private const val SENSOR_SAMPLING_NORMAL_US = 33_333
        private const val SENSOR_SAMPLING_LOW_POWER_US = 50_000
        private const val SENSOR_MAX_REPORT_LATENCY_US = 100_000
        private const val WAKE_DELTA_THRESHOLD = 0.002f
        private const val SETTLED_EPSILON = 0.0015f
        private const val SURFACE_DESTROY_TIMEOUT_MS = 250L
        private const val SMOOTHING_ALPHA = SpatialDepthGlProgram.SMOOTHING_ALPHA
    }
}
