package com.supportlauncher.mobile.auth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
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
    fun oauthScopes_includeDriveFileAndReadonly() {
        val scopes = GoogleLoopbackOAuth.OAUTH_SCOPES.split(" ")
        assertTrue(scopes.contains("https://www.googleapis.com/auth/drive.file"))
        assertTrue(scopes.contains("https://www.googleapis.com/auth/drive.readonly"))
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
