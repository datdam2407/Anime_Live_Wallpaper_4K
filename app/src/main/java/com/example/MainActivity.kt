package com.example

import android.content.ActivityNotFoundException
import android.content.ComponentName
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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Explore
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.rounded.Explore
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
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
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import androidx.core.content.FileProvider
import com.example.ads.AdaptiveBannerAd
import com.example.ads.findActivity
import com.example.core.util.UserFacingErrorMapper
import com.example.domain.model.HomeTab
import com.example.domain.model.WallpaperTarget
import com.example.ui.components.KuroSideDrawer
import com.example.ui.navigation.AllAnimeSeriesRoute
import com.example.ui.navigation.CategoriesRoute
import com.example.ui.navigation.DetailRoute
import com.example.ui.navigation.DoubleDetailRoute
import com.example.ui.navigation.FavoritesRoute
import com.example.ui.navigation.HomeRoute
import com.example.ui.navigation.MatchingDetailRoute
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
import com.example.ui.screens.SearchScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.screens.SetupWallpaperScreen
import com.example.ui.screens.SpatialDetailScreen
import com.example.ui.screens.SplashScreen
import com.example.ui.state.FeedStatus
import com.example.ui.state.MainViewModel
import com.example.ui.state.UiEvent
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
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
    val interstitialAdManager = appContainer.interstitialAdManager
    val nativeAdManager = appContainer.nativeAdManager
    val rewardedAdManager = appContainer.rewardedAdManager
    val canRequestAds by consentManager.canRequestAds.collectAsStateWithLifecycle()
    val isPrivacyOptionsRequired by consentManager.privacyOptionsRequired.collectAsStateWithLifecycle()
    val coroutineScope = rememberCoroutineScope()

    var pendingLiveWallpaperComponent by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingLiveWallpaperTarget by rememberSaveable { mutableStateOf(WallpaperTarget.BOTH.name) }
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
            legacyStoragePermissionLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        }
    }

    val liveWallpaperLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        val expectedComponent = pendingLiveWallpaperComponent?.let(ComponentName::unflattenFromString)
        val target = runCatching { WallpaperTarget.valueOf(pendingLiveWallpaperTarget) }
            .getOrDefault(WallpaperTarget.BOTH)
        pendingLiveWallpaperComponent = null
        pendingLiveWallpaperTarget = WallpaperTarget.BOTH.name
        val isSpatialComponent = expectedComponent?.className ==
            LiveWallpaperHelper.getSpatialLiveWallpaperComponent(context).className
        val applied = LiveWallpaperHelper.wasLiveWallpaperApplied(
            context = context,
            resultCode = result.resultCode,
            expectedComponent = expectedComponent,
        )
        if (applied) {
            val committed = if (!isSpatialComponent) {
                com.example.util.MediaDownloadManager.confirmStagedServiceSlot(
                    context = context,
                    serviceClassName = expectedComponent?.className,
                )
            } else {
                null
            }
            interstitialAdManager.markWallpaperApplied()
            viewModel.onLiveWallpaperAppliedSuccess(
                target = target,
                committedFilePath = committed?.first,
                committedTitle = committed?.second,
            )
        } else if (!isSpatialComponent) {
            com.example.util.MediaDownloadManager.rollbackStagedServiceSlot(
                context = context,
                serviceClassName = expectedComponent?.className,
            )
        }
    }

    fun launchAlternatingLiveWallpaperPicker(target: WallpaperTarget = WallpaperTarget.BOTH) {
        if (!context.packageManager.hasSystemFeature(PackageManager.FEATURE_LIVE_WALLPAPER)) {
            com.example.util.MediaDownloadManager.rollbackStagedServiceSlot(context, null)
            coroutineScope.launch {
                snackbarHostState.currentSnackbarData?.dismiss()
                snackbarHostState.showSnackbar(
                    message = "This device does not support Live Wallpapers",
                    duration = SnackbarDuration.Short,
                )
            }
            return
        }
        val targetComponent = LiveWallpaperHelper.getNextLiveWallpaperComponent(context)
        // Synchronously stage candidate slot in memory + async apply() BEFORE launching Picker so
        // preview reads the new video immediately without sending premature reload broadcasts.
        com.example.util.MediaDownloadManager.stageServiceSlotForPicker(
            context = context,
            serviceClassName = targetComponent.className,
        )
        pendingLiveWallpaperComponent = targetComponent.flattenToString()
        pendingLiveWallpaperTarget = target.name
        val changeIntent = LiveWallpaperHelper.createChangeLiveWallpaperIntent(targetComponent)
        try {
            liveWallpaperLauncher.launch(changeIntent)
        } catch (_: Exception) {
            runCatching {
                liveWallpaperLauncher.launch(LiveWallpaperHelper.createLiveWallpaperChooserIntent())
            }.onFailure {
                com.example.util.MediaDownloadManager.rollbackStagedServiceSlot(
                    context = context,
                    serviceClassName = targetComponent.className,
                )
                pendingLiveWallpaperComponent = null
                pendingLiveWallpaperTarget = WallpaperTarget.BOTH.name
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

    fun launchSpatialLiveWallpaperPicker() {
        if (!context.packageManager.hasSystemFeature(PackageManager.FEATURE_LIVE_WALLPAPER)) {
            coroutineScope.launch {
                snackbarHostState.currentSnackbarData?.dismiss()
                snackbarHostState.showSnackbar(
                    message = "This device does not support Live Wallpapers",
                    duration = SnackbarDuration.Short,
                )
            }
            return
        }
        val targetComponent = LiveWallpaperHelper.getSpatialLiveWallpaperComponent(context)
        pendingLiveWallpaperComponent = targetComponent.flattenToString()
        pendingLiveWallpaperTarget = WallpaperTarget.BOTH.name
        val changeIntent = LiveWallpaperHelper.createSpatialLiveWallpaperIntent(context)
        try {
            liveWallpaperLauncher.launch(changeIntent)
        } catch (_: Exception) {
            runCatching {
                liveWallpaperLauncher.launch(LiveWallpaperHelper.createLiveWallpaperChooserIntent())
            }.onFailure {
                pendingLiveWallpaperComponent = null
                pendingLiveWallpaperTarget = WallpaperTarget.BOTH.name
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

    // Gather Google UMP GDPR/CCPA consent BEFORE initializing MobileAds and preloading ads.
    // Native Ad buffer preload is deferred until Home/Categories feed is loaded to protect Show Rate.
    LaunchedEffect(activity, consentManager) {
        if (activity != null) {
            consentManager.gatherConsentAndInitializeAds(
                activity = activity,
            )
        }
    }

    DisposableEffect(nativeAdManager, activity) {
        onDispose {
            if (activity?.isChangingConfigurations != true) {
                nativeAdManager.clearBuffer()
            }
        }
    }

    LaunchedEffect(viewModel, interstitialAdManager) {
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
                UiEvent.LaunchSpatialLiveWallpaperChooser -> {
                    launchSpatialLiveWallpaperPicker()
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
                    interstitialAdManager.markWallpaperApplied()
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
                            putExtra(Intent.EXTRA_SUBJECT, "${event.title} (${event.partLabel})")
                            putExtra(Intent.EXTRA_TEXT, "${event.title} — ${event.partLabel}")
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                        val chooser = Intent.createChooser(shareIntent, "Share ${event.partLabel} to Friend").apply {
                            if (activity == null) {
                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            }
                        }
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

    val topDestinations = remember {
        listOf(
            TopLevelDestination(HomeRoute, R.string.nav_home, Icons.Rounded.Explore, Icons.Outlined.Explore),
            TopLevelDestination(CategoriesRoute, R.string.nav_categories, Icons.Rounded.GridView, Icons.Outlined.GridView),
            TopLevelDestination(SearchRoute, R.string.nav_search, Icons.Rounded.Search, Icons.Outlined.Search),
            TopLevelDestination(SettingsRoute, R.string.nav_settings, Icons.Rounded.Settings, Icons.Outlined.Settings),
        )
    }

    val isFullScreenRoute = currentDestination?.hasRoute<SplashRoute>() == true ||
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
    }.collectAsStateWithLifecycle(initialValue = viewModel.homeState.value.selectedTab)

    val configuration = LocalConfiguration.current
    val useNavigationRail = configuration.screenWidthDp >= 600 && !isFullScreenRoute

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
                AnimatedVisibility(
                    visible = !isFullScreenRoute && !useNavigationRail,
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
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(ObsidianSurface)
                            .navigationBarsPadding(),
                    ) {
                        NavigationBar(
                            containerColor = ObsidianSurface,
                            tonalElevation = 0.dp,
                            windowInsets = WindowInsets(0, 0, 0, 0),
                        ) {
                            topDestinations.forEach { dest ->
                                val selected = currentDestination?.hasRoute(dest.route::class) == true ||
                                    (dest.route == CategoriesRoute && currentDestination?.hasRoute<AllAnimeSeriesRoute>() == true) ||
                                    (dest.route == SettingsRoute && currentDestination?.hasRoute<FavoritesRoute>() == true)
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

                        if (canRequestAds) {
                            AdaptiveBannerAd(
                                adUnitId = BuildConfig.ADMOB_BANNER_AD_UNIT_ID,
                                topSafeMargin = 24.dp,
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
                                (dest.route == CategoriesRoute && currentDestination?.hasRoute<AllAnimeSeriesRoute>() == true) ||
                                (dest.route == SettingsRoute && currentDestination?.hasRoute<FavoritesRoute>() == true)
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
                                SplashScreen(
                                    isPreloadComplete = isPreloadComplete,
                                    onFinished = {
                                        navController.navigate(HomeRoute) {
                                            popUpTo(SplashRoute) { inclusive = true }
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
                                val doubleWallpapers by viewModel.doubleWallpapers.collectAsStateWithLifecycle()
                                val isDoubleLoading by viewModel.isDoubleWallpapersLoading.collectAsStateWithLifecycle()
                                val matchingWallpapers by viewModel.matchingWallpapers.collectAsStateWithLifecycle()
                                val isMatchingLoading by viewModel.isMatchingWallpapersLoading.collectAsStateWithLifecycle()
                                val spatialWallpapers by viewModel.spatialWallpapers.collectAsStateWithLifecycle()
                                val isSpatialLoading by viewModel.isSpatialWallpapersLoading.collectAsStateWithLifecycle()
                                val isRatingLoading by viewModel.isRatingWallpapersLoading.collectAsStateWithLifecycle()
                                val ratingErrorMessage by viewModel.ratingErrorMessage.collectAsStateWithLifecycle()
                                val homeFeedReady = (homeState.feedStatus as? FeedStatus.Success)
                                    ?.items?.isNotEmpty() == true
                                LaunchedEffect(
                                    canRequestAds,
                                    homeFeedReady,
                                    nativeAdManager,
                                    interstitialAdManager,
                                    rewardedAdManager,
                                ) {
                                    if (canRequestAds && homeFeedReady) {
                                        nativeAdManager.preloadBuffer()
                                        interstitialAdManager.preload(context)
                                        rewardedAdManager.preload(context)
                                    }
                                }
                                HomeScreen(
                                    uiState = homeState,
                                    staticFacets = staticFacets,
                                    favoriteIdsState = favoriteIdsState,
                                    onSearchInputChange = viewModel::onSearchInputChange,
                                    onSubmitSearch = { viewModel.submitSearch() },
                                    onSelectSuggestion = viewModel::selectSearchSuggestion,
                                    onSelectTrendingTopic = viewModel::selectTrendingTopic,
                                    onToggleStaticCategory = viewModel::toggleStaticCategory,
                                    onToggleStaticTag = viewModel::toggleStaticTag,
                                    onClearStaticFilters = viewModel::clearStaticFilters,
                                    onToggleLiveCategory = viewModel::toggleLiveCategory,
                                    onToggleLiveTag = viewModel::toggleLiveTag,
                                    onClearLiveFilters = viewModel::clearLiveFilters,
                                    onSelectTab = viewModel::selectTab,
                                    onSelectHomeTab = viewModel::selectHomeTab,
                                    onSelectPopularSeries = viewModel::selectPopularSeries,
                                    onOpenDrawer = { isSideDrawerOpen = true },
                                    onRefresh = viewModel::refreshFeed,
                                    onLoadMore = viewModel::loadMore,
                                    onOpenDetail = { index ->
                                        val items = (homeState.feedStatus as? FeedStatus.Success)?.items.orEmpty()
                                        val clicked = items.getOrNull(index)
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
                                    },
                                    onOpenFeaturedWallpaper = { wallpaper ->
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
                                    },
                                    onToggleFavorite = viewModel::toggleFavorite,
                                    doubleWallpapers = doubleWallpapers,
                                    isDoubleLoading = isDoubleLoading,
                                    onSelectDoubleFilterMode = viewModel::selectDoubleFilterMode,
                                    onOpenDoubleDetail = { item ->
                                        viewModel.selectDoubleWallpaper(item)
                                        navController.navigate(DoubleDetailRoute(doubleId = item.id))
                                    },
                                    matchingWallpapers = matchingWallpapers,
                                    isMatchingLoading = isMatchingLoading,
                                    onSelectMatchingFilterTab = viewModel::selectMatchingFilterTab,
                                    onOpenMatchingDetail = { item ->
                                        viewModel.selectMatchingWallpaper(item)
                                        navController.navigate(MatchingDetailRoute(matchingId = item.id))
                                    },
                                    spatialWallpapers = spatialWallpapers,
                                    isSpatialLoading = isSpatialLoading,
                                    onOpenSpatialDetail = { item ->
                                        viewModel.selectSpatialWallpaper(item)
                                        navController.navigate(SpatialDetailRoute(spatialId = item.id))
                                    },
                                    isRatingLoading = isRatingLoading,
                                    ratingErrorMessage = ratingErrorMessage,
                                    onOpenRatingWallpaper = { clickedIndex, _ ->
                                        navController.navigate(
                                            DetailRoute(
                                                startIndex = clickedIndex,
                                                feedSource = DetailRoute.FEED_RATING,
                                            ),
                                        )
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
                                        viewModel.openWallpaperInSeriesDetail(clickedLive)
                                        navController.navigate(
                                            DetailRoute(
                                                startIndex = 0,
                                                feedSource = DetailRoute.FEED_SERIES,
                                            ),
                                        )
                                    },
                                    onViewAllLive = {
                                        viewModel.selectHomeTab(HomeTab.LIVE)
                                        navigateTopLevel(HomeRoute, forceScrollToTop = true)
                                    },
                                    onOpenSeriesWallpaper = { clickedWallpaper ->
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
                                    onOpenMatchingDetail = { item ->
                                        viewModel.selectMatchingWallpaper(item)
                                        navController.navigate(MatchingDetailRoute(matchingId = item.id))
                                    },
                                    onViewAllMatching = {
                                        viewModel.selectHomeTab(HomeTab.MATCHING)
                                        navigateTopLevel(HomeRoute, forceScrollToTop = true)
                                    },
                                    onSelectPopularChip = { query, isTag ->
                                        viewModel.searchFromCollectionChip(query = query, isTag = isTag)
                                        navigateTopLevel(HomeRoute, forceScrollToTop = true)
                                    },
                                    onOpenMoreWallpaper = { clickedWallpaper ->
                                        viewModel.openWallpaperInSeriesDetail(clickedWallpaper)
                                        navController.navigate(
                                            DetailRoute(
                                                startIndex = 0,
                                                feedSource = DetailRoute.FEED_SERIES,
                                            ),
                                        )
                                    },
                                    onToggleFavorite = viewModel::toggleFavorite,
                                    scrollToTopTick = categoriesScrollTopTick,
                                )
                            }

                            composable<AllAnimeSeriesRoute> {
                                val staticFacets by viewModel.staticCatalogFacets.collectAsStateWithLifecycle()
                                val categoryFilterText by viewModel.categoryFilterText.collectAsStateWithLifecycle()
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
                                SearchScreen(
                                    liveFacets = liveFacets,
                                    staticFacets = staticFacets,
                                    verifiedStaticTags = verifiedStaticTags,
                                    trendingBanners = trendingBanners,
                                    categoryCovers = searchCategoryCovers,
                                    onComputeSuggestions = viewModel::getUnifiedSearchSuggestions,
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
                                    onOpenDetail = { index, feedSource ->
                                        navController.navigate(
                                            DetailRoute(
                                                startIndex = index,
                                                feedSource = feedSource,
                                            ),
                                        )
                                    },
                                    onOpenWallpaper = { wallpaper, filteredIndex, feedSource ->
                                        when {
                                            wallpaper.id.startsWith("spatial_") -> {
                                                val rawId = wallpaper.id.removePrefix("spatial_")
                                                val spatialItem = viewModel.resolveSpatialWallpaper(rawId)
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
                                            }
                                            wallpaper.id.startsWith("matching_") -> {
                                                val rawMatchingId = wallpaper.id
                                                    .removePrefix("matching_")
                                                    .substringBeforeLast("_p")
                                                val matchingItem = viewModel.resolveMatchingWallpaper(rawMatchingId)
                                                if (matchingItem != null) {
                                                    viewModel.selectMatchingWallpaper(matchingItem)
                                                    navController.navigate(MatchingDetailRoute(matchingId = matchingItem.id))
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
                                            wallpaper.id.startsWith("double_") ||
                                                wallpaper.id.startsWith("dbl_") ||
                                                wallpaper.category.equals("Double", ignoreCase = true) -> {
                                                val doubleItem = viewModel.resolveDoubleWallpaper(wallpaper.id)
                                                if (doubleItem != null) {
                                                    viewModel.selectDoubleWallpaper(doubleItem)
                                                    navController.navigate(DoubleDetailRoute(doubleId = doubleItem.id))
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
                                            else -> {
                                                navController.navigate(
                                                    DetailRoute(
                                                        startIndex = filteredIndex,
                                                        feedSource = feedSource,
                                                    ),
                                                )
                                            }
                                        }
                                    },
                                    onToggleFavorite = viewModel::toggleFavorite,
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
                                    showPrivacyOptionsButton = isPrivacyOptionsRequired,
                                    onOpenPrivacyOptions = {
                                        activity?.let { act ->
                                            consentManager.showPrivacyOptionsForm(act) { formError ->
                                                if (formError != null) {
                                                    coroutineScope.launch {
                                                        snackbarHostState.showSnackbar(
                                                            message = context.getString(R.string.settings_ad_privacy_error),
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
                                        interstitialAdManager.onDetailBackClicked(activity) {
                                            navController.popBackStack()
                                        }
                                    },
                                    onSetStaticWallpaper = { wp, target, scaleMode ->
                                        viewModel.setStaticWallpaper(
                                            wallpaper = wp,
                                            target = target,
                                            scaleMode = scaleMode,
                                        )
                                    },
                                    onOpenSetupWallpaper = { wp ->
                                        viewModel.selectWallpaperForSetup(wp)
                                        navController.navigate(SetupWallpaperRoute(wallpaperId = wp.id))
                                    },
                                    onSetLiveWallpaper = viewModel::applyLiveWallpaper,
                                    onToggleFavorite = viewModel::toggleFavorite,
                                    onDismissAppliedSuccess = viewModel::dismissAppliedSuccess,
                                    onDetailImageViewed = { wallpaperId ->
                                        interstitialAdManager.onDetailImageViewed(wallpaperId)
                                    },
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
                                    onBack = { navController.popBackStack() },
                                    onApplyWallpaper = { wp, target, filter, brightness ->
                                        viewModel.setStaticWallpaper(
                                            wallpaper = wp,
                                            target = target,
                                            filter = filter,
                                            brightness = brightness,
                                        )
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
                                    onBack = { navController.popBackStack() },
                                    onRequestUnlock = { onUnlocked ->
                                        rewardedAdManager.show(
                                            activity = activity,
                                            onRewardEarned = onUnlocked,
                                            onFallback = onUnlocked,
                                            onDismissedWithoutReward = {
                                                coroutineScope.launch {
                                                    snackbarHostState.currentSnackbarData?.dismiss()
                                                    snackbarHostState.showSnackbar(
                                                        message = "Watch the short ad to unlock this Double Wallpaper.",
                                                        duration = SnackbarDuration.Short,
                                                    )
                                                }
                                            },
                                        )
                                    },
                                    onApplyDoubleWallpaper = viewModel::applyDoubleWallpaper,
                                    onDismissAppliedSuccess = viewModel::dismissAppliedSuccess,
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
                                val resolvedMatching = remember(route.matchingId, selectedMatching, matchingList) {
                                    selectedMatching?.takeIf { it.id == route.matchingId }
                                        ?: matchingList.firstOrNull { it.id == route.matchingId }
                                        ?: viewModel.resolveMatchingWallpaper(route.matchingId)
                                }

                                MatchingDetailScreen(
                                    item = resolvedMatching,
                                    isProcessing = actionState.isProcessingAction,
                                    processingLabel = actionState.processingLabel,
                                    onBack = { navController.popBackStack() },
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
                                            )
                                        }
                                    },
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
                                val resolvedSpatial = remember(route.spatialId, selectedSpatial, spatialList) {
                                    selectedSpatial?.takeIf { it.id == route.spatialId }
                                        ?: spatialList.firstOrNull { it.id == route.spatialId }
                                        ?: viewModel.resolveSpatialWallpaper(route.spatialId)
                                }

                                SpatialDetailScreen(
                                    item = resolvedSpatial,
                                    isProcessing = actionState.isProcessingAction,
                                    processingLabel = actionState.processingLabel,
                                    onBack = { navController.popBackStack() },
                                    onApply3DWallpaper = viewModel::applySpatial3DWallpaper,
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
                                            )
                                        }
                                    },
                                )
                            }
                        }
                    }
                    if (!isFullScreenRoute && useNavigationRail && canRequestAds) {
                        AdaptiveBannerAd(
                            adUnitId = BuildConfig.ADMOB_BANNER_AD_UNIT_ID,
                            topSafeMargin = 24.dp,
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

