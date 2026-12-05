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
import com.example.util.LiveWallpaperApplyReceipt
import com.kuroanimelivewallpapers.app.R
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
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
open class SpatialLiveWallpaperService : WallpaperService() {


    private data class PendingDecodedBitmaps(
        val gen: Int,
        val color: Bitmap,
        val depth: Bitmap?,
        val imgStamp: Long,
        val depthStamp: Long,
        val imgPath: String,
    ) {
        fun recycleAll() {
            if (!color.isRecycled) {
                runCatching { color.recycle() }
            }
            val depthBmp = depth
            if (depthBmp != null && !depthBmp.isRecycled) {
                runCatching { depthBmp.recycle() }
            }
        }
    }


    override fun onCreateEngine(): Engine = SpatialGlEngine()


    inner class SpatialGlEngine : Engine(), SensorEventListener {
        private val serviceClassName: String
            get() = this@SpatialLiveWallpaperService::class.java.name


        private var renderThread: HandlerThread? = null
        @Volatile
        private var renderHandler: Handler? = null
        private var renderChoreographer: Choreographer? = null


        private val decodeExecutor = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "KuroSpatialDecode").apply { isDaemon = true }
        }


        private var eglDisplay: EGLDisplay = EGL14.EGL_NO_DISPLAY
        private var eglContext: EGLContext = EGL14.EGL_NO_CONTEXT
        private var eglSurface: EGLSurface = EGL14.EGL_NO_SURFACE
        private var glProgram: SpatialDepthGlProgram? = null
        private var eglInitFailed: Boolean = false


        private var sensorManager: SensorManager? = null
        private var activeSensor: Sensor? = null
        // Confined strictly to `renderHandler` (`KuroSpatialGlEngine` Looper):
        private var isSensorRegistered: Boolean = false
        private var powerManager: PowerManager? = null
        private var isLowRamDevice: Boolean = false
        private var isReloadReceiverRegistered: Boolean = false
        private var isPowerSaveReceiverRegistered: Boolean = false
        private var isScreenStateReceiverRegistered: Boolean = false
        private var thermalListener: Any? = null


        @Volatile
        private var isVisibleEngine: Boolean = false


        @Volatile
        private var texturesDirty: Boolean = true


        private val decodeGeneration = AtomicInteger(0)
        private val pendingDecodedBitmaps = AtomicReference<PendingDecodedBitmaps?>(null)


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


        // Confined strictly to `renderHandler` (`SensorManager` delivers callbacks on `renderHandler`):
        private val rotationMatrix = FloatArray(9)
        private val orientationAngles = FloatArray(3)
        private var baselinePitch: Float? = null
        private var baselineRoll: Float? = null
        private var accelFilteredX: Float = 0f
        private var accelFilteredY: Float = 0f
        private var accelFilterInitialized: Boolean = false


        private fun isPreviewSafe(): Boolean = runCatching { isPreview }.getOrDefault(false)


        private val reloadReceiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                if (intent?.action != ACTION_RELOAD_SPATIAL_WALLPAPER) return
                val targetService = intent.getStringExtra(EXTRA_TARGET_SERVICE_CLASS)
                if (!targetService.isNullOrBlank() && targetService != serviceClassName) return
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
                renderHandler?.post {
                    reconfigureSensorRateOnRenderThread()
                }
            }
        }


        private val screenStateReceiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                when (intent?.action) {
                    Intent.ACTION_SCREEN_OFF -> {
                        isVisibleEngine = false
                        val handler = renderHandler
                        if (handler != null) {
                            handler.post {
                                unregisterSensorOnRenderThread()
                                stopFrameLoopOnRenderThread()
                            }
                        } else {
                            runCatching { sensorManager?.unregisterListener(this@SpatialGlEngine) }
                        }
                    }


                    Intent.ACTION_SCREEN_ON -> {
                        val engineStillVisible = runCatching { isVisible }.getOrDefault(false)
                        if (!engineStillVisible) return
                        isVisibleEngine = true
                        isPowerSaveActive = powerManager?.isPowerSaveMode == true
                        renderHandler?.post {
                            if (!isVisibleEngine) return@post
                            baselinePitch = null
                            baselineRoll = null
                            registerSensorOnRenderThread()
                            if (eglInitFailed) {
                                surfaceHolder?.let { requestStaticFallbackDrawOnRenderThread(it) }
                                return@post
                            }
                            val program = glProgram
                            if (program != null && program.hasColorTexture && !texturesDirty) {
                                if (eglSurface != EGL14.EGL_NO_SURFACE) {
                                    renderSingleFrame()
                                }
                            } else if (program != null) {
                                requestAsyncTextureUpload(force = !program.hasColorTexture)
                            }
                        }
                    }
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
            if (!isPreviewSafe()) {
                LiveWallpaperApplyReceipt.recordNonPreviewEngineActive(
                    context = applicationContext,
                    serviceClassName = this@SpatialLiveWallpaperService::class.java.name,
                )
            }
            sensorManager = getSystemService(Context.SENSOR_SERVICE) as? SensorManager
            powerManager = getSystemService(Context.POWER_SERVICE) as? PowerManager
            isLowRamDevice = DeviceHardwareProfile.detect(applicationContext).isLowRamDevice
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


            runCatching {
                val screenFilter = IntentFilter().apply {
                    addAction(Intent.ACTION_SCREEN_OFF)
                    addAction(Intent.ACTION_SCREEN_ON)
                }
                ContextCompat.registerReceiver(
                    applicationContext,
                    screenStateReceiver,
                    screenFilter,
                    ContextCompat.RECEIVER_NOT_EXPORTED,
                )
                isScreenStateReceiverRegistered = true
            }


            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val pm = powerManager
                if (pm != null) {
                    isThermalThrottled = pm.currentThermalStatus >= PowerManager.THERMAL_STATUS_MODERATE
                    val listener = PowerManager.OnThermalStatusChangedListener { status ->
                        val throttled = status >= PowerManager.THERMAL_STATUS_MODERATE
                        if (isThermalThrottled != throttled) {
                            isThermalThrottled = throttled
                            renderHandler?.post {
                                reconfigureSensorRateOnRenderThread()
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
            if (!isPreviewSafe()) {
                LiveWallpaperApplyReceipt.recordNonPreviewEngineActive(
                    context = applicationContext,
                    serviceClassName = this@SpatialLiveWallpaperService::class.java.name,
                )
            }
            val currentlyVisible = isVisible
            isVisibleEngine = currentlyVisible
            if (!currentlyVisible) {
                texturesDirty = true
            }
            renderHandler?.post {
                eglInitFailed = false
                if (isVisibleEngine) {
                    baselinePitch = null
                    baselineRoll = null
                    registerSensorOnRenderThread()
                }
                val glOk = initEglAndGl(holder)
                if (!glOk) {
                    eglInitFailed = true
                    requestStaticFallbackDrawOnRenderThread(holder)
                    return@post
                }
                if (isVisibleEngine || isPreviewSafe()) {
                    requestAsyncTextureUpload(force = true)
                } else {
                    texturesDirty = true
                }
            }
        }


        override fun onSurfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
            super.onSurfaceChanged(holder, format, width, height)
            renderHandler?.post {
                if (eglInitFailed) {
                    requestStaticFallbackDrawOnRenderThread(holder)
                    return@post
                }
                if (eglSurface == EGL14.EGL_NO_SURFACE || glProgram == null) {
                    val glOk = initEglAndGl(holder)
                    if (!glOk) {
                        eglInitFailed = true
                        requestStaticFallbackDrawOnRenderThread(holder)
                        return@post
                    }
                }
                val program = glProgram
                if (program != null) {
                    program.setViewport(width, height)
                    if (isVisibleEngine || isPreviewSafe()) {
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
                renderHandler?.post {
                    baselinePitch = null
                    baselineRoll = null
                    registerSensorOnRenderThread()
                    if (eglInitFailed) {
                        surfaceHolder?.let { requestStaticFallbackDrawOnRenderThread(it) }
                        return@post
                    }
                    val program = glProgram
                    if (texturesDirty || program?.hasColorTexture != true) {
                        requestAsyncTextureUpload(force = program?.hasColorTexture != true)
                    } else {
                        renderSingleFrame()
                        scheduleNextFrameOnRenderThread()
                    }
                }
            } else {
                renderHandler?.post {
                    unregisterSensorOnRenderThread()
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
            decodeGeneration.incrementAndGet()
            texturesDirty = true
            pendingDecodedBitmaps.getAndSet(null)?.recycleAll()
            val handler = renderHandler
            if (handler != null) {
                handler.removeCallbacksAndMessages(null)
                val latch = CountDownLatch(1)
                val posted = handler.post {
                    try {
                        unregisterSensorOnRenderThread()
                        stopFrameLoopOnRenderThread()
                        releaseEglAndGl()
                        pendingDecodedBitmaps.getAndSet(null)?.recycleAll()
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
            decodeGeneration.incrementAndGet()
            pendingDecodedBitmaps.getAndSet(null)?.recycleAll()
            runCatching { decodeExecutor.shutdownNow() }
            if (isReloadReceiverRegistered) {
                runCatching { applicationContext.unregisterReceiver(reloadReceiver) }
                isReloadReceiverRegistered = false
            }
            if (isPowerSaveReceiverRegistered) {
                runCatching { applicationContext.unregisterReceiver(powerSaveReceiver) }
                isPowerSaveReceiverRegistered = false
            }
            if (isScreenStateReceiverRegistered) {
                runCatching { applicationContext.unregisterReceiver(screenStateReceiver) }
                isScreenStateReceiverRegistered = false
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
                        unregisterSensorOnRenderThread()
                        stopFrameLoopOnRenderThread()
                        releaseEglAndGl()
                        pendingDecodedBitmaps.getAndSet(null)?.recycleAll()
                    } finally {
                        latch.countDown()
                    }
                }
                if (posted) {
                    runCatching { latch.await(SURFACE_DESTROY_TIMEOUT_MS, TimeUnit.MILLISECONDS) }
                }
            }
            // Unconditionally unregister listener even if renderHandler timed out or was already null.
            runCatching { sensorManager?.unregisterListener(this) }
            isSensorRegistered = false
            pendingDecodedBitmaps.getAndSet(null)?.recycleAll()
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
                    val step = computeRotationVectorStep(
                        pitch = pitch,
                        roll = roll,
                        basePitch = baselinePitch ?: pitch,
                        baseRoll = baselineRoll ?: roll,
                    )
                    if (!step.shouldUpdate) {
                        return
                    }
                    baselinePitch = step.nextBasePitch
                    baselineRoll = step.nextBaseRoll
                    computedX = step.tiltX
                    computedY = step.tiltY
                }


                Sensor.TYPE_ACCELEROMETER -> {
                    val rawX = (-event.values[0] / 9.81f * SpatialDepthGlProgram.GYRO_SENSITIVITY).coerceIn(-1f, 1f)
                    val rawY = ((event.values[1] - 5.2f) / 9.81f * SpatialDepthGlProgram.GYRO_SENSITIVITY).coerceIn(-1f, 1f)
                    val step = computeAccelerometerStep(
                        rawTiltX = rawX,
                        rawTiltY = rawY,
                        prevFilteredX = accelFilteredX,
                        prevFilteredY = accelFilteredY,
                        initialized = accelFilterInitialized,
                        currentTargetX = targetTiltX,
                        currentTargetY = targetTiltY,
                    )
                    accelFilteredX = step.filteredX
                    accelFilteredY = step.filteredY
                    accelFilterInitialized = true
                    if (!step.exceededDeadzone) {
                        return
                    }
                    computedX = step.filteredX
                    computedY = step.filteredY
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


        private fun registerSensorOnRenderThread() {
            if (isSensorRegistered) return
            val manager = sensorManager ?: return
            val sensor = activeSensor ?: return
            val handler = renderHandler ?: return
            val lowPower = isPowerSaveActive || isThermalThrottled
            val samplingPeriodUs = if (lowPower) SENSOR_SAMPLING_LOW_POWER_US else SENSOR_SAMPLING_NORMAL_US
            isSensorRegistered = runCatching {
                manager.registerListener(
                    this,
                    sensor,
                    samplingPeriodUs,
                    SENSOR_MAX_REPORT_LATENCY_US,
                    handler,
                )
            }.getOrDefault(false)
        }


        private fun unregisterSensorOnRenderThread() {
            if (!isSensorRegistered) return
            runCatching { sensorManager?.unregisterListener(this) }
            isSensorRegistered = false
        }


        private fun reconfigureSensorRateOnRenderThread() {
            if (isVisibleEngine && isSensorRegistered) {
                unregisterSensorOnRenderThread()
                registerSensorOnRenderThread()
            }
        }


        private fun initEglAndGl(holder: SurfaceHolder): Boolean {
            releaseEglAndGl()
            val surfaceObj = holder.surface
            if (surfaceObj == null || !surfaceObj.isValid) return false


            val display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
            if (display == EGL14.EGL_NO_DISPLAY) return false


            val version = IntArray(2)
            if (!EGL14.eglInitialize(display, version, 0, version, 1)) return false


            val chosenConfig = chooseGles20Config(display) ?: return false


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
                return false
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
                return false
            }


            if (!EGL14.eglMakeCurrent(display, surface, surface, context)) {
                EGL14.eglDestroySurface(display, surface)
                EGL14.eglDestroyContext(display, context)
                return false
            }


            eglDisplay = display
            eglContext = context
            eglSurface = surface


            val program = SpatialDepthGlProgram()
            if (program.initGl()) {
                val frame = holder.surfaceFrame
                program.setViewport(frame.width(), frame.height())
                glProgram = program
                return true
            }


            // Tear down EGL immediately on shader failure so Surface is released for Canvas fallback
            Log.w(TAG, "SpatialDepthGlProgram.initGl() failed; tearing down EGL for static fallback")
            releaseEglAndGl()
            return false
        }


        private fun requestStaticFallbackDrawOnRenderThread(holder: SurfaceHolder) {
            val gen = decodeGeneration.incrementAndGet()
            val isPreviewEngine = isPreviewSafe()
            runCatching {
                decodeExecutor.execute {
                    if (gen != decodeGeneration.get()) return@execute
                    val targetServiceClass = serviceClassName
                    if (!isPreviewEngine) {
                        SpatialWallpaperStorage.promoteStagedIfNewer(applicationContext, targetServiceClass)
                    }
                    val useStaged = isPreviewEngine &&
                            SpatialWallpaperStorage.hasStagedPreview(applicationContext, targetServiceClass)
                    val imageFile = if (useStaged) {
                        SpatialWallpaperStorage.getStagedImageFile(applicationContext, targetServiceClass)
                    } else {
                        SpatialWallpaperStorage.resolveActiveImageFile(applicationContext, targetServiceClass)
                    }
                    val fallbackMaxDim = if (isLowRamDevice) LOW_RAM_MAX_TEXTURE_EDGE else 1440
                    val bitmap = if (imageFile.exists() && imageFile.length() > 0L) {
                        decodeSampledBitmap(
                            file = imageFile,
                            maxDimension = fallbackMaxDim,
                            preferRgb565 = isLowRamDevice,
                        )
                    } else {
                        null
                    } ?: decodeFallbackSplashBitmap(fallbackMaxDim, preferRgb565 = isLowRamDevice)
                    try {
                        if (gen == decodeGeneration.get() && holder.surface?.isValid == true) {
                            LiveWallpaperStaticFallback.drawFallbackToCanvas(holder, bitmap)
                        }
                    } finally {
                        if (bitmap != null && !bitmap.isRecycled) {
                            runCatching { bitmap.recycle() }
                        }
                    }
                }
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
            val rawMaxTexEdge = programSnapshot.maxTextureSize.coerceAtLeast(512)
            val maxTexEdge = if (isLowRamDevice) minOf(rawMaxTexEdge, LOW_RAM_MAX_TEXTURE_EDGE) else rawMaxTexEdge
            val hadColorTexture = programSnapshot.hasColorTexture
            val prevImgStamp = lastLoadedImageStamp
            val prevDepthStamp = lastLoadedDepthStamp
            val prevImgPath = lastLoadedImagePath
            val isPreviewEngine = isPreviewSafe()
            val targetServiceClass = serviceClassName
            val gen = decodeGeneration.incrementAndGet()


            runCatching {
                decodeExecutor.execute {
                    if (gen != decodeGeneration.get()) return@execute


                    // On Samsung One UI / Xiaomi HyperOS, Non-Preview Engine may spin up BEFORE
                    // ActivityResult returns to MainActivity; promote staged files atomically if newer.
                    if (!isPreviewEngine) {
                        SpatialWallpaperStorage.promoteStagedIfNewer(applicationContext, targetServiceClass)
                    }


                    val useStaged = isPreviewEngine &&
                            SpatialWallpaperStorage.hasStagedPreview(applicationContext, targetServiceClass)
                    val imageFile = if (useStaged) {
                        SpatialWallpaperStorage.getStagedImageFile(applicationContext, targetServiceClass)
                    } else {
                        SpatialWallpaperStorage.resolveActiveImageFile(applicationContext, targetServiceClass)
                    }
                    val hasSourceFile = imageFile.exists() && imageFile.length() > 0L


                    if (!hasSourceFile) {
                        if (!force && hadColorTexture) {
                            renderHandler?.post {
                                if (gen != decodeGeneration.get()) return@post
                                texturesDirty = false
                                if (isVisibleEngine && eglSurface != EGL14.EGL_NO_SURFACE) {
                                    renderSingleFrame()
                                    scheduleNextFrameOnRenderThread()
                                }
                            }
                            return@execute
                        }
                        val fallbackBitmap = decodeFallbackSplashBitmap(
                            maxDimension = maxTexEdge,
                            preferRgb565 = isLowRamDevice,
                        ) ?: return@execute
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
                        SpatialWallpaperStorage.getStagedDepthFile(applicationContext, targetServiceClass)
                    } else {
                        SpatialWallpaperStorage.resolveActiveDepthFile(applicationContext, targetServiceClass)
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
                            if (gen != decodeGeneration.get()) return@post
                            texturesDirty = false
                            if (isVisibleEngine && eglSurface != EGL14.EGL_NO_SURFACE) {
                                renderSingleFrame()
                                scheduleNextFrameOnRenderThread()
                            }
                        }
                        return@execute
                    }


                    val colorBitmap = decodeSampledBitmap(
                        file = imageFile,
                        maxDimension = maxTexEdge,
                        preferRgb565 = isLowRamDevice,
                    ) ?: decodeFallbackSplashBitmap(
                        maxDimension = maxTexEdge,
                        preferRgb565 = isLowRamDevice,
                    ) ?: return@execute
                    if (gen != decodeGeneration.get()) {
                        runCatching { colorBitmap.recycle() }
                        return@execute
                    }
                    val depthBitmap = if (depthStamp > 0L) {
                        decodeSampledBitmap(
                            file = depthFile,
                            maxDimension = minOf(1024, maxTexEdge),
                            preferRgb565 = false,
                        )
                    } else {
                        null
                    }
                    if (gen != decodeGeneration.get()) {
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
            val nextPending = PendingDecodedBitmaps(
                gen = gen,
                color = colorBitmap,
                depth = depthBitmap,
                imgStamp = imgStamp,
                depthStamp = depthStamp,
                imgPath = imgPath,
            )
            // Store bitmaps in AtomicReference rather than capturing inside a Handler Runnable so
            // handler.removeCallbacksAndMessages(null) can never orphan ~20 MB of decoded bitmaps.
            pendingDecodedBitmaps.getAndSet(nextPending)?.recycleAll()


            if (gen != decodeGeneration.get()) {
                pendingDecodedBitmaps.getAndSet(null)?.recycleAll()
                return
            }


            val posted = renderHandler?.post {
                consumePendingDecodedBitmapsOnRenderThread()
            } ?: false


            if (!posted) {
                pendingDecodedBitmaps.getAndSet(null)?.recycleAll()
            }
        }


        private fun consumePendingDecodedBitmapsOnRenderThread() {
            val pending = pendingDecodedBitmaps.getAndSet(null) ?: return
            try {
                val program = glProgram
                if (pending.gen == decodeGeneration.get() &&
                    program != null &&
                    eglSurface != EGL14.EGL_NO_SURFACE
                ) {
                    program.uploadTextures(pending.color, pending.depth)
                    lastLoadedImageStamp = pending.imgStamp
                    lastLoadedDepthStamp = pending.depthStamp
                    lastLoadedImagePath = pending.imgPath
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
                pending.recycleAll()
            }
        }


        private fun decodeFallbackSplashBitmap(
            maxDimension: Int,
            preferRgb565: Boolean = false,
        ): Bitmap? {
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
                    inPreferredConfig = if (preferRgb565) Bitmap.Config.RGB_565 else Bitmap.Config.ARGB_8888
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


        private fun decodeSampledBitmap(
            file: File,
            maxDimension: Int,
            preferRgb565: Boolean = false,
        ): Bitmap? {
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
                    inPreferredConfig = if (preferRgb565) Bitmap.Config.RGB_565 else Bitmap.Config.ARGB_8888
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


    internal data class RotationVectorStep(
        val shouldUpdate: Boolean,
        val nextBasePitch: Float,
        val nextBaseRoll: Float,
        val tiltX: Float,
        val tiltY: Float,
    )


    internal data class AccelerometerStep(
        val filteredX: Float,
        val filteredY: Float,
        val exceededDeadzone: Boolean,
    )


    companion object {
        private const val TAG = "SpatialLiveWallpaper"
        const val ACTION_RELOAD_SPATIAL_WALLPAPER =
            "com.kuroanimelivewallpapers.app.action.RELOAD_SPATIAL_WALLPAPER"
        const val EXTRA_TARGET_SERVICE_CLASS = "extra_target_service_class"
        private const val MIN_FRAME_INTERVAL_NS = 32_000_000L // ~30 fps VSYNC-paced
        private const val MIN_FRAME_INTERVAL_POWER_SAVE_NS = 48_000_000L // ~20 fps in Battery Saver / thermal
        private const val SENSOR_SAMPLING_NORMAL_US = 33_333
        private const val SENSOR_SAMPLING_LOW_POWER_US = 50_000
        private const val SENSOR_MAX_REPORT_LATENCY_US = 100_000
        private const val WAKE_DELTA_THRESHOLD = 0.002f
        private const val SETTLED_EPSILON = 0.0015f
        private const val SURFACE_DESTROY_TIMEOUT_MS = 250L
        private const val SMOOTHING_ALPHA = SpatialDepthGlProgram.SMOOTHING_ALPHA
        internal const val ROTATION_DRIFT_DEADZONE_RAD = 0.008f
        internal const val ACCEL_LOW_PASS_ALPHA = 0.15f
        internal const val ACCEL_DEADZONE = 0.015f
        internal const val LOW_RAM_MAX_TEXTURE_EDGE = 1024


        internal fun computeRotationVectorStep(
            pitch: Float,
            roll: Float,
            basePitch: Float,
            baseRoll: Float,
        ): RotationVectorStep {
            val rawDeltaP = SpatialDepthGlProgram.normalizeAngleDelta(pitch - basePitch)
            val rawDeltaR = SpatialDepthGlProgram.normalizeAngleDelta(roll - baseRoll)
            if (abs(rawDeltaP) <= ROTATION_DRIFT_DEADZONE_RAD &&
                abs(rawDeltaR) <= ROTATION_DRIFT_DEADZONE_RAD
            ) {
                return RotationVectorStep(
                    shouldUpdate = false,
                    nextBasePitch = basePitch,
                    nextBaseRoll = baseRoll,
                    tiltX = 0f,
                    tiltY = 0f,
                )
            }
            val adaptedP = SpatialDepthGlProgram.normalizeAngleDelta(basePitch + rawDeltaP * 0.012f)
            val adaptedR = SpatialDepthGlProgram.normalizeAngleDelta(baseRoll + rawDeltaR * 0.012f)
            val deltaRoll = SpatialDepthGlProgram.normalizeAngleDelta(roll - adaptedR) *
                    SpatialDepthGlProgram.GYRO_SENSITIVITY
            val deltaPitch = SpatialDepthGlProgram.normalizeAngleDelta(pitch - adaptedP) *
                    SpatialDepthGlProgram.GYRO_SENSITIVITY
            return RotationVectorStep(
                shouldUpdate = true,
                nextBasePitch = adaptedP,
                nextBaseRoll = adaptedR,
                tiltX = deltaRoll.coerceIn(-1f, 1f),
                tiltY = deltaPitch.coerceIn(-1f, 1f),
            )
        }


        internal fun computeAccelerometerStep(
            rawTiltX: Float,
            rawTiltY: Float,
            prevFilteredX: Float,
            prevFilteredY: Float,
            initialized: Boolean,
            currentTargetX: Float,
            currentTargetY: Float,
        ): AccelerometerStep {
            val nextX = if (initialized) {
                prevFilteredX + (rawTiltX - prevFilteredX) * ACCEL_LOW_PASS_ALPHA
            } else {
                rawTiltX
            }
            val nextY = if (initialized) {
                prevFilteredY + (rawTiltY - prevFilteredY) * ACCEL_LOW_PASS_ALPHA
            } else {
                rawTiltY
            }
            val exceeded = abs(nextX - currentTargetX) > ACCEL_DEADZONE ||
                    abs(nextY - currentTargetY) > ACCEL_DEADZONE
            return AccelerometerStep(
                filteredX = nextX.coerceIn(-1f, 1f),
                filteredY = nextY.coerceIn(-1f, 1f),
                exceededDeadzone = exceeded,
            )
        }
    }
}
