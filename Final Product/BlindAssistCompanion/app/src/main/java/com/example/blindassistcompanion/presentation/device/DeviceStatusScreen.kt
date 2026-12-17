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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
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
    DeviceStatusContent(
        uiState = uiState,
        onToggleSampleMode = viewModel::setSampleTestMode,
        onConnectCamera = viewModel::connectCamera,
        onDisconnectCamera = viewModel::disconnectCamera,
        onNavigateToSpeechDiagnostics = onNavigateToSpeechDiagnostics,
        onNavigateBack = onNavigateBack
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DeviceStatusContent(
    uiState: DashboardUiState,
    onToggleSampleMode: (Boolean) -> Unit,
    onConnectCamera: () -> Unit,
    onDisconnectCamera: () -> Unit,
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
                detail = if (uiState.isSampleTestMode) {
                    "Development sample-image source selected."
                } else {
                    "DFRobot ESP32-S3 OV3660 local Wi-Fi transport pending integration."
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
                detail = "On-device vision/speech models pending Stage 4–6 benchmarking. Face recognition model pending Stage 5."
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
