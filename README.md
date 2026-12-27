# KuroTV

App nativa y ultraligera de Android TV (Android 7.0+ / API 24) conectada exclusivamente a **AnimeAV1** (port nativo en Kotlin de `cuentademo051092/kino-plugin-animeav1` v1.8.5, sin WebView ni motor JS embebido).

## Qué incluye
- **Interfaz ligera para TV** (XML Views + `RecyclerView`, sin Compose ni blurs GPU pesados):
  - Menú lateral delgado: `Inicio`, `Buscar`, `Películas`, `Series`, `Géneros` (12 categorías), `Ajustes`.
  - Cabecera estática en `Inicio` y `Detalle` (sin autoplay pesado) con auto-scroll completo al enfocar sus botones.
  - Fila local de **Continuar viendo** con progreso guardado en `SharedPreferences`.
- **Resolvers nativos de los 5 servidores (orden H.264 primero para TV):**
  1. `Voe` (H.264 720p HLS — prioridad por defecto para TV)
  2. `YourUpload` (MP4 **H.264 `avc1` + AAC** — verificado en vivo)
  3. `UPNShare` (HLS; si redirige a otro reproductor salta al siguiente servidor)
  4. `StreamTape` (MP4 + reconstrucción de enlace)
  5. `MP4Upload` (MP4 **AV1 `av01` + AAC** — último respaldo para TVs compatibles con AV1)
- **Protección contra pantalla negra (solo audio):**
  - `DefaultRenderersFactory.setEnableDecoderFallback(true)`.
  - Detección en tiempo real en `onTracksChanged`: si la TV no tiene decodificador para el códec de video (por ejemplo **AV1** en TV Boxes antiguos), cambia automáticamente al siguiente servidor compatible.
  - Indicador real de códec y resolución en el reproductor (`H.264 · 720p`, `AV1 · 1080p`, etc.).
- **Reproductor Media3 / ExoPlayer:**
  - Controles OSD adaptados a D-pad (`Pausa/Reanudar`, `↺ 10s`, `10s ↻`, `Siguiente`, cambio rápido de `Idioma` y `Servidor`).
  - Buffers reducidos automáticamente cuando el **Modo ultra ligero (≤ 1 GB RAM)** está activo.
- **Caché de imágenes acotada:**
  - `ImageLoader` propio sin dependencias externas con caché en memoria + disco (15 / 25 / 50 MB) y decodificación `RGB_565` en modo ultra ligero.

## Compilar
```bash
gradle assembleDebug
# Release minificado (APK aún más pequeño):
gradle assembleRelease
```

## Instalar en Android TV / Fire TV por Wi-Fi (ADB)
```bash
adb connect <IP_DE_TU_TV>:5555
adb install -r app/build/outputs/apk/debug/app-debug.apk
```
