package com.example.ui.screens

import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.PlayCircle
import androidx.compose.material.icons.rounded.Wallpaper
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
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
import coil.request.CachePolicy
import coil.request.ImageRequest
import coil.size.Precision
import coil.size.Scale
import com.example.domain.model.DoubleWallpaperItem
import com.example.ui.theme.CrimsonBlade
import com.example.ui.theme.HairlineBorder
import com.example.ui.theme.InkMuted
import com.example.ui.theme.InkWhite
import com.example.ui.theme.ObsidianSurfaceElevated
import com.example.ui.theme.ObsidianVoid
import com.kuroanimelivewallpapers.app.R
import kotlinx.coroutines.launch

@Composable
fun DoubleDetailScreen(
    item: DoubleWallpaperItem?,
    isProcessing: Boolean,
    processingLabel: String?,
    progressPercent: Int?,
    appliedSuccessTarget: String?,
    onBack: () -> Unit,
    onRequestUnlock: (onUnlocked: () -> Unit) -> Unit,
    onApplyDoubleWallpaper: (DoubleWallpaperItem) -> Unit,
    onDismissAppliedSuccess: () -> Unit,
    isUnlocked: Boolean = false,
    isFavorite: Boolean = false,
    onToggleFavorite: (DoubleWallpaperItem) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val coroutineScope = rememberCoroutineScope()

    BackHandler {
        if (!isProcessing) {
            onBack()
        }
    }

    if (item == null) {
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
                    .testTag("double_detail_back_button"),
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                    contentDescription = stringResource(id = R.string.double_back_cd),
                    tint = InkWhite,
                )
            }
            Text(
                text = "Double wallpaper not found.",
                style = MaterialTheme.typography.bodyLarge,
                color = InkMuted,
                modifier = Modifier.align(Alignment.Center),
            )
        }
        return
    }

    var unlockedLocal by rememberSaveable(item.id) { mutableStateOf(isUnlocked) }
    val effectiveUnlocked = isUnlocked || unlockedLocal
    val pagerState = rememberPagerState(initialPage = 0, pageCount = { 2 })
    val lockedScrimAlpha by animateFloatAsState(
        targetValue = if (effectiveUnlocked) 0f else 0.48f,
        animationSpec = tween(durationMillis = 320),
        label = "double_locked_scrim_alpha",
    )

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(ObsidianVoid),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .navigationBarsPadding(),
        ) {
            // 1. Flexible Full-Bleed Preview Area (Modifier.weight(1f)) so short 16:9 screens never clip CTA
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
            ) {
                val blurModifier = if (!effectiveUnlocked && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    Modifier.blur(18.dp)
                } else {
                    Modifier
                }
                HorizontalPager(
                    state = pagerState,
                    userScrollEnabled = effectiveUnlocked,
                    beyondViewportPageCount = 1,
                    modifier = Modifier
                        .fillMaxSize()
                        .then(blurModifier)
                        .testTag("double_detail_pager"),
                ) { page ->
                    val fullUrl = if (page == 0) {
                        item.lockFullUrl.ifBlank { item.lockThumbUrl }
                    } else {
                        item.homeFullUrl.ifBlank { item.homeThumbUrl }
                    }
                    val thumbUrl = if (page == 0) item.lockThumbUrl else item.homeThumbUrl
                    val pageLabel = if (page == 0) "Lockscreen" else "Homescreen"
                    DoubleFullScreenArtworkPage(
                        fullUrl = fullUrl,
                        fallbackThumbUrl = thumbUrl,
                        contentDescription = "${item.title} $pageLabel",
                    )
                }

                // 2. Locked dark scrim (combined with Android 12+ blur while locked)
                if (lockedScrimAlpha > 0.005f) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Color.Black.copy(alpha = lockedScrimAlpha)),
                    )
                }

                // Soft bottom transition gradient into the controls dock
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .height(120.dp)
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(
                                    Color.Transparent,
                                    ObsidianVoid.copy(alpha = 0.92f),
                                ),
                            ),
                        ),
                )

                // 3. Top Bar: circular translucent Back button at top-left + Favorite button at top-right
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .fillMaxWidth()
                        .statusBarsPadding()
                        .displayCutoutPadding()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                ) {
                    IconButton(
                        onClick = { if (!isProcessing) onBack() },
                        enabled = !isProcessing,
                        modifier = Modifier
                            .size(48.dp)
                            .clip(CircleShape)
                            .background(Color.Black.copy(alpha = 0.48f))
                            .border(1.dp, Color.White.copy(alpha = 0.18f), CircleShape)
                            .testTag("double_detail_back_button"),
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = stringResource(id = R.string.double_back_cd),
                            tint = InkWhite,
                            modifier = Modifier.size(22.dp),
                        )
                    }

                    if (effectiveUnlocked) {
                        IconButton(
                            onClick = { if (!isProcessing) onToggleFavorite(item) },
                            enabled = !isProcessing,
                            modifier = Modifier
                                .size(48.dp)
                                .clip(CircleShape)
                                .background(Color.Black.copy(alpha = 0.48f))
                                .border(1.dp, Color.White.copy(alpha = 0.18f), CircleShape)
                                .testTag("double_detail_favorite_button"),
                        ) {
                            Icon(
                                imageVector = if (isFavorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                                contentDescription = if (isFavorite) "Remove favorite" else "Save favorite",
                                tint = if (isFavorite) CrimsonBlade else InkWhite,
                                modifier = Modifier.size(22.dp),
                            )
                        }
                    }
                }

                // Page indicator pill ("1/2 • Lockscreen" or "2/2 • Homescreen") shown ONLY after unlock
                if (effectiveUnlocked) {
                    val indicatorText = if (pagerState.currentPage == 0) {
                        stringResource(id = R.string.double_page_lockscreen)
                    } else {
                        stringResource(id = R.string.double_page_homescreen)
                    }
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = Color.Black.copy(alpha = 0.58f),
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(bottom = 12.dp)
                            .border(1.dp, Color.White.copy(alpha = 0.18f), RoundedCornerShape(50))
                            .clip(RoundedCornerShape(50))
                            .clickable {
                                if (pagerState.pageCount > 0) {
                                    val nextPage = (if (pagerState.currentPage == 0) 1 else 0)
                                        .coerceIn(0, pagerState.pageCount - 1)
                                    coroutineScope.launch {
                                        pagerState.animateScrollToPage(nextPage)
                                    }
                                }
                            }
                            .testTag("double_detail_page_indicator"),
                    ) {
                        Text(
                            text = indicatorText,
                            color = InkWhite,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 7.dp),
                        )
                    }
                }
            }

            // 4. Dedicated Bottom Controls Dock — never clipped on short 16:9 screens
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier
                    .fillMaxWidth()
                    .background(ObsidianVoid)
                    .padding(horizontal = 24.dp, vertical = 14.dp),
            ) {
                // Single prominent pill button: Watch Ad to Unlock (locked) -> Apply Double Wallpaper (unlocked)
                AnimatedContent(
                    targetState = effectiveUnlocked,
                    transitionSpec = {
                        fadeIn(tween(220)) togetherWith fadeOut(tween(180))
                    },
                    label = "double_primary_cta",
                ) { unlocked ->
                    if (!unlocked) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Button(
                                onClick = {
                                    if (!isProcessing) {
                                        onRequestUnlock { unlockedLocal = true }
                                    }
                                },
                                enabled = !isProcessing,
                                shape = RoundedCornerShape(50),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = CrimsonBlade,
                                    contentColor = InkWhite,
                                    disabledContainerColor = CrimsonBlade.copy(alpha = 0.5f),
                                    disabledContentColor = InkWhite.copy(alpha = 0.7f),
                                ),
                                contentPadding = PaddingValues(horizontal = 24.dp, vertical = 12.dp),
                                modifier = Modifier
                                    .height(52.dp)
                                    .testTag("double_detail_unlock_button"),
                            ) {
                                Surface(
                                    color = Color(0xFFFFC107),
                                    shape = RoundedCornerShape(6.dp),
                                ) {
                                    Text(
                                        text = stringResource(id = R.string.setup_wallpaper_ad_badge),
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.ExtraBold,
                                        color = Color(0xFF14121D),
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                    )
                                }
                                Spacer(modifier = Modifier.width(8.dp))
                                Icon(
                                    imageVector = Icons.Rounded.PlayCircle,
                                    contentDescription = null,
                                    tint = InkWhite,
                                    modifier = Modifier.size(20.dp),
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = stringResource(id = R.string.double_unlock_wallpaper),
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold,
                                    letterSpacing = 0.3.sp,
                                )
                            }
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = "Watch a short ad once to unlock permanently",
                                style = MaterialTheme.typography.labelSmall,
                                color = InkMuted,
                            )
                        }
                    } else {
                        Button(
                            onClick = {
                                if (!isProcessing) {
                                    onApplyDoubleWallpaper(item)
                                }
                            },
                            enabled = !isProcessing,
                            shape = RoundedCornerShape(50),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = CrimsonBlade,
                                contentColor = InkWhite,
                                disabledContainerColor = CrimsonBlade.copy(alpha = 0.5f),
                                disabledContentColor = InkWhite.copy(alpha = 0.7f),
                            ),
                            contentPadding = PaddingValues(horizontal = 28.dp, vertical = 14.dp),
                            modifier = Modifier
                                .height(52.dp)
                                .testTag("double_detail_apply_button"),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Wallpaper,
                                contentDescription = null,
                                tint = InkWhite,
                                modifier = Modifier.size(20.dp),
                            )
                            Spacer(modifier = Modifier.width(10.dp))
                            Text(
                                text = stringResource(id = R.string.double_apply_wallpaper),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                letterSpacing = 0.3.sp,
                            )
                        }
                    }
                }
            }
        }

        // 5. Progress overlay while downloading / applying Double Wallpaper
        if (isProcessing) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.68f))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        enabled = true,
                        onClick = {},
                    ),
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier
                        .padding(horizontal = 32.dp)
                        .clip(RoundedCornerShape(22.dp))
                        .background(ObsidianSurfaceElevated)
                        .border(1.dp, HairlineBorder, RoundedCornerShape(22.dp))
                        .padding(horizontal = 28.dp, vertical = 24.dp),
                ) {
                    CircularProgressIndicator(
                        color = CrimsonBlade,
                        modifier = Modifier.size(38.dp),
                    )
                    Text(
                        text = processingLabel ?: "Applying Double Wallpaper…",
                        style = MaterialTheme.typography.bodyMedium,
                        color = InkWhite,
                        fontWeight = FontWeight.SemiBold,
                        textAlign = TextAlign.Center,
                    )
                    if (progressPercent != null) {
                        Text(
                            text = "${progressPercent.coerceIn(0, 100)}%",
                            style = MaterialTheme.typography.labelLarge,
                            color = CrimsonBlade,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }
            }
        }
    }

    // 6. Success Dialog after applying Double Wallpaper
    if (appliedSuccessTarget != null) {
        AlertDialog(
            onDismissRequest = onDismissAppliedSuccess,
            containerColor = ObsidianSurfaceElevated,
            icon = {
                Icon(
                    imageVector = Icons.Rounded.CheckCircle,
                    contentDescription = null,
                    tint = CrimsonBlade,
                    modifier = Modifier.size(36.dp),
                )
            },
            title = {
                Text(
                    text = "Double Wallpaper Applied",
                    color = InkWhite,
                    fontWeight = FontWeight.Bold,
                )
            },
            text = {
                Text(
                    text = "Your Lockscreen and Homescreen wallpapers have been updated ($appliedSuccessTarget).",
                    color = InkMuted,
                )
            },
            confirmButton = {
                TextButton(
                    onClick = onDismissAppliedSuccess,
                    modifier = Modifier.testTag("double_applied_done_button"),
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
}

@Composable
private fun DoubleFullScreenArtworkPage(
    fullUrl: String,
    fallbackThumbUrl: String,
    contentDescription: String,
) {
    val context = LocalContext.current
    var isHighResLoading by remember(fullUrl) { mutableStateOf(false) }
    var isHighResLoaded by remember(fullUrl) { mutableStateOf(false) }

    val (targetWidth, targetHeight) = remember(context) {
        val dm = context.resources.displayMetrics
        val w = dm.widthPixels.coerceIn(720, 1440)
        val h = dm.heightPixels.coerceIn(1280, 2560)
        w to h
    }

    val thumbRequest = remember(fallbackThumbUrl) {
        ImageRequest.Builder(context)
            .data(fallbackThumbUrl.ifBlank { fullUrl })
            .size(360, 640)
            .scale(Scale.FILL)
            .precision(Precision.INEXACT)
            .memoryCachePolicy(CachePolicy.ENABLED)
            .diskCachePolicy(CachePolicy.ENABLED)
            .crossfade(false)
            .build()
    }
    val fullRequest = remember(fullUrl, targetWidth, targetHeight) {
        ImageRequest.Builder(context)
            .data(fullUrl)
            .size(targetWidth, targetHeight)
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
            .background(Color(0xFF0E0D15)),
    ) {
        // Instant cached thumbnail layer underneath so swipe transitions never flash blank;
        // unmounted once crisp HD image is loaded to minimize GPU overdraw.
        if (!isHighResLoaded) {
            AsyncImage(
                model = thumbRequest,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }

        // Crisp full-resolution artwork layer using Coil Hardware Bitmap (no allowHardware(false))
        AsyncImage(
            model = fullRequest,
            contentDescription = contentDescription,
            contentScale = ContentScale.Crop,
            onState = { state ->
                isHighResLoading = state is AsyncImagePainter.State.Loading
                if (state is AsyncImagePainter.State.Success) {
                    isHighResLoaded = true
                }
            },
            modifier = Modifier.fillMaxSize(),
        )

        if (isHighResLoading) {
            Surface(
                shape = RoundedCornerShape(50),
                color = Color.Black.copy(alpha = 0.56f),
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .statusBarsPadding()
                    .padding(top = 72.dp, end = 16.dp)
                    .border(0.8.dp, Color.White.copy(alpha = 0.16f), RoundedCornerShape(50)),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                ) {
                    CircularProgressIndicator(
                        color = InkWhite,
                        strokeWidth = 1.8.dp,
                        modifier = Modifier.size(12.dp),
                    )
                    Text(
                        text = "Loading HD…",
                        color = InkWhite,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Medium,
                    )
                }
            }
        }
    }
}
