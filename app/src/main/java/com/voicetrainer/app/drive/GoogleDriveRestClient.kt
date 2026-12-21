package com.voicetrainer.app.drive

import com.voicetrainer.app.data.RecordingEntity
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.TimeUnit

data class DriveRemoteFile(
    val id: String,
    val name: String,
    val sha256Checksum: String?
)

/**
 * Minimal Google Drive v3 REST API client using OkHttp and a user-provided OAuth token.
 * Zero credentials or secrets are embedded in the application.
 */
class GoogleDriveRestClient(
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(120, TimeUnit.SECONDS)
        .build()
) {
    private val driveFilesBase = "https://www.googleapis.com/drive/v3/files"
    private val driveUploadBase = "https://www.googleapis.com/upload/drive/v3/files"
    private val folderMime = "application/vnd.google-apps.folder"

    fun verifyFolderAccess(folderId: String, accessToken: String): String {
        require(folderId.isNotBlank()) { "Drive Folder ID is required" }
        require(accessToken.isNotBlank()) { "OAuth Access Token is required" }

        val url = "$driveFilesBase/$folderId".toHttpUrl().newBuilder()
            .addQueryParameter("fields", "id,name,mimeType,trashed")
            .addQueryParameter("supportsAllDrives", "true")
            .build()

        val req = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $accessToken")
            .get()
            .build()

        client.newCall(req).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw IllegalStateException("Drive API ${resp.code}: ${extractErrorMessage(body)}")
            }
            val json = JSONObject(body)
            if (json.optString("mimeType") != folderMime) {
                throw IllegalStateException("Target ID is not a Google Drive folder")
            }
            if (json.optBoolean("trashed", false)) {
                throw IllegalStateException("Target Google Drive folder is in trash")
            }
            return json.optString("name", folderId)
        }
    }

    fun ensureSubfolder(parentId: String, folderName: String, accessToken: String): String {
        val query = "'$parentId' in parents and name = '${escapeDriveQuery(folderName)}' " +
            "and mimeType = '$folderMime' and trashed = false"
        val existing = queryFiles(query, accessToken)
        if (existing.isNotEmpty()) return existing.first().id

        val meta = JSONObject().apply {
            put("name", folderName)
            put("mimeType", folderMime)
            put("parents", JSONArray(listOf(parentId)))
        }
        val req = Request.Builder()
            .url("$driveFilesBase?supportsAllDrives=true")
            .header("Authorization", "Bearer $accessToken")
            .post(meta.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()

        client.newCall(req).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw IllegalStateException("Create folder '$folderName' failed (${resp.code}): ${extractErrorMessage(body)}")
            }
            return JSONObject(body).getString("id")
        }
    }

    fun listFolderFiles(folderId: String, accessToken: String): Map<String, DriveRemoteFile> {
        val query = "'$folderId' in parents and trashed = false and mimeType != '$folderMime'"
        return queryFiles(query, accessToken).associateBy { it.name }
    }

    fun readManifestIfPresent(parentFolderId: String, accessToken: String): Pair<String?, DriveManifest> {
        val files = listFolderFiles(parentFolderId, accessToken)
        val manifestFile = files[DriveManifestCodec.MANIFEST_FILE_NAME] ?: return null to DriveManifest()

        val url = "$driveFilesBase/${manifestFile.id}?alt=media&supportsAllDrives=true"
        val req = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $accessToken")
            .get()
            .build()

        client.newCall(req).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                return manifestFile.id to DriveManifest()
            }
            return manifestFile.id to DriveManifestCodec.parse(body)
        }
    }

    fun uploadRecording(
        parentFolderId: String,
        existingRemote: DriveRemoteFile?,
        recording: RecordingEntity,
        accessToken: String
    ): String {
        val file = File(recording.filePath)
        require(file.exists() && file.isFile) { "Local WAV missing: ${recording.fileName}" }

        return if (existingRemote != null) {
            val req = Request.Builder()
                .url("$driveUploadBase/${existingRemote.id}?uploadType=media&supportsAllDrives=true")
                .header("Authorization", "Bearer $accessToken")
                .patch(file.asRequestBody("audio/wav".toMediaType()))
                .build()
            executeFileIdResponse(req, "Update ${recording.fileName}")
        } else {
            val metadataJson = JSONObject().apply {
                put("name", recording.fileName)
                put("parents", JSONArray(listOf(parentFolderId)))
            }.toString()

            val body = MultipartBody.Builder()
                .setType("multipart/related".toMediaType())
                .addPart(metadataJson.toRequestBody("application/json; charset=utf-8".toMediaType()))
                .addPart(file.asRequestBody("audio/wav".toMediaType()))
                .build()

            val req = Request.Builder()
                .url("$driveUploadBase?uploadType=multipart&supportsAllDrives=true&fields=id")
                .header("Authorization", "Bearer $accessToken")
                .post(body)
                .build()
            executeFileIdResponse(req, "Upload ${recording.fileName}")
        }
    }

    fun upsertManifest(
        parentFolderId: String,
        existingManifestId: String?,
        manifest: DriveManifest,
        accessToken: String
    ): String {
        val json = DriveManifestCodec.serialize(manifest)
        val payloadBody = json.toRequestBody("application/json; charset=utf-8".toMediaType())

        return if (existingManifestId != null) {
            val req = Request.Builder()
                .url("$driveUploadBase/$existingManifestId?uploadType=media&supportsAllDrives=true")
                .header("Authorization", "Bearer $accessToken")
                .patch(payloadBody)
                .build()
            executeFileIdResponse(req, "Update manifest")
        } else {
            val metadataJson = JSONObject().apply {
                put("name", DriveManifestCodec.MANIFEST_FILE_NAME)
                put("parents", JSONArray(listOf(parentFolderId)))
            }.toString()

            val body = MultipartBody.Builder()
                .setType("multipart/related".toMediaType())
                .addPart(metadataJson.toRequestBody("application/json; charset=utf-8".toMediaType()))
                .addPart(payloadBody)
                .build()

            val req = Request.Builder()
                .url("$driveUploadBase?uploadType=multipart&supportsAllDrives=true&fields=id")
                .header("Authorization", "Bearer $accessToken")
                .post(body)
                .build()
            executeFileIdResponse(req, "Create manifest")
        }
    }

    private fun queryFiles(query: String, accessToken: String): List<DriveRemoteFile> {
        val url = driveFilesBase.toHttpUrl().newBuilder()
            .addQueryParameter("q", query)
            .addQueryParameter("fields", "files(id,name,sha256Checksum)")
            .addQueryParameter("pageSize", "1000")
            .addQueryParameter("supportsAllDrives", "true")
            .addQueryParameter("includeItemsFromAllDrives", "true")
            .build()

        val req = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $accessToken")
            .get()
            .build()

        client.newCall(req).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw IllegalStateException("Drive query failed (${resp.code}): ${extractErrorMessage(body)}")
            }
            val arr = JSONObject(body).optJSONArray("files") ?: return emptyList()
            val out = ArrayList<DriveRemoteFile>(arr.length())
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                out += DriveRemoteFile(
                    id = obj.getString("id"),
                    name = obj.getString("name"),
                    sha256Checksum = obj.optString("sha256Checksum").takeIf { it.isNotBlank() }
                )
            }
            return out
        }
    }

    private fun executeFileIdResponse(req: Request, label: String): String {
        client.newCall(req).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw IllegalStateException("$label failed (${resp.code}): ${extractErrorMessage(body)}")
            }
            return JSONObject(body).optString("id", "uploaded")
        }
    }

    private fun extractErrorMessage(body: String): String {
        return runCatching {
            JSONObject(body).optJSONObject("error")?.optString("message")
        }.getOrNull()?.takeIf { it.isNotBlank() } ?: body.take(180).ifBlank { "HTTP error" }
    }

    private fun escapeDriveQuery(raw: String): String =
        raw.replace("\\", "\\\\").replace("'", "\\'")
}
