package com.example.ui.screens

import android.app.ActivityManager
import android.content.Context
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed as lazyRowItemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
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
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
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
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.painter.ColorPainter
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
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
import kotlin.math.roundToInt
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
import com.example.ads.rememberRemoteAdConfig
import com.example.core.util.UserFacingErrorMapper
import com.example.domain.model.AppWallpaper
import com.example.domain.model.DoubleFilterMode
import com.example.domain.model.DoubleWallpaperItem
import com.example.domain.model.HomeTab
import com.example.domain.model.LiveCatalogFacets
import com.example.domain.model.LiveFilterState
import com.example.domain.model.LiveSearchSuggestion
import com.example.domain.model.MatchingFilterTab
import com.example.domain.model.MatchingWallpaperItem
import com.example.domain.model.PopularSeriesItem
import com.example.domain.model.SpatialWallpaperItem
import com.example.domain.model.StaticCatalogFacets
import com.example.domain.model.StaticFilterState
import com.example.domain.model.WallpaperFilter
import com.example.ui.components.LiveCatalogFilterSection
import com.example.ui.components.ShimmerBox
import com.example.ui.components.WallpaperStaggeredCard
import com.example.ui.components.rememberSharedShimmerOffset
import com.example.ui.state.FeedStatus
import com.example.ui.state.HomeUiState
import com.example.ui.theme.CrimsonBlade
import com.example.ui.theme.CyberCyan
import com.example.ui.theme.HairlineBorder
import com.example.ui.theme.InkMuted
import com.example.ui.theme.InkWhite
import com.example.ui.theme.KuroIcons
import com.example.ui.theme.ObsidianSurface
import com.example.ui.theme.ObsidianSurfaceElevated
import com.example.ui.theme.ObsidianSurfaceHighest
import com.example.ui.theme.ObsidianVoid
import com.example.ui.theme.PremiumGold
import kotlinx.coroutines.delay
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
    onOpenDrawer: () -> Unit = {},
    onRefresh: () -> Unit,
    onLoadMore: () -> Unit,
    onOpenDetail: (Int) -> Unit,
    onOpenFeaturedWallpaper: (AppWallpaper) -> Unit = {},
    onToggleFavorite: (AppWallpaper) -> Unit,
    doubleWallpapers: List<DoubleWallpaperItem> = emptyList(),
    isDoubleLoading: Boolean = false,
    doubleErrorMessage: String? = null,
    onSelectDoubleFilterMode: (DoubleFilterMode) -> Unit = {},
    onOpenDoubleDetail: (DoubleWallpaperItem) -> Unit = {},
    unlockedDoubleIds: Set<String> = emptySet(),
    onToggleDoubleFavorite: (DoubleWallpaperItem) -> Unit = {},
    matchingWallpapers: List<MatchingWallpaperItem> = emptyList(),
    isMatchingLoading: Boolean = false,
    matchingErrorMessage: String? = null,
    onSelectMatchingFilterTab: (MatchingFilterTab) -> Unit = {},
    onOpenMatchingDetail: (MatchingWallpaperItem) -> Unit = {},
    onToggleMatchingFavorite: (MatchingWallpaperItem) -> Unit = {},
    spatialWallpapers: List<SpatialWallpaperItem> = emptyList(),
    isSpatialLoading: Boolean = false,
    spatialErrorMessage: String? = null,
    onOpenSpatialDetail: (SpatialWallpaperItem) -> Unit = {},
    isRatingLoading: Boolean = false,
    ratingErrorMessage: String? = null,
    onOpenRatingWallpaper: (Int, AppWallpaper) -> Unit = { _, wallpaper -> onOpenFeaturedWallpaper(wallpaper) },
    scrollToTopTick: Int = 0,
    modifier: Modifier = Modifier,
) {
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    var headerHeightPx by remember { mutableFloatStateOf(0f) }
    var headerOffsetPx by remember { mutableFloatStateOf(0f) }
    var isSearchFocused by remember { mutableStateOf(false) }
    val isSearchActiveState = rememberUpdatedState(uiState.searchInput.isNotEmpty() || isSearchFocused)

    // Preserve collapsing header state across horizontal tab swipes;
    // only expand header automatically when search input or focus becomes active.
    LaunchedEffect(uiState.searchInput.isNotEmpty(), isSearchFocused) {
        if (uiState.searchInput.isNotEmpty() || isSearchFocused) {
            headerOffsetPx = 0f
        }
    }

    val nestedScrollConnection = remember {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (headerHeightPx <= 0f || isSearchActiveState.value) {
                    if (headerOffsetPx != 0f) headerOffsetPx = 0f
                    return Offset.Zero
                }
                val delta = available.y
                if (delta == 0f) return Offset.Zero
                val nextOffset = (headerOffsetPx + delta).coerceIn(-headerHeightPx, 0f)
                val consumedY = nextOffset - headerOffsetPx
                headerOffsetPx = nextOffset
                return Offset(0f, consumedY)
            }
        }
    }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .background(ObsidianVoid),
    ) {
        val standardColumnCount = when {
            maxWidth >= 840.dp -> 4
            maxWidth >= 600.dp -> 3
            else -> 2
        }
        val threeColumnCount = if (maxWidth >= 600.dp) 5 else 3

        val allTabs = remember { HomeTab.entries }
        val tabPagerState = rememberPagerState(
            initialPage = uiState.selectedTab.ordinal,
            pageCount = { allTabs.size },
        )
        val currentSelectedTab by rememberUpdatedState(uiState.selectedTab)

        // Independent per-tab scroll states hoisted above HorizontalPager (rememberSaveable internally)
        // so swiping across all 8 tabs and returning always preserves exact scroll positions.
        val discoverGridState = rememberLazyGridState()
        val artworksGridState = rememberLazyGridState()
        val spatialGridState = rememberLazyGridState()
        val liveGridState = rememberLazyGridState()
        val aiArtGridState = rememberLazyGridState()
        val ratingListState = rememberLazyListState()
        var doublePopularSavedPage by rememberSaveable { mutableIntStateOf(0) }
        var doubleBestSavedPage by rememberSaveable { mutableIntStateOf(0) }
        var matchingHotSavedPage by rememberSaveable { mutableIntStateOf(0) }
        var matchingNewSavedPage by rememberSaveable { mutableIntStateOf(0) }
        var matchingCoupleSavedPage by rememberSaveable { mutableIntStateOf(0) }
        var matchingTwoFriendsSavedPage by rememberSaveable { mutableIntStateOf(0) }
        var matchingThreeFriendsSavedPage by rememberSaveable { mutableIntStateOf(0) }
        val effectiveDoubleItemsAll = uiState.doubleItems.ifEmpty { doubleWallpapers }
        val effectiveMatchingItemsAll = uiState.matchingItems.ifEmpty { matchingWallpapers }
        val latestRatingListState = rememberUpdatedState(uiState.ratingItems)
        val latestOnOpenRatingWallpaper by rememberUpdatedState(onOpenRatingWallpaper)
        val stableOnRatingItemClick = remember {
            { clickedWallpaper: AppWallpaper ->
                val clickedIndex = latestRatingListState.value
                    .indexOfFirst { it.id == clickedWallpaper.id }
                    .coerceAtLeast(0)
                latestOnOpenRatingWallpaper(clickedIndex, clickedWallpaper)
            }
        }
        val activeFeedSuccessItems = (uiState.feedStatus as? FeedStatus.Success)?.items.orEmpty()
        val activeFeedErrorMessage = (uiState.feedStatus as? FeedStatus.Error)?.message
        val activeFeedIsLoading = uiState.feedStatus is FeedStatus.Loading
        val discoverHighlightSlice = remember(
            staticFacets.featuredCarousel,
            uiState.trendingBanners,
            uiState.liveHighlightCoverUrl,
            uiState.doubleWallpapers,
            doubleWallpapers,
            uiState.spatialWallpapers,
            spatialWallpapers,
            uiState.aiArtItems,
            staticFacets.aiArtCoverUrl,
        ) {
            val effectiveDoubleList = uiState.doubleWallpapers.ifEmpty { doubleWallpapers }
            val effectiveSpatialList = uiState.spatialWallpapers.ifEmpty { spatialWallpapers }
            val firstDouble = effectiveDoubleList.firstOrNull()
            DiscoverHighlightSlice(
                artworksCoverUrl = pickBrightestArtworkCover(
                    staticFacets.featuredCarousel.ifEmpty { uiState.trendingBanners },
                ),
                liveCoverUrl = uiState.liveHighlightCoverUrl,
                doubleLockCoverUrl = firstDouble?.let { it.lockThumbUrl.ifBlank { it.lockFullUrl } },
                doubleHomeCoverUrl = firstDouble?.let { it.homeThumbUrl.ifBlank { it.homeFullUrl } },
                spatialCoverUrl = pickBrightestSpatialCover(effectiveSpatialList),
                aiArtCoverUrl = uiState.aiArtItems.firstOrNull()?.let { it.thumbnailUrl.ifBlank { it.imageUrl } }
                    ?: staticFacets.aiArtCoverUrl,
            )
        }
        val activePaginationKey = remember(
            uiState.selectedTab,
            uiState.selectedPopularSeriesKey,
            uiState.activeQuery,
            uiState.isLiveTab,
            uiState.liveFilter,
            uiState.staticFilter,
            uiState.filter,
        ) {
            TabPaginationKey(
                selectedTab = uiState.selectedTab,
                selectedPopularSeriesKey = uiState.selectedPopularSeriesKey,
                activeQuery = uiState.activeQuery,
                isLiveTab = uiState.isLiveTab,
                liveFilter = uiState.liveFilter,
                staticFilter = uiState.staticFilter,
                filter = uiState.filter,
            )
        }

        // Two-way sync: HorizontalPager swipe -> ViewModel selectedTab
        LaunchedEffect(tabPagerState.settledPage) {
            val settledTab = allTabs.getOrNull(tabPagerState.settledPage) ?: return@LaunchedEffect
            if (settledTab != currentSelectedTab) {
                onSelectHomeTab(settledTab)
            }
        }

        // Two-way sync: HomeTabBar tap / highlight card tap / drawer tap -> HorizontalPager page
        LaunchedEffect(uiState.selectedTab) {
            val targetPage = uiState.selectedTab.ordinal
            if (!tabPagerState.isScrollInProgress &&
                tabPagerState.pageCount > 0 &&
                tabPagerState.currentPage != targetPage
            ) {
                tabPagerState.animateScrollToPage(targetPage.coerceIn(0, tabPagerState.pageCount - 1))
            }
        }

        Column(modifier = Modifier.fillMaxSize()) {
            // Collapsing Header: KURO Brand + Search Bar + Side Drawer Button
            // Smoothly collapses layout height & alpha on downward scroll so the 8-tab bar pins to the top.
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clipToBounds()
                    .layout { measurable, constraints ->
                        val placeable = measurable.measure(constraints)
                        val fullHeight = placeable.height
                        val clampedOffset = headerOffsetPx.coerceIn(-fullHeight.toFloat(), 0f)
                        val visibleHeight = (fullHeight + clampedOffset.roundToInt()).coerceIn(0, fullHeight)
                        layout(placeable.width, visibleHeight) {
                            placeable.placeRelative(0, clampedOffset.roundToInt())
                        }
                    },
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .onGloballyPositioned { coordinates ->
                            val measured = coordinates.size.height.toFloat()
                            if (measured > 0f && headerHeightPx != measured) {
                                headerHeightPx = measured
                            }
                        }
                        .graphicsLayer {
                            alpha = if (headerHeightPx > 0f) {
                                (1f + (headerOffsetPx / headerHeightPx)).coerceIn(0f, 1f)
                            } else {
                                1f
                            }
                        },
                ) {
                    HomeSearchHeader(
                        query = uiState.searchInput,
                        selectedTab = uiState.selectedTab,
                        isFocused = isSearchFocused,
                        onFocusChanged = { focused -> isSearchFocused = focused },
                        onQueryChange = onSearchInputChange,
                        onSearch = {
                            focusManager.clearFocus()
                            keyboardController?.hide()
                            onSubmitSearch()
                        },
                        onClear = {
                            onSearchInputChange("")
                        },
                        onOpenDrawer = {
                            focusManager.clearFocus()
                            keyboardController?.hide()
                            onOpenDrawer()
                        },
                    )
                }
            }

            // Instant Search Autocomplete Panel (#15151F dark surface inherited from SearchScreen, strictly per active tab)
            HomeInstantSuggestionsPanel(
                query = uiState.searchInput,
                suggestions = uiState.searchSuggestions,
                onSelectSuggestion = { suggestion ->
                    focusManager.clearFocus()
                    keyboardController?.hide()
                    onSelectSuggestion(suggestion)
                },
            )

            // Horizontal scrollable 8-tab bar highlighted immediately via tabPagerState.currentPage (0ms lag)
            HomeTabBar(
                selectedTabProvider = {
                    allTabs.getOrElse(tabPagerState.currentPage) { uiState.selectedTab }
                },
                onSelectTab = onSelectHomeTab,
                modifier = Modifier.fillMaxWidth(),
            )

            // Body: 8-tab HorizontalPager with shared NestedScrollConnection so the KURO + Search
            // header collapses smoothly across Discover, Artworks, 3D Spatial, Live, Double,
            // Matching, AI Art, and Rating.
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .nestedScroll(nestedScrollConnection),
            ) {
                val homeContext = LocalContext.current
                val isLowRamDevice = remember(homeContext) {
                    (homeContext.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager)?.isLowRamDevice == true
                }
                HorizontalPager(
                    state = tabPagerState,
                    beyondViewportPageCount = if (isLowRamDevice) 0 else 1,
                    key = { pageIndex -> allTabs.getOrNull(pageIndex)?.name ?: "tab_fallback_$pageIndex" },
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag("home_tab_pager"),
                ) { pageIndex ->
                    val pageTab = allTabs.getOrNull(pageIndex) ?: return@HorizontalPager
                    val isActivePage = pageTab == uiState.selectedTab
                    when (pageTab) {
                        HomeTab.DOUBLE -> {
                            val savedDoublePage = when (uiState.doubleFilterMode) {
                                DoubleFilterMode.POPULAR -> doublePopularSavedPage
                                DoubleFilterMode.BEST -> doubleBestSavedPage
                            }
                            DoubleWallpapersFeed(
                                items = effectiveDoubleItemsAll,
                                isLoading = isDoubleLoading,
                                selectedMode = uiState.doubleFilterMode,
                                onSelectMode = onSelectDoubleFilterMode,
                                onItemClick = onOpenDoubleDetail,
                                onRetry = onRefresh,
                                errorMessage = doubleErrorMessage,
                                scrollToTopSignal = uiState.scrollToTopSignal,
                                scrollToTopTick = scrollToTopTick,
                                isActivePage = isActivePage,
                                unlockedDoubleIds = unlockedDoubleIds,
                                favoriteIdsState = favoriteIdsState,
                                onToggleFavorite = onToggleDoubleFavorite,
                                savedPageIndex = savedDoublePage,
                                onPageChanged = { newPage ->
                                    when (uiState.doubleFilterMode) {
                                        DoubleFilterMode.POPULAR -> doublePopularSavedPage = newPage
                                        DoubleFilterMode.BEST -> doubleBestSavedPage = newPage
                                    }
                                },
                                modifier = Modifier.fillMaxSize(),
                            )
                        }

                        HomeTab.MATCHING -> {
                            val savedMatchingPage = when (uiState.matchingFilterTab) {
                                MatchingFilterTab.HOT -> matchingHotSavedPage
                                MatchingFilterTab.NEW -> matchingNewSavedPage
                                MatchingFilterTab.COUPLE -> matchingCoupleSavedPage
                                MatchingFilterTab.TWO_FRIENDS -> matchingTwoFriendsSavedPage
                                MatchingFilterTab.THREE_FRIENDS -> matchingThreeFriendsSavedPage
                            }
                            MatchingWallpapersFeed(
                                items = effectiveMatchingItemsAll,
                                isLoading = isMatchingLoading,
                                selectedFilterTab = uiState.matchingFilterTab,
                                onSelectFilterTab = onSelectMatchingFilterTab,
                                onItemClick = onOpenMatchingDetail,
                                onRetry = onRefresh,
                                errorMessage = matchingErrorMessage,
                                scrollToTopSignal = uiState.scrollToTopSignal,
                                scrollToTopTick = scrollToTopTick,
                                isActivePage = isActivePage,
                                favoriteIdsState = favoriteIdsState,
                                onToggleFavorite = onToggleMatchingFavorite,
                                savedPageIndex = savedMatchingPage,
                                onPageChanged = { newPage ->
                                    when (uiState.matchingFilterTab) {
                                        MatchingFilterTab.HOT -> matchingHotSavedPage = newPage
                                        MatchingFilterTab.NEW -> matchingNewSavedPage = newPage
                                        MatchingFilterTab.COUPLE -> matchingCoupleSavedPage = newPage
                                        MatchingFilterTab.TWO_FRIENDS -> matchingTwoFriendsSavedPage = newPage
                                        MatchingFilterTab.THREE_FRIENDS -> matchingThreeFriendsSavedPage = newPage
                                    }
                                },
                                modifier = Modifier.fillMaxSize(),
                            )
                        }

                        HomeTab.SPATIAL_3D -> {
                            val effectiveSpatialItems = uiState.spatialItems.ifEmpty { spatialWallpapers }
                            SpatialWallpapersFeed(
                                items = effectiveSpatialItems,
                                isLoading = isSpatialLoading,
                                onItemClick = onOpenSpatialDetail,
                                onRetry = onRefresh,
                                errorMessage = spatialErrorMessage,
                                scrollToTopSignal = uiState.scrollToTopSignal,
                                scrollToTopTick = scrollToTopTick,
                                isActivePage = isActivePage,
                                gridState = spatialGridState,
                                modifier = Modifier.fillMaxSize(),
                            )
                        }

                        HomeTab.RATING -> {
                            val ratingList = uiState.ratingItems
                            RatingWallpapersFeed(
                                items = ratingList,
                                isLoading = ratingList.isEmpty() && isRatingLoading,
                                isRefreshing = isActivePage && (uiState.isRefreshing || (isRatingLoading && ratingList.isNotEmpty())),
                                onItemClick = stableOnRatingItemClick,
                                onRefresh = onRefresh,
                                scrollToTopSignal = uiState.scrollToTopSignal,
                                scrollToTopTick = scrollToTopTick,
                                isActivePage = isActivePage,
                                listState = ratingListState,
                                errorMessage = ratingErrorMessage,
                                modifier = Modifier.fillMaxSize(),
                            )
                        }

                        else -> {
                            val isThreeColumnPage = pageTab == HomeTab.DISCOVER ||
                                pageTab == HomeTab.ARTWORKS ||
                                pageTab == HomeTab.LIVE ||
                                pageTab == HomeTab.AI_ART
                            val tabGridState = when (pageTab) {
                                HomeTab.DISCOVER -> discoverGridState
                                HomeTab.ARTWORKS -> artworksGridState
                                HomeTab.LIVE -> liveGridState
                                HomeTab.AI_ART -> aiArtGridState
                                else -> discoverGridState
                            }
                            val rawTabItems = uiState.itemsForGridTab(pageTab).ifEmpty {
                                if (isActivePage) activeFeedSuccessItems else emptyList()
                            }
                            val tabSlice = HomeGridTabSlice(
                                pageTab = pageTab,
                                isActivePage = isActivePage,
                                items = rawTabItems,
                                isInitialLoading = if (isActivePage) {
                                    rawTabItems.isEmpty() && activeFeedErrorMessage == null && activeFeedIsLoading
                                } else {
                                    rawTabItems.isEmpty()
                                },
                                errorMessage = if (isActivePage) activeFeedErrorMessage else null,
                                isRefreshing = isActivePage && uiState.isRefreshing,
                                isLoadingMore = isActivePage && uiState.isLoadingMore,
                                hasMore = isActivePage && uiState.hasMore,
                                activeFeedCount = if (isActivePage) activeFeedSuccessItems.size else 0,
                                scrollToTopSignal = uiState.scrollToTopSignal,
                                bannerMessage = if (isActivePage) uiState.bannerMessage else null,
                                paginationKey = if (isActivePage) activePaginationKey else null,
                                discoverHighlights = if (pageTab == HomeTab.DISCOVER) discoverHighlightSlice else null,
                                popularSeries = if (pageTab == HomeTab.ARTWORKS) staticFacets.popularSeries else emptyList(),
                                selectedPopularSeriesKey = if (pageTab == HomeTab.ARTWORKS) uiState.selectedPopularSeriesKey else null,
                                liveFilter = if (pageTab == HomeTab.LIVE) uiState.liveFilter else null,
                                liveCatalogFacets = if (pageTab == HomeTab.LIVE) uiState.liveCatalogFacets else null,
                                liveResultCount = if (pageTab == HomeTab.LIVE) {
                                    uiState.liveTotalCount ?: if (isActivePage) activeFeedSuccessItems.size else null
                                } else {
                                    null
                                },
                            )
                            HomeGridTabPage(
                                tabSlice = tabSlice,
                                isThreeColumnTab = isThreeColumnPage,
                                columnCount = if (isThreeColumnPage) threeColumnCount else standardColumnCount,
                                gridState = tabGridState,
                                favoriteIdsState = favoriteIdsState,
                                scrollToTopTick = scrollToTopTick,
                                onResetHeaderOffset = { headerOffsetPx = 0f },
                                onSelectHomeTab = onSelectHomeTab,
                                onSelectPopularSeries = onSelectPopularSeries,
                                onClearStaticFilters = onClearStaticFilters,
                                onToggleLiveCategory = onToggleLiveCategory,
                                onToggleLiveTag = onToggleLiveTag,
                                onClearLiveFilters = onClearLiveFilters,
                                onRefresh = onRefresh,
                                onLoadMore = onLoadMore,
                                onOpenDetail = onOpenDetail,
                                onOpenWallpaper = onOpenFeaturedWallpaper,
                                onToggleFavorite = onToggleFavorite,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Immutable
private data class DiscoverHighlightSlice(
    val artworksCoverUrl: String? = null,
    val liveCoverUrl: String? = null,
    val doubleLockCoverUrl: String? = null,
    val doubleHomeCoverUrl: String? = null,
    val spatialCoverUrl: String? = null,
    val aiArtCoverUrl: String? = null,
)

@Immutable
private data class TabPaginationKey(
    val selectedTab: HomeTab,
    val selectedPopularSeriesKey: String?,
    val activeQuery: String,
    val isLiveTab: Boolean,
    val liveFilter: LiveFilterState,
    val staticFilter: StaticFilterState,
    val filter: WallpaperFilter,
)

@Immutable
private data class HomeGridTabSlice(
    val pageTab: HomeTab,
    val isActivePage: Boolean,
    val items: List<AppWallpaper>,
    val isInitialLoading: Boolean,
    val errorMessage: String?,
    val isRefreshing: Boolean,
    val isLoadingMore: Boolean,
    val hasMore: Boolean,
    val activeFeedCount: Int,
    val scrollToTopSignal: Int,
    val bannerMessage: String?,
    val paginationKey: TabPaginationKey?,
    val discoverHighlights: DiscoverHighlightSlice?,
    val popularSeries: List<PopularSeriesItem>,
    val selectedPopularSeriesKey: String?,
    val liveFilter: LiveFilterState?,
    val liveCatalogFacets: LiveCatalogFacets?,
    val liveResultCount: Int?,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun HomeGridTabPage(
    tabSlice: HomeGridTabSlice,
    isThreeColumnTab: Boolean,
    columnCount: Int,
    gridState: LazyGridState,
    favoriteIdsState: State<Set<String>>,
    scrollToTopTick: Int,
    onResetHeaderOffset: () -> Unit,
    onSelectHomeTab: (HomeTab) -> Unit,
    onSelectPopularSeries: (String?) -> Unit,
    onClearStaticFilters: () -> Unit,
    onToggleLiveCategory: (String) -> Unit,
    onToggleLiveTag: (String) -> Unit,
    onClearLiveFilters: () -> Unit,
    onRefresh: () -> Unit,
    onLoadMore: () -> Unit,
    onOpenDetail: (Int) -> Unit,
    onOpenWallpaper: (AppWallpaper) -> Unit,
    onToggleFavorite: (AppWallpaper) -> Unit,
) {
    val pageTab = tabSlice.pageTab
    val isActivePage = tabSlice.isActivePage
    val focusManager = LocalFocusManager.current
    val coroutineScope = rememberCoroutineScope()
    val isDiscoverTab = pageTab == HomeTab.DISCOVER
    val isLivePage = pageTab == HomeTab.LIVE
    val gridSpacing = if (isThreeColumnTab) 6.dp else 10.dp
    val horizontalPadding = if (isThreeColumnTab) 10.dp else 16.dp

    val remoteAdConfig = rememberRemoteAdConfig()
    val pageItems = remember(tabSlice.items) {
        tabSlice.items.distinctBy { it.id }
    }
    val adInterval = remoteAdConfig.nativeGridInterval
    val pageGridEntries = remember(pageItems, remoteAdConfig.isNativeActive, adInterval) {
        if (!remoteAdConfig.isNativeActive || pageItems.size < adInterval) {
            pageItems.mapIndexed { index, wallpaper ->
                WallpaperGridEntry.WallpaperItem(wallpaper = wallpaper, originalIndex = index)
            }
        } else {
            buildFeedWithNativeAds(
                wallpapers = pageItems,
                interval = adInterval,
            )
        }
    }

    var lastHandledFeedScrollSignal by rememberSaveable(pageTab.name) {
        mutableIntStateOf(tabSlice.scrollToTopSignal)
    }
    var lastHandledNavScrollTick by rememberSaveable(pageTab.name) {
        mutableIntStateOf(scrollToTopTick)
    }

    LaunchedEffect(tabSlice.scrollToTopSignal, isActivePage) {
        if (tabSlice.scrollToTopSignal != lastHandledFeedScrollSignal) {
            lastHandledFeedScrollSignal = tabSlice.scrollToTopSignal
            if (isActivePage && (gridState.firstVisibleItemIndex > 0 || gridState.firstVisibleItemScrollOffset > 0)) {
                gridState.scrollToItem(0, 0)
            }
        }
    }

    LaunchedEffect(scrollToTopTick, isActivePage) {
        if (scrollToTopTick != lastHandledNavScrollTick) {
            lastHandledNavScrollTick = scrollToTopTick
            if (isActivePage && (gridState.firstVisibleItemIndex > 0 || gridState.firstVisibleItemScrollOffset > 0)) {
                if (gridState.firstVisibleItemIndex <= 15) {
                    gridState.animateScrollToItem(0)
                } else {
                    gridState.scrollToItem(0, 0)
                }
            }
        }
    }

    val currentFeedCountState = rememberUpdatedState(tabSlice.activeFeedCount)
    val canLoadMoreState = rememberUpdatedState(
        isActivePage && tabSlice.hasMore && !tabSlice.isLoadingMore,
    )
    var lastLoadMoreTriggeredAtCount by remember(pageTab, tabSlice.paginationKey) {
        mutableIntStateOf(-1)
    }

    LaunchedEffect(tabSlice.isRefreshing, isActivePage) {
        if (isActivePage && tabSlice.isRefreshing) {
            lastLoadMoreTriggeredAtCount = -1
        }
    }

    LaunchedEffect(gridState, isActivePage, pageTab, tabSlice.paginationKey) {
        if (!isActivePage) return@LaunchedEffect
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

    val showScrollToTop by remember(gridState, isActivePage) {
        derivedStateOf { isActivePage && gridState.firstVisibleItemIndex > 15 }
    }
    val pullToRefreshState = rememberPullToRefreshState()

    val sharedShimmerOffset = if (isActivePage || (tabSlice.isInitialLoading && tabSlice.errorMessage == null)) {
        rememberSharedShimmerOffset()
    } else {
        null
    }

    Box(modifier = Modifier.fillMaxSize()) {
        PullToRefreshBox(
            isRefreshing = tabSlice.isRefreshing,
            onRefresh = onRefresh,
            state = pullToRefreshState,
            indicator = {
                PullToRefreshDefaults.Indicator(
                    state = pullToRefreshState,
                    isRefreshing = tabSlice.isRefreshing,
                    containerColor = ObsidianSurfaceElevated,
                    color = if (isLivePage) PremiumGold else CrimsonBlade,
                    modifier = Modifier.align(Alignment.TopCenter),
                )
            },
            modifier = Modifier
                .fillMaxSize()
                .then(if (isActivePage) Modifier.testTag("home_pull_to_refresh") else Modifier),
        ) {
            LazyVerticalGrid(
                state = gridState,
                columns = GridCells.Fixed(columnCount),
                contentPadding = PaddingValues(
                    start = horizontalPadding,
                    end = horizontalPadding,
                    top = 8.dp,
                    bottom = 24.dp,
                ),
                horizontalArrangement = Arrangement.spacedBy(gridSpacing),
                verticalArrangement = Arrangement.spacedBy(gridSpacing),
                modifier = Modifier
                    .fillMaxSize()
                    .then(if (isActivePage) Modifier.testTag("home_staggered_grid") else Modifier),
            ) {
                // 5 vertical highlight cards on ONE single row (ONLY on Discover tab)
                if (isDiscoverTab && tabSlice.discoverHighlights != null) {
                    item(
                        key = "home_highlight_strip",
                        contentType = "header_highlight",
                        span = { GridItemSpan(maxLineSpan) },
                    ) {
                        val highlights = tabSlice.discoverHighlights
                        val highlightCards = remember(highlights) {
                            listOf(
                                HomeHighlightItem(
                                    tab = HomeTab.ARTWORKS,
                                    coverUrl = highlights.artworksCoverUrl,
                                ),
                                HomeHighlightItem(
                                    tab = HomeTab.LIVE,
                                    coverUrl = highlights.liveCoverUrl,
                                    isPremiumCrown = true,
                                ),
                                HomeHighlightItem(
                                    tab = HomeTab.DOUBLE,
                                    coverUrl = highlights.doubleLockCoverUrl,
                                    secondaryCoverUrl = highlights.doubleHomeCoverUrl,
                                    isPremiumCrown = true,
                                ),
                                HomeHighlightItem(
                                    tab = HomeTab.SPATIAL_3D,
                                    coverUrl = highlights.spatialCoverUrl,
                                    isPremiumCrown = true,
                                ),
                                HomeHighlightItem(
                                    tab = HomeTab.AI_ART,
                                    coverUrl = highlights.aiArtCoverUrl,
                                ),
                            )
                        }
                        HomeHighlightStrip(
                            items = highlightCards,
                            isActivePage = isActivePage,
                            onSelectTab = onSelectHomeTab,
                        )
                    }
                }

                // Artworks tab: Popular Series pill strip + Refresh button
                if (pageTab == HomeTab.ARTWORKS) {
                    item(
                        key = "home_artworks_popular_series_bar",
                        contentType = "header_series",
                        span = { GridItemSpan(maxLineSpan) },
                    ) {
                        ArtworksPopularSeriesBar(
                            popularSeries = tabSlice.popularSeries,
                            selectedSeriesKey = tabSlice.selectedPopularSeriesKey,
                            onSelectSeries = { key ->
                                focusManager.clearFocus()
                                onSelectPopularSeries(key)
                            },
                            onRefresh = onRefresh,
                        )
                    }
                }

                // Live tab: preserve existing LiveCatalogFilterSection untouched
                if (isLivePage && tabSlice.liveFilter != null && tabSlice.liveCatalogFacets != null) {
                    item(
                        key = "home_catalog_filter_section",
                        contentType = "header_live_filter",
                        span = { GridItemSpan(maxLineSpan) },
                    ) {
                        LiveCatalogFilterSection(
                            filterState = tabSlice.liveFilter,
                            facets = tabSlice.liveCatalogFacets,
                            resultCount = tabSlice.liveResultCount,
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

                val bannerMessage = tabSlice.bannerMessage
                if (!bannerMessage.isNullOrBlank()) {
                    item(
                        key = "home_rate_limit_banner",
                        contentType = "banner",
                        span = { GridItemSpan(maxLineSpan) },
                    ) {
                        RateLimitBanner(
                            message = UserFacingErrorMapper.sanitizeMessage(bannerMessage),
                        )
                    }
                }

                val errorMsg = tabSlice.errorMessage
                when {
                    errorMsg != null -> {
                        item(
                            key = "home_error_card_${pageTab.name}",
                            contentType = "empty_or_error",
                            span = { GridItemSpan(maxLineSpan) },
                        ) {
                            EmptyFeedCard(
                                message = UserFacingErrorMapper.sanitizeMessage(errorMsg),
                                isLive = isLivePage,
                                onRetry = onRefresh,
                                onBrowseAll = {
                                    when (pageTab) {
                                        HomeTab.LIVE -> onClearLiveFilters()
                                        HomeTab.ARTWORKS -> onClearStaticFilters()
                                        else -> onSelectHomeTab(HomeTab.ARTWORKS)
                                    }
                                },
                            )
                        }
                    }

                    tabSlice.isInitialLoading -> {
                        val shimmerCount = if (isThreeColumnTab) 12 else 8
                        items(
                            count = shimmerCount,
                            key = { idx -> "shimmer_${pageTab.name}_$idx" },
                            contentType = { "shimmer" },
                        ) {
                            ShimmerBox(
                                sharedOffsetState = sharedShimmerOffset,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .aspectRatio(9f / 16f)
                                    .clip(RoundedCornerShape(14.dp)),
                            )
                        }
                    }

                    else -> {
                        if (pageGridEntries.isEmpty()) {
                            item(
                                key = "home_empty_card_${pageTab.name}",
                                contentType = "empty_or_error",
                                span = { GridItemSpan(maxLineSpan) },
                            ) {
                                if (pageTab.isComingSoonPlaceholder) {
                                    ComingSoonTabCard(
                                        tab = pageTab,
                                        onExploreArtworks = { onSelectHomeTab(HomeTab.ARTWORKS) },
                                    )
                                } else {
                                    EmptyFeedCard(
                                        message = if (pageTab == HomeTab.AI_ART) {
                                            "No AI Art wallpapers found in the current catalog yet."
                                        } else {
                                            "No wallpapers match this tab right now."
                                        },
                                        isLive = isLivePage,
                                        onRetry = onRefresh,
                                        onBrowseAll = { onSelectHomeTab(HomeTab.ARTWORKS) },
                                    )
                                }
                            }
                        } else {
                            itemsIndexed(
                                items = pageGridEntries,
                                key = { _, entry ->
                                    when (entry) {
                                        is WallpaperGridEntry.WallpaperItem -> entry.wallpaper.id
                                        is WallpaperGridEntry.NativeAdSlot -> "${pageTab.name}_${entry.slotKey}"
                                    }
                                },
                                contentType = { _, entry ->
                                    when (entry) {
                                        is WallpaperGridEntry.NativeAdSlot -> "native_ad_grid_card"
                                        is WallpaperGridEntry.WallpaperItem -> "wallpaper"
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
                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(vertical = 12.dp)
                                                .heightIn(min = 216.dp)
                                                .wrapContentHeight(),
                                        ) {
                                            NativeAdCard(
                                                style = NativeAdStyle.GRID_CARD,
                                                slotKey = "${pageTab.name}_${entry.slotKey}",
                                                requestEnabled = isActivePage,
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .wrapContentHeight(),
                                            )
                                        }
                                    }

                                    is WallpaperGridEntry.WallpaperItem -> {
                                        val index = entry.originalIndex
                                        val wallpaper = entry.wallpaper
                                        val isFavorite by remember(wallpaper.id, favoriteIdsState) {
                                            derivedStateOf { wallpaper.id in favoriteIdsState.value }
                                        }
                                        WallpaperStaggeredCard(
                                            wallpaper = wallpaper,
                                            staggeredRatio = 9f / 16f,
                                            isFavorite = isFavorite,
                                            compactMode = isThreeColumnTab,
                                            sharedShimmerOffset = sharedShimmerOffset,
                                            onClick = {
                                                if (isActivePage) {
                                                    onOpenDetail(index)
                                                } else {
                                                    onOpenWallpaper(wallpaper)
                                                }
                                            },
                                            onToggleFavorite = { onToggleFavorite(wallpaper) },
                                        )
                                    }
                                }
                            }

                            if (tabSlice.isLoadingMore || tabSlice.hasMore) {
                                item(
                                    key = "home_load_more_${pageTab.name}",
                                    contentType = "footer",
                                    span = { GridItemSpan(maxLineSpan) },
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(vertical = 8.dp),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        if (tabSlice.isLoadingMore) {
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
            AnimatedVisibility(
                visible = showScrollToTop,
                enter = fadeIn() + slideInVertically { -it },
                exit = fadeOut() + slideOutVertically { -it },
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 12.dp),
            ) {
                FloatingActionButton(
                    onClick = {
                        onResetHeaderOffset()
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
                        imageVector = KuroIcons.ArrowUpward,
                        contentDescription = "Scroll to top",
                        modifier = Modifier.size(22.dp),
                    )
                }
            }
        }
    }
}

internal fun homeSearchPlaceholderRes(tab: HomeTab): Int = when (tab) {
    HomeTab.DISCOVER -> R.string.home_search_hint_discover
    HomeTab.ARTWORKS -> R.string.home_search_hint_artworks
    HomeTab.SPATIAL_3D -> R.string.home_search_hint_spatial_3d
    HomeTab.LIVE -> R.string.home_search_hint_live
    HomeTab.DOUBLE -> R.string.home_search_hint_double
    HomeTab.MATCHING -> R.string.home_search_hint_matching
    HomeTab.AI_ART -> R.string.home_search_hint_ai_art
    HomeTab.RATING -> R.string.home_search_hint_rating
}

@Composable
private fun HomeSearchHeader(
    query: String,
    selectedTab: HomeTab,
    isFocused: Boolean,
    onFocusChanged: (Boolean) -> Unit,
    onQueryChange: (String) -> Unit,
    onSearch: () -> Unit,
    onClear: () -> Unit,
    onOpenDrawer: () -> Unit,
) {
    val barShape = RoundedCornerShape(24.dp)
    val barBorderColor = if (isFocused) SearchAccent else SearchBorder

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
                .clip(barShape)
                .background(SearchSurface1)
                .border(
                    width = 1.dp,
                    color = barBorderColor,
                    shape = barShape,
                )
                .padding(start = 14.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = Icons.Rounded.Search,
                contentDescription = "Search wallpapers",
                tint = if (isFocused) SearchAccent else SearchTextMuted,
                modifier = Modifier.size(20.dp),
            )
            Spacer(modifier = Modifier.width(10.dp))
            Box(
                contentAlignment = Alignment.CenterStart,
                modifier = Modifier.weight(1f),
            ) {
                if (query.isEmpty()) {
                    Text(
                        text = stringResource(id = homeSearchPlaceholderRes(selectedTab)),
                        style = MaterialTheme.typography.bodyMedium.copy(fontSize = 14.sp),
                        color = SearchTextMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                BasicTextField(
                    value = query,
                    onValueChange = onQueryChange,
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodyMedium.copy(
                        color = SearchTextPrimary,
                        fontSize = 14.5.sp,
                    ),
                    cursorBrush = SolidColor(SearchAccent),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { onSearch() }),
                    modifier = Modifier
                        .fillMaxWidth()
                        .onFocusChanged { onFocusChanged(it.isFocused) }
                        .testTag("home_search_input"),
                )
            }
            if (query.isNotEmpty()) {
                IconButton(
                    onClick = onClear,
                    modifier = Modifier
                        .size(44.dp)
                        .testTag("home_search_clear"),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "Clear search",
                        tint = SearchTextMuted,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }

        FilledTonalIconButton(
            onClick = onOpenDrawer,
            colors = IconButtonDefaults.filledTonalIconButtonColors(
                containerColor = SearchSurface1,
                contentColor = InkWhite,
            ),
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier
                .size(48.dp)
                .border(1.dp, SearchBorder, RoundedCornerShape(16.dp))
                .testTag("filter_button"),
        ) {
            Icon(
                imageVector = Icons.Rounded.Menu,
                contentDescription = stringResource(id = R.string.drawer_open_cd),
                tint = InkWhite,
            )
        }
    }
}

@Composable
private fun HomeInstantSuggestionsPanel(
    query: String,
    suggestions: List<LiveSearchSuggestion>,
    onSelectSuggestion: (LiveSearchSuggestion) -> Unit,
    modifier: Modifier = Modifier,
) {
    val uniqueSuggestions = remember(suggestions) {
        suggestions
            .distinctBy { "${it.type.name}:${it.query.lowercase()}" }
            .take(6)
    }

    AnimatedVisibility(
        visible = query.isNotBlank() && uniqueSuggestions.isNotEmpty(),
        enter = fadeIn(tween(140)),
        exit = fadeOut(tween(120)),
        modifier = modifier,
    ) {
        Surface(
            color = SearchSurface1,
            shape = RoundedCornerShape(16.dp),
            border = BorderStroke(1.dp, SearchBorder),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 4.dp)
                .testTag("search_suggestions_row"),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                uniqueSuggestions.forEachIndexed { index, suggestion ->
                    val badgeText = when (suggestion.type) {
                        com.example.domain.model.SearchSuggestionType.SERIES -> "Series"
                        com.example.domain.model.SearchSuggestionType.TAG -> "Tag"
                        com.example.domain.model.SearchSuggestionType.CATEGORY -> "Category"
                        com.example.domain.model.SearchSuggestionType.TITLE -> "Match"
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { onSelectSuggestion(suggestion) }
                            .padding(horizontal = 8.dp, vertical = 8.dp)
                            .testTag("search_suggestion_$index"),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Search,
                                contentDescription = null,
                                tint = SearchTextMuted,
                                modifier = Modifier.size(15.dp),
                            )
                            Text(
                                text = suggestion.label,
                                style = MaterialTheme.typography.bodyMedium.copy(fontSize = 13.5.sp),
                                color = SearchTextPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        Surface(
                            color = SearchSurface2,
                            shape = RoundedCornerShape(6.dp),
                            border = BorderStroke(1.dp, SearchBorder),
                        ) {
                            Text(
                                text = badgeText,
                                style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                                color = SearchTextMuted,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

private data class HomeHighlightItem(
    val tab: HomeTab,
    val coverUrl: String?,
    val secondaryCoverUrl: String? = null,
    val isPremiumCrown: Boolean = false,
)

private val BRIGHT_COVER_HINTS = setOf(
    "bright", "light", "vibrant", "colorful", "neon", "sakura", "sky", "sun",
    "sunset", "gold", "fire", "cyan", "pink", "pastel", "flower", "summer",
    "white", "glow", "magic", "rainbow",
)
private val DARK_COVER_HINTS = setOf(
    "dark", "amoled", "black", "monochrome", "grayscale", "shadow", "noir", "horror",
)

private fun pickBrightestArtworkCover(items: List<AppWallpaper>): String? {
    if (items.isEmpty()) return null
    val best = items
        .filter { it.thumbnailUrl.isNotBlank() || it.imageUrl.isNotBlank() }
        .maxByOrNull { item ->
            var score = 0
            val tokens = (item.tags + item.title.lowercase().split(' ')).map { it.trim().lowercase() }
            if (tokens.any { token -> BRIGHT_COVER_HINTS.any { hint -> token.contains(hint) } }) score += 3
            if (tokens.any { token -> DARK_COVER_HINTS.any { hint -> token.contains(hint) } }) score -= 3
            score
        }
    return best?.let { it.thumbnailUrl.ifBlank { it.imageUrl } }
}

private fun pickBrightestSpatialCover(items: List<SpatialWallpaperItem>): String? {
    if (items.isEmpty()) return null
    val best = items
        .filter { it.thumbUrl.isNotBlank() || it.fullUrl.isNotBlank() }
        .maxByOrNull { item ->
            var score = 0f
            if (item.tone.equals("light", ignoreCase = true)) score += 3.0f
            if (item.tone.equals("dark", ignoreCase = true)) score -= 1.5f
            val hex = item.dominantColor?.trim()?.removePrefix("#")
            if (hex != null && hex.length == 6) {
                val r = hex.substring(0, 2).toIntOrNull(16)
                val g = hex.substring(2, 4).toIntOrNull(16)
                val b = hex.substring(4, 6).toIntOrNull(16)
                if (r != null && g != null && b != null) {
                    val luminance = (0.299f * r + 0.587f * g + 0.114f * b) / 255f
                    score += luminance * 4.0f
                }
            }
            if (item.tags.any { tag -> BRIGHT_COVER_HINTS.any { hint -> tag.contains(hint) } }) score += 1.5f
            if (item.tags.any { tag -> DARK_COVER_HINTS.any { hint -> tag.contains(hint) } }) score -= 1.5f
            score
        }
    return best?.let { it.thumbUrl.ifBlank { it.fullUrl } }
}

private val CardPlaceholderPainter = ColorPainter(ObsidianSurfaceElevated)

@Composable
private fun HomeTabBar(
    selectedTabProvider: () -> HomeTab,
    onSelectTab: (HomeTab) -> Unit,
    modifier: Modifier = Modifier,
) {
    val selectedTab by remember(selectedTabProvider) { derivedStateOf(selectedTabProvider) }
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
            contentType = { _, _ -> "home_tab" },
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
    isActivePage: Boolean = true,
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
                val secondaryUrl = item.secondaryCoverUrl?.takeIf { it.isNotBlank() && it != url }

                if (item.tab == HomeTab.DOUBLE && url != null && secondaryUrl != null) {
                    // GPU-accelerated Lockscreen <-> Homescreen crossfade directly on the Double highlight card
                    var showHome by remember(url, secondaryUrl) { mutableStateOf(false) }
                    LaunchedEffect(url, secondaryUrl, isActivePage) {
                        if (!isActivePage) return@LaunchedEffect
                        while (true) {
                            delay(1_800L)
                            showHome = !showHome
                        }
                    }
                    val homeAlpha by animateFloatAsState(
                        targetValue = if (showHome) 1f else 0f,
                        animationSpec = tween(
                            durationMillis = 450,
                            easing = FastOutSlowInEasing,
                        ),
                        label = "highlight_double_crossfade_alpha",
                    )
                    val lockRequest = remember(url, cardWidthPx, cardHeightPx) {
                        ImageRequest.Builder(context)
                            .data(url)
                            .size(cardWidthPx, cardHeightPx)
                            .precision(Precision.INEXACT)
                            .scale(Scale.FILL)
                            .memoryCachePolicy(CachePolicy.ENABLED)
                            .diskCachePolicy(CachePolicy.ENABLED)
                            .crossfade(false)
                            .build()
                    }
                    val homeRequest = remember(secondaryUrl, cardWidthPx, cardHeightPx) {
                        ImageRequest.Builder(context)
                            .data(secondaryUrl)
                            .size(cardWidthPx, cardHeightPx)
                            .precision(Precision.INEXACT)
                            .scale(Scale.FILL)
                            .memoryCachePolicy(CachePolicy.ENABLED)
                            .diskCachePolicy(CachePolicy.ENABLED)
                            .crossfade(false)
                            .build()
                    }
                    AsyncImage(
                        model = lockRequest,
                        contentDescription = "${item.tab.label} wallpapers",
                        contentScale = ContentScale.Crop,
                        filterQuality = FilterQuality.Medium,
                        placeholder = CardPlaceholderPainter,
                        error = CardPlaceholderPainter,
                        modifier = Modifier.fillMaxSize(),
                    )
                    AsyncImage(
                        model = homeRequest,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        filterQuality = FilterQuality.Medium,
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                alpha = homeAlpha
                            },
                    )
                } else if (url != null) {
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
                        placeholder = CardPlaceholderPainter,
                        error = CardPlaceholderPainter,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(ObsidianSurfaceElevated),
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

                if (item.isPremiumCrown) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(5.dp)
                            .size(20.dp)
                            .clip(CircleShape)
                            .background(Color.Black.copy(alpha = 0.62f))
                            .testTag("highlight_vip_badge_${item.tab.name.lowercase()}"),
                    ) {
                        Icon(
                            imageVector = KuroIcons.WorkspacePremium,
                            contentDescription = "Premium feature",
                            tint = Color(0xFFFFD54F),
                            modifier = Modifier.size(13.dp),
                        )
                    }
                }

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
    val safePopularSeries = remember(popularSeries) {
        popularSeries.distinctBy { it.normalizedKey }
    }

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
            item(key = "popular_series_all", contentType = "series_chip") {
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
                items = safePopularSeries,
                key = { it.normalizedKey },
                contentType = { "series_chip" },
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
                            placeholder = CardPlaceholderPainter,
                            error = CardPlaceholderPainter,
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
                    imageVector = KuroIcons.Layers,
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
                    imageVector = KuroIcons.AutoAwesome,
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
                imageVector = KuroIcons.WarningAmber,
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
                imageVector = if (isLive) KuroIcons.PlayCircleFilled else KuroIcons.Image,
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
