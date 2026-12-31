package com.voicetrainer.app.ui.screens.autocollect

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BluetoothAudio
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.DownloadDone
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import com.voicetrainer.app.autocollect.SegmentMath
import com.voicetrainer.app.data.AutoClipEntity
import com.voicetrainer.app.data.AutoRawRecordingEntity
import com.voicetrainer.app.ui.components.SectionHeader
import com.voicetrainer.app.ui.components.StatusBadge
import com.voicetrainer.app.ui.components.VoiceCard
import com.voicetrainer.app.ui.components.formatByteSize
import com.voicetrainer.app.ui.components.formatDurationMs
import com.voicetrainer.app.ui.theme.AmberWarning
import com.voicetrainer.app.ui.theme.CoralError
import com.voicetrainer.app.ui.theme.CyanPrimary
import com.voicetrainer.app.ui.theme.EmeraldSuccess
import com.voicetrainer.app.ui.theme.NavyBorder
import com.voicetrainer.app.ui.theme.NavyDeep
import com.voicetrainer.app.ui.theme.PurpleAccent
import com.voicetrainer.app.ui.theme.PurpleSoft
import com.voicetrainer.app.ui.theme.TextPrimary
import com.voicetrainer.app.ui.theme.TextSecondary
import java.io.File
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AutoCollectorScreen(
    viewModel: AutoCollectorViewModel = viewModel()
) {
    val state by viewModel.uiState.collectAsState()
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var deleteRawTarget by remember { mutableStateOf<AutoRawRecordingEntity?>(null) }
    var deleteClipTarget by remember { mutableStateOf<AutoClipEntity?>(null) }
    var confirmDeleteRemainingClean by remember { mutableStateOf(false) }
    var confirmDeleteAllTab by remember { mutableStateOf<AutoClipTab?>(null) }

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

    val notifPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        viewModel.onNotificationPermissionResult(granted)
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> viewModel.refreshPermissions()
                Lifecycle.Event.ON_STOP -> viewModel.stopPlayback()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val pendingCount = remember(state.rawRecordings) {
        state.rawRecordings.count { it.status == AutoRawRecordingEntity.STATUS_RECORDED }
    }
    val failedCount = remember(state.rawRecordings) {
        state.rawRecordings.count { it.status == AutoRawRecordingEntity.STATUS_FAILED }
    }
    val doneCount = remember(state.rawRecordings) {
        state.rawRecordings.count { it.status == AutoRawRecordingEntity.STATUS_DONE }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            SectionHeader(
                title = "Auto Negative Collector",
                subtitle = "10-min raw WAVs → Silero VAD + YAMNet → Review → Negative Dataset"
            )
        }

        state.errorMessage?.let { err ->
            item {
                VoiceCard(borderColor = CoralError.copy(alpha = 0.7f)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = err,
                            style = MaterialTheme.typography.bodyMedium,
                            color = CoralError,
                            modifier = Modifier.weight(1f)
                        )
                        IconButton(onClick = { viewModel.clearMessages() }) {
                            Icon(Icons.Rounded.Close, contentDescription = "Dismiss", tint = CoralError)
                        }
                    }
                }
            }
        }

        state.statusMessage?.let { msg ->
            item {
                VoiceCard(borderColor = EmeraldSuccess.copy(alpha = 0.6f)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = msg,
                            style = MaterialTheme.typography.bodyMedium,
                            color = EmeraldSuccess,
                            modifier = Modifier.weight(1f)
                        )
                        IconButton(onClick = { viewModel.clearMessages() }) {
                            Icon(Icons.Rounded.Close, contentDescription = "Dismiss", tint = EmeraldSuccess)
                        }
                    }
                }
            }
        }

        // --- 1. Live Ambient Recorder Card ---
        item {
            val recording = state.liveRecord.isRecording
            val btConnected = state.audioInput.isBluetoothConnected
            VoiceCard(
                borderColor = when {
                    recording -> CoralError.copy(alpha = 0.7f)
                    btConnected -> CyanPrimary.copy(alpha = 0.5f)
                    else -> CyanPrimary.copy(alpha = 0.35f)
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
                            tint = if (recording) CoralError else CyanPrimary
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "Ambient Recorder",
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    StatusBadge(
                        text = if (recording) "Recording" else "Idle",
                        color = if (recording) CoralError else EmeraldSuccess
                    )
                }

                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "${if (recording) state.liveRecord.inputLabel else state.audioInput.activeInputLabel} • 16 kHz mono PCM16",
                    style = MaterialTheme.typography.bodyMedium,
                    color = TextSecondary
                )

                Spacer(modifier = Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = formatDurationMs(state.liveRecord.elapsedMs),
                        style = MaterialTheme.typography.headlineMedium,
                        fontFamily = FontFamily.Monospace,
                        color = if (recording) CyanPrimary else MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "Raw saved: ${state.liveRecord.rawSegmentsCompleted}",
                        style = MaterialTheme.typography.labelMedium,
                        color = TextSecondary
                    )
                }

                Spacer(modifier = Modifier.height(8.dp))
                LinearProgressIndicator(
                    progress = { state.liveRecord.micLevel.coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth(),
                    color = if (recording) CyanPrimary else TextSecondary
                )

                Spacer(modifier = Modifier.height(12.dp))
                if (recording) {
                    Button(
                        onClick = { viewModel.stopRecording() },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp),
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = CoralError,
                            contentColor = NavyDeep
                        )
                    ) {
                        Icon(Icons.Rounded.Stop, contentDescription = null)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Stop Recording", maxLines = 1, softWrap = false)
                    }
                } else {
                    Button(
                        onClick = {
                            if (state.hasMicPermission) {
                                viewModel.startRecording()
                            } else {
                                micPermLauncher.launch(Manifest.permission.RECORD_AUDIO)
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp),
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = CyanPrimary,
                            contentColor = NavyDeep
                        )
                    ) {
                        Icon(Icons.Rounded.Mic, contentDescription = null)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            if (state.hasMicPermission) "Start Recording" else "Grant Mic & Record",
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                }

                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !state.audioInput.hasBluetoothPermission) {
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedButton(
                        onClick = { btPermLauncher.launch(Manifest.permission.BLUETOOTH_CONNECT) },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Text("Allow Bluetooth Mic Detection", maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }

                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !state.hasNotificationPermission) {
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedButton(
                        onClick = { notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Text("Allow Ongoing Notification", maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))
                if (state.isBatteryUnrestricted) {
                    StatusBadge(
                        text = "Pocket Mode Ready (Unrestricted Battery)",
                        color = EmeraldSuccess
                    )
                } else {
                    Text(
                        text = "Battery optimization is ON — screen-off / pocket mode recording may stop on Xiaomi/Android.",
                        style = MaterialTheme.typography.labelMedium,
                        color = AmberWarning
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    OutlinedButton(
                        onClick = {
                            val reqIntent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                                data = Uri.parse("package:${context.packageName}")
                            }
                            runCatching { context.startActivity(reqIntent) }.onFailure {
                                runCatching {
                                    context.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                                }
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Text("Allow Screen-Off / Pocket Mode", maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))
                ToggleRow(
                    title = "Use Bluetooth mic when connected",
                    checked = state.useBluetoothMic,
                    onCheckedChange = { viewModel.setUseBluetoothMic(it) }
                )
                ToggleRow(
                    title = "High VAD sensitivity (0.25 / 0.10)",
                    checked = state.highVadSensitivity,
                    onCheckedChange = { viewModel.setHighVadSensitivity(it) }
                )
                ToggleRow(
                    title = "Wake-word leakage guard (≥35% → Review)",
                    checked = state.wakeLeakGuardEnabled,
                    onCheckedChange = { viewModel.setWakeLeakGuard(it) }
                )

                val guardInfo = when {
                    !state.wakeLeakGuardEnabled -> "Guard off — inspect Speech tab before importing."
                    state.activeWakeModelName != null && state.hasOwwFeatureModels ->
                        "Guard active using ${state.activeWakeModelName} + OWW features."
                    state.activeWakeModelName != null ->
                        "Active model ${state.activeWakeModelName} found — download OWW features in Tester to enable guard."
                    else ->
                        "No active wake-word model yet — guard activates automatically once imported & active."
                }
                Spacer(modifier = Modifier.height(4.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Rounded.Shield,
                        contentDescription = null,
                        tint = if (state.wakeLeakGuardEnabled && state.activeWakeModelName != null && state.hasOwwFeatureModels) {
                            EmeraldSuccess
                        } else {
                            AmberWarning
                        },
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = guardInfo,
                        style = MaterialTheme.typography.labelMedium,
                        color = TextSecondary
                    )
                }
            }
        }

        // --- 2. Processing Queue Card ---
        item {
            VoiceCard(borderColor = PurpleAccent.copy(alpha = 0.45f)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Offline Extraction Queue",
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    StatusBadge(
                        text = if (state.queueState.isRunning) "Running" else if (state.queueState.isPaused) "Paused" else "Idle",
                        color = when {
                            state.queueState.isRunning -> CyanPrimary
                            state.queueState.isPaused -> AmberWarning
                            else -> TextSecondary
                        }
                    )
                }
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "Raw WAVs: ${state.rawRecordings.size} (${formatByteSize(state.rawTotalBytes)}) • " +
                        "Pending: $pendingCount • Done: $doneCount • Failed: $failedCount",
                    style = MaterialTheme.typography.bodyMedium,
                    color = TextSecondary
                )
                Spacer(modifier = Modifier.height(8.dp))
                LinearProgressIndicator(
                    progress = { (state.queueState.progressPercent / 100f).coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth(),
                    color = PurpleAccent
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = if (state.queueState.activeRawName.isNotBlank()) {
                        "${state.queueState.stageLabel} • ${state.queueState.activeRawName}"
                    } else {
                        state.queueState.stageLabel
                    },
                    style = MaterialTheme.typography.labelMedium,
                    fontFamily = FontFamily.Monospace,
                    color = TextSecondary
                )
                Spacer(modifier = Modifier.height(10.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (state.queueState.isRunning) {
                        Button(
                            onClick = { viewModel.pauseProcessing() },
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = AmberWarning,
                                contentColor = NavyDeep
                            )
                        ) {
                            Icon(Icons.Rounded.Pause, contentDescription = null)
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Pause", maxLines = 1, softWrap = false)
                        }
                    } else {
                        Button(
                            onClick = { viewModel.startProcessing() },
                            enabled = pendingCount > 0,
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = PurpleAccent,
                                contentColor = MaterialTheme.colorScheme.onPrimary
                            )
                        ) {
                            Icon(Icons.Rounded.GraphicEq, contentDescription = null)
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Start Queue", maxLines = 1, softWrap = false)
                        }
                    }
                    if (failedCount > 0) {
                        OutlinedButton(
                            onClick = { viewModel.retryFailed() },
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Icon(Icons.Rounded.Refresh, contentDescription = null)
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Retry ($failedCount)", maxLines = 1, softWrap = false)
                        }
                    }
                }
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "Raw WAVs are never deleted automatically. Keep them until clip review is finished.",
                    style = MaterialTheme.typography.labelMedium,
                    color = TextSecondary
                )
            }
        }

        if (state.rawRecordings.isNotEmpty()) {
            items(state.rawRecordings, key = { "raw_${it.id}" }) { raw ->
                RawRecordingRow(
                    raw = raw,
                    onDelete = { deleteRawTarget = raw }
                )
            }
        }

        // --- 3. Staged Clips Review Section ---
        item {
            val importLabel = if (state.isImporting) {
                "Importing..."
            } else if (state.confidenceFilter == ClipConfidenceFilter.ALL) {
                "Import Clean to Negative (${state.unimportedCleanMatchingCount})"
            } else {
                "Import ${state.confidenceFilter.label} to Negative (${state.unimportedCleanMatchingCount})"
            }
            val activeTabUnimported = state.activeTabUnimportedCount

            VoiceCard(borderColor = EmeraldSuccess.copy(alpha = 0.45f)) {
                Text(
                    text = "Staged Clips (Review First)",
                    style = MaterialTheme.typography.titleMedium
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "Clips are never labeled POSITIVE automatically. Filter applies to Speech & Noise import.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = TextSecondary
                )
                Spacer(modifier = Modifier.height(10.dp))
                Button(
                    onClick = { viewModel.importFilteredCleanToNegative() },
                    enabled = !state.isImporting && !state.isDeleting && state.unimportedCleanMatchingCount > 0,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = EmeraldSuccess,
                        contentColor = NavyDeep
                    )
                ) {
                    Icon(Icons.Rounded.DownloadDone, contentDescription = null)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = importLabel,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(modifier = Modifier.height(8.dp))
                OutlinedButton(
                    onClick = { confirmDeleteRemainingClean = true },
                    enabled = !state.isImporting && !state.isDeleting && state.unimportedCleanCount > 0,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(
                        1.dp,
                        if (state.unimportedCleanCount > 0) CoralError.copy(alpha = 0.7f) else NavyBorder
                    ),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = CoralError)
                ) {
                    Icon(Icons.Rounded.Delete, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = if (state.isDeleting) {
                            "Deleting..."
                        } else {
                            "Delete Remaining Clean (${state.unimportedCleanCount})"
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(modifier = Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    AutoClipTab.entries.forEach { tab ->
                        val count = when (tab) {
                            AutoClipTab.SPEECH -> state.speechCount
                            AutoClipTab.NOISE -> state.noiseCount
                            AutoClipTab.REVIEW -> state.reviewCount
                        }
                        val selected = state.selectedTab == tab
                        Surface(
                            modifier = Modifier
                                .weight(1f)
                                .clickable { viewModel.selectTab(tab) },
                            shape = RoundedCornerShape(10.dp),
                            color = if (selected) PurpleSoft else NavyDeep.copy(alpha = 0.45f),
                            border = BorderStroke(1.dp, if (selected) PurpleAccent else NavyBorder)
                        ) {
                            Box(
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 9.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = "${tab.label} ($count)",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (selected) TextPrimary else TextSecondary,
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
                if (state.selectedTab == AutoClipTab.SPEECH || state.selectedTab == AutoClipTab.NOISE) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        ClipConfidenceFilter.entries.forEach { filter ->
                            FilterChip(
                                selected = state.confidenceFilter == filter,
                                onClick = { viewModel.setConfidenceFilter(filter) },
                                label = {
                                    Text(
                                        text = filter.label,
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                }
                            )
                        }
                    }
                }
                Spacer(modifier = Modifier.height(6.dp))
                OutlinedButton(
                    onClick = { confirmDeleteAllTab = state.selectedTab },
                    enabled = !state.isImporting && !state.isDeleting && activeTabUnimported > 0,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(
                        1.dp,
                        if (activeTabUnimported > 0) CoralError.copy(alpha = 0.6f) else NavyBorder
                    ),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = CoralError)
                ) {
                    Icon(Icons.Rounded.Delete, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "Delete All ${state.selectedTab.label} ($activeTabUnimported)",
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        if (state.visibleClips.isEmpty()) {
            item {
                VoiceCard {
                    Text(
                        text = when (state.selectedTab) {
                            AutoClipTab.SPEECH -> "No staged speech clips match ${state.confidenceFilter.label}."
                            AutoClipTab.NOISE -> "No staged noise clips match ${state.confidenceFilter.label}."
                            AutoClipTab.REVIEW -> "No clips waiting for manual review."
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = TextSecondary
                    )
                }
            }
        } else {
            items(state.visibleClips, key = { "clip_${it.id}" }) { clip ->
                StagedClipCard(
                    clip = clip,
                    isPlaying = state.playback.isPlaying && state.playback.activeFilePath == clip.filePath,
                    isImporting = state.isImporting || state.isDeleting,
                    onTogglePlay = { viewModel.togglePlay(clip) },
                    onImport = { viewModel.importClipToNegative(clip) },
                    onMoveBucket = { targetBucket -> viewModel.moveClipBucket(clip.id, targetBucket) },
                    onDelete = { deleteClipTarget = clip }
                )
            }
        }
    }

    deleteRawTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { deleteRawTarget = null },
            title = { Text("Delete Raw WAV?") },
            text = {
                Text(
                    "Permanently delete ${target.fileName}? Already extracted clips in Speech/Noise/Review will stay."
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.deleteRawRecording(target)
                        deleteRawTarget = null
                    }
                ) {
                    Text("Delete", color = CoralError)
                }
            },
            dismissButton = {
                TextButton(onClick = { deleteRawTarget = null }) {
                    Text("Cancel")
                }
            }
        )
    }

    deleteClipTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { deleteClipTarget = null },
            title = { Text("Delete Staged Clip?") },
            text = { Text("Delete ${target.fileName} from staging?") },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.deleteClip(target)
                        deleteClipTarget = null
                    }
                ) {
                    Text("Delete", color = CoralError)
                }
            },
            dismissButton = {
                TextButton(onClick = { deleteClipTarget = null }) {
                    Text("Cancel")
                }
            }
        )
    }

    if (confirmDeleteRemainingClean) {
        AlertDialog(
            onDismissRequest = { confirmDeleteRemainingClean = false },
            title = { Text("Delete Remaining Clean Clips?") },
            text = {
                Text(
                    "Permanently delete ${state.unimportedCleanCount} unimported Speech & Noise staged WAV(s)? " +
                        "Clips in Review and already-imported clips in Dataset > Negative will NOT be deleted."
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.deleteRemainingCleanUnimported()
                        confirmDeleteRemainingClean = false
                    }
                ) {
                    Text("Delete All", color = CoralError)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmDeleteRemainingClean = false }) {
                    Text("Cancel")
                }
            }
        )
    }

    confirmDeleteAllTab?.let { targetTab ->
        val tabCount = when (targetTab) {
            AutoClipTab.SPEECH -> state.unimportedSpeechCount
            AutoClipTab.NOISE -> state.unimportedNoiseCount
            AutoClipTab.REVIEW -> state.unimportedReviewCount
        }
        AlertDialog(
            onDismissRequest = { confirmDeleteAllTab = null },
            title = { Text("Delete All ${targetTab.label} Clips?") },
            text = {
                Text(
                    "Permanently delete $tabCount unimported staged WAV(s) in ${targetTab.label}? " +
                        "Already-imported clips in Dataset > Negative will NOT be deleted."
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.deleteAllUnimportedInTab(targetTab)
                        confirmDeleteAllTab = null
                    }
                ) {
                    Text("Delete All", color = CoralError)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmDeleteAllTab = null }) {
                    Text("Cancel")
                }
            }
        )
    }
}

@Composable
private fun ToggleRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.weight(1f)
        )
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun RawRecordingRow(
    raw: AutoRawRecordingEntity,
    onDelete: () -> Unit
) {
    val sizeBytes = remember(raw.filePath, raw.sampleCount) {
        val f = File(raw.filePath)
        if (f.exists()) f.length() else raw.sampleCount * 2L
    }
    val statusColor = when (raw.status) {
        AutoRawRecordingEntity.STATUS_DONE -> EmeraldSuccess
        AutoRawRecordingEntity.STATUS_FAILED -> CoralError
        AutoRawRecordingEntity.STATUS_SPEECH_PROCESSING,
        AutoRawRecordingEntity.STATUS_NOISE_PROCESSING -> CyanPrimary
        else -> AmberWarning
    }
    val statusLabel = when (raw.status) {
        AutoRawRecordingEntity.STATUS_DONE -> "Done"
        AutoRawRecordingEntity.STATUS_FAILED -> "Failed"
        AutoRawRecordingEntity.STATUS_SPEECH_PROCESSING -> "VAD ${raw.speechProgress}%"
        AutoRawRecordingEntity.STATUS_NOISE_PROCESSING -> "YAMNet ${raw.noiseProgress}%"
        else -> "Pending"
    }

    VoiceCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = raw.fileName,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = "${formatDurationMs(SegmentMath.durationMs(raw.sampleCount))} • ${formatByteSize(sizeBytes)}",
                    style = MaterialTheme.typography.labelMedium,
                    color = TextSecondary
                )
                raw.errorMessage?.takeIf { it.isNotBlank() }?.let { err ->
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = err,
                        style = MaterialTheme.typography.labelMedium,
                        color = CoralError
                    )
                }
            }
            Spacer(modifier = Modifier.width(8.dp))
            StatusBadge(text = statusLabel, color = statusColor)
            IconButton(onClick = onDelete) {
                Icon(
                    imageVector = Icons.Rounded.Delete,
                    contentDescription = "Delete raw WAV",
                    tint = CoralError
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StagedClipCard(
    clip: AutoClipEntity,
    isPlaying: Boolean,
    isImporting: Boolean,
    onTogglePlay: () -> Unit,
    onImport: () -> Unit,
    onMoveBucket: (String) -> Unit,
    onDelete: () -> Unit
) {
    val isImported = clip.importedRecordingId != null
    val bucketColor = when (clip.bucket) {
        AutoClipEntity.BUCKET_SPEECH -> CyanPrimary
        AutoClipEntity.BUCKET_NOISE -> PurpleAccent
        else -> AmberWarning
    }
    val hasWakeFlag = clip.wakeWordScore != null && clip.wakeWordScore >= 0.35f

    VoiceCard(borderColor = if (hasWakeFlag) CoralError.copy(alpha = 0.55f) else bucketColor.copy(alpha = 0.35f)) {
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
                Text(
                    text = clip.fileName,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = "${formatDurationMs(clip.durationMs)} • Conf ${(clip.confidence * 100).roundToInt()}% • ${clip.saveReason}",
                    style = MaterialTheme.typography.labelMedium,
                    color = TextSecondary
                )
            }
            IconButton(onClick = onDelete) {
                Icon(
                    imageVector = Icons.Rounded.Delete,
                    contentDescription = "Delete clip",
                    tint = CoralError
                )
            }
        }

        Spacer(modifier = Modifier.height(6.dp))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            StatusBadge(
                text = clip.bucket.lowercase().replaceFirstChar { it.uppercase() },
                color = bucketColor
            )
            if (clip.yamnetTopLabel.isNotBlank()) {
                StatusBadge(text = clip.yamnetTopLabel, color = PurpleAccent)
            }
            clip.wakeWordScore?.let { ws ->
                StatusBadge(
                    text = "Wake ${(ws * 100).roundToInt()}%",
                    color = if (hasWakeFlag) CoralError else EmeraldSuccess
                )
            }
            if (isImported) {
                StatusBadge(text = "Imported", color = EmeraldSuccess)
            }
        }

        Spacer(modifier = Modifier.height(8.dp))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            if (!isImported) {
                Button(
                    onClick = onImport,
                    enabled = !isImporting,
                    shape = RoundedCornerShape(10.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = EmeraldSuccess,
                        contentColor = NavyDeep
                    )
                ) {
                    Text("To Negative", maxLines = 1, softWrap = false)
                }
            }
            if (clip.bucket != AutoClipEntity.BUCKET_SPEECH) {
                OutlinedButton(
                    onClick = { onMoveBucket(AutoClipEntity.BUCKET_SPEECH) },
                    shape = RoundedCornerShape(10.dp),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                ) {
                    Text("To Speech", maxLines = 1, softWrap = false)
                }
            }
            if (clip.bucket != AutoClipEntity.BUCKET_NOISE) {
                OutlinedButton(
                    onClick = { onMoveBucket(AutoClipEntity.BUCKET_NOISE) },
                    shape = RoundedCornerShape(10.dp),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                ) {
                    Text("To Noise", maxLines = 1, softWrap = false)
                }
            }
            if (clip.bucket != AutoClipEntity.BUCKET_REVIEW) {
                OutlinedButton(
                    onClick = { onMoveBucket(AutoClipEntity.BUCKET_REVIEW) },
                    shape = RoundedCornerShape(10.dp),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                ) {
                    Text("To Review", maxLines = 1, softWrap = false)
                }
            }
        }
    }
}
