package com.example

import android.app.Activity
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
import com.google.android.gms.ads.AdError
import com.google.android.gms.ads.FullScreenContentCallback
import com.google.android.gms.ads.OnPaidEventListener
import com.google.android.gms.ads.ResponseInfo
import com.google.android.gms.ads.interstitial.InterstitialAd
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AdMobPolicyTest {

    private class FakeInterstitialAd : InterstitialAd() {
        private var callback: FullScreenContentCallback? = null
        private var paidListener: OnPaidEventListener? = null
        private var placementIdValue: Long = 0L

        override fun getAdUnitId(): String = AdMobConstants.TEST_INTERSTITIAL_UNIT_ID
        override fun getFullScreenContentCallback(): FullScreenContentCallback? = callback
        override fun getOnPaidEventListener(): OnPaidEventListener? = paidListener
        override fun getPlacementId(): Long = placementIdValue
        override fun getResponseInfo(): ResponseInfo = throw UnsupportedOperationException("Not needed")
        override fun setFullScreenContentCallback(cb: FullScreenContentCallback?) {
            callback = cb
        }
        override fun setImmersiveMode(immersiveMode: Boolean) = Unit
        override fun setOnPaidEventListener(listener: OnPaidEventListener?) {
            paidListener = listener
        }
        override fun setPlacementId(placementId: Long) {
            placementIdValue = placementId
        }
        override fun show(activity: Activity) = Unit
    }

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
    fun `interstitial cooldown strictly enforces 90s minimum cooldown and hard floor never below 60s`() {
        var fakeClockMs = 1_000_000L
        var fakeEpochMs = 1_760_000_000_000L
        val manager = InterstitialAdManager(
            appContext = null,
            cooldownMillis = AdMobConstants.INTERSTITIAL_MIN_COOLDOWN_MS,
            firstInstallGraceMillis = 0L,
            clockMillis = { fakeClockMs },
            wallClockMillis = { fakeEpochMs },
        )

        assertEquals(90_000L, manager.effectiveCooldownMillisForTest)
        assertTrue(manager.canShowAd())
        manager.markShownNowForTest()

        // Immediately after showing: blocked for full 90s
        assertFalse(manager.canShowAd())
        assertEquals(90L, manager.remainingCooldownSeconds())

        // At 89.999s: still blocked (1s left)
        fakeClockMs += 89_999L
        fakeEpochMs += 89_999L
        assertFalse(manager.canShowAd())
        assertEquals(1L, manager.remainingCooldownSeconds())

        // At 90.000s: allowed again
        fakeClockMs += 1L
        fakeEpochMs += 1L
        assertTrue(manager.canShowAd())
        assertEquals(0L, manager.remainingCooldownSeconds())

        // Hard floor: attempting to configure < 60s cooldown is clamped up to 60s
        val flooredManager = InterstitialAdManager(
            appContext = null,
            cooldownMillis = 15_000L,
            firstInstallGraceMillis = 0L,
            clockMillis = { fakeClockMs },
            wallClockMillis = { fakeEpochMs },
        )
        assertEquals(60_000L, flooredManager.effectiveCooldownMillisForTest)
    }

    @Test
    fun `interstitial smart preloading only triggers when remaining cooldown is within 20s window`() {
        var fakeClockMs = 1_000_000L
        var fakeEpochMs = 1_760_000_000_000L
        var loadCalls = 0
        val manager = InterstitialAdManager(
            appContext = null,
            cooldownMillis = AdMobConstants.INTERSTITIAL_MIN_COOLDOWN_MS,
            firstInstallGraceMillis = 0L,
            clockMillis = { fakeClockMs },
            wallClockMillis = { fakeEpochMs },
            customAdLoader = { _, _, _ -> loadCalls++ },
        )

        // Show once -> 90s remaining
        manager.markShownNowForTest()
        assertEquals(90L, manager.remainingCooldownSeconds())
        assertFalse(manager.shouldPreloadNow())
        manager.preload()
        assertEquals(0, loadCalls)

        // At 69s elapsed (21s remaining) -> still outside <= 20s smart preload window
        fakeClockMs += 69_000L
        fakeEpochMs += 69_000L
        assertEquals(21L, manager.remainingCooldownSeconds())
        assertFalse(manager.shouldPreloadNow())
        manager.preload()
        assertEquals(0, loadCalls)

        // At 70s elapsed (20s remaining) -> enters smart preload window and triggers load once
        fakeClockMs += 1_000L
        fakeEpochMs += 1_000L
        assertEquals(20L, manager.remainingCooldownSeconds())
        assertTrue(manager.shouldPreloadNow())
        manager.preload()
        assertEquals(1, loadCalls)
    }

    @Test
    fun `tryShowInterstitial proceeds immediately with zero delay when ineligible or ad unavailable`() {
        var fakeClockMs = 1_000_000L
        var fakeEpochMs = 1_760_000_000_000L
        val manager = InterstitialAdManager(
            appContext = null,
            firstInstallGraceMillis = 0L,
            clockMillis = { fakeClockMs },
            wallClockMillis = { fakeEpochMs },
        )

        var proceededCount = 0
        val shown = manager.tryShowInterstitial(
            activity = null,
            triggerName = "apply_static_setup",
        ) {
            proceededCount++
        }
        assertFalse(shown)
        assertEquals(1, proceededCount)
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
        assertEquals(90_000L, AdMobConstants.INTERSTITIAL_MIN_COOLDOWN_MS)
        assertEquals(60_000L, AdMobConstants.INTERSTITIAL_COOLDOWN_FLOOR_MS)
        assertEquals(120_000L, AdMobConstants.FULL_SCREEN_AD_MIN_GAP_MS)
        assertEquals(60_000L, AdMobConstants.FIRST_INSTALL_GRACE_MS)
        assertEquals(30_000L, AdMobConstants.SESSION_WARMUP_GRACE_MS)
        assertEquals(6, AdMobConstants.INTERSTITIAL_SESSION_CAP)
        assertEquals(15, AdMobConstants.INTERSTITIAL_DAILY_CAP)
        assertEquals(50L * 60L * 1000L, AdMobConstants.INTERSTITIAL_MAX_AGE_MS)
        assertEquals(20L, AdMobConstants.INTERSTITIAL_SMART_PRELOAD_WINDOW_SECONDS)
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
            cooldownMillis = AdMobConstants.INTERSTITIAL_MIN_COOLDOWN_MS,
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
                "putInt" -> {
                    backingStore[args[0] as String] = args[1] as Int
                    proxy
                }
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
                "getInt" -> (backingStore[args[0] as String] as? Int) ?: (args[1] as Int)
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
    fun `interstitial ad manager persists cooldown and session cap across process restart`() {
        val fakePrefs = createInMemorySharedPrefs()
        var elapsed1 = 25_000L
        var epochClock = 1_760_000_000_000L
        // Seed first_open_epoch_ms 10 minutes earlier so first-install grace is already satisfied
        fakePrefs.edit().putLong("first_open_epoch_ms", epochClock - 600_000L).apply()

        val firstInstance = InterstitialAdManager(
            appContext = null,
            cooldownMillis = AdMobConstants.INTERSTITIAL_MIN_COOLDOWN_MS,
            clockMillis = { elapsed1 },
            wallClockMillis = { epochClock },
            sharedPrefsProvider = { fakePrefs },
        )

        assertTrue(firstInstance.canShowAd())
        firstInstance.markShownNowForTest()
        assertFalse(firstInstance.canShowAd())
        assertEquals(1, firstInstance.sessionShownCount)
        assertEquals(1_760_000_000_000L, fakePrefs.getLong("last_interstitial_epoch_ms", 0L))

        // Simulate app process death & restart 50 seconds later (< 30m idle) -> cooldown AND session cap preserved
        var elapsed2 = 1_000L
        epochClock += 50_000L
        val restartedInstance = InterstitialAdManager(
            appContext = null,
            cooldownMillis = AdMobConstants.INTERSTITIAL_MIN_COOLDOWN_MS,
            clockMillis = { elapsed2 },
            wallClockMillis = { epochClock },
            sharedPrefsProvider = { fakePrefs },
        )
        restartedInstance.warmUp()

        assertEquals(1, restartedInstance.sessionShownCount)
        assertFalse(restartedInstance.canShowAd())
        assertEquals(40L, restartedInstance.remainingCooldownSeconds())

        // Advance wall clock by remaining 40 seconds (total 90s elapsed since persisted timestamp)
        elapsed2 += 40_000L
        epochClock += 40_000L
        assertTrue(restartedInstance.canShowAd())
        assertEquals(0L, restartedInstance.remainingCooldownSeconds())

        // Backgrounding >= 30m then restarting process resets persisted session cap to 0
        restartedInstance.onAppBackgrounded(nowElapsedMs = elapsed2, nowEpochMs = epochClock)
        epochClock += 30L * 60L * 1000L
        val afterLongIdleInstance = InterstitialAdManager(
            appContext = null,
            cooldownMillis = AdMobConstants.INTERSTITIAL_MIN_COOLDOWN_MS,
            clockMillis = { 5_000L },
            wallClockMillis = { epochClock },
            sharedPrefsProvider = { fakePrefs },
        )
        afterLongIdleInstance.warmUp()
        assertEquals(0, afterLongIdleInstance.sessionShownCount)
    }

    @Test
    fun `interstitial enforces 60s first-install grace and 30s session warm-up`() {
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

        // First install: blocked for full 60s
        assertFalse(manager.canShowAd())
        assertEquals(60L, manager.remainingCooldownSeconds())

        elapsed += 59_000L
        epoch += 59_000L
        assertFalse(manager.canShowAd())
        assertEquals(1L, manager.remainingCooldownSeconds())

        elapsed += 1_000L
        epoch += 1_000L
        assertTrue(manager.canShowAd())
        assertEquals(0L, manager.remainingCooldownSeconds())

        // New session (first_open already > 60s ago): enforce 30s session warm-up after Home entered
        val secondSession = InterstitialAdManager(
            appContext = null,
            clockMillis = { elapsed },
            wallClockMillis = { epoch },
            sharedPrefsProvider = { fakePrefs },
        )
        secondSession.warmUp()
        secondSession.onHomeEntered(elapsed)

        assertFalse(secondSession.canShowAd())
        assertEquals(30L, secondSession.remainingCooldownSeconds())

        elapsed += 29_999L
        epoch += 29_999L
        assertFalse(secondSession.canShowAd())
        assertEquals(1L, secondSession.remainingCooldownSeconds())

        elapsed += 1L
        epoch += 1L
        assertTrue(secondSession.canShowAd())
        assertEquals(0L, secondSession.remainingCooldownSeconds())
    }

    @Test
    fun `interstitial enforces session cap 6 with 30-min background reset, daily cap 15, and 50-min RAM expiry`() {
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

        // Show 6 interstitials spaced 2 minutes apart -> reaches Session Cap (6)
        repeat(6) {
            assertTrue(manager.canShowAd())
            manager.markShownNowForTest()
            elapsed += 120_000L
            epoch += 120_000L
        }
        assertEquals(6, manager.sessionShownCount)
        assertEquals(6, manager.dailyShownCount())
        assertTrue(manager.isAtSessionOrDailyCap())
        assertFalse(manager.canShowAd())

        // Background < 30 min does NOT reset session cap
        manager.onAppBackgrounded(nowElapsedMs = elapsed, nowEpochMs = epoch)
        elapsed += 20L * 60L * 1000L
        epoch += 20L * 60L * 1000L
        manager.onAppForegrounded(nowElapsedMs = elapsed, nowEpochMs = epoch)
        assertEquals(6, manager.sessionShownCount)
        assertFalse(manager.canShowAd())

        // Background >= 30 min resets session cap (and starts a fresh 30s warm-up window)
        manager.onAppBackgrounded(nowElapsedMs = elapsed, nowEpochMs = epoch)
        elapsed += 30L * 60L * 1000L
        epoch += 30L * 60L * 1000L
        manager.onAppForegrounded(nowElapsedMs = elapsed, nowEpochMs = epoch)
        assertEquals(0, manager.sessionShownCount)

        // Advance past 30s warm-up and show 6 more (total 12/15 daily)
        elapsed += 35_000L
        epoch += 35_000L
        repeat(6) {
            assertTrue(manager.canShowAd())
            manager.markShownNowForTest()
            elapsed += 120_000L
            epoch += 120_000L
        }
        // Reset session again via 30m idle and show remaining 3 (total 15/15 daily)
        manager.onAppBackgrounded(nowElapsedMs = elapsed, nowEpochMs = epoch)
        elapsed += 30L * 60L * 1000L
        epoch += 30L * 60L * 1000L
        manager.onAppForegrounded(nowElapsedMs = elapsed, nowEpochMs = epoch)
        elapsed += 35_000L
        epoch += 35_000L
        repeat(3) {
            assertTrue(manager.canShowAd())
            manager.markShownNowForTest()
            elapsed += 120_000L
            epoch += 120_000L
        }

        // Now daily cap (15) is reached even though session count is only 3
        assertEquals(3, manager.sessionShownCount)
        assertEquals(15, manager.dailyShownCount())
        assertTrue(manager.isAtSessionOrDailyCap())
        assertFalse(manager.canShowAd())

        // Verify 50-minute RAM expiry helper
        manager.setLoadedTimestampForTest(elapsed)
        assertFalse(manager.isCachedAdExpired(elapsed + 49L * 60L * 1000L))
        assertTrue(manager.isCachedAdExpired(elapsed + 50L * 60L * 1000L))

        // Advance past 24 hours -> daily cap window rolls over and permits ads again
        elapsed += 25L * 60L * 60L * 1000L
        epoch += 25L * 60L * 60L * 1000L
        assertEquals(0, manager.dailyShownCount())
        assertFalse(manager.isAtSessionOrDailyCap())
        assertTrue(manager.canShowAd())
    }

    @Test
    fun `clock rollback fails closed in both InterstitialAdManager and FullScreenAdGate`() {
        val interstitialPrefs = createInMemorySharedPrefs()
        val gatePrefs = createInMemorySharedPrefs()
        var epoch = 1_760_000_000_000L
        interstitialPrefs.edit()
            .putLong("first_open_epoch_ms", epoch - 600_000L)
            .putLong("last_interstitial_epoch_ms", epoch)
            .apply()
        gatePrefs.edit()
            .putLong("last_fullscreen_epoch_ms", epoch)
            .apply()

        // User rolls device clock backwards by 1 hour before restarting app
        var elapsed = 50_000L
        epoch -= 3_600_000L

        val gate = com.example.ads.FullScreenAdGate(
            appContext = null,
            minGapMillis = AdMobConstants.FULL_SCREEN_AD_MIN_GAP_MS,
            elapsedClockMillis = { elapsed },
            wallClockMillis = { epoch },
            sharedPrefsProvider = { gatePrefs },
        )
        assertFalse(gate.canShowInterstitialAfterAnyFullScreen())
        assertEquals(120L, gate.remainingGapSeconds())

        val manager = InterstitialAdManager(
            appContext = null,
            cooldownMillis = AdMobConstants.INTERSTITIAL_MIN_COOLDOWN_MS,
            clockMillis = { elapsed },
            wallClockMillis = { epoch },
            sharedPrefsProvider = { interstitialPrefs },
        )
        assertFalse(manager.canShowAd())
        assertEquals(90L, manager.remainingCooldownSeconds())

        // After monotonic 90s elapsed, interstitial cooldown expires cleanly; after 120s, gate expires
        elapsed += 90_000L
        epoch += 90_000L
        assertTrue(manager.canShowAd())
        assertFalse(gate.canShowInterstitialAfterAnyFullScreen())
        assertEquals(30L, gate.remainingGapSeconds())

        elapsed += 30_000L
        epoch += 30_000L
        assertTrue(gate.canShowInterstitialAfterAnyFullScreen())
    }

    @Test
    fun `discover 3d wallpaper predicate matches spatial IDs and 3D tags only`() {
        val spatialById = AppWallpaper(
            id = "spatial_001",
            title = "Depth City",
            animeSeries = "3D Spatial",
            imageUrl = "https://example.com/1.jpg",
            thumbnailUrl = "https://example.com/1_t.jpg",
        )
        val tagged3d = AppWallpaper(
            id = "wp_100",
            title = "Cyber Frame",
            animeSeries = "Sci-Fi",
            imageUrl = "https://example.com/2.jpg",
            thumbnailUrl = "https://example.com/2_t.jpg",
            tags = listOf("Anime", "3D"),
        )
        val tagged3dSpatial = AppWallpaper(
            id = "wp_101",
            title = "Parallax Shrine",
            animeSeries = "Anime",
            imageUrl = "https://example.com/3.jpg",
            thumbnailUrl = "https://example.com/3_t.jpg",
            tags = listOf("3D Spatial"),
        )
        val regularStatic = AppWallpaper(
            id = "wp_102",
            title = "Naruto",
            animeSeries = "Naruto",
            imageUrl = "https://example.com/4.jpg",
            thumbnailUrl = "https://example.com/4_t.jpg",
            tags = listOf("anime", "action"),
        )
        val regularLive = AppWallpaper(
            id = "live_103",
            title = "Gojo Live",
            animeSeries = "Jujutsu Kaisen",
            imageUrl = "https://example.com/5.mp4",
            thumbnailUrl = "https://example.com/5_t.jpg",
            isLive = true,
            tags = listOf("live", "anime"),
        )
        val regularAi = AppWallpaper(
            id = "ai_104",
            title = "Neon Shrine AI",
            animeSeries = "AI",
            imageUrl = "https://example.com/6.jpg",
            thumbnailUrl = "https://example.com/6_t.jpg",
            tags = listOf("ai", "neon"),
        )

        assertTrue(isDiscover3DWallpaper(spatialById))
        assertTrue(isDiscover3DWallpaper(tagged3d))
        assertTrue(isDiscover3DWallpaper(tagged3dSpatial))
        assertFalse(isDiscover3DWallpaper(regularStatic))
        assertFalse(isDiscover3DWallpaper(regularLive))
        assertFalse(isDiscover3DWallpaper(regularAi))
    }

    @Test
    fun `consent manager queues and flushes onAdsReady callbacks while MobileAds init is in flight`() {
        val consentManager = com.example.ads.GoogleMobileAdsConsentManager(
            onConsentRevoked = {},
            initialCanRequestAds = false,
        )
        consentManager.beginSimulatedMobileAdsInitForTest()

        var callback1 = 0
        var callback2 = 0
        consentManager.handleConsentUpdateOutcome(canRequestNow = true, onAdsReady = { callback1++ })
        consentManager.handleConsentUpdateOutcome(canRequestNow = true, onAdsReady = { callback2++ })

        // Still initializing -> queued, not swallowed and not prematurely fired
        assertEquals(0, callback1)
        assertEquals(0, callback2)

        // When MobileAds.initialize completes -> ALL queued callbacks flush cleanly
        consentManager.completeSimulatedMobileAdsInitForTest(canRequestNow = true)
        assertTrue(consentManager.canRequestAds.value)
        assertEquals(1, callback1)
        assertEquals(1, callback2)
    }

    @Test
    fun `native ad manager resolves slot cap to 5 on normal devices and 3 on low-RAM devices`() {
        assertEquals(5, com.example.ads.NativeAdManager.resolveMaxCachedSlots(isLowRamDevice = false))
        assertEquals(3, com.example.ads.NativeAdManager.resolveMaxCachedSlots(isLowRamDevice = true))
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
        val interstitialShown = interstitialManager.tryShowInterstitial(
            activity = null,
            triggerName = "consent_gate_test",
            onProceed = { interstitialCompleted = true },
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

    @Test
    fun `interstitial re-entrancy guard isShowing blocks double tap and resets cleanly on dismiss or show failure`() {
        val activity = Robolectric.buildActivity(Activity::class.java).create().get()
        var elapsed = 1_000_000L
        var epoch = 1_760_000_000_000L
        var activeCallback: FullScreenContentCallback? = null
        var showCalls = 0

        val manager = InterstitialAdManager(
            appContext = null,
            firstInstallGraceMillis = 0L,
            clockMillis = { elapsed },
            wallClockMillis = { epoch },
            customAdShower = { _, _, cb ->
                showCalls++
                activeCallback = cb
                cb.onAdShowedFullScreenContent()
            },
        )
        manager.setCachedAdForTest(FakeInterstitialAd(), loadedAtMs = elapsed)

        var firstProceeds = 0
        var secondProceeds = 0

        // First tap claims isShowing lock and opens ad
        assertTrue(
            manager.tryShowInterstitial(activity, "apply_static_setup") {
                firstProceeds++
            },
        )
        assertTrue(manager.isAdShowing)
        assertEquals(1, showCalls)
        assertEquals(0, firstProceeds)

        // Second tap while isShowing == true MUST be ignored completely (no duplicate onProceed, no second show)
        assertFalse(
            manager.tryShowInterstitial(activity, "apply_static_setup") {
                secondProceeds++
            },
        )
        assertTrue(manager.isAdShowing)
        assertEquals(1, showCalls)
        assertEquals(0, secondProceeds)

        // Dismiss releases isShowing, runs firstProceeds once, starts 90s cooldown
        activeCallback?.onAdDismissedFullScreenContent()
        assertFalse(manager.isAdShowing)
        assertEquals(1, firstProceeds)
        assertEquals(0, secondProceeds)
        assertEquals(1, manager.sessionShownCount)
        assertEquals(90L, manager.remainingCooldownSeconds())

        // Verify failure to show also releases isShowing lock and calls onProceed once without stalling
        elapsed += 95_000L
        epoch += 95_000L
        val failingManager = InterstitialAdManager(
            appContext = null,
            firstInstallGraceMillis = 0L,
            clockMillis = { elapsed },
            wallClockMillis = { epoch },
            customAdShower = { _, _, cb ->
                cb.onAdFailedToShowFullScreenContent(AdError(0, "Display error", "test"))
            },
        )
        failingManager.setCachedAdForTest(FakeInterstitialAd(), loadedAtMs = elapsed)
        var failProceeds = 0
        failingManager.tryShowInterstitial(activity, "apply_live_wallpaper") {
            failProceeds++
        }
        assertFalse(failingManager.isAdShowing)
        assertEquals(1, failProceeds)
        assertEquals(0, failingManager.sessionShownCount)
    }

    @Test
    fun `all 7 high-intent interstitial trigger points enforce cooldown and session cap while Back never triggers interstitial`() {
        val activity = Robolectric.buildActivity(Activity::class.java).create().get()
        val fakePrefs = createInMemorySharedPrefs()
        var elapsed = 500_000L
        var epoch = 1_760_000_000_000L
        fakePrefs.edit().putLong("first_open_epoch_ms", epoch - 600_000L).apply()

        val shownTriggers = mutableListOf<String>()
        val manager = InterstitialAdManager(
            appContext = null,
            cooldownMillis = AdMobConstants.INTERSTITIAL_MIN_COOLDOWN_MS,
            clockMillis = { elapsed },
            wallClockMillis = { epoch },
            sharedPrefsProvider = { fakePrefs },
            customAdShower = { _, _, cb ->
                cb.onAdShowedFullScreenContent()
                cb.onAdDismissedFullScreenContent()
            },
        )
        manager.warmUp()

        // The exact 7 approved high-intent trigger points (Phase 3 policy):
        // 1. Apply Static / Double Wallpaper
        // 2. Apply Live / 3D Spatial Wallpaper
        // 3. Open 3D Spatial Tab item
        // 4. Open Matching Tab item
        // 5. Open Rating Tab item
        // 6. Open Discover 3D-tagged/spatial item ONLY
        // 7. Open Collection Matching item
        val sevenTriggers = listOf(
            "apply_static_setup",
            "apply_live_wallpaper",
            "open_spatial_3d_tab",
            "open_matching_tab",
            "open_rating_tab",
            "open_discover_3d",
            "open_collection_matching",
        )

        // First 6 triggers succeed in Session 1 when spaced >= 90s apart;
        // immediate follow-up during 90s cooldown must NOT show and must still run onProceed immediately.
        for (index in 0 until 6) {
            val trigger = sevenTriggers[index]
            manager.setCachedAdForTest(FakeInterstitialAd(), loadedAtMs = elapsed)
            var proceeded = 0
            val shown = manager.tryShowInterstitial(activity, trigger) {
                proceeded++
            }
            assertTrue("Trigger '$trigger' should show when eligible", shown)
            assertEquals(1, proceeded)
            shownTriggers += trigger

            // Immediate follow-up inside 90s cooldown must proceed immediately without showing
            manager.setCachedAdForTest(FakeInterstitialAd(), loadedAtMs = elapsed)
            var cooldownProceeded = 0
            val blockedDuringCooldown = manager.tryShowInterstitial(activity, "apply_double_wallpaper") {
                cooldownProceeded++
            }
            assertFalse("Immediate follow-up after '$trigger' must be blocked by 90s cooldown", blockedDuringCooldown)
            assertEquals(1, cooldownProceeded)

            elapsed += 90_000L
            epoch += 90_000L
        }

        // 7th trigger in the same session is blocked by Session Cap (6), but proceeds immediately
        manager.setCachedAdForTest(FakeInterstitialAd(), loadedAtMs = elapsed)
        var capProceeded = 0
        assertFalse(
            manager.tryShowInterstitial(activity, sevenTriggers[6]) {
                capProceeded++
            },
        )
        assertEquals(1, capProceeded)
        assertEquals(6, manager.sessionShownCount)

        // After >= 30 min background idle + 30s session warm-up, session resets and 7th trigger shows cleanly
        manager.onAppBackgrounded(nowElapsedMs = elapsed, nowEpochMs = epoch)
        elapsed += 30L * 60L * 1000L
        epoch += 30L * 60L * 1000L
        manager.onAppForegrounded(nowElapsedMs = elapsed, nowEpochMs = epoch)
        elapsed += 30_000L
        epoch += 30_000L

        manager.setCachedAdForTest(FakeInterstitialAd(), loadedAtMs = elapsed)
        var trigger7Proceeded = 0
        assertTrue(
            manager.tryShowInterstitial(activity, sevenTriggers[6]) {
                trigger7Proceeded++
            },
        )
        assertEquals(1, trigger7Proceeded)
        shownTriggers += sevenTriggers[6]
        assertEquals(sevenTriggers, shownTriggers)

        // Anti-regression: Back navigation & legacy detail-view-count hooks MUST NOT exist on InterstitialAdManager
        val methodNames = InterstitialAdManager::class.java.declaredMethods.map { it.name }.toSet()
        assertFalse("Legacy onNaturalExit Back trigger must remain deleted", "onNaturalExit" in methodNames)
        assertFalse("Legacy onDetailImageViewed counter must remain deleted", "onDetailImageViewed" in methodNames)
        val fieldNames = InterstitialAdManager::class.java.declaredFields.map { it.name }.toSet()
        assertFalse("Legacy detailViewCount counter must remain deleted", "detailViewCount" in fieldNames)
    }
}
