package com.voicetrainer.app.drive

import com.voicetrainer.app.audio.SampleCategory
import com.voicetrainer.app.data.RecordingEntity
import com.voicetrainer.app.data.UploadRecordEntity
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

data class DriveManifestEntry(
    val recordingId: String,
    val relativePath: String,
    val category: String,
    val fileName: String,
    val sha256: String,
    val sizeBytes: Long,
    val durationMs: Long,
    val uploadedAtMs: Long
)

data class DriveManifest(
    val schemaVersion: Int = 1,
    val updatedAtUtc: String = "",
    val wakePhrase: String = "",
    val entries: List<DriveManifestEntry> = emptyList()
)

data class SyncPlan(
    val toUpload: List<RecordingEntity>,
    val skippedDuplicates: List<RecordingEntity>,
    val existingEntries: Map<String, DriveManifestEntry>
)

/**
 * Builds, parses, and deduplicates `dataset_manifest.json` for Google Drive / SAF sync.
 */
object DriveManifestCodec {
    const val MANIFEST_FILE_NAME = "dataset_manifest.json"

    fun relativePathFor(recording: RecordingEntity): String {
        val folder = if (recording.category == SampleCategory.POSITIVE.name) {
            SampleCategory.POSITIVE.folderName
        } else {
            SampleCategory.NEGATIVE.folderName
        }
        return "$folder/${recording.fileName}"
    }

    /**
     * Determines which local recordings need upload vs which are already synced
     * with an identical SHA-256 checksum.
     */
    fun buildSyncPlan(
        localRecordings: List<RecordingEntity>,
        remoteManifest: DriveManifest,
        localUploadRecords: List<UploadRecordEntity>,
        remoteExistingHashesByPath: Map<String, String> = emptyMap(),
        retryFailedOnly: Boolean = false
    ): SyncPlan {
        val manifestByPath = remoteManifest.entries.associateBy { it.relativePath }
        val manifestHashes = remoteManifest.entries.mapNotNull {
            it.sha256.takeIf(String::isNotBlank)?.let { hash -> hash to it }
        }.toMap()
        val recordByRecId = localUploadRecords.associateBy { it.recordingId }

        val toUpload = mutableListOf<RecordingEntity>()
        val skipped = mutableListOf<RecordingEntity>()

        for (rec in localRecordings) {
            val relPath = relativePathFor(rec)
            val remoteHash = remoteExistingHashesByPath[relPath]
            val manifestEntry = manifestByPath[relPath] ?: manifestHashes[rec.sha256]
            val localRecord = recordByRecId[rec.id]

            val alreadyInRemoteManifest = manifestEntry != null &&
                manifestEntry.sha256.equals(rec.sha256, ignoreCase = true)
            val alreadyOnRemoteHash = remoteHash != null &&
                remoteHash.equals(rec.sha256, ignoreCase = true)
            val markedUploadedLocally = localRecord?.status == UploadRecordEntity.STATUS_UPLOADED &&
                localRecord.sha256.equals(rec.sha256, ignoreCase = true) &&
                (remoteManifest.entries.isEmpty() || alreadyInRemoteManifest || alreadyOnRemoteHash)

            val isDuplicate = alreadyInRemoteManifest || alreadyOnRemoteHash || markedUploadedLocally

            if (retryFailedOnly) {
                if (localRecord?.status == UploadRecordEntity.STATUS_FAILED && !isDuplicate) {
                    toUpload += rec
                } else {
                    skipped += rec
                }
            } else {
                if (isDuplicate) {
                    skipped += rec
                } else {
                    toUpload += rec
                }
            }
        }

        return SyncPlan(
            toUpload = toUpload,
            skippedDuplicates = skipped,
            existingEntries = manifestByPath
        )
    }

    fun serialize(manifest: DriveManifest): String {
        val isoFormatter = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }
        val updatedAt = manifest.updatedAtUtc.ifBlank { isoFormatter.format(Date()) }
        val posCount = manifest.entries.count { it.category == SampleCategory.POSITIVE.name }
        val negCount = manifest.entries.count { it.category == SampleCategory.NEGATIVE.name }

        return buildString {
            appendLine("{")
            appendLine("  \"schema_version\": ${manifest.schemaVersion},")
            appendLine("  \"updated_at_utc\": \"${escapeJson(updatedAt)}\",")
            appendLine("  \"wake_phrase\": \"${escapeJson(manifest.wakePhrase)}\",")
            appendLine("  \"counts\": {")
            appendLine("    \"total\": ${manifest.entries.size},")
            appendLine("    \"positive\": $posCount,")
            appendLine("    \"negative\": $negCount")
            appendLine("  },")
            appendLine("  \"entries\": [")
            manifest.entries.forEachIndexed { idx, entry ->
                val comma = if (idx < manifest.entries.lastIndex) "," else ""
                appendLine("    {")
                appendLine("      \"recording_id\": \"${escapeJson(entry.recordingId)}\",")
                appendLine("      \"relative_path\": \"${escapeJson(entry.relativePath)}\",")
                appendLine("      \"category\": \"${escapeJson(entry.category)}\",")
                appendLine("      \"file_name\": \"${escapeJson(entry.fileName)}\",")
                appendLine("      \"sha256\": \"${escapeJson(entry.sha256)}\",")
                appendLine("      \"size_bytes\": ${entry.sizeBytes},")
                appendLine("      \"duration_ms\": ${entry.durationMs},")
                appendLine("      \"uploaded_at_ms\": ${entry.uploadedAtMs}")
                appendLine("    }$comma")
            }
            appendLine("  ]")
            append("}")
        }
    }

    /**
     * Parses `dataset_manifest.json` produced by [serialize] without Android org.json dependency.
     */
    fun parse(jsonText: String): DriveManifest {
        if (jsonText.isBlank()) return DriveManifest()
        val wakePhrase = extractStringField(jsonText, "wake_phrase").orEmpty()
        val updatedAt = extractStringField(jsonText, "updated_at_utc").orEmpty()
        val entriesBlockMatch = Regex("\"entries\"\\s*:\\s*\\[(.*)]", RegexOption.DOT_MATCHES_ALL)
            .find(jsonText) ?: return DriveManifest(updatedAtUtc = updatedAt, wakePhrase = wakePhrase)

        val objectMatches = Regex("\\{([^{}]*)}", RegexOption.DOT_MATCHES_ALL)
            .findAll(entriesBlockMatch.groupValues[1])

        val parsedEntries = objectMatches.mapNotNull { match ->
            val obj = match.groupValues[1]
            val recId = extractStringField(obj, "recording_id") ?: return@mapNotNull null
            val relPath = extractStringField(obj, "relative_path") ?: return@mapNotNull null
            val category = extractStringField(obj, "category") ?: return@mapNotNull null
            val fileName = extractStringField(obj, "file_name") ?: return@mapNotNull null
            val sha256 = extractStringField(obj, "sha256").orEmpty()
            val sizeBytes = extractLongField(obj, "size_bytes") ?: 0L
            val durationMs = extractLongField(obj, "duration_ms") ?: 0L
            val uploadedAtMs = extractLongField(obj, "uploaded_at_ms") ?: 0L

            DriveManifestEntry(
                recordingId = recId,
                relativePath = relPath,
                category = category,
                fileName = fileName,
                sha256 = sha256,
                sizeBytes = sizeBytes,
                durationMs = durationMs,
                uploadedAtMs = uploadedAtMs
            )
        }.toList()

        return DriveManifest(
            schemaVersion = 1,
            updatedAtUtc = updatedAt,
            wakePhrase = wakePhrase,
            entries = parsedEntries
        )
    }

    private fun extractStringField(source: String, key: String): String? {
        val regex = Regex("\"${Regex.escape(key)}\"\\s*:\\s*\"((?:\\\\.|[^\"\\\\])*)\"")
        val raw = regex.find(source)?.groupValues?.getOrNull(1) ?: return null
        return raw
            .replace("\\\"", "\"")
            .replace("\\\\", "\\")
            .replace("\\n", "\n")
            .replace("\\r", "\r")
            .replace("\\t", "\t")
    }

    private fun extractLongField(source: String, key: String): Long? {
        val regex = Regex("\"${Regex.escape(key)}\"\\s*:\\s*(-?\\d+)")
        return regex.find(source)?.groupValues?.getOrNull(1)?.toLongOrNull()
    }

    private fun escapeJson(raw: String): String {
        return raw
            .replace("\\", "\\\\")
            .replace("\"", "\\\"")
            .replace("\n", "\\n")
            .replace("\r", "\r")
            .replace("\t", "\t")
    }
}
