package com.example.ui.screens

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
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
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.PageSize
import androidx.compose.foundation.pager.PagerDefaults
import androidx.compose.foundation.pager.PagerSnapDistance
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.annotation.DrawableRes
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Call
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.Search
import androidx.compose.ui.res.painterResource
import com.example.ui.theme.KuroIcons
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.compose.AsyncImagePainter
import coil.imageLoader
import coil.request.CachePolicy
import coil.request.ImageRequest
import coil.size.Precision
import coil.size.Scale
import com.example.ads.NativeAdCard
import com.example.ads.NativeAdStyle
import com.example.domain.model.DoubleFilterMode
import com.example.domain.model.DoubleWallpaperItem
import com.example.ui.components.ShimmerBox
import com.example.ui.components.rememberSharedShimmerOffset
import com.example.ui.theme.CrimsonBlade
import com.example.ui.theme.HairlineBorder
import com.example.ui.theme.InkMuted
import com.example.ui.theme.InkWhite
import com.example.ui.theme.ObsidianSurface
import com.example.ui.theme.ObsidianSurfaceElevated
import com.example.ui.theme.ObsidianVoid
import com.kuroanimelivewallpapers.app.R
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private const val DOUBLE_TRANSITION_DURATION_MS = 450
private const val DOUBLE_CYCLE_INTERVAL_MS = 1_600L
private const val DOUBLE_NATIVE_AD_INTERVAL = 5
private val DOUBLE_CARD_DARK_BACKDROP = Color(0xFF0E0D15)

private sealed interface DoubleFeedEntry {
    data class Wallpaper(val item: DoubleWallpaperItem) : DoubleFeedEntry
    data class NativeAd(val slotKey: String) : DoubleFeedEntry
}

private data class MockAppIconSpec(
    @DrawableRes val iconRes: Int,
    val backgroundColor: Color,
)

private val MOCK_HOME_APP_ROW_1 = listOf(
    MockAppIconSpec(R.drawable.ic_photo_library, Color(0xFF4285F4)),
    MockAppIconSpec(R.drawable.ic_music_note, Color(0xFFFA2D48)),
    MockAppIconSpec(R.drawable.ic_map, Color(0xFF34A853)),
    MockAppIconSpec(R.drawable.ic_videocam, Color(0xFFFF6D00)),
)

private val MOCK_HOME_APP_ROW_2 = listOf(
    MockAppIconSpec(R.drawable.ic_chat_bubble, Color(0xFF00C853)),
    MockAppIconSpec(R.drawable.ic_public, Color(0xFF00B0FF)),
    MockAppIconSpec(R.drawable.ic_explore_filled, Color(0xFFAA00FF)),
    MockAppIconSpec(R.drawable.ic_settings_rounded, Color(0xFF607D8B)),
)

@Composable
fun DoubleWallpapersFeed(
    items: List<DoubleWallpaperItem>,
    isLoading: Boolean,
    selectedMode: DoubleFilterMode = DoubleFilterMode.POPULAR,
    onSelectMode: (DoubleFilterMode) -> Unit = {},
    onItemClick: (DoubleWallpaperItem) -> Unit,
    onRetry: () -> Unit,
    errorMessage: String? = null,
    scrollToTopSignal: Int = 0,
    scrollToTopTick: Int = 0,
    isActivePage: Boolean = true,
    unlockedDoubleIds: Set<String> = emptySet(),
    favoriteIdsState: State<Set<String>> = remember { mutableStateOf(emptySet()) },
    onToggleFavorite: (DoubleWallpaperItem) -> Unit = {},
    savedPageIndex: Int = 0,
    onPageChanged: (Int) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val doubleFilterMode = selectedMode
    val latestOnPageChanged by rememberUpdatedState(onPageChanged)
    val safeItems = remember(items) {
        items.distinctBy { it.id }
    }
    val feedEntries = remember(safeItems, doubleFilterMode) {
        if (safeItems.isEmpty()) {
            emptyList()
        } else {
            val result = ArrayList<DoubleFeedEntry>(
                safeItems.size + safeItems.size / DOUBLE_NATIVE_AD_INTERVAL + 1,
            )
            var adIndex = 0
            safeItems.forEachIndexed { index, wallpaperItem ->
                result += DoubleFeedEntry.Wallpaper(wallpaperItem)
                if ((index + 1) % DOUBLE_NATIVE_AD_INTERVAL == 0) {
                    adIndex += 1
                    result += DoubleFeedEntry.NativeAd(
                        slotKey = "double_${doubleFilterMode.name}_ad_$adIndex",
                    )
                }
            }
            result
        }
    }

    // Keep local clock fresh for Lockscreen mockup overlays without excessive recomposition.
    var clockSnapshot by remember { mutableStateOf(formatCurrentLockClock()) }
    LaunchedEffect(isActivePage) {
        if (!isActivePage) return@LaunchedEffect
        while (true) {
            clockSnapshot = formatCurrentLockClock()
            delay(30_000L)
        }
    }

    Column(modifier = modifier.fillMaxSize()) {
        DoubleFilterBar(
            selectedMode = doubleFilterMode,
            onSelectMode = onSelectMode,
        )

        when {
            isLoading && safeItems.isEmpty() -> {
                val sharedShimmerOffset = rememberSharedShimmerOffset()
                Column(
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(top = 2.dp),
                ) {
                    repeat(2) {
                        DoubleWallpaperShowcaseSkeleton(sharedShimmerOffset = sharedShimmerOffset)
                    }
                }
            }

            feedEntries.isEmpty() -> {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    contentAlignment = Alignment.TopCenter,
                ) {
                    DoubleWallpapersEmptyCard(
                        errorMessage = errorMessage,
                        onRetry = onRetry,
                    )
                }
            }

            else -> {
                key(doubleFilterMode) {
                    val pagerState = rememberPagerState(
                        initialPage = savedPageIndex.coerceIn(0, (feedEntries.size - 1).coerceAtLeast(0)),
                        pageCount = { feedEntries.size },
                    )
                    LaunchedEffect(pagerState) {
                        snapshotFlow { pagerState.settledPage }
                            .distinctUntilChanged()
                            .collect { settled ->
                                latestOnPageChanged(settled)
                            }
                    }
                    var lastHandledFeedSignal by rememberSaveable(doubleFilterMode.name) {
                        mutableIntStateOf(scrollToTopSignal)
                    }
                    var lastHandledNavTick by rememberSaveable(doubleFilterMode.name) {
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

                    // Prefetch Lockscreen & Homescreen thumbnails for the next 3 DoubleFeedEntry.Wallpaper cards
                    // ahead of the settled page (skipping NativeAd entries safely via getOrNull).
                    LaunchedEffect(isActivePage, pagerState.settledPage, feedEntries) {
                        if (!isActivePage || feedEntries.isEmpty()) return@LaunchedEffect
                        val imageLoader = context.imageLoader
                        val startIdx = (pagerState.settledPage + 1).coerceAtLeast(0)
                        var prefetchedWallpapers = 0
                        var idx = startIdx
                        while (idx <= feedEntries.lastIndex && prefetchedWallpapers < 3) {
                            val entry = feedEntries.getOrNull(idx)
                            idx += 1
                            val nextItem = (entry as? DoubleFeedEntry.Wallpaper)?.item ?: continue
                            prefetchedWallpapers += 1
                            val nextLock = nextItem.lockThumbUrl.ifBlank { nextItem.lockFullUrl }
                            val nextHome = nextItem.homeThumbUrl.ifBlank { nextItem.homeFullUrl }
                            if (nextLock.isNotBlank()) {
                                imageLoader.enqueue(
                                    ImageRequest.Builder(context)
                                        .data(nextLock)
                                        .size(480, 960)
                                        .scale(Scale.FILL)
                                        .precision(Precision.INEXACT)
                                        .memoryCachePolicy(CachePolicy.ENABLED)
                                        .diskCachePolicy(CachePolicy.ENABLED)
                                        .crossfade(false)
                                        .build(),
                                )
                            }
                            if (nextHome.isNotBlank()) {
                                imageLoader.enqueue(
                                    ImageRequest.Builder(context)
                                        .data(nextHome)
                                        .size(480, 960)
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

                    VerticalPager(
                        state = pagerState,
                        pageSize = PageSize.Fixed(430.dp),
                        pageSpacing = 2.dp,
                        beyondViewportPageCount = 1,
                        contentPadding = PaddingValues(top = 2.dp, bottom = 24.dp),
                        flingBehavior = PagerDefaults.flingBehavior(
                            state = pagerState,
                            pagerSnapDistance = PagerSnapDistance.atMost(1),
                        ),
                        key = { index ->
                            when (val e = feedEntries.getOrNull(index)) {
                                is DoubleFeedEntry.Wallpaper -> e.item.id
                                is DoubleFeedEntry.NativeAd -> e.slotKey
                                null -> "double_fallback_$index"
                            }
                        },
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .testTag("double_wallpapers_list"),
                    ) { page ->
                        when (val entry = feedEntries.getOrNull(page)) {
                            is DoubleFeedEntry.Wallpaper -> {
                                val isCentered by remember(page, pagerState) {
                                    derivedStateOf { pagerState.settledPage == page }
                                }
                                val isFavorite by remember(entry.item.id, favoriteIdsState) {
                                    derivedStateOf { entry.item.id in favoriteIdsState.value }
                                }
                                DoubleWallpaperShowcaseCard(
                                    item = entry.item,
                                    isCentered = isCentered,
                                    isActivePage = isActivePage,
                                    clockTime = clockSnapshot.first,
                                    clockDate = clockSnapshot.second,
                                    onClick = { onItemClick(entry.item) },
                                    isUnlocked = entry.item.id in unlockedDoubleIds,
                                    isFavorite = isFavorite,
                                    onToggleFavorite = onToggleFavorite,
                                    modifier = Modifier.fillMaxSize(),
                                )
                            }

                            is DoubleFeedEntry.NativeAd -> {
                                NativeAdCard(
                                    style = NativeAdStyle.DOUBLE_VERTICAL,
                                    slotKey = entry.slotKey,
                                    requestEnabled = isActivePage,
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .padding(horizontal = 12.dp, vertical = 6.dp),
                                )
                            }

                            null -> Unit
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DoubleFilterBar(
    selectedMode: DoubleFilterMode,
    onSelectMode: (DoubleFilterMode) -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier
            .fillMaxWidth()
            .background(ObsidianVoid)
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .testTag("double_filter_bar"),
    ) {
        DoubleFilterMode.entries.forEach { mode ->
            val isSelected = mode == selectedMode
            val labelRes = when (mode) {
                DoubleFilterMode.POPULAR -> R.string.double_filter_popular
                DoubleFilterMode.BEST -> R.string.double_filter_best
            }
            val icon = when (mode) {
                DoubleFilterMode.POPULAR -> KuroIcons.LocalFireDepartment
                DoubleFilterMode.BEST -> KuroIcons.WorkspacePremium
            }
            val pillShape = RoundedCornerShape(50)
            Surface(
                shape = pillShape,
                color = if (isSelected) CrimsonBlade else ObsidianSurfaceElevated,
                border = if (isSelected) null else BorderStroke(1.dp, HairlineBorder),
                modifier = Modifier
                    .clip(pillShape)
                    .clickable { onSelectMode(mode) }
                    .testTag("double_filter_chip_${mode.name.lowercase()}"),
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
                        text = stringResource(id = labelRes),
                        color = if (isSelected) InkWhite else InkMuted,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                    )
                }
            }
        }
    }
}

@Composable
internal fun DoubleWallpaperShowcaseCard(
    item: DoubleWallpaperItem,
    isCentered: Boolean,
    isActivePage: Boolean,
    clockTime: String,
    clockDate: String,
    onClick: () -> Unit,
    isUnlocked: Boolean = false,
    isFavorite: Boolean = false,
    onToggleFavorite: ((DoubleWallpaperItem) -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    var isHomeScreen by remember(item.id) { mutableStateOf(false) }

    // Only cycle Lockscreen <-> Homescreen on the single card closest to viewport center when tab is active.
    LaunchedEffect(isCentered, isActivePage, item.id) {
        if (!isCentered || !isActivePage) return@LaunchedEffect
        while (true) {
            delay(DOUBLE_CYCLE_INTERVAL_MS)
            isHomeScreen = !isHomeScreen
        }
    }

    val transitionProgress by animateFloatAsState(
        targetValue = if (isHomeScreen) 1f else 0f,
        animationSpec = tween(
            durationMillis = DOUBLE_TRANSITION_DURATION_MS,
            easing = FastOutSlowInEasing,
        ),
        label = "double_transition_progress",
    )

    val lockUrl = item.lockThumbUrl.ifBlank { item.lockFullUrl }
    val homeUrl = item.homeThumbUrl.ifBlank { item.homeFullUrl }
    var isLockImageLoaded by remember(item.id, lockUrl) { mutableStateOf(false) }

    val lockPhoneRequest = remember(lockUrl) {
        ImageRequest.Builder(context)
            .data(lockUrl)
            .size(480, 960)
            .scale(Scale.FILL)
            .precision(Precision.INEXACT)
            .memoryCachePolicy(CachePolicy.ENABLED)
            .diskCachePolicy(CachePolicy.ENABLED)
            .crossfade(false)
            .build()
    }
    val homePhoneRequest = remember(homeUrl) {
        ImageRequest.Builder(context)
            .data(homeUrl)
            .size(480, 960)
            .scale(Scale.FILL)
            .precision(Precision.INEXACT)
            .memoryCachePolicy(CachePolicy.ENABLED)
            .diskCachePolicy(CachePolicy.ENABLED)
            .crossfade(false)
            .build()
    }

    Box(
        modifier = modifier
            .background(DOUBLE_CARD_DARK_BACKDROP)
            .clickable(onClick = onClick)
            .testTag("double_wallpaper_card_${item.id}"),
    ) {
        // 1. Permanently mounted Ambient background pair (reuses exact 480x960 MemoryCache bitmap)
        AsyncImage(
            model = lockPhoneRequest,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(),
        )
        AsyncImage(
            model = homePhoneRequest,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    alpha = transitionProgress
                },
        )

        // Ambient dark scrim (62% alpha) so the centered phone mockup pops cleanly
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.62f)),
        )

        // 2. Centered phone mockup frame with permanently mounted images & GPU-animated UI overlays
        val phoneShape = RoundedCornerShape(22.dp)
        Box(
            modifier = Modifier
                .align(Alignment.Center)
                .fillMaxHeight(0.86f)
                .aspectRatio(0.48f)
                .shadow(
                    elevation = 20.dp,
                    shape = phoneShape,
                    ambientColor = Color.Black,
                    spotColor = Color.Black,
                )
                .clip(phoneShape)
                .background(DOUBLE_CARD_DARK_BACKDROP)
                .border(
                    width = 1.2.dp,
                    color = Color.White.copy(alpha = 0.34f),
                    shape = phoneShape,
                ),
        ) {
            if (!isLockImageLoaded) {
                ShimmerBox(
                    modifier = Modifier
                        .fillMaxSize()
                        .alpha(0.38f),
                )
            }

            // Bottom artwork: Lockscreen (always mounted)
            AsyncImage(
                model = lockPhoneRequest,
                contentDescription = "${item.title} lockscreen preview",
                contentScale = ContentScale.Crop,
                onState = { state ->
                    isLockImageLoaded = state is AsyncImagePainter.State.Success
                },
                modifier = Modifier.fillMaxSize(),
            )

            // Top artwork: Homescreen (always mounted, pure GPU alpha crossfade)
            AsyncImage(
                model = homePhoneRequest,
                contentDescription = "${item.title} homescreen preview",
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        alpha = transitionProgress
                    },
            )

            // Permanently mounted Lockscreen UI overlay (fades & glides upward on unlock)
            LockscreenMockupOverlay(
                clockTime = clockTime,
                clockDate = clockDate,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        alpha = (1f - transitionProgress * 1.4f).coerceIn(0f, 1f)
                        translationY = -24f * transitionProgress
                    },
            )

            // Permanently mounted Homescreen UI overlay (fades & scales smoothly in)
            HomescreenMockupOverlay(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        val a = ((transitionProgress - 0.15f) / 0.85f).coerceIn(0f, 1f)
                        alpha = a
                        scaleX = 0.94f + 0.06f * a
                        scaleY = 0.94f + 0.06f * a
                    },
            )

            // Punch-hole front camera dot at top center
            Box(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 7.dp)
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(Color.Black)
                    .border(0.6.dp, Color.White.copy(alpha = 0.22f), CircleShape),
            )
        }

        // Favorite button shown ONLY after this Double pair is unlocked
        if (isUnlocked && onToggleFavorite != null) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(10.dp)
                    .size(48.dp)
                    .clip(CircleShape)
                    .clickable { onToggleFavorite(item) }
                    .testTag("double_card_favorite_${item.id}"),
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
private fun LockscreenMockupOverlay(
    clockTime: String,
    clockDate: String,
    modifier: Modifier = Modifier,
) {
    Box(modifier = modifier) {
        // Soft top readability gradient for clock & date
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.38f)
                .align(Alignment.TopCenter)
                .background(
                    Brush.verticalGradient(
                        colors = listOf(
                            Color.Black.copy(alpha = 0.42f),
                            Color.Transparent,
                        ),
                    ),
                ),
        )

        // Centered local time & date
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = 34.dp, start = 10.dp, end = 10.dp),
        ) {
            Text(
                text = clockTime,
                color = Color.White,
                fontSize = 32.sp,
                lineHeight = 34.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = (-0.5).sp,
                style = MaterialTheme.typography.headlineMedium.copy(
                    shadow = Shadow(
                        color = Color.Black.copy(alpha = 0.55f),
                        offset = Offset(0f, 2f),
                        blurRadius = 8f,
                    ),
                ),
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = clockDate,
                color = Color.White.copy(alpha = 0.92f),
                fontSize = 9.5.sp,
                fontWeight = FontWeight.SemiBold,
                style = MaterialTheme.typography.labelSmall.copy(
                    shadow = Shadow(
                        color = Color.Black.copy(alpha = 0.5f),
                        offset = Offset(0f, 1f),
                        blurRadius = 6f,
                    ),
                ),
            )
        }

        // Bottom Lockscreen shortcut buttons (Phone & Camera)
        Row(
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 12.dp),
        ) {
            LockscreenMiniShortcut(icon = Icons.Rounded.Call)
            Box(
                modifier = Modifier
                    .width(42.dp)
                    .height(3.dp)
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.72f)),
            )
            LockscreenMiniShortcut(icon = KuroIcons.CameraAlt)
        }
    }
}

@Composable
private fun LockscreenMiniShortcut(icon: ImageVector) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(22.dp)
            .clip(CircleShape)
            .background(Color.Black.copy(alpha = 0.44f))
            .border(0.6.dp, Color.White.copy(alpha = 0.28f), CircleShape),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = Color.White.copy(alpha = 0.92f),
            modifier = Modifier.size(11.dp),
        )
    }
}

@Composable
private fun HomescreenMockupOverlay(
    modifier: Modifier = Modifier,
) {
    Box(modifier = modifier) {
        // Subtle bottom readability gradient behind simulated dock icons
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.36f)
                .align(Alignment.BottomCenter)
                .background(
                    Brush.verticalGradient(
                        colors = listOf(
                            Color.Transparent,
                            Color.Black.copy(alpha = 0.42f),
                        ),
                    ),
                ),
        )

        // White pill search bar near top of Homescreen
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = 28.dp, start = 12.dp, end = 12.dp)
                .fillMaxWidth()
                .height(19.dp)
                .clip(RoundedCornerShape(50))
                .background(Color.White.copy(alpha = 0.92f))
                .padding(horizontal = 7.dp),
        ) {
            Icon(
                imageVector = Icons.Rounded.Search,
                contentDescription = null,
                tint = Color(0xFF4285F4),
                modifier = Modifier.size(10.dp),
            )
            Icon(
                imageVector = KuroIcons.Mic,
                contentDescription = null,
                tint = Color(0xFF5F6368),
                modifier = Modifier.size(10.dp),
            )
        }

        // 2 rows of colorful simulated app icons + bottom navigation indicator pill
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(9.dp),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
        ) {
            SimulatedAppIconRow(specs = MOCK_HOME_APP_ROW_1)
            SimulatedAppIconRow(specs = MOCK_HOME_APP_ROW_2)
            Spacer(modifier = Modifier.height(1.dp))
            Box(
                modifier = Modifier
                    .width(46.dp)
                    .height(3.dp)
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.86f)),
            )
        }
    }
}

@Composable
private fun SimulatedAppIconRow(specs: List<MockAppIconSpec>) {
    Row(
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth(),
    ) {
        specs.forEach { spec ->
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(23.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(spec.backgroundColor)
                    .border(0.5.dp, Color.White.copy(alpha = 0.25f), RoundedCornerShape(6.dp)),
            ) {
                Icon(
                    painter = painterResource(id = spec.iconRes),
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(13.dp),
                )
            }
        }
    }
}

@Composable
private fun DoubleWallpaperShowcaseSkeleton(
    sharedShimmerOffset: State<Float>,
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(420.dp)
            .background(ObsidianSurface),
        contentAlignment = Alignment.Center,
    ) {
        ShimmerBox(
            sharedOffsetState = sharedShimmerOffset,
            modifier = Modifier
                .fillMaxHeight(0.86f)
                .aspectRatio(0.48f)
                .clip(RoundedCornerShape(22.dp)),
        )
    }
}

@Composable
private fun DoubleWallpapersEmptyCard(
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
            text = "No Double Wallpapers Available",
            style = MaterialTheme.typography.titleMedium,
            color = InkWhite,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center,
        )
        Text(
            text = errorMessage?.takeIf { it.isNotBlank() }
                ?: "Pull to refresh or tap Retry to load paired Lockscreen & Homescreen anime artworks.",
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
            modifier = Modifier.testTag("double_empty_retry_button"),
        ) {
            Text(text = "Retry", fontWeight = FontWeight.SemiBold)
        }
    }
}

internal fun formatCurrentLockClock(): Pair<String, String> {
    val now = Date()
    val time = SimpleDateFormat("HH:mm", Locale.getDefault()).format(now)
    val date = SimpleDateFormat("EEE, MMM d", Locale.getDefault()).format(now)
    return time to date
}

private const val COMPACT_DOUBLE_TRANSITION_MS = 450
private val COMPACT_HOME_DOT_GREEN = Color(0xFF10B981)
private val COMPACT_MINI_ICON_TINTS = listOf(
    Color(0xB8FFFFFF),
    Color(0xB893C5FD),
    Color(0xB8FDA4AF),
    Color(0xB86EE7B7),
)

/**
 * Compact 3-column 9:16 mini-phone card for Double wallpapers in SearchScreen and FavoritesScreen.
 * Uses permanently mounted bottom (Homescreen) and top (Lockscreen) AsyncImages with Coil 320x568
 * INEXACT sizing (crossfade disabled) and GPU-only [graphicsLayer] reveal transitions driven by a
 * single grid-level [showHome] toggle — zero recompositions per animation frame.
 */
@Composable
fun CompactDoubleGridCard(
    itemId: String,
    title: String,
    lockThumbUrl: String,
    homeThumbUrl: String,
    showHome: Boolean,
    onClick: () -> Unit,
    isUnlocked: Boolean = false,
    isFavorite: Boolean = false,
    onToggleFavorite: (() -> Unit)? = null,
    clockTime: String = "10:28",
    clockDate: String = "Mon, Dec 1",
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val cardShape = RoundedCornerShape(14.dp)
    val resolvedLockUrl = lockThumbUrl.ifBlank { homeThumbUrl }
    val resolvedHomeUrl = homeThumbUrl.ifBlank { resolvedLockUrl }
    val hasDistinctHome = resolvedHomeUrl.isNotBlank() && resolvedHomeUrl != resolvedLockUrl
    val showFavoriteButton = isUnlocked && onToggleFavorite != null

    // Read revealProgressState.value strictly inside graphicsLayer {} to avoid frame-by-frame recompositions.
    val revealProgressState = animateFloatAsState(
        targetValue = if (showHome && hasDistinctHome) 1f else 0f,
        animationSpec = tween(
            durationMillis = COMPACT_DOUBLE_TRANSITION_MS,
            easing = FastOutSlowInEasing,
        ),
        label = "compact_double_reveal_$itemId",
    )

    val homeRequest = remember(resolvedHomeUrl) {
        ImageRequest.Builder(context)
            .data(resolvedHomeUrl)
            .size(320, 568)
            .scale(Scale.FILL)
            .precision(Precision.INEXACT)
            .memoryCachePolicy(CachePolicy.ENABLED)
            .diskCachePolicy(CachePolicy.ENABLED)
            .crossfade(false)
            .build()
    }
    val lockRequest = remember(resolvedLockUrl) {
        ImageRequest.Builder(context)
            .data(resolvedLockUrl)
            .size(320, 568)
            .scale(Scale.FILL)
            .precision(Precision.INEXACT)
            .memoryCachePolicy(CachePolicy.ENABLED)
            .diskCachePolicy(CachePolicy.ENABLED)
            .crossfade(false)
            .build()
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .aspectRatio(9f / 16f)
            .clip(cardShape)
            .background(DOUBLE_CARD_DARK_BACKDROP)
            .border(1.dp, HairlineBorder, cardShape)
            .clickable(onClick = onClick)
            .testTag("compact_double_card_$itemId"),
    ) {
        // Bottom layer: Homescreen always ready underneath
        AsyncImage(
            model = homeRequest,
            contentDescription = "$title homescreen",
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(),
        )

        // Top layer: Lockscreen glides upward & fades cleanly on GPU when unlocking
        if (hasDistinctHome) {
            AsyncImage(
                model = lockRequest,
                contentDescription = "$title lockscreen",
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        val p = revealProgressState.value
                        alpha = 1f - p
                        translationY = -p * 28f
                    },
            )
        }

        // Mini Lockscreen UI overlay (fades out cleanly with lockscreen reveal)
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    val p = revealProgressState.value
                    alpha = 1f - p
                    translationY = -p * 12f
                },
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .fillMaxHeight(0.38f)
                    .align(Alignment.TopCenter)
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(
                                Color.Black.copy(alpha = 0.42f),
                                Color.Transparent,
                            ),
                        ),
                    ),
            )
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 18.dp, start = 4.dp, end = 4.dp),
            ) {
                Text(
                    text = clockTime,
                    color = Color.White,
                    fontSize = 14.sp,
                    lineHeight = 15.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    style = MaterialTheme.typography.labelLarge.copy(
                        shadow = Shadow(
                            color = Color.Black.copy(alpha = 0.65f),
                            offset = Offset(0f, 1.5f),
                            blurRadius = 5f,
                        ),
                    ),
                )
                Text(
                    text = clockDate,
                    color = Color.White.copy(alpha = 0.88f),
                    fontSize = 7.sp,
                    lineHeight = 8.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    style = MaterialTheme.typography.labelSmall.copy(
                        shadow = Shadow(
                            color = Color.Black.copy(alpha = 0.55f),
                            offset = Offset(0f, 1f),
                            blurRadius = 4f,
                        ),
                    ),
                )
            }
            // Mini bottom lockscreen swipe indicator
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 6.dp)
                    .width(22.dp)
                    .height(2.dp)
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.72f)),
            )
        }

        // Mini Homescreen UI overlay (4 translucent app icon squares at bottom dock)
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    alpha = revealProgressState.value
                },
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .fillMaxHeight(0.34f)
                    .align(Alignment.BottomCenter)
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(
                                Color.Transparent,
                                Color.Black.copy(alpha = 0.48f),
                            ),
                        ),
                    ),
            )
            Row(
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .align(if (showFavoriteButton) Alignment.BottomStart else Alignment.BottomCenter)
                    .padding(
                        start = if (showFavoriteButton) 8.dp else 0.dp,
                        bottom = 9.dp,
                    ),
            ) {
                COMPACT_MINI_ICON_TINTS.forEach { tint ->
                    Box(
                        modifier = Modifier
                            .size(10.dp)
                            .clip(RoundedCornerShape(3.dp))
                            .background(tint)
                            .border(0.5.dp, Color.White.copy(alpha = 0.35f), RoundedCornerShape(3.dp)),
                    )
                }
            }
        }

        // Mini camera / notch bar centered at the top edge
        Box(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = 5.dp)
                .width(20.dp)
                .height(3.5.dp)
                .clip(RoundedCornerShape(50))
                .background(Color.Black)
                .border(0.5.dp, Color.White.copy(alpha = 0.18f), RoundedCornerShape(50)),
        )

        // Compact top-right badge: smooth GPU crossfade LOCK <-> HOME (or "Double" if single image)
        Surface(
            color = Color.Black.copy(alpha = 0.60f),
            shape = RoundedCornerShape(50),
            border = BorderStroke(0.7.dp, Color.White.copy(alpha = 0.22f)),
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(5.dp)
                .testTag("compact_double_badge_$itemId"),
        ) {
            if (hasDistinctHome) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.5.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(3.dp),
                        modifier = Modifier.graphicsLayer {
                            alpha = 1f - revealProgressState.value
                        },
                    ) {
                        Box(
                            modifier = Modifier
                                .size(4.dp)
                                .clip(CircleShape)
                                .background(CrimsonBlade),
                        )
                        Text(
                            text = "LOCK",
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontSize = 7.5.sp,
                                lineHeight = 9.sp,
                                fontWeight = FontWeight.Bold,
                            ),
                            color = InkWhite,
                            maxLines = 1,
                        )
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(3.dp),
                        modifier = Modifier.graphicsLayer {
                            alpha = revealProgressState.value
                        },
                    ) {
                        Box(
                            modifier = Modifier
                                .size(4.dp)
                                .clip(CircleShape)
                                .background(COMPACT_HOME_DOT_GREEN),
                        )
                        Text(
                            text = "HOME",
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontSize = 7.5.sp,
                                lineHeight = 9.sp,
                                fontWeight = FontWeight.Bold,
                            ),
                            color = InkWhite,
                            maxLines = 1,
                        )
                    }
                }
            } else {
                Text(
                    text = "Double",
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontSize = 7.5.sp,
                        lineHeight = 9.sp,
                        fontWeight = FontWeight.Bold,
                    ),
                    color = InkWhite,
                    maxLines = 1,
                    modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.5.dp),
                )
            }
        }

        // Bottom-right Favorite button — shown strictly when this Double pair is unlocked
        if (showFavoriteButton) {
            Box(
                contentAlignment = Alignment.BottomEnd,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .size(48.dp)
                    .clickable(onClick = { onToggleFavorite?.invoke() })
                    .padding(6.dp)
                    .testTag("compact_double_fav_$itemId"),
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(26.dp)
                        .clip(CircleShape)
                        .background(Color.Black.copy(alpha = 0.58f))
                        .border(0.8.dp, HairlineBorder, CircleShape),
                ) {
                    Icon(
                        imageVector = if (isFavorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                        contentDescription = if (isFavorite) "Remove favorite" else "Add to favorite",
                        tint = if (isFavorite) CrimsonBlade else InkWhite,
                        modifier = Modifier.size(14.dp),
                    )
                }
            }
        }
    }
}



