<?xml version="1.0" encoding="utf-8"?>
<LinearLayout xmlns:android="http://schemas.android.com/apk/res/android"
    android:layout_width="match_parent"
    android:layout_height="match_parent"
    android:background="#0F1115"
    android:orientation="vertical">

    <!-- Barre supérieure de contrôle -->
    <LinearLayout
        android:id="@+id/topControlBar"
        android:layout_width="match_parent"
        android:layout_height="wrap_content"
        android:background="#161920"
        android:orientation="vertical"
        android:padding="10dp">

        <LinearLayout
            android:layout_width="match_parent"
            android:layout_height="wrap_content"
            android:gravity="center_vertical"
            android:orientation="horizontal">

            <EditText
                android:id="@+id/etSiteUrl"
                android:layout_width="0dp"
                android:layout_height="42dp"
                android:layout_marginEnd="6dp"
                android:layout_weight="1"
                android:background="#0F1115"
                android:hint="https://pr.social"
                android:inputType="textUri"
                android:paddingHorizontal="10dp"
                android:text="https://pr.social"
                android:textColor="#FFFFFF"
                android:textColorHint="#6B7280"
                android:textSize="13sp" />

            <Button
                android:id="@+id/btnLoadSite"
                android:layout_width="wrap_content"
                android:layout_height="42dp"
                android:backgroundTint="#2563EB"
                android:text="Charger"
                android:textColor="#FFFFFF"
                android:textSize="12sp" />
        </LinearLayout>

        <EditText
            android:id="@+id/etProfileLink"
            android:layout_width="match_parent"
            android:layout_height="42dp"
            android:layout_marginTop="8dp"
            android:background="#0F1115"
            android:hint="Lien ou @nom du profil (ex: https://instagram.com/mon_compte)"
            android:inputType="textNoSuggestions"
            android:paddingHorizontal="10dp"
            android:textColor="#FFFFFF"
            android:textColorHint="#6B7280"
            android:textSize="13sp" />

        <LinearLayout
            android:layout_width="match_parent"
            android:layout_height="wrap_content"
            android:layout_marginTop="8dp"
            android:orientation="horizontal">

            <Button
                android:id="@+id/btnStartAuto"
                android:layout_width="0dp"
                android:layout_height="44dp"
                android:layout_marginEnd="6dp"
                android:layout_weight="1"
                android:backgroundTint="#16A34A"
                android:text="AUTO ON"
                android:textColor="#FFFFFF"
                android:textStyle="bold" />

            <Button
                android:id="@+id/btnStopAuto"
                android:layout_width="0dp"
                android:layout_height="44dp"
                android:layout_marginStart="6dp"
                android:layout_weight="1"
                android:backgroundTint="#DC2626"
                android:text="AUTO OFF"
                android:textColor="#FFFFFF"
                android:textStyle="bold" />
        </LinearLayout>

        <TextView
            android:id="@+id/tvAutoStatus"
            android:layout_width="match_parent"
            android:layout_height="wrap_content"
            android:layout_marginTop="6dp"
            android:text="Auto prêt · Connecte-toi sur le site puis appuie sur AUTO ON"
            android:textColor="#9CA3AF"
            android:textSize="12sp" />
    </LinearLayout>

    <!-- WebView principale PR.SOCIAL -->
    <WebView
        android:id="@+id/webViewSite"
        android:layout_width="match_parent"
        android:layout_height="0dp"
        android:layout_weight="1" />

    <!-- Barre de navigation inférieure -->
    <com.google.android.material.bottomnavigation.BottomNavigationView
        android:id="@+id/bottomNav"
        android:layout_width="match_parent"
        android:layout_height="wrap_content"
        android:background="#14171D"
        app:itemIconTint="#9CA3AF"
        app:itemTextColor="#9CA3AF"
        app:labelVisibilityMode="labeled"
        xmlns:app="http://schemas.android.com/apk/res-auto" />

</LinearLayout>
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
