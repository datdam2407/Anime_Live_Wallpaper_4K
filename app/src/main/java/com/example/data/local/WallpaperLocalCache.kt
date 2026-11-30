package com.example.data.local

import android.content.Context
import android.util.Log
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import okio.BufferedSource
import okio.buffer
import okio.sink
import okio.source
import java.io.File

private val Context.staticWallpaperCacheDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "kuro_static_wallpaper_cache",
)

/**
 * Local persistence contract for the static wallpaper catalog JSON string
 * supporting Stale-While-Revalidate startup hydration.
 */
interface WallpaperLocalCache {
    suspend fun getJson(): String?
    fun openBufferedSource(): BufferedSource? = null
    suspend fun saveJson(json: String)
    suspend fun getLastUpdatedAtMs(): Long
    fun observeJson(): Flow<String?>
}

/**
 * DataStore-backed persistent JSON cache for `static_wallpapers_v1.json`.
 * Automatically migrates any legacy file cache into DataStore on first read.
 */
class DataStoreWallpaperLocalCache(
    private val context: Context,
    private val legacyCacheFile: File? = null,
    private val clock: () -> Long = { System.currentTimeMillis() },
) : WallpaperLocalCache {

    private object Keys {
        val STATIC_CATALOG_JSON = stringPreferencesKey("static_catalog_json")
        val STATIC_CATALOG_UPDATED_AT_MS = longPreferencesKey("static_catalog_updated_at_ms")
    }

    override suspend fun getJson(): String? = withContext(Dispatchers.IO) {
        val prefs = runCatching { context.staticWallpaperCacheDataStore.data.first() }.getOrNull()
        val stored = prefs?.get(Keys.STATIC_CATALOG_JSON)?.takeIf { it.isNotBlank() }
        if (stored != null) {
            return@withContext stored
        }

        // One-time migration from legacy disk file cache if present.
        val legacy = legacyCacheFile
        if (legacy != null && legacy.exists() && legacy.length() > 0L) {
            val migrated = runCatching { legacy.readText(Charsets.UTF_8) }
                .getOrNull()
                ?.takeIf { it.isNotBlank() }
            if (migrated != null) {
                runCatching { saveJson(migrated) }
                return@withContext migrated
            }
        }
        null
    }

    override suspend fun saveJson(json: String) {
        if (json.isBlank()) return
        withContext(Dispatchers.IO) {
            runCatching {
                val now = clock()
                context.staticWallpaperCacheDataStore.edit { prefs ->
                    prefs[Keys.STATIC_CATALOG_JSON] = json
                    prefs[Keys.STATIC_CATALOG_UPDATED_AT_MS] = now
                }
            }.onFailure { err ->
                runCatching { Log.w(TAG, "Failed to persist static wallpaper JSON to DataStore: ${err.message}") }
            }
        }
    }

    override suspend fun getLastUpdatedAtMs(): Long = withContext(Dispatchers.IO) {
        val stored = runCatching {
            context.staticWallpaperCacheDataStore.data.first()[Keys.STATIC_CATALOG_UPDATED_AT_MS]
        }.getOrNull()
        if (stored != null && stored > 0L) {
            return@withContext stored
        }
        val legacyModified = legacyCacheFile?.takeIf { it.exists() }?.lastModified() ?: 0L
        if (legacyModified > 0L) legacyModified else Long.MIN_VALUE
    }

    override fun observeJson(): Flow<String?> {
        return context.staticWallpaperCacheDataStore.data.map { prefs ->
            prefs[Keys.STATIC_CATALOG_JSON]?.takeIf { it.isNotBlank() }
        }
    }

    companion object {
        private const val TAG = "WallpaperLocalCache"
    }
}

/**
 * Atomic file-backed [WallpaperLocalCache] used when a specific disk file is provided (e.g., JVM tests).
 */
class FileWallpaperLocalCache(
    private val file: File,
    private val clock: () -> Long = { System.currentTimeMillis() },
) : WallpaperLocalCache {

    private val jsonFlow = MutableStateFlow<String?>(null)

    override suspend fun getJson(): String? = withContext(Dispatchers.IO) {
        if (!file.exists() || file.length() <= 0L) return@withContext null
        runCatching { file.readText(Charsets.UTF_8) }
            .getOrNull()
            ?.takeIf { it.isNotBlank() }
    }

    /**
     * Streams the cached JSON file directly via Okio [BufferedSource] so Moshi can parse
     * 6,167+ items (~4 MB) without allocating an intermediate multi-megabyte [String] in RAM.
     */
    override fun openBufferedSource(): BufferedSource? {
        if (!file.exists() || file.length() <= 0L) return null
        return runCatching { file.source().buffer() }.getOrNull()
    }

    override suspend fun saveJson(json: String) {
        if (json.isBlank()) return
        withContext(Dispatchers.IO) {
            try {
                file.parentFile?.mkdirs()
                val tmp = File(file.parentFile, "${file.name}.tmp")
                tmp.sink().buffer().use { sink -> sink.writeUtf8(json) }
                if (!tmp.renameTo(file)) {
                    file.sink().buffer().use { sink -> sink.writeUtf8(json) }
                    tmp.delete()
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Throwable) {
            }
        }
    }

    /**
     * Streams a network [BufferedSource] directly to a temporary file on disk (validating leading `{`),
     * runs [validator] against the temporary file BEFORE touching [file], and atomically renames onto
     * [file] ONLY if [validator] returns non-null. Preserves any existing good [file] on corrupt or
     * truncated mid-stream failures, and always rethrows [CancellationException].
     */
    suspend fun <T : Any> saveFromSourceValidated(
        source: BufferedSource,
        validator: (File) -> T?,
    ): T? = withContext(Dispatchers.IO) {
        val tmp = File(file.parentFile ?: File("."), "${file.name}.stream.tmp")
        try {
            file.parentFile?.mkdirs()
            var sawLeadingBrace = false
            var checkedLeadingNonWhitespace = false
            val peeked = source.peek()
            while (!peeked.exhausted()) {
                val b = peeked.readByte().toInt() and 0xFF
                if (b == ' '.code || b == '\n'.code || b == '\r'.code || b == '\t'.code || b == 0xEF || b == 0xBB || b == 0xBF) {
                    continue
                }
                checkedLeadingNonWhitespace = true
                sawLeadingBrace = (b == '{'.code)
                break
            }
            if (!checkedLeadingNonWhitespace || !sawLeadingBrace) {
                return@withContext null
            }
            val bytesWritten = tmp.sink().buffer().use { sink ->
                sink.writeAll(source)
            }
            if (bytesWritten <= 2L) {
                tmp.delete()
                return@withContext null
            }
            val validated = validator(tmp)
            if (validated == null) {
                tmp.delete()
                return@withContext null
            }
            if (!tmp.renameTo(file)) {
                tmp.copyTo(file, overwrite = true)
                tmp.delete()
            }
            validated
        } catch (ce: CancellationException) {
            runCatching { tmp.delete() }
            throw ce
        } catch (_: Throwable) {
            runCatching { tmp.delete() }
            null
        }
    }

    /**
     * Streams a network [BufferedSource] directly to a temporary file on disk (validating leading `{`)
     * and atomically renames onto [file].
     */
    suspend fun saveFromSource(source: BufferedSource): Boolean {
        return saveFromSourceValidated(source) { true } == true
    }

    override suspend fun getLastUpdatedAtMs(): Long = withContext(Dispatchers.IO) {
        if (!file.exists()) return@withContext Long.MIN_VALUE
        file.lastModified().takeIf { it > 0L } ?: clock()
    }

    override fun observeJson(): Flow<String?> = jsonFlow.asStateFlow()
}

/**
 * Lightweight in-memory [WallpaperLocalCache] for unit tests or fallback when disk storage is unavailable.
 */
class InMemoryWallpaperLocalCache(
    initialJson: String? = null,
    private val clock: () -> Long = { System.currentTimeMillis() },
) : WallpaperLocalCache {

    private val state = MutableStateFlow(initialJson)
    @Volatile
    private var updatedAtMs: Long = if (initialJson.isNullOrBlank()) Long.MIN_VALUE else clock()

    override suspend fun getJson(): String? = state.value

    override suspend fun saveJson(json: String) {
        if (json.isBlank()) return
        state.value = json
        updatedAtMs = clock()
    }

    override suspend fun getLastUpdatedAtMs(): Long = updatedAtMs

    override fun observeJson(): Flow<String?> = state.asStateFlow()
}
