package com.example.ui.screens

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.DirectionsCar
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.Landscape
import androidx.compose.material.icons.rounded.LocalCafe
import androidx.compose.material.icons.rounded.LocationCity
import androidx.compose.material.icons.rounded.MenuBook
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Pets
import androidx.compose.material.icons.rounded.RocketLaunch
import androidx.compose.material.icons.rounded.SportsEsports
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import com.example.data.repository.StaticCatalogRepository
import com.example.domain.model.AnimeCatalog
import com.example.domain.model.AppWallpaper
import com.example.domain.model.CategoryCoverCandidate
import com.example.domain.model.LiveCatalogFacets
import com.example.domain.model.LiveTagChip
import com.example.domain.model.StaticCatalogFacets
import com.example.domain.model.toSearchKey

// Unified Dark Mode color system for SearchScreen
internal val SearchCanvas = Color(0xFF0A0A0F)
internal val SearchSurface1 = Color(0xFF15151F)
internal val SearchSurface2 = Color(0xFF1C1C29)
internal val SearchBorder = Color(0xFF252536)
internal val SearchAccent = Color(0xFFE11D48)
internal val SearchTextPrimary = Color(0xFFF4F4F8)
internal val SearchTextMuted = Color(0xFF8E8EA6)
internal val SearchCategoryScrimEnd = Color(0xEB09090E)
internal val SearchNativeAdBg = Color(0xFF13131D)
internal val SearchNativeAdBorder = Color(0xFF232334)

private val SEARCH_EXCLUDED_KEYWORDS = listOf(
    "double",
    "matching",
    "rating",
    "2 friends",
    "3 friends",
    "2_friends",
    "3_friends",
)

internal fun isExcludedSearchKeyword(raw: String?): Boolean {
    val normalized = raw?.trim()?.removePrefix("#")?.trim()?.lowercase().orEmpty()
    if (normalized.isEmpty()) return false
    return SEARCH_EXCLUDED_KEYWORDS.any { banned -> normalized.contains(banned) }
}

@Immutable
data class SearchColorSwatch(
    val id: String,
    val label: String,
    val query: String,
    val color: Color,
    val isSplitMonochrome: Boolean = false,
    val useDarkCheckmark: Boolean = false,
)

val SEARCH_COLOR_SWATCHES: List<SearchColorSwatch> = listOf(
    SearchColorSwatch(
        id = "black",
        label = "Black",
        query = "black",
        color = Color(0xFF0E0E14),
    ),
    SearchColorSwatch(
        id = "bw",
        label = "B&W",
        query = "black and white",
        color = Color(0xFF111118),
        isSplitMonochrome = true,
    ),
    SearchColorSwatch(
        id = "white",
        label = "White",
        query = "white",
        color = Color(0xFFF4F4F8),
        useDarkCheckmark = true,
    ),
    SearchColorSwatch(
        id = "red",
        label = "Red",
        query = "red",
        color = Color(0xFFE11D48),
    ),
    SearchColorSwatch(
        id = "blue",
        label = "Blue",
        query = "blue",
        color = Color(0xFF2563EB),
    ),
    SearchColorSwatch(
        id = "amber",
        label = "Amber",
        query = "amber",
        color = Color(0xFFF59E0B),
        useDarkCheckmark = true,
    ),
    SearchColorSwatch(
        id = "green",
        label = "Green",
        query = "green",
        color = Color(0xFF10B981),
    ),
    SearchColorSwatch(
        id = "teal",
        label = "Teal",
        query = "teal",
        color = Color(0xFF14B8A6),
    ),
)

@Immutable
data class SearchFilterState(
    val submittedQuery: String = "",
    val selectedColor: SearchColorSwatch? = null,
    val selectedSeries: String? = null,
    val selectedTag: String? = null,
    val selectedCategory: String? = null,
    val preferLiveCategory: Boolean = false,
) {
    val hasAnyActiveFilter: Boolean
        get() = submittedQuery.isNotBlank() ||
            selectedColor != null ||
            !selectedSeries.isNullOrBlank() ||
            !selectedTag.isNullOrBlank() ||
            !selectedCategory.isNullOrBlank()
}

@Immutable
internal data class SearchActiveFilterChip(
    val key: String,
    val label: String,
)

internal fun SearchFilterState.toActiveFilterChips(): List<SearchActiveFilterChip> = buildList {
    if (submittedQuery.isNotBlank()) {
        add(SearchActiveFilterChip(key = "query", label = "\"${submittedQuery.trim()}\""))
    }
    selectedColor?.let { color ->
        add(SearchActiveFilterChip(key = "color", label = color.label))
    }
    selectedSeries?.takeIf { it.isNotBlank() }?.let { series ->
        add(SearchActiveFilterChip(key = "series", label = series))
    }
    selectedTag?.takeIf { it.isNotBlank() }?.let { tag ->
        val clean = tag.removePrefix("#")
        add(SearchActiveFilterChip(key = "tag", label = "#$clean"))
    }
    selectedCategory?.takeIf { it.isNotBlank() }?.let { category ->
        add(SearchActiveFilterChip(key = "category", label = category))
    }
}

@Immutable
internal data class SearchPopularSeriesItem(
    val normalizedKey: String,
    val displayName: String,
    val thumbnailUrl: String,
)

@Immutable
internal data class SearchPopularTagItem(
    val tag: String,
    val query: String,
)

@Immutable
internal data class SearchTrendingCategoryItem(
    val id: String,
    val title: String,
    val query: String,
    val clickKeyword: String,
    val coverUrl: String?,
    val isLiveCover: Boolean,
    val icon: ImageVector,
    val gradientStart: Color,
    val gradientEnd: Color,
)

@Immutable
private data class SearchCategoryVisualStyle(
    val icon: ImageVector,
    val gradientStart: Color,
    val gradientEnd: Color,
)

private val SEARCH_CATEGORY_VISUALS: Map<String, SearchCategoryVisualStyle> = mapOf(
    "Anime" to SearchCategoryVisualStyle(Icons.Rounded.AutoAwesome, Color(0xFF4A148C), Color(0xFF140B24)),
    "Games" to SearchCategoryVisualStyle(Icons.Rounded.SportsEsports, Color(0xFF311B92), Color(0xFF0E1028)),
    "City" to SearchCategoryVisualStyle(Icons.Rounded.LocationCity, Color(0xFF0D47A1), Color(0xFF071321)),
    "Cars" to SearchCategoryVisualStyle(Icons.Rounded.DirectionsCar, Color(0xFFB71C1C), Color(0xFF1A0909)),
    "Nature" to SearchCategoryVisualStyle(Icons.Rounded.Landscape, Color(0xFF1B5E20), Color(0xFF071912)),
    "TV & Movies" to SearchCategoryVisualStyle(Icons.Rounded.Movie, Color(0xFF4E342E), Color(0xFF190C12)),
    "Cute" to SearchCategoryVisualStyle(Icons.Rounded.Favorite, Color(0xFFAD1457), Color(0xFF210D1B)),
    "Sci-Fi" to SearchCategoryVisualStyle(Icons.Rounded.RocketLaunch, Color(0xFF004D40), Color(0xFF060B1E)),
    "Abstract" to SearchCategoryVisualStyle(Icons.Rounded.Palette, Color(0xFFE65100), Color(0xFF1B0A22)),
    "Animals" to SearchCategoryVisualStyle(Icons.Rounded.Pets, Color(0xFF5D4037), Color(0xFF14170B)),
    "Comics" to SearchCategoryVisualStyle(Icons.Rounded.MenuBook, Color(0xFF1565C0), Color(0xFF100E24)),
    "Lifestyle" to SearchCategoryVisualStyle(Icons.Rounded.LocalCafe, Color(0xFF6D4C41), Color(0xFF1B1310)),
)

private val SEARCH_TOKEN_SPLIT_REGEX = Regex("[^\\p{L}\\p{N}]+")

private val SEARCH_PROTECTED_STYLE_TAGS = setOf(
    "anime", "amoled", "dark", "light", "aesthetic", "minimal", "minimalist",
    "cute", "kawaii", "cyberpunk", "neon", "fantasy", "pastel", "retro",
    "vaporwave", "lofi", "scifi", "sci-fi", "monochrome", "night", "sunset",
    "sakura", "samurai", "mecha", "chibi", "gothic", "cool", "sad", "epic",
    "calm", "cozy", "nature", "city", "space", "galaxy", "moon", "rain",
    "red", "blue", "pink", "purple", "white", "gold", "crimson", "violet",
    "cyan", "teal", "amber", "green", "girl", "boy", "couple", "portrait",
    "artwork", "illustration", "digital", "ai", "3d", "live", "4k", "hd",
)

private val SEARCH_SERIES_FRAGMENT_STOPWORDS = setOf(
    "solo", "leveling", "hero", "academia", "shadow", "arise", "bleach",
    "piece", "clover", "slayer", "kaisen", "jujutsu", "chainsaw", "titan",
    "ghoul", "naruto", "sasuke", "goku", "vegeta", "luffy", "zoro", "gojo",
    "sukuna", "jinwoo", "sung", "tanjiro", "nezuko", "ichigo", "frieren",
    "eminence", "overlord", "midoriya", "bakugo", "todoroki", "deku", "asta",
    "eren", "levi", "mikasa", "kaneki", "denji", "makima", "anya", "yor",
)

internal fun buildSearchPopularSeries(
    staticFacets: StaticCatalogFacets,
    liveFacets: LiveCatalogFacets,
): List<SearchPopularSeriesItem> {
    val collectionsByKey = staticFacets.allSeriesCollections.associateBy { it.normalizedKey }
    val collectionsByName = staticFacets.allSeriesCollections.associateBy { it.displayName.trim().lowercase() }
    val seen = HashSet<String>()
    val result = ArrayList<SearchPopularSeriesItem>(12)

    // Primary source: staticFacets.allSeriesCollections (real series thumbnails & names)
    staticFacets.allSeriesCollections
        .asSequence()
        .filterNot { it.normalizedKey == StaticCatalogRepository.OTHER_SERIES_KEY || isExcludedSearchKeyword(it.displayName) }
        .sortedByDescending { it.totalCount }
        .forEach { col ->
            val key = col.normalizedKey.ifBlank { col.displayName.toSearchKey() }
            if (key.isEmpty() || !seen.add(key)) return@forEach
            val thumb = col.previewWallpapers.firstOrNull { it.thumbnailUrl.isNotBlank() }?.thumbnailUrl
                ?: col.previewWallpapers.firstOrNull { it.imageUrl.isNotBlank() }?.imageUrl
                ?: ""
            result.add(
                SearchPopularSeriesItem(
                    normalizedKey = key,
                    displayName = col.displayName,
                    thumbnailUrl = thumb,
                ),
            )
        }

    // Secondary: staticFacets.popularSeries
    staticFacets.popularSeries.forEach { series ->
        if (isExcludedSearchKeyword(series.displayName)) return@forEach
        val key = series.normalizedKey.ifBlank { series.displayName.toSearchKey() }
        if (key.isEmpty() || key == StaticCatalogRepository.OTHER_SERIES_KEY || !seen.add(key)) return@forEach
        val col = collectionsByKey[key] ?: collectionsByName[series.displayName.trim().lowercase()]
        val thumb = col?.previewWallpapers?.firstOrNull()?.let { it.thumbnailUrl.ifBlank { it.imageUrl } }
            ?: series.thumbnailUrl
        result.add(
            SearchPopularSeriesItem(
                normalizedKey = key,
                displayName = series.displayName,
                thumbnailUrl = thumb,
            ),
        )
    }

    // Fallback: liveFacets.series if static catalog has not hydrated yet
    if (result.isEmpty()) {
        liveFacets.series.filter { it.count > 0 && !isExcludedSearchKeyword(it.label) }.forEach { liveSeries ->
            val key = liveSeries.query.toSearchKey()
            if (key.isEmpty() || !seen.add(key)) return@forEach
            val col = collectionsByKey[key]
            val thumb = col?.previewWallpapers?.firstOrNull()?.let { it.thumbnailUrl.ifBlank { it.imageUrl } }
                ?: ""
            result.add(
                SearchPopularSeriesItem(
                    normalizedKey = key,
                    displayName = liveSeries.label,
                    thumbnailUrl = thumb,
                ),
            )
        }
    }

    return result.take(12)
}

internal fun filterSearchPopularTags(
    staticFacets: StaticCatalogFacets,
    liveFacets: LiveCatalogFacets,
    verifiedStaticTags: List<LiveTagChip>,
): List<SearchPopularTagItem> {
    val seriesTokens = HashSet<String>(SEARCH_SERIES_FRAGMENT_STOPWORDS)
    fun recordSeries(name: String) {
        val lower = name.trim().lowercase()
        if (lower.isEmpty()) return
        seriesTokens.add(lower)
        val compact = lower.replace(SEARCH_TOKEN_SPLIT_REGEX, "")
        if (compact.length >= 2) seriesTokens.add(compact)
        lower.split(SEARCH_TOKEN_SPLIT_REGEX)
            .filter { it.length >= 2 }
            .forEach { seriesTokens.add(it) }
    }
    staticFacets.popularSeries.forEach { recordSeries(it.displayName) }
    staticFacets.allSeriesCollections.forEach { recordSeries(it.displayName) }
    liveFacets.series.forEach { recordSeries(it.label) }

    val seen = HashSet<String>()
    val result = ArrayList<SearchPopularTagItem>(16)

    fun consider(rawTag: String) {
        if (result.size >= 16) return
        val clean = rawTag.trim().removePrefix("#").trim()
        val lower = clean.lowercase()
        val compact = lower.replace(SEARCH_TOKEN_SPLIT_REGEX, "")
        if (lower.isEmpty() || compact.length < 2) return
        if (isExcludedSearchKeyword(clean)) return
        val isProtected = lower in SEARCH_PROTECTED_STYLE_TAGS || compact in SEARCH_PROTECTED_STYLE_TAGS
        if (!isProtected) {
            if (lower in seriesTokens || compact in seriesTokens) return
            val tokens = lower.split(SEARCH_TOKEN_SPLIT_REGEX).filter { it.isNotEmpty() }
            if (tokens.any { it in seriesTokens }) return
        }
        if (seen.add(lower)) {
            result.add(
                SearchPopularTagItem(
                    tag = clean,
                    query = clean,
                ),
            )
        }
    }

    staticFacets.popularTags.forEach { item -> consider(item.tag) }
    liveFacets.displayTags.ifEmpty { liveFacets.tags }.forEach { chip -> consider(chip.query) }
    verifiedStaticTags.forEach { chip -> consider(chip.query) }

    return result
}

internal fun buildSearchTrendingCategories(
    categoryCovers: Map<String, CategoryCoverCandidate>,
    staticFacets: StaticCatalogFacets,
    liveFacets: LiveCatalogFacets,
    trendingBanners: List<AppWallpaper>,
): List<SearchTrendingCategoryItem> {
    val staticCoversByKey = staticFacets.dynamicCategories.associate { it.name.toSearchKey() to it.coverUrl }
    val liveCoversByKey = liveFacets.categories.associate { it.label.toSearchKey() to it.coverUrl }
    val fallbackAnimeLiveCover = liveFacets.categories.firstOrNull()?.coverUrl
    val fallbackAnimeStaticCover = trendingBanners.firstOrNull()?.thumbnailUrl?.takeIf { it.isNotBlank() }

    return AnimeCatalog.exploreCategories
        .filterNot { isExcludedSearchKeyword(it.title) || isExcludedSearchKeyword(it.query) }
        .map { topic ->
        val key = topic.title.toSearchKey()
        val visual = SEARCH_CATEGORY_VISUALS[topic.title] ?: SearchCategoryVisualStyle(
            icon = Icons.Rounded.AutoAwesome,
            gradientStart = Color(0xFF4A148C),
            gradientEnd = Color(0xFF0E0B1A),
        )
        val chosen = categoryCovers[topic.title]
        val isAnime = topic.title.equals("Anime", ignoreCase = true)
        val resolvedCover = chosen?.imageUrl
            ?: staticCoversByKey[key]?.takeIf { it.isNotBlank() }
            ?: liveCoversByKey[key]?.takeIf { it.isNotBlank() }
            ?: if (isAnime) (fallbackAnimeLiveCover ?: fallbackAnimeStaticCover) else null
        val isLive = chosen?.isLive ?: (liveCoversByKey[key] != null && chosen == null && staticCoversByKey[key].isNullOrBlank())
        val clickKeyword = chosen?.liveKeyword ?: topic.title

        SearchTrendingCategoryItem(
            id = key,
            title = topic.title,
            query = topic.query,
            clickKeyword = clickKeyword,
            coverUrl = resolvedCover,
            isLiveCover = isLive,
            icon = visual.icon,
            gradientStart = visual.gradientStart,
            gradientEnd = visual.gradientEnd,
        )
    }
}
