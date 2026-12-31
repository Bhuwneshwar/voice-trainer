package com.voicetrainer.app.ui.screens.models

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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BluetoothAudio
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.FileUpload
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.IosShare
import androidx.compose.material.icons.rounded.PlayArrow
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
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.voicetrainer.app.data.ModelEntity
import com.voicetrainer.app.data.TrainingRunEntity
import com.voicetrainer.app.ui.components.SectionHeader
import com.voicetrainer.app.ui.components.StatusBadge
import com.voicetrainer.app.ui.components.VoiceCard
import com.voicetrainer.app.ui.components.formatByteSize
import com.voicetrainer.app.ui.theme.AmberWarning
import com.voicetrainer.app.ui.theme.CoralError
import com.voicetrainer.app.ui.theme.CyanPrimary
import com.voicetrainer.app.ui.theme.EmeraldSuccess
import com.voicetrainer.app.ui.theme.NavyDeep
import com.voicetrainer.app.ui.theme.PurpleAccent
import com.voicetrainer.app.ui.theme.TextSecondary

@Composable
fun ModelManagerScreen(
    onOpenTester: () -> Unit = {},
    viewModel: ModelManagerViewModel = viewModel()
) {
    val state by viewModel.uiState.collectAsState()

    var showImportConfigDialog by remember { mutableStateOf(false) }
    var importPipeline by remember { mutableStateOf(TrainingRunEntity.PIPELINE_WAKE_WORD) }
    var importVersion by remember { mutableStateOf("v1.0.0") }

    var showDownloadDialog by remember { mutableStateOf(false) }
    var downloadUrl by remember { mutableStateOf("") }
    var downloadPipeline by remember { mutableStateOf(TrainingRunEntity.PIPELINE_WAKE_WORD) }
    var downloadVersion by remember { mutableStateOf("v1.0.0") }

    var exportTargetModel by remember { mutableStateOf<ModelEntity?>(null) }
    var deleteTargetModel by remember { mutableStateOf<ModelEntity?>(null) }

    val openOnnxLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            viewModel.importOnnxFromUri(uri, importPipeline, importVersion)
        }
    }

    val exportOnnxLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/octet-stream")
    ) { uri ->
        val model = exportTargetModel
        exportTargetModel = null
        if (uri != null && model != null) {
            viewModel.exportToUri(model, uri)
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            SectionHeader(
                title = "Model Manager",
                subtitle = "Validate, activate, test, and export ONNX models for assistant apps"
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
            VoiceCard(borderColor = PurpleAccent.copy(alpha = 0.55f)) {
                StatusBadge(text = "Real Audio • Bluetooth Mic", color = PurpleAccent)
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "Live Mic / WAV Tester",
                    style = MaterialTheme.typography.titleMedium
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = "Test hello_max.onnx + voice_verifier.onnx live with phone or Bluetooth headset mic, or score any saved WAV clip.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = TextSecondary
                )
                Spacer(modifier = Modifier.height(10.dp))
                Button(
                    onClick = onOpenTester,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(46.dp),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = PurpleAccent,
                        contentColor = NavyDeep
                    )
                ) {
                    Icon(Icons.Rounded.BluetoothAudio, contentDescription = null)
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Open Live / WAV Tester", maxLines = 1, softWrap = false)
                }
            }
        }

        item {
            VoiceCard(borderColor = CyanPrimary.copy(alpha = 0.4f)) {
                Text(text = "Add Trained ONNX Model", style = MaterialTheme.typography.titleMedium)
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "Only verified ONNX Runtime models are accepted. Python pickle (.pkl) files are rejected.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = TextSecondary
                )
                state.downloadProgress?.let { pct ->
                    Spacer(modifier = Modifier.height(10.dp))
                    LinearProgressIndicator(
                        progress = { pct / 100f },
                        modifier = Modifier.fillMaxWidth(),
                        color = CyanPrimary
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "Downloading... $pct%",
                        style = MaterialTheme.typography.labelMedium,
                        color = CyanPrimary
                    )
                }
                Spacer(modifier = Modifier.height(12.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = { showImportConfigDialog = true },
                        enabled = !state.isBusy,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(12.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = CyanPrimary,
                            contentColor = NavyDeep
                        )
                    ) {
                        Icon(Icons.Rounded.FileUpload, contentDescription = null)
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Import", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                    }
                    OutlinedButton(
                        onClick = { showDownloadDialog = true },
                        enabled = !state.isBusy,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(12.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp)
                    ) {
                        Icon(Icons.Rounded.CloudDownload, contentDescription = null)
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("URL", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                    }
                }
                if (state.safFolderUri != null) {
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedButton(
                        onClick = { viewModel.scanSafFolderForModels() },
                        enabled = !state.isBusy,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Icon(Icons.Rounded.FolderOpen, contentDescription = null)
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Pull Models from SAF Folder")
                    }
                }
            }
        }

        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                ModelPipelineFilter.entries.forEach { f ->
                    FilterChip(
                        selected = state.filter == f,
                        onClick = { viewModel.setFilter(f) },
                        label = { Text(f.label, maxLines = 1, softWrap = false) }
                    )
                }
            }
        }

        if (state.filteredModels.isEmpty()) {
            item {
                VoiceCard {
                    StatusBadge(text = "0 Models", color = AmberWarning)
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = "No ONNX models in this view yet. Train hello_max.onnx or voice_verifier.onnx in Google Colab, then import or download here.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = TextSecondary
                    )
                }
            }
        } else {
            items(state.filteredModels, key = { it.id }) { model ->
                ModelCard(
                    model = model,
                    isBusy = state.isBusy,
                    onToggleActivate = { viewModel.toggleActivate(model) },
                    onTestInference = { viewModel.testInference(model) },
                    onExportDownloads = { viewModel.exportToDownloads(model) },
                    onExportSaf = {
                        exportTargetModel = model
                        exportOnnxLauncher.launch("${model.version}_${model.fileName}")
                    },
                    onDelete = { deleteTargetModel = model }
                )
            }
        }
    }

    if (showImportConfigDialog) {
        AlertDialog(
            onDismissRequest = { showImportConfigDialog = false },
            title = { Text("Import ONNX Model") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Select model pipeline and version before picking the .onnx file:")
                    PipelineSelectorRow(
                        selected = importPipeline,
                        onSelect = { importPipeline = it }
                    )
                    OutlinedTextField(
                        value = importVersion,
                        onValueChange = { importVersion = it },
                        singleLine = true,
                        label = { Text("Model version") },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showImportConfigDialog = false
                        openOnnxLauncher.launch(arrayOf("*/*"))
                    }
                ) {
                    Text("Pick .onnx File")
                }
            },
            dismissButton = {
                TextButton(onClick = { showImportConfigDialog = false }) {
                    Text("Cancel")
                }
            }
        )
    }

    if (showDownloadDialog) {
        AlertDialog(
            onDismissRequest = { showDownloadDialog = false },
            title = { Text("Download ONNX Model") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = downloadUrl,
                        onValueChange = { downloadUrl = it },
                        singleLine = true,
                        label = { Text("Direct HTTPS .onnx URL") },
                        modifier = Modifier.fillMaxWidth()
                    )
                    PipelineSelectorRow(
                        selected = downloadPipeline,
                        onSelect = { downloadPipeline = it }
                    )
                    OutlinedTextField(
                        value = downloadVersion,
                        onValueChange = { downloadVersion = it },
                        singleLine = true,
                        label = { Text("Model version") },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showDownloadDialog = false
                        viewModel.downloadOnnxFromUrl(downloadUrl, downloadPipeline, downloadVersion)
                    }
                ) {
                    Text("Download")
                }
            },
            dismissButton = {
                TextButton(onClick = { showDownloadDialog = false }) {
                    Text("Cancel")
                }
            }
        )
    }

    deleteTargetModel?.let { target ->
        AlertDialog(
            onDismissRequest = { deleteTargetModel = null },
            title = { Text("Delete Model?") },
            text = { Text("Delete ${target.fileName} (${target.version}) from local storage?") },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.deleteModel(target)
                        deleteTargetModel = null
                    }
                ) {
                    Text("Delete", color = CoralError)
                }
            },
            dismissButton = {
                TextButton(onClick = { deleteTargetModel = null }) {
                    Text("Cancel")
                }
            }
        )
    }
}

@Composable
private fun PipelineSelectorRow(
    selected: String,
    onSelect: (String) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        FilterChip(
            selected = selected == TrainingRunEntity.PIPELINE_WAKE_WORD,
            onClick = { onSelect(TrainingRunEntity.PIPELINE_WAKE_WORD) },
            label = { Text("Wake-Word") },
            modifier = Modifier.weight(1f)
        )
        FilterChip(
            selected = selected == TrainingRunEntity.PIPELINE_VOICE_VERIFICATION,
            onClick = { onSelect(TrainingRunEntity.PIPELINE_VOICE_VERIFICATION) },
            label = { Text("Voice Verify") },
            modifier = Modifier.weight(1f)
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ModelCard(
    model: ModelEntity,
    isBusy: Boolean,
    onToggleActivate: () -> Unit,
    onTestInference: () -> Unit,
    onExportDownloads: () -> Unit,
    onExportSaf: () -> Unit,
    onDelete: () -> Unit
) {
    val isWake = model.pipelineType == TrainingRunEntity.PIPELINE_WAKE_WORD
    val pipelineColor = if (isWake) CyanPrimary else PurpleAccent
    val pipelineLabel = if (isWake) "Wake-Word" else "Voice Verification"

    VoiceCard(
        borderColor = if (model.isActive) EmeraldSuccess.copy(alpha = 0.7f) else pipelineColor.copy(alpha = 0.4f)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "${model.fileName} (${model.version})",
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.weight(1f)
            )
            if (model.isActive) {
                StatusBadge(text = "Active", color = EmeraldSuccess)
            } else {
                StatusBadge(text = pipelineLabel, color = pipelineColor)
            }
        }
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = "${if (isWake) "Wake-Word" else "Voice Verification"} • ${formatByteSize(model.sizeBytes)} • Source: ${model.sourceLabel}",
            style = MaterialTheme.typography.bodyMedium,
            color = TextSecondary
        )
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = "In: ${model.inputSignature}\nOut: ${model.outputSignature}",
            style = MaterialTheme.typography.labelMedium,
            fontFamily = FontFamily.Monospace,
            color = TextSecondary
        )
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = "SHA-256: ${model.sha256.take(20)}...",
            style = MaterialTheme.typography.labelMedium,
            fontFamily = FontFamily.Monospace,
            color = TextSecondary
        )
        Spacer(modifier = Modifier.height(10.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Button(
                onClick = onToggleActivate,
                enabled = !isBusy && model.isValidOnnx,
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(12.dp),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (model.isActive) AmberWarning else EmeraldSuccess,
                    contentColor = NavyDeep
                )
            ) {
                Icon(Icons.Rounded.CheckCircle, contentDescription = null)
                Spacer(modifier = Modifier.width(4.dp))
                Text(if (model.isActive) "Deactivate" else "Activate", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
            }
            OutlinedButton(
                onClick = onTestInference,
                enabled = !isBusy && model.isValidOnnx,
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(12.dp),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp)
            ) {
                Icon(Icons.Rounded.PlayArrow, contentDescription = null)
                Spacer(modifier = Modifier.width(4.dp))
                Text("Sanity Test", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
            }
        }
        Spacer(modifier = Modifier.height(8.dp))
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            TextButton(onClick = onExportDownloads) {
                Icon(Icons.Rounded.IosShare, contentDescription = null)
                Spacer(modifier = Modifier.width(4.dp))
                Text("Export", maxLines = 1, softWrap = false)
            }
            TextButton(onClick = onExportSaf) {
                Text("Save As...", maxLines = 1, softWrap = false)
            }
            TextButton(onClick = onDelete) {
                Icon(Icons.Rounded.Delete, contentDescription = null, tint = CoralError)
                Spacer(modifier = Modifier.width(4.dp))
                Text("Delete", color = CoralError, maxLines = 1, softWrap = false)
            }
        }
    }
}
