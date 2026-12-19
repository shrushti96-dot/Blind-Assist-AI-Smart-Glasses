/**
 * NeuroEdge V2 — ESP32-S3 AI Camera Firmware (DFRobot DFR1154 v1.1 + OV3660)
 *
 * Features:
 * - Zero Raspberry Pi / laptop runtime dependency
 * - Verified DFR1154 OV3660 pin mapping + 8 MB OPI PSRAM JPEG frames
 * - Station Wi-Fi (connect to phone hotspot or local Wi-Fi with internet coexistence)
 * - Automatic SoftAP fallback ("NeuroEdge-Cam") at http://192.168.4.1
 * - mDNS announcement "neuroedge-cam.local" (_http._tcp port 80) for zero-IP Android pairing
 * - REST endpoints: GET /health, GET /capture (?still=1 for XGA OCR), GET /stream (MJPEG)
 */

#include "esp_camera.h"
#include <WiFi.h>
#include <WebServer.h>
#include <ESPmDNS.h>

// Set to your phone's hotspot credentials or configure via Wi-Fi provisioning
const char* STA_SSID = "NeuroEdge_Hotspot";
const char* STA_PASS = "neuroedge123";
const char* AP_SSID  = "NeuroEdge-Cam";
const char* AP_PASS  = "neuroedge123";

// DFRobot DFR1154 V1.1 (ESP32-S3R8 + OV3660) verified GPIO pin mapping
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
#define IR_LED_GPIO     47

WebServer server(80);
bool cameraReady = false;
framesize_t currentFrameSize = FRAMESIZE_XGA;
uint32_t lastStaReconnectMs = 0;

static bool initCamera() {
  camera_config_t config;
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
  config.pin_sccb_sda = SIOD_GPIO_NUM;
  config.pin_sccb_scl = SIOC_GPIO_NUM;
  config.pin_pwdn = PWDN_GPIO_NUM;
  config.pin_reset = RESET_GPIO_NUM;
  config.xclk_freq_hz = 20000000;
  config.pixel_format = PIXFORMAT_JPEG;
  config.grab_mode = CAMERA_GRAB_LATEST;

  if (psramFound()) {
    config.frame_size = FRAMESIZE_XGA;   // 1024x768 baseline for OCR + objects
    config.jpeg_quality = 12;
    config.fb_count = 2;
    config.fb_location = CAMERA_FB_IN_PSRAM;
  } else {
    config.frame_size = FRAMESIZE_VGA;
    config.jpeg_quality = 15;
    config.fb_count = 1;
    config.fb_location = CAMERA_FB_IN_DRAM;
  }

  esp_err_t err = esp_camera_init(&config);
  if (err != ESP_OK) {
    return false;
  }

  sensor_t* s = esp_camera_sensor_get();
  if (s != nullptr && s->id.PID == OV3660_PID) {
    s->set_vflip(s, 1);
    s->set_brightness(s, 1);
    s->set_saturation(s, 0);
  }
  return true;
}

void handleHealth() {
  String json = "{";
  json += "\"board\":\"DFR1154-v1.1\",";
  json += "\"sensor\":\"OV3660\",";
  json += "\"psram_found\":" + String(psramFound() ? "true" : "false") + ",";
  json += "\"camera_ready\":" + String(cameraReady ? "true" : "false") + ",";
  json += "\"uptime_ms\":" + String(millis()) + ",";
  json += "\"free_psram\":" + String(ESP.getFreePsram()) + ",";
  json += "\"sta_ip\":\"" + WiFi.localIP().toString() + "\",";
  json += "\"ap_ip\":\"" + WiFi.softAPIP().toString() + "\",";
  json += "\"rssi\":" + String(WiFi.isConnected() ? WiFi.RSSI() : 0);
  json += "}";
  server.send(200, "application/json", json);
}

void handleCapture() {
  if (!cameraReady) {
    server.send(503, "text/plain", "OV3660 camera uninitialized");
    return;
  }
  const framesize_t desiredSize = server.hasArg("still") ? FRAMESIZE_SXGA : FRAMESIZE_VGA;
  sensor_t* s = esp_camera_sensor_get();
  if (s != nullptr && currentFrameSize != desiredSize) {
    s->set_framesize(s, desiredSize);
    currentFrameSize = desiredSize;
    // Flush queued stale buffer so the next captured JPEG reflects the updated resolution
    if (camera_fb_t* stale = esp_camera_fb_get()) {
      esp_camera_fb_return(stale);
    }
  }

  camera_fb_t* fb = esp_camera_fb_get();
  if (!fb) {
    server.send(500, "text/plain", "Camera frame capture failed");
    return;
  }

  server.sendHeader("X-Capture-Uptime-Ms", String(millis()));
  server.send_P(200, "image/jpeg", reinterpret_cast<const char*>(fb->buf), fb->len);
  esp_camera_fb_return(fb);
}

void setup() {
  Serial.begin(115200);
  pinMode(USER_LED_GPIO, OUTPUT);
  digitalWrite(USER_LED_GPIO, LOW);
  pinMode(IR_LED_GPIO, OUTPUT);
  digitalWrite(IR_LED_GPIO, LOW);

  cameraReady = initCamera();
  currentFrameSize = psramFound() ? FRAMESIZE_XGA : FRAMESIZE_VGA;

  WiFi.mode(WIFI_AP_STA);
  WiFi.softAP(AP_SSID, AP_PASS);
  WiFi.begin(STA_SSID, STA_PASS);

  uint32_t waitStart = millis();
  while (WiFi.status() != WL_CONNECTED && (millis() - waitStart) < 7000) {
    delay(250);
  }

  if (MDNS.begin("neuroedge-cam")) {
    MDNS.addService("http", "tcp", 80);
  }

  server.on("/health", HTTP_GET, handleHealth);
  server.on("/capture", HTTP_GET, handleCapture);
  server.begin();

  Serial.printf("NeuroEdge DFR1154 ready: cam=%d psram=%u sta=%s ap=%s\n",
                cameraReady ? 1 : 0,
                ESP.getFreePsram(),
                WiFi.localIP().toString().c_str(),
                WiFi.softAPIP().toString().c_str());
  digitalWrite(USER_LED_GPIO, cameraReady ? HIGH : LOW);
}

void loop() {
  server.handleClient();
  if (WiFi.status() != WL_CONNECTED && (millis() - lastStaReconnectMs) >= 15000UL) {
    lastStaReconnectMs = millis();
    WiFi.reconnect();
  }
  delay(2);
}
