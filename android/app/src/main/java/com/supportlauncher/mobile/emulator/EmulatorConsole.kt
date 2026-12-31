package com.supportlauncher.mobile.emulator

import java.io.File

enum class EmulatorConsole(
    val id: String,
    val displayName: String,
    val coreSoName: String,
    val romExtensions: Set<String>,
) {
    FC(
        id = "fc",
        displayName = "FC (ファミコン)",
        coreSoName = "libfceumm_libretro_android.so",
        romExtensions = setOf("nes", "fds", "unf", "unif"),
    ),
    SFC(
        id = "sfc",
        displayName = "SFC (スーパーファミコン)",
        coreSoName = "libsnes9x_libretro_android.so",
        romExtensions = setOf("sfc", "smc", "fig", "swc", "bs"),
    ),
    PS(
        id = "ps",
        displayName = "PS (プレイステーション)",
        coreSoName = "libduckstation_android.so",
        romExtensions = setOf("cue", "chd", "iso", "m3u"),
    );

    companion object {
        fun fromId(id: String?): EmulatorConsole? = when (id?.trim()?.lowercase()) {
            "fc" -> FC
            "sfc" -> SFC
            "ps" -> PS
            else -> null
        }

        fun fromFileName(fileName: String): EmulatorConsole? {
            val ext = fileName.substringAfterLast('.', "").lowercase()
            return entries.firstOrNull { ext in it.romExtensions }
        }
    }
}

object EmulatorPaths {
    private const val ROOT_DIR = "emulator"
    private const val ROMS_DIR = "roms"
    private const val BOXARTS_DIR = "boxarts"
    private const val SAVES_DIR = "saves"
    private const val SAVE_SYNC_BACKUP_DIR = "save_sync_backup"
    private const val STATES_DIR = "states"
    private const val SYSTEM_DIR = "system"
    private const val TMP_DIR = "tmp"
    private const val MARKER_FILE = ".pack_sha256"

    fun rootDir(filesDir: File): File = File(filesDir, ROOT_DIR)

    fun romsDir(filesDir: File, console: EmulatorConsole): File =
        File(File(rootDir(filesDir), ROMS_DIR), console.id)

    fun boxartsRootDir(filesDir: File): File = File(rootDir(filesDir), BOXARTS_DIR)

    fun boxartsDir(filesDir: File, console: EmulatorConsole): File =
        File(boxartsRootDir(filesDir), console.id)

    fun savesDir(filesDir: File, console: EmulatorConsole): File =
        File(File(rootDir(filesDir), SAVES_DIR), console.id)

    fun saveSyncBackupDir(filesDir: File): File =
        File(rootDir(filesDir), SAVE_SYNC_BACKUP_DIR)

    fun statesDir(filesDir: File, console: EmulatorConsole): File =
        File(File(rootDir(filesDir), STATES_DIR), console.id)

    fun systemDir(filesDir: File): File = File(rootDir(filesDir), SYSTEM_DIR)

    fun psBiosDir(filesDir: File): File = File(systemDir(filesDir), "ps")

    fun duckstationHomeDir(filesDir: File): File = File(rootDir(filesDir), "duckstation_home")

    fun duckstationResourcesDir(filesDir: File): File = File(duckstationHomeDir(filesDir), "resources")

    fun tempDir(filesDir: File): File = File(rootDir(filesDir), TMP_DIR)

    fun romMarkerFile(filesDir: File, console: EmulatorConsole): File =
        File(romsDir(filesDir, console), MARKER_FILE)

    fun boxartMarkerFile(filesDir: File, console: EmulatorConsole): File =
        File(boxartsDir(filesDir, console), MARKER_FILE)

    fun sramFile(filesDir: File, console: EmulatorConsole, romFileName: String): File {
        val stem = romFileName.substringBeforeLast('.')
        return File(savesDir(filesDir, console), "$stem.srm")
    }

    fun stateFile(filesDir: File, console: EmulatorConsole, romFileName: String, slot: Int): File {
        val stem = romFileName.substringBeforeLast('.')
        return File(statesDir(filesDir, console), "$stem.slot$slot.state")
    }

    fun boxartFile(filesDir: File, console: EmulatorConsole, romFileName: String): File? {
        val dir = boxartsDir(filesDir, console)
        if (!dir.isDirectory) return null
        val stem = romFileName.substringBeforeLast('.')
        val jpg = File(dir, "$stem.jpg")
        if (jpg.isFile) return jpg
        val png = File(dir, "$stem.png")
        if (png.isFile) return png
        return null
    }
}
