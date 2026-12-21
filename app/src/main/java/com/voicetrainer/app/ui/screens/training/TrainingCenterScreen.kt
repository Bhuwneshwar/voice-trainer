package com.voicetrainer.app.ui.screens.training

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.voicetrainer.app.data.TrainingRunEntity
import com.voicetrainer.app.training.TrainingRepository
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
import java.util.Locale

@Composable
fun TrainingCenterScreen(
    viewModel: TrainingCenterViewModel = viewModel()
) {
    val state by viewModel.uiState.collectAsState()
    val context = LocalContext.current

    var wwUrlInput by remember(state.wakeWordColabUrl) { mutableStateOf(state.wakeWordColabUrl) }
    var vvUrlInput by remember(state.voiceVerifyColabUrl) { mutableStateOf(state.voiceVerifyColabUrl) }

    val reportPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            viewModel.importTrainingReport(uri)
        }
    }

    fun openUrlInBrowser(url: String) {
        val safeUrl = if (url.startsWith("http://") || url.startsWith("https://")) {
            url
        } else {
            "https://$url"
        }
        runCatching {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(safeUrl)))
        }
    }

    val isMinimumReady = state.stats.positiveCount >= 5 && state.stats.negativeCount >= 5
    val isRecommendedReady = state.stats.positiveCount >= 20 && state.stats.negativeCount >= 30

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            SectionHeader(
                title = "Training Center",
                subtitle = "Manual Google Colab training for openWakeWord & Voice Verification"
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
            val readinessBadge = when {
                isRecommendedReady -> "Dataset Ready" to EmeraldSuccess
                isMinimumReady -> "Minimum Ready (Small)" to AmberWarning
                else -> "Need More Samples" to CoralError
            }
            VoiceCard(borderColor = readinessBadge.second.copy(alpha = 0.45f)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(text = "Dataset Preparation Status", style = MaterialTheme.typography.titleMedium)
                    StatusBadge(text = readinessBadge.first, color = readinessBadge.second)
                }
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = "Wake phrase: \"${state.wakePhrase}\"\n" +
                        "Positive: ${state.stats.positiveCount} clips (${formatDurationMs(state.stats.positiveDurationMs)})\n" +
                        "Negative: ${state.stats.negativeCount} clips (${formatDurationMs(state.stats.negativeDurationMs)})\n" +
                        "Valid 16 kHz WAVs: ${state.stats.validWavCount}/${state.stats.totalCount}",
                    style = MaterialTheme.typography.bodyMedium
                )
                state.lastDriveSyncSummary?.let { sync ->
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(text = "Drive Sync: $sync", style = MaterialTheme.typography.bodyMedium, color = CyanPrimary)
                }
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "Note: Google Colab runs manually in your browser. Sync your dataset to Drive first, " +
                        "then run Notebook 1 or Notebook 2 in Colab.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = TextSecondary
                )
            }
        }

        item {
            NotebookCard(
                badgeText = "Notebook 1 • openWakeWord",
                badgeColor = CyanPrimary,
                title = "Custom Wake-Word Training (hello_max.onnx)",
                instructions = "1. Export 01_wake_word_openwakeword.ipynb to Downloads or open Colab.\n" +
                    "2. Upload/open the notebook in Google Colab and mount Google Drive.\n" +
                    "3. Set DATASET_DIR to your Drive dataset folder and run all cells.\n" +
                    "4. Colab outputs hello_max.onnx and training_report_wakeword.json.",
                urlValue = wwUrlInput,
                onUrlChange = { wwUrlInput = it },
                onSaveUrl = { viewModel.saveWakeWordColabUrl(wwUrlInput) },
                onOpenColab = { openUrlInBrowser(wwUrlInput) },
                onExportNotebook = {
                    viewModel.exportNotebookToDownloads(TrainingRepository.NOTEBOOK_WAKE_WORD)
                }
            )
        }

        item {
            NotebookCard(
                badgeText = "Notebook 2 • Voice Verification",
                badgeColor = PurpleAccent,
                title = "Personal Voice Verification (voice_verifier.onnx)",
                instructions = "1. Separate speaker-verification pipeline (does not replace wake-word).\n" +
                    "2. Extracts 64-bin Log-Mel features and exports Android-ready voice_verifier.onnx + config JSON (no Python pickle).\n" +
                    "3. Limitation: Passive acoustic verification can still be fooled by replayed-voice attacks.",
                urlValue = vvUrlInput,
                onUrlChange = { vvUrlInput = it },
                onSaveUrl = { viewModel.saveVoiceVerifyColabUrl(vvUrlInput) },
                onOpenColab = { openUrlInBrowser(vvUrlInput) },
                onExportNotebook = {
                    viewModel.exportNotebookToDownloads(TrainingRepository.NOTEBOOK_VOICE_VERIFY)
                }
            )
        }

        item {
            VoiceCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Training Status & Evaluation Reports",
                            style = MaterialTheme.typography.titleMedium
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = "Import training_report_*.json generated by Colab",
                            style = MaterialTheme.typography.bodyMedium,
                            color = TextSecondary
                        )
                    }
                }
                Spacer(modifier = Modifier.height(10.dp))
                Button(
                    onClick = { reportPickerLauncher.launch(arrayOf("application/json", "*/*")) },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = CyanPrimary,
                        contentColor = NavyDeep
                    )
                ) {
                    Icon(Icons.Rounded.UploadFile, contentDescription = null)
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Import Training Report JSON")
                }
            }
        }

        if (state.trainingRuns.isEmpty()) {
            item {
                VoiceCard {
                    Text(
                        text = "No training reports imported yet. After running a Colab notebook, import its JSON report here to track FAR, FRR, Precision, Recall, and version.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = TextSecondary
                    )
                }
            }
        } else {
            items(state.trainingRuns, key = { it.id }) { run ->
                TrainingRunCard(run)
            }
        }
    }
}

@Composable
private fun NotebookCard(
    badgeText: String,
    badgeColor: androidx.compose.ui.graphics.Color,
    title: String,
    instructions: String,
    urlValue: String,
    onUrlChange: (String) -> Unit,
    onSaveUrl: () -> Unit,
    onOpenColab: () -> Unit,
    onExportNotebook: () -> Unit
) {
    VoiceCard(borderColor = badgeColor.copy(alpha = 0.45f)) {
        StatusBadge(text = badgeText, color = badgeColor)
        Spacer(modifier = Modifier.height(8.dp))
        Text(text = title, style = MaterialTheme.typography.titleMedium)
        Spacer(modifier = Modifier.height(6.dp))
        Text(text = instructions, style = MaterialTheme.typography.bodyMedium, color = TextSecondary)
        Spacer(modifier = Modifier.height(10.dp))
        OutlinedTextField(
            value = urlValue,
            onValueChange = onUrlChange,
            singleLine = true,
            label = { Text("Colab Notebook URL") },
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(modifier = Modifier.height(8.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedButton(
                onClick = onSaveUrl,
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(12.dp)
            ) {
                Text("Save Link")
            }
            Button(
                onClick = onOpenColab,
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = badgeColor,
                    contentColor = NavyDeep
                )
            ) {
                Icon(Icons.AutoMirrored.Rounded.OpenInNew, contentDescription = null)
                Spacer(modifier = Modifier.width(4.dp))
                Text("Open Colab")
            }
        }
        Spacer(modifier = Modifier.height(8.dp))
        OutlinedButton(
            onClick = onExportNotebook,
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp)
        ) {
            Icon(Icons.Rounded.Download, contentDescription = null)
            Spacer(modifier = Modifier.width(6.dp))
            Text("Export .ipynb to Downloads")
        }
    }
}

@Composable
private fun TrainingRunCard(run: TrainingRunEntity) {
    val isWake = run.pipelineType == TrainingRunEntity.PIPELINE_WAKE_WORD
    val color = if (isWake) CyanPrimary else PurpleAccent
    val label = if (isWake) "Wake-Word" else "Voice Verification"

    VoiceCard(borderColor = color.copy(alpha = 0.45f)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(text = "${run.modelName} (${run.modelVersion})", style = MaterialTheme.typography.titleMedium)
            StatusBadge(text = label, color = color)
        }
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = "Trained: ${run.trainedAtUtc.ifBlank { "Imported" }} • Unseen test clips: ${run.unseenTestSamples}",
            style = MaterialTheme.typography.bodyMedium,
            color = TextSecondary
        )
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = String.format(
                Locale.US,
                "FAR: %.2f%% • FRR: %.2f%% • Precision: %.2f%% • Recall: %.2f%% • Acc: %.2f%%",
                run.falseAcceptanceRate * 100.0,
                run.falseRejectionRate * 100.0,
                run.precision * 100.0,
                run.recall * 100.0,
                run.accuracy * 100.0
            ),
            style = MaterialTheme.typography.bodyMedium
        )
        if (run.notes.isNotBlank()) {
            Spacer(modifier = Modifier.height(4.dp))
            Text(text = run.notes, style = MaterialTheme.typography.bodyMedium, color = TextSecondary)
        }
    }
}
