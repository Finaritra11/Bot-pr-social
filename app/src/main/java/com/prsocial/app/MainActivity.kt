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
    private var stepPhase = 0 // 0 = chercher tâche sur PR.SOCIAL, 1 = vérifier tâche

    private val autoLoopRunnable = object : Runnable {
        override fun run() {
            if (!isAutoRunning) return
            executeAutoStep()
            handler.postDelayed(this, 4500L)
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
                updateStatus("Onglet tâche ouvert · Action auto dans 3s...")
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
                // Empêche d'ouvrir l'app externe Instagram/TikTok pour tout faire dans la WebView
                if (url.startsWith("http://") || url.startsWith("https://")) {
                    return false
                }
                return true
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                if (!isAutoRunning) return

                if (isPopup) {
                    updateStatus("Page cible chargée · Clic Follow/Like...")
                    handler.postDelayed({
                        injectSocialActionClick(targetWebView)
                        // Attendre 4s après le clic social puis fermer l'onglet et vérifier sur PR.SOCIAL
                        handler.postDelayed({
                            closePopupWebView()
                            stepPhase = 1
                            updateStatus("Retour PR.SOCIAL · Vérification de la tâche...")
                            injectPrSocialVerifyClick()
                        }, 4000L)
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
            val rawUrl = etSiteUrl.text.toString().trim()
            if (rawUrl.isEmpty()) {
                Toast.makeText(this, "Entre une URL valide", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            val finalUrl = normalizeUrl(rawUrl)
            etSiteUrl.setText(finalUrl)
            updateStatus("Chargement de $finalUrl...")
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
            clickElementByKeywords(webViewSite, listOf("earn", "tasks", "tâches", "gagner"))
        }

        navMyTasks.setOnClickListener {
            highlightNav(navMyTasks)
            clickElementByKeywords(webViewSite, listOf("my tasks", "mes tâches", "history"))
        }

        navWallet.setOnClickListener {
            highlightNav(navWallet)
            clickElementByKeywords(webViewSite, listOf("wallet", "portefeuille", "balance", "withdraw"))
        }
    }

    private fun startAutomation() {
        isAutoRunning = true
        stepPhase = 0
        updateStatus("AUTO ON · Recherche et clic automatique sur PR.SOCIAL...")
        startOverlayServiceSafely()
        handler.removeCallbacks(autoLoopRunnable)
        handler.post(autoLoopRunnable)
    }

    private fun stopAutomation() {
        isAutoRunning = false
        handler.removeCallbacks(autoLoopRunnable)
        closePopupWebView()
        updateStatus("AUTO OFF · Arrêté")
        stopOverlayServiceSafely()
    }

    private fun executeAutoStep() {
        // Si un onglet tâche est déjà ouvert, on le laisse finir son cycle
        if (popupWebView != null) return

        if (stepPhase == 1) {
            updateStatus("Clic sur Vérifier / Confirmer...")
            injectPrSocialVerifyClick()
            stepPhase = 0
        } else {
            updateStatus("Recherche d'une tâche disponible...")
            injectPrSocialTaskClick()
        }
    }

    private fun injectPrSocialTaskClick() {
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

                const keywords = ['follow', 'like', 'subscribe', 'start', 'open', 'execute', 'do task', 'suivre', 'aimer', 'exécuter', 'ouvrir', 'démarrer', 'выполнить', 'подписаться', 'лайк'];
                const candidates = Array.from(document.querySelectorAll('button, a.btn, a[role="button"], .task-btn, .btn-primary, .btn-success'));
                for (const el of candidates) {
                    const style = window.getComputedStyle(el);
                    if (style.display === 'none' || style.visibility === 'hidden' || el.disabled) continue;
                    const text = (el.innerText || el.textContent || '').trim().toLowerCase();
                    if (!text || text.includes('skip') || text.includes('ignore') || text.includes('cancel') || text.includes('report')) continue;
                    if (keywords.some(k => text === k || text.includes(k))) {
                        el.scrollIntoView({ behavior: 'smooth', block: 'center' });
                        simulateMouseClick(el);
                        return 'CLICKED:' + text;
                    }
                }
                return 'NO_TASK';
            })();
        """.trimIndent()

        webViewSite.evaluateJavascript(js) { result ->
            val clean = result?.replace("\"", "").orEmpty()
            if (clean.startsWith("CLICKED:")) {
                updateStatus("Clic tâche : ${clean.removePrefix("CLICKED:")}")
            }
        }
    }

    private fun injectPrSocialVerifyClick() {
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

                const verifyWords = ['check', 'verify', 'confirm', 'done', 'complete', 'vérifier', 'confirmer', 'valider', 'проверить'];
                const candidates = Array.from(document.querySelectorAll('button, a.btn, a[role="button"], .btn'));
                for (const el of candidates) {
                    const style = window.getComputedStyle(el);
                    if (style.display === 'none' || style.visibility === 'hidden' || el.disabled) continue;
                    const text = (el.innerText || el.textContent || '').trim().toLowerCase();
                    if (verifyWords.some(k => text === k || text.includes(k))) {
                        simulateMouseClick(el);
                        return 'VERIFIED:' + text;
                    }
                }
                return 'NO_VERIFY';
            })();
        """.trimIndent()

        webViewSite.evaluateJavascript(js) { result ->
            val clean = result?.replace("\"", "").orEmpty()
            if (clean.startsWith("VERIFIED:")) {
                updateStatus("Vérification cliquée : ${clean.removePrefix("VERIFIED:")}")
            }
        }
    }

    private fun injectSocialActionClick(targetWebView: WebView) {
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

                // Boutons Instagram / TikTok / YouTube / X
                const actionWords = ['follow', 'suivre', 's’abonner', "s'abonner", 'subscribe', 'like', 'j’aime', "j'aime"];
                const alreadyDone = ['following', 'abonné', 'déjà abonné', 'requested', 'demandé', 'subscribed', 'unlike'];

                const buttons = Array.from(document.querySelectorAll('button, div[role="button"], a[role="button"], span[role="button"]'));
                for (const btn of buttons) {
                    const txt = (btn.innerText || btn.getAttribute('aria-label') || '').trim().toLowerCase();
                    if (!txt) continue;
                    if (alreadyDone.some(d => txt === d || txt.includes(d))) continue;
                    if (actionWords.some(w => txt === w || txt === w + ' back')) {
                        simulateMouseClick(btn);
                        return 'SOCIAL_CLICKED:' + txt;
                    }
                }

                // Bouton Like SVG sur Instagram (aria-label="Like" ou "J’aime")
                const likeSvg = document.querySelector('svg[aria-label="Like"], svg[aria-label="J’aime"], svg[aria-label="J\'aime"]');
                if (likeSvg) {
                    const clickable = likeSvg.closest('button, div[role="button"]') || likeSvg.parentElement;
                    if (clickable) {
                        simulateMouseClick(clickable);
                        return 'SOCIAL_CLICKED:like_svg';
                    }
                }

                return 'NO_SOCIAL_BTN';
            })();
        """.trimIndent()

        targetWebView.evaluateJavascript(js) { result ->
            val clean = result?.replace("\"", "").orEmpty()
            if (clean.startsWith("SOCIAL_CLICKED:")) {
                updateStatus("Action réseau exécutée : ${clean.removePrefix("SOCIAL_CLICKED:")}")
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
