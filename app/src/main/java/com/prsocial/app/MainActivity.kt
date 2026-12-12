package com.prsocial.app

import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.provider.Settings
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity

class MainActivity : AppCompatActivity() {

    private lateinit var etSiteUrl: EditText
    private lateinit var btnLoadSite: Button
    private lateinit var etProfileLink: EditText
    private lateinit var btnStartAuto: Button
    private lateinit var btnStopAuto: Button
    private lateinit var tvAutoStatus: TextView
    private lateinit var webViewSite: WebView

    private lateinit var navHome: TextView
    private lateinit var navTasks: TextView
    private lateinit var navMyTasks: TextView
    private lateinit var navWallet: TextView

    private val handler = Handler(Looper.getMainLooper())
    private var isAutoRunning = false
    private var popupWebView: WebView? = null

    private val autoLoopRunnable = object : Runnable {
        override fun run() {
            if (!isAutoRunning) return
            if (popupWebView == null) {
                injectInstagramTaskClick()
            }
            handler.postDelayed(this, 4000L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        initViews()
        setupWebView(webViewSite, isPopup = false)
        setupControls()
        setupBottomNavigation()

        val initialUrl = etSiteUrl.text.toString().trim().ifEmpty { "https://pr.social" }
        webViewSite.loadUrl(normalizeUrl(initialUrl))
    }

    private fun initViews() {
        etSiteUrl = findViewById(R.id.etSiteUrl)
        btnLoadSite = findViewById(R.id.btnLoadSite)
        etProfileLink = findViewById(R.id.etProfileLink)
        btnStartAuto = findViewById(R.id.btnStartAuto)
        btnStopAuto = findViewById(R.id.btnStopAuto)
        tvAutoStatus = findViewById(R.id.tvAutoStatus)
        webViewSite = findViewById(R.id.webViewSite)

        navHome = findViewById(R.id.navHome)
        navTasks = findViewById(R.id.navTasks)
        navMyTasks = findViewById(R.id.navMyTasks)
        navWallet = findViewById(R.id.navWallet)
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun setupWebView(targetWebView: WebView, isPopup: Boolean) {
        val settings: WebSettings = targetWebView.settings
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        settings.databaseEnabled = true
        settings.javaScriptCanOpenWindowsAutomatically = true
        settings.setSupportMultipleWindows(true)
        settings.loadWithOverviewMode = true
        settings.useWideViewPort = true
        settings.builtInZoomControls = true
        settings.displayZoomControls = false
        settings.mediaPlaybackRequiresUserGesture = false
        settings.userAgentString =
            "Mozilla/5.0 (Linux; Android 13; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Mobile Safari/537.36"

        val cookieManager = CookieManager.getInstance()
        cookieManager.setAcceptCookie(true)
        cookieManager.setAcceptThirdPartyCookies(targetWebView, true)

        targetWebView.webChromeClient = object : WebChromeClient() {
            override fun onCreateWindow(
                view: WebView?,
                isDialog: Boolean,
                isUserGesture: Boolean,
                resultMsg: Message?
            ): Boolean {
                val newWeb = WebView(this@MainActivity)
                setupWebView(newWeb, isPopup = true)
                popupWebView = newWeb

                val root = findViewById<ViewGroup>(android.R.id.content)
                root.addView(
                    newWeb,
                    FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT
                    )
                )

                val transport = resultMsg?.obj as? WebView.WebViewTransport
                transport?.webView = newWeb
                resultMsg?.sendToTarget()
                updateStatus("IG ouvert · Action auto...")
                return true
            }

            override fun onCloseWindow(window: WebView?) {
                closePopupWebView()
            }
        }

        targetWebView.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(
                view: WebView?,
                request: WebResourceRequest?
            ): Boolean {
                val url = request?.url?.toString() ?: return false
                if (url.startsWith("http://") || url.startsWith("https://")) {
                    return false
                }
                return true
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                if (!isAutoRunning) return

                if (isPopup) {
                    handler.postDelayed({
                        injectInstagramActionClick(targetWebView)
                        handler.postDelayed({
                            closePopupWebView()
                            updateStatus("IG terminé · Tâche suivante...")
                        }, 3500L)
                    }, 2500L)
                }
            }
        }
    }

    private fun closePopupWebView() {
        popupWebView?.let { popup ->
            try {
                val root = findViewById<ViewGroup>(android.R.id.content)
                root.removeView(popup)
                popup.destroy()
            } catch (_: Exception) {
            }
        }
        popupWebView = null
    }

    private fun setupControls() {
        btnLoadSite.setOnClickListener {
            val rawUrl = etSiteUrl.text.toString().trim().ifEmpty { "https://pr.social" }
            val finalUrl = normalizeUrl(rawUrl)
            etSiteUrl.setText(finalUrl)
            updateStatus("Chargement $finalUrl...")
            webViewSite.loadUrl(finalUrl)
        }

        btnStartAuto.setOnClickListener {
            if (!canDrawOverlays()) {
                requestOverlayPermission()
                return@setOnClickListener
            }
            startAutomation()
        }

        btnStopAuto.setOnClickListener {
            stopAutomation()
        }
    }

    private fun setupBottomNavigation() {
        val navItems = listOf(navHome, navTasks, navMyTasks, navWallet)

        fun highlightNav(selected: TextView) {
            for (item in navItems) {
                if (item == selected) {
                    item.setTextColor(Color.parseColor("#FFFFFF"))
                    item.setTypeface(null, Typeface.BOLD)
                } else {
                    item.setTextColor(Color.parseColor("#9CA3AF"))
                    item.setTypeface(null, Typeface.NORMAL)
                }
            }
        }

        navHome.setOnClickListener {
            highlightNav(navHome)
            webViewSite.loadUrl(normalizeUrl(etSiteUrl.text.toString().ifEmpty { "https://pr.social" }))
        }

        navTasks.setOnClickListener {
            highlightNav(navTasks)
            clickElementByKeywords(webViewSite, listOf("instagram", "tasks", "tâches", "earn"))
        }

        navMyTasks.setOnClickListener {
            highlightNav(navMyTasks)
            clickElementByKeywords(webViewSite, listOf("my tasks", "mes tâches"))
        }

        navWallet.setOnClickListener {
            highlightNav(navWallet)
            clickElementByKeywords(webViewSite, listOf("wallet", "portefeuille", "balance"))
        }
    }

    private fun startAutomation() {
        isAutoRunning = true
        updateStatus("AUTO IG ACTIF · Clic continu sur tâches Instagram...")
        startOverlayServiceSafely()
        handler.removeCallbacks(autoLoopRunnable)
        handler.post(autoLoopRunnable)
    }

    private fun stopAutomation() {
        isAutoRunning = false
        handler.removeCallbacks(autoLoopRunnable)
        closePopupWebView()
        updateStatus("AUTO IG ARRÊTÉ")
        stopOverlayServiceSafely()
    }

    private fun injectInstagramTaskClick() {
        val js = """
            (function() {
                function simulateMouseClick(el) {
                    const rect = el.getBoundingClientRect();
                    const x = rect.left + rect.width / 2;
                    const y = rect.top + rect.height / 2;
                    ['pointerdown', 'mousedown', 'pointerup', 'mouseup', 'click'].forEach(type => {
                        el.dispatchEvent(new MouseEvent(type, {
                            view: window,
                            bubbles: true,
                            cancelable: true,
                            clientX: x,
                            clientY: y
                        }));
                    });
                }

                const blockedPlatforms = ['tiktok', 'youtube', 'telegram', 'twitter', 'x.com', 'facebook', 'vk', 'twitch', 'discord', 'spotify'];
                const actionWords = ['follow', 'like', 'suivre', 'aimer', 'start', 'open', 'execute', 'do task', 'démarrer', 'ouvrir', 'exécuter'];
                const skipWords = ['skip', 'ignore', 'cancel', 'hide', 'passer', 'ignorer', 'annuler'];

                const cards = Array.from(document.querySelectorAll('.task-item, .task-card, .card, tr, li, div'));
                for (const card of cards) {
                    const cardText = (card.innerText || '').toLowerCase();
                    if (!cardText.includes('instagram')) continue;
                    if (blockedPlatforms.some(p => cardText.includes(p))) continue;

                    const buttons = Array.from(card.querySelectorAll('button, a, span[role="button"], div[role="button"]'));
                    for (const btn of buttons) {
                        const style = window.getComputedStyle(btn);
                        if (style.display === 'none' || style.visibility === 'hidden' || btn.disabled) continue;
                        const txt = (btn.innerText || btn.textContent || '').trim().toLowerCase();
                        if (!txt || skipWords.some(s => txt.includes(s))) continue;
                        if (actionWords.some(w => txt === w || txt.includes(w))) {
                            btn.scrollIntoView({ behavior: 'smooth', block: 'center' });
                            simulateMouseClick(btn);
                            return 'IG_TASK_CLICKED:' + txt;
                        }
                    }
                }

                // Repli : bouton d'action direct si la page filtre déjà uniquement Instagram
                const pageText = (document.body.innerText || '').toLowerCase();
                if (pageText.includes('instagram')) {
                    const fallbackBtns = Array.from(document.querySelectorAll('button, a.btn, a[role="button"]'));
                    for (const btn of fallbackBtns) {
                        const style = window.getComputedStyle(btn);
                        if (style.display === 'none' || style.visibility === 'hidden' || btn.disabled) continue;
                        const txt = (btn.innerText || btn.textContent || '').trim().toLowerCase();
                        const context = ((btn.parentElement && btn.parentElement.innerText) || '').toLowerCase();
                        if (blockedPlatforms.some(p => context.includes(p) || txt.includes(p))) continue;
                        if (!txt || skipWords.some(s => txt.includes(s))) continue;
                        if (actionWords.some(w => txt === w || txt.includes(w))) {
                            btn.scrollIntoView({ behavior: 'smooth', block: 'center' });
                            simulateMouseClick(btn);
                            return 'IG_FALLBACK_CLICKED:' + txt;
                        }
                    }
                }

                return 'NO_IG_TASK';
            })();
        """.trimIndent()

        webViewSite.evaluateJavascript(js) { result ->
            val clean = result?.replace("\"", "").orEmpty()
            if (clean.startsWith("IG_")) {
                updateStatus("Clic tâche IG : ${clean.substringAfter(":")}")
            }
        }
    }

    private fun injectInstagramActionClick(targetWebView: WebView) {
        val js = """
            (function() {
                function simulateMouseClick(el) {
                    const rect = el.getBoundingClientRect();
                    const x = rect.left + rect.width / 2;
                    const y = rect.top + rect.height / 2;
                    ['pointerdown', 'mousedown', 'pointerup', 'mouseup', 'click'].forEach(type => {
                        el.dispatchEvent(new MouseEvent(type, {
                            view: window,
                            bubbles: true,
                            cancelable: true,
                            clientX: x,
                            clientY: y
                        }));
                    });
                }

                const followWords = ['follow', 'suivre'];
                const alreadyWords = ['following', 'abonné', 'déjà abonné', 'requested', 'demandé'];

                const buttons = Array.from(document.querySelectorAll('button, div[role="button"], span[role="button"]'));
                for (const btn of buttons) {
                    const txt = (btn.innerText || btn.getAttribute('aria-label') || '').trim().toLowerCase();
                    if (!txt) continue;
                    if (alreadyWords.some(a => txt === a || txt.includes(a))) continue;
                    if (followWords.some(f => txt === f || txt === f + ' back')) {
                        simulateMouseClick(btn);
                        return 'IG_ACTION:' + txt;
                    }
                }

                const likeSvg = document.querySelector('svg[aria-label="Like"], svg[aria-label="J’aime"], svg[aria-label="J\'aime"]');
                if (likeSvg) {
                    const target = likeSvg.closest('button, div[role="button"]') || likeSvg.parentElement;
                    if (target) {
                        simulateMouseClick(target);
                        return 'IG_ACTION:like';
                    }
                }

                return 'NO_IG_ACTION';
            })();
        """.trimIndent()

        targetWebView.evaluateJavascript(js) { result ->
            val clean = result?.replace("\"", "").orEmpty()
            if (clean.startsWith("IG_ACTION:")) {
                updateStatus("Action IG exécutée : ${clean.removePrefix("IG_ACTION:")}")
            }
        }
    }

    private fun clickElementByKeywords(targetWebView: WebView, keywords: List<String>) {
        val listJs = keywords.joinToString(",") { "\"${it.replace("\"", "\\\"")}\"" }
        val js = """
            (function() {
                const words = [$listJs];
                const els = Array.from(document.querySelectorAll('a, button, span, div'));
                for (const el of els) {
                    const t = (el.innerText || el.textContent || '').trim().toLowerCase();
                    if (t && words.some(w => t === w || t.includes(w))) {
                        el.click();
                        return true;
                    }
                }
                return false;
            })();
        """.trimIndent()
        targetWebView.evaluateJavascript(js, null)
    }

    private fun updateStatus(msg: String) {
        runOnUiThread {
            tvAutoStatus.text = msg
        }
    }

    private fun normalizeUrl(raw: String): String {
        val trimmed = raw.trim()
        return if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) {
            trimmed
        } else {
            "https://$trimmed"
        }
    }

    private fun canDrawOverlays(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            Settings.canDrawOverlays(this)
        } else {
            true
        }
    }

    private fun requestOverlayPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            Toast.makeText(
                this,
                "Autorise la superposition d'écran pour le contrôle flottant",
                Toast.LENGTH_LONG
            ).show()
            val intent = Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:$packageName")
            )
            startActivity(intent)
        }
    }

    private fun startOverlayServiceSafely() {
        try {
            val intent = Intent(this, FloatingOverlayService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                startForegroundService(intent)
            } else {
                startService(intent)
            }
        } catch (_: Exception) {
            try {
                startService(Intent(this, FloatingOverlayService::class.java))
            } catch (_: Exception) {
            }
        }
    }

    private fun stopOverlayServiceSafely() {
        try {
            stopService(Intent(this, FloatingOverlayService::class.java))
        } catch (_: Exception) {
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (popupWebView != null) {
            closePopupWebView()
            return
        }
        if (::webViewSite.isInitialized && webViewSite.canGoBack()) {
            webViewSite.goBack()
        } else {
            @Suppress("DEPRECATION")
            super.onBackPressed()
        }
    }

    override fun onDestroy() {
        isAutoRunning = false
        handler.removeCallbacks(autoLoopRunnable)
        closePopupWebView()
        super.onDestroy()
    }
}
