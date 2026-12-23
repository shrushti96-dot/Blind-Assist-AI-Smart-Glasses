package com.example.blindassistcompanion.presentation.settings

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.blindassistcompanion.domain.assistant.AssistantSessionStateMachine
import com.example.blindassistcompanion.domain.audio.AudioArbitrator
import com.example.blindassistcompanion.domain.cloud.CloudOperatingMode
import com.example.blindassistcompanion.domain.cloud.CloudUsageRepository
import com.example.blindassistcompanion.domain.hardware.BluetoothControlHandler
import com.example.blindassistcompanion.domain.navigation.SavedPlacesRepository
import com.example.blindassistcompanion.domain.performance.StandaloneDiagnosticLog
import com.example.blindassistcompanion.domain.repository.TtsPreferencesRepository
import com.example.blindassistcompanion.domain.speech.SupportedTtsLocale
import com.example.blindassistcompanion.domain.speech.TtsPreferences
import com.example.blindassistcompanion.domain.speech.WhisperModelLifecycleState
import com.example.blindassistcompanion.domain.speech.WhisperModelVariant
import com.example.blindassistcompanion.domain.vision.GemmaModelStatus
import com.example.blindassistcompanion.domain.vision.OfflineVisualAiEngine
import com.example.blindassistcompanion.presentation.speech.SpeechDiagnosticsViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.launch
import java.util.Locale
import javax.inject.Inject

private val SettingsAccentTeal = Color(0xFF80B8A8)
private val SettingsTextOnAccent = Color(0xFF142822)

@HiltViewModel
class AssistiveAudioSettingsViewModel @Inject constructor(
    private val audioArbitrator: AudioArbitrator,
    private val bluetoothControlHandler: BluetoothControlHandler,
    private val assistantSessionStateMachine: AssistantSessionStateMachine,
    private val savedPlacesRepository: SavedPlacesRepository,
    private val offlineVisualAiEngine: OfflineVisualAiEngine,
    private val cloudUsageRepository: CloudUsageRepository,
    private val ttsPreferencesRepository: TtsPreferencesRepository
) : ViewModel() {
    val isBluetoothConnected = audioArbitrator.isBluetoothAudioConnected
    val bluetoothDeviceName = audioArbitrator.bluetoothDeviceName
    val speakerFallbackEnabled = audioArbitrator.speakerFallbackEnabled
    val conversationMode = assistantSessionStateMachine.conversationMode
    val savedPlaces = savedPlacesRepository.savedPlaces
    val gemmaModelInfo = offlineVisualAiEngine.modelInfo
    val cloudLimits = cloudUsageRepository.limits
    val cloudLedger = cloudUsageRepository.ledger
    val buttonNote = bluetoothControlHandler.buttonCapabilityNote

    fun importGemmaModel(uri: Uri) {
        viewModelScope.launch {
            offlineVisualAiEngine.importModelFromUri(uri)
        }
    }

    fun setSpeakerFallback(enabled: Boolean) {
        audioArbitrator.setSpeakerFallbackEnabled(enabled)
    }

    fun setConversationMode(enabled: Boolean) {
        assistantSessionStateMachine.setConversationMode(enabled)
    }

    fun saveHomeDestination(addressOrQuery: String) {
        savedPlacesRepository.saveHomeDestination(addressOrQuery)
    }

    fun saveCustomPlace(label: String, addressOrQuery: String) {
        savedPlacesRepository.savePlace(label, addressOrQuery)
    }

    fun removeSavedPlace(id: String) {
        savedPlacesRepository.removePlace(id)
    }

    fun refreshAudioDevices() {
        bluetoothControlHandler.refreshConnectedAudioDevices()
    }

    fun setLocalOnlyFreeMode(enabled: Boolean) {
        cloudUsageRepository.updateLimits {
            it.copy(
                operatingMode = if (enabled) {
                    CloudOperatingMode.LOCAL_ONLY_FREE
                } else {
                    CloudOperatingMode.LOCAL_FIRST_HYBRID
                }
            )
        }
    }

    fun setAllowCloudGeminiFallback(enabled: Boolean) {
        cloudUsageRepository.updateLimits { it.copy(allowCloudGeminiFallback = enabled) }
    }

    fun setPreferOnlineVision(enabled: Boolean) {
        cloudUsageRepository.updateLimits { it.copy(preferOnlineVisionWhenAvailable = enabled) }
    }

    fun setDailySarvamLimitSeconds(seconds: Int) {
        cloudUsageRepository.updateLimits {
            it.copy(
                dailySarvamAudioSecondsLimit = seconds,
                monthlySarvamAudioSecondsLimit = maxOf(it.monthlySarvamAudioSecondsLimit, seconds * 10)
            )
        }
    }

    fun setDailyGeminiLimit(calls: Int) {
        cloudUsageRepository.updateLimits {
            it.copy(
                dailyGeminiCallsLimit = calls,
                monthlyGeminiCallsLimit = maxOf(it.monthlyGeminiCallsLimit, calls * 10)
            )
        }
    }

    fun resetCloudUsageCounters() {
        cloudUsageRepository.resetUsageAndCooldowns()
    }

    fun setSessionInactivityTimeoutSec(seconds: Int) {
        ttsPreferencesRepository.setSessionInactivityTimeoutSec(seconds)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    viewModel: SpeechDiagnosticsViewModel = hiltViewModel(),
    audioSettingsViewModel: AssistiveAudioSettingsViewModel = hiltViewModel(),
    onOpenEmergencyContacts: () -> Unit = {},
    onOpenDeviceStatus: () -> Unit = {},
    onOpenDeveloperDiagnostics: () -> Unit,
    onNavigateBack: () -> Unit
) {
    val uiState by viewModel.uiState.collectAsState()
    val btConnected by audioSettingsViewModel.isBluetoothConnected.collectAsState()
    val btDeviceName by audioSettingsViewModel.bluetoothDeviceName.collectAsState()
    val speakerFallback by audioSettingsViewModel.speakerFallbackEnabled.collectAsState()
    val conversationMode by audioSettingsViewModel.conversationMode.collectAsState()
    val savedPlaces by audioSettingsViewModel.savedPlaces.collectAsState()
    val gemmaModelInfo by audioSettingsViewModel.gemmaModelInfo.collectAsState()
    val cloudLimits by audioSettingsViewModel.cloudLimits.collectAsState()
    val cloudLedger by audioSettingsViewModel.cloudLedger.collectAsState()
    val context = LocalContext.current
    var logExportStatus by remember { mutableStateOf<String?>(null) }

    val exportLogLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/plain")
    ) { uri ->
        uri?.let { dest ->
            val res = StandaloneDiagnosticLog.exportToUri(context, dest)
            logExportStatus = res.fold(
                onSuccess = { bytes -> "Exported standalone log ($bytes chars)." },
                onFailure = { err -> "Export failed: ${err.localizedMessage}" }
            )
        }
    }

    val gemmaPickerLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        uri?.let { audioSettingsViewModel.importGemmaModel(it) }
    }

    val savedHomeText = savedPlaces.firstOrNull { it.isHome }?.addressOrQuery.orEmpty()
    var homeInput by remember(savedHomeText) { mutableStateOf(savedHomeText) }
    var customPlaceLabel by remember { mutableStateOf("") }
    var customPlaceAddress by remember { mutableStateOf("") }

    val prefs = uiState.ttsPreferences
    val isOfflineModelInstalled = (WhisperModelVariant.TINY_Q5_1 in uiState.whisperModelState.installedVariants) ||
        (WhisperModelVariant.BASE_Q5_1 in uiState.whisperModelState.installedVariants)
    val isDownloading = uiState.whisperModelState.lifecycleState == WhisperModelLifecycleState.DOWNLOADING

    Scaffold(
        containerColor = Color(0xFF0B0B0F),
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            text = "Accessible Settings",
                            color = Color.White,
                            fontSize = 20.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "Language, contacts, Bluetooth & camera setup",
                            color = Color(0xFF9095A6),
                            fontSize = 12.sp
                        )
                    }
                },
                navigationIcon = {
                    IconButton(
                        onClick = onNavigateBack,
                        modifier = Modifier.semantics {
                            contentDescription = "Navigate back from settings"
                        }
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
                .padding(horizontal = 20.dp, vertical = 12.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            SettingsCard(title = "Language Preference") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                        Text(
                            text = "Automatic language detection",
                            color = Color.White,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "Detect English, Hindi, or Marathi automatically on every utterance.",
                            color = Color(0xFFB5BAC9),
                            fontSize = 12.sp
                        )
                    }
                    Switch(
                        checked = prefs.autoDetectLanguage,
                        onCheckedChange = { viewModel.setAutoDetectLanguage(it) },
                        modifier = Modifier.semantics {
                            contentDescription = "Automatic language detection"
                            stateDescription = if (prefs.autoDetectLanguage) "Enabled" else "Disabled"
                        },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = SettingsTextOnAccent,
                            checkedTrackColor = SettingsAccentTeal,
                            uncheckedThumbColor = Color.White,
                            uncheckedTrackColor = Color(0xFF2B2E42)
                        )
                    )
                }

                Text(
                    text = "Manual fallback language (greeting and manual override):",
                    color = Color(0xFFB5BAC9),
                    fontSize = 12.sp
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    SupportedTtsLocale.entries.forEach { locale ->
                        val selected = prefs.preferredLocale == locale
                        Button(
                            onClick = { viewModel.setPreferredLocale(locale) },
                            modifier = Modifier
                                .weight(1f)
                                .defaultMinSize(minHeight = 48.dp)
                                .semantics {
                                    contentDescription = "Select fallback language ${locale.displayName}"
                                    stateDescription = if (selected) "Selected" else "Not selected"
                                },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (selected) SettingsAccentTeal else Color(0xFF2B2E42),
                                contentColor = if (selected) SettingsTextOnAccent else Color.White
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
            }

            SettingsCard(title = "Saved Places & Navigation") {
                Text(
                    text = "Set your Home destination or frequent places for voice walking directions via Google Maps.",
                    color = Color(0xFFB5BAC9),
                    fontSize = 12.sp
                )
                OutlinedTextField(
                    value = homeInput,
                    onValueChange = { homeInput = it },
                    label = { Text("Home address or landmark", color = Color(0xFFB5BAC9)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = SettingsAccentTeal,
                        unfocusedBorderColor = Color(0xFF2C2C3C),
                        focusedTextColor = Color.White,
                        unfocusedTextColor = Color.White
                    )
                )
                Button(
                    onClick = { audioSettingsViewModel.saveHomeDestination(homeInput) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .semantics { contentDescription = "Save Home destination" },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = SettingsAccentTeal,
                        contentColor = SettingsTextOnAccent
                    )
                ) {
                    Text("Save Home", fontWeight = FontWeight.SemiBold)
                }

                OutlinedTextField(
                    value = customPlaceLabel,
                    onValueChange = { customPlaceLabel = it },
                    label = { Text("Place name (e.g., Office, Clinic)", color = Color(0xFFB5BAC9)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = SettingsAccentTeal,
                        unfocusedBorderColor = Color(0xFF2C2C3C),
                        focusedTextColor = Color.White,
                        unfocusedTextColor = Color.White
                    )
                )
                OutlinedTextField(
                    value = customPlaceAddress,
                    onValueChange = { customPlaceAddress = it },
                    label = { Text("Destination address", color = Color(0xFFB5BAC9)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = SettingsAccentTeal,
                        unfocusedBorderColor = Color(0xFF2C2C3C),
                        focusedTextColor = Color.White,
                        unfocusedTextColor = Color.White
                    )
                )
                OutlinedButton(
                    onClick = {
                        audioSettingsViewModel.saveCustomPlace(customPlaceLabel, customPlaceAddress)
                        customPlaceLabel = ""
                        customPlaceAddress = ""
                    },
                    enabled = customPlaceLabel.isNotBlank() && customPlaceAddress.isNotBlank(),
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .semantics { contentDescription = "Add saved destination" }
                ) {
                    Text("Add Destination", color = Color.White)
                }

                savedPlaces.forEach { place ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                            Text(
                                text = place.label,
                                color = SettingsAccentTeal,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = place.addressOrQuery,
                                color = Color(0xFFD5D9E4),
                                fontSize = 12.sp
                            )
                        }
                        OutlinedButton(
                            onClick = { audioSettingsViewModel.removeSavedPlace(place.id) },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .semantics { contentDescription = "Remove saved place ${place.label}" }
                        ) {
                            Text("Remove", color = Color.White, fontSize = 12.sp)
                        }
                    }
                }
            }

            SettingsCard(title = "Voice Speed & Pitch") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("Speech Rate", color = Color(0xFFB5BAC9), fontSize = 13.sp)
                    Text(
                        "${String.format(Locale.US, "%.2f", prefs.speechRate)}x",
                        color = Color.White,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
                Slider(
                    value = prefs.speechRate,
                    onValueChange = { viewModel.setSpeechRate(it) },
                    valueRange = TtsPreferences.MIN_RATE..TtsPreferences.MAX_RATE,
                    modifier = Modifier.semantics { contentDescription = "Voice speech rate slider" },
                    colors = SliderDefaults.colors(
                        thumbColor = SettingsAccentTeal,
                        activeTrackColor = SettingsAccentTeal,
                        inactiveTrackColor = Color(0xFF2B2E42)
                    )
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("Voice Pitch", color = Color(0xFFB5BAC9), fontSize = 13.sp)
                    Text(
                        String.format(Locale.US, "%.2f", prefs.pitch),
                        color = Color.White,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
                Slider(
                    value = prefs.pitch,
                    onValueChange = { viewModel.setPitch(it) },
                    valueRange = TtsPreferences.MIN_PITCH..TtsPreferences.MAX_PITCH,
                    modifier = Modifier.semantics { contentDescription = "Voice pitch slider" },
                    colors = SliderDefaults.colors(
                        thumbColor = SettingsAccentTeal,
                        activeTrackColor = SettingsAccentTeal,
                        inactiveTrackColor = Color(0xFF2B2E42)
                    )
                )

                Button(
                    onClick = { viewModel.testOfflineTts(prefs.preferredLocale.tag) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .semantics { contentDescription = "Test spoken voice output in selected language" },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = SettingsAccentTeal,
                        contentColor = SettingsTextOnAccent
                    )
                ) {
                    Text("Test Voice Output", fontWeight = FontWeight.SemiBold)
                }
            }

            SettingsCard(title = "Emergency Contacts") {
                Text(
                    text = "Manage priority contacts who receive SOS SMS alerts and emergency calls.",
                    color = Color(0xFFB5BAC9),
                    fontSize = 13.sp
                )
                Button(
                    onClick = onOpenEmergencyContacts,
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .semantics { contentDescription = "Manage emergency contacts and family list" },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = SettingsAccentTeal,
                        contentColor = SettingsTextOnAccent
                    )
                ) {
                    Text("Manage Emergency Contacts", fontWeight = FontWeight.SemiBold)
                }
            }

            SettingsCard(title = "Bluetooth Glasses & Speaker Routing") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("Audio Output", color = Color(0xFFB5BAC9), fontSize = 13.sp)
                    Text(
                        text = if (btConnected) {
                            "Connected (${btDeviceName ?: "Bluetooth Audio"})"
                        } else {
                            "Disconnected"
                        },
                        color = if (btConnected) SettingsAccentTeal else Color(0xFFFFCC80),
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .clickable(role = Role.Switch) {
                            audioSettingsViewModel.setSpeakerFallback(!speakerFallback)
                        }
                        .semantics(mergeDescendants = true) {
                            contentDescription = "Allow phone speaker fallback when Bluetooth audio disconnects"
                            stateDescription = if (speakerFallback) "Enabled" else "Muted for privacy"
                        },
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Phone speaker fallback if Bluetooth disconnects",
                        color = Color.White,
                        fontSize = 13.sp,
                        modifier = Modifier.weight(1f)
                    )
                    Switch(
                        checked = speakerFallback,
                        onCheckedChange = null,
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = SettingsTextOnAccent,
                            checkedTrackColor = SettingsAccentTeal,
                            uncheckedThumbColor = Color(0xFF9095A6),
                            uncheckedTrackColor = Color(0xFF2B2E42)
                        )
                    )
                }
                Text(
                    text = audioSettingsViewModel.buttonNote,
                    color = Color(0xFFB5BAC9),
                    fontSize = 12.sp
                )
                OutlinedButton(
                    onClick = { audioSettingsViewModel.refreshAudioDevices() },
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .semantics { contentDescription = "Refresh Bluetooth audio connection state" }
                ) {
                    Text("Refresh Bluetooth Audio State", color = Color.White)
                }
            }

            SettingsCard(title = "Camera Configuration") {
                Text(
                    text = "Target hardware: DFRobot ESP32-S3 OV3660 over local Wi-Fi (Stage 3 integration).",
                    color = Color(0xFFB5BAC9),
                    fontSize = 13.sp
                )
                OutlinedButton(
                    onClick = onOpenDeviceStatus,
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .semantics { contentDescription = "Open camera and device status" }
                ) {
                    Text("Check Camera & Device Status", color = Color.White)
                }
            }

            SettingsCard(title = "Offline Resource Setup") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Offline Speech", color = Color(0xFFB5BAC9), fontSize = 13.sp)
                    Text(
                        text = when {
                            isDownloading -> "Downloading..."
                            isOfflineModelInstalled -> "Assistant ready"
                            else -> "One-time setup required"
                        },
                        color = if (isOfflineModelInstalled) SettingsAccentTeal else Color(0xFFFFCC80),
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold
                    )
                }

                if (isDownloading) {
                    val prog = if (uiState.whisperModelState.totalBytes > 0L) {
                        (uiState.whisperModelState.downloadedBytes.toFloat() /
                            uiState.whisperModelState.totalBytes.toFloat()).coerceIn(0f, 1f)
                    } else 0f
                    LinearProgressIndicator(
                        progress = { prog },
                        modifier = Modifier.fillMaxWidth(),
                        color = SettingsAccentTeal,
                        trackColor = Color(0xFF2B2E42)
                    )
                } else if (!isOfflineModelInstalled) {
                    Button(
                        onClick = {
                            viewModel.selectWhisperModelVariant(WhisperModelVariant.TINY_Q5_1)
                            viewModel.downloadSelectedWhisperModel()
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp)
                            .semantics { contentDescription = "Run one-time offline speech model setup" },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = SettingsAccentTeal,
                            contentColor = SettingsTextOnAccent
                        )
                    ) {
                        Text("One-time Offline Setup (31 MB)", fontWeight = FontWeight.SemiBold)
                    }
                }

                Spacer(modifier = Modifier.height(6.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Offline Gemma 4 E2B", color = Color(0xFFB5BAC9), fontSize = 13.sp)
                    Text(
                        text = gemmaModelInfo.status.label,
                        color = if (gemmaModelInfo.status == GemmaModelStatus.READY) SettingsAccentTeal else Color(0xFFFFCC80),
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
                Text(
                    text = "Model: ${gemmaModelInfo.modelId} (~2.59 GB .litertlm). Import once to enable offline scene Q&A; persists across APK updates.",
                    color = Color(0xFF9095A6),
                    fontSize = 12.sp
                )
                gemmaModelInfo.errorMessage?.let { err ->
                    Text(text = err, color = Color(0xFFFF8A80), fontSize = 12.sp)
                }
                OutlinedButton(
                    onClick = { gemmaPickerLauncher.launch(arrayOf("*/*")) },
                    enabled = gemmaModelInfo.status != GemmaModelStatus.VERIFYING,
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .semantics { contentDescription = "Import local Gemma 4 E2B litertlm model file" }
                ) {
                    Text(
                        text = when (gemmaModelInfo.status) {
                            GemmaModelStatus.VERIFYING -> "Verifying SHA-256..."
                            GemmaModelStatus.READY -> "Re-import Verified Gemma (.litertlm)"
                            else -> "Import gemma-4-E2B-it.litertlm"
                        },
                        color = Color.White
                    )
                }
            }

            SettingsCard(title = "Cost & Cloud Usage Limits") {
                val isLocalOnlyFree = cloudLimits.operatingMode == CloudOperatingMode.LOCAL_ONLY_FREE
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .clickable(role = Role.Switch) {
                            audioSettingsViewModel.setLocalOnlyFreeMode(!isLocalOnlyFree)
                        }
                        .semantics(mergeDescendants = true) {
                            contentDescription = "100 percent free local only mode without paid cloud APIs"
                            stateDescription = if (isLocalOnlyFree) "Enabled" else "Local-first hybrid"
                        },
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                        Text(
                            text = "100% Free Local-Only Mode",
                            color = Color.White,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "Blocks all paid cloud calls; OCR, object detection, TTS and SOS stay free.",
                            color = Color(0xFFB5BAC9),
                            fontSize = 12.sp
                        )
                    }
                    Switch(
                        checked = isLocalOnlyFree,
                        onCheckedChange = null,
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = SettingsTextOnAccent,
                            checkedTrackColor = SettingsAccentTeal,
                            uncheckedThumbColor = Color.White,
                            uncheckedTrackColor = Color(0xFF2B2E42)
                        )
                    )
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .clickable(enabled = !isLocalOnlyFree, role = Role.Switch) {
                            audioSettingsViewModel.setAllowCloudGeminiFallback(!cloudLimits.allowCloudGeminiFallback)
                        }
                        .semantics(mergeDescendants = true) {
                            contentDescription = "Allow optional Gemini cloud fallback when local Gemma is unavailable"
                            stateDescription = if (!isLocalOnlyFree && cloudLimits.allowCloudGeminiFallback) "Enabled" else "Disabled"
                        },
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                        Text(
                            text = "Optional Gemini Cloud Fallback",
                            color = Color.White,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "Only used for complex questions if offline Gemma is unavailable.",
                            color = Color(0xFFB5BAC9),
                            fontSize = 12.sp
                        )
                    }
                    Switch(
                        checked = !isLocalOnlyFree && cloudLimits.allowCloudGeminiFallback,
                        onCheckedChange = null,
                        enabled = !isLocalOnlyFree,
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = SettingsTextOnAccent,
                            checkedTrackColor = SettingsAccentTeal,
                            uncheckedThumbColor = Color.White,
                            uncheckedTrackColor = Color(0xFF2B2E42)
                        )
                    )
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .clickable(enabled = !isLocalOnlyFree && cloudLimits.allowCloudGeminiFallback, role = Role.Switch) {
                            audioSettingsViewModel.setPreferOnlineVision(!cloudLimits.preferOnlineVisionWhenAvailable)
                        }
                        .semantics(mergeDescendants = true) {
                            contentDescription = "Prefer fast online Gemini hybrid when internet and API key are configured"
                            stateDescription = if (!isLocalOnlyFree && cloudLimits.preferOnlineVisionWhenAvailable) "Enabled" else "Local Gemma first"
                        },
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                        Text(
                            text = "Fast Online Hybrid (V1 Speed)",
                            color = Color.White,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "Uses fast Gemini Flash when online & key configured; auto-switches to local Gemma offline.",
                            color = Color(0xFFB5BAC9),
                            fontSize = 12.sp
                        )
                    }
                    Switch(
                        checked = !isLocalOnlyFree && cloudLimits.allowCloudGeminiFallback && cloudLimits.preferOnlineVisionWhenAvailable,
                        onCheckedChange = null,
                        enabled = !isLocalOnlyFree && cloudLimits.allowCloudGeminiFallback,
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = SettingsTextOnAccent,
                            checkedTrackColor = SettingsAccentTeal,
                            uncheckedThumbColor = Color.White,
                            uncheckedTrackColor = Color(0xFF2B2E42)
                        )
                    )
                }

                Text(
                    text = "Daily Cloud Speech Cap: ${cloudLimits.dailySarvamAudioSecondsLimit}s (${cloudLimits.monthlySarvamAudioSecondsLimit}s/mo)",
                    color = Color(0xFFD5D9E4),
                    fontSize = 12.sp
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    listOf(60, 180, 300, 600).forEach { capSec ->
                        val selected = cloudLimits.dailySarvamAudioSecondsLimit == capSec
                        OutlinedButton(
                            onClick = { audioSettingsViewModel.setDailySarvamLimitSeconds(capSec) },
                            modifier = Modifier
                                .weight(1f)
                                .defaultMinSize(minHeight = 48.dp)
                                .semantics { contentDescription = "Set daily speech cloud limit to $capSec seconds" }
                        ) {
                            Text(
                                text = "${capSec}s",
                                color = if (selected) SettingsAccentTeal else Color.White,
                                fontSize = 12.sp,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal
                            )
                        }
                    }
                }

                Text(
                    text = "Daily Gemini Vision Cap: ${cloudLimits.dailyGeminiCallsLimit} calls (${cloudLimits.monthlyGeminiCallsLimit}/mo)",
                    color = Color(0xFFD5D9E4),
                    fontSize = 12.sp
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    listOf(0, 15, 30, 50).forEach { capCalls ->
                        val selected = cloudLimits.dailyGeminiCallsLimit == capCalls
                        OutlinedButton(
                            onClick = { audioSettingsViewModel.setDailyGeminiLimit(capCalls) },
                            modifier = Modifier
                                .weight(1f)
                                .defaultMinSize(minHeight = 48.dp)
                                .semantics { contentDescription = "Set daily Gemini call limit to $capCalls" }
                        ) {
                            Text(
                                text = "$capCalls",
                                color = if (selected) SettingsAccentTeal else Color.White,
                                fontSize = 12.sp,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal
                            )
                        }
                    }
                }

                Text(
                    text = "Usage Today: ${cloudLedger.dailySarvamSecondsUsed}s Sarvam audio · ${cloudLedger.dailyGeminiCalls} Gemini calls\n" +
                        "Usage Month: ${cloudLedger.monthlySarvamSecondsUsed}s Sarvam audio · ${cloudLedger.monthlyGeminiCalls} Gemini calls\n" +
                        "VAD Silence Saved: ${cloudLedger.blockedVadSilenceCount} · Dedup/Quota Blocked: ${cloudLedger.blockedDuplicateCount}/${cloudLedger.blockedQuotaCount}",
                    color = Color(0xFFB5BAC9),
                    fontSize = 12.sp
                )
                cloudLedger.lastBlockedReason?.let { reason ->
                    Text(text = "Last Governance Note: $reason", color = Color(0xFFFFCC80), fontSize = 12.sp)
                }
                OutlinedButton(
                    onClick = { audioSettingsViewModel.resetCloudUsageCounters() },
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .semantics { contentDescription = "Reset cloud usage counters and provider cooldowns" }
                ) {
                    Text("Reset Cloud Counters & Cooldowns", color = Color.White)
                }
            }

            SettingsCard(title = "Advanced / Developer Settings") {
                Text(
                    text = "Technical speech telemetry, WAV test recording, and manual model loading.",
                    color = Color(0xFFB5BAC9),
                    fontSize = 12.sp
                )
                OutlinedButton(
                    onClick = onOpenDeveloperDiagnostics,
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .semantics { contentDescription = "Open advanced speech and audio developer diagnostics" }
                ) {
                    Text("Advanced Speech & Audio Diagnostics", color = Color.White)
                }
                OutlinedButton(
                    onClick = { exportLogLauncher.launch("neuroedge_standalone_log.txt") },
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .semantics { contentDescription = "Export privacy-safe standalone diagnostic log file" }
                ) {
                    Text("Export Standalone Diagnostic Log", color = Color.White)
                }
                logExportStatus?.let { status ->
                    Text(text = status, color = SettingsAccentTeal, fontSize = 12.sp)
                }
            }

            SettingsCard(title = "Assistant Conversation") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                        Text(
                            text = "Follow-up conversation mode",
                            color = Color.White,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "Keep listening for another question right after speaking a reply.",
                            color = Color(0xFFB5BAC9),
                            fontSize = 12.sp
                        )
                    }
                    Switch(
                        checked = conversationMode,
                        onCheckedChange = { audioSettingsViewModel.setConversationMode(it) },
                        modifier = Modifier.semantics {
                            contentDescription = "Follow-up conversation mode"
                            stateDescription = if (conversationMode) "Enabled" else "Disabled"
                        },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = SettingsTextOnAccent,
                            checkedTrackColor = SettingsAccentTeal,
                            uncheckedThumbColor = Color.White,
                            uncheckedTrackColor = Color(0xFF2B2E42)
                        )
                    )
                }

                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "Listening Inactivity Timeout: ${prefs.sessionInactivityTimeoutSec} seconds",
                    color = Color(0xFFD5D9E4),
                    fontSize = 12.sp
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    listOf(30, 60).forEach { timeoutSec ->
                        val selected = prefs.sessionInactivityTimeoutSec == timeoutSec
                        OutlinedButton(
                            onClick = { audioSettingsViewModel.setSessionInactivityTimeoutSec(timeoutSec) },
                            modifier = Modifier
                                .weight(1f)
                                .defaultMinSize(minHeight = 48.dp)
                                .semantics { contentDescription = "Set listening inactivity timeout to $timeoutSec seconds" }
                        ) {
                            Text(
                                text = "${timeoutSec}s",
                                color = if (selected) SettingsAccentTeal else Color.White,
                                fontSize = 13.sp,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal
                            )
                        }
                    }
                }
            }

            SettingsCard(title = "About NeuroEdge") {
                Text(
                    text = "NeuroEdge — Assistive Companion V2",
                    color = Color.White,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = "Developed by Team NeuroEdge",
                    color = SettingsAccentTeal,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium
                )
                Text("Samarth Kale", color = Color(0xFFD5D9E4), fontSize = 13.sp)
                Text("Shrushti Shinde", color = Color(0xFFD5D9E4), fontSize = 13.sp)
                Text("Shrikant Kudale", color = Color(0xFFD5D9E4), fontSize = 13.sp)
            }

            Spacer(modifier = Modifier.height(12.dp))
        }
    }
}

@Composable
private fun SettingsCard(
    title: String,
    content: @Composable () -> Unit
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
