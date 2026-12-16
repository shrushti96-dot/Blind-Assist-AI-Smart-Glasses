package com.example.blindassistcompanion.presentation.settings

import androidx.compose.foundation.border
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
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import com.example.blindassistcompanion.domain.speech.SupportedTtsLocale
import com.example.blindassistcompanion.domain.speech.TtsPreferences
import com.example.blindassistcompanion.domain.speech.WhisperModelLifecycleState
import com.example.blindassistcompanion.presentation.speech.SpeechDiagnosticsViewModel
import java.util.Locale

private val SettingsAccentTeal = Color(0xFF80B8A8)
private val SettingsTextOnAccent = Color(0xFF142822)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    viewModel: SpeechDiagnosticsViewModel = hiltViewModel(),
    onOpenDeveloperDiagnostics: () -> Unit,
    onNavigateBack: () -> Unit
) {
    val uiState by viewModel.uiState.collectAsState()
    val prefs = uiState.ttsPreferences
    val isOfflineModelInstalled = com.example.blindassistcompanion.domain.speech.WhisperModelVariant.TINY_Q5_1 in
        uiState.whisperModelState.installedVariants
    val isDownloading = uiState.whisperModelState.lifecycleState == WhisperModelLifecycleState.DOWNLOADING

    Scaffold(
        containerColor = Color(0xFF0B0B0F),
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            text = "Settings",
                            color = Color.White,
                            fontSize = 20.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "Assistant language & voice preferences",
                            color = Color(0xFF7E8494),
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
            SettingsCard(title = "Assistant Language") {
                Text(
                    text = "Used consistently for voice recognition and spoken replies.",
                    color = Color(0xFF9095A6),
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
                                    contentDescription = "Select assistant language ${locale.displayName}"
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

            SettingsCard(title = "Voice Output Speed & Pitch") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("Speech Rate", color = Color(0xFF7E8494), fontSize = 12.sp)
                    Text(
                        "${String.format(Locale.US, "%.2f", prefs.speechRate)}x",
                        color = Color.White,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
                Slider(
                    value = prefs.speechRate,
                    onValueChange = { viewModel.setSpeechRate(it) },
                    valueRange = TtsPreferences.MIN_RATE..TtsPreferences.MAX_RATE,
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
                    Text("Voice Pitch", color = Color(0xFF7E8494), fontSize = 12.sp)
                    Text(
                        String.format(Locale.US, "%.2f", prefs.pitch),
                        color = Color.White,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
                Slider(
                    value = prefs.pitch,
                    onValueChange = { viewModel.setPitch(it) },
                    valueRange = TtsPreferences.MIN_PITCH..TtsPreferences.MAX_PITCH,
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

            SettingsCard(title = "Offline Speech Model") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Status", color = Color(0xFF7E8494), fontSize = 12.sp)
                    Text(
                        text = when {
                            isDownloading -> "Downloading..."
                            isOfflineModelInstalled -> "Assistant ready (Offline)"
                            else -> "One-time setup required"
                        },
                        color = if (isOfflineModelInstalled) Color(0xFF66BB6A) else SettingsAccentTeal,
                        fontSize = 12.sp,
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
                            viewModel.selectWhisperModelVariant(
                                com.example.blindassistcompanion.domain.speech.WhisperModelVariant.TINY_Q5_1
                            )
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
            }

            SettingsCard(title = "Developer Options") {
                Text(
                    text = "Detailed Whisper logs, WAV playback, and on-device STT telemetry.",
                    color = Color(0xFF9095A6),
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
