package com.voicetrainer.app.storage

import com.voicetrainer.app.audio.SampleCategory
import com.voicetrainer.app.data.RecordingEntity
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

data class ZipExportSummary(
    val exportedCount: Int,
    val positiveCount: Int,
    val negativeCount: Int,
    val skippedMissingCount: Int
)

/**
 * Exports positive and negative WAV datasets plus a structured manifest.json into a ZIP archive.
 */
object ZipDatasetExporter {

    fun exportToStream(
        recordings: List<RecordingEntity>,
        wakePhrase: String,
        outputStream: OutputStream
    ): ZipExportSummary {
        var exportedCount = 0
        var positiveCount = 0
        var negativeCount = 0
        var skippedMissing = 0

        val includedEntries = mutableListOf<Pair<RecordingEntity, String>>()
        val usedPaths = HashSet<String>()

        ZipOutputStream(BufferedOutputStream(outputStream, 32 * 1024)).use { zip ->
            val buf = ByteArray(16 * 1024)
            recordings.forEach { rec ->
                val file = File(rec.filePath)
                if (!file.exists() || !file.isFile) {
                    skippedMissing++
                    return@forEach
                }
                val folder = if (rec.category == SampleCategory.POSITIVE.name) {
                    SampleCategory.POSITIVE.folderName
                } else {
                    SampleCategory.NEGATIVE.folderName
                }
                var zipEntryPath = "$folder/${rec.fileName}"
                if (!usedPaths.add(zipEntryPath)) {
                    zipEntryPath = "$folder/${rec.id.take(8)}_${rec.fileName}"
                    usedPaths.add(zipEntryPath)
                }

                zip.putNextEntry(ZipEntry(zipEntryPath))
                BufferedInputStream(FileInputStream(file), 16 * 1024).use { input ->
                    while (true) {
                        val read = input.read(buf)
                        if (read <= 0) break
                        zip.write(buf, 0, read)
                    }
                }
                zip.closeEntry()

                includedEntries += rec to zipEntryPath
                exportedCount++
                if (rec.category == SampleCategory.POSITIVE.name) positiveCount++ else negativeCount++
            }

            val manifestJson = buildManifestJson(
                wakePhrase = wakePhrase,
                entries = includedEntries,
                positiveCount = positiveCount,
                negativeCount = negativeCount
            )
            zip.putNextEntry(ZipEntry("manifest.json"))
            zip.write(manifestJson.toByteArray(Charsets.UTF_8))
            zip.closeEntry()
            zip.flush()
        }

        return ZipExportSummary(
            exportedCount = exportedCount,
            positiveCount = positiveCount,
            negativeCount = negativeCount,
            skippedMissingCount = skippedMissing
        )
    }

    internal fun buildManifestJson(
        wakePhrase: String,
        entries: List<Pair<RecordingEntity, String>>,
        positiveCount: Int,
        negativeCount: Int
    ): String {
        val isoFormatter = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }
        val exportedAt = isoFormatter.format(Date())

        return buildString {
            appendLine("{")
            appendLine("  \"schema_version\": 1,")
            appendLine("  \"exported_at_utc\": \"${escapeJson(exportedAt)}\",")
            appendLine("  \"wake_phrase\": \"${escapeJson(wakePhrase)}\",")
            appendLine("  \"audio_format\": {")
            appendLine("    \"container\": \"wav\",")
            appendLine("    \"encoding\": \"pcm_s16le\",")
            appendLine("    \"sample_rate_hz\": 16000,")
            appendLine("    \"channels\": 1")
            appendLine("  },")
            appendLine("  \"counts\": {")
            appendLine("    \"total\": ${entries.size},")
            appendLine("    \"positive\": $positiveCount,")
            appendLine("    \"negative\": $negativeCount")
            appendLine("  },")
            appendLine("  \"recordings\": [")
            entries.forEachIndexed { idx, (rec, relPath) ->
                val comma = if (idx < entries.lastIndex) "," else ""
                appendLine("    {")
                appendLine("      \"id\": \"${escapeJson(rec.id)}\",")
                appendLine("      \"path\": \"${escapeJson(relPath)}\",")
                appendLine("      \"file_name\": \"${escapeJson(rec.fileName)}\",")
                appendLine("      \"category\": \"${escapeJson(rec.category)}\",")
                appendLine("      \"wake_phrase\": \"${escapeJson(rec.wakePhrase)}\",")
                appendLine("      \"environment_tag\": \"${escapeJson(rec.environmentTag)}\",")
                appendLine("      \"duration_ms\": ${rec.durationMs},")
                appendLine("      \"size_bytes\": ${rec.sizeBytes},")
                appendLine("      \"quality_status\": \"${escapeJson(rec.qualityStatus)}\",")
                appendLine("      \"is_valid_wav\": ${rec.isValidWav},")
                appendLine("      \"sha256\": \"${escapeJson(rec.sha256)}\",")
                appendLine("      \"created_at_ms\": ${rec.createdAtMs}")
                appendLine("    }$comma")
            }
            appendLine("  ]")
            append("}")
        }
    }

    private fun escapeJson(raw: String): String {
        return raw
            .replace("\\", "\\\\")
            .replace("\"", "\\\"")
            .replace("\n", "\\n")
            .replace("\r", "\\r")
            .replace("\t", "\\t")
    }
}
