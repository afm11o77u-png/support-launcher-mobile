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
}
