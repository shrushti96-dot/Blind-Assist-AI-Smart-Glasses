package com.example.blindassistcompanion.presentation.device

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.rounded.Info
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import com.example.blindassistcompanion.domain.model.CameraSourceType
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import com.example.blindassistcompanion.data.performance.Stage3RuntimeMetrics
import com.example.blindassistcompanion.domain.cloud.CloudGovernancePolicy
import com.example.blindassistcompanion.domain.cloud.CloudQuotaLimits
import com.example.blindassistcompanion.domain.cloud.CloudUsageLedger
import com.example.blindassistcompanion.domain.vision.GemmaModelInfo
import com.example.blindassistcompanion.presentation.dashboard.DashboardUiState
import com.example.blindassistcompanion.presentation.dashboard.DashboardViewModel

/**
 * NeuroEdge V2 Device Status screen backed by CameraRepository.
 * Reports honest disconnected/unavailable telemetry and clearly identifies sample-image test mode.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DeviceStatusScreen(
    viewModel: DashboardViewModel = hiltViewModel(),
    onNavigateToSpeechDiagnostics: () -> Unit = {},
    onNavigateBack: () -> Unit
) {
    val uiState by viewModel.uiState.collectAsState()
    val metrics by viewModel.runtimeMetrics.collectAsState()
    val gemmaInfo by viewModel.gemmaModelInfo.collectAsState()
    val cloudLimits by viewModel.cloudLimits.collectAsState()
    val cloudLedger by viewModel.cloudLedger.collectAsState()
    val gemmaBenchmarkOutput by viewModel.gemmaBenchmarkOutput.collectAsState()
    val isGemmaBenchmarkRunning by viewModel.isGemmaBenchmarkRunning.collectAsState()
    val esp32DiagOutput by viewModel.esp32DiagOutput.collectAsState()
    val isEsp32DiagRunning by viewModel.isEsp32DiagRunning.collectAsState()
    DeviceStatusContent(
        uiState = uiState,
        runtimeMetrics = metrics,
        gemmaModelInfo = gemmaInfo,
        cloudLimits = cloudLimits,
        cloudLedger = cloudLedger,
        gemmaBenchmarkOutput = gemmaBenchmarkOutput,
        isGemmaBenchmarkRunning = isGemmaBenchmarkRunning,
        esp32DiagOutput = esp32DiagOutput,
        isEsp32DiagRunning = isEsp32DiagRunning,
        onToggleSampleMode = viewModel::setSampleTestMode,
        onSelectCameraSource = viewModel::selectCameraSource,
        onConnectCamera = viewModel::connectCamera,
        onDisconnectCamera = viewModel::disconnectCamera,
        onRunEsp32Diagnostic = viewModel::runEsp32FourProfileDiagnostic,
        onRunGemmaBenchmark = { q, isGk -> viewModel.runGemmaBenchmarkTest(q, isGk) },
        onNavigateToSpeechDiagnostics = onNavigateToSpeechDiagnostics,
        onNavigateBack = onNavigateBack
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DeviceStatusContent(
    uiState: DashboardUiState,
    runtimeMetrics: Stage3RuntimeMetrics = Stage3RuntimeMetrics(),
    gemmaModelInfo: GemmaModelInfo = GemmaModelInfo(),
    cloudLimits: CloudQuotaLimits = CloudQuotaLimits(),
    cloudLedger: CloudUsageLedger = CloudUsageLedger(
        CloudGovernancePolicy.currentDayKey(),
        CloudGovernancePolicy.currentMonthKey()
    ),
    gemmaBenchmarkOutput: String = "Not run yet.",
    isGemmaBenchmarkRunning: Boolean = false,
    esp32DiagOutput: String = "Not run yet.",
    isEsp32DiagRunning: Boolean = false,
    onToggleSampleMode: (Boolean) -> Unit,
    onSelectCameraSource: (CameraSourceType) -> Unit = {},
    onConnectCamera: () -> Unit,
    onDisconnectCamera: () -> Unit,
    onRunEsp32Diagnostic: () -> Unit = {},
    onRunGemmaBenchmark: (String, Boolean) -> Unit = { _, _ -> },
    onNavigateToSpeechDiagnostics: () -> Unit = {},
    onNavigateBack: () -> Unit
) {
    Scaffold(
        containerColor = Color(0xFF0B0B0F),
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            text = "Device Status",
                            style = MaterialTheme.typography.titleLarge,
                            color = Color.White,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "ESP32-S3 camera & local AI diagnostics",
                            style = MaterialTheme.typography.bodySmall,
                            color = Color(0xFF7E8494)
                        )
                    }
                },
                navigationIcon = {
                    IconButton(
                        onClick = onNavigateBack,
                        modifier = Modifier.semantics { contentDescription = "Navigate back from device status" }
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = null,
                            tint = Color.White
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Color(0xFF0B0B0F))
            )
        }
    ) { paddingValues ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
                .padding(horizontal = 24.dp, vertical = 16.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            if (uiState.isSampleTestMode) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(Color(0x33FFB74D))
                        .border(1.dp, Color(0x66FFB74D), RoundedCornerShape(14.dp))
                        .padding(14.dp)
                ) {
                    Text(
                        text = "TEST MODE ACTIVE — Using synthetic sample image source. Not connected to live ESP32-S3 hardware.",
                        color = Color(0xFFFFCC80),
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }

            StatusInfoCard(
                title = "Glasses Audio",
                status = uiState.glassesStatusLabel,
                detail = if (uiState.isGlassesConnected) {
                    "Bluetooth audio connected to ${uiState.glassesStatusLabel}."
                } else {
                    "ZOSMIC Bluetooth audio disconnected. Phone speaker fallback ready."
                }
            )
            StatusInfoCard(
                title = "Camera",
                status = uiState.cameraStatusLabel,
                detail = when (uiState.cameraSourceType) {
                    CameraSourceType.PHONE_CAMERAX -> "Redmi rear CameraX development source active on demand."
                    CameraSourceType.SAMPLE_IMAGE -> "Development sample-image source selected."
                    CameraSourceType.ESP32_WIFI -> "DFRobot ESP32-S3 OV3660 local Wi-Fi HTTP camera (${uiState.cameraFpsLabel})."
                }
            )
            StatusInfoCard(
                title = "Camera Metrics",
                status = "${uiState.cameraFpsLabel} · ${uiState.cameraLatencyLabel}",
                detail = "Camera FPS: ${uiState.cameraFpsLabel}\nCamera latency: ${uiState.cameraLatencyLabel}"
            )
            StatusInfoCard(
                title = "Battery",
                status = uiState.batteryLabel,
                detail = "No external wearable battery telemetry is connected."
            )
            StatusInfoCard(
                title = "AI Engine",
                status = uiState.aiEngineLabel,
                detail = "Stage 3 Visual AI: Bundled EfficientDet-Lite0 INT8 + ML Kit OCR v2 (Latin & Devanagari) + Gemma-4-E2B-it (${gemmaModelInfo.status.label})."
            )
            StatusInfoCard(
                title = "Stage 3 Memory, Battery & Thermal",
                status = "${runtimeMetrics.availPhysicalRamMb} MB free · Thermal: ${runtimeMetrics.thermalStatusLabel}",
                detail = buildString {
                    appendLine("Active visual engine: ${runtimeMetrics.activeEngineNote}")
                    appendLine("Current PSS / RSS: ${runtimeMetrics.processPssKb ?: "Unavailable"} KB / ${runtimeMetrics.processRssKb ?: "Unavailable"} KB")
                    appendLine("Peak PSS / RSS: ${runtimeMetrics.peakProcessPssKb ?: "Unavailable"} KB / ${runtimeMetrics.peakProcessRssKb ?: "Unavailable"} KB (Peak Thermal: ${runtimeMetrics.peakThermalStatusLabel})")
                    val batText = runtimeMetrics.batteryPercent?.let { "$it%${if (runtimeMetrics.isBatteryCharging) " (Charging)" else ""}" } ?: "Unavailable"
                    val tempText = runtimeMetrics.batteryTempC?.let { "${String.format("%.1f", it)}°C" } ?: "N/A"
                    val curText = runtimeMetrics.batteryCurrentMa?.let { "$it mA" } ?: "N/A"
                    appendLine("Phone Battery: $batText · Temp: $tempText · Draw: $curText · Session Drain: ${runtimeMetrics.batteryDrainSinceLaunchPct ?: 0}%")
                    appendLine("Measured Camera / YOLO / OCR: ${runtimeMetrics.cameraCaptureMs ?: "N/A"} ms / ${runtimeMetrics.yoloLatencyMs ?: "N/A"} ms / ${runtimeMetrics.ocrLatencyMs ?: "N/A"} ms")
                    append("Gemma Init / Infer / E2E: ${runtimeMetrics.gemmaInitMs ?: "N/A"} ms / ${runtimeMetrics.gemmaInferMs ?: "N/A"} ms / ${runtimeMetrics.endToEndMs ?: "N/A"} ms")
                }
            )
            StatusInfoCard(
                title = "Cost & Cloud Quota Governance",
                status = cloudLimits.operatingMode.label,
                detail = buildString {
                    appendLine("Sarvam Speech Audio (Daily / Monthly): ${cloudLedger.dailySarvamSecondsUsed}s/${cloudLimits.dailySarvamAudioSecondsLimit}s · ${cloudLedger.monthlySarvamSecondsUsed}s/${cloudLimits.monthlySarvamAudioSecondsLimit}s")
                    appendLine("Gemini Vision Calls (Daily / Monthly): ${cloudLedger.dailyGeminiCalls}/${cloudLimits.dailyGeminiCallsLimit} · ${cloudLedger.monthlyGeminiCalls}/${cloudLimits.monthlyGeminiCallsLimit}")
                    append("Saved by Local VAD: ${cloudLedger.blockedVadSilenceCount} silence clips · Dedup/Quota Blocked: ${cloudLedger.blockedDuplicateCount}/${cloudLedger.blockedQuotaCount}")
                }
            )

            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, Color(0xFF2C2C3C), RoundedCornerShape(20.dp)),
                colors = CardDefaults.cardColors(containerColor = Color(0xFF13131D)),
                shape = RoundedCornerShape(20.dp)
            ) {
                Column(
                    modifier = Modifier.padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Sample Image Test Mode",
                                color = Color.White,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = "For development testing only without hardware",
                                color = Color(0xFF7E8494),
                                fontSize = 12.sp
                            )
                        }
                        Switch(
                            checked = uiState.isSampleTestMode,
                            onCheckedChange = onToggleSampleMode,
                            modifier = Modifier.semantics { contentDescription = "Sample image test mode toggle" },
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = Color(0xFF142822),
                                checkedTrackColor = Color(0xFF80B8A8),
                                uncheckedThumbColor = Color(0xFF7E8494),
                                uncheckedTrackColor = Color(0xFF2C2C3C)
                            )
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = { onSelectCameraSource(CameraSourceType.PHONE_CAMERAX) },
                            modifier = Modifier.weight(1f).defaultMinSize(minHeight = 48.dp)
                        ) {
                            Text(
                                text = "Phone Cam",
                                color = if (uiState.cameraSourceType == CameraSourceType.PHONE_CAMERAX) Color(0xFF80B8A8) else Color.White,
                                fontSize = 12.sp
                            )
                        }
                        OutlinedButton(
                            onClick = { onSelectCameraSource(CameraSourceType.ESP32_WIFI) },
                            modifier = Modifier.weight(1f).defaultMinSize(minHeight = 48.dp)
                        ) {
                            Text(
                                text = "ESP32-S3",
                                color = if (uiState.cameraSourceType == CameraSourceType.ESP32_WIFI) Color(0xFF80B8A8) else Color.White,
                                fontSize = 12.sp
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Button(
                            onClick = onConnectCamera,
                            modifier = Modifier
                                .weight(1f)
                                .defaultMinSize(minHeight = 48.dp)
                                .semantics { contentDescription = "Connect camera source" },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = Color(0xFF80B8A8),
                                contentColor = Color(0xFF142822)
                            )
                        ) {
                            Text("Connect", fontWeight = FontWeight.SemiBold)
                        }
                        OutlinedButton(
                            onClick = onDisconnectCamera,
                            modifier = Modifier
                                .weight(1f)
                                .defaultMinSize(minHeight = 48.dp)
                                .semantics { contentDescription = "Disconnect camera source" }
                        ) {
                            Text("Disconnect", color = Color.White)
                        }
                    }

                    OutlinedButton(
                        onClick = onRunEsp32Diagnostic,
                        enabled = !isEsp32DiagRunning,
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp)
                            .semantics { contentDescription = "Verify all 4 ESP32 camera profiles and authentication" }
                    ) {
                        Text(
                            text = if (isEsp32DiagRunning) "Testing 4 Profiles..." else "Test ESP32 4 Profiles & Auth 401",
                            color = Color(0xFF80B8A8)
                        )
                    }
                    if (esp32DiagOutput != "Not run yet.") {
                        Text(
                            text = esp32DiagOutput,
                            color = Color(0xFFB5BAC9),
                            fontSize = 12.sp,
                            lineHeight = 16.sp
                        )
                    }

                    OutlinedButton(
                        onClick = onNavigateToSpeechDiagnostics,
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp)
                            .semantics { contentDescription = "Open speech and audio developer diagnostics" }
                    ) {
                        Text("Open Speech & Audio Diagnostics", color = Color.White)
                    }
                }
            }

            // Stage 4.1 Developer Gemma Benchmark Card (no microphone required)
            val benchPrompts = remember {
                listOf(
                    "Describe my surroundings." to false,
                    "What is in front of me?" to false,
                    "What colour is this object?" to false,
                    "Describe the shirt I am holding." to false,
                    "What pattern does this kurta have?" to false,
                    "Read this handwritten sentence." to false,
                    "What is written on this signboard?" to false,
                    "What else is next to it in the image?" to false,
                    "What is the capital of Maharashtra?" to true
                )
            }
            var promptIndex by remember { mutableIntStateOf(0) }
            val (selectedQuestion, isGk) = benchPrompts[promptIndex]

            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, Color(0xFF2C2C3C), RoundedCornerShape(20.dp)),
                colors = CardDefaults.cardColors(containerColor = Color(0xFF13131D)),
                shape = RoundedCornerShape(20.dp)
            ) {
                Column(
                    modifier = Modifier.padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "Offline Gemma Benchmark (No Mic)",
                        color = Color.White,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "Prompt ${promptIndex + 1}/9 (${if (isGk) "Text-Only GK" else "Fresh Camera Frame"}): \"$selectedQuestion\"",
                        color = Color(0xFF80B8A8),
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        OutlinedButton(
                            onClick = { promptIndex = (promptIndex + 1) % benchPrompts.size },
                            modifier = Modifier.weight(1f).defaultMinSize(minHeight = 48.dp)
                        ) {
                            Text("Next Prompt", color = Color.White, fontSize = 12.sp)
                        }
                        Button(
                            onClick = { onRunGemmaBenchmark(selectedQuestion, isGk) },
                            enabled = !isGemmaBenchmarkRunning,
                            modifier = Modifier.weight(1f).defaultMinSize(minHeight = 48.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = Color(0xFF80B8A8),
                                contentColor = Color(0xFF142822)
                            )
                        ) {
                            Text(
                                text = if (isGemmaBenchmarkRunning) "Running..." else "Run Test",
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 12.sp
                            )
                        }
                    }
                    Text(
                        text = gemmaBenchmarkOutput,
                        color = Color(0xFFB5BAC9),
                        fontSize = 12.sp,
                        lineHeight = 17.sp
                    )
                }
            }
        }
    }
}

@Composable
private fun StatusInfoCard(
    title: String,
    status: String,
    detail: String
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, Color(0xFF2C2C3C), RoundedCornerShape(20.dp))
            .semantics(mergeDescendants = true) { heading() },
        colors = CardDefaults.cardColors(containerColor = Color(0xFF13131D)),
        shape = RoundedCornerShape(20.dp)
    ) {
        Column(modifier = Modifier.padding(20.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = title,
                    color = Color.White,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Info,
                        contentDescription = null,
                        tint = Color(0xFF7E8494),
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = status,
                        color = Color(0xFFFFB74D),
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = detail,
                color = Color(0xFF7E8494),
                fontSize = 13.sp,
                lineHeight = 18.sp
            )
        }
    }
}
