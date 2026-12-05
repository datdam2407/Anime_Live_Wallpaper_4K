package com.example

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.InMemoryWallpaperLocalCache
import com.example.data.local.LiveWallpaperDownloader
import com.example.data.local.SettingsDataStore
import com.example.data.remote.LiveCatalogApi
import com.example.data.remote.LiveCatalogResponse
import com.example.data.remote.LiveWallpaperItem
import com.example.data.remote.StaticCatalogResponse
import com.example.data.repository.AiWallpaperRepository
import com.example.data.repository.DoubleWallpaperRepository
import com.example.data.repository.LiveWallpaperRepository
import com.example.data.repository.MatchingWallpaperRepository
import com.example.data.repository.RatingWallpaperRepository
import com.example.data.repository.SpatialWallpaperRepository
import com.example.data.repository.StaticCatalogRepository
import com.example.domain.model.DoubleFilterMode
import com.example.domain.model.HomeTab
import com.example.domain.model.LiveSearchSuggestion
import com.example.domain.model.ResolutionTier
import com.example.domain.model.SearchSuggestionType
import com.example.domain.model.StaticFilterState
import com.example.domain.model.WallpaperFilter
import com.example.domain.model.sanitizeWallpaperDisplayTitle
import com.example.ui.screens.SearchFilterState
import com.example.ui.state.FeedStatus
import com.example.ui.state.HomeUiState
import com.example.ui.state.SearchCoordinator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import retrofit2.Response

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class Phase1SearchSuggestionTest {

    @Test
    fun `sanitizeWallpaperDisplayTitle strips catalog index suffixes while preserving real numbers`() {
        // Catalog index suffixes stripped
        assertEquals("Armin Arlert", sanitizeWallpaperDisplayTitle("Armin Arlert – #0067"))
        assertEquals("Gojo Satoru", sanitizeWallpaperDisplayTitle("Gojo Satoru - #123"))
        assertEquals("Levi Ackerman", sanitizeWallpaperDisplayTitle("Levi Ackerman — #9"))
        assertEquals("Mikasa", sanitizeWallpaperDisplayTitle("Mikasa #0067"))
        assertEquals("Armin Arlert", sanitizeWallpaperDisplayTitle("  Armin Arlert – #0067  "))

        // Real numbers inside titles preserved verbatim
        assertEquals("Cyberpunk 2077", sanitizeWallpaperDisplayTitle("Cyberpunk 2077"))
        assertEquals("Skyline R 34", sanitizeWallpaperDisplayTitle("Skyline R 34"))
        assertEquals("GT 500", sanitizeWallpaperDisplayTitle("GT 500"))
        assertEquals("Black Nissan Skyline R 34", sanitizeWallpaperDisplayTitle("Black Nissan Skyline R 34"))
        assertEquals("Ford Mustang GT 500", sanitizeWallpaperDisplayTitle("Ford Mustang GT 500"))
        assertEquals("Evangelion Unit 02", sanitizeWallpaperDisplayTitle("Evangelion Unit 02"))
        assertEquals("Mob Psycho 100", sanitizeWallpaperDisplayTitle("Mob Psycho 100"))
        assertEquals("Metro 2033", sanitizeWallpaperDisplayTitle("Metro 2033"))
        assertEquals("BMW M4", sanitizeWallpaperDisplayTitle("BMW M4"))
        assertEquals("Cyberpunk 2077", sanitizeWallpaperDisplayTitle("Cyberpunk 2077 – #0042"))
    }

    @Test
    fun `static catalog strips index suffixes suppresses duplicate series titles and fixes 67 suggestion bug`() = runTest {
        val staticJson = """
            {
              "version": 1,
              "items": [
                {
                  "id": "st_1",
                  "title": "Armin Arlert – #0067",
                  "series": "Armin Arlert",
                  "seriesKey": "arminarlert",
                  "category": "Anime",
                  "tags": ["titan", "blonde"],
                  "tone": "dark",
                  "dominantColor": "#1A1A2E",
                  "searchKey": "armin arlert anime dark titan blonde",
                  "thumbUrl": "https://cdn.example.r2.dev/st/armin_67_thumb.webp",
                  "fullUrl": "https://cdn.example.r2.dev/st/armin_67_full.webp",
                  "width": 2160,
                  "height": 3840
                },
                {
                  "id": "st_2",
                  "title": "Armin Arlert – #0167",
                  "series": "Armin Arlert",
                  "seriesKey": "arminarlert",
                  "category": "Anime",
                  "tags": ["titan", "ocean"],
                  "tone": "light",
                  "dominantColor": "#2E86DE",
                  "searchKey": "armin arlert anime light titan ocean",
                  "thumbUrl": "https://cdn.example.r2.dev/st/armin_167_thumb.webp",
                  "fullUrl": "https://cdn.example.r2.dev/st/armin_167_full.webp",
                  "width": 2160,
                  "height": 3840
                },
                {
                  "id": "st_3",
                  "title": "Jujutsu Kaisen – #0001",
                  "series": "Jujutsu Kaisen",
                  "seriesKey": "jujutsukaisen",
                  "category": "Anime",
                  "tags": ["gojo", "purple"],
                  "tone": "dark",
                  "dominantColor": "#6C5CE7",
                  "searchKey": "jujutsu kaisen anime dark gojo purple",
                  "thumbUrl": "https://cdn.example.r2.dev/st/jjk_1_thumb.webp",
                  "fullUrl": "https://cdn.example.r2.dev/st/jjk_1_full.webp",
                  "width": 2160,
                  "height": 3840
                },
                {
                  "id": "st_4",
                  "title": "Demon Slayer – #0002",
                  "series": "Demon Slayer",
                  "seriesKey": "demonslayer",
                  "category": "Anime",
                  "tags": ["flame", "sword"],
                  "tone": "dark",
                  "dominantColor": "#D63031",
                  "searchKey": "demon slayer anime dark flame sword",
                  "thumbUrl": "https://cdn.example.r2.dev/st/ds_2_thumb.webp",
                  "fullUrl": "https://cdn.example.r2.dev/st/ds_2_full.webp",
                  "width": 2160,
                  "height": 3840
                },
                {
                  "id": "st_5",
                  "title": "Dragon Ball – #0003",
                  "series": "Dragon Ball",
                  "seriesKey": "dragonball",
                  "category": "Anime",
                  "tags": ["saiyan", "gold"],
                  "tone": "light",
                  "dominantColor": "#FDCB6E",
                  "searchKey": "dragon ball anime light saiyan gold",
                  "thumbUrl": "https://cdn.example.r2.dev/st/dbz_3_thumb.webp",
                  "fullUrl": "https://cdn.example.r2.dev/st/dbz_3_full.webp",
                  "width": 2160,
                  "height": 3840
                },
                {
                  "id": "st_6",
                  "title": "Attack on Titan – #0004",
                  "series": "Attack on Titan",
                  "seriesKey": "attackontitan",
                  "category": "Anime",
                  "tags": ["survey", "dark"],
                  "tone": "dark",
                  "dominantColor": "#2D3436",
                  "searchKey": "attack on titan anime dark survey",
                  "thumbUrl": "https://cdn.example.r2.dev/st/aot_4_thumb.webp",
                  "fullUrl": "https://cdn.example.r2.dev/st/aot_4_full.webp",
                  "width": 2160,
                  "height": 3840
                }
              ]
            }
        """.trimIndent()

        val cache = InMemoryWallpaperLocalCache(initialJson = staticJson, clock = { 1_000L })
        val repo = StaticCatalogRepository(localCache = cache, clock = { 2_000L })
        assertTrue(repo.hydrateFromDiskIfNeeded())

        // 1. Typing "67" must produce ZERO suggestions (no #0067 / #0167 noise)
        assertTrue(repo.getSearchSuggestions("67").isEmpty())

        // 2. Typing "armin" returns only SERIES "Armin Arlert", never a duplicate TITLE suggestion
        val arminSuggestions = repo.getSearchSuggestions("armin")
        assertEquals(1, arminSuggestions.size)
        assertEquals(SearchSuggestionType.SERIES, arminSuggestions.first().type)
        assertEquals("Armin Arlert", arminSuggestions.first().label)
        assertEquals(2, arminSuggestions.first().count)

        // 3. Searching raw legacy title with " – #0067" still returns Armin Arlert wallpapers
        val legacyQueryResults = repo.searchRanked("Armin Arlert – #0067")
        assertEquals(2, legacyQueryResults.size)
        assertTrue(legacyQueryResults.all { it.title == "Armin Arlert" })

        // 4. Shared ANIME_SYNONYM_GROUPS work on static search (jjk, aot, kimetsu, dbz)
        assertTrue(repo.searchRanked("jjk").any { it.id == "st_3" })
        assertTrue(repo.searchRanked("aot").any { it.id == "st_6" })
        assertTrue(repo.searchRanked("kimetsu").any { it.id == "st_4" })
        assertTrue(repo.searchRanked("dbz").any { it.id == "st_5" })

        // 5. Punctuation tokenization works ("armin/arlert")
        assertEquals(2, repo.searchRanked("armin/arlert").size)

        // 6. Soft OR fallback triggers ONLY when multi-token AND yields 0 AND >= 2 long tokens
        val softResults = repo.searchRanked("armin nonexistingtoken")
        assertTrue(softResults.isNotEmpty())
        assertTrue(softResults.any { it.id == "st_1" })

        // Single unmatched token must still return 0 (no noisy fallback)
        assertTrue(repo.searchRanked("zzzznotfound").isEmpty())
    }

    @Test
    fun `live catalog filters slive noise tags from facets tags and suggestions`() = runTest {
        val liveItems = listOf(
            LiveWallpaperItem(
                id = "lv_1",
                slug = "chain-demon",
                title = "Chainsaw Demon Flame – #0012",
                category = "Anime",
                series = "Chainsaw Man",
                tags = listOf("slive", "chain slive", "demon slive", "flame slive", "chainsaw", "4k"),
                thumbUrl = "https://cdn.example.r2.dev/lv/1_thumb.webp",
                previewUrl = "https://cdn.example.r2.dev/lv/1_prev.mp4",
                fullUrl = "https://cdn.example.r2.dev/lv/1_full.mp4",
            ),
            LiveWallpaperItem(
                id = "lv_2",
                slug = "skyline-r34",
                title = "Black Nissan Skyline R 34",
                category = "Cars",
                series = "Nissan Skyline",
                tags = listOf("jdm", "skyline", "slive"),
                thumbUrl = "https://cdn.example.r2.dev/lv/2_thumb.webp",
                previewUrl = "https://cdn.example.r2.dev/lv/2_prev.mp4",
                fullUrl = "https://cdn.example.r2.dev/lv/2_full.mp4",
            ),
        )
        val repo = createLiveRepoWithItems(liveItems)
        repo.fetchLiveWallpapers(forceRefresh = true)

        val facets = repo.catalogFacets.value
        assertFalse(facets.tags.any { it.query.contains("slive", ignoreCase = true) })
        assertFalse(facets.displayTags.any { it.query.contains("slive", ignoreCase = true) })
        assertTrue(facets.tags.any { it.query.equals("chainsaw", ignoreCase = true) })
        assertTrue(facets.tags.any { it.query.equals("4k", ignoreCase = true) })

        assertTrue(repo.getSearchSuggestions("slive").isEmpty())
        val chainSuggestions = repo.getSearchSuggestions("chain")
        assertFalse(chainSuggestions.any { it.label.contains("slive", ignoreCase = true) })
        assertFalse(chainSuggestions.any { it.label.contains("#0012") })
        assertTrue(chainSuggestions.any { it.label == "Chainsaw Demon Flame" })

        // Preserves "R 34" in clean Live title
        val r34Suggestions = repo.getSearchSuggestions("Skyline")
        assertTrue(r34Suggestions.any { it.label == "Black Nissan Skyline R 34" })
    }

    @Test
    fun `spatial and ai repositories search tone category color mask and suggest recurring title keywords`() = runTest {
        val spatialJson = """
            {
              "version": 1,
              "items": [
                {
                  "id": "sp_1",
                  "title": "Cyberpunk Samurai Shrine – #0001",
                  "category": "3D Spatial",
                  "thumbUrl": "https://cdn.example.r2.dev/sp/1_thumb.webp",
                  "fullUrl": "https://cdn.example.r2.dev/sp/1_full.webp",
                  "tone": "dark",
                  "dominantColor": "#E53935"
                },
                {
                  "id": "sp_2",
                  "title": "Neon Samurai Dragon",
                  "category": "3D Spatial",
                  "thumbUrl": "https://cdn.example.r2.dev/sp/2_thumb.webp",
                  "fullUrl": "https://cdn.example.r2.dev/sp/2_full.webp",
                  "tone": "light",
                  "dominantColor": "#1E88E5"
                }
              ]
            }
        """.trimIndent()
        val spatialRepo = SpatialWallpaperRepository(
            localCache = InMemoryWallpaperLocalCache(initialJson = spatialJson, clock = { 1_000L }),
            clock = { 2_000L },
        )
        assertTrue(spatialRepo.hydrateFromDiskIfNeeded())

        // Title sanitized, searches across tone, category ("3d", "spatial"), and ColorBucketMask ("red", "blue")
        assertEquals("Cyberpunk Samurai Shrine", spatialRepo.items.value.first().title)
        assertEquals(listOf("sp_1"), spatialRepo.searchSpatialWallpapers("red").map { it.id })
        assertEquals(listOf("sp_2"), spatialRepo.searchSpatialWallpapers("blue").map { it.id })
        assertEquals(listOf("sp_1"), spatialRepo.searchSpatialWallpapers("dark").map { it.id })
        assertEquals(2, spatialRepo.searchSpatialWallpapers("3d spatial").size)

        // Recurring keyword "samurai" (freq = 2) suggested as TAG even when JSON has no tags field
        val spatialKeywordSuggestions = spatialRepo.getSearchSuggestions("samurai")
        assertTrue(
            spatialKeywordSuggestions.any {
                it.type == SearchSuggestionType.TAG && it.query == "samurai" && it.count == 2
            },
        )
        // Tone suggested cleanly
        assertTrue(spatialRepo.getSearchSuggestions("dark").any { it.query == "dark" })

        val aiJson = """
            {
              "version": 1,
              "wallpapers": [
                {
                  "id": "ai_1",
                  "title": "Crimson Shrine Lanterns – #0009",
                  "category": "AI",
                  "thumbUrl": "https://cdn.example.r2.dev/ai/1_thumb.webp",
                  "fullUrl": "https://cdn.example.r2.dev/ai/1_full.webp",
                  "tone": "dark",
                  "dominantColor": "#E53935"
                },
                {
                  "id": "ai_2",
                  "title": "Moonlit Shrine Forest",
                  "category": "AI",
                  "thumbUrl": "https://cdn.example.r2.dev/ai/2_thumb.webp",
                  "fullUrl": "https://cdn.example.r2.dev/ai/2_full.webp",
                  "tone": "light",
                  "dominantColor": "#43A047"
                }
              ]
            }
        """.trimIndent()
        val aiRepo = AiWallpaperRepository(
            localCache = InMemoryWallpaperLocalCache(initialJson = aiJson, clock = { 1_000L }),
            clock = { 2_000L },
        )
        assertTrue(aiRepo.hydrateFromDiskIfNeeded())

        assertEquals("Crimson Shrine Lanterns", aiRepo.getCachedWallpapers().first().title)
        assertEquals(listOf("ai_1"), aiRepo.searchAiWallpapers("red").map { it.id })
        assertEquals(listOf("ai_2"), aiRepo.searchAiWallpapers("green").map { it.id })
        assertEquals(2, aiRepo.searchAiWallpapers("ai art").size)
        assertTrue(
            aiRepo.getSearchSuggestions("shrine").any {
                it.type == SearchSuggestionType.TAG && it.query == "shrine" && it.count == 2
            },
        )
    }

    @Test
    fun `search coordinator balances 3 discover title sources isolates excluded tabs pre-verifies filters and resolves conflicts`() = runTest {
        val app = ApplicationProvider.getApplicationContext<Application>() as KuroWallApplication
        val coordScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            // 10 matching Static series for "neon" (would starve other repos under old code!)
            val staticItemsJson = (1..10).joinToString(",") { i ->
                val width = if (i <= 5) 2160 else 1080
                val height = if (i <= 5) 3840 else 1920
                val category = if (i == 1) "Sci-Fi" else "Anime"
                """
                    {
                      "id": "st_neon_$i",
                      "title": "Neon Series i–#000i",
                      "series": "Neon Series $i",
                      "seriesKey": "neonseries$i",
                      "category": "$category",
                      "tags": ["neon", "glow$i"],
                      "tone": "dark",
                      "dominantColor": "#6C5CE7",
                      "searchKey": "neon series $i categorydarkneonglowi",
                      "thumbUrl": "https://cdn.example.r2.dev/st/neon_${i}_thumb.webp",
                      "fullUrl": "https://cdn.example.r2.dev/st/neon_${i}_full.webp",
                      "width": $width,
                      "height": $height
                    }
                """.trimIndent()
            }
            val staticRepo = StaticCatalogRepository(
                localCache = InMemoryWallpaperLocalCache("""{"version":1,"items":[$staticItemsJson]}""", clock = { 1_000L }),
                clock = { 2_000L },
            )
            assertTrue(staticRepo.hydrateFromDiskIfNeeded())

            val liveRepo = createLiveRepoWithItems(
                listOf(
                    LiveWallpaperItem(
                        id = "lv_neon_1",
                        slug = "neon-live-rider",
                        title = "Neon Drift Live",
                        category = "Cars",
                        series = "Neon Drift",
                        tags = listOf("drift", "cyber"),
                        thumbUrl = "https://cdn.example.r2.dev/lv/neon_thumb.webp",
                        previewUrl = "https://cdn.example.r2.dev/lv/neon_prev.mp4",
                        fullUrl = "https://cdn.example.r2.dev/lv/neon_full.mp4",
                    ),
                ),
            )
            liveRepo.fetchLiveWallpapers(forceRefresh = true)

            val spatialRepo = SpatialWallpaperRepository(
                localCache = InMemoryWallpaperLocalCache(
                    initialJson = """
                        {
                          "version": 1,
                          "items": [
                            {
                              "id": "sp_neon_1",
                              "title": "Neon Depth Portal",
                              "category": "3D Spatial",
                              "thumbUrl": "https://cdn.example.r2.dev/sp/neon_thumb.webp",
                              "fullUrl": "https://cdn.example.r2.dev/sp/neon_full.webp",
                              "tone": "dark",
                              "dominantColor": "#6C5CE7"
                            }
                          ]
                        }
                    """.trimIndent(),
                    clock = { 1_000L },
                ),
                clock = { 2_000L },
            )
            assertTrue(spatialRepo.hydrateFromDiskIfNeeded())

            val aiRepo = AiWallpaperRepository(
                localCache = InMemoryWallpaperLocalCache(
                    initialJson = """
                        {
                          "version": 1,
                          "wallpapers": [
                            {
                              "id": "ai_neon_1",
                              "title": "Neon Dreamscape AI",
                              "category": "AI",
                              "thumbUrl": "https://cdn.example.r2.dev/ai/neon_thumb.webp",
                              "fullUrl": "https://cdn.example.r2.dev/ai/neon_full.webp",
                              "tone": "dark",
                              "dominantColor": "#6C5CE7"
                            }
                          ]
                        }
                    """.trimIndent(),
                    clock = { 1_000L },
                ),
                clock = { 2_000L },
            )
            assertTrue(aiRepo.hydrateFromDiskIfNeeded())

            // Excluded repos (Double, Matching, Rating) also have "Neon" items — MUST NEVER leak into Discover/Unified!
            val doubleRepo = DoubleWallpaperRepository(
                localCache = InMemoryWallpaperLocalCache(
                    initialJson = """
                        {
                          "version": 1,
                          "items": [
                            {
                              "id": "dbl_neon_1",
                              "title": "Neon Double Exclusive",
                              "lockThumbUrl": "https://cdn.example.r2.dev/d/1_lock.webp",
                              "lockFullUrl": "https://cdn.example.r2.dev/d/1_lock_full.webp",
                              "homeThumbUrl": "https://cdn.example.r2.dev/d/1_home.webp",
                              "homeFullUrl": "https://cdn.example.r2.dev/d/1_home_full.webp"
                            }
                          ]
                        }
                    """.trimIndent(),
                    clock = { 1_000L },
                ),
                clock = { 2_000L },
            )
            assertTrue(doubleRepo.hydrateFromDiskIfNeeded())

            val matchingRepo = MatchingWallpaperRepository(
                localCache = InMemoryWallpaperLocalCache(
                    initialJson = """
                        {
                          "version": 1,
                          "wallpapers": [
                            {
                              "id": "match_neon_1",
                              "title": "Neon Matching Exclusive",
                              "tags": ["couple"],
                              "images": [
                                {"thumbUrl": "https://cdn.example.r2.dev/m/1a.webp", "fullUrl": "https://cdn.example.r2.dev/m/1a_full.webp"},
                                {"thumbUrl": "https://cdn.example.r2.dev/m/1b.webp", "fullUrl": "https://cdn.example.r2.dev/m/1b_full.webp"}
                              ]
                            }
                          ]
                        }
                    """.trimIndent(),
                    clock = { 1_000L },
                ),
                clock = { 2_000L },
            )
            assertTrue(matchingRepo.hydrateFromDiskIfNeeded())

            val ratingRepo = RatingWallpaperRepository(
                localCache = InMemoryWallpaperLocalCache(
                    initialJson = """
                        {
                          "version": 1,
                          "wallpapers": [
                            {
                              "id": "hot_neon_1",
                              "title": "Neon Hot Rating Exclusive",
                              "thumbUrl": "https://cdn.example.r2.dev/h/1.webp",
                              "fullUrl": "https://cdn.example.r2.dev/h/1_full.webp"
                            }
                          ]
                        }
                    """.trimIndent(),
                    clock = { 1_000L },
                ),
                clock = { 2_000L },
            )
            assertTrue(ratingRepo.hydrateFromDiskIfNeeded())

            val rawState = MutableStateFlow(HomeUiState(selectedTab = HomeTab.DISCOVER))
            val coordinator = SearchCoordinator(
                app = app,
                scope = coordScope,
                rawState = rawState,
                repository = app.container.wallpaperRepository,
                staticCatalogRepository = staticRepo,
                liveWallpaperRepository = liveRepo,
                doubleWallpaperRepository = doubleRepo,
                matchingWallpaperRepository = matchingRepo,
                spatialWallpaperRepository = spatialRepo,
                ratingWallpaperRepository = ratingRepo,
                aiWallpaperRepository = aiRepo,
                settingsStore = SettingsDataStore(app),
                loadFeed = {},
            )

            // 1. Discover suggestions include strictly the 3 Title-Index sources (Artworks, Live, 3D Spatial)
            //    and exclude AI Art, Double, Matching, and Rating (all returned suggestions are TITLE type)
            val discoverSuggestions = coordinator.computeSearchSuggestions("neon", HomeTab.DISCOVER)
            val discoverLabels = discoverSuggestions.map { it.label }
            assertTrue(discoverSuggestions.all { it.type == SearchSuggestionType.TITLE })
            assertTrue(discoverLabels.any { it.startsWith("Neon Series") })
            assertTrue(discoverLabels.contains("Neon Drift Live"))
            assertTrue(discoverLabels.contains("Neon Depth Portal"))
            assertFalse(discoverLabels.contains("Neon Dreamscape AI"))
            assertFalse(discoverLabels.contains("Neon Double Exclusive"))
            assertFalse(discoverLabels.contains("Neon Matching Exclusive"))
            assertFalse(discoverLabels.contains("Neon Hot Rating Exclusive"))

            // Deduplicated case-insensitively by normalized label
            val normalizedLabels = discoverSuggestions.map { it.label.removePrefix("#").trim().lowercase() }
            assertEquals(normalizedLabels.distinct().size, normalizedLabels.size)

            // Unified SearchScreen suggestions share the same fair 4-source guarantee & exclusion
            val unifiedSuggestions = coordinator.getUnifiedSearchSuggestions("neon")
            val unifiedLabels = unifiedSuggestions.map { it.label }
            assertTrue(unifiedLabels.contains("Neon Drift Live"))
            assertTrue(unifiedLabels.contains("Neon Depth Portal"))
            assertTrue(unifiedLabels.contains("Neon Dreamscape AI"))
            assertFalse(unifiedLabels.contains("Neon Double Exclusive"))
            assertFalse(unifiedLabels.contains("Neon Matching Exclusive"))
            assertFalse(unifiedLabels.contains("Neon Hot Rating Exclusive"))

            // 2. Artworks pre-verification respects WallpaperFilter (UHD_4K filters out items 6..10 which are 1080p)
            rawState.value = HomeUiState(
                selectedTab = HomeTab.ARTWORKS,
                filter = WallpaperFilter(resolution = ResolutionTier.UHD_4K),
            )
            val uhdSuggestions = coordinator.computeSearchSuggestions("Neon Series 8", HomeTab.ARTWORKS)
            assertTrue("1080p-only series must be dropped under UHD_4K filter", uhdSuggestions.isEmpty())
            val uhdValidSuggestions = coordinator.computeSearchSuggestions("Neon Series 1", HomeTab.ARTWORKS)
            assertTrue(uhdValidSuggestions.any { it.label == "Neon Series 1" })

            // 3. Artworks selectSearchSuggestion clears conflicting selectedCategory for SERIES/TAG
            rawState.value = HomeUiState(
                selectedTab = HomeTab.ARTWORKS,
                staticFilter = StaticFilterState(selectedCategory = "Sci-Fi"),
            )
            coordinator.selectSearchSuggestion(
                LiveSearchSuggestion(
                    label = "Neon Series 2",
                    query = "Neon Series 2",
                    type = SearchSuggestionType.SERIES,
                    count = 1,
                ),
            )
            for (attempt in 0 until 40) {
                if (rawState.value.feedStatus is FeedStatus.Success) break
                Thread.sleep(25L)
            }
            assertNull(rawState.value.staticFilter.selectedCategory)
            assertTrue(rawState.value.feedStatus is FeedStatus.Success)
            val artworksFound = (rawState.value.feedStatus as FeedStatus.Success).items
            assertTrue(artworksFound.any { it.id == "st_neon_2" })
        } finally {
            coordScope.cancel()
        }
    }

    @Test
    fun `executeDiscoverTabSearch hydrates unhydrated Spatial repo from disk without touching AI Art`() = runTest {
        val app = ApplicationProvider.getApplicationContext<Application>() as KuroWallApplication
        val coordScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val staticRepo = StaticCatalogRepository(
                localCache = InMemoryWallpaperLocalCache("""{"version":1,"items":[]}""", clock = { 1_000L }),
                clock = { 2_000L },
            )
            val liveRepo = createLiveRepoWithItems(emptyList())
            val spatialRepo = SpatialWallpaperRepository(
                localCache = InMemoryWallpaperLocalCache(
                    initialJson = """
                        {
                          "version": 1,
                          "items": [
                            {
                              "id": "sp_cold_1",
                              "title": "Astral Horizon",
                              "category": "3D Spatial",
                              "thumbUrl": "https://cdn.example.r2.dev/sp/astral_thumb.webp",
                              "fullUrl": "https://cdn.example.r2.dev/sp/astral_full.webp",
                              "tone": "dark"
                            }
                          ]
                        }
                    """.trimIndent(),
                    clock = { 1_000L },
                ),
                clock = { 2_000L },
            )
            val aiRepo = AiWallpaperRepository(
                localCache = InMemoryWallpaperLocalCache(
                    initialJson = """
                        {
                          "version": 1,
                          "wallpapers": [
                            {
                              "id": "ai_cold_1",
                              "title": "Astral Dreamer",
                              "category": "AI",
                              "thumbUrl": "https://cdn.example.r2.dev/ai/astral_thumb.webp",
                              "fullUrl": "https://cdn.example.r2.dev/ai/astral_full.webp",
                              "tone": "dark"
                            }
                          ]
                        }
                    """.trimIndent(),
                    clock = { 1_000L },
                ),
                clock = { 2_000L },
            )
            // Neither Spatial nor AI is hydrated into RAM yet!
            assertFalse(spatialRepo.hasItemsInMemory)
            assertFalse(aiRepo.hasItemsInMemory)

            val rawState = MutableStateFlow(HomeUiState(selectedTab = HomeTab.DISCOVER))
            val coordinator = SearchCoordinator(
                app = app,
                scope = coordScope,
                rawState = rawState,
                repository = app.container.wallpaperRepository,
                staticCatalogRepository = staticRepo,
                liveWallpaperRepository = liveRepo,
                doubleWallpaperRepository = DoubleWallpaperRepository(),
                matchingWallpaperRepository = MatchingWallpaperRepository(),
                spatialWallpaperRepository = spatialRepo,
                ratingWallpaperRepository = RatingWallpaperRepository(),
                aiWallpaperRepository = aiRepo,
                settingsStore = SettingsDataStore(app),
                loadFeed = {},
            )

            coordinator.submitSearch("Astral")
            for (attempt in 0 until 80) {
                if (rawState.value.discoverItems.isNotEmpty()) break
                Thread.sleep(25L)
            }

            assertTrue(spatialRepo.hasItemsInMemory)
            assertFalse("Discover search must not hydrate or query AI Art repo", aiRepo.hasItemsInMemory)
            val ids = rawState.value.discoverItems.map { it.id }
            assertEquals(listOf("spatial_sp_cold_1"), ids)
        } finally {
            coordScope.cancel()
        }
    }

    @Test
    fun `typing 67 on Discover and Artworks never suggests Armin Arlert index suffix and every suggestion across 5 tabs yields at least 1 wallpaper`() = runTest {
        val app = ApplicationProvider.getApplicationContext<Application>() as KuroWallApplication
        val coordScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val staticRepo = StaticCatalogRepository(
                localCache = InMemoryWallpaperLocalCache(
                    initialJson = """
                        {
                          "version": 1,
                          "items": [
                            {
                              "id": "st_armin_67",
                              "title": "Armin Arlert – #0067",
                              "series": "Armin Arlert",
                              "seriesKey": "arminarlert",
                              "category": "Anime",
                              "tags": ["titan", "neon"],
                              "tone": "dark",
                              "dominantColor": "#1A1A2E",
                              "searchKey": "armin arlert anime dark titan neon",
                              "thumbUrl": "https://cdn.example.r2.dev/st/armin67_t.webp",
                              "fullUrl": "https://cdn.example.r2.dev/st/armin67_f.webp",
                              "width": 2160,
                              "height": 3840
                            },
                            {
                              "id": "st_armin_167",
                              "title": "Armin Arlert – #0167",
                              "series": "Armin Arlert",
                              "seriesKey": "arminarlert",
                              "category": "Anime",
                              "tags": ["ocean", "blonde"],
                              "tone": "light",
                              "dominantColor": "#2E86DE",
                              "searchKey": "armin arlert anime light ocean blonde",
                              "thumbUrl": "https://cdn.example.r2.dev/st/armin167_t.webp",
                              "fullUrl": "https://cdn.example.r2.dev/st/armin167_f.webp",
                              "width": 2160,
                              "height": 3840
                            },
                            {
                              "id": "st_cyber_1",
                              "title": "Cyberpunk 2077 – #0001",
                              "series": "Cyberpunk 2077",
                              "seriesKey": "cyberpunk2077",
                              "category": "Anime",
                              "tags": ["cyber", "neon"],
                              "tone": "dark",
                              "dominantColor": "#E91E63",
                              "searchKey": "cyberpunk 2077 anime dark cyber neon",
                              "thumbUrl": "https://cdn.example.r2.dev/st/cp_t.webp",
                              "fullUrl": "https://cdn.example.r2.dev/st/cp_f.webp",
                              "width": 2160,
                              "height": 3840
                            }
                          ]
                        }
                    """.trimIndent(),
                    clock = { 1_000L },
                ),
                clock = { 2_000L },
            )
            assertTrue(staticRepo.hydrateFromDiskIfNeeded())

            val liveRepo = createLiveRepoWithItems(
                listOf(
                    LiveWallpaperItem(
                        id = "lv_r34",
                        slug = "skyline-r34",
                        title = "Black Nissan Skyline R 34",
                        category = "Cars",
                        series = "Nissan Skyline",
                        tags = listOf("jdm", "neon", "slive"),
                        thumbUrl = "https://cdn.example.r2.dev/lv/r34_t.webp",
                        previewUrl = "https://cdn.example.r2.dev/lv/r34_p.mp4",
                        fullUrl = "https://cdn.example.r2.dev/lv/r34_f.mp4",
                    ),
                    LiveWallpaperItem(
                        id = "lv_gt500",
                        slug = "mustang-gt500",
                        title = "Mustang GT 500 Neon",
                        category = "Cars",
                        series = "Ford Mustang",
                        tags = listOf("muscle", "neon"),
                        thumbUrl = "https://cdn.example.r2.dev/lv/gt_t.webp",
                        previewUrl = "https://cdn.example.r2.dev/lv/gt_p.mp4",
                        fullUrl = "https://cdn.example.r2.dev/lv/gt_f.mp4",
                    ),
                ),
            )
            liveRepo.fetchLiveWallpapers(forceRefresh = true)

            val spatialRepo = SpatialWallpaperRepository(
                localCache = InMemoryWallpaperLocalCache(
                    initialJson = """
                        {
                          "version": 1,
                          "items": [
                            {
                              "id": "sp_samurai_1",
                              "title": "Neon Samurai Shrine",
                              "category": "3D Spatial",
                              "thumbUrl": "https://cdn.example.r2.dev/sp/s1_t.webp",
                              "fullUrl": "https://cdn.example.r2.dev/sp/s1_f.webp",
                              "tone": "dark",
                              "dominantColor": "#E53935"
                            },
                            {
                              "id": "sp_samurai_2",
                              "title": "Crimson Samurai Blade",
                              "category": "3D Spatial",
                              "thumbUrl": "https://cdn.example.r2.dev/sp/s2_t.webp",
                              "fullUrl": "https://cdn.example.r2.dev/sp/s2_f.webp",
                              "tone": "dark",
                              "dominantColor": "#E53935"
                            }
                          ]
                        }
                    """.trimIndent(),
                    clock = { 1_000L },
                ),
                clock = { 2_000L },
            )
            assertTrue(spatialRepo.hydrateFromDiskIfNeeded())

            val aiRepo = AiWallpaperRepository(
                localCache = InMemoryWallpaperLocalCache(
                    initialJson = """
                        {
                          "version": 1,
                          "wallpapers": [
                            {
                              "id": "ai_shrine_1",
                              "title": "Neon Shrine Torii",
                              "category": "AI",
                              "thumbUrl": "https://cdn.example.r2.dev/ai/a1_t.webp",
                              "fullUrl": "https://cdn.example.r2.dev/ai/a1_f.webp",
                              "tone": "dark",
                              "dominantColor": "#6C5CE7"
                            },
                            {
                              "id": "ai_shrine_2",
                              "title": "Twilight Shrine Moon",
                              "category": "AI",
                              "thumbUrl": "https://cdn.example.r2.dev/ai/a2_t.webp",
                              "fullUrl": "https://cdn.example.r2.dev/ai/a2_f.webp",
                              "tone": "dark",
                              "dominantColor": "#6C5CE7"
                            }
                          ]
                        }
                    """.trimIndent(),
                    clock = { 1_000L },
                ),
                clock = { 2_000L },
            )
            assertTrue(aiRepo.hydrateFromDiskIfNeeded())

            val rawState = MutableStateFlow(HomeUiState(selectedTab = HomeTab.DISCOVER))
            val coordinator = SearchCoordinator(
                app = app,
                scope = coordScope,
                rawState = rawState,
                repository = app.container.wallpaperRepository,
                staticCatalogRepository = staticRepo,
                liveWallpaperRepository = liveRepo,
                doubleWallpaperRepository = DoubleWallpaperRepository(),
                matchingWallpaperRepository = MatchingWallpaperRepository(),
                spatialWallpaperRepository = spatialRepo,
                ratingWallpaperRepository = RatingWallpaperRepository(),
                aiWallpaperRepository = aiRepo,
                settingsStore = SettingsDataStore(app),
                loadFeed = {
                    val snap = rawState.value
                    if (snap.selectedTab == HomeTab.LIVE) {
                        val liveRes = liveRepo.getCachedCatalogSnapshot(snap.liveFilter, page = 1)?.items.orEmpty()
                        rawState.value = snap.copy(
                            liveItems = liveRes,
                            feedStatus = FeedStatus.Success(liveRes),
                        )
                    }
                },
            )

            // 1. Typing "67" on Discover AND Artworks MUST NOT suggest "Armin Arlert – #0067"
            for (tab in listOf(HomeTab.DISCOVER, HomeTab.ARTWORKS)) {
                rawState.value = HomeUiState(selectedTab = tab)
                val suggestions67 = coordinator.computeSearchSuggestions("67", tab)
                assertTrue(
                    "Typing '67' on $tab must never suggest catalog index suffixes",
                    suggestions67.none { it.label.contains("#0067") || it.label.contains("#0167") },
                )
                assertTrue("Expected zero suggestions for '67' on $tab", suggestions67.isEmpty())
            }

            // 2. Every returned suggestion across Discover, Artworks, Live, AI Art, and 3D Spatial
            //    MUST yield >= 1 wallpaper when selected!
            val tabQueryCases = listOf(
                HomeTab.DISCOVER to listOf("armin", "neon", "cyber"),
                HomeTab.ARTWORKS to listOf("armin", "cyber"),
                HomeTab.LIVE to listOf("skyline", "neon", "cars"),
                HomeTab.AI_ART to listOf("shrine", "neon"),
                HomeTab.SPATIAL_3D to listOf("samurai", "neon"),
            )

            for ((tab, queries) in tabQueryCases) {
                for (q in queries) {
                    rawState.value = HomeUiState(selectedTab = tab, isLiveTab = tab == HomeTab.LIVE)
                    val suggestions = coordinator.computeSearchSuggestions(q, tab)
                    assertTrue("Expected non-empty suggestions for '$q' on $tab", suggestions.isNotEmpty())

                    for (suggestion in suggestions) {
                        rawState.value = HomeUiState(
                            selectedTab = tab,
                            isLiveTab = tab == HomeTab.LIVE,
                            feedStatus = FeedStatus.Loading,
                            discoverItems = emptyList(),
                            artworksItems = emptyList(),
                            liveItems = emptyList(),
                            aiArtItems = emptyList(),
                            spatialWallpapers = emptyList(),
                        )
                        coordinator.selectSearchSuggestion(suggestion)

                        var matchedCount = 0
                        for (attempt in 0 until 60) {
                            val st = rawState.value
                            matchedCount = when (tab) {
                                HomeTab.DISCOVER -> st.discoverItems.size
                                HomeTab.ARTWORKS -> st.artworksItems.size
                                HomeTab.LIVE -> st.liveItems.size
                                HomeTab.AI_ART -> st.aiArtItems.size
                                HomeTab.SPATIAL_3D -> st.spatialWallpapers.size
                                else -> 0
                            }
                            if (matchedCount > 0) break
                            Thread.sleep(15L)
                        }
                        assertTrue(
                            "Selecting suggestion 'suggestion.label'({suggestion.type}) on $tab returned 0 wallpapers!",
                            matchedCount >= 1,
                        )
                    }
                }
            }
        } finally {
            coordScope.cancel()
        }
    }

    @Test
    fun `discover search returns title-matched items strictly from Artworks Live and 3D Spatial and excludes AI Double Matching and Rating`() = runTest {
        val app = ApplicationProvider.getApplicationContext<Application>() as KuroWallApplication
        val coordScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val staticRepo = StaticCatalogRepository(
                localCache = InMemoryWallpaperLocalCache(
                    initialJson = """
                        {
                          "version": 1,
                          "items": [
                            {
                              "id": "st_neon_only",
                              "title": "Neon Tokyo – #0001",
                              "series": "Neon Tokyo",
                              "seriesKey": "neontokyo",
                              "category": "Anime",
                              "tags": ["neon"],
                              "tone": "dark",
                              "dominantColor": "#6C5CE7",
                              "searchKey": "neon tokyo anime dark neon",
                              "thumbUrl": "https://cdn.example.r2.dev/st/nt_t.webp",
                              "fullUrl": "https://cdn.example.r2.dev/st/nt_f.webp",
                              "width": 2160,
                              "height": 3840
                            },
                            {
                              "id": "st_tag_only_neon",
                              "title": "Sakura Garden – #0002",
                              "series": "Sakura Garden",
                              "seriesKey": "sakuragarden",
                              "category": "Anime",
                              "tags": ["neon"],
                              "tone": "dark",
                              "dominantColor": "#6C5CE7",
                              "searchKey": "sakura garden anime dark neon",
                              "thumbUrl": "https://cdn.example.r2.dev/st/sg_t.webp",
                              "fullUrl": "https://cdn.example.r2.dev/st/sg_f.webp",
                              "width": 2160,
                              "height": 3840
                            }
                          ]
                        }
                    """.trimIndent(),
                    clock = { 1_000L },
                ),
                clock = { 2_000L },
            )
            assertTrue(staticRepo.hydrateFromDiskIfNeeded())

            val liveRepo = createLiveRepoWithItems(
                listOf(
                    LiveWallpaperItem(
                        id = "lv_neon_only",
                        slug = "neon-street",
                        title = "Neon Street Rain",
                        category = "City",
                        series = "Neon Street",
                        tags = listOf("neon", "rain"),
                        thumbUrl = "https://cdn.example.r2.dev/lv/ns_t.webp",
                        previewUrl = "https://cdn.example.r2.dev/lv/ns_p.mp4",
                        fullUrl = "https://cdn.example.r2.dev/lv/ns_f.mp4",
                    ),
                ),
            )
            liveRepo.fetchLiveWallpapers(forceRefresh = true)

            val spatialRepo = SpatialWallpaperRepository(
                localCache = InMemoryWallpaperLocalCache(
                    initialJson = """
                        {
                          "version": 1,
                          "items": [
                            {
                              "id": "sp_neon_only",
                              "title": "Neon Horizon 3D",
                              "category": "3D Spatial",
                              "thumbUrl": "https://cdn.example.r2.dev/sp/nh_t.webp",
                              "fullUrl": "https://cdn.example.r2.dev/sp/nh_f.webp",
                              "tone": "dark"
                            }
                          ]
                        }
                    """.trimIndent(),
                    clock = { 1_000L },
                ),
                clock = { 2_000L },
            )
            assertTrue(spatialRepo.hydrateFromDiskIfNeeded())

            val aiRepo = AiWallpaperRepository(
                localCache = InMemoryWallpaperLocalCache(
                    initialJson = """
                        {
                          "version": 1,
                          "wallpapers": [
                            {
                              "id": "ai_neon_only",
                              "title": "Neon Dream AI",
                              "category": "AI",
                              "thumbUrl": "https://cdn.example.r2.dev/ai/nd_t.webp",
                              "fullUrl": "https://cdn.example.r2.dev/ai/nd_f.webp",
                              "tone": "dark"
                            }
                          ]
                        }
                    """.trimIndent(),
                    clock = { 1_000L },
                ),
                clock = { 2_000L },
            )
            assertTrue(aiRepo.hydrateFromDiskIfNeeded())

            val doubleRepo = DoubleWallpaperRepository(
                localCache = InMemoryWallpaperLocalCache(
                    initialJson = """
                        {
                          "version": 1,
                          "items": [
                            {
                              "id": "dbl_neon_forbidden",
                              "title": "Neon Double Pair",
                              "lockThumbUrl": "https://cdn.example.r2.dev/d/l_t.webp",
                              "lockFullUrl": "https://cdn.example.r2.dev/d/l_f.webp",
                              "homeThumbUrl": "https://cdn.example.r2.dev/d/h_t.webp",
                              "homeFullUrl": "https://cdn.example.r2.dev/d/h_f.webp"
                            }
                          ]
                        }
                    """.trimIndent(),
                    clock = { 1_000L },
                ),
                clock = { 2_000L },
            )
            assertTrue(doubleRepo.hydrateFromDiskIfNeeded())

            val matchingRepo = MatchingWallpaperRepository(
                localCache = InMemoryWallpaperLocalCache(
                    initialJson = """
                        {
                          "version": 1,
                          "wallpapers": [
                            {
                              "id": "match_neon_forbidden",
                              "title": "Neon Couple Matching",
                              "tags": ["neon"],
                              "images": [
                                {"thumbUrl": "https://cdn.example.r2.dev/m/a.webp", "fullUrl": "https://cdn.example.r2.dev/m/a_f.webp"},
                                {"thumbUrl": "https://cdn.example.r2.dev/m/b.webp", "fullUrl": "https://cdn.example.r2.dev/m/b_f.webp"}
                              ]
                            }
                          ]
                        }
                    """.trimIndent(),
                    clock = { 1_000L },
                ),
                clock = { 2_000L },
            )
            assertTrue(matchingRepo.hydrateFromDiskIfNeeded())

            val ratingRepo = RatingWallpaperRepository(
                localCache = InMemoryWallpaperLocalCache(
                    initialJson = """
                        {
                          "version": 1,
                          "wallpapers": [
                            {
                              "id": "hot_neon_forbidden",
                              "title": "Neon Rating Exclusive",
                              "thumbUrl": "https://cdn.example.r2.dev/r/1_t.webp",
                              "fullUrl": "https://cdn.example.r2.dev/r/1_f.webp"
                            }
                          ]
                        }
                    """.trimIndent(),
                    clock = { 1_000L },
                ),
                clock = { 2_000L },
            )
            assertTrue(ratingRepo.hydrateFromDiskIfNeeded())

            var loadFeedCalls = 0
            val rawState = MutableStateFlow(HomeUiState(selectedTab = HomeTab.DISCOVER))
            val coordinator = SearchCoordinator(
                app = app,
                scope = coordScope,
                rawState = rawState,
                repository = app.container.wallpaperRepository,
                staticCatalogRepository = staticRepo,
                liveWallpaperRepository = liveRepo,
                doubleWallpaperRepository = doubleRepo,
                matchingWallpaperRepository = matchingRepo,
                spatialWallpaperRepository = spatialRepo,
                ratingWallpaperRepository = ratingRepo,
                aiWallpaperRepository = aiRepo,
                settingsStore = SettingsDataStore(app),
                loadFeed = { loadFeedCalls++ },
            )

            // Typing non-empty text on Discover MUST NOT run executeDiscoverTabSearch behind the keyboard
            coordinator.onSearchInputChange("Neon")
            Thread.sleep(120L)
            assertTrue(
                "Typing on Discover should show suggestions without mutating discoverItems grid",
                rawState.value.discoverItems.isEmpty(),
            )
            assertTrue(
                "Typing on Discover should quickly populate suggestions",
                rawState.value.searchSuggestions.isNotEmpty(),
            )

            // Submitting search runs title-only search strictly across Artworks, Live, and 3D Spatial
            coordinator.submitSearch("Neon")
            for (attempt in 0 until 80) {
                if (rawState.value.discoverItems.size >= 3) break
                Thread.sleep(20L)
            }

            val ids = rawState.value.discoverItems.map { it.id }
            assertEquals(3, ids.size)
            assertTrue("Expected static JSON item in Discover search", ids.contains("st_neon_only"))
            assertTrue("Expected live JSON item in Discover search", ids.contains("lv_neon_only"))
            assertTrue("Expected 3D spatial JSON item in Discover search", ids.contains("spatial_sp_neon_only"))

            // Tag-only item, AI Art, Double, Matching, and Rating MUST NEVER appear in Discover search results
            assertFalse("Tag-only item must not match title-only Discover search", ids.contains("st_tag_only_neon"))
            assertFalse("AI Art must not appear in Discover search", ids.contains("ai_neon_only"))
            assertFalse(ids.any { it.contains("dbl_") || it.contains("match_") || it.contains("hot_") })

            // Clearing the Discover search input restores default Discover feed via loadFeed
            val beforeClearCalls = loadFeedCalls
            coordinator.onSearchInputChange("")
            for (attempt in 0 until 40) {
                if (loadFeedCalls > beforeClearCalls) break
                Thread.sleep(15L)
            }
            assertTrue("Clearing Discover search input must restore default feed", loadFeedCalls > beforeClearCalls)
        } finally {
            coordScope.cancel()
        }
    }

    @Test
    fun `discover single-letter suggestion lookup on large catalog completes instantly without full-catalog verification`() = runTest {
        val app = ApplicationProvider.getApplicationContext<Application>() as KuroWallApplication
        val coordScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            // Build a production-scale dataset: 6,000 Static (400 series), 1,800 Live, 120 Spatial
            val staticJson = buildString(600_000) {
                append("""{"version":1,"items":[""")
                for (i in 0 until 6_000) {
                    if (i > 0) append(',')
                    val seriesIdx = i % 400
                    val title = if (seriesIdx % 2 == 0) "Obito Hero seriesIdx–#{(i + 1).toString().padStart(4, '0')}" else "Zoro Blade seriesIdx–#{(i + 1).toString().padStart(4, '0')}"
                    append("""{"id":"st_i","title":"title","series":"Series seriesIdx","seriesKey":"seriesseriesIdx","category":"Anime","thumbUrl":"https://cdn.example.r2.dev/st/i.webp","fullUrl":"https://cdn.example.r2.dev/st/fi.webp","width":2160,"height":3840}""")
                }
                append("]}")
            }
            val staticRepo = StaticCatalogRepository(
                localCache = InMemoryWallpaperLocalCache(initialJson = staticJson, clock = { 1_000L }),
                clock = { 2_000L },
            )
            assertTrue(staticRepo.hydrateFromDiskIfNeeded())

            val liveItems = (0 until 1_800).map { i ->
                LiveWallpaperItem(
                    id = "lv_$i",
                    slug = "live-$i",
                    title = if (i % 3 == 0) "Ocean Drift $i – #0001" else "Shadow Fox $i",
                    category = "Anime",
                    series = "Live Series ${i % 100}",
                    tags = listOf("anime", "neon"),
                    thumbUrl = "https://cdn.example.r2.dev/lv/$i.webp",
                    previewUrl = "https://cdn.example.r2.dev/lv/$i.mp4",
                    fullUrl = "https://cdn.example.r2.dev/lv/f$i.mp4",
                )
            }
            val liveRepo = createLiveRepoWithItems(liveItems)
            liveRepo.fetchLiveWallpapers(forceRefresh = true)

            val spatialJson = buildString(32_000) {
                append("""{"version":1,"items":[""")
                for (i in 0 until 120) {
                    if (i > 0) append(',')
                    val title = if (i % 2 == 0) "Orbital Sanctuary $i" else "Crimson Depth $i"
                    append("""{"id":"sp_i","title":"title","category":"3D Spatial","thumbUrl":"https://cdn.example.r2.dev/sp/i.webp","fullUrl":"https://cdn.example.r2.dev/sp/fi.webp","tone":"dark"}""")
                }
                append("]}")
            }
            val spatialRepo = SpatialWallpaperRepository(
                localCache = InMemoryWallpaperLocalCache(initialJson = spatialJson, clock = { 1_000L }),
                clock = { 2_000L },
            )
            assertTrue(spatialRepo.hydrateFromDiskIfNeeded())

            val rawState = MutableStateFlow(HomeUiState(selectedTab = HomeTab.DISCOVER))
            val coordinator = SearchCoordinator(
                app = app,
                scope = coordScope,
                rawState = rawState,
                repository = app.container.wallpaperRepository,
                staticCatalogRepository = staticRepo,
                liveWallpaperRepository = liveRepo,
                doubleWallpaperRepository = DoubleWallpaperRepository(),
                matchingWallpaperRepository = MatchingWallpaperRepository(),
                spatialWallpaperRepository = spatialRepo,
                ratingWallpaperRepository = RatingWallpaperRepository(),
                aiWallpaperRepository = AiWallpaperRepository(),
                settingsStore = SettingsDataStore(app),
                loadFeed = {},
            )

            // Warm up JIT once, then benchmark single-letter "o" lookup
            coordinator.computeSearchSuggestions("o", HomeTab.DISCOVER)
            val startNs = System.nanoTime()
            val suggestions = coordinator.computeSearchSuggestions("o", HomeTab.DISCOVER)
            val elapsedMs = (System.nanoTime() - startNs) / 1_000_000L

            assertTrue(
                "Discover suggestion lookup for 'o' on 7,920 items took ${elapsedMs}ms (expected < 100ms)",
                elapsedMs < 100L,
            )
            assertEquals(8, suggestions.size)
            assertTrue(suggestions.all { it.type == SearchSuggestionType.TITLE })
            assertTrue("No index suffixes allowed in suggestions", suggestions.none { it.label.contains("#0001") })

            // Balanced representation across all 3 sources (Artworks, Live, 3D Spatial)
            val labels = suggestions.map { it.label }
            assertTrue("Expected Artworks title in balanced results", labels.any { it.startsWith("Obito Hero") })
            assertTrue("Expected Live title in balanced results", labels.any { it.startsWith("Ocean Drift") })
            assertTrue("Expected 3D Spatial title in balanced results", labels.any { it.startsWith("Orbital Sanctuary") })

            // Every returned suggestion yields >= 1 item when selected
            for (s in suggestions) {
                val hits = staticRepo.searchByTitleOnlyInMemory(s.query).size +
                        liveRepo.searchByTitleOnlyInMemory(s.query).size +
                        spatialRepo.searchByTitleOnlyInMemory(s.query).size
                assertTrue("Suggestion '${s.label}' must yield >= 1 wallpaper", hits >= 1)
            }
        } finally {
            coordScope.cancel()
        }
    }

    @Test
    fun `unified SearchScreen suggestions on large 4-source catalog run instantly and every suggestion yields results`() = runTest {
        val app = ApplicationProvider.getApplicationContext<Application>() as KuroWallApplication
        val coordScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val staticJson = buildString(400_000) {
                append("""{"version":1,"items":[""")
                append("""{"id":"st_g5","title":"Luffy Gear 5 – #0042","series":"One Piece","seriesKey":"onepiece","category":"Anime","thumbUrl":"https://cdn.example.r2.dev/st/g5.webp","fullUrl":"https://cdn.example.r2.dev/st/g5_f.webp","width":2160,"height":3840}""")
                for (i in 0 until 4_000) {
                    val seriesIdx = i % 250
                    val title = if (seriesIdx % 2 == 0) "One Piece Vista seriesIdx–#{(i + 1).toString().padStart(4, '0')}" else "Zoro Slash seriesIdx–#{(i + 1).toString().padStart(4, '0')}"
                    append(""",{"id":"st_i","title":"title","series":"Series seriesIdx","seriesKey":"seriesseriesIdx","category":"Anime","thumbUrl":"https://cdn.example.r2.dev/st/i.webp","fullUrl":"https://cdn.example.r2.dev/st/fi.webp","width":2160,"height":3840}""")
                }
                append("]}")
            }
            val staticRepo = StaticCatalogRepository(
                localCache = InMemoryWallpaperLocalCache(initialJson = staticJson, clock = { 1_000L }),
                clock = { 2_000L },
            )
            assertTrue(staticRepo.hydrateFromDiskIfNeeded())

            val liveItems = buildList {
                add(
                    LiveWallpaperItem(
                        id = "lv_g5",
                        slug = "gear-5-live",
                        title = "Gear 5 Awakening – #0009",
                        category = "Anime",
                        series = "One Piece",
                        tags = listOf("anime", "slive"),
                        thumbUrl = "https://cdn.example.r2.dev/lv/g5.webp",
                        previewUrl = "https://cdn.example.r2.dev/lv/g5.mp4",
                        fullUrl = "https://cdn.example.r2.dev/lv/g5_f.mp4",
                    ),
                )
                for (i in 0 until 1_200) {
                    add(
                        LiveWallpaperItem(
                            id = "lv_$i",
                            slug = "live-$i",
                            title = if (i % 3 == 0) "Ocean Pulse $i – #0001" else "Dark Flame $i",
                            category = "Anime",
                            series = "Live Series ${i % 80}",
                            tags = listOf("anime", "neon"),
                            thumbUrl = "https://cdn.example.r2.dev/lv/$i.webp",
                            previewUrl = "https://cdn.example.r2.dev/lv/$i.mp4",
                            fullUrl = "https://cdn.example.r2.dev/lv/f$i.mp4",
                        ),
                    )
                }
            }
            val liveRepo = createLiveRepoWithItems(liveItems)
            liveRepo.fetchLiveWallpapers(forceRefresh = true)

            val spatialJson = buildString(20_000) {
                append("""{"version":1,"items":[""")
                for (i in 0 until 80) {
                    if (i > 0) append(',')
                    val title = if (i % 2 == 0) "Orbital Rift $i" else "Crimson Depth $i"
                    append("""{"id":"sp_i","title":"title","category":"3D Spatial","thumbUrl":"https://cdn.example.r2.dev/sp/i.webp","fullUrl":"https://cdn.example.r2.dev/sp/fi.webp","tone":"dark"}""")
                }
                append("]}")
            }
            val spatialRepo = SpatialWallpaperRepository(
                localCache = InMemoryWallpaperLocalCache(initialJson = spatialJson, clock = { 1_000L }),
                clock = { 2_000L },
            )
            assertTrue(spatialRepo.hydrateFromDiskIfNeeded())

            val aiJson = buildString(20_000) {
                append("""{"version":1,"wallpapers":[""")
                for (i in 0 until 80) {
                    if (i > 0) append(',')
                    val title = if (i % 2 == 0) "Obsidian Temple $i – #0003" else "Cyber Shrine $i"
                    append("""{"id":"ai_i","title":"title","thumbUrl":"https://cdn.example.r2.dev/ai/i.webp","fullUrl":"https://cdn.example.r2.dev/ai/fi.webp","tone":"dark"}""")
                }
                append("]}")
            }
            val aiRepo = AiWallpaperRepository(
                localCache = InMemoryWallpaperLocalCache(initialJson = aiJson, clock = { 1_000L }),
                clock = { 2_000L },
            )
            assertTrue(aiRepo.hydrateFromDiskIfNeeded())

            val coordinator = SearchCoordinator(
                app = app,
                scope = coordScope,
                rawState = MutableStateFlow(HomeUiState(selectedTab = HomeTab.DISCOVER)),
                repository = app.container.wallpaperRepository,
                staticCatalogRepository = staticRepo,
                liveWallpaperRepository = liveRepo,
                doubleWallpaperRepository = DoubleWallpaperRepository(),
                matchingWallpaperRepository = MatchingWallpaperRepository(),
                spatialWallpaperRepository = spatialRepo,
                ratingWallpaperRepository = RatingWallpaperRepository(),
                aiWallpaperRepository = aiRepo,
                settingsStore = SettingsDataStore(app),
                loadFeed = {},
            )

            // 1. Query "gear5" matches normalized "Gear 5" cleanly without "#0042"/"#0009"
            val gear5Suggestions = coordinator.getUnifiedSearchSuggestions("gear5")
            assertTrue(gear5Suggestions.isNotEmpty())
            assertTrue(gear5Suggestions.any { it.label == "Luffy Gear 5" })
            assertTrue(gear5Suggestions.any { it.label == "Gear 5 Awakening" })
            assertTrue(gear5Suggestions.none { it.label.contains("#00") })

            // 2. Single-letter "o" benchmark across 5,361 items across 4 sources
            coordinator.getUnifiedSearchSuggestions("o")
            val startNs = System.nanoTime()
            val singleLetterSuggestions = coordinator.getUnifiedSearchSuggestions("o")
            val elapsedMs = (System.nanoTime() - startNs) / 1_000_000L

            assertTrue(
                "Unified SearchScreen suggestion lookup for 'o' took ${elapsedMs}ms (expected < 100ms)",
                elapsedMs < 100L,
            )
            assertEquals(10, singleLetterSuggestions.size)
            val labels = singleLetterSuggestions.map { it.label }
            assertTrue("Expected Artworks title", labels.any { it.startsWith("One Piece Vista") })
            assertTrue("Expected Live title", labels.any { it.startsWith("Ocean Pulse") })
            assertTrue("Expected 3D Spatial title", labels.any { it.startsWith("Orbital Rift") })
            assertTrue("Expected AI Art title", labels.any { it.startsWith("Obsidian Temple") })
            assertTrue("Excluded keywords must never appear", coordinator.getUnifiedSearchSuggestions("double").isEmpty())

            // 3. Every returned suggestion yields >= 1 wallpaper when executed via executeUnifiedSearch
            for (s in (gear5Suggestions + singleLetterSuggestions.take(4))) {
                val found = coordinator.executeUnifiedSearch(SearchFilterState(submittedQuery = s.query))
                assertTrue("Unified search for '${s.label}' must yield >= 1 wallpaper", found.isNotEmpty())
            }
        } finally {
            coordScope.cancel()
        }
    }

    @Test
    fun `all 7 remaining Home tabs return instant prebuilt suggestions and selectSearchSuggestion yields results`() = runTest {
        val app = ApplicationProvider.getApplicationContext<Application>() as KuroWallApplication
        val coordScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val staticRepo = StaticCatalogRepository(
                localCache = InMemoryWallpaperLocalCache(
                    initialJson = """
                        {
                          "version": 1,
                          "items": [
                            {"id":"st_1","title":"Sakura Horizon – #0001","series":"Sakura Chronicle","seriesKey":"sakurachronicle","category":"Anime","tags":["sakura","blossom"],"thumbUrl":"https://cdn.example.r2.dev/st/1.webp","fullUrl":"https://cdn.example.r2.dev/st/1_f.webp","width":2160,"height":3840}
                          ]
                        }
                    """.trimIndent(),
                    clock = { 1_000L },
                ),
                clock = { 2_000L },
            )
            assertTrue(staticRepo.hydrateFromDiskIfNeeded())

            val liveRepo = createLiveRepoWithItems(
                listOf(
                    LiveWallpaperItem(
                        id = "lv_1",
                        slug = "sakura-wind",
                        title = "Sakura Wind Live – #0002",
                        category = "Anime",
                        series = "Sakura Live",
                        tags = listOf("sakura", "slive"),
                        thumbUrl = "https://cdn.example.r2.dev/lv/1.webp",
                        previewUrl = "https://cdn.example.r2.dev/lv/1.mp4",
                        fullUrl = "https://cdn.example.r2.dev/lv/1_f.mp4",
                    ),
                ),
            )
            liveRepo.fetchLiveWallpapers(forceRefresh = true)

            val spatialRepo = SpatialWallpaperRepository(
                localCache = InMemoryWallpaperLocalCache(
                    initialJson = """
                        {
                          "version": 1,
                          "items": [
                            {"id":"sp_1","title":"Sakura Depth Gate","category":"3D Spatial","thumbUrl":"https://cdn.example.r2.dev/sp/1.webp","fullUrl":"https://cdn.example.r2.dev/sp/1_f.webp","tone":"dark"}
                          ]
                        }
                    """.trimIndent(),
                    clock = { 1_000L },
                ),
                clock = { 2_000L },
            )
            assertTrue(spatialRepo.hydrateFromDiskIfNeeded())

            val aiRepo = AiWallpaperRepository(
                localCache = InMemoryWallpaperLocalCache(
                    initialJson = """
                        {
                          "version": 1,
                          "wallpapers": [
                            {"id":"ai_1","title":"Sakura Dream AI","thumbUrl":"https://cdn.example.r2.dev/ai/1.webp","fullUrl":"https://cdn.example.r2.dev/ai/1_f.webp","tone":"pastel"}
                          ]
                        }
                    """.trimIndent(),
                    clock = { 1_000L },
                ),
                clock = { 2_000L },
            )
            assertTrue(aiRepo.hydrateFromDiskIfNeeded())

            val doubleRepo = DoubleWallpaperRepository(
                localCache = InMemoryWallpaperLocalCache(
                    initialJson = """
                        {
                          "version": 1,
                          "items": [
                            {"id":"dbl_1","title":"Sakura Twin Pair – #0007","lockThumbUrl":"https://cdn.example.r2.dev/d/1_lt.webp","lockFullUrl":"https://cdn.example.r2.dev/d/1_lf.webp","homeThumbUrl":"https://cdn.example.r2.dev/d/1_ht.webp","homeFullUrl":"https://cdn.example.r2.dev/d/1_hf.webp"}
                          ]
                        }
                    """.trimIndent(),
                    clock = { 1_000L },
                ),
                clock = { 2_000L },
            )
            assertTrue(doubleRepo.hydrateFromDiskIfNeeded())

            val matchingRepo = MatchingWallpaperRepository(
                localCache = InMemoryWallpaperLocalCache(
                    initialJson = """
                        {
                          "version": 1,
                          "wallpapers": [
                            {
                              "id": "match_1",
                              "title": "Sakura Duo Set",
                              "phoneCount": 2,
                              "tags": ["couple", "sakura"],
                              "images": [
                                {"label":"Left","thumbUrl":"https://cdn.example.r2.dev/m/1_a.webp","fullUrl":"https://cdn.example.r2.dev/m/1_af.webp"},
                                {"label":"Right","thumbUrl":"https://cdn.example.r2.dev/m/1_b.webp","fullUrl":"https://cdn.example.r2.dev/m/1_bf.webp"}
                              ]
                            }
                          ]
                        }
                    """.trimIndent(),
                    clock = { 1_000L },
                ),
                clock = { 2_000L },
            )
            assertTrue(matchingRepo.hydrateFromDiskIfNeeded())

            val ratingRepo = RatingWallpaperRepository(
                localCache = InMemoryWallpaperLocalCache(
                    initialJson = """
                        {
                          "version": 1,
                          "wallpapers": [
                            {"id":"hot_1","title":"Sakura Top Rated – #0010","thumbUrl":"https://cdn.example.r2.dev/h/1.webp","fullUrl":"https://cdn.example.r2.dev/h/1_f.webp","tone":"bright"}
                          ]
                        }
                    """.trimIndent(),
                    clock = { 1_000L },
                ),
                clock = { 2_000L },
            )
            assertTrue(ratingRepo.hydrateFromDiskIfNeeded())

            var liveLoadFeedCalls = 0
            val rawState = MutableStateFlow(HomeUiState(selectedTab = HomeTab.ARTWORKS))
            val coordinator = SearchCoordinator(
                app = app,
                scope = coordScope,
                rawState = rawState,
                repository = app.container.wallpaperRepository,
                staticCatalogRepository = staticRepo,
                liveWallpaperRepository = liveRepo,
                doubleWallpaperRepository = doubleRepo,
                matchingWallpaperRepository = matchingRepo,
                spatialWallpaperRepository = spatialRepo,
                ratingWallpaperRepository = ratingRepo,
                aiWallpaperRepository = aiRepo,
                settingsStore = SettingsDataStore(app),
                loadFeed = { liveLoadFeedCalls++ },
            )

            // 1. ARTWORKS
            rawState.value = HomeUiState(selectedTab = HomeTab.ARTWORKS)
            val artSug = coordinator.computeSearchSuggestions("sakura", HomeTab.ARTWORKS)
            assertTrue(artSug.isNotEmpty())
            coordinator.selectSearchSuggestion(artSug.first())
            for (i in 0 until 30) {
                if (rawState.value.artworksItems.isNotEmpty()) break
                Thread.sleep(15L)
            }
            assertTrue(rawState.value.artworksItems.any { it.id == "st_1" })

            // 2. LIVE
            rawState.value = HomeUiState(selectedTab = HomeTab.LIVE)
            val liveSug = coordinator.computeSearchSuggestions("sakura", HomeTab.LIVE)
            assertTrue(liveSug.isNotEmpty())
            assertTrue(liveSug.none { it.label.contains("slive", ignoreCase = true) })
            val beforeLiveCalls = liveLoadFeedCalls
            coordinator.selectSearchSuggestion(liveSug.first())
            assertTrue(liveLoadFeedCalls > beforeLiveCalls)

            // 3. SPATIAL_3D
            rawState.value = HomeUiState(selectedTab = HomeTab.SPATIAL_3D)
            val spatialSug = coordinator.computeSearchSuggestions("sakura", HomeTab.SPATIAL_3D)
            assertTrue(spatialSug.any { it.label == "Sakura Depth Gate" })
            coordinator.selectSearchSuggestion(spatialSug.first())
            for (i in 0 until 30) {
                if (rawState.value.spatialWallpapers.isNotEmpty()) break
                Thread.sleep(15L)
            }
            assertTrue(rawState.value.spatialWallpapers.any { it.id == "sp_1" })

            // 4. AI_ART
            rawState.value = HomeUiState(selectedTab = HomeTab.AI_ART)
            val aiSug = coordinator.computeSearchSuggestions("sakura", HomeTab.AI_ART)
            assertTrue(aiSug.any { it.label == "Sakura Dream AI" })
            coordinator.selectSearchSuggestion(aiSug.first())
            for (i in 0 until 30) {
                if (rawState.value.aiArtItems.isNotEmpty()) break
                Thread.sleep(15L)
            }
            assertTrue(rawState.value.aiArtItems.any { it.id == "ai_1" })

            // 5. DOUBLE
            rawState.value = HomeUiState(selectedTab = HomeTab.DOUBLE)
            val doubleSug = coordinator.computeSearchSuggestions("sakura", HomeTab.DOUBLE)
            assertTrue(doubleSug.any { it.label == "Sakura Twin Pair" })
            assertTrue(doubleSug.none { it.label.contains("#0007") })
            coordinator.selectSearchSuggestion(doubleSug.first())
            for (i in 0 until 30) {
                if (rawState.value.doubleWallpapers.isNotEmpty()) break
                Thread.sleep(15L)
            }
            assertTrue(rawState.value.doubleWallpapers.any { it.id == "dbl_1" })

            // 6. MATCHING
            rawState.value = HomeUiState(selectedTab = HomeTab.MATCHING)
            val matchingSug = coordinator.computeSearchSuggestions("sakura", HomeTab.MATCHING)
            assertTrue(matchingSug.isNotEmpty())
            val groupSug = coordinator.computeSearchSuggestions("coup", HomeTab.MATCHING)
            assertTrue(groupSug.any { it.label == "Couple" && it.type == SearchSuggestionType.CATEGORY })
            coordinator.selectSearchSuggestion(matchingSug.first())
            for (i in 0 until 30) {
                if (rawState.value.matchingWallpapers.isNotEmpty()) break
                Thread.sleep(15L)
            }
            assertTrue(rawState.value.matchingWallpapers.any { it.id == "match_1" })

            // 7. RATING
            rawState.value = HomeUiState(selectedTab = HomeTab.RATING)
            val ratingSug = coordinator.computeSearchSuggestions("sakura", HomeTab.RATING)
            assertTrue(ratingSug.any { it.label == "Sakura Top Rated" })
            assertTrue(ratingSug.none { it.label.contains("#0010") })
            coordinator.selectSearchSuggestion(ratingSug.first())
            for (i in 0 until 30) {
                if (rawState.value.ratingItems.isNotEmpty()) break
                Thread.sleep(15L)
            }
            assertTrue(rawState.value.ratingItems.any { it.id == "hot_1" })
        } finally {
            coordScope.cancel()
        }
    }

    @Test
    fun `typing on remaining Home tabs populates suggestions without running background grid search and clearing restores feed`() = runTest {
        val app = ApplicationProvider.getApplicationContext<Application>() as KuroWallApplication
        val coordScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val doubleRepo = DoubleWallpaperRepository(
                localCache = InMemoryWallpaperLocalCache(
                    initialJson = """
                        {
                          "version": 1,
                          "items": [
                            {"id":"dbl_a","title":"Naruto Dual","lockThumbUrl":"https://cdn.example.r2.dev/d/a_lt.webp","lockFullUrl":"https://cdn.example.r2.dev/d/a_lf.webp","homeThumbUrl":"https://cdn.example.r2.dev/d/a_ht.webp","homeFullUrl":"https://cdn.example.r2.dev/d/a_hf.webp"},
                            {"id":"dbl_b","title":"Zero Two Dual","lockThumbUrl":"https://cdn.example.r2.dev/d/b_lt.webp","lockFullUrl":"https://cdn.example.r2.dev/d/b_lf.webp","homeThumbUrl":"https://cdn.example.r2.dev/d/b_ht.webp","homeFullUrl":"https://cdn.example.r2.dev/d/b_hf.webp"}
                          ]
                        }
                    """.trimIndent(),
                    clock = { 1_000L },
                ),
                clock = { 2_000L },
            )
            assertTrue(doubleRepo.hydrateFromDiskIfNeeded())

            val liveRepo = createLiveRepoWithItems(
                listOf(
                    LiveWallpaperItem(
                        id = "lv_n",
                        slug = "naruto-live",
                        title = "Naruto Storm Live",
                        category = "Anime",
                        series = "Naruto",
                        tags = listOf("anime"),
                        thumbUrl = "https://cdn.example.r2.dev/lv/n.webp",
                        previewUrl = "https://cdn.example.r2.dev/lv/n.mp4",
                        fullUrl = "https://cdn.example.r2.dev/lv/n_f.mp4",
                    ),
                ),
            )
            liveRepo.fetchLiveWallpapers(forceRefresh = true)

            var loadFeedCalls = 0
            val rawState = MutableStateFlow(
                HomeUiState(
                    selectedTab = HomeTab.DOUBLE,
                    doubleWallpapers = doubleRepo.getItemsForMode(DoubleFilterMode.POPULAR),
                ),
            )
            val coordinator = SearchCoordinator(
                app = app,
                scope = coordScope,
                rawState = rawState,
                repository = app.container.wallpaperRepository,
                staticCatalogRepository = StaticCatalogRepository(),
                liveWallpaperRepository = liveRepo,
                doubleWallpaperRepository = doubleRepo,
                matchingWallpaperRepository = MatchingWallpaperRepository(),
                spatialWallpaperRepository = SpatialWallpaperRepository(),
                ratingWallpaperRepository = RatingWallpaperRepository(),
                aiWallpaperRepository = AiWallpaperRepository(),
                settingsStore = SettingsDataStore(app),
                loadFeed = { loadFeedCalls++ },
            )

            // Typing "n" on DOUBLE populates suggestions within ~40ms WITHOUT filtering doubleWallpapers early
            coordinator.onSearchInputChange("n")
            for (i in 0 until 25) {
                if (rawState.value.searchSuggestions.isNotEmpty()) break
                Thread.sleep(15L)
            }
            assertTrue(rawState.value.searchSuggestions.any { it.label == "Naruto Dual" })
            assertEquals("Grid must not be filtered while typing", 2, rawState.value.doubleWallpapers.size)

            // Submitting filters the grid, then clearing restores the full default feed
            coordinator.submitSearch("Naruto Dual")
            for (i in 0 until 25) {
                if (rawState.value.doubleWallpapers.size == 1) break
                Thread.sleep(15L)
            }
            assertEquals(1, rawState.value.doubleWallpapers.size)

            coordinator.onSearchInputChange("")
            assertEquals(2, rawState.value.doubleWallpapers.size)
            assertTrue(rawState.value.searchSuggestions.isEmpty())

            // Typing "n" on LIVE populates suggestions WITHOUT calling loadFeed; clearing when filtered resets liveFilter + calls loadFeed
            rawState.value = HomeUiState(selectedTab = HomeTab.LIVE)
            val beforeTypingLiveCalls = loadFeedCalls
            coordinator.onSearchInputChange("n")
            for (i in 0 until 25) {
                if (rawState.value.searchSuggestions.isNotEmpty()) break
                Thread.sleep(15L)
            }
            assertTrue(rawState.value.searchSuggestions.isNotEmpty())
            assertEquals("LIVE must not call loadFeed while typing", beforeTypingLiveCalls, loadFeedCalls)

            coordinator.submitSearch("Naruto")
            assertTrue(loadFeedCalls > beforeTypingLiveCalls)
            val beforeClearLiveCalls = loadFeedCalls
            coordinator.onSearchInputChange("")
            assertTrue(rawState.value.liveFilter.isHome)
            assertTrue(loadFeedCalls > beforeClearLiveCalls)
        } finally {
            coordScope.cancel()
        }
    }

    private fun createLiveRepoWithItems(items: List<LiveWallpaperItem>): LiveWallpaperRepository {
        val fakeApi = object : LiveCatalogApi {
            override suspend fun getLiveCatalog(): LiveCatalogResponse =
                LiveCatalogResponse(version = 1, total = items.size, wallpapers = items)

            override suspend fun getLiveCatalogByUrl(url: String): LiveCatalogResponse =
                LiveCatalogResponse(version = 1, total = items.size, wallpapers = items)

            override suspend fun fetchStaticCatalogCdn(): Response<StaticCatalogResponse> =
                Response.success(StaticCatalogResponse())

            override suspend fun fetchStaticCatalogRaw(): Response<StaticCatalogResponse> =
                Response.success(StaticCatalogResponse())
        }
        val app = ApplicationProvider.getApplicationContext<Application>()
        return LiveWallpaperRepository(
            api = fakeApi,
            downloader = LiveWallpaperDownloader(app.cacheDir, OkHttpClient()),
            catalogCacheFile = null,
        )
    }
}
