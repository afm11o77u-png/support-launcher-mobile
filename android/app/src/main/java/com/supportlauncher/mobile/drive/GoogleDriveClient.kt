package com.supportlauncher.mobile.drive

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.URLEncoder
import java.util.UUID

class DriveApiException(message: String, val status: Int) : Exception(message)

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

    private suspend fun listFiles(query: String): String {
        val url = "$FILES_ENDPOINT?q=${URLEncoder.encode(query, "UTF-8")}&fields=files(id,name)&pageSize=5"
        return executeAuthorized(Request.Builder().url(url).get())
    }

    private suspend fun downloadFile(fileId: String): String {
        val url = "$FILES_ENDPOINT/${URLEncoder.encode(fileId, "UTF-8")}?alt=media"
        return executeAuthorized(Request.Builder().url(url).get())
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

    private suspend fun executeAuthorized(builder: Request.Builder): String {
        val token = tokenProvider()
        val request = builder.header("Authorization", "Bearer $token").build()
        httpClient.newCall(request).execute().use { response ->
            val text = response.body?.string().orEmpty()
            if (response.code == 401) {
                throw DriveApiException("Google のサインインが切れました。設定画面から再サインインしてください。", 401)
            }
            if (!response.isSuccessful) {
                throw DriveApiException("Google Drive API ${response.code}: ${text.take(240)}", response.code)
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
        private const val FILES_ENDPOINT = "https://www.googleapis.com/drive/v3/files"
        private const val UPLOAD_ENDPOINT = "https://www.googleapis.com/upload/drive/v3/files"
    }
}
