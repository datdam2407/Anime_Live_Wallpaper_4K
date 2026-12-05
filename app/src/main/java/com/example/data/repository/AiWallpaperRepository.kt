package com.example.data.repository

import android.util.Log
import com.example.core.util.UserFacingErrorMapper
import com.example.data.local.FileWallpaperLocalCache
import com.example.data.local.InMemoryWallpaperLocalCache
import com.example.data.local.WallpaperLocalCache
import com.example.data.remote.NetworkModule
import com.example.domain.model.AiCatalogResponse
import com.example.domain.model.AiWallpaperDto
import com.example.domain.model.AppWallpaper
import com.example.domain.model.LiveSearchSuggestion
import com.example.domain.model.SearchSuggestionType
import com.example.domain.model.extractRecurringTitleKeywords
import com.example.domain.model.sanitizeWallpaperDisplayTitle
import com.example.domain.model.toSearchKey
import com.kuroanimelivewallpapers.app.BuildConfig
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

/**
 * Manages the dedicated AI Art Wallpapers catalog (`ai_wallpapers_v1.json`) from:
 * - Primary CDN: jsDelivr
 * - Failover Raw: GitHub Raw (auto-triggered on HTTP failure or non-JSON HTML body)
 *
 * Uses internal file caching (`ai_catalog_cache_v1.json`, 6-hour TTL) streamed via Okio
 * `file.source().buffer()` + Moshi KSP codegen, protected by [hydrationMutex] and [fetchMutex].
 */
class AiWallpaperRepository(
    private val localCache: WallpaperLocalCache = InMemoryWallpaperLocalCache(),
    private val okHttpClient: OkHttpClient = defaultFastAiClient(),
    private val clock: () -> Long = { System.currentTimeMillis() },
) {
    constructor(
        cacheFile: File,
        okHttpClient: OkHttpClient = defaultFastAiClient(),
        clock: () -> Long = { System.currentTimeMillis() },
    ) : this(
        localCache = FileWallpaperLocalCache(cacheFile, clock),
        okHttpClient = okHttpClient,
        clock = clock,
    )

    companion object {
        private const val TAG = "AiWallpaperRepo"
        const val CDN_URL =
            "https://cdn.jsdelivr.net/gh/datdam2407/kuro-wallpaper-data@main/ai_wallpapers_v1.json"
        const val FALLBACK_URL =
            "https://raw.githubusercontent.com/datdam2407/kuro-wallpaper-data/main/ai_wallpapers_v1.json"
        const val DEFAULT_DISK_CACHE_FILE_NAME = "ai_catalog_cache_v1.json"
        const val CATALOG_FRESH_TTL_MS = 6L * 60L * 60L * 1000L // 6 hours
        private val TOKEN_SPLIT_REGEX = Regex("[^a-z0-9]+")

        private val moshi: Moshi by lazy { Moshi.Builder().build() }
        private val responseAdapter by lazy { moshi.adapter(AiCatalogResponse::class.java) }

        fun defaultFastAiClient(): OkHttpClient {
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

        internal fun extractUrlFileHashKey(url: String?): String? {
            val clean = url?.trim()?.substringBefore('?')?.substringBefore('#')?.trimEnd('/') ?: return null
            if (clean.isEmpty()) return null
            val fileName = clean.substringAfterLast('/').trim().lowercase()
            if (fileName.isEmpty()) return null
            val baseName = fileName.substringBeforeLast('.', fileName).trim()
            return baseName.ifEmpty { fileName }
        }
    }

    private val hydrationMutex = Mutex()
    private val fetchMutex = Mutex()

    @Volatile
    private var isDiskHydrated: Boolean = false

    @Volatile
    private var lastFetchedAtMs: Long = Long.MIN_VALUE

    @Volatile
    private var rawItems: List<AppWallpaper> = emptyList()

    private val _items = MutableStateFlow<List<AppWallpaper>>(emptyList())
    val items: StateFlow<List<AppWallpaper>> = _items.asStateFlow()

    private val _isLoading = MutableStateFlow(false)
    val isLoading: StateFlow<Boolean> = _isLoading.asStateFlow()

    private val _errorMessage = MutableStateFlow<String?>(null)
    val errorMessage: StateFlow<String?> = _errorMessage.asStateFlow()

    val hasItemsInMemory: Boolean
        get() = rawItems.isNotEmpty()

    fun getCachedWallpapers(): List<AppWallpaper> = rawItems

    fun findById(id: String): AppWallpaper? = rawItems.firstOrNull { it.id == id }

    /**
     * Returns in-memory AI Art wallpapers immediately when available and fresh,
     * or hydrates from disk / fetches from CDN otherwise.
     */
    suspend fun getAiWallpapers(
        forceRefresh: Boolean = false,
    ): List<AppWallpaper> = withContext(Dispatchers.IO) {
        if (!forceRefresh) {
            if (rawItems.isNotEmpty() && isCacheFresh()) {
                return@withContext rawItems
            }
            hydrateFromDiskIfNeeded()
            if (rawItems.isNotEmpty() && isCacheFresh()) {
                return@withContext rawItems
            }
        }

        fetchMutex.withLock {
            if (!forceRefresh && rawItems.isNotEmpty() && isCacheFresh()) {
                return@withLock rawItems
            }

            _isLoading.value = true
            try {
                val (parsedRemote, fetchError) = fetchRemoteCatalogWithError(forceRefresh = forceRefresh)
                if (!parsedRemote.isNullOrEmpty()) {
                    lastFetchedAtMs = clock()
                    isDiskHydrated = true
                    rawItems = parsedRemote
                    _items.value = parsedRemote
                    _errorMessage.value = null
                    return@withLock parsedRemote
                }
                if (fetchError != null) {
                    _errorMessage.value = UserFacingErrorMapper.mapThrowable(
                        throwable = fetchError,
                        tag = TAG,
                        debugContext = "getAiWallpapers",
                    )
                } else if (rawItems.isEmpty()) {
                    _errorMessage.value = UserFacingErrorMapper.GENERIC_WALLPAPER_ERROR
                }
                rawItems
            } finally {
                _isLoading.value = false
            }
        }
    }

    /**
     * Autocomplete suggestions strictly over the in-memory `ai_wallpapers_v1.json` list,
     * scanning sanitized titles, recurring meaningful title keywords, and `tone`,
     * prioritizing `startsWith` ahead of `contains`.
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
        val seenTagKeys = HashSet<String>()
        val titleStartsWith = ArrayList<LiveSearchSuggestion>()
        val titleContains = ArrayList<LiveSearchSuggestion>()
        val toneCounts = LinkedHashMap<String, Int>()

        for (item in source) {
            val tone = item.tone?.trim()?.lowercase().orEmpty()
            if (tone.isNotEmpty()) {
                toneCounts[tone] = (toneCounts[tone] ?: 0) + 1
            }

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
                titleStartsWith.add(suggestion)
            } else {
                titleContains.add(suggestion)
            }
        }

        // Recurring meaningful keywords extracted from AI wallpaper titles
        val keywordStartsWith = ArrayList<LiveSearchSuggestion>()
        val keywordContains = ArrayList<LiveSearchSuggestion>()
        val recurringKeywords = extractRecurringTitleKeywords(
            titles = source.map { it.title },
            minLength = 3,
            minFrequency = 2,
        )
        for ((keyword, count) in recurringKeywords) {
            val kwKey = keyword.toSearchKey()
            val isStartsWith = keyword.startsWith(queryLower) ||
                    (queryKey.isNotEmpty() && kwKey.startsWith(queryKey))
            val isContains = !isStartsWith && (
                    keyword.contains(queryLower) ||
                            (queryKey.isNotEmpty() && kwKey.contains(queryKey))
                    )
            if (!isStartsWith && !isContains) continue
            if (!seenTagKeys.add(keyword)) continue
            val suggestion = LiveSearchSuggestion(
                label = "#$keyword",
                query = keyword,
                type = SearchSuggestionType.TAG,
                count = count,
            )
            if (isStartsWith) keywordStartsWith.add(suggestion) else keywordContains.add(suggestion)
        }

        val toneStartsWith = ArrayList<LiveSearchSuggestion>()
        val toneContains = ArrayList<LiveSearchSuggestion>()
        for ((tone, count) in toneCounts) {
            val toneKey = tone.toSearchKey()
            val isStartsWith = tone.startsWith(queryLower) ||
                    (queryKey.isNotEmpty() && toneKey.startsWith(queryKey))
            val isContains = !isStartsWith && (
                    tone.contains(queryLower) ||
                            (queryKey.isNotEmpty() && toneKey.contains(queryKey))
                    )
            if (!isStartsWith && !isContains) continue
            if (!seenTagKeys.add(tone)) continue
            val displayTone = tone.replaceFirstChar { it.uppercaseChar() }
            val suggestion = LiveSearchSuggestion(
                label = displayTone,
                query = tone,
                type = SearchSuggestionType.TAG,
                count = count,
            )
            if (isStartsWith) toneStartsWith.add(suggestion) else toneContains.add(suggestion)
        }

        val combined = ArrayList<LiveSearchSuggestion>(limit)
        fun appendAll(list: List<LiveSearchSuggestion>) {
            for (suggestion in list) {
                if (combined.size >= limit) return
                combined.add(suggestion)
            }
        }
        appendAll(titleStartsWith)
        appendAll(keywordStartsWith)
        appendAll(toneStartsWith)
        appendAll(titleContains)
        appendAll(keywordContains)
        appendAll(toneContains)
        return combined
    }

    /**
     * Filters in-memory AI Art wallpapers by sanitized `title`, `tone`, `category` (`ai`, `ai art`),
     * `precomputedSearchKey`, and [ColorBucketMask] derived from `dominantColor` + `tone`
     * using multi-token AND + [toSearchKey]. Intended to run on [Dispatchers.Default].
     */
    fun searchAiWallpapers(rawQuery: String): List<AppWallpaper> {
        val cleaned = sanitizeWallpaperDisplayTitle(rawQuery.trim().removePrefix("#").trim())
        val source = rawItems
        if (cleaned.isEmpty() || source.isEmpty()) return source

        val fullLower = cleaned.lowercase()
        val fullColorMask = ColorBucketMask.maskForColorQuery(fullLower)
        val tokens = fullLower.split(TOKEN_SPLIT_REGEX)
            .filter { it.isNotEmpty() }
        if (tokens.isEmpty()) return source

        return source.filter { item ->
            val cleanTitle = sanitizeWallpaperDisplayTitle(item.title)
            val titleLower = cleanTitle.lowercase()
            val titleKey = cleanTitle.toSearchKey()
            val categoryLower = item.category.trim().lowercase().ifEmpty { "ai art" }
            val categoryKey = categoryLower.toSearchKey()
            val toneLower = item.tone?.trim()?.lowercase().orEmpty()
            val toneKey = item.tone?.toSearchKey().orEmpty()
            val precomputed = item.precomputedSearchKey
            val itemColorMask = if (item.colorMask != 0) {
                item.colorMask
            } else {
                ColorBucketMask.fromHexAndTone(item.dominantColor, item.tone)
            }

            if (fullColorMask != 0 && (itemColorMask and fullColorMask) != 0) {
                return@filter true
            }

            tokens.all { tokenLower ->
                val tokenKey = tokenLower.toSearchKey()
                val tokenColorMask = ColorBucketMask.maskForColorQuery(tokenLower)
                titleLower.contains(tokenLower) ||
                        toneLower.contains(tokenLower) ||
                        categoryLower.contains(tokenLower) ||
                        tokenLower == "ai" ||
                        precomputed.contains(tokenLower) ||
                        (tokenColorMask != 0 && (itemColorMask and tokenColorMask) != 0) ||
                        (tokenKey.isNotEmpty() && (
                                titleKey.contains(tokenKey) ||
                                        toneKey.contains(tokenKey) ||
                                        categoryKey.contains(tokenKey) ||
                                        tokenKey == "aiart" ||
                                        precomputed.contains(tokenKey)
                                ))
            }
        }.distinctBy { it.id }
    }

    fun prefetchCatalog(scope: CoroutineScope) {
        scope.launch(Dispatchers.IO) {
            hydrateFromDiskIfNeeded()
            if (isCacheFresh() && hasItemsInMemory) {
                return@launch
            }
            getAiWallpapers(forceRefresh = false)
        }
    }

    suspend fun hydrateFromDiskIfNeeded(): Boolean = withContext(Dispatchers.IO) {
        if (isDiskHydrated && rawItems.isNotEmpty()) return@withContext true
        hydrationMutex.withLock {
            if (isDiskHydrated && rawItems.isNotEmpty()) return@withLock true
            val parsed: List<AppWallpaper> = try {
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
                    runCatching { Log.w(TAG, "Failed to hydrate AI Art catalog from disk cache: ${err.message}") }
                }
                emptyList()
            }

            isDiskHydrated = true
            if (parsed.isNotEmpty()) {
                val cachedAt = runCatching { localCache.getLastUpdatedAtMs() }.getOrDefault(Long.MIN_VALUE)
                if (cachedAt > 0L) {
                    lastFetchedAtMs = cachedAt
                }
                rawItems = parsed
                _items.value = parsed
                _errorMessage.value = null
                true
            } else {
                false
            }
        }
    }

    internal fun isCacheFresh(nowMs: Long = clock()): Boolean {
        val fetched = lastFetchedAtMs
        return fetched != Long.MIN_VALUE && (nowMs - fetched) in 0L until CATALOG_FRESH_TTL_MS
    }

    private suspend fun fetchRemoteCatalogWithError(
        forceRefresh: Boolean,
    ): Pair<List<AppWallpaper>?, Throwable?> {
        var lastErr: Throwable? = null
        val primary = runCatching {
            executeStreamedCatalogRequest(url = CDN_URL, forceNetwork = forceRefresh)
        }.onFailure { err ->
            if (err is CancellationException) throw err
            lastErr = err
            if (BuildConfig.DEBUG) {
                runCatching { Log.w(TAG, "AI Art catalog CDN failed (${err.message}); failing over to GitHub Raw") }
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
                runCatching { Log.w(TAG, "AI Art catalog GitHub Raw failed (${err.message})") }
            }
        }.getOrNull()
        return if (!fallback.isNullOrEmpty()) fallback to null else null to lastErr
    }

    private suspend fun executeStreamedCatalogRequest(
        url: String,
        forceNetwork: Boolean,
    ): List<AppWallpaper> {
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

    private fun parseFromBufferedSource(source: BufferedSource): List<AppWallpaper> {
        val response = source.use { buffered ->
            runCatching { responseAdapter.fromJson(buffered) }.getOrNull()
        } ?: return emptyList()
        return mapDtosToDeduplicatedItems(response.resolvedWallpapers)
    }

    internal fun parseJson(rawJson: String): List<AppWallpaper> {
        if (!rawJson.trimStart().startsWith("{")) return emptyList()
        val response = runCatching { responseAdapter.fromJson(rawJson) }.getOrNull() ?: return emptyList()
        return mapDtosToDeduplicatedItems(response.resolvedWallpapers)
    }

    private fun mapDtosToDeduplicatedItems(dtos: List<AiWallpaperDto>): List<AppWallpaper> {
        if (dtos.isEmpty()) return emptyList()
        val seenIds = HashSet<String>(dtos.size)
        val seenFileHashes = HashSet<String>(dtos.size)
        val result = ArrayList<AppWallpaper>(dtos.size)
        dtos.forEachIndexed { index, dto ->
            val item = dto.toAppWallpaper(index + 1) ?: return@forEachIndexed
            val fileHashKey = extractUrlFileHashKey(dto.fullUrl ?: item.imageUrl)
            if (item.id in seenIds) return@forEachIndexed
            if (fileHashKey != null && fileHashKey in seenFileHashes) return@forEachIndexed
            seenIds.add(item.id)
            if (fileHashKey != null) {
                seenFileHashes.add(fileHashKey)
            }
            result.add(item)
        }
        return result.distinctBy { it.id }
    }
}
