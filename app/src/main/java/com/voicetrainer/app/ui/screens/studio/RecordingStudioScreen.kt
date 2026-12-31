package com.voicetrainer.app.ui.screens.studio

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BluetoothAudio
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.core.app.ActivityCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import com.voicetrainer.app.audio.AudioQualityReport
import com.voicetrainer.app.audio.QualityStatus
import com.voicetrainer.app.audio.RecorderStatus
import com.voicetrainer.app.audio.SampleCategory
import com.voicetrainer.app.data.RecordingEntity
import com.voicetrainer.app.ui.components.SectionHeader
import com.voicetrainer.app.ui.components.StatusBadge
import com.voicetrainer.app.ui.components.VoiceCard
import com.voicetrainer.app.ui.components.WaveformCanvas
import com.voicetrainer.app.ui.components.formatByteSize
import com.voicetrainer.app.ui.components.formatDurationMs
import com.voicetrainer.app.ui.theme.AmberWarning
import com.voicetrainer.app.ui.theme.CoralError
import com.voicetrainer.app.ui.theme.CyanPrimary
import com.voicetrainer.app.ui.theme.EmeraldSuccess
import com.voicetrainer.app.ui.theme.NavyDeep
import com.voicetrainer.app.ui.theme.PurpleAccent
import com.voicetrainer.app.ui.theme.TextSecondary
import java.io.File
import java.util.Locale

private val environmentTagOptions = listOf(
    "Normal",
    "Far Mic",
    "Soft / Whisper",
    "Noisy Room",
    "Conversation",
    "Background Noise"
)

@Composable
fun RecordingStudioScreen(
    viewModel: RecordingStudioViewModel = viewModel()
) {
    val state by viewModel.uiState.collectAsState()
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    var renameTarget by remember { mutableStateOf<RecordingEntity?>(null) }
    var renameInput by remember { mutableStateOf("") }
    var deleteTarget by remember { mutableStateOf<RecordingEntity?>(null) }

    val micPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        viewModel.onPermissionResult(granted)
    }

    val btPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { _ ->
        viewModel.onBluetoothPermissionResult()
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> {
                    viewModel.refreshPermission()
                    viewModel.refreshDiskSync()
                }
                Lifecycle.Event.ON_STOP -> viewModel.onAppBackgrounded()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val permanentlyDenied = !state.hasMicPermission &&
        state.permissionRequestedOnce &&
        (context as? Activity)?.let { activity ->
            !ActivityCompat.shouldShowRequestPermissionRationale(
                activity,
                Manifest.permission.RECORD_AUDIO
            )
        } == true

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            SectionHeader(
                title = "Voice Recording Studio",
                subtitle = "Wake phrase: \"${state.wakePhrase}\" • WAV PCM 16-bit 16 kHz Mono"
            )
        }

        if (!state.hasMicPermission) {
            item {
                VoiceCard(borderColor = AmberWarning.copy(alpha = 0.6f)) {
                    StatusBadge(text = "Microphone Permission Needed", color = AmberWarning)
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = if (permanentlyDenied) {
                            "Microphone access was permanently denied. Enable it in App Settings to record audio."
                        } else {
                            "Voice Trainer needs microphone access to record 16 kHz mono WAV audio locally."
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = TextSecondary
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    if (permanentlyDenied) {
                        Button(
                            onClick = {
                                val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                                    data = Uri.fromParts("package", context.packageName, null)
                                }
                                context.startActivity(intent)
                            },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = AmberWarning,
                                contentColor = NavyDeep
                            )
                        ) {
                            Text("Open App Settings")
                        }
                    } else {
                        Button(
                            onClick = { micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO) },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = CyanPrimary,
                                contentColor = NavyDeep
                            )
                        ) {
                            Text("Grant Microphone Permission")
                        }
                    }
                }
            }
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

        item {
            RecorderConsoleCard(
                state = state,
                onToggleBluetooth = { viewModel.setUseBluetoothMic(it) },
                onRequestBluetoothPerm = {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        btPermissionLauncher.launch(Manifest.permission.BLUETOOTH_CONNECT)
                    }
                },
                onStart = {
                    if (state.hasMicPermission) {
                        viewModel.startRecording()
                    } else {
                        micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                    }
                },
                onPause = { viewModel.pauseRecording() },
                onResume = { viewModel.resumeRecording() },
                onStop = { viewModel.stopRecording() },
                onDiscard = { viewModel.discardActiveOrStaged() }
            )
        }

        state.stagedTake?.let { take ->
            item {
                StagedTakeReviewCard(
                    take = take,
                    wakePhrase = state.wakePhrase,
                    isPlaying = state.playback.isPlaying &&
                        state.playback.activeFilePath == take.wavFile.absolutePath,
                    playbackPositionMs = state.playback.positionMs,
                    isBusy = state.isBusy,
                    onTogglePlay = { viewModel.togglePlayback(take.wavFile) },
                    onNameChange = { viewModel.updateStagedClipName(it) },
                    onEnvironmentTagChange = { viewModel.updateStagedEnvironmentTag(it) },
                    onSelectCategory = { viewModel.selectStagedCategory(it) },
                    onSave = { viewModel.saveStagedRecording() },
                    onReRecord = { viewModel.reRecordCurrentTake() },
                    onDiscard = { viewModel.discardActiveOrStaged() }
                )
            }
        }

        item {
            SectionHeader(
                title = "Saved Studio Clips (${state.savedRecordings.size})",
                subtitle = "Preview, rename, re-record, or delete saved WAV clips"
            )
        }

        if (state.savedRecordings.isEmpty()) {
            item {
                VoiceCard {
                    Text(
                        text = "No saved recordings yet. Record a sample above and choose Positive or Negative.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = TextSecondary
                    )
                }
            }
        } else {
            items(state.savedRecordings, key = { it.id }) { item ->
                SavedClipCard(
                    recording = item,
                    isPlaying = state.playback.isPlaying &&
                        state.playback.activeFilePath == item.filePath,
                    onTogglePlay = { viewModel.togglePlayback(File(item.filePath)) },
                    onRename = {
                        renameTarget = item
                        renameInput = item.fileName.removeSuffix(".wav")
                    },
                    onReRecord = {
                        if (state.hasMicPermission) {
                            viewModel.startRecording(reRecordTarget = item)
                        } else {
                            micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                        }
                    },
                    onDelete = { deleteTarget = item }
                )
            }
        }
    }

    renameTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { renameTarget = null },
            title = { Text("Rename Recording") },
            text = {
                OutlinedTextField(
                    value = renameInput,
                    onValueChange = { renameInput = it },
                    singleLine = true,
                    label = { Text("Clip name (.wav added automatically)") },
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.renameSavedRecording(target, renameInput)
                        renameTarget = null
                    }
                ) {
                    Text("Rename")
                }
            },
            dismissButton = {
                TextButton(onClick = { renameTarget = null }) {
                    Text("Cancel")
                }
            }
        )
    }

    deleteTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text("Delete Recording?") },
            text = { Text("Delete ${target.fileName} permanently from local dataset?") },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.deleteSavedRecording(target)
                        deleteTarget = null
                    }
                ) {
                    Text("Delete", color = CoralError)
                }
            },
            dismissButton = {
                TextButton(onClick = { deleteTarget = null }) {
                    Text("Cancel")
                }
            }
        )
    }
}

@Composable
private fun RecorderConsoleCard(
    state: RecordingStudioUiState,
    onToggleBluetooth: (Boolean) -> Unit,
    onRequestBluetoothPerm: () -> Unit,
    onStart: () -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onStop: () -> Unit,
    onDiscard: () -> Unit
) {
    val snap = state.recorder
    val isRecording = snap.status == RecorderStatus.RECORDING
    val btActive = state.audioInput.isBluetoothActive
    val btConnected = state.audioInput.isBluetoothConnected
    val badgeColor = when (snap.status) {
        RecorderStatus.RECORDING -> CoralError
        RecorderStatus.PAUSED -> AmberWarning
        RecorderStatus.IDLE -> CyanPrimary
    }
    val badgeLabel = when (snap.status) {
        RecorderStatus.RECORDING -> "Recording"
        RecorderStatus.PAUSED -> "Paused"
        RecorderStatus.IDLE -> "Ready"
    }

    VoiceCard(borderColor = badgeColor.copy(alpha = 0.5f)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            StatusBadge(text = badgeLabel, color = badgeColor)
            Text(
                text = formatDurationMs(snap.durationMs),
                style = MaterialTheme.typography.headlineMedium,
                fontFamily = FontFamily.Monospace
            )
        }

        Spacer(modifier = Modifier.height(8.dp))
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
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = if (isRecording) snap.inputLabel else state.audioInput.activeInputLabel,
                    style = MaterialTheme.typography.bodyMedium,
                    color = TextSecondary
                )
            }
            Spacer(modifier = Modifier.width(6.dp))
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
        Spacer(modifier = Modifier.height(4.dp))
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
                enabled = snap.status == RecorderStatus.IDLE,
                onCheckedChange = onToggleBluetooth
            )
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !state.audioInput.hasBluetoothPermission) {
            Spacer(modifier = Modifier.height(6.dp))
            OutlinedButton(
                onClick = onRequestBluetoothPerm,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp)
            ) {
                Text("Allow Bluetooth Mic Detection")
            }
        }

        if (state.reRecordTarget != null && snap.status != RecorderStatus.IDLE) {
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = "Re-recording: ${state.reRecordTarget.fileName}",
                style = MaterialTheme.typography.bodyMedium,
                color = PurpleAccent
            )
        }

        snap.interruptionReason?.let { reason ->
            Spacer(modifier = Modifier.height(6.dp))
            Text(text = reason, style = MaterialTheme.typography.bodyMedium, color = AmberWarning)
        }

        Spacer(modifier = Modifier.height(12.dp))
        WaveformCanvas(bars = snap.waveformBars, isActive = isRecording)
        Spacer(modifier = Modifier.height(14.dp))

        when (snap.status) {
            RecorderStatus.IDLE -> {
                Button(
                    onClick = onStart,
                    enabled = !state.isBusy,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(50.dp),
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = CyanPrimary,
                        contentColor = NavyDeep
                    )
                ) {
                    Icon(Icons.Rounded.Mic, contentDescription = null)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = if (state.stagedTake != null) "Start Fresh Recording" else "Start Recording",
                        style = MaterialTheme.typography.titleMedium
                    )
                }
            }

            RecorderStatus.RECORDING -> {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(
                        onClick = onPause,
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Icon(Icons.Rounded.Pause, contentDescription = null)
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Pause")
                    }
                    Button(
                        onClick = onStop,
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp),
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = CoralError,
                            contentColor = MaterialTheme.colorScheme.onError
                        )
                    ) {
                        Icon(Icons.Rounded.Stop, contentDescription = null)
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Stop")
                    }
                }
            }

            RecorderStatus.PAUSED -> {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = onResume,
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp),
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = CyanPrimary,
                            contentColor = NavyDeep
                        )
                    ) {
                        Icon(Icons.Rounded.Mic, contentDescription = null)
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Resume")
                    }
                    Button(
                        onClick = onStop,
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp),
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = EmeraldSuccess,
                            contentColor = NavyDeep
                        )
                    ) {
                        Icon(Icons.Rounded.Stop, contentDescription = null)
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Stop")
                    }
                }
                Spacer(modifier = Modifier.height(8.dp))
                OutlinedButton(
                    onClick = onDiscard,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text("Discard Take", color = CoralError)
                }
            }
        }
    }
}

@Composable
private fun StagedTakeReviewCard(
    take: StagedTake,
    wakePhrase: String,
    isPlaying: Boolean,
    playbackPositionMs: Long,
    isBusy: Boolean,
    onTogglePlay: () -> Unit,
    onNameChange: (String) -> Unit,
    onEnvironmentTagChange: (String) -> Unit,
    onSelectCategory: (SampleCategory) -> Unit,
    onSave: () -> Unit,
    onReRecord: () -> Unit,
    onDiscard: () -> Unit
) {
    val quality = take.qualityReport
    val durationMs = quality.durationMs.coerceAtLeast(1L)
    val progress = if (isPlaying) {
        (playbackPositionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
    } else {
        0f
    }

    VoiceCard(borderColor = PurpleAccent.copy(alpha = 0.6f)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = if (take.reRecordTarget != null) "Review Re-recording" else "Review & Label Recording",
                style = MaterialTheme.typography.titleLarge
            )
            QualityBadge(quality)
        }

        Spacer(modifier = Modifier.height(10.dp))
        QualitySummaryBlock(quality)
        Spacer(modifier = Modifier.height(12.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Button(
                onClick = onTogglePlay,
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = PurpleAccent,
                    contentColor = MaterialTheme.colorScheme.onSecondary
                )
            ) {
                Icon(
                    imageVector = if (isPlaying) Icons.Rounded.Stop else Icons.Rounded.PlayArrow,
                    contentDescription = null
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(if (isPlaying) "Stop" else "Playback")
            }
            Column(modifier = Modifier.weight(1f)) {
                LinearProgressIndicator(
                    progress = { progress },
                    modifier = Modifier.fillMaxWidth(),
                    color = CyanPrimary
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "${formatDurationMs(if (isPlaying) playbackPositionMs else 0L)} / ${formatDurationMs(quality.durationMs)}",
                    style = MaterialTheme.typography.labelMedium,
                    color = TextSecondary
                )
            }
        }

        Spacer(modifier = Modifier.height(12.dp))
        OutlinedTextField(
            value = take.clipName,
            onValueChange = onNameChange,
            singleLine = true,
            label = { Text("Clip filename") },
            modifier = Modifier.fillMaxWidth()
        )

        Spacer(modifier = Modifier.height(12.dp))
        Text(
            text = "Select Dataset Category (Required)",
            style = MaterialTheme.typography.titleMedium
        )
        Spacer(modifier = Modifier.height(6.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            FilterChip(
                selected = take.selectedCategory == SampleCategory.POSITIVE,
                onClick = { onSelectCategory(SampleCategory.POSITIVE) },
                label = { Text("Positive (\"$wakePhrase\")") },
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = EmeraldSuccess.copy(alpha = 0.25f),
                    selectedLabelColor = EmeraldSuccess
                ),
                modifier = Modifier.weight(1f)
            )
            FilterChip(
                selected = take.selectedCategory == SampleCategory.NEGATIVE,
                onClick = { onSelectCategory(SampleCategory.NEGATIVE) },
                label = { Text("Negative") },
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = PurpleAccent.copy(alpha = 0.25f),
                    selectedLabelColor = PurpleAccent
                ),
                modifier = Modifier.weight(1f)
            )
        }

        Spacer(modifier = Modifier.height(10.dp))
        Text(
            text = "Environment / Speaking Style",
            style = MaterialTheme.typography.labelMedium,
            color = TextSecondary
        )
        Spacer(modifier = Modifier.height(6.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            environmentTagOptions.forEach { tag ->
                FilterChip(
                    selected = take.environmentTag == tag,
                    onClick = { onEnvironmentTagChange(tag) },
                    label = { Text(tag) }
                )
            }
        }

        Spacer(modifier = Modifier.height(14.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedButton(
                onClick = onReRecord,
                enabled = !isBusy,
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(12.dp)
            ) {
                Icon(Icons.Rounded.Refresh, contentDescription = null)
                Spacer(modifier = Modifier.width(4.dp))
                Text("Re-record")
            }
            Button(
                onClick = onSave,
                enabled = !isBusy && take.selectedCategory != null,
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = EmeraldSuccess,
                    contentColor = NavyDeep
                )
            ) {
                Icon(Icons.Rounded.Save, contentDescription = null)
                Spacer(modifier = Modifier.width(4.dp))
                Text("Save WAV")
            }
        }
        Spacer(modifier = Modifier.height(6.dp))
        TextButton(
            onClick = onDiscard,
            modifier = Modifier.align(Alignment.End)
        ) {
            Text("Discard Take", color = CoralError)
        }
    }
}

@Composable
private fun QualityBadge(report: AudioQualityReport) {
    val (label, color) = when (report.status) {
        QualityStatus.GOOD -> "Quality: Good" to EmeraldSuccess
        QualityStatus.WARNING -> "Quality: Check" to AmberWarning
        QualityStatus.POOR -> "Quality: Poor" to CoralError
    }
    StatusBadge(text = label, color = color)
}

@Composable
private fun QualitySummaryBlock(report: AudioQualityReport) {
    val rmsFormatted = String.format(Locale.US, "%.1f dBFS", report.rmsDbfs)
    Text(
        text = "Duration: ${formatDurationMs(report.durationMs)} • RMS: $rmsFormatted • Peak: ${report.peakAmplitude}/32767",
        style = MaterialTheme.typography.bodyMedium,
        color = TextSecondary
    )
    if (report.issues.isNotEmpty()) {
        Spacer(modifier = Modifier.height(4.dp))
        report.issues.forEach { issue ->
            Text(
                text = "• $issue",
                style = MaterialTheme.typography.bodyMedium,
                color = if (report.status == QualityStatus.POOR) CoralError else AmberWarning
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SavedClipCard(
    recording: RecordingEntity,
    isPlaying: Boolean,
    onTogglePlay: () -> Unit,
    onRename: () -> Unit,
    onReRecord: () -> Unit,
    onDelete: () -> Unit
) {
    val isPositive = recording.category == SampleCategory.POSITIVE.name
    val catColor = if (isPositive) EmeraldSuccess else PurpleAccent
    val catLabel = if (isPositive) "Positive" else "Negative"

    VoiceCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onTogglePlay) {
                Icon(
                    imageVector = if (isPlaying) Icons.Rounded.Stop else Icons.Rounded.PlayArrow,
                    contentDescription = if (isPlaying) "Stop" else "Play",
                    tint = CyanPrimary
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(text = recording.fileName, style = MaterialTheme.typography.titleMedium)
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = "${formatDurationMs(recording.durationMs)} • ${formatByteSize(recording.sizeBytes)} • ${recording.environmentTag}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = TextSecondary
                )
            }
            Spacer(modifier = Modifier.width(6.dp))
            StatusBadge(text = catLabel, color = catColor)
        }
        Spacer(modifier = Modifier.height(6.dp))
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End
        ) {
            TextButton(onClick = onRename) {
                Icon(Icons.Rounded.Edit, contentDescription = null)
                Spacer(modifier = Modifier.width(4.dp))
                Text("Rename")
            }
            TextButton(onClick = onReRecord) {
                Icon(Icons.Rounded.Refresh, contentDescription = null)
                Spacer(modifier = Modifier.width(4.dp))
                Text("Re-record")
            }
            TextButton(onClick = onDelete) {
                Icon(Icons.Rounded.Delete, contentDescription = null, tint = CoralError)
                Spacer(modifier = Modifier.width(4.dp))
                Text("Delete", color = CoralError)
            }
        }
    }
}
