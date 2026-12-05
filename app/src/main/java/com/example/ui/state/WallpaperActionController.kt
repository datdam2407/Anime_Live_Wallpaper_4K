package com.example.ui.state

import android.app.Application
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import coil.imageLoader
import com.example.core.util.UserFacingErrorMapper
import com.example.data.local.SettingsDataStore
import com.example.data.local.UserSettings
import com.example.data.remote.NetworkClient
import com.example.data.remote.NetworkModule
import com.example.data.repository.LiveWallpaperRepository
import com.example.data.repository.WallpaperRepository
import com.example.domain.model.AppWallpaper
import com.example.domain.model.DoubleWallpaperItem
import com.example.domain.model.MatchingWallpaperItem
import com.example.domain.model.SpatialWallpaperItem
import com.example.domain.model.WallpaperColorFilter
import com.example.domain.model.WallpaperScaleMode
import com.example.domain.model.WallpaperTarget
import com.example.domain.model.buildWallpaperColorMatrix
import com.example.domain.model.isIdentityWallpaperColorTransform
import com.example.spatial.SpatialWallpaperStorage
import com.example.ui.screens.DetailVideoPreviewCache
import com.example.util.BitmapCropper
import com.example.util.LiveWallpaperHelper
import com.example.util.MediaDownloadManager
import com.kuroanimelivewallpapers.app.R
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.io.File
import java.io.IOException

/**
 * Coordinates wallpaper apply, Gallery download, share, cache eviction, and request email flows
 * across Static, Double, Matching, 3D Spatial, and Live wallpapers.
 */
internal class WallpaperActionController(
    private val app: Application,
    private val scope: CoroutineScope,
    private val repository: WallpaperRepository,
    private val liveWallpaperRepository: LiveWallpaperRepository,
    private val settingsStore: SettingsDataStore,
    private val settings: StateFlow<UserSettings>,
    private val bitmapCropper: BitmapCropper,
    private val mediaDownloadManager: MediaDownloadManager,
    private val emitEvent: suspend (UiEvent) -> Unit,
) {
    private val _detailActionState = MutableStateFlow(DetailActionState())
    val detailActionState: StateFlow<DetailActionState> = _detailActionState.asStateFlow()

    private fun isWifiConnected(): Boolean {
        val cm = app.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return false
        val activeNetwork = cm.activeNetwork ?: return false
        val capabilities = cm.getNetworkCapabilities(activeNetwork) ?: return false
        return capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
    }

    private fun isBlockedByWifiOnly(): Boolean {
        if (!settings.value.wifiOnlyDownloads) return false
        if (isWifiConnected()) return false
        scope.launch {
            emitEvent(
                UiEvent.ShowMessage(
                    "Wi-Fi only downloads enabled. Connect to Wi-Fi or turn this off in Settings.",
                ),
            )
        }
        return true
    }

    fun dismissAppliedSuccess() {
        _detailActionState.update { it.copy(appliedSuccessTarget = null) }
    }

    fun setStaticWallpaper(
        wallpaper: AppWallpaper,
        target: WallpaperTarget,
        scaleMode: WallpaperScaleMode = WallpaperScaleMode.CENTER_CROP,
        filter: WallpaperColorFilter = WallpaperColorFilter.ORIGINAL,
        brightness: Float = 1.0f,
    ) {
        if (_detailActionState.value.isProcessingAction) return
        if (isBlockedByWifiOnly()) return

        val matrixValues = if (isIdentityWallpaperColorTransform(filter, brightness)) {
            null
        } else {
            buildWallpaperColorMatrix(filter, brightness)
        }

        if (!settings.value.useKuroDirectInstaller) {
            val imageUrl = wallpaper.imageUrl.ifBlank { wallpaper.thumbnailUrl }
            if (imageUrl.isBlank()) return
            scope.launch {
                _detailActionState.update {
                    it.copy(
                        isProcessingAction = true,
                        liveDownloadProgress = null,
                        processingLabel = "Preparing system wallpaper chooser…",
                        appliedSuccessTarget = null,
                    )
                }
                val fileResult = if (matrixValues != null) {
                    val filteredFile = withContext(Dispatchers.IO) {
                        val shareDir = File(app.cacheDir, "shared_matching").apply { mkdirs() }
                        val cutoffMs = System.currentTimeMillis() - 60L * 60L * 1000L
                        shareDir.listFiles()?.forEach { existing ->
                            if (
                                existing.isFile &&
                                existing.name.startsWith("attach_filtered_") &&
                                existing.name.endsWith(".jpg") &&
                                existing.lastModified() < cutoffMs
                            ) {
                                runCatching { existing.delete() }
                            }
                        }
                        val safeId = wallpaper.id.replace(Regex("[^A-Za-z0-9._-]"), "_").take(48).ifEmpty { "wp" }
                        File(shareDir, "attach_filtered_${safeId}_${System.currentTimeMillis()}.jpg")
                    }
                    bitmapCropper.renderFilteredWallpaperToFile(
                        imageUrl = imageUrl,
                        fallbackThumbnailUrl = wallpaper.thumbnailUrl,
                        colorMatrixValues = matrixValues,
                        destinationFile = filteredFile,
                    )
                } else {
                    mediaDownloadManager.downloadImageToShareCache(
                        imageUrl = imageUrl,
                        filePrefix = "attach_${wallpaper.id}",
                    )
                }
                _detailActionState.update {
                    it.copy(
                        isProcessingAction = false,
                        liveDownloadProgress = null,
                        processingLabel = null,
                    )
                }
                fileResult.fold(
                    onSuccess = { file ->
                        emitEvent(
                            UiEvent.LaunchSystemWallpaperAttach(
                                file = file,
                                title = wallpaper.title,
                            ),
                        )
                    },
                    onFailure = { err ->
                        emitEvent(
                            UiEvent.ShowMessage(
                                UserFacingErrorMapper.mapThrowable(err, "MainViewModel", "systemInstaller"),
                            ),
                        )
                    },
                )
            }
            return
        }

        scope.launch {
            _detailActionState.update {
                it.copy(
                    isProcessingAction = true,
                    liveDownloadProgress = 2,
                    processingLabel = "Preparing wallpaper…",
                )
            }
            val result = bitmapCropper.setStaticWallpaper(
                imageUrl = wallpaper.imageUrl,
                target = target,
                fallbackThumbnailUrl = wallpaper.thumbnailUrl,
                scaleMode = scaleMode,
                colorMatrixValues = matrixValues,
                onProgress = { percent, statusLabel ->
                    _detailActionState.update { state ->
                        state.copy(
                            isProcessingAction = true,
                            liveDownloadProgress = percent.coerceIn(0, 100),
                            processingLabel = statusLabel,
                        )
                    }
                },
            )
            _detailActionState.update {
                it.copy(
                    isProcessingAction = false,
                    liveDownloadProgress = null,
                    processingLabel = null,
                )
            }
            result.fold(
                onSuccess = {
                    _detailActionState.update { it.copy(appliedSuccessTarget = target.label) }
                    emitEvent(UiEvent.WallpaperApplied)
                },
                onFailure = { err ->
                    emitEvent(
                        UiEvent.ShowMessage(
                            UserFacingErrorMapper.mapThrowable(err, "MainViewModel", "setStaticWallpaper"),
                        ),
                    )
                },
            )
        }
    }

    fun downloadFilteredWallpaper(
        wallpaper: AppWallpaper,
        filter: WallpaperColorFilter = WallpaperColorFilter.ORIGINAL,
        brightness: Float = 1.0f,
        cropToPortrait: Boolean = false,
    ) {
        if (_detailActionState.value.isProcessingAction) return
        if (isBlockedByWifiOnly()) return
        val matrixValues = if (isIdentityWallpaperColorTransform(filter, brightness)) {
            null
        } else {
            buildWallpaperColorMatrix(filter, brightness)
        }
        scope.launch {
            _detailActionState.update {
                it.copy(
                    isProcessingAction = true,
                    liveDownloadProgress = 4,
                    processingLabel = if (cropToPortrait) {
                        "Preparing Portrait download…"
                    } else {
                        "Preparing Original download…"
                    },
                )
            }
            val result = bitmapCropper.downloadFilteredWallpaperToGallery(
                imageUrl = wallpaper.imageUrl,
                wallpaperId = wallpaper.id,
                fallbackThumbnailUrl = wallpaper.thumbnailUrl,
                colorMatrixValues = matrixValues,
                cropToPortrait = cropToPortrait,
                onProgress = { percent, statusLabel ->
                    _detailActionState.update { state ->
                        state.copy(
                            isProcessingAction = true,
                            liveDownloadProgress = percent.coerceIn(0, 100),
                            processingLabel = statusLabel,
                        )
                    }
                },
            )
            _detailActionState.update {
                it.copy(
                    isProcessingAction = false,
                    liveDownloadProgress = null,
                    processingLabel = null,
                )
            }
            result.fold(
                onSuccess = {
                    val label = if (cropToPortrait) "Portrait" else "Original"
                    emitEvent(UiEvent.ShowMessage("Saved $label wallpaper to Gallery (Pictures/KuroWall)!"))
                },
                onFailure = { err ->
                    emitEvent(
                        UiEvent.ShowMessage(
                            UserFacingErrorMapper.mapThrowable(err, "MainViewModel", "downloadFilteredWallpaper"),
                        ),
                    )
                },
            )
        }
    }

    fun applyDoubleWallpaper(item: DoubleWallpaperItem) {
        if (_detailActionState.value.isProcessingAction) return
        if (isBlockedByWifiOnly()) return
        _detailActionState.update {
            it.copy(
                isProcessingAction = true,
                liveDownloadProgress = 4,
                processingLabel = "Preparing Double Wallpaper…",
                appliedSuccessTarget = null,
            )
        }
        scope.launch {
            val result = bitmapCropper.setDoubleWallpaper(
                lockImageUrl = item.lockFullUrl.ifBlank { item.lockThumbUrl },
                homeImageUrl = item.homeFullUrl.ifBlank { item.homeThumbUrl },
                onProgress = { percent, statusLabel ->
                    _detailActionState.update { state ->
                        state.copy(
                            isProcessingAction = true,
                            liveDownloadProgress = percent.coerceIn(0, 100),
                            processingLabel = statusLabel,
                        )
                    }
                },
            )
            result.fold(
                onSuccess = {
                    _detailActionState.update {
                        it.copy(
                            isProcessingAction = false,
                            liveDownloadProgress = null,
                            processingLabel = null,
                            appliedSuccessTarget = "Lockscreen & Homescreen",
                        )
                    }
                    emitEvent(UiEvent.WallpaperApplied)
                },
                onFailure = { err ->
                    _detailActionState.update {
                        it.copy(
                            isProcessingAction = false,
                            liveDownloadProgress = null,
                            processingLabel = null,
                        )
                    }
                    emitEvent(
                        UiEvent.ShowMessage(
                            UserFacingErrorMapper.mapThrowable(err, "MainViewModel", "applyDoubleWallpaper"),
                        ),
                    )
                },
            )
        }
    }

    fun downloadDoubleWallpaperPair(item: DoubleWallpaperItem) {
        if (_detailActionState.value.isProcessingAction) return
        if (isBlockedByWifiOnly()) return
        _detailActionState.update {
            it.copy(
                isProcessingAction = true,
                liveDownloadProgress = 4,
                processingLabel = "Saving Double Wallpaper pair…",
                appliedSuccessTarget = null,
            )
        }
        scope.launch {
            val result = bitmapCropper.downloadDoubleWallpaperPairToGallery(
                lockImageUrl = item.lockFullUrl.ifBlank { item.lockThumbUrl },
                homeImageUrl = item.homeFullUrl.ifBlank { item.homeThumbUrl },
                pairId = item.id,
                onProgress = { percent, statusLabel ->
                    _detailActionState.update { state ->
                        state.copy(
                            isProcessingAction = true,
                            liveDownloadProgress = percent.coerceIn(0, 100),
                            processingLabel = statusLabel,
                        )
                    }
                },
            )
            result.fold(
                onSuccess = {
                    _detailActionState.update {
                        it.copy(
                            isProcessingAction = false,
                            liveDownloadProgress = null,
                            processingLabel = null,
                        )
                    }
                    emitEvent(
                        UiEvent.ShowMessage("Saved Lockscreen & Homescreen wallpapers to Gallery (Pictures/KuroWall)!"),
                    )
                },
                onFailure = { err ->
                    _detailActionState.update {
                        it.copy(
                            isProcessingAction = false,
                            liveDownloadProgress = null,
                            processingLabel = null,
                        )
                    }
                    emitEvent(
                        UiEvent.ShowMessage(
                            UserFacingErrorMapper.mapThrowable(err, "MainViewModel", "downloadDoubleWallpaperPair"),
                        ),
                    )
                },
            )
        }
    }

    fun downloadMatchingPartToGallery(item: MatchingWallpaperItem, partIndex: Int) {
        if (_detailActionState.value.isProcessingAction) return
        if (isBlockedByWifiOnly()) return
        val safeIndex = partIndex.coerceIn(0, (item.parts.size - 1).coerceAtLeast(0))
        val part = item.parts.getOrNull(safeIndex) ?: return
        _detailActionState.update {
            it.copy(
                isProcessingAction = true,
                liveDownloadProgress = null,
                processingLabel = "Saving ${part.label} to Gallery…",
                appliedSuccessTarget = null,
            )
        }
        scope.launch {
            val result = mediaDownloadManager.saveToGallery(item.toAppWallpaper(safeIndex))
            result.fold(
                onSuccess = {
                    _detailActionState.update {
                        it.copy(
                            isProcessingAction = false,
                            liveDownloadProgress = null,
                            processingLabel = null,
                        )
                    }
                    emitEvent(
                        UiEvent.ShowMessage("Saved ${part.label} to Gallery (Pictures/KuroWall)!"),
                    )
                },
                onFailure = { err ->
                    _detailActionState.update {
                        it.copy(
                            isProcessingAction = false,
                            liveDownloadProgress = null,
                            processingLabel = null,
                        )
                    }
                    emitEvent(
                        UiEvent.ShowMessage(
                            UserFacingErrorMapper.mapThrowable(err, "MainViewModel", "downloadMatchingPartToGallery"),
                        ),
                    )
                },
            )
        }
    }

    fun shareMatchingPartToFriend(item: MatchingWallpaperItem, partIndex: Int) {
        if (_detailActionState.value.isProcessingAction) return
        if (isBlockedByWifiOnly()) return
        val safeIndex = partIndex.coerceIn(0, (item.parts.size - 1).coerceAtLeast(0))
        val part = item.parts.getOrNull(safeIndex) ?: return
        val imageUrl = part.fullUrl.ifBlank { part.thumbUrl }
        if (imageUrl.isBlank()) return

        _detailActionState.update {
            it.copy(
                isProcessingAction = true,
                liveDownloadProgress = null,
                processingLabel = "Preparing ${part.label} to share…",
                appliedSuccessTarget = null,
            )
        }
        scope.launch {
            val result = mediaDownloadManager.downloadImageToShareCache(
                imageUrl = imageUrl,
                filePrefix = "${item.id}_p${safeIndex + 1}",
            )
            result.fold(
                onSuccess = { file ->
                    _detailActionState.update {
                        it.copy(
                            isProcessingAction = false,
                            liveDownloadProgress = null,
                            processingLabel = null,
                        )
                    }
                    emitEvent(
                        UiEvent.ShareImageFile(
                            file = file,
                            title = item.title,
                            partLabel = part.label,
                        ),
                    )
                },
                onFailure = { err ->
                    _detailActionState.update {
                        it.copy(
                            isProcessingAction = false,
                            liveDownloadProgress = null,
                            processingLabel = null,
                        )
                    }
                    emitEvent(
                        UiEvent.ShowMessage(
                            UserFacingErrorMapper.mapThrowable(err, "MainViewModel", "shareMatchingPartToFriend"),
                        ),
                    )
                },
            )
        }
    }

    fun shareWallpaperImage(wallpaper: AppWallpaper) {
        if (_detailActionState.value.isProcessingAction) return
        if (isBlockedByWifiOnly()) return
        val imageUrl = wallpaper.imageUrl.ifBlank { wallpaper.thumbnailUrl }
        if (imageUrl.isBlank()) return

        _detailActionState.update {
            it.copy(
                isProcessingAction = true,
                liveDownloadProgress = null,
                processingLabel = "Preparing wallpaper to share…",
                appliedSuccessTarget = null,
            )
        }
        scope.launch {
            val result = mediaDownloadManager.downloadImageToShareCache(
                imageUrl = imageUrl,
                filePrefix = wallpaper.id,
            )
            result.fold(
                onSuccess = { file ->
                    _detailActionState.update {
                        it.copy(
                            isProcessingAction = false,
                            liveDownloadProgress = null,
                            processingLabel = null,
                        )
                    }
                    emitEvent(
                        UiEvent.ShareImageFile(
                            file = file,
                            title = wallpaper.title,
                            partLabel = "Wallpaper",
                        ),
                    )
                },
                onFailure = { err ->
                    _detailActionState.update {
                        it.copy(
                            isProcessingAction = false,
                            liveDownloadProgress = null,
                            processingLabel = null,
                        )
                    }
                    emitEvent(
                        UiEvent.ShowMessage(
                            UserFacingErrorMapper.mapThrowable(err, "MainViewModel", "shareWallpaperImage"),
                        ),
                    )
                },
            )
        }
    }

    fun applySpatial3DWallpaper(item: SpatialWallpaperItem) {
        if (_detailActionState.value.isProcessingAction) return
        if (isBlockedByWifiOnly()) return
        val imageUrl = item.fullUrl.ifBlank { item.thumbUrl }
        if (imageUrl.isBlank()) return

        _detailActionState.update {
            it.copy(
                isProcessingAction = true,
                liveDownloadProgress = null,
                processingLabel = "Preparing 3D Spatial textures…",
                appliedSuccessTarget = null,
            )
        }
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val targetComponent = LiveWallpaperHelper.getNextSpatialLiveWallpaperComponent(app)
                    val targetServiceClass = targetComponent.className
                    val stagedImageTarget = SpatialWallpaperStorage.getStagedImageFile(app, targetServiceClass)
                    val stagedDepthTarget = SpatialWallpaperStorage.getStagedDepthFile(app, targetServiceClass)
                    val tempImageFile = File(stagedImageTarget.parentFile, "${stagedImageTarget.name}.stage.tmp")
                    val tempDepthFile = File(stagedDepthTarget.parentFile, "${stagedDepthTarget.name}.stage.tmp")

                    try {
                        downloadUrlToFile(imageUrl, tempImageFile)
                        val depthUrl = item.depthMapUrl?.takeIf { it.isNotBlank() }
                        val hasStagedDepth = if (depthUrl != null) {
                            runCatching {
                                downloadUrlToFile(depthUrl, tempDepthFile)
                                true
                            }.getOrDefault(false)
                        } else {
                            false
                        }

                        if (!tempImageFile.renameTo(stagedImageTarget)) {
                            tempImageFile.copyTo(stagedImageTarget, overwrite = true)
                            tempImageFile.delete()
                        }
                        if (hasStagedDepth && tempDepthFile.exists()) {
                            if (!tempDepthFile.renameTo(stagedDepthTarget)) {
                                tempDepthFile.copyTo(stagedDepthTarget, overwrite = true)
                                tempDepthFile.delete()
                            }
                        } else {
                            SpatialWallpaperStorage.clearStagedDepthFile(app, targetServiceClass)
                        }
                        targetServiceClass
                    } finally {
                        if (tempImageFile.exists()) runCatching { tempImageFile.delete() }
                        if (tempDepthFile.exists()) runCatching { tempDepthFile.delete() }
                    }
                }
            }
            result.fold(
                onSuccess = { targetServiceClass ->
                    _detailActionState.update {
                        it.copy(
                            isProcessingAction = false,
                            liveDownloadProgress = null,
                            processingLabel = null,
                        )
                    }
                    emitEvent(UiEvent.LaunchSpatialLiveWallpaperChooser(targetServiceClass))
                },
                onFailure = { err ->
                    _detailActionState.update {
                        it.copy(
                            isProcessingAction = false,
                            liveDownloadProgress = null,
                            processingLabel = null,
                        )
                    }
                    emitEvent(
                        UiEvent.ShowMessage(
                            UserFacingErrorMapper.mapThrowable(err, "MainViewModel", "applySpatial3DWallpaper"),
                        ),
                    )
                },
            )
        }
    }

    fun downloadSpatialWallpaperToGallery(item: SpatialWallpaperItem) {
        if (_detailActionState.value.isProcessingAction) return
        if (isBlockedByWifiOnly()) return
        _detailActionState.update {
            it.copy(
                isProcessingAction = true,
                liveDownloadProgress = null,
                processingLabel = "Saving 3D Spatial wallpaper to Gallery…",
                appliedSuccessTarget = null,
            )
        }
        scope.launch {
            val result = mediaDownloadManager.saveToGallery(item.toAppWallpaper())
            result.fold(
                onSuccess = {
                    _detailActionState.update {
                        it.copy(
                            isProcessingAction = false,
                            liveDownloadProgress = null,
                            processingLabel = null,
                        )
                    }
                    emitEvent(
                        UiEvent.ShowMessage("Saved ${item.title} to Gallery (Pictures/KuroWall)!"),
                    )
                },
                onFailure = { err ->
                    _detailActionState.update {
                        it.copy(
                            isProcessingAction = false,
                            liveDownloadProgress = null,
                            processingLabel = null,
                        )
                    }
                    emitEvent(
                        UiEvent.ShowMessage(
                            UserFacingErrorMapper.mapThrowable(err, "MainViewModel", "downloadSpatialWallpaperToGallery"),
                        ),
                    )
                },
            )
        }
    }

    private fun downloadUrlToFile(url: String, destination: File) {
        val trimmed = url.trim()
        require(trimmed.startsWith("https://", ignoreCase = true)) {
            "Blocked non-HTTPS spatial texture URL"
        }
        destination.parentFile?.mkdirs()
        val tempFile = File(destination.parentFile, "${destination.name}.tmp")
        var moved = false
        try {
            val request = Request.Builder().url(trimmed).get().build()
            NetworkModule.mediaOkHttpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    throw IOException("HTTP ${response.code} downloading spatial texture")
                }
                val contentType = response.header("Content-Type").orEmpty().lowercase()
                if (contentType.isNotEmpty() &&
                    (contentType.startsWith("text/") ||
                        contentType.startsWith("application/json") ||
                        contentType.startsWith("application/xml"))
                ) {
                    throw IOException("Unexpected non-image response ($contentType)")
                }
                val body = response.body ?: throw IOException("Empty spatial texture response")
                body.byteStream().use { input ->
                    tempFile.outputStream().use { output ->
                        input.copyTo(output)
                        output.flush()
                    }
                }
            }
            if (!tempFile.exists() || tempFile.length() <= 128L) {
                throw IOException("Downloaded spatial texture is empty or corrupt")
            }
            if (!tempFile.renameTo(destination)) {
                tempFile.copyTo(destination, overwrite = true)
                tempFile.delete()
            }
            moved = true
        } catch (e: CancellationException) {
            throw e
        } finally {
            if (!moved && tempFile.exists()) {
                runCatching { tempFile.delete() }
            }
        }
    }

    fun applyLiveWallpaper(
        wallpaper: AppWallpaper,
        target: WallpaperTarget = WallpaperTarget.BOTH,
    ) {
        if (wallpaper.videoUrl == null) return
        if (_detailActionState.value.isProcessingAction) return

        _detailActionState.update {
            it.copy(
                isProcessingAction = true,
                liveDownloadProgress = 0,
                processingLabel = "Preparing Live Wallpaper…",
            )
        }

        scope.launch {
            val alreadyDownloaded = withContext(Dispatchers.IO) {
                liveWallpaperRepository.isDownloaded(wallpaper.id)
            }
            if (!alreadyDownloaded && isBlockedByWifiOnly()) {
                _detailActionState.update {
                    it.copy(
                        isProcessingAction = false,
                        liveDownloadProgress = null,
                        processingLabel = null,
                    )
                }
                return@launch
            }
            if (alreadyDownloaded) {
                _detailActionState.update {
                    it.copy(
                        isProcessingAction = true,
                        liveDownloadProgress = 100,
                        processingLabel = "Ready from offline storage (100%)…",
                    )
                }
            }

            val downloadResult = liveWallpaperRepository.prepareWallpaperForApply(
                context = app,
                wallpaper = wallpaper,
                onProgress = { percent ->
                    _detailActionState.update { state ->
                        state.copy(
                            isProcessingAction = true,
                            liveDownloadProgress = percent.coerceIn(0, 100),
                            processingLabel = "Downloading Live Video... ${percent.coerceIn(0, 100)}%",
                        )
                    }
                },
            )

            downloadResult.fold(
                onSuccess = { downloadedFile ->
                    MediaDownloadManager.stagePendingPickerVideo(
                        file = downloadedFile,
                        title = wallpaper.title,
                    )
                    _detailActionState.update {
                        it.copy(
                            isProcessingAction = false,
                            liveDownloadProgress = null,
                            processingLabel = null,
                            appliedSuccessTarget = null,
                        )
                    }
                    emitEvent(UiEvent.LaunchLiveWallpaperChooser(target))
                },
                onFailure = { err ->
                    _detailActionState.update {
                        it.copy(
                            isProcessingAction = false,
                            liveDownloadProgress = null,
                            processingLabel = null,
                        )
                    }
                    emitEvent(
                        UiEvent.ShowMessage(
                            UserFacingErrorMapper.mapThrowable(err, "MainViewModel", "applyLiveWallpaper"),
                        ),
                    )
                },
            )
        }
    }

    fun onLiveWallpaperAppliedSuccess(
        target: WallpaperTarget = WallpaperTarget.BOTH,
        committedFilePath: String? = null,
        committedTitle: String? = null,
    ) {
        scope.launch {
            if (!committedFilePath.isNullOrBlank()) {
                settingsStore.setActiveLiveWallpaper(
                    localPath = committedFilePath,
                    title = committedTitle?.takeIf { it.isNotBlank() } ?: "Anime Live Wallpaper",
                )
            }
            emitEvent(
                UiEvent.ShowMessage("Live wallpaper applied (${target.label})!"),
            )
        }
    }

    fun clearDownloadedLiveVideos() {
        scope.launch {
            val deletedCount = withContext(Dispatchers.IO) {
                val activePath = settings.value.activeLiveWallpaperPath
                    ?: MediaDownloadManager.getActiveLiveVideoFile(app).absolutePath
                val keepPaths = MediaDownloadManager.getAllActiveLiveVideoPaths(app) +
                    setOfNotNull(settings.value.activeLiveWallpaperPath)
                liveWallpaperRepository.clearDownloadedVideos(
                    keepFilePath = activePath,
                    keepFilePaths = keepPaths,
                )
            }
            val message = if (deletedCount > 0) {
                "Cleared $deletedCount downloaded live video${if (deletedCount == 1) "" else "s"} (active wallpaper kept)."
            } else {
                "No unused downloaded live videos to clear."
            }
            emitEvent(UiEvent.ShowMessage(message))
        }
    }

    fun clearAllAppCache() {
        scope.launch {
            withContext(Dispatchers.IO) {
                val activePath = settings.value.activeLiveWallpaperPath
                    ?: MediaDownloadManager.getActiveLiveVideoFile(app).absolutePath
                val keepPaths = MediaDownloadManager.getAllActiveLiveVideoPaths(app) +
                    setOfNotNull(settings.value.activeLiveWallpaperPath)
                runCatching { app.imageLoader.memoryCache?.clear() }
                runCatching { app.imageLoader.diskCache?.clear() }
                runCatching { repository.clearCache() }
                runCatching {
                    liveWallpaperRepository.clearDownloadedVideos(
                        keepFilePath = activePath,
                        keepFilePaths = keepPaths,
                    )
                }
                runCatching { File(app.cacheDir, "apply_wallpaper_cache").deleteRecursively() }
                runCatching { File(app.cacheDir, "shared_matching").deleteRecursively() }
                runCatching { NetworkClient.evictAllHttpCaches(app) }
                runCatching { DetailVideoPreviewCache.clear(app) }
            }
            emitEvent(UiEvent.ShowMessage("App cache cleared successfully."))
        }
    }

    fun submitWallpaperRequest(email: String, content: String) {
        val trimmedEmail = email.trim()
        val trimmedContent = content.trim()
        if (trimmedContent.isEmpty()) {
            scope.launch {
                emitEvent(UiEvent.ShowMessage("Please enter details about the wallpaper you want to request."))
            }
            return
        }
        val supportEmail = app.getString(R.string.support_contact_email)
        scope.launch {
            emitEvent(
                UiEvent.LaunchWallpaperRequestEmail(
                    targetEmail = supportEmail,
                    userEmail = trimmedEmail,
                    content = trimmedContent,
                ),
            )
        }
    }
}
