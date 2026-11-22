package com.henry.htmlshell

import android.Manifest
import android.app.DownloadManager
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Intent
import android.content.pm.ActivityInfo
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.MediaStore
import android.util.Base64
import android.util.Log
import android.view.View
import android.view.WindowManager
import android.view.animation.LinearInterpolator
import android.webkit.GeolocationPermissions
import android.webkit.PermissionRequest
import android.webkit.URLUtil
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.FileProvider
import androidx.core.view.WindowCompat
import androidx.lifecycle.ViewModelProvider
import androidx.webkit.WebViewAssetLoader
import androidx.webkit.WebViewClientCompat
import com.henry.htmlshell.databinding.ActivityMainBinding
import com.henry.htmlshell.isAllowedHttps
import com.henry.htmlshell.isAssetUrl
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileOutputStream
import java.net.URLDecoder
import org.json.JSONObject

class MainActivity : ComponentActivity() {

    private lateinit var binding: ActivityMainBinding

    /* ---------------- native loader (loading.png behind the WebView) ----------------
       The HTML side cannot cover the window before the page starts loading, so the
       loader lives here: a black window (theme + layout background) with assets/loading.png
       faded in over the top. The splash is a fixed timeline, never a media completion:
       fade the cat in 500 ms, hold it 300 ms, then reveal the WebView at 800 ms. */

    /** One-shot: the overlay is revealed at most once (end of the timeline, or a failure). */
    private var loaderDismissed = false

    /** True until the very first navigation reaches onPageFinished (informational only). */
    private var loaderPageFinished = false

    /** The two pending steps of the splash timeline. Cleared as soon as the overlay is revealed. */
    private var loaderHold: Runnable? = null
    private var loaderReveal: Runnable? = null

    /** True when this launch came from the "Settings" shortcut and the page still has to act on it. */
    private var portsRequested = false

    /** Settings → Splash animation, read once per launch. Off skips the fade and reveals at once. */
    private var splashAnimationOn = true

    /* ---------------- double-back-to-exit ----------------
       Back on the main screen (no page-owned layer consumed the press) arms an exit
       instead of leaving: a second press within DOUBLE_BACK_WINDOW_MS runs the real
       exit path. lastBackArmedAt == 0 means "not armed". */
    private var lastBackArmedAt = 0L

    /** Hint toasts already shown, persisted in htmlshell_ui. Past the cap Back is silent. */
    private var doubleBackHints = 0

    /** Hosts already warned about this process, so the toast fires once per host. */
    private val blockedHostsReported = mutableSetOf<String>()

    private val assetLoader = WebViewAssetLoader.Builder()
        .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(this))
        .build()

    /* Result of the first-launch permissions request. Deliberately does NOTHING:
       reloading the page here would drop the user's in-memory wizard/chat state and
       was only ever a side effect of launching before the shell existed. The page
       already closed the overlay before the dialog appeared, so a deny (or a grant)
       needs no follow-up. */
    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            // no-op on purpose
        }

    private val mainHandler = Handler(Looper.getMainLooper())

    // Pending file-chooser state survives the Camera activity and activity recreation.
    private val chooserState: FileChooserStateViewModel by lazy {
        ViewModelProvider(this)[FileChooserStateViewModel::class.java]
    }

    private val openDocumentsLauncher =
        registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
            val cb = chooserState.pendingCallback
            chooserState.pendingCallback = null
            /* The picker hands back content:// URIs and the WebView builds its File from the
               size the provider advertises. Some providers (print-to-PDF, wiki-to-txt tools)
               report 0, so the page then reads an empty File even though the stream has bytes.
               Copy every URI's real bytes into our own cache and hand back a URI WebView can
               open, so the length it sees is the byte count we actually wrote. Nothing here
               consults OpenableColumns.SIZE, MediaStore size or getStatSize. Bytes are never
               routed through saveFile / Download/OmniConduit, and the original picker URI is
               never persisted (only read once, here). */
            val readable = uris.mapNotNull { materializePickedFile(it) }
            cb?.onReceiveValue(if (readable.isEmpty()) null else readable.toTypedArray())
        }

    private val captureLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            val uris = mutableListOf<Uri>()
            val data = result.data
            if (result.resultCode == RESULT_OK) {
                data?.data?.let { uris.add(it) }
                data?.clipData?.let { clip ->
                    for (i in 0 until clip.itemCount) {
                        clip.getItemAt(i).uri?.let { uris.add(it) }
                    }
                }
                if (uris.isEmpty()) {
                    val file = chooserState.pendingPhotoFile
                    if (file != null && file.exists() && file.length() > 0L) {
                        chooserState.pendingPhotoUri?.let { uris.add(it) }
                    } else if (file != null) {
                        // Some OEM cameras (MIUI) return a thumbnail in extras and skip the file.
                        val thumb = data?.extras?.get("data") as? Bitmap
                        if (thumb != null && writeBitmapToFile(thumb, file)) {
                            chooserState.pendingPhotoUri?.let { uris.add(it) }
                        }
                    }
                }
            }
            val cb = chooserState.pendingCallback
            chooserState.pendingCallback = null
            chooserState.pendingPhotoUri = null
            chooserState.pendingPhotoFile = null
            cb?.onReceiveValue(if (uris.isEmpty()) null else uris.toTypedArray())
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Force portrait before any UI is created — config changes cannot flip it.
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        val launchIntent = intent
        portsRequested = readPortsRequested(launchIntent)
        logLaunchIntent("onCreate", launchIntent, portsRequested)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        /* Splash animation (Settings → Splash animation). OFF still paints the loader
           surface for this one frame and then reveals in the same UI-thread pass, so the
           loader is already hidden when the WebView becomes visible — the window never
           flashes black before the page's first paint. */
        splashAnimationOn = readSplashAnimation(this)
        doubleBackHints = readDoubleBackHints(this)
        // Loader first: the black backdrop (and the cat at alpha 0) is up before the
        // WebView is ever shown. The image is never decoded behind the WebView.
        showLoader()
        setupWebView()
        /* Unconditional first paint. Nothing else loads the page any more (the
           permission callback no longer does), so a cold start that never shows the
           permissions dialog would otherwise sit on a blank WebView. */
        loadUrl()
        /* The fade starts here, not in showLoader(), so the page load has the full
           800 ms timeline to itself. revealLoader() is on that timer, not on a media
           callback, so the page can never outgrow the splash and the splash can never
           outlive its timeline. */
        startSplashTimeline()
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                // Let the page consume back first (e.g. the chat-photo lightbox).
                // The hook is async, so the decision has to happen in its callback.
                binding.webView.evaluateJavascript(
                    "(window.onImageLightboxBack && window.onImageLightboxBack()) === true"
                ) { result ->
                    if (result == "true") return@evaluateJavascript
                    // Second page-owned layer: the Chat Debug Mode overlay. It is a plain
                    // DOM overlay with no history entry, so without this the press falls
                    // through to canGoBack()/finish() and leaves the chat behind.
                    binding.webView.evaluateJavascript(
                        "(window.onChatDebugBack && window.onChatDebugBack()) === true"
                    ) { dbg ->
                        if (dbg == "true") return@evaluateJavascript
                        // Third page-owned layer: the Office stage. Its iframe holds
                        // the sibling page in the same document, so back must close
                        // the stage rather than reload the shell or mint a chat.
                        binding.webView.evaluateJavascript(
                            "(window.onOfficeStageBack && window.onOfficeStageBack()) === true"
                        ) { office ->
                            if (office == "true") return@evaluateJavascript
                            // Fourth page-owned layer: the Help overlay.
                            binding.webView.evaluateJavascript(
                                "(window.onHelpBack && window.onHelpBack()) === true"
                            ) { help ->
                                if (help == "true") return@evaluateJavascript
                                // Fifth page-owned layer: the rate-card modal, which
                                // sits on top of Settings.
                                binding.webView.evaluateJavascript(
                                    "(window.onCostCardBack && window.onCostCardBack()) === true"
                                ) { cost ->
                                    if (cost == "true") return@evaluateJavascript
                                    // Sixth: the Settings modal itself.
                                    binding.webView.evaluateJavascript(
                                        "(window.onSettingsBack && window.onSettingsBack()) === true"
                                    ) { settings ->
                                        if (settings == "true") return@evaluateJavascript
                                        // Seventh: Notepad.
                                        binding.webView.evaluateJavascript(
                                            "(window.onNotepadBack && window.onNotepadBack()) === true"
                                        ) { notepad ->
                                            if (notepad == "true") return@evaluateJavascript
                                            // Eighth: Search.
                                            binding.webView.evaluateJavascript(
                                                "(window.onSearchBack && window.onSearchBack()) === true"
                                            ) { search ->
                                                if (search == "true") return@evaluateJavascript
                                                // Ninth: version history.
                                                binding.webView.evaluateJavascript(
                                                    "(window.onVersionsBack && window.onVersionsBack()) === true"
                                                ) { versions ->
                                                    if (versions == "true") return@evaluateJavascript
                                                    // Tenth: the scenario (new-chat) modal.
                                                    binding.webView.evaluateJavascript(
                                                        "(window.onScenarioBack && window.onScenarioBack()) === true"
                                                    ) { scenario ->
                                                        if (scenario == "true") return@evaluateJavascript
                                                        // Eleventh: export confirm.
                                                        binding.webView.evaluateJavascript(
                                                            "(window.onExportConfirmBack && window.onExportConfirmBack()) === true"
                                                        ) { export ->
                                                            if (export == "true") return@evaluateJavascript
                                                            // Twelfth: import confirm.
                                                            binding.webView.evaluateJavascript(
                                                                "(window.onImportConfirmBack && window.onImportConfirmBack()) === true"
                                                            ) { import_ ->
                                                                if (import_ == "true") return@evaluateJavascript
                                                                // Thirteenth: the reset-first-launch modal.
                                                                binding.webView.evaluateJavascript(
                                                                    "(window.onResetFirstLaunchBack && window.onResetFirstLaunchBack()) === true"
                                                                ) { reset ->
                                                                    if (reset == "true") return@evaluateJavascript
                                                                    // Fourteenth: the RAG verify page.
                                                                    binding.webView.evaluateJavascript(
                                                                        "(window.onVerifyBack && window.onVerifyBack()) === true"
                                                                    ) { verify ->
                                                                        if (verify == "true") return@evaluateJavascript
                                                                        // Fifteenth: the RAG vault ("bag") modal.
                                                                        binding.webView.evaluateJavascript(
                                                                            "(window.onRagVaultBack && window.onRagVaultBack()) === true"
                                                                        ) { vault ->
                                                                            if (vault == "true") return@evaluateJavascript
                                                                            // Sixteenth: the RAG empty-vault dialog.
                                                                            binding.webView.evaluateJavascript(
                                                                                "(window.onRagEmptyVaultBack && window.onRagEmptyVaultBack()) === true"
                                                                            ) { emptyVault ->
                                                                                if (emptyVault == "true") return@evaluateJavascript
                                                                                // No page-owned layer consumed the
                                                                                // press: fall back to WebView
                                                                                // history, then exit.
                                                                                if (binding.webView.canGoBack()) {
                                                                                    binding.webView.goBack()
                                                                                } else {
                                                                                    /* Double-back-to-exit. The FIRST press on
                                                                                       this screen arms the exit and stops
                                                                                       here: it writes NO localStorage key,
                                                                                       so a swipe from Recents after it
                                                                                       still leaves both keys unset (the
                                                                                       page then discards the draft). Only
                                                                                       the second press within the window
                                                                                       reaches the write-then-finish block
                                                                                       below. */
                                                                                    val now = SystemClock.elapsedRealtime()
                                                                                    val armed = lastBackArmedAt
                                                                                    if (armed != 0L &&
                                                                                        now - armed < DOUBLE_BACK_WINDOW_MS
                                                                                    ) {
                                                                                        lastBackArmedAt = 0L
                                                                                        /* Explicit Back is the ONLY termination
                                                                                           allowed to bring the composer draft AND
                                                                                           the last mode/session back.
                                                                                           evaluateJavascript is asynchronous, so
                                                                                           finish() happens in its callback: that
                                                                                           ordering is what makes the localStorage
                                                                                           writes complete before the WebView dies.
                                                                                           A Recents swipe or process kill never
                                                                                           runs this, leaving both keys unset so the
                                                                                           page discards the draft and opens a new
                                                                                           general chat instead.
                                                                                           Both keys are written in ONE evaluate, so
                                                                                           they can never disagree about whether this
                                                                                           was a Back finish. The page re-validates
                                                                                           the id against its own chat list. */
                                                                                        binding.webView.evaluateJavascript(
                                                                                            "(function(){try{" +
                                                                                                "localStorage.setItem('chatbox_lite_composer_draft_from_back','1');" +
                                                                                                "var m=(typeof appMode==='undefined')?'':appMode;" +
                                                                                                "var c=(typeof state!=='undefined'&&state)?state.activeChatId:null;" +
                                                                                                "var p=JSON.stringify({mode:m,activeChatId:(c==null?'':String(c))});" +
                                                                                                "localStorage.setItem('chatbox_lite_last_session_from_back',p);" +
                                                                                            "}catch(e){}return 'ok';})()"
                                                                                        ) { _ ->
                                                                                            finish()
                                                                                        }
                                                                                    } else {
                                                                                        /* Armed. The page is never told, so
                                                                                           Back is silent here after the first
                                                                                           few in-app attempts. */
                                                                                        lastBackArmedAt = now
                                                                                        if (doubleBackHints < DOUBLE_BACK_HINT_LIMIT) {
                                                                                            doubleBackHints++
                                                                                            writeDoubleBackHints(
                                                                                                this@MainActivity,
                                                                                                doubleBackHints
                                                                                            )
                                                                                            toast("Press back again to exit")
                                                                                        }
                                                                                    }
                                                                                }
                                                                            }
                                                                        }
                                                                    }
                                                                }
                                                            }
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        })
    }

    /**
     * Warm start (singleTask). The live WebView and its page are reused: when the new
     * intent did not ask for Ports we do nothing at all — no setupWebView(), no loadUrl().
     * When it did, we flag it and let the already-loaded page handle it.
     */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val wantPorts = readPortsRequested(intent)
        logLaunchIntent("onNewIntent", intent, wantPorts)
        if (!wantPorts) return
        portsRequested = true
        maybeOpenPorts()
    }

    /** Extra oc_entry=="ports" OR data omniconduit://entry/ports. */
    private fun readPortsRequested(intent: Intent?): Boolean {
        if (intent == null) return false
        if (intent.getStringExtra(EXTRA_OC_ENTRY) == "ports") return true
        val data = intent.data ?: return false
        return data.scheme == "omniconduit" && data.host == "entry" &&
            data.lastPathSegment == "ports"
    }

    private fun logLaunchIntent(where: String, intent: Intent?, ports: Boolean) {
        val action = intent?.action ?: "null"
        val data = intent?.data?.toString() ?: "null"
        val entry = intent?.getStringExtra(EXTRA_OC_ENTRY) ?: "null"
        Log.i(TAG_PORTS, "source=$where action=$action data=$data oc_entry=$entry portsRequested=$ports")
    }

    /** Warns once per host per process that a host was refused by the allowlist. */
    private fun reportBlockedHost(host: String?) {
        val h = host?.lowercase() ?: return
        if (!blockedHostsReported.add(h)) return
        toast("Blocked: $h. Long-press icon \u2192 Settings")
    }

    /**
     * Opens the native allowlist editor once, when the launch asked for it. Clears the
     * flag immediately so a later page reload or warm re-entry cannot re-open it.
     */
    private fun maybeOpenPorts() {
        if (!portsRequested) return
        portsRequested = false
        if (isFinishing || isDestroyed) return
        AllowlistEditor.show(this)
    }

    private fun setupWebView() {
        val webView = binding.webView
        /* Host -> page channel for the Splash animation setting, which lives in native
           prefs (the Settings dialog is the allowlist editor). Read-only and namespaced,
           so the page still has exactly one file bridge (HtmlShell). */
        webView.addJavascriptInterface(object {
            @android.webkit.JavascriptInterface
            fun readSplashAnimation(): Boolean = splashAnimationOn

            /* JS API: window.OmniConduitUI.setSystemBars(isDark) -> void
               Repaints the status and navigation bars to the page's OWN theme
               (#1f1d1b dark / #faf8f3 light) and flips the icon polarity to match.
               Called from the page's applyTheme(), which is the one choke point for
               boot, Settings save and import — native never reads the theme itself,
               because state.theme lives in the page's localStorage blob.
               Stays non-edge-to-edge on purpose: bars are painted colours under the
               title-bar flags, the content keeps its insets, and nothing calls
               setDecorFitsSystemWindows(false). */
            @android.webkit.JavascriptInterface
            fun setSystemBars(isDark: Boolean) {
                // Called on the JS bridge thread; Window is main-thread only.
                runOnUiThread {
                    val window = this@MainActivity.window
                    window.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS)
                    window.clearFlags(
                        WindowManager.LayoutParams.FLAG_TRANSLUCENT_STATUS or
                            WindowManager.LayoutParams.FLAG_TRANSLUCENT_NAVIGATION
                    )
                    val barColor = if (isDark) 0xFF1F1D1B.toInt() else 0xFFFAF8F3.toInt()
                    window.statusBarColor = barColor
                    window.navigationBarColor = barColor
                    WindowCompat.getInsetsController(window, window.decorView).apply {
                        isAppearanceLightStatusBars = !isDark
                        // Bar-level appearance flag only exists from API 27 (O).
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                            isAppearanceLightNavigationBars = !isDark
                        }
                    }
                }
            }

            /* JS API: window.OmniConduitUI.resetDoubleBackHints() -> void
               Called by the page's "Reset first launch" confirm so the
               "Press back again to exit" onboarding starts over with a fresh
               launch. Clears the field as well as the prefs, so the running
               process re-shows the hint without waiting for a restart. */
            @android.webkit.JavascriptInterface
            fun resetDoubleBackHints() {
                writeDoubleBackHints(this@MainActivity, 0)
                doubleBackHints = 0
            }
        }, "OmniConduitUI")
        webView.setLayerType(View.LAYER_TYPE_HARDWARE, null)
        webView.settings.javaScriptEnabled = true
        webView.settings.domStorageEnabled = true
        webView.settings.mediaPlaybackRequiresUserGesture = false
        webView.settings.allowFileAccess = false
        webView.settings.allowContentAccess = false
        webView.settings.allowFileAccessFromFileURLs = false
        webView.settings.allowUniversalAccessFromFileURLs = false
        webView.webViewClient = object : WebViewClientCompat() {
            override fun shouldInterceptRequest(
                view: WebView,
                request: WebResourceRequest
            ): WebResourceResponse? {
                val url = request.url
                return when {
                    isAssetUrl(url) -> assetLoader.shouldInterceptRequest(url)
                    isAllowedHttps(url, this@MainActivity) -> null // real network, including OPTIONS preflight
                    url.scheme == "http" || url.scheme == "https" -> {
                        reportBlockedHost(url.host)
                        blockedResponse()
                    }
                    url.scheme == "data" || url.scheme == "blob" -> null
                    else -> blockedResponse() // file://, content://, other schemes — no escape
                }
            }

            /* The backstop for an external link that reached the WebView without the page
               preventing the default (an older cached page, or any anchor the About guard
               does not own). Asset URLs still load in the shell; http(s) is handed to the
               system browser through the same openExternal() the About handler uses;
               everything else is cancelled. No host is ever loaded inside the WebView. */
            override fun shouldOverrideUrlLoading(
                view: WebView,
                request: WebResourceRequest
            ): Boolean {
                return openExternal(request.url)
            }

            override fun shouldOverrideUrlLoading(view: WebView, url: String): Boolean {
                return openExternal(Uri.parse(url))
            }

            override fun onPageFinished(view: WebView, url: String) {
                super.onPageFinished(view, url)
                /* The page is ready, but the loader is NOT dismissed here: the splash
                   timeline (500 ms fade + 300 ms hold) owns the screen and runs its own
                   clock from onCreate. The page loads behind it, and revealLoader() is
                   the only path that brings it down. */
                loaderPageFinished = true
                maybeOpenPorts()
            }
        }
        webView.webChromeClient = object : WebChromeClient() {
            override fun onPermissionRequest(request: PermissionRequest) {
                val allowed = request.resources.filter {
                    it == PermissionRequest.RESOURCE_VIDEO_CAPTURE ||
                        it == PermissionRequest.RESOURCE_AUDIO_CAPTURE
                }.toTypedArray()
                if (allowed.isEmpty()) request.deny() else request.grant(allowed)
            }

            override fun onGeolocationPermissionsShowPrompt(
                origin: String?,
                callback: GeolocationPermissions.Callback
            ) {
                callback.invoke(origin, true, false)
            }

            override fun onShowFileChooser(
                webView: WebView,
                filePathCallback: ValueCallback<Array<Uri>>,
                fileChooserParams: WebChromeClient.FileChooserParams
            ): Boolean {
                // cancel any still-open request before accepting a new one
                chooserState.pendingCallback?.onReceiveValue(null)
                chooserState.pendingCallback = filePathCallback

                val acceptTypes =
                    fileChooserParams.acceptTypes?.filter { it.isNotBlank() } ?: emptyList()

                if (fileChooserParams.isCaptureEnabled) {
                    launchCaptureChooser(acceptTypes)
                } else {
                    val mimes = acceptTypes.ifEmpty { listOf("image/*", "*/*") }.toTypedArray()
                    openDocumentsLauncher.launch(mimes)
                }
                return true
            }
        }
        webView.setDownloadListener { url, userAgent, contentDisposition, mimeType, _ ->
            handleDownload(url, userAgent, contentDisposition, mimeType)
        }
        // Native export path for in-page "Export .html" — added before loadUrl
        webView.addJavascriptInterface(HtmlShellBridge(this), "HtmlShell")
        // First-launch permissions step only. Nothing requests these at startup any more.
        webView.addJavascriptInterface(FirstLaunchBridge(), "HtmlShellFirstLaunch")
    }

    /**
     * JS API: window.HtmlShellFirstLaunch.requestCorePermissions() -> String
     * Fired once by the first-launch permissions page's Continue button. Launches the
     * camera / mic / location array. The result is ignored: a denial is not an error
     * and the page has already dropped the user into the shell.
     */
    private inner class FirstLaunchBridge {
        @android.webkit.JavascriptInterface
        fun requestCorePermissions(): String {
            mainHandler.post {
                if (isFinishing || isDestroyed) return@post
                permissionLauncher.launch(
                    arrayOf(
                        Manifest.permission.CAMERA,
                        Manifest.permission.RECORD_AUDIO,
                        Manifest.permission.ACCESS_FINE_LOCATION
                    )
                )
            }
            return "{\"ok\":true}"
        }
    }

    /* ---------------- native loader ---------------- */

    /**
     * Puts the loader up: the cat at alpha 0 over the black backdrop, WebView hidden.
     * Called right after setContentView, before the WebView is configured or loads
     * anything, so the very first painted frame is already the black loader. No fade
     * starts here — [startSplashTimeline] owns the clock.
     */
    private fun showLoader() {
        val cat = binding.loaderImage
        cat.animate().cancel()
        cat.alpha = 0f
        cat.visibility = View.VISIBLE
        binding.webView.visibility = View.INVISIBLE
        /* Decoded here, deliberately simply: the file is a 464x688 PNG (the neon cat),
           so this is one small synchronous decode on the main thread before the first
           layout — the same slot the MediaPlayer prepare used to take. A null or failed
           decode leaves alpha-0 over black: the splash still runs, it just has no cat. */
        if (!splashAnimationOn) return
        try {
            assets.open(SPLASH_ASSET).use { stream ->
                cat.setImageBitmap(BitmapFactory.decodeStream(stream))
            }
        } catch (e: Exception) {
            Log.w("HtmlShell", "splash image unavailable", e)
        }
    }

    /**
     * The splash timeline, in one place: fade the cat in from pitch black over exactly
     * 500 ms, hold it fully visible for exactly 300 ms, then [revealLoader] the WebView.
     * 800 ms total, and nothing waits on the page, a media callback or a timeout.
     *
     * The hold+reveal is driven by mainHandler postDelayed off the same start instant
     * rather than by the animator's end callback, so the 300 ms hold is measured from
     * t=500 whether the fade's frames landed on time or not. Splash OFF reveals here.
     */
    private fun startSplashTimeline() {
        if (!splashAnimationOn) {
            revealLoader()
            return
        }
        if (loaderDismissed || isFinishing || isDestroyed) return
        val cat = binding.loaderImage
        cat.animate()
            .alpha(1f)
            .setDuration(SPLASH_FADE_MS)
            .setInterpolator(LinearInterpolator())
            .start()
        val hold = Runnable {
            loaderHold = null
            if (loaderDismissed || isFinishing || isDestroyed || !::binding.isInitialized) return@Runnable
            cat.alpha = 1f   // land on exactly 1 whatever the last frame drew
            val reveal = Runnable {
                loaderReveal = null
                revealLoader()
            }
            loaderReveal = reveal
            mainHandler.postDelayed(reveal, SPLASH_HOLD_MS)
        }
        loaderHold = hold
        mainHandler.postDelayed(hold, SPLASH_FADE_MS)
    }

    /**
     * Brings the loader down in ONE UI-thread step: drop the cat, show the WebView. The
     * end of the splash timeline is the single source of truth and the only intended
     * caller. The remaining caller is splash OFF, which must reveal without a fade.
     * Unlike the old video path there is no failure branch to fail open from: an
     * ImageView has nothing to stall, and the timeline is a pair of messages.
     */
    private fun revealLoader() {
        if (loaderDismissed) return
        loaderDismissed = true
        cancelSplashTimeline()
        if (isFinishing || isDestroyed || !::binding.isInitialized) return
        val cat = binding.loaderImage
        cat.animate().cancel()   // drop any in-flight alpha animation
        cat.visibility = View.GONE
        binding.webView.visibility = View.VISIBLE
    }

    /** Drops the pending fade/hold messages. Idempotent. */
    private fun cancelSplashTimeline() {
        loaderHold?.let { mainHandler.removeCallbacks(it) }
        loaderHold = null
        loaderReveal?.let { mainHandler.removeCallbacks(it) }
        loaderReveal = null
    }

    /**
     * Leaving the foreground disarms any pending double-back. The user may sit in
     * another app for hours; a half-armed exit must never complete on return.
     */
    override fun onStop() {
        lastBackArmedAt = 0L
        super.onStop()
    }

    override fun onDestroy() {
        lastBackArmedAt = 0L
        cancelSplashTimeline()
        if (::binding.isInitialized) binding.loaderImage.animate().cancel()
        super.onDestroy()
    }

    private fun blockedResponse(): WebResourceResponse {
        return WebResourceResponse(
            "text/plain",
            "utf-8",
            403,
            "Forbidden",
            emptyMap(),
            ByteArrayInputStream("blocked by HtmlShell".toByteArray(Charsets.UTF_8))
        )
    }

    private fun launchCaptureChooser(acceptTypes: List<String>) {
        // JPEG in app cache, wrapped as a content:// URI — never file://.
        val cameraDir = File(cacheDir, "camera")
        if (!cameraDir.exists()) cameraDir.mkdirs()
        val photoFile = File(cameraDir, "capture_${System.currentTimeMillis()}.jpg")
        val photoUri = FileProvider.getUriForFile(this, "$packageName.fileprovider", photoFile)
        chooserState.pendingPhotoUri = photoUri
        chooserState.pendingPhotoFile = photoFile

        val cameraIntent = Intent(MediaStore.ACTION_IMAGE_CAPTURE).apply {
            putExtra(MediaStore.EXTRA_OUTPUT, photoUri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            // MIUI and some OEMs only honor the grant when the URI is also in ClipData.
            clipData = ClipData.newRawUri("capture", photoUri)
        }
        val galleryIntent = Intent(Intent.ACTION_GET_CONTENT).apply {
            type = acceptTypes.firstOrNull { it.startsWith("image/") } ?: "image/*"
            addCategory(Intent.CATEGORY_OPENABLE)
        }
        val chooser = Intent.createChooser(galleryIntent, "Choose image").apply {
            putExtra(Intent.EXTRA_INITIAL_INTENTS, arrayOf(cameraIntent))
        }
        captureLauncher.launch(chooser)
    }

    /**
     * Copy one picked content:// URI into cacheDir/picked/ and return a FileProvider URI for
     * the copy, so the WebView reads OUR file (length == bytes written) instead of trusting a
     * provider-reported size that may be 0. Returns null when the URIs bytes are unusable:
     * a null stream, a throwing stream, or a genuinely empty file — all of which must pass
     * nothing to onReceiveValue. The display name is only a hint for the cache filename; it is
     * sanitized to a single segment, and the byte count — never a declared size — decides.
     */
    private fun materializePickedFile(uri: Uri): Uri? {
        val dir = File(cacheDir, "picked")
        if (!dir.exists() && !dir.mkdirs()) return null
        val name = pickedDisplayName(uri) ?: "picked_${System.currentTimeMillis()}"
        val safeName = File(name).name.replace('/', '_').replace('\\', '_').trim()
        val out = File(dir, safeName.ifBlank { "picked_${System.currentTimeMillis()}" })
        val written = try {
            // Read to EOF: the stream's end, not a declared size, is what bounds this.
            contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(out).use { sink -> input.copyTo(sink) }
            } ?: return null
        } catch (e: Exception) {
            Log.w(TAG_PICKED, "pick read failed: $uri", e)
            return null
        }
        // A stream that ended with no bytes is an empty file: pass nothing for it.
        if (!out.isFile || out.length() <= 0L) {
            out.delete()
            return null
        }
        return try {
            FileProvider.getUriForFile(this, "$packageName.fileprovider", out)
        } catch (e: Exception) {
            Log.w(TAG_PICKED, "pick uri failed (bytes=$written): $uri", e)
            null
        }
    }

    /** DISPLAY_NAME for a picked URI. Metadata only — never used as a size. */
    private fun pickedDisplayName(uri: Uri): String? {
        return try {
            contentResolver.query(
                uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null
            )?.use { c ->
                if (c.moveToFirst() && !c.isNull(0)) c.getString(0) else null
            }
        } catch (e: Exception) {
            null
        }
    }

    /** MIUI-style fallback: camera returned only a thumbnail → persist it to the target file. */
    private fun writeBitmapToFile(bitmap: Bitmap, file: File): Boolean {
        return try {
            FileOutputStream(file).use { out ->
                bitmap.compress(Bitmap.CompressFormat.JPEG, 95, out)
            }
            file.length() > 0L
        } catch (e: Exception) {
            Log.w("HtmlShell", "bitmap save failed", e)
            false
        }
    }

    /* ---------------- downloads / save ---------------- */

    private fun handleDownload(
        url: String?,
        userAgent: String?,
        contentDisposition: String?,
        mimeType: String?
    ) {
        if (url.isNullOrEmpty()) return
        val uri = Uri.parse(url)
        when {
            url.startsWith("data:") || url.startsWith("blob:") ->
                handleEmbeddedDownload(url, mimeType)
            isAssetUrl(uri) -> saveAssetFile(uri, mimeType)
            isAllowedHttps(uri, this) -> enqueueDownload(url, userAgent, contentDisposition, mimeType)
            uri.scheme == "http" || uri.scheme == "https" -> {
                reportBlockedHost(uri.host)
                toast("Download blocked by HtmlShell")
            }
            else -> toast("Download blocked by HtmlShell")
        }
    }

    /** text/html embedded downloads are Chatbot Code exports — the HtmlShell bridge is the only
     *  save path for those (exact JS filename); never produce a junk "export.html" here. */
    private fun handleEmbeddedDownload(url: String, mimeType: String?) {
        val isHtml = mimeType?.startsWith("text/html") == true || url.startsWith("data:text/html")
        if (isHtml) {
            Log.d("HtmlShell", "HTML export handled by bridge; skipping embedded download: $url")
            return
        }
        if (url.startsWith("data:")) saveDataUrl(url, mimeType) else saveBlobUrl(url, mimeType)
    }

    private fun enqueueDownload(
        url: String,
        userAgent: String?,
        contentDisposition: String?,
        mimeType: String?
    ) {
        var fileName = URLUtil.guessFileName(
            url,
            contentDisposition ?: "",
            mimeType ?: "application/octet-stream"
        )
        if (fileName == "download" || !fileName.contains('.')) {
            fileName = HtmlShellSaver.fallbackName(mimeType)
        }
        val request = DownloadManager.Request(Uri.parse(url))
            .setTitle(fileName)
            .setDescription(url)
            .setMimeType(mimeType ?: "application/octet-stream")
            .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            .setAllowedOverMetered(true)
            .setAllowedOverRoaming(true)
        val dm = getSystemService(DownloadManager::class.java)
        try {
            request.setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, fileName)
            dm.enqueue(request)
            // toast silenced: "Download started: $fileName"
        } catch (e: Exception) {
            try {
                request.setDestinationInExternalFilesDir(this, Environment.DIRECTORY_DOWNLOADS, fileName)
                dm.enqueue(request)
                // toast silenced: "Download started (app folder): $fileName"
            } catch (e2: Exception) {
                toast("Download failed: ${e2.message}")
            }
        }
    }

    private fun saveDataUrl(dataUrl: String, mimeType: String?) {
        try {
            val comma = dataUrl.indexOf(',')
            if (comma < 0) {
                toast("Download failed: invalid data URL")
                return
            }
            val meta = dataUrl.substring(5, comma)
            val payload = dataUrl.substring(comma + 1)
            val isBase64 = meta.contains(";base64")
            val mime = mimeType?.takeIf { it.isNotBlank() }
                ?: meta.substringBefore(';').ifEmpty { "application/octet-stream" }
            val bytes = if (isBase64) {
                Base64.decode(payload, Base64.DEFAULT)
            } else {
                URLDecoder.decode(payload, "UTF-8").toByteArray(Charsets.UTF_8)
            }
            val result = HtmlShellSaver.save(
                this, bytes, HtmlShellSaver.fallbackName(mime), mime
            )
            // toast silenced: "Saved: ${result.publicPath ?: result.privateFile.absolutePath}"
        } catch (e: Exception) {
            toast("Download failed: ${e.message}")
        }
    }

    private fun saveBlobUrl(blobUrl: String, mimeType: String?) {
        val script = """
            (function(){
              window.__htmlshell_dl = '';
              fetch("$blobUrl")
                .then(function(r){ return r.arrayBuffer(); })
                .then(function(buf){
                  var bytes = new Uint8Array(buf);
                  var bin = '';
                  var CH = 32768;
                  for (var i = 0; i < bytes.length; i += CH) {
                    bin += String.fromCharCode.apply(null, bytes.subarray(i, i + CH));
                  }
                  window.__htmlshell_dl = btoa(bin);
                })
                .catch(function(e){ window.__htmlshell_dl = 'ERR:' + (e && e.message || e); });
            })(); '';
        """.trimIndent()
        try {
            binding.webView.evaluateJavascript(script, null)
        } catch (e: Exception) {
            toast("Download failed: ${e.message}")
            return
        }
        pollBlobResult(0, mimeType)
    }

    private fun pollBlobResult(attempt: Int, mimeType: String?) {
        if (attempt > 100) { // ~10s cap
            toast("Download failed: timeout reading blob")
            return
        }
        binding.webView.evaluateJavascript("window.__htmlshell_dl || ''") { result ->
            try {
                val value = result.trim().removeSurrounding("\"")
                when {
                    value.isEmpty() -> mainHandler.postDelayed(
                        { pollBlobResult(attempt + 1, mimeType) }, 100
                    )
                    value.startsWith("ERR:") ->
                        toast("Download failed: ${value.removePrefix("ERR:")}")
                    else -> {
                        val bytes = Base64.decode(value, Base64.NO_WRAP)
                        val name = HtmlShellSaver.fallbackName(mimeType)
                        val result = HtmlShellSaver.save(
                            this, bytes, name, mimeType ?: "application/octet-stream"
                        )
                        // toast silenced: "Saved: ${result.publicPath ?: result.privateFile.absolutePath}"
                    }
                }
            } catch (e: Exception) {
                toast("Download failed: ${e.message}")
            }
        }
    }

    private fun saveAssetFile(uri: Uri, mimeType: String?) {
        try {
            val path = uri.path ?: return
            if (!path.startsWith("/assets/")) {
                toast("Download blocked")
                return
            }
            val assetPath = path.removePrefix("/assets/")
            val bytes = assets.open(assetPath).use { it.readBytes() }
            val fileName = assetPath.substringAfterLast('/')
            val result = HtmlShellSaver.save(
                this, bytes, fileName, mimeType ?: "application/octet-stream"
            )
            // toast silenced: "Saved: ${result.publicPath ?: result.privateFile.absolutePath}"
        } catch (e: Exception) {
            toast("Download failed: ${e.message}")
        }
    }

    /**
     * Safe from any thread: shouldInterceptRequest runs on a WebView background thread,
     * and Toast must be created/shown on a looper thread.
     */
    private fun toast(msg: String) {
        mainHandler.post {
            if (isFinishing || isDestroyed) return@post
            Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
        }
    }

    private fun loadUrl() {
        binding.webView.loadUrl("https://$ASSET_HOST/assets/chatbot-code.html")
    }

    /* ---------------- external links (About → Source / Support) ----------------
       ONE opener, two callers: shouldOverrideUrlLoading (backstop) and the
       HtmlShell.openExternal bridge (the path the page's .about-link handler uses).
       The gate is NetworkPolicy.isAllowedHttps() — the SAME list shouldInterceptRequest
       already enforces, never a second one. A host that fails it is a specific error,
       not a navigation: nothing is ever loaded inside this WebView, and nothing leaves
       the app for a host the outbound policy would refuse. */

    /**
     * Opens [uri] in the system browser. Returns null when it was handed off, or the
     * specific failure reason. MAIN THREAD ONLY (startActivity + Toast); both callers
     * reach it on the UI thread — the WebView client override and openExternalAsync.
     */
    private fun safeOpenExternal(uri: Uri): String? {
        val reason = externalOpenError(uri) ?: try {
            startActivity(Intent(Intent.ACTION_VIEW, uri))
            null
        } catch (e: ActivityNotFoundException) {
            "No app on this device can open " + uri.host + "."
        } catch (e: SecurityException) {
            "The system refused to open " + uri.host + "."
        }
        if (reason != null) {
            val shown = "External open failed: " + reason
            Log.w("HtmlShellLink", shown + " (" + uri + ")")
            toast(shown)
        }
        return reason
    }

    /** Gate shared by both callers: null = allowed to open, else the reason it may not. */
    private fun externalOpenError(uri: Uri): String? {
        if (uri.scheme != "https") {
            return "Only https links can leave the app (this one is " + uri.scheme + ")."
        }
        if (!isAllowedHttps(uri, this)) {
            return "Outbound host " + (uri.host ?: "?") + " is not on the allowlist." +
                " Add it in Settings → allowlist, then try again."
        }
        return null
    }

    /**
     * shouldOverrideUrlLoading body. Returns true when the WebView must NOT load the URL
     * itself; an asset URL is the only thing that returns false.
     */
    internal fun openExternal(uri: Uri): Boolean {
        if (isAssetUrl(uri)) return false
        if (uri.scheme == "http" || uri.scheme == "https") safeOpenExternal(uri)
        return true
    }

    /**
     * JS API: HtmlShell.openExternal(url, callbackName) -> void. MainActivity's half of it:
     * the answer is delivered later through window[callbackName] as a JSON string,
     * {"ok":true} or {"ok":false,"error":"<specific reason>"}.
     * Called by the page's .about-link handler. Only an absolute https URL is accepted
     * (no relative or javascript: target can get through), and the SAME gate as the
     * backstop above applies. The answer goes back to JS, so the page shows the reason
     * even when the page is in a state where a native Toast would be missed.
     */
    internal fun openExternalJson(raw: String?): String {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) return "{\"ok\":false,\"error\":\"No link URL was supplied.\"}"
        if (!text.startsWith("https://", ignoreCase = true)) {
            return "{\"ok\":false,\"error\":\"Only https links can leave the app.\"}"
        }
        val uri = try {
            Uri.parse(text)
        } catch (e: Exception) {
            return "{\"ok\":false,\"error\":\"That link is not a usable URL.\"}"
        }
        return try {
            val reason = safeOpenExternal(uri)
            if (reason == null) "{\"ok\":true}"
            else JSONObject().put("ok", false).put("error", reason).toString()
        } catch (e: Exception) {
            Log.w("HtmlShellLink", "openExternal failed", e)
            JSONObject().put("ok", false)
                .put("error", "External open failed: " + (e.message ?: "unknown error"))
                .toString()
        }
    }

    /**
     * Bridge entry used by HtmlShellBridge.openExternal. The page passes a JS callback
     * NAME (never an object), which is invoked with the JSON answer on the UI thread.
     * Keeping the callback crossing one-way means a finished activity can never call
     * back into a dead WebView, and the page always gets {ok} or a specific error.
     */
    internal fun openExternalAsync(raw: String?, callbackName: String?) {
        val cb = callbackName?.trim().orEmpty()
        mainHandler.post {
            val answer = if (isFinishing || isDestroyed) {
                "{\"ok\":false,\"error\":\"External open failed: the app is closing.\"}"
            } else {
                openExternalJson(raw)
            }
            if (cb.isNotEmpty() && cb.all { it.isLetterOrDigit() || it == '_' || it == '$' }) {
                binding.webView.evaluateJavascript(
                    "try{window['" + cb + "'](" + JSONObject.quote(answer) + ");}catch(e){}",
                    null
                )
            }
        }
    }

    companion object {
        private const val EXTRA_OC_ENTRY = "oc_entry"
        private const val TAG_PORTS = "HtmlShellPorts"
        private const val TAG_PICKED = "HtmlShellPicked"
        /* Splash timeline, in ms: fade the cat in from black, hold it, then reveal.
           These two are the whole schedule — there is no media callback and no
           hard timeout any more. */
        private const val SPLASH_ASSET = "loading.png"
        private const val SPLASH_FADE_MS = 800L
        private const val SPLASH_HOLD_MS = 400L
        /* Double-back-to-exit: a second Back inside this window exits. */
        private const val DOUBLE_BACK_WINDOW_MS = 1500L
        /* "Press back again to exit" is shown for this many attempts only, ever. */
        private const val DOUBLE_BACK_HINT_LIMIT = 10
    }
}
