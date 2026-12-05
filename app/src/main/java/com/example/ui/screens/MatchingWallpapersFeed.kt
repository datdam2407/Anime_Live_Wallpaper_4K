package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.PageSize
import androidx.compose.foundation.pager.PagerDefaults
import androidx.compose.foundation.pager.PagerSnapDistance
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.imageLoader
import coil.request.CachePolicy
import coil.request.ImageRequest
import coil.size.Precision
import coil.size.Scale
import com.example.domain.model.MatchingFilterTab
import com.example.domain.model.MatchingPart
import com.example.domain.model.MatchingWallpaperItem
import com.example.ui.components.ShimmerBox
import com.example.ui.components.rememberSharedShimmerOffset
import com.example.ui.theme.CrimsonBlade
import com.example.ui.theme.HairlineBorder
import com.example.ui.theme.InkMuted
import com.example.ui.theme.InkWhite
import com.example.ui.theme.KuroIcons
import com.example.ui.theme.ObsidianSurfaceElevated
import com.example.ui.theme.ObsidianVoid
import com.kuroanimelivewallpapers.app.R
import kotlinx.coroutines.flow.distinctUntilChanged

private val MATCHING_PHONE_DARK_BACKDROP = Color(0xFF0E0D15)

@Composable
fun MatchingWallpapersFeed(
    items: List<MatchingWallpaperItem>,
    isLoading: Boolean,
    selectedFilterTab: MatchingFilterTab = MatchingFilterTab.HOT,
    onSelectFilterTab: (MatchingFilterTab) -> Unit = {},
    onItemClick: (MatchingWallpaperItem) -> Unit,
    onRetry: () -> Unit,
    errorMessage: String? = null,
    scrollToTopSignal: Int = 0,
    scrollToTopTick: Int = 0,
    isActivePage: Boolean = true,
    favoriteIdsState: State<Set<String>> = remember { mutableStateOf(emptySet()) },
    onToggleFavorite: (MatchingWallpaperItem) -> Unit = {},
    savedPageIndex: Int = 0,
    onPageChanged: (Int) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val latestOnPageChanged by rememberUpdatedState(onPageChanged)
    val safeItems = remember(items) {
        items
            .filter { item -> item.parts.isNotEmpty() }
            .distinctBy { it.id }
    }

    Column(modifier = modifier.fillMaxSize()) {
        MatchingFilterBar(
            selectedTab = selectedFilterTab,
            onSelectTab = onSelectFilterTab,
        )

        when {
            isLoading && safeItems.isEmpty() -> {
                val sharedShimmerOffset = rememberSharedShimmerOffset()
                Column(
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                ) {
                    repeat(2) {
                        MatchingShowcaseSkeleton(sharedShimmerOffset = sharedShimmerOffset)
                    }
                }
            }

            safeItems.isEmpty() -> {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    contentAlignment = Alignment.TopCenter,
                ) {
                    MatchingWallpapersEmptyCard(
                        errorMessage = errorMessage,
                        onRetry = onRetry,
                    )
                }
            }

            else -> {
                key(selectedFilterTab) {
                    val pagerState = rememberPagerState(
                        initialPage = savedPageIndex.coerceIn(0, (safeItems.size - 1).coerceAtLeast(0)),
                        pageCount = { safeItems.size },
                    )
                    LaunchedEffect(pagerState) {
                        snapshotFlow { pagerState.settledPage }
                            .distinctUntilChanged()
                            .collect { settled ->
                                latestOnPageChanged(settled)
                            }
                    }
                    var lastHandledFeedSignal by rememberSaveable(selectedFilterTab.name) {
                        mutableIntStateOf(scrollToTopSignal)
                    }
                    var lastHandledNavTick by rememberSaveable(selectedFilterTab.name) {
                        mutableIntStateOf(scrollToTopTick)
                    }

                    LaunchedEffect(scrollToTopSignal, isActivePage) {
                        if (scrollToTopSignal != lastHandledFeedSignal) {
                            lastHandledFeedSignal = scrollToTopSignal
                            if (isActivePage && pagerState.pageCount > 0 && pagerState.currentPage != 0) {
                                pagerState.scrollToPage(0.coerceIn(0, pagerState.pageCount - 1))
                            }
                        }
                    }

                    LaunchedEffect(scrollToTopTick, isActivePage) {
                        if (scrollToTopTick != lastHandledNavTick) {
                            lastHandledNavTick = scrollToTopTick
                            if (isActivePage && pagerState.pageCount > 0 && pagerState.currentPage != 0) {
                                val target = 0.coerceIn(0, pagerState.pageCount - 1)
                                if (pagerState.currentPage <= 6) {
                                    pagerState.animateScrollToPage(target)
                                } else {
                                    pagerState.scrollToPage(target)
                                }
                            }
                        }
                    }

                    // Prefetch Coil thumbnails for the next 3 matching sets ahead of the settled page
                    LaunchedEffect(isActivePage, pagerState.settledPage, safeItems) {
                        if (!isActivePage || safeItems.isEmpty()) return@LaunchedEffect
                        val imageLoader = context.imageLoader
                        val startIdx = (pagerState.settledPage + 1).coerceAtLeast(0)
                        val endIdx = minOf(pagerState.settledPage + 3, safeItems.lastIndex)
                        for (idx in startIdx..endIdx) {
                            val nextSet = safeItems.getOrNull(idx) ?: continue
                            nextSet.parts.take(3).forEach { part ->
                                val url = part.thumbUrl.ifBlank { part.fullUrl }
                                if (url.isNotBlank()) {
                                    imageLoader.enqueue(
                                        ImageRequest.Builder(context)
                                            .data(url)
                                            .size(360, 720)
                                            .scale(Scale.FILL)
                                            .precision(Precision.INEXACT)
                                            .memoryCachePolicy(CachePolicy.ENABLED)
                                            .diskCachePolicy(CachePolicy.ENABLED)
                                            .crossfade(false)
                                            .build(),
                                    )
                                }
                            }
                        }
                    }

                    VerticalPager(
                        state = pagerState,
                        pageSize = PageSize.Fixed(390.dp),
                        pageSpacing = 12.dp,
                        beyondViewportPageCount = 1,
                        contentPadding = PaddingValues(
                            start = 16.dp,
                            end = 16.dp,
                            top = 4.dp,
                            bottom = 24.dp,
                        ),
                        flingBehavior = PagerDefaults.flingBehavior(
                            state = pagerState,
                            pagerSnapDistance = PagerSnapDistance.atMost(1),
                        ),
                        key = { index -> safeItems.getOrNull(index)?.id ?: "match_fallback_$index" },
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .testTag("matching_wallpapers_list"),
                    ) { page ->
                        val item = safeItems.getOrNull(page) ?: return@VerticalPager
                        val isFavorite by remember(item.id, favoriteIdsState) {
                            derivedStateOf { item.isFavoritedIn(favoriteIdsState.value) }
                        }
                        MatchingShowcaseCard(
                            item = item,
                            onClick = { onItemClick(item) },
                            isFavorite = isFavorite,
                            onToggleFavorite = onToggleFavorite,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun MatchingFilterBar(
    selectedTab: MatchingFilterTab,
    onSelectTab: (MatchingFilterTab) -> Unit,
) {
    LazyRow(
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .background(ObsidianVoid)
            .testTag("matching_filter_bar"),
    ) {
        items(
            items = MatchingFilterTab.entries,
            key = { it.name },
            contentType = { "matching_filter_chip" },
        ) { tab ->
            val isSelected = tab == selectedTab
            val icon = when (tab) {
                MatchingFilterTab.HOT -> KuroIcons.LocalFireDepartment
                MatchingFilterTab.NEW -> KuroIcons.AutoAwesome
                MatchingFilterTab.COUPLE -> Icons.Rounded.Favorite
                MatchingFilterTab.TWO_FRIENDS -> KuroIcons.Group
                MatchingFilterTab.THREE_FRIENDS -> KuroIcons.Groups
            }
            val pillShape = RoundedCornerShape(50)
            Surface(
                shape = pillShape,
                color = if (isSelected) CrimsonBlade else ObsidianSurfaceElevated,
                border = if (isSelected) null else BorderStroke(1.dp, HairlineBorder),
                modifier = Modifier
                    .clip(pillShape)
                    .clickable { onSelectTab(tab) }
                    .testTag("matching_filter_chip_${tab.tagKey}"),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = if (isSelected) InkWhite else InkMuted,
                        modifier = Modifier.size(15.dp),
                    )
                    Text(
                        text = tab.label,
                        color = if (isSelected) InkWhite else InkMuted,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

@Composable
internal fun MatchingShowcaseCard(
    item: MatchingWallpaperItem,
    onClick: () -> Unit,
    isFavorite: Boolean = false,
    onToggleFavorite: ((MatchingWallpaperItem) -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val cardShape = RoundedCornerShape(20.dp)
    val displayParts = remember(item.parts) {
        item.parts.take(3)
    }
    if (displayParts.isEmpty()) return
    val phoneSpacing = if (displayParts.size >= 3) 6.dp else 10.dp
    val horizontalInset = if (displayParts.size >= 3) 12.dp else 24.dp

    Box(
        modifier = modifier
            .clip(cardShape)
            .background(ObsidianSurfaceElevated)
            .border(1.dp, HairlineBorder, cardShape)
            .clickable(onClick = onClick)
            .testTag("matching_wallpaper_card_${item.id}"),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(top = 14.dp, bottom = 12.dp, start = 14.dp, end = 14.dp),
        ) {
            // Centered 2-phone or 3-phone mockup showcase
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(horizontal = horizontalInset),
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(phoneSpacing),
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    displayParts.forEach { part ->
                        MatchingPhoneFrame(
                            part = part,
                            contentDescription = "${item.title} ${part.label}",
                            isCompactThreeUp = displayParts.size >= 3,
                            modifier = Modifier
                                .weight(1f)
                                .aspectRatio(0.49f),
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            // Bottom info row: Title (1 line, ellipsize) + "2 Phones" / "3 Phones" badge
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = item.title,
                    style = MaterialTheme.typography.titleSmall,
                    color = InkWhite,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )

                Surface(
                    shape = RoundedCornerShape(50),
                    color = ObsidianVoid.copy(alpha = 0.85f),
                    modifier = Modifier.border(0.8.dp, HairlineBorder, RoundedCornerShape(50)),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                    ) {
                        Icon(
                            imageVector = KuroIcons.PhoneAndroid,
                            contentDescription = null,
                            tint = CrimsonBlade,
                            modifier = Modifier.size(12.dp),
                        )
                        Text(
                            text = item.phoneCountBadge,
                            style = MaterialTheme.typography.labelSmall,
                            color = InkWhite.copy(alpha = 0.92f),
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                        )
                    }
                }
            }
        }

        // Right-edge 34.dp circular Favorite button (with 48.dp touch target)
        if (onToggleFavorite != null) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = 4.dp, end = 4.dp)
                    .size(48.dp)
                    .clip(CircleShape)
                    .clickable { onToggleFavorite(item) }
                    .testTag("matching_card_favorite_${item.id}"),
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(Color.Black.copy(alpha = 0.55f))
                        .border(1.dp, HairlineBorder, CircleShape),
                ) {
                    Icon(
                        imageVector = if (isFavorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                        contentDescription = if (isFavorite) "Remove favorite" else "Add to favorite",
                        tint = if (isFavorite) CrimsonBlade else InkWhite,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun MatchingPhoneFrame(
    part: MatchingPart,
    contentDescription: String,
    isCompactThreeUp: Boolean,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val imageUrl = part.thumbUrl.ifBlank { part.fullUrl }
    val phoneShape = RoundedCornerShape(18.dp)

    val imageRequest = remember(imageUrl) {
        ImageRequest.Builder(context)
            .data(imageUrl)
            .size(360, 720)
            .scale(Scale.FILL)
            .precision(Precision.INEXACT)
            .memoryCachePolicy(CachePolicy.ENABLED)
            .diskCachePolicy(CachePolicy.ENABLED)
            .crossfade(false)
            .build()
    }

    Box(
        modifier = modifier
            .clip(phoneShape)
            .background(MATCHING_PHONE_DARK_BACKDROP)
            .border(width = 3.dp, color = Color.Black, shape = phoneShape),
    ) {
        // Minimal dark translucent surface while loading (zero legacy fallback drawables)
        AsyncImage(
            model = imageRequest,
            contentDescription = contentDescription,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(),
        )

        // Subtle top gradient to keep the white 9:41 clock legible on bright artworks
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(64.dp)
                .align(Alignment.TopCenter)
                .background(
                    Brush.verticalGradient(
                        colors = listOf(
                            Color.Black.copy(alpha = 0.40f),
                            Color.Transparent,
                        ),
                    ),
                ),
        )

        // Punch-hole camera dot
        Box(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = 6.dp)
                .size(if (isCompactThreeUp) 5.dp else 6.dp)
                .clip(CircleShape)
                .background(Color.Black),
        )

        // Centered bold white "9:41" lockscreen clock with soft drop shadow
        Text(
            text = "9:41",
            color = Color.White,
            fontSize = if (isCompactThreeUp) 18.sp else 23.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = (-0.4).sp,
            maxLines = 1,
            style = MaterialTheme.typography.titleLarge.copy(
                shadow = Shadow(
                    color = Color.Black.copy(alpha = 0.65f),
                    offset = Offset(0f, 2f),
                    blurRadius = 8f,
                ),
            ),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = if (isCompactThreeUp) 18.dp else 22.dp),
        )

        // Bottom gesture indicator bar
        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 7.dp)
                .width(if (isCompactThreeUp) 24.dp else 32.dp)
                .height(2.5.dp)
                .clip(CircleShape)
                .background(Color.White.copy(alpha = 0.75f)),
        )
    }
}

@Composable
private fun MatchingShowcaseSkeleton(
    sharedShimmerOffset: State<Float>,
) {
    val cardShape = RoundedCornerShape(20.dp)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .height(386.dp)
            .clip(cardShape)
            .background(ObsidianSurfaceElevated)
            .border(1.dp, HairlineBorder, cardShape)
            .padding(16.dp),
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(horizontal = 22.dp),
        ) {
            repeat(2) {
                ShimmerBox(
                    sharedOffsetState = sharedShimmerOffset,
                    modifier = Modifier
                        .weight(1f)
                        .aspectRatio(0.49f)
                        .clip(RoundedCornerShape(18.dp)),
                )
            }
        }
        Spacer(modifier = Modifier.height(12.dp))
        ShimmerBox(
            sharedOffsetState = sharedShimmerOffset,
            modifier = Modifier
                .fillMaxWidth(0.55f)
                .height(16.dp)
                .clip(RoundedCornerShape(8.dp)),
        )
    }
}

@Composable
private fun MatchingWallpapersEmptyCard(
    errorMessage: String? = null,
    onRetry: () -> Unit,
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp, vertical = 48.dp)
            .clip(RoundedCornerShape(22.dp))
            .background(ObsidianSurfaceElevated)
            .border(1.dp, HairlineBorder, RoundedCornerShape(22.dp))
            .padding(horizontal = 24.dp, vertical = 28.dp),
    ) {
        Text(
            text = stringResource(id = R.string.matching_empty_title),
            style = MaterialTheme.typography.titleMedium,
            color = InkWhite,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center,
        )
        Text(
            text = errorMessage?.takeIf { it.isNotBlank() }
                ?: stringResource(id = R.string.matching_empty_body),
            style = MaterialTheme.typography.bodyMedium,
            color = InkMuted,
            textAlign = TextAlign.Center,
        )
        Button(
            onClick = onRetry,
            shape = RoundedCornerShape(50),
            colors = ButtonDefaults.buttonColors(
                containerColor = CrimsonBlade,
                contentColor = InkWhite,
            ),
            modifier = Modifier.testTag("matching_empty_retry_button"),
        ) {
            Text(text = "Retry", fontWeight = FontWeight.SemiBold)
        }
    }
}