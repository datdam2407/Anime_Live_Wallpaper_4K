package com.example

import android.app.Activity
import android.content.ComponentName
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.LiveWallpaperDownloader
import com.example.data.remote.NetworkModule
import com.example.domain.model.AppWallpaper
import com.example.service.AnimeLiveWallpaperService
import com.example.service.SpatialLiveWallpaperAlternateService
import com.example.service.SpatialLiveWallpaperService
import com.example.spatial.SpatialWallpaperStorage
import com.example.ui.components.resolveCardImageCandidates
import com.example.util.LiveWallpaperApplyReceipt
import com.example.util.LiveWallpaperHelper
import com.example.util.MediaDownloadManager
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class Phase4AuditFixesTest {

    @Test
    fun `MediaDownloadManager keeps staged preview separate from active slot across cancel, re-stage, and confirm`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val serviceClass = AnimeLiveWallpaperService::class.java.name
        val testDir = File(context.filesDir, "phase4_staging_test").apply { mkdirs() }
        val activeFile = File(testDir, "active.mp4").apply { writeBytes(ByteArray(128) { 1 }) }
        val candidate1 = File(testDir, "candidate1.mp4").apply { writeBytes(ByteArray(128) { 2 }) }
        val candidate2 = File(testDir, "candidate2.mp4").apply { writeBytes(ByteArray(128) { 3 }) }

        try {
            // 1. Persist active Home/Lock slot
            MediaDownloadManager.setActiveLiveVideoFile(
                context = context,
                file = activeFile,
                serviceClassName = serviceClass,
            )
            assertEquals(
                activeFile.absolutePath,
                MediaDownloadManager.getActiveLiveVideoFile(context, serviceClass, isPreview = false).absolutePath,
            )

            // 2. Stage candidate1 -> Preview reads candidate1, Non-Preview STILL reads activeFile!
            MediaDownloadManager.stagePendingPickerVideo(candidate1, "Candidate 1")
            MediaDownloadManager.stageServiceSlotForPicker(
                context = context,
                serviceClassName = serviceClass,
            )
            assertEquals(
                candidate1.absolutePath,
                MediaDownloadManager.getActiveLiveVideoFile(context, serviceClass, isPreview = true).absolutePath,
            )
            assertEquals(
                activeFile.absolutePath,
                MediaDownloadManager.getActiveLiveVideoFile(context, serviceClass, isPreview = false).absolutePath,
            )

            // 3. Re-stage candidate2 for the SAME slot without rollback (fixes putIfAbsent stale video bug):
            //    must update candidatePath to candidate2 while preserving original activeFile backup
            MediaDownloadManager.stagePendingPickerVideo(candidate2, "Candidate 2")
            MediaDownloadManager.stageServiceSlotForPicker(
                context = context,
                serviceClassName = serviceClass,
            )
            assertEquals(
                candidate2.absolutePath,
                MediaDownloadManager.getActiveLiveVideoFile(context, serviceClass, isPreview = true).absolutePath,
            )
            assertEquals(
                activeFile.absolutePath,
                MediaDownloadManager.getActiveLiveVideoFile(context, serviceClass, isPreview = false).absolutePath,
            )

            // Process-death durability check: SharedPreferences MUST hold activeFile under service_video_path_*
            // and candidate2 under staged_preview_path_* so an OEM kill before confirm never corrupts Home/Lock!
            val prefs = context.getSharedPreferences("live_wallpaper_prefs", Context.MODE_PRIVATE)
            val suffix = AnimeLiveWallpaperService::class.java.simpleName
            assertEquals(
                activeFile.absolutePath,
                prefs.getString("service_video_path_$suffix", null),
            )
            assertEquals(
                candidate2.absolutePath,
                prefs.getString("staged_preview_path_$suffix", null),
            )

            // 4. Cancel / Rollback clears staged preview and keeps activeFile untouched
            MediaDownloadManager.rollbackStagedServiceSlot(context, serviceClass)
            assertEquals(null, prefs.getString("staged_preview_path_$suffix", null))
            assertEquals(activeFile.absolutePath, prefs.getString("service_video_path_$suffix", null))
            assertEquals(
                activeFile.absolutePath,
                MediaDownloadManager.getActiveLiveVideoFile(context, serviceClass, isPreview = true).absolutePath,
            )
            assertEquals(
                activeFile.absolutePath,
                MediaDownloadManager.getActiveLiveVideoFile(context, serviceClass, isPreview = false).absolutePath,
            )

            // 5. Stage candidate2 again and confirm -> promotes candidate2 to active and clears staged
            MediaDownloadManager.stagePendingPickerVideo(candidate2, "Candidate 2")
            MediaDownloadManager.stageServiceSlotForPicker(
                context = context,
                serviceClassName = serviceClass,
            )
            MediaDownloadManager.confirmStagedServiceSlot(context, serviceClass)
            assertEquals(null, prefs.getString("staged_preview_path_$suffix", null))
            assertEquals(candidate2.absolutePath, prefs.getString("service_video_path_$suffix", null))
            assertEquals(
                candidate2.absolutePath,
                MediaDownloadManager.getActiveLiveVideoFile(context, serviceClass, isPreview = false).absolutePath,
            )
            assertEquals(
                candidate2.absolutePath,
                MediaDownloadManager.getActiveLiveVideoFile(context, serviceClass, isPreview = true).absolutePath,
            )
        } finally {
            testDir.deleteRecursively()
        }
    }

    @Test
    fun `SpatialWallpaperStorage isolates primary and alternate services and promotes staged files atomically`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val primaryClass = SpatialLiveWallpaperService::class.java.name
        val altClass = SpatialLiveWallpaperAlternateService::class.java.name

        val primaryActiveImg = SpatialWallpaperStorage.getActiveImageFile(context, primaryClass)
        val primaryActiveDepth = SpatialWallpaperStorage.getActiveDepthFile(context, primaryClass)
        val altActiveImg = SpatialWallpaperStorage.getActiveImageFile(context, altClass)
        val altActiveDepth = SpatialWallpaperStorage.getActiveDepthFile(context, altClass)
        val altStagedImg = SpatialWallpaperStorage.getStagedImageFile(context, altClass)
        val altStagedDepth = SpatialWallpaperStorage.getStagedDepthFile(context, altClass)

        assertNotEquals(primaryActiveImg.name, altActiveImg.name)
        assertNotEquals(primaryActiveDepth.name, altActiveDepth.name)

        try {
            primaryActiveImg.writeBytes(byteArrayOf(1, 2, 3))
            primaryActiveDepth.writeBytes(byteArrayOf(4, 5, 6))
            altActiveImg.writeBytes(byteArrayOf(7, 8, 9))
            altActiveDepth.writeBytes(byteArrayOf(10, 11, 12))

            altStagedImg.writeBytes(byteArrayOf(99, 98, 97))
            altStagedDepth.writeBytes(byteArrayOf(88, 87, 86))
            altStagedImg.setLastModified(System.currentTimeMillis() + 5_000L)

            assertTrue(SpatialWallpaperStorage.hasStagedPreview(context, altClass))
            assertFalse(SpatialWallpaperStorage.hasStagedPreview(context, primaryClass))

            // Rolling back primary must NOT clear alternate staged files
            SpatialWallpaperStorage.rollbackStaged(context, primaryClass)
            assertTrue(SpatialWallpaperStorage.hasStagedPreview(context, altClass))

            // Promote staged on alternate service -> primary remains completely untouched
            assertTrue(SpatialWallpaperStorage.promoteStagedIfNewer(context, altClass))
            assertFalse(SpatialWallpaperStorage.hasStagedPreview(context, altClass))
            assertEquals(listOf<Byte>(99, 98, 97), altActiveImg.readBytes().toList())
            assertEquals(listOf<Byte>(88, 87, 86), altActiveDepth.readBytes().toList())
            assertEquals(listOf<Byte>(1, 2, 3), primaryActiveImg.readBytes().toList())
        } finally {
            listOf(
                primaryActiveImg,
                primaryActiveDepth,
                altActiveImg,
                altActiveDepth,
                altStagedImg,
                altStagedDepth,
            ).forEach { it.delete() }
        }
    }

    @Test
    fun `wasLiveWallpaperApplied rejects mismatched spatial service receipt to prevent Cancel false positives`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val spatialPrimary = ComponentName(context, SpatialLiveWallpaperService::class.java)
        val spatialAlt = ComponentName(context, SpatialLiveWallpaperAlternateService::class.java)
        LiveWallpaperApplyReceipt.clear(context)

        try {
            val launchMs = 50_000L
            LiveWallpaperApplyReceipt.recordNonPreviewEngineActive(
                context = context,
                serviceClassName = spatialPrimary.className,
                timestampMs = launchMs + 100L,
            )

            assertTrue(
                LiveWallpaperHelper.wasLiveWallpaperApplied(
                    context = context,
                    resultCode = Activity.RESULT_CANCELED,
                    expectedComponent = spatialPrimary,
                    wasAlreadyActiveBeforeLaunch = true,
                    pickerLaunchTimeMs = launchMs,
                ),
            )
            assertFalse(
                LiveWallpaperHelper.wasLiveWallpaperApplied(
                    context = context,
                    resultCode = Activity.RESULT_CANCELED,
                    expectedComponent = spatialAlt,
                    wasAlreadyActiveBeforeLaunch = true,
                    pickerLaunchTimeMs = launchMs,
                ),
            )
        } finally {
            LiveWallpaperApplyReceipt.clear(context)
        }
    }

    @Test
    fun `LiveWallpaperDownloader evictLruCacheIfNeeded deletes oldest unprotected mp4 and poster while protecting active slots`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val cacheDir = File(context.cacheDir, "phase4_lru_cache_test").apply {
            deleteRecursively()
            mkdirs()
        }
        try {
            val downloader = LiveWallpaperDownloader(
                storageRootDir = cacheDir,
                downloadClient = OkHttpClient(),
            )
            val oldestProtected = File(cacheDir, "active_slot.mp4").apply {
                writeBytes(ByteArray(1_000))
                setLastModified(1_000L)
            }
            val oldestProtectedPoster = File(cacheDir, "active_slot_poster.jpg").apply {
                writeBytes(ByteArray(100))
            }
            val oldUnprotected = File(cacheDir, "old_unprotected.mp4").apply {
                writeBytes(ByteArray(1_000))
                setLastModified(2_000L)
            }
            val oldUnprotectedPoster = File(cacheDir, "old_unprotected_poster.jpg").apply {
                writeBytes(ByteArray(100))
            }
            val newestUnprotected = File(cacheDir, "newest_unprotected.mp4").apply {
                writeBytes(ByteArray(1_000))
                setLastModified(3_000L)
            }

            // Register active slot in MediaDownloadManager so getAllActiveLiveVideoPaths protects it automatically
            MediaDownloadManager.setActiveLiveVideoFile(
                context = context,
                file = oldestProtected,
                serviceClassName = AnimeLiveWallpaperService::class.java.name,
            )
            val protectedPaths = MediaDownloadManager.getAllActiveLiveVideoPaths(context)
            assertTrue(protectedPaths.contains(oldestProtected.absolutePath))

            val evicted = downloader.evictLruCacheIfNeeded(
                protectedPaths = protectedPaths,
                maxBytes = 2_000L,
            )

            assertEquals(1, evicted)
            assertTrue(oldestProtected.exists())
            assertTrue(oldestProtectedPoster.exists())
            assertFalse(oldUnprotected.exists())
            assertFalse(oldUnprotectedPoster.exists())
            assertTrue(newestUnprotected.exists())
        } finally {
            cacheDir.deleteRecursively()
        }
    }

    @Test
    fun `SpatialLiveWallpaperService sensor helpers suppress stationary drift and smooth accelerometer noise`() {
        // Stationary rotation micro-jitter <= 0.008 rad must NOT update or shift baseline
        val jitterStep = SpatialLiveWallpaperService.computeRotationVectorStep(
            pitch = 0.504f,
            roll = -0.203f,
            basePitch = 0.500f,
            baseRoll = -0.200f,
        )
        assertFalse(jitterStep.shouldUpdate)
        assertEquals(0.500f, jitterStep.nextBasePitch, 1e-6f)
        assertEquals(-0.200f, jitterStep.nextBaseRoll, 1e-6f)

        // Deliberate tilt > 0.008 rad updates smoothly
        val tiltStep = SpatialLiveWallpaperService.computeRotationVectorStep(
            pitch = 0.620f,
            roll = -0.100f,
            basePitch = 0.500f,
            baseRoll = -0.200f,
        )
        assertTrue(tiltStep.shouldUpdate)
        assertTrue(tiltStep.tiltX != 0f || tiltStep.tiltY != 0f)

        // Accelerometer low-pass (alpha=0.15) + deadzone (0.015) filters out tiny tremors
        val smallTremor = SpatialLiveWallpaperService.computeAccelerometerStep(
            rawTiltX = 0.05f,
            rawTiltY = 0.02f,
            prevFilteredX = 0.0f,
            prevFilteredY = 0.0f,
            initialized = true,
            currentTargetX = 0.0f,
            currentTargetY = 0.0f,
        )
        // 0.05 * 0.15 = 0.0075 <= 0.015 deadzone
        assertEquals(0.0075f, smallTremor.filteredX, 1e-4f)
        assertFalse(smallTremor.exceededDeadzone)

        val largeTilt = SpatialLiveWallpaperService.computeAccelerometerStep(
            rawTiltX = 0.80f,
            rawTiltY = 0.0f,
            prevFilteredX = 0.0f,
            prevFilteredY = 0.0f,
            initialized = true,
            currentTargetX = 0.0f,
            currentTargetY = 0.0f,
        )
        // 0.80 * 0.15 = 0.12 > 0.015 deadzone
        assertEquals(0.12f, largeTilt.filteredX, 1e-4f)
        assertTrue(largeTilt.exceededDeadzone)
    }

    @Test
    fun `resolveCardImageCandidates avoids 4K fullUrl fallback in compactMode when thumbUrl exists`() {
        val wp = AppWallpaper(
            id = "static_1",
            title = "Gojo",
            animeSeries = "Jujutsu Kaisen",
            imageUrl = "https://cdn.example.com/full4k/gojo_4k.jpg",
            thumbnailUrl = "https://cdn.example.com/thumbs/gojo.webp",
            isLive = false,
        )
        val compactCandidates = resolveCardImageCandidates(wp, compactMode = true)
        assertEquals(
            listOf("https://cdn.example.com/thumbs/gojo.webp"),
            compactCandidates.map { it.first }.distinct(),
        )
        assertTrue(compactCandidates.none { it.first == wp.imageUrl })

        val standardCandidates = resolveCardImageCandidates(wp, compactMode = false)
        assertEquals(
            listOf(
                "https://cdn.example.com/thumbs/gojo.webp",
                "https://cdn.example.com/full4k/gojo_4k.jpg",
            ),
            standardCandidates.map { it.first }.distinct(),
        )
    }

    @Test
    fun `NetworkModule transient GET retry caps Retry-After at 1_5s and retries at most once`() {
        assertEquals(1_500L, NetworkModule.MAX_RETRY_AFTER_MS)
        val attempts = AtomicInteger(0)
        val delays = mutableListOf<Long>()
        val client = OkHttpClient.Builder()
            .addInterceptor(
                NetworkModule.createTransientGetRetryInterceptor(
                    sleepFn = { delays.add(it) },
                    jitterProvider = { 0L },
                ),
            )
            .addInterceptor { chain ->
                attempts.incrementAndGet()
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(503)
                    .message("Service Unavailable")
                    .body("err".toResponseBody("text/plain".toMediaType()))
                    .build()
            }
            .build()

        client.newCall(Request.Builder().url("https://cdn.example.r2.dev/always503.jpg").get().build()).execute().use { resp ->
            assertEquals(503, resp.code)
        }
        // Initial request + max 1 retry = 2 total attempts
        assertEquals(2, attempts.get())
        assertEquals(1, delays.size)
    }
}
