package com.voicetrainer.app.ui.screens.settings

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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.voicetrainer.app.BuildConfig
import com.voicetrainer.app.VoiceTrainerApp
import com.voicetrainer.app.diagnostics.CrashAndLogcatManager
import com.voicetrainer.app.ui.components.SectionHeader
import com.voicetrainer.app.ui.components.VoiceCard
import com.voicetrainer.app.ui.theme.CyanPrimary
import com.voicetrainer.app.ui.theme.EmeraldSuccess
import com.voicetrainer.app.ui.theme.NavyDeep
import com.voicetrainer.app.ui.theme.NavySurface
import com.voicetrainer.app.ui.theme.TextPrimary
import com.voicetrainer.app.ui.theme.TextSecondary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun SettingsScreen() {
    val context = LocalContext.current
    val app = remember(context) { context.applicationContext as VoiceTrainerApp }
    val savedPhrase by app.preferences.wakePhrase.collectAsState()
    var phraseInput by remember(savedPhrase) { mutableStateOf(savedPhrase) }
    var phraseStatus by remember { mutableStateOf<String?>(null) }

    val scope = rememberCoroutineScope()
    var logPreview by remember { mutableStateOf("Loading process logcat...") }
    var exportStatus by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        logPreview = withContext(Dispatchers.IO) {
            CrashAndLogcatManager.readLatestCrash(context)
                ?: CrashAndLogcatManager.captureLogcat(200)
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            SectionHeader(
                title = "Settings",
                subtitle = "Wake phrase, audio format, diagnostics, and security notes"
            )
        }
        item {
            VoiceCard(borderColor = CyanPrimary.copy(alpha = 0.4f)) {
                Text(
                    text = "Target Wake Phrase",
                    style = MaterialTheme.typography.titleMedium
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "Used to label Positive wake-phrase recordings (default: \"Hello Max\").",
                    style = MaterialTheme.typography.bodyMedium,
                    color = TextSecondary
                )
                Spacer(modifier = Modifier.height(10.dp))
                OutlinedTextField(
                    value = phraseInput,
                    onValueChange = { phraseInput = it },
                    singleLine = true,
                    label = { Text("Wake phrase") },
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = {
                            app.preferences.resetWakePhrase()
                            phraseStatus = "Reset to \"Hello Max\"."
                        },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Text("Reset Default")
                    }
                    Button(
                        onClick = {
                            app.preferences.setWakePhrase(phraseInput)
                            phraseStatus = "Wake phrase saved: \"${app.preferences.wakePhrase.value}\""
                        },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = CyanPrimary,
                            contentColor = NavyDeep
                        )
                    ) {
                        Text("Save Phrase")
                    }
                }
                phraseStatus?.let { msg ->
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(text = msg, style = MaterialTheme.typography.bodyMedium, color = EmeraldSuccess)
                }
            }
        }
        item {
            VoiceCard {
                Text(
                    text = "Recording Format Target",
                    style = MaterialTheme.typography.titleMedium
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "WAV • PCM 16-bit • Mono • 16,000 Hz",
                    style = MaterialTheme.typography.bodyMedium,
                    color = TextSecondary
                )
            }
        }
        item {
            VoiceCard(borderColor = CyanPrimary.copy(alpha = 0.4f)) {
                Text(
                    text = "Diagnostics & Logcat",
                    style = MaterialTheme.typography.titleMedium
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "Uncaught crashes and process logcat can be viewed or exported to Downloads.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = TextSecondary
                )
                Spacer(modifier = Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = {
                            scope.launch {
                                logPreview = withContext(Dispatchers.IO) {
                                    CrashAndLogcatManager.captureLogcat(250)
                                }
                                exportStatus = "Logcat refreshed."
                            }
                        },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Text("Refresh Logcat")
                    }
                    Button(
                        onClick = {
                            scope.launch {
                                val content = withContext(Dispatchers.IO) {
                                    CrashAndLogcatManager.captureLogcat(350)
                                }
                                val path = withContext(Dispatchers.IO) {
                                    CrashAndLogcatManager.exportToDownloads(
                                        context,
                                        "VoiceTrainer_logcat",
                                        content
                                    )
                                }
                                exportStatus = if (path != null) {
                                    "Saved to $path"
                                } else {
                                    "Failed to export logcat to Downloads"
                                }
                            }
                        },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = CyanPrimary,
                            contentColor = NavyDeep
                        )
                    ) {
                        Text("Export Logcat")
                    }
                }
                if (exportStatus != null) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = exportStatus.orEmpty(),
                        style = MaterialTheme.typography.bodyMedium,
                        color = CyanPrimary
                    )
                }
                Spacer(modifier = Modifier.height(10.dp))
                Surface(
                    color = NavySurface,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier
                            .heightIn(min = 120.dp, max = 260.dp)
                            .verticalScroll(rememberScrollState())
                            .horizontalScroll(rememberScrollState())
                            .padding(10.dp)
                    ) {
                        Text(
                            text = logPreview,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp,
                            lineHeight = 15.sp,
                            color = TextPrimary
                        )
                    }
                }
            }
        }
        item {
            VoiceCard {
                Text(
                    text = "ML Security & Limitations",
                    style = MaterialTheme.typography.titleMedium
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "Wake-word detection does not authenticate speaker identity. Even with a " +
                        "separate voice-verification model, acoustic replay attacks remain a known risk.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = TextSecondary
                )
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = "Version ${BuildConfig.VERSION_NAME}",
                    style = MaterialTheme.typography.labelMedium,
                    color = TextSecondary
                )
            }
        }
    }
}
