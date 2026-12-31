package com.voicetrainer.app.ui.screens.dashboard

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
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.CloudUpload
import androidx.compose.material.icons.rounded.FolderCopy
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Hub
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.RemoveCircleOutline
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.voicetrainer.app.VoiceTrainerApp
import com.voicetrainer.app.dataset.DatasetStatsCalculator
import com.voicetrainer.app.ui.components.ActionNavRow
import com.voicetrainer.app.ui.components.MetricTile
import com.voicetrainer.app.ui.components.SectionHeader
import com.voicetrainer.app.ui.components.StatusBadge
import com.voicetrainer.app.ui.components.VoiceCard
import com.voicetrainer.app.ui.components.formatByteSize
import com.voicetrainer.app.ui.theme.AmberWarning
import com.voicetrainer.app.ui.theme.CyanPrimary
import com.voicetrainer.app.ui.theme.EmeraldSuccess
import com.voicetrainer.app.ui.theme.NavyDeep
import com.voicetrainer.app.ui.theme.PurpleAccent
import com.voicetrainer.app.ui.theme.TextSecondary
import kotlinx.coroutines.launch

@Composable
fun DashboardScreen(
    onQuickRecord: () -> Unit,
    onOpenDataset: () -> Unit,
    onOpenDrive: () -> Unit,
    onOpenTraining: () -> Unit,
    onOpenModels: () -> Unit,
    onOpenSettings: () -> Unit
) {
    val context = LocalContext.current
    val app = remember(context) { context.applicationContext as VoiceTrainerApp }
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()

    val recordings by app.datasetRepository.observeAllRecordings()
        .collectAsState(initial = emptyList())
    val trainingRuns by app.trainingRepository.observeTrainingRuns()
        .collectAsState(initial = emptyList())
    val models by app.modelRepository.observeModels()
        .collectAsState(initial = emptyList())
    val latestJob by app.remoteTrainingOrchestrator.observeLatestJob()
        .collectAsState(initial = null)
    val wakePhrase by app.preferences.wakePhrase.collectAsState()
    val stats = remember(recordings) { DatasetStatsCalculator.compute(recordings) }
    val latestRun = trainingRuns.firstOrNull()
    val activeModelsCount = remember(models) { models.count { it.isActive } }

    LaunchedEffect(Unit) {
        app.datasetRepository.syncDiskWithDatabase()
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                scope.launch { app.datasetRepository.syncDiskWithDatabase() }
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
            VoiceCard(borderColor = CyanPrimary.copy(alpha = 0.45f)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Voice Trainer",
                            style = if (LocalConfiguration.current.screenWidthDp < 340) {
                                MaterialTheme.typography.headlineMedium
                            } else {
                                MaterialTheme.typography.headlineLarge
                            }
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "Wake phrase: \"$wakePhrase\" • 16 kHz PCM Mono WAV",
                            style = MaterialTheme.typography.bodyMedium,
                            color = TextSecondary
                        )
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    val headerStatus = when {
                        latestJob?.isActive == true -> "Training ${latestJob!!.progressPercent}%" to CyanPrimary
                        latestRun != null -> "Trained ${latestRun.modelVersion}" to EmeraldSuccess
                        else -> "Not Trained" to AmberWarning
                    }
                    StatusBadge(text = headerStatus.first, color = headerStatus.second)
                }
                Spacer(modifier = Modifier.height(16.dp))
                Button(
                    onClick = onQuickRecord,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(50.dp),
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = CyanPrimary,
                        contentColor = NavyDeep
                    )
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Mic,
                        contentDescription = null
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "Quick Record",
                        style = MaterialTheme.typography.titleMedium
                    )
                }
            }
        }

        item {
            SectionHeader(
                title = "Dataset & Model Overview",
                subtitle = "Local dataset metrics and model availability"
            )
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                MetricTile(
                    label = "Total Recordings",
                    value = stats.totalCount.toString(),
                    accentColor = CyanPrimary,
                    icon = Icons.Rounded.GraphicEq,
                    modifier = Modifier.weight(1f)
                )
                MetricTile(
                    label = "Dataset Size",
                    value = formatByteSize(stats.totalBytes),
                    accentColor = PurpleAccent,
                    icon = Icons.Rounded.Storage,
                    modifier = Modifier.weight(1f)
                )
            }
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                MetricTile(
                    label = "Positive Samples",
                    value = stats.positiveCount.toString(),
                    accentColor = EmeraldSuccess,
                    icon = Icons.Rounded.CheckCircle,
                    modifier = Modifier.weight(1f)
                )
                MetricTile(
                    label = "Negative Samples",
                    value = stats.negativeCount.toString(),
                    accentColor = AmberWarning,
                    icon = Icons.Rounded.RemoveCircleOutline,
                    modifier = Modifier.weight(1f)
                )
            }
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                MetricTile(
                    label = "Training Status",
                    value = when {
                        latestJob?.isActive == true -> "${latestJob!!.progressPercent}%"
                        latestRun != null -> latestRun.modelVersion
                        else -> "Idle"
                    },
                    accentColor = when {
                        latestJob?.isActive == true -> CyanPrimary
                        latestRun != null -> EmeraldSuccess
                        else -> AmberWarning
                    },
                    icon = Icons.Rounded.Hub,
                    modifier = Modifier.weight(1f)
                )
                MetricTile(
                    label = "Trained Models",
                    value = if (activeModelsCount > 0) {
                        "${models.size} ($activeModelsCount active)"
                    } else {
                        models.size.toString()
                    },
                    accentColor = CyanPrimary,
                    icon = Icons.Rounded.Memory,
                    modifier = Modifier.weight(1f)
                )
            }
        }

        item {
            SectionHeader(
                title = "Workspace Modules",
                subtitle = "Manage datasets, Google Drive sync, Colab training, and ONNX models"
            )
        }

        item {
            ActionNavRow(
                title = "Dataset Manager",
                subtitle = "Organize Positive & Negative samples, validate WAVs, export ZIP",
                icon = Icons.Rounded.FolderCopy,
                accentColor = EmeraldSuccess,
                onClick = onOpenDataset
            )
        }

        item {
            ActionNavRow(
                title = "Google Drive Sync",
                subtitle = "Select Drive folder via Android SAF and upload datasets safely",
                icon = Icons.Rounded.CloudUpload,
                accentColor = CyanPrimary,
                onClick = onOpenDrive
            )
        }

        item {
            ActionNavRow(
                title = "Training Center",
                subtitle = "openWakeWord & personal voice verification Colab workflows",
                icon = Icons.Rounded.Hub,
                accentColor = PurpleAccent,
                onClick = onOpenTraining
            )
        }

        item {
            ActionNavRow(
                title = "Model Manager",
                subtitle = "Import, validate, activate, and export ONNX models",
                icon = Icons.Rounded.Memory,
                accentColor = CyanPrimary,
                onClick = onOpenModels
            )
        }

        item {
            ActionNavRow(
                title = "Settings",
                subtitle = "Wake phrase configuration, audio standards, and privacy info",
                icon = Icons.Rounded.Settings,
                accentColor = TextSecondary,
                onClick = onOpenSettings
            )
        }
    }
}
