package com.example.data.repository

import android.util.Log
import com.example.core.util.UserFacingErrorMapper
import com.example.data.local.FileWallpaperLocalCache
import com.example.data.local.InMemoryWallpaperLocalCache
import com.example.data.local.WallpaperLocalCache
import com.example.data.remote.NetworkModule
import com.kuroanimelivewallpapers.app.BuildConfig
import com.example.domain.model.LiveSearchSuggestion
import com.example.domain.model.SearchSuggestionType
import com.example.domain.model.SpatialCatalogResponse
import com.example.domain.model.SpatialWallpaperDto
import com.example.domain.model.SpatialWallpaperItem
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

/**
 * Manages the 3D Spatial Wallpapers catalog (`3d_spatial_wallpapers_v1.json`) from:
 * - Primary CDN: jsDelivr
 * - Failover Raw: GitHub Raw (auto-triggered on HTTP error or non-JSON HTML body)
 *
 * Uses internal file caching (`spatial_3d_catalog_cache_v1.json`) streamed via Okio
 * `file.source().buffer()` + Moshi KSP codegen, protected by `hydrationMutex` + 6h TTL.
 */
class SpatialWallpaperRepository(
    private val localCache: WallpaperLocalCache = InMemoryWallpaperLocalCache(),
    private val okHttpClient: OkHttpClient = defaultFastSpatialClient(),
    private val clock: () -> Long = { System.currentTimeMillis() },
) {
    constructor(
        cacheFile: File,
        okHttpClient: OkHttpClient = defaultFastSpatialClient(),
        clock: () -> Long = { System.currentTimeMillis() },
    ) : this(
        localCache = FileWallpaperLocalCache(cacheFile, clock),
        okHttpClient = okHttpClient,
        clock = clock,
    )

    companion object {
        private const val TAG = "SpatialWallpaperRepo"
        const val CDN_URL =
            "https://cdn.jsdelivr.net/gh/datdam2407/kuro-wallpaper-data@main/3d_spatial_wallpapers_v1.json"
        const val FALLBACK_URL =
            "https://raw.githubusercontent.com/datdam2407/kuro-wallpaper-data/main/3d_spatial_wallpapers_v1.json"
        const val DEFAULT_DISK_CACHE_FILE_NAME = "spatial_3d_catalog_cache_v1.json"
        const val CATALOG_FRESH_TTL_MS = 6L * 60L * 60L * 1000L // 6 hours
        private val TOKEN_SPLIT_REGEX = Regex("\\s+")

        private val moshi: Moshi by lazy { Moshi.Builder().build() }
        private val responseAdapter by lazy { moshi.adapter(SpatialCatalogResponse::class.java) }

        fun defaultFastSpatialClient(): OkHttpClient {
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
    }

    private val hydrationMutex = Mutex()
    private val fetchMutex = Mutex()

    @Volatile
    private var isDiskHydrated: Boolean = false

    @Volatile
    private var lastFetchedAtMs: Long = Long.MIN_VALUE

    @Volatile
    private var rawItems: List<SpatialWallpaperItem> = emptyList()

    private val _items = MutableStateFlow<List<SpatialWallpaperItem>>(emptyList())
    val items: StateFlow<List<SpatialWallpaperItem>> = _items.asStateFlow()

    private val _isLoading = MutableStateFlow(false)
    val isLoading: StateFlow<Boolean> = _isLoading.asStateFlow()

    private val _errorMessage = MutableStateFlow<String?>(null)
    val errorMessage: StateFlow<String?> = _errorMessage.asStateFlow()

    val hasItemsInMemory: Boolean
        get() = rawItems.isNotEmpty()

    fun findById(id: String): SpatialWallpaperItem? {
        return rawItems.firstOrNull { it.id == id }
    }

    /**
     * Autocomplete suggestions strictly over the in-memory `SpatialWallpaperRepository` catalog,
     * scanning `title` and `tags` (`startsWith` ranked ahead of `contains`).
     */
    fun getSearchSuggestions(
        rawInput: String,
        limit: Int = 8,
    ): List<LiveSearchSuggestion> {
        val cleaned = rawInput.trim().removePrefix("#").trim()
        if (cleaned.isEmpty() || limit <= 0) return emptyList()
        val source = rawItems
        if (source.isEmpty()) return emptyList()

        val queryLower = cleaned.lowercase()
        val queryKey = cleaned.toSearchKey()
        val seenKeys = HashSet<String>()
        val tagStartsWith = ArrayList<LiveSearchSuggestion>()
        val tagContains = ArrayList<LiveSearchSuggestion>()
        val titleStartsWith = ArrayList<LiveSearchSuggestion>()
        val titleContains = ArrayList<LiveSearchSuggestion>()

        // 1. Tag suggestions
        val tagCounts = LinkedHashMap<String, Int>()
        for (item in source) {
            for (tag in item.tags) {
                val cleanTag = tag.trim().lowercase()
                if (cleanTag.isNotEmpty()) {
                    tagCounts[cleanTag] = (tagCounts[cleanTag] ?: 0) + 1
                }
            }
        }
        for ((tag, count) in tagCounts) {
            val tagKey = tag.toSearchKey()
            val isStartsWith = tag.startsWith(queryLower) ||
                (queryKey.isNotEmpty() && tagKey.startsWith(queryKey))
            val isContains = !isStartsWith && (
                tag.contains(queryLower) ||
                    (queryKey.isNotEmpty() && tagKey.contains(queryKey))
                )
            if (!isStartsWith && !isContains) continue
            if (!seenKeys.add("tag:$tag")) continue
            val suggestion = LiveSearchSuggestion(
                label = "#$tag",
                query = tag,
                type = SearchSuggestionType.TAG,
                count = count,
            )
            if (isStartsWith) tagStartsWith.add(suggestion) else tagContains.add(suggestion)
        }

        // 2. Title suggestions
        for (item in source) {
            val title = item.title.trim()
            if (title.isEmpty()) continue
            val titleLower = title.lowercase()
            if ("title:$titleLower" in seenKeys) continue
            val titleKey = title.toSearchKey()
            val isStartsWith = titleLower.startsWith(queryLower) ||
                (queryKey.isNotEmpty() && titleKey.startsWith(queryKey))
            val isContains = !isStartsWith && (
                titleLower.contains(queryLower) ||
                    (queryKey.isNotEmpty() && titleKey.contains(queryKey))
                )
            if (!isStartsWith && !isContains) continue
            seenKeys.add("title:$titleLower")
            val suggestion = LiveSearchSuggestion(
                label = title,
                query = title,
                type = SearchSuggestionType.TITLE,
                count = 1,
            )
            if (isStartsWith) titleStartsWith.add(suggestion) else titleContains.add(suggestion)
        }

        val combined = ArrayList<LiveSearchSuggestion>(limit)
        fun appendAll(list: List<LiveSearchSuggestion>) {
            for (s in list) {
                if (combined.size >= limit) return
                combined.add(s)
            }
        }
        appendAll(titleStartsWith)
        appendAll(tagStartsWith)
        appendAll(titleContains)
        appendAll(tagContains)
        return combined
    }

    /**
     * Filters 3D Spatial wallpapers directly in RAM by `title` and `tags`
     * (multi-token AND + [toSearchKey]).
     */
    fun searchSpatialWallpapers(rawQuery: String): List<SpatialWallpaperItem> {
        val cleaned = rawQuery.trim().removePrefix("#").trim()
        val source = rawItems
        if (cleaned.isEmpty() || source.isEmpty()) return source

        val tokens = cleaned.split(TOKEN_SPLIT_REGEX)
            .map { it.trim() }
            .filter { it.isNotEmpty() }
        if (tokens.isEmpty()) return source

        return source.filter { item ->
            val titleLower = item.title.lowercase()
            val titleKey = item.title.toSearchKey()
            val tagsLower = item.tags.map { it.lowercase() }
            val tagKeys = item.tags.map { it.toSearchKey() }

            tokens.all { token ->
                val tokenLower = token.lowercase()
                val tokenKey = token.toSearchKey()
                titleLower.contains(tokenLower) ||
                    tagsLower.any { it.contains(tokenLower) } ||
                    (tokenKey.isNotEmpty() && (
                        titleKey.contains(tokenKey) ||
                            tagKeys.any { it.contains(tokenKey) }
                        ))
            }
        }
    }

    fun prefetchCatalog(scope: CoroutineScope) {
        scope.launch(Dispatchers.IO) {
            hydrateFromDiskIfNeeded()
            if (isCacheFresh() && hasItemsInMemory) {
                return@launch
            }
            loadSpatialWallpapers(forceRefresh = false)
        }
    }

    suspend fun hydrateFromDiskIfNeeded(): Boolean = withContext(Dispatchers.IO) {
        if (isDiskHydrated && rawItems.isNotEmpty()) return@withContext true
        hydrationMutex.withLock {
            if (isDiskHydrated && rawItems.isNotEmpty()) return@withLock true
            val parsed: List<SpatialWallpaperItem> = try {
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
                    runCatching { Log.w(TAG, "Failed to hydrate spatial catalog from disk cache: ${err.message}") }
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

    suspend fun loadSpatialWallpapers(
        forceRefresh: Boolean = false,
    ): List<SpatialWallpaperItem> = withContext(Dispatchers.IO) {
        if (!forceRefresh) {
            hydrateFromDiskIfNeeded()
            if (rawItems.isNotEmpty() && isCacheFresh()) {
                return@withContext rawItems
            }
        }

        fetchMutex.withLock {
            if (!forceRefresh && rawItems.isNotEmpty() && isCacheFresh()) {
                return@withLock rawItems
            }

            if (rawItems.isEmpty()) {
                _isLoading.value = true
            }
            try {
                val (remoteJson, fetchError) = fetchRemoteJsonWithError(forceRefresh = forceRefresh)
                if (!remoteJson.isNullOrBlank()) {
                    val parsedRemote = parseJson(remoteJson)
                    if (parsedRemote.isNotEmpty()) {
                        runCatching { localCache.saveJson(remoteJson) }
                        lastFetchedAtMs = clock()
                        isDiskHydrated = true
                        rawItems = parsedRemote
                        _items.value = parsedRemote
                        _errorMessage.value = null
                        return@withLock parsedRemote
                    }
                }
                if (rawItems.isEmpty()) {
                    _errorMessage.value = if (fetchError != null) {
                        UserFacingErrorMapper.mapThrowable(
                            throwable = fetchError,
                            tag = TAG,
                            debugContext = "loadSpatialWallpapers",
                        )
                    } else {
                        UserFacingErrorMapper.GENERIC_WALLPAPER_ERROR
                    }
                }
                rawItems
            } finally {
                _isLoading.value = false
            }
        }
    }

    internal fun isCacheFresh(nowMs: Long = clock()): Boolean {
        val fetched = lastFetchedAtMs
        return fetched != Long.MIN_VALUE && (nowMs - fetched) in 0L until CATALOG_FRESH_TTL_MS
    }

    private fun fetchRemoteJsonWithError(forceRefresh: Boolean): Pair<String?, Throwable?> {
        var lastErr: Throwable? = null
        val primary = runCatching {
            executeJsonRequest(url = CDN_URL, forceNetwork = forceRefresh)
        }.onFailure { err ->
            if (err is CancellationException) throw err
            lastErr = err
            if (BuildConfig.DEBUG) {
                runCatching { Log.w(TAG, "Spatial catalog CDN failed (${err.message}); failing over to GitHub Raw") }
            }
        }.getOrNull()
        if (!primary.isNullOrBlank()) return primary to null

        val fallbackUrl = if (forceRefresh) "$FALLBACK_URL?t=${clock()}" else FALLBACK_URL
        val fallback = runCatching {
            executeJsonRequest(url = fallbackUrl, forceNetwork = forceRefresh)
        }.onFailure { err ->
            if (err is CancellationException) throw err
            lastErr = err
            if (BuildConfig.DEBUG) {
                runCatching { Log.w(TAG, "Spatial catalog GitHub Raw failed (${err.message})") }
            }
        }.getOrNull()
        return if (!fallback.isNullOrBlank()) fallback to null else null to lastErr
    }

    private fun executeJsonRequest(url: String, forceNetwork: Boolean): String {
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
            val bodyString = response.body?.string()
                ?: throw IOException("Empty response body for $url")
            if (!bodyString.trimStart().startsWith("{")) {
                throw IOException("Non-JSON response body (possibly HTML error page) for $url")
            }
            return bodyString
        }
    }

    private fun parseFromBufferedSource(source: BufferedSource): List<SpatialWallpaperItem> {
        val response = source.use { buffered ->
            runCatching { responseAdapter.fromJson(buffered) }.getOrNull()
        } ?: return emptyList()
        return mapDtosToDeduplicatedItems(response.resolvedWallpapers)
    }

    internal fun parseJson(rawJson: String): List<SpatialWallpaperItem> {
        if (!rawJson.trimStart().startsWith("{")) return emptyList()
        val response = runCatching { responseAdapter.fromJson(rawJson) }.getOrNull() ?: return emptyList()
        return mapDtosToDeduplicatedItems(response.resolvedWallpapers)
    }

    private fun mapDtosToDeduplicatedItems(dtos: List<SpatialWallpaperDto>): List<SpatialWallpaperItem> {
        if (dtos.isEmpty()) return emptyList()
        val seenIds = HashSet<String>(dtos.size)
        val result = ArrayList<SpatialWallpaperItem>(dtos.size)
        dtos.forEachIndexed { index, dto ->
            val item = dto.toDomain(index + 1) ?: return@forEachIndexed
            if (seenIds.add(item.id)) {
                result.add(item)
            }
        }
        return result
    }
}
