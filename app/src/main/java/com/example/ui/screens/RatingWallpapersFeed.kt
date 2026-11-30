package com.example.ui.screens

import android.graphics.Color as AndroidColor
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
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bluetooth
import androidx.compose.material.icons.rounded.Brightness6
import androidx.compose.material.icons.rounded.Call
import androidx.compose.material.icons.rounded.ChatBubble
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.DoNotDisturbOn
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.PhotoCamera
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material.icons.rounded.WorkspacePremium
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import coil.compose.AsyncImage
import coil.request.CachePolicy
import coil.request.ImageRequest
import coil.size.Precision
import coil.size.Scale
import com.example.core.util.UserFacingErrorMapper
import com.example.domain.model.AppWallpaper
import com.example.ui.components.ShimmerBox
import com.example.ui.theme.CrimsonBlade
import com.example.ui.theme.HairlineBorder
import com.example.ui.theme.InkMuted
import com.example.ui.theme.InkWhite
import com.example.ui.theme.ObsidianSurface
import com.example.ui.theme.ObsidianSurfaceElevated
import com.example.ui.theme.ObsidianVoid
import com.example.ui.theme.PremiumGold
import kotlin.math.abs

private val RATING_FALLBACK_ACCENTS = listOf(
    Color(0xFF7C4DFF),
    Color(0xFFE91E63),
    Color(0xFF00B8D4),
    Color(0xFFFF6D00),
    Color(0xFF2979FF),
    Color(0xFF00C853),
    Color(0xFFD500F9),
    Color(0xFFFFAB00),
)

private fun resolveMaterialYouSeed(wallpaper: AppWallpaper): Color {
    val raw = wallpaper.dominantColor?.trim()
    if (!raw.isNullOrEmpty()) {
        val normalized = if (raw.startsWith("#")) raw else "#$raw"
        val parsed = runCatching { Color(AndroidColor.parseColor(normalized)) }.getOrNull()
        if (parsed != null) return parsed
    }
    val idx = abs(wallpaper.id.hashCode()) % RATING_FALLBACK_ACCENTS.size
    return RATING_FALLBACK_ACCENTS[idx]
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RatingWallpapersFeed(
    items: List<AppWallpaper>,
    isLoading: Boolean,
    isRefreshing: Boolean,
    onItemClick: (AppWallpaper) -> Unit,
    onRefresh: () -> Unit,
    scrollToTopSignal: Int = 0,
    scrollToTopTick: Int = 0,
    isActivePage: Boolean = true,
    listState: LazyListState = rememberLazyListState(),
    errorMessage: String? = null,
    modifier: Modifier = Modifier,
) {
    val safeItems = remember(items) { items.distinctBy { it.id } }
    val pullToRefreshState = rememberPullToRefreshState()
    var lastHandledSignal by rememberSaveable { mutableIntStateOf(scrollToTopSignal) }
    var lastHandledTick by rememberSaveable { mutableIntStateOf(scrollToTopTick) }

    LaunchedEffect(scrollToTopSignal, isActivePage) {
        if (scrollToTopSignal != lastHandledSignal) {
            lastHandledSignal = scrollToTopSignal
            if (isActivePage && (listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 0)) {
                listState.scrollToItem(0, 0)
            }
        }
    }

    LaunchedEffect(scrollToTopTick, isActivePage) {
        if (scrollToTopTick != lastHandledTick) {
            lastHandledTick = scrollToTopTick
            if (isActivePage && (listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 0)) {
                listState.animateScrollToItem(0)
            }
        }
    }

    PullToRefreshBox(
        isRefreshing = isRefreshing,
        onRefresh = onRefresh,
        state = pullToRefreshState,
        indicator = {
            PullToRefreshDefaults.Indicator(
                state = pullToRefreshState,
                isRefreshing = isRefreshing,
                containerColor = ObsidianSurfaceElevated,
                color = PremiumGold,
                modifier = Modifier.align(Alignment.TopCenter),
            )
        },
        modifier = modifier
            .fillMaxSize()
            .background(ObsidianVoid)
            .testTag("rating_wallpapers_feed"),
    ) {
        when {
            isLoading && safeItems.isEmpty() -> {
                LazyColumn(
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 28.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.fillMaxSize(),
                ) {
                    items(4) {
                        ShimmerBox(
                            modifier = Modifier
                                .fillMaxWidth()
                                .widthIn(max = 560.dp)
                                .height(272.dp)
                                .clip(RoundedCornerShape(20.dp)),
                        )
                    }
                }
            }

            safeItems.isEmpty() -> {
                RatingEmptyState(
                    message = errorMessage?.let {
                        UserFacingErrorMapper.sanitizeMessage(
                            raw = it,
                            fallbackMessage = "Unable to load top rated wallpapers right now. Tap Retry to refresh.",
                        )
                    } ?: "Unable to load top rated wallpapers right now. Tap Retry to refresh.",
                    onRetry = onRefresh,
                    modifier = Modifier.fillMaxSize(),
                )
            }

            else -> {
                LazyColumn(
                    state = listState,
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 28.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag("rating_wallpapers_list"),
                ) {
                    itemsIndexed(
                        items = safeItems,
                        key = { _, item -> "rating_${item.id}" },
                    ) { index, wallpaper ->
                        RatingThreePhoneShowcaseCard(
                            wallpaper = wallpaper,
                            rank = index + 1,
                            onClick = { onItemClick(wallpaper) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .widthIn(max = 560.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun RatingThreePhoneShowcaseCard(
    wallpaper: AppWallpaper,
    rank: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val seedColor = remember(wallpaper.id, wallpaper.dominantColor) {
        resolveMaterialYouSeed(wallpaper)
    }
    val cardBackground = remember(seedColor) {
        lerp(ObsidianSurface, seedColor, 0.18f)
    }
    val cardBorderColor = remember(seedColor) {
        lerp(HairlineBorder, seedColor, 0.34f)
    }
    val materialYouAccent = remember(seedColor) {
        lerp(seedColor, Color.White, 0.35f)
    }
    val materialYouTileDark = remember(seedColor) {
        lerp(Color(0xFF1A1B24), seedColor, 0.24f)
    }
    val clockTint = remember(seedColor) {
        lerp(Color.White, seedColor, 0.22f)
    }

    val imageUrl = wallpaper.thumbnailUrl.ifBlank { wallpaper.imageUrl }
    val imageRequest = remember(imageUrl, context) {
        ImageRequest.Builder(context)
            .data(imageUrl)
            .size(360, 640)
            .precision(Precision.INEXACT)
            .scale(Scale.FILL)
            .memoryCachePolicy(CachePolicy.ENABLED)
            .diskCachePolicy(CachePolicy.ENABLED)
            .crossfade(false)
            .build()
    }

    val cardShape = RoundedCornerShape(20.dp)

    Box(
        modifier = modifier
            .height(276.dp)
            .clip(cardShape)
            .background(cardBackground)
            .background(
                Brush.radialGradient(
                    colors = listOf(
                        seedColor.copy(alpha = 0.28f),
                        Color.Transparent,
                    ),
                    center = Offset(180f, 120f),
                    radius = 520f,
                ),
            )
            .border(1.dp, cardBorderColor, cardShape)
            .clickable(onClick = onClick)
            .testTag("rating_showcase_card_${wallpaper.id}"),
    ) {
        // Top-left gold Premium/Rating emblem badge
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(12.dp)
                .zIndex(5f),
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(28.dp)
                    .clip(CircleShape)
                    .background(
                        Brush.linearGradient(
                            colors = listOf(
                                Color(0xFFFFE082),
                                PremiumGold,
                                Color(0xFFFFA000),
                            ),
                        ),
                    )
                    .border(1.dp, Color.White.copy(alpha = 0.45f), CircleShape),
            ) {
                Icon(
                    imageVector = Icons.Rounded.WorkspacePremium,
                    contentDescription = "Top rated #$rank",
                    tint = Color(0xFF1A1200),
                    modifier = Modifier.size(16.dp),
                )
            }
            if (rank <= 10) {
                Surface(
                    shape = RoundedCornerShape(50),
                    color = Color.Black.copy(alpha = 0.45f),
                    border = BorderStroke(0.8.dp, PremiumGold.copy(alpha = 0.48f)),
                ) {
                    Text(
                        text = "#$rank",
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontSize = 10.sp,
                            fontWeight = FontWeight.ExtraBold,
                        ),
                        color = PremiumGold,
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                    )
                }
            }
        }

        // Center: Stacked 3-Phone Material You Android 12 Showcase cascading to the right
        BoxWithConstraints(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .fillMaxSize()
                .padding(top = 18.dp, bottom = 36.dp, start = 16.dp, end = 16.dp),
        ) {
            val frontHeight = (maxHeight * 0.98f).coerceIn(184.dp, 220.dp)
            val frontWidth = frontHeight * 0.48f

            val midHeight = frontHeight * 0.86f
            val midWidth = frontWidth * 0.86f

            val backHeight = frontHeight * 0.74f
            val backWidth = frontWidth * 0.74f

            val cascadeShiftMid = (frontWidth * 0.66f).coerceAtMost(maxWidth * 0.24f)
            val cascadeShiftBack = (frontWidth * 1.24f).coerceAtMost(maxWidth * 0.42f)
            val centerAnchorOffset = -(cascadeShiftBack * 0.42f)

            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier.fillMaxSize(),
            ) {
                // 3. Back Phone (~74% scale, furthest right): Quick Settings Material You Panel
                RatingQuickSettingsPhoneMockup(
                    width = backWidth,
                    height = backHeight,
                    accentColor = materialYouAccent,
                    tileInactiveColor = materialYouTileDark,
                    modifier = Modifier
                        .offset(x = centerAnchorOffset + cascadeShiftBack, y = 4.dp)
                        .zIndex(1f),
                )

                // 2. Middle Phone (~86% scale, shifted right): Homescreen Mockup
                RatingHomescreenPhoneMockup(
                    imageRequest = imageRequest,
                    contentDescription = "${wallpaper.title} homescreen preview",
                    width = midWidth,
                    height = midHeight,
                    accentColor = materialYouAccent,
                    modifier = Modifier
                        .offset(x = centerAnchorOffset + cascadeShiftMid, y = 2.dp)
                        .zIndex(2f),
                )

                // 1. Front Phone (100% scale, left, largest): Lockscreen Mockup with Android 12 2-line clock
                RatingLockscreenPhoneMockup(
                    imageRequest = imageRequest,
                    contentDescription = "${wallpaper.title} lockscreen preview",
                    width = frontWidth,
                    height = frontHeight,
                    clockColor = clockTint,
                    modifier = Modifier
                        .offset(x = centerAnchorOffset, y = 0.dp)
                        .zIndex(3f),
                )
            }
        }

        // Bottom caption strip showing artwork title & Material You pill
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .background(
                    Brush.verticalGradient(
                        0.0f to Color.Transparent,
                        1.0f to Color.Black.copy(alpha = 0.56f),
                    ),
                )
                .padding(horizontal = 14.dp, vertical = 10.dp),
        ) {
            Text(
                text = wallpaper.title,
                style = MaterialTheme.typography.labelLarge.copy(
                    fontWeight = FontWeight.SemiBold,
                ),
                color = InkWhite,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Spacer(modifier = Modifier.width(8.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(materialYouAccent),
                )
                Text(
                    text = wallpaper.resolutionLabel,
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                    ),
                    color = InkWhite.copy(alpha = 0.82f),
                )
            }
        }
    }
}

@Composable
private fun RatingLockscreenPhoneMockup(
    imageRequest: ImageRequest,
    contentDescription: String,
    width: Dp,
    height: Dp,
    clockColor: Color,
    modifier: Modifier = Modifier,
) {
    val phoneShape = RoundedCornerShape(18.dp)
    Box(
        modifier = modifier
            .width(width)
            .height(height)
            .shadow(14.dp, phoneShape, ambientColor = Color.Black, spotColor = Color.Black)
            .clip(phoneShape)
            .background(Color(0xFF0A0A0F))
            .border(2.2.dp, Color(0xFF1F1F28), phoneShape),
    ) {
        AsyncImage(
            model = imageRequest,
            contentDescription = contentDescription,
            contentScale = ContentScale.Crop,
            filterQuality = FilterQuality.Medium,
            modifier = Modifier.fillMaxSize(),
        )

        // Subtle scrim for Android 12 clock legibility
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        0.0f to Color.Black.copy(alpha = 0.36f),
                        0.45f to Color.Black.copy(alpha = 0.10f),
                        1.0f to Color.Black.copy(alpha = 0.42f),
                    ),
                ),
        )

        // Top punch-hole notch
        Box(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = 6.dp)
                .size(5.dp)
                .clip(CircleShape)
                .background(Color.Black.copy(alpha = 0.85f)),
        )

        // Android 12 Stacked 2-line Clock ("14" / "05") + Date
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = 24.dp),
        ) {
            Text(
                text = "Thu, Nov 28",
                style = MaterialTheme.typography.labelSmall.copy(
                    fontSize = 7.5.sp,
                    fontWeight = FontWeight.Medium,
                    shadow = Shadow(Color.Black.copy(alpha = 0.6f), Offset(0f, 1f), 3f),
                ),
                color = Color.White.copy(alpha = 0.92f),
                maxLines = 1,
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = "14",
                style = MaterialTheme.typography.headlineLarge.copy(
                    fontSize = 31.sp,
                    lineHeight = 29.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = (-1).sp,
                    shadow = Shadow(Color.Black.copy(alpha = 0.5f), Offset(0f, 2f), 6f),
                ),
                color = clockColor,
                maxLines = 1,
            )
            Text(
                text = "05",
                style = MaterialTheme.typography.headlineLarge.copy(
                    fontSize = 31.sp,
                    lineHeight = 29.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = (-1).sp,
                    shadow = Shadow(Color.Black.copy(alpha = 0.5f), Offset(0f, 2f), 6f),
                ),
                color = clockColor,
                maxLines = 1,
            )
        }

        // Bottom lock badge + gesture pill
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(5.dp),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 7.dp),
        ) {
            Icon(
                imageVector = Icons.Rounded.Lock,
                contentDescription = null,
                tint = Color.White.copy(alpha = 0.86f),
                modifier = Modifier.size(10.dp),
            )
            Box(
                modifier = Modifier
                    .width(28.dp)
                    .height(2.5.dp)
                    .clip(RoundedCornerShape(50))
                    .background(Color.White.copy(alpha = 0.72f)),
            )
        }
    }
}

@Composable
private fun RatingHomescreenPhoneMockup(
    imageRequest: ImageRequest,
    contentDescription: String,
    width: Dp,
    height: Dp,
    accentColor: Color,
    modifier: Modifier = Modifier,
) {
    val phoneShape = RoundedCornerShape(16.dp)
    Box(
        modifier = modifier
            .width(width)
            .height(height)
            .shadow(10.dp, phoneShape, ambientColor = Color.Black, spotColor = Color.Black)
            .clip(phoneShape)
            .background(Color(0xFF0E0E15))
            .border(1.8.dp, Color(0xFF232330), phoneShape),
    ) {
        AsyncImage(
            model = imageRequest,
            contentDescription = contentDescription,
            contentScale = ContentScale.Crop,
            filterQuality = FilterQuality.Medium,
            modifier = Modifier.fillMaxSize(),
        )

        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        0.0f to Color.Black.copy(alpha = 0.24f),
                        0.55f to Color.Transparent,
                        1.0f to Color.Black.copy(alpha = 0.54f),
                    ),
                ),
        )

        // Material You clock pill top-left
        Text(
            text = "14:05",
            style = MaterialTheme.typography.labelSmall.copy(
                fontSize = 8.sp,
                fontWeight = FontWeight.SemiBold,
            ),
            color = Color.White.copy(alpha = 0.9f),
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(start = 8.dp, top = 7.dp),
        )

        // Bottom Homescreen Search Bar + App Icon Dock Row
        Column(
            verticalArrangement = Arrangement.spacedBy(7.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .padding(horizontal = 7.dp, vertical = 9.dp),
        ) {
            // Pill Search Bar tinted by Material You accent
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(16.dp)
                    .clip(RoundedCornerShape(50))
                    .background(lerp(Color(0xFF1A1B24), accentColor, 0.25f).copy(alpha = 0.88f))
                    .padding(horizontal = 6.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Search,
                    contentDescription = null,
                    tint = accentColor,
                    modifier = Modifier.size(9.dp),
                )
            }

            // App Icon Row
            Row(
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth(),
            ) {
                val dockIcons = listOf(
                    Icons.Rounded.Call to Color(0xFF4CAF50),
                    Icons.Rounded.ChatBubble to Color(0xFF29B6F6),
                    Icons.Rounded.Public to accentColor,
                    Icons.Rounded.PhotoCamera to Color(0xFFFF7043),
                )
                dockIcons.forEach { (icon, tint) ->
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(16.dp)
                            .clip(CircleShape)
                            .background(tint.copy(alpha = 0.92f)),
                    ) {
                        Icon(
                            imageVector = icon,
                            contentDescription = null,
                            tint = Color(0xFF101016),
                            modifier = Modifier.size(9.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun RatingQuickSettingsPhoneMockup(
    width: Dp,
    height: Dp,
    accentColor: Color,
    tileInactiveColor: Color,
    modifier: Modifier = Modifier,
) {
    val phoneShape = RoundedCornerShape(14.dp)
    val panelSurface = lerp(Color(0xFF111218), accentColor, 0.08f)

    Column(
        verticalArrangement = Arrangement.spacedBy(6.dp),
        modifier = modifier
            .width(width)
            .height(height)
            .shadow(8.dp, phoneShape, ambientColor = Color.Black, spotColor = Color.Black)
            .clip(phoneShape)
            .background(panelSurface)
            .border(1.5.dp, Color.White.copy(alpha = 0.14f), phoneShape)
            .padding(horizontal = 7.dp, vertical = 8.dp),
    ) {
        // Status bar row
        Row(
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(
                text = "14:05",
                style = MaterialTheme.typography.labelSmall.copy(
                    fontSize = 6.5.sp,
                    fontWeight = FontWeight.Bold,
                ),
                color = InkWhite.copy(alpha = 0.82f),
            )
            Box(
                modifier = Modifier
                    .width(12.dp)
                    .height(5.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(accentColor.copy(alpha = 0.85f)),
            )
        }

        // Brightness slider bar (Material You tinted)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(12.dp)
                .clip(RoundedCornerShape(50))
                .background(tileInactiveColor),
        ) {
            Box(
                contentAlignment = Alignment.CenterEnd,
                modifier = Modifier
                    .fillMaxWidth(0.72f)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(50))
                    .background(accentColor)
                    .padding(end = 3.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Brightness6,
                    contentDescription = null,
                    tint = Color(0xFF121218),
                    modifier = Modifier.size(7.dp),
                )
            }
        }

        // 2x2 Quick Settings Tiles: Wi-Fi, Bluetooth, Dark theme, Do not disturb
        Row(
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            QuickSettingsTilePill(
                icon = Icons.Rounded.Wifi,
                label = "Wi-Fi",
                active = true,
                accentColor = accentColor,
                inactiveColor = tileInactiveColor,
                modifier = Modifier.weight(1f),
            )
            QuickSettingsTilePill(
                icon = Icons.Rounded.Bluetooth,
                label = "BT",
                active = true,
                accentColor = accentColor,
                inactiveColor = tileInactiveColor,
                modifier = Modifier.weight(1f),
            )
        }
        Row(
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            QuickSettingsTilePill(
                icon = Icons.Rounded.DarkMode,
                label = "Dark",
                active = true,
                accentColor = accentColor,
                inactiveColor = tileInactiveColor,
                modifier = Modifier.weight(1f),
            )
            QuickSettingsTilePill(
                icon = Icons.Rounded.DoNotDisturbOn,
                label = "DND",
                active = false,
                accentColor = accentColor,
                inactiveColor = tileInactiveColor,
                modifier = Modifier.weight(1f),
            )
        }

        // Subtle media pill placeholder at bottom of Quick Settings shade
        Spacer(modifier = Modifier.weight(1f))
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(22.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(tileInactiveColor.copy(alpha = 0.85f))
                .padding(horizontal = 5.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(10.dp)
                        .clip(CircleShape)
                        .background(accentColor.copy(alpha = 0.8f)),
                )
                Box(
                    modifier = Modifier
                        .fillMaxWidth(0.65f)
                        .height(3.dp)
                        .clip(RoundedCornerShape(50))
                        .background(InkWhite.copy(alpha = 0.4f)),
                )
            }
        }
    }
}

@Composable
private fun QuickSettingsTilePill(
    icon: ImageVector,
    label: String,
    active: Boolean,
    accentColor: Color,
    inactiveColor: Color,
    modifier: Modifier = Modifier,
) {
    val bgColor = if (active) accentColor else inactiveColor
    val contentColor = if (active) Color(0xFF111218) else InkWhite.copy(alpha = 0.85f)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(3.dp),
        modifier = modifier
            .height(24.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(bgColor)
            .padding(horizontal = 4.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = contentColor,
            modifier = Modifier.size(8.dp),
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(
                fontSize = 6.sp,
                fontWeight = FontWeight.Bold,
            ),
            color = contentColor,
            maxLines = 1,
            overflow = TextOverflow.Clip,
        )
    }
}

@Composable
private fun RatingEmptyState(
    message: String,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier.padding(24.dp),
    ) {
        Surface(
            color = ObsidianSurfaceElevated,
            shape = RoundedCornerShape(22.dp),
            border = BorderStroke(1.dp, HairlineBorder),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 28.dp),
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(56.dp)
                        .clip(CircleShape)
                        .background(PremiumGold.copy(alpha = 0.16f))
                        .border(1.dp, PremiumGold.copy(alpha = 0.45f), CircleShape),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.WorkspacePremium,
                        contentDescription = null,
                        tint = PremiumGold,
                        modifier = Modifier.size(28.dp),
                    )
                }
                Text(
                    text = "Top Rated Wallpapers",
                    style = MaterialTheme.typography.titleMedium,
                    color = InkWhite,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center,
                )
                Text(
                    text = message,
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
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.testTag("rating_retry_button"),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Refresh,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Retry")
                }
            }
        }
    }
}
