package com.supportlauncher.mobile.emulator

import com.supportlauncher.mobile.drive.DriveApiException
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class RomPackInstallerTest {
    @Test
    fun mapDriveDownloadError_returnsReloginGuidanceOn403And404() {
        val err403 = RomPackInstaller.mapDriveDownloadError(DriveApiException("Forbidden", 403))
        assertTrue(err403 is IllegalStateException)
        assertTrue(err403.message?.contains("Google Drive の読み取り権限が不足しています") == true)
        assertTrue(err403.message?.contains("サインアウトして再ログイン") == true)

        val err404 = RomPackInstaller.mapDriveDownloadError(DriveApiException("Not Found", 404))
        assertTrue(err404 is IllegalStateException)
        assertTrue(err404.message?.contains("Google Drive の読み取り権限が不足しています") == true)
    }

    @Test
    fun mapDriveDownloadError_preservesOtherErrors() {
        val err500 = DriveApiException("Server Error", 500)
        assertSame(err500, RomPackInstaller.mapDriveDownloadError(err500))
    }
}
