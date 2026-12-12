package com.prsocial.app

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.Menu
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
        loadInstagramServices()
    }

    private fun restoreSavedInputs() {
        val prefs = getSharedPreferences("pr_social_prefs", Context.MODE_PRIVATE)
        binding.etIgUsername.setText(prefs.getString("ig_username", ""))
        binding.etServiceId.setText(prefs.getString("ig_service_id", ""))
    }

    private fun saveInputs(username: String, serviceId: String) {
        getSharedPreferences("pr_social_prefs", Context.MODE_PRIVATE)
            .edit()
            .putString("ig_username", username)
            .putString("ig_service_id", serviceId)
            .apply()
    }

    private fun normalizeInstagramUsername(raw: String): String {
        return raw.trim()
            .removePrefix("https://www.instagram.com/")
            .removePrefix("https://instagram.com/")
            .trim('/')
            .removePrefix("@")
            .lowercase(Locale.ROOT)
    }

    private fun setupListeners() {
        binding.btnLinkAccount.setOnClickListener {
            val username = normalizeInstagramUsername(binding.etIgUsername.text.toString())
            if (username.isEmpty()) {
                Toast.makeText(this, "Entre ton nom d'utilisateur Instagram", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            saveInputs(username, binding.etServiceId.text.toString().trim())
            linkInstagramAccount(username)
        }

        binding.tvLinkAccount.setOnClickListener {
            binding.btnLinkAccount.performClick()
        }

        binding.btnStartBot.setOnClickListener {
            val username = normalizeInstagramUsername(binding.etIgUsername.text.toString())
            val serviceId = binding.etServiceId.text.toString().trim()

            if (username.isEmpty()) {
                Toast.makeText(this, "Entre ton nom d'utilisateur Instagram", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            if (serviceId.isEmpty()) {
                Toast.makeText(this, "Aucun Service ID détecté : vérifie la connexion API", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }

            saveInputs(username, serviceId)
            checkOverlayPermissionAndStart()
            startInstagramAutomation(username, serviceId)
        }

        binding.btnStopBot.setOnClickListener {
            stopInstagramAutomation("Arrêté manuellement")
        }
    }

    private fun loadInstagramServices() {
        appendLog("Connexion à PR.SOCIAL API (/services)...")
        lifecycleScope.launch {
            val result = ApiClient.get("/services")
            result.onSuccess { json ->
                val servicesArray = json.optJSONArray("services") ?: JSONArray()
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

                    val isIg = platform.contains("instagram") || name.lowercase(Locale.ROOT).contains("instagram")
                    if (isIg && available > 0 && available >= maxAvailable) {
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
                    binding.tvNetworksInfo.text = "IG prêt · Service #$chosenId ($maxAvailable dispo)"
                    appendLog("Service IG trouvé : #$chosenId - $chosenName ($maxAvailable tâches)")
                } else {
                    binding.tvNetworksInfo.text = "Services chargés (${servicesArray.length()}), 0 IG dispo"
                    appendLog("Aucun service Instagram avec available > 0 actuellement.")
                }
            }.onFailure { err ->
                binding.tvNetworksInfo.text = "Erreur API : ${err.message}"
                appendLog("Erreur /services : ${err.message}")
            }
        }
    }

    private fun linkInstagramAccount(username: String) {
        appendLog("Liaison du compte @$username via /accounts/add...")
        lifecycleScope.launch {
            val body = JSONObject().apply {
                put("platform", "instagram")
                put("accounts", JSONArray().put(username))
            }
            val result = ApiClient.postJson("/accounts/add", body)
            result.onSuccess { json ->
                appendLog("Réponse /accounts/add : $json")
                Toast.makeText(this@MainActivity, "Compte @$username envoyé !", Toast.LENGTH_SHORT).show()
            }.onFailure { err ->
                appendLog("Erreur liaison @$username : ${err.message}")
            }
        }
    }

    private fun startInstagramAutomation(username: String, serviceId: String) {
        automationJob?.cancel()
        BotState.isRunning = true
        BotState.isPaused = false
        BotState.statusText = "Recherche tâches IG..."
        appendLog("Démarrage boucle IG pour @$username (service #$serviceId)")

        automationJob = lifecycleScope.launch {
            while (isActive && BotState.isRunning) {
                if (BotState.isPaused) {
                    BotState.secondsRemaining = 0
                    delay(1000L)
                    continue
                }

                BotState.statusText = "Recherche commande IG..."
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
                        openInstagramTarget(targetUrl)

                        // Attente du délai d'action recommandé avant validation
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

    private fun openInstagramTarget(url: String) {
        try {
            val igIntent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                setPackage("com.instagram.android")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            startActivity(igIntent)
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

    private fun stopInstagramAutomation(reason: String) {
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
            binding.scrollLogs.fullScroll(android.view.View.FOCUS_DOWN)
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
        stopInstagramAutomation("Application fermée")
        super.onDestroy()
    }
}
