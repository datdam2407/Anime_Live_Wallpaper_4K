package com.example.domain.model

import androidx.compose.runtime.Immutable
import com.example.data.remote.StaticCatalogItemDto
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
        val mergedTags = buildList {
            add("3d spatial")
            tags.forEach { tag ->
                val clean = tag.trim().lowercase()
                if (clean.isNotEmpty()) add(clean)
            }
        }.distinct()
        return AppWallpaper(
            id = "spatial_$id",
            title = title,
            animeSeries = title.ifBlank { "3D Spatial" },
            category = category.ifBlank { "3D Spatial" },
            width = width.takeIf { it > 0 } ?: 2160,
            height = height.takeIf { it > 0 } ?: 3840,
            imageUrl = fullUrl.ifBlank { thumbUrl },
            thumbnailUrl = thumbUrl.ifBlank { fullUrl },
            isLive = false,
            tags = mergedTags,
            normalizedSeries = title.toSearchKey(),
        )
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
        val resolvedTitle = title?.trim()?.takeIf { it.isNotEmpty() } ?: "3D Spatial #$fallbackIndex"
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
