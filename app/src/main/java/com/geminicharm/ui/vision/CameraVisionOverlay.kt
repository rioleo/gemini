package com.geminicharm.ui.vision

import android.graphics.Bitmap
import android.graphics.Matrix
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Cameraswitch
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import java.io.ByteArrayOutputStream
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong

/**
 * "Show, Don't Tell" live CameraX viewfinder.
 * Binds CameraX once per camera-facing change (never on recomposition)
 * and streams stride-safe ~1 FPS JPEG frames directly into Gemini Live.
 */
@Composable
fun CameraVisionOverlay(
    useFrontCamera: Boolean,
    isStreamingLive: Boolean,
    accentColor: Color,
    onFrameCaptured: (ByteArray) -> Unit,
    onSwitchCamera: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val analysisExecutor = remember { Executors.newSingleThreadExecutor() }
    val lastFrameSentMs = remember { AtomicLong(0L) }
    val latestOnFrame by rememberUpdatedState(onFrameCaptured)
    val latestStreaming by rememberUpdatedState(isStreamingLive)

    var previewViewRef by remember { mutableStateOf<PreviewView?>(null) }
    var cameraProviderRef by remember { mutableStateOf<ProcessCameraProvider?>(null) }

    // Bind CameraX ONLY when previewView is attached or front/rear camera changes
    LaunchedEffect(previewViewRef, useFrontCamera, lifecycleOwner) {
        val pv = previewViewRef ?: return@LaunchedEffect
        val providerFuture = ProcessCameraProvider.getInstance(context)
        providerFuture.addListener({
            val provider = runCatching { providerFuture.get() }.getOrNull() ?: return@addListener
            cameraProviderRef = provider

            val preview = Preview.Builder().build().also {
                it.surfaceProvider = pv.surfaceProvider
            }

            val analysis = ImageAnalysis.Builder()
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .build()
                .also { imageAnalysis ->
                    imageAnalysis.setAnalyzer(analysisExecutor) { proxy ->
                        try {
                            if (latestStreaming) {
                                val now = System.currentTimeMillis()
                                if (now - lastFrameSentMs.get() >= 1000L) {
                                    lastFrameSentMs.set(now)
                                    proxy.toScaledJpegBytes(maxDim = 512, quality = 68)?.let { jpeg ->
                                        latestOnFrame(jpeg)
                                    }
                                }
                            }
                        } finally {
                            proxy.close()
                        }
                    }
                }

            val selector = if (useFrontCamera) {
                CameraSelector.DEFAULT_FRONT_CAMERA
            } else {
                CameraSelector.DEFAULT_BACK_CAMERA
            }

            runCatching {
                provider.unbindAll()
                provider.bindToLifecycle(lifecycleOwner, selector, preview, analysis)
            }
        }, ContextCompat.getMainExecutor(context))
    }

    // Release camera hardware cleanly when overlay closes
    DisposableEffect(Unit) {
        onDispose {
            runCatching { cameraProviderRef?.unbindAll() }
            analysisExecutor.shutdown()
        }
    }

    Box(
        modifier = modifier
            .clip(RoundedCornerShape(28.dp))
            .background(Color(0xFF0A0C12))
            .border(1.5.dp, accentColor.copy(alpha = 0.7f), RoundedCornerShape(28.dp))
    ) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { ctx ->
                PreviewView(ctx).apply {
                    implementationMode = PreviewView.ImplementationMode.COMPATIBLE
                    scaleType = PreviewView.ScaleType.FILL_CENTER
                    previewViewRef = this
                }
            }
        )

        // Top-right camera controls (flip + close)
        Row(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(8.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            IconButton(
                onClick = onSwitchCamera,
                modifier = Modifier
                    .size(32.dp)
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.65f))
            ) {
                Icon(
                    imageVector = Icons.Rounded.Cameraswitch,
                    contentDescription = "Flip camera",
                    tint = Color.White,
                    modifier = Modifier.size(17.dp)
                )
            }
            IconButton(
                onClick = onClose,
                modifier = Modifier
                    .size(32.dp)
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.65f))
            ) {
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = "Close camera",
                    tint = Color.White,
                    modifier = Modifier.size(17.dp)
                )
            }
        }

        // Bottom-left status pill (zero overlap with top buttons)
        Row(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(10.dp)
                .clip(CircleShape)
                .background(Color.Black.copy(alpha = 0.72f))
                .padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Icon(
                imageVector = Icons.Rounded.Visibility,
                contentDescription = null,
                tint = if (isStreamingLive) Color(0xFF3BF0C5) else accentColor,
                modifier = Modifier.size(13.dp)
            )
            Text(
                text = if (isStreamingLive) "LIVE VISION" else "VISION READY",
                color = Color.White,
                fontSize = 10.sp,
                style = MaterialTheme.typography.labelSmall
            )
        }
    }
}

private fun ImageProxy.toScaledJpegBytes(maxDim: Int, quality: Int): ByteArray? {
    return runCatching {
        // CameraX 1.4 native toBitmap() handles hardware row/pixel strides accurately on Samsung devices
        val decoded = toBitmap()
        val scale = minOf(maxDim.toFloat() / decoded.width, maxDim.toFloat() / decoded.height, 1f)
        val matrix = Matrix().apply {
            postScale(scale, scale)
            postRotate(imageInfo.rotationDegrees.toFloat())
        }
        val transformed = Bitmap.createBitmap(
            decoded, 0, 0, decoded.width, decoded.height, matrix, true
        )
        if (transformed !== decoded) decoded.recycle()

        val out = ByteArrayOutputStream()
        transformed.compress(Bitmap.CompressFormat.JPEG, quality, out)
        transformed.recycle()
        out.toByteArray()
    }.getOrNull()
}
