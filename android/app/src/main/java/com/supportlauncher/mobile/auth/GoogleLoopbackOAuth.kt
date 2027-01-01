package com.supportlauncher.mobile.auth

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.util.Base64
import android.util.Log
import androidx.browser.customtabs.CustomTabsIntent
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import com.supportlauncher.mobile.data.SecurePrefs
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.BufferedReader
import java.io.IOException
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import java.net.SocketTimeoutException
import java.net.URLDecoder
import java.net.UnknownHostException
import java.security.MessageDigest
import java.security.SecureRandom
import kotlin.coroutines.resume

class OAuthException(message: String, cause: Throwable? = null) : Exception(message, cause)

class GoogleLoopbackOAuth(
    private val prefs: SecurePrefs,
    private val httpClient: OkHttpClient,
) {
    suspend fun signInWithCustomTabs(context: Context): Unit = withContext(Dispatchers.IO) {
        val clientId = prefs.clientId
        val clientSecret = prefs.clientSecret
        if (clientId.isBlank() || clientSecret.isBlank()) {
            throw OAuthException("設定画面で OAuth クライアント ID とクライアント シークレットを保存してください。")
        }

        val codeVerifier = randomBase64Url(48)
        val codeChallenge = sha256Base64Url(codeVerifier)
        val expectedState = randomBase64Url(24)

        val serverSocket = ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"))
        serverSocket.soTimeout = LOOPBACK_WAIT_TIMEOUT_MS
        val port = serverSocket.localPort
        val redirectUri = "http://127.0.0.1:$port"

        val authUrl = Uri.parse("https://accounts.google.com/o/oauth2/v2/auth")
            .buildUpon()
            .appendQueryParameter("client_id", clientId)
            .appendQueryParameter("redirect_uri", redirectUri)
            .appendQueryParameter("response_type", "code")
            .appendQueryParameter("scope", OAUTH_SCOPES)
            .appendQueryParameter("code_challenge", codeChallenge)
            .appendQueryParameter("code_challenge_method", "S256")
            .appendQueryParameter("state", expectedState)
            .appendQueryParameter("access_type", "offline")
            .appendQueryParameter("prompt", "consent")
            .build()

        LoopbackOAuthForegroundService.start(context)
        val authCode = try {
            withContext(Dispatchers.Main) {
                val customTabs = CustomTabsIntent.Builder().setShowTitle(true).build()
                customTabs.launchUrl(context, authUrl)
            }
            waitForAuthCode(serverSocket, expectedState)
        } catch (e: Exception) {
            Log.e(LOG_TAG, "Failed while waiting for OAuth callback: ${e.javaClass.simpleName}: ${e.message}", e)
            throw e
        } finally {
            LoopbackOAuthForegroundService.stop(context)
            runCatching { serverSocket.close() }
        }

        Log.i(LOG_TAG, "Authorization code received; waiting for foreground before token exchange")
        if (context is LifecycleOwner) {
            awaitForeground(context)
        }

        exchangeCodeForTokens(
            context = context,
            clientId = clientId,
            clientSecret = clientSecret,
            code = authCode,
            codeVerifier = codeVerifier,
            redirectUri = redirectUri,
        )
    }

    suspend fun getValidAccessToken(persistRefreshedToken: Boolean = true): String = withContext(Dispatchers.IO) {
        val current = prefs.accessToken
        if (!current.isNullOrBlank() && prefs.tokenExpiresAtMs > System.currentTimeMillis() + 60_000L) {
            return@withContext current
        }
        val refresh = prefs.refreshToken
            ?: throw OAuthException("Google ドライブにサインインしていません。設定画面からサインインしてください。")
        val clientId = prefs.clientId
        val clientSecret = prefs.clientSecret
        if (clientId.isBlank() || clientSecret.isBlank()) {
            throw OAuthException("OAuth クライアント ID / シークレットが未設定です。")
        }
        refreshAccessToken(clientId, clientSecret, refresh, persistRefreshedToken)
    }

    private fun waitForAuthCode(serverSocket: ServerSocket, expectedState: String): String =
        Companion.waitForAuthCode(serverSocket, expectedState)

    private suspend fun exchangeCodeForTokens(
        context: Context,
        clientId: String,
        clientSecret: String,
        code: String,
        codeVerifier: String,
        redirectUri: String,
    ) {
        val body = FormBody.Builder()
            .add("client_id", clientId)
            .add("client_secret", clientSecret)
            .add("code", code)
            .add("code_verifier", codeVerifier)
            .add("redirect_uri", redirectUri)
            .add("grant_type", "authorization_code")
            .build()

        val responseObj = exchangeWithRetry(
            networkStateProvider = { describeNetworkState(context) },
        ) {
            executeTokenRequest(body, clearOnInvalidGrant = false, retryServerErrors = true)
        }
        val access = responseObj.optString("access_token", "")
        if (access.isBlank()) {
            throw OAuthException("アクセストークンの取得に失敗しました。")
        }
        val refresh = responseObj.optString("refresh_token", "")
        val expiresIn = responseObj.optLong("expires_in", 3600L)
        val grantedScope = responseObj.optString("scope", "").trim().ifBlank { OAUTH_SCOPES }
        prefs.accessToken = access
        if (refresh.isNotBlank()) prefs.refreshToken = refresh
        prefs.tokenExpiresAtMs = System.currentTimeMillis() + expiresIn * 1000L
        prefs.grantedScopes = grantedScope
        prefs.recordAuthSuccess(SecurePrefs.AUTH_METHOD_LOOPBACK)
    }

    private fun refreshAccessToken(
        clientId: String,
        clientSecret: String,
        refreshToken: String,
        persistRefreshedToken: Boolean = true,
    ): String {
        val body = FormBody.Builder()
            .add("client_id", clientId)
            .add("client_secret", clientSecret)
            .add("refresh_token", refreshToken)
            .add("grant_type", "refresh_token")
            .build()
        val responseObj = executeTokenRequest(body, clearOnInvalidGrant = persistRefreshedToken)
        val access = responseObj.optString("access_token", "")
        if (access.isBlank()) {
            if (persistRefreshedToken) prefs.clearTokens()
            throw OAuthException("トークンの更新に失敗しました。設定画面から再サインインしてください。")
        }
        if (persistRefreshedToken) {
            val expiresIn = responseObj.optLong("expires_in", 3600L)
            val refreshedScope = responseObj.optString("scope", "").trim()
            prefs.accessToken = access
            prefs.tokenExpiresAtMs = System.currentTimeMillis() + expiresIn * 1000L
            if (refreshedScope.isNotBlank()) {
                prefs.grantedScopes = refreshedScope
            }
            prefs.recordAuthSuccess(SecurePrefs.AUTH_METHOD_LOOPBACK)
        }
        return access
    }

    private fun executeTokenRequest(
        formBody: FormBody,
        clearOnInvalidGrant: Boolean = true,
        retryServerErrors: Boolean = false,
    ): JSONObject {
        val request = Request.Builder()
            .url("https://oauth2.googleapis.com/token")
            .post(formBody)
            .build()
        httpClient.newCall(request).execute().use { response ->
            val text = response.body?.string().orEmpty()
            val json = runCatching { JSONObject(text) }.getOrElse { JSONObject() }
            if (!response.isSuccessful) {
                val msg = json.optString("error_description").ifBlank { json.optString("error", "HTTP ${response.code}") }
                if (retryServerErrors && response.code in 500..599) {
                    throw IOException("HTTP ${response.code}: $msg")
                }
                if (clearOnInvalidGrant && json.optString("error") == "invalid_grant") {
                    prefs.clearTokens()
                }
                throw OAuthException("Google 認証エラー: $msg")
            }
            return json
        }
    }

    private fun randomBase64Url(numBytes: Int): String {
        val bytes = ByteArray(numBytes)
        SecureRandom().nextBytes(bytes)
        return Base64.encodeToString(bytes, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
    }

    private fun sha256Base64Url(value: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.US_ASCII))
        return Base64.encodeToString(digest, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
    }

    companion object {
        const val DRIVE_SCOPE = "https://www.googleapis.com/auth/drive"
        const val DRIVE_FILE_SCOPE = "https://www.googleapis.com/auth/drive.file"
        const val DRIVE_READONLY_SCOPE = "https://www.googleapis.com/auth/drive.readonly"
        const val OAUTH_SCOPES = DRIVE_FILE_SCOPE
        const val LOOPBACK_WAIT_TIMEOUT_MS = 20_000
        const val LOOPBACK_TIMEOUT_MESSAGE =
            "ブラウザーからアプリに戻れませんでした。Chrome の『常に安全な接続を使用する』をオフにするか、標準のサインインを使ってください。"
        private const val LOG_TAG = "OAuth"
        private const val CLIENT_READ_TIMEOUT_MS = 5_000
        internal const val MAX_TOKEN_EXCHANGE_ATTEMPTS = 4
        internal const val TOKEN_EXCHANGE_RETRY_DELAY_MS = 2_000L

        internal suspend fun awaitForeground(
            lifecycleOwner: LifecycleOwner,
            mainDispatcher: CoroutineDispatcher = Dispatchers.Main.immediate,
        ) {
            withContext(mainDispatcher) {
                val lifecycle = lifecycleOwner.lifecycle
                if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                    return@withContext
                }
                suspendCancellableCoroutine<Unit> { cont ->
                    val observer = object : DefaultLifecycleObserver {
                        override fun onResume(owner: LifecycleOwner) {
                            lifecycle.removeObserver(this)
                            if (cont.isActive) {
                                cont.resume(Unit)
                            }
                        }

                        override fun onDestroy(owner: LifecycleOwner) {
                            lifecycle.removeObserver(this)
                            if (cont.isActive) {
                                cont.cancel()
                            }
                        }
                    }
                    lifecycle.addObserver(observer)
                    cont.invokeOnCancellation {
                        lifecycle.removeObserver(observer)
                    }
                }
            }
        }

        internal fun describeNetworkState(context: Context): String = runCatching {
            val cm = context.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                ?: return@runCatching "connectivityManager=null"
            val activeNetwork = cm.activeNetwork
            val caps = activeNetwork?.let { cm.getNetworkCapabilities(it) }
            val hasInternet = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
            val isValidated = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
            val isNotRestricted = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_RESTRICTED) == true
            val isMetered = cm.isActiveNetworkMetered
            val bgRestrict = when (cm.restrictBackgroundStatus) {
                ConnectivityManager.RESTRICT_BACKGROUND_STATUS_DISABLED -> "DISABLED"
                ConnectivityManager.RESTRICT_BACKGROUND_STATUS_WHITELISTED -> "WHITELISTED"
                ConnectivityManager.RESTRICT_BACKGROUND_STATUS_ENABLED -> "ENABLED"
                else -> "UNKNOWN(${cm.restrictBackgroundStatus})"
            }
            val transports = buildList {
                if (caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true) add("WIFI")
                if (caps?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) == true) add("CELLULAR")
                if (caps?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true) add("VPN")
                if (caps?.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) == true) add("ETHERNET")
            }.joinToString("+").ifEmpty { "NONE" }
            "activeNetwork=${activeNetwork ?: "null"}, internet=$hasInternet, validated=$isValidated, notRestricted=$isNotRestricted, metered=$isMetered, bgRestrict=$bgRestrict, transports=$transports"
        }.getOrElse { err ->
            "networkStateError=${err.javaClass.name}:${err.message}"
        }

        internal suspend fun <T> exchangeWithRetry(
            maxAttempts: Int = MAX_TOKEN_EXCHANGE_ATTEMPTS,
            retryDelayMs: Long = TOKEN_EXCHANGE_RETRY_DELAY_MS,
            delayFn: suspend (Long) -> Unit = { delay(it) },
            networkStateProvider: () -> String = { "unavailable" },
            block: () -> T,
        ): T {
            require(maxAttempts >= 1) { "maxAttempts must be >= 1" }
            var lastError: IOException? = null
            for (attempt in 1..maxAttempts) {
                try {
                    return block()
                } catch (e: IOException) {
                    lastError = e
                    val netState = networkStateProvider()
                    Log.w(
                        LOG_TAG,
                        "Token exchange attempt $attempt/$maxAttempts failed: type=${e.javaClass.name}, message=${e.message}, $netState",
                        e,
                    )
                    if (attempt < maxAttempts) {
                        delayFn(retryDelayMs)
                    }
                } catch (e: OAuthException) {
                    val netState = networkStateProvider()
                    Log.e(
                        LOG_TAG,
                        "Token exchange failed (non-retryable): type=${e.javaClass.name}, message=${e.message}, $netState",
                        e,
                    )
                    throw e
                }
            }
            val finalError = lastError!!
            val netState = networkStateProvider()
            Log.e(
                LOG_TAG,
                "Token exchange failed after $maxAttempts attempts: type=${finalError.javaClass.name}, message=${finalError.message}, $netState",
                finalError,
            )
            throw OAuthException(formatTokenExchangeNetworkError(finalError), finalError)
        }

        internal fun formatTokenExchangeNetworkError(error: IOException): String = when (error) {
            is SocketTimeoutException ->
                "Google との通信がタイムアウトしました。通信状態を確認して、もう一度サインインをお試しください。"
            is UnknownHostException ->
                "Google に接続できませんでした（名前解決に失敗しました）。アプリが前面にある状態で通信環境を確認し、もう一度サインインをお試しください。"
            else ->
                "Google との通信に失敗しました。通信環境を確認して、もう一度サインインをお試しください。"
        }

        internal fun waitForAuthCode(
            serverSocket: ServerSocket,
            expectedState: String,
            clientReadTimeoutMs: Int = CLIENT_READ_TIMEOUT_MS,
        ): String {
            while (true) {
                val socket = try {
                    serverSocket.accept()
                } catch (_: SocketTimeoutException) {
                    throw OAuthException(LOOPBACK_TIMEOUT_MESSAGE)
                }
                try {
                    socket.use { client ->
                        client.soTimeout = clientReadTimeoutMs
                        val reader = BufferedReader(InputStreamReader(client.getInputStream(), Charsets.UTF_8))
                        val requestLine = reader.readLine().orEmpty()
                        if (requestLine.isBlank()) {
                            runCatching {
                                writeHttpResponse(client.getOutputStream(), 204, "No Content")
                                client.shutdownOutput()
                            }
                            return@use
                        }
                        while (true) {
                            val line = reader.readLine() ?: break
                            if (line.isEmpty()) break
                        }

                        val path = requestLine.split(' ').getOrNull(1).orEmpty()
                        val query = path.substringAfter('?', "")
                        val params = parseQuery(query)
                        val error = params["error"]
                        val code = params["code"]

                        if (error.isNullOrBlank() && code.isNullOrBlank()) {
                            writeHttpResponse(client.getOutputStream(), 204, "No Content")
                            runCatching { client.shutdownOutput() }
                            return@use
                        }
                        if (!error.isNullOrBlank()) {
                            writeHtmlResponse(
                                client.getOutputStream(),
                                "認証がキャンセルされました（$error）。アプリに戻ってください。",
                            )
                            runCatching { client.shutdownOutput() }
                            throw OAuthException("Google サインインがキャンセルまたは拒否されました: $error")
                        }
                        val state = params["state"]
                        if (state != expectedState || code.isNullOrBlank()) {
                            writeHtmlResponse(
                                client.getOutputStream(),
                                "認証パラメータが不正です。アプリに戻ってやり直してください。",
                            )
                            runCatching { client.shutdownOutput() }
                            throw OAuthException("認証レスポンスの検証に失敗しました。")
                        }
                        writeHtmlResponse(
                            client.getOutputStream(),
                            "連携が完了しました。左上の × で閉じてアプリに戻ってください。",
                        )
                        runCatching { client.shutdownOutput() }
                        return code
                    }
                } catch (_: SocketTimeoutException) {
                    // Ignore stalled/preconnect client connections and keep waiting.
                } catch (_: IOException) {
                    // Ignore broken client connections and keep waiting.
                }
            }
        }

        private fun writeHttpResponse(
            out: java.io.OutputStream,
            status: Int,
            reason: String,
            text: String = "",
        ) {
            val bodyBytes = text.toByteArray(Charsets.UTF_8)
            val header = buildString {
                append("HTTP/1.1 $status $reason\r\n")
                if (bodyBytes.isNotEmpty()) {
                    append("Content-Type: text/plain; charset=UTF-8\r\n")
                }
                append("Content-Length: ${bodyBytes.size}\r\n")
                append("Connection: close\r\n\r\n")
            }
            out.write(header.toByteArray(Charsets.UTF_8))
            if (bodyBytes.isNotEmpty()) {
                out.write(bodyBytes)
            }
            out.flush()
        }

        private fun writeHtmlResponse(out: java.io.OutputStream, message: String) {
            val html = """
                <!doctype html><html lang="ja"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
                <title>サポートランチャー</title>
                <style>body{font-family:sans-serif;background:#0e1412;color:#f0fdfa;display:flex;align-items:center;justify-content:center;min-height:100vh;margin:0;padding:24px;text-align:center;}
                .card{background:#16201d;border:1px solid #293b35;border-radius:14px;padding:24px;max-width:420px;line-height:1.6;}</style>
                </head><body><div class="card"><h2>サポートランチャー</h2><p>$message</p></div></body></html>
            """.trimIndent()
            val bytes = html.toByteArray(Charsets.UTF_8)
            val header = "HTTP/1.1 200 OK\r\nContent-Type: text/html; charset=UTF-8\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n"
            out.write(header.toByteArray(Charsets.UTF_8))
            out.write(bytes)
            out.flush()
        }

        private fun parseQuery(query: String): Map<String, String> {
            if (query.isBlank()) return emptyMap()
            val map = linkedMapOf<String, String>()
            for (pair in query.split('&')) {
                val idx = pair.indexOf('=')
                if (idx <= 0) continue
                val k = URLDecoder.decode(pair.substring(0, idx), Charsets.UTF_8)
                val v = URLDecoder.decode(pair.substring(idx + 1), Charsets.UTF_8)
                map[k] = v
            }
            return map
        }
    }
}
