# MinimalCam

Aplicación minimalista de cámara para Android construida con **Kotlin**, **Jetpack Compose**, **Material 3 Expressive + Material You** y **CameraX 1.6.2** (sobre Camera2 nativo), orientada a Android 16 (API 36).

## Características
- **Material 3 Expressive y Material You:** Tematización dinámica desde el fondo de pantalla del sistema (`dynamicDarkColorScheme` / `dynamicLightColorScheme`), físicas de resorte `MotionScheme.expressive()` y contenedores con esquinas redondeadas de `28.dp`.
- **Toque para enfocar (Tap-to-Focus):** Mapeo exacto de coordenadas táctiles con `MutableCoordinateTransformer` + `SurfaceOrientedMeteringPointFactory` e indicador visual animado.
- **Acceso rápido a la galería:** Botón circular a la derecha del obturador con vista previa en miniatura de la última foto tomada para abrirla directamente en la galería del sistema.
- **Formatos `4:3`, `16:9` (horizontal en agarre vertical) y `1:1`** mediante `UseCaseGroup` + `ViewPort` (encuadre WYSIWYG), sin superponerse a los controles.
- **Zoom `1x`, `2x` y `5x`** en un grupo conectado expresivo.
- **Sin reducción de ruido** (`NOISE_REDUCTION_MODE_OFF`) vía `Camera2Interop` cuando el sensor lo soporta, y **HDR condicional** vía CameraX Extensions (`ExtensionMode.AUTO`) si el fabricante lo expone.
