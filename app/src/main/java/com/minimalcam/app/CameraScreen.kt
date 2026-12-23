package com.minimalcam.app

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureRequest
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.util.Rational
import android.util.Size
import android.view.Surface
import android.widget.Toast
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.camera2.interop.Camera2Interop
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.compose.CameraXViewfinder
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.core.SurfaceOrientedMeteringPointFactory
import androidx.camera.core.SurfaceRequest
import androidx.camera.core.UseCaseGroup
import androidx.camera.core.ViewPort
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.extensions.ExtensionMode
import androidx.camera.extensions.ExtensionsManager
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.lifecycle.awaitInstance
import androidx.camera.viewfinder.compose.MutableCoordinateTransformer
import androidx.camera.viewfinder.core.ImplementationMode
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.concurrent.futures.await
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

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

@androidx.annotation.OptIn(ExperimentalCamera2Interop::class)
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun CameraScreen() {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    val prefs = remember {
        context.getSharedPreferences("minimalcam_prefs", Context.MODE_PRIVATE)
    }
    var aspectRatio by remember {
        val savedName = prefs.getString("last_aspect_ratio", null)
        val initial = CameraAspectRatio.entries.firstOrNull { it.name == savedName }
            ?: CameraAspectRatio.RATIO_4_3
        mutableStateOf(initial)
    }
    var selectedZoom by remember { mutableFloatStateOf(1f) }
    var isFrontCamera by remember { mutableStateOf(false) }
    var surfaceRequest by remember { mutableStateOf<SurfaceRequest?>(null) }
    var camera by remember { mutableStateOf<Camera?>(null) }
    var imageCapture by remember { mutableStateOf<ImageCapture?>(null) }
    var isCapturing by remember { mutableStateOf(false) }

    // Estado de toque para enfocar
    val coordinateTransformer = remember { MutableCoordinateTransformer() }
    var focusIndicatorOffset by remember { mutableStateOf<Offset?>(null) }
    var focusTriggerId by remember { mutableIntStateOf(0) }

    // Estado de parpadeo del viewfinder al tomar la foto
    var flashTriggerId by remember { mutableIntStateOf(0) }
    val flashAlpha = remember { Animatable(0f) }

    // Última foto guardada y su miniatura para el botón de galería
    var lastPhotoUri by remember { mutableStateOf<Uri?>(null) }
    var lastPhotoThumbnail by remember { mutableStateOf<ImageBitmap?>(null) }

    val zoomLevels = listOf(1f, 2f, 5f)
    val motionScheme = MaterialTheme.motionScheme

    // Oculta el aro de enfoque tras ~900 ms
    LaunchedEffect(focusTriggerId) {
        if (focusTriggerId > 0) {
            delay(900L)
            focusIndicatorOffset = null
        }
    }

    // Parpadeo breve del viewfinder al disparar el obturador
    LaunchedEffect(flashTriggerId) {
        if (flashTriggerId > 0) {
            flashAlpha.snapTo(0.85f)
            flashAlpha.animateTo(
                targetValue = 0f,
                animationSpec = tween(durationMillis = 160)
            )
        }
    }

    // Carga la miniatura de la última foto tomada en segundo plano
    LaunchedEffect(lastPhotoUri) {
        val uri = lastPhotoUri ?: return@LaunchedEffect
        lastPhotoThumbnail = withContext(Dispatchers.IO) {
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    context.contentResolver.loadThumbnail(uri, Size(128, 128), null).asImageBitmap()
                } else {
                    null
                }
            }.getOrNull()
        }
    }

    LaunchedEffect(aspectRatio, isFrontCamera, lifecycleOwner) {
        val provider = ProcessCameraProvider.awaitInstance(context)
        val baseSelector = if (isFrontCamera) {
            CameraSelector.DEFAULT_FRONT_CAMERA
        } else {
            CameraSelector.DEFAULT_BACK_CAMERA
        }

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
        // 1. Botón superior de relación de aspecto (píldora Material 3 Expressive)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 12.dp, bottom = 12.dp),
            contentAlignment = Alignment.Center
        ) {
            Surface(
                onClick = {
                    val nextRatio = aspectRatio.next()
                    aspectRatio = nextRatio
                    prefs.edit().putString("last_aspect_ratio", nextRatio.name).apply()
                },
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

        // 2. Viewfinder enmarcado con márgenes, esquinas redondeadas (28.dp) y tap-to-focus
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
                            coordinateTransformer = coordinateTransformer,
                            contentScale = ContentScale.Crop,
                            alignment = Alignment.Center,
                            modifier = Modifier
                                .fillMaxSize()
                                .pointerInput(camera, request) {
                                    detectTapGestures { tapOffset ->
                                        focusIndicatorOffset = tapOffset
                                        focusTriggerId++

                                        val sensorOffset = with(coordinateTransformer) {
                                            tapOffset.transform()
                                        }
                                        val meteringFactory = SurfaceOrientedMeteringPointFactory(
                                            request.resolution.width.toFloat(),
                                            request.resolution.height.toFloat()
                                        )
                                        val focusPoint = meteringFactory.createPoint(
                                            sensorOffset.x,
                                            sensorOffset.y
                                        )
                                        val action = FocusMeteringAction.Builder(focusPoint)
                                            .setAutoCancelDuration(3, TimeUnit.SECONDS)
                                            .build()
                                        camera?.cameraControl?.startFocusAndMetering(action)
                                    }
                                }
                        )
                    }

                    // Parpadeo de obturador sobre el viewfinder
                    if (flashAlpha.value > 0f) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(Color.Black.copy(alpha = flashAlpha.value))
                        )
                    }

                    // Indicador visual del punto de enfoque
                    val currentFocusOffset = focusIndicatorOffset
                    androidx.compose.animation.AnimatedVisibility(
                        visible = currentFocusOffset != null,
                        enter = fadeIn() + scaleIn(initialScale = 1.35f),
                        exit = fadeOut()
                    ) {
                        currentFocusOffset?.let { offset ->
                            Box(
                                modifier = Modifier
                                    .offset {
                                        val halfSizePx = 32.dp.toPx()
                                        IntOffset(
                                            (offset.x - halfSizePx).roundToInt(),
                                            (offset.y - halfSizePx).roundToInt()
                                        )
                                    }
                                    .size(64.dp)
                                    .border(
                                        width = 2.dp,
                                        color = MaterialTheme.colorScheme.primaryContainer,
                                        shape = CircleShape
                                    )
                            )
                        }
                    }
                }
            }
        }

        // 3. Controles inferiores dedicados: zoom (1x, 2x, 5x) + obturador + galería
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 12.dp, bottom = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(20.dp)
        ) {
            // Grupo conectado de zoom con tematización Material You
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

            // Fila inferior: obturador centrado + botón de galería a la derecha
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
            val galleryIconColor = MaterialTheme.colorScheme.onSurfaceVariant

            val flipRotation by animateFloatAsState(
                targetValue = if (isFrontCamera) 180f else 0f,
                animationSpec = motionScheme.defaultSpatialSpec(),
                label = "flipRotation"
            )

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 36.dp),
                contentAlignment = Alignment.Center
            ) {
                // Botón izquierdo para alternar cámara trasera / frontal
                Surface(
                    onClick = {
                        isFrontCamera = !isFrontCamera
                        selectedZoom = 1f
                    },
                    modifier = Modifier
                        .align(Alignment.CenterStart)
                        .size(54.dp),
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    border = BorderStroke(
                        width = 1.5.dp,
                        color = MaterialTheme.colorScheme.outlineVariant
                    )
                ) {
                    Canvas(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(15.dp)
                            .rotate(flipRotation)
                    ) {
                        val stroke = Stroke(
                            width = 2.dp.toPx(),
                            cap = StrokeCap.Round,
                            join = StrokeJoin.Round
                        )
                        val inset = 2.dp.toPx()
                        val arcDim = size.minDimension - inset * 2f
                        val arcTopLeft = Offset(inset, inset)
                        val arcSize = androidx.compose.ui.geometry.Size(arcDim, arcDim)

                        // Arco superior + flecha derecha
                        drawArc(
                            color = galleryIconColor,
                            startAngle = 205f,
                            sweepAngle = 130f,
                            useCenter = false,
                            topLeft = arcTopLeft,
                            size = arcSize,
                            style = stroke
                        )
                        val topArrow = Path().apply {
                            moveTo(size.width * 0.86f, size.height * 0.22f)
                            lineTo(size.width * 0.86f, size.height * 0.42f)
                            lineTo(size.width * 0.66f, size.height * 0.40f)
                        }
                        drawPath(path = topArrow, color = galleryIconColor, style = stroke)

                        // Arco inferior + flecha izquierda
                        drawArc(
                            color = galleryIconColor,
                            startAngle = 25f,
                            sweepAngle = 130f,
                            useCenter = false,
                            topLeft = arcTopLeft,
                            size = arcSize,
                            style = stroke
                        )
                        val bottomArrow = Path().apply {
                            moveTo(size.width * 0.14f, size.height * 0.78f)
                            lineTo(size.width * 0.14f, size.height * 0.58f)
                            lineTo(size.width * 0.34f, size.height * 0.60f)
                        }
                        drawPath(path = bottomArrow, color = galleryIconColor, style = stroke)
                    }
                }

                // Obturador centrado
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
                            flashTriggerId++
                            takePhoto(
                                context = context,
                                imageCapture = captureUseCase,
                                isFrontCamera = isFrontCamera,
                                onPhotoSaved = { uri ->
                                    if (uri != null) {
                                        lastPhotoUri = uri
                                    }
                                },
                                onDone = { isCapturing = false }
                            )
                        }
                )

                // Botón derecho para abrir la última foto en la galería
                Surface(
                    onClick = { openLastPhotoInGallery(context, lastPhotoUri) },
                    modifier = Modifier
                        .align(Alignment.CenterEnd)
                        .size(54.dp),
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    border = BorderStroke(
                        width = 1.5.dp,
                        color = MaterialTheme.colorScheme.outlineVariant
                    )
                ) {
                    val thumbnail = lastPhotoThumbnail
                    if (thumbnail != null) {
                        Image(
                            bitmap = thumbnail,
                            contentDescription = "Última foto tomada",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                    } else {
                        Canvas(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(15.dp)
                        ) {
                            val stroke = Stroke(
                                width = 2.dp.toPx(),
                                cap = StrokeCap.Round,
                                join = StrokeJoin.Round
                            )
                            drawRoundRect(
                                color = galleryIconColor,
                                cornerRadius = CornerRadius(4.dp.toPx()),
                                style = stroke
                            )
                            drawCircle(
                                color = galleryIconColor,
                                radius = size.minDimension * 0.11f,
                                center = Offset(size.width * 0.32f, size.height * 0.32f)
                            )
                            val path = Path().apply {
                                moveTo(size.width * 0.12f, size.height * 0.82f)
                                lineTo(size.width * 0.42f, size.height * 0.50f)
                                lineTo(size.width * 0.62f, size.height * 0.68f)
                                lineTo(size.width * 0.76f, size.height * 0.54f)
                                lineTo(size.width * 0.88f, size.height * 0.82f)
                            }
                            drawPath(path = path, color = galleryIconColor, style = stroke)
                        }
                    }
                }
            }
        }
    }
}

private fun takePhoto(
    context: Context,
    imageCapture: ImageCapture,
    isFrontCamera: Boolean,
    onPhotoSaved: (Uri?) -> Unit,
    onDone: () -> Unit
) {
    val contentValues = ContentValues().apply {
        put(MediaStore.MediaColumns.DISPLAY_NAME, "IMG_${System.currentTimeMillis()}")
        put(MediaStore.MediaColumns.MIME_TYPE, "image/jpeg")
        put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/MinimalCam")
    }

    val metadata = ImageCapture.Metadata().apply {
        isReversedHorizontal = isFrontCamera
    }

    val outputOptions = ImageCapture.OutputFileOptions.Builder(
        context.contentResolver,
        MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
        contentValues
    )
        .setMetadata(metadata)
        .build()

    imageCapture.takePicture(
        outputOptions,
        ContextCompat.getMainExecutor(context),
        object : ImageCapture.OnImageSavedCallback {
            override fun onImageSaved(results: ImageCapture.OutputFileResults) {
                onPhotoSaved(results.savedUri)
                onDone()
            }

            override fun onError(exception: ImageCaptureException) {
                onDone()
                Toast.makeText(context, "Error: ${exception.message}", Toast.LENGTH_SHORT).show()
            }
        }
    )
}

private fun openLastPhotoInGallery(context: Context, photoUri: Uri?) {
    val intent = if (photoUri != null) {
        Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(photoUri, "image/jpeg")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    } else {
        Intent(Intent.ACTION_VIEW, MediaStore.Images.Media.EXTERNAL_CONTENT_URI)
    }

    runCatching {
        context.startActivity(intent)
    }.onFailure {
        Toast.makeText(context, "No se encontró una app de galería", Toast.LENGTH_SHORT).show()
    }
}
