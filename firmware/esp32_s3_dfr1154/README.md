# NeuroEdge V2 — ESP32-S3 DFR1154 v1.1 Camera Firmware

Target Hardware: **DFRobot ESP32-S3 AI Camera (SKU DFR1154, Board V1.1, OV3660)**  
Architecture: Direct ESP32-S3 -> Android Wi-Fi (Zero Raspberry Pi, Zero ToF sensor, Zero laptop at runtime).

## Arduino IDE / Board Settings
- **Board:** `ESP32S3 Dev Module` (`esp32` core >= 3.x)
- **PSRAM:** `OPI PSRAM` (**Required** — 8 MB Octal PSRAM)
- **Flash Size:** `16MB (128Mb)`
- **Partition Scheme:** `Default 4MB with spiffs` or `Huge APP`
- **USB CDC On Boot:** `Enabled` (for Serial debug over USB-C)

## Verified OV3660 Pin Mapping (DFR1154)
- `XCLK`: GPIO 5 | `PCLK`: GPIO 15 | `VSYNC`: GPIO 1 | `HREF`: GPIO 2
- `SIOD (SDA)`: GPIO 8 | `SIOC (SCL)`: GPIO 9
- `Y2..Y9`: GPIO 16, 18, 21, 17, 14, 7, 6, 4
- `User LED`: GPIO 3 | `IR LEDs`: GPIO 47 | `PSRAM`: 8 MB OPI

## Android Auto-Discovery & Coexistence
1. ESP32 starts in `WIFI_AP_STA`: joins your phone's hotspot (`STA_SSID`, preserving internet access on the phone!) AND creates backup SoftAP `NeuroEdge-Cam` (`192.168.4.1`).
2. Advertises mDNS service `neuroedge-cam.local` (`_http._tcp` port `80`).
3. Android [Esp32HttpCameraSource.kt](../../Final%20Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/data/camera/Esp32HttpCameraSource.kt) automatically discovers `neuroedge-cam` via `NsdManager` (no manual IP entry required) and automatically falls back to `PhoneCameraSource` whenever the module is disconnected.
