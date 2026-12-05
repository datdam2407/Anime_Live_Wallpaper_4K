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
import com.example.domain.model.sanitizeWallpaperDisplayTitle
import com.example.domain.model.toSearchKey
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
    private var activeSearchJob: Job? = null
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
        activeSearchJob?.cancel()
        activeSearchJob = null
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
        val cleaned = sanitizeWallpaperDisplayTitle(trimmedRaw.removePrefix("#").trim())
        activeSearchJob?.cancel()
        activeSearchJob = null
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
        val cleaned = sanitizeWallpaperDisplayTitle(raw.removePrefix("#").trim())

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
                activeSearchJob = scope.launch {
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
                activeSearchJob = scope.launch {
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
                activeSearchJob = scope.launch {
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
                activeSearchJob = scope.launch {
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
                activeSearchJob = scope.launch {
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
                activeSearchJob = scope.launch {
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
                activeSearchJob = scope.launch {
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
        val cleanQuery = sanitizeWallpaperDisplayTitle(suggestion.query).removePrefix("#").trim()
        val displayLabel = if (suggestion.label.trim().startsWith("#")) {
            val stripped = sanitizeWallpaperDisplayTitle(suggestion.label.trim().removePrefix("#"))
            if (stripped.isNotEmpty()) "#$stripped" else suggestion.label.trim()
        } else {
            sanitizeWallpaperDisplayTitle(suggestion.label).ifEmpty { cleanQuery }
        }

        when (activeTab) {
            HomeTab.DOUBLE -> {
                rawState.update { state ->
                    state.copy(
                        searchInput = displayLabel,
                        searchSuggestions = emptyList(),
                    )
                }
                activeSearchJob = scope.launch {
                    val filtered = withContext(Dispatchers.Default) {
                        doubleWallpaperRepository.searchDoubleWallpapers(
                            rawQuery = cleanQuery,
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
                        searchInput = displayLabel,
                        searchSuggestions = emptyList(),
                    )
                }
                activeSearchJob = scope.launch {
                    executeAiArtSearch(rawQuery = cleanQuery)
                }
            }

            HomeTab.RATING -> {
                rawState.update { state ->
                    state.copy(
                        searchInput = displayLabel,
                        searchSuggestions = emptyList(),
                    )
                }
                activeSearchJob = scope.launch {
                    val filtered = withContext(Dispatchers.Default) {
                        ratingWallpaperRepository.searchRatingWallpapers(cleanQuery)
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
                        searchInput = displayLabel,
                        searchSuggestions = emptyList(),
                    )
                }
                activeSearchJob = scope.launch {
                    executeDiscoverTabSearch(
                        cleaned = cleanQuery,
                        isTagPrefix = suggestion.type == SearchSuggestionType.TAG,
                        suggestionType = suggestion.type,
                    )
                }
            }

            HomeTab.ARTWORKS -> {
                rawState.update { state ->
                    state.copy(
                        searchInput = displayLabel,
                        searchSuggestions = emptyList(),
                    )
                }
                activeSearchJob = scope.launch {
                    executeStaticTabSearch(
                        cleaned = cleanQuery,
                        isTagPrefix = suggestion.type == SearchSuggestionType.TAG,
                        expectedTab = HomeTab.ARTWORKS,
                        suggestionType = suggestion.type,
                    )
                }
            }

            HomeTab.LIVE -> {
                val nextLiveFilter = when (suggestion.type) {
                    SearchSuggestionType.CATEGORY -> LiveFilterState(selectedCategory = cleanQuery)
                    SearchSuggestionType.SERIES -> LiveFilterState(selectedSeries = cleanQuery)
                    SearchSuggestionType.TAG -> LiveFilterState(selectedTags = setOf(cleanQuery.lowercase()))
                    SearchSuggestionType.TITLE -> LiveFilterState(query = cleanQuery)
                }
                rawState.update { state ->
                    state.copy(
                        liveFilter = nextLiveFilter,
                        isActiveColorSearch = false,
                        activeQuery = cleanQuery.ifEmpty { WallpaperRepository.HOME_TRENDING_KEY },
                        searchInput = displayLabel,
                        searchSuggestions = emptyList(),
                        scrollToTopSignal = state.scrollToTopSignal + 1,
                    )
                }
                loadFeed(false)
            }

            HomeTab.MATCHING -> {
                rawState.update { state ->
                    state.copy(
                        searchInput = displayLabel,
                        searchSuggestions = emptyList(),
                    )
                }
                activeSearchJob = scope.launch {
                    val filtered = withContext(Dispatchers.Default) {
                        matchingWallpaperRepository.searchMatchingWallpapers(
                            rawQuery = cleanQuery,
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
                        searchInput = displayLabel,
                        searchSuggestions = emptyList(),
                    )
                }
                activeSearchJob = scope.launch {
                    val filtered = withContext(Dispatchers.Default) {
                        spatialWallpaperRepository.searchSpatialWallpapers(cleanQuery)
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
        suggestionType: SearchSuggestionType? = null,
    ) {
        val cleanQuery = sanitizeWallpaperDisplayTitle(cleaned).removePrefix("#").trim()
        if (cleanQuery.isEmpty()) {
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

        // Hydrate any unhydrated Discover repositories (strictly the 4 Discover JSON sources) before searching
        if (!staticCatalogRepository.hasCatalogInMemory ||
            !liveWallpaperRepository.hasCatalogInMemory ||
            !spatialWallpaperRepository.hasItemsInMemory ||
            !aiWallpaperRepository.hasItemsInMemory
        ) {
            withContext(Dispatchers.IO) {
                coroutineScope {
                    if (!staticCatalogRepository.hasCatalogInMemory) {
                        launch { runCatching { staticCatalogRepository.hydrateFromDiskIfNeeded() } }
                    }
                    if (!liveWallpaperRepository.hasCatalogInMemory) {
                        launch { runCatching { liveWallpaperRepository.hydrateFromDiskIfNeeded() } }
                    }
                    if (!spatialWallpaperRepository.hasItemsInMemory) {
                        launch {
                            val hydrated = runCatching {
                                spatialWallpaperRepository.hydrateFromDiskIfNeeded()
                            }.getOrDefault(false)
                            if (!hydrated && !spatialWallpaperRepository.hasItemsInMemory) {
                                runCatching { spatialWallpaperRepository.loadSpatialWallpapers(forceRefresh = false) }
                            }
                        }
                    }
                    if (!aiWallpaperRepository.hasItemsInMemory) {
                        launch {
                            val hydrated = runCatching {
                                aiWallpaperRepository.hydrateFromDiskIfNeeded()
                            }.getOrDefault(false)
                            if (!hydrated && !aiWallpaperRepository.hasItemsInMemory) {
                                runCatching { aiWallpaperRepository.getAiWallpapers(forceRefresh = false) }
                            }
                        }
                    }
                }
            }
        }

        val snapshot = rawState.value
        val results = withContext(Dispatchers.Default) {
            val staticResults = if (suggestionType == SearchSuggestionType.CATEGORY) {
                staticCatalogRepository.searchRanked(
                    rawQuery = "",
                    categoryFilter = cleanQuery,
                    isColorSearch = false,
                    filter = snapshot.filter,
                ).ifEmpty {
                    staticCatalogRepository.searchRanked(
                        rawQuery = cleanQuery,
                        categoryFilter = null,
                        isColorSearch = false,
                        filter = snapshot.filter,
                    )
                }
            } else {
                staticCatalogRepository.searchRanked(
                    rawQuery = cleanQuery,
                    categoryFilter = null,
                    isColorSearch = false,
                    filter = snapshot.filter,
                )
            }
            val liveFilter = buildDiscoverLiveFilter(
                cleanQuery = cleanQuery,
                suggestionType = suggestionType,
                isTagPrefix = isTagPrefix,
            )
            val liveResults = liveWallpaperRepository
                .getCachedCatalogSnapshot(filterState = liveFilter, page = 1, pageSize = 60)
                ?.items
                .orEmpty()
            val spatialResults = spatialWallpaperRepository
                .searchSpatialWallpapers(cleanQuery)
                .map { it.toAppWallpaper() }
            val aiResults = aiWallpaperRepository.searchAiWallpapers(cleanQuery)
            val interleaved = interleaveDiscoverFeed(
                artworks = staticResults,
                liveItems = liveResults,
                spatialItems = spatialResults,
                aiArtItems = aiResults,
                interval = staticResults.size.coerceIn(1, 5),
                pageOffset = 0,
            )
            (interleaved + staticResults + liveResults + spatialResults + aiResults)
                .distinctBy { it.id }
        }
        val nextStaticFilter = when {
            suggestionType == SearchSuggestionType.CATEGORY -> StaticFilterState(selectedCategory = cleanQuery)
            isTagPrefix || suggestionType == SearchSuggestionType.TAG -> StaticFilterState(selectedTag = cleanQuery)
            else -> StaticFilterState(searchQuery = cleanQuery)
        }
        _rankedSearchResults.value = results
        rawState.update { state ->
            if (state.selectedTab != HomeTab.DISCOVER) return@update state
            state.copy(
                discoverItems = results,
                staticFilter = nextStaticFilter,
                isActiveColorSearch = false,
                activeQuery = cleanQuery,
                feedStatus = if (results.isNotEmpty()) {
                    FeedStatus.Success(results)
                } else {
                    FeedStatus.Error("No wallpapers found for \"$cleanQuery\".")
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
        suggestionType: SearchSuggestionType? = null,
    ) {
        val cleanQuery = sanitizeWallpaperDisplayTitle(cleaned).removePrefix("#").trim()
        if (cleanQuery.isEmpty()) {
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
        val activeCategory = snapshot.staticFilter.selectedCategory
        val (results, resolvedCategory) = withContext(Dispatchers.Default) {
            when (suggestionType) {
                SearchSuggestionType.CATEGORY -> {
                    val byCat = staticCatalogRepository.searchRanked(
                        rawQuery = "",
                        categoryFilter = cleanQuery,
                        isColorSearch = false,
                        filter = snapshot.filter,
                    )
                    if (byCat.isNotEmpty()) {
                        byCat to cleanQuery
                    } else {
                        staticCatalogRepository.searchRanked(
                            rawQuery = cleanQuery,
                            categoryFilter = null,
                            isColorSearch = false,
                            filter = snapshot.filter,
                        ) to null
                    }
                }

                SearchSuggestionType.SERIES,
                SearchSuggestionType.TAG,
                    -> {
                    if (!staticCatalogRepository.hasCatalogInMemory) {
                        staticCatalogRepository.hydrateFromDiskIfNeeded()
                    }
                    val strictScoped = if (activeCategory != null) {
                        staticCatalogRepository.searchRankedInMemory(
                            rawQuery = cleanQuery,
                            categoryFilter = activeCategory,
                            isColorSearch = false,
                            filter = snapshot.filter,
                            allowSoftFallback = false,
                        )
                    } else {
                        emptyList()
                    }
                    if (strictScoped.isNotEmpty() && activeCategory != null) {
                        strictScoped to activeCategory
                    } else {
                        // Clear conflicting selectedCategory so SERIES/TAG selection always opens the tapped series/tag
                        staticCatalogRepository.searchRanked(
                            rawQuery = cleanQuery,
                            categoryFilter = null,
                            isColorSearch = false,
                            filter = snapshot.filter,
                        ) to null
                    }
                }

                else -> {
                    staticCatalogRepository.searchRanked(
                        rawQuery = cleanQuery,
                        categoryFilter = activeCategory,
                        isColorSearch = false,
                        filter = snapshot.filter,
                    ) to activeCategory
                }
            }
        }
        val nextStaticFilter = when {
            suggestionType == SearchSuggestionType.CATEGORY -> StaticFilterState(selectedCategory = resolvedCategory)
            isTagPrefix || suggestionType == SearchSuggestionType.TAG -> StaticFilterState(
                selectedCategory = resolvedCategory,
                selectedTag = cleanQuery,
            )
            else -> StaticFilterState(
                selectedCategory = resolvedCategory,
                searchQuery = cleanQuery,
            )
        }
        _rankedSearchResults.value = results
        rawState.update { state ->
            if (state.selectedTab != expectedTab) return@update state
            state.withTabItems(expectedTab, results).copy(
                staticFilter = nextStaticFilter,
                isActiveColorSearch = false,
                activeQuery = cleanQuery,
                feedStatus = if (results.isNotEmpty()) {
                    FeedStatus.Success(results)
                } else {
                    FeedStatus.Error("No wallpapers found for \"$cleanQuery\".")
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

    private fun buildDiscoverLiveFilter(
        cleanQuery: String,
        suggestionType: SearchSuggestionType?,
        isTagPrefix: Boolean = false,
    ): LiveFilterState = when (suggestionType) {
        SearchSuggestionType.CATEGORY -> LiveFilterState(selectedCategory = cleanQuery)
        SearchSuggestionType.SERIES -> LiveFilterState(selectedSeries = cleanQuery)
        SearchSuggestionType.TAG -> LiveFilterState(selectedTags = setOf(cleanQuery.lowercase()))
        SearchSuggestionType.TITLE -> LiveFilterState(query = cleanQuery)
        null -> if (isTagPrefix) {
            LiveFilterState(selectedTags = setOf(cleanQuery.lowercase()))
        } else {
            LiveFilterState(query = cleanQuery)
        }
    }

    private fun sanitizeSuggestion(suggestion: LiveSearchSuggestion): LiveSearchSuggestion? {
        val cleanQuery = sanitizeWallpaperDisplayTitle(suggestion.query).removePrefix("#").trim()
        if (cleanQuery.isEmpty()) return null
        val rawLabel = suggestion.label.trim()
        val cleanLabel = if (rawLabel.startsWith("#")) {
            val stripped = sanitizeWallpaperDisplayTitle(rawLabel.removePrefix("#"))
            if (stripped.isEmpty()) return null else "#$stripped"
        } else {
            sanitizeWallpaperDisplayTitle(rawLabel).ifEmpty { cleanQuery }
        }
        return suggestion.copy(label = cleanLabel, query = cleanQuery)
    }

    private fun verifySuggestionHasResults(
        suggestion: LiveSearchSuggestion,
        selectedTab: HomeTab,
        snapshot: HomeUiState,
    ): Boolean {
        val cleanQuery = sanitizeWallpaperDisplayTitle(suggestion.query).removePrefix("#").trim()
        if (cleanQuery.isEmpty()) return false
        return when (selectedTab) {
            HomeTab.ARTWORKS -> {
                when (suggestion.type) {
                    SearchSuggestionType.CATEGORY -> staticCatalogRepository.searchRankedInMemory(
                        rawQuery = "",
                        categoryFilter = cleanQuery,
                        isColorSearch = false,
                        filter = snapshot.filter,
                        allowSoftFallback = false,
                    ).isNotEmpty()
                    SearchSuggestionType.SERIES, SearchSuggestionType.TAG -> staticCatalogRepository.searchRankedInMemory(
                        rawQuery = cleanQuery,
                        categoryFilter = null,
                        isColorSearch = false,
                        filter = snapshot.filter,
                        allowSoftFallback = false,
                    ).isNotEmpty()
                    SearchSuggestionType.TITLE -> staticCatalogRepository.searchRankedInMemory(
                        rawQuery = cleanQuery,
                        categoryFilter = snapshot.staticFilter.selectedCategory,
                        isColorSearch = false,
                        filter = snapshot.filter,
                        allowSoftFallback = false,
                    ).isNotEmpty()
                }
            }

            HomeTab.LIVE -> {
                val liveFilter = buildDiscoverLiveFilter(cleanQuery, suggestion.type)
                liveWallpaperRepository
                    .getCachedCatalogSnapshot(filterState = liveFilter, page = 1, pageSize = 1)
                    ?.items
                    ?.isNotEmpty() == true
            }

            HomeTab.SPATIAL_3D -> spatialWallpaperRepository.searchSpatialWallpapers(cleanQuery).isNotEmpty()
            HomeTab.AI_ART -> aiWallpaperRepository.searchAiWallpapers(cleanQuery).isNotEmpty()
            HomeTab.DOUBLE -> doubleWallpaperRepository.searchDoubleWallpapers(
                rawQuery = cleanQuery,
                mode = snapshot.doubleFilterMode,
                titleOnly = true,
            ).isNotEmpty()

            HomeTab.MATCHING -> matchingWallpaperRepository.searchMatchingWallpapers(
                rawQuery = cleanQuery,
                filterTab = snapshot.matchingFilterTab,
            ).isNotEmpty()

            HomeTab.RATING -> ratingWallpaperRepository.searchRatingWallpapers(cleanQuery).isNotEmpty()

            HomeTab.DISCOVER -> verifyDiscoverSuggestionHasResults(
                suggestion = suggestion,
                filter = snapshot.filter,
            )
        }
    }

    private fun verifyDiscoverSuggestionHasResults(
        suggestion: LiveSearchSuggestion,
        filter: WallpaperFilter,
    ): Boolean {
        val cleanQuery = sanitizeWallpaperDisplayTitle(suggestion.query).removePrefix("#").trim()
        if (cleanQuery.isEmpty()) return false
        val staticHit = if (suggestion.type == SearchSuggestionType.CATEGORY) {
            staticCatalogRepository.searchRankedInMemory(
                rawQuery = "",
                categoryFilter = cleanQuery,
                isColorSearch = false,
                filter = filter,
                allowSoftFallback = false,
            ).isNotEmpty() || staticCatalogRepository.searchRankedInMemory(
                rawQuery = cleanQuery,
                categoryFilter = null,
                isColorSearch = false,
                filter = filter,
                allowSoftFallback = false,
            ).isNotEmpty()
        } else {
            staticCatalogRepository.searchRankedInMemory(
                rawQuery = cleanQuery,
                categoryFilter = null,
                isColorSearch = false,
                filter = filter,
                allowSoftFallback = false,
            ).isNotEmpty()
        }
        if (staticHit) return true

        val liveFilter = buildDiscoverLiveFilter(cleanQuery, suggestion.type)
        val liveHit = liveWallpaperRepository
            .getCachedCatalogSnapshot(filterState = liveFilter, page = 1, pageSize = 1)
            ?.items
            ?.isNotEmpty() == true
        if (liveHit) return true

        if (spatialWallpaperRepository.searchSpatialWallpapers(cleanQuery).isNotEmpty()) return true
        if (aiWallpaperRepository.searchAiWallpapers(cleanQuery).isNotEmpty()) return true
        return false
    }

    private fun verifyUnifiedSuggestionHasResults(suggestion: LiveSearchSuggestion): Boolean {
        val cleanQuery = sanitizeWallpaperDisplayTitle(suggestion.query).removePrefix("#").trim()
        if (cleanQuery.isEmpty()) return false
        val queryLower = cleanQuery.lowercase()
        val queryKey = cleanQuery.toSearchKey()

        val staticHit = when (suggestion.type) {
            SearchSuggestionType.CATEGORY -> staticCatalogRepository.searchRankedInMemory(
                rawQuery = "",
                categoryFilter = cleanQuery,
                isColorSearch = false,
                filter = WallpaperFilter(),
                allowSoftFallback = false,
            ).isNotEmpty()
            else -> staticCatalogRepository.searchRankedInMemory(
                rawQuery = cleanQuery,
                categoryFilter = null,
                isColorSearch = false,
                filter = WallpaperFilter(),
                allowSoftFallback = false,
            ).isNotEmpty()
        }
        if (staticHit) return true

        val liveFilter = when (suggestion.type) {
            SearchSuggestionType.CATEGORY -> LiveFilterState(selectedCategory = cleanQuery)
            SearchSuggestionType.SERIES -> LiveFilterState(query = cleanQuery)
            SearchSuggestionType.TAG -> LiveFilterState(selectedTags = setOf(cleanQuery))
            SearchSuggestionType.TITLE -> LiveFilterState(query = cleanQuery)
        }
        val liveHit = liveWallpaperRepository
            .getCachedCatalogSnapshot(filterState = liveFilter, page = 1, pageSize = 1)
            ?.items
            ?.isNotEmpty() == true
        if (liveHit) return true

        val spatialHit = spatialWallpaperRepository.searchSpatialWallpapers(cleanQuery).any { item ->
            if (suggestion.type == SearchSuggestionType.CATEGORY) {
                val wp = item.toAppWallpaper()
                wp.category.equals(cleanQuery, ignoreCase = true) ||
                        wp.category.lowercase().contains(queryLower) ||
                        wp.title.lowercase().contains(queryLower) ||
                        wp.precomputedSearchKey.contains(queryKey)
            } else {
                true
            }
        }
        if (spatialHit) return true

        val aiHit = aiWallpaperRepository.searchAiWallpapers(cleanQuery).any { wp ->
            if (suggestion.type == SearchSuggestionType.CATEGORY) {
                wp.category.equals(cleanQuery, ignoreCase = true) ||
                        wp.category.lowercase().contains(queryLower) ||
                        wp.title.lowercase().contains(queryLower) ||
                        wp.precomputedSearchKey.contains(queryKey)
            } else {
                true
            }
        }
        return aiHit
    }

    fun computeSearchSuggestions(
        rawInput: String,
        selectedTab: HomeTab,
    ): List<LiveSearchSuggestion> {
        val cleaned = sanitizeWallpaperDisplayTitle(rawInput.trim().removePrefix("#").trim())
        if (cleaned.isEmpty()) return emptyList()
        val snapshot = rawState.value
        val limit = 8
        if (selectedTab == HomeTab.DISCOVER) {
            return computeDiscoverSearchSuggestions(
                rawInput = cleaned,
                limit = limit,
                filter = snapshot.filter,
            )
        }

        val candidateLimit = limit * 3
        val rawCandidates = when (selectedTab) {
            HomeTab.ARTWORKS -> staticCatalogRepository.getSearchSuggestions(cleaned, limit = candidateLimit)
            HomeTab.SPATIAL_3D -> spatialWallpaperRepository.getSearchSuggestions(cleaned, limit = candidateLimit)
            HomeTab.LIVE -> liveWallpaperRepository.getSearchSuggestions(cleaned, limit = candidateLimit)
            HomeTab.DOUBLE -> doubleWallpaperRepository.getSearchSuggestions(cleaned, limit = candidateLimit)
            HomeTab.MATCHING -> matchingWallpaperRepository.getSearchSuggestions(cleaned, limit = candidateLimit)
            HomeTab.AI_ART -> aiWallpaperRepository.getSearchSuggestions(cleaned, limit = candidateLimit)
            HomeTab.RATING -> ratingWallpaperRepository.getSearchSuggestions(cleaned, limit = candidateLimit)
            HomeTab.DISCOVER -> emptyList()
        }

        val verified = ArrayList<LiveSearchSuggestion>(limit)
        val seenNormalizedLabels = HashSet<String>(limit * 2)
        for (candidate in rawCandidates) {
            if (verified.size >= limit) break
            val sanitized = sanitizeSuggestion(candidate) ?: continue
            val normLabel = sanitized.label.removePrefix("#").trim().lowercase()
            if (normLabel.isEmpty() || !seenNormalizedLabels.add(normLabel)) continue
            if (verifySuggestionHasResults(sanitized, selectedTab, snapshot)) {
                verified.add(sanitized)
            }
        }
        return verified
    }

    private fun computeDiscoverSearchSuggestions(
        rawInput: String,
        limit: Int = 8,
        filter: WallpaperFilter = rawState.value.filter,
    ): List<LiveSearchSuggestion> {
        return mergeBalancedDiscoverSuggestions(
            rawInput = rawInput,
            limit = limit,
            excludeSearchKeywords = false,
            verify = { candidate -> verifyDiscoverSuggestionHasResults(candidate, filter) },
        )
    }

    /**
     * Collects candidates from ONLY the 4 Discover JSON sources (Static, Live, 3D Spatial, AI Art),
     * sanitizes & pre-verifies every candidate for >= 1 real match, deduplicates case-insensitively
     * by normalized label, guarantees fair representation across all non-empty sources so Static
     * never starves Live/Spatial/AI, and orders by (`startsWith` > `contains`, `SERIES` > `CATEGORY` > `TAG` > `TITLE`).
     */
    private fun mergeBalancedDiscoverSuggestions(
        rawInput: String,
        limit: Int,
        excludeSearchKeywords: Boolean,
        verify: (LiveSearchSuggestion) -> Boolean,
    ): List<LiveSearchSuggestion> {
        val cleanInput = sanitizeWallpaperDisplayTitle(rawInput.trim().removePrefix("#").trim())
        if (cleanInput.isEmpty() || limit <= 0) return emptyList()
        if (excludeSearchKeywords && isExcludedSearchKeyword(cleanInput)) return emptyList()

        val inputLower = cleanInput.lowercase()
        val inputKey = cleanInput.toSearchKey()
        val perSourceFetchLimit = maxOf(limit * 2, 16)

        data class ScoredCandidate(
            val suggestion: LiveSearchSuggestion,
            val normLabel: String,
            val score: Int,
            val sourceIndex: Int,
        )

        fun scoreSuggestion(suggestion: LiveSearchSuggestion): Int {
            val bareLabel = suggestion.label.removePrefix("#").trim().lowercase()
            val bareKey = bareLabel.toSearchKey()
            val queryLower = suggestion.query.trim().lowercase()
            val queryKey = queryLower.toSearchKey()

            val matchTier = when {
                bareLabel == inputLower || queryLower == inputLower ||
                        (inputKey.isNotEmpty() && (bareKey == inputKey || queryKey == inputKey)) -> 3000
                bareLabel.startsWith(inputLower) || queryLower.startsWith(inputLower) ||
                        (inputKey.isNotEmpty() && (bareKey.startsWith(inputKey) || queryKey.startsWith(inputKey))) -> 2000
                bareLabel.contains(inputLower) || queryLower.contains(inputLower) ||
                        (inputKey.isNotEmpty() && (bareKey.contains(inputKey) || queryKey.contains(inputKey))) -> 1000
                else -> 500
            }
            val typeTier = when (suggestion.type) {
                SearchSuggestionType.SERIES -> 400
                SearchSuggestionType.CATEGORY -> 300
                SearchSuggestionType.TAG -> 200
                SearchSuggestionType.TITLE -> 100
            }
            return matchTier + typeTier
        }

        val candidateComparator = compareByDescending<ScoredCandidate> { it.score }
            .thenByDescending { it.suggestion.count }
            .thenBy { it.normLabel }

        val rawSources: List<List<LiveSearchSuggestion>> = listOf(
            staticCatalogRepository.getSearchSuggestions(cleanInput, limit = perSourceFetchLimit),
            liveWallpaperRepository.getSearchSuggestions(cleanInput, limit = perSourceFetchLimit),
            spatialWallpaperRepository.getSearchSuggestions(cleanInput, limit = perSourceFetchLimit),
            aiWallpaperRepository.getSearchSuggestions(cleanInput, limit = perSourceFetchLimit),
        )

        // Prepare per-source verified, scored lists + global best entry per normalized label
        val verifiedBySource = ArrayList<List<ScoredCandidate>>(rawSources.size)
        val bestByNormLabel = LinkedHashMap<String, ScoredCandidate>()

        rawSources.forEachIndexed { sourceIdx, rawList ->
            val seenInSource = HashSet<String>()
            val scoredList = ArrayList<ScoredCandidate>(rawList.size)
            for (raw in rawList) {
                val sanitized = sanitizeSuggestion(raw) ?: continue
                if (excludeSearchKeywords &&
                    (isExcludedSearchKeyword(sanitized.label) || isExcludedSearchKeyword(sanitized.query))
                ) {
                    continue
                }
                val normLabel = sanitized.label.removePrefix("#").trim().lowercase()
                if (normLabel.isEmpty() || !seenInSource.add(normLabel)) continue
                if (!verify(sanitized)) continue
                val scored = ScoredCandidate(
                    suggestion = sanitized,
                    normLabel = normLabel,
                    score = scoreSuggestion(sanitized),
                    sourceIndex = sourceIdx,
                )
                scoredList.add(scored)

                val existingBest = bestByNormLabel[normLabel]
                if (existingBest == null || candidateComparator.compare(scored, existingBest) < 0) {
                    bestByNormLabel[normLabel] = scored
                }
            }
            scoredList.sortWith(candidateComparator)
            verifiedBySource.add(scoredList)
        }

        if (bestByNormLabel.isEmpty()) return emptyList()

        // Fair allocation Pass 1: reserve 1 top unique pick for each non-empty source (ordered by best candidate score)
        val selectedByNormLabel = LinkedHashMap<String, ScoredCandidate>(limit)
        val nonEmptySourceOrder = verifiedBySource.indices
            .filter { verifiedBySource[it].isNotEmpty() }
            .sortedWith(
                Comparator { a, b ->
                    candidateComparator.compare(verifiedBySource[a].first(), verifiedBySource[b].first())
                },
            )

        for (sourceIdx in nonEmptySourceOrder) {
            if (selectedByNormLabel.size >= limit) break
            val pick = verifiedBySource[sourceIdx].firstOrNull { it.normLabel !in selectedByNormLabel }
            if (pick != null) {
                val canonical = bestByNormLabel[pick.normLabel] ?: pick
                selectedByNormLabel[canonical.normLabel] = canonical
            }
        }

        // Pass 2: fill remaining slots with highest-scoring unique candidates across all 4 sources
        if (selectedByNormLabel.size < limit) {
            val globalRanked = bestByNormLabel.values.sortedWith(candidateComparator)
            for (candidate in globalRanked) {
                if (selectedByNormLabel.size >= limit) break
                selectedByNormLabel.putIfAbsent(candidate.normLabel, candidate)
            }
        }

        return selectedByNormLabel.values
            .sortedWith(candidateComparator)
            .map { it.suggestion }
    }

    fun searchFromSearchScreen(
        query: String,
        isColorSearch: Boolean = false,
        preferLive: Boolean? = null,
        facetType: FacetType? = null,
    ) {
        cancelActiveSearchJobs()
        val raw = query.trim()
        val cleaned = sanitizeWallpaperDisplayTitle(raw.removePrefix("#").trim())
        val targetQuery = cleaned.ifEmpty { WallpaperRepository.HOME_TRENDING_KEY }

        activeSearchJob = scope.launch {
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
        return mergeBalancedDiscoverSuggestions(
            rawInput = rawInput,
            limit = 10,
            excludeSearchKeywords = true,
            verify = ::verifyUnifiedSuggestionHasResults,
        )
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
            val seriesClean = sanitizeWallpaperDisplayTitle(filterState.selectedSeries?.trim().orEmpty())
            val seriesKey = seriesClean.lowercase().replace(Regex("[^a-z0-9]+"), "")
            val tagClean = sanitizeWallpaperDisplayTitle(filterState.selectedTag?.trim()?.removePrefix("#")?.trim().orEmpty())
            val tagLower = tagClean.lowercase()
            val tagColorMask = if (tagLower.isNotEmpty()) ColorBucketMask.maskForColorQuery(tagLower) else 0
            val textQuery = sanitizeWallpaperDisplayTitle(filterState.submittedQuery.trim().removePrefix("#").trim())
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
                    val effectiveMask = if (wp.colorMask != 0) {
                        wp.colorMask
                    } else {
                        ColorBucketMask.fromHexAndTone(wp.dominantColor, wp.tone)
                    }
                    val tagHit = wp.tags.any { it.contains(tagLower, ignoreCase = true) } ||
                            wp.tone?.contains(tagLower, ignoreCase = true) == true ||
                            (tagColorMask != 0 && (effectiveMask and tagColorMask) != 0) ||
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



