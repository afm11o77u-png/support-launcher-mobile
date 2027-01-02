package com.supportlauncher.mobile

import android.Manifest
import android.annotation.SuppressLint
import android.app.PendingIntent
import android.app.PictureInPictureParams
import android.app.RemoteAction
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import android.util.Rational
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import androidx.webkit.WebViewAssetLoader
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning
import com.supportlauncher.mobile.emulator.PsRendererLogic
import android.util.Log
import com.supportlauncher.mobile.auth.AuthorizationResolutionException
import com.supportlauncher.mobile.auth.GoogleDriveAuthManager
import com.supportlauncher.mobile.auth.GoogleLoopbackOAuth
import com.supportlauncher.mobile.auth.OAuthException
import com.supportlauncher.mobile.auth.OAuthQrConfigParser
import com.supportlauncher.mobile.auth.OAuthQrParseResult
import com.supportlauncher.mobile.auth.PlayServicesAuthOutcome
import com.supportlauncher.mobile.data.SecurePrefs
import com.supportlauncher.mobile.data.SyncCache
import com.supportlauncher.mobile.databinding.ActivityMainBinding
import com.supportlauncher.mobile.drive.DriveApiException
import com.supportlauncher.mobile.drive.GoogleDriveClient
import com.supportlauncher.mobile.emulator.ArchiveExtractor
import com.supportlauncher.mobile.emulator.EmulatorActivity
import com.supportlauncher.mobile.emulator.EmulatorConsole
import com.supportlauncher.mobile.emulator.EmulatorPaths
import com.supportlauncher.mobile.emulator.EmulatorPrefs
import com.supportlauncher.mobile.emulator.PackInstallProgress
import com.supportlauncher.mobile.emulator.NasConfig
import com.supportlauncher.mobile.emulator.PsBiosManager
import com.supportlauncher.mobile.emulator.PsCrashLogger
import com.supportlauncher.mobile.emulator.PsNasCatalog
import com.supportlauncher.mobile.emulator.PsNasDownloader
import com.supportlauncher.mobile.emulator.RomLibraryManager
import com.supportlauncher.mobile.emulator.RomPackInstaller
import com.supportlauncher.mobile.emulator.SmbNasClient
import com.supportlauncher.mobile.settings.SettingsCategory
import com.supportlauncher.mobile.sync.AndroidReleaseInfo
import com.supportlauncher.mobile.sync.EmulatorSaveSyncLogic
import com.supportlauncher.mobile.sync.EmulatorSaveSyncManager
import com.supportlauncher.mobile.sync.PlaybackResumeEvaluator
import com.supportlauncher.mobile.sync.PlaybackState
import com.supportlauncher.mobile.sync.SyncMerger
import com.supportlauncher.mobile.sync.YouTubeUrlParser
import com.supportlauncher.mobile.update.AppUpdater
import com.supportlauncher.mobile.update.InstallResult
import com.supportlauncher.mobile.update.UpdateCheckResult
import com.supportlauncher.mobile.youtube.BackgroundPlaybackEvaluator
import com.supportlauncher.mobile.youtube.LandscapeModeEvaluator
import com.supportlauncher.mobile.youtube.MediaPlaybackService
import com.supportlauncher.mobile.youtube.MiniPlayerEvaluator
import com.supportlauncher.mobile.youtube.PictureInPictureEvaluator
import com.supportlauncher.mobile.youtube.PullToRefreshEvaluator
import com.supportlauncher.mobile.youtube.YouTubeJsObserver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.time.Instant
import java.util.concurrent.TimeUnit

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var prefs: SecurePrefs
    private lateinit var cache: SyncCache
    private var activeSettingsCategory: SettingsCategory? = null
    private lateinit var oauth: GoogleLoopbackOAuth
    private lateinit var authManager: GoogleDriveAuthManager
    private lateinit var drive: GoogleDriveClient
    private lateinit var updater: AppUpdater
    private lateinit var emulatorPrefs: EmulatorPrefs
    private lateinit var romPackInstaller: RomPackInstaller
    private lateinit var psNasDownloader: PsNasDownloader
    private var romPackInstallJob: Job? = null
    private var nasPsDownloadJob: Job? = null
    private var nasFieldsInitialized: Boolean = false
    private var lastLaunchedConsole: EmulatorConsole? = null

    private val authorizationLauncher = registerForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult(),
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            runCatching {
                authManager.completePlayServicesSignIn(result.data)
            }.onSuccess {
                drive.invalidateCache()
                refreshSettingsUi()
                Toast.makeText(this, "Google にサインインしました", Toast.LENGTH_SHORT).show()
                syncAll(silent = false)
            }.onFailure { err ->
                binding.tvAuthStatus.text = err.message ?: "サインインに失敗しました"
                binding.btnSignIn.text = "サインインをやり直す"
                binding.tvAuthRetryHint.visibility = View.VISIBLE
            }
        } else {
            binding.tvAuthStatus.text = "Google サインインがキャンセルされました。"
            binding.btnSignIn.text = "サインインをやり直す"
            binding.tvAuthRetryHint.visibility = View.VISIBLE
        }
        binding.btnSignIn.isEnabled = true
    }

    private val emulatorLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        val launchedConsole = lastLaunchedConsole
        lastLaunchedConsole = null
        val hasNewEmulatorCrash = PsCrashLogger.collectExitReasons(this, filesDir)

        val data = result.data
        if (data != null && data.hasExtra(EmulatorActivity.EXTRA_RESULT_SFC_RUN_AHEAD_FRAMES)) {
            val updated = EmulatorPrefs.normalizeSfcRunAheadFrames(
                data.getIntExtra(EmulatorActivity.EXTRA_RESULT_SFC_RUN_AHEAD_FRAMES, emulatorPrefs.sfcRunAheadFrames),
            )
            if (emulatorPrefs.sfcRunAheadFrames != updated) {
                emulatorPrefs.sfcRunAheadFrames = updated
            }
        }

        if (launchedConsole == EmulatorConsole.PS && (result.resultCode != RESULT_OK || hasNewEmulatorCrash)) {
            binding.bottomNav.selectedItemId = R.id.nav_games
            AlertDialog.Builder(this)
                .setTitle("PS エミュレーター")
                .setMessage("PS が異常終了しました。設定のクラッシュ記録を確認してください")
                .setPositiveButton("OK", null)
                .setNeutralButton("設定を開く") { _, _ ->
                    binding.bottomNav.selectedItemId = R.id.nav_settings
                    openSettingsCategory(SettingsCategory.LOGS_AND_OTHER)
                }
                .show()
        }

        refreshSettingsUi()
        pushGamesStateToWebView()
    }

    private val psBiosPickerLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            importPsBiosFromUri(uri)
        }
    }

    private val psRomPickerLauncher = registerForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris ->
        if (uris.isNotEmpty()) {
            importPsRomsFromUris(uris)
        }
    }

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .build()

    private var activeTabId: Int = R.id.nav_notes
    private var webReady: Boolean = false
    private var syncing: Boolean = false
    private var refreshingGuides: Boolean = false

    private var currentVideoId: String = ""
    private var currentTitle: String = ""
    private var currentPositionSeconds: Double = 0.0
    private var currentPaused: Boolean = true
    private var currentUrl: String = ""
    private var lastSyncedVideoKey: String = ""

    private var pendingResumeCandidate: PlaybackState? = null
    private var pendingResumeSeek: PlaybackState? = null
    private var availableRelease: AndroidReleaseInfo? = null

    private var customView: View? = null
    private var customViewCallback: WebChromeClient.CustomViewCallback? = null

    private var isOrientationLocked: Boolean = false
    private var isLandscapeMenuVisible: Boolean = false
    private var isImmersiveModeActive: Boolean = false
    private var isActivityResumed: Boolean = false
    private var lastAppliedWebVideoFit: Boolean = false
    private var isMediaServiceRunning: Boolean = false
    private var lastServiceTitle: String = ""
    private var hasRequestedNotificationPermission: Boolean = false
    private var wasInPipMode: Boolean = false
    private var isMiniPlayer: Boolean = false
    private var lastBrowseUrl: String = DEFAULT_YOUTUBE_URL
    private val pipActionReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action != ACTION_PIP_TOGGLE_PLAY) return
            if (isDestroyed || isFinishing) return
            val nextPaused = !currentPaused
            val script = if (nextPaused) {
                YouTubeJsObserver.pauseScript()
            } else {
                YouTubeJsObserver.playScript()
            }
            binding.youtubeWebView.evaluateJavascript(script, null)
            currentPaused = nextPaused
            if (isMiniPlayer) {
                updateMiniPlayerPlayPauseIcon()
            }
            updateKeepScreenOn()
            updateBackgroundPlaybackState()
            updatePictureInPictureParams()
        }
    }
    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { _ -> }
    private val overlayHandler = Handler(Looper.getMainLooper())
    private val dimOverlayRunnable = Runnable {
        binding.landscapeOverlayControls.animate().alpha(0.25f).setDuration(300).start()
    }
    private val youtubeRefreshTimeoutRunnable = Runnable {
        binding.youtubeSwipeRefresh.isRefreshing = false
    }
    private val youtubeBrowseRefreshTimeoutRunnable = Runnable {
        binding.youtubeBrowseSwipeRefresh.isRefreshing = false
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        PsCrashLogger.installUncaughtExceptionHandler(applicationContext)
        PsCrashLogger.collectExitReasons(this, filesDir)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        ViewCompat.setOnApplyWindowInsetsListener(binding.mainLayout) { view, windowInsets ->
            val insets = windowInsets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            if (isInPictureInPictureMode) {
                view.setPadding(0, 0, 0, 0)
            } else if (isImmersiveModeActive) {
                view.setPadding(insets.left, 0, insets.right, 0)
            } else {
                view.setPadding(insets.left, insets.top, insets.right, insets.bottom)
            }
            WindowInsetsCompat.CONSUMED
        }
        WindowInsetsControllerCompat(window, window.decorView).apply {
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = false
        }

        prefs = SecurePrefs(this)
        cache = SyncCache(this)
        oauth = GoogleLoopbackOAuth(prefs, httpClient)
        authManager = GoogleDriveAuthManager(this, prefs, httpClient)
        drive = GoogleDriveClient(
            httpClient = httpClient,
            tokenProvider = { authManager.getValidAccessToken() },
            onUnauthorized = { failedToken -> authManager.refreshAfterUnauthorized(failedToken) },
        )
        updater = AppUpdater(httpClient)
        emulatorPrefs = EmulatorPrefs(this)
        romPackInstaller = RomPackInstaller(filesDir, httpClient, drive) { prefs.isSignedIn() }
        psNasDownloader = PsNasDownloader(filesDir)

        setupYoutubeWebView()
        setupYoutubeBrowseWebView()
        setupAppWebView()
        setupUiListeners()
        setupBackNavigation()
        refreshSettingsUi()
        updateLandscapeViewingMode()

        MediaPlaybackService.onStopActionListener = {
            runOnUiThread {
                if (!isDestroyed && !isFinishing) {
                    binding.youtubeWebView.evaluateJavascript(YouTubeJsObserver.pauseScript(), null)
                    currentPaused = true
                    if (isMiniPlayer) {
                        updateMiniPlayerPlayPauseIcon()
                    }
                    updateKeepScreenOn()
                    updateBackgroundPlaybackState()
                    updatePictureInPictureParams()
                }
            }
        }
        ContextCompat.registerReceiver(
            this,
            pipActionReceiver,
            IntentFilter(ACTION_PIP_TOGGLE_PLAY),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        updateBackgroundPlaybackState()
        updatePictureInPictureParams()

        if (prefs.isSignedIn()) {
            syncAll(silent = true)
        }
        checkAppUpdate(auto = true)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (!isInPictureInPictureMode && newConfig.orientation != Configuration.ORIENTATION_LANDSCAPE) {
            isLandscapeMenuVisible = false
            if (customView != null) {
                binding.youtubeWebView.webChromeClient?.onHideCustomView()
            }
        }
        updateLandscapeViewingMode()
        binding.youtubeWebView.post {
            if (!isDestroyed && !isFinishing) {
                binding.youtubeWebView.evaluateJavascript(
                    YouTubeJsObserver.landscapeFitScript(lastAppliedWebVideoFit),
                    null,
                )
            }
        }
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S && shouldEnterPipNow() && !isInPictureInPictureMode) {
            enterPictureInPictureMode(buildPictureInPictureParams(shouldEnter = true))
        }
    }

    override fun onPictureInPictureModeChanged(
        isInPictureInPictureMode: Boolean,
        newConfig: Configuration,
    ) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        if (isInPictureInPictureMode) {
            wasInPipMode = true
            binding.youtubeToolbar.visibility = View.GONE
            binding.webToolbar.visibility = View.GONE
            binding.bottomNav.visibility = View.GONE
            binding.landscapeOverlayControls.visibility = View.GONE
            binding.resumePopupCard.visibility = View.GONE
            binding.mainLayout.setPadding(0, 0, 0, 0)
            if (isMiniPlayer) {
                binding.youtubeBrowseSwipeRefresh.visibility = View.GONE
                binding.miniPlayerControls.visibility = View.GONE
                applyPlayerHostLayout(mini = false)
            }
        } else if (isMiniPlayer) {
            binding.youtubeBrowseSwipeRefresh.visibility = View.VISIBLE
            binding.miniPlayerControls.visibility = View.VISIBLE
            applyPlayerHostLayout(mini = true)
            updateMiniPlayerPlayPauseIcon()
        }
        updateLandscapeViewingMode()
        updateYoutubePullToRefreshEnabled()
        binding.youtubeWebView.post {
            if (!isDestroyed && !isFinishing) {
                binding.youtubeWebView.evaluateJavascript(
                    YouTubeJsObserver.landscapeFitScript(lastAppliedWebVideoFit),
                    null,
                )
            }
        }
        updateKeepScreenOn()
        updateBackgroundPlaybackState()
        updatePictureInPictureParams()
    }

    override fun onDestroy() {
        runCatching { unregisterReceiver(pipActionReceiver) }
        MediaPlaybackService.onStopActionListener = null
        stopMediaPlaybackService()
        overlayHandler.removeCallbacks(dimOverlayRunnable)
        overlayHandler.removeCallbacks(youtubeRefreshTimeoutRunnable)
        overlayHandler.removeCallbacks(youtubeBrowseRefreshTimeoutRunnable)
        super.onDestroy()
    }

    override fun onResume() {
        super.onResume()
        isActivityResumed = true
        wasInPipMode = false
        updateKeepScreenOn()
        updateBackgroundPlaybackState()
        updatePictureInPictureParams()
    }

    override fun onPause() {
        isActivityResumed = false
        updateKeepScreenOn()
        super.onPause()
        if (currentVideoId.isNotBlank()) {
            persistCurrentPlayback(forceUpload = true)
        }
    }

    override fun onStop() {
        super.onStop()
        if (!isInPictureInPictureMode && wasInPipMode) {
            wasInPipMode = false
            binding.youtubeWebView.evaluateJavascript(YouTubeJsObserver.pauseScript(), null)
            currentPaused = true
            binding.youtubeWebView.keepPlayingInBackground = false
            updateKeepScreenOn()
            stopMediaPlaybackService()
            updatePictureInPictureParams()
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun setupYoutubeWebView() {
        val wv = binding.youtubeWebView
        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(wv, true)

        wv.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            mediaPlaybackRequiresUserGesture = false
            useWideViewPort = true
            loadWithOverviewMode = true
            mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
        }

        wv.addJavascriptInterface(YouTubeNativeBridge(), "YouTubeNativeBridge")
        configureYoutubeSwipeRefresh(
            swipeRefresh = binding.youtubeSwipeRefresh,
            webView = wv,
            timeoutRunnable = youtubeRefreshTimeoutRunnable,
            isBrowseOverlay = false,
        )

        wv.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                val url = request?.url?.toString().orEmpty()
                if (url.startsWith("http://") || url.startsWith("https://")) {
                    if (YouTubeUrlParser.isYouTubeHost(url) || url.contains("accounts.google.") || url.contains("consent.youtube.")) {
                        return false
                    }
                    runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
                    return true
                }
                return true
            }

            override fun doUpdateVisitedHistory(view: WebView?, url: String?, isReload: Boolean) {
                super.doUpdateVisitedHistory(view, url, isReload)
                recordBrowseUrlIfApplicable(url)
                updateYoutubePullToRefreshEnabled()
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                overlayHandler.removeCallbacks(youtubeRefreshTimeoutRunnable)
                binding.youtubeSwipeRefresh.isRefreshing = false
                recordBrowseUrlIfApplicable(url)
                updateYoutubePullToRefreshEnabled()
                view?.evaluateJavascript(
                    YouTubeJsObserver.backgroundPlaybackScript(prefs.backgroundPlaybackEnabled),
                    null,
                )
                view?.evaluateJavascript(YouTubeJsObserver.OBSERVER_SCRIPT, null)
                if (lastAppliedWebVideoFit) {
                    view?.evaluateJavascript(YouTubeJsObserver.landscapeFitScript(true), null)
                }
                val seekTarget = pendingResumeSeek
                if (seekTarget != null && url != null && YouTubeUrlParser.extractVideoId(url) == seekTarget.videoId) {
                    view?.evaluateJavascript(YouTubeJsObserver.seekScript(seekTarget.videoId, seekTarget.positionSeconds), null)
                    pendingResumeSeek = null
                }
            }

            override fun onReceivedError(
                view: WebView?,
                request: WebResourceRequest?,
                error: WebResourceError?,
            ) {
                super.onReceivedError(view, request, error)
                if (request?.isForMainFrame == true) {
                    overlayHandler.removeCallbacks(youtubeRefreshTimeoutRunnable)
                    binding.youtubeSwipeRefresh.isRefreshing = false
                }
            }
        }

        wv.webChromeClient = object : WebChromeClient() {
            override fun onShowCustomView(view: View?, callback: CustomViewCallback?) {
                if (resources.configuration.orientation != Configuration.ORIENTATION_LANDSCAPE || customView != null) {
                    callback?.onCustomViewHidden()
                    return
                }
                customView = view
                customViewCallback = callback
                binding.fullscreenContainer.addView(
                    view,
                    FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT,
                    ),
                )
                binding.fullscreenContainer.visibility = View.VISIBLE
                binding.mainLayout.visibility = View.GONE
                updateLandscapeViewingMode()
                updateYoutubePullToRefreshEnabled()
                updateKeepScreenOn()
                updateBackgroundPlaybackState()
                updatePictureInPictureParams()
            }

            override fun onHideCustomView() {
                binding.fullscreenContainer.removeAllViews()
                binding.fullscreenContainer.visibility = View.GONE
                binding.mainLayout.visibility = View.VISIBLE
                customView = null
                customViewCallback?.onCustomViewHidden()
                customViewCallback = null
                updateLandscapeViewingMode()
                updateYoutubePullToRefreshEnabled()
                updateKeepScreenOn()
                updateBackgroundPlaybackState()
                updatePictureInPictureParams()
            }
        }

        wv.loadUrl(DEFAULT_YOUTUBE_URL)
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun setupYoutubeBrowseWebView() {
        val wv = binding.youtubeBrowseWebView
        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(wv, true)

        wv.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            useWideViewPort = true
            loadWithOverviewMode = true
            mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
        }

        configureYoutubeSwipeRefresh(
            swipeRefresh = binding.youtubeBrowseSwipeRefresh,
            webView = wv,
            timeoutRunnable = youtubeBrowseRefreshTimeoutRunnable,
            isBrowseOverlay = true,
        )

        wv.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                val url = request?.url?.toString().orEmpty()
                if (url.startsWith("http://") || url.startsWith("https://")) {
                    if (YouTubeUrlParser.isYouTubeHost(url)) {
                        if (YouTubeUrlParser.extractVideoId(url) != null) {
                            openVideoFromMiniPlayerOrBrowse(url)
                            return true
                        }
                        return false
                    }
                    if (url.contains("accounts.google.") || url.contains("consent.youtube.")) {
                        return false
                    }
                    runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
                    return true
                }
                return true
            }

            override fun doUpdateVisitedHistory(view: WebView?, url: String?, isReload: Boolean) {
                super.doUpdateVisitedHistory(view, url, isReload)
                val target = url.orEmpty()
                if (target.isBlank() || !YouTubeUrlParser.isYouTubeHost(target)) {
                    updateYoutubePullToRefreshEnabled()
                    return
                }
                if (YouTubeUrlParser.extractVideoId(target) != null) {
                    if (isMiniPlayer) {
                        if (view?.canGoBack() == true) {
                            view.goBack()
                        }
                        openVideoFromMiniPlayerOrBrowse(target)
                    }
                } else {
                    lastBrowseUrl = target
                }
                updateYoutubePullToRefreshEnabled()
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                overlayHandler.removeCallbacks(youtubeBrowseRefreshTimeoutRunnable)
                binding.youtubeBrowseSwipeRefresh.isRefreshing = false
                updateYoutubePullToRefreshEnabled()
            }

            override fun onReceivedError(
                view: WebView?,
                request: WebResourceRequest?,
                error: WebResourceError?,
            ) {
                super.onReceivedError(view, request, error)
                if (request?.isForMainFrame == true) {
                    overlayHandler.removeCallbacks(youtubeBrowseRefreshTimeoutRunnable)
                    binding.youtubeBrowseSwipeRefresh.isRefreshing = false
                }
            }
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun setupAppWebView() {
        val assetLoader = WebViewAssetLoader.Builder()
            .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(this))
            .addPathHandler("/boxarts/", BoxartsPathHandler(EmulatorPaths.boxartsRootDir(filesDir)))
            .build()

        val wv = binding.appWebView
        wv.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            useWideViewPort = true
            loadWithOverviewMode = true
        }

        wv.addJavascriptInterface(AppWebBridge(), "AndroidBridge")

        wv.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(
                view: WebView?,
                request: WebResourceRequest?,
            ): WebResourceResponse? {
                val url = request?.url ?: return null
                return assetLoader.shouldInterceptRequest(url)
            }
        }

        wv.loadUrl("https://appassets.androidplatform.net/assets/web/index.html")
    }

    private fun setupUiListeners() {
        binding.bottomNav.setOnItemSelectedListener { item ->
            switchTab(item.itemId)
            true
        }
        binding.bottomNav.selectedItemId = R.id.nav_notes
        switchTab(R.id.nav_notes)

        binding.btnShortcuts.setOnClickListener { showShortcutsDialog() }
        binding.btnYoutubeSync.setOnClickListener { syncAll(silent = false) }
        binding.btnWebSync.setOnClickListener { syncAll(silent = false) }

        binding.miniPlayerControls.setOnClickListener {
            exitMiniPlayer()
        }
        binding.btnMiniPlayerClose.setOnClickListener {
            closeMiniPlayer()
        }
        binding.btnMiniPlayerPlayPause.setOnClickListener {
            toggleMiniPlayerPlayPause()
        }

        binding.btnLandscapeLock.setOnClickListener {
            isOrientationLocked = !isOrientationLocked
            requestedOrientation = if (isOrientationLocked) {
                ActivityInfo.SCREEN_ORIENTATION_LOCKED
            } else {
                ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            }
            updateLandscapeLockButton()
            scheduleOverlayDim()
        }

        binding.btnLandscapeMenu.setOnClickListener {
            isLandscapeMenuVisible = !isLandscapeMenuVisible
            updateLandscapeViewingMode()
            scheduleOverlayDim()
        }

        binding.resumePopupCard.setOnClickListener {
            val candidate = pendingResumeCandidate ?: return@setOnClickListener
            prefs.lastAppliedRemoteAt = candidate.updatedAt
            pendingResumeCandidate = null
            binding.resumePopupCard.visibility = View.GONE
            resumeVideoInWebView(candidate)
        }

        binding.btnDismissResume.setOnClickListener {
            val candidate = pendingResumeCandidate
            if (candidate != null) {
                prefs.lastAppliedRemoteAt = candidate.updatedAt
            }
            pendingResumeCandidate = null
            binding.resumePopupCard.visibility = View.GONE
        }

        binding.btnScanQr.setOnClickListener {
            startQrCodeScan()
        }

        binding.switchBackgroundPlayback.setOnCheckedChangeListener { _, isChecked ->
            if (prefs.backgroundPlaybackEnabled != isChecked) {
                prefs.backgroundPlaybackEnabled = isChecked
            }
            applyBackgroundPlaybackJsFlag()
            updateBackgroundPlaybackState()
            if (isChecked) {
                requestNotificationPermissionIfNeeded()
            }
        }

        binding.switchPip.setOnCheckedChangeListener { _, isChecked ->
            if (prefs.pipEnabled != isChecked) {
                prefs.pipEnabled = isChecked
            }
            updatePictureInPictureParams()
        }

        binding.rgFcEmulatorEngine.setOnCheckedChangeListener { _, checkedId ->
            val engine = if (checkedId == R.id.rbFcMesen2) {
                EmulatorPrefs.ENGINE_MESEN2
            } else {
                EmulatorPrefs.ENGINE_FCEUMM
            }
            if (emulatorPrefs.fcEmulatorEngine != engine) {
                emulatorPrefs.fcEmulatorEngine = engine
            }
        }

        binding.switchMesenShowFps.setOnCheckedChangeListener { _, isChecked ->
            if (emulatorPrefs.mesenShowFps != isChecked) {
                emulatorPrefs.mesenShowFps = isChecked
            }
        }

        binding.rgSfcRunAhead.setOnCheckedChangeListener { _, checkedId ->
            val frames = when (checkedId) {
                R.id.rbSfcRunAhead1 -> EmulatorPrefs.RUN_AHEAD_1_FRAME
                R.id.rbSfcRunAhead2 -> EmulatorPrefs.RUN_AHEAD_2_FRAMES
                else -> EmulatorPrefs.RUN_AHEAD_OFF
            }
            if (emulatorPrefs.sfcRunAheadFrames != frames) {
                emulatorPrefs.sfcRunAheadFrames = frames
            }
        }

        binding.btnImportPsBios.setOnClickListener {
            psBiosPickerLauncher.launch(arrayOf("*/*"))
        }

        binding.rgPsRenderer.setOnCheckedChangeListener { _, checkedId ->
            val mode = if (checkedId == R.id.rbPsRendererSoftware) {
                PsRendererLogic.RENDERER_SOFTWARE
            } else {
                PsRendererLogic.RENDERER_HARDWARE
            }
            if (emulatorPrefs.psRendererMode != mode) {
                emulatorPrefs.psRendererMode = mode
            }
            updatePsQualityEnabledState(mode)
        }

        binding.rgPsResolutionScale.setOnCheckedChangeListener { _, checkedId ->
            val scale = when (checkedId) {
                R.id.rbPsRes1x -> 1
                R.id.rbPsRes3x -> 3
                R.id.rbPsRes4x -> 4
                else -> 2
            }
            if (emulatorPrefs.psResolutionScale != scale) {
                emulatorPrefs.psResolutionScale = scale
            }
        }

        binding.switchPsPgxp.setOnCheckedChangeListener { _, isChecked ->
            if (emulatorPrefs.psPgxpEnabled != isChecked) {
                emulatorPrefs.psPgxpEnabled = isChecked
            }
        }

        binding.btnPsTextureFilter.setOnClickListener {
            val options = PsRendererLogic.textureFilterOptions()
            val labels = options.map { it.second }.toTypedArray()
            val currentIdx = options.indexOfFirst { it.first == emulatorPrefs.psTextureFilter }.coerceAtLeast(0)
            AlertDialog.Builder(this)
                .setTitle("テクスチャフィルター")
                .setSingleChoiceItems(labels, currentIdx) { dialog, which ->
                    val selected = options[which].first
                    emulatorPrefs.psTextureFilter = selected
                    binding.btnPsTextureFilter.text = PsRendererLogic.textureFilterLabel(selected)
                    dialog.dismiss()
                }
                .setNegativeButton("キャンセル", null)
                .show()
        }

        binding.switchPsTrueColor.setOnCheckedChangeListener { _, isChecked ->
            if (emulatorPrefs.psTrueColorEnabled != isChecked) {
                emulatorPrefs.psTrueColorEnabled = isChecked
            }
        }

        binding.switchPsWidescreen.setOnCheckedChangeListener { _, isChecked ->
            if (emulatorPrefs.psWidescreenHackEnabled != isChecked) {
                emulatorPrefs.psWidescreenHackEnabled = isChecked
            }
        }

        binding.rgPsAspectRatio.setOnCheckedChangeListener { _, checkedId ->
            val ratio = when (checkedId) {
                R.id.rbPsAspect16_9 -> PsRendererLogic.ASPECT_RATIO_16_9
                R.id.rbPsAspectStretch -> PsRendererLogic.ASPECT_RATIO_STRETCH
                else -> PsRendererLogic.ASPECT_RATIO_AUTO
            }
            if (emulatorPrefs.psAspectRatio != ratio) {
                emulatorPrefs.psAspectRatio = ratio
            }
        }

        binding.switchPsShowFps.setOnCheckedChangeListener { _, isChecked ->
            if (emulatorPrefs.psShowFps != isChecked) {
                emulatorPrefs.psShowFps = isChecked
            }
        }

        binding.switchPsFastCpu.setOnCheckedChangeListener { _, isChecked ->
            if (emulatorPrefs.psFastCpuEnabled != isChecked) {
                emulatorPrefs.psFastCpuEnabled = isChecked
            }
        }

        binding.switchPsLrLatch.setOnCheckedChangeListener { _, isChecked ->
            if (emulatorPrefs.psLrLatchEnabled != isChecked) {
                emulatorPrefs.psLrLatchEnabled = isChecked
            }
        }

        binding.btnCopyPsCrashLog.setOnClickListener {
            val copyLog = PsCrashLogger.readLatestForCopy(filesDir)
            if (copyLog.isBlank()) {
                Toast.makeText(this, "コピーできるクラッシュ記録がありません", Toast.LENGTH_SHORT).show()
            } else {
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                cm?.setPrimaryClip(ClipData.newPlainText("PS Crash Log", copyLog))
                Toast.makeText(this, "最新のクラッシュ記録をコピーしました", Toast.LENGTH_SHORT).show()
            }
        }

        binding.btnClearPsCrashLog.setOnClickListener {
            PsCrashLogger.clearAllLogs(filesDir)
            refreshSettingsUi()
            Toast.makeText(this, "クラッシュ記録を消去しました", Toast.LENGTH_SHORT).show()
        }

        binding.btnTestNasConnection.setOnClickListener {
            testNasConnectionFromUi()
        }

        binding.tvCategoryCommonSummary.text = SettingsCategory.COMMON.summary
        binding.tvCategoryFcSummary.text = SettingsCategory.FC.summary
        binding.tvCategorySfcSummary.text = SettingsCategory.SFC.summary
        binding.tvCategoryPsSummary.text = SettingsCategory.PS.summary
        binding.tvCategoryLogsSummary.text = SettingsCategory.LOGS_AND_OTHER.summary

        binding.btnCategoryCommon.setOnClickListener { openSettingsCategory(SettingsCategory.COMMON) }
        binding.btnCategoryFc.setOnClickListener { openSettingsCategory(SettingsCategory.FC) }
        binding.btnCategorySfc.setOnClickListener { openSettingsCategory(SettingsCategory.SFC) }
        binding.btnCategoryPs.setOnClickListener { openSettingsCategory(SettingsCategory.PS) }
        binding.btnCategoryLogs.setOnClickListener { openSettingsCategory(SettingsCategory.LOGS_AND_OTHER) }
        binding.btnSettingsBack.setOnClickListener { closeSettingsCategory() }
        renderSettingsCategoryState()

        binding.btnSaveSettings.setOnClickListener {
            saveSettingsFromUi()
            Toast.makeText(this, "設定を保存しました", Toast.LENGTH_SHORT).show()
            refreshSettingsUi()
        }

        binding.btnToggleLoopbackAuth.setOnClickListener {
            val expanding = binding.layoutLoopbackAuth.visibility != View.VISIBLE
            binding.layoutLoopbackAuth.visibility = if (expanding) View.VISIBLE else View.GONE
            binding.btnToggleLoopbackAuth.text = if (expanding) {
                "ほかの方法でサインイン（ブラウザー方式） ▲"
            } else {
                "ほかの方法でサインイン（ブラウザー方式） ▼"
            }
        }

        binding.btnSignIn.setOnClickListener {
            saveSettingsFromUi()
            binding.btnSignIn.isEnabled = false
            binding.tvAuthStatus.text = "Google サインインを開いています…"
            lifecycleScope.launch {
                try {
                    when (val outcome = authManager.startPlayServicesSignIn()) {
                        is PlayServicesAuthOutcome.Success -> {
                            drive.invalidateCache()
                            refreshSettingsUi()
                            Toast.makeText(this@MainActivity, "Google にサインインしました", Toast.LENGTH_SHORT).show()
                            binding.btnSignIn.isEnabled = true
                            syncAll(silent = false)
                        }
                        is PlayServicesAuthOutcome.NeedsResolution -> {
                            val req = IntentSenderRequest.Builder(outcome.pendingIntent.intentSender).build()
                            authorizationLauncher.launch(req)
                        }
                        is PlayServicesAuthOutcome.Failed -> {
                            throw OAuthException(
                                outcome.error.message ?: "サインインに失敗しました",
                                outcome.error,
                            )
                        }
                    }
                } catch (e: Exception) {
                    binding.tvAuthStatus.text = e.message ?: "サインインに失敗しました"
                    binding.btnSignIn.text = "サインインをやり直す"
                    binding.tvAuthRetryHint.visibility = View.VISIBLE
                    binding.btnSignIn.isEnabled = true
                }
            }
        }

        binding.btnLoopbackSignIn.setOnClickListener {
            saveSettingsFromUi()
            binding.btnLoopbackSignIn.isEnabled = false
            binding.tvAuthStatus.text = "ブラウザーで Google サインインを開いています…"
            lifecycleScope.launch {
                try {
                    oauth.signInWithCustomTabs(this@MainActivity)
                    drive.invalidateCache()
                    refreshSettingsUi()
                    Toast.makeText(this@MainActivity, "Google にサインインしました", Toast.LENGTH_SHORT).show()
                    syncAll(silent = false)
                } catch (e: Exception) {
                    binding.tvAuthStatus.text = e.message ?: "サインインに失敗しました"
                    binding.tvAuthRetryHint.visibility = View.VISIBLE
                } finally {
                    binding.btnLoopbackSignIn.isEnabled = true
                }
            }
        }

        binding.btnSignOut.setOnClickListener {
            lifecycleScope.launch {
                authManager.signOut()
                drive.invalidateCache()
                refreshSettingsUi()
                Toast.makeText(this@MainActivity, "サインアウトしました", Toast.LENGTH_SHORT).show()
            }
        }

        binding.btnSyncNow.setOnClickListener {
            syncAll(silent = false)
        }

        binding.btnCheckUpdate.setOnClickListener {
            checkAppUpdate(auto = false)
        }

        binding.btnInstallUpdate.setOnClickListener {
            val release = availableRelease ?: return@setOnClickListener
            binding.btnInstallUpdate.isEnabled = false
            binding.tvUpdateStatus.text = "APK をダウンロードしています…"
            lifecycleScope.launch {
                when (val result = updater.downloadAndInstall(this@MainActivity, release)) {
                    InstallResult.LaunchedInstaller -> {
                        binding.tvUpdateStatus.text = "インストーラーを開きました。"
                    }
                    InstallResult.NeedsUnknownSourcesPermission -> {
                        binding.tvUpdateStatus.text = "「不明なアプリのインストールを許可」を有効にして、もう一度「アップデート」を押してください。"
                    }
                    is InstallResult.Error -> {
                        binding.tvUpdateStatus.text = result.message
                    }
                }
                binding.btnInstallUpdate.isEnabled = true
            }
        }
    }

    private fun setupBackNavigation() {
        onBackPressedDispatcher.addCallback(
            this,
            object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() {
                    if (customView != null) {
                        binding.youtubeWebView.webChromeClient?.onHideCustomView()
                        return
                    }
                    if (activeTabId == R.id.nav_youtube) {
                        if (isMiniPlayer) {
                            if (binding.youtubeBrowseWebView.canGoBack()) {
                                binding.youtubeBrowseWebView.goBack()
                                return
                            }
                        } else {
                            val shouldEnterMini = MiniPlayerEvaluator.shouldEnterMiniPlayer(
                                isYoutubeTab = true,
                                isFullscreen = customView != null,
                                isInPip = isInPictureInPictureMode,
                                isMiniPlayer = isMiniPlayer,
                                hasVideo = currentVideoId.isNotBlank(),
                                isPaused = currentPaused,
                            )
                            if (shouldEnterMini) {
                                enterMiniPlayer()
                                return
                            }
                            if (binding.youtubeWebView.canGoBack()) {
                                binding.youtubeWebView.goBack()
                                return
                            }
                        }
                    }
                    if ((activeTabId == R.id.nav_notes || activeTabId == R.id.nav_guides || activeTabId == R.id.nav_games) && binding.appWebView.canGoBack()) {
                        binding.appWebView.goBack()
                        return
                    }
                    if (activeTabId == R.id.nav_settings && activeSettingsCategory != null) {
                        closeSettingsCategory()
                        return
                    }
                    finish()
                }
            },
        )
    }

    private fun switchTab(tabId: Int) {
        activeTabId = tabId
        val isWebTab = tabId == R.id.nav_notes || tabId == R.id.nav_guides || tabId == R.id.nav_games
        binding.youtubeContainer.visibility = if (tabId == R.id.nav_youtube) View.VISIBLE else View.GONE
        binding.webContainer.visibility = if (isWebTab) View.VISIBLE else View.GONE
        binding.settingsContainer.visibility = if (tabId == R.id.nav_settings) View.VISIBLE else View.GONE

        if (isWebTab) {
            val webTab = when (tabId) {
                R.id.nav_notes -> "notes"
                R.id.nav_guides -> "guides"
                else -> "games"
            }
            binding.tvWebTabTitle.text = when (tabId) {
                R.id.nav_notes -> "メモ"
                R.id.nav_guides -> "手順書"
                else -> "ゲーム (FC/SFC/PS)"
            }
            if (webReady) {
                binding.appWebView.evaluateJavascript("window.__slmAndroid?.setTab('$webTab')", null)
            }
            if (tabId == R.id.nav_games) {
                pushGamesStateToWebView()
            }
        }
        if (tabId == R.id.nav_guides && prefs.isSignedIn()) {
            refreshGuideIndexFromCloud()
        }
        if (tabId == R.id.nav_settings) {
            renderSettingsCategoryState()
            refreshSettingsUi()
        } else {
            activeSettingsCategory = null
        }
        if (tabId != R.id.nav_youtube) {
            isLandscapeMenuVisible = false
        }
        updateLandscapeViewingMode()
        updateKeepScreenOn()
        updateBackgroundPlaybackState()
        updatePictureInPictureParams()
    }

    private fun updateKeepScreenOn() {
        val keepOn = LandscapeModeEvaluator.shouldKeepScreenOn(
            isYoutubeTab = activeTabId == R.id.nav_youtube,
            hasVideo = currentVideoId.isNotBlank() || customView != null,
            isPaused = currentPaused,
            isActivityResumed = isActivityResumed,
        )
        if (keepOn) {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    private fun applyBackgroundPlaybackJsFlag() {
        binding.youtubeWebView.evaluateJavascript(
            YouTubeJsObserver.backgroundPlaybackScript(prefs.backgroundPlaybackEnabled),
            null,
        )
    }

    private fun updateBackgroundPlaybackState() {
        val enabled = prefs.backgroundPlaybackEnabled
        val isYoutubeTab = activeTabId == R.id.nav_youtube
        val hasVideo = currentVideoId.isNotBlank() || customView != null
        val keepInBg = BackgroundPlaybackEvaluator.shouldKeepPlayingInBackground(
            enabled = enabled,
            isYoutubeTab = isYoutubeTab,
            hasVideo = hasVideo,
            isPaused = currentPaused,
        )
        binding.youtubeWebView.keepPlayingInBackground = keepInBg

        if (!keepInBg) {
            stopMediaPlaybackService()
            return
        }

        if (BackgroundPlaybackEvaluator.shouldStartForegroundService(
                enabled = enabled,
                isYoutubeTab = isYoutubeTab,
                hasVideo = hasVideo,
                isPaused = currentPaused,
                isActivityResumed = isActivityResumed,
            )
        ) {
            startOrUpdateMediaPlaybackService()
        }
    }

    private fun startOrUpdateMediaPlaybackService() {
        val title = BackgroundPlaybackEvaluator.resolveNotificationTitle(currentTitle)
        if (isMediaServiceRunning && lastServiceTitle == title) return

        val intent = Intent(this, MediaPlaybackService::class.java).apply {
            action = MediaPlaybackService.ACTION_START
            putExtra(MediaPlaybackService.EXTRA_TITLE, title)
        }
        runCatching {
            ContextCompat.startForegroundService(this, intent)
        }.onSuccess {
            isMediaServiceRunning = true
            lastServiceTitle = title
        }.onFailure {
            isMediaServiceRunning = false
        }
    }

    private fun stopMediaPlaybackService() {
        if (!isMediaServiceRunning) return
        isMediaServiceRunning = false
        lastServiceTitle = ""
        runCatching {
            stopService(Intent(this, MediaPlaybackService::class.java))
        }
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (hasRequestedNotificationPermission) return
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        hasRequestedNotificationPermission = true
        notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    private fun updateLandscapeViewingMode() {
        val isLandscape = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        val isYoutubeTab = activeTabId == R.id.nav_youtube
        val isCustomView = customView != null
        if (!isLandscape || !isYoutubeTab || isCustomView || isMiniPlayer) {
            isLandscapeMenuVisible = false
        }

        val state = LandscapeModeEvaluator.evaluate(
            isLandscape = isLandscape,
            isYoutubeTab = isYoutubeTab,
            isCustomViewFullscreen = isCustomView,
            isMenuTemporarilyShown = isLandscapeMenuVisible,
            isInPictureInPictureMode = isInPictureInPictureMode,
            isMiniPlayer = isMiniPlayer,
        )

        isImmersiveModeActive = state.isImmersiveSystemBars
        val controller = WindowInsetsControllerCompat(window, window.decorView)
        if (state.isImmersiveSystemBars) {
            controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(WindowInsetsCompat.Type.systemBars())
        } else {
            controller.show(WindowInsetsCompat.Type.systemBars())
        }
        ViewCompat.requestApplyInsets(binding.mainLayout)

        binding.youtubeToolbar.visibility = if (state.hideChromeBars) View.GONE else View.VISIBLE
        binding.webToolbar.visibility = if (state.hideWebToolbar) View.GONE else View.VISIBLE
        binding.bottomNav.visibility = if (state.hideBottomNav) View.GONE else View.VISIBLE

        if (lastAppliedWebVideoFit != state.applyWebVideoFit) {
            lastAppliedWebVideoFit = state.applyWebVideoFit
            binding.youtubeWebView.evaluateJavascript(
                YouTubeJsObserver.landscapeFitScript(state.applyWebVideoFit),
                null,
            )
        }

        if (state.showOverlayControls) {
            val wasHidden = binding.landscapeOverlayControls.visibility != View.VISIBLE
            binding.landscapeOverlayControls.visibility = View.VISIBLE
            binding.btnLandscapeMenu.visibility = if (state.showMenuButton) View.VISIBLE else View.GONE
            binding.btnLandscapeMenu.text = if (isLandscapeMenuVisible) "隠す" else "メニュー"
            updateLandscapeLockButton()
            if (wasHidden) {
                scheduleOverlayDim()
            }
        } else {
            overlayHandler.removeCallbacks(dimOverlayRunnable)
            binding.landscapeOverlayControls.animate().cancel()
            binding.landscapeOverlayControls.visibility = View.GONE
        }
    }

    private fun updateLandscapeLockButton() {
        binding.btnLandscapeLock.text = if (isOrientationLocked) "固定中" else "横固定"
    }

    private fun scheduleOverlayDim() {
        overlayHandler.removeCallbacks(dimOverlayRunnable)
        binding.landscapeOverlayControls.animate().cancel()
        binding.landscapeOverlayControls.alpha = 0.85f
        overlayHandler.postDelayed(dimOverlayRunnable, 3500L)
    }

    private fun startQrCodeScan() {
        binding.btnScanQr.isEnabled = false
        val options = GmsBarcodeScannerOptions.Builder()
            .setBarcodeFormats(Barcode.FORMAT_QR_CODE)
            .enableAutoZoom()
            .build()
        val scanner = GmsBarcodeScanning.getClient(this, options)
        scanner.startScan()
            .addOnSuccessListener { barcode ->
                binding.btnScanQr.isEnabled = true
                when (val result = OAuthQrConfigParser.parse(barcode.rawValue)) {
                    is OAuthQrParseResult.Success -> {
                        val config = result.config
                        binding.etClientId.setText(config.clientId)
                        binding.etClientSecret.setText(config.clientSecret)
                        binding.etFolderName.setText(config.folderName)
                        applyAndSaveSettings(config.clientId, config.clientSecret, config.folderName)
                        if (config.refreshToken.isNotEmpty()) {
                            prefs.refreshToken = config.refreshToken
                            prefs.accessToken = null
                            prefs.tokenExpiresAtMs = 0L
                            prefs.recordAuthSuccess(SecurePrefs.AUTH_METHOD_LOOPBACK)
                            drive.invalidateCache()
                            refreshSettingsUi()
                            val msg = "QRコードからログイン情報を読み込みました。同期を開始します。"
                            binding.tvAuthStatus.text = msg
                            Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
                            syncAll(silent = false)
                        } else {
                            refreshSettingsUi()
                            val msg = "QRコードから設定を読み込みました。「Google サインイン」を押してください。"
                            binding.tvAuthStatus.text = msg
                            Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
                        }
                    }
                    is OAuthQrParseResult.Error -> {
                        binding.tvAuthStatus.text = result.message
                        Toast.makeText(this, result.message, Toast.LENGTH_LONG).show()
                    }
                }
            }
            .addOnCanceledListener {
                binding.btnScanQr.isEnabled = true
            }
            .addOnFailureListener { e ->
                binding.btnScanQr.isEnabled = true
                val msg = e.localizedMessage?.takeIf { it.isNotBlank() }
                    ?.let { "QRコードの読み取りに失敗しました: $it" }
                    ?: "QRコードの読み取りに失敗しました"
                binding.tvAuthStatus.text = msg
                Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
            }
    }

    private fun saveSettingsFromUi() {
        applyAndSaveSettings(
            clientId = binding.etClientId.text?.toString().orEmpty(),
            clientSecret = binding.etClientSecret.text?.toString().orEmpty(),
            folderName = binding.etFolderName.text?.toString().orEmpty(),
        )
        prefs.nasHostPrimary = binding.etNasHostPrimary.text?.toString().orEmpty()
        prefs.nasHostSecondary = binding.etNasHostSecondary.text?.toString().orEmpty()
        prefs.nasShareName = binding.etNasShareName.text?.toString().orEmpty()
        prefs.nasFolderPath = binding.etNasFolderPath.text?.toString().orEmpty()
        prefs.nasUsername = binding.etNasUsername.text?.toString().orEmpty()
        prefs.nasPassword = binding.etNasPassword.text?.toString().orEmpty()
    }

    private fun currentNasConfig(): NasConfig = NasConfig(
        hostPrimary = prefs.nasHostPrimary,
        hostSecondary = prefs.nasHostSecondary,
        shareName = prefs.nasShareName,
        folderPath = prefs.nasFolderPath,
        username = prefs.nasUsername,
        password = prefs.nasPassword,
    )

    private fun testNasConnectionFromUi() {
        saveSettingsFromUi()
        binding.btnTestNasConnection.isEnabled = false
        binding.tvNasConnectionStatus.text = "NAS に接続テスト中…"
        val config = currentNasConfig()
        val psBoxartsDir = EmulatorPaths.boxartsDir(filesDir, EmulatorConsole.PS)
        lifecycleScope.launch(Dispatchers.IO) {
            val result = runCatching { SmbNasClient.listPsRomGames(config, psBoxartsDir) }
            withContext(Dispatchers.Main) {
                binding.btnTestNasConnection.isEnabled = true
                result.onSuccess { res ->
                    cache.writeNasPsCatalogJson(PsNasCatalog.serializeCatalog(res.games))
                    prefs.nasLastConnectedHost = res.connectedHost
                    val status = "接続成功: ${res.connectedHost}（${res.games.size} 本のゲームを検出）"
                    prefs.nasConnectionStatus = status
                    binding.tvNasConnectionStatus.text = status
                    pushGamesStateToWebView()
                    Toast.makeText(this@MainActivity, status, Toast.LENGTH_SHORT).show()
                }.onFailure { err ->
                    val status = err.message ?: SmbNasClient.ERROR_UNREACHABLE
                    prefs.nasConnectionStatus = status
                    binding.tvNasConnectionStatus.text = status
                }
            }
        }
    }

    private fun applyAndSaveSettings(clientId: String, clientSecret: String, folderName: String) {
        val prevId = prefs.clientId
        val newId = clientId.trim()
        prefs.clientId = newId
        prefs.clientSecret = clientSecret.trim()
        prefs.folderName = folderName.trim()
        if (prevId != newId) {
            prefs.clearTokens()
            drive.invalidateCache()
        }
    }

    private fun openSettingsCategory(category: SettingsCategory) {
        activeSettingsCategory = category
        renderSettingsCategoryState()
        binding.settingsContainer.scrollTo(0, 0)
    }

    private fun closeSettingsCategory() {
        activeSettingsCategory = null
        renderSettingsCategoryState()
        binding.settingsContainer.scrollTo(0, 0)
    }

    private fun renderSettingsCategoryState() {
        val category = activeSettingsCategory
        if (category == null) {
            binding.settingsCategoryList.visibility = View.VISIBLE
            binding.settingsDetailContainer.visibility = View.GONE
            return
        }
        binding.settingsCategoryList.visibility = View.GONE
        binding.settingsDetailContainer.visibility = View.VISIBLE
        binding.tvSettingsDetailTitle.text = category.title
        binding.settingsCategoryCommon.visibility =
            if (category == SettingsCategory.COMMON) View.VISIBLE else View.GONE
        binding.settingsCategoryFc.visibility =
            if (category == SettingsCategory.FC) View.VISIBLE else View.GONE
        binding.settingsCategorySfc.visibility =
            if (category == SettingsCategory.SFC) View.VISIBLE else View.GONE
        binding.settingsCategoryPs.visibility =
            if (category == SettingsCategory.PS) View.VISIBLE else View.GONE
        binding.settingsCategoryLogs.visibility =
            if (category == SettingsCategory.LOGS_AND_OTHER) View.VISIBLE else View.GONE
    }

    private fun refreshSettingsUi() {
        if (binding.etClientId.text.isNullOrEmpty() && prefs.clientId.isNotBlank()) {
            binding.etClientId.setText(prefs.clientId)
        }
        if (binding.etClientSecret.text.isNullOrEmpty() && prefs.clientSecret.isNotBlank()) {
            binding.etClientSecret.setText(prefs.clientSecret)
        }
        if (binding.etFolderName.text.isNullOrEmpty()) {
            binding.etFolderName.setText(prefs.folderName)
        }

        val signedIn = prefs.isSignedIn()
        val effectiveMethod = prefs.effectiveAuthMethod()
        binding.btnSignOut.visibility = if (signedIn) View.VISIBLE else View.GONE
        binding.btnSyncNow.isEnabled = signedIn && !syncing
        if (signedIn) {
            binding.btnSignIn.text = "Google サインイン"
            binding.tvAuthRetryHint.visibility = View.GONE
        } else {
            binding.tvAuthRetryHint.visibility = View.GONE
        }
        binding.tvAuthStatus.text = GoogleDriveAuthManager.formatAuthStatusText(
            effectiveMethod = effectiveMethod,
            lastSuccessAtMs = prefs.lastAuthSuccessAtMs,
            hasLoopbackCredentials = prefs.hasCredentials(),
        )
        binding.tvSaveSyncStatus.text = when {
            !prefs.lastSaveSyncStatus.isNullOrBlank() -> prefs.lastSaveSyncStatus
            signedIn -> "セーブ同期: 未実行"
            else -> "セーブ同期: 未サインイン"
        }
        binding.tvCurrentVersion.text = "現在のバージョン: v${BuildConfig.VERSION_NAME} (code ${BuildConfig.VERSION_CODE})"
        val bgEnabled = prefs.backgroundPlaybackEnabled
        if (binding.switchBackgroundPlayback.isChecked != bgEnabled) {
            binding.switchBackgroundPlayback.isChecked = bgEnabled
        }
        val pipEnabled = prefs.pipEnabled
        if (binding.switchPip.isChecked != pipEnabled) {
            binding.switchPip.isChecked = pipEnabled
        }
        val useMesen2 = emulatorPrefs.fcEmulatorEngine == EmulatorPrefs.ENGINE_MESEN2
        val targetEngineId = if (useMesen2) R.id.rbFcMesen2 else R.id.rbFcFceumm
        if (binding.rgFcEmulatorEngine.checkedRadioButtonId != targetEngineId) {
            binding.rgFcEmulatorEngine.check(targetEngineId)
        }
        val showFps = emulatorPrefs.mesenShowFps
        if (binding.switchMesenShowFps.isChecked != showFps) {
            binding.switchMesenShowFps.isChecked = showFps
        }
        val targetRunAheadId = when (emulatorPrefs.sfcRunAheadFrames) {
            EmulatorPrefs.RUN_AHEAD_1_FRAME -> R.id.rbSfcRunAhead1
            EmulatorPrefs.RUN_AHEAD_2_FRAMES -> R.id.rbSfcRunAhead2
            else -> R.id.rbSfcRunAheadOff
        }
        if (binding.rgSfcRunAhead.checkedRadioButtonId != targetRunAheadId) {
            binding.rgSfcRunAhead.check(targetRunAheadId)
        }
        binding.tvPsBiosStatus.text = PsBiosManager.formatBiosStatus(filesDir)
        val targetPsRendererId = if (emulatorPrefs.psRendererMode == PsRendererLogic.RENDERER_SOFTWARE) {
            R.id.rbPsRendererSoftware
        } else {
            R.id.rbPsRendererHardware
        }
        if (binding.rgPsRenderer.checkedRadioButtonId != targetPsRendererId) {
            binding.rgPsRenderer.check(targetPsRendererId)
        }
        val targetPsResId = when (emulatorPrefs.psResolutionScale) {
            1 -> R.id.rbPsRes1x
            3 -> R.id.rbPsRes3x
            4 -> R.id.rbPsRes4x
            else -> R.id.rbPsRes2x
        }
        if (binding.rgPsResolutionScale.checkedRadioButtonId != targetPsResId) {
            binding.rgPsResolutionScale.check(targetPsResId)
        }
        val psPgxp = emulatorPrefs.psPgxpEnabled
        if (binding.switchPsPgxp.isChecked != psPgxp) {
            binding.switchPsPgxp.isChecked = psPgxp
        }
        binding.btnPsTextureFilter.text = PsRendererLogic.textureFilterLabel(emulatorPrefs.psTextureFilter)
        val psTrueColor = emulatorPrefs.psTrueColorEnabled
        if (binding.switchPsTrueColor.isChecked != psTrueColor) {
            binding.switchPsTrueColor.isChecked = psTrueColor
        }
        val psWidescreen = emulatorPrefs.psWidescreenHackEnabled
        if (binding.switchPsWidescreen.isChecked != psWidescreen) {
            binding.switchPsWidescreen.isChecked = psWidescreen
        }
        val targetAspectId = when (emulatorPrefs.psAspectRatio) {
            PsRendererLogic.ASPECT_RATIO_16_9 -> R.id.rbPsAspect16_9
            PsRendererLogic.ASPECT_RATIO_STRETCH -> R.id.rbPsAspectStretch
            else -> R.id.rbPsAspectAuto
        }
        if (binding.rgPsAspectRatio.checkedRadioButtonId != targetAspectId) {
            binding.rgPsAspectRatio.check(targetAspectId)
        }
        updatePsQualityEnabledState(emulatorPrefs.psRendererMode)
        val psShowFps = emulatorPrefs.psShowFps
        if (binding.switchPsShowFps.isChecked != psShowFps) {
            binding.switchPsShowFps.isChecked = psShowFps
        }
        val psFastCpu = emulatorPrefs.psFastCpuEnabled
        if (binding.switchPsFastCpu.isChecked != psFastCpu) {
            binding.switchPsFastCpu.isChecked = psFastCpu
        }
        val psLrLatch = emulatorPrefs.psLrLatchEnabled
        if (binding.switchPsLrLatch.isChecked != psLrLatch) {
            binding.switchPsLrLatch.isChecked = psLrLatch
        }
        binding.tvPsCrashLog.text = PsCrashLogger.readLatestSummary(filesDir)
        if (!nasFieldsInitialized) {
            binding.etNasHostPrimary.setText(prefs.nasHostPrimary)
            binding.etNasHostSecondary.setText(prefs.nasHostSecondary)
            binding.etNasShareName.setText(prefs.nasShareName)
            binding.etNasFolderPath.setText(prefs.nasFolderPath)
            binding.etNasUsername.setText(prefs.nasUsername)
            binding.etNasPassword.setText(prefs.nasPassword)
            nasFieldsInitialized = true
        }
        binding.tvNasConnectionStatus.text = when {
            prefs.nasConnectionStatus.isNotBlank() -> prefs.nasConnectionStatus
            prefs.nasLastConnectedHost.isNotBlank() -> "接続先: ${prefs.nasLastConnectedHost}"
            else -> "NAS 接続状態: 未確認"
        }
    }

    private fun updatePsQualityEnabledState(rendererMode: String) {
        val enabled = PsRendererLogic.normalizeRendererMode(rendererMode) == PsRendererLogic.RENDERER_HARDWARE
        binding.tvPsQualitySoftwareNotice.visibility = if (enabled) View.GONE else View.VISIBLE
        binding.llPsQualityContainer.alpha = if (enabled) 1.0f else 0.45f
        val radioGroups = listOf(binding.rgPsResolutionScale, binding.rgPsAspectRatio)
        for (rg in radioGroups) {
            rg.isEnabled = enabled
            for (i in 0 until rg.childCount) {
                rg.getChildAt(i).isEnabled = enabled
            }
        }
        binding.switchPsPgxp.isEnabled = enabled
        binding.btnPsTextureFilter.isEnabled = enabled
        binding.switchPsTrueColor.isEnabled = enabled
        binding.switchPsWidescreen.isEnabled = enabled
    }

    private fun resolveDisplayName(uri: Uri): String? {
        return contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (idx >= 0 && cursor.moveToFirst()) cursor.getString(idx) else null
        }
    }

    private fun importPsBiosFromUri(uri: Uri) {
        lifecycleScope.launch(Dispatchers.IO) {
            val result = runCatching {
                val fileName = PsBiosManager.sanitizeFileName(resolveDisplayName(uri))
                val biosDir = EmulatorPaths.psBiosDir(filesDir).apply { mkdirs() }
                val tmpFile = File(EmulatorPaths.tempDir(filesDir).apply { mkdirs() }, "bios_import.tmp")
                contentResolver.openInputStream(uri)?.use { input ->
                    tmpFile.outputStream().use { out -> input.copyTo(out) }
                } ?: throw IllegalStateException("BIOS ファイルを開けませんでした")

                val size = tmpFile.length()
                if (!PsBiosManager.isValidBiosSize(size)) {
                    tmpFile.delete()
                    throw IllegalStateException("PS1 の BIOS ファイルではありません（512KB 以上のファイルを選んでください）")
                }

                val destFile = File(biosDir, fileName)
                if (!tmpFile.renameTo(destFile)) {
                    tmpFile.copyTo(destFile, overwrite = true)
                    tmpFile.delete()
                }
                fileName
            }
            withContext(Dispatchers.Main) {
                result.onSuccess { fileName ->
                    refreshSettingsUi()
                    Toast.makeText(this@MainActivity, "PS BIOS ($fileName) を取り込みました", Toast.LENGTH_SHORT).show()
                }.onFailure { err ->
                    Toast.makeText(this@MainActivity, err.message ?: "BIOS 取り込みに失敗しました", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun importPsRomsFromUris(uris: List<Uri>) {
        lifecycleScope.launch(Dispatchers.IO) {
            val allowedExts = setOf("cue", "bin", "chd", "iso", "m3u", "zip", "7z", "rar")
            var importedCount = 0
            val errors = mutableListOf<String>()
            val psRomsDir = EmulatorPaths.romsDir(filesDir, EmulatorConsole.PS).apply { mkdirs() }
            val tmpDir = EmulatorPaths.tempDir(filesDir).apply { mkdirs() }

            for (uri in uris) {
                val rawName = resolveDisplayName(uri) ?: continue
                val safeName = rawName.substringAfterLast('/').substringAfterLast('\\')
                val ext = safeName.substringAfterLast('.', "").lowercase()
                if (ext !in allowedExts) {
                    errors.add("$safeName: 非対応の形式です")
                    continue
                }
                runCatching {
                    val tmpFile = File(tmpDir, "ps_import_${System.nanoTime()}.$ext")
                    contentResolver.openInputStream(uri)?.use { input ->
                        tmpFile.outputStream().use { out -> input.copyTo(out) }
                    } ?: throw IllegalStateException("ファイルを開けません")

                    try {
                        when (ext) {
                            "zip" -> ArchiveExtractor.extractFlatZip(tmpFile, psRomsDir)
                            "7z" -> ArchiveExtractor.extractFlat7z(tmpFile, psRomsDir)
                            "rar" -> ArchiveExtractor.extractFlatRar(tmpFile, psRomsDir)
                            else -> {
                                val dest = File(psRomsDir, safeName)
                                if (!tmpFile.renameTo(dest)) {
                                    tmpFile.copyTo(dest, overwrite = true)
                                }
                            }
                        }
                        importedCount++
                    } finally {
                        tmpFile.delete()
                    }
                }.onFailure { err ->
                    errors.add("$safeName: ${err.message ?: "失敗"}")
                }
            }

            withContext(Dispatchers.Main) {
                pushGamesStateToWebView()
                val msg = when {
                    importedCount > 0 && errors.isEmpty() -> "PS ROM を $importedCount 件取り込みました"
                    importedCount > 0 -> "PS ROM を $importedCount 件取り込みました（一部エラー: ${errors.first()}）"
                    errors.isNotEmpty() -> errors.first()
                    else -> "取り込めるファイルがありませんでした"
                }
                Toast.makeText(this@MainActivity, msg, Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun resumeVideoInWebView(state: PlaybackState) {
        if (isMiniPlayer) {
            exitMiniPlayer()
        }
        pendingResumeSeek = state
        if (currentVideoId == state.videoId) {
            binding.youtubeWebView.evaluateJavascript(
                YouTubeJsObserver.seekScript(state.videoId, state.positionSeconds),
                null,
            )
            pendingResumeSeek = null
        } else {
            binding.youtubeWebView.loadUrl(YouTubeUrlParser.buildMobileUrl(state.videoId, state.positionSeconds))
        }
    }

    private fun showShortcutsDialog() {
        val book = SyncMerger.parseShortcutBook(cache.readShortcuts())
        if (book.items.isEmpty() && book.folders.isEmpty()) {
            Toast.makeText(this, "ショートカットがありません。同期を実行してください。", Toast.LENGTH_SHORT).show()
            return
        }
        ShortcutSheetDialog(this, book) { url ->
            if (isMiniPlayer) {
                exitMiniPlayer()
            }
            binding.youtubeWebView.loadUrl(url)
        }.show()
    }

    private fun persistPlayback(
        videoId: String,
        title: String,
        positionSeconds: Double,
        url: String,
        forceUpload: Boolean,
    ) {
        if (videoId.isBlank()) return
        val now = Instant.now().toString()
        val state = PlaybackState(
            schemaVersion = 1,
            videoId = videoId,
            title = title,
            positionSeconds = positionSeconds,
            updatedAt = now,
            device = PlaybackResumeEvaluator.LOCAL_DEVICE,
            url = url.ifBlank { YouTubeUrlParser.buildMobileUrl(videoId) },
        )
        cache.writeYoutubeState(PlaybackResumeEvaluator.toJson(state))
        prefs.lastLocalSavedAt = now

        if (!forceUpload || !prefs.isSignedIn()) return
        lifecycleScope.launch {
            runCatching {
                val folder = prefs.folderName
                val remoteRaw = drive.readRootFile(folder, "youtube-state.json")
                val remote = PlaybackResumeEvaluator.parsePlaybackState(remoteRaw)
                if (PlaybackResumeEvaluator.shouldUploadPlayback(state, remote)) {
                    drive.writeRootFile(folder, "youtube-state.json", PlaybackResumeEvaluator.toJson(state))
                }
            }
        }
    }

    private fun persistCurrentPlayback(forceUpload: Boolean) {
        persistPlayback(currentVideoId, currentTitle, currentPositionSeconds, currentUrl, forceUpload)
    }

    private fun syncAll(silent: Boolean) {
        refreshNasPsCatalogAsync()
        if (syncing) return
        if (!prefs.isSignedIn()) {
            if (!silent) {
                Toast.makeText(this, "設定タブから Google にサインインしてください", Toast.LENGTH_SHORT).show()
                binding.bottomNav.selectedItemId = R.id.nav_settings
            }
            return
        }
        syncing = true
        binding.btnSyncNow.isEnabled = false
        setSyncStatus("同期中…")
        val folder = prefs.folderName
        val now = Instant.now().toString()

        lifecycleScope.launch {
            val errors = mutableListOf<String>()
            try {
                if (!silent) {
                    try {
                        authManager.getValidAccessToken()
                    } catch (e: AuthorizationResolutionException) {
                        val req = IntentSenderRequest.Builder(e.pendingIntent.intentSender).build()
                        authorizationLauncher.launch(req)
                        setSyncStatus("Google の追加承認が必要です")
                        return@launch
                    } catch (e: Exception) {
                        setSyncStatus(e.message ?: "サインインの確認に失敗しました")
                        return@launch
                    }
                }

                // 1. YouTube playback state
                runCatching {
                    val local = PlaybackResumeEvaluator.parsePlaybackState(cache.readYoutubeState())
                    val remoteRaw = drive.readRootFile(folder, "youtube-state.json")
                    val remote = PlaybackResumeEvaluator.parsePlaybackState(remoteRaw)
                    if (PlaybackResumeEvaluator.shouldShowResumePopup(
                            remote = remote,
                            currentVideoId = currentVideoId.ifBlank { null },
                            currentPositionSeconds = currentPositionSeconds,
                            lastLocalSavedAt = prefs.lastLocalSavedAt,
                            lastAppliedRemoteAt = prefs.lastAppliedRemoteAt,
                        )
                    ) {
                        showResumePopup(remote!!)
                    } else if (local != null && PlaybackResumeEvaluator.shouldUploadPlayback(local, remote)) {
                        drive.writeRootFile(folder, "youtube-state.json", PlaybackResumeEvaluator.toJson(local))
                    }
                }.onFailure { errors.add(it.message ?: "再生位置の同期に失敗") }

                // 2. YouTube shortcuts
                runCatching {
                    val remoteShortcuts = drive.readRootFile(folder, "youtube-shortcuts.json")
                    val merged = SyncMerger.mergeShortcuts(cache.readShortcuts(), remoteShortcuts, now)
                    cache.writeShortcuts(merged.filePayloadJson)
                    if (merged.shouldUpload) {
                        drive.writeRootFile(folder, "youtube-shortcuts.json", merged.filePayloadJson)
                    }
                }.onFailure { errors.add(it.message ?: "ショートカットの同期に失敗") }

                // 3. Notes
                runCatching {
                    val webNotesJson = readWebNotesJson() ?: cache.readNotesArray()
                    val remoteNotes = drive.readRootFile(folder, "notes.json")
                    val merged = SyncMerger.mergeNotes(webNotesJson, remoteNotes, now)
                    cache.writeNotesArray(merged.mergedArrayJson)
                    if (merged.shouldUpload) {
                        drive.writeRootFile(folder, "notes.json", merged.filePayloadJson)
                    }
                    pushNotesToWebView(merged.mergedArrayJson)
                }.onFailure { errors.add(it.message ?: "メモの同期に失敗") }

                // 4. Guides index
                runCatching {
                    val indexJson = drive.readGuideIndex(folder)
                    if (!indexJson.isNullOrBlank()) {
                        cache.writeGuideIndex(indexJson)
                        pushGuideIndexToWebView(indexJson)
                    }
                }.onFailure { errors.add(it.message ?: "手順書の同期に失敗") }

                // 5. Emulator favorites
                runCatching {
                    val remoteFavorites = drive.readRootFile(folder, "emulator-favorites.json")
                    val localEntries = emulatorPrefs.getFavoriteEntries(now)
                    val merged = SyncMerger.mergeEmulatorFavorites(localEntries, remoteFavorites, now)
                    if (merged.localChanged) {
                        emulatorPrefs.applySyncedFavoriteEntries(merged.mergedEntries)
                        pushGamesStateToWebView()
                    }
                    if (merged.shouldUpload) {
                        drive.writeRootFile(folder, "emulator-favorites.json", merged.filePayloadJson)
                    }
                }.onFailure { errors.add(it.message ?: "ゲームお気に入りの同期に失敗") }

                // 6. FC / SFC in-game saves (bidirectional)
                runCatching {
                    val saveManager = EmulatorSaveSyncManager(
                        filesDir = filesDir,
                        prefs = prefs,
                        drive = drive,
                    )
                    saveManager.syncAllSaves()
                }.onSuccess { result ->
                    prefs.recordSaveSyncSuccess(result.summaryDetail())
                }.onFailure { err ->
                    if (err is DriveApiException) {
                        Log.e("SaveSync", "syncAll saves failed: status=${err.status} body=${err.responseBody}", err)
                    } else {
                        Log.e("SaveSync", "syncAll saves failed: ${err.message}", err)
                    }
                    val formatted = EmulatorSaveSyncLogic.formatSaveSyncError(err)
                    prefs.recordSaveSyncFailure(formatted)
                    errors.add(formatted)
                }

                setSyncStatus(if (errors.isEmpty()) "同期完了" else errors.first())
            } finally {
                syncing = false
                refreshSettingsUi()
            }
        }
    }

    private fun refreshGuideIndexFromCloud() {
        if (!prefs.isSignedIn() || refreshingGuides || syncing) return
        refreshingGuides = true
        setSyncStatus("手順書を確認中…")
        val folder = prefs.folderName
        lifecycleScope.launch {
            try {
                runCatching { drive.readGuideIndex(folder) }
                    .onSuccess { indexJson ->
                        if (!indexJson.isNullOrBlank()) {
                            cache.writeGuideIndex(indexJson)
                            pushGuideIndexToWebView(indexJson)
                            setSyncStatus("手順書を更新しました")
                        } else {
                            setSyncStatus("同期完了")
                        }
                    }
                    .onFailure { err ->
                        setSyncStatus(err.message ?: "手順書の取得に失敗")
                    }
            } finally {
                refreshingGuides = false
            }
        }
    }

    private fun showResumePopup(remote: PlaybackState) {
        pendingResumeCandidate = remote
        binding.tvResumeTitle.text = remote.title.ifBlank { remote.videoId }
        binding.tvResumePosition.text = "${YouTubeUrlParser.formatPosition(remote.positionSeconds)} ・ タップして再生"
        binding.resumePopupCard.visibility = if (isMiniPlayer || isInPictureInPictureMode) View.GONE else View.VISIBLE
    }

    private fun setSyncStatus(text: String) {
        binding.tvYoutubeStatus.text = text
        binding.tvWebSyncStatus.text = text
    }

    private suspend fun readWebNotesJson(): String? = withContext(Dispatchers.Main) {
        if (!webReady) return@withContext null
        kotlinx.coroutines.suspendCancellableCoroutine { cont ->
            binding.appWebView.evaluateJavascript("window.__slmAndroid?.getNotesJson() ?? ''") { raw ->
                val decoded = decodeJsString(raw)
                cont.resume(decoded.takeIf { it.isNotBlank() && it != "null" }, null)
            }
        }
    }

    private fun pushNotesToWebView(notesArrayJson: String) {
        if (!webReady) return
        val quoted = JSONObject.quote(notesArrayJson)
        binding.appWebView.post {
            binding.appWebView.evaluateJavascript("window.__slmAndroid?.setNotes($quoted)", null)
        }
    }

    private fun pushGuideIndexToWebView(indexJson: String) {
        if (!webReady) return
        val quoted = JSONObject.quote(indexJson)
        binding.appWebView.post {
            binding.appWebView.evaluateJavascript("window.__slmAndroid?.setGuideEntries($quoted)", null)
        }
    }

    private fun checkAppUpdate(auto: Boolean) {
        if (!auto) {
            binding.tvUpdateStatus.text = "更新を確認しています…"
        }
        lifecycleScope.launch {
            when (val result = updater.checkForUpdate()) {
                is UpdateCheckResult.Available -> {
                    availableRelease = result.release
                    binding.btnInstallUpdate.visibility = View.VISIBLE
                    binding.tvUpdateStatus.text = "新しいバージョン v${result.release.versionName} が利用可能です。\n${result.release.releaseNotes}".trim()
                    if (auto) {
                        Toast.makeText(
                            this@MainActivity,
                            "新しいバージョン v${result.release.versionName} があります（設定から更新できます）",
                            Toast.LENGTH_LONG,
                        ).show()
                    }
                }
                is UpdateCheckResult.UpToDate -> {
                    availableRelease = null
                    binding.btnInstallUpdate.visibility = View.GONE
                    if (!auto) {
                        binding.tvUpdateStatus.text = "最新バージョン (v${result.currentVersionName}) です。"
                    }
                }
                is UpdateCheckResult.Error -> {
                    if (!auto) {
                        binding.tvUpdateStatus.text = result.message
                    }
                }
            }
        }
    }

    private fun decodeJsString(raw: String?): String {
        if (raw.isNullOrBlank() || raw == "null") return ""
        return runCatching { JSONObject("{\"v\":$raw}").optString("v", "") }.getOrDefault("")
    }

    inner class YouTubeNativeBridge {
        @JavascriptInterface
        fun onPlayerState(
            videoId: String,
            title: String,
            positionSeconds: Double,
            paused: Boolean,
            url: String,
            reason: String,
        ) {
            runOnUiThread {
                val prevVid = currentVideoId
                val prevTitle = currentTitle
                val prevPos = currentPositionSeconds
                val prevUrl = currentUrl
                currentVideoId = videoId
                currentTitle = title
                currentPositionSeconds = positionSeconds
                currentPaused = paused
                currentUrl = url
                recordBrowseUrlIfApplicable(url)
                updateYoutubePullToRefreshEnabled()
                if (isMiniPlayer) {
                    updateMiniPlayerPlayPauseIcon()
                }
                updateKeepScreenOn()
                updateBackgroundPlaybackState()
                updatePictureInPictureParams()
                if (!paused && videoId.isNotBlank() && prefs.backgroundPlaybackEnabled && isActivityResumed) {
                    requestNotificationPermissionIfNeeded()
                }

                if (videoId.isNotBlank() && (reason == "pause" || reason == "ended" || reason == "background")) {
                    persistCurrentPlayback(forceUpload = true)
                } else if (reason == "navigate" && prevVid.isNotBlank() && prevVid != videoId) {
                    val key = "$prevVid:${prevPos.toInt()}"
                    if (key != lastSyncedVideoKey) {
                        lastSyncedVideoKey = key
                        persistPlayback(prevVid, prevTitle, prevPos, prevUrl, forceUpload = true)
                    }
                }
            }
        }
    }

    inner class AppWebBridge {
        @JavascriptInterface
        fun onWebReady() {
            runOnUiThread {
                webReady = true
                cache.readNotesArray()?.let { pushNotesToWebView(it) }
                cache.readGuideIndex()?.let { pushGuideIndexToWebView(it) }
                pushGamesStateToWebView()
                refreshNasPsCatalogAsync()
                if (activeTabId == R.id.nav_notes || activeTabId == R.id.nav_guides || activeTabId == R.id.nav_games) {
                    val tab = when (activeTabId) {
                        R.id.nav_notes -> "notes"
                        R.id.nav_guides -> "guides"
                        else -> "games"
                    }
                    binding.appWebView.evaluateJavascript("window.__slmAndroid?.setTab('$tab')", null)
                }
            }
        }

        @JavascriptInterface
        fun onNotesChanged(notesJson: String) {
            cache.writeNotesArray(notesJson)
        }

        @JavascriptInterface
        fun onRequestSync() {
            runOnUiThread {
                refreshNasPsCatalogAsync()
                if (prefs.isSignedIn()) {
                    syncAll(silent = true)
                }
            }
        }

        @JavascriptInterface
        fun onOpenGuide(fileName: String) {
            lifecycleScope.launch {
                var docJson = cache.readGuideFile(fileName)
                var errorMsg: String? = null
                if (prefs.isSignedIn()) {
                    runCatching {
                        drive.readGuideFile(prefs.folderName, fileName)
                    }.onSuccess { fetched ->
                        if (!fetched.isNullOrBlank()) {
                            docJson = fetched
                            cache.writeGuideFile(fileName, fetched)
                        }
                    }.onFailure { err ->
                        if (docJson == null) errorMsg = err.message
                    }
                } else if (docJson == null) {
                    errorMsg = "オフラインキャッシュに手順書がありません。設定からサインインして同期してください。"
                }

                val qDoc = if (docJson != null) JSONObject.quote(docJson) else "null"
                val qErr = if (errorMsg != null) JSONObject.quote(errorMsg) else "null"
                withContext(Dispatchers.Main) {
                    binding.appWebView.evaluateJavascript("window.__slmAndroid?.showGuideDocument($qDoc, $qErr)", null)
                }
            }
        }

        @JavascriptInterface
        fun onRequestGamesState() {
            runOnUiThread { pushGamesStateToWebView() }
        }

        @JavascriptInterface
        fun onInstallRomPack(consoleId: String) {
            val console = EmulatorConsole.fromId(consoleId) ?: return
            runOnUiThread {
                if (romPackInstallJob?.isActive == true) {
                    Toast.makeText(this@MainActivity, "別のパックを導入中です。", Toast.LENGTH_SHORT).show()
                    return@runOnUiThread
                }
                romPackInstallJob = lifecycleScope.launch {
                    runCatching {
                        romPackInstaller.installConsolePack(console) { progress ->
                            runOnUiThread { pushEmulatorProgressToWebView(progress) }
                        }
                    }
                    pushGamesStateToWebView()
                }
            }
        }

        @JavascriptInterface
        fun onCancelRomPackInstall() {
            romPackInstaller.requestCancel()
            psNasDownloader.requestCancel()
        }

        @JavascriptInterface
        fun onDeleteRomPack(consoleId: String) {
            val console = EmulatorConsole.fromId(consoleId) ?: return
            lifecycleScope.launch(Dispatchers.IO) {
                romPackInstaller.deleteConsolePack(console)
                withContext(Dispatchers.Main) {
                    pushGamesStateToWebView()
                    Toast.makeText(this@MainActivity, "${console.displayName} パックを削除しました。", Toast.LENGTH_SHORT).show()
                }
            }
        }

        @JavascriptInterface
        fun onImportPsRoms() {
            runOnUiThread {
                psRomPickerLauncher.launch(arrayOf("*/*"))
            }
        }

        @JavascriptInterface
        fun onDownloadNasPsGame(nasGameId: String) {
            runOnUiThread {
                if (romPackInstallJob?.isActive == true || nasPsDownloadJob?.isActive == true) {
                    Toast.makeText(this@MainActivity, "別のダウンロードを実行中です。", Toast.LENGTH_SHORT).show()
                    return@runOnUiThread
                }
                val catalog = PsNasCatalog.parseCatalog(cache.readNasPsCatalogJson())
                val game = catalog.firstOrNull { it.gameId == nasGameId }
                if (game == null) {
                    Toast.makeText(this@MainActivity, "NAS のゲーム情報が見つかりません。同期してからお試しください。", Toast.LENGTH_SHORT).show()
                    return@runOnUiThread
                }
                val config = currentNasConfig()
                val preferredHost = prefs.nasLastConnectedHost.ifBlank { null }
                nasPsDownloadJob = lifecycleScope.launch {
                    runCatching {
                        psNasDownloader.downloadAndInstall(game, config, preferredHost) { progress ->
                            runOnUiThread { pushEmulatorProgressToWebView(progress) }
                        }
                    }
                    pushGamesStateToWebView()
                }
            }
        }

        @JavascriptInterface
        fun onDeletePsGame(fileName: String) {
            lifecycleScope.launch(Dispatchers.IO) {
                val deleted = PsNasCatalog.deleteLocalPsGame(filesDir, fileName)
                withContext(Dispatchers.Main) {
                    pushGamesStateToWebView()
                    val title = RomLibraryManager.formatDisplayTitle(fileName)
                    val msg = if (deleted) {
                        "「$title」を端末から削除しました（NAS とメモリーカードは残っています）"
                    } else {
                        "端末内の ROM ファイルが見つかりませんでした"
                    }
                    Toast.makeText(this@MainActivity, msg, Toast.LENGTH_SHORT).show()
                }
            }
        }

        @JavascriptInterface
        fun onToggleFavoriteGame(consoleId: String, fileName: String) {
            val console = EmulatorConsole.fromId(consoleId) ?: return
            emulatorPrefs.toggleFavorite(console, fileName)
            runOnUiThread { pushGamesStateToWebView() }
        }

        @JavascriptInterface
        fun onLaunchGame(consoleId: String, fileName: String) {
            val console = EmulatorConsole.fromId(consoleId) ?: return
            val romFile = File(EmulatorPaths.romsDir(filesDir, console), fileName)
            if (!romFile.isFile) {
                runOnUiThread {
                    Toast.makeText(this@MainActivity, "ROM ファイルが見つかりません。", Toast.LENGTH_SHORT).show()
                    pushGamesStateToWebView()
                }
                return
            }
            emulatorPrefs.markPlayed(console, fileName)
            runOnUiThread {
                lastLaunchedConsole = console
                emulatorLauncher.launch(
                    EmulatorActivity.createIntent(
                        context = this@MainActivity,
                        console = console,
                        romFileName = fileName,
                        fcEmulatorEngine = emulatorPrefs.fcEmulatorEngine,
                        mesenShowFps = emulatorPrefs.mesenShowFps,
                        sfcRunAheadFrames = emulatorPrefs.sfcRunAheadFrames,
                        psFastCpuEnabled = emulatorPrefs.psFastCpuEnabled,
                        psLrLatchEnabled = emulatorPrefs.psLrLatchEnabled,
                        psRendererMode = emulatorPrefs.psRendererMode,
                        psResolutionScale = emulatorPrefs.psResolutionScale,
                        psShowFps = emulatorPrefs.psShowFps,
                        psPgxpEnabled = emulatorPrefs.psPgxpEnabled,
                        psTextureFilter = emulatorPrefs.psTextureFilter,
                        psTrueColorEnabled = emulatorPrefs.psTrueColorEnabled,
                        psWidescreenHackEnabled = emulatorPrefs.psWidescreenHackEnabled,
                        psAspectRatio = emulatorPrefs.psAspectRatio,
                    ),
                )
            }
        }
    }

    private fun refreshNasPsCatalogAsync() {
        val config = currentNasConfig()
        val psBoxartsDir = EmulatorPaths.boxartsDir(filesDir, EmulatorConsole.PS)
        lifecycleScope.launch(Dispatchers.IO) {
            val result = runCatching { SmbNasClient.listPsRomGames(config, psBoxartsDir) }
            result.onSuccess { res ->
                cache.writeNasPsCatalogJson(PsNasCatalog.serializeCatalog(res.games))
                prefs.nasLastConnectedHost = res.connectedHost
                val status = "接続先: ${res.connectedHost}（${res.games.size} 本）"
                prefs.nasConnectionStatus = status
                withContext(Dispatchers.Main) {
                    if (!isDestroyed && !isFinishing) {
                        binding.tvNasConnectionStatus.text = status
                    }
                    pushGamesStateToWebView()
                }
            }.onFailure { err ->
                val status = err.message ?: SmbNasClient.ERROR_UNREACHABLE
                prefs.nasConnectionStatus = status
                withContext(Dispatchers.Main) {
                    if (!isDestroyed && !isFinishing) {
                        binding.tvNasConnectionStatus.text = status
                    }
                }
            }
        }
    }

    private fun pushGamesStateToWebView() {
        if (!webReady) return
        lifecycleScope.launch(Dispatchers.IO) {
            val nasGames = PsNasCatalog.parseCatalog(cache.readNasPsCatalogJson())
            val json = RomLibraryManager.buildGamesStateJson(filesDir, emulatorPrefs, nasGames)
            val quoted = JSONObject.quote(json)
            withContext(Dispatchers.Main) {
                if (!isDestroyed && !isFinishing) {
                    binding.appWebView.evaluateJavascript("window.__slmAndroid?.setGamesState($quoted)", null)
                }
            }
        }
    }

    private fun pushEmulatorProgressToWebView(progress: PackInstallProgress) {
        if (!webReady || isDestroyed || isFinishing) return
        val obj = JSONObject().apply {
            put("console", progress.console.id)
            put("phase", progress.phase)
            put("message", progress.message)
            put("percent", progress.percent)
            put("indeterminate", progress.indeterminate)
            put("active", progress.active)
            if (progress.error != null) put("error", progress.error)
        }
        val quoted = JSONObject.quote(obj.toString())
        binding.appWebView.evaluateJavascript("window.__slmAndroid?.onEmulatorProgress($quoted)", null)
    }

    private class BoxartsPathHandler(private val boxartsRoot: File) : WebViewAssetLoader.PathHandler {
        override fun handle(path: String): WebResourceResponse? {
            val clean = path.trimStart('/')
            val parts = clean.split('/', limit = 2)
            if (parts.size != 2) return null
            val console = EmulatorConsole.fromId(parts[0]) ?: return null
            val fileName = parts[1]
            if (fileName.isBlank() || fileName.contains("..") || fileName.contains('/') || fileName.contains('\\')) {
                return null
            }
            val file = File(File(boxartsRoot, console.id), fileName)
            if (!file.isFile) return null
            val mime = when (file.extension.lowercase()) {
                "png" -> "image/png"
                "webp" -> "image/webp"
                else -> "image/jpeg"
            }
            return runCatching {
                WebResourceResponse(mime, null, FileInputStream(file))
            }.getOrNull()
        }
    }

    private fun shouldEnterPipNow(): Boolean {
        return PictureInPictureEvaluator.shouldEnterPictureInPicture(
            enabled = prefs.pipEnabled,
            isYoutubeTab = activeTabId == R.id.nav_youtube,
            hasVideo = currentVideoId.isNotBlank() || customView != null,
            isPaused = currentPaused,
        )
    }

    private fun buildPictureInPictureParams(shouldEnter: Boolean): PictureInPictureParams {
        val iconRes = if (currentPaused) {
            android.R.drawable.ic_media_play
        } else {
            android.R.drawable.ic_media_pause
        }
        val actionTitle = if (currentPaused) "再生" else "一時停止"
        val toggleIntent = Intent(ACTION_PIP_TOGGLE_PLAY).setPackage(packageName)
        val pendingIntent = PendingIntent.getBroadcast(
            this,
            REQUEST_CODE_PIP_TOGGLE,
            toggleIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val toggleAction = RemoteAction(
            Icon.createWithResource(this, iconRes),
            actionTitle,
            actionTitle,
            pendingIntent,
        )
        val builder = PictureInPictureParams.Builder()
            .setAspectRatio(Rational(16, 9))
            .setActions(listOf(toggleAction))
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            builder.setAutoEnterEnabled(shouldEnter)
        }
        return builder.build()
    }

    private fun updatePictureInPictureParams() {
        if (isDestroyed || isFinishing) return
        runCatching {
            setPictureInPictureParams(buildPictureInPictureParams(shouldEnterPipNow()))
        }
    }

    private fun recordBrowseUrlIfApplicable(url: String?) {
        val target = url?.trim().orEmpty()
        if (target.isEmpty()) return
        if (YouTubeUrlParser.isYouTubeHost(target) && YouTubeUrlParser.extractVideoId(target) == null) {
            lastBrowseUrl = target
        }
    }

    private fun enterMiniPlayer() {
        if (isMiniPlayer) return
        isMiniPlayer = true
        applyPlayerHostLayout(mini = true)
        binding.miniPlayerControls.visibility = View.VISIBLE
        updateMiniPlayerPlayPauseIcon()
        binding.resumePopupCard.visibility = View.GONE

        binding.youtubeBrowseSwipeRefresh.visibility = View.VISIBLE
        val targetUrl = lastBrowseUrl.ifBlank { DEFAULT_YOUTUBE_URL }
        val currentBrowseUrl = binding.youtubeBrowseWebView.url
        if (currentBrowseUrl.isNullOrBlank() || currentBrowseUrl != targetUrl) {
            binding.youtubeBrowseWebView.loadUrl(targetUrl)
        }

        updateLandscapeViewingMode()
        updateYoutubePullToRefreshEnabled()
        binding.youtubeWebView.post {
            if (!isDestroyed && !isFinishing) {
                binding.youtubeWebView.evaluateJavascript(
                    YouTubeJsObserver.landscapeFitScript(lastAppliedWebVideoFit),
                    null,
                )
            }
        }
    }

    private fun exitMiniPlayer() {
        if (!isMiniPlayer) return
        isMiniPlayer = false
        binding.youtubeBrowseSwipeRefresh.visibility = View.GONE
        binding.youtubeBrowseSwipeRefresh.isRefreshing = false
        overlayHandler.removeCallbacks(youtubeBrowseRefreshTimeoutRunnable)
        binding.miniPlayerControls.visibility = View.GONE
        applyPlayerHostLayout(mini = false)
        binding.resumePopupCard.visibility = if (pendingResumeCandidate != null && !isInPictureInPictureMode) {
            View.VISIBLE
        } else {
            View.GONE
        }
        updateLandscapeViewingMode()
        updateYoutubePullToRefreshEnabled()
        binding.youtubeWebView.post {
            if (!isDestroyed && !isFinishing) {
                binding.youtubeWebView.evaluateJavascript(
                    YouTubeJsObserver.landscapeFitScript(lastAppliedWebVideoFit),
                    null,
                )
            }
        }
    }

    private fun closeMiniPlayer() {
        if (!isMiniPlayer) return
        val browseUrl = binding.youtubeBrowseWebView.url
            ?.takeIf { YouTubeUrlParser.isYouTubeHost(it) && YouTubeUrlParser.extractVideoId(it) == null }
            ?: lastBrowseUrl.ifBlank { DEFAULT_YOUTUBE_URL }
        binding.youtubeWebView.evaluateJavascript(YouTubeJsObserver.pauseScript(), null)
        currentPaused = true
        exitMiniPlayer()
        binding.youtubeWebView.loadUrl(browseUrl)
        updateKeepScreenOn()
        updateBackgroundPlaybackState()
        updatePictureInPictureParams()
    }

    private fun openVideoFromMiniPlayerOrBrowse(url: String) {
        if (isMiniPlayer) {
            exitMiniPlayer()
        }
        binding.youtubeWebView.loadUrl(url)
    }

    private fun toggleMiniPlayerPlayPause() {
        val nextPaused = !currentPaused
        val script = if (nextPaused) {
            YouTubeJsObserver.pauseScript()
        } else {
            YouTubeJsObserver.playScript()
        }
        binding.youtubeWebView.evaluateJavascript(script, null)
        currentPaused = nextPaused
        updateMiniPlayerPlayPauseIcon()
        updateKeepScreenOn()
        updateBackgroundPlaybackState()
        updatePictureInPictureParams()
    }

    private fun updateMiniPlayerPlayPauseIcon() {
        val iconRes = if (currentPaused) {
            android.R.drawable.ic_media_play
        } else {
            android.R.drawable.ic_media_pause
        }
        binding.btnMiniPlayerPlayPause.setImageResource(iconRes)
    }

    private fun applyPlayerHostLayout(mini: Boolean) {
        val lp = binding.youtubePlayerHost.layoutParams as FrameLayout.LayoutParams
        if (mini) {
            lp.width = dpToPx(192f)
            lp.height = dpToPx(108f)
            lp.gravity = Gravity.BOTTOM or Gravity.END
            val margin = dpToPx(12f)
            lp.setMargins(margin, margin, margin, margin)
            binding.youtubePlayerHost.radius = dpToPx(12f).toFloat()
            binding.youtubePlayerHost.strokeWidth = dpToPx(1.5f)
            binding.youtubePlayerHost.cardElevation = dpToPx(8f).toFloat()
        } else {
            lp.width = ViewGroup.LayoutParams.MATCH_PARENT
            lp.height = ViewGroup.LayoutParams.MATCH_PARENT
            lp.gravity = Gravity.NO_GRAVITY
            lp.setMargins(0, 0, 0, 0)
            binding.youtubePlayerHost.radius = 0f
            binding.youtubePlayerHost.strokeWidth = 0
            binding.youtubePlayerHost.cardElevation = 0f
        }
        binding.youtubePlayerHost.layoutParams = lp
    }

    private fun configureYoutubeSwipeRefresh(
        swipeRefresh: SwipeRefreshLayout,
        webView: WebView,
        timeoutRunnable: Runnable,
        isBrowseOverlay: Boolean,
    ) {
        swipeRefresh.setColorSchemeResources(R.color.brand_teal_light)
        swipeRefresh.setProgressBackgroundColorSchemeResource(R.color.surface_card)
        swipeRefresh.setOnChildScrollUpCallback { _, _ ->
            if (isBrowseOverlay && !isMiniPlayer) return@setOnChildScrollUpCallback true
            !PullToRefreshEvaluator.canStartPullToRefresh(
                url = webView.url,
                scrollY = webView.scrollY,
                canScrollUp = webView.canScrollVertically(-1),
                isFullscreen = customView != null,
                isInPip = isInPictureInPictureMode,
                isMiniPlayer = if (isBrowseOverlay) false else isMiniPlayer,
            )
        }
        swipeRefresh.setOnRefreshListener {
            val allowed = (!isBrowseOverlay || isMiniPlayer) &&
                PullToRefreshEvaluator.isPullToRefreshEnabled(
                    url = webView.url,
                    isFullscreen = customView != null,
                    isInPip = isInPictureInPictureMode,
                    isMiniPlayer = if (isBrowseOverlay) false else isMiniPlayer,
                )
            if (!allowed) {
                swipeRefresh.isRefreshing = false
                return@setOnRefreshListener
            }
            overlayHandler.removeCallbacks(timeoutRunnable)
            overlayHandler.postDelayed(timeoutRunnable, YOUTUBE_REFRESH_TIMEOUT_MS)
            webView.reload()
        }
    }

    private fun updateYoutubePullToRefreshEnabled() {
        binding.youtubeSwipeRefresh.isEnabled = PullToRefreshEvaluator.isPullToRefreshEnabled(
            url = binding.youtubeWebView.url,
            isFullscreen = customView != null,
            isInPip = isInPictureInPictureMode,
            isMiniPlayer = isMiniPlayer,
        )
        binding.youtubeBrowseSwipeRefresh.isEnabled = isMiniPlayer && PullToRefreshEvaluator.isPullToRefreshEnabled(
            url = binding.youtubeBrowseWebView.url,
            isFullscreen = customView != null,
            isInPip = isInPictureInPictureMode,
            isMiniPlayer = false,
        )
    }

    private fun dpToPx(dp: Float): Int {
        return (dp * resources.displayMetrics.density).toInt()
    }

    companion object {
        private const val DEFAULT_YOUTUBE_URL = "https://m.youtube.com/"
        private const val ACTION_PIP_TOGGLE_PLAY = "com.supportlauncher.mobile.ACTION_PIP_TOGGLE_PLAY"
        private const val REQUEST_CODE_PIP_TOGGLE = 1001
        private const val YOUTUBE_REFRESH_TIMEOUT_MS = 15_000L
    }
}
