package com.example.core.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import java.io.IOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

class UserFacingErrorMapperTest {

    @Test
    fun `mapThrowable maps offline network exceptions to no internet message`() {
        assertEquals(
            UserFacingErrorMapper.NO_INTERNET_MESSAGE,
            UserFacingErrorMapper.mapThrowable(UnknownHostException("Unable to resolve host \"cdn.jsdelivr.net\"")),
        )
        assertEquals(
            UserFacingErrorMapper.NO_INTERNET_MESSAGE,
            UserFacingErrorMapper.mapThrowable(ConnectException("Failed to connect to pub-123.r2.dev/1.2.3.4:443")),
        )
        assertEquals(
            UserFacingErrorMapper.NO_INTERNET_MESSAGE,
            UserFacingErrorMapper.mapThrowable(NoRouteToHostException("No route to host")),
        )
    }

    @Test
    fun `mapThrowable maps SocketTimeoutException and nested timeout cause to timeout message`() {
        assertEquals(
            UserFacingErrorMapper.TIMEOUT_MESSAGE,
            UserFacingErrorMapper.mapThrowable(SocketTimeoutException("timeout")),
        )
        val wrapped = IOException("Download failed", SocketTimeoutException("Read timed out"))
        assertEquals(
            UserFacingErrorMapper.TIMEOUT_MESSAGE,
            UserFacingErrorMapper.mapThrowable(wrapped),
        )
    }

    @Test
    fun `mapThrowable hides raw URLs and technical exceptions behind generic message`() {
        val raw = IOException("HTTP 503 fetching https://pub-abc.r2.dev/wallpapers/foo.webp")
        val mapped = UserFacingErrorMapper.mapThrowable(raw)
        assertEquals(UserFacingErrorMapper.GENERIC_WALLPAPER_ERROR, mapped)
        assertFalse(mapped.contains("http", ignoreCase = true))
        assertFalse(mapped.contains("r2.dev", ignoreCase = true))
        assertFalse(mapped.contains("503"))
    }

    @Test
    fun `sanitizeMessage strips CDN URLs and technical keywords while keeping friendly messages`() {
        assertEquals(
            UserFacingErrorMapper.NO_INTERNET_MESSAGE,
            UserFacingErrorMapper.sanitizeMessage("Unable to resolve host \"cdn.jsdelivr.net\": No address associated"),
        )
        assertEquals(
            UserFacingErrorMapper.TIMEOUT_MESSAGE,
            UserFacingErrorMapper.sanitizeMessage("SocketTimeoutException: read timed out"),
        )
        assertEquals(
            UserFacingErrorMapper.GENERIC_WALLPAPER_ERROR,
            UserFacingErrorMapper.sanitizeMessage("Failed to fetch https://raw.githubusercontent.com/user/repo/main/data.json"),
        )
        assertEquals(
            UserFacingErrorMapper.GENERIC_WALLPAPER_ERROR,
            UserFacingErrorMapper.sanitizeMessage("Unexpected error: java.io.IOException at OkHttp"),
        )
        assertEquals(
            "Saved wallpaper to Gallery!",
            UserFacingErrorMapper.sanitizeMessage("Saved wallpaper to Gallery!"),
        )
    }
}
