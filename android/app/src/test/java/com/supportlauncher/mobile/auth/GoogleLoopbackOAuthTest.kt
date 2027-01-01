package com.supportlauncher.mobile.auth

import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.UnknownHostException
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit

class GoogleLoopbackOAuthTest {
    @Test
    fun waitForAuthCode_ignoresPreconnectAndNonAuthRequestsAndReturnsCode() {
        ServerSocket(0, 16, InetAddress.getByName("127.0.0.1")).use { serverSocket ->
            serverSocket.soTimeout = 10_000
            val port = serverSocket.localPort
            val future = CompletableFuture.supplyAsync {
                GoogleLoopbackOAuth.waitForAuthCode(
                    serverSocket = serverSocket,
                    expectedState = "state-123",
                    clientReadTimeoutMs = 300,
                )
            }

            // 1. Chrome-style empty preconnect that closes immediately
            Socket("127.0.0.1", port).use { }

            // 2. Chrome-style preconnect that holds socket open until client read timeout
            Socket("127.0.0.1", port).use { stalled ->
                stalled.soTimeout = 2_000
                stalled.getInputStream().read()
            }

            // 3. /favicon.ico request
            val faviconResponse = sendRawHttpRequest(
                port,
                "GET /favicon.ico HTTP/1.1\r\nHost: 127.0.0.1:$port\r\nUser-Agent: Test\r\n\r\n",
            )
            assertTrue(
                "Expected 204 or 404 for favicon, got: $faviconResponse",
                faviconResponse.startsWith("HTTP/1.1 204") || faviconResponse.startsWith("HTTP/1.1 404"),
            )

            // 4. Request without code or error
            val rootResponse = sendRawHttpRequest(
                port,
                "GET /?foo=bar HTTP/1.1\r\nHost: 127.0.0.1:$port\r\n\r\n",
            )
            assertTrue(
                "Expected 204 or 404 for non-auth request, got: $rootResponse",
                rootResponse.startsWith("HTTP/1.1 204") || rootResponse.startsWith("HTTP/1.1 404"),
            )

            // 5. Real OAuth redirect callback
            val callbackResponse = sendRawHttpRequest(
                port,
                "GET /?state=state-123&code=auth-code-xyz HTTP/1.1\r\nHost: 127.0.0.1:$port\r\nAccept: text/html\r\n\r\n",
            )
            assertTrue(callbackResponse.startsWith("HTTP/1.1 200 OK"))
            assertTrue(callbackResponse.contains("連携が完了しました。左上の × で閉じてアプリに戻ってください。"))

            val code = future.get(5, TimeUnit.SECONDS)
            assertEquals("auth-code-xyz", code)
        }
    }

    @Test
    fun waitForAuthCode_throwsOAuthExceptionOnErrorParam() {
        ServerSocket(0, 16, InetAddress.getByName("127.0.0.1")).use { serverSocket ->
            serverSocket.soTimeout = 5_000
            val port = serverSocket.localPort
            val future = CompletableFuture.supplyAsync {
                GoogleLoopbackOAuth.waitForAuthCode(
                    serverSocket = serverSocket,
                    expectedState = "state-123",
                    clientReadTimeoutMs = 500,
                )
            }

            val response = sendRawHttpRequest(
                port,
                "GET /?error=access_denied HTTP/1.1\r\nHost: 127.0.0.1:$port\r\n\r\n",
            )
            assertTrue(response.startsWith("HTTP/1.1 200 OK"))
            assertTrue(response.contains("access_denied"))

            try {
                future.get(5, TimeUnit.SECONDS)
                fail("Expected OAuthException")
            } catch (e: ExecutionException) {
                assertTrue(e.cause is OAuthException)
                assertTrue(e.cause?.message?.contains("access_denied") == true)
            }
        }
    }

    @Test
    fun waitForAuthCode_throwsOAuthExceptionOnStateMismatch() {
        ServerSocket(0, 16, InetAddress.getByName("127.0.0.1")).use { serverSocket ->
            serverSocket.soTimeout = 5_000
            val port = serverSocket.localPort
            val future = CompletableFuture.supplyAsync {
                GoogleLoopbackOAuth.waitForAuthCode(
                    serverSocket = serverSocket,
                    expectedState = "expected-state",
                    clientReadTimeoutMs = 500,
                )
            }

            val response = sendRawHttpRequest(
                port,
                "GET /?state=wrong-state&code=auth-code-xyz HTTP/1.1\r\nHost: 127.0.0.1:$port\r\n\r\n",
            )
            assertTrue(response.startsWith("HTTP/1.1 200 OK"))

            try {
                future.get(5, TimeUnit.SECONDS)
                fail("Expected OAuthException")
            } catch (e: ExecutionException) {
                assertTrue(e.cause is OAuthException)
            }
        }
    }

    @Test
    fun oauthScopes_includeDriveFileScope() {
        val scopes = GoogleLoopbackOAuth.OAUTH_SCOPES.split(" ")
        assertTrue(scopes.contains("https://www.googleapis.com/auth/drive.file"))
    }

    @Test
    fun waitForAuthCode_throwsHelpfulMessageOn20SecondTimeout() {
        assertEquals(20_000, GoogleLoopbackOAuth.LOOPBACK_WAIT_TIMEOUT_MS)
        ServerSocket(0, 16, InetAddress.getByName("127.0.0.1")).use { serverSocket ->
            serverSocket.soTimeout = 50
            try {
                GoogleLoopbackOAuth.waitForAuthCode(
                    serverSocket = serverSocket,
                    expectedState = "state-123",
                    clientReadTimeoutMs = 50,
                )
                fail("Expected OAuthException")
            } catch (e: OAuthException) {
                assertEquals(GoogleLoopbackOAuth.LOOPBACK_TIMEOUT_MESSAGE, e.message)
                assertTrue(e.message?.contains("常に安全な接続を使用する") == true)
            }
        }
    }

    @Test
    fun exchangeWithRetry_retriesIOExceptionAndSucceeds() = runBlocking {
        var attempts = 0
        val delays = mutableListOf<Long>()

        val result = GoogleLoopbackOAuth.exchangeWithRetry(
            maxAttempts = 4,
            retryDelayMs = 2_000L,
            delayFn = { delays.add(it) },
        ) {
            attempts++
            if (attempts < 3) {
                throw UnknownHostException("Unable to resolve host \"oauth2.googleapis.com\": No address associated with hostname")
            }
            "ok-token"
        }

        assertEquals("ok-token", result)
        assertEquals(3, attempts)
        assertEquals(listOf(2_000L, 2_000L), delays)
    }

    @Test
    fun exchangeWithRetry_exhaustsRetriesAndThrowsFriendlyOAuthException() = runBlocking {
        var attempts = 0
        var netStateQueries = 0
        val delays = mutableListOf<Long>()

        try {
            GoogleLoopbackOAuth.exchangeWithRetry(
                maxAttempts = 4,
                retryDelayMs = 2_000L,
                delayFn = { delays.add(it) },
                networkStateProvider = {
                    netStateQueries++
                    "activeNetwork=100, internet=true, validated=true, bgRestrict=DISABLED"
                },
            ) {
                attempts++
                throw UnknownHostException("Unable to resolve host \"oauth2.googleapis.com\": No address associated with hostname")
            }
            fail("Expected OAuthException")
        } catch (e: OAuthException) {
            assertEquals(4, attempts)
            assertEquals(5, netStateQueries)
            assertEquals(listOf(2_000L, 2_000L, 2_000L), delays)
            assertTrue(e.cause is UnknownHostException)
            assertTrue(e.message?.contains("Google に接続できませんでした") == true)
            assertFalse(e.message?.contains("Unable to resolve host") == true)
        }
    }

    @Test
    fun exchangeWithRetry_doesNotRetryNonRetryableOAuthException() = runBlocking {
        var attempts = 0
        val delays = mutableListOf<Long>()

        try {
            GoogleLoopbackOAuth.exchangeWithRetry(
                maxAttempts = 4,
                retryDelayMs = 2_000L,
                delayFn = { delays.add(it) },
            ) {
                attempts++
                throw OAuthException("Google 認証エラー: invalid_grant")
            }
            fail("Expected OAuthException")
        } catch (e: OAuthException) {
            assertEquals(1, attempts)
            assertTrue(delays.isEmpty())
            assertEquals("Google 認証エラー: invalid_grant", e.message)
        }
    }

    @Test
    fun awaitForeground_returnsImmediatelyWhenAlreadyResumed() = runBlocking {
        val owner = TestLifecycleOwner(Lifecycle.State.RESUMED)
        GoogleLoopbackOAuth.awaitForeground(owner, Dispatchers.Unconfined)
    }

    @Test
    fun awaitForeground_waitsUntilResumed() = runBlocking {
        val owner = TestLifecycleOwner(Lifecycle.State.CREATED)
        val waiting = async(Dispatchers.Unconfined) {
            GoogleLoopbackOAuth.awaitForeground(owner, Dispatchers.Unconfined)
        }
        assertFalse(waiting.isCompleted)

        owner.moveTo(Lifecycle.State.STARTED)
        assertFalse(waiting.isCompleted)

        owner.moveTo(Lifecycle.State.RESUMED)
        assertTrue(waiting.isCompleted)
        waiting.await()
    }

    private class TestLifecycleOwner(initialState: Lifecycle.State) : LifecycleOwner {
        private val registry = LifecycleRegistry.createUnsafe(this).apply {
            currentState = initialState
        }

        override val lifecycle: Lifecycle
            get() = registry

        fun moveTo(state: Lifecycle.State) {
            registry.currentState = state
        }
    }

    private fun sendRawHttpRequest(port: Int, rawRequest: String): String {
        Socket("127.0.0.1", port).use { socket ->
            socket.soTimeout = 3_000
            val out = socket.getOutputStream()
            out.write(rawRequest.toByteArray(Charsets.UTF_8))
            out.flush()
            return socket.getInputStream().readBytes().toString(Charsets.UTF_8)
        }
    }
}
