package com.supportlauncher.mobile.data

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.supportlauncher.mobile.auth.GoogleLoopbackOAuth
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

    fun hasCredentials(): Boolean = clientId.isNotBlank() && clientSecret.isNotBlank()

    fun isSignedIn(): Boolean = !refreshToken.isNullOrBlank() || !accessToken.isNullOrBlank()

    fun hasFullDriveScope(): Boolean {
        val scopes = grantedScopes?.split(Regex("\\s+")) ?: return false
        return scopes.any { it == GoogleLoopbackOAuth.DRIVE_SCOPE }
    }

    fun needsReauthForDriveScope(): Boolean = isSignedIn() && !hasFullDriveScope()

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
            .apply()
    }

    companion object {
        const val DEFAULT_FOLDER = "SupportLauncherSync"
        private const val KEY_CLIENT_ID = "client_id"
        private const val KEY_CLIENT_SECRET = "client_secret"
        private const val KEY_FOLDER_NAME = "folder_name"
        private const val KEY_ACCESS_TOKEN = "access_token"
        private const val KEY_REFRESH_TOKEN = "refresh_token"
        private const val KEY_TOKEN_EXPIRES_AT = "token_expires_at"
        private const val KEY_GRANTED_SCOPES = "granted_scopes"
        private const val KEY_LAST_SAVE_SYNC_STATUS = "last_save_sync_status"
        private const val KEY_LAST_LOCAL_SAVED_AT = "last_local_saved_at"
        private const val KEY_LAST_APPLIED_REMOTE_AT = "last_applied_remote_at"
        private const val KEY_BACKGROUND_PLAYBACK_ENABLED = "background_playback_enabled"
        private const val KEY_PIP_ENABLED = "pip_enabled"
    }
}
