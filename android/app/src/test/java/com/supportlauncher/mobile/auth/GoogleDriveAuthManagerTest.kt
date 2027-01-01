package com.supportlauncher.mobile.auth

import android.content.Intent
import com.supportlauncher.mobile.data.SecurePrefs
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.time.ZoneId

class GoogleDriveAuthManagerTest {
    @Test
    fun playServices_returnsCachedTokenWhenStillValid() = runBlocking {
        val store = FakeAuthTokenStore(
            authMethod = SecurePrefs.AUTH_METHOD_PLAY_SERVICES,
            accessToken = "cached-ps-token",
            tokenExpiresAtMs = 200_000L,
        )
        val psClient = FakePlayServicesClient()
        val manager = GoogleDriveAuthManager(
            prefs = store,
            playServicesAuth = psClient,
            loopbackTokenProvider = { fail("Should not use loopback"); "" },
            nowMsProvider = { 100_000L },
        )

        val token = manager.getValidAccessToken()
        assertEquals("cached-ps-token", token)
        assertEquals(0, psClient.authorizeCalls)
    }

    @Test
    fun playServices_silentlyRefreshesExpiredTokenWithoutUi() = runBlocking {
        val store = FakeAuthTokenStore(
            authMethod = SecurePrefs.AUTH_METHOD_PLAY_SERVICES,
            accessToken = "expired-token",
            tokenExpiresAtMs = 120_000L, // within 60s buffer of now=100_000
            playServicesAccountEmail = "user@example.com",
        )
        val psClient = FakePlayServicesClient(
            nextOutcome = PlayServicesAuthOutcome.Success("fresh-ps-token", "user@example.com"),
        )
        val manager = GoogleDriveAuthManager(
            prefs = store,
            playServicesAuth = psClient,
            loopbackTokenProvider = { fail("Should not use loopback"); "" },
            nowMsProvider = { 100_000L },
        )

        val token = manager.getValidAccessToken()
        assertEquals("fresh-ps-token", token)
        assertEquals(1, psClient.authorizeCalls)
        assertEquals("user@example.com", psClient.lastRequestedEmail)
        assertEquals("fresh-ps-token", store.accessToken)
        assertEquals(SecurePrefs.AUTH_METHOD_PLAY_SERVICES, store.authMethod)
        assertEquals(100_000L, store.lastAuthSuccessAtMs)
    }

    @Test
    fun loopbackLegacySession_migratesAutomaticallyWhenPlayServicesSilentAuthSucceeds() = runBlocking {
        val store = FakeAuthTokenStore(
            authMethod = null, // legacy pre-update session
            accessToken = "old-loopback-access",
            refreshToken = "1//old-refresh",
            tokenExpiresAtMs = 50_000L,
        )
        val psClient = FakePlayServicesClient(
            nextOutcome = PlayServicesAuthOutcome.Success("migrated-ps-token", "user@example.com"),
        )
        var loopbackCalled = false
        val manager = GoogleDriveAuthManager(
            prefs = store,
            playServicesAuth = psClient,
            loopbackTokenProvider = {
                loopbackCalled = true
                "loopback-token"
            },
            nowMsProvider = { 100_000L },
        )

        val token = manager.getValidAccessToken()
        assertEquals("migrated-ps-token", token)
        assertEquals(false, loopbackCalled)
        assertEquals(SecurePrefs.AUTH_METHOD_PLAY_SERVICES, store.authMethod)
        assertNull(store.refreshToken)
        assertEquals("user@example.com", store.playServicesAccountEmail)
        assertEquals(100_000L, store.lastAuthSuccessAtMs)
    }

    @Test
    fun loopbackSession_fallsBackToLoopbackWhenPlayServicesNeedsResolution() = runBlocking {
        val store = FakeAuthTokenStore(
            authMethod = SecurePrefs.AUTH_METHOD_LOOPBACK,
            accessToken = "old-loopback-access",
            refreshToken = "1//old-refresh",
            tokenExpiresAtMs = 50_000L,
        )
        val psClient = FakePlayServicesClient(
            nextOutcome = PlayServicesAuthOutcome.Failed(RuntimeException("consent required")),
        )
        var loopbackCalled = false
        val manager = GoogleDriveAuthManager(
            prefs = store,
            playServicesAuth = psClient,
            loopbackTokenProvider = {
                loopbackCalled = true
                "refreshed-loopback-token"
            },
            nowMsProvider = { 100_000L },
        )

        val token = manager.getValidAccessToken()
        assertEquals("refreshed-loopback-token", token)
        assertTrue(loopbackCalled)
        assertEquals(SecurePrefs.AUTH_METHOD_LOOPBACK, store.authMethod)
        assertEquals("1//old-refresh", store.refreshToken)
    }

    @Test
    fun notSignedIn_throwsOAuthException() = runBlocking {
        val store = FakeAuthTokenStore()
        val manager = GoogleDriveAuthManager(
            prefs = store,
            playServicesAuth = FakePlayServicesClient(),
            loopbackTokenProvider = { "" },
            nowMsProvider = { 100_000L },
        )

        try {
            manager.getValidAccessToken()
            fail("Expected OAuthException")
        } catch (e: OAuthException) {
            assertTrue(e.message?.contains("サインインしていません") == true)
        }
    }

    @Test
    fun refreshAfterUnauthorized_clearsCachedTokenAndFetchesNewOne() = runBlocking {
        val store = FakeAuthTokenStore(
            authMethod = SecurePrefs.AUTH_METHOD_PLAY_SERVICES,
            accessToken = "stale-token",
            tokenExpiresAtMs = 500_000L,
        )
        val psClient = FakePlayServicesClient(
            nextOutcome = PlayServicesAuthOutcome.Success("new-token", "user@example.com"),
        )
        val manager = GoogleDriveAuthManager(
            prefs = store,
            playServicesAuth = psClient,
            loopbackTokenProvider = { "" },
            nowMsProvider = { 100_000L },
        )

        val refreshed = manager.refreshAfterUnauthorized("stale-token")
        assertEquals("new-token", refreshed)
        assertEquals(listOf("stale-token"), psClient.clearedTokens)
        assertEquals("new-token", store.accessToken)
    }

    @Test
    fun formatAuthStatusText_includesMethodAndTimestamp() {
        val ts = 1798809000000L // 2027-01-01T13:10:00Z -> 2027/01/01 22:10 JST
        val psText = GoogleDriveAuthManager.formatAuthStatusText(
            effectiveMethod = SecurePrefs.AUTH_METHOD_PLAY_SERVICES,
            lastSuccessAtMs = ts,
            hasLoopbackCredentials = false,
            zoneId = ZoneId.of("Asia/Tokyo"),
        )
        assertTrue(psText.contains("Google Play 開発者サービス"))
        assertTrue(psText.contains("2027/01/01 22:10"))

        val lbText = GoogleDriveAuthManager.formatAuthStatusText(
            effectiveMethod = SecurePrefs.AUTH_METHOD_LOOPBACK,
            lastSuccessAtMs = ts,
            hasLoopbackCredentials = true,
            zoneId = ZoneId.of("Asia/Tokyo"),
        )
        assertTrue(lbText.contains("ループバック OAuth"))
        assertTrue(lbText.contains("2027/01/01 22:10"))
    }

    private class FakeAuthTokenStore(
        var authMethod: String? = null,
        override var accessToken: String? = null,
        override var refreshToken: String? = null,
        override var tokenExpiresAtMs: Long = 0L,
        override var grantedScopes: String? = null,
        override var playServicesAccountEmail: String? = null,
        var lastAuthSuccessAtMs: Long = 0L,
    ) : AuthTokenStore {
        override fun effectiveAuthMethod(): String? = when {
            authMethod == SecurePrefs.AUTH_METHOD_PLAY_SERVICES -> SecurePrefs.AUTH_METHOD_PLAY_SERVICES
            authMethod == SecurePrefs.AUTH_METHOD_LOOPBACK -> SecurePrefs.AUTH_METHOD_LOOPBACK
            !refreshToken.isNullOrBlank() || !accessToken.isNullOrBlank() -> SecurePrefs.AUTH_METHOD_LOOPBACK
            else -> null
        }

        override fun recordAuthSuccess(method: String, nowMs: Long) {
            authMethod = method
            lastAuthSuccessAtMs = nowMs
        }

        override fun clearTokens() {
            accessToken = null
            refreshToken = null
            tokenExpiresAtMs = 0L
            grantedScopes = null
            authMethod = null
            playServicesAccountEmail = null
            lastAuthSuccessAtMs = 0L
        }
    }

    private class FakePlayServicesClient(
        var nextOutcome: PlayServicesAuthOutcome = PlayServicesAuthOutcome.Failed(IllegalStateException("unconfigured")),
    ) : PlayServicesAuthorizationClient {
        var authorizeCalls = 0
        var lastRequestedEmail: String? = null
        val clearedTokens = mutableListOf<String>()

        override suspend fun authorize(accountEmail: String?): PlayServicesAuthOutcome {
            authorizeCalls++
            lastRequestedEmail = accountEmail
            return nextOutcome
        }

        override suspend fun clearToken(token: String) {
            clearedTokens.add(token)
        }

        override suspend fun revokeAccess() = Unit

        override fun extractResultFromIntent(data: Intent?): PlayServicesAuthOutcome.Success {
            return nextOutcome as PlayServicesAuthOutcome.Success
        }
    }
}
