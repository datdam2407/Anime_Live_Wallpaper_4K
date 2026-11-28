package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed as lazyRowItemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridItemSpan
import androidx.compose.foundation.lazy.staggeredgrid.itemsIndexed
import androidx.compose.foundation.lazy.staggeredgrid.rememberLazyStaggeredGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.PlayCircleFilled
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.FloatingActionButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.request.CachePolicy
import coil.request.ImageRequest
import coil.size.Precision
import coil.size.Scale
import com.kuroanimelivewallpapers.app.R
import com.example.ads.AdMobConstants
import com.example.ads.NativeAdCard
import com.example.ads.NativeAdStyle
import com.example.ads.WallpaperGridEntry
import com.example.ads.buildFeedWithNativeAds
import com.example.domain.model.AppWallpaper
import com.example.domain.model.DoubleFilterMode
import com.example.domain.model.DoubleWallpaperItem
import com.example.domain.model.HomeTab
import com.example.domain.model.LiveSearchSuggestion
import com.example.domain.model.PopularSeriesItem
import com.example.domain.model.StaticCatalogFacets
import com.example.domain.model.WallpaperFilter
import com.example.ui.components.FilterBottomSheet
import com.example.ui.components.LiveCatalogFilterSection
import com.example.ui.components.SearchSuggestionStrip
import com.example.ui.components.ShimmerBox
import com.example.ui.components.WallpaperStaggeredCard
import com.example.ui.state.FeedStatus
import com.example.ui.state.HomeUiState
import com.example.ui.theme.CrimsonBlade
import com.example.ui.theme.CyberCyan
import com.example.ui.theme.HairlineBorder
import com.example.ui.theme.InkMuted
import com.example.ui.theme.InkWhite
import com.example.ui.theme.ObsidianSurface
import com.example.ui.theme.ObsidianSurfaceElevated
import com.example.ui.theme.ObsidianSurfaceHighest
import com.example.ui.theme.ObsidianVoid
import com.example.ui.theme.PremiumGold
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    uiState: HomeUiState,
    staticFacets: StaticCatalogFacets = StaticCatalogFacets(),
    favoriteIdsState: State<Set<String>>,
    onSearchInputChange: (String) -> Unit,
    onSubmitSearch: () -> Unit,
    onSelectSuggestion: (LiveSearchSuggestion) -> Unit,
    onSelectTrendingTopic: (String) -> Unit,
    onToggleStaticCategory: (String) -> Unit = {},
    onToggleStaticTag: (String) -> Unit = {},
    onClearStaticFilters: () -> Unit = {},
    onToggleLiveCategory: (String) -> Unit = {},
    onToggleLiveTag: (String) -> Unit = {},
    onClearLiveFilters: () -> Unit = {},
    onSelectTab: (Boolean) -> Unit,
    onSelectHomeTab: (HomeTab) -> Unit = { tab -> onSelectTab(tab == HomeTab.LIVE) },
    onSelectPopularSeries: (String?) -> Unit = {},
    onApplyFilter: (WallpaperFilter) -> Unit,
    onRefresh: () -> Unit,
    onLoadMore: () -> Unit,
    onOpenDetail: (Int) -> Unit,
    onOpenFeaturedWallpaper: (AppWallpaper) -> Unit = {},
    onToggleFavorite: (AppWallpaper) -> Unit,
    doubleWallpapers: List<DoubleWallpaperItem> = emptyList(),
    isDoubleLoading: Boolean = false,
    onSelectDoubleFilterMode: (DoubleFilterMode) -> Unit = {},
    onOpenDoubleDetail: (DoubleWallpaperItem) -> Unit = {},
    scrollToTopTick: Int = 0,
    modifier: Modifier = Modifier,
) {
    var showFilterSheet by remember { mutableStateOf(false) }
    val focusManager = LocalFocusManager.current

    if (showFilterSheet) {
        FilterBottomSheet(
            currentFilter = uiState.filter,
            onDismiss = { showFilterSheet = false },
            onApply = onApplyFilter,
        )
    }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .background(ObsidianVoid),
    ) {
        val columnCount = when {
            maxWidth >= 840.dp -> 4
            maxWidth >= 600.dp -> 3
            else -> 2
        }

        Column(modifier = Modifier.fillMaxSize()) {
            // Header: Search Bar + Filter Icon
            HomeSearchHeader(
                query = uiState.searchInput,
                isLiveTab = uiState.isLiveTab,
                activeFilterLabel = uiState.filter.resolution.label,
                onQueryChange = onSearchInputChange,
                onSearch = {
                    focusManager.clearFocus()
                    onSubmitSearch()
                },
                onClear = {
                    onSearchInputChange("")
                },
                onOpenFilter = { showFilterSheet = true },
            )

            // Instant Search Autocomplete Suggestions (Category / Series / #Tag / Title)
            SearchSuggestionStrip(
                suggestions = uiState.searchSuggestions,
                onSelectSuggestion = { suggestion ->
                    focusManager.clearFocus()
                    onSelectSuggestion(suggestion)
                },
            )

            // Horizontal scrollable 7-tab bar (WallCraft style)
            HomeTabBar(
                selectedTab = uiState.selectedTab,
                onSelectTab = onSelectHomeTab,
                modifier = Modifier.fillMaxWidth(),
            )

            val gridEntries = remember(uiState.feedStatus) {
                val items = (uiState.feedStatus as? FeedStatus.Success)?.items.orEmpty()
                if (items.isEmpty()) {
                    emptyList()
                } else {
                    buildFeedWithNativeAds(
                        wallpapers = items,
                        interval = AdMobConstants.GRID_NATIVE_AD_INTERVAL,
                    )
                }
            }

            val gridState = rememberLazyStaggeredGridState()
            var lastHandledFeedScrollSignal by rememberSaveable { mutableIntStateOf(uiState.scrollToTopSignal) }
            var lastHandledNavScrollTick by rememberSaveable { mutableIntStateOf(scrollToTopTick) }

            // Snap cleanly to the top whenever the user switches 4K Artworks <-> Live Wallpapers,
            // searches, picks a category/#tag/filter, or refreshes. Back-from-Detail preserves position.
            LaunchedEffect(uiState.scrollToTopSignal) {
                if (uiState.scrollToTopSignal != lastHandledFeedScrollSignal) {
                    lastHandledFeedScrollSignal = uiState.scrollToTopSignal
                    if (gridState.firstVisibleItemIndex > 0 || gridState.firstVisibleItemScrollOffset > 0) {
                        gridState.scrollToItem(0, 0)
                    }
                }
            }

            // Return to top when the user taps the Discover tab in bottom navigation or navigation rail.
            LaunchedEffect(scrollToTopTick) {
                if (scrollToTopTick != lastHandledNavScrollTick) {
                    lastHandledNavScrollTick = scrollToTopTick
                    if (gridState.firstVisibleItemIndex > 0 || gridState.firstVisibleItemScrollOffset > 0) {
                        if (gridState.firstVisibleItemIndex <= 15) {
                            gridState.animateScrollToItem(0)
                        } else {
                            gridState.scrollToItem(0, 0)
                        }
                    }
                }
            }

            val currentFeedCountState = rememberUpdatedState(
                (uiState.feedStatus as? FeedStatus.Success)?.items?.size ?: 0,
            )
            val canLoadMoreState = rememberUpdatedState(uiState.hasMore && !uiState.isLoadingMore)
            var lastLoadMoreTriggeredAtCount by remember(
                uiState.selectedTab,
                uiState.selectedPopularSeriesKey,
                uiState.activeQuery,
                uiState.isLiveTab,
                uiState.liveFilter,
                uiState.staticFilter,
                uiState.filter,
            ) {
                mutableIntStateOf(-1)
            }

            LaunchedEffect(uiState.isRefreshing) {
                if (uiState.isRefreshing) {
                    lastLoadMoreTriggeredAtCount = -1
                }
            }

            LaunchedEffect(
                gridState,
                uiState.selectedTab,
                uiState.selectedPopularSeriesKey,
                uiState.activeQuery,
                uiState.isLiveTab,
                uiState.liveFilter,
                uiState.staticFilter,
                uiState.filter,
            ) {
                snapshotFlow {
                    val layoutInfo = gridState.layoutInfo
                    val totalItems = layoutInfo.totalItemsCount
                    val lastVisibleIndex = layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1
                    val feedCount = currentFeedCountState.value
                    val canLoadMore = canLoadMoreState.value
                    canLoadMore &&
                        feedCount > 0 &&
                        totalItems > 0 &&
                        lastVisibleIndex >= totalItems - 12 &&
                        lastLoadMoreTriggeredAtCount != feedCount
                }
                    .distinctUntilChanged()
                    .collect { shouldTrigger ->
                        if (shouldTrigger) {
                            lastLoadMoreTriggeredAtCount = currentFeedCountState.value
                            onLoadMore()
                        }
                    }
            }

            val coroutineScope = rememberCoroutineScope()
            val showScrollToTop by remember(gridState) {
                derivedStateOf { gridState.firstVisibleItemIndex > 15 }
            }

            val pullToRefreshState = rememberPullToRefreshState()

            // Body: Dedicated Double VerticalPager (no PullToRefreshBox) OR Pull-to-Refresh Staggered Grid
            if (uiState.selectedTab == HomeTab.DOUBLE) {
                val effectiveDoubleItems = uiState.doubleWallpapers.ifEmpty { doubleWallpapers }
                DoubleWallpapersFeed(
                    items = effectiveDoubleItems,
                    isLoading = isDoubleLoading,
                    selectedMode = uiState.doubleFilterMode,
                    onSelectMode = onSelectDoubleFilterMode,
                    onItemClick = onOpenDoubleDetail,
                    onRetry = onRefresh,
                    scrollToTopSignal = uiState.scrollToTopSignal,
                    scrollToTopTick = scrollToTopTick,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                )
            } else {
                PullToRefreshBox(
                    isRefreshing = uiState.isRefreshing,
                    onRefresh = onRefresh,
                    state = pullToRefreshState,
                    indicator = {
                        PullToRefreshDefaults.Indicator(
                            state = pullToRefreshState,
                            isRefreshing = uiState.isRefreshing,
                            containerColor = ObsidianSurfaceElevated,
                            color = if (uiState.isLiveTab) PremiumGold else CrimsonBlade,
                            modifier = Modifier.align(Alignment.TopCenter),
                        )
                    },
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .testTag("home_pull_to_refresh"),
                ) {
                LazyVerticalStaggeredGrid(
                    state = gridState,
                    columns = StaggeredGridCells.Fixed(columnCount),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 24.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalItemSpacing = 12.dp,
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag("home_staggered_grid"),
                ) {
                // 5 vertical highlight cards on ONE single row (ONLY when on Discover tab)
                if (uiState.selectedTab == HomeTab.DISCOVER) {
                    item(key = "home_highlight_strip", span = StaggeredGridItemSpan.FullLine) {
                        val artworksCover = staticFacets.featuredCarousel.firstOrNull()
                            ?.let { it.thumbnailUrl.ifBlank { it.imageUrl } }
                            ?: uiState.trendingBanners.firstOrNull()?.thumbnailUrl
                        val doubleCover = uiState.doubleWallpapers.ifEmpty { doubleWallpapers }
                            .firstOrNull()
                            ?.let { it.lockThumbUrl.ifBlank { it.lockFullUrl } }
                        val highlightCards = remember(
                            artworksCover,
                            uiState.liveHighlightCoverUrl,
                            doubleCover,
                            staticFacets.aiArtCoverUrl,
                        ) {
                            listOf(
                                HomeHighlightItem(HomeTab.ARTWORKS, artworksCover),
                                HomeHighlightItem(HomeTab.LIVE, uiState.liveHighlightCoverUrl),
                                HomeHighlightItem(HomeTab.DOUBLE, doubleCover),
                                HomeHighlightItem(HomeTab.PARALLAX, null),
                                HomeHighlightItem(HomeTab.AI_ART, staticFacets.aiArtCoverUrl),
                            )
                        }
                        HomeHighlightStrip(
                            items = highlightCards,
                            onSelectTab = onSelectHomeTab,
                        )
                    }
                }

                // Artworks tab: Popular Series pill strip + Refresh button (no Category chips)
                if (uiState.selectedTab == HomeTab.ARTWORKS) {
                    item(key = "home_artworks_popular_series_bar", span = StaggeredGridItemSpan.FullLine) {
                        ArtworksPopularSeriesBar(
                            popularSeries = staticFacets.popularSeries,
                            selectedSeriesKey = uiState.selectedPopularSeriesKey,
                            onSelectSeries = { key ->
                                focusManager.clearFocus()
                                onSelectPopularSeries(key)
                            },
                            onRefresh = onRefresh,
                        )
                    }
                }

                // Live tab: preserve existing LiveCatalogFilterSection untouched
                if (uiState.selectedTab == HomeTab.LIVE) {
                    item(key = "home_catalog_filter_section", span = StaggeredGridItemSpan.FullLine) {
                        val currentResultCount = (uiState.feedStatus as? FeedStatus.Success)?.items?.size
                        LiveCatalogFilterSection(
                            filterState = uiState.liveFilter,
                            facets = uiState.liveCatalogFacets,
                            resultCount = uiState.liveTotalCount ?: currentResultCount,
                            onToggleCategory = { category ->
                                focusManager.clearFocus()
                                onToggleLiveCategory(category)
                            },
                            onToggleTag = { tagQuery ->
                                focusManager.clearFocus()
                                onToggleLiveTag(tagQuery)
                            },
                            onClearFilter = {
                                focusManager.clearFocus()
                                onClearLiveFilters()
                            },
                            onRefresh = onRefresh,
                        )
                    }
                }

                if (!uiState.bannerMessage.isNullOrBlank()) {
                    item(span = StaggeredGridItemSpan.FullLine) {
                        RateLimitBanner(message = uiState.bannerMessage)
                    }
                }

                when (val status = uiState.feedStatus) {
                    FeedStatus.Loading -> {
                        val shimmerRatio = if (uiState.isLiveTab) 0.58f else 0.66f
                        items(8) {
                            ShimmerBox(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .aspectRatio(shimmerRatio)
                                    .clip(RoundedCornerShape(18.dp)),
                            )
                        }
                    }

                    is FeedStatus.Error -> {
                        item(span = StaggeredGridItemSpan.FullLine) {
                            EmptyFeedCard(
                                message = status.message,
                                isLive = uiState.isLiveTab,
                                onRetry = onRefresh,
                                onBrowseAll = {
                                    when (uiState.selectedTab) {
                                        HomeTab.LIVE -> onClearLiveFilters()
                                        HomeTab.ARTWORKS -> onClearStaticFilters()
                                        else -> onSelectHomeTab(HomeTab.ARTWORKS)
                                    }
                                },
                            )
                        }
                    }

                    is FeedStatus.Success -> {
                        if (gridEntries.isEmpty()) {
                            item(span = StaggeredGridItemSpan.FullLine) {
                                if (uiState.selectedTab.isComingSoonPlaceholder) {
                                    ComingSoonTabCard(
                                        tab = uiState.selectedTab,
                                        onExploreArtworks = { onSelectHomeTab(HomeTab.ARTWORKS) },
                                    )
                                } else {
                                    EmptyFeedCard(
                                        message = if (uiState.selectedTab == HomeTab.AI_ART) {
                                            "No AI Art wallpapers found in the current catalog yet."
                                        } else {
                                            "No wallpapers match this tab right now."
                                        },
                                        isLive = uiState.isLiveTab,
                                        onRetry = onRefresh,
                                        onBrowseAll = { onSelectHomeTab(HomeTab.ARTWORKS) },
                                    )
                                }
                            }
                        } else {
                        itemsIndexed(
                            items = gridEntries,
                            key = { _, entry ->
                                when (entry) {
                                    is WallpaperGridEntry.WallpaperItem -> entry.wallpaper.id
                                    is WallpaperGridEntry.NativeAdSlot -> entry.slotKey
                                }
                            },
                            span = { _, entry ->
                                when (entry) {
                                    is WallpaperGridEntry.NativeAdSlot -> StaggeredGridItemSpan.FullLine
                                    is WallpaperGridEntry.WallpaperItem -> StaggeredGridItemSpan.SingleLane
                                }
                            },
                        ) { _, entry ->
                            when (entry) {
                                is WallpaperGridEntry.NativeAdSlot -> {
                                    NativeAdCard(
                                        style = NativeAdStyle.GRID_CARD,
                                        slotKey = entry.slotKey,
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                }

                                is WallpaperGridEntry.WallpaperItem -> {
                                    val index = entry.originalIndex
                                    val wallpaper = entry.wallpaper
                                    // Uniform card dimensions across each feed for clean visual alignment:
                                    // Live Wallpapers: uniform 0.58f (9:15.5 phone portrait);
                                    // 4K Artworks: uniform 0.66f (2:3 showcase frame).
                                    val uniformCardRatio = if (wallpaper.isLive) 0.58f else 0.66f
                                    val isFavorite by remember(wallpaper.id, favoriteIdsState) {
                                        derivedStateOf { wallpaper.id in favoriteIdsState.value }
                                    }
                                    WallpaperStaggeredCard(
                                        wallpaper = wallpaper,
                                        staggeredRatio = uniformCardRatio,
                                        isFavorite = isFavorite,
                                        onClick = { onOpenDetail(index) },
                                        onToggleFavorite = { onToggleFavorite(wallpaper) },
                                    )
                                }
                            }
                        }

                        if (uiState.isLoadingMore || uiState.hasMore) {
                            item(span = StaggeredGridItemSpan.FullLine) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 8.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    if (uiState.isLoadingMore) {
                                        androidx.compose.material3.CircularProgressIndicator(
                                            color = CrimsonBlade,
                                            modifier = Modifier.size(28.dp),
                                        )
                                    } else {
                                        Button(
                                            onClick = onLoadMore,
                                            colors = ButtonDefaults.buttonColors(
                                                containerColor = ObsidianSurfaceElevated,
                                                contentColor = InkWhite,
                                            ),
                                            shape = RoundedCornerShape(14.dp),
                                        ) {
                                            Text("Load More Wallpapers")
                                        }
                                    }
                                }
                            }
                        }
                        }
                    }
                }
                }

                // Top-Center "Scroll to Top" Floating Action Button when deep in the feed (> 15 items)
                androidx.compose.animation.AnimatedVisibility(
                    visible = showScrollToTop,
                    enter = fadeIn() + slideInVertically { -it },
                    exit = fadeOut() + slideOutVertically { -it },
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(top = 12.dp),
                ) {
                    FloatingActionButton(
                        onClick = {
                            coroutineScope.launch {
                                gridState.animateScrollToItem(0)
                            }
                        },
                        shape = CircleShape,
                        containerColor = ObsidianSurfaceElevated.copy(alpha = 0.94f),
                        contentColor = CrimsonBlade,
                        elevation = FloatingActionButtonDefaults.elevation(
                            defaultElevation = 8.dp,
                            pressedElevation = 12.dp,
                        ),
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .border(1.dp, CrimsonBlade.copy(alpha = 0.55f), CircleShape)
                            .testTag("scroll_to_top_fab"),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.ArrowUpward,
                            contentDescription = "Scroll to top",
                            modifier = Modifier.size(22.dp),
                        )
                    }
                }
                }
            }
        }
    }
}

@Composable
private fun HomeSearchHeader(
    query: String,
    isLiveTab: Boolean,
    activeFilterLabel: String,
    onQueryChange: (String) -> Unit,
    onSearch: () -> Unit,
    onClear: () -> Unit,
    onOpenFilter: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        val brandName = stringResource(id = R.string.home_brand_name)
        val brandText = remember(brandName) {
            buildAnnotatedString {
                if (brandName.length >= 4) {
                    withStyle(SpanStyle(color = InkWhite)) {
                        append(brandName.substring(0, 2))
                    }
                    withStyle(SpanStyle(color = CrimsonBlade)) {
                        append(brandName.substring(2))
                    }
                } else {
                    withStyle(SpanStyle(color = InkWhite)) {
                        append(brandName)
                    }
                }
            }
        }
        Text(
            text = brandText,
            style = MaterialTheme.typography.titleMedium.copy(
                fontWeight = FontWeight.Black,
                fontSize = 18.sp,
                letterSpacing = 1.5.sp,
            ),
            maxLines = 1,
            softWrap = false,
            modifier = Modifier.testTag("home_brand_kuro"),
        )

        Row(
            modifier = Modifier
                .weight(1f)
                .height(48.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(ObsidianSurfaceElevated)
                .border(
                    width = 1.dp,
                    color = if (isLiveTab) PremiumGold.copy(alpha = 0.35f) else HairlineBorder,
                    shape = RoundedCornerShape(16.dp),
                )
                .padding(start = 14.dp, end = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = Icons.Rounded.Search,
                contentDescription = "Search anime",
                tint = if (isLiveTab) PremiumGold else CrimsonBlade,
                modifier = Modifier.size(20.dp),
            )
            Spacer(modifier = Modifier.width(10.dp))
            Box(modifier = Modifier.weight(1f)) {
                if (query.isEmpty()) {
                    Text(
                        text = stringResource(
                            id = if (isLiveTab) R.string.search_hint_live else R.string.search_hint,
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                        color = InkMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                BasicTextField(
                    value = query,
                    onValueChange = onQueryChange,
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodyLarge.copy(color = InkWhite),
                    cursorBrush = SolidColor(if (isLiveTab) PremiumGold else CrimsonBlade),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { onSearch() }),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("home_search_input"),
                )
            }
            if (query.isNotEmpty()) {
                IconButton(
                    onClick = onClear,
                    modifier = Modifier
                        .size(40.dp)
                        .testTag("home_search_clear"),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "Clear search",
                        tint = InkMuted,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }

        FilledTonalIconButton(
            onClick = onOpenFilter,
            colors = IconButtonDefaults.filledTonalIconButtonColors(
                containerColor = ObsidianSurfaceElevated,
                contentColor = InkWhite,
            ),
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier
                .size(48.dp)
                .border(1.dp, HairlineBorder, RoundedCornerShape(16.dp))
                .testTag("filter_button"),
        ) {
            Icon(
                imageVector = Icons.Rounded.Tune,
                contentDescription = "Open quality filter ($activeFilterLabel)",
                tint = CyberCyan,
            )
        }
    }
}

private data class HomeHighlightItem(
    val tab: HomeTab,
    val coverUrl: String?,
)

@Composable
private fun HomeTabBar(
    selectedTab: HomeTab,
    onSelectTab: (HomeTab) -> Unit,
    modifier: Modifier = Modifier,
) {
    val tabs = remember { HomeTab.entries }
    val listState = rememberLazyListState()

    LaunchedEffect(selectedTab) {
        val index = tabs.indexOf(selectedTab)
        if (index >= 0) {
            listState.animateScrollToItem(index = (index - 1).coerceAtLeast(0))
        }
    }

    LazyRow(
        state = listState,
        contentPadding = PaddingValues(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(20.dp),
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .height(48.dp)
            .testTag("home_tab_bar"),
    ) {
        lazyRowItemsIndexed(
            items = tabs,
            key = { _, tab -> tab.name },
        ) { _, tab ->
            val selected = tab == selectedTab
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .clickable { onSelectTab(tab) }
                    .padding(horizontal = 4.dp)
                    .testTag("home_tab_${tab.name.lowercase()}"),
            ) {
                Text(
                    text = tab.label,
                    style = MaterialTheme.typography.labelLarge.copy(
                        fontSize = if (selected) 15.sp else 14.sp,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                    ),
                    color = if (selected) InkWhite else InkMuted,
                    maxLines = 1,
                    softWrap = false,
                )
                Spacer(modifier = Modifier.height(5.dp))
                Box(
                    modifier = Modifier
                        .height(3.dp)
                        .width(if (selected) 26.dp else 0.dp)
                        .clip(RoundedCornerShape(50))
                        .background(
                            if (selected) {
                                Brush.horizontalGradient(
                                    colors = listOf(CrimsonBlade, Color(0xFFFF4D8D)),
                                )
                            } else {
                                SolidColor(Color.Transparent)
                            },
                        ),
                )
            }
        }
    }
}

@Composable
private fun HomeHighlightStrip(
    items: List<HomeHighlightItem>,
    onSelectTab: (HomeTab) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val cardWidthPx = with(density) { 80.dp.roundToPx().coerceAtLeast(160) }
    val cardHeightPx = with(density) { 130.dp.roundToPx().coerceAtLeast(260) }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = 2.dp, bottom = 4.dp)
            .testTag("home_highlight_strip"),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        items.forEach { item ->
            val shape = RoundedCornerShape(12.dp)
            Box(
                modifier = Modifier
                    .weight(1f)
                    .aspectRatio(0.62f)
                    .clip(shape)
                    .background(ObsidianSurfaceElevated)
                    .border(1.dp, HairlineBorder, shape)
                    .clickable { onSelectTab(item.tab) }
                    .testTag("highlight_card_${item.tab.name.lowercase()}"),
            ) {
                val url = item.coverUrl?.takeIf { it.isNotBlank() }
                if (url != null) {
                    val request = remember(url, cardWidthPx, cardHeightPx) {
                        ImageRequest.Builder(context)
                            .data(url)
                            .size(cardWidthPx, cardHeightPx)
                            .precision(Precision.INEXACT)
                            .scale(Scale.FILL)
                            .memoryCachePolicy(CachePolicy.ENABLED)
                            .diskCachePolicy(CachePolicy.ENABLED)
                            .crossfade(150)
                            .build()
                    }
                    AsyncImage(
                        model = request,
                        contentDescription = "${item.tab.label} wallpapers",
                        contentScale = ContentScale.Crop,
                        filterQuality = FilterQuality.Medium,
                        placeholder = painterResource(id = R.drawable.img_splash_bg),
                        error = painterResource(id = R.drawable.img_splash_bg),
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    Image(
                        painter = painterResource(id = R.drawable.img_splash_bg),
                        contentDescription = "${item.tab.label} wallpapers",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                }

                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                0.0f to Color.Transparent,
                                0.45f to Color.Black.copy(alpha = 0.14f),
                                1.0f to Color.Black.copy(alpha = 0.88f),
                            ),
                        ),
                )

                Text(
                    text = item.tab.label.uppercase(),
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontSize = 9.5.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 0.3.sp,
                    ),
                    color = InkWhite,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Clip,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .padding(horizontal = 3.dp, vertical = 7.dp),
                )
            }
        }
    }
}

@Composable
private fun ArtworksPopularSeriesBar(
    popularSeries: List<PopularSeriesItem>,
    selectedSeriesKey: String?,
    onSelectSeries: (String?) -> Unit,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val thumbSizePx = with(density) { 20.dp.roundToPx().coerceAtLeast(48) }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp)
            .testTag("artworks_popular_series_bar"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        LazyRow(
            modifier = Modifier.weight(1f),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            item(key = "popular_series_all") {
                val allSelected = selectedSeriesKey == null
                Surface(
                    onClick = { onSelectSeries(null) },
                    shape = RoundedCornerShape(50),
                    color = if (allSelected) CrimsonBlade else ObsidianSurfaceElevated,
                    border = BorderStroke(
                        width = 1.dp,
                        color = if (allSelected) CrimsonBlade else HairlineBorder,
                    ),
                    modifier = Modifier.testTag("artworks_series_chip_all"),
                ) {
                    Box(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "All",
                            style = MaterialTheme.typography.labelMedium.copy(
                                fontWeight = if (allSelected) FontWeight.Bold else FontWeight.Medium,
                            ),
                            color = if (allSelected) InkWhite else InkMuted,
                            maxLines = 1,
                        )
                    }
                }
            }

            items(
                items = popularSeries,
                key = { it.normalizedKey },
            ) { series ->
                val isSelected = selectedSeriesKey.equals(series.normalizedKey, ignoreCase = true)
                val thumbRequest = remember(series.thumbnailUrl, thumbSizePx) {
                    ImageRequest.Builder(context)
                        .data(series.thumbnailUrl)
                        .size(thumbSizePx, thumbSizePx)
                        .precision(Precision.INEXACT)
                        .scale(Scale.FILL)
                        .memoryCachePolicy(CachePolicy.ENABLED)
                        .diskCachePolicy(CachePolicy.ENABLED)
                        .build()
                }
                Surface(
                    onClick = { onSelectSeries(series.normalizedKey) },
                    shape = RoundedCornerShape(50),
                    color = if (isSelected) CrimsonBlade else ObsidianSurfaceElevated,
                    border = BorderStroke(
                        width = 1.dp,
                        color = if (isSelected) CrimsonBlade else HairlineBorder,
                    ),
                    modifier = Modifier.testTag("artworks_series_chip_${series.normalizedKey}"),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(start = 6.dp, end = 12.dp, top = 6.dp, bottom = 6.dp),
                    ) {
                        AsyncImage(
                            model = thumbRequest,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            placeholder = painterResource(id = R.drawable.img_splash_bg),
                            error = painterResource(id = R.drawable.img_splash_bg),
                            modifier = Modifier
                                .size(20.dp)
                                .clip(CircleShape)
                                .background(ObsidianSurface),
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = series.displayName,
                            style = MaterialTheme.typography.labelMedium.copy(
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                            ),
                            color = if (isSelected) InkWhite else InkWhite.copy(alpha = 0.86f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.widthIn(max = 115.dp),
                        )
                    }
                }
            }
        }

        FilledTonalIconButton(
            onClick = onRefresh,
            colors = IconButtonDefaults.filledTonalIconButtonColors(
                containerColor = ObsidianSurfaceElevated,
                contentColor = InkWhite,
            ),
            shape = CircleShape,
            modifier = Modifier
                .size(48.dp)
                .border(1.dp, HairlineBorder, CircleShape)
                .testTag("artworks_series_refresh_button"),
        ) {
            Icon(
                imageVector = Icons.Rounded.Refresh,
                contentDescription = "Refresh artworks",
                tint = CyberCyan,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

@Composable
private fun ComingSoonTabCard(
    tab: HomeTab,
    onExploreArtworks: () -> Unit,
) {
    Surface(
        color = ObsidianSurface,
        shape = RoundedCornerShape(22.dp),
        border = BorderStroke(1.dp, HairlineBorder),
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 24.dp)
            .testTag("coming_soon_tab_${tab.name.lowercase()}"),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp, vertical = 32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(
                modifier = Modifier
                    .size(56.dp)
                    .clip(CircleShape)
                    .background(CrimsonBlade.copy(alpha = 0.16f))
                    .border(1.dp, CrimsonBlade.copy(alpha = 0.55f), CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Rounded.Layers,
                    contentDescription = null,
                    tint = CrimsonBlade,
                    modifier = Modifier.size(28.dp),
                )
            }
            Spacer(modifier = Modifier.height(14.dp))
            Surface(
                color = CrimsonBlade.copy(alpha = 0.18f),
                shape = RoundedCornerShape(50),
                border = BorderStroke(1.dp, CrimsonBlade.copy(alpha = 0.5f)),
            ) {
                Text(
                    text = stringResource(id = R.string.home_coming_soon_badge),
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 1.sp,
                    ),
                    color = InkWhite,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                )
            }
            Spacer(modifier = Modifier.height(12.dp))
            Text(
                text = stringResource(id = R.string.home_coming_soon_title, tab.label),
                style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                color = InkWhite,
                textAlign = TextAlign.Center,
            )
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = stringResource(id = R.string.home_coming_soon_body, tab.label),
                style = MaterialTheme.typography.bodyMedium,
                color = InkMuted,
                textAlign = TextAlign.Center,
            )
            Spacer(modifier = Modifier.height(20.dp))
            Button(
                onClick = onExploreArtworks,
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = CrimsonBlade,
                    contentColor = InkWhite,
                ),
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("coming_soon_explore_btn"),
            ) {
                Icon(
                    imageVector = Icons.Rounded.AutoAwesome,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = stringResource(id = R.string.home_coming_soon_cta),
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
    }
}

@Composable
private fun RateLimitBanner(message: String) {
    Surface(
        color = CrimsonBlade.copy(alpha = 0.14f),
        shape = RoundedCornerShape(14.dp),
        border = androidx.compose.foundation.BorderStroke(1.dp, CrimsonBlade.copy(alpha = 0.45f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
        ) {
            Icon(
                imageVector = Icons.Rounded.WarningAmber,
                contentDescription = null,
                tint = CrimsonBlade,
                modifier = Modifier.size(18.dp),
            )
            Spacer(modifier = Modifier.width(10.dp))
            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                color = InkWhite,
            )
        }
    }
}

@Composable
private fun EmptyFeedCard(
    message: String,
    isLive: Boolean,
    onRetry: () -> Unit,
    onBrowseAll: () -> Unit,
) {
    Surface(
        color = ObsidianSurfaceElevated,
        shape = RoundedCornerShape(22.dp),
        border = androidx.compose.foundation.BorderStroke(1.dp, HairlineBorder),
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 12.dp),
    ) {
        Column(
            modifier = Modifier.padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Icon(
                imageVector = if (isLive) Icons.Rounded.PlayCircleFilled else Icons.Rounded.Image,
                contentDescription = null,
                tint = CrimsonBlade,
                modifier = Modifier.size(44.dp),
            )
            Spacer(modifier = Modifier.height(12.dp))
            Text(
                text = message,
                style = MaterialTheme.typography.bodyLarge,
                color = InkWhite,
                textAlign = TextAlign.Center,
            )
            Spacer(modifier = Modifier.height(16.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(
                    onClick = onBrowseAll,
                    colors = ButtonDefaults.buttonColors(containerColor = CrimsonBlade),
                ) {
                    Text("Hot Anime", color = InkWhite)
                }
                Button(
                    onClick = onRetry,
                    colors = ButtonDefaults.buttonColors(containerColor = ObsidianSurfaceHighest),
                ) {
                    Text("Retry", color = InkWhite)
                }
            }
        }
    }
}
