# MinimalCam

Aplicación minimalista de cámara para Android construida con **Kotlin**, **Jetpack Compose**, **Material 3 Expressive + Material You** y **CameraX 1.6.2** (sobre Camera2 nativo), orientada a Android 16 (API 36).

## Características
- **Material 3 Expressive y Material You:** Tematización dinámica desde el fondo de pantalla del sistema (`dynamicDarkColorScheme` / `dynamicLightColorScheme`), físicas de resorte `MotionScheme.expressive()` y contenedores con esquinas redondeadas de `28.dp`.
- **Layout sin superposiciones:** El viewfinder vive en un recuadro centrado con márgenes laterales (`20.dp`) y esquinas redondeadas, separado del botón superior de formato y de los controles inferiores de zoom y obturador.
- **Formatos `4:3`, `16:9` (horizontal en agarre vertical) y `1:1`:** Todas las proporciones funcionan sosteniendo el teléfono en vertical mediante `UseCaseGroup` + `ViewPort` (encuadre WYSIWYG), usando `ImplementationMode.EMBEDDED` para animaciones y recortes limpios.
- **Zoom `1x`, `2x` y `5x`** en un grupo conectado expresivo, ajustado automáticamente al rango del sensor.
- **Sin reducción de ruido** (`NOISE_REDUCTION_MODE_OFF`) vía `Camera2Interop` cuando el sensor lo soporta, y **HDR condicional** vía CameraX Extensions (`ExtensionMode.AUTO`) si el fabricante lo expone.
