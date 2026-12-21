package com.voicetrainer.app.ui.screens.details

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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import com.voicetrainer.app.audio.QualityStatus
import com.voicetrainer.app.audio.SampleCategory
import com.voicetrainer.app.ui.components.SectionHeader
import com.voicetrainer.app.ui.components.StatusBadge
import com.voicetrainer.app.ui.components.VoiceCard
import com.voicetrainer.app.ui.components.formatByteSize
import com.voicetrainer.app.ui.components.formatDurationMs
import com.voicetrainer.app.ui.theme.AmberWarning
import com.voicetrainer.app.ui.theme.CoralError
import com.voicetrainer.app.ui.theme.CyanPrimary
import com.voicetrainer.app.ui.theme.EmeraldSuccess
import com.voicetrainer.app.ui.theme.NavyDeep
import com.voicetrainer.app.ui.theme.PurpleAccent
import com.voicetrainer.app.ui.theme.TextSecondary
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun RecordingDetailsScreen(
    recordingId: String,
    onDeleted: () -> Unit,
    viewModel: RecordingDetailsViewModel = viewModel()
) {
    val state by viewModel.uiState.collectAsState()
    val lifecycleOwner = LocalLifecycleOwner.current

    var showRenameDialog by remember { mutableStateOf(false) }
    var renameText by remember { mutableStateOf("") }
    var showDeleteDialog by remember { mutableStateOf(false) }

    LaunchedEffect(recordingId) {
        viewModel.bind(recordingId)
    }

    LaunchedEffect(state.deletedSuccessfully) {
        if (state.deletedSuccessfully) {
            onDeleted()
        }
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) {
                viewModel.stopPlayback()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val rec = state.recording
    if (rec == null) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(16.dp)
        ) {
            item {
                VoiceCard {
                    Text(
                        text = "Recording not found or deleted.",
                        style = MaterialTheme.typography.titleMedium
                    )
                }
            }
        }
        return
    }

    val isPositive = rec.category == SampleCategory.POSITIVE.name
    val isPlaying = state.playback.isPlaying && state.playback.activeFilePath == rec.filePath
    val durationMs = rec.durationMs.coerceAtLeast(1L)
    val progress = if (isPlaying) {
        (state.playback.positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
    } else {
        0f
    }
    val dateLabel = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
        .format(Date(rec.createdAtMs))

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            SectionHeader(
                title = rec.fileName,
                subtitle = "Created $dateLabel"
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
                VoiceCard(borderColor = EmeraldSuccess.copy(alpha = 0.6f)) {
                    Text(text = msg, style = MaterialTheme.typography.bodyMedium, color = EmeraldSuccess)
                }
            }
        }

        item {
            VoiceCard(borderColor = CyanPrimary.copy(alpha = 0.4f)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Button(
                        onClick = { viewModel.togglePlayback() },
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
                        Text(if (isPlaying) "Stop" else "Play")
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        LinearProgressIndicator(
                            progress = { progress },
                            modifier = Modifier.fillMaxWidth(),
                            color = CyanPrimary
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "${formatDurationMs(if (isPlaying) state.playback.positionMs else 0L)} / ${formatDurationMs(rec.durationMs)}",
                            style = MaterialTheme.typography.labelMedium,
                            color = TextSecondary
                        )
                    }
                }
            }
        }

        item {
            val qualColor = when (rec.qualityStatus) {
                QualityStatus.GOOD.name -> EmeraldSuccess
                QualityStatus.WARNING.name -> AmberWarning
                else -> CoralError
            }
            VoiceCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(text = "WAV & Quality Inspection", style = MaterialTheme.typography.titleMedium)
                    StatusBadge(text = rec.qualityStatus, color = qualColor)
                }
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = "Format: ${if (rec.isValidWav) "Valid WAV" else "Invalid WAV"} • " +
                        "${rec.sampleRateHz} Hz • ${rec.bitsPerSample}-bit • ${rec.channels} ch\n" +
                        "Size: ${formatByteSize(rec.sizeBytes)} • RMS: ${String.format(Locale.US, "%.1f", rec.rmsDbfs)} dBFS • Peak: ${rec.peakAmplitude}/32767",
                    style = MaterialTheme.typography.bodyMedium,
                    color = TextSecondary
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "SHA-256: ${rec.sha256.take(24)}...",
                    style = MaterialTheme.typography.labelMedium,
                    fontFamily = FontFamily.Monospace,
                    color = TextSecondary
                )
            }
        }

        item {
            VoiceCard {
                Text(text = "Dataset Category", style = MaterialTheme.typography.titleMedium)
                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    FilterChip(
                        selected = isPositive,
                        onClick = { viewModel.switchCategory(SampleCategory.POSITIVE) },
                        label = { Text("Positive") },
                        modifier = Modifier.weight(1f)
                    )
                    FilterChip(
                        selected = !isPositive,
                        onClick = { viewModel.switchCategory(SampleCategory.NEGATIVE) },
                        label = { Text("Negative") },
                        modifier = Modifier.weight(1f)
                    )
                }

                Spacer(modifier = Modifier.height(12.dp))
                if (isPositive) {
                    OutlinedTextField(
                        value = state.wakePhraseInput,
                        onValueChange = { viewModel.updateWakePhraseInput(it) },
                        singleLine = true,
                        label = { Text("Wake phrase") },
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                }
                OutlinedTextField(
                    value = state.environmentInput,
                    onValueChange = { viewModel.updateEnvironmentInput(it) },
                    singleLine = true,
                    label = { Text("Environment / style tag") },
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(10.dp))
                OutlinedTextField(
                    value = state.notesInput,
                    onValueChange = { viewModel.updateNotesInput(it) },
                    minLines = 2,
                    maxLines = 4,
                    label = { Text("Notes") },
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(12.dp))
                Button(
                    onClick = { viewModel.saveMetadata() },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = CyanPrimary,
                        contentColor = NavyDeep
                    )
                ) {
                    Icon(Icons.Rounded.Save, contentDescription = null)
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Save Metadata")
                }
            }
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedButton(
                    onClick = {
                        renameText = rec.fileName.removeSuffix(".wav")
                        showRenameDialog = true
                    },
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Icon(Icons.Rounded.Edit, contentDescription = null)
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Rename")
                }
                OutlinedButton(
                    onClick = { showDeleteDialog = true },
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Icon(Icons.Rounded.Delete, contentDescription = null, tint = CoralError)
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Delete", color = CoralError)
                }
            }
        }
    }

    if (showRenameDialog) {
        AlertDialog(
            onDismissRequest = { showRenameDialog = false },
            title = { Text("Rename Recording") },
            text = {
                OutlinedTextField(
                    value = renameText,
                    onValueChange = { renameText = it },
                    singleLine = true,
                    label = { Text("Clip name") },
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.renameRecording(renameText)
                        showRenameDialog = false
                    }
                ) {
                    Text("Rename")
                }
            },
            dismissButton = {
                TextButton(onClick = { showRenameDialog = false }) {
                    Text("Cancel")
                }
            }
        )
    }

    if (showDeleteDialog) {
        AlertDialog(
            onDismissRequest = { showDeleteDialog = false },
            title = { Text("Delete Recording?") },
            text = { Text("Permanently delete ${rec.fileName}?") },
            confirmButton = {
                TextButton(
                    onClick = {
                        showDeleteDialog = false
                        viewModel.deleteRecording()
                    }
                ) {
                    Text("Delete", color = CoralError)
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteDialog = false }) {
                    Text("Cancel")
                }
            }
        )
    }
}
