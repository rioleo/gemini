package com.geminicharm.ui.vision

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.util.Size
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import com.geminicharm.model.FaceGazeState
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetector
import com.google.mlkit.vision.face.FaceDetectorOptions
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 100% on-device, privacy-first front-camera face position tracker using bundled ML Kit.
 *
 * Emits normalized screen-space face coordinates (x in [-1, +1] left..right, y in [-1, +1] top..bottom)
 * at ~8 FPS so Luna's star cluster smoothly glides and turns toward where you are relative to the device.
 * Never saves or transmits frames, and cleanly unbinds only its own ImageAnalysis use case when
 * live vision, camera mini-apps, or on-demand photo/video capture need the camera.
 */
class LunaFaceGazeTracker(private val context: Context) {

    private val _faceGaze = MutableStateFlow(FaceGazeState())
    val faceGaze: StateFlow<FaceGazeState> = _faceGaze.asStateFlow()

    private val mainHandler = Handler(Looper.getMainLooper())
    private val analyzerExecutor: ExecutorService = Executors.newSingleThreadExecutor()
    private val isProcessingFrame = AtomicBoolean(false)

    @Volatile
    private var isStarted = false
    @Volatile
    private var lastProcessedMs = 0L

    private var cameraProvider: ProcessCameraProvider? = null
    private var analysisUseCase: ImageAnalysis? = null

    private val detector: FaceDetector by lazy {
        val options = FaceDetectorOptions.Builder()
            .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_FAST)
            .setContourMode(FaceDetectorOptions.CONTOUR_MODE_NONE)
            .setLandmarkMode(FaceDetectorOptions.LANDMARK_MODE_NONE)
            .setClassificationMode(FaceDetectorOptions.CLASSIFICATION_MODE_NONE)
            .setMinFaceSize(0.12f)
            .build()
        FaceDetection.getClient(options)
    }

    fun hasCameraPermission(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED

    fun start(lifecycleOwner: LifecycleOwner) {
        if (!hasCameraPermission()) return
        mainHandler.post {
            if (isStarted) return@post
            isStarted = true
            val future = ProcessCameraProvider.getInstance(context)
            future.addListener({
                if (!isStarted) return@addListener
                val provider = runCatching { future.get() }.getOrNull() ?: run {
                    isStarted = false
                    return@addListener
                }
                cameraProvider = provider

                val resolutionSelector = ResolutionSelector.Builder()
                    .setResolutionStrategy(
                        ResolutionStrategy(
                            Size(320, 240),
                            ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER
                        )
                    )
                    .build()

                val analysis = ImageAnalysis.Builder()
                    .setResolutionSelector(resolutionSelector)
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .build()

                analysis.setAnalyzer(analyzerExecutor) { imageProxy ->
                    processFrame(imageProxy)
                }

                runCatching {
                    analysisUseCase?.let { prev -> runCatching { provider.unbind(prev) } }
                    analysisUseCase = analysis
                    provider.bindToLifecycle(
                        lifecycleOwner,
                        CameraSelector.DEFAULT_FRONT_CAMERA,
                        analysis
                    )
                }.onFailure { err ->
                    Log.w(TAG, "Front-camera face tracking bind failed: ${err.message}")
                    analysisUseCase = null
                    isStarted = false
                }
            }, ContextCompat.getMainExecutor(context))
        }
    }

    fun stop(resetToCenter: Boolean = false) {
        isStarted = false
        val unbindBlock = {
            val provider = cameraProvider
            val useCase = analysisUseCase
            analysisUseCase = null
            if (provider != null && useCase != null) {
                runCatching { provider.unbind(useCase) }
            }
        }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            unbindBlock()
        } else {
            mainHandler.post(unbindBlock)
        }
        if (resetToCenter) {
            _faceGaze.value = FaceGazeState()
        } else {
            _faceGaze.value = _faceGaze.value.copy(detected = false)
        }
    }

    fun release() {
        stop(resetToCenter = true)
        runCatching { detector.close() }
        runCatching { analyzerExecutor.shutdown() }
    }

    @SuppressLint("UnsafeOptInUsageError")
    private fun processFrame(imageProxy: androidx.camera.core.ImageProxy) {
        val now = System.currentTimeMillis()
        if (!isStarted || now - lastProcessedMs < MIN_INTERVAL_MS || !isProcessingFrame.compareAndSet(false, true)) {
            imageProxy.close()
            return
        }
        val mediaImage = imageProxy.image
        if (mediaImage == null) {
            isProcessingFrame.set(false)
            imageProxy.close()
            return
        }

        lastProcessedMs = now
        val rot = imageProxy.imageInfo.rotationDegrees
        val uprightWidth = if (rot == 90 || rot == 270) imageProxy.height else imageProxy.width
        val uprightHeight = if (rot == 90 || rot == 270) imageProxy.width else imageProxy.height
        val inputImage = InputImage.fromMediaImage(mediaImage, rot)

        detector.process(inputImage)
            .addOnSuccessListener { faces ->
                val primary = faces.maxByOrNull { it.boundingBox.width() * it.boundingBox.height() }
                if (primary != null && uprightWidth > 0 && uprightHeight > 0) {
                    val box = primary.boundingBox
                    // Front camera is horizontally mirrored relative to the screen the user is looking at:
                    // moving face to the user's LEFT moves it toward higher raw X -> mirror so screenX < 0.
                    val rawNormX = (box.exactCenterX() / uprightWidth.toFloat()) * 2f - 1f
                    val screenX = (-rawNormX).coerceIn(-1f, 1f)
                    val screenY = ((box.exactCenterY() / uprightHeight.toFloat()) * 2f - 1f).coerceIn(-1f, 1f)
                    val relScale = (box.width().toFloat() / uprightWidth.toFloat()).coerceIn(0f, 1f)
                    _faceGaze.value = FaceGazeState(
                        x = screenX,
                        y = screenY,
                        scale = relScale,
                        detected = true,
                        lastSeenMs = System.currentTimeMillis()
                    )
                } else {
                    val cur = _faceGaze.value
                    if (cur.detected) {
                        _faceGaze.value = cur.copy(detected = false)
                    }
                }
            }
            .addOnFailureListener { err ->
                Log.v(TAG, "Face detection frame skipped: ${err.message}")
            }
            .addOnCompleteListener {
                isProcessingFrame.set(false)
                imageProxy.close()
            }
    }

    companion object {
        private const val TAG = "LunaFaceGazeTracker"
        private const val MIN_INTERVAL_MS = 120L // ~8 FPS: responsive yet ultra-low battery impact
    }
}
