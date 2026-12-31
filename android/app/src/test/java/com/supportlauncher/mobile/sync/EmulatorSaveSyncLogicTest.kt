package com.supportlauncher.mobile.sync

import com.supportlauncher.mobile.emulator.EmulatorConsole
import com.supportlauncher.mobile.emulator.EmulatorPaths
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.Instant

class EmulatorSaveSyncLogicTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun isSyncableRom_allowsFcAndSfcButExcludesFds() {
        assertTrue(EmulatorSaveSyncLogic.isSyncableRom(EmulatorConsole.FC, "SuperMarioBros3.nes"))
        assertTrue(EmulatorSaveSyncLogic.isSyncableRom(EmulatorConsole.SFC, "ChronoTrigger.sfc"))
        assertTrue(EmulatorSaveSyncLogic.isSyncableRom(EmulatorConsole.SFC, "MarioWorld.smc"))
        assertFalse(EmulatorSaveSyncLogic.isSyncableRom(EmulatorConsole.FC, "Zelda.fds"))
        assertFalse(EmulatorSaveSyncLogic.isSyncableRom(EmulatorConsole.FC, "Zelda.FDS"))
        assertFalse(EmulatorSaveSyncLogic.isSyncableRom(EmulatorConsole.FC, ""))
    }

    @Test
    fun shouldDownloadBeforeLaunch_picksNewerDifferentHashOnly() {
        val local = LocalSaveInfo(
            console = "fc",
            name = "Game.srm",
            sha256 = "aaaa",
            size = 8192,
            updatedAtMs = Instant.parse("2026-12-31T02:00:00Z").toEpochMilli(),
        )
        val remoteNewer = SaveIndexEntry(
            console = "fc",
            name = "Game.srm",
            sha256 = "bbbb",
            size = 8192,
            updatedAt = "2026-12-31T02:05:00Z",
            device = "pc",
        )
        val remoteSameHashNewer = SaveIndexEntry(
            console = "fc",
            name = "Game.srm",
            sha256 = "AAAA",
            size = 8192,
            updatedAt = "2026-12-31T02:05:00Z",
            device = "pc",
        )
        val remoteOlder = SaveIndexEntry(
            console = "fc",
            name = "Game.srm",
            sha256 = "cccc",
            size = 8192,
            updatedAt = "2026-12-31T01:55:00Z",
            device = "pc",
        )

        assertTrue(EmulatorSaveSyncLogic.shouldDownloadBeforeLaunch(local, remoteNewer))
        assertFalse(EmulatorSaveSyncLogic.shouldDownloadBeforeLaunch(local, remoteSameHashNewer))
        assertFalse(EmulatorSaveSyncLogic.shouldDownloadBeforeLaunch(local, remoteOlder))
        assertTrue(EmulatorSaveSyncLogic.shouldDownloadBeforeLaunch(null, remoteNewer))
    }

    @Test
    fun zeroByteSavesAreIgnoredForDownloadUploadAndBackup() {
        val savesDir = tempFolder.newFolder("saves")
        val backupDir = tempFolder.newFolder("save_sync_backup")
        val emptyFile = File(savesDir, "Empty.srm").apply { writeBytes(ByteArray(0)) }

        assertNull(EmulatorSaveSyncLogic.readNonEmptyLocalSave(emptyFile, EmulatorConsole.FC))
        assertNull(
            EmulatorSaveSyncLogic.backupLocalSaveBeforeReplace(
                sramFile = emptyFile,
                backupDir = backupDir,
                console = EmulatorConsole.FC,
            ),
        )

        val zeroLocal = LocalSaveInfo("fc", "Empty.srm", "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855", 0L, 1000L)
        val zeroRemote = SaveIndexEntry("fc", "Empty.srm", "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855", 0L, "2026-12-31T02:05:00Z", "pc")
        val validRemote = SaveIndexEntry("fc", "Empty.srm", "abcd", 8192L, "2026-12-31T02:05:00Z", "pc")

        assertFalse(EmulatorSaveSyncLogic.shouldDownloadBeforeLaunch(null, zeroRemote))
        assertFalse(EmulatorSaveSyncLogic.shouldUploadAfterSave(zeroLocal, null))
        assertFalse(EmulatorSaveSyncLogic.shouldUploadAfterSave(null, null))
        assertTrue(EmulatorSaveSyncLogic.shouldDownloadBeforeLaunch(zeroLocal, validRemote))
    }

    @Test
    fun backupLocalSaveBeforeReplace_keepsNewestFivePerGame() {
        val filesDir = tempFolder.newFolder("files")
        val savesDir = EmulatorPaths.savesDir(filesDir, EmulatorConsole.SFC).apply { mkdirs() }
        val backupDir = EmulatorPaths.saveSyncBackupDir(filesDir)
        assertEquals(File(File(filesDir, "emulator"), "save_sync_backup"), backupDir)

        val targetSave = File(savesDir, "ChronoTrigger.srm").apply { writeBytes(byteArrayOf(1, 2, 3, 4)) }
        val otherSave = File(savesDir, "Mother2.srm").apply { writeBytes(byteArrayOf(5, 6, 7, 8)) }

        val baseTime = Instant.parse("2026-12-31T02:00:00Z")
        for (i in 0 until 7) {
            val bak = EmulatorSaveSyncLogic.backupLocalSaveBeforeReplace(
                sramFile = targetSave,
                backupDir = backupDir,
                console = EmulatorConsole.SFC,
                now = baseTime.plusSeconds(i.toLong()),
                maxBackupsPerGame = 5,
            )
            assertNotNull(bak)
        }

        val otherBak = EmulatorSaveSyncLogic.backupLocalSaveBeforeReplace(
            sramFile = otherSave,
            backupDir = backupDir,
            console = EmulatorConsole.SFC,
            now = baseTime,
            maxBackupsPerGame = 5,
        )
        assertNotNull(otherBak)

        val targetBackups = backupDir.listFiles { f -> f.name.startsWith("sfc_ChronoTrigger.srm.") }?.sortedBy { it.name }
        assertNotNull(targetBackups)
        assertEquals(5, targetBackups!!.size)
        assertTrue(otherBak!!.exists())
    }

    @Test
    fun indexParsingAndUpsert_preservesPcEntriesAndUsesAndroidSchema() {
        val pcIndexJson = """
            {
              "schemaVersion": 1,
              "updatedAt": "2026-12-31T02:55:00.0000000Z",
              "device": "pc",
              "files": [
                {
                  "console": "fc",
                  "name": "SuperMarioBros3.srm",
                  "sha256": "1111",
                  "size": 8192,
                  "updatedAt": "2026-12-31T02:50:00.0000000Z",
                  "device": "pc"
                }
              ]
            }
        """.trimIndent()

        val parsed = EmulatorSaveSyncLogic.parseIndex(pcIndexJson)
        assertEquals(1, parsed.files.size)

        val updated = EmulatorSaveSyncLogic.upsertEntry(
            index = parsed,
            entry = SaveIndexEntry(
                console = "sfc",
                name = "ChronoTrigger.srm",
                sha256 = "2222",
                size = 8192,
                updatedAt = "2026-12-31T03:00:00Z",
                device = EmulatorSaveSyncLogic.DEVICE_ANDROID,
            ),
            nowIso = "2026-12-31T03:00:01Z",
        )
        val serialized = EmulatorSaveSyncLogic.serializeIndex(updated)
        val obj = JSONObject(serialized)
        assertEquals(1, obj.getInt("schemaVersion"))
        assertEquals("android", obj.getString("device"))
        assertEquals(2, obj.getJSONArray("files").length())

        val reparsed = EmulatorSaveSyncLogic.parseIndex(serialized)
        assertNotNull(EmulatorSaveSyncLogic.findEntry(reparsed, "fc", "SuperMarioBros3.srm"))
        val sfcEntry = EmulatorSaveSyncLogic.findEntry(reparsed, "sfc", "ChronoTrigger.srm")
        assertNotNull(sfcEntry)
        assertEquals("android", sfcEntry!!.device)
    }

    @Test
    fun decideBidirectionalAction_handlesDownloadUploadAndNoop() {
        val local = LocalSaveInfo("sfc", "Game.srm", "aaaa", 8192L, 1_700_000_010_000L)
        val remoteOlder = SaveIndexEntry("sfc", "Game.srm", "bbbb", 8192L, "2023-11-14T22:13:20Z", "pc")
        val remoteNewer = SaveIndexEntry("sfc", "Game.srm", "bbbb", 8192L, "2023-11-14T22:13:40Z", "pc")
        val remoteSame = SaveIndexEntry("sfc", "Game.srm", "aaaa", 8192L, "2023-11-14T22:13:40Z", "pc")

        assertEquals(SaveSyncAction.UPLOAD, EmulatorSaveSyncLogic.decideBidirectionalAction(local, null))
        assertEquals(SaveSyncAction.UPLOAD, EmulatorSaveSyncLogic.decideBidirectionalAction(local, remoteOlder))
        assertEquals(SaveSyncAction.DOWNLOAD, EmulatorSaveSyncLogic.decideBidirectionalAction(null, remoteNewer))
        assertEquals(SaveSyncAction.DOWNLOAD, EmulatorSaveSyncLogic.decideBidirectionalAction(local, remoteNewer))
        assertEquals(SaveSyncAction.NONE, EmulatorSaveSyncLogic.decideBidirectionalAction(local, remoteSame))
        assertEquals(SaveSyncAction.NONE, EmulatorSaveSyncLogic.decideBidirectionalAction(null, null))
    }

    @Test
    fun formatSaveSyncError_formats403And401AndSingleLine() {
        val err403 = com.supportlauncher.mobile.drive.DriveApiException(
            message = "Google Drive API 403",
            status = 403,
            responseBody = """{"error":{"message":"Insufficient Permission"}}""",
        )
        val msg403 = EmulatorSaveSyncLogic.formatSaveSyncError(err403)
        assertTrue(msg403.contains("403"))
        assertTrue(msg403.contains("再サインイン"))

        val err401 = com.supportlauncher.mobile.drive.DriveApiException("expired", 401, "")
        val msg401 = EmulatorSaveSyncLogic.formatSaveSyncError(err401)
        assertTrue(msg401.contains("401"))

        val errOther = com.supportlauncher.mobile.drive.DriveApiException(
            message = "Google Drive API 500",
            status = 500,
            responseBody = """{"error":{"message":"Backend\nError"}}""",
        )
        val msg500 = EmulatorSaveSyncLogic.formatSaveSyncError(errOther)
        assertTrue(msg500.contains("500"))
        assertTrue(!msg500.contains('\n'))
    }

    @Test
    fun uniformByteSavesAreTreatedAsBlankAndNeverUploaded() {
        val savesDir = tempFolder.newFolder("saves_uniform")
        val allZero = ByteArray(8192) { 0x00 }
        val allFf = ByteArray(8192) { 0xFF.toByte() }
        val allPattern = ByteArray(4096) { 0x5A }
        val realSave = ByteArray(8192) { 0x00 }.apply { this[1024] = 0x01 }

        assertTrue(EmulatorSaveSyncLogic.isBlankSaveBytes(ByteArray(0)))
        assertTrue(EmulatorSaveSyncLogic.isBlankSaveBytes(allZero))
        assertTrue(EmulatorSaveSyncLogic.isBlankSaveBytes(allFf))
        assertTrue(EmulatorSaveSyncLogic.isBlankSaveBytes(allPattern))
        assertFalse(EmulatorSaveSyncLogic.isBlankSaveBytes(realSave))

        val zeroFile = File(savesDir, "Zero.srm").apply { writeBytes(allZero) }
        val ffFile = File(savesDir, "Ff.srm").apply { writeBytes(allFf) }
        val realFile = File(savesDir, "Real.srm").apply { writeBytes(realSave) }

        assertNull(EmulatorSaveSyncLogic.readNonEmptyLocalSave(zeroFile, EmulatorConsole.FC))
        assertNull(EmulatorSaveSyncLogic.readNonEmptyLocalSave(ffFile, EmulatorConsole.SFC))
        assertNotNull(EmulatorSaveSyncLogic.readNonEmptyLocalSave(realFile, EmulatorConsole.SFC))
    }

    @Test
    fun localMissingOrBlankDownloadsFromDriveRegardlessOfUpdatedAt() {
        val savesDir = tempFolder.newFolder("saves_blank_local")
        val blankLocalFile = File(savesDir, "Game.srm").apply {
            writeBytes(ByteArray(8192) { 0xFF.toByte() })
            setLastModified(Instant.parse("2026-12-31T12:00:00Z").toEpochMilli())
        }
        val localInfo = EmulatorSaveSyncLogic.readNonEmptyLocalSave(blankLocalFile, EmulatorConsole.FC)?.first
        assertNull(localInfo)

        val remoteOlder = SaveIndexEntry(
            console = "fc",
            name = "Game.srm",
            sha256 = "abcd1234",
            size = 8192L,
            updatedAt = "2020-01-01T00:00:00Z",
            device = "pc",
        )
        val remoteNoTimestamp = SaveIndexEntry(
            console = "fc",
            name = "Game.srm",
            sha256 = "abcd1234",
            size = 8192L,
            updatedAt = "",
            device = "pc",
        )

        assertTrue(EmulatorSaveSyncLogic.shouldDownloadBeforeLaunch(localInfo, remoteOlder))
        assertTrue(EmulatorSaveSyncLogic.shouldDownloadBeforeLaunch(localInfo, remoteNoTimestamp))
        assertEquals(SaveSyncAction.DOWNLOAD, EmulatorSaveSyncLogic.decideBidirectionalAction(localInfo, remoteOlder))
        assertEquals(SaveSyncAction.DOWNLOAD, EmulatorSaveSyncLogic.decideBidirectionalAction(localInfo, remoteNoTimestamp))
    }

    @Test
    fun shouldTriggerUploadOnExitOrPause_skipsWhenUnchangedOrBlank() {
        val initialBytes = ByteArray(8192) { 0x00 }.apply { this[0] = 0x12; this[1] = 0x34 }
        val initialSha = EmulatorSaveSyncLogic.computeSha256Hex(initialBytes)
        val modifiedBytes = initialBytes.copyOf().apply { this[10] = 0x7F }
        val allZeroBytes = ByteArray(8192) { 0x00 }
        val allFfBytes = ByteArray(8192) { 0xFF.toByte() }

        // 起動時と同じ中身ならアップロードしない
        assertFalse(EmulatorSaveSyncLogic.shouldTriggerUploadOnExitOrPause(initialSha, initialBytes))
        // 起動時から中身が変わっていればアップロードする
        assertTrue(EmulatorSaveSyncLogic.shouldTriggerUploadOnExitOrPause(initialSha, modifiedBytes))
        // 起動時がセーブなしで、今回全部同じ値（空扱い）ならアップロードしない
        assertFalse(EmulatorSaveSyncLogic.shouldTriggerUploadOnExitOrPause(null, allZeroBytes))
        assertFalse(EmulatorSaveSyncLogic.shouldTriggerUploadOnExitOrPause(null, allFfBytes))
        // 起動時がセーブなしで、今回空でないセーブが書かれたらアップロードする
        assertTrue(EmulatorSaveSyncLogic.shouldTriggerUploadOnExitOrPause(null, initialBytes))
        // 起動時にセーブがあっても、今回全部同じ値（空扱い）ならアップロードしない
        assertFalse(EmulatorSaveSyncLogic.shouldTriggerUploadOnExitOrPause(initialSha, allZeroBytes))
    }
}
