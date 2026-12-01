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
import com.example.service.DelogoEffect
import com.example.util.BitmapCropper
import com.example.util.LiveDownloadState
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
    fun `delogo effect defaults cover bottom watermark band validly`() {
        val effect = DelogoEffect()
        assertTrue(effect.boxLeft < effect.boxRight)
        assertTrue(effect.boxBottom < effect.boxTop)
        assertEquals(0.20f, effect.boxLeft, 0.0001f)
        assertEquals(0.80f, effect.boxRight, 0.0001f)
        assertEquals(0.015f, effect.boxBottom, 0.0001f)
        assertEquals(0.055f, effect.boxTop, 0.0001f)

        assertTrue(
            DelogoEffect.isEmulatorDevice(
                fingerprint = "google/sdk_gphone64_x86_64/emu64xa:15/AP31/123:userdebug/dev-keys",
                model = "sdk_gphone64_x86_64",
                hardware = "ranchu",
            ),
        )
        assertFalse(
            DelogoEffect.isEmulatorDevice(
                fingerprint = "google/husky/husky:15/AP3A/123:user/release-keys",
                model = "Pixel 8 Pro",
                manufacturer = "Google",
                brand = "google",
                device = "husky",
                product = "husky",
                hardware = "husky",
            ),
        )
        // Must execute safely against runtime Build props under Robolectric without throwing
        DelogoEffect.isSupportedOnDevice()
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
}
