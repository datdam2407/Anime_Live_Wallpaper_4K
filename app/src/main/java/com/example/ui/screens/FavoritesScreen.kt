package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.FavoriteBorder
import com.example.ui.theme.KuroIcons
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.domain.model.AppWallpaper
import com.example.domain.model.DoubleWallpaperItem
import com.example.domain.model.MatchingWallpaperItem
import com.kuroanimelivewallpapers.app.R
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

enum class FavoriteTab(val label: String) {
    ALL("All"),
    MATCHING("Matching"),
    DOUBLE("Double"),
    LIVE("Live"),
    SPATIAL_3D("3D Spatial"),
    ARTWORKS("Artworks"),
    AI_ART("AI Art"),
}

enum class FavoriteSortOrder {
    NEWEST,
    OLDEST,
    NAME_AZ,
}

internal fun isDoubleFavorite(wallpaper: AppWallpaper): Boolean {
    return wallpaper.id.startsWith("double_") ||
            wallpaper.id.startsWith("dbl_") ||
            wallpaper.category.equals("Double", ignoreCase = true) ||
            wallpaper.tags.any { it.equals("double", ignoreCase = true) }
}

internal fun isMatchingFavorite(wallpaper: AppWallpaper): Boolean {
    return wallpaper.id.startsWith("matching_") ||
            wallpaper.category.equals("Matching", ignoreCase = true) ||
            wallpaper.tags.any { it.equals("matching", ignoreCase = true) }
}

internal fun isSpatialFavorite(wallpaper: AppWallpaper): Boolean {
    return wallpaper.id.startsWith("spatial_") ||
            wallpaper.category.equals("3D Spatial", ignoreCase = true) ||
            wallpaper.tags.any {
                it.equals("3d spatial", ignoreCase = true) ||
                        it.equals("spatial", ignoreCase = true) ||
                        it.equals("3d", ignoreCase = true)
            }
}

internal fun isAiArtFavorite(wallpaper: AppWallpaper): Boolean {
    if (wallpaper.isLive || isDoubleFavorite(wallpaper) || isMatchingFavorite(wallpaper) || isSpatialFavorite(wallpaper)) {
        return false
    }
    return wallpaper.id.startsWith("ai_") ||
            wallpaper.category.equals("AI Art", ignoreCase = true) ||
            wallpaper.category.equals("AI", ignoreCase = true) ||
            wallpaper.tags.any { it.equals("ai art", ignoreCase = true) || it.equals("ai_art", ignoreCase = true) }
}

internal fun isStaticArtworkFavorite(wallpaper: AppWallpaper): Boolean {
    return !wallpaper.isLive &&
            !isDoubleFavorite(wallpaper) &&
            !isMatchingFavorite(wallpaper) &&
            !isSpatialFavorite(wallpaper) &&
            !isAiArtFavorite(wallpaper)
}

@Composable
fun FavoritesScreen(
    favorites: List<AppWallpaper>,
    onOpenWallpaper: (wallpaper: AppWallpaper, sortedLiveWallpapers: List<AppWallpaper>) -> Unit,
    onResolveDoubleWallpaper: (String) -> DoubleWallpaperItem? = { null },
    onResolveMatchingWallpaper: (String) -> MatchingWallpaperItem? = { null },
    onRemoveFavorites: (List<AppWallpaper>) -> Unit,
    onRestoreFavorites: (List<AppWallpaper>) -> Unit,
    onExploreClick: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var selectedTab by rememberSaveable { mutableStateOf(FavoriteTab.ALL) }
    var sortOrder by rememberSaveable { mutableStateOf(FavoriteSortOrder.NEWEST) }
    var showSortMenu by remember { mutableStateOf(false) }
    var isSelectionMode by rememberSaveable { mutableStateOf(false) }
    var selectedIds by remember { mutableStateOf(emptySet<String>()) }

    val snackbarHostState = remember { SnackbarHostState() }
    val coroutineScope = rememberCoroutineScope()
    var activeSnackbarJob by remember { mutableStateOf<Job?>(null) }

    val removedSingleTemplate = stringResource(id = R.string.favorites_removed_single)
    val removedBatchTemplate = stringResource(id = R.string.favorites_removed_batch)
    val undoLabel = stringResource(id = R.string.favorites_undo_action)

    // Exit multi-select cleanly on system Back gesture
    BackHandler(enabled = isSelectionMode) {
        isSelectionMode = false
        selectedIds = emptySet()
    }

    val dedupedFavorites = remember(favorites) { favorites.distinctBy { it.id } }

    // Keep selectedIds synchronized if favorites change externally
    LaunchedEffect(dedupedFavorites) {
        val validIds = dedupedFavorites.map { it.id }.toSet()
        selectedIds = selectedIds.intersect(validIds)
        if (dedupedFavorites.isEmpty() && isSelectionMode) {
            isSelectionMode = false
        }
    }

    val sortedFavorites = remember(dedupedFavorites, sortOrder) {
        when (sortOrder) {
            FavoriteSortOrder.NEWEST -> dedupedFavorites
            FavoriteSortOrder.OLDEST -> dedupedFavorites.asReversed()
            FavoriteSortOrder.NAME_AZ -> dedupedFavorites.sortedBy {
                it.title.ifBlank { it.animeSeries }.trim().lowercase()
            }
        }
    }

    val sortedLiveWallpapers = remember(sortedFavorites) {
        sortedFavorites.filter { it.isLive }
    }

    val filteredWallpapers = remember(sortedFavorites, selectedTab) {
        when (selectedTab) {
            FavoriteTab.ALL -> sortedFavorites
            FavoriteTab.MATCHING -> sortedFavorites.filter { isMatchingFavorite(it) }
            FavoriteTab.DOUBLE -> sortedFavorites.filter { isDoubleFavorite(it) }
            FavoriteTab.LIVE -> sortedFavorites.filter { it.isLive }
            FavoriteTab.SPATIAL_3D -> sortedFavorites.filter { isSpatialFavorite(it) }
            FavoriteTab.ARTWORKS -> sortedFavorites.filter { isStaticArtworkFavorite(it) }
            FavoriteTab.AI_ART -> sortedFavorites.filter { isAiArtFavorite(it) }
        }
    }

    val matchingSetsOnAll = remember(filteredWallpapers, selectedTab) {
        if (selectedTab == FavoriteTab.ALL) {
            filteredWallpapers.filter { isMatchingFavorite(it) }.distinctBy { it.id }
        } else {
            emptyList()
        }
    }

    val gridItems = remember(filteredWallpapers, selectedTab) {
        when (selectedTab) {
            FavoriteTab.ALL -> filteredWallpapers.filterNot { isMatchingFavorite(it) }.distinctBy { it.id }
            FavoriteTab.MATCHING -> emptyList()
            else -> filteredWallpapers.distinctBy { it.id }
        }
    }

    val verticalMatchingItems = remember(filteredWallpapers, selectedTab) {
        if (selectedTab == FavoriteTab.MATCHING) filteredWallpapers.distinctBy { it.id } else emptyList()
    }

    val visibleTabIds = remember(filteredWallpapers) { filteredWallpapers.map { it.id }.toSet() }
    val allVisibleSelected = visibleTabIds.isNotEmpty() && visibleTabIds.all { it in selectedIds }

    fun toggleSelection(id: String) {
        selectedIds = if (id in selectedIds) selectedIds - id else selectedIds + id
    }

    fun triggerRemoveWithUndo(itemsToRemove: List<AppWallpaper>) {
        val cleanItems = itemsToRemove.distinctBy { it.id }
        if (cleanItems.isEmpty()) return

        onRemoveFavorites(cleanItems)

        val message = if (cleanItems.size == 1) {
            val title = cleanItems.first().title.ifBlank { "Wallpaper" }
            String.format(removedSingleTemplate, title)
        } else {
            String.format(removedBatchTemplate, cleanItems.size)
        }

        activeSnackbarJob?.cancel()
        snackbarHostState.currentSnackbarData?.dismiss()
        activeSnackbarJob = coroutineScope.launch {
            val dismissTimer = launch {
                delay(4_000L)
                snackbarHostState.currentSnackbarData?.dismiss()
            }
            try {
                val result = snackbarHostState.showSnackbar(
                    message = message,
                    actionLabel = undoLabel,
                    duration = SnackbarDuration.Indefinite,
                )
                if (result == SnackbarResult.ActionPerformed) {
                    onRestoreFavorites(cleanItems)
                }
            } finally {
                dismissTimer.cancel()
            }
        }
    }

    // Lifecycle-aware single timer (1,800ms) driving GPU Lockscreen <-> Homescreen flip for visible Double cards
    val listState = rememberLazyListState()
    val lifecycleOwner = LocalLifecycleOwner.current
    var isScreenResumed by remember {
        mutableStateOf(lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))
    }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> isScreenResumed = true
                Lifecycle.Event.ON_PAUSE -> isScreenResumed = false
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val hasDoubleCards = remember(gridItems) { gridItems.any { isDoubleFavorite(it) } }
    var sharedShowHome by remember { mutableStateOf(false) }
    LaunchedEffect(hasDoubleCards, isScreenResumed, listState) {
        if (!hasDoubleCards || !isScreenResumed) {
            sharedShowHome = false
            return@LaunchedEffect
        }
        while (true) {
            delay(1_800L)
            if (!listState.isScrollInProgress) {
                sharedShowHome = !sharedShowHome
            }
        }
    }

    Scaffold(
        modifier = modifier
            .fillMaxSize()
            .background(FavBgCanvas)
            .testTag("favorites_screen_root"),
        containerColor = FavBgCanvas,
        contentWindowInsets = WindowInsets(0),
        snackbarHost = {
            SnackbarHost(
                hostState = snackbarHostState,
                modifier = Modifier
                    .windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal))
                    .then(if (!isSelectionMode) Modifier.navigationBarsPadding() else Modifier)
                    .padding(horizontal = 12.dp, vertical = 8.dp),
            ) { data ->
                Snackbar(
                    snackbarData = data,
                    containerColor = Color(0xFF1C1C29),
                    contentColor = FavTextPrimary,
                    actionColor = FavCrimson,
                    shape = RoundedCornerShape(14.dp),
                )
            }
        },
        bottomBar = {
            AnimatedVisibility(
                visible = isSelectionMode,
                enter = fadeIn() + expandVertically(expandFrom = Alignment.Bottom),
                exit = fadeOut() + shrinkVertically(shrinkTowards = Alignment.Bottom),
            ) {
                FavoritesSelectionBottomBar(
                    selectedCount = selectedIds.size,
                    allSelected = allVisibleSelected,
                    onToggleSelectAll = {
                        selectedIds = if (allVisibleSelected) {
                            selectedIds - visibleTabIds
                        } else {
                            selectedIds + visibleTabIds
                        }
                    },
                    onRemoveSelected = {
                        val itemsToRemove = dedupedFavorites.filter { it.id in selectedIds }
                        isSelectionMode = false
                        selectedIds = emptySet()
                        triggerRemoveWithUndo(itemsToRemove)
                    },
                )
            }
        },
    ) { innerPadding ->
        val scaffoldBottomPadding = innerPadding.calculateBottomPadding()
        val navBarBottomPadding = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
        val extraListBottomInset = if (isSelectionMode || scaffoldBottomPadding > 0.dp) {
            0.dp
        } else {
            navBarBottomPadding
        }
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .background(FavBgCanvas)
                .padding(bottom = scaffoldBottomPadding),
        ) {
            val gridColumns = if (maxWidth >= 600.dp) 4 else 2
            val chunkedGridRows = remember(gridItems, gridColumns) {
                gridItems.chunked(gridColumns)
            }

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal)),
            ) {
                // Header: Back + Title/Subtitle + Select/Cancel + Sort Menu
                FavoritesTopHeader(
                    savedCount = dedupedFavorites.size,
                    isSelectionMode = isSelectionMode,
                    sortOrder = sortOrder,
                    showSortMenu = showSortMenu,
                    onBack = {
                        if (isSelectionMode) {
                            isSelectionMode = false
                            selectedIds = emptySet()
                        } else {
                            onBack()
                        }
                    },
                    onToggleSelectionMode = {
                        if (dedupedFavorites.isEmpty()) return@FavoritesTopHeader
                        isSelectionMode = !isSelectionMode
                        if (!isSelectionMode) {
                            selectedIds = emptySet()
                        }
                    },
                    onOpenSortMenu = { showSortMenu = true },
                    onDismissSortMenu = { showSortMenu = false },
                    onSelectSortOrder = { order ->
                        sortOrder = order
                        showSortMenu = false
                    },
                )

                // WCAG High-Contrast Filter Pills
                LazyRow(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 6.dp, bottom = 10.dp)
                        .testTag("favorites_filter_row"),
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(
                        items = FavoriteTab.entries,
                        key = { it.name },
                        contentType = { "favorite_filter_pill" },
                    ) { tab ->
                        val isSelected = selectedTab == tab
                        val chipLabel = if (tab == FavoriteTab.ALL) {
                            "All · ${dedupedFavorites.size}"
                        } else {
                            tab.label
                        }
                        Surface(
                            onClick = { selectedTab = tab },
                            shape = RoundedCornerShape(50),
                            color = if (isSelected) FavCrimson else FavSurface,
                            border = if (isSelected) null else BorderStroke(1.dp, FavBorder),
                            modifier = Modifier
                                .height(36.dp)
                                .testTag("favorites_tab_${tab.name.lowercase()}"),
                        ) {
                            Box(
                                modifier = Modifier.padding(horizontal = 14.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = chipLabel,
                                    style = MaterialTheme.typography.labelMedium.copy(
                                        fontSize = 13.sp,
                                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                    ),
                                    color = if (isSelected) Color.White else FavTextChipUnselected,
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                }

                if (filteredWallpapers.isEmpty()) {
                    FavoritesEmptyState(
                        isTotallyEmpty = dedupedFavorites.isEmpty(),
                        activeTab = selectedTab,
                        onExploreClick = onExploreClick,
                        onShowAllClick = { selectedTab = FavoriteTab.ALL },
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                    )
                } else {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .testTag("favorites_content_list"),
                        contentPadding = PaddingValues(
                            top = 4.dp,
                            bottom = if (isSelectionMode) 16.dp else 28.dp + extraListBottomInset,
                        ),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        // Section 1 on All tab: Horizontal Matching Sets Carousel
                        if (selectedTab == FavoriteTab.ALL && matchingSetsOnAll.isNotEmpty()) {
                            item(key = "matching_sets_header", contentType = "section_header") {
                                FavoritesSectionHeader(
                                    title = stringResource(id = R.string.favorites_matching_sets_title),
                                    countLabel = if (matchingSetsOnAll.size == 1) {
                                        "1 set"
                                    } else {
                                        "${matchingSetsOnAll.size} sets"
                                    },
                                )
                            }
                            item(key = "matching_sets_carousel", contentType = "matching_carousel") {
                                LazyRow(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("favorites_matching_carousel"),
                                    contentPadding = PaddingValues(horizontal = 16.dp),
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    items(
                                        items = matchingSetsOnAll,
                                        key = { "match_carousel_${it.id}" },
                                        contentType = { "matching_carousel_card" },
                                    ) { item ->
                                        val resolvedMatching = remember(item.id, item.extraUrlsCsv) {
                                            val rawId = MatchingWallpaperItem.extractRawMatchingId(item.id)
                                            onResolveMatchingWallpaper(rawId)
                                                ?: MatchingWallpaperItem.fromFavoriteWallpaper(item)
                                        }
                                        MatchingFavoriteCarouselCard(
                                            wallpaper = item,
                                            resolvedMatching = resolvedMatching,
                                            isSelectionMode = isSelectionMode,
                                            isSelected = item.id in selectedIds,
                                            onClick = {
                                                if (isSelectionMode) {
                                                    toggleSelection(item.id)
                                                } else {
                                                    onOpenWallpaper(item, sortedLiveWallpapers)
                                                }
                                            },
                                            onRemoveSingle = { triggerRemoveWithUndo(listOf(item)) },
                                        )
                                    }
                                }
                            }
                        }

                        // Matching Tab: Vertical list of full 2P / 3P cards
                        if (selectedTab == FavoriteTab.MATCHING && verticalMatchingItems.isNotEmpty()) {
                            item(key = "matching_tab_header", contentType = "section_header") {
                                FavoritesSectionHeader(
                                    title = stringResource(id = R.string.favorites_matching_sets_title),
                                    countLabel = if (verticalMatchingItems.size == 1) {
                                        "1 set"
                                    } else {
                                        "${verticalMatchingItems.size} sets"
                                    },
                                )
                            }
                            items(
                                items = verticalMatchingItems,
                                key = { "match_full_${it.id}" },
                                contentType = { "matching_full_card" },
                            ) { item ->
                                val resolvedMatching = remember(item.id, item.extraUrlsCsv) {
                                    val rawId = MatchingWallpaperItem.extractRawMatchingId(item.id)
                                    onResolveMatchingWallpaper(rawId)
                                        ?: MatchingWallpaperItem.fromFavoriteWallpaper(item)
                                }
                                MatchingFavoriteFullCard(
                                    wallpaper = item,
                                    resolvedMatching = resolvedMatching,
                                    isSelectionMode = isSelectionMode,
                                    isSelected = item.id in selectedIds,
                                    onClick = {
                                        if (isSelectionMode) {
                                            toggleSelection(item.id)
                                        } else {
                                            onOpenWallpaper(item, sortedLiveWallpapers)
                                        }
                                    },
                                    onRemoveSingle = { triggerRemoveWithUndo(listOf(item)) },
                                    modifier = Modifier.padding(horizontal = 16.dp),
                                )
                            }
                        }

                        // Saved Wallpapers 2-Column Grid (non-Matching items on All, or all items on single tabs)
                        if (gridItems.isNotEmpty()) {
                            item(key = "saved_wallpapers_header", contentType = "section_header") {
                                FavoritesSectionHeader(
                                    title = stringResource(id = R.string.favorites_saved_wallpapers_title),
                                    countLabel = if (gridItems.size == 1) {
                                        "1 item"
                                    } else {
                                        "${gridItems.size} items"
                                    },
                                    modifier = Modifier.padding(
                                        top = if (matchingSetsOnAll.isNotEmpty()) 6.dp else 0.dp,
                                    ),
                                )
                            }
                            items(
                                items = chunkedGridRows,
                                key = { row -> "grid_row_${row.joinToString("_") { it.id }}" },
                                contentType = { "saved_wallpapers_row" },
                            ) { rowItems ->
                                val rowKey = remember(rowItems) {
                                    "grid_row_${rowItems.joinToString("_") { it.id }}"
                                }
                                val rowHasDouble = remember(rowItems) {
                                    rowItems.any { isDoubleFavorite(it) }
                                }
                                val isRowFlipEligible by remember(rowKey, rowHasDouble, listState) {
                                    derivedStateOf {
                                        rowHasDouble &&
                                                !listState.isScrollInProgress &&
                                                listState.layoutInfo.visibleItemsInfo.any { it.key == rowKey }
                                    }
                                }
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 16.dp),
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    rowItems.forEach { wallpaper ->
                                        val isDouble = remember(wallpaper) { isDoubleFavorite(wallpaper) }
                                        val resolvedDouble = remember(wallpaper.id, wallpaper.extraUrlsCsv, isDouble) {
                                            if (isDouble) {
                                                onResolveDoubleWallpaper(wallpaper.id)
                                                    ?: DoubleWallpaperItem.fromFavoriteWallpaper(wallpaper)
                                            } else {
                                                null
                                            }
                                        }
                                        FavoriteWallpaperGridCard(
                                            wallpaper = wallpaper,
                                            resolvedDouble = resolvedDouble,
                                            showDoubleHomeLayer = isDouble && sharedShowHome && isRowFlipEligible,
                                            isSelectionMode = isSelectionMode,
                                            isSelected = wallpaper.id in selectedIds,
                                            onClick = {
                                                if (isSelectionMode) {
                                                    toggleSelection(wallpaper.id)
                                                } else {
                                                    onOpenWallpaper(wallpaper, sortedLiveWallpapers)
                                                }
                                            },
                                            onRemoveSingle = { triggerRemoveWithUndo(listOf(wallpaper)) },
                                            modifier = Modifier.weight(1f),
                                        )
                                    }
                                    repeat(gridColumns - rowItems.size) {
                                        Spacer(modifier = Modifier.weight(1f))
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FavoritesTopHeader(
    savedCount: Int,
    isSelectionMode: Boolean,
    sortOrder: FavoriteSortOrder,
    showSortMenu: Boolean,
    onBack: () -> Unit,
    onToggleSelectionMode: () -> Unit,
    onOpenSortMenu: () -> Unit,
    onDismissSortMenu: () -> Unit,
    onSelectSortOrder: (FavoriteSortOrder) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 6.dp, end = 12.dp, top = 6.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(
            onClick = onBack,
            modifier = Modifier.testTag("favorites_back_button"),
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                contentDescription = stringResource(id = R.string.setup_wallpaper_back_cd),
                tint = FavTextPrimary,
            )
        }

        Column(
            modifier = Modifier
                .weight(1f)
                .padding(start = 2.dp),
        ) {
            Text(
                text = stringResource(id = R.string.favorites_screen_title),
                style = MaterialTheme.typography.titleLarge.copy(
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold,
                ),
                color = FavTextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = stringResource(id = R.string.favorites_saved_subtitle, savedCount),
                style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp),
                color = FavTextMuted,
                maxLines = 1,
            )
        }

        // Select / Cancel pill button
        Box(
            modifier = Modifier
                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                .clip(RoundedCornerShape(50))
                .clickable(enabled = savedCount > 0 || isSelectionMode, onClick = onToggleSelectionMode)
                .testTag("favorites_select_button"),
            contentAlignment = Alignment.Center,
        ) {
            Surface(
                shape = RoundedCornerShape(50),
                color = if (isSelectionMode) FavCrimson.copy(alpha = 0.14f) else FavSurface,
                border = BorderStroke(
                    width = 1.dp,
                    color = if (isSelectionMode) FavCrimson else FavBorder,
                ),
            ) {
                Text(
                    text = stringResource(
                        id = if (isSelectionMode) R.string.favorites_cancel else R.string.favorites_select,
                    ),
                    style = MaterialTheme.typography.labelMedium.copy(
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                    ),
                    color = if (isSelectionMode) {
                        Color(0xFFFF6B8A)
                    } else if (savedCount > 0) {
                        FavTextPrimary
                    } else {
                        FavTextMuted
                    },
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                )
            }
        }

        Spacer(modifier = Modifier.width(4.dp))

        // Circular Sort button + DropdownMenu
        Box(contentAlignment = Alignment.Center) {
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .clickable(onClick = onOpenSortMenu)
                    .testTag("favorites_sort_button"),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .clip(CircleShape)
                        .background(FavSurface)
                        .border(1.dp, FavBorder, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = KuroIcons.SwapVert,
                        contentDescription = stringResource(id = R.string.favorites_sort_cd),
                        tint = FavTextPrimary,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }

            DropdownMenu(
                expanded = showSortMenu,
                onDismissRequest = onDismissSortMenu,
                containerColor = FavSurface,
                shape = RoundedCornerShape(14.dp),
                border = BorderStroke(1.dp, FavBorder),
                modifier = Modifier.testTag("favorites_sort_menu"),
            ) {
                SortMenuOption(
                    label = stringResource(id = R.string.favorites_sort_newest),
                    selected = sortOrder == FavoriteSortOrder.NEWEST,
                    onClick = { onSelectSortOrder(FavoriteSortOrder.NEWEST) },
                )
                SortMenuOption(
                    label = stringResource(id = R.string.favorites_sort_oldest),
                    selected = sortOrder == FavoriteSortOrder.OLDEST,
                    onClick = { onSelectSortOrder(FavoriteSortOrder.OLDEST) },
                )
                SortMenuOption(
                    label = stringResource(id = R.string.favorites_sort_name_az),
                    selected = sortOrder == FavoriteSortOrder.NAME_AZ,
                    onClick = { onSelectSortOrder(FavoriteSortOrder.NAME_AZ) },
                )
            }
        }
    }
}

@Composable
private fun SortMenuOption(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    DropdownMenuItem(
        text = {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyMedium.copy(
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                ),
                color = if (selected) FavTextPrimary else FavTextChipUnselected,
            )
        },
        trailingIcon = if (selected) {
            {
                Icon(
                    imageVector = Icons.Rounded.Check,
                    contentDescription = null,
                    tint = FavCrimson,
                    modifier = Modifier.size(18.dp),
                )
            }
        } else {
            null
        },
        onClick = onClick,
    )
}

@Composable
private fun FavoritesSectionHeader(
    title: String,
    countLabel: String,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium.copy(
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
            ),
            color = FavTextPrimary,
        )
        Text(
            text = countLabel,
            style = MaterialTheme.typography.bodySmall.copy(fontSize = 13.sp),
            color = FavTextMuted,
        )
    }
}

@Composable
private fun FavoritesSelectionBottomBar(
    selectedCount: Int,
    allSelected: Boolean,
    onToggleSelectAll: () -> Unit,
    onRemoveSelected: () -> Unit,
) {
    Surface(
        color = FavActionBarBg,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("favorites_selection_bottom_bar"),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal))
                .navigationBarsPadding(),
        ) {
            HorizontalDivider(thickness = 1.dp, color = FavBorder)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = stringResource(id = R.string.favorites_selected_count, selectedCount),
                        style = MaterialTheme.typography.titleSmall.copy(
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                        ),
                        color = FavTextPrimary,
                    )
                    TextButton(
                        onClick = onToggleSelectAll,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                        modifier = Modifier.testTag("favorites_select_all_button"),
                    ) {
                        Text(
                            text = stringResource(
                                id = if (allSelected) {
                                    R.string.favorites_clear_all
                                } else {
                                    R.string.favorites_select_all
                                },
                            ),
                            style = MaterialTheme.typography.labelLarge.copy(
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold,
                            ),
                            color = FavCrimson,
                        )
                    }
                }
                Spacer(modifier = Modifier.height(8.dp))
                Button(
                    onClick = onRemoveSelected,
                    enabled = selectedCount > 0,
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = FavCrimson,
                        contentColor = Color.White,
                        disabledContainerColor = FavCrimson.copy(alpha = 0.28f),
                        disabledContentColor = Color.White.copy(alpha = 0.50f),
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("favorites_remove_selected_button"),
                ) {
                    Text(
                        text = if (selectedCount > 0) {
                            "stringResource(id=R.string.favoritesremoveselected)(selectedCount)"
                        } else {
                            stringResource(id = R.string.favorites_remove_selected)
                        },
                        style = MaterialTheme.typography.labelLarge.copy(
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold,
                        ),
                    )
                }
            }
        }
    }
}

@Composable
private fun FavoritesEmptyState(
    isTotallyEmpty: Boolean,
    activeTab: FavoriteTab,
    onExploreClick: () -> Unit,
    onShowAllClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .padding(horizontal = 28.dp)
            .navigationBarsPadding(),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Surface(
                shape = CircleShape,
                color = FavSurface,
                border = BorderStroke(1.dp, FavBorder),
                modifier = Modifier.size(64.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Rounded.FavoriteBorder,
                        contentDescription = null,
                        tint = FavCrimson,
                        modifier = Modifier.size(30.dp),
                    )
                }
            }
            Text(
                text = if (isTotallyEmpty) {
                    stringResource(id = R.string.favorites_empty_title)
                } else {
                    "No ${activeTab.label} favorites yet"
                },
                style = MaterialTheme.typography.titleMedium.copy(
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold,
                ),
                color = FavTextPrimary,
                textAlign = TextAlign.Center,
            )
            Text(
                text = if (isTotallyEmpty) {
                    stringResource(id = R.string.favorites_empty_body)
                } else {
                    "Tap the heart icon on any ${activeTab.label.lowercase()} wallpaper to save it here."
                },
                style = MaterialTheme.typography.bodyMedium.copy(fontSize = 14.sp),
                color = FavTextMuted,
                textAlign = TextAlign.Center,
            )
            Spacer(modifier = Modifier.height(4.dp))
            Button(
                onClick = if (isTotallyEmpty) onExploreClick else onShowAllClick,
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = FavCrimson,
                    contentColor = Color.White,
                ),
                modifier = Modifier
                    .height(48.dp)
                    .testTag("favorites_empty_cta"),
            ) {
                Text(
                    text = if (isTotallyEmpty) {
                        stringResource(id = R.string.favorites_explore_cta)
                    } else {
                        "View All Favorites"
                    },
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                )
            }
        }
    }
}
