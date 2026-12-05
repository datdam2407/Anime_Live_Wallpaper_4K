package com.example.domain.model

import androidx.compose.runtime.Immutable
import com.example.data.remote.StaticCatalogItemDto
import com.example.data.repository.ColorBucketMask
import com.squareup.moshi.Json
import com.squareup.moshi.JsonClass

@Immutable
data class SpatialWallpaperItem(
    val id: String,
    val title: String,
    val category: String,
    val tags: List<String>,
    val thumbUrl: String,
    val fullUrl: String,
    val depthMapUrl: String? = null,
    val previewVideoUrl: String? = null,
    val width: Int = 2160,
    val height: Int = 3840,
    val sizeMb: Double = 0.0,
    val dominantColor: String? = null,
    val tone: String? = null,
    val addedAt: String = "",
) {
    val hasDepthMap: Boolean
        get() = !depthMapUrl.isNullOrBlank()

    /**
     * Converts this 3D Spatial item into an [AppWallpaper] so `Apply Static` opens
     * `SetupWallpaperScreen` and `Download` saves cleanly via `MediaDownloadManager`.
     */
    fun toAppWallpaper(): AppWallpaper {
        val cleanTitle = sanitizeWallpaperDisplayTitle(title).ifBlank { "3D Spatial" }
        val resolvedCategory = category.trim().ifBlank { "3D Spatial" }
        val resolvedDominantColor = dominantColor?.trim()?.takeIf { it.isNotEmpty() }
        val resolvedTone = tone?.trim()?.takeIf { it.isNotEmpty() }
        val resolvedColorMask = ColorBucketMask.fromHexAndTone(resolvedDominantColor, resolvedTone)
        val mergedTags = buildList {
            add("3d spatial")
            tags.forEach { tag ->
                val clean = tag.trim().lowercase()
                if (clean.isNotEmpty()) add(clean)
            }
        }.distinct()
        val precomputedKey = "$cleanTitle $resolvedCategory ${resolvedTone.orEmpty()} ${mergedTags.joinToString(" ")}".toSearchKey()
        return AppWallpaper(
            id = "spatial_$id",
            title = cleanTitle,
            animeSeries = cleanTitle,
            category = resolvedCategory,
            width = width.takeIf { it > 0 } ?: 2160,
            height = height.takeIf { it > 0 } ?: 3840,
            imageUrl = fullUrl.ifBlank { thumbUrl },
            thumbnailUrl = thumbUrl.ifBlank { fullUrl },
            previewVideoUrl = previewVideoUrl,
            isLive = false,
            tags = mergedTags,
            normalizedSeries = cleanTitle.toSearchKey(),
            precomputedSearchKey = precomputedKey,
            dominantColor = resolvedDominantColor,
            tone = resolvedTone,
            colorMask = resolvedColorMask,
        )
    }

    companion object {
        /**
         * Reconstructs a [SpatialWallpaperItem] from a saved favorite [AppWallpaper] snapshot
         * when the Spatial repository has not hydrated yet or the device is offline.
         */
        fun fromFavoriteWallpaper(wallpaper: AppWallpaper): SpatialWallpaperItem? {
            val full = wallpaper.imageUrl.ifBlank { wallpaper.thumbnailUrl }.trim()
            val thumb = wallpaper.thumbnailUrl.ifBlank { wallpaper.imageUrl }.trim()
            if (full.isBlank() && thumb.isBlank()) return null
            val rawId = wallpaper.id.removePrefix("spatial_").ifBlank { wallpaper.id }
            return SpatialWallpaperItem(
                id = rawId,
                title = wallpaper.title.ifBlank { "3D Spatial" },
                category = wallpaper.category.ifBlank { "3D Spatial" },
                tags = wallpaper.tags,
                thumbUrl = thumb.ifBlank { full },
                fullUrl = full.ifBlank { thumb },
                previewVideoUrl = wallpaper.previewVideoUrl,
                width = wallpaper.width.takeIf { it > 0 } ?: 2160,
                height = wallpaper.height.takeIf { it > 0 } ?: 3840,
                sizeMb = wallpaper.sizeMb ?: 0.0,
                dominantColor = wallpaper.dominantColor,
                tone = wallpaper.tone,
            )
        }
    }
}

@JsonClass(generateAdapter = true)
data class SpatialCatalogResponse(
    @Json(name = "version") val version: Int? = 1,
    @Json(name = "updatedAt") val updatedAt: String? = null,
    @Json(name = "total") val total: Int? = null,
    @Json(name = "wallpapers") val wallpapers: List<SpatialWallpaperDto>? = null,
    @Json(name = "items") val items: List<SpatialWallpaperDto>? = null,
) {
    val resolvedWallpapers: List<SpatialWallpaperDto>
        get() = wallpapers?.takeIf { it.isNotEmpty() } ?: items.orEmpty()
}

@JsonClass(generateAdapter = true)
data class SpatialWallpaperDto(
    @Json(name = "id") val id: String? = null,
    @Json(name = "title") val title: String? = null,
    @Json(name = "category") val category: String? = null,
    @Json(name = "tags") val tags: List<String>? = null,
    @Json(name = "thumbUrl") val thumbUrl: String? = null,
    @Json(name = "fullUrl") val fullUrl: String? = null,
    @Json(name = "depthMapUrl") val depthMapUrl: String? = null,
    @Json(name = "previewVideoUrl") val previewVideoUrl: String? = null,
    @Json(name = "width") val width: Int? = null,
    @Json(name = "height") val height: Int? = null,
    @Json(name = "sizeMb") val sizeMb: Double? = null,
    @Json(name = "dominantColor") val dominantColor: String? = null,
    @Json(name = "tone") val tone: String? = null,
    @Json(name = "addedAt") val addedAt: String? = null,
) {
    fun toDomain(fallbackIndex: Int): SpatialWallpaperItem? {
        val resolvedFull = StaticCatalogItemDto.normalizeR2MediaUrl(fullUrl)
            ?: StaticCatalogItemDto.normalizeR2MediaUrl(thumbUrl)
            ?: return null
        val resolvedThumb = StaticCatalogItemDto.normalizeR2MediaUrl(thumbUrl)
            ?: resolvedFull
        val resolvedDepth = StaticCatalogItemDto.normalizeR2MediaUrl(depthMapUrl)
        val resolvedPreviewVideo = StaticCatalogItemDto.normalizeR2MediaUrl(previewVideoUrl)

        val resolvedId = id?.trim()?.takeIf { it.isNotEmpty() } ?: "spatial_$fallbackIndex"
        val resolvedTitle = title?.let { sanitizeWallpaperDisplayTitle(it) }?.takeIf { it.isNotEmpty() } ?: "3D Spatial"
        val resolvedCategory = category?.trim()?.takeIf { it.isNotEmpty() } ?: "3D Spatial"
        val normalizedTags = tags.orEmpty()
            .map { it.trim().lowercase() }
            .filter { it.isNotEmpty() }
            .distinct()

        return SpatialWallpaperItem(
            id = resolvedId,
            title = resolvedTitle,
            category = resolvedCategory,
            tags = normalizedTags,
            thumbUrl = resolvedThumb,
            fullUrl = resolvedFull,
            depthMapUrl = resolvedDepth,
            previewVideoUrl = resolvedPreviewVideo,
            width = width?.takeIf { it > 0 } ?: 2160,
            height = height?.takeIf { it > 0 } ?: 3840,
            sizeMb = sizeMb?.takeIf { it >= 0.0 } ?: 0.0,
            dominantColor = dominantColor?.trim()?.takeIf { it.isNotEmpty() },
            tone = tone?.trim()?.takeIf { it.isNotEmpty() },
            addedAt = addedAt?.trim().orEmpty(),
        )
    }
}
