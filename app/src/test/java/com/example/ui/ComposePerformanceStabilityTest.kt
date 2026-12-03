package com.example.ui

import androidx.compose.ui.graphics.Color
import com.example.domain.model.AppWallpaper
import com.example.ui.screens.resolveMaterialYouSeed
import com.example.ui.state.DetailActionState
import com.example.ui.state.HomeUiState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ComposePerformanceStabilityTest {

    @Test
    fun resolveMaterialYouSeed_handlesIntMinValueHashCodeSafely() {
        // "polygenelubricants".hashCode() == Int.MIN_VALUE (-2147483648), where kotlin.math.abs() overflows negative.
        val minHashId = "polygenelubricants"
        assertEquals(Int.MIN_VALUE, minHashId.hashCode())

        val wallpaper = AppWallpaper(
            id = minHashId,
            title = "Min Hash Wallpaper",
            animeSeries = "Test Series",
            imageUrl = "https://example.com/full.jpg",
            thumbnailUrl = "https://example.com/thumb.jpg",
            dominantColor = null,
        )

        val resolved = resolveMaterialYouSeed(wallpaper)
        assertNotEquals(Color.Unspecified, resolved)
    }

    @Test
    fun homeUiState_decoupledFromDetailActionProgressFields() {
        val homePropertyNames = HomeUiState::class.java.declaredFields.map { it.name }.toSet()
        assertFalse("HomeUiState must not hold isProcessingAction", "isProcessingAction" in homePropertyNames)
        assertFalse("HomeUiState must not hold processingLabel", "processingLabel" in homePropertyNames)
        assertFalse("HomeUiState must not hold liveDownloadProgress", "liveDownloadProgress" in homePropertyNames)
        assertFalse("HomeUiState must not hold appliedSuccessTarget", "appliedSuccessTarget" in homePropertyNames)

        val detailPropertyNames = DetailActionState::class.java.declaredFields.map { it.name }.toSet()
        assertTrue("DetailActionState must hold isProcessingAction", "isProcessingAction" in detailPropertyNames)
        assertTrue("DetailActionState must hold processingLabel", "processingLabel" in detailPropertyNames)
        assertTrue("DetailActionState must hold liveDownloadProgress", "liveDownloadProgress" in detailPropertyNames)
        assertTrue("DetailActionState must hold appliedSuccessTarget", "appliedSuccessTarget" in detailPropertyNames)
    }
}
