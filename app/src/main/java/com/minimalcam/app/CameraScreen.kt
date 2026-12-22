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
import androidx.camera.viewfinder.core.ImplementationMode
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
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
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.concurrent.futures.await
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner

enum class CameraAspectRatio(
    val label: String,
    val portraitRational: Rational,
    val previewRatio: Float, // ancho / alto con el teléfono en vertical
    val sensorStrategy: AspectRatioStrategy
) {
    // 4:3 clásico en vertical (3 ancho x 4 alto)
    RATIO_4_3("4:3", Rational(3, 4), 3f / 4f, AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY),
    // 16:9 panorámico horizontal sin girar el teléfono (16 ancho x 9 alto)
    RATIO_16_9("16:9", Rational(16, 9), 16f / 9f, AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY),
    // 1:1 cuadrado
    RATIO_1_1("1:1", Rational(1, 1), 1f, AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY);

    fun next(): CameraAspectRatio = entries[(ordinal + 1) % entries.size]
}

@OptIn(ExperimentalCamera2Interop::class, ExperimentalMaterial3ExpressiveApi::class)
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
    val motionScheme = MaterialTheme.motionScheme

    LaunchedEffect(aspectRatio, lifecycleOwner) {
        val provider = ProcessCameraProvider.awaitInstance(context)
        val baseSelector = CameraSelector.DEFAULT_BACK_CAMERA

        // HDR condicional vía CameraX Extensions (AUTO) si el dispositivo lo expone
        val cameraSelector = runCatching {
            val extensionsManager = ExtensionsManager.getInstanceAsync(context, provider).await()
            if (extensionsManager.isExtensionAvailable(baseSelector, ExtensionMode.AUTO)) {
                extensionsManager.getExtensionEnabledCameraSelector(baseSelector, ExtensionMode.AUTO)
            } else {
                baseSelector
            }
        }.getOrDefault(baseSelector)

        // Comprueba soporte de NOISE_REDUCTION_MODE_OFF en Camera2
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

    // Layout en Column: garantiza que el viewfinder NUNCA se superponga a los controles
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.surfaceContainerLowest)
            .systemBarsPadding(),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        // 1. Botón superior de relación de aspecto (estilo píldora Material 3 Expressive)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 12.dp, bottom = 12.dp),
            contentAlignment = Alignment.Center
        ) {
            Surface(
                onClick = { aspectRatio = aspectRatio.next() },
                shape = CircleShape,
                color = MaterialTheme.colorScheme.secondaryContainer,
                contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                tonalElevation = 2.dp
            ) {
                Text(
                    text = aspectRatio.label,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = 22.dp, vertical = 10.dp)
                )
            }
        }

        // 2. Viewfinder enmarcado con márgenes y esquinas redondeadas (28.dp - ExtraLarge M3E)
        BoxWithConstraints(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 8.dp),
            contentAlignment = Alignment.Center
        ) {
            val ratio = aspectRatio.previewRatio
            val containerRatio = if (maxHeight.value > 0f) maxWidth / maxHeight else ratio
            val targetWidth = if (containerRatio > ratio) maxHeight * ratio else maxWidth
            val targetHeight = if (containerRatio > ratio) maxHeight else maxWidth / ratio

            val animatedWidth by animateDpAsState(
                targetValue = targetWidth,
                animationSpec = motionScheme.defaultSpatialSpec(),
                label = "viewfinderWidth"
            )
            val animatedHeight by animateDpAsState(
                targetValue = targetHeight,
                animationSpec = motionScheme.defaultSpatialSpec(),
                label = "viewfinderHeight"
            )

            val viewfinderShape = RoundedCornerShape(28.dp)

            Surface(
                modifier = Modifier
                    .width(animatedWidth)
                    .height(animatedHeight),
                shape = viewfinderShape,
                color = Color.Black,
                border = BorderStroke(
                    width = 1.dp,
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)
                )
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .clip(viewfinderShape)
                ) {
                    surfaceRequest?.let { request ->
                        CameraXViewfinder(
                            surfaceRequest = request,
                            implementationMode = ImplementationMode.EMBEDDED,
                            contentScale = ContentScale.Crop,
                            alignment = Alignment.Center,
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                }
            }
        }

        // 3. Controles inferiores dedicados: grupo de zoom (1x, 2x, 5x) + obturador expresivo
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 12.dp, bottom = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(20.dp)
        ) {
            // Grupo conectado de zoom con tematización Material You y morph de forma
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                tonalElevation = 2.dp
            ) {
                Row(
                    modifier = Modifier.padding(4.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    zoomLevels.forEach { level ->
                        val isSelected = selectedZoom == level
                        val bgColor by animateColorAsState(
                            targetValue = if (isSelected) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                Color.Transparent
                            },
                            animationSpec = motionScheme.fastEffectsSpec(),
                            label = "zoomBg"
                        )
                        val contentColor by animateColorAsState(
                            targetValue = if (isSelected) {
                                MaterialTheme.colorScheme.onPrimary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            animationSpec = motionScheme.fastEffectsSpec(),
                            label = "zoomText"
                        )
                        val cornerRadius by animateDpAsState(
                            targetValue = if (isSelected) 22.dp else 14.dp,
                            animationSpec = motionScheme.fastSpatialSpec(),
                            label = "zoomCorner"
                        )

                        Box(
                            modifier = Modifier
                                .size(width = 52.dp, height = 40.dp)
                                .clip(RoundedCornerShape(cornerRadius))
                                .background(bgColor)
                                .clickable { selectedZoom = level },
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "${level.toInt()}x",
                                color = contentColor,
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            }

            // Obturador expresivo con respuesta elástica al capturar
            val shutterScale by animateFloatAsState(
                targetValue = if (isCapturing) 0.90f else 1f,
                animationSpec = motionScheme.fastSpatialSpec(),
                label = "shutterScale"
            )
            val shutterInnerRadius by animateDpAsState(
                targetValue = if (isCapturing) 18.dp else 32.dp,
                animationSpec = motionScheme.fastSpatialSpec(),
                label = "shutterCorner"
            )

            Box(
                modifier = Modifier
                    .size(80.dp)
                    .scale(shutterScale)
                    .clip(CircleShape)
                    .border(
                        width = 4.dp,
                        color = MaterialTheme.colorScheme.primary,
                        shape = CircleShape
                    )
                    .padding(7.dp)
                    .clip(RoundedCornerShape(shutterInnerRadius))
                    .background(
                        if (isCapturing) {
                            MaterialTheme.colorScheme.primaryContainer
                        } else {
                            MaterialTheme.colorScheme.primary
                        }
                    )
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
