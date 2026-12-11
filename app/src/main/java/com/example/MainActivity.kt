package com.example

import android.app.WallpaperManager
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import com.kuroanimelivewallpapers.app.BuildConfig
import com.kuroanimelivewallpapers.app.R
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import com.example.ui.theme.KuroIcons
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import androidx.core.content.FileProvider
import com.example.ads.AdMobConstants
import com.example.ads.AdaptiveBannerAd
import com.example.ads.findActivity
import com.example.core.util.UserFacingErrorMapper
import com.example.domain.model.DoubleWallpaperItem
import com.example.domain.model.HomeTab
import com.example.domain.model.MatchingWallpaperItem
import com.example.domain.model.WallpaperTarget
import com.example.ui.components.KuroSideDrawer
import com.example.ui.navigation.AllAnimeSeriesRoute
import com.example.ui.navigation.CategoriesRoute
import com.example.ui.navigation.DetailRoute
import com.example.ui.navigation.DoubleDetailRoute
import com.example.ui.navigation.FavoritesRoute
import com.example.ui.navigation.HomeRoute
import com.example.ui.navigation.MatchingDetailRoute
import com.example.ui.navigation.PrivacyPolicyRoute
import com.example.ui.navigation.RatingDetailRoute
import com.example.ui.navigation.SearchRoute
import com.example.ui.navigation.SettingsRoute
import com.example.ui.navigation.SetupWallpaperRoute
import com.example.ui.navigation.SpatialDetailRoute
import com.example.ui.navigation.SplashRoute
import com.example.ui.screens.CategoriesScreen
import com.example.ui.screens.CollectionScreen
import com.example.ui.screens.DetailPreviewScreen
import com.example.ui.screens.DoubleDetailScreen
import com.example.ui.screens.FavoritesScreen
import com.example.ui.screens.HomeScreen
import com.example.ui.screens.MatchingDetailScreen
import com.example.ui.screens.PrivacyPolicyScreen
import com.example.ui.screens.RatingDetailScreen
import com.example.ui.screens.SearchScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.screens.SetupWallpaperScreen
import com.example.ui.screens.SpatialDetailScreen
import com.example.ui.screens.SplashScreen
import com.example.ui.screens.isDoubleFavorite
import com.example.ui.screens.isMatchingFavorite
import com.example.ui.screens.isSpatialFavorite
import com.example.service.SpatialLiveWallpaperService
import com.example.spatial.SpatialWallpaperStorage
import com.example.ui.state.FeedStatus
import com.example.ui.state.MainViewModel
import com.example.ui.state.UiEvent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.example.ui.theme.CrimsonBlade
import com.example.ui.theme.CrimsonContainer
import com.example.ui.theme.CyberCyan
import com.example.ui.theme.InkMuted
import com.example.ui.theme.InkWhite
import com.example.ui.theme.KuroWallTheme
import com.example.ui.theme.ObsidianSurface
import com.example.ui.theme.ObsidianSurfaceElevated
import com.example.ui.theme.ObsidianVoid
import com.example.util.LiveWallpaperHelper

import android.Manifest
import androidx.core.content.ContextCompat
import com.example.ui.screens.isStaticArtworkFavorite

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        (application as? KuroWallApplication)?.container?.prefetchCatalogsOnStartup()
        (application as? KuroWallApplication)?.container?.appOpenAdManager?.onColdAppLaunch()
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            window.isNavigationBarContrastEnforced = false
        }
        setContent {
            KuroWallTheme {
                KuroWallAppRoot()
            }
        }
    }
}

private data class TopLevelDestination(
    val route: Any,
    val labelRes: Int,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
)

/**
 * Trigger Point #6 predicate: identifies 3D Spatial wallpapers on the Discover tab.
 * Regular static, live, and AI wallpapers without a 3D tag MUST NOT trigger an interstitial.
 */
internal fun isDiscover3DWallpaper(wallpaper: com.example.domain.model.AppWallpaper): Boolean {
    return wallpaper.id.startsWith("spatial_") ||
            wallpaper.tags.any { tag ->
                tag.equals("3d", ignoreCase = true) ||
                        tag.equals("3d spatial", ignoreCase = true)
            }
}

@Composable
private fun KuroWallAppRoot(
    viewModel: MainViewModel = viewModel(factory = MainViewModel.Factory),
) {
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentDestination = backStackEntry?.destination
    val snackbarHostState = remember { SnackbarHostState() }
    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() }
    val appContainer = remember(context) {
        (context.applicationContext as KuroWallApplication).container
    }
    val consentManager = appContainer.consentManager
    val analytics = appContainer.analytics
    val remoteAdConfigManager = appContainer.remoteAdConfigManager
    val interstitialAdManager = appContainer.interstitialAdManager
    val nativeAdManager = appContainer.nativeAdManager
    val rewardedAdManager = appContainer.rewardedAdManager
    val appOpenAdManager = appContainer.appOpenAdManager
    val canRequestAds by consentManager.canRequestAds.collectAsStateWithLifecycle()
    val remoteAdConfig by remoteAdConfigManager.config.collectAsStateWithLifecycle()
    val isPrivacyOptionsRequired by consentManager.privacyOptionsRequired.collectAsStateWithLifecycle()
    val coroutineScope = rememberCoroutineScope()

    var pendingLiveWallpaperComponent by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingLiveWallpaperTarget by rememberSaveable { mutableStateOf(WallpaperTarget.BOTH.name) }
    var pendingWasComponentAlreadyActive by rememberSaveable { mutableStateOf(false) }
    var pendingPickerLaunchTimeMs by rememberSaveable { mutableLongStateOf(0L) }
    var pendingUsedChooserFallback by rememberSaveable { mutableStateOf(false) }
    var lastPendingStaticApplyType by rememberSaveable { mutableStateOf("static") }
    var lastPendingStaticApplyTarget by rememberSaveable { mutableStateOf("both") }
    var pendingLegacyStorageAction by remember { mutableStateOf<(() -> Unit)?>(null) }

    val legacyStoragePermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        val action = pendingLegacyStorageAction
        pendingLegacyStorageAction = null
        if (granted) {
            action?.invoke()
        } else {
            coroutineScope.launch {
                snackbarHostState.currentSnackbarData?.dismiss()
                snackbarHostState.showSnackbar(
                    message = "Storage permission is required on Android 7–9 to save wallpapers to Gallery.",
                    duration = SnackbarDuration.Short,
                )
            }
        }
    }

    fun runWithGalleryWritePermission(onPermitted: () -> Unit) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            onPermitted()
            return
        }
        val granted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.WRITE_EXTERNAL_STORAGE,
        ) == PackageManager.PERMISSION_GRANTED
        if (granted) {
            onPermitted()
        } else {
            pendingLegacyStorageAction = onPermitted
            appOpenAdManager.suppressNextWarmResumeOnce()
            legacyStoragePermissionLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        }
    }

    val liveWallpaperLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        val expectedComponent = pendingLiveWallpaperComponent?.let(ComponentName::unflattenFromString)
        val target = runCatching { WallpaperTarget.valueOf(pendingLiveWallpaperTarget) }
            .getOrDefault(WallpaperTarget.BOTH)
        val wasAlreadyActive = pendingWasComponentAlreadyActive
        val pickerLaunchTimeMs = pendingPickerLaunchTimeMs
        val usedChooserFallback = pendingUsedChooserFallback
        pendingLiveWallpaperComponent = null
        pendingLiveWallpaperTarget = WallpaperTarget.BOTH.name
        pendingWasComponentAlreadyActive = false
        pendingPickerLaunchTimeMs = 0L
        pendingUsedChooserFallback = false
        val isSpatialComponent = LiveWallpaperHelper.isSpatialServiceComponent(expectedComponent)
        val applied = LiveWallpaperHelper.wasLiveWallpaperApplied(
            context = context,
            resultCode = result.resultCode,
            expectedComponent = expectedComponent,
            wasAlreadyActiveBeforeLaunch = wasAlreadyActive,
            pickerLaunchTimeMs = pickerLaunchTimeMs,
            usedChooserFallback = usedChooserFallback,
        )
        if (isSpatialComponent) {
            val spatialServiceClass = expectedComponent?.className
            if (applied) {
                coroutineScope.launch {
                    val committedOk = withContext(Dispatchers.IO) {
                        val promotedNow = SpatialWallpaperStorage.commitStagedToActive(context, spatialServiceClass)
                        val activeReady = promotedNow ||
                                SpatialWallpaperStorage.resolveActiveImageFile(context, spatialServiceClass)
                                    .let { it.exists() && it.length() > 0L }
                        if (activeReady) {
                            runCatching {
                                val reloadIntent = Intent(
                                    SpatialLiveWallpaperService.ACTION_RELOAD_SPATIAL_WALLPAPER,
                                ).setPackage(context.packageName).apply {
                                    if (!spatialServiceClass.isNullOrBlank()) {
                                        putExtra(
                                            SpatialLiveWallpaperService.EXTRA_TARGET_SERVICE_CLASS,
                                            spatialServiceClass,
                                        )
                                    }
                                }
                                context.sendBroadcast(reloadIntent)
                            }
                        }
                        activeReady
                    }
                    analytics.logWallpaperApplied(
                        wallpaperType = "spatial_3d",
                        target = target.name.lowercase(),
                        success = committedOk,
                    )
                    if (committedOk) {
                        viewModel.onLiveWallpaperAppliedSuccess(target = target)
                    }
                }
            } else {
                analytics.logWallpaperApplied(
                    wallpaperType = "spatial_3d",
                    target = target.name.lowercase(),
                    success = false,
                )
                coroutineScope.launch(Dispatchers.IO) {
                    SpatialWallpaperStorage.rollbackStaged(context, spatialServiceClass)
                }
            }
        } else if (applied) {
            val committed = com.example.util.MediaDownloadManager.confirmStagedServiceSlot(
                context = context,
                serviceClassName = expectedComponent?.className,
            )
            analytics.logWallpaperApplied(
                wallpaperType = "live",
                target = target.name.lowercase(),
                success = true,
            )
            viewModel.onLiveWallpaperAppliedSuccess(
                target = target,
                committedFilePath = committed?.first,
                committedTitle = committed?.second,
            )
        } else {
            analytics.logWallpaperApplied(
                wallpaperType = "live",
                target = target.name.lowercase(),
                success = false,
            )
            com.example.util.MediaDownloadManager.rollbackStagedServiceSlot(
                context = context,
                serviceClassName = expectedComponent?.className,
            )
        }
    }

    fun launchAlternatingLiveWallpaperPicker(target: WallpaperTarget = WallpaperTarget.BOTH) {
        val unsupportedReason = resolveLiveWallpaperUnsupportedReason(context)
        if (unsupportedReason != null) {
            com.example.util.MediaDownloadManager.rollbackStagedServiceSlot(context, null)
            coroutineScope.launch {
                snackbarHostState.currentSnackbarData?.dismiss()
                snackbarHostState.showSnackbar(
                    message = unsupportedReason,
                    duration = SnackbarDuration.Short,
                )
            }
            return
        }
        val targetComponent = LiveWallpaperHelper.getNextLiveWallpaperComponent(context)
        val alreadyActive = LiveWallpaperHelper.isComponentCurrentlyActive(context, targetComponent)
        // Synchronously stage candidate slot in memory + async apply() BEFORE launching Picker so
        // preview reads the new video immediately without sending premature reload broadcasts.
        com.example.util.MediaDownloadManager.stageServiceSlotForPicker(
            context = context,
            serviceClassName = targetComponent.className,
        )
        pendingLiveWallpaperComponent = targetComponent.flattenToString()
        pendingLiveWallpaperTarget = target.name
        pendingWasComponentAlreadyActive = alreadyActive
        pendingPickerLaunchTimeMs = System.currentTimeMillis()
        pendingUsedChooserFallback = false
        val changeIntent = LiveWallpaperHelper.createChangeLiveWallpaperIntent(targetComponent)
        try {
            appOpenAdManager.suppressNextWarmResumeOnce()
            liveWallpaperLauncher.launch(changeIntent)
        } catch (_: Exception) {
            pendingUsedChooserFallback = true
            pendingPickerLaunchTimeMs = System.currentTimeMillis()
            runCatching {
                appOpenAdManager.suppressNextWarmResumeOnce()
                liveWallpaperLauncher.launch(LiveWallpaperHelper.createLiveWallpaperChooserIntent())
            }.onFailure {
                com.example.util.MediaDownloadManager.rollbackStagedServiceSlot(
                    context = context,
                    serviceClassName = targetComponent.className,
                )
                pendingLiveWallpaperComponent = null
                pendingLiveWallpaperTarget = WallpaperTarget.BOTH.name
                pendingWasComponentAlreadyActive = false
                pendingPickerLaunchTimeMs = 0L
                pendingUsedChooserFallback = false
                coroutineScope.launch {
                    snackbarHostState.currentSnackbarData?.dismiss()
                    snackbarHostState.showSnackbar(
                        message = "This device does not support Live Wallpapers",
                        duration = SnackbarDuration.Short,
                    )
                }
            }
        }
    }

    fun launchSpatialLiveWallpaperPicker(targetServiceClassName: String? = null) {
        val unsupportedReason = resolveLiveWallpaperUnsupportedReason(context)
        if (unsupportedReason != null) {
            coroutineScope.launch(Dispatchers.IO) {
                SpatialWallpaperStorage.rollbackStaged(context, targetServiceClassName)
            }
            coroutineScope.launch {
                snackbarHostState.currentSnackbarData?.dismiss()
                snackbarHostState.showSnackbar(
                    message = unsupportedReason,
                    duration = SnackbarDuration.Short,
                )
            }
            return
        }
        val targetComponent = targetServiceClassName
            ?.takeIf { it.isNotBlank() }
            ?.let { ComponentName(context, it) }
            ?: LiveWallpaperHelper.getNextSpatialLiveWallpaperComponent(context)
        pendingLiveWallpaperComponent = targetComponent.flattenToString()
        pendingLiveWallpaperTarget = WallpaperTarget.BOTH.name
        pendingWasComponentAlreadyActive = LiveWallpaperHelper.isComponentCurrentlyActive(context, targetComponent)
        pendingPickerLaunchTimeMs = System.currentTimeMillis()
        pendingUsedChooserFallback = false
        val changeIntent = LiveWallpaperHelper.createChangeLiveWallpaperIntent(targetComponent)
        try {
            appOpenAdManager.suppressNextWarmResumeOnce()
            liveWallpaperLauncher.launch(changeIntent)
        } catch (_: Exception) {
            pendingUsedChooserFallback = true
            pendingPickerLaunchTimeMs = System.currentTimeMillis()
            runCatching {
                appOpenAdManager.suppressNextWarmResumeOnce()
                liveWallpaperLauncher.launch(LiveWallpaperHelper.createLiveWallpaperChooserIntent())
            }.onFailure {
                pendingLiveWallpaperComponent = null
                pendingLiveWallpaperTarget = WallpaperTarget.BOTH.name
                pendingWasComponentAlreadyActive = false
                pendingPickerLaunchTimeMs = 0L
                pendingUsedChooserFallback = false
                coroutineScope.launch(Dispatchers.IO) {
                    SpatialWallpaperStorage.rollbackStaged(context, targetComponent.className)
                }
                coroutineScope.launch {
                    snackbarHostState.currentSnackbarData?.dismiss()
                    snackbarHostState.showSnackbar(
                        message = "This device does not support Live Wallpapers",
                        duration = SnackbarDuration.Short,
                    )
                }
            }
        }
    }

    // Warm up Firebase Analytics and gather Google UMP GDPR/CCPA consent BEFORE initializing MobileAds.
    // Native Ad buffer preload is deferred until Home/Categories feed is loaded to protect Show Rate.
    LaunchedEffect(activity, consentManager, analytics) {
        analytics.warmUp()
        if (activity != null) {
            consentManager.gatherConsentAndInitializeAds(
                activity = activity,
            )
        }
    }

    LaunchedEffect(currentDestination, analytics) {
        val screenName = when {
            currentDestination == null || currentDestination.hasRoute<SplashRoute>() -> null
            currentDestination.hasRoute<HomeRoute>() -> "home"
            currentDestination.hasRoute<DetailRoute>() -> "detail"
            currentDestination.hasRoute<SpatialDetailRoute>() -> "spatial_detail"
            currentDestination.hasRoute<DoubleDetailRoute>() -> "double_detail"
            currentDestination.hasRoute<MatchingDetailRoute>() -> "matching_detail"
            currentDestination.hasRoute<RatingDetailRoute>() -> "rating_detail"
            currentDestination.hasRoute<SetupWallpaperRoute>() -> "setup_wallpaper"
            currentDestination.hasRoute<SearchRoute>() -> "search"
            currentDestination.hasRoute<CategoriesRoute>() ||
                    currentDestination.hasRoute<AllAnimeSeriesRoute>() -> "categories"
            currentDestination.hasRoute<FavoritesRoute>() -> "favorites"
            currentDestination.hasRoute<SettingsRoute>() -> "settings"
            currentDestination.hasRoute<PrivacyPolicyRoute>() -> "privacy_policy"
            else -> null
        }
        if (screenName != null) {
            analytics.logScreenView(screenName = screenName)
        }
    }

    DisposableEffect(nativeAdManager, activity) {
        onDispose {
            if (activity?.isChangingConfigurations != true) {
                nativeAdManager.clearBuffer()
            }
        }
    }

    val appLifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(viewModel, interstitialAdManager, appLifecycleOwner) {
        appLifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            viewModel.events.collect { event ->
                when (event) {
                    is UiEvent.ShowMessage -> {
                        val safeMessage = UserFacingErrorMapper.sanitizeMessage(event.text)
                        coroutineScope.launch {
                            snackbarHostState.currentSnackbarData?.dismiss()
                            snackbarHostState.showSnackbar(
                                message = safeMessage,
                                duration = SnackbarDuration.Short,
                            )
                        }
                    }
                    is UiEvent.LaunchLiveWallpaperChooser -> {
                        launchAlternatingLiveWallpaperPicker(event.target)
                    }
                    is UiEvent.LaunchSpatialLiveWallpaperChooser -> {
                        launchSpatialLiveWallpaperPicker(event.targetServiceClassName)
                    }
                    is UiEvent.LaunchWallpaperRequestEmail -> {
                        val subject = "Kuro Wallpaper Request"
                        val body = buildString {
                            if (event.userEmail.isNotBlank()) {
                                append("From: ").append(event.userEmail).append("\n\n")
                            }
                            append("Wallpaper Request:\n").append(event.content)
                        }
                        val mailtoUri = Uri.parse(
                            "mailto:${Uri.encode(event.targetEmail)}" +
                                    "?subject=${Uri.encode(subject)}" +
                                    "&body=${Uri.encode(body)}",
                        )
                        val emailIntent = Intent(Intent.ACTION_SENDTO, mailtoUri).apply {
                            putExtra(Intent.EXTRA_EMAIL, arrayOf(event.targetEmail))
                            putExtra(Intent.EXTRA_SUBJECT, subject)
                            putExtra(Intent.EXTRA_TEXT, body)
                            if (activity == null) {
                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            }
                        }
                        try {
                            appOpenAdManager.suppressNextWarmResumeOnce()
                            (activity ?: context).startActivity(emailIntent)
                        } catch (_: ActivityNotFoundException) {
                            coroutineScope.launch {
                                snackbarHostState.currentSnackbarData?.dismiss()
                                snackbarHostState.showSnackbar(
                                    message = "No email app installed. Please send requests to ${event.targetEmail}.",
                                    duration = SnackbarDuration.Long,
                                )
                            }
                        } catch (_: Exception) {
                            coroutineScope.launch {
                                snackbarHostState.currentSnackbarData?.dismiss()
                                snackbarHostState.showSnackbar(
                                    message = "Unable to open email client. Contact ${event.targetEmail}.",
                                    duration = SnackbarDuration.Long,
                                )
                            }
                        }
                    }
                    UiEvent.WallpaperApplied -> {
                        analytics.logWallpaperApplied(
                            wallpaperType = lastPendingStaticApplyType,
                            target = lastPendingStaticApplyTarget,
                            success = true,
                        )
                    }
                    is UiEvent.ShareImageFile -> {
                        runCatching {
                            val contentUri = FileProvider.getUriForFile(
                                context,
                                "${context.packageName}.fileprovider",
                                event.file,
                            )
                            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                                type = "image/*"
                                putExtra(Intent.EXTRA_STREAM, contentUri)
                                putExtra(Intent.EXTRA_SUBJECT, event.title + " (" + event.partLabel + ")")
                                putExtra(Intent.EXTRA_TEXT, "${event.title} — ${event.partLabel}")
                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            }
                            val chooserTitle = if (event.partLabel.equals("Wallpaper", ignoreCase = true)) {
                                "Share Wallpaper"
                            } else {
                                "Share ${event.partLabel} to Friend"
                            }
                            val chooser = Intent.createChooser(shareIntent, chooserTitle).apply {
                                if (activity == null) {
                                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                }
                            }
                            appOpenAdManager.suppressNextWarmResumeOnce()
                            (activity ?: context).startActivity(chooser)
                        }.onFailure {
                            coroutineScope.launch {
                                snackbarHostState.currentSnackbarData?.dismiss()
                                snackbarHostState.showSnackbar(
                                    message = "Unable to open share sheet for this wallpaper.",
                                    duration = SnackbarDuration.Short,
                                )
                            }
                        }
                    }
                    is UiEvent.LaunchSystemWallpaperAttach -> {
                        runCatching {
                            val contentUri = FileProvider.getUriForFile(
                                context,
                                "${context.packageName}.fileprovider",
                                event.file,
                            )
                            val attachIntent = Intent(Intent.ACTION_ATTACH_DATA).apply {
                                addCategory(Intent.CATEGORY_DEFAULT)
                                setDataAndType(contentUri, "image/*")
                                putExtra("mimeType", "image/*")
                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            }
                            val chooser = Intent.createChooser(attachIntent, "Set wallpaper with").apply {
                                if (activity == null) {
                                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                }
                            }
                            appOpenAdManager.suppressNextWarmResumeOnce()
                            (activity ?: context).startActivity(chooser)
                        }.onFailure {
                            coroutineScope.launch {
                                snackbarHostState.currentSnackbarData?.dismiss()
                                snackbarHostState.showSnackbar(
                                    message = "Unable to open system wallpaper chooser.",
                                    duration = SnackbarDuration.Short,
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    val exploreFilled = KuroIcons.Explore
    val exploreOutlined = KuroIcons.ExploreOutlined
    val gridViewFilled = KuroIcons.GridView
    val gridViewOutlined = KuroIcons.GridViewOutlined
    val topDestinations = remember(exploreFilled, exploreOutlined, gridViewFilled, gridViewOutlined) {
        listOf(
            TopLevelDestination(HomeRoute, R.string.nav_home, exploreFilled, exploreOutlined),
            TopLevelDestination(CategoriesRoute, R.string.nav_categories, gridViewFilled, gridViewOutlined),
            TopLevelDestination(SearchRoute, R.string.nav_search, Icons.Rounded.Search, Icons.Outlined.Search),
            TopLevelDestination(SettingsRoute, R.string.nav_settings, Icons.Rounded.Settings, Icons.Outlined.Settings),
        )
    }

    val isSplashRoute = currentDestination == null || currentDestination.hasRoute<SplashRoute>()
    LaunchedEffect(isSplashRoute, appOpenAdManager) {
        appOpenAdManager.setOnSplashRoute(isSplashRoute)
    }
    LaunchedEffect(canRequestAds, isSplashRoute, remoteAdConfig, appOpenAdManager) {
        if (canRequestAds && isSplashRoute) {
            appOpenAdManager.preload(context)
        }
    }
    val isFavoritesRoute = currentDestination?.hasRoute<FavoritesRoute>() == true
    val isRatingDetailRoute = currentDestination?.hasRoute<RatingDetailRoute>() == true
    val isPrivacyPolicyRoute = currentDestination?.hasRoute<PrivacyPolicyRoute>() == true
    val hideBottomChromeCompletely = isFavoritesRoute || isRatingDetailRoute || isPrivacyPolicyRoute
    val isFullScreenRoute = isSplashRoute ||
            hideBottomChromeCompletely ||
            currentDestination?.hasRoute<DetailRoute>() == true ||
            currentDestination?.hasRoute<SetupWallpaperRoute>() == true ||
            currentDestination?.hasRoute<DoubleDetailRoute>() == true ||
            currentDestination?.hasRoute<MatchingDetailRoute>() == true ||
            currentDestination?.hasRoute<SpatialDetailRoute>() == true

    var homeScrollTopTick by rememberSaveable { mutableIntStateOf(0) }
    var categoriesScrollTopTick by rememberSaveable { mutableIntStateOf(0) }
    var searchScrollTopTick by rememberSaveable { mutableIntStateOf(0) }
    var settingsScrollTopTick by rememberSaveable { mutableIntStateOf(0) }

    fun navigateTopLevel(route: Any, forceScrollToTop: Boolean = false) {
        val isReselectingCurrentTab = currentDestination?.hasRoute(route::class) == true
        if (isReselectingCurrentTab || forceScrollToTop) {
            when (route) {
                HomeRoute -> homeScrollTopTick++
                CategoriesRoute -> categoriesScrollTopTick++
                SearchRoute -> searchScrollTopTick++
                SettingsRoute -> settingsScrollTopTick++
            }
        }
        if (isReselectingCurrentTab) return

        navController.navigate(route) {
            popUpTo(navController.graph.findStartDestination().id) {
                saveState = true
            }
            launchSingleTop = true
            restoreState = true
        }
    }

    var isSideDrawerOpen by rememberSaveable { mutableStateOf(false) }
    val drawerCategories by viewModel.sidebarCategories.collectAsStateWithLifecycle()
    val drawerSelectedTab by remember(viewModel) {
        viewModel.homeState.map { it.selectedTab }.distinctUntilChanged()
    }.collectAsStateWithLifecycle(initialValue = HomeTab.DISCOVER)

    val configuration = LocalConfiguration.current
    val isWideScreen = configuration.screenWidthDp >= 600
    val useNavigationRail = isWideScreen && !isFullScreenRoute

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(ObsidianVoid),
    ) {
        Scaffold(
            containerColor = ObsidianVoid,
            contentWindowInsets = if (isFullScreenRoute) WindowInsets(0) else WindowInsets.safeDrawing,
            snackbarHost = {
                SnackbarHost(
                    hostState = snackbarHostState,
                    modifier = if (isFullScreenRoute) Modifier.navigationBarsPadding() else Modifier,
                ) { data ->
                    Snackbar(
                        snackbarData = data,
                        containerColor = ObsidianSurfaceElevated,
                        contentColor = InkWhite,
                        actionColor = CyberCyan,
                    )
                }
            },
            bottomBar = {
                if (!isWideScreen) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(ObsidianSurface)
                            .then(
                                if (!isFullScreenRoute) {
                                    Modifier
                                        .windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal))
                                        .navigationBarsPadding()
                                } else {
                                    Modifier
                                },
                            ),
                    ) {
                        if (!hideBottomChromeCompletely) {
                            AnimatedVisibility(
                                visible = !isFullScreenRoute,
                                enter = fadeIn(animationSpec = tween(420, easing = FastOutSlowInEasing)) +
                                        expandVertically(
                                            animationSpec = tween(380, easing = FastOutSlowInEasing),
                                            expandFrom = Alignment.Top,
                                        ) +
                                        slideInVertically(
                                            animationSpec = tween(420, easing = FastOutSlowInEasing),
                                        ) { it / 2 },
                                exit = fadeOut(animationSpec = tween(160)) +
                                        shrinkVertically(animationSpec = tween(160)),
                            ) {
                                NavigationBar(
                                    containerColor = ObsidianSurface,
                                    tonalElevation = 0.dp,
                                    windowInsets = WindowInsets(0, 0, 0, 0),
                                ) {
                                    topDestinations.forEach { dest ->
                                        val selected = currentDestination?.hasRoute(dest.route::class) == true ||
                                                (dest.route == CategoriesRoute && currentDestination?.hasRoute<AllAnimeSeriesRoute>() == true)
                                        NavigationBarItem(
                                            selected = selected,
                                            onClick = { navigateTopLevel(dest.route) },
                                            icon = {
                                                Icon(
                                                    imageVector = if (selected) dest.selectedIcon else dest.unselectedIcon,
                                                    contentDescription = stringResource(id = dest.labelRes),
                                                )
                                            },
                                            label = { Text(stringResource(id = dest.labelRes)) },
                                            colors = NavigationBarItemDefaults.colors(
                                                selectedIconColor = CrimsonBlade,
                                                selectedTextColor = InkWhite,
                                                indicatorColor = CrimsonContainer,
                                                unselectedIconColor = InkMuted,
                                                unselectedTextColor = InkMuted,
                                            ),
                                        )
                                    }
                                }
                            }
                        }

                        if (canRequestAds && remoteAdConfig.isBannerActive && !isSplashRoute) {
                            AdaptiveBannerAd(
                                adUnitId = BuildConfig.ADMOB_BANNER_AD_UNIT_ID,
                                topSafeMargin = 24.dp,
                                isVisible = !isFullScreenRoute,
                            )
                        }
                    }
                }
            },
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
            ) {
                if (useNavigationRail) {
                    NavigationRail(
                        containerColor = ObsidianSurface,
                        windowInsets = WindowInsets(0, 0, 0, 0),
                    ) {
                        topDestinations.forEach { dest ->
                            val selected = currentDestination?.hasRoute(dest.route::class) == true ||
                                    (dest.route == CategoriesRoute && currentDestination?.hasRoute<AllAnimeSeriesRoute>() == true)
                            NavigationRailItem(
                                selected = selected,
                                onClick = { navigateTopLevel(dest.route) },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) dest.selectedIcon else dest.unselectedIcon,
                                        contentDescription = stringResource(id = dest.labelRes),
                                    )
                                },
                                label = { Text(stringResource(id = dest.labelRes)) },
                                colors = NavigationRailItemDefaults.colors(
                                    selectedIconColor = CrimsonBlade,
                                    selectedTextColor = InkWhite,
                                    indicatorColor = CrimsonContainer,
                                    unselectedIconColor = InkMuted,
                                    unselectedTextColor = InkMuted,
                                ),
                            )
                        }
                    }
                }

                Column(modifier = Modifier.weight(1f).fillMaxSize()) {
                    Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                        NavHost(
                            navController = navController,
                            startDestination = SplashRoute,
                            enterTransition = { fadeIn(tween(90)) },
                            exitTransition = { fadeOut(tween(90)) },
                        ) {
                            composable<SplashRoute>(
                                exitTransition = {
                                    fadeOut(animationSpec = tween(520, easing = FastOutSlowInEasing)) +
                                            scaleOut(
                                                targetScale = 1.07f,
                                                animationSpec = tween(520, easing = FastOutSlowInEasing),
                                            )
                                },
                            ) {
                                val isPreloadComplete by viewModel.isSplashPreloadComplete.collectAsStateWithLifecycle()
                                var hasNavigatedFromSplash by remember { mutableStateOf(false) }
                                SplashScreen(
                                    isPreloadComplete = isPreloadComplete,
                                    onFinished = {
                                        if (hasNavigatedFromSplash) return@SplashScreen
                                        hasNavigatedFromSplash = true
                                        appOpenAdManager.showForColdLaunchIfEligible(
                                            activity = activity,
                                        ) {
                                            if (navController.currentDestination?.hasRoute<SplashRoute>() != false) {
                                                navController.navigate(HomeRoute) {
                                                    popUpTo(SplashRoute) { inclusive = true }
                                                }
                                            }
                                        }
                                    },
                                )
                            }

                            composable<HomeRoute>(
                                enterTransition = {
                                    if (initialState.destination.hasRoute<SplashRoute>()) {
                                        fadeIn(animationSpec = tween(560, easing = FastOutSlowInEasing)) +
                                                scaleIn(
                                                    initialScale = 0.94f,
                                                    animationSpec = tween(560, easing = FastOutSlowInEasing),
                                                )
                                    } else {
                                        fadeIn(animationSpec = tween(90))
                                    }
                                },
                            ) {
                                val homeState by viewModel.homeState.collectAsStateWithLifecycle()
                                val staticFacets by viewModel.staticCatalogFacets.collectAsStateWithLifecycle()
                                val favoriteIdsState = viewModel.favoriteIds.collectAsStateWithLifecycle()
                                val settings by viewModel.settings.collectAsStateWithLifecycle()
                                val doubleWallpapers by viewModel.doubleWallpapers.collectAsStateWithLifecycle()
                                val isDoubleLoading by viewModel.isDoubleWallpapersLoading.collectAsStateWithLifecycle()
                                val doubleErrorMessage by viewModel.doubleErrorMessage.collectAsStateWithLifecycle()
                                val matchingWallpapers by viewModel.matchingWallpapers.collectAsStateWithLifecycle()
                                val isMatchingLoading by viewModel.isMatchingWallpapersLoading.collectAsStateWithLifecycle()
                                val matchingErrorMessage by viewModel.matchingErrorMessage.collectAsStateWithLifecycle()
                                val spatialWallpapers by viewModel.spatialWallpapers.collectAsStateWithLifecycle()
                                val isSpatialLoading by viewModel.isSpatialWallpapersLoading.collectAsStateWithLifecycle()
                                val spatialErrorMessage by viewModel.spatialErrorMessage.collectAsStateWithLifecycle()
                                val isRatingLoading by viewModel.isRatingWallpapersLoading.collectAsStateWithLifecycle()
                                val ratingErrorMessage by viewModel.ratingErrorMessage.collectAsStateWithLifecycle()
                                val homeFeedReady = (homeState.feedStatus as? FeedStatus.Success)
                                    ?.items?.isNotEmpty() == true
                                LaunchedEffect(interstitialAdManager) {
                                    interstitialAdManager.onHomeEntered()
                                }
                                LaunchedEffect(
                                    canRequestAds,
                                    remoteAdConfig,
                                    homeFeedReady,
                                    nativeAdManager,
                                    interstitialAdManager,
                                    rewardedAdManager,
                                ) {
                                    if (canRequestAds && homeFeedReady) {
                                        nativeAdManager.preloadBuffer()
                                        rewardedAdManager.preload(context)
                                        interstitialAdManager.preload(context)
                                        val remainingSec = interstitialAdManager.remainingCooldownSeconds()
                                        val waitSec = remainingSec - remoteAdConfig.interstitialPreloadWindowSec
                                        if (waitSec > 0L) {
                                            delay(waitSec * 1000L + 250L)
                                            interstitialAdManager.preload(context)
                                        }
                                    }
                                }
                                HomeScreen(
                                    uiState = homeState,
                                    staticFacets = staticFacets,
                                    favoriteIdsState = favoriteIdsState,
                                    onSearchInputChange = viewModel::onSearchInputChange,
                                    onSubmitSearch = {
                                        val resultCount = (homeState.feedStatus as? FeedStatus.Success)?.items?.size ?: 0
                                        analytics.logSearchPerformed(
                                            tabName = homeState.selectedTab.name.lowercase(),
                                            resultCount = resultCount,
                                            fromSuggestion = false,
                                        )
                                        viewModel.submitSearch()
                                    },
                                    onSelectSuggestion = { suggestion ->
                                        val resultCount = (homeState.feedStatus as? FeedStatus.Success)?.items?.size ?: 0
                                        analytics.logSearchPerformed(
                                            tabName = homeState.selectedTab.name.lowercase(),
                                            resultCount = resultCount,
                                            fromSuggestion = true,
                                        )
                                        viewModel.selectSearchSuggestion(suggestion)
                                    },
                                    onSelectTrendingTopic = viewModel::selectTrendingTopic,
                                    onToggleStaticCategory = viewModel::toggleStaticCategory,
                                    onToggleStaticTag = viewModel::toggleStaticTag,
                                    onClearStaticFilters = viewModel::clearStaticFilters,
                                    onToggleLiveCategory = viewModel::toggleLiveCategory,
                                    onToggleLiveTag = viewModel::toggleLiveTag,
                                    onClearLiveFilters = viewModel::clearLiveFilters,
                                    onSelectTab = viewModel::selectTab,
                                    onSelectHomeTab = { tab ->
                                        analytics.logTabSelected(tab.name.lowercase())
                                        viewModel.selectHomeTab(tab)
                                    },
                                    onSelectPopularSeries = viewModel::selectPopularSeries,
                                    onOpenDrawer = { isSideDrawerOpen = true },
                                    onRefresh = viewModel::refreshFeed,
                                    onLoadMore = viewModel::loadMore,
                                    onOpenDetail = { index ->
                                        val items = (homeState.feedStatus as? FeedStatus.Success)?.items.orEmpty()
                                        val clicked = items.getOrNull(index)
                                        if (clicked != null) {
                                            analytics.logWallpaperViewed(
                                                category = clicked.category,
                                                is3D = isDiscover3DWallpaper(clicked),
                                                isLive = clicked.isLive,
                                                sourceTab = homeState.selectedTab.name.lowercase(),
                                            )
                                        }
                                        val openAction: () -> Unit = {
                                            if (clicked != null && clicked.id.startsWith("spatial_")) {
                                                val rawSpatialId = clicked.id.removePrefix("spatial_")
                                                val spatialItem = spatialWallpapers.firstOrNull { it.id == rawSpatialId }
                                                    ?: viewModel.resolveSpatialWallpaper(rawSpatialId)
                                                if (spatialItem != null) {
                                                    viewModel.selectSpatialWallpaper(spatialItem)
                                                    navController.navigate(SpatialDetailRoute(spatialId = spatialItem.id))
                                                } else {
                                                    viewModel.openWallpaperInSeriesDetail(clicked)
                                                    navController.navigate(
                                                        DetailRoute(
                                                            startIndex = 0,
                                                            feedSource = DetailRoute.FEED_SERIES,
                                                        ),
                                                    )
                                                }
                                            } else if (clicked != null) {
                                                viewModel.openWallpaperInSeriesDetail(clicked)
                                                navController.navigate(
                                                    DetailRoute(
                                                        startIndex = 0,
                                                        feedSource = DetailRoute.FEED_SERIES,
                                                    ),
                                                )
                                            } else {
                                                navController.navigate(
                                                    DetailRoute(
                                                        startIndex = index,
                                                        feedSource = DetailRoute.FEED_MAIN,
                                                    ),
                                                )
                                            }
                                        }
                                        // Trigger Point #6: Discover tab 3D-tagged items ONLY
                                        if (homeState.selectedTab == HomeTab.DISCOVER &&
                                            clicked != null &&
                                            isDiscover3DWallpaper(clicked)
                                        ) {
                                            interstitialAdManager.tryShowInterstitial(
                                                activity = activity,
                                                triggerName = "open_discover_3d",
                                                onProceed = openAction,
                                            )
                                        } else {
                                            openAction()
                                        }
                                    },
                                    onOpenFeaturedWallpaper = { wallpaper ->
                                        analytics.logWallpaperViewed(
                                            category = wallpaper.category,
                                            is3D = isDiscover3DWallpaper(wallpaper),
                                            isLive = wallpaper.isLive,
                                            sourceTab = homeState.selectedTab.name.lowercase(),
                                        )
                                        val openAction: () -> Unit = {
                                            if (wallpaper.id.startsWith("spatial_")) {
                                                val rawSpatialId = wallpaper.id.removePrefix("spatial_")
                                                val spatialItem = spatialWallpapers.firstOrNull { it.id == rawSpatialId }
                                                    ?: viewModel.resolveSpatialWallpaper(rawSpatialId)
                                                if (spatialItem != null) {
                                                    viewModel.selectSpatialWallpaper(spatialItem)
                                                    navController.navigate(SpatialDetailRoute(spatialId = spatialItem.id))
                                                } else {
                                                    viewModel.openWallpaperInSeriesDetail(wallpaper)
                                                    navController.navigate(
                                                        DetailRoute(
                                                            startIndex = 0,
                                                            feedSource = DetailRoute.FEED_SERIES,
                                                        ),
                                                    )
                                                }
                                            } else {
                                                viewModel.openWallpaperInSeriesDetail(wallpaper)
                                                navController.navigate(
                                                    DetailRoute(
                                                        startIndex = 0,
                                                        feedSource = DetailRoute.FEED_SERIES,
                                                    ),
                                                )
                                            }
                                        }
                                        // Trigger Point #6: Discover tab 3D-tagged featured items ONLY
                                        if (homeState.selectedTab == HomeTab.DISCOVER &&
                                            isDiscover3DWallpaper(wallpaper)
                                        ) {
                                            interstitialAdManager.tryShowInterstitial(
                                                activity = activity,
                                                triggerName = "open_discover_3d_featured",
                                                onProceed = openAction,
                                            )
                                        } else {
                                            openAction()
                                        }
                                    },
                                    onToggleFavorite = viewModel::toggleFavorite,
                                    doubleWallpapers = doubleWallpapers,
                                    isDoubleLoading = isDoubleLoading,
                                    doubleErrorMessage = doubleErrorMessage,
                                    onSelectDoubleFilterMode = viewModel::selectDoubleFilterMode,
                                    onOpenDoubleDetail = { item ->
                                        analytics.logWallpaperViewed(
                                            category = item.category.ifBlank { "double" },
                                            is3D = false,
                                            isLive = false,
                                            sourceTab = "double",
                                        )
                                        viewModel.selectDoubleWallpaper(item)
                                        navController.navigate(DoubleDetailRoute(doubleId = item.id))
                                    },
                                    unlockedDoubleIds = settings.unlockedDoubleIds,
                                    onToggleDoubleFavorite = viewModel::toggleDoubleFavorite,
                                    matchingWallpapers = matchingWallpapers,
                                    isMatchingLoading = isMatchingLoading,
                                    matchingErrorMessage = matchingErrorMessage,
                                    onSelectMatchingFilterTab = viewModel::selectMatchingFilterTab,
                                    // Trigger Point #4: Tab Matching
                                    onOpenMatchingDetail = { item ->
                                        analytics.logWallpaperViewed(
                                            category = item.category.ifBlank { "matching" },
                                            is3D = false,
                                            isLive = false,
                                            sourceTab = "matching",
                                        )
                                        interstitialAdManager.tryShowInterstitial(
                                            activity = activity,
                                            triggerName = "open_matching_tab",
                                        ) {
                                            viewModel.selectMatchingWallpaper(item)
                                            navController.navigate(MatchingDetailRoute(matchingId = item.id))
                                        }
                                    },
                                    onToggleMatchingFavorite = viewModel::toggleMatchingFavorite,
                                    spatialWallpapers = spatialWallpapers,
                                    isSpatialLoading = isSpatialLoading,
                                    spatialErrorMessage = spatialErrorMessage,
                                    // Trigger Point #3: Tab 3D Spatial
                                    onOpenSpatialDetail = { item ->
                                        analytics.logWallpaperViewed(
                                            category = item.category.ifBlank { "3d_spatial" },
                                            is3D = true,
                                            isLive = false,
                                            sourceTab = "spatial_3d",
                                        )
                                        interstitialAdManager.tryShowInterstitial(
                                            activity = activity,
                                            triggerName = "open_spatial_3d_tab",
                                        ) {
                                            viewModel.selectSpatialWallpaper(item)
                                            navController.navigate(SpatialDetailRoute(spatialId = item.id))
                                        }
                                    },
                                    isRatingLoading = isRatingLoading,
                                    ratingErrorMessage = ratingErrorMessage,
                                    // Trigger Point #5: Tab Rating
                                    onOpenRatingWallpaper = { _, clickedWallpaper ->
                                        analytics.logWallpaperViewed(
                                            category = clickedWallpaper.category.ifBlank { "rating" },
                                            is3D = false,
                                            isLive = clickedWallpaper.isLive,
                                            sourceTab = "rating",
                                        )
                                        interstitialAdManager.tryShowInterstitial(
                                            activity = activity,
                                            triggerName = "open_rating_tab",
                                        ) {
                                            viewModel.selectRatingWallpaper(clickedWallpaper)
                                            navController.navigate(
                                                RatingDetailRoute(wallpaperId = clickedWallpaper.id),
                                            )
                                        }
                                    },
                                    scrollToTopTick = homeScrollTopTick,
                                )
                            }

                            composable<CategoriesRoute> {
                                val staticFacets by viewModel.staticCatalogFacets.collectAsStateWithLifecycle()
                                val topFourAnimeSeries by viewModel.collectionTopAnimeSeries.collectAsStateWithLifecycle()
                                val popularChips by viewModel.collectionPopularChips.collectAsStateWithLifecycle()
                                val liveWallpapers by viewModel.collectionLiveWallpapers.collectAsStateWithLifecycle()
                                val matchingWallpapers by viewModel.matchingWallpapers.collectAsStateWithLifecycle()
                                val moreWallpapers by viewModel.collectionMoreWallpapers.collectAsStateWithLifecycle()
                                val favoriteIdsState = viewModel.favoriteIds.collectAsStateWithLifecycle()
                                val isCollectionLoading by viewModel.isCollectionLoading.collectAsStateWithLifecycle()
                                val collectionErrorMessage by viewModel.collectionErrorMessage.collectAsStateWithLifecycle()
                                LaunchedEffect(Unit) {
                                    viewModel.ensureCollectionDataLoaded()
                                }
                                CollectionScreen(
                                    liveWallpapers = liveWallpapers,
                                    staticFacets = staticFacets,
                                    topFourAnimeSeries = topFourAnimeSeries,
                                    popularChips = popularChips,
                                    matchingWallpapers = matchingWallpapers,
                                    moreWallpapers = moreWallpapers,
                                    favoriteIdsState = favoriteIdsState,
                                    onOpenLiveWallpaper = { clickedLive ->
                                        analytics.logWallpaperViewed(
                                            category = clickedLive.category,
                                            is3D = false,
                                            isLive = true,
                                            sourceTab = "collection",
                                        )
                                        viewModel.openWallpaperInSeriesDetail(clickedLive)
                                        navController.navigate(
                                            DetailRoute(
                                                startIndex = 0,
                                                feedSource = DetailRoute.FEED_SERIES,
                                            ),
                                        )
                                    },
                                    onViewAllLive = {
                                        analytics.logTabSelected(HomeTab.LIVE.name.lowercase())
                                        viewModel.selectHomeTab(HomeTab.LIVE)
                                        navigateTopLevel(HomeRoute, forceScrollToTop = true)
                                    },
                                    onOpenSeriesWallpaper = { clickedWallpaper ->
                                        analytics.logWallpaperViewed(
                                            category = clickedWallpaper.category,
                                            is3D = false,
                                            isLive = clickedWallpaper.isLive,
                                            sourceTab = "collection",
                                        )
                                        viewModel.openWallpaperInSeriesDetail(clickedWallpaper)
                                        navController.navigate(
                                            DetailRoute(
                                                startIndex = 0,
                                                feedSource = DetailRoute.FEED_SERIES,
                                            ),
                                        )
                                    },
                                    onViewAllAnimeSeries = {
                                        navController.navigate(AllAnimeSeriesRoute) {
                                            launchSingleTop = true
                                        }
                                    },
                                    // Trigger Point #7: Collection screen Matching section
                                    onOpenMatchingDetail = { item ->
                                        analytics.logWallpaperViewed(
                                            category = item.category.ifBlank { "matching" },
                                            is3D = false,
                                            isLive = false,
                                            sourceTab = "collection",
                                        )
                                        interstitialAdManager.tryShowInterstitial(
                                            activity = activity,
                                            triggerName = "open_collection_matching",
                                        ) {
                                            viewModel.selectMatchingWallpaper(item)
                                            navController.navigate(MatchingDetailRoute(matchingId = item.id))
                                        }
                                    },
                                    onViewAllMatching = {
                                        analytics.logTabSelected(HomeTab.MATCHING.name.lowercase())
                                        viewModel.selectHomeTab(HomeTab.MATCHING)
                                        navigateTopLevel(HomeRoute, forceScrollToTop = true)
                                    },
                                    onSelectPopularChip = { query, isTag ->
                                        viewModel.searchFromCollectionChip(query = query, isTag = isTag)
                                        navigateTopLevel(HomeRoute, forceScrollToTop = true)
                                    },
                                    onOpenMoreWallpaper = { clickedWallpaper ->
                                        analytics.logWallpaperViewed(
                                            category = clickedWallpaper.category,
                                            is3D = false,
                                            isLive = clickedWallpaper.isLive,
                                            sourceTab = "collection",
                                        )
                                        viewModel.openWallpaperInSeriesDetail(clickedWallpaper)
                                        navController.navigate(
                                            DetailRoute(
                                                startIndex = 0,
                                                feedSource = DetailRoute.FEED_SERIES,
                                            ),
                                        )
                                    },
                                    onViewAllMore = {
                                        viewModel.selectHomeTab(HomeTab.AI_ART)
                                        navigateTopLevel(HomeRoute, forceScrollToTop = true)
                                    },
                                    onToggleFavorite = viewModel::toggleFavorite,
                                    onOpenFavorites = {
                                        navController.navigate(FavoritesRoute) {
                                            launchSingleTop = true
                                        }
                                    },
                                    isLoading = isCollectionLoading,
                                    errorMessage = collectionErrorMessage,
                                    onRetry = viewModel::retryCollectionData,
                                    scrollToTopTick = categoriesScrollTopTick,
                                )
                            }

                            composable<AllAnimeSeriesRoute> {
                                val staticFacets by viewModel.staticCatalogFacets.collectAsStateWithLifecycle()
                                val categoryFilterText by viewModel.categoryFilterText.collectAsStateWithLifecycle()
                                val isCollectionLoading by viewModel.isCollectionLoading.collectAsStateWithLifecycle()
                                val collectionErrorMessage by viewModel.collectionErrorMessage.collectAsStateWithLifecycle()
                                val isSplashPreloadComplete by viewModel.isSplashPreloadComplete.collectAsStateWithLifecycle()
                                LaunchedEffect(Unit) {
                                    viewModel.ensureCollectionDataLoaded()
                                }
                                CategoriesScreen(
                                    seriesCollections = staticFacets.allSeriesCollections,
                                    filterText = categoryFilterText,
                                    onFilterChange = viewModel::updateCategorySearch,
                                    onOpenSeriesWallpaper = { clickedWallpaper ->
                                        viewModel.openWallpaperInSeriesDetail(clickedWallpaper)
                                        navController.navigate(
                                            DetailRoute(
                                                startIndex = 0,
                                                feedSource = DetailRoute.FEED_SERIES,
                                            ),
                                        )
                                    },
                                    onOpenOtherSeriesWallpaper = { clickedWallpaper ->
                                        viewModel.openOtherSeriesInDetail(clickedWallpaper)
                                        navController.navigate(
                                            DetailRoute(
                                                startIndex = 0,
                                                feedSource = DetailRoute.FEED_SERIES,
                                            ),
                                        )
                                    },
                                    onBack = { navController.popBackStack() },
                                    isLoading = isCollectionLoading ||
                                            (staticFacets.allSeriesCollections.isEmpty() && !isSplashPreloadComplete),
                                    errorMessage = collectionErrorMessage,
                                    onRetry = viewModel::retryCollectionData,
                                    scrollToTopTick = categoriesScrollTopTick,
                                    nativeAdManager = nativeAdManager,
                                )
                            }

                            composable<SearchRoute> {
                                val liveFacets by viewModel.searchLiveFacets.collectAsStateWithLifecycle()
                                val staticFacets by viewModel.staticCatalogFacets.collectAsStateWithLifecycle()
                                val verifiedStaticTags by viewModel.searchVerifiedStaticTags.collectAsStateWithLifecycle()
                                val trendingBanners by viewModel.searchTrendingBanners.collectAsStateWithLifecycle()
                                val searchCategoryCovers by viewModel.searchCategoryCovers.collectAsStateWithLifecycle()
                                val recentSearches by viewModel.recentSearches.collectAsStateWithLifecycle()
                                val favoriteIdsState = viewModel.favoriteIds.collectAsStateWithLifecycle()
                                val doubleBannerPreviewUrl by viewModel.searchDoubleBannerPreviewUrl.collectAsStateWithLifecycle()
                                SearchScreen(
                                    liveFacets = liveFacets,
                                    staticFacets = staticFacets,
                                    verifiedStaticTags = verifiedStaticTags,
                                    trendingBanners = trendingBanners,
                                    categoryCovers = searchCategoryCovers,
                                    recentSearches = recentSearches,
                                    favoriteIdsState = favoriteIdsState,
                                    doubleBannerPreviewUrl = doubleBannerPreviewUrl,
                                    onOpenDoubleTab = {
                                        viewModel.selectHomeTab(HomeTab.DOUBLE)
                                        navigateTopLevel(HomeRoute, forceScrollToTop = true)
                                    },
                                    onComputeSuggestions = viewModel::getUnifiedSearchSuggestions,
                                    onExecuteSearch = viewModel::executeUnifiedSearch,
                                    onAddRecentSearch = viewModel::addRecentSearch,
                                    onRemoveRecentSearch = viewModel::removeRecentSearch,
                                    onClearRecentSearches = viewModel::clearRecentSearches,
                                    onRestoreRecentSearches = viewModel::restoreRecentSearches,
                                    onSeeAllSeries = {
                                        navController.navigate(AllAnimeSeriesRoute) {
                                            launchSingleTop = true
                                        }
                                    },
                                    onOpenResultWallpaper = { results, clickedIndex ->
                                        val clickedWallpaper = results.getOrNull(clickedIndex)
                                        if (clickedWallpaper != null) {
                                            analytics.logWallpaperViewed(
                                                category = clickedWallpaper.category,
                                                is3D = isDiscover3DWallpaper(clickedWallpaper),
                                                isLive = clickedWallpaper.isLive,
                                                sourceTab = "search",
                                            )
                                        }
                                        if (clickedWallpaper != null && clickedWallpaper.id.startsWith("spatial_")) {
                                            val rawId = clickedWallpaper.id.removePrefix("spatial_")
                                            val spatialItem = viewModel.resolveSpatialWallpaper(rawId)
                                            if (spatialItem != null) {
                                                viewModel.selectSpatialWallpaper(spatialItem)
                                                navController.navigate(SpatialDetailRoute(spatialId = spatialItem.id))
                                            } else {
                                                viewModel.openSearchResultsInDetail(results, clickedIndex)
                                                navController.navigate(
                                                    DetailRoute(
                                                        startIndex = clickedIndex,
                                                        feedSource = DetailRoute.FEED_SERIES,
                                                    ),
                                                )
                                            }
                                        } else {
                                            viewModel.openSearchResultsInDetail(results, clickedIndex)
                                            navController.navigate(
                                                DetailRoute(
                                                    startIndex = clickedIndex,
                                                    feedSource = DetailRoute.FEED_SERIES,
                                                ),
                                            )
                                        }
                                    },
                                    onToggleFavorite = viewModel::toggleFavorite,
                                    onSearchSubmit = { query, isColorSearch, preferLive, facetType ->
                                        viewModel.searchFromSearchScreen(
                                            query = query,
                                            isColorSearch = isColorSearch,
                                            preferLive = preferLive,
                                            facetType = facetType,
                                        )
                                        navigateTopLevel(HomeRoute, forceScrollToTop = true)
                                    },
                                    onScreenEntered = viewModel::onSearchScreenEntered,
                                    scrollToTopTick = searchScrollTopTick,
                                    nativeAdManager = nativeAdManager,
                                )
                            }

                            composable<FavoritesRoute> {
                                val favorites by viewModel.favorites.collectAsStateWithLifecycle()
                                FavoritesScreen(
                                    favorites = favorites,
                                    onOpenWallpaper = { wallpaper, sortedLiveWallpapers ->
                                        when {
                                            isSpatialFavorite(wallpaper) -> {
                                                val rawId = wallpaper.id.removePrefix("spatial_")
                                                val spatialItem = viewModel.resolveSpatialWallpaper(rawId)
                                                    ?: com.example.domain.model.SpatialWallpaperItem.fromFavoriteWallpaper(wallpaper)
                                                if (spatialItem != null) {
                                                    viewModel.selectSpatialWallpaper(spatialItem)
                                                    navController.navigate(SpatialDetailRoute(spatialId = spatialItem.id))
                                                } else {
                                                    viewModel.selectWallpaperForSetup(wallpaper)
                                                    navController.navigate(SetupWallpaperRoute(wallpaperId = wallpaper.id))
                                                }
                                            }
                                            isMatchingFavorite(wallpaper) -> {
                                                val rawMatchingId = MatchingWallpaperItem.extractRawMatchingId(wallpaper.id)
                                                val matchingItem = viewModel.resolveMatchingWallpaper(rawMatchingId)
                                                    ?: MatchingWallpaperItem.fromFavoriteWallpaper(wallpaper)
                                                if (matchingItem != null) {
                                                    viewModel.selectMatchingWallpaper(matchingItem)
                                                    navController.navigate(MatchingDetailRoute(matchingId = matchingItem.id))
                                                } else {
                                                    viewModel.selectWallpaperForSetup(wallpaper)
                                                    navController.navigate(SetupWallpaperRoute(wallpaperId = wallpaper.id))
                                                }
                                            }
                                            isDoubleFavorite(wallpaper) -> {
                                                val doubleItem = viewModel.resolveDoubleWallpaper(wallpaper.id)
                                                    ?: DoubleWallpaperItem.fromFavoriteWallpaper(wallpaper)
                                                if (doubleItem != null) {
                                                    viewModel.markDoubleWallpaperUnlocked(doubleItem.id)
                                                    viewModel.selectDoubleWallpaper(doubleItem)
                                                    navController.navigate(DoubleDetailRoute(doubleId = doubleItem.id))
                                                } else {
                                                    viewModel.selectWallpaperForSetup(wallpaper)
                                                    navController.navigate(SetupWallpaperRoute(wallpaperId = wallpaper.id))
                                                }
                                            }
                                            wallpaper.isLive -> {
                                                val liveFeed = sortedLiveWallpapers
                                                    .ifEmpty { listOf(wallpaper) }
                                                    .distinctBy { it.id }
                                                val liveIndex = liveFeed.indexOfFirst { it.id == wallpaper.id }.coerceAtLeast(0)
                                                viewModel.openSearchResultsInDetail(liveFeed, liveIndex)
                                                navController.navigate(
                                                    DetailRoute(
                                                        startIndex = liveIndex,
                                                        feedSource = DetailRoute.FEED_SERIES,
                                                    ),
                                                )
                                            }
                                            else -> {
                                                // Static / Artworks / AI Art / Rating -> Direct Apply via SetupWallpaperScreen
                                                viewModel.selectWallpaperForSetup(wallpaper)
                                                navController.navigate(SetupWallpaperRoute(wallpaperId = wallpaper.id))
                                            }
                                        }
                                    },
                                    onResolveDoubleWallpaper = viewModel::resolveDoubleWallpaper,
                                    onResolveMatchingWallpaper = viewModel::resolveMatchingWallpaper,
                                    onRemoveFavorites = viewModel::removeFavoritesQuietly,
                                    onRestoreFavorites = viewModel::restoreFavorites,
                                    onExploreClick = { navigateTopLevel(HomeRoute) },
                                    onBack = { navController.popBackStack() },
                                )
                            }

                            composable<SettingsRoute> {
                                val settings by viewModel.settings.collectAsStateWithLifecycle()
                                val favorites by viewModel.favorites.collectAsStateWithLifecycle()
                                LaunchedEffect(consentManager) {
                                    consentManager.refreshPrivacyOptionsStatus()
                                }
                                SettingsScreen(
                                    settings = settings,
                                    savedCount = favorites.size,
                                    onOpenSaved = {
                                        navController.navigate(FavoritesRoute) {
                                            launchSingleTop = true
                                        }
                                    },
                                    onWifiOnlyDownloadsChanged = viewModel::setWifiOnlyDownloads,
                                    onUseKuroDirectInstallerChanged = viewModel::setUseKuroDirectInstaller,
                                    onPushNotificationsChanged = viewModel::setPushNotificationsEnabled,
                                    onPushNotificationPermissionDenied = viewModel::notifyNotificationPermissionDenied,
                                    onClearCache = viewModel::clearAllAppCache,
                                    onSubmitWallpaperRequest = viewModel::submitWallpaperRequest,
                                    onOpenPrivacyPolicy = {
                                        navController.navigate(PrivacyPolicyRoute) {
                                            launchSingleTop = true
                                        }
                                    },
                                    showPrivacyOptionsButton = isPrivacyOptionsRequired,
                                    onOpenPrivacyOptions = {
                                        activity?.let { act ->
                                            val privacyErrorMsg = act.resources.getString(R.string.settings_ad_privacy_error)
                                            appOpenAdManager.suppressNextWarmResumeOnce()
                                            consentManager.showPrivacyOptionsForm(act) { formError ->
                                                if (formError != null) {
                                                    coroutineScope.launch {
                                                        snackbarHostState.showSnackbar(
                                                            message = privacyErrorMsg,
                                                            duration = SnackbarDuration.Short,
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    },
                                    scrollToTopTick = settingsScrollTopTick,
                                )
                            }

                            composable<PrivacyPolicyRoute> {
                                val openWebError = stringResource(id = R.string.privacy_policy_open_web_error)
                                val baseUriHandler = LocalUriHandler.current
                                val suppressingUriHandler = remember(baseUriHandler, appOpenAdManager) {
                                    object : UriHandler {
                                        override fun openUri(uri: String) {
                                            appOpenAdManager.suppressNextWarmResumeOnce()
                                            baseUriHandler.openUri(uri)
                                        }
                                    }
                                }
                                CompositionLocalProvider(LocalUriHandler provides suppressingUriHandler) {
                                    PrivacyPolicyScreen(
                                        onBack = { navController.popBackStack() },
                                        onOpenWebFailed = {
                                            coroutineScope.launch {
                                                snackbarHostState.currentSnackbarData?.dismiss()
                                                snackbarHostState.showSnackbar(
                                                    message = openWebError,
                                                    duration = SnackbarDuration.Short,
                                                )
                                            }
                                        },
                                    )
                                }
                            }

                            composable<RatingDetailRoute>(
                                enterTransition = {
                                    fadeIn(animationSpec = tween(260, easing = FastOutSlowInEasing)) +
                                            scaleIn(
                                                initialScale = 0.96f,
                                                animationSpec = tween(260, easing = FastOutSlowInEasing),
                                            )
                                },
                                popExitTransition = {
                                    fadeOut(animationSpec = tween(220, easing = FastOutSlowInEasing)) +
                                            scaleOut(
                                                targetScale = 0.96f,
                                                animationSpec = tween(220, easing = FastOutSlowInEasing),
                                            )
                                },
                            ) { entry ->
                                val route = entry.toRoute<RatingDetailRoute>()
                                val selectedRating by viewModel.selectedRatingWallpaper.collectAsStateWithLifecycle()
                                val homeState by viewModel.homeState.collectAsStateWithLifecycle()
                                val favoriteIds by viewModel.favoriteIds.collectAsStateWithLifecycle()
                                val actionState by viewModel.detailActionState.collectAsStateWithLifecycle()
                                val resolvedRating = remember(route.wallpaperId, selectedRating, homeState.ratingItems) {
                                    selectedRating?.takeIf { it.id == route.wallpaperId }
                                        ?: homeState.ratingItems.firstOrNull { it.id == route.wallpaperId }
                                        ?: viewModel.resolveRatingWallpaper(route.wallpaperId)
                                }
                                RatingDetailScreen(
                                    wallpaper = resolvedRating,
                                    isFavorite = resolvedRating?.id != null && resolvedRating.id in favoriteIds,
                                    isProcessing = actionState.isProcessingAction,
                                    processingLabel = actionState.processingLabel,
                                    progressPercent = actionState.liveDownloadProgress,
                                    onBack = {
                                        if (actionState.isProcessingAction) return@RatingDetailScreen
                                        navController.popBackStack()
                                    },
                                    onDownload = { wp ->
                                        runWithGalleryWritePermission {
                                            viewModel.downloadFilteredWallpaper(
                                                wallpaper = wp,
                                                cropToPortrait = false,
                                            )
                                        }
                                    },
                                    onShare = viewModel::shareWallpaperImage,
                                    onApplyWallpaper = { wp ->
                                        viewModel.selectWallpaperForSetup(wp)
                                        navController.navigate(
                                            SetupWallpaperRoute(wallpaperId = wp.id),
                                        )
                                    },
                                    onToggleFavorite = viewModel::toggleFavorite,
                                )
                            }

                            composable<DetailRoute>(
                                enterTransition = {
                                    fadeIn(animationSpec = tween(280, easing = FastOutSlowInEasing)) +
                                            scaleIn(
                                                initialScale = 0.96f,
                                                animationSpec = tween(280, easing = FastOutSlowInEasing),
                                            )
                                },
                                popExitTransition = {
                                    fadeOut(animationSpec = tween(240, easing = FastOutSlowInEasing)) +
                                            scaleOut(
                                                targetScale = 0.96f,
                                                animationSpec = tween(240, easing = FastOutSlowInEasing),
                                            )
                                },
                            ) { entry ->
                                val route = entry.toRoute<DetailRoute>()
                                val actionState by viewModel.detailActionState.collectAsStateWithLifecycle()
                                val favoriteIdsState = viewModel.favoriteIds.collectAsStateWithLifecycle()
                                val settings by viewModel.settings.collectAsStateWithLifecycle()
                                val seriesState by viewModel.seriesDetailState.collectAsStateWithLifecycle()
                                val isSeriesSource = route.feedSource == DetailRoute.FEED_SERIES
                                val isCollectionSource = route.feedSource == DetailRoute.FEED_COLLECTION
                                val isRatingSource = route.feedSource == DetailRoute.FEED_RATING
                                val isMainSource = route.feedSource == DetailRoute.FEED_MAIN

                                val feed: List<com.example.domain.model.AppWallpaper>
                                val totalCountHint: Int?
                                val isLoadingFeed: Boolean
                                val hasMore: Boolean
                                val isLoadingMore: Boolean

                                when {
                                    isSeriesSource -> {
                                        feed = seriesState.items
                                        totalCountHint = seriesState.items.size
                                        isLoadingFeed = seriesState.items.isEmpty()
                                        hasMore = false
                                        isLoadingMore = false
                                    }
                                    isCollectionSource -> {
                                        val collectionDetailState by viewModel.collectionDetailState.collectAsStateWithLifecycle()
                                        feed = collectionDetailState.items
                                        totalCountHint = collectionDetailState.totalCount
                                        isLoadingFeed = collectionDetailState.isLoadingInitial
                                        hasMore = collectionDetailState.hasMore
                                        isLoadingMore = collectionDetailState.isLoadingMore
                                    }
                                    isRatingSource -> {
                                        val homeState by viewModel.homeState.collectAsStateWithLifecycle()
                                        feed = homeState.ratingItems
                                        totalCountHint = feed.size.takeIf { it > 0 }
                                        isLoadingFeed = false
                                        hasMore = false
                                        isLoadingMore = false
                                    }
                                    isMainSource -> {
                                        val homeState by viewModel.homeState.collectAsStateWithLifecycle()
                                        feed = remember(homeState.feedStatus, homeState.trendingBanners) {
                                            when (val status = homeState.feedStatus) {
                                                is FeedStatus.Success -> status.items
                                                else -> homeState.trendingBanners
                                            }
                                        }
                                        totalCountHint = null
                                        isLoadingFeed = false
                                        hasMore = homeState.hasMore
                                        isLoadingMore = homeState.isLoadingMore
                                    }
                                    else -> {
                                        val favorites by viewModel.favorites.collectAsStateWithLifecycle()
                                        feed = remember(route.feedSource, favorites) {
                                            when (route.feedSource) {
                                                DetailRoute.FEED_FAVORITES_STATIC -> favorites.filter { isStaticArtworkFavorite(it) }
                                                DetailRoute.FEED_FAVORITES_LIVE -> favorites.filter { it.isLive }
                                                else -> favorites
                                            }
                                        }
                                        totalCountHint = null
                                        isLoadingFeed = false
                                        hasMore = false
                                        isLoadingMore = false
                                    }
                                }

                                DetailPreviewScreen(
                                    wallpapers = feed,
                                    initialIndex = if (isSeriesSource) {
                                        seriesState.initialIndex
                                    } else {
                                        route.startIndex.coerceIn(0, (feed.size - 1).coerceAtLeast(0))
                                    },
                                    favoriteIdsState = favoriteIdsState,
                                    isProcessing = actionState.isProcessingAction,
                                    processingLabel = actionState.processingLabel,
                                    liveDownloadProgress = actionState.liveDownloadProgress,
                                    appliedSuccessTarget = actionState.appliedSuccessTarget,
                                    muteLiveAudio = settings.muteLiveWallpaper,
                                    onBack = {
                                        if (actionState.isProcessingAction) return@DetailPreviewScreen
                                        navController.popBackStack()
                                    },
                                    // Trigger Point #1: Apply Static Wallpaper (on tap before BitmapCropper)
                                    onSetStaticWallpaper = { wp, target, scaleMode ->
                                        interstitialAdManager.tryShowInterstitial(
                                            activity = activity,
                                            triggerName = "apply_static_detail",
                                        ) {
                                            lastPendingStaticApplyType = "static"
                                            lastPendingStaticApplyTarget = target.name.lowercase()
                                            viewModel.setStaticWallpaper(
                                                wallpaper = wp,
                                                target = target,
                                                scaleMode = scaleMode,
                                            )
                                        }
                                    },
                                    onOpenSetupWallpaper = { wp ->
                                        viewModel.selectWallpaperForSetup(wp)
                                        navController.navigate(SetupWallpaperRoute(wallpaperId = wp.id))
                                    },
                                    // Trigger Point #2: Apply Live Wallpaper (on tap before video download / system picker)
                                    onSetLiveWallpaper = { wp ->
                                        interstitialAdManager.tryShowInterstitial(
                                            activity = activity,
                                            triggerName = "apply_live_wallpaper",
                                        ) {
                                            viewModel.applyLiveWallpaper(wp)
                                        }
                                    },
                                    onToggleFavorite = viewModel::toggleFavorite,
                                    onDismissAppliedSuccess = viewModel::dismissAppliedSuccess,
                                    totalCountHint = totalCountHint,
                                    isLoadingFeed = isLoadingFeed,
                                    hasMore = hasMore,
                                    isLoadingMore = isLoadingMore,
                                    onLoadMore = {
                                        when {
                                            isCollectionSource -> viewModel.loadMoreCollectionDetail()
                                            isMainSource -> viewModel.loadMore()
                                        }
                                    },
                                    seriesName = if (isSeriesSource) seriesState.seriesName else null,
                                    seriesSessionId = if (isSeriesSource) seriesState.sessionId else 0L,
                                    fallbackCategory = if (isSeriesSource) seriesState.fallbackCategory else null,
                                    onExploreCategory = if (isSeriesSource) {
                                        { categoryName ->
                                            viewModel.openCategoryFromDetail(categoryName)
                                            navController.popBackStack()
                                        }
                                    } else {
                                        null
                                    },
                                )
                            }

                            composable<SetupWallpaperRoute>(
                                enterTransition = {
                                    fadeIn(animationSpec = tween(260, easing = FastOutSlowInEasing))
                                },
                                popExitTransition = {
                                    fadeOut(animationSpec = tween(220, easing = FastOutSlowInEasing))
                                },
                            ) { entry ->
                                val route = entry.toRoute<SetupWallpaperRoute>()
                                val selectedForSetup by viewModel.selectedWallpaperForSetup.collectAsStateWithLifecycle()
                                val actionState by viewModel.detailActionState.collectAsStateWithLifecycle()
                                val resolvedWallpaper = remember(route.wallpaperId, selectedForSetup) {
                                    selectedForSetup?.takeIf { it.id == route.wallpaperId }
                                        ?: viewModel.resolveWallpaperForSetup(route.wallpaperId)
                                }
                                SetupWallpaperScreen(
                                    wallpaper = resolvedWallpaper,
                                    isProcessing = actionState.isProcessingAction,
                                    processingLabel = actionState.processingLabel,
                                    progressPercent = actionState.liveDownloadProgress,
                                    appliedSuccessTarget = actionState.appliedSuccessTarget,
                                    onBack = {
                                        if (actionState.isProcessingAction) return@SetupWallpaperScreen
                                        navController.popBackStack()
                                    },
                                    // Trigger Point #1: Apply Static Wallpaper (on tap before BitmapCropper)
                                    onApplyWallpaper = { wp, target, filter, brightness ->
                                        interstitialAdManager.tryShowInterstitial(
                                            activity = activity,
                                            triggerName = "apply_static_setup",
                                        ) {
                                            lastPendingStaticApplyType = "static"
                                            lastPendingStaticApplyTarget = target.name.lowercase()
                                            viewModel.setStaticWallpaper(
                                                wallpaper = wp,
                                                target = target,
                                                filter = filter,
                                                brightness = brightness,
                                            )
                                        }
                                    },
                                    onDownloadPortrait = { wp, filter, brightness ->
                                        runWithGalleryWritePermission {
                                            val startPortraitDownload = {
                                                viewModel.downloadFilteredWallpaper(
                                                    wallpaper = wp,
                                                    filter = filter,
                                                    brightness = brightness,
                                                    cropToPortrait = true,
                                                )
                                            }
                                            rewardedAdManager.show(
                                                activity = activity,
                                                onRewardEarned = startPortraitDownload,
                                                onFallback = startPortraitDownload,
                                                onDismissedWithoutReward = {
                                                    coroutineScope.launch {
                                                        snackbarHostState.currentSnackbarData?.dismiss()
                                                        snackbarHostState.showSnackbar(
                                                            message = "Watch the short ad to unlock Portrait download.",
                                                            duration = SnackbarDuration.Short,
                                                        )
                                                    }
                                                },
                                                featureName = "portrait_download",
                                            )
                                        }
                                    },
                                    onDownloadOriginal = { wp, filter, brightness ->
                                        runWithGalleryWritePermission {
                                            val startOriginalDownload = {
                                                viewModel.downloadFilteredWallpaper(
                                                    wallpaper = wp,
                                                    filter = filter,
                                                    brightness = brightness,
                                                    cropToPortrait = false,
                                                )
                                            }
                                            rewardedAdManager.show(
                                                activity = activity,
                                                onRewardEarned = startOriginalDownload,
                                                onFallback = startOriginalDownload,
                                                onDismissedWithoutReward = {
                                                    coroutineScope.launch {
                                                        snackbarHostState.currentSnackbarData?.dismiss()
                                                        snackbarHostState.showSnackbar(
                                                            message = "Watch the short ad to unlock Original resolution download.",
                                                            duration = SnackbarDuration.Short,
                                                        )
                                                    }
                                                },
                                                featureName = "original_download",
                                            )
                                        }
                                    },
                                    onDismissAppliedSuccess = viewModel::dismissAppliedSuccess,
                                )
                            }

                            composable<DoubleDetailRoute>(
                                enterTransition = {
                                    fadeIn(animationSpec = tween(260, easing = FastOutSlowInEasing)) +
                                            scaleIn(
                                                initialScale = 0.96f,
                                                animationSpec = tween(260, easing = FastOutSlowInEasing),
                                            )
                                },
                                popExitTransition = {
                                    fadeOut(animationSpec = tween(220, easing = FastOutSlowInEasing)) +
                                            scaleOut(
                                                targetScale = 0.96f,
                                                animationSpec = tween(220, easing = FastOutSlowInEasing),
                                            )
                                },
                            ) { entry ->
                                val route = entry.toRoute<DoubleDetailRoute>()
                                val selectedDouble by viewModel.selectedDoubleWallpaper.collectAsStateWithLifecycle()
                                val doubleList by viewModel.doubleWallpapers.collectAsStateWithLifecycle()
                                val actionState by viewModel.detailActionState.collectAsStateWithLifecycle()
                                val settings by viewModel.settings.collectAsStateWithLifecycle()
                                val favoriteIds by viewModel.favoriteIds.collectAsStateWithLifecycle()
                                val resolvedDouble = remember(route.doubleId, selectedDouble, doubleList) {
                                    selectedDouble?.takeIf { it.id == route.doubleId }
                                        ?: doubleList.firstOrNull { it.id == route.doubleId }
                                        ?: viewModel.resolveDoubleWallpaper(route.doubleId)
                                }
                                DoubleDetailScreen(
                                    item = resolvedDouble,
                                    isProcessing = actionState.isProcessingAction,
                                    processingLabel = actionState.processingLabel,
                                    progressPercent = actionState.liveDownloadProgress,
                                    appliedSuccessTarget = actionState.appliedSuccessTarget,
                                    onBack = {
                                        if (actionState.isProcessingAction) return@DoubleDetailScreen
                                        navController.popBackStack()
                                    },
                                    onRequestUnlock = { onUnlocked ->
                                        val unlockAndPersist = {
                                            resolvedDouble?.let { viewModel.markDoubleWallpaperUnlocked(it.id) }
                                            onUnlocked()
                                        }
                                        rewardedAdManager.show(
                                            activity = activity,
                                            onRewardEarned = unlockAndPersist,
                                            onFallback = unlockAndPersist,
                                            onDismissedWithoutReward = {
                                                coroutineScope.launch {
                                                    snackbarHostState.currentSnackbarData?.dismiss()
                                                    snackbarHostState.showSnackbar(
                                                        message = "Watch the short ad to unlock this Double Wallpaper.",
                                                        duration = SnackbarDuration.Short,
                                                    )
                                                }
                                            },
                                            featureName = "double_unlock",
                                        )
                                    },
                                    // Trigger Point #1: Apply Double Wallpaper (on tap before BitmapCropper)
                                    onApplyDoubleWallpaper = { item ->
                                        interstitialAdManager.tryShowInterstitial(
                                            activity = activity,
                                            triggerName = "apply_double_wallpaper",
                                        ) {
                                            lastPendingStaticApplyType = "double"
                                            lastPendingStaticApplyTarget = "both"
                                            viewModel.applyDoubleWallpaper(item)
                                        }
                                    },
                                    onDismissAppliedSuccess = viewModel::dismissAppliedSuccess,
                                    isUnlocked = resolvedDouble?.id != null &&
                                            (resolvedDouble.id in settings.unlockedDoubleIds || resolvedDouble.id in favoriteIds),
                                    isFavorite = resolvedDouble?.id != null && resolvedDouble.id in favoriteIds,
                                    onToggleFavorite = viewModel::toggleDoubleFavorite,
                                )
                            }

                            composable<MatchingDetailRoute>(
                                enterTransition = {
                                    fadeIn(animationSpec = tween(260, easing = FastOutSlowInEasing)) +
                                            scaleIn(
                                                initialScale = 0.96f,
                                                animationSpec = tween(260, easing = FastOutSlowInEasing),
                                            )
                                },
                                popExitTransition = {
                                    fadeOut(animationSpec = tween(220, easing = FastOutSlowInEasing)) +
                                            scaleOut(
                                                targetScale = 0.96f,
                                                animationSpec = tween(220, easing = FastOutSlowInEasing),
                                            )
                                },
                            ) { entry ->
                                val route = entry.toRoute<MatchingDetailRoute>()
                                val selectedMatching by viewModel.selectedMatchingWallpaper.collectAsStateWithLifecycle()
                                val matchingList by viewModel.matchingWallpapers.collectAsStateWithLifecycle()
                                val actionState by viewModel.detailActionState.collectAsStateWithLifecycle()
                                val favoriteIds by viewModel.favoriteIds.collectAsStateWithLifecycle()
                                val resolvedMatching = remember(route.matchingId, selectedMatching, matchingList) {
                                    selectedMatching?.takeIf { it.id == route.matchingId }
                                        ?: matchingList.firstOrNull { it.id == route.matchingId }
                                        ?: viewModel.resolveMatchingWallpaper(route.matchingId)
                                }
                                MatchingDetailScreen(
                                    item = resolvedMatching,
                                    isProcessing = actionState.isProcessingAction,
                                    processingLabel = actionState.processingLabel,
                                    onBack = {
                                        if (actionState.isProcessingAction) return@MatchingDetailScreen
                                        navController.popBackStack()
                                    },
                                    onApplyThisPart = { item, partIndex ->
                                        val selectedPartWallpaper = item.toAppWallpaper(partIndex)
                                        viewModel.selectWallpaperForSetup(selectedPartWallpaper)
                                        navController.navigate(
                                            SetupWallpaperRoute(wallpaperId = selectedPartWallpaper.id),
                                        )
                                    },
                                    onDownloadPartWithAd = { item, partIndex ->
                                        runWithGalleryWritePermission {
                                            val startPartDownload = {
                                                viewModel.downloadMatchingPartToGallery(item, partIndex)
                                            }
                                            rewardedAdManager.show(
                                                activity = activity,
                                                onRewardEarned = startPartDownload,
                                                onFallback = startPartDownload,
                                                onDismissedWithoutReward = {
                                                    coroutineScope.launch {
                                                        snackbarHostState.currentSnackbarData?.dismiss()
                                                        snackbarHostState.showSnackbar(
                                                            message = "Watch the short ad to unlock wallpaper download.",
                                                            duration = SnackbarDuration.Short,
                                                        )
                                                    }
                                                },
                                                featureName = "matching_download",
                                            )
                                        }
                                    },
                                    favoriteIds = favoriteIds,
                                    onToggleFavorite = viewModel::toggleMatchingPartFavorite,
                                )
                            }

                            composable<SpatialDetailRoute>(
                                enterTransition = {
                                    fadeIn(animationSpec = tween(260, easing = FastOutSlowInEasing)) +
                                            scaleIn(
                                                initialScale = 0.96f,
                                                animationSpec = tween(260, easing = FastOutSlowInEasing),
                                            )
                                },
                                popExitTransition = {
                                    fadeOut(animationSpec = tween(220, easing = FastOutSlowInEasing)) +
                                            scaleOut(
                                                targetScale = 0.96f,
                                                animationSpec = tween(220, easing = FastOutSlowInEasing),
                                            )
                                },
                            ) { entry ->
                                val route = entry.toRoute<SpatialDetailRoute>()
                                val selectedSpatial by viewModel.selectedSpatialWallpaper.collectAsStateWithLifecycle()
                                val spatialList by viewModel.spatialWallpapers.collectAsStateWithLifecycle()
                                val actionState by viewModel.detailActionState.collectAsStateWithLifecycle()
                                val favoriteIds by viewModel.favoriteIds.collectAsStateWithLifecycle()
                                val resolvedSpatial = remember(route.spatialId, selectedSpatial, spatialList) {
                                    selectedSpatial?.takeIf { it.id == route.spatialId }
                                        ?: spatialList.firstOrNull { it.id == route.spatialId }
                                        ?: viewModel.resolveSpatialWallpaper(route.spatialId)
                                }
                                SpatialDetailScreen(
                                    item = resolvedSpatial,
                                    isProcessing = actionState.isProcessingAction,
                                    processingLabel = actionState.processingLabel,
                                    onBack = {
                                        if (actionState.isProcessingAction) return@SpatialDetailScreen
                                        navController.popBackStack()
                                    },
                                    // Trigger Point #2: Apply 3D Wallpaper (on tap before staging / system picker)
                                    onApply3DWallpaper = { item ->
                                        interstitialAdManager.tryShowInterstitial(
                                            activity = activity,
                                            triggerName = "apply_spatial_3d_wallpaper",
                                        ) {
                                            viewModel.applySpatial3DWallpaper(item)
                                        }
                                    },
                                    onApplyStatic = { item ->
                                        val staticWallpaper = item.toAppWallpaper()
                                        viewModel.selectWallpaperForSetup(staticWallpaper)
                                        navController.navigate(
                                            SetupWallpaperRoute(wallpaperId = staticWallpaper.id),
                                        )
                                    },
                                    onDownloadWithAd = { item ->
                                        runWithGalleryWritePermission {
                                            val startSpatialDownload = {
                                                viewModel.downloadSpatialWallpaperToGallery(item)
                                            }
                                            rewardedAdManager.show(
                                                activity = activity,
                                                onRewardEarned = startSpatialDownload,
                                                onFallback = startSpatialDownload,
                                                onDismissedWithoutReward = {
                                                    coroutineScope.launch {
                                                        snackbarHostState.currentSnackbarData?.dismiss()
                                                        snackbarHostState.showSnackbar(
                                                            message = "Watch the short ad to unlock 3D Spatial download.",
                                                            duration = SnackbarDuration.Short,
                                                        )
                                                    }
                                                },
                                                featureName = "spatial_download",
                                            )
                                        }
                                    },
                                    isFavorite = resolvedSpatial?.let { "spatial_${it.id}" in favoriteIds } == true,
                                    onToggleFavorite = viewModel::toggleSpatialFavorite,
                                )
                            }
                        }
                    }
                    if (isWideScreen && canRequestAds && remoteAdConfig.isBannerActive && !isSplashRoute) {
                        AdaptiveBannerAd(
                            adUnitId = BuildConfig.ADMOB_BANNER_AD_UNIT_ID,
                            topSafeMargin = 24.dp,
                            isVisible = !isFullScreenRoute,
                        )
                    }
                }
            }
        }

        // Right-to-Left Sidebar Overlay (Edge-to-Edge above Scaffold & BottomBar)
        KuroSideDrawer(
            isOpen = isSideDrawerOpen,
            selectedTab = drawerSelectedTab,
            categories = drawerCategories,
            onDismiss = { isSideDrawerOpen = false },
            onSelectHomeTab = { tab ->
                isSideDrawerOpen = false
                analytics.logTabSelected(tab.name.lowercase())
                viewModel.selectHomeTab(tab)
                navigateTopLevel(HomeRoute, forceScrollToTop = true)
            },
            onOpenFavorites = {
                isSideDrawerOpen = false
                navController.navigate(FavoritesRoute) {
                    launchSingleTop = true
                }
            },
            onOpenSettings = {
                isSideDrawerOpen = false
                navigateTopLevel(SettingsRoute)
            },
            onSelectCategory = { categoryName ->
                isSideDrawerOpen = false
                viewModel.selectSidebarCategory(categoryName)
                navigateTopLevel(HomeRoute, forceScrollToTop = true)
            },
        )
    }
}

/**
 * Checks whether the current device/profile supports and permits setting Live Wallpapers.
 * Wraps [WallpaperManager] queries in `runCatching` so Robolectric and exotic OEM ROMs never crash.
 * Returns `null` when setting is allowed, or a user-facing message explaining why it cannot proceed.
 */
internal fun resolveLiveWallpaperUnsupportedReason(context: Context): String? {
    val hasLiveFeature = runCatching {
        context.packageManager.hasSystemFeature(PackageManager.FEATURE_LIVE_WALLPAPER)
    }.getOrDefault(false)
    if (!hasLiveFeature) {
        return "This device does not support Live Wallpapers"
    }
    val wm = runCatching { WallpaperManager.getInstance(context) }.getOrNull() ?: return null
    val isSupported = runCatching { wm.isWallpaperSupported }.getOrDefault(true)
    if (!isSupported) {
        return "This device does not support changing wallpapers"
    }
    val isAllowed = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
        runCatching { wm.isSetWallpaperAllowed }.getOrDefault(true)
    } else {
        true
    }
    if (!isAllowed) {
        return "Setting wallpapers is restricted on this device"
    }
    return null
}
