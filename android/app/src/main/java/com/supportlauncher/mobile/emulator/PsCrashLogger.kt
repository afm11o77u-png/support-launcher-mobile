package com.supportlauncher.mobile.emulator

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object PsCrashLogger {
    private const val PREFS_NAME = "slm_ps_crash_prefs"
    private const val KEY_RECORDED_EXITS = "recorded_exit_keys"
    private const val LOG_DIR_NAME = "emulator/logs"
    private const val LOG_FILE_NAME = "ps_crash.log"
    private const val BOOT_LOG_FILE_NAME = "ps_boot.log"
    private const val MAX_LOG_BYTES = 256 * 1024
    private const val KEEP_LOG_BYTES = 192 * 1024
    private const val MAX_TRACE_CHARS = 32 * 1024

    private val fileLock = Any()

    @Volatile
    private var uncaughtHandlerInstalled = false

    fun logFile(filesDir: File): File {
        val dir = File(filesDir, LOG_DIR_NAME)
        if (!dir.exists()) {
            dir.mkdirs()
        }
        return File(dir, LOG_FILE_NAME)
    }

    fun bootLogFile(filesDir: File): File {
        val dir = File(filesDir, LOG_DIR_NAME)
        if (!dir.exists()) {
            dir.mkdirs()
        }
        return File(dir, BOOT_LOG_FILE_NAME)
    }

    fun installUncaughtExceptionHandler(context: Context) {
        if (uncaughtHandlerInstalled) return
        synchronized(this) {
            if (uncaughtHandlerInstalled) return
            val appContext = context.applicationContext
            val previous = Thread.getDefaultUncaughtExceptionHandler()
            val processName = currentProcessName(appContext)
            Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
                runCatching {
                    val sw = StringWriter()
                    PrintWriter(sw).use { pw ->
                        throwable.printStackTrace(pw)
                    }
                    val header = "UNCAUGHT_EXCEPTION process=$processName thread=${thread.name}"
                    appendEntry(appContext.filesDir, header, sw.toString())
                }
                previous?.uncaughtException(thread, throwable)
            }
            uncaughtHandlerInstalled = true
        }
    }

    /**
     * Collects historical process exit reasons for main and :emulator processes (API 30+).
     * Returns true if at least one new :emulator crash/ANR was recorded.
     */
    fun collectExitReasons(context: Context, filesDir: File): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            return false
        }
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return false
        val pkg = context.packageName
        val emuProcess = "$pkg:emulator"
        val reasons = runCatching {
            am.getHistoricalProcessExitReasons(pkg, 0, 20)
        }.getOrNull() ?: return false

        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val recorded = prefs.getStringSet(KEY_RECORDED_EXITS, emptySet())?.toMutableSet() ?: mutableSetOf()
        var newEmulatorCrash = false
        var changed = false

        // Process oldest-first so log order is chronological.
        for (info in reasons.sortedBy { it.timestamp }) {
            if (info.processName != pkg && info.processName != emuProcess) continue
            if (!isCrashReason(info.reason)) continue

            val key = "${info.processName}|${info.pid}|${info.timestamp}|${info.reason}"
            if (key in recorded) continue

            val reasonLabel = reasonToLabel(info.reason)
            val timeStr = formatTimestamp(info.timestamp)
            val desc = info.description?.trim().orEmpty().ifBlank { "(none)" }
            val traceText = readTraceSafely(info)

            val body = buildString {
                appendLine("process=${info.processName} pid=${info.pid} reason=$reasonLabel(${info.reason}) status=${info.status}")
                appendLine("exitTime=$timeStr")
                appendLine("description=$desc")
                if (traceText.isNotBlank()) {
                    appendLine("--- traceInputStream ---")
                    appendLine(traceText.trimEnd())
                } else {
                    appendLine("traceInputStream=(empty)")
                }
            }
            appendEntry(filesDir, "PROCESS_EXIT $reasonLabel (${info.processName})", body)

            recorded.add(key)
            changed = true
            if (info.processName == emuProcess) {
                newEmulatorCrash = true
            }
        }

        if (changed) {
            val trimmed = if (recorded.size > 100) {
                recorded.toList().takeLast(100).toSet()
            } else {
                recorded
            }
            prefs.edit().putStringSet(KEY_RECORDED_EXITS, trimmed).apply()
        }
        return newEmulatorCrash
    }

    fun isCrashReason(reason: Int): Boolean {
        return when (reason) {
            ApplicationExitInfo.REASON_CRASH,
            ApplicationExitInfo.REASON_CRASH_NATIVE,
            ApplicationExitInfo.REASON_ANR,
            ApplicationExitInfo.REASON_INITIALIZATION_FAILURE,
            ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> true
            else -> false
        }
    }

    fun reasonToLabel(reason: Int): String = when (reason) {
        ApplicationExitInfo.REASON_CRASH -> "REASON_CRASH"
        ApplicationExitInfo.REASON_CRASH_NATIVE -> "REASON_CRASH_NATIVE"
        ApplicationExitInfo.REASON_ANR -> "REASON_ANR"
        ApplicationExitInfo.REASON_INITIALIZATION_FAILURE -> "REASON_INITIALIZATION_FAILURE"
        ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> "REASON_EXCESSIVE_RESOURCE_USAGE"
        ApplicationExitInfo.REASON_LOW_MEMORY -> "REASON_LOW_MEMORY"
        ApplicationExitInfo.REASON_USER_REQUESTED -> "REASON_USER_REQUESTED"
        ApplicationExitInfo.REASON_EXIT_SELF -> "REASON_EXIT_SELF"
        else -> "REASON_$reason"
    }

    fun appendEntry(filesDir: File, header: String, body: String, nowMs: Long = System.currentTimeMillis()) {
        val entry = buildString {
            appendLine("=== [${formatTimestamp(nowMs)}] $header ===")
            appendLine(body.trimEnd())
            appendLine()
        }
        synchronized(fileLock) {
            val file = logFile(filesDir)
            runCatching {
                file.appendText(entry, Charsets.UTF_8)
                if (file.length() > MAX_LOG_BYTES) {
                    val current = file.readText(Charsets.UTF_8)
                    val trimmed = trimLogToMaxBytes(current, MAX_LOG_BYTES, KEEP_LOG_BYTES)
                    file.writeText(trimmed, Charsets.UTF_8)
                }
            }
        }
    }

    fun trimLogToMaxBytes(content: String, maxBytes: Int = MAX_LOG_BYTES, keepBytes: Int = KEEP_LOG_BYTES): String {
        val bytes = content.toByteArray(Charsets.UTF_8)
        if (bytes.size <= maxBytes) return content
        val safeKeep = keepBytes.coerceIn(1, maxBytes)
        val startOffset = (bytes.size - safeKeep).coerceAtLeast(0)
        // Advance past any UTF-8 continuation bytes so we don't split a multibyte character.
        var idx = startOffset
        while (idx < bytes.size && (bytes[idx].toInt() and 0xC0) == 0x80) {
            idx++
        }
        val tail = String(bytes, idx, bytes.size - idx, Charsets.UTF_8)
        val firstNewline = tail.indexOf('\n')
        val cleanTail = if (firstNewline >= 0 && firstNewline + 1 < tail.length) {
            tail.substring(firstNewline + 1)
        } else {
            tail
        }
        val bootLines = content.lineSequence()
            .filter { it.contains("[BootStage]") || it.contains("[NativeCrash]") }
            .take(60)
            .joinToString("\n")
        return if (bootLines.isNotEmpty() && !cleanTail.contains("[BootStage]")) {
            "... (truncated older logs) ...\n$bootLines\n$cleanTail"
        } else {
            "... (truncated older logs) ...\n$cleanTail"
        }
    }

    fun readFullLog(filesDir: File): String {
        synchronized(fileLock) {
            val file = logFile(filesDir)
            val bootFile = bootLogFile(filesDir)
            val mainText = if (file.isFile) runCatching { file.readText(Charsets.UTF_8) }.getOrDefault("") else ""
            val bootText = if (bootFile.isFile) runCatching { bootFile.readText(Charsets.UTF_8) }.getOrDefault("").trim() else ""
            return if (bootText.isNotEmpty() && !mainText.contains("[BootStage]")) {
                "--- [BootStage] 最新起動ログ ---\n$bootText\n\n$mainText".trim()
            } else {
                mainText
            }
        }
    }

    fun readLatestSummary(filesDir: File, maxLines: Int = 35): String {
        val full = readFullLog(filesDir).trim()
        if (full.isEmpty()) {
            return "クラッシュ記録はありません。"
        }
        val lines = full.lines()
        return if (lines.size <= maxLines) {
            full
        } else {
            "…（全 ${lines.size} 行中 最新 $maxLines 行を表示）\n" +
                lines.takeLast(maxLines).joinToString("\n")
        }
    }

    private fun readTraceSafely(info: ApplicationExitInfo): String {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return ""
        return runCatching {
            info.traceInputStream?.bufferedReader(Charsets.UTF_8)?.use { reader ->
                val buf = CharArray(MAX_TRACE_CHARS)
                val read = reader.read(buf)
                if (read <= 0) {
                    ""
                } else if (read == MAX_TRACE_CHARS && reader.read() != -1) {
                    String(buf, 0, read) + "\n... (trace truncated)"
                } else {
                    String(buf, 0, read)
                }
            }.orEmpty()
        }.getOrDefault("")
    }

    private fun currentProcessName(context: Context): String {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val name = android.app.Application.getProcessName()
            if (!name.isNullOrBlank()) return name
        }
        return context.packageName
    }

    private fun formatTimestamp(ms: Long): String {
        val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US)
        return fmt.format(Date(ms))
    }
}
