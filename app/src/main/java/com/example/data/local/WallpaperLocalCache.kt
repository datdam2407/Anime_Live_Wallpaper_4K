package com.example.data.local

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import okio.Buffer
import okio.BufferedSource
import okio.buffer
import okio.sink
import okio.source
import java.io.File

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

    /**
     * Streams a network [BufferedSource] via Okio, validates leading `{` and runs [validator]
     * against a [BufferedSource] without allocating an intermediate full-body [String] prior to
     * validation, persisting ONLY when [validator] returns non-null.
     */
    suspend fun <T : Any> saveFromBufferedSourceValidated(
        source: BufferedSource,
        validator: (BufferedSource) -> T?,
    ): T? {
        val peeked = source.peek()
        var sawLeadingBrace = false
        var checkedLeadingNonWhitespace = false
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
            return null
        }
        val buffer = Buffer()
        val bytesWritten = buffer.writeAll(source)
        if (bytesWritten <= 2L) return null
        val validated = validator(buffer.clone()) ?: return null
        saveJson(buffer.readUtf8())
        return validated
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
                val ts = clock()
                if (ts > 0L) {
                    runCatching { file.setLastModified(ts) }
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Throwable) {
            }
        }
    }

    override suspend fun <T : Any> saveFromBufferedSourceValidated(
        source: BufferedSource,
        validator: (BufferedSource) -> T?,
    ): T? {
        return saveFromSourceValidated(source) { tmpFile ->
            tmpFile.source().buffer().use { buffered ->
                validator(buffered)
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
            val ts = clock()
            if (ts > 0L) {
                runCatching { file.setLastModified(ts) }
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
