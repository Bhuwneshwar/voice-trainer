package com.voicetrainer.app.ui.screens.drive

import android.content.Intent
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
import androidx.compose.material.icons.rounded.CloudUpload
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Refresh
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.voicetrainer.app.audio.SampleCategory
import com.voicetrainer.app.data.DriveSyncMode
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

@Composable
fun GoogleDriveScreen(
    viewModel: GoogleDriveViewModel = viewModel()
) {
    val state by viewModel.uiState.collectAsState()
    val context = LocalContext.current
    var folderIdInput by remember(state.restFolderId) { mutableStateOf(state.restFolderId) }

    val openTreeLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) {
            val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or
                Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            runCatching {
                context.contentResolver.takePersistableUriPermission(uri, flags)
            }
            viewModel.onSafFolderPicked(uri)
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            SectionHeader(
                title = "Google Drive Sync",
                subtitle = "Separate positive/ & negative/ folders, SHA-256 deduplication, and manifest"
            )
        }

        item {
            VoiceCard {
                Text(text = "Sync Method", style = MaterialTheme.typography.titleMedium)
                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    FilterChip(
                        selected = state.syncMode == DriveSyncMode.SAF_TREE,
                        onClick = { viewModel.setSyncMode(DriveSyncMode.SAF_TREE) },
                        label = { Text("Android SAF (Preferred)") },
                        modifier = Modifier.weight(1f)
                    )
                    FilterChip(
                        selected = state.syncMode == DriveSyncMode.DRIVE_REST,
                        onClick = { viewModel.setSyncMode(DriveSyncMode.DRIVE_REST) },
                        label = { Text("Drive REST API") },
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }

        if (state.syncMode == DriveSyncMode.SAF_TREE) {
            item {
                VoiceCard(borderColor = CyanPrimary.copy(alpha = 0.4f)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(text = "SAF Destination Folder", style = MaterialTheme.typography.titleMedium)
                        StatusBadge(
                            text = if (state.hasSafPermission) "Folder Ready" else "Not Selected",
                            color = if (state.hasSafPermission) EmeraldSuccess else AmberWarning
                        )
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = if (state.hasSafPermission) {
                            "Selected: ${state.safFolderLabel ?: state.safFolderUri}\n" +
                                "Sync writes positive/, negative/, and dataset_manifest.json."
                        } else {
                            "Pick a Google Drive or cloud-synced folder via Android Storage Access Framework. " +
                                "If your phone's Drive app restricts folder-tree writes, switch to Drive REST API above."
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = TextSecondary
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = { openTreeLauncher.launch(null) },
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = CyanPrimary,
                                contentColor = NavyDeep
                            )
                        ) {
                            Icon(Icons.Rounded.FolderOpen, contentDescription = null)
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(if (state.hasSafPermission) "Change Folder" else "Select Folder")
                        }
                        if (state.safFolderUri != null) {
                            OutlinedButton(
                                onClick = { viewModel.clearSafFolder() },
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Text("Clear")
                            }
                        }
                    }
                }
            }
        } else {
            item {
                VoiceCard(borderColor = PurpleAccent.copy(alpha = 0.45f)) {
                    Text(
                        text = "Google Drive REST Configuration",
                        style = MaterialTheme.typography.titleMedium
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "No OAuth credentials or tokens are hardcoded or saved to disk. " +
                            "Your token stays in app memory only for this session.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = TextSecondary
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    OutlinedTextField(
                        value = folderIdInput,
                        onValueChange = { folderIdInput = it },
                        singleLine = true,
                        label = { Text("Drive Folder ID or URL") },
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedButton(
                        onClick = { viewModel.saveRestFolderId(folderIdInput) },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Text("Save Folder ID")
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                    OutlinedTextField(
                        value = state.restToken,
                        onValueChange = { viewModel.updateRestToken(it) },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        label = { Text("OAuth 2.0 Access Token (memory only)") },
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (state.restToken.isNotBlank()) {
                        TextButton(
                            onClick = { viewModel.clearRestToken() },
                            modifier = Modifier.align(Alignment.End)
                        ) {
                            Text("Clear Token", color = CoralError)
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
                VoiceCard(borderColor = EmeraldSuccess.copy(alpha = 0.6f)) {
                    Text(text = msg, style = MaterialTheme.typography.bodyMedium, color = EmeraldSuccess)
                }
            }
        }

        item {
            VoiceCard(borderColor = CyanPrimary.copy(alpha = 0.4f)) {
                Text(text = "Upload Progress & Manifest", style = MaterialTheme.typography.titleMedium)
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "Local: ${state.totalLocalCount} • Synced: ${state.syncedCount} • " +
                        "Pending: ${state.pendingCount} • Failed: ${state.failedCount}",
                    style = MaterialTheme.typography.bodyMedium
                )
                state.lastSyncSummary?.let { summary ->
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = summary,
                        style = MaterialTheme.typography.bodyMedium,
                        color = TextSecondary
                    )
                }

                if (state.isSyncRunning) {
                    Spacer(modifier = Modifier.height(12.dp))
                    val progress = if (state.progressTotal > 0) {
                        (state.progressCompleted.toFloat() / state.progressTotal.toFloat()).coerceIn(0f, 1f)
                    } else {
                        0f
                    }
                    if (state.progressTotal > 0) {
                        LinearProgressIndicator(
                            progress = { progress },
                            modifier = Modifier.fillMaxWidth(),
                            color = CyanPrimary
                        )
                    } else {
                        LinearProgressIndicator(
                            modifier = Modifier.fillMaxWidth(),
                            color = CyanPrimary
                        )
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = if (state.currentFileName.isNotBlank()) {
                            "Uploading ${state.currentFileName} (${state.progressCompleted}/${state.progressTotal})..."
                        } else {
                            "Preparing manifest and checking duplicates..."
                        },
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
                        onClick = { viewModel.startSync(retryFailedOnly = false) },
                        enabled = !state.isSyncRunning && state.totalLocalCount > 0,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = CyanPrimary,
                            contentColor = NavyDeep
                        )
                    ) {
                        Icon(Icons.Rounded.CloudUpload, contentDescription = null)
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(if (state.isSyncRunning) "Syncing..." else "Upload Dataset")
                    }
                    if (state.failedCount > 0) {
                        OutlinedButton(
                            onClick = { viewModel.startSync(retryFailedOnly = true) },
                            enabled = !state.isSyncRunning,
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Icon(Icons.Rounded.Refresh, contentDescription = null)
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Retry (${state.failedCount})")
                        }
                    }
                }
            }
        }

        item {
            SectionHeader(
                title = "File Sync Status (${state.items.size})",
                subtitle = "Duplicates with matching SHA-256 are skipped automatically"
            )
        }

        if (state.items.isEmpty()) {
            item {
                VoiceCard {
                    Text(
                        text = "No local recordings yet. Record WAV clips in Recording Studio first.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = TextSecondary
                    )
                }
            }
        } else {
            items(state.items, key = { it.recording.id }) { item ->
                val badgeColor = when (item.statusLabel) {
                    "Synced" -> EmeraldSuccess
                    "Failed" -> CoralError
                    else -> AmberWarning
                }
                val isPos = item.recording.category == SampleCategory.POSITIVE.name
                VoiceCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = item.recording.fileName,
                                style = MaterialTheme.typography.titleMedium
                            )
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = "${if (isPos) "positive/" else "negative/"} • ${formatDurationMs(item.recording.durationMs)}",
                                style = MaterialTheme.typography.bodyMedium,
                                color = TextSecondary
                            )
                        }
                        StatusBadge(text = item.statusLabel, color = badgeColor)
                    }
                    item.errorMessage?.let { err ->
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = err,
                            style = MaterialTheme.typography.bodyMedium,
                            color = CoralError
                        )
                    }
                }
            }
        }
    }
}
