package com.example.ui.screens

import android.app.ActivityManager
import android.content.Context
import android.os.PowerManager
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Refresh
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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.request.CachePolicy
import coil.request.ImageRequest
import coil.size.Precision
import coil.size.Scale
import com.example.domain.model.SpatialWallpaperItem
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
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

private const val TWO_PI_F = (2.0 * PI).toFloat()

@Composable
fun SpatialWallpapersFeed(
    items: List<SpatialWallpaperItem>,
    isLoading: Boolean,
    onItemClick: (SpatialWallpaperItem) -> Unit,
    onRetry: () -> Unit,
    errorMessage: String? = null,
    scrollToTopSignal: Int = 0,
    scrollToTopTick: Int = 0,
    isActivePage: Boolean = true,
    gridState: LazyGridState = rememberLazyGridState(),
    modifier: Modifier = Modifier,
) {
    val safeItems = remember(items) { items.distinctBy { it.id } }
    var lastHandledSignal by rememberSaveable { mutableIntStateOf(scrollToTopSignal) }
    var lastHandledTick by rememberSaveable { mutableIntStateOf(scrollToTopTick) }

    LaunchedEffect(scrollToTopSignal, isActivePage) {
        if (scrollToTopSignal != lastHandledSignal) {
            lastHandledSignal = scrollToTopSignal
            if (isActivePage && (gridState.firstVisibleItemIndex > 0 || gridState.firstVisibleItemScrollOffset > 0)) {
                gridState.scrollToItem(0, 0)
            }
        }
    }

    LaunchedEffect(scrollToTopTick, isActivePage) {
        if (scrollToTopTick != lastHandledTick) {
            lastHandledTick = scrollToTopTick
            if (isActivePage && (gridState.firstVisibleItemIndex > 0 || gridState.firstVisibleItemScrollOffset > 0)) {
                gridState.animateScrollToItem(0)
            }
        }
    }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .background(ObsidianVoid)
            .testTag("spatial_wallpapers_feed"),
    ) {
        val columnCount = if (maxWidth >= 600.dp) 5 else 3

        when {
            isLoading && safeItems.isEmpty() -> {
                val sharedShimmerOffset = rememberSharedShimmerOffset()
                LazyVerticalGrid(
                    columns = GridCells.Fixed(columnCount),
                    contentPadding = PaddingValues(start = 10.dp, end = 10.dp, top = 8.dp, bottom = 24.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.fillMaxSize(),
                ) {
                    items(
                        count = 12,
                        key = { idx -> "spatial_shimmer_$idx" },
                        contentType = { "spatial_shimmer_card" },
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
            }

            safeItems.isEmpty() -> {
                SpatialEmptyState(
                    errorMessage = errorMessage,
                    onRetry = onRetry,
                    modifier = Modifier.fillMaxSize(),
                )
            }

            else -> {
                val context = LocalContext.current
                val isLowRamOrPowerSave = remember(context, isActivePage) {
                    val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
                    val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
                    am?.isLowRamDevice == true || pm?.isPowerSaveMode == true
                }
                val isGridScrolling by remember(gridState) {
                    derivedStateOf { gridState.isScrollInProgress }
                }
                // Limit continuous 3D orbit to the center-most visible row (3 cards instead of 15)
                // to dramatically reduce 60-120Hz GPU compositing and battery drain.
                val focusedRowRange by remember(gridState, columnCount) {
                    derivedStateOf {
                        val visible = gridState.layoutInfo.visibleItemsInfo
                        if (visible.isEmpty()) {
                            0 until columnCount
                        } else {
                            val midIndex = visible[visible.size / 2].index
                            val rowStart = (midIndex / columnCount) * columnCount
                            rowStart until (rowStart + columnCount)
                        }
                    }
                }
                val pausedPhaseState = remember { mutableFloatStateOf(0f) }
                val shouldAnimateOrbit = isActivePage && !isGridScrolling && !isLowRamOrPowerSave
                val sharedPhaseState: State<Float> = if (shouldAnimateOrbit) {
                    val transition = rememberInfiniteTransition(label = "spatial_feed_shared_orbit")
                    transition.animateFloat(
                        initialValue = 0f,
                        targetValue = TWO_PI_F,
                        animationSpec = infiniteRepeatable(
                            animation = tween(durationMillis = 5200, easing = LinearEasing),
                            repeatMode = RepeatMode.Restart,
                        ),
                        label = "spatial_shared_phase",
                    )
                } else {
                    pausedPhaseState
                }

                LazyVerticalGrid(
                    state = gridState,
                    columns = GridCells.Fixed(columnCount),
                    contentPadding = PaddingValues(start = 10.dp, end = 10.dp, top = 8.dp, bottom = 24.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag("spatial_wallpapers_grid"),
                ) {
                    itemsIndexed(
                        items = safeItems,
                        key = { _, item -> item.id },
                        contentType = { _, _ -> "spatial_wallpaper_card" },
                    ) { index, item ->
                        val animateCard3D = shouldAnimateOrbit && index in focusedRowRange
                        SpatialWallpaperCard(
                            item = item,
                            index = index,
                            sharedPhaseState = if (animateCard3D) sharedPhaseState else pausedPhaseState,
                            animate3D = animateCard3D,
                            onClick = { onItemClick(item) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SpatialWallpaperCard(
    item: SpatialWallpaperItem,
    index: Int,
    sharedPhaseState: State<Float>,
    animate3D: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val cardShape = RoundedCornerShape(14.dp)

    // Phase-shift each card so adjacent cards glide organically out of sync
    val phaseOffset = remember(index) { (index % 7) * 0.85f }
    val phaseState: State<Float> = sharedPhaseState

    val imageUrl = item.thumbUrl.ifBlank { item.fullUrl }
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

    val maxBgShiftPx = with(density) { 7.dp.toPx() }
    val maxClockShiftPx = with(density) { 3.5.dp.toPx() }
    val cameraDistPx = 12f * density.density

    Box(
        modifier = modifier
            .fillMaxWidth()
            .aspectRatio(9f / 16f)
            .clip(cardShape)
            .background(ObsidianSurfaceElevated)
            .border(1.dp, Color.White.copy(alpha = 0.14f), cardShape)
            .clickable(onClick = onClick)
            .testTag("spatial_card_${item.id}"),
    ) {
        // Layer 1: Background wallpaper; only center-focused row runs continuous 3D orbit
        AsyncImage(
            model = imageRequest,
            contentDescription = item.title,
            contentScale = ContentScale.Crop,
            filterQuality = FilterQuality.Medium,
            modifier = Modifier
                .fillMaxSize()
                .then(
                    if (animate3D) {
                        Modifier.graphicsLayer {
                            val phase = phaseState.value + phaseOffset
                            val orbitX = sin(phase)
                            val orbitY = cos(phase) * 0.65f
                            scaleX = 1.12f
                            scaleY = 1.12f
                            translationX = orbitX * maxBgShiftPx
                            translationY = orbitY * (maxBgShiftPx * 0.72f)
                            rotationY = orbitX * 4.2f
                            rotationX = -orbitY * 3.0f
                            cameraDistance = cameraDistPx
                        }
                    } else {
                        Modifier
                    },
                ),
        )

        // Subtle top & bottom gradient scrims for crisp lockscreen readability
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        0.0f to Color.Black.copy(alpha = 0.42f),
                        0.32f to Color.Transparent,
                        0.68f to Color.Transparent,
                        1.0f to Color.Black.copy(alpha = 0.68f),
                    ),
                ),
        )

        // Top-right compact "3D" badge tailored for 3-column cards
        Surface(
            shape = RoundedCornerShape(50),
            color = Color.Black.copy(alpha = 0.58f),
            border = BorderStroke(0.6.dp, Color.White.copy(alpha = 0.28f)),
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(5.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp),
            ) {
                Icon(
                    imageVector = KuroIcons.Layers,
                    contentDescription = null,
                    tint = CrimsonBlade,
                    modifier = Modifier.size(9.dp),
                )
                Text(
                    text = stringResource(id = R.string.spatial_badge_3d),
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontSize = 8.sp,
                        fontWeight = FontWeight.ExtraBold,
                        letterSpacing = 0.4.sp,
                    ),
                    color = InkWhite,
                )
            }
        }

        // Layer 2: Compact floating Lockscreen date & "10:28" clock (cleanly scaled for 3-column grid)
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = 24.dp, start = 4.dp, end = 4.dp)
                .then(
                    if (animate3D) {
                        Modifier.graphicsLayer {
                            val phase = phaseState.value + phaseOffset
                            val orbitX = sin(phase)
                            val orbitY = cos(phase) * 0.65f
                            translationX = -orbitX * maxClockShiftPx
                            translationY = -orbitY * (maxClockShiftPx * 0.7f)
                            rotationY = orbitX * 1.8f
                            rotationX = -orbitY * 1.2f
                            cameraDistance = cameraDistPx
                        }
                    } else {
                        Modifier
                    },
                ),
        ) {
            Text(
                text = "Thu, Nov 28",
                style = MaterialTheme.typography.labelSmall.copy(
                    fontSize = 7.5.sp,
                    fontWeight = FontWeight.Medium,
                    letterSpacing = 0.2.sp,
                ),
                color = Color.White.copy(alpha = 0.88f),
                maxLines = 1,
            )
            Text(
                text = "10:28",
                style = MaterialTheme.typography.titleMedium.copy(
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = (-0.4).sp,
                ),
                color = Color.White.copy(alpha = 0.96f),
                maxLines = 1,
            )
        }

        // Layer 3: Compact Lockscreen bottom shortcuts + title caption
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .padding(horizontal = 6.dp, vertical = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(16.dp)
                        .clip(CircleShape)
                        .background(Color.Black.copy(alpha = 0.44f))
                        .border(0.5.dp, Color.White.copy(alpha = 0.24f), CircleShape),
                ) {
                    Icon(
                        imageVector = KuroIcons.FlashlightOn,
                        contentDescription = null,
                        tint = Color.White.copy(alpha = 0.88f),
                        modifier = Modifier.size(8.5.dp),
                    )
                }

                Text(
                    text = item.title,
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontSize = 8.sp,
                        fontWeight = FontWeight.SemiBold,
                    ),
                    color = Color.White.copy(alpha = 0.92f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .weight(1f)
                        .padding(horizontal = 3.dp),
                )

                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(16.dp)
                        .clip(CircleShape)
                        .background(Color.Black.copy(alpha = 0.44f))
                        .border(0.5.dp, Color.White.copy(alpha = 0.24f), CircleShape),
                ) {
                    Icon(
                        imageVector = KuroIcons.PhotoCamera,
                        contentDescription = null,
                        tint = Color.White.copy(alpha = 0.88f),
                        modifier = Modifier.size(8.5.dp),
                    )
                }
            }

            Spacer(modifier = Modifier.height(4.dp))
            Box(
                modifier = Modifier
                    .width(26.dp)
                    .height(2.dp)
                    .clip(RoundedCornerShape(50))
                    .background(Color.White.copy(alpha = 0.62f)),
            )
        }
    }
}

@Composable
private fun SpatialEmptyState(
    errorMessage: String? = null,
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
                        .background(CrimsonBlade.copy(alpha = 0.16f))
                        .border(1.dp, CrimsonBlade.copy(alpha = 0.45f), CircleShape),
                ) {
                    Icon(
                        imageVector = KuroIcons.Layers,
                        contentDescription = null,
                        tint = CrimsonBlade,
                        modifier = Modifier.size(28.dp),
                    )
                }
                Text(
                    text = stringResource(id = R.string.spatial_empty_title),
                    style = MaterialTheme.typography.titleMedium,
                    color = InkWhite,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center,
                )
                Text(
                    text = errorMessage?.takeIf { it.isNotBlank() }
                        ?: stringResource(id = R.string.spatial_empty_body),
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
                    modifier = Modifier.testTag("spatial_retry_button"),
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
