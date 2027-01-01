package com.supportlauncher.mobile.emulator

object PsMenuLogic {
    const val STATE_SLOT_COUNT = 3

    fun nextSpeedMultiplier(currentSpeed: Int): Int = when (currentSpeed) {
        1 -> 2
        2 -> 3
        else -> 1
    }

    fun buildStateFileName(serial: String?, romFileName: String, slot: Int): String {
        require(slot in 1..10) { "Invalid save state slot: $slot" }
        val cleanSerial = serial?.trim()?.takeIf { it.isNotEmpty() }
        if (cleanSerial != null) {
            return "${sanitizeFileNamePart(cleanSerial)}_$slot.sav"
        }
        val stem = romFileName.substringBeforeLast('.').trim().ifEmpty { "savestate" }
        return "${sanitizeFileNamePart(stem)}_$slot.sav"
    }

    fun sanitizeFileNamePart(name: String): String {
        return name.replace(Regex("[\\\\/:*?\"<>|]"), "_")
    }

    fun parseM3uDiscEntries(m3uContent: String): List<String> {
        return m3uContent
            .lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("#") }
            .toList()
    }

    fun formatDiscListLabels(discTitles: List<String>, currentIndex: Int): List<String> {
        return discTitles.mapIndexed { idx, rawTitle ->
            val clean = rawTitle
                .substringAfterLast('/')
                .substringAfterLast('\\')
                .trim()
                .ifEmpty { "ディスク ${idx + 1}" }
            val prefix = "ディスク ${idx + 1}: $clean"
            if (idx == currentIndex) "$prefix [挿入中]" else prefix
        }
    }

    fun formatDiscMenuLabel(discCount: Int, currentIndex: Int): String {
        if (discCount <= 1) return "ディスク交換 (単一ディスク)"
        val clamped = currentIndex.coerceIn(0, discCount - 1)
        return "ディスク交換 (現在: ディスク ${clamped + 1}/$discCount)"
    }

    fun formatPauseMenuLabel(isPaused: Boolean): String = if (isPaused) "再開" else "一時停止"
}
