package com.example.data.repository

import android.util.Log
import com.example.core.util.UserFacingErrorMapper
import com.example.data.local.FileWallpaperLocalCache
import com.example.data.local.InMemoryWallpaperLocalCache
import com.example.data.local.WallpaperLocalCache
import com.example.data.remote.NetworkModule
import com.kuroanimelivewallpapers.app.BuildConfig
import com.example.domain.model.DoubleCatalogResponse
import com.example.domain.model.DoubleFilterMode
import com.example.domain.model.DoubleWallpaperDto
import com.example.domain.model.DoubleWallpaperItem
import com.example.domain.model.LiveSearchSuggestion
import com.example.domain.model.SearchSuggestionType
import com.example.domain.model.currentLocalEpochDay
import com.example.domain.model.sanitizeWallpaperDisplayTitle
import com.example.domain.model.toSearchKey
import com.squareup.moshi.Moshi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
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
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.random.Random

/**
 * Manages the real Double Wallpapers catalog (`double_wallpapers_v1.json`, 204+ pairs) from:
 * - Primary CDN: jsDelivr
 * - Failover Raw: GitHub Raw (auto-triggered on HTTP failure or non-JSON HTML error bodies)
 *
 * Uses internal file caching (`double_catalog_cache_v1.json`) streamed via Okio
 * `file.source().buffer()` + Moshi KSP codegen, guarded by `hydrationMutex` + 6h TTL so
 * subsequent launches hydrate in <100ms, and precomputes [popularItems] and [bestItems]
 * on `Dispatchers.Default`.
 */
class DoubleWallpaperRepository(
    private val localCache: WallpaperLocalCache = InMemoryWallpaperLocalCache(),
    private val okHttpClient: OkHttpClient = defaultFastDoubleClient(),
    private val clock: () -> Long = { System.currentTimeMillis() },
) {
    constructor(
        cacheFile: File,
        okHttpClient: OkHttpClient = defaultFastDoubleClient(),
        clock: () -> Long = { System.currentTimeMillis() },
    ) : this(
        localCache = FileWallpaperLocalCache(cacheFile, clock),
        okHttpClient = okHttpClient,
        clock = clock,
    )

    companion object {
        private const val TAG = "DoubleWallpaperRepo"
        const val CDN_URL =
            "https://cdn.jsdelivr.net/gh/datdam2407/kuro-wallpaper-data@main/double_wallpapers_v1.json"
        const val FALLBACK_URL =
            "https://raw.githubusercontent.com/datdam2407/kuro-wallpaper-data/main/double_wallpapers_v1.json"
        const val DEFAULT_DISK_CACHE_FILE_NAME = "double_catalog_cache_v1.json"
        const val CATALOG_FRESH_TTL_MS = 6L * 60L * 60L * 1000L // 6 hours
        private val TOKEN_SPLIT_REGEX = Regex("\\s+")

        private val moshi: Moshi by lazy { Moshi.Builder().build() }
        private val responseAdapter by lazy { moshi.adapter(DoubleCatalogResponse::class.java) }

        fun defaultFastDoubleClient(): OkHttpClient {
            return OkHttpClient.Builder()
                .dns(NetworkModule.Ipv4PreferredDns)
                .connectionSpecs(NetworkModule.tlsConnectionSpecs)
                .connectTimeout(5L, TimeUnit.SECONDS)
                .readTimeout(12L, TimeUnit.SECONDS)
                .writeTimeout(10L, TimeUnit.SECONDS)
                .followRedirects(true)
                .followSslRedirects(true)
                .retryOnConnectionFailure(true)
                .build()
        }

        private fun normalizedMediaFileKey(url: String): String {
            return url.trim()
                .substringBefore('?')
                .substringBefore('#')
                .lowercase()
                .substringAfterLast('/')
        }

        private val bestComparator = Comparator<DoubleWallpaperItem> { a, b ->
            val aDark = if (a.tone.equals("dark", ignoreCase = true)) 0 else 1
            val bDark = if (b.tone.equals("dark", ignoreCase = true)) 0 else 1
            if (aDark != bDark) return@Comparator aDark - bDark

            val sizeCmp = b.sizeMb.compareTo(a.sizeMb)
            if (sizeCmp != 0) return@Comparator sizeCmp

            val aPixels = a.width.toLong() * a.height.toLong()
            val bPixels = b.width.toLong() * b.height.toLong()
            val pixelCmp = bPixels.compareTo(aPixels)
            if (pixelCmp != 0) return@Comparator pixelCmp

            a.id.compareTo(b.id)
        }
    }

    private val hydrationMutex = Mutex()
    private val fetchMutex = Mutex()

    @Volatile
    private var isDiskHydrated: Boolean = false

    @Volatile
    private var lastFetchedAtMs: Long = Long.MIN_VALUE

    @Volatile
    private var rawItems: List<DoubleWallpaperItem> = emptyList()

    private val _popularItems = MutableStateFlow<List<DoubleWallpaperItem>>(emptyList())
    val popularItems: StateFlow<List<DoubleWallpaperItem>> = _popularItems.asStateFlow()

    private val _bestItems = MutableStateFlow<List<DoubleWallpaperItem>>(emptyList())
    val bestItems: StateFlow<List<DoubleWallpaperItem>> = _bestItems.asStateFlow()

    private val _isLoading = MutableStateFlow(false)
    val isLoading: StateFlow<Boolean> = _isLoading.asStateFlow()

    private val _errorMessage = MutableStateFlow<String?>(null)
    val errorMessage: StateFlow<String?> = _errorMessage.asStateFlow()

    val hasItemsInMemory: Boolean
        get() = rawItems.isNotEmpty()

    fun getItemsForMode(mode: DoubleFilterMode): List<DoubleWallpaperItem> = when (mode) {
        DoubleFilterMode.POPULAR -> _popularItems.value
        DoubleFilterMode.BEST -> _bestItems.value
    }

    fun findById(id: String): DoubleWallpaperItem? {
        return rawItems.firstOrNull { it.id == id }
    }

    /**
     * Scans only the in-memory `double_wallpapers_v1.json` catalog for title autocomplete
     * suggestions (`startsWith` ranked ahead of `contains`, normalized via [toSearchKey]).
     */
    fun getSearchSuggestions(
        rawInput: String,
        limit: Int = 8,
    ): List<LiveSearchSuggestion> {
        val cleaned = sanitizeWallpaperDisplayTitle(rawInput.trim().removePrefix("#").trim())
        if (cleaned.isEmpty() || limit <= 0) return emptyList()
        val source = rawItems
        if (source.isEmpty()) return emptyList()

        val queryLower = cleaned.lowercase()
        val queryKey = cleaned.toSearchKey()
        val seenTitles = HashSet<String>()
        val startsWithMatches = ArrayList<LiveSearchSuggestion>()
        val containsMatches = ArrayList<LiveSearchSuggestion>()

        for (item in source) {
            val title = sanitizeWallpaperDisplayTitle(item.title)
            if (title.isEmpty()) continue
            val titleLower = title.lowercase()
            if (titleLower in seenTitles) continue
            val titleKey = title.toSearchKey()

            val isStartsWith = titleLower.startsWith(queryLower) ||
                    (queryKey.isNotEmpty() && titleKey.startsWith(queryKey))
            val isContains = !isStartsWith && (
                    titleLower.contains(queryLower) ||
                            (queryKey.isNotEmpty() && titleKey.contains(queryKey))
                    )
            if (!isStartsWith && !isContains) continue

            seenTitles.add(titleLower)
            val suggestion = LiveSearchSuggestion(
                label = title,
                query = title,
                type = SearchSuggestionType.TITLE,
                count = 1,
            )
            if (isStartsWith) {
                startsWithMatches.add(suggestion)
            } else {
                containsMatches.add(suggestion)
            }
        }

        val combined = ArrayList<LiveSearchSuggestion>(minOf(limit, startsWithMatches.size + containsMatches.size))
        for (item in startsWithMatches) {
            if (combined.size >= limit) break
            combined.add(item)
        }
        for (item in containsMatches) {
            if (combined.size >= limit) break
            combined.add(item)
        }
        return combined
    }

    /**
     * Filters the precomputed [popularItems] or [bestItems] directly in RAM by `title`
     * (supporting multi-token AND + [toSearchKey]). When [titleOnly] is true (used by
     * HomeScreen's isolated Double tab), matches strictly against `title` only.
     */
    fun searchDoubleWallpapers(
        rawQuery: String,
        mode: DoubleFilterMode,
        titleOnly: Boolean = false,
    ): List<DoubleWallpaperItem> {
        val source = getItemsForMode(mode)
        val cleaned = sanitizeWallpaperDisplayTitle(rawQuery.trim().removePrefix("#").trim())
        if (cleaned.isEmpty() || source.isEmpty()) return source

        val tokens = cleaned.split(TOKEN_SPLIT_REGEX)
            .map { it.trim() }
            .filter { it.isNotEmpty() }
        if (tokens.isEmpty()) return source

        return source.filter { item ->
            val cleanTitle = sanitizeWallpaperDisplayTitle(item.title)
            val titleLower = cleanTitle.lowercase()
            val titleKey = cleanTitle.toSearchKey()
            val toneLower = if (titleOnly) "" else item.tone?.trim()?.lowercase().orEmpty()
            tokens.all { token ->
                val tokenLower = token.lowercase()
                val tokenKey = token.toSearchKey()
                titleLower.contains(tokenLower) ||
                        (tokenKey.isNotEmpty() && titleKey.contains(tokenKey)) ||
                        (!titleOnly && toneLower.isNotEmpty() && (toneLower == tokenLower || toneLower.contains(tokenLower)))
            }
        }
    }

    fun prefetchCatalog(scope: CoroutineScope) {
        scope.launch(Dispatchers.IO) {
            hydrateFromDiskIfNeeded()
            if (isCacheFresh() && hasItemsInMemory) {
                return@launch
            }
            loadDoubleWallpapers(forceRefresh = false)
        }
    }

    /**
     * Hydrates the cached catalog file from internal storage using Okio [BufferedSource]
     * (`file.source().buffer()`) + Moshi codegen without allocating a large intermediate String.
     * Protected by [hydrationMutex] to avoid startup race conditions.
     */
    suspend fun hydrateFromDiskIfNeeded(): Boolean = withContext(Dispatchers.IO) {
        if (isDiskHydrated && rawItems.isNotEmpty()) return@withContext true
        hydrationMutex.withLock {
            if (isDiskHydrated && rawItems.isNotEmpty()) return@withLock true
            val parsed: List<DoubleWallpaperItem> = try {
                val bufferedSource = localCache.openBufferedSource()
                if (bufferedSource != null) {
                    parseFromBufferedSource(bufferedSource)
                } else {
                    val rawJson = localCache.getJson()
                    if (!rawJson.isNullOrBlank()) parseJson(rawJson) else emptyList()
                }
            } catch (err: Exception) {
                if (err is CancellationException) throw err
                if (BuildConfig.DEBUG) {
                    runCatching { Log.w(TAG, "Failed to hydrate double catalog from disk cache: ${err.message}") }
                }
                emptyList()
            }

            isDiskHydrated = true
            if (parsed.isNotEmpty()) {
                val cachedAt = runCatching { localCache.getLastUpdatedAtMs() }.getOrDefault(Long.MIN_VALUE)
                if (cachedAt > 0L) {
                    lastFetchedAtMs = cachedAt
                }
                publishComputedLists(parsed, randomSeed = currentLocalEpochDay())
                _errorMessage.value = null
                true
            } else {
                false
            }
        }
    }

    /**
     * Loads the Double Wallpapers catalog from disk cache (if fresh & not [forceRefresh]) or
     * fetches from jsDelivr CDN with automatic failover to GitHub Raw.
     */
    suspend fun loadDoubleWallpapers(
        forceRefresh: Boolean = false,
    ): List<DoubleWallpaperItem> = withContext(Dispatchers.IO) {
        if (!forceRefresh) {
            hydrateFromDiskIfNeeded()
            if (rawItems.isNotEmpty() && isCacheFresh()) {
                return@withContext _popularItems.value
            }
        }

        fetchMutex.withLock {
            if (!forceRefresh && rawItems.isNotEmpty() && isCacheFresh()) {
                return@withLock _popularItems.value
            }

            if (rawItems.isEmpty()) {
                _isLoading.value = true
            }
            try {
                val (parsedRemote, fetchError) = fetchRemoteCatalogWithError(forceRefresh = forceRefresh)
                if (!parsedRemote.isNullOrEmpty()) {
                    lastFetchedAtMs = clock()
                    isDiskHydrated = true
                    publishComputedLists(parsedRemote, randomSeed = currentLocalEpochDay())
                    _errorMessage.value = null
                    return@withLock _popularItems.value
                }
                if (rawItems.isEmpty()) {
                    _errorMessage.value = if (fetchError != null) {
                        UserFacingErrorMapper.mapThrowable(
                            throwable = fetchError,
                            tag = TAG,
                            debugContext = "loadDoubleWallpapers",
                        )
                    } else {
                        UserFacingErrorMapper.GENERIC_WALLPAPER_ERROR
                    }
                }
                _popularItems.value
            } finally {
                _isLoading.value = false
            }
        }
    }

    internal fun isCacheFresh(nowMs: Long = clock()): Boolean {
        val fetched = lastFetchedAtMs
        return fetched != Long.MIN_VALUE && (nowMs - fetched) in 0L until CATALOG_FRESH_TTL_MS
    }

    private suspend fun publishComputedLists(
        items: List<DoubleWallpaperItem>,
        randomSeed: Long,
    ) {
        val (popular, best) = withContext(Dispatchers.Default) {
            val shuffledPopular = items.shuffled(Random(randomSeed))
            val sortedBest = items.sortedWith(bestComparator)
            shuffledPopular to sortedBest
        }
        rawItems = items
        _popularItems.value = popular
        _bestItems.value = best
    }

    private suspend fun fetchRemoteCatalogWithError(
        forceRefresh: Boolean,
    ): Pair<List<DoubleWallpaperItem>?, Throwable?> {
        var lastErr: Throwable? = null
        val primary = runCatching {
            executeStreamedCatalogRequest(url = CDN_URL, forceNetwork = forceRefresh)
        }.onFailure { err ->
            if (err is CancellationException) throw err
            lastErr = err
            if (BuildConfig.DEBUG) {
                runCatching { Log.w(TAG, "Double catalog CDN failed (${err.message}); failing over to GitHub Raw") }
            }
        }.getOrNull()
        if (!primary.isNullOrEmpty()) return primary to null

        val fallbackUrl = if (forceRefresh) "FALLBACKURL?t={clock()}" else FALLBACK_URL
        val fallback = runCatching {
            executeStreamedCatalogRequest(url = fallbackUrl, forceNetwork = forceRefresh)
        }.onFailure { err ->
            if (err is CancellationException) throw err
            lastErr = err
            if (BuildConfig.DEBUG) {
                runCatching { Log.w(TAG, "Double catalog GitHub Raw failed (${err.message})") }
            }
        }.getOrNull()
        return if (!fallback.isNullOrEmpty()) fallback to null else null to lastErr
    }

    private suspend fun executeStreamedCatalogRequest(
        url: String,
        forceNetwork: Boolean,
    ): List<DoubleWallpaperItem> {
        val requestBuilder = Request.Builder()
            .url(url)
            .header("Accept", "application/json")
            .get()
        if (forceNetwork) {
            requestBuilder.cacheControl(CacheControl.FORCE_NETWORK)
        }
        okHttpClient.newCall(requestBuilder.build()).execute().use { response ->
            if (!response.isSuccessful) {
                throw IOException("HTTP ${response.code} for $url")
            }
            val body = response.body
                ?: throw IOException("Empty response body for $url")
            return localCache.saveFromBufferedSourceValidated(body.source()) { buffered ->
                parseFromBufferedSource(buffered).takeIf { it.isNotEmpty() }
            } ?: throw IOException("Non-JSON or empty response body for $url")
        }
    }

    private fun parseFromBufferedSource(source: BufferedSource): List<DoubleWallpaperItem> {
        val response = source.use { buffered ->
            runCatching { responseAdapter.fromJson(buffered) }.getOrNull()
        } ?: return emptyList()
        return mapDtosToDeduplicatedItems(response.resolvedItems)
    }

    internal fun parseJson(rawJson: String): List<DoubleWallpaperItem> {
        if (!rawJson.trimStart().startsWith("{")) return emptyList()
        val response = runCatching { responseAdapter.fromJson(rawJson) }.getOrNull() ?: return emptyList()
        return mapDtosToDeduplicatedItems(response.resolvedItems)
    }

    private fun mapDtosToDeduplicatedItems(dtos: List<DoubleWallpaperDto>): List<DoubleWallpaperItem> {
        if (dtos.isEmpty()) return emptyList()
        val seenIds = HashSet<String>(dtos.size)
        val seenLockFiles = HashSet<String>(dtos.size)
        val result = ArrayList<DoubleWallpaperItem>(dtos.size)

        dtos.forEachIndexed { index, dto ->
            val item = dto.toDomain(index + 1) ?: return@forEachIndexed
            if (!seenIds.add(item.id)) return@forEachIndexed
            val lockFileKey = normalizedMediaFileKey(item.lockFullUrl)
            if (lockFileKey.isNotEmpty() && !seenLockFiles.add(lockFileKey)) return@forEachIndexed
            result.add(item)
        }
        return result
    }
}
