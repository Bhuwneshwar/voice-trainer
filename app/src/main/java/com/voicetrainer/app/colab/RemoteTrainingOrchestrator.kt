package com.voicetrainer.app.colab

import android.content.Context
import com.voicetrainer.app.data.AppPreferences
import com.voicetrainer.app.data.DatasetRepository
import com.voicetrainer.app.data.RemoteJobDao
import com.voicetrainer.app.data.RemoteJobEntity
import com.voicetrainer.app.data.TrainingRunEntity
import com.voicetrainer.app.ml.ModelRepository
import com.voicetrainer.app.storage.ZipDatasetExporter
import com.voicetrainer.app.training.TrainingRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

/**
 * Coordinates end-to-end headless Google Colab model training:
 * ZIP local dataset -> provision/reuse Colab runtime -> upload ZIP -> stream WebSocket training ->
 * download & validate ONNX + evaluation report -> import into Room -> optional runtime teardown.
 */
class RemoteTrainingOrchestrator(
    private val context: Context,
    private val preferences: AppPreferences,
    private val authManager: ColabAuthManager,
    private val publicApiClient: ColabPublicApiClient,
    private val proxyClient: ColabProxyClient,
    private val datasetRepository: DatasetRepository,
    private val trainingRepository: TrainingRepository,
    private val modelRepository: ModelRepository,
    private val remoteJobDao: RemoteJobDao
) {
    fun observeJobs(): Flow<List<RemoteJobEntity>> = remoteJobDao.observeAll()

    fun observeLatestJob(): Flow<RemoteJobEntity?> = remoteJobDao.observeLatest()

    suspend fun releaseRuntime(runtimeName: String): Result<Unit> = withContext(Dispatchers.IO) {
        val token = authManager.getValidAccessToken().getOrElse { return@withContext Result.failure(it) }
        publicApiClient.deleteRuntime(token, runtimeName)
    }

    suspend fun runJob(
        jobId: String,
        preset: TrainingPreset,
        spec: ColabRuntimeSpecKey,
        modelVersion: String,
        autoDeleteRuntime: Boolean,
        reuseExistingRuntime: Boolean = true,
        onNotificationUpdate: suspend (percent: Int, stepText: String) -> Unit = { _, _ -> }
    ): Result<RemoteJobEntity> = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val wakePhrase = preferences.wakePhrase.value
        val modelFileName = preset.defaultModelFileName(wakePhrase)
        val initialJob = RemoteJobEntity(
            id = jobId,
            preset = preset.name,
            pipelineType = preset.pipelineType,
            wakePhrase = if (preset.pipelineType == TrainingRunEntity.PIPELINE_WAKE_WORD) wakePhrase else "",
            modelFileName = modelFileName,
            modelVersion = modelVersion,
            runtimeName = "",
            runtimeSpecLabel = spec.displayLabel(),
            autoDeleteRuntime = autoDeleteRuntime,
            status = RemoteJobEntity.STATUS_QUEUED,
            progressPercent = 0,
            currentStep = "Preparing local dataset...",
            logTail = "",
            errorMessage = null,
            createdAtMs = now,
            updatedAtMs = now
        )
        remoteJobDao.upsert(initialJob)

        val logBuffer = StringBuilder()
        var lastLogFlushMs = 0L

        suspend fun appendLog(chunk: String, force: Boolean = false) {
            synchronized(logBuffer) {
                logBuffer.append(chunk)
                if (logBuffer.length > MAX_LOG_CHARS) {
                    val excess = logBuffer.length - MAX_LOG_CHARS
                    logBuffer.delete(0, excess)
                }
            }
            val t = System.currentTimeMillis()
            if (force || t - lastLogFlushMs >= 450L) {
                lastLogFlushMs = t
                val snapshot = synchronized(logBuffer) { logBuffer.toString() }
                remoteJobDao.updateLog(jobId, snapshot, t)
            }
        }

        suspend fun setStage(status: String, percent: Int, step: String, error: String? = null) {
            remoteJobDao.updateState(
                id = jobId,
                status = status,
                progressPercent = percent.coerceIn(0, 100),
                currentStep = step,
                errorMessage = error,
                updatedAtMs = System.currentTimeMillis()
            )
            onNotificationUpdate(percent.coerceIn(0, 100), step)
        }

        val stagedDir = File(context.cacheDir, "colab_job_$jobId").apply { mkdirs() }
        val localDatasetZip = File(stagedDir, "dataset.zip")
        var runtime: ColabRuntime? = null
        var createdRuntimeByUs = false
        var jupyterSession: JupyterSessionInfo? = null

        try {
            // 1. Validate OAuth token & export dataset ZIP
            val accessToken = authManager.getValidAccessToken().getOrThrow()
            datasetRepository.syncDiskWithDatabase()
            val recordings = datasetRepository.getAllOnce()
            if (recordings.isEmpty()) {
                throw IllegalStateException("No local WAV recordings found. Record clips first.")
            }
            val posCount = recordings.count { it.category == "POSITIVE" }
            val negCount = recordings.count { it.category == "NEGATIVE" }
            if (posCount < 5 || negCount < 5) {
                throw IllegalStateException(
                    "Need at least 5 Positive and 5 Negative clips (have $posCount pos, $negCount neg)."
                )
            }

            setStage(RemoteJobEntity.STATUS_PROVISIONING, 3, "Zipping $posCount pos + $negCount neg clips...")
            FileOutputStream(localDatasetZip).use { out ->
                ZipDatasetExporter.exportToStream(recordings, wakePhrase, out)
            }
            appendLog("Created dataset.zip (${localDatasetZip.length() / 1024} KB)\n", force = true)

            // 2. Reuse or provision Colab runtime
            if (reuseExistingRuntime) {
                val activeList = publicApiClient.listRuntimes(accessToken).getOrDefault(emptyList())
                runtime = activeList.firstOrNull {
                    it.connectionInfo != null && it.runtimeSpec == spec
                } ?: activeList.firstOrNull { it.connectionInfo != null }
                if (runtime != null) {
                    appendLog("Reusing active runtime: ${runtime.name} (${runtime.runtimeSpec.displayLabel()})\n", force = true)
                }
            }

            if (runtime == null) {
                setStage(
                    RemoteJobEntity.STATUS_PROVISIONING,
                    8,
                    "Provisioning Colab ${spec.displayLabel()}..."
                )
                appendLog("Requesting new Colab runtime (${spec.displayLabel()})...\n", force = true)
                runtime = publicApiClient.createRuntime(accessToken, spec).getOrThrow()
                createdRuntimeByUs = true
                appendLog("Runtime ready: ${runtime.name}\n", force = true)
            }

            remoteJobDao.updateRuntime(jobId, runtime.name, System.currentTimeMillis())
            var conn = ensureFreshConnection(runtime)

            // 3. Upload dataset.zip directly to Colab VM
            setStage(RemoteJobEntity.STATUS_UPLOADING, 14, "Uploading dataset.zip to Colab VM...")
            proxyClient.uploadFile(
                connectionInfo = conn,
                localFile = localDatasetZip,
                remotePath = TrainingScriptFactory.REMOTE_DATASET_ZIP,
                onProgress = { sent, total ->
                    val pct = 14 + if (total > 0) ((sent * 10L) / total).toInt() else 0
                    val msg = "Uploading dataset.zip (${sent / 1024}/${total / 1024} KB)..."
                    kotlinx.coroutines.runBlocking {
                        remoteJobDao.updateState(
                            jobId,
                            RemoteJobEntity.STATUS_UPLOADING,
                            pct,
                            msg,
                            null,
                            System.currentTimeMillis()
                        )
                    }
                }
            ).getOrThrow()
            appendLog("Uploaded dataset.zip to /${TrainingScriptFactory.REMOTE_DATASET_ZIP}\n", force = true)

            // 4. Open Jupyter session & stream remote training execution over WebSocket
            conn = ensureFreshConnection(runtime)
            setStage(RemoteJobEntity.STATUS_TRAINING, 25, "Starting Python training kernel...")
            jupyterSession = proxyClient.createSession(conn, "vt-$jobId").getOrThrow()
            appendLog("Jupyter kernel ready (${jupyterSession.kernelId}). Running ${preset.displayTitle}...\n", force = true)

            val pythonCode = TrainingScriptFactory.buildScript(
                preset = preset,
                wakePhrase = wakePhrase,
                modelVersion = modelVersion,
                modelFileName = modelFileName
            )

            val lineAccumulator = StringBuilder()
            val execOutcome = proxyClient.executeCodeStreaming(
                connectionInfo = conn,
                kernelId = jupyterSession.kernelId,
                code = pythonCode,
                onStreamChunk = { _, text ->
                    synchronized(lineAccumulator) {
                        lineAccumulator.append(text)
                        var nlIdx = lineAccumulator.indexOf("\n")
                        while (nlIdx >= 0) {
                            val line = lineAccumulator.substring(0, nlIdx)
                            lineAccumulator.delete(0, nlIdx + 1)
                            TrainingScriptFactory.parseProgressMarker(line)?.let { marker ->
                                // Map Python 0..100% into overall job 26..88%
                                val mapped = 26 + ((marker.percent * 62) / 100)
                                kotlinx.coroutines.runBlocking {
                                    setStage(RemoteJobEntity.STATUS_TRAINING, mapped, marker.message)
                                }
                            }
                            nlIdx = lineAccumulator.indexOf("\n")
                        }
                    }
                    kotlinx.coroutines.runBlocking { appendLog(text) }
                }
            ).getOrThrow()

            appendLog("\n", force = true)
            if (!execOutcome.success) {
                throw IllegalStateException(execOutcome.errorSummary ?: "Remote training script failed.")
            }

            // 5. Refresh connection token if needed & download artifacts
            conn = ensureFreshConnection(runtime)
            setStage(RemoteJobEntity.STATUS_DOWNLOADING, 90, "Downloading $modelFileName & report...")

            val localModelFile = File(stagedDir, modelFileName)
            proxyClient.downloadFile(
                conn,
                "${TrainingScriptFactory.REMOTE_OUTPUT_DIR}/$modelFileName",
                localModelFile
            ).getOrThrow()
            appendLog("Downloaded $modelFileName (${localModelFile.length() / 1024} KB)\n", force = true)

            val localReportFile = File(stagedDir, TrainingScriptFactory.REPORT_FILE_NAME)
            proxyClient.downloadFile(
                conn,
                "${TrainingScriptFactory.REMOTE_OUTPUT_DIR}/${TrainingScriptFactory.REPORT_FILE_NAME}",
                localReportFile
            ).getOrThrow()

            if (preset == TrainingPreset.VOICE_VERIFICATION) {
                val cfgTarget = File(
                    File(context.filesDir, "models").apply { mkdirs() },
                    "${modelVersion}_${modelFileName.removeSuffix(".onnx")}_config.json"
                )
                runCatching {
                    proxyClient.downloadFile(
                        conn,
                        "${TrainingScriptFactory.REMOTE_OUTPUT_DIR}/${TrainingScriptFactory.VERIFIER_CONFIG_FILE_NAME}",
                        cfgTarget
                    ).getOrThrow()
                    appendLog("Downloaded ${cfgTarget.name}\n", force = true)
                }
            }

            // 6. Validate ONNX locally & register model + report
            setStage(RemoteJobEntity.STATUS_DOWNLOADING, 96, "Validating ONNX with onnxruntime-android...")
            val importedModel = modelRepository.importFromLocalFile(
                localFile = localModelFile,
                displayName = modelFileName,
                pipelineType = preset.pipelineType,
                version = modelVersion,
                wakePhrase = wakePhrase,
                sourceLabel = "Colab Remote"
            ).getOrThrow()

            val reportJson = localReportFile.readText(Charsets.UTF_8)
            trainingRepository.importReportFromJson(reportJson).getOrThrow()

            appendLog("Imported & verified ${importedModel.fileName} (${importedModel.version})!\n", force = true)
            setStage(
                RemoteJobEntity.STATUS_SUCCEEDED,
                100,
                "Completed: ${importedModel.fileName} (${importedModel.version}) ready in Model Manager."
            )

            Result.success(remoteJobDao.getById(jobId) ?: initialJob)
        } catch (ce: CancellationException) {
            withContext(NonCancellable) {
                appendLog("\n[Cancelled by user]\n", force = true)
                setStage(RemoteJobEntity.STATUS_CANCELLED, 0, "Training cancelled.", "Cancelled by user")
            }
            throw ce
        } catch (t: Throwable) {
            val msg = t.message ?: "Remote Colab training failed"
            withContext(NonCancellable) {
                appendLog("\n[ERROR] $msg\n", force = true)
                setStage(RemoteJobEntity.STATUS_FAILED, 0, "Training failed", msg)
            }
            Result.failure(t)
        } finally {
            withContext(NonCancellable) {
                // Cleanup Jupyter session cleanly
                val sess = jupyterSession
                val rt = runtime
                if (sess != null && rt != null) {
                    runCatching {
                        val freshConn = ensureFreshConnection(rt)
                        proxyClient.deleteSession(freshConn, sess.sessionId)
                    }
                }
                // Release VM if created for this job and autoDeleteRuntime is enabled
                if (createdRuntimeByUs && autoDeleteRuntime && rt != null) {
                    runCatching {
                        val token = authManager.getValidAccessToken().getOrThrow()
                        publicApiClient.deleteRuntime(token, rt.name)
                        appendLog("Released temporary Colab runtime: ${rt.name}\n", force = true)
                    }
                }
                runCatching { stagedDir.deleteRecursively() }
            }
        }
    }

    private suspend fun ensureFreshConnection(runtime: ColabRuntime): ColabConnectionInfo {
        val current = runtime.connectionInfo
        if (current != null && !JupyterProtocol.isTokenExpiringSoon(current.expireTime)) {
            return current
        }
        val token = authManager.getValidAccessToken().getOrThrow()
        val refreshed = publicApiClient.getRuntime(token, runtime.name).getOrThrow()
        return refreshed.connectionInfo
            ?: throw IllegalStateException("Runtime ${runtime.name} returned no connectionInfo.")
    }

    companion object {
        private const val MAX_LOG_CHARS = 16_000
    }
}
