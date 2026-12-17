package com.example.blindassistcompanion.presentation.dashboard

import androidx.compose.animation.core.*
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.blindassistcompanion.domain.model.CameraConnectionState
import com.example.blindassistcompanion.domain.scene.SceneDescriptionState
import com.example.blindassistcompanion.domain.speech.NormalAssistantStatus
import com.example.blindassistcompanion.domain.speech.SupportedTtsLocale

private val DashboardAccentTeal = Color(0xFF80B8A8)
private val DashboardTextOnAccent = Color(0xFF142822)

@Composable
fun DashboardScreen(
    viewModel: DashboardViewModel = hiltViewModel(),
    onNavigateToDeviceStatus: () -> Unit,
    onNavigateToSpeechDiagnostics: () -> Unit = {},
    onNavigateToSettings: () -> Unit,
    onNavigateToAssistant: () -> Unit,
    onNavigateToFaces: () -> Unit,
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

    val permissionsLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions()
    ) { permissions ->
        val recordAudioGranted = permissions[android.Manifest.permission.RECORD_AUDIO] ?: false
        if (recordAudioGranted) {
            viewModel.askAiAssistant()
        }
    }

    val animatedOffset = remember { Animatable(40f) }
    val animatedAlpha = remember { Animatable(0f) }

    LaunchedEffect(Unit) {
        animatedOffset.animateTo(0f, animationSpec = tween(800, easing = EaseOutCubic))
    }
    LaunchedEffect(Unit) {
        animatedAlpha.animateTo(1f, animationSpec = tween(600, easing = EaseOutQuad))
    }

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = Color(0xFF0B0B0F)
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            Box(
                modifier = Modifier
                    .size(300.dp)
                    .align(Alignment.TopEnd)
                    .offset(x = 100.dp, y = (-100).dp)
                    .background(
                        Brush.radialGradient(
                            colors = listOf(Color(0x1A6A11CB), Color.Transparent)
                        )
                    )
            )

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        translationY = animatedOffset.value
                        alpha = animatedAlpha.value
                    }
                    .padding(20.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(24.dp)
            ) {
                Spacer(modifier = Modifier.height(10.dp))
                HeaderSection(uiState)

                SystemStatusCard(
                    uiState = uiState,
                    onToggleSampleMode = { enabled -> viewModel.setSampleTestMode(enabled) }
                )

                Row(
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .width(3.dp)
                            .height(16.dp)
                            .clip(RoundedCornerShape(1.5.dp))
                            .background(
                                Brush.verticalGradient(
                                    listOf(Color(0xFF8E2DE2), Color(0xFF4A00E0))
                                )
                            )
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Text(
                        text = "QUICK ACTIONS",
                        color = Color(0xFF7E8494),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 1.5.sp
                    )
                }

                QuickActionsGrid(
                    onNavigateToDeviceStatus = onNavigateToDeviceStatus,
                    onNavigateToSettings = onNavigateToSettings,
                    onNavigateToFaces = onNavigateToFaces,
                    onNavigateToSos = { onNavigateToSos(false) },
                    onTriggerAiAssistant = {
                        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
                            permissionsLauncher.launch(
                                arrayOf(
                                    android.Manifest.permission.RECORD_AUDIO,
                                    android.Manifest.permission.BLUETOOTH_CONNECT
                                )
                            )
                        } else {
                            permissionsLauncher.launch(arrayOf(android.Manifest.permission.RECORD_AUDIO))
                        }
                    },
                    onDescribeSurroundings = { viewModel.describeSurroundings() }
                )

                AssistantQuickControlCard(
                    uiState = uiState,
                    onSelectLocale = viewModel::setPreferredLanguage,
                    onRunOneTimeSetup = viewModel::runOneTimeOfflineSetup,
                    onStartListening = {
                        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
                            permissionsLauncher.launch(
                                arrayOf(
                                    android.Manifest.permission.RECORD_AUDIO,
                                    android.Manifest.permission.BLUETOOTH_CONNECT
                                )
                            )
                        } else {
                            permissionsLauncher.launch(arrayOf(android.Manifest.permission.RECORD_AUDIO))
                        }
                    }
                )

                NeuroEdgeCreditsCard()
                Spacer(modifier = Modifier.height(10.dp))
            }

            if (sceneState !is SceneDescriptionState.Idle) {
                SceneDescriptionOverlay(
                    sceneState = sceneState,
                    onStopOrCancel = { viewModel.stopOrCancelAssistant() },
                    onDismiss = { viewModel.resetSceneState() }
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
            .background(Color(0x66000000))
            .clickable(enabled = sceneState is SceneDescriptionState.Success || sceneState is SceneDescriptionState.Error) {
                onDismiss()
            },
        contentAlignment = Alignment.BottomCenter
    ) {
        Card(
            modifier = Modifier
                .padding(20.dp)
                .fillMaxWidth()
                .border(
                    width = 1.dp,
                    brush = Brush.linearGradient(
                        colors = listOf(Color(0xFF3B3B4F), Color(0xFF1E1E2C))
                    ),
                    shape = RoundedCornerShape(24.dp)
                ),
            colors = CardDefaults.cardColors(containerColor = Color(0xE6161622)),
            shape = RoundedCornerShape(24.dp)
        ) {
            Column(
                modifier = Modifier.padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                when (sceneState) {
                    is SceneDescriptionState.Listening -> {
                        Icon(Icons.Rounded.Mic, contentDescription = null, tint = DashboardAccentTeal, modifier = Modifier.size(48.dp))
                        Spacer(modifier = Modifier.height(12.dp))
                        Text("Listening...", color = Color.White, fontWeight = FontWeight.Medium)
                        Spacer(modifier = Modifier.height(14.dp))
                        Button(
                            onClick = onStopOrCancel,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .semantics { contentDescription = "Stop listening and process or cancel" },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = Color(0xFFD32F2F),
                                contentColor = Color.White
                            )
                        ) {
                            Text("Stop / Cancel", fontWeight = FontWeight.SemiBold)
                        }
                    }
                    is SceneDescriptionState.ConnectingToCamera -> {
                        CircularProgressIndicator(color = DashboardAccentTeal)
                        Spacer(modifier = Modifier.height(16.dp))
                        Text("Connecting to camera...", color = Color.White, fontWeight = FontWeight.Medium)
                    }
                    is SceneDescriptionState.FetchingImage -> {
                        CircularProgressIndicator(color = DashboardAccentTeal)
                        Spacer(modifier = Modifier.height(16.dp))
                        Text("Capturing image...", color = Color.White, fontWeight = FontWeight.Medium)
                    }
                    is SceneDescriptionState.AnalyzingScene -> {
                        CircularProgressIndicator(color = DashboardAccentTeal)
                        Spacer(modifier = Modifier.height(12.dp))
                        Text("Processing...", color = Color.White, fontWeight = FontWeight.Medium)
                        Spacer(modifier = Modifier.height(14.dp))
                        OutlinedButton(
                            onClick = onStopOrCancel,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 44.dp)
                                .semantics { contentDescription = "Cancel assistant processing" }
                        ) {
                            Text("Cancel", color = Color.White)
                        }
                    }
                    is SceneDescriptionState.Speaking -> {
                        Icon(Icons.AutoMirrored.Rounded.VolumeUp, contentDescription = null, tint = DashboardAccentTeal, modifier = Modifier.size(48.dp))
                        Spacer(modifier = Modifier.height(12.dp))
                        Text("Speaking response...", color = Color.White, fontWeight = FontWeight.Medium)
                        Spacer(modifier = Modifier.height(14.dp))
                        OutlinedButton(
                            onClick = onStopOrCancel,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 44.dp)
                                .semantics { contentDescription = "Stop spoken reply" }
                        ) {
                            Text("Stop Audio", color = Color.White)
                        }
                    }
                    is SceneDescriptionState.Success -> {
                        Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = Color(0xFF4CAF50), modifier = Modifier.size(48.dp))
                        Spacer(modifier = Modifier.height(16.dp))
                        Text(sceneState.description, color = Color.White, fontSize = 15.sp, lineHeight = 22.sp)
                        Spacer(modifier = Modifier.height(24.dp))
                        Text("Tap to dismiss", color = Color.Gray, fontSize = 11.sp)
                    }
                    is SceneDescriptionState.Error -> {
                        Icon(Icons.Rounded.Error, contentDescription = null, tint = Color(0xFFE57373), modifier = Modifier.size(48.dp))
                        Spacer(modifier = Modifier.height(16.dp))
                        Text(sceneState.message, color = Color.White, fontSize = 15.sp)
                        Spacer(modifier = Modifier.height(24.dp))
                        Text("Tap to dismiss", color = Color.Gray, fontSize = 11.sp)
                    }
                    else -> {}
                }
            }
        }
    }
}

@Composable
fun HeaderSection(uiState: DashboardUiState) {
    val dotColor = when {
        uiState.isSampleTestMode -> Color(0xFFFFB74D)
        uiState.cameraConnectionState is CameraConnectionState.Connected -> Color(0xFF4CAF50)
        uiState.cameraConnectionState is CameraConnectionState.Connecting -> Color(0xFF29B6F6)
        uiState.cameraConnectionState is CameraConnectionState.Error -> Color(0xFFE57373)
        else -> Color(0xFF7E8494)
    }

    val headerSubtitle = when {
        uiState.isSampleTestMode -> "TEST MODE — Sample Image Source"
        uiState.cameraConnectionState is CameraConnectionState.Connected -> "Camera: Connected"
        uiState.cameraConnectionState is CameraConnectionState.Connecting -> "Camera: Connecting..."
        uiState.cameraConnectionState is CameraConnectionState.Error -> "Camera: Error"
        else -> "Camera: Disconnected"
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column {
            Text(
                text = "Hello User! 🙌",
                color = Color.White,
                fontSize = 26.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = (-0.5).sp
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(top = 6.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(dotColor)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = headerSubtitle,
                    color = if (uiState.isSampleTestMode) Color(0xFFFFB74D) else Color(0xFF7E8494),
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium
                )
            }
        }

        Icon(
            imageVector = Icons.Rounded.Person,
            contentDescription = "Profile",
            tint = Color.White,
            modifier = Modifier
                .size(44.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(
                    Brush.linearGradient(
                        colors = listOf(Color(0xFF8E2DE2), Color(0xFF4A00E0))
                    )
                )
                .padding(10.dp)
        )
    }
}

@Composable
fun SystemStatusCard(
    uiState: DashboardUiState,
    onToggleSampleMode: (Boolean) -> Unit
) {
    val isConnectedLive = uiState.cameraConnectionState is CameraConnectionState.Connected && !uiState.isSampleTestMode
    val statusIcon = when {
        uiState.isSampleTestMode -> Icons.Rounded.Science
        isConnectedLive -> Icons.Rounded.CheckCircle
        uiState.cameraConnectionState is CameraConnectionState.Error -> Icons.Rounded.ErrorOutline
        else -> Icons.Rounded.VideocamOff
    }
    val statusTint = when {
        uiState.isSampleTestMode -> Color(0xFFFFB74D)
        isConnectedLive -> Color(0xFF4CAF50)
        uiState.cameraConnectionState is CameraConnectionState.Error -> Color(0xFFE57373)
        else -> Color(0xFF90A4AE)
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .border(
                width = 1.dp,
                brush = Brush.linearGradient(
                    colors = listOf(Color(0xFF2C2C3C), Color(0xFF161622))
                ),
                shape = RoundedCornerShape(24.dp)
            ),
        colors = CardDefaults.cardColors(containerColor = Color(0xFF13131D)),
        shape = RoundedCornerShape(24.dp)
    ) {
        Column(
            modifier = Modifier.padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (uiState.isSampleTestMode) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color(0x33FFB74D))
                        .border(1.dp, Color(0x66FFB74D), RoundedCornerShape(12.dp))
                        .padding(horizontal = 12.dp, vertical = 8.dp)
                ) {
                    Text(
                        text = "TEST MODE: Sample Image Source active. Not live ESP32-S3 camera monitoring.",
                        color = Color(0xFFFFCC80),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Icon(
                    imageVector = statusIcon,
                    contentDescription = null,
                    tint = statusTint,
                    modifier = Modifier.size(32.dp)
                )
                Column {
                    Text(
                        text = "Camera: ${uiState.cameraStatusLabel}",
                        color = Color.White,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "Target hardware: ESP32-S3 OV3660 + Android Edge AI",
                        color = Color(0xFF7E8494),
                        fontSize = 12.sp
                    )
                }
            }

            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, Color(0xFF1E1E2F), RoundedCornerShape(16.dp)),
                colors = CardDefaults.cardColors(containerColor = Color(0xFF0F0F16)),
                shape = RoundedCornerShape(16.dp)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    StatusMetricRow("Camera", uiState.cameraStatusLabel)
                    StatusMetricRow("Camera FPS", uiState.cameraFpsLabel)
                    StatusMetricRow("Camera latency", uiState.cameraLatencyLabel)
                    StatusMetricRow("Battery", uiState.batteryLabel)
                    StatusMetricRow("AI engine", uiState.aiEngineLabel)
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Dev Sample-Image Test Mode",
                    color = Color(0xFF9095A6),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium
                )
                Switch(
                    checked = uiState.isSampleTestMode,
                    onCheckedChange = onToggleSampleMode,
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = Color.White,
                        checkedTrackColor = Color(0xFFFFB74D),
                        uncheckedThumbColor = Color(0xFF7E8494),
                        uncheckedTrackColor = Color(0xFF2C2C3C)
                    )
                )
            }
        }
    }
}

@Composable
private fun StatusMetricRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            color = Color(0xFF7E8494),
            fontSize = 12.sp
        )
        Text(
            text = value,
            color = Color.White,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold
        )
    }
}

@Composable
fun QuickActionsGrid(
    onNavigateToDeviceStatus: () -> Unit,
    onNavigateToSettings: () -> Unit,
    onNavigateToFaces: () -> Unit,
    onNavigateToSos: () -> Unit,
    onTriggerAiAssistant: () -> Unit,
    onDescribeSurroundings: () -> Unit
) {
    val actions = listOf(
        QuickActionData("Add family member", "Face enrollment", Icons.Rounded.GroupAdd, Color(0xFF7986CB), onNavigateToFaces),
        QuickActionData("Describe surroundings", "Vision scene", Icons.Rounded.Visibility, Color(0xFF4DB6AC), onDescribeSurroundings),
        QuickActionData("Emergency SOS", "Alert contacts", Icons.Rounded.Warning, Color(0xFFE57373), onNavigateToSos),
        QuickActionData("Device status", "Camera & system", Icons.Rounded.Memory, Color(0xFFFFB74D), onNavigateToDeviceStatus),
        QuickActionData("AI assistant", "Ask anything", Icons.Rounded.SmartToy, Color(0xFF64B5F6), onTriggerAiAssistant),
        QuickActionData("Settings", "Preferences", Icons.Rounded.Settings, Color(0xFF90A4AE), onNavigateToSettings)
    )

    LazyVerticalGrid(
        columns = GridCells.Fixed(2),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.height(264.dp),
        userScrollEnabled = false
    ) {
        items(actions) { action ->
            QuickActionCard(action)
        }
    }
}

data class QuickActionData(val title: String, val subtitle: String, val icon: ImageVector, val color: Color, val onClick: () -> Unit)

@Composable
fun QuickActionCard(data: QuickActionData) {
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()

    val cardScale by animateFloatAsState(
        targetValue = if (isPressed) 0.97f else 1f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessLow),
        label = "scale"
    )
    val glowAlpha by animateFloatAsState(
        targetValue = if (isPressed) 0.35f else 0.15f,
        animationSpec = tween(200),
        label = "glow"
    )

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .height(76.dp)
            .graphicsLayer {
                scaleX = cardScale
                scaleY = cardScale
            }
            .clickable(
                interactionSource = interactionSource,
                indication = LocalIndication.current,
                onClick = data.onClick
            )
            .border(
                width = 1.dp,
                brush = Brush.linearGradient(
                    colors = listOf(Color(0xFF2C2C3C), Color(0xFF161622))
                ),
                shape = RoundedCornerShape(22.dp)
            ),
        colors = CardDefaults.cardColors(containerColor = Color(0xFF13131D)),
        shape = RoundedCornerShape(22.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(data.color.copy(alpha = glowAlpha)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = data.icon,
                    contentDescription = data.title,
                    tint = data.color,
                    modifier = Modifier.size(20.dp)
                )
            }

            Spacer(modifier = Modifier.width(10.dp))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = data.title,
                    color = Color.White,
                    fontWeight = FontWeight.Bold,
                    fontSize = 13.sp,
                    letterSpacing = (-0.2).sp
                )
                Text(
                    text = data.subtitle,
                    color = Color(0xFF7E8494),
                    fontSize = 11.sp
                )
            }

            Icon(
                imageVector = Icons.Rounded.ChevronRight,
                contentDescription = null,
                tint = Color(0xFF4E515C),
                modifier = Modifier.size(16.dp)
            )
        }
    }
}

@Composable
fun AssistantQuickControlCard(
    uiState: DashboardUiState,
    onSelectLocale: (SupportedTtsLocale) -> Unit,
    onRunOneTimeSetup: () -> Unit,
    onStartListening: () -> Unit
) {
    val statusColor = when (uiState.assistantStatus) {
        NormalAssistantStatus.ASSISTANT_READY -> DashboardAccentTeal
        NormalAssistantStatus.LISTENING,
        NormalAssistantStatus.PROCESSING -> Color(0xFFFFCC80)
        NormalAssistantStatus.ONE_TIME_SETUP_REQUIRED -> Color(0xFFFFCC80)
        NormalAssistantStatus.FEATURE_UNAVAILABLE -> Color(0xFFE57373)
        else -> Color(0xFF9095A6)
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .border(
                width = 1.dp,
                brush = Brush.linearGradient(
                    colors = listOf(Color(0xFF2C2C3C), Color(0xFF161622))
                ),
                shape = RoundedCornerShape(24.dp)
            ),
        colors = CardDefaults.cardColors(containerColor = Color(0xFF13131D)),
        shape = RoundedCornerShape(24.dp)
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Voice Assistant",
                        color = Color.White,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "${uiState.assistantStatus.label} • ${uiState.modeStatus.label}",
                        color = statusColor,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    if (uiState.modeStatus == NormalAssistantStatus.ONLINE_MODE && !uiState.isSarvamSttConfigured) {
                        Text(
                            text = "Online STT key missing — local STT active",
                            color = Color(0xFFFFCC80),
                            fontSize = 11.sp
                        )
                    }
                }
                Button(
                    onClick = onStartListening,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .semantics { contentDescription = "Activate voice assistant microphone" },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = DashboardAccentTeal,
                        contentColor = DashboardTextOnAccent
                    )
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Mic,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Ask", fontWeight = FontWeight.Bold)
                }
            }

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
                            .defaultMinSize(minHeight = 44.dp)
                            .semantics {
                                contentDescription = "Select assistant language ${locale.displayName}"
                            },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (selected) DashboardAccentTeal else Color(0xFF2B2E42),
                            contentColor = if (selected) DashboardTextOnAccent else Color.White
                        )
                    ) {
                        Text(
                            text = when (locale) {
                                SupportedTtsLocale.EN_IN -> "English"
                                SupportedTtsLocale.HI_IN -> "हिन्दी"
                                SupportedTtsLocale.MR_IN -> "मराठी"
                            },
                            fontSize = 12.sp,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                        )
                    }
                }
            }

            if (uiState.isDownloadingOfflineModel) {
                LinearProgressIndicator(
                    progress = { uiState.offlineDownloadProgress },
                    modifier = Modifier.fillMaxWidth(),
                    color = DashboardAccentTeal,
                    trackColor = Color(0xFF2B2E42)
                )
                Text(
                    text = "Downloading offline speech model...",
                    color = DashboardAccentTeal,
                    fontSize = 11.sp
                )
            } else if (uiState.needsOneTimeOfflineSetup) {
                Button(
                    onClick = onRunOneTimeSetup,
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .semantics { contentDescription = "Download offline speech model once" },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color(0xFF2B2E42),
                        contentColor = Color.White
                    )
                ) {
                    Text("One-time Offline Setup (31 MB)", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                }
                uiState.offlineSetupError?.let { err ->
                    Text(text = err, color = Color(0xFFE57373), fontSize = 11.sp)
                }
            }
        }
    }
}

@Composable
fun NeuroEdgeCreditsCard() {
    val infiniteTransition = rememberInfiniteTransition(label = "meshGlow")

    val particleOffset1 by infiniteTransition.animateFloat(
        initialValue = -8f,
        targetValue = 8f,
        animationSpec = infiniteRepeatable(
            animation = tween(2500, easing = EaseInOutSine),
            repeatMode = RepeatMode.Reverse
        ),
        label = "p1"
    )
    val particleOffset2 by infiniteTransition.animateFloat(
        initialValue = 8f,
        targetValue = -8f,
        animationSpec = infiniteRepeatable(
            animation = tween(2200, easing = EaseInOutSine),
            repeatMode = RepeatMode.Reverse
        ),
        label = "p2"
    )

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .border(
                width = 1.dp,
                brush = Brush.linearGradient(
                    colors = listOf(Color(0xFF3B2F50), Color(0xFF181124))
                ),
                shape = RoundedCornerShape(24.dp)
            ),
        colors = CardDefaults.cardColors(containerColor = Color.Transparent),
        shape = RoundedCornerShape(24.dp)
    ) {
        Box(
            modifier = Modifier
                .background(
                    Brush.verticalGradient(
                        colors = listOf(Color(0xFF180E29), Color(0xFF0C0715))
                    )
                )
                .padding(20.dp)
        ) {
            Box(
                modifier = Modifier
                    .offset(x = 20.dp, y = particleOffset1.dp)
                    .size(4.dp)
                    .clip(CircleShape)
                    .background(Color(0x339575CD))
            )
            Box(
                modifier = Modifier
                    .offset(x = 260.dp, y = particleOffset2.dp)
                    .size(5.dp)
                    .clip(CircleShape)
                    .background(Color(0x225C6BC0))
            )

            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Psychology,
                        contentDescription = null,
                        tint = Color(0xFFB39DDB),
                        modifier = Modifier.size(24.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "NeuroEdge",
                        style = LocalTextStyle.current.copy(
                            brush = Brush.horizontalGradient(
                                colors = listOf(Color.White, Color(0xFFB39DDB))
                            )
                        ),
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = (-0.3).sp
                    )
                }

                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "Connecting • Protecting • Empowering",
                    color = Color(0xFF7E8494),
                    fontSize = 11.sp,
                    letterSpacing = 0.5.sp
                )

                Spacer(modifier = Modifier.height(14.dp))
                HorizontalDivider(color = Color(0xFF231E30), thickness = 0.5.dp, modifier = Modifier.padding(horizontal = 24.dp))
                Spacer(modifier = Modifier.height(14.dp))

                Text(
                    text = "Developed by NeuroEdge — LY 2026",
                    color = Color(0xFF9095A6),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium
                )

                Spacer(modifier = Modifier.height(16.dp))

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp)
                ) {
                    HorizontalDivider(modifier = Modifier.weight(1f), color = Color(0xFF231E30), thickness = 0.5.dp)
                    Spacer(modifier = Modifier.width(12.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Rounded.Group,
                            contentDescription = null,
                            tint = Color(0xFF7E57C2),
                            modifier = Modifier.size(14.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "Team members",
                            color = Color(0xFF7E8494),
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 1.sp
                        )
                    }
                    Spacer(modifier = Modifier.width(12.dp))
                    HorizontalDivider(modifier = Modifier.weight(1f), color = Color(0xFF231E30), thickness = 0.5.dp)
                }

                Spacer(modifier = Modifier.height(16.dp))

                TeamMemberRow(
                    number = "1",
                    name = "Samarth Kale",
                    role = "Edge AI Engineer & Team Leader",
                    badgeColor = Color(0xFF3F51B5)
                )
                Spacer(modifier = Modifier.height(12.dp))
                TeamMemberRow(
                    number = "2",
                    name = "Shrushti Shinde",
                    role = "Hardware & System Integration Engineer",
                    badgeColor = Color(0xFF4CAF50)
                )
                Spacer(modifier = Modifier.height(12.dp))
                TeamMemberRow(
                    number = "3",
                    name = "Shrikant Kudale",
                    role = "Product Design & Software Quality Engineer",
                    badgeColor = Color(0xFFFF9800)
                )

                Spacer(modifier = Modifier.height(20.dp))
                HorizontalDivider(color = Color(0xFF231E30), thickness = 0.5.dp, modifier = Modifier.padding(horizontal = 24.dp))
                Spacer(modifier = Modifier.height(16.dp))

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Favorite,
                        contentDescription = null,
                        tint = Color(0xFFFF5252),
                        modifier = Modifier.size(12.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "Built with passion for a smarter & safer world.",
                        color = Color(0xFF7E8494),
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
            }
        }
    }
}

@Composable
fun TeamMemberRow(
    number: String,
    name: String,
    role: String,
    badgeColor: Color
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(22.dp)
                .clip(CircleShape)
                .background(badgeColor.copy(alpha = 0.2f))
                .border(1.dp, badgeColor, CircleShape),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = number,
                color = badgeColor,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold
            )
        }

        Spacer(modifier = Modifier.width(12.dp))

        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = name,
                color = Color.White,
                fontWeight = FontWeight.Bold,
                fontSize = 13.sp,
                letterSpacing = (-0.1).sp
            )
            Text(
                text = role,
                color = Color(0xFF7E8494),
                fontSize = 10.sp,
                modifier = Modifier.padding(top = 2.dp)
            )
        }
    }
}
