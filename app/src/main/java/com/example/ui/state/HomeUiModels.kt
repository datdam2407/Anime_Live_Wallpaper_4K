package com.example.ui.state

import android.app.Application
import androidx.compose.runtime.Immutable
import coil.imageLoader
import coil.request.CachePolicy
import coil.request.ImageRequest
import coil.size.Precision
import coil.size.Scale
import com.example.data.repository.WallpaperRepository
import com.example.domain.model.AnimeCategory
import com.example.domain.model.AppWallpaper
import com.example.domain.model.DoubleFilterMode
import com.example.domain.model.DoubleWallpaperItem
import com.example.domain.model.HomeTab
import com.example.domain.model.LiveCatalogFacets
import com.example.domain.model.LiveFilterState
import com.example.domain.model.LiveSearchSuggestion
import com.example.domain.model.LiveTagChip
import com.example.domain.model.MatchingFilterTab
import com.example.domain.model.MatchingWallpaperItem
import com.example.domain.model.SpatialWallpaperItem
import com.example.domain.model.StaticFilterState
import com.example.domain.model.WallpaperFilter
import com.example.domain.model.WallpaperTarget
import java.io.File

@Immutable
sealed interface FeedStatus {
    data object Loading : FeedStatus
    data class Success(val items: List<AppWallpaper>) : FeedStatus
    data class Error(val message: String) : FeedStatus
}

@Immutable
data class CollectionChipItem(
    val label: String,
    val query: String,
    val isTag: Boolean,
)

@Immutable
data class HomeUiState(
    val activeQuery: String = WallpaperRepository.HOME_TRENDING_KEY,
    val searchInput: String = "",
    val selectedTab: HomeTab = HomeTab.DISCOVER,
    val isLiveTab: Boolean = false,
    val discoverItems: List<AppWallpaper> = emptyList(),
    val artworksItems: List<AppWallpaper> = emptyList(),
    val liveItems: List<AppWallpaper> = emptyList(),
    val aiArtItems: List<AppWallpaper> = emptyList(),
    val ratingItems: List<AppWallpaper> = emptyList(),
    val doubleFilterMode: DoubleFilterMode = DoubleFilterMode.POPULAR,
    val doubleWallpapers: List<DoubleWallpaperItem> = emptyList(),
    val matchingFilterTab: MatchingFilterTab = MatchingFilterTab.HOT,
    val matchingWallpapers: List<MatchingWallpaperItem> = emptyList(),
    val spatialWallpapers: List<SpatialWallpaperItem> = emptyList(),
    val selectedPopularSeriesKey: String? = null,
    val liveHighlightCoverUrl: String? = null,
    val liveFilter: LiveFilterState = LiveFilterState(),
    val staticFilter: StaticFilterState = StaticFilterState(),
    val isActiveColorSearch: Boolean = false,
    val hiddenEmptyStaticCategories: Set<String> = emptySet(),
    val verifiedStaticTags: List<LiveTagChip> = emptyList(),
    val liveTotalCount: Int? = null,
    val filter: WallpaperFilter = WallpaperFilter(),
    val feedStatus: FeedStatus = FeedStatus.Loading,
    val trendingBanners: List<AppWallpaper> = emptyList(),
    val bannerMessage: String? = null,
    val isRefreshing: Boolean = false,
    val currentPage: Int = 1,
    val hasMore: Boolean = true,
    val isLoadingMore: Boolean = false,
    val isSplashPreloadComplete: Boolean = false,
    val liveCatalogFacets: LiveCatalogFacets = LiveCatalogFacets(),
    val staticTagRotationVersion: Int = 0,
    val searchSuggestions: List<LiveSearchSuggestion> = emptyList(),
    val scrollToTopSignal: Int = 0,
) {
    val spatialItems: List<SpatialWallpaperItem> get() = spatialWallpapers
    val doubleItems: List<DoubleWallpaperItem> get() = doubleWallpapers
    val matchingItems: List<MatchingWallpaperItem> get() = matchingWallpapers

    fun itemsForGridTab(tab: HomeTab): List<AppWallpaper> = when (tab) {
        HomeTab.DISCOVER -> discoverItems
        HomeTab.ARTWORKS -> artworksItems
        HomeTab.LIVE -> liveItems
        HomeTab.AI_ART -> aiArtItems
        HomeTab.RATING -> ratingItems
        else -> emptyList()
    }

    fun withTabItems(tab: HomeTab, items: List<AppWallpaper>): HomeUiState = when (tab) {
        HomeTab.DISCOVER -> copy(discoverItems = items)
        HomeTab.ARTWORKS -> copy(artworksItems = items)
        HomeTab.LIVE -> copy(liveItems = items)
        HomeTab.AI_ART -> copy(aiArtItems = items)
        HomeTab.RATING -> copy(ratingItems = items)
        else -> this
    }
}

@Immutable
data class DetailActionState(
    val isProcessingAction: Boolean = false,
    val processingLabel: String? = null,
    val liveDownloadProgress: Int? = null,
    val appliedSuccessTarget: String? = null,
)

@Immutable
data class CollectionDetailState(
    val category: AnimeCategory? = null,
    val items: List<AppWallpaper> = emptyList(),
    val totalCount: Int = 0,
    val currentPage: Int = 1,
    val hasMore: Boolean = false,
    val isLoadingInitial: Boolean = false,
    val isLoadingMore: Boolean = false,
)

sealed interface UiEvent {
    data class ShowMessage(val text: String) : UiEvent
    data class LaunchLiveWallpaperChooser(val target: WallpaperTarget = WallpaperTarget.BOTH) : UiEvent
    data class LaunchSpatialLiveWallpaperChooser(
        val targetServiceClassName: String? = null,
    ) : UiEvent
    data class LaunchWallpaperRequestEmail(
        val targetEmail: String,
        val userEmail: String,
        val content: String,
    ) : UiEvent
    data object WallpaperApplied : UiEvent
    data class ShareImageFile(
        val file: File,
        val title: String,
        val partLabel: String,
    ) : UiEvent
    data class LaunchSystemWallpaperAttach(
        val file: File,
        val title: String,
    ) : UiEvent
}

/**
 * Interleaves 1 Live, 1 3D Spatial, and 1 AI Art wallpaper into the Discover feed
 * after every [interval] Artworks items while preventing duplicate IDs.
 */
internal fun interleaveDiscoverFeed(
    artworks: List<AppWallpaper>,
    liveItems: List<AppWallpaper>,
    spatialItems: List<AppWallpaper>,
    aiArtItems: List<AppWallpaper>,
    interval: Int = 5,
    pageOffset: Int = 0,
): List<AppWallpaper> {
    if (artworks.isEmpty()) return artworks
    val safeInterval = interval.coerceAtLeast(1)
    val slotsPerPage = (artworks.size / safeInterval).coerceAtLeast(1)
    var liveIdx = pageOffset * slotsPerPage
    var spatialIdx = pageOffset * slotsPerPage
    var aiArtIdx = pageOffset * slotsPerPage

    val seenIds = HashSet<String>(artworks.size + slotsPerPage * 3)
    val result = ArrayList<AppWallpaper>(artworks.size + slotsPerPage * 3)

    fun nextDistinct(pool: List<AppWallpaper>, startIndex: Int): Pair<AppWallpaper?, Int> {
        if (pool.isEmpty()) return null to startIndex
        var cursor = startIndex
        var attempts = 0
        while (attempts < pool.size) {
            val candidate = pool[cursor % pool.size]
            cursor += 1
            attempts += 1
            if (seenIds.add(candidate.id)) {
                return candidate to cursor
            }
        }
        return null to cursor
    }

    var artworksInChunk = 0
    for (artwork in artworks) {
        if (seenIds.add(artwork.id)) {
            result.add(artwork)
            artworksInChunk += 1
        }
        if (artworksInChunk >= safeInterval) {
            artworksInChunk = 0
            val (livePick, nextLive) = nextDistinct(liveItems, liveIdx)
            liveIdx = nextLive
            if (livePick != null) result.add(livePick)

            val (spatialPick, nextSpatial) = nextDistinct(spatialItems, spatialIdx)
            spatialIdx = nextSpatial
            if (spatialPick != null) result.add(spatialPick)

            val (aiPick, nextAi) = nextDistinct(aiArtItems, aiArtIdx)
            aiArtIdx = nextAi
            if (aiPick != null) result.add(aiPick)
        }
    }
    return result
}

internal fun enqueueCoilImageWarmup(
    app: Application,
    urls: List<String>,
    widthPx: Int = 540,
    heightPx: Int = 960,
    exactPrecision: Boolean = false,
) {
    val loader = app.imageLoader
    urls.asSequence()
        .filter { it.isNotBlank() }
        .distinct()
        .take(12)
        .forEach { url ->
            val request = ImageRequest.Builder(app)
                .data(url)
                .size(widthPx, heightPx)
                .precision(if (exactPrecision) Precision.EXACT else Precision.INEXACT)
                .scale(Scale.FILL)
                .memoryCachePolicy(CachePolicy.ENABLED)
                .diskCachePolicy(CachePolicy.ENABLED)
                .build()
            loader.enqueue(request)
        }
}
