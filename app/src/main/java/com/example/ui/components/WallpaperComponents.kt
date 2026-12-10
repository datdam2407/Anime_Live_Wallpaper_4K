package com.example.ui.components




import android.util.Log
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import com.example.ui.theme.KuroIcons
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kuroanimelivewallpapers.app.BuildConfig
import com.kuroanimelivewallpapers.app.R
import coil.compose.AsyncImage
import coil.request.CachePolicy
import coil.request.ImageRequest
import coil.size.Precision
import coil.size.Scale
import com.example.domain.model.AppWallpaper
import com.example.domain.model.RatioFilter
import com.example.domain.model.ResolutionTier
import com.example.domain.model.SortOption
import com.example.domain.model.WallpaperFilter
import com.example.ui.theme.CrimsonBlade
import com.example.ui.theme.CyberCyan
import com.example.ui.theme.ElectricViolet
import com.example.ui.theme.HairlineBorder
import com.example.ui.theme.InkMuted
import com.example.ui.theme.InkWhite
import com.example.ui.theme.ObsidianSurface
import com.example.ui.theme.ObsidianSurfaceElevated
import com.example.ui.theme.ObsidianSurfaceHighest
import com.example.ui.theme.PremiumGold
import com.example.ui.theme.PremiumGoldDeep
import com.example.ui.theme.PremiumGoldLight
import com.example.ui.theme.PremiumGoldSurface
import com.example.ui.theme.SilverDeep
import com.example.ui.theme.SilverLight
import com.example.ui.theme.SilverMetallic




val PremiumGoldBorderBrush: Brush = Brush.linearGradient(
    colors = listOf(PremiumGoldLight, PremiumGold, PremiumGoldDeep, PremiumGold),
)




val SilverBorderBrush: Brush = Brush.linearGradient(
    colors = listOf(SilverLight, SilverMetallic, SilverDeep, SilverMetallic),
)




private val CardRoundedShape = RoundedCornerShape(14.dp)
private val BadgePillShape = RoundedCornerShape(50)
private val PortraitFramingAlignment = BiasAlignment(0f, -0.25f)
private val ShimmerGradientColors = listOf(
    ObsidianSurfaceElevated,
    ObsidianSurfaceHighest,
    ObsidianSurfaceElevated,
)




@Composable
fun PremiumGoldBadge(
    label: String = "PREMIUM",
    compact: Boolean = false,
    modifier: Modifier = Modifier,
) {
    Surface(
        color = PremiumGoldSurface.copy(alpha = 0.90f),
        shape = RoundedCornerShape(50),
        border = BorderStroke(1.dp, PremiumGoldBorderBrush),
        shadowElevation = if (compact) 0.dp else 4.dp,
        modifier = modifier,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(
                horizontal = if (compact) 5.5.dp else 8.dp,
                vertical = if (compact) 2.5.dp else 4.dp,
            ),
        ) {
            Image(
                painter = painterResource(id = R.drawable.ic_premium_crown),
                contentDescription = "Premium",
                contentScale = ContentScale.Fit,
                modifier = Modifier.size(
                    width = if (compact) 14.dp else 18.dp,
                    height = if (compact) 10.dp else 13.dp,
                ),
            )
            Spacer(modifier = Modifier.width(if (compact) 3.dp else 4.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall.copy(
                    fontSize = if (compact) 8.sp else 9.5.sp,
                    fontWeight = FontWeight.ExtraBold,
                    letterSpacing = 0.6.sp,
                ),
                color = PremiumGoldLight,
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}




/**
 * Builds the ordered image load candidate list (`url to bypassDiskCache`) for a Home grid card:
 * - Static 4K Artworks (`!isLive`): prioritizes lightweight [AppWallpaper.thumbnailUrl] first for
 *   fast scrolling and low RAM/bandwidth, falling back to [AppWallpaper.imageUrl] if needed.
 * - Live Wallpapers (`isLive`): uses R2 static thumbnail images (`thumbnailUrl` / non-MP4 `imageUrl`)
 *   exclusively so grid scrolling never downloads full MP4s or invokes `MediaMetadataRetriever`.
 */
internal fun resolveCardImageCandidates(
    wallpaper: AppWallpaper,
    compactMode: Boolean = false,
): List<Pair<String, Boolean>> = buildList {
    val thumbUrl = wallpaper.thumbnailUrl.trim()
    val fullUrl = wallpaper.imageUrl.trim()
    val isFullStaticImage = fullUrl.isNotBlank() &&
            !fullUrl.substringBefore('?').lowercase().endsWith(".mp4")
    val allowFullFallback = !compactMode || thumbUrl.isBlank()




    if (!wallpaper.isLive) {
        if (thumbUrl.isNotBlank()) {
            add(thumbUrl to false)
        }
        if (allowFullFallback && isFullStaticImage && fullUrl != thumbUrl) {
            add(fullUrl to false)
        }
        if (thumbUrl.isNotBlank()) {
            add(thumbUrl to true)
        }
        if (allowFullFallback && isFullStaticImage && fullUrl != thumbUrl) {
            add(fullUrl to true)
        }
    } else {
        if (thumbUrl.isNotBlank()) {
            add(thumbUrl to false)
            add(thumbUrl to true)
        }
        if (allowFullFallback && isFullStaticImage && fullUrl != thumbUrl) {
            add(fullUrl to false)
            add(fullUrl to true)
        }
    }
}




/**
 * Uniform 9:16 portrait grid card used across Discover, Artworks, Live, AI Art, Rating,
 * Collection, and Favorites. Avoids SubcomposeLayout (`BoxWithConstraints`) and uses fixed
 * 360x640 / 540x960 Coil cache keys for 100% cache hit rates and 60-120fps scrolling.
 */
@Composable
fun WallpaperStaggeredCard(
    wallpaper: AppWallpaper,
    staggeredRatio: Float = 9f / 16f,
    isFavorite: Boolean = wallpaper.isFavorite,
    compactMode: Boolean = false,
    sharedShimmerOffset: State<Float>? = null,
    onClick: () -> Unit,
    onToggleFavorite: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current




    var isLoading by remember(wallpaper.id, wallpaper.imageUrl, wallpaper.thumbnailUrl) { mutableStateOf(true) }
    var fallbackStage by remember(wallpaper.id, wallpaper.imageUrl, wallpaper.thumbnailUrl) { mutableIntStateOf(0) }
    var fallbackFailed by remember(wallpaper.id, wallpaper.imageUrl, wallpaper.thumbnailUrl) { mutableStateOf(false) }




    val loadCandidates = remember(
        wallpaper.id,
        wallpaper.imageUrl,
        wallpaper.thumbnailUrl,
        wallpaper.isLive,
        compactMode,
    ) {
        resolveCardImageCandidates(wallpaper, compactMode = compactMode)
    }
    val currentCandidate = loadCandidates.getOrNull(fallbackStage)
    val activeUrl = currentCandidate?.first.orEmpty()
    val bypassDiskCache = currentCandidate?.second == true




    val targetWidthPx = if (compactMode) 360 else 540
    val targetHeightPx = if (compactMode) 640 else 960




    Box(
        modifier = modifier
            .fillMaxWidth()
            .aspectRatio(9f / 16f)
            .clip(CardRoundedShape)
            .background(ObsidianSurfaceElevated)
            .then(
                if (wallpaper.isLive) {
                    Modifier.border(if (compactMode) 1.dp else 1.3.dp, PremiumGoldBorderBrush, CardRoundedShape)
                } else {
                    Modifier.border(if (compactMode) 0.8.dp else 1.2.dp, SilverBorderBrush, CardRoundedShape)
                },
            )
            .clickable(onClick = onClick)
            .testTag("wallpaper_card_${wallpaper.id}"),
    ) {
        val imageRequest = remember(
            activeUrl,
            bypassDiskCache,
            targetWidthPx,
            targetHeightPx,
        ) {
            ImageRequest.Builder(context)
                .data(activeUrl)
                .size(targetWidthPx, targetHeightPx)
                .precision(Precision.INEXACT)
                .scale(Scale.FILL)
                .memoryCachePolicy(if (bypassDiskCache) CachePolicy.WRITE_ONLY else CachePolicy.ENABLED)
                .diskCachePolicy(if (bypassDiskCache) CachePolicy.WRITE_ONLY else CachePolicy.ENABLED)
                .crossfade(160)
                .build()
        }




        if (isLoading && !fallbackFailed && activeUrl.isNotBlank()) {
            ShimmerBox(
                sharedOffsetState = sharedShimmerOffset,
                modifier = Modifier.fillMaxSize(),
            )
        }




        if (fallbackFailed || activeUrl.isBlank()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(ObsidianSurfaceHighest)
                    .padding(if (compactMode) 8.dp else 12.dp),
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Icon(
                        imageVector = KuroIcons.Image,
                        contentDescription = null,
                        tint = InkMuted,
                        modifier = Modifier.size(if (compactMode) 22.dp else 30.dp),
                    )
                    Text(
                        text = wallpaper.title.ifBlank { wallpaper.animeSeries },
                        style = MaterialTheme.typography.labelSmall,
                        color = InkMuted,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        } else {
            AsyncImage(
                model = imageRequest,
                contentDescription = "${wallpaper.title} wallpaper thumbnail",
                contentScale = ContentScale.Crop,
                alignment = PortraitFramingAlignment,
                filterQuality = if (compactMode) FilterQuality.Medium else FilterQuality.High,
                onSuccess = { isLoading = false },
                onError = { errorState ->
                    if (BuildConfig.DEBUG) {
                        runCatching {
                            Log.e(
                                "COIL_IMAGE_ERROR",
                                "Grid image load failed stage=fallbackStageid={wallpaper.id} live=wallpaper.isLivebypassCache=bypassDiskCache",
                                errorState.result.throwable,
                            )
                        }
                    }
                    if (fallbackStage + 1 < loadCandidates.size) {
                        fallbackStage += 1
                    } else {
                        isLoading = false
                        fallbackFailed = true
                    }
                },
                modifier = Modifier.fillMaxSize(),
            )
        }




        // Compact red-dot "Live" pill badge at top-left for Live wallpapers
        if (wallpaper.isLive) {
            Surface(
                color = Color.Black.copy(alpha = 0.68f),
                shape = BadgePillShape,
                border = BorderStroke(0.8.dp, Color.White.copy(alpha = 0.22f)),
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(if (compactMode) 5.dp else 8.dp)
                    .testTag("card_live_badge_${wallpaper.id}"),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(if (compactMode) 3.dp else 4.dp),
                    modifier = Modifier.padding(
                        horizontal = if (compactMode) 5.dp else 8.dp,
                        vertical = if (compactMode) 2.dp else 3.dp,
                    ),
                ) {
                    Box(
                        modifier = Modifier
                            .size(if (compactMode) 5.dp else 6.dp)
                            .clip(CircleShape)
                            .background(Color(0xFFFF3B30)),
                    )
                    Text(
                        text = "Live",
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontSize = if (compactMode) 8.5.sp else 10.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 0.2.sp,
                        ),
                        color = InkWhite,
                        maxLines = 1,
                    )
                }
            }
        }




        // Compact "3D", "Double", or "Matching" pill badge at top-right when applicable
        val badgeType = remember(wallpaper.id, wallpaper.isLive, wallpaper.category, wallpaper.tags) {
            when {
                wallpaper.id.startsWith("spatial_") -> 1
                !wallpaper.isLive && wallpaper.id.startsWith("matching_") -> 3
                !wallpaper.isLive && (
                        wallpaper.id.startsWith("double_") ||
                                wallpaper.id.startsWith("dbl_") ||
                                (wallpaper.tags.any { it.equals("lockscreen", ignoreCase = true) } &&
                                        wallpaper.tags.any { it.equals("homescreen", ignoreCase = true) }) ||
                                wallpaper.category.equals("Double", ignoreCase = true)
                        ) -> 2
                else -> 0
            }
        }
        if (badgeType == 1) {
            Surface(
                color = Color.Black.copy(alpha = 0.68f),
                shape = BadgePillShape,
                border = BorderStroke(0.8.dp, CyberCyan.copy(alpha = 0.55f)),
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(if (compactMode) 5.dp else 8.dp)
                    .testTag("card_spatial_badge_${wallpaper.id}"),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(if (compactMode) 2.dp else 3.dp),
                    modifier = Modifier.padding(
                        horizontal = if (compactMode) 5.dp else 7.dp,
                        vertical = if (compactMode) 2.dp else 3.dp,
                    ),
                ) {
                    Icon(
                        imageVector = KuroIcons.Layers,
                        contentDescription = "3D Spatial wallpaper",
                        tint = CyberCyan,
                        modifier = Modifier.size(if (compactMode) 9.dp else 11.dp),
                    )
                    Text(
                        text = "3D",
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontSize = if (compactMode) 8.5.sp else 10.sp,
                            fontWeight = FontWeight.ExtraBold,
                            letterSpacing = 0.3.sp,
                        ),
                        color = InkWhite,
                        maxLines = 1,
                    )
                }
            }
        } else if (badgeType == 2 || badgeType == 3) {
            val badgeLabel = if (badgeType == 2) "Double" else "Matching"
            val badgeAccent = if (badgeType == 2) PremiumGold else CrimsonBlade
            Surface(
                color = Color.Black.copy(alpha = 0.68f),
                shape = BadgePillShape,
                border = BorderStroke(0.8.dp, badgeAccent.copy(alpha = 0.55f)),
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(if (compactMode) 5.dp else 8.dp)
                    .testTag("card_type_badge_${wallpaper.id}"),
            ) {
                Text(
                    text = badgeLabel,
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontSize = if (compactMode) 8.sp else 9.5.sp,
                        fontWeight = FontWeight.ExtraBold,
                        letterSpacing = 0.2.sp,
                    ),
                    color = InkWhite,
                    maxLines = 1,
                    modifier = Modifier.padding(
                        horizontal = if (compactMode) 5.5.dp else 7.5.dp,
                        vertical = if (compactMode) 2.dp else 3.dp,
                    ),
                )
            }
        }




        if (compactMode) {
            Box(
                contentAlignment = Alignment.BottomEnd,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .size(48.dp)
                    .clickable(onClick = onToggleFavorite)
                    .padding(5.dp)
                    .testTag("card_favorite_${wallpaper.id}"),
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(26.dp)
                        .clip(CircleShape)
                        .background(Color.Black.copy(alpha = 0.46f)),
                ) {
                    Icon(
                        imageVector = if (isFavorite) {
                            Icons.Rounded.Favorite
                        } else {
                            Icons.Rounded.FavoriteBorder
                        },
                        contentDescription = if (isFavorite) {
                            "Remove from favorites"
                        } else {
                            "Save to favorites"
                        },
                        tint = if (isFavorite) CrimsonBlade else InkWhite.copy(alpha = 0.92f),
                        modifier = Modifier.size(14.dp),
                    )
                }
            }
        } else {
            IconButton(
                onClick = onToggleFavorite,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(6.dp)
                    .size(48.dp)
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.42f))
                    .testTag("card_favorite_${wallpaper.id}"),
            ) {
                Icon(
                    imageVector = if (isFavorite) {
                        Icons.Rounded.Favorite
                    } else {
                        Icons.Rounded.FavoriteBorder
                    },
                    contentDescription = if (isFavorite) {
                        "Remove from favorites"
                    } else {
                        "Save to favorites"
                    },
                    tint = if (isFavorite) CrimsonBlade else InkWhite.copy(alpha = 0.92f),
                    modifier = Modifier.size(20.dp),
                )
            }
        }
    }
}




@Composable
fun rememberSharedShimmerOffset(): State<Float> {
    val transition = rememberInfiniteTransition(label = "shared_shimmer")
    return transition.animateFloat(
        initialValue = 0f,
        targetValue = 900f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1200, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "shared_shimmer_offset",
    )
}




@Composable
fun ShimmerBox(
    modifier: Modifier = Modifier,
    sharedOffsetState: State<Float>? = null,
) {
    val offsetState = sharedOffsetState ?: rememberSharedShimmerOffset()
    Box(
        modifier = modifier.drawWithCache {
            val shimmerBrush = Brush.linearGradient(
                colors = ShimmerGradientColors,
                start = Offset(-300f, -300f),
                end = Offset(0f, 0f),
            )
            onDrawBehind {
                val v = offsetState.value
                clipRect {
                    withTransform({
                        translate(left = v, top = v)
                    }) {
                        drawRect(
                            brush = shimmerBrush,
                            topLeft = Offset(-v, -v),
                            size = size,
                        )
                    }
                }
            }
        },
    )
}




@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun FilterBottomSheet(
    currentFilter: WallpaperFilter,
    onDismiss: () -> Unit,
    onApply: (WallpaperFilter) -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var selectedResolution by remember(currentFilter) { mutableStateOf(currentFilter.resolution) }
    var selectedSort by remember(currentFilter) { mutableStateOf(currentFilter.sort) }
    var selectedRatio by remember(currentFilter) { mutableStateOf(currentFilter.ratio) }




    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = ObsidianSurface,
        contentColor = InkWhite,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = KuroIcons.Tune,
                        contentDescription = null,
                        tint = CrimsonBlade,
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Text(
                        text = "Quality & Feed Filters",
                        style = MaterialTheme.typography.headlineMedium,
                        color = InkWhite,
                    )
                }
                TextButton(
                    onClick = {
                        selectedResolution = ResolutionTier.ALL
                        selectedSort = SortOption.RELEVANCE
                        selectedRatio = RatioFilter.PORTRAIT_MOBILE
                    },
                ) {
                    Text("Reset", color = InkMuted)
                }
            }




            Spacer(modifier = Modifier.height(18.dp))




            Text(
                text = "MINIMUM RESOLUTION",
                style = MaterialTheme.typography.labelMedium,
                color = InkMuted,
            )
            Spacer(modifier = Modifier.height(8.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                ResolutionTier.entries.forEach { tier ->
                    FilterChip(
                        selected = selectedResolution == tier,
                        onClick = { selectedResolution = tier },
                        label = { Text(tier.label) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = CrimsonBlade,
                            selectedLabelColor = InkWhite,
                            containerColor = ObsidianSurfaceElevated,
                            labelColor = InkMuted,
                        ),
                    )
                }
            }




            Spacer(modifier = Modifier.height(18.dp))




            Text(
                text = "SORTING",
                style = MaterialTheme.typography.labelMedium,
                color = InkMuted,
            )
            Spacer(modifier = Modifier.height(8.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                SortOption.entries.forEach { option ->
                    FilterChip(
                        selected = selectedSort == option,
                        onClick = { selectedSort = option },
                        label = { Text(option.label) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = ElectricViolet,
                            selectedLabelColor = InkWhite,
                            containerColor = ObsidianSurfaceElevated,
                            labelColor = InkMuted,
                        ),
                    )
                }
            }




            Spacer(modifier = Modifier.height(18.dp))




            Text(
                text = "PORTRAIT ASPECT RATIO",
                style = MaterialTheme.typography.labelMedium,
                color = InkMuted,
            )
            Spacer(modifier = Modifier.height(8.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                RatioFilter.entries.forEach { ratio ->
                    FilterChip(
                        selected = selectedRatio == ratio,
                        onClick = { selectedRatio = ratio },
                        label = { Text(ratio.label) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = CyberCyan.copy(alpha = 0.22f),
                            selectedLabelColor = CyberCyan,
                            containerColor = ObsidianSurfaceElevated,
                            labelColor = InkMuted,
                        ),
                    )
                }
            }




            Spacer(modifier = Modifier.height(24.dp))




            Button(
                onClick = {
                    onApply(
                        WallpaperFilter(
                            resolution = selectedResolution,
                            sort = selectedSort,
                            ratio = selectedRatio,
                        ),
                    )
                    onDismiss()
                },
                colors = ButtonDefaults.buttonColors(
                    containerColor = CrimsonBlade,
                    contentColor = InkWhite,
                ),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp)
                    .testTag("apply_filter_button"),
            ) {
                Text(
                    text = "Apply Filters",
                    style = MaterialTheme.typography.labelLarge,
                )
            }
        }
    }
}
