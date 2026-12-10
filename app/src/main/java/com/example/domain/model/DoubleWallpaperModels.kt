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
     * inside Room (`favorite_wallpapers`), preserving both Lockscreen and Homescreen URLs.
     */
    fun toFavoriteWallpaper(): AppWallpaper {
        val resolvedLockThumb = lockThumbUrl.ifBlank { lockFullUrl }
        val resolvedLockFull = lockFullUrl.ifBlank { lockThumbUrl }
        val resolvedHomeThumb = homeThumbUrl.ifBlank { homeFullUrl }
        val resolvedHomeFull = homeFullUrl.ifBlank { homeThumbUrl }
        val encodedHomeUrls = if (resolvedHomeThumb.isNotBlank() || resolvedHomeFull.isNotBlank()) {
            resolvedHomeThumb + "|" + resolvedHomeFull
        } else {
            ""
        }
        return AppWallpaper(
            id = id,
            title = title.ifBlank { category.ifBlank { "Double Wallpaper" } },
            animeSeries = series.ifBlank { category.ifBlank { "Double Wallpaper" } },
            category = "Double",
            width = width.takeIf { it > 0 } ?: 1080,
            height = height.takeIf { it > 0 } ?: 1920,
            sizeMb = sizeMb.takeIf { it > 0.0 },
            dominantColor = dominantColor,
            tone = tone,
            imageUrl = resolvedLockFull,
            thumbnailUrl = resolvedLockThumb,
            isLive = false,
            tags = listOf("double", "lockscreen", "homescreen"),
            normalizedSeries = series.ifBlank { category }.toSearchKey(),
            extraUrlsCsv = encodedHomeUrls,
        )
    }




    companion object {
        /**
         * Parses `extraUrlsCsv` encoded as `"homeThumbUrl|homeFullUrl"` into `(homeThumbUrl, homeFullUrl)`.
         */
        fun parseHomeUrls(extraUrlsCsv: String): Pair<String, String>? {
            if (extraUrlsCsv.isBlank()) return null
            val segments = extraUrlsCsv.split('|')
            val homeThumb = segments.getOrNull(0)?.trim().orEmpty()
            val homeFull = segments.getOrNull(1)?.trim().orEmpty().ifBlank { homeThumb }
            val resolvedThumb = homeThumb.ifBlank { homeFull }
            if (resolvedThumb.isBlank() && homeFull.isBlank()) return null
            return resolvedThumb to homeFull
        }




        /**
         * Reconstructs a [DoubleWallpaperItem] from a saved favorite [AppWallpaper] snapshot.
         */
        fun fromFavoriteWallpaper(wallpaper: AppWallpaper): DoubleWallpaperItem? {
            val lockThumb = wallpaper.thumbnailUrl.ifBlank { wallpaper.imageUrl }
            val lockFull = wallpaper.imageUrl.ifBlank { wallpaper.thumbnailUrl }
            if (lockThumb.isBlank() && lockFull.isBlank()) return null
            val parsedHome = parseHomeUrls(wallpaper.extraUrlsCsv)
            val homeThumb = parsedHome?.first?.ifBlank { lockThumb } ?: lockThumb
            val homeFull = parsedHome?.second?.ifBlank { homeThumb } ?: lockFull
            return DoubleWallpaperItem(
                id = wallpaper.id,
                title = wallpaper.title.ifBlank { "Double Wallpaper" },
                category = "Double",
                series = wallpaper.animeSeries.ifBlank { "Double" },
                lockThumbUrl = lockThumb,
                homeThumbUrl = homeThumb,
                lockFullUrl = lockFull,
                homeFullUrl = homeFull,
                width = wallpaper.width.takeIf { it > 0 } ?: 1080,
                height = wallpaper.height.takeIf { it > 0 } ?: 1920,
                sizeMb = wallpaper.sizeMb ?: 0.0,
                dominantColor = wallpaper.dominantColor,
                tone = wallpaper.tone,
            )
        }
    }
}




@JsonClass(generateAdapter = true)
data class DoubleCatalogResponse(
    @Json(name = "version") val version: Int? = null,
    @Json(name = "updatedAt") val updatedAt: String? = null,
    @Json(name = "total") val total: Int? = null,
    @Json(name = "items") val items: List<DoubleWallpaperDto>? = null,
    @Json(name = "wallpapers") val wallpapers: List<DoubleWallpaperDto>? = null,
) {
    val resolvedVersion: Int
        get() = version ?: 1




    val resolvedItems: List<DoubleWallpaperDto>
        get() = items.orEmpty().ifEmpty { wallpapers.orEmpty() }
}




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
        val resolvedTitle = title?.trim()?.takeIf { it.isNotEmpty() } ?: (resolvedCategory + " #" + fallbackIndex)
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
