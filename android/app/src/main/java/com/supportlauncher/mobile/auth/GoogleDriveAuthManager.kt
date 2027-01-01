package com.supportlauncher.mobile.auth

import android.content.Context
import android.content.Intent
import android.util.Log
import com.supportlauncher.mobile.data.SecurePrefs
import okhttp3.OkHttpClient
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

class GoogleDriveAuthManager(
    private val prefs: AuthTokenStore,
    private val playServicesAuth: PlayServicesAuthorizationClient,
    private val loopbackTokenProvider: suspend (persistRefreshedToken: Boolean) -> String,
    private val nowMsProvider: () -> Long = { System.currentTimeMillis() },
) {
    constructor(
        context: Context,
        prefs: SecurePrefs,
        httpClient: OkHttpClient,
    ) : this(
        prefs = SecurePrefsTokenStore(prefs),
        playServicesAuth = GooglePlayServicesAuth(context.applicationContext),
        loopbackTokenProvider = { persist ->
            GoogleLoopbackOAuth(prefs, httpClient).getValidAccessToken(persistRefreshedToken = persist)
        },
    )

    suspend fun getValidAccessToken(
        persistRefreshedToken: Boolean = true,
        forceRefresh: Boolean = false,
    ): String {
        val method = prefs.effectiveAuthMethod()
            ?: throw OAuthException("Google ドライブにサインインしていません。設定画面からサインインしてください。")

        if (method == SecurePrefs.AUTH_METHOD_PLAY_SERVICES) {
            return acquirePlayServicesToken(persistRefreshedToken, forceRefresh)
        }

        // Loopback (or legacy pre-migration token): try migrating silently to Play Services first.
        val silentMigration = runCatching {
            playServicesAuth.authorize(prefs.playServicesAccountEmail)
        }.getOrNull()

        if (silentMigration is PlayServicesAuthOutcome.Success) {
            Log.i(LOG_TAG, "Migrated existing loopback session to Play Services AuthorizationClient")
            if (persistRefreshedToken) {
                savePlayServicesSuccess(silentMigration)
                prefs.refreshToken = null
            }
            return silentMigration.accessToken
        }

        // Fall back to existing loopback token / refresh token.
        return loopbackTokenProvider(persistRefreshedToken)
    }

    suspend fun refreshAfterUnauthorized(
        failedToken: String,
        persistRefreshedToken: Boolean = true,
    ): String? {
        if (prefs.effectiveAuthMethod() == SecurePrefs.AUTH_METHOD_PLAY_SERVICES) {
            playServicesAuth.clearToken(failedToken)
            prefs.accessToken = null
            prefs.tokenExpiresAtMs = 0L
        }
        return runCatching {
            getValidAccessToken(
                persistRefreshedToken = persistRefreshedToken,
                forceRefresh = true,
            )
        }.getOrNull()
    }

    suspend fun startPlayServicesSignIn(): PlayServicesAuthOutcome {
        // Omit accountEmail on explicit sign-in so the account picker can be shown if needed.
        val outcome = playServicesAuth.authorize(accountEmail = null)
        if (outcome is PlayServicesAuthOutcome.Success) {
            savePlayServicesSuccess(outcome)
            prefs.refreshToken = null
        }
        return outcome
    }

    fun completePlayServicesSignIn(data: Intent?): String {
        val outcome = playServicesAuth.extractResultFromIntent(data)
        savePlayServicesSuccess(outcome)
        prefs.refreshToken = null
        return outcome.accessToken
    }

    suspend fun signOut() {
        val wasPlayServices = prefs.effectiveAuthMethod() == SecurePrefs.AUTH_METHOD_PLAY_SERVICES
        val currentToken = prefs.accessToken
        if (wasPlayServices) {
            if (!currentToken.isNullOrBlank()) {
                playServicesAuth.clearToken(currentToken)
            }
            playServicesAuth.revokeAccess()
        }
        prefs.clearTokens()
    }

    private suspend fun acquirePlayServicesToken(
        persistRefreshedToken: Boolean,
        forceRefresh: Boolean,
    ): String {
        val now = nowMsProvider()
        val cached = prefs.accessToken
        if (!forceRefresh && !cached.isNullOrBlank() && prefs.tokenExpiresAtMs > now + TOKEN_EXPIRY_BUFFER_MS) {
            return cached
        }
        if (forceRefresh && !cached.isNullOrBlank()) {
            playServicesAuth.clearToken(cached)
        }
        return when (val outcome = playServicesAuth.authorize(prefs.playServicesAccountEmail)) {
            is PlayServicesAuthOutcome.Success -> {
                if (persistRefreshedToken) {
                    savePlayServicesSuccess(outcome)
                }
                outcome.accessToken
            }
            is PlayServicesAuthOutcome.NeedsResolution -> {
                throw AuthorizationResolutionException(
                    pendingIntent = outcome.pendingIntent,
                    message = "Google の追加承認が必要です。設定画面から「Google サインイン」を押してください。",
                )
            }
            is PlayServicesAuthOutcome.Failed -> {
                throw OAuthException(
                    outcome.error.message ?: "Google Play 開発者サービスでのトークン取得に失敗しました。",
                    outcome.error,
                )
            }
        }
    }

    private fun savePlayServicesSuccess(outcome: PlayServicesAuthOutcome.Success) {
        val now = nowMsProvider()
        prefs.accessToken = outcome.accessToken
        prefs.tokenExpiresAtMs = now + PLAY_SERVICES_TOKEN_TTL_MS
        prefs.grantedScopes = GoogleLoopbackOAuth.DRIVE_FILE_SCOPE
        if (!outcome.accountEmail.isNullOrBlank()) {
            prefs.playServicesAccountEmail = outcome.accountEmail
        }
        prefs.recordAuthSuccess(SecurePrefs.AUTH_METHOD_PLAY_SERVICES, now)
    }

    companion object {
        private const val LOG_TAG = "DriveAuth"
        private const val TOKEN_EXPIRY_BUFFER_MS = 60_000L
        private const val PLAY_SERVICES_TOKEN_TTL_MS = 50 * 60_000L

        private val AUTH_TIME_FORMATTER: DateTimeFormatter =
            DateTimeFormatter.ofPattern("yyyy/MM/dd HH:mm")

        fun formatAuthMethodLabel(method: String?): String = when (method) {
            SecurePrefs.AUTH_METHOD_PLAY_SERVICES -> "標準（Google Play 開発者サービス）"
            SecurePrefs.AUTH_METHOD_LOOPBACK -> "ほかの方法（ループバック OAuth）"
            else -> "未サインイン"
        }

        fun formatLastSuccessTime(
            timestampMs: Long,
            zoneId: ZoneId = ZoneId.systemDefault(),
        ): String {
            if (timestampMs <= 0L) return "記録なし"
            return Instant.ofEpochMilli(timestampMs)
                .atZone(zoneId)
                .format(AUTH_TIME_FORMATTER)
        }

        fun formatAuthStatusText(
            effectiveMethod: String?,
            lastSuccessAtMs: Long,
            hasLoopbackCredentials: Boolean,
            zoneId: ZoneId = ZoneId.systemDefault(),
        ): String {
            if (effectiveMethod == null) {
                return if (hasLoopbackCredentials) {
                    "未サインインです。「Google サインイン」を押してください。"
                } else {
                    "未サインインです。「Google サインイン」からアカウントを選んで連携してください。"
                }
            }
            val methodLabel = formatAuthMethodLabel(effectiveMethod)
            val timeLabel = formatLastSuccessTime(lastSuccessAtMs, zoneId)
            return "サインイン済み（方式: $methodLabel）\n最後に成功した時刻: $timeLabel"
        }
    }
}

interface AuthTokenStore {
    var accessToken: String?
    var refreshToken: String?
    var tokenExpiresAtMs: Long
    var grantedScopes: String?
    var playServicesAccountEmail: String?
    fun effectiveAuthMethod(): String?
    fun recordAuthSuccess(method: String, nowMs: Long)
    fun clearTokens()
}

private class SecurePrefsTokenStore(private val prefs: SecurePrefs) : AuthTokenStore {
    override var accessToken: String?
        get() = prefs.accessToken
        set(value) { prefs.accessToken = value }
    override var refreshToken: String?
        get() = prefs.refreshToken
        set(value) { prefs.refreshToken = value }
    override var tokenExpiresAtMs: Long
        get() = prefs.tokenExpiresAtMs
        set(value) { prefs.tokenExpiresAtMs = value }
    override var grantedScopes: String?
        get() = prefs.grantedScopes
        set(value) { prefs.grantedScopes = value }
    override var playServicesAccountEmail: String?
        get() = prefs.playServicesAccountEmail
        set(value) { prefs.playServicesAccountEmail = value }
    override fun effectiveAuthMethod(): String? = prefs.effectiveAuthMethod()
    override fun recordAuthSuccess(method: String, nowMs: Long) = prefs.recordAuthSuccess(method, nowMs)
    override fun clearTokens() = prefs.clearTokens()
}
