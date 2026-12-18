package com.example.blindassistcompanion.presentation.dashboard

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.outlined.CenterFocusWeak
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.NearMe
import androidx.compose.material.icons.outlined.PhoneInTalk
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.CropFree
import androidx.compose.material.icons.rounded.Error
import androidx.compose.material.icons.rounded.Hearing
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.blindassistcompanion.domain.assistant.AssistantSessionState
import com.example.blindassistcompanion.domain.model.CameraConnectionState
import com.example.blindassistcompanion.domain.scene.SceneDescriptionState
import com.example.blindassistcompanion.domain.speech.NormalAssistantStatus
import com.example.blindassistcompanion.domain.speech.SupportedTtsLocale

private val AssistiveBackground = Color(0xFF0B0B0F)
private val AssistiveCardBg = Color(0xFF13131D)
private val AssistiveCardBorder = Color(0xFF232433)
private val AssistiveSecondaryBg = Color(0xFF222430)
private val AssistiveTealAccent = Color(0xFF80B8A8)
private val AssistiveOnTealText = Color(0xFF142822)
private val AssistiveMutedText = Color(0xFFB5BAC9)
private val AssistiveWarningAmber = Color(0xFFFFCC80)
private val AssistiveEmergencyRed = Color(0xFF9E2A35)

@Composable
fun DashboardScreen(
    viewModel: DashboardViewModel = hiltViewModel(),
    onNavigateToDeviceStatus: () -> Unit,
    onNavigateToSpeechDiagnostics: () -> Unit = {},
    onNavigateToSettings: () -> Unit,
    onNavigateToAssistant: () -> Unit = {},
    onNavigateToFaces: () -> Unit = {},
    onNavigateToSos: (Boolean) -> Unit
) {
    val uiState by viewModel.uiState.collectAsState()
    val sceneState by viewModel.sceneState.collectAsState()
    val isObstacleMonitoring by viewModel.isObstacleMonitoring.collectAsState()
    val lifecycleOwner = LocalLifecycleOwner.current
    val context = LocalContext.current

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.refreshConnectivityAndModels()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val permissionsLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { permissions ->
        val recordAudioGranted = permissions[Manifest.permission.RECORD_AUDIO] ?: false
        if (recordAudioGranted) {
            viewModel.refreshConnectivityAndModels()
            viewModel.askAiAssistant(
                onNavigateToDeviceStatus = onNavigateToDeviceStatus,
                onNavigateToSettings = onNavigateToSettings,
                onNavigateToConfirmSos = { onNavigateToSos(true) }
            )
        }
    }

    val readTextCameraPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            viewModel.announceReadTextStatus()
        } else {
            viewModel.announceReadTextStatus()
        }
    }

    val obstacleCameraPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { _ ->
        viewModel.announceObstacleAlertsStatus()
    }

    fun requestMicAndStartAssistant() {
        val isActiveSession = uiState.sessionState == AssistantSessionState.LISTENING ||
            uiState.sessionState == AssistantSessionState.PROCESSING ||
            uiState.sessionState == AssistantSessionState.SPEAKING
        if (isActiveSession) {
            viewModel.stopOrCancelAssistant()
            return
        }
        val micGranted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        if (micGranted) {
            viewModel.askAiAssistant(
                onNavigateToDeviceStatus = onNavigateToDeviceStatus,
                onNavigateToSettings = onNavigateToSettings,
                onNavigateToConfirmSos = { onNavigateToSos(true) }
            )
            return
        }
        val perms = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            arrayOf(
                Manifest.permission.RECORD_AUDIO,
                Manifest.permission.CAMERA,
                Manifest.permission.BLUETOOTH_CONNECT
            )
        } else {
            arrayOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.CAMERA)
        }
        permissionsLauncher.launch(perms)
    }

    val isListening = uiState.sessionState == AssistantSessionState.LISTENING
    val isProcessing = uiState.sessionState == AssistantSessionState.PROCESSING
    val isSpeaking = uiState.sessionState == AssistantSessionState.SPEAKING
    val isSessionActive = isListening || isProcessing || isSpeaking

    val primaryStatusLabel = when {
        isListening -> "Listening..."
        isProcessing -> "Processing..."
        isSpeaking -> "Speaking..."
        uiState.sessionState == AssistantSessionState.ERROR -> "Try speaking again"
        uiState.sessionState == AssistantSessionState.STOPPED -> "Stopped"
        uiState.assistantStatus == NormalAssistantStatus.ONE_TIME_SETUP_REQUIRED &&
            uiState.sessionState == AssistantSessionState.IDLE -> "Setup required"
        uiState.sessionState == AssistantSessionState.IDLE -> "Speech unavailable"
        else -> "Ready to assist"
    }

    val instructionLabel = when {
        isSessionActive -> "Tap to stop"
        uiState.sessionState == AssistantSessionState.IDLE &&
            uiState.assistantStatus == NormalAssistantStatus.ONE_TIME_SETUP_REQUIRED ->
            "Open Settings for offline speech setup"
        else -> "Tap to start"
    }

    Scaffold(
        containerColor = AssistiveBackground
    ) { paddingValues ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(9.dp)
            ) {
                // 1 & 2. Title + Subtitle
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .semantics(mergeDescendants = true) { heading() }
                ) {
                    Text(
                        text = "NeuroEdge",
                        color = Color.White,
                        fontSize = 23.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "Assistive Companion V2",
                        color = AssistiveTealAccent,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Normal,
                        modifier = Modifier.padding(top = 1.dp)
                    )
                }

                // 3. Compact Automatic Language Status Indicator (manual fallback inside Settings)
                CompactAutoLanguageBadge(
                    autoDetectEnabled = uiState.autoDetectLanguage,
                    detectedLocale = uiState.detectedLocale,
                    fallbackLocale = uiState.selectedLocale,
                    onClick = onNavigateToSettings
                )

                // 4. Compact Glasses & Camera Connection Card (opens Device Status)
                CompactDeviceConnectionCard(
                    glassesLabel = if (uiState.isGlassesConnected) "Connected" else "Disconnected",
                    glassesConnected = uiState.isGlassesConnected,
                    cameraLabel = uiState.cameraStatusLabel,
                    cameraConnected = uiState.cameraConnectionState is CameraConnectionState.Connected,
                    isSampleTestMode = uiState.isSampleTestMode,
                    onClick = onNavigateToDeviceStatus
                )

                // Contextual Voice SOS Confirmation
                if (uiState.pendingEmergencyConfirmation) {
                    VoiceEmergencyConfirmationBanner(
                        onConfirmSos = {
                            viewModel.confirmVoiceEmergency()
                            onNavigateToSos(true)
                        },
                        onCancelSos = { viewModel.dismissEmergencyConfirmation() }
                    )
                }

                // 5, 6, 7. Status + Large Circular AI Assistant Mic Button + Instruction
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 2.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = primaryStatusLabel,
                        color = Color.White,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
                    )

                    CircularAssistantMicButton(
                        isActive = isSessionActive,
                        isListening = isListening,
                        isSpeaking = isSpeaking,
                        isProcessing = isProcessing,
                        onClick = ::requestMicAndStartAssistant
                    )

                    Text(
                        text = instructionLabel,
                        color = if (isSessionActive) AssistiveTealAccent else AssistiveMutedText,
                        fontSize = 13.sp,
                        textAlign = TextAlign.Center
                    )

                    if (isSpeaking || (!isSessionActive && !uiState.lastResponseText.isNullOrBlank() &&
                            uiState.sessionState != AssistantSessionState.READY)
                    ) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            if (isSpeaking) {
                                OutlinedButton(
                                    onClick = viewModel::stopSpeakingOnly,
                                    modifier = Modifier
                                        .defaultMinSize(minHeight = 48.dp)
                                        .semantics { contentDescription = "Stop speaking audio" },
                                    shape = RoundedCornerShape(12.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Stop,
                                        contentDescription = null,
                                        tint = Color.White,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Stop Audio", color = Color.White, fontSize = 13.sp)
                                }
                            } else if (!uiState.lastResponseText.isNullOrBlank()) {
                                OutlinedButton(
                                    onClick = viewModel::repeatLastResponse,
                                    modifier = Modifier
                                        .defaultMinSize(minHeight = 48.dp)
                                        .semantics { contentDescription = "Repeat last response" },
                                    shape = RoundedCornerShape(12.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Hearing,
                                        contentDescription = null,
                                        tint = AssistiveTealAccent,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Repeat", color = Color.White, fontSize = 13.sp)
                                }
                            }
                        }
                    }
                }

                // 8. Compact 2 x 2 Feature Grid: Obstacle alerts, Read text, Navigation, Settings
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        CompactGridFeatureCard(
                            title = if (isObstacleMonitoring) "Alerts Active" else "Obstacle alerts",
                            accessibilityHint = if (isObstacleMonitoring) {
                                "Obstacle alerts currently active. Double tap to stop continuous detection."
                            } else {
                                "Obstacle alerts. Starts local camera obstacle detection."
                            },
                            icon = Icons.Outlined.CenterFocusWeak,
                            modifier = Modifier.weight(1f),
                            onClick = {
                                val camGranted = ContextCompat.checkSelfPermission(
                                    context,
                                    Manifest.permission.CAMERA
                                ) == PackageManager.PERMISSION_GRANTED
                                if (camGranted) {
                                    viewModel.announceObstacleAlertsStatus()
                                } else {
                                    obstacleCameraPermissionLauncher.launch(Manifest.permission.CAMERA)
                                }
                            }
                        )
                        CompactGridFeatureCard(
                            title = "Read text",
                            accessibilityHint = "Read text. Captures fresh high resolution image and reads visible text naturally.",
                            icon = Icons.Rounded.CropFree,
                            modifier = Modifier.weight(1f),
                            onClick = {
                                val camGranted = ContextCompat.checkSelfPermission(
                                    context,
                                    Manifest.permission.CAMERA
                                ) == PackageManager.PERMISSION_GRANTED
                                if (camGranted) {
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
                        CompactGridFeatureCard(
                            title = "Navigation",
                            accessibilityHint = "Navigation. Starts walking directions to saved Home or announces setup.",
                            icon = Icons.Outlined.NearMe,
                            modifier = Modifier.weight(1f),
                            onClick = viewModel::navigateHomeOrGuide
                        )
                        CompactGridFeatureCard(
                            title = "Settings",
                            accessibilityHint = "Settings. Saved places, language fallback, emergency contacts, and audio setup.",
                            icon = Icons.Outlined.Settings,
                            modifier = Modifier.weight(1f),
                            onClick = onNavigateToSettings
                        )
                    }
                }

                // 9. Full-width Muted Red Emergency SOS Button
                Button(
                    onClick = { onNavigateToSos(false) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .semantics {
                            role = Role.Button
                            contentDescription = "Emergency SOS. Opens emergency contacts and alert actions."
                        },
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = AssistiveEmergencyRed,
                        contentColor = Color.White
                    )
                ) {
                    Icon(
                        imageVector = Icons.Outlined.PhoneInTalk,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "Emergency SOS",
                        color = Color.White,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }

                // 10. Compact Team NeuroEdge Credits Footer (fully visible on standard viewport)
                TeamCreditsFooter()
            }

            if (sceneState !is SceneDescriptionState.Idle) {
                SceneDescriptionOverlay(
                    sceneState = sceneState,
                    onStopOrCancel = viewModel::stopOrCancelAssistant,
                    onDismiss = viewModel::resetSceneState
                )
            }
        }
    }
}

@Composable
private fun CompactAutoLanguageBadge(
    autoDetectEnabled: Boolean,
    detectedLocale: SupportedTtsLocale,
    fallbackLocale: SupportedTtsLocale,
    onClick: () -> Unit
) {
    val activeShort = when (if (autoDetectEnabled) detectedLocale else fallbackLocale) {
        SupportedTtsLocale.EN_IN -> "English"
        SupportedTtsLocale.HI_IN -> "हिंदी"
        SupportedTtsLocale.MR_IN -> "मराठी"
    }
    val text = if (autoDetectEnabled) {
        "Automatic Language · $activeShort"
    } else {
        "Manual Language · $activeShort"
    }

    Box(
        modifier = Modifier.fillMaxWidth(),
        contentAlignment = Alignment.Center
    ) {
        Row(
            modifier = Modifier
                .defaultMinSize(minHeight = 48.dp)
                .clip(RoundedCornerShape(22.dp))
                .clickable(onClick = onClick)
                .semantics {
                    role = Role.Button
                    contentDescription = "$text. Double tap to configure language preference in Settings."
                },
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(20.dp))
                    .background(AssistiveSecondaryBg)
                    .border(0.75.dp, Color(0xFF3A3D4E), RoundedCornerShape(20.dp))
                    .padding(horizontal = 14.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Outlined.Language,
                    contentDescription = null,
                    tint = AssistiveTealAccent,
                    modifier = Modifier.size(16.dp)
                )
                Text(
                    text = text,
                    color = Color.White,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun CompactDeviceConnectionCard(
    glassesLabel: String,
    glassesConnected: Boolean,
    cameraLabel: String,
    cameraConnected: Boolean,
    isSampleTestMode: Boolean,
    onClick: () -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, AssistiveCardBorder, RoundedCornerShape(14.dp))
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .semantics(mergeDescendants = true) {
                role = Role.Button
                contentDescription = "Device status. Glasses $glassesLabel. Camera $cameraLabel. Tap for full status."
            },
        colors = CardDefaults.cardColors(containerColor = AssistiveCardBg),
        shape = RoundedCornerShape(14.dp)
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(7.dp)
        ) {
            if (isSampleTestMode) {
                Text(
                    text = "TEST SAMPLE MODE",
                    color = AssistiveWarningAmber,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                GlassesGlyphIcon(
                    tint = AssistiveTealAccent,
                    modifier = Modifier.size(17.dp)
                )
                Spacer(modifier = Modifier.width(10.dp))
                Text(
                    text = "Glasses",
                    color = Color.White,
                    fontSize = 14.sp,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    text = glassesLabel,
                    color = if (glassesConnected) AssistiveTealAccent else Color(0xFFD5D9E4),
                    fontSize = 14.sp,
                    fontWeight = if (glassesConnected) FontWeight.SemiBold else FontWeight.Normal
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Outlined.PhotoCamera,
                    contentDescription = null,
                    tint = AssistiveTealAccent,
                    modifier = Modifier.size(17.dp)
                )
                Spacer(modifier = Modifier.width(10.dp))
                Text(
                    text = "Camera",
                    color = Color.White,
                    fontSize = 14.sp,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    text = cameraLabel,
                    color = if (cameraConnected) AssistiveTealAccent else Color(0xFFD5D9E4),
                    fontSize = 14.sp,
                    fontWeight = if (cameraConnected) FontWeight.SemiBold else FontWeight.Normal
                )
            }
        }
    }
}

@Composable
private fun GlassesGlyphIcon(
    tint: Color,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        val stroke = Stroke(width = 1.6.dp.toPx(), cap = StrokeCap.Round)
        val radius = size.height * 0.24f
        val cy = size.height * 0.56f
        val leftCx = size.width * 0.25f
        val rightCx = size.width * 0.75f
        drawCircle(color = tint, radius = radius, center = Offset(leftCx, cy), style = stroke)
        drawCircle(color = tint, radius = radius, center = Offset(rightCx, cy), style = stroke)
        drawLine(
            color = tint,
            start = Offset(leftCx + radius, cy),
            end = Offset(rightCx - radius, cy),
            strokeWidth = stroke.width,
            cap = StrokeCap.Round
        )
        drawLine(
            color = tint,
            start = Offset(leftCx - radius * 0.8f, cy - radius * 0.6f),
            end = Offset(size.width * 0.14f, size.height * 0.24f),
            strokeWidth = stroke.width,
            cap = StrokeCap.Round
        )
        drawLine(
            color = tint,
            start = Offset(rightCx + radius * 0.8f, cy - radius * 0.6f),
            end = Offset(size.width * 0.86f, size.height * 0.24f),
            strokeWidth = stroke.width,
            cap = StrokeCap.Round
        )
    }
}

@Composable
private fun CircularAssistantMicButton(
    isActive: Boolean,
    isListening: Boolean,
    isSpeaking: Boolean,
    isProcessing: Boolean,
    onClick: () -> Unit
) {
    val label = when {
        isListening -> "Stop"
        isSpeaking -> "Stop Audio"
        isProcessing -> "Cancel"
        else -> "AI Assistant"
    }
    val icon = if (isActive) Icons.Rounded.Stop else Icons.Outlined.Mic
    val a11yState = when {
        isListening -> "Listening"
        isProcessing -> "Processing"
        isSpeaking -> "Speaking"
        else -> "Ready"
    }

    Surface(
        modifier = Modifier
            .size(112.dp)
            .clip(CircleShape)
            .clickable(onClick = onClick)
            .semantics {
                role = Role.Button
                contentDescription = if (isActive) {
                    "AI Assistant microphone active. Double tap to stop."
                } else {
                    "AI Assistant microphone. Double tap to start listening."
                }
                stateDescription = a11yState
            },
        shape = CircleShape,
        color = AssistiveTealAccent,
        contentColor = AssistiveOnTealText
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = AssistiveOnTealText,
                modifier = Modifier.size(28.dp)
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = label,
                color = AssistiveOnTealText,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun CompactGridFeatureCard(
    title: String,
    accessibilityHint: String,
    icon: ImageVector,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Card(
        modifier = modifier
            .defaultMinSize(minHeight = 72.dp)
            .border(1.dp, AssistiveCardBorder, RoundedCornerShape(14.dp))
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .semantics(mergeDescendants = true) {
                role = Role.Button
                contentDescription = accessibilityHint
            },
        colors = CardDefaults.cardColors(containerColor = AssistiveCardBg),
        shape = RoundedCornerShape(14.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 11.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = AssistiveTealAccent,
                modifier = Modifier.size(21.dp)
            )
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

@Composable
private fun VoiceEmergencyConfirmationBanner(
    onConfirmSos: () -> Unit,
    onCancelSos: () -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, AssistiveEmergencyRed, RoundedCornerShape(14.dp))
            .semantics { liveRegion = LiveRegionMode.Assertive },
        colors = CardDefaults.cardColors(containerColor = Color(0xFF281216)),
        shape = RoundedCornerShape(14.dp)
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = "Confirm Emergency SOS?",
                color = Color.White,
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = onConfirmSos,
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = 48.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = AssistiveEmergencyRed,
                        contentColor = Color.White
                    )
                ) {
                    Text("Confirm SOS", fontWeight = FontWeight.Bold)
                }
                OutlinedButton(
                    onClick = onCancelSos,
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = 48.dp)
                ) {
                    Text("Cancel", color = Color.White)
                }
            }
        }
    }
}

@Composable
private fun TeamCreditsFooter() {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 2.dp)
            .semantics(mergeDescendants = true) {
                contentDescription = "Developed by Team NeuroEdge: Samarth Kale, Shrushti Shinde, Shrikant Kudale."
            },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(1.dp)
    ) {
        HorizontalDivider(
            color = AssistiveCardBorder,
            thickness = 0.6.dp,
            modifier = Modifier.padding(bottom = 5.dp)
        )
        Text(
            text = "Developed by Team NeuroEdge",
            color = AssistiveTealAccent,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            textAlign = TextAlign.Center
        )
        Text(
            text = "Samarth Kale  •  Shrushti Shinde  •  Shrikant Kudale",
            color = Color.White,
            fontSize = 11.sp,
            textAlign = TextAlign.Center
        )
    }
}

@Composable
fun SceneDescriptionOverlay(
    sceneState: SceneDescriptionState,
    onStopOrCancel: () -> Unit = {},
    onDismiss: () -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0x88000000))
            .clickable(enabled = sceneState is SceneDescriptionState.Success || sceneState is SceneDescriptionState.Error) {
                onDismiss()
            }
            .semantics { liveRegion = LiveRegionMode.Polite },
        contentAlignment = Alignment.BottomCenter
    ) {
        Card(
            modifier = Modifier
                .padding(20.dp)
                .fillMaxWidth()
                .border(1.dp, AssistiveCardBorder, RoundedCornerShape(24.dp)),
            colors = CardDefaults.cardColors(containerColor = Color(0xF0161622)),
            shape = RoundedCornerShape(24.dp)
        ) {
            Column(
                modifier = Modifier.padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                when (sceneState) {
                    is SceneDescriptionState.Listening -> {
                        Icon(Icons.Outlined.Mic, contentDescription = null, tint = AssistiveTealAccent, modifier = Modifier.size(48.dp))
                        Spacer(modifier = Modifier.height(12.dp))
                        Text("Listening...", color = Color.White, fontWeight = FontWeight.Medium)
                        Spacer(modifier = Modifier.height(14.dp))
                        Button(
                            onClick = onStopOrCancel,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .semantics { contentDescription = "Stop listening" },
                            colors = ButtonDefaults.buttonColors(containerColor = AssistiveEmergencyRed, contentColor = Color.White)
                        ) {
                            Text("Stop Listening", fontWeight = FontWeight.SemiBold)
                        }
                    }
                    is SceneDescriptionState.ConnectingToCamera,
                    is SceneDescriptionState.FetchingImage,
                    is SceneDescriptionState.AnalyzingScene -> {
                        CircularProgressIndicator(color = AssistiveTealAccent)
                        Spacer(modifier = Modifier.height(12.dp))
                        Text("Processing...", color = Color.White, fontWeight = FontWeight.Medium)
                        Spacer(modifier = Modifier.height(14.dp))
                        OutlinedButton(
                            onClick = onStopOrCancel,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .semantics { contentDescription = "Cancel processing" }
                        ) {
                            Text("Cancel", color = Color.White)
                        }
                    }
                    is SceneDescriptionState.Speaking -> {
                        Icon(Icons.AutoMirrored.Rounded.VolumeUp, contentDescription = null, tint = AssistiveTealAccent, modifier = Modifier.size(48.dp))
                        Spacer(modifier = Modifier.height(12.dp))
                        Text("Speaking response...", color = Color.White, fontWeight = FontWeight.Medium)
                        Spacer(modifier = Modifier.height(14.dp))
                        OutlinedButton(
                            onClick = onStopOrCancel,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .semantics { contentDescription = "Stop audio" }
                        ) {
                            Text("Stop Audio", color = Color.White)
                        }
                    }
                    is SceneDescriptionState.Success -> {
                        Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = AssistiveTealAccent, modifier = Modifier.size(48.dp))
                        Spacer(modifier = Modifier.height(12.dp))
                        Text(sceneState.description, color = Color.White, fontSize = 15.sp, lineHeight = 22.sp)
                        Spacer(modifier = Modifier.height(16.dp))
                        Button(
                            onClick = onDismiss,
                            modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = AssistiveTealAccent, contentColor = AssistiveOnTealText)
                        ) {
                            Text("Dismiss", fontWeight = FontWeight.Bold)
                        }
                    }
                    is SceneDescriptionState.Error -> {
                        Icon(Icons.Rounded.Error, contentDescription = null, tint = AssistiveEmergencyRed, modifier = Modifier.size(48.dp))
                        Spacer(modifier = Modifier.height(12.dp))
                        Text(sceneState.message, color = Color.White, fontSize = 15.sp)
                        Spacer(modifier = Modifier.height(16.dp))
                        Button(
                            onClick = onDismiss,
                            modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = AssistiveSecondaryBg, contentColor = Color.White)
                        ) {
                            Text("Dismiss")
                        }
                    }
                    else -> {}
                }
            }
        }
    }
}
