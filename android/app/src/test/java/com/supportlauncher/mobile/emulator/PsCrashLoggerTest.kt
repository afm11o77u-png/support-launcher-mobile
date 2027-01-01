package com.supportlauncher.mobile.emulator

import android.app.ApplicationExitInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PsCrashLoggerTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun readLatestSummaryReturnsPlaceholderWhenNoLogExists() {
        val filesDir = tempFolder.newFolder("files")
        assertEquals("クラッシュ記録はありません。", PsCrashLogger.readLatestSummary(filesDir))
        assertEquals("", PsCrashLogger.readFullLog(filesDir))
    }

    @Test
    fun startLaunchSessionPrunesOldSessionsToFive() {
        val filesDir = tempFolder.newFolder("files")
        val baseMs = 1_800_000_000_000L
        for (i in 1..7) {
            val s = PsCrashLogger.startLaunchSession(
                filesDir = filesDir,
                gameName = "Game_$i.chd",
                fastCpuEnabled = i % 2 == 0,
                appVersion = "1.0.18 (18)",
                deviceName = "Pixel Test",
                androidVersion = "Android 15 (API 35)",
                nowMs = baseMs + i * 1_000L,
            )
            s.logFile.writeText("[BootStage] Stage $i\n", Charsets.UTF_8)
        }

        val sessions = PsCrashLogger.listLaunchSessions(filesDir)
        assertEquals(5, sessions.size)
        val summary = PsCrashLogger.readLatestSummary(filesDir)
        assertTrue(summary.contains("起動したゲーム名: Game_7.chd"))
        assertTrue(summary.contains("最後のBootStage: [BootStage] Stage 7"))
        assertFalse(summary.contains("Game_1.chd"))
        assertFalse(summary.contains("Game_2.chd"))
    }

    @Test
    fun readLatestSummaryIncludesAllRequiredHeaderFieldsAndLatestFirst() {
        val filesDir = tempFolder.newFolder("files")
        val oldSession = PsCrashLogger.startLaunchSession(
            filesDir = filesDir,
            gameName = "OldGame.bin",
            fastCpuEnabled = false,
            appVersion = "1.0.17 (17)",
            deviceName = "TestPhone",
            androidVersion = "Android 14 (API 34)",
            nowMs = 1_800_000_001_000L,
        )
        oldSession.logFile.writeText("[BootStage] OldStage\n", Charsets.UTF_8)

        val newSession = PsCrashLogger.startLaunchSession(
            filesDir = filesDir,
            gameName = "NewGame.chd",
            fastCpuEnabled = true,
            appVersion = "1.0.18 (18)",
            deviceName = "TestPhone",
            androidVersion = "Android 14 (API 34)",
            nowMs = 1_800_000_002_000L,
        )
        newSession.logFile.writeText(
            "[2027-01-01 22:00:00.000] [I] [DuckStationJNI] [BootStage] Calling System::BootSystem (BIOS / Disc / Audio)\n",
            Charsets.UTF_8,
        )

        val summary = PsCrashLogger.readLatestSummary(filesDir)
        assertTrue(summary.contains("アプリバージョン: 1.0.18 (18)"))
        assertTrue(summary.contains("起動日時:"))
        assertTrue(summary.contains("端末名: TestPhone"))
        assertTrue(summary.contains("Androidバージョン: Android 14 (API 34)"))
        assertTrue(summary.contains("CPU設定: Recompiler / fastmem: MMap"))
        assertTrue(summary.contains("起動したゲーム名: NewGame.chd"))
        assertTrue(summary.contains("最後のBootStage: [BootStage] Calling System::BootSystem (BIOS / Disc / Audio)"))
        assertTrue(summary.indexOf("NewGame.chd") < summary.indexOf("OldGame.bin"))
    }

    @Test
    fun readLatestForCopyIncludesOnlyLatestAndCapsTailAt200Lines() {
        val filesDir = tempFolder.newFolder("files")
        val oldSession = PsCrashLogger.startLaunchSession(
            filesDir = filesDir,
            gameName = "OldGame.bin",
            fastCpuEnabled = false,
            appVersion = "1.0.18 (18)",
            deviceName = "TestPhone",
            androidVersion = "Android 14 (API 34)",
            nowMs = 1_800_000_001_000L,
        )
        oldSession.logFile.writeText("old-line\n", Charsets.UTF_8)

        val newSession = PsCrashLogger.startLaunchSession(
            filesDir = filesDir,
            gameName = "LatestGame.chd",
            fastCpuEnabled = false,
            appVersion = "1.0.18 (18)",
            deviceName = "TestPhone",
            androidVersion = "Android 14 (API 34)",
            nowMs = 1_800_000_002_000L,
        )
        val lines = (1..250).joinToString("\n") { "log-line-$it" }
        newSession.logFile.writeText(
            "[BootStage] FirstFrame\n" +
                "[I] [CDImageCHD] [CDImageInfo] File='bio2_claire.chd' Tracks=2 TotalLBA=282478\n" +
                "[W] [CDImageCHD] [CDImageWarn] Track 1 declares SUBTYPE:RW_RAW in CHD metadata, but subchannel data is non-interleaved (RW); treating as RW\n" +
                "$lines\n",
            Charsets.UTF_8,
        )
        newSession.exitFile.writeText("終了理由: ネイティブクラッシュ (REASON_CRASH_NATIVE)\nsignal 11 (SIGSEGV)", Charsets.UTF_8)

        val copied = PsCrashLogger.readLatestForCopy(filesDir)
        assertTrue(copied.contains("LatestGame.chd"))
        assertTrue(copied.contains("--- CD イメージの構成 ---"))
        assertTrue(copied.contains("File='bio2_claire.chd' Tracks=2 TotalLBA=282478"))
        assertTrue(copied.contains("[警告] Track 1 declares SUBTYPE:RW_RAW"))
        assertTrue(copied.contains("REASON_CRASH_NATIVE"))
        assertTrue(copied.contains("log-line-250"))
        assertTrue(copied.contains("log-line-51"))
        assertFalse(copied.contains("log-line-10\n"))
        assertFalse(copied.contains("OldGame.bin"))
    }

    @Test
    fun clearAllLogsRemovesLaunchAndLegacyFiles() {
        val filesDir = tempFolder.newFolder("files")
        PsCrashLogger.startLaunchSession(
            filesDir = filesDir,
            gameName = "Game.chd",
            fastCpuEnabled = false,
            appVersion = "1.0.18 (18)",
            deviceName = "TestPhone",
            androidVersion = "Android 14 (API 34)",
            nowMs = 1_800_000_001_000L,
        )
        PsCrashLogger.logFile(filesDir).writeText("legacy", Charsets.UTF_8)
        PsCrashLogger.clearAllLogs(filesDir)

        assertTrue(PsCrashLogger.listLaunchSessions(filesDir).isEmpty())
        assertEquals("クラッシュ記録はありません。", PsCrashLogger.readLatestSummary(filesDir))
        assertEquals("", PsCrashLogger.readLatestForCopy(filesDir))
    }

    @Test
    fun extractTombstoneSummaryKeepsSignalFaultAddrAndTop30BacktraceLines() {
        val backtrace = (0 until 45).joinToString("\n") { idx ->
            val num = idx.toString().padStart(2, '0')
            "      #$num pc 00000000001234$num  /data/app/libduckstation_android.so (func_$idx+16)"
        }
        val tombstone = """
            *** *** *** *** *** *** *** *** *** *** *** *** *** *** *** ***
            Build fingerprint: 'google/akita/akita:15/AP3A/123:user/release-keys'
            ABI: 'arm64'
            pid: 12345, tid: 12367, name: CPUThread  >>> com.supportlauncher.mobile:emulator <<<
            signal 11 (SIGSEGV), code 1 (SEGV_MAPERR), fault addr 0x0000000000000010
            backtrace:
            $backtrace
        """.trimIndent().toByteArray(Charsets.UTF_8)

        val summary = PsCrashLogger.extractTombstoneSummary(tombstone, maxBacktraceLines = 30)
        assertTrue(summary.contains("signal 11 (SIGSEGV)"))
        assertTrue(summary.contains("fault addr 0x0000000000000010"))
        assertTrue(summary.contains("#00 pc"))
        assertTrue(summary.contains("#29 pc"))
        assertFalse(summary.contains("#30 pc"))
        assertTrue(summary.contains("上位 30 行まで表示"))
    }

    @Test
    fun extractTombstoneSummaryHandlesBinaryProtoGracefully() {
        val binary = byteArrayOf(0x08, 0x01, 0x12, 0x07) +
            "SIGSEGV".toByteArray(Charsets.US_ASCII) +
            byteArrayOf(0x00, 0x1A, 0x1A) +
            "libduckstation_android.so".toByteArray(Charsets.US_ASCII)
        val summary = PsCrashLogger.extractTombstoneSummary(binary)
        assertTrue(summary.contains("バイナリ tombstone"))
        assertTrue(summary.contains("SIGSEGV"))
        assertTrue(summary.contains("libduckstation_android.so"))
        assertFalse(summary.contains("\uFFFD"))
    }

    @Test
    fun isCrashReasonDetectsCrashAnrAndLowMemory() {
        assertTrue(PsCrashLogger.isCrashReason(ApplicationExitInfo.REASON_CRASH))
        assertTrue(PsCrashLogger.isCrashReason(ApplicationExitInfo.REASON_CRASH_NATIVE))
        assertTrue(PsCrashLogger.isCrashReason(ApplicationExitInfo.REASON_ANR))
        assertTrue(PsCrashLogger.isCrashReason(ApplicationExitInfo.REASON_LOW_MEMORY))
        assertTrue(PsCrashLogger.isCrashReason(ApplicationExitInfo.REASON_INITIALIZATION_FAILURE))
        assertFalse(PsCrashLogger.isCrashReason(ApplicationExitInfo.REASON_EXIT_SELF))
        assertFalse(PsCrashLogger.isCrashReason(ApplicationExitInfo.REASON_USER_REQUESTED))
    }

    @Test
    fun reasonToJapaneseFormatsKnownReasons() {
        assertTrue(PsCrashLogger.reasonToJapanese(ApplicationExitInfo.REASON_CRASH_NATIVE).contains("ネイティブクラッシュ"))
        assertTrue(PsCrashLogger.reasonToJapanese(ApplicationExitInfo.REASON_ANR).contains("ANR"))
        assertTrue(PsCrashLogger.reasonToJapanese(ApplicationExitInfo.REASON_LOW_MEMORY).contains("低メモリ"))
    }

    @Test
    fun appendEntryWritesAndReadsLegacyLog() {
        val filesDir = tempFolder.newFolder("files")
        PsCrashLogger.appendEntry(filesDir, "PROCESS_EXIT REASON_CRASH_NATIVE", "signal 11 (SIGSEGV)", nowMs = 1_700_000_000_000L)
        val full = PsCrashLogger.readFullLog(filesDir)
        assertTrue(full.contains("PROCESS_EXIT REASON_CRASH_NATIVE"))
        assertTrue(full.contains("signal 11 (SIGSEGV)"))
        assertTrue(PsCrashLogger.readLatestSummary(filesDir).contains("SIGSEGV"))
    }

    @Test
    fun trimLogToMaxBytesPreservesMultibyteUtf8TailAndBootStage() {
        val boot = "[2027-01-01 00:00:00.000] [I] [DuckStationJNI] [BootStage] Initialized: cpuMode=CachedInterpreter fastmem=Disabled\n"
        val noise = "日本語のログ行: テストデータ\n".repeat(30)
        val trimmed = PsCrashLogger.trimLogToMaxBytes(boot + noise, maxBytes = 400, keepBytes = 150)
        assertTrue(trimmed.startsWith("... (truncated older logs) ..."))
        assertTrue(trimmed.contains("[BootStage] Initialized: cpuMode=CachedInterpreter fastmem=Disabled"))
        assertTrue(trimmed.contains("日本語のログ行: テストデータ"))
        assertFalse(trimmed.contains("\uFFFD"))
    }
}
