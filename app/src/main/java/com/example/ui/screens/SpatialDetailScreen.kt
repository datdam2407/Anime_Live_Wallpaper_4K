package com.example.ui.screens

import android.content.Context
import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.opengl.GLSurfaceView
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.FlashlightOn
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.PhotoCamera
import androidx.compose.material.icons.rounded.PlayCircleOutline
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import coil.compose.AsyncImage
import coil.imageLoader
import coil.request.CachePolicy
import coil.request.ImageRequest
import coil.request.SuccessResult
import coil.size.Precision
import coil.size.Scale
import com.example.domain.model.SpatialWallpaperItem
import com.example.spatial.SpatialDepthGlProgram
import com.example.spatial.SpatialDepthGlRenderer
import com.example.ui.theme.CrimsonBlade
import com.example.ui.theme.CyberCyan
import com.example.ui.theme.HairlineBorder
import com.example.ui.theme.InkMuted
import com.example.ui.theme.InkWhite
import com.example.ui.theme.ObsidianSurface
import com.example.ui.theme.ObsidianSurfaceElevated
import com.example.ui.theme.ObsidianVoid
import com.kuroanimelivewallpapers.app.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

@Composable
fun SpatialDetailScreen(
    item: SpatialWallpaperItem?,
    isProcessing: Boolean,
    processingLabel: String?,
    onBack: () -> Unit,
    onApply3DWallpaper: (SpatialWallpaperItem) -> Unit,
    onApplyStatic: (SpatialWallpaperItem) -> Unit,
    onDownloadWithAd: (SpatialWallpaperItem) -> Unit,
    modifier: Modifier = Modifier,
) {
    BackHandler(onBack = onBack)

    if (item == null) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = modifier
                .fillMaxSize()
                .background(ObsidianVoid)
                .statusBarsPadding()
                .navigationBarsPadding(),
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                CircularProgressIndicator(color = CrimsonBlade)
                Text(
                    text = "Loading 3D Spatial wallpaper…",
                    style = MaterialTheme.typography.bodyMedium,
                    color = InkMuted,
                )
            }
        }
        return
    }

    val context = LocalContext.current
    val density = LocalDensity.current
    val lifecycleOwner = LocalLifecycleOwner.current

    // Sensor tilt state (-1f..1f) driven by ROTATION_VECTOR (fallback ACCELEROMETER) + low-pass filter
    var sensorTiltX by remember { mutableFloatStateOf(0f) }
    var sensorTiltY by remember { mutableFloatStateOf(0f) }

    // Interactive touch-drag tilt fallback so Emulator & touch-only users experience 3D depth immediately
    var rawDragTiltX by remember { mutableFloatStateOf(0f) }
    var rawDragTiltY by remember { mutableFloatStateOf(0f) }
    var isDragging by remember { mutableStateOf(false) }

    val animatedDragX by animateFloatAsState(
        targetValue = if (isDragging) rawDragTiltX else 0f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessLow,
        ),
        label = "spatial_drag_x",
    )
    val animatedDragY by animateFloatAsState(
        targetValue = if (isDragging) rawDragTiltY else 0f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessLow,
        ),
        label = "spatial_drag_y",
    )

    DisposableEffect(context) {
        val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
        val rotationSensor = sensorManager?.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
        val accelSensor = if (rotationSensor == null) {
            sensorManager?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        } else {
            null
        }
        val activeSensor = rotationSensor ?: accelSensor
        val rotationMatrix = FloatArray(9)
        val orientationAngles = FloatArray(3)
        var basePitch = 0f
        var baseRoll = 0f
        var calibrated = false
        var smoothedX = 0f
        var smoothedY = 0f

        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                val targetX: Float
                val targetY: Float
                when (event.sensor.type) {
                    Sensor.TYPE_ROTATION_VECTOR -> {
                        SensorManager.getRotationMatrixFromVector(rotationMatrix, event.values)
                        SensorManager.getOrientation(rotationMatrix, orientationAngles)
                        val pitch = orientationAngles[1]
                        val roll = orientationAngles[2]
                        if (!calibrated) {
                            basePitch = pitch
                            baseRoll = roll
                            calibrated = true
                        }
                        val deltaRoll = roll - baseRoll
                        val deltaPitch = pitch - basePitch
                        // Gently re-center baseline so natural posture changes stay balanced
                        baseRoll += deltaRoll * 0.012f
                        basePitch += deltaPitch * 0.012f
                        targetX = (deltaRoll * SpatialDepthGlProgram.GYRO_SENSITIVITY).coerceIn(-1f, 1f)
                        targetY = (deltaPitch * SpatialDepthGlProgram.GYRO_SENSITIVITY).coerceIn(-1f, 1f)
                    }

                    Sensor.TYPE_ACCELEROMETER -> {
                        val ax = event.values.getOrElse(0) { 0f }
                        val ay = event.values.getOrElse(1) { 0f }
                        targetX = (-ax / 9.81f * SpatialDepthGlProgram.GYRO_SENSITIVITY).coerceIn(-1f, 1f)
                        targetY = ((ay - 5.2f) / 9.81f * SpatialDepthGlProgram.GYRO_SENSITIVITY).coerceIn(-1f, 1f)
                    }

                    else -> return
                }
                val alpha = SpatialDepthGlProgram.SMOOTHING_ALPHA
                smoothedX += (targetX - smoothedX) * alpha
                smoothedY += (targetY - smoothedY) * alpha
                sensorTiltX = smoothedX
                sensorTiltY = smoothedY
            }

            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
        }

        if (sensorManager != null && activeSensor != null) {
            sensorManager.registerListener(listener, activeSensor, SensorManager.SENSOR_DELAY_GAME)
        }

        onDispose {
            sensorManager?.unregisterListener(listener)
        }
    }

    // Auto-breathing cycle (0.12f amplitude) matching SpatialLiveWallpaperService when phone rests still
    val breathingTransition = rememberInfiniteTransition(label = "spatial_detail_breathing")
    val breathingPhase by breathingTransition.animateFloat(
        initialValue = 0f,
        targetValue = (2.0 * PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 5400, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "spatial_detail_breathing_phase",
    )
    val breathingX = sin(breathingPhase) * SpatialDepthGlProgram.AUTO_BREATHING_AMPLITUDE
    val breathingY = cos(breathingPhase * 0.75f) * SpatialDepthGlProgram.AUTO_BREATHING_AMPLITUDE * 0.78f

    val combinedTiltX = (sensorTiltX + animatedDragX + breathingX).coerceIn(-1f, 1f)
    val combinedTiltY = (sensorTiltY + animatedDragY + breathingY).coerceIn(-1f, 1f)

    // OpenGL ES 2.0 renderer for ALL 3D Spatial items (real Depth Map UV displacement or crisp 3D pan)
    val glRenderer = remember(item.id) { SpatialDepthGlRenderer() }
    var glTexturesReady by remember(item.id) { mutableStateOf(false) }
    var glSurfaceViewRef by remember(item.id) { mutableStateOf<GLSurfaceView?>(null) }

    LaunchedEffect(item.id, item.fullUrl, item.depthMapUrl) {
        glTexturesReady = false
        val loadedPair = withContext(Dispatchers.IO) {
            coroutineScope {
                val colorDeferred = async {
                    loadSoftwareBitmap(context, item.fullUrl.ifBlank { item.thumbUrl })
                }
                val depthDeferred = async {
                    item.depthMapUrl?.takeIf { it.isNotBlank() }?.let { loadSoftwareBitmap(context, it) }
                }
                colorDeferred.await() to depthDeferred.await()
            }
        }
        val colorBmp = loadedPair.first
        val depthBmp = loadedPair.second
        if (colorBmp != null) {
            glRenderer.setBitmaps(colorBmp, depthBmp)
            glTexturesReady = true
        }
    }

    DisposableEffect(lifecycleOwner, glSurfaceViewRef) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> glSurfaceViewRef?.onResume()
                Lifecycle.Event.ON_PAUSE -> glSurfaceViewRef?.onPause()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            glSurfaceViewRef?.onPause()
        }
    }

    val dragGestureModifier = Modifier.pointerInput(item.id) {
        detectDragGestures(
            onDragStart = { isDragging = true },
            onDragEnd = {
                isDragging = false
                rawDragTiltX = 0f
                rawDragTiltY = 0f
            },
            onDragCancel = {
                isDragging = false
                rawDragTiltX = 0f
                rawDragTiltY = 0f
            },
            onDrag = { change, dragAmount ->
                change.consume()
                rawDragTiltX = (rawDragTiltX + dragAmount.x / 220f).coerceIn(-1f, 1f)
                rawDragTiltY = (rawDragTiltY + dragAmount.y / 220f).coerceIn(-1f, 1f)
            },
        )
    }

    val fullImageUrl = item.fullUrl.ifBlank { item.thumbUrl }
    val previewRequest = remember(fullImageUrl, context) {
        ImageRequest.Builder(context)
            .data(fullImageUrl)
            .size(1080, 1920)
            .precision(Precision.INEXACT)
            .scale(Scale.FILL)
            .memoryCachePolicy(CachePolicy.ENABLED)
            .diskCachePolicy(CachePolicy.ENABLED)
            .crossfade(false)
            .build()
    }

    val maxBgShiftPx = with(density) { 22.dp.toPx() }
    val maxClockShiftPx = with(density) { 12.dp.toPx() }
    val cameraDistPx = 14f * density.density

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(ObsidianVoid)
            .testTag("spatial_detail_screen"),
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // Flexible 3D Spatial Preview Area (weight(1f) keeps bottom controls visible on 16:9 screens)
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp)
                    .statusBarsPadding()
                    .clip(RoundedCornerShape(26.dp))
                    .background(ObsidianSurfaceElevated)
                    .border(1.dp, Color.White.copy(alpha = 0.16f), RoundedCornerShape(26.dp))
                    .then(dragGestureModifier)
                    .testTag("spatial_detail_preview_canvas"),
            ) {
                if (glTexturesReady) {
                    AndroidView(
                        factory = { ctx ->
                            GLSurfaceView(ctx).apply {
                                setEGLContextClientVersion(2)
                                setRenderer(glRenderer)
                                renderMode = GLSurfaceView.RENDERMODE_CONTINUOUSLY
                                glSurfaceViewRef = this
                            }
                        },
                        update = {
                            glRenderer.updateTilt(combinedTiltX, combinedTiltY)
                        },
                        modifier = Modifier
                            .fillMaxSize()
                            .testTag("spatial_detail_gl_view"),
                    )
                } else {
                    // Synchronized 3D perspective preview while OpenGL textures decode
                    AsyncImage(
                        model = previewRequest,
                        contentDescription = item.title,
                        contentScale = ContentScale.Crop,
                        filterQuality = FilterQuality.High,
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                scaleX = SpatialDepthGlProgram.DEFAULT_ZOOM
                                scaleY = SpatialDepthGlProgram.DEFAULT_ZOOM
                                rotationY = combinedTiltX * 10.5f
                                rotationX = -combinedTiltY * 8.0f
                                translationX = combinedTiltX * (maxBgShiftPx * 1.25f)
                                translationY = combinedTiltY * (maxBgShiftPx * 1.05f)
                                cameraDistance = cameraDistPx
                            },
                    )
                }

                // Subtle vignette so Lockscreen clock & top bar pop cleanly
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                0.0f to Color.Black.copy(alpha = 0.45f),
                                0.28f to Color.Transparent,
                                0.76f to Color.Transparent,
                                1.0f to Color.Black.copy(alpha = 0.56f),
                            ),
                        ),
                )

                // Top overlay controls: Back + "3D SPATIAL" pill
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .fillMaxWidth()
                        .padding(12.dp),
                ) {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier
                            .size(48.dp)
                            .clip(CircleShape)
                            .background(Color.Black.copy(alpha = 0.52f))
                            .border(1.dp, Color.White.copy(alpha = 0.2f), CircleShape)
                            .testTag("spatial_detail_back_button"),
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = stringResource(id = R.string.spatial_back_cd),
                            tint = InkWhite,
                        )
                    }

                    Surface(
                        shape = RoundedCornerShape(50),
                        color = Color.Black.copy(alpha = 0.54f),
                        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.22f)),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Layers,
                                contentDescription = null,
                                tint = CyberCyan,
                                modifier = Modifier.size(16.dp),
                            )
                            Text(
                                text = "3D SPATIAL",
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontWeight = FontWeight.ExtraBold,
                                    letterSpacing = 1.sp,
                                ),
                                color = InkWhite,
                            )
                        }
                    }
                }

                // Floating Lockscreen clock moving at differential depth speed
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(top = 74.dp)
                        .graphicsLayer {
                            translationX = -combinedTiltX * maxClockShiftPx
                            translationY = -combinedTiltY * (maxClockShiftPx * 0.75f)
                            rotationY = combinedTiltX * 3.5f
                            rotationX = -combinedTiltY * 2.5f
                            cameraDistance = cameraDistPx
                        },
                ) {
                    Text(
                        text = "Thursday, November 28",
                        style = MaterialTheme.typography.labelLarge.copy(
                            fontWeight = FontWeight.Medium,
                            letterSpacing = 0.4.sp,
                        ),
                        color = Color.White.copy(alpha = 0.92f),
                    )
                    Text(
                        text = "10:28",
                        style = MaterialTheme.typography.displayLarge.copy(
                            fontSize = 60.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = (-1.5).sp,
                        ),
                        color = Color.White.copy(alpha = 0.97f),
                    )
                }

                // Bottom lockscreen hint + shortcuts inside preview frame
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                ) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                            .background(Color.Black.copy(alpha = 0.44f))
                            .border(0.8.dp, Color.White.copy(alpha = 0.22f), CircleShape),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.FlashlightOn,
                            contentDescription = null,
                            tint = Color.White.copy(alpha = 0.9f),
                            modifier = Modifier.size(16.dp),
                        )
                    }

                    Surface(
                        shape = RoundedCornerShape(50),
                        color = Color.Black.copy(alpha = 0.48f),
                        border = BorderStroke(0.8.dp, Color.White.copy(alpha = 0.18f)),
                    ) {
                        Text(
                            text = stringResource(id = R.string.spatial_tilt_hint),
                            style = MaterialTheme.typography.labelSmall,
                            color = Color.White.copy(alpha = 0.88f),
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        )
                    }

                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                            .background(Color.Black.copy(alpha = 0.44f))
                            .border(0.8.dp, Color.White.copy(alpha = 0.22f), CircleShape),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.PhotoCamera,
                            contentDescription = null,
                            tint = Color.White.copy(alpha = 0.9f),
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }
            }

            // Bottom Action Bar (Apply 3D Wallpaper / Apply Static / Download with AD)
            Surface(
                color = ObsidianSurface,
                shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
                border = BorderStroke(1.dp, HairlineBorder),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .widthIn(max = 600.dp)
                        .align(Alignment.CenterHorizontally)
                        .navigationBarsPadding()
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = item.title,
                            style = MaterialTheme.typography.titleMedium,
                            color = InkWhite,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Surface(
                            shape = RoundedCornerShape(50),
                            color = if (item.hasDepthMap) {
                                CyberCyan.copy(alpha = 0.16f)
                            } else {
                                CrimsonBlade.copy(alpha = 0.16f)
                            },
                            border = BorderStroke(
                                width = 0.8.dp,
                                color = if (item.hasDepthMap) CyberCyan.copy(alpha = 0.5f) else CrimsonBlade.copy(alpha = 0.5f),
                            ),
                        ) {
                            Text(
                                text = if (item.hasDepthMap) "Depth Map GL" else "3D Gyro Motion",
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                color = if (item.hasDepthMap) CyberCyan else CrimsonBlade,
                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                            )
                        }
                    }

                    // Primary CTA: Apply 3D Wallpaper
                    Button(
                        onClick = { onApply3DWallpaper(item) },
                        enabled = !isProcessing,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = CrimsonBlade,
                            contentColor = InkWhite,
                            disabledContainerColor = CrimsonBlade.copy(alpha = 0.45f),
                            disabledContentColor = InkWhite.copy(alpha = 0.7f),
                        ),
                        shape = RoundedCornerShape(16.dp),
                        contentPadding = PaddingValues(vertical = 13.dp, horizontal = 16.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 52.dp)
                            .testTag("spatial_apply_3d_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Layers,
                            contentDescription = null,
                            modifier = Modifier.size(20.dp),
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = stringResource(id = R.string.spatial_apply_3d),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                        )
                    }

                    // Secondary Row: Apply Static + Download (Rewarded Ad)
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        OutlinedButton(
                            onClick = { onApplyStatic(item) },
                            enabled = !isProcessing,
                            border = BorderStroke(1.dp, HairlineBorder),
                            colors = ButtonDefaults.outlinedButtonColors(
                                containerColor = ObsidianSurfaceElevated,
                                contentColor = InkWhite,
                            ),
                            shape = RoundedCornerShape(14.dp),
                            contentPadding = PaddingValues(vertical = 12.dp, horizontal = 12.dp),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("spatial_apply_static_button"),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Image,
                                contentDescription = null,
                                tint = InkWhite,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = stringResource(id = R.string.spatial_apply_static),
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }

                        OutlinedButton(
                            onClick = { onDownloadWithAd(item) },
                            enabled = !isProcessing,
                            border = BorderStroke(1.dp, HairlineBorder),
                            colors = ButtonDefaults.outlinedButtonColors(
                                containerColor = ObsidianSurfaceElevated,
                                contentColor = InkWhite,
                            ),
                            shape = RoundedCornerShape(14.dp),
                            contentPadding = PaddingValues(vertical = 12.dp, horizontal = 12.dp),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("spatial_download_button"),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Download,
                                contentDescription = null,
                                tint = InkWhite,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = stringResource(id = R.string.spatial_download),
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = CrimsonBlade.copy(alpha = 0.22f),
                                border = BorderStroke(0.7.dp, CrimsonBlade.copy(alpha = 0.65f)),
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                                    modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.PlayCircleOutline,
                                        contentDescription = null,
                                        tint = CrimsonBlade,
                                        modifier = Modifier.size(11.dp),
                                    )
                                    Text(
                                        text = stringResource(id = R.string.setup_wallpaper_ad_badge),
                                        style = MaterialTheme.typography.labelSmall.copy(
                                            fontSize = 9.sp,
                                            fontWeight = FontWeight.ExtraBold,
                                        ),
                                        color = CrimsonBlade,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // Processing overlay while preparing OpenGL textures or downloading
        if (isProcessing) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.62f)),
            ) {
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = ObsidianSurfaceElevated,
                    border = BorderStroke(1.dp, HairlineBorder),
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier.padding(horizontal = 28.dp, vertical = 22.dp),
                    ) {
                        CircularProgressIndicator(color = CrimsonBlade, modifier = Modifier.size(34.dp))
                        Text(
                            text = processingLabel ?: "Preparing 3D Spatial Wallpaper…",
                            style = MaterialTheme.typography.bodyMedium,
                            color = InkWhite,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                }
            }
        }
    }
}

private suspend fun loadSoftwareBitmap(
    context: Context,
    url: String,
): Bitmap? {
    if (url.isBlank()) return null
    val request = ImageRequest.Builder(context)
        .data(url)
        .size(SpatialDepthGlProgram.MAX_UPLOAD_TEXTURE_EDGE, SpatialDepthGlProgram.MAX_UPLOAD_TEXTURE_EDGE)
        .precision(Precision.INEXACT)
        .scale(Scale.FIT)
        .allowHardware(false)
        .bitmapConfig(Bitmap.Config.ARGB_8888)
        .memoryCachePolicy(CachePolicy.ENABLED)
        .diskCachePolicy(CachePolicy.ENABLED)
        .build()
    val result = runCatching { context.imageLoader.execute(request) }.getOrNull()
    val drawable = (result as? SuccessResult)?.drawable ?: return null
    val bitmap = (drawable as? BitmapDrawable)?.bitmap ?: return null
    return if (bitmap.config == Bitmap.Config.ARGB_8888) {
        bitmap
    } else {
        runCatching { bitmap.copy(Bitmap.Config.ARGB_8888, false) }.getOrNull() ?: bitmap
    }
}
