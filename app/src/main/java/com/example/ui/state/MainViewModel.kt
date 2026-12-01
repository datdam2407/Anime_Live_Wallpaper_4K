package com.example.ui.state

import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import coil.imageLoader
import coil.request.CachePolicy
import coil.request.ImageRequest
import coil.size.Precision
import coil.size.Scale
import com.example.KuroWallApplication
import com.example.core.util.UserFacingErrorMapper
import com.example.data.local.UserSettings
import com.example.data.remote.NetworkModule
import com.example.data.repository.ColorBucketMask
import com.example.data.repository.WallpaperRepository
import com.kuroanimelivewallpapers.app.BuildConfig
import com.example.domain.model.AnimeCatalog
import com.example.domain.model.AnimeCategory
import com.example.domain.model.AnimeSeriesPreview
import com.example.domain.model.AppWallpaper
import com.example.domain.model.CategoryCoverCandidate
import com.example.domain.model.CrossTabSearchSync
import com.example.domain.model.DoubleFilterMode
import com.example.domain.model.DoubleWallpaperItem
import com.example.domain.model.FacetType
import com.example.domain.model.HomeTab
import com.example.domain.model.LiveCatalogFacets
import com.example.domain.model.LiveFilterState
import com.example.domain.model.LiveSearchSuggestion
import com.example.domain.model.LiveTagChip
import com.example.domain.model.MatchingFilterTab
import com.example.domain.model.MatchingWallpaperItem
import com.example.domain.model.ResolutionTier
import com.example.domain.model.SearchSuggestionType
import com.example.domain.model.SeriesCollectionItem
import com.example.domain.model.SeriesDetailState
import com.example.domain.model.SpatialWallpaperItem
import com.example.domain.model.StaticCatalogFacets
import com.example.domain.model.StaticFilterState
import com.example.domain.model.WallpaperColorFilter
import com.example.domain.model.WallpaperFilter
import com.example.domain.model.WallpaperTarget
import com.example.domain.model.buildWallpaperColorMatrix
import com.example.domain.model.isIdentityWallpaperColorTransform
import com.example.spatial.SpatialWallpaperStorage
import com.example.ui.components.CURATED_STATIC_TAGS
import com.example.ui.components.SidebarCategoryItem
import com.example.ui.components.SidebarCategoryOrder
import com.example.ui.screens.SearchFilterState
import com.example.ui.screens.isDoubleFavorite
import com.example.ui.screens.isExcludedSearchKeyword
import com.example.ui.screens.isMatchingFavorite
import com.example.util.MediaDownloadManager
import okhttp3.Request
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap
import kotlin.random.Random

sealed interface FeedStatus {
    data object Loading : FeedStatus
    data class Success(val items: List<AppWallpaper>) : FeedStatus
    data class Error(val message: String) : FeedStatus
}

data class CollectionChipItem(
    val label: String,
    val query: String,
    val isTag: Boolean,
)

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
    val isProcessingAction: Boolean = false,
    val processingLabel: String? = null,
    val liveDownloadProgress: Int? = null,
    val appliedSuccessTarget: String? = null,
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

data class DetailActionState(
    val isProcessingAction: Boolean = false,
    val processingLabel: String? = null,
    val liveDownloadProgress: Int? = null,
    val appliedSuccessTarget: String? = null,
)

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
    data object LaunchSpatialLiveWallpaperChooser : UiEvent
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

@OptIn(FlowPreview::class)
class MainViewModel(application: Application) : AndroidViewModel(application) {
    private val container = (application as KuroWallApplication).container
    private val repository = container.wallpaperRepository
    private val liveWallpaperRepository = container.liveWallpaperRepository
    private val doubleWallpaperRepository = container.doubleWallpaperRepository
    private val matchingWallpaperRepository = container.matchingWallpaperRepository
    private val spatialWallpaperRepository = container.spatialWallpaperRepository
    private val ratingWallpaperRepository = container.ratingWallpaperRepository
    private val aiWallpaperRepository = container.aiWallpaperRepository
    private val mediaDownloadManager = container.mediaDownloadManager
    private val settingsStore = container.settingsDataStore
    private val bitmapCropper = container.bitmapCropper

    private val _rawState = MutableStateFlow(HomeUiState())
    private val _isSplashPreloadComplete = MutableStateFlow(false)
    val isSplashPreloadComplete: StateFlow<Boolean> = _isSplashPreloadComplete.asStateFlow()
    private val _categories = MutableStateFlow(AnimeCatalog.allTwoHundred)
    private val _categoryFilterText = MutableStateFlow("")
    private var feedJob: Job? = null
    private var loadMoreJob: Job? = null
    private var searchDebounceJob: Job? = null
    private var searchSuggestionJob: Job? = null
    private var searchCoverWarmupJob: Job? = null
    private var searchReshuffleJob: Job? = null
    private var categoryPreviewJob: Job? = null
    private val categoryPreviewSemaphore = kotlinx.coroutines.sync.Semaphore(permits = 3)
    private val inFlightCategoryPreviewIds = ConcurrentHashMap.newKeySet<String>()
    private val verifiedStaticTagsByScope = ConcurrentHashMap<String, LinkedHashMap<String, LiveTagChip>>()
    private val emptyStaticTagsByScope = ConcurrentHashMap<String, MutableSet<String>>()
    private var collectionDetailJob: Job? = null
    private var collectionLoadMoreJob: Job? = null
    private var lastManualRefreshTriggeredAtMs = 0L
    private var lastSearchReshuffleAtMs = 0L
    private val categoryStaticPools = ConcurrentHashMap<String, List<String>>()
    private val _searchCategoryCovers = MutableStateFlow<Map<String, CategoryCoverCandidate>>(emptyMap())
    val searchCategoryCovers: StateFlow<Map<String, CategoryCoverCandidate>> = _searchCategoryCovers.asStateFlow()
    private val _searchDoubleBannerPreviewUrl = MutableStateFlow<String?>(null)
    val searchDoubleBannerPreviewUrl: StateFlow<String?> = _searchDoubleBannerPreviewUrl.asStateFlow()
    private val _animeCategoryPreviews = MutableStateFlow<Map<String, AnimeSeriesPreview>>(emptyMap())
    val animeCategoryPreviews: StateFlow<Map<String, AnimeSeriesPreview>> = _animeCategoryPreviews.asStateFlow()
    private val _collectionDetailState = MutableStateFlow(CollectionDetailState())
    val collectionDetailState: StateFlow<CollectionDetailState> = _collectionDetailState.asStateFlow()
    private val _events = MutableSharedFlow<UiEvent>(extraBufferCapacity = 16)
    val events: SharedFlow<UiEvent> = _events.asSharedFlow()

    val favoriteIds: StateFlow<Set<String>> = repository.observeFavoriteIds()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptySet())

    val favorites: StateFlow<List<AppWallpaper>> = repository.observeFavorites()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val settings: StateFlow<UserSettings> = settingsStore.settingsFlow
        .stateIn(viewModelScope, SharingStarted.Eagerly, UserSettings())

    val recentSearches: StateFlow<List<String>> = settingsStore.settingsFlow
        .map { it.recentSearches }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    // Expose _rawState directly without cloning lists on every favorite toggle;
    // favorite state is observed independently at the item level.
    val homeState: StateFlow<HomeUiState> = _rawState.asStateFlow()

    val searchLiveFacets: StateFlow<LiveCatalogFacets> = _rawState
        .map { it.liveCatalogFacets }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), LiveCatalogFacets())

    val searchVerifiedStaticTags: StateFlow<List<LiveTagChip>> = _rawState
        .map { it.verifiedStaticTags }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val searchTrendingBanners: StateFlow<List<AppWallpaper>> = _rawState
        .map { it.trendingBanners }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val detailActionState: StateFlow<DetailActionState> = _rawState
        .map {
            DetailActionState(
                isProcessingAction = it.isProcessingAction,
                processingLabel = it.processingLabel,
                liveDownloadProgress = it.liveDownloadProgress,
                appliedSuccessTarget = it.appliedSuccessTarget,
            )
        }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), DetailActionState())

    val categoryFilterText: StateFlow<String> = _categoryFilterText.asStateFlow()

    val staticCatalogFacets: StateFlow<StaticCatalogFacets> =
        container.staticCatalogRepository.catalogFacets
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), StaticCatalogFacets())

    val sidebarCategories: StateFlow<List<SidebarCategoryItem>> =
        combine(
            container.staticCatalogRepository.catalogFacets,
            liveWallpaperRepository.catalogFacets,
        ) { staticFacets, liveFacets ->
            val staticCounts = staticFacets.dynamicCategories.associate { it.name to it.count }
            val liveCounts = liveFacets.categories.associate { it.label to it.count }
            SidebarCategoryOrder.buildOrderedCategories(
                staticCategories = staticCounts,
                liveCategories = liveCounts,
            )
        }.stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5000),
            SidebarCategoryOrder.buildOrderedCategories(emptyMap(), emptyMap()),
        )

    val collectionLiveWallpapers: StateFlow<List<AppWallpaper>> =
        liveWallpaperRepository.catalogFacets
            .map {
                withContext(Dispatchers.Default) {
                    liveWallpaperRepository
                        .getCachedCatalogSnapshot(LiveFilterState(), page = 1, pageSize = 12)
                        ?.items
                        .orEmpty()
                }
            }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val collectionMoreWallpapers: StateFlow<List<AppWallpaper>> =
        aiWallpaperRepository.items
            .map { items -> items.distinctBy { it.id }.take(24) }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val collectionTopAnimeSeries: StateFlow<List<SeriesCollectionItem>> =
        container.staticCatalogRepository.catalogFacets
            .map { facets ->
                withContext(Dispatchers.Default) {
                    facets.allSeriesCollections
                        .filterNot { it.normalizedKey == com.example.data.repository.StaticCatalogRepository.OTHER_SERIES_KEY }
                        .sortedByDescending { it.totalCount }
                        .take(4)
                }
            }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val collectionPopularChips: StateFlow<List<CollectionChipItem>> =
        container.staticCatalogRepository.catalogFacets
            .map { facets ->
                withContext(Dispatchers.Default) {
                    val seen = HashSet<String>()
                    val combined = ArrayList<CollectionChipItem>(18)
                    facets.popularSeries.take(8).forEach { series ->
                        val key = series.displayName.trim().lowercase()
                        if (key.isNotEmpty() && seen.add(key)) {
                            combined.add(
                                CollectionChipItem(
                                    label = series.displayName,
                                    query = series.displayName,
                                    isTag = false,
                                ),
                            )
                        }
                    }
                    facets.popularTags.take(10).forEach { tag ->
                        val clean = tag.tag.trim().removePrefix("#").trim()
                        val key = clean.lowercase()
                        if (key.isNotEmpty() && seen.add(key)) {
                            combined.add(
                                CollectionChipItem(
                                    label = "#$clean",
                                    query = clean,
                                    isTag = true,
                                ),
                            )
                        }
                    }
                    combined
                }
            }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _seriesDetailState = MutableStateFlow(SeriesDetailState())
    val seriesDetailState: StateFlow<SeriesDetailState> = _seriesDetailState.asStateFlow()

    private val _selectedWallpaperForSetup = MutableStateFlow<AppWallpaper?>(null)
    val selectedWallpaperForSetup: StateFlow<AppWallpaper?> = _selectedWallpaperForSetup.asStateFlow()

    private val _selectedRatingWallpaper = MutableStateFlow<AppWallpaper?>(null)
    val selectedRatingWallpaper: StateFlow<AppWallpaper?> = _selectedRatingWallpaper.asStateFlow()

    val doubleWallpapers: StateFlow<List<DoubleWallpaperItem>> = _rawState
        .map { it.doubleWallpapers }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val isDoubleWallpapersLoading: StateFlow<Boolean> =
        doubleWallpaperRepository.isLoading

    val doubleErrorMessage: StateFlow<String?> =
        doubleWallpaperRepository.errorMessage

    private val _selectedDoubleWallpaper = MutableStateFlow<DoubleWallpaperItem?>(null)
    val selectedDoubleWallpaper: StateFlow<DoubleWallpaperItem?> = _selectedDoubleWallpaper.asStateFlow()

    val matchingWallpapers: StateFlow<List<MatchingWallpaperItem>> = _rawState
        .map { it.matchingWallpapers }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val isMatchingWallpapersLoading: StateFlow<Boolean> =
        matchingWallpaperRepository.isLoading

    val matchingErrorMessage: StateFlow<String?> =
        matchingWallpaperRepository.errorMessage

    private val _selectedMatchingWallpaper = MutableStateFlow<MatchingWallpaperItem?>(null)
    val selectedMatchingWallpaper: StateFlow<MatchingWallpaperItem?> = _selectedMatchingWallpaper.asStateFlow()

    val spatialWallpapers: StateFlow<List<SpatialWallpaperItem>> = _rawState
        .map { it.spatialWallpapers }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val isSpatialWallpapersLoading: StateFlow<Boolean> =
        spatialWallpaperRepository.isLoading

    val spatialErrorMessage: StateFlow<String?> =
        spatialWallpaperRepository.errorMessage

    val isRatingWallpapersLoading: StateFlow<Boolean> =
        ratingWallpaperRepository.isLoading

    val ratingErrorMessage: StateFlow<String?> =
        ratingWallpaperRepository.errorMessage

    val isAiArtLoading: StateFlow<Boolean> =
        aiWallpaperRepository.isLoading

    val aiArtErrorMessage: StateFlow<String?> =
        aiWallpaperRepository.errorMessage

    private var collectionLoadJob: Job? = null
    private val _isCollectionLoading = MutableStateFlow(false)
    val isCollectionLoading: StateFlow<Boolean> = _isCollectionLoading.asStateFlow()
    private val _collectionErrorMessage = MutableStateFlow<String?>(null)
    val collectionErrorMessage: StateFlow<String?> = _collectionErrorMessage.asStateFlow()

    private val _selectedSpatialWallpaper = MutableStateFlow<SpatialWallpaperItem?>(null)
    val selectedSpatialWallpaper: StateFlow<SpatialWallpaperItem?> = _selectedSpatialWallpaper.asStateFlow()

    private val _rankedSearchResults = MutableStateFlow<List<AppWallpaper>>(emptyList())
    val rankedSearchResults: StateFlow<List<AppWallpaper>> = _rankedSearchResults.asStateFlow()

    private val searchQueryFlow = MutableStateFlow("")

    val filteredCategories: StateFlow<List<AnimeCategory>> =
        combine(_categories, _categoryFilterText) { all, query ->
            val trimmed = query.trim()
            if (trimmed.isEmpty()) {
                all
            } else {
                all.filter {
                    it.title.contains(trimmed, ignoreCase = true) ||
                        it.genreTag.contains(trimmed, ignoreCase = true)
                }
            }
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), AnimeCatalog.allTwoHundred)

    init {
        viewModelScope.launch {
            liveWallpaperRepository.catalogFacets.collect { facets ->
                val (liveCoverUrl, initialLivePage) = withContext(Dispatchers.Default) {
                    val snapshot = liveWallpaperRepository
                        .getCachedCatalogSnapshot(
                            LiveFilterState(),
                            page = 1,
                            pageSize = com.example.data.repository.LiveWallpaperRepository.DEFAULT_PAGE_SIZE,
                        )
                        ?.items
                        .orEmpty()
                    pickBrightestLiveCoverUrl(snapshot) to snapshot
                }
                _rawState.update { state ->
                    val refreshedSuggestions = if (state.selectedTab == HomeTab.LIVE && state.searchInput.isNotBlank()) {
                        computeSearchSuggestions(state.searchInput, selectedTab = HomeTab.LIVE)
                    } else {
                        state.searchSuggestions
                    }
                    val updatedLiveItems = if (state.liveItems.isEmpty() ||
                        (state.liveFilter.isHome && state.selectedTab != HomeTab.LIVE)
                    ) {
                        initialLivePage.ifEmpty { state.liveItems }
                    } else {
                        state.liveItems
                    }
                    state.copy(
                        liveCatalogFacets = facets,
                        liveHighlightCoverUrl = liveCoverUrl ?: state.liveHighlightCoverUrl,
                        liveItems = updatedLiveItems,
                        searchSuggestions = refreshedSuggestions,
                    )
                }
                refreshDefaultDiscoverFeedMix()
                launch(Dispatchers.Default) {
                    fillMissingSearchCategoryCovers()
                }
            }
        }
        viewModelScope.launch {
            combine(
                doubleWallpaperRepository.popularItems,
                doubleWallpaperRepository.bestItems,
            ) { popular, best -> popular to best }.collect { (popular, best) ->
                val snap = _rawState.value
                val searchedForQuery = if (snap.selectedTab == HomeTab.DOUBLE && snap.searchInput.isNotBlank()) {
                    withContext(Dispatchers.Default) {
                        doubleWallpaperRepository.searchDoubleWallpapers(
                            rawQuery = snap.searchInput,
                            mode = snap.doubleFilterMode,
                            titleOnly = true,
                        )
                    }
                } else {
                    null
                }
                _rawState.update { state ->
                    val nextDouble = if (state.selectedTab == HomeTab.DOUBLE && state.searchInput.isNotBlank()) {
                        if (searchedForQuery != null &&
                            snap.selectedTab == HomeTab.DOUBLE &&
                            state.searchInput == snap.searchInput &&
                            state.doubleFilterMode == snap.doubleFilterMode
                        ) {
                            searchedForQuery
                        } else {
                            state.doubleWallpapers
                        }
                    } else {
                        when (state.doubleFilterMode) {
                            DoubleFilterMode.POPULAR -> popular
                            DoubleFilterMode.BEST -> best
                        }
                    }
                    state.copy(doubleWallpapers = nextDouble)
                }
            }
        }
        viewModelScope.launch {
            matchingWallpaperRepository.allItems.collect {
                val snap = _rawState.value
                val wasSearchingMatching = snap.selectedTab == HomeTab.MATCHING && snap.searchInput.isNotBlank()
                val resolved = withContext(Dispatchers.Default) {
                    if (wasSearchingMatching) {
                        matchingWallpaperRepository.searchMatchingWallpapers(
                            rawQuery = snap.searchInput,
                            filterTab = snap.matchingFilterTab,
                        )
                    } else {
                        matchingWallpaperRepository.getItemsForFilter(snap.matchingFilterTab)
                    }
                }
                _rawState.update { state ->
                    val stillSearchingMatching = state.selectedTab == HomeTab.MATCHING && state.searchInput.isNotBlank()
                    val nextMatching = when {
                        stillSearchingMatching -> {
                            if (wasSearchingMatching &&
                                state.searchInput == snap.searchInput &&
                                state.matchingFilterTab == snap.matchingFilterTab
                            ) {
                                resolved
                            } else {
                                state.matchingWallpapers
                            }
                        }
                        !wasSearchingMatching && state.matchingFilterTab == snap.matchingFilterTab -> resolved
                        else -> matchingWallpaperRepository.getItemsForFilter(state.matchingFilterTab)
                    }
                    state.copy(matchingWallpapers = nextMatching)
                }
            }
        }
        viewModelScope.launch {
            spatialWallpaperRepository.items.collect { items ->
                val snap = _rawState.value
                val wasSearchingSpatial = snap.selectedTab == HomeTab.SPATIAL_3D && snap.searchInput.isNotBlank()
                val searchedSpatial = if (wasSearchingSpatial) {
                    withContext(Dispatchers.Default) {
                        spatialWallpaperRepository.searchSpatialWallpapers(snap.searchInput)
                    }
                } else {
                    null
                }
                _rawState.update { state ->
                    val nextSpatial = if (state.selectedTab == HomeTab.SPATIAL_3D && state.searchInput.isNotBlank()) {
                        if (searchedSpatial != null && state.searchInput == snap.searchInput) {
                            searchedSpatial
                        } else {
                            state.spatialWallpapers
                        }
                    } else {
                        items
                    }
                    state.copy(spatialWallpapers = nextSpatial)
                }
                if (items.isNotEmpty()) {
                    refreshDefaultDiscoverFeedMix()
                }
            }
        }
        viewModelScope.launch {
            ratingWallpaperRepository.items.collect { items ->
                val snap = _rawState.value
                val wasSearchingRating = snap.selectedTab == HomeTab.RATING && snap.searchInput.isNotBlank()
                val (searchedRating, refreshedSuggestions) = if (wasSearchingRating) {
                    withContext(Dispatchers.Default) {
                        ratingWallpaperRepository.searchRatingWallpapers(snap.searchInput) to
                            ratingWallpaperRepository.getSearchSuggestions(snap.searchInput, limit = 8)
                    }
                } else {
                    null to null
                }
                _rawState.update { state ->
                    if (state.selectedTab == HomeTab.RATING && state.searchInput.isNotBlank()) {
                        if (searchedRating != null && state.searchInput == snap.searchInput) {
                            state.copy(
                                ratingItems = searchedRating,
                                searchSuggestions = refreshedSuggestions ?: state.searchSuggestions,
                            )
                        } else {
                            state
                        }
                    } else {
                        state.copy(ratingItems = items)
                    }
                }
            }
        }
        viewModelScope.launch {
            aiWallpaperRepository.items.collect { items ->
                val snap = _rawState.value
                val wasSearchingAi = snap.selectedTab == HomeTab.AI_ART && snap.searchInput.isNotBlank()
                val (searchedAi, refreshedSuggestions) = if (wasSearchingAi) {
                    withContext(Dispatchers.Default) {
                        aiWallpaperRepository.searchAiWallpapers(snap.searchInput) to
                            aiWallpaperRepository.getSearchSuggestions(snap.searchInput, limit = 8)
                    }
                } else {
                    null to null
                }
                _rawState.update { state ->
                    if (state.selectedTab == HomeTab.AI_ART && state.searchInput.isNotBlank()) {
                        if (searchedAi != null && state.searchInput == snap.searchInput) {
                            state.copy(
                                aiArtItems = searchedAi,
                                feedStatus = if (searchedAi.isNotEmpty()) {
                                    FeedStatus.Success(searchedAi)
                                } else {
                                    FeedStatus.Error("No AI Art wallpapers found for \"${state.searchInput.trim()}\".")
                                },
                                hasMore = false,
                                isRefreshing = false,
                                isLoadingMore = false,
                                searchSuggestions = refreshedSuggestions ?: state.searchSuggestions,
                            )
                        } else {
                            state
                        }
                    } else {
                        val updated = state.copy(aiArtItems = items)
                        if (state.selectedTab == HomeTab.AI_ART && items.isNotEmpty()) {
                            updated.copy(
                                feedStatus = FeedStatus.Success(items),
                                hasMore = false,
                                isRefreshing = false,
                                isLoadingMore = false,
                                bannerMessage = null,
                            )
                        } else {
                            updated
                        }
                    }
                }
                if (items.isNotEmpty()) {
                    refreshDefaultDiscoverFeedMix()
                }
            }
        }
        viewModelScope.launch {
            container.staticCatalogRepository.catalogUpdates.collect { updatedItems ->
                if (updatedItems.isEmpty()) return@collect
                launch(Dispatchers.IO) {
                    warmSearchCategoryCoverPools(forceReprobe = false)
                }
                val snapshotState = _rawState.value
                val activeFilter = snapshotState.filter
                val (discoverPage, artworksPage) = withContext(Dispatchers.Default) {
                    val baseArtworks = container.staticCatalogRepository
                        .getCachedPageSnapshot(filter = activeFilter, page = 1)
                        .items
                    val mixedDiscover = if (baseArtworks.isNotEmpty()) {
                        mixDiscoverFeedIfApplicable(
                            tab = HomeTab.DISCOVER,
                            baseItems = baseArtworks,
                            page = 1,
                            activeQuery = WallpaperRepository.HOME_TRENDING_KEY,
                            staticFilter = StaticFilterState(),
                            filter = activeFilter,
                        )
                    } else {
                        emptyList()
                    }
                    mixedDiscover to baseArtworks
                }
                if (artworksPage.isEmpty()) return@collect
                _rawState.update { state ->
                    val nextDiscover = if (state.discoverItems.isEmpty() ||
                        (state.activeQuery == WallpaperRepository.HOME_TRENDING_KEY && !state.staticFilter.isChipFilterActive)
                    ) {
                        discoverPage.ifEmpty { state.discoverItems }
                    } else {
                        state.discoverItems
                    }
                    val nextArtworks = if (state.artworksItems.isEmpty() ||
                        (state.selectedPopularSeriesKey == null && state.activeQuery == WallpaperRepository.HOME_TRENDING_KEY && !state.staticFilter.isChipFilterActive)
                    ) {
                        artworksPage
                    } else {
                        state.artworksItems
                    }

                    val stillDefaultStaticHome = (state.selectedTab == HomeTab.DISCOVER ||
                        (state.selectedTab == HomeTab.ARTWORKS && state.selectedPopularSeriesKey == null)) &&
                        !state.isLiveTab &&
                        !state.staticFilter.isChipFilterActive &&
                        state.activeQuery == WallpaperRepository.HOME_TRENDING_KEY &&
                        state.currentPage == 1 &&
                        state.filter == activeFilter

                    val baseUpdated = state.copy(
                        discoverItems = nextDiscover,
                        artworksItems = nextArtworks,
                        trendingBanners = if (state.trendingBanners.isEmpty()) {
                            pickDistinctSeriesBanners(artworksPage, limit = 10)
                        } else {
                            state.trendingBanners
                        },
                    )

                    if (!stillDefaultStaticHome) return@update baseUpdated
                    val displayItems = if (state.selectedTab == HomeTab.DISCOVER) nextDiscover else nextArtworks
                    val currentItems = (state.feedStatus as? FeedStatus.Success)?.items.orEmpty()
                    if (currentItems.map { it.id } == displayItems.map { it.id }) {
                        return@update baseUpdated
                    }
                    baseUpdated.copy(
                        feedStatus = FeedStatus.Success(displayItems),
                        trendingBanners = pickDistinctSeriesBanners(artworksPage, limit = 10),
                        hasMore = true,
                        bannerMessage = null,
                    )
                }
            }
        }
        viewModelScope.launch {
            searchQueryFlow
                .debounce(250L)
                .distinctUntilChanged()
                .collectLatest { query ->
                    val state = _rawState.value
                    if (!state.isLiveTab) {
                        val results = container.staticCatalogRepository.searchRanked(
                            rawQuery = query,
                            categoryFilter = state.staticFilter.selectedCategory,
                            isColorSearch = state.isActiveColorSearch,
                            filter = state.filter,
                        )
                        _rankedSearchResults.value = results
                        if (query.isNotBlank()) {
                            _rawState.update { current ->
                                current.copy(
                                    feedStatus = if (results.isNotEmpty()) {
                                        FeedStatus.Success(results)
                                    } else {
                                        FeedStatus.Error("No wallpapers found for \"$query\".")
                                    },
                                    hasMore = false,
                                    isRefreshing = false,
                                )
                            }
                        }
                    }
                }
        }
        runSplashPreloadQueue()
    }

    /**
     * Executes during the 5-second Splash Screen window:
     * 1. Waits for Google UMP GDPR/CCPA consent before preloading Interstitial & Native Ads on Main.
     * 2. Warms Live MP4 catalog, prunes expired Room cache, and pre-decodes Splash hero art.
     * 3. Fetches Page 1 of the initial Home API feed + warms Home & Carousel thumbnails,
     *    then queues Page 2 trending prefetch & Search category cover pre-warming in the background.
     */
    private fun runSplashPreloadQueue() {
        viewModelScope.launch {
            // Stage 1: Start local warmups immediately; AdMob preload is deferred until HomeRoute feed is ready.
            launch { repository.pruneExpiredCache() }
            launch { repository.warmupStaticCatalog() }
            launch { repository.warmupLiveCatalog() }

            // Stage 2: Load user resolution preference and fetch initial Home API feed
            val savedSettings = settingsStore.settingsFlow.first()
            _rawState.update {
                it.copy(filter = it.filter.copy(resolution = savedSettings.preferredResolution))
            }
            loadFeed(forceRefresh = false)
            feedJob?.join()
            _isSplashPreloadComplete.value = true
            _rawState.update { it.copy(isSplashPreloadComplete = true) }
        }
    }

    /**
     * Mở DetailPreviewScreen với trọn bộ ảnh cùng normalizedSeries + đúng initialIndex.
     */
    fun openWallpaperInSeriesDetail(clickedWallpaper: AppWallpaper) {
        val newSessionId = System.nanoTime()
        val fallbackCat = clickedWallpaper.category.ifBlank {
            if (clickedWallpaper.isLive) "Live" else "Anime"
        }
        // Optimistic immediate state avoids flashing a previous series while loading the full list.
        _seriesDetailState.value = SeriesDetailState(
            sessionId = newSessionId,
            seriesName = clickedWallpaper.animeSeries,
            normalizedSeries = clickedWallpaper.normalizedSeries,
            fallbackCategory = fallbackCat,
            items = listOf(clickedWallpaper),
            initialIndex = 0,
        )
        viewModelScope.launch {
            val state = if (!clickedWallpaper.isLive) {
                val aiItems = aiWallpaperRepository.getCachedWallpapers().distinctBy { it.id }
                val aiIdx = if (clickedWallpaper.category.equals("AI Art", ignoreCase = true)) {
                    aiItems.indexOfFirst { it.id == clickedWallpaper.id }
                } else {
                    -1
                }
                if (aiIdx >= 0) {
                    val rotatedAi = aiItems.drop(aiIdx) + aiItems.take(aiIdx)
                    SeriesDetailState(
                        seriesName = "AI Art",
                        normalizedSeries = clickedWallpaper.normalizedSeries,
                        fallbackCategory = "AI Art",
                        items = rotatedAi,
                        initialIndex = 0,
                    )
                } else {
                    container.staticCatalogRepository.getSeriesWallpapersForDetail(clickedWallpaper)
                }
            } else {
                val allLiveSeries = liveWallpaperRepository
                    .getCachedCatalogSnapshot(clickedWallpaper.animeSeries, page = 1, pageSize = 200)
                    ?.items
                    .orEmpty()
                    .distinctBy { it.id }

                val clickedIdx = allLiveSeries.indexOfFirst { it.id == clickedWallpaper.id }
                val rotatedLive = if (clickedIdx >= 0) {
                    allLiveSeries.drop(clickedIdx) + allLiveSeries.take(clickedIdx)
                } else {
                    (listOf(clickedWallpaper) + allLiveSeries).distinctBy { it.id }
                }

                SeriesDetailState(
                    seriesName = clickedWallpaper.animeSeries,
                    normalizedSeries = clickedWallpaper.normalizedSeries,
                    fallbackCategory = fallbackCat,
                    items = rotatedLive,
                    initialIndex = 0,
                )
            }
            if (_seriesDetailState.value.sessionId == newSessionId) {
                _seriesDetailState.value = state.copy(sessionId = newSessionId)
            }
        }
    }

    /**
     * Mở DetailPreviewScreen cho mục "Other" (toàn bộ ảnh thuộc các series có < 6 ảnh),
     * giữ seriesName = "" để Top Bar tự hiển thị đúng tên series gốc của từng ảnh khi vuốt.
     */
    fun openOtherSeriesInDetail(clickedWallpaper: AppWallpaper) {
        val newSessionId = System.nanoTime()
        val fallbackCat = clickedWallpaper.category.ifBlank { "Anime" }
        _seriesDetailState.value = SeriesDetailState(
            sessionId = newSessionId,
            seriesName = "",
            normalizedSeries = com.example.data.repository.StaticCatalogRepository.OTHER_SERIES_KEY,
            fallbackCategory = fallbackCat,
            items = listOf(clickedWallpaper),
            initialIndex = 0,
        )
        viewModelScope.launch {
            val state = container.staticCatalogRepository.getOtherSeriesWallpapersForDetail(clickedWallpaper)
            if (_seriesDetailState.value.sessionId == newSessionId) {
                _seriesDetailState.value = state.copy(sessionId = newSessionId)
            }
        }
    }

    /**
     * Opens DetailPreviewScreen with the current unified SearchScreen results list at [startIndex].
     */
    fun openSearchResultsInDetail(results: List<AppWallpaper>, startIndex: Int) {
        if (results.isEmpty()) return
        val safeIndex = startIndex.coerceIn(0, results.lastIndex)
        val clicked = results[safeIndex]
        val newSessionId = System.nanoTime()
        _seriesDetailState.value = SeriesDetailState(
            sessionId = newSessionId,
            seriesName = "",
            normalizedSeries = clicked.normalizedSeries,
            fallbackCategory = clicked.category.ifBlank { if (clicked.isLive) "Live" else "Anime" },
            items = results,
            initialIndex = safeIndex,
        )
    }

    fun selectWallpaperForSetup(wallpaper: AppWallpaper) {
        _selectedWallpaperForSetup.value = wallpaper
    }

    fun selectRatingWallpaper(wallpaper: AppWallpaper) {
        _selectedRatingWallpaper.value = wallpaper
    }

    fun resolveRatingWallpaper(wallpaperId: String): AppWallpaper? {
        _selectedRatingWallpaper.value?.takeIf { it.id == wallpaperId }?.let { return it }
        _rawState.value.ratingItems.firstOrNull { it.id == wallpaperId }?.let { return it }
        ratingWallpaperRepository.getCachedWallpapers().firstOrNull { it.id == wallpaperId }?.let { return it }
        return resolveWallpaperForSetup(wallpaperId)
    }

    fun resolveWallpaperForSetup(wallpaperId: String): AppWallpaper? {
        _selectedWallpaperForSetup.value?.takeIf { it.id == wallpaperId }?.let { return it }
        _selectedRatingWallpaper.value?.takeIf { it.id == wallpaperId }?.let { return it }
        _seriesDetailState.value.items.firstOrNull { it.id == wallpaperId }?.let { return it }
        (_rawState.value.feedStatus as? FeedStatus.Success)?.items?.firstOrNull { it.id == wallpaperId }?.let { return it }
        _rawState.value.ratingItems.firstOrNull { it.id == wallpaperId }?.let { return it }
        ratingWallpaperRepository.getCachedWallpapers().firstOrNull { it.id == wallpaperId }?.let { return it }
        favorites.value.firstOrNull { it.id == wallpaperId }?.let { return it }
        if (wallpaperId.startsWith("matching_")) {
            val suffix = wallpaperId.removePrefix("matching_")
            val partMarker = suffix.lastIndexOf("_p")
            if (partMarker > 0) {
                val matchingId = suffix.substring(0, partMarker)
                val partIndex = (suffix.substring(partMarker + 2).toIntOrNull() ?: 1) - 1
                matchingWallpaperRepository.findById(matchingId)?.let { matching ->
                    return matching.toAppWallpaper(partIndex)
                }
            }
        }
        if (wallpaperId.startsWith("spatial_")) {
            val spatialId = wallpaperId.removePrefix("spatial_")
            spatialWallpaperRepository.findById(spatialId)?.let { spatial ->
                return spatial.toAppWallpaper()
            }
        }
        aiWallpaperRepository.findById(wallpaperId)?.let { return it }
        return container.staticCatalogRepository.findWallpaperById(wallpaperId)
    }

    /**
     * Nút "Xem thêm trong [Category]" ở cuối DetailPreviewScreen (khi series ít ảnh 1-3 ảnh).
     */
    fun openCategoryFromDetail(categoryName: String) {
        val cleanCat = categoryName.trim()
        if (cleanCat.isEmpty() || cleanCat.equals("All", ignoreCase = true)) {
            if (_rawState.value.selectedTab != HomeTab.ARTWORKS) {
                _rawState.update { it.copy(selectedTab = HomeTab.ARTWORKS, isLiveTab = false) }
            }
            clearStaticFilters()
        } else if (
            _rawState.value.selectedTab == HomeTab.ARTWORKS &&
            _rawState.value.staticFilter.selectedCategory.equals(cleanCat, ignoreCase = true)
        ) {
            _rawState.update { it.copy(scrollToTopSignal = it.scrollToTopSignal + 1) }
        } else {
            if (_rawState.value.selectedTab != HomeTab.ARTWORKS) {
                _rawState.update { it.copy(selectedTab = HomeTab.ARTWORKS, isLiveTab = false) }
            }
            toggleStaticCategory(cleanCat)
        }
    }

    /**
     * Triggered when the user selects any category inside KuroSideDrawer.
     * Routes directly to Artworks or Live filtered by that category (or unified search fallback).
     */
    fun selectSidebarCategory(categoryName: String) {
        searchDebounceJob?.cancel()
        searchSuggestionJob?.cancel()
        val clean = categoryName.trim()
        if (clean.isEmpty() || clean.equals("All", ignoreCase = true)) {
            _rawState.update {
                it.copy(
                    selectedTab = HomeTab.ARTWORKS,
                    isLiveTab = false,
                    selectedPopularSeriesKey = null,
                )
            }
            clearStaticFilters()
            return
        }

        val hasStaticMatches = staticCatalogFacets.value.dynamicCategories.any {
            it.name.equals(clean, ignoreCase = true) && it.count > 0
        }
        val hasLiveMatches = liveWallpaperRepository.catalogFacets.value.categories.any {
            it.label.equals(clean, ignoreCase = true) && it.count > 0
        }

        when {
            hasStaticMatches -> {
                _rawState.update { state ->
                    val nextStatic = StaticFilterState(selectedCategory = clean)
                    val scopeKey = buildStaticTagScopeKey(nextStatic.selectedCategory, state.filter)
                    val cachedVerified = verifiedStaticTagsByScope[scopeKey]?.values?.toList().orEmpty()
                    state.copy(
                        selectedTab = HomeTab.ARTWORKS,
                        isLiveTab = false,
                        selectedPopularSeriesKey = null,
                        staticFilter = nextStatic,
                        liveFilter = LiveFilterState(),
                        isActiveColorSearch = false,
                        verifiedStaticTags = cachedVerified,
                        activeQuery = nextStatic.toQueryKey(WallpaperRepository.HOME_TRENDING_KEY),
                        searchInput = "",
                        searchSuggestions = emptyList(),
                        scrollToTopSignal = state.scrollToTopSignal + 1,
                    )
                }
                loadFeed(forceRefresh = false)
            }

            hasLiveMatches -> {
                _rawState.update { state ->
                    val nextLive = LiveFilterState(selectedCategory = clean)
                    state.copy(
                        selectedTab = HomeTab.LIVE,
                        isLiveTab = true,
                        selectedPopularSeriesKey = null,
                        liveFilter = nextLive,
                        staticFilter = StaticFilterState(),
                        isActiveColorSearch = false,
                        activeQuery = clean,
                        searchInput = "",
                        searchSuggestions = emptyList(),
                        scrollToTopSignal = state.scrollToTopSignal + 1,
                    )
                }
                loadFeed(forceRefresh = false)
            }

            else -> {
                searchFromSearchScreen(
                    query = clean,
                    isColorSearch = false,
                    preferLive = false,
                    facetType = FacetType.CATEGORY,
                )
            }
        }
    }

    /**
     * Triggered when the user taps a chip in CollectionScreen ("Popular tags & series").
     */
    fun searchFromCollectionChip(query: String, isTag: Boolean) {
        val clean = query.trim().removePrefix("#").trim()
        if (clean.isEmpty()) return
        searchFromSearchScreen(
            query = if (isTag) "#$clean" else clean,
            isColorSearch = false,
            preferLive = false,
            facetType = if (isTag) FacetType.TAG else FacetType.SERIES,
        )
    }

    /**
     * Ensures CollectionScreen and AllAnimeSeries sections (Static, Live, Matching) have cached data ready.
     * Fast-returns synchronously when data is already in memory unless [forceRefresh] is requested.
     */
    fun ensureCollectionDataLoaded(forceRefresh: Boolean = false) {
        val needsStatic = forceRefresh || !container.staticCatalogRepository.hasCatalogInMemory
        val needsLive = forceRefresh ||
            (collectionLiveWallpapers.value.isEmpty() && !liveWallpaperRepository.hasCatalogInMemory)
        val needsMatching = forceRefresh || !matchingWallpaperRepository.hasItemsInMemory
        val needsAiArt = forceRefresh || !aiWallpaperRepository.hasItemsInMemory
        if (!needsStatic && !needsLive && !needsMatching && !needsAiArt) {
            _collectionErrorMessage.value = null
            return
        }
        if (!forceRefresh && collectionLoadJob?.isActive == true) return
        if (forceRefresh) {
            collectionLoadJob?.cancel()
        }
        collectionLoadJob = viewModelScope.launch {
            _isCollectionLoading.value = true
            _collectionErrorMessage.value = null
            try {
                var firstError: Throwable? = null
                coroutineScope {
                    val jobs = buildList {
                        if (needsStatic) {
                            add(
                                async {
                                    runCatching {
                                        if (forceRefresh) {
                                            container.staticCatalogRepository.fetchWallpapersJson(forceRefresh = true)
                                        } else {
                                            repository.warmupStaticCatalog()
                                        }
                                    }.onFailure { err ->
                                        if (err is CancellationException) throw err
                                        if (firstError == null) firstError = err
                                    }
                                },
                            )
                        }
                        if (needsLive) {
                            add(
                                async {
                                    runCatching {
                                        liveWallpaperRepository.fetchLiveWallpapers(forceRefresh = forceRefresh)
                                    }.onFailure { err ->
                                        if (err is CancellationException) throw err
                                        if (firstError == null) firstError = err
                                    }
                                },
                            )
                        }
                        if (needsMatching) {
                            add(
                                async {
                                    runCatching {
                                        matchingWallpaperRepository.loadMatchingWallpapers(forceRefresh = forceRefresh)
                                    }.onFailure { err ->
                                        if (err is CancellationException) throw err
                                        if (firstError == null) firstError = err
                                    }
                                },
                            )
                        }
                        if (needsAiArt) {
                            add(
                                async {
                                    runCatching {
                                        aiWallpaperRepository.getAiWallpapers(forceRefresh = forceRefresh)
                                    }.onFailure { err ->
                                        if (err is CancellationException) throw err
                                        if (firstError == null) firstError = err
                                    }
                                },
                            )
                        }
                    }
                    jobs.awaitAll()
                }
                val hasAnyCollectionContent = container.staticCatalogRepository.hasCatalogInMemory ||
                    liveWallpaperRepository.hasCatalogInMemory ||
                    matchingWallpaperRepository.hasItemsInMemory ||
                    aiWallpaperRepository.hasItemsInMemory
                if (!hasAnyCollectionContent) {
                    _collectionErrorMessage.value = matchingWallpaperRepository.errorMessage.value
                        ?: aiWallpaperRepository.errorMessage.value
                        ?: firstError?.let {
                            UserFacingErrorMapper.mapThrowable(it, "MainViewModel", "ensureCollectionDataLoaded")
                        }
                        ?: "Unable to load collections. Check your internet connection and tap Retry."
                } else {
                    _collectionErrorMessage.value = null
                }
            } finally {
                _isCollectionLoading.value = false
            }
        }
    }

    fun retryCollectionData() {
        ensureCollectionDataLoaded(forceRefresh = true)
    }

    /**
     * Đẩy query tìm kiếm tĩnh vào luồng debounce 250ms trên Dispatchers.Default.
     */
    fun onStaticSearchQueryChanged(query: String) {
        _rawState.update { it.copy(searchInput = query) }
        searchQueryFlow.value = query
    }

    private fun enqueueImageWarmup(
        urls: List<String>,
        widthPx: Int = 540,
        heightPx: Int = 960,
        exactPrecision: Boolean = false,
    ) {
        val app = getApplication<Application>()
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

    fun onSearchInputChange(value: String) {
        val activeTab = _rawState.value.selectedTab
        val trimmedRaw = value.trim()
        searchSuggestionJob?.cancel()
        if (trimmedRaw.isEmpty()) {
            _rawState.update {
                it.copy(
                    searchInput = value,
                    searchSuggestions = emptyList(),
                )
            }
        } else {
            _rawState.update {
                it.copy(searchInput = value)
            }
            searchSuggestionJob = viewModelScope.launch(Dispatchers.Default) {
                delay(80L)
                val snapshot = _rawState.value
                if (snapshot.searchInput != value) return@launch
                val suggestions = computeSearchSuggestions(value, selectedTab = snapshot.selectedTab)
                _rawState.update { state ->
                    if (state.searchInput == value && state.selectedTab == snapshot.selectedTab) {
                        state.copy(searchSuggestions = suggestions)
                    } else {
                        state
                    }
                }
            }
        }
        val isTagPrefix = trimmedRaw.startsWith("#")
        val cleaned = trimmedRaw.removePrefix("#").trim()
        val targetQuery = cleaned.ifEmpty { WallpaperRepository.HOME_TRENDING_KEY }
        searchDebounceJob?.cancel()

        when (activeTab) {
            HomeTab.DOUBLE -> {
                searchDebounceJob = viewModelScope.launch {
                    delay(120L)
                    val snapshot = _rawState.value
                    if (snapshot.selectedTab != HomeTab.DOUBLE) return@launch
                    val filtered = withContext(Dispatchers.Default) {
                        doubleWallpaperRepository.searchDoubleWallpapers(
                            rawQuery = cleaned,
                            mode = snapshot.doubleFilterMode,
                            titleOnly = true,
                        )
                    }
                    _rawState.update { state ->
                        if (state.selectedTab != HomeTab.DOUBLE) return@update state
                        state.copy(
                            doubleWallpapers = filtered,
                            scrollToTopSignal = state.scrollToTopSignal + 1,
                        )
                    }
                }
                return
            }

            HomeTab.LIVE -> {
                val currentLiveFilter = _rawState.value.liveFilter
                if (cleaned.isEmpty() && currentLiveFilter.isHome) {
                    return
                }
                if (cleaned.isNotEmpty() &&
                    currentLiveFilter.query.equals(cleaned, ignoreCase = true) &&
                    currentLiveFilter.selectedCategory == null &&
                    currentLiveFilter.selectedSeries == null &&
                    currentLiveFilter.selectedTags.isEmpty() &&
                    !currentLiveFilter.isColorSearch
                ) {
                    return
                }
                searchDebounceJob = viewModelScope.launch {
                    delay(120L)
                    val nextLiveFilter = when {
                        cleaned.isEmpty() -> LiveFilterState()
                        isTagPrefix -> LiveFilterState(selectedTags = setOf(cleaned.lowercase()))
                        else -> LiveFilterState(query = cleaned)
                    }
                    _rawState.update { state ->
                        if (state.selectedTab != HomeTab.LIVE) return@update state
                        state.copy(
                            liveFilter = nextLiveFilter,
                            isActiveColorSearch = false,
                            activeQuery = cleaned.ifEmpty { WallpaperRepository.HOME_TRENDING_KEY },
                            scrollToTopSignal = state.scrollToTopSignal + 1,
                        )
                    }
                    loadFeed(forceRefresh = false)
                }
                return
            }

            HomeTab.AI_ART -> {
                searchDebounceJob = viewModelScope.launch {
                    delay(120L)
                    val snapshot = _rawState.value
                    if (snapshot.selectedTab != HomeTab.AI_ART) return@launch
                    executeAiArtSearch(rawQuery = cleaned)
                }
                return
            }

            HomeTab.RATING -> {
                searchDebounceJob = viewModelScope.launch {
                    delay(120L)
                    val snapshot = _rawState.value
                    if (snapshot.selectedTab != HomeTab.RATING) return@launch
                    val filtered = withContext(Dispatchers.Default) {
                        ratingWallpaperRepository.searchRatingWallpapers(cleaned)
                    }
                    _rawState.update { state ->
                        if (state.selectedTab != HomeTab.RATING) return@update state
                        state.copy(
                            ratingItems = filtered,
                            scrollToTopSignal = state.scrollToTopSignal + 1,
                        )
                    }
                }
                return
            }

            HomeTab.DISCOVER -> {
                searchDebounceJob = viewModelScope.launch {
                    delay(120L)
                    val snapshot = _rawState.value
                    if (snapshot.selectedTab != HomeTab.DISCOVER) return@launch
                    executeDiscoverTabSearch(
                        rawInput = trimmedRaw,
                        cleaned = cleaned,
                        isTagPrefix = isTagPrefix,
                    )
                }
                return
            }

            HomeTab.ARTWORKS -> {
                searchDebounceJob = viewModelScope.launch {
                    delay(120L)
                    val snapshot = _rawState.value
                    if (snapshot.selectedTab != HomeTab.ARTWORKS) return@launch
                    executeStaticTabSearch(
                        rawInput = trimmedRaw,
                        cleaned = cleaned,
                        isTagPrefix = isTagPrefix,
                        expectedTab = HomeTab.ARTWORKS,
                    )
                }
                return
            }

            HomeTab.MATCHING -> {
                searchDebounceJob = viewModelScope.launch {
                    delay(120L)
                    val snapshot = _rawState.value
                    if (snapshot.selectedTab != HomeTab.MATCHING) return@launch
                    val filtered = withContext(Dispatchers.Default) {
                        matchingWallpaperRepository.searchMatchingWallpapers(
                            rawQuery = cleaned,
                            filterTab = snapshot.matchingFilterTab,
                        )
                    }
                    _rawState.update { state ->
                        if (state.selectedTab != HomeTab.MATCHING) return@update state
                        state.copy(
                            matchingWallpapers = filtered,
                            scrollToTopSignal = state.scrollToTopSignal + 1,
                        )
                    }
                }
                return
            }

            HomeTab.SPATIAL_3D -> {
                searchDebounceJob = viewModelScope.launch {
                    delay(120L)
                    val snapshot = _rawState.value
                    if (snapshot.selectedTab != HomeTab.SPATIAL_3D) return@launch
                    val filtered = withContext(Dispatchers.Default) {
                        spatialWallpaperRepository.searchSpatialWallpapers(cleaned)
                    }
                    _rawState.update { state ->
                        if (state.selectedTab != HomeTab.SPATIAL_3D) return@update state
                        state.copy(
                            spatialWallpapers = filtered,
                            scrollToTopSignal = state.scrollToTopSignal + 1,
                        )
                    }
                }
                return
            }
        }
    }

    fun submitSearch(queryOverride: String? = null) {
        searchDebounceJob?.cancel()
        searchSuggestionJob?.cancel()
        val currentState = _rawState.value
        val activeTab = currentState.selectedTab
        val raw = (queryOverride ?: currentState.searchInput).trim()
        val isTagPrefix = raw.startsWith("#")
        val cleaned = raw.removePrefix("#").trim()

        when (activeTab) {
            HomeTab.DOUBLE -> {
                val updatedInput = when {
                    cleaned.isEmpty() -> ""
                    queryOverride != null -> raw
                    else -> currentState.searchInput
                }
                _rawState.update { state ->
                    state.copy(
                        searchInput = updatedInput,
                        searchSuggestions = emptyList(),
                    )
                }
                viewModelScope.launch {
                    val filtered = withContext(Dispatchers.Default) {
                        doubleWallpaperRepository.searchDoubleWallpapers(
                            rawQuery = cleaned,
                            mode = _rawState.value.doubleFilterMode,
                            titleOnly = true,
                        )
                    }
                    _rawState.update { state ->
                        if (state.selectedTab != HomeTab.DOUBLE) return@update state
                        state.copy(
                            doubleWallpapers = filtered,
                            scrollToTopSignal = state.scrollToTopSignal + 1,
                        )
                    }
                }
                return
            }

            HomeTab.AI_ART -> {
                val updatedInput = when {
                    cleaned.isEmpty() -> ""
                    queryOverride != null -> raw
                    else -> currentState.searchInput
                }
                _rawState.update { state ->
                    state.copy(
                        searchInput = updatedInput,
                        searchSuggestions = emptyList(),
                    )
                }
                viewModelScope.launch {
                    executeAiArtSearch(rawQuery = cleaned)
                }
                return
            }

            HomeTab.RATING -> {
                val updatedInput = when {
                    cleaned.isEmpty() -> ""
                    queryOverride != null -> raw
                    else -> currentState.searchInput
                }
                _rawState.update { state ->
                    state.copy(
                        searchInput = updatedInput,
                        searchSuggestions = emptyList(),
                    )
                }
                viewModelScope.launch {
                    val filtered = withContext(Dispatchers.Default) {
                        ratingWallpaperRepository.searchRatingWallpapers(cleaned)
                    }
                    _rawState.update { state ->
                        if (state.selectedTab != HomeTab.RATING) return@update state
                        state.copy(
                            ratingItems = filtered,
                            scrollToTopSignal = state.scrollToTopSignal + 1,
                        )
                    }
                }
                return
            }

            HomeTab.DISCOVER -> {
                val updatedInput = when {
                    cleaned.isEmpty() -> ""
                    queryOverride != null -> raw
                    else -> currentState.searchInput
                }
                _rawState.update { state ->
                    state.copy(
                        searchInput = updatedInput,
                        searchSuggestions = emptyList(),
                    )
                }
                viewModelScope.launch {
                    executeDiscoverTabSearch(
                        rawInput = raw,
                        cleaned = cleaned,
                        isTagPrefix = isTagPrefix,
                    )
                }
                return
            }

            HomeTab.ARTWORKS -> {
                val updatedInput = when {
                    cleaned.isEmpty() -> ""
                    queryOverride != null -> raw
                    else -> currentState.searchInput
                }
                _rawState.update { state ->
                    state.copy(
                        searchInput = updatedInput,
                        searchSuggestions = emptyList(),
                    )
                }
                viewModelScope.launch {
                    executeStaticTabSearch(
                        rawInput = raw,
                        cleaned = cleaned,
                        isTagPrefix = isTagPrefix,
                        expectedTab = HomeTab.ARTWORKS,
                    )
                }
                return
            }

            HomeTab.LIVE -> {
                val nextLiveFilter = when {
                    cleaned.isEmpty() -> LiveFilterState()
                    isTagPrefix -> LiveFilterState(selectedTags = setOf(cleaned.lowercase()))
                    else -> LiveFilterState(query = cleaned)
                }
                _rawState.update { state ->
                    state.copy(
                        liveFilter = nextLiveFilter,
                        isActiveColorSearch = false,
                        activeQuery = cleaned.ifEmpty { WallpaperRepository.HOME_TRENDING_KEY },
                        searchInput = when {
                            cleaned.isEmpty() -> ""
                            queryOverride != null -> raw
                            else -> state.searchInput
                        },
                        searchSuggestions = emptyList(),
                        scrollToTopSignal = state.scrollToTopSignal + 1,
                    )
                }
                loadFeed(forceRefresh = false)
                return
            }

            HomeTab.MATCHING -> {
                val updatedInput = when {
                    cleaned.isEmpty() -> ""
                    queryOverride != null -> raw
                    else -> currentState.searchInput
                }
                _rawState.update { state ->
                    state.copy(
                        searchInput = updatedInput,
                        searchSuggestions = emptyList(),
                    )
                }
                viewModelScope.launch {
                    val filtered = withContext(Dispatchers.Default) {
                        matchingWallpaperRepository.searchMatchingWallpapers(
                            rawQuery = cleaned,
                            filterTab = _rawState.value.matchingFilterTab,
                        )
                    }
                    _rawState.update { state ->
                        if (state.selectedTab != HomeTab.MATCHING) return@update state
                        state.copy(
                            matchingWallpapers = filtered,
                            scrollToTopSignal = state.scrollToTopSignal + 1,
                        )
                    }
                }
                return
            }

            HomeTab.SPATIAL_3D -> {
                val updatedInput = when {
                    cleaned.isEmpty() -> ""
                    queryOverride != null -> raw
                    else -> currentState.searchInput
                }
                _rawState.update { state ->
                    state.copy(
                        searchInput = updatedInput,
                        searchSuggestions = emptyList(),
                    )
                }
                viewModelScope.launch {
                    val filtered = withContext(Dispatchers.Default) {
                        spatialWallpaperRepository.searchSpatialWallpapers(cleaned)
                    }
                    _rawState.update { state ->
                        if (state.selectedTab != HomeTab.SPATIAL_3D) return@update state
                        state.copy(
                            spatialWallpapers = filtered,
                            scrollToTopSignal = state.scrollToTopSignal + 1,
                        )
                    }
                }
                return
            }
        }
    }

    fun selectSearchSuggestion(suggestion: LiveSearchSuggestion) {
        searchDebounceJob?.cancel()
        searchSuggestionJob?.cancel()
        val activeTab = _rawState.value.selectedTab

        when (activeTab) {
            HomeTab.DOUBLE -> {
                _rawState.update { state ->
                    state.copy(
                        searchInput = suggestion.label,
                        searchSuggestions = emptyList(),
                    )
                }
                viewModelScope.launch {
                    val filtered = withContext(Dispatchers.Default) {
                        doubleWallpaperRepository.searchDoubleWallpapers(
                            rawQuery = suggestion.query,
                            mode = _rawState.value.doubleFilterMode,
                            titleOnly = true,
                        )
                    }
                    _rawState.update { state ->
                        if (state.selectedTab != HomeTab.DOUBLE) return@update state
                        state.copy(
                            doubleWallpapers = filtered,
                            scrollToTopSignal = state.scrollToTopSignal + 1,
                        )
                    }
                }
                return
            }

            HomeTab.AI_ART -> {
                _rawState.update { state ->
                    state.copy(
                        searchInput = suggestion.label,
                        searchSuggestions = emptyList(),
                    )
                }
                viewModelScope.launch {
                    executeAiArtSearch(rawQuery = suggestion.query)
                }
                return
            }

            HomeTab.RATING -> {
                _rawState.update { state ->
                    state.copy(
                        searchInput = suggestion.label,
                        searchSuggestions = emptyList(),
                    )
                }
                viewModelScope.launch {
                    val filtered = withContext(Dispatchers.Default) {
                        ratingWallpaperRepository.searchRatingWallpapers(suggestion.query)
                    }
                    _rawState.update { state ->
                        if (state.selectedTab != HomeTab.RATING) return@update state
                        state.copy(
                            ratingItems = filtered,
                            scrollToTopSignal = state.scrollToTopSignal + 1,
                        )
                    }
                }
                return
            }

            HomeTab.DISCOVER -> {
                _rawState.update { state ->
                    state.copy(
                        searchInput = suggestion.label,
                        searchSuggestions = emptyList(),
                    )
                }
                viewModelScope.launch {
                    executeDiscoverTabSearch(
                        rawInput = suggestion.query,
                        cleaned = suggestion.query.trim().removePrefix("#").trim(),
                        isTagPrefix = suggestion.type == SearchSuggestionType.TAG,
                    )
                }
                return
            }

            HomeTab.ARTWORKS -> {
                _rawState.update { state ->
                    state.copy(
                        searchInput = suggestion.label,
                        searchSuggestions = emptyList(),
                    )
                }
                viewModelScope.launch {
                    executeStaticTabSearch(
                        rawInput = suggestion.query,
                        cleaned = suggestion.query.trim().removePrefix("#").trim(),
                        isTagPrefix = suggestion.type == SearchSuggestionType.TAG,
                        expectedTab = HomeTab.ARTWORKS,
                    )
                }
                return
            }

            HomeTab.LIVE -> {
                val cleanSuggestion = suggestion.query.trim().removePrefix("#").trim()
                val nextLiveFilter = when (suggestion.type) {
                    SearchSuggestionType.CATEGORY -> LiveFilterState(selectedCategory = cleanSuggestion)
                    SearchSuggestionType.SERIES -> LiveFilterState(selectedSeries = cleanSuggestion)
                    SearchSuggestionType.TAG -> LiveFilterState(selectedTags = setOf(cleanSuggestion.lowercase()))
                    SearchSuggestionType.TITLE -> LiveFilterState(query = cleanSuggestion)
                }
                _rawState.update { state ->
                    state.copy(
                        liveFilter = nextLiveFilter,
                        isActiveColorSearch = false,
                        activeQuery = cleanSuggestion.ifEmpty { WallpaperRepository.HOME_TRENDING_KEY },
                        searchInput = suggestion.label,
                        searchSuggestions = emptyList(),
                        scrollToTopSignal = state.scrollToTopSignal + 1,
                    )
                }
                loadFeed(forceRefresh = false)
                return
            }

            HomeTab.MATCHING -> {
                _rawState.update { state ->
                    state.copy(
                        searchInput = suggestion.label,
                        searchSuggestions = emptyList(),
                    )
                }
                viewModelScope.launch {
                    val filtered = withContext(Dispatchers.Default) {
                        matchingWallpaperRepository.searchMatchingWallpapers(
                            rawQuery = suggestion.query,
                            filterTab = _rawState.value.matchingFilterTab,
                        )
                    }
                    _rawState.update { state ->
                        if (state.selectedTab != HomeTab.MATCHING) return@update state
                        state.copy(
                            matchingWallpapers = filtered,
                            scrollToTopSignal = state.scrollToTopSignal + 1,
                        )
                    }
                }
                return
            }

            HomeTab.SPATIAL_3D -> {
                _rawState.update { state ->
                    state.copy(
                        searchInput = suggestion.label,
                        searchSuggestions = emptyList(),
                    )
                }
                viewModelScope.launch {
                    val filtered = withContext(Dispatchers.Default) {
                        spatialWallpaperRepository.searchSpatialWallpapers(suggestion.query)
                    }
                    _rawState.update { state ->
                        if (state.selectedTab != HomeTab.SPATIAL_3D) return@update state
                        state.copy(
                            spatialWallpapers = filtered,
                            scrollToTopSignal = state.scrollToTopSignal + 1,
                        )
                    }
                }
                return
            }
        }
    }

    private suspend fun executeAiArtSearch(rawQuery: String) {
        val cleaned = rawQuery.trim().removePrefix("#").trim()
        if (!aiWallpaperRepository.hasItemsInMemory) {
            runCatching { aiWallpaperRepository.getAiWallpapers(forceRefresh = false) }
        }
        if (cleaned.isEmpty()) {
            val allAi = aiWallpaperRepository.getCachedWallpapers().distinctBy { it.id }
            _rawState.update { state ->
                if (state.selectedTab != HomeTab.AI_ART) return@update state
                state.copy(
                    activeQuery = WallpaperRepository.HOME_TRENDING_KEY,
                    staticFilter = StaticFilterState(),
                    isActiveColorSearch = false,
                    aiArtItems = allAi,
                    feedStatus = if (allAi.isNotEmpty()) {
                        FeedStatus.Success(allAi)
                    } else {
                        FeedStatus.Error(
                            aiWallpaperRepository.errorMessage.value
                                ?.let(UserFacingErrorMapper::sanitizeMessage)
                                ?: UserFacingErrorMapper.GENERIC_WALLPAPER_ERROR,
                        )
                    },
                    currentPage = 1,
                    hasMore = false,
                    isRefreshing = false,
                    isLoadingMore = false,
                    bannerMessage = null,
                    scrollToTopSignal = state.scrollToTopSignal + 1,
                )
            }
            return
        }
        val results = withContext(Dispatchers.Default) {
            aiWallpaperRepository.searchAiWallpapers(cleaned)
        }
        _rawState.update { state ->
            if (state.selectedTab != HomeTab.AI_ART) return@update state
            state.copy(
                activeQuery = cleaned,
                aiArtItems = results,
                feedStatus = if (results.isNotEmpty()) {
                    FeedStatus.Success(results)
                } else {
                    FeedStatus.Error("No AI Art wallpapers found for \"$cleaned\".")
                },
                currentPage = 1,
                hasMore = false,
                isRefreshing = false,
                isLoadingMore = false,
                bannerMessage = null,
                scrollToTopSignal = state.scrollToTopSignal + 1,
            )
        }
    }

    private suspend fun executeDiscoverTabSearch(
        rawInput: String,
        cleaned: String,
        isTagPrefix: Boolean,
    ) {
        if (cleaned.isEmpty()) {
            _rawState.update { state ->
                if (state.selectedTab != HomeTab.DISCOVER) return@update state
                state.copy(
                    staticFilter = StaticFilterState(),
                    isActiveColorSearch = false,
                    activeQuery = WallpaperRepository.HOME_TRENDING_KEY,
                    scrollToTopSignal = state.scrollToTopSignal + 1,
                )
            }
            loadFeed(forceRefresh = false)
            return
        }
        val snapshot = _rawState.value
        val results = withContext(Dispatchers.Default) {
            val staticResults = container.staticCatalogRepository.searchRanked(
                rawQuery = cleaned,
                categoryFilter = null,
                isColorSearch = false,
                filter = snapshot.filter,
            )
            val liveFilter = if (isTagPrefix) {
                LiveFilterState(selectedTags = setOf(cleaned.lowercase()))
            } else {
                LiveFilterState(query = cleaned)
            }
            val liveResults = liveWallpaperRepository
                .getCachedCatalogSnapshot(filterState = liveFilter, page = 1, pageSize = 60)
                ?.items
                .orEmpty()
            val spatialResults = spatialWallpaperRepository
                .searchSpatialWallpapers(cleaned)
                .map { it.toAppWallpaper() }
            val aiResults = aiWallpaperRepository.searchAiWallpapers(cleaned)
            interleaveDiscoverFeed(
                artworks = staticResults,
                liveItems = liveResults,
                spatialItems = spatialResults,
                aiArtItems = aiResults,
                interval = 5,
                pageOffset = 0,
            ).ifEmpty {
                (staticResults + liveResults + spatialResults + aiResults).distinctBy { it.id }
            }.distinctBy { it.id }
        }
        val nextStaticFilter = if (isTagPrefix) {
            StaticFilterState(selectedTag = cleaned)
        } else {
            StaticFilterState(searchQuery = cleaned)
        }
        _rankedSearchResults.value = results
        _rawState.update { state ->
            if (state.selectedTab != HomeTab.DISCOVER) return@update state
            state.copy(
                discoverItems = results,
                staticFilter = nextStaticFilter,
                isActiveColorSearch = false,
                activeQuery = cleaned,
                feedStatus = if (results.isNotEmpty()) {
                    FeedStatus.Success(results)
                } else {
                    FeedStatus.Error("No wallpapers found for \"$cleaned\".")
                },
                currentPage = 1,
                hasMore = false,
                isRefreshing = false,
                isLoadingMore = false,
                bannerMessage = null,
                scrollToTopSignal = state.scrollToTopSignal + 1,
            )
        }
    }

    private suspend fun executeStaticTabSearch(
        rawInput: String,
        cleaned: String,
        isTagPrefix: Boolean,
        expectedTab: HomeTab,
    ) {
        if (cleaned.isEmpty()) {
            _rawState.update { state ->
                if (state.selectedTab != expectedTab) return@update state
                state.copy(
                    staticFilter = StaticFilterState(),
                    isActiveColorSearch = false,
                    activeQuery = WallpaperRepository.HOME_TRENDING_KEY,
                    scrollToTopSignal = state.scrollToTopSignal + 1,
                )
            }
            loadFeed(forceRefresh = false)
            return
        }
        val snapshot = _rawState.value
        val results = withContext(Dispatchers.Default) {
            container.staticCatalogRepository.searchRanked(
                rawQuery = cleaned,
                categoryFilter = snapshot.staticFilter.selectedCategory,
                isColorSearch = false,
                filter = snapshot.filter,
            )
        }
        val nextStaticFilter = if (isTagPrefix) {
            StaticFilterState(selectedTag = cleaned)
        } else {
            StaticFilterState(searchQuery = cleaned)
        }
        _rankedSearchResults.value = results
        _rawState.update { state ->
            if (state.selectedTab != expectedTab) return@update state
            state.withTabItems(expectedTab, results).copy(
                staticFilter = nextStaticFilter,
                isActiveColorSearch = false,
                activeQuery = cleaned,
                feedStatus = if (results.isNotEmpty()) {
                    FeedStatus.Success(results)
                } else {
                    FeedStatus.Error("No wallpapers found for \"$cleaned\".")
                },
                currentPage = 1,
                hasMore = false,
                isRefreshing = false,
                isLoadingMore = false,
                bannerMessage = null,
                scrollToTopSignal = state.scrollToTopSignal + 1,
            )
        }
    }

    fun toggleLiveCategory(category: String) {
        searchDebounceJob?.cancel()
        searchSuggestionJob?.cancel()
        _rawState.update { state ->
            val isSwitchingBetweenCategories = state.liveFilter.selectedCategory != null &&
                !state.liveFilter.selectedCategory.equals(category.trim(), ignoreCase = true)
            val activeTag = state.liveFilter.selectedTags.firstOrNull()
            val tagExistsInNewCategory = activeTag != null &&
                state.liveCatalogFacets.tagsFor(category).any { it.query.equals(activeTag, ignoreCase = true) }
            val nextLiveFilter = state.liveFilter.toggleCategory(
                category = category,
                clearTagIfSwitchingCategory = isSwitchingBetweenCategories && !tagExistsInNewCategory,
            )
            val displayLabel = nextLiveFilter.displayInputText()
            // Clear stale free-text search on the 4K Artworks tab when user pivots to a Live Category chip.
            val cleanedStaticFilter = if (state.staticFilter.searchQuery.isNotBlank()) {
                StaticFilterState()
            } else {
                state.staticFilter
            }
            state.copy(
                liveFilter = nextLiveFilter,
                staticFilter = cleanedStaticFilter,
                isActiveColorSearch = false,
                activeQuery = displayLabel.removePrefix("#").ifEmpty { WallpaperRepository.HOME_TRENDING_KEY },
                searchInput = "",
                searchSuggestions = emptyList(),
                scrollToTopSignal = state.scrollToTopSignal + 1,
            )
        }
        loadFeed(forceRefresh = false)
    }

    fun toggleLiveSeries(series: String) {
        searchDebounceJob?.cancel()
        searchSuggestionJob?.cancel()
        _rawState.update { state ->
            val nextLiveFilter = state.liveFilter.toggleSeries(series)
            val displayLabel = nextLiveFilter.displayInputText()
            val syncedStaticFilter = nextLiveFilter.selectedSeries?.let {
                StaticFilterState(searchQuery = it)
            } ?: StaticFilterState()
            state.copy(
                liveFilter = nextLiveFilter,
                staticFilter = syncedStaticFilter,
                isActiveColorSearch = false,
                activeQuery = displayLabel.removePrefix("#").ifEmpty { WallpaperRepository.HOME_TRENDING_KEY },
                searchInput = "",
                searchSuggestions = emptyList(),
                scrollToTopSignal = state.scrollToTopSignal + 1,
            )
        }
        loadFeed(forceRefresh = false)
    }

    fun toggleLiveTag(tagQuery: String) {
        searchDebounceJob?.cancel()
        searchSuggestionJob?.cancel()
        _rawState.update { state ->
            val nextLiveFilter = state.liveFilter.toggleTag(tagQuery)
            val displayLabel = nextLiveFilter.displayInputText()
            val cleanedStaticFilter = if (state.staticFilter.searchQuery.isNotBlank()) {
                StaticFilterState()
            } else {
                state.staticFilter
            }
            state.copy(
                liveFilter = nextLiveFilter,
                staticFilter = cleanedStaticFilter,
                isActiveColorSearch = false,
                activeQuery = displayLabel.removePrefix("#").ifEmpty { WallpaperRepository.HOME_TRENDING_KEY },
                searchInput = "",
                searchSuggestions = emptyList(),
                scrollToTopSignal = state.scrollToTopSignal + 1,
            )
        }
        loadFeed(forceRefresh = false)
    }

    fun clearLiveFilters() {
        searchDebounceJob?.cancel()
        searchSuggestionJob?.cancel()
        _rawState.update { state ->
            state.copy(
                liveFilter = LiveFilterState(),
                staticFilter = StaticFilterState(),
                isActiveColorSearch = false,
                activeQuery = WallpaperRepository.HOME_TRENDING_KEY,
                searchInput = "",
                searchSuggestions = emptyList(),
                scrollToTopSignal = state.scrollToTopSignal + 1,
            )
        }
        loadFeed(forceRefresh = false)
    }

    fun toggleStaticCategory(category: String) {
        searchDebounceJob?.cancel()
        searchSuggestionJob?.cancel()
        _rawState.update { state ->
            val nextStaticFilter = state.staticFilter.toggleCategory(category)
            val cleanedLiveFilter = if (state.liveFilter.query.isNotBlank() || state.liveFilter.selectedSeries != null) {
                LiveFilterState()
            } else {
                state.liveFilter
            }
            val scopeKey = buildStaticTagScopeKey(nextStaticFilter.selectedCategory, state.filter)
            val cachedVerified = verifiedStaticTagsByScope[scopeKey]?.values?.toList().orEmpty()
            state.copy(
                staticFilter = nextStaticFilter,
                liveFilter = cleanedLiveFilter,
                isActiveColorSearch = false,
                verifiedStaticTags = cachedVerified,
                activeQuery = nextStaticFilter.toQueryKey(WallpaperRepository.HOME_TRENDING_KEY),
                searchInput = "",
                searchSuggestions = emptyList(),
                scrollToTopSignal = state.scrollToTopSignal + 1,
            )
        }
        loadFeed(forceRefresh = false)
    }

    fun toggleStaticTag(tagQuery: String) {
        searchDebounceJob?.cancel()
        searchSuggestionJob?.cancel()
        _rawState.update { state ->
            val nextStaticFilter = state.staticFilter.toggleTag(tagQuery)
            val cleanedLiveFilter = if (state.liveFilter.query.isNotBlank() || state.liveFilter.selectedSeries != null) {
                LiveFilterState()
            } else {
                state.liveFilter
            }
            state.copy(
                staticFilter = nextStaticFilter,
                liveFilter = cleanedLiveFilter,
                isActiveColorSearch = false,
                activeQuery = nextStaticFilter.toQueryKey(WallpaperRepository.HOME_TRENDING_KEY),
                searchInput = "",
                searchSuggestions = emptyList(),
                scrollToTopSignal = state.scrollToTopSignal + 1,
            )
        }
        loadFeed(forceRefresh = false)
    }

    fun clearStaticFilters() {
        searchDebounceJob?.cancel()
        searchSuggestionJob?.cancel()
        _rawState.update { state ->
            val scopeKey = buildStaticTagScopeKey(null, state.filter)
            val cachedVerified = verifiedStaticTagsByScope[scopeKey]?.values?.toList().orEmpty()
            state.copy(
                staticFilter = StaticFilterState(),
                liveFilter = LiveFilterState(),
                isActiveColorSearch = false,
                verifiedStaticTags = cachedVerified,
                activeQuery = WallpaperRepository.HOME_TRENDING_KEY,
                searchInput = "",
                searchSuggestions = emptyList(),
                scrollToTopSignal = state.scrollToTopSignal + 1,
            )
        }
        loadFeed(forceRefresh = false)
    }

    fun selectTrendingTopic(topic: String) {
        searchDebounceJob?.cancel()
        searchSuggestionJob?.cancel()
        val cleanedTopic = topic.trim().removePrefix("#").trim()
        val isResetExplicit = cleanedTopic.isEmpty() ||
            cleanedTopic.equals("all", ignoreCase = true) ||
            cleanedTopic.equals(WallpaperRepository.HOME_TRENDING_KEY, ignoreCase = true)

        if (_rawState.value.isLiveTab) {
            if (isResetExplicit) {
                clearLiveFilters()
                return
            }
            val facets = _rawState.value.liveCatalogFacets
            when {
                facets.categories.any { it.query.equals(cleanedTopic, ignoreCase = true) } -> {
                    toggleLiveCategory(cleanedTopic)
                }
                facets.series.any { it.query.equals(cleanedTopic, ignoreCase = true) } -> {
                    toggleLiveSeries(cleanedTopic)
                }
                else -> {
                    val synced = CrossTabSearchSync.syncFromSearch(
                        rawQuery = cleanedTopic,
                        homeTrendingKey = WallpaperRepository.HOME_TRENDING_KEY,
                    )
                    _rawState.update { state ->
                        state.copy(
                            liveFilter = synced.liveFilter,
                            staticFilter = synced.staticFilter,
                            isActiveColorSearch = false,
                            activeQuery = synced.activeQueryForLive,
                            searchInput = "",
                            searchSuggestions = emptyList(),
                            scrollToTopSignal = state.scrollToTopSignal + 1,
                        )
                    }
                    loadFeed(forceRefresh = false)
                }
            }
            return
        }

        if (isResetExplicit) {
            clearStaticFilters()
            return
        }

        val isExploreCategory = AnimeCatalog.exploreCategories.any {
            it.title.equals(cleanedTopic, ignoreCase = true) || it.query.equals(cleanedTopic, ignoreCase = true)
        }
        if (isExploreCategory) {
            toggleStaticCategory(cleanedTopic)
            return
        }

        val currentActive = _rawState.value.activeQuery.trim().removePrefix("#").trim()
        val isReset = currentActive.equals(cleanedTopic, ignoreCase = true)
        val synced = if (isReset) {
            CrossTabSearchSync.syncFromSearch(
                rawQuery = "",
                homeTrendingKey = WallpaperRepository.HOME_TRENDING_KEY,
            )
        } else {
            CrossTabSearchSync.syncFromSearch(
                rawQuery = cleanedTopic,
                homeTrendingKey = WallpaperRepository.HOME_TRENDING_KEY,
            )
        }
        _rawState.update {
            it.copy(
                staticFilter = synced.staticFilter,
                liveFilter = synced.liveFilter,
                isActiveColorSearch = false,
                activeQuery = synced.activeQueryForStatic,
                searchInput = "",
                searchSuggestions = emptyList(),
                scrollToTopSignal = it.scrollToTopSignal + 1,
            )
        }
        loadFeed(forceRefresh = false)
    }

    fun selectTab(isLive: Boolean) {
        selectHomeTab(if (isLive) HomeTab.LIVE else HomeTab.DISCOVER)
    }

    fun selectPopularSeries(normalizedKey: String?) {
        val cleanKey = normalizedKey?.trim()?.takeIf { it.isNotEmpty() }
        val currentKey = _rawState.value.selectedPopularSeriesKey
        val nextKey = if (cleanKey == null || cleanKey.equals(currentKey, ignoreCase = true)) {
            null
        } else {
            cleanKey
        }
        searchDebounceJob?.cancel()
        searchSuggestionJob?.cancel()
        val instantPage = if (container.staticCatalogRepository.hasCatalogInMemory) {
            container.staticCatalogRepository.getInstantTabPageSnapshot(
                tab = HomeTab.ARTWORKS,
                filter = _rawState.value.filter,
                selectedSeriesKey = nextKey,
            )
        } else {
            null
        }
        if (instantPage != null) {
            feedJob?.cancel()
            loadMoreJob?.cancel()
            _rawState.update { state ->
                state.copy(
                    selectedTab = HomeTab.ARTWORKS,
                    isLiveTab = false,
                    selectedPopularSeriesKey = nextKey,
                    staticFilter = StaticFilterState(),
                    isActiveColorSearch = false,
                    activeQuery = WallpaperRepository.HOME_TRENDING_KEY,
                    searchInput = "",
                    searchSuggestions = emptyList(),
                    artworksItems = instantPage.items,
                    feedStatus = FeedStatus.Success(instantPage.items),
                    currentPage = 1,
                    hasMore = 1 < instantPage.pageCount,
                    isRefreshing = false,
                    isLoadingMore = false,
                    bannerMessage = null,
                    scrollToTopSignal = state.scrollToTopSignal + 1,
                )
            }
            return
        }
        _rawState.update { state ->
            state.copy(
                selectedTab = HomeTab.ARTWORKS,
                isLiveTab = false,
                selectedPopularSeriesKey = nextKey,
                staticFilter = StaticFilterState(),
                isActiveColorSearch = false,
                activeQuery = WallpaperRepository.HOME_TRENDING_KEY,
                searchInput = "",
                searchSuggestions = emptyList(),
                bannerMessage = null,
                scrollToTopSignal = state.scrollToTopSignal + 1,
            )
        }
        loadFeed(forceRefresh = false)
    }

    fun selectHomeTab(tab: HomeTab) {
        if (_rawState.value.selectedTab == tab) {
            // Re-tapping the active tab returns the feed to the top.
            _rawState.update { state ->
                state.copy(scrollToTopSignal = state.scrollToTopSignal + 1)
            }
            return
        }
        searchDebounceJob?.cancel()
        searchSuggestionJob?.cancel()

        // Double Wallpapers tab: dedicated showcase feed managed by DoubleWallpaperRepository.
        if (tab == HomeTab.DOUBLE) {
            feedJob?.cancel()
            loadMoreJob?.cancel()
            _rawState.update { state ->
                val activeDoubleItems = doubleWallpaperRepository.getItemsForMode(state.doubleFilterMode)
                state.copy(
                    selectedTab = tab,
                    isLiveTab = false,
                    doubleWallpapers = activeDoubleItems,
                    searchInput = "",
                    searchSuggestions = emptyList(),
                    activeQuery = WallpaperRepository.HOME_TRENDING_KEY,
                    staticFilter = StaticFilterState(),
                    liveFilter = LiveFilterState(),
                    isActiveColorSearch = false,
                    isRefreshing = false,
                    isLoadingMore = false,
                    hasMore = false,
                    bannerMessage = null,
                )
            }
            if (!doubleWallpaperRepository.hasItemsInMemory) {
                viewModelScope.launch {
                    doubleWallpaperRepository.loadDoubleWallpapers(forceRefresh = false)
                }
            }
            return
        }

        // Matching Wallpapers tab: dedicated showcase feed managed by MatchingWallpaperRepository.
        if (tab == HomeTab.MATCHING) {
            feedJob?.cancel()
            loadMoreJob?.cancel()
            _rawState.update { state ->
                val activeMatchingItems = matchingWallpaperRepository.getItemsForFilter(state.matchingFilterTab)
                state.copy(
                    selectedTab = tab,
                    isLiveTab = false,
                    matchingWallpapers = activeMatchingItems,
                    searchInput = "",
                    searchSuggestions = emptyList(),
                    activeQuery = WallpaperRepository.HOME_TRENDING_KEY,
                    staticFilter = StaticFilterState(),
                    liveFilter = LiveFilterState(),
                    isActiveColorSearch = false,
                    isRefreshing = false,
                    isLoadingMore = false,
                    hasMore = false,
                    bannerMessage = null,
                )
            }
            if (!matchingWallpaperRepository.hasItemsInMemory) {
                viewModelScope.launch {
                    matchingWallpaperRepository.loadMatchingWallpapers(forceRefresh = false)
                }
            }
            return
        }

        // 3D Spatial Wallpapers tab: dedicated 3D grid managed by SpatialWallpaperRepository.
        if (tab == HomeTab.SPATIAL_3D) {
            feedJob?.cancel()
            loadMoreJob?.cancel()
            _rawState.update { state ->
                val activeSpatialItems = spatialWallpaperRepository.items.value
                state.copy(
                    selectedTab = tab,
                    isLiveTab = false,
                    spatialWallpapers = activeSpatialItems,
                    searchInput = "",
                    searchSuggestions = emptyList(),
                    activeQuery = WallpaperRepository.HOME_TRENDING_KEY,
                    staticFilter = StaticFilterState(),
                    liveFilter = LiveFilterState(),
                    isActiveColorSearch = false,
                    isRefreshing = false,
                    isLoadingMore = false,
                    hasMore = false,
                    bannerMessage = null,
                )
            }
            if (!spatialWallpaperRepository.hasItemsInMemory) {
                viewModelScope.launch {
                    spatialWallpaperRepository.loadSpatialWallpapers(forceRefresh = false)
                }
            }
            return
        }

        // Coming-soon placeholder tab (if any): instant switch, no feed fetch.
        if (tab.isComingSoonPlaceholder) {
            feedJob?.cancel()
            loadMoreJob?.cancel()
            _rawState.update { state ->
                state.copy(
                    selectedTab = tab,
                    isLiveTab = false,
                    searchInput = "",
                    searchSuggestions = emptyList(),
                    activeQuery = WallpaperRepository.HOME_TRENDING_KEY,
                    staticFilter = StaticFilterState(),
                    liveFilter = LiveFilterState(),
                    isActiveColorSearch = false,
                    isRefreshing = false,
                    isLoadingMore = false,
                    hasMore = false,
                    bannerMessage = null,
                )
            }
            return
        }

        // Rating Wallpapers tab: dedicated Hot/Rating CDN feed managed by RatingWallpaperRepository.
        if (tab == HomeTab.RATING) {
            feedJob?.cancel()
            loadMoreJob?.cancel()
            _rawState.update { state ->
                val activeRatingItems = ratingWallpaperRepository.getCachedWallpapers()
                    .ifEmpty { state.ratingItems }
                state.copy(
                    selectedTab = tab,
                    isLiveTab = false,
                    ratingItems = activeRatingItems,
                    searchInput = "",
                    searchSuggestions = emptyList(),
                    activeQuery = WallpaperRepository.HOME_TRENDING_KEY,
                    staticFilter = StaticFilterState(),
                    liveFilter = LiveFilterState(),
                    isActiveColorSearch = false,
                    isRefreshing = false,
                    isLoadingMore = false,
                    hasMore = false,
                    bannerMessage = null,
                )
            }
            if (!ratingWallpaperRepository.hasItemsInMemory) {
                viewModelScope.launch {
                    ratingWallpaperRepository.getRatingWallpapers(forceRefresh = false)
                }
            }
            return
        }

        // Instant 0ms RAM switch for dedicated AI Art catalog (`ai_wallpapers_v1.json`).
        if (tab == HomeTab.AI_ART) {
            feedJob?.cancel()
            loadMoreJob?.cancel()
            val cachedAi = aiWallpaperRepository.getCachedWallpapers().distinctBy { it.id }
            _rawState.update { state ->
                val resolvedAi = cachedAi.ifEmpty { state.aiArtItems }
                state.copy(
                    selectedTab = tab,
                    isLiveTab = false,
                    searchInput = "",
                    searchSuggestions = emptyList(),
                    activeQuery = WallpaperRepository.HOME_TRENDING_KEY,
                    staticFilter = StaticFilterState(),
                    liveFilter = LiveFilterState(),
                    isActiveColorSearch = false,
                    aiArtItems = resolvedAi,
                    feedStatus = if (resolvedAi.isNotEmpty()) FeedStatus.Success(resolvedAi) else FeedStatus.Loading,
                    currentPage = 1,
                    hasMore = false,
                    isRefreshing = false,
                    isLoadingMore = false,
                    bannerMessage = null,
                )
            }
            if (!aiWallpaperRepository.hasItemsInMemory) {
                loadFeed(forceRefresh = false)
            }
            return
        }

        val isLive = tab == HomeTab.LIVE
        feedJob?.cancel()
        loadMoreJob?.cancel()
        _rawState.update { state ->
            val cleanLiveFilter = LiveFilterState()
            val cleanStaticFilter = StaticFilterState()
            val scopeKey = buildStaticTagScopeKey(null, state.filter)
            val cachedVerified = verifiedStaticTagsByScope[scopeKey]?.values?.toList().orEmpty()
            val existingTabItems = state.itemsForGridTab(tab)
            state.copy(
                selectedTab = tab,
                isLiveTab = isLive,
                liveFilter = cleanLiveFilter,
                staticFilter = cleanStaticFilter,
                isActiveColorSearch = false,
                verifiedStaticTags = if (!isLive) cachedVerified else state.verifiedStaticTags,
                activeQuery = WallpaperRepository.HOME_TRENDING_KEY,
                searchInput = "",
                searchSuggestions = emptyList(),
                feedStatus = if (existingTabItems.isNotEmpty()) FeedStatus.Success(existingTabItems) else state.feedStatus,
                isRefreshing = false,
                isLoadingMore = false,
                bannerMessage = null,
            )
        }

        if (isLive && liveWallpaperRepository.hasCatalogInMemory) {
            feedJob = viewModelScope.launch {
                val cleanLiveFilter = LiveFilterState()
                val liveSnapshot = withContext(Dispatchers.Default) {
                    liveWallpaperRepository.getCachedCatalogSnapshot(
                        filterState = cleanLiveFilter,
                        page = 1,
                        pageSize = com.example.data.repository.LiveWallpaperRepository.DEFAULT_PAGE_SIZE,
                    )
                }
                if (liveSnapshot != null) {
                    _rawState.update { state ->
                        if (state.selectedTab != tab) return@update state
                        val existingLive = state.liveItems
                        val preservedLive = if (existingLive.size >= liveSnapshot.items.size && existingLive.isNotEmpty()) {
                            existingLive
                        } else {
                            liveSnapshot.items
                        }
                        val pageSize = com.example.data.repository.LiveWallpaperRepository.DEFAULT_PAGE_SIZE.coerceAtLeast(1)
                        val restoredPage = ((preservedLive.size + pageSize - 1) / pageSize).coerceAtLeast(1)
                        state.copy(
                            liveItems = preservedLive,
                            feedStatus = FeedStatus.Success(preservedLive),
                            liveTotalCount = liveSnapshot.totalCount,
                            currentPage = restoredPage,
                            hasMore = preservedLive.size < liveSnapshot.totalCount || liveSnapshot.hasMore,
                            isRefreshing = false,
                            isLoadingMore = false,
                            bannerMessage = null,
                        )
                    }
                } else {
                    loadFeed(forceRefresh = false)
                }
            }
            return
        }

        if (!isLive && container.staticCatalogRepository.hasCatalogInMemory) {
            feedJob = viewModelScope.launch {
                val snapshotState = _rawState.value
                val cleanStaticFilter = StaticFilterState()
                val computedPair = withContext(Dispatchers.Default) {
                    val instantStaticPage = container.staticCatalogRepository.getInstantTabPageSnapshot(
                        tab = tab,
                        filter = snapshotState.filter,
                        selectedSeriesKey = if (tab == HomeTab.ARTWORKS) snapshotState.selectedPopularSeriesKey else null,
                    ) ?: return@withContext null
                    val displayItems = mixDiscoverFeedIfApplicable(
                        tab = tab,
                        baseItems = instantStaticPage.items,
                        page = 1,
                        activeQuery = WallpaperRepository.HOME_TRENDING_KEY,
                        staticFilter = cleanStaticFilter,
                        filter = snapshotState.filter,
                    )
                    instantStaticPage to displayItems
                }
                if (computedPair != null) {
                    val (instantStaticPage, displayItems) = computedPair
                    _rawState.update { state ->
                        if (state.selectedTab != tab) return@update state
                        val existing = state.itemsForGridTab(tab)
                        val preservedItems = if (existing.size >= displayItems.size && existing.isNotEmpty()) {
                            existing
                        } else {
                            displayItems
                        }
                        val pageSize = displayItems.size.coerceAtLeast(1)
                        val restoredPage = ((preservedItems.size + pageSize - 1) / pageSize).coerceAtLeast(1)
                        state.withTabItems(tab, preservedItems).copy(
                            feedStatus = FeedStatus.Success(preservedItems),
                            currentPage = restoredPage,
                            hasMore = restoredPage < instantStaticPage.pageCount,
                            isRefreshing = false,
                            isLoadingMore = false,
                            bannerMessage = null,
                        )
                    }
                } else {
                    loadFeed(forceRefresh = false)
                }
            }
            return
        }

        loadFeed(forceRefresh = false)
    }

    private fun computeSearchSuggestions(
        rawInput: String,
        selectedTab: HomeTab,
    ): List<LiveSearchSuggestion> {
        val cleaned = rawInput.trim().removePrefix("#").trim()
        if (cleaned.isEmpty()) return emptyList()
        return when (selectedTab) {
            HomeTab.DISCOVER -> computeDiscoverSearchSuggestions(rawInput, limit = 8)
            HomeTab.ARTWORKS -> container.staticCatalogRepository.getSearchSuggestions(rawInput, limit = 8)
            HomeTab.SPATIAL_3D -> spatialWallpaperRepository.getSearchSuggestions(rawInput, limit = 8)
            HomeTab.LIVE -> liveWallpaperRepository.getSearchSuggestions(rawInput, limit = 8)
            HomeTab.DOUBLE -> doubleWallpaperRepository.getSearchSuggestions(rawInput, limit = 8)
            HomeTab.MATCHING -> matchingWallpaperRepository.getSearchSuggestions(rawInput, limit = 8)
            HomeTab.AI_ART -> aiWallpaperRepository.getSearchSuggestions(rawInput, limit = 8)
            HomeTab.RATING -> ratingWallpaperRepository.getSearchSuggestions(rawInput, limit = 8)
        }
    }

    /**
     * Suggestions strictly for the composite Discover tab (Artworks + Live + 3D Spatial + AI Art),
     * completely excluding Double, Matching, and Rating repositories.
     */
    private fun computeDiscoverSearchSuggestions(
        rawInput: String,
        limit: Int = 8,
    ): List<LiveSearchSuggestion> {
        val merged = LinkedHashMap<String, LiveSearchSuggestion>()
        fun absorb(items: List<LiveSearchSuggestion>) {
            for (item in items) {
                if (merged.size >= limit) return
                val key = "${item.type.name}:${item.query.trim().lowercase()}"
                if (key !in merged) {
                    merged[key] = item
                }
            }
        }
        absorb(container.staticCatalogRepository.getSearchSuggestions(rawInput, limit = limit))
        absorb(liveWallpaperRepository.getSearchSuggestions(rawInput, limit = limit))
        absorb(spatialWallpaperRepository.getSearchSuggestions(rawInput, limit = limit))
        absorb(aiWallpaperRepository.getSearchSuggestions(rawInput, limit = limit))
        return merged.values.toList()
    }

    fun applyFilter(newFilter: WallpaperFilter) {
        searchDebounceJob?.cancel()
        val filterChanged = _rawState.value.filter != newFilter
        val activeStaticCategory = _rawState.value.staticFilter.selectedCategory
        _rawState.update {
            val nextVerified = if (filterChanged) {
                val scopeKey = buildStaticTagScopeKey(activeStaticCategory, newFilter)
                verifiedStaticTagsByScope[scopeKey]?.values?.toList().orEmpty()
            } else {
                it.verifiedStaticTags
            }
            it.copy(
                filter = newFilter,
                hiddenEmptyStaticCategories = if (filterChanged) emptySet() else it.hiddenEmptyStaticCategories,
                verifiedStaticTags = nextVerified,
                bannerMessage = null,
                scrollToTopSignal = it.scrollToTopSignal + 1,
            )
        }
        viewModelScope.launch {
            settingsStore.setPreferredResolution(newFilter.resolution)
        }
        if (filterChanged) {
            searchCoverWarmupJob?.cancel()
        }
        loadFeed(forceRefresh = false)
    }

    fun refreshFeed() {
        val current = _rawState.value
        val nowMs = System.currentTimeMillis()
        if (current.isRefreshing || (nowMs - lastManualRefreshTriggeredAtMs) in 0L until 400L) {
            return
        }
        lastManualRefreshTriggeredAtMs = nowMs
        searchDebounceJob?.cancel()
        if (current.selectedTab == HomeTab.DOUBLE) {
            viewModelScope.launch {
                doubleWallpaperRepository.loadDoubleWallpapers(forceRefresh = true)
            }
            return
        }
        if (current.selectedTab == HomeTab.MATCHING) {
            viewModelScope.launch {
                matchingWallpaperRepository.loadMatchingWallpapers(forceRefresh = true)
            }
            return
        }
        if (current.selectedTab == HomeTab.SPATIAL_3D) {
            viewModelScope.launch {
                spatialWallpaperRepository.loadSpatialWallpapers(forceRefresh = true)
            }
            return
        }
        if (current.selectedTab == HomeTab.RATING) {
            _rawState.update { it.copy(isRefreshing = true, bannerMessage = null) }
            viewModelScope.launch {
                try {
                    val refreshed = ratingWallpaperRepository.getRatingWallpapers(forceRefresh = true)
                    val repoErr = ratingWallpaperRepository.errorMessage.value
                    _rawState.update { state ->
                        val activeItems = if (state.selectedTab == HomeTab.RATING && state.searchInput.isNotBlank()) {
                            ratingWallpaperRepository.searchRatingWallpapers(state.searchInput)
                        } else {
                            refreshed
                        }
                        state.copy(
                            ratingItems = activeItems,
                            isRefreshing = false,
                        )
                    }
                    if (!repoErr.isNullOrBlank() && refreshed.isNotEmpty()) {
                        _events.emit(UiEvent.ShowMessage(UserFacingErrorMapper.sanitizeMessage(repoErr)))
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    _rawState.update { it.copy(isRefreshing = false) }
                    _events.emit(
                        UiEvent.ShowMessage(
                            UserFacingErrorMapper.mapThrowable(e, "MainViewModel", "refreshRatingFeed"),
                        ),
                    )
                }
            }
            return
        }
        if (current.selectedTab == HomeTab.AI_ART) {
            _rawState.update { it.copy(isRefreshing = true, bannerMessage = null) }
            viewModelScope.launch {
                try {
                    val refreshed = aiWallpaperRepository.getAiWallpapers(forceRefresh = true).distinctBy { it.id }
                    val repoErr = aiWallpaperRepository.errorMessage.value
                    val activeItems = withContext(Dispatchers.Default) {
                        val snap = _rawState.value
                        if (snap.selectedTab == HomeTab.AI_ART && snap.searchInput.isNotBlank()) {
                            aiWallpaperRepository.searchAiWallpapers(snap.searchInput)
                        } else {
                            refreshed
                        }
                    }
                    _rawState.update { state ->
                        if (state.selectedTab != HomeTab.AI_ART) {
                            return@update state.copy(aiArtItems = refreshed, isRefreshing = false)
                        }
                        state.copy(
                            aiArtItems = activeItems,
                            feedStatus = if (activeItems.isNotEmpty()) {
                                FeedStatus.Success(activeItems)
                            } else {
                                FeedStatus.Error(
                                    repoErr?.let(UserFacingErrorMapper::sanitizeMessage)
                                        ?: UserFacingErrorMapper.GENERIC_WALLPAPER_ERROR,
                                )
                            },
                            hasMore = false,
                            isRefreshing = false,
                            isLoadingMore = false,
                        )
                    }
                    if (!repoErr.isNullOrBlank() && refreshed.isNotEmpty()) {
                        _events.emit(UiEvent.ShowMessage(UserFacingErrorMapper.sanitizeMessage(repoErr)))
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    _rawState.update { it.copy(isRefreshing = false) }
                    _events.emit(
                        UiEvent.ShowMessage(
                            UserFacingErrorMapper.mapThrowable(e, "MainViewModel", "refreshAiArtFeed"),
                        ),
                    )
                }
            }
            return
        }
        val isLive = current.isLiveTab
        if (isLive) {
            liveWallpaperRepository.rotateContentAndTags()
        }
        val nextRotation = if (!isLive) current.staticTagRotationVersion + 1 else current.staticTagRotationVersion
        _rawState.update {
            it.copy(
                isRefreshing = true,
                bannerMessage = null,
                staticTagRotationVersion = nextRotation,
                scrollToTopSignal = it.scrollToTopSignal + 1,
            )
        }
        loadFeed(forceRefresh = true)
    }

    fun loadMore() {
        val current = _rawState.value
        if (current.selectedTab == HomeTab.DOUBLE ||
            current.selectedTab == HomeTab.MATCHING ||
            current.selectedTab == HomeTab.SPATIAL_3D ||
            current.selectedTab == HomeTab.RATING ||
            current.selectedTab == HomeTab.AI_ART ||
            current.selectedTab.isComingSoonPlaceholder
        ) return
        if (current.isLoadingMore || !current.hasMore || current.feedStatus !is FeedStatus.Success) return
        val expectedCurrentPage = current.currentPage
        val nextPage = expectedCurrentPage + 1
        val expectedTab = current.selectedTab
        val expectedPopularSeriesKey = current.selectedPopularSeriesKey
        val expectedQuery = current.activeQuery
        val expectedIsLive = current.isLiveTab
        val expectedFilter = current.filter
        val expectedLiveFilter = current.liveFilter
        val expectedStaticFilter = current.staticFilter
        val expectedIsColorSearch = current.isActiveColorSearch

        // Update synchronously before launch to prevent duplicate triggers in the same frame.
        _rawState.update { it.copy(isLoadingMore = true) }

        loadMoreJob?.cancel()
        loadMoreJob = viewModelScope.launch {
            try {
                if (expectedTab == HomeTab.ARTWORKS && !expectedPopularSeriesKey.isNullOrBlank()) {
                    val pageResult = container.staticCatalogRepository.getSeriesPage(
                        normalizedSeriesKey = expectedPopularSeriesKey,
                        filter = expectedFilter,
                        page = nextPage,
                        forceRefresh = false,
                    )
                    _rawState.update { state ->
                        if (state.selectedTab != expectedTab ||
                            state.currentPage != expectedCurrentPage ||
                            state.selectedPopularSeriesKey != expectedPopularSeriesKey ||
                            state.filter != expectedFilter
                        ) {
                            return@update state.copy(isLoadingMore = false)
                        }
                        val existing = (state.feedStatus as? FeedStatus.Success)?.items.orEmpty()
                        val merged = (existing + pageResult.items).distinctBy { it.id }
                        val addedNewItems = merged.size > existing.size
                        state.copy(
                            artworksItems = if (merged.isNotEmpty()) merged else state.artworksItems,
                            feedStatus = if (merged.isNotEmpty()) FeedStatus.Success(merged) else state.feedStatus,
                            currentPage = if (addedNewItems) nextPage else state.currentPage,
                            hasMore = (nextPage < pageResult.pageCount) && addedNewItems,
                            isLoadingMore = false,
                        )
                    }
                    return@launch
                }

                val result = repository.getWallpapers(
                    query = expectedQuery,
                    isLive = expectedIsLive,
                    filter = expectedFilter,
                    page = nextPage,
                    forceRefresh = false,
                    liveFilter = if (expectedIsLive) expectedLiveFilter else null,
                    staticFilter = if (!expectedIsLive) expectedStaticFilter else null,
                    isColorSearch = expectedIsColorSearch,
                )
                val existingSnapshot = (_rawState.value.feedStatus as? FeedStatus.Success)?.items.orEmpty()
                val (nextBatchPrepared, mergedPrepared, updatedBannersPrepared) = withContext(Dispatchers.Default) {
                    val nextBatch = mixDiscoverFeedIfApplicable(
                        tab = expectedTab,
                        baseItems = result.wallpapers,
                        page = nextPage,
                        activeQuery = expectedQuery,
                        staticFilter = expectedStaticFilter,
                        filter = expectedFilter,
                    )
                    val merged = (existingSnapshot + nextBatch).distinctBy { it.id }
                    val banners = if (!expectedIsLive &&
                        expectedQuery == WallpaperRepository.HOME_TRENDING_KEY &&
                        merged.isNotEmpty()
                    ) {
                        pickDistinctSeriesBanners(merged, limit = 10)
                    } else {
                        null
                    }
                    Triple(nextBatch, merged, banners)
                }
                _rawState.update { state ->
                    if (state.selectedTab != expectedTab ||
                        state.currentPage != expectedCurrentPage ||
                        state.selectedPopularSeriesKey != expectedPopularSeriesKey ||
                        state.activeQuery != expectedQuery ||
                        state.isLiveTab != expectedIsLive ||
                        state.filter != expectedFilter ||
                        state.isActiveColorSearch != expectedIsColorSearch ||
                        (expectedIsLive && state.liveFilter != expectedLiveFilter) ||
                        (!expectedIsLive && state.staticFilter != expectedStaticFilter)
                    ) {
                        return@update state.copy(isLoadingMore = false)
                    }
                    val latestExisting = (state.feedStatus as? FeedStatus.Success)?.items.orEmpty()
                    val finalMerged = if (latestExisting === existingSnapshot) {
                        mergedPrepared
                    } else {
                        (latestExisting + nextBatchPrepared).distinctBy { it.id }
                    }
                    val addedNewFinal = finalMerged.size > latestExisting.size
                    state.withTabItems(
                        expectedTab,
                        if (finalMerged.isNotEmpty()) finalMerged else state.itemsForGridTab(expectedTab),
                    ).copy(
                        feedStatus = if (finalMerged.isNotEmpty()) FeedStatus.Success(finalMerged) else state.feedStatus,
                        trendingBanners = updatedBannersPrepared ?: state.trendingBanners,
                        currentPage = if (addedNewFinal) nextPage else state.currentPage,
                        hasMore = result.hasMore && addedNewFinal,
                        isLoadingMore = false,
                        bannerMessage = result.warningMessage?.let(UserFacingErrorMapper::sanitizeMessage)
                            ?: if (addedNewFinal) null else state.bannerMessage,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _rawState.update {
                    it.copy(
                        isLoadingMore = false,
                        bannerMessage = UserFacingErrorMapper.mapThrowable(e, "MainViewModel", "loadMore"),
                    )
                }
            } finally {
                if (_rawState.value.isLoadingMore) {
                    _rawState.update { it.copy(isLoadingMore = false) }
                }
            }
        }
    }

    fun searchFromSearchScreen(
        query: String,
        isColorSearch: Boolean = false,
        preferLive: Boolean? = null,
        facetType: FacetType? = null,
    ) {
        searchDebounceJob?.cancel()
        searchSuggestionJob?.cancel()
        val raw = query.trim()
        val cleaned = raw.removePrefix("#").trim()
        val targetQuery = cleaned.ifEmpty { WallpaperRepository.HOME_TRENDING_KEY }

        viewModelScope.launch {
            val currentIsLive = _rawState.value.isLiveTab
            val (synced, resolvedIsLive, displaySearchInput) = withContext(Dispatchers.Default) {
                val matchedExploreCategory = AnimeCatalog.exploreCategories.firstOrNull {
                    it.title.equals(targetQuery, ignoreCase = true) || it.query.equals(targetQuery, ignoreCase = true)
                }
                val computedSync = CrossTabSearchSync.syncFromSearch(
                    rawQuery = raw,
                    isColorSearch = isColorSearch,
                    facetType = facetType,
                    matchedExploreCategoryTitle = matchedExploreCategory?.title,
                    homeTrendingKey = WallpaperRepository.HOME_TRENDING_KEY,
                )
                val isExploreDomain = matchedExploreCategory != null
                val nextIsLive = when {
                    preferLive != null -> preferLive
                    (isColorSearch || isExploreDomain) && currentIsLive -> {
                        val liveMatches = liveWallpaperRepository
                            .getCachedCatalogSnapshot(computedSync.liveFilter)
                            ?.items
                            .orEmpty()
                        liveMatches.isNotEmpty()
                    }
                    else -> currentIsLive
                }
                val nextSearchInput = when {
                    targetQuery == WallpaperRepository.HOME_TRENDING_KEY -> ""
                    !nextIsLive && computedSync.staticFilter.isChipFilterActive -> ""
                    else -> computedSync.searchInput
                }
                Triple(computedSync, nextIsLive, nextSearchInput)
            }

            _rawState.update { state ->
                val scopeKey = buildStaticTagScopeKey(synced.staticFilter.selectedCategory, state.filter)
                val cachedVerified = verifiedStaticTagsByScope[scopeKey]?.values?.toList().orEmpty()
                // Single Source of Truth: ALWAYS synchronize BOTH liveFilter AND staticFilter together
                // so switching between Live Wallpapers and 4K Artworks never resurrects stale search results.
                state.copy(
                    selectedTab = if (resolvedIsLive) HomeTab.LIVE else HomeTab.DISCOVER,
                    isLiveTab = resolvedIsLive,
                    selectedPopularSeriesKey = null,
                    liveFilter = synced.liveFilter,
                    staticFilter = synced.staticFilter,
                    isActiveColorSearch = isColorSearch,
                    verifiedStaticTags = if (!resolvedIsLive) cachedVerified else state.verifiedStaticTags,
                    activeQuery = if (resolvedIsLive) synced.activeQueryForLive else synced.activeQueryForStatic,
                    searchInput = displaySearchInput,
                    searchSuggestions = emptyList(),
                    scrollToTopSignal = state.scrollToTopSignal + 1,
                )
            }
            loadFeed(forceRefresh = false)
        }
    }

    fun getUnifiedSearchSuggestions(rawInput: String): List<LiveSearchSuggestion> {
        val cleaned = rawInput.trim().removePrefix("#").trim()
        if (cleaned.isEmpty() || isExcludedSearchKeyword(cleaned)) return emptyList()

        val merged = LinkedHashMap<String, LiveSearchSuggestion>()
        fun addSuggestions(items: List<LiveSearchSuggestion>) {
            for (suggestion in items) {
                if (merged.size >= 10) break
                if (isExcludedSearchKeyword(suggestion.label) || isExcludedSearchKeyword(suggestion.query)) {
                    continue
                }
                merged.putIfAbsent("${suggestion.type.name}:${suggestion.query.lowercase()}", suggestion)
            }
        }
        addSuggestions(liveWallpaperRepository.getSearchSuggestions(rawInput, limit = 5))
        addSuggestions(container.staticCatalogRepository.getSearchSuggestions(rawInput, limit = 6))
        addSuggestions(aiWallpaperRepository.getSearchSuggestions(rawInput, limit = 4))
        addSuggestions(spatialWallpaperRepository.getSearchSuggestions(rawInput, limit = 4))
        return merged.values.take(10)
    }

    fun addRecentSearch(query: String) {
        val clean = query.trim().removePrefix("#").trim()
        if (clean.isEmpty() || isExcludedSearchKeyword(clean)) return
        viewModelScope.launch {
            settingsStore.addRecentSearch(clean)
        }
    }

    fun removeRecentSearch(query: String) {
        viewModelScope.launch {
            settingsStore.removeRecentSearch(query)
        }
    }

    fun clearRecentSearches() {
        viewModelScope.launch {
            settingsStore.clearRecentSearches()
        }
    }

    fun restoreRecentSearches(list: List<String>) {
        viewModelScope.launch {
            settingsStore.restoreRecentSearches(list)
        }
    }

    /**
     * Executes unified SearchScreen queries strictly across the 4 permitted CDN repositories:
     * `StaticCatalogRepository` (Artworks), `LiveWallpaperRepository` (Live),
     * `SpatialWallpaperRepository` (3D Spatial), and `AiWallpaperRepository` (AI Art)
     * strictly off the Main thread on [Dispatchers.Default].
     * Double, Matching, and Rating repositories and keywords are completely excluded.
     */
    suspend fun executeUnifiedSearch(filterState: SearchFilterState): List<AppWallpaper> =
        withContext(Dispatchers.Default) {
            if (!filterState.hasAnyActiveFilter) return@withContext emptyList()

            val colorQuery = filterState.selectedColor?.query?.trim().orEmpty()
            val colorMaskTarget = if (colorQuery.isNotEmpty()) ColorBucketMask.maskForColorQuery(colorQuery) else 0
            val seriesClean = filterState.selectedSeries?.trim().orEmpty()
            val seriesKey = seriesClean.lowercase().replace(Regex("[^a-z0-9]+"), "")
            val tagClean = filterState.selectedTag?.trim()?.removePrefix("#")?.trim().orEmpty()
            val tagLower = tagClean.lowercase()
            val textQuery = filterState.submittedQuery.trim().removePrefix("#").trim()
            val categoryClean = filterState.selectedCategory?.trim().takeIf { !it.isNullOrBlank() }

            if (isExcludedSearchKeyword(textQuery) ||
                isExcludedSearchKeyword(seriesClean) ||
                isExcludedSearchKeyword(tagClean) ||
                isExcludedSearchKeyword(categoryClean)
            ) {
                return@withContext emptyList()
            }

            val primaryTextOrFacet = when {
                textQuery.isNotEmpty() -> textQuery
                seriesClean.isNotEmpty() -> seriesClean
                tagClean.isNotEmpty() -> tagClean
                else -> ""
            }

            fun matchesColor(wp: AppWallpaper): Boolean {
                if (colorQuery.isEmpty()) return true
                if (colorMaskTarget != 0) {
                    val effectiveMask = if (wp.colorMask != 0) {
                        wp.colorMask
                    } else {
                        ColorBucketMask.fromHexAndTone(wp.dominantColor, wp.tone)
                    }
                    if ((effectiveMask and colorMaskTarget) != 0) return true
                }
                val blob = "${wp.title} ${wp.tags.joinToString(" ")} ${wp.tone.orEmpty()}".lowercase()
                return when (colorQuery.lowercase()) {
                    "black and white", "b&w" -> blob.contains("monochrome") || (blob.contains("black") && blob.contains("white")) || blob.contains("bw")
                    "amber" -> blob.contains("amber") || blob.contains("orange") || blob.contains("gold") || blob.contains("yellow")
                    "teal" -> blob.contains("teal") || blob.contains("cyan") || blob.contains("emerald") || blob.contains("green")
                    else -> blob.contains(colorQuery.lowercase())
                }
            }

            fun matchesCategory(wp: AppWallpaper): Boolean {
                val cat = categoryClean ?: return true
                val catLower = cat.lowercase()
                val catKey = catLower.replace(Regex("[^a-z0-9]+"), "")
                if (wp.category.equals(cat, ignoreCase = true)) return true
                if (wp.category.lowercase().contains(catLower)) return true
                if (wp.tags.any { it.equals(cat, ignoreCase = true) || it.lowercase().contains(catLower) }) return true
                if (wp.title.lowercase().contains(catLower)) return true
                if (wp.precomputedSearchKey.contains(catLower) || (catKey.isNotEmpty() && wp.precomputedSearchKey.contains(catKey))) return true
                return false
            }

            fun matchesSecondaryFacets(wp: AppWallpaper, checkCategory: Boolean = false): Boolean {
                if (checkCategory && !matchesCategory(wp)) return false
                if (seriesClean.isNotEmpty()) {
                    val wpSeriesKey = wp.normalizedSeries.ifEmpty {
                        wp.animeSeries.lowercase().replace(Regex("[^a-z0-9]+"), "")
                    }
                    val seriesHit = (seriesKey.isNotEmpty() && (wpSeriesKey == seriesKey || wpSeriesKey.contains(seriesKey))) ||
                        wp.animeSeries.contains(seriesClean, ignoreCase = true) ||
                        wp.title.contains(seriesClean, ignoreCase = true) ||
                        wp.precomputedSearchKey.contains(seriesClean.lowercase())
                    if (!seriesHit) return false
                }
                if (tagLower.isNotEmpty()) {
                    val tagHit = wp.tags.any { it.contains(tagLower, ignoreCase = true) } ||
                        wp.precomputedSearchKey.contains(tagLower) ||
                        wp.title.contains(tagLower, ignoreCase = true)
                    if (!tagHit) return false
                }
                if (!matchesColor(wp)) return false
                return true
            }

            fun isAllowedSearchResult(wp: AppWallpaper): Boolean {
                if (isDoubleFavorite(wp) || isMatchingFavorite(wp)) return false
                if (wp.id.startsWith("rating_") || wp.category.equals("Rating", ignoreCase = true)) return false
                return true
            }

            suspend fun queryArtworks(): List<AppWallpaper> {
                val primaryStaticQuery = primaryTextOrFacet.ifEmpty { colorQuery }
                val primaryIsColor = primaryTextOrFacet.isEmpty() && colorQuery.isNotEmpty()
                return container.staticCatalogRepository.searchRanked(
                    rawQuery = primaryStaticQuery,
                    categoryFilter = categoryClean,
                    isColorSearch = primaryIsColor,
                    filter = WallpaperFilter(),
                ).filter { matchesSecondaryFacets(it, checkCategory = false) && isAllowedSearchResult(it) }
            }

            suspend fun queryLive(): List<AppWallpaper> {
                val liveFilter = LiveFilterState(
                    query = textQuery.ifEmpty { seriesClean },
                    selectedCategory = categoryClean,
                    selectedTags = if (tagClean.isNotEmpty()) setOf(tagClean) else emptySet(),
                )
                val page1 = liveWallpaperRepository.getCachedCatalogSnapshot(liveFilter, page = 1, pageSize = 50)
                val page2 = if (page1?.hasMore == true) {
                    liveWallpaperRepository.getCachedCatalogSnapshot(liveFilter, page = 2, pageSize = 50)
                } else {
                    null
                }
                return (page1?.items.orEmpty() + page2?.items.orEmpty())
                    .filter { wp ->
                        isAllowedSearchResult(wp) && if (textQuery.isNotEmpty() && seriesClean.isNotEmpty()) {
                            matchesSecondaryFacets(wp, checkCategory = false)
                        } else {
                            matchesColor(wp)
                        }
                    }
            }

            suspend fun querySpatial(): List<AppWallpaper> {
                if (!spatialWallpaperRepository.hasItemsInMemory) {
                    withContext(Dispatchers.IO) {
                        runCatching { spatialWallpaperRepository.loadSpatialWallpapers(forceRefresh = false) }
                    }
                }
                return spatialWallpaperRepository
                    .searchSpatialWallpapers(primaryTextOrFacet)
                    .map { it.toAppWallpaper() }
                    .filter { matchesSecondaryFacets(it, checkCategory = true) && isAllowedSearchResult(it) }
            }

            suspend fun queryAiArt(): List<AppWallpaper> {
                if (!aiWallpaperRepository.hasItemsInMemory) {
                    withContext(Dispatchers.IO) {
                        runCatching { aiWallpaperRepository.getAiWallpapers(forceRefresh = false) }
                    }
                }
                return aiWallpaperRepository
                    .searchAiWallpapers(primaryTextOrFacet)
                    .filter { matchesSecondaryFacets(it, checkCategory = true) && isAllowedSearchResult(it) }
            }

            val mergedResults: List<AppWallpaper> = coroutineScope {
                val artworksDeferred = async { queryArtworks() }
                val liveDeferred = async { queryLive() }
                val aiArtDeferred = async { queryAiArt() }
                val spatialDeferred = async { querySpatial() }

                val artworks = artworksDeferred.await()
                val live = liveDeferred.await()
                val aiArt = aiArtDeferred.await()
                val spatial = spatialDeferred.await()

                val orderedBuckets = if (filterState.preferLiveCategory && categoryClean != null) {
                    listOf(live, artworks, aiArt, spatial)
                } else {
                    listOf(artworks, live, aiArt, spatial)
                }
                orderedBuckets.flatten()
            }

            mergedResults.distinctBy { it.id }.take(180)
        }

    fun updateCategorySearch(query: String) {
        _categoryFilterText.value = query
    }

    /**
     * Loads 4-thumbnail preview strips and real wallpaper totals only for the currently
     * visible anime rows on CategoriesScreen (Anime 200+). Local Room/R2 caches hydrate
     * instantaneously; uncached rows fetch sequentially with pacing to protect API quotas.
     */
    fun requestAnimeCategoryPreviews(visibleCategories: List<AnimeCategory>) {
        if (visibleCategories.isEmpty()) return
        val activeFilter = _rawState.value.filter

        // Cancel pending preview job if the user keeps scrolling rapidly
        categoryPreviewJob?.cancel()
        categoryPreviewJob = viewModelScope.launch {
            // Phase 1: Instant local hydration from Room + R2 cache (0 network calls)
            for (category in visibleCategories) {
                val existing = _animeCategoryPreviews.value[category.id]
                if (existing != null && existing.thumbnailUrls.size >= 4 && !existing.isLoading) continue
                val cached = repository.getCachedAnimeCategoryPreview(category, activeFilter)
                if (cached != null && cached.thumbnailUrls.isNotEmpty()) {
                    _animeCategoryPreviews.update { map -> map + (category.id to cached) }
                }
            }

            // Wait briefly for scrolling to settle before firing network calls
            delay(250L)

            // Phase 2: Throttled network fetch only for visible uncached categories
            for (category in visibleCategories) {
                val current = _animeCategoryPreviews.value[category.id]
                if (current != null && current.thumbnailUrls.size >= 4 && current.totalCount > 4 && !current.isLoading) {
                    continue
                }
                if (!inFlightCategoryPreviewIds.add(category.id)) {
                    continue
                }
                if (current == null || current.thumbnailUrls.isEmpty()) {
                    _animeCategoryPreviews.update { map ->
                        map + (
                            category.id to AnimeSeriesPreview(
                                categoryId = category.id,
                                isLoading = true,
                            )
                        )
                    }
                }
                launch {
                    try {
                        categoryPreviewSemaphore.withPermit {
                            val fetched = try {
                                repository.fetchAnimeCategoryPreview(category, activeFilter)
                            } catch (e: CancellationException) {
                                throw e
                            } catch (_: Exception) {
                                current?.copy(isLoading = false)
                                    ?: AnimeSeriesPreview(categoryId = category.id, isLoading = false)
                            }
                            _animeCategoryPreviews.update { map -> map + (category.id to fetched) }
                            if (fetched.thumbnailUrls.isNotEmpty()) {
                                enqueueImageWarmup(fetched.thumbnailUrls, widthPx = 240, heightPx = 420)
                            }
                        }
                    } finally {
                        inFlightCategoryPreviewIds.remove(category.id)
                    }
                }
            }
        }
    }

    /**
     * Opens an Anime 200+ series directly into DetailPreviewScreen at the exact tapped tile,
     * pre-seeded with the already-loaded Page 1 wallpapers so the detail screen opens instantly
     * and can seamlessly paginate through all remaining (+N) wallpapers on swipe.
     */
    fun openAnimeCategoryInDetail(category: AnimeCategory) {
        collectionDetailJob?.cancel()
        collectionLoadMoreJob?.cancel()
        val activeFilter = _rawState.value.filter
        val preview = _animeCategoryPreviews.value[category.id]
        val initialItems = preview?.wallpapers.orEmpty()
        val initialTotal = maxOf(preview?.totalCount ?: 0, initialItems.size)
        val initialHasMore = initialItems.isNotEmpty() &&
            (initialItems.size < initialTotal || initialItems.size >= 18)

        _collectionDetailState.value = CollectionDetailState(
            category = category,
            items = initialItems,
            totalCount = initialTotal,
            currentPage = 1,
            hasMore = initialHasMore,
            isLoadingInitial = initialItems.isEmpty(),
            isLoadingMore = false,
        )

        if (initialItems.isEmpty()) {
            collectionDetailJob = viewModelScope.launch {
                val fetched = try {
                    repository.fetchAnimeCategoryPreview(category, activeFilter)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    AnimeSeriesPreview(categoryId = category.id, isLoading = false)
                }
                _animeCategoryPreviews.update { map -> map + (category.id to fetched) }
                val loadedItems = fetched.wallpapers
                val resolvedTotal = maxOf(fetched.totalCount, loadedItems.size)
                val hasMore = loadedItems.isNotEmpty() &&
                    (loadedItems.size < resolvedTotal || loadedItems.size >= 18)
                _collectionDetailState.update { state ->
                    if (state.category?.id != category.id) return@update state
                    state.copy(
                        items = loadedItems,
                        totalCount = resolvedTotal,
                        currentPage = 1,
                        hasMore = hasMore,
                        isLoadingInitial = false,
                    )
                }
            }
        }
    }

    /**
     * Loads the next page (page 2, 3, ...) of the active Anime 200+ collection when the user
     * swipes near the end inside DetailPreviewScreen.
     */
    fun loadMoreCollectionDetail() {
        val current = _collectionDetailState.value
        val category = current.category ?: return
        if (current.isLoadingInitial || current.isLoadingMore || !current.hasMore) return

        val nextPage = current.currentPage + 1
        val activeFilter = _rawState.value.filter
        _collectionDetailState.update { it.copy(isLoadingMore = true) }

        collectionLoadMoreJob?.cancel()
        collectionLoadMoreJob = viewModelScope.launch {
            try {
                val result = repository.fetchAnimeCategoryDetailPage(
                    category = category,
                    filter = activeFilter,
                    page = nextPage,
                )
                _collectionDetailState.update { state ->
                    if (state.category?.id != category.id) {
                        return@update state.copy(isLoadingMore = false)
                    }
                    val merged = (state.items + result.wallpapers).distinctBy { it.id }
                    val addedNew = merged.size > state.items.size
                    val updatedTotal = maxOf(state.totalCount, result.totalCount, merged.size)
                    state.copy(
                        items = merged,
                        totalCount = updatedTotal,
                        currentPage = if (addedNew) nextPage else state.currentPage,
                        hasMore = result.hasMore && addedNew,
                        isLoadingMore = false,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                _collectionDetailState.update { it.copy(isLoadingMore = false) }
            } finally {
                if (_collectionDetailState.value.isLoadingMore) {
                    _collectionDetailState.update { it.copy(isLoadingMore = false) }
                }
            }
        }
    }

    /**
     * Invoked every time the user enters (or returns to) SearchScreen from another screen.
     * Rotates all 12 Trending Category cards off the Main thread (0ms UI jank) and ensures
     * any uncached category pools are hydrated immediately from Room + bounded parallel fetches.
     */
    fun onSearchScreenEntered() {
        val nowMs = System.currentTimeMillis()
        val hasAllCovers = _searchCategoryCovers.value.size >= AnimeCatalog.exploreCategories.size
        // Avoid redundant cover reshuffling during rapid bottom-bar tab switches (<15s)
        if (!hasAllCovers || (nowMs - lastSearchReshuffleAtMs) > 15_000L) {
            lastSearchReshuffleAtMs = nowMs
            searchReshuffleJob?.cancel()
            searchReshuffleJob = viewModelScope.launch(Dispatchers.Default) {
                reshuffleSearchCategoryCovers()
            }
        }
        if (!hasAllCovers) {
            warmSearchCategoryCoverPools()
        }
        // Hydrate permitted SearchScreen CDN repositories off-main + fetch a banner preview for Double promo
        viewModelScope.launch(Dispatchers.IO) {
            if (!spatialWallpaperRepository.hasItemsInMemory) {
                launch { runCatching { spatialWallpaperRepository.loadSpatialWallpapers(forceRefresh = false) } }
            }
            if (!aiWallpaperRepository.hasItemsInMemory) {
                launch { runCatching { aiWallpaperRepository.getAiWallpapers(forceRefresh = false) } }
            }
            if (_searchDoubleBannerPreviewUrl.value.isNullOrBlank()) {
                launch {
                    val cached = _rawState.value.doubleWallpapers.firstOrNull()
                        ?.let { it.lockThumbUrl.ifBlank { it.homeThumbUrl } }
                    if (!cached.isNullOrBlank()) {
                        _searchDoubleBannerPreviewUrl.value = cached
                    } else {
                        val loaded = runCatching {
                            doubleWallpaperRepository.loadDoubleWallpapers(forceRefresh = false)
                        }.getOrDefault(emptyList())
                        val preview = loaded.firstOrNull()?.let { it.lockThumbUrl.ifBlank { it.homeThumbUrl } }
                        if (!preview.isNullOrBlank()) {
                            _searchDoubleBannerPreviewUrl.value = preview
                        }
                    }
                }
            }
        }
    }

    private fun buildCandidatesForCategory(title: String): Pair<List<CategoryCoverCandidate>, List<CategoryCoverCandidate>> {
        val staticUrls = buildList {
            categoryStaticPools[title].orEmpty().forEach { add(it) }
            if (title.equals("Anime", ignoreCase = true)) {
                _rawState.value.trendingBanners.forEach { banner ->
                    if (banner.thumbnailUrl.isNotBlank()) add(banner.thumbnailUrl)
                }
            }
        }.distinct()

        val liveUrls = liveWallpaperRepository.getMatchingLiveCoverUrls(query = title, limit = 10)

        val staticCandidates = staticUrls.map { url ->
            CategoryCoverCandidate(imageUrl = url, isLive = false, liveKeyword = null)
        }
        val liveCandidates = liveUrls.map { url ->
            CategoryCoverCandidate(imageUrl = url, isLive = true, liveKeyword = title)
        }
        return staticCandidates to liveCandidates
    }

    private fun reshuffleSearchCategoryCovers() {
        val previousMap = _searchCategoryCovers.value
        val nextMap = LinkedHashMap<String, CategoryCoverCandidate>()
        for (topic in AnimeCatalog.exploreCategories) {
            val (staticCandidates, liveCandidates) = buildCandidatesForCategory(topic.title)
            val chosen = pickNextRandomCover(
                staticCandidates = staticCandidates,
                liveCandidates = liveCandidates,
                previousUrl = previousMap[topic.title]?.imageUrl,
            )
            if (chosen != null) {
                nextMap[topic.title] = chosen
            }
        }
        if (nextMap.isNotEmpty() || previousMap.isEmpty()) {
            _searchCategoryCovers.value = nextMap
        }
    }

    private fun fillMissingSearchCategoryCovers() {
        val currentMap = _searchCategoryCovers.value
        var changed = false
        val updated = LinkedHashMap(currentMap)
        for (topic in AnimeCatalog.exploreCategories) {
            if (updated.containsKey(topic.title)) continue
            val (staticCandidates, liveCandidates) = buildCandidatesForCategory(topic.title)
            val chosen = pickNextRandomCover(
                staticCandidates = staticCandidates,
                liveCandidates = liveCandidates,
                previousUrl = null,
            )
            if (chosen != null) {
                updated[topic.title] = chosen
                changed = true
            }
        }
        if (changed) {
            _searchCategoryCovers.value = updated
        }
    }

    private fun warmSearchCategoryCoverPools(forceReprobe: Boolean = false) {
        if (!forceReprobe && searchCoverWarmupJob?.isActive == true) return
        val activeFilter = _rawState.value.filter
        searchCoverWarmupJob = viewModelScope.launch(Dispatchers.IO) {
            // Phase 1: Instant parallel Room cache hydration for all 12 categories (0 network, 0 delay).
            val targetCategories = if (forceReprobe) {
                AnimeCatalog.exploreCategories
            } else {
                AnimeCatalog.exploreCategories.filter { topic ->
                    val existingPool = categoryStaticPools[topic.title]
                    existingPool == null || existingPool.size < 4
                }
            }
            if (targetCategories.isEmpty()) return@launch

            val cachedResults = coroutineScope {
                targetCategories.map { topic ->
                    async {
                        val urls = runCatching {
                            repository.getCachedExploreCategoryStaticCovers(
                                topic = topic,
                                filter = activeFilter,
                                maxCount = 10,
                            )
                        }.getOrDefault(emptyList())
                        topic to urls
                    }
                }.awaitAll()
            }

            val newlyHydrated = mutableListOf<String>()
            for ((topic, urls) in cachedResults) {
                if (urls.isNotEmpty()) {
                    categoryStaticPools[topic.title] = urls
                    newlyHydrated += urls.first()
                }
            }
            if (newlyHydrated.isNotEmpty()) {
                fillMissingSearchCategoryCovers()
                enqueueImageWarmup(newlyHydrated, widthPx = 300, heightPx = 400)
            }
        }
    }

    private fun buildStaticTagScopeKey(
        selectedCategory: String?,
        filter: WallpaperFilter,
    ): String {
        val cat = selectedCategory?.trim()?.lowercase().orEmpty()
        return "${filter.resolution.name}_${filter.ratio.name}_${filter.sort.name}|$cat"
    }

    private fun loadFeed(forceRefresh: Boolean) {
        val current = _rawState.value
        val activeTab = current.selectedTab
        val activeLiveFilter = if (current.isLiveTab) current.liveFilter else null
        val activeStaticFilter = if (!current.isLiveTab) current.staticFilter else null
        loadMoreJob?.cancel()
        feedJob?.cancel()
        feedJob = viewModelScope.launch {
            // Dedicated upcoming placeholder tabs (if any):
            // Render cleanly without touching static/live feeds so JSON sources can be attached later.
            if (activeTab.isComingSoonPlaceholder) {
                _rawState.update { state ->
                    if (state.selectedTab != activeTab) return@update state
                    state.copy(
                        feedStatus = FeedStatus.Success(emptyList()),
                        bannerMessage = null,
                        isRefreshing = false,
                        currentPage = 1,
                        hasMore = false,
                        isLoadingMore = false,
                    )
                }
                return@launch
            }

            // Artworks tab with an active Popular Series pill filter:
            if (activeTab == HomeTab.ARTWORKS && !current.selectedPopularSeriesKey.isNullOrBlank()) {
                val expectedSeriesKey = current.selectedPopularSeriesKey
                if (!container.staticCatalogRepository.hasCatalogInMemory && !forceRefresh) {
                    _rawState.update {
                        it.copy(
                            feedStatus = FeedStatus.Loading,
                            bannerMessage = null,
                            currentPage = 1,
                            hasMore = false,
                            isLoadingMore = false,
                        )
                    }
                }
                val pageResult = try {
                    container.staticCatalogRepository.getSeriesPage(
                        normalizedSeriesKey = expectedSeriesKey,
                        filter = current.filter,
                        page = 1,
                        forceRefresh = forceRefresh,
                    )
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    _rawState.update { state ->
                        if (state.selectedTab != activeTab || state.selectedPopularSeriesKey != expectedSeriesKey) {
                            return@update state
                        }
                        state.copy(
                            feedStatus = FeedStatus.Error(
                                UserFacingErrorMapper.mapThrowable(e, "MainViewModel", "getSeriesPage"),
                            ),
                            isRefreshing = false,
                            isLoadingMore = false,
                            hasMore = false,
                        )
                    }
                    return@launch
                }
                _rawState.update { state ->
                    if (state.selectedTab != activeTab || state.selectedPopularSeriesKey != expectedSeriesKey) {
                        return@update state
                    }
                    state.copy(
                        artworksItems = pageResult.items,
                        feedStatus = FeedStatus.Success(pageResult.items),
                        bannerMessage = null,
                        isRefreshing = false,
                        currentPage = 1,
                        hasMore = 1 < pageResult.pageCount,
                        isLoadingMore = false,
                    )
                }
                return@launch
            }

            // Dedicated Rating/Hot CDN catalog tab:
            if (activeTab == HomeTab.RATING) {
                try {
                    val items = ratingWallpaperRepository.getRatingWallpapers(forceRefresh = forceRefresh)
                    _rawState.update { state ->
                        if (state.selectedTab != HomeTab.RATING) return@update state
                        val resolved = if (state.searchInput.isNotBlank()) {
                            ratingWallpaperRepository.searchRatingWallpapers(state.searchInput)
                        } else {
                            items
                        }
                        state.copy(
                            ratingItems = resolved,
                            isRefreshing = false,
                            isLoadingMore = false,
                            hasMore = false,
                            bannerMessage = null,
                        )
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    _rawState.update { state ->
                        if (state.selectedTab != HomeTab.RATING) return@update state
                        state.copy(
                            isRefreshing = false,
                            isLoadingMore = false,
                            hasMore = false,
                        )
                    }
                    _events.emit(
                        UiEvent.ShowMessage(
                            UserFacingErrorMapper.mapThrowable(e, "MainViewModel", "loadRatingFeed"),
                        ),
                    )
                }
                return@launch
            }

            // Dedicated AI Art CDN catalog tab (`ai_wallpapers_v1.json`):
            if (activeTab == HomeTab.AI_ART) {
                if (!aiWallpaperRepository.hasItemsInMemory && !forceRefresh) {
                    _rawState.update {
                        it.copy(
                            feedStatus = FeedStatus.Loading,
                            bannerMessage = null,
                            currentPage = 1,
                            hasMore = false,
                            isLoadingMore = false,
                        )
                    }
                }
                val loadedItems = try {
                    aiWallpaperRepository.getAiWallpapers(forceRefresh = forceRefresh).distinctBy { it.id }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    _rawState.update { state ->
                        if (state.selectedTab != activeTab) return@update state
                        state.copy(
                            feedStatus = FeedStatus.Error(
                                UserFacingErrorMapper.mapThrowable(e, "MainViewModel", activeTab.name),
                            ),
                            isRefreshing = false,
                            isLoadingMore = false,
                            hasMore = false,
                        )
                    }
                    return@launch
                }
                val activeQueryClean = _rawState.value.searchInput.trim().removePrefix("#").trim()
                val displayItems = if (activeQueryClean.isNotEmpty()) {
                    withContext(Dispatchers.Default) {
                        aiWallpaperRepository.searchAiWallpapers(activeQueryClean)
                    }
                } else {
                    loadedItems
                }
                val repoErr = aiWallpaperRepository.errorMessage.value
                _rawState.update { state ->
                    if (state.selectedTab != activeTab) return@update state
                    state.withTabItems(activeTab, displayItems).copy(
                        feedStatus = if (displayItems.isNotEmpty()) {
                            FeedStatus.Success(displayItems)
                        } else {
                            FeedStatus.Error(
                                repoErr?.let(UserFacingErrorMapper::sanitizeMessage)
                                    ?: if (activeQueryClean.isNotEmpty()) {
                                        "No AI Art wallpapers found for \"$activeQueryClean\"."
                                    } else {
                                        UserFacingErrorMapper.GENERIC_WALLPAPER_ERROR
                                    },
                            )
                        },
                        bannerMessage = if (displayItems.isNotEmpty() && !repoErr.isNullOrBlank()) {
                            UserFacingErrorMapper.sanitizeMessage(repoErr)
                        } else {
                            null
                        },
                        isRefreshing = false,
                        currentPage = 1,
                        hasMore = false,
                        isLoadingMore = false,
                    )
                }
                return@launch
            }

            // Ultra-fast <2ms Live Wallpapers in-memory path:
            // When live_wallpapers_v1.json is already hydrated in RAM (disk cache or prefetched CDN),
            // filter purely in memory on Dispatchers.Default with ZERO network/Room blocking.
            if (current.isLiveTab && !forceRefresh && activeLiveFilter != null && liveWallpaperRepository.hasCatalogInMemory) {
                val fastSnapshot = withContext(Dispatchers.Default) {
                    liveWallpaperRepository.getCachedCatalogSnapshot(
                        filterState = activeLiveFilter,
                        page = 1,
                        pageSize = com.example.data.repository.LiveWallpaperRepository.DEFAULT_PAGE_SIZE,
                    )
                }
                if (fastSnapshot != null) {
                    if (fastSnapshot.items.isNotEmpty()) {
                        _rawState.update { state ->
                            state.copy(
                                liveItems = fastSnapshot.items,
                                feedStatus = FeedStatus.Success(fastSnapshot.items),
                                liveTotalCount = fastSnapshot.totalCount,
                                bannerMessage = null,
                                isRefreshing = false,
                                currentPage = 1,
                                hasMore = fastSnapshot.hasMore,
                                isLoadingMore = false,
                            )
                        }
                        return@launch
                    }
                    // If a synced Category + static-only Tag returned 0 in Live JSON, relax to Category alone.
                    if (activeLiveFilter.selectedCategory != null && activeLiveFilter.selectedTags.isNotEmpty()) {
                        val relaxedFilter = LiveFilterState(selectedCategory = activeLiveFilter.selectedCategory)
                        val relaxedSnapshot = withContext(Dispatchers.Default) {
                            liveWallpaperRepository.getCachedCatalogSnapshot(
                                filterState = relaxedFilter,
                                page = 1,
                                pageSize = com.example.data.repository.LiveWallpaperRepository.DEFAULT_PAGE_SIZE,
                            )
                        }
                        if (relaxedSnapshot != null && relaxedSnapshot.items.isNotEmpty()) {
                            _rawState.update { state ->
                                state.copy(
                                    liveFilter = relaxedFilter,
                                    activeQuery = relaxedFilter.displayInputText().ifEmpty { WallpaperRepository.HOME_TRENDING_KEY },
                                    liveItems = relaxedSnapshot.items,
                                    feedStatus = FeedStatus.Success(relaxedSnapshot.items),
                                    liveTotalCount = relaxedSnapshot.totalCount,
                                    bannerMessage = null,
                                    isRefreshing = false,
                                    currentPage = 1,
                                    hasMore = relaxedSnapshot.hasMore,
                                    isLoadingMore = false,
                                )
                            }
                            return@launch
                        }
                    }
                }
            }

            val localSnapshot = repository.getCachedWallpapersSnapshot(
                query = current.activeQuery,
                isLive = current.isLiveTab,
                filter = current.filter,
                page = 1,
                liveFilter = activeLiveFilter,
                staticFilter = activeStaticFilter,
                isColorSearch = current.isActiveColorSearch,
            )
            val cachedLiveTotal = if (activeLiveFilter != null) {
                liveWallpaperRepository.getCachedCatalogSnapshot(activeLiveFilter, page = 1)?.totalCount
            } else {
                null
            }
            val cacheIsFresh = if (localSnapshot.isNotEmpty()) {
                repository.isFeedCacheFresh(
                    query = current.activeQuery,
                    isLive = current.isLiveTab,
                    filter = current.filter,
                    page = 1,
                    liveFilter = activeLiveFilter,
                    staticFilter = activeStaticFilter,
                    isColorSearch = current.isActiveColorSearch,
                )
            } else {
                false
            }

            if (localSnapshot.isNotEmpty()) {
                val needsNetworkRefresh = forceRefresh || !cacheIsFresh
                val skipPreUpdateForStaticRefresh = forceRefresh && !current.isLiveTab
                if (!skipPreUpdateForStaticRefresh) {
                    _rawState.update { state ->
                        val banners = if (!current.isLiveTab &&
                            (state.trendingBanners.isEmpty() || current.activeQuery == WallpaperRepository.HOME_TRENDING_KEY)
                        ) {
                            pickDistinctSeriesBanners(localSnapshot, limit = 10)
                        } else {
                            state.trendingBanners
                        }
                        val displaySnapshot = mixDiscoverFeedIfApplicable(
                            tab = current.selectedTab,
                            baseItems = localSnapshot,
                            page = 1,
                            activeQuery = current.activeQuery,
                            staticFilter = current.staticFilter,
                            filter = current.filter,
                        )
                        state.withTabItems(current.selectedTab, displaySnapshot).copy(
                            feedStatus = FeedStatus.Success(displaySnapshot),
                            liveTotalCount = cachedLiveTotal ?: state.liveTotalCount,
                            trendingBanners = banners,
                            bannerMessage = null,
                            isRefreshing = needsNetworkRefresh,
                            currentPage = 1,
                            hasMore = if (current.isLiveTab) {
                                localSnapshot.size >= com.example.data.repository.LiveWallpaperRepository.DEFAULT_PAGE_SIZE
                            } else {
                                localSnapshot.size >= WallpaperRepository.STATIC_PAGE_SIZE
                            },
                            isLoadingMore = false,
                        )
                    }
                }

                // Static feed with fresh local cache: 0 network requests!
                if (!needsNetworkRefresh && !current.isLiveTab) {
                    warmInitialFeedAssets(current, localSnapshot)
                    return@launch
                }
            } else if (!forceRefresh) {
                _rawState.update {
                    it.copy(
                        feedStatus = FeedStatus.Loading,
                        liveTotalCount = if (current.isLiveTab) null else it.liveTotalCount,
                        bannerMessage = null,
                        currentPage = 1,
                        hasMore = !current.isLiveTab,
                        isLoadingMore = false,
                    )
                }
            }

            val result = try {
                repository.refreshWallpapersIfNeeded(
                    query = current.activeQuery,
                    isLive = current.isLiveTab,
                    filter = current.filter,
                    page = 1,
                    forceRefresh = forceRefresh,
                    liveFilter = activeLiveFilter,
                    staticFilter = activeStaticFilter,
                    isColorSearch = current.isActiveColorSearch,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (BuildConfig.DEBUG) {
                    runCatching {
                        Log.e(
                            "LIVE_DEBUG",
                            "loadFeed unexpected error (isLive=${current.isLiveTab}, query=${current.activeQuery}): ${e.message}",
                            e,
                        )
                    }
                }
                com.example.data.repository.WallpaperFetchResult(
                    wallpapers = emptyList(),
                    isFromCache = false,
                    hasMore = false,
                    warningMessage = UserFacingErrorMapper.mapThrowable(e, "MainViewModel", "loadFeed"),
                )
            }
            val resolvedItems = result.wallpapers.ifEmpty { localSnapshot }
            if (current.isLiveTab) {
                runCatching {
                    Log.d(
                        "LIVE_DEBUG",
                        "Live tab loaded ${resolvedItems.size} items (filter=${current.liveFilter.cacheKey()}, warning=${result.warningMessage})",
                    )
                }
                if (resolvedItems.isEmpty() &&
                    activeLiveFilter != null &&
                    activeLiveFilter.selectedCategory != null &&
                    activeLiveFilter.selectedTags.isNotEmpty() &&
                    liveWallpaperRepository.hasCatalogInMemory
                ) {
                    val relaxedFilter = LiveFilterState(selectedCategory = activeLiveFilter.selectedCategory)
                    val relaxedSnapshot = withContext(Dispatchers.Default) {
                        liveWallpaperRepository.getCachedCatalogSnapshot(
                            filterState = relaxedFilter,
                            page = 1,
                            pageSize = com.example.data.repository.LiveWallpaperRepository.DEFAULT_PAGE_SIZE,
                        )
                    }
                    if (relaxedSnapshot != null && relaxedSnapshot.items.isNotEmpty()) {
                        _rawState.update { state ->
                            state.copy(
                                liveFilter = relaxedFilter,
                                activeQuery = relaxedFilter.displayInputText().ifEmpty { WallpaperRepository.HOME_TRENDING_KEY },
                                liveItems = relaxedSnapshot.items,
                                feedStatus = FeedStatus.Success(relaxedSnapshot.items),
                                liveTotalCount = relaxedSnapshot.totalCount,
                                bannerMessage = null,
                                isRefreshing = false,
                                currentPage = 1,
                                hasMore = relaxedSnapshot.hasMore,
                                isLoadingMore = false,
                            )
                        }
                        return@launch
                    }
                }
            }

            // Auto-hide empty static categories or hashtags confirmed by API (HTTP 200 with 0 items)
            // and smoothly return to the parent scope instead of showing an empty screen.
            val emptySelectedStaticTag = if (!current.isLiveTab &&
                current.staticFilter.selectedTag != null &&
                resolvedItems.isEmpty() &&
                result.warningMessage == null &&
                !result.rateLimited
            ) {
                current.staticFilter.selectedTag
            } else {
                null
            }
            if (emptySelectedStaticTag != null) {
                val scopeKey = buildStaticTagScopeKey(current.staticFilter.selectedCategory, current.filter)
                val emptyKey = emptySelectedStaticTag.lowercase()
                emptyStaticTagsByScope.computeIfAbsent(scopeKey) { ConcurrentHashMap.newKeySet() }.add(emptyKey)
                val verifiedMap = verifiedStaticTagsByScope[scopeKey]
                val updatedVerified = if (verifiedMap != null) {
                    synchronized(verifiedMap) {
                        verifiedMap.remove(emptyKey)
                        verifiedMap.values.toList()
                    }
                } else {
                    emptyList()
                }
                val fallbackFilter = StaticFilterState(selectedCategory = current.staticFilter.selectedCategory)
                _rawState.update { state ->
                    state.copy(
                        staticFilter = fallbackFilter,
                        verifiedStaticTags = updatedVerified,
                        activeQuery = fallbackFilter.toQueryKey(WallpaperRepository.HOME_TRENDING_KEY),
                        isRefreshing = false,
                        isLoadingMore = false,
                    )
                }
                loadFeed(forceRefresh = false)
                return@launch
            }

            val emptySelectedStaticCategory = if (!current.isLiveTab &&
                current.staticFilter.selectedCategory != null &&
                current.staticFilter.selectedTag == null &&
                resolvedItems.isEmpty() &&
                result.warningMessage == null &&
                !result.rateLimited
            ) {
                current.staticFilter.selectedCategory
            } else {
                null
            }
            if (emptySelectedStaticCategory != null) {
                _rawState.update { state ->
                    state.copy(
                        hiddenEmptyStaticCategories = state.hiddenEmptyStaticCategories +
                            emptySelectedStaticCategory.lowercase(),
                        staticFilter = StaticFilterState(),
                        activeQuery = WallpaperRepository.HOME_TRENDING_KEY,
                        isRefreshing = false,
                        isLoadingMore = false,
                    )
                }
                loadFeed(forceRefresh = false)
                return@launch
            }

            val displayResolvedItems = mixDiscoverFeedIfApplicable(
                tab = current.selectedTab,
                baseItems = resolvedItems,
                page = 1,
                activeQuery = current.activeQuery,
                staticFilter = current.staticFilter,
                filter = current.filter,
            )

            _rawState.update { state ->
                val status = if (displayResolvedItems.isNotEmpty()) {
                    FeedStatus.Success(displayResolvedItems)
                } else {
                    val label = if (current.isLiveTab) {
                        current.liveFilter.summaryLabel().ifBlank { "Live Wallpapers" }
                    } else if (current.staticFilter.isChipFilterActive) {
                        current.staticFilter.summaryLabel().ifBlank { current.activeQuery }
                    } else if (current.activeQuery == WallpaperRepository.HOME_TRENDING_KEY) {
                        "Hot Anime"
                    } else {
                        current.activeQuery
                    }
                    val emptyReason = if (current.isLiveTab) {
                        val suggested = buildList {
                            state.liveCatalogFacets.categories.take(2).forEach { add("\"${it.label}\"") }
                            state.liveCatalogFacets.tags.take(2).forEach { add("\"${it.label}\"") }
                        }.take(3).ifEmpty { listOf("\"Anime\"", "\"Games\"", "\"#dark\"") }
                        "No live wallpapers matched \"$label\". Try ${suggested.joinToString(", ")}."
                    } else {
                        "No ${current.filter.resolution.label} wallpapers found for \"$label\"."
                    }
                    FeedStatus.Error(
                        result.warningMessage?.let(UserFacingErrorMapper::sanitizeMessage) ?: emptyReason,
                    )
                }
                val banners = if (!current.isLiveTab && resolvedItems.isNotEmpty() &&
                    (state.trendingBanners.isEmpty() || current.activeQuery == WallpaperRepository.HOME_TRENDING_KEY)
                ) {
                    pickDistinctSeriesBanners(resolvedItems, limit = 10)
                } else {
                    state.trendingBanners
                }
                state.withTabItems(current.selectedTab, displayResolvedItems).copy(
                    feedStatus = status,
                    liveTotalCount = if (current.isLiveTab) (result.totalCount ?: resolvedItems.size) else null,
                    trendingBanners = banners,
                    bannerMessage = if (resolvedItems.isNotEmpty()) {
                        result.warningMessage?.let(UserFacingErrorMapper::sanitizeMessage)
                    } else {
                        null
                    },
                    isRefreshing = false,
                    currentPage = 1,
                    hasMore = result.hasMore,
                    isLoadingMore = false,
                )
            }
            if (resolvedItems.isNotEmpty()) {
                warmInitialFeedAssets(current, resolvedItems)
            }
        }
    }

    private fun CoroutineScope.warmInitialFeedAssets(
        snapshotState: HomeUiState,
        wallpapers: List<AppWallpaper>,
    ) {
        if (snapshotState.isLiveTab || wallpapers.isEmpty()) return
        val metrics = getApplication<Application>().resources.displayMetrics
        val density = metrics.density.coerceAtLeast(1f)
        // Match WallpaperStaggeredCard fixed decode buckets (360x640 compact / 540x960 standard)
        // so Coil memoryCache hits 100% on initial render instead of decoding twice!
        val isCompactThreeCol = snapshotState.selectedTab == HomeTab.DISCOVER ||
            snapshotState.selectedTab == HomeTab.ARTWORKS ||
            snapshotState.selectedTab == HomeTab.AI_ART
        val cardWidthPx = if (isCompactThreeCol) 360 else 540
        val cardHeightPx = if (isCompactThreeCol) 640 else 960
        val bannerWidthPx = (metrics.widthPixels - (56f * density).toInt()).coerceIn(720, 1280)
        val bannerHeightPx = (176f * density).toInt().coerceIn(360, 640)

        val bannerUrls = pickDistinctSeriesBanners(wallpapers, limit = 6)
            .map { it.thumbnailUrl.ifBlank { it.imageUrl } }
        val cardUrls = wallpapers.take(10)
            .map { it.thumbnailUrl.ifBlank { it.imageUrl } }

        enqueueImageWarmup(
            urls = bannerUrls,
            widthPx = bannerWidthPx,
            heightPx = bannerHeightPx,
            exactPrecision = false,
        )
        enqueueImageWarmup(
            urls = cardUrls,
            widthPx = cardWidthPx,
            heightPx = cardHeightPx,
            exactPrecision = false,
        )
    }

    private fun pickDistinctSeriesBanners(
        wallpapers: List<AppWallpaper>,
        limit: Int,
    ): List<AppWallpaper> {
        val byDistinctSeries = wallpapers
            .distinctBy { it.animeSeries.lowercase() }
            .take(limit)
        return if (byDistinctSeries.size >= limit || wallpapers.size <= byDistinctSeries.size) {
            byDistinctSeries
        } else {
            (byDistinctSeries + wallpapers).distinctBy { it.id }.take(limit)
        }
    }

    private fun pickBrightestLiveCoverUrl(items: List<AppWallpaper>): String? {
        if (items.isEmpty()) return null
        val brightHints = setOf(
            "neon", "bright", "light", "colorful", "fire", "sakura", "sky", "sun",
            "gold", "cyan", "pink", "glow", "cyberpunk", "anime", "magic",
        )
        val darkHints = setOf("dark", "amoled", "black", "monochrome", "horror", "shadow")
        val best = items
            .filter { it.thumbnailUrl.isNotBlank() || it.imageUrl.isNotBlank() }
            .maxByOrNull { item ->
                var score = 0
                val tokens = (item.tags + item.title.lowercase().split(' ')).map { it.trim().lowercase() }
                if (tokens.any { t -> brightHints.any { h -> t.contains(h) } }) score += 3
                if (tokens.any { t -> darkHints.any { h -> t.contains(h) } }) score -= 3
                score
            }
        return best?.let { it.thumbnailUrl.ifBlank { it.imageUrl } }
    }

    private fun mixDiscoverFeedIfApplicable(
        tab: HomeTab,
        baseItems: List<AppWallpaper>,
        page: Int,
        activeQuery: String,
        staticFilter: StaticFilterState,
        filter: WallpaperFilter,
    ): List<AppWallpaper> {
        if (tab != HomeTab.DISCOVER ||
            baseItems.isEmpty() ||
            activeQuery != WallpaperRepository.HOME_TRENDING_KEY ||
            staticFilter.isChipFilterActive
        ) {
            return baseItems
        }
        val livePool = liveWallpaperRepository
            .getCachedCatalogSnapshot(LiveFilterState(), page = 1, pageSize = 40)
            ?.items
            .orEmpty()
        val spatialPool = spatialWallpaperRepository.items.value.map { it.toAppWallpaper() }
        val aiArtPool = aiWallpaperRepository.getCachedWallpapers()
        return interleaveDiscoverFeed(
            artworks = baseItems,
            liveItems = livePool,
            spatialItems = spatialPool,
            aiArtItems = aiArtPool,
            interval = 5,
            pageOffset = (page - 1).coerceAtLeast(0),
        )
    }

    private suspend fun refreshDefaultDiscoverFeedMix() {
        val state = _rawState.value
        if (!container.staticCatalogRepository.hasCatalogInMemory) {
            return
        }
        val firstPage = withContext(Dispatchers.Default) {
            container.staticCatalogRepository
                .getCachedPageSnapshot(filter = state.filter, page = 1)
                .items
        }
        if (firstPage.isEmpty()) return
        val mixed = withContext(Dispatchers.Default) {
            mixDiscoverFeedIfApplicable(
                tab = HomeTab.DISCOVER,
                baseItems = firstPage,
                page = 1,
                activeQuery = WallpaperRepository.HOME_TRENDING_KEY,
                staticFilter = StaticFilterState(),
                filter = state.filter,
            )
        }
        _rawState.update { current ->
            val isDefaultDiscoverActive = current.selectedTab == HomeTab.DISCOVER &&
                !current.isLiveTab &&
                !current.staticFilter.isChipFilterActive &&
                current.activeQuery == WallpaperRepository.HOME_TRENDING_KEY &&
                current.currentPage == 1
            val updatedDiscover = if (current.discoverItems.isEmpty() ||
                (current.activeQuery == WallpaperRepository.HOME_TRENDING_KEY && !current.staticFilter.isChipFilterActive)
            ) {
                mixed
            } else {
                current.discoverItems
            }
            if (!isDefaultDiscoverActive) {
                return@update current.copy(discoverItems = updatedDiscover)
            }
            val existingIds = (current.feedStatus as? FeedStatus.Success)?.items?.map { it.id }
            if (existingIds == mixed.map { it.id } && current.discoverItems.map { it.id } == updatedDiscover.map { it.id }) {
                return@update current
            }
            current.copy(
                discoverItems = updatedDiscover,
                feedStatus = FeedStatus.Success(mixed),
            )
        }
    }

    fun toggleFavorite(wallpaper: AppWallpaper) {
        viewModelScope.launch {
            val nowFav = repository.toggleFavorite(wallpaper)
            _events.emit(
                UiEvent.ShowMessage(
                    if (nowFav) "Saved to Favorites" else "Removed from Favorites",
                ),
            )
        }
    }

    fun removeFavoritesQuietly(wallpapers: List<AppWallpaper>) {
        if (wallpapers.isEmpty()) return
        viewModelScope.launch {
            repository.removeFavorites(wallpapers.map { it.id })
        }
    }

    fun restoreFavorites(wallpapers: List<AppWallpaper>) {
        if (wallpapers.isEmpty()) return
        viewModelScope.launch {
            repository.restoreFavorites(wallpapers)
        }
    }

    private fun isWifiConnected(): Boolean {
        val cm = getApplication<Application>()
            .getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return false
        val activeNetwork = cm.activeNetwork ?: return false
        val capabilities = cm.getNetworkCapabilities(activeNetwork) ?: return false
        return capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
    }

    private fun isBlockedByWifiOnly(): Boolean {
        if (!settings.value.wifiOnlyDownloads) return false
        if (isWifiConnected()) return false
        viewModelScope.launch {
            _events.emit(
                UiEvent.ShowMessage(
                    "Wi-Fi only downloads enabled. Connect to Wi-Fi or turn this off in Settings.",
                ),
            )
        }
        return true
    }

    fun setStaticWallpaper(
        wallpaper: AppWallpaper,
        target: WallpaperTarget,
        scaleMode: com.example.domain.model.WallpaperScaleMode = com.example.domain.model.WallpaperScaleMode.CENTER_CROP,
        filter: WallpaperColorFilter = WallpaperColorFilter.ORIGINAL,
        brightness: Float = 1.0f,
    ) {
        if (_rawState.value.isProcessingAction) return
        if (isBlockedByWifiOnly()) return

        val matrixValues = if (isIdentityWallpaperColorTransform(filter, brightness)) {
            null
        } else {
            buildWallpaperColorMatrix(filter, brightness)
        }

        if (!settings.value.useKuroDirectInstaller) {
            val imageUrl = wallpaper.imageUrl.ifBlank { wallpaper.thumbnailUrl }
            if (imageUrl.isBlank()) return
            viewModelScope.launch {
                _rawState.update {
                    it.copy(
                        isProcessingAction = true,
                        liveDownloadProgress = null,
                        processingLabel = "Preparing system wallpaper chooser…",
                        appliedSuccessTarget = null,
                    )
                }
                val fileResult = if (matrixValues != null) {
                    val filteredFile = withContext(Dispatchers.IO) {
                        val shareDir = File(getApplication<Application>().cacheDir, "shared_matching").apply { mkdirs() }
                        val safeId = wallpaper.id.replace(Regex("[^A-Za-z0-9._-]"), "_").take(48).ifEmpty { "wp" }
                        File(shareDir, "attach_filtered_${safeId}_${System.currentTimeMillis()}.jpg")
                    }
                    bitmapCropper.renderFilteredWallpaperToFile(
                        imageUrl = imageUrl,
                        fallbackThumbnailUrl = wallpaper.thumbnailUrl,
                        colorMatrixValues = matrixValues,
                        destinationFile = filteredFile,
                    )
                } else {
                    mediaDownloadManager.downloadImageToShareCache(
                        imageUrl = imageUrl,
                        filePrefix = "attach_${wallpaper.id}",
                    )
                }
                _rawState.update {
                    it.copy(
                        isProcessingAction = false,
                        liveDownloadProgress = null,
                        processingLabel = null,
                    )
                }
                fileResult.fold(
                    onSuccess = { file ->
                        _events.emit(
                            UiEvent.LaunchSystemWallpaperAttach(
                                file = file,
                                title = wallpaper.title,
                            ),
                        )
                    },
                    onFailure = { err ->
                        _events.emit(
                            UiEvent.ShowMessage(
                                UserFacingErrorMapper.mapThrowable(err, "MainViewModel", "systemInstaller"),
                            ),
                        )
                    },
                )
            }
            return
        }
        viewModelScope.launch {
            _rawState.update {
                it.copy(
                    isProcessingAction = true,
                    liveDownloadProgress = 2,
                    processingLabel = "Preparing wallpaper…",
                )
            }
            val result = bitmapCropper.setStaticWallpaper(
                imageUrl = wallpaper.imageUrl,
                target = target,
                fallbackThumbnailUrl = wallpaper.thumbnailUrl,
                scaleMode = scaleMode,
                colorMatrixValues = matrixValues,
                onProgress = { percent, statusLabel ->
                    _rawState.update { state ->
                        state.copy(
                            isProcessingAction = true,
                            liveDownloadProgress = percent.coerceIn(0, 100),
                            processingLabel = statusLabel,
                        )
                    }
                },
            )
            _rawState.update {
                it.copy(
                    isProcessingAction = false,
                    liveDownloadProgress = null,
                    processingLabel = null,
                )
            }
            result.fold(
                onSuccess = {
                    _rawState.update { it.copy(appliedSuccessTarget = target.label) }
                    _events.emit(UiEvent.WallpaperApplied)
                },
                onFailure = { err ->
                    _events.emit(
                        UiEvent.ShowMessage(
                            UserFacingErrorMapper.mapThrowable(err, "MainViewModel", "setStaticWallpaper"),
                        ),
                    )
                },
            )
        }
    }

    fun downloadFilteredWallpaper(
        wallpaper: AppWallpaper,
        filter: WallpaperColorFilter = WallpaperColorFilter.ORIGINAL,
        brightness: Float = 1.0f,
        cropToPortrait: Boolean = false,
    ) {
        if (_rawState.value.isProcessingAction) return
        if (isBlockedByWifiOnly()) return
        val matrixValues = if (isIdentityWallpaperColorTransform(filter, brightness)) {
            null
        } else {
            buildWallpaperColorMatrix(filter, brightness)
        }
        viewModelScope.launch {
            _rawState.update {
                it.copy(
                    isProcessingAction = true,
                    liveDownloadProgress = 4,
                    processingLabel = if (cropToPortrait) {
                        "Preparing Portrait download…"
                    } else {
                        "Preparing Original download…"
                    },
                )
            }
            val result = bitmapCropper.downloadFilteredWallpaperToGallery(
                imageUrl = wallpaper.imageUrl,
                wallpaperId = wallpaper.id,
                fallbackThumbnailUrl = wallpaper.thumbnailUrl,
                colorMatrixValues = matrixValues,
                cropToPortrait = cropToPortrait,
                onProgress = { percent, statusLabel ->
                    _rawState.update { state ->
                        state.copy(
                            isProcessingAction = true,
                            liveDownloadProgress = percent.coerceIn(0, 100),
                            processingLabel = statusLabel,
                        )
                    }
                },
            )
            _rawState.update {
                it.copy(
                    isProcessingAction = false,
                    liveDownloadProgress = null,
                    processingLabel = null,
                )
            }
            result.fold(
                onSuccess = {
                    val label = if (cropToPortrait) "Portrait" else "Original"
                    _events.emit(UiEvent.ShowMessage("Saved $label wallpaper to Gallery (Pictures/KuroWall)!"))
                },
                onFailure = { err ->
                    _events.emit(
                        UiEvent.ShowMessage(
                            UserFacingErrorMapper.mapThrowable(err, "MainViewModel", "downloadFilteredWallpaper"),
                        ),
                    )
                },
            )
        }
    }

    fun dismissAppliedSuccess() {
        _rawState.update { it.copy(appliedSuccessTarget = null) }
    }

    fun selectDoubleFilterMode(mode: DoubleFilterMode) {
        val currentQuery = _rawState.value.searchInput
        val isSearchActive = currentQuery.isNotBlank() && _rawState.value.selectedTab == HomeTab.DOUBLE
        if (!isSearchActive) {
            val activeItems = doubleWallpaperRepository.getItemsForMode(mode)
            _rawState.update { state ->
                state.copy(
                    doubleFilterMode = mode,
                    doubleWallpapers = activeItems,
                    scrollToTopSignal = state.scrollToTopSignal + 1,
                )
            }
        } else {
            _rawState.update { state ->
                state.copy(doubleFilterMode = mode)
            }
            viewModelScope.launch {
                val activeItems = withContext(Dispatchers.Default) {
                    doubleWallpaperRepository.searchDoubleWallpapers(
                        rawQuery = currentQuery,
                        mode = mode,
                        titleOnly = true,
                    )
                }
                _rawState.update { state ->
                    if (state.doubleFilterMode != mode) return@update state
                    state.copy(
                        doubleWallpapers = activeItems,
                        scrollToTopSignal = state.scrollToTopSignal + 1,
                    )
                }
            }
        }
        if (!doubleWallpaperRepository.hasItemsInMemory) {
            viewModelScope.launch {
                doubleWallpaperRepository.loadDoubleWallpapers(forceRefresh = false)
            }
        }
    }

    fun selectDoubleWallpaper(item: DoubleWallpaperItem) {
        _selectedDoubleWallpaper.value = item
    }

    fun resolveDoubleWallpaper(doubleId: String): DoubleWallpaperItem? {
        return _selectedDoubleWallpaper.value?.takeIf { it.id == doubleId }
            ?: doubleWallpaperRepository.findById(doubleId)
    }

    fun toggleDoubleFavorite(item: DoubleWallpaperItem) {
        toggleFavorite(item.toFavoriteWallpaper())
    }

    fun markDoubleWallpaperUnlocked(id: String) {
        if (id.isBlank()) return
        viewModelScope.launch {
            settingsStore.markDoubleWallpaperUnlocked(id)
        }
    }

    fun applyDoubleWallpaper(item: DoubleWallpaperItem) {
        if (_rawState.value.isProcessingAction) return
        if (isBlockedByWifiOnly()) return
        _rawState.update {
            it.copy(
                isProcessingAction = true,
                liveDownloadProgress = 4,
                processingLabel = "Preparing Double Wallpaper…",
                appliedSuccessTarget = null,
            )
        }
        viewModelScope.launch {
            val result = bitmapCropper.setDoubleWallpaper(
                lockImageUrl = item.lockFullUrl.ifBlank { item.lockThumbUrl },
                homeImageUrl = item.homeFullUrl.ifBlank { item.homeThumbUrl },
                onProgress = { percent, statusLabel ->
                    _rawState.update { state ->
                        state.copy(
                            isProcessingAction = true,
                            liveDownloadProgress = percent.coerceIn(0, 100),
                            processingLabel = statusLabel,
                        )
                    }
                },
            )
            result.fold(
                onSuccess = {
                    _rawState.update {
                        it.copy(
                            isProcessingAction = false,
                            liveDownloadProgress = null,
                            processingLabel = null,
                            appliedSuccessTarget = "Lockscreen & Homescreen",
                        )
                    }
                    _events.emit(UiEvent.WallpaperApplied)
                },
                onFailure = { err ->
                    _rawState.update {
                        it.copy(
                            isProcessingAction = false,
                            liveDownloadProgress = null,
                            processingLabel = null,
                        )
                    }
                    _events.emit(
                        UiEvent.ShowMessage(
                            UserFacingErrorMapper.mapThrowable(err, "MainViewModel", "applyDoubleWallpaper"),
                        ),
                    )
                },
            )
        }
    }

    fun downloadDoubleWallpaperPair(item: DoubleWallpaperItem) {
        if (_rawState.value.isProcessingAction) return
        if (isBlockedByWifiOnly()) return
        _rawState.update {
            it.copy(
                isProcessingAction = true,
                liveDownloadProgress = 4,
                processingLabel = "Saving Double Wallpaper pair…",
                appliedSuccessTarget = null,
            )
        }
        viewModelScope.launch {
            val result = bitmapCropper.downloadDoubleWallpaperPairToGallery(
                lockImageUrl = item.lockFullUrl.ifBlank { item.lockThumbUrl },
                homeImageUrl = item.homeFullUrl.ifBlank { item.homeThumbUrl },
                pairId = item.id,
                onProgress = { percent, statusLabel ->
                    _rawState.update { state ->
                        state.copy(
                            isProcessingAction = true,
                            liveDownloadProgress = percent.coerceIn(0, 100),
                            processingLabel = statusLabel,
                        )
                    }
                },
            )
            result.fold(
                onSuccess = {
                    _rawState.update {
                        it.copy(
                            isProcessingAction = false,
                            liveDownloadProgress = null,
                            processingLabel = null,
                        )
                    }
                    _events.emit(
                        UiEvent.ShowMessage("Saved Lockscreen & Homescreen wallpapers to Gallery (Pictures/KuroWall)!"),
                    )
                },
                onFailure = { err ->
                    _rawState.update {
                        it.copy(
                            isProcessingAction = false,
                            liveDownloadProgress = null,
                            processingLabel = null,
                        )
                    }
                    _events.emit(
                        UiEvent.ShowMessage(
                            UserFacingErrorMapper.mapThrowable(err, "MainViewModel", "downloadDoubleWallpaperPair"),
                        ),
                    )
                },
            )
        }
    }

    fun selectMatchingFilterTab(tab: MatchingFilterTab) {
        val currentQuery = _rawState.value.searchInput
        val isSearchActive = currentQuery.isNotBlank() && _rawState.value.selectedTab == HomeTab.MATCHING
        if (!isSearchActive) {
            val activeItems = matchingWallpaperRepository.getItemsForFilter(tab)
            _rawState.update { state ->
                state.copy(
                    matchingFilterTab = tab,
                    matchingWallpapers = activeItems,
                    scrollToTopSignal = state.scrollToTopSignal + 1,
                )
            }
        } else {
            _rawState.update { state ->
                state.copy(matchingFilterTab = tab)
            }
            viewModelScope.launch {
                val activeItems = withContext(Dispatchers.Default) {
                    matchingWallpaperRepository.searchMatchingWallpapers(
                        rawQuery = currentQuery,
                        filterTab = tab,
                    )
                }
                _rawState.update { state ->
                    if (state.matchingFilterTab != tab) return@update state
                    state.copy(
                        matchingWallpapers = activeItems,
                        scrollToTopSignal = state.scrollToTopSignal + 1,
                    )
                }
            }
        }
        if (!matchingWallpaperRepository.hasItemsInMemory) {
            viewModelScope.launch {
                matchingWallpaperRepository.loadMatchingWallpapers(forceRefresh = false)
            }
        }
    }

    fun selectMatchingWallpaper(item: MatchingWallpaperItem) {
        _selectedMatchingWallpaper.value = item
    }

    fun resolveMatchingWallpaper(matchingId: String): MatchingWallpaperItem? {
        return _selectedMatchingWallpaper.value?.takeIf { it.id == matchingId }
            ?: matchingWallpaperRepository.findById(matchingId)
    }

    fun toggleMatchingFavorite(item: MatchingWallpaperItem) {
        val currentIds = favoriteIds.value
        val setId = "matching_${item.id}"
        val legacyPartIds = item.parts.indices
            .map { idx -> "matching_${item.id}_p${idx + 1}" }
            .filter { it in currentIds }

        if (setId in currentIds) {
            toggleFavorite(item.toFavoriteWallpaper())
        } else if (legacyPartIds.isNotEmpty()) {
            // Unfavorite legacy per-part entries cleanly so the heart toggles off cleanly
            viewModelScope.launch {
                item.parts.indices.forEach { idx ->
                    val partWallpaper = item.toAppWallpaper(idx)
                    if (partWallpaper.id in currentIds) {
                        repository.toggleFavorite(partWallpaper)
                    }
                }
            }
        } else {
            toggleFavorite(item.toFavoriteWallpaper())
        }
    }

    fun toggleMatchingPartFavorite(item: MatchingWallpaperItem, partIndex: Int) {
        toggleMatchingFavorite(item)
    }

    fun downloadMatchingPartToGallery(item: MatchingWallpaperItem, partIndex: Int) {
        if (_rawState.value.isProcessingAction) return
        if (isBlockedByWifiOnly()) return
        val safeIndex = partIndex.coerceIn(0, (item.parts.size - 1).coerceAtLeast(0))
        val part = item.parts.getOrNull(safeIndex) ?: return
        _rawState.update {
            it.copy(
                isProcessingAction = true,
                liveDownloadProgress = null,
                processingLabel = "Saving ${part.label} to Gallery…",
                appliedSuccessTarget = null,
            )
        }
        viewModelScope.launch {
            val result = mediaDownloadManager.saveToGallery(item.toAppWallpaper(safeIndex))
            result.fold(
                onSuccess = {
                    _rawState.update {
                        it.copy(
                            isProcessingAction = false,
                            liveDownloadProgress = null,
                            processingLabel = null,
                        )
                    }
                    _events.emit(
                        UiEvent.ShowMessage("Saved ${part.label} to Gallery (Pictures/KuroWall)!"),
                    )
                },
                onFailure = { err ->
                    _rawState.update {
                        it.copy(
                            isProcessingAction = false,
                            liveDownloadProgress = null,
                            processingLabel = null,
                        )
                    }
                    _events.emit(
                        UiEvent.ShowMessage(
                            UserFacingErrorMapper.mapThrowable(err, "MainViewModel", "downloadMatchingPartToGallery"),
                        ),
                    )
                },
            )
        }
    }

    fun shareMatchingPartToFriend(item: MatchingWallpaperItem, partIndex: Int) {
        if (_rawState.value.isProcessingAction) return
        if (isBlockedByWifiOnly()) return
        val safeIndex = partIndex.coerceIn(0, (item.parts.size - 1).coerceAtLeast(0))
        val part = item.parts.getOrNull(safeIndex) ?: return
        val imageUrl = part.fullUrl.ifBlank { part.thumbUrl }
        if (imageUrl.isBlank()) return

        _rawState.update {
            it.copy(
                isProcessingAction = true,
                liveDownloadProgress = null,
                processingLabel = "Preparing ${part.label} to share…",
                appliedSuccessTarget = null,
            )
        }
        viewModelScope.launch {
            val result = mediaDownloadManager.downloadImageToShareCache(
                imageUrl = imageUrl,
                filePrefix = "${item.id}_p${safeIndex + 1}",
            )
            result.fold(
                onSuccess = { file ->
                    _rawState.update {
                        it.copy(
                            isProcessingAction = false,
                            liveDownloadProgress = null,
                            processingLabel = null,
                        )
                    }
                    _events.emit(
                        UiEvent.ShareImageFile(
                            file = file,
                            title = item.title,
                            partLabel = part.label,
                        ),
                    )
                },
                onFailure = { err ->
                    _rawState.update {
                        it.copy(
                            isProcessingAction = false,
                            liveDownloadProgress = null,
                            processingLabel = null,
                        )
                    }
                    _events.emit(
                        UiEvent.ShowMessage(
                            UserFacingErrorMapper.mapThrowable(err, "MainViewModel", "shareMatchingPartToFriend"),
                        ),
                    )
                },
            )
        }
    }

    fun shareWallpaperImage(wallpaper: AppWallpaper) {
        if (_rawState.value.isProcessingAction) return
        if (isBlockedByWifiOnly()) return
        val imageUrl = wallpaper.imageUrl.ifBlank { wallpaper.thumbnailUrl }
        if (imageUrl.isBlank()) return

        _rawState.update {
            it.copy(
                isProcessingAction = true,
                liveDownloadProgress = null,
                processingLabel = "Preparing wallpaper to share…",
                appliedSuccessTarget = null,
            )
        }
        viewModelScope.launch {
            val result = mediaDownloadManager.downloadImageToShareCache(
                imageUrl = imageUrl,
                filePrefix = wallpaper.id,
            )
            result.fold(
                onSuccess = { file ->
                    _rawState.update {
                        it.copy(
                            isProcessingAction = false,
                            liveDownloadProgress = null,
                            processingLabel = null,
                        )
                    }
                    _events.emit(
                        UiEvent.ShareImageFile(
                            file = file,
                            title = wallpaper.title,
                            partLabel = "Wallpaper",
                        ),
                    )
                },
                onFailure = { err ->
                    _rawState.update {
                        it.copy(
                            isProcessingAction = false,
                            liveDownloadProgress = null,
                            processingLabel = null,
                        )
                    }
                    _events.emit(
                        UiEvent.ShowMessage(
                            UserFacingErrorMapper.mapThrowable(err, "MainViewModel", "shareWallpaperImage"),
                        ),
                    )
                },
            )
        }
    }

    fun selectSpatialWallpaper(item: SpatialWallpaperItem) {
        _selectedSpatialWallpaper.value = item
    }

    fun resolveSpatialWallpaper(spatialId: String): SpatialWallpaperItem? {
        return _selectedSpatialWallpaper.value?.takeIf { it.id == spatialId }
            ?: spatialWallpaperRepository.findById(spatialId)
    }

    fun toggleSpatialFavorite(item: SpatialWallpaperItem) {
        toggleFavorite(item.toAppWallpaper())
    }

    fun applySpatial3DWallpaper(item: SpatialWallpaperItem) {
        if (_rawState.value.isProcessingAction) return
        if (isBlockedByWifiOnly()) return
        val imageUrl = item.fullUrl.ifBlank { item.thumbUrl }
        if (imageUrl.isBlank()) return

        _rawState.update {
            it.copy(
                isProcessingAction = true,
                liveDownloadProgress = null,
                processingLabel = "Preparing 3D Spatial textures…",
                appliedSuccessTarget = null,
            )
        }
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val app = getApplication<Application>()
                    val stagedImageTarget = SpatialWallpaperStorage.getStagedImageFile(app)
                    val stagedDepthTarget = SpatialWallpaperStorage.getStagedDepthFile(app)
                    val tempImageFile = File(stagedImageTarget.parentFile, "${stagedImageTarget.name}.stage.tmp")
                    val tempDepthFile = File(stagedDepthTarget.parentFile, "${stagedDepthTarget.name}.stage.tmp")

                    try {
                        // Stage candidate textures into staged_spatial_* without touching active_spatial_*
                        // or broadcasting ACTION_RELOAD_SPATIAL_WALLPAPER until Picker confirmation.
                        downloadUrlToFile(imageUrl, tempImageFile)
                        val depthUrl = item.depthMapUrl?.takeIf { it.isNotBlank() }
                        val hasStagedDepth = if (depthUrl != null) {
                            runCatching {
                                downloadUrlToFile(depthUrl, tempDepthFile)
                                true
                            }.getOrDefault(false)
                        } else {
                            false
                        }

                        if (!tempImageFile.renameTo(stagedImageTarget)) {
                            tempImageFile.copyTo(stagedImageTarget, overwrite = true)
                            tempImageFile.delete()
                        }
                        if (hasStagedDepth && tempDepthFile.exists()) {
                            if (!tempDepthFile.renameTo(stagedDepthTarget)) {
                                tempDepthFile.copyTo(stagedDepthTarget, overwrite = true)
                                tempDepthFile.delete()
                            }
                        } else {
                            SpatialWallpaperStorage.clearStagedDepthFile(app)
                        }
                    } finally {
                        if (tempImageFile.exists()) runCatching { tempImageFile.delete() }
                        if (tempDepthFile.exists()) runCatching { tempDepthFile.delete() }
                    }
                }
            }
            result.fold(
                onSuccess = {
                    _rawState.update {
                        it.copy(
                            isProcessingAction = false,
                            liveDownloadProgress = null,
                            processingLabel = null,
                        )
                    }
                    _events.emit(UiEvent.LaunchSpatialLiveWallpaperChooser)
                },
                onFailure = { err ->
                    _rawState.update {
                        it.copy(
                            isProcessingAction = false,
                            liveDownloadProgress = null,
                            processingLabel = null,
                        )
                    }
                    _events.emit(
                        UiEvent.ShowMessage(
                            UserFacingErrorMapper.mapThrowable(err, "MainViewModel", "applySpatial3DWallpaper"),
                        ),
                    )
                },
            )
        }
    }

    fun downloadSpatialWallpaperToGallery(item: SpatialWallpaperItem) {
        if (_rawState.value.isProcessingAction) return
        if (isBlockedByWifiOnly()) return
        _rawState.update {
            it.copy(
                isProcessingAction = true,
                liveDownloadProgress = null,
                processingLabel = "Saving 3D Spatial wallpaper to Gallery…",
                appliedSuccessTarget = null,
            )
        }
        viewModelScope.launch {
            val result = mediaDownloadManager.saveToGallery(item.toAppWallpaper())
            result.fold(
                onSuccess = {
                    _rawState.update {
                        it.copy(
                            isProcessingAction = false,
                            liveDownloadProgress = null,
                            processingLabel = null,
                        )
                    }
                    _events.emit(
                        UiEvent.ShowMessage("Saved ${item.title} to Gallery (Pictures/KuroWall)!"),
                    )
                },
                onFailure = { err ->
                    _rawState.update {
                        it.copy(
                            isProcessingAction = false,
                            liveDownloadProgress = null,
                            processingLabel = null,
                        )
                    }
                    _events.emit(
                        UiEvent.ShowMessage(
                            UserFacingErrorMapper.mapThrowable(err, "MainViewModel", "downloadSpatialWallpaperToGallery"),
                        ),
                    )
                },
            )
        }
    }

    private fun downloadUrlToFile(url: String, destination: File) {
        val trimmed = url.trim()
        require(trimmed.startsWith("https://", ignoreCase = true)) {
            "Blocked non-HTTPS spatial texture URL"
        }
        destination.parentFile?.mkdirs()
        val tempFile = File(destination.parentFile, "${destination.name}.tmp")
        var moved = false
        try {
            val request = Request.Builder().url(trimmed).get().build()
            NetworkModule.mediaOkHttpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    throw IOException("HTTP ${response.code} downloading spatial texture")
                }
                val contentType = response.header("Content-Type").orEmpty().lowercase()
                if (contentType.isNotEmpty() &&
                    (contentType.startsWith("text/") ||
                        contentType.startsWith("application/json") ||
                        contentType.startsWith("application/xml"))
                ) {
                    throw IOException("Unexpected non-image response ($contentType)")
                }
                val body = response.body ?: throw IOException("Empty spatial texture response")
                body.byteStream().use { input ->
                    tempFile.outputStream().use { output ->
                        input.copyTo(output)
                        output.flush()
                    }
                }
            }
            if (!tempFile.exists() || tempFile.length() <= 128L) {
                throw IOException("Downloaded spatial texture is empty or corrupt")
            }
            if (!tempFile.renameTo(destination)) {
                tempFile.copyTo(destination, overwrite = true)
                tempFile.delete()
            }
            moved = true
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } finally {
            if (!moved && tempFile.exists()) {
                runCatching { tempFile.delete() }
            }
        }
    }

    fun applyLiveWallpaper(
        wallpaper: AppWallpaper,
        target: WallpaperTarget = WallpaperTarget.BOTH,
    ) {
        if (wallpaper.videoUrl == null) return
        if (_rawState.value.isProcessingAction) return

        _rawState.update {
            it.copy(
                isProcessingAction = true,
                liveDownloadProgress = 0,
                processingLabel = "Preparing Live Wallpaper…",
            )
        }

        viewModelScope.launch {
            val alreadyDownloaded = withContext(Dispatchers.IO) {
                liveWallpaperRepository.isDownloaded(wallpaper.id)
            }
            if (!alreadyDownloaded && isBlockedByWifiOnly()) {
                _rawState.update {
                    it.copy(
                        isProcessingAction = false,
                        liveDownloadProgress = null,
                        processingLabel = null,
                    )
                }
                return@launch
            }
            if (alreadyDownloaded) {
                _rawState.update {
                    it.copy(
                        isProcessingAction = true,
                        liveDownloadProgress = 100,
                        processingLabel = "Ready from offline storage (100%)…",
                    )
                }
            }

            val downloadResult = liveWallpaperRepository.prepareWallpaperForApply(
                context = getApplication(),
                wallpaper = wallpaper,
                onProgress = { percent ->
                    // MutableStateFlow.update is thread-safe when invoked from Dispatchers.IO.
                    _rawState.update { state ->
                        state.copy(
                            isProcessingAction = true,
                            liveDownloadProgress = percent.coerceIn(0, 100),
                            processingLabel = "Downloading Live Video... ${percent.coerceIn(0, 100)}%",
                        )
                    }
                },
            )

            downloadResult.fold(
                onSuccess = { downloadedFile ->
                    // Stage candidate video without overwriting committed active slots or broadcasting
                    // until the user actually confirms "Set wallpaper" in the system Picker.
                    MediaDownloadManager.stagePendingPickerVideo(
                        file = downloadedFile,
                        title = wallpaper.title,
                    )
                    _rawState.update {
                        it.copy(
                            isProcessingAction = false,
                            liveDownloadProgress = null,
                            processingLabel = null,
                            appliedSuccessTarget = null,
                        )
                    }
                    _events.emit(UiEvent.LaunchLiveWallpaperChooser(target))
                },
                onFailure = { err ->
                    _rawState.update {
                        it.copy(
                            isProcessingAction = false,
                            liveDownloadProgress = null,
                            processingLabel = null,
                        )
                    }
                    _events.emit(
                        UiEvent.ShowMessage(
                            UserFacingErrorMapper.mapThrowable(err, "MainViewModel", "applyLiveWallpaper"),
                        ),
                    )
                },
            )
        }
    }

    fun clearDownloadedLiveVideos() {
        viewModelScope.launch {
            val app = getApplication<Application>()
            val deletedCount = withContext(Dispatchers.IO) {
                val activePath = settings.value.activeLiveWallpaperPath
                    ?: MediaDownloadManager.getActiveLiveVideoFile(app).absolutePath
                val keepPaths = MediaDownloadManager.getAllActiveLiveVideoPaths(app) +
                    setOfNotNull(settings.value.activeLiveWallpaperPath)
                liveWallpaperRepository.clearDownloadedVideos(
                    keepFilePath = activePath,
                    keepFilePaths = keepPaths,
                )
            }
            val message = if (deletedCount > 0) {
                "Cleared $deletedCount downloaded live video${if (deletedCount == 1) "" else "s"} (active wallpaper kept)."
            } else {
                "No unused downloaded live videos to clear."
            }
            _events.emit(UiEvent.ShowMessage(message))
        }
    }

    fun updatePreferredResolution(tier: ResolutionTier) {
        viewModelScope.launch {
            settingsStore.setPreferredResolution(tier)
            _rawState.update { it.copy(filter = it.filter.copy(resolution = tier)) }
            loadFeed(forceRefresh = false)
        }
    }

    fun setMuteLiveWallpaper(muted: Boolean) {
        viewModelScope.launch {
            settingsStore.setMuteLiveWallpaper(muted)
        }
    }

    fun setWifiOnlyDownloads(enabled: Boolean) {
        viewModelScope.launch {
            settingsStore.setWifiOnlyDownloads(enabled)
        }
    }

    fun setUseKuroDirectInstaller(enabled: Boolean) {
        viewModelScope.launch {
            settingsStore.setUseKuroDirectInstaller(enabled)
        }
    }

    fun setPushNotificationsEnabled(enabled: Boolean) {
        viewModelScope.launch {
            settingsStore.setPushNotificationsEnabled(enabled)
        }
    }

    fun notifyNotificationPermissionDenied() {
        viewModelScope.launch {
            settingsStore.setPushNotificationsEnabled(false)
            _events.emit(
                UiEvent.ShowMessage("Notification permission denied. You can enable it in Android Settings."),
            )
        }
    }

    fun clearAllAppCache() {
        viewModelScope.launch {
            val app = getApplication<Application>()
            withContext(Dispatchers.IO) {
                val activePath = settings.value.activeLiveWallpaperPath
                    ?: MediaDownloadManager.getActiveLiveVideoFile(app).absolutePath
                val keepPaths = MediaDownloadManager.getAllActiveLiveVideoPaths(app) +
                    setOfNotNull(settings.value.activeLiveWallpaperPath)
                runCatching { app.imageLoader.memoryCache?.clear() }
                runCatching { app.imageLoader.diskCache?.clear() }
                runCatching { repository.clearCache() }
                runCatching {
                    liveWallpaperRepository.clearDownloadedVideos(
                        keepFilePath = activePath,
                        keepFilePaths = keepPaths,
                    )
                }
                runCatching { File(app.cacheDir, "apply_wallpaper_cache").deleteRecursively() }
                runCatching { File(app.cacheDir, "shared_matching").deleteRecursively() }
                runCatching { com.example.data.remote.NetworkClient.evictAllHttpCaches(app) }
                runCatching { com.example.ui.screens.DetailVideoPreviewCache.clear(app) }
            }
            _events.emit(UiEvent.ShowMessage("App cache cleared successfully."))
        }
    }

    fun submitWallpaperRequest(email: String, content: String) {
        val trimmedEmail = email.trim()
        val trimmedContent = content.trim()
        if (trimmedContent.isEmpty()) {
            viewModelScope.launch {
                _events.emit(UiEvent.ShowMessage("Please enter details about the wallpaper you want to request."))
            }
            return
        }
        viewModelScope.launch {
            _events.emit(
                UiEvent.LaunchWallpaperRequestEmail(
                    targetEmail = REQUEST_SUPPORT_EMAIL,
                    userEmail = trimmedEmail,
                    content = trimmedContent,
                ),
            )
        }
    }

    fun onLiveWallpaperAppliedSuccess(
        target: WallpaperTarget = WallpaperTarget.BOTH,
        committedFilePath: String? = null,
        committedTitle: String? = null,
    ) {
        viewModelScope.launch {
            if (!committedFilePath.isNullOrBlank()) {
                settingsStore.setActiveLiveWallpaper(
                    localPath = committedFilePath,
                    title = committedTitle?.takeIf { it.isNotBlank() } ?: "Anime Live Wallpaper",
                )
            }
            _events.emit(
                UiEvent.ShowMessage("Live wallpaper applied (${target.label})!"),
            )
        }
    }

    companion object {
        const val REQUEST_SUPPORT_EMAIL = "damtiendat24072000@gmail.com"
        private const val LIVE_COVER_PROBABILITY = 0.45f

        /**
         * Selects the next random cover candidate for a SearchScreen Trending Category card,
         * mixing static artwork covers and live wallpaper covers while avoiding [previousUrl]
         * whenever alternatives exist so returning to SearchScreen visibly refreshes covers.
         */
        internal fun pickNextRandomCover(
            staticCandidates: List<CategoryCoverCandidate>,
            liveCandidates: List<CategoryCoverCandidate>,
            previousUrl: String?,
            random: Random = Random.Default,
        ): CategoryCoverCandidate? {
            if (staticCandidates.isEmpty() && liveCandidates.isEmpty()) return null

            val staticAlternatives = staticCandidates.filter { it.imageUrl != previousUrl }
            val liveAlternatives = liveCandidates.filter { it.imageUrl != previousUrl }

            return when {
                staticCandidates.isNotEmpty() && liveCandidates.isNotEmpty() -> {
                    val preferLive = random.nextFloat() < LIVE_COVER_PROBABILITY
                    val primaryPool = if (preferLive) liveAlternatives else staticAlternatives
                    val secondaryPool = if (preferLive) staticAlternatives else liveAlternatives
                    when {
                        primaryPool.isNotEmpty() -> primaryPool[random.nextInt(primaryPool.size)]
                        secondaryPool.isNotEmpty() -> secondaryPool[random.nextInt(secondaryPool.size)]
                        else -> (liveCandidates + staticCandidates).first()
                    }
                }
                liveCandidates.isNotEmpty() -> {
                    val pool = liveAlternatives.ifEmpty { liveCandidates }
                    pool[random.nextInt(pool.size)]
                }
                else -> {
                    val pool = staticAlternatives.ifEmpty { staticCandidates }
                    pool[random.nextInt(pool.size)]
                }
            }
        }

        val Factory: ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val app = this[ViewModelProvider.AndroidViewModelFactory.APPLICATION_KEY] as Application
                MainViewModel(app)
            }
        }
    }
}

private data class Quad<A, B, C, D>(
    val first: A,
    val second: B,
    val third: C,
    val fourth: D,
)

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
