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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.request.CachePolicy
import coil.request.ImageRequest
import coil.size.Precision
import coil.size.Scale
import com.example.domain.model.AppWallpaper
import com.example.domain.model.DoubleWallpaperItem
import com.example.domain.model.MatchingPart
import com.example.domain.model.MatchingWallpaperItem

internal val FavBgCanvas = Color(0xFF0A0A0F)
internal val FavSurface = Color(0xFF15151F)
internal val FavActionBarBg = Color(0xFF12121B)
internal val FavBorder = Color(0xFF252536)
internal val FavCrimson = Color(0xFFE11D48)
internal val FavTextPrimary = Color(0xFFF4F4F8)
internal val FavTextChipUnselected = Color(0xFFD4D4E4)
internal val FavTextMuted = Color(0xFF8E8EA6)
private val FavPhoneBackdrop = Color(0xFF0D0D14)
private val FavBadgeBg = Color(0xCC0A0A0F)
private val FavLiveDot = Color(0xFFFF3B30)
private val FavSpatialTint = Color(0xFF38BDF8)
private val FavAiTint = Color(0xFFF472B6)
private val FavLockDot = Color(0xFFFBBF24)

@Composable
internal fun MatchingFavoriteCarouselCard(
    wallpaper: AppWallpaper,
    resolvedMatching: MatchingWallpaperItem?,
    isSelectionMode: Boolean,
    isSelected: Boolean,
    onClick: () -> Unit,
    onRemoveSingle: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val parts = remember(wallpaper.id, wallpaper.thumbnailUrl, wallpaper.extraUrlsCsv, resolvedMatching) {
        resolvedMatching?.parts?.takeIf { it.isNotEmpty() }
            ?: MatchingWallpaperItem.parsePartsFromFavorite(wallpaper)
    }
    val partCount = maxOf(resolvedMatching?.phoneCount ?: parts.size, parts.size, 2)
    val badgeText = if (partCount >= 3) "3P" else "2P"
    val displayTitle = resolvedMatching?.title?.ifBlank { wallpaper.title } ?: wallpaper.title
    val subtitleText = if (partCount >= 3) "3 Phones · Lockscreen" else "2 Phones · Lockscreen"
    val cardWidth = if (partCount >= 3) 268.dp else 240.dp

    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(18.dp),
        color = FavSurface,
        border = BorderStroke(
            width = if (isSelectionMode && isSelected) 2.dp else 1.dp,
            color = if (isSelectionMode && isSelected) FavCrimson else FavBorder,
        ),
        modifier = modifier
            .width(cardWidth)
            .testTag("favorite_matching_carousel_${wallpaper.id}"),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            MatchingPreviewCanvas(
                parts = parts,
                badgeText = badgeText,
                phoneHeight = 165.dp,
                isSelectionMode = isSelectionMode,
                isSelected = isSelected,
                onTopRightClick = if (isSelectionMode) onClick else onRemoveSingle,
                wallpaperId = wallpaper.id,
            )
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = displayTitle,
                    style = MaterialTheme.typography.titleSmall.copy(
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                    ),
                    color = FavTextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = subtitleText,
                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp),
                    color = FavTextMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
internal fun MatchingFavoriteFullCard(
    wallpaper: AppWallpaper,
    resolvedMatching: MatchingWallpaperItem?,
    isSelectionMode: Boolean,
    isSelected: Boolean,
    onClick: () -> Unit,
    onRemoveSingle: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val parts = remember(wallpaper.id, wallpaper.thumbnailUrl, wallpaper.extraUrlsCsv, resolvedMatching) {
        resolvedMatching?.parts?.takeIf { it.isNotEmpty() }
            ?: MatchingWallpaperItem.parsePartsFromFavorite(wallpaper)
    }
    val partCount = maxOf(resolvedMatching?.phoneCount ?: parts.size, parts.size, 2)
    val badgeText = if (partCount >= 3) "3P" else "2P"
    val displayTitle = resolvedMatching?.title?.ifBlank { wallpaper.title } ?: wallpaper.title
    val subtitleText = if (partCount >= 3) "3 Phones · Lockscreen" else "2 Phones · Lockscreen"

    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(18.dp),
        color = FavSurface,
        border = BorderStroke(
            width = if (isSelectionMode && isSelected) 2.dp else 1.dp,
            color = if (isSelectionMode && isSelected) FavCrimson else FavBorder,
        ),
        modifier = modifier
            .fillMaxWidth()
            .testTag("favorite_matching_full_${wallpaper.id}"),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            MatchingPreviewCanvas(
                parts = parts,
                badgeText = badgeText,
                phoneHeight = 224.dp,
                isSelectionMode = isSelectionMode,
                isSelected = isSelected,
                onTopRightClick = if (isSelectionMode) onClick else onRemoveSingle,
                wallpaperId = wallpaper.id,
            )
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = displayTitle,
                    style = MaterialTheme.typography.titleMedium.copy(
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                    ),
                    color = FavTextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = subtitleText,
                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp),
                    color = FavTextMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun MatchingPreviewCanvas(
    parts: List<MatchingPart>,
    badgeText: String,
    phoneHeight: Dp,
    isSelectionMode: Boolean,
    isSelected: Boolean,
    onTopRightClick: () -> Unit,
    wallpaperId: String,
) {
    val context = LocalContext.current
    val displayParts = remember(parts) { parts.take(3) }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 8.dp, end = 8.dp, top = 8.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(FavPhoneBackdrop)
            .padding(horizontal = 8.dp, vertical = 10.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(phoneHeight),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            displayParts.forEachIndexed { idx, part ->
                val url = part.thumbUrl.ifBlank { part.fullUrl }
                val request = remember(url) {
                    ImageRequest.Builder(context)
                        .data(url)
                        .size(360, 640)
                        .scale(Scale.FILL)
                        .precision(Precision.INEXACT)
                        .memoryCachePolicy(CachePolicy.ENABLED)
                        .diskCachePolicy(CachePolicy.ENABLED)
                        .crossfade(160)
                        .build()
                }
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color(0xFF161622))
                        .border(
                            width = 1.dp,
                            color = Color.White.copy(alpha = 0.14f),
                            shape = RoundedCornerShape(12.dp),
                        ),
                ) {
                    AsyncImage(
                        model = request,
                        contentDescription = "Matching phone ${idx + 1}",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                    // Subtle top scrim so mini lock clock stays crisp over bright/white meme wallpapers
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(34.dp)
                            .align(Alignment.TopCenter)
                            .background(
                                Brush.verticalGradient(
                                    colors = listOf(Color(0x88000000), Color.Transparent),
                                ),
                            ),
                    )
                    Column(
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .padding(top = 6.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Box(
                            modifier = Modifier
                                .width(18.dp)
                                .height(2.5.dp)
                                .clip(RoundedCornerShape(50))
                                .background(Color.Black.copy(alpha = 0.65f)),
                        )
                        Spacer(modifier = Modifier.height(3.dp))
                        Text(
                            text = "9:41",
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontSize = 9.sp,
                                fontWeight = FontWeight.Bold,
                                letterSpacing = 0.3.sp,
                            ),
                            color = Color.White.copy(alpha = 0.94f),
                        )
                    }
                }
            }
        }

        // Fixed Top-Left badge: 2P / 3P
        Surface(
            shape = RoundedCornerShape(50),
            color = FavBadgeBg,
            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.16f)),
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(4.dp),
        ) {
            Text(
                text = badgeText,
                style = MaterialTheme.typography.labelSmall.copy(
                    fontSize = 10.sp,
                    fontWeight = FontWeight.ExtraBold,
                    letterSpacing = 0.4.sp,
                ),
                color = FavTextPrimary,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
            )
        }

        // Fixed Top-Right: Heart or Selection Checkbox
        FavoriteCardTopRightAction(
            isSelectionMode = isSelectionMode,
            isSelected = isSelected,
            onClick = onTopRightClick,
            testTag = "favorite_matching_action_$wallpaperId",
            modifier = Modifier.align(Alignment.TopEnd),
        )
    }
}

@Composable
internal fun FavoriteWallpaperGridCard(
    wallpaper: AppWallpaper,
    resolvedDouble: DoubleWallpaperItem?,
    showDoubleHomeLayer: Boolean,
    isSelectionMode: Boolean,
    isSelected: Boolean,
    onClick: () -> Unit,
    onRemoveSingle: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val isDouble = remember(wallpaper) { isDoubleFavorite(wallpaper) }
    val isSpatial = remember(wallpaper) { isSpatialFavorite(wallpaper) }
    val isAi = remember(wallpaper) { isAiArtFavorite(wallpaper) }

    val cardShape = RoundedCornerShape(16.dp)
    val borderStroke = BorderStroke(
        width = if (isSelectionMode && isSelected) 2.dp else 1.dp,
        color = if (isSelectionMode && isSelected) FavCrimson else FavBorder,
    )

    Surface(
        onClick = onClick,
        shape = cardShape,
        color = FavSurface,
        border = borderStroke,
        modifier = modifier
            .fillMaxWidth()
            .aspectRatio(3f / 4f)
            .testTag("favorite_grid_card_${wallpaper.id}"),
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            if (isDouble) {
                val doubleItem = remember(wallpaper, resolvedDouble) {
                    resolvedDouble ?: DoubleWallpaperItem.fromFavoriteWallpaper(wallpaper)
                }
                val lockUrl = doubleItem?.lockThumbUrl?.ifBlank { doubleItem.lockFullUrl }
                    ?: wallpaper.thumbnailUrl.ifBlank { wallpaper.imageUrl }
                val homeUrl = doubleItem?.homeThumbUrl?.ifBlank { doubleItem.homeFullUrl }
                    ?: lockUrl

                val lockAlpha by animateFloatAsState(
                    targetValue = if (showDoubleHomeLayer) 0f else 1f,
                    animationSpec = tween(durationMillis = 480, easing = FastOutSlowInEasing),
                    label = "fav_double_lock_alpha",
                )
                val lockShiftPx by animateFloatAsState(
                    targetValue = if (showDoubleHomeLayer) -18f else 0f,
                    animationSpec = tween(durationMillis = 480, easing = FastOutSlowInEasing),
                    label = "fav_double_lock_shift",
                )

                val homeRequest = remember(homeUrl) {
                    ImageRequest.Builder(context)
                        .data(homeUrl)
                        .size(480, 640)
                        .scale(Scale.FILL)
                        .precision(Precision.INEXACT)
                        .memoryCachePolicy(CachePolicy.ENABLED)
                        .diskCachePolicy(CachePolicy.ENABLED)
                        .crossfade(false)
                        .build()
                }
                val lockRequest = remember(lockUrl) {
                    ImageRequest.Builder(context)
                        .data(lockUrl)
                        .size(480, 640)
                        .scale(Scale.FILL)
                        .precision(Precision.INEXACT)
                        .memoryCachePolicy(CachePolicy.ENABLED)
                        .diskCachePolicy(CachePolicy.ENABLED)
                        .crossfade(false)
                        .build()
                }

                // Bottom layer: Homescreen
                AsyncImage(
                    model = homeRequest,
                    contentDescription = "${wallpaper.title} homescreen",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
                // Subtle mini dock icons when revealing Homescreen
                Row(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 34.dp)
                        .graphicsLayer { alpha = (1f - lockAlpha).coerceIn(0f, 1f) * 0.78f },
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    repeat(4) {
                        Box(
                            modifier = Modifier
                                .size(11.dp)
                                .clip(RoundedCornerShape(3.5.dp))
                                .background(Color.White.copy(alpha = 0.72f)),
                        )
                    }
                }

                // Top layer: Lockscreen animated with GPU graphicsLayer
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            alpha = lockAlpha
                            translationX = lockShiftPx
                        },
                ) {
                    AsyncImage(
                        model = lockRequest,
                        contentDescription = "${wallpaper.title} lockscreen",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                    // Subtle mini lock clock
                    Column(
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .padding(top = 34.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(
                            text = "09:41",
                            style = MaterialTheme.typography.titleMedium.copy(
                                fontSize = 18.sp,
                                fontWeight = FontWeight.ExtraBold,
                                letterSpacing = 0.8.sp,
                            ),
                            color = Color.White.copy(alpha = 0.90f),
                        )
                    }
                }
            } else {
                val thumbUrl = wallpaper.thumbnailUrl.ifBlank { wallpaper.imageUrl }
                val request = remember(thumbUrl) {
                    ImageRequest.Builder(context)
                        .data(thumbUrl)
                        .size(480, 640)
                        .scale(Scale.FILL)
                        .precision(Precision.INEXACT)
                        .memoryCachePolicy(CachePolicy.ENABLED)
                        .diskCachePolicy(CachePolicy.ENABLED)
                        .crossfade(180)
                        .build()
                }
                AsyncImage(
                    model = request,
                    contentDescription = wallpaper.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            }

            // Selection dim scrim when selected
            if (isSelectionMode && isSelected) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(FavCrimson.copy(alpha = 0.14f)),
                )
            }

            // Bottom smooth gradient + 1-line bold white title
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(68.dp)
                    .align(Alignment.BottomCenter)
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(Color.Transparent, Color(0xE00A0A0F)),
                        ),
                    ),
                contentAlignment = Alignment.BottomStart,
            ) {
                Text(
                    text = wallpaper.title.ifBlank { wallpaper.animeSeries.ifBlank { "Wallpaper" } },
                    style = MaterialTheme.typography.labelLarge.copy(
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                    ),
                    color = FavTextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp, vertical = 10.dp),
                )
            }

            // Fixed Top-Left Type Badge
            FavoriteTypeBadge(
                isLive = wallpaper.isLive,
                isSpatial = isSpatial,
                isDouble = isDouble,
                showDoubleHome = showDoubleHomeLayer,
                isAiArt = isAi,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(8.dp),
            )

            // Fixed Top-Right: Heart or Selection Checkbox
            FavoriteCardTopRightAction(
                isSelectionMode = isSelectionMode,
                isSelected = isSelected,
                onClick = if (isSelectionMode) onClick else onRemoveSingle,
                testTag = "favorite_grid_action_${wallpaper.id}",
                modifier = Modifier.align(Alignment.TopEnd),
            )
        }
    }
}

@Composable
private fun FavoriteTypeBadge(
    isLive: Boolean,
    isSpatial: Boolean,
    isDouble: Boolean,
    showDoubleHome: Boolean,
    isAiArt: Boolean,
    modifier: Modifier = Modifier,
) {
    Surface(
        shape = RoundedCornerShape(50),
        color = FavBadgeBg,
        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.15f)),
        modifier = modifier,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            when {
                isLive -> {
                    Box(
                        modifier = Modifier
                            .size(6.dp)
                            .clip(CircleShape)
                            .background(FavLiveDot),
                    )
                    Text(
                        text = "LIVE",
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontSize = 10.sp,
                            fontWeight = FontWeight.ExtraBold,
                            letterSpacing = 0.4.sp,
                        ),
                        color = FavTextPrimary,
                    )
                }
                isSpatial -> {
                    Text(
                        text = "✦ 3D",
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontSize = 10.sp,
                            fontWeight = FontWeight.ExtraBold,
                            letterSpacing = 0.4.sp,
                        ),
                        color = FavSpatialTint,
                    )
                }
                isDouble -> {
                    Box(
                        modifier = Modifier
                            .size(6.dp)
                            .clip(CircleShape)
                            .background(if (showDoubleHome) FavCrimson else FavLockDot),
                    )
                    Text(
                        text = if (showDoubleHome) "HOME" else "LOCK",
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontSize = 10.sp,
                            fontWeight = FontWeight.ExtraBold,
                            letterSpacing = 0.4.sp,
                        ),
                        color = FavTextPrimary,
                    )
                }
                isAiArt -> {
                    Text(
                        text = "✦ AI",
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontSize = 10.sp,
                            fontWeight = FontWeight.ExtraBold,
                            letterSpacing = 0.4.sp,
                        ),
                        color = FavAiTint,
                    )
                }
                else -> {
                    Text(
                        text = "4K",
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontSize = 10.sp,
                            fontWeight = FontWeight.ExtraBold,
                            letterSpacing = 0.4.sp,
                        ),
                        color = FavTextPrimary,
                    )
                }
            }
        }
    }
}

@Composable
private fun FavoriteCardTopRightAction(
    isSelectionMode: Boolean,
    isSelected: Boolean,
    onClick: () -> Unit,
    testTag: String,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .size(48.dp)
            .clip(CircleShape)
            .clickable(onClick = onClick)
            .testTag(testTag),
        contentAlignment = Alignment.Center,
    ) {
        if (isSelectionMode) {
            Box(
                modifier = Modifier
                    .size(26.dp)
                    .clip(CircleShape)
                    .background(if (isSelected) FavCrimson else Color.Black.copy(alpha = 0.55f))
                    .border(
                        width = if (isSelected) 0.dp else 1.5.dp,
                        color = if (isSelected) Color.Transparent else Color(0xFFB4B4C8),
                        shape = CircleShape,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                if (isSelected) {
                    Icon(
                        imageVector = Icons.Rounded.Check,
                        contentDescription = "Selected",
                        tint = Color.White,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
        } else {
            Box(
                modifier = Modifier
                    .size(32.dp)
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.55f))
                    .border(
                        width = 1.dp,
                        color = Color.White.copy(alpha = 0.14f),
                        shape = CircleShape,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Rounded.Favorite,
                    contentDescription = "Remove from favorites",
                    tint = FavCrimson,
                    modifier = Modifier.size(17.dp),
                )
            }
        }
    }
}
