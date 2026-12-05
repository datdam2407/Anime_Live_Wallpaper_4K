package com.example.data.remote

import com.kuroanimelivewallpapers.app.BuildConfig
import com.squareup.moshi.Moshi
import okhttp3.ConnectionPool
import okhttp3.ConnectionSpec
import okhttp3.Dispatcher
import okhttp3.Dns
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.logging.HttpLoggingInterceptor
import retrofit2.Retrofit
import retrofit2.converter.moshi.MoshiConverterFactory
import java.io.IOException
import java.io.InterruptedIOException
import java.net.Inet4Address
import java.net.InetAddress
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.ThreadLocalRandom
import java.util.concurrent.TimeUnit

object NetworkModule {
    private const val REDDIT_BASE_URL = "https://www.reddit.com/"
    private val APP_USER_AGENT =
        "android:com.kuroanimelivewallpapers.app:v${BuildConfig.VERSION_NAME} (by /u/kurowall_engine)"
    const val MEDIA_USER_AGENT =
        "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"

    /**
     * Prefers IPv4 addresses ahead of IPv6 when resolving CDN hosts (Cloudflare R2, jsDelivr, Wallhaven).
     * Prevents hangs/timeouts on OEM ROMs (e.g., Xiaomi MIUI/HyperOS) and regional ISPs with flaky IPv6 routes.
     */
    val Ipv4PreferredDns: Dns = object : Dns {
        override fun lookup(hostname: String): List<InetAddress> {
            val addresses = Dns.SYSTEM.lookup(hostname)
            val ipv4 = ArrayList<InetAddress>(addresses.size)
            val others = ArrayList<InetAddress>(addresses.size)
            for (addr in addresses) {
                if (addr is Inet4Address) {
                    ipv4.add(addr)
                } else {
                    others.add(addr)
                }
            }
            return if (ipv4.isEmpty()) addresses else ipv4 + others
        }
    }

    val tlsConnectionSpecs: List<ConnectionSpec> = listOf(
        ConnectionSpec.MODERN_TLS,
    )

    private val moshi: Moshi by lazy {
        Moshi.Builder().build()
    }

    private fun createLoggingInterceptor(): HttpLoggingInterceptor {
        return HttpLoggingInterceptor().apply {
            level = if (BuildConfig.DEBUG) {
                HttpLoggingInterceptor.Level.BASIC
            } else {
                HttpLoggingInterceptor.Level.NONE
            }
        }
    }

    /**
     * Process-wide root [OkHttpClient] sharing a single thread-pool [Dispatcher], HTTP/2
     * [ConnectionPool], TLS session cache, and IPv4-preferred DNS across API, CDN catalog, and R2 media clients.
     */
    val rootOkHttpClient: OkHttpClient by lazy {
        val sharedDispatcher = Dispatcher().apply {
            maxRequests = 64
            maxRequestsPerHost = 10
        }
        OkHttpClient.Builder()
            .dispatcher(sharedDispatcher)
            .connectionPool(ConnectionPool(16, 60, TimeUnit.SECONDS))
            .protocols(listOf(Protocol.HTTP_2, Protocol.HTTP_1_1))
            .dns(Ipv4PreferredDns)
            .connectionSpecs(tlsConnectionSpecs)
            .followRedirects(true)
            .followSslRedirects(true)
            .retryOnConnectionFailure(true)
            .build()
    }

    /**
     * Dedicated client for REST/JSON endpoints (Reddit API), derived from [rootOkHttpClient].
     */
    val apiOkHttpClient: OkHttpClient by lazy {
        val apiHeaderInterceptor = Interceptor { chain ->
            val request = chain.request().newBuilder()
                .header("User-Agent", APP_USER_AGENT)
                .header("Accept", "application/json")
                .build()
            chain.proceed(request)
        }
        rootOkHttpClient.newBuilder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(25, TimeUnit.SECONDS)
            .writeTimeout(20, TimeUnit.SECONDS)
            .addInterceptor(apiHeaderInterceptor)
            .addInterceptor(createLoggingInterceptor())
            .build()
    }

    /**
     * Dedicated client for binary media (Coil images, Media3/ExoPlayer streams, MP4 downloads),
     * derived from [rootOkHttpClient] to share TLS sessions and connection pools.
     */
    val mediaOkHttpClient: OkHttpClient by lazy {
        val mediaHeaderInterceptor = Interceptor { chain ->
            val original = chain.request()
            val builder = original.newBuilder()
                .header("User-Agent", MEDIA_USER_AGENT)
            if (original.header("Accept") == null) {
                builder.header("Accept", "image/avif,image/webp,image/apng,image/jpeg,image/png,image/*,*/*;q=0.8")
            }
            chain.proceed(builder.build())
        }
        val transientGetRetryInterceptor = createTransientGetRetryInterceptor()
        rootOkHttpClient.newBuilder()
            .connectTimeout(25, TimeUnit.SECONDS)
            .readTimeout(45, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .addInterceptor(mediaHeaderInterceptor)
            .addInterceptor(transientGetRetryInterceptor)
            .addInterceptor(createLoggingInterceptor())
            .build()
    }

    internal const val MAX_RETRY_AFTER_MS = 1_500L
    private val RETRYABLE_HTTP_CODES = setOf(429, 502, 503, 504)
    private val RETRY_BASE_DELAYS_MS = longArrayOf(300L)
    private val RETRY_JITTER_BOUNDS_MS = longArrayOf(150L)

    internal fun parseRetryAfterDelayMs(
        headerValue: String?,
        nowMs: Long = System.currentTimeMillis(),
    ): Long? {
        val raw = headerValue?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        raw.toLongOrNull()?.let { seconds ->
            return (seconds.coerceAtLeast(0L) * 1_000L).coerceAtMost(MAX_RETRY_AFTER_MS)
        }
        return runCatching {
            val formatter = SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss zzz", Locale.US).apply {
                timeZone = TimeZone.getTimeZone("GMT")
            }
            val parsedDate = formatter.parse(raw) ?: return null
            (parsedDate.time - nowMs).coerceIn(0L, MAX_RETRY_AFTER_MS)
        }.getOrNull()
    }

    internal fun createTransientGetRetryInterceptor(
        sleepFn: (Long) -> Unit = { delayMs ->
            if (delayMs > 0L) Thread.sleep(delayMs)
        },
        jitterProvider: (Long) -> Long = { bound ->
            if (bound <= 0L) 0L else ThreadLocalRandom.current().nextLong(0L, bound + 1L)
        },
        clock: () -> Long = { System.currentTimeMillis() },
    ): Interceptor = Interceptor { chain ->
        val request = chain.request()
        if (!request.method.equals("GET", ignoreCase = true)) {
            return@Interceptor chain.proceed(request)
        }
        val maxAttempts = RETRY_BASE_DELAYS_MS.size + 1
        var attempt = 0
        var lastError: IOException? = null
        while (attempt < maxAttempts) {
            attempt += 1
            var retryDelayMs: Long? = null
            try {
                val response = chain.proceed(request)
                val retryableHttp = response.code in RETRYABLE_HTTP_CODES
                if (!retryableHttp || attempt >= maxAttempts) {
                    return@Interceptor response
                }
                val retryIdx = (attempt - 1).coerceIn(0, RETRY_BASE_DELAYS_MS.lastIndex)
                val retryAfterHeader = response.header("Retry-After")
                response.close()
                val parsedRetryAfter = parseRetryAfterDelayMs(retryAfterHeader, nowMs = clock())
                retryDelayMs = parsedRetryAfter ?: (
                        RETRY_BASE_DELAYS_MS[retryIdx] + jitterProvider(RETRY_JITTER_BOUNDS_MS[retryIdx])
                        ).coerceIn(0L, MAX_RETRY_AFTER_MS)
            } catch (io: IOException) {
                lastError = io
                if (attempt >= maxAttempts) throw io
                val retryIdx = (attempt - 1).coerceIn(0, RETRY_BASE_DELAYS_MS.lastIndex)
                retryDelayMs = (
                        RETRY_BASE_DELAYS_MS[retryIdx] + jitterProvider(RETRY_JITTER_BOUNDS_MS[retryIdx])
                        ).coerceIn(0L, MAX_RETRY_AFTER_MS)
            }
            if (retryDelayMs != null && retryDelayMs > 0L) {
                try {
                    sleepFn(retryDelayMs)
                } catch (ie: InterruptedException) {
                    Thread.currentThread().interrupt()
                    throw InterruptedIOException("Retry backoff interrupted").apply { initCause(ie) }
                }
            }
        }
        throw lastError ?: IOException("Media request failed")
    }

    val redditService: RedditService by lazy {
        Retrofit.Builder()
            .baseUrl(REDDIT_BASE_URL)
            .client(apiOkHttpClient)
            .addConverterFactory(MoshiConverterFactory.create(moshi))
            .build()
            .create(RedditService::class.java)
    }
}
