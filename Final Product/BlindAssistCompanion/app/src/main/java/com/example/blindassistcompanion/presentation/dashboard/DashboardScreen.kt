package com.example.blindassistcompanion.presentation.dashboard

import android.Manifest
import android.content.pm.PackageManager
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.blindassistcompanion.domain.assistant.AssistantSessionState
import com.example.blindassistcompanion.domain.scene.SceneDescriptionState
import com.example.blindassistcompanion.domain.speech.NormalAssistantStatus

private val AssistiveBackground = Color(0xFF0B0B0F)
private val AssistiveCardBorder = Color(0xFF232433)
private val AssistiveSecondaryBg = Color(0xFF222430)
private val AssistiveTealAccent = Color(0xFF80B8A8)
private val AssistiveOnTealText = Color(0xFF142822)
private val AssistiveMutedText = Color(0xFFB5BAC9)
private val AssistiveEmergencyRed = Color(0xFF9E2A35)

/**
 * Human-centred Assistive Mode Home Screen:
 * One giant central microphone button, minimal text, spoken state feedback,
 * and three accessible paths to Companion Controls (upward swipe, tap control, TalkBack custom action/voice).
 */
@Composable
fun DashboardScreen(
    viewModel: DashboardViewModel = hiltViewModel(),
    onNavigateToCompanionControls: () -> Unit = {},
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
    val context = LocalContext.current

    LaunchedEffect(Unit) {
        viewModel.announceOneTimeWelcomeIfNeeded()
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.refreshConnectivityAndModels()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    var pendingMicActionAfterPermission by remember { mutableStateOf(false) }
    val permissionsLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { permissions ->
        val recordAudioGranted = permissions[Manifest.permission.RECORD_AUDIO] ?: false
        val nearbyOrLocGranted = (permissions[Manifest.permission.NEARBY_WIFI_DEVICES] == true) ||
            (permissions[Manifest.permission.ACCESS_FINE_LOCATION] == true)
        if (nearbyOrLocGranted) {
            viewModel.retryEsp32ConnectionIfIdle()
        }
        val shouldStartMic = pendingMicActionAfterPermission
        pendingMicActionAfterPermission = false
        if (shouldStartMic && recordAudioGranted) {
            viewModel.refreshConnectivityAndModels()
            viewModel.askAiAssistant(
                onNavigateToDeviceStatus = onNavigateToDeviceStatus,
                onNavigateToSettings = onNavigateToCompanionControls,
                onNavigateToConfirmSos = { onNavigateToSos(true) }
            )
        }
    }

    LaunchedEffect(Unit) {
        val needsNearbyWifi = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.NEARBY_WIFI_DEVICES) != PackageManager.PERMISSION_GRANTED
        if (needsNearbyWifi) {
            pendingMicActionAfterPermission = false
            permissionsLauncher.launch(
                arrayOf(
                    Manifest.permission.NEARBY_WIFI_DEVICES,
                    Manifest.permission.RECORD_AUDIO,
                    Manifest.permission.CAMERA,
                    Manifest.permission.BLUETOOTH_CONNECT
                )
            )
        }
    }

    fun onCentralMicTap() {
        val state = uiState.sessionState
        // Support barge-in interrupt if speaking OR clean stop if listening/processing.
        if (state == AssistantSessionState.SPEAKING) {
            viewModel.interruptAndListen()
            return
        }
        if (state == AssistantSessionState.LISTENING || state == AssistantSessionState.PROCESSING) {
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
                onNavigateToSettings = onNavigateToCompanionControls,
                onNavigateToConfirmSos = { onNavigateToSos(true) }
            )
            return
        }
        val perms = buildList {
            add(Manifest.permission.RECORD_AUDIO)
            add(Manifest.permission.CAMERA)
            add(Manifest.permission.ACCESS_FINE_LOCATION)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                add(Manifest.permission.BLUETOOTH_CONNECT)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                add(Manifest.permission.NEARBY_WIFI_DEVICES)
            }
        }.toTypedArray()
        pendingMicActionAfterPermission = true
        permissionsLauncher.launch(perms)
    }

    val isListening = uiState.sessionState == AssistantSessionState.LISTENING
    val isProcessing = uiState.sessionState == AssistantSessionState.PROCESSING
    val isSpeaking = uiState.sessionState == AssistantSessionState.SPEAKING
    val isSessionActive = isListening || isProcessing || isSpeaking

    val primaryStatusLabel = when {
        isListening -> "I'm listening"
        isProcessing -> "Let me check..."
        isSpeaking -> "Speaking..."
        uiState.sessionState == AssistantSessionState.ERROR -> "Try speaking again"
        uiState.sessionState == AssistantSessionState.IDLE &&
            uiState.assistantStatus == NormalAssistantStatus.ONE_TIME_SETUP_REQUIRED -> "Offline voice setup required"
        uiState.sessionState == AssistantSessionState.IDLE -> "Voice unavailable"
        else -> "Ready whenever you need me"
    }

    val instructionPrimary = when {
        isSpeaking -> "Speak or tap to interrupt"
        isListening -> "Tap to stop"
        isProcessing -> "Tap to cancel"
        uiState.sessionState == AssistantSessionState.IDLE -> "Swipe up for Settings setup"
        else -> "Tap once to start"
    }

    val instructionSecondary = when {
        isSessionActive -> "Automatic endpointing & language active"
        else -> "Speak naturally in your language"
    }

    var upwardOverscrollPx by remember { mutableStateOf(0f) }
    var swipeTriggered by remember { mutableStateOf(false) }
    val nestedScrollConnection = remember(onNavigateToCompanionControls) {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (available.y > 4f) {
                    upwardOverscrollPx = 0f
                    swipeTriggered = false
                }
                return Offset.Zero
            }

            override fun onPostScroll(
                consumed: Offset,
                available: Offset,
                source: NestedScrollSource
            ): Offset {
                if (source == NestedScrollSource.UserInput && available.y < 0f && !swipeTriggered) {
                    upwardOverscrollPx += available.y
                    if (upwardOverscrollPx <= -90f) {
                        swipeTriggered = true
                        onNavigateToCompanionControls()
                    }
                }
                return Offset.Zero
            }

            override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
                if (!swipeTriggered && (available.y <= -450f || upwardOverscrollPx <= -90f)) {
                    swipeTriggered = true
                    onNavigateToCompanionControls()
                }
                upwardOverscrollPx = 0f
                return Velocity.Zero
            }
        }
    }

    Scaffold(
        containerColor = AssistiveBackground
    ) { paddingValues ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
                .nestedScroll(nestedScrollConnection)
                .semantics {
                    customActions = listOf(
                        CustomAccessibilityAction("Open Companion Controls") {
                            onNavigateToCompanionControls()
                            true
                        }
                    )
                }
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 24.dp, vertical = 18.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.SpaceBetween
            ) {
                // Header
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .semantics(mergeDescendants = true) { heading() },
                    horizontalAlignment = Alignment.Start
                ) {
                    Text(
                        text = "NeuroEdge",
                        color = Color.White,
                        fontSize = 27.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "Your intelligent companion",
                        color = AssistiveTealAccent,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Normal,
                        modifier = Modifier.padding(top = 2.dp)
                    )
                }

                // Contextual inline Voice SOS Confirmation (retained only when active for safety)
                if (uiState.pendingEmergencyConfirmation) {
                    VoiceEmergencyConfirmationBanner(
                        onConfirmSos = {
                            viewModel.confirmVoiceEmergency()
                            onNavigateToSos(true)
                        },
                        onCancelSos = { viewModel.dismissEmergencyConfirmation() }
                    )
                }

                // Center Interaction Core
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(22.dp)
                ) {
                    Text(
                        text = primaryStatusLabel,
                        color = Color.White,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Medium,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
                    )

                    LargeAssistiveMicControl(
                        isListening = isListening,
                        isProcessing = isProcessing,
                        isSpeaking = isSpeaking,
                        onClick = ::onCentralMicTap
                    )

                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = instructionPrimary,
                            color = if (isSessionActive) AssistiveTealAccent else Color.White,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Medium,
                            textAlign = TextAlign.Center
                        )
                        Text(
                            text = instructionSecondary,
                            color = AssistiveMutedText,
                            fontSize = 14.sp,
                            textAlign = TextAlign.Center
                        )
                    }
                }

                // Bottom Accessible Affordance to Companion Controls (Swipe OR Tap OR TalkBack)
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 56.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .clickable(onClick = onNavigateToCompanionControls)
                        .padding(vertical = 8.dp)
                        .semantics(mergeDescendants = true) {
                            role = Role.Button
                            contentDescription = "Swipe up or double tap to open Companion Controls, settings, My People, OCR, and Emergency SOS."
                        },
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.KeyboardArrowUp,
                        contentDescription = null,
                        tint = AssistiveTealAccent,
                        modifier = Modifier.size(20.dp)
                    )
                    Text(
                        text = "Swipe up for more",
                        color = AssistiveMutedText,
                        fontSize = 13.sp,
                        textAlign = TextAlign.Center
                    )
                }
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
private fun LargeAssistiveMicControl(
    isListening: Boolean,
    isProcessing: Boolean,
    isSpeaking: Boolean,
    onClick: () -> Unit
) {
    val label = when {
        isListening -> "Stop"
        isSpeaking -> "Interrupt"
        isProcessing -> "Cancel"
        else -> "Talk to me"
    }
    val stateDesc = when {
        isListening -> "Listening"
        isSpeaking -> "Speaking. Double tap or speak to interrupt."
        isProcessing -> "Processing"
        else -> "Ready"
    }
    val a11yDesc = when {
        isSpeaking -> "Assistant is speaking. Double tap to interrupt and speak."
        isListening || isProcessing -> "Assistant active. Double tap to stop."
        else -> "Talk to me microphone. Double tap to start voice companion."
    }

    val ringBorderColor = when {
        isListening -> Color(0xFFA7DEC9)
        isSpeaking -> Color(0xFFD0ECE2)
        else -> Color(0x3380B8A8)
    }

    Surface(
        modifier = Modifier
            .size(220.dp)
            .border(width = if (isListening) 4.dp else 1.5.dp, color = ringBorderColor, shape = CircleShape)
            .clip(CircleShape)
            .clickable(onClick = onClick)
            .semantics {
                role = Role.Button
                contentDescription = a11yDesc
                stateDescription = stateDesc
            },
        shape = CircleShape,
        color = AssistiveTealAccent,
        contentColor = AssistiveOnTealText
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            if (isProcessing) {
                CircularProgressIndicator(
                    color = AssistiveOnTealText,
                    strokeWidth = 3.dp,
                    modifier = Modifier.size(38.dp)
                )
            } else {
                Icon(
                    imageVector = if (isListening) Icons.Rounded.Stop else Icons.Outlined.Mic,
                    contentDescription = null,
                    tint = AssistiveOnTealText,
                    modifier = Modifier.size(44.dp)
                )
            }
            Spacer(modifier = Modifier.height(10.dp))
            Text(
                text = label,
                color = AssistiveOnTealText,
                fontSize = 20.sp,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center,
                maxLines = 2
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
                fontSize = 15.sp,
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
                    is SceneDescriptionState.Success -> {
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
                    else -> {
                        CircularProgressIndicator(color = AssistiveTealAccent)
                        Spacer(modifier = Modifier.height(12.dp))
                        Text("Let me check...", color = Color.White, fontWeight = FontWeight.Medium)
                        Spacer(modifier = Modifier.height(14.dp))
                        OutlinedButton(
                            onClick = onStopOrCancel,
                            modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                        ) {
                            Text("Cancel", color = Color.White)
                        }
                    }
                }
            }
        }
    }
}
