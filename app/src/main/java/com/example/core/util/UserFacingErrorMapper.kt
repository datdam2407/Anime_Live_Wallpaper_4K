package com.example.core.util




import android.util.Log
import com.kuroanimelivewallpapers.app.BuildConfig
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException




/**
 * Centralizes user-facing error translation so raw network exceptions, stack traces,
 * HTTP status codes, and CDN/R2 URLs never leak into Snackbars, Dialogs, or UI banners.
 */
object UserFacingErrorMapper {
    const val NO_INTERNET_MESSAGE =
        "No internet connection. Please check your network and try again."
    const val TIMEOUT_MESSAGE =
        "Connection timed out. Please try again."
    const val GENERIC_WALLPAPER_ERROR =
        "Unable to load wallpaper right now. Please try again."




    private val OFFLINE_KEYWORDS = listOf(
        "unable to resolve host",
        "no address associated",
        "network is unreachable",
        "failed to connect",
        "econnrefused",
        "enetunreach",
        "unknownhostexception",
        "connectexception",
        "noroutetohostexception",
    )




    private val TIMEOUT_KEYWORDS = listOf(
        "timeout",
        "timed out",
        "sockettimeoutexception",
    )




    private val TECHNICAL_OR_URL_TOKENS = listOf(
        "http://",
        "https://",
        "http ",
        "r2.dev",
        "jsdelivr",
        "github",
        "exception",
        "unable to resolve host",
        "timeout",
        "timed out",
        "logcat",
        "live_debug",
        "sslhandshake",
        "socket",
        "eof",
        "java.",
        "javax.",
        "okhttp",
        "retrofit",
        "moshi",
    )




    fun mapThrowable(
        throwable: Throwable?,
        tag: String = "KuroError",
        debugContext: String? = null,
        fallbackMessage: String = GENERIC_WALLPAPER_ERROR,
    ): String {
        if (throwable != null && BuildConfig.DEBUG) {
            runCatching {
                val contextPrefix = debugContext?.takeIf { it.isNotBlank() }?.let { "$it: " }.orEmpty()
                Log.e(tag, "contextPrefix{throwable.javaClass.simpleName}: ${throwable.message}", throwable)
            }
        }




        if (throwable == null) return fallbackMessage




        var current: Throwable? = throwable
        var depth = 0
        while (current != null && depth < 8) {
            when (current) {
                is UnknownHostException,
                is ConnectException,
                is NoRouteToHostException,
                    -> return NO_INTERNET_MESSAGE




                is SocketTimeoutException -> return TIMEOUT_MESSAGE
            }
            val msg = current.message?.lowercase().orEmpty()
            if (OFFLINE_KEYWORDS.any { msg.contains(it) }) {
                return NO_INTERNET_MESSAGE
            }
            if (TIMEOUT_KEYWORDS.any { msg.contains(it) }) {
                return TIMEOUT_MESSAGE
            }
            current = current.cause
            depth++
        }




        return fallbackMessage
    }




    fun sanitizeMessage(
        raw: String?,
        fallbackMessage: String = GENERIC_WALLPAPER_ERROR,
    ): String {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isEmpty()) return fallbackMessage




        val lower = trimmed.lowercase()
        if (OFFLINE_KEYWORDS.any { lower.contains(it) }) {
            return NO_INTERNET_MESSAGE
        }
        if (TIMEOUT_KEYWORDS.any { lower.contains(it) }) {
            return TIMEOUT_MESSAGE
        }
        if (TECHNICAL_OR_URL_TOKENS.any { lower.contains(it) }) {
            return fallbackMessage
        }
        if (lower.contains("http") || lower.contains("https")) {
            return fallbackMessage
        }
        return trimmed
    }
}
