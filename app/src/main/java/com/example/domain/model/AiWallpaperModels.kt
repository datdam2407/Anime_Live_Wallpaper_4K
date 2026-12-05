package com.example.domain.model

import com.example.data.remote.StaticCatalogItemDto
import com.example.data.repository.ColorBucketMask
import com.squareup.moshi.Json
import com.squareup.moshi.JsonClass

@JsonClass(generateAdapter = true)
data class AiCatalogResponse(
    @Json(name = "version") val version: Int? = 1,
    @Json(name = "updatedAt") val updatedAt: String? = null,
    @Json(name = "total") val total: Int? = null,
    @Json(name = "wallpapers") val wallpapers: List<AiWallpaperDto>? = null,
    @Json(name = "items") val items: List<AiWallpaperDto>? = null,
) {
    val resolvedWallpapers: List<AiWallpaperDto>
        get() = wallpapers?.takeIf { it.isNotEmpty() } ?: items.orEmpty()
}

@JsonClass(generateAdapter = true)
data class AiWallpaperDto(
    @Json(name = "id") val id: String? = null,
    @Json(name = "title") val title: String? = null,
    @Json(name = "category") val category: String? = null,
    @Json(name = "thumbUrl") val thumbUrl: String? = null,
    @Json(name = "previewUrl") val previewUrl: String? = null,
    @Json(name = "fullUrl") val fullUrl: String? = null,
    @Json(name = "width") val width: Int? = null,
    @Json(name = "height") val height: Int? = null,
    @Json(name = "sizeMb") val sizeMb: Double? = null,
    @Json(name = "dominantColor") val dominantColor: String? = null,
    @Json(name = "tone") val tone: String? = null,
    @Json(name = "addedAt") val addedAt: String? = null,
) {
    fun toAppWallpaper(fallbackIndex: Int): AppWallpaper? {
        val normalizedFull = StaticCatalogItemDto.normalizeR2MediaUrl(fullUrl)
        val normalizedPreview = StaticCatalogItemDto.normalizeR2MediaUrl(previewUrl)
        val normalizedThumb = StaticCatalogItemDto.normalizeR2MediaUrl(thumbUrl)

        val resolvedImage = normalizedFull ?: normalizedPreview ?: normalizedThumb ?: return null
        val resolvedThumb = normalizedThumb ?: normalizedPreview ?: resolvedImage

        val resolvedId = id?.trim()?.takeIf { it.isNotEmpty() } ?: "ai_$fallbackIndex"
        val cleanTitle = title?.let { sanitizeWallpaperDisplayTitle(it) }?.takeIf { it.isNotEmpty() }
        val resolvedTitle = cleanTitle ?: "AI Artwork"
        val resolvedSeries = cleanTitle ?: "AI Art"
        val resolvedDominantColor = dominantColor?.trim()?.takeIf { it.isNotEmpty() }
        val resolvedTone = tone?.trim()?.takeIf { it.isNotEmpty() }
        val resolvedColorMask = ColorBucketMask.fromHexAndTone(resolvedDominantColor, resolvedTone)
        val precomputedKey = "${cleanTitle.orEmpty()} ${resolvedTone.orEmpty()} ai art".toSearchKey()

        return AppWallpaper(
            id = resolvedId,
            title = resolvedTitle,
            animeSeries = resolvedSeries,
            imageUrl = resolvedImage,
            thumbnailUrl = resolvedThumb,
            isLive = false,
            width = width?.takeIf { it > 0 } ?: 1080,
            height = height?.takeIf { it > 0 } ?: 1920,
            source = "R2",
            sizeMb = sizeMb?.takeIf { it >= 0.0 },
            category = "AI Art",
            normalizedSeries = resolvedSeries.toSearchKey(),
            precomputedSearchKey = precomputedKey,
            dominantColor = resolvedDominantColor,
            tone = resolvedTone,
            colorMask = resolvedColorMask,
        )
    }
}
