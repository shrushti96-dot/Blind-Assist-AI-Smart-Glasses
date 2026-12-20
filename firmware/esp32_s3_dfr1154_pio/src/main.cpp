/**
 * NeuroEdge — Standalone DFRobot DFR1154 (ESP32-S3 + OV3660) Camera AP Demo
 *
 * Preserves original NeuroEdge app & firmware; standalone professor demonstration firmware.
 * - SoftAP SSID: NeuroEdge-Camera / Pass: Neuro1234 -> http://192.168.4.1
 * - Official DFRobot DFR1154 OV3660 GPIO pinout + OPI PSRAM
 * - Verifies camera init + initial JPEG capture on Serial (115200 baud)
 * - Serves auto-refreshing live camera feed at http://192.168.4.1
 */

#include <Arduino.h>
#include "esp_camera.h"
#include <WiFi.h>
#include <WebServer.h>

static const char* AP_SSID = "NeuroEdge-Camera";
static const char* AP_PASS = "Neuro1234";

// Official DFRobot DFR1154 (ESP32-S3 AI Camera + OV3660) GPIO Mapping
#define PWDN_GPIO_NUM   -1
#define RESET_GPIO_NUM  -1
#define XCLK_GPIO_NUM    5
#define SIOD_GPIO_NUM    8
#define SIOC_GPIO_NUM    9
#define Y9_GPIO_NUM      4
#define Y8_GPIO_NUM      6
#define Y7_GPIO_NUM      7
#define Y6_GPIO_NUM     14
#define Y5_GPIO_NUM     17
#define Y4_GPIO_NUM     21
#define Y3_GPIO_NUM     18
#define Y2_GPIO_NUM     16
#define VSYNC_GPIO_NUM   1
#define HREF_GPIO_NUM    2
#define PCLK_GPIO_NUM   15
#define USER_LED_GPIO    3

WebServer server(80);
bool cameraReady = false;
uint16_t detectedPid = 0;
uint32_t frameCounter = 0;
size_t lastFrameBytes = 0;
int lastWidth = 0;
int lastHeight = 0;

static bool initDfr1154Camera() {
  camera_config_t config = {};
  config.ledc_channel = LEDC_CHANNEL_0;
  config.ledc_timer = LEDC_TIMER_0;
  config.pin_d0 = Y2_GPIO_NUM;
  config.pin_d1 = Y3_GPIO_NUM;
  config.pin_d2 = Y4_GPIO_NUM;
  config.pin_d3 = Y5_GPIO_NUM;
  config.pin_d4 = Y6_GPIO_NUM;
  config.pin_d5 = Y7_GPIO_NUM;
  config.pin_d6 = Y8_GPIO_NUM;
  config.pin_d7 = Y9_GPIO_NUM;
  config.pin_xclk = XCLK_GPIO_NUM;
  config.pin_pclk = PCLK_GPIO_NUM;
  config.pin_vsync = VSYNC_GPIO_NUM;
  config.pin_href = HREF_GPIO_NUM;
  config.pin_sscb_sda = SIOD_GPIO_NUM;
  config.pin_sscb_scl = SIOC_GPIO_NUM;
  config.pin_pwdn = PWDN_GPIO_NUM;
  config.pin_reset = RESET_GPIO_NUM;
  config.xclk_freq_hz = 20000000;
  config.pixel_format = PIXFORMAT_JPEG;
  config.grab_mode = CAMERA_GRAB_LATEST;

  if (psramFound()) {
    config.frame_size = FRAMESIZE_SVGA;  // 800x600 smooth live preview
    config.jpeg_quality = 12;
    config.fb_count = 2;
    config.fb_location = CAMERA_FB_IN_PSRAM;
  } else {
    config.frame_size = FRAMESIZE_VGA;
    config.jpeg_quality = 14;
    config.fb_count = 1;
    config.fb_location = CAMERA_FB_IN_DRAM;
  }

  esp_err_t err = esp_camera_init(&config);
  if (err != ESP_OK) {
    Serial.printf("ERROR: esp_camera_init failed: 0x%x\n", err);
    return false;
  }

  sensor_t* s = esp_camera_sensor_get();
  if (s != nullptr) {
    detectedPid = s->id.PID;
    Serial.printf("Camera sensor PID detected: 0x%04x (%s)\n",
                  detectedPid,
                  detectedPid == OV3660_PID ? "OV3660" : "Other");
    if (s->id.PID == OV3660_PID) {
      s->set_vflip(s, 1);
      s->set_brightness(s, 1);
      s->set_saturation(s, 0);
    }
  }
  return true;
}

void handleRoot() {
  String html = F(
    "<!doctype html><html><head><meta charset='utf-8'>"
    "<meta name='viewport' content='width=device-width,initial-scale=1'>"
    "<title>NeuroEdge DFR1154 Camera</title>"
    "<style>"
    "body{margin:0;background:#0b0b0f;color:#fff;font-family:system-ui,sans-serif;text-align:center;padding:16px}"
    ".card{max-width:860px;margin:0 auto;background:#13131d;border:1px solid #2c2c3c;border-radius:16px;padding:16px}"
    "h1{margin:0 0 6px;font-size:22px;color:#80b8a8}p{margin:4px 0;color:#b5bac9;font-size:14px}"
    "img{width:100%;max-width:800px;border-radius:12px;border:1px solid #2c2c3c;background:#000;margin-top:12px}"
    ".meta{margin-top:10px;font-size:13px;color:#80b8a8}"
    "</style></head><body><div class='card'>"
    "<h1>NeuroEdge DFR1154 Live Camera</h1>"
    "<p>Board: ESP32-S3 DFR1154 | Sensor: OV3660 | AP: NeuroEdge-Camera (192.168.4.1)</p>"
    "<div class='meta' id='st'>Loading live frames...</div>"
    "<img id='cam' alt='DFR1154 Live Camera Feed' src='/capture'/>"
    "</div><script>"
    "const img=document.getElementById('cam');const st=document.getElementById('st');"
    "let ok=0;const t0=performance.now();"
    "function next(){setTimeout(()=>{img.src='/capture?t='+Date.now();},60);}"
    "img.onload=()=>{ok++;const fps=(ok/((performance.now()-t0)/1000)).toFixed(1);"
    "st.textContent='Live frames received: '+ok+' (~'+fps+' FPS) | '+img.naturalWidth+'x'+img.naturalHeight;next();};"
    "img.onerror=()=>{st.textContent='Frame retry...';setTimeout(next,300);};"
    "</script></body></html>"
  );
  server.send(200, "text/html", html);
}

void handleCapture() {
  if (!cameraReady) {
    server.send(503, "text/plain", "Camera not initialized");
    return;
  }
  camera_fb_t* fb = esp_camera_fb_get();
  if (!fb) {
    server.send(500, "text/plain", "JPEG capture failed");
    return;
  }
  frameCounter++;
  lastFrameBytes = fb->len;
  lastWidth = fb->width;
  lastHeight = fb->height;

  server.sendHeader("Cache-Control", "no-store, no-cache, must-revalidate");
  server.sendHeader("X-Frame-Count", String(frameCounter));
  server.send_P(200, "image/jpeg", reinterpret_cast<const char*>(fb->buf), fb->len);
  esp_camera_fb_return(fb);
}

void handleHealth() {
  String json = "{";
  json += "\"board\":\"DFRobot DFR1154\",";
  json += "\"chip\":\"" + String(ESP.getChipModel()) + "\",";
  json += "\"rev\":" + String(ESP.getChipRevision()) + ",";
  json += "\"psram_found\":" + String(psramFound() ? "true" : "false") + ",";
  json += "\"psram_bytes\":" + String(ESP.getPsramSize()) + ",";
  json += "\"camera_ready\":" + String(cameraReady ? "true" : "false") + ",";
  json += "\"sensor_pid\":\"0x" + String(detectedPid, HEX) + "\",";
  json += "\"frames_served\":" + String(frameCounter) + ",";
  json += "\"last_jpeg_bytes\":" + String(lastFrameBytes) + ",";
  json += "\"resolution\":\"" + String(lastWidth) + "x" + String(lastHeight) + "\",";
  json += "\"ap_ip\":\"" + WiFi.softAPIP().toString() + "\"";
  json += "}";
  server.send(200, "application/json", json);
}

void setup() {
  Serial.begin(115200);
  delay(800);
  Serial.println();
  Serial.println("=== NeuroEdge DFR1154 Standalone Camera Test ===");
  Serial.printf("Chip: %s rev=%d Flash=%u bytes PSRAM=%s (%u bytes, free=%u)\n",
                ESP.getChipModel(),
                ESP.getChipRevision(),
                ESP.getFlashChipSize(),
                psramFound() ? "YES" : "NO",
                ESP.getPsramSize(),
                ESP.getFreePsram());

  pinMode(USER_LED_GPIO, OUTPUT);
  digitalWrite(USER_LED_GPIO, LOW);

  cameraReady = initDfr1154Camera();
  if (cameraReady) {
    camera_fb_t* testFb = esp_camera_fb_get();
    if (testFb != nullptr) {
      lastFrameBytes = testFb->len;
      lastWidth = testFb->width;
      lastHeight = testFb->height;
      Serial.printf("Initial JPEG capture OK: %dx%d (%u bytes)\n",
                    lastWidth, lastHeight, (unsigned)lastFrameBytes);
      esp_camera_fb_return(testFb);
    } else {
      Serial.println("ERROR: Initial esp_camera_fb_get() returned NULL");
    }
  }

  WiFi.mode(WIFI_AP);
  bool apOk = WiFi.softAP(AP_SSID, AP_PASS);
  IPAddress ip = WiFi.softAPIP();
  Serial.printf("WiFi AP %s SSID=%s IP=%s\n",
                apOk ? "STARTED" : "FAILED",
                AP_SSID,
                ip.toString().c_str());

  server.on("/", HTTP_GET, handleRoot);
  server.on("/capture", HTTP_GET, handleCapture);
  server.on("/health", HTTP_GET, handleHealth);
  server.begin();
  Serial.println("HTTP Camera Server READY at http://192.168.4.1");

  digitalWrite(USER_LED_GPIO, cameraReady ? HIGH : LOW);
}

void loop() {
  server.handleClient();
  delay(2);
}
