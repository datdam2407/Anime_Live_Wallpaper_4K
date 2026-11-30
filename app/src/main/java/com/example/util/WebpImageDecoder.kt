package com.example.util

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.drawable.BitmapDrawable
import android.os.Build
import android.util.Log
import coil.ImageLoader
import coil.decode.DecodeResult
import coil.decode.DecodeUtils
import coil.decode.Decoder
import coil.decode.ImageSource
import coil.fetch.SourceResult
import coil.request.Options
import coil.size.pxOrElse
import com.kuroanimelivewallpapers.app.BuildConfig
import okio.BufferedSource
import okio.ByteString.Companion.encodeUtf8
import java.io.File
import kotlin.math.roundToInt

/**
 * Dedicated Coil [Decoder] for WebP images (including VP8, VP8L, VP8X extended, animated WebP
 * first-frame, and ICC-profiled Cloudflare R2 `.webp` assets).
 *
 * Uses Android's native [ImageDecoder] (API 28+) with [ImageDecoder.ALLOCATOR_SOFTWARE] to avoid
 * GPU/emulator hardware-bitmap failures and BitmapFactory limitations on modern WebP encodings,
 * with automatic fallback to [BitmapFactory] if needed.
 */
class WebpImageDecoder(
    private val source: ImageSource,
    private val options: Options,
) : Decoder {

    private data class DecodedBitmapInfo(
        val bitmap: Bitmap,
        val isSampled: Boolean,
    )

    override suspend fun decode(): DecodeResult = source.use { imageSource ->
        val file = imageSource.file().toFile()
        val targetWidth = options.size.width.pxOrElse { 0 }
        val targetHeight = options.size.height.pxOrElse { 0 }

        val decoded = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            decodeWithImageDecoder(file, targetWidth, targetHeight)
                ?: decodeWithBitmapFactory(file, targetWidth, targetHeight)
        } else {
            decodeWithBitmapFactory(file, targetWidth, targetHeight)
        } ?: throw IllegalStateException("Unable to decode WebP image (${file.length()} bytes)")

        DecodeResult(
            drawable = BitmapDrawable(options.context.resources, decoded.bitmap),
            isSampled = decoded.isSampled,
        )
    }

    private fun decodeWithImageDecoder(
        file: File,
        targetWidth: Int,
        targetHeight: Int,
    ): DecodedBitmapInfo? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return null
        var wasSampled = false
        val bitmap = runCatching {
            val imageSource = ImageDecoder.createSource(file)
            ImageDecoder.decodeBitmap(imageSource) { decoder, info, _ ->
                decoder.allocator = if (options.config == Bitmap.Config.HARDWARE) {
                    ImageDecoder.ALLOCATOR_DEFAULT
                } else {
                    ImageDecoder.ALLOCATOR_SOFTWARE
                }
                if (options.allowRgb565) {
                    decoder.memorySizePolicy = ImageDecoder.MEMORY_POLICY_LOW_RAM
                }
                decoder.isMutableRequired = false

                val srcW = info.size.width
                val srcH = info.size.height
                if (srcW > 0 && srcH > 0) {
                    val dstWLimit = if (targetWidth > 0) targetWidth else MAX_FALLBACK_DIMENSION
                    val dstHLimit = if (targetHeight > 0) targetHeight else MAX_FALLBACK_DIMENSION
                    val multiplier = DecodeUtils.computeSizeMultiplier(
                        srcWidth = srcW,
                        srcHeight = srcH,
                        dstWidth = dstWLimit,
                        dstHeight = dstHLimit,
                        scale = options.scale,
                    ).coerceAtMost(1.0)

                    var dstW = (srcW * multiplier).roundToInt().coerceAtLeast(1)
                    var dstH = (srcH * multiplier).roundToInt().coerceAtLeast(1)

                    // Enforce absolute fallback ceiling to prevent extreme aspect-ratio OOMs
                    val maxEdge = maxOf(dstW, dstH)
                    if (maxEdge > MAX_FALLBACK_DIMENSION) {
                        val clamp = MAX_FALLBACK_DIMENSION.toFloat() / maxEdge.toFloat()
                        dstW = (dstW * clamp).roundToInt().coerceAtLeast(1)
                        dstH = (dstH * clamp).roundToInt().coerceAtLeast(1)
                    }

                    if (dstW < srcW || dstH < srcH) {
                        wasSampled = true
                        decoder.setTargetSize(dstW, dstH)
                    }
                }
            }
        }.onFailure { err ->
            if (BuildConfig.DEBUG) {
                runCatching { Log.w(TAG, "ImageDecoder failed for WebP (${file.name}): ${err.message}") }
            }
        }.getOrNull() ?: return null

        return DecodedBitmapInfo(bitmap = bitmap, isSampled = wasSampled)
    }

    private fun decodeWithBitmapFactory(
        file: File,
        targetWidth: Int,
        targetHeight: Int,
    ): DecodedBitmapInfo? {
        return runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.absolutePath, bounds)
            val srcW = bounds.outWidth
            val srcH = bounds.outHeight
            val dstWLimit = if (targetWidth > 0) targetWidth else MAX_FALLBACK_DIMENSION
            val dstHLimit = if (targetHeight > 0) targetHeight else MAX_FALLBACK_DIMENSION

            var sampleSize = if (srcW > 0 && srcH > 0) {
                DecodeUtils.calculateInSampleSize(
                    srcWidth = srcW,
                    srcHeight = srcH,
                    dstWidth = dstWLimit,
                    dstHeight = dstHLimit,
                    scale = options.scale,
                ).coerceAtLeast(1)
            } else {
                1
            }

            // Guarantee longest edge never exceeds MAX_FALLBACK_DIMENSION even on extreme aspect ratios
            if (srcW > 0 && srcH > 0) {
                while ((srcW / sampleSize) > MAX_FALLBACK_DIMENSION ||
                    (srcH / sampleSize) > MAX_FALLBACK_DIMENSION
                ) {
                    sampleSize *= 2
                }
            }

            val decodeOpts = BitmapFactory.Options().apply {
                inSampleSize = sampleSize
                inPreferredConfig = if (options.config == Bitmap.Config.RGB_565) {
                    Bitmap.Config.RGB_565
                } else {
                    Bitmap.Config.ARGB_8888
                }
                inMutable = false
            }
            val bitmap = BitmapFactory.decodeFile(file.absolutePath, decodeOpts) ?: return@runCatching null
            val sampled = sampleSize > 1 || (srcW > 0 && bitmap.width < srcW) || (srcH > 0 && bitmap.height < srcH)
            DecodedBitmapInfo(bitmap = bitmap, isSampled = sampled)
        }.onFailure { err ->
            if (BuildConfig.DEBUG) {
                runCatching { Log.w(TAG, "BitmapFactory fallback failed for WebP (${file.name}): ${err.message}") }
            }
        }.getOrNull()
    }

    class Factory : Decoder.Factory {
        override fun create(
            result: SourceResult,
            options: Options,
            imageLoader: ImageLoader,
        ): Decoder? {
            if (!isWebp(result.mimeType, result.source.source())) return null
            return WebpImageDecoder(result.source, options)
        }

        private fun isWebp(mimeType: String?, source: BufferedSource): Boolean {
            if (mimeType.equals("image/webp", ignoreCase = true)) return true
            return runCatching {
                source.rangeEquals(0, RIFF_HEADER) && source.rangeEquals(8, WEBP_HEADER)
            }.getOrDefault(false)
        }

        override fun equals(other: Any?): Boolean = other is Factory
        override fun hashCode(): Int = javaClass.hashCode()
    }

    companion object {
        private const val TAG = "WebpImageDecoder"
        private const val MAX_FALLBACK_DIMENSION = 2048
        private val RIFF_HEADER = "RIFF".encodeUtf8()
        private val WEBP_HEADER = "WEBP".encodeUtf8()
    }
}
