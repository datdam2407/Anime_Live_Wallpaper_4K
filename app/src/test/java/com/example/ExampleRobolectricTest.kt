package com.example

import android.app.WallpaperInfo
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.service.wallpaper.WallpaperService
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.SettingsDataStore
import com.example.domain.model.AnimeCatalog
import com.example.service.AnimeLiveWallpaperService
import com.example.service.SpatialLiveWallpaperAlternateService
import com.example.service.SpatialLiveWallpaperService
import com.example.util.BitmapCropper
import com.example.util.LiveDownloadState
import com.example.util.LiveWallpaperApplyReceipt
import com.example.util.LiveWallpaperHelper
import com.example.util.MediaDownloadManager
import com.kuroanimelivewallpapers.app.R
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowWallpaperManager
import org.robolectric.util.ReflectionHelpers

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

    @Test
    fun `read app name string from context`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val appName = context.getString(R.string.app_name)
        assertEquals("Kuro: Anime Live Wallpaper 4K", appName)
        assertEquals("damtiendat24072000@gmail.com", context.getString(R.string.support_contact_email))
    }

    @Test
    fun `catalog contains all 200 curated anime series`() {
        assertEquals(200, AnimeCatalog.allTwoHundred.size)
        assertEquals(200, AnimeCatalog.allTwoHundred.map { it.id }.distinct().size)
        assertEquals(200, AnimeCatalog.allTwoHundred.map { it.title }.distinct().size)
    }

    @Test
    fun `computeVisibleCropHint and buildFitOriginalBitmap preserve native resolution without blur`() {
        // 4K 9:16 artwork on a 9:20 phone (1080x2400): crop stays at full 3840px height (1728x3840)
        val cropHint = BitmapCropper.computeVisibleCropHint(
            srcWidth = 2160,
            srcHeight = 3840,
            screenWidth = 1080,
            screenHeight = 2400,
        )
        assertEquals(1728, cropHint.width())
        assertEquals(3840, cropHint.height())
        assertEquals(216, cropHint.left)
        assertEquals(0, cropHint.top)

        // Fit Original preserves full 9:16 artwork on an exact 9:20 native canvas (width >= 1080)
        val portrait2k = Bitmap.createBitmap(1440, 2560, Bitmap.Config.ARGB_8888)
        val fitted = BitmapCropper.buildFitOriginalBitmap(portrait2k, 1080, 2400)
        assertEquals(1440, fitted.width)
        assertEquals(3200, fitted.height)
        assertFalse(portrait2k.isRecycled)
    }

    @Test
    fun `live mp4 download alternates A and B files with progress and deletes previous slot`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val fakeMp4Bytes = ByteArray(24 * 1024) { (it % 127).toByte() }
        val mockClient = OkHttpClient.Builder()
            .addInterceptor { chain ->
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(fakeMp4Bytes.toResponseBody("video/mp4".toMediaType()))
                    .build()
            }
            .build()

        val manager = MediaDownloadManager(context, mockClient)

        val firstStates = manager.downloadLiveWallpaper("https://example.com/video1.mp4").toList()
        val firstSuccess = firstStates.filterIsInstance<LiveDownloadState.Success>().single()
        val firstProgressValues = firstStates.filterIsInstance<LiveDownloadState.Downloading>().map { it.progress }
        assertTrue(firstProgressValues.contains(0))
        assertTrue(firstProgressValues.contains(100))
        assertEquals(MediaDownloadManager.FILE_SLOT_B, firstSuccess.file.name)
        assertTrue(firstSuccess.file.exists())
        assertEquals(firstSuccess.file.name, MediaDownloadManager.getActiveLiveVideoFile(context).name)

        // Second download must switch to slot A and delete slot B so ExoPlayer never reads a truncated file
        val secondStates = manager.downloadLiveWallpaper("https://example.com/video2.mp4").toList()
        val secondSuccess = secondStates.filterIsInstance<LiveDownloadState.Success>().single()
        assertEquals(MediaDownloadManager.FILE_SLOT_A, secondSuccess.file.name)
        assertTrue(secondSuccess.file.exists())
        assertFalse(firstSuccess.file.exists())
        assertEquals(secondSuccess.file.name, MediaDownloadManager.getActiveLiveVideoFile(context).name)
    }

    @Test
    fun `live wallpaper apply receipt confirms OEM RESULT_CANCELED and chooser fallback while rejecting stale receipts`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        LiveWallpaperApplyReceipt.clear(context)
        val spatialPrimary = android.content.ComponentName(context, SpatialLiveWallpaperService::class.java)
        val spatialAlt = android.content.ComponentName(context, SpatialLiveWallpaperAlternateService::class.java)
        val livePrimary = android.content.ComponentName(context, AnimeLiveWallpaperService::class.java)

        try {
            val launchTimeMs = 10_000L

            // Stale receipt before pickerLaunchTimeMs must NOT confirm cancel
            LiveWallpaperApplyReceipt.recordNonPreviewEngineActive(
                context = context,
                serviceClassName = spatialPrimary.className,
                timestampMs = launchTimeMs - 500L,
            )
            assertFalse(
                LiveWallpaperHelper.wasLiveWallpaperApplied(
                    context = context,
                    resultCode = android.app.Activity.RESULT_CANCELED,
                    expectedComponent = spatialPrimary,
                    wasAlreadyActiveBeforeLaunch = true,
                    pickerLaunchTimeMs = launchTimeMs,
                ),
            )

            // Fresh non-preview receipt >= pickerLaunchTimeMs confirms OEM RESULT_CANCELED even when already active
            LiveWallpaperApplyReceipt.recordNonPreviewEngineActive(
                context = context,
                serviceClassName = spatialPrimary.className,
                timestampMs = launchTimeMs + 150L,
            )
            assertTrue(
                LiveWallpaperHelper.wasLiveWallpaperApplied(
                    context = context,
                    resultCode = android.app.Activity.RESULT_CANCELED,
                    expectedComponent = spatialPrimary,
                    wasAlreadyActiveBeforeLaunch = true,
                    pickerLaunchTimeMs = launchTimeMs,
                ),
            )
            // Strict per-service receipt isolation: spatialAlt MUST NOT be falsely confirmed by spatialPrimary receipt
            assertFalse(
                LiveWallpaperHelper.wasLiveWallpaperApplied(
                    context = context,
                    resultCode = android.app.Activity.RESULT_CANCELED,
                    expectedComponent = spatialAlt,
                    wasAlreadyActiveBeforeLaunch = true,
                    pickerLaunchTimeMs = launchTimeMs,
                ),
            )

            // Chooser fallback accepts receipt from any KURO service >= chooser launch timestamp
            val chooserLaunchMs = 20_000L
            assertFalse(
                LiveWallpaperHelper.wasLiveWallpaperApplied(
                    context = context,
                    resultCode = android.app.Activity.RESULT_CANCELED,
                    expectedComponent = livePrimary,
                    wasAlreadyActiveBeforeLaunch = true,
                    pickerLaunchTimeMs = chooserLaunchMs,
                    usedChooserFallback = true,
                ),
            )
            LiveWallpaperApplyReceipt.recordNonPreviewEngineActive(
                context = context,
                serviceClassName = livePrimary.className,
                timestampMs = chooserLaunchMs + 50L,
            )
            assertTrue(
                LiveWallpaperHelper.wasLiveWallpaperApplied(
                    context = context,
                    resultCode = android.app.Activity.RESULT_CANCELED,
                    expectedComponent = spatialAlt,
                    wasAlreadyActiveBeforeLaunch = true,
                    pickerLaunchTimeMs = chooserLaunchMs,
                    usedChooserFallback = true,
                ),
            )
        } finally {
            LiveWallpaperApplyReceipt.clear(context)
        }
    }

    @Test
    fun `getNextSpatialLiveWallpaperComponent alternates between primary and alternate spatial services`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val primary = android.content.ComponentName(context, SpatialLiveWallpaperService::class.java)
        val alternate = android.content.ComponentName(context, SpatialLiveWallpaperAlternateService::class.java)
        assertTrue(LiveWallpaperHelper.isSpatialServiceComponent(primary))
        assertTrue(LiveWallpaperHelper.isSpatialServiceComponent(alternate))
        assertFalse(
            LiveWallpaperHelper.isSpatialServiceComponent(
                android.content.ComponentName(context, AnimeLiveWallpaperService::class.java),
            ),
        )

        ReflectionHelpers.setStaticField(ShadowWallpaperManager::class.java, "wallpaperInfo", null)
        try {
            assertEquals(primary.className, LiveWallpaperHelper.getNextSpatialLiveWallpaperComponent(context).className)

            val primaryResolveInfo = context.packageManager.queryIntentServices(
                Intent(WallpaperService.SERVICE_INTERFACE),
                PackageManager.GET_META_DATA,
            ).first { it.serviceInfo.name == primary.className }
            ReflectionHelpers.setStaticField(
                ShadowWallpaperManager::class.java,
                "wallpaperInfo",
                WallpaperInfo(context, primaryResolveInfo),
            )
            assertEquals(alternate.className, LiveWallpaperHelper.getNextSpatialLiveWallpaperComponent(context).className)

            val altResolveInfo = context.packageManager.queryIntentServices(
                Intent(WallpaperService.SERVICE_INTERFACE),
                PackageManager.GET_META_DATA,
            ).first { it.serviceInfo.name == alternate.className }
            ReflectionHelpers.setStaticField(
                ShadowWallpaperManager::class.java,
                "wallpaperInfo",
                WallpaperInfo(context, altResolveInfo),
            )
            assertEquals(primary.className, LiveWallpaperHelper.getNextSpatialLiveWallpaperComponent(context).className)
        } finally {
            ReflectionHelpers.setStaticField(ShadowWallpaperManager::class.java, "wallpaperInfo", null)
        }
    }

    @Test
    fun `live wallpaper helper detects when anime service is already active`() {
        ReflectionHelpers.setStaticField(ShadowWallpaperManager::class.java, "wallpaperInfo", null)
        val context = ApplicationProvider.getApplicationContext<Context>()

        // Initially no live wallpaper set
        assertFalse(LiveWallpaperHelper.isAnimeLiveWallpaperActive(context))

        val resolveInfo = context.packageManager.queryIntentServices(
            Intent(WallpaperService.SERVICE_INTERFACE),
            PackageManager.GET_META_DATA,
        ).first { it.serviceInfo.name == AnimeLiveWallpaperService::class.java.name }

        val wallpaperInfo = WallpaperInfo(context, resolveInfo)
        ReflectionHelpers.setStaticField(ShadowWallpaperManager::class.java, "wallpaperInfo", wallpaperInfo)

        assertTrue(LiveWallpaperHelper.isAnimeLiveWallpaperActive(context))

        assertTrue(
            LiveWallpaperHelper.matchesComponent(
                infoPackage = context.packageName,
                infoService = AnimeLiveWallpaperService::class.java.name,
                expectedPackage = context.packageName,
                expectedService = AnimeLiveWallpaperService::class.java.name,
            ),
        )
        assertFalse(
            LiveWallpaperHelper.matchesComponent(
                infoPackage = "com.other.wallpaper",
                infoService = "com.other.wallpaper.OtherService",
                expectedPackage = context.packageName,
                expectedService = AnimeLiveWallpaperService::class.java.name,
            ),
        )
        ReflectionHelpers.setStaticField(ShadowWallpaperManager::class.java, "wallpaperInfo", null)
    }

    @Test
    fun `settings datastore updates active live timestamp on every wallpaper swap`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val store = SettingsDataStore(context)

        store.setActiveLiveWallpaper("/data/user/0/app/files/wallpaper_b.mp4", "Luffy")
        val first = store.settingsFlow.first()
        assertEquals("/data/user/0/app/files/wallpaper_b.mp4", first.activeLiveWallpaperPath)
        assertEquals("Luffy", first.activeLiveWallpaperTitle)
        assertTrue(first.activeLiveUpdatedAt > 0L)

        store.setActiveLiveWallpaper("/data/user/0/app/files/wallpaper_a.mp4", "Zoro")
        val second = store.settingsFlow.first()
        assertEquals("/data/user/0/app/files/wallpaper_a.mp4", second.activeLiveWallpaperPath)
        assertEquals("Zoro", second.activeLiveWallpaperTitle)
        assertTrue(second.activeLiveUpdatedAt >= first.activeLiveUpdatedAt)
    }

    @Test
    fun `getNextLiveWallpaperComponent alternates between primary and secondary services`() {
        ReflectionHelpers.setStaticField(ShadowWallpaperManager::class.java, "wallpaperInfo", null)
        val context = ApplicationProvider.getApplicationContext<Context>()
        val primary = android.content.ComponentName(context, AnimeLiveWallpaperService::class.java)
        val alternate = android.content.ComponentName(
            context,
            com.example.service.AnimeLiveWallpaperAlternateService::class.java,
        )

        // Initially no live wallpaper set -> primary
        assertEquals(primary, LiveWallpaperHelper.getNextLiveWallpaperComponent(context))

        // When primary is active -> must switch to alternate so system destination popup shows again
        assertEquals(
            alternate,
            LiveWallpaperHelper.chooseAlternateComponent(
                homeServiceName = primary.className,
                lockServiceName = primary.className,
                primaryComponent = primary,
                alternateComponent = alternate,
            ),
        )

        // When alternate is active -> must switch back to primary
        assertEquals(
            primary,
            LiveWallpaperHelper.chooseAlternateComponent(
                homeServiceName = alternate.className,
                lockServiceName = alternate.className,
                primaryComponent = primary,
                alternateComponent = alternate,
            ),
        )

        // Live ShadowWallpaperManager check when primary is active
        val resolveInfo = context.packageManager.queryIntentServices(
            Intent(WallpaperService.SERVICE_INTERFACE),
            PackageManager.GET_META_DATA,
        ).first { it.serviceInfo.name == AnimeLiveWallpaperService::class.java.name }
        val wallpaperInfo = WallpaperInfo(context, resolveInfo)
        ReflectionHelpers.setStaticField(ShadowWallpaperManager::class.java, "wallpaperInfo", wallpaperInfo)

        assertEquals(alternate, LiveWallpaperHelper.getNextLiveWallpaperComponent(context))
        assertTrue(LiveWallpaperHelper.isAnimeLiveWallpaperActive(context))
        ReflectionHelpers.setStaticField(ShadowWallpaperManager::class.java, "wallpaperInfo", null)
    }

    @Test
    fun `wasLiveWallpaperApplied returns false on cancel and true on confirmation`() {
        ReflectionHelpers.setStaticField(ShadowWallpaperManager::class.java, "wallpaperInfo", null)
        val context = ApplicationProvider.getApplicationContext<Context>()
        val alternate = android.content.ComponentName(
            context,
            com.example.service.AnimeLiveWallpaperAlternateService::class.java,
        )

        // Canceled without switching active wallpaper -> false (no success notification)
        assertFalse(
            LiveWallpaperHelper.wasLiveWallpaperApplied(
                context = context,
                resultCode = android.app.Activity.RESULT_CANCELED,
                expectedComponent = alternate,
            ),
        )

        // Confirmed with RESULT_OK -> true
        assertTrue(
            LiveWallpaperHelper.wasLiveWallpaperApplied(
                context = context,
                resultCode = android.app.Activity.RESULT_OK,
                expectedComponent = alternate,
            ),
        )

        // Even if an OEM returns RESULT_CANCELED, if expectedComponent actually became active -> true
        val resolveInfo = context.packageManager.queryIntentServices(
            Intent(WallpaperService.SERVICE_INTERFACE),
            PackageManager.GET_META_DATA,
        ).first { it.serviceInfo.name == alternate.className }
        val wallpaperInfo = WallpaperInfo(context, resolveInfo)
        ReflectionHelpers.setStaticField(ShadowWallpaperManager::class.java, "wallpaperInfo", wallpaperInfo)

        assertTrue(
            LiveWallpaperHelper.wasLiveWallpaperApplied(
                context = context,
                resultCode = android.app.Activity.RESULT_CANCELED,
                expectedComponent = alternate,
            ),
        )
        ReflectionHelpers.setStaticField(ShadowWallpaperManager::class.java, "wallpaperInfo", null)
    }

    @Test
    fun `trending topics include 10 curated anime with exact wallhaven query presets`() {
        assertEquals(10, AnimeCatalog.trendingTopics.size)

        val jojo = AnimeCatalog.findTrendingTopic("JoJo's Bizarre Adventure")
        assertEquals("JoJo's Bizarre Adventure", jojo?.query)
        assertEquals(3, jojo?.initialPage)

        val reZero = AnimeCatalog.findTrendingTopic("Re:Zero − Starting Life in Another World")
        assertEquals("Re:Zero", reZero?.query)
        assertEquals(2, reZero?.initialPage)

        val apothecary = AnimeCatalog.findTrendingTopic("The Apothecary Diaries")
        assertEquals("The Apothecary", apothecary?.query)
        assertEquals(2, apothecary?.initialPage)

        val jjk = AnimeCatalog.findTrendingTopic("Jujutsu Kaisen")
        assertEquals("110", jjk?.categories)
        assertEquals("100", jjk?.purity)
        assertEquals("relevance", jjk?.sorting)
        assertEquals("desc", jjk?.order)

        val daemons = AnimeCatalog.findTrendingTopic("Daemons of the Shadow Realm (Yomi no Tsugai)")
        assertEquals("Daemons of the Shadow Realm (Yomi no Tsugai)", daemons?.query)
        assertEquals("110", daemons?.categories)
    }

    @Test
    fun `explore categories expose exact 12 domains in order with valid wallhaven category presets`() {
        val expectedTitles = listOf(
            "Anime",
            "Games",
            "City",
            "Cars",
            "Nature",
            "TV & Movies",
            "Cute",
            "Sci-Fi",
            "Abstract",
            "Animals",
            "Comics",
            "Lifestyle",
        )
        assertEquals(expectedTitles, AnimeCatalog.exploreCategories.map { it.title })

        assertEquals("010", AnimeCatalog.findTrendingTopic("Anime")?.categories)
        assertEquals("100", AnimeCatalog.findTrendingTopic("Cars")?.categories)
        assertEquals("100", AnimeCatalog.findTrendingTopic("Nature")?.categories)
        assertEquals("101", AnimeCatalog.findTrendingTopic("TV & Movies")?.categories)
        assertEquals("110", AnimeCatalog.findTrendingTopic("Sci-Fi")?.categories)
    }

    @Test
    fun `wasLiveWallpaperApplied with wasAlreadyActiveBeforeLaunch true returns false on cancel`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val spatialComponent = LiveWallpaperHelper.getSpatialLiveWallpaperComponent(context)
        val resolveInfo = context.packageManager.queryIntentServices(
            Intent(WallpaperService.SERVICE_INTERFACE),
            PackageManager.GET_META_DATA,
        ).first { it.serviceInfo.name == spatialComponent.className }
        val wallpaperInfo = WallpaperInfo(context, resolveInfo)
        ReflectionHelpers.setStaticField(ShadowWallpaperManager::class.java, "wallpaperInfo", wallpaperInfo)

        try {
            // Component is already active before launching the picker; pressing Cancel MUST return false
            assertTrue(LiveWallpaperHelper.isComponentCurrentlyActive(context, spatialComponent))
            assertFalse(
                LiveWallpaperHelper.wasLiveWallpaperApplied(
                    context = context,
                    resultCode = android.app.Activity.RESULT_CANCELED,
                    expectedComponent = spatialComponent,
                    wasAlreadyActiveBeforeLaunch = true,
                ),
            )

            // Confirming in the picker (RESULT_OK) returns true even when wasAlreadyActiveBeforeLaunch = true
            assertTrue(
                LiveWallpaperHelper.wasLiveWallpaperApplied(
                    context = context,
                    resultCode = android.app.Activity.RESULT_OK,
                    expectedComponent = spatialComponent,
                    wasAlreadyActiveBeforeLaunch = true,
                ),
            )
        } finally {
            ReflectionHelpers.setStaticField(ShadowWallpaperManager::class.java, "wallpaperInfo", null)
        }
    }

    @Test
    fun `SpatialWallpaperStorage stage rollback preserves active files and stage commit updates atomically`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val activeImg = com.example.spatial.SpatialWallpaperStorage.getActiveImageFile(context)
        val activeDepth = com.example.spatial.SpatialWallpaperStorage.getActiveDepthFile(context)
        val stagedImg = com.example.spatial.SpatialWallpaperStorage.getStagedImageFile(context)
        val stagedDepth = com.example.spatial.SpatialWallpaperStorage.getStagedDepthFile(context)

        try {
            activeImg.writeText("active_color_v1")
            activeDepth.writeText("active_depth_v1")

            // 1. Stage new files then rollback -> active files remain untouched and staged files are removed
            stagedImg.writeText("staged_color_v2")
            stagedDepth.writeText("staged_depth_v2")
            assertTrue(com.example.spatial.SpatialWallpaperStorage.hasStagedPreview(context))

            com.example.spatial.SpatialWallpaperStorage.rollbackStaged(context)
            assertFalse(com.example.spatial.SpatialWallpaperStorage.hasStagedPreview(context))
            assertFalse(stagedImg.exists())
            assertFalse(stagedDepth.exists())
            assertEquals("active_color_v1", activeImg.readText())
            assertEquals("active_depth_v1", activeDepth.readText())

            // 2. Stage new files then commit -> active files are atomically updated and staged files are cleaned up
            stagedImg.writeText("staged_color_v3")
            stagedDepth.writeText("staged_depth_v3")
            assertTrue(com.example.spatial.SpatialWallpaperStorage.commitStagedToActive(context))
            assertFalse(com.example.spatial.SpatialWallpaperStorage.hasStagedPreview(context))
            assertFalse(stagedImg.exists())
            assertFalse(stagedDepth.exists())
            assertEquals("staged_color_v3", activeImg.readText())
            assertEquals("staged_depth_v3", activeDepth.readText())
        } finally {
            activeImg.delete()
            activeDepth.delete()
            stagedImg.delete()
            stagedDepth.delete()
        }
    }

    @Test
    fun `LiveWallpaperDownloader clearDownloadedVideos protects both slotA and slotB in keepFilePaths`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val rootDir = java.io.File(context.filesDir, "clear_dual_slots_test").apply {
            deleteRecursively()
            mkdirs()
        }
        val downloader = com.example.data.local.LiveWallpaperDownloader(
            storageRootDir = rootDir,
            downloadClient = OkHttpClient(),
        )
        val liveDir = rootDir

        try {
            val slotA = java.io.File(liveDir, "home_slot_a.mp4").apply { writeBytes(ByteArray(1024) { 1 }) }
            val slotACompat = java.io.File(liveDir, "home_slot_a_compat.mp4").apply { writeBytes(ByteArray(512) { 2 }) }
            val slotAPoster = java.io.File(liveDir, "home_slot_a_poster.jpg").apply { writeBytes(ByteArray(256) { 3 }) }

            val slotB = java.io.File(liveDir, "lock_slot_b.mp4").apply { writeBytes(ByteArray(1024) { 4 }) }
            val slotBCompat = java.io.File(liveDir, "lock_slot_b_compat.mp4").apply { writeBytes(ByteArray(512) { 5 }) }
            val slotBPoster = java.io.File(liveDir, "lock_slot_b_poster.jpg").apply { writeBytes(ByteArray(256) { 6 }) }

            val unusedVideo = java.io.File(liveDir, "old_unused_c.mp4").apply { writeBytes(ByteArray(1024) { 7 }) }
            val unusedPoster = java.io.File(liveDir, "old_unused_c_poster.jpg").apply { writeBytes(ByteArray(256) { 8 }) }

            val deletedCount = downloader.clearDownloadedVideos(
                keepFilePaths = setOf(slotA.absolutePath, slotB.absolutePath),
            )

            assertEquals(1, deletedCount)
            assertTrue(slotA.exists())
            assertTrue(slotACompat.exists())
            assertTrue(slotAPoster.exists())
            assertTrue(slotB.exists())
            assertTrue(slotBCompat.exists())
            assertTrue(slotBPoster.exists())
            assertFalse(unusedVideo.exists())
            assertFalse(unusedPoster.exists())
        } finally {
            rootDir.deleteRecursively()
        }
    }

    @Test
    fun `MediaDownloadManager infers webp extension and image webp MIME type for gallery and share cache`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val fakeWebpBytes = "RIFF\u0010\u0000\u0000\u0000WEBPVP8 ".toByteArray()
        val mockClient = OkHttpClient.Builder()
            .addInterceptor { chain ->
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .header("Content-Type", "image/webp")
                    .body(fakeWebpBytes.toResponseBody("image/webp".toMediaType()))
                    .build()
            }
            .build()

        val manager = MediaDownloadManager(context, mockClient)

        // 1. Verify downloadImageToShareCache preserves .webp extension even with query params
        val shareResult = manager.downloadImageToShareCache(
            imageUrl = "https://cdn.example.com/matching/pair_01.webp?v=2",
            filePrefix = "matching_test",
        )
        assertTrue(shareResult.isSuccess)
        val shareFile = shareResult.getOrThrow()
        assertTrue(shareFile.exists())
        assertEquals("webp", shareFile.extension)
        shareFile.delete()

        // 2. Verify saveToGallery inserts MediaStore entry with .webp extension and image/webp MIME type
        val webpWallpaper = com.example.domain.model.AppWallpaper(
            id = "webp_art_01",
            title = "Frieren WebP",
            animeSeries = "Frieren",
            imageUrl = "https://cdn.example.com/wallpapers/frieren_4k.webp?cache=1",
            thumbnailUrl = "https://cdn.example.com/wallpapers/frieren_thumb.webp",
            isLive = false,
        )
        val galleryResult = manager.saveToGallery(webpWallpaper)
        assertTrue(galleryResult.isSuccess)
        val savedUri = galleryResult.getOrThrow()

        context.contentResolver.query(
            savedUri,
            arrayOf(
                android.provider.MediaStore.MediaColumns.DISPLAY_NAME,
                android.provider.MediaStore.MediaColumns.MIME_TYPE,
            ),
            null,
            null,
            null,
        )?.use { cursor ->
            assertTrue(cursor.moveToFirst())
            val displayName = cursor.getString(0)
            val mimeType = cursor.getString(1)
            assertTrue("Expected DISPLAY_NAME ending with .webp but was $displayName", displayName.endsWith(".webp"))
            assertEquals("image/webp", mimeType)
        }
    }

    @Test
    fun `settings datastore recent searches dedupes caps at 6 and supports clear plus restore`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val store = SettingsDataStore(context)
        store.clearRecentSearches()

        listOf("Gojo", "AMOLED", "Cyberpunk", "Solo Leveling", "Minimal", "Frieren", "Naruto").forEach {
            store.addRecentSearch(it)
        }
        val afterSeven = store.settingsFlow.first().recentSearches
        assertEquals(6, afterSeven.size)
        assertEquals(listOf("Naruto", "Frieren", "Minimal", "Solo Leveling", "Cyberpunk", "AMOLED"), afterSeven)

        // Adding an existing item case-insensitively promotes it to front without duplicating
        store.addRecentSearch("amoled")
        val promoted = store.settingsFlow.first().recentSearches
        assertEquals(6, promoted.size)
        assertEquals("amoled", promoted.first())
        assertEquals(1, promoted.count { it.equals("amoled", ignoreCase = true) })

        // Remove one item
        store.removeRecentSearch("Minimal")
        val afterRemove = store.settingsFlow.first().recentSearches
        assertEquals(5, afterRemove.size)
        assertFalse(afterRemove.contains("Minimal"))

        // Clear and Undo restore
        val backup = afterRemove.toList()
        store.clearRecentSearches()
        assertTrue(store.settingsFlow.first().recentSearches.isEmpty())

        store.restoreRecentSearches(backup)
        assertEquals(backup, store.settingsFlow.first().recentSearches)
    }

    @Test
    fun `search popular tags filter removes series fragments and keeps style tags`() {
        val facets = com.example.domain.model.StaticCatalogFacets(
            popularSeries = listOf(
                com.example.domain.model.PopularSeriesItem("sololeveling", "Solo Leveling", "", 120),
                com.example.domain.model.PopularSeriesItem("blackclover", "Black Clover", "", 85),
            ),
            popularTags = listOf(
                com.example.domain.model.PopularTagItem("solo", 90),
                com.example.domain.model.PopularTagItem("leveling", 88),
                com.example.domain.model.PopularTagItem("clover", 60),
                com.example.domain.model.PopularTagItem("amoled", 150),
                com.example.domain.model.PopularTagItem("cyberpunk", 110),
                com.example.domain.model.PopularTagItem("minimal", 75),
            ),
        )
        val filtered = com.example.ui.screens.filterSearchPopularTags(
            staticFacets = facets,
            liveFacets = com.example.domain.model.LiveCatalogFacets(),
            verifiedStaticTags = emptyList(),
        )
        val tagNames = filtered.map { it.tag.lowercase() }
        assertTrue(tagNames.containsAll(listOf("amoled", "cyberpunk", "minimal")))
        assertFalse(tagNames.contains("solo"))
        assertFalse(tagNames.contains("leveling"))
        assertFalse(tagNames.contains("clover"))
    }

    @Test
    fun `BitmapCropper tunes decode ceiling by RAM class and retries OOM at 75 percent then 50 percent`() {
        // Low-RAM cap: 2048px
        assertEquals(2048, BitmapCropper.resolveMaxDecodeEdgePx(isLowRamDevice = true, memoryClass = 256, largeMemoryClass = 512))
        assertEquals(2048, BitmapCropper.resolveMaxDecodeEdgePx(isLowRamDevice = false, memoryClass = 192, largeMemoryClass = 512))
        // Mid-range cap: 2560px
        assertEquals(2560, BitmapCropper.resolveMaxDecodeEdgePx(isLowRamDevice = false, memoryClass = 256, largeMemoryClass = 384))
        // High-RAM or Original Gallery export: 4096px
        assertEquals(4096, BitmapCropper.resolveMaxDecodeEdgePx(isLowRamDevice = false, memoryClass = 384, largeMemoryClass = 512))
        assertEquals(
            4096,
            BitmapCropper.resolveMaxDecodeEdgePx(
                isLowRamDevice = false,
                memoryClass = 256,
                largeMemoryClass = 384,
                forOriginalGalleryExport = true,
            ),
        )

        // OOM retry: 100% OOM -> 75% succeeds
        val attempted75 = mutableListOf<Pair<Int, Int>>()
        val bmp75 = BitmapCropper.createBitmapOomSafe(1000, 2000) { w, h, cfg ->
            attempted75 += (w to h)
            if (attempted75.size == 1) throw OutOfMemoryError("Simulated OOM at 100%")
            android.graphics.Bitmap.createBitmap(w, h, cfg)
        }
        try {
            assertEquals(listOf(1000 to 2000, 750 to 1500), attempted75)
            assertEquals(750, bmp75.width)
            assertEquals(1500, bmp75.height)
        } finally {
            bmp75.recycle()
        }

        // OOM retry: 100% & 75% OOM -> 50% succeeds
        val attempted50 = mutableListOf<Pair<Int, Int>>()
        val bmp50 = BitmapCropper.createBitmapOomSafe(1000, 2000) { w, h, cfg ->
            attempted50 += (w to h)
            if (attempted50.size <= 2) throw OutOfMemoryError("Simulated OOM at attempt ${attempted50.size}")
            android.graphics.Bitmap.createBitmap(w, h, cfg)
        }
        try {
            assertEquals(listOf(1000 to 2000, 750 to 1500, 500 to 1000), attempted50)
            assertEquals(500, bmp50.width)
            assertEquals(1000, bmp50.height)
        } finally {
            bmp50.recycle()
        }
    }

    @Test
    fun `BitmapCropper respects tablet orientation and builds EXIF orientation matrices`() {
        // Compact phone (392dp shortest edge) forces portrait even when raw bounds are landscape
        assertEquals(1080 to 2400, BitmapCropper.resolveTargetScreenSize(2400, 1080, density = 2.75f))
        // Tablet (800dp shortest edge) respects landscape orientation
        assertEquals(2560 to 1600, BitmapCropper.resolveTargetScreenSize(2560, 1600, density = 2.0f))
        // Unfolded foldable (673dp shortest edge) respects actual orientation
        assertEquals(2208 to 1768, BitmapCropper.resolveTargetScreenSize(2208, 1768, density = 2.625f))

        // EXIF transform matrices
        assertEquals(null, BitmapCropper.buildExifTransformMatrix(android.media.ExifInterface.ORIENTATION_NORMAL))
        assertTrue(BitmapCropper.buildExifTransformMatrix(android.media.ExifInterface.ORIENTATION_ROTATE_90) != null)
        assertTrue(BitmapCropper.buildExifTransformMatrix(android.media.ExifInterface.ORIENTATION_ROTATE_180) != null)
        assertTrue(BitmapCropper.buildExifTransformMatrix(android.media.ExifInterface.ORIENTATION_ROTATE_270) != null)
        assertTrue(BitmapCropper.buildExifTransformMatrix(android.media.ExifInterface.ORIENTATION_FLIP_HORIZONTAL) != null)
    }

    @Test
    fun `legacy API 24-28 gallery save writes to Pictures KuroWall and returns valid Uri`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val cropper = BitmapCropper(context, OkHttpClient())
        val payload = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xD9.toByte())
        val fileName = "KuroWall_legacy_test_${System.currentTimeMillis()}.jpg"

        val uri = cropper.saveLegacyImageToPublicGallery(
            dirType = android.os.Environment.DIRECTORY_PICTURES,
            fileName = fileName,
            mimeType = "image/jpeg",
        ) { out ->
            out.write(payload)
        }
        assertTrue(uri.toString().isNotBlank())
        @Suppress("DEPRECATION")
        val savedFile = java.io.File(
            java.io.File(android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_PICTURES), "KuroWall"),
            fileName,
        )
        try {
            assertTrue("Expected legacy saved file to exist at ${savedFile.absolutePath}", savedFile.exists())
            assertEquals(payload.size.toLong(), savedFile.length())
        } finally {
            savedFile.delete()
        }
    }

    @Test
    fun `SpatialDepthGlProgram normalizeAngleDelta prevents pi wrap-around jumps`() {
        val pi = kotlin.math.PI.toFloat()
        // Crossing from +3.10 rad to -3.10 rad is a small +0.083 rad delta, not -6.20 rad
        val posCross = com.example.spatial.SpatialDepthGlProgram.normalizeAngleDelta(-3.10f - 3.10f)
        assertTrue("Expected small positive delta near +0.083, got $posCross", posCross in 0.08f..0.09f)

        // Crossing from -3.10 rad to +3.10 rad is a small -0.083 rad delta, not +6.20 rad
        val negCross = com.example.spatial.SpatialDepthGlProgram.normalizeAngleDelta(3.10f - (-3.10f))
        assertTrue("Expected small negative delta near -0.083, got $negCross", negCross in -0.09f..-0.08f)

        // Small normal deltas stay unchanged
        val normalDelta = com.example.spatial.SpatialDepthGlProgram.normalizeAngleDelta(0.25f)
        assertEquals(0.25f, normalDelta, 0.0001f)

        // Full 2*pi rotation normalizes to 0
        val fullTurn = com.example.spatial.SpatialDepthGlProgram.normalizeAngleDelta(2f * pi)
        assertEquals(0f, fullTurn, 0.0001f)
    }

    @Test
    fun `SpatialDepthGlRenderer recycles only detached bitmap copies on replacement and clearPendingBitmaps`() {
        val renderer = com.example.spatial.SpatialDepthGlRenderer()
        val detachedColor1 = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
        val coilOwnedDepth1 = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
        val detachedColor2 = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
        val detachedDepth2 = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)

        try {
            renderer.setBitmaps(
                color = detachedColor1,
                depth = coilOwnedDepth1,
                recycleColorAfterUpload = true,
                recycleDepthAfterUpload = false,
            )
            // Replacing pending bitmaps before GL upload must recycle detachedColor1, never coilOwnedDepth1
            renderer.setBitmaps(
                color = detachedColor2,
                depth = detachedDepth2,
                recycleColorAfterUpload = true,
                recycleDepthAfterUpload = true,
            )
            assertTrue(detachedColor1.isRecycled)
            assertFalse(coilOwnedDepth1.isRecycled)
            assertFalse(detachedColor2.isRecycled)
            assertFalse(detachedDepth2.isRecycled)

            // Clearing pending bitmaps on dispose must recycle remaining detached copies
            renderer.clearPendingBitmaps()
            assertTrue(detachedColor2.isRecycled)
            assertTrue(detachedDepth2.isRecycled)
            assertFalse(coilOwnedDepth1.isRecycled)
        } finally {
            if (!coilOwnedDepth1.isRecycled) coilOwnedDepth1.recycle()
        }
    }
}
