package com.example.ui.screens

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
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import com.example.ui.theme.KuroIcons
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.request.CachePolicy
import coil.request.ImageRequest
import coil.size.Precision
import coil.size.Scale
import com.example.domain.model.AppWallpaper
import com.example.domain.model.MatchingWallpaperItem
import com.example.domain.model.SeriesCollectionItem
import com.example.domain.model.StaticCatalogFacets
import com.example.ui.components.WallpaperStaggeredCard
import com.example.ui.components.rememberSharedShimmerOffset
import com.example.ui.state.CollectionChipItem
import com.example.ui.theme.CrimsonBlade
import com.example.ui.theme.HairlineBorder
import com.example.ui.theme.InkMuted
import com.example.ui.theme.InkWhite
import com.example.ui.theme.ObsidianSurface
import com.example.ui.theme.ObsidianSurfaceElevated
import com.example.ui.theme.ObsidianVoid
import com.example.ui.theme.PremiumGold
import com.kuroanimelivewallpapers.app.R

private val COLLECTION_LIVE_RED = Color(0xFFFF3B30)
private val COLLECTION_PHONE_BACKDROP = Color(0xFF0E0D15)
private val COLLECTION_GRID_EDGE_PADDING = 10.dp
private val COLLECTION_SECTION_EXTRA_PADDING = 6.dp
private val COLLECTION_TOKEN_SPLIT_REGEX = Regex("[^\\p{L}\\p{N}]+")

private val PROTECTED_STYLE_TAGS = setOf(
    "anime", "amoled", "dark", "light", "aesthetic", "minimal", "minimalist",
    "cute", "kawaii", "cyberpunk", "neon", "fantasy", "pastel", "retro",
    "vaporwave", "lofi", "scifi", "sci-fi", "monochrome", "night", "sunset",
    "sakura", "samurai", "mecha", "chibi", "gothic", "cool", "sad", "epic",
    "calm", "cozy", "nature", "city", "space", "galaxy", "moon", "rain",
    "red", "blue", "pink", "purple", "white", "gold", "crimson", "violet",
    "cyan", "girl", "boy", "couple", "portrait", "artwork", "illustration",
    "digital", "ai", "3d", "live",
)

private val KNOWN_SERIES_FRAGMENT_STOPWORDS = setOf(
    "solo", "leveling", "hero", "academia", "shadow", "arise", "bleach",
    "piece", "clover", "slayer", "kaisen", "jujutsu", "chainsaw", "titan",
    "ghoul", "naruto", "sasuke", "goku", "vegeta", "luffy", "zoro", "gojo",
    "sukuna", "jinwoo", "sung", "tanjiro", "nezuko", "ichigo", "frieren",
    "eminence", "overlord", "midoriya", "bakugo", "todoroki", "deku", "asta",
    "eren", "levi", "mikasa", "kaneki", "denji", "makima", "anya", "yor",
)

private val CURATED_FALLBACK_STYLE_TAGS = listOf(
    "anime", "amoled", "dark", "light", "aesthetic", "minimal", "cute", "cyberpunk",
)

@Composable
fun CollectionScreen(
    liveWallpapers: List<AppWallpaper>,
    staticFacets: StaticCatalogFacets,
    topFourAnimeSeries: List<SeriesCollectionItem> = emptyList(),
    popularChips: List<CollectionChipItem> = emptyList(),
    matchingWallpapers: List<MatchingWallpaperItem>,
    moreWallpapers: List<AppWallpaper>,
    favoriteIdsState: State<Set<String>>,
    onOpenLiveWallpaper: (AppWallpaper) -> Unit,
    onViewAllLive: () -> Unit,
    onOpenSeriesWallpaper: (AppWallpaper) -> Unit,
    onViewAllAnimeSeries: () -> Unit,
    onOpenMatchingDetail: (MatchingWallpaperItem) -> Unit,
    onViewAllMatching: () -> Unit,
    onSelectPopularChip: (query: String, isTag: Boolean) -> Unit,
    onOpenMoreWallpaper: (AppWallpaper) -> Unit,
    onViewAllMore: () -> Unit = {},
    onToggleFavorite: (AppWallpaper) -> Unit,
    onOpenFavorites: () -> Unit = {},
    isLoading: Boolean = false,
    errorMessage: String? = null,
    onRetry: () -> Unit = {},
    scrollToTopTick: Int = 0,
    modifier: Modifier = Modifier,
) {
    val gridState = rememberLazyGridState()
    var lastHandledScrollTick by rememberSaveable { mutableIntStateOf(scrollToTopTick) }

    LaunchedEffect(scrollToTopTick) {
        if (scrollToTopTick != lastHandledScrollTick) {
            lastHandledScrollTick = scrollToTopTick
            if (gridState.firstVisibleItemIndex > 0 || gridState.firstVisibleItemScrollOffset > 0) {
                if (gridState.firstVisibleItemIndex <= 10) {
                    gridState.animateScrollToItem(0)
                } else {
                    gridState.scrollToItem(0, 0)
                }
            }
        }
    }

    val resolvedTopFourSeries = remember(topFourAnimeSeries, staticFacets.allSeriesCollections) {
        if (topFourAnimeSeries.isNotEmpty()) {
            topFourAnimeSeries
        } else {
            staticFacets.allSeriesCollections.take(4)
        }
    }

    val chipRows by produceState(
        initialValue = emptyList<CollectionChipItem>() to emptyList<CollectionChipItem>(),
        keys = arrayOf(
            popularChips,
            staticFacets.popularSeries,
            staticFacets.popularTags,
            staticFacets.allSeriesCollections,
        ),
    ) {
        value = withContext(Dispatchers.Default) {
            resolveCollectionChipRows(
                popularChips = popularChips,
                staticFacets = staticFacets,
            )
        }
    }
    val (trendingSeriesChips, styleTagChips) = chipRows
    val safeLiveWallpapers = remember(liveWallpapers) { liveWallpapers.distinctBy { it.id }.take(12) }
    val safeMatchingWallpapers = remember(matchingWallpapers) { matchingWallpapers.distinctBy { it.id }.take(10) }
    val safeMoreWallpapers = remember(moreWallpapers) { moreWallpapers.distinctBy { it.id } }
    val isAllBlocksEmpty = safeLiveWallpapers.isEmpty() &&
            resolvedTopFourSeries.isEmpty() &&
            safeMatchingWallpapers.isEmpty() &&
            trendingSeriesChips.isEmpty() &&
            styleTagChips.isEmpty() &&
            safeMoreWallpapers.isEmpty()

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .background(ObsidianVoid),
    ) {
        val columnCount = if (maxWidth >= 600.dp) 5 else 3
        val sharedShimmerOffset = rememberSharedShimmerOffset()

        LazyVerticalGrid(
            state = gridState,
            columns = GridCells.Fixed(columnCount),
            contentPadding = PaddingValues(
                start = COLLECTION_GRID_EDGE_PADDING,
                end = COLLECTION_GRID_EDGE_PADDING,
                top = 12.dp,
                bottom = 28.dp,
            ),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier
                .fillMaxSize()
                .testTag("collection_screen_grid"),
        ) {
            // Screen Title + Compact Saved ♡ shortcut pill
            item(key = "collection_title", contentType = "header", span = { GridItemSpan(maxLineSpan) }) {
                val savedCount = favoriteIdsState.value.size
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(
                            start = COLLECTION_SECTION_EXTRA_PADDING,
                            end = COLLECTION_SECTION_EXTRA_PADDING,
                            bottom = 8.dp,
                        ),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = stringResource(id = R.string.nav_categories),
                        style = MaterialTheme.typography.headlineLarge,
                        color = InkWhite,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    Spacer(modifier = Modifier.width(12.dp))
                    Box(
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .clip(RoundedCornerShape(50))
                            .clickable(onClick = onOpenFavorites)
                            .testTag("collection_saved_button"),
                        contentAlignment = Alignment.CenterEnd,
                    ) {
                        Surface(
                            shape = RoundedCornerShape(50),
                            color = Color(0xFF15151F),
                            border = BorderStroke(1.dp, Color(0xFF252536)),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 13.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Favorite,
                                    contentDescription = stringResource(id = R.string.collection_saved_cd),
                                    tint = Color(0xFFE11D48),
                                    modifier = Modifier.size(16.dp),
                                )
                                Text(
                                    text = if (savedCount > 0) {
                                        "${stringResource(id = R.string.collection_saved_button)} · $savedCount"
                                    } else {
                                        stringResource(id = R.string.collection_saved_button)
                                    },
                                    style = MaterialTheme.typography.labelMedium.copy(
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.SemiBold,
                                    ),
                                    color = Color(0xFFF4F4F8),
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                }
            }

            if (isAllBlocksEmpty) {
                item(
                    key = "collection_empty_or_loading",
                    contentType = "empty_or_loading",
                    span = { GridItemSpan(maxLineSpan) },
                ) {
                    if (isLoading) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = COLLECTION_SECTION_EXTRA_PADDING, vertical = 56.dp)
                                .testTag("collection_loading_state"),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            CircularProgressIndicator(
                                color = CrimsonBlade,
                                strokeWidth = 2.5.dp,
                                modifier = Modifier.size(28.dp),
                            )
                            Text(
                                text = stringResource(id = R.string.categories_loading),
                                style = MaterialTheme.typography.bodyMedium,
                                color = InkMuted,
                            )
                        }
                    } else {
                        Surface(
                            color = ObsidianSurfaceElevated,
                            shape = RoundedCornerShape(22.dp),
                            border = BorderStroke(1.dp, HairlineBorder),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = COLLECTION_SECTION_EXTRA_PADDING, end = COLLECTION_SECTION_EXTRA_PADDING, top = 12.dp)
                                .testTag("collection_empty_state"),
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 24.dp, vertical = 32.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Icon(
                                    imageVector = KuroIcons.CloudOff,
                                    contentDescription = null,
                                    tint = CrimsonBlade,
                                    modifier = Modifier.size(36.dp),
                                )
                                Text(
                                    text = "Unable to load Collections",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = InkWhite,
                                    fontWeight = FontWeight.Bold,
                                    textAlign = TextAlign.Center,
                                )
                                Text(
                                    text = errorMessage?.takeIf { it.isNotBlank() }
                                        ?: "Check your internet connection and tap Retry to load anime collections.",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = InkMuted,
                                    textAlign = TextAlign.Center,
                                )
                                Spacer(modifier = Modifier.height(4.dp))
                                Button(
                                    onClick = onRetry,
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = CrimsonBlade,
                                        contentColor = InkWhite,
                                    ),
                                    shape = RoundedCornerShape(50),
                                    contentPadding = PaddingValues(horizontal = 24.dp, vertical = 12.dp),
                                    modifier = Modifier
                                        .defaultMinSize(minHeight = 48.dp)
                                        .testTag("collection_retry_button"),
                                ) {
                                    Text(
                                        text = "Retry",
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Block 1: Live wallpapers + "View all →"
            if (safeLiveWallpapers.isNotEmpty()) {
                item(key = "collection_live_block", contentType = "live_section", span = { GridItemSpan(maxLineSpan) }) {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.padding(
                            start = COLLECTION_SECTION_EXTRA_PADDING,
                            end = COLLECTION_SECTION_EXTRA_PADDING,
                            bottom = 6.dp,
                        ),
                    ) {
                        CollectionSectionHeader(
                            title = stringResource(id = R.string.collection_live_wallpapers),
                            onViewAll = onViewAllLive,
                            viewAllTestTag = "collection_live_view_all",
                        )
                        LazyRow(
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("collection_live_row"),
                        ) {
                            items(
                                items = safeLiveWallpapers,
                                key = { "col_live_${it.id}" },
                                contentType = { "live_card" },
                            ) { liveItem ->
                                val isFav by remember(liveItem.id, favoriteIdsState) {
                                    derivedStateOf { liveItem.id in favoriteIdsState.value }
                                }
                                CollectionLiveCard(
                                    wallpaper = liveItem,
                                    isFavorite = isFav,
                                    onClick = { onOpenLiveWallpaper(liveItem) },
                                    onToggleFavorite = { onToggleFavorite(liveItem) },
                                )
                            }
                        }
                    }
                }
            }

            // Block 2: Anime Series (2x2 grid of Top 4 series) + "View all →"
            if (resolvedTopFourSeries.isNotEmpty()) {
                item(key = "collection_anime_series_block", contentType = "series_section", span = { GridItemSpan(maxLineSpan) }) {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.padding(
                            start = COLLECTION_SECTION_EXTRA_PADDING,
                            end = COLLECTION_SECTION_EXTRA_PADDING,
                            top = 12.dp,
                            bottom = 6.dp,
                        ),
                    ) {
                        CollectionSectionHeader(
                            title = stringResource(id = R.string.collection_anime_series),
                            onViewAll = onViewAllAnimeSeries,
                            viewAllTestTag = "collection_series_view_all",
                        )
                        val rows = remember(resolvedTopFourSeries) { resolvedTopFourSeries.chunked(2) }
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            rows.forEach { rowItems ->
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    rowItems.forEach { series ->
                                        CollectionAnimeSeriesCard(
                                            series = series,
                                            onClick = {
                                                series.previewWallpapers.firstOrNull()
                                                    ?.let(onOpenSeriesWallpaper)
                                            },
                                            modifier = Modifier.weight(1f),
                                        )
                                    }
                                    if (rowItems.size == 1) {
                                        Spacer(modifier = Modifier.weight(1f))
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Block 3: Matching + "View all →"
            if (safeMatchingWallpapers.isNotEmpty()) {
                item(key = "collection_matching_block", contentType = "matching_section", span = { GridItemSpan(maxLineSpan) }) {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.padding(
                            start = COLLECTION_SECTION_EXTRA_PADDING,
                            end = COLLECTION_SECTION_EXTRA_PADDING,
                            top = 12.dp,
                            bottom = 6.dp,
                        ),
                    ) {
                        CollectionSectionHeader(
                            title = stringResource(id = R.string.collection_matching),
                            onViewAll = onViewAllMatching,
                            viewAllTestTag = "collection_matching_view_all",
                        )
                        LazyRow(
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("collection_matching_row"),
                        ) {
                            items(
                                items = safeMatchingWallpapers,
                                key = { "col_matching_${it.id}" },
                                contentType = { "matching_card" },
                            ) { matchingItem ->
                                CollectionCompactMatchingCard(
                                    item = matchingItem,
                                    onClick = { onOpenMatchingDetail(matchingItem) },
                                )
                            }
                        }
                    }
                }
            }

            // Block 4: Popular tags & series (2 horizontal scrolling LazyRows)
            if (trendingSeriesChips.isNotEmpty() || styleTagChips.isNotEmpty()) {
                item(key = "collection_popular_chips_block", contentType = "chips_section", span = { GridItemSpan(maxLineSpan) }) {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 12.dp, bottom = 6.dp),
                    ) {
                        Text(
                            text = stringResource(id = R.string.collection_popular_tags_series),
                            style = MaterialTheme.typography.titleMedium,
                            color = InkWhite,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = COLLECTION_SECTION_EXTRA_PADDING),
                        )

                        // Row 1: Trending Series (up to 10 popular series)
                        if (trendingSeriesChips.isNotEmpty()) {
                            LazyRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                contentPadding = PaddingValues(horizontal = 16.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .bleedHorizontal(COLLECTION_GRID_EDGE_PADDING)
                                    .testTag("collection_popular_series_row"),
                            ) {
                                items(
                                    items = trendingSeriesChips,
                                    key = { "col_series_chip_${it.query.lowercase()}" },
                                    contentType = { "popular_series_chip" },
                                ) { chip ->
                                    Surface(
                                        onClick = { onSelectPopularChip(chip.query, chip.isTag) },
                                        shape = RoundedCornerShape(50),
                                        color = ObsidianSurfaceElevated,
                                        border = BorderStroke(1.dp, CrimsonBlade.copy(alpha = 0.35f)),
                                        modifier = Modifier.testTag(
                                            "collection_chip_${chip.query.lowercase().replace(' ', '_')}",
                                        ),
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                                            modifier = Modifier.padding(horizontal = 13.dp, vertical = 8.dp),
                                        ) {
                                            Icon(
                                                imageVector = KuroIcons.LocalFireDepartment,
                                                contentDescription = null,
                                                tint = CrimsonBlade,
                                                modifier = Modifier.size(14.dp),
                                            )
                                            Text(
                                                text = chip.label,
                                                style = MaterialTheme.typography.labelLarge,
                                                color = InkWhite,
                                                fontWeight = FontWeight.Medium,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        // Row 2: Style Tags (filtered against series name fragments)
                        if (styleTagChips.isNotEmpty()) {
                            LazyRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                contentPadding = PaddingValues(horizontal = 16.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .bleedHorizontal(COLLECTION_GRID_EDGE_PADDING)
                                    .testTag("collection_popular_tags_row"),
                            ) {
                                items(
                                    items = styleTagChips,
                                    key = { "col_tag_chip_${it.query.lowercase()}" },
                                    contentType = { "popular_tag_chip" },
                                ) { chip ->
                                    Surface(
                                        onClick = { onSelectPopularChip(chip.query, chip.isTag) },
                                        shape = RoundedCornerShape(50),
                                        color = ObsidianSurface,
                                        border = BorderStroke(1.dp, HairlineBorder),
                                        modifier = Modifier.testTag(
                                            "collection_chip_${chip.query.lowercase().replace(' ', '_')}",
                                        ),
                                    ) {
                                        Text(
                                            text = chip.label,
                                            style = MaterialTheme.typography.labelLarge,
                                            color = InkWhite.copy(alpha = 0.90f),
                                            fontWeight = FontWeight.Medium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.padding(horizontal = 13.dp, vertical = 8.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Block 5: More wallpapers header + "View all →" + uniform 3-column 9:16 grid
            if (safeMoreWallpapers.isNotEmpty()) {
                item(key = "collection_more_header", contentType = "header", span = { GridItemSpan(maxLineSpan) }) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(
                                start = COLLECTION_SECTION_EXTRA_PADDING,
                                end = COLLECTION_SECTION_EXTRA_PADDING,
                                top = 10.dp,
                                bottom = 2.dp,
                            ),
                    ) {
                        CollectionSectionHeader(
                            title = stringResource(id = R.string.collection_more_wallpapers),
                            onViewAll = onViewAllMore,
                            viewAllTestTag = "collection_more_view_all",
                        )
                    }
                }

                itemsIndexed(
                    items = safeMoreWallpapers,
                    key = { _, wp -> "col_more_${wp.id}" },
                    contentType = { _, _ -> "collection_more_wallpaper" },
                ) { _, wallpaper ->
                    val isFav by remember(wallpaper.id, favoriteIdsState) {
                        derivedStateOf { wallpaper.id in favoriteIdsState.value }
                    }
                    WallpaperStaggeredCard(
                        wallpaper = wallpaper,
                        staggeredRatio = 9f / 16f,
                        isFavorite = isFav,
                        compactMode = true,
                        sharedShimmerOffset = sharedShimmerOffset,
                        onClick = { onOpenMoreWallpaper(wallpaper) },
                        onToggleFavorite = { onToggleFavorite(wallpaper) },
                    )
                }
            }
        }
    }
}

private fun Modifier.bleedHorizontal(padding: Dp): Modifier = this.layout { measurable, constraints ->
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

internal fun resolveCollectionChipRows(
    popularChips: List<CollectionChipItem>,
    staticFacets: StaticCatalogFacets,
): Pair<List<CollectionChipItem>, List<CollectionChipItem>> {
    val seenSeries = HashSet<String>()
    val trendingSeries = ArrayList<CollectionChipItem>(10)

    fun addSeries(displayName: String, query: String = displayName) {
        if (trendingSeries.size >= 10) return
        val cleanLabel = displayName.trim()
        val cleanQuery = query.trim()
        val key = cleanQuery.lowercase()
        if (cleanLabel.isNotEmpty() && key.isNotEmpty() && key != "other" && seenSeries.add(key)) {
            trendingSeries.add(
                CollectionChipItem(
                    label = cleanLabel,
                    query = cleanQuery,
                    isTag = false,
                ),
            )
        }
    }

    popularChips.filter { !it.isTag }.forEach { chip -> addSeries(chip.label, chip.query) }
    staticFacets.popularSeries.forEach { series -> addSeries(series.displayName) }
    staticFacets.allSeriesCollections
        .filterNot { it.normalizedKey == com.example.data.repository.StaticCatalogRepository.OTHER_SERIES_KEY }
        .forEach { series -> addSeries(series.displayName) }

    val seriesExcludedTokens = HashSet<String>(KNOWN_SERIES_FRAGMENT_STOPWORDS)
    fun recordSeriesWords(name: String) {
        val lower = name.trim().lowercase()
        if (lower.isEmpty()) return
        seriesExcludedTokens.add(lower)
        val compact = lower.replace(COLLECTION_TOKEN_SPLIT_REGEX, "")
        if (compact.length >= 2) seriesExcludedTokens.add(compact)
        lower.split(COLLECTION_TOKEN_SPLIT_REGEX)
            .filter { it.length >= 2 }
            .forEach { seriesExcludedTokens.add(it) }
    }
    trendingSeries.forEach { recordSeriesWords(it.query) }
    staticFacets.popularSeries.forEach { recordSeriesWords(it.displayName) }
    staticFacets.allSeriesCollections.forEach { recordSeriesWords(it.displayName) }

    val seenTags = HashSet<String>()
    val styleTags = ArrayList<CollectionChipItem>(14)

    fun addStyleTag(rawTag: String) {
        if (styleTags.size >= 14) return
        val clean = rawTag.trim().removePrefix("#").trim()
        val lower = clean.lowercase()
        val compact = lower.replace(COLLECTION_TOKEN_SPLIT_REGEX, "")
        if (lower.isEmpty() || compact.length < 2) return
        val isProtectedStyle = lower in PROTECTED_STYLE_TAGS || compact in PROTECTED_STYLE_TAGS
        if (!isProtectedStyle) {
            if (lower in seriesExcludedTokens || compact in seriesExcludedTokens) return
            val tokens = lower.split(COLLECTION_TOKEN_SPLIT_REGEX).filter { it.isNotEmpty() }
            if (tokens.any { it in seriesExcludedTokens }) return
        }
        if (seenTags.add(lower)) {
            styleTags.add(
                CollectionChipItem(
                    label = "#$clean",
                    query = clean,
                    isTag = true,
                ),
            )
        }
    }

    popularChips.filter { it.isTag }.forEach { chip -> addStyleTag(chip.query) }
    staticFacets.popularTags.forEach { tag -> addStyleTag(tag.tag) }

    val hasAnyCatalogSource = popularChips.isNotEmpty() ||
            staticFacets.popularSeries.isNotEmpty() ||
            staticFacets.popularTags.isNotEmpty() ||
            staticFacets.allSeriesCollections.isNotEmpty()
    if (hasAnyCatalogSource && styleTags.size < 6) {
        CURATED_FALLBACK_STYLE_TAGS.forEach { fallback -> addStyleTag(fallback) }
    }

    return trendingSeries to styleTags
}

@Composable
private fun CollectionSectionHeader(
    title: String,
    onViewAll: () -> Unit,
    viewAllTestTag: String,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 40.dp),
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            color = InkWhite,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            modifier = Modifier
                .clip(RoundedCornerShape(50))
                .clickable(onClick = onViewAll)
                .padding(horizontal = 10.dp, vertical = 6.dp)
                .testTag(viewAllTestTag),
        ) {
            Text(
                text = stringResource(id = R.string.collection_view_all),
                style = MaterialTheme.typography.labelLarge,
                color = CrimsonBlade,
                fontWeight = FontWeight.SemiBold,
            )
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.ArrowForward,
                contentDescription = "$title view all",
                tint = CrimsonBlade,
                modifier = Modifier.size(15.dp),
            )
        }
    }
}

@Composable
private fun CollectionLiveCard(
    wallpaper: AppWallpaper,
    isFavorite: Boolean,
    onClick: () -> Unit,
    onToggleFavorite: () -> Unit,
) {
    val context = LocalContext.current
    val thumbUrl = wallpaper.thumbnailUrl.ifBlank { wallpaper.imageUrl }
    val shape = RoundedCornerShape(16.dp)
    val request = remember(thumbUrl) {
        ImageRequest.Builder(context)
            .data(thumbUrl)
            .size(320, 560)
            .scale(Scale.FILL)
            .precision(Precision.INEXACT)
            .memoryCachePolicy(CachePolicy.ENABLED)
            .diskCachePolicy(CachePolicy.ENABLED)
            .crossfade(false)
            .build()
    }

    Box(
        modifier = Modifier
            .width(126.dp)
            .aspectRatio(0.58f)
            .clip(shape)
            .background(ObsidianSurfaceElevated)
            .border(1.dp, HairlineBorder, shape)
            .clickable(onClick = onClick)
            .testTag("collection_live_card_${wallpaper.id}"),
    ) {
        AsyncImage(
            model = request,
            contentDescription = wallpaper.title,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(),
        )

        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        0.0f to Color.Black.copy(alpha = 0.34f),
                        0.32f to Color.Transparent,
                        0.72f to Color.Transparent,
                        1.0f to Color.Black.copy(alpha = 0.52f),
                    ),
                ),
        )

        // Top-left: red dot + "Live" pill badge
        Surface(
            shape = RoundedCornerShape(50),
            color = Color.Black.copy(alpha = 0.62f),
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(8.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(COLLECTION_LIVE_RED),
                )
                Text(
                    text = "Live",
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                    ),
                    color = InkWhite,
                )
            }
        }

        // Top-right: crown icon
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(8.dp)
                .size(24.dp)
                .clip(CircleShape)
                .background(Color.Black.copy(alpha = 0.56f)),
        ) {
            Icon(
                imageVector = KuroIcons.WorkspacePremium,
                contentDescription = null,
                tint = PremiumGold,
                modifier = Modifier.size(14.dp),
            )
        }

        // Bottom-right: heart toggle button
        IconButton(
            onClick = onToggleFavorite,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(4.dp)
                .size(36.dp)
                .clip(CircleShape)
                .background(Color.Black.copy(alpha = 0.52f)),
        ) {
            Icon(
                imageVector = if (isFavorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                contentDescription = if (isFavorite) "Remove favorite" else "Save favorite",
                tint = if (isFavorite) CrimsonBlade else InkWhite,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

@Composable
private fun CollectionAnimeSeriesCard(
    series: SeriesCollectionItem,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val shape = RoundedCornerShape(16.dp)

    Column(
        modifier = modifier
            .clip(shape)
            .background(ObsidianSurfaceElevated)
            .border(1.dp, HairlineBorder, shape)
            .clickable(onClick = onClick)
            .testTag("collection_series_card_${series.normalizedKey}"),
    ) {
        // 3 vertical artworks side-by-side (spacedBy(2.dp), height = 112.dp)
        Row(
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            modifier = Modifier
                .fillMaxWidth()
                .height(112.dp)
                .background(COLLECTION_PHONE_BACKDROP),
        ) {
            for (slot in 0 until 3) {
                val wp = series.previewWallpapers.getOrNull(slot)
                if (wp != null) {
                    val thumbUrl = wp.thumbnailUrl.ifBlank { wp.imageUrl }
                    val request = remember(thumbUrl) {
                        ImageRequest.Builder(context)
                            .data(thumbUrl)
                            .size(220, 380)
                            .scale(Scale.FILL)
                            .precision(Precision.INEXACT)
                            .memoryCachePolicy(CachePolicy.ENABLED)
                            .diskCachePolicy(CachePolicy.ENABLED)
                            .crossfade(false)
                            .build()
                    }
                    AsyncImage(
                        model = request,
                        contentDescription = "${series.displayName} preview ${slot + 1}",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight(),
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .background(ObsidianSurfaceElevated),
                    )
                }
            }
        }

        // Bottom row: Series name (1 line ellipsize) + small arrow →
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 10.dp),
        ) {
            Text(
                text = series.displayName,
                style = MaterialTheme.typography.labelLarge,
                color = InkWhite,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Spacer(modifier = Modifier.width(6.dp))
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.ArrowForward,
                contentDescription = "Open ${series.displayName}",
                tint = InkMuted,
                modifier = Modifier.size(15.dp),
            )
        }
    }
}

@Composable
private fun CollectionCompactMatchingCard(
    item: MatchingWallpaperItem,
    onClick: () -> Unit,
) {
    val context = LocalContext.current
    val shape = RoundedCornerShape(16.dp)
    val displayParts = remember(item.parts) {
        if (item.parts.size >= 3) item.parts.take(3) else item.parts.take(2)
    }
    val cardWidth = if (displayParts.size >= 3) 204.dp else 166.dp

    Column(
        modifier = Modifier
            .width(cardWidth)
            .clip(shape)
            .background(ObsidianSurfaceElevated)
            .border(1.dp, HairlineBorder, shape)
            .clickable(onClick = onClick)
            .padding(10.dp)
            .testTag("collection_matching_card_${item.id}"),
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(if (displayParts.size >= 3) 4.dp else 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth(),
        ) {
            displayParts.forEach { part ->
                val url = part.thumbUrl.ifBlank { part.fullUrl }
                val phoneShape = RoundedCornerShape(11.dp)
                val request = remember(url) {
                    ImageRequest.Builder(context)
                        .data(url)
                        .size(240, 480)
                        .scale(Scale.FILL)
                        .precision(Precision.INEXACT)
                        .memoryCachePolicy(CachePolicy.ENABLED)
                        .diskCachePolicy(CachePolicy.ENABLED)
                        .crossfade(false)
                        .build()
                }
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .aspectRatio(0.49f)
                        .clip(phoneShape)
                        .background(COLLECTION_PHONE_BACKDROP)
                        .border(2.dp, Color.Black, phoneShape),
                ) {
                    AsyncImage(
                        model = request,
                        contentDescription = "${item.title} ${part.label}",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                    Text(
                        text = "9:41",
                        color = Color.White,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        style = MaterialTheme.typography.labelSmall.copy(
                            shadow = Shadow(
                                color = Color.Black.copy(alpha = 0.7f),
                                offset = Offset(0f, 1f),
                                blurRadius = 4f,
                            ),
                        ),
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .padding(top = 8.dp),
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(8.dp))

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(
                text = item.title,
                style = MaterialTheme.typography.labelMedium,
                color = InkWhite,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = item.phoneCountBadge,
                style = MaterialTheme.typography.labelSmall,
                color = InkMuted,
                maxLines = 1,
            )
        }
    }
}
