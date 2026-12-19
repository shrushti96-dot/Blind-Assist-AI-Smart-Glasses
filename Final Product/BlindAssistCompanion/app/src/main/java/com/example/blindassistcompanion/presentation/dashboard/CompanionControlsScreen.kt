package com.example.blindassistcompanion.presentation.dashboard

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.CenterFocusWeak
import androidx.compose.material.icons.outlined.Devices
import androidx.compose.material.icons.outlined.Group
import androidx.compose.material.icons.outlined.NearMe
import androidx.compose.material.icons.outlined.PhoneInTalk
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.rounded.CropFree
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.hilt.navigation.compose.hiltViewModel
import com.example.blindassistcompanion.domain.model.CameraConnectionState
import com.example.blindassistcompanion.domain.vision.GemmaModelStatus

private val CompBackground = Color(0xFF0B0B0F)
private val CompCardBg = Color(0xFF13131D)
private val CompCardBorder = Color(0xFF232433)
private val CompTeal = Color(0xFF80B8A8)
private val CompOnTeal = Color(0xFF142822)
private val CompMuted = Color(0xFFB5BAC9)
private val CompEmergencyRed = Color(0xFF9E2A35)

/**
 * Secondary Companion Controls screen holding manual assistive tools, My People,
 * device connections, settings, Emergency SOS, diagnostics, and team credits
 * so the primary Assistive Home stays distraction-free for blind users.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CompanionControlsScreen(
    viewModel: DashboardViewModel = hiltViewModel(),
    onNavigateToDeviceStatus: () -> Unit,
    onNavigateToSettings: () -> Unit,
    onNavigateToSpeechDiagnostics: () -> Unit,
    onNavigateToMyPeople: () -> Unit,
    onNavigateToSos: (Boolean) -> Unit,
    onNavigateBack: () -> Unit
) {
    val uiState by viewModel.uiState.collectAsState()
    val gemmaInfo by viewModel.gemmaModelInfo.collectAsState()
    val isObstacleMonitoring by viewModel.isObstacleMonitoring.collectAsState()
    val context = LocalContext.current

    val readTextCameraPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {
        viewModel.announceReadTextStatus()
    }

    val obstacleCameraPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {
        viewModel.announceObstacleAlertsStatus()
    }

    val capabilityModeLabel = when {
        uiState.modeStatus.name == "ONLINE_MODE" && (uiState.isSarvamSttConfigured || uiState.aiEngineLabel.contains("Gemini")) ->
            "Online Hybrid Mode"
        gemmaInfo.status == GemmaModelStatus.READY ->
            "Enhanced Local Mode (Gemma 4 Ready)"
        else ->
            "Essential Local Mode (Offline Ready)"
    }

    Scaffold(
        containerColor = CompBackground,
        topBar = {
            TopAppBar(
                title = {
                    Column(modifier = Modifier.semantics(mergeDescendants = true) { heading() }) {
                        Text(
                            text = "Companion Controls",
                            color = Color.White,
                            fontSize = 20.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = capabilityModeLabel,
                            color = CompTeal,
                            fontSize = 12.sp
                        )
                    }
                },
                navigationIcon = {
                    IconButton(
                        onClick = onNavigateBack,
                        modifier = Modifier.semantics {
                            contentDescription = "Back to main talk microphone"
                        }
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = null,
                            tint = Color.White
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = CompBackground)
            )
        }
    ) { paddingValues ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Connected Devices summary card -> Device Status
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, CompCardBorder, RoundedCornerShape(16.dp))
                    .clip(RoundedCornerShape(16.dp))
                    .clickable(onClick = onNavigateToDeviceStatus)
                    .semantics(mergeDescendants = true) {
                        role = Role.Button
                        contentDescription = "Connected devices. Glasses ${uiState.glassesStatusLabel}. Camera ${uiState.cameraStatusLabel}. Operating mode $capabilityModeLabel. Double tap for details."
                    },
                colors = CardDefaults.cardColors(containerColor = CompCardBg),
                shape = RoundedCornerShape(16.dp)
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Outlined.Devices, contentDescription = null, tint = CompTeal, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(10.dp))
                        Text("Glasses", color = Color.White, fontSize = 14.sp, modifier = Modifier.weight(1f))
                        Text(
                            text = uiState.glassesStatusLabel,
                            color = if (uiState.isGlassesConnected) CompTeal else CompMuted,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Outlined.PhotoCamera, contentDescription = null, tint = CompTeal, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(10.dp))
                        Text("Camera", color = Color.White, fontSize = 14.sp, modifier = Modifier.weight(1f))
                        Text(
                            text = uiState.cameraStatusLabel,
                            color = if (uiState.cameraConnectionState is CameraConnectionState.Connected) CompTeal else CompMuted,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }
            }

            // Primary Tools Grid (2 x 2)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                CompanionToolCard(
                    title = if (isObstacleMonitoring) "Alerts Active" else "Obstacle alerts",
                    contentDescriptionText = if (isObstacleMonitoring) {
                        "Obstacle alerts currently active. Double tap to stop hazard alerts."
                    } else {
                        "Obstacle alerts. Starts local camera hazard detection."
                    },
                    icon = Icons.Outlined.CenterFocusWeak,
                    modifier = Modifier.weight(1f),
                    onClick = {
                        val granted = ContextCompat.checkSelfPermission(
                            context,
                            Manifest.permission.CAMERA
                        ) == PackageManager.PERMISSION_GRANTED
                        if (granted) {
                            viewModel.announceObstacleAlertsStatus()
                        } else {
                            obstacleCameraPermissionLauncher.launch(Manifest.permission.CAMERA)
                        }
                    }
                )
                CompanionToolCard(
                    title = "Read text",
                    contentDescriptionText = "Read text. Captures fresh image and reads printed text naturally.",
                    icon = Icons.Rounded.CropFree,
                    modifier = Modifier.weight(1f),
                    onClick = {
                        val granted = ContextCompat.checkSelfPermission(
                            context,
                            Manifest.permission.CAMERA
                        ) == PackageManager.PERMISSION_GRANTED
                        if (granted) {
                            viewModel.announceReadTextStatus()
                        } else {
                            readTextCameraPermissionLauncher.launch(Manifest.permission.CAMERA)
                        }
                    }
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                CompanionToolCard(
                    title = "Navigation",
                    contentDescriptionText = "Navigation. Launches walking directions to saved Home or announces setup.",
                    icon = Icons.Outlined.NearMe,
                    modifier = Modifier.weight(1f),
                    onClick = viewModel::navigateHomeOrGuide
                )
                CompanionToolCard(
                    title = "My People",
                    contentDescriptionText = "My People. Manage enrolled family members, emergency contacts, and recognition data.",
                    icon = Icons.Outlined.Group,
                    modifier = Modifier.weight(1f),
                    onClick = onNavigateToMyPeople
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                CompanionToolCard(
                    title = "Saved Addresses & Settings",
                    contentDescriptionText = "Settings and saved addresses. Configure language fallback, Gemma model, voice speed, and saved places.",
                    icon = Icons.Outlined.Settings,
                    modifier = Modifier.weight(1f),
                    onClick = onNavigateToSettings
                )
                CompanionToolCard(
                    title = "Connected Devices",
                    contentDescriptionText = "Connected devices and AI diagnostics. Inspect ESP32-S3, Phone Camera, RAM, and battery.",
                    icon = Icons.Outlined.Devices,
                    modifier = Modifier.weight(1f),
                    onClick = onNavigateToDeviceStatus
                )
            }

            OutlinedButton(
                onClick = onNavigateToSpeechDiagnostics,
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .semantics { contentDescription = "Developer speech and audio diagnostics" },
                shape = RoundedCornerShape(14.dp)
            ) {
                Icon(Icons.Outlined.Tune, contentDescription = null, tint = CompTeal, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text("Developer Speech & Audio Diagnostics", color = Color.White, fontSize = 14.sp)
            }

            Button(
                onClick = { onNavigateToSos(false) },
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 52.dp)
                    .semantics {
                        role = Role.Button
                        contentDescription = "Emergency SOS. Opens emergency dispatch and contacts."
                    },
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = CompEmergencyRed,
                    contentColor = Color.White
                )
            ) {
                Icon(Icons.Outlined.PhoneInTalk, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text("Emergency SOS", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            }

            // Team Credits preserved
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp, bottom = 12.dp)
                    .semantics(mergeDescendants = true) {
                        contentDescription = "About Team NeuroEdge: Samarth Kale, Shrushti Shinde, Shrikant Kudale."
                    },
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                HorizontalDivider(color = CompCardBorder, thickness = 0.6.dp, modifier = Modifier.padding(bottom = 8.dp))
                Text(
                    text = "Developed by Team NeuroEdge",
                    color = CompTeal,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    textAlign = TextAlign.Center
                )
                Text(
                    text = "Samarth Kale  •  Shrushti Shinde  •  Shrikant Kudale",
                    color = Color.White,
                    fontSize = 12.sp,
                    textAlign = TextAlign.Center
                )
            }
        }
    }
}

@Composable
private fun CompanionToolCard(
    title: String,
    contentDescriptionText: String,
    icon: ImageVector,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Card(
        modifier = modifier
            .defaultMinSize(minHeight = 82.dp)
            .border(1.dp, CompCardBorder, RoundedCornerShape(16.dp))
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .semantics(mergeDescendants = true) {
                role = Role.Button
                contentDescription = contentDescriptionText
            },
        colors = CardDefaults.cardColors(containerColor = CompCardBg),
        shape = RoundedCornerShape(16.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 14.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Icon(icon, contentDescription = null, tint = CompTeal, modifier = Modifier.size(22.dp))
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = title,
                color = Color.White,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
