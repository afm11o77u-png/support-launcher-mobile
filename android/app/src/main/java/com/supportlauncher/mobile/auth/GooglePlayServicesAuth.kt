package com.supportlauncher.mobile.auth

import android.accounts.Account
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.ClearTokenRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.auth.api.identity.RevokeAccessRequest
import com.google.android.gms.common.api.Scope
import com.google.android.gms.tasks.Task
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

class AuthorizationResolutionException(
    val pendingIntent: PendingIntent,
    message: String,
) : Exception(message)

sealed class PlayServicesAuthOutcome {
    data class Success(
        val accessToken: String,
        val accountEmail: String?,
    ) : PlayServicesAuthOutcome()

    data class NeedsResolution(
        val pendingIntent: PendingIntent,
    ) : PlayServicesAuthOutcome()

    data class Failed(
        val error: Throwable,
    ) : PlayServicesAuthOutcome()
}

interface PlayServicesAuthorizationClient {
    suspend fun authorize(accountEmail: String?): PlayServicesAuthOutcome
    suspend fun clearToken(token: String)
    suspend fun revokeAccess()
    fun extractResultFromIntent(data: Intent?): PlayServicesAuthOutcome.Success
}

class GooglePlayServicesAuth(
    context: Context,
) : PlayServicesAuthorizationClient {
    private val appContext = context.applicationContext

    override suspend fun authorize(accountEmail: String?): PlayServicesAuthOutcome = runCatching {
        val builder = AuthorizationRequest.builder()
            .setRequestedScopes(listOf(Scope(GoogleLoopbackOAuth.DRIVE_FILE_SCOPE)))
        if (!accountEmail.isNullOrBlank()) {
            builder.setAccount(Account(accountEmail, GOOGLE_ACCOUNT_TYPE))
        }
        val result = Identity.getAuthorizationClient(appContext)
            .authorize(builder.build())
            .awaitTask()

        if (result.hasResolution()) {
            val pendingIntent = result.pendingIntent
                ?: return@runCatching PlayServicesAuthOutcome.Failed(
                    OAuthException("Google サインイン画面を開けませんでした。"),
                )
            PlayServicesAuthOutcome.NeedsResolution(pendingIntent)
        } else {
            val token = result.accessToken
            if (token.isNullOrBlank()) {
                PlayServicesAuthOutcome.Failed(
                    OAuthException("Google Play 開発者サービスからアクセストークンを取得できませんでした。"),
                )
            } else {
                val email = result.toGoogleSignInAccount()?.email
                    ?: result.toGoogleSignInAccount()?.account?.name
                    ?: accountEmail
                PlayServicesAuthOutcome.Success(accessToken = token, accountEmail = email)
            }
        }
    }.getOrElse { err ->
        PlayServicesAuthOutcome.Failed(err)
    }

    override suspend fun clearToken(token: String) {
        if (token.isBlank()) return
        runCatching {
            val req = ClearTokenRequest.builder()
                .setToken(token)
                .build()
            Identity.getAuthorizationClient(appContext)
                .clearToken(req)
                .awaitTask()
        }
    }

    override suspend fun revokeAccess() {
        runCatching {
            val req = RevokeAccessRequest.builder().build()
            Identity.getAuthorizationClient(appContext)
                .revokeAccess(req)
                .awaitTask()
        }
    }

    override fun extractResultFromIntent(data: Intent?): PlayServicesAuthOutcome.Success {
        val intentData = data ?: throw OAuthException("Google サインインがキャンセルされました。")
        val result = Identity.getAuthorizationClient(appContext)
            .getAuthorizationResultFromIntent(intentData)
        val token = result.accessToken
        if (token.isNullOrBlank()) {
            throw OAuthException("アクセストークンの取得に失敗しました。")
        }
        val email = result.toGoogleSignInAccount()?.email
            ?: result.toGoogleSignInAccount()?.account?.name
        return PlayServicesAuthOutcome.Success(accessToken = token, accountEmail = email)
    }

    companion object {
        private const val GOOGLE_ACCOUNT_TYPE = "com.google"

        private suspend fun <T> Task<T>.awaitTask(): T = suspendCancellableCoroutine { cont ->
            addOnSuccessListener { result ->
                if (cont.isActive) cont.resume(result)
            }
            addOnFailureListener { e ->
                if (cont.isActive) cont.resumeWithException(e)
            }
            addOnCanceledListener {
                if (cont.isActive) cont.cancel()
            }
        }
    }
}
