package com.prsocial.app

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Intent
import android.graphics.Path
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

class PrSocialAccessibilityService : AccessibilityService() {

    companion object {
        const val PREFS_NAME = "prsocial_bot_prefs"
        const val ACTION_LOG = "com.prsocial.app.ACTION_BOT_LOG"
        const val EXTRA_LOG_MSG = "extra_log_msg"
        const val CHROME_PACKAGE = "com.android.chrome"

        @Volatile
        var isRunning: Boolean = false

        @Volatile
        var isPaused: Boolean = false

        @Volatile
        var completedTasksCount: Int = 0

        @Volatile
        var instance: PrSocialAccessibilityService? = null
    }

    private enum class Step(val label: String) {
        SELECT_TASK("1/6 Choix tâche IG"),
        CLICK_START("2/6 Commencer"),
        CLICK_IG_LINK("3/6 Lien IG"),
        FOLLOW_AND_BACK("4/6 Suivre & Retour"),
        CLICK_VERIFY("5/6 Vérifier"),
        CLICK_NEXT_TASK("6/6 Tâche suivante")
    }

    private val handler = Handler(Looper.getMainLooper())
    private var activeSessionId: Long = -1L
    private var currentStep = Step.SELECT_TASK
    private var stepEnteredAt = 0L

    private var lastActionTime = 0L
    private var lastWaitingLogTime = 0L
    private var lastHeartbeatLogTime = 0L
    private var lastClickedKey = ""
    private var lastClickedAt = 0L

    private var followDoneOnProfile = false
    private var followClickedAt = 0L
    private var backSentForProfile = false

    private var verifyClickedAt = 0L
    private var verifyAttemptsOnTask = 0
    private var igLinkClickedOnTask = false
    private var lastBackAt = 0L

    private val forbiddenTexts = listOf(
        "le lien ne marche pas",
        "le lien ne fonctionne pas",
        "annuler la tâche",
        "annuler la tache",
        "link doesn't work",
        "link does not work"
    )

    private val unavailablePhrases = listOf(
        "plus de place",
        "aucune place",
        "tâche indisponible",
        "tache indisponible",
        "tâche terminée",
        "tache terminee",
        "tâches terminées",
        "taches terminees",
        "no spots",
        "unavailable",
        "places : 0",
        "places: 0"
    )

    private val blockedPlatforms = listOf(
        "github",
        "tiktok",
        "youtube",
        "telegram",
        "twitter",
        "x.com",
        "facebook",
        "vk",
        "twitch",
        "discord",
        "spotify"
    )

    private val likeTaskKeywords = listOf(
        "j'aime",
        "j’aime",
        "like",
        "aimer",
        "coeur",
        "cœur"
    )

    private val exactFollowLabels = setOf(
        "suivre",
        "follow",
        "s'abonner",
        "s’abonner"
    )

    private val confirmedFollowedLabels = setOf(
        "suivi(e)",
        "suivi",
        "suivie",
        "abonné",
        "abonnée",
        "déjà abonné",
        "following",
        "requested",
        "demandé"
    )

    private val loopRunnable = object : Runnable {
        override fun run() {
            syncSessionState()
            val now = System.currentTimeMillis()
            if (isRunning && !isPaused) {
                if (now - lastHeartbeatLogTime >= 8000L) {
                    lastHeartbeatLogTime = now
                    publishLog("Boucle active (${currentStep.label})...")
                }
                try {
                    runStepLogic(null)
                } catch (e: Exception) {
                    publishLog("Erreur boucle : ${e.message ?: "inconnue"}")
                }
            }
            handler.postDelayed(this, 500L)
        }
    }

    private fun goToStep(next: Step) {
        if (currentStep != next) {
            currentStep = next
            stepEnteredAt = System.currentTimeMillis()
        }
    }

    private fun resetTaskState() {
        followDoneOnProfile = false
        followClickedAt = 0L
        backSentForProfile = false
        verifyClickedAt = 0L
        verifyAttemptsOnTask = 0
        igLinkClickedOnTask = false
    }

    private fun isLikeTaskText(text: String): Boolean {
        val lower = text.lowercase()
        return likeTaskKeywords.any { lower.contains(it) }
    }

    private fun isTaskUnavailable(screenText: String): Boolean {
        val lower = screenText.lowercase()
        return unavailablePhrases.any { lower.contains(it) }
    }

    private fun isInstagramFollowTaskText(text: String): Boolean {
        val lower = text.lowercase()
        if (blockedPlatforms.any { lower.contains(it) }) return false
        if (isLikeTaskText(lower)) return false
        if (lower.contains("places : 0") || lower.contains("places: 0")) return false
        val mentionsIg = lower.contains("instagram") || lower.contains("ig") || lower.contains("insta")
        if (!mentionsIg) return false
        return lower.contains("abonnement") ||
            lower.contains("abonner") ||
            lower.contains("suivre") ||
            lower.contains("follow")
    }

    private fun syncSessionState() {
        val prefs = openBotPrefs(this)
        val prefRunning = prefs.getBoolean("bot_running", false)
        val prefPaused = prefs.getBoolean("bot_paused", false)
        val sessionId = prefs.getLong("bot_session_id", 0L)

        if (!prefRunning) {
            if (isRunning || isPaused || lastActionTime != 0L) {
                isRunning = false
                isPaused = false
                resetAllState()
                updateFloat("IG Bot · Arrêté", -1, -1, false)
            }
            return
        }

        if (sessionId != activeSessionId || !isRunning) {
            activeSessionId = sessionId
            isRunning = true
            resetAllState()
            publishLog("Session #$sessionId active : démarrage propre.")
            updateFloat(currentStep.label, -1, -1, false)
        }
        isPaused = prefPaused
    }

    private fun resetAllState() {
        currentStep = Step.SELECT_TASK
        stepEnteredAt = System.currentTimeMillis()
        lastActionTime = 0L
        lastWaitingLogTime = 0L
        lastHeartbeatLogTime = 0L
        lastClickedKey = ""
        lastClickedAt = 0L
        lastBackAt = 0L
        resetTaskState()
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        activeSessionId = -1L
        syncSessionState()
        publishLog("Service prêt.")
        handler.removeCallbacks(loopRunnable)
        handler.postDelayed(loopRunnable, 500L)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        instance = this
        syncSessionState()
    }

    private fun findBestRootWindow(): AccessibilityNodeInfo? {
        val active = rootInActiveWindow
        if (active != null && active.childCount > 0) {
            return active
        }
        val windowList = try {
            windows
        } catch (_: Exception) {
            null
        }
        if (windowList != null) {
            for (win in windowList) {
                val root = win.root
                if (root != null && root.childCount > 0) {
                    val pkg = (root.packageName?.toString() ?: "").lowercase()
                    if (pkg != packageName.lowercase()) {
                        return root
                    }
                }
            }
            for (win in windowList) {
                val root = win.root
                if (root != null && root.childCount > 0) {
                    return root
                }
            }
        }
        return active
    }

    private fun bringChromeToFrontImmediately(): Boolean {
        return try {
            val launchIntent = packageManager.getLaunchIntentForPackage(CHROME_PACKAGE)
            if (launchIntent != null) {
                launchIntent.addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_SINGLE_TOP or
                        Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
                )
                startActivity(launchIntent)
                true
            } else {
                performGlobalAction(GLOBAL_ACTION_BACK)
                false
            }
        } catch (_: Exception) {
            performGlobalAction(GLOBAL_ACTION_BACK)
            false
        }
    }

    private fun getStepDelayMs(speedMode: String, minDelaySec: Int, maxDelaySec: Int): Long {
        val baseMs = ((minDelaySec + maxDelaySec) / 2.0) * 1000.0
        val factor = when (speedMode) {
            "Prudent" -> 1.15
            "Normal" -> 0.80
            "Rapide" -> 0.50
            "Turbo" -> 0.30
            "Ultra Pro" -> 0.15
            else -> 0.80
        }
        return (baseMs * factor).toLong().coerceAtLeast(350L)
    }
    
    private fun runStepLogic(event: AccessibilityEvent?) {
        if (!isRunning || isPaused) return

        val prefs = openBotPrefs(this)
        val dailyLimit = prefs.getInt("daily_limit", 0)
        val minDelaySec = prefs.getInt("min_delay_sec", 2).coerceAtLeast(1)
        val maxDelaySec = prefs.getInt("max_delay_sec", 4).coerceAtLeast(minDelaySec)
        val longPauseEvery = prefs.getInt("long_pause_every", 40)
        val speedMode = prefs.getString("speed_mode", "Normal") ?: "Normal"

        if (dailyLimit > 0 && completedTasksCount >= dailyLimit) {
            isRunning = false
            prefs.edit().putBoolean("bot_running", false).commit()
            publishLog("Limite journalière atteinte ($dailyLimit).")
            updateFloat("Limite atteinte", -1, -1, false)
            return
        }

        if (longPauseEvery > 0 && completedTasksCount > 0 && completedTasksCount % longPauseEvery == 0) {
            completedTasksCount++
            isPaused = true
            prefs.edit().putBoolean("bot_paused", true).commit()
            clearStoredBotData(this, "pause longue après $longPauseEvery tâches")
            publishLog("Données effacées · Pause longue (45s)...")
            updateFloat("Pause longue 45s", -1, -1, false)
            handler.postDelayed({
                if (openBotPrefs(this).getBoolean("bot_running", false)) {
                    isRunning = true
                    isPaused = false
                    openBotPrefs(this).edit().putBoolean("bot_paused", false).commit()
                    resetAllState()
                    publishLog("Reprise de la boucle.")
                    updateFloat(currentStep.label, -1, -1, false)
                }
            }, 45_000L)
            return
        }

        val delayMs = getStepDelayMs(speedMode, minDelaySec, maxDelaySec)
        val now = System.currentTimeMillis()
        if (lastActionTime > 0L && (now - lastActionTime) < delayMs) return

        val root = findBestRootWindow() ?: return
        val pkg = (event?.packageName?.toString() ?: root.packageName?.toString() ?: "").lowercase()
        val isOnInstagram = pkg.contains("instagram")
        val allTexts = collectAllTexts(root)
        val screenText = allTexts.joinToString(" ").lowercase()

        if (isOnInstagram && currentStep != Step.FOLLOW_AND_BACK) {
            goToStep(Step.FOLLOW_AND_BACK)
        }

        // Si la tâche n'a plus de place, passer directement à Tâche suivante ou retour 1/6
        if (!isOnInstagram && isTaskUnavailable(screenText)) {
            val nextNode = findNodeByKeywords(root, listOf("tâche suivante", "tache suivante", "next task"))
            if (nextNode != null && !isForbidden(getNodeText(nextNode))) {
                val key = "unavail_next"
                if (canClick(key, now)) {
                    lastActionTime = now
                    markClick(key, now)
                    resetTaskState()
                    clickNode(nextNode, "Sans place -> Suivante")
                    publishLog("Tâche sans place -> clic 'Tâche suivante'.")
                    goToStep(Step.SELECT_TASK)
                }
                return
            }
            resetTaskState()
            goToStep(Step.SELECT_TASK)
        }

        // Si on a déjà cliqué sur Vérifier et qu'on attend la fin de vérification
        if (!isOnInstagram && verifyClickedAt > 0L) {
            val hasNextBtn = hasNode(root, listOf("tâche suivante", "tache suivante", "next task"))
            if (hasNextBtn) {
                verifyClickedAt = 0L
                goToStep(Step.CLICK_NEXT_TASK)
            } else if ((now - verifyClickedAt) < 3500L) {
                updateFloat("Vérification en cours...", -1, -1, false)
                return
            } else {
                // Délai écoulé : on autorise une nouvelle vérification si le bouton est encore là, ou on passe à la suite
                verifyClickedAt = 0L
            }
        }

        when (currentStep) {
            Step.SELECT_TASK -> {
                if (isOnInstagram) {
                    goToStep(Step.FOLLOW_AND_BACK)
                    return
                }
                if (hasNode(root, listOf("tâche suivante", "tache suivante", "next task"))) {
                    goToStep(Step.CLICK_NEXT_TASK)
                    return
                }
                if (hasNode(root, listOf("commencer", "start"))) {
                    goToStep(Step.CLICK_START)
                    return
                }
                if (!igLinkClickedOnTask && findInstagramLinkOnlyNode(root) != null) {
                    goToStep(Step.CLICK_IG_LINK)
                    return
                }
                if (hasNode(root, listOf("vérifier mon abonnement", "verifier mon abonnement", "vérifier", "verifier", "verify"))) {
                    goToStep(Step.CLICK_VERIFY)
                    return
                }

                val taskNode = findInstagramFollowTaskNode(root)
                if (taskNode != null && !isForbidden(getNodeText(taskNode))) {
                    val label = getNodeText(taskNode)
                    val key = "1_task_${label.lowercase()}"
                    if (canClick(key, now)) {
                        lastActionTime = now
                        markClick(key, now)
                        resetTaskState()
                        clickNode(taskNode, "1/6 Suivi IG")
                        publishLog("Étape 1/6 : sélection abonnement IG '$label'.")
                        goToStep(Step.CLICK_START)
                    }
                } else {
                    updateFloat("1/6 Recherche IG...", -1, -1, false)
                    logWaiting(now, "Étape 1/6 : recherche d'une tâche Abonnement Instagram...")
                    if ((now - stepEnteredAt) > 8000L && (now - lastBackAt) > 8000L) {
                        lastBackAt = now
                        lastActionTime = now
                        stepEnteredAt = now
                        publishLog("Étape 1/6 : rien trouvé -> retour arrière.")
                        performGlobalAction(GLOBAL_ACTION_BACK)
                    }
                }
            }

            Step.CLICK_START -> {
                if (isOnInstagram) {
                    goToStep(Step.FOLLOW_AND_BACK)
                    return
                }
                if (isLikeTaskText(screenText)) {
                    publishLog("Étape 2/6 : tâche J'aime ignorée -> retour 1/6.")
                    resetTaskState()
                    goToStep(Step.SELECT_TASK)
                    return
                }
                val startNode = findNodeByKeywords(root, listOf("commencer", "start"))
                if (startNode != null && !isForbidden(getNodeText(startNode))) {
                    val rawLabel = getNodeText(startNode).lowercase()
                    val isCountingDown = rawLabel.contains("dans ") || Regex("""\bdans\s*\d+\s*s?\b""").containsMatchIn(rawLabel)
                    if (isCountingDown) {
                        updateFloat("2/6 Patientez...", -1, -1, false)
                        return
                    }
                    val key = "2_start"
                    if (canClick(key, now)) {
                        lastActionTime = now
                        markClick(key, now)
                        igLinkClickedOnTask = false
                        clickNode(startNode, "2/6 Commencer")
                        publishLog("Étape 2/6 : clic sur 'Commencer'.")
                        goToStep(Step.CLICK_IG_LINK)
                    }
                } else if (!igLinkClickedOnTask && findInstagramLinkOnlyNode(root) != null) {
                    goToStep(Step.CLICK_IG_LINK)
                } else if (hasNode(root, listOf("vérifier mon abonnement", "verifier mon abonnement", "vérifier", "verifier", "verify"))) {
                    goToStep(Step.CLICK_VERIFY)
                } else if (now - stepEnteredAt > 6000L) {
                    goToStep(Step.SELECT_TASK)
                } else {
                    logWaiting(now, "Étape 2/6 : attente de 'Commencer'...")
                }
            }

            Step.CLICK_IG_LINK -> {
                if (isOnInstagram) {
                    goToStep(Step.FOLLOW_AND_BACK)
                    return
                }
                val linkNode = findInstagramLinkOnlyNode(root)
                if (linkNode != null && !igLinkClickedOnTask) {
                    val key = "3_ig_link"
                    if (canClick(key, now)) {
                        lastActionTime = now
                        markClick(key, now)
                        igLinkClickedOnTask = true
                        followDoneOnProfile = false
                        followClickedAt = 0L
                        backSentForProfile = false
                        clickLinkLeftZone(linkNode, "3/6 Lien IG")
                        publishLog("Étape 3/6 : clic sur le lien Instagram.")
                        goToStep(Step.FOLLOW_AND_BACK)
                    }
                } else if (hasNode(root, listOf("vérifier mon abonnement", "verifier mon abonnement", "vérifier", "verifier", "verify"))) {
                    goToStep(Step.CLICK_VERIFY)
                } else if (now - stepEnteredAt > 5000L) {
                    goToStep(Step.SELECT_TASK)
                } else {
                    logWaiting(now, "Étape 3/6 : attente du lien Instagram...")
                }
            }

            Step.FOLLOW_AND_BACK -> {
                if (!isOnInstagram) {
                    if (hasNode(root, listOf("vérifier mon abonnement", "verifier mon abonnement", "vérifier", "verifier", "verify"))) {
                        goToStep(Step.CLICK_VERIFY)
                    } else if (now - stepEnteredAt > 6000L) {
                        goToStep(Step.SELECT_TASK)
                    } else {
                        logWaiting(now, "Étape 4/6 : attente d'Instagram ou retour PR.SOCIAL...")
                    }
                    return
                }

                if (!followDoneOnProfile) {
                    val followBtn = findExactFollowButton(root)
                    if (followBtn != null) {
                        val label = getNodeText(followBtn)
                        val key = "4_follow_${label.lowercase()}"
                        if (canClick(key, now)) {
                            lastActionTime = now
                            markClick(key, now)
                            followDoneOnProfile = true
                            followClickedAt = now
                            clickNode(followBtn, "4/6 $label")
                            publishLog("Étape 4/6 : clic sur '$label' dans Instagram.")
                        }
                        return
                    }
                    if (hasConfirmedFollowedState(allTexts)) {
                        followDoneOnProfile = true
                        followClickedAt = now
                        publishLog("Étape 4/6 : déjà suivi -> retour Chrome.")
                    } else {
                        if (followClickedAt == 0L) followClickedAt = now
                        if ((now - followClickedAt) >= 4500L) {
                            backSentForProfile = true
                            lastActionTime = now
                            updateFloat("4/6 Retour Chrome", -1, -1, false)
                            publishLog("Étape 4/6 : 'Suivre' absent -> retour Chrome.")
                            bringChromeToFrontImmediately()
                            goToStep(Step.CLICK_VERIFY)
                        } else {
                            logWaiting(now, "Étape 4/6 : recherche de 'Suivre'...")
                        }
                        return
                    }
                }

                if (!backSentForProfile) {
                    val confirmed = hasConfirmedFollowedState(allTexts)
                    val elapsed = (now - followClickedAt) >= 900L
                    if (confirmed || elapsed) {
                        backSentForProfile = true
                        lastActionTime = now
                        updateFloat("4/6 Retour Chrome", -1, -1, false)
                        publishLog("Étape 4/6 : retour vers Chrome.")
                        bringChromeToFrontImmediately()
                        goToStep(Step.CLICK_VERIFY)
                    }
                }
            }

            Step.CLICK_VERIFY -> {
                if (isOnInstagram) {
                    bringChromeToFrontImmediately()
                    return
                }
                if (hasNode(root, listOf("tâche suivante", "tache suivante", "next task"))) {
                    verifyClickedAt = 0L
                    goToStep(Step.CLICK_NEXT_TASK)
                    return
                }
                val verifyNode = findNodeByKeywords(
                    root,
                    listOf("vérifier mon abonnement", "verifier mon abonnement", "vérifier", "verifier", "verify")
                )
                if (verifyNode != null && !isForbidden(getNodeText(verifyNode))) {
                    if (verifyAttemptsOnTask >= 2) {
                        publishLog("Étape 5/6 : vérifications effectuées -> 6/6.")
                        goToStep(Step.CLICK_NEXT_TASK)
                        return
                    }
                    val key = "5_verify_$verifyAttemptsOnTask"
                    if (canClick(key, now)) {
                        lastActionTime = now
                        verifyClickedAt = now
                        verifyAttemptsOnTask++
                        markClick(key, now)
                        completedTasksCount++
                        openBotPrefs(this).edit().putInt("completed_tasks_count", completedTasksCount).commit()
                        clickNode(verifyNode, "5/6 Vérifier (#$completedTasksCount)")
                        publishLog("Étape 5/6 : clic 'Vérifier' (#$completedTasksCount), attente validation...")
                    }
                } else if (now - stepEnteredAt > 6000L) {
                    goToStep(Step.SELECT_TASK)
                } else {
                    logWaiting(now, "Étape 5/6 : attente de 'Vérifier'...")
                }
            }

            Step.CLICK_NEXT_TASK -> {
                if (isOnInstagram) {
                    bringChromeToFrontImmediately()
                    return
                }
                val nextNode = findNodeByKeywords(root, listOf("tâche suivante", "tache suivante", "next task"))
                if (nextNode != null && !isForbidden(getNodeText(nextNode))) {
                    val key = "6_next"
                    if (canClick(key, now)) {
                        lastActionTime = now
                        markClick(key, now)
                        resetTaskState()
                        clickNode(nextNode, "6/6 Tâche suivante")
                        publishLog("Étape 6/6 : clic 'Tâche suivante' -> 1/6.")
                        goToStep(Step.SELECT_TASK)
                    }
                } else if (findInstagramFollowTaskNode(root) != null || (now - stepEnteredAt) > 5000L) {
                    resetTaskState()
                    goToStep(Step.SELECT_TASK)
                } else {
                    logWaiting(now, "Étape 6/6 : attente de 'Tâche suivante'...")
                }
            }
        }
    }
    
    private fun hasNode(root: AccessibilityNodeInfo, keywords: List<String>): Boolean {
        return findNodeByKeywords(root, keywords) != null
    }

    private fun findExactFollowButton(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        while (queue.isNotEmpty()) {
            val node = queue.removeFirst()
            val raw = getNodeText(node).trim().lowercase()
            if (raw in exactFollowLabels && !isForbidden(raw)) {
                val rect = Rect()
                node.getBoundsInScreen(rect)
                if (!rect.isEmpty && hasClickableInHierarchy(node)) {
                    return node
                }
            }
            for (i in 0 until node.childCount) {
                node.getChild(i)?.let { queue.add(it) }
            }
        }
        return null
    }

    private fun hasConfirmedFollowedState(texts: List<String>): Boolean {
        return texts.any { raw ->
            raw.trim().lowercase() in confirmedFollowedLabels
        }
    }

    private fun hasClickableInHierarchy(node: AccessibilityNodeInfo): Boolean {
        var current: AccessibilityNodeInfo? = node
        while (current != null) {
            if (current.isClickable) return true
            current = current.parent
        }
        return false
    }

    private fun logWaiting(now: Long, message: String) {
        if (now - lastWaitingLogTime > 7000L) {
            lastWaitingLogTime = now
            publishLog(message)
        }
    }

    private fun canClick(key: String, now: Long): Boolean {
        return key != lastClickedKey || (now - lastClickedAt) > 1200L
    }

    private fun markClick(key: String, now: Long) {
        lastClickedKey = key
        lastClickedAt = now
    }

    private fun findInstagramFollowTaskNode(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        while (queue.isNotEmpty()) {
            val node = queue.removeFirst()
            val text = getNodeText(node)
            if (isInstagramFollowTaskText(text)) {
                val rect = Rect()
                node.getBoundsInScreen(rect)
                if (!rect.isEmpty) {
                    return node
                }
            }
            for (i in 0 until node.childCount) {
                node.getChild(i)?.let { queue.add(it) }
            }
        }
        return null
    }

    private fun findInstagramLinkOnlyNode(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        while (queue.isNotEmpty()) {
            val node = queue.removeFirst()
            val text = getNodeText(node).lowercase()
            if (text.isNotEmpty() && !isForbidden(text) && !text.contains("↗")) {
                if (text.contains("instagram.com") || text.contains("www.instagram") || text.contains("http")) {
                    val rect = Rect()
                    node.getBoundsInScreen(rect)
                    if (!rect.isEmpty) {
                        return node
                    }
                }
            }
            for (i in 0 until node.childCount) {
                node.getChild(i)?.let { queue.add(it) }
            }
        }
        return null
    }

    private fun clickLinkLeftZone(node: AccessibilityNodeInfo, label: String) {
        val rect = Rect()
        node.getBoundsInScreen(rect)
        val x = (rect.left + (rect.width() * 0.35f)).toInt().coerceAtLeast(rect.left + 12)
        val y = rect.centerY()
        updateFloat(label, x, y, true)
        if (x > 0 && y > 0) {
            tapAt(x.toFloat(), y.toFloat())
        }
        performClickOnHierarchy(node)
    }

    private fun clickNode(node: AccessibilityNodeInfo, label: String) {
        val rect = Rect()
        node.getBoundsInScreen(rect)
        val x = rect.centerX()
        val y = rect.centerY()
        updateFloat(label, x, y, true)
        performClickOnHierarchy(node)
        if (x > 0 && y > 0) {
            tapAt(x.toFloat(), y.toFloat())
        }
    }

    private fun performClickOnHierarchy(node: AccessibilityNodeInfo) {
        var current: AccessibilityNodeInfo? = node
        while (current != null) {
            if (current.isClickable) {
                current.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                return
            }
            current = current.parent
        }
        node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
    }

    private fun tapAt(x: Float, y: Float) {
        val path = Path().apply { moveTo(x, y) }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0L, 45L))
            .build()
        dispatchGesture(gesture, null, null)
    }

    private fun updateFloat(text: String, x: Int, y: Int, showCursor: Boolean) {
        val intent = Intent(FloatingOverlayService.ACTION_UPDATE_FLOAT).apply {
            setPackage(packageName)
            putExtra(FloatingOverlayService.EXTRA_FLOAT_TEXT, text)
            putExtra(FloatingOverlayService.EXTRA_CURSOR_X, x)
            putExtra(FloatingOverlayService.EXTRA_CURSOR_Y, y)
            putExtra(FloatingOverlayService.EXTRA_SHOW_CURSOR, showCursor)
        }
        sendBroadcast(intent)
    }

    private fun isForbidden(text: String): Boolean {
        val lower = text.trim().lowercase()
        return forbiddenTexts.any { lower.contains(it) }
    }

    private fun getNodeText(node: AccessibilityNodeInfo): String {
        return (node.text?.toString() ?: node.contentDescription?.toString() ?: "").trim()
    }

    private fun findNodeByKeywords(
        root: AccessibilityNodeInfo,
        keywords: List<String>
    ): AccessibilityNodeInfo? {
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        while (queue.isNotEmpty()) {
            val node = queue.removeFirst()
            val label = getNodeText(node).lowercase()
            if (label.isNotEmpty() && !isForbidden(label)) {
                if (keywords.any { kw -> label == kw || label.contains(kw) }) {
                    val rect = Rect()
                    node.getBoundsInScreen(rect)
                    if (!rect.isEmpty) {
                        return node
                    }
                }
            }
            for (i in 0 until node.childCount) {
                node.getChild(i)?.let { queue.add(it) }
            }
        }
        return null
    }

    private fun collectAllTexts(root: AccessibilityNodeInfo): List<String> {
        val result = mutableListOf<String>()
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        while (queue.isNotEmpty()) {
            val node = queue.removeFirst()
            val t = getNodeText(node)
            if (t.isNotEmpty()) {
                result.add(t)
            }
            for (i in 0 until node.childCount) {
                node.getChild(i)?.let { queue.add(it) }
            }
        }
        return result
    }

    private fun publishLog(message: String) {
        BotLogStore.add(message)
        val intent = Intent(ACTION_LOG).apply {
            setPackage(packageName)
            putExtra(EXTRA_LOG_MSG, message)
        }
        sendBroadcast(intent)
    }

    override fun onInterrupt() {
        publishLog("Service interrompu.")
    }

    override fun onDestroy() {
        if (instance === this) {
            instance = null
        }
        handler.removeCallbacks(loopRunnable)
        super.onDestroy()
    }
}
