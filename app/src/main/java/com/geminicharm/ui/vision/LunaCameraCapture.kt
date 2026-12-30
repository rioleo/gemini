package com.geminicharm.ui.vision

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Matrix
import android.util.Log
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.video.FileOutputOptions
import androidx.camera.video.Quality
import androidx.camera.video.QualitySelector
import androidx.camera.video.Recorder
import androidx.camera.video.VideoCapture
import androidx.camera.video.VideoRecordEvent
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.Executors

/**
 * On-demand CameraX helper allowing Luna to snap a crisp JPEG photo or record a short
 * H.264/AAC MP4 video clip (e.g. 5 seconds) to attach directly to Antigravity delegations
 * even when the live CameraVisionOverlay isn't currently open.
 */
object LunaCameraCapture {

    private const val TAG = "LunaCameraCapture"

    fun hasCameraPermission(context: Context): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED

    fun hasAudioPermission(context: Context): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED

    suspend fun captureSinglePhotoJpeg(
        context: Context,
        lifecycleOwner: LifecycleOwner,
        useFrontCamera: Boolean = false
    ): ByteArray? {
        if (!hasCameraPermission(context)) return null
        val result = CompletableDeferred<ByteArray?>()
        val executor = Executors.newSingleThreadExecutor()

        try {
            withContext(Dispatchers.Main) {
                val providerFuture = ProcessCameraProvider.getInstance(context)
                providerFuture.addListener({
                    val provider = runCatching { providerFuture.get() }.getOrNull()
                    if (provider == null) {
                        result.complete(null)
                        return@addListener
                    }
                    val imageCapture = ImageCapture.Builder()
                        .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
                        .build()
                    val selector = if (useFrontCamera) {
                        CameraSelector.DEFAULT_FRONT_CAMERA
                    } else {
                        CameraSelector.DEFAULT_BACK_CAMERA
                    }
                    runCatching {
                        provider.unbindAll()
                        provider.bindToLifecycle(lifecycleOwner, selector, imageCapture)
                        imageCapture.takePicture(
                            executor,
                            object : ImageCapture.OnImageCapturedCallback() {
                                override fun onCaptureSuccess(image: ImageProxy) {
                                    val bytes = try {
                                        image.toCompressedJpeg(maxDim = 1024, quality = 80)
                                    } finally {
                                        image.close()
                                    }
                                    ContextCompat.getMainExecutor(context).execute {
                                        runCatching { provider.unbindAll() }
                                    }
                                    result.complete(bytes)
                                }

                                override fun onError(exception: ImageCaptureException) {
                                    Log.w(TAG, "Photo capture failed: ${exception.message}")
                                    ContextCompat.getMainExecutor(context).execute {
                                        runCatching { provider.unbindAll() }
                                    }
                                    result.complete(null)
                                }
                            }
                        )
                    }.onFailure { err ->
                        Log.w(TAG, "Could not bind ImageCapture: ${err.message}")
                        runCatching { provider.unbindAll() }
                        result.complete(null)
                    }
                }, ContextCompat.getMainExecutor(context))
            }

            return withTimeoutOrNull(8000L) { result.await() }
        } finally {
            executor.shutdown()
        }
    }

    @SuppressLint("MissingPermission")
    suspend fun recordShortVideoMp4(
        context: Context,
        lifecycleOwner: LifecycleOwner,
        durationMs: Long = 5_000L,
        useFrontCamera: Boolean = false
    ): ByteArray? {
        if (!hasCameraPermission(context)) return null
        val clampedDuration = durationMs.coerceIn(2_000L, 12_000L)
        val outFile = File(context.cacheDir, "luna_clip_${System.currentTimeMillis()}.mp4")
        val finalized = CompletableDeferred<Boolean>()
        var activeRecording: androidx.camera.video.Recording? = null
        var providerRef: ProcessCameraProvider? = null

        try {
            val started = CompletableDeferred<Boolean>()
            withContext(Dispatchers.Main) {
                val providerFuture = ProcessCameraProvider.getInstance(context)
                providerFuture.addListener({
                    val provider = runCatching { providerFuture.get() }.getOrNull()
                    if (provider == null) {
                        started.complete(false)
                        finalized.complete(false)
                        return@addListener
                    }
                    providerRef = provider
                    val recorder = Recorder.Builder()
                        .setQualitySelector(QualitySelector.from(Quality.SD))
                        .build()
                    val videoCapture = VideoCapture.withOutput(recorder)
                    val selector = if (useFrontCamera) {
                        CameraSelector.DEFAULT_FRONT_CAMERA
                    } else {
                        CameraSelector.DEFAULT_BACK_CAMERA
                    }

                    runCatching {
                        provider.unbindAll()
                        provider.bindToLifecycle(lifecycleOwner, selector, videoCapture)
                        val outputOptions = FileOutputOptions.Builder(outFile).build()
                        var pending = recorder.prepareRecording(context, outputOptions)
                        if (hasAudioPermission(context)) {
                            pending = pending.withAudioEnabled()
                        }
                        activeRecording = pending.start(ContextCompat.getMainExecutor(context)) { event ->
                            when (event) {
                                is VideoRecordEvent.Start -> started.complete(true)
                                is VideoRecordEvent.Finalize -> {
                                    finalized.complete(!event.hasError())
                                }
                            }
                        }
                    }.onFailure { err ->
                        Log.w(TAG, "Video capture bind failed: ${err.message}")
                        runCatching { provider.unbindAll() }
                        started.complete(false)
                        finalized.complete(false)
                    }
                }, ContextCompat.getMainExecutor(context))
            }

            val didStart = withTimeoutOrNull(5000L) { started.await() } ?: false
            if (!didStart) return null

            delay(clampedDuration)
            withContext(Dispatchers.Main) {
                runCatching { activeRecording?.stop() }
            }

            val ok = withTimeoutOrNull(6000L) { finalized.await() } ?: false
            withContext(Dispatchers.Main) {
                runCatching { providerRef?.unbindAll() }
            }

            if (ok && outFile.exists() && outFile.length() > 1024L) {
                return withContext(Dispatchers.IO) { outFile.readBytes() }
            }
            return null
        } finally {
            runCatching { outFile.delete() }
        }
    }

    private fun ImageProxy.toCompressedJpeg(maxDim: Int, quality: Int): ByteArray? {
        return runCatching {
            val decoded = toBitmap()
            val scale = minOf(maxDim.toFloat() / decoded.width, maxDim.toFloat() / decoded.height, 1f)
            val matrix = Matrix().apply {
                postScale(scale, scale)
                postRotate(imageInfo.rotationDegrees.toFloat())
            }
            val transformed = Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, matrix, true)
            if (transformed !== decoded) decoded.recycle()
            val out = ByteArrayOutputStream()
            transformed.compress(Bitmap.CompressFormat.JPEG, quality, out)
            transformed.recycle()
            out.toByteArray()
        }.getOrNull()
    }
}
