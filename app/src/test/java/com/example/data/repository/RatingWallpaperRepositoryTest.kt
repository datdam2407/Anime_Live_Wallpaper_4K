package com.example.data.repository

import com.example.core.util.UserFacingErrorMapper
import com.example.data.local.FileWallpaperLocalCache
import com.example.data.local.InMemoryWallpaperLocalCache
import com.example.domain.model.SearchSuggestionType
import kotlinx.coroutines.test.runTest
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.net.UnknownHostException

class RatingWallpaperRepositoryTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val sampleHotJson = """
        {
          "version": 1,
          "updatedAt": "2026-11-29T00:00:00Z",
          "total": 4,
          "wallpapers": [
            {
              "id": "hot_001",
              "title": "Solo Leveling Sung Jinwoo",
              "category": "Hot",
              "thumbUrl": "https://pub-1.r2.dev/thumbs/hash_aaa111.webp",
              "previewUrl": "https://pub-1.r2.dev/previews/hash_aaa111.webp",
              "fullUrl": "https://pub-1.r2.dev/full/hash_aaa111.jpg",
              "width": 2160,
              "height": 3840,
              "sizeMb": 2.4,
              "dominantColor": "#5E35B1",
              "tone": "dark",
              "addedAt": "2026-11-28T10:00:00Z"
            },
            {
              "id": "hot_001",
              "title": "Duplicate By ID",
              "thumbUrl": "https://pub-1.r2.dev/thumbs/hash_bbb222.webp",
              "fullUrl": "https://pub-1.r2.dev/full/hash_bbb222.jpg"
            },
            {
              "id": "hot_002_dup_hash",
              "title": "Duplicate By FullUrl Hash",
              "thumbUrl": "https://pub-1.r2.dev/thumbs/hash_aaa111.webp",
              "fullUrl": "https://pub-1.r2.dev/full/hash_aaa111.png"
            },
            {
              "id": "hot_003",
              "title": "Cyberpunk Neon City",
              "thumbUrl": "https://pub-1.r2.dev/thumbs/hash_ccc333.webp",
              "previewUrl": "https://pub-1.r2.dev/previews/hash_ccc333.webp",
              "width": 1440,
              "height": 2560,
              "sizeMb": 1.8,
              "dominantColor": "#00E5FF",
              "tone": "neon",
              "addedAt": "2026-11-28T12:00:00Z"
            }
          ]
        }
    """.trimIndent()

    @Test
    fun `parses fields accurately and deduplicates by id and fullUrl file hash`() {
        val repo = RatingWallpaperRepository(localCache = InMemoryWallpaperLocalCache())
        val items = repo.parseJson(sampleHotJson)

        assertEquals(2, items.size)

        val first = items[0]
        assertEquals("hot_001", first.id)
        assertEquals("Solo Leveling Sung Jinwoo", first.title)
        assertEquals("Solo Leveling Sung Jinwoo", first.animeSeries)
        assertEquals("Hot", first.category)
        assertFalse(first.isLive)
        assertEquals("https://pub-1.r2.dev/thumbs/hash_aaa111.webp", first.thumbnailUrl)
        assertEquals("https://pub-1.r2.dev/full/hash_aaa111.jpg", first.imageUrl)
        assertEquals(2160, first.width)
        assertEquals(3840, first.height)
        assertEquals(2.4, first.sizeMb ?: 0.0, 0.001)
        assertEquals("#5E35B1", first.dominantColor)
        assertEquals("dark", first.tone)
        assertEquals("solo leveling sung jinwoo dark", first.precomputedSearchKey)

        val second = items[1]
        assertEquals("hot_003", second.id)
        assertEquals("Hot", second.category)
        assertEquals("https://pub-1.r2.dev/previews/hash_ccc333.webp", second.imageUrl)
    }

    @Test
    fun `fails over from non-JSON HTML CDN response to GitHub Raw and caches to disk via Okio`() = runTest {
        val cacheFile = File(tempFolder.root, RatingWallpaperRepository.DEFAULT_DISK_CACHE_FILE_NAME)
        val requestedUrls = mutableListOf<String>()
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                val url = req.url.toString()
                requestedUrls.add(url)
                val body = if (url.contains("cdn.jsdelivr.net")) {
                    "<html><body>502 Bad Gateway</body></html>".toResponseBody("text/html".toMediaType())
                } else {
                    sampleHotJson.toResponseBody("application/json".toMediaType())
                }
                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(body)
                    .build()
            }
            .build()

        var nowMs = 1_000_000L
        val repo = RatingWallpaperRepository(
            cacheFile = cacheFile,
            okHttpClient = client,
            clock = { nowMs },
        )

        val loaded = repo.getRatingWallpapers()
        assertEquals(2, loaded.size)
        assertNull(repo.errorMessage.value)
        assertEquals(2, requestedUrls.size)
        assertTrue(requestedUrls[0].startsWith(RatingWallpaperRepository.CDN_URL))
        assertTrue(requestedUrls[1].startsWith(RatingWallpaperRepository.FALLBACK_URL))
        assertTrue(cacheFile.exists())

        // New instance hydrates cleanly from Okio disk cache without any network call within 6h TTL
        val offlineClient = OkHttpClient.Builder()
            .addInterceptor { throw AssertionError("Should not hit network while disk cache is fresh") }
            .build()
        val hydratedRepo = RatingWallpaperRepository(
            localCache = FileWallpaperLocalCache(cacheFile) { nowMs },
            okHttpClient = offlineClient,
            clock = { nowMs + 60_000L },
        )
        val hydratedItems = hydratedRepo.getRatingWallpapers()
        assertEquals(2, hydratedItems.size)
        assertEquals("hot_001", hydratedItems[0].id)
    }

    @Test
    fun `search suggestions and multi-token search filter strictly over Rating catalog`() = runTest {
        val cache = InMemoryWallpaperLocalCache()
        cache.saveJson(sampleHotJson)
        val repo = RatingWallpaperRepository(localCache = cache, clock = { 10_000L })
        repo.hydrateFromDiskIfNeeded()

        val suggestions = repo.getSearchSuggestions("solo")
        assertEquals(1, suggestions.size)
        assertEquals("Solo Leveling Sung Jinwoo", suggestions[0].label)
        assertEquals(SearchSuggestionType.TITLE, suggestions[0].type)

        val multiToken = repo.searchRatingWallpapers("jinwoo dark")
        assertEquals(1, multiToken.size)
        assertEquals("hot_001", multiToken[0].id)

        val toneMatch = repo.searchRatingWallpapers("neon")
        assertEquals(1, toneMatch.size)
        assertEquals("hot_003", toneMatch[0].id)

        val noMatch = repo.searchRatingWallpapers("naruto")
        assertTrue(noMatch.isEmpty())
    }

    @Test
    fun `network failure maps to UserFacingErrorMapper without leaking host or URL`() = runTest {
        val failingClient = OkHttpClient.Builder()
            .addInterceptor {
                throw UnknownHostException("Unable to resolve host \"cdn.jsdelivr.net\"")
            }
            .build()
        val repo = RatingWallpaperRepository(
            localCache = InMemoryWallpaperLocalCache(),
            okHttpClient = failingClient,
        )

        val loaded = repo.getRatingWallpapers()
        assertTrue(loaded.isEmpty())
        val err = repo.errorMessage.value
        assertNotNull(err)
        assertEquals(UserFacingErrorMapper.NO_INTERNET_MESSAGE, err)
        assertFalse(err!!.contains("jsdelivr", ignoreCase = true))
        assertFalse(err.contains("http", ignoreCase = true))
    }
}
