package com.prsocial.app

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.Menu
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.prsocial.app.databinding.ActivityMainBinding
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private var autoLoopJob: Job? = null

    @Volatile
    private var lastActionTimestampMs: Long = 0L

    @Volatile
    private var pendingIgUrl: String? = null

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        setupBottomNavigation()
        restoreSavedData()
        setupWebView()
        setupButtons()
        checkOverlayPermissionAndStart()
    }

    private fun restoreSavedData() {
        val prefs = getSharedPreferences("pr_social_prefs", Context.MODE_PRIVATE)
        binding.etSiteUrl.setText(prefs.getString("site_url", "https://pr.social"))
        binding.etProfileLink.setText(prefs.getString("profile_link", ""))
    }

    private fun saveData() {
        val siteUrl = binding.etSiteUrl.text.toString().trim().ifEmpty { "https://pr.social" }
        val profileLink = binding.etProfileLink.text.toString().trim()
        getSharedPreferences("pr_social_prefs", Context.MODE_PRIVATE)
            .edit()
            .putString("site_url", siteUrl)
            .putString("profile_link", profileLink)
            .apply()
    }

    private fun normalizeUrl(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return "https://pr.social"
        return if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) {
            trimmed
        } else {
            "https://$trimmed"
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun setupWebView() {
        val cookieManager = CookieManager.getInstance()
        cookieManager.setAcceptCookie(true)
        cookieManager.setAcceptThirdPartyCookies(binding.webViewSite, true)

        binding.webViewSite.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            loadWithOverviewMode = true
            useWideViewPort = true
            cacheMode = WebSettings.LOAD_DEFAULT
            mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
            userAgentString = userAgentString.replace("; wv", "")
        }

        binding.webViewSite.addJavascriptInterface(BotBridge(), "AndroidBot")

        binding.webViewSite.webChromeClient = WebChromeClient()
        binding.webViewSite.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                val targetUrl = request?.url?.toString().orEmpty()
                if (targetUrl.isEmpty()) return false

                val lower = targetUrl.lowercase(Locale.ROOT)
                val isExternalSocial = lower.contains("instagram.com") ||
                    lower.contains("tiktok.com") ||
                    lower.contains("facebook.com") ||
                    lower.contains("t.me") ||
                    lower.contains("youtube.com") ||
                    lower.startsWith("intent://")

                if (isExternalSocial && BotState.isRunning) {
                    pendingIgUrl = targetUrl
                    openExternalTarget(targetUrl)
                    return true
                }
                return false
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                if (!url.isNullOrBlank() && !url.contains("instagram.com")) {
                    binding.etSiteUrl.setText(url)
                }
            }
        }

        val initialUrl = normalizeUrl(binding.etSiteUrl.text.toString())
        binding.webViewSite.loadUrl(initialUrl)
    }

    private fun setupButtons() {
        binding.btnLoadSite.setOnClickListener {
            saveData()
            val url = normalizeUrl(binding.etSiteUrl.text.toString())
            binding.webViewSite.loadUrl(url)
            updateStatus("Chargement de $url")
        }

        binding.btnStartAuto.setOnClickListener {
            saveData()
            val profile = binding.etProfileLink.text.toString().trim()
            if (profile.isEmpty()) {
                Toast.makeText(this, "Renseigne ton lien ou @nom de profil", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            checkOverlayPermissionAndStart()
            startAutonomousLoop(profile)
        }

        binding.btnStopAuto.setOnClickListener {
            stopAutonomousLoop("AUTO OFF")
        }
    }

    private fun startAutonomousLoop(profileInput: String) {
        autoLoopJob?.cancel()
        BotState.isRunning = true
        BotState.isPaused = false
        BotState.statusText = "Mode 100% Auto actif"
        updateStatus("Mode 100% Auto actif pour $profileInput")

        autoLoopJob = lifecycleScope.launch {
            while (isActive && BotState.isRunning) {
                if (BotState.isPaused) {
                    BotState.secondsRemaining = 0
                    updateStatus("En pause...")
                    delay(1000L)
                    continue
                }

                val now = System.currentTimeMillis()
                if (now - lastActionTimestampMs >= 2500L) {
                    lastActionTimestampMs = now
                    runDomAutomationStep(profileInput)
                }

                countdownTick(3, "Scan auto dans")
            }
        }
    }

    private fun runDomAutomationStep(profileInput: String) {
        val safeProfile = profileInput
            .replace("\\", "\\\\")
            .replace("'", "\\'")

        val js = """
            (function() {
                try {
                    const bodyText = (document.body && document.body.innerText) ? document.body.innerText.toLowerCase() : '';
                    const elements = Array.from(document.querySelectorAll('button, a, [role="button"], input[type="button"], input[type="submit"]'));

                    function findByText(keywords) {
                        return elements.find(el => {
                            const rect = el.getBoundingClientRect();
                            if (rect.width === 0 || rect.height === 0) return false;
                            const style = window.getComputedStyle(el);
                            if (style.display === 'none' || style.visibility === 'hidden' || el.disabled) return false;
                            const txt = (el.innerText || el.value || el.textContent || '').trim().toLowerCase();
                            return keywords.some(k => txt.includes(k));
                        });
                    }

                    if (bodyText.includes('trop vite') || bodyText.includes('too fast') || bodyText.includes('not subscribed') || bodyText.includes('abonnement')) {
                        const retryBtn = findByText(['réessayer', 'retry', 'vérifier', 'check']);
                        if (retryBtn) {
                            retryBtn.click();
                            AndroidBot.onStepEvent('RETRY', 'Nouvelle tentative de vérification');
                            return;
                        }
                    }

                    if (bodyText.includes('envoyée pour vérification') || bodyText.includes('sent for verification') || bodyText.includes('vérifiée')) {
                        const nextBtn = findByText(['suivant', 'next', 'continuer', 'continue', 'autre tâche', 'new task']);
                        if (nextBtn) {
                            nextBtn.click();
                            AndroidBot.onStepEvent('TASK_DONE', 'Tâche validée -> tâche suivante');
                            return;
                        }
                    }

                    const verifyBtn = findByText(['vérifier mon abonnement', 'vérifier', 'verify', 'check subscription', 'confirm']);
                    if (verifyBtn) {
                        verifyBtn.click();
                        AndroidBot.onStepEvent('VERIFY_CLICK', 'Clic sur Vérifier');
                        return;
                    }

                    const startBtn = findByText(['commencer', 'start', 'exécuter', 'ouvrir la tâche', 'open task']);
                    if (startBtn) {
                        startBtn.click();
                        AndroidBot.onStepEvent('START_CLICK', 'Clic sur Commencer');
                        return;
                    }

                    const profileInputs = Array.from(document.querySelectorAll('input[type="text"], input[type="url"], input:not([type])'));
                    const targetInput = profileInputs.find(inp => {
                        const ph = (inp.placeholder || inp.name || inp.id || '').toLowerCase();
                        return ph.includes('profile') || ph.includes('profil') || ph.includes('url') || ph.includes('link') || ph.includes('user') || ph.includes('compte') || ph.includes('lien');
                    });
                    if (targetInput && (!targetInput.value || targetInput.value.trim().length < 2)) {
                        targetInput.value = '$safeProfile';
                        targetInput.dispatchEvent(new Event('input', { bubbles: true }));
                        targetInput.dispatchEvent(new Event('change', { bubbles: true }));
                        AndroidBot.onStepEvent('PROFILE_FILLED', 'Lien de profil renseigné automatiquement');
                    }

                    AndroidBot.onStepEvent('IDLE', 'En attente d\'action / timer sur la page');
                } catch (err) {
                    AndroidBot.onStepEvent('ERROR', err.message || 'JS error');
                }
            })();
        """.trimIndent()

        binding.webViewSite.post {
            binding.webViewSite.evaluateJavascript(js, null)
        }
    }

    private fun openExternalTarget(url: String) {
        try {
            val lower = url.lowercase(Locale.ROOT)
            val pkg = when {
                lower.contains("instagram.com") -> "com.instagram.android"
                lower.contains("tiktok.com") -> "com.zhiliaoapp.musically"
                lower.contains("facebook.com") -> "com.facebook.katana"
                lower.contains("t.me") || lower.contains("telegram") -> "org.telegram.messenger"
                lower.contains("youtube.com") -> "com.google.android.youtube"
                else -> null
            }

            val intent = if (url.startsWith("intent://")) {
                Intent.parseUri(url, Intent.URI_INTENT_SCHEME).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            } else {
                Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                    if (pkg != null) setPackage(pkg)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            }
            startActivity(intent)
            updateStatus("Ouverture tâche externe...")
        } catch (_: Exception) {
            try {
                startActivity(
                    Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            } catch (_: Exception) {
            }
        }
    }

    private suspend fun countdownTick(seconds: Int, label: String) {
        for (sec in seconds downTo 1) {
            if (!BotState.isRunning) break
            while (BotState.isPaused && BotState.isRunning) {
                BotState.secondsRemaining = 0
                delay(500L)
            }
            BotState.statusText = label
            BotState.secondsRemaining = sec
            delay(1000L)
        }
        BotState.secondsRemaining = 0
    }

    private fun stopAutonomousLoop(reason: String) {
        autoLoopJob?.cancel()
        autoLoopJob = null
        BotState.isRunning = false
        BotState.isPaused = false
        BotState.secondsRemaining = 0
        BotState.statusText = reason
        updateStatus(reason)
    }

    private fun updateStatus(message: String) {
        runOnUiThread {
            binding.tvAutoStatus.text = message
        }
    }

    inner class BotBridge {
        @JavascriptInterface
        fun onStepEvent(eventType: String, detail: String) {
            runOnUiThread {
                if (eventType == "TASK_DONE") {
                    BotState.completedTasks += 1
                }
                BotState.statusText = detail
                binding.tvAutoStatus.text = "[$eventType] $detail"
            }
        }
    }

    private fun setupBottomNavigation() {
        val nav = binding.bottomNav
        nav.menu.clear()
        nav.menu.add(Menu.NONE, 1, 1, "Accueil")
        nav.menu.add(Menu.NONE, 2, 2, "Tâches")
        nav.menu.add(Menu.NONE, 3, 3, "Mes tâches")
        nav.menu.add(Menu.NONE, 4, 4, "Portefeuille")
        nav.menu.add(Menu.NONE, 5, 5, "Plus")
        nav.selectedItemId = 2
    }

    private fun checkOverlayPermissionAndStart() {
        if (!Settings.canDrawOverlays(this)) {
            val intent = Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:$packageName")
            )
            startActivity(intent)
        } else {
            startService(Intent(this, FloatingOverlayService::class.java))
        }
    }

    override fun onDestroy() {
        stopAutonomousLoop("Application fermée")
        super.onDestroy()
    }
}
                    openTargetUrl(sns, targetUrl)

                        countdownWait(recommendedDelaySec, "Validation #$orderId dans")

                        if (BotState.isRunning && !BotState.isPaused) {
                            verifyOrderCompletion(orderId, username, reward)
                        }
                        nextWaitSeconds = 5
                    }
                }.onFailure { err ->
                    if (err is ApiErrorException) {
                        val wait = if (err.retryAfterSeconds > 0) err.retryAfterSeconds else 60
                        appendLog("API [${err.code}] -> pause ${wait}s")
                        BotState.statusText = "Attente (${err.code})"
                        nextWaitSeconds = wait
                    } else {
                        appendLog("Erreur réseau : ${err.message}")
                        BotState.statusText = "Erreur réseau"
                        nextWaitSeconds = 20
                    }
                }

                if (BotState.isRunning) {
                    countdownWait(nextWaitSeconds, "Prochaine recherche dans")
                }
            }
        }
    }

    private suspend fun verifyOrderCompletion(orderId: String, username: String, reward: Double) {
        BotState.statusText = "Vérification #$orderId..."
        val checkEndpoint = "/check?order_id=${ApiClient.encode(orderId)}&account_identity=${ApiClient.encode(username)}"
        val checkRes = ApiClient.get(checkEndpoint)

        checkRes.onSuccess { json ->
            val status = json.optString("status", "ok")
            BotState.completedTasks += 1
            if (reward > 0.0) {
                BotState.earnedUsd += reward
            }
            appendLog("Tâche #$orderId vérifiée ($status) · Total: ${BotState.completedTasks}")
        }.onFailure { err ->
            appendLog("Échec vérification #$orderId : ${err.message}")
        }
    }

    private fun openTargetUrl(sns: String, url: String) {
        val packageNameForSns = when (sns.lowercase(Locale.ROOT)) {
            "instagram" -> "com.instagram.android"
            "tiktok" -> "com.zhiliaoapp.musically"
            "facebook" -> "com.facebook.katana"
            "telegram" -> "org.telegram.messenger"
            "youtube" -> "com.google.android.youtube"
            else -> null
        }

        try {
            val appIntent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                if (packageNameForSns != null) {
                    setPackage(packageNameForSns)
                }
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            startActivity(appIntent)
        } catch (_: Exception) {
            try {
                val webIntent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                startActivity(webIntent)
            } catch (e: Exception) {
                appendLog("Impossible d'ouvrir le lien : ${e.message}")
            }
        }
    }

    private suspend fun countdownWait(seconds: Int, label: String) {
        for (sec in seconds downTo 1) {
            if (!BotState.isRunning) break
            while (BotState.isPaused && BotState.isRunning) {
                BotState.secondsRemaining = 0
                delay(500L)
            }
            BotState.statusText = label
            BotState.secondsRemaining = sec
            delay(1000L)
        }
        BotState.secondsRemaining = 0
    }

    private fun stopAutomation(reason: String) {
        automationJob?.cancel()
        automationJob = null
        BotState.isRunning = false
        BotState.isPaused = false
        BotState.secondsRemaining = 0
        BotState.statusText = reason
        appendLog(reason)
    }

    private fun appendLog(message: String) {
        val time = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date())
        binding.tvLogs.append("[$time] $message\n")
        binding.scrollLogs.post {
            binding.scrollLogs.fullScroll(View.FOCUS_DOWN)
        }
    }

    private fun setupBottomNavigation() {
        val nav = binding.bottomNav
        nav.menu.clear()
        nav.menu.add(Menu.NONE, 1, 1, "Accueil")
        nav.menu.add(Menu.NONE, 2, 2, "Tâches")
        nav.menu.add(Menu.NONE, 3, 3, "Mes tâches")
        nav.menu.add(Menu.NONE, 4, 4, "Portefeuille")
        nav.menu.add(Menu.NONE, 5, 5, "Plus")
        nav.selectedItemId = 2
    }

    private fun checkOverlayPermissionAndStart() {
        if (!Settings.canDrawOverlays(this)) {
            val intent = Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:$packageName")
            )
            startActivity(intent)
        } else {
            startService(Intent(this, FloatingOverlayService::class.java))
        }
    }

    override fun onDestroy() {
        stopAutomation("Application fermée")
        super.onDestroy()
    }
}
