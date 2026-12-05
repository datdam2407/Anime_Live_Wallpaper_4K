package com.example.ads

import android.app.ActivityManager
import android.content.Context
import com.google.android.gms.ads.AdListener
import com.google.android.gms.ads.AdLoader
import com.google.android.gms.ads.AdRequest
import com.google.android.gms.ads.LoadAdError
import com.google.android.gms.ads.VideoOptions
import com.google.android.gms.ads.nativead.NativeAd
import com.google.android.gms.ads.nativead.NativeAdOptions
import com.kuroanimelivewallpapers.app.BuildConfig

/**
 * Pure, framework-agnostic FIFO buffer/queue engine for preloaded ads.
 * - Maintains up to [bufferSize] (default 3) preloaded ads in memory.
 * - [popAd] removes and returns a preloaded ad synchronously (0ms delay) and immediately
 *   triggers background refill loads to restore the buffer.
 * - [requestAd] pops synchronously if available or queues a cancellable waiter for the next load.
 * - Expired ads (> [maxAgeMs]), orphaned loads, and cleared buffer entries always invoke [onDestroy].
 */
class NativeAdBuffer<T>(
    val bufferSize: Int = AdMobConstants.NATIVE_AD_BUFFER_SIZE,
    private val maxAgeMs: Long = AdMobConstants.NATIVE_AD_MAX_AGE_MS,
    private val clockMillis: () -> Long = { System.currentTimeMillis() },
    private val canRequestAds: () -> Boolean = { true },
    private val onDestroy: (T) -> Unit,
    private val startLoad: (onLoaded: (T) -> Unit, onFailed: () -> Unit) -> Unit,
) {
    private data class BufferedItem<T>(
        val ad: T,
        val loadedAtMs: Long,
    )

    private class PendingWaiter<T>(
        val onLoaded: (T) -> Unit,
        val onFailed: () -> Unit,
        var canceled: Boolean = false,
    )

    private val lock = Any()
    private val queue = ArrayDeque<BufferedItem<T>>()
    private val waiters = ArrayDeque<PendingWaiter<T>>()
    private var inFlightCount: Int = 0
    private var isCleared: Boolean = false

    val bufferedCount: Int
        get() {
            val expired: List<T>
            val size = synchronized(lock) {
                expired = pruneExpiredLocked()
                queue.size
            }
            if (expired.isNotEmpty()) {
                expired.forEach(onDestroy)
            }
            return size
        }

    val activeInFlightCount: Int
        get() = synchronized(lock) { inFlightCount }

    /**
     * Triggers background loads until buffered + in-flight count reaches [bufferSize].
     */
    fun preloadBuffer() {
        if (!canRequestAds()) return
        synchronized(lock) {
            isCleared = false
        }
        ensureBufferFilled()
    }

    /**
     * Synchronously pulls a preloaded ad from the queue if available, and immediately
     * refills the queue in the background. Returns null if the buffer is empty or consent is denied.
     */
    fun popAd(): T? {
        if (!canRequestAds()) return null
        val popped: T?
        val expired: List<T>
        synchronized(lock) {
            isCleared = false
            expired = pruneExpiredLocked()
            popped = queue.removeFirstOrNull()?.ad
        }
        if (expired.isNotEmpty()) {
            expired.forEach(onDestroy)
        }
        ensureBufferFilled()
        return popped
    }

    /**
     * Requests an ad: delivers synchronously from the buffer if non-empty, otherwise queues
     * a waiter for the next background load. Returns a cancellation callback to invoke when
     * the caller leaves composition before delivery.
     */
    fun requestAd(
        onLoaded: (T) -> Unit,
        onFailed: () -> Unit,
    ): () -> Unit {
        if (!canRequestAds()) {
            onFailed()
            return {}
        }
        val immediate = popAd()
        if (immediate != null) {
            onLoaded(immediate)
            return {}
        }

        val waiter = PendingWaiter(onLoaded = onLoaded, onFailed = onFailed)
        synchronized(lock) {
            isCleared = false
            waiters.addLast(waiter)
        }
        ensureBufferFilled()
        return {
            synchronized(lock) {
                waiter.canceled = true
                waiters.remove(waiter)
            }
        }
    }

    /**
     * Destroys all buffered ads and cancels all pending UI waiters.
     */
    fun clear() {
        val toDestroy = mutableListOf<T>()
        synchronized(lock) {
            isCleared = true
            while (queue.isNotEmpty()) {
                toDestroy += queue.removeFirst().ad
            }
            while (waiters.isNotEmpty()) {
                waiters.removeFirst().canceled = true
            }
        }
        toDestroy.forEach(onDestroy)
    }

    private fun ensureBufferFilled() {
        if (!canRequestAds()) return
        var expired: List<T> = emptyList()
        val needed = synchronized(lock) {
            if (isCleared || !canRequestAds()) return
            expired = pruneExpiredLocked()
            val desired = maxOf(bufferSize, waiters.size.coerceAtMost(bufferSize))
            (desired - (queue.size + inFlightCount)).coerceAtLeast(0)
        }
        if (expired.isNotEmpty()) {
            expired.forEach(onDestroy)
        }
        repeat(needed) {
            launchSingleLoad()
        }
    }

    private fun launchSingleLoad() {
        synchronized(lock) {
            if (isCleared || !canRequestAds()) return
            inFlightCount += 1
        }
        startLoad(
            { loadedAd -> handleLoadSuccess(loadedAd) },
            { handleLoadFailure() },
        )
    }

    private fun handleLoadSuccess(loadedAd: T) {
        var deliverTo: PendingWaiter<T>? = null
        var shouldDestroyExcess = false
        var expired: List<T> = emptyList()

        synchronized(lock) {
            inFlightCount = (inFlightCount - 1).coerceAtLeast(0)
            if (isCleared || !canRequestAds()) {
                shouldDestroyExcess = true
            } else {
                while (waiters.isNotEmpty()) {
                    val candidate = waiters.removeFirst()
                    if (!candidate.canceled) {
                        deliverTo = candidate
                        break
                    }
                }
                if (deliverTo == null) {
                    expired = pruneExpiredLocked()
                    if (queue.size < bufferSize) {
                        queue.addLast(BufferedItem(ad = loadedAd, loadedAtMs = clockMillis()))
                    } else {
                        shouldDestroyExcess = true
                    }
                }
            }
        }

        if (expired.isNotEmpty()) {
            expired.forEach(onDestroy)
        }

        when {
            shouldDestroyExcess -> onDestroy(loadedAd)
            deliverTo != null -> {
                deliverTo?.onLoaded?.invoke(loadedAd)
                ensureBufferFilled()
            }
            else -> ensureBufferFilled()
        }
    }

    private fun handleLoadFailure() {
        val failedWaiters = mutableListOf<PendingWaiter<T>>()
        synchronized(lock) {
            inFlightCount = (inFlightCount - 1).coerceAtLeast(0)
            if (waiters.isNotEmpty() && queue.isEmpty() && inFlightCount == 0) {
                while (waiters.isNotEmpty()) {
                    val candidate = waiters.removeFirst()
                    if (!candidate.canceled) {
                        failedWaiters += candidate
                    }
                }
            }
        }
        failedWaiters.forEach { it.onFailed() }
    }

    private fun pruneExpiredLocked(): List<T> {
        val now = clockMillis()
        var expired: MutableList<T>? = null
        while (queue.isNotEmpty()) {
            val head = queue.first()
            if (now - head.loadedAtMs >= maxAgeMs) {
                queue.removeFirst()
                if (expired == null) {
                    expired = mutableListOf()
                }
                expired += head.ad
            } else {
                break
            }
        }
        return expired ?: emptyList()
    }
}

/**
 * Thread-safe LRU slot cache for [NativeAd] instances with:
 * - Active view owner-token exclusivity so two simultaneously mounted [NativeAdView]s never bind
 *   the same [NativeAd] instance (preventing blank/stolen MediaView surfaces across NavBackStack entries)
 * - Automatic pruning of expired (> [maxAgeMs]) unbound entries on read/write
 * - Lock-free `onDestroy` invocation outside synchronized sections
 */
class NativeAdSlotCache<T : Any>(
    private val maxEntries: Int = NativeAdManager.MAX_CACHED_SLOTS,
    private val maxAgeMs: Long = AdMobConstants.NATIVE_AD_MAX_AGE_MS,
    private val clockMillis: () -> Long = { System.currentTimeMillis() },
    private val onDestroy: (T) -> Unit,
) {
    private data class SlotEntry<T : Any>(
        val ad: T,
        val cachedAtMs: Long,
        var boundOwnerToken: Any? = null,
    )

    private val lock = Any()
    private val map = LinkedHashMap<String, SlotEntry<T>>(16, 0.75f, true)

    val size: Int
        get() = synchronized(lock) { map.size }

    fun get(slotKey: String, ownerToken: Any? = null): T? {
        if (slotKey.isBlank()) return null
        val now = clockMillis()
        var toDestroy: MutableList<T>? = null
        val result: T? = synchronized(lock) {
            val entry = map[slotKey] ?: return@synchronized null
            val isExpired = now - entry.cachedAtMs >= maxAgeMs
            if (isExpired) {
                if (entry.boundOwnerToken == null || entry.boundOwnerToken === ownerToken) {
                    map.remove(slotKey)
                    toDestroy = mutableListOf(entry.ad)
                }
                return@synchronized null
            }
            if (entry.boundOwnerToken != null && entry.boundOwnerToken !== ownerToken) {
                // Already bound to another live view — caller must request a distinct NativeAd
                return@synchronized null
            }
            if (ownerToken != null) {
                entry.boundOwnerToken = ownerToken
            }
            entry.ad
        }
        toDestroy?.forEach(onDestroy)
        return result
    }

    fun put(slotKey: String, ad: T, ownerToken: Any? = null) {
        if (slotKey.isBlank()) return
        val now = clockMillis()
        val toDestroy = mutableListOf<T>()
        synchronized(lock) {
            val iter = map.entries.iterator()
            while (iter.hasNext()) {
                val entry = iter.next().value
                if (entry.boundOwnerToken == null && now - entry.cachedAtMs >= maxAgeMs) {
                    if (entry.ad !== ad) {
                        toDestroy += entry.ad
                    }
                    iter.remove()
                }
            }
            val previous = map.put(
                slotKey,
                SlotEntry(ad = ad, cachedAtMs = now, boundOwnerToken = ownerToken),
            )
            if (previous != null && previous.ad !== ad) {
                toDestroy += previous.ad
            }
            pruneIfOverCapacityLocked(toDestroy, protectedAd = ad)
        }
        toDestroy.forEach(onDestroy)
    }

    fun releaseOwner(slotKey: String, ownerToken: Any) {
        if (slotKey.isBlank()) return
        val now = clockMillis()
        val toDestroy = mutableListOf<T>()
        synchronized(lock) {
            val entry = map[slotKey] ?: return@synchronized
            if (entry.boundOwnerToken === ownerToken) {
                entry.boundOwnerToken = null
                if (now - entry.cachedAtMs >= maxAgeMs) {
                    map.remove(slotKey)
                    toDestroy += entry.ad
                }
            }
            pruneIfOverCapacityLocked(toDestroy)
        }
        toDestroy.forEach(onDestroy)
    }

    private fun pruneIfOverCapacityLocked(
        toDestroy: MutableList<T>,
        protectedAd: T? = null,
    ) {
        if (map.size <= maxEntries) return
        val iter = map.entries.iterator()
        while (map.size > maxEntries && iter.hasNext()) {
            val entry = iter.next().value
            if (entry.boundOwnerToken == null) {
                iter.remove()
                if (entry.ad !== protectedAd && toDestroy.none { it === entry.ad }) {
                    toDestroy += entry.ad
                }
            }
        }
    }

    fun clear() {
        val toDestroy: List<T> = synchronized(lock) {
            val list = ArrayList<T>(map.size)
            map.values.forEach { list += it.ad }
            map.clear()
            list
        }
        toDestroy.forEach(onDestroy)
    }
}

/**
 * Application-scoped Native Ad Manager maintaining a 1-2 [NativeAd] preload queue/buffer
 * for smooth display in grids & pagers while keeping AdMob Show Rate healthy.
 */
class NativeAdManager(
    appContext: Context,
    val adUnitId: String = BuildConfig.ADMOB_NATIVE_AD_UNIT_ID,
    val bufferSize: Int = AdMobConstants.NATIVE_AD_BUFFER_SIZE,
    private val canRequestAds: () -> Boolean = { true },
    private val adConfigProvider: () -> RemoteAdConfig = { RemoteAdConfig.DEFAULT },
) {
    companion object {
        internal const val MAX_CACHED_SLOTS = 5
        internal const val MAX_CACHED_SLOTS_LOW_RAM = 3

        internal fun resolveMaxCachedSlots(isLowRamDevice: Boolean): Int {
            return if (isLowRamDevice) MAX_CACHED_SLOTS_LOW_RAM else MAX_CACHED_SLOTS
        }
    }

    private val context = appContext.applicationContext
    private val isNativeAllowed: () -> Boolean = {
        canRequestAds() && adConfigProvider().isNativeActive
    }
    internal val maxCachedSlots: Int = resolveMaxCachedSlots(
        isLowRamDevice = runCatching {
            (context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager)?.isLowRamDevice == true
        }.getOrDefault(false),
    )

    private val slotCache = NativeAdSlotCache<NativeAd>(
        maxEntries = maxCachedSlots,
        maxAgeMs = AdMobConstants.NATIVE_AD_MAX_AGE_MS,
        onDestroy = { ad -> ad.destroy() },
    )

    private val buffer = NativeAdBuffer<NativeAd>(
        bufferSize = bufferSize.coerceIn(1, 2),
        canRequestAds = isNativeAllowed,
        onDestroy = { ad -> ad.destroy() },
        startLoad = { onLoaded, onFailed -> loadNativeAd(onLoaded, onFailed) },
    )

    val bufferedCount: Int
        get() = buffer.bufferedCount

    fun preloadBuffer() {
        if (!adConfigProvider().isNativeActive) {
            clearCachedAds()
            return
        }
        if (!canRequestAds()) return
        buffer.preloadBuffer()
    }

    fun popAd(): NativeAd? {
        if (!isNativeAllowed()) return null
        return buffer.popAd()
    }

    fun getCachedSlotAd(slotKey: String, ownerToken: Any? = null): NativeAd? {
        if (!isNativeAllowed()) return null
        return slotCache.get(slotKey = slotKey, ownerToken = ownerToken)
    }

    fun putCachedSlotAd(slotKey: String, ad: NativeAd, ownerToken: Any? = null) {
        if (!isNativeAllowed()) {
            ad.destroy()
            return
        }
        slotCache.put(slotKey = slotKey, ad = ad, ownerToken = ownerToken)
    }

    fun releaseSlotOwner(slotKey: String, ownerToken: Any) {
        slotCache.releaseOwner(slotKey = slotKey, ownerToken = ownerToken)
    }

    fun requestAd(
        onLoaded: (NativeAd) -> Unit,
        onFailed: () -> Unit,
    ): () -> Unit {
        if (!adConfigProvider().isNativeActive) {
            clearCachedAds()
            onFailed()
            return {}
        }
        if (!canRequestAds()) {
            onFailed()
            return {}
        }
        return buffer.requestAd(onLoaded = onLoaded, onFailed = onFailed)
    }

    /**
     * Destroys all buffered and slot-cached [NativeAd] instances and cancels pending waiters.
     */
    fun clearCachedAds() {
        slotCache.clear()
        buffer.clear()
    }

    fun clearBuffer() {
        clearCachedAds()
    }

    private fun loadNativeAd(
        onLoaded: (NativeAd) -> Unit,
        onFailed: () -> Unit,
    ) {
        if (!isNativeAllowed()) {
            onFailed()
            return
        }
        val videoOptions = VideoOptions.Builder()
            .setStartMuted(true)
            .build()
        val adOptions = NativeAdOptions.Builder()
            .setAdChoicesPlacement(NativeAdOptions.ADCHOICES_TOP_RIGHT)
            .setVideoOptions(videoOptions)
            .build()

        runCatching {
            val loader = AdLoader.Builder(context, adUnitId)
                .forNativeAd { nativeAd ->
                    if (!isNativeAllowed()) {
                        nativeAd.destroy()
                        onFailed()
                    } else {
                        onLoaded(nativeAd)
                    }
                }
                .withAdListener(
                    object : AdListener() {
                        override fun onAdFailedToLoad(error: LoadAdError) {
                            onFailed()
                        }
                    },
                )
                .withNativeAdOptions(adOptions)
                .build()

            loader.loadAd(AdRequest.Builder().build())
        }.onFailure {
            onFailed()
        }
    }
}
