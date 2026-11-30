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
import android.os.Handler
import android.os.HandlerThread
import android.os.PowerManager
import android.service.wallpaper.WallpaperService
import android.util.Log
import android.view.SurfaceHolder
import androidx.core.content.ContextCompat
import com.example.spatial.SpatialDepthGlProgram
import com.example.spatial.SpatialWallpaperStorage
import com.kuroanimelivewallpapers.app.R
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * OpenGL ES 2.0 3D Spatial Live Wallpaper Service driven by Gyroscope (`TYPE_ROTATION_VECTOR`
 * with automatic fallback to `TYPE_ACCELEROMETER`).
 *
 * Stability & Battery safety:
 * - Never calls `EGL14.eglTerminate` on `EGL_DEFAULT_DISPLAY` (process-wide shared display).
 * - Synchronously drains `releaseEglAndGl()` inside `onSurfaceDestroyed` via `CountDownLatch`
 *   before returning to SurfaceFlinger to avoid native EGL/GPU use-after-free crashes.
 * - Unregisters all `SensorManager` listeners and halts frame rendering immediately inside
 *   `onVisibilityChanged(false)` and `onSurfaceDestroyed`.
 * - Reloads updated local wallpaper / depth map textures instantaneously via broadcast or on resume.
 * - Reduces frame rate and pauses idle auto-breathing when Android Battery Saver is active.
 */
class SpatialLiveWallpaperService : WallpaperService() {

    override fun onCreateEngine(): Engine = SpatialGlEngine()

    inner class SpatialGlEngine : Engine(), SensorEventListener {
        private var renderThread: HandlerThread? = null
        private var renderHandler: Handler? = null

        private var eglDisplay: EGLDisplay = EGL14.EGL_NO_DISPLAY
        private var eglContext: EGLContext = EGL14.EGL_NO_CONTEXT
        private var eglSurface: EGLSurface = EGL14.EGL_NO_SURFACE
        private var glProgram: SpatialDepthGlProgram? = null

        private var sensorManager: SensorManager? = null
        private var activeSensor: Sensor? = null
        private var isSensorRegistered: Boolean = false
        private var powerManager: PowerManager? = null
        private var isReloadReceiverRegistered: Boolean = false

        @Volatile
        private var isVisibleEngine: Boolean = false

        @Volatile
        private var targetTiltX: Float = 0f

        @Volatile
        private var targetTiltY: Float = 0f

        @Volatile
        private var targetHomeOffsetX: Float = 0f

        private var smoothedTiltX: Float = 0f
        private var smoothedTiltY: Float = 0f
        private var smoothedHomeOffsetX: Float = 0f
        private val engineStartTimeNs: Long = System.nanoTime()
        private var lastLoadedImageStamp: Long = -1L
        private var lastLoadedDepthStamp: Long = -1L

        private val rotationMatrix = FloatArray(9)
        private val orientationAngles = FloatArray(3)
        private var baselinePitch: Float? = null
        private var baselineRoll: Float? = null

        private val reloadReceiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                if (intent?.action != ACTION_RELOAD_SPATIAL_WALLPAPER) return
                renderHandler?.post {
                    reloadTexturesIfNeeded(force = true)
                    if (isVisibleEngine && eglSurface != EGL14.EGL_NO_SURFACE) {
                        renderSingleFrame()
                    }
                }
            }
        }

        private val frameRunnable = object : Runnable {
            override fun run() {
                if (!isVisibleEngine || eglSurface == EGL14.EGL_NO_SURFACE) return
                val powerSave = powerManager?.isPowerSaveMode == true
                renderSingleFrame(powerSaveMode = powerSave)
                val interval = if (powerSave) FRAME_INTERVAL_POWER_SAVE_MS else FRAME_INTERVAL_MS
                renderHandler?.postDelayed(this, interval)
            }
        }

        override fun onCreate(surfaceHolder: SurfaceHolder?) {
            super.onCreate(surfaceHolder)
            sensorManager = getSystemService(Context.SENSOR_SERVICE) as? SensorManager
            powerManager = getSystemService(Context.POWER_SERVICE) as? PowerManager
            activeSensor = sensorManager?.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
                ?: sensorManager?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)

            val thread = HandlerThread("KuroSpatialGlEngine").apply { start() }
            renderThread = thread
            renderHandler = Handler(thread.looper)

            runCatching {
                ContextCompat.registerReceiver(
                    applicationContext,
                    reloadReceiver,
                    IntentFilter(ACTION_RELOAD_SPATIAL_WALLPAPER),
                    ContextCompat.RECEIVER_NOT_EXPORTED,
                )
                isReloadReceiverRegistered = true
            }
        }

        override fun onSurfaceCreated(holder: SurfaceHolder) {
            super.onSurfaceCreated(holder)
            renderHandler?.post {
                initEglAndGl(holder)
                reloadTexturesIfNeeded(force = true)
                renderSingleFrame(powerSaveMode = powerManager?.isPowerSaveMode == true)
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
                    reloadTexturesIfNeeded(force = !program.hasColorTexture)
                    renderSingleFrame(powerSaveMode = powerManager?.isPowerSaveMode == true)
                }
            }
        }

        override fun onVisibilityChanged(visible: Boolean) {
            super.onVisibilityChanged(visible)
            isVisibleEngine = visible
            if (visible) {
                baselinePitch = null
                baselineRoll = null
                registerSensor()
                renderHandler?.post {
                    reloadTexturesIfNeeded(force = false)
                    renderHandler?.removeCallbacks(frameRunnable)
                    renderHandler?.post(frameRunnable)
                }
            } else {
                unregisterSensor()
                renderHandler?.removeCallbacks(frameRunnable)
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
            targetHomeOffsetX = (xOffset - 0.5f) * SpatialDepthGlProgram.HOMESCREEN_OFFSET_WEIGHT
        }

        override fun onSurfaceDestroyed(holder: SurfaceHolder) {
            isVisibleEngine = false
            unregisterSensor()
            val handler = renderHandler
            if (handler != null) {
                handler.removeCallbacks(frameRunnable)
                val latch = CountDownLatch(1)
                val posted = handler.post {
                    try {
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
            unregisterSensor()
            if (isReloadReceiverRegistered) {
                runCatching { applicationContext.unregisterReceiver(reloadReceiver) }
                isReloadReceiverRegistered = false
            }
            val handler = renderHandler
            if (handler != null) {
                handler.removeCallbacksAndMessages(null)
                val latch = CountDownLatch(1)
                val posted = handler.post {
                    try {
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
            super.onDestroy()
        }

        override fun onSensorChanged(event: SensorEvent) {
            when (event.sensor.type) {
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
                    targetTiltX = deltaRoll.coerceIn(-1f, 1f)
                    targetTiltY = deltaPitch.coerceIn(-1f, 1f)
                }

                Sensor.TYPE_ACCELEROMETER -> {
                    val normX = (-event.values[0] / 9.81f * SpatialDepthGlProgram.GYRO_SENSITIVITY).coerceIn(-1f, 1f)
                    val normY = ((event.values[1] - 5.2f) / 9.81f * SpatialDepthGlProgram.GYRO_SENSITIVITY).coerceIn(-1f, 1f)
                    targetTiltX = normX
                    targetTiltY = normY
                }
            }
        }

        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

        private fun registerSensor() {
            if (isSensorRegistered) return
            val manager = sensorManager ?: return
            val sensor = activeSensor ?: return
            val delay = if (powerManager?.isPowerSaveMode == true) {
                SensorManager.SENSOR_DELAY_UI
            } else {
                SensorManager.SENSOR_DELAY_GAME
            }
            isSensorRegistered = runCatching {
                manager.registerListener(this, sensor, delay)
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

        private fun reloadTexturesIfNeeded(force: Boolean) {
            val program = glProgram ?: return
            val maxTexEdge = program.maxTextureSize
            val imageFile = SpatialWallpaperStorage.getActiveImageFile(applicationContext)
            val hasActiveFile = imageFile.exists() && imageFile.length() > 0L

            if (!hasActiveFile) {
                if (!force && program.hasColorTexture) return
                val fallbackBitmap = decodeFallbackSplashBitmap(maxTexEdge) ?: return
                try {
                    program.uploadTextures(fallbackBitmap, null)
                } finally {
                    runCatching { fallbackBitmap.recycle() }
                }
                return
            }

            val depthFile = SpatialWallpaperStorage.getActiveDepthFile(applicationContext)
            val imgStamp = imageFile.lastModified()
            val depthStamp = if (depthFile.exists() && depthFile.length() > 0L) depthFile.lastModified() else 0L

            if (!force && program.hasColorTexture && imgStamp == lastLoadedImageStamp && depthStamp == lastLoadedDepthStamp) {
                return
            }

            val colorBitmap = decodeSampledBitmap(imageFile, maxDimension = maxTexEdge)
                ?: decodeFallbackSplashBitmap(maxTexEdge)
                ?: return
            val depthBitmap = if (depthStamp > 0L) {
                decodeSampledBitmap(depthFile, maxDimension = minOf(1024, maxTexEdge))
            } else {
                null
            }
            try {
                program.uploadTextures(colorBitmap, depthBitmap)
                lastLoadedImageStamp = imgStamp
                lastLoadedDepthStamp = depthStamp
            } catch (err: Exception) {
                runCatching { Log.w(TAG, "Failed uploading spatial textures: ${err.message}") }
            } finally {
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

        private fun renderSingleFrame(powerSaveMode: Boolean = false) {
            val program = glProgram ?: return
            if (eglDisplay == EGL14.EGL_NO_DISPLAY || eglSurface == EGL14.EGL_NO_SURFACE) return
            if (!program.hasColorTexture) {
                reloadTexturesIfNeeded(force = true)
            }

            // Smooth low-pass interpolation (alpha = 0.14f) for jitter-free tilt & homescreen swipe
            smoothedTiltX += (targetTiltX - smoothedTiltX) * SMOOTHING_ALPHA
            smoothedTiltY += (targetTiltY - smoothedTiltY) * SMOOTHING_ALPHA
            smoothedHomeOffsetX += (targetHomeOffsetX - smoothedHomeOffsetX) * SMOOTHING_ALPHA
            if (abs(smoothedTiltX) < 0.0005f) smoothedTiltX = 0f
            if (abs(smoothedTiltY) < 0.0005f) smoothedTiltY = 0f
            if (abs(smoothedHomeOffsetX) < 0.0005f) smoothedHomeOffsetX = 0f

            // Subtle organic auto-breathing motion when device rests stationary (paused in Battery Saver)
            val breathingX: Float
            val breathingY: Float
            if (powerSaveMode) {
                breathingX = 0f
                breathingY = 0f
            } else {
                val elapsedSec = (System.nanoTime() - engineStartTimeNs) / 1_000_000_000.0
                breathingX = (sin(elapsedSec * 1.15) * SpatialDepthGlProgram.AUTO_BREATHING_AMPLITUDE).toFloat()
                breathingY = (cos(elapsedSec * 0.85) * SpatialDepthGlProgram.AUTO_BREATHING_AMPLITUDE * 0.78).toFloat()
            }

            val finalTiltX = (smoothedTiltX + smoothedHomeOffsetX + breathingX).coerceIn(-1f, 1f)
            val finalTiltY = (smoothedTiltY + breathingY).coerceIn(-1f, 1f)

            program.drawFrame(
                tiltX = finalTiltX,
                tiltY = finalTiltY,
                intensity = SpatialDepthGlProgram.DEPTH_MAP_INTENSITY,
                maxOffset = SpatialDepthGlProgram.PAN_MAX_OFFSET,
                zoom = SpatialDepthGlProgram.DEFAULT_ZOOM,
            )
            EGL14.eglSwapBuffers(eglDisplay, eglSurface)
        }

        private fun releaseEglAndGl() {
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
        private const val FRAME_INTERVAL_MS = 16L
        private const val FRAME_INTERVAL_POWER_SAVE_MS = 33L
        private const val SURFACE_DESTROY_TIMEOUT_MS = 600L
        private const val SMOOTHING_ALPHA = SpatialDepthGlProgram.SMOOTHING_ALPHA
    }
}
