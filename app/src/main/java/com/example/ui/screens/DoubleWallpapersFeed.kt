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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Call
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.ChatBubble
import androidx.compose.material.icons.rounded.Explore
import androidx.compose.material.icons.rounded.LocalFireDepartment
import androidx.compose.material.icons.rounded.Map
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material.icons.rounded.WorkspacePremium
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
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
import com.example.domain.model.DoubleFilterMode
import com.example.domain.model.DoubleWallpaperItem
import com.example.ui.components.ShimmerBox
import com.example.ui.theme.CrimsonBlade
import com.example.ui.theme.HairlineBorder
import com.example.ui.theme.InkMuted
import com.example.ui.theme.InkWhite
import com.example.ui.theme.ObsidianSurface
import com.example.ui.theme.ObsidianSurfaceElevated
import com.example.ui.theme.ObsidianVoid
import com.kuroanimelivewallpapers.app.R
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private const val DOUBLE_TRANSITION_DURATION_MS = 450
private const val DOUBLE_CYCLE_INTERVAL_MS = 1_600L
private val DOUBLE_CARD_DARK_BACKDROP = Color(0xFF0E0D15)

private data class MockAppIconSpec(
    val icon: ImageVector,
    val backgroundColor: Color,
)

private val MOCK_HOME_APP_ROW_1 = listOf(
    MockAppIconSpec(Icons.Rounded.PhotoLibrary, Color(0xFF4285F4)),
    MockAppIconSpec(Icons.Rounded.MusicNote, Color(0xFFFA2D48)),
    MockAppIconSpec(Icons.Rounded.Map, Color(0xFF34A853)),
    MockAppIconSpec(Icons.Rounded.Videocam, Color(0xFFFF6D00)),
)

private val MOCK_HOME_APP_ROW_2 = listOf(
    MockAppIconSpec(Icons.Rounded.ChatBubble, Color(0xFF00C853)),
    MockAppIconSpec(Icons.Rounded.Public, Color(0xFF00B0FF)),
    MockAppIconSpec(Icons.Rounded.Explore, Color(0xFFAA00FF)),
    MockAppIconSpec(Icons.Rounded.Settings, Color(0xFF607D8B)),
)

@Composable
fun DoubleWallpapersFeed(
    items: List<DoubleWallpaperItem>,
    isLoading: Boolean,
    selectedMode: DoubleFilterMode = DoubleFilterMode.POPULAR,
    onSelectMode: (DoubleFilterMode) -> Unit = {},
    onItemClick: (DoubleWallpaperItem) -> Unit,
    onRetry: () -> Unit,
    scrollToTopSignal: Int = 0,
    scrollToTopTick: Int = 0,
    isActivePage: Boolean = true,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val safeItems = remember(items) {
        items.distinctBy { it.id }
    }

    // Keep local clock fresh for Lockscreen mockup overlays without excessive recomposition.
    var clockSnapshot by remember { mutableStateOf(formatCurrentLockClock()) }
    LaunchedEffect(Unit) {
        while (true) {
            clockSnapshot = formatCurrentLockClock()
            delay(30_000L)
        }
    }

    Column(modifier = modifier.fillMaxSize()) {
        DoubleFilterBar(
            selectedMode = selectedMode,
            onSelectMode = onSelectMode,
        )

        when {
            isLoading && safeItems.isEmpty() -> {
                Column(
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(top = 2.dp),
                ) {
                    repeat(2) {
                        DoubleWallpaperShowcaseSkeleton()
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
                    DoubleWallpapersEmptyCard(onRetry = onRetry)
                }
            }

            else -> {
                key(selectedMode) {
                    val pagerState = rememberPagerState(
                        initialPage = 0,
                        pageCount = { safeItems.size },
                    )
                    var lastHandledFeedSignal by rememberSaveable(selectedMode.name) {
                        mutableIntStateOf(scrollToTopSignal)
                    }
                    var lastHandledNavTick by rememberSaveable(selectedMode.name) {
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

                    // Prefetch Lockscreen & Homescreen thumbnails for the next 3 cards ahead of the settled page
                    // so swiping downward shows crisp images immediately without dark loading flashes.
                    LaunchedEffect(pagerState.settledPage, safeItems) {
                        if (safeItems.isEmpty()) return@LaunchedEffect
                        val imageLoader = context.imageLoader
                        val startIdx = (pagerState.settledPage + 1).coerceAtLeast(0)
                        val endIdx = minOf(pagerState.settledPage + 3, safeItems.lastIndex)
                        for (idx in startIdx..endIdx) {
                            val nextItem = safeItems.getOrNull(idx) ?: continue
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
                        key = { index -> safeItems.getOrNull(index)?.id ?: "double_fallback_$index" },
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .testTag("double_wallpapers_list"),
                    ) { page ->
                        val item = safeItems.getOrNull(page) ?: return@VerticalPager
                        val isCentered = pagerState.settledPage == page
                        DoubleWallpaperShowcaseCard(
                            item = item,
                            isCentered = isCentered,
                            clockTime = clockSnapshot.first,
                            clockDate = clockSnapshot.second,
                            onClick = { onItemClick(item) },
                        )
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
                DoubleFilterMode.POPULAR -> Icons.Rounded.LocalFireDepartment
                DoubleFilterMode.BEST -> Icons.Rounded.WorkspacePremium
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
private fun DoubleWallpaperShowcaseCard(
    item: DoubleWallpaperItem,
    isCentered: Boolean,
    clockTime: String,
    clockDate: String,
    onClick: () -> Unit,
) {
    val context = LocalContext.current
    var isHomeScreen by remember(item.id) { mutableStateOf(false) }

    // Only cycle Lockscreen <-> Homescreen on the single card closest to viewport center.
    // When scrolled away (!isCentered), keep the current state to avoid triggering redundant animations while scrolling.
    LaunchedEffect(isCentered, item.id) {
        if (!isCentered) return@LaunchedEffect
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

    val lockAmbientRequest = remember(lockUrl) {
        ImageRequest.Builder(context)
            .data(lockUrl)
            .size(540, 840)
            .scale(Scale.FILL)
            .precision(Precision.INEXACT)
            .memoryCachePolicy(CachePolicy.ENABLED)
            .diskCachePolicy(CachePolicy.ENABLED)
            .crossfade(false)
            .build()
    }
    val homeAmbientRequest = remember(homeUrl) {
        ImageRequest.Builder(context)
            .data(homeUrl)
            .size(540, 840)
            .scale(Scale.FILL)
            .precision(Precision.INEXACT)
            .memoryCachePolicy(CachePolicy.ENABLED)
            .diskCachePolicy(CachePolicy.ENABLED)
            .crossfade(false)
            .build()
    }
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
        modifier = Modifier
            .fillMaxSize()
            .background(DOUBLE_CARD_DARK_BACKDROP)
            .clickable(onClick = onClick)
            .testTag("double_wallpaper_card_${item.id}"),
    ) {
        // 1. Permanently mounted Ambient background pair (Lockscreen bottom, Homescreen top with GPU alpha)
        AsyncImage(
            model = lockAmbientRequest,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(),
        )
        AsyncImage(
            model = homeAmbientRequest,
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
            LockscreenMiniShortcut(icon = Icons.Rounded.CameraAlt)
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
                imageVector = Icons.Rounded.Mic,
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
                    imageVector = spec.icon,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(13.dp),
                )
            }
        }
    }
}

@Composable
private fun DoubleWallpaperShowcaseSkeleton() {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(420.dp)
            .background(ObsidianSurface),
        contentAlignment = Alignment.Center,
    ) {
        ShimmerBox(
            modifier = Modifier
                .fillMaxHeight(0.86f)
                .aspectRatio(0.48f)
                .clip(RoundedCornerShape(22.dp)),
        )
    }
}

@Composable
private fun DoubleWallpapersEmptyCard(onRetry: () -> Unit) {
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
            text = "Pull to refresh or tap Retry to load paired Lockscreen & Homescreen anime artworks.",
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

private fun formatCurrentLockClock(): Pair<String, String> {
    val now = Date()
    val time = SimpleDateFormat("HH:mm", Locale.getDefault()).format(now)
    val date = SimpleDateFormat("EEE, MMM d", Locale.getDefault()).format(now)
    return time to date
}
