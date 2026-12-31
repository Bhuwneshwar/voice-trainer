package com.voicetrainer.app.ui.screens.tester

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BluetoothAudio
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.FileOpen
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import com.voicetrainer.app.ui.components.SectionHeader
import com.voicetrainer.app.ui.components.StatusBadge
import com.voicetrainer.app.ui.components.VoiceCard
import com.voicetrainer.app.ui.components.formatDurationMs
import com.voicetrainer.app.ui.theme.AmberWarning
import com.voicetrainer.app.ui.theme.CoralError
import com.voicetrainer.app.ui.theme.CyanPrimary
import com.voicetrainer.app.ui.theme.EmeraldSuccess
import com.voicetrainer.app.ui.theme.NavyDeep
import com.voicetrainer.app.ui.theme.PurpleAccent
import com.voicetrainer.app.ui.theme.TextSecondary
import kotlin.math.roundToInt

@Composable
fun ModelTesterScreen(
    viewModel: ModelTesterViewModel = viewModel()
) {
    val state by viewModel.uiState.collectAsState()
    val lifecycleOwner = LocalLifecycleOwner.current

    val micPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        viewModel.onMicPermissionResult(granted)
    }

    val btPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { _ ->
        viewModel.onBluetoothPermissionResult()
    }

    val wavPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            viewModel.testExternalWavUri(uri)
        }
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> viewModel.refreshPermissions()
                Lifecycle.Event.ON_STOP -> viewModel.stopLiveTest()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            viewModel.stopLiveTest()
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            SectionHeader(
                title = "Live Mic & WAV Tester",
                subtitle = "Test hello_max.onnx + voice_verifier.onnx on real audio (Bluetooth mic supported)"
            )
        }

        state.errorMessage?.let { err ->
            item {
                VoiceCard(borderColor = CoralError.copy(alpha = 0.7f)) {
                    Text(text = err, style = MaterialTheme.typography.bodyMedium, color = CoralError)
                }
            }
        }

        state.statusMessage?.let { msg ->
            item {
                VoiceCard(borderColor = EmeraldSuccess.copy(alpha = 0.55f)) {
                    Text(text = msg, style = MaterialTheme.typography.bodyMedium, color = EmeraldSuccess)
                }
            }
        }

        // --- 1. Audio Input & Bluetooth Mic Card ---
        item {
            val btActive = state.audioInput.isBluetoothActive
            val btConnected = state.audioInput.isBluetoothConnected
            VoiceCard(
                borderColor = when {
                    btActive -> CyanPrimary.copy(alpha = 0.75f)
                    btConnected -> EmeraldSuccess.copy(alpha = 0.55f)
                    else -> AmberWarning.copy(alpha = 0.4f)
                }
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            imageVector = if (btConnected) Icons.Rounded.BluetoothAudio else Icons.Rounded.PhoneAndroid,
                            contentDescription = null,
                            tint = if (btActive) CyanPrimary else if (btConnected) EmeraldSuccess else AmberWarning
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "Microphone Input",
                            style = MaterialTheme.typography.titleMedium
                        )
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    StatusBadge(
                        text = when {
                            btActive -> "BT Active"
                            btConnected -> "BT Ready"
                            else -> "Phone Mic"
                        },
                        color = when {
                            btActive -> CyanPrimary
                            btConnected -> EmeraldSuccess
                            else -> AmberWarning
                        }
                    )
                }
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = state.audioInput.activeInputLabel,
                    style = MaterialTheme.typography.bodyMedium,
                    color = TextSecondary
                )
                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Use Bluetooth mic when connected",
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.weight(1f)
                    )
                    Switch(
                        checked = state.useBluetoothMic,
                        onCheckedChange = { viewModel.setUseBluetoothMic(it) }
                    )
                }
                if (!state.hasMicPermission) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Button(
                        onClick = { micPermLauncher.launch(Manifest.permission.RECORD_AUDIO) },
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = AmberWarning, contentColor = NavyDeep)
                    ) {
                        Text("Grant Microphone Permission")
                    }
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !state.audioInput.hasBluetoothPermission) {
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedButton(
                        onClick = { btPermLauncher.launch(Manifest.permission.BLUETOOTH_CONNECT) },
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Text("Allow Bluetooth Mic Detection")
                    }
                }
                Spacer(modifier = Modifier.height(8.dp))
                LinearProgressIndicator(
                    progress = { state.micLevel },
                    modifier = Modifier.fillMaxWidth(),
                    color = if (btActive) CyanPrimary else EmeraldSuccess
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = if (state.isLiveTesting) {
                        "Live input level: ${(state.micLevel * 100).roundToInt()}%"
                    } else {
                        "Tap Start Live Test below to check live mic level."
                    },
                    style = MaterialTheme.typography.labelMedium,
                    color = TextSecondary
                )
            }
        }

        // --- 2. Model Selection & Feature Extractor Card ---
        item {
            VoiceCard {
                Text(text = "Select Models to Test", style = MaterialTheme.typography.titleMedium)
                Spacer(modifier = Modifier.height(8.dp))

                Text(
                    text = "Wake-Word Model (hello_max.onnx)",
                    style = MaterialTheme.typography.labelMedium,
                    color = CyanPrimary
                )
                if (state.wakeModels.isEmpty()) {
                    Text(
                        text = "None imported yet.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = TextSecondary
                    )
                } else {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        FilterChip(
                            selected = state.selectedWakeModel == null,
                            onClick = { viewModel.selectWakeModel(null) },
                            label = { Text("Off", maxLines = 1, softWrap = false) }
                        )
                        state.wakeModels.forEach { m ->
                            FilterChip(
                                selected = state.selectedWakeModel?.id == m.id,
                                onClick = { viewModel.selectWakeModel(m) },
                                label = { Text("${m.fileName} (${m.version})", maxLines = 1, softWrap = false) }
                            )
                        }
                    }
                    if (!state.hasOwwFeatureModels) {
                        Spacer(modifier = Modifier.height(6.dp))
                        OutlinedButton(
                            onClick = { viewModel.downloadOwwFeatureModels() },
                            enabled = !state.isDownloadingFeatures,
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Icon(Icons.Rounded.CloudDownload, contentDescription = null)
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                if (state.isDownloadingFeatures) {
                                    "Downloading OWW Feature Models..."
                                } else {
                                    "Download OWW Features (~2.4 MB)"
                                },
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    } else {
                        Text(
                            text = "openWakeWord melspectrogram + embedding models: Ready",
                            style = MaterialTheme.typography.labelMedium,
                            color = EmeraldSuccess
                        )
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))
                Text(
                    text = "Voice Verification Model (voice_verifier.onnx)",
                    style = MaterialTheme.typography.labelMedium,
                    color = PurpleAccent
                )
                if (state.verifierModels.isEmpty()) {
                    Text(
                        text = "None imported yet.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = TextSecondary
                    )
                } else {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        FilterChip(
                            selected = state.selectedVerifierModel == null,
                            onClick = { viewModel.selectVerifierModel(null) },
                            label = { Text("Off", maxLines = 1, softWrap = false) }
                        )
                        state.verifierModels.forEach { m ->
                            FilterChip(
                                selected = state.selectedVerifierModel?.id == m.id,
                                onClick = { viewModel.selectVerifierModel(m) },
                                label = { Text("${m.fileName} (${m.version})", maxLines = 1, softWrap = false) }
                            )
                        }
                    }
                }
            }
        }

        // --- 3. Live Scores & Controls ---
        item {
            VoiceCard(borderColor = CyanPrimary.copy(alpha = 0.45f)) {
                Text(text = "Live Real-Time Test", style = MaterialTheme.typography.titleMedium)
                Spacer(modifier = Modifier.height(10.dp))
                if (state.isLiveTesting) {
                    Button(
                        onClick = { viewModel.stopLiveTest() },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp),
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = CoralError, contentColor = NavyDeep)
                    ) {
                        Icon(Icons.Rounded.Stop, contentDescription = null)
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Stop Live Test", style = MaterialTheme.typography.titleMedium)
                    }
                } else {
                    Button(
                        onClick = { viewModel.startLiveTest() },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp),
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = CyanPrimary, contentColor = NavyDeep)
                    ) {
                        Icon(Icons.Rounded.Mic, contentDescription = null)
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Start Live Test", style = MaterialTheme.typography.titleMedium)
                    }
                }

                if (state.selectedWakeModel != null) {
                    Spacer(modifier = Modifier.height(14.dp))
                    ScoreMeterBlock(
                        title = "Wake-Word (${state.selectedWakeModel!!.fileName})",
                        badgeText = if (state.wakeScore.isMatch) "DETECTED" else "Listening",
                        accentColor = CyanPrimary,
                        display = state.wakeScore,
                        threshold = state.wakeThreshold,
                        showHitCount = true,
                        onThresholdChange = { viewModel.updateWakeThreshold(it) }
                    )
                }

                if (state.selectedVerifierModel != null) {
                    Spacer(modifier = Modifier.height(14.dp))
                    ScoreMeterBlock(
                        title = "Voice Verification (${state.selectedVerifierModel!!.fileName})",
                        badgeText = if (state.verifierScore.isMatch) "MATCH" else "No Match",
                        accentColor = PurpleAccent,
                        display = state.verifierScore,
                        threshold = state.verifierThreshold,
                        showHitCount = false,
                        onThresholdChange = { viewModel.updateVerifierThreshold(it) }
                    )
                }

                Spacer(modifier = Modifier.height(10.dp))
                Text(
                    text = "Security note: Wake-word detection and voice verification are separate systems. Passive speaker verification can be fooled by replayed-voice attacks.",
                    style = MaterialTheme.typography.labelMedium,
                    color = TextSecondary
                )
            }
        }

        // --- 4. WAV Clip Tester ---
        item {
            VoiceCard {
                Text(text = "Test on Saved WAV Clip", style = MaterialTheme.typography.titleMedium)
                Spacer(modifier = Modifier.height(6.dp))
                OutlinedButton(
                    onClick = { wavPickerLauncher.launch(arrayOf("audio/wav", "audio/x-wav", "*/*")) },
                    enabled = !state.isTestingWav,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Icon(Icons.Rounded.FileOpen, contentDescription = null)
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Pick External .wav File", maxLines = 1, overflow = TextOverflow.Ellipsis)
                }

                state.lastWavResult?.let { res ->
                    Spacer(modifier = Modifier.height(10.dp))
                    VoiceCard(borderColor = if (res.error != null) CoralError else EmeraldSuccess.copy(alpha = 0.6f)) {
                        Text(
                            text = "${res.label} • ${formatDurationMs(res.durationMs)}",
                            style = MaterialTheme.typography.titleSmall
                        )
                        if (res.error != null) {
                            Text(text = res.error, color = CoralError, style = MaterialTheme.typography.bodyMedium)
                        }
                        res.wakeResult?.let { wr ->
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = "Wake-Word: ${(wr.score * 100).roundToInt()}% (${if (wr.isMatch) "DETECTED" else "No"}) • ${wr.latencyMs} ms",
                                style = MaterialTheme.typography.bodyMedium,
                                fontFamily = FontFamily.Monospace,
                                color = if (wr.isMatch) CyanPrimary else TextSecondary
                            )
                        }
                        res.verifierResult?.let { vr ->
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = "Voice Verify: ${(vr.score * 100).roundToInt()}% (${if (vr.isMatch) "MATCH" else "No"}) • ${vr.latencyMs} ms",
                                style = MaterialTheme.typography.bodyMedium,
                                fontFamily = FontFamily.Monospace,
                                color = if (vr.isMatch) EmeraldSuccess else TextSecondary
                            )
                        }
                    }
                }
            }
        }

        if (state.savedRecordings.isNotEmpty()) {
            item {
                Text(
                    text = "Tap any recorded clip to score it:",
                    style = MaterialTheme.typography.labelMedium,
                    color = TextSecondary
                )
            }
            items(state.savedRecordings.take(15), key = { it.id }) { rec ->
                VoiceCard(
                    onClick = { if (!state.isTestingWav) viewModel.testSavedRecording(rec) }
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = rec.fileName,
                                style = MaterialTheme.typography.titleSmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "${formatDurationMs(rec.durationMs)} • ${rec.environmentTag}",
                                style = MaterialTheme.typography.labelMedium,
                                color = TextSecondary
                            )
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        StatusBadge(
                            text = if (rec.category == "POSITIVE") "Positive" else "Negative",
                            color = if (rec.category == "POSITIVE") EmeraldSuccess else PurpleAccent
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ScoreMeterBlock(
    title: String,
    badgeText: String,
    accentColor: androidx.compose.ui.graphics.Color,
    display: ModelScoreDisplay,
    threshold: Float,
    showHitCount: Boolean,
    onThresholdChange: (Float) -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Spacer(modifier = Modifier.width(8.dp))
            StatusBadge(
                text = badgeText,
                color = if (display.isMatch) EmeraldSuccess else TextSecondary
            )
        }
        Spacer(modifier = Modifier.height(6.dp))
        LinearProgressIndicator(
            progress = { display.score.coerceIn(0f, 1f) },
            modifier = Modifier.fillMaxWidth(),
            color = if (display.isMatch) EmeraldSuccess else accentColor
        )
        Spacer(modifier = Modifier.height(4.dp))
        val hitsPart = if (showHitCount) " • Hits: ${display.hitCount}" else ""
        Text(
            text = "Score: ${(display.score * 100).roundToInt()}% • Peak: ${(display.peakScore * 100).roundToInt()}% • ${display.latencyMs} ms$hitsPart",
            style = MaterialTheme.typography.labelMedium,
            fontFamily = FontFamily.Monospace,
            color = TextSecondary
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Threshold ${(threshold * 100).roundToInt()}%",
                style = MaterialTheme.typography.labelMedium,
                color = TextSecondary
            )
            Spacer(modifier = Modifier.width(8.dp))
            Slider(
                value = threshold,
                onValueChange = onThresholdChange,
                valueRange = 0.10f..0.95f,
                modifier = Modifier.weight(1f)
            )
        }
    }
}
