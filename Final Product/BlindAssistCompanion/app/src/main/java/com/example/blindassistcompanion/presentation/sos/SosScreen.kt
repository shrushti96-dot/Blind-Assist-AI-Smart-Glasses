package com.example.blindassistcompanion.presentation.sos

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val SosAccentTeal = Color(0xFF80B8A8)
private val SosOnTeal = Color(0xFF142822)
private val SosEmergencyRed = Color(0xFFD32F2F)
private val SosCardBg = Color(0xFF13131D)
private val SosMutedText = Color(0xFFB5BAC9)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SosScreen(
    viewModel: SosViewModel,
    autoTrigger: Boolean = false,
    onNavigateBack: () -> Unit,
    onAddEmergencyContact: () -> Unit = {},
    onSceneDescribe: () -> Unit = {},
    onAiAssistant: () -> Unit = {}
) {
    val emergencyContacts by viewModel.emergencyContacts.collectAsState()
    val isSosTriggered by viewModel.isSosTriggered.collectAsState()
    val statusMessage by viewModel.statusMessage.collectAsState()
    val deliveryState by viewModel.deliveryState.collectAsState()
    val isDryRunMode by viewModel.isDryRunMode.collectAsState()
    val dryRunSummary by viewModel.dryRunSummary.collectAsState()
    val emergencyPrefs by viewModel.emergencyPrefs.collectAsState()
    val countdownSec by viewModel.countdownRemainingSec.collectAsState()

    var showConfirmDialog by remember { mutableStateOf(false) }

    val permissionsLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { permissions ->
        val smsGranted = permissions[Manifest.permission.SEND_SMS] ?: false
        if (smsGranted || isDryRunMode) {
            if (emergencyPrefs.autoEmergencyConsentGranted || autoTrigger) {
                viewModel.triggerAutomatedPrioritySos(skipConsentCheck = true)
            } else {
                viewModel.triggerSos()
            }
        } else {
            viewModel.cancelEmergency()
        }
    }

    fun requestPermissionsAndTriggerSos(automated: Boolean = emergencyPrefs.autoEmergencyConsentGranted) {
        if (isDryRunMode) {
            if (automated) viewModel.triggerAutomatedPrioritySos(skipConsentCheck = true) else viewModel.triggerSos()
            return
        }
        permissionsLauncher.launch(
            arrayOf(
                Manifest.permission.SEND_SMS,
                Manifest.permission.CALL_PHONE,
                Manifest.permission.ACCESS_FINE_LOCATION,
                Manifest.permission.ACCESS_COARSE_LOCATION
            )
        )
    }

    LaunchedEffect(autoTrigger, emergencyPrefs.autoEmergencyConsentGranted) {
        if (autoTrigger && !isSosTriggered && countdownSec == null) {
            if (emergencyPrefs.autoEmergencyConsentGranted) {
                requestPermissionsAndTriggerSos(automated = true)
            } else {
                showConfirmDialog = true
            }
        }
    }

    if (showConfirmDialog) {
        AlertDialog(
            onDismissRequest = { showConfirmDialog = false },
            containerColor = SosCardBg,
            title = {
                Text(
                    text = "Confirm Emergency SOS",
                    color = Color.White,
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Text(
                    text = if (isDryRunMode) {
                        "Dry-run mode is enabled. No real SMS messages will be sent."
                    } else {
                        "This sends an SMS with your available location to ${emergencyContacts.size} emergency contact(s)."
                    },
                    color = SosMutedText
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showConfirmDialog = false
                        requestPermissionsAndTriggerSos()
                    },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = SosEmergencyRed, contentColor = Color.White)
                ) {
                    Text("Send SOS Now", fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                OutlinedButton(
                    onClick = {
                        showConfirmDialog = false
                        viewModel.cancelEmergency()
                    },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                ) {
                    Text("Cancel", color = Color.White)
                }
            }
        )
    }

    Scaffold(
        containerColor = Color(0xFF0B0B0F),
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("Emergency SOS", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 20.sp)
                        Text("Works independently of camera and AI", color = SosMutedText, fontSize = 12.sp)
                    }
                },
                navigationIcon = {
                    IconButton(
                        onClick = onNavigateBack,
                        modifier = Modifier.semantics { contentDescription = "Navigate back from Emergency SOS" }
                    ) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null, tint = Color.White)
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Color(0xFF0B0B0F))
            )
        }
    ) { paddingValues ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
                .padding(horizontal = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            item {
                Spacer(modifier = Modifier.height(8.dp))

                // Accessible TalkBack-compatible primary SOS trigger button (works with double-tap)
                Button(
                    onClick = { showConfirmDialog = true },
                    modifier = Modifier
                        .size(210.dp)
                        .semantics {
                            contentDescription = "Activate Emergency SOS. Double tap to confirm alert to emergency contacts."
                            stateDescription = deliveryState.label
                        },
                    shape = CircleShape,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = SosEmergencyRed,
                        contentColor = Color.White
                    )
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            text = if (isSosTriggered) "SOS ACTIVE" else "SEND SOS",
                            fontSize = 26.sp,
                            fontWeight = FontWeight.Bold,
                            textAlign = TextAlign.Center
                        )
                        Text(
                            text = "Tap to confirm",
                            fontSize = 13.sp,
                            color = Color(0xFFFFEBEE)
                        )
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))

                // Accessible live delivery status card
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(1.dp, Color(0xFF2C2C3C), RoundedCornerShape(16.dp))
                        .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Assertive },
                    colors = CardDefaults.cardColors(containerColor = SosCardBg),
                    shape = RoundedCornerShape(16.dp)
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = "SOS Status: ${deliveryState.label}",
                            color = if (isDryRunMode) Color(0xFFFFCC80) else SosAccentTeal,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = statusMessage.ifBlank { "Ready. Tap Send SOS or choose a manual action below." },
                            color = Color.White,
                            fontSize = 14.sp
                        )
                    }
                }
            }

            item {
                // Unified Priority SOS Action + accessible non-visual cancel / one-time consent
                Button(
                    onClick = { requestPermissionsAndTriggerSos(automated = true) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 58.dp)
                        .semantics { contentDescription = "Start automated SOS: 5 second countdown, SMS all contacts, call primary contact" },
                    shape = RoundedCornerShape(16.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = SosEmergencyRed,
                        contentColor = Color.White
                    )
                ) {
                    Text(
                        text = countdownSec?.let { "CANCEL / DISPATCH IN ${it}s" } ?: "Auto SOS (SMS All + Call #1)",
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp
                    )
                }

                Spacer(modifier = Modifier.height(10.dp))

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Button(
                        onClick = { viewModel.callPrimaryContact() },
                        modifier = Modifier
                            .weight(1f)
                            .defaultMinSize(minHeight = 52.dp)
                            .semantics { contentDescription = "Open phone dialer for primary emergency contact" },
                        shape = RoundedCornerShape(16.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = SosAccentTeal,
                            contentColor = SosOnTeal
                        )
                    ) {
                        Text("Call #1", fontWeight = FontWeight.Bold)
                    }
                    Button(
                        onClick = { requestPermissionsAndTriggerSos(automated = false) },
                        modifier = Modifier
                            .weight(1f)
                            .defaultMinSize(minHeight = 52.dp)
                            .semantics { contentDescription = "Send emergency SMS alerts with location" },
                        shape = RoundedCornerShape(16.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Color(0xFF422228),
                            contentColor = Color.White
                        )
                    ) {
                        Text("SMS All", fontWeight = FontWeight.Bold)
                    }
                }

                if (emergencyContacts.size > 1) {
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedButton(
                        onClick = { viewModel.callNextContact() },
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp)
                            .semantics { contentDescription = "Call next priority emergency contact if primary did not answer" },
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Text("Call Next Priority Contact (#2+)", color = Color.White, fontWeight = FontWeight.Medium)
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(1.dp, Color(0xFF2C2C3C), RoundedCornerShape(14.dp))
                        .background(SosCardBg, RoundedCornerShape(14.dp))
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                        Text("Auto Voice SOS Consent", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                        Text("Allows voice SOS to start 5s countdown without screen selection.", color = SosMutedText, fontSize = 11.sp)
                    }
                    Switch(
                        checked = emergencyPrefs.autoEmergencyConsentGranted,
                        onCheckedChange = { viewModel.setAutoEmergencyConsent(it) },
                        modifier = Modifier.semantics { contentDescription = "One-time automatic emergency SOS consent" },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = SosOnTeal,
                            checkedTrackColor = SosAccentTeal,
                            uncheckedThumbColor = SosMutedText,
                            uncheckedTrackColor = Color(0xFF2C2C3C)
                        )
                    )
                }

                Spacer(modifier = Modifier.height(10.dp))

                OutlinedButton(
                    onClick = { viewModel.cancelEmergency() },
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 52.dp)
                        .semantics { contentDescription = "Cancel emergency alert state" },
                    shape = RoundedCornerShape(16.dp)
                ) {
                    Text("Cancel Emergency", color = Color.White, fontWeight = FontWeight.SemiBold)
                }
            }

            item {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(1.dp, Color(0xFF2C2C3C), RoundedCornerShape(16.dp)),
                    colors = CardDefaults.cardColors(containerColor = SosCardBg),
                    shape = RoundedCornerShape(16.dp)
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Dev SOS Dry-Run Mode",
                                    color = Color.White,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 14.sp
                                )
                                Text(
                                    text = "Simulates SOS safely without contacting real emergency numbers",
                                    color = SosMutedText,
                                    fontSize = 12.sp
                                )
                            }
                            Switch(
                                checked = isDryRunMode,
                                onCheckedChange = { viewModel.setDryRunMode(it) },
                                modifier = Modifier.semantics {
                                    contentDescription = "Development SOS dry-run mode switch"
                                },
                                colors = SwitchDefaults.colors(
                                    checkedThumbColor = SosOnTeal,
                                    checkedTrackColor = SosAccentTeal,
                                    uncheckedThumbColor = SosMutedText,
                                    uncheckedTrackColor = Color(0xFF2C2C3C)
                                )
                            )
                        }
                        if (isDryRunMode) {
                            Button(
                                onClick = { viewModel.triggerSos() },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .defaultMinSize(minHeight = 48.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = SosAccentTeal,
                                    contentColor = SosOnTeal
                                )
                            ) {
                                Text("Run SOS Dry-Run Test (No Real SMS)", fontWeight = FontWeight.Bold)
                            }
                        }
                        dryRunSummary?.let { summary ->
                            Text(text = summary, color = Color(0xFFFFCC80), fontSize = 12.sp)
                        }
                    }
                }
            }

            item {
                Text(
                    text = "EMERGENCY CONTACTS",
                    color = SosMutedText,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.2.sp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .semantics { heading() },
                    textAlign = TextAlign.Start
                )
            }

            if (emergencyContacts.isEmpty()) {
                item {
                    Text(
                        text = "No emergency contacts saved yet. Add a priority contact below.",
                        color = Color(0xFFFFCC80),
                        fontSize = 14.sp,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }

            items(emergencyContacts) { contact ->
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(1.dp, Color(0xFF2C2C3C), RoundedCornerShape(18.dp))
                        .semantics(mergeDescendants = true) {},
                    colors = CardDefaults.cardColors(containerColor = SosCardBg),
                    shape = RoundedCornerShape(18.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(44.dp)
                                .clip(CircleShape)
                                .background(SosAccentTeal),
                            contentAlignment = Alignment.Center
                        ) {
                            val initials = contact.name.split(" ")
                                .mapNotNull { it.firstOrNull() }
                                .joinToString("")
                                .take(2)
                                .uppercase()
                            Text(initials, color = SosOnTeal, fontWeight = FontWeight.Bold)
                        }

                        Spacer(modifier = Modifier.width(16.dp))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                val isPrimary = emergencyContacts.firstOrNull()?.uuid == contact.uuid
                                Text(
                                    text = if (isPrimary) "${contact.name} (#1 Primary)" else contact.name,
                                    color = if (isPrimary) SosAccentTeal else Color.White,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 16.sp
                                )
                                Text("${contact.relationship} · ${contact.phoneNumber}", color = SosMutedText, fontSize = 14.sp)
                            }
                            if (emergencyContacts.firstOrNull()?.uuid != contact.uuid) {
                                OutlinedButton(
                                    onClick = { viewModel.setPrimaryEmergencyContact(contact.uuid) },
                                    modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                                ) {
                                    Text("Set #1", color = Color.White, fontSize = 12.sp)
                                }
                            }
                        }
                    }
                }
            }

            item {
                OutlinedButton(
                    onClick = onAddEmergencyContact,
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 52.dp)
                        .semantics { contentDescription = "Add a new emergency contact" },
                    shape = RoundedCornerShape(16.dp)
                ) {
                    Text("Add Emergency Contact", color = Color.White, fontWeight = FontWeight.Bold)
                }
                Spacer(modifier = Modifier.height(24.dp))
            }
        }
    }
}
