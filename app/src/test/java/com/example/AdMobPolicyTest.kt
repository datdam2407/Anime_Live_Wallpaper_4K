package com.example

import com.example.ads.AdMobConstants
import com.example.ads.CategoryGridEntry
import com.example.ads.DetailPagerEntry
import com.example.ads.InterstitialAdManager
import com.example.ads.NativeAdBuffer
import com.example.ads.WallpaperGridEntry
import com.example.ads.buildCategoriesWithProgressiveAds
import com.example.ads.buildDetailPagerEntries
import com.example.ads.buildFeedWithNativeAds
import com.example.ads.calculateProgressiveAdPositions
import com.example.ads.mapWallpaperIndexToPagerPosition
import com.example.domain.model.AnimeCatalog
import com.example.domain.model.AppWallpaper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AdMobPolicyTest {

    private fun sampleWallpapers(count: Int): List<AppWallpaper> = List(count) { idx ->
        AppWallpaper(
            id = "wp_$idx",
            title = "Anime $idx",
            animeSeries = "Series $idx",
            imageUrl = "https://example.com/$idx.jpg",
            thumbnailUrl = "https://example.com/${idx}_thumb.jpg",
            source = "Wallhaven",
        )
    }

    @Test
    fun `interstitial cooldown strictly enforces 120s post-apply and 150s browse cooldowns`() {
        var fakeClockMs = 1_000_000L
        var fakeEpochMs = 1_760_000_000_000L
        val manager = InterstitialAdManager(
            appContext = null,
            cooldownMillis = AdMobConstants.INTERSTITIAL_POST_APPLY_COOLDOWN_MS,
            browseCooldownMillis = AdMobConstants.INTERSTITIAL_BROWSE_COOLDOWN_MS,
            firstInstallGraceMillis = 0L,
            clockMillis = { fakeClockMs },
            wallClockMillis = { fakeEpochMs },
        )

        assertTrue(manager.canShowAd(isPostApply = true))
        assertTrue(manager.canShowAd(isPostApply = false))
        manager.markShownNowForTest()

        // Immediately after showing: blocked for both Post-Apply (120s) and Browse (150s)
        assertFalse(manager.canShowAd(isPostApply = true))
        assertFalse(manager.canShowAd(isPostApply = false))
        assertEquals(120L, manager.remainingCooldownSeconds(isPostApply = true))
        assertEquals(150L, manager.remainingCooldownSeconds(isPostApply = false))

        // At 119.999s: still blocked for both
        fakeClockMs += 119_999L
        fakeEpochMs += 119_999L
        assertFalse(manager.canShowAd(isPostApply = true))
        assertEquals(1L, manager.remainingCooldownSeconds(isPostApply = true))

        // At 120.000s: Post-Apply allowed, Browse still blocked (30s left)
        fakeClockMs += 1L
        fakeEpochMs += 1L
        assertTrue(manager.canShowAd(isPostApply = true))
        assertEquals(0L, manager.remainingCooldownSeconds(isPostApply = true))
        assertFalse(manager.canShowAd(isPostApply = false))
        assertEquals(30L, manager.remainingCooldownSeconds(isPostApply = false))

        // At 150.000s: Browse also allowed
        fakeClockMs += 30_000L
        fakeEpochMs += 30_000L
        assertTrue(manager.canShowAd(isPostApply = false))
        assertEquals(0L, manager.remainingCooldownSeconds(isPostApply = false))
    }

    @Test
    fun `interstitial unified detail view counter preserves count when blocked and deduplicates consecutive IDs`() {
        val manager = InterstitialAdManager(
            appContext = null,
            firstInstallGraceMillis = 0L,
            clockMillis = { 100_000L },
            wallClockMillis = { 1_760_000_000_000L },
        )

        // Duplicate consecutive IDs do not inflate detailViewCount
        manager.onDetailImageViewed("wp_1")
        manager.onDetailImageViewed("wp_1")
        assertEquals(1, manager.detailViewCount)

        // Mix views from Detail, Spatial, Double, and Matching
        manager.onDetailImageViewed("spatial_2")
        manager.onDetailImageViewed("double_3")
        manager.onDetailImageViewed("matching_4")
        manager.onDetailImageViewed("wp_5")
        assertEquals(5, manager.detailViewCount)

        // Under 6 views: natural exit navigates without touching accumulated count
        var navigatedUnderThreshold = false
        manager.onNaturalExit(activity = null) {
            navigatedUnderThreshold = true
        }
        assertTrue(navigatedUnderThreshold)
        assertEquals(5, manager.detailViewCount)

        // 6th distinct view reaches threshold; when ad is unavailable (activity=null),
        // detailViewCount MUST be preserved (not lost!)
        manager.onDetailImageViewed("wp_6")
        assertEquals(6, manager.detailViewCount)

        var navigatedAtThreshold = false
        manager.onNaturalExit(activity = null) {
            navigatedAtThreshold = true
        }
        assertTrue(navigatedAtThreshold)
        assertEquals(6, manager.detailViewCount)

        // Once an impression actually shows, detailViewCount resets to 0
        manager.markShownNowForTest()
        assertEquals(0, manager.detailViewCount)
    }

    @Test
    fun `same-flow rewarded immunity skips interstitial on natural exit and preserves detail view count`() {
        val manager = InterstitialAdManager(
            appContext = null,
            firstInstallGraceMillis = 0L,
            clockMillis = { 100_000L },
            wallClockMillis = { 1_760_000_000_000L },
        )
        for (i in 1..6) {
            manager.onDetailImageViewed("wp_$i")
        }
        assertEquals(6, manager.detailViewCount)

        var navigated = false
        val shown = manager.onNaturalExit(
            activity = null,
            appliedInThisScreen = true,
            watchedRewardedInThisScreen = true,
            triggerLabel = "double_back_after_apply",
        ) {
            navigated = true
        }
        assertFalse(shown)
        assertTrue(navigated)
        assertEquals(6, manager.detailViewCount)
    }

    @Test
    fun `grid feed builder inserts native ad after every 6 wallpapers`() {
        val items = sampleWallpapers(14)
        val entries = buildFeedWithNativeAds(items, interval = AdMobConstants.GRID_NATIVE_AD_INTERVAL)

        // 14 wallpapers -> ads after item 6 (index 5) and item 12 (index 11) => 16 total entries
        assertEquals(16, entries.size)
        assertTrue(entries[6] is WallpaperGridEntry.NativeAdSlot)
        assertTrue(entries[13] is WallpaperGridEntry.NativeAdSlot)

        val item7 = entries[7] as WallpaperGridEntry.WallpaperItem
        assertEquals(6, item7.originalIndex)
        assertEquals("wp_6", item7.wallpaper.id)
    }

    @Test
    fun `detail pager builder inserts full page native ad every 5 wallpapers and maps index`() {
        val items = sampleWallpapers(12)
        val entries = buildDetailPagerEntries(items, interval = AdMobConstants.DETAIL_PAGER_NATIVE_AD_INTERVAL)

        // 12 wallpapers -> ads after 5th and 10th => 14 total pages
        assertEquals(14, entries.size)
        assertTrue(entries[5] is DetailPagerEntry.NativeAdPage)
        assertTrue(entries[11] is DetailPagerEntry.NativeAdPage)

        // Wallpaper index 5 (6th wallpaper) should land on pager position 6 (right after 1st ad at index 5)
        assertEquals(6, mapWallpaperIndexToPagerPosition(entries, 5))
        // Wallpaper index 10 (11th wallpaper) should land on pager position 12 (right after 2nd ad at index 11)
        assertEquals(12, mapWallpaperIndexToPagerPosition(entries, 10))
    }

    @Test
    fun `anime 200 progressive ad positions expand 6, 8, 10, 12 without trailing orphan`() {
        val positions = calculateProgressiveAdPositions(totalItems = 200)
        assertEquals(
            listOf(6, 14, 24, 36, 50, 66, 84, 104, 126, 150, 176),
            positions,
        )

        val entries = buildCategoriesWithProgressiveAds(AnimeCatalog.allTwoHundred)
        assertEquals(200 + positions.size, entries.size)
        // First Native Ad after 6 items sits at index 6
        assertTrue(entries[6] is CategoryGridEntry.NativeAdSlot)
        assertEquals(6, (entries[6] as CategoryGridEntry.NativeAdSlot).afterItemCount)
        // Second Native Ad after 8 more items (14 categories + 1 prior ad = index 15)
        assertTrue(entries[15] is CategoryGridEntry.NativeAdSlot)
        assertEquals(14, (entries[15] as CategoryGridEntry.NativeAdSlot).afterItemCount)
        // Third Native Ad after 10 more items (24 categories + 2 prior ads = index 26)
        assertTrue(entries[26] is CategoryGridEntry.NativeAdSlot)
        assertEquals(24, (entries[26] as CategoryGridEntry.NativeAdSlot).afterItemCount)

        // Filtered list of <= 6 categories shows 0 ads
        val shortEntries = buildCategoriesWithProgressiveAds(AnimeCatalog.allTwoHundred.take(6))
        assertEquals(6, shortEntries.size)
        assertTrue(shortEntries.none { it is CategoryGridEntry.NativeAdSlot })
    }

    @Test
    fun `native ad buffer preloads 3 ads, refills on pop, and destroys cleared or expired ads`() {
        var fakeNow = 1_000L
        var nextId = 0
        val destroyedAds = mutableListOf<String>()
        val pendingLoads = ArrayDeque<Pair<(String) -> Unit, () -> Unit>>()

        val buffer = NativeAdBuffer<String>(
            bufferSize = 3,
            maxAgeMs = 50L * 60L * 1000L,
            clockMillis = { fakeNow },
            onDestroy = { ad -> destroyedAds += ad },
            startLoad = { onLoaded, onFailed ->
                pendingLoads.addLast(onLoaded to onFailed)
            },
        )

        // Preload initiates exactly 3 background loads
        buffer.preloadBuffer()
        assertEquals(3, pendingLoads.size)
        assertEquals(0, buffer.bufferedCount)

        repeat(3) {
            pendingLoads.removeFirst().first("ad_${++nextId}")
        }
        assertEquals(3, buffer.bufferedCount)
        assertEquals(0, pendingLoads.size)

        // Instant pop returns ad_1 immediately and triggers 1 background refill
        val popped = buffer.popAd()
        assertEquals("ad_1", popped)
        assertEquals(2, buffer.bufferedCount)
        assertEquals(1, pendingLoads.size)

        // Refill brings buffer back up to 3
        pendingLoads.removeFirst().first("ad_${++nextId}")
        assertEquals(3, buffer.bufferedCount)

        // Advance clock past 50-min expiry -> expired buffered ads are destroyed on next check
        fakeNow += 51L * 60L * 1000L
        assertEquals(0, buffer.bufferedCount)
        assertEquals(listOf("ad_2", "ad_3", "ad_4"), destroyedAds)

        // Load into buffer again, then clear -> buffered + late in-flight ads must both be destroyed
        buffer.preloadBuffer()
        assertEquals(3, pendingLoads.size)
        pendingLoads.removeFirst().first("ad_${++nextId}")
        assertEquals(1, buffer.bufferedCount)

        buffer.clear()
        assertTrue(destroyedAds.contains("ad_5"))
        // Remaining 2 in-flight loads finishing after clear() must also be destroyed cleanly
        while (pendingLoads.isNotEmpty()) {
            pendingLoads.removeFirst().first("ad_${++nextId}")
        }
        assertTrue(destroyedAds.contains("ad_6"))
        assertTrue(destroyedAds.contains("ad_7"))
        assertNull(buffer.popAd()) // pop after clear restarts buffer if needed, currently empty
    }

    @Test
    fun `native ad buffer waiter receives ad when empty and handles cancellation cleanly`() {
        val destroyedAds = mutableListOf<String>()
        val pendingLoads = ArrayDeque<Pair<(String) -> Unit, () -> Unit>>()
        var nextId = 0

        val buffer = NativeAdBuffer<String>(
            bufferSize = 2,
            onDestroy = { ad -> destroyedAds += ad },
            startLoad = { onLoaded, onFailed ->
                pendingLoads.addLast(onLoaded to onFailed)
            },
        )

        var receivedAd: String? = null
        val cancelWaiter = buffer.requestAd(
            onLoaded = { receivedAd = it },
            onFailed = {},
        )
        assertNull(receivedAd)
        assertEquals(2, pendingLoads.size)

        // Cancel waiter before load arrives -> ad goes into buffer instead of leaked
        cancelWaiter()
        pendingLoads.removeFirst().first("ad_${++nextId}")
        assertNull(receivedAd)
        assertEquals(1, buffer.bufferedCount)

        // Next request immediately gets the buffered ad synchronously
        buffer.requestAd(
            onLoaded = { receivedAd = it },
            onFailed = {},
        )
        assertNotNull(receivedAd)
        assertEquals("ad_1", receivedAd)
        assertTrue(destroyedAds.isEmpty())
    }

    @Test
    fun `native ad buffer notifies all active waiters on total load failure without hanging`() {
        val pendingLoads = ArrayDeque<Pair<(String) -> Unit, () -> Unit>>()
        val buffer = NativeAdBuffer<String>(
            bufferSize = 2,
            onDestroy = {},
            startLoad = { onLoaded, onFailed ->
                pendingLoads.addLast(onLoaded to onFailed)
            },
        )

        var failed1 = 0
        var failed2 = 0
        var failed3 = 0
        var canceledFailed = 0

        buffer.requestAd(onLoaded = {}, onFailed = { failed1++ })
        val cancelMiddle = buffer.requestAd(onLoaded = {}, onFailed = { canceledFailed++ })
        buffer.requestAd(onLoaded = {}, onFailed = { failed2++ })
        buffer.requestAd(onLoaded = {}, onFailed = { failed3++ })
        cancelMiddle()

        // First load fails while another is still in-flight -> waiters keep waiting
        assertEquals(2, pendingLoads.size)
        pendingLoads.removeFirst().second()
        assertEquals(0, failed1)
        assertEquals(0, failed2)
        assertEquals(0, failed3)

        // Final in-flight load fails -> ALL non-canceled waiters must receive onFailed()
        pendingLoads.removeFirst().second()
        assertEquals(1, failed1)
        assertEquals(1, failed2)
        assertEquals(1, failed3)
        assertEquals(0, canceledFailed)
    }

    @Test
    fun `admob defaults protect show rate and enforce safe interstitial policy parameters`() {
        assertEquals(1, AdMobConstants.NATIVE_AD_BUFFER_SIZE)
        assertEquals(120_000L, AdMobConstants.INTERSTITIAL_POST_APPLY_COOLDOWN_MS)
        assertEquals(150_000L, AdMobConstants.INTERSTITIAL_BROWSE_COOLDOWN_MS)
        assertEquals(120_000L, AdMobConstants.FULL_SCREEN_AD_MIN_GAP_MS)
        assertEquals(120_000L, AdMobConstants.FIRST_INSTALL_GRACE_MS)
        assertEquals(45_000L, AdMobConstants.SESSION_WARMUP_BROWSE_GRACE_MS)
        assertEquals(30_000L, AdMobConstants.SESSION_WARMUP_APPLY_GRACE_MS)
        assertEquals(6, AdMobConstants.DETAIL_VIEW_BACK_THRESHOLD)
        assertEquals(8, AdMobConstants.SERIES_LIST_FALLBACK_VIEW_THRESHOLD)
        assertEquals(4, AdMobConstants.INTERSTITIAL_SESSION_CAP)
        assertEquals(10, AdMobConstants.INTERSTITIAL_DAILY_CAP)
        assertEquals("ca-app-pub-3940256099942544/5224354917", AdMobConstants.TEST_REWARDED_UNIT_ID)
    }

    @Test
    fun `rewarded ad manager gracefully grants download when ad not loaded without affecting interstitial cooldown`() {
        val rewardedManager = com.example.ads.RewardedAdManager(
            appContext = null,
            adUnitId = AdMobConstants.TEST_REWARDED_UNIT_ID,
        )
        var rewardedCount = 0
        var fallbackCount = 0
        var dismissedWithoutRewardCount = 0

        assertEquals(false, rewardedManager.isAdReady)
        rewardedManager.show(
            activity = null,
            onRewardEarned = { rewardedCount++ },
            onFallback = { fallbackCount++ },
            onDismissedWithoutReward = { dismissedWithoutRewardCount++ },
        )

        assertEquals(0, rewardedCount)
        assertEquals(1, fallbackCount)
        assertEquals(0, dismissedWithoutRewardCount)
    }

    @Test
    fun `fullscreen ad gate blocks interstitial within 120s after rewarded ad and allows after gap`() {
        var fakeElapsedMs = 50_000L
        var fakeEpochMs = 1_700_000_000_000L
        val gate = com.example.ads.FullScreenAdGate(
            appContext = null,
            minGapMillis = AdMobConstants.FULL_SCREEN_AD_MIN_GAP_MS,
            elapsedClockMillis = { fakeElapsedMs },
            wallClockMillis = { fakeEpochMs },
        )
        val interstitialManager = InterstitialAdManager(
            appContext = null,
            cooldownMillis = AdMobConstants.INTERSTITIAL_POST_APPLY_COOLDOWN_MS,
            firstInstallGraceMillis = 0L,
            clockMillis = { fakeElapsedMs },
            wallClockMillis = { fakeEpochMs },
            fullScreenAdGate = gate,
        )

        assertTrue(interstitialManager.canShowAd())

        // Simulate a Rewarded Ad closing at T = 50s
        gate.recordFullScreenAdShown(nowElapsedMs = fakeElapsedMs, nowEpochMs = fakeEpochMs)
        assertFalse(interstitialManager.canShowAd())
        assertEquals(120L, interstitialManager.remainingCooldownSeconds())

        // 119.999s later -> still blocked by cross-format gate
        fakeElapsedMs += 119_999L
        fakeEpochMs += 119_999L
        assertFalse(interstitialManager.canShowAd())
        assertEquals(1L, interstitialManager.remainingCooldownSeconds())

        // At 120.000s -> allowed again
        fakeElapsedMs += 1L
        fakeEpochMs += 1L
        assertTrue(interstitialManager.canShowAd())
        assertEquals(0L, interstitialManager.remainingCooldownSeconds())
    }

    @Test
    fun `soc hardware detector does not misclassify Samsung devices as Allwinner sunxi`() {
        assertFalse(
            com.example.service.DeviceHardwareProfile.isHighRiskDecoderHardware(
                hardware = "exynos2100",
                board = "universal2100",
                socManufacturer = "Samsung",
                socModel = "S5E9840",
            ),
        )
        assertFalse(
            com.example.service.DeviceHardwareProfile.isHighRiskDecoderHardware(
                hardware = "qcom",
                board = "kalama",
                socManufacturer = "QTI",
                socModel = "SM8550",
            ),
        )
        assertTrue(
            com.example.service.DeviceHardwareProfile.isHighRiskDecoderHardware(
                hardware = "mt6768",
                board = "k68v1_64",
                socManufacturer = "Mediatek",
                socModel = "MT6768V/CA",
            ),
        )
        assertTrue(
            com.example.service.DeviceHardwareProfile.isHighRiskDecoderHardware(
                hardware = "sun50iw1",
                board = "tulip",
                socManufacturer = "Allwinner",
                socModel = "A64",
            ),
        )
    }

    @Test
    fun `native ad slot cache enforces owner-token exclusivity and prunes expired unbound slots`() {
        var fakeNow = 10_000L
        val destroyed = mutableListOf<String>()
        val slotCache = com.example.ads.NativeAdSlotCache<String>(
            maxEntries = 4,
            maxAgeMs = 50L * 60L * 1000L,
            clockMillis = { fakeNow },
            onDestroy = { destroyed += it },
        )

        val ownerA = Any()
        val ownerB = Any()

        slotCache.put("grid_slot_6", "native_ad_1", ownerToken = ownerA)
        assertEquals("native_ad_1", slotCache.get("grid_slot_6", ownerToken = ownerA))

        // Competing mounted view with different ownerToken must NOT steal the live NativeAd
        assertNull(slotCache.get("grid_slot_6", ownerToken = ownerB))

        // Once ownerA releases the slot, ownerB can safely bind it
        slotCache.releaseOwner("grid_slot_6", ownerA)
        assertEquals("native_ad_1", slotCache.get("grid_slot_6", ownerToken = ownerB))

        // Unbound slot expires after 50 minutes and is destroyed on subsequent put()
        slotCache.releaseOwner("grid_slot_6", ownerB)
        fakeNow += 51L * 60L * 1000L
        slotCache.put("grid_slot_12", "native_ad_2", ownerToken = ownerA)

        assertTrue(destroyed.contains("native_ad_1"))
        assertEquals(1, slotCache.size)
        assertEquals("native_ad_2", slotCache.get("grid_slot_12", ownerToken = ownerA))
    }

    @Test
    fun `native ad slot cache never evicts or destroys entries with boundOwnerToken when exceeding maxEntries`() {
        val destroyed = mutableListOf<String>()
        val slotCache = com.example.ads.NativeAdSlotCache<String>(
            maxEntries = 2,
            maxAgeMs = 50L * 60L * 1000L,
            clockMillis = { 10_000L },
            onDestroy = { destroyed += it },
        )

        val owner1 = Any()
        val owner3 = Any()
        val owner4 = Any()

        // slot_1 is eldest but actively bound to owner1; slot_2 is newer but unbound (null ownerToken)
        slotCache.put("slot_1", "ad_1", ownerToken = owner1)
        slotCache.put("slot_2", "ad_2", ownerToken = null)
        assertEquals(2, slotCache.size)

        // Adding slot_3 exceeds maxEntries (2): must evict unbound slot_2 ("ad_2") and keep bound slot_1 ("ad_1")
        slotCache.put("slot_3", "ad_3", ownerToken = owner3)
        assertEquals(listOf("ad_2"), destroyed)
        assertEquals(2, slotCache.size)
        assertEquals("ad_1", slotCache.get("slot_1", ownerToken = owner1))
        assertEquals("ad_3", slotCache.get("slot_3", ownerToken = owner3))

        // Adding slot_4 while slot_1 and slot_3 are both bound must NOT destroy any bound ad
        slotCache.put("slot_4", "ad_4", ownerToken = owner4)
        assertEquals(listOf("ad_2"), destroyed)
        assertEquals(3, slotCache.size)
        assertEquals("ad_1", slotCache.get("slot_1", ownerToken = owner1))
        assertEquals("ad_3", slotCache.get("slot_3", ownerToken = owner3))
        assertEquals("ad_4", slotCache.get("slot_4", ownerToken = owner4))

        // Once owner1 releases slot_1, pruneIfOverCapacityLocked immediately evicts and destroys ad_1
        slotCache.releaseOwner("slot_1", owner1)
        assertEquals(listOf("ad_2", "ad_1"), destroyed)
        assertEquals(2, slotCache.size)
        assertNull(slotCache.get("slot_1", ownerToken = owner1))
    }

    private fun createInMemorySharedPrefs(): android.content.SharedPreferences {
        val backingStore = mutableMapOf<String, Any?>()
        val fakeEditor = java.lang.reflect.Proxy.newProxyInstance(
            android.content.SharedPreferences.Editor::class.java.classLoader,
            arrayOf(android.content.SharedPreferences.Editor::class.java),
        ) { proxy, method, args ->
            when (method.name) {
                "putLong" -> {
                    backingStore[args[0] as String] = args[1] as Long
                    proxy
                }
                "putString" -> {
                    backingStore[args[0] as String] = args[1] as? String
                    proxy
                }
                "remove" -> {
                    backingStore.remove(args[0] as String)
                    proxy
                }
                "clear" -> {
                    backingStore.clear()
                    proxy
                }
                "commit" -> true
                "apply" -> Unit
                else -> proxy
            }
        } as android.content.SharedPreferences.Editor

        return java.lang.reflect.Proxy.newProxyInstance(
            android.content.SharedPreferences::class.java.classLoader,
            arrayOf(android.content.SharedPreferences::class.java),
        ) { _, method, args ->
            when (method.name) {
                "getLong" -> (backingStore[args[0] as String] as? Long) ?: (args[1] as Long)
                "getString" -> (backingStore[args[0] as String] as? String) ?: (args[1] as? String)
                "contains" -> backingStore.containsKey(args[0] as String)
                "edit" -> fakeEditor
                "getAll" -> backingStore.toMap()
                else -> null
            }
        } as android.content.SharedPreferences
    }

    @Test
    fun `interstitial ad manager persists cooldown in SharedPreferences and restores across new instance`() {
        val fakePrefs = createInMemorySharedPrefs()
        var elapsed1 = 25_000L
        var epochClock = 1_760_000_000_000L
        // Seed first_open_epoch_ms 10 minutes earlier so first-install grace is already satisfied
        fakePrefs.edit().putLong("first_open_epoch_ms", epochClock - 600_000L).apply()

        val firstInstance = InterstitialAdManager(
            appContext = null,
            cooldownMillis = AdMobConstants.INTERSTITIAL_POST_APPLY_COOLDOWN_MS,
            clockMillis = { elapsed1 },
            wallClockMillis = { epochClock },
            sharedPrefsProvider = { fakePrefs },
        )

        assertTrue(firstInstance.canShowAd(isPostApply = true))
        firstInstance.markShownNowForTest()
        assertFalse(firstInstance.canShowAd(isPostApply = true))
        assertEquals(1_760_000_000_000L, fakePrefs.getLong("last_interstitial_epoch_ms", 0L))

        // Simulate app restart 50 seconds later with a new InterstitialAdManager instance
        var elapsed2 = 1_000L
        epochClock += 50_000L
        val restartedInstance = InterstitialAdManager(
            appContext = null,
            cooldownMillis = AdMobConstants.INTERSTITIAL_POST_APPLY_COOLDOWN_MS,
            clockMillis = { elapsed2 },
            wallClockMillis = { epochClock },
            sharedPrefsProvider = { fakePrefs },
        )
        restartedInstance.warmUp()

        assertFalse(restartedInstance.canShowAd(isPostApply = true))
        assertEquals(70L, restartedInstance.remainingCooldownSeconds(isPostApply = true))

        // Advance wall clock by remaining 70 seconds (total 120s elapsed since persisted timestamp)
        elapsed2 += 70_000L
        epochClock += 70_000L
        assertTrue(restartedInstance.canShowAd(isPostApply = true))
        assertEquals(0L, restartedInstance.remainingCooldownSeconds(isPostApply = true))
    }

    @Test
    fun `interstitial enforces 120s first-install grace and 30s apply vs 45s browse session warm-up`() {
        val fakePrefs = createInMemorySharedPrefs()
        var elapsed = 10_000L
        var epoch = 1_760_000_000_000L

        val manager = InterstitialAdManager(
            appContext = null,
            clockMillis = { elapsed },
            wallClockMillis = { epoch },
            sharedPrefsProvider = { fakePrefs },
        )
        manager.warmUp()
        manager.onHomeEntered(elapsed)

        // First install: blocked for full 120s regardless of Post-Apply or Browse
        assertFalse(manager.canShowAd(isPostApply = true))
        assertFalse(manager.canShowAd(isPostApply = false))
        assertEquals(120L, manager.remainingCooldownSeconds(isPostApply = true))

        elapsed += 119_000L
        epoch += 119_000L
        assertFalse(manager.canShowAd(isPostApply = true))
        assertEquals(1L, manager.remainingCooldownSeconds(isPostApply = true))

        elapsed += 1_000L
        epoch += 1_000L
        assertTrue(manager.canShowAd(isPostApply = true))
        assertTrue(manager.canShowAd(isPostApply = false))

        // New session (first_open already > 120s ago): enforce 30s Post-Apply / 45s Browse warm-up
        val secondSession = InterstitialAdManager(
            appContext = null,
            clockMillis = { elapsed },
            wallClockMillis = { epoch },
            sharedPrefsProvider = { fakePrefs },
        )
        secondSession.warmUp()
        secondSession.onHomeEntered(elapsed)

        assertFalse(secondSession.canShowAd(isPostApply = true))
        assertFalse(secondSession.canShowAd(isPostApply = false))

        elapsed += 30_000L
        epoch += 30_000L
        assertTrue(secondSession.canShowAd(isPostApply = true))
        assertFalse(secondSession.canShowAd(isPostApply = false))

        elapsed += 15_000L
        epoch += 15_000L
        assertTrue(secondSession.canShowAd(isPostApply = false))
    }

    @Test
    fun `interstitial enforces session cap 4 with 30-min background reset, daily cap 10, and 50-min RAM expiry`() {
        val fakePrefs = createInMemorySharedPrefs()
        var elapsed = 1_000_000L
        var epoch = 1_760_000_000_000L
        fakePrefs.edit().putLong("first_open_epoch_ms", epoch - 600_000L).apply()

        val manager = InterstitialAdManager(
            appContext = null,
            clockMillis = { elapsed },
            wallClockMillis = { epoch },
            sharedPrefsProvider = { fakePrefs },
        )
        manager.warmUp()

        // Show 4 interstitials spaced 3 minutes apart -> reaches Session Cap (4)
        repeat(4) {
            assertTrue(manager.canShowAd(isPostApply = true))
            manager.markShownNowForTest()
            elapsed += 180_000L
            epoch += 180_000L
        }
        assertEquals(4, manager.sessionShownCount)
        assertEquals(4, manager.dailyShownCount())
        assertTrue(manager.isAtSessionOrDailyCap())
        assertFalse(manager.canShowAd(isPostApply = true))

        // Background < 30 min does NOT reset session cap
        manager.onAppBackgrounded(elapsed)
        elapsed += 20L * 60L * 1000L
        epoch += 20L * 60L * 1000L
        manager.onAppForegrounded(elapsed)
        assertEquals(4, manager.sessionShownCount)
        assertFalse(manager.canShowAd(isPostApply = true))

        // Background >= 30 min resets session cap (and starts a fresh warm-up window)
        manager.onAppBackgrounded(elapsed)
        elapsed += 30L * 60L * 1000L
        epoch += 30L * 60L * 1000L
        manager.onAppForegrounded(elapsed)
        assertEquals(0, manager.sessionShownCount)

        // Advance past warm-up and exhaust remaining 6 impressions to hit Daily Cap (10/24h)
        elapsed += 60_000L
        epoch += 60_000L
        repeat(4) {
            assertTrue(manager.canShowAd(isPostApply = true))
            manager.markShownNowForTest()
            elapsed += 180_000L
            epoch += 180_000L
        }
        // Reset session again via 30m idle
        manager.onAppBackgrounded(elapsed)
        elapsed += 30L * 60L * 1000L
        epoch += 30L * 60L * 1000L
        manager.onAppForegrounded(elapsed)
        elapsed += 60_000L
        epoch += 60_000L
        repeat(2) {
            assertTrue(manager.canShowAd(isPostApply = true))
            manager.markShownNowForTest()
            elapsed += 180_000L
            epoch += 180_000L
        }

        // Now daily cap (10) is reached even though session count is only 2
        assertEquals(2, manager.sessionShownCount)
        assertEquals(10, manager.dailyShownCount())
        assertTrue(manager.isAtSessionOrDailyCap())
        assertFalse(manager.canShowAd(isPostApply = true))

        // Verify 50-minute RAM expiry helper
        manager.setLoadedTimestampForTest(elapsed)
        assertFalse(manager.isCachedAdExpired(elapsed + 49L * 60L * 1000L))
        assertTrue(manager.isCachedAdExpired(elapsed + 50L * 60L * 1000L))

        // Advance past 24 hours -> daily cap window rolls over and permits ads again
        elapsed += 25L * 60L * 60L * 1000L
        epoch += 25L * 60L * 60L * 1000L
        assertEquals(0, manager.dailyShownCount())
        assertFalse(manager.isAtSessionOrDailyCap())
        assertTrue(manager.canShowAd(isPostApply = true))
    }

    @Test
    fun `ump consent gate blocks interstitial, rewarded, and native preload and show when canRequestAds is false`() {
        var consentAllowed = false
        var interstitialLoadCalls = 0
        var rewardedLoadCalls = 0
        var nativeLoadCalls = 0

        val interstitialManager = InterstitialAdManager(
            appContext = null,
            firstInstallGraceMillis = 0L,
            clockMillis = { 100_000L },
            wallClockMillis = { 1_760_000_000_000L },
            canRequestAds = { consentAllowed },
            customAdLoader = { _, _, _ -> interstitialLoadCalls++ },
        )
        val rewardedManager = com.example.ads.RewardedAdManager(
            appContext = null,
            adUnitId = AdMobConstants.TEST_REWARDED_UNIT_ID,
            canRequestAds = { consentAllowed },
            clockMillis = { 100_000L },
            customAdLoader = { _, _, _ -> rewardedLoadCalls++ },
        )
        val nativeBuffer = NativeAdBuffer<String>(
            bufferSize = 2,
            canRequestAds = { consentAllowed },
            onDestroy = {},
            startLoad = { _, _ -> nativeLoadCalls++ },
        )

        // With consent == false, preload() and show() MUST NOT invoke SDK load methods
        assertFalse(interstitialManager.canShowAd())
        interstitialManager.preload()
        assertEquals(0, interstitialLoadCalls)

        var interstitialCompleted = false
        val interstitialShown = interstitialManager.showIfEligible(
            activity = null,
            triggerName = "consent_gate_test",
            onComplete = { interstitialCompleted = true },
        )
        assertFalse(interstitialShown)
        assertTrue(interstitialCompleted)
        assertEquals(0, interstitialLoadCalls)

        rewardedManager.preload()
        assertEquals(0, rewardedLoadCalls)
        assertFalse(rewardedManager.isAdReady)

        var rewardedEarned = 0
        var rewardedFallback = 0
        rewardedManager.show(
            activity = null,
            onRewardEarned = { rewardedEarned++ },
            onFallback = { rewardedFallback++ },
        )
        assertEquals(0, rewardedEarned)
        assertEquals(1, rewardedFallback)
        assertEquals(0, rewardedLoadCalls)

        var nativeFailed = 0
        nativeBuffer.preloadBuffer()
        assertNull(nativeBuffer.popAd())
        nativeBuffer.requestAd(onLoaded = {}, onFailed = { nativeFailed++ })
        assertEquals(1, nativeFailed)
        assertEquals(0, nativeLoadCalls)

        // Once consent transitions to true, preloads proceed normally
        consentAllowed = true
        assertTrue(interstitialManager.canShowAd())
        interstitialManager.preload()
        assertEquals(1, interstitialLoadCalls)

        rewardedManager.preload()
        assertEquals(1, rewardedLoadCalls)

        nativeBuffer.preloadBuffer()
        assertEquals(2, nativeLoadCalls)
    }

    @Test
    fun `consent revocation transitions canRequestAds to false and invokes clearCachedAds on all managers`() {
        val destroyedNativeAds = mutableListOf<String>()
        val pendingNativeLoads = ArrayDeque<Pair<(String) -> Unit, () -> Unit>>()
        var clearCallbacksInvoked = 0

        lateinit var consentManager: com.example.ads.GoogleMobileAdsConsentManager
        lateinit var interstitialManager: InterstitialAdManager
        lateinit var rewardedManager: com.example.ads.RewardedAdManager
        lateinit var nativeBuffer: NativeAdBuffer<String>

        consentManager = com.example.ads.GoogleMobileAdsConsentManager(
            onConsentRevoked = {
                clearCallbacksInvoked++
                interstitialManager.clearCachedAds()
                rewardedManager.clearCachedAds()
                nativeBuffer.clear()
            },
            initialCanRequestAds = true,
        )

        interstitialManager = InterstitialAdManager(
            appContext = null,
            firstInstallGraceMillis = 0L,
            clockMillis = { 50_000L },
            wallClockMillis = { 1_760_000_000_000L },
            canRequestAds = { consentManager.canRequestAds.value },
        )
        rewardedManager = com.example.ads.RewardedAdManager(
            appContext = null,
            adUnitId = AdMobConstants.TEST_REWARDED_UNIT_ID,
            canRequestAds = { consentManager.canRequestAds.value },
            clockMillis = { 50_000L },
        )
        nativeBuffer = NativeAdBuffer<String>(
            bufferSize = 2,
            canRequestAds = { consentManager.canRequestAds.value },
            onDestroy = { ad -> destroyedNativeAds += ad },
            startLoad = { onLoaded, onFailed ->
                pendingNativeLoads.addLast(onLoaded to onFailed)
            },
        )

        // Seed cached state across all 3 managers while consent is granted
        assertTrue(consentManager.canRequestAds.value)
        interstitialManager.setLoadedTimestampForTest(50_000L)
        rewardedManager.setLoadedTimestampForTest(50_000L)
        nativeBuffer.preloadBuffer()
        assertEquals(2, pendingNativeLoads.size)
        pendingNativeLoads.removeFirst().first("native_ad_1")
        pendingNativeLoads.removeFirst().first("native_ad_2")
        assertEquals(2, nativeBuffer.bufferedCount)

        // Privacy options form revokes consent (true -> false)
        consentManager.handlePrivacyOptionsOutcome(canRequestNow = false)

        assertFalse(consentManager.canRequestAds.value)
        assertEquals(1, clearCallbacksInvoked)
        assertEquals(0L, interstitialManager.loadedTimestampForTest)
        assertFalse(interstitialManager.hasCachedAdForTest)
        assertEquals(0L, rewardedManager.loadedTimestampForTest)
        assertFalse(rewardedManager.isAdReady)
        assertEquals(0, nativeBuffer.bufferedCount)
        assertEquals(listOf("native_ad_1", "native_ad_2"), destroyedNativeAds)

        // Repeating with false does not redundantly fire consent revocation callback
        consentManager.handlePrivacyOptionsOutcome(canRequestNow = false)
        assertEquals(1, clearCallbacksInvoked)

        // Consent update / form load transition (true -> false) also triggers clearCachedAds
        var updateRevokeCallbacks = 0
        val updateConsentManager = com.example.ads.GoogleMobileAdsConsentManager(
            onConsentRevoked = { updateRevokeCallbacks++ },
            initialCanRequestAds = true,
        )
        updateConsentManager.handleConsentUpdateOutcome(canRequestNow = false)
        assertFalse(updateConsentManager.canRequestAds.value)
        assertEquals(1, updateRevokeCallbacks)
        updateConsentManager.handleConsentUpdateOutcome(canRequestNow = false)
        assertEquals(1, updateRevokeCallbacks)
    }

    @Test
    fun `consent re-grant after revocation restores canRequestAds to true and re-enables ad requests`() {
        var revokeCallbacks = 0
        var adsReadyCallbacks = 0
        var interstitialLoads = 0
        var rewardedLoads = 0
        var nativeLoads = 0

        lateinit var consentManager: com.example.ads.GoogleMobileAdsConsentManager
        lateinit var interstitialManager: InterstitialAdManager
        lateinit var rewardedManager: com.example.ads.RewardedAdManager
        lateinit var nativeBuffer: NativeAdBuffer<String>

        consentManager = com.example.ads.GoogleMobileAdsConsentManager(
            onConsentRevoked = {
                revokeCallbacks++
                interstitialManager.clearCachedAds()
                rewardedManager.clearCachedAds()
                nativeBuffer.clear()
            },
            initialCanRequestAds = true,
        )
        interstitialManager = InterstitialAdManager(
            appContext = null,
            firstInstallGraceMillis = 0L,
            clockMillis = { 100_000L },
            wallClockMillis = { 1_760_000_000_000L },
            canRequestAds = { consentManager.canRequestAds.value },
            customAdLoader = { _, _, _ -> interstitialLoads++ },
        )
        rewardedManager = com.example.ads.RewardedAdManager(
            appContext = null,
            adUnitId = AdMobConstants.TEST_REWARDED_UNIT_ID,
            canRequestAds = { consentManager.canRequestAds.value },
            clockMillis = { 100_000L },
            customAdLoader = { _, _, _ -> rewardedLoads++ },
        )
        nativeBuffer = NativeAdBuffer<String>(
            bufferSize = 2,
            canRequestAds = { consentManager.canRequestAds.value },
            onDestroy = {},
            startLoad = { _, _ -> nativeLoads++ },
        )

        // Start granted (true)
        assertTrue(consentManager.canRequestAds.value)
        assertTrue(interstitialManager.canShowAd())

        // Revoke via Privacy Options (true -> false)
        consentManager.handlePrivacyOptionsOutcome(canRequestNow = false)
        assertFalse(consentManager.canRequestAds.value)
        assertEquals(1, revokeCallbacks)
        assertFalse(interstitialManager.canShowAd())
        interstitialManager.preload()
        rewardedManager.preload()
        nativeBuffer.preloadBuffer()
        assertEquals(0, interstitialLoads)
        assertEquals(0, rewardedLoads)
        assertEquals(0, nativeLoads)

        // Re-grant via Privacy Options (false -> true)
        consentManager.handlePrivacyOptionsOutcome(
            canRequestNow = true,
            onAdsReady = { adsReadyCallbacks++ },
        )
        assertTrue(consentManager.canRequestAds.value)
        assertEquals(1, adsReadyCallbacks)
        assertTrue(interstitialManager.canShowAd())

        interstitialManager.preload()
        rewardedManager.preload()
        nativeBuffer.preloadBuffer()
        assertEquals(1, interstitialLoads)
        assertEquals(1, rewardedLoads)
        assertEquals(2, nativeLoads)

        // Subsequent revoke -> re-grant via handleConsentUpdateOutcome continues to work cleanly
        consentManager.handleConsentUpdateOutcome(canRequestNow = false)
        assertFalse(consentManager.canRequestAds.value)
        assertEquals(2, revokeCallbacks)

        consentManager.handleConsentUpdateOutcome(
            canRequestNow = true,
            onAdsReady = { adsReadyCallbacks++ },
        )
        assertTrue(consentManager.canRequestAds.value)
        assertEquals(2, adsReadyCallbacks)
    }

    @Test
    fun `rewarded ad manager discards cached ads older than 55 minutes before showing`() {
        var fakeClockMs = 100_000L
        var loadAttempts = 0
        val rewardedManager = com.example.ads.RewardedAdManager(
            appContext = null,
            adUnitId = AdMobConstants.TEST_REWARDED_UNIT_ID,
            adMaxAgeMillis = AdMobConstants.REWARDED_AD_MAX_AGE_MS,
            clockMillis = { fakeClockMs },
            customAdLoader = { _, _, _ -> loadAttempts++ },
        )

        assertEquals(55L * 60L * 1000L, AdMobConstants.REWARDED_AD_MAX_AGE_MS)

        // Simulate a RewardedAd loaded at T = 100_000ms
        rewardedManager.setLoadedTimestampForTest(fakeClockMs)
        assertFalse(rewardedManager.isCachedAdExpired(fakeClockMs))

        // At 54m 59.999s -> still valid
        fakeClockMs += (55L * 60L * 1000L) - 1L
        assertFalse(rewardedManager.isCachedAdExpired(fakeClockMs))
        assertEquals(100_000L, rewardedManager.loadedTimestampForTest)

        // At 55m 00.000s -> expired; show() discards it, triggers fallback, and schedules fresh preload
        fakeClockMs += 1L
        assertTrue(rewardedManager.isCachedAdExpired(fakeClockMs))

        var fallbackCount = 0
        var rewardCount = 0
        rewardedManager.show(
            activity = null,
            onRewardEarned = { rewardCount++ },
            onFallback = { fallbackCount++ },
        )
        assertEquals(0L, rewardedManager.loadedTimestampForTest)
        assertEquals(0, rewardCount)
        assertEquals(1, fallbackCount)
        assertEquals(1, loadAttempts)
    }
}
