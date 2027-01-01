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
    fun appendEntryWritesAndReadsLog() {
        val filesDir = tempFolder.newFolder("files")
        PsCrashLogger.appendEntry(filesDir, "PROCESS_EXIT REASON_CRASH_NATIVE", "signal 11 (SIGSEGV)", nowMs = 1_700_000_000_000L)
        val full = PsCrashLogger.readFullLog(filesDir)
        assertTrue(full.contains("PROCESS_EXIT REASON_CRASH_NATIVE"))
        assertTrue(full.contains("signal 11 (SIGSEGV)"))
        assertTrue(PsCrashLogger.readLatestSummary(filesDir).contains("SIGSEGV"))
    }

    @Test
    fun trimLogToMaxBytesPreservesMultibyteUtf8Tail() {
        val line = "日本語のログ行: テストデータ\n"
        val big = line.repeat(50)
        val trimmed = PsCrashLogger.trimLogToMaxBytes(big, maxBytes = 200, keepBytes = 120)
        assertTrue(trimmed.startsWith("... (truncated older logs) ..."))
        assertTrue(trimmed.contains("日本語のログ行: テストデータ"))
        assertFalse(trimmed.contains("\uFFFD"))
    }

    @Test
    fun isCrashReasonDetectsCrashTypesOnly() {
        assertTrue(PsCrashLogger.isCrashReason(ApplicationExitInfo.REASON_CRASH))
        assertTrue(PsCrashLogger.isCrashReason(ApplicationExitInfo.REASON_CRASH_NATIVE))
        assertTrue(PsCrashLogger.isCrashReason(ApplicationExitInfo.REASON_ANR))
        assertTrue(PsCrashLogger.isCrashReason(ApplicationExitInfo.REASON_INITIALIZATION_FAILURE))
        assertFalse(PsCrashLogger.isCrashReason(ApplicationExitInfo.REASON_EXIT_SELF))
        assertFalse(PsCrashLogger.isCrashReason(ApplicationExitInfo.REASON_USER_REQUESTED))
    }

    @Test
    fun reasonToLabelFormatsKnownReasons() {
        assertEquals("REASON_CRASH_NATIVE", PsCrashLogger.reasonToLabel(ApplicationExitInfo.REASON_CRASH_NATIVE))
        assertEquals("REASON_ANR", PsCrashLogger.reasonToLabel(ApplicationExitInfo.REASON_ANR))
        assertEquals("REASON_CRASH", PsCrashLogger.reasonToLabel(ApplicationExitInfo.REASON_CRASH))
    }
}
