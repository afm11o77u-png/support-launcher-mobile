package com.supportlauncher.mobile.emulator

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import com.supportlauncher.mobile.BuildConfig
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
    private const val LAUNCH_PREFIX = "ps_launch_"
    private const val MAX_LAUNCH_SESSIONS = 5
    private const val MAX_LOG_BYTES = 256 * 1024
    private const val KEEP_LOG_BYTES = 192 * 1024
    private const val MAX_TRACE_BYTES = 128 * 1024
    private const val MAX_TOMBSTONE_BACKTRACE_LINES = 30
    private const val MAX_DISPLAY_LOG_LINES = 40
    private const val MAX_COPY_LOG_LINES = 200

    private val fileLock = Any()

    @Volatile
    private var uncaughtHandlerInstalled = false

    @Volatile
    private var activeLaunchLogFile: File? = null

    data class LaunchSession(
        val id: String,
        val logFile: File,
        val metaFile: File,
        val exitFile: File,
    )

    data class LaunchMeta(
        val launchTimeMs: Long,
        val launchTimeStr: String,
        val appVersion: String,
        val deviceName: String,
        val androidVersion: String,
        val cpuSettings: String,
        val gameName: String,
    )

    fun logsDir(filesDir: File): File {
        val dir = File(filesDir, LOG_DIR_NAME)
        if (!dir.exists()) {
            dir.mkdirs()
        }
        return dir
    }

    fun logFile(filesDir: File): File = File(logsDir(filesDir), LOG_FILE_NAME)

    fun bootLogFile(filesDir: File): File = File(logsDir(filesDir), BOOT_LOG_FILE_NAME)

    fun startLaunchSession(
        filesDir: File,
        gameName: String,
        fastCpuEnabled: Boolean,
        appVersion: String = defaultAppVersion(),
        deviceName: String = defaultDeviceName(),
        androidVersion: String = defaultAndroidVersion(),
        nowMs: Long = System.currentTimeMillis(),
    ): LaunchSession {
        synchronized(fileLock) {
            val dir = logsDir(filesDir)
            val baseId = "$LAUNCH_PREFIX${formatFileTimestamp(nowMs)}"
            var id = baseId
            var suffix = 1
            while (File(dir, "$id.log").exists() || File(dir, "$id.meta").exists()) {
                id = "${baseId}_$suffix"
                suffix++
            }
            val session = LaunchSession(
                id = id,
                logFile = File(dir, "$id.log"),
                metaFile = File(dir, "$id.meta"),
                exitFile = File(dir, "$id.exit"),
            )
            val cpuSettings = if (fastCpuEnabled) {
                "Recompiler / fastmem: MMap"
            } else {
                "CachedInterpreter / fastmem: Disabled"
            }
            val meta = LaunchMeta(
                launchTimeMs = nowMs,
                launchTimeStr = formatDisplayTimestamp(nowMs),
                appVersion = appVersion.ifBlank { "(unknown)" },
                deviceName = deviceName.ifBlank { "(unknown)" },
                androidVersion = androidVersion.ifBlank { "(unknown)" },
                cpuSettings = cpuSettings,
                gameName = gameName.ifBlank { "(unknown)" },
            )
            writeMeta(session.metaFile, meta)
            runCatching {
                if (!session.logFile.exists()) {
                    session.logFile.createNewFile()
                }
            }
            activeLaunchLogFile = session.logFile
            pruneOldLaunchSessionsLocked(dir, MAX_LAUNCH_SESSIONS)
            return session
        }
    }

    fun appendSessionError(
        filesDir: File,
        session: LaunchSession?,
        header: String,
        body: String,
        nowMs: Long = System.currentTimeMillis(),
    ) {
        val target = session?.logFile
        if (target == null) {
            appendEntry(filesDir, header, body, nowMs)
            return
        }
        val entry = buildString {
            appendLine("=== [${formatTimestamp(nowMs)}] $header ===")
            appendLine(body.trimEnd())
            appendLine()
        }
        synchronized(fileLock) {
            runCatching {
                target.appendText(entry, Charsets.UTF_8)
            }
        }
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
                    val target = activeLaunchLogFile
                    if (target != null) {
                        val entry = buildString {
                            appendLine("=== [${formatTimestamp(System.currentTimeMillis())}] $header ===")
                            appendLine(sw.toString().trimEnd())
                            appendLine()
                        }
                        synchronized(fileLock) {
                            target.appendText(entry, Charsets.UTF_8)
                        }
                    } else {
                        appendEntry(appContext.filesDir, header, sw.toString())
                    }
                }
                previous?.uncaughtException(thread, throwable)
            }
            uncaughtHandlerInstalled = true
        }
    }

    /**
     * Collects historical process exit reasons for main and :emulator processes (API 30+).
     * Returns true if at least one new :emulator crash/ANR/low-memory kill was recorded.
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

            val traceBytes = readTraceBytesSafely(info)
            val exitText = formatExitInfo(
                reason = info.reason,
                processName = info.processName,
                pid = info.pid,
                status = info.status,
                timestampMs = info.timestamp,
                description = info.description,
                traceBytes = traceBytes,
            )

            synchronized(fileLock) {
                val targetSession = findTargetSessionForExitLocked(logsDir(filesDir), info.timestamp)
                if (targetSession != null) {
                    runCatching {
                        targetSession.exitFile.writeText(exitText, Charsets.UTF_8)
                    }
                } else {
                    val fallback = startLaunchSession(
                        filesDir = filesDir,
                        gameName = "(起動記録なし)",
                        fastCpuEnabled = false,
                        nowMs = info.timestamp,
                    )
                    runCatching {
                        fallback.exitFile.writeText(exitText, Charsets.UTF_8)
                    }
                }
            }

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

    fun formatExitInfo(
        reason: Int,
        processName: String,
        pid: Int,
        status: Int,
        timestampMs: Long,
        description: String?,
        traceBytes: ByteArray?,
    ): String {
        val reasonJa = reasonToJapanese(reason)
        val reasonLabel = reasonToLabel(reason)
        val timeStr = formatTimestamp(timestampMs)
        val desc = description?.trim().orEmpty().ifBlank { "(none)" }
        val tombstoneSummary = if (traceBytes != null && traceBytes.isNotEmpty()) {
            extractTombstoneSummary(traceBytes, MAX_TOMBSTONE_BACKTRACE_LINES)
        } else {
            ""
        }

        return buildString {
            appendLine("終了理由: $reasonJa")
            appendLine("プロセス: $processName (pid=$pid, reason=$reasonLabel(${reason}), status=$status)")
            appendLine("終了時刻: $timeStr")
            appendLine("説明: $desc")
            if (tombstoneSummary.isNotBlank()) {
                appendLine("--- tombstone / trace ---")
                appendLine(tombstoneSummary.trimEnd())
            } else if (reason == ApplicationExitInfo.REASON_CRASH_NATIVE) {
                appendLine("tombstone: (取得できませんでした)")
            }
        }.trimEnd()
    }

    fun extractTombstoneSummary(
        traceBytes: ByteArray,
        maxBacktraceLines: Int = MAX_TOMBSTONE_BACKTRACE_LINES,
    ): String {
        if (traceBytes.isEmpty()) return ""
        if (isLikelyBinaryTrace(traceBytes)) {
            return extractBinaryTombstoneSummary(traceBytes)
        }
        val text = String(traceBytes, Charsets.UTF_8)
        val lines = text.lineSequence().map { it.trimEnd('\r') }.toList()
        val isNativeTombstone = lines.any {
            it.startsWith("*** *** ***") ||
                it.startsWith("signal ") ||
                it.contains("fault addr") ||
                it.trim() == "backtrace:"
        }
        if (!isNativeTombstone) {
            val head = lines.take(45)
            return buildString {
                head.forEach { appendLine(it) }
                if (lines.size > head.size) {
                    appendLine("... (全 ${lines.size} 行中 先頭 ${head.size} 行を表示)")
                }
            }.trimEnd()
        }

        val out = mutableListOf<String>()
        var inBacktrace = false
        var backtraceCount = 0
        var backtraceTruncated = false

        for (line in lines) {
            val trimmed = line.trim()
            if (!inBacktrace) {
                val keepHeader = trimmed.startsWith("*** ***") ||
                    trimmed.startsWith("Build fingerprint:") ||
                    trimmed.startsWith("Revision:") ||
                    trimmed.startsWith("ABI:") ||
                    trimmed.startsWith("Timestamp:") ||
                    trimmed.startsWith("pid:") ||
                    trimmed.startsWith("Cmdline:") ||
                    trimmed.startsWith("signal ") ||
                    trimmed.contains("fault addr") ||
                    trimmed.startsWith("Abort message:") ||
                    trimmed.startsWith("Cause:")
                if (keepHeader) {
                    out.add(line)
                } else if (trimmed == "backtrace:") {
                    inBacktrace = true
                    out.add(line)
                }
            } else {
                if (trimmed.startsWith("#")) {
                    if (backtraceCount < maxBacktraceLines) {
                        out.add(line)
                        backtraceCount++
                    } else {
                        backtraceTruncated = true
                        break
                    }
                } else if (trimmed.isEmpty() && backtraceCount > 0) {
                    break
                } else if (backtraceCount == 0 && trimmed.isNotEmpty()) {
                    out.add(line)
                }
            }
        }
        if (backtraceTruncated) {
            out.add("... (backtrace 上位 $maxBacktraceLines 行まで表示)")
        }
        if (out.isEmpty()) {
            return lines.take(40).joinToString("\n")
        }
        return out.joinToString("\n")
    }

    private fun isLikelyBinaryTrace(bytes: ByteArray): Boolean {
        val sampleLen = minOf(bytes.size, 512)
        var nonPrintable = 0
        for (i in 0 until sampleLen) {
            val b = bytes[i].toInt() and 0xFF
            if (b == 0) return true
            if (b < 0x20 && b != 0x0A && b != 0x0D && b != 0x09) {
                nonPrintable++
            }
        }
        return nonPrintable * 10 > sampleLen
    }

    private fun extractBinaryTombstoneSummary(bytes: ByteArray): String {
        val strings = mutableListOf<String>()
        val sb = StringBuilder()
        for (raw in bytes) {
            val b = raw.toInt() and 0xFF
            if (b in 0x20..0x7E) {
                sb.append(b.toChar())
            } else {
                if (sb.length >= 4) {
                    strings.add(sb.toString())
                }
                sb.setLength(0)
            }
        }
        if (sb.length >= 4) {
            strings.add(sb.toString())
        }

        val interesting = strings.filter { s ->
            val lower = s.lowercase(Locale.US)
            "sig" in lower ||
                "fault" in lower ||
                "abort" in lower ||
                "duckstation" in lower ||
                ".so" in lower ||
                "arm64" in lower ||
                "aarch64" in lower ||
                "backtrace" in lower ||
                "0x" in lower ||
                "build" in lower
        }.distinct().take(35)

        return if (interesting.isNotEmpty()) {
            "(バイナリ tombstone から主要情報を抽出)\n" + interesting.joinToString("\n")
        } else {
            "(バイナリ tombstone: ${bytes.size} bytes)"
        }
    }

    fun isCrashReason(reason: Int): Boolean {
        return when (reason) {
            ApplicationExitInfo.REASON_CRASH,
            ApplicationExitInfo.REASON_CRASH_NATIVE,
            ApplicationExitInfo.REASON_ANR,
            ApplicationExitInfo.REASON_LOW_MEMORY,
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

    fun reasonToJapanese(reason: Int): String = when (reason) {
        ApplicationExitInfo.REASON_CRASH_NATIVE -> "ネイティブクラッシュ (REASON_CRASH_NATIVE)"
        ApplicationExitInfo.REASON_CRASH -> "アプリクラッシュ (REASON_CRASH)"
        ApplicationExitInfo.REASON_ANR -> "ANR / 応答なし (REASON_ANR)"
        ApplicationExitInfo.REASON_LOW_MEMORY -> "低メモリによる強制終了 (REASON_LOW_MEMORY)"
        ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> "リソース過剰使用による強制終了 (REASON_EXCESSIVE_RESOURCE_USAGE)"
        ApplicationExitInfo.REASON_INITIALIZATION_FAILURE -> "初期化失敗 (REASON_INITIALIZATION_FAILURE)"
        else -> reasonToLabel(reason)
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

    fun extractLastBootStage(logText: String): String {
        val lastLine = logText.lineSequence()
            .filter { it.contains("[BootStage]") }
            .lastOrNull()
            ?: return "(未到達)"
        val idx = lastLine.indexOf("[BootStage]")
        return if (idx >= 0) lastLine.substring(idx).trim() else lastLine.trim()
    }

    fun extractDiscImageLayout(logText: String): String {
        val lines = logText.lineSequence()
            .mapNotNull { line ->
                val infoIdx = line.indexOf("[CDImageInfo]")
                if (infoIdx >= 0) {
                    return@mapNotNull line.substring(infoIdx + "[CDImageInfo]".length).trim()
                }
                val warnIdx = line.indexOf("[CDImageWarn]")
                if (warnIdx >= 0) {
                    return@mapNotNull "[警告] " + line.substring(warnIdx + "[CDImageWarn]".length).trim()
                }
                null
            }
            .distinct()
            .take(40)
            .toList()
        return lines.joinToString("\n")
    }

    fun listLaunchSessions(filesDir: File): List<LaunchSession> {
        val dir = File(filesDir, LOG_DIR_NAME)
        if (!dir.isDirectory) return emptyList()
        val ids = dir.listFiles()
            ?.mapNotNull { file ->
                val name = file.name
                if (!name.startsWith(LAUNCH_PREFIX)) return@mapNotNull null
                when {
                    name.endsWith(".log") -> name.removeSuffix(".log")
                    name.endsWith(".meta") -> name.removeSuffix(".meta")
                    name.endsWith(".exit") -> name.removeSuffix(".exit")
                    else -> null
                }
            }
            ?.distinct()
            ?.sortedDescending()
            ?: return emptyList()
        return ids.map { id ->
            LaunchSession(
                id = id,
                logFile = File(dir, "$id.log"),
                metaFile = File(dir, "$id.meta"),
                exitFile = File(dir, "$id.exit"),
            )
        }
    }

    fun readLatestSummary(filesDir: File, maxLines: Int = MAX_DISPLAY_LOG_LINES): String {
        synchronized(fileLock) {
            val sessions = listLaunchSessions(filesDir)
            if (sessions.isEmpty()) {
                val legacy = readLegacyLogIfAny(filesDir)
                if (legacy.isBlank()) {
                    return "クラッシュ記録はありません。"
                }
                val lines = legacy.lines()
                return if (lines.size <= maxLines) {
                    legacy
                } else {
                    "…（全 ${lines.size} 行中 最新 $maxLines 行を表示）\n" +
                        lines.takeLast(maxLines).joinToString("\n")
                }
            }

            val latest = sessions.first()
            val formattedLatest = formatSessionForOutput(latest, maxLogLines = maxLines, forCopy = false)
            if (sessions.size <= 1) {
                return formattedLatest
            }

            val olderSummaries = sessions.drop(1).map { session ->
                val meta = readMeta(session.metaFile)
                val logText = readTextSafely(session.logFile)
                val exitText = readTextSafely(session.exitFile)
                val exitFirstLine = exitText.lineSequence().firstOrNull { it.isNotBlank() } ?: "正常終了/終了情報なし"
                val time = meta?.launchTimeStr ?: session.id.removePrefix(LAUNCH_PREFIX)
                val game = meta?.gameName ?: "(不明)"
                val stage = extractLastBootStage(logText)
                "- [$time] $game | $exitFirstLine | $stage"
            }

            return buildString {
                appendLine(formattedLatest)
                appendLine()
                appendLine("--- 過去の起動記録（最新 ${sessions.size} 件中） ---")
                olderSummaries.forEach { appendLine(it) }
            }.trimEnd()
        }
    }

    fun readLatestForCopy(filesDir: File, maxTailLines: Int = MAX_COPY_LOG_LINES): String {
        synchronized(fileLock) {
            val sessions = listLaunchSessions(filesDir)
            if (sessions.isEmpty()) {
                return readLegacyLogIfAny(filesDir)
            }
            return formatSessionForOutput(sessions.first(), maxLogLines = maxTailLines, forCopy = true)
        }
    }

    fun readFullLog(filesDir: File): String = readLatestForCopy(filesDir)

    fun clearAllLogs(filesDir: File) {
        synchronized(fileLock) {
            activeLaunchLogFile = null
            val dir = File(filesDir, LOG_DIR_NAME)
            if (dir.isDirectory) {
                dir.listFiles()?.forEach { file ->
                    if (file.isFile && (file.name.startsWith(LAUNCH_PREFIX) ||
                            file.name == LOG_FILE_NAME ||
                            file.name == BOOT_LOG_FILE_NAME)
                    ) {
                        runCatching { file.delete() }
                    }
                }
            }
        }
    }

    private fun formatSessionForOutput(
        session: LaunchSession,
        maxLogLines: Int,
        forCopy: Boolean,
    ): String {
        val meta = readMeta(session.metaFile)
        val logText = readTextSafely(session.logFile).trimEnd()
        val exitText = readTextSafely(session.exitFile).trimEnd()
        val lastBootStage = extractLastBootStage(logText)
        val discLayout = extractDiscImageLayout(logText)

        return buildString {
            appendLine("=== 最新の起動記録 ===")
            if (meta != null) {
                appendLine("アプリバージョン: ${meta.appVersion}")
                appendLine("起動日時: ${meta.launchTimeStr}")
                appendLine("端末名: ${meta.deviceName}")
                appendLine("Androidバージョン: ${meta.androidVersion}")
                appendLine("CPU設定: ${meta.cpuSettings}")
                appendLine("起動したゲーム名: ${meta.gameName}")
            } else {
                appendLine("起動ID: ${session.id}")
            }
            appendLine("最後のBootStage: $lastBootStage")

            if (discLayout.isNotBlank()) {
                appendLine()
                appendLine("--- CD イメージの構成 ---")
                appendLine(discLayout)
            }

            if (exitText.isNotBlank()) {
                appendLine()
                appendLine("--- プロセス終了情報 ---")
                appendLine(exitText)
            }

            appendLine()
            appendLine("--- ネイティブログ ---")
            if (logText.isBlank()) {
                appendLine("(ログはまだありません)")
            } else {
                val lines = logText.lines()
                if (lines.size <= maxLogLines) {
                    appendLine(logText)
                } else {
                    if (forCopy) {
                        appendLine("…（長すぎるため見出し・tombstone・末尾 $maxLogLines 行のみコピー: 全 ${lines.size} 行）")
                    } else {
                        appendLine("…（全 ${lines.size} 行中 末尾 $maxLogLines 行を表示）")
                    }
                    appendLine(lines.takeLast(maxLogLines).joinToString("\n"))
                }
            }
        }.trimEnd()
    }

    private fun readLegacyLogIfAny(filesDir: File): String {
        val file = File(File(filesDir, LOG_DIR_NAME), LOG_FILE_NAME)
        val bootFile = File(File(filesDir, LOG_DIR_NAME), BOOT_LOG_FILE_NAME)
        val mainText = if (file.isFile) runCatching { file.readText(Charsets.UTF_8) }.getOrDefault("") else ""
        val bootText = if (bootFile.isFile) runCatching { bootFile.readText(Charsets.UTF_8) }.getOrDefault("").trim() else ""
        return if (bootText.isNotEmpty() && !mainText.contains("[BootStage]")) {
            "--- [BootStage] 最新起動ログ ---\n$bootText\n\n$mainText".trim()
        } else {
            mainText.trim()
        }
    }

    private fun findTargetSessionForExitLocked(dir: File, exitTimestampMs: Long): LaunchSession? {
        val sessions = listLaunchSessions(dir.parentFile?.parentFile ?: return null)
        if (sessions.isEmpty()) return null
        // sessions are sorted newest-first; pick the newest session whose launchTimeMs <= exitTimestampMs.
        val matched = sessions.firstOrNull { session ->
            val meta = readMeta(session.metaFile)
            meta != null && meta.launchTimeMs <= exitTimestampMs
        }
        return matched ?: sessions.first()
    }

    private fun pruneOldLaunchSessionsLocked(dir: File, keepCount: Int) {
        val files = dir.listFiles() ?: return
        val ids = files.mapNotNull { f ->
            val n = f.name
            if (!n.startsWith(LAUNCH_PREFIX)) return@mapNotNull null
            when {
                n.endsWith(".log") -> n.removeSuffix(".log")
                n.endsWith(".meta") -> n.removeSuffix(".meta")
                n.endsWith(".exit") -> n.removeSuffix(".exit")
                else -> null
            }
        }.distinct().sortedDescending()

        if (ids.size <= keepCount) return
        for (oldId in ids.drop(keepCount)) {
            runCatching { File(dir, "$oldId.log").delete() }
            runCatching { File(dir, "$oldId.meta").delete() }
            runCatching { File(dir, "$oldId.exit").delete() }
        }
    }

    private fun writeMeta(metaFile: File, meta: LaunchMeta) {
        val content = buildString {
            appendLine("launchTimeMs=${meta.launchTimeMs}")
            appendLine("launchTimeStr=${meta.launchTimeStr}")
            appendLine("appVersion=${meta.appVersion}")
            appendLine("deviceName=${meta.deviceName}")
            appendLine("androidVersion=${meta.androidVersion}")
            appendLine("cpuSettings=${meta.cpuSettings}")
            appendLine("gameName=${meta.gameName}")
        }
        runCatching {
            metaFile.writeText(content, Charsets.UTF_8)
        }
    }

    private fun readMeta(metaFile: File): LaunchMeta? {
        if (!metaFile.isFile) return null
        val map = runCatching {
            metaFile.readLines(Charsets.UTF_8)
                .mapNotNull { line ->
                    val idx = line.indexOf('=')
                    if (idx <= 0) null else line.substring(0, idx) to line.substring(idx + 1)
                }
                .toMap()
        }.getOrNull() ?: return null
        return LaunchMeta(
            launchTimeMs = map["launchTimeMs"]?.toLongOrNull() ?: 0L,
            launchTimeStr = map["launchTimeStr"].orEmpty(),
            appVersion = map["appVersion"].orEmpty(),
            deviceName = map["deviceName"].orEmpty(),
            androidVersion = map["androidVersion"].orEmpty(),
            cpuSettings = map["cpuSettings"].orEmpty(),
            gameName = map["gameName"].orEmpty(),
        )
    }

    private fun readTextSafely(file: File): String {
        if (!file.isFile) return ""
        return runCatching { file.readText(Charsets.UTF_8) }.getOrDefault("")
    }

    private fun readTraceBytesSafely(info: ApplicationExitInfo): ByteArray? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        return runCatching {
            info.traceInputStream?.use { input ->
                val buf = ByteArray(MAX_TRACE_BYTES)
                var total = 0
                while (total < buf.size) {
                    val read = input.read(buf, total, buf.size - total)
                    if (read <= 0) break
                    total += read
                }
                if (total == 0) null else buf.copyOf(total)
            }
        }.getOrNull()
    }

    private fun defaultAppVersion(): String = "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})"

    private fun defaultDeviceName(): String {
        val manufacturer = Build.MANUFACTURER?.trim().orEmpty()
        val model = Build.MODEL?.trim().orEmpty()
        val device = Build.DEVICE?.trim().orEmpty()
        val base = if (manufacturer.isNotEmpty() && !model.startsWith(manufacturer, ignoreCase = true)) {
            "$manufacturer $model"
        } else {
            model.ifEmpty { manufacturer }
        }
        return if (device.isNotEmpty() && !base.contains(device, ignoreCase = true)) {
            "$base ($device)".trim()
        } else {
            base.ifEmpty { "Unknown Device" }
        }
    }

    private fun defaultAndroidVersion(): String {
        val release = Build.VERSION.RELEASE?.trim().orEmpty().ifEmpty { "Unknown" }
        return "Android $release (API ${Build.VERSION.SDK_INT})"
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

    private fun formatDisplayTimestamp(ms: Long): String {
        val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
        return fmt.format(Date(ms))
    }

    private fun formatFileTimestamp(ms: Long): String {
        val fmt = SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US)
        return fmt.format(Date(ms))
    }
}
