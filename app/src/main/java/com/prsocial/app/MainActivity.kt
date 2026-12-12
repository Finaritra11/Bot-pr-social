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
import android.provider.Settings
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.EditText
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

    private val autoRunnable = object : Runnable {
        override fun run() {
            if (!isAutoRunning) return
            runAutomationTick()
            handler.postDelayed(this, 4000L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        initViews()
        setupWebView()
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
    private fun setupWebView() {
        val settings: WebSettings = webViewSite.settings
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        settings.databaseEnabled = true
        settings.loadWithOverviewMode = true
        settings.useWideViewPort = true
        settings.builtInZoomControls = true
        settings.displayZoomControls = false
        settings.mediaPlaybackRequiresUserGesture = false

        webViewSite.webChromeClient = WebChromeClient()
        webViewSite.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(
                view: WebView?,
                request: WebResourceRequest?
            ): Boolean {
                val targetUrl = request?.url?.toString() ?: return false
                return false
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                if (isAutoRunning) {
                    injectDomScanScript()
                }
            }
        }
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
            tvAutoStatus.text = "Chargement de $finalUrl..."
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
            val base = normalizeUrl(etSiteUrl.text.toString().trim().ifEmpty { "https://pr.social" })
            webViewSite.loadUrl(base)
        }

        navTasks.setOnClickListener {
            highlightNav(navTasks)
            injectDomClickByText(listOf("Tâches", "Tasks", "Earn"))
        }

        navMyTasks.setOnClickListener {
            highlightNav(navMyTasks)
            injectDomClickByText(listOf("Mes tâches", "My Tasks", "History"))
        }

        navWallet.setOnClickListener {
            highlightNav(navWallet)
            injectDomClickByText(listOf("Portefeuille", "Wallet", "Balance"))
        }
    }

    private fun startAutomation() {
        isAutoRunning = true
        tvAutoStatus.text = "AUTO ACTIF · Analyse DOM en cours..."
        startOverlayServiceSafely()
        handler.removeCallbacks(autoRunnable)
        handler.post(autoRunnable)
    }

    private fun stopAutomation() {
        isAutoRunning = false
        handler.removeCallbacks(autoRunnable)
        tvAutoStatus.text = "AUTO ARRÊTÉ · Prêt"
        stopOverlayServiceSafely()
    }

    private fun runAutomationTick() {
        val profile = etProfileLink.text.toString().trim()
        val statusLabel = if (profile.isEmpty()) {
            "AUTO ACTIF · Recherche de tâches..."
        } else {
            "AUTO ACTIF · Profil : $profile"
        }
        tvAutoStatus.text = statusLabel
        injectDomScanScript()
    }

    private fun injectDomScanScript() {
        val js = """
            (function() {
                try {
                    const buttons = Array.from(document.querySelectorAll('a, button, input[type="button"], input[type="submit"]'));
                    const visibleTexts = buttons
                        .map(el => (el.innerText || el.value || '').trim())
                        .filter(t => t.length > 0)
                        .slice(0, 15);
                    return JSON.stringify({ ok: true, count: buttons.length, sample: visibleTexts });
                } catch (e) {
                    return JSON.stringify({ ok: false, error: String(e) });
                }
            })();
        """.trimIndent()

        webViewSite.evaluateJavascript(js, null)
    }

    private fun injectDomClickByText(labels: List<String>) {
        val escaped = labels.joinToString(",") { "\"${it.replace("\"", "\\\"")}\"" }
        val js = """
            (function() {
                const targets = [$escaped].map(s => s.toLowerCase());
                const elements = Array.from(document.querySelectorAll('a, button, div, span'));
                for (const el of elements) {
                    const txt = (el.innerText || el.textContent || '').trim().toLowerCase();
                    if (txt && targets.some(t => txt === t || txt.includes(t))) {
                        el.click();
                        return true;
                    }
                }
                return false;
            })();
        """.trimIndent()

        webViewSite.evaluateJavascript(js, null)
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
                "Autorise la superposition d'écran pour le bouton flottant",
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
        if (::webViewSite.isInitialized && webViewSite.canGoBack()) {
            webViewSite.goBack()
        } else {
            @Suppress("DEPRECATION")
            super.onBackPressed()
        }
    }

    override fun onDestroy() {
        isAutoRunning = false
        handler.removeCallbacks(autoRunnable)
        super.onDestroy()
    }
}
