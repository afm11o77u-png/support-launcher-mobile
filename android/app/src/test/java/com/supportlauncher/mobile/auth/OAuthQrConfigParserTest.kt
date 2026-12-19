package com.supportlauncher.mobile.auth

import com.supportlauncher.mobile.data.SecurePrefs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OAuthQrConfigParserTest {
    @Test
    fun parsesValidPayload() {
        val payload = """
            {"type":"support-launcher-oauth","v":1,"clientId":"123.apps.googleusercontent.com","clientSecret":"sec-abc","folderName":"MySyncFolder"}
        """.trimIndent()

        val result = OAuthQrConfigParser.parse(payload)
        assertTrue(result is OAuthQrParseResult.Success)
        val config = (result as OAuthQrParseResult.Success).config
        assertEquals("123.apps.googleusercontent.com", config.clientId)
        assertEquals("sec-abc", config.clientSecret)
        assertEquals("MySyncFolder", config.folderName)
    }

    @Test
    fun usesDefaultFolderNameWhenMissingOrBlankOrNull() {
        val missingFolder = """{"type":"support-launcher-oauth","v":1,"clientId":"cid","clientSecret":"csec"}"""
        val blankFolder = """{"type":"support-launcher-oauth","v":1,"clientId":"cid","clientSecret":"csec","folderName":"   "}"""
        val nullFolder = """{"type":"support-launcher-oauth","v":1,"clientId":"cid","clientSecret":"csec","folderName":null}"""

        for (payload in listOf(missingFolder, blankFolder, nullFolder)) {
            val result = OAuthQrConfigParser.parse(payload)
            assertTrue(result is OAuthQrParseResult.Success)
            assertEquals(SecurePrefs.DEFAULT_FOLDER, (result as OAuthQrParseResult.Success).config.folderName)
        }
    }

    @Test
    fun trimsWhitespaceAroundFields() {
        val payload = """
            {"type":"support-launcher-oauth","v":1,"clientId":"  cid-1  ","clientSecret":"  csec-1  ","folderName":"  CustomFolder  "}
        """.trimIndent()

        val result = OAuthQrConfigParser.parse(payload) as OAuthQrParseResult.Success
        assertEquals("cid-1", result.config.clientId)
        assertEquals("csec-1", result.config.clientSecret)
        assertEquals("CustomFolder", result.config.folderName)
    }

    @Test
    fun rejectsEmptyOrInvalidJson() {
        assertTrue(OAuthQrConfigParser.parse(null) is OAuthQrParseResult.Error)
        assertTrue(OAuthQrConfigParser.parse("   ") is OAuthQrParseResult.Error)
        assertTrue(OAuthQrConfigParser.parse("https://example.com") is OAuthQrParseResult.Error)
    }

    @Test
    fun rejectsUnexpectedTypeOrVersion() {
        val wrongType = """{"type":"other-app","v":1,"clientId":"cid","clientSecret":"csec"}"""
        val wrongVersion = """{"type":"support-launcher-oauth","v":2,"clientId":"cid","clientSecret":"csec"}"""

        assertTrue(OAuthQrConfigParser.parse(wrongType) is OAuthQrParseResult.Error)
        assertTrue(OAuthQrConfigParser.parse(wrongVersion) is OAuthQrParseResult.Error)
    }

    @Test
    fun rejectsMissingOrBlankCredentials() {
        val missingClientId = """{"type":"support-launcher-oauth","v":1,"clientId":"","clientSecret":"csec"}"""
        val missingSecret = """{"type":"support-launcher-oauth","v":1,"clientId":"cid","clientSecret":"  "}"""

        assertTrue(OAuthQrConfigParser.parse(missingClientId) is OAuthQrParseResult.Error)
        assertTrue(OAuthQrConfigParser.parse(missingSecret) is OAuthQrParseResult.Error)
    }
}
