package com.voicetrainer.app.ui.screens.training

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Cancel
import androidx.compose.material.icons.rounded.CloudDone
import androidx.compose.material.icons.rounded.DeleteForever
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.viewmodel.compose.viewModel
import com.voicetrainer.app.colab.ColabRuntimeSpecKey
import com.voicetrainer.app.colab.TrainingPreset
import com.voicetrainer.app.data.RemoteJobEntity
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
import com.voicetrainer.app.ui.theme.NavySurface
import com.voicetrainer.app.ui.theme.PurpleAccent
import com.voicetrainer.app.ui.theme.TextPrimary
import com.voicetrainer.app.ui.theme.TextSecondary
import java.util.Locale

@Composable
fun TrainingCenterScreen(
    viewModel: TrainingCenterViewModel = viewModel()
) {
    val state by viewModel.uiState.collectAsState()
    val context = LocalContext.current

    var authTab by remember(state.savedBackendUrl) {
        mutableStateOf(if (state.savedBackendUrl.isNotBlank()) 0 else 1)
    }
    var backendUrlInput by remember(state.savedBackendUrl) { mutableStateOf(state.savedBackendUrl) }
    var clientIdInput by remember(state.savedClientId) { mutableStateOf(state.savedClientId) }
    var clientSecretInput by remember { mutableStateOf("") }
    var callbackUrlInput by remember { mutableStateOf("") }
    var manualTokenInput by remember { mutableStateOf("") }
    var versionInput by remember(state.modelVersion) { mutableStateOf(state.modelVersion) }
    var showManualFallback by remember { mutableStateOf(false) }

    var wwUrlInput by remember(state.wakeWordColabUrl) { mutableStateOf(state.wakeWordColabUrl) }
    var vvUrlInput by remember(state.voiceVerifyColabUrl) { mutableStateOf(state.voiceVerifyColabUrl) }

    val clientSecretPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            viewModel.importClientSecretJson(uri) { cid, secret ->
                clientIdInput = cid
                clientSecretInput = secret
            }
        }
    }

    val reportPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            viewModel.importTrainingReport(uri)
        }
    }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) {
        viewModel.startRemoteTraining()
    }

    fun startTrainingWithPermissionCheck() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                return
            }
        }
        viewModel.startRemoteTraining()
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
                subtitle = "Headless in-app Google Colab training via Colab Public API & WebSocket"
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
                isMinimumReady -> "Minimum Ready" to AmberWarning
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
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "Wake phrase: \"${state.wakePhrase}\" • " +
                        "Positive: ${state.stats.positiveCount} (${formatDurationMs(state.stats.positiveDurationMs)}) • " +
                        "Negative: ${state.stats.negativeCount} (${formatDurationMs(state.stats.negativeDurationMs)}) • " +
                        "Valid WAVs: ${state.stats.validWavCount}/${state.stats.totalCount}",
                    style = MaterialTheme.typography.bodyMedium
                )
            }
        }

        // --- 1. Colab Public API Auth & Connection Card ---
        item {
            VoiceCard(borderColor = CyanPrimary.copy(alpha = 0.5f)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(text = "Colab API Connection", style = MaterialTheme.typography.titleMedium)
                    StatusBadge(
                        text = if (state.authSession.isSignedIn) {
                            state.subscriptionTier?.displayName ?: "Connected"
                        } else {
                            "Not Connected"
                        },
                        color = if (state.authSession.isSignedIn) EmeraldSuccess else AmberWarning
                    )
                }
                Spacer(modifier = Modifier.height(6.dp))

                if (state.authSession.isSignedIn) {
                    Text(
                        text = buildString {
                            if (state.authSession.accountEmail.isNotBlank()) {
                                append("Account: ${state.authSession.accountEmail}\n")
                            }
                            append(
                                if (state.authSession.isManualToken) {
                                    "Mode: Manual OAuth Token (encrypted via Keystore)"
                                } else {
                                    "Mode: OAuth 2.0 PKCE (auto-refresh enabled)"
                                }
                            )
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = TextSecondary
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = { viewModel.checkColabApiAccess() },
                            enabled = !state.isCheckingApi,
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = CyanPrimary,
                                contentColor = NavyDeep
                            )
                        ) {
                            Icon(Icons.Rounded.Refresh, contentDescription = null)
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(if (state.isCheckingApi) "Checking..." else "Refresh GPUs")
                        }
                        OutlinedButton(
                            onClick = { viewModel.signOutColab() },
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Text("Sign Out", color = CoralError)
                        }
                    }

                    if (state.activeRuntimes.isNotEmpty()) {
                        Spacer(modifier = Modifier.height(10.dp))
                        Text(
                            text = "Active Colab Runtimes (${state.activeRuntimes.size})",
                            style = MaterialTheme.typography.labelMedium,
                            color = CyanPrimary
                        )
                        state.activeRuntimes.forEach { rt ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = 4.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "${rt.runtimeId} • ${rt.runtimeSpec.displayLabel()}",
                                    style = MaterialTheme.typography.bodyMedium,
                                    modifier = Modifier.weight(1f)
                                )
                                TextButton(onClick = { viewModel.releaseRuntime(rt.name) }) {
                                    Icon(Icons.Rounded.DeleteForever, contentDescription = null, tint = CoralError)
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text("Release", color = CoralError)
                                }
                            }
                        }
                    }
                } else {
                    Text(
                        text = "Sign in via your Netlify OAuth Broker server (zero Client ID/Secret needed by users), import your own client_secret.json, or paste a token.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = TextSecondary
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        FilterChip(
                            selected = authTab == 0,
                            onClick = { authTab = 0 },
                            label = { Text("Server", maxLines = 1, softWrap = false) }
                        )
                        FilterChip(
                            selected = authTab == 1,
                            onClick = { authTab = 1 },
                            label = { Text("Own OAuth", maxLines = 1, softWrap = false) }
                        )
                        FilterChip(
                            selected = authTab == 2,
                            onClick = { authTab = 2 },
                            label = { Text("Paste Token", maxLines = 1, softWrap = false) }
                        )
                    }
                    Spacer(modifier = Modifier.height(8.dp))

                    when (authTab) {
                        0 -> {
                            OutlinedTextField(
                                value = backendUrlInput,
                                onValueChange = { backendUrlInput = it },
                                singleLine = true,
                                label = { Text("Netlify OAuth Broker URL (https://...)") },
                                modifier = Modifier.fillMaxWidth()
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = "Client ID and Client Secret stay safely on your Netlify server — users only sign in with Google.",
                                style = MaterialTheme.typography.labelMedium,
                                color = TextSecondary
                            )
                            Spacer(modifier = Modifier.height(10.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Button(
                                    onClick = { viewModel.signInViaBackendBroker(backendUrlInput) },
                                    enabled = !state.isAuthBusy && backendUrlInput.isNotBlank(),
                                    modifier = Modifier.weight(1f),
                                    shape = RoundedCornerShape(12.dp),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = CyanPrimary,
                                        contentColor = NavyDeep
                                    )
                                ) {
                                    Icon(Icons.Rounded.CloudDone, contentDescription = null)
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(if (state.isAuthBusy) "Waiting..." else "Sign in with Google", maxLines = 1, softWrap = false)
                                }
                                if (state.isAuthBusy) {
                                    OutlinedButton(
                                        onClick = { viewModel.cancelPendingSignIn() },
                                        shape = RoundedCornerShape(12.dp)
                                    ) {
                                        Text("Cancel", maxLines = 1, softWrap = false)
                                    }
                                }
                            }
                            if (state.hasPendingPkce || state.isAuthBusy) {
                                Spacer(modifier = Modifier.height(10.dp))
                                Text(
                                    text = "If browser stays stuck on http://127.0.0.1:.../callback?code=..., copy that URL and paste below:",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = AmberWarning
                                )
                                Spacer(modifier = Modifier.height(6.dp))
                                OutlinedTextField(
                                    value = callbackUrlInput,
                                    onValueChange = { callbackUrlInput = it },
                                    singleLine = true,
                                    label = { Text("Paste Redirect Callback URL") },
                                    modifier = Modifier.fillMaxWidth()
                                )
                                Spacer(modifier = Modifier.height(8.dp))
                                OutlinedButton(
                                    onClick = {
                                        viewModel.completeSignInFromCallbackUrl(callbackUrlInput)
                                        callbackUrlInput = ""
                                    },
                                    enabled = callbackUrlInput.isNotBlank(),
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(12.dp)
                                ) {
                                    Text("Complete Sign-In from URL", maxLines = 1, softWrap = false)
                                }
                            }
                        }

                        1 -> {
                            OutlinedButton(
                                onClick = { clientSecretPickerLauncher.launch(arrayOf("application/json", "*/*")) },
                                enabled = !state.isAuthBusy,
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Icon(Icons.Rounded.UploadFile, contentDescription = null)
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Import client_secret.json", maxLines = 1, softWrap = false)
                            }
                            Spacer(modifier = Modifier.height(8.dp))
                            OutlinedTextField(
                                value = clientIdInput,
                                onValueChange = { clientIdInput = it },
                                singleLine = true,
                                label = { Text("GCP OAuth Client ID (Desktop/Loopback)") },
                                modifier = Modifier.fillMaxWidth()
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                            OutlinedTextField(
                                value = clientSecretInput,
                                onValueChange = { clientSecretInput = it },
                                singleLine = true,
                                visualTransformation = PasswordVisualTransformation(),
                                label = { Text("Client Secret (required for Desktop clients)") },
                                modifier = Modifier.fillMaxWidth()
                            )
                            Spacer(modifier = Modifier.height(10.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Button(
                                    onClick = { viewModel.signInWithGooglePkce(clientIdInput, clientSecretInput) },
                                    enabled = !state.isAuthBusy,
                                    modifier = Modifier.weight(1f),
                                    shape = RoundedCornerShape(12.dp),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = CyanPrimary,
                                        contentColor = NavyDeep
                                    )
                                ) {
                                    Icon(Icons.Rounded.CloudDone, contentDescription = null)
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(if (state.isAuthBusy) "Waiting..." else "Sign in with Google", maxLines = 1, softWrap = false)
                                }
                                if (state.isAuthBusy) {
                                    OutlinedButton(
                                        onClick = { viewModel.cancelPendingSignIn() },
                                        shape = RoundedCornerShape(12.dp)
                                    ) {
                                        Text("Cancel", maxLines = 1, softWrap = false)
                                    }
                                }
                            }
                            if (state.hasPendingPkce || state.isAuthBusy) {
                                Spacer(modifier = Modifier.height(10.dp))
                                Text(
                                    text = "If browser stays stuck on http://127.0.0.1:.../callback?code=..., copy that URL and paste below:",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = AmberWarning
                                )
                                Spacer(modifier = Modifier.height(6.dp))
                                OutlinedTextField(
                                    value = callbackUrlInput,
                                    onValueChange = { callbackUrlInput = it },
                                    singleLine = true,
                                    label = { Text("Paste Redirect Callback URL") },
                                    modifier = Modifier.fillMaxWidth()
                                )
                                Spacer(modifier = Modifier.height(8.dp))
                                OutlinedButton(
                                    onClick = {
                                        viewModel.completeSignInFromCallbackUrl(callbackUrlInput)
                                        callbackUrlInput = ""
                                    },
                                    enabled = callbackUrlInput.isNotBlank(),
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(12.dp)
                                ) {
                                    Text("Complete Sign-In from URL", maxLines = 1, softWrap = false)
                                }
                            }
                        }

                        else -> {
                            OutlinedTextField(
                                value = manualTokenInput,
                                onValueChange = { manualTokenInput = it },
                                singleLine = true,
                                visualTransformation = PasswordVisualTransformation(),
                                label = { Text("OAuth 2.0 Access Token (colab scope)") },
                                modifier = Modifier.fillMaxWidth()
                            )
                            Spacer(modifier = Modifier.height(10.dp))
                            Button(
                                onClick = {
                                    viewModel.saveManualToken(manualTokenInput)
                                    manualTokenInput = ""
                                },
                                enabled = !state.isAuthBusy && manualTokenInput.isNotBlank(),
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(12.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = CyanPrimary,
                                    contentColor = NavyDeep
                                )
                            ) {
                                Text(if (state.isAuthBusy) "Verifying..." else "Save & Verify Token")
                            }
                        }
                    }
                }
            }
        }

        // --- 2. One-Tap Headless Training Runner Card ---
        item {
            val isJobRunning = state.latestJob?.isActive == true
            val selectableSpecs = state.runtimeSpecs.filter { it.eligible }.map { it.key }
                .ifEmpty { listOf(ColabRuntimeSpecKey.DEFAULT_CPU, ColabRuntimeSpecKey.DEFAULT_T4) }

            VoiceCard(borderColor = PurpleAccent.copy(alpha = 0.55f)) {
                StatusBadge(text = "No Colab Website Required", color = PurpleAccent)
                Spacer(modifier = Modifier.height(8.dp))
                Text(text = "Run Headless Training in App", style = MaterialTheme.typography.titleMedium)
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "Zips your local WAV dataset, uploads straight to a Colab VM, streams live logs, downloads & validates the ONNX model automatically.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = TextSecondary
                )

                Spacer(modifier = Modifier.height(10.dp))
                Text(text = "Training Pipeline Preset", style = MaterialTheme.typography.labelMedium, color = TextSecondary)
                Spacer(modifier = Modifier.height(6.dp))
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    TrainingPreset.entries.forEach { preset ->
                        FilterChip(
                            selected = state.selectedPreset == preset,
                            onClick = { viewModel.selectPreset(preset) },
                            label = {
                                Text("${preset.displayTitle} — ${preset.subtitle}")
                            },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))
                Text(text = "Hardware Spec", style = MaterialTheme.typography.labelMedium, color = TextSecondary)
                Spacer(modifier = Modifier.height(6.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    selectableSpecs.forEach { spec ->
                        FilterChip(
                            selected = state.selectedSpecKey == spec,
                            onClick = { viewModel.selectSpecKey(spec) },
                            label = { Text(spec.displayLabel()) }
                        )
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))
                OutlinedTextField(
                    value = versionInput,
                    onValueChange = {
                        versionInput = it
                        viewModel.updateModelVersion(it)
                    },
                    singleLine = true,
                    label = { Text("Output Model Version (e.g. v1.0.0)") },
                    modifier = Modifier.fillMaxWidth()
                )

                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Auto-delete temporary runtime when finished",
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.weight(1f)
                    )
                    Switch(
                        checked = state.autoDeleteRuntime,
                        onCheckedChange = { viewModel.setAutoDeleteRuntime(it) }
                    )
                }

                Spacer(modifier = Modifier.height(12.dp))
                if (isJobRunning) {
                    OutlinedButton(
                        onClick = { viewModel.cancelRemoteTraining() },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Icon(Icons.Rounded.Cancel, contentDescription = null, tint = CoralError)
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Cancel Running Training", color = CoralError)
                    }
                } else {
                    Button(
                        onClick = { startTrainingWithPermissionCheck() },
                        enabled = state.authSession.isSignedIn && isMinimumReady,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp),
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = EmeraldSuccess,
                            contentColor = NavyDeep
                        )
                    ) {
                        Icon(Icons.Rounded.Bolt, contentDescription = null)
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Start Training in App", style = MaterialTheme.typography.titleMedium)
                    }
                }
            }
        }

        // --- 3. Live Remote Training Console Card ---
        state.latestJob?.let { job ->
            item {
                LiveJobConsoleCard(job = job)
            }
        }

        // --- 4. Training Status & Evaluation Reports ---
        item {
            VoiceCard {
                Text(
                    text = "Training Status & Evaluation Reports",
                    style = MaterialTheme.typography.titleMedium
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = "Headless runs auto-import reports here, or import training_report_*.json manually.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = TextSecondary
                )
                Spacer(modifier = Modifier.height(10.dp))
                OutlinedButton(
                    onClick = { reportPickerLauncher.launch(arrayOf("application/json", "*/*")) },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Icon(Icons.Rounded.UploadFile, contentDescription = null)
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Import Training Report JSON")
                }
            }
        }

        if (state.trainingRuns.isNotEmpty()) {
            items(state.trainingRuns, key = { it.id }) { run ->
                TrainingRunCard(run)
            }
        }

        // --- 5. Collapsible Manual Colab Notebook Fallback ---
        item {
            VoiceCard(onClick = { showManualFallback = !showManualFallback }) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Manual Colab Notebooks (Fallback)",
                            style = MaterialTheme.typography.titleMedium
                        )
                        Text(
                            text = "Export .ipynb or open Colab in browser if API access is unavailable",
                            style = MaterialTheme.typography.bodyMedium,
                            color = TextSecondary
                        )
                    }
                    Icon(
                        imageVector = if (showManualFallback) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                        contentDescription = null,
                        tint = TextSecondary
                    )
                }
            }
        }

        if (showManualFallback) {
            item {
                NotebookCard(
                    badgeText = "Notebook 1 • openWakeWord",
                    badgeColor = CyanPrimary,
                    title = "Custom Wake-Word Training (hello_max.onnx)",
                    instructions = "1. Export 01_wake_word_openwakeword.ipynb to Downloads or open Colab.\n" +
                        "2. Mount Google Drive, set DATASET_DIR, and run all cells.",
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
                    instructions = "1. Separate speaker-verification pipeline (no Python pickle on Android).\n" +
                        "2. Passive acoustic verification remains vulnerable to replayed-voice attacks.",
                    urlValue = vvUrlInput,
                    onUrlChange = { vvUrlInput = it },
                    onSaveUrl = { viewModel.saveVoiceVerifyColabUrl(vvUrlInput) },
                    onOpenColab = { openUrlInBrowser(vvUrlInput) },
                    onExportNotebook = {
                        viewModel.exportNotebookToDownloads(TrainingRepository.NOTEBOOK_VOICE_VERIFY)
                    }
                )
            }
        }
    }
}

@Composable
private fun LiveJobConsoleCard(job: RemoteJobEntity) {
    val badgeColor = when (job.status) {
        RemoteJobEntity.STATUS_SUCCEEDED -> EmeraldSuccess
        RemoteJobEntity.STATUS_FAILED -> CoralError
        RemoteJobEntity.STATUS_CANCELLED -> AmberWarning
        else -> CyanPrimary
    }
    VoiceCard(borderColor = badgeColor.copy(alpha = 0.55f)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Job #${job.id} • ${job.modelFileName}",
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.weight(1f)
            )
            StatusBadge(text = job.status, color = badgeColor)
        }
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = "${job.currentStep} (${job.progressPercent}%)",
            style = MaterialTheme.typography.bodyMedium,
            color = TextPrimary
        )
        if (job.runtimeName.isNotBlank()) {
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = "Runtime: ${job.runtimeName} • ${job.runtimeSpecLabel}",
                style = MaterialTheme.typography.labelMedium,
                color = TextSecondary
            )
        }
        Spacer(modifier = Modifier.height(8.dp))
        if (job.isActive && job.progressPercent <= 0) {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = CyanPrimary)
        } else {
            LinearProgressIndicator(
                progress = { (job.progressPercent / 100f).coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth(),
                color = badgeColor
            )
        }
        job.errorMessage?.let { err ->
            Spacer(modifier = Modifier.height(6.dp))
            Text(text = err, style = MaterialTheme.typography.bodyMedium, color = CoralError)
        }
        if (job.logTail.isNotBlank()) {
            Spacer(modifier = Modifier.height(10.dp))
            Surface(
                color = NavySurface,
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier
                        .heightIn(min = 90.dp, max = 220.dp)
                        .verticalScroll(rememberScrollState())
                        .horizontalScroll(rememberScrollState())
                        .padding(10.dp)
                ) {
                    Text(
                        text = job.logTail,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 10.5.sp,
                        lineHeight = 14.sp,
                        color = TextPrimary
                    )
                }
            }
        }
    }
}

@Composable
private fun NotebookCard(
    badgeText: String,
    badgeColor: Color,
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
