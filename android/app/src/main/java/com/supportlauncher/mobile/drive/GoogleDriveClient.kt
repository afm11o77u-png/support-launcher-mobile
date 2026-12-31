package com.supportlauncher.mobile.drive

import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.net.URLEncoder
import java.util.UUID

class DriveApiException(
    message: String,
    val status: Int,
    val responseBody: String = "",
) : Exception(message)

class GoogleDriveClient(
    private val httpClient: OkHttpClient,
    private val tokenProvider: suspend () -> String,
) {
    private var cachedRootName: String? = null
    private var cachedRootId: String? = null
    private var cachedGuidesId: String? = null

    fun invalidateCache() {
        cachedRootName = null
        cachedRootId = null
        cachedGuidesId = null
    }

    suspend fun readRootFile(folderName: String, fileName: String): String? = withContext(Dispatchers.IO) {
        val rootId = rootFolderId(folderName)
        val fileId = findChildFileId(rootId, fileName) ?: return@withContext null
        downloadFile(fileId)
    }

    suspend fun writeRootFile(folderName: String, fileName: String, json: String): Unit = withContext(Dispatchers.IO) {
        val rootId = rootFolderId(folderName)
        val existingId = findChildFileId(rootId, fileName)
        uploadJson(rootId, fileName, json, existingId)
    }

    suspend fun readGuideIndex(folderName: String): String? = withContext(Dispatchers.IO) {
        val guidesId = guidesFolderId(folderName) ?: return@withContext null
        val fileId = findChildFileId(guidesId, "index.json") ?: return@withContext null
        downloadFile(fileId)
    }

    suspend fun readGuideFile(folderName: String, fileName: String): String? = withContext(Dispatchers.IO) {
        val guidesId = guidesFolderId(folderName) ?: return@withContext null
        val safeName = fileName.substringAfterLast('/').ifBlank { fileName }
        val fileId = findChildFileId(guidesId, safeName) ?: return@withContext null
        downloadFile(fileId)
    }

    suspend fun readSavesIndex(folderName: String): String? = withContext(Dispatchers.IO) {
        val rootId = rootFolderId(folderName)
        val savesId = findChildFolderId(rootId, "saves") ?: return@withContext null
        val fileId = findChildFileId(savesId, "index.json") ?: return@withContext null
        downloadFile(fileId)
    }

    suspend fun writeSavesIndex(folderName: String, json: String): Unit = withContext(Dispatchers.IO) {
        val rootId = rootFolderId(folderName)
        val savesId = ensureChildFolderId(rootId, "saves")
        val existingId = findChildFileId(savesId, "index.json")
        uploadJson(savesId, "index.json", json, existingId)
    }

    suspend fun downloadSaveBytes(folderName: String, consoleId: String, fileName: String): ByteArray? =
        withContext(Dispatchers.IO) {
            val rootId = rootFolderId(folderName)
            val savesId = findChildFolderId(rootId, "saves") ?: return@withContext null
            val consoleIdFolder = findChildFolderId(savesId, consoleId) ?: return@withContext null
            val fileId = findChildFileId(consoleIdFolder, fileName) ?: return@withContext null
            downloadBytes(fileId)
        }

    suspend fun uploadSaveBytes(folderName: String, consoleId: String, fileName: String, bytes: ByteArray): Unit =
        withContext(Dispatchers.IO) {
            val rootId = rootFolderId(folderName)
            val savesId = ensureChildFolderId(rootId, "saves")
            val consoleFolderId = ensureChildFolderId(savesId, consoleId)
            val existingId = findChildFileId(consoleFolderId, fileName)
            uploadBytes(consoleFolderId, fileName, "application/octet-stream", bytes, existingId)
        }

    suspend fun readReleaseFile(
        fileName: String,
        rootFolderName: String = DEFAULT_RELEASE_ROOT_FOLDER,
        subFolderName: String = DEFAULT_RELEASE_SUBFOLDER,
    ): String? = withContext(Dispatchers.IO) {
        val folderId = findReleaseFolderId(rootFolderName, subFolderName) ?: return@withContext null
        val fileId = findChildFileId(folderId, fileName) ?: return@withContext null
        downloadFile(fileId)
    }

    suspend fun downloadReleaseFileTo(
        fileName: String,
        destFile: File,
        rootFolderName: String = DEFAULT_RELEASE_ROOT_FOLDER,
        subFolderName: String = DEFAULT_RELEASE_SUBFOLDER,
        onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit = { _, _ -> },
    ): Boolean = withContext(Dispatchers.IO) {
        val folderId = findReleaseFolderId(rootFolderName, subFolderName) ?: return@withContext false
        val fileId = findChildFileId(folderId, fileName) ?: return@withContext false
        downloadFileTo(fileId, destFile, onProgress)
        true
    }

    private suspend fun findReleaseFolderId(rootFolderName: String, subFolderName: String): String? {
        val rootQuery = "name = '${escapeQuery(rootFolderName)}' and mimeType = 'application/vnd.google-apps.folder' and trashed = false and 'root' in parents"
        val releaseRootId = firstFileId(listFiles(rootQuery)) ?: return null
        if (subFolderName.isBlank()) return releaseRootId
        return findChildFolderId(releaseRootId, subFolderName)
    }

    private suspend fun rootFolderId(folderName: String): String {
        if (cachedRootName == folderName && !cachedRootId.isNullOrBlank()) {
            return cachedRootId!!
        }
        val q = "name = '${escapeQuery(folderName)}' and mimeType = 'application/vnd.google-apps.folder' and trashed = false and 'root' in parents"
        val id = firstFileId(listFiles(q))
            ?: throw DriveApiException(
                "マイドライブに「$folderName」フォルダが見つかりません。PC版で一度同期してください。",
                404,
            )
        cachedRootName = folderName
        cachedRootId = id
        cachedGuidesId = null
        return id
    }

    private suspend fun guidesFolderId(folderName: String): String? {
        val rootId = rootFolderId(folderName)
        if (!cachedGuidesId.isNullOrBlank()) return cachedGuidesId
        val q = "name = 'guides' and mimeType = 'application/vnd.google-apps.folder' and trashed = false and '${escapeQuery(rootId)}' in parents"
        val id = firstFileId(listFiles(q))
        cachedGuidesId = id
        return id
    }

    private suspend fun findChildFileId(folderId: String, fileName: String): String? {
        val q = "name = '${escapeQuery(fileName)}' and '${escapeQuery(folderId)}' in parents and trashed = false"
        return firstFileId(listFiles(q))
    }

    private suspend fun findChildFolderId(parentId: String, folderName: String): String? {
        val q = "name = '${escapeQuery(folderName)}' and mimeType = 'application/vnd.google-apps.folder' and trashed = false and '${escapeQuery(parentId)}' in parents"
        return firstFileId(listFiles(q))
    }

    private suspend fun ensureChildFolderId(parentId: String, folderName: String): String {
        findChildFolderId(parentId, folderName)?.let { return it }
        val meta = JSONObject().apply {
            put("name", folderName)
            put("mimeType", "application/vnd.google-apps.folder")
            put("parents", JSONArray().put(parentId))
        }.toString()
        val requestBody = meta.toRequestBody("application/json; charset=UTF-8".toMediaType())
        val responseText = executeAuthorized(
            Request.Builder()
                .url("$FILES_ENDPOINT?fields=id")
                .post(requestBody),
        )
        return runCatching { JSONObject(responseText).optString("id", "").trim() }
            .getOrNull()
            ?.takeIf { it.isNotEmpty() }
            ?: throw DriveApiException("Google Drive フォルダ「$folderName」の作成に失敗しました。", 500)
    }

    private suspend fun listFiles(query: String): String {
        val url = "$FILES_ENDPOINT?q=${URLEncoder.encode(query, "UTF-8")}&fields=files(id,name)&pageSize=5"
        return executeAuthorized(Request.Builder().url(url).get())
    }

    private suspend fun downloadFile(fileId: String): String {
        val url = "$FILES_ENDPOINT/${URLEncoder.encode(fileId, "UTF-8")}?alt=media"
        return executeAuthorized(Request.Builder().url(url).get())
    }

    private suspend fun downloadBytes(fileId: String): ByteArray {
        val token = tokenProvider()
        val url = "$FILES_ENDPOINT/${URLEncoder.encode(fileId, "UTF-8")}?alt=media"
        val request = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $token")
            .get()
            .build()
        httpClient.newCall(request).execute().use { response ->
            if (response.code == 401) {
                val text = response.body?.string().orEmpty()
                Log.e(SAVE_SYNC_LOG_TAG, "Drive API 401: GET ${request.url.encodedPath} body=$text")
                throw DriveApiException("Google のサインインが切れました。設定画面から再サインインしてください。", 401, text)
            }
            if (!response.isSuccessful) {
                val text = response.body?.string().orEmpty()
                Log.e(SAVE_SYNC_LOG_TAG, "Drive API ${response.code}: GET ${request.url.encodedPath} body=$text")
                throw DriveApiException("Google Drive API ${response.code}: ${text.take(240)}", response.code, text)
            }
            return response.body?.bytes() ?: ByteArray(0)
        }
    }

    suspend fun downloadFileTo(
        fileId: String,
        destFile: File,
        onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit = { _, _ -> },
    ): Unit = withContext(Dispatchers.IO) {
        val token = tokenProvider()
        val url = "$FILES_ENDPOINT/${URLEncoder.encode(fileId, "UTF-8")}?alt=media"
        val req = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $token")
            .get()
            .build()
        httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) {
                throw DriveApiException("Google Drive ダウンロードに失敗しました (${resp.code})", resp.code)
            }
            val body = resp.body ?: throw DriveApiException("レスポンスが空です", resp.code)
            val total = body.contentLength()
            destFile.parentFile?.mkdirs()
            val buffer = ByteArray(64 * 1024)
            var downloaded = 0L
            body.byteStream().use { input ->
                FileOutputStream(destFile).use { out ->
                    while (true) {
                        val read = input.read(buffer)
                        if (read <= 0) break
                        out.write(buffer, 0, read)
                        downloaded += read
                        onProgress(downloaded, total)
                    }
                }
            }
        }
    }

    private suspend fun uploadJson(folderId: String, fileName: String, json: String, existingFileId: String?) {
        val boundary = "slm_${UUID.randomUUID().toString().replace("-", "")}"
        val meta = JSONObject().apply {
            put("name", fileName)
            put("mimeType", "application/json")
            if (existingFileId == null) {
                put("parents", JSONArray().put(folderId))
            }
        }.toString()

        val bodyString = buildString {
            append("--$boundary\r\n")
            append("Content-Type: application/json; charset=UTF-8\r\n\r\n")
            append(meta)
            append("\r\n--$boundary\r\n")
            append("Content-Type: application/json; charset=UTF-8\r\n\r\n")
            append(json)
            append("\r\n--$boundary--")
        }

        val url = if (existingFileId == null) {
            "$UPLOAD_ENDPOINT?uploadType=multipart&fields=id"
        } else {
            "$UPLOAD_ENDPOINT/${URLEncoder.encode(existingFileId, "UTF-8")}?uploadType=multipart&fields=id"
        }

        val mediaType = "multipart/related; boundary=$boundary".toMediaType()
        val requestBody = bodyString.toRequestBody(mediaType)
        val builder = Request.Builder().url(url)
        if (existingFileId == null) builder.post(requestBody) else builder.patch(requestBody)
        executeAuthorized(builder)
    }

    private suspend fun uploadBytes(
        folderId: String,
        fileName: String,
        mimeType: String,
        bytes: ByteArray,
        existingFileId: String?,
    ) {
        val boundary = "slm_${UUID.randomUUID().toString().replace("-", "")}"
        val meta = JSONObject().apply {
            put("name", fileName)
            put("mimeType", mimeType)
            if (existingFileId == null) {
                put("parents", JSONArray().put(folderId))
            }
        }.toString()

        val payload = ByteArrayOutputStream().apply {
            write("--$boundary\r\n".toByteArray(Charsets.UTF_8))
            write("Content-Type: application/json; charset=UTF-8\r\n\r\n".toByteArray(Charsets.UTF_8))
            write(meta.toByteArray(Charsets.UTF_8))
            write("\r\n--$boundary\r\n".toByteArray(Charsets.UTF_8))
            write("Content-Type: $mimeType\r\n\r\n".toByteArray(Charsets.UTF_8))
            write(bytes)
            write("\r\n--$boundary--".toByteArray(Charsets.UTF_8))
        }.toByteArray()

        val url = if (existingFileId == null) {
            "$UPLOAD_ENDPOINT?uploadType=multipart&fields=id"
        } else {
            "$UPLOAD_ENDPOINT/${URLEncoder.encode(existingFileId, "UTF-8")}?uploadType=multipart&fields=id"
        }

        val mediaType = "multipart/related; boundary=$boundary".toMediaType()
        val requestBody = payload.toRequestBody(mediaType)
        val builder = Request.Builder().url(url)
        if (existingFileId == null) builder.post(requestBody) else builder.patch(requestBody)
        executeAuthorized(builder)
    }

    private suspend fun executeAuthorized(builder: Request.Builder): String {
        val token = tokenProvider()
        val request = builder.header("Authorization", "Bearer $token").build()
        httpClient.newCall(request).execute().use { response ->
            val text = response.body?.string().orEmpty()
            if (response.code == 401) {
                Log.e(SAVE_SYNC_LOG_TAG, "Drive API 401: ${request.method} ${request.url.encodedPath} body=$text")
                throw DriveApiException("Google のサインインが切れました。設定画面から再サインインしてください。", 401, text)
            }
            if (!response.isSuccessful) {
                Log.e(SAVE_SYNC_LOG_TAG, "Drive API ${response.code}: ${request.method} ${request.url.encodedPath} body=$text")
                throw DriveApiException("Google Drive API ${response.code}: ${text.take(240)}", response.code, text)
            }
            return text
        }
    }

    private fun firstFileId(json: String): String? {
        val obj = runCatching { JSONObject(json) }.getOrNull() ?: return null
        val files = obj.optJSONArray("files") ?: return null
        val first = files.optJSONObject(0) ?: return null
        return first.optString("id", "").trim().takeIf { it.isNotEmpty() }
    }

    private fun escapeQuery(value: String): String {
        return value.replace("\\", "\\\\").replace("'", "\\'")
    }

    companion object {
        private const val SAVE_SYNC_LOG_TAG = "SaveSync"
        private const val FILES_ENDPOINT = "https://www.googleapis.com/drive/v3/files"
        private const val UPLOAD_ENDPOINT = "https://www.googleapis.com/upload/drive/v3/files"
        const val DEFAULT_RELEASE_ROOT_FOLDER = "SupportLauncherMobile"
        const val DEFAULT_RELEASE_SUBFOLDER = "releases"
    }
}
