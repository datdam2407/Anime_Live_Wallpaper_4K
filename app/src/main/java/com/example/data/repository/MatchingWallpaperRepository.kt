package com.example.data.repository

import android.util.Log
import com.example.core.util.UserFacingErrorMapper
import com.example.data.local.FileWallpaperLocalCache
import com.example.data.local.InMemoryWallpaperLocalCache
import com.example.data.local.WallpaperLocalCache
import com.example.data.remote.NetworkModule
import com.kuroanimelivewallpapers.app.BuildConfig
import com.example.domain.model.LiveSearchSuggestion
import com.example.domain.model.MatchingCatalogResponse
import com.example.domain.model.MatchingFilterTab
import com.example.domain.model.MatchingWallpaperDto
import com.example.domain.model.MatchingWallpaperItem
import com.example.domain.model.SearchSuggestionType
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
import java.util.EnumMap
import java.util.concurrent.TimeUnit

/**
 * Manages the real Matching Wallpapers catalog (`matching_wallpapers_v1.json`) from:
 * - Primary CDN: jsDelivr
 * - Failover Raw: GitHub Raw (auto-triggered on HTTP failure or non-JSON HTML error bodies)
 *
 * Uses internal file caching (`matching_catalog_cache_v1.json`) streamed via Okio
 * `file.source().buffer()` + Moshi KSP codegen, guarded by `hydrationMutex` + 6h TTL,
 * and precomputes all 5 filter lists (`Hot`, `New`, `Couple`, `2 Friends`, `3 Friends`)
 * on `Dispatchers.Default` for 0ms tab switching.
 */
class MatchingWallpaperRepository(
    private val localCache: WallpaperLocalCache = InMemoryWallpaperLocalCache(),
    private val okHttpClient: OkHttpClient = defaultFastMatchingClient(),
    private val clock: () -> Long = { System.currentTimeMillis() },
) {
    constructor(
        cacheFile: File,
        okHttpClient: OkHttpClient = defaultFastMatchingClient(),
        clock: () -> Long = { System.currentTimeMillis() },
    ) : this(
        localCache = FileWallpaperLocalCache(cacheFile, clock),
        okHttpClient = okHttpClient,
        clock = clock,
    )

    companion object {
        private const val TAG = "MatchingWallpaperRepo"
        const val CDN_URL =
            "https://cdn.jsdelivr.net/gh/datdam2407/kuro-wallpaper-data@main/matching_wallpapers_v1.json"
        const val FALLBACK_URL =
            "https://raw.githubusercontent.com/datdam2407/kuro-wallpaper-data/main/matching_wallpapers_v1.json"
        const val DEFAULT_DISK_CACHE_FILE_NAME = "matching_catalog_cache_v1.json"
        const val CATALOG_FRESH_TTL_MS = 6L * 60L * 60L * 1000L // 6 hours
        private val TOKEN_SPLIT_REGEX = Regex("\\s+")

        private val moshi: Moshi by lazy { Moshi.Builder().build() }
        private val responseAdapter by lazy { moshi.adapter(MatchingCatalogResponse::class.java) }

        fun defaultFastMatchingClient(): OkHttpClient {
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

        private val newestComparator = Comparator<MatchingWallpaperItem> { a, b ->
            val dateCmp = b.addedAt.compareTo(a.addedAt)
            if (dateCmp != 0) return@Comparator dateCmp
            a.id.compareTo(b.id)
        }

        private fun matchesTwoFriends(item: MatchingWallpaperItem): Boolean {
            if (item.hasTag("2_friends") ||
                item.hasTag("2-friends") ||
                item.hasTag("2friends") ||
                item.hasTag("two_friends")
            ) {
                return true
            }
            val effectiveCount = maxOf(item.phoneCount, item.parts.size)
            val isExplicitlyOtherGroup = item.hasTag("couple") ||
                    item.hasTag("3_friends") ||
                    item.hasTag("3-friends") ||
                    item.hasTag("3friends") ||
                    item.hasTag("three_friends")
            return !isExplicitlyOtherGroup && effectiveCount == 2
        }

        private fun matchesThreeFriends(item: MatchingWallpaperItem): Boolean {
            if (item.hasTag("3_friends") ||
                item.hasTag("3-friends") ||
                item.hasTag("3friends") ||
                item.hasTag("three_friends")
            ) {
                return true
            }
            return item.phoneCount >= 3 || item.parts.size >= 3
        }
    }

    private val hydrationMutex = Mutex()
    private val fetchMutex = Mutex()

    @Volatile
    private var isDiskHydrated: Boolean = false

    @Volatile
    private var lastFetchedAtMs: Long = Long.MIN_VALUE

    @Volatile
    private var rawItems: List<MatchingWallpaperItem> = emptyList()

    @Volatile
    private var precomputedTabs: Map<MatchingFilterTab, List<MatchingWallpaperItem>> = emptyMap()

    private val _allItems = MutableStateFlow<List<MatchingWallpaperItem>>(emptyList())
    val allItems: StateFlow<List<MatchingWallpaperItem>> = _allItems.asStateFlow()

    private val _isLoading = MutableStateFlow(false)
    val isLoading: StateFlow<Boolean> = _isLoading.asStateFlow()

    private val _errorMessage = MutableStateFlow<String?>(null)
    val errorMessage: StateFlow<String?> = _errorMessage.asStateFlow()

    val hasItemsInMemory: Boolean
        get() = rawItems.isNotEmpty()

    fun findById(id: String): MatchingWallpaperItem? {
        return rawItems.firstOrNull { it.id == id }
    }

    /**
     * 0ms O(1) lookup from the 5 precomputed filter lists (`Hot`, `New`, `Couple`, `2 Friends`, `3 Friends`).
     */
    fun getItemsForFilter(tab: MatchingFilterTab): List<MatchingWallpaperItem> {
        return precomputedTabs[tab].orEmpty()
    }

    /**
     * Scans ONLY the in-memory `matching_wallpapers_v1.json` catalog for autocomplete suggestions,
     * matching `groupType` / tag labels (`Couple`, `2 Friends`, `3 Friends`) and `title`
     * (`startsWith` ranked ahead of `contains`, normalized via [toSearchKey]).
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
        val seenKeys = HashSet<String>()
        val groupStartsWith = ArrayList<LiveSearchSuggestion>()
        val groupContains = ArrayList<LiveSearchSuggestion>()
        val tagStartsWith = ArrayList<LiveSearchSuggestion>()
        val tagContains = ArrayList<LiveSearchSuggestion>()
        val titleStartsWith = ArrayList<LiveSearchSuggestion>()
        val titleContains = ArrayList<LiveSearchSuggestion>()

        // 1. Group filter suggestions from precomputed counts (Couple / 2 Friends / 3 Friends)
        val groupTabs = listOf(
            MatchingFilterTab.COUPLE,
            MatchingFilterTab.TWO_FRIENDS,
            MatchingFilterTab.THREE_FRIENDS,
        )
        for (tab in groupTabs) {
            val count = precomputedTabs[tab]?.size ?: 0
            if (count <= 0) continue
            val label = tab.label
            val groupKey = tab.tagKey
            val labelLower = label.lowercase()
            val labelKey = label.toSearchKey()
            val rawGroupKey = groupKey.toSearchKey()
            val isStartsWith = labelLower.startsWith(queryLower) ||
                    groupKey.startsWith(queryLower) ||
                    (queryKey.isNotEmpty() && (labelKey.startsWith(queryKey) || rawGroupKey.startsWith(queryKey)))
            val isContains = !isStartsWith && (
                    labelLower.contains(queryLower) ||
                            groupKey.contains(queryLower) ||
                            (queryKey.isNotEmpty() && (labelKey.contains(queryKey) || rawGroupKey.contains(queryKey)))
                    )
            if (!isStartsWith && !isContains) continue

            val dedupeKey = "group:$labelLower"
            if (!seenKeys.add(dedupeKey)) continue
            val suggestion = LiveSearchSuggestion(
                label = label,
                query = label,
                type = SearchSuggestionType.CATEGORY,
                count = count,
            )
            if (isStartsWith) groupStartsWith.add(suggestion) else groupContains.add(suggestion)
        }

        // 2. Tag suggestions strictly from matching_wallpapers_v1.json items
        val tagCounts = LinkedHashMap<String, Int>()
        for (item in source) {
            for (rawTag in item.tags) {
                val cleanTag = rawTag.trim().removePrefix("#").trim().lowercase()
                if (cleanTag.isNotEmpty()) {
                    tagCounts[cleanTag] = (tagCounts[cleanTag] ?: 0) + 1
                }
            }
        }
        val groupNormalizedKeys = groupTabs.flatMap { listOf(it.label.toSearchKey(), it.tagKey.toSearchKey()) }.toSet()
        for ((tag, count) in tagCounts) {
            val tagKey = tag.toSearchKey()
            if (tagKey in groupNormalizedKeys) continue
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

        // 3. Title suggestions from matching_wallpapers_v1.json
        for (item in source) {
            val title = sanitizeWallpaperDisplayTitle(item.title)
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
                count = item.parts.size,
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
        appendAll(groupStartsWith)
        appendAll(titleStartsWith)
        appendAll(tagStartsWith)
        appendAll(groupContains)
        appendAll(titleContains)
        appendAll(tagContains)
        return combined
    }

    /**
     * Filters matching sets directly in RAM by `title`, `groupType`, `tags`, and `tone`
     * (multi-token AND + [toSearchKey]). When [rawQuery] is blank, returns [getItemsForFilter].
     */
    fun searchMatchingWallpapers(
        rawQuery: String,
        filterTab: MatchingFilterTab,
    ): List<MatchingWallpaperItem> {
        val cleaned = rawQuery.trim().removePrefix("#").trim()
        if (cleaned.isEmpty()) return getItemsForFilter(filterTab)
        val source = rawItems
        if (source.isEmpty()) return emptyList()

        val tokens = cleaned.split(TOKEN_SPLIT_REGEX)
            .map { it.trim() }
            .filter { it.isNotEmpty() }
        if (tokens.isEmpty()) return getItemsForFilter(filterTab)

        val matched = source.filter { item ->
            val titleLower = item.title.lowercase()
            val titleKey = item.title.toSearchKey()
            val groupLower = item.groupType.lowercase()
            val groupKey = item.groupType.toSearchKey()
            val groupLabelLower = item.groupDisplayLabel.lowercase()
            val groupLabelKey = item.groupDisplayLabel.toSearchKey()
            val toneLower = item.tone?.lowercase().orEmpty()
            val tagsLower = item.tags.map { it.lowercase() }
            val tagKeys = item.tags.map { it.toSearchKey() }

            tokens.all { token ->
                val tokenLower = token.lowercase()
                val tokenKey = token.toSearchKey()
                titleLower.contains(tokenLower) ||
                        groupLower.contains(tokenLower) ||
                        groupLabelLower.contains(tokenLower) ||
                        (toneLower.isNotEmpty() && toneLower.contains(tokenLower)) ||
                        tagsLower.any { it.contains(tokenLower) } ||
                        (tokenKey.isNotEmpty() && (
                                titleKey.contains(tokenKey) ||
                                        groupKey.contains(tokenKey) ||
                                        groupLabelKey.contains(tokenKey) ||
                                        tagKeys.any { it.contains(tokenKey) }
                                ))
            }
        }

        val tabPriorityIds = getItemsForFilter(filterTab).mapTo(HashSet()) { it.id }
        return matched
            .distinctBy { it.id }
            .sortedWith(
                compareBy<MatchingWallpaperItem> { if (it.id in tabPriorityIds) 0 else 1 }
                    .thenByDescending { it.isHot }
                    .thenByDescending { it.addedAt },
            )
    }

    fun prefetchCatalog(scope: CoroutineScope) {
        scope.launch(Dispatchers.IO) {
            hydrateFromDiskIfNeeded()
            if (isCacheFresh() && hasItemsInMemory) {
                return@launch
            }
            loadMatchingWallpapers(forceRefresh = false)
        }
    }

    /**
     * Hydrates `matching_catalog_cache_v1.json` from internal storage using Okio [BufferedSource]
     * (`file.source().buffer()`) + Moshi codegen, protected by [hydrationMutex].
     */
    suspend fun hydrateFromDiskIfNeeded(): Boolean = withContext(Dispatchers.IO) {
        if (isDiskHydrated && rawItems.isNotEmpty()) return@withContext true
        hydrationMutex.withLock {
            if (isDiskHydrated && rawItems.isNotEmpty()) return@withLock true
            val parsed: List<MatchingWallpaperItem> = try {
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
                    runCatching { Log.w(TAG, "Failed to hydrate matching catalog from disk cache: ${err.message}") }
                }
                emptyList()
            }

            isDiskHydrated = true
            if (parsed.isNotEmpty()) {
                val cachedAt = runCatching { localCache.getLastUpdatedAtMs() }.getOrDefault(Long.MIN_VALUE)
                if (cachedAt > 0L) {
                    lastFetchedAtMs = cachedAt
                }
                publishComputedLists(parsed)
                _errorMessage.value = null
                true
            } else {
                false
            }
        }
    }

    /**
     * Loads the Matching Wallpapers catalog from disk cache (if fresh & not [forceRefresh])
     * or fetches from jsDelivr CDN with automatic failover to GitHub Raw.
     */
    suspend fun loadMatchingWallpapers(
        forceRefresh: Boolean = false,
    ): List<MatchingWallpaperItem> = withContext(Dispatchers.IO) {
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
                val (parsedRemote, fetchError) = fetchRemoteCatalogWithError(forceRefresh = forceRefresh)
                if (!parsedRemote.isNullOrEmpty()) {
                    lastFetchedAtMs = clock()
                    isDiskHydrated = true
                    publishComputedLists(parsedRemote)
                    _errorMessage.value = null
                    return@withLock rawItems
                }
                if (rawItems.isEmpty()) {
                    _errorMessage.value = if (fetchError != null) {
                        UserFacingErrorMapper.mapThrowable(
                            throwable = fetchError,
                            tag = TAG,
                            debugContext = "loadMatchingWallpapers",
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

    /**
     * Precomputes all 5 filter lists on `Dispatchers.Default` by `tags`
     * (`hot`, `new`, `couple`, `2_friends`, `3_friends`; with `phoneCount` fallback for
     * `2_friends` and `3_friends`) so chip switching executes in 0ms.
     */
    private suspend fun publishComputedLists(items: List<MatchingWallpaperItem>) {
        val (cleanItems, computedMap) = withContext(Dispatchers.Default) {
            val deduped = items
                .filter { item ->
                    item.parts.isNotEmpty() && item.parts.all { it.thumbUrl.isNotBlank() }
                }
                .distinctBy { it.id }

            val map = EnumMap<MatchingFilterTab, List<MatchingWallpaperItem>>(MatchingFilterTab::class.java)
            val hotItems = deduped
                .filter { it.hasTag(MatchingFilterTab.HOT.tagKey) || it.isHot }
                .distinctBy { it.id }
            val taggedNewItems = deduped
                .filter { it.hasTag(MatchingFilterTab.NEW.tagKey) }
                .distinctBy { it.id }
            val newItems = (if (taggedNewItems.isNotEmpty()) taggedNewItems else deduped)
                .distinctBy { it.id }
                .sortedWith(newestComparator)

            map[MatchingFilterTab.HOT] = (if (hotItems.isNotEmpty()) hotItems else deduped).distinctBy { it.id }
            map[MatchingFilterTab.NEW] = newItems
            map[MatchingFilterTab.COUPLE] = deduped
                .filter { it.hasTag(MatchingFilterTab.COUPLE.tagKey) }
                .distinctBy { it.id }
            map[MatchingFilterTab.TWO_FRIENDS] = deduped
                .filter { matchesTwoFriends(it) }
                .distinctBy { it.id }
            map[MatchingFilterTab.THREE_FRIENDS] = deduped
                .filter { matchesThreeFriends(it) }
                .distinctBy { it.id }
            deduped to map
        }
        rawItems = cleanItems
        precomputedTabs = computedMap
        _allItems.value = cleanItems
    }

    private suspend fun fetchRemoteCatalogWithError(
        forceRefresh: Boolean,
    ): Pair<List<MatchingWallpaperItem>?, Throwable?> {
        var lastErr: Throwable? = null
        val primary = runCatching {
            executeStreamedCatalogRequest(url = CDN_URL, forceNetwork = forceRefresh)
        }.onFailure { err ->
            if (err is CancellationException) throw err
            lastErr = err
            if (BuildConfig.DEBUG) {
                runCatching { Log.w(TAG, "Matching catalog CDN failed (${err.message}); failing over to GitHub Raw") }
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
                runCatching { Log.w(TAG, "Matching catalog GitHub Raw failed (${err.message})") }
            }
        }.getOrNull()
        return if (!fallback.isNullOrEmpty()) fallback to null else null to lastErr
    }

    private suspend fun executeStreamedCatalogRequest(
        url: String,
        forceNetwork: Boolean,
    ): List<MatchingWallpaperItem> {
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

    private fun parseFromBufferedSource(source: BufferedSource): List<MatchingWallpaperItem> {
        val response = source.use { buffered ->
            runCatching { responseAdapter.fromJson(buffered) }.getOrNull()
        } ?: return emptyList()
        return mapDtosToDeduplicatedItems(response.resolvedWallpapers)
    }

    internal fun parseJson(rawJson: String): List<MatchingWallpaperItem> {
        if (!rawJson.trimStart().startsWith("{")) return emptyList()
        val response = runCatching { responseAdapter.fromJson(rawJson) }.getOrNull() ?: return emptyList()
        return mapDtosToDeduplicatedItems(response.resolvedWallpapers)
    }

    private fun mapDtosToDeduplicatedItems(dtos: List<MatchingWallpaperDto>): List<MatchingWallpaperItem> {
        if (dtos.isEmpty()) return emptyList()
        val seenIds = HashSet<String>(dtos.size)
        val result = ArrayList<MatchingWallpaperItem>(dtos.size)
        dtos.forEachIndexed { index, dto ->
            val item = dto.toDomain(index + 1) ?: return@forEachIndexed
            if (seenIds.add(item.id)) {
                result.add(item)
            }
        }
        return result
    }
}
