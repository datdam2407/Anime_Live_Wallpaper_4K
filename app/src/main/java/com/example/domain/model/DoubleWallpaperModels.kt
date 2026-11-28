package com.example.domain.model

import androidx.compose.runtime.Immutable
import com.example.data.remote.StaticCatalogItemDto
import com.squareup.moshi.Json
import com.squareup.moshi.JsonClass

enum class DoubleFilterMode(val label: String) {
    POPULAR("Popular"),
    BEST("Best"),
}

@Immutable
data class DoubleWallpaperItem(
    val id: String,
    val title: String,
    val category: String = "Double",
    val series: String = category,
    val lockThumbUrl: String,
    val homeThumbUrl: String,
    val lockFullUrl: String,
    val homeFullUrl: String,
    val width: Int = 1080,
    val height: Int = 1920,
    val sizeMb: Double = 0.0,
    val dominantColor: String? = null,
    val tone: String? = null,
    val addedAt: String? = null,
) {
    /**
     * Converts this double wallpaper pair into an [AppWallpaper] snapshot for bookmarking
     * inside the existing favorites database without requiring a schema migration.
     */
    fun toFavoriteWallpaper(): AppWallpaper = AppWallpaper(
        id = id,
        title = title.ifBlank { category.ifBlank { "Double Wallpaper" } },
        animeSeries = series.ifBlank { category.ifBlank { "Double Wallpaper" } },
        category = category.ifBlank { "Double" },
        width = width.takeIf { it > 0 } ?: 1080,
        height = height.takeIf { it > 0 } ?: 1920,
        sizeMb = sizeMb.takeIf { it > 0.0 },
        dominantColor = dominantColor,
        tone = tone,
        imageUrl = lockFullUrl.ifBlank { lockThumbUrl },
        thumbnailUrl = lockThumbUrl.ifBlank { lockFullUrl },
        isLive = false,
        tags = listOf("double", "lockscreen", "homescreen"),
        normalizedSeries = series.ifBlank { category }.toSearchKey(),
    )
}

@JsonClass(generateAdapter = true)
data class DoubleCatalogResponse(
    @Json(name = "version") val version: Int = 1,
    @Json(name = "updatedAt") val updatedAt: String? = null,
    @Json(name = "total") val total: Int? = null,
    @Json(name = "items") val items: List<DoubleWallpaperDto> = emptyList(),
    @Json(name = "wallpapers") val wallpapers: List<DoubleWallpaperDto> = emptyList(),
)

@JsonClass(generateAdapter = true)
data class DoubleWallpaperDto(
    @Json(name = "id") val id: String? = null,
    @Json(name = "title") val title: String? = null,
    @Json(name = "category") val category: String? = null,
    @Json(name = "lockThumbUrl") val lockThumbUrl: String? = null,
    @Json(name = "homeThumbUrl") val homeThumbUrl: String? = null,
    @Json(name = "lockFullUrl") val lockFullUrl: String? = null,
    @Json(name = "homeFullUrl") val homeFullUrl: String? = null,
    @Json(name = "width") val width: Int? = null,
    @Json(name = "height") val height: Int? = null,
    @Json(name = "sizeMb") val sizeMb: Double? = null,
    @Json(name = "dominantColor") val dominantColor: String? = null,
    @Json(name = "tone") val tone: String? = null,
    @Json(name = "addedAt") val addedAt: String? = null,
) {
    fun toDomain(fallbackIndex: Int): DoubleWallpaperItem? {
        val resolvedLockFull = StaticCatalogItemDto.normalizeR2MediaUrl(lockFullUrl)
            ?: StaticCatalogItemDto.normalizeR2MediaUrl(lockThumbUrl)
            ?: return null
        val resolvedHomeFull = StaticCatalogItemDto.normalizeR2MediaUrl(homeFullUrl)
            ?: StaticCatalogItemDto.normalizeR2MediaUrl(homeThumbUrl)
            ?: return null
        val resolvedLockThumb = StaticCatalogItemDto.normalizeR2MediaUrl(lockThumbUrl)
            ?: resolvedLockFull
        val resolvedHomeThumb = StaticCatalogItemDto.normalizeR2MediaUrl(homeThumbUrl)
            ?: resolvedHomeFull

        val resolvedId = id?.trim()?.takeIf { it.isNotEmpty() } ?: "double_$fallbackIndex"
        val resolvedCategory = category?.trim()?.takeIf { it.isNotEmpty() } ?: "Double"
        val resolvedTitle = title?.trim()?.takeIf { it.isNotEmpty() } ?: "$resolvedCategory #$fallbackIndex"
        val resolvedWidth = width?.takeIf { it > 0 } ?: 1080
        val resolvedHeight = height?.takeIf { it > 0 } ?: 1920
        val resolvedSizeMb = sizeMb?.takeIf { it >= 0.0 } ?: 0.0
        val resolvedColor = dominantColor?.trim()?.takeIf { it.isNotEmpty() }
        val resolvedTone = tone?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
        val resolvedAddedAt = addedAt?.trim()?.takeIf { it.isNotEmpty() }

        return DoubleWallpaperItem(
            id = resolvedId,
            title = resolvedTitle,
            category = resolvedCategory,
            series = resolvedCategory,
            lockThumbUrl = resolvedLockThumb,
            homeThumbUrl = resolvedHomeThumb,
            lockFullUrl = resolvedLockFull,
            homeFullUrl = resolvedHomeFull,
            width = resolvedWidth,
            height = resolvedHeight,
            sizeMb = resolvedSizeMb,
            dominantColor = resolvedColor,
            tone = resolvedTone,
            addedAt = resolvedAddedAt,
        )
    }
}
