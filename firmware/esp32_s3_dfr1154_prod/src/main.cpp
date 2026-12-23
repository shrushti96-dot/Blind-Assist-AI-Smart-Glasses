/**
 * NeuroEdge V2 — Production ESP32-S3 DFR1154 + OV3660 Camera Firmware (Stage 5)
 *
 * Preserves standalone demo & Android app; isolated production firmware build.
 * Hardware: DFRobot DFR1154 (ESP32-S3R8, 16 MB Flash, 8 MB OPI PSRAM, OV3660)
 *
 * Endpoints (Local Wi-Fi / SoftAP only, X-NeuroEdge-Token auth):
 *   GET  /health         (public readiness & board identity)
 *   GET  /status         (auth: lifecycle state, profile, resolution, PSRAM, RSSI, heartbeat age)
 *   GET  /capture        (auth: ?profile=performance|balanced|reading|detailed, JPEG + headers)
 *   GET  /stream         (auth: bounded MJPEG stream with heartbeat supervision)
 *   POST /camera/start   (auth: wake OV3660 from STANDBY -> READY)
 *   POST /camera/stop    (auth: enter STANDBY, deinit DMA/PSRAM framebuffers)
 *   POST /camera/config  (auth: profile, quality, bounded exposure/gain/contrast/sharpness/lowlight)
 *   POST /pair           (local pairing: sets NVS-persisted access token & optional STA creds)
 */

#include <Arduino.h>
#include "esp_camera.h"
#include <WiFi.h>
#include <WebServer.h>
#include <ESPmDNS.h>
#include <Preferences.h>

// Physically verified DFRobot DFR1154 (OV3660) GPIO Mapping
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
// Future optional external white LED illumination (disabled until thermal/electrical sign-off)
#define FUTURE_WHITE_LED_GPIO -1

enum CameraState {
  STATE_STANDBY = 0,
  STATE_CONNECTING,
  STATE_INITIALIZING,
  STATE_READY,
  STATE_CAPTURING,
  STATE_LOW_LIGHT,
  STATE_DISCONNECTED,
  STATE_ERROR
};

enum CameraProfile {
  PROFILE_PERFORMANCE = 0, // 640x480 continuous obstacle alerts
  PROFILE_BALANCED,        // 800x600 general vision & color
  PROFILE_READING,         // 1600x1200 OCR
  PROFILE_DETAILED         // 2048x1536 Gemma scene detail
};

static const char* AP_SSID = "NeuroEdge-Cam";
static const char* AP_PASS = "neuroedge123";
static const char* DEFAULT_AUTH_TOKEN = "NEURO-DFR1154-LOCAL";
static const uint8_t AP_CHANNEL = 6;
static const uint32_t HEARTBEAT_STANDBY_TIMEOUT_MS = 120000UL;
static const uint32_t STA_RECONNECT_INTERVAL_MS = 60000UL;

Preferences prefs;
WebServer server(80);

String authToken = DEFAULT_AUTH_TOKEN;
bool staProvisioned = false;
String staSsid = "";
String staPass = "";

CameraState currentState = STATE_INITIALIZING;
CameraProfile currentProfile = PROFILE_BALANCED;
framesize_t activeFrameSize = FRAMESIZE_SVGA;
int activeJpegQuality = 12;
bool lowLightBoostEnabled = false;
int boundedAeLevel = 0;       // clamped [-1, +1] to prevent heavy motion blur
int boundedGainCeiling = 1;   // GAINCEILING_4X baseline (clamped [0..2])
int activeContrast = 0;
int activeSharpness = 0;
bool cameraInitialized = false;
uint16_t detectedSensorPid = 0;
uint32_t frameSequence = 0;
size_t lastFrameBytes = 0;
uint32_t lastCaptureLatencyMs = 0;
uint32_t lastHeartbeatMs = 0;
uint32_t lastStaAttemptMs = 0;
bool streamingActive = false;

static const char* stateToString(CameraState st) {
  switch (st) {
    case STATE_STANDBY: return "STANDBY";
    case STATE_CONNECTING: return "CONNECTING";
    case STATE_INITIALIZING: return "INITIALIZING";
    case STATE_READY: return "READY";
    case STATE_CAPTURING: return "CAPTURING";
    case STATE_LOW_LIGHT: return "LOW_LIGHT";
    case STATE_DISCONNECTED: return "DISCONNECTED";
    default: return "ERROR";
  }
}

static const char* profileToString(CameraProfile p) {
  switch (p) {
    case PROFILE_PERFORMANCE: return "performance";
    case PROFILE_BALANCED: return "balanced";
    case PROFILE_READING: return "reading";
    case PROFILE_DETAILED: return "detailed";
    default: return "balanced";
  }
}

static CameraProfile parseProfile(const String& raw) {
  String s = raw;
  s.toLowerCase();
  if (s == "performance" || s == "fast") return PROFILE_PERFORMANCE;
  if (s == "reading" || s == "ocr") return PROFILE_READING;
  if (s == "detailed" || s == "gemma" || s == "high") return PROFILE_DETAILED;
  return PROFILE_BALANCED;
}

static framesize_t frameSizeForProfile(CameraProfile p) {
  switch (p) {
    case PROFILE_PERFORMANCE: return FRAMESIZE_VGA;   // 640x480
    case PROFILE_BALANCED:    return FRAMESIZE_SVGA;  // 800x600
    case PROFILE_READING:     return FRAMESIZE_UXGA;  // 1600x1200
    case PROFILE_DETAILED:    return FRAMESIZE_QXGA;  // 2048x1536
    default:                  return FRAMESIZE_SVGA;
  }
}

static int defaultQualityForProfile(CameraProfile p) {
  switch (p) {
    case PROFILE_PERFORMANCE: return 14;
    case PROFILE_BALANCED:    return 12;
    case PROFILE_READING:     return 10;
    case PROFILE_DETAILED:    return 10;
    default:                  return 12;
  }
}

static void applySensorTuning() {
  sensor_t* s = esp_camera_sensor_get();
  if (s == nullptr) return;
  if (s->id.PID == OV3660_PID) {
    s->set_vflip(s, 1);
    s->set_brightness(s, lowLightBoostEnabled ? 1 : 0);
    s->set_saturation(s, 0);
  }
  s->set_whitebal(s, 1);
  s->set_awb_gain(s, 1);
  s->set_exposure_ctrl(s, 1);
  s->set_gain_ctrl(s, 1);
  s->set_bpc(s, 1);
  s->set_wpc(s, 1);
  // Bounded exposure/gain adjustments prevent extreme shutter lag & motion blur
  s->set_ae_level(s, constrain(lowLightBoostEnabled ? 1 : boundedAeLevel, -1, 1));
  s->set_gainceiling(s, (gainceiling_t)constrain(lowLightBoostEnabled ? 2 : boundedGainCeiling, 0, 2));
  s->set_contrast(s, constrain(activeContrast, -2, 2));
  s->set_sharpness(s, constrain(activeSharpness, -2, 2));
  s->set_quality(s, constrain(activeJpegQuality, 8, 28));
}

static bool initCameraHardware() {
  currentState = STATE_INITIALIZING;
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
  config.pin_sccb_sda = SIOD_GPIO_NUM;
  config.pin_sccb_scl = SIOC_GPIO_NUM;
  config.pin_pwdn = PWDN_GPIO_NUM;
  config.pin_reset = RESET_GPIO_NUM;
  config.xclk_freq_hz = 20000000;
  config.pixel_format = PIXFORMAT_JPEG;
  config.grab_mode = CAMERA_GRAB_LATEST;

  activeFrameSize = frameSizeForProfile(currentProfile);
  activeJpegQuality = defaultQualityForProfile(currentProfile);
  if (psramFound()) {
    // Allocate PSRAM framebuffers for the max resolution (QXGA 2048x1536), then step sensor down to activeFrameSize
    config.frame_size = FRAMESIZE_QXGA;
    config.jpeg_quality = activeJpegQuality;
    config.fb_count = 2;
    config.fb_location = CAMERA_FB_IN_PSRAM;
  } else {
    config.frame_size = FRAMESIZE_VGA;
    activeFrameSize = FRAMESIZE_VGA;
    config.jpeg_quality = 14;
    config.fb_count = 1;
    config.fb_location = CAMERA_FB_IN_DRAM;
  }

  esp_err_t err = esp_camera_init(&config);
  if (err != ESP_OK) {
    cameraInitialized = false;
    currentState = STATE_ERROR;
    Serial.printf("ERROR: esp_camera_init failed 0x%x\n", err);
    return false;
  }

  sensor_t* s = esp_camera_sensor_get();
  if (s != nullptr) {
    detectedSensorPid = s->id.PID;
    s->set_framesize(s, activeFrameSize);
  }
  applySensorTuning();
  cameraInitialized = true;
  currentState = lowLightBoostEnabled ? STATE_LOW_LIGHT : STATE_READY;
  digitalWrite(USER_LED_GPIO, HIGH);
  return true;
}

static void enterStandby(const char* reason) {
  streamingActive = false;
  if (cameraInitialized) {
    esp_camera_deinit();
    cameraInitialized = false;
  }
  currentState = STATE_STANDBY;
  digitalWrite(USER_LED_GPIO, LOW);
  Serial.printf("Camera entered STANDBY (%s), free_psram=%u\n", reason, ESP.getFreePsram());
}

static bool switchProfileIfNeeded(CameraProfile targetProfile, int overrideQuality = -1) {
  if (!cameraInitialized && !initCameraHardware()) {
    return false;
  }
  framesize_t targetSize = psramFound() ? frameSizeForProfile(targetProfile) : FRAMESIZE_VGA;
  int targetQ = (overrideQuality >= 8 && overrideQuality <= 28) ? overrideQuality : defaultQualityForProfile(targetProfile);

  sensor_t* s = esp_camera_sensor_get();
  bool changed = (currentProfile != targetProfile) || (activeFrameSize != targetSize);
  currentProfile = targetProfile;
  activeJpegQuality = targetQ;

  if (s != nullptr) {
    if (changed) {
      s->set_framesize(s, targetSize);
      activeFrameSize = targetSize;
      // Flush 3 buffered frames and allow brief AEC settle when switching resolution
      for (int i = 0; i < 3; i++) {
        if (camera_fb_t* stale = esp_camera_fb_get()) {
          esp_camera_fb_return(stale);
        }
      }
      delay(30);
    }
    applySensorTuning();
  }
  return true;
}

static bool isAuthorized() {
  if (server.hasHeader("X-NeuroEdge-Token") && server.header("X-NeuroEdge-Token") == authToken) {
    return true;
  }
  if (server.hasArg("token") && server.arg("token") == authToken) {
    return true;
  }
  server.send(401, "application/json", "{\"error\":\"Unauthorized NeuroEdge token\"}");
  return false;
}

static String buildStatusJson() {
  uint32_t hbAge = lastHeartbeatMs > 0 ? (millis() - lastHeartbeatMs) : 0;
  const char* resStr = "800x600";
  switch (activeFrameSize) {
    case FRAMESIZE_VGA:  resStr = "640x480"; break;
    case FRAMESIZE_SVGA: resStr = "800x600"; break;
    case FRAMESIZE_UXGA: resStr = "1600x1200"; break;
    case FRAMESIZE_QXGA: resStr = "2048x1536"; break;
    default: break;
  }
  String json = "{";
  json += "\"board\":\"DFR1154\",";
  json += "\"sensor\":\"OV3660\",";
  json += "\"sensor_pid\":\"0x" + String(detectedSensorPid, HEX) + "\",";
  json += "\"state\":\"" + String(stateToString(currentState)) + "\",";
  json += "\"camera_ready\":" + String(cameraInitialized ? "true" : "false") + ",";
  json += "\"profile\":\"" + String(profileToString(currentProfile)) + "\",";
  json += "\"resolution\":\"" + String(resStr) + "\",";
  json += "\"jpeg_quality\":" + String(activeJpegQuality) + ",";
  json += "\"low_light_boost\":" + String(lowLightBoostEnabled ? "true" : "false") + ",";
  json += "\"frame_seq\":" + String(frameSequence) + ",";
  json += "\"last_jpeg_bytes\":" + String(lastFrameBytes) + ",";
  json += "\"last_capture_ms\":" + String(lastCaptureLatencyMs) + ",";
  json += "\"psram_found\":" + String(psramFound() ? "true" : "false") + ",";
  json += "\"free_psram\":" + String(ESP.getFreePsram()) + ",";
  json += "\"free_heap\":" + String(ESP.getFreeHeap()) + ",";
  json += "\"sta_connected\":" + String(WiFi.isConnected() ? "true" : "false") + ",";
  json += "\"sta_ip\":\"" + WiFi.localIP().toString() + "\",";
  json += "\"ap_ip\":\"" + WiFi.softAPIP().toString() + "\",";
  json += "\"rssi\":" + String(WiFi.isConnected() ? WiFi.RSSI() : 0) + ",";
  json += "\"heartbeat_age_ms\":" + String(hbAge) + ",";
  json += "\"uptime_ms\":" + String(millis());
  json += "}";
  return json;
}

void handleHealth() {
  lastHeartbeatMs = millis();
  String json = "{";
  json += "\"board\":\"DFR1154\",";
  json += "\"firmware\":\"neuroedge-prod-stage52\",";
  json += "\"sensor\":\"OV3660\",";
  json += "\"state\":\"" + String(stateToString(currentState)) + "\",";
  json += "\"psram_found\":" + String(psramFound() ? "true" : "false") + ",";
  json += "\"camera_ready\":" + String(cameraInitialized ? "true" : "false") + ",";
  json += "\"auth_required\":true";
  json += "}";
  server.send(200, "application/json", json);
}

void handleStatus() {
  if (!isAuthorized()) return;
  lastHeartbeatMs = millis();
  server.send(200, "application/json", buildStatusJson());
}

void handleStart() {
  if (!isAuthorized()) return;
  lastHeartbeatMs = millis();
  if (server.hasArg("profile")) {
    currentProfile = parseProfile(server.arg("profile"));
  }
  if (!switchProfileIfNeeded(currentProfile)) {
    server.send(500, "application/json", "{\"error\":\"Camera init failed\"}");
    return;
  }
  server.send(200, "application/json", buildStatusJson());
}

void handleStop() {
  if (!isAuthorized()) return;
  enterStandby("client_stop");
  server.send(200, "application/json", buildStatusJson());
}

void handleConfig() {
  if (!isAuthorized()) return;
  lastHeartbeatMs = millis();
  CameraProfile reqProfile = server.hasArg("profile") ? parseProfile(server.arg("profile")) : currentProfile;
  int reqQuality = server.hasArg("quality") ? server.arg("quality").toInt() : -1;
  if (server.hasArg("low_light")) {
    String ll = server.arg("low_light");
    lowLightBoostEnabled = (ll == "1" || ll == "true");
  }
  if (server.hasArg("ae")) boundedAeLevel = server.arg("ae").toInt();
  if (server.hasArg("gain_cap")) boundedGainCeiling = server.arg("gain_cap").toInt();
  if (server.hasArg("contrast")) activeContrast = server.arg("contrast").toInt();
  if (server.hasArg("sharpness")) activeSharpness = server.arg("sharpness").toInt();

  if (!switchProfileIfNeeded(reqProfile, reqQuality)) {
    server.send(500, "application/json", "{\"error\":\"Camera config failed\"}");
    return;
  }
  currentState = lowLightBoostEnabled ? STATE_LOW_LIGHT : STATE_READY;
  server.send(200, "application/json", buildStatusJson());
}

void handlePair() {
  if (!isAuthorized()) return;
  lastHeartbeatMs = millis();
  if (server.hasArg("new_token") && server.arg("new_token").length() >= 8) {
    authToken = server.arg("new_token");
    prefs.putString("auth_token", authToken);
  }
  if (server.hasArg("sta_clear") && server.arg("sta_clear") == "1") {
    staProvisioned = false;
    staSsid = "";
    staPass = "";
    prefs.putBool("sta_provisioned", false);
    prefs.remove("sta_ssid");
    prefs.remove("sta_pass");
    WiFi.disconnect(true);
    WiFi.mode(WIFI_AP);
    WiFi.softAP(AP_SSID, AP_PASS, AP_CHANNEL);
    WiFi.setSleep(false);
  }
  if (server.hasArg("ssid") && server.arg("ssid").length() > 0) {
    staProvisioned = true;
    staSsid = server.arg("ssid");
    staPass = server.arg("pass");
    prefs.putBool("sta_provisioned", true);
    prefs.putString("sta_ssid", staSsid);
    prefs.putString("sta_pass", staPass);
    WiFi.mode(WIFI_AP_STA);
    WiFi.softAP(AP_SSID, AP_PASS, AP_CHANNEL);
    WiFi.setSleep(false);
    WiFi.begin(staSsid.c_str(), staPass.c_str());
  }
  server.send(200, "application/json", "{\"paired\":true}");
}

void handleCapture() {
  if (!isAuthorized()) return;
  lastHeartbeatMs = millis();

  CameraProfile reqProfile = currentProfile;
  if (server.hasArg("profile")) {
    reqProfile = parseProfile(server.arg("profile"));
  } else if (server.hasArg("still") && server.arg("still") == "1") {
    reqProfile = PROFILE_READING;
  }

  if (!switchProfileIfNeeded(reqProfile)) {
    server.send(503, "text/plain", "OV3660 unavailable");
    return;
  }

  currentState = STATE_CAPTURING;
  uint32_t t0 = millis();
  camera_fb_t* fb = esp_camera_fb_get();
  if (!fb) {
    currentState = STATE_ERROR;
    server.send(500, "text/plain", "JPEG capture failed");
    return;
  }

  lastCaptureLatencyMs = (uint32_t)(millis() - t0);
  frameSequence++;
  lastFrameBytes = fb->len;
  currentState = lowLightBoostEnabled ? STATE_LOW_LIGHT : STATE_READY;

  server.sendHeader("Cache-Control", "no-store");
  server.sendHeader("X-Profile", profileToString(currentProfile));
  server.sendHeader("X-Resolution", String(fb->width) + "x" + String(fb->height));
  server.sendHeader("X-Frame-Seq", String(frameSequence));
  server.sendHeader("X-Capture-Ms", String(lastCaptureLatencyMs));
  server.sendHeader("X-Camera-State", stateToString(currentState));
  server.send_P(200, "image/jpeg", reinterpret_cast<const char*>(fb->buf), fb->len);
  esp_camera_fb_return(fb);
}

void handleStream() {
  if (!isAuthorized()) return;
  lastHeartbeatMs = millis();
  if (!switchProfileIfNeeded(PROFILE_PERFORMANCE)) {
    server.send(503, "text/plain", "Stream init failed");
    return;
  }

  WiFiClient client = server.client();
  if (!client || !client.connected()) return;

  streamingActive = true;
  currentState = STATE_CAPTURING;
  client.println("HTTP/1.1 200 OK");
  client.println("Content-Type: multipart/x-mixed-replace; boundary=neuroframe");
  client.println("Cache-Control: no-store");
  client.println();

  while (client.connected() && streamingActive &&
         (millis() - lastHeartbeatMs) < HEARTBEAT_STANDBY_TIMEOUT_MS) {
    camera_fb_t* fb = esp_camera_fb_get();
    if (!fb) break;
    frameSequence++;
    lastFrameBytes = fb->len;
    client.printf("--neuroframe\r\nContent-Type: image/jpeg\r\nContent-Length: %u\r\n\r\n",
                  (unsigned)fb->len);
    client.write(fb->buf, fb->len);
    client.print("\r\n");
    esp_camera_fb_return(fb);
    lastHeartbeatMs = millis();
    delay(40);
    yield();
  }
  streamingActive = false;
  currentState = cameraInitialized ? (lowLightBoostEnabled ? STATE_LOW_LIGHT : STATE_READY) : STATE_STANDBY;
}

static void runBootHardwareBench() {
  Serial.println("\n=== DFR1154 Stage 5 Hardware Resolution & Standby Self-Test ===");
  CameraProfile profiles[] = { PROFILE_PERFORMANCE, PROFILE_BALANCED, PROFILE_READING, PROFILE_DETAILED };
  for (int i = 0; i < 4; i++) {
    CameraProfile p = profiles[i];
    if (!switchProfileIfNeeded(p)) {
      Serial.printf("BENCH profile=%s FAILED\n", profileToString(p));
      continue;
    }
    uint32_t t0 = millis();
    camera_fb_t* fb = esp_camera_fb_get();
    uint32_t dt = (uint32_t)(millis() - t0);
    if (fb) {
      Serial.printf("BENCH profile=%s res=%dx%d bytes=%u capture_ms=%u free_psram=%u\n",
                    profileToString(p), fb->width, fb->height,
                    (unsigned)fb->len, (unsigned)dt, ESP.getFreePsram());
      esp_camera_fb_return(fb);
    } else {
      Serial.printf("BENCH profile=%s NULL fb\n", profileToString(p));
    }
  }
  // Verify clean STANDBY buffer release and wake recovery
  enterStandby("bench_sleep_test");
  uint32_t w0 = millis();
  bool woke = switchProfileIfNeeded(PROFILE_BALANCED);
  uint32_t wDt = (uint32_t)(millis() - w0);
  Serial.printf("BENCH standby_wake ok=%d wake_ms=%u state=%s free_psram=%u\n",
                woke ? 1 : 0, (unsigned)wDt, stateToString(currentState), ESP.getFreePsram());
}

void setup() {
  Serial.begin(115200);
  delay(800);

  pinMode(USER_LED_GPIO, OUTPUT);
  digitalWrite(USER_LED_GPIO, LOW);

  prefs.begin("neuroedge_cam", false);
  if (prefs.isKey("auth_token")) authToken = prefs.getString("auth_token", DEFAULT_AUTH_TOKEN);
  staProvisioned = prefs.getBool("sta_provisioned", false);
  if (staProvisioned && prefs.isKey("sta_ssid")) {
    staSsid = prefs.getString("sta_ssid", "");
    staPass = prefs.getString("sta_pass", "");
    if (staSsid.length() == 0) staProvisioned = false;
  }

  const char* headerKeys[] = { "X-NeuroEdge-Token" };
  server.collectHeaders(headerKeys, 1);

  Serial.printf("NeuroEdge Prod Stage 5.2 Boot: chip=%s rev=%d flash=%u psram=%s (%u bytes) sta_prov=%d\n",
                ESP.getChipModel(), ESP.getChipRevision(), ESP.getFlashChipSize(),
                psramFound() ? "YES" : "NO", ESP.getPsramSize(), staProvisioned ? 1 : 0);

  // Boot straight into BALANCED (800x600) for fast standalone availability on battery/charger power.
  initCameraHardware();

  if (staProvisioned && staSsid.length() > 0) {
    WiFi.mode(WIFI_AP_STA);
    WiFi.softAP(AP_SSID, AP_PASS, AP_CHANNEL);
    WiFi.setSleep(false);
    WiFi.begin(staSsid.c_str(), staPass.c_str());

    uint32_t waitStart = millis();
    while (WiFi.status() != WL_CONNECTED && (millis() - waitStart) < 2500) {
      delay(150);
    }
  } else {
    // Pure stable SoftAP mode: eliminates 15s off-channel STA scan drops while still standalone.
    WiFi.mode(WIFI_AP);
    WiFi.softAP(AP_SSID, AP_PASS, AP_CHANNEL);
    WiFi.setSleep(false);
  }

  if (MDNS.begin("neuroedge-cam")) {
    MDNS.addService("http", "tcp", 80);
  }

  server.on("/health", HTTP_GET, handleHealth);
  server.on("/status", HTTP_GET, handleStatus);
  server.on("/capture", HTTP_GET, handleCapture);
  server.on("/stream", HTTP_GET, handleStream);
  server.on("/camera/start", HTTP_POST, handleStart);
  server.on("/camera/stop", HTTP_POST, handleStop);
  server.on("/camera/config", HTTP_POST, handleConfig);
  server.on("/pair", HTTP_POST, handlePair);
  server.begin();

  lastHeartbeatMs = millis();
  Serial.printf("HTTP Production Server READY state=%s ap_ip=%s sta_ip=%s\n",
                stateToString(currentState),
                WiFi.softAPIP().toString().c_str(),
                WiFi.localIP().toString().c_str());
}

void loop() {
  server.handleClient();

  // Auto-enter low-power STANDBY if Android companion disconnects or times out
  if (cameraInitialized && !streamingActive &&
      (millis() - lastHeartbeatMs) > HEARTBEAT_STANDBY_TIMEOUT_MS) {
    enterStandby("heartbeat_timeout");
  }

  if (staProvisioned && staSsid.length() > 0 && WiFi.status() != WL_CONNECTED &&
      !streamingActive && (millis() - lastHeartbeatMs) > 20000UL &&
      (millis() - lastStaAttemptMs) >= STA_RECONNECT_INTERVAL_MS) {
    lastStaAttemptMs = millis();
    WiFi.reconnect();
  }
  delay(2);
}
