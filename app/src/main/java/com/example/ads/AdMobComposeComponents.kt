package com.example.ads

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.graphics.Color as AndroidColor
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.RememberObserver
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.KuroWallApplication
import com.kuroanimelivewallpapers.app.BuildConfig
import com.kuroanimelivewallpapers.app.R
import com.example.domain.model.AnimeCategory
import com.example.domain.model.AppWallpaper
import com.example.ui.components.ShimmerBox
import com.example.ui.theme.CyberCyan
import com.example.ui.theme.ElectricViolet
import com.example.ui.theme.HairlineBorder
import com.example.ui.theme.InkMuted
import com.example.ui.theme.InkWhite
import com.example.ui.theme.ObsidianSurfaceElevated
import com.example.ui.theme.ObsidianVoid
import com.google.android.gms.ads.AdListener
import com.google.android.gms.ads.AdLoader
import com.google.android.gms.ads.AdRequest
import com.google.android.gms.ads.AdSize
import com.google.android.gms.ads.AdView
import com.google.android.gms.ads.LoadAdError
import com.google.android.gms.ads.VideoOptions
import com.google.android.gms.ads.nativead.AdChoicesView
import com.google.android.gms.ads.nativead.MediaView
import com.google.android.gms.ads.nativead.NativeAd
import com.google.android.gms.ads.nativead.NativeAdOptions
import com.google.android.gms.ads.nativead.NativeAdView
import java.util.UUID
import kotlinx.coroutines.delay

enum class NativeAdStyle {
    /** Full-width split landscape/media card interspersed every 6-8 items in the grid. */
    GRID_CARD,

    /** Full-height swipeable Native Ad page shown every 5 items in Detail HorizontalPager. */
    FULL_PAGER,

    /** Compact Native Ad card pinned below metadata & actions on the Detail screen. */
    DETAIL_BOTTOM,

    /** Sleek horizontal inline Native Ad banner placed between Trending Color and Trending Categories on Search screen. */
    SEARCH_BANNER,

    /** Full-height vertical Native Ad card sized to fill the 430.dp Double Wallpapers VerticalPager slot. */
    DOUBLE_VERTICAL,
}

sealed interface WallpaperGridEntry {
    data class WallpaperItem(
        val wallpaper: AppWallpaper,
        val originalIndex: Int,
    ) : WallpaperGridEntry

    data class NativeAdSlot(
        val slotKey: String,
    ) : WallpaperGridEntry
}

sealed interface DetailPagerEntry {
    data class WallpaperPage(
        val wallpaper: AppWallpaper,
        val wallpaperIndex: Int,
    ) : DetailPagerEntry

    data class NativeAdPage(
        val slotKey: String,
    ) : DetailPagerEntry
}

/**
 * Intersperses 1 NativeAdSlot after every [interval] wallpaper items when [wallpapers] has at least
 * [interval] items, without ever placing two Native Ads consecutively.
 */
fun buildFeedWithNativeAds(
    wallpapers: List<AppWallpaper>,
    interval: Int = AdMobConstants.GRID_NATIVE_AD_INTERVAL,
): List<WallpaperGridEntry> {
    if (wallpapers.isEmpty()) return emptyList()
    val safeInterval = interval.coerceAtLeast(1)
    if (wallpapers.size < safeInterval) {
        return wallpapers.mapIndexed { index, wallpaper ->
            WallpaperGridEntry.WallpaperItem(wallpaper = wallpaper, originalIndex = index)
        }
    }
    val result = ArrayList<WallpaperGridEntry>(wallpapers.size + wallpapers.size / safeInterval + 1)
    wallpapers.forEachIndexed { index, wallpaper ->
        result += WallpaperGridEntry.WallpaperItem(wallpaper = wallpaper, originalIndex = index)
        if ((index + 1) % safeInterval == 0) {
            result += WallpaperGridEntry.NativeAdSlot(slotKey = "grid_ad_${index + 1}")
        }
    }
    return result
}

/**
 * Intersperses 1 full-page Native Ad after every [interval] wallpapers in the Detail HorizontalPager.
 */
fun buildDetailPagerEntries(
    wallpapers: List<AppWallpaper>,
    interval: Int = AdMobConstants.DETAIL_PAGER_NATIVE_AD_INTERVAL,
): List<DetailPagerEntry> {
    if (wallpapers.isEmpty()) return emptyList()
    val safeInterval = interval.coerceAtLeast(1)
    val entries = ArrayList<DetailPagerEntry>(wallpapers.size + wallpapers.size / safeInterval + 1)
    wallpapers.forEachIndexed { index, wallpaper ->
        entries += DetailPagerEntry.WallpaperPage(wallpaper = wallpaper, wallpaperIndex = index)
        if ((index + 1) % safeInterval == 0 && index < wallpapers.lastIndex) {
            entries += DetailPagerEntry.NativeAdPage(slotKey = "pager_ad_${index + 1}")
        }
    }
    return entries
}

fun mapWallpaperIndexToPagerPosition(
    entries: List<DetailPagerEntry>,
    wallpaperIndex: Int,
): Int {
    if (entries.isEmpty()) return 0
    val found = entries.indexOfFirst {
        it is DetailPagerEntry.WallpaperPage && it.wallpaperIndex == wallpaperIndex
    }
    return found.coerceAtLeast(0)
}

sealed interface CategoryGridEntry {
    data class CategoryItem(
        val category: AnimeCategory,
        val originalIndex: Int,
    ) : CategoryGridEntry

    data class NativeAdSlot(
        val slotKey: String,
        val afterItemCount: Int,
    ) : CategoryGridEntry
}

/**
 * Calculates progressive item counts after which Native Ads are inserted to prevent user fatigue.
 * Sequence for initialGap=6, gapStep=2:
 * - Ad 1 after 6 items (item threshold 6)
 * - Ad 2 after 8 more items (item threshold 14)
 * - Ad 3 after 10 more items (item threshold 24)
 * - Ad 4 after 12 more items (item threshold 36), etc.
 * Only thresholds strictly less than [totalItems] are returned so no orphan ad trails at the end.
 */
fun calculateProgressiveAdPositions(
    totalItems: Int,
    initialGap: Int = AdMobConstants.ANIME_200_INITIAL_AD_GAP,
    gapStep: Int = AdMobConstants.ANIME_200_AD_GAP_STEP,
): List<Int> {
    if (totalItems <= 0 || initialGap <= 0) return emptyList()
    val positions = mutableListOf<Int>()
    var currentGap = initialGap
    var nextThreshold = currentGap
    while (nextThreshold < totalItems) {
        positions += nextThreshold
        currentGap += gapStep.coerceAtLeast(0)
        nextThreshold += currentGap
    }
    return positions
}

/**
 * Intersperses full-width Native Ad slots inside the Anime 200 list/grid at progressive gaps
 * (6, +8 = 14, +10 = 24, +12 = 36, ...).
 */
fun buildCategoriesWithProgressiveAds(
    categories: List<AnimeCategory>,
    initialGap: Int = AdMobConstants.ANIME_200_INITIAL_AD_GAP,
    gapStep: Int = AdMobConstants.ANIME_200_AD_GAP_STEP,
): List<CategoryGridEntry> {
    if (categories.isEmpty()) return emptyList()
    val thresholds = calculateProgressiveAdPositions(
        totalItems = categories.size,
        initialGap = initialGap,
        gapStep = gapStep,
    ).toSet()
    if (thresholds.isEmpty()) {
        return categories.mapIndexed { index, category ->
            CategoryGridEntry.CategoryItem(category = category, originalIndex = index)
        }
    }

    val entries = ArrayList<CategoryGridEntry>(categories.size + thresholds.size)
    categories.forEachIndexed { index, category ->
        entries += CategoryGridEntry.CategoryItem(category = category, originalIndex = index)
        val countSoFar = index + 1
        if (countSoFar in thresholds) {
            entries += CategoryGridEntry.NativeAdSlot(
                slotKey = "anime200_ad_$countSoFar",
                afterItemCount = countSoFar,
            )
        }
    }
    return entries
}

tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

/**
 * Anchored Adaptive Banner Ad that scales dynamically to available screen width.
 * Placed inside dedicated layout space (e.g. Scaffold bottomBar) with divider + safe margin
 * so it NEVER overlaps navigation bars, buttons, or wallpaper grid content.
 */
@Composable
fun AdaptiveBannerAd(
    adUnitId: String = BuildConfig.ADMOB_BANNER_AD_UNIT_ID,
    topSafeMargin: Dp = 24.dp,
    isVisible: Boolean = true,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val isPreview = LocalInspectionMode.current
    val density = LocalDensity.current
    val consentManager = remember(context) {
        (context.applicationContext as? KuroWallApplication)?.container?.consentManager
    }
    val canRequestAds = if (isPreview) {
        true
    } else {
        consentManager?.canRequestAds?.collectAsStateWithLifecycle()?.value ?: false
    }

    var isAdFailed by remember(adUnitId) { mutableStateOf(false) }
    var isAdLoaded by remember(adUnitId) { mutableStateOf(false) }
    var retryAttempt by remember(adUnitId) { mutableIntStateOf(0) }
    var reloadNonce by remember(adUnitId) { mutableIntStateOf(0) }

    LaunchedEffect(isAdFailed, retryAttempt, canRequestAds) {
        if (isAdFailed && canRequestAds && retryAttempt < 3) {
            val backoffMs = when (retryAttempt) {
                0 -> 15_000L
                1 -> 30_000L
                else -> 60_000L
            }
            delay(backoffMs)
            retryAttempt += 1
            isAdFailed = false
            reloadNonce += 1
        }
    }

    if (!isPreview && !canRequestAds) return

    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .then(
                if (isVisible) {
                    Modifier.wrapContentHeight()
                } else {
                    Modifier
                        .height(0.dp)
                        .clipToBounds()
                },
            )
            .background(ObsidianVoid)
            .testTag("adaptive_banner_container"),
        contentAlignment = Alignment.Center,
    ) {
        val adWidthDp = maxWidth.value.toInt().coerceAtLeast(320)
        val adSize = remember(adWidthDp) {
            AdSize.getCurrentOrientationAnchoredAdaptiveBannerAdSize(context, adWidthDp)
        }
        val bannerHeightDp = remember(adSize, density) {
            val px = runCatching { adSize.getHeightInPixels(context) }.getOrDefault(0)
            if (px > 0) with(density) { px.toDp() } else adSize.height.coerceAtLeast(50).dp
        }

        Column(modifier = Modifier.fillMaxWidth()) {
            if (isVisible && topSafeMargin > 0.dp) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(topSafeMargin)
                        .background(ObsidianVoid)
                        .padding(horizontal = 12.dp),
                    contentAlignment = Alignment.BottomStart,
                ) {
                    Text(
                        text = stringResource(id = R.string.ad_badge_label),
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold,
                        ),
                        color = InkMuted.copy(alpha = 0.72f),
                        modifier = Modifier.padding(bottom = 2.dp),
                    )
                }
            }
            if (isVisible) {
                HorizontalDivider(thickness = 1.dp, color = HairlineBorder)
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(bannerHeightDp)
                    .background(Color(0xFF100E18)),
                contentAlignment = Alignment.Center,
            ) {
                if (isPreview) {
                    Text(
                        text = "Ad • Adaptive Banner (${adSize.width}x${adSize.height})",
                        style = MaterialTheme.typography.labelSmall,
                        color = InkMuted,
                    )
                } else {
                    val adView = remember(adUnitId, adWidthDp, reloadNonce) {
                        AdView(context).apply {
                            this.adUnitId = adUnitId
                            setAdSize(adSize)
                            adListener = object : AdListener() {
                                override fun onAdLoaded() {
                                    isAdLoaded = true
                                    isAdFailed = false
                                    retryAttempt = 0
                                }

                                override fun onAdFailedToLoad(error: LoadAdError) {
                                    isAdLoaded = false
                                    isAdFailed = true
                                }
                            }
                        }
                    }

                    LaunchedEffect(adView) {
                        adView.loadAd(AdRequest.Builder().build())
                    }

                    LaunchedEffect(adView, isVisible) {
                        runCatching {
                            if (!isVisible) {
                                adView.pause()
                            } else if (lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                                adView.resume()
                            }
                        }
                    }

                    DisposableEffect(lifecycleOwner, adView) {
                        val observer = LifecycleEventObserver { _, event ->
                            when (event) {
                                Lifecycle.Event.ON_RESUME -> {
                                    if (isVisible) {
                                        runCatching { adView.resume() }
                                    }
                                }
                                Lifecycle.Event.ON_PAUSE -> runCatching { adView.pause() }
                                else -> Unit
                            }
                        }
                        lifecycleOwner.lifecycle.addObserver(observer)
                        onDispose {
                            lifecycleOwner.lifecycle.removeObserver(observer)
                            adView.destroy()
                        }
                    }

                    if (!isAdLoaded || isAdFailed) {
                        Text(
                            text = stringResource(id = R.string.ad_sponsored_label),
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                            color = InkMuted.copy(alpha = 0.6f),
                        )
                    }

                    if (!isAdFailed) {
                        key(adView) {
                            AndroidView(
                                factory = { adView },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(bannerHeightDp),
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * Policy-compliant Inline Adaptive Banner Ad for scrollable content feeds (e.g. SearchScreen):
 * - Uses [AdSize.getInlineAdaptiveBannerAdSize] with a fixed reserved container height (zero layout shift)
 * - Separated top "Ad" attribution badge outside the AdView canvas
 * - Wraps [AndroidView] in `key(adView)` for clean recreation on retry/width changes
 */
@Composable
fun InlineAdaptiveBannerAd(
    adUnitId: String = BuildConfig.ADMOB_BANNER_AD_UNIT_ID,
    maxHeightDp: Int = 100,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val isPreview = LocalInspectionMode.current
    val consentManager = remember(context) {
        (context.applicationContext as? KuroWallApplication)?.container?.consentManager
    }
    val canRequestAds = if (isPreview) {
        true
    } else {
        consentManager?.canRequestAds?.collectAsStateWithLifecycle()?.value ?: false
    }

    var isAdFailed by remember(adUnitId) { mutableStateOf(false) }
    var isAdLoaded by remember(adUnitId) { mutableStateOf(false) }
    var retryAttempt by remember(adUnitId) { mutableIntStateOf(0) }
    var reloadNonce by remember(adUnitId) { mutableIntStateOf(0) }

    LaunchedEffect(isAdFailed, retryAttempt, canRequestAds) {
        if (isAdFailed && canRequestAds && retryAttempt < 3) {
            val backoffMs = when (retryAttempt) {
                0 -> 15_000L
                1 -> 30_000L
                else -> 60_000L
            }
            delay(backoffMs)
            retryAttempt += 1
            isAdFailed = false
            reloadNonce += 1
        }
    }

    if (!isPreview && !canRequestAds) return

    val safeMaxHeightDp = maxHeightDp.coerceAtLeast(50)
    val totalReservedHeight = (safeMaxHeightDp + 24).dp
    val shape = RoundedCornerShape(14.dp)

    Surface(
        shape = shape,
        color = Color(0xFF1F1A2E),
        border = BorderStroke(1.2.dp, ElectricViolet.copy(alpha = 0.52f)),
        modifier = modifier
            .fillMaxWidth()
            .height(totalReservedHeight)
            .clip(shape)
            .testTag("inline_adaptive_banner_container"),
    ) {
        BoxWithConstraints(
            modifier = Modifier.fillMaxSize(),
        ) {
            val adWidthDp = maxWidth.value.toInt().coerceAtLeast(300)
            val adSize = remember(adWidthDp, safeMaxHeightDp) {
                AdSize.getInlineAdaptiveBannerAdSize(adWidthDp, safeMaxHeightDp)
            }

            Column(
                modifier = Modifier.fillMaxSize(),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(24.dp)
                        .padding(horizontal = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    AdBadgeChip()
                    Text(
                        text = stringResource(id = R.string.ad_sponsored_label),
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                        color = InkMuted.copy(alpha = 0.72f),
                    )
                }

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(safeMaxHeightDp.dp)
                        .background(Color(0xFF14111F)),
                    contentAlignment = Alignment.Center,
                ) {
                    if (isPreview) {
                        Text(
                            text = "Ad • Inline Adaptive Banner (${adWidthDp}x$safeMaxHeightDp)",
                            style = MaterialTheme.typography.labelSmall,
                            color = InkMuted,
                        )
                    } else {
                        val adView = remember(adUnitId, adWidthDp, safeMaxHeightDp, reloadNonce) {
                            AdView(context).apply {
                                this.adUnitId = adUnitId
                                setAdSize(adSize)
                                adListener = object : AdListener() {
                                    override fun onAdLoaded() {
                                        isAdLoaded = true
                                        isAdFailed = false
                                        retryAttempt = 0
                                    }

                                    override fun onAdFailedToLoad(error: LoadAdError) {
                                        isAdLoaded = false
                                        isAdFailed = true
                                    }
                                }
                            }
                        }

                        LaunchedEffect(adView) {
                            adView.loadAd(AdRequest.Builder().build())
                        }

                        DisposableEffect(lifecycleOwner, adView) {
                            val observer = LifecycleEventObserver { _, event ->
                                when (event) {
                                    Lifecycle.Event.ON_RESUME -> runCatching { adView.resume() }
                                    Lifecycle.Event.ON_PAUSE -> runCatching { adView.pause() }
                                    else -> Unit
                                }
                            }
                            lifecycleOwner.lifecycle.addObserver(observer)
                            onDispose {
                                lifecycleOwner.lifecycle.removeObserver(observer)
                                adView.destroy()
                            }
                        }

                        if (!isAdLoaded || isAdFailed) {
                            Text(
                                text = stringResource(id = R.string.ad_sponsored_label),
                                style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                                color = InkMuted.copy(alpha = 0.6f),
                            )
                        }

                        if (!isAdFailed) {
                            key(adView) {
                                AndroidView(
                                    factory = { adView },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(safeMaxHeightDp.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

private data class ManagedNativeAdState(
    val nativeAd: NativeAd? = null,
    val isLoading: Boolean = true,
    val isFailed: Boolean = false,
)

private class ManagedNativeAdHolder(
    initialAd: NativeAd?,
    isPreview: Boolean,
    private val managedBySlotCache: Boolean,
    private val onReleaseOwner: () -> Unit = {},
) : RememberObserver {
    var heldAd: NativeAd? = initialAd
        private set

    var state by mutableStateOf(
        ManagedNativeAdState(
            nativeAd = initialAd,
            isLoading = !isPreview && initialAd == null,
            isFailed = false,
        ),
    )
        private set

    fun replaceAd(newAd: NativeAd) {
        if (heldAd === newAd) return
        if (!managedBySlotCache) {
            heldAd?.destroy()
        }
        heldAd = newAd
        state = ManagedNativeAdState(
            nativeAd = newAd,
            isLoading = false,
            isFailed = false,
        )
    }

    fun markFailed() {
        if (heldAd == null) {
            state = ManagedNativeAdState(
                nativeAd = null,
                isLoading = false,
                isFailed = true,
            )
        }
    }

    fun release() {
        val toDestroy = heldAd
        heldAd = null
        state = ManagedNativeAdState(
            nativeAd = null,
            isLoading = false,
            isFailed = false,
        )
        onReleaseOwner()
        if (!managedBySlotCache) {
            toDestroy?.destroy()
        }
    }

    override fun onRemembered() = Unit

    override fun onForgotten() {
        release()
    }

    override fun onAbandoned() {
        release()
    }
}

private fun loadSingleNativeAdDirect(
    context: Context,
    adUnitId: String,
    onLoaded: (NativeAd) -> Unit,
    onFailed: () -> Unit,
) {
    val videoOptions = VideoOptions.Builder()
        .setStartMuted(true)
        .build()
    val adOptions = NativeAdOptions.Builder()
        .setAdChoicesPlacement(NativeAdOptions.ADCHOICES_TOP_RIGHT)
        .setVideoOptions(videoOptions)
        .build()

    runCatching {
        val adLoader = AdLoader.Builder(context, adUnitId)
            .forNativeAd { loadedAd -> onLoaded(loadedAd) }
            .withAdListener(
                object : AdListener() {
                    override fun onAdFailedToLoad(error: LoadAdError) {
                        onFailed()
                    }
                },
            )
            .withNativeAdOptions(adOptions)
            .build()

        adLoader.loadAd(AdRequest.Builder().build())
    }.onFailure {
        onFailed()
    }
}

/**
 * Memory-safe NativeAd loader backed by [NativeAdManager]'s preload queue:
 * - Synchronously pulls a preloaded [NativeAd] from the buffer on first composition when ready
 *   (zero layout shift / blank flash) and triggers immediate background refill
 * - Falls back to queuing a waiter on [NativeAdManager] if the buffer was momentarily empty
 * - Destroys active [NativeAd] strictly via [DisposableEffect] (and [RememberObserver]) whenever
 *   the item scrolls off-screen or the parent screen leaves composition
 */
@Composable
private fun rememberManagedNativeAd(
    adUnitId: String,
    slotKey: String,
    adManager: NativeAdManager?,
    canRequestAds: Boolean,
    requestEnabled: Boolean,
): ManagedNativeAdState {
    val context = LocalContext.current
    val isPreview = LocalInspectionMode.current
    val useSlotCache = !isPreview && adManager != null && adUnitId == adManager.adUnitId && slotKey.isNotBlank()
    val ownerToken = remember(adUnitId, slotKey) { Any() }

    val holder = remember(adUnitId, slotKey, adManager, isPreview, canRequestAds, ownerToken) {
        val initial = if (!isPreview && canRequestAds && adManager != null && adUnitId == adManager.adUnitId) {
            adManager.getCachedSlotAd(slotKey, ownerToken)
                ?: if (requestEnabled) {
                    adManager.popAd()?.also { popped ->
                        if (slotKey.isNotBlank()) {
                            adManager.putCachedSlotAd(slotKey, popped, ownerToken)
                        }
                    }
                } else {
                    null
                }
        } else {
            null
        }
        ManagedNativeAdHolder(
            initialAd = initial,
            isPreview = isPreview,
            managedBySlotCache = useSlotCache,
            onReleaseOwner = {
                if (useSlotCache) {
                    adManager?.releaseSlotOwner(slotKey, ownerToken)
                }
            },
        )
    }

    if (isPreview || !canRequestAds || !requestEnabled) return holder.state

    DisposableEffect(adUnitId, slotKey, adManager, holder, canRequestAds, requestEnabled, ownerToken) {
        var disposed = false
        var cancelPendingRequest: (() -> Unit)? = null

        if (holder.heldAd == null) {
            val cached = if (adManager != null && adUnitId == adManager.adUnitId) {
                adManager.getCachedSlotAd(slotKey, ownerToken)
            } else {
                null
            }
            if (cached != null) {
                holder.replaceAd(cached)
            } else if (adManager != null && adUnitId == adManager.adUnitId) {
                cancelPendingRequest = adManager.requestAd(
                    onLoaded = { loadedAd ->
                        if (disposed) {
                            if (slotKey.isNotBlank()) {
                                adManager.putCachedSlotAd(slotKey, loadedAd, ownerToken = null)
                            } else {
                                loadedAd.destroy()
                            }
                        } else {
                            if (slotKey.isNotBlank()) {
                                adManager.putCachedSlotAd(slotKey, loadedAd, ownerToken = ownerToken)
                            }
                            holder.replaceAd(loadedAd)
                        }
                    },
                    onFailed = {
                        if (!disposed) {
                            holder.markFailed()
                        }
                    },
                )
            } else {
                loadSingleNativeAdDirect(
                    context = context,
                    adUnitId = adUnitId,
                    onLoaded = { loadedAd ->
                        if (disposed) {
                            loadedAd.destroy()
                        } else {
                            holder.replaceAd(loadedAd)
                        }
                    },
                    onFailed = {
                        if (!disposed) {
                            holder.markFailed()
                        }
                    },
                )
            }
        }

        onDispose {
            disposed = true
            cancelPendingRequest?.invoke()
            cancelPendingRequest = null
            holder.release()
        }
    }

    return holder.state
}

/**
 * Policy-compliant Reusable Compose NativeAdView Wrapper:
 * - Pulls preloaded ads instantaneously from [NativeAdManager]'s buffer queue & LRU slot cache
 * - Fixed slot heights so loading/failure/tab-switching NEVER shifts adjacent content under user touch
 * - Distinct background (#1F1A2E) and ElectricViolet border separating ad from wallpaper cards
 * - High-contrast "Ad" label (>= 10sp) + Google AdChoicesView in the top-right corner
 */
@Composable
fun NativeAdCard(
    style: NativeAdStyle,
    slotKey: String,
    modifier: Modifier = Modifier,
    adUnitId: String = BuildConfig.ADMOB_NATIVE_AD_UNIT_ID,
    nativeAdManager: NativeAdManager? = null,
    requestEnabled: Boolean = true,
    containerColor: Color? = null,
    border: BorderStroke? = null,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val isPreview = LocalInspectionMode.current
    val effectiveSlotKey = remember(slotKey) { slotKey.trim() }
    val resolvedManager = remember(context, nativeAdManager) {
        nativeAdManager ?: (context.applicationContext as? KuroWallApplication)?.container?.nativeAdManager
    }
    val consentManager = remember(context) {
        (context.applicationContext as? KuroWallApplication)?.container?.consentManager
    }
    val canRequestAds = if (isPreview) {
        true
    } else {
        consentManager?.canRequestAds?.collectAsStateWithLifecycle()?.value ?: false
    }
    val adState = rememberManagedNativeAd(
        adUnitId = adUnitId,
        slotKey = effectiveSlotKey,
        adManager = resolvedManager,
        canRequestAds = canRequestAds,
        requestEnabled = requestEnabled,
    )

    // Only hide entirely when UMP consent forbids ads; NEVER collapse on load failure so neighboring
    // cards/buttons never jump under the user's finger (Accidental Click prevention).
    if (!isPreview && !canRequestAds) {
        return
    }

    val distinctContainerColor = containerColor ?: if (style == NativeAdStyle.DOUBLE_VERTICAL) {
        ObsidianSurfaceElevated
    } else {
        Color(0xFF1F1A2E)
    }
    val distinctBorder = border ?: if (style == NativeAdStyle.DOUBLE_VERTICAL) {
        BorderStroke(1.dp, HairlineBorder)
    } else {
        BorderStroke(1.5.dp, ElectricViolet.copy(alpha = 0.58f))
    }
    val cornerRadius = when (style) {
        NativeAdStyle.GRID_CARD -> 18.dp
        NativeAdStyle.FULL_PAGER -> 24.dp
        NativeAdStyle.DETAIL_BOTTOM -> 18.dp
        NativeAdStyle.SEARCH_BANNER -> 14.dp
        NativeAdStyle.DOUBLE_VERTICAL -> 20.dp
    }
    val shape = RoundedCornerShape(cornerRadius)

    val containerHeightModifier = when (style) {
        NativeAdStyle.GRID_CARD -> Modifier.fillMaxWidth().heightIn(min = 216.dp).wrapContentHeight()
        NativeAdStyle.FULL_PAGER -> Modifier.fillMaxSize()
        NativeAdStyle.DETAIL_BOTTOM -> Modifier.fillMaxWidth().heightIn(min = 160.dp).wrapContentHeight()
        NativeAdStyle.SEARCH_BANNER -> Modifier.fillMaxWidth().heightIn(min = 76.dp)
        NativeAdStyle.DOUBLE_VERTICAL -> Modifier.fillMaxSize()
    }

    Surface(
        shape = shape,
        color = distinctContainerColor,
        border = distinctBorder,
        shadowElevation = 6.dp,
        modifier = modifier
            .then(containerHeightModifier)
            .clip(shape)
            .testTag("native_ad_card_${style.name.lowercase()}_$slotKey"),
    ) {
        when {
            isPreview -> {
                NativeAdPreviewPlaceholder(style = style)
            }

            adState.isLoading -> {
                val placeholderModifier = if (style == NativeAdStyle.DOUBLE_VERTICAL) {
                    Modifier.fillMaxSize().padding(12.dp)
                } else {
                    Modifier
                        .fillMaxWidth()
                        .height(
                            when (style) {
                                NativeAdStyle.GRID_CARD -> 216.dp
                                NativeAdStyle.FULL_PAGER -> 420.dp
                                NativeAdStyle.DETAIL_BOTTOM -> 116.dp
                                NativeAdStyle.SEARCH_BANNER -> 76.dp
                                NativeAdStyle.DOUBLE_VERTICAL -> 418.dp
                            },
                        )
                        .padding(10.dp)
                }
                Box(modifier = placeholderModifier) {
                    ShimmerBox(
                        modifier = Modifier
                            .fillMaxSize()
                            .clip(RoundedCornerShape(14.dp)),
                    )
                    AdBadgeChip(modifier = Modifier.align(Alignment.TopStart))
                }
            }

            adState.isFailed -> {
                val failedModifier = if (style == NativeAdStyle.DOUBLE_VERTICAL) {
                    Modifier.fillMaxSize().padding(14.dp)
                } else {
                    Modifier
                        .fillMaxWidth()
                        .height(
                            when (style) {
                                NativeAdStyle.GRID_CARD -> 216.dp
                                NativeAdStyle.FULL_PAGER -> 420.dp
                                NativeAdStyle.DETAIL_BOTTOM -> 116.dp
                                NativeAdStyle.SEARCH_BANNER -> 76.dp
                                NativeAdStyle.DOUBLE_VERTICAL -> 418.dp
                            },
                        )
                        .padding(14.dp)
                }
                Box(
                    modifier = failedModifier,
                    contentAlignment = Alignment.Center,
                ) {
                    AdBadgeChip(modifier = Modifier.align(Alignment.TopStart))
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            text = stringResource(id = R.string.ad_sponsored_label),
                            style = MaterialTheme.typography.labelLarge,
                            color = InkWhite.copy(alpha = 0.85f),
                        )
                        if (style == NativeAdStyle.FULL_PAGER) {
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = "Swipe left or right to continue exploring wallpapers",
                                style = MaterialTheme.typography.bodyMedium,
                                color = InkMuted,
                                textAlign = TextAlign.Center,
                            )
                        }
                    }
                }
            }

            adState.nativeAd != null -> {
                val ad = adState.nativeAd
                val adLabelText = stringResource(id = R.string.ad_badge_label)
                val ctaFallbackText = stringResource(id = R.string.ad_cta_fallback)
                var nativeAdViewRef by remember { mutableStateOf<NativeAdView?>(null) }

                DisposableEffect(lifecycleOwner, ad) {
                    var wasStopped = false
                    val observer = LifecycleEventObserver { _, event ->
                        when (event) {
                            Lifecycle.Event.ON_PAUSE -> {
                                if (BuildConfig.DEBUG) {
                                    runCatching {
                                        Log.d("KuroLifecycle", "NativeAdCard ON_PAUSE slot=$slotKey style=$style")
                                    }
                                }
                                runCatching {
                                    ad.mediaContent?.videoController?.pause()
                                }
                            }

                            Lifecycle.Event.ON_STOP -> {
                                wasStopped = true
                                runCatching {
                                    ad.mediaContent?.videoController?.pause()
                                }
                            }

                            Lifecycle.Event.ON_RESUME -> {
                                if (BuildConfig.DEBUG) {
                                    runCatching {
                                        Log.d(
                                            "KuroLifecycle",
                                            "NativeAdCard ON_RESUME slot=$slotKey style=$style hasVideo=${ad.mediaContent?.hasVideoContent()} wasStopped=$wasStopped",
                                        )
                                    }
                                }
                                val view = nativeAdViewRef
                                if (wasStopped && view != null) {
                                    wasStopped = false
                                    bindNativeAd(view, ad, ctaFallbackText)
                                }
                                view?.post {
                                    view.findViewWithTag<MediaView>(TAG_MEDIA)?.let { mv ->
                                        mv.invalidate()
                                        mv.requestLayout()
                                    }
                                    view.invalidate()
                                    view.requestLayout()
                                }
                                runCatching {
                                    if (ad.mediaContent?.hasVideoContent() == true) {
                                        ad.mediaContent?.videoController?.play()
                                    }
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

                AndroidView(
                    factory = { ctx ->
                        buildNativeAdView(
                            context = ctx,
                            style = style,
                            adBadgeText = adLabelText,
                            ctaFallback = ctaFallbackText,
                        ).also { createdView ->
                            nativeAdViewRef = createdView
                        }
                    },
                    update = { view ->
                        nativeAdViewRef = view
                        if (view.getTag(R.id.tag_bound_native_ad) !== ad) {
                            view.setTag(R.id.tag_bound_native_ad, ad)
                            bindNativeAd(view, ad, ctaFallbackText)
                        }
                    },
                    onRelease = { view ->
                        if (nativeAdViewRef === view) {
                            nativeAdViewRef = null
                        }
                        view.findViewWithTag<MediaView>(TAG_MEDIA)?.mediaContent = null
                        view.setTag(R.id.tag_bound_native_ad, null)
                        view.destroy()
                    },
                    modifier = if (
                        style == NativeAdStyle.GRID_CARD ||
                        style == NativeAdStyle.DETAIL_BOTTOM ||
                        style == NativeAdStyle.SEARCH_BANNER
                    ) {
                        Modifier.fillMaxWidth().wrapContentHeight()
                    } else {
                        Modifier.fillMaxSize()
                    },
                )
            }
        }
    }
}

@Composable
private fun AdBadgeChip(modifier: Modifier = Modifier) {
    Surface(
        color = Color(0xFFFFC107),
        shape = RoundedCornerShape(6.dp),
        modifier = modifier,
    ) {
        Text(
            text = stringResource(id = R.string.ad_badge_label),
            fontSize = 11.sp,
            fontWeight = FontWeight.ExtraBold,
            color = Color(0xFF14121D),
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
        )
    }
}

@Composable
private fun NativeAdPreviewPlaceholder(style: NativeAdStyle) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AdBadgeChip()
            Text(
                text = "AdChoices ⓘ",
                fontSize = 11.sp,
                color = CyberCyan,
            )
        }
        Text(
            text = "Native Ad (${style.name})",
            style = MaterialTheme.typography.titleMedium,
            color = InkWhite,
        )
        Text(
            text = "High-contrast Ad label & AdChoices compliant card",
            style = MaterialTheme.typography.bodyMedium,
            color = InkMuted,
        )
    }
}

private const val TAG_HEADLINE = 1001
private const val TAG_BODY = 1002
private const val TAG_ICON = 1003
private const val TAG_MEDIA = 1004
private const val TAG_CTA = 1005
private const val TAG_AD_CHOICES = 1006

private fun Int.dpToPx(context: Context): Int =
    TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP,
        this.toFloat(),
        context.resources.displayMetrics,
    ).toInt()

private fun buildNativeAdView(
    context: Context,
    style: NativeAdStyle,
    adBadgeText: String,
    ctaFallback: String,
): NativeAdView {
    val nativeAdView = NativeAdView(context).apply {
        layoutParams = ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            if (style == NativeAdStyle.FULL_PAGER || style == NativeAdStyle.DOUBLE_VERTICAL) {
                ViewGroup.LayoutParams.MATCH_PARENT
            } else {
                ViewGroup.LayoutParams.WRAP_CONTENT
            },
        )
    }

    val badgeView = TextView(context).apply {
        text = adBadgeText
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f) // Strictly >= 10sp
        setTypeface(Typeface.DEFAULT_BOLD)
        setTextColor(AndroidColor.parseColor("#14121D"))
        setPadding(6.dpToPx(context), 2.dpToPx(context), 6.dpToPx(context), 2.dpToPx(context))
        background = GradientDrawable().apply {
            setColor(AndroidColor.parseColor("#FFC107"))
            cornerRadius = 6.dpToPx(context).toFloat()
        }
    }

    val adChoicesView = AdChoicesView(context).apply {
        tag = TAG_AD_CHOICES
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT,
        )
    }

    val iconView = ImageView(context).apply {
        tag = TAG_ICON
        scaleType = ImageView.ScaleType.CENTER_CROP
        background = GradientDrawable().apply {
            setColor(AndroidColor.parseColor("#2B253C"))
            cornerRadius = 10.dpToPx(context).toFloat()
        }
        clipToOutline = true
    }

    val headlineView = TextView(context).apply {
        tag = TAG_HEADLINE
        setTextColor(AndroidColor.parseColor("#F5F4FA"))
        setTypeface(Typeface.DEFAULT_BOLD)
        maxLines = 3
        ellipsize = TextUtils.TruncateAt.END
        setTextSize(TypedValue.COMPLEX_UNIT_SP, if (style == NativeAdStyle.DETAIL_BOTTOM) 14f else 15f)
    }

    val bodyView = TextView(context).apply {
        tag = TAG_BODY
        setTextColor(AndroidColor.parseColor("#B6B1C9"))
        maxLines = 5
        ellipsize = TextUtils.TruncateAt.END
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
    }

    val ctaButton = TextView(context).apply {
        tag = TAG_CTA
        text = ctaFallback
        setTextColor(AndroidColor.WHITE)
        setTypeface(Typeface.DEFAULT_BOLD)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        gravity = Gravity.CENTER
        isAllCaps = false
        setPadding(12.dpToPx(context), 10.dpToPx(context), 12.dpToPx(context), 10.dpToPx(context))
        background = GradientDrawable(
            GradientDrawable.Orientation.LEFT_RIGHT,
            intArrayOf(
                AndroidColor.parseColor("#7C4DFF"),
                AndroidColor.parseColor("#00B8D4"),
            ),
        ).apply {
            cornerRadius = 14.dpToPx(context).toFloat()
        }
    }

    val mediaView = MediaView(context).apply {
        tag = TAG_MEDIA
    }

    when (style) {
        NativeAdStyle.GRID_CARD -> {
            val rootCol = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                minimumHeight = 216.dpToPx(context)
                layoutParams = FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                )
            }

            // Dedicated topHeader: "Ad" badge left, AdChoices right (NEVER overlapping MediaView)
            val topHeader = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                )
                setPadding(10.dpToPx(context), 8.dpToPx(context), 10.dpToPx(context), 6.dpToPx(context))
            }
            topHeader.addView(badgeView)
            topHeader.addView(
                View(context).apply {
                    layoutParams = LinearLayout.LayoutParams(0, 1, 1f)
                },
            )
            topHeader.addView(adChoicesView)
            rootCol.addView(topHeader)

            val contentRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                minimumHeight = 180.dpToPx(context)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                )
            }

            // Left half: MediaView (>= 120dp x 120dp) without any overlapping overlay views
            val leftMediaFrame = FrameLayout(context).apply {
                minimumWidth = 120.dpToPx(context)
                minimumHeight = 180.dpToPx(context)
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 0.95f)
                setBackgroundColor(AndroidColor.parseColor("#13101D"))
            }
            mediaView.minimumWidth = 120.dpToPx(context)
            mediaView.minimumHeight = 120.dpToPx(context)
            mediaView.layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT,
            )
            leftMediaFrame.addView(mediaView)
            contentRow.addView(leftMediaFrame)

            // Right half: Icon + Headline (maxLines=2) + Body (maxLines=2) + Install CTA (WRAP_CONTENT, minHeight=40dp)
            val rightCol = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.05f)
                setPadding(12.dpToPx(context), 4.dpToPx(context), 12.dpToPx(context), 10.dpToPx(context))
            }

            iconView.layoutParams = LinearLayout.LayoutParams(36.dpToPx(context), 36.dpToPx(context)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                bottomMargin = 6.dpToPx(context)
            }
            rightCol.addView(iconView)

            headlineView.maxLines = 2
            headlineView.ellipsize = TextUtils.TruncateAt.END
            headlineView.gravity = Gravity.CENTER_HORIZONTAL
            headlineView.layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            )
            rightCol.addView(headlineView)

            bodyView.maxLines = 2
            bodyView.ellipsize = TextUtils.TruncateAt.END
            bodyView.gravity = Gravity.CENTER_HORIZONTAL
            bodyView.layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply {
                topMargin = 4.dpToPx(context)
            }
            rightCol.addView(bodyView)

            ctaButton.minimumHeight = 40.dpToPx(context)
            ctaButton.setPadding(12.dpToPx(context), 8.dpToPx(context), 12.dpToPx(context), 8.dpToPx(context))
            ctaButton.layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply {
                topMargin = 10.dpToPx(context)
            }
            rightCol.addView(ctaButton)

            contentRow.addView(rightCol)
            rootCol.addView(contentRow)
            nativeAdView.addView(rootCol)
        }

        NativeAdStyle.FULL_PAGER -> {
            val rootCol = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT,
                )
            }

            // Top bar inside card: Ad badge left, AdChoices right
            val topHeader = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                )
                setPadding(12.dpToPx(context), 10.dpToPx(context), 12.dpToPx(context), 8.dpToPx(context))
            }
            topHeader.addView(badgeView)
            topHeader.addView(
                View(context).apply {
                    layoutParams = LinearLayout.LayoutParams(0, 1, 1f)
                },
            )
            topHeader.addView(adChoicesView)
            rootCol.addView(topHeader)

            // Center MediaView taking remaining height
            mediaView.layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f,
            )
            rootCol.addView(mediaView)

            // Bottom details + CTA button
            val bottomPanel = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                )
                setBackgroundColor(AndroidColor.parseColor("#181424"))
                setPadding(14.dpToPx(context), 12.dpToPx(context), 14.dpToPx(context), 14.dpToPx(context))
            }

            val metaRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                )
            }
            iconView.layoutParams = LinearLayout.LayoutParams(48.dpToPx(context), 48.dpToPx(context)).apply {
                marginEnd = 12.dpToPx(context)
            }
            metaRow.addView(iconView)

            val textCol = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            textCol.addView(headlineView)
            bodyView.layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply {
                topMargin = 3.dpToPx(context)
            }
            textCol.addView(bodyView)
            metaRow.addView(textCol)
            bottomPanel.addView(metaRow)

            ctaButton.layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                48.dpToPx(context),
            ).apply {
                topMargin = 12.dpToPx(context)
            }
            bottomPanel.addView(ctaButton)
            rootCol.addView(bottomPanel)

            nativeAdView.addView(rootCol)
        }

        NativeAdStyle.DETAIL_BOTTOM -> {
            val rootCol = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                )
                setPadding(12.dpToPx(context), 8.dpToPx(context), 12.dpToPx(context), 10.dpToPx(context))
            }

            // Top micro-row: "Ad" badge left, AdChoices right (separated above MediaView)
            val topRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                )
            }
            topRow.addView(badgeView)
            topRow.addView(
                View(context).apply {
                    layoutParams = LinearLayout.LayoutParams(0, 1, 1f)
                },
            )
            topRow.addView(adChoicesView)
            rootCol.addView(topRow)

            // Horizontal split: left MediaView (124dp x 120dp, >= 120dp x 120dp), right content column
            val splitRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply {
                    topMargin = 6.dpToPx(context)
                }
            }

            mediaView.minimumWidth = 120.dpToPx(context)
            mediaView.minimumHeight = 120.dpToPx(context)
            mediaView.background = GradientDrawable().apply {
                setColor(AndroidColor.parseColor("#13101D"))
                cornerRadius = 10.dpToPx(context).toFloat()
            }
            mediaView.clipToOutline = true
            mediaView.layoutParams = LinearLayout.LayoutParams(
                124.dpToPx(context),
                120.dpToPx(context),
            ).apply {
                marginEnd = 12.dpToPx(context)
            }
            splitRow.addView(mediaView)

            val rightCol = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    0,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    1f,
                )
            }

            val headerRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                )
            }
            iconView.layoutParams = LinearLayout.LayoutParams(26.dpToPx(context), 26.dpToPx(context)).apply {
                marginEnd = 8.dpToPx(context)
            }
            headerRow.addView(iconView)

            headlineView.maxLines = 2
            headlineView.ellipsize = TextUtils.TruncateAt.END
            headlineView.layoutParams = LinearLayout.LayoutParams(
                0,
                LinearLayout.LayoutParams.WRAP_CONTENT,
                1f,
            )
            headerRow.addView(headlineView)
            rightCol.addView(headerRow)

            bodyView.maxLines = 1
            bodyView.ellipsize = TextUtils.TruncateAt.END
            bodyView.layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply {
                topMargin = 4.dpToPx(context)
            }
            rightCol.addView(bodyView)

            ctaButton.minimumHeight = 38.dpToPx(context)
            ctaButton.setPadding(12.dpToPx(context), 6.dpToPx(context), 12.dpToPx(context), 6.dpToPx(context))
            ctaButton.layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply {
                topMargin = 8.dpToPx(context)
            }
            rightCol.addView(ctaButton)

            splitRow.addView(rightCol)
            rootCol.addView(splitRow)

            nativeAdView.addView(rootCol)
        }

        NativeAdStyle.SEARCH_BANNER -> {
            val rootCol = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                )
                setPadding(10.dpToPx(context), 6.dpToPx(context), 10.dpToPx(context), 8.dpToPx(context))
            }

            // Compact top meta bar: Ad badge left, AdChoices right
            val topMetaRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                )
            }
            topMetaRow.addView(badgeView)
            topMetaRow.addView(
                View(context).apply {
                    layoutParams = LinearLayout.LayoutParams(0, 1, 1f)
                },
            )
            topMetaRow.addView(adChoicesView)
            rootCol.addView(topMetaRow)

            // Main horizontal banner row: App icon + Headline/Body + Pill CTA button on right
            val bannerRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply {
                    topMargin = 4.dpToPx(context)
                }
            }

            iconView.layoutParams = LinearLayout.LayoutParams(40.dpToPx(context), 40.dpToPx(context)).apply {
                marginEnd = 10.dpToPx(context)
            }
            bannerRow.addView(iconView)

            val textCol = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = 10.dpToPx(context)
                }
            }
            headlineView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            bodyView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            textCol.addView(headlineView)
            textCol.addView(bodyView)
            bannerRow.addView(textCol)

            ctaButton.setPadding(14.dpToPx(context), 8.dpToPx(context), 14.dpToPx(context), 8.dpToPx(context))
            ctaButton.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            ctaButton.background = GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(
                    AndroidColor.parseColor("#00E676"),
                    AndroidColor.parseColor("#00C853"),
                ),
            ).apply {
                cornerRadius = 50.dpToPx(context).toFloat()
            }
            ctaButton.setTextColor(AndroidColor.parseColor("#09130D"))
            ctaButton.layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                36.dpToPx(context),
            )
            bannerRow.addView(ctaButton)

            rootCol.addView(bannerRow)
            nativeAdView.addView(rootCol)
        }

        NativeAdStyle.DOUBLE_VERTICAL -> {
            val rootCol = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT,
                )
                setPadding(12.dpToPx(context), 10.dpToPx(context), 12.dpToPx(context), 12.dpToPx(context))
            }

            // Tier 1 (Top Header): Dedicated horizontal row above MediaView ("Ad" left + AdChoices right)
            val topHeader = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply {
                    bottomMargin = 8.dpToPx(context)
                }
            }
            topHeader.addView(badgeView)
            topHeader.addView(
                View(context).apply {
                    layoutParams = LinearLayout.LayoutParams(0, 1, 1f)
                },
            )
            topHeader.addView(adChoicesView)
            rootCol.addView(topHeader)

            // Tier 2 (Center MediaView): MATCH_PARENT width, weight = 1f, minHeight 200dp, minWidth 120dp, 14dp corners, #12111A backdrop
            val mediaContainer = FrameLayout(context).apply {
                minimumWidth = 120.dpToPx(context)
                minimumHeight = 200.dpToPx(context)
                background = GradientDrawable().apply {
                    setColor(AndroidColor.parseColor("#12111A"))
                    cornerRadius = 14.dpToPx(context).toFloat()
                }
                clipToOutline = true
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    0,
                    1f,
                )
            }
            mediaView.minimumWidth = 120.dpToPx(context)
            mediaView.minimumHeight = 200.dpToPx(context)
            mediaView.layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT,
            )
            mediaContainer.addView(mediaView)
            rootCol.addView(mediaContainer)

            // Tier 3 (Bottom Info & CTA): 42dp Icon + Headline/Body + Full-width CrimsonBlade CTA
            val metaRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply {
                    topMargin = 10.dpToPx(context)
                }
            }

            iconView.layoutParams = LinearLayout.LayoutParams(42.dpToPx(context), 42.dpToPx(context)).apply {
                marginEnd = 10.dpToPx(context)
            }
            metaRow.addView(iconView)

            val textCol = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            headlineView.maxLines = 2
            headlineView.ellipsize = TextUtils.TruncateAt.END
            headlineView.setTextColor(AndroidColor.parseColor("#F6F5FA"))
            headlineView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            headlineView.layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            )
            textCol.addView(headlineView)

            bodyView.maxLines = 2
            bodyView.ellipsize = TextUtils.TruncateAt.END
            bodyView.setTextColor(AndroidColor.parseColor("#C7C2DA"))
            bodyView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            bodyView.layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply {
                topMargin = 2.dpToPx(context)
            }
            textCol.addView(bodyView)

            metaRow.addView(textCol)
            rootCol.addView(metaRow)

            ctaButton.minimumHeight = 44.dpToPx(context)
            ctaButton.setTextColor(AndroidColor.WHITE)
            ctaButton.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            ctaButton.setPadding(16.dpToPx(context), 10.dpToPx(context), 16.dpToPx(context), 10.dpToPx(context))
            ctaButton.background = GradientDrawable().apply {
                setColor(AndroidColor.parseColor("#FF2E54")) // CrimsonBlade
                cornerRadius = 14.dpToPx(context).toFloat()
            }
            ctaButton.layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply {
                topMargin = 10.dpToPx(context)
            }
            rootCol.addView(ctaButton)

            nativeAdView.addView(rootCol)
        }
    }

    nativeAdView.adChoicesView = adChoicesView
    nativeAdView.headlineView = headlineView
    nativeAdView.bodyView = bodyView
    nativeAdView.iconView = iconView
    nativeAdView.callToActionView = ctaButton
    if (style != NativeAdStyle.SEARCH_BANNER) {
        nativeAdView.mediaView = mediaView
    }

    return nativeAdView
}

private fun bindNativeAd(
    nativeAdView: NativeAdView,
    nativeAd: NativeAd,
    ctaFallback: String,
) {
    val headlineView = nativeAdView.findViewWithTag<TextView>(TAG_HEADLINE)
    val bodyView = nativeAdView.findViewWithTag<TextView>(TAG_BODY)
    val iconView = nativeAdView.findViewWithTag<ImageView>(TAG_ICON)
    val ctaView = nativeAdView.findViewWithTag<TextView>(TAG_CTA)
    val mediaView = nativeAdView.findViewWithTag<MediaView>(TAG_MEDIA)

    headlineView?.text = nativeAd.headline.orEmpty()

    if (nativeAd.body.isNullOrBlank()) {
        bodyView?.visibility = View.GONE
    } else {
        bodyView?.visibility = View.VISIBLE
        bodyView?.text = nativeAd.body
    }

    val iconDrawable = nativeAd.icon?.drawable
    if (iconDrawable == null) {
        iconView?.visibility = View.GONE
    } else {
        iconView?.visibility = View.VISIBLE
        iconView?.setImageDrawable(iconDrawable)
    }

    if (nativeAd.callToAction.isNullOrBlank()) {
        ctaView?.text = ctaFallback
    } else {
        ctaView?.text = nativeAd.callToAction
    }

    if (mediaView != null && nativeAdView.mediaView != null) {
        mediaView.mediaContent = nativeAd.mediaContent
    }

    nativeAdView.setNativeAd(nativeAd)
}
