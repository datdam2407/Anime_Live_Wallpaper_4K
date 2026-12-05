package com.example

import com.example.data.local.CacheExpiryPolicy
import com.example.data.local.FileWallpaperLocalCache
import com.example.data.local.InMemoryWallpaperLocalCache
import com.example.data.local.LiveWallpaperDownloader
import com.example.data.local.dao.WallpaperDao
import com.example.data.local.entity.CachedWallpaperEntity
import com.example.data.local.entity.FavoriteWallpaperEntity
import com.example.data.local.entity.QueryCacheMetaEntity
import com.example.data.remote.LiveCatalogApi
import com.example.data.remote.LiveCatalogResponse
import com.example.data.remote.LiveWallpaperItem
import com.example.data.remote.RedditResponse
import com.example.data.remote.RedditService
import com.example.data.remote.StaticCatalogResponse
import com.example.data.repository.ColorBucketMask
import com.example.data.repository.LiveWallpaperRepository
import com.example.data.repository.StaticCatalogRepository
import com.example.data.repository.WallpaperRepository
import com.example.domain.model.StaticFilterState
import com.example.domain.model.TrendingAnimeTopic
import com.example.domain.model.WallpaperFilter
import com.example.domain.model.toSearchKey
import com.example.ui.screens.toActiveFilterChips
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.runTest
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import retrofit2.Response
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

class WallpaperRepositoryTest {

    private class FakeWallpaperDao : WallpaperDao {
        private val favorites = MutableStateFlow<List<FavoriteWallpaperEntity>>(emptyList())
        private val cacheFlow = MutableStateFlow<Map<String, List<CachedWallpaperEntity>>>(emptyMap())
        private val meta = mutableMapOf<String, QueryCacheMetaEntity>()

        override fun observeFavorites(): Flow<List<FavoriteWallpaperEntity>> =
            favorites.map { list -> list.sortedByDescending { it.savedAt } }
        override fun observeFavoriteIds(): Flow<List<String>> = favorites.map { list -> list.map { it.id } }
        override suspend fun isFavorite(id: String): Boolean = favorites.value.any { it.id == id }
        override suspend fun insertFavorite(entity: FavoriteWallpaperEntity) {
            favorites.value = favorites.value.filterNot { it.id == entity.id } + entity
        }
        override suspend fun insertFavorites(entities: List<FavoriteWallpaperEntity>) {
            val newIds = entities.map { it.id }.toSet()
            favorites.value = favorites.value.filterNot { it.id in newIds } + entities
        }
        override suspend fun deleteFavoriteById(id: String) {
            favorites.value = favorites.value.filterNot { it.id == id }
        }
        override suspend fun deleteFavoritesByIds(ids: List<String>) {
            val idSet = ids.toSet()
            favorites.value = favorites.value.filterNot { it.id in idSet }
        }
        override fun observeCachedWallpapers(cacheKey: String): Flow<List<CachedWallpaperEntity>> =
            cacheFlow.map { map -> map[cacheKey].orEmpty() }
        override fun observeCachedWallpapersByCategory(category: String): Flow<List<CachedWallpaperEntity>> =
            cacheFlow.map { map ->
                map.values.flatten()
                    .filter { it.category == category }
                    .sortedWith(compareByDescending<CachedWallpaperEntity> { it.cachedAt }.thenBy { it.positionIndex })
            }
        override suspend fun getCachedWallpapers(cacheKey: String): List<CachedWallpaperEntity> =
            cacheFlow.value[cacheKey].orEmpty()
        override suspend fun getCachedWallpapersByCategorySync(category: String): List<CachedWallpaperEntity> =
            cacheFlow.value.values.flatten()
                .filter { it.category == category }
                .sortedWith(compareByDescending<CachedWallpaperEntity> { it.cachedAt }.thenBy { it.positionIndex })
        override suspend fun getCacheMeta(cacheKey: String): QueryCacheMetaEntity? = meta[cacheKey]
        override suspend fun getCacheTimestamp(cacheKey: String): Long? = meta[cacheKey]?.fetchedAtMillis
        override fun observeCacheCount(): Flow<Int> =
            cacheFlow.map { map -> map.values.sumOf { it.size } }
        override suspend fun insertCacheMeta(meta: QueryCacheMetaEntity) {
            this.meta[meta.cacheKey] = meta
        }
        override suspend fun insertCachedWallpapers(items: List<CachedWallpaperEntity>) {
            val key = items.firstOrNull()?.cacheKey ?: return
            cacheFlow.value = cacheFlow.value + (key to items)
        }
        override suspend fun deleteCacheForKey(cacheKey: String) {
            cacheFlow.value = cacheFlow.value - cacheKey
        }
        override suspend fun deleteCacheByCategory(category: String) {
            cacheFlow.value = cacheFlow.value.mapValues { (_, list) ->
                list.filterNot { it.category == category }
            }.filterValues { it.isNotEmpty() }
        }
        override suspend fun deleteCacheMetaByCategory(category: String) {
            meta.entries.removeAll { it.value.category == category }
        }
        override suspend fun clearAllCachedWallpapers() {
            cacheFlow.value = emptyMap()
        }
        override suspend fun clearAllCacheMeta() {
            meta.clear()
        }
        override suspend fun deleteExpiredCachedWallpapers(cutoffMillis: Long) {
            val validKeys = meta.filterValues { it.fetchedAtMillis >= cutoffMillis }.keys
            cacheFlow.value = cacheFlow.value.filterKeys { it in validKeys }
        }
        override suspend fun deleteExpiredCacheMeta(cutoffMillis: Long) {
            meta.entries.removeAll { it.value.fetchedAtMillis < cutoffMillis }
        }
    }

    private val emptyReddit = object : RedditService {
        override suspend fun searchSubreddit(
            subreddit: String,
            query: String,
            restrictSr: String,
            sort: String,
            time: String,
            limit: Int,
        ): Response<RedditResponse> = Response.success(RedditResponse())
    }

    @Test
    fun `pruneExpiredCache deletes entries older than 7-day retention while keeping offline fallback entries`() = runTest {
        val dao = FakeWallpaperDao()
        val now = 10_000_000_000L
        val retentionMillis = CacheExpiryPolicy.MAX_RETENTION_MILLIS
        val expiredTimestamp = now - retentionMillis - 60_000L
        val staleButRetainedTimestamp = now - TimeUnit.HOURS.toMillis(16)

        dao.replaceCacheForKey(
            cacheKey = "expired_key",
            items = listOf(
                CachedWallpaperEntity(
                    cacheKey = "expired_key",
                    wallpaperId = "old_1",
                    positionIndex = 0,
                    title = "Old",
                    animeSeries = "Old",
                    imageUrl = "https://cdn.example.com/full/old.jpg",
                    thumbnailUrl = "https://cdn.example.com/thumb/old.jpg",
                    videoUrl = null,
                    isLive = false,
                    width = 1920,
                    height = 1080,
                    source = "R2",
                    category = "old_relevance",
                    cachedAt = expiredTimestamp,
                ),
            ),
            timestampMillis = expiredTimestamp,
            category = "old_relevance",
            expiresAtMillis = expiredTimestamp + CacheExpiryPolicy.DEFAULT_FEED_TTL_MILLIS,
        )
        dao.replaceCacheForKey(
            cacheKey = "offline_fallback_key",
            items = listOf(
                CachedWallpaperEntity(
                    cacheKey = "offline_fallback_key",
                    wallpaperId = "offline_1",
                    positionIndex = 0,
                    title = "Offline Safe",
                    animeSeries = "Frieren",
                    imageUrl = "https://cdn.example.com/full/new.jpg",
                    thumbnailUrl = "https://cdn.example.com/thumb/new.jpg",
                    videoUrl = null,
                    isLive = false,
                    width = 1920,
                    height = 1080,
                    source = "R2",
                    category = "frieren_toplist",
                    cachedAt = staleButRetainedTimestamp,
                ),
            ),
            timestampMillis = staleButRetainedTimestamp,
            category = "frieren_toplist",
            expiresAtMillis = staleButRetainedTimestamp + CacheExpiryPolicy.TOPLIST_FEED_TTL_MILLIS,
        )

        val repo = WallpaperRepository(emptyReddit, dao, clock = { now })
        repo.pruneExpiredCache(nowMillis = now)

        assertTrue(dao.getCachedWallpapers("expired_key").isEmpty())
        assertNull(dao.getCacheTimestamp("expired_key"))
        assertEquals(1, dao.getCachedWallpapers("offline_fallback_key").size)
        assertEquals(staleButRetainedTimestamp, dao.getCacheTimestamp("offline_fallback_key"))
    }

    @Test
    fun `live R2 pagination page 2 beyond 14 items returns clean end-of-list without error banner`() = runTest {
        val sampleItems = (1..14).map { idx ->
            val id = "kuro_${idx.toString().padStart(4, '0')}"
            LiveWallpaperItem(
                id = id,
                title = "Anime Live $idx",
                category = "Frieren",
                thumbUrl = "https://pub-demo.r2.dev/$id/thumb.jpg",
                previewUrl = "https://pub-demo.r2.dev/$id/preview.mp4",
                fullUrl = "https://pub-demo.r2.dev/$id/full.mp4",
            )
        }
        val fakeLiveApi = object : LiveCatalogApi {
            override suspend fun getLiveCatalog(): LiveCatalogResponse {
                return LiveCatalogResponse(version = 1, total = sampleItems.size, wallpapers = sampleItems)
            }

            override suspend fun getLiveCatalogByUrl(url: String): LiveCatalogResponse = getLiveCatalog()
            override suspend fun fetchStaticCatalogCdn() = Response.success(StaticCatalogResponse())
            override suspend fun fetchStaticCatalogRaw() = Response.success(StaticCatalogResponse())
        }
        val liveRepo = LiveWallpaperRepository(
            api = fakeLiveApi,
            downloader = LiveWallpaperDownloader(
                storageRootDir = File(System.getProperty("java.io.tmpdir"), "live_page2_test"),
                downloadClient = OkHttpClient(),
            ),
        )
        val repo = WallpaperRepository(
            redditApi = emptyReddit,
            wallpaperDao = FakeWallpaperDao(),
            liveWallpaperRepository = liveRepo,
        )

        val page1 = repo.getWallpapers(
            query = WallpaperRepository.HOME_TRENDING_KEY,
            isLive = true,
            filter = WallpaperFilter(),
            page = 1,
        )
        assertEquals(14, page1.wallpapers.size)
        assertFalse(page1.hasMore)
        assertNull(page1.warningMessage)

        val page2 = repo.getWallpapers(
            query = WallpaperRepository.HOME_TRENDING_KEY,
            isLive = true,
            filter = WallpaperFilter(),
            page = 2,
        )
        assertTrue(page2.wallpapers.isEmpty())
        assertFalse(page2.hasMore)
        assertNull(page2.warningMessage)
    }

    @Test
    fun `fetchWallpapersJson tries jsDelivr CDN first and fails over to GitHub Raw with cache buster on forceRefresh`() = runTest {
        val requestedUrls = mutableListOf<String>()
        val validJson = """
            {
              "version": 1,
              "total": 1,
              "wallpapers": [
                {
                  "id": "cdn_fallback_1",
                  "thumbUrl": "https://pub-d22f9bea4689411daf3cd7670bb7f7ff.r2.dev/wallpapers/naruto/thumb1.webp",
                  "fullUrl": "https://pub-d22f9bea4689411daf3cd7670bb7f7ff.r2.dev/wallpapers/naruto/full1.webp",
                  "width": 2160,
                  "height": 3840
                }
              ]
            }
        """.trimIndent()
        val fakeClient = OkHttpClient.Builder()
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .addInterceptor { chain ->
                val url = chain.request().url.toString()
                requestedUrls += url
                if (url.startsWith(StaticCatalogRepository.CDN_URL)) {
                    okhttp3.Response.Builder()
                        .request(chain.request())
                        .protocol(Protocol.HTTP_1_1)
                        .code(503)
                        .message("CDN Unavailable")
                        .body("".toResponseBody("text/plain".toMediaType()))
                        .build()
                } else {
                    okhttp3.Response.Builder()
                        .request(chain.request())
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body(validJson.toResponseBody("application/json".toMediaType()))
                        .build()
                }
            }
            .build()

        val localCache = InMemoryWallpaperLocalCache()
        val fixedTime = 1_732_500_000_000L
        val staticRepo = StaticCatalogRepository(
            localCache = localCache,
            okHttpClient = fakeClient,
            clock = { fixedTime },
        )

        val fetched = staticRepo.fetchWallpapersJson(forceRefresh = true)
        assertEquals(validJson, fetched)
        assertEquals(validJson, localCache.getJson())
        assertEquals(2, requestedUrls.size)
        assertEquals(StaticCatalogRepository.CDN_URL, requestedUrls[0])
        assertEquals("StaticCatalogRepository.FALLBACKURL?t=fixedTime", requestedUrls[1])
        assertEquals(1, staticRepo.catalogUpdates.value.size)
        assertEquals("cdn_fallback_1", staticRepo.catalogUpdates.value.first().id)

        // Verify default fast client timeout keeps 5s connectTimeout and 15s read / 10s write timeouts for 3-4MB JSON
        val defaultClient = StaticCatalogRepository.defaultFastCatalogClient()
        assertEquals(5_000, defaultClient.connectTimeoutMillis)
        assertEquals(15_000, defaultClient.readTimeoutMillis)
        assertEquals(10_000, defaultClient.writeTimeoutMillis)
    }

    @Test
    fun `StaticCatalogRepository fails over to GitHub Raw when jsDelivr returns HTTP 200 HTML page`() = runTest {
        val requestedUrls = mutableListOf<String>()
        val validJson = """
            {
              "wallpapers": [
                {
                  "id": "html_failover_1",
                  "fullUrl": "https://pub-d22f9bea4689411daf3cd7670bb7f7ff.r2.dev/wallpapers/naruto/img2.webp",
                  "thumbUrl": "https://pub-d22f9bea4689411daf3cd7670bb7f7ff.r2.dev/wallpapers/naruto/img2.webp",
                  "width": 2160,
                  "height": 3840
                }
              ]
            }
        """.trimIndent()
        val fakeClient = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val url = chain.request().url.toString()
                requestedUrls += url
                if (url.startsWith(StaticCatalogRepository.CDN_URL)) {
                    okhttp3.Response.Builder()
                        .request(chain.request())
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body("  <!DOCTYPE html><html><body>Captive Portal</body></html>".toResponseBody("text/html".toMediaType()))
                        .build()
                } else {
                    okhttp3.Response.Builder()
                        .request(chain.request())
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body(validJson.toResponseBody("application/json".toMediaType()))
                        .build()
                }
            }
            .build()

        val staticRepo = StaticCatalogRepository(
            localCache = InMemoryWallpaperLocalCache(),
            okHttpClient = fakeClient,
        )

        val fetched = staticRepo.fetchWallpapersJson(forceRefresh = false)
        assertEquals(validJson, fetched)
        assertEquals(
            listOf(StaticCatalogRepository.CDN_URL, StaticCatalogRepository.FALLBACK_URL),
            requestedUrls,
        )
        assertEquals("html_failover_1", staticRepo.catalogUpdates.value.single().id)
    }

    @Test
    fun `new 6167-item JSON schema parses popularSeries, stopword-filtered popularTags, seriesKey, searchKey, and FileWallpaperLocalCache persists across cold starts`() = runTest {
        val tempFile = File.createTempFile("static_catalog_v1_test", ".json")
        try {
            val newSchemaJson = """
                {
                  "version": 1,
                  "updatedAt": "2026-04-20T00:00:00Z",
                  "total": 3,
                  "categories": ["Anime", "Games"],
                  "popularSeries": [
                    {
                      "name": "Solo Leveling",
                      "seriesKey": "sololeveling",
                      "count": 210,
                      "thumbUrl": "https://cdn.example.com/thumbs/solo_1.webp"
                    },
                    {
                      "name": "One Piece",
                      "seriesKey": "onepiece",
                      "count": 182,
                      "thumbUrl": "https://cdn.example.com/thumbs/op_1.webp"
                    }
                  ],
                  "popularTags": ["from", "the", "dark", "of", "and", "cyberpunk", "in", "her", "all", "to", "for", "with", "sword"],
                  "wallpapers": [
                    {
                      "id": "sl_01",
                      "slug": "solo-leveling-jinwoo",
                      "title": "Sung Jin-Woo Shadow Monarch",
                      "category": "Anime",
                      "series": "Solo Leveling",
                      "seriesKey": "sololeveling",
                      "searchKey": "solo leveling anime dark shadow monarch",
                      "tags": ["dark", "from", "shadow", "the"],
                      "thumbUrl": "https://cdn.example.com/thumbs/solo_1.webp",
                      "previewUrl": "https://cdn.example.com/previews/solo_1.webp",
                      "fullUrl": "https://cdn.example.com/full/solo_1.webp",
                      "sizeMb": 2.4,
                      "width": 2160,
                      "height": 3840,
                      "dominantColor": "#0B0E1A",
                      "tone": "dark",
                      "addedAt": "2026-04-19"
                    },
                    {
                      "id": "op_01",
                      "slug": "one-piece-luffy",
                      "title": "Monkey D. Luffy Gear 5",
                      "category": "Anime",
                      "series": "One Piece",
                      "seriesKey": "onepiece",
                      "searchKey": "one piece anime light white pirate",
                      "tags": ["pirate", "white", "of"],
                      "thumbUrl": "https://cdn.example.com/thumbs/op_1.webp",
                      "previewUrl": "https://cdn.example.com/previews/op_1.webp",
                      "fullUrl": "https://cdn.example.com/full/op_1.webp",
                      "sizeMb": 1.8,
                      "width": 1440,
                      "height": 3200,
                      "dominantColor": "#F5F7FA",
                      "tone": "light",
                      "addedAt": "2026-04-19"
                    },
                    {
                      "id": "gi_01",
                      "slug": "genshin-raiden",
                      "title": "Raiden Shogun Electro",
                      "category": "Games",
                      "series": "Genshin Impact",
                      "seriesKey": "genshinimpact",
                      "searchKey": "genshin impact games dark purple lightning sword",
                      "tags": ["purple", "sword", "cyberpunk"],
                      "thumbUrl": "https://cdn.example.com/thumbs/gi_1.webp",
                      "previewUrl": "https://cdn.example.com/previews/gi_1.webp",
                      "fullUrl": "https://cdn.example.com/full/gi_1.webp",
                      "sizeMb": 3.1,
                      "width": 2160,
                      "height": 3840,
                      "dominantColor": "#7B2CBF",
                      "tone": "dark",
                      "addedAt": "2026-04-19"
                    }
                  ]
                }
            """.trimIndent()

            val fakeClient = OkHttpClient.Builder()
                .addInterceptor { chain ->
                    okhttp3.Response.Builder()
                        .request(chain.request())
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body(newSchemaJson.toResponseBody("application/json".toMediaType()))
                        .build()
                }
                .build()

            val now = 1_760_000_000_000L
            val fileCache = FileWallpaperLocalCache(tempFile, clock = { now })
            val repo = StaticCatalogRepository(
                localCache = fileCache,
                okHttpClient = fakeClient,
                clock = { now },
            )
            repo.fetchWallpapersJson(forceRefresh = false)
            repo.awaitPostProcessingForTest()

            val facets = repo.catalogFacets.value
            assertEquals(3, facets.totalWallpapers)
            // JSON provides 2 popularSeries; remaining series from bySeries ("genshinimpact") top up toward 20
            assertEquals(listOf("sololeveling", "onepiece", "genshinimpact"), facets.popularSeries.map { it.normalizedKey })
            assertEquals(listOf(210, 182, 1), facets.popularSeries.map { it.count })
            // Stopwords ("from", "the", "of", "and", "in", "her", "all", "to", "for", "with") must be removed!
            assertEquals(listOf("dark", "cyberpunk", "sword"), facets.popularTags.map { it.tag })

            val solo = repo.catalogUpdates.value.first { it.id == "sl_01" }
            assertEquals("sololeveling", solo.normalizedSeries)
            assertEquals("solo leveling anime dark shadow monarch", solo.precomputedSearchKey)
            assertEquals("#0B0E1A", solo.dominantColor)
            assertEquals("dark", solo.tone)
            assertEquals(2.4, solo.sizeMb ?: 0.0, 0.001)
            assertNull(solo.searchIndex) // Zero-Regex fast path leaves searchIndex null

            // Cold start with offline network hydrates cleanly from FileWallpaperLocalCache via Okio BufferedSource
            val offlineClient = OkHttpClient.Builder()
                .addInterceptor { throw IOException("Offline") }
                .build()
            val coldRepo = StaticCatalogRepository(
                localCache = FileWallpaperLocalCache(tempFile, clock = { now }),
                okHttpClient = offlineClient,
                clock = { now },
            )
            assertTrue(coldRepo.hydrateFromDiskIfNeeded())
            assertEquals(3, coldRepo.catalogUpdates.value.size)
            coldRepo.awaitPostProcessingForTest()
            assertEquals(listOf("dark", "cyberpunk", "sword"), coldRepo.catalogFacets.value.popularTags.map { it.tag })
        } finally {
            tempFile.delete()
        }
    }

    @Test
    fun `ColorBucketMask classifies all 10 HSV color buckets and searchRanked filters color queries in O(1)`() = runTest {
        assertTrue((ColorBucketMask.fromHexAndTone("#0A0A0A", "dark") and ColorBucketMask.BLACK) != 0)
        assertTrue((ColorBucketMask.fromHexAndTone("#FAFAFA", "light") and ColorBucketMask.WHITE) != 0)
        assertTrue((ColorBucketMask.fromHexAndTone("#808080", null) and ColorBucketMask.MONOCHROME) != 0)
        assertTrue((ColorBucketMask.fromHexAndTone("#E53935", null) and ColorBucketMask.RED) != 0)
        assertTrue((ColorBucketMask.fromHexAndTone("#FB8C00", null) and ColorBucketMask.ORANGE) != 0)
        assertTrue((ColorBucketMask.fromHexAndTone("#FDD835", null) and ColorBucketMask.YELLOW) != 0)
        assertTrue((ColorBucketMask.fromHexAndTone("#43A047", null) and ColorBucketMask.GREEN) != 0)
        assertTrue((ColorBucketMask.fromHexAndTone("#1E88E5", null) and ColorBucketMask.BLUE) != 0)
        assertTrue((ColorBucketMask.fromHexAndTone("#8E24AA", null) and ColorBucketMask.PURPLE) != 0)
        assertTrue((ColorBucketMask.fromHexAndTone("#EC407A", null) and ColorBucketMask.PINK) != 0)

        val json = """
            {
              "version": 1,
              "wallpapers": [
                {"id": "c_red", "series": "A", "seriesKey": "a", "searchKey": "a", "fullUrl": "https://cdn.example.com/red.webp", "dominantColor": "#E53935", "tone": "dark"},
                {"id": "c_blue", "series": "B", "seriesKey": "b", "searchKey": "b", "fullUrl": "https://cdn.example.com/blue.webp", "dominantColor": "#1E88E5", "tone": "dark"},
                {"id": "c_white", "series": "C", "seriesKey": "c", "searchKey": "c", "fullUrl": "https://cdn.example.com/white.webp", "dominantColor": "#F8F9FA", "tone": "light"}
              ]
            }
        """.trimIndent()
        val fakeClient = OkHttpClient.Builder()
            .addInterceptor { chain ->
                okhttp3.Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(json.toResponseBody("application/json".toMediaType()))
                    .build()
            }
            .build()

        val repo = StaticCatalogRepository(InMemoryWallpaperLocalCache(), fakeClient)
        repo.fetchWallpapersJson()

        assertEquals(listOf("c_red"), repo.searchRanked("Red", isColorSearch = true).map { it.id })
        assertEquals(listOf("c_blue"), repo.searchRanked("Blue", isColorSearch = true).map { it.id })
        assertEquals(listOf("c_white"), repo.searchRanked("White", isColorSearch = true).map { it.id })
        assertEquals(setOf("c_red", "c_blue"), repo.searchRanked("Black", isColorSearch = true).map { it.id }.toSet())
    }

    @Test
    fun `searchRanked supports multi-token AND search and WallpaperRepository delegates 100 percent of static flows to StaticCatalogRepository`() = runTest {
        val itemsJson = (1..66).joinToString(",") { idx ->
            val isSolo = idx <= 10
            val series = if (isSolo) "Solo Leveling" else "Demon Slayer"
            val seriesKey = if (isSolo) "sololeveling" else "demonslayer"
            val category = if (idx % 3 == 0) "Games" else "Anime"
            val tone = if (idx % 2 == 0) "dark" else "light"
            val hex = if (idx % 2 == 0) "#10121C" else "#E53935"
            """
            {
              "id": "wp_$idx",
              "title": "series#idx",
              "series": "$series",
              "seriesKey": "$seriesKey",
              "category": "$category",
              "searchKey": "${series.lowercase()} ${category.lowercase()} $tone samurai",
              "tags": ["$tone", "samurai"],
              "thumbUrl": "https://cdn.example.com/thumbs/wp_$idx.webp",
              "fullUrl": "https://cdn.example.com/full/wp_$idx.webp",
              "dominantColor": "$hex",
              "tone": "$tone",
              "width": 2160,
              "height": 3840
            }
            """.trimIndent()
        }
        val json = """{"version":1,"total":66,"wallpapers":[$itemsJson]}"""
        val fakeClient = OkHttpClient.Builder()
            .addInterceptor { chain ->
                okhttp3.Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(json.toResponseBody("application/json".toMediaType()))
                    .build()
            }
            .build()

        val staticRepo = StaticCatalogRepository(InMemoryWallpaperLocalCache(), fakeClient)
        val repo = WallpaperRepository(
            redditApi = emptyReddit,
            wallpaperDao = FakeWallpaperDao(),
            staticCatalogRepository = staticRepo,
        )

        // Home Page 1 & Page 2 pagination (60 + 6 = 66, hasMore = false on Page 2)
        val page1 = repo.getWallpapers(WallpaperRepository.HOME_TRENDING_KEY, isLive = false, filter = WallpaperFilter(), page = 1)
        assertEquals(60, page1.wallpapers.size)
        assertTrue(page1.hasMore)
        assertEquals(66, page1.totalCount)

        val page2 = repo.getWallpapers(WallpaperRepository.HOME_TRENDING_KEY, isLive = false, filter = WallpaperFilter(), page = 2)
        assertEquals(6, page2.wallpapers.size)
        assertFalse(page2.hasMore)

        // Multi-token AND search ("solo dark") matches only dark Solo Leveling items (even ids 2,4,6,8,10)
        val multiToken = repo.getWallpapers("solo dark", isLive = false, filter = WallpaperFilter(), page = 1)
        assertEquals(5, multiToken.wallpapers.size)
        assertTrue(multiToken.wallpapers.all { it.normalizedSeries == "sololeveling" && it.tone == "dark" })

        // Category + Tag filter via StaticFilterState (22 Games items out of 66)
        val gamesFilter = repo.getWallpapers(
            query = WallpaperRepository.HOME_TRENDING_KEY,
            isLive = false,
            filter = WallpaperFilter(),
            staticFilter = StaticFilterState(selectedCategory = "Games", selectedTag = "samurai"),
        )
        assertEquals(22, gamesFilter.wallpapers.size)
        assertTrue(gamesFilter.wallpapers.all { it.category == "Games" })

        // Color Search via WallpaperRepository (33 odd Red items out of 66)
        val redOnly = repo.getWallpapers(
            query = "Red",
            isLive = false,
            filter = WallpaperFilter(),
            isColorSearch = true,
        )
        assertEquals(33, redOnly.wallpapers.size)
        assertTrue(redOnly.wallpapers.all { it.dominantColor == "#E53935" })

        // SearchScreen category covers read directly from StaticCatalogRepository
        val covers = repo.getCachedExploreCategoryStaticCovers(
            topic = TrendingAnimeTopic(title = "Games", query = "games"),
            maxCount = 5,
        )
        assertEquals(5, covers.size)
    }

    @Test
    fun `BitmapCropper preserves full 4K native resolution and computes exact screen-aspect visibleCropHint`() {
        assertEquals(1, com.example.util.BitmapCropper.calculateNativeCeilingSampleSize(2160, 3840))
        assertEquals(1, com.example.util.BitmapCropper.calculateNativeCeilingSampleSize(1440, 3200))
        assertEquals(2, com.example.util.BitmapCropper.calculateNativeCeilingSampleSize(7680, 4320))
    }

    @Test
    fun `Phase 1 StaticCatalogRepository supports Round-Robin Daily Seed, Facets, Ranked Search, and Series Detail`() = runTest {
        assertEquals("onepiece", "One Piece".toSearchKey())
        assertEquals("onepiece", "One-Piece!".toSearchKey())
        assertEquals("onepiece", "onepiece".toSearchKey())

        val sampleJson = """
            {
              "version": 1,
              "items": [
                {
                  "id": "op_1",
                  "title": "Luffy Gear 5",
                  "series": "One Piece",
                  "category": "Anime",
                  "tags": ["shonen", "pirate", "dark"],
                  "imageUrl": "https://cdn.example.com/wallpapers/one_piece/op1.webp"
                },
                {
                  "id": "op_2",
                  "title": "Zoro Ashura",
                  "series": "One-Piece",
                  "category": "Anime",
                  "tags": ["katana", "dark"],
                  "imageUrl": "https://cdn.example.com/wallpapers/one_piece/op2.webp"
                },
                {
                  "id": "op_3",
                  "title": "Sanji Ifrit",
                  "series": "One Piece",
                  "category": "Anime",
                  "tags": ["fire", "dark"],
                  "imageUrl": "https://cdn.example.com/wallpapers/one_piece/op3.webp"
                },
                {
                  "id": "jjk_1",
                  "title": "Gojo Domain",
                  "series": "Jujutsu Kaisen",
                  "category": "Anime",
                  "tags": ["onepiece", "cyber"],
                  "imageUrl": "https://cdn.example.com/wallpapers/jjk/jjk1.webp"
                },
                {
                  "id": "jjk_2",
                  "title": "Sukuna Shrine",
                  "series": "Jujutsu Kaisen",
                  "category": "Anime",
                  "tags": ["dark", "curse"],
                  "imageUrl": "https://cdn.example.com/wallpapers/jjk/jjk2.webp"
                },
                {
                  "id": "gi_1",
                  "title": "Raiden Shogun",
                  "series": "Genshin Impact",
                  "category": "Games",
                  "tags": ["lightning", "onepiece"],
                  "imageUrl": "https://cdn.example.com/wallpapers/genshin/gi1.webp"
                }
              ]
            }
        """.trimIndent()

        val fakeClient = OkHttpClient.Builder()
            .addInterceptor { chain ->
                okhttp3.Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(sampleJson.toResponseBody("application/json".toMediaType()))
                    .build()
            }
            .build()

        val repo = StaticCatalogRepository(
            localCache = InMemoryWallpaperLocalCache(),
            okHttpClient = fakeClient,
            clock = { 1_750_000_000_000L },
        )
        repo.fetchWallpapersJson(forceRefresh = false)

        val interleaved = repo.catalogUpdates.value
        assertEquals(6, interleaved.size)
        assertEquals(3, interleaved.take(3).map { it.normalizedSeries }.toSet().size)

        repo.awaitPostProcessingForTest()
        val facets = repo.catalogFacets.value
        assertEquals(6, facets.totalWallpapers)
        assertEquals("All", facets.dynamicCategories.first().name)
        assertTrue(facets.dynamicCategories.first().isPinned)
        assertEquals("Anime", facets.dynamicCategories[1].name)
        assertEquals(5, facets.dynamicCategories[1].count)
        assertEquals("Games", facets.dynamicCategories[2].name)
        assertEquals(1, facets.dynamicCategories[2].count)
        assertEquals("onepiece", facets.popularSeries.first().normalizedKey)
        assertEquals(3, facets.popularSeries.first().count)
        assertEquals("dark", facets.popularTags.first().tag.lowercase())
        assertEquals(4, facets.popularTags.first().count)
        assertEquals(3, facets.featuredCarousel.size)

        val ranked = repo.searchRanked(rawQuery = "onepiece")
        assertEquals(5, ranked.size)
        assertTrue(ranked.take(3).all { it.normalizedSeries == "onepiece" })
        assertTrue(ranked.drop(3).map { it.id }.toSet() == setOf("jjk_1", "gi_1"))

        val gamesOnly = repo.searchRanked(rawQuery = "", categoryFilter = "Games")
        assertEquals(listOf("gi_1"), gamesOnly.map { it.id })

        val clickedOp2 = interleaved.first { it.id == "op_2" }
        val seriesDetail = repo.getSeriesWallpapersForDetail(clickedOp2)
        assertEquals("onepiece", seriesDetail.normalizedSeries)
        assertEquals(3, seriesDetail.items.size)
        assertEquals(0, seriesDetail.initialIndex)
        assertEquals("op_2", seriesDetail.items.first().id)
        assertEquals(listOf("op_2", "op_3", "op_1"), seriesDetail.items.map { it.id })
        assertEquals("Anime", seriesDetail.fallbackCategory)
    }

    @Test
    fun `getSeriesWallpapersForDetail returns all deduplicated wallpapers in series rotated to index 0 without 50-item cap`() = runTest {
        val itemsJson = (1..182).joinToString(",") { idx ->
            """
            {
              "id": "op_$idx",
              "title": "One Piece #$idx",
              "series": "onepiece",
              "category": "Anime",
              "imageUrl": "https://cdn.example.com/wallpapers/onepiece/op_$idx.webp"
            }
            """.trimIndent()
        }
        val sampleJson = """{"version":1,"items":[$itemsJson]}"""

        val fakeClient = OkHttpClient.Builder()
            .addInterceptor { chain ->
                okhttp3.Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(sampleJson.toResponseBody("application/json".toMediaType()))
                    .build()
            }
            .build()

        val repo = StaticCatalogRepository(
            localCache = InMemoryWallpaperLocalCache(),
            okHttpClient = fakeClient,
        )
        repo.fetchWallpapersJson(forceRefresh = false)

        val clicked27 = repo.catalogUpdates.value.first { it.id == "op_27" }
        val detail27 = repo.getSeriesWallpapersForDetail(clicked27)
        assertEquals(182, detail27.items.size)
        assertEquals(0, detail27.initialIndex)
        assertEquals("op_27", detail27.items.first().id)
        assertEquals("op_26", detail27.items.last().id)

        val clicked170 = repo.catalogUpdates.value.first { it.id == "op_170" }
        val detail170 = repo.getSeriesWallpapersForDetail(clicked170)
        assertEquals(182, detail170.items.size)
        assertEquals(0, detail170.initialIndex)
        assertEquals("op_170", detail170.items.first().id)
        assertEquals("op_182", detail170.items[12].id)
        assertEquals("op_1", detail170.items[13].id)
        assertEquals("op_169", detail170.items.last().id)
    }

    @Test
    fun `concurrent hydrateFromDiskIfNeeded waits on hydrationMutex and prefetchCatalog skips network when cache is fresh`() = runTest {
        val tempFile = File.createTempFile("static_race_test", ".json")
        try {
            val itemsJson = (1..30).joinToString(",") { idx ->
                """
                {
                  "id": "race_$idx",
                  "title": "Anime #$idx",
                  "series": "Series ${idx % 5}",
                  "seriesKey": "series${idx % 5}",
                  "category": "Anime",
                  "searchKey": "series${idx % 5} anime dark",
                  "tags": ["dark"],
                  "thumbUrl": "https://cdn.example.com/t/race_$idx.webp",
                  "fullUrl": "https://cdn.example.com/f/race_$idx.webp",
                  "dominantColor": "#E53935",
                  "tone": "dark"
                }
                """.trimIndent()
            }
            val rawJson = """{"version":1,"total":30,"wallpapers":[$itemsJson]}"""
            tempFile.writeText(rawJson, Charsets.UTF_8)
            val now = tempFile.lastModified()

            val openCount = java.util.concurrent.atomic.AtomicInteger(0)
            val networkCalls = java.util.concurrent.atomic.AtomicInteger(0)
            val baseFileCache = FileWallpaperLocalCache(tempFile, clock = { now })
            val slowCache = object : com.example.data.local.WallpaperLocalCache by baseFileCache {
                override fun openBufferedSource(): okio.BufferedSource? {
                    openCount.incrementAndGet()
                    Thread.sleep(80L) // Simulate cold-start 4MB disk read latency
                    return baseFileCache.openBufferedSource()
                }
            }
            val countingClient = OkHttpClient.Builder()
                .addInterceptor { chain ->
                    networkCalls.incrementAndGet()
                    okhttp3.Response.Builder()
                        .request(chain.request())
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body(rawJson.toResponseBody("application/json".toMediaType()))
                        .build()
                }
                .build()

            val repo = StaticCatalogRepository(
                localCache = slowCache,
                okHttpClient = countingClient,
                clock = { now + 60_000L }, // 1 minute old -> still fresh within 6h TTL
            )

            // Simulate Application.prefetchCatalog() racing concurrently with MainViewModel.loadFeed()
            val prefetchScope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO)
            try {
                repo.prefetchCatalog(prefetchScope)
                val concurrentSnapshot = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    repo.getCachedPageSnapshot(filter = WallpaperFilter(), page = 1)
                }
                // Must NEVER return emptyList() due to race condition; must wait on hydrationMutex!
                // With DEFAULT_PAGE_SIZE = 60, all 30 items fit in page 1.
                assertEquals(30, concurrentSnapshot.items.size)
                assertEquals(1, openCount.get())
                assertTrue(repo.isCacheFresh())

                // Give prefetchCatalog a moment to verify it short-circuits without hitting the network
                kotlinx.coroutines.delay(100L)
                assertEquals(0, networkCalls.get())

                // Background post-processing populates facets & colorMask cleanly
                repo.awaitPostProcessingForTest()
                assertEquals(30, repo.catalogFacets.value.totalWallpapers)
                assertEquals(30, repo.searchRanked("Red", isColorSearch = true).size)
            } finally {
                prefetchScope.coroutineContext[kotlinx.coroutines.Job]?.cancel()
            }
        } finally {
            tempFile.delete()
        }
    }

    @Test
    fun `computeCatalogFacets groups series with 6 or more items and aggregates smaller series into Other at end`() = runTest {
        val opItems = (1..26).map { idx ->
            """
            {
              "id": "op_$idx",
              "title": "One Piece #$idx",
              "series": "One Piece",
              "seriesKey": "onepiece",
              "category": "Anime",
              "thumbUrl": "https://cdn.example.com/t/op_$idx.webp",
              "fullUrl": "https://cdn.example.com/f/op_$idx.webp"
            }
            """.trimIndent()
        }
        val jjkItems = (1..6).map { idx ->
            """
            {
              "id": "jjk_$idx",
              "title": "JJK #$idx",
              "series": "Jujutsu Kaisen",
              "seriesKey": "jujutsukaisen",
              "category": "Anime",
              "thumbUrl": "https://cdn.example.com/t/jjk_$idx.webp",
              "fullUrl": "https://cdn.example.com/f/jjk_$idx.webp"
            }
            """.trimIndent()
        }
        val soloItems = (1..5).map { idx ->
            """
            {
              "id": "sl_$idx",
              "title": "Solo #$idx",
              "series": "Solo Leveling",
              "seriesKey": "sololeveling",
              "category": "Anime",
              "thumbUrl": "https://cdn.example.com/t/sl_$idx.webp",
              "fullUrl": "https://cdn.example.com/f/sl_$idx.webp"
            }
            """.trimIndent()
        }
        val bleachItems = (1..3).map { idx ->
            """
            {
              "id": "bl_$idx",
              "title": "Bleach #$idx",
              "series": "Bleach",
              "seriesKey": "bleach",
              "category": "Anime",
              "thumbUrl": "https://cdn.example.com/t/bl_$idx.webp",
              "fullUrl": "https://cdn.example.com/f/bl_$idx.webp"
            }
            """.trimIndent()
        }
        val rawJson = """{"version":1,"total":40,"wallpapers":[${(jjkItems + opItems + soloItems + bleachItems).joinToString(",")}]}"""
        val fakeClient = OkHttpClient.Builder()
            .addInterceptor { chain ->
                okhttp3.Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(rawJson.toResponseBody("application/json".toMediaType()))
                    .build()
            }
            .build()

        val repo = StaticCatalogRepository(InMemoryWallpaperLocalCache(), fakeClient)
        repo.fetchWallpapersJson()
        repo.awaitPostProcessingForTest()

        val seriesCollections = repo.catalogFacets.value.allSeriesCollections
        // One Piece (26) + Jujutsu Kaisen (6) stay individual; Solo Leveling (5) + Bleach (3) merge into Other (8) at end
        assertEquals(3, seriesCollections.size)
        assertEquals(
            listOf("onepiece", "jujutsukaisen", StaticCatalogRepository.OTHER_SERIES_KEY),
            seriesCollections.map { it.normalizedKey },
        )
        assertEquals(listOf(26, 6, 8), seriesCollections.map { it.totalCount })

        val onePiece = seriesCollections[0]
        assertEquals("One Piece", onePiece.displayName)
        assertEquals(4, onePiece.previewWallpapers.size)
        assertEquals("+23", onePiece.overflowBadgeText)

        val jjk = seriesCollections[1]
        assertEquals(4, jjk.previewWallpapers.size)
        assertEquals("+3", jjk.overflowBadgeText)

        val other = seriesCollections[2]
        assertEquals("Other", other.displayName)
        assertEquals(8, other.totalCount)
        assertEquals(4, other.previewWallpapers.size)
        assertEquals("+5", other.overflowBadgeText)

        // getOtherSeriesWallpapersForDetail aggregates all <6 series, rotates clicked item to 0, leaves seriesName blank
        val clickedBleach2 = repo.catalogUpdates.value.first { it.id == "bl_2" }
        val otherDetail = repo.getOtherSeriesWallpapersForDetail(clickedBleach2)
        assertEquals(StaticCatalogRepository.OTHER_SERIES_KEY, otherDetail.normalizedSeries)
        assertEquals("", otherDetail.seriesName)
        assertTrue(otherDetail.sessionId != 0L)
        assertEquals(0, otherDetail.initialIndex)
        assertEquals(8, otherDetail.items.size)
        assertEquals("bl_2", otherDetail.items.first().id)
        assertEquals("Bleach", otherDetail.items.first().animeSeries)
        assertTrue(otherDetail.items.any { it.animeSeries == "Solo Leveling" })
        assertFalse(otherDetail.items.any { it.normalizedSeries == "onepiece" || it.normalizedSeries == "jujutsukaisen" })
    }

    @Test
    fun `deduplicates wallpapers by imageUrl and thumbnailUrl filename and supports instant RAM pull-to-refresh without cooldown`() = runTest {
        val uniqueNaruto = (1..6).map { idx ->
            val file = if (idx == 1) "HashABC.webp?v=1" else "naruto_0$idx.webp"
            """
            {
              "id": "naruto_$idx",
              "series": "Naruto",
              "seriesKey": "naruto",
              "thumbUrl": "https://cdn.example.com/t/$file",
              "fullUrl": "https://cdn.example.com/f/$file"
            }
            """.trimIndent()
        }
        val extraEntries = listOf(
            """
            {
              "id": "naruto_1_dup_image",
              "series": "Naruto",
              "seriesKey": "naruto",
              "thumbUrl": "https://cdn.example.com/t/unique_t2.webp",
              "fullUrl": "https://cdn.example.com/alt/hashabc.webp?v=2"
            }
            """.trimIndent(),
            """
            {
              "id": "naruto_1_dup_thumb",
              "series": "Naruto",
              "seriesKey": "naruto",
              "thumbUrl": "https://cdn.example.com/alt/hashabc.webp?w=300",
              "fullUrl": "https://cdn.example.com/f/unique_f3.webp"
            }
            """.trimIndent(),
            """
            {
              "id": "bleach_1",
              "series": "Bleach",
              "seriesKey": "bleach",
              "thumbUrl": "https://cdn.example.com/t/bleach_01.webp",
              "fullUrl": "https://cdn.example.com/f/bleach_01.webp"
            }
            """.trimIndent(),
        )
        val rawJson = """{"version":1,"wallpapers":[${(uniqueNaruto + extraEntries).joinToString(",")}]}"""

        val networkCalls = java.util.concurrent.atomic.AtomicInteger(0)
        var nowMs = 1_760_000_000_000L
        val fakeClient = OkHttpClient.Builder()
            .addInterceptor { chain ->
                networkCalls.incrementAndGet()
                okhttp3.Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(rawJson.toResponseBody("application/json".toMediaType()))
                    .build()
            }
            .build()

        val repo = StaticCatalogRepository(
            localCache = InMemoryWallpaperLocalCache(clock = { nowMs }),
            okHttpClient = fakeClient,
            clock = { nowMs },
        )
        repo.fetchWallpapersJson()
        repo.awaitPostProcessingForTest()

        // 2 duplicate pairs removed -> 7 unique wallpapers remain (6 Naruto + 1 Bleach)
        assertEquals(7, repo.catalogUpdates.value.size)
        assertFalse(repo.catalogUpdates.value.any { it.id == "naruto_1_dup_image" || it.id == "naruto_1_dup_thumb" })

        // Naruto (6 items >= 6) stays individual; Bleach (1 item < 6) is grouped into Other at end
        assertEquals(
            listOf("naruto", StaticCatalogRepository.OTHER_SERIES_KEY),
            repo.catalogFacets.value.allSeriesCollections.map { it.normalizedKey },
        )
        val narutoCollection = repo.catalogFacets.value.allSeriesCollections[0]
        assertEquals(6, narutoCollection.totalCount)
        assertEquals(4, narutoCollection.previewWallpapers.size)

        val otherCollection = repo.catalogFacets.value.allSeriesCollections[1]
        assertEquals("Other", otherCollection.displayName)
        assertEquals(1, otherCollection.totalCount)
        assertNull(otherCollection.overflowBadgeText)

        // Pull-to-refresh even 10 minutes later (> 60s cooldown) reshuffles instantaneously from RAM without network
        assertEquals(1, networkCalls.get())
        nowMs += 10L * 60L * 1000L
        val refreshed = repo.getHomePage(filter = WallpaperFilter(), page = 1, forceRefresh = true)
        assertEquals(7, refreshed.items.size)
        assertTrue(refreshed.isFromCache)
        assertEquals(1, networkCalls.get())
    }

    @Test
    fun `interleaveBySeriesRoundRobin prioritizes series with 11 or more wallpapers across Home, Pull-to-Refresh, and Category filter`() = runTest {
        val opRich = (1..12).map { idx ->
            """{"id":"op_$idx","series":"One Piece","seriesKey":"onepiece","category":"Anime","thumbUrl":"https://cdn.example.com/t/op_$idx.webp","fullUrl":"https://cdn.example.com/f/op_$idx.webp"}"""
        }
        val soloRich = (1..11).map { idx ->
            """{"id":"sl_$idx","series":"Solo Leveling","seriesKey":"sololeveling","category":"Anime","thumbUrl":"https://cdn.example.com/t/sl_$idx.webp","fullUrl":"https://cdn.example.com/f/sl_$idx.webp"}"""
        }
        val frierenSmall = (1..10).map { idx ->
            """{"id":"fr_$idx","series":"Frieren","seriesKey":"frieren","category":"Anime","thumbUrl":"https://cdn.example.com/t/fr_$idx.webp","fullUrl":"https://cdn.example.com/f/fr_$idx.webp"}"""
        }
        val bleachSmall = (1..3).map { idx ->
            """{"id":"bl_$idx","series":"Bleach","seriesKey":"bleach","category":"Anime","thumbUrl":"https://cdn.example.com/t/bl_$idx.webp","fullUrl":"https://cdn.example.com/f/bl_$idx.webp"}"""
        }
        val rawJson = """{"version":1,"wallpapers":[${(frierenSmall + bleachSmall + opRich + soloRich).joinToString(",")}]}"""
        val fakeClient = OkHttpClient.Builder()
            .addInterceptor { chain ->
                okhttp3.Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(rawJson.toResponseBody("application/json".toMediaType()))
                    .build()
            }
            .build()

        val repo = StaticCatalogRepository(InMemoryWallpaperLocalCache(), fakeClient)
        repo.fetchWallpapersJson()

        val richKeys = setOf("onepiece", "sololeveling")
        val smallKeys = setOf("frieren", "bleach")

        // 1. Daily Seed Home Feed: all 23 items from >= 11 series appear before the 13 items from <= 10 series
        val homeItems = repo.catalogUpdates.value
        assertEquals(36, homeItems.size)
        assertTrue(homeItems.take(23).all { it.normalizedSeries in richKeys })
        assertTrue(homeItems.drop(23).all { it.normalizedSeries in smallKeys })
        // Round-Robin within Tier 1 alternates between the 2 rich series
        assertEquals(2, homeItems.take(2).map { it.normalizedSeries }.toSet().size)

        // 2. Pull-to-Refresh reshuffle preserves >= 11 priority tier
        val reshuffled = repo.reshuffleForPullToRefresh()
        assertEquals(36, reshuffled.size)
        assertTrue(reshuffled.take(23).all { it.normalizedSeries in richKeys })
        assertTrue(reshuffled.drop(23).all { it.normalizedSeries in smallKeys })

        // 3. Category filter uses interleaveBySeriesRoundRobin and keeps >= 11 series at the top
        val animeCategory = repo.searchRanked(rawQuery = "", categoryFilter = "Anime")
        assertEquals(36, animeCategory.size)
        assertTrue(animeCategory.take(23).all { it.normalizedSeries in richKeys })
        assertTrue(animeCategory.drop(23).all { it.normalizedSeries in smallKeys })
    }

    @Test
    fun `HomeTab AI Art and Rating feeds plus WallpaperColorFilter matrices work as expected`() = runTest {
        assertEquals(
            listOf("Discover", "Artworks", "3D Spatial", "Live", "Double", "Matching", "AI Art", "Rating"),
            com.example.domain.model.HomeTab.entries.map { it.label },
        )
        assertEquals(
            com.example.domain.model.HomeTab.DISCOVER,
            com.example.ui.state.HomeUiState().selectedTab,
        )
        assertFalse(com.example.domain.model.HomeTab.DOUBLE.isComingSoonPlaceholder)
        assertFalse(com.example.domain.model.HomeTab.SPATIAL_3D.isComingSoonPlaceholder)
        assertFalse(com.example.domain.model.HomeTab.MATCHING.isComingSoonPlaceholder)
        assertFalse(com.example.domain.model.HomeTab.DISCOVER.isComingSoonPlaceholder)
        assertFalse(com.example.domain.model.HomeTab.ARTWORKS.isComingSoonPlaceholder)
        assertFalse(com.example.domain.model.HomeTab.AI_ART.isComingSoonPlaceholder)
        assertFalse(com.example.domain.model.HomeTab.RATING.isComingSoonPlaceholder)

        val opItems = (1..5).map { idx ->
            """{"id":"op_$idx","title":"One Piece $idx","series":"One Piece","seriesKey":"onepiece","category":"Anime","thumbUrl":"https://cdn.example.com/t/op_$idx.webp","fullUrl":"https://cdn.example.com/f/op_$idx.webp"}"""
        }
        val aiItems = (1..3).map { idx ->
            """{"id":"ai_$idx","title":"Cyber AI Art $idx","series":"AI Art","seriesKey":"aiart","category":"AI Art","tags":["ai art","neon"],"thumbUrl":"https://cdn.example.com/t/ai_$idx.webp","fullUrl":"https://cdn.example.com/f/ai_$idx.webp"}"""
        }
        val bleachItem = listOf(
            """{"id":"bl_1","title":"Ichigo","series":"Bleach","seriesKey":"bleach","category":"Anime","thumbUrl":"https://cdn.example.com/t/bl_1.webp","fullUrl":"https://cdn.example.com/f/bl_1.webp"}""",
        )
        val rawJson = """{"version":1,"wallpapers":[${(bleachItem + aiItems + opItems).joinToString(",")}]}"""

        val fakeClient = OkHttpClient.Builder()
            .addInterceptor { chain ->
                okhttp3.Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(rawJson.toResponseBody("application/json".toMediaType()))
                    .build()
            }
            .build()

        val repo = StaticCatalogRepository(InMemoryWallpaperLocalCache(), fakeClient)
        repo.fetchWallpapersJson()
        repo.awaitPostProcessingForTest()

        // Artworks Popular Series chip filtering via getSeriesPage
        val onePieceSeriesPage = repo.getSeriesPage(normalizedSeriesKey = "onepiece")
        assertEquals(5, onePieceSeriesPage.items.size)
        assertTrue(onePieceSeriesPage.items.all { it.normalizedSeries == "onepiece" })

        val allSeriesPage = repo.getSeriesPage(normalizedSeriesKey = "")
        assertEquals(9, allSeriesPage.items.size)

        // AI Art tab filters items matching "ai art" / "aiart" and exposes aiArtCoverUrl facet
        val aiPage = repo.getAiArtPage()
        assertEquals(3, aiPage.items.size)
        assertTrue(aiPage.items.all { it.id.startsWith("ai_") })
        assertTrue(repo.catalogFacets.value.aiArtCoverUrl?.contains("/t/ai_") == true)

        // Rating tab sorts largest series first: One Piece (5) -> AI Art (3) -> Bleach (1)
        val ratingPage = repo.getRatingPage()
        assertEquals(9, ratingPage.items.size)
        assertTrue(ratingPage.items.take(5).all { it.normalizedSeries == "onepiece" })
        assertTrue(ratingPage.items.drop(5).take(3).all { it.normalizedSeries == "aiart" })
        assertEquals("bl_1", ratingPage.items.last().id)

        // Zero-latency synchronous RAM snapshots for instant HomeScreen tab switching
        val instantDiscover = repo.getInstantTabPageSnapshot(com.example.domain.model.HomeTab.DISCOVER)
        assertEquals(9, instantDiscover?.items?.size)
        val instantArtworksSeries = repo.getInstantTabPageSnapshot(
            tab = com.example.domain.model.HomeTab.ARTWORKS,
            selectedSeriesKey = "onepiece",
        )
        assertEquals(5, instantArtworksSeries?.items?.size)
        val instantAiArt = repo.getInstantTabPageSnapshot(com.example.domain.model.HomeTab.AI_ART)
        assertEquals(3, instantAiArt?.items?.size)
        assertTrue(instantAiArt?.items?.all { it.id.startsWith("ai_") } == true)
        val instantRating = repo.getInstantTabPageSnapshot(com.example.domain.model.HomeTab.RATING)
        assertEquals(9, instantRating?.items?.size)
        assertTrue(instantRating?.items?.take(5)?.all { it.normalizedSeries == "onepiece" } == true)
        assertEquals("bl_1", instantRating?.items?.last()?.id)

        // Color matrix helper: 4x5 row-major matrix (20 floats) & identity detection
        assertTrue(
            com.example.domain.model.isIdentityWallpaperColorTransform(
                com.example.domain.model.WallpaperColorFilter.ORIGINAL,
                1.0f,
            ),
        )
        assertFalse(
            com.example.domain.model.isIdentityWallpaperColorTransform(
                com.example.domain.model.WallpaperColorFilter.ORIGINAL,
                0.6f,
            ),
        )
        assertFalse(
            com.example.domain.model.isIdentityWallpaperColorTransform(
                com.example.domain.model.WallpaperColorFilter.BW,
                1.0f,
            ),
        )

        val dimOriginal = com.example.domain.model.buildWallpaperColorMatrix(
            com.example.domain.model.WallpaperColorFilter.ORIGINAL,
            0.5f,
        )
        assertEquals(20, dimOriginal.size)
        assertEquals(0.5f, dimOriginal[0], 0.001f)
        assertEquals(0.5f, dimOriginal[6], 0.001f)
        assertEquals(0.5f, dimOriginal[12], 0.001f)
        assertEquals(1.0f, dimOriginal[18], 0.001f)

        val bw = com.example.domain.model.buildWallpaperColorMatrix(
            com.example.domain.model.WallpaperColorFilter.BW,
            1.0f,
        )
        assertEquals(20, bw.size)
        assertEquals(bw[0], bw[5], 0.0001f)
        assertEquals(bw[1], bw[6], 0.0001f)
        assertEquals(bw[2], bw[7], 0.0001f)

        assertEquals(
            listOf("Original", "B&W", "Lordkelvin", "Amaro", "Lomofi", "Xpro2", "Brannan", "Hefe"),
            com.example.domain.model.WallpaperColorFilter.entries.map { it.label },
        )

        com.example.domain.model.WallpaperColorFilter.entries.forEach { preset ->
            val fullMatrix = com.example.domain.model.buildWallpaperColorMatrix(preset, 1.0f)
            assertEquals(20, fullMatrix.size)
            assertEquals(1.0f, fullMatrix[18], 0.0001f)
            val dimMatrix = com.example.domain.model.buildWallpaperColorMatrix(preset, 0.5f)
            assertEquals(20, dimMatrix.size)
            assertEquals(fullMatrix[0] * 0.5f, dimMatrix[0], 0.001f)
        }

        val lordkelvin = com.example.domain.model.buildWallpaperColorMatrix(
            com.example.domain.model.WallpaperColorFilter.LORDKELVIN,
            1.0f,
        )
        assertTrue(lordkelvin[0] > lordkelvin[12])

        val amaro = com.example.domain.model.buildWallpaperColorMatrix(
            com.example.domain.model.WallpaperColorFilter.AMARO,
            1.0f,
        )
        assertTrue(amaro[12] > amaro[0])

        val lomofi = com.example.domain.model.buildWallpaperColorMatrix(
            com.example.domain.model.WallpaperColorFilter.LOMOFI,
            1.0f,
        )
        assertTrue(lomofi[0] > 1.2f)
    }

    @Test
    fun `popularSeries expands to 20 items by topping up highest-count series from catalog without duplicates`() = runTest {
        val jsonPopular = (1..5).joinToString(",") { idx ->
            """{"name":"Top Series idx","seriesKey":"topseriesidx","count":${500 - idx},"thumbUrl":"https://cdn.example.com/t/top_$idx.webp"}"""
        }
        val wallpaperEntries = buildList {
            // Include 5 series already in popularSeries + 20 extra series with descending counts
            for (s in 1..5) {
                add("""{"id":"t_${s}_1","title":"Top $s","series":"Top Series s","seriesKey":"topseriess","category":"Anime","thumbUrl":"https://cdn.example.com/t/top_$s.webp","fullUrl":"https://cdn.example.com/f/top_$s.webp"}""")
            }
            for (extra in 1..20) {
                val count = 25 - extra
                for (i in 1..count) {
                    add("""{"id":"e_${extra}_$i","title":"Extra extra#i","series":"Extra Series extra","seriesKey":"extraseriesextra","category":"Anime","thumbUrl":"https://cdn.example.com/t/e_${extra}_$i.webp","fullUrl":"https://cdn.example.com/f/e_${extra}_$i.webp"}""")
                }
            }
        }
        val rawJson = """{"version":1,"popularSeries":[jsonPopular],"wallpapers":[{wallpaperEntries.joinToString(",")}]}"""

        val fakeClient = OkHttpClient.Builder()
            .addInterceptor { chain ->
                okhttp3.Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(rawJson.toResponseBody("application/json".toMediaType()))
                    .build()
            }
            .build()

        val repo = StaticCatalogRepository(InMemoryWallpaperLocalCache(), fakeClient)
        repo.fetchWallpapersJson()
        repo.awaitPostProcessingForTest()

        val popular = repo.catalogFacets.value.popularSeries
        assertEquals(20, popular.size)
        // First 5 preserved from JSON response
        assertEquals(listOf("topseries1", "topseries2", "topseries3", "topseries4", "topseries5"), popular.take(5).map { it.normalizedKey })
        // Remaining 15 topped up in descending count order without duplicates
        assertEquals("extraseries1", popular[5].normalizedKey)
        assertEquals(24, popular[5].count)
        assertEquals("extraseries15", popular[19].normalizedKey)
        assertEquals(10, popular[19].count)
        assertEquals(20, popular.map { it.normalizedKey }.distinct().size)
    }

    @Test
    fun `DoubleWallpaperRepository handles CDN HTML failover, deduplication, Best sorting, and Okio disk hydration`() = runTest {
        val doubleJson = """
            {
              "version": 1,
              "total": 5,
              "items": [
                {
                  "id": "dbl_light_big",
                  "title": "Skyline Duo",
                  "category": "Anime",
                  "lockThumbUrl": "https://cdn.example.com/t/sky_lock.webp",
                  "homeThumbUrl": "https://cdn.example.com/t/sky_home.webp",
                  "lockFullUrl": "https://cdn.example.com/f/sky_lock.webp",
                  "homeFullUrl": "https://cdn.example.com/f/sky_home.webp",
                  "width": 2160,
                  "height": 3840,
                  "sizeMb": 4.8,
                  "dominantColor": "#DDEEFF",
                  "tone": "light",
                  "addedAt": "2026-11-20"
                },
                {
                  "id": "dbl_dark_mid",
                  "title": "Shadow Blade",
                  "category": "Dark Anime",
                  "lockThumbUrl": "https://cdn.example.com/t/shadow_lock.webp",
                  "homeThumbUrl": "https://cdn.example.com/t/shadow_home.webp",
                  "lockFullUrl": "https://cdn.example.com/f/shadow_lock.webp",
                  "homeFullUrl": "https://cdn.example.com/f/shadow_home.webp",
                  "width": 1080,
                  "height": 1920,
                  "sizeMb": 2.4,
                  "dominantColor": "#111118",
                  "tone": "dark",
                  "addedAt": "2026-11-21"
                },
                {
                  "id": "dbl_dark_4k",
                  "title": "Eclipse Pair",
                  "category": "Cyberpunk",
                  "lockThumbUrl": "https://cdn.example.com/t/eclipse_lock.webp",
                  "homeThumbUrl": "https://cdn.example.com/t/eclipse_home.webp",
                  "lockFullUrl": "https://cdn.example.com/f/eclipse_lock.webp",
                  "homeFullUrl": "https://cdn.example.com/f/eclipse_home.webp",
                  "width": 2160,
                  "height": 3840,
                  "sizeMb": 2.4,
                  "dominantColor": "#090910",
                  "tone": "dark",
                  "addedAt": "2026-11-22"
                },
                {
                  "id": "dbl_dark_heavy",
                  "title": "Crimson Moon",
                  "category": "Anime",
                  "lockThumbUrl": "https://cdn.example.com/t/crimson_lock.webp",
                  "homeThumbUrl": "https://cdn.example.com/t/crimson_home.webp",
                  "lockFullUrl": "https://cdn.example.com/f/crimson_lock.webp",
                  "homeFullUrl": "https://cdn.example.com/f/crimson_home.webp",
                  "width": 1440,
                  "height": 2560,
                  "sizeMb": 5.5,
                  "dominantColor": "#1A050A",
                  "tone": "dark",
                  "addedAt": "2026-11-23"
                },
                {
                  "id": "dbl_dup_lock_file",
                  "title": "Duplicate Lock File",
                  "category": "Anime",
                  "lockThumbUrl": "https://cdn.example.com/t/crimson_lock.webp",
                  "homeThumbUrl": "https://cdn.example.com/t/other_home.webp",
                  "lockFullUrl": "https://other.cdn.com/assets/CRIMSON_LOCK.WEBP?v=2",
                  "homeFullUrl": "https://other.cdn.com/assets/other_home.webp",
                  "width": 2160,
                  "height": 3840,
                  "sizeMb": 9.9,
                  "dominantColor": "#000000",
                  "tone": "dark",
                  "addedAt": "2026-11-24"
                }
              ]
            }
        """.trimIndent()

        var cdnCalls = 0
        var rawCalls = 0
        val failoverClient = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val url = chain.request().url.toString()
                if (url.contains("cdn.jsdelivr.net")) {
                    cdnCalls++
                    // Simulate CDN returning an HTML error page with HTTP 200
                    okhttp3.Response.Builder()
                        .request(chain.request())
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body("<html><body>CDN temporarily unavailable</body></html>".toResponseBody("text/html".toMediaType()))
                        .build()
                } else {
                    rawCalls++
                    okhttp3.Response.Builder()
                        .request(chain.request())
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body(doubleJson.toResponseBody("application/json".toMediaType()))
                        .build()
                }
            }
            .build()

        val tempCacheFile = File.createTempFile("double_catalog_test_", ".json").apply { deleteOnExit() }
        tempCacheFile.delete()

        val repo = com.example.data.repository.DoubleWallpaperRepository(
            cacheFile = tempCacheFile,
            okHttpClient = failoverClient,
        )
        val popular = repo.loadDoubleWallpapers(forceRefresh = true)
        assertEquals(1, cdnCalls)
        assertEquals(1, rawCalls)
        // Deduplication drops dbl_dup_lock_file because lockFullUrl filename matches crimson_lock.webp
        assertEquals(4, popular.size)
        assertTrue(tempCacheFile.exists() && tempCacheFile.length() > 0L)

        // Best sorting: dark tone first -> sizeMb desc -> width*height desc
        val best = repo.bestItems.value
        assertEquals(
            listOf("dbl_dark_heavy", "dbl_dark_4k", "dbl_dark_mid", "dbl_light_big"),
            best.map { it.id },
        )
        assertEquals("Crimson Moon", best.first().title)
        assertEquals(5.5, best.first().sizeMb, 0.001)
        assertEquals("#1A050A", best.first().dominantColor)
        assertEquals("dark", best.first().tone)
        assertEquals("2026-11-23", best.first().addedAt)

        // Second repository instance hydrates directly from disk via Okio BufferedSource with 0 network calls
        var coldStartNetworkCalls = 0
        val offlineClient = OkHttpClient.Builder()
            .addInterceptor { chain ->
                coldStartNetworkCalls++
                throw java.io.IOException("Network should not be called when cache is fresh")
            }
            .build()
        val hydratedRepo = com.example.data.repository.DoubleWallpaperRepository(
            cacheFile = tempCacheFile,
            okHttpClient = offlineClient,
        )
        assertTrue(hydratedRepo.hydrateFromDiskIfNeeded())
        assertTrue(hydratedRepo.isCacheFresh())
        val cachedPopular = hydratedRepo.loadDoubleWallpapers(forceRefresh = false)
        assertEquals(4, cachedPopular.size)
        assertEquals(0, coldStartNetworkCalls)
        assertEquals(
            listOf("dbl_dark_heavy", "dbl_dark_4k", "dbl_dark_mid", "dbl_light_big"),
            hydratedRepo.getItemsForMode(com.example.domain.model.DoubleFilterMode.BEST).map { it.id },
        )
    }

    @Test
    fun `DoubleWallpaperRepository search suggestions prioritize startsWith over contains and search filters title plus tone`() = runTest {
        val doubleJson = """
            {
              "version": 1,
              "total": 4,
              "items": [
                {
                  "id": "d_1",
                  "title": "Shadow Ninja Duo",
                  "category": "Anime",
                  "lockThumbUrl": "https://cdn.example.com/t/d1_l.webp",
                  "homeThumbUrl": "https://cdn.example.com/t/d1_h.webp",
                  "lockFullUrl": "https://cdn.example.com/f/d1_l.webp",
                  "homeFullUrl": "https://cdn.example.com/f/d1_h.webp",
                  "width": 2160,
                  "height": 3840,
                  "sizeMb": 4.0,
                  "dominantColor": "#101018",
                  "tone": "dark",
                  "addedAt": "2026-11-20"
                },
                {
                  "id": "d_2",
                  "title": "Crimson Shadow Pair",
                  "category": "Anime",
                  "lockThumbUrl": "https://cdn.example.com/t/d2_l.webp",
                  "homeThumbUrl": "https://cdn.example.com/t/d2_h.webp",
                  "lockFullUrl": "https://cdn.example.com/f/d2_l.webp",
                  "homeFullUrl": "https://cdn.example.com/f/d2_h.webp",
                  "width": 2160,
                  "height": 3840,
                  "sizeMb": 5.0,
                  "dominantColor": "#FAFAFA",
                  "tone": "light",
                  "addedAt": "2026-11-21"
                },
                {
                  "id": "d_3",
                  "title": "Shadow Monarch 4K",
                  "category": "Anime",
                  "lockThumbUrl": "https://cdn.example.com/t/d3_l.webp",
                  "homeThumbUrl": "https://cdn.example.com/t/d3_h.webp",
                  "lockFullUrl": "https://cdn.example.com/f/d3_l.webp",
                  "homeFullUrl": "https://cdn.example.com/f/d3_h.webp",
                  "width": 2160,
                  "height": 3840,
                  "sizeMb": 6.0,
                  "dominantColor": "#050508",
                  "tone": "dark",
                  "addedAt": "2026-11-22"
                },
                {
                  "id": "d_4",
                  "title": "Neon City Horizon",
                  "category": "Cyberpunk",
                  "lockThumbUrl": "https://cdn.example.com/t/d4_l.webp",
                  "homeThumbUrl": "https://cdn.example.com/t/d4_h.webp",
                  "lockFullUrl": "https://cdn.example.com/f/d4_l.webp",
                  "homeFullUrl": "https://cdn.example.com/f/d4_h.webp",
                  "width": 1440,
                  "height": 2560,
                  "sizeMb": 3.0,
                  "dominantColor": "#0E1A2A",
                  "tone": "dark",
                  "addedAt": "2026-11-23"
                }
              ]
            }
        """.trimIndent()

        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                okhttp3.Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(doubleJson.toResponseBody("application/json".toMediaType()))
                    .build()
            }
            .build()

        val tempCacheFile = File.createTempFile("double_search_test_", ".json").apply { deleteOnExit() }
        tempCacheFile.delete()
        val repo = com.example.data.repository.DoubleWallpaperRepository(
            cacheFile = tempCacheFile,
            okHttpClient = client,
        )
        repo.loadDoubleWallpapers(forceRefresh = true)

        // Autocomplete: startsWith ("Shadow Monarch 4K", "Shadow Ninja Duo") must precede contains ("Crimson Shadow Pair")
        val suggestions = repo.getSearchSuggestions("shad", limit = 8)
        assertEquals(3, suggestions.size)
        assertTrue(suggestions.all { it.type == com.example.domain.model.SearchSuggestionType.TITLE })
        assertTrue(suggestions[0].label.startsWith("Shadow"))
        assertTrue(suggestions[1].label.startsWith("Shadow"))
        assertEquals("Crimson Shadow Pair", suggestions[2].label)

        // Multi-token AND search combining title token + tone ("shadow dark")
        val bestDarkShadows = repo.searchDoubleWallpapers("shadow dark", com.example.domain.model.DoubleFilterMode.BEST)
        assertEquals(listOf("d_3", "d_1"), bestDarkShadows.map { it.id })

        val lightShadows = repo.searchDoubleWallpapers("shadow light", com.example.domain.model.DoubleFilterMode.BEST)
        assertEquals(listOf("d_2"), lightShadows.map { it.id })
    }

    @Test
    fun `StaticCatalogRepository prioritizes Series then Tag then Title suggestions and scopes AI Art search strictly to AI Art`() = runTest {
        val rawJson = """
            {
              "version": 1,
              "total": 4,
              "wallpapers": [
                {
                  "id": "st_1",
                  "title": "Cyber Samurai Ronin",
                  "series": "Cyberpunk Edgerunners",
                  "seriesKey": "cyberpunkedgerunners",
                  "category": "Anime",
                  "tags": ["neon", "cyberblade"],
                  "searchKey": "cyberpunk edgerunners anime neon cyberblade cyber samurai ronin",
                  "thumbUrl": "https://cdn.example.com/t/st1.webp",
                  "fullUrl": "https://cdn.example.com/f/st1.webp",
                  "width": 2160,
                  "height": 3840
                },
                {
                  "id": "st_2",
                  "title": "Cyber Girl Night City",
                  "series": "Original",
                  "seriesKey": "original",
                  "category": "Anime",
                  "tags": ["cybercity", "dark"],
                  "searchKey": "original anime cybercity dark cyber girl night city",
                  "thumbUrl": "https://cdn.example.com/t/st2.webp",
                  "fullUrl": "https://cdn.example.com/f/st2.webp",
                  "width": 2160,
                  "height": 3840
                },
                {
                  "id": "ai_1",
                  "title": "Cyber Angel AI Vision",
                  "series": "Cyber Dreamscape",
                  "seriesKey": "cyberdreamscape",
                  "category": "AI Art",
                  "tags": ["cyberai", "midjourney"],
                  "searchKey": "cyber dreamscape ai art cyberai midjourney cyber angel ai vision",
                  "thumbUrl": "https://cdn.example.com/t/ai1.webp",
                  "fullUrl": "https://cdn.example.com/f/ai1.webp",
                  "width": 2160,
                  "height": 3840
                },
                {
                  "id": "ai_2",
                  "title": "Sakura Shrine Synth",
                  "series": "AI Visions",
                  "seriesKey": "aivisions",
                  "category": "AI Art",
                  "tags": ["sakura", "synthwave"],
                  "searchKey": "ai visions ai art sakura synthwave sakura shrine synth",
                  "thumbUrl": "https://cdn.example.com/t/ai2.webp",
                  "fullUrl": "https://cdn.example.com/f/ai2.webp",
                  "width": 2160,
                  "height": 3840
                }
              ]
            }
        """.trimIndent()

        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                okhttp3.Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(rawJson.toResponseBody("application/json".toMediaType()))
                    .build()
            }
            .build()

        val repo = StaticCatalogRepository(InMemoryWallpaperLocalCache(), client)
        repo.fetchWallpapersJson(forceRefresh = true)
        repo.awaitPostProcessingForTest()

        // Static suggestions strictly follow Series -> Tag -> Title order
        val staticSuggestions = repo.getSearchSuggestions("cyber", limit = 8)
        assertTrue(staticSuggestions.isNotEmpty())
        val typesOrder = staticSuggestions.map { it.type }
        val firstTagIdx = typesOrder.indexOf(com.example.domain.model.SearchSuggestionType.TAG)
        val firstTitleIdx = typesOrder.indexOf(com.example.domain.model.SearchSuggestionType.TITLE)
        assertEquals(com.example.domain.model.SearchSuggestionType.SERIES, typesOrder.first())
        assertTrue(firstTagIdx > 0)
        assertTrue(firstTitleIdx > firstTagIdx)

        // AI Art suggestions and search must ONLY return AI Art items
        val aiSuggestions = repo.getAiArtSearchSuggestions("cyber", limit = 8)
        assertTrue(aiSuggestions.isNotEmpty())
        assertTrue(aiSuggestions.none { it.label.equals("Cyberpunk Edgerunners", ignoreCase = true) })
        assertTrue(aiSuggestions.any { it.label == "Cyber Dreamscape" })

        val aiResults = repo.searchAiArt("cyber")
        assertEquals(listOf("ai_1"), aiResults.map { it.id })
    }

    @Test
    fun `MatchingWallpaperRepository supports real CDN schema, HTML failover, Okio disk hydration, 5 precomputed tag tabs with phoneCount fallback, and search`() = runTest {
        val matchingJson = """
            {
              "version": 1,
              "updatedAt": "2026-11-28T06:00:00Z",
              "total": 5,
              "filterTags": ["hot", "new", "couple", "2_friends", "3_friends"],
              "wallpapers": [
                {
                  "id": "m_couple_hot",
                  "title": "Crimson Eclipse Couple",
                  "category": "Anime",
                  "tags": ["hot", "couple"],
                  "phoneCount": 2,
                  "images": [
                    {"thumbUrl": "https://cdn.example.com/t/c1.webp", "fullUrl": "https://cdn.example.com/f/c1.webp"},
                    {"thumbUrl": "https://cdn.example.com/t/c2.webp", "fullUrl": "https://cdn.example.com/f/c2.webp"}
                  ],
                  "width": 2160,
                  "height": 3840,
                  "sizeMb": 2.4,
                  "dominantColor": "#E51C44",
                  "tone": "dark",
                  "addedAt": "2026-11-24"
                },
                {
                  "id": "m_two_new",
                  "title": "Shadow Duo Besties",
                  "category": "Anime",
                  "tags": ["new"],
                  "phoneCount": 2,
                  "images": [
                    {"thumbUrl": "https://cdn.example.com/t/f1.webp", "fullUrl": "https://cdn.example.com/f/f1.webp"},
                    {"thumbUrl": "https://cdn.example.com/t/f2.webp", "fullUrl": "https://cdn.example.com/f/f2.webp"}
                  ],
                  "width": 2160,
                  "height": 3840,
                  "sizeMb": 1.9,
                  "dominantColor": "#223344",
                  "tone": "dark",
                  "addedAt": "2026-11-28"
                },
                {
                  "id": "m_three_hot",
                  "title": "Tokyo Night Squad",
                  "category": "Anime",
                  "tags": ["hot"],
                  "phoneCount": 3,
                  "images": [
                    {"thumbUrl": "https://cdn.example.com/t/t1.webp", "fullUrl": "https://cdn.example.com/f/t1.webp"},
                    {"thumbUrl": "https://cdn.example.com/t/t2.webp", "fullUrl": "https://cdn.example.com/f/t2.webp"},
                    {"thumbUrl": "https://cdn.example.com/t/t3.webp", "fullUrl": "https://cdn.example.com/f/t3.webp"}
                  ],
                  "width": 2160,
                  "height": 3840,
                  "sizeMb": 3.5,
                  "dominantColor": "#112233",
                  "tone": "dark",
                  "addedAt": "2026-11-26"
                },
                {
                  "id": "m_invalid_single",
                  "title": "Broken Single Part",
                  "category": "Anime",
                  "tags": ["hot", "couple"],
                  "phoneCount": 1,
                  "images": [
                    {"thumbUrl": "https://cdn.example.com/t/s1.webp", "fullUrl": "https://cdn.example.com/f/s1.webp"}
                  ],
                  "addedAt": "2026-11-29"
                }
              ]
            }
        """.trimIndent()

        var cdnCalls = 0
        var rawCalls = 0
        val failoverClient = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val url = chain.request().url.toString()
                if (url.contains("cdn.jsdelivr.net")) {
                    cdnCalls++
                    okhttp3.Response.Builder()
                        .request(chain.request())
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body("<html><body>Not Ready</body></html>".toResponseBody("text/html".toMediaType()))
                        .build()
                } else {
                    rawCalls++
                    okhttp3.Response.Builder()
                        .request(chain.request())
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body(matchingJson.toResponseBody("application/json".toMediaType()))
                        .build()
                }
            }
            .build()

        val tempCache = File.createTempFile("matching_catalog_test_", ".json").apply { deleteOnExit() }
        tempCache.delete()

        val repo = com.example.data.repository.MatchingWallpaperRepository(
            cacheFile = tempCache,
            okHttpClient = failoverClient,
        )
        val loaded = repo.loadMatchingWallpapers(forceRefresh = true)
        assertEquals(1, cdnCalls)
        assertEquals(1, rawCalls)
        // Drops invalid 1-image entry and maps images -> Phone 1 / Phone 2 / Phone 3
        assertEquals(3, loaded.size)
        assertEquals(
            listOf("Phone 1", "Phone 2", "Phone 3"),
            repo.findById("m_three_hot")?.parts?.map { it.label },
        )
        assertTrue(tempCache.exists() && tempCache.length() > 0L)

        // 5 Precomputed Filter Tabs (including phoneCount fallback for 2_friends & 3_friends)
        assertEquals(
            setOf("m_couple_hot", "m_three_hot"),
            repo.getItemsForFilter(com.example.domain.model.MatchingFilterTab.HOT).map { it.id }.toSet(),
        )
        assertEquals(
            listOf("m_two_new"),
            repo.getItemsForFilter(com.example.domain.model.MatchingFilterTab.NEW).map { it.id },
        )
        assertEquals(
            listOf("m_couple_hot"),
            repo.getItemsForFilter(com.example.domain.model.MatchingFilterTab.COUPLE).map { it.id },
        )
        assertEquals(
            listOf("m_two_new"),
            repo.getItemsForFilter(com.example.domain.model.MatchingFilterTab.TWO_FRIENDS).map { it.id },
        )
        assertEquals(
            listOf("m_three_hot"),
            repo.getItemsForFilter(com.example.domain.model.MatchingFilterTab.THREE_FRIENDS).map { it.id },
        )

        // Autocomplete & search strictly over Matching title + groupType/tags
        val groupSuggestions = repo.getSearchSuggestions("3 fr", limit = 8)
        assertTrue(groupSuggestions.any { it.label == "3 Friends" })
        val titleSuggestions = repo.getSearchSuggestions("crimson", limit = 8)
        assertEquals(listOf("Crimson Eclipse Couple"), titleSuggestions.map { it.label })

        val searchByGroup = repo.searchMatchingWallpapers("3 friends", com.example.domain.model.MatchingFilterTab.HOT)
        assertEquals(listOf("m_three_hot"), searchByGroup.map { it.id })
        val searchByTitle = repo.searchMatchingWallpapers("shadow besties", com.example.domain.model.MatchingFilterTab.HOT)
        assertEquals(listOf("m_two_new"), searchByTitle.map { it.id })

        // Cold-start Okio disk hydration with 0 network calls
        var offlineCalls = 0
        val offlineClient = OkHttpClient.Builder()
            .addInterceptor {
                offlineCalls++
                throw IOException("Should not call network when disk cache is fresh")
            }
            .build()
        val hydratedRepo = com.example.data.repository.MatchingWallpaperRepository(
            cacheFile = tempCache,
            okHttpClient = offlineClient,
        )
        assertTrue(hydratedRepo.hydrateFromDiskIfNeeded())
        assertEquals(3, hydratedRepo.loadMatchingWallpapers(forceRefresh = false).size)
        assertEquals(0, offlineCalls)
    }

    @Test
    fun `MatchingWallpaperRepository returns empty list without mock data when remote JSON returns 404`() = runTest {
        val notFoundClient = OkHttpClient.Builder()
            .addInterceptor { chain ->
                okhttp3.Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(404)
                    .message("Not Found")
                    .body("404: Not Found".toResponseBody("text/plain".toMediaType()))
                    .build()
            }
            .build()

        val matchingRepo = com.example.data.repository.MatchingWallpaperRepository(
            localCache = InMemoryWallpaperLocalCache(),
            okHttpClient = notFoundClient,
        )
        val result = matchingRepo.loadMatchingWallpapers(forceRefresh = true)
        assertTrue(result.isEmpty())
        assertTrue(matchingRepo.getItemsForFilter(com.example.domain.model.MatchingFilterTab.HOT).isEmpty())
        assertTrue(matchingRepo.getItemsForFilter(com.example.domain.model.MatchingFilterTab.COUPLE).isEmpty())
        assertTrue(matchingRepo.getItemsForFilter(com.example.domain.model.MatchingFilterTab.THREE_FRIENDS).isEmpty())
    }

    @Test
    fun `SidebarCategoryOrder keeps Anime first inserts dynamic JSON categories second and preserves BASE_CATEGORIES`() {
        val ordered = com.example.ui.components.SidebarCategoryOrder.buildOrderedCategories(
            staticCategories = mapOf(
                "All" to 999,
                "Anime" to 420,
                "Cars" to 35,
                "GTA 6" to 18,
                "Christmas" to 42,
                "sci-fi" to 12,
            ),
            liveCategories = mapOf(
                "Anime" to 80,
                "GTA 6" to 7,
                "Cyberpunk 2077" to 10,
                "Games" to 25,
            ),
        )

        // 1. Anime is ALWAYS index 0 with merged static + live count
        assertEquals("Anime", ordered[0].name)
        assertEquals(500, ordered[0].count)
        assertFalse(ordered[0].isDynamicFromJson)

        // 2. Dynamic JSON categories NOT in BASE_CATEGORIES are inserted immediately at #2 right after Anime
        //    Sorted by count descending: Christmas (42), GTA 6 (18+7=25), Cyberpunk 2077 (10)
        assertEquals("Christmas", ordered[1].name)
        assertEquals(42, ordered[1].count)
        assertTrue(ordered[1].isDynamicFromJson)

        assertEquals("GTA 6", ordered[2].name)
        assertEquals(25, ordered[2].count)
        assertTrue(ordered[2].isDynamicFromJson)

        assertEquals("Cyberpunk 2077", ordered[3].name)
        assertEquals(10, ordered[3].count)
        assertTrue(ordered[3].isDynamicFromJson)

        // 3. Remaining BASE_CATEGORIES follow in exact canonical order, case-insensitively deduplicated
        val remainingNames = ordered.drop(4).map { it.name }
        assertEquals(
            listOf(
                "Cars",
                "Games",
                "Sci-Fi",
                "City",
                "Nature",
                "Cute",
                "Abstract",
                "Comics",
                "Lifestyle",
                "TV & Movies",
            ),
            remainingNames,
        )
        assertEquals(12, ordered.first { it.name == "Sci-Fi" }.count)
        assertTrue(ordered.none { it.name.equals("All", ignoreCase = true) })

        // 4. Verify upgraded UserSettings defaults
        val defaults = com.example.data.local.UserSettings()
        assertFalse(defaults.wifiOnlyDownloads)
        assertTrue(defaults.useKuroDirectInstaller)
        assertTrue(defaults.pushNotificationsEnabled)
    }

    @Test
    fun `SpatialWallpaperRepository loads real 3D Spatial CDN with GitHub Raw failover, Okio disk cache, title and tags search, and no static mock fallback`() = runTest {
        assertEquals(
            "https://cdn.jsdelivr.net/gh/datdam2407/kuro-wallpaper-data@main/3d_spatial_wallpapers_v1.json",
            com.example.data.repository.SpatialWallpaperRepository.CDN_URL,
        )
        assertEquals(
            "https://raw.githubusercontent.com/datdam2407/kuro-wallpaper-data/main/3d_spatial_wallpapers_v1.json",
            com.example.data.repository.SpatialWallpaperRepository.FALLBACK_URL,
        )
        assertEquals(
            "spatial_3d_catalog_cache_v1.json",
            com.example.data.repository.SpatialWallpaperRepository.DEFAULT_DISK_CACHE_FILE_NAME,
        )

        val spatialJson = """
            {
              "version": 1,
              "updatedAt": "2026-11-28T07:00:00Z",
              "total": 2,
              "wallpapers": [
                {
                  "id": "sp_gojo_01",
                  "title": "Gojo Infinity Depth",
                  "category": "Anime",
                  "tags": ["gojo", "jujutsu", "neon"],
                  "thumbUrl": "https://cdn.example.com/t/gojo_3d.webp",
                  "fullUrl": "https://cdn.example.com/f/gojo_3d.webp",
                  "depthMapUrl": "https://cdn.example.com/d/gojo_depth.png",
                  "previewVideoUrl": null,
                  "width": 2160,
                  "height": 3840,
                  "sizeMb": 4.2,
                  "dominantColor": "#101830",
                  "tone": "dark",
                  "addedAt": "2026-11-28"
                },
                {
                  "id": "sp_cyber_02",
                  "title": "Neon Tokyo Rooftop",
                  "thumbUrl": "https://cdn.example.com/t/tokyo_3d.webp",
                  "fullUrl": "https://cdn.example.com/f/tokyo_3d.webp",
                  "tags": ["cyberpunk", "neon", "city"]
                }
              ]
            }
        """.trimIndent()

        var cdnCalls = 0
        var rawCalls = 0
        val failoverClient = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val url = chain.request().url.toString()
                if (url.contains("cdn.jsdelivr.net")) {
                    cdnCalls++
                    okhttp3.Response.Builder()
                        .request(chain.request())
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body("<html><body>CDN Edge Error</body></html>".toResponseBody("text/html".toMediaType()))
                        .build()
                } else {
                    rawCalls++
                    okhttp3.Response.Builder()
                        .request(chain.request())
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body(spatialJson.toResponseBody("application/json".toMediaType()))
                        .build()
                }
            }
            .build()

        val tempCacheFile = File.createTempFile("spatial_3d_catalog_test_", ".json").apply { deleteOnExit() }
        tempCacheFile.delete()

        val repo = com.example.data.repository.SpatialWallpaperRepository(
            cacheFile = tempCacheFile,
            okHttpClient = failoverClient,
        )
        val loaded = repo.loadSpatialWallpapers(forceRefresh = true)
        assertEquals(1, cdnCalls)
        assertEquals(1, rawCalls)
        assertEquals(2, loaded.size)
        assertTrue(loaded[0].hasDepthMap)
        assertFalse(loaded[1].hasDepthMap)
        assertEquals("spatial_sp_gojo_01", loaded[0].toAppWallpaper().id)
        assertTrue(tempCacheFile.exists() && tempCacheFile.length() > 0L)

        // Autocomplete & search by title and tags
        val suggestions = repo.getSearchSuggestions("neon", limit = 8)
        assertTrue(suggestions.any { it.label == "Neon Tokyo Rooftop" })
        assertTrue(suggestions.any { it.label == "#neon" && it.count == 2 })

        val byTag = repo.searchSpatialWallpapers("#jujutsu")
        assertEquals(listOf("sp_gojo_01"), byTag.map { it.id })

        val byTitleAndTag = repo.searchSpatialWallpapers("tokyo cyberpunk")
        assertEquals(listOf("sp_cyber_02"), byTitleAndTag.map { it.id })

        // Warm Okio disk hydration makes 0 network calls
        var offlineCalls = 0
        val offlineClient = OkHttpClient.Builder()
            .addInterceptor {
                offlineCalls++
                throw java.io.IOException("Should hydrate from disk cache")
            }
            .build()
        val hydratedRepo = com.example.data.repository.SpatialWallpaperRepository(
            cacheFile = tempCacheFile,
            okHttpClient = offlineClient,
        )
        assertTrue(hydratedRepo.hydrateFromDiskIfNeeded())
        assertEquals(2, hydratedRepo.loadSpatialWallpapers(forceRefresh = false).size)
        assertEquals(0, offlineCalls)

        // When remote returns 404, repository returns empty list (no mock fallback) and writes no cache
        val notFoundClient = OkHttpClient.Builder()
            .addInterceptor { chain ->
                okhttp3.Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(404)
                    .message("Not Found")
                    .body("404: Not Found".toResponseBody("text/plain".toMediaType()))
                    .build()
            }
            .build()
        val emptyCacheFile = File.createTempFile("spatial_3d_empty_test_", ".json").apply { deleteOnExit() }
        emptyCacheFile.delete()
        val emptyRepo = com.example.data.repository.SpatialWallpaperRepository(
            cacheFile = emptyCacheFile,
            okHttpClient = notFoundClient,
        )
        val emptyResult = emptyRepo.loadSpatialWallpapers(forceRefresh = true)
        assertTrue(emptyResult.isEmpty())
        assertFalse(emptyCacheFile.exists())
    }

    @Test
    fun `interleaveDiscoverFeed mixes Live, 3D Spatial, and AI Art every 5 Artworks without duplicates`() {
        fun makeWallpaper(id: String, isLive: Boolean = false) = com.example.domain.model.AppWallpaper(
            id = id,
            title = "Title $id",
            animeSeries = "Anime",
            category = "Anime",
            width = 2160,
            height = 3840,
            imageUrl = "https://cdn.example.com/$id.webp",
            thumbnailUrl = "https://cdn.example.com/$id.webp",
            isLive = isLive,
        )

        val artworks = (1..10).map { makeWallpaper("art_$it") }
        val liveItems = (1..4).map { makeWallpaper("live_$it", isLive = true) }
        val spatialItems = (1..4).map { makeWallpaper("spatial_$it") }
        // Include one overlapping artwork id to confirm deduplication
        val aiArtItems = listOf(makeWallpaper("art_1"), makeWallpaper("ai_1"), makeWallpaper("ai_2"))

        val mixed = com.example.ui.state.interleaveDiscoverFeed(
            artworks = artworks,
            liveItems = liveItems,
            spatialItems = spatialItems,
            aiArtItems = aiArtItems,
            interval = 5,
            pageOffset = 0,
        )

        // 10 artworks + 2*(live + spatial + ai) = 16 unique items
        assertEquals(16, mixed.size)
        assertEquals(mixed.size, mixed.map { it.id }.distinct().size)
        assertEquals("art_5", mixed[4].id)
        assertEquals("live_1", mixed[5].id)
        assertTrue(mixed[5].isLive)
        assertEquals("spatial_1", mixed[6].id)
        assertEquals("ai_1", mixed[7].id)
        assertEquals("live_2", mixed[13].id)
        assertEquals("spatial_2", mixed[14].id)
        assertEquals("ai_2", mixed[15].id)
    }

    @Test
    fun `FileWallpaperLocalCache saveFromSourceValidated preserves existing cache file when stream fails validation`() = runTest {
        val tempFile = File.createTempFile("validated_cache_test_", ".json")
        try {
            val goodJson = """{"version":1,"wallpapers":[{"id":"good_1","fullUrl":"https://cdn.example.com/1.webp"}]}"""
            tempFile.writeText(goodJson, Charsets.UTF_8)
            val cache = FileWallpaperLocalCache(tempFile)

            // Truncated JSON starts with `{` (passes peek check) but fails structural validator
            val truncatedSource = okio.Buffer().writeUtf8("""{"version":1,"wallpapers":[{"id":"broken_""")
            val badResult = cache.saveFromSourceValidated(truncatedSource) { candidateFile ->
                val text = candidateFile.readText(Charsets.UTF_8)
                text.takeIf { it.trimEnd().endsWith("}") }
            }

            assertNull(badResult)
            assertEquals(goodJson, tempFile.readText(Charsets.UTF_8))
            assertFalse(File(tempFile.parentFile, "${tempFile.name}.stream.tmp").exists())

            // Valid stream passes validator and atomically replaces tempFile
            val updatedJson = """{"version":2,"wallpapers":[{"id":"good_2","fullUrl":"https://cdn.example.com/2.webp"}]}"""
            val validSource = okio.Buffer().writeUtf8(updatedJson)
            val goodResult = cache.saveFromSourceValidated(validSource) { candidateFile ->
                val text = candidateFile.readText(Charsets.UTF_8)
                text.takeIf { it.trimEnd().endsWith("}") }
            }

            assertEquals(updatedJson, goodResult)
            assertEquals(updatedJson, tempFile.readText(Charsets.UTF_8))
        } finally {
            tempFile.delete()
        }
    }

    @Test
    fun `favorite round-trip preserves Double category, tags, and Live previewVideoUrl and classifies isDoubleFavorite without double_ prefix`() = runTest {
        val dao = FakeWallpaperDao()
        val repo = WallpaperRepository(
            redditApi = emptyReddit,
            wallpaperDao = dao,
        )

        val doubleWithoutPrefix = com.example.domain.model.AppWallpaper(
            id = "pair_gojo_geto_custom_01",
            title = "Gojo & Geto Lock/Home Set",
            animeSeries = "Jujutsu Kaisen",
            category = "Double",
            imageUrl = "https://cdn.example.com/double/gojo_lock.webp",
            thumbnailUrl = "https://cdn.example.com/double/gojo_thumb.webp",
            isLive = false,
            width = 1440,
            height = 3200,
            source = "R2",
            tags = listOf("double", "lockscreen", "homescreen"),
        )

        val liveWithPreviewUrl = com.example.domain.model.AppWallpaper(
            id = "live_sukuna_shrine_01",
            title = "Malevolent Shrine Live",
            animeSeries = "Jujutsu Kaisen",
            category = "Live",
            imageUrl = "https://cdn.example.com/live/sukuna_thumb.webp",
            thumbnailUrl = "https://cdn.example.com/live/sukuna_thumb.webp",
            videoUrl = "https://cdn.example.com/live/sukuna_full.mp4",
            previewVideoUrl = "https://cdn.example.com/live/sukuna_preview.mp4",
            isLive = true,
            width = 1080,
            height = 1920,
            source = "R2",
            tags = listOf("live", "sukuna", "domain"),
        )

        assertTrue(repo.toggleFavorite(doubleWithoutPrefix))
        assertTrue(repo.toggleFavorite(liveWithPreviewUrl))

        val savedFavorites = repo.observeFavorites().first()
        assertEquals(2, savedFavorites.size)

        val restoredDouble = savedFavorites.first { it.id == "pair_gojo_geto_custom_01" }
        assertEquals("Double", restoredDouble.category)
        assertEquals(listOf("double", "lockscreen", "homescreen"), restoredDouble.tags)
        assertFalse(restoredDouble.id.startsWith("double_"))
        assertTrue(com.example.ui.screens.isDoubleFavorite(restoredDouble))
        assertTrue(
            com.example.ui.screens.isDoubleFavorite(
                restoredDouble.copy(category = "Anime"),
            ),
        )

        val restoredLive = savedFavorites.first { it.id == "live_sukuna_shrine_01" }
        assertTrue(restoredLive.isLive)
        assertEquals("https://cdn.example.com/live/sukuna_full.mp4", restoredLive.videoUrl)
        assertEquals("https://cdn.example.com/live/sukuna_preview.mp4", restoredLive.previewVideoUrl)
        assertEquals(listOf("live", "sukuna", "domain"), restoredLive.tags)
    }

    @Test
    fun `KuroWallDatabase MIGRATION_3_4 adds extraUrlsCsv column to favorite_wallpapers without destructive fallback`() {
        val migration = com.example.data.local.KuroWallDatabase.MIGRATION_3_4
        assertEquals(3, migration.startVersion)
        assertEquals(4, migration.endVersion)

        val executedSql = mutableListOf<String>()
        val dbProxy = java.lang.reflect.Proxy.newProxyInstance(
            androidx.sqlite.db.SupportSQLiteDatabase::class.java.classLoader,
            arrayOf(androidx.sqlite.db.SupportSQLiteDatabase::class.java),
        ) { _, method, args ->
            if (method.name == "execSQL" && args != null && args.isNotEmpty()) {
                executedSql += args[0] as String
            }
            null
        } as androidx.sqlite.db.SupportSQLiteDatabase

        migration.migrate(dbProxy)

        assertEquals(
            listOf("ALTER TABLE favorite_wallpapers ADD COLUMN extraUrlsCsv TEXT NOT NULL DEFAULT ''"),
            executedSql,
        )
    }

    @Test
    fun `favorite round-trip persists and restores extraUrlsCsv for Double and 3-phone Matching sets`() = runTest {
        val dao = FakeWallpaperDao()
        val repo = WallpaperRepository(
            redditApi = emptyReddit,
            wallpaperDao = dao,
        )

        val doubleItem = com.example.domain.model.DoubleWallpaperItem(
            id = "double_sung_jinwoo_07",
            title = "Sung Jin-Woo Arise Pair",
            category = "Anime",
            series = "Solo Leveling",
            lockThumbUrl = "https://cdn.example.com/double/lock_thumb.webp",
            homeThumbUrl = "https://cdn.example.com/double/home_thumb.webp",
            lockFullUrl = "https://cdn.example.com/double/lock_full.webp",
            homeFullUrl = "https://cdn.example.com/double/home_full.webp",
        )

        val matchingItem = com.example.domain.model.MatchingWallpaperItem(
            id = "trio_jjk_03",
            title = "JJK First Years Trio",
            groupType = "3_friends",
            isHot = true,
            addedAt = "2026-04-20",
            parts = listOf(
                com.example.domain.model.MatchingPart(
                    label = "Phone 1",
                    thumbUrl = "https://cdn.example.com/match/p1_thumb.webp",
                    fullUrl = "https://cdn.example.com/match/p1_full.webp",
                ),
                com.example.domain.model.MatchingPart(
                    label = "Phone 2",
                    thumbUrl = "https://cdn.example.com/match/p2_thumb.webp",
                    fullUrl = "https://cdn.example.com/match/p2_full.webp",
                ),
                com.example.domain.model.MatchingPart(
                    label = "Phone 3",
                    thumbUrl = "https://cdn.example.com/match/p3_thumb.webp",
                    fullUrl = "https://cdn.example.com/match/p3_full.webp",
                ),
            ),
            tags = listOf("hot", "3_friends"),
        )

        assertTrue(repo.toggleFavorite(doubleItem.toFavoriteWallpaper()))
        assertTrue(repo.toggleFavorite(matchingItem.toFavoriteWallpaper()))

        val restored = repo.observeFavorites().first()
        assertEquals(2, restored.size)

        // Verify Double convention: category="Double", thumbnailUrl=lockThumbUrl, imageUrl=lockFullUrl, extraUrlsCsv="homeThumbUrl|homeFullUrl"
        val savedDouble = restored.first { it.id == "double_sung_jinwoo_07" }
        assertEquals("Double", savedDouble.category)
        assertEquals(doubleItem.lockThumbUrl, savedDouble.thumbnailUrl)
        assertEquals(doubleItem.lockFullUrl, savedDouble.imageUrl)
        assertEquals(
            "doubleItem.homeThumbUrl|{doubleItem.homeFullUrl}",
            savedDouble.extraUrlsCsv,
        )
        assertTrue(com.example.ui.screens.isDoubleFavorite(savedDouble))
        val reconstructedDouble = com.example.domain.model.DoubleWallpaperItem.fromFavoriteWallpaper(savedDouble)
        assertEquals(doubleItem.lockThumbUrl, reconstructedDouble?.lockThumbUrl)
        assertEquals(doubleItem.lockFullUrl, reconstructedDouble?.lockFullUrl)
        assertEquals(doubleItem.homeThumbUrl, reconstructedDouble?.homeThumbUrl)
        assertEquals(doubleItem.homeFullUrl, reconstructedDouble?.homeFullUrl)

        // Verify Matching convention: category="Matching", parts[0] in thumb/image, remaining in extraUrlsCsv="p2Thumb::p2Full|p3Thumb::p3Full"
        val savedMatching = restored.first { it.id == "matching_trio_jjk_03" }
        assertEquals("Matching", savedMatching.category)
        assertEquals("https://cdn.example.com/match/p1_thumb.webp", savedMatching.thumbnailUrl)
        assertEquals("https://cdn.example.com/match/p1_full.webp", savedMatching.imageUrl)
        assertEquals(
            "https://cdn.example.com/match/p2_thumb.webp::https://cdn.example.com/match/p2_full.webp|" +
                    "https://cdn.example.com/match/p3_thumb.webp::https://cdn.example.com/match/p3_full.webp",
            savedMatching.extraUrlsCsv,
        )
        assertTrue(com.example.ui.screens.isMatchingFavorite(savedMatching))
        val parsedParts = com.example.domain.model.MatchingWallpaperItem.parsePartsFromFavorite(savedMatching)
        assertEquals(3, parsedParts.size)
        assertEquals("https://cdn.example.com/match/p1_thumb.webp", parsedParts[0].thumbUrl)
        assertEquals("https://cdn.example.com/match/p2_thumb.webp", parsedParts[1].thumbUrl)
        assertEquals("https://cdn.example.com/match/p2_full.webp", parsedParts[1].fullUrl)
        assertEquals("https://cdn.example.com/match/p3_thumb.webp", parsedParts[2].thumbUrl)
        assertEquals("https://cdn.example.com/match/p3_full.webp", parsedParts[2].fullUrl)
        val reconstructedMatching = com.example.domain.model.MatchingWallpaperItem.fromFavoriteWallpaper(savedMatching)
        assertEquals("trio_jjk_03", reconstructedMatching?.id)
        assertEquals(3, reconstructedMatching?.parts?.size)
    }

    @Test
    fun aiWallpaperRepository_failsOverFromHtmlCdnToGithubRaw_mapsFields_andSearches() = kotlinx.coroutines.runBlocking {
        val sampleJson = """
            {
              "version": 1,
              "updatedAt": "2026-04-20T00:00:00Z",
              "total": 3,
              "wallpapers": [
                {
                  "id": "ai_001",
                  "title": "Cyberpunk Shrine Neon",
                  "category": "AI",
                  "thumbUrl": "https://pub-xxx.r2.dev/ai/t/ai_001.webp",
                  "fullUrl": "https://pub-xxx.r2.dev/ai/f/ai_001.webp",
                  "width": 1440,
                  "height": 2560,
                  "sizeMb": 2.4,
                  "dominantColor": "#1A1025",
                  "tone": "purple",
                  "addedAt": "2026-04-20"
                },
                {
                  "id": "ai_001",
                  "title": "Duplicate Should Be Dropped",
                  "category": "AI",
                  "thumbUrl": "https://pub-xxx.r2.dev/ai/t/ai_001_dup.webp",
                  "fullUrl": "https://pub-xxx.r2.dev/ai/f/ai_001_dup.webp"
                },
                {
                  "id": "ai_002",
                  "title": "Sakura Moonlight Samurai",
                  "category": "AI",
                  "thumbUrl": "https://pub-xxx.r2.dev/ai/t/ai_002.webp",
                  "fullUrl": "https://pub-xxx.r2.dev/ai/f/ai_002.webp",
                  "width": 1080,
                  "height": 1920,
                  "sizeMb": 1.8,
                  "dominantColor": "#F472B6",
                  "tone": "pink",
                  "addedAt": "2026-04-20"
                }
              ]
            }
        """.trimIndent()

        val requestedUrls = mutableListOf<String>()
        val client = okhttp3.OkHttpClient.Builder()
            .addInterceptor { chain ->
                val url = chain.request().url.toString()
                requestedUrls.add(url)
                if (url.contains("cdn.jsdelivr.net")) {
                    okhttp3.Response.Builder()
                        .request(chain.request())
                        .protocol(okhttp3.Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body(
                            "<!DOCTYPE html><html><body>CDN temporary error</body></html>"
                                .toResponseBody("text/html".toMediaType()),
                        )
                        .build()
                } else {
                    okhttp3.Response.Builder()
                        .request(chain.request())
                        .protocol(okhttp3.Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body(sampleJson.toResponseBody("application/json".toMediaType()))
                        .build()
                }
            }
            .build()

        var nowMs = 1_000_000L
        val tempFile = java.io.File.createTempFile("ai_catalog_test_", ".json")
        tempFile.delete()
        try {
            val repo = com.example.data.repository.AiWallpaperRepository(
                cacheFile = tempFile,
                okHttpClient = client,
                clock = { nowMs },
            )

            val loaded = repo.getAiWallpapers(forceRefresh = false)
            assertEquals(2, loaded.size)
            assertEquals(2, requestedUrls.size)
            assertTrue(requestedUrls[0].startsWith(com.example.data.repository.AiWallpaperRepository.CDN_URL))
            assertTrue(requestedUrls[1].startsWith(com.example.data.repository.AiWallpaperRepository.FALLBACK_URL))

            val first = loaded[0]
            assertEquals("ai_001", first.id)
            assertEquals("Cyberpunk Shrine Neon", first.title)
            assertEquals("Cyberpunk Shrine Neon", first.animeSeries)
            assertEquals("AI Art", first.category)
            assertFalse(first.isLive)
            assertEquals("#1A1025", first.dominantColor)
            assertEquals("purple", first.tone)
            assertEquals(1440, first.width)
            assertEquals(2560, first.height)
            assertEquals(2.4, first.sizeMb ?: 0.0, 0.001)
            assertTrue(first.precomputedSearchKey.contains("cyberpunk"))
            assertTrue(first.precomputedSearchKey.contains("purple"))
            assertTrue(first.precomputedSearchKey.contains("ai"))

            // Subsequent call within 6h TTL returns from memory without network hit
            nowMs += 60_000L
            val cached = repo.getAiWallpapers(forceRefresh = false)
            assertEquals(2, cached.size)
            assertEquals(2, requestedUrls.size)

            // Search by title + tone + "ai"
            assertEquals(listOf("ai_001"), repo.searchAiWallpapers("cyberpunk purple").map { it.id })
            assertEquals(listOf("ai_002"), repo.searchAiWallpapers("sakura").map { it.id })
            assertEquals(2, repo.searchAiWallpapers("ai").size)

            // Autocomplete suggestions prioritize startsWith ahead of contains
            val suggestions = repo.getSearchSuggestions("sa", limit = 8)
            assertTrue(suggestions.isNotEmpty())
            assertEquals("Sakura Moonlight Samurai", suggestions.first().label)
        } finally {
            tempFile.delete()
        }
    }

    @Test
    fun aiWallpaperRepository_mapsNetworkFailureThroughUserFacingErrorMapper() = kotlinx.coroutines.runBlocking {
        val failingClient = okhttp3.OkHttpClient.Builder()
            .addInterceptor {
                throw java.net.UnknownHostException("cdn.jsdelivr.net: No address associated with hostname")
            }
            .build()

        val repo = com.example.data.repository.AiWallpaperRepository(
            localCache = com.example.data.local.InMemoryWallpaperLocalCache(),
            okHttpClient = failingClient,
        )

        val result = repo.getAiWallpapers(forceRefresh = true)
        assertTrue(result.isEmpty())
        val error = repo.errorMessage.value
        org.junit.Assert.assertNotNull(error)
        assertFalse(error!!.contains("jsdelivr", ignoreCase = true))
        assertFalse(error.contains("https://", ignoreCase = true))
        assertFalse(error.contains("UnknownHostException", ignoreCase = true))
    }

    @Test
    fun `favorites batch remove and UNDO restore preserve category, tags, previewVideoUrl, extraUrlsCsv, and savedAt order`() = runTest {
        var fakeClock = 1_760_000_000_000L
        val dao = FakeWallpaperDao()
        val repo = WallpaperRepository(
            redditApi = emptyReddit,
            wallpaperDao = dao,
            clock = { fakeClock },
        )

        val liveFav = com.example.domain.model.AppWallpaper(
            id = "live_gojo_01",
            title = "Gojo Hollow Purple",
            animeSeries = "Jujutsu Kaisen",
            category = "Live",
            imageUrl = "https://cdn.example.com/live/gojo.webp",
            thumbnailUrl = "https://cdn.example.com/live/gojo_t.webp",
            videoUrl = "https://cdn.example.com/live/gojo_full.mp4",
            previewVideoUrl = "https://cdn.example.com/live/gojo_preview.mp4",
            isLive = true,
            tags = listOf("live", "jjk"),
        )
        val doubleFav = com.example.domain.model.DoubleWallpaperItem(
            id = "double_zoro_02",
            title = "Zoro King of Hell",
            category = "Double",
            series = "One Piece",
            lockThumbUrl = "https://cdn.example.com/double/zoro_lock_t.webp",
            homeThumbUrl = "https://cdn.example.com/double/zoro_home_t.webp",
            lockFullUrl = "https://cdn.example.com/double/zoro_lock_f.webp",
            homeFullUrl = "https://cdn.example.com/double/zoro_home_f.webp",
        ).toFavoriteWallpaper()
        val aiFav = com.example.domain.model.AppWallpaper(
            id = "ai_neon_samurai_03",
            title = "Neon Samurai",
            animeSeries = "AI Art",
            category = "AI Art",
            imageUrl = "https://cdn.example.com/ai/samurai_f.webp",
            thumbnailUrl = "https://cdn.example.com/ai/samurai_t.webp",
            isLive = false,
            tags = listOf("ai art", "neon"),
        )
        val spatialFav = com.example.domain.model.SpatialWallpaperItem(
            id = "depth_sakura_04",
            title = "Sakura 3D Depth",
            category = "3D Spatial",
            tags = listOf("sakura"),
            thumbUrl = "https://cdn.example.com/spatial/sakura_t.webp",
            fullUrl = "https://cdn.example.com/spatial/sakura_f.webp",
        ).toAppWallpaper()

        assertTrue(repo.toggleFavorite(liveFav))
        fakeClock += 1_000L
        assertTrue(repo.toggleFavorite(doubleFav))
        fakeClock += 1_000L
        assertTrue(repo.toggleFavorite(aiFav))
        fakeClock += 1_000L
        assertTrue(repo.toggleFavorite(spatialFav))

        val beforeRemove = repo.observeFavorites().first()
        assertEquals(listOf("spatial_depth_sakura_04", "ai_neon_samurai_03", "double_zoro_02", "live_gojo_01"), beforeRemove.map { it.id })

        // Verify mutually exclusive filter tab classification
        assertTrue(com.example.ui.screens.isSpatialFavorite(beforeRemove[0]))
        assertTrue(com.example.ui.screens.isAiArtFavorite(beforeRemove[1]))
        assertFalse(com.example.ui.screens.isStaticArtworkFavorite(beforeRemove[1]))
        assertTrue(com.example.ui.screens.isDoubleFavorite(beforeRemove[2]))
        assertTrue(beforeRemove[3].isLive)

        // Verify offline SpatialWallpaperItem fallback
        val reconstructedSpatial = com.example.domain.model.SpatialWallpaperItem.fromFavoriteWallpaper(beforeRemove[0])
        org.junit.Assert.assertNotNull(reconstructedSpatial)
        assertEquals("depth_sakura_04", reconstructedSpatial?.id)
        assertEquals("https://cdn.example.com/spatial/sakura_f.webp", reconstructedSpatial?.fullUrl)

        // Batch remove 2 items (liveFav + doubleFav)
        val removed = listOf(beforeRemove[2], beforeRemove[3])
        repo.removeFavorites(removed.map { it.id })
        assertEquals(listOf("spatial_depth_sakura_04", "ai_neon_samurai_03"), repo.observeFavorites().first().map { it.id })

        // Advance clock and UNDO restore -> original savedAt order and all fields are preserved intact
        fakeClock += 10_000L
        repo.restoreFavorites(removed)

        val afterRestore = repo.observeFavorites().first()
        assertEquals(listOf("spatial_depth_sakura_04", "ai_neon_samurai_03", "double_zoro_02", "live_gojo_01"), afterRestore.map { it.id })
        val restoredDouble = afterRestore.first { it.id == "double_zoro_02" }
        assertEquals("Double", restoredDouble.category)
        assertEquals(doubleFav.extraUrlsCsv, restoredDouble.extraUrlsCsv)
        val restoredLive = afterRestore.first { it.id == "live_gojo_01" }
        assertEquals("https://cdn.example.com/live/gojo_preview.mp4", restoredLive.previewVideoUrl)
        assertEquals(listOf("live", "jjk"), restoredLive.tags)
    }

    @Test
    fun `SearchScreen excludes Double, Matching, and Rating keywords across filters, tags, series, and categories`() {
        val blocked = listOf(
            "double",
            "Double",
            "Double Wallpaper",
            "Double Neon Dragon",
            "matching",
            "MATCHING PFP",
            "rating",
            "Top Rating",
            "2 Friends",
            "3 friends",
            "2_friends",
            "3_friends",
            "#2_friends",
            "#matching",
        )
        blocked.forEach { term ->
            assertTrue("Expected '$term' to be excluded", com.example.ui.screens.isExcludedSearchKeyword(term))
        }

        val allowed = listOf(
            null,
            "",
            "   ",
            "Gojo",
            "One Piece",
            "Cyberpunk",
            "Neon",
            "AMOLED",
            "3D Spatial",
            "AI Art",
        )
        allowed.forEach { term ->
            assertFalse("Expected '$term' to be allowed", com.example.ui.screens.isExcludedSearchKeyword(term))
        }

        val facets = com.example.domain.model.StaticCatalogFacets(
            popularSeries = listOf(
                com.example.domain.model.PopularSeriesItem(
                    displayName = "Double Pack",
                    normalizedKey = "doublepack",
                    count = 20,
                    thumbnailUrl = "https://cdn.example.com/d.webp",
                ),
                com.example.domain.model.PopularSeriesItem(
                    displayName = "Matching Couple",
                    normalizedKey = "matchingcouple",
                    count = 15,
                    thumbnailUrl = "https://cdn.example.com/m.webp",
                ),
                com.example.domain.model.PopularSeriesItem(
                    displayName = "One Piece",
                    normalizedKey = "onepiece",
                    count = 50,
                    thumbnailUrl = "https://cdn.example.com/op.webp",
                ),
            ),
            popularTags = listOf(
                com.example.domain.model.PopularTagItem("double", 40),
                com.example.domain.model.PopularTagItem("matching", 35),
                com.example.domain.model.PopularTagItem("rating", 30),
                com.example.domain.model.PopularTagItem("2_friends", 25),
                com.example.domain.model.PopularTagItem("3_friends", 20),
                com.example.domain.model.PopularTagItem("cyberpunk", 18),
                com.example.domain.model.PopularTagItem("amoled", 16),
            ),
        )
        val filteredSeries = com.example.ui.screens.buildSearchPopularSeries(
            staticFacets = facets,
            liveFacets = com.example.domain.model.LiveCatalogFacets(),
        )
        assertEquals(listOf("One Piece"), filteredSeries.map { it.displayName })

        val filteredTags = com.example.ui.screens.filterSearchPopularTags(
            staticFacets = facets,
            liveFacets = com.example.domain.model.LiveCatalogFacets(),
            verifiedStaticTags = listOf(
                com.example.domain.model.LiveTagChip("Double Neon", "double neon", 12),
                com.example.domain.model.LiveTagChip("Neon", "neon", 10),
            ),
        )
        assertEquals(listOf("cyberpunk", "amoled", "neon"), filteredTags.map { it.tag.lowercase() })

        val categories = com.example.ui.screens.buildSearchTrendingCategories(
            categoryCovers = emptyMap(),
            staticFacets = facets,
            liveFacets = com.example.domain.model.LiveCatalogFacets(),
            trendingBanners = emptyList(),
        )
        assertTrue(categories.isNotEmpty())
        assertTrue(categories.none { com.example.ui.screens.isExcludedSearchKeyword(it.title) || com.example.ui.screens.isExcludedSearchKeyword(it.query) })

        val emptyFilter = com.example.ui.screens.SearchFilterState()
        assertFalse(emptyFilter.hasAnyActiveFilter)
        assertTrue(emptyFilter.toActiveFilterChips().isEmpty())

        val activeFilter = com.example.ui.screens.SearchFilterState(
            submittedQuery = "Gojo",
            selectedColor = com.example.ui.screens.SEARCH_COLOR_SWATCHES.first(),
        )
        assertTrue(activeFilter.hasAnyActiveFilter)
        assertEquals(listOf("query", "color"), activeFilter.toActiveFilterChips().map { it.key })
    }

    @Test
    fun `SearchScreen inserts Native Ad strictly every 9 items and HomeTab placeholders plus isolated tab search work accurately`() = runTest {
        // 1. Search results Native Ad cadence: strictly every 9 wallpapers (0 ads for 6 or 8 items; 1 ad for 9; 2 ads for 18)
        assertEquals(9, com.example.ui.screens.SEARCH_RESULTS_NATIVE_AD_INTERVAL)
        fun sampleWallpapers(count: Int) = (1..count).map { idx ->
            com.example.domain.model.AppWallpaper(
                id = "wp_$idx",
                title = "Wallpaper $idx",
                animeSeries = "One Piece",
                category = "Anime",
                imageUrl = "https://cdn.example.com/f/$idx.webp",
                thumbnailUrl = "https://cdn.example.com/t/$idx.webp",
            )
        }
        val sixResults = com.example.ads.buildFeedWithNativeAds(
            wallpapers = sampleWallpapers(6),
            interval = com.example.ui.screens.SEARCH_RESULTS_NATIVE_AD_INTERVAL,
        )
        assertEquals(0, sixResults.count { it is com.example.ads.WallpaperGridEntry.NativeAdSlot })

        val nineResults = com.example.ads.buildFeedWithNativeAds(
            wallpapers = sampleWallpapers(9),
            interval = com.example.ui.screens.SEARCH_RESULTS_NATIVE_AD_INTERVAL,
        )
        assertEquals(1, nineResults.count { it is com.example.ads.WallpaperGridEntry.NativeAdSlot })

        val eighteenResults = com.example.ads.buildFeedWithNativeAds(
            wallpapers = sampleWallpapers(18),
            interval = com.example.ui.screens.SEARCH_RESULTS_NATIVE_AD_INTERVAL,
        )
        assertEquals(2, eighteenResults.count { it is com.example.ads.WallpaperGridEntry.NativeAdSlot })

        // 2. Dynamic HomeScreen search placeholder maps all 8 tabs distinctly
        val placeholderIds = com.example.domain.model.HomeTab.entries.map {
            com.example.ui.screens.homeSearchPlaceholderRes(it)
        }
        assertEquals(com.example.domain.model.HomeTab.entries.size, placeholderIds.distinct().size)

        // 3. DoubleWallpaperRepository titleOnly=true strictly filters by title only (never tone/category)
        val doubleJson = """
            {
              "version": 1,
              "total": 2,
              "items": [
                {
                  "id": "d_a",
                  "title": "Crimson Katana Duo",
                  "category": "Anime",
                  "lockThumbUrl": "https://cdn.example.com/t/da_l.webp",
                  "homeThumbUrl": "https://cdn.example.com/t/da_h.webp",
                  "lockFullUrl": "https://cdn.example.com/f/da_l.webp",
                  "homeFullUrl": "https://cdn.example.com/f/da_h.webp",
                  "tone": "dark"
                },
                {
                  "id": "d_b",
                  "title": "Sakura Horizon Pair",
                  "category": "Nature",
                  "lockThumbUrl": "https://cdn.example.com/t/db_l.webp",
                  "homeThumbUrl": "https://cdn.example.com/t/db_h.webp",
                  "lockFullUrl": "https://cdn.example.com/f/db_l.webp",
                  "homeFullUrl": "https://cdn.example.com/f/db_h.webp",
                  "tone": "light"
                }
              ]
            }
        """.trimIndent()
        val doubleCache = InMemoryWallpaperLocalCache().apply { saveJson(doubleJson) }
        val doubleRepo = com.example.data.repository.DoubleWallpaperRepository(localCache = doubleCache, clock = { 10_000L })
        doubleRepo.hydrateFromDiskIfNeeded()
        assertTrue(
            doubleRepo.searchDoubleWallpapers("dark", com.example.domain.model.DoubleFilterMode.POPULAR, titleOnly = true).isEmpty(),
        )
        assertTrue(
            doubleRepo.searchDoubleWallpapers("Anime", com.example.domain.model.DoubleFilterMode.POPULAR, titleOnly = true).isEmpty(),
        )
        assertEquals(
            listOf("d_a"),
            doubleRepo.searchDoubleWallpapers("katana", com.example.domain.model.DoubleFilterMode.POPULAR, titleOnly = true).map { it.id },
        )

        // 4. MatchingWallpaperRepository suggests Matching-specific tags alongside titles
        val matchingJson = """
            {
              "version": 1,
              "total": 1,
              "wallpapers": [
                {
                  "id": "m_1",
                  "title": "Moonlight Fox Duo",
                  "tags": ["couple", "kitsune"],
                  "images": [
                    { "thumbUrl": "https://cdn.example.com/t/m1_a.webp", "fullUrl": "https://cdn.example.com/f/m1_a.webp" },
                    { "thumbUrl": "https://cdn.example.com/t/m1_b.webp", "fullUrl": "https://cdn.example.com/f/m1_b.webp" }
                  ]
                }
              ]
            }
        """.trimIndent()
        val matchingCache = InMemoryWallpaperLocalCache().apply { saveJson(matchingJson) }
        val matchingRepo = com.example.data.repository.MatchingWallpaperRepository(localCache = matchingCache, clock = { 10_000L })
        matchingRepo.hydrateFromDiskIfNeeded()
        val matchingTagSuggestions = matchingRepo.getSearchSuggestions("kit")
        assertTrue(matchingTagSuggestions.any { it.label == "#kitsune" && it.type == com.example.domain.model.SearchSuggestionType.TAG })
    }

    @Test
    fun `RatingDetail has 4 preview modes with Material You palette and PrivacyPolicy includes all 13 official sections`() {
        assertEquals(4, com.example.ui.screens.RATING_DETAIL_PAGE_COUNT)
        val sampleRating = com.example.domain.model.AppWallpaper(
            id = "hot_01",
            title = "Neon Shrine 4K",
            animeSeries = "Original",
            category = "Rating",
            imageUrl = "https://cdn.example.com/f/hot_01.webp",
            thumbnailUrl = "https://cdn.example.com/t/hot_01.webp",
            dominantColor = "#7A8B3C",
        )
        val palette = com.example.ui.screens.deriveRatingMaterialYouPalette(sampleRating)
        assertTrue(palette.qsActiveTile != palette.qsInactiveTile)
        assertTrue(palette.qsBackground != palette.qsActiveTile)

        val sections = com.example.ui.screens.buildOfficialPrivacyPolicySections("damtiendat24072000@gmail.com")
        assertEquals(13, sections.size)
        assertEquals((1..13).toList(), sections.map { it.number })
        assertEquals(4, sections[1].subsections.size)
        assertTrue(sections[1].subsections[3].body.contains("SET_WALLPAPER"))
        assertTrue(sections[3].paragraphs.joinToString("\n").contains("AdMob"))
        assertTrue(sections[3].paragraphs.joinToString("\n").contains("UMP"))
        val fullPolicyText = sections.flatMap { it.paragraphs + it.subsections.map { sub -> sub.body } }.joinToString("\n")
        assertTrue(fullPolicyText.contains("Google Analytics for Firebase"))
        assertTrue(fullPolicyText.contains("Firebase Remote Config"))
        assertTrue(fullPolicyText.contains("https://policies.google.com/privacy"))
        assertTrue(fullPolicyText.contains("https://firebase.google.com/support/privacy"))
        assertFalse(fullPolicyText.contains("Crashlytics"))
        assertTrue(sections[0].paragraphs.joinToString("\n").contains("damtiendat24072000@gmail.com"))
        assertTrue(sections[11].paragraphs.joinToString("\n").contains("damtiendat24072000@gmail.com"))
        assertEquals("https://codewjollyd.netlify.app/privacy", com.example.ui.screens.PRIVACY_POLICY_WEB_URL)
    }
}
