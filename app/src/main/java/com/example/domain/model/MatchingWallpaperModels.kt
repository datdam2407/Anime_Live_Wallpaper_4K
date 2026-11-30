package com.example.domain.model

import androidx.compose.runtime.Immutable
import com.example.data.remote.StaticCatalogItemDto
import com.squareup.moshi.Json
import com.squareup.moshi.JsonClass

enum class MatchingFilterTab(
    val label: String,
    val tagKey: String,
) {
    HOT("Hot", "hot"),
    NEW("New", "new"),
    COUPLE("Couple", "couple"),
    TWO_FRIENDS("2 Friends", "2_friends"),
    THREE_FRIENDS("3 Friends", "3_friends");

    companion object {
        fun displayLabelForGroupType(groupType: String): String {
            return when (groupType.trim().lowercase()) {
                "couple" -> COUPLE.label
                "2_friends", "2-friends", "2friends", "two_friends" -> TWO_FRIENDS.label
                "3_friends", "3-friends", "3friends", "three_friends" -> THREE_FRIENDS.label
                else -> groupType.trim().replace('_', ' ').replace('-', ' ').replaceFirstChar { it.uppercase() }
            }
        }
    }
}

@Immutable
data class MatchingPart(
    val label: String,
    val thumbUrl: String,
    val fullUrl: String,
)

@Immutable
data class MatchingWallpaperItem(
    val id: String,
    val title: String,
    val groupType: String,
    val isHot: Boolean,
    val addedAt: String,
    val parts: List<MatchingPart>,
    val category: String = "Matching",
    val tags: List<String> = emptyList(),
    val phoneCount: Int = parts.size,
    val width: Int = 2160,
    val height: Int = 3840,
    val sizeMb: Double = 0.0,
    val dominantColor: String? = null,
    val tone: String? = null,
) {
    val phoneCountBadge: String
        get() {
            val count = maxOf(phoneCount, parts.size)
            return if (count >= 3) "$count Phones" else "2 Phones"
        }

    val groupDisplayLabel: String
        get() = MatchingFilterTab.displayLabelForGroupType(groupType)

    fun hasTag(tagKey: String): Boolean {
        val target = tagKey.trim().lowercase()
        if (target.isEmpty()) return false
        return tags.any { it.equals(target, ignoreCase = true) }
    }

    /**
     * Converts a single part of this Matching set into an [AppWallpaper] so it can open
     * directly inside `SetupWallpaperScreen` or be saved via `MediaDownloadManager`.
     */
    fun toAppWallpaper(partIndex: Int): AppWallpaper {
        val safeIndex = partIndex.coerceIn(0, (parts.size - 1).coerceAtLeast(0))
        val part = parts.getOrNull(safeIndex)
        val full = part?.fullUrl?.ifBlank { part.thumbUrl }.orEmpty()
        val thumb = part?.thumbUrl?.ifBlank { part.fullUrl }.orEmpty()
        val partLabel = part?.label?.ifBlank { "Phone ${safeIndex + 1}" } ?: "Phone 1"
        val mergedTags = buildList {
            add("matching")
            if (groupType.isNotBlank()) add(groupType.lowercase())
            tags.forEach { if (it.isNotBlank()) add(it.lowercase()) }
        }.distinct()
        return AppWallpaper(
            id = "matching_${id}_p${safeIndex + 1}",
            title = "$title — $partLabel",
            animeSeries = title.ifBlank { "Matching" },
            category = category.ifBlank { "Matching" },
            width = width.takeIf { it > 0 } ?: 2160,
            height = height.takeIf { it > 0 } ?: 3840,
            imageUrl = full,
            thumbnailUrl = thumb,
            isLive = false,
            tags = mergedTags,
            normalizedSeries = title.toSearchKey(),
        )
    }
}

@JsonClass(generateAdapter = true)
data class MatchingCatalogResponse(
    @Json(name = "version") val version: Int = 1,
    @Json(name = "updatedAt") val updatedAt: String? = null,
    @Json(name = "total") val total: Int? = null,
    @Json(name = "filterTags") val filterTags: List<String>? = null,
    @Json(name = "wallpapers") val wallpapers: List<MatchingWallpaperDto> = emptyList(),
)

@JsonClass(generateAdapter = true)
data class MatchingImageDto(
    @Json(name = "thumbUrl") val thumbUrl: String? = null,
    @Json(name = "fullUrl") val fullUrl: String? = null,
) {
    fun toDomain(partNumber: Int): MatchingPart? {
        val resolvedThumb = StaticCatalogItemDto.normalizeR2MediaUrl(thumbUrl)
            ?: return null
        val resolvedFull = StaticCatalogItemDto.normalizeR2MediaUrl(fullUrl)
            ?: resolvedThumb
        return MatchingPart(
            label = "Phone $partNumber",
            thumbUrl = resolvedThumb,
            fullUrl = resolvedFull,
        )
    }
}

@JsonClass(generateAdapter = true)
data class MatchingWallpaperDto(
    @Json(name = "id") val id: String? = null,
    @Json(name = "title") val title: String? = null,
    @Json(name = "category") val category: String? = null,
    @Json(name = "tags") val tags: List<String>? = null,
    @Json(name = "phoneCount") val phoneCount: Int? = null,
    @Json(name = "images") val images: List<MatchingImageDto>? = null,
    @Json(name = "width") val width: Int? = null,
    @Json(name = "height") val height: Int? = null,
    @Json(name = "sizeMb") val sizeMb: Double? = null,
    @Json(name = "dominantColor") val dominantColor: String? = null,
    @Json(name = "tone") val tone: String? = null,
    @Json(name = "addedAt") val addedAt: String? = null,
) {
    fun toDomain(fallbackIndex: Int): MatchingWallpaperItem? {
        val rawImages = images
        if (rawImages.isNullOrEmpty() || rawImages.any { it.thumbUrl.isNullOrBlank() }) {
            return null
        }
        val mappedParts = rawImages.mapIndexedNotNull { idx, dto ->
            dto.toDomain(idx + 1)
        }
        if (mappedParts.size < 2) return null

        val normalizedTags = tags.orEmpty()
            .map { it.trim().lowercase() }
            .filter { it.isNotEmpty() }
            .distinct()

        val resolvedPhoneCount = phoneCount?.takeIf { it >= 2 } ?: mappedParts.size
        val resolvedGroupType = when {
            normalizedTags.any {
                it == "3_friends" || it == "3-friends" || it == "3friends" || it == "three_friends"
            } || resolvedPhoneCount >= 3 || mappedParts.size >= 3 -> MatchingFilterTab.THREE_FRIENDS.tagKey
            normalizedTags.any { it == "couple" } -> MatchingFilterTab.COUPLE.tagKey
            normalizedTags.any {
                it == "2_friends" || it == "2-friends" || it == "2friends" || it == "two_friends"
            } -> MatchingFilterTab.TWO_FRIENDS.tagKey
            else -> MatchingFilterTab.TWO_FRIENDS.tagKey
        }

        val resolvedId = id?.trim()?.takeIf { it.isNotEmpty() } ?: "matching_$fallbackIndex"
        val resolvedTitle = title?.trim()?.takeIf { it.isNotEmpty() }
            ?: "${MatchingFilterTab.displayLabelForGroupType(resolvedGroupType)} Set #$fallbackIndex"
        val resolvedCategory = category?.trim()?.takeIf { it.isNotEmpty() } ?: "Matching"
        val resolvedAddedAt = addedAt?.trim().orEmpty()

        return MatchingWallpaperItem(
            id = resolvedId,
            title = resolvedTitle,
            groupType = resolvedGroupType,
            isHot = normalizedTags.contains(MatchingFilterTab.HOT.tagKey),
            addedAt = resolvedAddedAt,
            parts = mappedParts,
            category = resolvedCategory,
            tags = normalizedTags,
            phoneCount = resolvedPhoneCount,
            width = width?.takeIf { it > 0 } ?: 2160,
            height = height?.takeIf { it > 0 } ?: 3840,
            sizeMb = sizeMb?.takeIf { it >= 0.0 } ?: 0.0,
            dominantColor = dominantColor?.trim()?.takeIf { it.isNotEmpty() },
            tone = tone?.trim()?.takeIf { it.isNotEmpty() },
        )
    }
}
