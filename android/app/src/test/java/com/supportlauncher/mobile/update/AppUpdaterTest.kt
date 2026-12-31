package com.supportlauncher.mobile.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AppUpdaterTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun verifyDownloadedApkSucceedsWhenSha256AndSizeMatch() {
        val file = tempFolder.newFile("app.apk")
        val content = "sample-apk-bytes-12345".toByteArray(Charsets.UTF_8)
        file.writeBytes(content)
        val expectedSha = AppUpdater.sha256Hex(file).uppercase()

        val error = AppUpdater.verifyDownloadedApk(file, expectedSha, content.size.toLong())
        assertNull(error)
    }

    @Test
    fun verifyDownloadedApkRejectsMismatchedSha256() {
        val file = tempFolder.newFile("app.apk")
        val content = "sample-apk-bytes-12345".toByteArray(Charsets.UTF_8)
        file.writeBytes(content)

        val error = AppUpdater.verifyDownloadedApk(
            file,
            "0000000000000000000000000000000000000000000000000000000000000000",
            content.size.toLong(),
        )
        assertNotNull(error)
    }

    @Test
    fun verifyDownloadedApkRejectsMismatchedSizeAndMissingSha256() {
        val file = tempFolder.newFile("app.apk")
        val content = "sample-apk-bytes".toByteArray(Charsets.UTF_8)
        file.writeBytes(content)
        val expectedSha = AppUpdater.sha256Hex(file)

        val sizeError = AppUpdater.verifyDownloadedApk(file, expectedSha, 999L)
        assertNotNull(sizeError)

        val missingShaError = AppUpdater.verifyDownloadedApk(file, "", content.size.toLong())
        assertNotNull(missingShaError)
        assertEquals("更新情報に SHA-256 が含まれていないため、インストールを中止しました。", missingShaError)
    }
}
