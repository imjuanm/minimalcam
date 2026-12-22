# MinimalCam

Aplicación minimalista de cámara para Android construida con **Kotlin**, **Jetpack Compose** y **CameraX 1.6.2** (sobre Camera2 nativo), orientada a dispositivos Android 16 (API 36) como el Xiaomi Redmi Note 13 4G (Snapdragon 685).

## Características
- Interfaz minimalista bloqueada en vertical: viewfinder, botón superior de relación de aspecto, selector de zoom y obturador.
- Relaciones de aspecto **`4:3`**, **`16:9`** y **`1:1`** funcionando en orientación vertical mediante `UseCaseGroup` + `ViewPort` (encuadre WYSIWYG).
- Zoom rápido **`1x`**, **`2x`** y **`5x`** ajustado automáticamente al rango del sensor.
- **Reducción de ruido desactivada** (`CaptureRequest.NOISE_REDUCTION_MODE = NOISE_REDUCTION_MODE_OFF`) vía `Camera2Interop` cuando el sensor lo soporta.
- **HDR condicional** vía CameraX Extensions (`ExtensionMode.AUTO`) si el fabricante (HAL de Xiaomi) lo expone; en caso contrario, usa el pipeline estándar de Camera2 respetando `NOISE_REDUCTION_MODE_OFF`.
- Guardado directo en galería (`Pictures/MinimalCam`) mediante `MediaStore` sin permisos adicionales de almacenamiento.

## Compilar el APK en GitHub Actions
1. Crea un repositorio nuevo en GitHub y sube el contenido de esta carpeta a la rama `main`.
2. Ve a la pestaña **Actions** en GitHub y abre la ejecución de **Build Debug APK**.
3. Al finalizar, descarga el artefacto **`MinimalCam-debug-apk`** (`app-debug.apk`) e instálalo en tu teléfono.
