package com.example.blindassistcompanion.presentation.dashboard

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Error
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.Hearing
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Sensors
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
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
private val AssistiveCardBorder = Color(0xFF2C2C3C)
private val AssistiveSecondaryBg = Color(0xFF2B2E42)
private val AssistiveTealAccent = Color(0xFF80B8A8)
private val AssistiveOnTealText = Color(0xFF142822)
private val AssistiveMutedText = Color(0xFFB5BAC9)
private val AssistiveWarningAmber = Color(0xFFFFCC80)
private val AssistiveEmergencyRed = Color(0xFFD32F2F)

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
    val lifecycleOwner = LocalLifecycleOwner.current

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
            viewModel.askAiAssistant(onNavigateToDeviceStatus)
        }
    }

    fun requestMicAndStartAssistant() {
        val isActiveSession = uiState.sessionState == AssistantSessionState.LISTENING ||
            uiState.sessionState == AssistantSessionState.PROCESSING ||
            uiState.sessionState == AssistantSessionState.SPEAKING
        if (isActiveSession) {
            viewModel.stopOrCancelAssistant()
            return
        }
        val perms = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            arrayOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.BLUETOOTH_CONNECT)
        } else {
            arrayOf(Manifest.permission.RECORD_AUDIO)
        }
        permissionsLauncher.launch(perms)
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
                    .padding(horizontal = 20.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                // 1. Accessible App Header + Live Hardware Summary
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .semantics(mergeDescendants = true) { heading() }
                ) {
                    Text(
                        text = "NeuroEdge Assist",
                        color = Color.White,
                        fontSize = 26.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "${uiState.assistantStatus.label} · ${uiState.modeStatus.label}",
                        color = AssistiveTealAccent,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(top = 4.dp)
                    )
                }

                // 2. Honest Hardware Status Strip (Camera & Glasses only — zero dev telemetry)
                AssistiveConnectionSummaryCard(uiState = uiState)

                // 3. Emergency Confirmation Prompt (when triggered via voice command)
                if (uiState.pendingEmergencyConfirmation) {
                    VoiceEmergencyConfirmationCard(
                        onConfirmSos = {
                            viewModel.confirmVoiceEmergency()
                            onNavigateToSos(true)
                        },
                        onCancelSos = { viewModel.dismissEmergencyConfirmation() }
                    )
                }

                // 4. Primary Control: Large Central AI Assistant Microphone
                AssistiveMicrophoneCard(
                    uiState = uiState,
                    onMicClick = ::requestMicAndStartAssistant,
                    onSelectLocale = viewModel::setPreferredLanguage,
                    onToggleConversationMode = viewModel::setConversationMode,
                    onRunOneTimeSetup = viewModel::runOneTimeOfflineSetup,
                    onRepeatLast = viewModel::repeatLastResponse,
                    onStopAudio = viewModel::stopOrCancelAssistant
                )

                // 5. Primary Assistive Destinations (all >= 56dp, large font safe)
                Text(
                    text = "ASSISTIVE ACTIONS",
                    color = AssistiveMutedText,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.2.sp,
                    modifier = Modifier.semantics { heading() }
                )

                AssistiveActionTile(
                    title = "Obstacle Alerts",
                    subtitle = "Detector pending Stage 4 camera integration",
                    icon = Icons.Rounded.Sensors,
                    accentColor = AssistiveTealAccent,
                    onClick = viewModel::announceObstacleAlertsStatus
                )

                AssistiveActionTile(
                    title = "Read Text",
                    subtitle = "Offline text reading pending OCR integration",
                    icon = Icons.Rounded.Description,
                    accentColor = AssistiveTealAccent,
                    onClick = viewModel::announceReadTextStatus
                )

                AssistiveActionTile(
                    title = "Device Status",
                    subtitle = "Camera: ${uiState.cameraStatusLabel} · Glasses: ${uiState.glassesStatusLabel}",
                    icon = Icons.Rounded.Memory,
                    accentColor = AssistiveWarningAmber,
                    onClick = onNavigateToDeviceStatus
                )

                AssistiveActionTile(
                    title = "Emergency SOS",
                    subtitle = "Alert emergency contacts or call for help",
                    icon = Icons.Rounded.Warning,
                    accentColor = AssistiveEmergencyRed,
                    isEmergencyTile = true,
                    onClick = { onNavigateToSos(false) }
                )

                AssistiveActionTile(
                    title = "Accessible Settings",
                    subtitle = "Language, contacts, Bluetooth, camera & advanced",
                    icon = Icons.Rounded.Settings,
                    accentColor = AssistiveTealAccent,
                    onClick = onNavigateToSettings
                )

                AssistiveFooterCard()
                Spacer(modifier = Modifier.height(8.dp))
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
private fun AssistiveConnectionSummaryCard(uiState: DashboardUiState) {
    val camStateDesc = if (uiState.isSampleTestMode) {
        "Camera in development sample test mode, glasses ${uiState.glassesStatusLabel}"
    } else {
        "Camera ${uiState.cameraStatusLabel}, Bluetooth glasses ${uiState.glassesStatusLabel}"
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, AssistiveCardBorder, RoundedCornerShape(20.dp))
            .semantics(mergeDescendants = true) {
                contentDescription = "System connection summary. $camStateDesc"
            },
        colors = CardDefaults.cardColors(containerColor = AssistiveCardBg),
        shape = RoundedCornerShape(20.dp)
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (uiState.isSampleTestMode) {
                Text(
                    text = "TEST MODE: Sample image source active",
                    color = AssistiveWarningAmber,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold
                )
            }
            AssistiveStatusLine(
                label = "Camera",
                value = uiState.cameraStatusLabel,
                valueColor = if (uiState.cameraConnectionState is CameraConnectionState.Connected) {
                    AssistiveTealAccent
                } else {
                    AssistiveWarningAmber
                }
            )
            AssistiveStatusLine(
                label = "Glasses Audio",
                value = uiState.glassesStatusLabel,
                valueColor = if (uiState.isGlassesConnected) AssistiveTealAccent else AssistiveWarningAmber
            )
            if (uiState.modeStatus == NormalAssistantStatus.ONLINE_MODE && !uiState.isSarvamSttConfigured) {
                Text(
                    text = "Online speech key not configured — local speech active",
                    color = AssistiveWarningAmber,
                    fontSize = 12.sp
                )
            }
        }
    }
}

@Composable
private fun AssistiveStatusLine(label: String, value: String, valueColor: Color) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(text = label, color = AssistiveMutedText, fontSize = 14.sp)
        Spacer(modifier = Modifier.width(12.dp))
        Text(
            text = value,
            color = valueColor,
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold
        )
    }
}

@Composable
private fun VoiceEmergencyConfirmationCard(
    onConfirmSos: () -> Unit,
    onCancelSos: () -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .border(2.dp, AssistiveEmergencyRed, RoundedCornerShape(20.dp))
            .semantics { liveRegion = LiveRegionMode.Assertive },
        colors = CardDefaults.cardColors(containerColor = Color(0xFF281214)),
        shape = RoundedCornerShape(20.dp)
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = "Confirm Emergency SOS",
                color = Color.White,
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.semantics { heading() }
            )
            Text(
                text = "Voice command heard emergency help. Confirm to open Emergency SOS and alert your contacts.",
                color = Color(0xFFFFCDD2),
                fontSize = 14.sp
            )
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(
                    onClick = onConfirmSos,
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = 56.dp)
                        .semantics { contentDescription = "Confirm and open Emergency SOS" },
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
                        .defaultMinSize(minHeight = 56.dp)
                        .semantics { contentDescription = "Cancel emergency request" }
                ) {
                    Text("Cancel", color = Color.White, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

@Composable
private fun AssistiveMicrophoneCard(
    uiState: DashboardUiState,
    onMicClick: () -> Unit,
    onSelectLocale: (SupportedTtsLocale) -> Unit,
    onToggleConversationMode: (Boolean) -> Unit,
    onRunOneTimeSetup: () -> Unit,
    onRepeatLast: () -> Unit,
    onStopAudio: () -> Unit
) {
    val isListening = uiState.sessionState == AssistantSessionState.LISTENING
    val isBusy = uiState.sessionState == AssistantSessionState.PROCESSING ||
        uiState.sessionState == AssistantSessionState.SPEAKING

    val micButtonLabel = when (uiState.sessionState) {
        AssistantSessionState.LISTENING -> "Listening... Tap to Stop"
        AssistantSessionState.PROCESSING -> "Processing... Tap to Cancel"
        AssistantSessionState.SPEAKING -> "Speaking... Tap to Stop"
        else -> "Activate AI Assistant Microphone"
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, AssistiveCardBorder, RoundedCornerShape(24.dp)),
        colors = CardDefaults.cardColors(containerColor = AssistiveCardBg),
        shape = RoundedCornerShape(24.dp)
    ) {
        Column(
            modifier = Modifier.padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text(
                text = "Voice Assistant",
                color = Color.White,
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.semantics { heading() }
            )

            // Huge primary touch target for blind & low-vision users
            Button(
                onClick = onMicClick,
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 84.dp)
                    .semantics {
                        contentDescription = micButtonLabel
                        stateDescription = uiState.sessionState.label
                    },
                shape = RoundedCornerShape(20.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (isListening || isBusy) AssistiveEmergencyRed else AssistiveTealAccent,
                    contentColor = if (isListening || isBusy) Color.White else AssistiveOnTealText
                )
            ) {
                Icon(
                    imageVector = if (isListening || isBusy) Icons.Rounded.Stop else Icons.Rounded.Mic,
                    contentDescription = null,
                    modifier = Modifier.size(30.dp)
                )
                Spacer(modifier = Modifier.width(12.dp))
                Text(
                    text = micButtonLabel,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold
                )
            }

            // Spoken feedback / status display
            Text(
                text = uiState.sessionStatusText,
                color = AssistiveMutedText,
                fontSize = 14.sp,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
            )

            uiState.lastTranscript?.let { spoken ->
                Text(
                    text = "Heard: \"$spoken\"",
                    color = AssistiveTealAccent,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium
                )
            }

            // Accessible language buttons (>= 48dp touch height)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                SupportedTtsLocale.entries.forEach { locale ->
                    val selected = uiState.selectedLocale == locale
                    Button(
                        onClick = { onSelectLocale(locale) },
                        modifier = Modifier
                            .weight(1f)
                            .defaultMinSize(minHeight = 48.dp)
                            .semantics {
                                contentDescription = "Select language ${locale.displayName}"
                                stateDescription = if (selected) "Selected" else "Not selected"
                            },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (selected) AssistiveTealAccent else AssistiveSecondaryBg,
                            contentColor = if (selected) AssistiveOnTealText else Color.White
                        )
                    ) {
                        Text(
                            text = when (locale) {
                                SupportedTtsLocale.EN_IN -> "English"
                                SupportedTtsLocale.HI_IN -> "हिन्दी"
                                SupportedTtsLocale.MR_IN -> "मराठी"
                            },
                            fontSize = 13.sp,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                        )
                    }
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .clickable(role = Role.Switch) {
                        onToggleConversationMode(!uiState.conversationMode)
                    }
                    .semantics(mergeDescendants = true) {
                        contentDescription = "Follow-up conversation mode"
                        stateDescription = if (uiState.conversationMode) "Enabled" else "Disabled"
                    },
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Follow-up conversation mode",
                    color = Color.White,
                    fontSize = 14.sp,
                    modifier = Modifier.weight(1f)
                )
                Switch(
                    checked = uiState.conversationMode,
                    onCheckedChange = null,
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = AssistiveOnTealText,
                        checkedTrackColor = AssistiveTealAccent,
                        uncheckedThumbColor = AssistiveMutedText,
                        uncheckedTrackColor = AssistiveSecondaryBg
                    )
                )
            }

            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(
                    onClick = onRepeatLast,
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = 48.dp)
                        .semantics { contentDescription = "Repeat last assistant response" }
                ) {
                    Icon(Icons.Rounded.Hearing, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Repeat", color = Color.White, fontSize = 13.sp)
                }
                OutlinedButton(
                    onClick = onStopAudio,
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = 48.dp)
                        .semantics { contentDescription = "Stop speaking and microphone" }
                ) {
                    Icon(Icons.Rounded.Stop, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Stop Audio", color = Color.White, fontSize = 13.sp)
                }
            }

            if (uiState.isDownloadingOfflineModel) {
                LinearProgressIndicator(
                    progress = { uiState.offlineDownloadProgress },
                    modifier = Modifier.fillMaxWidth(),
                    color = AssistiveTealAccent,
                    trackColor = AssistiveSecondaryBg
                )
                Text(
                    text = "Downloading offline speech model...",
                    color = AssistiveTealAccent,
                    fontSize = 12.sp
                )
            } else if (uiState.needsOneTimeOfflineSetup) {
                Button(
                    onClick = onRunOneTimeSetup,
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 52.dp)
                        .semantics { contentDescription = "One-time offline speech model setup" },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = AssistiveSecondaryBg,
                        contentColor = Color.White
                    )
                ) {
                    Text("One-time Offline Setup (31 MB)", fontWeight = FontWeight.SemiBold)
                }
                uiState.offlineSetupError?.let { err ->
                    Text(text = err, color = AssistiveEmergencyRed, fontSize = 12.sp)
                }
            }
        }
    }
}

@Composable
private fun AssistiveActionTile(
    title: String,
    subtitle: String,
    icon: ImageVector,
    accentColor: Color,
    isEmergencyTile: Boolean = false,
    onClick: () -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 68.dp)
            .border(
                width = if (isEmergencyTile) 1.5.dp else 1.dp,
                color = if (isEmergencyTile) AssistiveEmergencyRed else AssistiveCardBorder,
                shape = RoundedCornerShape(18.dp)
            )
            .clip(RoundedCornerShape(18.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .semantics(mergeDescendants = true) {
                role = Role.Button
                contentDescription = "$title. $subtitle"
            },
        colors = CardDefaults.cardColors(
            containerColor = if (isEmergencyTile) Color(0xFF211214) else AssistiveCardBg
        ),
        shape = RoundedCornerShape(18.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(accentColor.copy(alpha = 0.18f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = accentColor,
                    modifier = Modifier.size(22.dp)
                )
            }
            Spacer(modifier = Modifier.width(14.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    color = Color.White,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = subtitle,
                    color = AssistiveMutedText,
                    fontSize = 13.sp
                )
            }
            Icon(
                imageVector = Icons.Rounded.ChevronRight,
                contentDescription = null,
                tint = AssistiveMutedText,
                modifier = Modifier.size(20.dp)
            )
        }
    }
}

@Composable
private fun AssistiveFooterCard() {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, AssistiveCardBorder, RoundedCornerShape(20.dp))
            .semantics(mergeDescendants = true) {},
        colors = CardDefaults.cardColors(containerColor = AssistiveCardBg),
        shape = RoundedCornerShape(20.dp)
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = "NeuroEdge V2 — Offline-First Assistive Companion",
                color = Color.White,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold
            )
            HorizontalDivider(color = AssistiveCardBorder, thickness = 0.5.dp)
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.Favorite,
                    contentDescription = null,
                    tint = AssistiveTealAccent,
                    modifier = Modifier.size(14.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = "Designed for accessible independent navigation.",
                    color = AssistiveMutedText,
                    fontSize = 12.sp
                )
            }
        }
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
                        Icon(Icons.Rounded.Mic, contentDescription = null, tint = AssistiveTealAccent, modifier = Modifier.size(48.dp))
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
