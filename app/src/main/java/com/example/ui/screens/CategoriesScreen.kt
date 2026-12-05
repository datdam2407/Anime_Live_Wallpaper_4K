package com.example.ui.screens


import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Search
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import coil.request.CachePolicy
import coil.request.ImageRequest
import coil.size.Precision
import coil.size.Scale
import com.example.KuroWallApplication
import com.example.ads.NativeAdCard
import com.example.ads.NativeAdManager
import com.example.ads.NativeAdStyle
import com.example.ads.calculateProgressiveAdPositions
import com.example.data.repository.StaticCatalogRepository
import com.example.domain.model.AppWallpaper
import com.example.domain.model.SeriesCollectionItem
import com.example.domain.model.toSearchKey
import com.example.ui.theme.CrimsonBlade
import com.example.ui.theme.HairlineBorder
import com.example.ui.theme.InkMuted
import com.example.ui.theme.InkWhite
import com.example.ui.theme.ObsidianSurfaceElevated
import com.example.ui.theme.ObsidianVoid
import com.kuroanimelivewallpapers.app.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext


private fun filterSeriesCollections(
    seriesCollections: List<SeriesCollectionItem>,
    trimmedQuery: String,
): List<SeriesCollectionItem> {
    if (trimmedQuery.isEmpty()) return seriesCollections
    val queryLower = trimmedQuery.lowercase()
    val normalizedQuery = trimmedQuery.toSearchKey()
    return seriesCollections.filter { series ->
        series.displayNameLower.contains(queryLower) ||
                series.normalizedKey.contains(queryLower) ||
                (normalizedQuery.isNotEmpty() &&
                        (series.normalizedKey.contains(normalizedQuery) ||
                                series.displayNameSearchKey.contains(normalizedQuery)))
    }
}


private sealed interface SeriesFeedGridEntry {
    data class SeriesRow(val series: SeriesCollectionItem) : SeriesFeedGridEntry
    data class NativeAdSlot(val slotKey: String) : SeriesFeedGridEntry
}


private fun buildSeriesEntriesWithProgressiveAds(
    seriesList: List<SeriesCollectionItem>,
    includeAds: Boolean,
): List<SeriesFeedGridEntry> {
    if (seriesList.isEmpty()) return emptyList()
    if (!includeAds) {
        return seriesList.map { SeriesFeedGridEntry.SeriesRow(it) }
    }
    val thresholds = calculateProgressiveAdPositions(totalItems = seriesList.size).toSet()
    if (thresholds.isEmpty()) {
        return seriesList.map { SeriesFeedGridEntry.SeriesRow(it) }
    }
    val entries = ArrayList<SeriesFeedGridEntry>(seriesList.size + thresholds.size)
    seriesList.forEachIndexed { index, series ->
        entries += SeriesFeedGridEntry.SeriesRow(series)
        val countSoFar = index + 1
        if (countSoFar in thresholds) {
            entries += SeriesFeedGridEntry.NativeAdSlot(slotKey = "anime_series_ad_$countSoFar")
        }
    }
    return entries
}


/**
 * Displays the complete Anime Series catalog from [StaticCatalogFacets.allSeriesCollections]
 * sorted descending by wallpaper count, rendered as 4-image vertical strips with overflow count
 * badges on the 4th tile and progressive Native Ads interspersed.
 */
@Composable
fun CategoriesScreen(
    seriesCollections: List<SeriesCollectionItem>,
    filterText: String,
    onFilterChange: (String) -> Unit,
    onOpenSeriesWallpaper: (AppWallpaper) -> Unit,
    onOpenOtherSeriesWallpaper: (AppWallpaper) -> Unit = onOpenSeriesWallpaper,
    onBack: (() -> Unit)? = null,
    isLoading: Boolean = false,
    errorMessage: String? = null,
    onRetry: () -> Unit = {},
    scrollToTopTick: Int = 0,
    modifier: Modifier = Modifier,
    nativeAdManager: NativeAdManager? = null,
) {
    val context = LocalContext.current
    if (onBack != null) {
        BackHandler { onBack() }
    }
    val gridState = rememberLazyGridState()
    var lastHandledScrollTick by rememberSaveable { mutableIntStateOf(scrollToTopTick) }
    var lastHandledFilterText by rememberSaveable { mutableStateOf(filterText) }


    val trimmedFilter = filterText.trim()
    var filteredSeries by remember {
        mutableStateOf(
            if (trimmedFilter.isEmpty()) {
                seriesCollections
            } else {
                filterSeriesCollections(seriesCollections, trimmedFilter)
            },
        )
    }
    var appliedFilterText by remember { mutableStateOf(trimmedFilter) }
    var appliedSeriesCollections by remember { mutableStateOf(seriesCollections) }
    val isFiltering = seriesCollections.isNotEmpty() &&
            (trimmedFilter != appliedFilterText || seriesCollections !== appliedSeriesCollections)


    LaunchedEffect(seriesCollections, trimmedFilter) {
        if (trimmedFilter == appliedFilterText && seriesCollections === appliedSeriesCollections) {
            return@LaunchedEffect
        }
        if (trimmedFilter.isEmpty()) {
            filteredSeries = seriesCollections
            appliedFilterText = ""
            appliedSeriesCollections = seriesCollections
        } else {
            val isQueryEdit = trimmedFilter != appliedFilterText
            if (isQueryEdit) {
                delay(120L)
            }
            filteredSeries = withContext(Dispatchers.Default) {
                filterSeriesCollections(seriesCollections, trimmedFilter)
            }
            appliedFilterText = trimmedFilter
            appliedSeriesCollections = seriesCollections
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


    LaunchedEffect(filterText) {
        if (filterText != lastHandledFilterText) {
            lastHandledFilterText = filterText
            if (gridState.firstVisibleItemIndex > 0 || gridState.firstVisibleItemScrollOffset > 0) {
                gridState.scrollToItem(0, 0)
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


    LaunchedEffect(resolvedAdManager, canRequestAds, seriesCollections.isNotEmpty()) {
        if (canRequestAds && seriesCollections.isNotEmpty()) {
            resolvedAdManager?.preloadBuffer()
        }
    }


    var gridEntries by remember { mutableStateOf<List<SeriesFeedGridEntry>>(emptyList()) }
    LaunchedEffect(filteredSeries, canRequestAds) {
        gridEntries = withContext(Dispatchers.Default) {
            buildSeriesEntriesWithProgressiveAds(
                seriesList = filteredSeries.distinctBy { it.normalizedKey },
                includeAds = canRequestAds,
            )
        }
    }


    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .background(ObsidianVoid),
    ) {
        // 1 column on phones, 2 columns on tablets / expanded layouts
        val columnCount = if (maxWidth >= 600.dp) 2 else 1


        Column(modifier = Modifier.fillMaxSize()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.weight(1f),
                    ) {
                        if (onBack != null) {
                            IconButton(
                                onClick = onBack,
                                modifier = Modifier
                                    .size(48.dp)
                                    .testTag("all_anime_series_back_button"),
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                                    contentDescription = stringResource(id = R.string.setup_wallpaper_back_cd),
                                    tint = InkWhite,
                                )
                            }
                            Spacer(modifier = Modifier.width(4.dp))
                        }
                        Text(
                            text = stringResource(id = R.string.categories_screen_title),
                            style = MaterialTheme.typography.headlineLarge,
                            color = InkWhite,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Surface(
                        color = CrimsonBlade.copy(alpha = 0.18f),
                        shape = RoundedCornerShape(50),
                    ) {
                        Text(
                            text = stringResource(id = R.string.categories_series_count_badge, filteredSeries.size),
                            style = MaterialTheme.typography.labelMedium,
                            color = CrimsonBlade,
                            modifier = Modifier
                                .padding(horizontal = 10.dp, vertical = 5.dp)
                                .testTag("categories_series_count_badge"),
                        )
                    }
                }


                Spacer(modifier = Modifier.height(12.dp))


                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(ObsidianSurfaceElevated)
                        .border(1.dp, HairlineBorder, RoundedCornerShape(16.dp))
                        .padding(horizontal = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Search,
                        contentDescription = stringResource(id = R.string.categories_search_cd),
                        tint = InkMuted,
                        modifier = Modifier.size(20.dp),
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Box(modifier = Modifier.weight(1f)) {
                        if (filterText.isEmpty()) {
                            Text(
                                text = stringResource(id = R.string.categories_search_hint),
                                style = MaterialTheme.typography.bodyMedium,
                                color = InkMuted,
                            )
                        }
                        BasicTextField(
                            value = filterText,
                            onValueChange = onFilterChange,
                            singleLine = true,
                            textStyle = MaterialTheme.typography.bodyLarge.copy(color = InkWhite),
                            cursorBrush = SolidColor(CrimsonBlade),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("categories_search_input"),
                        )
                    }
                    if (filterText.isNotEmpty()) {
                        IconButton(
                            onClick = { onFilterChange("") },
                            modifier = Modifier.size(48.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = stringResource(id = R.string.categories_clear_filter_cd),
                                tint = InkMuted,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                }
            }


            LazyVerticalGrid(
                state = gridState,
                columns = GridCells.Fixed(columnCount),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 24.dp),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalArrangement = Arrangement.spacedBy(18.dp),
                modifier = Modifier
                    .fillMaxSize()
                    .testTag("categories_grid"),
            ) {
                if (seriesCollections.isEmpty()) {
                    item(
                        span = { GridItemSpan(maxLineSpan) },
                        key = "categories_empty_or_loading",
                        contentType = "categories_empty_or_loading",
                    ) {
                        if (isLoading) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 48.dp),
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
                                    .padding(top = 12.dp)
                                    .testTag("categories_empty_state"),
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
                                        text = "Unable to load Anime Series",
                                        style = MaterialTheme.typography.titleMedium,
                                        color = InkWhite,
                                        fontWeight = FontWeight.Bold,
                                        textAlign = TextAlign.Center,
                                    )
                                    Text(
                                        text = errorMessage?.takeIf { it.isNotBlank() }
                                            ?: "Please check your internet connection and try again.",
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
                                            .testTag("categories_retry_button"),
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
                } else if (filteredSeries.isEmpty() && !isFiltering) {
                    item(
                        span = { GridItemSpan(maxLineSpan) },
                        key = "categories_empty_filter_match",
                        contentType = "categories_empty_filter_match",
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 48.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = stringResource(id = R.string.categories_empty_match, filterText),
                                style = MaterialTheme.typography.bodyMedium,
                                color = InkMuted,
                            )
                        }
                    }
                } else {
                    items(
                        items = gridEntries,
                        key = { entry ->
                            when (entry) {
                                is SeriesFeedGridEntry.SeriesRow -> "series_row_${entry.series.normalizedKey}"
                                is SeriesFeedGridEntry.NativeAdSlot -> entry.slotKey
                            }
                        },
                        span = { entry ->
                            when (entry) {
                                is SeriesFeedGridEntry.SeriesRow -> GridItemSpan(1)
                                is SeriesFeedGridEntry.NativeAdSlot -> GridItemSpan(maxLineSpan)
                            }
                        },
                        contentType = { entry ->
                            when (entry) {
                                is SeriesFeedGridEntry.SeriesRow -> "series_strip_row"
                                is SeriesFeedGridEntry.NativeAdSlot -> "native_ad_slot"
                            }
                        },
                    ) { entry ->
                        when (entry) {
                            is SeriesFeedGridEntry.SeriesRow -> {
                                val isOtherRow = entry.series.normalizedKey == StaticCatalogRepository.OTHER_SERIES_KEY
                                SeriesCollectionStripRow(
                                    series = entry.series,
                                    onOpenWallpaper = { clickedWallpaper ->
                                        if (isOtherRow) {
                                            onOpenOtherSeriesWallpaper(clickedWallpaper)
                                        } else {
                                            onOpenSeriesWallpaper(clickedWallpaper)
                                        }
                                    },
                                )
                            }
                            is SeriesFeedGridEntry.NativeAdSlot -> {
                                NativeAdCard(
                                    style = NativeAdStyle.GRID_CARD,
                                    slotKey = entry.slotKey,
                                    nativeAdManager = resolvedAdManager,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}


@Composable
fun SeriesCollectionStripRow(
    series: SeriesCollectionItem,
    onOpenWallpaper: (AppWallpaper) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val firstWallpaper = series.previewWallpapers.firstOrNull()


    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag("series_collection_row_${series.normalizedKey}"),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .clip(RoundedCornerShape(10.dp))
                .clickable(
                    enabled = firstWallpaper != null,
                    role = Role.Button,
                    onClickLabel = stringResource(id = R.string.categories_open_series_cd, series.displayName),
                    onClick = { firstWallpaper?.let(onOpenWallpaper) },
                )
                .padding(horizontal = 4.dp, vertical = 8.dp)
                .testTag("series_collection_header_${series.normalizedKey}"),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = series.displayName,
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                color = InkWhite,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Spacer(modifier = Modifier.width(8.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = "${series.totalCount}",
                    style = MaterialTheme.typography.labelMedium,
                    color = InkMuted,
                )
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                    contentDescription = stringResource(id = R.string.categories_open_series_cd, series.displayName),
                    tint = InkMuted,
                    modifier = Modifier.size(18.dp),
                )
            }
        }


        Spacer(modifier = Modifier.height(4.dp))


        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(176.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(ObsidianSurfaceElevated)
                .border(1.dp, HairlineBorder, RoundedCornerShape(12.dp)),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            val overflowText = series.overflowBadgeText
            for (slotIndex in 0 until 4) {
                val wallpaper = series.previewWallpapers.getOrNull(slotIndex)
                if (wallpaper != null) {
                    val thumbUrl = wallpaper.thumbnailUrl.ifBlank { wallpaper.imageUrl }
                    val request = remember(thumbUrl) {
                        ImageRequest.Builder(context)
                            .data(thumbUrl)
                            .size(270, 480)
                            .precision(Precision.INEXACT)
                            .scale(Scale.FILL)
                            .memoryCachePolicy(CachePolicy.ENABLED)
                            .diskCachePolicy(CachePolicy.ENABLED)
                            .crossfade(140)
                            .build()
                    }
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .background(ObsidianSurfaceElevated)
                            .clickable(
                                role = Role.Image,
                                onClick = { onOpenWallpaper(wallpaper) },
                            )
                            .testTag("series_collection_thumb_${series.normalizedKey}_$slotIndex"),
                    ) {
                        AsyncImage(
                            model = request,
                            contentDescription = "${series.displayName} #${slotIndex + 1}",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize(),
                        )
                        if (slotIndex == 3 && overflowText != null) {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .background(Color.Black.copy(alpha = 0.58f)),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = overflowText,
                                    style = MaterialTheme.typography.titleLarge.copy(
                                        fontSize = 20.sp,
                                        fontWeight = FontWeight.ExtraBold,
                                    ),
                                    color = Color.White,
                                    maxLines = 1,
                                    softWrap = false,
                                )
                            }
                        }
                    }
                } else {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .background(ObsidianSurfaceElevated.copy(alpha = 0.55f)),
                    )
                }
            }
        }
    }
}