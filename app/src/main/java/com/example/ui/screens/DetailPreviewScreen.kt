package com.example.ui.screens


import android.content.Context
import android.net.ConnectivityManager
import android.os.Build
import android.util.DisplayMetrics
import android.util.Log
import android.view.LayoutInflater
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionParameters
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import coil.compose.AsyncImage
import coil.compose.AsyncImagePainter
import coil.imageLoader
import coil.request.CachePolicy
import coil.request.ImageRequest
import coil.size.Precision
import coil.size.Scale
import com.kuroanimelivewallpapers.app.BuildConfig
import com.kuroanimelivewallpapers.app.R
import com.example.ads.AdMobConstants
import com.example.ads.DetailPagerEntry
import com.example.ads.NativeAdCard
import com.example.ads.NativeAdStyle
import com.example.ads.buildDetailPagerEntries
import com.example.ads.mapWallpaperIndexToPagerPosition
import com.example.ads.rememberRemoteAdConfig
import com.example.data.remote.NetworkModule
import com.example.domain.model.AppWallpaper
import com.example.domain.model.WallpaperScaleMode
import com.example.domain.model.WallpaperTarget
import com.example.service.VideoCompatibilityInspector
import com.example.ui.components.PremiumGoldBorderBrush
import com.example.ui.theme.CrimsonBlade
import com.example.ui.theme.CyberCyan
import com.example.ui.theme.ElectricViolet
import com.example.ui.theme.HairlineBorder
import com.example.ui.theme.InkMuted
import com.example.ui.theme.InkWhite
import com.example.ui.theme.KuroIcons
import com.example.ui.theme.ObsidianSurface
import com.example.ui.theme.ObsidianSurfaceElevated
import com.example.ui.theme.ObsidianVoid
import com.example.ui.theme.PremiumGoldLight
import com.example.ui.theme.PremiumGoldSurface
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.absoluteValue


@Composable
fun DetailPreviewScreen(
    wallpapers: List<AppWallpaper>,
    initialIndex: Int,
    favoriteIdsState: State<Set<String>>,
    isProcessing: Boolean, // Giữ lại để chặn click đúp
    processingLabel: String?,
    liveDownloadProgress: Int? = null,
    appliedSuccessTarget: String?,
    muteLiveAudio: Boolean,
    onBack: () -> Unit,
    onSetStaticWallpaper: (AppWallpaper, WallpaperTarget, WallpaperScaleMode) -> Unit,
    onOpenSetupWallpaper: ((AppWallpaper) -> Unit)? = null,
    onSetLiveWallpaper: (AppWallpaper) -> Unit,
    onToggleFavorite: (AppWallpaper) -> Unit,
    onDismissAppliedSuccess: () -> Unit,
    totalCountHint: Int? = null,
    isLoadingFeed: Boolean = false,
    hasMore: Boolean = false,
    isLoadingMore: Boolean = false,
    onLoadMore: () -> Unit = {},
    seriesName: String? = null,
    seriesSessionId: Long = 0L,
    fallbackCategory: String? = null,
    onExploreCategory: ((String) -> Unit)? = null,
) {
    val coroutineScope = rememberCoroutineScope()


    if (wallpapers.isEmpty()) {
        BackHandler(onBack = onBack)
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(ObsidianVoid),
            contentAlignment = Alignment.Center,
        ) {
            if (isLoadingFeed) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    CircularProgressIndicator(
                        color = CrimsonBlade,
                        strokeWidth = 3.dp,
                        modifier = Modifier.size(36.dp),
                    )
                    Spacer(modifier = Modifier.height(14.dp))
                    Text("Loading anime wallpapers…", color = InkMuted)
                }
            } else {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("No wallpaper selected", color = InkWhite)
                    Spacer(modifier = Modifier.height(12.dp))
                    Button(onClick = onBack) { Text("Back") }
                }
            }
        }
        return
    }


    val remoteAdConfig = rememberRemoteAdConfig()
    val safeWallpapers = remember(wallpapers) { wallpapers.distinctBy { it.id } }
    val pagerEntries = remember(
        safeWallpapers,
        remoteAdConfig.isNativeActive,
        remoteAdConfig.detailPagerNativeInterval,
    ) {
        if (!remoteAdConfig.isNativeActive) {
            safeWallpapers.mapIndexed { index, wallpaper ->
                DetailPagerEntry.WallpaperPage(
                    wallpaper = wallpaper,
                    wallpaperIndex = index,
                )
            }
        } else {
            buildDetailPagerEntries(
                wallpapers = safeWallpapers,
                interval = remoteAdConfig.detailPagerNativeInterval,
            )
        }
    }
    val clampedInitialIndex = initialIndex.coerceIn(0, (safeWallpapers.size - 1).coerceAtLeast(0))
    val initialPagerIndex = remember(pagerEntries, clampedInitialIndex) {
        mapWallpaperIndexToPagerPosition(pagerEntries, clampedInitialIndex)
    }
    val pagerState = rememberPagerState(
        initialPage = initialPagerIndex,
        pageCount = { pagerEntries.size },
    )
    var lastHandledSessionId by rememberSaveable { mutableLongStateOf(-1L) }
    LaunchedEffect(seriesSessionId, initialPagerIndex, pagerEntries.size) {
        if (seriesSessionId != lastHandledSessionId && pagerState.pageCount > 0 && initialPagerIndex in pagerEntries.indices) {
            val safeTarget = initialPagerIndex.coerceIn(0, pagerState.pageCount - 1)
            if (pagerState.currentPage != safeTarget) {
                pagerState.scrollToPage(safeTarget)
            }
            lastHandledSessionId = seriesSessionId
        }
    }
    var isFullScreen by remember { mutableStateOf(false) }
    var showTargetDialog by remember { mutableStateOf(false) }


    BackHandler {
        when {
            isProcessing -> Unit
            appliedSuccessTarget != null -> onDismissAppliedSuccess()
            showTargetDialog -> showTargetDialog = false
            isFullScreen -> isFullScreen = false
            else -> onBack()
        }
    }


    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val sharedExoPlayer = remember(context) {
        SharedDetailExoPlayer(context.applicationContext)
    }
    DisposableEffect(sharedExoPlayer, lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) {
                sharedExoPlayer.release()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            sharedExoPlayer.release()
        }
    }

    val currentPage by remember(pagerState) { derivedStateOf { pagerState.currentPage } }
    val settledPage by remember(pagerState) { derivedStateOf { pagerState.settledPage } }


    val latestOnLoadMore by rememberUpdatedState(onLoadMore)

    LaunchedEffect(settledPage, pagerEntries.size, hasMore, isLoadingMore) {
        if (hasMore && !isLoadingMore && pagerEntries.isNotEmpty() && settledPage >= pagerEntries.size - 6) {
            latestOnLoadMore()
        }
    }

    LaunchedEffect(settledPage, pagerEntries) {
        showTargetDialog = false
        val entry = pagerEntries.getOrNull(settledPage)
        if (entry !is DetailPagerEntry.WallpaperPage) {
            isFullScreen = false
        }

        // Pre-warm neighbor pages at exact 360x640 thumb size, and skip full-res prefetch on metered networks.
        val loader = context.imageLoader
        val isMeteredNetwork = (context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager)
            ?.isActiveNetworkMetered == true
        listOf(settledPage - 1, settledPage + 1).forEach { neighborIdx ->
            val neighbor = (pagerEntries.getOrNull(neighborIdx) as? DetailPagerEntry.WallpaperPage)?.wallpaper
            if (neighbor != null) {
                loader.enqueue(
                    ImageRequest.Builder(context)
                        .data(neighbor.thumbnailUrl)
                        .size(360, 640)
                        .scale(Scale.FILL)
                        .precision(Precision.INEXACT)
                        .memoryCachePolicy(CachePolicy.ENABLED)
                        .diskCachePolicy(CachePolicy.ENABLED)
                        .build(),
                )
                if (!neighbor.isLive && !isMeteredNetwork) {
                    loader.enqueue(
                        ImageRequest.Builder(context)
                            .data(neighbor.imageUrl)
                            .size(DETAIL_DECODE_WIDTH_PX, DETAIL_DECODE_HEIGHT_PX)
                            .precision(Precision.INEXACT)
                            .scale(Scale.FILL)
                            .memoryCachePolicy(CachePolicy.ENABLED)
                            .diskCachePolicy(CachePolicy.ENABLED)
                            .build(),
                    )
                }
            }
        }
    }


    val currentEntry = pagerEntries.getOrNull(currentPage)
    val currentWallpaperPage = currentEntry as? DetailPagerEntry.WallpaperPage
    val currentWallpaper = currentWallpaperPage?.wallpaper


    // ĐIỀU KIỆN ẨN DIALOG MP4: Bắt buộc currentWallpaper.isLive phải bằng True!
    if (showTargetDialog && currentWallpaper != null && !currentWallpaper.isLive) {
        WallpaperTargetDialog(
            onDismiss = { showTargetDialog = false },
            onSelectTarget = { target, scaleMode ->
                showTargetDialog = false
                onSetStaticWallpaper(currentWallpaper, target, scaleMode)
            },
        )
    }


    fun triggerSetWallpaper(wallpaper: AppWallpaper) {
        // Vẫn chặn nếu đang processing ngầm để tránh người dùng nhấn 2-3 lần liên tiếp gây crash
        if (isProcessing) return

        if (wallpaper.isLive) {
            onSetLiveWallpaper(wallpaper) // Sẽ mở màn hình của hệ điều hành
        } else if (onOpenSetupWallpaper != null) {
            onOpenSetupWallpaper(wallpaper)
        } else {
            showTargetDialog = true // Fallback dialog nếu không truyền route Setup
        }
    }


    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(Color(0xFF0C0B12), ObsidianVoid, Color(0xFF0B0914)),
                ),
            )
            .testTag("detail_preview_screen"),
    ) {
        val fullScreenActive = isFullScreen && currentWallpaper != null

        Column(
            modifier = Modifier
                .fillMaxSize()
                .then(
                    if (!fullScreenActive) {
                        Modifier
                            .statusBarsPadding()
                            .navigationBarsPadding()
                            .displayCutoutPadding()
                    } else {
                        Modifier
                    },
                ),
        ) {
            AnimatedVisibility(
                visible = !fullScreenActive,
                enter = fadeIn(),
                exit = fadeOut(),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier
                            .size(48.dp)
                            .clip(CircleShape)
                            .background(ObsidianSurfaceElevated.copy(alpha = 0.72f))
                            .testTag("detail_back_button"),
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = "Navigate back",
                            tint = InkWhite,
                        )
                    }


                    val isCurrentLive = currentWallpaperPage?.wallpaper?.isLive == true
                    val displaySeriesName = seriesName?.takeIf { it.isNotBlank() }
                        ?: currentWallpaperPage?.wallpaper?.animeSeries?.takeIf { it.isNotBlank() }
                    val counterText = if (currentWallpaperPage != null && safeWallpapers.isNotEmpty()) {
                        "${currentWallpaperPage.wallpaperIndex + 1}/${safeWallpapers.size}"
                    } else {
                        null
                    }
                    val useTwoLineHeader = displaySeriesName != null &&
                        counterText != null &&
                        displaySeriesName.length > 14

                    Surface(
                        color = if (isCurrentLive) {
                            PremiumGoldSurface.copy(alpha = 0.88f)
                        } else {
                            ObsidianSurfaceElevated.copy(alpha = 0.85f)
                        },
                        shape = RoundedCornerShape(if (useTwoLineHeader) 18.dp else 50.dp),
                        border = if (isCurrentLive) {
                            BorderStroke(1.dp, PremiumGoldBorderBrush)
                        } else {
                            BorderStroke(1.dp, HairlineBorder)
                        },
                        modifier = Modifier
                            .weight(1f, fill = false)
                            .padding(horizontal = 10.dp),
                    ) {
                        val primaryColor = when {
                            currentWallpaperPage == null -> ElectricViolet
                            isCurrentLive -> PremiumGoldLight
                            else -> InkWhite
                        }

                        if (useTwoLineHeader && displaySeriesName != null && counterText != null) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    if (isCurrentLive) {
                                        Image(
                                            painter = painterResource(id = R.drawable.ic_premium_crown),
                                            contentDescription = "Premium",
                                            contentScale = ContentScale.Fit,
                                            modifier = Modifier.size(width = 16.dp, height = 12.dp),
                                        )
                                        Spacer(modifier = Modifier.width(5.dp))
                                    }
                                    Text(
                                        text = displaySeriesName,
                                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                        color = primaryColor,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                Text(
                                    text = counterText,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = InkMuted,
                                    maxLines = 1,
                                )
                            }
                        } else {
                            val singleLineLabel = when {
                                currentWallpaperPage == null -> "Sponsored • Ad"
                                displaySeriesName != null && counterText != null -> "$displaySeriesName • $counterText"
                                else -> currentWallpaperPage.wallpaper.resolutionLabel
                            }
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                            ) {
                                if (isCurrentLive) {
                                    Image(
                                        painter = painterResource(id = R.drawable.ic_premium_crown),
                                        contentDescription = "Premium",
                                        contentScale = ContentScale.Fit,
                                        modifier = Modifier.size(width = 18.dp, height = 13.dp),
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                }
                                Text(
                                    text = singleLineLabel,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = primaryColor,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }


                    if (currentWallpaper != null) {
                        IconButton(
                            onClick = { isFullScreen = true },
                            modifier = Modifier
                                .size(48.dp)
                                .clip(CircleShape)
                                .background(ObsidianSurfaceElevated.copy(alpha = 0.72f))
                                .testTag("detail_fullscreen_button"),
                        ) {
                            Icon(
                                imageVector = KuroIcons.Fullscreen,
                                contentDescription = "Full screen preview",
                                tint = InkWhite,
                            )
                        }
                    } else {
                        Spacer(modifier = Modifier.size(48.dp))
                    }
                }
            }


            HorizontalPager(
                state = pagerState,
                key = { page ->
                    when (val entry = pagerEntries.getOrNull(page)) {
                        is DetailPagerEntry.WallpaperPage -> entry.wallpaper.id
                        is DetailPagerEntry.NativeAdPage -> entry.slotKey
                        null -> "detail_fallback_$page"
                    }
                },
                userScrollEnabled = !fullScreenActive,
                contentPadding = if (fullScreenActive) PaddingValues(0.dp) else PaddingValues(horizontal = 42.dp),
                pageSpacing = if (fullScreenActive) 0.dp else 24.dp,
                beyondViewportPageCount = 1,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .heightIn(min = 240.dp)
                    .testTag("detail_carousel_pager"),
            ) { page ->
                val entry = pagerEntries.getOrNull(page) ?: return@HorizontalPager
                val isCurrentPage by remember(pagerState, page) {
                    derivedStateOf { pagerState.currentPage == page }
                }
                val isSettledPage by remember(pagerState, page) {
                    derivedStateOf { pagerState.settledPage == page }
                }


                val cardTransformModifier = if (fullScreenActive) {
                    Modifier.fillMaxSize()
                } else {
                    Modifier
                        .fillMaxSize()
                        .padding(vertical = 6.dp)
                        .graphicsLayer {
                            val pageOffset = ((pagerState.currentPage - page) + pagerState.currentPageOffsetFraction)
                                .absoluteValue
                                .coerceIn(0f, 1f)
                            val cardScale = lerp(1f, 0.91f, pageOffset)
                            scaleX = cardScale
                            scaleY = cardScale
                            alpha = lerp(1f, 0.68f, pageOffset)
                        }
                }


                when (entry) {
                    is DetailPagerEntry.WallpaperPage -> {
                        val item = entry.wallpaper
                        val itemIsFavorite by remember(item.id, favoriteIdsState) {
                            derivedStateOf { item.id in favoriteIdsState.value }
                        }
                        CarouselWallpaperCard(
                            item = item,
                            isActive = isCurrentPage,
                            isVideoActive = isSettledPage,
                            isFullScreen = fullScreenActive,
                            isFavorite = itemIsFavorite,
                            isProcessing = isProcessing,
                            muted = muteLiveAudio,
                            sharedExoPlayer = sharedExoPlayer,
                            onCardClick = {
                                if (fullScreenActive) {
                                    isFullScreen = false
                                } else if (isCurrentPage) {
                                    isFullScreen = true
                                } else {
                                    coroutineScope.launch {
                                        if (pagerState.pageCount > 0) {
                                            pagerState.animateScrollToPage(page.coerceIn(0, pagerState.pageCount - 1))
                                        }
                                    }
                                }
                            },
                            onSetWallpaperClick = {
                                if (isCurrentPage) {
                                    triggerSetWallpaper(item)
                                }
                            },
                            onToggleFavoriteClick = {
                                onToggleFavorite(item)
                            },
                            modifier = cardTransformModifier,
                        )
                    }


                    is DetailPagerEntry.NativeAdPage -> {
                        Box(modifier = cardTransformModifier) {
                            NativeAdCard(
                                style = NativeAdStyle.FULL_PAGER,
                                slotKey = entry.slotKey,
                                requestEnabled = isCurrentPage,
                                modifier = Modifier.fillMaxSize(),
                            )
                            if (!isSettledPage) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .pointerInput(page) {
                                            awaitPointerEventScope {
                                                while (true) {
                                                    val event = awaitPointerEvent()
                                                    event.changes.forEach { it.consume() }
                                                }
                                            }
                                        },
                                )
                            }
                        }
                    }
                }
            }


            AnimatedVisibility(
                visible = !fullScreenActive,
                enter = fadeIn(),
                exit = fadeOut(),
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    val hideDock by remember(pagerState, pagerEntries) {
                        derivedStateOf {
                            val pageIdx = pagerState.currentPage
                            val entryAtPage = pagerEntries.getOrNull(pageIdx)
                            entryAtPage !is DetailPagerEntry.WallpaperPage ||
                                (pagerState.isScrollInProgress && (
                                    pagerEntries.getOrNull(pageIdx - 1) is DetailPagerEntry.NativeAdPage ||
                                        pagerEntries.getOrNull(pageIdx + 1) is DetailPagerEntry.NativeAdPage
                                    ))
                        }
                    }

                    if (currentWallpaper != null) {
                        val showExploreMore = !fallbackCategory.isNullOrBlank() &&
                            onExploreCategory != null &&
                            (safeWallpapers.size <= 3 || currentWallpaperPage?.wallpaperIndex == safeWallpapers.lastIndex)

                        if (showExploreMore) {
                            Button(
                                onClick = { onExploreCategory.invoke(fallbackCategory) },
                                shape = RoundedCornerShape(14.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = CrimsonBlade.copy(alpha = 0.22f),
                                    contentColor = InkWhite,
                                ),
                                border = BorderStroke(1.dp, CrimsonBlade.copy(alpha = 0.65f)),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 20.dp, vertical = 4.dp)
                                    .heightIn(min = 48.dp)
                                    .testTag("detail_explore_more_category"),
                            ) {
                                Icon(
                                    imageVector = KuroIcons.AutoAwesome,
                                    contentDescription = null,
                                    tint = CrimsonBlade,
                                    modifier = Modifier.size(16.dp),
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = stringResource(id = R.string.detail_more_in_category, fallbackCategory),
                                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }

                    // Keep DETAIL_BOTTOM dock space permanently reserved with fixed height and >=40.dp top safe margin
                    // so the pager/Apply button never shift vertically under the user's finger during swipes.
                    // When hideDock == true (e.g. on/swiping adjacent to a FULL_PAGER ad page), completely unmount
                    // NativeAdCard(DETAIL_BOTTOM) so two NativeAds are never active on screen simultaneously.
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp)
                            .padding(top = 40.dp, bottom = if (currentWallpaper?.isLive == true) 6.dp else 10.dp)
                            .heightIn(min = 172.dp)
                            .testTag("detail_bottom_dock"),
                    ) {
                        if (hideDock) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 172.dp),
                            )
                        } else {
                            Column(modifier = Modifier.fillMaxWidth()) {
                                HorizontalDivider(
                                    thickness = 1.dp,
                                    color = HairlineBorder.copy(alpha = 0.6f),
                                    modifier = Modifier.padding(bottom = 10.dp),
                                )
                                NativeAdCard(
                                    style = NativeAdStyle.DETAIL_BOTTOM,
                                    slotKey = "detail_bottom_dock",
                                    requestEnabled = true,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                        }
                    }

                    if (currentWallpaper?.isLive == true) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 20.dp)
                                .padding(bottom = 10.dp)
                                .testTag("live_wallpaper_install_note"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Info,
                                contentDescription = null,
                                tint = CyberCyan.copy(alpha = 0.85f),
                                modifier = Modifier.size(14.dp),
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = stringResource(id = R.string.live_wallpaper_keep_installed_note),
                                style = MaterialTheme.typography.labelSmall,
                                color = InkMuted,
                            )
                        }
                    }
                }
            }
        }

        AnimatedVisibility(
            visible = fullScreenActive,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.TopEnd)
                .statusBarsPadding()
                .displayCutoutPadding()
                .padding(16.dp),
        ) {
            IconButton(
                onClick = { isFullScreen = false },
                modifier = Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.52f))
                    .testTag("detail_exit_fullscreen_button"),
            ) {
                Icon(
                    imageVector = KuroIcons.FullscreenExit,
                    contentDescription = "Exit fullscreen preview",
                    tint = InkWhite,
                )
            }
        }


        AnimatedVisibility(
            visible = isProcessing,
            enter = fadeIn(),
            exit = fadeOut(),
        ) {
            WallpaperProcessingOverlay(
                label = processingLabel ?: "Preparing Live Wallpaper…",
                progress = liveDownloadProgress,
            )
        }


        AnimatedVisibility(
            visible = appliedSuccessTarget != null,
            enter = fadeIn(),
            exit = fadeOut(),
        ) {
            WallpaperAppliedSuccessPopup(
                targetLabel = appliedSuccessTarget.orEmpty(),
                onDismiss = onDismissAppliedSuccess,
            )
        }
    }
}


@Composable
private fun WallpaperAppliedSuccessPopup(
    targetLabel: String,
    onDismiss: () -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.62f))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onDismiss,
            )
            .testTag("wallpaper_applied_popup"),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            shape = RoundedCornerShape(22.dp),
            shadowElevation = 20.dp,
            border = BorderStroke(1.dp, InkWhite.copy(alpha = 0.24f)),
            color = Color.Transparent,
            modifier = Modifier
                .padding(horizontal = 28.dp)
                .fillMaxWidth()
                .widthIn(max = 380.dp)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {},
                ),
        ) {
            Column(
                modifier = Modifier
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(
                                Color(0xFF7395D9),
                                Color(0xFF7B64C0),
                            ),
                        ),
                    )
                    .padding(horizontal = 22.dp, vertical = 26.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    text = "Congratulations",
                    style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.Bold),
                    color = InkWhite,
                )


                Spacer(modifier = Modifier.height(14.dp))


                Text(
                    text = "Wallpaper applied successfully!",
                    style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium),
                    color = InkWhite.copy(alpha = 0.95f),
                )


                if (targetLabel.isNotBlank()) {
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = targetLabel,
                        style = MaterialTheme.typography.labelMedium,
                        color = InkWhite.copy(alpha = 0.78f),
                    )
                }


                Spacer(modifier = Modifier.height(24.dp))


                Button(
                    onClick = onDismiss,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color(0xFFF3F6FA),
                        contentColor = Color(0xFF1A1924),
                    ),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("wallpaper_applied_ok_button"),
                ) {
                    Text(
                        text = "OK",
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                    )
                }
            }
        }
    }
}


@Composable
private fun WallpaperProcessingOverlay(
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
            .testTag("detail_processing_overlay"),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            shape = RoundedCornerShape(22.dp),
            color = ObsidianSurfaceElevated,
            shadowElevation = 20.dp,
            border = BorderStroke(
                width = 1.dp,
                color = if (progress != null) CyberCyan.copy(alpha = 0.42f) else HairlineBorder,
            ),
            modifier = Modifier
                .padding(horizontal = 28.dp)
                .fillMaxWidth()
                .widthIn(max = 360.dp),
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 22.dp, vertical = 22.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        CircularProgressIndicator(
                            color = CyberCyan,
                            trackColor = InkWhite.copy(alpha = 0.14f),
                            strokeWidth = 2.5.dp,
                            modifier = Modifier.size(20.dp),
                        )
                        val overlayTitle = if (label.contains("Live", ignoreCase = true)) {
                            "Downloading Live Wallpaper"
                        } else {
                            "Applying Wallpaper"
                        }
                        Text(
                            text = overlayTitle,
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = InkWhite,
                        )
                    }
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
                            .height(8.dp)
                            .clip(RoundedCornerShape(50))
                            .testTag("detail_processing_bar"),
                    )
                } else {
                    LinearProgressIndicator(
                        color = ElectricViolet,
                        trackColor = InkWhite.copy(alpha = 0.14f),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(8.dp)
                            .clip(RoundedCornerShape(50))
                            .testTag("detail_processing_bar"),
                    )
                }

                Text(
                    text = label,
                    style = MaterialTheme.typography.bodySmall,
                    color = InkMuted,
                )
            }
        }
    }
}


@Composable
private fun CarouselWallpaperCard(
    item: AppWallpaper,
    isActive: Boolean,
    isVideoActive: Boolean,
    isFullScreen: Boolean,
    isFavorite: Boolean,
    isProcessing: Boolean,
    muted: Boolean,
    sharedExoPlayer: SharedDetailExoPlayer,
    onCardClick: () -> Unit,
    onSetWallpaperClick: () -> Unit,
    onToggleFavoriteClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cardShape = if (isFullScreen) RectangleShape else RoundedCornerShape(24.dp)
    // Always keep Apply enabled on the active card (when not already processing) so users never
    // get locked out while a high-res preview streams in; BitmapCropper / LiveWallpaperDownloader
    // manages its own verified download + progress bar.
    val isApplyEnabled = isActive && !isProcessing

    Surface(
        shape = cardShape,
        color = ObsidianSurfaceElevated,
        border = if (isFullScreen) {
            null
        } else {
            BorderStroke(
                width = if (isActive) 1.5.dp else 1.dp,
                color = if (isActive) InkWhite.copy(alpha = 0.24f) else HairlineBorder,
            )
        },
        shadowElevation = when {
            isFullScreen -> 0.dp
            isActive -> 14.dp
            else -> 4.dp
        },
        modifier = modifier
            .clip(cardShape)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onCardClick,
            ),
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            WallpaperMediaContent(
                item = item,
                isActive = isVideoActive && !isProcessing,
                muted = muted,
                sharedExoPlayer = sharedExoPlayer,
                modifier = Modifier.fillMaxSize(),
            )

            AnimatedVisibility(
                visible = !isFullScreen,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier.fillMaxSize(),
            ) {
                Box(modifier = Modifier.fillMaxSize()) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .height(110.dp)
                            .background(
                                Brush.verticalGradient(
                                    colors = listOf(Color.Transparent, Color.Black.copy(alpha = 0.65f)),
                                ),
                            ),
                    )

                    IconButton(
                        onClick = onToggleFavoriteClick,
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(end = 14.dp, bottom = 68.dp)
                            .size(48.dp)
                            .clip(CircleShape)
                            .background(
                                if (isFavorite) {
                                    CrimsonBlade.copy(alpha = 0.26f)
                                } else {
                                    Color.Black.copy(alpha = 0.48f)
                                },
                            )
                            .testTag(if (isActive) "detail_favorite_button" else "detail_favorite_side_${item.id}"),
                    ) {
                        Icon(
                            imageVector = if (isFavorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                            contentDescription = if (isFavorite) "Remove favorite" else "Save favorite",
                            tint = if (isFavorite) CrimsonBlade else InkWhite,
                            modifier = Modifier.size(24.dp),
                        )
                    }

                    if (isActive) {
                        Button(
                            onClick = onSetWallpaperClick,
                            enabled = isApplyEnabled,
                            shape = RoundedCornerShape(bottomStart = 24.dp, bottomEnd = 24.dp),
                            border = when {
                                !isApplyEnabled -> BorderStroke(1.dp, HairlineBorder.copy(alpha = 0.45f))
                                item.isLive -> BorderStroke(1.dp, PremiumGoldBorderBrush)
                                else -> null
                            },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (item.isLive) Color(0xE63D196E) else Color(0xCC2A2836),
                                contentColor = InkWhite,
                                disabledContainerColor = Color(0xD91E1E26),
                                disabledContentColor = InkMuted.copy(alpha = 0.52f),
                            ),
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 0.dp),
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .fillMaxWidth()
                                .height(54.dp)
                                .testTag("set_wallpaper_button"),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.Center,
                            ) {
                                if (item.isLive) {
                                    Image(
                                        painter = painterResource(id = R.drawable.ic_premium_crown),
                                        contentDescription = null,
                                        contentScale = ContentScale.Fit,
                                        modifier = Modifier
                                            .size(width = 21.dp, height = 15.dp)
                                            .alpha(if (isApplyEnabled) 1f else 0.38f),
                                    )
                                } else {
                                    Icon(
                                        imageVector = KuroIcons.Wallpaper,
                                        contentDescription = null,
                                        tint = if (isApplyEnabled) InkWhite else InkMuted.copy(alpha = 0.52f),
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = if (item.isLive) "Apply Live Wallpaper" else "Apply Wallpaper",
                                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                                    color = if (isApplyEnabled) InkWhite else InkMuted.copy(alpha = 0.52f),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}


private const val DETAIL_DECODE_WIDTH_PX = 1080
private const val DETAIL_DECODE_HEIGHT_PX = 1920

@Composable
private fun WallpaperMediaContent(
    item: AppWallpaper,
    isActive: Boolean,
    muted: Boolean,
    sharedExoPlayer: SharedDetailExoPlayer,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val previewMediaUri by produceState<String?>(
        initialValue = if (item.isLive) item.effectivePreviewVideoUrl else null,
        item.id,
        item.previewVideoUrl,
        item.videoUrl,
        item.isLive,
    ) {
        value = if (!item.isLive) {
            null
        } else {
            withContext(Dispatchers.IO) {
                val appCtx = context.applicationContext
                val appContainer = (appCtx as? com.example.KuroWallApplication)?.container
                val downloader = appContainer?.liveWallpaperDownloader
                val localFile = downloader?.getCompatLocalFile(item.id)?.takeIf {
                    VideoCompatibilityInspector.isReliableLocalVideoFile(
                        it,
                        appCtx.cacheDir,
                        appCtx.externalCacheDir,
                    )
                } ?: downloader?.getLocalFile(item.id)?.takeIf {
                    VideoCompatibilityInspector.isReliableLocalVideoFile(
                        it,
                        appCtx.cacheDir,
                        appCtx.externalCacheDir,
                    )
                }
                localFile?.let { android.net.Uri.fromFile(it).toString() }
                    ?: item.effectivePreviewVideoUrl
            }
        }
    }
    val resolvedPreviewUri = previewMediaUri
    if (item.isLive && !resolvedPreviewUri.isNullOrBlank()) {
        LiveMp4FullScreenPlayer(
            videoUrl = resolvedPreviewUri,
            fallbackVideoUrl = item.videoUrl,
            thumbnailUrl = item.thumbnailUrl,
            isActive = isActive,
            muted = muted,
            sharedExoPlayer = sharedExoPlayer,
            modifier = modifier,
        )
    } else {
        var isHighResLoading by remember(item.id, item.imageUrl) { mutableStateOf(false) }
        var isHighResLoaded by remember(item.id, item.imageUrl) { mutableStateOf(false) }

        Box(modifier = modifier) {
            var bypassFullCache by remember(item.id, item.imageUrl) { mutableStateOf(false) }

            // Layer 1 (Instant 0ms progressive base): matches Home grid 360x640 Scale.FILL cache key.
            val thumbRequest = remember(item.thumbnailUrl) {
                ImageRequest.Builder(context)
                    .data(item.thumbnailUrl)
                    .size(360, 640)
                    .scale(Scale.FILL)
                    .precision(Precision.INEXACT)
                    .memoryCachePolicy(CachePolicy.ENABLED)
                    .diskCachePolicy(CachePolicy.ENABLED)
                    .build()
            }
            // Layer 2 (Progressive HD upgrade): exact 1080x1920 Scale.FILL decode synced with neighbor prefetch.
            val fullRequest = remember(item.imageUrl, bypassFullCache) {
                ImageRequest.Builder(context)
                    .data(item.imageUrl)
                    .size(DETAIL_DECODE_WIDTH_PX, DETAIL_DECODE_HEIGHT_PX)
                    .precision(Precision.INEXACT)
                    .scale(Scale.FILL)
                    .memoryCachePolicy(if (bypassFullCache) CachePolicy.WRITE_ONLY else CachePolicy.ENABLED)
                    .diskCachePolicy(if (bypassFullCache) CachePolicy.WRITE_ONLY else CachePolicy.ENABLED)
                    .crossfade(220)
                    .build()
            }

            if (!isHighResLoaded) {
                AsyncImage(
                    model = thumbRequest,
                    contentDescription = "${item.title} instant preview",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            }
            AsyncImage(
                model = fullRequest,
                contentDescription = "${item.title} full resolution preview",
                contentScale = ContentScale.Crop,
                onState = { state ->
                    when (state) {
                        is AsyncImagePainter.State.Loading -> {
                            isHighResLoading = true
                        }
                        is AsyncImagePainter.State.Success -> {
                            isHighResLoading = false
                            isHighResLoaded = true
                        }
                        is AsyncImagePainter.State.Error -> {
                            if (BuildConfig.DEBUG) {
                                runCatching {
                                    android.util.Log.e(
                                        "COIL_IMAGE_ERROR",
                                        "Detail image load failed id=${item.id} bypassCache=$bypassFullCache url=${item.imageUrl}",
                                        state.result.throwable,
                                    )
                                }
                            }
                            if (!bypassFullCache) {
                                bypassFullCache = true
                            } else {
                                isHighResLoading = false
                            }
                        }
                        AsyncImagePainter.State.Empty -> {
                            isHighResLoading = false
                        }
                    }
                },
                modifier = Modifier.fillMaxSize(),
            )
            if (isHighResLoading && isActive) {
                Surface(
                    color = Color.Black.copy(alpha = 0.56f),
                    shape = RoundedCornerShape(50),
                    border = BorderStroke(1.dp, InkWhite.copy(alpha = 0.16f)),
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(14.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    ) {
                        CircularProgressIndicator(
                            color = CyberCyan,
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(14.dp),
                        )
                        Text(
                            text = "Loading HD…",
                            style = MaterialTheme.typography.labelSmall,
                            color = InkWhite.copy(alpha = 0.92f),
                        )
                    }
                }
            }
        }
    }
}


@OptIn(UnstableApi::class)
internal object DetailVideoPreviewCache {
    private const val MAX_PREVIEW_CACHE_BYTES = 96L * 1024L * 1024L
    @Volatile
    private var simpleCache: SimpleCache? = null

    fun warmUp(context: Context) {
        get(context)
    }

    fun getIfReady(): SimpleCache? = simpleCache

    suspend fun getOrInit(context: Context): SimpleCache? {
        simpleCache?.let { return it }
        return withContext(Dispatchers.IO) {
            get(context)
        }
    }

    fun get(context: Context): SimpleCache? {
        simpleCache?.let { return it }
        return synchronized(this) {
            simpleCache ?: runCatching {
                val cacheDir = File(context.applicationContext.cacheDir, "media3_preview_cache")
                SimpleCache(
                    cacheDir,
                    LeastRecentlyUsedCacheEvictor(MAX_PREVIEW_CACHE_BYTES),
                    StandaloneDatabaseProvider(context.applicationContext),
                )
            }.getOrNull()?.also { simpleCache = it }
        }
    }

    fun clear(context: Context) {
        val active = simpleCache
        if (active != null) {
            val keysSnapshot = runCatching { active.keys.toList() }.getOrDefault(emptyList())
            keysSnapshot.forEach { key ->
                runCatching { active.removeResource(key) }
            }
        } else {
            runCatching {
                File(context.applicationContext.cacheDir, "media3_preview_cache").deleteRecursively()
            }
        }
    }
}

@OptIn(UnstableApi::class)
private class SharedDetailExoPlayer(
    private val appContext: Context,
) {
    private val screenBounds: Pair<Int, Int> by lazy {
        val wm = appContext.getSystemService(Context.WINDOW_SERVICE) as? WindowManager
        if (wm == null) {
            1080 to 1920
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bounds = wm.currentWindowMetrics.bounds
            bounds.width().coerceAtLeast(480) to bounds.height().coerceAtLeast(640)
        } else {
            val metrics = DisplayMetrics()
            @Suppress("DEPRECATION")
            wm.defaultDisplay?.getRealMetrics(metrics)
            (metrics.widthPixels.takeIf { it > 0 } ?: 1080) to
                (metrics.heightPixels.takeIf { it > 0 } ?: 1920)
        }
    }

    private var internalPlayer: ExoPlayer? = null
    private var activeOwnerToken: Any? = null
    private var activePlayerView: PlayerView? = null
    private var activeListener: Player.Listener? = null
    private var activeVideoUrl: String? = null
    private val savedPositionsMs = object : LinkedHashMap<String, Long>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Long>?): Boolean = size > 24
    }

    private fun saveCurrentPosition() {
        val url = activeVideoUrl ?: return
        val player = internalPlayer ?: return
        val pos = runCatching { player.currentPosition }.getOrDefault(0L)
        if (pos >= 0L) {
            savedPositionsMs[url] = pos
        }
    }

    private fun getOrCreatePlayer(cache: SimpleCache?): ExoPlayer {
        internalPlayer?.let { return it }
        val renderersFactory = DefaultRenderersFactory(appContext)
            .setEnableDecoderFallback(true)
            .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON)
        val httpDataSourceFactory = OkHttpDataSource.Factory(NetworkModule.mediaOkHttpClient)
            .setUserAgent(NetworkModule.MEDIA_USER_AGENT)
        val upstreamFactory = DefaultDataSource.Factory(appContext, httpDataSourceFactory)
        val resolvedCache = cache ?: DetailVideoPreviewCache.getIfReady()
        val dataSourceFactory = if (resolvedCache != null) {
            CacheDataSource.Factory()
                .setCache(resolvedCache)
                .setUpstreamDataSourceFactory(upstreamFactory)
                .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
        } else {
            upstreamFactory
        }
        val mediaSourceFactory = DefaultMediaSourceFactory(dataSourceFactory)
        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(1500, 3000, 500, 1000)
            .setPrioritizeTimeOverSizeThresholds(true)
            .build()

        return ExoPlayer.Builder(appContext, renderersFactory)
            .setMediaSourceFactory(mediaSourceFactory)
            .setLoadControl(loadControl)
            .setReleaseTimeoutMs(1_500L)
            .build()
            .apply {
                videoScalingMode = C.VIDEO_SCALING_MODE_SCALE_TO_FIT_WITH_CROPPING
                repeatMode = Player.REPEAT_MODE_ONE
            }
            .also { internalPlayer = it }
    }

    fun activate(
        ownerToken: Any,
        playerView: PlayerView?,
        videoUrl: String,
        muted: Boolean,
        shouldPlayNow: Boolean,
        listener: Player.Listener,
        onReadyStateSnapshot: (Boolean) -> Unit,
        cache: SimpleCache? = DetailVideoPreviewCache.getIfReady(),
    ) {
        val player = getOrCreatePlayer(cache)
        activeListener?.let { prev ->
            if (prev !== listener) {
                player.removeListener(prev)
            }
        }
        if (activePlayerView != null && activePlayerView !== playerView) {
            if (activePlayerView?.player === player) {
                activePlayerView?.player = null
            }
        }

        activeOwnerToken = ownerToken
        activePlayerView = playerView
        if (activeListener !== listener) {
            player.addListener(listener)
            activeListener = listener
        }

        updateAudioConfig(ownerToken, muted)

        if (playerView != null && playerView.player !== player) {
            playerView.player = player
        }

        val needsReload = activeVideoUrl != videoUrl ||
            player.playbackState == Player.STATE_IDLE ||
            player.playerError != null
        if (needsReload) {
            if (activeVideoUrl != null && activeVideoUrl != videoUrl) {
                saveCurrentPosition()
            }
            activeVideoUrl = videoUrl
            onReadyStateSnapshot(false)
            player.setMediaItem(MediaItem.fromUri(videoUrl))
            val resumePosMs = savedPositionsMs[videoUrl] ?: 0L
            if (resumePosMs > 0L) {
                player.seekTo(resumePosMs)
            }
            player.prepare()
        } else {
            onReadyStateSnapshot(player.playbackState == Player.STATE_READY && player.playerError == null)
        }
        player.playWhenReady = shouldPlayNow
        if (shouldPlayNow) {
            player.play()
        } else {
            player.pause()
        }
    }

    fun pauseForLifecycle(ownerToken: Any) {
        val player = internalPlayer ?: return
        if (activeOwnerToken !== ownerToken) return
        saveCurrentPosition()
        player.playWhenReady = false
        player.pause()
    }

    fun releaseForStop(ownerToken: Any) {
        val player = internalPlayer ?: return
        if (activeOwnerToken !== ownerToken) return
        saveCurrentPosition()
        activeListener?.let { player.removeListener(it) }
        activeListener = null
        if (activePlayerView?.player === player) {
            activePlayerView?.player = null
        }
        activeVideoUrl = null
        player.playWhenReady = false
        player.clearVideoSurface()
        player.stop()
        player.release()
        internalPlayer = null
    }

    fun bindView(ownerToken: Any, playerView: PlayerView) {
        val player = internalPlayer ?: return
        if (activeOwnerToken === ownerToken) {
            if (activePlayerView != null && activePlayerView !== playerView && activePlayerView?.player === player) {
                activePlayerView?.player = null
            }
            activePlayerView = playerView
            if (playerView.player !== player) {
                playerView.player = player
            }
        }
    }

    fun updateAudioConfig(ownerToken: Any, muted: Boolean) {
        val player = internalPlayer ?: return
        if (activeOwnerToken !== ownerToken) return
        player.volume = if (muted) 0f else 1f
        player.trackSelectionParameters = TrackSelectionParameters.Builder(appContext)
            .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, muted)
            .setMaxVideoSize(screenBounds.first, screenBounds.second)
            .build()
    }

    fun deactivate(ownerToken: Any, playerView: PlayerView?) {
        val player = internalPlayer ?: return
        if (playerView != null && playerView.player === player) {
            playerView.player = null
        }
        if (activeOwnerToken === ownerToken) {
            saveCurrentPosition()
            activeListener?.let { player.removeListener(it) }
            activeListener = null
            if (activePlayerView?.player === player) {
                activePlayerView?.player = null
            }
            activePlayerView = null
            activeOwnerToken = null
            activeVideoUrl = null
            player.playWhenReady = false
            player.pause()
            player.stop()
            player.clearMediaItems()
            player.clearVideoSurface()
        }
    }

    fun release() {
        val player = internalPlayer ?: return
        saveCurrentPosition()
        activeListener?.let { player.removeListener(it) }
        activeListener = null
        if (activePlayerView?.player === player) {
            activePlayerView?.player = null
        }
        activePlayerView = null
        activeOwnerToken = null
        activeVideoUrl = null
        player.playWhenReady = false
        player.clearVideoSurface()
        player.stop()
        player.release()
        internalPlayer = null
    }
}

@OptIn(UnstableApi::class)
@Composable
private fun LiveMp4FullScreenPlayer(
    videoUrl: String,
    fallbackVideoUrl: String? = null,
    thumbnailUrl: String,
    isActive: Boolean,
    muted: Boolean,
    sharedExoPlayer: SharedDetailExoPlayer,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var isHostStarted by remember {
        mutableStateOf(lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED))
    }
    var isHostResumed by remember {
        mutableStateOf(lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))
    }
    var useFallbackUrl by remember(videoUrl, fallbackVideoUrl) { mutableStateOf(false) }
    var playbackFailed by remember(videoUrl, fallbackVideoUrl) { mutableStateOf(false) }
    val activeVideoUrl = if (useFallbackUrl && !fallbackVideoUrl.isNullOrBlank()) {
        fallbackVideoUrl
    } else {
        videoUrl
    }
    var isVideoReady by remember(activeVideoUrl) { mutableStateOf(false) }
    var hasRenderedFirstFrame by remember(activeVideoUrl) { mutableStateOf(false) }

    DisposableEffect(lifecycleOwner, activeVideoUrl) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> {
                    isHostStarted = true
                    if (com.kuroanimelivewallpapers.app.BuildConfig.DEBUG) {
                        runCatching { Log.d("KuroLifecycle", "LiveMp4FullScreenPlayer ON_START url=$activeVideoUrl") }
                    }
                }

                Lifecycle.Event.ON_RESUME -> {
                    isHostStarted = true
                    isHostResumed = true
                    if (com.kuroanimelivewallpapers.app.BuildConfig.DEBUG) {
                        runCatching { Log.d("KuroLifecycle", "LiveMp4FullScreenPlayer ON_RESUME url=$activeVideoUrl") }
                    }
                }

                Lifecycle.Event.ON_PAUSE -> {
                    // Keep TextureView + PlayerView mounted during ON_PAUSE so dialogs/translucent overlays
                    // preserve the last video frame without tearing down the surface.
                    isHostResumed = false
                    if (com.kuroanimelivewallpapers.app.BuildConfig.DEBUG) {
                        runCatching { Log.d("KuroLifecycle", "LiveMp4FullScreenPlayer ON_PAUSE url=$activeVideoUrl") }
                    }
                }

                Lifecycle.Event.ON_STOP -> {
                    // Activity stopped (e.g. Live Wallpaper Picker or Native Ad browser): free hardware
                    // MediaCodec immediately and restore cover thumbnail until ON_START + first frame.
                    isHostResumed = false
                    isHostStarted = false
                    isVideoReady = false
                    hasRenderedFirstFrame = false
                    if (com.kuroanimelivewallpapers.app.BuildConfig.DEBUG) {
                        runCatching { Log.d("KuroLifecycle", "LiveMp4FullScreenPlayer ON_STOP url=$activeVideoUrl") }
                    }
                }

                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    val shouldMountPlayer = isActive && isHostStarted && !playbackFailed

    LaunchedEffect(isActive, activeVideoUrl) {
        if (!isActive) {
            isVideoReady = false
            hasRenderedFirstFrame = false
        }
    }

    Box(modifier = modifier) {
        var bypassThumbCache by remember(thumbnailUrl) { mutableStateOf(false) }
        val thumbRequest = remember(thumbnailUrl, bypassThumbCache) {
            ImageRequest.Builder(context)
                .data(thumbnailUrl)
                .size(540, 960)
                .precision(Precision.INEXACT)
                .scale(Scale.FILL)
                .memoryCachePolicy(if (bypassThumbCache) CachePolicy.WRITE_ONLY else CachePolicy.ENABLED)
                .diskCachePolicy(if (bypassThumbCache) CachePolicy.WRITE_ONLY else CachePolicy.ENABLED)
                .build()
        }

        if (shouldMountPlayer) {
            ActiveExoPlayerOverlay(
                videoUrl = activeVideoUrl,
                muted = muted,
                isHostResumed = isHostResumed,
                sharedExoPlayer = sharedExoPlayer,
                onReadyChanged = { ready ->
                    isVideoReady = ready
                },
                onFirstFrameRendered = {
                    hasRenderedFirstFrame = true
                    isVideoReady = true
                },
                onFatalError = { error ->
                    val canTryFallback = !useFallbackUrl &&
                        !fallbackVideoUrl.isNullOrBlank() &&
                        fallbackVideoUrl != activeVideoUrl
                    if (canTryFallback) {
                        if (BuildConfig.DEBUG) {
                            runCatching {
                                Log.w(
                                    "LIVE_DEBUG",
                                    "Preview playback failed ($activeVideoUrl), falling back to fullUrl=$fallbackVideoUrl",
                                    error,
                                )
                            }
                        }
                        isVideoReady = false
                        hasRenderedFirstFrame = false
                        useFallbackUrl = true
                    } else {
                        if (BuildConfig.DEBUG) {
                            runCatching {
                                Log.e("LIVE_DEBUG", "Video playback failed permanently for $activeVideoUrl", error)
                            }
                        }
                        isVideoReady = false
                        hasRenderedFirstFrame = false
                        playbackFailed = true
                    }
                },
                modifier = Modifier.fillMaxSize(),
            )
        }

        // Cover thumbnail sits ABOVE PlayerView until onRenderedFirstFrame fires, completely
        // preventing uninitialized TextureView black frames on entry, swipe, or return from Ads/Picker.
        if (!shouldMountPlayer || !hasRenderedFirstFrame) {
            AsyncImage(
                model = thumbRequest,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                onError = {
                    if (!bypassThumbCache) {
                        bypassThumbCache = true
                    }
                },
                modifier = Modifier.fillMaxSize(),
            )
        }

        if (shouldMountPlayer && !hasRenderedFirstFrame && !isVideoReady) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(
                    color = CrimsonBlade,
                    strokeWidth = 3.dp,
                    modifier = Modifier.size(34.dp),
                )
            }
        }

        if (playbackFailed) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 24.dp, vertical = 120.dp),
                contentAlignment = Alignment.Center,
            ) {
                Surface(
                    shape = RoundedCornerShape(50),
                    color = Color.Black.copy(alpha = 0.72f),
                    border = BorderStroke(1.dp, CrimsonBlade.copy(alpha = 0.6f)),
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .clickable {
                            playbackFailed = false
                            useFallbackUrl = false
                        }
                        .testTag("live_video_retry_pill"),
                ) {
                    Text(
                        text = "Video preview unavailable · Tap to retry",
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                        color = InkWhite,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                    )
                }
            }
        }
    }
}


private class PlayerViewHolder(
    var view: PlayerView? = null,
)

@OptIn(UnstableApi::class)
@Composable
private fun ActiveExoPlayerOverlay(
    videoUrl: String,
    muted: Boolean,
    isHostResumed: Boolean,
    sharedExoPlayer: SharedDetailExoPlayer,
    onReadyChanged: (Boolean) -> Unit = {},
    onFirstFrameRendered: () -> Unit = {},
    onFatalError: (PlaybackException) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val ownerToken = remember { Any() }
    val latestOnReadyChanged by rememberUpdatedState(onReadyChanged)
    val latestOnFirstFrameRendered by rememberUpdatedState(onFirstFrameRendered)
    val latestOnFatalError by rememberUpdatedState(onFatalError)
    val latestMuted by rememberUpdatedState(muted)
    val latestIsHostResumed by rememberUpdatedState(isHostResumed)
    val playerViewHolder = remember { PlayerViewHolder() }

    val listener = remember(ownerToken, videoUrl) {
        object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                latestOnReadyChanged(playbackState == Player.STATE_READY)
            }

            override fun onRenderedFirstFrame() {
                if (com.kuroanimelivewallpapers.app.BuildConfig.DEBUG) {
                    runCatching { Log.d("KuroLifecycle", "ActiveExoPlayerOverlay onRenderedFirstFrame url=$videoUrl") }
                }
                latestOnFirstFrameRendered()
            }

            override fun onPlayerError(error: PlaybackException) {
                if (BuildConfig.DEBUG) {
                    runCatching {
                        Log.e(
                            "LIVE_DEBUG",
                            "ExoPlayer error url=$videoUrl code=${error.errorCodeName}",
                            error,
                        )
                    }
                }
                latestOnReadyChanged(false)
                latestOnFatalError(error)
            }
        }
    }

    DisposableEffect(sharedExoPlayer, ownerToken, videoUrl) {
        onDispose {
            latestOnReadyChanged(false)
            if (!latestIsHostResumed) {
                // Unmounted due to ON_STOP (picker / ad browser) -> release hardware MediaCodec immediately
                sharedExoPlayer.releaseForStop(ownerToken = ownerToken)
            } else {
                sharedExoPlayer.deactivate(ownerToken = ownerToken, playerView = playerViewHolder.view)
            }
        }
    }

    LaunchedEffect(sharedExoPlayer, ownerToken, isHostResumed, videoUrl) {
        if (isHostResumed) {
            val previewCache = DetailVideoPreviewCache.getOrInit(context)
            sharedExoPlayer.activate(
                ownerToken = ownerToken,
                playerView = playerViewHolder.view,
                videoUrl = videoUrl,
                muted = latestMuted,
                shouldPlayNow = true,
                listener = listener,
                onReadyStateSnapshot = { ready ->
                    latestOnReadyChanged(ready)
                    if (ready) {
                        latestOnFirstFrameRendered()
                    }
                },
                cache = previewCache,
            )
        } else {
            sharedExoPlayer.pauseForLifecycle(ownerToken = ownerToken)
        }
    }

    LaunchedEffect(sharedExoPlayer, ownerToken, muted) {
        sharedExoPlayer.updateAudioConfig(ownerToken = ownerToken, muted = muted)
    }

    AndroidView(
        factory = { ctx ->
            val inflated = LayoutInflater.from(ctx)
                .inflate(R.layout.view_live_texture_player, null, false) as PlayerView
            inflated.apply {
                useController = false
                resizeMode = AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                setShutterBackgroundColor(android.graphics.Color.TRANSPARENT)
                playerViewHolder.view = this
                sharedExoPlayer.bindView(ownerToken = ownerToken, playerView = this)
            }
        },
        update = { view ->
            playerViewHolder.view = view
            sharedExoPlayer.bindView(ownerToken = ownerToken, playerView = view)
        },
        onRelease = { view ->
            view.player = null
            if (playerViewHolder.view === view) {
                playerViewHolder.view = null
            }
        },
        modifier = modifier,
    )
}


@Composable
private fun WallpaperTargetDialog(
    onDismiss: () -> Unit,
    onSelectTarget: (WallpaperTarget, WallpaperScaleMode) -> Unit,
) {
    var selectedScaleMode by remember { mutableStateOf(WallpaperScaleMode.CENTER_CROP) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = ObsidianSurface,
        titleContentColor = InkWhite,
        textContentColor = InkMuted,
        title = {
            Text("Apply Wallpaper", style = MaterialTheme.typography.headlineMedium)
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "Applied at full native resolution with true-to-screen framing.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    WallpaperScaleMode.entries.forEach { mode ->
                        val isSelected = selectedScaleMode == mode
                        Surface(
                            color = if (isSelected) CrimsonBlade.copy(alpha = 0.22f) else ObsidianSurfaceElevated,
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(
                                width = 1.dp,
                                color = if (isSelected) CrimsonBlade else HairlineBorder,
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .clickable { selectedScaleMode = mode }
                                .testTag("scale_mode_${mode.name.lowercase()}"),
                        ) {
                            Text(
                                text = mode.label,
                                style = MaterialTheme.typography.labelLarge.copy(
                                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                                ),
                                color = if (isSelected) InkWhite else InkMuted,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 10.dp),
                            )
                        }
                    }
                }
                Text(
                    text = selectedScaleMode.subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = InkMuted,
                )
                Spacer(modifier = Modifier.height(2.dp))
                TargetOptionRow(
                    icon = Icons.Rounded.Home,
                    label = WallpaperTarget.HOME.label,
                    onClick = { onSelectTarget(WallpaperTarget.HOME, selectedScaleMode) },
                )
                TargetOptionRow(
                    icon = Icons.Rounded.Lock,
                    label = WallpaperTarget.LOCK.label,
                    onClick = { onSelectTarget(WallpaperTarget.LOCK, selectedScaleMode) },
                )
                TargetOptionRow(
                    icon = KuroIcons.PhoneAndroid,
                    label = WallpaperTarget.BOTH.label,
                    onClick = { onSelectTarget(WallpaperTarget.BOTH, selectedScaleMode) },
                )
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel", color = InkMuted)
            }
        },
    )
}


@Composable
private fun TargetOptionRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    onClick: () -> Unit,
) {
    Surface(
        color = ObsidianSurfaceElevated,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, HairlineBorder),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = CrimsonBlade,
            )
            Spacer(modifier = Modifier.width(12.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.titleMedium,
                color = InkWhite,
            )
        }
    }
}



