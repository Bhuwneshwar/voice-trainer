package com.voicetrainer.app.ui.screens.dataset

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
import androidx.compose.material.icons.rounded.Archive
import androidx.compose.material.icons.rounded.AutoMode
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import com.voicetrainer.app.audio.QualityStatus
import com.voicetrainer.app.audio.SampleCategory
import com.voicetrainer.app.data.RecordingEntity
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
fun DatasetManagerScreen(
    onOpenStudio: () -> Unit,
    onOpenAutoCollector: () -> Unit,
    onOpenDetails: (String) -> Unit,
    viewModel: DatasetManagerViewModel = viewModel()
) {
    val state by viewModel.uiState.collectAsState()
    val lifecycleOwner = LocalLifecycleOwner.current
    var deleteTarget by remember { mutableStateOf<RecordingEntity?>(null) }

    val zipCreateLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/zip")
    ) { uri ->
        if (uri != null) {
            viewModel.exportDatasetZipToUri(uri)
        }
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> viewModel.refreshSync()
                Lifecycle.Event.ON_STOP -> viewModel.stopPlayback()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            SectionHeader(
                title = "Dataset Manager",
                subtitle = "Positive wake phrase (\"${state.wakePhrase}\") & Negative speech/noise"
            )
        }

        item {
            val stats = state.stats
            VoiceCard(borderColor = CyanPrimary.copy(alpha = 0.4f)) {
                Text(
                    text = "Dataset Statistics",
                    style = MaterialTheme.typography.titleMedium
                )
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = "Total: ${stats.totalCount} clips (${formatDurationMs(stats.totalDurationMs)}) • " +
                        "Size: ${formatByteSize(stats.totalBytes)}",
                    style = MaterialTheme.typography.bodyMedium
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "Positive: ${stats.positiveCount} (${formatDurationMs(stats.positiveDurationMs)}) • " +
                        "Negative: ${stats.negativeCount} (${formatDurationMs(stats.negativeDurationMs)})",
                    style = MaterialTheme.typography.bodyMedium,
                    color = TextSecondary
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "WAV Format Valid: ${stats.validWavCount}/${stats.totalCount} • " +
                        "Good Quality: ${stats.goodQualityCount} • Check/Poor: ${stats.warningOrPoorCount}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = TextSecondary
                )
            }
        }

        item {
            VoiceCard(borderColor = PurpleAccent.copy(alpha = 0.35f)) {
                Text(
                    text = "Collection Diversity Tips",
                    style = MaterialTheme.typography.titleMedium
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "• Positive: vary speaking speed, tone, mic distance, and quiet/noisy rooms.\n" +
                        "• Negative: record normal conversations, everyday speech, similar phrases, and background noise.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = TextSecondary
                )
                Spacer(modifier = Modifier.height(10.dp))
                OutlinedButton(
                    onClick = onOpenAutoCollector,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Icon(Icons.Rounded.AutoMode, contentDescription = null)
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Auto Negative Collector", maxLines = 1, softWrap = false)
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
                VoiceCard(borderColor = EmeraldSuccess.copy(alpha = 0.6f)) {
                    Text(text = msg, style = MaterialTheme.typography.bodyMedium, color = EmeraldSuccess)
                }
            }
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = { viewModel.exportDatasetZipToDownloads() },
                    enabled = !state.isExporting && state.allRecordings.isNotEmpty(),
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = CyanPrimary,
                        contentColor = NavyDeep
                    )
                ) {
                    Icon(Icons.Rounded.Archive, contentDescription = null)
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(if (state.isExporting) "Exporting..." else "ZIP to Downloads")
                }
                OutlinedButton(
                    onClick = {
                        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
                        zipCreateLauncher.launch("VoiceTrainer_dataset_$stamp.zip")
                    },
                    enabled = !state.isExporting && state.allRecordings.isNotEmpty(),
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text("Save ZIP As...")
                }
            }
        }

        item {
            OutlinedTextField(
                value = state.searchQuery,
                onValueChange = { viewModel.setSearchQuery(it) },
                singleLine = true,
                leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                label = { Text("Search filename, environment, or notes") },
                modifier = Modifier.fillMaxWidth()
            )
        }

        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    CategoryFilter.entries.forEach { cat ->
                        FilterChip(
                            selected = state.selectedCategory == cat,
                            onClick = { viewModel.setCategoryFilter(cat) },
                            label = { Text(cat.label) },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    QualityFilter.entries.forEach { qual ->
                        FilterChip(
                            selected = state.selectedQuality == qual,
                            onClick = { viewModel.setQualityFilter(qual) },
                            label = { Text(qual.label) }
                        )
                    }
                }
            }
        }

        if (state.filteredRecordings.isEmpty()) {
            item {
                VoiceCard {
                    Text(
                        text = if (state.allRecordings.isEmpty()) {
                            "No dataset recordings yet. Open Recording Studio to capture Positive and Negative clips."
                        } else {
                            "No recordings match your current search/filter."
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = TextSecondary
                    )
                    if (state.allRecordings.isEmpty()) {
                        Spacer(modifier = Modifier.height(12.dp))
                        Button(
                            onClick = onOpenStudio,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = CyanPrimary,
                                contentColor = NavyDeep
                            )
                        ) {
                            Icon(Icons.Rounded.Mic, contentDescription = null)
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Open Recording Studio")
                        }
                    }
                }
            }
        } else {
            items(state.filteredRecordings, key = { it.id }) { rec ->
                DatasetRecordingCard(
                    recording = rec,
                    isPlaying = state.playback.isPlaying &&
                        state.playback.activeFilePath == rec.filePath,
                    onTogglePlay = { viewModel.togglePlayback(rec) },
                    onOpenDetails = { onOpenDetails(rec.id) },
                    onDelete = { deleteTarget = rec }
                )
            }
        }
    }

    deleteTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text("Delete Recording?") },
            text = { Text("Delete ${target.fileName} from dataset?") },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.deleteRecording(target)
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
private fun DatasetRecordingCard(
    recording: RecordingEntity,
    isPlaying: Boolean,
    onTogglePlay: () -> Unit,
    onOpenDetails: () -> Unit,
    onDelete: () -> Unit
) {
    val isPositive = recording.category == SampleCategory.POSITIVE.name
    val catColor = if (isPositive) EmeraldSuccess else PurpleAccent
    val qualityColor = when (recording.qualityStatus) {
        QualityStatus.GOOD.name -> EmeraldSuccess
        QualityStatus.WARNING.name -> AmberWarning
        else -> CoralError
    }

    VoiceCard(onClick = onOpenDetails) {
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
            IconButton(onClick = onDelete) {
                Icon(
                    imageVector = Icons.Rounded.Delete,
                    contentDescription = "Delete",
                    tint = CoralError
                )
            }
        }
        Spacer(modifier = Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StatusBadge(
                text = if (isPositive) "Positive" else "Negative",
                color = catColor
            )
            StatusBadge(
                text = if (recording.isValidWav) "WAV 16k" else "Invalid WAV",
                color = if (recording.isValidWav) CyanPrimary else CoralError
            )
            StatusBadge(
                text = recording.qualityStatus.lowercase().replaceFirstChar { it.uppercase() },
                color = qualityColor
            )
        }
    }
}
