package com.prsocial.app

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.Menu
import android.view.View
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.prsocial.app.databinding.ActivityMainBinding
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private var automationJob: Job? = null
    private var recommendedDelaySec: Int = 15

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        setupBottomNavigation()
        restoreSavedInputs()
        setupListeners()
        checkOverlayPermissionAndStart()
        loadServices()
    }

    private fun restoreSavedInputs() {
        val prefs = getSharedPreferences("pr_social_prefs", Context.MODE_PRIVATE)
        binding.etIgUsername.setText(prefs.getString("ig_username", ""))
        binding.etServiceId.setText(prefs.getString("ig_service_id", ""))
    }

    private fun saveInputs(profileLinkOrName: String, sns: String, serviceId: String) {
        getSharedPreferences("pr_social_prefs", Context.MODE_PRIVATE)
            .edit()
            .putString("ig_username", profileLinkOrName)
            .putString("sns_platform", sns)
            .putString("ig_service_id", serviceId)
            .apply()
    }

    private fun detectSnsFromProfileLink(rawInput: String): String {
        val lower = rawInput.trim().lowercase(Locale.ROOT)
        return when {
            lower.contains("instagram.com") || lower.contains("instagr.am") -> "instagram"
            lower.contains("tiktok.com") || lower.contains("vm.tiktok.com") -> "tiktok"
            lower.contains("facebook.com") || lower.contains("fb.com") || lower.contains("fb.watch") -> "facebook"
            lower.contains("t.me") || lower.contains("telegram.me") || lower.contains("telegram.org") -> "telegram"
            lower.contains("youtube.com") || lower.contains("youtu.be") -> "youtube"
            lower.contains("x.com") || lower.contains("twitter.com") -> "twitter"
            else -> "instagram"
        }
    }

    private fun extractUsernameFromProfileLink(rawInput: String): String {
        val trimmed = rawInput.trim()
        if (trimmed.isEmpty()) return ""

        val segment = if (trimmed.contains("://") || trimmed.contains("/")) {
            val withoutQuery = trimmed
                .substringBefore("?")
                .substringBefore("#")
                .trimEnd('/')
            withoutQuery.substringAfterLast("/")
        } else {
            trimmed
        }

        return segment
            .removePrefix("@")
            .trim()
            .lowercase(Locale.ROOT)
    }

    private fun setupListeners() {
        binding.btnLinkAccount.setOnClickListener {
            verifyAndLinkByProfileLink()
        }

        binding.tvLinkAccount.setOnClickListener {
            verifyAndLinkByProfileLink()
        }

        binding.btnStartBot.setOnClickListener {
            val rawInput = binding.etIgUsername.text.toString().trim()
            val sns = detectSnsFromProfileLink(rawInput)
            val username = extractUsernameFromProfileLink(rawInput)
            val serviceId = binding.etServiceId.text.toString().trim()

            if (username.isEmpty()) {
                Toast.makeText(this, "Colle un lien de profil", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            if (serviceId.isEmpty()) {
                Toast.makeText(this, "Service ID manquant", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }

            saveInputs(rawInput, sns, serviceId)
            checkOverlayPermissionAndStart()
            startAutomationLoop(sns, username, serviceId)
        }

        binding.btnStopBot.setOnClickListener {
            stopAutomation("Arrêté manuellement")
        }
    }

    private fun verifyAndLinkByProfileLink() {
        val rawInput = binding.etIgUsername.text.toString().trim()
        val sns = detectSnsFromProfileLink(rawInput)
        val username = extractUsernameFromProfileLink(rawInput)

        if (username.isEmpty()) {
            Toast.makeText(this, "Colle un lien de profil", Toast.LENGTH_SHORT).show()
            return
        }

        saveInputs(rawInput, sns, binding.etServiceId.text.toString().trim())
        appendLog("Vérification profil [$sns] @$username ($rawInput)...")

        lifecycleScope.launch {
            val checkRes = ApiClient.get(
                "/check?account_identity=${ApiClient.encode(username)}&platform=${ApiClient.encode(sns)}"
            )
            checkRes.onSuccess { checkJson ->
                appendLog("Vérification /check : $checkJson")
            }.onFailure { checkErr ->
                appendLog("Info /check : ${checkErr.message}")
            }

            val body = JSONObject().apply {
                put("platform", sns)
                put("usernames", JSONArray().put(username))
                if (rawInput.startsWith("http")) {
                    put("url", rawInput)
                }
            }
            val addRes = ApiClient.postJson("/accounts/add", body)
            addRes.onSuccess { addJson ->
                appendLog("Liaison /accounts/add : $addJson")
                Toast.makeText(this@MainActivity, "Profil @$username ($sns) vérifié/lié", Toast.LENGTH_SHORT).show()
            }.onFailure { addErr ->
                appendLog("Erreur /accounts/add : ${addErr.message}")
            }
        }
    }

    private fun loadServices() {
        appendLog("Chargement /services...")
        lifecycleScope.launch {
            val result = ApiClient.get("/services")
            result.onSuccess { json ->
                val servicesArray = json.optJSONArray("services") ?: JSONArray()
                val targetSns = detectSnsFromProfileLink(binding.etIgUsername.text.toString())

                var chosenId = ""
                var chosenName = ""
                var maxAvailable = 0

                for (i in 0 until servicesArray.length()) {
                    val item = servicesArray.optJSONObject(i) ?: continue
                    val platform = item.optString("platform", "").lowercase(Locale.ROOT)
                    val name = item.optString("name", "")
                    val id = item.optString("service_id", item.optString("id", ""))
                    val available = item.optInt("available", 0)
                    val delayVal = item.optInt("delay", 15)

                    val matchesSns = platform.contains(targetSns) || name.lowercase(Locale.ROOT).contains(targetSns)
                    if (matchesSns && available > 0 && available >= maxAvailable) {
                        maxAvailable = available
                        chosenId = id
                        chosenName = name
                        if (delayVal > 0) recommendedDelaySec = delayVal
                    }
                }

                if (chosenId.isNotEmpty()) {
                    if (binding.etServiceId.text.toString().isBlank()) {
                        binding.etServiceId.setText(chosenId)
                    }
                    binding.tvNetworksInfo.text = "${targetSns.uppercase(Locale.ROOT)} prêt · Service #$chosenId ($maxAvailable dispo)"
                    appendLog("Service $targetSns : #$chosenId - $chosenName ($maxAvailable dispo)")
                } else {
                    binding.tvNetworksInfo.text = "Services chargés (${servicesArray.length()})"
                    appendLog("Aucun service $targetSns disponible.")
                }
            }.onFailure { err ->
                binding.tvNetworksInfo.text = "Erreur API : ${err.message}"
                appendLog("Erreur /services : ${err.message}")
            }
        }
    }

    private fun startAutomationLoop(sns: String, username: String, serviceId: String) {
        automationJob?.cancel()
        BotState.isRunning = true
        BotState.isPaused = false
        BotState.statusText = "Recherche tâches $sns..."
        appendLog("Démarrage boucle [$sns] pour @$username (service #$serviceId)")

        automationJob = lifecycleScope.launch {
            while (isActive && BotState.isRunning) {
                if (BotState.isPaused) {
                    BotState.secondsRemaining = 0
                    delay(1000L)
                    continue
                }

                BotState.statusText = "Recherche commande $sns..."
                val endpoint = "/getOrder?service_id=${ApiClient.encode(serviceId)}&account_identity=${ApiClient.encode(username)}"
                val orderResult = ApiClient.get(endpoint)

                var nextWaitSeconds = recommendedDelaySec

                orderResult.onSuccess { json ->
                    val orderObj = json.optJSONObject("order") ?: json
                    val orderId = orderObj.optString("order_id", orderObj.optString("id", ""))
                    val targetUrl = orderObj.optString("url", orderObj.optString("link", ""))
                    val reward = orderObj.optDouble("reward", orderObj.optDouble("price", 0.0))

                    if (orderId.isEmpty() || targetUrl.isEmpty()) {
                        appendLog("Réponse inattendue : $json")
                        nextWaitSeconds = 15
                    } else {
                        appendLog("Commande #$orderId -> $targetUrl")
                        BotState.statusText = "Exécution tâche #$orderId"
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
 }.onFailure { err ->
                    if (err is ApiErrorException) {
                        val wait = if (err.retryAfterSeconds > 0) err.retryAfterSeconds else 60
                        appendLog("API [${err.code}] -> pause${wait}s")
                        BotState.statusText = "Attente (${err.code})"
                        nextWaitSeconds = wait
                    } else {
                        appendLog("Erreur réseau : ${err.message}")
                        BotState.statusText = "Erreur réseau, nouvel essai"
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
            appendLog("Tâche #$orderId envoyée ($status) · Total: ${BotState.completedTasks}")
        }.onFailure { err ->
            appendLog("Échec vérification #$orderId :${err.message}")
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
        binding.tvLogs.append("[$time]$message\n")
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
te.isRunning) {
                if (BotState.isPaused) {
                    BotState.secondsRemaining = 0
                    delay(1000L)
                    continue
                }

                BotState.statusText = "Recherche commande $sns..."
                val endpoint = "/getOrder?service_id=${ApiClient.encode(serviceId)}&account_identity=${ApiClient.encode(username)}"
                val orderResult = ApiClient.get(endpoint)

                var nextWaitSeconds = recommendedDelaySec

                orderResult.onSuccess { json ->
                    val orderObj = json.optJSONObject("order") ?: json
                    val orderId = orderObj.optString("order_id", orderObj.optString("id", ""))
                    val targetUrl = orderObj.optString("url", orderObj.optString("link", ""))
                    val reward = orderObj.optDouble("reward", orderObj.optDouble("price", 0.0))

                    if (orderId.isEmpty() || targetUrl.isEmpty()) {
                        appendLog("Réponse inattendue : $json")
                        nextWaitSeconds = 15
                    } else {
                        appendLog("Commande #$orderId reçue -> $targetUrl")
                        BotState.statusText = "Exécution tâche #$orderId"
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
                        BotState.statusText = "Erreur réseau, nouvel essai"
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
            appendLog("Tâche #$orderId envoyée ($status) · Total: ${BotState.completedTasks}")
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
