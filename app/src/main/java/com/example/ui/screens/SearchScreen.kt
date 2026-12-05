package com.example.ui.screens


import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.KuroWallApplication
import com.example.ads.NativeAdCard
import com.example.ads.NativeAdManager
import com.example.ads.NativeAdStyle
import com.example.ads.WallpaperGridEntry
import com.example.ads.buildFeedWithNativeAds
import com.example.ads.rememberRemoteAdConfig
import com.example.analytics.NoOpKuroAnalytics
import com.example.core.util.UserFacingErrorMapper
import com.example.domain.model.AppWallpaper
import com.example.domain.model.CategoryCoverCandidate
import com.example.domain.model.FacetType
import com.example.domain.model.LiveCatalogFacets
import com.example.domain.model.LiveSearchSuggestion
import com.example.domain.model.LiveTagChip
import com.example.domain.model.SearchSuggestionType
import com.example.domain.model.StaticCatalogFacets
import com.example.domain.model.sanitizeWallpaperDisplayTitle
import com.example.ui.components.WallpaperStaggeredCard
import com.example.ui.components.rememberSharedShimmerOffset
import com.kuroanimelivewallpapers.app.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext


internal const val SEARCH_RESULTS_NATIVE_AD_INTERVAL = 9


@Composable
fun SearchScreen(
    liveFacets: LiveCatalogFacets,
    staticFacets: StaticCatalogFacets = StaticCatalogFacets(),
    verifiedStaticTags: List<LiveTagChip> = emptyList(),
    trendingBanners: List<AppWallpaper>,
    categoryCovers: Map<String, CategoryCoverCandidate>,
    recentSearches: List<String> = emptyList(),
    favoriteIdsState: State<Set<String>> = remember { mutableStateOf(emptySet()) },
    doubleBannerPreviewUrl: String? = null,
    onOpenDoubleTab: () -> Unit = {},
    onComputeSuggestions: (String) -> List<LiveSearchSuggestion>,
    onExecuteSearch: suspend (SearchFilterState) -> List<AppWallpaper> = { emptyList() },
    onAddRecentSearch: (String) -> Unit = {},
    onRemoveRecentSearch: (String) -> Unit = {},
    onClearRecentSearches: () -> Unit = {},
    onRestoreRecentSearches: (List<String>) -> Unit = {},
    onSeeAllSeries: () -> Unit = {},
    onOpenResultWallpaper: (results: List<AppWallpaper>, clickedIndex: Int) -> Unit = { _, _ -> },
    onToggleFavorite: (AppWallpaper) -> Unit = {},
    onSearchSubmit: (query: String, isColorSearch: Boolean, preferLive: Boolean?, facetType: FacetType?) -> Unit = { _, _, _, _ -> },
    onScreenEntered: () -> Unit = {},
    scrollToTopTick: Int = 0,
    nativeAdManager: NativeAdManager? = null,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val gridState = rememberLazyGridState()
    var lastHandledScrollTick by rememberSaveable { mutableIntStateOf(scrollToTopTick) }


    var queryInput by rememberSaveable { mutableStateOf("") }
    var isSearchFocused by remember { mutableStateOf(false) }
    var filterState by remember { mutableStateOf(SearchFilterState()) }
    var suggestions by remember { mutableStateOf<List<LiveSearchSuggestion>>(emptyList()) }


    var searchResults by remember { mutableStateOf<List<AppWallpaper>>(emptyList()) }
    var isSearching by remember { mutableStateOf(false) }
    var searchErrorMessage by remember { mutableStateOf<String?>(null) }
    var lastSearchFromSuggestion by remember { mutableStateOf(false) }
    val analytics = remember(context) {
        (context.applicationContext as? KuroWallApplication)?.container?.analytics ?: NoOpKuroAnalytics
    }


    val clearedSnackbarMsg = stringResource(id = R.string.search_recent_cleared)
    val undoLabel = stringResource(id = R.string.search_undo)


    fun resetAllFilters() {
        queryInput = ""
        filterState = SearchFilterState()
        searchResults = emptyList()
        searchErrorMessage = null
        lastSearchFromSuggestion = false
        focusManager.clearFocus()
        keyboardController?.hide()
    }


    BackHandler(enabled = filterState.hasAnyActiveFilter) {
        resetAllFilters()
    }


    // Off-main instant autocomplete suggestions (Artworks, Live, 3D Spatial, AI Art only)
    LaunchedEffect(queryInput, liveFacets.totalWallpapers, staticFacets.totalWallpapers) {
        val trimmed = queryInput.trim()
        if (trimmed.isEmpty() || isExcludedSearchKeyword(trimmed)) {
            suggestions = emptyList()
            return@LaunchedEffect
        }
        delay(40L)
        suggestions = withContext(Dispatchers.Default) {
            onComputeSuggestions(trimmed)
                .filterNot { isExcludedSearchKeyword(it.label) || isExcludedSearchKeyword(it.query) }
                .distinctBy { it.label.removePrefix("#").trim().lowercase() }
        }
    }


    // Execute unified CDN search on Dispatchers.Default whenever filters change
    LaunchedEffect(filterState, liveFacets, staticFacets.totalWallpapers) {
        if (!filterState.hasAnyActiveFilter) {
            searchResults = emptyList()
            isSearching = false
            searchErrorMessage = null
            return@LaunchedEffect
        }
        isSearching = true
        searchErrorMessage = null
        val outcome = runCatching {
            withContext(Dispatchers.Default) {
                onExecuteSearch(filterState)
            }
        }
        outcome.onSuccess { items ->
            searchResults = items
            isSearching = false
            analytics.logSearchPerformed(
                tabName = "search",
                resultCount = items.size,
                fromSuggestion = lastSearchFromSuggestion,
            )
        }.onFailure { err ->
            searchResults = emptyList()
            isSearching = false
            searchErrorMessage = UserFacingErrorMapper.mapThrowable(err, "SearchScreen", "executeSearch")
        }
    }


    LaunchedEffect(Unit) {
        onScreenEntered()
    }


    LaunchedEffect(filterState.hasAnyActiveFilter) {
        if (filterState.hasAnyActiveFilter &&
            (gridState.firstVisibleItemIndex > 0 || gridState.firstVisibleItemScrollOffset > 0)
        ) {
            gridState.scrollToItem(0, 0)
        }
    }


    LaunchedEffect(scrollToTopTick) {
        if (scrollToTopTick != lastHandledScrollTick) {
            lastHandledScrollTick = scrollToTopTick
            if (gridState.firstVisibleItemIndex > 0 || gridState.firstVisibleItemScrollOffset > 0) {
                if (gridState.firstVisibleItemIndex <= 8) {
                    gridState.animateScrollToItem(0)
                } else {
                    gridState.scrollToItem(0, 0)
                }
            }
        }
    }


    val resolvedAdManager = remember(context, nativeAdManager) {
        nativeAdManager ?: (context.applicationContext as? KuroWallApplication)?.container?.nativeAdManager
    }
    val consentManager = remember(context) {
        (context.applicationContext as? KuroWallApplication)?.container?.consentManager
    }
    val canRequestAds = consentManager?.canRequestAds?.collectAsStateWithLifecycle()?.value ?: false


    // Off-main derivation of Popular Series, filtered Popular Tags, and Trending Categories
    var popularSeries by remember { mutableStateOf<List<SearchPopularSeriesItem>>(emptyList()) }
    var popularTags by remember { mutableStateOf<List<SearchPopularTagItem>>(emptyList()) }
    var categoryCards by remember { mutableStateOf<List<SearchTrendingCategoryItem>>(emptyList()) }


    LaunchedEffect(staticFacets, liveFacets, verifiedStaticTags, categoryCovers, trendingBanners) {
        val computed = withContext(Dispatchers.Default) {
            Triple(
                buildSearchPopularSeries(staticFacets = staticFacets, liveFacets = liveFacets),
                filterSearchPopularTags(
                    staticFacets = staticFacets,
                    liveFacets = liveFacets,
                    verifiedStaticTags = verifiedStaticTags,
                ),
                buildSearchTrendingCategories(
                    categoryCovers = categoryCovers,
                    staticFacets = staticFacets,
                    liveFacets = liveFacets,
                    trendingBanners = trendingBanners,
                ),
            )
        }
        popularSeries = computed.first
        popularTags = computed.second
        categoryCards = computed.third
    }


    // Filter out any legacy excluded terms (Double, Matching, Rating, 2/3 friends) from Recent & Trending
    val visibleRecentSearches = remember(recentSearches) {
        recentSearches.filterNot { isExcludedSearchKeyword(it) }
    }


    val trendingQueries = remember(popularSeries, popularTags) {
        buildList {
            popularSeries.take(5).forEach { add(it.displayName) }
            popularTags.take(4).forEach { add("#${it.tag}") }
        }
            .filterNot { isExcludedSearchKeyword(it) }
            .distinct()
    }


    val activeFilterChips = remember(filterState) { filterState.toActiveFilterChips() }
    val isResultsMode = filterState.hasAnyActiveFilter


    val distinctSearchResults = remember(searchResults) {
        searchResults.distinctBy { it.id }
    }


    val remoteAdConfig = rememberRemoteAdConfig()
    val effectiveNativeInterval = remoteAdConfig.nativeGridInterval
    val resultEntries = remember(
        distinctSearchResults,
        remoteAdConfig.isNativeActive,
        effectiveNativeInterval,
    ) {
        if (!remoteAdConfig.isNativeActive || distinctSearchResults.size < effectiveNativeInterval) {
            distinctSearchResults.mapIndexed { index, wallpaper ->
                WallpaperGridEntry.WallpaperItem(wallpaper = wallpaper, originalIndex = index)
            }
        } else {
            buildFeedWithNativeAds(
                wallpapers = distinctSearchResults,
                interval = effectiveNativeInterval,
            )
        }
    }


    LaunchedEffect(
        resolvedAdManager,
        canRequestAds,
        remoteAdConfig.isNativeActive,
        effectiveNativeInterval,
        isResultsMode,
        distinctSearchResults.size,
    ) {
        if (canRequestAds &&
            remoteAdConfig.isNativeActive &&
            isResultsMode &&
            distinctSearchResults.size >= effectiveNativeInterval
        ) {
            delay(250L)
            resolvedAdManager?.preloadBuffer()
        }
    }


    fun submitTextQuery(raw: String, fromSuggestion: Boolean = false) {
        val trimmed = sanitizeWallpaperDisplayTitle(raw.trim())
        focusManager.clearFocus()
        keyboardController?.hide()
        if (trimmed.isEmpty()) {
            filterState = filterState.copy(submittedQuery = "")
            return
        }
        lastSearchFromSuggestion = fromSuggestion
        queryInput = trimmed
        if (!isExcludedSearchKeyword(trimmed)) {
            onAddRecentSearch(trimmed)
        }
        filterState = filterState.copy(submittedQuery = trimmed)
    }


    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .background(SearchCanvas),
    ) {
        val discoveryColumns = if (maxWidth >= 600.dp) 5 else 3
        val resultsColumns = if (maxWidth >= 600.dp) 5 else 3
        val activeColumnCount = if (isResultsMode) resultsColumns else discoveryColumns
        val gridHorizontalPadding = if (isResultsMode) 10.dp else 16.dp
        val gridItemSpacing = if (isResultsMode) 6.dp else 8.dp
        val sharedShimmerOffset = rememberSharedShimmerOffset()


        Box(modifier = Modifier.fillMaxSize()) {
            Column(modifier = Modifier.fillMaxSize()) {
                // Sticky Header: Full-width Search Bar + Active Filters Bar
                SearchStickyHeader(
                    query = queryInput,
                    isFocused = isSearchFocused,
                    activeFilterChips = activeFilterChips,
                    onQueryChange = { next ->
                        queryInput = next
                        if (next.isEmpty() && filterState.submittedQuery.isNotEmpty()) {
                            filterState = filterState.copy(submittedQuery = "")
                        }
                    },
                    onFocusChanged = { focused -> isSearchFocused = focused },
                    onSubmit = { submitTextQuery(queryInput) },
                    onClearQuery = {
                        queryInput = ""
                        filterState = filterState.copy(submittedQuery = "")
                    },
                    onRemoveActiveChip = { key ->
                        filterState = when (key) {
                            "query" -> {
                                queryInput = ""
                                filterState.copy(submittedQuery = "")
                            }
                            "color" -> filterState.copy(selectedColor = null)
                            "series" -> filterState.copy(selectedSeries = null)
                            "tag" -> filterState.copy(selectedTag = null)
                            "category" -> filterState.copy(selectedCategory = null, preferLiveCategory = false)
                            else -> filterState
                        }
                    },
                    onClearAllFilters = { resetAllFilters() },
                )


                // Instant Suggestions / Trending Searches panel when search input is focused
                if (isSearchFocused) {
                    SearchInstantSuggestionsPanel(
                        query = queryInput,
                        suggestions = suggestions,
                        trendingQueries = trendingQueries,
                        onSelectSuggestion = { suggestion ->
                            focusManager.clearFocus()
                            keyboardController?.hide()
                            val clean = sanitizeWallpaperDisplayTitle(suggestion.query).removePrefix("#").trim()
                            if (clean.isEmpty()) return@SearchInstantSuggestionsPanel
                            lastSearchFromSuggestion = true
                            if (!isExcludedSearchKeyword(clean)) {
                                onAddRecentSearch(clean)
                            }
                            when (suggestion.type) {
                                SearchSuggestionType.SERIES -> {
                                    queryInput = ""
                                    filterState = filterState.copy(
                                        submittedQuery = "",
                                        selectedSeries = clean,
                                    )
                                }
                                SearchSuggestionType.TAG -> {
                                    queryInput = ""
                                    filterState = filterState.copy(
                                        submittedQuery = "",
                                        selectedTag = clean,
                                    )
                                }
                                SearchSuggestionType.CATEGORY -> {
                                    queryInput = ""
                                    filterState = filterState.copy(
                                        submittedQuery = "",
                                        selectedCategory = clean,
                                    )
                                }
                                SearchSuggestionType.TITLE -> {
                                    queryInput = clean
                                    filterState = filterState.copy(submittedQuery = clean)
                                }
                            }
                        },
                        onSelectTrending = { term ->
                            val clean = term.trim()
                            if (clean.startsWith("#")) {
                                val tagClean = clean.removePrefix("#").trim()
                                focusManager.clearFocus()
                                keyboardController?.hide()
                                lastSearchFromSuggestion = true
                                if (!isExcludedSearchKeyword(tagClean)) {
                                    onAddRecentSearch(tagClean)
                                }
                                filterState = filterState.copy(selectedTag = tagClean)
                            } else {
                                submitTextQuery(clean, fromSuggestion = true)
                            }
                        },
                    )
                }


                // Main Scrollable Body (Discovery Mode: Banner + 3-col Categories | Results Mode: 3-col Wallpapers + Native Ad every 9)
                LazyVerticalGrid(
                    state = gridState,
                    columns = GridCells.Fixed(activeColumnCount),
                    contentPadding = PaddingValues(
                        start = gridHorizontalPadding,
                        end = gridHorizontalPadding,
                        top = 6.dp,
                        bottom = 28.dp,
                    ),
                    horizontalArrangement = Arrangement.spacedBy(gridItemSpacing),
                    verticalArrangement = Arrangement.spacedBy(gridItemSpacing),
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag("search_screen_grid"),
                ) {
                    if (!isResultsMode) {
                        // 0. Full-width DOUBLE WALLPAPERS Banner with 45° NEW Ribbon
                        item(
                            span = { GridItemSpan(maxLineSpan) },
                            key = "section_double_wallpapers_banner",
                            contentType = "section_double_banner",
                        ) {
                            SearchDoubleWallpapersBanner(
                                previewImageUrl = doubleBannerPreviewUrl,
                                onClick = {
                                    focusManager.clearFocus()
                                    keyboardController?.hide()
                                    onOpenDoubleTab()
                                },
                                modifier = Modifier.padding(bottom = 8.dp),
                            )
                        }


                        // 1. Recent Searches (hidden when empty after excluded keyword filtering)
                        if (visibleRecentSearches.isNotEmpty()) {
                            item(
                                span = { GridItemSpan(maxLineSpan) },
                                key = "section_recent_searches",
                                contentType = "section_recent",
                            ) {
                                SearchRecentSection(
                                    recentSearches = visibleRecentSearches,
                                    onSelectRecent = { term -> submitTextQuery(term) },
                                    onRemoveRecent = { term -> onRemoveRecentSearch(term) },
                                    onClearAll = {
                                        val backup = visibleRecentSearches.toList()
                                        onClearRecentSearches()
                                        scope.launch {
                                            snackbarHostState.currentSnackbarData?.dismiss()
                                            val result = snackbarHostState.showSnackbar(
                                                message = clearedSnackbarMsg,
                                                actionLabel = undoLabel,
                                                duration = SnackbarDuration.Short,
                                            )
                                            if (result == SnackbarResult.ActionPerformed) {
                                                onRestoreRecentSearches(backup)
                                            }
                                        }
                                    },
                                    modifier = Modifier
                                        .searchBleedHorizontal(gridHorizontalPadding)
                                        .padding(bottom = 8.dp),
                                )
                            }
                        }


                        // 2. Browse by Color (1-row 8 flat swatches)
                        item(
                            span = { GridItemSpan(maxLineSpan) },
                            key = "section_browse_by_color",
                            contentType = "section_browse_color",
                        ) {
                            SearchBrowseByColorSection(
                                selectedColor = filterState.selectedColor,
                                onSelectColor = { swatch ->
                                    focusManager.clearFocus()
                                    keyboardController?.hide()
                                    val next = if (filterState.selectedColor?.id == swatch.id) null else swatch
                                    filterState = filterState.copy(selectedColor = next)
                                },
                                modifier = Modifier
                                    .searchBleedHorizontal(gridHorizontalPadding)
                                    .padding(bottom = 8.dp),
                            )
                        }


                        // 3. Popular Series (mini-cards with real 44dp thumbnails + See all, no counts)
                        if (popularSeries.isNotEmpty()) {
                            item(
                                span = { GridItemSpan(maxLineSpan) },
                                key = "section_popular_series",
                                contentType = "section_popular_series",
                            ) {
                                SearchPopularSeriesSection(
                                    seriesList = popularSeries,
                                    selectedSeries = filterState.selectedSeries,
                                    onSelectSeries = { item ->
                                        focusManager.clearFocus()
                                        keyboardController?.hide()
                                        val isSame = filterState.selectedSeries?.equals(
                                            item.displayName,
                                            ignoreCase = true,
                                        ) == true
                                        if (!isSame && !isExcludedSearchKeyword(item.displayName)) {
                                            onAddRecentSearch(item.displayName)
                                        }
                                        filterState = filterState.copy(
                                            selectedSeries = if (isSame) null else item.displayName,
                                        )
                                    },
                                    onSeeAll = onSeeAllSeries,
                                    modifier = Modifier
                                        .searchBleedHorizontal(gridHorizontalPadding)
                                        .padding(bottom = 8.dp),
                                )
                            }
                        }


                        // 4. Popular Tags (FlowRow chips, filtered against series fragments & excluded terms)
                        if (popularTags.isNotEmpty()) {
                            item(
                                span = { GridItemSpan(maxLineSpan) },
                                key = "section_popular_tags",
                                contentType = "section_popular_tags",
                            ) {
                                SearchPopularTagsSection(
                                    tags = popularTags,
                                    selectedTag = filterState.selectedTag,
                                    onSelectTag = { item ->
                                        focusManager.clearFocus()
                                        keyboardController?.hide()
                                        val isSame = filterState.selectedTag?.equals(
                                            item.query,
                                            ignoreCase = true,
                                        ) == true
                                        if (!isSame && !isExcludedSearchKeyword(item.query)) {
                                            onAddRecentSearch(item.query)
                                        }
                                        filterState = filterState.copy(
                                            selectedTag = if (isSame) null else item.query,
                                        )
                                    },
                                    modifier = Modifier
                                        .searchBleedHorizontal(gridHorizontalPadding)
                                        .padding(bottom = 8.dp),
                                )
                            }
                        }


                        // 5. Trending Categories Header (title only, no count)
                        if (categoryCards.isNotEmpty()) {
                            item(
                                span = { GridItemSpan(maxLineSpan) },
                                key = "section_trending_categories_header",
                                contentType = "header_trending_categories",
                            ) {
                                Text(
                                    text = stringResource(id = R.string.search_trending_categories),
                                    style = MaterialTheme.typography.titleMedium.copy(
                                        fontSize = 16.sp,
                                        fontWeight = FontWeight.Bold,
                                    ),
                                    color = SearchTextPrimary,
                                    modifier = Modifier.padding(top = 2.dp),
                                )
                            }


                            // 3-Column Visual Category Cards (3:4 ratio, Coil 360x480, no count line)
                            items(
                                items = categoryCards,
                                key = { "cat_card_${it.id}" },
                                contentType = { "search_trending_category" },
                            ) { card ->
                                SearchTrendingCategoryCard(
                                    card = card,
                                    onClick = {
                                        focusManager.clearFocus()
                                        keyboardController?.hide()
                                        if (!isExcludedSearchKeyword(card.title)) {
                                            onAddRecentSearch(card.title)
                                        }
                                        filterState = filterState.copy(
                                            selectedCategory = card.title,
                                            preferLiveCategory = card.isLiveCover,
                                        )
                                    },
                                )
                            }
                        }
                    } else {
                        // RESULTS MODE: keep Browse by Color / Popular Series handy when those facets are selected
                        if (filterState.selectedColor != null) {
                            item(
                                span = { GridItemSpan(maxLineSpan) },
                                key = "results_browse_by_color",
                                contentType = "section_browse_color",
                            ) {
                                SearchBrowseByColorSection(
                                    selectedColor = filterState.selectedColor,
                                    onSelectColor = { swatch ->
                                        val next = if (filterState.selectedColor?.id == swatch.id) null else swatch
                                        filterState = filterState.copy(selectedColor = next)
                                    },
                                    modifier = Modifier
                                        .searchBleedHorizontal(gridHorizontalPadding)
                                        .padding(bottom = 6.dp),
                                )
                            }
                        }


                        if (!filterState.selectedSeries.isNullOrBlank() && popularSeries.isNotEmpty()) {
                            item(
                                span = { GridItemSpan(maxLineSpan) },
                                key = "results_popular_series",
                                contentType = "section_popular_series",
                            ) {
                                SearchPopularSeriesSection(
                                    seriesList = popularSeries,
                                    selectedSeries = filterState.selectedSeries,
                                    onSelectSeries = { item ->
                                        val isSame = filterState.selectedSeries?.equals(
                                            item.displayName,
                                            ignoreCase = true,
                                        ) == true
                                        filterState = filterState.copy(
                                            selectedSeries = if (isSame) null else item.displayName,
                                        )
                                    },
                                    onSeeAll = onSeeAllSeries,
                                    modifier = Modifier
                                        .searchBleedHorizontal(gridHorizontalPadding)
                                        .padding(bottom = 6.dp),
                                )
                            }
                        }


                        when {
                            isSearching -> {
                                item(
                                    span = { GridItemSpan(maxLineSpan) },
                                    key = "search_results_loading",
                                    contentType = "search_results_loading",
                                ) {
                                    Box(
                                        contentAlignment = Alignment.Center,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(vertical = 48.dp)
                                            .testTag("search_results_loading"),
                                    ) {
                                        CircularProgressIndicator(
                                            color = SearchAccent,
                                            strokeWidth = 2.5.dp,
                                            modifier = Modifier.size(28.dp),
                                        )
                                    }
                                }
                            }


                            distinctSearchResults.isEmpty() -> {
                                item(
                                    span = { GridItemSpan(maxLineSpan) },
                                    key = "search_results_empty",
                                    contentType = "search_results_empty",
                                ) {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 6.dp, vertical = 16.dp),
                                        verticalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        searchErrorMessage?.takeIf { it.isNotBlank() }?.let { safeErr ->
                                            Text(
                                                text = safeErr,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = SearchTextMuted,
                                                modifier = Modifier.padding(horizontal = 4.dp),
                                            )
                                        }
                                        SearchEmptyResultsCard(onResetFilters = { resetAllFilters() })
                                    }
                                }
                            }


                            else -> {
                                // Unified 3-column results grid (Artworks, Live, 3D Spatial, AI Art) with 1 Dark NativeAdCard every 9 wallpapers
                                itemsIndexed(
                                    items = resultEntries,
                                    key = { _, entry ->
                                        when (entry) {
                                            is WallpaperGridEntry.WallpaperItem -> entry.wallpaper.id
                                            is WallpaperGridEntry.NativeAdSlot -> "search_res_${entry.slotKey}"
                                        }
                                    },
                                    contentType = { _, entry ->
                                        when (entry) {
                                            is WallpaperGridEntry.NativeAdSlot -> "native_ad_grid_card"
                                            is WallpaperGridEntry.WallpaperItem -> "search_result_wallpaper"
                                        }
                                    },
                                    span = { _, entry ->
                                        when (entry) {
                                            is WallpaperGridEntry.NativeAdSlot -> GridItemSpan(maxLineSpan)
                                            is WallpaperGridEntry.WallpaperItem -> GridItemSpan(1)
                                        }
                                    },
                                ) { _, entry ->
                                    when (entry) {
                                        is WallpaperGridEntry.NativeAdSlot -> {
                                            if (canRequestAds) {
                                                Box(
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .padding(vertical = 8.dp)
                                                        .heightIn(min = 216.dp)
                                                        .wrapContentHeight(),
                                                ) {
                                                    NativeAdCard(
                                                        style = NativeAdStyle.GRID_CARD,
                                                        slotKey = "search_results_${entry.slotKey}",
                                                        nativeAdManager = resolvedAdManager,
                                                        requestEnabled = true,
                                                        containerColor = SearchNativeAdBg,
                                                        border = BorderStroke(1.dp, SearchNativeAdBorder),
                                                        modifier = Modifier
                                                            .fillMaxWidth()
                                                            .wrapContentHeight(),
                                                    )
                                                }
                                            }
                                        }


                                        is WallpaperGridEntry.WallpaperItem -> {
                                            val wallpaper = entry.wallpaper
                                            val isFav by remember(wallpaper.id, favoriteIdsState) {
                                                derivedStateOf { wallpaper.id in favoriteIdsState.value }
                                            }
                                            WallpaperStaggeredCard(
                                                wallpaper = wallpaper,
                                                staggeredRatio = 9f / 16f,
                                                isFavorite = isFav,
                                                compactMode = true,
                                                sharedShimmerOffset = sharedShimmerOffset,
                                                onClick = {
                                                    focusManager.clearFocus()
                                                    onOpenResultWallpaper(distinctSearchResults, entry.originalIndex)
                                                },
                                                onToggleFavorite = { onToggleFavorite(wallpaper) },
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }


            // Local SnackbarHost for Recent Clear + Undo
            SnackbarHost(
                hostState = snackbarHostState,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(horizontal = 12.dp, vertical = 8.dp),
            ) { data ->
                Snackbar(
                    snackbarData = data,
                    containerColor = SearchSurface2,
                    contentColor = SearchTextPrimary,
                    actionColor = SearchAccent,
                )
            }
        }
    }
}


private fun Modifier.searchBleedHorizontal(padding: Dp): Modifier = this.layout { measurable, constraints ->
    val extraPx = padding.roundToPx()
    val expandedWidth = if (constraints.hasBoundedWidth) {
        constraints.maxWidth + extraPx * 2
    } else {
        constraints.maxWidth
    }
    val placeable = measurable.measure(
        constraints.copy(
            minWidth = if (constraints.hasBoundedWidth) expandedWidth else constraints.minWidth,
            maxWidth = expandedWidth,
        ),
    )
    layout(constraints.maxWidth, placeable.height) {
        placeable.placeRelative(x = -extraPx, y = 0)
    }
}
