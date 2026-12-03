package com.example.data

import com.example.data.local.LiveWallpaperDownloader
import com.example.data.local.dao.WallpaperDao
import com.example.data.local.entity.CachedWallpaperEntity
import com.example.data.local.entity.FavoriteWallpaperEntity
import com.example.data.local.entity.QueryCacheMetaEntity
import com.example.data.remote.LiveCatalogApi
import com.example.data.remote.LiveCatalogResponse
import com.example.data.remote.LiveWallpaperItem
import com.example.data.remote.NetworkModule
import com.example.data.remote.RedditResponse
import com.example.data.remote.RedditService
import com.example.data.remote.StaticCatalogResponse
import com.example.data.repository.AiWallpaperRepository
import com.example.data.repository.DoubleWallpaperRepository
import com.example.data.repository.LiveWallpaperRepository
import com.example.data.repository.MatchingWallpaperRepository
import com.example.data.repository.RatingWallpaperRepository
import com.example.data.repository.SpatialWallpaperRepository
import com.example.data.repository.WallpaperRepository
import com.example.domain.model.AppWallpaper
import com.example.domain.model.DoubleCatalogResponse
import com.example.domain.model.MatchingCatalogResponse
import com.squareup.moshi.Moshi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.runTest
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

class OfflineFirstHardeningTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    // Pure KSP-generated Moshi adapters (no KotlinJsonAdapterFactory)
    private val kspMoshi: Moshi = Moshi.Builder().build()

    @Test
    fun `DoubleCatalogResponse parses explicit JSON null fields without JsonDataException`() {
        val jsonWithExplicitNulls = """
            {
              "version": null,
              "updatedAt": null,
              "total": null,
              "items": null,
              "wallpapers": null
            }
        """.trimIndent()

        val adapter = kspMoshi.adapter(DoubleCatalogResponse::class.java)
        val parsed = adapter.fromJson(jsonWithExplicitNulls)

        assertNotNull(parsed)
        assertEquals(1, parsed!!.resolvedVersion)
        assertTrue(parsed.resolvedItems.isEmpty())
    }

    @Test
    fun `MatchingCatalogResponse parses explicit JSON null fields without JsonDataException`() {
        val jsonWithExplicitNulls = """
            {
              "version": null,
              "updatedAt": null,
              "total": null,
              "filterTags": null,
              "wallpapers": null
            }
        """.trimIndent()

        val adapter = kspMoshi.adapter(MatchingCatalogResponse::class.java)
        val parsed = adapter.fromJson(jsonWithExplicitNulls)

        assertNotNull(parsed)
        assertEquals(1, parsed!!.resolvedVersion)
        assertTrue(parsed.resolvedWallpapers.isEmpty())
    }

    @Test
    fun `RedditResponse parses explicit JSON null fields across nested DTOs without JsonDataException`() {
        val jsonWithExplicitNulls = """
            {
              "data": {
                "after": null,
                "children": [
                  { "data": null },
                  {
                    "data": {
                      "id": null,
                      "title": null,
                      "url": null,
                      "thumbnail": null,
                      "post_hint": null,
                      "is_self": null,
                      "over_18": null,
                      "is_video": null,
                      "preview": {
                        "images": [
                          {
                            "source": { "url": null, "width": null, "height": null },
                            "resolutions": null,
                            "variants": {
                              "mp4": {
                                "source": { "url": null, "width": null, "height": null }
                              }
                            }
                          }
                        ],
                        "reddit_video_preview": {
                          "fallback_url": null,
                          "width": null,
                          "height": null,
                          "is_gif": null
                        }
                      },
                      "secure_media": {
                        "reddit_video": {
                          "fallback_url": null,
                          "width": null,
                          "height": null,
                          "is_gif": null
                        }
                      },
                      "media": null
                    }
                  }
                ]
              }
            }
        """.trimIndent()

        val adapter = kspMoshi.adapter(RedditResponse::class.java)
        val parsed = adapter.fromJson(jsonWithExplicitNulls)

        assertNotNull(parsed)
        val children = parsed!!.data?.children.orEmpty()
        assertEquals(2, children.size)
        assertEquals(null, children[0].data)
        assertEquals(null, children[1].data?.id)
        assertEquals(null, children[1].data?.over18)
        assertEquals(null, children[1].data?.preview?.redditVideoPreview?.isGif)
    }

    @Test
    fun `catalog repositories stream responses to disk tmp file and preserve existing valid cache on HTML error`() = runTest {
        val doubleJson = """
            {
              "version": 1,
              "wallpapers": [
                {
                  "id": "d_1",
                  "title": "Gojo Pair",
                  "lockThumbUrl": "https://cdn.example.r2.dev/d1_lt.webp",
                  "homeThumbUrl": "https://cdn.example.r2.dev/d1_ht.webp",
                  "lockFullUrl": "https://cdn.example.r2.dev/d1_lf.jpg",
                  "homeFullUrl": "https://cdn.example.r2.dev/d1_hf.jpg"
                }
              ]
            }
        """.trimIndent()
        val matchingJson = """
            {
              "version": 1,
              "wallpapers": [
                {
                  "id": "m_1",
                  "title": "Duo Match",
                  "tags": ["hot", "couple"],
                  "phoneCount": 2,
                  "images": [
                    { "thumbUrl": "https://cdn.example.r2.dev/m1_a.webp", "fullUrl": "https://cdn.example.r2.dev/m1_a.jpg" },
                    { "thumbUrl": "https://cdn.example.r2.dev/m1_b.webp", "fullUrl": "https://cdn.example.r2.dev/m1_b.jpg" }
                  ]
                }
              ]
            }
        """.trimIndent()
        val spatialJson = """
            {
              "version": 1,
              "wallpapers": [
                {
                  "id": "s_1",
                  "title": "3D Sakura",
                  "thumbUrl": "https://cdn.example.r2.dev/s1_t.webp",
                  "fullUrl": "https://cdn.example.r2.dev/s1_f.jpg",
                  "depthUrl": "https://cdn.example.r2.dev/s1_d.png"
                }
              ]
            }
        """.trimIndent()
        val aiJson = """
            {
              "version": 1,
              "wallpapers": [
                {
                  "id": "ai_1",
                  "title": "Neon Kitsune",
                  "thumbUrl": "https://cdn.example.r2.dev/ai1_t.webp",
                  "fullUrl": "https://cdn.example.r2.dev/ai1_f.jpg"
                }
              ]
            }
        """.trimIndent()
        val ratingJson = """
            {
              "version": 1,
              "wallpapers": [
                {
                  "id": "hot_1",
                  "title": "Hot Anime",
                  "thumbUrl": "https://cdn.example.r2.dev/h1_t.webp",
                  "fullUrl": "https://cdn.example.r2.dev/h1_f.jpg"
                }
              ]
            }
        """.trimIndent()

        var serveHtmlError = false
        fun clientFor(validJson: String): OkHttpClient = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val payload = if (serveHtmlError) "<html>502 Bad Gateway</html>" else validJson
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(payload.toResponseBody("application/json".toMediaType()))
                    .build()
            }
            .build()

        val doubleFile = File(tempFolder.root, "double_stream.json")
        val matchingFile = File(tempFolder.root, "matching_stream.json")
        val spatialFile = File(tempFolder.root, "spatial_stream.json")
        val aiFile = File(tempFolder.root, "ai_stream.json")
        val ratingFile = File(tempFolder.root, "rating_stream.json")

        val now = 2_000_000L
        val doubleRepo = DoubleWallpaperRepository(doubleFile, clientFor(doubleJson)) { now }
        val matchingRepo = MatchingWallpaperRepository(matchingFile, clientFor(matchingJson)) { now }
        val spatialRepo = SpatialWallpaperRepository(spatialFile, clientFor(spatialJson)) { now }
        val aiRepo = AiWallpaperRepository(aiFile, clientFor(aiJson)) { now }
        val ratingRepo = RatingWallpaperRepository(ratingFile, clientFor(ratingJson)) { now }

        assertEquals(1, doubleRepo.loadDoubleWallpapers().size)
        assertEquals(1, matchingRepo.loadMatchingWallpapers().size)
        assertEquals(1, spatialRepo.loadSpatialWallpapers().size)
        assertEquals(1, aiRepo.getAiWallpapers().size)
        assertEquals(1, ratingRepo.getRatingWallpapers().size)

        assertTrue(doubleFile.exists() && doubleFile.readText().contains("d_1"))
        assertTrue(matchingFile.exists() && matchingFile.readText().contains("m_1"))
        assertTrue(spatialFile.exists() && spatialFile.readText().contains("s_1"))
        assertTrue(aiFile.exists() && aiFile.readText().contains("ai_1"))
        assertTrue(ratingFile.exists() && ratingFile.readText().contains("hot_1"))

        // Forced refresh returning HTML error page must NOT corrupt any persisted disk cache
        serveHtmlError = true
        doubleRepo.loadDoubleWallpapers(forceRefresh = true)
        matchingRepo.loadMatchingWallpapers(forceRefresh = true)
        spatialRepo.loadSpatialWallpapers(forceRefresh = true)
        aiRepo.getAiWallpapers(forceRefresh = true)
        ratingRepo.getRatingWallpapers(forceRefresh = true)

        assertTrue(doubleFile.readText().contains("d_1"))
        assertTrue(matchingFile.readText().contains("m_1"))
        assertTrue(spatialFile.readText().contains("s_1"))
        assertTrue(aiFile.readText().contains("ai_1"))
        assertTrue(ratingFile.readText().contains("hot_1"))
    }

    @Test
    fun `LiveWallpaperRepository restores lastCatalogFetchedAtMs from disk cache and respects cooldown on cold start`() = runTest {
        val cacheFile = File(tempFolder.root, "live_ttl_cache.json")
        val apiCalls = AtomicInteger(0)
        val sampleItem = LiveWallpaperItem(
            id = "live_ttl_1",
            title = "Gojo Infinite Void",
            category = "Anime",
            thumbUrl = "https://cdn.example.r2.dev/live_ttl_1/thumb.jpg",
            previewUrl = "https://cdn.example.r2.dev/live_ttl_1/preview.mp4",
            fullUrl = "https://cdn.example.r2.dev/live_ttl_1/full.mp4",
        )
        val fakeApi = object : LiveCatalogApi {
            override suspend fun getLiveCatalog(): LiveCatalogResponse {
                apiCalls.incrementAndGet()
                return LiveCatalogResponse(version = 1, total = 1, wallpapers = listOf(sampleItem))
            }

            override suspend fun getLiveCatalogByUrl(url: String): LiveCatalogResponse = getLiveCatalog()
            override suspend fun fetchStaticCatalogCdn() = retrofit2.Response.success(StaticCatalogResponse())
            override suspend fun fetchStaticCatalogRaw() = retrofit2.Response.success(StaticCatalogResponse())
        }
        val downloader = LiveWallpaperDownloader(
            storageRootDir = File(tempFolder.root, "live_ttl_videos"),
            downloadClient = OkHttpClient(),
        )

        var nowMs = 1_700_000_000_000L
        val session1 = LiveWallpaperRepository(
            api = fakeApi,
            downloader = downloader,
            catalogCacheFile = cacheFile,
            clock = { nowMs },
        )
        assertEquals(1, session1.fetchLiveWallpapers().getOrThrow().size)
        assertEquals(1, apiCalls.get())
        assertTrue(cacheFile.exists())

        // Cold start 10 seconds later (within 60s cooldown): allowNetworkRefreshOverDisk MUST skip network!
        nowMs += 10_000L
        val coldStartWithinCooldown = LiveWallpaperRepository(
            api = fakeApi,
            downloader = downloader,
            catalogCacheFile = cacheFile,
            clock = { nowMs },
        )
        val hydratedItems = coldStartWithinCooldown.fetchLiveWallpapers(
            forceRefresh = false,
            allowNetworkRefreshOverDisk = true,
        ).getOrThrow()
        assertEquals(1, hydratedItems.size)
        assertEquals(1, apiCalls.get())

        // Cold start after cooldown expires: allowNetworkRefreshOverDisk refreshes once
        nowMs += LiveWallpaperRepository.LIVE_CATALOG_REFRESH_COOLDOWN_MS + 5_000L
        val coldStartAfterCooldown = LiveWallpaperRepository(
            api = fakeApi,
            downloader = downloader,
            catalogCacheFile = cacheFile,
            clock = { nowMs },
        )
        coldStartAfterCooldown.fetchLiveWallpapers(
            forceRefresh = false,
            allowNetworkRefreshOverDisk = true,
        ).getOrThrow()
        assertEquals(2, apiCalls.get())
    }

    @Test
    fun `transientGetRetryInterceptor applies bounded exponential backoff with jitter and caps Retry-After at 5s`() {
        val recordedDelays = mutableListOf<Long>()
        val attempts = AtomicInteger(0)

        val retryInterceptor = NetworkModule.createTransientGetRetryInterceptor(
            sleepFn = { delayMs -> recordedDelays.add(delayMs) },
            jitterProvider = { bound -> if (bound == 150L) 50L else 100L },
        )

        val client = OkHttpClient.Builder()
            .addInterceptor(retryInterceptor)
            .addInterceptor { chain ->
                val attempt = attempts.incrementAndGet()
                val code = when (attempt) {
                    1 -> 503
                    2 -> 502
                    else -> 200
                }
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(code)
                    .message(if (code == 200) "OK" else "Transient")
                    .body("ok".toResponseBody("text/plain".toMediaType()))
                    .build()
            }
            .build()

        client.newCall(Request.Builder().url("https://cdn.example.r2.dev/img.webp").get().build()).execute().use { resp ->
            assertEquals(200, resp.code)
        }
        assertEquals(3, attempts.get())
        assertEquals(listOf(350L, 900L), recordedDelays)

        // Verify Retry-After header parsing & 5-second cap on HTTP 429
        val retryAfterDelays = mutableListOf<Long>()
        val attempts429 = AtomicInteger(0)
        val client429 = OkHttpClient.Builder()
            .addInterceptor(
                NetworkModule.createTransientGetRetryInterceptor(
                    sleepFn = { retryAfterDelays.add(it) },
                    jitterProvider = { 0L },
                ),
            )
            .addInterceptor { chain ->
                val attempt = attempts429.incrementAndGet()
                val builder = Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .body("".toResponseBody("text/plain".toMediaType()))
                when (attempt) {
                    1 -> builder.code(429).message("Too Many Requests").header("Retry-After", "2").build()
                    2 -> builder.code(429).message("Too Many Requests").header("Retry-After", "120").build()
                    else -> builder.code(200).message("OK").build()
                }
            }
            .build()

        client429.newCall(Request.Builder().url("https://cdn.example.r2.dev/img2.webp").get().build()).execute().use { resp ->
            assertEquals(200, resp.code)
        }
        assertEquals(listOf(2_000L, NetworkModule.MAX_RETRY_AFTER_MS), retryAfterDelays)

        // Verify non-GET requests are never retried
        val postAttempts = AtomicInteger(0)
        val postClient = OkHttpClient.Builder()
            .addInterceptor(
                NetworkModule.createTransientGetRetryInterceptor(
                    sleepFn = { throw AssertionError("POST must not sleep/retry") },
                ),
            )
            .addInterceptor { chain ->
                postAttempts.incrementAndGet()
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(503)
                    .message("Service Unavailable")
                    .body("".toResponseBody("text/plain".toMediaType()))
                    .build()
            }
            .build()
        postClient.newCall(
            Request.Builder()
                .url("https://cdn.example.r2.dev/upload")
                .post("{}".toRequestBody("application/json".toMediaType()))
                .build(),
        ).execute().use { resp ->
            assertEquals(503, resp.code)
        }
        assertEquals(1, postAttempts.get())
    }

    @Test
    fun `removeFavorites and restoreFavorites execute single batch DAO operations instead of per-item loops`() = runTest {
        val batchDeleteCalls = AtomicInteger(0)
        val singleDeleteCalls = AtomicInteger(0)
        val batchInsertCalls = AtomicInteger(0)
        val singleInsertCalls = AtomicInteger(0)

        val recordingDao = object : WallpaperDao {
            private val favorites = MutableStateFlow<List<FavoriteWallpaperEntity>>(emptyList())

            override fun observeFavorites(): Flow<List<FavoriteWallpaperEntity>> = favorites
            override fun observeFavoriteIds(): Flow<List<String>> = favorites.map { list -> list.map { it.id } }
            override suspend fun isFavorite(id: String): Boolean = favorites.value.any { it.id == id }
            override suspend fun insertFavorite(entity: FavoriteWallpaperEntity) {
                singleInsertCalls.incrementAndGet()
                favorites.value = favorites.value.filterNot { it.id == entity.id } + entity
            }
            override suspend fun insertFavorites(entities: List<FavoriteWallpaperEntity>) {
                batchInsertCalls.incrementAndGet()
                val newIds = entities.map { it.id }.toSet()
                favorites.value = favorites.value.filterNot { it.id in newIds } + entities
            }
            override suspend fun deleteFavoriteById(id: String) {
                singleDeleteCalls.incrementAndGet()
                favorites.value = favorites.value.filterNot { it.id == id }
            }
            override suspend fun deleteFavoritesByIds(ids: List<String>) {
                batchDeleteCalls.incrementAndGet()
                val idSet = ids.toSet()
                favorites.value = favorites.value.filterNot { it.id in idSet }
            }
            override fun observeCachedWallpapers(cacheKey: String) = MutableStateFlow(emptyList<CachedWallpaperEntity>())
            override fun observeCachedWallpapersByCategory(category: String) = MutableStateFlow(emptyList<CachedWallpaperEntity>())
            override suspend fun getCachedWallpapers(cacheKey: String) = emptyList<CachedWallpaperEntity>()
            override suspend fun getCachedWallpapersByCategorySync(category: String) = emptyList<CachedWallpaperEntity>()
            override suspend fun getCacheMeta(cacheKey: String): QueryCacheMetaEntity? = null
            override suspend fun getCacheTimestamp(cacheKey: String): Long? = null
            override fun observeCacheCount() = MutableStateFlow(0)
            override suspend fun insertCacheMeta(meta: QueryCacheMetaEntity) = Unit
            override suspend fun insertCachedWallpapers(items: List<CachedWallpaperEntity>) = Unit
            override suspend fun deleteCacheForKey(cacheKey: String) = Unit
            override suspend fun deleteCacheByCategory(category: String) = Unit
            override suspend fun deleteCacheMetaByCategory(category: String) = Unit
            override suspend fun clearAllCachedWallpapers() = Unit
            override suspend fun clearAllCacheMeta() = Unit
            override suspend fun deleteExpiredCachedWallpapers(cutoffMillis: Long) = Unit
            override suspend fun deleteExpiredCacheMeta(cutoffMillis: Long) = Unit
        }

        val dummyReddit = object : RedditService {
            override suspend fun searchSubreddit(
                subreddit: String,
                query: String,
                restrictSr: String,
                sort: String,
                time: String,
                limit: Int,
            ) = retrofit2.Response.success(RedditResponse())
        }
        val repo = WallpaperRepository(
            redditApi = dummyReddit,
            wallpaperDao = recordingDao,
            clock = { 10_000L },
        )

        val wallpapers = (1..5).map { idx ->
            AppWallpaper(
                id = "wp_$idx",
                title = "Artwork $idx",
                animeSeries = "Frieren",
                imageUrl = "https://cdn.example.r2.dev/wp_$idx.jpg",
                thumbnailUrl = "https://cdn.example.r2.dev/wp_${idx}_t.webp",
                isLive = false,
            )
        }

        repo.restoreFavorites(wallpapers)
        assertEquals(1, batchInsertCalls.get())
        assertEquals(0, singleInsertCalls.get())
        assertEquals(5, repo.observeFavoriteIds().first().size)

        repo.removeFavorites(listOf("wp_1", "wp_2", "wp_3", "  ", "wp_1"))
        assertEquals(1, batchDeleteCalls.get())
        assertEquals(0, singleDeleteCalls.get())
        assertEquals(setOf("wp_4", "wp_5"), repo.observeFavoriteIds().first())
    }
}
