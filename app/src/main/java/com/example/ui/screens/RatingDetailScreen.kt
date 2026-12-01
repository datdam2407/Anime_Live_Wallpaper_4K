package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.AirplanemodeActive
import androidx.compose.material.icons.rounded.BatteryFull
import androidx.compose.material.icons.rounded.Bluetooth
import androidx.compose.material.icons.rounded.BrightnessHigh
import androidx.compose.material.icons.rounded.Call
import androidx.compose.material.icons.rounded.CenterFocusWeak
import androidx.compose.material.icons.rounded.ChatBubble
import androidx.compose.material.icons.rounded.CreditCard
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.DoNotDisturbOn
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.FlashlightOn
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.PhotoCamera
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.SignalCellularAlt
import androidx.compose.material.icons.rounded.Wallpaper
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.request.CachePolicy
import coil.request.ImageRequest
import coil.size.Precision
import coil.size.Scale
import com.example.domain.model.AppWallpaper
import com.example.ui.theme.CrimsonBlade
import com.example.ui.theme.CyberCyan
import com.example.ui.theme.HairlineBorder
import com.example.ui.theme.InkMuted
import com.example.ui.theme.InkWhite
import com.example.ui.theme.ObsidianSurfaceElevated
import com.example.ui.theme.ObsidianVoid
import com.kuroanimelivewallpapers.app.R
import kotlinx.coroutines.launch

internal const val RATING_DETAIL_PAGE_COUNT = 4

@Immutable
internal data class RatingMaterialYouPalette(
    val seed: Color,
    val lockClockTint: Color,
    val homeSearchBg: Color,
    val homeIconContainer: Color,
    val homeIconContent: Color,
    val qsBackground: Color,
    val qsAmbientGlow: Color,
    val qsActiveTile: Color,
    val qsActiveContent: Color,
    val qsInactiveTile: Color,
    val qsInactiveContent: Color,
    val qsInactiveSubtext: Color,
    val qsSliderTrack: Color,
    val qsUtilityPill: Color,
)

internal fun deriveRatingMaterialYouPalette(wallpaper: AppWallpaper): RatingMaterialYouPalette {
    val seed = resolveMaterialYouSeed(wallpaper)
    // Harmonized Material You tones inspired by Android 12+ dynamic color extraction
    val activeTile = lerp(seed, Color(0xFFF3F6C4), 0.56f)
    val activeContent = if (activeTile.luminance() > 0.36f) Color(0xFF171A12) else Color(0xFFF7F8F2)
    val inactiveTile = lerp(Color(0xFF282B22), seed, 0.24f)
    val qsBackground = lerp(Color(0xFF0E100C), seed, 0.14f)
    val homeIconContainer = lerp(seed, Color(0xFFE7EFE0), 0.52f)
    val homeIconContent = if (homeIconContainer.luminance() > 0.36f) Color(0xFF1A1E16) else Color(0xFFF5F7F2)
    return RatingMaterialYouPalette(
        seed = seed,
        lockClockTint = lerp(Color.White, seed, 0.22f),
        homeSearchBg = lerp(Color(0xFF1F221C), seed, 0.28f).copy(alpha = 0.88f),
        homeIconContainer = homeIconContainer,
        homeIconContent = homeIconContent,
        qsBackground = qsBackground,
        qsAmbientGlow = seed.copy(alpha = 0.24f),
        qsActiveTile = activeTile,
        qsActiveContent = activeContent,
        qsInactiveTile = inactiveTile,
        qsInactiveContent = Color(0xFFF0F2EB),
        qsInactiveSubtext = Color(0xFFB5BCB0),
        qsSliderTrack = lerp(Color(0xFF2E3228), seed, 0.20f),
        qsUtilityPill = lerp(Color(0xFF23271E), seed, 0.22f),
    )
}

@Composable
fun RatingDetailScreen(
    wallpaper: AppWallpaper?,
    isFavorite: Boolean,
    isProcessing: Boolean,
    processingLabel: String?,
    progressPercent: Int?,
    onBack: () -> Unit,
    onDownload: (AppWallpaper) -> Unit,
    onShare: (AppWallpaper) -> Unit,
    onApplyWallpaper: (AppWallpaper) -> Unit,
    onToggleFavorite: (AppWallpaper) -> Unit,
    modifier: Modifier = Modifier,
) {
    BackHandler {
        if (!isProcessing) {
            onBack()
        }
    }

    if (wallpaper == null) {
        Box(
            modifier = modifier
                .fillMaxSize()
                .background(ObsidianVoid)
                .statusBarsPadding()
                .displayCutoutPadding()
                .navigationBarsPadding(),
        ) {
            IconButton(
                onClick = onBack,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(16.dp)
                    .size(48.dp)
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.52f))
                    .border(1.dp, Color.White.copy(alpha = 0.16f), CircleShape)
                    .testTag("rating_detail_back_button"),
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                    contentDescription = stringResource(id = R.string.rating_detail_back_cd),
                    tint = InkWhite,
                )
            }
            Text(
                text = stringResource(id = R.string.rating_detail_not_found),
                style = MaterialTheme.typography.bodyLarge,
                color = InkMuted,
                modifier = Modifier.align(Alignment.Center),
            )
        }
        return
    }

    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    val pagerState = rememberPagerState(initialPage = 0, pageCount = { RATING_DETAIL_PAGE_COUNT })
    val palette = remember(wallpaper.id, wallpaper.dominantColor) {
        deriveRatingMaterialYouPalette(wallpaper)
    }

    val fullUrl = wallpaper.imageUrl.ifBlank { wallpaper.thumbnailUrl }
    val thumbUrl = wallpaper.thumbnailUrl.ifBlank { wallpaper.imageUrl }

    val fullImageRequest = remember(fullUrl, context) {
        ImageRequest.Builder(context)
            .data(fullUrl)
            .precision(Precision.INEXACT)
            .scale(Scale.FILL)
            .memoryCachePolicy(CachePolicy.ENABLED)
            .diskCachePolicy(CachePolicy.ENABLED)
            .crossfade(220)
            .build()
    }
    val thumbImageRequest = remember(thumbUrl, context) {
        ImageRequest.Builder(context)
            .data(thumbUrl)
            .size(540, 960)
            .precision(Precision.INEXACT)
            .scale(Scale.FILL)
            .memoryCachePolicy(CachePolicy.ENABLED)
            .diskCachePolicy(CachePolicy.ENABLED)
            .crossfade(false)
            .build()
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(ObsidianVoid)
            .testTag("rating_detail_screen"),
    ) {
        // 4-Page Preview Pager: 1/4 Pure Wallpaper -> 2/4 Lockscreen -> 3/4 Homescreen -> 4/4 Quick Settings Theme
        HorizontalPager(
            state = pagerState,
            beyondViewportPageCount = 1,
            modifier = Modifier
                .fillMaxSize()
                .testTag("rating_detail_pager"),
        ) { page ->
            when (page) {
                0 -> RatingPureWallpaperPage(
                    fullImageRequest = fullImageRequest,
                    thumbImageRequest = thumbImageRequest,
                    contentDescription = wallpaper.title,
                )
                1 -> RatingLockscreenPreviewPage(
                    fullImageRequest = fullImageRequest,
                    thumbImageRequest = thumbImageRequest,
                    contentDescription = "${wallpaper.title} lockscreen preview",
                    palette = palette,
                )
                2 -> RatingHomescreenPreviewPage(
                    fullImageRequest = fullImageRequest,
                    thumbImageRequest = thumbImageRequest,
                    contentDescription = "${wallpaper.title} homescreen preview",
                    palette = palette,
                )
                else -> RatingQuickSettingsThemePage(
                    palette = palette,
                )
            }
        }

        // Persistent Top-Left Back Button across all 4 preview pages
        IconButton(
            onClick = { if (!isProcessing) onBack() },
            modifier = Modifier
                .align(Alignment.TopStart)
                .statusBarsPadding()
                .displayCutoutPadding()
                .padding(16.dp)
                .size(48.dp)
                .clip(CircleShape)
                .background(Color.Black.copy(alpha = 0.48f))
                .border(1.dp, Color.White.copy(alpha = 0.18f), CircleShape)
                .testTag("rating_detail_back_button"),
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                contentDescription = stringResource(id = R.string.rating_detail_back_cd),
                tint = InkWhite,
            )
        }

        // Persistent Bottom Floating Controls: "X/4" Indicator Pill + Download, Share, Apply, Favorite
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .widthIn(max = 560.dp)
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 14.dp),
        ) {
            // Left: Page indicator pill ("1/4" -> "4/4") — tapping smoothly advances to next preview mode
            Surface(
                color = Color(0xFF0E0F16).copy(alpha = 0.78f),
                shape = RoundedCornerShape(50),
                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.18f)),
                shadowElevation = 6.dp,
                modifier = Modifier
                    .height(48.dp)
                    .clip(RoundedCornerShape(50))
                    .clickable {
                        val nextPage = (pagerState.currentPage + 1) % RATING_DETAIL_PAGE_COUNT
                        coroutineScope.launch {
                            pagerState.animateScrollToPage(nextPage)
                        }
                    }
                    .testTag("rating_detail_page_indicator"),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.padding(horizontal = 16.dp),
                ) {
                    Text(
                        text = "${pagerState.currentPage + 1}/$RATING_DETAIL_PAGE_COUNT",
                        style = MaterialTheme.typography.titleSmall.copy(
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 0.4.sp,
                        ),
                        color = InkWhite,
                    )
                }
            }

            // Right: Circular action buttons (Download, Share, Set/Apply Wallpaper, Favorite)
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                RatingFloatingActionCircle(
                    icon = Icons.Rounded.Download,
                    contentDescription = stringResource(id = R.string.rating_detail_download_cd),
                    onClick = { if (!isProcessing) onDownload(wallpaper) },
                    testTag = "rating_detail_download_button",
                )

                RatingFloatingActionCircle(
                    icon = Icons.Rounded.Share,
                    contentDescription = stringResource(id = R.string.rating_detail_share_cd),
                    onClick = { if (!isProcessing) onShare(wallpaper) },
                    testTag = "rating_detail_share_button",
                )

                RatingFloatingActionCircle(
                    icon = Icons.Rounded.Wallpaper,
                    contentDescription = stringResource(id = R.string.rating_detail_apply_cd),
                    containerColor = CrimsonBlade,
                    borderColor = Color.White.copy(alpha = 0.28f),
                    iconTint = InkWhite,
                    onClick = { if (!isProcessing) onApplyWallpaper(wallpaper) },
                    testTag = "rating_detail_apply_button",
                )

                RatingFloatingActionCircle(
                    icon = if (isFavorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                    contentDescription = stringResource(id = R.string.rating_detail_favorite_cd),
                    iconTint = if (isFavorite) CrimsonBlade else InkWhite,
                    borderColor = if (isFavorite) CrimsonBlade.copy(alpha = 0.65f) else Color.White.copy(alpha = 0.18f),
                    onClick = { onToggleFavorite(wallpaper) },
                    testTag = "rating_detail_favorite_button",
                )
            }
        }

        // Processing overlay for Download / Share actions
        AnimatedVisibility(
            visible = isProcessing,
            enter = fadeIn(),
            exit = fadeOut(),
        ) {
            RatingActionProcessingOverlay(
                label = processingLabel ?: "Preparing wallpaper…",
                progress = progressPercent,
            )
        }
    }
}

@Composable
private fun RatingFloatingActionCircle(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    testTag: String,
    containerColor: Color = Color(0xFF0E0F16).copy(alpha = 0.78f),
    borderColor: Color = Color.White.copy(alpha = 0.18f),
    iconTint: Color = InkWhite,
) {
    IconButton(
        onClick = onClick,
        modifier = Modifier
            .size(48.dp)
            .clip(CircleShape)
            .background(containerColor)
            .border(1.dp, borderColor, CircleShape)
            .testTag(testTag),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = iconTint,
            modifier = Modifier.size(22.dp),
        )
    }
}

@Composable
private fun RatingWallpaperBackdrop(
    fullImageRequest: ImageRequest,
    thumbImageRequest: ImageRequest,
    contentDescription: String,
) {
    Box(modifier = Modifier.fillMaxSize()) {
        AsyncImage(
            model = thumbImageRequest,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            filterQuality = FilterQuality.Medium,
            modifier = Modifier.fillMaxSize(),
        )
        AsyncImage(
            model = fullImageRequest,
            contentDescription = contentDescription,
            contentScale = ContentScale.Crop,
            filterQuality = FilterQuality.High,
            modifier = Modifier.fillMaxSize(),
        )
    }
}

/**
 * Page 1 (1/4): Pure Full-Bleed Wallpaper with zero system widget overlays.
 */
@Composable
private fun RatingPureWallpaperPage(
    fullImageRequest: ImageRequest,
    thumbImageRequest: ImageRequest,
    contentDescription: String,
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .testTag("rating_detail_page_pure"),
    ) {
        RatingWallpaperBackdrop(
            fullImageRequest = fullImageRequest,
            thumbImageRequest = thumbImageRequest,
            contentDescription = contentDescription,
        )
        // Subtle bottom scrim solely so floating controls stay legible on bright artwork
        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .height(128.dp)
                .background(
                    Brush.verticalGradient(
                        0.0f to Color.Transparent,
                        1.0f to Color.Black.copy(alpha = 0.45f),
                    ),
                ),
        )
    }
}

/**
 * Page 2 (2/4): Android 12+ Lockscreen Preview with large 2-line stacked clock ("14" / "05") + date.
 */
@Composable
private fun RatingLockscreenPreviewPage(
    fullImageRequest: ImageRequest,
    thumbImageRequest: ImageRequest,
    contentDescription: String,
    palette: RatingMaterialYouPalette,
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .testTag("rating_detail_page_lockscreen"),
    ) {
        RatingWallpaperBackdrop(
            fullImageRequest = fullImageRequest,
            thumbImageRequest = thumbImageRequest,
            contentDescription = contentDescription,
        )

        // Balanced scrim for high-contrast clock legibility over any wallpaper
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        0.0f to Color.Black.copy(alpha = 0.34f),
                        0.42f to Color.Black.copy(alpha = 0.14f),
                        0.78f to Color.Black.copy(alpha = 0.18f),
                        1.0f to Color.Black.copy(alpha = 0.54f),
                    ),
                ),
        )

        // Subtle simulated Android status indicators top-right
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            modifier = Modifier
                .align(Alignment.TopEnd)
                .statusBarsPadding()
                .displayCutoutPadding()
                .padding(top = 26.dp, end = 20.dp),
        ) {
            Icon(
                imageVector = Icons.Rounded.Wifi,
                contentDescription = null,
                tint = Color.White.copy(alpha = 0.88f),
                modifier = Modifier.size(15.dp),
            )
            Icon(
                imageVector = Icons.Rounded.SignalCellularAlt,
                contentDescription = null,
                tint = Color.White.copy(alpha = 0.88f),
                modifier = Modifier.size(15.dp),
            )
            Icon(
                imageVector = Icons.Rounded.BatteryFull,
                contentDescription = null,
                tint = Color.White.copy(alpha = 0.88f),
                modifier = Modifier.size(15.dp),
            )
        }

        // Large Android 12+ 2-Line Stacked Clock ("14" over "05") + Date
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .padding(top = 86.dp),
        ) {
            Text(
                text = "Thu, Nov 28",
                style = MaterialTheme.typography.titleMedium.copy(
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Medium,
                    letterSpacing = 0.4.sp,
                    shadow = Shadow(
                        color = Color.Black.copy(alpha = 0.55f),
                        offset = Offset(0f, 2f),
                        blurRadius = 8f,
                    ),
                ),
                color = Color.White.copy(alpha = 0.94f),
            )
            Spacer(modifier = Modifier.height(14.dp))
            Text(
                text = "14",
                style = MaterialTheme.typography.displayLarge.copy(
                    fontSize = 108.sp,
                    lineHeight = 96.sp,
                    fontWeight = FontWeight.Light,
                    letterSpacing = (-3).sp,
                    shadow = Shadow(
                        color = Color.Black.copy(alpha = 0.42f),
                        offset = Offset(0f, 4f),
                        blurRadius = 14f,
                    ),
                ),
                color = palette.lockClockTint,
                maxLines = 1,
            )
            Text(
                text = "05",
                style = MaterialTheme.typography.displayLarge.copy(
                    fontSize = 108.sp,
                    lineHeight = 96.sp,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = (-3).sp,
                    shadow = Shadow(
                        color = Color.Black.copy(alpha = 0.42f),
                        offset = Offset(0f, 4f),
                        blurRadius = 14f,
                    ),
                ),
                color = palette.lockClockTint,
                maxLines = 1,
            )
        }

        // Subtle Lockscreen Padlock above the floating action bar
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = 86.dp),
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.32f))
                    .border(1.dp, Color.White.copy(alpha = 0.24f), CircleShape),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Lock,
                    contentDescription = null,
                    tint = Color.White.copy(alpha = 0.92f),
                    modifier = Modifier.size(20.dp),
                )
            }
        }
    }
}

/**
 * Page 3 (3/4): Android Homescreen Preview with Google Search pill, 5 Material You circular app icons
 * (Phone, Messages, Play Store, Chrome, Camera), and bottom gesture bar.
 */
@Composable
private fun RatingHomescreenPreviewPage(
    fullImageRequest: ImageRequest,
    thumbImageRequest: ImageRequest,
    contentDescription: String,
    palette: RatingMaterialYouPalette,
) {
    val dockApps = remember {
        listOf(
            Icons.Rounded.Call to "Phone",
            Icons.Rounded.ChatBubble to "Messages",
            Icons.Rounded.PlayArrow to "Play Store",
            Icons.Rounded.Public to "Chrome",
            Icons.Rounded.PhotoCamera to "Camera",
        )
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .testTag("rating_detail_page_homescreen"),
    ) {
        RatingWallpaperBackdrop(
            fullImageRequest = fullImageRequest,
            thumbImageRequest = thumbImageRequest,
            contentDescription = contentDescription,
        )

        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        0.0f to Color.Black.copy(alpha = 0.22f),
                        0.50f to Color.Transparent,
                        0.76f to Color.Black.copy(alpha = 0.26f),
                        1.0f to Color.Black.copy(alpha = 0.62f),
                    ),
                ),
        )

        // Clean At-a-Glance date widget at top
        Column(
            modifier = Modifier
                .align(Alignment.TopStart)
                .statusBarsPadding()
                .displayCutoutPadding()
                .padding(start = 24.dp, top = 80.dp),
        ) {
            Text(
                text = "Thu, Nov 28",
                style = MaterialTheme.typography.headlineSmall.copy(
                    fontWeight = FontWeight.Medium,
                    shadow = Shadow(Color.Black.copy(alpha = 0.5f), Offset(0f, 2f), 8f),
                ),
                color = Color.White.copy(alpha = 0.96f),
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = "22°C · Clear sky",
                style = MaterialTheme.typography.bodyMedium.copy(
                    shadow = Shadow(Color.Black.copy(alpha = 0.5f), Offset(0f, 1f), 6f),
                ),
                color = Color.White.copy(alpha = 0.86f),
            )
        }

        // Homescreen Lower Dock Area (elevated above the floating RatingDetail toolbar)
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(18.dp),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .widthIn(max = 460.dp)
                .navigationBarsPadding()
                .padding(start = 20.dp, end = 20.dp, bottom = 84.dp),
        ) {
            // Google Search Pill
            Surface(
                color = palette.homeSearchBg,
                shape = RoundedCornerShape(50),
                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.16f)),
                shadowElevation = 6.dp,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 16.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .size(24.dp)
                                .clip(CircleShape)
                                .background(palette.homeIconContainer),
                        ) {
                            Text(
                                text = "G",
                                style = MaterialTheme.typography.labelLarge.copy(
                                    fontWeight = FontWeight.ExtraBold,
                                    fontSize = 14.sp,
                                ),
                                color = palette.homeIconContent,
                            )
                        }
                        Text(
                            text = "Search",
                            style = MaterialTheme.typography.bodyMedium,
                            color = Color.White.copy(alpha = 0.72f),
                        )
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Mic,
                            contentDescription = null,
                            tint = palette.homeIconContainer,
                            modifier = Modifier.size(20.dp),
                        )
                        Icon(
                            imageVector = Icons.Rounded.CenterFocusWeak,
                            contentDescription = null,
                            tint = palette.homeIconContainer,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
            }

            // 5 Circular Material You App Icons (Phone, Messages, Play Store, Chrome, Camera)
            Row(
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp),
            ) {
                dockApps.forEach { (icon, appLabel) ->
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(52.dp)
                            .clip(CircleShape)
                            .background(palette.homeIconContainer)
                            .border(1.dp, Color.White.copy(alpha = 0.22f), CircleShape),
                    ) {
                        Icon(
                            imageVector = icon,
                            contentDescription = appLabel,
                            tint = palette.homeIconContent,
                            modifier = Modifier.size(24.dp),
                        )
                    }
                }
            }

            // Bottom Gesture Navigation Indicator Pill
            Box(
                modifier = Modifier
                    .width(108.dp)
                    .height(4.dp)
                    .clip(RoundedCornerShape(50))
                    .background(Color.White.copy(alpha = 0.76f)),
            )
        }
    }
}

private data class QuickSettingsTileSpec(
    val id: String,
    val title: String,
    val subtitleOn: String,
    val subtitleOff: String,
    val icon: ImageVector,
    val defaultActive: Boolean,
)

/**
 * Page 4 (4/4): Material You Quick Settings Theme dynamically tinted from the wallpaper's dominantColor.
 */
@Composable
private fun RatingQuickSettingsThemePage(
    palette: RatingMaterialYouPalette,
) {
    val tiles = remember {
        listOf(
            QuickSettingsTileSpec("wifi", "Wi-Fi", "GoogleGuest", "Off", Icons.Rounded.Wifi, true),
            QuickSettingsTileSpec("bt", "Bluetooth", "On", "Off", Icons.Rounded.Bluetooth, false),
            QuickSettingsTileSpec("flash", "Flashlight", "On", "Off", Icons.Rounded.FlashlightOn, false),
            QuickSettingsTileSpec("dark", "Dark theme", "On", "Off", Icons.Rounded.DarkMode, false),
            QuickSettingsTileSpec("mic", "Mic access", "Available", "Blocked", Icons.Rounded.Mic, true),
            QuickSettingsTileSpec("gpay", "GPay", "Ready", "Not set up", Icons.Rounded.CreditCard, false),
            QuickSettingsTileSpec("plane", "Airplane mode", "On", "Off", Icons.Rounded.AirplanemodeActive, true),
            QuickSettingsTileSpec("dnd", "Do not disturb", "On", "Off", Icons.Rounded.DoNotDisturbOn, false),
        )
    }
    val tileStates = remember {
        mutableStateMapOf<String, Boolean>().apply {
            tiles.forEach { put(it.id, it.defaultActive) }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.qsBackground)
            .background(
                Brush.radialGradient(
                    colors = listOf(
                        palette.qsAmbientGlow,
                        Color.Transparent,
                    ),
                    center = Offset(240f, 220f),
                    radius = 900f,
                ),
            )
            .testTag("rating_detail_page_quick_settings"),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 560.dp)
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .displayCutoutPadding()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(start = 20.dp, end = 20.dp, top = 74.dp, bottom = 92.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // Top Status Row (Time + Date + Signal/Battery)
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = "14:05",
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                        color = palette.qsInactiveContent,
                    )
                    Text(
                        text = "Thu, Nov 28",
                        style = MaterialTheme.typography.bodyMedium,
                        color = palette.qsInactiveSubtext,
                    )
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Wifi,
                        contentDescription = null,
                        tint = palette.qsInactiveContent,
                        modifier = Modifier.size(16.dp),
                    )
                    Icon(
                        imageVector = Icons.Rounded.SignalCellularAlt,
                        contentDescription = null,
                        tint = palette.qsInactiveContent,
                        modifier = Modifier.size(16.dp),
                    )
                    Icon(
                        imageVector = Icons.Rounded.BatteryFull,
                        contentDescription = null,
                        tint = palette.qsActiveTile,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }

            // Brightness Slider Bar with Gear Icon
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(46.dp)
                        .clip(RoundedCornerShape(50))
                        .background(palette.qsSliderTrack),
                ) {
                    Box(
                        contentAlignment = Alignment.CenterEnd,
                        modifier = Modifier
                            .fillMaxWidth(0.74f)
                            .fillMaxHeight()
                            .clip(RoundedCornerShape(50))
                            .background(palette.qsActiveTile)
                            .padding(end = 14.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.BrightnessHigh,
                            contentDescription = null,
                            tint = palette.qsActiveContent,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(46.dp)
                        .clip(CircleShape)
                        .background(palette.qsSliderTrack),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Settings,
                        contentDescription = null,
                        tint = palette.qsActiveTile,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }

            // 2x4 Grid of Material You Quick Settings Tiles
            Column(
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                tiles.chunked(2).forEach { pair ->
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        pair.forEach { spec ->
                            val isActive = tileStates[spec.id] == true
                            val tileBg = if (isActive) palette.qsActiveTile else palette.qsInactiveTile
                            val titleColor = if (isActive) palette.qsActiveContent else palette.qsInactiveContent
                            val subtitleColor = if (isActive) {
                                palette.qsActiveContent.copy(alpha = 0.78f)
                            } else {
                                palette.qsInactiveSubtext
                            }
                            Surface(
                                color = tileBg,
                                shape = RoundedCornerShape(24.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(74.dp)
                                    .clip(RoundedCornerShape(24.dp))
                                    .clickable { tileStates[spec.id] = !isActive },
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .padding(horizontal = 16.dp),
                                ) {
                                    Icon(
                                        imageVector = spec.icon,
                                        contentDescription = spec.title,
                                        tint = titleColor,
                                        modifier = Modifier.size(22.dp),
                                    )
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = spec.title,
                                            style = MaterialTheme.typography.labelLarge.copy(
                                                fontWeight = FontWeight.SemiBold,
                                                fontSize = 13.5.sp,
                                            ),
                                            color = titleColor,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Text(
                                            text = if (isActive) spec.subtitleOn else spec.subtitleOff,
                                            style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp),
                                            color = subtitleColor,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // 3-Dot Page Indicator
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .align(Alignment.CenterHorizontally)
                    .padding(top = 4.dp),
            ) {
                repeat(3) { dotIndex ->
                    Box(
                        modifier = Modifier
                            .size(if (dotIndex == 0) 7.dp else 6.dp)
                            .clip(CircleShape)
                            .background(
                                if (dotIndex == 0) {
                                    palette.qsActiveTile
                                } else {
                                    palette.qsInactiveSubtext.copy(alpha = 0.45f)
                                },
                            ),
                    )
                }
            }

            // 3 Bottom Utility Pill Buttons: Edit, Settings, Power
            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 2.dp),
            ) {
                QuickSettingsUtilityPill(
                    icon = Icons.Rounded.Edit,
                    label = "Edit",
                    containerColor = palette.qsUtilityPill,
                    contentColor = palette.qsInactiveContent,
                    modifier = Modifier.weight(1f),
                )
                QuickSettingsUtilityPill(
                    icon = Icons.Rounded.Settings,
                    label = "Settings",
                    containerColor = palette.qsUtilityPill,
                    contentColor = palette.qsInactiveContent,
                    modifier = Modifier.weight(1f),
                )
                QuickSettingsUtilityPill(
                    icon = Icons.Rounded.PowerSettingsNew,
                    label = "Power",
                    containerColor = palette.qsUtilityPill,
                    contentColor = palette.qsInactiveContent,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun QuickSettingsUtilityPill(
    icon: ImageVector,
    label: String,
    containerColor: Color,
    contentColor: Color,
    modifier: Modifier = Modifier,
) {
    Surface(
        color = containerColor,
        shape = RoundedCornerShape(50),
        modifier = modifier.height(44.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 10.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = contentColor,
                modifier = Modifier.size(16.dp),
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium),
                color = contentColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun RatingActionProcessingOverlay(
    label: String,
    progress: Int?,
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.56f))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = {},
            )
            .testTag("rating_detail_processing_overlay"),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            shape = RoundedCornerShape(22.dp),
            color = ObsidianSurfaceElevated,
            shadowElevation = 20.dp,
            border = BorderStroke(1.dp, HairlineBorder),
            modifier = Modifier
                .padding(horizontal = 28.dp)
                .fillMaxWidth()
                .widthIn(max = 360.dp),
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 22.dp, vertical = 20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    CircularProgressIndicator(
                        color = CyberCyan,
                        strokeWidth = 2.5.dp,
                        modifier = Modifier.size(20.dp),
                    )
                    Text(
                        text = label,
                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                        color = InkWhite,
                        modifier = Modifier.weight(1f),
                    )
                    if (progress != null) {
                        Text(
                            text = "${progress.coerceIn(0, 100)}%",
                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                            color = CyberCyan,
                        )
                    }
                }
                if (progress != null) {
                    LinearProgressIndicator(
                        progress = { progress.coerceIn(0, 100) / 100f },
                        color = CyberCyan,
                        trackColor = InkWhite.copy(alpha = 0.14f),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                            .clip(RoundedCornerShape(50)),
                    )
                }
            }
        }
    }
}
