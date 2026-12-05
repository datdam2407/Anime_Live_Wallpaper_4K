package com.example.util

import android.app.ActivityManager
import android.app.WallpaperManager
import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.ColorSpace
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.media.ExifInterface
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.DisplayMetrics
import android.util.Log
import android.view.WindowManager
import coil.annotation.ExperimentalCoilApi
import coil.imageLoader
import com.example.core.util.UserFacingErrorMapper
import com.example.data.remote.NetworkModule
import com.example.domain.model.WallpaperScaleMode
import com.example.domain.model.WallpaperTarget
import com.kuroanimelivewallpapers.app.BuildConfig
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.OutputStream
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicInteger
import okhttp3.OkHttpClient
import okhttp3.Request
import kotlin.coroutines.resume
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Full-Native-Resolution, True-to-Original Static Wallpaper Applier for mobile screens:
 * 1. Downloads the FULL native artwork URL into `cacheDir/apply_wallpaper_cache` via OkHttp with
 *    real-time download progress (reusing verified cached files instantaneously on re-apply).
 *    Never silently downgrades to a low-res thumbnail when an original full-res URL is present.
 * 2. Decodes at 1:1 native pixel resolution (`ARGB_8888`, up to OOM-safe 4096px ceiling) so
 *    2K/4K artworks retain maximum sharpness even under Android 11+ launcher wallpaper zoom.
 * 3. Accounts for Android launcher parallax vs. exact physical display bounds (`WindowMetrics` /
 *    `DisplayMetrics`) by calling `suggestDesiredDimensions(screenWidth, screenHeight)` and passing
 *    an exact native-coordinate `visibleCropHint` to `WallpaperManager.setBitmap(...)` — matching
 *    the Detail screen preview without unexpected edge cut-offs or double-resampling blur.
 */
class BitmapCropper(
    private val context: Context,
    private val okHttpClient: OkHttpClient = NetworkModule.mediaOkHttpClient,
) {
    private val applyCacheDir: File by lazy {
        File(context.cacheDir, APPLY_CACHE_DIR_NAME).apply { mkdirs() }
    }

    private val applyHttpClient: OkHttpClient by lazy {
        okHttpClient.newBuilder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(20, TimeUnit.SECONDS)
            .callTimeout(45, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()
    }

    suspend fun setStaticWallpaper(
        imageUrl: String,
        target: WallpaperTarget,
        fallbackThumbnailUrl: String? = null,
        scaleMode: WallpaperScaleMode = WallpaperScaleMode.CENTER_CROP,
        colorMatrixValues: FloatArray? = null,
        onProgress: (percent: Int, statusLabel: String) -> Unit = { _, _ -> },
    ): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            val fullResUrl = imageUrl.trim().ifEmpty { fallbackThumbnailUrl?.trim().orEmpty() }
            if (fullResUrl.isEmpty()) {
                return@withContext Result.failure(IOException("Missing full-resolution wallpaper URL."))
            }

            onProgress(4, "Connecting to wallpaper server…")
            val localFile = downloadFullResolutionWithRetry(
                url = fullResUrl,
                onDownloadPercent = { dlPercent ->
                    val mapped = (5 + (dlPercent * 0.65f).roundToInt()).coerceIn(5, 70)
                    onProgress(mapped, "Downloading full-res artwork… $dlPercent%")
                },
            )

            onProgress(76, "Decoding full native resolution…")
            val (screenWidth, screenHeight) = getRealScreenSize()
            val decodedBitmap = decodeFullResolutionBitmapFromFile(localFile) ?: run {
                runCatching { localFile.delete() }
                return@withContext Result.failure(
                    IllegalStateException("Could not decode downloaded wallpaper image. Please try again."),
                )
            }

            val hasColorMatrix = colorMatrixValues != null && colorMatrixValues.size >= 20
            val finalBitmap = if (hasColorMatrix && scaleMode == WallpaperScaleMode.CENTER_CROP) {
                // Fuse CENTER_CROP + ColorMatrix into a single display-sized pass instead of
                // allocating a full-res 4K intermediate bitmap first.
                onProgress(80, "Cropping & applying color filter…")
                try {
                    val fused = renderPortraitBitmap(
                        source = decodedBitmap,
                        targetWidth = screenWidth,
                        targetHeight = screenHeight,
                        matrixValues = colorMatrixValues,
                    )
                    if (fused !== decodedBitmap && !decodedBitmap.isRecycled) {
                        decodedBitmap.recycle()
                    }
                    fused
                } catch (t: Throwable) {
                    if (!decodedBitmap.isRecycled) decodedBitmap.recycle()
                    throw t
                }
            } else if (hasColorMatrix) {
                onProgress(80, "Applying color filter & brightness…")
                try {
                    val filtered = applyColorMatrixToBitmap(decodedBitmap, colorMatrixValues!!)
                    if (filtered !== decodedBitmap && !decodedBitmap.isRecycled) {
                        decodedBitmap.recycle()
                    }
                    filtered
                } catch (t: Throwable) {
                    if (!decodedBitmap.isRecycled) decodedBitmap.recycle()
                    throw t
                }
            } else {
                decodedBitmap
            }

            applyDecodedBitmap(
                decodedBitmap = finalBitmap,
                screenWidth = screenWidth,
                screenHeight = screenHeight,
                target = target,
                scaleMode = scaleMode,
                onProgress = onProgress,
            )
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (oom: OutOfMemoryError) {
            Result.failure(IOException("Not enough memory to process this high-resolution wallpaper.", oom))
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Renders an image with an active [colorMatrixValues] into a local JPEG cache file so the
     * Android System Wallpaper Chooser (`ACTION_ATTACH_DATA`) preserves SetupScreen filters/brightness.
     */
    suspend fun renderFilteredWallpaperToFile(
        imageUrl: String,
        fallbackThumbnailUrl: String? = null,
        colorMatrixValues: FloatArray,
        destinationFile: File,
    ): Result<File> = withContext(Dispatchers.IO) {
        try {
            val fullResUrl = imageUrl.trim().ifEmpty { fallbackThumbnailUrl?.trim().orEmpty() }
            if (fullResUrl.isEmpty()) {
                return@withContext Result.failure(IOException("Missing full-resolution wallpaper URL."))
            }
            val localFile = downloadFullResolutionWithRetry(url = fullResUrl, onDownloadPercent = {})
            val decoded = decodeFullResolutionBitmapFromFile(localFile)
                ?: return@withContext Result.failure(IllegalStateException("Could not decode wallpaper image."))
            var filtered: Bitmap? = null
            try {
                filtered = applyColorMatrixToBitmap(decoded, colorMatrixValues)
                destinationFile.parentFile?.mkdirs()
                FileOutputStream(destinationFile).use { out ->
                    if (!filtered.compress(Bitmap.CompressFormat.JPEG, 96, out)) {
                        error("Failed to encode filtered wallpaper.")
                    }
                    out.flush()
                }
                Result.success(destinationFile)
            } finally {
                if (filtered != null && filtered !== decoded && !filtered.isRecycled) {
                    filtered.recycle()
                }
                if (!decoded.isRecycled) {
                    decoded.recycle()
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (oom: OutOfMemoryError) {
            Result.failure(IOException("Not enough memory to render wallpaper filter.", oom))
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Applies a Double Wallpaper pair:
     * 1. Downloads [lockImageUrl] and [homeImageUrl] in parallel on [Dispatchers.IO].
     * 2. Decodes both at native resolution with EXIF orientation via [ImageDecoder] (Android 9+).
     * 3. Computes independent screen-aspect `visibleCropHint` rects for Lockscreen & Homescreen.
     * 4. Applies sequentially: `WallpaperManager.FLAG_LOCK` for lockBitmap, then
     *    `WallpaperManager.FLAG_SYSTEM` for homeBitmap, recycling both bitmaps in `finally`.
     */
    suspend fun setDoubleWallpaper(
        lockImageUrl: String,
        homeImageUrl: String,
        onProgress: (percent: Int, statusLabel: String) -> Unit = { _, _ -> },
    ): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            val cleanLockUrl = lockImageUrl.trim()
            val cleanHomeUrl = homeImageUrl.trim()
            if (cleanLockUrl.isEmpty() || cleanHomeUrl.isEmpty()) {
                return@withContext Result.failure(
                    IOException("Missing Lockscreen or Homescreen full-resolution wallpaper URL."),
                )
            }

            onProgress(4, "Downloading Double Wallpaper pair…")
            val lockDl = AtomicInteger(0)
            val homeDl = AtomicInteger(0)
            val (lockFile, homeFile) = coroutineScope {
                val lockDeferred = async {
                    downloadFullResolutionWithRetry(
                        url = cleanLockUrl,
                        onDownloadPercent = { pct ->
                            lockDl.set(pct)
                            val combined = ((pct + homeDl.get()) / 2f * 0.60f + 5f).roundToInt().coerceIn(5, 65)
                            onProgress(combined, "Downloading Lock & Home artworks…")
                        },
                    )
                }
                val homeDeferred = async {
                    downloadFullResolutionWithRetry(
                        url = cleanHomeUrl,
                        onDownloadPercent = { pct ->
                            homeDl.set(pct)
                            val combined = ((lockDl.get() + pct) / 2f * 0.60f + 5f).roundToInt().coerceIn(5, 65)
                            onProgress(combined, "Downloading Lock & Home artworks…")
                        },
                    )
                }
                lockDeferred.await() to homeDeferred.await()
            }

            // Verify both downloaded files are valid images BEFORE touching WallpaperManager
            // so a corrupt/incomplete home image never leaves Lockscreen half-applied.
            if (!hasValidImageBounds(lockFile)) {
                runCatching { lockFile.delete() }
                return@withContext Result.failure(
                    IllegalStateException("Could not decode Lockscreen wallpaper image. Please try again."),
                )
            }
            if (!hasValidImageBounds(homeFile)) {
                runCatching { homeFile.delete() }
                return@withContext Result.failure(
                    IllegalStateException("Could not decode Homescreen wallpaper image. Please try again."),
                )
            }

            val (screenWidth, screenHeight) = getRealScreenSize()

            // Step 1: Decode, apply, and immediately recycle Lockscreen bitmap before decoding Homescreen
            // to cut peak native heap usage in half on 2K/4K artworks.
            onProgress(72, "Applying Lockscreen wallpaper…")
            val lockBitmap = decodeFullResolutionBitmapFromFile(lockFile) ?: run {
                runCatching { lockFile.delete() }
                return@withContext Result.failure(
                    IllegalStateException("Could not decode Lockscreen wallpaper image. Please try again."),
                )
            }
            try {
                val lockCrop = computeVisibleCropHint(
                    srcWidth = lockBitmap.width,
                    srcHeight = lockBitmap.height,
                    screenWidth = screenWidth,
                    screenHeight = screenHeight,
                )
                applyBitmapToWallpaperManager(
                    bitmap = lockBitmap,
                    target = WallpaperTarget.LOCK,
                    screenWidth = screenWidth,
                    screenHeight = screenHeight,
                    visibleCropHint = lockCrop,
                )
            } finally {
                if (!lockBitmap.isRecycled) lockBitmap.recycle()
            }

            // Step 2: Decode, apply, and immediately recycle Homescreen bitmap.
            onProgress(88, "Applying Homescreen wallpaper…")
            val homeBitmap = decodeFullResolutionBitmapFromFile(homeFile) ?: run {
                runCatching { homeFile.delete() }
                return@withContext Result.failure(
                    IllegalStateException("Could not decode Homescreen wallpaper image. Please try again."),
                )
            }
            try {
                val homeCrop = computeVisibleCropHint(
                    srcWidth = homeBitmap.width,
                    srcHeight = homeBitmap.height,
                    screenWidth = screenWidth,
                    screenHeight = screenHeight,
                )
                applyBitmapToWallpaperManager(
                    bitmap = homeBitmap,
                    target = WallpaperTarget.HOME,
                    screenWidth = screenWidth,
                    screenHeight = screenHeight,
                    visibleCropHint = homeCrop,
                )
            } finally {
                if (!homeBitmap.isRecycled) homeBitmap.recycle()
            }

            onProgress(100, "Double Wallpaper applied!")
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (oom: OutOfMemoryError) {
            Result.failure(IOException("Not enough memory to apply Double Wallpaper.", oom))
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Downloads both Lockscreen & Homescreen images from a Double Wallpaper pair into the Android
     * Gallery (`Pictures/KuroWall`) via scoped MediaStore (zero broad storage permissions).
     */
    suspend fun downloadDoubleWallpaperPairToGallery(
        lockImageUrl: String,
        homeImageUrl: String,
        pairId: String,
        onProgress: (percent: Int, statusLabel: String) -> Unit = { _, _ -> },
    ): Result<Pair<Uri, Uri>> = withContext(Dispatchers.IO) {
        try {
            val lockUri = downloadFilteredWallpaperToGallery(
                imageUrl = lockImageUrl,
                wallpaperId = "${pairId}_lock",
                cropToPortrait = false,
                onProgress = { pct, _ ->
                    val mapped = (pct * 0.5f).roundToInt().coerceIn(2, 50)
                    onProgress(mapped, "Saving Lockscreen wallpaper…")
                },
            ).getOrThrow()

            val homeUri = downloadFilteredWallpaperToGallery(
                imageUrl = homeImageUrl,
                wallpaperId = "${pairId}_home",
                cropToPortrait = false,
                onProgress = { pct, _ ->
                    val mapped = (50 + pct * 0.5f).roundToInt().coerceIn(50, 100)
                    onProgress(mapped, "Saving Homescreen wallpaper…")
                },
            ).getOrThrow()

            Result.success(lockUri to homeUri)
        } catch (e: CancellationException) {
            throw e
        } catch (oom: OutOfMemoryError) {
            Result.failure(IOException("Not enough memory to save Double Wallpaper pair.", oom))
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Downloads full native-resolution artwork, optionally crops to the device's exact Portrait
     * screen resolution when [cropToPortrait] is true, applies any active [colorMatrixValues]
     * (filter + brightness), and inserts the result into Android Gallery via scoped MediaStore
     * (zero broad storage permissions required).
     */
    suspend fun downloadFilteredWallpaperToGallery(
        imageUrl: String,
        wallpaperId: String,
        fallbackThumbnailUrl: String? = null,
        colorMatrixValues: FloatArray? = null,
        cropToPortrait: Boolean = false,
        onProgress: (percent: Int, statusLabel: String) -> Unit = { _, _ -> },
    ): Result<Uri> = withContext(Dispatchers.IO) {
        try {
            val fullResUrl = imageUrl.trim().ifEmpty { fallbackThumbnailUrl?.trim().orEmpty() }
            if (fullResUrl.isEmpty()) {
                return@withContext Result.failure(IOException("Missing full-resolution wallpaper URL."))
            }

            onProgress(6, "Downloading full-res artwork…")
            val localFile = downloadFullResolutionWithRetry(
                url = fullResUrl,
                onDownloadPercent = { dlPercent ->
                    val mapped = (6 + (dlPercent * 0.64f).roundToInt()).coerceIn(6, 70)
                    onProgress(mapped, "Downloading artwork… $dlPercent%")
                },
            )

            val hasColorMatrix = colorMatrixValues != null && colorMatrixValues.size >= 20
            val safeId = wallpaperId
                .replace(Regex("[^A-Za-z0-9._-]"), "_")
                .trim('_')
                .take(64)
                .ifEmpty { "wallpaper" }
            val modeSuffix = if (cropToPortrait) "portrait" else "original"

            // Zero-RAM lossless fast-path when saving the original unfiltered file directly to Gallery
            if (!cropToPortrait && !hasColorMatrix) {
                onProgress(86, "Saving original file to Gallery…")
                val (detectedMime, detectedExt) = detectImageMimeAndExtension(localFile, fullResUrl)
                val fileName = "KuroWall_${safeId}_${modeSuffix}_${System.currentTimeMillis()}.$detectedExt"
                val uri = saveImageToGallery(
                    fileName = fileName,
                    mimeType = detectedMime,
                ) { outputStream ->
                    localFile.inputStream().use { inputStream ->
                        inputStream.copyTo(outputStream)
                    }
                }
                onProgress(100, "Saved to Gallery!")
                return@withContext Result.success(uri)
            }

            onProgress(78, "Decoding full native resolution…")
            val decodedBitmap = decodeFullResolutionBitmapFromFile(
                file = localFile,
                forOriginalGalleryExport = !cropToPortrait,
            ) ?: run {
                runCatching { localFile.delete() }
                return@withContext Result.failure(
                    IllegalStateException("Could not decode downloaded wallpaper image."),
                )
            }

            var outputBitmap: Bitmap = decodedBitmap
            try {
                if (cropToPortrait) {
                    val (screenW, screenH) = getRealScreenSize()
                    onProgress(85, "Cropping to Portrait (${screenW}x${screenH})…")
                    outputBitmap = renderPortraitBitmap(
                        source = decodedBitmap,
                        targetWidth = screenW,
                        targetHeight = screenH,
                        matrixValues = if (hasColorMatrix) colorMatrixValues else null,
                    )
                } else if (hasColorMatrix) {
                    onProgress(85, "Rendering filter & brightness…")
                    outputBitmap = applyColorMatrixToBitmap(decodedBitmap, colorMatrixValues!!)
                }

                onProgress(92, "Saving wallpaper to Gallery…")
                val fileName = "KuroWall_${safeId}_${modeSuffix}_${System.currentTimeMillis()}.jpg"
                val uri = saveImageToGallery(
                    fileName = fileName,
                    mimeType = "image/jpeg",
                ) { outputStream ->
                    val ok = outputBitmap.compress(Bitmap.CompressFormat.JPEG, 96, outputStream)
                    if (!ok) error("Failed to encode wallpaper image.")
                }
                onProgress(100, "Saved to Gallery!")
                Result.success(uri)
            } finally {
                if (outputBitmap !== decodedBitmap && !outputBitmap.isRecycled) {
                    outputBitmap.recycle()
                }
                if (!decodedBitmap.isRecycled) {
                    decodedBitmap.recycle()
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (oom: OutOfMemoryError) {
            Result.failure(IOException("Not enough memory to process this wallpaper for Gallery.", oom))
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private suspend fun saveImageToGallery(
        fileName: String,
        mimeType: String,
        writeContent: (OutputStream) -> Unit,
    ): Uri {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val collection = MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            val resolver = context.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
                put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
                put(MediaStore.MediaColumns.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/KuroWall")
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val uri = resolver.insert(collection, values)
                ?: error("Could not create Gallery entry.")
            try {
                resolver.openOutputStream(uri)?.use { outputStream ->
                    writeContent(outputStream)
                    outputStream.flush()
                } ?: error("Failed to open Gallery output stream.")

                values.clear()
                values.put(MediaStore.MediaColumns.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
                return uri
            } catch (e: CancellationException) {
                resolver.delete(uri, null, null)
                throw e
            } catch (t: Throwable) {
                resolver.delete(uri, null, null)
                throw t
            }
        } else {
            return saveLegacyImageToPublicGallery(
                dirType = Environment.DIRECTORY_PICTURES,
                fileName = fileName,
                mimeType = mimeType,
                writeContent = writeContent,
            )
        }
    }

    internal suspend fun saveLegacyImageToPublicGallery(
        dirType: String,
        fileName: String,
        mimeType: String,
        writeContent: (OutputStream) -> Unit,
    ): Uri {
        @Suppress("DEPRECATION")
        val publicDir = Environment.getExternalStoragePublicDirectory(dirType)
        val kuroDir = File(publicDir, "KuroWall").apply { mkdirs() }
        if (!kuroDir.exists() && !kuroDir.mkdirs()) {
            throw IOException("Could not create Gallery directory: ${kuroDir.absolutePath}")
        }
        val outFile = File(kuroDir, fileName)
        try {
            FileOutputStream(outFile).use { outputStream ->
                writeContent(outputStream)
                outputStream.flush()
            }
        } catch (e: CancellationException) {
            runCatching { outFile.delete() }
            throw e
        } catch (t: Throwable) {
            runCatching { outFile.delete() }
            throw t
        }

        val scannedUri = withTimeoutOrNull(3_000L) {
            suspendCancellableCoroutine<Uri?> { continuation ->
                MediaScannerConnection.scanFile(
                    context,
                    arrayOf(outFile.absolutePath),
                    arrayOf(mimeType),
                ) { _, uri ->
                    if (continuation.isActive) {
                        continuation.resume(uri)
                    }
                }
            }
        }
        return scannedUri ?: Uri.fromFile(outFile)
    }

    private fun detectImageMimeAndExtension(file: File, sourceUrl: String): Pair<String, String> {
        val header = ByteArray(12)
        val read = runCatching {
            file.inputStream().use { it.read(header) }
        }.getOrDefault(0)
        if (read >= 12 &&
            header[0] == 'R'.code.toByte() && header[1] == 'I'.code.toByte() &&
            header[2] == 'F'.code.toByte() && header[3] == 'F'.code.toByte() &&
            header[8] == 'W'.code.toByte() && header[9] == 'E'.code.toByte() &&
            header[10] == 'B'.code.toByte() && header[11] == 'P'.code.toByte()
        ) {
            return "image/webp" to "webp"
        }
        if (read >= 4 &&
            header[0] == 0x89.toByte() && header[1] == 'P'.code.toByte() &&
            header[2] == 'N'.code.toByte() && header[3] == 'G'.code.toByte()
        ) {
            return "image/png" to "png"
        }
        val lower = sourceUrl.lowercase()
        return when {
            lower.contains(".png") -> "image/png" to "png"
            lower.contains(".webp") -> "image/webp" to "webp"
            else -> "image/jpeg" to "jpg"
        }
    }

    private fun renderPortraitBitmap(
        source: Bitmap,
        targetWidth: Int,
        targetHeight: Int,
        matrixValues: FloatArray?,
    ): Bitmap {
        val (swSource, allocatedTemp) = ensureSoftwareBitmap(source)
        try {
            val cropRect = computeVisibleCropHint(
                srcWidth = swSource.width,
                srcHeight = swSource.height,
                screenWidth = targetWidth,
                screenHeight = targetHeight,
            )
            val outW = targetWidth.coerceIn(1, MAX_NATIVE_DECODE_EDGE_PX)
            val outH = targetHeight.coerceIn(1, MAX_NATIVE_DECODE_EDGE_PX)
            val output = createBitmapOomSafe(outW, outH, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(output)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG).apply {
                if (matrixValues != null && matrixValues.size >= 20) {
                    colorFilter = ColorMatrixColorFilter(ColorMatrix(matrixValues))
                }
            }
            canvas.drawBitmap(swSource, cropRect, Rect(0, 0, output.width, output.height), paint)
            return output
        } finally {
            if (allocatedTemp && !swSource.isRecycled) {
                swSource.recycle()
            }
        }
    }

    private fun applyColorMatrixToBitmap(source: Bitmap, matrixValues: FloatArray): Bitmap {
        val (swSource, allocatedTemp) = ensureSoftwareBitmap(source)
        try {
            val output = createBitmapOomSafe(swSource.width, swSource.height, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(output)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
                colorFilter = ColorMatrixColorFilter(ColorMatrix(matrixValues))
            }
            canvas.drawBitmap(
                swSource,
                Rect(0, 0, swSource.width, swSource.height),
                Rect(0, 0, output.width, output.height),
                paint,
            )
            return output
        } finally {
            if (allocatedTemp && !swSource.isRecycled) {
                swSource.recycle()
            }
        }
    }

    private fun applyDecodedBitmap(
        decodedBitmap: Bitmap,
        screenWidth: Int,
        screenHeight: Int,
        target: WallpaperTarget,
        scaleMode: WallpaperScaleMode,
        onProgress: (percent: Int, statusLabel: String) -> Unit,
    ) {
        var workingBitmap: Bitmap? = null
        try {
            val cropHint: Rect
            val bitmapToApply: Bitmap
            when (scaleMode) {
                WallpaperScaleMode.CENTER_CROP -> {
                    // Preserve 100% of native full-resolution pixels & pass the uncropped source
                    // with an exact centered screen-aspect visibleCropHint. This prevents both
                    // bilinear downscale blur AND aggressive launcher parallax cut-offs.
                    onProgress(84, "Matching exact screen framing…")
                    cropHint = computeVisibleCropHint(
                        srcWidth = decodedBitmap.width,
                        srcHeight = decodedBitmap.height,
                        screenWidth = screenWidth,
                        screenHeight = screenHeight,
                    )
                    bitmapToApply = decodedBitmap
                }

                WallpaperScaleMode.FIT_ORIGINAL -> {
                    // Preserve 100% of the original composition with zero cropped edges onto a
                    // native-resolution canvas matching the exact physical display aspect ratio.
                    onProgress(84, "Fitting full artwork to screen…")
                    val fitted = buildFitOriginalBitmap(
                        source = decodedBitmap,
                        screenWidth = screenWidth,
                        screenHeight = screenHeight,
                        maxEdgePx = resolveMaxDecodeEdgePx(forOriginalGalleryExport = false),
                    )
                    workingBitmap = fitted
                    bitmapToApply = fitted
                    cropHint = Rect(0, 0, fitted.width, fitted.height)
                }
            }

            onProgress(90, "Applying native wallpaper to ${target.label}…")
            applyBitmapToWallpaperManager(
                bitmap = bitmapToApply,
                target = target,
                screenWidth = screenWidth,
                screenHeight = screenHeight,
                visibleCropHint = cropHint,
            )
            onProgress(100, "Wallpaper applied!")
        } finally {
            if (workingBitmap != null && workingBitmap !== decodedBitmap && !workingBitmap.isRecycled) {
                workingBitmap.recycle()
            }
            if (!decodedBitmap.isRecycled) {
                decodedBitmap.recycle()
            }
        }
    }

    private suspend fun downloadFullResolutionWithRetry(
        url: String,
        onDownloadPercent: (Int) -> Unit,
    ): File {
        var lastError: Exception? = null
        repeat(2) { attempt ->
            try {
                return downloadToCache(url = url, onDownloadPercent = onDownloadPercent)
            } catch (e: CancellationException) {
                throw e
            } catch (err: Exception) {
                lastError = err
                if (BuildConfig.DEBUG) {
                    runCatching {
                        Log.w(TAG, "Full-res download attempt ${attempt + 1} failed ($url): ${err.message}", err)
                    }
                }
                if (attempt == 0) {
                    delay(300L)
                }
            }
        }
        throw IOException(
            UserFacingErrorMapper.mapThrowable(lastError, TAG, "downloadFullResolution"),
            lastError,
        )
    }

    @OptIn(ExperimentalCoilApi::class)
    private fun downloadToCache(
        url: String,
        onDownloadPercent: (Int) -> Unit,
    ): File {
        val targetFile = File(applyCacheDir, "${sha256Prefix(url)}.img")
        if (targetFile.exists() && targetFile.length() > MIN_VALID_IMAGE_BYTES) {
            targetFile.setLastModified(System.currentTimeMillis())
            onDownloadPercent(100)
            return targetFile
        }

        // Fast-path: reuse Coil's diskCache snapshot atomically via a temp file so interrupted copies
        // never leave a truncated targetFile in applyCacheDir.
        val coilTempFile = File(applyCacheDir, "${targetFile.name}.coil.tmp")
        val reusedFromCoil = try {
            context.imageLoader.diskCache?.openSnapshot(url)?.use { snapshot ->
                val cachedFile = snapshot.data.toFile()
                if (cachedFile.exists() && cachedFile.length() > MIN_VALID_IMAGE_BYTES) {
                    cachedFile.copyTo(coilTempFile, overwrite = true)
                    if (coilTempFile.length() > MIN_VALID_IMAGE_BYTES) {
                        if (!coilTempFile.renameTo(targetFile)) {
                            coilTempFile.copyTo(targetFile, overwrite = true)
                            coilTempFile.delete()
                        }
                        targetFile.setLastModified(System.currentTimeMillis())
                        true
                    } else {
                        coilTempFile.delete()
                        false
                    }
                } else {
                    false
                }
            } ?: false
        } catch (ce: CancellationException) {
            runCatching { coilTempFile.delete() }
            throw ce
        } catch (_: Throwable) {
            runCatching { coilTempFile.delete() }
            false
        }
        if (reusedFromCoil) {
            onDownloadPercent(100)
            pruneApplyCacheDir(keepFile = targetFile)
            return targetFile
        }

        val tempFile = File(applyCacheDir, "${targetFile.name}.tmp")
        val request = Request.Builder()
            .url(url)
            .get()
            .build()

        try {
            applyHttpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    throw IOException("HTTP ${response.code} while downloading wallpaper")
                }
                val body = response.body ?: throw IOException("Empty response body from wallpaper server")
                val totalBytes = body.contentLength()
                var downloadedBytes = 0L
                var lastReportedPercent = -1

                body.byteStream().use { input ->
                    FileOutputStream(tempFile).use { output ->
                        val buffer = ByteArray(16 * 1024)
                        while (true) {
                            val read = input.read(buffer)
                            if (read == -1) break
                            output.write(buffer, 0, read)
                            downloadedBytes += read
                            val percent = if (totalBytes > 0L) {
                                ((downloadedBytes * 100L) / totalBytes).toInt().coerceIn(1, 99)
                            } else {
                                (downloadedBytes / (32 * 1024L)).toInt().coerceIn(10, 92)
                            }
                            if (percent != lastReportedPercent) {
                                lastReportedPercent = percent
                                onDownloadPercent(percent)
                            }
                        }
                        output.flush()
                    }
                }

                if (tempFile.length() <= MIN_VALID_IMAGE_BYTES) {
                    throw IOException("Downloaded wallpaper file is incomplete")
                }

                if (!tempFile.renameTo(targetFile)) {
                    tempFile.copyTo(targetFile, overwrite = true)
                    tempFile.delete()
                }
                onDownloadPercent(100)
                pruneApplyCacheDir(keepFile = targetFile)
                return targetFile
            }
        } catch (e: Exception) {
            runCatching { tempFile.delete() }
            throw e
        }
    }

    private fun pruneApplyCacheDir(keepFile: File) {
        val files = applyCacheDir.listFiles()
            ?.filter { it.isFile && !it.name.endsWith(".tmp") && it.absolutePath != keepFile.absolutePath }
            ?.sortedByDescending { it.lastModified() }
            .orEmpty()
        files.drop(MAX_CACHED_APPLY_FILES - 1).forEach { stale ->
            runCatching { stale.delete() }
        }
    }

    private fun hasValidImageBounds(file: File): Boolean {
        if (!file.exists() || file.length() <= MIN_VALID_IMAGE_BYTES) return false
        val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, boundsOpts)
        return boundsOpts.outWidth > 0 && boundsOpts.outHeight > 0
    }

    private fun resolveMaxDecodeEdgePx(forOriginalGalleryExport: Boolean = false): Int {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        return resolveMaxDecodeEdgePx(
            isLowRamDevice = am?.isLowRamDevice == true,
            memoryClass = am?.memoryClass ?: 256,
            largeMemoryClass = am?.largeMemoryClass ?: (am?.memoryClass ?: 256),
            forOriginalGalleryExport = forOriginalGalleryExport,
        )
    }

    /**
     * Decodes a downloaded image file at native resolution capped dynamically by device RAM
     * (2048px on low-RAM, 2560px on mid-range, 4096px on high-RAM / Original Gallery export),
     * with OOM-safe 75% -> 50% dimension retries and EXIF orientation handling on API 24-27.
     */
    private fun decodeFullResolutionBitmapFromFile(
        file: File,
        forOriginalGalleryExport: Boolean = false,
    ): Bitmap? {
        val maxEdgePx = resolveMaxDecodeEdgePx(forOriginalGalleryExport = forOriginalGalleryExport)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val decodedByImageDecoder = runCatching {
                val source = ImageDecoder.createSource(file)
                var decoded: Bitmap? = null
                for (scale in OOM_RETRY_SCALES) {
                    val attemptMaxEdge = (maxEdgePx * scale).roundToInt().coerceAtLeast(512)
                    try {
                        decoded = decodeSourceWithEdgeCeiling(source, attemptMaxEdge)
                        break
                    } catch (_: OutOfMemoryError) {
                        System.gc()
                    }
                }
                decoded
            }.getOrNull()
            if (decodedByImageDecoder != null) return decodedByImageDecoder
        }

        val boundsOpts = BitmapFactory.Options().apply {
            inJustDecodeBounds = true
        }
        BitmapFactory.decodeFile(file.absolutePath, boundsOpts)
        if (boundsOpts.outWidth > 0 && boundsOpts.outHeight > 0) {
            val baseEdge = min(max(boundsOpts.outWidth, boundsOpts.outHeight), maxEdgePx)
            var previousSample = 0
            for (scale in OOM_RETRY_SCALES) {
                val attemptMaxEdge = (baseEdge * scale).roundToInt().coerceAtLeast(512)
                val nativeSample = calculateNativeCeilingSampleSize(
                    srcWidth = boundsOpts.outWidth,
                    srcHeight = boundsOpts.outHeight,
                    maxEdgePx = attemptMaxEdge,
                )
                val decodeOpts = BitmapFactory.Options().apply {
                    inSampleSize = nativeSample
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                    if (scale < 1.0f && nativeSample <= previousSample) {
                        inScaled = true
                        inDensity = 1000
                        inTargetDensity = (1000 * scale).roundToInt().coerceAtLeast(1)
                    } else {
                        inScaled = false
                    }
                    inMutable = false
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        inPreferredColorSpace = ColorSpace.get(ColorSpace.Named.SRGB)
                    }
                }
                previousSample = nativeSample
                try {
                    val decoded = BitmapFactory.decodeFile(file.absolutePath, decodeOpts)
                    if (decoded != null) {
                        return applyExifOrientationIfNeeded(file, decoded)
                    }
                } catch (_: OutOfMemoryError) {
                    System.gc()
                }
            }
        }
        return null
    }

    private fun applyExifOrientationIfNeeded(file: File, bitmap: Bitmap): Bitmap {
        val orientation = runCatching {
            ExifInterface(file.absolutePath).getAttributeInt(
                ExifInterface.TAG_ORIENTATION,
                ExifInterface.ORIENTATION_NORMAL,
            )
        }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)
        val matrix = buildExifTransformMatrix(orientation) ?: return bitmap

        for (scale in OOM_RETRY_SCALES) {
            val attemptMatrix = if (scale == 1.0f) {
                matrix
            } else {
                Matrix(matrix).apply { postScale(scale, scale) }
            }
            try {
                val transformed = Bitmap.createBitmap(
                    bitmap,
                    0,
                    0,
                    bitmap.width,
                    bitmap.height,
                    attemptMatrix,
                    true,
                )
                if (transformed !== bitmap && !bitmap.isRecycled) {
                    bitmap.recycle()
                }
                return transformed
            } catch (_: OutOfMemoryError) {
                System.gc()
            }
        }
        return bitmap
    }

    private fun decodeSourceWithEdgeCeiling(source: ImageDecoder.Source, maxEdgePx: Int): Bitmap {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) {
            error("ImageDecoder requires Android P+")
        }
        return ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            decoder.isMutableRequired = false
            decoder.setTargetColorSpace(ColorSpace.get(ColorSpace.Named.SRGB))
            val srcW = info.size.width
            val srcH = info.size.height
            val longest = max(srcW, srcH)
            if (longest > maxEdgePx && srcW > 0 && srcH > 0) {
                val scale = maxEdgePx.toFloat() / longest.toFloat()
                decoder.setTargetSize(
                    (srcW * scale).roundToInt().coerceAtLeast(1),
                    (srcH * scale).roundToInt().coerceAtLeast(1),
                )
            }
        }
    }

    private fun applyBitmapToWallpaperManager(
        bitmap: Bitmap,
        target: WallpaperTarget,
        screenWidth: Int,
        screenHeight: Int,
        visibleCropHint: Rect?,
    ) {
        if (bitmap.isRecycled || bitmap.width <= 0 || bitmap.height <= 0) {
            error("Decoded wallpaper image is empty or invalid.")
        }
        val wallpaperManager = WallpaperManager.getInstance(context)
        if (!wallpaperManager.isSetWallpaperAllowed) {
            error("Setting wallpaper is currently restricted by device policy.")
        }

        val (safeBitmap, allocatedTemp) = ensureSoftwareBitmap(bitmap)

        try {
            // Prevent Android launchers from enforcing a wide 2x multi-page parallax surface that
            // aggressively zooms/crops portrait wallpapers on Home Screen.
            if (target == WallpaperTarget.HOME || target == WallpaperTarget.BOTH) {
                runCatching {
                    wallpaperManager.suggestDesiredDimensions(screenWidth, screenHeight)
                }.onFailure { err ->
                    if (BuildConfig.DEBUG) {
                        runCatching { Log.w(TAG, "suggestDesiredDimensions($screenWidth x $screenHeight) ignored: ${err.message}") }
                    }
                }
            }

            val validCropHint = visibleCropHint?.takeIf { rect ->
                rect.left >= 0 &&
                    rect.top >= 0 &&
                    rect.right <= safeBitmap.width &&
                    rect.bottom <= safeBitmap.height &&
                    rect.width() > 0 &&
                    rect.height() > 0
            }

            fun applyForFlag(flag: Int) {
                try {
                    wallpaperManager.setBitmap(safeBitmap, validCropHint, true, flag)
                } catch (cropErr: Exception) {
                    if (validCropHint == null) throw cropErr
                    // Fallback for OEM ROMs that reject explicit visibleCropHint: slice at FULL native
                    // cropped pixel resolution (with OOM-safe 75%/50% fallback) and apply cleanly.
                    if (BuildConfig.DEBUG) {
                        runCatching {
                            Log.w(TAG, "setBitmap with visibleCropHint failed for flag=$flag, retrying native slice", cropErr)
                        }
                    }
                    val nativeSlice = sliceCropOomSafe(safeBitmap, validCropHint)
                    try {
                        wallpaperManager.setBitmap(nativeSlice, null, true, flag)
                    } finally {
                        if (nativeSlice !== safeBitmap && !nativeSlice.isRecycled) {
                            nativeSlice.recycle()
                        }
                    }
                }
            }

            when (target) {
                WallpaperTarget.HOME -> applyForFlag(WallpaperManager.FLAG_SYSTEM)
                WallpaperTarget.LOCK -> applyForFlag(WallpaperManager.FLAG_LOCK)
                WallpaperTarget.BOTH -> {
                    try {
                        applyForFlag(WallpaperManager.FLAG_SYSTEM or WallpaperManager.FLAG_LOCK)
                    } catch (combinedErr: Exception) {
                        // Some OEM ROMs (including certain MIUI/HyperOS builds) reject combined flags;
                        // apply Home and Lock sequentially as a safe fallback.
                        if (BuildConfig.DEBUG) {
                            runCatching { Log.w(TAG, "Combined setBitmap failed, falling back to sequential flags", combinedErr) }
                        }
                        applyForFlag(WallpaperManager.FLAG_SYSTEM)
                        try {
                            applyForFlag(WallpaperManager.FLAG_LOCK)
                        } catch (lockErr: Exception) {
                            throw IOException(
                                "Homescreen wallpaper applied, but Lockscreen failed to update.",
                                lockErr,
                            )
                        }
                    }
                }
            }
        } finally {
            if (allocatedTemp && !safeBitmap.isRecycled) {
                safeBitmap.recycle()
            }
        }
    }

    private fun sliceCropOomSafe(source: Bitmap, cropHint: Rect): Bitmap {
        return try {
            Bitmap.createBitmap(
                source,
                cropHint.left,
                cropHint.top,
                cropHint.width(),
                cropHint.height(),
            )
        } catch (_: OutOfMemoryError) {
            System.gc()
            val scaledW = (cropHint.width() * 0.75f).roundToInt().coerceAtLeast(1)
            val scaledH = (cropHint.height() * 0.75f).roundToInt().coerceAtLeast(1)
            val output = createBitmapOomSafe(scaledW, scaledH, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(output)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG)
            canvas.drawBitmap(source, cropHint, Rect(0, 0, output.width, output.height), paint)
            output
        }
    }

    private fun getRealScreenSize(): Pair<Int, Int> {
        val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as? WindowManager
        val dmFallback = context.resources.displayMetrics
        val (rawWidth, rawHeight, density) = if (windowManager == null) {
            Triple(dmFallback.widthPixels, dmFallback.heightPixels, dmFallback.density)
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            // maximumWindowMetrics returns the true physical display bounds in current orientation.
            val bounds = windowManager.maximumWindowMetrics.bounds
            Triple(bounds.width(), bounds.height(), dmFallback.density)
        } else {
            val metrics = DisplayMetrics()
            @Suppress("DEPRECATION")
            windowManager.defaultDisplay?.getRealMetrics(metrics)
            val d = if (metrics.density > 0f) metrics.density else dmFallback.density
            Triple(metrics.widthPixels, metrics.heightPixels, d)
        }

        return resolveTargetScreenSize(
            rawWidthPx = rawWidth,
            rawHeightPx = rawHeight,
            density = density,
        )
    }

    private fun sha256Prefix(input: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray())
        return digest.take(12).joinToString("") { "%02x".format(it) }
    }

    companion object {
        private const val TAG = "BitmapCropper"
        private const val APPLY_CACHE_DIR_NAME = "apply_wallpaper_cache"
        private const val MAX_CACHED_APPLY_FILES = 8
        private const val MIN_VALID_IMAGE_BYTES = 1024L
        private const val LOW_RAM_MAX_DECODE_EDGE_PX = 2048
        private const val MID_RANGE_MAX_DECODE_EDGE_PX = 2560
        private const val MAX_NATIVE_DECODE_EDGE_PX = 4096
        private const val TABLET_SHORTEST_EDGE_DP = 600f
        private val OOM_RETRY_SCALES = floatArrayOf(1.0f, 0.75f, 0.50f)

        /**
         * Ensures [source] is backed by a software pixel buffer before Canvas/WallpaperManager
         * operations. Copies `Bitmap.Config.HARDWARE` (or null config) to `ARGB_8888`, returning
         * `(softwareBitmap, allocatedTempCopy)` so callers can recycle temporary copies in `finally`.
         */
        private fun ensureSoftwareBitmap(source: Bitmap): Pair<Bitmap, Boolean> {
            val isHardware = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
                source.config == Bitmap.Config.HARDWARE
            if (!isHardware && source.config != null) {
                return source to false
            }
            val copied = source.copy(Bitmap.Config.ARGB_8888, false)
                ?: throw IOException("Failed to copy hardware bitmap to software ARGB_8888.")
            return copied to true
        }

        /**
         * Allocates a [Bitmap] with OOM-safe dimension fallback (100% -> 75% -> 50%).
         */
        internal fun createBitmapOomSafe(
            width: Int,
            height: Int,
            config: Bitmap.Config = Bitmap.Config.ARGB_8888,
            allocator: (Int, Int, Bitmap.Config) -> Bitmap = { w, h, cfg ->
                Bitmap.createBitmap(w, h, cfg)
            },
        ): Bitmap {
            var lastOom: OutOfMemoryError? = null
            val safeW = width.coerceAtLeast(1)
            val safeH = height.coerceAtLeast(1)
            for (scale in OOM_RETRY_SCALES) {
                val scaledW = (safeW * scale).roundToInt().coerceAtLeast(1)
                val scaledH = (safeH * scale).roundToInt().coerceAtLeast(1)
                try {
                    return allocator(scaledW, scaledH, config)
                } catch (oom: OutOfMemoryError) {
                    lastOom = oom
                    System.gc()
                }
            }
            throw lastOom ?: OutOfMemoryError("Unable to allocate ${safeW}x${safeH} bitmap.")
        }

        /**
         * Computes the OOM-safe decode edge ceiling:
         * - 2048px on low-RAM devices (`isLowRamDevice || memoryClass <= 192`),
         * - 2560px on mid-range devices (`memoryClass <= 256 && !isLowRamDevice`),
         * - 4096px only when `largeMemoryClass >= 512` (or Original Gallery export on non-low-RAM).
         */
        internal fun resolveMaxDecodeEdgePx(
            isLowRamDevice: Boolean,
            memoryClass: Int,
            largeMemoryClass: Int,
            forOriginalGalleryExport: Boolean = false,
        ): Int {
            if (isLowRamDevice || memoryClass <= 192) {
                return LOW_RAM_MAX_DECODE_EDGE_PX
            }
            if (forOriginalGalleryExport) {
                return MAX_NATIVE_DECODE_EDGE_PX
            }
            if (memoryClass <= 256) {
                return MID_RANGE_MAX_DECODE_EDGE_PX
            }
            return if (largeMemoryClass >= 512) {
                MAX_NATIVE_DECODE_EDGE_PX
            } else {
                MID_RANGE_MAX_DECODE_EDGE_PX
            }
        }

        /**
         * Respects actual display orientation on tablets and unfolded foldables
         * (`min(w, h) >= 600dp`), while forcing portrait orientation on compact phones.
         */
        internal fun resolveTargetScreenSize(
            rawWidthPx: Int,
            rawHeightPx: Int,
            density: Float,
        ): Pair<Int, Int> {
            val safeDensity = density.takeIf { it > 0f } ?: 1f
            val safeW = rawWidthPx.coerceAtLeast(1)
            val safeH = rawHeightPx.coerceAtLeast(1)
            val shortestEdgeDp = minOf(safeW, safeH) / safeDensity
            return if (shortestEdgeDp >= TABLET_SHORTEST_EDGE_DP) {
                safeW.coerceIn(720, MAX_NATIVE_DECODE_EDGE_PX) to
                    safeH.coerceIn(720, MAX_NATIVE_DECODE_EDGE_PX)
            } else {
                val rawShort = minOf(safeW, safeH).coerceIn(720, MAX_NATIVE_DECODE_EDGE_PX)
                val rawLong = maxOf(safeW, safeH).coerceIn(1280, MAX_NATIVE_DECODE_EDGE_PX)
                rawShort to rawLong
            }
        }

        internal fun buildExifTransformMatrix(orientation: Int): Matrix? {
            val matrix = Matrix()
            when (orientation) {
                ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
                ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
                ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
                ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
                ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
                ExifInterface.ORIENTATION_TRANSPOSE -> {
                    matrix.postRotate(90f)
                    matrix.postScale(-1f, 1f)
                }
                ExifInterface.ORIENTATION_TRANSVERSE -> {
                    matrix.postRotate(270f)
                    matrix.postScale(-1f, 1f)
                }
                else -> return null
            }
            return matrix
        }

        /**
         * Preserves 1:1 full native resolution (`inSampleSize = 1`) for all images up to [maxEdgePx]
         * (`<= 4096px` on standard devices or `<= 2048px` on low-RAM devices), downsampling larger
         * sources to prevent OutOfMemoryError.
         */
        fun calculateNativeCeilingSampleSize(
            srcWidth: Int,
            srcHeight: Int,
            maxEdgePx: Int = MAX_NATIVE_DECODE_EDGE_PX,
        ): Int {
            if (srcWidth <= 0 || srcHeight <= 0) return 1
            val safeMaxEdge = maxEdgePx.coerceAtLeast(1024)
            val maxPixels = safeMaxEdge.toLong() * safeMaxEdge.toLong()
            var sample = 1
            while (
                (srcWidth / sample) > safeMaxEdge ||
                (srcHeight / sample) > safeMaxEdge ||
                ((srcWidth / sample).toLong() * (srcHeight / sample).toLong()) > maxPixels
            ) {
                sample *= 2
            }
            return sample.coerceAtLeast(1)
        }

        /**
         * Computes the exact centered [Rect] inside the full-resolution source bitmap matching the
         * device screen's aspect ratio (`screenWidth / screenHeight`) with zero premature downscaling.
         */
        fun computeVisibleCropHint(
            srcWidth: Int,
            srcHeight: Int,
            screenWidth: Int,
            screenHeight: Int,
        ): Rect {
            if (srcWidth <= 0 || srcHeight <= 0 || screenWidth <= 0 || screenHeight <= 0) {
                return Rect(0, 0, srcWidth.coerceAtLeast(1), srcHeight.coerceAtLeast(1))
            }
            val srcAspect = srcWidth.toFloat() / srcHeight.toFloat()
            val screenAspect = screenWidth.toFloat() / screenHeight.toFloat()
            if (abs(srcAspect - screenAspect) < 0.005f) {
                return Rect(0, 0, srcWidth, srcHeight)
            }
            return if (srcAspect > screenAspect) {
                val cropW = (srcHeight * screenAspect).roundToInt().coerceIn(1, srcWidth)
                val left = ((srcWidth - cropW) / 2).coerceAtLeast(0)
                Rect(left, 0, (left + cropW).coerceAtMost(srcWidth), srcHeight)
            } else {
                val cropH = (srcWidth / screenAspect).roundToInt().coerceIn(1, srcHeight)
                val top = ((srcHeight - cropH) / 2).coerceAtLeast(0)
                Rect(0, top, srcWidth, (top + cropH).coerceAtMost(srcHeight))
            }
        }

        /**
         * Places the ENTIRE original artwork uncropped (`0%` edge loss) centered inside a canvas
         * matching the exact device display aspect ratio while preserving the source's native
         * pixel density (up to [MAX_NATIVE_DECODE_EDGE_PX]).
         */
        fun buildFitOriginalBitmap(
            source: Bitmap,
            screenWidth: Int,
            screenHeight: Int,
            maxEdgePx: Int = MAX_NATIVE_DECODE_EDGE_PX,
        ): Bitmap {
            val (swSource, allocatedTemp) = ensureSoftwareBitmap(source)
            try {
                val srcW = swSource.width
                val srcH = swSource.height
                if (srcW <= 0 || srcH <= 0 || screenWidth <= 0 || screenHeight <= 0) return source

                val screenAspect = screenWidth.toFloat() / screenHeight.toFloat()
                val srcAspect = srcW.toFloat() / srcH.toFloat()
                if (abs(srcAspect - screenAspect) < 0.005f) {
                    return source
                }

                // Choose canvas dimensions large enough to preserve native artwork pixels (and at least
                // physical display pixels), capped cleanly at maxEdgePx.
                val effectiveMaxEdge = maxEdgePx.coerceIn(720, MAX_NATIVE_DECODE_EDGE_PX)
                var outW: Int
                var outH: Int
                if (srcAspect > screenAspect) {
                    outW = max(srcW, screenWidth)
                    outH = ceil(outW / screenAspect).toInt()
                } else {
                    outH = max(srcH, screenHeight)
                    outW = ceil(outH * screenAspect).toInt()
                }

                val maxEdge = max(outW, outH)
                if (maxEdge > effectiveMaxEdge) {
                    val clampScale = effectiveMaxEdge.toFloat() / maxEdge.toFloat()
                    outW = (outW * clampScale).roundToInt().coerceAtLeast(1)
                    outH = (outH * clampScale).roundToInt().coerceAtLeast(1)
                }

                val output = createBitmapOomSafe(outW, outH, Bitmap.Config.ARGB_8888)
                val finalW = output.width
                val finalH = output.height
                val canvas = Canvas(output)
                // Deep obsidian base + subtle ambient edge backdrop so any letterbox blends naturally.
                canvas.drawColor(Color.rgb(11, 10, 16))

                val bgScale = max(finalW.toFloat() / srcW.toFloat(), finalH.toFloat() / srcH.toFloat())
                val bgMatrix = Matrix().apply {
                    setScale(bgScale, bgScale)
                    postTranslate((finalW - srcW * bgScale) / 2f, (finalH - srcH * bgScale) / 2f)
                }
                val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
                    alpha = 46
                }
                canvas.drawBitmap(swSource, bgMatrix, bgPaint)
                canvas.drawColor(Color.argb(170, 11, 10, 16))

                val fgScale = min(finalW.toFloat() / srcW.toFloat(), finalH.toFloat() / srcH.toFloat())
                val fgW = srcW * fgScale
                val fgH = srcH * fgScale
                val fgMatrix = Matrix().apply {
                    setScale(fgScale, fgScale)
                    postTranslate((finalW - fgW) / 2f, (finalH - fgH) / 2f)
                }
                val fgPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG)
                canvas.drawBitmap(swSource, fgMatrix, fgPaint)
                return output
            } finally {
                if (allocatedTemp && !swSource.isRecycled) {
                    swSource.recycle()
                }
            }
        }
    }
}
