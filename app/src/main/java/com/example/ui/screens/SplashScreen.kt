package com.example.ui.screens

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.theme.CrimsonBlade
import com.example.ui.theme.CrimsonGlow
import com.example.ui.theme.InkWhite
import com.example.ui.theme.ObsidianVoid
import com.kuroanimelivewallpapers.app.R
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private const val SPLASH_MIN_DURATION_MS = 450L
private const val SPLASH_MAX_DURATION_MS = 1_400L
private const val SPLASH_EXIT_ANIMATION_MS = 120L

private val SPLASH_BOTTOM_SCRIM = Brush.verticalGradient(
    0.0f to Color.Transparent,
    0.45f to Color.Transparent,
    0.72f to Color.Black.copy(alpha = 0.45f),
    1.0f to Color.Black.copy(alpha = 0.85f),
)

@Composable
fun SplashScreen(
    isPreloadComplete: Boolean = false,
    onFinished: () -> Unit,
) {
    val contentAlpha = remember { Animatable(0f) }
    val hudAlpha = remember { Animatable(1f) }
    val progress = remember { Animatable(0.14f) }
    val bgScale = remember { Animatable(1.0f) }

    val latestPreloadComplete by rememberUpdatedState(isPreloadComplete)
    val latestOnFinished by rememberUpdatedState(onFinished)

    LaunchedEffect(Unit) {
        val startedAt = System.currentTimeMillis()
        launch {
            bgScale.animateTo(
                targetValue = 1.05f,
                animationSpec = tween(
                    durationMillis = SPLASH_MAX_DURATION_MS.toInt(),
                    easing = LinearOutSlowInEasing,
                ),
            )
        }
        launch {
            contentAlpha.animateTo(
                targetValue = 1f,
                animationSpec = tween(durationMillis = 200, easing = FastOutSlowInEasing),
            )
        }
        launch {
            progress.animateTo(
                targetValue = 0.45f,
                animationSpec = tween(durationMillis = 260, easing = FastOutSlowInEasing),
            )
        }

        // Exit smoothly as soon as preload finishes after >= 450ms, capped at 1,400ms total.
        val maxWaitMs = SPLASH_MAX_DURATION_MS - SPLASH_EXIT_ANIMATION_MS
        while (true) {
            val elapsed = System.currentTimeMillis() - startedAt
            if ((latestPreloadComplete && elapsed >= SPLASH_MIN_DURATION_MS) || elapsed >= maxWaitMs) {
                break
            }
            val fraction = (elapsed.toFloat() / maxWaitMs.toFloat()).coerceIn(0f, 1f)
            val targetProgress = (0.24f + fraction * 0.66f).coerceAtMost(0.90f)
            if (targetProgress > progress.value) {
                progress.snapTo(targetProgress)
            }
            delay(24L)
        }

        val remainingBudgetMs = (SPLASH_MAX_DURATION_MS - (System.currentTimeMillis() - startedAt))
            .coerceIn(0L, SPLASH_EXIT_ANIMATION_MS)
            .toInt()
        if (remainingBudgetMs > 0) {
            launch {
                hudAlpha.animateTo(
                    targetValue = 0f,
                    animationSpec = tween(durationMillis = remainingBudgetMs, easing = FastOutSlowInEasing),
                )
            }
            progress.animateTo(
                targetValue = 1f,
                animationSpec = tween(durationMillis = remainingBudgetMs, easing = FastOutSlowInEasing),
            )
        } else {
            progress.snapTo(1f)
            hudAlpha.snapTo(0f)
        }
        latestOnFinished()
    }

    val brandName = stringResource(id = R.string.home_brand_name)
    val brandTitle = remember(brandName) {
        buildAnnotatedString {
            if (brandName.length >= 4) {
                withStyle(SpanStyle(color = InkWhite)) {
                    append(brandName.substring(0, 2))
                }
                withStyle(SpanStyle(color = CrimsonBlade)) {
                    append(brandName.substring(2))
                }
            } else {
                withStyle(SpanStyle(color = InkWhite)) {
                    append(brandName)
                }
            }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(ObsidianVoid)
            .testTag("splash_screen"),
    ) {
        // Full-screen artwork background with subtle cinematic zoom (1.0f -> 1.05f)
        Image(
            painter = painterResource(id = R.drawable.img_splash_bg),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    scaleX = bgScale.value
                    scaleY = bgScale.value
                },
        )

        // Smooth dark bottom gradient from middle to bottom for refined logo legibility
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(SPLASH_BOTTOM_SCRIM),
        )

        // Bottom-center KURO logo + sleek thin progress bar
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal))
                .padding(horizontal = 32.dp)
                .padding(bottom = 52.dp)
                .graphicsLayer {
                    alpha = contentAlpha.value * hudAlpha.value
                },
        ) {
            Text(
                text = brandTitle,
                style = MaterialTheme.typography.displaySmall.copy(
                    fontSize = 42.sp,
                    fontWeight = FontWeight.Black,
                    letterSpacing = 6.sp,
                    shadow = Shadow(
                        color = Color.Black.copy(alpha = 0.65f),
                        offset = Offset(0f, 4f),
                        blurRadius = 12f,
                    ),
                ),
                textAlign = TextAlign.Center,
                modifier = Modifier.testTag("splash_headline"),
            )

            Spacer(modifier = Modifier.height(18.dp))

            Box(
                modifier = Modifier
                    .width(168.dp)
                    .height(3.dp)
                    .clip(CircleShape)
                    .background(InkWhite.copy(alpha = 0.22f))
                    .drawWithCache {
                        val fillBrush = Brush.horizontalGradient(
                            colors = listOf(
                                InkWhite,
                                CrimsonGlow,
                                CrimsonBlade,
                            ),
                        )
                        onDrawBehind {
                            val fillFraction = progress.value.coerceIn(0.08f, 1f)
                            val fillWidth = size.width * fillFraction
                            val radius = size.height / 2f
                            drawRoundRect(
                                brush = fillBrush,
                                size = Size(fillWidth, size.height),
                                cornerRadius = CornerRadius(radius, radius),
                            )
                        }
                    }
                    .testTag("splash_progress_bar"),
            )
        }
    }
}
