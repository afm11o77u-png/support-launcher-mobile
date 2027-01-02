package com.supportlauncher.mobile.emulator

import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Color
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.view.Gravity
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.ArrayAdapter
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import com.google.android.material.button.MaterialButton
import com.supportlauncher.mobile.data.SecurePrefs
import com.supportlauncher.mobile.sync.EmulatorSaveSyncLogic
import com.supportlauncher.mobile.sync.EmulatorSaveSyncManager
import com.supportlauncher.mobile.sync.SaveSyncTriggerReceiver
import com.swordfish.libretrodroid.GLRetroView
import com.swordfish.libretrodroid.GLRetroViewData
import com.swordfish.libretrodroid.ShaderConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class EmulatorActivity : AppCompatActivity() {

    private lateinit var console: EmulatorConsole
    private lateinit var romFileName: String
    private lateinit var romFile: File
    private lateinit var sramFile: File
    private lateinit var prefs: EmulatorPrefs

    private lateinit var rootLayout: FrameLayout
    private lateinit var retroHost: FrameLayout
    private lateinit var retroView: GLRetroView
    private var mesenSurfaceView: Mesen2SurfaceView? = null
    private var duckSurfaceView: DuckStationSurfaceView? = null
    private var tvFpsOverlay: TextView? = null
    private lateinit var virtualController: VirtualControllerView
    private lateinit var topControls: LinearLayout
    private lateinit var btnSpeed: MaterialButton
    private lateinit var btnMenu: MaterialButton

    private var useMesen2 = false
    private var useDuckStation = false
    private var mesenShowFps = false
    private var psShowFps = true
    private var psFastCpuEnabled = false
    private var psLrLatchEnabled = EmulatorPrefs.DEFAULT_PS_LR_LATCH_ENABLED
    private var psRendererMode = PsRendererLogic.RENDERER_HARDWARE
    private var psResolutionScale = PsRendererLogic.DEFAULT_RESOLUTION_SCALE
    private var psPgxpEnabled = PsRendererLogic.DEFAULT_PGXP_ENABLED
    private var psTextureFilter = PsRendererLogic.DEFAULT_TEXTURE_FILTER
    private var psTrueColorEnabled = PsRendererLogic.DEFAULT_TRUE_COLOR_ENABLED
    private var psWidescreenHackEnabled = PsRendererLogic.DEFAULT_WIDESCREEN_HACK_ENABLED
    private var psAspectRatio = PsRendererLogic.DEFAULT_ASPECT_RATIO
    private var isPsPaused = false
    private var sfcRunAheadFrames = EmulatorPrefs.RUN_AHEAD_OFF
    private var currentSpeed = 1
    private var virtualPadVisible = true
    private var externalGamepadDetected = false
    private var activeAxisDpadKeys = emptySet<Int>()
    private var activeHatDpadKeys = emptySet<Int>()
    private var isExiting = false
    private var launchSramSha256: String? = null
    private val fpsHandler = Handler(Looper.getMainLooper())
    private val fpsUpdateRunnable = object : Runnable {
        override fun run() {
            if (!isFinishing && !isDestroyed && ((useMesen2 && mesenShowFps) || (useDuckStation && psShowFps))) {
                if (useDuckStation) {
                    val fps = DuckStationNative.nativeGetActualFps()
                    val speed = DuckStationNative.nativeGetEmulationSpeed()
                    tvFpsOverlay?.text = PsRendererLogic.formatFpsAndSpeedOverlay(fps, speed)
                } else {
                    val fps = Mesen2Native.nativeGetActualFps()
                    tvFpsOverlay?.text = String.format(Locale.US, "%.1f fps", fps)
                }
                fpsHandler.postDelayed(this, 500L)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        PsCrashLogger.installUncaughtExceptionHandler(applicationContext)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        val consoleId = intent.getStringExtra(EXTRA_CONSOLE)
        val fileName = intent.getStringExtra(EXTRA_ROM_FILE_NAME)
        val parsedConsole = EmulatorConsole.fromId(consoleId)
        if (parsedConsole == null || fileName.isNullOrBlank()) {
            Toast.makeText(this, "ゲーム情報が不正です。", Toast.LENGTH_SHORT).show()
            finish()
            return
        }

        console = parsedConsole
        romFileName = fileName
        romFile = File(EmulatorPaths.romsDir(filesDir, console), romFileName)
        if (!romFile.isFile) {
            Toast.makeText(this, "ROM ファイルが見つかりません。", Toast.LENGTH_SHORT).show()
            finish()
            return
        }

        prefs = EmulatorPrefs(this)
        val requestedFcEngine = EmulatorPrefs.normalizeFcEmulatorEngine(
            intent.getStringExtra(EXTRA_FC_EMULATOR_ENGINE) ?: prefs.fcEmulatorEngine,
        )
        useMesen2 = console == EmulatorConsole.FC && requestedFcEngine == EmulatorPrefs.ENGINE_MESEN2
        useDuckStation = console == EmulatorConsole.PS
        mesenShowFps = intent.getBooleanExtra(EXTRA_MESEN_SHOW_FPS, prefs.mesenShowFps)
        psShowFps = intent.getBooleanExtra(EXTRA_PS_SHOW_FPS, prefs.psShowFps)
        psFastCpuEnabled = intent.getBooleanExtra(EXTRA_PS_FAST_CPU_ENABLED, prefs.psFastCpuEnabled)
        psLrLatchEnabled = intent.getBooleanExtra(EXTRA_PS_LR_LATCH_ENABLED, prefs.psLrLatchEnabled)
        psRendererMode = PsRendererLogic.normalizeRendererMode(
            intent.getStringExtra(EXTRA_PS_RENDERER_MODE) ?: prefs.psRendererMode,
        )
        psResolutionScale = PsRendererLogic.normalizeResolutionScale(
            intent.getIntExtra(EXTRA_PS_RESOLUTION_SCALE, prefs.psResolutionScale),
        )
        psPgxpEnabled = intent.getBooleanExtra(EXTRA_PS_PGXP_ENABLED, prefs.psPgxpEnabled)
        psTextureFilter = PsRendererLogic.normalizeTextureFilter(
            intent.getStringExtra(EXTRA_PS_TEXTURE_FILTER) ?: prefs.psTextureFilter,
        )
        psTrueColorEnabled = intent.getBooleanExtra(EXTRA_PS_TRUE_COLOR_ENABLED, prefs.psTrueColorEnabled)
        psWidescreenHackEnabled = intent.getBooleanExtra(EXTRA_PS_WIDESCREEN_HACK_ENABLED, prefs.psWidescreenHackEnabled)
        psAspectRatio = PsRendererLogic.normalizeAspectRatio(
            intent.getStringExtra(EXTRA_PS_ASPECT_RATIO) ?: prefs.psAspectRatio,
        )
        sfcRunAheadFrames = if (console == EmulatorConsole.SFC) {
            EmulatorPrefs.normalizeSfcRunAheadFrames(
                intent.getIntExtra(EXTRA_SFC_RUN_AHEAD_FRAMES, prefs.sfcRunAheadFrames),
            ).also { prefs.sfcRunAheadFrames = it }
        } else {
            EmulatorPrefs.RUN_AHEAD_OFF
        }
        virtualPadVisible = prefs.virtualControllerEnabled
        EmulatorPaths.savesDir(filesDir, console).mkdirs()
        EmulatorPaths.statesDir(filesDir, console).mkdirs()
        val systemDir = EmulatorPaths.systemDir(filesDir).apply { mkdirs() }
        sramFile = EmulatorPaths.sramFile(filesDir, console, romFileName)

        setupLayout()
        applyOrientationLayout(resources.configuration.orientation)
        applyImmersiveSystemBars()

        if (useMesen2) {
            setupMesen2View()
        } else if (useDuckStation) {
            setupDuckStationView()
        } else {
            val coreFile = File(applicationInfo.nativeLibraryDir, console.coreSoName)
            if (!coreFile.isFile) {
                Toast.makeText(this, "エミュレーターコア (${console.coreSoName}) が見つかりません。", Toast.LENGTH_LONG).show()
                finish()
                return
            }

            val securePrefs = SecurePrefs(this)
            if (securePrefs.isSignedIn() && EmulatorSaveSyncLogic.isSyncableRom(console, romFileName)) {
                lifecycleScope.launch {
                    val syncOutcome = withTimeoutOrNull(PRE_LAUNCH_SYNC_TIMEOUT_MS) {
                        withContext(Dispatchers.IO) {
                            runCatching {
                                EmulatorSaveSyncManager.create(
                                    context = this@EmulatorActivity,
                                    filesDir = filesDir,
                                    prefs = securePrefs,
                                    persistRefreshedToken = false,
                                    timeoutSeconds = 5L,
                                ).syncBeforeLaunch(console, romFileName, sramFile)
                            }
                        }
                    }
                    when {
                        syncOutcome == null -> {
                            android.util.Log.w(
                                "SaveSync",
                                "Pre-launch download timed out (${PRE_LAUNCH_SYNC_TIMEOUT_MS}ms): ${console.id}/$romFileName",
                            )
                            securePrefs.recordSaveSyncFailure("セーブ同期: 失敗 (起動前ダウンロードがタイムアウト)")
                        }
                        syncOutcome.isFailure -> {
                            val err = syncOutcome.exceptionOrNull()
                            if (err is com.supportlauncher.mobile.drive.DriveApiException) {
                                android.util.Log.e(
                                    "SaveSync",
                                    "Pre-launch download failed: ${console.id}/$romFileName status=${err.status} body=${err.responseBody}",
                                    err,
                                )
                            } else {
                                android.util.Log.e(
                                    "SaveSync",
                                    "Pre-launch download failed: ${console.id}/$romFileName error=${err?.message}",
                                    err,
                                )
                            }
                            if (err != null) {
                                securePrefs.recordSaveSyncFailure(EmulatorSaveSyncLogic.formatSaveSyncError(err))
                            }
                        }
                        syncOutcome.getOrDefault(false) -> {
                            securePrefs.recordSaveSyncSuccess("↓1")
                        }
                    }
                    if (!isFinishing && !isDestroyed) {
                        setupRetroView(coreFile, systemDir)
                    }
                }
            } else {
                setupRetroView(coreFile, systemDir)
            }
        }

        onBackPressedDispatcher.addCallback(
            this,
            object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() {
                    showEmulatorMenu()
                }
            },
        )
    }

    private fun setupLayout() {
        rootLayout = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
        }
        retroHost = FrameLayout(this).apply {
            setBackgroundColor(if (useMesen2 || useDuckStation) Color.TRANSPARENT else Color.BLACK)
            setOnClickListener {
                if (!virtualPadVisible) {
                    showEmulatorMenu()
                }
            }
        }
        virtualController = VirtualControllerView(this).apply {
            this.console = this@EmulatorActivity.console
            this.opacityPercent = prefs.touchOpacityPercent
            this.dpadMode = prefs.dpadMode
            this.scalePercent = prefs.touchScalePercent
            this.lrLatchEnabled = (this@EmulatorActivity.console == EmulatorConsole.PS) && psLrLatchEnabled
            visibility = if (virtualPadVisible) View.VISIBLE else View.GONE
            onKeyStateChanged = { keyCode, isDown ->
                sendEmulatorKeyEvent(keyCode, isDown, port = 0)
            }
        }

        val density = resources.displayMetrics.density
        topControls = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding((8 * density).toInt(), (8 * density).toInt(), (8 * density).toInt(), 0)
        }

        btnSpeed = MaterialButton(this).apply {
            text = "1x"
            textSize = 12f
            minWidth = 0
            minHeight = 0
            setPadding((12 * density).toInt(), (6 * density).toInt(), (12 * density).toInt(), (6 * density).toInt())
            setBackgroundColor(Color.argb(160, 22, 32, 29))
            setTextColor(Color.WHITE)
            visibility = View.VISIBLE
            setOnClickListener { cycleSpeed() }
        }
        btnMenu = MaterialButton(this).apply {
            text = "メニュー"
            textSize = 12f
            minWidth = 0
            minHeight = 0
            setPadding((12 * density).toInt(), (6 * density).toInt(), (12 * density).toInt(), (6 * density).toInt())
            setBackgroundColor(Color.argb(160, 22, 32, 29))
            setTextColor(Color.WHITE)
            setOnClickListener { showEmulatorMenu() }
        }

        val speedLp = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        ).apply { marginEnd = (8 * density).toInt() }
        topControls.addView(btnSpeed, speedLp)
        topControls.addView(btnMenu)

        rootLayout.addView(
            retroHost,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT),
        )
        rootLayout.addView(
            virtualController,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT),
        )
        rootLayout.addView(
            topControls,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.END,
            ),
        )

        if ((useMesen2 && mesenShowFps) || (useDuckStation && psShowFps)) {
            tvFpsOverlay = TextView(this).apply {
                text = if (useDuckStation) {
                    PsRendererLogic.formatFpsAndSpeedOverlay(0f, 0f)
                } else {
                    "0.0 fps"
                }
                textSize = if (useDuckStation) 10f else 12f
                setTextColor(Color.WHITE)
                setBackgroundColor(if (useDuckStation) Color.argb(110, 0, 0, 0) else Color.argb(160, 0, 0, 0))
                val padH = ((if (useDuckStation) 5 else 8) * density).toInt()
                val padV = ((if (useDuckStation) 2 else 4) * density).toInt()
                setPadding(padH, padV, padH, padV)
            }
            val fpsLp = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.START,
            ).apply {
                topMargin = ((if (useDuckStation) 4 else 8) * density).toInt()
                marginStart = ((if (useDuckStation) 4 else 8) * density).toInt()
            }
            rootLayout.addView(tvFpsOverlay, fpsLp)
        }

        setContentView(rootLayout)
        setupVirtualControllerInsets(density)
    }

    private fun setupVirtualControllerInsets(density: Float) {
        var insetLeft = 0f
        var insetTop = 0f
        var insetRight = 0f
        var insetBottom = 0f

        fun updateSafeInsets() {
            virtualController.safeInsets = VirtualControllerSafeInsets(
                left = insetLeft,
                top = insetTop,
                right = insetRight,
                bottom = insetBottom,
                topLeftReservedBottom = if (tvFpsOverlay?.visibility == View.VISIBLE) {
                    (tvFpsOverlay?.bottom ?: 0).toFloat()
                } else {
                    0f
                },
                topRightReservedBottom = if (topControls.visibility == View.VISIBLE) {
                    topControls.bottom.toFloat()
                } else {
                    0f
                },
            )
        }

        ViewCompat.setOnApplyWindowInsetsListener(virtualController) { _, windowInsets ->
            val cutout = windowInsets.getInsets(WindowInsetsCompat.Type.displayCutout())
            val gestures = windowInsets.getInsets(WindowInsetsCompat.Type.systemGestures())
            insetLeft = maxOf(
                if (cutout.left > 0) cutout.left + 8f * density else 0f,
                if (gestures.left > 0) gestures.left + 4f * density else 0f,
            )
            insetTop = if (cutout.top > 0) cutout.top + 8f * density else 0f
            insetRight = maxOf(
                if (cutout.right > 0) cutout.right + 8f * density else 0f,
                if (gestures.right > 0) gestures.right + 4f * density else 0f,
            )
            insetBottom = maxOf(
                if (cutout.bottom > 0) cutout.bottom + 8f * density else 0f,
                if (gestures.bottom > 0) gestures.bottom + 4f * density else 0f,
            )
            updateSafeInsets()
            windowInsets
        }

        topControls.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            updateSafeInsets()
        }
        tvFpsOverlay?.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            updateSafeInsets()
        }
        ViewCompat.requestApplyInsets(virtualController)
    }

    private fun setupMesen2View() {
        runCatching {
            Mesen2Native.ensureLoaded()
            val mesenHomeDir = File(EmulatorPaths.rootDir(filesDir), "mesen2_home").apply { mkdirs() }
            val mesenSaveDir = EmulatorPaths.savesDir(filesDir, console).apply { mkdirs() }
            check(Mesen2Native.nativeInit(mesenHomeDir.absolutePath, mesenSaveDir.absolutePath)) {
                "Mesen2 初期化に失敗しました"
            }

            val surfaceView = Mesen2SurfaceView(this)
            mesenSurfaceView = surfaceView
            lifecycle.addObserver(surfaceView)
            retroHost.addView(
                surfaceView,
                FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    Gravity.CENTER,
                ),
            )

            check(Mesen2Native.nativeLoadRom(romFile.absolutePath)) {
                "ROM の読み込みに失敗しました"
            }
            surfaceView.markRomLoaded()
            if (mesenShowFps) {
                fpsHandler.removeCallbacks(fpsUpdateRunnable)
                fpsHandler.post(fpsUpdateRunnable)
            }
        }.onFailure { err ->
            Toast.makeText(
                this,
                "Mesen2 起動エラー: ${err.message ?: "不明なエラー"}",
                Toast.LENGTH_LONG,
            ).show()
            finish()
        }
    }

    private fun setupDuckStationView() {
        val session = PsCrashLogger.startLaunchSession(
            filesDir = filesDir,
            gameName = romFileName,
            fastCpuEnabled = psFastCpuEnabled,
        )
        val logFile = session.logFile
        if (!PsBiosManager.hasAnyBios(filesDir)) {
            PsCrashLogger.appendSessionError(filesDir, session, "PS_BOOT_ERROR", "BIOS が見つかりません")
            AlertDialog.Builder(this)
                .setTitle("PS BIOS が見つかりません")
                .setMessage("PlayStation のゲームを起動するには BIOS ファイル（例: scph5500.bin / scph5501.bin / scph1001.bin など）が必要です。\n\n設定タブの「PS エミュレーター設定」にある「PS BIOS を取り込む」から BIOS ファイルを取り込んでください。")
                .setCancelable(false)
                .setPositiveButton("閉じる") { _, _ -> finish() }
                .show()
            return
        }

        runCatching {
            DuckStationNative.ensureLoaded()
            val homeDir = EmulatorPaths.duckstationHomeDir(filesDir).apply { mkdirs() }
            val biosDir = EmulatorPaths.psBiosDir(filesDir).apply { mkdirs() }
            val savesDir = EmulatorPaths.savesDir(filesDir, console).apply { mkdirs() }
            val statesDir = EmulatorPaths.statesDir(filesDir, console).apply { mkdirs() }
            val resourcesDir = PsBiosManager.ensureDuckStationResourcesCopied(this, filesDir)

            val rendererSelection = PsRendererLogic.resolveRendererSelection(psRendererMode)
            check(
                DuckStationNative.nativeInit(
                    homeDir.absolutePath,
                    biosDir.absolutePath,
                    savesDir.absolutePath,
                    statesDir.absolutePath,
                    resourcesDir.absolutePath,
                    logFile.absolutePath,
                    psFastCpuEnabled,
                    rendererSelection.useHardwareRenderer,
                    psResolutionScale,
                    psPgxpEnabled,
                    psTextureFilter,
                    psTrueColorEnabled,
                    psWidescreenHackEnabled,
                    PsRendererLogic.toDuckStationAspectRatioName(psAspectRatio),
                ),
            ) {
                DuckStationNative.nativeGetLastError().ifBlank { "DuckStation の初期化に失敗しました" }
            }

            val surfaceView = DuckStationSurfaceView(this).apply {
                setAspectRatio(psAspectRatio)
            }
            duckSurfaceView = surfaceView
            lifecycle.addObserver(surfaceView)
            surfaceView.setOnSurfaceReadyListener {
                if (isFinishing || isDestroyed) return@setOnSurfaceReadyListener
                runCatching {
                    check(DuckStationNative.nativeStart(romFile.absolutePath)) {
                        DuckStationNative.nativeGetLastError().ifBlank { "PS ゲームの起動に失敗しました" }
                    }
                    surfaceView.markRomLoaded()
                    val discTrackWarning = DuckStationNative.nativeGetDiscTrackWarning()
                    if (discTrackWarning.isNotBlank()) {
                        Toast.makeText(
                            this,
                            "ディスクのトラック情報が正しくない可能性があります（実データに合わせて自動補正して起動しました）",
                            Toast.LENGTH_LONG,
                        ).show()
                    }
                    val fallback = PsRendererLogic.evaluateBootFallback(
                        psRendererMode,
                        DuckStationNative.nativeGetRendererFallbackReason(),
                    )
                    if (fallback.didFallback) {
                        prefs.psRendererMode = fallback.nextPersistedMode
                        psRendererMode = fallback.nextPersistedMode
                        PsCrashLogger.appendSessionError(
                            filesDir,
                            session,
                            fallback.logHeader ?: "PS_RENDERER_FALLBACK",
                            fallback.logDetail ?: "",
                        )
                        Toast.makeText(
                            this,
                            "ハードウェア描画を初期化できなかったためソフトウェア描画に切り替えました",
                            Toast.LENGTH_LONG,
                        ).show()
                    }
                    if (psShowFps) {
                        fpsHandler.removeCallbacks(fpsUpdateRunnable)
                        fpsHandler.post(fpsUpdateRunnable)
                    }
                }.onFailure { err ->
                    val rawMsg = err.message ?: "不明なエラーが発生しました"
                    PsCrashLogger.appendSessionError(filesDir, session, "PS_BOOT_ERROR", rawMsg)
                    val friendlyMsg = formatDuckStationBootError(rawMsg)
                    AlertDialog.Builder(this)
                        .setTitle("PS を起動できませんでした")
                        .setMessage(friendlyMsg)
                        .setCancelable(false)
                        .setPositiveButton("閉じる") { _, _ -> finish() }
                        .show()
                }
            }
            retroHost.addView(
                surfaceView,
                FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    Gravity.CENTER,
                ),
            )
        }.onFailure { err ->
            val rawMsg = err.message ?: "不明なエラーが発生しました"
            PsCrashLogger.appendSessionError(filesDir, session, "PS_BOOT_ERROR", rawMsg)
            val friendlyMsg = formatDuckStationBootError(rawMsg)
            AlertDialog.Builder(this)
                .setTitle("PS を起動できませんでした")
                .setMessage(friendlyMsg)
                .setCancelable(false)
                .setPositiveButton("閉じる") { _, _ -> finish() }
                .show()
        }
    }

    private fun formatDuckStationBootError(raw: String): String {
        val lower = raw.lowercase(Locale.US)
        return when {
            "bios" in lower ->
                "BIOS の読み込みに失敗しました。設定の「PS BIOS を取り込む」から正しい PS1 BIOS を入れ直してください。\n\n詳細: $raw"
            "cd image" in lower || "disc" in lower || "rom file not found" in lower || "failed to open" in lower || "track" in lower ->
                "ゲームのディスクファイルを開けませんでした（ディスクのトラック情報が正しくない可能性や、ファイル破損・m3u の参照先不足の可能性があります）。\n\n詳細: $raw"
            "gpu" in lower || "描画" in raw ->
                "描画の準備に失敗しました。\n\n詳細: $raw"
            "audio" in lower || "aaudio" in lower || "音" in raw ->
                "音の準備に失敗しました。\n\n詳細: $raw"
            else ->
                "PS ゲームの起動に失敗しました。\n\n詳細: $raw"
        }
    }

    private fun setupRetroView(coreFile: File, systemDir: File) {
        val initialSramBytes = if (sramFile.isFile) runCatching { sramFile.readBytes() }.getOrNull() else null
        launchSramSha256 = initialSramBytes
            ?.takeIf { !EmulatorSaveSyncLogic.isBlankSaveBytes(it) }
            ?.let { EmulatorSaveSyncLogic.computeSha256Hex(it) }

        val data = GLRetroViewData(this).apply {
            coreFilePath = coreFile.absolutePath
            gameFilePath = romFile.absolutePath
            systemDirectory = systemDir.absolutePath
            savesDirectory = EmulatorPaths.savesDir(filesDir, console).absolutePath
            saveRAMState = initialSramBytes
            shader = shaderFromMode(prefs.shaderMode)
            preferLowLatencyAudio = true
            rumbleEventsEnabled = true
            runAheadFrames = if (console == EmulatorConsole.SFC) sfcRunAheadFrames else EmulatorPrefs.RUN_AHEAD_OFF
        }

        retroView = GLRetroView(this, data)
        lifecycle.addObserver(retroView)
        retroHost.addView(
            retroView,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT),
        )

        lifecycleScope.launch {
            retroView.getGLRetroErrors().collectLatest { errorCode ->
                Toast.makeText(
                    this@EmulatorActivity,
                    "エミュレーターエラー (code=$errorCode)",
                    Toast.LENGTH_LONG,
                ).show()
            }
        }

        if (console == EmulatorConsole.SFC) {
            lifecycleScope.launch {
                retroView.getRunAheadAutoAdjustedEvents().collectLatest { newFrames ->
                    val normalized = EmulatorPrefs.normalizeSfcRunAheadFrames(newFrames)
                    sfcRunAheadFrames = normalized
                    prefs.sfcRunAheadFrames = normalized
                    publishRunAheadResult()
                    val msg = if (normalized == EmulatorPrefs.RUN_AHEAD_OFF) {
                        "負荷が高いためランアヘッドをオフにしました"
                    } else {
                        "負荷が高いためランアヘッドを${normalized}フレームに下げました"
                    }
                    Toast.makeText(this@EmulatorActivity, msg, Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private fun applyOrientationLayout(orientation: Int) {
        val isLandscape = orientation == Configuration.ORIENTATION_LANDSCAPE
        val retroLp = retroHost.layoutParams as FrameLayout.LayoutParams
        if (isLandscape) {
            retroLp.width = ViewGroup.LayoutParams.MATCH_PARENT
            retroLp.height = ViewGroup.LayoutParams.MATCH_PARENT
            retroLp.gravity = Gravity.CENTER
        } else {
            // In portrait, place game view in top ~46% so virtual controller never covers the screen
            val screenH = resources.displayMetrics.heightPixels
            retroLp.width = ViewGroup.LayoutParams.MATCH_PARENT
            retroLp.height = (screenH * 0.48f).toInt().coerceAtLeast(240)
            retroLp.gravity = Gravity.TOP
        }
        retroHost.layoutParams = retroLp
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        applyOrientationLayout(newConfig.orientation)
        applyImmersiveSystemBars()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) applyImmersiveSystemBars()
    }

    private fun applyImmersiveSystemBars() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
    }

    override fun onPause() {
        virtualController.releaseAll()
        if (!useMesen2 && !useDuckStation && !isExiting) {
            saveSram()
        }
        super.onPause()
    }

    override fun onDestroy() {
        fpsHandler.removeCallbacks(fpsUpdateRunnable)
        if (useMesen2) {
            runCatching { Mesen2Native.nativeStop() }
        } else if (useDuckStation) {
            runCatching { DuckStationNative.nativeStop() }
        }
        super.onDestroy()
        Process.killProcess(Process.myPid())
    }

    private fun isEmulatorReady(): Boolean = when {
        useMesen2 -> mesenSurfaceView != null
        useDuckStation -> duckSurfaceView != null
        else -> ::retroView.isInitialized
    }

    private fun sendEmulatorKeyEvent(keyCode: Int, isDown: Boolean, port: Int) {
        if (useMesen2) {
            val btnIndex = Mesen2InputMapper.toMesenButtonIndex(keyCode) ?: return
            Mesen2Native.nativeSetKeyState(port, btnIndex, isDown)
        } else if (useDuckStation) {
            val btnIndex = DuckStationInputMapper.toDuckStationButtonIndex(keyCode) ?: return
            DuckStationNative.nativeSetKeyState(port, btnIndex, isDown)
        } else if (::retroView.isInitialized) {
            val action = if (isDown) KeyEvent.ACTION_DOWN else KeyEvent.ACTION_UP
            retroView.sendKeyEvent(action, keyCode, port = port)
        }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (isEmulatorReady() && GamepadInputMapper.isGamepadKey(event.keyCode, event.source)) {
            if (event.repeatCount == 0 && (event.action == KeyEvent.ACTION_DOWN || event.action == KeyEvent.ACTION_UP)) {
                onExternalGamepadDetected()
                val mapped = GamepadInputMapper.mapKeyCode(event.keyCode, console)
                val port = GamepadInputMapper.resolvePort(event.device?.controllerNumber ?: 0)
                sendEmulatorKeyEvent(mapped, event.action == KeyEvent.ACTION_DOWN, port)
            }
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    override fun onGenericMotionEvent(event: MotionEvent): Boolean {
        if (isEmulatorReady() && (event.isFromSource(InputDevice.SOURCE_JOYSTICK) || event.isFromSource(InputDevice.SOURCE_DPAD))) {
            onExternalGamepadDetected()
            val port = GamepadInputMapper.resolvePort(event.device?.controllerNumber ?: 0)
            val hatX = event.getAxisValue(MotionEvent.AXIS_HAT_X)
            val hatY = event.getAxisValue(MotionEvent.AXIS_HAT_Y)
            val axisX = event.getAxisValue(MotionEvent.AXIS_X)
            val axisY = event.getAxisValue(MotionEvent.AXIS_Y)

            if (useMesen2 || useDuckStation) {
                val nextHat = GamepadInputMapper.dpadKeysFromAxes(hatX, hatY)
                for (k in activeHatDpadKeys - nextHat) sendEmulatorKeyEvent(k, false, port)
                for (k in nextHat - activeHatDpadKeys) sendEmulatorKeyEvent(k, true, port)
                activeHatDpadKeys = nextHat
            } else {
                retroView.sendMotionEvent(GLRetroView.MOTION_SOURCE_DPAD, hatX, hatY, port)
                retroView.sendMotionEvent(GLRetroView.MOTION_SOURCE_ANALOG_LEFT, axisX, axisY, port)
            }

            val nextDpad = GamepadInputMapper.dpadKeysFromAxes(axisX, axisY)
            val released = activeAxisDpadKeys - nextDpad
            val pressed = nextDpad - activeAxisDpadKeys
            activeAxisDpadKeys = nextDpad
            for (k in released) sendEmulatorKeyEvent(k, false, port)
            for (k in pressed) sendEmulatorKeyEvent(k, true, port)
            return true
        }
        return super.onGenericMotionEvent(event)
    }

    private fun onExternalGamepadDetected() {
        if (!externalGamepadDetected) {
            externalGamepadDetected = true
            if (virtualPadVisible) {
                virtualPadVisible = false
                virtualController.releaseAll()
                virtualController.visibility = View.GONE
                Toast.makeText(
                    this,
                    "外部コントローラーを検知したため仮想パッドを非表示にしました（画面タップでメニュー）",
                    Toast.LENGTH_SHORT,
                ).show()
            }
        }
    }

    private fun cycleSpeed() {
        currentSpeed = PsMenuLogic.nextSpeedMultiplier(currentSpeed)
        if (useDuckStation) {
            DuckStationNative.nativeSetSpeed(currentSpeed)
        } else if (useMesen2) {
            Mesen2Native.nativeSetSpeed(currentSpeed)
        } else if (::retroView.isInitialized) {
            retroView.frameSpeed = currentSpeed
        }
        btnSpeed.text = "${currentSpeed}x"
    }

    private fun saveSram() {
        if (!::retroView.isInitialized) return
        val bytes = runCatching {
            retroView.serializeSRAM()
        }.getOrNull()?.takeIf { it.isNotEmpty() } ?: return

        val shouldUpload = EmulatorSaveSyncLogic.shouldTriggerUploadOnExitOrPause(
            launchSha256 = launchSramSha256,
            currentBytes = bytes,
        )

        val isBlank = EmulatorSaveSyncLogic.isBlankSaveBytes(bytes)
        if (!isBlank) {
            val currentSha256 = EmulatorSaveSyncLogic.computeSha256Hex(bytes)
            val existingBytes = if (sramFile.isFile) runCatching { sramFile.readBytes() }.getOrNull() else null
            val existingSha256 = existingBytes?.takeIf { it.isNotEmpty() }?.let { EmulatorSaveSyncLogic.computeSha256Hex(it) }
            if (existingSha256 != currentSha256) {
                runCatching { writeSramAtomically(sramFile, bytes) }
            }
        }

        if (shouldUpload && EmulatorSaveSyncLogic.isSyncableRom(console, romFileName)) {
            runCatching {
                if (SecurePrefs(this).isSignedIn()) {
                    SaveSyncTriggerReceiver.triggerUpload(this, console, romFileName)
                }
            }
        }
    }

    private fun showEmulatorMenu() {
        virtualController.releaseAll()
        val title = RomLibraryManager.formatDisplayTitle(romFileName)
        val padLabel = if (virtualPadVisible) "仮想コントローラー: ON → OFF" else "仮想コントローラー: OFF → ON"

        if (useDuckStation) {
            val discCount = DuckStationNative.nativeGetDiscCount()
            val currentDiscIndex = DuckStationNative.nativeGetCurrentDiscIndex()
            val psItems = arrayOf(
                "クイックセーブ (スロット選択)",
                "クイックロード (スロット選択)",
                "早送り切替 (現在: ${currentSpeed}x)",
                PsMenuLogic.formatDiscMenuLabel(discCount, currentDiscIndex),
                PsMenuLogic.formatPauseMenuLabel(isPsPaused),
                "画質",
                padLabel,
                "十字キー: ${dpadModeLabel(prefs.dpadMode)}",
                "タッチキーの大きさ (${prefs.touchScalePercent}%)",
                "仮想パッド透過度 (${prefs.touchOpacityPercent}%)",
                "本体リセット",
                "セーブしてゲーム終了",
            )
            AlertDialog.Builder(this)
                .setTitle(title)
                .setItems(psItems) { _, which ->
                    when (which) {
                        0 -> showPsStateSlotDialog(isSave = true)
                        1 -> showPsStateSlotDialog(isSave = false)
                        2 -> cycleSpeed()
                        3 -> showPsDiscSwapDialog(discCount, currentDiscIndex)
                        4 -> {
                            isPsPaused = !isPsPaused
                            duckSurfaceView?.isUserPaused = isPsPaused
                            if (isPsPaused) {
                                DuckStationNative.nativePause()
                                Toast.makeText(this, "一時停止しました", Toast.LENGTH_SHORT).show()
                            } else {
                                DuckStationNative.nativeResume()
                                Toast.makeText(this, "再開しました", Toast.LENGTH_SHORT).show()
                            }
                        }
                        5 -> showPsQualityDialog()
                        6 -> {
                            virtualPadVisible = !virtualPadVisible
                            prefs.virtualControllerEnabled = virtualPadVisible
                            virtualController.visibility = if (virtualPadVisible) View.VISIBLE else View.GONE
                        }
                        7 -> showDpadModeDialog()
                        8 -> showTouchScaleDialog()
                        9 -> showOpacityDialog()
                        10 -> {
                            virtualController.releaseAll()
                            DuckStationNative.nativeReset()
                            if (isPsPaused) {
                                isPsPaused = false
                                duckSurfaceView?.isUserPaused = false
                                DuckStationNative.nativeResume()
                            }
                            Toast.makeText(this, "リセットしました", Toast.LENGTH_SHORT).show()
                        }
                        11 -> {
                            virtualController.releaseAll()
                            isExiting = true
                            runCatching { DuckStationNative.nativeStop() }
                            finish()
                        }
                    }
                }
                .setNegativeButton("ゲームに戻る", null)
                .show()
            return
        }

        if (useMesen2) {
            val mesenItems = arrayOf(
                "早送り切替 (現在: ${currentSpeed}x)",
                padLabel,
                "十字キー: ${dpadModeLabel(prefs.dpadMode)}",
                "タッチキーの大きさ (${prefs.touchScalePercent}%)",
                "仮想パッド透過度 (${prefs.touchOpacityPercent}%)",
                "本体リセット",
                "ゲーム終了",
            )
            AlertDialog.Builder(this)
                .setTitle("$title (Mesen2)")
                .setItems(mesenItems) { _, which ->
                    when (which) {
                        0 -> cycleSpeed()
                        1 -> {
                            virtualPadVisible = !virtualPadVisible
                            prefs.virtualControllerEnabled = virtualPadVisible
                            virtualController.visibility = if (virtualPadVisible) View.VISIBLE else View.GONE
                        }
                        2 -> showDpadModeDialog()
                        3 -> showTouchScaleDialog()
                        4 -> showOpacityDialog()
                        5 -> {
                            Mesen2Native.nativeReset()
                            Toast.makeText(this, "リセットしました", Toast.LENGTH_SHORT).show()
                        }
                        6 -> {
                            isExiting = true
                            finish()
                        }
                    }
                }
                .setNegativeButton("ゲームに戻る", null)
                .show()
            return
        }

        val itemsList = mutableListOf(
            "クイックセーブ (スロット選択)",
            "クイックロード (スロット選択)",
            "早送り切替 (現在: ${currentSpeed}x)",
            padLabel,
            "十字キー: ${dpadModeLabel(prefs.dpadMode)}",
            "タッチキーの大きさ (${prefs.touchScalePercent}%)",
            "仮想パッド透過度 (${prefs.touchOpacityPercent}%)",
            "画面フィルタ切替 (現在: ${shaderLabel(prefs.shaderMode)})",
        )
        if (console == EmulatorConsole.SFC) {
            itemsList.add("ランアヘッド (現在: ${EmulatorPrefs.runAheadLabel(sfcRunAheadFrames)})")
        }
        itemsList.add("本体リセット")
        itemsList.add("セーブしてゲーム終了")

        val resetIndex = if (console == EmulatorConsole.SFC) 9 else 8
        val exitIndex = if (console == EmulatorConsole.SFC) 10 else 9

        AlertDialog.Builder(this)
            .setTitle(title)
            .setItems(itemsList.toTypedArray()) { _, which ->
                when (which) {
                    0 -> showStateSlotDialog(isSave = true)
                    1 -> showStateSlotDialog(isSave = false)
                    2 -> cycleSpeed()
                    3 -> {
                        virtualPadVisible = !virtualPadVisible
                        prefs.virtualControllerEnabled = virtualPadVisible
                        virtualController.visibility = if (virtualPadVisible) View.VISIBLE else View.GONE
                    }
                    4 -> showDpadModeDialog()
                    5 -> showTouchScaleDialog()
                    6 -> showOpacityDialog()
                    7 -> showShaderDialog()
                    8 -> if (console == EmulatorConsole.SFC) {
                        showRunAheadDialog()
                    } else {
                        retroView.reset()
                        Toast.makeText(this, "リセットしました", Toast.LENGTH_SHORT).show()
                    }
                    9 -> if (console == EmulatorConsole.SFC) {
                        retroView.reset()
                        Toast.makeText(this, "リセットしました", Toast.LENGTH_SHORT).show()
                    } else {
                        saveSram()
                        isExiting = true
                        finish()
                    }
                    10 -> {
                        saveSram()
                        isExiting = true
                        finish()
                    }
                }
            }
            .setNegativeButton("ゲームに戻る", null)
            .show()
    }

    private fun showStateSlotDialog(isSave: Boolean) {
        val fmt = SimpleDateFormat("MM/dd HH:mm", Locale.JAPAN)
        val labels = (1..3).map { slot ->
            val file = EmulatorPaths.stateFile(filesDir, console, romFileName, slot)
            if (file.isFile) {
                "スロット $slot (${fmt.format(Date(file.lastModified()))})"
            } else {
                "スロット $slot (空き)"
            }
        }.toTypedArray()

        AlertDialog.Builder(this)
            .setTitle(if (isSave) "クイックセーブ" else "クイックロード")
            .setItems(labels) { _, idx ->
                val slot = idx + 1
                val file = EmulatorPaths.stateFile(filesDir, console, romFileName, slot)
                if (isSave) {
                    runCatching {
                        val bytes = retroView.serializeState()
                        if (bytes.isEmpty()) throw IllegalStateException("ステートが空です")
                        file.parentFile?.mkdirs()
                        file.writeBytes(bytes)
                        Toast.makeText(this, "スロット $slot にセーブしました", Toast.LENGTH_SHORT).show()
                    }.onFailure { err ->
                        Toast.makeText(this, "セーブ失敗: ${err.message}", Toast.LENGTH_SHORT).show()
                    }
                } else {
                    if (!file.isFile) {
                        Toast.makeText(this, "スロット $slot にデータがありません", Toast.LENGTH_SHORT).show()
                        return@setItems
                    }
                    runCatching {
                        val ok = retroView.unserializeState(file.readBytes())
                        if (!ok) throw IllegalStateException("読み込みに失敗しました")
                        Toast.makeText(this, "スロット $slot をロードしました", Toast.LENGTH_SHORT).show()
                    }.onFailure { err ->
                        Toast.makeText(this, "ロード失敗: ${err.message}", Toast.LENGTH_SHORT).show()
                    }
                }
            }
            .setNegativeButton("戻る", null)
            .show()
    }

    private fun showPsQualityDialog() {
        if (!DuckStationNative.nativeIsUsingHardwareRenderer()) {
            AlertDialog.Builder(this)
                .setTitle("画質")
                .setMessage("現在はソフトウェア描画で動作しているため、画質設定は利用できません（ハードウェア描画時のみ有効です）。")
                .setPositiveButton("閉じる", null)
                .show()
            return
        }

        val items = arrayOf(
            "内部解像度: ×$psResolutionScale",
            "PGXP（ポリゴン・テクスチャ補正）: ${if (psPgxpEnabled) "オン" else "オフ"}（CPU負荷増）",
            "テクスチャフィルター: ${PsRendererLogic.textureFilterLabel(psTextureFilter)}",
            "24 ビット色 (True Color): ${if (psTrueColorEnabled) "オン" else "オフ"}",
            "ワイド画面化 (16:9): ${if (psWidescreenHackEnabled) "オン" else "オフ"}（表示崩れ注意）",
            "画面の縦横比: ${PsRendererLogic.aspectRatioLabel(psAspectRatio)}",
        )

        AlertDialog.Builder(this)
            .setTitle("画質（変更はすぐ反映されます）")
            .setItems(items) { _, which ->
                when (which) {
                    0 -> {
                        val scales = arrayOf("×1", "×2（既定）", "×3", "×4")
                        val currentIdx = (psResolutionScale - 1).coerceIn(0, 3)
                        AlertDialog.Builder(this)
                            .setTitle("内部解像度")
                            .setSingleChoiceItems(scales, currentIdx) { dialog, idx ->
                                psResolutionScale = idx + 1
                                applyPsQualitySettings()
                                dialog.dismiss()
                                showPsQualityDialog()
                            }
                            .setNegativeButton("戻る") { _, _ -> showPsQualityDialog() }
                            .show()
                    }
                    1 -> {
                        psPgxpEnabled = !psPgxpEnabled
                        applyPsQualitySettings()
                        showPsQualityDialog()
                    }
                    2 -> {
                        val options = PsRendererLogic.textureFilterOptions()
                        val labels = options.map { it.second }.toTypedArray()
                        val currentIdx = options.indexOfFirst { it.first == psTextureFilter }.coerceAtLeast(0)
                        AlertDialog.Builder(this)
                            .setTitle("テクスチャフィルター")
                            .setSingleChoiceItems(labels, currentIdx) { dialog, idx ->
                                psTextureFilter = options[idx].first
                                applyPsQualitySettings()
                                dialog.dismiss()
                                showPsQualityDialog()
                            }
                            .setNegativeButton("戻る") { _, _ -> showPsQualityDialog() }
                            .show()
                    }
                    3 -> {
                        psTrueColorEnabled = !psTrueColorEnabled
                        applyPsQualitySettings()
                        showPsQualityDialog()
                    }
                    4 -> {
                        psWidescreenHackEnabled = !psWidescreenHackEnabled
                        applyPsQualitySettings()
                        showPsQualityDialog()
                    }
                    5 -> {
                        val options = PsRendererLogic.aspectRatioOptions()
                        val labels = options.map { it.second }.toTypedArray()
                        val currentIdx = options.indexOfFirst { it.first == psAspectRatio }.coerceAtLeast(0)
                        AlertDialog.Builder(this)
                            .setTitle("画面の縦横比")
                            .setSingleChoiceItems(labels, currentIdx) { dialog, idx ->
                                psAspectRatio = options[idx].first
                                applyPsQualitySettings()
                                dialog.dismiss()
                                showPsQualityDialog()
                            }
                            .setNegativeButton("戻る") { _, _ -> showPsQualityDialog() }
                            .show()
                    }
                }
            }
            .setNegativeButton("閉じる", null)
            .show()
    }

    private fun applyPsQualitySettings() {
        prefs.psResolutionScale = psResolutionScale
        prefs.psPgxpEnabled = psPgxpEnabled
        prefs.psTextureFilter = psTextureFilter
        prefs.psTrueColorEnabled = psTrueColorEnabled
        prefs.psWidescreenHackEnabled = psWidescreenHackEnabled
        prefs.psAspectRatio = psAspectRatio
        duckSurfaceView?.setAspectRatio(psAspectRatio)

        val applied = DuckStationNative.nativeUpdateQualitySettings(
            psResolutionScale,
            psPgxpEnabled,
            psTextureFilter,
            psTrueColorEnabled,
            psWidescreenHackEnabled,
            PsRendererLogic.toDuckStationAspectRatioName(psAspectRatio),
        )
        if (applied) {
            Toast.makeText(this, "画質設定を反映しました", Toast.LENGTH_SHORT).show()
        } else {
            Toast.makeText(this, "画質設定の即時反映に失敗しました", Toast.LENGTH_SHORT).show()
        }
    }

    private fun showPsStateSlotDialog(isSave: Boolean) {
        val fmt = SimpleDateFormat("MM/dd HH:mm", Locale.JAPAN)
        data class PsSlotEntry(val slot: Int, val path: String?, val label: String, val thumbnail: Bitmap?)

        val entries = (1..PsMenuLogic.STATE_SLOT_COUNT).map { slot ->
            val path = DuckStationNative.nativeGetStatePath(slot)
            val file = path?.let { File(it) }
            if (file != null && file.isFile) {
                val thumbData = DuckStationNative.nativeGetStateThumbnail(file.absolutePath)
                val bitmap = if (thumbData != null && thumbData.size >= 2) {
                    val w = thumbData[0]
                    val h = thumbData[1]
                    if (w > 0 && h > 0 && thumbData.size >= 2 + w * h) {
                        Bitmap.createBitmap(thumbData, 2, w, w, h, Bitmap.Config.ARGB_8888)
                    } else {
                        null
                    }
                } else {
                    null
                }
                PsSlotEntry(
                    slot = slot,
                    path = file.absolutePath,
                    label = "スロット $slot (${fmt.format(Date(file.lastModified()))})",
                    thumbnail = bitmap,
                )
            } else {
                PsSlotEntry(
                    slot = slot,
                    path = path,
                    label = "スロット $slot (空き)",
                    thumbnail = null,
                )
            }
        }

        val density = resources.displayMetrics.density
        val adapter = object : ArrayAdapter<PsSlotEntry>(this, 0, entries) {
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                val row = (convertView as? LinearLayout) ?: LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    val padH = (16 * density).toInt()
                    val padV = (10 * density).toInt()
                    setPadding(padH, padV, padH, padV)

                    val iv = ImageView(context).apply {
                        id = android.R.id.icon
                        scaleType = ImageView.ScaleType.CENTER_CROP
                    }
                    val ivLp = LinearLayout.LayoutParams((72 * density).toInt(), (54 * density).toInt()).apply {
                        marginEnd = (12 * density).toInt()
                    }
                    addView(iv, ivLp)

                    val tv = TextView(context).apply {
                        id = android.R.id.text1
                        textSize = 16f
                    }
                    addView(tv, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                }

                val item = entries[position]
                val iv = row.findViewById<ImageView>(android.R.id.icon)
                val tv = row.findViewById<TextView>(android.R.id.text1)
                tv.text = item.label
                if (item.thumbnail != null) {
                    iv.visibility = View.VISIBLE
                    iv.setImageBitmap(item.thumbnail)
                } else {
                    iv.visibility = View.GONE
                    iv.setImageDrawable(null)
                }
                return row
            }
        }

        AlertDialog.Builder(this)
            .setTitle(if (isSave) "クイックセーブ" else "クイックロード")
            .setAdapter(adapter) { _, idx ->
                val item = entries[idx]
                val slot = item.slot
                val path = item.path
                if (path.isNullOrBlank()) {
                    Toast.makeText(this, "ステートパスを取得できませんでした", Toast.LENGTH_SHORT).show()
                    return@setAdapter
                }
                if (isSave) {
                    File(path).parentFile?.mkdirs()
                    if (DuckStationNative.nativeSaveState(path)) {
                        Toast.makeText(this, "スロット $slot にセーブしました", Toast.LENGTH_SHORT).show()
                    } else {
                        val err = DuckStationNative.nativeGetLastError().ifBlank { "保存に失敗しました" }
                        Toast.makeText(this, "セーブ失敗: $err", Toast.LENGTH_SHORT).show()
                    }
                } else {
                    if (!File(path).isFile) {
                        Toast.makeText(this, "スロット $slot にデータがありません", Toast.LENGTH_SHORT).show()
                        return@setAdapter
                    }
                    if (DuckStationNative.nativeLoadState(path)) {
                        virtualController.releaseAll()
                        Toast.makeText(this, "スロット $slot をロードしました", Toast.LENGTH_SHORT).show()
                    } else {
                        val err = DuckStationNative.nativeGetLastError().ifBlank { "読み込みに失敗しました" }
                        Toast.makeText(this, "ロード失敗: $err", Toast.LENGTH_SHORT).show()
                    }
                }
            }
            .setNegativeButton("戻る", null)
            .show()
    }

    private fun showPsDiscSwapDialog(discCount: Int, currentDiscIndex: Int) {
        if (discCount <= 1) {
            Toast.makeText(this, "このゲームは単一ディスクです", Toast.LENGTH_SHORT).show()
            return
        }
        val m3uFallback = if (romFile.extension.equals("m3u", ignoreCase = true) && romFile.isFile) {
            runCatching { PsMenuLogic.parseM3uDiscEntries(romFile.readText()) }.getOrDefault(emptyList())
        } else {
            emptyList()
        }
        val titles = (0 until discCount).map { idx ->
            DuckStationNative.nativeGetDiscTitle(idx)?.takeIf { it.isNotBlank() }
                ?: m3uFallback.getOrNull(idx)
                ?: "ディスク ${idx + 1}"
        }
        val labels = PsMenuLogic.formatDiscListLabels(titles, currentDiscIndex).toTypedArray()

        AlertDialog.Builder(this)
            .setTitle("ディスク交換 (現在: ディスク ${currentDiscIndex + 1}/$discCount)")
            .setItems(labels) { _, idx ->
                if (idx == currentDiscIndex) {
                    Toast.makeText(this, "ディスク ${idx + 1} はすでに挿入されています", Toast.LENGTH_SHORT).show()
                    return@setItems
                }
                if (DuckStationNative.nativeSwitchDisc(idx)) {
                    Toast.makeText(this, "ディスク ${idx + 1} に交換しました", Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(this, "ディスク交換に失敗しました", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("戻る", null)
            .show()
    }

    private fun showOpacityDialog() {
        val density = resources.displayMetrics.density
        val pad = (20 * density).toInt()
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
        }
        val label = TextView(this).apply {
            text = "透過度: ${prefs.touchOpacityPercent}%"
            textSize = 15f
        }
        val seekBar = SeekBar(this).apply {
            max = 85
            progress = (prefs.touchOpacityPercent - 15).coerceIn(0, 85)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, value: Int, fromUser: Boolean) {
                    val pct = value + 15
                    label.text = "透過度: $pct%"
                    virtualController.opacityPercent = pct
                }

                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        }
        container.addView(label)
        container.addView(seekBar)

        AlertDialog.Builder(this)
            .setTitle("仮想コントローラー透過度")
            .setView(container)
            .setPositiveButton("OK") { _, _ ->
                prefs.touchOpacityPercent = seekBar.progress + 15
                virtualController.opacityPercent = prefs.touchOpacityPercent
            }
            .show()
    }

    private fun showDpadModeDialog() {
        val modes = listOf(
            EmulatorPrefs.DPAD_MODE_4WAY_LATEST,
            EmulatorPrefs.DPAD_MODE_8WAY,
        )
        val labels = modes.map { dpadModeLabel(it) }.toTypedArray()
        val currentIdx = modes.indexOf(prefs.dpadMode).coerceAtLeast(0)

        AlertDialog.Builder(this)
            .setTitle("十字キー入力モード")
            .setSingleChoiceItems(labels, currentIdx) { dialog, idx ->
                val mode = modes[idx]
                prefs.dpadMode = mode
                virtualController.dpadMode = mode
                dialog.dismiss()
            }
            .setNegativeButton("キャンセル", null)
            .show()
    }

    private fun showTouchScaleDialog() {
        val density = resources.displayMetrics.density
        val pad = (20 * density).toInt()
        val step = 10
        val maxSteps = (EmulatorPrefs.MAX_TOUCH_SCALE - EmulatorPrefs.MIN_TOUCH_SCALE) / step
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
        }
        val label = TextView(this).apply {
            text = "大きさ: ${prefs.touchScalePercent}%"
            textSize = 15f
        }
        val seekBar = SeekBar(this).apply {
            max = maxSteps
            progress = ((prefs.touchScalePercent - EmulatorPrefs.MIN_TOUCH_SCALE) / step).coerceIn(0, maxSteps)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, value: Int, fromUser: Boolean) {
                    val pct = EmulatorPrefs.MIN_TOUCH_SCALE + value * step
                    label.text = "大きさ: $pct%"
                    virtualController.scalePercent = pct
                    if (fromUser) {
                        prefs.touchScalePercent = pct
                    }
                }

                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        }
        container.addView(label)
        container.addView(seekBar)

        AlertDialog.Builder(this)
            .setTitle("タッチキーの大きさ")
            .setView(container)
            .setNeutralButton("100%に戻す") { _, _ ->
                prefs.touchScalePercent = EmulatorPrefs.DEFAULT_TOUCH_SCALE
                virtualController.scalePercent = EmulatorPrefs.DEFAULT_TOUCH_SCALE
            }
            .setPositiveButton("OK") { _, _ ->
                val pct = EmulatorPrefs.MIN_TOUCH_SCALE + seekBar.progress * step
                prefs.touchScalePercent = pct
                virtualController.scalePercent = pct
            }
            .show()
    }

    private fun dpadModeLabel(mode: String): String = when (mode) {
        EmulatorPrefs.DPAD_MODE_8WAY -> "8方向（斜めあり）"
        else -> "4方向（後押し優先）"
    }

    private fun showShaderDialog() {
        val modes = listOf(
            EmulatorPrefs.SHADER_SHARP,
            EmulatorPrefs.SHADER_DEFAULT,
            EmulatorPrefs.SHADER_CRT,
            EmulatorPrefs.SHADER_LCD,
        )
        val labels = modes.map { shaderLabel(it) }.toTypedArray()
        val currentIdx = modes.indexOf(prefs.shaderMode).coerceAtLeast(0)

        AlertDialog.Builder(this)
            .setTitle("画面フィルタ")
            .setSingleChoiceItems(labels, currentIdx) { dialog, idx ->
                val mode = modes[idx]
                prefs.shaderMode = mode
                retroView.shader = shaderFromMode(mode)
                dialog.dismiss()
            }
            .setNegativeButton("キャンセル", null)
            .show()
    }

    private fun showRunAheadDialog() {
        val options = listOf(
            EmulatorPrefs.RUN_AHEAD_OFF,
            EmulatorPrefs.RUN_AHEAD_1_FRAME,
            EmulatorPrefs.RUN_AHEAD_2_FRAMES,
        )
        val labels = options.map { EmulatorPrefs.runAheadLabel(it) }.toTypedArray()
        val currentIdx = options.indexOf(sfcRunAheadFrames).coerceAtLeast(0)

        AlertDialog.Builder(this)
            .setTitle("ランアヘッド（入力遅延軽減）")
            .setSingleChoiceItems(labels, currentIdx) { dialog, idx ->
                val selected = options[idx]
                sfcRunAheadFrames = selected
                prefs.sfcRunAheadFrames = selected
                retroView.runAheadFrames = selected
                publishRunAheadResult()
                dialog.dismiss()
            }
            .setNegativeButton("キャンセル", null)
            .show()
    }

    override fun finish() {
        if (::console.isInitialized && console == EmulatorConsole.SFC) {
            setResult(
                RESULT_OK,
                Intent().putExtra(EXTRA_RESULT_SFC_RUN_AHEAD_FRAMES, sfcRunAheadFrames),
            )
        } else {
            setResult(RESULT_OK)
        }
        super.finish()
    }

    private fun publishRunAheadResult() {
        if (console == EmulatorConsole.SFC) {
            setResult(
                RESULT_OK,
                Intent().putExtra(EXTRA_RESULT_SFC_RUN_AHEAD_FRAMES, sfcRunAheadFrames),
            )
        }
    }

    private fun shaderFromMode(mode: String): ShaderConfig = when (mode) {
        EmulatorPrefs.SHADER_DEFAULT -> ShaderConfig.Default
        EmulatorPrefs.SHADER_CRT -> ShaderConfig.CRT
        EmulatorPrefs.SHADER_LCD -> ShaderConfig.LCD
        else -> ShaderConfig.Sharp
    }

    private fun shaderLabel(mode: String): String = when (mode) {
        EmulatorPrefs.SHADER_DEFAULT -> "標準 (スムーズ)"
        EmulatorPrefs.SHADER_CRT -> "CRT (ブラウン管風)"
        EmulatorPrefs.SHADER_LCD -> "LCD (液晶風)"
        else -> "シャープ (ドットくっきり)"
    }

    companion object {
        private const val EXTRA_CONSOLE = "console"
        private const val EXTRA_ROM_FILE_NAME = "rom_file_name"
        private const val EXTRA_FC_EMULATOR_ENGINE = "fc_emulator_engine"
        private const val EXTRA_MESEN_SHOW_FPS = "mesen_show_fps"
        private const val EXTRA_SFC_RUN_AHEAD_FRAMES = "sfc_run_ahead_frames"
        private const val EXTRA_PS_FAST_CPU_ENABLED = "ps_fast_cpu_enabled"
        private const val EXTRA_PS_LR_LATCH_ENABLED = "ps_lr_latch_enabled"
        private const val EXTRA_PS_RENDERER_MODE = "ps_renderer_mode"
        private const val EXTRA_PS_RESOLUTION_SCALE = "ps_resolution_scale"
        private const val EXTRA_PS_SHOW_FPS = "ps_show_fps"
        private const val EXTRA_PS_PGXP_ENABLED = "ps_pgxp_enabled"
        private const val EXTRA_PS_TEXTURE_FILTER = "ps_texture_filter"
        private const val EXTRA_PS_TRUE_COLOR_ENABLED = "ps_true_color_enabled"
        private const val EXTRA_PS_WIDESCREEN_HACK_ENABLED = "ps_widescreen_hack_enabled"
        private const val EXTRA_PS_ASPECT_RATIO = "ps_aspect_ratio"
        const val EXTRA_RESULT_SFC_RUN_AHEAD_FRAMES = "result_sfc_run_ahead_frames"
        private const val PRE_LAUNCH_SYNC_TIMEOUT_MS = 6_000L

        fun createIntent(
            context: Context,
            console: EmulatorConsole,
            romFileName: String,
            fcEmulatorEngine: String = EmulatorPrefs.ENGINE_FCEUMM,
            mesenShowFps: Boolean = true,
            sfcRunAheadFrames: Int = EmulatorPrefs.RUN_AHEAD_OFF,
            psFastCpuEnabled: Boolean = false,
            psLrLatchEnabled: Boolean = EmulatorPrefs.DEFAULT_PS_LR_LATCH_ENABLED,
            psRendererMode: String = PsRendererLogic.RENDERER_HARDWARE,
            psResolutionScale: Int = PsRendererLogic.DEFAULT_RESOLUTION_SCALE,
            psShowFps: Boolean = true,
            psPgxpEnabled: Boolean = PsRendererLogic.DEFAULT_PGXP_ENABLED,
            psTextureFilter: String = PsRendererLogic.DEFAULT_TEXTURE_FILTER,
            psTrueColorEnabled: Boolean = PsRendererLogic.DEFAULT_TRUE_COLOR_ENABLED,
            psWidescreenHackEnabled: Boolean = PsRendererLogic.DEFAULT_WIDESCREEN_HACK_ENABLED,
            psAspectRatio: String = PsRendererLogic.DEFAULT_ASPECT_RATIO,
        ): Intent {
            return Intent(context, EmulatorActivity::class.java).apply {
                putExtra(EXTRA_CONSOLE, console.id)
                putExtra(EXTRA_ROM_FILE_NAME, romFileName)
                putExtra(EXTRA_FC_EMULATOR_ENGINE, EmulatorPrefs.normalizeFcEmulatorEngine(fcEmulatorEngine))
                putExtra(EXTRA_MESEN_SHOW_FPS, mesenShowFps)
                putExtra(
                    EXTRA_SFC_RUN_AHEAD_FRAMES,
                    EmulatorPrefs.normalizeSfcRunAheadFrames(sfcRunAheadFrames),
                )
                putExtra(EXTRA_PS_FAST_CPU_ENABLED, psFastCpuEnabled)
                putExtra(EXTRA_PS_LR_LATCH_ENABLED, psLrLatchEnabled)
                putExtra(EXTRA_PS_RENDERER_MODE, PsRendererLogic.normalizeRendererMode(psRendererMode))
                putExtra(EXTRA_PS_RESOLUTION_SCALE, PsRendererLogic.normalizeResolutionScale(psResolutionScale))
                putExtra(EXTRA_PS_SHOW_FPS, psShowFps)
                putExtra(EXTRA_PS_PGXP_ENABLED, psPgxpEnabled)
                putExtra(EXTRA_PS_TEXTURE_FILTER, PsRendererLogic.normalizeTextureFilter(psTextureFilter))
                putExtra(EXTRA_PS_TRUE_COLOR_ENABLED, psTrueColorEnabled)
                putExtra(EXTRA_PS_WIDESCREEN_HACK_ENABLED, psWidescreenHackEnabled)
                putExtra(EXTRA_PS_ASPECT_RATIO, PsRendererLogic.normalizeAspectRatio(psAspectRatio))
            }
        }

        internal fun writeSramAtomically(targetFile: File, bytes: ByteArray) {
            val parent = targetFile.parentFile
            parent?.mkdirs()
            val tmpFile = File(parent, "${targetFile.name}.tmp")
            try {
                tmpFile.outputStream().use { out ->
                    out.write(bytes)
                    out.fd.sync()
                }
                try {
                    Files.move(
                        tmpFile.toPath(),
                        targetFile.toPath(),
                        StandardCopyOption.REPLACE_EXISTING,
                        StandardCopyOption.ATOMIC_MOVE,
                    )
                } catch (_: AtomicMoveNotSupportedException) {
                    Files.move(
                        tmpFile.toPath(),
                        targetFile.toPath(),
                        StandardCopyOption.REPLACE_EXISTING,
                    )
                }
            } catch (t: Throwable) {
                tmpFile.delete()
                throw t
            }
        }
    }
}
