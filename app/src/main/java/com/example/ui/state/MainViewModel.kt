package com.example.ui.state

import android.app.Application
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.KuroWallApplication
import com.example.core.util.UserFacingErrorMapper
import com.example.data.local.UserSettings
import com.example.data.repository.LiveWallpaperRepository
import com.example.data.repository.StaticCatalogRepository
import com.example.data.repository.WallpaperFetchResult
import com.example.data.repository.WallpaperRepository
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
import com.example.domain.model.SeriesCollectionItem
import com.example.domain.model.SeriesDetailState
import com.example.domain.model.SpatialWallpaperItem
import com.example.domain.model.StaticCatalogFacets
import com.example.domain.model.StaticFilterState
import com.example.domain.model.WallpaperColorFilter
import com.example.domain.model.WallpaperFilter
import com.example.domain.model.WallpaperScaleMode
import com.example.domain.model.WallpaperTarget
import com.example.ui.components.SidebarCategoryItem
import com.example.ui.screens.SearchFilterState
import com.kuroanimelivewallpapers.app.BuildConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap
import kotlin.random.Random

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

    private var feedJob: Job? = null
    private var loadMoreJob: Job? = null
    private val refreshJobsByTab = ConcurrentHashMap<HomeTab, Job>()
    private var lastManualRefreshTriggeredAtMs = 0L

    private val _events = Channel<UiEvent>(Channel.BUFFERED)
    val events: Flow<UiEvent> = _events.receiveAsFlow()

    val favoriteIds: StateFlow<Set<String>> = repository.observeFavoriteIds()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptySet())

    val favorites: StateFlow<List<AppWallpaper>> = repository.observeFavorites()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val settings: StateFlow<UserSettings> = settingsStore.settingsFlow
        .stateIn(viewModelScope, SharingStarted.Eagerly, UserSettings())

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

    val staticCatalogFacets: StateFlow<StaticCatalogFacets> =
        container.staticCatalogRepository.catalogFacets
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), StaticCatalogFacets())

    private val actionController = WallpaperActionController(
        app = application,
        scope = viewModelScope,
        repository = repository,
        liveWallpaperRepository = liveWallpaperRepository,
        settingsStore = settingsStore,
        settings = settings,
        bitmapCropper = bitmapCropper,
        mediaDownloadManager = mediaDownloadManager,
        emitEvent = { event -> _events.send(event) },
    )

    private val collectionCoordinator = CollectionCoordinator(
        app = application,
        scope = viewModelScope,
        currentFilter = { _rawState.value.filter },
        repository = repository,
        staticCatalogRepository = container.staticCatalogRepository,
        liveWallpaperRepository = liveWallpaperRepository,
        matchingWallpaperRepository = matchingWallpaperRepository,
        aiWallpaperRepository = aiWallpaperRepository,
    )

    private val searchCoordinator = SearchCoordinator(
        app = application,
        scope = viewModelScope,
        rawState = _rawState,
        repository = repository,
        staticCatalogRepository = container.staticCatalogRepository,
        liveWallpaperRepository = liveWallpaperRepository,
        doubleWallpaperRepository = doubleWallpaperRepository,
        matchingWallpaperRepository = matchingWallpaperRepository,
        spatialWallpaperRepository = spatialWallpaperRepository,
        ratingWallpaperRepository = ratingWallpaperRepository,
        aiWallpaperRepository = aiWallpaperRepository,
        settingsStore = settingsStore,
        loadFeed = { forceRefresh -> loadFeed(forceRefresh) },
    )

    val detailActionState: StateFlow<DetailActionState> = actionController.detailActionState

    val recentSearches: StateFlow<List<String>> = searchCoordinator.recentSearches
    val searchCategoryCovers: StateFlow<Map<String, CategoryCoverCandidate>> = searchCoordinator.searchCategoryCovers
    val searchDoubleBannerPreviewUrl: StateFlow<String?> = searchCoordinator.searchDoubleBannerPreviewUrl
    val rankedSearchResults: StateFlow<List<AppWallpaper>> = searchCoordinator.rankedSearchResults

    val categoryFilterText: StateFlow<String> = collectionCoordinator.categoryFilterText
    val filteredCategories: StateFlow<List<AnimeCategory>> = collectionCoordinator.filteredCategories
    val animeCategoryPreviews: StateFlow<Map<String, AnimeSeriesPreview>> = collectionCoordinator.animeCategoryPreviews
    val collectionDetailState: StateFlow<CollectionDetailState> = collectionCoordinator.collectionDetailState
    val isCollectionLoading: StateFlow<Boolean> = collectionCoordinator.isCollectionLoading
    val collectionErrorMessage: StateFlow<String?> = collectionCoordinator.collectionErrorMessage
    val sidebarCategories: StateFlow<List<SidebarCategoryItem>> = collectionCoordinator.sidebarCategories
    val collectionLiveWallpapers: StateFlow<List<AppWallpaper>> = collectionCoordinator.collectionLiveWallpapers
    val collectionMoreWallpapers: StateFlow<List<AppWallpaper>> = collectionCoordinator.collectionMoreWallpapers
    val collectionTopAnimeSeries: StateFlow<List<SeriesCollectionItem>> = collectionCoordinator.collectionTopAnimeSeries
    val collectionPopularChips: StateFlow<List<CollectionChipItem>> = collectionCoordinator.collectionPopularChips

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

    val isDoubleWallpapersLoading: StateFlow<Boolean> = doubleWallpaperRepository.isLoading
    val doubleErrorMessage: StateFlow<String?> = doubleWallpaperRepository.errorMessage

    private val _selectedDoubleWallpaper = MutableStateFlow<DoubleWallpaperItem?>(null)
    val selectedDoubleWallpaper: StateFlow<DoubleWallpaperItem?> = _selectedDoubleWallpaper.asStateFlow()

    val matchingWallpapers: StateFlow<List<MatchingWallpaperItem>> = _rawState
        .map { it.matchingWallpapers }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val isMatchingWallpapersLoading: StateFlow<Boolean> = matchingWallpaperRepository.isLoading
    val matchingErrorMessage: StateFlow<String?> = matchingWallpaperRepository.errorMessage

    private val _selectedMatchingWallpaper = MutableStateFlow<MatchingWallpaperItem?>(null)
    val selectedMatchingWallpaper: StateFlow<MatchingWallpaperItem?> = _selectedMatchingWallpaper.asStateFlow()

    val spatialWallpapers: StateFlow<List<SpatialWallpaperItem>> = _rawState
        .map { it.spatialWallpapers }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val isSpatialWallpapersLoading: StateFlow<Boolean> = spatialWallpaperRepository.isLoading
    val spatialErrorMessage: StateFlow<String?> = spatialWallpaperRepository.errorMessage

    val isRatingWallpapersLoading: StateFlow<Boolean> = ratingWallpaperRepository.isLoading
    val ratingErrorMessage: StateFlow<String?> = ratingWallpaperRepository.errorMessage

    val isAiArtLoading: StateFlow<Boolean> = aiWallpaperRepository.isLoading
    val aiArtErrorMessage: StateFlow<String?> = aiWallpaperRepository.errorMessage

    private val _selectedSpatialWallpaper = MutableStateFlow<SpatialWallpaperItem?>(null)
    val selectedSpatialWallpaper: StateFlow<SpatialWallpaperItem?> = _selectedSpatialWallpaper.asStateFlow()

    init {
        viewModelScope.launch {
            liveWallpaperRepository.catalogFacets.collect { facets ->
                val snap = _rawState.value
                val shouldComputeSuggestions = snap.selectedTab == HomeTab.LIVE && snap.searchInput.isNotBlank()
                val (liveCoverUrl, initialLivePage, precomputedSuggestions) = withContext(Dispatchers.Default) {
                    val snapshot = liveWallpaperRepository
                        .getCachedCatalogSnapshot(
                            LiveFilterState(),
                            page = 1,
                            pageSize = LiveWallpaperRepository.DEFAULT_PAGE_SIZE,
                        )
                        ?.items
                        .orEmpty()
                    val suggestions = if (shouldComputeSuggestions) {
                        searchCoordinator.computeSearchSuggestions(snap.searchInput, selectedTab = HomeTab.LIVE)
                    } else {
                        null
                    }
                    Triple(pickBrightestLiveCoverUrl(snapshot), snapshot, suggestions)
                }
                _rawState.update { state ->
                    val refreshedSuggestions = if (state.selectedTab == HomeTab.LIVE &&
                        state.searchInput.isNotBlank() &&
                        state.searchInput == snap.searchInput &&
                        precomputedSuggestions != null
                    ) {
                        precomputedSuggestions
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
                launch(Dispatchers.Default) {
                    searchCoordinator.fillMissingSearchCategoryCovers()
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
                val (searchedMatching, itemsByFilterTab) = withContext(Dispatchers.Default) {
                    val searched = if (wasSearchingMatching) {
                        matchingWallpaperRepository.searchMatchingWallpapers(
                            rawQuery = snap.searchInput,
                            filterTab = snap.matchingFilterTab,
                        )
                    } else {
                        null
                    }
                    val byTab = MatchingFilterTab.entries.associateWith { tab ->
                        matchingWallpaperRepository.getItemsForFilter(tab)
                    }
                    searched to byTab
                }
                _rawState.update { state ->
                    val stillSearchingMatching = state.selectedTab == HomeTab.MATCHING && state.searchInput.isNotBlank()
                    val nextMatching = when {
                        stillSearchingMatching -> {
                            if (searchedMatching != null &&
                                state.searchInput == snap.searchInput &&
                                state.matchingFilterTab == snap.matchingFilterTab
                            ) {
                                searchedMatching
                            } else {
                                state.matchingWallpapers
                            }
                        }
                        else -> itemsByFilterTab[state.matchingFilterTab] ?: state.matchingWallpapers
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
            }
        }
        viewModelScope.launch {
            ratingWallpaperRepository.items.collect { items ->
                val snap = _rawState.value
                val wasSearchingRating = snap.selectedTab == HomeTab.RATING && snap.searchInput.isNotBlank()
                val (searchedRating, refreshedSuggestions) = if (wasSearchingRating) {
                    withContext(Dispatchers.Default) {
                        ratingWallpaperRepository.searchRatingWallpapers(snap.searchInput) to
                                searchCoordinator.computeSearchSuggestions(
                                    rawInput = snap.searchInput,
                                    selectedTab = HomeTab.RATING,
                                )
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
                                searchCoordinator.computeSearchSuggestions(
                                    rawInput = snap.searchInput,
                                    selectedTab = HomeTab.AI_ART,
                                )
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
            }
        }
        // Coalesce cold-start emissions from Live, 3D Spatial, and AI Art repositories into a single Discover mix rebuild.
        @OptIn(FlowPreview::class)
        viewModelScope.launch {
            combine(
                liveWallpaperRepository.catalogFacets,
                spatialWallpaperRepository.items,
                aiWallpaperRepository.items,
            ) { liveFacets, spatialItems, aiItems ->
                Triple(
                    liveFacets.totalWallpapers to liveFacets.categories.size,
                    spatialItems.size to spatialItems.firstOrNull()?.id,
                    aiItems.size to aiItems.firstOrNull()?.id,
                )
            }
                .distinctUntilChanged()
                .debounce(80L)
                .collect { (liveMeta, spatialMeta, aiMeta) ->
                    if (liveMeta.first > 0 || spatialMeta.first > 0 || aiMeta.first > 0) {
                        refreshDefaultDiscoverFeedMix()
                    }
                }
        }
        viewModelScope.launch {
            container.staticCatalogRepository.catalogUpdates.collect { updatedItems ->
                if (updatedItems.isEmpty()) return@collect
                launch(Dispatchers.IO) {
                    searchCoordinator.warmSearchCategoryCoverPools(forceReprobe = false)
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
        runSplashPreloadQueue()
    }

    private fun runSplashPreloadQueue() {
        viewModelScope.launch {
            launch { repository.pruneExpiredCache() }
            launch { repository.warmupStaticCatalog() }
            launch { repository.warmupLiveCatalog() }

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

    fun openWallpaperInSeriesDetail(clickedWallpaper: AppWallpaper) {
        val newSessionId = System.nanoTime()
        val fallbackCat = clickedWallpaper.category.ifBlank {
            if (clickedWallpaper.isLive) "Live" else "Anime"
        }
        _seriesDetailState.value = SeriesDetailState(
            sessionId = newSessionId,
            seriesName = clickedWallpaper.animeSeries,
            normalizedSeries = clickedWallpaper.normalizedSeries,
            fallbackCategory = fallbackCat,
            items = listOf(clickedWallpaper),
            initialIndex = 0,
        )
        viewModelScope.launch {
            val state = withContext(Dispatchers.Default) {
                if (!clickedWallpaper.isLive) {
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
            }
            if (_seriesDetailState.value.sessionId == newSessionId) {
                _seriesDetailState.value = state.copy(sessionId = newSessionId)
            }
        }
    }

    fun openOtherSeriesInDetail(clickedWallpaper: AppWallpaper) {
        val newSessionId = System.nanoTime()
        val fallbackCat = clickedWallpaper.category.ifBlank { "Anime" }
        _seriesDetailState.value = SeriesDetailState(
            sessionId = newSessionId,
            seriesName = "",
            normalizedSeries = StaticCatalogRepository.OTHER_SERIES_KEY,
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

    fun selectSidebarCategory(categoryName: String) {
        searchCoordinator.cancelActiveSearchJobs()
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
                    state.copy(
                        selectedTab = HomeTab.ARTWORKS,
                        isLiveTab = false,
                        selectedPopularSeriesKey = null,
                        staticFilter = nextStatic,
                        liveFilter = LiveFilterState(),
                        isActiveColorSearch = false,
                        verifiedStaticTags = emptyList(),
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

    // CollectionCoordinator delegations
    fun ensureCollectionDataLoaded(forceRefresh: Boolean = false) =
        collectionCoordinator.ensureCollectionDataLoaded(forceRefresh)

    fun retryCollectionData() = collectionCoordinator.retryCollectionData()

    fun updateCategorySearch(query: String) = collectionCoordinator.updateCategorySearch(query)

    fun requestAnimeCategoryPreviews(visibleCategories: List<AnimeCategory>) =
        collectionCoordinator.requestAnimeCategoryPreviews(visibleCategories)

    fun openAnimeCategoryInDetail(category: AnimeCategory) =
        collectionCoordinator.openAnimeCategoryInDetail(category)

    fun loadMoreCollectionDetail() = collectionCoordinator.loadMoreCollectionDetail()

    // SearchCoordinator delegations
    fun onStaticSearchQueryChanged(query: String) = searchCoordinator.onStaticSearchQueryChanged(query)

    fun onSearchInputChange(value: String) = searchCoordinator.onSearchInputChange(value)

    fun submitSearch(queryOverride: String? = null) = searchCoordinator.submitSearch(queryOverride)

    fun selectSearchSuggestion(suggestion: LiveSearchSuggestion) =
        searchCoordinator.selectSearchSuggestion(suggestion)

    fun searchFromSearchScreen(
        query: String,
        isColorSearch: Boolean = false,
        preferLive: Boolean? = null,
        facetType: FacetType? = null,
    ) = searchCoordinator.searchFromSearchScreen(query, isColorSearch, preferLive, facetType)

    fun getUnifiedSearchSuggestions(rawInput: String): List<LiveSearchSuggestion> =
        searchCoordinator.getUnifiedSearchSuggestions(rawInput)

    fun addRecentSearch(query: String) = searchCoordinator.addRecentSearch(query)

    fun removeRecentSearch(query: String) = searchCoordinator.removeRecentSearch(query)

    fun clearRecentSearches() = searchCoordinator.clearRecentSearches()

    fun restoreRecentSearches(list: List<String>) = searchCoordinator.restoreRecentSearches(list)

    suspend fun executeUnifiedSearch(filterState: SearchFilterState): List<AppWallpaper> =
        searchCoordinator.executeUnifiedSearch(filterState)

    fun onSearchScreenEntered() = searchCoordinator.onSearchScreenEntered()

    fun toggleLiveCategory(category: String) {
        searchCoordinator.cancelActiveSearchJobs()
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
        searchCoordinator.cancelActiveSearchJobs()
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
        searchCoordinator.cancelActiveSearchJobs()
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
        searchCoordinator.cancelActiveSearchJobs()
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
        searchCoordinator.cancelActiveSearchJobs()
        _rawState.update { state ->
            val nextStaticFilter = state.staticFilter.toggleCategory(category)
            val cleanedLiveFilter = if (state.liveFilter.query.isNotBlank() || state.liveFilter.selectedSeries != null) {
                LiveFilterState()
            } else {
                state.liveFilter
            }
            state.copy(
                staticFilter = nextStaticFilter,
                liveFilter = cleanedLiveFilter,
                isActiveColorSearch = false,
                verifiedStaticTags = emptyList(),
                activeQuery = nextStaticFilter.toQueryKey(WallpaperRepository.HOME_TRENDING_KEY),
                searchInput = "",
                searchSuggestions = emptyList(),
                scrollToTopSignal = state.scrollToTopSignal + 1,
            )
        }
        loadFeed(forceRefresh = false)
    }

    fun toggleStaticTag(tagQuery: String) {
        searchCoordinator.cancelActiveSearchJobs()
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
        searchCoordinator.cancelActiveSearchJobs()
        _rawState.update { state ->
            state.copy(
                staticFilter = StaticFilterState(),
                liveFilter = LiveFilterState(),
                isActiveColorSearch = false,
                verifiedStaticTags = emptyList(),
                activeQuery = WallpaperRepository.HOME_TRENDING_KEY,
                searchInput = "",
                searchSuggestions = emptyList(),
                scrollToTopSignal = state.scrollToTopSignal + 1,
            )
        }
        loadFeed(forceRefresh = false)
    }

    fun selectTrendingTopic(topic: String) {
        searchCoordinator.cancelActiveSearchJobs()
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
        val currentState = _rawState.value
        val currentKey = currentState.selectedPopularSeriesKey
        val nextKey = if (cleanKey == null || cleanKey.equals(currentKey, ignoreCase = true)) {
            null
        } else {
            cleanKey
        }
        val activeFilter = currentState.filter
        searchCoordinator.cancelActiveSearchJobs()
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
                bannerMessage = null,
                scrollToTopSignal = state.scrollToTopSignal + 1,
            )
        }
        if (container.staticCatalogRepository.hasCatalogInMemory) {
            feedJob = viewModelScope.launch {
                val instantPage = withContext(Dispatchers.Default) {
                    container.staticCatalogRepository.getInstantTabPageSnapshot(
                        tab = HomeTab.ARTWORKS,
                        filter = activeFilter,
                        selectedSeriesKey = nextKey,
                    )
                }
                if (instantPage != null) {
                    _rawState.update { state ->
                        if (state.selectedTab != HomeTab.ARTWORKS || state.selectedPopularSeriesKey != nextKey) {
                            return@update state
                        }
                        state.copy(
                            artworksItems = instantPage.items,
                            feedStatus = FeedStatus.Success(instantPage.items),
                            currentPage = 1,
                            hasMore = 1 < instantPage.pageCount,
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

    fun selectHomeTab(tab: HomeTab) {
        if (_rawState.value.selectedTab == tab) {
            _rawState.update { state ->
                state.copy(scrollToTopSignal = state.scrollToTopSignal + 1)
            }
            return
        }
        searchCoordinator.cancelActiveSearchJobs()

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

        if (tab == HomeTab.MATCHING) {
            feedJob?.cancel()
            loadMoreJob?.cancel()
            val targetFilterTab = _rawState.value.matchingFilterTab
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
            feedJob = viewModelScope.launch {
                val activeMatchingItems = withContext(Dispatchers.Default) {
                    matchingWallpaperRepository.getItemsForFilter(targetFilterTab)
                }
                _rawState.update { state ->
                    if (state.selectedTab != HomeTab.MATCHING || state.matchingFilterTab != targetFilterTab) {
                        return@update state
                    }
                    state.copy(matchingWallpapers = activeMatchingItems)
                }
            }
            if (!matchingWallpaperRepository.hasItemsInMemory) {
                viewModelScope.launch {
                    matchingWallpaperRepository.loadMatchingWallpapers(forceRefresh = false)
                }
            }
            return
        }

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
            val existingTabItems = state.itemsForGridTab(tab)
            state.copy(
                selectedTab = tab,
                isLiveTab = isLive,
                liveFilter = LiveFilterState(),
                staticFilter = StaticFilterState(),
                isActiveColorSearch = false,
                verifiedStaticTags = if (!isLive) emptyList() else state.verifiedStaticTags,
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
                        pageSize = LiveWallpaperRepository.DEFAULT_PAGE_SIZE,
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
                        val pageSize = LiveWallpaperRepository.DEFAULT_PAGE_SIZE.coerceAtLeast(1)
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

    fun applyFilter(newFilter: WallpaperFilter) {
        searchCoordinator.cancelDebounceOnly()
        val filterChanged = _rawState.value.filter != newFilter
        _rawState.update {
            it.copy(
                filter = newFilter,
                hiddenEmptyStaticCategories = if (filterChanged) emptySet() else it.hiddenEmptyStaticCategories,
                verifiedStaticTags = if (filterChanged) emptyList() else it.verifiedStaticTags,
                bannerMessage = null,
                scrollToTopSignal = it.scrollToTopSignal + 1,
            )
        }
        viewModelScope.launch {
            settingsStore.setPreferredResolution(newFilter.resolution)
        }
        if (filterChanged) {
            searchCoordinator.cancelCoverWarmupJob()
        }
        loadFeed(forceRefresh = false)
    }

    private fun launchTabRefresh(
        tab: HomeTab,
        block: suspend CoroutineScope.() -> Unit,
    ) {
        refreshJobsByTab.remove(tab)?.cancel()
        val job = viewModelScope.launch(block = block)
        refreshJobsByTab[tab] = job
        job.invokeOnCompletion {
            refreshJobsByTab.remove(tab, job)
        }
    }

    fun refreshFeed() {
        val current = _rawState.value
        val nowMs = System.currentTimeMillis()
        if (current.isRefreshing || (nowMs - lastManualRefreshTriggeredAtMs) in 0L until 400L) {
            return
        }
        lastManualRefreshTriggeredAtMs = nowMs
        searchCoordinator.cancelDebounceOnly()
        if (current.selectedTab == HomeTab.DOUBLE) {
            launchTabRefresh(HomeTab.DOUBLE) {
                doubleWallpaperRepository.loadDoubleWallpapers(forceRefresh = true)
            }
            return
        }
        if (current.selectedTab == HomeTab.MATCHING) {
            launchTabRefresh(HomeTab.MATCHING) {
                matchingWallpaperRepository.loadMatchingWallpapers(forceRefresh = true)
            }
            return
        }
        if (current.selectedTab == HomeTab.SPATIAL_3D) {
            launchTabRefresh(HomeTab.SPATIAL_3D) {
                spatialWallpaperRepository.loadSpatialWallpapers(forceRefresh = true)
            }
            return
        }
        if (current.selectedTab == HomeTab.RATING) {
            _rawState.update { it.copy(isRefreshing = true, bannerMessage = null) }
            launchTabRefresh(HomeTab.RATING) {
                try {
                    val refreshed = ratingWallpaperRepository.getRatingWallpapers(forceRefresh = true)
                    val repoErr = ratingWallpaperRepository.errorMessage.value
                    val snap = _rawState.value
                    val activeItems = withContext(Dispatchers.Default) {
                        if (snap.selectedTab == HomeTab.RATING && snap.searchInput.isNotBlank()) {
                            ratingWallpaperRepository.searchRatingWallpapers(snap.searchInput)
                        } else {
                            refreshed
                        }
                    }
                    _rawState.update { state ->
                        val resolvedRating = if (state.selectedTab == HomeTab.RATING &&
                            state.searchInput == snap.searchInput
                        ) {
                            activeItems
                        } else {
                            refreshed
                        }
                        state.copy(
                            ratingItems = resolvedRating,
                            isRefreshing = false,
                        )
                    }
                    if (!repoErr.isNullOrBlank() && refreshed.isNotEmpty()) {
                        _events.send(UiEvent.ShowMessage(UserFacingErrorMapper.sanitizeMessage(repoErr)))
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    _rawState.update { it.copy(isRefreshing = false) }
                    _events.send(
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
            launchTabRefresh(HomeTab.AI_ART) {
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
                        _events.send(UiEvent.ShowMessage(UserFacingErrorMapper.sanitizeMessage(repoErr)))
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    _rawState.update { it.copy(isRefreshing = false) }
                    _events.send(
                        UiEvent.ShowMessage(
                            UserFacingErrorMapper.mapThrowable(e, "MainViewModel", "refreshAiArtFeed"),
                        ),
                    )
                }
            }
            return
        }
        val isLive = current.isLiveTab
        val nextRotation = if (!isLive) current.staticTagRotationVersion + 1 else current.staticTagRotationVersion
        _rawState.update {
            it.copy(
                isRefreshing = true,
                bannerMessage = null,
                staticTagRotationVersion = nextRotation,
                scrollToTopSignal = it.scrollToTopSignal + 1,
            )
        }
        if (isLive) {
            feedJob?.cancel()
            loadMoreJob?.cancel()
            launchTabRefresh(HomeTab.LIVE) {
                withContext(Dispatchers.Default) {
                    liveWallpaperRepository.rotateContentAndTags()
                }
                loadFeed(forceRefresh = true)
            }
        } else {
            loadFeed(forceRefresh = true)
        }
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

    private fun loadFeed(forceRefresh: Boolean) {
        val current = _rawState.value
        val activeTab = current.selectedTab
        val expectedQuery = current.activeQuery
        val expectedIsLive = current.isLiveTab
        val expectedFilter = current.filter
        val activeLiveFilter = if (current.isLiveTab) current.liveFilter else null
        val activeStaticFilter = if (!current.isLiveTab) current.staticFilter else null
        fun HomeUiState.matchesLoadTarget(): Boolean =
            selectedTab == activeTab &&
                    activeQuery == expectedQuery &&
                    isLiveTab == expectedIsLive &&
                    filter == expectedFilter &&
                    (if (expectedIsLive) liveFilter == activeLiveFilter else staticFilter == activeStaticFilter)

        loadMoreJob?.cancel()
        feedJob?.cancel()
        feedJob = viewModelScope.launch {
            if (activeTab.isComingSoonPlaceholder) {
                _rawState.update { state ->
                    if (state.selectedTab != activeTab || state.activeQuery != expectedQuery) return@update state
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

            if (activeTab == HomeTab.RATING) {
                try {
                    val items = ratingWallpaperRepository.getRatingWallpapers(forceRefresh = forceRefresh)
                    val snap = _rawState.value
                    val resolved = withContext(Dispatchers.Default) {
                        if (snap.selectedTab == HomeTab.RATING && snap.searchInput.isNotBlank()) {
                            ratingWallpaperRepository.searchRatingWallpapers(snap.searchInput)
                        } else {
                            items
                        }
                    }
                    _rawState.update { state ->
                        if (state.selectedTab != HomeTab.RATING || state.activeQuery != expectedQuery) {
                            return@update state
                        }
                        val finalItems = if (state.searchInput == snap.searchInput) resolved else items
                        state.copy(
                            ratingItems = finalItems,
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
                        if (state.selectedTab != HomeTab.RATING || state.activeQuery != expectedQuery) {
                            return@update state
                        }
                        state.copy(
                            isRefreshing = false,
                            isLoadingMore = false,
                            hasMore = false,
                        )
                    }
                    _events.send(
                        UiEvent.ShowMessage(
                            UserFacingErrorMapper.mapThrowable(e, "MainViewModel", "loadRatingFeed"),
                        ),
                    )
                }
                return@launch
            }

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
                        if (state.selectedTab != activeTab || state.activeQuery != expectedQuery) return@update state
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
                    if (state.selectedTab != activeTab || state.activeQuery != expectedQuery) return@update state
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

            if (current.isLiveTab && !forceRefresh && activeLiveFilter != null && liveWallpaperRepository.hasCatalogInMemory) {
                val fastSnapshot = withContext(Dispatchers.Default) {
                    liveWallpaperRepository.getCachedCatalogSnapshot(
                        filterState = activeLiveFilter,
                        page = 1,
                        pageSize = LiveWallpaperRepository.DEFAULT_PAGE_SIZE,
                    )
                }
                if (fastSnapshot != null) {
                    if (fastSnapshot.items.isNotEmpty()) {
                        _rawState.update { state ->
                            if (!state.matchesLoadTarget()) return@update state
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
                    if (activeLiveFilter.selectedCategory != null && activeLiveFilter.selectedTags.isNotEmpty()) {
                        val relaxedFilter = LiveFilterState(selectedCategory = activeLiveFilter.selectedCategory)
                        val relaxedSnapshot = withContext(Dispatchers.Default) {
                            liveWallpaperRepository.getCachedCatalogSnapshot(
                                filterState = relaxedFilter,
                                page = 1,
                                pageSize = LiveWallpaperRepository.DEFAULT_PAGE_SIZE,
                            )
                        }
                        if (relaxedSnapshot != null && relaxedSnapshot.items.isNotEmpty()) {
                            _rawState.update { state ->
                                if (!state.matchesLoadTarget()) return@update state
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
                withContext(Dispatchers.Default) {
                    liveWallpaperRepository.getCachedCatalogSnapshot(activeLiveFilter, page = 1)?.totalCount
                }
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
                    val (displaySnapshot, precomputedBanners) = withContext(Dispatchers.Default) {
                        val mixed = mixDiscoverFeedIfApplicable(
                            tab = current.selectedTab,
                            baseItems = localSnapshot,
                            page = 1,
                            activeQuery = current.activeQuery,
                            staticFilter = current.staticFilter,
                            filter = current.filter,
                        )
                        val banners = if (!current.isLiveTab) {
                            pickDistinctSeriesBanners(localSnapshot, limit = 10)
                        } else {
                            null
                        }
                        mixed to banners
                    }
                    _rawState.update { state ->
                        if (!state.matchesLoadTarget()) return@update state
                        val banners = if (!current.isLiveTab &&
                            (state.trendingBanners.isEmpty() || current.activeQuery == WallpaperRepository.HOME_TRENDING_KEY)
                        ) {
                            precomputedBanners ?: state.trendingBanners
                        } else {
                            state.trendingBanners
                        }
                        state.withTabItems(current.selectedTab, displaySnapshot).copy(
                            feedStatus = FeedStatus.Success(displaySnapshot),
                            liveTotalCount = cachedLiveTotal ?: state.liveTotalCount,
                            trendingBanners = banners,
                            bannerMessage = null,
                            isRefreshing = needsNetworkRefresh,
                            currentPage = 1,
                            hasMore = if (current.isLiveTab) {
                                localSnapshot.size >= LiveWallpaperRepository.DEFAULT_PAGE_SIZE
                            } else {
                                localSnapshot.size >= WallpaperRepository.STATIC_PAGE_SIZE
                            },
                            isLoadingMore = false,
                        )
                    }
                }

                if (!needsNetworkRefresh && !current.isLiveTab) {
                    warmInitialFeedAssets(current, localSnapshot)
                    return@launch
                }
            } else if (!forceRefresh) {
                _rawState.update { state ->
                    if (!state.matchesLoadTarget()) return@update state
                    state.copy(
                        feedStatus = FeedStatus.Loading,
                        liveTotalCount = if (current.isLiveTab) null else state.liveTotalCount,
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
                            "loadFeed unexpected error (isLive=current.isLiveTab,query={current.activeQuery}): ${e.message}",
                            e,
                        )
                    }
                }
                WallpaperFetchResult(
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
                        "Live tab loaded resolvedItems.sizeitems(filter={current.liveFilter.cacheKey()}, warning=${result.warningMessage})",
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
                            pageSize = LiveWallpaperRepository.DEFAULT_PAGE_SIZE,
                        )
                    }
                    if (relaxedSnapshot != null && relaxedSnapshot.items.isNotEmpty()) {
                        _rawState.update { state ->
                            if (!state.matchesLoadTarget()) return@update state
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
                if (!_rawState.value.matchesLoadTarget()) return@launch
                val fallbackFilter = StaticFilterState(selectedCategory = current.staticFilter.selectedCategory)
                _rawState.update { state ->
                    if (!state.matchesLoadTarget()) return@update state
                    state.copy(
                        staticFilter = fallbackFilter,
                        verifiedStaticTags = emptyList(),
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
                if (!_rawState.value.matchesLoadTarget()) return@launch
                _rawState.update { state ->
                    if (!state.matchesLoadTarget()) return@update state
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

            val (displayResolvedItems, resolvedBanners) = withContext(Dispatchers.Default) {
                val mixed = mixDiscoverFeedIfApplicable(
                    tab = current.selectedTab,
                    baseItems = resolvedItems,
                    page = 1,
                    activeQuery = current.activeQuery,
                    staticFilter = current.staticFilter,
                    filter = current.filter,
                )
                val banners = if (!current.isLiveTab && resolvedItems.isNotEmpty()) {
                    pickDistinctSeriesBanners(resolvedItems, limit = 10)
                } else {
                    null
                }
                mixed to banners
            }

            _rawState.update { state ->
                if (!state.matchesLoadTarget()) return@update state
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
                    resolvedBanners ?: state.trendingBanners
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
        val app = getApplication<Application>()
        val metrics = app.resources.displayMetrics
        val density = metrics.density.coerceAtLeast(1f)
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

        enqueueCoilImageWarmup(
            app = app,
            urls = bannerUrls,
            widthPx = bannerWidthPx,
            heightPx = bannerHeightPx,
            exactPrecision = false,
        )
        enqueueCoilImageWarmup(
            app = app,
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
            _events.send(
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

    // WallpaperActionController delegations
    fun setStaticWallpaper(
        wallpaper: AppWallpaper,
        target: WallpaperTarget,
        scaleMode: WallpaperScaleMode = WallpaperScaleMode.CENTER_CROP,
        filter: WallpaperColorFilter = WallpaperColorFilter.ORIGINAL,
        brightness: Float = 1.0f,
    ) = actionController.setStaticWallpaper(wallpaper, target, scaleMode, filter, brightness)

    fun downloadFilteredWallpaper(
        wallpaper: AppWallpaper,
        filter: WallpaperColorFilter = WallpaperColorFilter.ORIGINAL,
        brightness: Float = 1.0f,
        cropToPortrait: Boolean = false,
    ) = actionController.downloadFilteredWallpaper(wallpaper, filter, brightness, cropToPortrait)

    fun dismissAppliedSuccess() = actionController.dismissAppliedSuccess()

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

    fun applyDoubleWallpaper(item: DoubleWallpaperItem) =
        actionController.applyDoubleWallpaper(item)

    fun downloadDoubleWallpaperPair(item: DoubleWallpaperItem) =
        actionController.downloadDoubleWallpaperPair(item)

    fun selectMatchingFilterTab(tab: MatchingFilterTab) {
        val currentQuery = _rawState.value.searchInput
        val isSearchActive = currentQuery.isNotBlank() && _rawState.value.selectedTab == HomeTab.MATCHING
        _rawState.update { state ->
            state.copy(matchingFilterTab = tab)
        }
        viewModelScope.launch {
            val activeItems = withContext(Dispatchers.Default) {
                if (isSearchActive) {
                    matchingWallpaperRepository.searchMatchingWallpapers(
                        rawQuery = currentQuery,
                        filterTab = tab,
                    )
                } else {
                    matchingWallpaperRepository.getItemsForFilter(tab)
                }
            }
            _rawState.update { state ->
                if (state.matchingFilterTab != tab) return@update state
                state.copy(
                    matchingWallpapers = activeItems,
                    scrollToTopSignal = state.scrollToTopSignal + 1,
                )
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
            .map { idx -> "matching_item.idp{idx + 1}" }
            .filter { it in currentIds }

        if (setId in currentIds) {
            toggleFavorite(item.toFavoriteWallpaper())
        } else if (legacyPartIds.isNotEmpty()) {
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

    fun downloadMatchingPartToGallery(item: MatchingWallpaperItem, partIndex: Int) =
        actionController.downloadMatchingPartToGallery(item, partIndex)

    fun shareMatchingPartToFriend(item: MatchingWallpaperItem, partIndex: Int) =
        actionController.shareMatchingPartToFriend(item, partIndex)

    fun shareWallpaperImage(wallpaper: AppWallpaper) =
        actionController.shareWallpaperImage(wallpaper)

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

    fun applySpatial3DWallpaper(item: SpatialWallpaperItem) =
        actionController.applySpatial3DWallpaper(item)

    fun downloadSpatialWallpaperToGallery(item: SpatialWallpaperItem) =
        actionController.downloadSpatialWallpaperToGallery(item)

    fun applyLiveWallpaper(
        wallpaper: AppWallpaper,
        target: WallpaperTarget = WallpaperTarget.BOTH,
    ) = actionController.applyLiveWallpaper(wallpaper, target)

    fun clearDownloadedLiveVideos() = actionController.clearDownloadedLiveVideos()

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
            _events.send(
                UiEvent.ShowMessage("Notification permission denied. You can enable it in Android Settings."),
            )
        }
    }

    fun clearAllAppCache() = actionController.clearAllAppCache()

    fun submitWallpaperRequest(email: String, content: String) =
        actionController.submitWallpaperRequest(email, content)

    fun onLiveWallpaperAppliedSuccess(
        target: WallpaperTarget = WallpaperTarget.BOTH,
        committedFilePath: String? = null,
        committedTitle: String? = null,
    ) = actionController.onLiveWallpaperAppliedSuccess(target, committedFilePath, committedTitle)

    companion object {
        internal fun pickNextRandomCover(
            staticCandidates: List<CategoryCoverCandidate>,
            liveCandidates: List<CategoryCoverCandidate>,
            previousUrl: String?,
            random: Random = Random.Default,
        ): CategoryCoverCandidate? = SearchCoordinator.pickNextRandomCover(
            staticCandidates = staticCandidates,
            liveCandidates = liveCandidates,
            previousUrl = previousUrl,
            random = random,
        )

        val Factory: ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val app = this[ViewModelProvider.AndroidViewModelFactory.APPLICATION_KEY] as Application
                MainViewModel(app)
            }
        }
    }
}


