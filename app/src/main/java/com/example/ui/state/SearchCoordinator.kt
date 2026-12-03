package com.example.ui.state

import android.app.Application
import com.example.core.util.UserFacingErrorMapper
import com.example.data.local.SettingsDataStore
import com.example.data.repository.AiWallpaperRepository
import com.example.data.repository.ColorBucketMask
import com.example.data.repository.DoubleWallpaperRepository
import com.example.data.repository.LiveWallpaperRepository
import com.example.data.repository.MatchingWallpaperRepository
import com.example.data.repository.RatingWallpaperRepository
import com.example.data.repository.SpatialWallpaperRepository
import com.example.data.repository.StaticCatalogRepository
import com.example.data.repository.WallpaperRepository
import com.example.domain.model.AnimeCatalog
import com.example.domain.model.AppWallpaper
import com.example.domain.model.CategoryCoverCandidate
import com.example.domain.model.CrossTabSearchSync
import com.example.domain.model.FacetType
import com.example.domain.model.HomeTab
import com.example.domain.model.LiveFilterState
import com.example.domain.model.LiveSearchSuggestion
import com.example.domain.model.SearchSuggestionType
import com.example.domain.model.StaticFilterState
import com.example.domain.model.WallpaperFilter
import com.example.ui.screens.SearchFilterState
import com.example.ui.screens.isDoubleFavorite
import com.example.ui.screens.isExcludedSearchKeyword
import com.example.ui.screens.isMatchingFavorite
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap
import kotlin.random.Random

/**
 * Coordinates unified SearchScreen execution, per-tab Home search & suggestions,
 * recent search persistence, and SearchScreen Trending Category cover rotation/warmup.
 */
@OptIn(FlowPreview::class)
internal class SearchCoordinator(
    private val app: Application,
    private val scope: CoroutineScope,
    private val rawState: MutableStateFlow<HomeUiState>,
    private val repository: WallpaperRepository,
    private val staticCatalogRepository: StaticCatalogRepository,
    private val liveWallpaperRepository: LiveWallpaperRepository,
    private val doubleWallpaperRepository: DoubleWallpaperRepository,
    private val matchingWallpaperRepository: MatchingWallpaperRepository,
    private val spatialWallpaperRepository: SpatialWallpaperRepository,
    private val ratingWallpaperRepository: RatingWallpaperRepository,
    private val aiWallpaperRepository: AiWallpaperRepository,
    private val settingsStore: SettingsDataStore,
    private val loadFeed: (Boolean) -> Unit,
) {
    private var searchDebounceJob: Job? = null
    private var searchSuggestionJob: Job? = null
    private var searchCoverWarmupJob: Job? = null
    private var searchReshuffleJob: Job? = null
    private var lastSearchReshuffleAtMs = 0L
    private val categoryStaticPools = ConcurrentHashMap<String, List<String>>()

    private val _searchCategoryCovers = MutableStateFlow<Map<String, CategoryCoverCandidate>>(emptyMap())
    val searchCategoryCovers: StateFlow<Map<String, CategoryCoverCandidate>> = _searchCategoryCovers.asStateFlow()

    private val _searchDoubleBannerPreviewUrl = MutableStateFlow<String?>(null)
    val searchDoubleBannerPreviewUrl: StateFlow<String?> = _searchDoubleBannerPreviewUrl.asStateFlow()

    private val _rankedSearchResults = MutableStateFlow<List<AppWallpaper>>(emptyList())
    val rankedSearchResults: StateFlow<List<AppWallpaper>> = _rankedSearchResults.asStateFlow()

    val recentSearches: StateFlow<List<String>> = settingsStore.settingsFlow
        .map { it.recentSearches }
        .distinctUntilChanged()
        .stateIn(scope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val searchQueryFlow = MutableStateFlow("")

    init {
        scope.launch {
            searchQueryFlow
                .debounce(250L)
                .distinctUntilChanged()
                .collectLatest { query ->
                    val state = rawState.value
                    if (!state.isLiveTab) {
                        val results = staticCatalogRepository.searchRanked(
                            rawQuery = query,
                            categoryFilter = state.staticFilter.selectedCategory,
                            isColorSearch = state.isActiveColorSearch,
                            filter = state.filter,
                        )
                        _rankedSearchResults.value = results
                        if (query.isNotBlank()) {
                            rawState.update { current ->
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
    }

    fun cancelActiveSearchJobs() {
        searchDebounceJob?.cancel()
        searchSuggestionJob?.cancel()
    }

    fun cancelDebounceOnly() {
        searchDebounceJob?.cancel()
    }

    fun cancelCoverWarmupJob() {
        searchCoverWarmupJob?.cancel()
    }

    fun onStaticSearchQueryChanged(query: String) {
        rawState.update { it.copy(searchInput = query) }
        searchQueryFlow.value = query
    }

    fun onSearchInputChange(value: String) {
        val activeTab = rawState.value.selectedTab
        val trimmedRaw = value.trim()
        searchSuggestionJob?.cancel()
        if (trimmedRaw.isEmpty()) {
            rawState.update {
                it.copy(
                    searchInput = value,
                    searchSuggestions = emptyList(),
                )
            }
        } else {
            rawState.update {
                it.copy(searchInput = value)
            }
            searchSuggestionJob = scope.launch(Dispatchers.Default) {
                delay(80L)
                val snapshot = rawState.value
                if (snapshot.searchInput != value) return@launch
                val suggestions = computeSearchSuggestions(value, selectedTab = snapshot.selectedTab)
                rawState.update { state ->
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
        searchDebounceJob?.cancel()

        when (activeTab) {
            HomeTab.DOUBLE -> {
                searchDebounceJob = scope.launch {
                    delay(120L)
                    val snapshot = rawState.value
                    if (snapshot.selectedTab != HomeTab.DOUBLE) return@launch
                    val filtered = withContext(Dispatchers.Default) {
                        doubleWallpaperRepository.searchDoubleWallpapers(
                            rawQuery = cleaned,
                            mode = snapshot.doubleFilterMode,
                            titleOnly = true,
                        )
                    }
                    rawState.update { state ->
                        if (state.selectedTab != HomeTab.DOUBLE) return@update state
                        state.copy(
                            doubleWallpapers = filtered,
                            scrollToTopSignal = state.scrollToTopSignal + 1,
                        )
                    }
                }
            }

            HomeTab.LIVE -> {
                val currentLiveFilter = rawState.value.liveFilter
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
                searchDebounceJob = scope.launch {
                    delay(120L)
                    val nextLiveFilter = when {
                        cleaned.isEmpty() -> LiveFilterState()
                        isTagPrefix -> LiveFilterState(selectedTags = setOf(cleaned.lowercase()))
                        else -> LiveFilterState(query = cleaned)
                    }
                    rawState.update { state ->
                        if (state.selectedTab != HomeTab.LIVE) return@update state
                        state.copy(
                            liveFilter = nextLiveFilter,
                            isActiveColorSearch = false,
                            activeQuery = cleaned.ifEmpty { WallpaperRepository.HOME_TRENDING_KEY },
                            scrollToTopSignal = state.scrollToTopSignal + 1,
                        )
                    }
                    loadFeed(false)
                }
            }

            HomeTab.AI_ART -> {
                searchDebounceJob = scope.launch {
                    delay(120L)
                    val snapshot = rawState.value
                    if (snapshot.selectedTab != HomeTab.AI_ART) return@launch
                    executeAiArtSearch(rawQuery = cleaned)
                }
            }

            HomeTab.RATING -> {
                searchDebounceJob = scope.launch {
                    delay(120L)
                    val snapshot = rawState.value
                    if (snapshot.selectedTab != HomeTab.RATING) return@launch
                    val filtered = withContext(Dispatchers.Default) {
                        ratingWallpaperRepository.searchRatingWallpapers(cleaned)
                    }
                    rawState.update { state ->
                        if (state.selectedTab != HomeTab.RATING) return@update state
                        state.copy(
                            ratingItems = filtered,
                            scrollToTopSignal = state.scrollToTopSignal + 1,
                        )
                    }
                }
            }

            HomeTab.DISCOVER -> {
                searchDebounceJob = scope.launch {
                    delay(120L)
                    val snapshot = rawState.value
                    if (snapshot.selectedTab != HomeTab.DISCOVER) return@launch
                    executeDiscoverTabSearch(
                        cleaned = cleaned,
                        isTagPrefix = isTagPrefix,
                    )
                }
            }

            HomeTab.ARTWORKS -> {
                searchDebounceJob = scope.launch {
                    delay(120L)
                    val snapshot = rawState.value
                    if (snapshot.selectedTab != HomeTab.ARTWORKS) return@launch
                    executeStaticTabSearch(
                        cleaned = cleaned,
                        isTagPrefix = isTagPrefix,
                        expectedTab = HomeTab.ARTWORKS,
                    )
                }
            }

            HomeTab.MATCHING -> {
                searchDebounceJob = scope.launch {
                    delay(120L)
                    val snapshot = rawState.value
                    if (snapshot.selectedTab != HomeTab.MATCHING) return@launch
                    val filtered = withContext(Dispatchers.Default) {
                        matchingWallpaperRepository.searchMatchingWallpapers(
                            rawQuery = cleaned,
                            filterTab = snapshot.matchingFilterTab,
                        )
                    }
                    rawState.update { state ->
                        if (state.selectedTab != HomeTab.MATCHING) return@update state
                        state.copy(
                            matchingWallpapers = filtered,
                            scrollToTopSignal = state.scrollToTopSignal + 1,
                        )
                    }
                }
            }

            HomeTab.SPATIAL_3D -> {
                searchDebounceJob = scope.launch {
                    delay(120L)
                    val snapshot = rawState.value
                    if (snapshot.selectedTab != HomeTab.SPATIAL_3D) return@launch
                    val filtered = withContext(Dispatchers.Default) {
                        spatialWallpaperRepository.searchSpatialWallpapers(cleaned)
                    }
                    rawState.update { state ->
                        if (state.selectedTab != HomeTab.SPATIAL_3D) return@update state
                        state.copy(
                            spatialWallpapers = filtered,
                            scrollToTopSignal = state.scrollToTopSignal + 1,
                        )
                    }
                }
            }
        }
    }

    fun submitSearch(queryOverride: String? = null) {
        cancelActiveSearchJobs()
        val currentState = rawState.value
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
                rawState.update { state ->
                    state.copy(
                        searchInput = updatedInput,
                        searchSuggestions = emptyList(),
                    )
                }
                scope.launch {
                    val filtered = withContext(Dispatchers.Default) {
                        doubleWallpaperRepository.searchDoubleWallpapers(
                            rawQuery = cleaned,
                            mode = rawState.value.doubleFilterMode,
                            titleOnly = true,
                        )
                    }
                    rawState.update { state ->
                        if (state.selectedTab != HomeTab.DOUBLE) return@update state
                        state.copy(
                            doubleWallpapers = filtered,
                            scrollToTopSignal = state.scrollToTopSignal + 1,
                        )
                    }
                }
            }

            HomeTab.AI_ART -> {
                val updatedInput = when {
                    cleaned.isEmpty() -> ""
                    queryOverride != null -> raw
                    else -> currentState.searchInput
                }
                rawState.update { state ->
                    state.copy(
                        searchInput = updatedInput,
                        searchSuggestions = emptyList(),
                    )
                }
                scope.launch {
                    executeAiArtSearch(rawQuery = cleaned)
                }
            }

            HomeTab.RATING -> {
                val updatedInput = when {
                    cleaned.isEmpty() -> ""
                    queryOverride != null -> raw
                    else -> currentState.searchInput
                }
                rawState.update { state ->
                    state.copy(
                        searchInput = updatedInput,
                        searchSuggestions = emptyList(),
                    )
                }
                scope.launch {
                    val filtered = withContext(Dispatchers.Default) {
                        ratingWallpaperRepository.searchRatingWallpapers(cleaned)
                    }
                    rawState.update { state ->
                        if (state.selectedTab != HomeTab.RATING) return@update state
                        state.copy(
                            ratingItems = filtered,
                            scrollToTopSignal = state.scrollToTopSignal + 1,
                        )
                    }
                }
            }

            HomeTab.DISCOVER -> {
                val updatedInput = when {
                    cleaned.isEmpty() -> ""
                    queryOverride != null -> raw
                    else -> currentState.searchInput
                }
                rawState.update { state ->
                    state.copy(
                        searchInput = updatedInput,
                        searchSuggestions = emptyList(),
                    )
                }
                scope.launch {
                    executeDiscoverTabSearch(
                        cleaned = cleaned,
                        isTagPrefix = isTagPrefix,
                    )
                }
            }

            HomeTab.ARTWORKS -> {
                val updatedInput = when {
                    cleaned.isEmpty() -> ""
                    queryOverride != null -> raw
                    else -> currentState.searchInput
                }
                rawState.update { state ->
                    state.copy(
                        searchInput = updatedInput,
                        searchSuggestions = emptyList(),
                    )
                }
                scope.launch {
                    executeStaticTabSearch(
                        cleaned = cleaned,
                        isTagPrefix = isTagPrefix,
                        expectedTab = HomeTab.ARTWORKS,
                    )
                }
            }

            HomeTab.LIVE -> {
                val nextLiveFilter = when {
                    cleaned.isEmpty() -> LiveFilterState()
                    isTagPrefix -> LiveFilterState(selectedTags = setOf(cleaned.lowercase()))
                    else -> LiveFilterState(query = cleaned)
                }
                rawState.update { state ->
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
                loadFeed(false)
            }

            HomeTab.MATCHING -> {
                val updatedInput = when {
                    cleaned.isEmpty() -> ""
                    queryOverride != null -> raw
                    else -> currentState.searchInput
                }
                rawState.update { state ->
                    state.copy(
                        searchInput = updatedInput,
                        searchSuggestions = emptyList(),
                    )
                }
                scope.launch {
                    val filtered = withContext(Dispatchers.Default) {
                        matchingWallpaperRepository.searchMatchingWallpapers(
                            rawQuery = cleaned,
                            filterTab = rawState.value.matchingFilterTab,
                        )
                    }
                    rawState.update { state ->
                        if (state.selectedTab != HomeTab.MATCHING) return@update state
                        state.copy(
                            matchingWallpapers = filtered,
                            scrollToTopSignal = state.scrollToTopSignal + 1,
                        )
                    }
                }
            }

            HomeTab.SPATIAL_3D -> {
                val updatedInput = when {
                    cleaned.isEmpty() -> ""
                    queryOverride != null -> raw
                    else -> currentState.searchInput
                }
                rawState.update { state ->
                    state.copy(
                        searchInput = updatedInput,
                        searchSuggestions = emptyList(),
                    )
                }
                scope.launch {
                    val filtered = withContext(Dispatchers.Default) {
                        spatialWallpaperRepository.searchSpatialWallpapers(cleaned)
                    }
                    rawState.update { state ->
                        if (state.selectedTab != HomeTab.SPATIAL_3D) return@update state
                        state.copy(
                            spatialWallpapers = filtered,
                            scrollToTopSignal = state.scrollToTopSignal + 1,
                        )
                    }
                }
            }
        }
    }

    fun selectSearchSuggestion(suggestion: LiveSearchSuggestion) {
        cancelActiveSearchJobs()
        val activeTab = rawState.value.selectedTab

        when (activeTab) {
            HomeTab.DOUBLE -> {
                rawState.update { state ->
                    state.copy(
                        searchInput = suggestion.label,
                        searchSuggestions = emptyList(),
                    )
                }
                scope.launch {
                    val filtered = withContext(Dispatchers.Default) {
                        doubleWallpaperRepository.searchDoubleWallpapers(
                            rawQuery = suggestion.query,
                            mode = rawState.value.doubleFilterMode,
                            titleOnly = true,
                        )
                    }
                    rawState.update { state ->
                        if (state.selectedTab != HomeTab.DOUBLE) return@update state
                        state.copy(
                            doubleWallpapers = filtered,
                            scrollToTopSignal = state.scrollToTopSignal + 1,
                        )
                    }
                }
            }

            HomeTab.AI_ART -> {
                rawState.update { state ->
                    state.copy(
                        searchInput = suggestion.label,
                        searchSuggestions = emptyList(),
                    )
                }
                scope.launch {
                    executeAiArtSearch(rawQuery = suggestion.query)
                }
            }

            HomeTab.RATING -> {
                rawState.update { state ->
                    state.copy(
                        searchInput = suggestion.label,
                        searchSuggestions = emptyList(),
                    )
                }
                scope.launch {
                    val filtered = withContext(Dispatchers.Default) {
                        ratingWallpaperRepository.searchRatingWallpapers(suggestion.query)
                    }
                    rawState.update { state ->
                        if (state.selectedTab != HomeTab.RATING) return@update state
                        state.copy(
                            ratingItems = filtered,
                            scrollToTopSignal = state.scrollToTopSignal + 1,
                        )
                    }
                }
            }

            HomeTab.DISCOVER -> {
                rawState.update { state ->
                    state.copy(
                        searchInput = suggestion.label,
                        searchSuggestions = emptyList(),
                    )
                }
                scope.launch {
                    executeDiscoverTabSearch(
                        cleaned = suggestion.query.trim().removePrefix("#").trim(),
                        isTagPrefix = suggestion.type == SearchSuggestionType.TAG,
                    )
                }
            }

            HomeTab.ARTWORKS -> {
                rawState.update { state ->
                    state.copy(
                        searchInput = suggestion.label,
                        searchSuggestions = emptyList(),
                    )
                }
                scope.launch {
                    executeStaticTabSearch(
                        cleaned = suggestion.query.trim().removePrefix("#").trim(),
                        isTagPrefix = suggestion.type == SearchSuggestionType.TAG,
                        expectedTab = HomeTab.ARTWORKS,
                    )
                }
            }

            HomeTab.LIVE -> {
                val cleanSuggestion = suggestion.query.trim().removePrefix("#").trim()
                val nextLiveFilter = when (suggestion.type) {
                    SearchSuggestionType.CATEGORY -> LiveFilterState(selectedCategory = cleanSuggestion)
                    SearchSuggestionType.SERIES -> LiveFilterState(selectedSeries = cleanSuggestion)
                    SearchSuggestionType.TAG -> LiveFilterState(selectedTags = setOf(cleanSuggestion.lowercase()))
                    SearchSuggestionType.TITLE -> LiveFilterState(query = cleanSuggestion)
                }
                rawState.update { state ->
                    state.copy(
                        liveFilter = nextLiveFilter,
                        isActiveColorSearch = false,
                        activeQuery = cleanSuggestion.ifEmpty { WallpaperRepository.HOME_TRENDING_KEY },
                        searchInput = suggestion.label,
                        searchSuggestions = emptyList(),
                        scrollToTopSignal = state.scrollToTopSignal + 1,
                    )
                }
                loadFeed(false)
            }

            HomeTab.MATCHING -> {
                rawState.update { state ->
                    state.copy(
                        searchInput = suggestion.label,
                        searchSuggestions = emptyList(),
                    )
                }
                scope.launch {
                    val filtered = withContext(Dispatchers.Default) {
                        matchingWallpaperRepository.searchMatchingWallpapers(
                            rawQuery = suggestion.query,
                            filterTab = rawState.value.matchingFilterTab,
                        )
                    }
                    rawState.update { state ->
                        if (state.selectedTab != HomeTab.MATCHING) return@update state
                        state.copy(
                            matchingWallpapers = filtered,
                            scrollToTopSignal = state.scrollToTopSignal + 1,
                        )
                    }
                }
            }

            HomeTab.SPATIAL_3D -> {
                rawState.update { state ->
                    state.copy(
                        searchInput = suggestion.label,
                        searchSuggestions = emptyList(),
                    )
                }
                scope.launch {
                    val filtered = withContext(Dispatchers.Default) {
                        spatialWallpaperRepository.searchSpatialWallpapers(suggestion.query)
                    }
                    rawState.update { state ->
                        if (state.selectedTab != HomeTab.SPATIAL_3D) return@update state
                        state.copy(
                            spatialWallpapers = filtered,
                            scrollToTopSignal = state.scrollToTopSignal + 1,
                        )
                    }
                }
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
            rawState.update { state ->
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
        rawState.update { state ->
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
        cleaned: String,
        isTagPrefix: Boolean,
    ) {
        if (cleaned.isEmpty()) {
            rawState.update { state ->
                if (state.selectedTab != HomeTab.DISCOVER) return@update state
                state.copy(
                    staticFilter = StaticFilterState(),
                    isActiveColorSearch = false,
                    activeQuery = WallpaperRepository.HOME_TRENDING_KEY,
                    scrollToTopSignal = state.scrollToTopSignal + 1,
                )
            }
            loadFeed(false)
            return
        }
        val snapshot = rawState.value
        val results = withContext(Dispatchers.Default) {
            val staticResults = staticCatalogRepository.searchRanked(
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
        rawState.update { state ->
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
        cleaned: String,
        isTagPrefix: Boolean,
        expectedTab: HomeTab,
    ) {
        if (cleaned.isEmpty()) {
            rawState.update { state ->
                if (state.selectedTab != expectedTab) return@update state
                state.copy(
                    staticFilter = StaticFilterState(),
                    isActiveColorSearch = false,
                    activeQuery = WallpaperRepository.HOME_TRENDING_KEY,
                    scrollToTopSignal = state.scrollToTopSignal + 1,
                )
            }
            loadFeed(false)
            return
        }
        val snapshot = rawState.value
        val results = withContext(Dispatchers.Default) {
            staticCatalogRepository.searchRanked(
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
        rawState.update { state ->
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

    fun computeSearchSuggestions(
        rawInput: String,
        selectedTab: HomeTab,
    ): List<LiveSearchSuggestion> {
        val cleaned = rawInput.trim().removePrefix("#").trim()
        if (cleaned.isEmpty()) return emptyList()
        return when (selectedTab) {
            HomeTab.DISCOVER -> computeDiscoverSearchSuggestions(rawInput, limit = 8)
            HomeTab.ARTWORKS -> staticCatalogRepository.getSearchSuggestions(rawInput, limit = 8)
            HomeTab.SPATIAL_3D -> spatialWallpaperRepository.getSearchSuggestions(rawInput, limit = 8)
            HomeTab.LIVE -> liveWallpaperRepository.getSearchSuggestions(rawInput, limit = 8)
            HomeTab.DOUBLE -> doubleWallpaperRepository.getSearchSuggestions(rawInput, limit = 8)
            HomeTab.MATCHING -> matchingWallpaperRepository.getSearchSuggestions(rawInput, limit = 8)
            HomeTab.AI_ART -> aiWallpaperRepository.getSearchSuggestions(rawInput, limit = 8)
            HomeTab.RATING -> ratingWallpaperRepository.getSearchSuggestions(rawInput, limit = 8)
        }
    }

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
        absorb(staticCatalogRepository.getSearchSuggestions(rawInput, limit = limit))
        absorb(liveWallpaperRepository.getSearchSuggestions(rawInput, limit = limit))
        absorb(spatialWallpaperRepository.getSearchSuggestions(rawInput, limit = limit))
        absorb(aiWallpaperRepository.getSearchSuggestions(rawInput, limit = limit))
        return merged.values.toList()
    }

    fun searchFromSearchScreen(
        query: String,
        isColorSearch: Boolean = false,
        preferLive: Boolean? = null,
        facetType: FacetType? = null,
    ) {
        cancelActiveSearchJobs()
        val raw = query.trim()
        val cleaned = raw.removePrefix("#").trim()
        val targetQuery = cleaned.ifEmpty { WallpaperRepository.HOME_TRENDING_KEY }

        scope.launch {
            val currentIsLive = rawState.value.isLiveTab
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

            rawState.update { state ->
                state.copy(
                    selectedTab = if (resolvedIsLive) HomeTab.LIVE else HomeTab.DISCOVER,
                    isLiveTab = resolvedIsLive,
                    selectedPopularSeriesKey = null,
                    liveFilter = synced.liveFilter,
                    staticFilter = synced.staticFilter,
                    isActiveColorSearch = isColorSearch,
                    verifiedStaticTags = if (!resolvedIsLive) emptyList() else state.verifiedStaticTags,
                    activeQuery = if (resolvedIsLive) synced.activeQueryForLive else synced.activeQueryForStatic,
                    searchInput = displaySearchInput,
                    searchSuggestions = emptyList(),
                    scrollToTopSignal = state.scrollToTopSignal + 1,
                )
            }
            loadFeed(false)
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
        addSuggestions(staticCatalogRepository.getSearchSuggestions(rawInput, limit = 6))
        addSuggestions(aiWallpaperRepository.getSearchSuggestions(rawInput, limit = 4))
        addSuggestions(spatialWallpaperRepository.getSearchSuggestions(rawInput, limit = 4))
        return merged.values.take(10)
    }

    fun addRecentSearch(query: String) {
        val clean = query.trim().removePrefix("#").trim()
        if (clean.isEmpty() || isExcludedSearchKeyword(clean)) return
        scope.launch {
            settingsStore.addRecentSearch(clean)
        }
    }

    fun removeRecentSearch(query: String) {
        scope.launch {
            settingsStore.removeRecentSearch(query)
        }
    }

    fun clearRecentSearches() {
        scope.launch {
            settingsStore.clearRecentSearches()
        }
    }

    fun restoreRecentSearches(list: List<String>) {
        scope.launch {
            settingsStore.restoreRecentSearches(list)
        }
    }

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
                return staticCatalogRepository.searchRanked(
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

    fun onSearchScreenEntered() {
        val nowMs = System.currentTimeMillis()
        val hasAllCovers = _searchCategoryCovers.value.size >= AnimeCatalog.exploreCategories.size
        if (!hasAllCovers || (nowMs - lastSearchReshuffleAtMs) > 15_000L) {
            lastSearchReshuffleAtMs = nowMs
            searchReshuffleJob?.cancel()
            searchReshuffleJob = scope.launch(Dispatchers.Default) {
                reshuffleSearchCategoryCovers()
            }
        }
        if (!hasAllCovers) {
            warmSearchCategoryCoverPools()
        }
        scope.launch(Dispatchers.IO) {
            if (!spatialWallpaperRepository.hasItemsInMemory) {
                launch { runCatching { spatialWallpaperRepository.loadSpatialWallpapers(forceRefresh = false) } }
            }
            if (!aiWallpaperRepository.hasItemsInMemory) {
                launch { runCatching { aiWallpaperRepository.getAiWallpapers(forceRefresh = false) } }
            }
            if (_searchDoubleBannerPreviewUrl.value.isNullOrBlank()) {
                launch {
                    val cached = rawState.value.doubleWallpapers.firstOrNull()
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
                rawState.value.trendingBanners.forEach { banner ->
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

    fun fillMissingSearchCategoryCovers() {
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

    fun warmSearchCategoryCoverPools(forceReprobe: Boolean = false) {
        if (!forceReprobe && searchCoverWarmupJob?.isActive == true) return
        val activeFilter = rawState.value.filter
        searchCoverWarmupJob = scope.launch(Dispatchers.IO) {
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
                enqueueCoilImageWarmup(app, newlyHydrated, widthPx = 300, heightPx = 400)
            }
        }
    }

    companion object {
        private const val LIVE_COVER_PROBABILITY = 0.45f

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
    }
}
