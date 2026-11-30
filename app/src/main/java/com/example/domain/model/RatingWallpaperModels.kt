package com.example.domain.model

import com.example.data.remote.StaticCatalogItemDto
import com.squareup.moshi.Json
import com.squareup.moshi.JsonClass

@JsonClass(generateAdapter = true)
data class HotCatalogResponse(
    @Json(name = "version") val version: Int? = 1,
    @Json(name = "updatedAt") val updatedAt: String? = null,
    @Json(name = "total") val total: Int? = null,
    @Json(name = "wallpapers") val wallpapers: List<HotWallpaperDto>? = null,
    @Json(name = "items") val items: List<HotWallpaperDto>? = null,
) {
    val resolvedWallpapers: List<HotWallpaperDto>
        get() = wallpapers?.takeIf { it.isNotEmpty() } ?: items.orEmpty()
}

@JsonClass(generateAdapter = true)
data class HotWallpaperDto(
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

        val resolvedId = id?.trim()?.takeIf { it.isNotEmpty() } ?: "hot_$fallbackIndex"
        val resolvedTitle = title?.trim()?.takeIf { it.isNotEmpty() } ?: "Hot Wallpaper #$fallbackIndex"
        val resolvedCategory = category?.trim()?.takeIf { it.isNotEmpty() } ?: "Hot"
        val resolvedDominantColor = dominantColor?.trim()?.takeIf { it.isNotEmpty() }
        val resolvedTone = tone?.trim()?.takeIf { it.isNotEmpty() }
        val searchKey = buildString {
            append(resolvedTitle)
            if (!resolvedTone.isNullOrEmpty()) {
                append(' ')
                append(resolvedTone)
            }
        }.lowercase()

        return AppWallpaper(
            id = resolvedId,
            title = resolvedTitle,
            animeSeries = resolvedTitle,
            imageUrl = resolvedImage,
            thumbnailUrl = resolvedThumb,
            isLive = false,
            width = width?.takeIf { it > 0 } ?: 1080,
            height = height?.takeIf { it > 0 } ?: 1920,
            source = "R2",
            sizeMb = sizeMb?.takeIf { it >= 0.0 },
            category = resolvedCategory,
            normalizedSeries = resolvedTitle.toSearchKey(),
            precomputedSearchKey = searchKey,
            dominantColor = resolvedDominantColor,
            tone = resolvedTone,
        )
    }
}
