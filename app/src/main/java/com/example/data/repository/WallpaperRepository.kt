package com.example.data.repository




import android.util.Log
import com.example.core.util.UserFacingErrorMapper
import com.example.data.local.CacheExpiryPolicy
import com.kuroanimelivewallpapers.app.BuildConfig
import com.example.data.local.dao.WallpaperDao
import com.example.data.local.entity.CachedWallpaperEntity
import com.example.data.local.entity.FavoriteWallpaperEntity
import com.example.data.remote.RedditPost
import com.example.data.remote.RedditService
import com.example.domain.model.AnimeCategory
import com.example.domain.model.AnimeSeriesPreview
import com.example.domain.model.AppWallpaper
import com.example.domain.model.LiveFilterState
import com.example.domain.model.SortOption
import com.example.domain.model.StaticFilterState
import com.example.domain.model.TrendingAnimeTopic
import com.example.domain.model.WallpaperFilter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import retrofit2.Response




data class WallpaperFetchResult(
    val wallpapers: List<AppWallpaper>,
    val isFromCache: Boolean = false,
    val rateLimited: Boolean = false,
    val hasMore: Boolean = true,
    val warningMessage: String? = null,
    val totalCount: Int? = null,
)




data class CollectionPageResult(
    val wallpapers: List<AppWallpaper>,
    val totalCount: Int,
    val hasMore: Boolean,
)




private sealed interface ApiCallOutcome<out T> {
    data class Success<T>(val response: Response<T>) : ApiCallOutcome<T>
    data class HttpFailure(
        val code: Int,
        val message: String,
    ) : ApiCallOutcome<Nothing>
    data class NetworkFailure(val throwable: Throwable) : ApiCallOutcome<Nothing>
}




class WallpaperRepository(
    private val redditApi: RedditService,
    private val wallpaperDao: WallpaperDao,
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val liveWallpaperRepository: LiveWallpaperRepository? = null,
    private val staticCatalogRepository: StaticCatalogRepository? = null,
) {
    companion object {
        private const val TAG = "WallpaperRepository"
        const val HOME_TRENDING_KEY = "Home_Trending"
        const val STATIC_PAGE_SIZE = StaticCatalogRepository.DEFAULT_PAGE_SIZE
    }




    private val lastKnownFavoriteSavedAt = java.util.concurrent.ConcurrentHashMap<String, Long>()




    fun observeFavorites(): Flow<List<AppWallpaper>> {
        return wallpaperDao.observeFavorites().map { entities ->
            entities.map { entity ->
                lastKnownFavoriteSavedAt[entity.id] = entity.savedAt
                val parsedTags = if (entity.tagsCsv.isBlank()) {
                    emptyList()
                } else {
                    entity.tagsCsv.split(',')
                        .map { it.trim() }
                        .filter { it.isNotEmpty() }
                }
                AppWallpaper(
                    id = entity.id,
                    title = entity.title,
                    animeSeries = entity.animeSeries,
                    category = entity.category,
                    imageUrl = entity.imageUrl,
                    thumbnailUrl = entity.thumbnailUrl,
                    videoUrl = entity.videoUrl,
                    previewVideoUrl = entity.previewVideoUrl,
                    isLive = entity.isLive,
                    width = entity.width,
                    height = entity.height,
                    source = entity.source,
                    tags = parsedTags,
                    isFavorite = true,
                    extraUrlsCsv = entity.extraUrlsCsv,
                )
            }
        }
    }




    fun observeFavoriteIds(): Flow<Set<String>> {
        return wallpaperDao.observeFavoriteIds().map { it.toSet() }
    }




    fun observeCacheCount(): Flow<Int> = wallpaperDao.observeCacheCount()




    private fun AppWallpaper.toFavoriteEntity(savedAt: Long): FavoriteWallpaperEntity {
        val serializedTags = tags
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .joinToString(",")
        return FavoriteWallpaperEntity(
            id = id,
            title = title,
            animeSeries = animeSeries,
            imageUrl = imageUrl,
            thumbnailUrl = thumbnailUrl,
            videoUrl = videoUrl,
            isLive = isLive,
            width = width,
            height = height,
            source = source,
            savedAt = savedAt,
            category = category,
            tagsCsv = serializedTags,
            previewVideoUrl = previewVideoUrl,
            extraUrlsCsv = extraUrlsCsv,
        )
    }




    suspend fun toggleFavorite(wallpaper: AppWallpaper): Boolean = withContext(Dispatchers.IO) {
        val exists = wallpaperDao.isFavorite(wallpaper.id)
        if (exists) {
            wallpaperDao.deleteFavoriteById(wallpaper.id)
            false
        } else {
            val savedAt = clock()
            lastKnownFavoriteSavedAt[wallpaper.id] = savedAt
            wallpaperDao.insertFavorite(wallpaper.toFavoriteEntity(savedAt = savedAt))
            true
        }
    }




    suspend fun removeFavorites(ids: Collection<String>) = withContext(Dispatchers.IO) {
        val cleanIds = ids
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
        if (cleanIds.isEmpty()) return@withContext
        wallpaperDao.deleteFavoritesInTransaction(cleanIds)
    }




    suspend fun restoreFavorites(wallpapers: List<AppWallpaper>) = withContext(Dispatchers.IO) {
        if (wallpapers.isEmpty()) return@withContext
        val baseClock = clock()
        val entities = wallpapers.distinctBy { it.id }.mapIndexed { index, wallpaper ->
            val restoredSavedAt = lastKnownFavoriteSavedAt[wallpaper.id] ?: (baseClock + index)
            lastKnownFavoriteSavedAt[wallpaper.id] = restoredSavedAt
            wallpaper.toFavoriteEntity(savedAt = restoredSavedAt)
        }
        wallpaperDao.insertFavoritesInTransaction(entities)
    }




    suspend fun clearCache() = withContext(Dispatchers.IO) {
        wallpaperDao.clearAllCache()
    }




    suspend fun clearCategoryCache(
        query: String,
        sort: SortOption,
        isLive: Boolean = false,
    ) = withContext(Dispatchers.IO) {
        val category = CacheExpiryPolicy.resolveCategory(query = query, sort = sort, isLive = isLive)
        wallpaperDao.clearCategoryCache(category)
    }




    suspend fun pruneExpiredCache(nowMillis: Long = clock()) = withContext(Dispatchers.IO) {
        try {
            val cutoffMillis = nowMillis - CacheExpiryPolicy.MAX_RETENTION_MILLIS
            wallpaperDao.pruneExpiredCache(cutoffMillis)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            runCatching { Log.w(TAG, "Failed to prune expired cache: ${e.message}", e) }
        }
    }




    /**
     * Instant local-only snapshot (0 network calls):
     * - Live tab -> [LiveWallpaperRepository] RAM/File cache (falling back to Room live cache).
     * - Static 4K Artworks tab -> 100% [StaticCatalogRepository] RAM/File cache.
     */
    suspend fun getCachedWallpapersSnapshot(
        query: String,
        isLive: Boolean,
        filter: WallpaperFilter,
        page: Int = 1,
        liveFilter: LiveFilterState? = null,
        staticFilter: StaticFilterState? = null,
        isColorSearch: Boolean = false,
    ): List<AppWallpaper> = withContext(Dispatchers.IO) {
        val normalizedQuery = query.trim().ifEmpty { HOME_TRENDING_KEY }
        if (isLive) {
            val snapshot = if (liveFilter != null) {
                liveWallpaperRepository?.getCachedCatalogSnapshot(
                    filterState = liveFilter,
                    page = page,
                    pageSize = LiveWallpaperRepository.DEFAULT_PAGE_SIZE,
                )
            } else {
                liveWallpaperRepository?.getCachedCatalogSnapshot(
                    query = normalizedQuery,
                    page = page,
                    pageSize = LiveWallpaperRepository.DEFAULT_PAGE_SIZE,
                )
            }
            if (snapshot != null && snapshot.items.isNotEmpty()) {
                return@withContext snapshot.items
            }
            val effectiveKey = liveFilter?.cacheKey() ?: normalizedQuery
            val cacheKey = buildCacheKey(effectiveKey, isLive = true, filter = filter, page = page)
            return@withContext wallpaperDao.getCachedWallpapers(cacheKey).map { it.toDomain() }
        }




        val repo = staticCatalogRepository ?: return@withContext emptyList()
        val (effectiveQuery, effectiveCategory, effectiveTag) = resolveStaticQueryParams(
            normalizedQuery = normalizedQuery,
            staticFilter = staticFilter,
        )
        repo.getCachedFilteredPageSnapshot(
            query = effectiveQuery,
            categoryFilter = effectiveCategory,
            tagFilter = effectiveTag,
            isColorSearch = isColorSearch,
            filter = filter,
            page = page,
            pageSize = STATIC_PAGE_SIZE,
        ).items
    }




    /**
     * Returns true if the local cache for this query/filter/page is populated and still fresh.
     */
    suspend fun isFeedCacheFresh(
        query: String,
        isLive: Boolean,
        filter: WallpaperFilter,
        page: Int = 1,
        liveFilter: LiveFilterState? = null,
        staticFilter: StaticFilterState? = null,
        isColorSearch: Boolean = false,
    ): Boolean = withContext(Dispatchers.IO) {
        val normalizedQuery = query.trim().ifEmpty { HOME_TRENDING_KEY }
        if (isLive) {
            val snapshot = if (liveFilter != null) {
                liveWallpaperRepository?.getCachedCatalogSnapshot(
                    filterState = liveFilter,
                    page = page,
                    pageSize = LiveWallpaperRepository.DEFAULT_PAGE_SIZE,
                )
            } else {
                liveWallpaperRepository?.getCachedCatalogSnapshot(
                    query = normalizedQuery,
                    page = page,
                    pageSize = LiveWallpaperRepository.DEFAULT_PAGE_SIZE,
                )
            }
            if (snapshot != null && snapshot.items.isNotEmpty()) return@withContext true
            val effectiveKey = liveFilter?.cacheKey() ?: normalizedQuery
            val cacheKey = buildCacheKey(effectiveKey, isLive = true, filter = filter, page = page)
            return@withContext isCacheFreshAndEligible(
                cacheKey = cacheKey,
                query = effectiveKey,
                sort = filter.sort,
                isLive = true,
                forceRefresh = false,
            ) && wallpaperDao.getCachedWallpapers(cacheKey).isNotEmpty()
        }




        val repo = staticCatalogRepository ?: return@withContext false
        if (!repo.isCacheFresh()) return@withContext false
        val (effectiveQuery, effectiveCategory, effectiveTag) = resolveStaticQueryParams(
            normalizedQuery = normalizedQuery,
            staticFilter = staticFilter,
        )
        repo.getCachedFilteredPageSnapshot(
            query = effectiveQuery,
            categoryFilter = effectiveCategory,
            tagFilter = effectiveTag,
            isColorSearch = isColorSearch,
            filter = filter,
            page = page,
            pageSize = STATIC_PAGE_SIZE,
        ).items.isNotEmpty()
    }




    suspend fun refreshWallpapersIfNeeded(
        query: String,
        isLive: Boolean,
        filter: WallpaperFilter,
        page: Int = 1,
        forceRefresh: Boolean = false,
        liveFilter: LiveFilterState? = null,
        staticFilter: StaticFilterState? = null,
        isColorSearch: Boolean = false,
    ): WallpaperFetchResult = getWallpapers(
        query = query,
        isLive = isLive,
        filter = filter,
        page = page,
        forceRefresh = forceRefresh,
        liveFilter = liveFilter,
        staticFilter = staticFilter,
        isColorSearch = isColorSearch,
    )




    suspend fun warmupLiveCatalog() = withContext(Dispatchers.IO) {
        liveWallpaperRepository?.fetchLiveWallpapers(forceRefresh = false)
    }




    suspend fun warmupStaticCatalog() = withContext(Dispatchers.IO) {
        staticCatalogRepository?.warmup()
    }




    suspend fun fetchWallpapersJson(forceRefresh: Boolean = false): String {
        val repo = staticCatalogRepository
            ?: error("StaticCatalogRepository is not configured on WallpaperRepository.")
        return repo.fetchWallpapersJson(forceRefresh = forceRefresh)
    }




    fun observeStaticCatalogUpdates(): Flow<List<AppWallpaper>> {
        return staticCatalogRepository?.catalogUpdates ?: flowOf(emptyList())
    }




    /**
     * Instant local lookup from the static JSON catalog for a SearchScreen Trending Category card.
     */
    suspend fun getCachedExploreCategoryStaticCovers(
        topic: TrendingAnimeTopic,
        filter: WallpaperFilter = WallpaperFilter(),
        maxCount: Int = 10,
    ): List<String> = withContext(Dispatchers.IO) {
        val repo = staticCatalogRepository ?: return@withContext emptyList()
        val byTitle = repo.getCategoryCovers(
            categoryOrQuery = topic.title,
            filter = filter,
            maxCount = maxCount,
        )
        if (byTitle.isNotEmpty() || topic.query.equals(topic.title, ignoreCase = true)) {
            byTitle
        } else {
            repo.getCategoryCovers(
                categoryOrQuery = topic.query,
                filter = filter,
                maxCount = maxCount,
            )
        }
    }




    /**
     * Instant local count from the static JSON catalog for a static hashtag within optional [selectedCategory].
     */
    suspend fun getCachedStaticTagCount(
        tag: String,
        selectedCategory: String?,
        filter: WallpaperFilter = WallpaperFilter(),
    ): Int = withContext(Dispatchers.IO) {
        staticCatalogRepository?.getTagMatchCount(
            tag = tag,
            selectedCategory = selectedCategory,
            filter = filter,
        ) ?: 0
    }




    /**
     * Instant local-only preview lookup (0 network calls) for an Anime 200+ collection row,
     * backed by [StaticCatalogRepository] + [LiveWallpaperRepository].
     */
    suspend fun getCachedAnimeCategoryPreview(
        category: AnimeCategory,
        filter: WallpaperFilter = WallpaperFilter(),
    ): AnimeSeriesPreview? = withContext(Dispatchers.IO) {
        val staticPage = staticCatalogRepository?.getCachedFilteredPageSnapshot(
            query = category.title,
            filter = filter,
            page = 1,
            pageSize = STATIC_PAGE_SIZE,
        )
        val staticWallpapers = staticPage?.items
            .orEmpty()
            .filter { it.thumbnailUrl.isNotBlank() }
        val liveWallpapers = liveWallpaperRepository
            ?.getCachedCatalogSnapshot(category.title, page = 1, pageSize = 14)
            ?.items
            .orEmpty()
            .filter { it.thumbnailUrl.isNotBlank() }
        val combinedWallpapers = (staticWallpapers + liveWallpapers).distinctBy { it.id }
        if (combinedWallpapers.isEmpty()) return@withContext null




        val liveTotal = liveWallpaperRepository?.getCachedCatalogSnapshot(category.title)?.totalCount ?: 0
        val estimatedTotal = maxOf((staticPage?.totalCount ?: 0) + liveTotal, combinedWallpapers.size)




        AnimeSeriesPreview(
            categoryId = category.id,
            thumbnailUrls = combinedWallpapers.take(4).map { it.thumbnailUrl },
            wallpapers = combinedWallpapers,
            totalCount = estimatedTotal,
            isLoading = false,
        )
    }




    /**
     * Loads up to 4 real anime thumbnails, ordered Page-1 wallpapers, and total wallpaper count
     * for an Anime 200+ row directly from the static JSON + live JSON catalogs.
     */
    suspend fun fetchAnimeCategoryPreview(
        category: AnimeCategory,
        filter: WallpaperFilter = WallpaperFilter(),
    ): AnimeSeriesPreview = withContext(Dispatchers.IO) {
        val repo = staticCatalogRepository
        val staticPage = if (repo != null) {
            val byTitle = repo.getFilteredPage(
                query = category.title,
                filter = filter,
                page = 1,
                forceRefresh = false,
                pageSize = STATIC_PAGE_SIZE,
            )
            if (byTitle.items.isNotEmpty() || category.query.equals(category.title, ignoreCase = true)) {
                byTitle
            } else {
                repo.getFilteredPage(
                    query = category.query,
                    filter = filter,
                    page = 1,
                    forceRefresh = false,
                    pageSize = STATIC_PAGE_SIZE,
                )
            }
        } else {
            null
        }
        val staticWallpapers = staticPage?.items.orEmpty().filter { it.thumbnailUrl.isNotBlank() }
        val liveSnapshot = liveWallpaperRepository?.getCachedCatalogSnapshot(category.title, page = 1, pageSize = 14)
        val liveWallpapers = liveSnapshot?.items.orEmpty().filter { it.thumbnailUrl.isNotBlank() }
        val orderedWallpapers = (staticWallpapers + liveWallpapers).distinctBy { it.id }
        val resolvedTotal = maxOf((staticPage?.totalCount ?: 0) + (liveSnapshot?.totalCount ?: 0), orderedWallpapers.size)




        AnimeSeriesPreview(
            categoryId = category.id,
            thumbnailUrls = orderedWallpapers.take(4).map { it.thumbnailUrl },
            wallpapers = orderedWallpapers,
            totalCount = resolvedTotal,
            isLoading = false,
        )
    }




    /**
     * Fetches subsequent pages (page 2, 3, ...) of an Anime 200+ collection directly from [StaticCatalogRepository].
     */
    suspend fun fetchAnimeCategoryDetailPage(
        category: AnimeCategory,
        filter: WallpaperFilter = WallpaperFilter(),
        page: Int,
    ): CollectionPageResult = withContext(Dispatchers.IO) {
        val repo = staticCatalogRepository ?: return@withContext CollectionPageResult(
            wallpapers = emptyList(),
            totalCount = 0,
            hasMore = false,
        )
        val safePage = page.coerceAtLeast(1)
        val byTitle = repo.getFilteredPage(
            query = category.title,
            filter = filter,
            page = safePage,
            forceRefresh = false,
            pageSize = STATIC_PAGE_SIZE,
        )
        val result = if (byTitle.totalCount > 0 || category.query.equals(category.title, ignoreCase = true)) {
            byTitle
        } else {
            repo.getFilteredPage(
                query = category.query,
                filter = filter,
                page = safePage,
                forceRefresh = false,
                pageSize = STATIC_PAGE_SIZE,
            )
        }
        CollectionPageResult(
            wallpapers = result.items,
            totalCount = result.totalCount,
            hasMore = safePage < result.pageCount,
        )
    }




    suspend fun getWallpapers(
        query: String,
        isLive: Boolean,
        filter: WallpaperFilter,
        page: Int = 1,
        forceRefresh: Boolean = false,
        liveFilter: LiveFilterState? = null,
        staticFilter: StaticFilterState? = null,
        isColorSearch: Boolean = false,
    ): WallpaperFetchResult = withContext(Dispatchers.IO) {
        val normalizedQuery = query.trim().ifEmpty { HOME_TRENDING_KEY }
        if (isLive) {
            val effectiveLiveKey = liveFilter?.cacheKey() ?: normalizedQuery
            val cacheKey = buildCacheKey(effectiveLiveKey, isLive = true, filter = filter, page = page)
            val cachedEntities = wallpaperDao.getCachedWallpapers(cacheKey)
            return@withContext fetchLiveWallpapers(
                query = normalizedQuery,
                cacheKey = cacheKey,
                staleCache = cachedEntities,
                filter = filter,
                page = page,
                forceRefresh = forceRefresh,
                liveFilter = liveFilter,
            )
        }




        val repo = staticCatalogRepository
            ?: return@withContext WallpaperFetchResult(
                wallpapers = emptyList(),
                isFromCache = false,
                hasMore = false,
                warningMessage = "Static wallpaper catalog is not configured.",
            )




        val (effectiveQuery, effectiveCategory, effectiveTag) = resolveStaticQueryParams(
            normalizedQuery = normalizedQuery,
            staticFilter = staticFilter,
        )
        val result = repo.getFilteredPage(
            query = effectiveQuery,
            categoryFilter = effectiveCategory,
            tagFilter = effectiveTag,
            isColorSearch = isColorSearch,
            filter = filter,
            page = page,
            forceRefresh = forceRefresh,
            pageSize = STATIC_PAGE_SIZE,
        )
        val hasMore = result.items.isNotEmpty() && page < result.pageCount
        val warning = if (result.items.isEmpty() && !repo.hasCatalogInMemory) {
            "Unable to load static wallpaper catalog. Check your connection and try again."
        } else {
            null
        }
        WallpaperFetchResult(
            wallpapers = result.items,
            isFromCache = result.isFromCache,
            rateLimited = false,
            hasMore = hasMore,
            warningMessage = warning,
            totalCount = result.totalCount,
        )
    }




    private fun resolveStaticQueryParams(
        normalizedQuery: String,
        staticFilter: StaticFilterState?,
    ): Triple<String, String?, String?> {
        val category = staticFilter?.selectedCategory?.trim()?.takeIf {
            it.isNotEmpty() && !it.equals("All", ignoreCase = true)
        }
        val tag = staticFilter?.selectedTag?.trim()?.removePrefix("#")?.trim()?.takeIf { it.isNotEmpty() }
        val rawQuery = staticFilter?.searchQuery?.trim()?.takeIf { it.isNotEmpty() }
            ?: normalizedQuery.takeIf {
                !it.equals(HOME_TRENDING_KEY, ignoreCase = true) &&
                        (category == null || !it.equals(category, ignoreCase = true)) &&
                        (tag == null || !it.removePrefix("#").equals(tag, ignoreCase = true))
            }
            ?: ""
        return Triple(rawQuery, category, tag)
    }




    private suspend fun isCacheFreshAndEligible(
        cacheKey: String,
        query: String,
        sort: SortOption,
        isLive: Boolean,
        forceRefresh: Boolean,
    ): Boolean {
        if (forceRefresh) return false
        val meta = wallpaperDao.getCacheMeta(cacheKey) ?: return false
        val now = clock()
        if (meta.expiresAtMillis > 0L) {
            return now < meta.expiresAtMillis
        }
        val ttlMillis = CacheExpiryPolicy.ttlMillisFor(query = query, sort = sort, isLive = isLive)
        return (now - meta.fetchedAtMillis) in 0L until ttlMillis
    }




    private suspend fun <T> safeApiCall(
        label: String,
        call: suspend () -> Response<T>,
    ): ApiCallOutcome<T> {
        return try {
            val response = call()
            if (response.isSuccessful) {
                ApiCallOutcome.Success(response)
            } else {
                val code = response.code()
                runCatching { Log.w(TAG, "$label HTTP $code: ${response.message()}") }
                ApiCallOutcome.HttpFailure(code = code, message = response.message())
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            runCatching { Log.w(TAG, "$label failed: ${e.message}", e) }
            ApiCallOutcome.NetworkFailure(e)
        }
    }




    private suspend fun fetchLiveWallpapers(
        query: String,
        cacheKey: String,
        staleCache: List<CachedWallpaperEntity>,
        filter: WallpaperFilter,
        page: Int,
        forceRefresh: Boolean = false,
        liveFilter: LiveFilterState? = null,
    ): WallpaperFetchResult = coroutineScope {
        val isEffectiveHome = liveFilter?.isHome ?: (query == HOME_TRENDING_KEY)
        if (liveWallpaperRepository != null) {
            val r2PageResult = if (liveFilter != null) {
                liveWallpaperRepository.getLiveWallpapersPage(
                    filterState = liveFilter,
                    page = page,
                    pageSize = LiveWallpaperRepository.DEFAULT_PAGE_SIZE,
                    forceRefresh = forceRefresh,
                )
            } else {
                liveWallpaperRepository.getLiveWallpapersPage(
                    query = query,
                    page = page,
                    pageSize = LiveWallpaperRepository.DEFAULT_PAGE_SIZE,
                    forceRefresh = forceRefresh,
                )
            }
            r2PageResult.onSuccess { livePage ->
                if (livePage.items.isNotEmpty()) {
                    return@coroutineScope WallpaperFetchResult(
                        wallpapers = livePage.items,
                        isFromCache = false,
                        hasMore = livePage.hasMore,
                        totalCount = livePage.totalCount,
                    )
                }
                if (page > 1 || livePage.totalCount > 0) {
                    return@coroutineScope WallpaperFetchResult(
                        wallpapers = emptyList(),
                        isFromCache = false,
                        hasMore = false,
                        warningMessage = null,
                        totalCount = livePage.totalCount,
                    )
                }
                if (isEffectiveHome) {
                    if (BuildConfig.DEBUG) {
                        runCatching { Log.w("LIVE_DEBUG", "R2 Live catalog returned 0 items for query(page=page)") }
                    }
                    return@coroutineScope WallpaperFetchResult(
                        wallpapers = staleCache.map { it.toDomain() },
                        isFromCache = staleCache.isNotEmpty(),
                        hasMore = false,
                        warningMessage = if (staleCache.isNotEmpty()) {
                            "Showing cached live wallpapers."
                        } else {
                            "Unable to load live wallpapers right now. Please try again."
                        },
                        totalCount = staleCache.size,
                    )
                }
                return@coroutineScope WallpaperFetchResult(
                    wallpapers = emptyList(),
                    isFromCache = false,
                    hasMore = false,
                    warningMessage = null,
                    totalCount = 0,
                )
            }.onFailure { err ->
                if (BuildConfig.DEBUG) {
                    runCatching {
                        Log.e("LIVE_DEBUG", "R2 Live catalog fetch failed (query=query,page=page): ${err.message}", err)
                    }
                }
                if (staleCache.isNotEmpty()) {
                    return@coroutineScope WallpaperFetchResult(
                        wallpapers = staleCache.map { it.toDomain() },
                        isFromCache = true,
                        hasMore = false,
                        warningMessage = "Offline mode — showing cached live wallpapers.",
                    )
                }
                return@coroutineScope WallpaperFetchResult(
                    wallpapers = emptyList(),
                    isFromCache = false,
                    hasMore = false,
                    warningMessage = UserFacingErrorMapper.mapThrowable(err, "WallpaperRepository", "fetchLiveWallpapers"),
                )
            }
        }




        val isHomeTrending = query == HOME_TRENDING_KEY
        if (page > 1 || isHomeTrending) {
            return@coroutineScope WallpaperFetchResult(
                wallpapers = emptyList(),
                isFromCache = false,
                hasMore = false,
            )
        }




        if (isCacheFreshAndEligible(
                cacheKey = cacheKey,
                query = query,
                sort = filter.sort,
                isLive = true,
                forceRefresh = forceRefresh,
            ) && staleCache.isNotEmpty()
        ) {
            return@coroutineScope WallpaperFetchResult(
                wallpapers = staleCache.map { it.toDomain() },
                isFromCache = true,
                hasMore = false,
            )
        }




        val baseQuery = query
        val searchTerm = if (baseQuery.equals("anime", ignoreCase = true)) {
            "anime"
        } else {
            "$baseQuery anime"
        }




        val animeWallpaperTask = async {
            safeApiCall("Reddit/Animewallpaper-live") {
                redditApi.searchSubreddit(
                    subreddit = "Animewallpaper",
                    query = baseQuery,
                    sort = filter.sort.redditSort,
                    limit = 50,
                )
            }
        }
        val wallpaperEngineTask = async {
            safeApiCall("Reddit/wallpaperengine-live") {
                redditApi.searchSubreddit(
                    subreddit = "wallpaperengine",
                    query = searchTerm,
                    sort = filter.sort.redditSort,
                    limit = 50,
                )
            }
        }
        val animeGifsTask = async {
            safeApiCall("Reddit/animegifs-live") {
                redditApi.searchSubreddit(
                    subreddit = "animegifs",
                    query = baseQuery,
                    sort = filter.sort.redditSort,
                    limit = 40,
                )
            }
        }
        val shortClipsTask = async {
            safeApiCall("Reddit/AnimeShortClips-live") {
                redditApi.searchSubreddit(
                    subreddit = "AnimeShortClips",
                    query = baseQuery,
                    sort = "top",
                    limit = 30,
                )
            }
        }




        val outcomes = listOf(
            animeWallpaperTask.await(),
            wallpaperEngineTask.await(),
            animeGifsTask.await(),
            shortClipsTask.await(),
        )
        val results = outcomes.mapNotNull { (it as? ApiCallOutcome.Success)?.response }
        val allFailed = outcomes.all { it is ApiCallOutcome.NetworkFailure || it is ApiCallOutcome.HttpFailure }




        val liveWallpapers = mutableListOf<AppWallpaper>()




        results.forEach { response ->
            response.body()?.data?.children.orEmpty().forEach { child ->
                val post = child.data ?: return@forEach
                val postId = post.id?.trim()?.takeIf { it.isNotEmpty() } ?: return@forEach
                if (post.over18 == true) return@forEach




                val mp4Url = extractMp4Url(post) ?: return@forEach
                val thumb = resolveRedditThumbnail(post) ?: return@forEach
                val videoMeta = post.secureMedia?.redditVideo
                    ?: post.media?.redditVideo
                    ?: post.preview?.redditVideoPreview
                val previewSource = post.preview?.images.orEmpty().firstOrNull()?.source
                val w = (videoMeta?.width ?: previewSource?.width ?: 1080).coerceAtLeast(480)
                val h = (videoMeta?.height ?: previewSource?.height ?: 1920).coerceAtLeast(640)




                val postTitle = post.title.orEmpty()
                val displaySeries = if (isHomeTrending) postTitle.ifBlank { "Live Anime" } else query
                liveWallpapers.add(
                    AppWallpaper(
                        id = "live_$postId",
                        title = postTitle.ifBlank { "$displaySeries Live Loop" },
                        animeSeries = displaySeries,
                        imageUrl = thumb,
                        thumbnailUrl = thumb,
                        videoUrl = mp4Url,
                        isLive = true,
                        width = w,
                        height = h,
                        source = "Reddit MP4",
                    ),
                )
            }
        }




        val distinctLive = liveWallpapers.distinctBy { it.id }.shuffled()
        if (distinctLive.isNotEmpty()) {
            val now = clock()
            val category = CacheExpiryPolicy.resolveCategory(
                query = query,
                sort = filter.sort,
                isLive = true,
            )
            val ttlMillis = CacheExpiryPolicy.ttlMillisFor(
                query = query,
                sort = filter.sort,
                isLive = true,
            )
            wallpaperDao.replaceCacheForKey(
                cacheKey = cacheKey,
                items = distinctLive.mapIndexed { idx, w -> w.toCacheEntity(cacheKey, idx, category, now) },
                timestampMillis = now,
                category = category,
                expiresAtMillis = now + ttlMillis,
            )
            WallpaperFetchResult(wallpapers = distinctLive, isFromCache = false, hasMore = false)
        } else if (staleCache.isNotEmpty()) {
            WallpaperFetchResult(
                wallpapers = staleCache.map { it.toDomain() },
                isFromCache = true,
                hasMore = false,
                warningMessage = if (allFailed) {
                    "Network error while loading live wallpapers. Showing cached results."
                } else {
                    "Showing cached live MP4 wallpapers."
                },
            )
        } else {
            WallpaperFetchResult(
                wallpapers = emptyList(),
                hasMore = false,
                warningMessage = if (allFailed) {
                    "Unable to reach live wallpaper sources. Check your connection and try again."
                } else {
                    null
                },
            )
        }
    }




    private fun sanitizeHttpsUrl(rawUrl: String?): String? {
        val cleaned = rawUrl?.replace("&amp;", "&")?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val upgraded = if (cleaned.startsWith("http://", ignoreCase = true)) {
            "https://" + cleaned.substring(7)
        } else {
            cleaned
        }
        val parsed = upgraded.toHttpUrlOrNull() ?: return null
        return if (parsed.isHttps) parsed.toString() else null
    }




    private fun extractMp4Url(post: RedditPost): String? {
        val rawUrl = post.url.orEmpty()
        if (rawUrl.substringBefore("?").endsWith(".mp4", ignoreCase = true)) {
            sanitizeHttpsUrl(rawUrl)?.let { return it }
        }
        val redditVideo = post.secureMedia?.redditVideo
            ?: post.media?.redditVideo
            ?: post.preview?.redditVideoPreview
        val fallback = sanitizeHttpsUrl(redditVideo?.fallbackUrl)
        if (fallback != null && fallback.contains(".mp4", ignoreCase = true)) {
            return fallback
        }
        val mp4Variant = sanitizeHttpsUrl(
            post.preview?.images.orEmpty().firstOrNull()?.variants?.mp4?.source?.url,
        )
        if (mp4Variant != null) {
            return mp4Variant
        }
        return null
    }




    private fun resolveRedditThumbnail(post: RedditPost): String? {
        val resolutions = post.preview?.images.orEmpty().firstOrNull()?.resolutions.orEmpty()
        val medium = resolutions.firstOrNull { (it.width ?: 0) in 320..720 } ?: resolutions.lastOrNull()
        sanitizeHttpsUrl(medium?.url)?.let { return it }
        sanitizeHttpsUrl(post.thumbnail)?.let { return it }
        return sanitizeHttpsUrl(post.preview?.images.orEmpty().firstOrNull()?.source?.url)
    }




    private fun buildCacheKey(
        query: String,
        isLive: Boolean,
        filter: WallpaperFilter,
        page: Int,
    ): String {
        val type = if (isLive) "live" else "static_v3"
        return listOf(type, query.lowercase(), filter.resolution.name, filter.sort.name, filter.ratio.name, "p" + page).joinToString(":")
    }




    private fun CachedWallpaperEntity.toDomain(): AppWallpaper = AppWallpaper(
        id = wallpaperId,
        title = title,
        animeSeries = animeSeries,
        imageUrl = imageUrl,
        thumbnailUrl = thumbnailUrl,
        videoUrl = videoUrl,
        isLive = isLive,
        width = width,
        height = height,
        source = source,
    )




    private fun AppWallpaper.toCacheEntity(
        cacheKey: String,
        index: Int,
        category: String,
        cachedAt: Long,
    ): CachedWallpaperEntity =
        CachedWallpaperEntity(
            cacheKey = cacheKey,
            wallpaperId = id,
            title = title,
            animeSeries = animeSeries,
            imageUrl = imageUrl,
            thumbnailUrl = thumbnailUrl,
            videoUrl = videoUrl,
            isLive = isLive,
            width = width,
            height = height,
            source = source,
            positionIndex = index,
            category = category,
            cachedAt = cachedAt,
        )
}
