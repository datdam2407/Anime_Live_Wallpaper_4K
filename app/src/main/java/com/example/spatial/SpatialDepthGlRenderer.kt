package com.example.spatial

import android.content.Context
import android.graphics.Bitmap
import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.opengl.GLUtils
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.concurrent.atomic.AtomicReference
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

/**
 * Persistent storage helper for the active 3D Spatial Live Wallpaper textures
 * (`active_spatial_image.jpg` and optional `active_spatial_depth.png`) in `context.filesDir`.
 */
object SpatialWallpaperStorage {
    private const val ACTIVE_IMAGE_NAME = "active_spatial_image.jpg"
    private const val ACTIVE_DEPTH_NAME = "active_spatial_depth.png"
    private const val STAGED_IMAGE_NAME = "staged_spatial_image.jpg"
    private const val STAGED_DEPTH_NAME = "staged_spatial_depth.png"
    private val SAFE_SUFFIX_REGEX = Regex("[^A-Za-z0-9_-]")

    private val storageLock = Any()

    internal fun serviceKeySuffix(serviceClassName: String?): String? {
        val raw = serviceClassName?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return raw.substringAfterLast('.').replace(SAFE_SUFFIX_REGEX, "_").takeIf { it.isNotEmpty() }
    }

    fun getActiveImageFile(context: Context, serviceClassName: String? = null): File {
        val suffix = serviceKeySuffix(serviceClassName)
        val fileName = if (suffix != null) "active_spatial_${suffix}_image.jpg" else ACTIVE_IMAGE_NAME
        return File(context.applicationContext.filesDir, fileName)
    }

    fun getActiveDepthFile(context: Context, serviceClassName: String? = null): File {
        val suffix = serviceKeySuffix(serviceClassName)
        val fileName = if (suffix != null) "active_spatial_${suffix}_depth.png" else ACTIVE_DEPTH_NAME
        return File(context.applicationContext.filesDir, fileName)
    }

    fun getStagedImageFile(context: Context, serviceClassName: String? = null): File {
        val suffix = serviceKeySuffix(serviceClassName)
        val fileName = if (suffix != null) "staged_spatial_${suffix}_image.jpg" else STAGED_IMAGE_NAME
        return File(context.applicationContext.filesDir, fileName)
    }

    fun getStagedDepthFile(context: Context, serviceClassName: String? = null): File {
        val suffix = serviceKeySuffix(serviceClassName)
        val fileName = if (suffix != null) "staged_spatial_${suffix}_depth.png" else STAGED_DEPTH_NAME
        return File(context.applicationContext.filesDir, fileName)
    }

    /**
     * Resolves the active texture pair for [serviceClassName], falling back to legacy unsuffixed
     * files for existing installations upgrading from single-slot storage.
     */
    fun resolveActiveImageFile(context: Context, serviceClassName: String? = null): File {
        val scoped = getActiveImageFile(context, serviceClassName)
        if (scoped.exists() && scoped.length() > 0L) return scoped
        if (serviceClassName != null) {
            val legacy = getActiveImageFile(context, null)
            if (legacy.exists() && legacy.length() > 0L) return legacy
        }
        return scoped
    }

    fun resolveActiveDepthFile(context: Context, serviceClassName: String? = null): File {
        val scopedImage = getActiveImageFile(context, serviceClassName)
        if (scopedImage.exists() && scopedImage.length() > 0L) {
            return getActiveDepthFile(context, serviceClassName)
        }
        if (serviceClassName != null) {
            val legacyImage = getActiveImageFile(context, null)
            if (legacyImage.exists() && legacyImage.length() > 0L) {
                return getActiveDepthFile(context, null)
            }
        }
        return getActiveDepthFile(context, serviceClassName)
    }

    fun hasStagedPreview(context: Context, serviceClassName: String? = null): Boolean {
        val stagedImage = getStagedImageFile(context, serviceClassName)
        return stagedImage.exists() && stagedImage.length() > 0L
    }

    fun clearActiveDepthFile(context: Context, serviceClassName: String? = null) {
        val depthFile = getActiveDepthFile(context, serviceClassName)
        if (depthFile.exists()) {
            runCatching { depthFile.delete() }
        }
    }

    fun clearStagedDepthFile(context: Context, serviceClassName: String? = null) {
        val stagedDepth = getStagedDepthFile(context, serviceClassName)
        if (stagedDepth.exists()) {
            runCatching { stagedDepth.delete() }
        }
    }

    /**
     * Atomically promotes staged files to active when a Non-Preview Engine starts on OEMs
     * (Samsung One UI / Xiaomi HyperOS) BEFORE `ActivityResult` returns to `MainActivity`.
     * Only promotes when the staged image exists and is newer than the current active image.
     */
    fun promoteStagedIfNewer(context: Context, serviceClassName: String? = null): Boolean = synchronized(storageLock) {
        val stagedImage = getStagedImageFile(context, serviceClassName)
        if (!stagedImage.exists() || stagedImage.length() <= 0L) return false
        val activeImage = getActiveImageFile(context, serviceClassName)
        val shouldPromote = !activeImage.exists() ||
                activeImage.length() <= 0L ||
                stagedImage.lastModified() >= activeImage.lastModified()
        if (!shouldPromote) return false
        commitStagedToActiveLocked(context, serviceClassName)
    }

    /**
     * Atomically promotes `staged_spatial_<suffix>_image.jpg` (and optional depth map) to
     * `active_spatial_<suffix>_*` ONLY after the user confirms "Set wallpaper" in the system Picker.
     */
    fun commitStagedToActive(context: Context, serviceClassName: String? = null): Boolean = synchronized(storageLock) {
        commitStagedToActiveLocked(context, serviceClassName)
    }

    private fun commitStagedToActiveLocked(context: Context, serviceClassName: String?): Boolean {
        val stagedImage = getStagedImageFile(context, serviceClassName)
        if (!stagedImage.exists() || stagedImage.length() <= 0L) {
            rollbackStagedLocked(context, serviceClassName)
            return false
        }
        val activeImage = getActiveImageFile(context, serviceClassName)
        val stagedDepth = getStagedDepthFile(context, serviceClassName)
        val activeDepth = getActiveDepthFile(context, serviceClassName)

        val imageCommitted = runCatching {
            if (!stagedImage.renameTo(activeImage)) {
                stagedImage.copyTo(activeImage, overwrite = true)
                stagedImage.delete()
            }
            activeImage.exists() && activeImage.length() > 0L
        }.getOrDefault(false)

        if (!imageCommitted) {
            return false
        }

        if (stagedDepth.exists() && stagedDepth.length() > 0L) {
            runCatching {
                if (!stagedDepth.renameTo(activeDepth)) {
                    stagedDepth.copyTo(activeDepth, overwrite = true)
                    stagedDepth.delete()
                }
            }.onFailure {
                clearActiveDepthFile(context, serviceClassName)
                clearStagedDepthFile(context, serviceClassName)
            }
        } else {
            clearActiveDepthFile(context, serviceClassName)
            clearStagedDepthFile(context, serviceClassName)
        }
        return true
    }

    /**
     * Deletes staged 3D preview textures when the user cancels out of the system Picker
     * so any currently running Home/Lock 3D wallpaper keeps its active textures untouched.
     */
    fun rollbackStaged(context: Context, serviceClassName: String? = null) = synchronized(storageLock) {
        rollbackStagedLocked(context, serviceClassName)
    }

    private fun rollbackStagedLocked(context: Context, serviceClassName: String?) {
        val stagedImage = getStagedImageFile(context, serviceClassName)
        if (stagedImage.exists()) {
            runCatching { stagedImage.delete() }
        }
        val stagedDepth = getStagedDepthFile(context, serviceClassName)
        if (stagedDepth.exists()) {
            runCatching { stagedDepth.delete() }
        }
    }
}

/**
 * OpenGL ES 2.0 Shader Program for Depth-Map UV Displacement & Gyroscope 3D Parallax.
 * Shared by both [SpatialDepthGlRenderer] (`GLSurfaceView` in `SpatialDetailScreen`) and
 * `SpatialLiveWallpaperService` (EGL14 WallpaperService).
 */
class SpatialDepthGlProgram {

    companion object {
        const val DEPTH_MAP_INTENSITY = 0.028f
        const val PAN_MAX_OFFSET = 0.032f
        const val DEFAULT_INTENSITY = DEPTH_MAP_INTENSITY
        const val DEFAULT_ZOOM = 1.08f
        const val MAX_UPLOAD_TEXTURE_EDGE = 2048
        const val GYRO_SENSITIVITY = 2.6f
        const val SMOOTHING_ALPHA = 0.14f
        const val AUTO_BREATHING_AMPLITUDE = 0.12f
        const val HOMESCREEN_OFFSET_WEIGHT = 0.6f

        /**
         * Normalizes an angular delta in radians into `[-π, +π]` so Euler roll/pitch readings
         * crossing `±π` never cause a sudden 3D parallax jump.
         */
        fun normalizeAngleDelta(deltaRad: Float): Float {
            val d = deltaRad.toDouble()
            return atan2(sin(d), cos(d)).toFloat()
        }

        private const val VERTEX_SHADER_SRC = """
            attribute vec2 aPosition;
            attribute vec2 aTexCoord;
            varying vec2 vTexCoord;
            void main() {
                gl_Position = vec4(aPosition, 0.0, 1.0);
                vTexCoord = aTexCoord;
            }
        """

        private const val FRAGMENT_SHADER_SRC = """
            precision mediump float;
            varying vec2 vTexCoord;
            uniform sampler2D uColorTex;
            uniform sampler2D uDepthTex;
            uniform float uHasDepthMap;
            uniform vec2 uTiltOffset;
            uniform vec2 uUvScale;
            uniform float uIntensity;
            uniform float uMaxOffset;
            uniform float uZoom;

            void main() {
                // Center-crop UV mapping scaled by uZoom (1.08) so 3D tilt & pan never reveal borders
                vec2 baseUv = ((vTexCoord - vec2(0.5)) * uUvScale) / uZoom + vec2(0.5);
                vec2 clampedBaseUv = clamp(baseUv, 0.002, 0.998);

                vec2 displacedUv;
                if (uHasDepthMap > 0.5) {
                    // Mode 1: Real Depth Map UV Displacement (crisp 0.028f intensity, zero tearing)
                    float depthValue = texture2D(uDepthTex, clampedBaseUv).r;
                    vec2 parallaxShift = uTiltOffset * (depthValue - 0.5) * uIntensity;
                    displacedUv = clamp(baseUv + parallaxShift, 0.002, 0.998);
                } else {
                    // Mode 2: Crisp 3D Perspective/Pan (0% pixel tearing, 100% original sharpness)
                    displacedUv = clamp(baseUv + uTiltOffset * uMaxOffset, 0.002, 0.998);
                }

                gl_FragColor = texture2D(uColorTex, displacedUv);
            }
        """

        // Full-screen triangle strip: (x, y, u, v)
        private val QUAD_VERTICES = floatArrayOf(
            -1f, -1f, 0f, 1f,
            1f, -1f, 1f, 1f,
            -1f, 1f, 0f, 0f,
            1f, 1f, 1f, 0f,
        )
    }

    private var programId: Int = 0
    private var aPositionLoc: Int = -1
    private var aTexCoordLoc: Int = -1
    private var uColorTexLoc: Int = -1
    private var uDepthTexLoc: Int = -1
    private var uHasDepthMapLoc: Int = -1
    private var uTiltLoc: Int = -1
    private var uUvScaleLoc: Int = -1
    private var uStrengthLoc: Int = -1
    private var uMaxOffsetLoc: Int = -1
    private var uZoomLoc: Int = -1

    private var colorTexId: Int = 0
    private var depthTexId: Int = 0
    private var hasDepthTexture: Boolean = false
    private var colorAspect: Float = 9f / 16f
    private var viewportWidth: Int = 1
    private var viewportHeight: Int = 1
    private var queriedMaxTextureSize: Int = MAX_UPLOAD_TEXTURE_EDGE

    val maxTextureSize: Int
        get() = minOf(MAX_UPLOAD_TEXTURE_EDGE, queriedMaxTextureSize.coerceAtLeast(1024))

    val hasColorTexture: Boolean
        get() = programId != 0 && colorTexId != 0

    private val vertexBuffer: FloatBuffer = ByteBuffer
        .allocateDirect(QUAD_VERTICES.size * 4)
        .order(ByteOrder.nativeOrder())
        .asFloatBuffer()
        .apply {
            put(QUAD_VERTICES)
            position(0)
        }

    /**
     * Resets cached GL integer handles to `0` after an EGLContext is lost/recreated WITHOUT
     * issuing `glDeleteTextures` / `glDeleteProgram` against stale IDs from the destroyed context.
     */
    fun resetHandlesAfterContextLoss() {
        programId = 0
        aPositionLoc = -1
        aTexCoordLoc = -1
        uColorTexLoc = -1
        uDepthTexLoc = -1
        uHasDepthMapLoc = -1
        uTiltLoc = -1
        uUvScaleLoc = -1
        uStrengthLoc = -1
        uMaxOffsetLoc = -1
        uZoomLoc = -1
        colorTexId = 0
        depthTexId = 0
        hasDepthTexture = false
    }

    fun initGl(): Boolean {
        // initGl() runs on a brand-new EGLContext (onSurfaceCreated); never delete stale handles
        // belonging to a previous destroyed context.
        resetHandlesAfterContextLoss()
        val maxTexBuf = IntArray(1)
        GLES20.glGetIntegerv(GLES20.GL_MAX_TEXTURE_SIZE, maxTexBuf, 0)
        if (maxTexBuf[0] > 0) {
            queriedMaxTextureSize = maxTexBuf[0]
        }

        val vs = compileShader(GLES20.GL_VERTEX_SHADER, VERTEX_SHADER_SRC)
        if (vs == 0) return false
        val fs = compileShader(GLES20.GL_FRAGMENT_SHADER, FRAGMENT_SHADER_SRC)
        if (fs == 0) {
            GLES20.glDeleteShader(vs)
            return false
        }
        val prog = GLES20.glCreateProgram()
        GLES20.glAttachShader(prog, vs)
        GLES20.glAttachShader(prog, fs)
        GLES20.glLinkProgram(prog)

        val linkStatus = IntArray(1)
        GLES20.glGetProgramiv(prog, GLES20.GL_LINK_STATUS, linkStatus, 0)
        GLES20.glDeleteShader(vs)
        GLES20.glDeleteShader(fs)
        if (linkStatus[0] == 0) {
            GLES20.glDeleteProgram(prog)
            return false
        }

        programId = prog
        aPositionLoc = GLES20.glGetAttribLocation(prog, "aPosition")
        aTexCoordLoc = GLES20.glGetAttribLocation(prog, "aTexCoord")
        uColorTexLoc = GLES20.glGetUniformLocation(prog, "uColorTex")
        uDepthTexLoc = GLES20.glGetUniformLocation(prog, "uDepthTex")
        uHasDepthMapLoc = GLES20.glGetUniformLocation(prog, "uHasDepthMap")
        uTiltLoc = GLES20.glGetUniformLocation(prog, "uTiltOffset")
        uUvScaleLoc = GLES20.glGetUniformLocation(prog, "uUvScale")
        uStrengthLoc = GLES20.glGetUniformLocation(prog, "uIntensity")
        uMaxOffsetLoc = GLES20.glGetUniformLocation(prog, "uMaxOffset")
        uZoomLoc = GLES20.glGetUniformLocation(prog, "uZoom")

        GLES20.glClearColor(0.03f, 0.03f, 0.05f, 1f)
        return true
    }

    fun setViewport(width: Int, height: Int) {
        viewportWidth = width.coerceAtLeast(1)
        viewportHeight = height.coerceAtLeast(1)
        GLES20.glViewport(0, 0, viewportWidth, viewportHeight)
    }

    fun uploadTextures(colorBitmap: Bitmap?, depthBitmap: Bitmap?) {
        val safeEdgeLimit = maxTextureSize
        if (colorBitmap != null && !colorBitmap.isRecycled && colorBitmap.width > 0 && colorBitmap.height > 0) {
            val uploadColor = prepareSafeGlBitmap(colorBitmap, safeEdgeLimit)
            try {
                if (colorTexId == 0) {
                    colorTexId = createTextureId()
                }
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, colorTexId)
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
                GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, uploadColor, 0)
                colorAspect = uploadColor.width.toFloat() / uploadColor.height.coerceAtLeast(1).toFloat()
            } finally {
                if (uploadColor !== colorBitmap && !uploadColor.isRecycled) {
                    uploadColor.recycle()
                }
            }
        }
        if (depthBitmap != null && !depthBitmap.isRecycled && depthBitmap.width > 0 && depthBitmap.height > 0) {
            val uploadDepth = prepareSafeGlBitmap(depthBitmap, minOf(1024, safeEdgeLimit))
            try {
                if (depthTexId == 0) {
                    depthTexId = createTextureId()
                }
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, depthTexId)
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
                GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, uploadDepth, 0)
                hasDepthTexture = true
            } finally {
                if (uploadDepth !== depthBitmap && !uploadDepth.isRecycled) {
                    uploadDepth.recycle()
                }
            }
        } else {
            if (depthTexId != 0) {
                GLES20.glDeleteTextures(1, intArrayOf(depthTexId), 0)
                depthTexId = 0
            }
            hasDepthTexture = false
        }
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)
    }

    fun drawFrame(
        tiltX: Float,
        tiltY: Float,
        intensity: Float = DEPTH_MAP_INTENSITY,
        maxOffset: Float = PAN_MAX_OFFSET,
        zoom: Float = DEFAULT_ZOOM,
    ) {
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
        if (programId == 0 || colorTexId == 0) return

        val viewAspect = viewportWidth.toFloat() / viewportHeight.coerceAtLeast(1).toFloat()
        val uvScaleX: Float
        val uvScaleY: Float
        if (viewAspect > colorAspect) {
            uvScaleX = 1f
            uvScaleY = (colorAspect / viewAspect).coerceIn(0.1f, 1f)
        } else {
            uvScaleX = (viewAspect / colorAspect).coerceIn(0.1f, 1f)
            uvScaleY = 1f
        }

        GLES20.glUseProgram(programId)

        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, colorTexId)
        GLES20.glUniform1i(uColorTexLoc, 0)

        GLES20.glActiveTexture(GLES20.GL_TEXTURE1)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, if (hasDepthTexture && depthTexId != 0) depthTexId else colorTexId)
        GLES20.glUniform1i(uDepthTexLoc, 1)

        GLES20.glUniform1f(uHasDepthMapLoc, if (hasDepthTexture) 1f else 0f)
        GLES20.glUniform2f(uTiltLoc, tiltX.coerceIn(-1f, 1f), tiltY.coerceIn(-1f, 1f))
        GLES20.glUniform2f(uUvScaleLoc, uvScaleX, uvScaleY)
        GLES20.glUniform1f(uStrengthLoc, intensity)
        GLES20.glUniform1f(uMaxOffsetLoc, maxOffset)
        GLES20.glUniform1f(uZoomLoc, zoom)

        vertexBuffer.position(0)
        GLES20.glEnableVertexAttribArray(aPositionLoc)
        GLES20.glVertexAttribPointer(aPositionLoc, 2, GLES20.GL_FLOAT, false, 16, vertexBuffer)

        vertexBuffer.position(2)
        GLES20.glEnableVertexAttribArray(aTexCoordLoc)
        GLES20.glVertexAttribPointer(aTexCoordLoc, 2, GLES20.GL_FLOAT, false, 16, vertexBuffer)

        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)

        GLES20.glDisableVertexAttribArray(aPositionLoc)
        GLES20.glDisableVertexAttribArray(aTexCoordLoc)
    }

    fun releaseGl() {
        val textures = intArrayOf(colorTexId, depthTexId).filter { it != 0 }.toIntArray()
        if (textures.isNotEmpty()) {
            GLES20.glDeleteTextures(textures.size, textures, 0)
        }
        colorTexId = 0
        depthTexId = 0
        hasDepthTexture = false
        if (programId != 0) {
            GLES20.glDeleteProgram(programId)
            programId = 0
        }
    }

    private fun prepareSafeGlBitmap(source: Bitmap, maxEdge: Int): Bitmap {
        val softwareSource = if (source.config != Bitmap.Config.ARGB_8888 && source.config != Bitmap.Config.RGB_565) {
            runCatching { source.copy(Bitmap.Config.ARGB_8888, false) }.getOrNull() ?: source
        } else {
            source
        }
        val longest = maxOf(softwareSource.width, softwareSource.height)
        if (longest <= maxEdge) return softwareSource

        val scale = maxEdge.toFloat() / longest.toFloat()
        val targetW = (softwareSource.width * scale).toInt().coerceAtLeast(1)
        val targetH = (softwareSource.height * scale).toInt().coerceAtLeast(1)
        val scaled = runCatching {
            Bitmap.createScaledBitmap(softwareSource, targetW, targetH, true)
        }.getOrNull()
        if (scaled != null) {
            if (softwareSource !== source && !softwareSource.isRecycled) {
                softwareSource.recycle()
            }
            return scaled
        }
        return softwareSource
    }

    private fun createTextureId(): Int {
        val ids = IntArray(1)
        GLES20.glGenTextures(1, ids, 0)
        val id = ids[0]
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, id)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        return id
    }

    private fun compileShader(type: Int, source: String): Int {
        val shader = GLES20.glCreateShader(type)
        GLES20.glShaderSource(shader, source)
        GLES20.glCompileShader(shader)
        val compiled = IntArray(1)
        GLES20.glGetShaderiv(shader, GLES20.GL_COMPILE_STATUS, compiled, 0)
        if (compiled[0] == 0) {
            GLES20.glDeleteShader(shader)
            return 0
        }
        return shader
    }
}

/**
 * `GLSurfaceView.Renderer` used by `SpatialDetailScreen` for interactive 3D Spatial preview.
 *
 * - Runs organic auto-breathing directly inside [onDrawFrame] so Compose executes 0 recompositions/sec.
 * - Clears pending [Bitmap] references immediately after uploading to GPU textures to avoid heap retention.
 * - Exposes [releaseGl] for explicit texture/program teardown on `AndroidView.onRelease`.
 */
class SpatialDepthGlRenderer(
    private val onSurfaceNeedsBitmaps: (() -> Unit)? = null,
) : GLSurfaceView.Renderer {

    private data class PendingBitmaps(
        val color: Bitmap,
        val recycleColorAfterUpload: Boolean,
        val depth: Bitmap?,
        val recycleDepthAfterUpload: Boolean,
    ) {
        fun recycleDetachedCopies() {
            if (recycleColorAfterUpload && !color.isRecycled) {
                runCatching { color.recycle() }
            }
            val depthBmp = depth
            if (recycleDepthAfterUpload && depthBmp != null && !depthBmp.isRecycled) {
                runCatching { depthBmp.recycle() }
            }
        }
    }

    private val glProgram = SpatialDepthGlProgram()
    private val pendingBitmapsRef = AtomicReference<PendingBitmaps?>(null)

    @Volatile
    private var sensorTiltX: Float = 0f

    @Volatile
    private var sensorTiltY: Float = 0f

    @Volatile
    private var dragTiltX: Float = 0f

    @Volatile
    private var dragTiltY: Float = 0f

    fun setBitmaps(
        color: Bitmap?,
        depth: Bitmap?,
        recycleColorAfterUpload: Boolean = false,
        recycleDepthAfterUpload: Boolean = false,
    ) {
        val next = if (color != null) {
            PendingBitmaps(
                color = color,
                recycleColorAfterUpload = recycleColorAfterUpload,
                depth = depth,
                recycleDepthAfterUpload = recycleDepthAfterUpload,
            )
        } else {
            if (recycleDepthAfterUpload && depth != null && !depth.isRecycled) {
                runCatching { depth.recycle() }
            }
            null
        }
        pendingBitmapsRef.getAndSet(next)?.recycleDetachedCopies()
    }

    fun clearPendingBitmaps() {
        pendingBitmapsRef.getAndSet(null)?.recycleDetachedCopies()
    }

    fun updateSensorTilt(x: Float, y: Float) {
        sensorTiltX = x.coerceIn(-1f, 1f)
        sensorTiltY = y.coerceIn(-1f, 1f)
    }

    fun updateDragTilt(x: Float, y: Float) {
        dragTiltX = x.coerceIn(-1f, 1f)
        dragTiltY = y.coerceIn(-1f, 1f)
    }

    fun updateTilt(x: Float, y: Float) {
        sensorTiltX = x.coerceIn(-1f, 1f)
        sensorTiltY = y.coerceIn(-1f, 1f)
        dragTiltX = 0f
        dragTiltY = 0f
    }

    fun releaseGl() {
        clearPendingBitmaps()
        glProgram.releaseGl()
    }

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        glProgram.initGl()
        if (pendingBitmapsRef.get() == null) {
            onSurfaceNeedsBitmaps?.invoke()
        }
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        glProgram.setViewport(width, height)
    }

    override fun onDrawFrame(gl: GL10?) {
        val pending = pendingBitmapsRef.getAndSet(null)
        if (pending != null) {
            try {
                glProgram.uploadTextures(pending.color, pending.depth)
            } finally {
                pending.recycleDetachedCopies()
            }
        }
        val finalTiltX = (sensorTiltX + dragTiltX).coerceIn(-1f, 1f)
        val finalTiltY = (sensorTiltY + dragTiltY).coerceIn(-1f, 1f)
        glProgram.drawFrame(tiltX = finalTiltX, tiltY = finalTiltY)
    }
}