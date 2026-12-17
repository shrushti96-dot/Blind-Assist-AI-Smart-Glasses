package com.example.blindassistcompanion.presentation.speech

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.blindassistcompanion.BuildConfig
import com.example.blindassistcompanion.domain.speech.PcmRecorderState
import com.example.blindassistcompanion.domain.speech.RecognitionPhase
import com.example.blindassistcompanion.domain.speech.SpeechEngineSelection
import com.example.blindassistcompanion.domain.speech.SpeechEngineStatus
import com.example.blindassistcompanion.domain.speech.SpeechTranscriptValidator
import com.example.blindassistcompanion.domain.speech.SupportedTtsLocale
import com.example.blindassistcompanion.domain.speech.TtsPreferences
import com.example.blindassistcompanion.domain.speech.WarningTemplateKey
import com.example.blindassistcompanion.domain.speech.WarningTemplates
import com.example.blindassistcompanion.domain.speech.WhisperModelLifecycleState
import com.example.blindassistcompanion.domain.speech.WhisperModelVariant
import com.example.blindassistcompanion.domain.speech.WhisperSpeechLanguage
import java.util.Locale

// Screen-local accent overrides (global Color.kt and Theme.kt remain untouched)
private val LocalDiagnosticAccent = Color(0xFF80B8A8)
private val LocalTextOnAccent = Color(0xFF142822)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SpeechDiagnosticsScreen(
    viewModel: SpeechDiagnosticsViewModel = hiltViewModel(),
    onNavigateBack: () -> Unit
) {
    val uiState by viewModel.uiState.collectAsState()
    val lifecycleOwner = LocalLifecycleOwner.current
    var showAllVoices by remember { mutableStateOf(false) }
    var arbitrarySentence by remember {
        mutableStateOf("Caution. Doorway ahead on your left.")
    }

    val permissionsLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) {
        viewModel.refreshDiagnostics()
    }

    LaunchedEffect(Unit) {
        viewModel.refreshDiagnostics()
    }

    // Android 16 foreground microphone restriction compliance: stop capture when UI leaves foreground.
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) {
                viewModel.onForegroundLifecycleStop()
            } else if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.refreshDiagnostics()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    Scaffold(
        containerColor = Color(0xFF0B0B0F),
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            text = "Speech & Audio Diagnostics",
                            style = MaterialTheme.typography.titleLarge,
                            color = Color.White,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "Offline STT, PCM Capture & TTS Audit",
                            style = MaterialTheme.typography.bodySmall,
                            color = Color(0xFF7E8494)
                        )
                    }
                },
                navigationIcon = {
                    IconButton(
                        onClick = onNavigateBack,
                        modifier = Modifier.semantics {
                            contentDescription = "Navigate back from speech diagnostics"
                        }
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = null,
                            tint = Color.White
                        )
                    }
                },
                actions = {
                    IconButton(
                        onClick = { viewModel.refreshDiagnostics() },
                        modifier = Modifier.semantics {
                            contentDescription = "Refresh speech and audio diagnostics"
                        }
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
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
                .padding(horizontal = 20.dp, vertical = 12.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            DiagnosticSectionCard(title = "Permissions & Android 16 Mic Policy") {
                DiagnosticRow(
                    label = "App Build Identity",
                    value = "v${BuildConfig.VERSION_NAME} (${BuildConfig.BUILD_STAGE} / ${BuildConfig.BUILD_COMMIT})"
                )
                DiagnosticRow(
                    label = "Microphone (RECORD_AUDIO)",
                    value = if (uiState.microphonePermissionGranted) "Granted" else "Denied"
                )
                DiagnosticRow(
                    label = "Bluetooth (BLUETOOTH_CONNECT)",
                    value = if (uiState.bluetoothAudio.bluetoothPermissionGranted) "Granted" else "Denied"
                )
                Text(
                    text = "Android 16 policy: Microphone recording runs strictly while this screen is in the foreground and releases AudioFocus on pause/stop.",
                    color = Color(0xFF9095A6),
                    fontSize = 12.sp,
                    lineHeight = 17.sp
                )
                Button(
                    onClick = {
                        val perms = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                            arrayOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.BLUETOOTH_CONNECT)
                        } else {
                            arrayOf(Manifest.permission.RECORD_AUDIO)
                        }
                        permissionsLauncher.launch(perms)
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .semantics { contentDescription = "Request microphone and Bluetooth permissions" },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = LocalDiagnosticAccent,
                        contentColor = LocalTextOnAccent
                    )
                ) {
                    Text("Request Audio Permissions", fontWeight = FontWeight.SemiBold)
                }
            }

            DiagnosticSectionCard(title = "Android On-Device Speech Recognition") {
                Text(
                    text = "Verification status: Pending independent offline verification (not marked operational).",
                    color = Color(0xFFFFCC80),
                    fontSize = 12.sp
                )
                DiagnosticRow(
                    label = "Recognition State",
                    value = uiState.recognitionPhase.label
                )
                DiagnosticRow(
                    label = "SpeechRecognizer service",
                    value = if (uiState.isRecognitionServiceAvailable) "Available" else "Unavailable"
                )
                DiagnosticRow(
                    label = "On-device recognizer API",
                    value = if (uiState.isOnDeviceRecognitionAvailable) "Available" else "Unavailable"
                )
                Text(
                    text = "Offline-strict mode: silent online recognition fallback is disabled.",
                    color = Color(0xFFFFCC80),
                    fontSize = 12.sp
                )
                Button(
                    onClick = { viewModel.checkAllOnDeviceRecognitionLocales() },
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .semantics {
                            contentDescription = "Check on-device speech recognition support for Indian English, Hindi, and Marathi"
                        },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = LocalDiagnosticAccent,
                        contentColor = LocalTextOnAccent
                    )
                ) {
                    Text("Check en-IN, hi-IN & mr-IN Offline Support", fontWeight = FontWeight.SemiBold)
                }

                uiState.localeChecks.forEach { check ->
                    HorizontalDivider(color = Color(0xFF232334))
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        val supportLabel = when {
                            check.isChecking -> "Checking support..."
                            check.timedOut -> "Timed out"
                            check.isOnDeviceSupported == true -> "Installed offline"
                            check.isOnDeviceSupported == false -> "Unavailable offline"
                            else -> "Not checked"
                        }
                        DiagnosticRow(label = "${check.displayName} (${check.localeTag})", value = supportLabel)
                        if (check.installedLanguages.isNotEmpty()) {
                            Text(
                                text = "Installed offline tags: ${check.installedLanguages.joinToString()}",
                                color = Color(0xFF9095A6),
                                fontSize = 11.sp
                            )
                        }
                        if (check.errorCode != null || check.errorMessage != null) {
                            Text(
                                text = check.errorMessage ?: "Error code ${check.errorCode}",
                                color = Color(0xFFE57373),
                                fontSize = 11.sp
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                onClick = { viewModel.startOfflineRecognitionTest(check.localeTag) },
                                enabled = !uiState.isListeningOffline &&
                                    uiState.recognitionPhase != RecognitionPhase.PROCESSING,
                                modifier = Modifier
                                    .weight(1f)
                                    .defaultMinSize(minHeight = 48.dp)
                                    .semantics {
                                        contentDescription = "Start offline speech recognition test for ${check.displayName}"
                                    }
                            ) {
                                Text("Listen ${check.localeTag}", color = Color.White, fontSize = 12.sp)
                            }
                            if (uiState.isListeningOffline && uiState.activeListeningLocale == check.localeTag) {
                                Button(
                                    onClick = { viewModel.stopOfflineRecognitionTest() },
                                    modifier = Modifier
                                        .defaultMinSize(minHeight = 48.dp)
                                        .semantics { contentDescription = "Stop offline speech recognition test" },
                                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFD32F2F))
                                ) {
                                    Text("Stop", color = Color.White)
                                }
                            }
                        }
                    }
                }

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color(0xFF0F0F16))
                        .padding(12.dp)
                        .semantics { liveRegion = LiveRegionMode.Polite },
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = when (uiState.recognitionPhase) {
                            RecognitionPhase.LISTENING -> "Listening offline (${uiState.activeListeningLocale ?: ""})..."
                            RecognitionPhase.PROCESSING -> "Processing audio..."
                            else -> "Recognition Result / Error (${uiState.recognitionPhase.label})"
                        },
                        color = LocalDiagnosticAccent,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "Transcript: ${uiState.lastTranscript ?: "None"}",
                        color = Color.White,
                        fontSize = 12.sp
                    )
                    Text(
                        text = "Recognition latency: ${uiState.lastRecognitionLatencyMs?.let { "$it ms" } ?: "Not measured"}",
                        color = Color(0xFF9095A6),
                        fontSize = 12.sp
                    )
                    Text(
                        text = "Error code: ${uiState.lastRecognitionErrorCode?.toString() ?: "None"}",
                        color = Color(0xFF9095A6),
                        fontSize = 12.sp
                    )
                    uiState.lastRecognitionErrorMessage?.let { err ->
                        Text(text = err, color = Color(0xFFE57373), fontSize = 12.sp)
                    }
                    if (uiState.callbackSequence.isNotEmpty()) {
                        HorizontalDivider(color = Color(0xFF232334), modifier = Modifier.padding(vertical = 4.dp))
                        Text(
                            text = "Callback trace:\n${uiState.callbackSequence.joinToString("\n")}",
                            color = Color(0xFF7E8494),
                            fontSize = 11.sp,
                            lineHeight = 15.sp
                        )
                    }
                }
            }

            DiagnosticSectionCard(title = "Speech Engine Routing & Mic Ownership") {
                Text(
                    text = "Routes English to verified native on-device STT (or Whisper fallback) and routes Hindi & Marathi to offline Whisper.",
                    color = Color(0xFF9095A6),
                    fontSize = 12.sp
                )
                DiagnosticRow(label = "Mic / Audio Owner", value = uiState.activeMicOwner.label)
                DiagnosticRow(
                    label = "Whisper Verified Offline",
                    value = if (uiState.isWhisperOperational) "OPERATIONAL" else "NOT VERIFIED YET"
                )
                uiState.lastRouteDecision?.let { decision ->
                    DiagnosticRow(
                        label = "Route (${decision.localeTag})",
                        value = "${decision.engineType.label} (${if (decision.allowed) "Allowed" else "Blocked"})"
                    )
                    Text(
                        text = decision.reason,
                        color = if (decision.allowed) LocalDiagnosticAccent else Color(0xFFFFCC80),
                        fontSize = 11.sp
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    SpeechEngineSelection.entries.forEach { selection ->
                        val isSelected = uiState.speechEngineSelection == selection
                        val shortLabel = when (selection) {
                            SpeechEngineSelection.AUTO_ROUTED -> "Auto"
                            SpeechEngineSelection.NATIVE_ANDROID_ONLY -> "Native"
                            SpeechEngineSelection.WHISPER_OFFLINE_ONLY -> "Whisper"
                        }
                        Button(
                            onClick = { viewModel.setSpeechEngineSelection(selection) },
                            modifier = Modifier
                                .weight(1f)
                                .defaultMinSize(minHeight = 44.dp)
                                .semantics {
                                    contentDescription = "Select speech routing mode ${selection.label}"
                                },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (isSelected) LocalDiagnosticAccent else Color(0xFF2B2E42),
                                contentColor = if (isSelected) LocalTextOnAccent else Color.White
                            )
                        ) {
                            Text(
                                text = shortLabel,
                                fontSize = 11.sp,
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium
                            )
                        }
                    }
                }
            }

            DiagnosticSectionCard(title = "Whisper Offline STT & Local PCM Capture") {
                val modelState = uiState.whisperModelState
                val variant = modelState.selectedVariant
                val modelStatusColor = when (modelState.lifecycleState) {
                    WhisperModelLifecycleState.READY -> Color(0xFF66BB6A)
                    WhisperModelLifecycleState.TRANSCRIBING,
                    WhisperModelLifecycleState.DOWNLOADING,
                    WhisperModelLifecycleState.LOADING -> LocalDiagnosticAccent
                    WhisperModelLifecycleState.DOWNLOAD_FAILED,
                    WhisperModelLifecycleState.ERROR -> Color(0xFFE57373)
                    WhisperModelLifecycleState.MODEL_VERIFIED -> Color(0xFFFFCC80)
                    WhisperModelLifecycleState.NOT_DOWNLOADED -> Color(0xFF9095A6)
                }

                DiagnosticRow(label = "Engine", value = uiState.whisperEngineName)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(text = "Model Lifecycle", color = Color(0xFF7E8494), fontSize = 12.sp)
                    Text(
                        text = modelState.lifecycleState.label,
                        color = modelStatusColor,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
                DiagnosticRow(
                    label = "Model",
                    value = "${variant.fileName} (${String.format(Locale.US, "%.1f", variant.sizeMb)} MiB)"
                )
                modelState.initLatencyMs?.let { initMs ->
                    DiagnosticRow(label = "Model Init Time", value = "$initMs ms")
                }
                Text(
                    text = uiState.whisperStatusDescription,
                    color = if (uiState.whisperStatus == SpeechEngineStatus.READY) Color(0xFF66BB6A) else Color(0xFFFFCC80),
                    fontSize = 12.sp
                )

                Text(
                    text = "Select Model Variant",
                    color = Color(0xFF9095A6),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    WhisperModelVariant.entries.chunked(2).forEach { rowVariants ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            rowVariants.forEach { option ->
                                val selected = variant == option
                                val installed = option in modelState.installedVariants
                                val btnLabel = buildString {
                                    append(option.id)
                                    if (installed) append(" *")
                                }
                                Button(
                                    onClick = { viewModel.selectWhisperModelVariant(option) },
                                    modifier = Modifier
                                        .weight(1f)
                                        .defaultMinSize(minHeight = 44.dp)
                                        .semantics {
                                            contentDescription = "Select ${option.displayName}, ${option.quantizationLabel}"
                                        },
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = if (selected) LocalDiagnosticAccent else Color(0xFF2B2E42),
                                        contentColor = if (selected) LocalTextOnAccent else Color.White
                                    )
                                ) {
                                    Text(
                                        text = btnLabel,
                                        fontSize = 11.sp,
                                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                                    )
                                }
                            }
                        }
                    }
                }

                if (modelState.lifecycleState == WhisperModelLifecycleState.DOWNLOADING) {
                    val progress = if (modelState.totalBytes > 0L) {
                        (modelState.downloadedBytes.toFloat() / modelState.totalBytes.toFloat()).coerceIn(0f, 1f)
                    } else 0f
                    LinearProgressIndicator(
                        progress = { progress },
                        modifier = Modifier.fillMaxWidth(),
                        color = LocalDiagnosticAccent,
                        trackColor = Color(0xFF2B2E42)
                    )
                    Text(
                        text = "Downloading: ${modelState.downloadedBytes / (1024 * 1024)} / ${modelState.totalBytes / (1024 * 1024)} MiB",
                        color = LocalDiagnosticAccent,
                        fontSize = 11.sp
                    )
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val isDownloading = modelState.lifecycleState == WhisperModelLifecycleState.DOWNLOADING
                    val isDownloaded = variant in modelState.installedVariants
                    if (!isDownloaded && !isDownloading) {
                        Button(
                            onClick = { viewModel.downloadSelectedWhisperModel() },
                            modifier = Modifier
                                .weight(1f)
                                .defaultMinSize(minHeight = 48.dp)
                                .semantics {
                                    contentDescription = "Download and verify ${variant.displayName}"
                                },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = LocalDiagnosticAccent,
                                contentColor = LocalTextOnAccent
                            )
                        ) {
                            Text("Download Model", fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
                        }
                    } else if (isDownloading) {
                        Button(
                            onClick = { viewModel.cancelWhisperModelDownload() },
                            modifier = Modifier
                                .weight(1f)
                                .defaultMinSize(minHeight = 48.dp)
                                .semantics { contentDescription = "Cancel Whisper model download" },
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFD32F2F))
                        ) {
                            Text("Cancel Download", color = Color.White, fontSize = 12.sp)
                        }
                    } else {
                        Button(
                            onClick = { viewModel.loadSelectedWhisperModel() },
                            enabled = modelState.lifecycleState == WhisperModelLifecycleState.MODEL_VERIFIED ||
                                modelState.lifecycleState == WhisperModelLifecycleState.ERROR,
                            modifier = Modifier
                                .weight(1f)
                                .defaultMinSize(minHeight = 48.dp)
                                .semantics { contentDescription = "Load selected Whisper model into RAM" },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = LocalDiagnosticAccent,
                                contentColor = LocalTextOnAccent
                            )
                        ) {
                            Text("Load Model", fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
                        }
                        Button(
                            onClick = { viewModel.unloadWhisperModel() },
                            enabled = modelState.lifecycleState == WhisperModelLifecycleState.READY &&
                                !uiState.whisperIsTranscribing,
                            modifier = Modifier
                                .weight(1f)
                                .defaultMinSize(minHeight = 48.dp)
                                .semantics { contentDescription = "Unload Whisper model from RAM" },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = Color(0xFF2B2E42),
                                contentColor = Color.White
                            )
                        ) {
                            Text("Unload", fontSize = 12.sp)
                        }
                        OutlinedButton(
                            onClick = { viewModel.deleteSelectedWhisperModel() },
                            enabled = !uiState.whisperIsTranscribing,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .semantics { contentDescription = "Delete downloaded Whisper model file" }
                        ) {
                            Text("Del", color = Color(0xFFE57373), fontSize = 12.sp)
                        }
                    }
                }

                modelState.errorMessage?.let { err ->
                    Text(text = err, color = Color(0xFFE57373), fontSize = 12.sp)
                }

                HorizontalDivider(color = Color(0xFF252536))

                DiagnosticRow(label = "PCM Recorder State", value = uiState.pcmRecorderState.name)
                DiagnosticRow(
                    label = "AudioFocus Held",
                    value = if (uiState.isPcmAudioFocusHeld) "Yes" else "No"
                )
                DiagnosticRow(
                    label = "WAV Playback",
                    value = if (uiState.isPlayingBackPcm) "Playing recorded audio" else "Idle"
                )
                uiState.lastPcmRecording?.let { rec ->
                    DiagnosticRow(
                        label = "Last WAV Capture",
                        value = "${rec.sampleRateHz} Hz, ${rec.durationMs} ms, peak=${rec.peakAmplitude}"
                    )
                    Text(
                        text = "Samples: ${rec.sampleCount} (${rec.bitsPerSample}-bit mono) -> ${rec.filePath}",
                        color = Color(0xFF9095A6),
                        fontSize = 11.sp
                    )
                }
                uiState.pcmError?.let { err ->
                    Text(text = err, color = Color(0xFFE57373), fontSize = 12.sp)
                }

                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(
                        onClick = { viewModel.startPcmRecording() },
                        enabled = uiState.pcmRecorderState != PcmRecorderState.RECORDING &&
                            !uiState.whisperIsTranscribing,
                        modifier = Modifier
                            .weight(1f)
                            .defaultMinSize(minHeight = 48.dp)
                            .semantics {
                                contentDescription = "Record 16 kilohertz speech for offline transcription"
                            },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = LocalDiagnosticAccent,
                            contentColor = LocalTextOnAccent
                        )
                    ) {
                        Text("Record Speech", fontWeight = FontWeight.SemiBold)
                    }
                    Button(
                        onClick = { viewModel.stopPcmRecording() },
                        enabled = uiState.pcmRecorderState == PcmRecorderState.RECORDING,
                        modifier = Modifier
                            .weight(1f)
                            .defaultMinSize(minHeight = 48.dp)
                            .semantics {
                                contentDescription = "Stop speech recording and save WAV file"
                            },
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFD32F2F))
                    ) {
                        Text("Stop Recording", color = Color.White)
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(
                        onClick = { viewModel.playLastPcmRecording() },
                        enabled = uiState.lastPcmRecording != null &&
                            uiState.pcmRecorderState != PcmRecorderState.RECORDING &&
                            !uiState.isPlayingBackPcm,
                        modifier = Modifier
                            .weight(1f)
                            .defaultMinSize(minHeight = 48.dp)
                            .semantics {
                                contentDescription = "Play back the last recorded local WAV audio file"
                            },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Color(0xFF2B2E42),
                            contentColor = Color.White
                        )
                    ) {
                        Text("Play Last WAV", fontWeight = FontWeight.Medium)
                    }
                    if (uiState.isPlayingBackPcm) {
                        Button(
                            onClick = { viewModel.stopPcmPlayback() },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .semantics { contentDescription = "Stop WAV playback" },
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFD32F2F))
                        ) {
                            Text("Stop Playback", color = Color.White)
                        }
                    }
                }

                HorizontalDivider(color = Color(0xFF252536))

                Text(
                    text = "Whisper Transcription Language (Transcribe Mode)",
                    color = Color(0xFF9095A6),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    WhisperSpeechLanguage.entries.forEach { lang ->
                        val isSelected = uiState.whisperLanguage == lang
                        Button(
                            onClick = { viewModel.selectWhisperLanguage(lang) },
                            modifier = Modifier
                                .weight(1f)
                                .defaultMinSize(minHeight = 44.dp)
                                .semantics {
                                    contentDescription = "Select Whisper transcription language ${lang.displayName}"
                                },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (isSelected) LocalDiagnosticAccent else Color(0xFF2B2E42),
                                contentColor = if (isSelected) LocalTextOnAccent else Color.White
                            )
                        ) {
                            Text(
                                text = lang.localeTag,
                                fontSize = 12.sp,
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium
                            )
                        }
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(
                        onClick = { viewModel.transcribeLastWavWithWhisper() },
                        enabled = uiState.lastPcmRecording != null &&
                            modelState.lifecycleState == WhisperModelLifecycleState.READY &&
                            !uiState.whisperIsTranscribing,
                        modifier = Modifier
                            .weight(1f)
                            .defaultMinSize(minHeight = 48.dp)
                            .semantics {
                                contentDescription = "Transcribe the last recorded WAV speech offline using Whisper"
                            },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = LocalDiagnosticAccent,
                            contentColor = LocalTextOnAccent
                        )
                    ) {
                        Text(
                            text = if (uiState.whisperIsTranscribing) "Transcribing..." else "Transcribe Last Recording",
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 12.sp
                        )
                    }
                    if (uiState.whisperIsTranscribing) {
                        Button(
                            onClick = { viewModel.cancelWhisperTranscription() },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .semantics { contentDescription = "Cancel Whisper transcription" },
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFD32F2F))
                        ) {
                            Text("Cancel", color = Color.White, fontSize = 12.sp)
                        }
                    }
                }

                uiState.whisperResult?.let { result ->
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(Color(0xFF1A1B2A))
                            .padding(12.dp)
                            .semantics { liveRegion = LiveRegionMode.Polite }
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(
                                text = "Whisper Recognized Text (${result.languageCode}):",
                                color = Color(0xFF9095A6),
                                fontSize = 11.sp
                            )
                            Text(
                                text = result.transcript.ifBlank { "(empty speech output)" },
                                color = LocalDiagnosticAccent,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            val expectedDevanagari = result.languageCode == "hi" || result.languageCode == "mr"
                            if (expectedDevanagari &&
                                result.transcript.isNotBlank() &&
                                !SpeechTranscriptValidator.containsDevanagari(result.transcript)
                            ) {
                                Text(
                                    text = "Accuracy warning: ${result.modelVariant.id} returned Latin script instead of Devanagari for '${result.languageCode}' (quantized Tiny multilingual limitation).",
                                    color = Color(0xFFFFCC80),
                                    fontSize = 11.sp
                                )
                            }
                            DiagnosticRow(label = "Audio Duration", value = "${result.audioDurationMs} ms")
                            DiagnosticRow(
                                label = "Inference Latency (${if (result.isColdRun) "Cold" else "Warm"})",
                                value = "${result.inferenceLatencyMs} ms (RTF ${String.format(Locale.US, "%.2f", result.realTimeFactor)})"
                            )
                            val memText = buildString {
                                result.processRssKb?.let { append("RSS ${it / 1024} MB") }
                                result.processPssKb?.let {
                                    if (isNotEmpty()) append(" / ")
                                    append("PSS ${it / 1024} MB")
                                }
                            }.ifBlank { "Unavailable" }
                            DiagnosticRow(label = "Process Memory", value = memText)
                        }
                    }
                }

                uiState.whisperError?.let { err ->
                    Text(
                        text = "Whisper Error: $err",
                        color = Color(0xFFE57373),
                        fontSize = 12.sp,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
                    )
                }

                uiState.whisperInterfaceTestOutput?.let { out ->
                    Text(
                        text = out,
                        color = Color(0xFF9095A6),
                        fontSize = 12.sp,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
                    )
                }
            }

            DiagnosticSectionCard(title = "Primary TTS Preferences & Offline Controls") {
                Text(
                    text = "Primary engine: Android Native TextToSpeech (non-network voices). Sarvam TTS remains optional online-only.",
                    color = Color(0xFF9095A6),
                    fontSize = 12.sp
                )
                Text(
                    text = "Preferred Language",
                    color = Color.White,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SupportedTtsLocale.entries.forEach { locale ->
                        val selected = uiState.ttsPreferences.preferredLocale == locale
                        Button(
                            onClick = { viewModel.setPreferredLocale(locale) },
                            modifier = Modifier
                                .weight(1f)
                                .defaultMinSize(minHeight = 48.dp)
                                .semantics {
                                    contentDescription = "Select ${locale.displayName} as preferred voice language"
                                },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (selected) LocalDiagnosticAccent else Color(0xFF232334),
                                contentColor = if (selected) LocalTextOnAccent else Color.White
                            )
                        ) {
                            Text(
                                text = locale.tag,
                                fontSize = 12.sp,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                            )
                        }
                    }
                }

                Text(
                    text = String.format(Locale.US, "Speech Rate: %.2fx", uiState.ttsPreferences.speechRate),
                    color = Color.White,
                    fontSize = 12.sp
                )
                Slider(
                    value = uiState.ttsPreferences.speechRate,
                    onValueChange = { viewModel.setSpeechRate(it) },
                    valueRange = TtsPreferences.MIN_RATE..TtsPreferences.MAX_RATE,
                    modifier = Modifier.semantics {
                        contentDescription = "Adjust speech rate between 0.5x and 2.0x"
                    },
                    colors = SliderDefaults.colors(
                        thumbColor = LocalDiagnosticAccent,
                        activeTrackColor = LocalDiagnosticAccent,
                        inactiveTrackColor = Color(0xFF2C2C3C)
                    )
                )

                Text(
                    text = String.format(Locale.US, "Pitch: %.2fx", uiState.ttsPreferences.pitch),
                    color = Color.White,
                    fontSize = 12.sp
                )
                Slider(
                    value = uiState.ttsPreferences.pitch,
                    onValueChange = { viewModel.setPitch(it) },
                    valueRange = TtsPreferences.MIN_PITCH..TtsPreferences.MAX_PITCH,
                    modifier = Modifier.semantics {
                        contentDescription = "Adjust speech pitch between 0.5x and 2.0x"
                    },
                    colors = SliderDefaults.colors(
                        thumbColor = LocalDiagnosticAccent,
                        activeTrackColor = LocalDiagnosticAccent,
                        inactiveTrackColor = Color(0xFF2C2C3C)
                    )
                )

                val activeLocale = uiState.ttsPreferences.preferredLocale
                val sampleTemplate = WarningTemplates.get(WarningTemplateKey.OBSTACLE_AHEAD, activeLocale)
                Text(
                    text = "Warning template (${activeLocale.tag}): $sampleTemplate",
                    color = Color(0xFF9095A6),
                    fontSize = 12.sp
                )
                Button(
                    onClick = { viewModel.speakWarningTemplateOffline(WarningTemplateKey.OBSTACLE_AHEAD) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .semantics {
                            contentDescription = "Speak multilingual warning template offline in ${activeLocale.displayName}"
                        },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = LocalDiagnosticAccent,
                        contentColor = LocalTextOnAccent
                    )
                ) {
                    Text("Speak Warning Template (${activeLocale.tag})", fontWeight = FontWeight.SemiBold)
                }

                HorizontalDivider(color = Color(0xFF232334))

                OutlinedTextField(
                    value = arbitrarySentence,
                    onValueChange = { arbitrarySentence = it },
                    label = { Text("Arbitrary Offline Verification Sentence", color = Color(0xFF9095A6)) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .semantics {
                            contentDescription = "Enter any custom English, Hindi, or Marathi sentence to verify offline speech synthesis"
                        },
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = Color.White,
                        unfocusedTextColor = Color.White,
                        focusedBorderColor = LocalDiagnosticAccent,
                        unfocusedBorderColor = Color(0xFF2C2C3C),
                        focusedContainerColor = Color(0xFF0F0F16),
                        unfocusedContainerColor = Color(0xFF0F0F16)
                    )
                )
                Button(
                    onClick = { viewModel.testArbitraryOfflineTts(activeLocale.tag, arbitrarySentence) },
                    enabled = arbitrarySentence.isNotBlank(),
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .semantics {
                            contentDescription = "Speak entered custom sentence offline in ${activeLocale.displayName}"
                        },
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2E7D32))
                ) {
                    Text("Speak Custom Sentence Offline (${activeLocale.tag})")
                }
            }

            DiagnosticSectionCard(title = "TextToSpeech Voices & Offline Synthesis") {
                DiagnosticRow(
                    label = "TTS Engine Ready",
                    value = if (uiState.isTtsReady) "Ready" else "Initializing / Unavailable"
                )
                DiagnosticRow(
                    label = "Installed Voices (Offline / Total)",
                    value = "${uiState.offlineVoiceCount} / ${uiState.totalVoiceCount}"
                )

                uiState.ttsLocaleResults.forEach { ttsLocale ->
                    HorizontalDivider(color = Color(0xFF232334))
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        DiagnosticRow(
                            label = "${ttsLocale.displayName} (${ttsLocale.localeTag})",
                            value = ttsLocale.languageAvailabilityLabel
                        )
                        DiagnosticRow(
                            label = "Offline Voice Found",
                            value = if (ttsLocale.offlineVoiceAvailable) {
                                ttsLocale.selectedVoiceName ?: "Yes"
                            } else {
                                "No offline voice installed"
                            }
                        )
                        Text(
                            text = "Synthesis status: ${ttsLocale.lastSynthesisStatus}",
                            color = if (ttsLocale.lastErrorCode != null || ttsLocale.lastSynthesisStatus.startsWith("Blocked")) {
                                Color(0xFFFFCC80)
                            } else {
                                Color(0xFF9095A6)
                            },
                            fontSize = 12.sp,
                            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
                        )
                        Button(
                            onClick = { viewModel.testOfflineTts(ttsLocale.localeTag) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 48.dp)
                                .semantics {
                                    contentDescription = "Test offline text to speech synthesis in ${ttsLocale.displayName}"
                                },
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2E7D32))
                        ) {
                            Text("Speak Offline Test (${ttsLocale.localeTag})")
                        }
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedButton(
                        onClick = { showAllVoices = !showAllVoices },
                        modifier = Modifier
                            .weight(1f)
                            .defaultMinSize(minHeight = 48.dp)
                            .semantics {
                                contentDescription = if (showAllVoices) {
                                    "Hide enumerated TextToSpeech voice list"
                                } else {
                                    "Show enumerated TextToSpeech voice list"
                                }
                            }
                    ) {
                        Text(if (showAllVoices) "Hide Voices" else "Show Voices (${uiState.totalVoiceCount})", color = Color.White)
                    }
                    OutlinedButton(
                        onClick = { viewModel.stopTts() },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .semantics { contentDescription = "Stop TextToSpeech playback" }
                    ) {
                        Text("Stop TTS", color = Color.White)
                    }
                }

                if (showAllVoices) {
                    val previewVoices = uiState.installedTtsVoices.filter {
                        it.localeTag.startsWith("en", ignoreCase = true) ||
                            it.localeTag.startsWith("hi", ignoreCase = true) ||
                            it.localeTag.startsWith("mr", ignoreCase = true)
                    }.ifEmpty { uiState.installedTtsVoices.take(20) }

                    previewVoices.forEach { voice ->
                        val networkLabel = if (voice.requiresNetwork) "Network required" else "Offline"
                        val installLabel = if (voice.isInstalled) "Installed" else "Not installed"
                        Text(
                            text = "• ${voice.localeTag} | ${voice.name} | $networkLabel | $installLabel",
                            color = Color(0xFF9095A6),
                            fontSize = 11.sp
                        )
                    }
                }
            }

            DiagnosticSectionCard(title = "Bluetooth Audio Status") {
                Text(
                    text = uiState.bluetoothAudio.routingNote,
                    color = Color(0xFFFFCC80),
                    fontSize = 12.sp
                )
                DiagnosticRow(
                    label = "BT Audio Outputs",
                    value = uiState.bluetoothAudio.connectedAudioOutputs.ifEmpty { listOf("None connected") }.joinToString()
                )
                DiagnosticRow(
                    label = "BT Audio Inputs",
                    value = uiState.bluetoothAudio.connectedAudioInputs.ifEmpty { listOf("None connected") }.joinToString()
                )
            }

            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}

@Composable
private fun DiagnosticSectionCard(
    title: String,
    content: @Composable ColumnScope.() -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, Color(0xFF2C2C3C), RoundedCornerShape(20.dp)),
        colors = CardDefaults.cardColors(containerColor = Color(0xFF13131D)),
        shape = RoundedCornerShape(20.dp)
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = title,
                color = Color.White,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.semantics { heading() }
            )
            content()
        }
    }
}

@Composable
private fun DiagnosticRow(label: String, value: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .semantics(mergeDescendants = true) {},
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(text = label, color = Color(0xFF7E8494), fontSize = 12.sp, modifier = Modifier.weight(1f))
        Text(
            text = value,
            color = Color.White,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold
        )
    }
}
