package com.example.data.remote

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.util.Log
import com.kuroanimelivewallpapers.app.BuildConfig
import com.squareup.moshi.Moshi
import okhttp3.Cache
import okhttp3.CacheControl
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.logging.HttpLoggingInterceptor
import retrofit2.Retrofit
import retrofit2.converter.moshi.MoshiConverterFactory
import java.io.File
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit

/**
 * Provides Disk-Cached OkHttpClients and Retrofit services with Offline Fallback:
 * - jsDelivr Live Catalog: 2-hour online cache, 7-day offline stale fallback.
 * - CDN Catalog HTTP Cache: 20 MB disk cache enabling ETag / If-None-Match 304 conditional requests.
 */
object NetworkClient {
    private const val TAG = "LIVE_DEBUG"
    private const val JSDELIVR_BASE_URL = "https://cdn.jsdelivr.net/"
    private const val DISK_CACHE_SIZE_BYTES = 30L * 1024L * 1024L // 30 MB
    private const val CATALOG_HTTP_CACHE_BYTES = 20L * 1024L * 1024L // 20 MB
    private val APP_USER_AGENT =
        "android:com.kuroanimelivewallpapers.app:v${BuildConfig.VERSION_NAME} (by /u/kurowall_engine)"

    private val moshi: Moshi by lazy {
        Moshi.Builder().build()
    }

    @Volatile
    private var cachedCatalogHttpClient: OkHttpClient? = null
    private val registeredHttpCaches = CopyOnWriteArrayList< Pair<String, Cache> >()

    /**
     * Single shared HTTP/2 + ConnectionPool OkHttpClient derived from [NetworkModule.rootOkHttpClient]
     * and reused across all CDN catalog repositories (Static, Live, Double, Matching, 3D Spatial, Rating).
     */
    val sharedCatalogOkHttpClient: OkHttpClient by lazy {
        val headerInterceptor = Interceptor { chain ->
            val request = chain.request().newBuilder()
                .header("User-Agent", APP_USER_AGENT)
                .header("Accept", "application/json, text/plain, */*")
                .build()
            chain.proceed(request)
        }
        NetworkModule.rootOkHttpClient.newBuilder()
            .connectTimeout(5L, TimeUnit.SECONDS)
            .readTimeout(15L, TimeUnit.SECONDS)
            .writeTimeout(10L, TimeUnit.SECONDS)
            .addInterceptor(headerInterceptor)
            .build()
    }

    /**
     * Returns a singleton HTTP-cached catalog [OkHttpClient] backed by `cacheDir/http_catalog_cache` (20 MB).
     * Rewrites `Cache-Control: no-cache` on 2xx responses while preserving `ETag` / `Last-Modified` so
     * OkHttp always performs lightweight conditional `If-None-Match` (`304 Not Modified`) checks instead
     * of serving 7-day stale `max-age=604800` jsDelivr responses without contacting the CDN.
     */
    fun getCatalogOkHttpClient(context: Context): OkHttpClient {
        cachedCatalogHttpClient?.let { return it }
        return synchronized(this) {
            cachedCatalogHttpClient ?: run {
                val appContext = context.applicationContext
                val httpCache = Cache(File(appContext.cacheDir, "http_catalog_cache"), CATALOG_HTTP_CACHE_BYTES)
                registeredHttpCaches.add("http_catalog_cache" to httpCache)
                val conditionalRevalidateInterceptor = Interceptor { chain ->
                    val response = chain.proceed(chain.request())
                    if (!response.isSuccessful) {
                        return@Interceptor response
                    }
                    response.newBuilder()
                        .removeHeader("Pragma")
                        .removeHeader("Expires")
                        .header("Cache-Control", "no-cache")
                        .build()
                }
                sharedCatalogOkHttpClient.newBuilder()
                    .cache(httpCache)
                    .addNetworkInterceptor(conditionalRevalidateInterceptor)
                    .build()
                    .also { cachedCatalogHttpClient = it }
            }
        }
    }

    /**
     * Safely evicts entries from all open OkHttp [Cache] instances via `Cache.evictAll()` so
     * `DiskLruCache` journal state stays consistent, and cleans unmounted cache directories.
     */
    fun evictAllHttpCaches(context: Context) {
        val appContext = context.applicationContext
        val mountedNames = mutableSetOf<String>()
        registeredHttpCaches.forEach { (folderName, cache) ->
            mountedNames += folderName
            runCatching { cache.evictAll() }
        }
        listOf("http_catalog_cache", "live_catalog_cache").forEach { folderName ->
            if (folderName !in mountedNames) {
                runCatching { File(appContext.cacheDir, folderName).deleteRecursively() }
            }
        }
    }

    /**
     * Never throws SecurityException even if ACCESS_NETWORK_STATE is absent or ConnectivityManager
     * is unavailable; defaults to `true` so live network requests are still attempted.
     */
    private fun isNetworkAvailableSafely(context: Context): Boolean {
        return try {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                ?: return true
            val network = cm.activeNetwork ?: return false
            val caps = cm.getNetworkCapabilities(network) ?: return false
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        } catch (e: SecurityException) {
            runCatching { Log.w(TAG, "ACCESS_NETWORK_STATE missing; defaulting to online", e) }
            true
        } catch (e: Exception) {
            runCatching { Log.w(TAG, "Connectivity check failed; defaulting to online", e) }
            true
        }
    }

    private fun buildCachedOkHttp(
        context: Context,
        cacheFolderName: String,
        maxAgeHours: Int,
        includeJsonHeaders: Boolean = true,
        connectTimeoutSec: Long = 20L,
        readTimeoutSec: Long = 25L,
        writeTimeoutSec: Long = 20L,
    ): OkHttpClient {
        val appContext = context.applicationContext
        val cacheDir = File(appContext.cacheDir, cacheFolderName)
        val cache = Cache(cacheDir, DISK_CACHE_SIZE_BYTES)
        registeredHttpCaches.add(cacheFolderName to cache)

        val headerInterceptor = Interceptor { chain ->
            val builder = chain.request().newBuilder()
                .header("User-Agent", APP_USER_AGENT)
            if (includeJsonHeaders) {
                builder.header("Accept", "application/json, text/plain, */*")
            }
            chain.proceed(builder.build())
        }

        // Offline-resilient interceptor:
        // 1. If device reports offline, try 7-day stale cache first; if uncached (504), still try network
        //    in case ConnectivityManager lagged during cold start or VPN handoff.
        // 2. If network throws IOException, fall back to 7-day stale disk cache if present.
        val offlineInterceptor = Interceptor { chain ->
            val originalRequest = chain.request()
            val staleCacheControl = CacheControl.Builder()
                .onlyIfCached()
                .maxStale(7, TimeUnit.DAYS)
                .build()

            if (!isNetworkAvailableSafely(appContext)) {
                val cachedResponse = chain.proceed(
                    originalRequest.newBuilder().cacheControl(staleCacheControl).build(),
                )
                if (cachedResponse.code != 504) {
                    return@Interceptor cachedResponse
                }
                cachedResponse.close()
            }

            try {
                chain.proceed(originalRequest)
            } catch (io: IOException) {
                val fallbackResponse = runCatching {
                    chain.proceed(originalRequest.newBuilder().cacheControl(staleCacheControl).build())
                }.getOrNull()
                if (fallbackResponse != null && fallbackResponse.code != 504) {
                    fallbackResponse
                } else {
                    fallbackResponse?.close()
                    throw io
                }
            }
        }

        // Online mode: cache 2xx responses on disk for maxAgeHours; never cache HTTP 4xx/5xx errors.
        val onlineInterceptor = Interceptor { chain ->
            val response = chain.proceed(chain.request())
            if (!response.isSuccessful) {
                return@Interceptor response
            }
            val cacheControl = CacheControl.Builder()
                .maxAge(maxAgeHours, TimeUnit.HOURS)
                .build()
            response.newBuilder()
                .removeHeader("Pragma")
                .removeHeader("Expires")
                .header("Cache-Control", cacheControl.toString())
                .build()
        }

        val logging = HttpLoggingInterceptor().apply {
            level = if (BuildConfig.DEBUG) {
                HttpLoggingInterceptor.Level.BASIC
            } else {
                HttpLoggingInterceptor.Level.NONE
            }
        }

        return sharedCatalogOkHttpClient.newBuilder()
            .cache(cache)
            .addInterceptor(headerInterceptor)
            .addInterceptor(offlineInterceptor)
            .addNetworkInterceptor(onlineInterceptor)
            .addInterceptor(logging)
            .connectTimeout(connectTimeoutSec, TimeUnit.SECONDS)
            .readTimeout(readTimeoutSec, TimeUnit.SECONDS)
            .writeTimeout(writeTimeoutSec, TimeUnit.SECONDS)
            .build()
    }

    /**
     * Live Wallpaper catalog client backed by jsDelivr CDN / GitHub Raw mirror
     * with snappy 8s/12s timeouts, 2h online disk cache, and 7d offline fallback.
     */
    fun createLiveCatalogApi(context: Context): LiveCatalogApi {
        return Retrofit.Builder()
            .baseUrl(JSDELIVR_BASE_URL)
            .client(
                buildCachedOkHttp(
                    context = context,
                    cacheFolderName = "live_catalog_cache",
                    maxAgeHours = 2,
                    connectTimeoutSec = 8L,
                    readTimeoutSec = 12L,
                    writeTimeoutSec = 8L,
                ),
            )
            .addConverterFactory(MoshiConverterFactory.create(moshi))
            .build()
            .create(LiveCatalogApi::class.java)
    }
}
