package com.supportlauncher.mobile.sync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VersionComparatorTest {
    @Test
    fun parsesLatestAndroidJsonAndDetectsNewerVersion() {
        val json = """
            {
              "versionCode": 5,
              "versionName": "1.0.5",
              "apkUrl": "https://example.com/app.apk",
              "releaseNotes": "Bug fixes",
              "publishedAt": "2026-12-19T12:00:00Z"
            }
        """.trimIndent()
        val info = VersionComparator.parseLatestAndroidJson(json)
        assertNotNull(info)
        assertEquals(5, info!!.versionCode)
        assertTrue(VersionComparator.isUpdateAvailable(4, "1.0.4", info))
        assertFalse(VersionComparator.isUpdateAvailable(5, "1.0.5", info))
        assertFalse(VersionComparator.isUpdateAvailable(6, "1.0.6", info))
    }

    @Test
    fun comparesSemanticVersionNamesProperly() {
        assertTrue(VersionComparator.compareVersionNames("1.0.10", "1.0.2") > 0)
        assertEquals(0, VersionComparator.compareVersionNames("v1.2.3", "1.2.3"))
        assertNull(VersionComparator.parseLatestAndroidJson("{}"))
    }

    @Test
    fun parsesDriveMetadataWithoutApkUrl() {
        val json = """
            {
              "versionCode": 25,
              "versionName": "1.0.25",
              "fileName": "support-launcher-mobile.apk",
              "sha256": "ABCDEF0123456789",
              "size": 12345678,
              "releaseNotes": "Drive update",
              "publishedAt": "2027-01-01T00:00:00Z"
            }
        """.trimIndent()
        val info = VersionComparator.parseLatestAndroidJson(json)
        assertNotNull(info)
        assertEquals(25, info!!.versionCode)
        assertEquals("support-launcher-mobile.apk", info.fileName)
        assertEquals("abcdef0123456789", info.sha256)
        assertEquals(12345678L, info.size)
        assertEquals("", info.apkUrl)
    }
}
