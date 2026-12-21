package com.voicetrainer.app.drive

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import com.voicetrainer.app.audio.SampleCategory
import com.voicetrainer.app.data.RecordingEntity
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream

data class SafChildInfo(
    val documentId: String,
    val uri: Uri,
    val name: String,
    val mimeType: String,
    val sizeBytes: Long
)

/**
 * Syncs positive/negative WAV recordings and `dataset_manifest.json` to an Android
 * Storage Access Framework (SAF) directory tree selected by the user.
 */
class SafTreeSyncClient(private val context: Context) {
    private val resolver: ContentResolver = context.contentResolver

    fun hasPersistedReadWritePermission(treeUri: Uri): Boolean {
        return resolver.persistedUriPermissions.any { perm ->
            perm.uri == treeUri && perm.isReadPermission && perm.isWritePermission
        }
    }

    fun resolveTreeDisplayName(treeUri: Uri): String {
        val rootDocId = DocumentsContract.getTreeDocumentId(treeUri)
        val rootDocUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, rootDocId)
        val projection = arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
        return runCatching {
            resolver.query(rootDocUri, projection, null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            }
        }.getOrNull()?.takeIf { it.isNotBlank() } ?: treeUri.lastPathSegment ?: "Selected Folder"
    }

    fun readRemoteManifest(treeUri: Uri): DriveManifest {
        val rootDocId = DocumentsContract.getTreeDocumentId(treeUri)
        val rootChildren = listChildren(treeUri, rootDocId)
        val manifestDoc = rootChildren[DriveManifestCodec.MANIFEST_FILE_NAME] ?: return DriveManifest()
        val text = runCatching {
            resolver.openInputStream(manifestDoc.uri)?.bufferedReader(Charsets.UTF_8)?.use {
                it.readText()
            }
        }.getOrNull().orEmpty()
        return DriveManifestCodec.parse(text)
    }

    fun listExistingCategoryFiles(treeUri: Uri, category: SampleCategory): Map<String, SafChildInfo> {
        val rootDocId = DocumentsContract.getTreeDocumentId(treeUri)
        val rootChildren = listChildren(treeUri, rootDocId)
        val sub = rootChildren[category.folderName] ?: return emptyMap()
        if (sub.mimeType != DocumentsContract.Document.MIME_TYPE_DIR) return emptyMap()
        return listChildren(treeUri, sub.documentId)
    }

    fun ensureSubfolder(treeUri: Uri, folderName: String): SafChildInfo {
        val rootDocId = DocumentsContract.getTreeDocumentId(treeUri)
        val rootChildren = listChildren(treeUri, rootDocId)
        val existing = rootChildren[folderName]
        if (existing != null && existing.mimeType == DocumentsContract.Document.MIME_TYPE_DIR) {
            return existing
        }

        val rootDocUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, rootDocId)
        val createdUri = DocumentsContract.createDocument(
            resolver,
            rootDocUri,
            DocumentsContract.Document.MIME_TYPE_DIR,
            folderName
        ) ?: throw IllegalStateException("Cannot create '$folderName' folder in selected location")

        val docId = DocumentsContract.getDocumentId(createdUri)
        return SafChildInfo(
            documentId = docId,
            uri = createdUri,
            name = folderName,
            mimeType = DocumentsContract.Document.MIME_TYPE_DIR,
            sizeBytes = 0L
        )
    }

    fun uploadRecording(
        treeUri: Uri,
        targetFolder: SafChildInfo,
        existingChildren: Map<String, SafChildInfo>,
        recording: RecordingEntity
    ): String {
        val sourceFile = File(recording.filePath)
        require(sourceFile.exists() && sourceFile.isFile) {
            "Local WAV missing: ${recording.fileName}"
        }

        val existing = existingChildren[recording.fileName]
        val destUri = if (existing != null) {
            existing.uri
        } else {
            val parentUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, targetFolder.documentId)
            DocumentsContract.createDocument(
                resolver,
                parentUri,
                "audio/wav",
                recording.fileName
            ) ?: throw IllegalStateException("Failed to create ${recording.fileName} in SAF folder")
        }

        val outStream = resolver.openOutputStream(destUri, "wt")
            ?: resolver.openOutputStream(destUri)
            ?: throw IllegalStateException("Cannot open output stream for ${recording.fileName}")

        outStream.use { out ->
            BufferedInputStream(FileInputStream(sourceFile), 16 * 1024).use { input ->
                val buf = ByteArray(16 * 1024)
                while (true) {
                    val read = input.read(buf)
                    if (read <= 0) break
                    out.write(buf, 0, read)
                }
            }
            out.flush()
        }

        return destUri.toString()
    }

    fun writeManifest(treeUri: Uri, manifest: DriveManifest) {
        val rootDocId = DocumentsContract.getTreeDocumentId(treeUri)
        val rootChildren = listChildren(treeUri, rootDocId)
        val existing = rootChildren[DriveManifestCodec.MANIFEST_FILE_NAME]
        val targetUri = if (existing != null) {
            existing.uri
        } else {
            val rootDocUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, rootDocId)
            DocumentsContract.createDocument(
                resolver,
                rootDocUri,
                "application/json",
                DriveManifestCodec.MANIFEST_FILE_NAME
            ) ?: throw IllegalStateException("Cannot create ${DriveManifestCodec.MANIFEST_FILE_NAME}")
        }

        val json = DriveManifestCodec.serialize(manifest)
        val outStream = resolver.openOutputStream(targetUri, "wt")
            ?: resolver.openOutputStream(targetUri)
            ?: throw IllegalStateException("Cannot open output stream for manifest")
        outStream.use { out ->
            out.write(json.toByteArray(Charsets.UTF_8))
            out.flush()
        }
    }

    private fun listChildren(treeUri: Uri, parentDocId: String): Map<String, SafChildInfo> {
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocId)
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_SIZE
        )
        val result = LinkedHashMap<String, SafChildInfo>()
        resolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
            val idIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
            val nameIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
            val mimeIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
            val sizeIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_SIZE)
            while (cursor.moveToNext()) {
                val docId = if (idIdx >= 0) cursor.getString(idIdx) else continue
                val name = if (nameIdx >= 0) cursor.getString(nameIdx) else continue
                val mime = if (mimeIdx >= 0) cursor.getString(mimeIdx) else ""
                val size = if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) cursor.getLong(sizeIdx) else 0L
                val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
                result[name] = SafChildInfo(
                    documentId = docId,
                    uri = docUri,
                    name = name,
                    mimeType = mime,
                    sizeBytes = size
                )
            }
        }
        return result
    }
}
