package com.example.ui.state

import android.app.Application
import com.example.core.util.UserFacingErrorMapper
import com.example.data.repository.AiWallpaperRepository
import com.example.data.repository.LiveWallpaperRepository
import com.example.data.repository.MatchingWallpaperRepository
import com.example.data.repository.StaticCatalogRepository
import com.example.data.repository.WallpaperRepository
import com.example.domain.model.AnimeCatalog
import com.example.domain.model.AnimeCategory
import com.example.domain.model.AnimeSeriesPreview
import com.example.domain.model.AppWallpaper
import com.example.domain.model.LiveFilterState
import com.example.domain.model.SeriesCollectionItem
import com.example.domain.model.WallpaperFilter
import com.example.ui.components.SidebarCategoryItem
import com.example.ui.components.SidebarCategoryOrder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

/**
 * Coordinates CollectionScreen hydration, KuroSideDrawer categories, 200+ Anime Series filtering,
 * 4-thumbnail preview strips, and Anime Series detail pagination.
 */
internal class CollectionCoordinator(
    private val app: Application,
    private val scope: CoroutineScope,
    private val currentFilter: () -> WallpaperFilter,
    private val repository: WallpaperRepository,
    private val staticCatalogRepository: StaticCatalogRepository,
    private val liveWallpaperRepository: LiveWallpaperRepository,
    private val matchingWallpaperRepository: MatchingWallpaperRepository,
    private val aiWallpaperRepository: AiWallpaperRepository,
) {
    private val _categories = MutableStateFlow(AnimeCatalog.allTwoHundred)
    private val _categoryFilterText = MutableStateFlow("")
    val categoryFilterText: StateFlow<String> = _categoryFilterText.asStateFlow()

    private var categoryPreviewJob: Job? = null
    private val categoryPreviewSemaphore = Semaphore(permits = 3)
    private val inFlightCategoryPreviewIds = ConcurrentHashMap.newKeySet<String>()
    private var collectionDetailJob: Job? = null
    private var collectionLoadMoreJob: Job? = null
    private var collectionLoadJob: Job? = null

    private val _animeCategoryPreviews = MutableStateFlow<Map<String, AnimeSeriesPreview>>(emptyMap())
    val animeCategoryPreviews: StateFlow<Map<String, AnimeSeriesPreview>> = _animeCategoryPreviews.asStateFlow()

    private val _collectionDetailState = MutableStateFlow(CollectionDetailState())
    val collectionDetailState: StateFlow<CollectionDetailState> = _collectionDetailState.asStateFlow()

    private val _isCollectionLoading = MutableStateFlow(false)
    val isCollectionLoading: StateFlow<Boolean> = _isCollectionLoading.asStateFlow()

    private val _collectionErrorMessage = MutableStateFlow<String?>(null)
    val collectionErrorMessage: StateFlow<String?> = _collectionErrorMessage.asStateFlow()

    val sidebarCategories: StateFlow<List<SidebarCategoryItem>> =
        combine(
            staticCatalogRepository.catalogFacets,
            liveWallpaperRepository.catalogFacets,
        ) { staticFacets, liveFacets ->
            val staticCounts = staticFacets.dynamicCategories.associate { it.name to it.count }
            val liveCounts = liveFacets.categories.associate { it.label to it.count }
            SidebarCategoryOrder.buildOrderedCategories(
                staticCategories = staticCounts,
                liveCategories = liveCounts,
            )
        }
            .flowOn(Dispatchers.Default)
            .stateIn(
                scope,
                SharingStarted.WhileSubscribed(5000),
                SidebarCategoryOrder.buildOrderedCategories(emptyMap(), emptyMap()),
            )

    val collectionLiveWallpapers: StateFlow<List<AppWallpaper>> =
        liveWallpaperRepository.catalogFacets
            .map {
                withContext(Dispatchers.Default) {
                    liveWallpaperRepository
                        .getCachedCatalogSnapshot(LiveFilterState(), page = 1, pageSize = 12)
                        ?.items
                        .orEmpty()
                }
            }
            .stateIn(scope, SharingStarted.WhileSubscribed(5000), emptyList())

    val collectionMoreWallpapers: StateFlow<List<AppWallpaper>> =
        aiWallpaperRepository.items
            .map { items -> items.distinctBy { it.id }.take(24) }
            .stateIn(scope, SharingStarted.WhileSubscribed(5000), emptyList())

    val collectionTopAnimeSeries: StateFlow<List<SeriesCollectionItem>> =
        staticCatalogRepository.catalogFacets
            .map { facets ->
                withContext(Dispatchers.Default) {
                    facets.allSeriesCollections
                        .filterNot { it.normalizedKey == StaticCatalogRepository.OTHER_SERIES_KEY }
                        .sortedByDescending { it.totalCount }
                        .take(4)
                }
            }
            .stateIn(scope, SharingStarted.WhileSubscribed(5000), emptyList())

    val collectionPopularChips: StateFlow<List<CollectionChipItem>> =
        staticCatalogRepository.catalogFacets
            .map { facets ->
                withContext(Dispatchers.Default) {
                    val seen = HashSet<String>()
                    val combined = ArrayList<CollectionChipItem>(18)
                    facets.popularSeries.take(8).forEach { series ->
                        val key = series.displayName.trim().lowercase()
                        if (key.isNotEmpty() && seen.add(key)) {
                            combined.add(
                                CollectionChipItem(
                                    label = series.displayName,
                                    query = series.displayName,
                                    isTag = false,
                                ),
                            )
                        }
                    }
                    facets.popularTags.take(10).forEach { tag ->
                        val clean = tag.tag.trim().removePrefix("#").trim()
                        val key = clean.lowercase()
                        if (key.isNotEmpty() && seen.add(key)) {
                            combined.add(
                                CollectionChipItem(
                                    label = "#$clean",
                                    query = clean,
                                    isTag = true,
                                ),
                            )
                        }
                    }
                    combined
                }
            }
            .stateIn(scope, SharingStarted.WhileSubscribed(5000), emptyList())

    val filteredCategories: StateFlow<List<AnimeCategory>> =
        combine(_categories, _categoryFilterText) { all, query ->
            val trimmed = query.trim()
            if (trimmed.isEmpty()) {
                all
            } else {
                all.filter {
                    it.title.contains(trimmed, ignoreCase = true) ||
                            it.genreTag.contains(trimmed, ignoreCase = true)
                }
            }
        }
            .flowOn(Dispatchers.Default)
            .stateIn(scope, SharingStarted.WhileSubscribed(5000), AnimeCatalog.allTwoHundred)

    fun ensureCollectionDataLoaded(forceRefresh: Boolean = false) {
        val needsStatic = forceRefresh || !staticCatalogRepository.hasCatalogInMemory
        val needsLive = forceRefresh ||
                (collectionLiveWallpapers.value.isEmpty() && !liveWallpaperRepository.hasCatalogInMemory)
        val needsMatching = forceRefresh || !matchingWallpaperRepository.hasItemsInMemory
        val needsAiArt = forceRefresh || !aiWallpaperRepository.hasItemsInMemory
        if (!needsStatic && !needsLive && !needsMatching && !needsAiArt) {
            _collectionErrorMessage.value = null
            return
        }
        if (!forceRefresh && collectionLoadJob?.isActive == true) return
        if (forceRefresh) {
            collectionLoadJob?.cancel()
        }
        collectionLoadJob = scope.launch {
            _isCollectionLoading.value = true
            _collectionErrorMessage.value = null
            try {
                var firstError: Throwable? = null
                coroutineScope {
                    val jobs = buildList {
                        if (needsStatic) {
                            add(
                                async {
                                    runCatching {
                                        if (forceRefresh) {
                                            staticCatalogRepository.fetchWallpapersJson(forceRefresh = true)
                                        } else {
                                            repository.warmupStaticCatalog()
                                        }
                                    }.onFailure { err ->
                                        if (err is CancellationException) throw err
                                        if (firstError == null) firstError = err
                                    }
                                },
                            )
                        }
                        if (needsLive) {
                            add(
                                async {
                                    runCatching {
                                        liveWallpaperRepository.fetchLiveWallpapers(forceRefresh = forceRefresh)
                                    }.onFailure { err ->
                                        if (err is CancellationException) throw err
                                        if (firstError == null) firstError = err
                                    }
                                },
                            )
                        }
                        if (needsMatching) {
                            add(
                                async {
                                    runCatching {
                                        matchingWallpaperRepository.loadMatchingWallpapers(forceRefresh = forceRefresh)
                                    }.onFailure { err ->
                                        if (err is CancellationException) throw err
                                        if (firstError == null) firstError = err
                                    }
                                },
                            )
                        }
                        if (needsAiArt) {
                            add(
                                async {
                                    runCatching {
                                        aiWallpaperRepository.getAiWallpapers(forceRefresh = forceRefresh)
                                    }.onFailure { err ->
                                        if (err is CancellationException) throw err
                                        if (firstError == null) firstError = err
                                    }
                                },
                            )
                        }
                    }
                    jobs.awaitAll()
                }
                val hasAnyCollectionContent = staticCatalogRepository.hasCatalogInMemory ||
                        liveWallpaperRepository.hasCatalogInMemory ||
                        matchingWallpaperRepository.hasItemsInMemory ||
                        aiWallpaperRepository.hasItemsInMemory
                if (!hasAnyCollectionContent) {
                    _collectionErrorMessage.value = matchingWallpaperRepository.errorMessage.value
                        ?: aiWallpaperRepository.errorMessage.value
                                ?: firstError?.let {
                            UserFacingErrorMapper.mapThrowable(it, "MainViewModel", "ensureCollectionDataLoaded")
                        }
                                ?: "Unable to load collections. Check your internet connection and tap Retry."
                } else {
                    _collectionErrorMessage.value = null
                }
            } finally {
                _isCollectionLoading.value = false
            }
        }
    }

    fun retryCollectionData() {
        ensureCollectionDataLoaded(forceRefresh = true)
    }

    fun updateCategorySearch(query: String) {
        _categoryFilterText.value = query
    }

    fun requestAnimeCategoryPreviews(visibleCategories: List<AnimeCategory>) {
        if (visibleCategories.isEmpty()) return
        val activeFilter = currentFilter()

        categoryPreviewJob?.cancel()
        categoryPreviewJob = scope.launch {
            for (category in visibleCategories) {
                val existing = _animeCategoryPreviews.value[category.id]
                if (existing != null && existing.thumbnailUrls.size >= 4 && !existing.isLoading) continue
                val cached = repository.getCachedAnimeCategoryPreview(category, activeFilter)
                if (cached != null && cached.thumbnailUrls.isNotEmpty()) {
                    _animeCategoryPreviews.update { map -> map + (category.id to cached) }
                }
            }

            delay(250L)

            for (category in visibleCategories) {
                val current = _animeCategoryPreviews.value[category.id]
                if (current != null && current.thumbnailUrls.size >= 4 && current.totalCount > 4 && !current.isLoading) {
                    continue
                }
                if (!inFlightCategoryPreviewIds.add(category.id)) {
                    continue
                }
                if (current == null || current.thumbnailUrls.isEmpty()) {
                    _animeCategoryPreviews.update { map ->
                        map + (
                                category.id to AnimeSeriesPreview(
                                    categoryId = category.id,
                                    isLoading = true,
                                )
                                )
                    }
                }
                launch {
                    try {
                        categoryPreviewSemaphore.withPermit {
                            val fetched = try {
                                repository.fetchAnimeCategoryPreview(category, activeFilter)
                            } catch (e: CancellationException) {
                                throw e
                            } catch (_: Exception) {
                                current?.copy(isLoading = false)
                                    ?: AnimeSeriesPreview(categoryId = category.id, isLoading = false)
                            }
                            _animeCategoryPreviews.update { map -> map + (category.id to fetched) }
                            if (fetched.thumbnailUrls.isNotEmpty()) {
                                enqueueCoilImageWarmup(app, fetched.thumbnailUrls, widthPx = 240, heightPx = 420)
                            }
                        }
                    } finally {
                        inFlightCategoryPreviewIds.remove(category.id)
                    }
                }
            }
        }
    }

    fun openAnimeCategoryInDetail(category: AnimeCategory) {
        collectionDetailJob?.cancel()
        collectionLoadMoreJob?.cancel()
        val activeFilter = currentFilter()
        val preview = _animeCategoryPreviews.value[category.id]
        val initialItems = preview?.wallpapers.orEmpty()
        val initialTotal = maxOf(preview?.totalCount ?: 0, initialItems.size)
        val initialHasMore = initialItems.isNotEmpty() &&
                (initialItems.size < initialTotal || initialItems.size >= 18)

        _collectionDetailState.value = CollectionDetailState(
            category = category,
            items = initialItems,
            totalCount = initialTotal,
            currentPage = 1,
            hasMore = initialHasMore,
            isLoadingInitial = initialItems.isEmpty(),
            isLoadingMore = false,
        )

        if (initialItems.isEmpty()) {
            collectionDetailJob = scope.launch {
                val fetched = try {
                    repository.fetchAnimeCategoryPreview(category, activeFilter)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    AnimeSeriesPreview(categoryId = category.id, isLoading = false)
                }
                _animeCategoryPreviews.update { map -> map + (category.id to fetched) }
                val loadedItems = fetched.wallpapers
                val resolvedTotal = maxOf(fetched.totalCount, loadedItems.size)
                val hasMore = loadedItems.isNotEmpty() &&
                        (loadedItems.size < resolvedTotal || loadedItems.size >= 18)
                _collectionDetailState.update { state ->
                    if (state.category?.id != category.id) return@update state
                    state.copy(
                        items = loadedItems,
                        totalCount = resolvedTotal,
                        currentPage = 1,
                        hasMore = hasMore,
                        isLoadingInitial = false,
                    )
                }
            }
        }
    }

    fun loadMoreCollectionDetail() {
        val current = _collectionDetailState.value
        val category = current.category ?: return
        if (current.isLoadingInitial || current.isLoadingMore || !current.hasMore) return

        val nextPage = current.currentPage + 1
        val activeFilter = currentFilter()
        _collectionDetailState.update { it.copy(isLoadingMore = true) }

        collectionLoadMoreJob?.cancel()
        collectionLoadMoreJob = scope.launch {
            try {
                val result = repository.fetchAnimeCategoryDetailPage(
                    category = category,
                    filter = activeFilter,
                    page = nextPage,
                )
                _collectionDetailState.update { state ->
                    if (state.category?.id != category.id) {
                        return@update state.copy(isLoadingMore = false)
                    }
                    val merged = (state.items + result.wallpapers).distinctBy { it.id }
                    val addedNew = merged.size > state.items.size
                    val updatedTotal = maxOf(state.totalCount, result.totalCount, merged.size)
                    state.copy(
                        items = merged,
                        totalCount = updatedTotal,
                        currentPage = if (addedNew) nextPage else state.currentPage,
                        hasMore = result.hasMore && addedNew,
                        isLoadingMore = false,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                _collectionDetailState.update { it.copy(isLoadingMore = false) }
            } finally {
                if (_collectionDetailState.value.isLoadingMore) {
                    _collectionDetailState.update { it.copy(isLoadingMore = false) }
                }
            }
        }
    }
}
