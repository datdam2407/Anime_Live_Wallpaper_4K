package com.example.ui.state

import android.app.Application
import android.graphics.Bitmap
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
import com.example.data.local.UserSettings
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
import com.example.domain.model.ResolutionTier
import com.example.domain.model.SearchSuggestionType
import com.example.domain.model.SeriesDetailState
import com.example.domain.model.StaticCatalogFacets
import com.example.domain.model.StaticFilterState
import com.example.domain.model.WallpaperColorFilter
import com.example.domain.model.WallpaperFilter
import com.example.domain.model.WallpaperTarget
import com.example.domain.model.buildWallpaperColorMatrix
import com.example.domain.model.isIdentityWallpaperColorTransform
import com.example.ui.components.CURATED_STATIC_TAGS
import com.example.util.MediaDownloadManager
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

data class HomeUiState(
    val activeQuery: String = WallpaperRepository.HOME_TRENDING_KEY,
    val searchInput: String = "",
    val selectedTab: HomeTab = HomeTab.DISCOVER,
    val isLiveTab: Boolean = false,
    val doubleFilterMode: DoubleFilterMode = DoubleFilterMode.POPULAR,
    val doubleWallpapers: List<DoubleWallpaperItem> = emptyList(),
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
)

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
    data class LaunchWallpaperRequestEmail(
        val targetEmail: String,
        val userEmail: String,
        val content: String,
    ) : UiEvent
    data object WallpaperApplied : UiEvent
}

@OptIn(FlowPreview::class)
class MainViewModel(application: Application) : AndroidViewModel(application) {
    private val container = (application as KuroWallApplication).container
    private val repository = container.wallpaperRepository
    private val liveWallpaperRepository = container.liveWallpaperRepository
    private val doubleWallpaperRepository = container.doubleWallpaperRepository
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
    private val categoryStaticPools = ConcurrentHashMap<String, List<String>>()
    private val _searchCategoryCovers = MutableStateFlow<Map<String, CategoryCoverCandidate>>(emptyMap())
    val searchCategoryCovers: StateFlow<Map<String, CategoryCoverCandidate>> = _searchCategoryCovers.asStateFlow()
    private val _animeCategoryPreviews = MutableStateFlow<Map<String, AnimeSeriesPreview>>(emptyMap())
    val animeCategoryPreviews: StateFlow<Map<String, AnimeSeriesPreview>> = _animeCategoryPreviews.asStateFlow()
    private val _collectionDetailState = MutableStateFlow(CollectionDetailState())
    val collectionDetailState: StateFlow<CollectionDetailState> = _collectionDetailState.asStateFlow()
    private val _events = MutableSharedFlow<UiEvent>()
    val events: SharedFlow<UiEvent> = _events.asSharedFlow()

    val favoriteIds: StateFlow<Set<String>> = repository.observeFavoriteIds()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptySet())

    val favorites: StateFlow<List<AppWallpaper>> = repository.observeFavorites()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val settings: StateFlow<UserSettings> = settingsStore.settingsFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), UserSettings())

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

    private val _seriesDetailState = MutableStateFlow(SeriesDetailState())
    val seriesDetailState: StateFlow<SeriesDetailState> = _seriesDetailState.asStateFlow()

    private val _selectedWallpaperForSetup = MutableStateFlow<AppWallpaper?>(null)
    val selectedWallpaperForSetup: StateFlow<AppWallpaper?> = _selectedWallpaperForSetup.asStateFlow()

    val doubleWallpapers: StateFlow<List<DoubleWallpaperItem>> = _rawState
        .map { it.doubleWallpapers }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val isDoubleWallpapersLoading: StateFlow<Boolean> =
        doubleWallpaperRepository.isLoading

    private val _selectedDoubleWallpaper = MutableStateFlow<DoubleWallpaperItem?>(null)
    val selectedDoubleWallpaper: StateFlow<DoubleWallpaperItem?> = _selectedDoubleWallpaper.asStateFlow()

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
                val liveCoverUrl = withContext(Dispatchers.Default) {
                    liveWallpaperRepository
                        .getCachedCatalogSnapshot(LiveFilterState(), page = 1, pageSize = 1)
                        ?.items
                        ?.firstOrNull()
                        ?.let { it.thumbnailUrl.ifBlank { it.imageUrl } }
                }
                _rawState.update { state ->
                    val refreshedSuggestions = if (state.selectedTab == HomeTab.LIVE && state.searchInput.isNotBlank()) {
                        computeSearchSuggestions(state.searchInput, selectedTab = HomeTab.LIVE)
                    } else {
                        state.searchSuggestions
                    }
                    state.copy(
                        liveCatalogFacets = facets,
                        liveHighlightCoverUrl = liveCoverUrl ?: state.liveHighlightCoverUrl,
                        searchSuggestions = refreshedSuggestions,
                    )
                }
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
                _rawState.update { state ->
                    val resolved = if (state.selectedTab == HomeTab.DOUBLE && state.searchInput.isNotBlank()) {
                        doubleWallpaperRepository.searchDoubleWallpapers(
                            rawQuery = state.searchInput,
                            mode = state.doubleFilterMode,
                        )
                    } else {
                        when (state.doubleFilterMode) {
                            DoubleFilterMode.POPULAR -> popular
                            DoubleFilterMode.BEST -> best
                        }
                    }
                    state.copy(doubleWallpapers = resolved)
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
                val isDefaultHome = (snapshotState.selectedTab == HomeTab.DISCOVER ||
                    (snapshotState.selectedTab == HomeTab.ARTWORKS && snapshotState.selectedPopularSeriesKey == null)) &&
                    !snapshotState.isLiveTab &&
                    !snapshotState.staticFilter.isChipFilterActive &&
                    snapshotState.activeQuery == WallpaperRepository.HOME_TRENDING_KEY &&
                    snapshotState.currentPage == 1
                if (!isDefaultHome) return@collect
                val activeFilter = snapshotState.filter
                val firstPage = container.staticCatalogRepository
                    .getCachedPageSnapshot(filter = activeFilter, page = 1)
                    .items
                if (firstPage.isEmpty()) return@collect
                _rawState.update { state ->
                    val stillDefaultStaticHome = (state.selectedTab == HomeTab.DISCOVER ||
                        (state.selectedTab == HomeTab.ARTWORKS && state.selectedPopularSeriesKey == null)) &&
                        !state.isLiveTab &&
                        !state.staticFilter.isChipFilterActive &&
                        state.activeQuery == WallpaperRepository.HOME_TRENDING_KEY &&
                        state.currentPage == 1 &&
                        state.filter == activeFilter
                    if (!stillDefaultStaticHome) return@update state
                    val currentItems = (state.feedStatus as? FeedStatus.Success)?.items.orEmpty()
                    if (currentItems.map { it.id } == firstPage.map { it.id }) {
                        return@update state
                    }
                    state.copy(
                        feedStatus = FeedStatus.Success(firstPage),
                        trendingBanners = pickDistinctSeriesBanners(firstPage, limit = 10),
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
                container.staticCatalogRepository.getSeriesWallpapersForDetail(clickedWallpaper)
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

    fun selectWallpaperForSetup(wallpaper: AppWallpaper) {
        _selectedWallpaperForSetup.value = wallpaper
    }

    fun resolveWallpaperForSetup(wallpaperId: String): AppWallpaper? {
        _selectedWallpaperForSetup.value?.takeIf { it.id == wallpaperId }?.let { return it }
        _seriesDetailState.value.items.firstOrNull { it.id == wallpaperId }?.let { return it }
        (_rawState.value.feedStatus as? FeedStatus.Success)?.items?.firstOrNull { it.id == wallpaperId }?.let { return it }
        favorites.value.firstOrNull { it.id == wallpaperId }?.let { return it }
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
                if (cleaned.isEmpty() && currentLiveFilter.isHome && _rawState.value.staticFilter.isHome) {
                    return
                }
                if (cleaned.isNotEmpty() &&
                    currentLiveFilter.query.equals(cleaned, ignoreCase = true) &&
                    currentLiveFilter.selectedCategory == null &&
                    currentLiveFilter.selectedSeries == null &&
                    currentLiveFilter.selectedTags.isEmpty() &&
                    !currentLiveFilter.isColorSearch &&
                    _rawState.value.staticFilter.searchQuery.equals(cleaned, ignoreCase = true)
                ) {
                    return
                }
                searchDebounceJob = viewModelScope.launch {
                    delay(120L)
                    val synced = CrossTabSearchSync.syncFromSearch(
                        rawQuery = trimmedRaw,
                        isColorSearch = false,
                        facetType = if (isTagPrefix && cleaned.isNotEmpty()) FacetType.TAG else null,
                        homeTrendingKey = WallpaperRepository.HOME_TRENDING_KEY,
                    )
                    _rawState.update { state ->
                        if (state.selectedTab != HomeTab.LIVE) return@update state
                        state.copy(
                            liveFilter = synced.liveFilter,
                            staticFilter = synced.staticFilter,
                            isActiveColorSearch = false,
                            activeQuery = synced.activeQueryForLive,
                            scrollToTopSignal = state.scrollToTopSignal + 1,
                        )
                    }
                    loadFeed(forceRefresh = false)
                }
                return
            }

            HomeTab.AI_ART -> {
                if (cleaned.isNotEmpty() && cleaned.length < 2) return
                val debounceMs = if (cleaned.isEmpty()) 150L else 220L
                searchDebounceJob = viewModelScope.launch {
                    delay(debounceMs)
                    val snapshot = _rawState.value
                    if (snapshot.selectedTab != HomeTab.AI_ART) return@launch
                    executeAiArtSearch(rawQuery = cleaned)
                }
                return
            }

            HomeTab.DISCOVER, HomeTab.ARTWORKS, HomeTab.RATING -> {
                if (targetQuery != WallpaperRepository.HOME_TRENDING_KEY && cleaned.length < 2) {
                    return
                }
                val debounceMs = if (targetQuery == WallpaperRepository.HOME_TRENDING_KEY) 180L else 260L
                searchDebounceJob = viewModelScope.launch {
                    delay(debounceMs)
                    val snapshot = _rawState.value
                    if (snapshot.selectedTab != activeTab) return@launch
                    executeStaticTabSearch(
                        rawInput = trimmedRaw,
                        cleaned = cleaned,
                        isTagPrefix = isTagPrefix,
                        expectedTab = activeTab,
                    )
                }
                return
            }

            HomeTab.PARALLAX, HomeTab.MATCHING -> return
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

            HomeTab.DISCOVER, HomeTab.ARTWORKS, HomeTab.RATING -> {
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
                        expectedTab = activeTab,
                    )
                }
                return
            }

            HomeTab.LIVE -> {
                val synced = CrossTabSearchSync.syncFromSearch(
                    rawQuery = raw,
                    isColorSearch = false,
                    facetType = if (isTagPrefix && cleaned.isNotEmpty()) FacetType.TAG else null,
                    homeTrendingKey = WallpaperRepository.HOME_TRENDING_KEY,
                )
                _rawState.update { state ->
                    state.copy(
                        liveFilter = synced.liveFilter,
                        staticFilter = synced.staticFilter,
                        isActiveColorSearch = false,
                        activeQuery = synced.activeQueryForLive,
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

            HomeTab.PARALLAX, HomeTab.MATCHING -> {
                _rawState.update { it.copy(searchSuggestions = emptyList()) }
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

            HomeTab.DISCOVER, HomeTab.ARTWORKS, HomeTab.RATING -> {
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
                        expectedTab = activeTab,
                    )
                }
                return
            }

            HomeTab.LIVE -> {
                val facetType = when (suggestion.type) {
                    SearchSuggestionType.CATEGORY -> FacetType.CATEGORY
                    SearchSuggestionType.SERIES -> FacetType.SERIES
                    SearchSuggestionType.TAG -> FacetType.TAG
                    SearchSuggestionType.TITLE -> null
                }
                val matchedExploreCategory = AnimeCatalog.exploreCategories.firstOrNull {
                    it.title.equals(suggestion.query, ignoreCase = true) ||
                        it.query.equals(suggestion.query, ignoreCase = true)
                }
                val synced = CrossTabSearchSync.syncFromSearch(
                    rawQuery = suggestion.query,
                    isColorSearch = false,
                    facetType = facetType,
                    matchedExploreCategoryTitle = matchedExploreCategory?.title,
                    homeTrendingKey = WallpaperRepository.HOME_TRENDING_KEY,
                )
                _rawState.update { state ->
                    state.copy(
                        liveFilter = synced.liveFilter,
                        staticFilter = synced.staticFilter,
                        isActiveColorSearch = false,
                        activeQuery = synced.activeQueryForLive,
                        searchInput = suggestion.label,
                        searchSuggestions = emptyList(),
                        scrollToTopSignal = state.scrollToTopSignal + 1,
                    )
                }
                loadFeed(forceRefresh = false)
                return
            }

            HomeTab.PARALLAX, HomeTab.MATCHING -> {
                _rawState.update { it.copy(searchSuggestions = emptyList()) }
                return
            }
        }
    }

    private suspend fun executeAiArtSearch(rawQuery: String) {
        val cleaned = rawQuery.trim().removePrefix("#").trim()
        if (cleaned.isEmpty()) {
            _rawState.update { state ->
                if (state.selectedTab != HomeTab.AI_ART) return@update state
                state.copy(
                    activeQuery = WallpaperRepository.HOME_TRENDING_KEY,
                    staticFilter = StaticFilterState(),
                    isActiveColorSearch = false,
                    scrollToTopSignal = state.scrollToTopSignal + 1,
                )
            }
            loadFeed(forceRefresh = false)
            return
        }
        val activeFilter = _rawState.value.filter
        val results = withContext(Dispatchers.Default) {
            container.staticCatalogRepository.searchAiArt(
                rawQuery = cleaned,
                filter = activeFilter,
            )
        }
        _rawState.update { state ->
            if (state.selectedTab != HomeTab.AI_ART) return@update state
            state.copy(
                activeQuery = cleaned,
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
        val synced = CrossTabSearchSync.syncFromSearch(
            rawQuery = rawInput,
            isColorSearch = false,
            facetType = if (isTagPrefix) FacetType.TAG else null,
            homeTrendingKey = WallpaperRepository.HOME_TRENDING_KEY,
        )
        _rankedSearchResults.value = results
        _rawState.update { state ->
            if (state.selectedTab != expectedTab) return@update state
            state.copy(
                staticFilter = synced.staticFilter,
                isActiveColorSearch = false,
                activeQuery = synced.activeQueryForStatic,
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
                    scrollToTopSignal = state.scrollToTopSignal + 1,
                )
            }
            if (!doubleWallpaperRepository.hasItemsInMemory) {
                viewModelScope.launch {
                    doubleWallpaperRepository.loadDoubleWallpapers(forceRefresh = false)
                }
            }
            return
        }

        // Coming-soon placeholder tabs (Parallax, Matching): instant switch, no feed fetch.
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
                    scrollToTopSignal = state.scrollToTopSignal + 1,
                )
            }
            return
        }

        // Instant 0ms RAM switch for AI Art and Rating tabs (precomputed in StaticCatalogRepository).
        if (tab == HomeTab.AI_ART || tab == HomeTab.RATING) {
            val instantPage = if (container.staticCatalogRepository.hasCatalogInMemory) {
                container.staticCatalogRepository.getInstantTabPageSnapshot(
                    tab = tab,
                    filter = _rawState.value.filter,
                )
            } else {
                null
            }
            if (instantPage != null) {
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
                    selectedTab = tab,
                    isLiveTab = false,
                    searchInput = "",
                    searchSuggestions = emptyList(),
                    activeQuery = WallpaperRepository.HOME_TRENDING_KEY,
                    staticFilter = StaticFilterState(),
                    liveFilter = LiveFilterState(),
                    isActiveColorSearch = false,
                    bannerMessage = null,
                    scrollToTopSignal = state.scrollToTopSignal + 1,
                )
            }
            loadFeed(forceRefresh = false)
            return
        }

        val isLive = tab == HomeTab.LIVE
        var handledInstantlyFromRam = false
        _rawState.update { state ->
            val cleanLiveFilter = LiveFilterState()
            val cleanStaticFilter = StaticFilterState()
            val scopeKey = buildStaticTagScopeKey(null, state.filter)
            val cachedVerified = verifiedStaticTagsByScope[scopeKey]?.values?.toList().orEmpty()

            // Instant 0ms RAM Page 1 for Live tab when catalog is already hydrated in memory
            if (isLive && liveWallpaperRepository.hasCatalogInMemory) {
                val liveSnapshot = liveWallpaperRepository.getCachedCatalogSnapshot(
                    filterState = cleanLiveFilter,
                    page = 1,
                    pageSize = com.example.data.repository.LiveWallpaperRepository.DEFAULT_PAGE_SIZE,
                )
                if (liveSnapshot != null) {
                    handledInstantlyFromRam = true
                    return@update state.copy(
                        selectedTab = tab,
                        isLiveTab = true,
                        liveFilter = cleanLiveFilter,
                        staticFilter = cleanStaticFilter,
                        isActiveColorSearch = false,
                        activeQuery = WallpaperRepository.HOME_TRENDING_KEY,
                        searchInput = "",
                        searchSuggestions = emptyList(),
                        feedStatus = FeedStatus.Success(liveSnapshot.items),
                        liveTotalCount = liveSnapshot.totalCount,
                        currentPage = 1,
                        hasMore = liveSnapshot.hasMore,
                        isRefreshing = false,
                        isLoadingMore = false,
                        bannerMessage = null,
                        scrollToTopSignal = state.scrollToTopSignal + 1,
                    )
                }
            }

            // Instant 0ms RAM Page 1 for Discover / Artworks when static catalog is in memory
            if (!isLive && container.staticCatalogRepository.hasCatalogInMemory) {
                val instantStaticPage = container.staticCatalogRepository.getInstantTabPageSnapshot(
                    tab = tab,
                    filter = state.filter,
                    selectedSeriesKey = if (tab == HomeTab.ARTWORKS) state.selectedPopularSeriesKey else null,
                )
                if (instantStaticPage != null) {
                    handledInstantlyFromRam = true
                    return@update state.copy(
                        selectedTab = tab,
                        isLiveTab = false,
                        liveFilter = cleanLiveFilter,
                        staticFilter = cleanStaticFilter,
                        isActiveColorSearch = false,
                        verifiedStaticTags = cachedVerified,
                        activeQuery = WallpaperRepository.HOME_TRENDING_KEY,
                        searchInput = "",
                        searchSuggestions = emptyList(),
                        feedStatus = FeedStatus.Success(instantStaticPage.items),
                        currentPage = 1,
                        hasMore = 1 < instantStaticPage.pageCount,
                        isRefreshing = false,
                        isLoadingMore = false,
                        bannerMessage = null,
                        scrollToTopSignal = state.scrollToTopSignal + 1,
                    )
                }
            }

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
                bannerMessage = null,
                scrollToTopSignal = state.scrollToTopSignal + 1,
            )
        }
        if (handledInstantlyFromRam) {
            feedJob?.cancel()
            loadMoreJob?.cancel()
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
            HomeTab.DOUBLE -> doubleWallpaperRepository.getSearchSuggestions(rawInput, limit = 8)
            HomeTab.LIVE -> liveWallpaperRepository.getSearchSuggestions(rawInput, limit = 8)
            HomeTab.AI_ART -> container.staticCatalogRepository.getAiArtSearchSuggestions(rawInput, limit = 8)
            HomeTab.DISCOVER, HomeTab.ARTWORKS, HomeTab.RATING ->
                container.staticCatalogRepository.getSearchSuggestions(rawInput, limit = 8)
            HomeTab.PARALLAX, HomeTab.MATCHING -> emptyList()
        }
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
        if (current.selectedTab == HomeTab.DOUBLE || current.selectedTab.isComingSoonPlaceholder) return
        if (current.isLoadingMore || !current.hasMore || current.feedStatus !is FeedStatus.Success) return
        val nextPage = current.currentPage + 1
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
                            state.selectedPopularSeriesKey != expectedPopularSeriesKey ||
                            state.filter != expectedFilter
                        ) {
                            return@update state.copy(isLoadingMore = false)
                        }
                        val existing = (state.feedStatus as? FeedStatus.Success)?.items.orEmpty()
                        val merged = (existing + pageResult.items).distinctBy { it.id }
                        val addedNewItems = merged.size > existing.size
                        state.copy(
                            feedStatus = if (merged.isNotEmpty()) FeedStatus.Success(merged) else state.feedStatus,
                            currentPage = if (addedNewItems) nextPage else state.currentPage,
                            hasMore = (nextPage < pageResult.pageCount) && addedNewItems,
                            isLoadingMore = false,
                        )
                    }
                    return@launch
                }

                if (expectedTab == HomeTab.AI_ART || expectedTab == HomeTab.RATING) {
                    val pageResult = if (expectedTab == HomeTab.AI_ART) {
                        container.staticCatalogRepository.getAiArtPage(
                            filter = expectedFilter,
                            page = nextPage,
                            forceRefresh = false,
                        )
                    } else {
                        container.staticCatalogRepository.getRatingPage(
                            filter = expectedFilter,
                            page = nextPage,
                            forceRefresh = false,
                        )
                    }
                    _rawState.update { state ->
                        if (state.selectedTab != expectedTab || state.filter != expectedFilter) {
                            return@update state.copy(isLoadingMore = false)
                        }
                        val existing = (state.feedStatus as? FeedStatus.Success)?.items.orEmpty()
                        val merged = (existing + pageResult.items).distinctBy { it.id }
                        val addedNewItems = merged.size > existing.size
                        state.copy(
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
                _rawState.update { state ->
                    if (state.selectedTab != expectedTab ||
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
                    val existing = (state.feedStatus as? FeedStatus.Success)?.items.orEmpty()
                    val merged = (existing + result.wallpapers).distinctBy { it.id }
                    val addedNewItems = merged.size > existing.size
                    val updatedBanners = if (!expectedIsLive &&
                        expectedQuery == WallpaperRepository.HOME_TRENDING_KEY &&
                        merged.isNotEmpty()
                    ) {
                        pickDistinctSeriesBanners(merged, limit = 10)
                    } else {
                        state.trendingBanners
                    }
                    state.copy(
                        feedStatus = if (merged.isNotEmpty()) FeedStatus.Success(merged) else state.feedStatus,
                        trendingBanners = updatedBanners,
                        currentPage = if (addedNewItems) nextPage else state.currentPage,
                        hasMore = result.hasMore && addedNewItems,
                        isLoadingMore = false,
                        bannerMessage = result.warningMessage ?: if (addedNewItems) null else state.bannerMessage,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _rawState.update {
                    it.copy(
                        isLoadingMore = false,
                        bannerMessage = e.message ?: "Unable to load more wallpapers.",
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

        val matchedExploreCategory = AnimeCatalog.exploreCategories.firstOrNull {
            it.title.equals(targetQuery, ignoreCase = true) || it.query.equals(targetQuery, ignoreCase = true)
        }
        val synced = CrossTabSearchSync.syncFromSearch(
            rawQuery = raw,
            isColorSearch = isColorSearch,
            facetType = facetType,
            matchedExploreCategoryTitle = matchedExploreCategory?.title,
            homeTrendingKey = WallpaperRepository.HOME_TRENDING_KEY,
        )

        val currentIsLive = _rawState.value.isLiveTab
        val isExploreDomain = matchedExploreCategory != null
        val resolvedIsLive = when {
            preferLive != null -> preferLive
            (isColorSearch || isExploreDomain) && currentIsLive -> {
                // Keep Live tab if R2 JSON has matching wallpapers for this color/domain; otherwise switch to 4K Artworks so user sees rich results immediately.
                val liveMatches = liveWallpaperRepository.getCachedCatalogSnapshot(synced.liveFilter)?.items.orEmpty()
                liveMatches.isNotEmpty()
            }
            else -> currentIsLive
        }

        val displaySearchInput = when {
            targetQuery == WallpaperRepository.HOME_TRENDING_KEY -> ""
            !resolvedIsLive && synced.staticFilter.isChipFilterActive -> ""
            else -> synced.searchInput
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

    fun getUnifiedSearchSuggestions(rawInput: String): List<LiveSearchSuggestion> {
        val cleaned = rawInput.trim().removePrefix("#").trim()
        if (cleaned.isEmpty()) return emptyList()

        val merged = LinkedHashMap<String, LiveSearchSuggestion>()
        liveWallpaperRepository.getSearchSuggestions(rawInput, limit = 6).forEach { suggestion ->
            merged.putIfAbsent("${suggestion.type.name}:${suggestion.query.lowercase()}", suggestion)
        }
        container.staticCatalogRepository.getSearchSuggestions(rawInput, limit = 8).forEach { suggestion ->
            if (merged.size < 10) {
                merged.putIfAbsent("${suggestion.type.name}:${suggestion.query.lowercase()}", suggestion)
            }
        }
        return merged.values.take(10)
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
        searchReshuffleJob?.cancel()
        searchReshuffleJob = viewModelScope.launch(Dispatchers.Default) {
            reshuffleSearchCategoryCovers()
        }
        warmSearchCategoryCoverPools()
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
            // Dedicated upcoming collection tabs (Double, Parallax, Matching):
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
                            feedStatus = FeedStatus.Error(e.message ?: "Unable to load series wallpapers."),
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

            // Dedicated AI Art & Rating static catalog tabs:
            if (activeTab == HomeTab.AI_ART || activeTab == HomeTab.RATING) {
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
                    if (activeTab == HomeTab.AI_ART) {
                        container.staticCatalogRepository.getAiArtPage(
                            filter = current.filter,
                            page = 1,
                            forceRefresh = forceRefresh,
                        )
                    } else {
                        container.staticCatalogRepository.getRatingPage(
                            filter = current.filter,
                            page = 1,
                            forceRefresh = forceRefresh,
                        )
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    _rawState.update { state ->
                        if (state.selectedTab != activeTab) return@update state
                        state.copy(
                            feedStatus = FeedStatus.Error(e.message ?: "Unable to load ${activeTab.label} wallpapers."),
                            isRefreshing = false,
                            isLoadingMore = false,
                            hasMore = false,
                        )
                    }
                    return@launch
                }
                _rawState.update { state ->
                    if (state.selectedTab != activeTab) return@update state
                    state.copy(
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
                        state.copy(
                            feedStatus = FeedStatus.Success(localSnapshot),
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
                runCatching {
                    Log.e(
                        "LIVE_DEBUG",
                        "loadFeed unexpected error (isLive=${current.isLiveTab}, query=${current.activeQuery}): ${e.message}",
                        e,
                    )
                }
                com.example.data.repository.WallpaperFetchResult(
                    wallpapers = emptyList(),
                    isFromCache = false,
                    hasMore = false,
                    warningMessage = "Unexpected error loading feed (${e.javaClass.simpleName}: ${e.localizedMessage ?: "unknown"}).",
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

            _rawState.update { state ->
                val status = if (resolvedItems.isNotEmpty()) {
                    FeedStatus.Success(resolvedItems)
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
                    FeedStatus.Error(result.warningMessage ?: emptyReason)
                }
                val banners = if (!current.isLiveTab && resolvedItems.isNotEmpty() &&
                    (state.trendingBanners.isEmpty() || current.activeQuery == WallpaperRepository.HOME_TRENDING_KEY)
                ) {
                    pickDistinctSeriesBanners(resolvedItems, limit = 10)
                } else {
                    state.trendingBanners
                }
                state.copy(
                    feedStatus = status,
                    liveTotalCount = if (current.isLiveTab) (result.totalCount ?: resolvedItems.size) else null,
                    trendingBanners = banners,
                    bannerMessage = if (resolvedItems.isNotEmpty()) result.warningMessage else null,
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
        val gridHorizontalPaddingPx = (44f * density).toInt()
        val cardWidthPx = ((metrics.widthPixels - gridHorizontalPaddingPx) / 2).coerceIn(480, 960)
        val cardHeightPx = (cardWidthPx / 0.66f).toInt().coerceIn(640, 1440)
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

    fun setStaticWallpaper(
        wallpaper: AppWallpaper,
        target: WallpaperTarget,
        scaleMode: com.example.domain.model.WallpaperScaleMode = com.example.domain.model.WallpaperScaleMode.CENTER_CROP,
        filter: WallpaperColorFilter = WallpaperColorFilter.ORIGINAL,
        brightness: Float = 1.0f,
    ) {
        if (_rawState.value.isProcessingAction) return
        val matrixValues = if (isIdentityWallpaperColorTransform(filter, brightness)) {
            null
        } else {
            buildWallpaperColorMatrix(filter, brightness)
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
                        UiEvent.ShowMessage(err.message ?: "Could not apply wallpaper. Please try again."),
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
                        UiEvent.ShowMessage(err.message ?: "Could not save wallpaper to Gallery."),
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
        val activeItems = if (currentQuery.isNotBlank() && _rawState.value.selectedTab == HomeTab.DOUBLE) {
            doubleWallpaperRepository.searchDoubleWallpapers(
                rawQuery = currentQuery,
                mode = mode,
            )
        } else {
            doubleWallpaperRepository.getItemsForMode(mode)
        }
        _rawState.update { state ->
            state.copy(
                doubleFilterMode = mode,
                doubleWallpapers = activeItems,
                scrollToTopSignal = state.scrollToTopSignal + 1,
            )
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

    fun applyDoubleWallpaper(item: DoubleWallpaperItem) {
        if (_rawState.value.isProcessingAction) return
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
                        UiEvent.ShowMessage(err.localizedMessage ?: "Failed to apply double wallpaper."),
                    )
                },
            )
        }
    }

    fun downloadDoubleWallpaperPair(item: DoubleWallpaperItem) {
        if (_rawState.value.isProcessingAction) return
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
                        UiEvent.ShowMessage(err.localizedMessage ?: "Failed to save double wallpaper pair."),
                    )
                },
            )
        }
    }

    fun applyLiveWallpaper(
        wallpaper: AppWallpaper,
        target: WallpaperTarget = WallpaperTarget.BOTH,
    ) {
        val videoUrl = wallpaper.videoUrl ?: return
        if (_rawState.value.isProcessingAction) return

        val alreadyDownloaded = liveWallpaperRepository.isDownloaded(wallpaper.id)
        _rawState.update {
            it.copy(
                isProcessingAction = true,
                liveDownloadProgress = if (alreadyDownloaded) 100 else 0,
                processingLabel = if (alreadyDownloaded) {
                    "Ready from offline storage (100%)…"
                } else {
                    "Preparing Live Wallpaper…"
                },
            )
        }

        viewModelScope.launch {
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
                    MediaDownloadManager.setActiveLiveVideoFile(
                        context = getApplication(),
                        file = downloadedFile,
                    )
                    settingsStore.setActiveLiveWallpaper(downloadedFile.absolutePath, wallpaper.title)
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
                        UiEvent.ShowMessage(err.localizedMessage ?: "Failed to download live wallpaper."),
                    )
                },
            )
        }
    }

    fun clearDownloadedLiveVideos() {
        viewModelScope.launch {
            val activePath = settings.value.activeLiveWallpaperPath
                ?: MediaDownloadManager.getActiveLiveVideoFile(getApplication()).absolutePath
            val deletedCount = withContext(Dispatchers.IO) {
                liveWallpaperRepository.clearDownloadedVideos(keepFilePath = activePath)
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

    fun onLiveWallpaperAppliedSuccess(target: WallpaperTarget = WallpaperTarget.BOTH) {
        viewModelScope.launch {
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
