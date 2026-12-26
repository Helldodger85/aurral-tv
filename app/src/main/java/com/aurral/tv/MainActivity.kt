package com.aurral.tv

import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.SharedPreferences
import android.graphics.Color
import android.net.Uri
import android.net.http.SslError
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.InputType
import android.view.ContextThemeWrapper
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.webkit.CookieManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.SslErrorHandler
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import io.github.adamstottdev.updater.AppUpdater
import io.github.adamstottdev.updater.PromptGate
import kotlin.math.roundToInt

class MainActivity : Activity() {

    private companion object {
        const val PREFS = "aurral_tv"
        const val KEY_URL = "server_url"
        const val KEY_SIZE = "ui_size_percent"
        const val HOLD_MS = 800L               // how long to hold Back/Menu for settings
        const val OK_HOLD_MS = 600L            // how long to hold OK for an item's menu
        const val REPEAT_MS = 110L             // fastest focus step while an arrow is held
        const val EXIT_WINDOW_MS = 2000L
        val UI_SIZES = listOf(100, 85, 115, 130, 150)
        val UI_SIZE_LABELS = listOf(
            "Auto (desktop layout)", "85% (more on screen)", "115% (larger)",
            "130% (larger still)", "150% (largest)"
        )
    }

    private lateinit var prefs: SharedPreferences
    private lateinit var webView: WebView
    private lateinit var pageScript: String
    private var lastMove = 0L
    private var okDown = false
    private var okHeld = false
    private val okHoldRunnable = Runnable {
        okHeld = true
        tv("menu()")
    }

    private val handler = Handler(Looper.getMainLooper())
    private var setupDialog: AlertDialog? = null
    private var clearHistoryOnLoad = false
    private var lastExitPress = 0L
    private var webViewDead = false

    private var heldKey = 0
    private var holdFired = false
    private val holdRunnable = Runnable {
        holdFired = true
        showSetupDialog()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        prefs = getSharedPreferences(PREFS, Context.MODE_PRIVATE)

        webView = WebView(this)
        pageScript = assets.open("tv.js").bufferedReader().use { it.readText() }

        val fill = ViewGroup.LayoutParams.MATCH_PARENT
        val root = FrameLayout(this)
        root.setBackgroundColor(Color.BLACK)
        root.addView(webView, FrameLayout.LayoutParams(fill, fill))
        setContentView(root)

        configureWebView()
        webView.requestFocus()
        AppUpdater.promptGate = PromptGate { setupDialog?.isShowing != true }

        val url = prefs.getString(KEY_URL, null)
        if (url == null) showSetupDialog() else webView.loadUrl(url)
    }

    @SuppressLint("SetJavaScriptEnabled")
    @Suppress("DEPRECATION")
    private fun configureWebView() {
        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            mediaPlaybackRequiresUserGesture = false
            useWideViewPort = true
            loadWithOverviewMode = true
            cacheMode = WebSettings.LOAD_DEFAULT
            // Ask for the desktop site, keeping this WebView's real Chrome version.
            val chrome = Regex("""Chrome/[\d.]+""").find(userAgentString)?.value ?: "Chrome/120.0.0.0"
            userAgentString = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) $chrome Safari/537.36"
        }
        applyScale()

        CookieManager.getInstance().setAcceptCookie(true)

        webView.setBackgroundColor(Color.BLACK)
        webView.overScrollMode = View.OVER_SCROLL_NEVER
        webView.isVerticalScrollBarEnabled = false
        webView.isHorizontalScrollBarEnabled = false
        // There is no finger on a TV, so suppress the long-press text selection menu.
        webView.setOnLongClickListener { true }
        webView.isHapticFeedbackEnabled = false

        // The default WebChromeClient is what makes JavaScript alert/confirm dialogs appear.
        webView.webChromeClient = WebChromeClient()

        webView.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                // Keep web links inside the app; ignore mailto:, intent: and the like.
                val scheme = request.url.scheme?.lowercase()
                return scheme != "http" && scheme != "https"
            }

            override fun onPageCommitVisible(view: WebView, url: String) = injectPageScript()

            override fun onPageFinished(view: WebView, url: String) {
                injectPageScript()
                if (clearHistoryOnLoad) {
                    view.clearHistory()
                    clearHistoryOnLoad = false
                }
                CookieManager.getInstance().flush()
            }

            override fun onReceivedError(
                view: WebView, request: WebResourceRequest, error: WebResourceError
            ) {
                if (request.isForMainFrame) {
                    showSetupDialog("Couldn't load the page: ${error.description}")
                }
            }

            override fun onReceivedSslError(view: WebView, sslHandler: SslErrorHandler, error: SslError) {
                sslHandler.cancel()
                showSetupDialog("The server's HTTPS certificate isn't trusted by this TV.")
            }

            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                // Low-memory TVs can kill the web renderer. Rebuild instead of crashing.
                (view.parent as? ViewGroup)?.removeView(view)
                view.destroy()
                webViewDead = true
                recreate()
                return true
            }
        }
    }

    // ---- Display scaling ----------------------------------------------------

    private fun uiSize(): Int = prefs.getInt(KEY_SIZE, 100)

    /**
     * How many CSS pixels wide to lay the page out. Auto is a 1080p desktop window (about
     * 9 cards a row), on both 4K and 1080p panels. It never goes wider than that, or text
     * would be unreadable from the couch.
     */
    private fun pageWidth(): Int {
        val metrics = resources.displayMetrics
        val landscape = maxOf(metrics.widthPixels, metrics.heightPixels)
        return landscape.coerceIn(1280, 1920) * 100 / uiSize()
    }

    private fun applyScale() {
        val metrics = resources.displayMetrics
        val landscape = maxOf(metrics.widthPixels, metrics.heightPixels)
        webView.setInitialScale((landscape * 100f / pageWidth()).roundToInt())
    }

    /** Safe to call repeatedly: the script installs itself once per page. */
    private fun injectPageScript() {
        val metrics = resources.displayMetrics
        val width = pageWidth()
        // The viewport's initial-scale is measured against density-independent pixels.
        val scale = maxOf(metrics.widthPixels, metrics.heightPixels) / metrics.density / width
        webView.evaluateJavascript(pageScript, null)
        tv("viewport($width, $scale)")
    }

    private fun tv(call: String, result: ((String) -> Unit)? = null) {
        if (webViewDead) return
        webView.evaluateJavascript("window.__aurralTv && window.__aurralTv.$call") { value ->
            result?.invoke(value.trim('"'))
        }
    }

    /** A real touch, needed to open the on-screen keyboard. */
    private fun tap(xFraction: Float, yFraction: Float) {
        val time = SystemClock.uptimeMillis()
        for (action in intArrayOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
            val event = MotionEvent.obtain(
                time, SystemClock.uptimeMillis(), action,
                xFraction * webView.width, yFraction * webView.height, 0
            )
            event.source = InputDevice.SOURCE_TOUCHSCREEN
            webView.dispatchTouchEvent(event)
            event.recycle()
        }
    }

    // ---- Settings -----------------------------------------------------------

    private fun showSetupDialog(message: String? = null) {
        if (isFinishing || isDestroyed || setupDialog?.isShowing == true) return
        val saved = prefs.getString(KEY_URL, null)
        val themed = ContextThemeWrapper(this, android.R.style.Theme_Material_Dialog_Alert)
        val input = EditText(themed).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            imeOptions = EditorInfo.IME_ACTION_DONE
            hint = "http://192.168.1.50:3001"
            setSingleLine()
            setText(saved ?: "")
            setSelection(text.length)
        }
        val padding = (24 * resources.displayMetrics.density).toInt()
        val sizes = Spinner(themed).apply {
            adapter = ArrayAdapter(themed, android.R.layout.simple_spinner_dropdown_item, UI_SIZE_LABELS)
            setSelection(UI_SIZES.indexOf(uiSize()).coerceAtLeast(0))
        }
        val metrics = resources.displayMetrics
        val info = TextView(themed).apply {
            text = "Screen size on this TV (${metrics.widthPixels}×${metrics.heightPixels}, " +
                "${metrics.densityDpi} dpi, page ${pageWidth()} px wide)"
            setPadding(0, padding / 2, 0, 0)
        }
        val container = LinearLayout(themed).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(padding, padding / 2, padding, 0)
            addView(input)
            addView(info)
            addView(sizes)
        }

        val dialog = AlertDialog.Builder(themed)
            .setTitle("Aurral TV ${AppUpdater.installedVersion(this)}")
            .setMessage(message ?: "LAN IP, reverse proxy or Tailscale address of your Aurral server.")
            .setView(container)
            .setPositiveButton("Save & load", null)   // set below so bad input keeps the dialog open
            .setNegativeButton(if (saved == null) "Exit" else "Cancel") { _, _ ->
                if (saved == null) finish()
            }
            .setNeutralButton("Check for updates") { _, _ ->
                AppUpdater.checkNow(this)
            }
            .setOnCancelListener { if (saved == null) finish() }
            .create()

        dialog.setOnShowListener {
            val save = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
            save.setOnClickListener {
                val url = normaliseUrl(input.text.toString())
                if (url == null) {
                    input.error = "Enter a valid http:// or https:// address"
                    input.requestFocus()
                } else {
                    prefs.edit()
                        .putString(KEY_URL, url)
                        .putInt(KEY_SIZE, UI_SIZES[sizes.selectedItemPosition])
                        .apply()
                    dialog.dismiss()
                    clearHistoryOnLoad = url != saved
                    applyScale()
                    webView.loadUrl(url)
                }
            }
            input.setOnEditorActionListener { _, actionId, _ ->
                if (actionId == EditorInfo.IME_ACTION_DONE) save.requestFocus()
                false
            }
            input.requestFocus()
        }

        setupDialog = dialog
        dialog.show()
    }

    /** Trims, adds http:// if no scheme was typed, and rejects anything without a host. */
    private fun normaliseUrl(raw: String): String? {
        var text = raw.trim()
        if (text.isEmpty() || text.any { it.isWhitespace() }) return null
        if (!text.contains("://")) text = "http://$text"
        val uri = Uri.parse(text)
        val scheme = uri.scheme?.lowercase()
        if (scheme != "http" && scheme != "https") return null
        if (uri.host.isNullOrEmpty()) return null
        return scheme + text.substring(text.indexOf("://"))
    }

    // ---- Remote control -----------------------------------------------------

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        // Keys generated by the on-screen keyboard belong to the page.
        if (event.flags and KeyEvent.FLAG_SOFT_KEYBOARD != 0) return super.dispatchKeyEvent(event)

        val down = event.action == KeyEvent.ACTION_DOWN
        val firstDown = down && event.repeatCount == 0

        when (event.keyCode) {
            KeyEvent.KEYCODE_DPAD_UP -> if (down) move("up", firstDown)
            KeyEvent.KEYCODE_DPAD_DOWN -> if (down) move("down", firstDown)
            KeyEvent.KEYCODE_DPAD_LEFT -> if (down) move("left", firstDown)
            KeyEvent.KEYCODE_DPAD_RIGHT -> if (down) move("right", firstDown)

            KeyEvent.KEYCODE_DPAD_CENTER,
            KeyEvent.KEYCODE_ENTER,
            KeyEvent.KEYCODE_NUMPAD_ENTER,
            KeyEvent.KEYCODE_BUTTON_A -> handleOk(event)

            KeyEvent.KEYCODE_BACK,
            KeyEvent.KEYCODE_MENU -> handleHoldKey(event)

            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
            KeyEvent.KEYCODE_HEADSETHOOK -> if (firstDown) sendMediaKey("MediaPlayPause")
            KeyEvent.KEYCODE_MEDIA_PLAY -> if (firstDown) sendMediaKey("MediaPlay")
            KeyEvent.KEYCODE_MEDIA_PAUSE,
            KeyEvent.KEYCODE_MEDIA_STOP -> if (firstDown) sendMediaKey("MediaPause")
            KeyEvent.KEYCODE_MEDIA_NEXT -> if (firstDown) sendMediaKey("MediaTrackNext")
            KeyEvent.KEYCODE_MEDIA_PREVIOUS -> if (firstDown) sendMediaKey("MediaTrackPrevious")

            else -> return super.dispatchKeyEvent(event)
        }
        return true
    }

    private fun move(direction: String, firstDown: Boolean) {
        val now = SystemClock.uptimeMillis()
        if (!firstDown && now - lastMove < REPEAT_MS) return
        lastMove = now
        tv("move('$direction')")
    }

    /** Short OK = click. Held OK = the item's options menu. */
    private fun handleOk(event: KeyEvent) {
        if (event.action == KeyEvent.ACTION_DOWN) {
            if (event.repeatCount == 0) {
                okDown = true
                okHeld = false
                handler.postDelayed(okHoldRunnable, OK_HOLD_MS)
            }
            return
        }
        handler.removeCallbacks(okHoldRunnable)
        // Ignore the release of a press that started in a dialog.
        if (!okDown) return
        okDown = false
        if (okHeld || event.isCanceled) return
        tv("activate()") { result ->
            if (result.startsWith("tap:")) {
                val (x, y) = result.removePrefix("tap:").split(',').map { it.toFloat() }
                tap(x, y)
            }
        }
    }

    /** Short Back = close menu or page back; short Menu = item menu. Holding either = settings. */
    private fun handleHoldKey(event: KeyEvent) {
        if (event.action == KeyEvent.ACTION_DOWN) {
            if (event.repeatCount == 0) {
                heldKey = event.keyCode
                holdFired = false
                handler.postDelayed(holdRunnable, HOLD_MS)
            }
            return
        }
        if (heldKey != event.keyCode) return
        heldKey = 0
        handler.removeCallbacks(holdRunnable)
        if (holdFired || event.isCanceled) return
        if (event.keyCode == KeyEvent.KEYCODE_MENU) {
            tv("menu()")
        } else {
            tv("dismiss()") { dismissed -> if (dismissed != "true") goBack() }
        }
    }

    private fun goBack() {
        if (webView.canGoBack()) {
            webView.goBack()
            return
        }
        val now = System.currentTimeMillis()
        if (now - lastExitPress < EXIT_WINDOW_MS) {
            finish()
        } else {
            lastExitPress = now
            Toast.makeText(this, "Press Back again to exit (hold for settings)", Toast.LENGTH_SHORT)
                .show()
        }
    }

    /** Aurral listens for these standard key names on window. */
    private fun sendMediaKey(key: String) {
        if (webViewDead) return
        webView.evaluateJavascript(
            "window.dispatchEvent(new KeyboardEvent('keydown'," +
                "{key:'$key',code:'$key',bubbles:true,cancelable:true}));",
            null
        )
    }

    // ---- Lifecycle ----------------------------------------------------------

    @Suppress("DEPRECATION")
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            window.decorView.systemUiVisibility = (View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                or View.SYSTEM_UI_FLAG_FULLSCREEN
                or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                or View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION)
        } else {
            handler.removeCallbacks(holdRunnable)
            handler.removeCallbacks(okHoldRunnable)
            heldKey = 0
            okDown = false
        }
    }

    override fun onResume() {
        super.onResume()
        if (setupDialog?.isShowing == true) return
        // Back from "Check for updates" on first run: there is still no server to show.
        if (prefs.getString(KEY_URL, null) == null) showSetupDialog() else UpdateCheck.run(this)
    }

    override fun onPause() {
        CookieManager.getInstance().flush()
        super.onPause()
    }

    override fun onStop() {
        // Leaving the app (Home, TV off) pauses playback. Delete this line to keep it playing.
        sendMediaKey("MediaPause")
        super.onStop()
    }

    override fun onDestroy() {
        handler.removeCallbacks(holdRunnable)
        handler.removeCallbacks(okHoldRunnable)
        setupDialog?.dismiss()
        if (!webViewDead) {
            (webView.parent as? ViewGroup)?.removeView(webView)
            webView.destroy()
        }
        super.onDestroy()
    }
}
