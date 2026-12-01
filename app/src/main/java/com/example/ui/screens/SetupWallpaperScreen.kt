package com.example.ui.screens

import android.content.Context
import android.os.Build
import android.util.DisplayMetrics
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.defaultMinSize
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.BrightnessHigh
import androidx.compose.material.icons.rounded.BrightnessLow
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.Call
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Email
import androidx.compose.material.icons.rounded.Explore
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Map
import androidx.compose.material.icons.rounded.Message
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Photo
import androidx.compose.material.icons.rounded.PhotoCamera
import androidx.compose.material.icons.rounded.PlayCircleOutline
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.ShoppingBag
import androidx.compose.material.icons.rounded.Smartphone
import androidx.compose.material.icons.rounded.StayCurrentPortrait
import androidx.compose.material.icons.rounded.WbSunny
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import java.util.Locale
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.painter.ColorPainter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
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
import com.example.domain.model.AppWallpaper
import com.example.domain.model.WallpaperColorFilter
import com.example.domain.model.WallpaperTarget
import com.example.domain.model.buildWallpaperColorMatrix
import com.example.ui.components.PremiumGoldBorderBrush
import com.example.ui.theme.CrimsonBlade
import com.example.ui.theme.CyberCyan
import com.example.ui.theme.HairlineBorder
import com.example.ui.theme.InkMuted
import com.example.ui.theme.InkWhite
import com.example.ui.theme.ObsidianSurface
import com.example.ui.theme.ObsidianSurfaceElevated
import com.example.ui.theme.ObsidianVoid
import com.example.ui.theme.PremiumGold
import com.example.ui.theme.PremiumGoldLight
import com.kuroanimelivewallpapers.app.R
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SetupWallpaperScreen(
    wallpaper: AppWallpaper?,
    isProcessing: Boolean,
    processingLabel: String?,
    progressPercent: Int?,
    appliedSuccessTarget: String?,
    onBack: () -> Unit,
    onApplyWallpaper: (AppWallpaper, WallpaperTarget, WallpaperColorFilter, Float) -> Unit,
    onDownloadPortrait: (AppWallpaper, WallpaperColorFilter, Float) -> Unit,
    onDownloadOriginal: (AppWallpaper, WallpaperColorFilter, Float) -> Unit,
    onDismissAppliedSuccess: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    var brightness by rememberSaveable(wallpaper?.id) { mutableFloatStateOf(1.0f) }
    var selectedFilterName by rememberSaveable(wallpaper?.id) {
        mutableStateOf(WallpaperColorFilter.ORIGINAL.name)
    }
    var showDownloadSheet by rememberSaveable(wallpaper?.id) { mutableStateOf(false) }

    BackHandler {
        when {
            isProcessing -> Unit
            appliedSuccessTarget != null -> onDismissAppliedSuccess()
            showDownloadSheet -> showDownloadSheet = false
            else -> onBack()
        }
    }

    val selectedFilter = remember(selectedFilterName) {
        WallpaperColorFilter.entries.firstOrNull { it.name == selectedFilterName }
            ?: WallpaperColorFilter.ORIGINAL
    }

    val activeColorMatrix = remember(selectedFilter, brightness) {
        ColorMatrix(buildWallpaperColorMatrix(selectedFilter, brightness))
    }
    val activeColorFilter = remember(activeColorMatrix) {
        ColorFilter.colorMatrix(activeColorMatrix)
    }

    val (portraitWidth, portraitHeight) = remember(context) {
        resolveDevicePortraitResolution(context)
    }
    val portraitQualityLabel = remember(portraitWidth, portraitHeight) {
        when {
            portraitWidth >= 2160 || portraitHeight >= 3840 -> "4K UHD"
            portraitWidth >= 1440 || portraitHeight >= 2560 -> "2K QHD"
            portraitWidth >= 1080 || portraitHeight >= 1920 -> "Full HD"
            else -> "HD"
        }
    }

    if (appliedSuccessTarget != null) {
        AlertDialog(
            onDismissRequest = onDismissAppliedSuccess,
            containerColor = ObsidianSurfaceElevated,
            titleContentColor = InkWhite,
            textContentColor = InkMuted,
            icon = {
                Icon(
                    imageVector = Icons.Rounded.CheckCircle,
                    contentDescription = null,
                    tint = PremiumGoldLight,
                    modifier = Modifier.size(32.dp),
                )
            },
            title = {
                Text(
                    text = "Wallpaper Applied",
                    fontWeight = FontWeight.Bold,
                )
            },
            text = {
                Text(
                    text = "Your customized wallpaper has been applied to $appliedSuccessTarget.",
                    textAlign = TextAlign.Center,
                )
            },
            confirmButton = {
                TextButton(
                    onClick = onDismissAppliedSuccess,
                    modifier = Modifier.testTag("setup_applied_done_button"),
                ) {
                    Text(
                        text = "Done",
                        color = CrimsonBlade,
                        fontWeight = FontWeight.Bold,
                    )
                }
            },
        )
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(Color(0xFF0E0D15), ObsidianVoid, Color(0xFF0A0910)),
                ),
            )
            .testTag("setup_wallpaper_screen"),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .displayCutoutPadding()
                .navigationBarsPadding(),
        ) {
            // Top Bar: Back + "Set up wallpaper"
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(
                    onClick = onBack,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("setup_back_button"),
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = stringResource(id = R.string.setup_wallpaper_back_cd),
                        tint = InkWhite,
                    )
                }
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = stringResource(id = R.string.setup_wallpaper_title),
                    style = MaterialTheme.typography.titleLarge.copy(
                        fontWeight = FontWeight.Bold,
                    ),
                    color = InkWhite,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            if (wallpaper == null) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            text = "Wallpaper unavailable",
                            style = MaterialTheme.typography.titleMedium,
                            color = InkWhite,
                        )
                        Spacer(modifier = Modifier.height(12.dp))
                        Button(
                            onClick = onBack,
                            colors = ButtonDefaults.buttonColors(containerColor = CrimsonBlade),
                        ) {
                            Text("Go Back")
                        }
                    }
                }
            } else {
                // 1. Flexible Dual Phone Mockup Preview Area (weight(1f)) — scales cleanly on short 16:9 screens
                BoxWithConstraints(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    val spacing = 14.dp
                    val maxRowWidth = minOf(maxWidth, 520.dp)
                    val widthLimitedPhoneWidth = ((maxRowWidth - spacing) / 2f).coerceAtLeast(72.dp)
                    val heightLimitedPhoneWidth = (maxHeight * (9f / 19f)).coerceAtLeast(72.dp)
                    val phoneWidth = minOf(widthLimitedPhoneWidth, heightLimitedPhoneWidth)

                    Row(
                        modifier = Modifier
                            .widthIn(max = maxRowWidth)
                            .testTag("setup_dual_preview_row"),
                        horizontalArrangement = Arrangement.spacedBy(spacing, Alignment.CenterHorizontally),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        PhonePreviewFrame(
                            wallpaper = wallpaper,
                            colorFilter = activeColorFilter,
                            label = stringResource(id = R.string.setup_wallpaper_lockscreen),
                            modifier = Modifier
                                .width(phoneWidth)
                                .testTag("setup_lockscreen_preview"),
                        ) {
                            LockscreenOverlayContent()
                        }

                        PhonePreviewFrame(
                            wallpaper = wallpaper,
                            colorFilter = activeColorFilter,
                            label = stringResource(id = R.string.setup_wallpaper_homescreen),
                            modifier = Modifier
                                .width(phoneWidth)
                                .testTag("setup_homescreen_preview"),
                        ) {
                            HomescreenOverlayContent()
                        }
                    }
                }

                // 2. Bottom Controls Panel — always visible on screen without clipping Apply / Download buttons
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 6.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    // Brightness / Intensity Slider
                    val brightnessCd = stringResource(id = R.string.setup_wallpaper_brightness_cd)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .widthIn(max = 560.dp)
                            .padding(horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.BrightnessLow,
                            contentDescription = null,
                            tint = InkMuted,
                            modifier = Modifier.size(20.dp),
                        )
                        Slider(
                            value = brightness,
                            onValueChange = { brightness = it.coerceIn(0.2f, 1.0f) },
                            valueRange = 0.2f..1.0f,
                            enabled = !isProcessing,
                            colors = SliderDefaults.colors(
                                thumbColor = PremiumGoldLight,
                                activeTrackColor = PremiumGold,
                                inactiveTrackColor = ObsidianSurfaceElevated,
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .padding(horizontal = 10.dp)
                                .semantics { contentDescription = brightnessCd }
                                .testTag("setup_brightness_slider"),
                        )
                        Icon(
                            imageVector = Icons.Rounded.BrightnessHigh,
                            contentDescription = null,
                            tint = PremiumGoldLight,
                            modifier = Modifier.size(20.dp),
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "${(brightness * 100f).roundToInt()}%",
                            style = MaterialTheme.typography.labelMedium.copy(
                                fontWeight = FontWeight.SemiBold,
                            ),
                            color = InkWhite,
                            modifier = Modifier.width(38.dp),
                            textAlign = TextAlign.End,
                        )
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    // "Add filter" Header + Horizontal Scrollable Strip of 8 ColorMatrix Filters
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .widthIn(max = 560.dp),
                    ) {
                        Text(
                            text = stringResource(id = R.string.setup_wallpaper_add_filter),
                            style = MaterialTheme.typography.titleSmall.copy(
                                fontWeight = FontWeight.SemiBold,
                                letterSpacing = 0.3.sp,
                            ),
                            color = InkMuted,
                            modifier = Modifier.padding(bottom = 8.dp, start = 2.dp),
                        )

                        LazyRow(
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("setup_filter_row"),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            items(
                                items = WallpaperColorFilter.entries,
                                key = { it.name },
                            ) { filter ->
                                FilterThumbnailTile(
                                    wallpaper = wallpaper,
                                    filter = filter,
                                    brightness = brightness,
                                    isSelected = filter == selectedFilter,
                                    onClick = { selectedFilterName = filter.name },
                                    modifier = Modifier.width(74.dp),
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(14.dp))

                    // "Set up to" Section: Lockscreen | Homescreen | Both screen
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .widthIn(max = 560.dp),
                    ) {
                        Text(
                            text = stringResource(id = R.string.setup_wallpaper_set_up_to),
                            style = MaterialTheme.typography.titleSmall.copy(
                                fontWeight = FontWeight.SemiBold,
                                letterSpacing = 0.3.sp,
                            ),
                            color = InkMuted,
                            modifier = Modifier.padding(bottom = 10.dp, start = 2.dp),
                        )

                        Surface(
                            color = ObsidianSurfaceElevated,
                            shape = RoundedCornerShape(16.dp),
                            border = BorderStroke(1.dp, HairlineBorder),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(60.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                SetupTargetSegmentButton(
                                    label = stringResource(id = R.string.setup_wallpaper_lockscreen),
                                    icon = Icons.Rounded.Lock,
                                    enabled = !isProcessing,
                                    onClick = {
                                        onApplyWallpaper(
                                            wallpaper,
                                            WallpaperTarget.LOCK,
                                            selectedFilter,
                                            brightness,
                                        )
                                    },
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("setup_apply_lock"),
                                )
                                Box(
                                    modifier = Modifier
                                        .width(1.dp)
                                        .fillMaxHeight(0.56f)
                                        .background(HairlineBorder),
                                )
                                SetupTargetSegmentButton(
                                    label = stringResource(id = R.string.setup_wallpaper_homescreen),
                                    icon = Icons.Rounded.Home,
                                    enabled = !isProcessing,
                                    onClick = {
                                        onApplyWallpaper(
                                            wallpaper,
                                            WallpaperTarget.HOME,
                                            selectedFilter,
                                            brightness,
                                        )
                                    },
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("setup_apply_home"),
                                )
                                Box(
                                    modifier = Modifier
                                        .width(1.dp)
                                        .fillMaxHeight(0.56f)
                                        .background(HairlineBorder),
                                )
                                SetupTargetSegmentButton(
                                    label = stringResource(id = R.string.setup_wallpaper_both_screen),
                                    icon = Icons.Rounded.Smartphone,
                                    enabled = !isProcessing,
                                    accent = true,
                                    onClick = {
                                        onApplyWallpaper(
                                            wallpaper,
                                            WallpaperTarget.BOTH,
                                            selectedFilter,
                                            brightness,
                                        )
                                    },
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("setup_apply_both"),
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(18.dp))

                    // "For manual setting" Section: Unified Download Bar (Portrait or Original)
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .widthIn(max = 560.dp),
                    ) {
                        Text(
                            text = stringResource(id = R.string.setup_wallpaper_manual_section),
                            style = MaterialTheme.typography.titleSmall.copy(
                                fontWeight = FontWeight.SemiBold,
                                letterSpacing = 0.3.sp,
                            ),
                            color = InkMuted,
                            modifier = Modifier.padding(bottom = 10.dp, start = 2.dp),
                        )

                        Surface(
                            onClick = { showDownloadSheet = true },
                            enabled = !isProcessing,
                            color = ObsidianSurfaceElevated,
                            shape = RoundedCornerShape(16.dp),
                            border = BorderStroke(1.dp, HairlineBorder),
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 54.dp)
                                .testTag("setup_download_bar"),
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Download,
                                        contentDescription = null,
                                        tint = CrimsonBlade,
                                        modifier = Modifier.size(20.dp),
                                    )
                                    Text(
                                        text = stringResource(id = R.string.setup_wallpaper_download),
                                        style = MaterialTheme.typography.titleSmall.copy(
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 15.sp,
                                        ),
                                        color = InkWhite,
                                    )
                                }

                                Text(
                                    text = stringResource(id = R.string.setup_wallpaper_download_modes),
                                    style = MaterialTheme.typography.labelLarge.copy(
                                        fontWeight = FontWeight.Medium,
                                    ),
                                    color = InkMuted,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(16.dp))
                }
            }
        }

        if (showDownloadSheet && wallpaper != null) {
            val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
            val originalSubtitle = remember(wallpaper.width, wallpaper.height, wallpaper.sizeMb) {
                buildOriginalResolutionSubtitle(wallpaper)
            }
            ModalBottomSheet(
                onDismissRequest = { showDownloadSheet = false },
                sheetState = sheetState,
                containerColor = ObsidianSurfaceElevated,
                contentColor = InkWhite,
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .padding(horizontal = 20.dp)
                        .padding(bottom = 24.dp)
                        .testTag("setup_download_sheet"),
                ) {
                    Text(
                        text = stringResource(id = R.string.setup_wallpaper_download_sheet_title),
                        style = MaterialTheme.typography.titleLarge.copy(
                            fontWeight = FontWeight.Bold,
                        ),
                        color = InkWhite,
                        modifier = Modifier.padding(bottom = 14.dp),
                    )

                    DownloadOptionRow(
                        icon = Icons.Rounded.StayCurrentPortrait,
                        iconTint = CyberCyan,
                        title = stringResource(id = R.string.setup_wallpaper_portrait),
                        subtitle = "$portraitQualityLabel, ${portraitWidth}x${portraitHeight}px",
                        showAdBadge = true,
                        onClick = {
                            showDownloadSheet = false
                            onDownloadPortrait(wallpaper, selectedFilter, brightness)
                        },
                        modifier = Modifier.testTag("setup_download_option_portrait"),
                    )

                    HorizontalDivider(
                        color = HairlineBorder,
                        modifier = Modifier.padding(vertical = 8.dp),
                    )

                    DownloadOptionRow(
                        icon = Icons.Rounded.Image,
                        iconTint = PremiumGoldLight,
                        title = stringResource(id = R.string.setup_wallpaper_original),
                        subtitle = originalSubtitle,
                        showAdBadge = true,
                        onClick = {
                            showDownloadSheet = false
                            onDownloadOriginal(wallpaper, selectedFilter, brightness)
                        },
                        modifier = Modifier.testTag("setup_download_option_original"),
                    )
                }
            }
        }

        // Non-interactive loading scrim while applying/downloading full-res filtered bitmap
        if (isProcessing) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.72f))
                    .clickable(enabled = true, onClick = {})
                    .testTag("setup_processing_overlay"),
                contentAlignment = Alignment.Center,
            ) {
                Surface(
                    color = ObsidianSurfaceElevated,
                    shape = RoundedCornerShape(20.dp),
                    border = BorderStroke(1.dp, PremiumGoldBorderBrush),
                    modifier = Modifier.padding(horizontal = 32.dp),
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.padding(horizontal = 28.dp, vertical = 24.dp),
                    ) {
                        CircularProgressIndicator(
                            color = PremiumGoldLight,
                            strokeWidth = 3.dp,
                            modifier = Modifier.size(38.dp),
                        )
                        Spacer(modifier = Modifier.height(14.dp))
                        Text(
                            text = processingLabel ?: "Processing wallpaper…",
                            style = MaterialTheme.typography.bodyMedium.copy(
                                fontWeight = FontWeight.SemiBold,
                            ),
                            color = InkWhite,
                            textAlign = TextAlign.Center,
                        )
                        if (progressPercent != null) {
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = "${progressPercent.coerceIn(0, 100)}%",
                                style = MaterialTheme.typography.labelLarge.copy(
                                    fontWeight = FontWeight.Bold,
                                ),
                                color = PremiumGoldLight,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PhonePreviewFrame(
    wallpaper: AppWallpaper,
    colorFilter: ColorFilter,
    label: String,
    modifier: Modifier = Modifier,
    overlayContent: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val primaryUrl = remember(wallpaper.id, wallpaper.imageUrl, wallpaper.thumbnailUrl) {
        wallpaper.imageUrl.ifBlank { wallpaper.thumbnailUrl }
    }
    var useThumbnailFallback by remember(wallpaper.id, primaryUrl) { mutableStateOf(false) }
    val activeUrl = if (useThumbnailFallback && wallpaper.thumbnailUrl.isNotBlank()) {
        wallpaper.thumbnailUrl
    } else {
        primaryUrl
    }
    val request = remember(activeUrl) {
        ImageRequest.Builder(context)
            .data(activeUrl)
            .size(540, 1080)
            .precision(Precision.INEXACT)
            .scale(Scale.FILL)
            .memoryCachePolicy(CachePolicy.ENABLED)
            .diskCachePolicy(CachePolicy.ENABLED)
            .crossfade(false)
            .build()
    }

    val shape = RoundedCornerShape(22.dp)
    val surfacePlaceholder = remember { ColorPainter(ObsidianSurface) }
    Box(
        modifier = modifier
            .aspectRatio(9f / 19f)
            .clip(shape)
            .background(ObsidianSurface)
            .border(BorderStroke(2.dp, PremiumGoldBorderBrush), shape),
    ) {
        AsyncImage(
            model = request,
            contentDescription = "$label wallpaper preview",
            contentScale = ContentScale.Crop,
            colorFilter = colorFilter,
            filterQuality = FilterQuality.High,
            placeholder = surfacePlaceholder,
            error = surfacePlaceholder,
            onError = {
                if (!useThumbnailFallback && wallpaper.thumbnailUrl.isNotBlank() && wallpaper.thumbnailUrl != primaryUrl) {
                    useThumbnailFallback = true
                }
            },
            modifier = Modifier.fillMaxSize(),
        )

        // Subtle scrim for mockup UI legibility
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        0.0f to Color.Black.copy(alpha = 0.32f),
                        0.45f to Color.Transparent,
                        0.75f to Color.Black.copy(alpha = 0.16f),
                        1.0f to Color.Black.copy(alpha = 0.52f),
                    ),
                ),
        )

        overlayContent()

        // Top-right golden circular check badge
        Box(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(8.dp)
                .size(22.dp)
                .clip(CircleShape)
                .background(
                    Brush.linearGradient(
                        colors = listOf(PremiumGoldLight, PremiumGold),
                    ),
                )
                .border(1.dp, Color.Black.copy(alpha = 0.35f), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Rounded.Check,
                contentDescription = "$label selected",
                tint = ObsidianVoid,
                modifier = Modifier.size(14.dp),
            )
        }
    }
}

@Composable
private fun LockscreenOverlayContent() {
    val clockShadow = Shadow(
        color = Color.Black.copy(alpha = 0.6f),
        offset = Offset(0f, 2f),
        blurRadius = 6f,
    )
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 10.dp, vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // Mini punch-hole notch
        Box(
            modifier = Modifier
                .size(6.dp)
                .clip(CircleShape)
                .background(Color.Black.copy(alpha = 0.72f)),
        )
        Spacer(modifier = Modifier.height(16.dp))
        Text(
            text = "Wed, Nov 27",
            style = MaterialTheme.typography.labelSmall.copy(
                fontSize = 9.sp,
                fontWeight = FontWeight.Medium,
                shadow = clockShadow,
            ),
            color = InkWhite.copy(alpha = 0.92f),
        )
        Text(
            text = "09:30",
            style = MaterialTheme.typography.headlineLarge.copy(
                fontSize = 32.sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = 1.sp,
                shadow = clockShadow,
            ),
            color = InkWhite,
        )

        Spacer(modifier = Modifier.weight(1f))

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(24.dp)
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.45f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Rounded.Call,
                    contentDescription = null,
                    tint = InkWhite,
                    modifier = Modifier.size(12.dp),
                )
            }
            Box(
                modifier = Modifier
                    .size(24.dp)
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.45f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Rounded.PhotoCamera,
                    contentDescription = null,
                    tint = InkWhite,
                    modifier = Modifier.size(12.dp),
                )
            }
        }

        Spacer(modifier = Modifier.height(6.dp))

        Text(
            text = stringResource(id = R.string.setup_wallpaper_swipe_unlock),
            style = MaterialTheme.typography.labelSmall.copy(
                fontSize = 8.5.sp,
                fontWeight = FontWeight.Medium,
                shadow = clockShadow,
            ),
            color = InkWhite.copy(alpha = 0.9f),
            maxLines = 1,
        )

        Spacer(modifier = Modifier.height(6.dp))

        Box(
            modifier = Modifier
                .width(42.dp)
                .height(3.dp)
                .clip(RoundedCornerShape(50))
                .background(InkWhite.copy(alpha = 0.78f)),
        )
    }
}

private data class MockAppIcon(
    val icon: ImageVector,
    val bgColor: Color,
)

@Composable
private fun HomescreenOverlayContent() {
    val mockApps = remember {
        listOf(
            MockAppIcon(Icons.Rounded.Photo, Color(0xFF3A7BD5)),
            MockAppIcon(Icons.Rounded.MusicNote, Color(0xFFE53935)),
            MockAppIcon(Icons.Rounded.CameraAlt, Color(0xFF455A64)),
            MockAppIcon(Icons.Rounded.Settings, Color(0xFF546E7A)),
            MockAppIcon(Icons.Rounded.Explore, Color(0xFF00ACC1)),
            MockAppIcon(Icons.Rounded.WbSunny, Color(0xFFFFB300)),
            MockAppIcon(Icons.Rounded.CalendarMonth, Color(0xFF1E88E5)),
            MockAppIcon(Icons.Rounded.Email, Color(0xFFD81B60)),
            MockAppIcon(Icons.Rounded.Message, Color(0xFF43A047)),
            MockAppIcon(Icons.Rounded.Map, Color(0xFF00897B)),
            MockAppIcon(Icons.Rounded.ShoppingBag, Color(0xFF8E24AA)),
            MockAppIcon(Icons.Rounded.Call, Color(0xFF2E7D32)),
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 10.dp, vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // Mini punch-hole notch
        Box(
            modifier = Modifier
                .size(6.dp)
                .clip(CircleShape)
                .background(Color.Black.copy(alpha = 0.72f)),
        )

        Spacer(modifier = Modifier.weight(1f))

        // 3 rows x 4 columns simulated app icons
        Column(
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            mockApps.chunked(4).forEach { rowIcons ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    rowIcons.forEach { app ->
                        Box(
                            modifier = Modifier
                                .size(24.dp)
                                .clip(RoundedCornerShape(7.dp))
                                .background(app.bgColor.copy(alpha = 0.88f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = app.icon,
                                contentDescription = null,
                                tint = InkWhite,
                                modifier = Modifier.size(13.dp),
                            )
                        }
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(14.dp))

        // Simulated search bar pill at bottom
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(22.dp)
                .clip(RoundedCornerShape(50))
                .background(Color.White.copy(alpha = 0.22f))
                .border(0.75.dp, Color.White.copy(alpha = 0.3f), RoundedCornerShape(50))
                .padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Icon(
                imageVector = Icons.Rounded.Search,
                contentDescription = null,
                tint = InkWhite.copy(alpha = 0.9f),
                modifier = Modifier.size(11.dp),
            )
            Icon(
                imageVector = Icons.Rounded.Mic,
                contentDescription = null,
                tint = InkWhite.copy(alpha = 0.9f),
                modifier = Modifier.size(11.dp),
            )
        }

        Spacer(modifier = Modifier.height(8.dp))

        Box(
            modifier = Modifier
                .width(42.dp)
                .height(3.dp)
                .clip(RoundedCornerShape(50))
                .background(InkWhite.copy(alpha = 0.78f)),
        )
    }
}

@Composable
private fun FilterThumbnailTile(
    wallpaper: AppWallpaper,
    filter: WallpaperColorFilter,
    brightness: Float,
    isSelected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val thumbUrl = remember(wallpaper.id, wallpaper.thumbnailUrl, wallpaper.imageUrl) {
        wallpaper.thumbnailUrl.ifBlank { wallpaper.imageUrl }
    }
    val tileColorFilter = remember(filter, brightness) {
        ColorFilter.colorMatrix(ColorMatrix(buildWallpaperColorMatrix(filter, brightness)))
    }
    val request = remember(thumbUrl) {
        ImageRequest.Builder(context)
            .data(thumbUrl)
            .size(180, 180)
            .precision(Precision.INEXACT)
            .scale(Scale.FILL)
            .memoryCachePolicy(CachePolicy.ENABLED)
            .diskCachePolicy(CachePolicy.ENABLED)
            .crossfade(false)
            .build()
    }

    val tileShape = RoundedCornerShape(12.dp)
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = modifier
            .clip(tileShape)
            .clickable(onClick = onClick)
            .padding(vertical = 2.dp)
            .testTag("setup_filter_${filter.name.lowercase()}"),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(64.dp)
                .clip(tileShape)
                .background(ObsidianSurface)
                .then(
                    if (isSelected) {
                        Modifier.border(BorderStroke(2.dp, PremiumGoldBorderBrush), tileShape)
                    } else {
                        Modifier.border(1.dp, HairlineBorder, tileShape)
                    },
                ),
        ) {
            val surfacePlaceholder = remember { ColorPainter(ObsidianSurface) }
            AsyncImage(
                model = request,
                contentDescription = "${filter.label} filter preview",
                contentScale = ContentScale.Crop,
                colorFilter = tileColorFilter,
                filterQuality = FilterQuality.Medium,
                placeholder = surfacePlaceholder,
                error = surfacePlaceholder,
                modifier = Modifier.fillMaxSize(),
            )
        }
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = filter.label,
            style = MaterialTheme.typography.labelSmall.copy(
                fontSize = 11.5.sp,
                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
            ),
            color = if (isSelected) PremiumGoldLight else InkMuted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun SetupTargetSegmentButton(
    label: String,
    icon: ImageVector,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    accent: Boolean = false,
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
        modifier = modifier
            .fillMaxHeight()
            .defaultMinSize(minHeight = 48.dp)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 6.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (accent) PremiumGoldLight else InkWhite,
            modifier = Modifier.size(18.dp),
        )
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium.copy(
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
            ),
            color = if (accent) PremiumGoldLight else InkWhite,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun DownloadOptionRow(
    icon: ImageVector,
    iconTint: Color,
    title: String,
    subtitle: String,
    showAdBadge: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        onClick = onClick,
        color = Color.Transparent,
        shape = RoundedCornerShape(14.dp),
        modifier = modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 60.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(42.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(ObsidianSurface)
                    .border(1.dp, HairlineBorder, RoundedCornerShape(12.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = iconTint,
                    modifier = Modifier.size(22.dp),
                )
            }

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium.copy(
                        fontWeight = FontWeight.SemiBold,
                    ),
                    color = InkWhite,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = InkMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            if (showAdBadge) {
                Surface(
                    color = PremiumGold.copy(alpha = 0.16f),
                    shape = RoundedCornerShape(8.dp),
                    border = BorderStroke(1.dp, PremiumGold.copy(alpha = 0.6f)),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.PlayCircleOutline,
                            contentDescription = null,
                            tint = PremiumGoldLight,
                            modifier = Modifier.size(14.dp),
                        )
                        Text(
                            text = stringResource(id = R.string.setup_wallpaper_ad_badge),
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontWeight = FontWeight.ExtraBold,
                                letterSpacing = 0.6.sp,
                            ),
                            color = PremiumGoldLight,
                        )
                    }
                }
            }
        }
    }
}

private fun resolveDevicePortraitResolution(context: Context): Pair<Int, Int> {
    val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as? WindowManager
    val rawPair = if (windowManager == null) {
        val dm = context.resources.displayMetrics
        dm.widthPixels to dm.heightPixels
    } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        val bounds = windowManager.maximumWindowMetrics.bounds
        bounds.width() to bounds.height()
    } else {
        val metrics = DisplayMetrics()
        @Suppress("DEPRECATION")
        windowManager.defaultDisplay?.getRealMetrics(metrics)
        metrics.widthPixels to metrics.heightPixels
    }
    val shortEdge = minOf(rawPair.first, rawPair.second).coerceAtLeast(720)
    val longEdge = maxOf(rawPair.first, rawPair.second).coerceAtLeast(1280)
    return shortEdge to longEdge
}

private fun buildOriginalResolutionSubtitle(wallpaper: AppWallpaper): String {
    val w = wallpaper.width.coerceAtLeast(1)
    val h = wallpaper.height.coerceAtLeast(1)
    val base = "Original, ${w}x${h}px"
    val sizeMb = wallpaper.sizeMb
    return if (sizeMb != null && sizeMb > 0.0) {
        "$base · ${String.format(Locale.US, "%.1f MB", sizeMb)}"
    } else {
        base
    }
}
