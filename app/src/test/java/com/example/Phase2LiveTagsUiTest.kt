package com.example

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.LiveWallpaperDownloader
import com.example.data.remote.LiveCatalogApi
import com.example.data.remote.LiveCatalogResponse
import com.example.data.remote.LiveWallpaperItem
import com.example.data.remote.StaticCatalogResponse
import com.example.data.repository.LiveWallpaperRepository
import com.example.domain.model.FacetType
import com.example.domain.model.LiveCatalogFacets
import com.example.domain.model.LiveFilterState
import com.example.domain.model.LiveSearchSuggestion
import com.example.domain.model.LiveTagChip
import com.example.domain.model.SearchSuggestionType
import com.example.ui.components.LiveCatalogFilterSection
import com.example.ui.components.SearchSuggestionStrip
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import retrofit2.Response

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class Phase2LiveTagsUiTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `LiveCatalogFilterSection renders clean tag names without numeric counts while filtering count zero`() {
        val facets = LiveCatalogFacets(
            categories = listOf(
                LiveTagChip(label = "Cars", query = "Cars", count = 42, type = FacetType.CATEGORY),
                LiveTagChip(label = "Anime", query = "Anime", count = 88, type = FacetType.CATEGORY),
            ),
            displayTags = listOf(
                LiveTagChip(label = "#lamborghini", query = "lamborghini", count = 18, type = FacetType.TAG),
                LiveTagChip(label = "#neon", query = "neon", count = 14, type = FacetType.TAG),
                LiveTagChip(label = "#emptytag", query = "emptytag", count = 0, type = FacetType.TAG),
            ),
            displayTagsByCategory = mapOf(
                "cars" to listOf(
                    LiveTagChip(label = "#lamborghini", query = "lamborghini", count = 18, type = FacetType.TAG),
                    LiveTagChip(label = "#neon", query = "neon", count = 14, type = FacetType.TAG),
                    LiveTagChip(label = "#zero", query = "zero", count = 0, type = FacetType.TAG),
                ),
            ),
            totalWallpapers = 130,
        )

        composeRule.setContent {
            MaterialTheme {
                LiveCatalogFilterSection(
                    filterState = LiveFilterState(selectedCategory = "Cars"),
                    facets = facets,
                    resultCount = 42,
                    onToggleCategory = {},
                    onToggleTag = {},
                    onClearFilter = {},
                    onRefresh = {},
                )
            }
        }
        composeRule.waitForIdle()

        // Clean tag names render on ClickableTagPill
        composeRule.onNodeWithText("#lamborghini").assertIsDisplayed()
        composeRule.onNodeWithText("#neon").assertIsDisplayed()

        // Count suffixes must NOT be rendered anywhere on ClickableTagPill
        composeRule.onNodeWithText("· 18", substring = true).assertDoesNotExist()
        composeRule.onNodeWithText("· 14", substring = true).assertDoesNotExist()
        composeRule.onNodeWithText("·", substring = true).assertDoesNotExist()
        composeRule.onNodeWithText("slive", substring = true, ignoreCase = true).assertDoesNotExist()

        // Data layer count == 0 filter is still preserved
        composeRule.onNodeWithText("#zero").assertDoesNotExist()
    }

    @Test
    fun `SearchSuggestionStrip renders clean labels without numeric count suffix`() {
        val suggestions = listOf(
            LiveSearchSuggestion(
                label = "Jujutsu Kaisen",
                query = "Jujutsu Kaisen",
                type = SearchSuggestionType.SERIES,
                count = 45,
            ),
            LiveSearchSuggestion(
                label = "#neon",
                query = "neon",
                type = SearchSuggestionType.TAG,
                count = 18,
            ),
        )

        composeRule.setContent {
            MaterialTheme {
                SearchSuggestionStrip(
                    suggestions = suggestions,
                    onSelectSuggestion = {},
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithText("Jujutsu Kaisen").assertIsDisplayed()
        composeRule.onNodeWithText("#neon").assertIsDisplayed()
        composeRule.onNodeWithText("· 45", substring = true).assertDoesNotExist()
        composeRule.onNodeWithText("· 18", substring = true).assertDoesNotExist()
    }

    @Test
    fun `extractCatalogFacets preserves count ordering for data layer while removing slive variants across categories`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val fakeApi = object : LiveCatalogApi {
            override suspend fun getLiveCatalog(): LiveCatalogResponse = LiveCatalogResponse()
            override suspend fun getLiveCatalogByUrl(url: String): LiveCatalogResponse = LiveCatalogResponse()
            override suspend fun fetchStaticCatalogCdn(): Response<StaticCatalogResponse> =
                Response.success(StaticCatalogResponse())
            override suspend fun fetchStaticCatalogRaw(): Response<StaticCatalogResponse> =
                Response.success(StaticCatalogResponse())
        }
        val repo = LiveWallpaperRepository(
            api = fakeApi,
            downloader = LiveWallpaperDownloader(app.cacheDir, OkHttpClient()),
            catalogCacheFile = null,
        )

        val items = listOf(
            // 3 distinct Cars items with "lamborghini" + noise "slive"
            liveItem("c1", "Cars", listOf("lamborghini", "slive", "flame slive")),
            liveItem("c2", "Cars", listOf("lamborghini", "chain slive")),
            liveItem("c3", "Cars", listOf("lamborghini", "slive")),
            // 2 distinct Cars items with "drift"
            liveItem("c4", "Cars", listOf("drift", "demon slive")),
            liveItem("c5", "Cars", listOf("drift", "slive")),
            // 1 item in a category that ONLY has slive noise tags -> must produce 0 display tags, never leak slive
            liveItem("x1", "Abstract", listOf("slive", "neon slive")),
        )

        val facets = repo.extractCatalogFacets(items = items, rotationSeed = 0)

        // All slive variants stripped from global and per-category facets & displayTags
        val allTagQueries = facets.tags.map { it.query } +
            facets.displayTags.map { it.query } +
            facets.tagsByCategory.values.flatten().map { it.query } +
            facets.displayTagsByCategory.values.flatten().map { it.query }
        assertFalse(allTagQueries.any { it.contains("slive", ignoreCase = true) })
        assertTrue(facets.displayTagsFor("Abstract").isEmpty())

        // Data layer keeps real positive counts sorted descending by popularity
        val carsTags = facets.displayTagsFor("Cars")
        assertTrue(carsTags.all { it.count > 0 })
        assertEquals(listOf("lamborghini", "drift"), carsTags.map { it.query })
        assertEquals(listOf(3, 2), carsTags.map { it.count })
    }

    private fun liveItem(id: String, category: String, tags: List<String>): LiveWallpaperItem =
        LiveWallpaperItem(
            id = id,
            slug = "slug-$id",
            title = "Title $id",
            category = category,
            series = "Series $id",
            tags = tags,
            thumbUrl = "https://cdn.example.r2.dev/lv/${id}_thumb.webp",
            previewUrl = "https://cdn.example.r2.dev/lv/${id}_prev.mp4",
            fullUrl = "https://cdn.example.r2.dev/lv/${id}_full.mp4",
        )
}
