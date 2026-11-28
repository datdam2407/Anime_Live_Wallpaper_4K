package com.example.data.remote

import com.squareup.moshi.JsonClass

@JsonClass(generateAdapter = true)
data class StaticCatalogResponse(
    val version: Int? = 1,
    val updatedAt: String? = null,
    val total: Int? = null,
    val categories: List<String>? = null,
    val popularSeries: List<StaticPopularSeriesDto>? = null,
    val popularTags: List<String>? = null,
    val wallpapers: List<StaticCatalogItemDto>? = null,
    val items: List<StaticCatalogItemDto>? = null,
) {
    fun resolvedItems(): List<StaticCatalogItemDto> {
        return wallpapers?.takeIf { it.isNotEmpty() }
            ?: items?.takeIf { it.isNotEmpty() }
            ?: emptyList()
    }
}

@JsonClass(generateAdapter = true)
data class StaticPopularSeriesDto(
    val name: String? = null,
    val seriesKey: String? = null,
    val count: Int? = null,
    val thumbUrl: String? = null,
)

@JsonClass(generateAdapter = true)
data class StaticCatalogItemDto(
    val id: String? = null,
    val slug: String? = null,
    val title: String? = null,
    val category: String? = null,
    val series: String? = null,
    val seriesKey: String? = null,
    val searchKey: String? = null,
    val tags: List<String>? = null,
    val thumbUrl: String? = null,
    val previewUrl: String? = null,
    val fullUrl: String? = null,
    val sizeMb: Double? = null,
    val width: Int? = null,
    val height: Int? = null,
    val dominantColor: String? = null,
    val tone: String? = null,
    val addedAt: String? = null,
    val imageUrl: String? = null,
    val thumbnailUrl: String? = null,
) {
    fun resolvedId(): String {
        val candidate = id?.trim().orEmpty().ifEmpty { slug?.trim().orEmpty() }
        if (candidate.isNotEmpty()) return candidate
        val fallbackUrl = resolvedImageUrl().orEmpty()
        return if (fallbackUrl.isNotEmpty()) "r2_${fallbackUrl.hashCode().toUInt()}" else ""
    }

    fun resolvedThumbnailUrl(): String? = normalizeR2MediaUrl(
        thumbUrl?.trim()?.takeIf { it.isNotEmpty() }
            ?: thumbnailUrl?.trim()?.takeIf { it.isNotEmpty() }
            ?: previewUrl?.trim()?.takeIf { it.isNotEmpty() },
    ) ?: resolvedImageUrl()

    fun resolvedImageUrl(): String? = normalizeR2MediaUrl(
        fullUrl?.trim()?.takeIf { it.isNotEmpty() }
            ?: previewUrl?.trim()?.takeIf { it.isNotEmpty() }
            ?: imageUrl?.trim()?.takeIf { it.isNotEmpty() },
    )

    companion object {
        private val MULTI_SLASH_REGEX = Regex("/{2,}")

        internal fun normalizeR2MediaUrl(raw: String?): String? {
            val trimmed = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
            val upgraded = if (trimmed.startsWith("http://", ignoreCase = true)) {
                "https://" + trimmed.substring(7)
            } else {
                trimmed
            }
            val schemeIdx = upgraded.indexOf("://")
            val collapsed = if (schemeIdx > 0) {
                val afterSchemeIdx = schemeIdx + 3
                if (upgraded.indexOf("//", startIndex = afterSchemeIdx) >= 0) {
                    val scheme = upgraded.substring(0, afterSchemeIdx)
                    val rest = upgraded.substring(afterSchemeIdx).replace(MULTI_SLASH_REGEX, "/")
                    scheme + rest
                } else {
                    upgraded
                }
            } else {
                upgraded
            }
            return if (collapsed.indexOf(' ') >= 0) collapsed.replace(" ", "%20") else collapsed
        }
    }
}
