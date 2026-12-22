package com.minimalcam.app

import android.content.ContentValues
import android.content.Context
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureRequest
import android.provider.MediaStore
import android.util.Rational
import android.view.Surface
import android.widget.Toast
import androidx.annotation.OptIn
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.camera2.interop.Camera2Interop
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.compose.CameraXViewfinder
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.core.SurfaceRequest
import androidx.camera.core.UseCaseGroup
import androidx.camera.core.ViewPort
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.extensions.ExtensionMode
import androidx.camera.extensions.ExtensionsManager
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.lifecycle.awaitInstance
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.concurrent.futures.await
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner

enum class CameraAspectRatio(
    val label: String,
    val portraitRational: Rational,
    val previewRatio: Float,
    val sensorStrategy: AspectRatioStrategy
) {
    RATIO_4_3("4:3", Rational(3, 4), 3f / 4f, AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY),
    RATIO_16_9("16:9", Rational(9, 16), 9f / 16f, AspectRatioStrategy.RATIO_16_9_FALLBACK_AUTO_STRATEGY),
    RATIO_1_1("1:1", Rational(1, 1), 1f, AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY);

    fun next(): CameraAspectRatio = entries[(ordinal + 1) % entries.size]
}

@OptIn(ExperimentalCamera2Interop::class)
@Composable
fun CameraScreen() {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    var aspectRatio by remember { mutableStateOf(CameraAspectRatio.RATIO_4_3) }
    var selectedZoom by remember { mutableFloatStateOf(1f) }
    var surfaceRequest by remember { mutableStateOf<SurfaceRequest?>(null) }
    var camera by remember { mutableStateOf<Camera?>(null) }
    var imageCapture by remember { mutableStateOf<ImageCapture?>(null) }
    var isCapturing by remember { mutableStateOf(false) }

    val zoomLevels = listOf(1f, 2f, 5f)

    LaunchedEffect(aspectRatio, lifecycleOwner) {
        val provider = ProcessCameraProvider.awaitInstance(context)
        val baseSelector = CameraSelector.DEFAULT_BACK_CAMERA

        // Si el dispositivo expone ExtensionMode.AUTO (HDR automático según la escena),
        // se utiliza; de lo contrario se usa la cámara trasera estándar.
        val cameraSelector = runCatching {
            val extensionsManager = ExtensionsManager.getInstanceAsync(context, provider).await()
            if (extensionsManager.isExtensionAvailable(baseSelector, ExtensionMode.AUTO)) {
                extensionsManager.getExtensionEnabledCameraSelector(baseSelector, ExtensionMode.AUTO)
            } else {
                baseSelector
            }
        }.getOrDefault(baseSelector)

        // Comprueba si el sensor soporta desactivar la reducción de ruido por Camera2
        val supportsNoiseReductionOff = runCatching {
            val backCameraInfo = provider.getCameraInfo(baseSelector)
            val availableModes = Camera2CameraInfo.from(backCameraInfo)
                .getCameraCharacteristic(
                    CameraCharacteristics.NOISE_REDUCTION_AVAILABLE_NOISE_REDUCTION_MODES
                )
            availableModes?.contains(CameraMetadata.NOISE_REDUCTION_MODE_OFF) == true
        }.getOrDefault(false)

        val resolutionSelector = ResolutionSelector.Builder()
            .setAspectRatioStrategy(aspectRatio.sensorStrategy)
            .build()

        val preview = Preview.Builder()
            .setResolutionSelector(resolutionSelector)
            .setTargetRotation(Surface.ROTATION_0)
            .build()
            .apply {
                setSurfaceProvider { request -> surfaceRequest = request }
            }

        val imageCaptureBuilder = ImageCapture.Builder()
            .setResolutionSelector(resolutionSelector)
            .setTargetRotation(Surface.ROTATION_0)
            .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)

        if (supportsNoiseReductionOff) {
            Camera2Interop.Extender(imageCaptureBuilder).setCaptureRequestOption(
                CaptureRequest.NOISE_REDUCTION_MODE,
                CameraMetadata.NOISE_REDUCTION_MODE_OFF
            )
        }

        val capture = imageCaptureBuilder.build()

        val viewPort = ViewPort.Builder(aspectRatio.portraitRational, Surface.ROTATION_0)
            .setScaleType(ViewPort.FILL_CENTER)
            .build()

        val useCaseGroup = UseCaseGroup.Builder()
            .addUseCase(preview)
            .addUseCase(capture)
            .setViewPort(viewPort)
            .build()

        provider.unbindAll()
        val boundCamera = provider.bindToLifecycle(
            lifecycleOwner,
            cameraSelector,
            useCaseGroup
        )

        camera = boundCamera
        imageCapture = capture

        val zoomState = boundCamera.cameraInfo.zoomState.value
        val clampedZoom = selectedZoom.coerceIn(
            zoomState?.minZoomRatio ?: 1f,
            zoomState?.maxZoomRatio ?: 5f
        )
        boundCamera.cameraControl.setZoomRatio(clampedZoom)
    }

    LaunchedEffect(selectedZoom, camera) {
        val activeCamera = camera ?: return@LaunchedEffect
        val zoomState = activeCamera.cameraInfo.zoomState.value
        val clampedZoom = selectedZoom.coerceIn(
            zoomState?.minZoomRatio ?: 1f,
            zoomState?.maxZoomRatio ?: 5f
        )
        activeCamera.cameraControl.setZoomRatio(clampedZoom)
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .systemBarsPadding()
    ) {
        // Viewfinder centrado respetando la proporción elegida en vertical
        Box(
            modifier = Modifier
                .align(Alignment.Center)
                .fillMaxWidth()
                .aspectRatio(aspectRatio.previewRatio)
                .clip(RoundedCornerShape(4.dp))
        ) {
            surfaceRequest?.let { request ->
                CameraXViewfinder(
                    surfaceRequest = request,
                    contentScale = ContentScale.Crop,
                    alignment = Alignment.Center,
                    modifier = Modifier.fillMaxSize()
                )
            }
        }

        // Botón superior para alternar relación de aspecto (4:3 -> 16:9 -> 1:1)
        Box(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = 16.dp)
                .clip(RoundedCornerShape(20.dp))
                .background(Color.Black.copy(alpha = 0.55f))
                .clickable { aspectRatio = aspectRatio.next() }
                .padding(horizontal = 18.dp, vertical = 8.dp)
        ) {
            Text(
                text = aspectRatio.label,
                color = Color.White,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold
            )
        }

        // Controles inferiores: zoom (1x, 2x, 5x) y obturador
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(20.dp)
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                zoomLevels.forEach { level ->
                    val isSelected = selectedZoom == level
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clip(CircleShape)
                            .background(
                                if (isSelected) Color.White else Color.Black.copy(alpha = 0.55f)
                            )
                            .clickable { selectedZoom = level },
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "${level.toInt()}x",
                            color = if (isSelected) Color.Black else Color.White,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }

            // Obturador
            Box(
                modifier = Modifier
                    .size(76.dp)
                    .clip(CircleShape)
                    .border(4.dp, Color.White, CircleShape)
                    .padding(6.dp)
                    .clip(CircleShape)
                    .background(if (isCapturing) Color.LightGray else Color.White)
                    .clickable(enabled = !isCapturing) {
                        val captureUseCase = imageCapture ?: return@clickable
                        isCapturing = true
                        takePhoto(
                            context = context,
                            imageCapture = captureUseCase,
                            onDone = { isCapturing = false }
                        )
                    }
            )
        }
    }
}

private fun takePhoto(
    context: Context,
    imageCapture: ImageCapture,
    onDone: () -> Unit
) {
    val contentValues = ContentValues().apply {
        put(MediaStore.MediaColumns.DISPLAY_NAME, "IMG_${System.currentTimeMillis()}")
        put(MediaStore.MediaColumns.MIME_TYPE, "image/jpeg")
        put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/MinimalCam")
    }

    val outputOptions = ImageCapture.OutputFileOptions.Builder(
        context.contentResolver,
        MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
        contentValues
    ).build()

    imageCapture.takePicture(
        outputOptions,
        ContextCompat.getMainExecutor(context),
        object : ImageCapture.OnImageSavedCallback {
            override fun onImageSaved(results: ImageCapture.OutputFileResults) {
                onDone()
                Toast.makeText(context, "Foto guardada", Toast.LENGTH_SHORT).show()
            }

            override fun onError(exception: ImageCaptureException) {
                onDone()
                Toast.makeText(context, "Error: ${exception.message}", Toast.LENGTH_SHORT).show()
            }
        }
    )
}
