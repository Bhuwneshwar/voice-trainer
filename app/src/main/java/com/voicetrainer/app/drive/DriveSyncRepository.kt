package com.voicetrainer.app.drive

import android.content.Context
import android.net.Uri
import com.voicetrainer.app.audio.SampleCategory
import com.voicetrainer.app.data.AppPreferences
import com.voicetrainer.app.data.DatasetRepository
import com.voicetrainer.app.data.DriveSyncMode
import com.voicetrainer.app.data.RecordingEntity
import com.voicetrainer.app.data.UploadRecordDao
import com.voicetrainer.app.data.UploadRecordEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

data class SyncProgress(
    val completedCount: Int,
    val totalCount: Int,
    val currentFileName: String,
    val uploadedCount: Int,
    val skippedDuplicates: Int,
    val failedCount: Int
)

data class SyncOutcome(
    val uploadedCount: Int,
    val skippedDuplicates: Int,
    val failedCount: Int,
    val manifestWritten: Boolean,
    val summaryText: String
)

/**
 * Coordinates dataset uploads to either a user-selected Android SAF folder or
 * a user-authorized Google Drive REST folder with SHA-256 deduplication and manifest tracking.
 */
class DriveSyncRepository(
    private val context: Context,
    private val preferences: AppPreferences,
    private val datasetRepository: DatasetRepository,
    private val uploadRecordDao: UploadRecordDao,
    private val safClient: SafTreeSyncClient = SafTreeSyncClient(context),
    private val restClient: GoogleDriveRestClient = GoogleDriveRestClient()
) {
    fun currentTargetKey(): String? {
        return when (preferences.driveSyncMode.value) {
            DriveSyncMode.SAF_TREE -> preferences.driveFolderUri.value?.let { "saf:$it" }
            DriveSyncMode.DRIVE_REST -> preferences.driveRestFolderId.value
                .takeIf { it.isNotBlank() }
                ?.let { "rest:$it" }
        }
    }

    fun observeUploadRecords(targetKey: String): Flow<List<UploadRecordEntity>> =
        uploadRecordDao.observeByTarget(targetKey)

    fun saveSafFolderSelection(uri: Uri): String {
        val label = safClient.resolveTreeDisplayName(uri)
        preferences.setDriveFolder(uri.toString(), label)
        return label
    }

    fun verifySafAccess(uri: Uri): Boolean = safClient.hasPersistedReadWritePermission(uri)

    suspend fun syncDataset(
        retryFailedOnly: Boolean = false,
        onProgress: suspend (SyncProgress) -> Unit = {}
    ): Result<SyncOutcome> = withContext(Dispatchers.IO) {
        runCatching {
            datasetRepository.syncDiskWithDatabase()
            val localRecordings = datasetRepository.getAllOnce()
            if (localRecordings.isEmpty()) {
                throw IllegalStateException("No local recordings found to upload.")
            }

            when (preferences.driveSyncMode.value) {
                DriveSyncMode.SAF_TREE -> syncViaSaf(localRecordings, retryFailedOnly, onProgress)
                DriveSyncMode.DRIVE_REST -> syncViaRest(localRecordings, retryFailedOnly, onProgress)
            }
        }
    }

    private suspend fun syncViaSaf(
        localRecordings: List<RecordingEntity>,
        retryFailedOnly: Boolean,
        onProgress: suspend (SyncProgress) -> Unit
    ): SyncOutcome {
        val rawUri = preferences.driveFolderUri.value
            ?: throw IllegalStateException("Please select a Drive/SAF folder first.")
        val treeUri = Uri.parse(rawUri)
        if (!safClient.hasPersistedReadWritePermission(treeUri)) {
            throw IllegalStateException("Folder permission expired. Please re-select the folder.")
        }

        val targetKey = "saf:$rawUri"
        val localUploadRecords = uploadRecordDao.getByTargetOnce(targetKey)
        val remoteManifest = safClient.readRemoteManifest(treeUri)

        val posFolder = safClient.ensureSubfolder(treeUri, SampleCategory.POSITIVE.folderName)
        val negFolder = safClient.ensureSubfolder(treeUri, SampleCategory.NEGATIVE.folderName)
        val existingPos = safClient.listExistingCategoryFiles(treeUri, SampleCategory.POSITIVE)
        val existingNeg = safClient.listExistingCategoryFiles(treeUri, SampleCategory.NEGATIVE)

        val plan = DriveManifestCodec.buildSyncPlan(
            localRecordings = localRecordings,
            remoteManifest = remoteManifest,
            localUploadRecords = localUploadRecords,
            retryFailedOnly = retryFailedOnly
        )

        val mergedEntries = LinkedHashMap<String, DriveManifestEntry>(plan.existingEntries)
        markSkippedInDb(targetKey, plan.skippedDuplicates, mergedEntries)

        var uploaded = 0
        var failed = 0
        val total = plan.toUpload.size

        plan.toUpload.forEachIndexed { idx, rec ->
            onProgress(
                SyncProgress(
                    completedCount = idx,
                    totalCount = total,
                    currentFileName = rec.fileName,
                    uploadedCount = uploaded,
                    skippedDuplicates = plan.skippedDuplicates.size,
                    failedCount = failed
                )
            )

            val isPos = rec.category == SampleCategory.POSITIVE.name
            val folder = if (isPos) posFolder else negFolder
            val existingChildren = if (isPos) existingPos else existingNeg
            val prevAttempts = uploadRecordDao
                .getById(UploadRecordEntity.compositeId(targetKey, rec.id))
                ?.attemptCount ?: 0

            val uploadRes = runCatching {
                safClient.uploadRecording(treeUri, folder, existingChildren, rec)
            }

            uploadRes.onSuccess { remoteUri ->
                uploaded++
                val now = System.currentTimeMillis()
                uploadRecordDao.upsert(
                    UploadRecordEntity(
                        id = UploadRecordEntity.compositeId(targetKey, rec.id),
                        recordingId = rec.id,
                        targetKey = targetKey,
                        fileName = rec.fileName,
                        category = rec.category,
                        sha256 = rec.sha256,
                        status = UploadRecordEntity.STATUS_UPLOADED,
                        remoteFileId = remoteUri,
                        errorMessage = null,
                        attemptCount = prevAttempts + 1,
                        updatedAtMs = now
                    )
                )
                val relPath = DriveManifestCodec.relativePathFor(rec)
                mergedEntries[relPath] = DriveManifestEntry(
                    recordingId = rec.id,
                    relativePath = relPath,
                    category = rec.category,
                    fileName = rec.fileName,
                    sha256 = rec.sha256,
                    sizeBytes = rec.sizeBytes,
                    durationMs = rec.durationMs,
                    uploadedAtMs = now
                )
            }.onFailure { err ->
                failed++
                uploadRecordDao.upsert(
                    UploadRecordEntity(
                        id = UploadRecordEntity.compositeId(targetKey, rec.id),
                        recordingId = rec.id,
                        targetKey = targetKey,
                        fileName = rec.fileName,
                        category = rec.category,
                        sha256 = rec.sha256,
                        status = UploadRecordEntity.STATUS_FAILED,
                        remoteFileId = "",
                        errorMessage = err.message ?: "SAF upload failed",
                        attemptCount = prevAttempts + 1,
                        updatedAtMs = System.currentTimeMillis()
                    )
                )
            }
        }

        val updatedManifest = buildUpdatedManifest(mergedEntries.values.toList())
        val manifestWritten = runCatching {
            safClient.writeManifest(treeUri, updatedManifest)
        }.isSuccess

        onProgress(
            SyncProgress(
                completedCount = total,
                totalCount = total,
                currentFileName = "",
                uploadedCount = uploaded,
                skippedDuplicates = plan.skippedDuplicates.size,
                failedCount = failed
            )
        )

        val summary = "SAF sync finished: $uploaded uploaded, ${plan.skippedDuplicates.size} skipped, $failed failed."
        preferences.setLastDriveSyncSummary(summary)
        return SyncOutcome(
            uploadedCount = uploaded,
            skippedDuplicates = plan.skippedDuplicates.size,
            failedCount = failed,
            manifestWritten = manifestWritten,
            summaryText = summary
        )
    }

    private suspend fun syncViaRest(
        localRecordings: List<RecordingEntity>,
        retryFailedOnly: Boolean,
        onProgress: suspend (SyncProgress) -> Unit
    ): SyncOutcome {
        val folderId = preferences.driveRestFolderId.value
            .takeIf { it.isNotBlank() }
            ?: throw IllegalStateException("Please enter your Google Drive Folder ID.")
        val token = DriveTokenHolder.accessToken.value
            .takeIf { it.isNotBlank() }
            ?: throw IllegalStateException("Please enter a valid OAuth Access Token for Drive REST mode.")

        restClient.verifyFolderAccess(folderId, token)

        val targetKey = "rest:$folderId"
        val localUploadRecords = uploadRecordDao.getByTargetOnce(targetKey)
        val (existingManifestId, remoteManifest) = restClient.readManifestIfPresent(folderId, token)

        val posFolderId = restClient.ensureSubfolder(folderId, SampleCategory.POSITIVE.folderName, token)
        val negFolderId = restClient.ensureSubfolder(folderId, SampleCategory.NEGATIVE.folderName, token)
        val existingPos = restClient.listFolderFiles(posFolderId, token)
        val existingNeg = restClient.listFolderFiles(negFolderId, token)

        val remoteHashes = HashMap<String, String>()
        existingPos.values.forEach { file ->
            file.sha256Checksum?.let { hash ->
                remoteHashes["${SampleCategory.POSITIVE.folderName}/${file.name}"] = hash
            }
        }
        existingNeg.values.forEach { file ->
            file.sha256Checksum?.let { hash ->
                remoteHashes["${SampleCategory.NEGATIVE.folderName}/${file.name}"] = hash
            }
        }

        val plan = DriveManifestCodec.buildSyncPlan(
            localRecordings = localRecordings,
            remoteManifest = remoteManifest,
            localUploadRecords = localUploadRecords,
            remoteExistingHashesByPath = remoteHashes,
            retryFailedOnly = retryFailedOnly
        )

        val mergedEntries = LinkedHashMap<String, DriveManifestEntry>(plan.existingEntries)
        markSkippedInDb(targetKey, plan.skippedDuplicates, mergedEntries)

        var uploaded = 0
        var failed = 0
        val total = plan.toUpload.size

        plan.toUpload.forEachIndexed { idx, rec ->
            onProgress(
                SyncProgress(
                    completedCount = idx,
                    totalCount = total,
                    currentFileName = rec.fileName,
                    uploadedCount = uploaded,
                    skippedDuplicates = plan.skippedDuplicates.size,
                    failedCount = failed
                )
            )

            val isPos = rec.category == SampleCategory.POSITIVE.name
            val parentId = if (isPos) posFolderId else negFolderId
            val existingRemote = if (isPos) existingPos[rec.fileName] else existingNeg[rec.fileName]
            val prevAttempts = uploadRecordDao
                .getById(UploadRecordEntity.compositeId(targetKey, rec.id))
                ?.attemptCount ?: 0

            val uploadRes = runCatching {
                restClient.uploadRecording(parentId, existingRemote, rec, token)
            }

            uploadRes.onSuccess { remoteFileId ->
                uploaded++
                val now = System.currentTimeMillis()
                uploadRecordDao.upsert(
                    UploadRecordEntity(
                        id = UploadRecordEntity.compositeId(targetKey, rec.id),
                        recordingId = rec.id,
                        targetKey = targetKey,
                        fileName = rec.fileName,
                        category = rec.category,
                        sha256 = rec.sha256,
                        status = UploadRecordEntity.STATUS_UPLOADED,
                        remoteFileId = remoteFileId,
                        errorMessage = null,
                        attemptCount = prevAttempts + 1,
                        updatedAtMs = now
                    )
                )
                val relPath = DriveManifestCodec.relativePathFor(rec)
                mergedEntries[relPath] = DriveManifestEntry(
                    recordingId = rec.id,
                    relativePath = relPath,
                    category = rec.category,
                    fileName = rec.fileName,
                    sha256 = rec.sha256,
                    sizeBytes = rec.sizeBytes,
                    durationMs = rec.durationMs,
                    uploadedAtMs = now
                )
            }.onFailure { err ->
                failed++
                uploadRecordDao.upsert(
                    UploadRecordEntity(
                        id = UploadRecordEntity.compositeId(targetKey, rec.id),
                        recordingId = rec.id,
                        targetKey = targetKey,
                        fileName = rec.fileName,
                        category = rec.category,
                        sha256 = rec.sha256,
                        status = UploadRecordEntity.STATUS_FAILED,
                        remoteFileId = "",
                        errorMessage = err.message ?: "Drive REST upload failed",
                        attemptCount = prevAttempts + 1,
                        updatedAtMs = System.currentTimeMillis()
                    )
                )
            }
        }

        val updatedManifest = buildUpdatedManifest(mergedEntries.values.toList())
        val manifestWritten = runCatching {
            restClient.upsertManifest(folderId, existingManifestId, updatedManifest, token)
        }.isSuccess

        onProgress(
            SyncProgress(
                completedCount = total,
                totalCount = total,
                currentFileName = "",
                uploadedCount = uploaded,
                skippedDuplicates = plan.skippedDuplicates.size,
                failedCount = failed
            )
        )

        val summary = "Drive REST sync finished: $uploaded uploaded, ${plan.skippedDuplicates.size} skipped, $failed failed."
        preferences.setLastDriveSyncSummary(summary)
        return SyncOutcome(
            uploadedCount = uploaded,
            skippedDuplicates = plan.skippedDuplicates.size,
            failedCount = failed,
            manifestWritten = manifestWritten,
            summaryText = summary
        )
    }

    private suspend fun markSkippedInDb(
        targetKey: String,
        skipped: List<RecordingEntity>,
        mergedEntries: MutableMap<String, DriveManifestEntry>
    ) {
        for (rec in skipped) {
            val relPath = DriveManifestCodec.relativePathFor(rec)
            val existing = uploadRecordDao.getById(UploadRecordEntity.compositeId(targetKey, rec.id))
            val inManifest = mergedEntries[relPath]?.sha256.equals(rec.sha256, ignoreCase = true)
            if (inManifest && existing?.status != UploadRecordEntity.STATUS_UPLOADED) {
                uploadRecordDao.upsert(
                    UploadRecordEntity(
                        id = UploadRecordEntity.compositeId(targetKey, rec.id),
                        recordingId = rec.id,
                        targetKey = targetKey,
                        fileName = rec.fileName,
                        category = rec.category,
                        sha256 = rec.sha256,
                        status = UploadRecordEntity.STATUS_UPLOADED,
                        remoteFileId = existing?.remoteFileId.orEmpty(),
                        errorMessage = null,
                        attemptCount = existing?.attemptCount ?: 1,
                        updatedAtMs = System.currentTimeMillis()
                    )
                )
            }
        }
    }

    private fun buildUpdatedManifest(entries: List<DriveManifestEntry>): DriveManifest {
        val isoFormatter = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }
        return DriveManifest(
            schemaVersion = 1,
            updatedAtUtc = isoFormatter.format(Date()),
            wakePhrase = preferences.wakePhrase.value,
            entries = entries.sortedBy { it.relativePath }
        )
    }
}
