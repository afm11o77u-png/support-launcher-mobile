package com.supportlauncher.mobile.auth

import com.supportlauncher.mobile.data.SecurePrefs
import org.json.JSONException
import org.json.JSONObject

data class OAuthQrConfig(
    val clientId: String,
    val clientSecret: String,
    val folderName: String,
    val refreshToken: String = "",
)

sealed class OAuthQrParseResult {
    data class Success(val config: OAuthQrConfig) : OAuthQrParseResult()
    data class Error(val message: String) : OAuthQrParseResult()
}

object OAuthQrConfigParser {
    const val EXPECTED_TYPE = "support-launcher-oauth"
    const val SUPPORTED_VERSION = 1

    fun parse(rawPayload: String?): OAuthQrParseResult {
        val trimmed = rawPayload?.trim().orEmpty()
        if (trimmed.isEmpty()) {
            return OAuthQrParseResult.Error("QR コードの内容が空です。")
        }

        val json = try {
            JSONObject(trimmed)
        } catch (_: JSONException) {
            return OAuthQrParseResult.Error("サポートランチャー用の QR コードではありません（JSON 形式が不正です）。")
        }

        val type = json.optNonNullString("type")
        if (type != EXPECTED_TYPE) {
            return OAuthQrParseResult.Error("サポートランチャー用の OAuth 設定 QR コードではありません。")
        }

        if (json.has("v") && !json.isNull("v") && json.optInt("v", -1) != SUPPORTED_VERSION) {
            return OAuthQrParseResult.Error("未対応の QR コードバージョンです。アプリを更新してください。")
        }

        val clientId = json.optNonNullString("clientId")
        if (clientId.isEmpty()) {
            return OAuthQrParseResult.Error("QR コードに OAuth クライアント ID が含まれていません。")
        }

        val clientSecret = json.optNonNullString("clientSecret")
        if (clientSecret.isEmpty()) {
            return OAuthQrParseResult.Error("QR コードに OAuth クライアント シークレットが含まれていません。")
        }

        val folderName = json.optNonNullString("folderName")
            .ifEmpty { SecurePrefs.DEFAULT_FOLDER }
        val refreshToken = json.optNonNullString("refreshToken")

        return OAuthQrParseResult.Success(
            OAuthQrConfig(
                clientId = clientId,
                clientSecret = clientSecret,
                folderName = folderName,
                refreshToken = refreshToken,
            )
        )
    }

    private fun JSONObject.optNonNullString(key: String): String =
        if (isNull(key)) "" else optString(key, "").trim()
}
