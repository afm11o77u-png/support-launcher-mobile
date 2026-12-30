package com.supportlauncher.mobile.emulator

import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Color
import android.os.Bundle
import android.os.Process
import android.view.Gravity
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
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
    private lateinit var virtualController: VirtualControllerView
    private lateinit var topControls: LinearLayout
    private lateinit var btnSpeed: MaterialButton
    private lateinit var btnMenu: MaterialButton

    private var currentSpeed = 1
    private var virtualPadVisible = true
    private var externalGamepadDetected = false
    private var activeAxisDpadKeys = emptySet<Int>()
    private var isExiting = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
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

        val coreFile = File(applicationInfo.nativeLibraryDir, console.coreSoName)
        if (!coreFile.isFile) {
            Toast.makeText(this, "エミュレーターコア (${console.coreSoName}) が見つかりません。", Toast.LENGTH_LONG).show()
            finish()
            return
        }

        prefs = EmulatorPrefs(this)
        virtualPadVisible = prefs.virtualControllerEnabled
        EmulatorPaths.savesDir(filesDir, console).mkdirs()
        EmulatorPaths.statesDir(filesDir, console).mkdirs()
        val systemDir = EmulatorPaths.systemDir(filesDir).apply { mkdirs() }
        sramFile = EmulatorPaths.sramFile(filesDir, console, romFileName)

        setupLayout()
        applyOrientationLayout(resources.configuration.orientation)
        applyImmersiveSystemBars()

        val securePrefs = SecurePrefs(this)
        if (securePrefs.isSignedIn() && EmulatorSaveSyncLogic.isSyncableRom(console, romFileName)) {
            lifecycleScope.launch {
                withTimeoutOrNull(PRE_LAUNCH_SYNC_TIMEOUT_MS) {
                    withContext(Dispatchers.IO) {
                        runCatching {
                            EmulatorSaveSyncManager.create(
                                filesDir = filesDir,
                                prefs = securePrefs,
                                persistRefreshedToken = false,
                                timeoutSeconds = 3L,
                            ).syncBeforeLaunch(console, romFileName, sramFile)
                        }
                    }
                }
                if (!isFinishing && !isDestroyed) {
                    setupRetroView(coreFile, systemDir)
                }
            }
        } else {
            setupRetroView(coreFile, systemDir)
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
            setBackgroundColor(Color.BLACK)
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
            visibility = if (virtualPadVisible) View.VISIBLE else View.GONE
            onKeyStateChanged = { keyCode, isDown ->
                if (::retroView.isInitialized) {
                    val action = if (isDown) KeyEvent.ACTION_DOWN else KeyEvent.ACTION_UP
                    retroView.sendKeyEvent(action, keyCode, port = 0)
                }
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

        setContentView(rootLayout)
    }

    private fun setupRetroView(coreFile: File, systemDir: File) {
        val data = GLRetroViewData(this).apply {
            coreFilePath = coreFile.absolutePath
            gameFilePath = romFile.absolutePath
            systemDirectory = systemDir.absolutePath
            savesDirectory = EmulatorPaths.savesDir(filesDir, console).absolutePath
            saveRAMState = if (sramFile.isFile) runCatching { sramFile.readBytes() }.getOrNull() else null
            shader = shaderFromMode(prefs.shaderMode)
            preferLowLatencyAudio = true
            rumbleEventsEnabled = true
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
        if (!isExiting) {
            saveSram()
        }
        super.onPause()
    }

    override fun onDestroy() {
        super.onDestroy()
        Process.killProcess(Process.myPid())
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (::retroView.isInitialized && GamepadInputMapper.isGamepadKey(event.keyCode, event.source)) {
            if (event.repeatCount == 0 && (event.action == KeyEvent.ACTION_DOWN || event.action == KeyEvent.ACTION_UP)) {
                onExternalGamepadDetected()
                val mapped = GamepadInputMapper.mapKeyCode(event.keyCode)
                val port = GamepadInputMapper.resolvePort(event.device?.controllerNumber ?: 0)
                retroView.sendKeyEvent(event.action, mapped, port)
            }
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    override fun onGenericMotionEvent(event: MotionEvent): Boolean {
        if (::retroView.isInitialized && (event.isFromSource(InputDevice.SOURCE_JOYSTICK) || event.isFromSource(InputDevice.SOURCE_DPAD))) {
            onExternalGamepadDetected()
            val port = GamepadInputMapper.resolvePort(event.device?.controllerNumber ?: 0)
            val hatX = event.getAxisValue(MotionEvent.AXIS_HAT_X)
            val hatY = event.getAxisValue(MotionEvent.AXIS_HAT_Y)
            val axisX = event.getAxisValue(MotionEvent.AXIS_X)
            val axisY = event.getAxisValue(MotionEvent.AXIS_Y)

            retroView.sendMotionEvent(GLRetroView.MOTION_SOURCE_DPAD, hatX, hatY, port)
            retroView.sendMotionEvent(GLRetroView.MOTION_SOURCE_ANALOG_LEFT, axisX, axisY, port)

            val nextDpad = GamepadInputMapper.dpadKeysFromAxes(axisX, axisY)
            val released = activeAxisDpadKeys - nextDpad
            val pressed = nextDpad - activeAxisDpadKeys
            activeAxisDpadKeys = nextDpad
            for (k in released) retroView.sendKeyEvent(KeyEvent.ACTION_UP, k, port)
            for (k in pressed) retroView.sendKeyEvent(KeyEvent.ACTION_DOWN, k, port)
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
        currentSpeed = when (currentSpeed) {
            1 -> 2
            2 -> 3
            else -> 1
        }
        retroView.frameSpeed = currentSpeed
        btnSpeed.text = "${currentSpeed}x"
    }

    private fun saveSram() {
        if (!::retroView.isInitialized) return
        val saved = runCatching {
            val bytes = retroView.serializeSRAM()
            if (bytes.isNotEmpty()) {
                writeSramAtomically(sramFile, bytes)
                true
            } else {
                false
            }
        }.getOrDefault(false)
        if (saved && EmulatorSaveSyncLogic.isSyncableRom(console, romFileName)) {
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
        val items = arrayOf(
            "クイックセーブ (スロット選択)",
            "クイックロード (スロット選択)",
            "早送り切替 (現在: ${currentSpeed}x)",
            padLabel,
            "十字キー: ${dpadModeLabel(prefs.dpadMode)}",
            "タッチキーの大きさ (${prefs.touchScalePercent}%)",
            "仮想パッド透過度 (${prefs.touchOpacityPercent}%)",
            "画面フィルタ切替 (現在: ${shaderLabel(prefs.shaderMode)})",
            "本体リセット",
            "セーブしてゲーム終了",
        )

        AlertDialog.Builder(this)
            .setTitle(title)
            .setItems(items) { _, which ->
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
                    8 -> {
                        retroView.reset()
                        Toast.makeText(this, "リセットしました", Toast.LENGTH_SHORT).show()
                    }
                    9 -> {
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
        private const val PRE_LAUNCH_SYNC_TIMEOUT_MS = 3_500L

        fun createIntent(context: Context, console: EmulatorConsole, romFileName: String): Intent {
            return Intent(context, EmulatorActivity::class.java).apply {
                putExtra(EXTRA_CONSOLE, console.id)
                putExtra(EXTRA_ROM_FILE_NAME, romFileName)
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
