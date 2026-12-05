package com.example.util

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import com.example.core.util.UserFacingErrorMapper
import com.example.domain.model.AppWallpaper
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume

sealed interface LiveDownloadState {
    data object Idle : LiveDownloadState
    data class Downloading(val progress: Int) : LiveDownloadState
    data class Success(val file: File) : LiveDownloadState
    data class Error(val message: String) : LiveDownloadState
}

/**
 * Handles downloading high-res images & MP4 live loops to device Gallery (via scoped MediaStore,
 * requiring zero broad storage permissions) and caching MP4 files locally using A/B alternating
 * slots (wallpaper_a.mp4 <-> wallpaper_b.mp4) serialized by [downloadMutex] with atomic temp files.
 */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class MediaDownloadManager(
    private val context: Context,
    private val mediaOkHttpClient: OkHttpClient,
) {
    companion object {
        private const val PREF_NAME = "live_wallpaper_prefs"
        private const val KEY_ACTIVE_FILE = "active_video_filename"
        private const val KEY_ACTIVE_FILE_PATH = "active_video_filepath"
        private const val KEY_ACTIVE_UPDATED_AT = "active_video_updated_at"
        private const val PREFIX_SERVICE_PATH = "service_video_path_"
        private const val PREFIX_SERVICE_UPDATED_AT = "service_video_updated_at_"
        private const val PREFIX_STAGED_PREVIEW_PATH = "staged_preview_path_"
        private const val PREFIX_STAGED_PREVIEW_UPDATED_AT = "staged_preview_updated_at_"
        const val FILE_SLOT_A = "wallpaper_a.mp4"
        const val FILE_SLOT_B = "wallpaper_b.mp4"
        const val ACTION_RELOAD_WALLPAPER = "com.example.ACTION_RELOAD_WALLPAPER"
        const val EXTRA_TARGET_SERVICE_CLASS = "extra_target_service_class"
        private val SAFE_ID_REGEX = Regex("[^A-Za-z0-9_-]")

        @Volatile
        private var cachedActiveFilePath: String? = null

        @Volatile
        private var cachedActiveUpdatedAt: Long = -1L

        private val cachedServiceSlots = ConcurrentHashMap<String, Pair<String, Long>>()
        private val cachedStagedPreviewSlots = ConcurrentHashMap<String, Pair<String, Long>>()

        @Volatile
        private var pendingPickerVideoPath: String? = null

        @Volatile
        private var pendingPickerTitle: String? = null

        private data class StagedSlotBackup(
            val previousInMemory: Pair<String, Long>?,
            val previousPersistedPath: String?,
            val previousPersistedUpdatedAt: Long,
            val candidatePath: String,
            val candidateTitle: String?,
            val candidateUpdatedAt: Long,
        )

        private val stagedSlotBackups = ConcurrentHashMap<String, StagedSlotBackup>()

        @Volatile
        private var isWarmedUp: Boolean = false

        private fun serviceKeySuffix(serviceClassName: String): String {
            return serviceClassName.substringAfterLast('.').replace(SAFE_ID_REGEX, "_")
        }

        /**
         * Preloads `SharedPreferences` and validates active/per-service slot paths on `Dispatchers.IO`
         * so subsequent Main-thread calls to [stageServiceSlotForPicker], [confirmStagedServiceSlot],
         * [rollbackStagedServiceSlot], and [hasBoundServiceSlot] operate purely from in-memory caches.
         */
        fun warmUp(context: Context) {
            if (isWarmedUp) return
            val appCtx = context.applicationContext ?: context
            val prefs = appCtx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            val filesRoot = appCtx.filesDir
            val cacheDir = appCtx.cacheDir
            val externalCacheDir = appCtx.externalCacheDir

            val activePath = prefs.getString(KEY_ACTIVE_FILE_PATH, null)?.trim()
            if (!activePath.isNullOrEmpty() && cachedActiveFilePath == null) {
                resolveValidInternalFile(activePath, filesRoot, cacheDir, externalCacheDir)?.let { valid ->
                    cachedActiveFilePath = valid.absolutePath
                }
            }
            if (cachedActiveUpdatedAt < 0L) {
                cachedActiveUpdatedAt = prefs.getLong(KEY_ACTIVE_UPDATED_AT, 0L)
            }
            prefs.all.forEach { (key, value) ->
                if (key.startsWith(PREFIX_SERVICE_PATH) && value is String) {
                    val suffix = key.removePrefix(PREFIX_SERVICE_PATH)
                    val trimmed = value.trim()
                    if (suffix.isNotEmpty() && trimmed.isNotEmpty() && !cachedServiceSlots.containsKey(suffix)) {
                        val ts = prefs.getLong("$PREFIX_SERVICE_UPDATED_AT$suffix", 0L)
                        val resolved = resolveValidInternalFile(trimmed, filesRoot, cacheDir, externalCacheDir)
                        if (resolved != null) {
                            cachedServiceSlots[suffix] = resolved.absolutePath to ts
                        }
                    }
                } else if (key.startsWith(PREFIX_STAGED_PREVIEW_PATH) && value is String) {
                    val suffix = key.removePrefix(PREFIX_STAGED_PREVIEW_PATH)
                    val trimmed = value.trim()
                    if (suffix.isNotEmpty() && trimmed.isNotEmpty() && !cachedStagedPreviewSlots.containsKey(suffix)) {
                        val ts = prefs.getLong("$PREFIX_STAGED_PREVIEW_UPDATED_AT$suffix", 0L)
                        val resolved = resolveValidInternalFile(trimmed, filesRoot, cacheDir, externalCacheDir)
                        if (resolved != null) {
                            cachedStagedPreviewSlots[suffix] = resolved.absolutePath to ts
                        }
                    }
                }
            }
            if (cachedActiveFilePath == null) {
                val activeFile = getActiveLiveVideoFile(appCtx)
                if (activeFile.exists() && activeFile.length() > 128L) {
                    cachedActiveFilePath = activeFile.absolutePath
                }
            }
            isWarmedUp = true
        }

        /**
         * Stages a newly downloaded live video as the candidate for the upcoming system Live Wallpaper
         * Picker WITHOUT overwriting active Home/Lock slots or broadcasting a premature reload.
         */
        fun stagePendingPickerVideo(
            file: File,
            title: String? = null,
        ) {
            pendingPickerVideoPath = file.absolutePath
            pendingPickerTitle = title
        }

        /**
         * Synchronously stages [serviceClassName]'s preview candidate under dedicated
         * `staged_preview_path_<suffix>` keys (NEVER overwriting active `service_video_path_<suffix>`
         * before user confirmation). Even if the OEM kills MainActivity while the Picker is open,
         * the active Home/Lock slot remains 100% intact.
         */
        fun stageServiceSlotForPicker(
            context: Context,
            serviceClassName: String,
        ): File? {
            if (serviceClassName.isBlank()) return null
            val appCtx = context.applicationContext ?: context
            val candidatePath = pendingPickerVideoPath
                ?.takeIf { it.isNotBlank() }
                ?: cachedActiveFilePath
                ?: getActiveLiveVideoFile(appCtx).absolutePath
            val candidateFile = File(candidatePath)
            if (pendingPickerVideoPath == null && cachedActiveFilePath == null) {
                if (!candidateFile.exists() || candidateFile.length() <= 0L) return null
            }

            val suffix = serviceKeySuffix(serviceClassName)
            val prefs = appCtx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            val now = System.currentTimeMillis()
            val absPath = candidateFile.absolutePath
            val existingInMem = cachedServiceSlots[suffix]

            // Preserve original previousPersistedPath/previousInMemory if re-staging the same slot,
            // while always updating candidatePath/candidateTitle/candidateUpdatedAt to the latest choice.
            stagedSlotBackups.compute(suffix) { _, existingBackup ->
                if (existingBackup != null) {
                    existingBackup.copy(
                        candidatePath = absPath,
                        candidateTitle = pendingPickerTitle,
                        candidateUpdatedAt = now,
                    )
                } else {
                    StagedSlotBackup(
                        previousInMemory = existingInMem,
                        previousPersistedPath = existingInMem?.first
                            ?: if (isWarmedUp) null else prefs.getString("$PREFIX_SERVICE_PATH$suffix", null),
                        previousPersistedUpdatedAt = existingInMem?.second
                            ?: if (isWarmedUp) 0L else prefs.getLong("$PREFIX_SERVICE_UPDATED_AT$suffix", 0L),
                        candidatePath = absPath,
                        candidateTitle = pendingPickerTitle,
                        candidateUpdatedAt = now,
                    )
                }
            }
            cachedStagedPreviewSlots[suffix] = absPath to now
            prefs.edit()
                .putString("$PREFIX_STAGED_PREVIEW_PATH$suffix", absPath)
                .putLong("$PREFIX_STAGED_PREVIEW_UPDATED_AT$suffix", now)
                .apply()
            return candidateFile
        }

        /**
         * Promotes the staged preview candidate into active `service_video_path_<suffix>` ONLY after
         * the user confirms "Set wallpaper" in the system Picker, clears staged preview keys, and
         * broadcasts [ACTION_RELOAD_WALLPAPER] scoped to [serviceClassName].
         * Survives process death by falling back to persisted `staged_preview_path_<suffix>`.
         */
        fun confirmStagedServiceSlot(
            context: Context,
            serviceClassName: String?,
        ): Pair<String, String?>? {
            val appCtx = context.applicationContext ?: context
            val prefs = appCtx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            val now = System.currentTimeMillis()

            val suffix = serviceClassName?.takeIf { it.isNotBlank() }?.let(::serviceKeySuffix)
            val backup = if (suffix != null) stagedSlotBackups.remove(suffix) else null
            val stagedInMem = if (suffix != null) cachedStagedPreviewSlots.remove(suffix) else null
            val stagedOnDisk = if (suffix != null) {
                prefs.getString("$PREFIX_STAGED_PREVIEW_PATH$suffix", null)?.trim()?.takeIf { it.isNotEmpty() }
            } else {
                null
            }
            val committedPath = backup?.candidatePath
                ?: stagedInMem?.first
                ?: stagedOnDisk
                ?: pendingPickerVideoPath
                ?: (if (suffix != null) cachedServiceSlots[suffix]?.first else null)
                ?: cachedActiveFilePath
            val committedTitle = backup?.candidateTitle ?: pendingPickerTitle
            pendingPickerVideoPath = null
            pendingPickerTitle = null

            if (committedPath.isNullOrBlank()) {
                if (suffix != null) {
                    prefs.edit()
                        .remove("$PREFIX_STAGED_PREVIEW_PATH$suffix")
                        .remove("$PREFIX_STAGED_PREVIEW_UPDATED_AT$suffix")
                        .apply()
                }
                return null
            }

            cachedActiveFilePath = committedPath
            cachedActiveUpdatedAt = now
            val editor = prefs.edit()
                .putString(KEY_ACTIVE_FILE_PATH, committedPath)
                .putLong(KEY_ACTIVE_UPDATED_AT, now)
            if (suffix != null) {
                cachedServiceSlots[suffix] = committedPath to now
                editor.putString("$PREFIX_SERVICE_PATH$suffix", committedPath)
                editor.putLong("$PREFIX_SERVICE_UPDATED_AT$suffix", now)
                editor.remove("$PREFIX_STAGED_PREVIEW_PATH$suffix")
                editor.remove("$PREFIX_STAGED_PREVIEW_UPDATED_AT$suffix")
            }
            editor.apply()

            val reloadIntent = Intent(ACTION_RELOAD_WALLPAPER).setPackage(appCtx.packageName).apply {
                if (!serviceClassName.isNullOrBlank()) {
                    putExtra(EXTRA_TARGET_SERVICE_CLASS, serviceClassName)
                }
            }
            appCtx.sendBroadcast(reloadIntent)
            return committedPath to committedTitle
        }

        /**
         * Clears staged preview keys when the user cancels out of the system Picker. Because active
         * `service_video_path_<suffix>` was never overwritten during staging, active Home/Lock
         * wallpapers remain 100% intact even across process death.
         */
        fun rollbackStagedServiceSlot(
            context: Context,
            serviceClassName: String?,
        ) {
            pendingPickerVideoPath = null
            pendingPickerTitle = null
            if (serviceClassName.isNullOrBlank()) return
            val suffix = serviceKeySuffix(serviceClassName)
            stagedSlotBackups.remove(suffix)
            cachedStagedPreviewSlots.remove(suffix)

            val appCtx = context.applicationContext ?: context
            val prefs = appCtx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            prefs.edit()
                .remove("$PREFIX_STAGED_PREVIEW_PATH$suffix")
                .remove("$PREFIX_STAGED_PREVIEW_UPDATED_AT$suffix")
                .apply()
        }

        /**
         * Points [com.example.service.AnimeLiveWallpaperService] (or a specific [serviceClassName]
         * such as `AnimeLiveWallpaperAlternateService`) to a locally downloaded R2 live wallpaper
         * file without blocking the Main thread on `SharedPreferences.commit()` fsync.
         */
        fun setActiveLiveVideoFile(
            context: Context,
            file: File,
            serviceClassName: String? = null,
        ) {
            val now = System.currentTimeMillis()
            val absPath = file.absolutePath
            cachedActiveFilePath = absPath
            cachedActiveUpdatedAt = now

            val prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            val editor = prefs.edit()
                .putString(KEY_ACTIVE_FILE_PATH, absPath)
                .putLong(KEY_ACTIVE_UPDATED_AT, now)
            if (!serviceClassName.isNullOrBlank()) {
                val suffix = serviceKeySuffix(serviceClassName)
                cachedServiceSlots[suffix] = absPath to now
                cachedStagedPreviewSlots.remove(suffix)
                editor.putString("$PREFIX_SERVICE_PATH$suffix", absPath)
                editor.putLong("$PREFIX_SERVICE_UPDATED_AT$suffix", now)
                editor.remove("$PREFIX_STAGED_PREVIEW_PATH$suffix")
                editor.remove("$PREFIX_STAGED_PREVIEW_UPDATED_AT$suffix")
            }
            editor.apply()

            val reloadIntent = Intent(ACTION_RELOAD_WALLPAPER).setPackage(context.packageName).apply {
                if (!serviceClassName.isNullOrBlank()) {
                    putExtra(EXTRA_TARGET_SERVICE_CLASS, serviceClassName)
                }
            }
            context.sendBroadcast(reloadIntent)
        }

        /**
         * Binds the currently staged active live video exclusively to [serviceClassName] right before
         * launching `ACTION_CHANGE_LIVE_WALLPAPER`, preserving any different video running on the
         * other alternating service (Android 14+ independent Home vs Lock live wallpapers).
         */
        fun bindActiveLiveVideoToService(context: Context, serviceClassName: String) {
            stageServiceSlotForPicker(context = context, serviceClassName = serviceClassName)
        }

        internal fun clearInMemorySlotStateForTest() {
            cachedActiveFilePath = null
            cachedActiveUpdatedAt = -1L
            cachedServiceSlots.clear()
            cachedStagedPreviewSlots.clear()
            stagedSlotBackups.clear()
            pendingPickerVideoPath = null
            pendingPickerTitle = null
            isWarmedUp = false
        }

        fun hasBoundServiceSlot(
            context: Context,
            serviceClassName: String,
            isPreview: Boolean = false,
        ): Boolean {
            if (serviceClassName.isBlank()) return false
            val suffix = serviceKeySuffix(serviceClassName)
            if (isPreview) {
                if (cachedStagedPreviewSlots.containsKey(suffix)) return true
                val appCtx = context.applicationContext ?: context
                val prefs = appCtx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
                val stagedPath = prefs.getString("$PREFIX_STAGED_PREVIEW_PATH$suffix", null)?.trim()
                if (!stagedPath.isNullOrEmpty()) {
                    val ts = prefs.getLong("$PREFIX_STAGED_PREVIEW_UPDATED_AT$suffix", 0L)
                    cachedStagedPreviewSlots[suffix] = stagedPath to ts
                    return true
                }
            }
            if (cachedServiceSlots.containsKey(suffix)) return true
            if (isWarmedUp) return false
            val appCtx = context.applicationContext ?: context
            val prefs = appCtx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            val storedPath = prefs.getString("$PREFIX_SERVICE_PATH$suffix", null)?.trim()
            if (!storedPath.isNullOrEmpty()) {
                val ts = prefs.getLong("$PREFIX_SERVICE_UPDATED_AT$suffix", 0L)
                cachedServiceSlots[suffix] = storedPath to ts
                return true
            }
            return false
        }

        fun getActiveLiveUpdatedAt(
            context: Context,
            serviceClassName: String? = null,
            isPreview: Boolean = false,
        ): Long {
            val prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            if (!serviceClassName.isNullOrBlank()) {
                val suffix = serviceKeySuffix(serviceClassName)
                if (isPreview) {
                    cachedStagedPreviewSlots[suffix]?.second?.takeIf { it > 0L }?.let { return it }
                    val stagedTs = prefs.getLong("$PREFIX_STAGED_PREVIEW_UPDATED_AT$suffix", 0L)
                    if (stagedTs > 0L) return stagedTs
                }
                cachedServiceSlots[suffix]?.second?.takeIf { it > 0L }?.let { return it }
                val perServiceTs = prefs.getLong("$PREFIX_SERVICE_UPDATED_AT$suffix", 0L)
                if (perServiceTs > 0L) return perServiceTs
            }
            val inMem = cachedActiveUpdatedAt
            if (inMem >= 0L) return inMem
            return prefs.getLong(KEY_ACTIVE_UPDATED_AT, 0L).also { cachedActiveUpdatedAt = it }
        }

        fun getActiveLiveVideoFile(
            context: Context,
            serviceClassName: String? = null,
            isPreview: Boolean = false,
        ): File {
            val appCtx = context.applicationContext ?: context
            val filesRoot = appCtx.filesDir
            val cacheDir = appCtx.cacheDir
            val externalCacheDir = appCtx.externalCacheDir
            val prefs = appCtx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)

            if (!serviceClassName.isNullOrBlank()) {
                val suffix = serviceKeySuffix(serviceClassName)
                if (isPreview) {
                    val stagedPath = cachedStagedPreviewSlots[suffix]?.first
                        ?: prefs.getString("$PREFIX_STAGED_PREVIEW_PATH$suffix", null)?.trim()
                    if (!stagedPath.isNullOrEmpty()) {
                        resolveValidInternalFile(stagedPath, filesRoot, cacheDir, externalCacheDir)?.let {
                            return it
                        }
                    }
                }
                val servicePath = cachedServiceSlots[suffix]?.first
                    ?: prefs.getString("$PREFIX_SERVICE_PATH$suffix", null)?.trim()
                if (!servicePath.isNullOrEmpty()) {
                    resolveValidInternalFile(servicePath, filesRoot, cacheDir, externalCacheDir)?.let {
                        return it
                    }
                }
            }

            val directPath = (cachedActiveFilePath ?: prefs.getString(KEY_ACTIVE_FILE_PATH, null))
                ?.trim()
                .orEmpty()
            if (directPath.isNotEmpty()) {
                resolveValidInternalFile(directPath, filesRoot, cacheDir, externalCacheDir)?.let {
                    cachedActiveFilePath = it.absolutePath
                    return it
                }
            }
            val rawName = prefs.getString(KEY_ACTIVE_FILE, FILE_SLOT_A)
            val fileName = if (rawName == FILE_SLOT_B) FILE_SLOT_B else FILE_SLOT_A
            val preferredFile = File(filesRoot, fileName)
            if (com.example.service.VideoCompatibilityInspector.isReliableLocalVideoFile(preferredFile, cacheDir, externalCacheDir)) {
                return preferredFile
            }
            val alternateName = if (fileName == FILE_SLOT_A) FILE_SLOT_B else FILE_SLOT_A
            val alternateFile = File(filesRoot, alternateName)
            if (com.example.service.VideoCompatibilityInspector.isReliableLocalVideoFile(alternateFile, cacheDir, externalCacheDir)) {
                return alternateFile
            }
            val legacyFile = File(filesRoot, "active_live_wallpaper.mp4")
            return if (com.example.service.VideoCompatibilityInspector.isReliableLocalVideoFile(legacyFile, cacheDir, externalCacheDir)) {
                legacyFile
            } else {
                preferredFile
            }
        }

        internal fun resolveValidInternalFile(
            rawPath: String,
            filesRoot: File,
            cacheDir: File? = null,
            externalCacheDir: File? = null,
        ): File? {
            val trimmed = rawPath.trim()
            if (trimmed.isEmpty()) return null
            val directFile = File(trimmed)
            if (com.example.service.VideoCompatibilityInspector.isReliableLocalVideoFile(directFile, cacheDir, externalCacheDir)) {
                return directFile
            }
            // Heal /data/data/<pkg>/files vs /data/user/<id>/<pkg>/files symlink or multi-user migrations
            val leafName = directFile.name.takeIf { it.isNotBlank() } ?: return null
            val liveDirCandidate = File(File(filesRoot, com.example.data.local.LiveWallpaperDownloader.LIVE_WALLPAPERS_DIR), leafName)
            if (com.example.service.VideoCompatibilityInspector.isReliableLocalVideoFile(liveDirCandidate, cacheDir, externalCacheDir)) {
                return liveDirCandidate
            }
            val rootCandidate = File(filesRoot, leafName)
            if (com.example.service.VideoCompatibilityInspector.isReliableLocalVideoFile(rootCandidate, cacheDir, externalCacheDir)) {
                return rootCandidate
            }
            return null
        }

        /**
         * Returns all active/bound/staged live video paths across both alternating services
         * (`AnimeLiveWallpaperService` and `AnimeLiveWallpaperAlternateService`) so cache cleanup
         * never deletes an MP4 currently running on either Home screen or Lock screen.
         */
        fun getAllActiveLiveVideoPaths(context: Context): Set<String> {
            val appCtx = context.applicationContext ?: context
            val prefs = appCtx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            return buildSet {
                fun addIfNonBlank(path: String?) {
                    path?.trim()?.takeIf { it.isNotEmpty() }?.let { add(it) }
                }
                addIfNonBlank(cachedActiveFilePath)
                addIfNonBlank(pendingPickerVideoPath)
                addIfNonBlank(prefs.getString(KEY_ACTIVE_FILE_PATH, null))
                cachedServiceSlots.values.forEach { (path, _) -> addIfNonBlank(path) }
                cachedStagedPreviewSlots.values.forEach { (path, _) -> addIfNonBlank(path) }
                stagedSlotBackups.values.forEach { backup ->
                    addIfNonBlank(backup.previousInMemory?.first)
                    addIfNonBlank(backup.previousPersistedPath)
                    addIfNonBlank(backup.candidatePath)
                }
                prefs.all.forEach { (key, value) ->
                    if ((key.startsWith(PREFIX_SERVICE_PATH) || key.startsWith(PREFIX_STAGED_PREVIEW_PATH)) && value is String) {
                        addIfNonBlank(value)
                    }
                }
                addIfNonBlank(getActiveLiveVideoFile(appCtx).absolutePath)
                addIfNonBlank(
                    getActiveLiveVideoFile(
                        appCtx,
                        com.example.service.AnimeLiveWallpaperService::class.java.name,
                    ).absolutePath,
                )
                addIfNonBlank(
                    getActiveLiveVideoFile(
                        appCtx,
                        com.example.service.AnimeLiveWallpaperAlternateService::class.java.name,
                    ).absolutePath,
                )
            }
        }
    }

    // Serializes live MP4 downloads and A/B slot swaps to prevent concurrent file corruption.
    private val downloadMutex = Mutex()

    private val videoDownloadClient: OkHttpClient by lazy {
        if (mediaOkHttpClient.connectTimeoutMillis >= 30_000 &&
            mediaOkHttpClient.readTimeoutMillis >= 60_000
        ) {
            mediaOkHttpClient
        } else {
            mediaOkHttpClient.newBuilder()
                .connectTimeout(30, TimeUnit.SECONDS)
                .readTimeout(60, TimeUnit.SECONDS)
                .writeTimeout(30, TimeUnit.SECONDS)
                .build()
        }
    }

    private fun validateHttpsUrl(rawUrl: String): String {
        val trimmed = rawUrl.trim()
        val upgraded = if (trimmed.startsWith("http://", ignoreCase = true)) {
            "https://" + trimmed.substring(7)
        } else {
            trimmed
        }
        val parsed = upgraded.toHttpUrlOrNull()
            ?: throw IllegalArgumentException("Invalid media URL.")
        require(parsed.isHttps) { "Insecure URL scheme blocked. HTTPS is required." }
        return parsed.toString()
    }

    private fun sanitizeFileId(rawId: String): String {
        return rawId.replace(SAFE_ID_REGEX, "_")
            .trim('_')
            .take(64)
            .ifEmpty { "wallpaper" }
    }

    suspend fun saveToGallery(wallpaper: AppWallpaper): Result<Uri> = withContext(Dispatchers.IO) {
        try {
            val rawUrl = if (wallpaper.isLive) {
                wallpaper.videoUrl ?: error("Live video URL unavailable.")
            } else {
                wallpaper.imageUrl
            }
            val safeUrl = validateHttpsUrl(rawUrl)
            val cleanUrlPath = safeUrl.substringBefore("?").substringBefore("#")
            val resolver = context.contentResolver
            val safeId = sanitizeFileId(wallpaper.id)

            val request = Request.Builder().url(safeUrl).build()
            videoDownloadClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    error("Download failed with HTTP ${response.code}")
                }
                val body = response.body ?: error("Empty response body")
                val headerMime = response.header("Content-Type")
                    ?.substringBefore(';')
                    ?.trim()
                    ?.lowercase()
                    .orEmpty()

                val isMp4 = wallpaper.isLive ||
                    cleanUrlPath.endsWith(".mp4", ignoreCase = true) ||
                    headerMime == "video/mp4"
                val isWebp = !isMp4 && (
                    cleanUrlPath.endsWith(".webp", ignoreCase = true) ||
                        headerMime == "image/webp"
                    )
                val isPng = !isMp4 && !isWebp && (
                    cleanUrlPath.endsWith(".png", ignoreCase = true) ||
                        headerMime == "image/png"
                    )
                val extension = when {
                    isMp4 -> "mp4"
                    isWebp -> "webp"
                    isPng -> "png"
                    else -> "jpg"
                }
                val mimeType = when {
                    isMp4 -> "video/mp4"
                    isWebp -> "image/webp"
                    isPng -> "image/png"
                    else -> "image/jpeg"
                }

                val safeName = "KuroWall_${safeId}_${System.currentTimeMillis()}.$extension"
                val dirType = if (isMp4) Environment.DIRECTORY_MOVIES else Environment.DIRECTORY_PICTURES

                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    val collection = if (isMp4) {
                        MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                    } else {
                        MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                    }

                    val values = ContentValues().apply {
                        put(MediaStore.MediaColumns.DISPLAY_NAME, safeName)
                        put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
                        put(MediaStore.MediaColumns.RELATIVE_PATH, "$dirType/KuroWall")
                        put(MediaStore.MediaColumns.IS_PENDING, 1)
                    }

                    val uri = resolver.insert(collection, values)
                        ?: error("Could not create MediaStore entry.")

                    try {
                        resolver.openOutputStream(uri)?.use { out ->
                            body.byteStream().copyTo(out)
                            out.flush()
                        } ?: error("Failed to open output stream")

                        values.clear()
                        values.put(MediaStore.MediaColumns.IS_PENDING, 0)
                        resolver.update(uri, values, null, null)
                        Result.success(uri)
                    } catch (e: CancellationException) {
                        resolver.delete(uri, null, null)
                        throw e
                    } catch (e: Throwable) {
                        resolver.delete(uri, null, null)
                        throw e
                    }
                } else {
                    val uri = saveLegacyToPublicGallery(
                        dirType = dirType,
                        fileName = safeName,
                        mimeType = mimeType,
                    ) { out ->
                        body.byteStream().copyTo(out)
                    }
                    Result.success(uri)
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    internal suspend fun saveLegacyToPublicGallery(
        dirType: String,
        fileName: String,
        mimeType: String,
        writeContent: (FileOutputStream) -> Unit,
    ): Uri {
        @Suppress("DEPRECATION")
        val publicDir = Environment.getExternalStoragePublicDirectory(dirType)
        val targetDir = File(publicDir, "KuroWall").apply { mkdirs() }
        if (!targetDir.exists() && !targetDir.mkdirs()) {
            throw IOException("Could not create Gallery directory: ${targetDir.absolutePath}")
        }
        val outFile = File(targetDir, fileName)
        try {
            FileOutputStream(outFile).use { out ->
                writeContent(out)
                out.flush()
            }
        } catch (e: CancellationException) {
            runCatching { outFile.delete() }
            throw e
        } catch (t: Throwable) {
            runCatching { outFile.delete() }
            throw t
        }

        val scannedUri = withTimeoutOrNull(3_000L) {
            suspendCancellableCoroutine<Uri?> { continuation ->
                MediaScannerConnection.scanFile(
                    context,
                    arrayOf(outFile.absolutePath),
                    arrayOf(mimeType),
                ) { _, uri ->
                    if (continuation.isActive) {
                        continuation.resume(uri)
                    }
                }
            }
        }
        return scannedUri ?: Uri.fromFile(outFile)
    }

    /**
     * Downloads a single wallpaper image into `cacheDir/shared_matching/` for sharing via
     * `FileProvider` and `Intent.ACTION_SEND`, keeping the share cache directory tidy.
     */
    suspend fun downloadImageToShareCache(
        imageUrl: String,
        filePrefix: String,
    ): Result<File> = withContext(Dispatchers.IO) {
        try {
            val safeUrl = validateHttpsUrl(imageUrl)
            val cleanUrlPath = safeUrl.substringBefore("?")
            val extension = when {
                cleanUrlPath.endsWith(".png", ignoreCase = true) -> "png"
                cleanUrlPath.endsWith(".webp", ignoreCase = true) -> "webp"
                else -> "jpg"
            }
            val shareDir = File(context.cacheDir, "shared_matching").apply { mkdirs() }
            // Prune cached share files older than 24h so cache stays lean
            val cutoffMs = System.currentTimeMillis() - TimeUnit.HOURS.toMillis(24)
            shareDir.listFiles()?.forEach { existing ->
                if (existing.isFile && existing.lastModified() < cutoffMs) {
                    existing.delete()
                }
            }

            val safePrefix = sanitizeFileId(filePrefix)
            val targetFile = File(shareDir, "KuroWall_${safePrefix}_${System.currentTimeMillis()}.$extension")
            val tempFile = File(shareDir, "${targetFile.name}.tmp")
            try {
                val request = Request.Builder().url(safeUrl).build()
                videoDownloadClient.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) {
                        error("Download failed with HTTP ${response.code}")
                    }
                    val body = response.body ?: error("Empty response body")
                    FileOutputStream(tempFile).use { out ->
                        body.byteStream().copyTo(out)
                        out.flush()
                    }
                }
                if (!tempFile.exists() || tempFile.length() <= 0L) {
                    error("Downloaded share image is empty.")
                }
                if (targetFile.exists()) targetFile.delete()
                if (!tempFile.renameTo(targetFile)) {
                    tempFile.copyTo(targetFile, overwrite = true)
                    tempFile.delete()
                }
                Result.success(targetFile)
            } catch (e: Throwable) {
                if (tempFile.exists()) tempFile.delete()
                throw e
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Streams an MP4 video into an isolated temp file inside [downloadMutex], then atomically swaps
     * alternating local slots (wallpaper_a.mp4 <-> wallpaper_b.mp4) and signals WallpaperService.
     */
    fun downloadLiveWallpaper(videoUrl: String): Flow<LiveDownloadState> = flow {
        emit(LiveDownloadState.Downloading(0))

        downloadMutex.withLock {
            var tempFile: File? = null
            try {
                val safeUrl = validateHttpsUrl(videoUrl)
                val createdTemp = File.createTempFile("live_dl_", ".mp4.tmp", context.filesDir)
                tempFile = createdTemp

                val request = Request.Builder().url(safeUrl).build()
                videoDownloadClient.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) {
                        emit(LiveDownloadState.Error("Failed to download video (HTTP ${response.code})"))
                        return@withLock
                    }
                    val body = response.body ?: run {
                        emit(LiveDownloadState.Error("Video response body is empty"))
                        return@withLock
                    }

                    val totalBytes = body.contentLength()
                    var downloadedBytes = 0L

                    val prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
                    val rawActive = prefs.getString(KEY_ACTIVE_FILE, FILE_SLOT_A)
                    val currentActiveName = if (rawActive == FILE_SLOT_B) FILE_SLOT_B else FILE_SLOT_A
                    val nextFileName = if (currentActiveName == FILE_SLOT_A) FILE_SLOT_B else FILE_SLOT_A
                    val finalFile = File(context.filesDir, nextFileName)

                    body.byteStream().use { inputStream ->
                        FileOutputStream(createdTemp).use { outputStream ->
                            val buffer = ByteArray(8 * 1024)
                            var bytesRead: Int
                            var lastEmittedProgress = 0

                            while (inputStream.read(buffer).also { bytesRead = it } != -1) {
                                outputStream.write(buffer, 0, bytesRead)
                                downloadedBytes += bytesRead

                                if (totalBytes > 0L) {
                                    val currentProgress = ((downloadedBytes * 100L) / totalBytes)
                                        .toInt()
                                        .coerceIn(0, 100)
                                    if (currentProgress != lastEmittedProgress) {
                                        lastEmittedProgress = currentProgress
                                        emit(LiveDownloadState.Downloading(currentProgress))
                                    }
                                }
                            }
                            outputStream.flush()
                            runCatching { outputStream.fd.sync() }
                        }
                    }

                    if (totalBytes > 0L && downloadedBytes != totalBytes) {
                        emit(LiveDownloadState.Error("Incomplete video download ($downloadedBytes / $totalBytes bytes)"))
                        return@withLock
                    }
                    if (!createdTemp.exists() || createdTemp.length() <= 0L ||
                        com.example.service.VideoCompatibilityInspector.looksLikeTextErrorPayload(createdTemp)
                    ) {
                        emit(LiveDownloadState.Error("Downloaded video payload is invalid"))
                        return@withLock
                    }

                    if (finalFile.exists()) finalFile.delete()
                    if (!createdTemp.renameTo(finalFile)) {
                        createdTemp.copyTo(finalFile, overwrite = true)
                    }

                    // Update volatile cache immediately and persist asynchronously via apply()
                    val updatedNow = System.currentTimeMillis()
                    cachedActiveFilePath = finalFile.absolutePath
                    cachedActiveUpdatedAt = updatedNow
                    prefs.edit()
                        .putString(KEY_ACTIVE_FILE, nextFileName)
                        .putString(KEY_ACTIVE_FILE_PATH, finalFile.absolutePath)
                        .putLong(KEY_ACTIVE_UPDATED_AT, updatedNow)
                        .apply()

                    context.sendBroadcast(
                        Intent(ACTION_RELOAD_WALLPAPER).setPackage(context.packageName),
                    )

                    val oldSlotFile = File(context.filesDir, currentActiveName)
                    if (oldSlotFile.exists() && oldSlotFile.name != finalFile.name) {
                        oldSlotFile.delete()
                    }
                    val legacyFile = File(context.filesDir, "active_live_wallpaper.mp4")
                    if (legacyFile.exists() && legacyFile.name != finalFile.name) {
                        legacyFile.delete()
                    }

                    emit(LiveDownloadState.Success(finalFile))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                emit(
                    LiveDownloadState.Error(
                        UserFacingErrorMapper.mapThrowable(e, "MediaDownloadManager", "downloadLiveWallpaper"),
                    ),
                )
            } finally {
                tempFile?.let { file ->
                    if (file.exists()) file.delete()
                }
            }
        }
    }.flowOn(Dispatchers.IO)

    suspend fun cacheLiveMp4Locally(videoUrl: String): Result<File> = withContext(Dispatchers.IO) {
        var result: Result<File> = Result.failure(IllegalStateException("Download did not complete"))
        downloadLiveWallpaper(videoUrl).collect { state ->
            when (state) {
                is LiveDownloadState.Success -> result = Result.success(state.file)
                is LiveDownloadState.Error -> result = Result.failure(IllegalStateException(state.message))
                else -> Unit
            }
        }
        result
    }
}
