package com.supportlauncher.mobile.data

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.supportlauncher.mobile.sync.EmulatorSaveSyncLogic

class SecurePrefs(context: Context) {
    private val prefs: SharedPreferences

    init {
        val masterKey = MasterKey.Builder(context)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
        prefs = EncryptedSharedPreferences.create(
            context,
            "slm_secure_prefs",
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
        )
    }

    var clientId: String
        get() = prefs.getString(KEY_CLIENT_ID, "").orEmpty()
        set(value) = prefs.edit().putString(KEY_CLIENT_ID, value.trim()).apply()

    var clientSecret: String
        get() = prefs.getString(KEY_CLIENT_SECRET, "").orEmpty()
        set(value) = prefs.edit().putString(KEY_CLIENT_SECRET, value.trim()).apply()

    var folderName: String
        get() = prefs.getString(KEY_FOLDER_NAME, DEFAULT_FOLDER).orEmpty().ifBlank { DEFAULT_FOLDER }
        set(value) = prefs.edit().putString(KEY_FOLDER_NAME, value.trim().ifBlank { DEFAULT_FOLDER }).apply()

    var accessToken: String?
        get() = prefs.getString(KEY_ACCESS_TOKEN, null)
        set(value) = prefs.edit().putString(KEY_ACCESS_TOKEN, value).apply()

    var refreshToken: String?
        get() = prefs.getString(KEY_REFRESH_TOKEN, null)
        set(value) = prefs.edit().putString(KEY_REFRESH_TOKEN, value).apply()

    var tokenExpiresAtMs: Long
        get() = prefs.getLong(KEY_TOKEN_EXPIRES_AT, 0L)
        set(value) = prefs.edit().putLong(KEY_TOKEN_EXPIRES_AT, value).apply()

    var grantedScopes: String?
        get() = prefs.getString(KEY_GRANTED_SCOPES, null)
        set(value) = prefs.edit().putString(KEY_GRANTED_SCOPES, value).apply()

    var authMethod: String?
        get() = prefs.getString(KEY_AUTH_METHOD, null)
        set(value) = prefs.edit().putString(KEY_AUTH_METHOD, value).apply()

    var lastAuthSuccessAtMs: Long
        get() = prefs.getLong(KEY_LAST_AUTH_SUCCESS_AT_MS, 0L)
        set(value) = prefs.edit().putLong(KEY_LAST_AUTH_SUCCESS_AT_MS, value).apply()

    var playServicesAccountEmail: String?
        get() = prefs.getString(KEY_PLAY_SERVICES_ACCOUNT_EMAIL, null)
        set(value) = prefs.edit().putString(KEY_PLAY_SERVICES_ACCOUNT_EMAIL, value).apply()

    var lastSaveSyncStatus: String?
        get() = prefs.getString(KEY_LAST_SAVE_SYNC_STATUS, null)
        set(value) = prefs.edit().putString(KEY_LAST_SAVE_SYNC_STATUS, value).apply()

    var lastLocalSavedAt: String?
        get() = prefs.getString(KEY_LAST_LOCAL_SAVED_AT, null)
        set(value) = prefs.edit().putString(KEY_LAST_LOCAL_SAVED_AT, value).apply()

    var lastAppliedRemoteAt: String?
        get() = prefs.getString(KEY_LAST_APPLIED_REMOTE_AT, null)
        set(value) = prefs.edit().putString(KEY_LAST_APPLIED_REMOTE_AT, value).apply()

    var backgroundPlaybackEnabled: Boolean
        get() = prefs.getBoolean(KEY_BACKGROUND_PLAYBACK_ENABLED, true)
        set(value) = prefs.edit().putBoolean(KEY_BACKGROUND_PLAYBACK_ENABLED, value).apply()

    var pipEnabled: Boolean
        get() = prefs.getBoolean(KEY_PIP_ENABLED, true)
        set(value) = prefs.edit().putBoolean(KEY_PIP_ENABLED, value).apply()

    var nasHostPrimary: String
        get() = prefs.getString(KEY_NAS_HOST_PRIMARY, DEFAULT_NAS_HOST_PRIMARY)
            .orEmpty().ifBlank { DEFAULT_NAS_HOST_PRIMARY }
        set(value) = prefs.edit()
            .putString(KEY_NAS_HOST_PRIMARY, value.trim().ifBlank { DEFAULT_NAS_HOST_PRIMARY })
            .apply()

    var nasHostSecondary: String
        get() = prefs.getString(KEY_NAS_HOST_SECONDARY, DEFAULT_NAS_HOST_SECONDARY)
            .orEmpty().ifBlank { DEFAULT_NAS_HOST_SECONDARY }
        set(value) = prefs.edit()
            .putString(KEY_NAS_HOST_SECONDARY, value.trim().ifBlank { DEFAULT_NAS_HOST_SECONDARY })
            .apply()

    var nasShareName: String
        get() = prefs.getString(KEY_NAS_SHARE_NAME, DEFAULT_NAS_SHARE_NAME)
            .orEmpty().ifBlank { DEFAULT_NAS_SHARE_NAME }
        set(value) = prefs.edit()
            .putString(KEY_NAS_SHARE_NAME, value.trim().ifBlank { DEFAULT_NAS_SHARE_NAME })
            .apply()

    var nasFolderPath: String
        get() {
            val raw = prefs.getString(KEY_NAS_FOLDER_PATH, DEFAULT_NAS_FOLDER_PATH)
                .orEmpty().trim()
            if (raw.isEmpty() || raw == LEGACY_DEFAULT_NAS_FOLDER_PATH) {
                if (raw == LEGACY_DEFAULT_NAS_FOLDER_PATH) {
                    prefs.edit().putString(KEY_NAS_FOLDER_PATH, DEFAULT_NAS_FOLDER_PATH).apply()
                }
                return DEFAULT_NAS_FOLDER_PATH
            }
            return raw
        }
        set(value) = prefs.edit()
            .putString(KEY_NAS_FOLDER_PATH, value.trim().ifBlank { DEFAULT_NAS_FOLDER_PATH })
            .apply()

    var nasUsername: String
        get() = prefs.getString(KEY_NAS_USERNAME, "").orEmpty()
        set(value) = prefs.edit().putString(KEY_NAS_USERNAME, value.trim()).apply()

    var nasPassword: String
        get() = prefs.getString(KEY_NAS_PASSWORD, "").orEmpty()
        set(value) = prefs.edit().putString(KEY_NAS_PASSWORD, value).apply()

    var nasLastConnectedHost: String
        get() = prefs.getString(KEY_NAS_LAST_CONNECTED_HOST, "").orEmpty()
        set(value) = prefs.edit().putString(KEY_NAS_LAST_CONNECTED_HOST, value.trim()).apply()

    var nasConnectionStatus: String
        get() = prefs.getString(KEY_NAS_CONNECTION_STATUS, "").orEmpty()
        set(value) = prefs.edit().putString(KEY_NAS_CONNECTION_STATUS, value).apply()

    fun hasCredentials(): Boolean = clientId.isNotBlank() && clientSecret.isNotBlank()

    fun isSignedIn(): Boolean =
        authMethod == AUTH_METHOD_PLAY_SERVICES ||
            !refreshToken.isNullOrBlank() ||
            !accessToken.isNullOrBlank()

    fun effectiveAuthMethod(): String? = when {
        authMethod == AUTH_METHOD_PLAY_SERVICES -> AUTH_METHOD_PLAY_SERVICES
        authMethod == AUTH_METHOD_LOOPBACK -> AUTH_METHOD_LOOPBACK
        !refreshToken.isNullOrBlank() || !accessToken.isNullOrBlank() -> AUTH_METHOD_LOOPBACK
        else -> null
    }

    fun recordAuthSuccess(method: String, nowMs: Long = System.currentTimeMillis()) {
        authMethod = method
        lastAuthSuccessAtMs = nowMs
    }

    fun recordSaveSyncSuccess(detail: String? = null, nowMs: Long = System.currentTimeMillis()) {
        lastSaveSyncStatus = EmulatorSaveSyncLogic.formatSaveSyncSuccess(nowMs, detail)
    }

    fun recordSaveSyncFailure(reason: String) {
        lastSaveSyncStatus = reason.replace('\r', ' ').replace('\n', ' ').trim()
    }

    fun clearTokens() {
        prefs.edit()
            .remove(KEY_ACCESS_TOKEN)
            .remove(KEY_REFRESH_TOKEN)
            .remove(KEY_TOKEN_EXPIRES_AT)
            .remove(KEY_GRANTED_SCOPES)
            .remove(KEY_AUTH_METHOD)
            .remove(KEY_PLAY_SERVICES_ACCOUNT_EMAIL)
            .remove(KEY_LAST_AUTH_SUCCESS_AT_MS)
            .apply()
    }

    companion object {
        const val DEFAULT_FOLDER = "SupportLauncherSync"
        const val AUTH_METHOD_PLAY_SERVICES = "play_services"
        const val AUTH_METHOD_LOOPBACK = "loopback"
        const val DEFAULT_NAS_HOST_PRIMARY = "192.168.1.3"
        const val DEFAULT_NAS_HOST_SECONDARY = "100.96.151.51"
        const val DEFAULT_NAS_SHARE_NAME = "Public"
        const val DEFAULT_NAS_FOLDER_PATH = "整理済みROM"
        private const val LEGACY_DEFAULT_NAS_FOLDER_PATH = "ROM(PS)"
        private const val KEY_CLIENT_ID = "client_id"
        private const val KEY_CLIENT_SECRET = "client_secret"
        private const val KEY_FOLDER_NAME = "folder_name"
        private const val KEY_ACCESS_TOKEN = "access_token"
        private const val KEY_REFRESH_TOKEN = "refresh_token"
        private const val KEY_TOKEN_EXPIRES_AT = "token_expires_at"
        private const val KEY_GRANTED_SCOPES = "granted_scopes"
        private const val KEY_AUTH_METHOD = "auth_method"
        private const val KEY_LAST_AUTH_SUCCESS_AT_MS = "last_auth_success_at_ms"
        private const val KEY_PLAY_SERVICES_ACCOUNT_EMAIL = "play_services_account_email"
        private const val KEY_LAST_SAVE_SYNC_STATUS = "last_save_sync_status"
        private const val KEY_LAST_LOCAL_SAVED_AT = "last_local_saved_at"
        private const val KEY_LAST_APPLIED_REMOTE_AT = "last_applied_remote_at"
        private const val KEY_BACKGROUND_PLAYBACK_ENABLED = "background_playback_enabled"
        private const val KEY_PIP_ENABLED = "pip_enabled"
        private const val KEY_NAS_HOST_PRIMARY = "nas_host_primary"
        private const val KEY_NAS_HOST_SECONDARY = "nas_host_secondary"
        private const val KEY_NAS_SHARE_NAME = "nas_share_name"
        private const val KEY_NAS_FOLDER_PATH = "nas_folder_path"
        private const val KEY_NAS_USERNAME = "nas_username"
        private const val KEY_NAS_PASSWORD = "nas_password"
        private const val KEY_NAS_LAST_CONNECTED_HOST = "nas_last_connected_host"
        private const val KEY_NAS_CONNECTION_STATUS = "nas_connection_status"
    }
}
