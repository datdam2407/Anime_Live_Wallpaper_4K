package com.example.domain.model

import android.os.Build
import androidx.compose.runtime.Immutable
import java.time.LocalDate
import java.util.TimeZone

/**
 * Chuẩn hóa chuỗi tìm kiếm: "One Piece", "onepiece", "One-Piece" -> "onepiece"
 */
fun String.toSearchKey(): String {
    if (isEmpty()) return ""
    val sb = StringBuilder(length)
    for (i in 0 until length) {
        val ch = this[i].lowercaseChar()
        if (ch in 'a'..'z' || ch in '0'..'9') {
            sb.append(ch)
        }
    }
    return sb.toString()
}

/**
 * Trả về số ngày kể từ epoch (1970-01-01) an toàn cho cả Android 7.0+ (minSdk = 24).
 */
fun currentLocalEpochDay(): Long {
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        LocalDate.now().toEpochDay()
    } else {
        val now = System.currentTimeMillis()
        val offset = TimeZone.getDefault().getOffset(now)
        (now + offset) / 86_400_000L
    }
}

/**
 * Pre-computed index được tạo 1 lần duy nhất trên Dispatchers.Default ngay khi parse JSON.
 * Không chạy Regex lặp lại khi người dùng đang gõ.
 */
@Immutable
data class WallpaperSearchIndex(
    val seriesRaw: String,
    val seriesKey: String,
    val titleRaw: String,
    val titleKey: String,
    val categoryRaw: String,
    val categoryKey: String,
    val tagsRaw: List<String>,
    val tagsKeys: List<String>,
) {
    companion object {
        fun build(
            series: String,
            title: String,
            category: String,
            tags: List<String>,
        ): WallpaperSearchIndex {
            val cleanSeries = series.trim()
            val cleanTitle = title.trim()
            val cleanCategory = category.trim()
            val cleanTags = tags.map { it.trim().removePrefix("#").trim() }.filter { it.isNotEmpty() }
            return WallpaperSearchIndex(
                seriesRaw = cleanSeries.lowercase(),
                seriesKey = cleanSeries.toSearchKey(),
                titleRaw = cleanTitle.lowercase(),
                titleKey = cleanTitle.toSearchKey(),
                categoryRaw = cleanCategory.lowercase(),
                categoryKey = cleanCategory.toSearchKey(),
                tagsRaw = cleanTags.map { it.lowercase() },
                tagsKeys = cleanTags.map { it.toSearchKey() }.filter { it.isNotEmpty() },
            )
        }
    }
}

@Immutable
data class PopularSeriesItem(
    val normalizedKey: String,
    val displayName: String,
    val thumbnailUrl: String,
    val count: Int,
)

@Immutable
data class PopularTagItem(
    val tag: String,
    val count: Int,
)

@Immutable
data class DynamicCategoryItem(
    val id: String,
    val name: String,
    val count: Int,
    val coverUrl: String?,
    val isPinned: Boolean = false,
)

@Immutable
data class SeriesCollectionItem(
    val normalizedKey: String,
    val displayName: String,
    val totalCount: Int,
    val previewWallpapers: List<AppWallpaper>,
    val displayNameLower: String = displayName.lowercase(),
    val displayNameSearchKey: String = displayName.toSearchKey(),
) {
    val overflowBadgeText: String?
        get() = if (totalCount > 4) "+${totalCount - 3}" else null
}

@Immutable
data class StaticCatalogFacets(
    val featuredCarousel: List<AppWallpaper> = emptyList(),
    val popularSeries: List<PopularSeriesItem> = emptyList(),
    val popularTags: List<PopularTagItem> = emptyList(),
    val dynamicCategories: List<DynamicCategoryItem> = emptyList(),
    val allSeriesCollections: List<SeriesCollectionItem> = emptyList(),
    val totalWallpapers: Int = 0,
    val aiArtCoverUrl: String? = null,
)

@Immutable
data class SeriesDetailState(
    val sessionId: Long = 0L,
    val seriesName: String = "",
    val normalizedSeries: String = "",
    val fallbackCategory: String = "",
    val items: List<AppWallpaper> = emptyList(),
    val initialIndex: Int = 0,
)

enum class HomeTab(val label: String) {
    DISCOVER("Discover"),
    ARTWORKS("Artworks"),
    SPATIAL_3D("3D Spatial"),
    LIVE("Live"),
    DOUBLE("Double"),
    MATCHING("Matching"),
    AI_ART("AI Art"),
    RATING("Rating");

    val isComingSoonPlaceholder: Boolean
        get() = false
}

enum class WallpaperColorFilter(val label: String) {
    ORIGINAL("Original"),
    BW("B&W"),
    LORDKELVIN("Lordkelvin"),
    AMARO("Amaro"),
    LOMOFI("Lomofi"),
    XPRO2("Xpro2"),
    BRANNAN("Brannan"),
    HEFE("Hefe"),
}

/**
 * Builds a 4x5 row-major RGBA ColorMatrix array (compatible with both Compose ColorMatrix
 * and android.graphics.ColorMatrix) combining the selected [filter] and [brightness] (0.2f..1.0f).
 */
fun buildWallpaperColorMatrix(
    filter: WallpaperColorFilter,
    brightness: Float = 1.0f,
): FloatArray {
    val b = brightness.coerceIn(0.2f, 1.0f)
    return when (filter) {
        WallpaperColorFilter.ORIGINAL -> floatArrayOf(
            b, 0f, 0f, 0f, 0f,
            0f, b, 0f, 0f, 0f,
            0f, 0f, b, 0f, 0f,
            0f, 0f, 0f, 1f, 0f,
        )

        WallpaperColorFilter.BW -> {
            val r = 0.2126f * b
            val g = 0.7152f * b
            val bl = 0.0722f * b
            floatArrayOf(
                r, g, bl, 0f, 0f,
                r, g, bl, 0f, 0f,
                r, g, bl, 0f, 0f,
                0f, 0f, 0f, 1f, 0f,
            )
        }

        // Lordkelvin: warm golden vintage amber cast with deep shadows
        WallpaperColorFilter.LORDKELVIN -> floatArrayOf(
            1.28f * b, 0.06f * b, 0f, 0f, 16f * b,
            0.04f * b, 1.08f * b, 0f, 0f, 8f * b,
            0f, 0f, 0.74f * b, 0f, -6f * b,
            0f, 0f, 0f, 1f, 0f,
        )

        // Amaro: airy lifted highlights, gentle cool cyan-blue shadow lift
        WallpaperColorFilter.AMARO -> floatArrayOf(
            1.06f * b, 0f, 0.04f * b, 0f, 10f * b,
            0f, 1.08f * b, 0.03f * b, 0f, 12f * b,
            0.03f * b, 0.04f * b, 1.16f * b, 0f, 14f * b,
            0f, 0f, 0f, 1f, 0f,
        )

        // Lomofi: high-contrast punchy film look with rich color saturation
        WallpaperColorFilter.LOMOFI -> {
            val sat = 1.42f
            val contrast = 1.18f
            val scale = contrast * b
            val invSat = 1f - sat
            val sr = invSat * 0.2126f * scale
            val sg = invSat * 0.7152f * scale
            val sb = invSat * 0.0722f * scale
            val offset = (1f - contrast) * 128f * b
            floatArrayOf(
                sr + sat * scale, sg, sb, 0f, offset + 4f * b,
                sr, sg + sat * scale, sb, 0f, offset + 2f * b,
                sr, sg, sb + sat * scale, 0f, offset - 4f * b,
                0f, 0f, 0f, 1f, 0f,
            )
        }

        // Xpro2: cross-processed crisp contrast with warm highlights and cool blue shadow push
        WallpaperColorFilter.XPRO2 -> floatArrayOf(
            1.22f * b, 0f, -0.04f * b, 0f, -6f * b,
            0.02f * b, 1.12f * b, 0.02f * b, 0f, -4f * b,
            -0.02f * b, 0.04f * b, 1.24f * b, 0f, 10f * b,
            0f, 0f, 0f, 1f, 0f,
        )

        // Brannan: moody low-saturation metallic sepia contrast
        WallpaperColorFilter.BRANNAN -> {
            val sat = 0.62f
            val contrast = 1.16f
            val scale = contrast * b
            val invSat = 1f - sat
            val sr = invSat * 0.2126f * scale
            val sg = invSat * 0.7152f * scale
            val sb = invSat * 0.0722f * scale
            val offset = (1f - contrast) * 128f * b
            floatArrayOf(
                (sr + sat * scale) * 1.06f, sg, sb, 0f, offset + 12f * b,
                sr, (sg + sat * scale) * 1.02f, sb, 0f, offset + 6f * b,
                sr, sg, (sb + sat * scale) * 0.94f, 0f, offset + 2f * b,
                0f, 0f, 0f, 1f, 0f,
            )
        }

        // Hefe: rich golden-crimson contrast with warm tones and dark blacks
        WallpaperColorFilter.HEFE -> floatArrayOf(
            1.24f * b, 0.04f * b, 0f, 0f, -4f * b,
            0.02f * b, 1.14f * b, 0f, 0f, -6f * b,
            0f, 0f, 0.88f * b, 0f, -10f * b,
            0f, 0f, 0f, 1f, 0f,
        )
    }
}

fun isIdentityWallpaperColorTransform(
    filter: WallpaperColorFilter,
    brightness: Float,
): Boolean = filter == WallpaperColorFilter.ORIGINAL && brightness >= 0.995f

