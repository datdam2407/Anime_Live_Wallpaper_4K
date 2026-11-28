package com.example.ui.screens

import android.content.Intent
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.PlayCircle
import androidx.compose.material.icons.rounded.Share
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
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
    isFavorite: Boolean,
    isProcessing: Boolean,
    processingLabel: String?,
    progressPercent: Int?,
    appliedSuccessTarget: String?,
    onBack: () -> Unit,
    onRequestUnlock: (onUnlocked: () -> Unit) -> Unit,
    onApplyDoubleWallpaper: (DoubleWallpaperItem) -> Unit,
    onDownloadDoubleWallpaper: (DoubleWallpaperItem) -> Unit,
    onToggleFavorite: (DoubleWallpaperItem) -> Unit,
    onDismissAppliedSuccess: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()

    if (item == null) {
        Box(
            modifier = modifier
                .fillMaxSize()
                .background(ObsidianVoid)
                .statusBarsPadding()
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

    var isUnlocked by rememberSaveable(item.id) { mutableStateOf(false) }
    val pagerState = rememberPagerState(initialPage = 0, pageCount = { 2 })
    val lockedScrimAlpha by animateFloatAsState(
        targetValue = if (isUnlocked) 0f else 0.35f,
        animationSpec = tween(durationMillis = 320),
        label = "double_locked_scrim_alpha",
    )

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(ObsidianVoid),
    ) {
        // 1. Full-screen 2-page HorizontalPager: Page 0 = Lockscreen, Page 1 = Homescreen
        HorizontalPager(
            state = pagerState,
            beyondViewportPageCount = 1,
            modifier = Modifier
                .fillMaxSize()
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

        // 2. Subtle locked scrim (non-blocking for HorizontalPager swipes)
        if (lockedScrimAlpha > 0.005f) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = lockedScrimAlpha)),
            )
        }

        // Soft bottom gradient for clean contrast behind bottom controls
        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .height(260.dp)
                .background(
                    Brush.verticalGradient(
                        colors = listOf(
                            Color.Transparent,
                            Color.Black.copy(alpha = 0.72f),
                        ),
                    ),
                ),
        )

        // 3. Top Bar: circular translucent Back button at top-left
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .align(Alignment.TopStart)
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 16.dp, vertical = 12.dp),
        ) {
            IconButton(
                onClick = onBack,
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
        }

        // 4. Lower-center primary CTA + Bottom Bar (page indicator pill + 3 circular action buttons)
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 24.dp, vertical = 18.dp),
        ) {
            // Single prominent pill button: Unlock Wallpaper (locked) -> Apply Double Wallpaper (unlocked)
            AnimatedContent(
                targetState = isUnlocked,
                transitionSpec = {
                    fadeIn(tween(220)) togetherWith fadeOut(tween(180))
                },
                label = "double_primary_cta",
            ) { unlocked ->
                if (!unlocked) {
                    Button(
                        onClick = {
                            if (!isProcessing) {
                                onRequestUnlock { isUnlocked = true }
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
                            .height(54.dp)
                            .testTag("double_detail_unlock_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.PlayCircle,
                            contentDescription = null,
                            tint = InkWhite,
                            modifier = Modifier.size(20.dp),
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Text(
                            text = stringResource(id = R.string.double_unlock_wallpaper),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 0.3.sp,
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
                            .height(54.dp)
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

            Spacer(modifier = Modifier.height(18.dp))

            // Page indicator pill ("1/2 • Lockscreen" or "2/2 • Homescreen")
            val indicatorText = if (pagerState.currentPage == 0) {
                stringResource(id = R.string.double_page_lockscreen)
            } else {
                stringResource(id = R.string.double_page_homescreen)
            }
            Surface(
                shape = RoundedCornerShape(50),
                color = Color.Black.copy(alpha = 0.55f),
                modifier = Modifier
                    .border(1.dp, Color.White.copy(alpha = 0.18f), RoundedCornerShape(50))
                    .clip(RoundedCornerShape(50))
                    .clickable {
                        val nextPage = if (pagerState.currentPage == 0) 1 else 0
                        coroutineScope.launch {
                            pagerState.animateScrollToPage(nextPage)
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

            Spacer(modifier = Modifier.height(16.dp))

            // 3 circular action buttons: Download, Favorite, Share
            Row(
                horizontalArrangement = Arrangement.spacedBy(26.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                DoubleCircularActionButton(
                    icon = Icons.Rounded.Download,
                    contentDescription = stringResource(id = R.string.double_download_cd),
                    tint = InkWhite,
                    enabled = !isProcessing,
                    testTag = "double_detail_download_button",
                    onClick = {
                        if (!isUnlocked) {
                            onRequestUnlock {
                                isUnlocked = true
                                onDownloadDoubleWallpaper(item)
                            }
                        } else {
                            onDownloadDoubleWallpaper(item)
                        }
                    },
                )

                DoubleCircularActionButton(
                    icon = if (isFavorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                    contentDescription = stringResource(id = R.string.double_favorite_cd),
                    tint = if (isFavorite) CrimsonBlade else InkWhite,
                    enabled = !isProcessing,
                    testTag = "double_detail_favorite_button",
                    onClick = { onToggleFavorite(item) },
                )

                DoubleCircularActionButton(
                    icon = Icons.Rounded.Share,
                    contentDescription = stringResource(id = R.string.double_share_cd),
                    tint = InkWhite,
                    enabled = !isProcessing,
                    testTag = "double_detail_share_button",
                    onClick = {
                        val shareText = buildString {
                            append("${item.title} (${item.series}) — Double Wallpaper\n")
                            append("Lockscreen: ${item.lockFullUrl}\n")
                            append("Homescreen: ${item.homeFullUrl}")
                        }
                        val shareIntent = Intent(Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(Intent.EXTRA_SUBJECT, item.title)
                            putExtra(Intent.EXTRA_TEXT, shareText)
                        }
                        runCatching {
                            context.startActivity(Intent.createChooser(shareIntent, "Share Double Wallpaper"))
                        }
                    },
                )
            }
        }

        // 5. Progress overlay while downloading / applying Double Wallpaper
        if (isProcessing) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.68f))
                    .clickable(enabled = false, onClick = {}),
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

    val thumbRequest = remember(fallbackThumbUrl) {
        ImageRequest.Builder(context)
            .data(fallbackThumbUrl.ifBlank { fullUrl })
            .scale(Scale.FILL)
            .precision(Precision.INEXACT)
            .memoryCachePolicy(CachePolicy.ENABLED)
            .diskCachePolicy(CachePolicy.ENABLED)
            .crossfade(false)
            .build()
    }
    val fullRequest = remember(fullUrl) {
        ImageRequest.Builder(context)
            .data(fullUrl)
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
        // Instant cached thumbnail layer underneath so swipe transitions never flash blank
        AsyncImage(
            model = thumbRequest,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(),
        )

        // Crisp full-resolution artwork layer using Coil Hardware Bitmap (no allowHardware(false))
        AsyncImage(
            model = fullRequest,
            contentDescription = contentDescription,
            contentScale = ContentScale.Crop,
            onState = { state ->
                isHighResLoading = state is AsyncImagePainter.State.Loading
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
                    .padding(top = 18.dp, end = 16.dp)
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

@Composable
private fun DoubleCircularActionButton(
    icon: ImageVector,
    contentDescription: String,
    tint: Color,
    enabled: Boolean,
    testTag: String,
    onClick: () -> Unit,
) {
    IconButton(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier
            .size(52.dp)
            .clip(CircleShape)
            .background(Color.Black.copy(alpha = 0.52f))
            .border(1.dp, Color.White.copy(alpha = 0.2f), CircleShape)
            .testTag(testTag),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = tint,
            modifier = Modifier.size(24.dp),
        )
    }
}
