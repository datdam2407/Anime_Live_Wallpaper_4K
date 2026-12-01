package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.PlayCircle
import androidx.compose.material.icons.rounded.Wallpaper
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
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
import coil.compose.AsyncImagePainter
import coil.request.CachePolicy
import coil.request.ImageRequest
import coil.size.Precision
import coil.size.Scale
import com.example.domain.model.MatchingWallpaperItem
import com.example.ui.theme.CrimsonBlade
import com.example.ui.theme.HairlineBorder
import com.example.ui.theme.InkMuted
import com.example.ui.theme.InkWhite
import com.example.ui.theme.ObsidianSurfaceElevated
import com.example.ui.theme.ObsidianVoid
import com.kuroanimelivewallpapers.app.R
import kotlinx.coroutines.launch

@Composable
fun MatchingDetailScreen(
    item: MatchingWallpaperItem?,
    isProcessing: Boolean,
    processingLabel: String?,
    onBack: () -> Unit,
    onApplyThisPart: (MatchingWallpaperItem, Int) -> Unit,
    onDownloadPartWithAd: (MatchingWallpaperItem, Int) -> Unit,
    favoriteIds: Set<String> = emptySet(),
    onToggleFavorite: (MatchingWallpaperItem, Int) -> Unit = { _, _ -> },
    modifier: Modifier = Modifier,
) {
    val coroutineScope = rememberCoroutineScope()

    BackHandler {
        if (!isProcessing) {
            onBack()
        }
    }

    val safeParts = remember(item?.parts) {
        item?.parts.orEmpty().filter { it.thumbUrl.isNotBlank() || it.fullUrl.isNotBlank() }
    }

    if (item == null || safeParts.isEmpty()) {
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
                    .testTag("matching_detail_back_button"),
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                    contentDescription = stringResource(id = R.string.matching_back_cd),
                    tint = InkWhite,
                )
            }
            Text(
                text = "Matching wallpaper not found.",
                style = MaterialTheme.typography.bodyLarge,
                color = InkMuted,
                modifier = Modifier.align(Alignment.Center),
            )
        }
        return
    }

    val pagerState = rememberPagerState(initialPage = 0, pageCount = { safeParts.size })
    val currentPage = pagerState.currentPage.coerceIn(0, (safeParts.size - 1).coerceAtLeast(0))
    val currentPart = safeParts.getOrNull(currentPage) ?: safeParts.first()
    val isCurrentPartFavorite = item.isFavoritedIn(favoriteIds)

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(ObsidianVoid),
    ) {
        // 1. Full-screen HorizontalPager across all phones (Phone 1, Phone 2, Phone 3)
        HorizontalPager(
            state = pagerState,
            beyondViewportPageCount = 1,
            key = { page -> "${item.id}_part_$page" },
            modifier = Modifier
                .fillMaxSize()
                .testTag("matching_detail_pager"),
        ) { page ->
            val part = safeParts.getOrNull(page) ?: return@HorizontalPager
            MatchingFullScreenArtworkPage(
                fullUrl = part.fullUrl.ifBlank { part.thumbUrl },
                fallbackThumbUrl = part.thumbUrl.ifBlank { part.fullUrl },
                contentDescription = "${item.title} ${part.label}",
            )
        }

        // Top subtle readability scrim
        Box(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .height(120.dp)
                .background(
                    Brush.verticalGradient(
                        colors = listOf(
                            Color.Black.copy(alpha = 0.58f),
                            Color.Transparent,
                        ),
                    ),
                ),
        )

        // Bottom readability scrim behind action controls
        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .height(250.dp)
                .background(
                    Brush.verticalGradient(
                        colors = listOf(
                            Color.Transparent,
                            Color.Black.copy(alpha = 0.84f),
                        ),
                    ),
                ),
        )

        // 2. Top Bar (statusBarsPadding): Translucent circular Back button + centered "${part.label} • ${page + 1}/${parts.size}" pill + Favorite button
        Box(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .statusBarsPadding()
                .displayCutoutPadding()
                .padding(horizontal = 16.dp, vertical = 12.dp),
        ) {
            IconButton(
                onClick = { if (!isProcessing) onBack() },
                enabled = !isProcessing,
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .size(48.dp)
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.48f))
                    .border(1.dp, Color.White.copy(alpha = 0.18f), CircleShape)
                    .testTag("matching_detail_back_button"),
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                    contentDescription = stringResource(id = R.string.matching_back_cd),
                    tint = InkWhite,
                    modifier = Modifier.size(22.dp),
                )
            }

            Surface(
                shape = RoundedCornerShape(50),
                color = Color.Black.copy(alpha = 0.56f),
                modifier = Modifier
                    .align(Alignment.Center)
                    .border(1.dp, Color.White.copy(alpha = 0.20f), RoundedCornerShape(50))
                    .clip(RoundedCornerShape(50))
                    .clickable {
                        if (pagerState.pageCount > 0) {
                            val nextPage = (currentPage + 1) % pagerState.pageCount
                            coroutineScope.launch {
                                pagerState.animateScrollToPage(nextPage.coerceIn(0, pagerState.pageCount - 1))
                            }
                        }
                    }
                    .testTag("matching_detail_part_pill"),
            ) {
                Text(
                    text = "${currentPart.label} • ${currentPage + 1}/${safeParts.size}",
                    color = InkWhite,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }

            IconButton(
                onClick = { if (!isProcessing) onToggleFavorite(item, currentPage) },
                enabled = !isProcessing,
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .size(48.dp)
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.48f))
                    .border(1.dp, Color.White.copy(alpha = 0.18f), CircleShape)
                    .testTag("matching_detail_favorite_button"),
            ) {
                Icon(
                    imageVector = if (isCurrentPartFavorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                    contentDescription = if (isCurrentPartFavorite) "Remove favorite" else "Save favorite",
                    tint = if (isCurrentPartFavorite) CrimsonBlade else InkWhite,
                    modifier = Modifier.size(22.dp),
                )
            }
        }

        // 3. Bottom Action Bar (navigationBarsPadding): Primary "Apply This" + Secondary row ("Share to Friend" & "Download")
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 18.dp),
        ) {
            // Compact page indicator dots
            Row(
                horizontalArrangement = Arrangement.spacedBy(7.dp),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(bottom = 12.dp),
            ) {
                repeat(safeParts.size) { index ->
                    val active = index == currentPage
                    Box(
                        modifier = Modifier
                            .height(6.dp)
                            .width(if (active) 22.dp else 6.dp)
                            .clip(CircleShape)
                            .background(
                                if (active) CrimsonBlade else Color.White.copy(alpha = 0.42f),
                            ),
                    )
                }
            }

            // Primary CTA: Apply This
            Button(
                onClick = {
                    if (!isProcessing) {
                        onApplyThisPart(item, currentPage)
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
                contentPadding = PaddingValues(horizontal = 24.dp, vertical = 14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(54.dp)
                    .testTag("matching_detail_apply_button"),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Wallpaper,
                    contentDescription = null,
                    tint = InkWhite,
                    modifier = Modifier.size(20.dp),
                )
                Spacer(modifier = Modifier.width(10.dp))
                Text(
                    text = stringResource(id = R.string.matching_apply_this),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 0.3.sp,
                )
            }

            Spacer(modifier = Modifier.height(10.dp))

            // Secondary Action: Full-width Download (with Rewarded AD badge)
            OutlinedButton(
                onClick = {
                    if (!isProcessing) {
                        onDownloadPartWithAd(item, currentPage)
                    }
                },
                enabled = !isProcessing,
                shape = RoundedCornerShape(50),
                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.24f)),
                colors = ButtonDefaults.outlinedButtonColors(
                    containerColor = Color.Black.copy(alpha = 0.56f),
                    contentColor = InkWhite,
                    disabledContainerColor = Color.Black.copy(alpha = 0.35f),
                    disabledContentColor = InkWhite.copy(alpha = 0.55f),
                ),
                contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp)
                    .testTag("matching_detail_download_button"),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Download,
                    contentDescription = null,
                    tint = InkWhite,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = stringResource(id = R.string.matching_download),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(modifier = Modifier.width(8.dp))
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = CrimsonBlade.copy(alpha = 0.28f),
                    modifier = Modifier.border(
                        0.7.dp,
                        CrimsonBlade.copy(alpha = 0.72f),
                        RoundedCornerShape(6.dp),
                    ),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                        modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.PlayCircle,
                            contentDescription = null,
                            tint = InkWhite,
                            modifier = Modifier.size(10.dp),
                        )
                        Text(
                            text = stringResource(id = R.string.setup_wallpaper_ad_badge),
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontSize = 9.sp,
                                fontWeight = FontWeight.ExtraBold,
                            ),
                            color = InkWhite,
                        )
                    }
                }
            }
        }

        // 4. Progress overlay while preparing share file or saving to Gallery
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
                        text = processingLabel ?: "Preparing wallpaper…",
                        style = MaterialTheme.typography.bodyMedium,
                        color = InkWhite,
                        fontWeight = FontWeight.SemiBold,
                        textAlign = TextAlign.Center,
                    )
                }
            }
        }
    }
}

@Composable
private fun MatchingFullScreenArtworkPage(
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
        if (!isHighResLoaded) {
            AsyncImage(
                model = thumbRequest,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }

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
