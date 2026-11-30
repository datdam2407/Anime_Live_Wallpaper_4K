package com.example.data.repository

import com.example.data.local.InMemoryWallpaperLocalCache
import com.example.domain.model.MatchingFilterTab
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MatchingWallpaperRepositoryTest {

    private val sampleMatchingJson = """
        {
          "version": 1,
          "updatedAt": "2026-11-29T00:00:00Z",
          "total": 9,
          "filterTags": ["hot", "new", "couple", "2_friends", "3_friends"],
          "wallpapers": [
            {
              "id": "bad_empty_images",
              "title": "Empty Images Set",
              "tags": ["hot", "2_friends"],
              "phoneCount": 2,
              "images": []
            },
            {
              "id": "bad_blank_thumb",
              "title": "Blank Thumb Set",
              "tags": ["hot", "2_friends"],
              "phoneCount": 2,
              "images": [
                {
                  "thumbUrl": "https://pub-1.r2.dev/thumbs/m1.webp",
                  "fullUrl": "https://pub-1.r2.dev/full/m1.jpg"
                },
                {
                  "thumbUrl": "   ",
                  "fullUrl": "https://pub-1.r2.dev/full/m2.jpg"
                }
              ]
            },
            {
              "id": "m_couple_1",
              "title": "Couple Sunset",
              "tags": ["hot", "couple"],
              "phoneCount": 2,
              "addedAt": "2026-11-25T10:00:00Z",
              "images": [
                {
                  "thumbUrl": "https://pub-1.r2.dev/thumbs/c1_a.webp",
                  "fullUrl": "https://pub-1.r2.dev/full/c1_a.jpg"
                },
                {
                  "thumbUrl": "https://pub-1.r2.dev/thumbs/c1_b.webp",
                  "fullUrl": "https://pub-1.r2.dev/full/c1_b.jpg"
                }
              ]
            },
            {
              "id": "m_couple_1",
              "title": "Couple Sunset Duplicate",
              "tags": ["hot", "couple"],
              "phoneCount": 2,
              "addedAt": "2026-11-25T10:00:00Z",
              "images": [
                {
                  "thumbUrl": "https://pub-1.r2.dev/thumbs/c1_a.webp",
                  "fullUrl": "https://pub-1.r2.dev/full/c1_a.jpg"
                },
                {
                  "thumbUrl": "https://pub-1.r2.dev/thumbs/c1_b.webp",
                  "fullUrl": "https://pub-1.r2.dev/full/c1_b.jpg"
                }
              ]
            },
            {
              "id": "m_2f_hyphen",
              "title": "Duo Hyphen Tag",
              "tags": ["NEW", "2-Friends"],
              "phoneCount": 2,
              "addedAt": "2026-11-28T10:00:00Z",
              "images": [
                {
                  "thumbUrl": "https://pub-1.r2.dev/thumbs/f2_a.webp",
                  "fullUrl": "https://pub-1.r2.dev/full/f2_a.jpg"
                },
                {
                  "thumbUrl": "https://pub-1.r2.dev/thumbs/f2_b.webp",
                  "fullUrl": "https://pub-1.r2.dev/full/f2_b.jpg"
                }
              ]
            },
            {
              "id": "m_2f_count_fallback",
              "title": "Duo Count Fallback",
              "tags": ["hot"],
              "phoneCount": 2,
              "addedAt": "2026-11-27T10:00:00Z",
              "images": [
                {
                  "thumbUrl": "https://pub-1.r2.dev/thumbs/fc_a.webp",
                  "fullUrl": "https://pub-1.r2.dev/full/fc_a.jpg"
                },
                {
                  "thumbUrl": "https://pub-1.r2.dev/thumbs/fc_b.webp",
                  "fullUrl": "https://pub-1.r2.dev/full/fc_b.jpg"
                }
              ]
            },
            {
              "id": "m_3f_hyphen",
              "title": "Trio Hyphen Tag",
              "tags": ["3-FRIENDS", "new"],
              "phoneCount": 3,
              "addedAt": "2026-11-29T10:00:00Z",
              "images": [
                {
                  "thumbUrl": "https://pub-1.r2.dev/thumbs/t1_a.webp",
                  "fullUrl": "https://pub-1.r2.dev/full/t1_a.jpg"
                },
                {
                  "thumbUrl": "https://pub-1.r2.dev/thumbs/t1_b.webp",
                  "fullUrl": "https://pub-1.r2.dev/full/t1_b.jpg"
                },
                {
                  "thumbUrl": "https://pub-1.r2.dev/thumbs/t1_c.webp",
                  "fullUrl": "https://pub-1.r2.dev/full/t1_c.jpg"
                }
              ]
            },
            {
              "id": "m_3f_count_fallback",
              "title": "Trio Count Fallback",
              "tags": [],
              "phoneCount": 3,
              "addedAt": "2026-11-26T10:00:00Z",
              "images": [
                {
                  "thumbUrl": "https://pub-1.r2.dev/thumbs/t2_a.webp",
                  "fullUrl": "https://pub-1.r2.dev/full/t2_a.jpg"
                },
                {
                  "thumbUrl": "https://pub-1.r2.dev/thumbs/t2_b.webp",
                  "fullUrl": "https://pub-1.r2.dev/full/t2_b.jpg"
                },
                {
                  "thumbUrl": "https://pub-1.r2.dev/thumbs/t2_c.webp",
                  "fullUrl": "https://pub-1.r2.dev/full/t2_c.jpg"
                }
              ]
            }
          ]
        }
    """.trimIndent()

    @Test
    fun `filters out empty images and blank thumbUrl and deduplicates across all 5 tabs`() = runTest {
        val cache = InMemoryWallpaperLocalCache()
        cache.saveJson(sampleMatchingJson)
        val repo = MatchingWallpaperRepository(localCache = cache, clock = { 10_000L })

        val hydrated = repo.hydrateFromDiskIfNeeded()
        assertTrue(hydrated)

        val all = repo.allItems.value
        assertEquals(5, all.size)
        assertEquals(all.size, all.map { it.id }.distinct().size)
        assertTrue(all.none { it.id == "bad_empty_images" || it.id == "bad_blank_thumb" })

        val twoFriends = repo.getItemsForFilter(MatchingFilterTab.TWO_FRIENDS)
        assertEquals(listOf("m_2f_hyphen", "m_2f_count_fallback"), twoFriends.map { it.id })

        val threeFriends = repo.getItemsForFilter(MatchingFilterTab.THREE_FRIENDS)
        assertEquals(listOf("m_3f_hyphen", "m_3f_count_fallback"), threeFriends.map { it.id })

        val couple = repo.getItemsForFilter(MatchingFilterTab.COUPLE)
        assertEquals(listOf("m_couple_1"), couple.map { it.id })

        val hot = repo.getItemsForFilter(MatchingFilterTab.HOT)
        assertEquals(listOf("m_couple_1", "m_2f_count_fallback"), hot.map { it.id })

        val newest = repo.getItemsForFilter(MatchingFilterTab.NEW)
        assertEquals(listOf("m_3f_hyphen", "m_2f_hyphen"), newest.map { it.id })

        MatchingFilterTab.entries.forEach { tab ->
            val list = repo.getItemsForFilter(tab)
            assertEquals("Duplicate IDs in tab $tab", list.size, list.map { it.id }.distinct().size)
            assertTrue("Empty parts in tab $tab", list.all { it.parts.isNotEmpty() })
        }
    }
}
