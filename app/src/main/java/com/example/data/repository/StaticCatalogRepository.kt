package com.example.data.repository

import android.graphics.Color
import android.util.Log
import com.kuroanimelivewallpapers.app.BuildConfig
import com.example.data.local.FileWallpaperLocalCache
import com.example.data.local.InMemoryWallpaperLocalCache
import com.example.data.local.WallpaperLocalCache
import com.example.data.remote.LiveCatalogApi
import com.example.data.remote.NetworkModule
import com.example.data.remote.StaticCatalogItemDto
import com.example.data.remote.StaticCatalogResponse
import com.example.data.remote.StaticPopularSeriesDto
import com.example.domain.model.AppWallpaper
import com.example.domain.model.DynamicCategoryItem
import com.example.domain.model.HomeTab
import com.example.domain.model.IndexedTitleItem
import com.example.domain.model.LiveSearchSuggestion
import com.example.domain.model.PopularSeriesItem
import com.example.domain.model.PopularTagItem
import com.example.domain.model.ResolutionTier
import com.example.domain.model.SearchSuggestionType
import com.example.domain.model.SeriesCollectionItem
import com.example.domain.model.SeriesDetailState
import com.example.domain.model.StaticCatalogFacets
import com.example.domain.model.TitleIndexEntry
import com.example.domain.model.WallpaperFilter
import com.example.domain.model.buildTitleIndexSnapshot
import com.example.domain.model.currentLocalEpochDay
import com.example.domain.model.filterIndexedTitlesInMemory
import com.example.domain.model.findExactAnimeSynonymAliases
import com.example.domain.model.findLooseAnimeSynonymAliases
import com.example.domain.model.queryFastTitleSuggestions
import com.example.domain.model.sanitizeWallpaperDisplayTitle
import com.example.domain.model.toSearchKey
import com.squareup.moshi.Moshi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.CacheControl
import okhttp3.OkHttpClient
import okhttp3.Request
import okio.BufferedSource
import okio.buffer
import okio.source
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs
import kotlin.random.Random

data class StaticCatalogPageResult(
    val items: List<AppWallpaper>,
    val totalCount: Int,
    val pageCount: Int,
    val isFromCache: Boolean,
    val isBeyondCatalog: Boolean = false,
)

/**
 * Bitmask mapping `dominantColor` (#RRGGBB) + `tone` ("dark"/"light") into 10 Trending Color
 * buckets in O(1) using HSV conversion (no Regex, safe on both Android runtime and JVM tests).
 */
internal object ColorBucketMask {
    const val BLACK = 1 shl 0
    const val WHITE = 1 shl 1
    const val MONOCHROME = 1 shl 2
    const val RED = 1 shl 3
    const val ORANGE = 1 shl 4
    const val YELLOW = 1 shl 5
    const val GREEN = 1 shl 6
    const val BLUE = 1 shl 7
    const val PURPLE = 1 shl 8
    const val PINK = 1 shl 9

    fun fromHexAndTone(hex: String?, tone: String?): Int {
        var mask = 0
        when (tone?.trim()?.lowercase()) {
            "dark" -> mask = mask or BLACK
            "light" -> mask = mask or WHITE
        }
        val cleanHex = hex?.trim()?.takeIf { it.isNotEmpty() } ?: return mask
        val argb = parseHexToArgb(cleanHex) ?: return mask
        val hsv = FloatArray(3)
        try {
            Color.colorToHSV(argb, hsv)
        } catch (_: Throwable) {
            rgbToHsvFallback(argb, hsv)
        }
        val h = hsv[0] // 0..360
        val s = hsv[1] // 0..1
        val v = hsv[2] // 0..1

        if (v <= 0.22f) mask = mask or BLACK
        if (v >= 0.82f && s <= 0.18f) mask = mask or WHITE
        if (s <= 0.14f) mask = mask or MONOCHROME
        if (s > 0.14f && v > 0.15f) {
            mask = mask or when {
                h < 15f || h >= 345f -> RED
                h < 42f -> ORANGE
                h < 70f -> YELLOW
                h < 165f -> GREEN
                h < 255f -> BLUE
                h < 300f -> PURPLE
                else -> PINK
            }
        }
        return mask
    }

    fun maskForColorQuery(rawQuery: String): Int {
        return when (rawQuery.trim().removePrefix("#").trim().lowercase()) {
            "black", "dark", "amoled" -> BLACK
            "white", "light" -> WHITE
            "black and white", "monochrome", "gray", "grey" -> MONOCHROME
            "red", "crimson" -> RED
            "orange", "amber" -> ORANGE
            "yellow", "gold" -> YELLOW
            "green", "emerald", "teal" -> GREEN
            "blue", "cyan", "sky" -> BLUE
            "purple", "violet", "indigo" -> PURPLE
            "pink", "magenta", "rose" -> PINK
            else -> 0
        }
    }

    private fun parseHexToArgb(raw: String): Int? {
        val hex = raw.removePrefix("#").trim()
        val parsed = hex.toLongOrNull(16) ?: return null
        return when (hex.length) {
            6 -> (0xFF000000L or parsed).toInt()
            8 -> parsed.toInt()
            else -> null
        }
    }

    private fun rgbToHsvFallback(argb: Int, outHsv: FloatArray) {
        val r = ((argb shr 16) and 0xFF) / 255f
        val g = ((argb shr 8) and 0xFF) / 255f
        val b = (argb and 0xFF) / 255f
        val max = maxOf(r, g, b)
        val min = minOf(r, g, b)
        val delta = max - min

        val hue = when {
            delta <= 0f -> 0f
            max == r -> 60f * (((g - b) / delta) % 6f)
            max == g -> 60f * (((b - r) / delta) + 2f)
            else -> 60f * (((r - g) / delta) + 4f)
        }.let { if (it < 0f) it + 360f else it }

        val saturation = if (max <= 0f) 0f else (delta / max)
        outHsv[0] = if (abs(hue - 360f) < 1e-4f) 0f else hue
        outHsv[1] = saturation.coerceIn(0f, 1f)
        outHsv[2] = max.coerceIn(0f, 1f)
    }
}

private data class ParsedCatalogPayload(
    val items: List<AppWallpaper>,
    val popularSeries: List<StaticPopularSeriesDto>,
    val popularTags: List<String>,
)

/**
 * Manages the 100% offline-first static wallpaper catalog (6,167+ items, ~3–4 MB JSON) using
 * jsDelivr CDN + GitHub Raw fallback with File-based Stale-While-Revalidate caching:
 * - **Primary CDN:** `https://cdn.jsdelivr.net/gh/datdam2407/kuro-wallpaper-data@main/static_wallpapers_v1.json`
 * - **Fallback URL:** `https://raw.githubusercontent.com/datdam2407/kuro-wallpaper-data/main/static_wallpapers_v1.json`
 * - **Stale-While-Revalidate Local Cache:** Persists the raw JSON file in [WallpaperLocalCache]
 *   ([FileWallpaperLocalCache] on disk in production to avoid Preferences DataStore RAM spikes).
 */
class StaticCatalogRepository(
    private val localCache: WallpaperLocalCache = InMemoryWallpaperLocalCache(),
    private val okHttpClient: OkHttpClient = defaultFastCatalogClient(),
    private val api: LiveCatalogApi? = null,
    private val clock: () -> Long = { System.currentTimeMillis() },
) {
    /**
     * Backward-compatible constructor accepting a [LiveCatalogApi] and/or legacy [File] cache.
     */
    constructor(
        api: LiveCatalogApi,
        catalogCacheFile: File? = null,
        clock: () -> Long = { System.currentTimeMillis() },
    ) : this(
        localCache = if (catalogCacheFile != null) {
            FileWallpaperLocalCache(catalogCacheFile, clock)
        } else {
            InMemoryWallpaperLocalCache(clock = clock)
        },
        api = api,
        clock = clock,
    )

    companion object {
        private const val TAG = "StaticCatalogRepo"
        const val CDN_URL =
            "https://cdn.jsdelivr.net/gh/datdam2407/kuro-wallpaper-data@main/static_wallpapers_v1.json"
        const val FALLBACK_URL =
            "https://raw.githubusercontent.com/datdam2407/kuro-wallpaper-data/main/static_wallpapers_v1.json"
        const val DEFAULT_PAGE_SIZE = 60
        const val DEFAULT_DISK_CACHE_FILE_NAME = "static_catalog_cache_v1.json"
        const val CATALOG_FRESH_TTL_MS = 6L * 60L * 60L * 1000L // 6 hours
        const val REFRESH_COOLDOWN_MS = 60_000L // 60 seconds
        const val FAST_FAILOVER_TIMEOUT_SECONDS = 5L
        const val RICH_SERIES_MIN_COUNT = 11
        const val MIN_SERIES_COUNT_FOR_DIRECTORY = 6
        const val OTHER_SERIES_KEY = "__other_series__"

        private val SEARCH_SPLIT_REGEX = Regex("[^a-z0-9]+")
        internal val TAG_STOPWORDS = setOf(
            "from", "the", "of", "and", "in", "her", "all", "to", "for", "with",
        )

        private val moshi: Moshi by lazy {
            // All StaticCatalog DTOs use @JsonClass(generateAdapter = true) with Moshi KSP codegen
            // so parsing 6,167+ items runs with zero kotlin-reflect overhead.
            Moshi.Builder().build()
        }

        private val responseAdapter by lazy {
            moshi.adapter(StaticCatalogResponse::class.java)
        }

        fun defaultFastCatalogClient(): OkHttpClient {
            return OkHttpClient.Builder()
                .dns(NetworkModule.Ipv4PreferredDns)
                .connectionSpecs(NetworkModule.tlsConnectionSpecs)
                .connectTimeout(5L, TimeUnit.SECONDS)
                .readTimeout(15L, TimeUnit.SECONDS)
                .writeTimeout(10L, TimeUnit.SECONDS)
                .followRedirects(true)
                .followSslRedirects(true)
                .retryOnConnectionFailure(true)
                .build()
        }
    }

    private val fetchMutex = Mutex()
    private val hydrationMutex = Mutex()
    private val backgroundRevalidateInFlight = AtomicBoolean(false)
    private val postProcessScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @Volatile
    private var isDiskHydrated: Boolean = false

    @Volatile
    private var postProcessJob: Job? = null

    @Volatile
    private var memoryItems: List<AppWallpaper> = emptyList()

    @Volatile
    private var cachedTitleIndex: List<TitleIndexEntry> = emptyList()

    @Volatile
    private var cachedIndexedTitleItems: List<IndexedTitleItem<AppWallpaper>> = emptyList()

    @Volatile
    private var dailyInterleavedItems: List<AppWallpaper> = emptyList()

    @Volatile
    private var aiArtItems: List<AppWallpaper> = emptyList()

    @Volatile
    private var ratingItems: List<AppWallpaper> = emptyList()

    @Volatile
    private var lastPopularSeriesDtos: List<StaticPopularSeriesDto> = emptyList()

    @Volatile
    private var lastPopularTagsRaw: List<String> = emptyList()

    @Volatile
    private var lastInterleaveSeed: Long = Long.MIN_VALUE

    @Volatile
    private var lastFetchedAtMs: Long = Long.MIN_VALUE

    @Volatile
    private var diskLastModifiedAtMs: Long = Long.MIN_VALUE

    @Volatile
    private var refreshShuffleCounter: Int = 0

    private val _catalogUpdates = MutableStateFlow<List<AppWallpaper>>(emptyList())

    /**
     * Emits the latest parsed static catalog whenever local cache hydrates or background
     * Stale-While-Revalidate fetches fresher data from jsDelivr CDN / GitHub Raw.
     */
    val catalogUpdates: StateFlow<List<AppWallpaper>> = _catalogUpdates.asStateFlow()

    private val _catalogFacets = MutableStateFlow(StaticCatalogFacets())
    val catalogFacets: StateFlow<StaticCatalogFacets> = _catalogFacets.asStateFlow()

    val hasCatalogInMemory: Boolean
        get() = memoryItems.isNotEmpty()

    /**
     * Stale-While-Revalidate startup entry point:
     * 1. Immediately hydrates the locally cached JSON into RAM (serialized via [hydrationMutex])
     *    and emits Page 1 data on [catalogUpdates].
     * 2. Skips cold-start network revalidation whenever the local cache is still fresh (< 6h TTL);
     *    otherwise launches [ensureCatalogLoaded] asynchronously on [Dispatchers.IO].
     */
    fun prefetchCatalog(scope: CoroutineScope) {
        scope.launch(Dispatchers.IO) {
            val hydrated = hydrateFromDiskIfNeeded()
            if (hydrated && isCacheFresh()) return@launch
            if (backgroundRevalidateInFlight.compareAndSet(false, true)) {
                try {
                    ensureCatalogLoaded(forceNetwork = true, silentRevalidate = true)
                } finally {
                    backgroundRevalidateInFlight.set(false)
                }
            }
        }
    }

    /**
     * Fetches the raw `static_wallpapers_v1.json` payload on [Dispatchers.IO] using OkHttp:
     * - Tries **jsDelivr CDN** first (5s connect / 15s read timeout for ~3–4 MB JSON).
     * - Falls back to **GitHub Raw** (`?t=<epochMs>` appended when [forceRefresh] is true).
     * - Validates the JSON parses to at least 1 valid wallpaper before persisting to [localCache].
     */
    suspend fun fetchWallpapersJson(forceRefresh: Boolean = false): String = withContext(Dispatchers.IO) {
        val rawJson = if (api != null) {
            val response = fetchViaRetrofitCdnThenRaw()
                ?: throw IOException("Unable to fetch static catalog from jsDelivr CDN or GitHub Raw.")
            responseAdapter.toJson(response)
        } else {
            try {
                executeRequest(url = CDN_URL, forceNetwork = forceRefresh)
            } catch (cdnErr: CancellationException) {
                throw cdnErr
            } catch (cdnErr: Exception) {
                runCatching {
                    Log.w(TAG, "jsDelivr CDN fetch failed (${cdnErr.message}), failing over to GitHub Raw")
                }
                val fallback = if (forceRefresh) "FALLBACKURL?t={clock()}" else FALLBACK_URL
                executeRequest(url = fallback, forceNetwork = forceRefresh)
            }
        }

        val payload = parseValidatedResponse(rawJson)
        if (payload == null || payload.items.isEmpty()) {
            throw IOException("Fetched static wallpaper JSON contained 0 valid wallpaper items.")
        }

        localCache.saveJson(rawJson)
        val now = clock()
        lastFetchedAtMs = now
        diskLastModifiedAtMs = now
        publishCatalog(
            parsed = payload.items,
            responsePopularSeries = payload.popularSeries,
            responsePopularTags = payload.popularTags,
        )
        rawJson
    }

    private fun executeRequest(url: String, forceNetwork: Boolean): String {
        val requestBuilder = Request.Builder()
            .url(url)
            .header("Accept", "application/json, text/plain, */*")
            .header("User-Agent", NetworkModule.MEDIA_USER_AGENT)
        if (forceNetwork) {
            requestBuilder.cacheControl(CacheControl.FORCE_NETWORK)
        }
        okHttpClient.newCall(requestBuilder.build()).execute().use { response ->
            if (!response.isSuccessful) {
                throw IOException("HTTP Error: ${response.code}")
            }
            val bodyString = response.body?.string()?.takeIf { it.isNotBlank() }
                ?: throw IOException("Empty response body")
            if (!bodyString.trimStart().startsWith("{")) {
                throw IOException("Response body is not valid JSON")
            }
            return bodyString
        }
    }

    /**
     * Loads previously persisted `static_wallpapers_v1.json` from [localCache] into RAM on [Dispatchers.IO].
     * Uses [hydrationMutex] so concurrent cold-start callers (e.g. [prefetchCatalog] and
     * `MainViewModel.loadFeed()`) await the single in-flight disk read instead of returning empty
     * and flashing a Shimmer loading state.
     */
    suspend fun hydrateFromDiskIfNeeded(): Boolean = withContext(Dispatchers.IO) {
        if (memoryItems.isNotEmpty()) return@withContext true
        if (isDiskHydrated) return@withContext memoryItems.isNotEmpty()

        hydrationMutex.withLock {
            if (memoryItems.isNotEmpty()) return@withLock true
            if (isDiskHydrated) return@withLock false

            val payload = runCatching {
                parseFromLocalCache()
            }.getOrElse { err ->
                runCatching { Log.w(TAG, "Failed to hydrate static catalog local cache: ${err.message}") }
                null
            }

            isDiskHydrated = true
            if (payload == null || payload.items.isEmpty()) return@withLock false
            if (memoryItems.isEmpty()) {
                diskLastModifiedAtMs = localCache.getLastUpdatedAtMs()
                publishCatalog(
                    parsed = payload.items,
                    responsePopularSeries = payload.popularSeries,
                    responsePopularTags = payload.popularTags,
                )
            }
            true
        }
    }

    private suspend fun parseFromLocalCache(): ParsedCatalogPayload? {
        val bufferedSource = localCache.openBufferedSource()
        if (bufferedSource != null) {
            return bufferedSource.use { source ->
                parseValidatedResponse(source)
            }
        }
        val rawJson = localCache.getJson() ?: return null
        return parseValidatedResponse(rawJson)
    }

    fun isCacheFresh(nowMillis: Long = clock()): Boolean {
        if (memoryItems.isEmpty()) return false
        val effectiveTimestamp = maxOf(lastFetchedAtMs, diskLastModifiedAtMs)
        if (effectiveTimestamp == Long.MIN_VALUE) return false
        val age = nowMillis - effectiveTimestamp
        return age in 0L until CATALOG_FRESH_TTL_MS
    }

    /**
     * Instant local-only snapshot (RAM -> File cache on Dispatchers.IO, 0 network calls) for Home Screen.
     */
    suspend fun getCachedPageSnapshot(
        filter: WallpaperFilter,
        page: Int = 1,
        pageSize: Int = DEFAULT_PAGE_SIZE,
    ): StaticCatalogPageResult = withContext(Dispatchers.IO) {
        if (memoryItems.isEmpty()) {
            hydrateFromDiskIfNeeded()
        }
        slicePage(
            sourceItems = dailyInterleavedItems.ifEmpty { memoryItems },
            filter = filter,
            page = page,
            pageSize = pageSize,
            isFromCache = true,
        )
    }

    /**
     * Instant local-only filtered snapshot (0 network calls) supporting Home, Category, Tag,
     * Free-text Search, and Color Search.
     */
    suspend fun getCachedFilteredPageSnapshot(
        query: String = "",
        categoryFilter: String? = null,
        tagFilter: String? = null,
        isColorSearch: Boolean = false,
        filter: WallpaperFilter = WallpaperFilter(),
        page: Int = 1,
        pageSize: Int = DEFAULT_PAGE_SIZE,
    ): StaticCatalogPageResult = withContext(Dispatchers.IO) {
        if (memoryItems.isEmpty()) {
            hydrateFromDiskIfNeeded()
        }
        val matched = resolveFilteredPool(
            query = query,
            categoryFilter = categoryFilter,
            tagFilter = tagFilter,
            isColorSearch = isColorSearch,
            filter = filter,
        )
        slicePreFilteredPage(
            filtered = matched,
            page = page,
            pageSize = pageSize,
            isFromCache = true,
        )
    }

    /**
     * Unified paginated fetch for 100% of static flows (Home, Category, Tag, Search, Color Search).
     * Automatically loads/refreshes the JSON catalog when needed and slices the requested page.
     */
    suspend fun getFilteredPage(
        query: String = "",
        categoryFilter: String? = null,
        tagFilter: String? = null,
        isColorSearch: Boolean = false,
        filter: WallpaperFilter = WallpaperFilter(),
        page: Int = 1,
        forceRefresh: Boolean = false,
        pageSize: Int = DEFAULT_PAGE_SIZE,
    ): StaticCatalogPageResult = withContext(Dispatchers.IO) {
        if (memoryItems.isEmpty()) {
            hydrateFromDiskIfNeeded()
        }

        val now = clock()
        var servedFromCache = true

        if (forceRefresh && page == 1) {
            if (memoryItems.isNotEmpty()) {
                // Instant RAM reshuffle on Pull-to-Refresh without 60s cooldown or blocking network call
                reshuffleForPullToRefresh()
                servedFromCache = true
            } else {
                val shuffleSeed = ++refreshShuffleCounter * 7919L + now
                val refreshed = ensureCatalogLoaded(forceNetwork = true, shuffleSeed = shuffleSeed)
                servedFromCache = !refreshed
            }
        } else if (memoryItems.isEmpty() || !isCacheFresh(now)) {
            val fetched = ensureCatalogLoaded(forceNetwork = memoryItems.isEmpty())
            servedFromCache = !fetched
        }

        val matched = resolveFilteredPool(
            query = query,
            categoryFilter = categoryFilter,
            tagFilter = tagFilter,
            isColorSearch = isColorSearch,
            filter = filter,
        )
        slicePreFilteredPage(
            filtered = matched,
            page = page,
            pageSize = pageSize,
            isFromCache = servedFromCache,
        )
    }

    /**
     * Loads a page of the Home Screen static catalog from RAM/FileCache or jsDelivr CDN
     * (with GitHub Raw failover).
     */
    suspend fun getHomePage(
        filter: WallpaperFilter,
        page: Int = 1,
        forceRefresh: Boolean = false,
        pageSize: Int = DEFAULT_PAGE_SIZE,
    ): StaticCatalogPageResult = getFilteredPage(
        query = "",
        categoryFilter = null,
        tagFilter = null,
        isColorSearch = false,
        filter = filter,
        page = page,
        forceRefresh = forceRefresh,
        pageSize = pageSize,
    )

    /**
     * Zero-latency synchronous RAM snapshot (Page 1) for instant HomeScreen tab switching
     * (Discover, Artworks, AI Art, Rating) without touching Room SQLite or re-sorting 6,167 items.
     */
    fun getInstantTabPageSnapshot(
        tab: HomeTab,
        filter: WallpaperFilter = WallpaperFilter(),
        selectedSeriesKey: String? = null,
        pageSize: Int = DEFAULT_PAGE_SIZE,
    ): StaticCatalogPageResult? {
        val baseOrdered = dailyInterleavedItems.ifEmpty { memoryItems }
        if (baseOrdered.isEmpty()) return null

        val pool: List<AppWallpaper> = when (tab) {
            HomeTab.DISCOVER -> filterByResolution(baseOrdered, filter)
            HomeTab.ARTWORKS -> {
                val cleanKey = selectedSeriesKey?.trim()?.lowercase().orEmpty()
                val scoped = if (cleanKey.isEmpty()) {
                    baseOrdered
                } else {
                    baseOrdered.filter { wp ->
                        val seriesKey = wp.normalizedSeries.ifEmpty { wp.animeSeries.toSearchKey() }
                        seriesKey == cleanKey
                    }
                }
                filterByResolution(scoped, filter)
            }
            HomeTab.AI_ART -> {
                val cachedAi = aiArtItems
                val source = if (cachedAi.isNotEmpty() || postProcessJob?.isCompleted == true) {
                    cachedAi
                } else {
                    baseOrdered.filter(::isAiArtWallpaper)
                }
                filterByResolution(source, filter)
            }
            HomeTab.RATING -> {
                val cachedRating = ratingItems
                val source = if (cachedRating.isNotEmpty()) {
                    cachedRating
                } else {
                    sortByPopularSeries(baseOrdered)
                }
                filterByResolution(source, filter)
            }
            else -> return null
        }

        return slicePreFilteredPage(
            filtered = pool,
            page = 1,
            pageSize = pageSize,
            isFromCache = true,
        )
    }

    /**
     * Filters static catalog items matching "ai art" / "aiart" directly from precomputed RAM cache.
     */
    suspend fun getAiArtPage(
        filter: WallpaperFilter = WallpaperFilter(),
        page: Int = 1,
        forceRefresh: Boolean = false,
        pageSize: Int = DEFAULT_PAGE_SIZE,
    ): StaticCatalogPageResult = withContext(Dispatchers.IO) {
        if (memoryItems.isEmpty()) {
            hydrateFromDiskIfNeeded()
        }
        val now = clock()
        var servedFromCache = true
        if (forceRefresh && page == 1) {
            if (memoryItems.isNotEmpty()) {
                reshuffleForPullToRefresh()
                servedFromCache = true
            } else {
                val shuffleSeed = ++refreshShuffleCounter * 7919L + now
                servedFromCache = !ensureCatalogLoaded(forceNetwork = true, shuffleSeed = shuffleSeed)
            }
        } else if (memoryItems.isEmpty() || !isCacheFresh(now)) {
            servedFromCache = !ensureCatalogLoaded(forceNetwork = memoryItems.isEmpty())
        }

        val cachedAi = aiArtItems
        val baseAi = if (cachedAi.isNotEmpty() || postProcessJob?.isCompleted == true) {
            cachedAi
        } else {
            dailyInterleavedItems.ifEmpty { memoryItems }.filter(::isAiArtWallpaper)
        }
        val matched = filterByResolution(baseAi, filter)
        slicePreFilteredPage(
            filtered = matched,
            page = page,
            pageSize = pageSize,
            isFromCache = servedFromCache,
        )
    }

    /**
     * Returns static wallpapers sorted by most popular series first (from precomputed RAM cache).
     */
    suspend fun getRatingPage(
        filter: WallpaperFilter = WallpaperFilter(),
        page: Int = 1,
        forceRefresh: Boolean = false,
        pageSize: Int = DEFAULT_PAGE_SIZE,
    ): StaticCatalogPageResult = withContext(Dispatchers.IO) {
        if (memoryItems.isEmpty()) {
            hydrateFromDiskIfNeeded()
        }
        val now = clock()
        var servedFromCache = true
        if (forceRefresh && page == 1) {
            if (memoryItems.isNotEmpty()) {
                reshuffleForPullToRefresh()
                servedFromCache = true
            } else {
                val shuffleSeed = ++refreshShuffleCounter * 7919L + now
                servedFromCache = !ensureCatalogLoaded(forceNetwork = true, shuffleSeed = shuffleSeed)
            }
        } else if (memoryItems.isEmpty() || !isCacheFresh(now)) {
            servedFromCache = !ensureCatalogLoaded(forceNetwork = memoryItems.isEmpty())
        }

        val cachedRating = ratingItems
        val baseRating = if (cachedRating.isNotEmpty()) {
            cachedRating
        } else {
            sortByPopularSeries(dailyInterleavedItems.ifEmpty { memoryItems })
        }
        val sortedByPopularity = filterByResolution(baseRating, filter)
        slicePreFilteredPage(
            filtered = sortedByPopularity,
            page = page,
            pageSize = pageSize,
            isFromCache = servedFromCache,
        )
    }

    /**
     * Filters static catalog wallpapers strictly by [normalizedSeriesKey] for the Artworks tab's
     * Popular Series pills, supporting pagination and resolution filtering.
     */
    suspend fun getSeriesPage(
        normalizedSeriesKey: String,
        filter: WallpaperFilter = WallpaperFilter(),
        page: Int = 1,
        forceRefresh: Boolean = false,
        pageSize: Int = DEFAULT_PAGE_SIZE,
    ): StaticCatalogPageResult = withContext(Dispatchers.IO) {
        if (memoryItems.isEmpty()) {
            hydrateFromDiskIfNeeded()
        }
        val now = clock()
        var servedFromCache = true
        if (forceRefresh && page == 1) {
            if (memoryItems.isNotEmpty()) {
                reshuffleForPullToRefresh()
                servedFromCache = true
            } else {
                val shuffleSeed = ++refreshShuffleCounter * 7919L + now
                servedFromCache = !ensureCatalogLoaded(forceNetwork = true, shuffleSeed = shuffleSeed)
            }
        } else if (memoryItems.isEmpty() || !isCacheFresh(now)) {
            servedFromCache = !ensureCatalogLoaded(forceNetwork = memoryItems.isEmpty())
        }

        val cleanKey = normalizedSeriesKey.trim().toSearchKey()
        val source = filterByResolution(dailyInterleavedItems.ifEmpty { memoryItems }, filter)
        val matched = if (cleanKey.isEmpty()) {
            source
        } else {
            source.filter { wp ->
                val key = wp.normalizedSeries.ifEmpty { wp.animeSeries.toSearchKey() }
                key == cleanKey
            }
        }
        slicePreFilteredPage(
            filtered = matched,
            page = page,
            pageSize = pageSize,
            isFromCache = servedFromCache,
        )
    }

    fun findWallpaperById(wallpaperId: String): AppWallpaper? {
        if (wallpaperId.isBlank()) return null
        return memoryItems.firstOrNull { it.id == wallpaperId }
            ?: dailyInterleavedItems.firstOrNull { it.id == wallpaperId }
    }

    /**
     * Scans the in-memory `static_wallpapers_v1.json` catalog directly (no hardcoded list)
     * in strict priority order: Series -> Tags -> Title.
     */
    fun getSearchSuggestions(
        rawInput: String,
        limit: Int = 8,
    ): List<LiveSearchSuggestion> {
        return computeSuggestionsFromPool(
            pool = memoryItems,
            rawInput = rawInput,
            limit = limit,
        )
    }

    /**
     * Scans only the in-memory AI Art subset (`aiArtItems`) for autocomplete suggestions
     * matching Series -> Tags -> Title.
     */
    fun getAiArtSearchSuggestions(
        rawInput: String,
        limit: Int = 8,
    ): List<LiveSearchSuggestion> {
        val pool = aiArtItems.ifEmpty { memoryItems.filter { isAiArtWallpaper(it) } }
        return computeSuggestionsFromPool(
            pool = pool,
            rawInput = rawInput,
            limit = limit,
        )
    }

    /**
     * Filters only the in-memory AI Art subset (`aiArtItems`) by `title`, `tags`, and `series`
     * with multi-token AND matching and [toSearchKey] normalization.
     */
    fun searchAiArt(
        rawQuery: String,
        filter: WallpaperFilter = WallpaperFilter(),
    ): List<AppWallpaper> {
        val basePool = filterByResolution(
            items = aiArtItems.ifEmpty { memoryItems.filter { isAiArtWallpaper(it) } },
            filter = filter,
        )
        val cleaned = sanitizeWallpaperDisplayTitle(rawQuery.trim().removePrefix("#").trim())
        if (cleaned.isEmpty() || basePool.isEmpty()) return basePool

        val fullLower = cleaned.lowercase()
        val tokens = fullLower.split(SEARCH_SPLIT_REGEX)
            .filter { it.isNotEmpty() }
        if (tokens.isEmpty()) return basePool

        val fullKey = cleaned.toSearchKey()
        val tokenCriteria = tokens.map { token ->
            token to token.toSearchKey()
        }

        val scored = ArrayList<Pair<AppWallpaper, Int>>()
        for (wp in basePool) {
            val precomputed = wp.precomputedSearchKey
            val seriesKey = wp.normalizedSeries
            val titleLower = wp.title.lowercase()
            val seriesLower = wp.animeSeries.lowercase()

            val matchesAll = tokenCriteria.all { (tokenLower, tokenKey) ->
                precomputed.contains(tokenLower) ||
                        titleLower.contains(tokenLower) ||
                        seriesLower.contains(tokenLower) ||
                        (tokenKey.isNotEmpty() && (
                                seriesKey.contains(tokenKey) ||
                                        precomputed.contains(tokenKey) ||
                                        containsAlnumNormalized(titleLower, tokenKey)
                                )) ||
                        wp.tags.any { tag ->
                            val cleanTag = tag.trim().removePrefix("#")
                            cleanTag.contains(tokenLower, ignoreCase = true) ||
                                    (tokenKey.isNotEmpty() && containsAlnumNormalized(cleanTag, tokenKey))
                        }
            }
            if (!matchesAll) continue

            val score = when {
                seriesLower == fullLower || (fullKey.isNotEmpty() && seriesKey == fullKey) -> 100
                titleLower.startsWith(fullLower) ||
                        (fullKey.isNotEmpty() && startsWithAlnumNormalized(titleLower, fullKey)) -> 90
                seriesLower.startsWith(fullLower) || (fullKey.isNotEmpty() && seriesKey.startsWith(fullKey)) -> 85
                wp.tags.any { tag ->
                    val cleanTag = tag.trim().removePrefix("#")
                    cleanTag.equals(fullLower, ignoreCase = true) ||
                            (fullKey.isNotEmpty() && equalsAlnumNormalized(cleanTag, fullKey))
                } -> 75
                titleLower.contains(fullLower) || precomputed.contains(fullLower) -> 60
                else -> 40
            }
            scored.add(wp to score)
        }
        return scored
            .sortedByDescending { it.second }
            .map { it.first }
    }

    private fun computeSuggestionsFromPool(
        pool: List<AppWallpaper>,
        rawInput: String,
        limit: Int,
    ): List<LiveSearchSuggestion> {
        val cleaned = sanitizeWallpaperDisplayTitle(rawInput.trim().removePrefix("#").trim())
        if (cleaned.isEmpty() || limit <= 0 || pool.isEmpty()) return emptyList()

        val queryLower = cleaned.lowercase()
        val queryKey = cleaned.toSearchKey()
        val exactSynonymAliases = findExactAnimeSynonymAliases(queryKey)

        // 1. Series counts & display names
        val seriesCounts = LinkedHashMap<String, Pair<String, Int>>()
        // 2. Tag counts & display names
        val tagCounts = LinkedHashMap<String, Pair<String, Int>>()
        // 3. Distinct clean titles that differ from their series
        val seenTitles = HashSet<String>()
        val titleStartsWith = ArrayList<LiveSearchSuggestion>()
        val titleContains = ArrayList<LiveSearchSuggestion>()

        for (wp in pool) {
            val seriesDisplay = sanitizeWallpaperDisplayTitle(wp.animeSeries).ifEmpty { wp.animeSeries.trim() }
            val seriesKey = wp.normalizedSeries.ifEmpty { seriesDisplay.toSearchKey() }
            if (seriesDisplay.isNotEmpty() && seriesKey.isNotEmpty()) {
                val existing = seriesCounts[seriesKey]
                seriesCounts[seriesKey] = if (existing == null) {
                    seriesDisplay to 1
                } else {
                    existing.first to (existing.second + 1)
                }
            }

            for (rawTag in wp.tags) {
                val cleanTag = rawTag.trim().removePrefix("#").trim()
                val tagLower = cleanTag.lowercase()
                if (tagLower.length >= 2 && tagLower !in TAG_STOPWORDS) {
                    val existing = tagCounts[tagLower]
                    tagCounts[tagLower] = if (existing == null) {
                        cleanTag to 1
                    } else {
                        existing.first to (existing.second + 1)
                    }
                }
            }

            val cleanTitle = sanitizeWallpaperDisplayTitle(wp.title)
            val titleKey = cleanTitle.toSearchKey()
            // Do not emit a redundant TITLE suggestion when the cleaned title equals the series name
            val duplicatesSeries = cleanTitle.equals(seriesDisplay, ignoreCase = true) ||
                    (seriesKey.isNotEmpty() && titleKey == seriesKey)
            if (cleanTitle.isNotEmpty() && !duplicatesSeries) {
                val titleLower = cleanTitle.lowercase()
                if (titleLower !in seenTitles) {
                    val isStartsWith = titleLower.startsWith(queryLower) ||
                            (queryKey.isNotEmpty() && startsWithAlnumNormalized(titleLower, queryKey))
                    val isContains = !isStartsWith && (
                            titleLower.contains(queryLower) ||
                                    (queryKey.isNotEmpty() && containsAlnumNormalized(titleLower, queryKey))
                            )
                    if (isStartsWith || isContains) {
                        seenTitles.add(titleLower)
                        val suggestion = LiveSearchSuggestion(
                            label = cleanTitle,
                            query = cleanTitle,
                            type = SearchSuggestionType.TITLE,
                            count = 1,
                        )
                        if (isStartsWith) {
                            titleStartsWith.add(suggestion)
                        } else {
                            titleContains.add(suggestion)
                        }
                    }
                }
            }
        }

        val merged = LinkedHashMap<String, LiveSearchSuggestion>(limit)
        fun addIfRoom(suggestion: LiveSearchSuggestion): Boolean {
            if (merged.size >= limit) return false
            val dedupKey = "suggestion.type.name:{suggestion.query.lowercase()}"
            merged.putIfAbsent(dedupKey, suggestion)
            return merged.size < limit
        }

        // Priority 1: Series (startsWith -> contains -> synonym alias, then descending count)
        val matchedSeries = seriesCounts.entries.mapNotNull { (normKey, pair) ->
            val (displayName, count) = pair
            val displayLower = displayName.lowercase()
            val isStartsWith = displayLower.startsWith(queryLower) ||
                    (queryKey.isNotEmpty() && normKey.startsWith(queryKey))
            val isContains = !isStartsWith && (
                    displayLower.contains(queryLower) ||
                            (queryKey.isNotEmpty() && normKey.contains(queryKey))
                    )
            val isSynonym = !isStartsWith && !isContains && exactSynonymAliases.isNotEmpty() &&
                    exactSynonymAliases.any { alias -> normKey == alias || normKey.contains(alias) }
            if (!isStartsWith && !isContains && !isSynonym) return@mapNotNull null
            val matchTier = when {
                isStartsWith -> 2
                isContains -> 1
                else -> 0
            }
            Triple(
                LiveSearchSuggestion(
                    label = displayName,
                    query = displayName,
                    type = SearchSuggestionType.SERIES,
                    count = count,
                ),
                matchTier,
                count,
            )
        }.sortedWith(
            compareByDescending<Triple<LiveSearchSuggestion, Int, Int>> { it.second }
                .thenByDescending { it.third }
                .thenBy { it.first.label.lowercase() },
        )
        for ((suggestion, _, _) in matchedSeries) {
            if (!addIfRoom(suggestion)) return merged.values.toList()
        }

        // Priority 2: Tags (startsWith -> contains, then descending count)
        val matchedTags = tagCounts.entries.mapNotNull { (tagLower, pair) ->
            val (displayTag, count) = pair
            val isStartsWith = tagLower.startsWith(queryLower) ||
                    (queryKey.isNotEmpty() && startsWithAlnumNormalized(tagLower, queryKey))
            val isContains = !isStartsWith && (
                    tagLower.contains(queryLower) ||
                            (queryKey.isNotEmpty() && containsAlnumNormalized(tagLower, queryKey))
                    )
            if (!isStartsWith && !isContains) return@mapNotNull null
            Triple(
                LiveSearchSuggestion(
                    label = "#$displayTag",
                    query = displayTag,
                    type = SearchSuggestionType.TAG,
                    count = count,
                ),
                isStartsWith,
                count,
            )
        }.sortedWith(
            compareByDescending<Triple<LiveSearchSuggestion, Boolean, Int>> { it.second }
                .thenByDescending { it.third }
                .thenBy { it.first.query.lowercase() },
        )
        for ((suggestion, _, _) in matchedTags) {
            if (!addIfRoom(suggestion)) return merged.values.toList()
        }

        // Priority 3: Title (startsWith -> contains), skipping any title matching a known series
        val seriesLowerNames = seriesCounts.values.mapTo(HashSet(seriesCounts.size)) { it.first.lowercase() }
        for (suggestion in titleStartsWith) {
            val titleKey = suggestion.query.toSearchKey()
            if (suggestion.query.lowercase() in seriesLowerNames || titleKey in seriesCounts) continue
            if (!addIfRoom(suggestion)) return merged.values.toList()
        }
        for (suggestion in titleContains) {
            val titleKey = suggestion.query.toSearchKey()
            if (suggestion.query.lowercase() in seriesLowerNames || titleKey in seriesCounts) continue
            if (!addIfRoom(suggestion)) return merged.values.toList()
        }

        return merged.values.toList()
    }

    /**
     * Ultra-fast (<5ms) O(N) title autocomplete over the pre-built [cachedTitleIndex] in RAM
     * with ZERO per-item Regex or Unicode normalization (used by Discover search).
     */
    fun getFastTitleSuggestions(
        rawInput: String,
        limit: Int = 8,
    ): List<LiveSearchSuggestion> = queryFastTitleSuggestions(
        index = cachedTitleIndex,
        rawInput = rawInput,
        limit = limit,
    )

    /**
     * O(N) title-only filter directly over RAM [cachedIndexedTitleItems] (`exact` > `startsWith` > `contains`).
     * Guaranteed to return `>= 1` wallpaper for every suggestion emitted by [getFastTitleSuggestions].
     */
    fun searchByTitleOnlyInMemory(rawQuery: String): List<AppWallpaper> =
        filterIndexedTitlesInMemory(
            indexedItems = cachedIndexedTitleItems,
            rawQuery = rawQuery,
        )

    private fun startsWithAlnumNormalized(source: String, normalizedNeedle: String): Boolean {
        if (normalizedNeedle.isEmpty()) return true
        var ni = 0
        for (i in 0 until source.length) {
            val ch = source[i].lowercaseChar()
            if (ch !in 'a'..'z' && ch !in '0'..'9') continue
            if (ch != normalizedNeedle[ni]) return false
            ni++
            if (ni == normalizedNeedle.length) return true
        }
        return false
    }

    private fun equalsAlnumNormalized(source: String, normalizedNeedle: String): Boolean {
        var ni = 0
        for (i in 0 until source.length) {
            val ch = source[i].lowercaseChar()
            if (ch !in 'a'..'z' && ch !in '0'..'9') continue
            if (ni >= normalizedNeedle.length || ch != normalizedNeedle[ni]) return false
            ni++
        }
        return ni == normalizedNeedle.length
    }

    private fun containsAlnumNormalized(source: String, normalizedNeedle: String): Boolean {
        if (normalizedNeedle.isEmpty()) return true
        val needleLen = normalizedNeedle.length
        val firstChar = normalizedNeedle[0]
        for (start in 0 until source.length) {
            val sCh = source[start].lowercaseChar()
            if (sCh != firstChar) continue
            var ni = 1
            if (ni == needleLen) return true
            var j = start + 1
            while (j < source.length && ni < needleLen) {
                val ch = source[j].lowercaseChar()
                if (ch in 'a'..'z' || ch in '0'..'9') {
                    if (ch != normalizedNeedle[ni]) break
                    ni++
                }
                j++
            }
            if (ni == needleLen) return true
        }
        return false
    }

    internal fun isAiArtWallpaper(wp: AppWallpaper): Boolean {
        val searchKey = wp.precomputedSearchKey
        if (searchKey.contains("ai art") || searchKey.contains("aiart")) return true
        val normSeries = wp.normalizedSeries
        if (normSeries.contains("aiart")) return true
        if (containsAlnumNormalized(wp.category, "aiart")) return true
        if (wp.animeSeries.contains("ai art", ignoreCase = true) ||
            wp.animeSeries.contains("aiart", ignoreCase = true)
        ) {
            return true
        }
        if (wp.title.contains("ai art", ignoreCase = true) ||
            wp.title.contains("aiart", ignoreCase = true)
        ) {
            return true
        }
        return wp.tags.any { tag ->
            tag.contains("ai art", ignoreCase = true) ||
                    tag.contains("aiart", ignoreCase = true) ||
                    containsAlnumNormalized(tag, "aiart")
        }
    }

    internal fun sortByPopularSeries(source: List<AppWallpaper>): List<AppWallpaper> {
        if (source.size <= 1) return source
        val grouped = source.groupBy { wp ->
            wp.normalizedSeries.ifEmpty { wp.animeSeries.toSearchKey() }.ifEmpty { wp.id }
        }
        val orderedGroups = grouped.entries.sortedWith(
            compareByDescending<Map.Entry<String, List<AppWallpaper>>> { it.value.size }
                .thenBy { it.key },
        )
        val result = ArrayList<AppWallpaper>(source.size)
        orderedGroups.forEach { (_, list) ->
            result.addAll(list)
        }
        return result
    }

    suspend fun warmup(): Boolean = withContext(Dispatchers.IO) {
        hydrateFromDiskIfNeeded()
        if (isCacheFresh()) return@withContext true
        ensureCatalogLoaded(forceNetwork = false)
    }

    /**
     * Returns up to [maxCount] distinct static wallpaper thumbnail URLs matching a category or query
     * directly from the in-memory/file-cached static catalog (0 external API calls).
     */
    suspend fun getCategoryCovers(
        categoryOrQuery: String,
        filter: WallpaperFilter = WallpaperFilter(),
        maxCount: Int = 10,
    ): List<String> = withContext(Dispatchers.Default) {
        if (memoryItems.isEmpty()) {
            hydrateFromDiskIfNeeded()
        }
        val clean = categoryOrQuery.trim()
        if (clean.isEmpty()) return@withContext emptyList()
        val exactCategoryMatches = searchRanked(
            rawQuery = "",
            categoryFilter = clean,
            isColorSearch = false,
            filter = filter,
        )
        val pool = if (exactCategoryMatches.isNotEmpty()) {
            exactCategoryMatches
        } else {
            searchRanked(
                rawQuery = clean,
                categoryFilter = null,
                isColorSearch = false,
                filter = filter,
            )
        }
        pool.asSequence()
            .map { it.thumbnailUrl.ifBlank { it.imageUrl } }
            .filter { it.isNotBlank() }
            .distinct()
            .take(maxCount)
            .toList()
    }

    /**
     * Returns how many wallpapers in the static catalog match [tag] within optional [selectedCategory].
     */
    suspend fun getTagMatchCount(
        tag: String,
        selectedCategory: String? = null,
        filter: WallpaperFilter = WallpaperFilter(),
    ): Int = withContext(Dispatchers.Default) {
        if (memoryItems.isEmpty()) {
            hydrateFromDiskIfNeeded()
        }
        val cleanTag = tag.trim().removePrefix("#").trim()
        if (cleanTag.isEmpty()) return@withContext 0
        searchRanked(
            rawQuery = cleanTag,
            categoryFilter = selectedCategory,
            isColorSearch = false,
            filter = filter,
        ).size
    }

    /**
     * Coordinates serialized network fetch -> JSON validation -> localCache persistence -> RAM/Flow emit.
     */
    private suspend fun ensureCatalogLoaded(
        forceNetwork: Boolean,
        shuffleSeed: Long? = null,
        silentRevalidate: Boolean = false,
    ): Boolean = fetchMutex.withLock {
        val now = clock()
        if (!forceNetwork && !silentRevalidate && isCacheFresh(now)) {
            return@withLock false
        }

        val succeeded = try {
            val useForcedNetwork = forceNetwork && !silentRevalidate
            if (api == null && localCache is FileWallpaperLocalCache) {
                streamFetchWallpapersToDiskCache(forceNetwork = useForcedNetwork)
            } else {
                fetchWallpapersJson(forceRefresh = useForcedNetwork)
            }
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            runCatching { Log.w(TAG, "Static catalog fetch failed (CDN + Raw fallback): ${e.message}") }
            false
        }

        if (!succeeded || memoryItems.isEmpty()) return@withLock false

        if (shuffleSeed != null) {
            publishCatalog(
                parsed = memoryItems,
                responsePopularSeries = lastPopularSeriesDtos,
                responsePopularTags = lastPopularTagsRaw,
                seedOverride = shuffleSeed,
            )
        }

        if (BuildConfig.DEBUG) {
            runCatching {
                val sample = memoryItems.firstOrNull()
                Log.d(
                    TAG,
                    "Loaded memoryItems.sizeR2staticwallpapersviaCDN/Raw(samplethumb={sample?.thumbnailUrl}, image=${sample?.imageUrl})",
                )
            }
        }
        true
    }

    private suspend fun streamFetchWallpapersToDiskCache(forceNetwork: Boolean) = withContext(Dispatchers.IO) {
        val fileCache = localCache as FileWallpaperLocalCache
        val payload = try {
            executeStreamToCache(url = CDN_URL, forceNetwork = forceNetwork, fileCache = fileCache)
        } catch (cdnErr: CancellationException) {
            throw cdnErr
        } catch (cdnErr: Exception) {
            runCatching {
                Log.w(TAG, "jsDelivr CDN stream failed (${cdnErr.message}), failing over to GitHub Raw")
            }
            val fallback = if (forceNetwork) "FALLBACKURL?t={clock()}" else FALLBACK_URL
            executeStreamToCache(url = fallback, forceNetwork = forceNetwork, fileCache = fileCache)
        }

        val now = clock()
        lastFetchedAtMs = now
        diskLastModifiedAtMs = now
        publishCatalog(
            parsed = payload.items,
            responsePopularSeries = payload.popularSeries,
            responsePopularTags = payload.popularTags,
        )
    }

    private suspend fun executeStreamToCache(
        url: String,
        forceNetwork: Boolean,
        fileCache: FileWallpaperLocalCache,
    ): ParsedCatalogPayload {
        val requestBuilder = Request.Builder()
            .url(url)
            .header("Accept", "application/json, text/plain, */*")
            .header("User-Agent", NetworkModule.MEDIA_USER_AGENT)
        if (forceNetwork) {
            requestBuilder.cacheControl(CacheControl.FORCE_NETWORK)
        }
        val response = okHttpClient.newCall(requestBuilder.build()).execute()
        return response.use { resp ->
            if (!resp.isSuccessful) {
                throw IOException("HTTP Error: ${resp.code}")
            }
            val source = resp.body?.source() ?: throw IOException("Empty response body")
            fileCache.saveFromSourceValidated(source) { tmpFile ->
                tmpFile.source().buffer().use { bs ->
                    parseValidatedResponse(bs)
                }
            } ?: throw IOException("Streamed static wallpaper JSON is invalid or contained 0 valid wallpaper items.")
        }
    }

    private suspend fun fetchViaRetrofitCdnThenRaw(): StaticCatalogResponse? {
        val injectedApi = api ?: return null
        val cdnResult = try {
            val resp = injectedApi.fetchStaticCatalogCdn()
            if (!resp.isSuccessful) {
                runCatching { Log.w(TAG, "jsDelivr CDN static catalog HTTP ${resp.code()}: ${resp.message()}") }
                null
            } else {
                resp.body()?.takeIf { it.resolvedItems().isNotEmpty() }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            runCatching { Log.w(TAG, "jsDelivr CDN static catalog fetch failed: ${e.message}", e) }
            null
        }
        if (cdnResult != null) return cdnResult

        return try {
            val resp = injectedApi.fetchStaticCatalogRaw()
            if (!resp.isSuccessful) {
                runCatching { Log.w(TAG, "GitHub Raw static catalog HTTP ${resp.code()}: ${resp.message()}") }
                null
            } else {
                resp.body()?.takeIf { it.resolvedItems().isNotEmpty() }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            runCatching { Log.w(TAG, "GitHub Raw static catalog fallback failed: ${e.message}", e) }
            null
        }
    }

    private fun parseValidatedResponse(source: BufferedSource): ParsedCatalogPayload? {
        val response = runCatching { responseAdapter.fromJson(source) }.getOrNull() ?: return null
        return buildValidatedPayload(response)
    }

    private fun parseValidatedResponse(rawJson: String): ParsedCatalogPayload? {
        val response = runCatching { responseAdapter.fromJson(rawJson) }.getOrNull() ?: return null
        return buildValidatedPayload(response)
    }

    private fun buildValidatedPayload(response: StaticCatalogResponse): ParsedCatalogPayload? {
        val items = mapDtosToWallpapers(response.resolvedItems())
        if (items.isEmpty()) return null
        return ParsedCatalogPayload(
            items = items,
            popularSeries = response.popularSeries.orEmpty(),
            popularTags = response.popularTags.orEmpty(),
        )
    }

    private fun extractMediaDedupKey(url: String?): String? {
        val normalized = url?.trim()?.substringBefore('?')?.lowercase()?.substringAfterLast('/')?.trim()
        return normalized?.takeIf { it.isNotEmpty() }
    }

    private fun mapDtosToWallpapers(dtos: List<StaticCatalogItemDto>): List<AppWallpaper> {
        val result = ArrayList<AppWallpaper>(dtos.size)
        val seenIds = HashSet<String>(dtos.size)
        val seenImageKeys = HashSet<String>(dtos.size)
        val seenThumbKeys = HashSet<String>(dtos.size)
        for (dto in dtos) {
            val resolvedImage = dto.resolvedImageUrl() ?: dto.resolvedThumbnailUrl() ?: continue
            val resolvedThumb = dto.resolvedThumbnailUrl() ?: resolvedImage
            val resolvedId = dto.resolvedId().takeIf { it.isNotEmpty() } ?: continue
            val imageDedupKey = extractMediaDedupKey(resolvedImage)
            val thumbDedupKey = extractMediaDedupKey(resolvedThumb)
            if (resolvedId in seenIds) continue
            if (imageDedupKey != null && imageDedupKey in seenImageKeys) continue
            if (thumbDedupKey != null && thumbDedupKey in seenThumbKeys) continue
            seenIds.add(resolvedId)
            if (imageDedupKey != null) seenImageKeys.add(imageDedupKey)
            if (thumbDedupKey != null) seenThumbKeys.add(thumbDedupKey)

            val derivedCategory = dto.category?.trim()?.takeIf { it.isNotEmpty() } ?: "Anime"
            val derivedSeries = dto.series?.trim()?.takeIf { it.isNotEmpty() }
                ?: inferSeriesFromR2Url(resolvedImage)
                ?: derivedCategory
            val derivedTitle = dto.title?.let { sanitizeWallpaperDisplayTitle(it) }?.takeIf { it.isNotEmpty() }
                ?: derivedSeries

            val rawTags = dto.tags
            val derivedTags = if (rawTags.isNullOrEmpty()) {
                emptyList()
            } else {
                val deduped = ArrayList<String>(rawTags.size)
                val seenTags = HashSet<String>(rawTags.size)
                for (rawTag in rawTags) {
                    val cleaned = rawTag.trim().removePrefix("#").trim()
                    if (cleaned.isNotEmpty() && seenTags.add(cleaned.lowercase())) {
                        deduped.add(cleaned)
                    }
                }
                deduped
            }

            // Zero-Regex fast path: reuse precomputed seriesKey & searchKey from the 6,167-item JSON
            val normSeries = dto.seriesKey?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
                ?: derivedSeries.toSearchKey().ifEmpty { derivedTitle.toSearchKey() }
            val rawSearchKey = dto.searchKey?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
                ?: buildString {
                    append(derivedSeries.lowercase())
                    append(' ')
                    append(derivedTitle.lowercase())
                    append(' ')
                    append(derivedCategory.lowercase())
                    if (!dto.tone.isNullOrBlank()) {
                        append(' ')
                        append(dto.tone.trim().lowercase())
                    }
                    if (derivedTags.isNotEmpty()) {
                        append(' ')
                        append(derivedTags.joinToString(" ") { it.lowercase() })
                    }
                }

            result.add(
                AppWallpaper(
                    id = resolvedId,
                    title = derivedTitle,
                    animeSeries = derivedSeries,
                    imageUrl = resolvedImage,
                    thumbnailUrl = resolvedThumb,
                    videoUrl = null,
                    isLive = false,
                    width = (dto.width ?: 1080).coerceAtLeast(1080),
                    height = (dto.height ?: 1920).coerceAtLeast(1920),
                    source = "R2",
                    tags = derivedTags,
                    sizeMb = dto.sizeMb,
                    category = derivedCategory,
                    normalizedSeries = normSeries,
                    searchIndex = null,
                    precomputedSearchKey = rawSearchKey,
                    dominantColor = dto.dominantColor,
                    tone = dto.tone,
                    // Computed asynchronously off the startup critical path in publishCatalog()
                    colorMask = 0,
                ),
            )
        }
        return result
    }

    private suspend fun publishCatalog(
        parsed: List<AppWallpaper>,
        responsePopularSeries: List<StaticPopularSeriesDto> = emptyList(),
        responsePopularTags: List<String> = emptyList(),
        seedOverride: Long? = null,
    ) = withContext(Dispatchers.Default) {
        val seed = seedOverride ?: currentLocalEpochDay()
        val interleaved = interleaveBySeriesRoundRobin(parsed, seed)
        val (titleIndex, indexedTitleItems) = buildTitleIndexSnapshot(parsed) { it.title }
        // Publish HomeScreen Page 1 immediately before computing facets or HSV colorMasks.
        memoryItems = parsed
        cachedTitleIndex = titleIndex
        cachedIndexedTitleItems = indexedTitleItems
        dailyInterleavedItems = interleaved
        lastPopularSeriesDtos = responsePopularSeries
        lastPopularTagsRaw = responsePopularTags
        lastInterleaveSeed = seed
        _catalogUpdates.value = interleaved

        postProcessJob?.cancel()
        postProcessJob = postProcessScope.launch {
            _catalogFacets.value = computeCatalogFacets(
                items = parsed,
                seed = seed,
                responsePopularSeries = responsePopularSeries,
                responsePopularTags = responsePopularTags,
            )

            // Backfill HSV colorMask in background for O(1) color search without delaying Page 1,
            // sharing exact AppWallpaper instances between memoryItems and dailyInterleavedItems.
            val updatedById = HashMap<String, AppWallpaper>(parsed.size)
            val withColorMasks = parsed.map { wp ->
                val computedMask = if (wp.colorMask != 0) {
                    wp.colorMask
                } else {
                    ColorBucketMask.fromHexAndTone(wp.dominantColor, wp.tone)
                }
                val updated = if (computedMask != wp.colorMask) wp.copy(colorMask = computedMask) else wp
                updatedById[wp.id] = updated
                updated
            }
            if (memoryItems === parsed) {
                memoryItems = withColorMasks
                cachedIndexedTitleItems = indexedTitleItems.map { entry ->
                    val updated = updatedById[entry.item.id]
                    if (updated != null && updated !== entry.item) entry.copy(item = updated) else entry
                }
                if (dailyInterleavedItems === interleaved) {
                    val updatedInterleaved = interleaved.map { wp ->
                        updatedById[wp.id] ?: wp
                    }
                    dailyInterleavedItems = updatedInterleaved
                    if (aiArtItems.isNotEmpty()) {
                        aiArtItems = aiArtItems.map { wp -> updatedById[wp.id] ?: wp }
                    }
                    if (ratingItems.isNotEmpty()) {
                        ratingItems = ratingItems.map { wp -> updatedById[wp.id] ?: wp }
                    }
                    _catalogUpdates.value = updatedInterleaved
                }
            }
        }
    }

    internal suspend fun awaitPostProcessingForTest() {
        postProcessJob?.join()
    }

    /**
     * Trộn xen kẽ Round-Robin 2 tầng theo normalizedSeries:
     * - Tầng 1 (richGroups): các series có >= 11 ảnh được trộn Round-Robin lên đầu.
     * - Tầng 2 (smallGroups): các series có <= 10 ảnh được trộn Round-Robin nối tiếp phía sau.
     * Dùng chung cho Daily Seed, Pull-to-Refresh và lọc theo Category.
     */
    internal fun interleaveBySeriesRoundRobin(
        items: List<AppWallpaper>,
        seed: Long,
    ): List<AppWallpaper> {
        if (items.size <= 1) return items
        val rng = Random(seed)

        val grouped = items
            .groupBy { it.normalizedSeries.ifEmpty { it.id } }
            .values
        val (richGroups, smallGroups) = grouped.partition { it.size >= RICH_SERIES_MIN_COUNT }

        val result = ArrayList<AppWallpaper>(items.size)
        appendRoundRobinBuckets(richGroups, rng, result)
        appendRoundRobinBuckets(smallGroups, rng, result)
        return result
    }

    private fun appendRoundRobinBuckets(
        groups: List<List<AppWallpaper>>,
        rng: Random,
        out: MutableList<AppWallpaper>,
    ) {
        if (groups.isEmpty()) return
        val buckets = groups
            .map { group -> ArrayDeque(group.shuffled(rng)) }
            .shuffled(rng)
            .toMutableList()
        while (buckets.isNotEmpty()) {
            val iterator = buckets.iterator()
            while (iterator.hasNext()) {
                val queue = iterator.next()
                if (queue.isNotEmpty()) {
                    out.add(queue.removeFirst())
                }
                if (queue.isEmpty()) {
                    iterator.remove()
                }
            }
        }
    }

    /**
     * Tính sẵn:
     * - Featured Carousel (8 ảnh từ các series khác nhau)
     * - Popular Series (ưu tiên từ `response.popularSeries` trong JSON, fallback đếm động Top 12)
     * - Popular Tags (ưu tiên từ `response.popularTags` đã lọc stopwords, fallback đếm động Top 15)
     * - Dynamic Categories ("All" cố định đầu + các category động giảm dần theo số lượng, tự lấy ảnh nền)
     */
    internal fun computeCatalogFacets(
        items: List<AppWallpaper>,
        seed: Long,
        responsePopularSeries: List<StaticPopularSeriesDto> = emptyList(),
        responsePopularTags: List<String> = emptyList(),
    ): StaticCatalogFacets {
        if (items.isEmpty()) return StaticCatalogFacets()
        val rng = Random(seed + 17L)

        val bySeries = items.groupBy { it.normalizedSeries.ifEmpty { it.animeSeries.toSearchKey() } }

        // 1. Popular Series: tối đa 20 series nhiều ảnh nhất; ưu tiên từ JSON response và tự bổ sung từ bySeries nếu < 20
        val maxPopularSeries = 20
        val popularSeriesFromJson = responsePopularSeries.mapNotNull { dto ->
            val key = dto.seriesKey?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
                ?: dto.name?.trim()?.toSearchKey()?.takeIf { it.isNotEmpty() }
                ?: return@mapNotNull null
            val displayName = dto.name?.trim()?.takeIf { it.isNotEmpty() } ?: key
            val thumb = StaticCatalogItemDto.normalizeR2MediaUrl(dto.thumbUrl)
                ?: bySeries[key]?.firstOrNull { it.thumbnailUrl.isNotBlank() }?.thumbnailUrl
                ?: bySeries[key]?.firstOrNull()?.imageUrl
                ?: return@mapNotNull null
            val count = dto.count?.takeIf { it > 0 } ?: bySeries[key]?.size ?: 0
            PopularSeriesItem(
                normalizedKey = key,
                displayName = displayName,
                thumbnailUrl = thumb,
                count = count,
            )
        }.distinctBy { it.normalizedKey }.take(maxPopularSeries)

        val popularSeries = if (popularSeriesFromJson.size >= maxPopularSeries) {
            popularSeriesFromJson
        } else {
            val seenKeys = popularSeriesFromJson.map { it.normalizedKey }.toHashSet()
            val supplemental = bySeries.entries
                .asSequence()
                .mapNotNull { (key, list) ->
                    if (key.isEmpty() || list.isEmpty() || key in seenKeys) return@mapNotNull null
                    val displayName = list.first().animeSeries.trim().ifEmpty { key }
                    val thumb = list.firstOrNull { it.thumbnailUrl.isNotBlank() }?.thumbnailUrl
                        ?: list.first().imageUrl
                    PopularSeriesItem(
                        normalizedKey = key,
                        displayName = displayName,
                        thumbnailUrl = thumb,
                        count = list.size,
                    )
                }
                .sortedWith(compareByDescending<PopularSeriesItem> { it.count }.thenBy { it.displayName.lowercase() })
                .take(maxPopularSeries - popularSeriesFromJson.size)
                .toList()
            popularSeriesFromJson + supplemental
        }

        // 2. Featured Carousel: chọn 8 ảnh đại diện từ các series khác nhau
        val featuredCarousel = bySeries.values
            .shuffled(rng)
            .take(8)
            .map { group -> group[rng.nextInt(group.size)] }

        // 3. Popular Tags: lọc stopwords, ưu tiên danh sách có sẵn từ JSON
        val tagCounts = LinkedHashMap<String, Pair<String, Int>>()
        items.forEach { wp ->
            wp.tags.forEach { rawTag ->
                val clean = rawTag.trim().removePrefix("#").trim()
                val lower = clean.lowercase()
                if (lower.length >= 2 && lower !in TAG_STOPWORDS) {
                    val existing = tagCounts[lower]
                    tagCounts[lower] = if (existing == null) clean to 1 else existing.first to (existing.second + 1)
                }
            }
        }
        val popularTagsFromJson = responsePopularTags.asSequence()
            .map { it.trim().removePrefix("#").trim() }
            .filter { tag ->
                val lower = tag.lowercase()
                lower.length >= 2 && lower !in TAG_STOPWORDS
            }
            .distinctBy { it.lowercase() }
            .take(15)
            .map { tag ->
                PopularTagItem(
                    tag = tag,
                    count = tagCounts[tag.lowercase()]?.second ?: 0,
                )
            }
            .toList()

        val popularTags = popularTagsFromJson.ifEmpty {
            tagCounts.values
                .sortedWith(compareByDescending<Pair<String, Int>> { it.second }.thenBy { it.first.lowercase() })
                .take(15)
                .map { (name, count) -> PopularTagItem(tag = name, count = count) }
        }

        // 4. Dynamic Categories: tự sinh từ trường category, sắp xếp giảm dần theo số lượng
        val byCategory = LinkedHashMap<String, MutableList<AppWallpaper>>()
        items.forEach { wp ->
            val rawCat = wp.category.trim().ifEmpty { "Anime" }
            val normCat = rawCat.lowercase()
            byCategory.getOrPut(normCat) { mutableListOf() }.add(wp)
        }
        val dynamicList = byCategory.values
            .map { list ->
                val displayName = list.first().category.trim()
                    .replaceFirstChar { if (it.isLowerCase()) it.titlecase() else it.toString() }
                val cover = list.firstOrNull { it.thumbnailUrl.isNotBlank() }?.thumbnailUrl
                    ?: list.firstOrNull()?.imageUrl
                DynamicCategoryItem(
                    id = displayName.toSearchKey(),
                    name = displayName,
                    count = list.size,
                    coverUrl = cover,
                    isPinned = false,
                )
            }
            .sortedWith(compareByDescending<DynamicCategoryItem> { it.count }.thenBy { it.name.lowercase() })

        val allCategory = DynamicCategoryItem(
            id = "all",
            name = "All",
            count = items.size,
            coverUrl = featuredCarousel.firstOrNull()?.thumbnailUrl ?: items.firstOrNull()?.thumbnailUrl,
            isPinned = true,
        )

        // 5. All Anime Series Collections: gom toàn bộ theo normalizedSeries, lấy 4 ảnh preview, giảm dần theo totalCount
        val preferredSeriesNameByKey = HashMap<String, String>(responsePopularSeries.size)
        responsePopularSeries.forEach { dto ->
            val key = dto.seriesKey?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
                ?: dto.name?.trim()?.toSearchKey()?.takeIf { it.isNotEmpty() }
                ?: return@forEach
            val cleanName = dto.name?.trim()?.takeIf { it.isNotEmpty() } ?: return@forEach
            preferredSeriesNameByKey.putIfAbsent(key, cleanName)
        }
        val majorSeriesCollections = mutableListOf<SeriesCollectionItem>()
        val otherWallpapers = mutableListOf<AppWallpaper>()

        bySeries.entries.forEach { (key, list) ->
            val dedupedSeries = list.distinctBy { wp ->
                wp.thumbnailUrl.trim().lowercase().ifEmpty { wp.imageUrl.trim().lowercase().ifEmpty { wp.id } }
            }
            if (dedupedSeries.isEmpty()) return@forEach
            if (key.isNotEmpty() && dedupedSeries.size >= MIN_SERIES_COUNT_FOR_DIRECTORY) {
                val displayName = preferredSeriesNameByKey[key]
                    ?: dedupedSeries.first().animeSeries.trim().ifEmpty { key }
                majorSeriesCollections.add(
                    SeriesCollectionItem(
                        normalizedKey = key,
                        displayName = displayName,
                        totalCount = dedupedSeries.size,
                        previewWallpapers = dedupedSeries.take(4),
                    ),
                )
            } else {
                otherWallpapers.addAll(dedupedSeries)
            }
        }

        majorSeriesCollections.sortWith(
            compareByDescending<SeriesCollectionItem> { it.totalCount }
                .thenBy { it.displayName.lowercase() },
        )

        val dedupedOtherWallpapers = otherWallpapers.distinctBy { wp ->
            wp.thumbnailUrl.trim().lowercase().ifEmpty { wp.imageUrl.trim().lowercase().ifEmpty { wp.id } }
        }
        val allSeriesCollections = if (dedupedOtherWallpapers.isNotEmpty()) {
            majorSeriesCollections + SeriesCollectionItem(
                normalizedKey = OTHER_SERIES_KEY,
                displayName = "Other",
                totalCount = dedupedOtherWallpapers.size,
                previewWallpapers = dedupedOtherWallpapers.take(4),
            )
        } else {
            majorSeriesCollections
        }

        val orderedSource = dailyInterleavedItems.takeIf { it.size == items.size } ?: items
        val precomputedAiArt = orderedSource.filter(::isAiArtWallpaper)
        val precomputedRating = sortByPopularSeries(orderedSource)
        aiArtItems = precomputedAiArt
        ratingItems = precomputedRating

        val aiArtCoverUrl = precomputedAiArt
            .firstOrNull { wp -> wp.thumbnailUrl.isNotBlank() || wp.imageUrl.isNotBlank() }
            ?.let { it.thumbnailUrl.ifBlank { it.imageUrl } }

        return StaticCatalogFacets(
            featuredCarousel = featuredCarousel,
            popularSeries = popularSeries,
            popularTags = popularTags,
            dynamicCategories = listOf(allCategory) + dynamicList,
            allSeriesCollections = allSeriesCollections,
            totalWallpapers = items.size,
            aiArtCoverUrl = aiArtCoverUrl,
        )
    }

    /**
     * Tìm kiếm siêu nhanh cho 6,167 ảnh trên [Dispatchers.Default] không chạy Regex trên từng item:
     * - Hỗ trợ Color Search qua [ColorBucketMask] bitmask O(1) (`isColorSearch = true`).
     * - Hỗ trợ Multi-token AND (`"solo dark"`, `"one piece dark"`) trực tiếp trên `precomputedSearchKey`.
     * - Ranking: Series (100/95/90) -> Tags (80/70) -> Multi-token AND (65) -> searchKey (60) -> Category (55).
     */
    suspend fun searchRanked(
        rawQuery: String,
        categoryFilter: String? = null,
        isColorSearch: Boolean = false,
        filter: WallpaperFilter = WallpaperFilter(),
    ): List<AppWallpaper> = withContext(Dispatchers.Default) {
        if (memoryItems.isEmpty()) {
            hydrateFromDiskIfNeeded()
        }
        searchRankedInMemory(
            rawQuery = rawQuery,
            categoryFilter = categoryFilter,
            isColorSearch = isColorSearch,
            filter = filter,
        )
    }

    /**
     * Synchronous in-memory search core shared by [searchRanked] and suggestion pre-verification
     * so every autocomplete chip is guaranteed to match the exact active query/filter behavior.
     */
    internal fun searchRankedInMemory(
        rawQuery: String,
        categoryFilter: String? = null,
        isColorSearch: Boolean = false,
        filter: WallpaperFilter = WallpaperFilter(),
        allowSoftFallback: Boolean = true,
    ): List<AppWallpaper> {
        val source = filterByResolution(dailyInterleavedItems.ifEmpty { memoryItems }, filter)
        val catTrimmed = categoryFilter?.trim()?.takeIf {
            it.isNotEmpty() && !it.equals("All", ignoreCase = true)
        }
        val catKey = catTrimmed?.toSearchKey()

        val scoped = if (catTrimmed != null) {
            source.filter { wp ->
                wp.category.equals(catTrimmed, ignoreCase = true) ||
                        (catKey != null && catKey.isNotEmpty() && equalsAlnumNormalized(wp.category, catKey))
            }
        } else {
            source
        }

        val queryTrimmed = sanitizeWallpaperDisplayTitle(rawQuery.trim().removePrefix("#").trim())
        if (queryTrimmed.isEmpty()) {
            return if (catTrimmed != null) {
                val activeSeed = lastInterleaveSeed.takeIf { it != Long.MIN_VALUE } ?: currentLocalEpochDay()
                interleaveBySeriesRoundRobin(scoped, activeSeed)
            } else {
                scoped
            }
        }

        if (isColorSearch) {
            val targetMask = ColorBucketMask.maskForColorQuery(queryTrimmed)
            if (targetMask != 0) {
                return scoped.filter { wp ->
                    val effectiveMask = if (wp.colorMask != 0) {
                        wp.colorMask
                    } else {
                        ColorBucketMask.fromHexAndTone(wp.dominantColor, wp.tone)
                    }
                    (effectiveMask and targetMask) != 0
                }
            }
        }

        val queryLower = queryTrimmed.lowercase()
        val queryKey = queryTrimmed.toSearchKey()
        if (queryKey.isEmpty() && queryLower.isEmpty()) return scoped

        val tokens = queryLower.split(SEARCH_SPLIT_REGEX).filter {
            it.isNotEmpty() && (it.length >= 2 || it.all(Char::isDigit))
        }
        val exactAliases = findExactAnimeSynonymAliases(queryKey)

        fun matchesToken(
            token: String,
            sKey: String,
            titleLower: String,
            titleKey: String,
            rawSearch: String,
            wp: AppWallpaper,
        ): Boolean {
            return rawSearch.contains(token) ||
                    titleLower.contains(token) ||
                    sKey.contains(token) ||
                    titleKey.contains(token) ||
                    wp.tags.any { it.contains(token, ignoreCase = true) }
        }

        val strictMatches = scoped.mapNotNull { wp ->
            val sKey = wp.normalizedSeries.ifEmpty { wp.animeSeries.toSearchKey() }
            val cleanTitle = sanitizeWallpaperDisplayTitle(wp.title)
            val titleLower = cleanTitle.lowercase()
            val titleKey = cleanTitle.toSearchKey()
            val rawSearch = wp.precomputedSearchKey.ifEmpty {
                "${wp.animeSeries.lowercase()} $titleLower ${wp.category.lowercase()} ${wp.tags.joinToString(" ") { it.lowercase() }}"
            }
            val score = when {
                // 1. Khớp Series (ưu tiên cao nhất)
                queryKey.isNotEmpty() && sKey == queryKey -> 100
                queryKey.isNotEmpty() && sKey.startsWith(queryKey) -> 95
                queryKey.isNotEmpty() && sKey.contains(queryKey) -> 90
                // 2. Khớp trực tiếp clean title
                titleLower == queryLower || (queryKey.isNotEmpty() && titleKey == queryKey) -> 88
                titleLower.startsWith(queryLower) || (queryKey.isNotEmpty() && titleKey.startsWith(queryKey)) -> 84
                // 3. Khớp Tags
                wp.tags.any { it.equals(queryLower, ignoreCase = true) } -> 80
                titleLower.contains(queryLower) || (queryKey.isNotEmpty() && titleKey.contains(queryKey)) -> 76
                wp.tags.any { it.contains(queryLower, ignoreCase = true) } -> 70
                // 4. Multi-token AND (ví dụ: "solo dark", "one piece dark")
                tokens.size > 1 && tokens.all { tok -> matchesToken(tok, sKey, titleLower, titleKey, rawSearch, wp) } -> 65
                // 5. Khớp Synonym Anime chuẩn (jjk -> Jujutsu Kaisen, aot -> Attack on Titan, kimetsu -> Demon Slayer, dbz -> Dragon Ball...)
                exactAliases.isNotEmpty() && exactAliases.any { alias ->
                    sKey == alias || sKey.contains(alias) || titleKey.contains(alias) || rawSearch.contains(alias)
                } -> 62
                // 6. Khớp chuỗi trong searchKey (bao gồm series + category + tone + tags)
                rawSearch.contains(queryLower) || (queryKey.isNotEmpty() && rawSearch.contains(queryKey)) -> 60
                // 7. Khớp Category
                wp.category.equals(queryLower, ignoreCase = true) -> 55
                else -> 0
            }
            if (score > 0) wp to score else null
        }
            .sortedByDescending { it.second }
            .map { it.first }

        if (strictMatches.isNotEmpty()) {
            return strictMatches
        }

        // Pass 2a: Loose Anime synonym aliases (chỉ chạy khi Pass 1 trả 0 kết quả)
        val looseAliases = LinkedHashSet<String>()
        looseAliases.addAll(findLooseAnimeSynonymAliases(queryKey))
        for (tok in tokens) {
            if (tok.length >= 2) {
                looseAliases.addAll(findExactAnimeSynonymAliases(tok))
            }
        }
        if (looseAliases.isNotEmpty()) {
            val synonymMatches = scoped.mapNotNull { wp ->
                val sKey = wp.normalizedSeries.ifEmpty { wp.animeSeries.toSearchKey() }
                val cleanTitle = sanitizeWallpaperDisplayTitle(wp.title)
                val titleKey = cleanTitle.toSearchKey()
                val rawSearch = wp.precomputedSearchKey
                val score = when {
                    looseAliases.any { alias -> sKey == alias } -> 75
                    looseAliases.any { alias -> sKey.contains(alias) } -> 68
                    looseAliases.any { alias -> titleKey.contains(alias) || rawSearch.contains(alias) } -> 58
                    else -> 0
                }
                if (score > 0) wp to score else null
            }
                .sortedByDescending { it.second }
                .map { it.first }
            if (synonymMatches.isNotEmpty()) {
                return synonymMatches
            }
        }

        // Pass 2b: Soft OR-scored fallback CHỈ khi multi-token AND trả 0 ảnh VÀ có >= 2 token dài (>= 3 ký tự, không phải stopword)
        if (!allowSoftFallback) {
            return emptyList()
        }
        val longTokens = tokens.filter { it.length >= 3 && it !in TAG_STOPWORDS }.distinct()
        if (longTokens.size < 2) {
            return emptyList()
        }

        return scoped.mapNotNull { wp ->
            val sKey = wp.normalizedSeries.ifEmpty { wp.animeSeries.toSearchKey() }
            val cleanTitle = sanitizeWallpaperDisplayTitle(wp.title)
            val titleLower = cleanTitle.lowercase()
            val titleKey = cleanTitle.toSearchKey()
            val rawSearch = wp.precomputedSearchKey.ifEmpty {
                "${wp.animeSeries.lowercase()} $titleLower ${wp.category.lowercase()} ${wp.tags.joinToString(" ") { it.lowercase() }}"
            }
            var softScore = 0
            for (tok in longTokens) {
                softScore += when {
                    sKey.contains(tok) -> 30
                    titleLower.contains(tok) || titleKey.contains(tok) -> 25
                    wp.tags.any { it.contains(tok, ignoreCase = true) } -> 20
                    rawSearch.contains(tok) -> 15
                    else -> 0
                }
            }
            if (softScore > 0) wp to softScore else null
        }
            .sortedByDescending { it.second }
            .map { it.first }
    }

    /**
     * Lọc toàn bộ ảnh cùng normalizedSeries từ kho tổng cho DetailPreviewScreen (không giới hạn 50 ảnh),
     * lọc trùng và xoay vòng đưa ảnh vừa bấm lên vị trí đầu tiên (index = 0 -> 1/N).
     */
    suspend fun getSeriesWallpapersForDetail(clickedWallpaper: AppWallpaper): SeriesDetailState =
        withContext(Dispatchers.Default) {
            if (memoryItems.isEmpty()) {
                hydrateFromDiskIfNeeded()
            }
            val targetKey = clickedWallpaper.normalizedSeries
                .ifEmpty { clickedWallpaper.animeSeries.toSearchKey() }
            val pool = memoryItems.ifEmpty { dailyInterleavedItems }
            val seenIds = HashSet<String>()
            val seenImages = HashSet<String>()
            val seenThumbs = HashSet<String>()
            val sameSeries = ArrayList<AppWallpaper>()
            for (wp in pool) {
                val key = wp.normalizedSeries.ifEmpty { wp.animeSeries.toSearchKey() }
                if (key != targetKey || key.isEmpty()) continue
                val imgKey = extractMediaDedupKey(wp.imageUrl)
                val thumbKey = extractMediaDedupKey(wp.thumbnailUrl)
                if (wp.id in seenIds) continue
                if (imgKey != null && imgKey in seenImages) continue
                if (thumbKey != null && thumbKey in seenThumbs) continue
                seenIds.add(wp.id)
                if (imgKey != null) seenImages.add(imgKey)
                if (thumbKey != null) seenThumbs.add(thumbKey)
                sameSeries.add(wp)
            }

            val clickedIdx = sameSeries.indexOfFirst { it.id == clickedWallpaper.id }
            val finalItems = if (clickedIdx >= 0) {
                sameSeries.drop(clickedIdx) + sameSeries.take(clickedIdx)
            } else {
                (listOf(clickedWallpaper) + sameSeries).distinctBy { it.id }
            }

            SeriesDetailState(
                seriesName = clickedWallpaper.animeSeries.ifBlank { clickedWallpaper.title },
                normalizedSeries = targetKey,
                fallbackCategory = clickedWallpaper.category.ifBlank { "Anime" },
                items = finalItems,
                initialIndex = 0,
            )
        }

    /**
     * Gom toàn bộ ảnh thuộc các series có < 6 ảnh cho mục "Other" trên DetailPreviewScreen,
     * xoay vòng đưa [clickedWallpaper] lên vị trí đầu tiên (index = 0), gắn sessionId mới và
     * để `seriesName = ""` để Top Bar tự hiển thị đúng tên series gốc của từng ảnh đang xem.
     */
    suspend fun getOtherSeriesWallpapersForDetail(clickedWallpaper: AppWallpaper): SeriesDetailState =
        withContext(Dispatchers.Default) {
            if (memoryItems.isEmpty()) {
                hydrateFromDiskIfNeeded()
            }
            val pool = memoryItems.ifEmpty { dailyInterleavedItems }
            val bySeries = pool.groupBy { it.normalizedSeries.ifEmpty { it.animeSeries.toSearchKey() } }

            val seenIds = HashSet<String>()
            val seenImages = HashSet<String>()
            val seenThumbs = HashSet<String>()
            val otherItems = ArrayList<AppWallpaper>()

            bySeries.entries.forEach { (key, list) ->
                val dedupedSeries = list.distinctBy { wp ->
                    wp.thumbnailUrl.trim().lowercase().ifEmpty { wp.imageUrl.trim().lowercase().ifEmpty { wp.id } }
                }
                if (key.isNotEmpty() && dedupedSeries.size >= MIN_SERIES_COUNT_FOR_DIRECTORY) return@forEach
                for (wp in dedupedSeries) {
                    val imgKey = extractMediaDedupKey(wp.imageUrl)
                    val thumbKey = extractMediaDedupKey(wp.thumbnailUrl)
                    if (wp.id in seenIds) continue
                    if (imgKey != null && imgKey in seenImages) continue
                    if (thumbKey != null && thumbKey in seenThumbs) continue
                    seenIds.add(wp.id)
                    if (imgKey != null) seenImages.add(imgKey)
                    if (thumbKey != null) seenThumbs.add(thumbKey)
                    otherItems.add(wp)
                }
            }

            val clickedIdx = otherItems.indexOfFirst { it.id == clickedWallpaper.id }
            val finalItems = if (clickedIdx >= 0) {
                otherItems.drop(clickedIdx) + otherItems.take(clickedIdx)
            } else {
                (listOf(clickedWallpaper) + otherItems).distinctBy { it.id }
            }

            SeriesDetailState(
                sessionId = System.nanoTime(),
                seriesName = "",
                normalizedSeries = OTHER_SERIES_KEY,
                fallbackCategory = clickedWallpaper.category.ifBlank { "Anime" },
                items = finalItems,
                initialIndex = 0,
            )
        }

    /**
     * Pull-to-refresh trộn mới ngẫu nhiên (dùng seed mới từ clock()).
     */
    suspend fun reshuffleForPullToRefresh(): List<AppWallpaper> = withContext(Dispatchers.Default) {
        if (memoryItems.isEmpty()) return@withContext emptyList()
        val newSeed = clock() + (++refreshShuffleCounter * 7919L)
        val interleaved = interleaveBySeriesRoundRobin(memoryItems, newSeed)
        dailyInterleavedItems = interleaved
        aiArtItems = interleaved.filter(::isAiArtWallpaper)
        ratingItems = sortByPopularSeries(interleaved)
        lastInterleaveSeed = newSeed
        _catalogUpdates.value = interleaved
        interleaved
    }

    private suspend fun resolveFilteredPool(
        query: String,
        categoryFilter: String?,
        tagFilter: String?,
        isColorSearch: Boolean,
        filter: WallpaperFilter,
    ): List<AppWallpaper> {
        val cleanCategory = categoryFilter?.trim()?.takeIf {
            it.isNotEmpty() && !it.equals("All", ignoreCase = true)
        }
        val cleanTag = tagFilter?.trim()?.removePrefix("#")?.trim()?.takeIf { it.isNotEmpty() }
        val cleanQuery = query.trim().takeIf {
            it.isNotEmpty() && !it.equals(WallpaperRepository.HOME_TRENDING_KEY, ignoreCase = true)
        }

        if (cleanCategory == null && cleanTag == null && cleanQuery == null) {
            return filterByResolution(dailyInterleavedItems.ifEmpty { memoryItems }, filter)
        }

        val effectiveQuery = when {
            cleanTag != null -> cleanTag
            cleanQuery != null -> cleanQuery
            else -> ""
        }
        val effectiveColorSearch = isColorSearch && cleanTag == null && cleanQuery != null

        return searchRanked(
            rawQuery = effectiveQuery,
            categoryFilter = cleanCategory,
            isColorSearch = effectiveColorSearch,
            filter = filter,
        )
    }

    private fun inferSeriesFromR2Url(url: String): String? {
        val marker = "/wallpapers/"
        val start = url.indexOf(marker, ignoreCase = true)
        if (start < 0) return null
        val after = url.substring(start + marker.length)
        val folder = after.substringBefore('/', missingDelimiterValue = "").trim()
        if (folder.isEmpty() || folder.contains('.')) return null
        return folder.split('_', '-')
            .filter { it.isNotBlank() }
            .joinToString(" ") { word ->
                word.replaceFirstChar { ch -> if (ch.isLowerCase()) ch.titlecase() else ch.toString() }
            }
            .takeIf { it.isNotBlank() }
    }

    private fun slicePage(
        sourceItems: List<AppWallpaper>,
        filter: WallpaperFilter,
        page: Int,
        pageSize: Int,
        isFromCache: Boolean,
    ): StaticCatalogPageResult {
        val filtered = filterByResolution(sourceItems, filter)
        return slicePreFilteredPage(filtered, page, pageSize, isFromCache)
    }

    private fun slicePreFilteredPage(
        filtered: List<AppWallpaper>,
        page: Int,
        pageSize: Int,
        isFromCache: Boolean,
    ): StaticCatalogPageResult {
        if (filtered.isEmpty()) {
            return StaticCatalogPageResult(
                items = emptyList(),
                totalCount = 0,
                pageCount = 0,
                isFromCache = isFromCache,
                isBeyondCatalog = false,
            )
        }

        val safePageSize = pageSize.coerceAtLeast(1)
        val totalPages = (filtered.size + safePageSize - 1) / safePageSize
        val start = ((page - 1).coerceAtLeast(0)) * safePageSize
        if (start >= filtered.size) {
            return StaticCatalogPageResult(
                items = emptyList(),
                totalCount = filtered.size,
                pageCount = totalPages,
                isFromCache = isFromCache,
                isBeyondCatalog = true,
            )
        }

        val end = (start + safePageSize).coerceAtMost(filtered.size)
        return StaticCatalogPageResult(
            items = filtered.subList(start, end).toList(),
            totalCount = filtered.size,
            pageCount = totalPages,
            isFromCache = isFromCache,
            isBeyondCatalog = false,
        )
    }

    private fun filterByResolution(
        items: List<AppWallpaper>,
        filter: WallpaperFilter,
    ): List<AppWallpaper> {
        return when (filter.resolution) {
            ResolutionTier.ALL,
            ResolutionTier.FHD_1080P,
                -> items

            ResolutionTier.QHD_2K -> items.filter { wp ->
                maxOf(wp.width, wp.height) >= 2560 || minOf(wp.width, wp.height) >= 1440
            }

            ResolutionTier.UHD_4K -> items.filter { wp ->
                maxOf(wp.width, wp.height) >= 3840 || minOf(wp.width, wp.height) >= 2160
            }
        }
    }
}
