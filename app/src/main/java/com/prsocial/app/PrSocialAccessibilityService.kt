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
        private const val ULTRA_PRO_PRE_VERIFY_WAIT_MS = 2000L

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
        SELECT_TASK("1/6 Tâche"),
        CLICK_START("2/6 Commencer"),
        CLICK_IG_LINK("3/6 Lien Insta"),
        FOLLOW_AND_BACK("4/6 Follow & Retour"),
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

    private var isCurrentTaskLike = false
    private var igLinkClicked = false
    private var igActionDone = false
    private var igActionAt = 0L
    private var returnedToChrome = false

    private var verifyReadyAt = 0L
    private var verifySent = false
    private var verifySentAt = 0L

    private val forbiddenTexts = listOf(
        "le lien ne marche pas",
        "le lien ne fonctionne pas",
        "lien ne marche pas",
        "lien ne fonctionne pas",
        "ne fonctionne pas",
        "ne marche pas",
        "annuler",
        "cancel",
        "link doesn't work",
        "link does not work",
        "doesn't work",
        "does not work"
    )

    private val blockedPlatforms = listOf(
        "github", "tiktok", "youtube", "telegram", "twitter",
        "x.com", "facebook", "vk", "twitch", "discord", "spotify"
    )

    private val likeKeywords = listOf(
        "j'aime", "j’aime", "like", "aimer", "heart", "cœur", "coeur"
    )

    private val followLabels = setOf(
        "suivre", "follow", "s'abonner", "s’abonner"
    )

    private val followedLabels = setOf(
        "suivi(e)", "suivi", "suivie", "abonné", "abonnée",
        "déjà abonné", "following", "requested", "demandé"
    )

    fun currentStepLabel(): String = currentStep.label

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
                    runOrderedSteps(null)
                } catch (e: Exception) {
                    publishLog("Erreur boucle : ${e.message ?: "inconnue"}")
                }
            }
            handler.postDelayed(this, 500L)
        }
    }

    private fun setStep(next: Step) {
        val now = System.currentTimeMillis()
        if (currentStep != next) {
            currentStep = next
            stepEnteredAt = now
            if (next != Step.CLICK_VERIFY) {
                verifyReadyAt = 0L
            }
            updateFloat(next.label, -1, -1, false)
        }
    }

    private fun resetTaskState() {
        isCurrentTaskLike = false
        igLinkClicked = false
        igActionDone = false
        igActionAt = 0L
        returnedToChrome = false
        verifyReadyAt = 0L
        verifySent = false
        verifySentAt = 0L
        lastClickedKey = ""
        lastClickedAt = 0L
    }

    private fun syncSessionState() {
        val prefs = openBotPrefs(this)
        completedTasksCount = prefs.getInt("completed_tasks_count", completedTasksCount)

        val prefRunning = prefs.getBoolean("bot_running", false)
        val prefPaused = prefs.getBoolean("bot_paused", false)
        val sessionId = prefs.getLong("bot_session_id", 0L)

        if (!prefRunning) {
            if (isRunning || isPaused || lastActionTime != 0L) {
                isRunning = false
                isPaused = false
                currentStep = Step.SELECT_TASK
                stepEnteredAt = System.currentTimeMillis()
                resetTaskState()
                updateFloat("IG Bot · Arrêté", -1, -1, false)
            }
            return
        }

        if (sessionId != activeSessionId || !isRunning) {
            activeSessionId = sessionId
            isRunning = true
            isPaused = prefPaused
            currentStep = Step.SELECT_TASK
            stepEnteredAt = System.currentTimeMillis()
            lastActionTime = 0L
            lastWaitingLogTime = 0L
            lastHeartbeatLogTime = 0L
            resetTaskState()
            publishLog("Session #$sessionId démarrée (1/6 Tâche).")
            updateFloat(if (isPaused) "IG Bot · En pause" else currentStep.label, -1, -1, false)
            return
        }

        if (prefPaused != isPaused) {
            isPaused = prefPaused
            if (isPaused) {
                updateFloat("IG Bot · En pause", -1, -1, false)
                publishLog("Bot mis en pause.")
            } else if (isRunning) {
                stepEnteredAt = System.currentTimeMillis()
                updateFloat(currentStep.label, -1, -1, false)
                publishLog("Bot repris (${currentStep.label}).")
            }
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        activeSessionId = -1L
        isRunning = false
        isPaused = false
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

    private fun isForbidden(text: String): Boolean {
        val lower = text.trim().lowercase()
        if (lower.isEmpty()) return false
        return forbiddenTexts.any { lower.contains(it) }
    }

    private fun isStrictVerifyNode(node: AccessibilityNodeInfo): Boolean {
        val t = getNodeText(node).trim().lowercase()
        if (t.isEmpty() || isForbidden(t)) return false
        if (t.contains("lien")) return false
        return t == "vérifier" ||
            t == "verifier" ||
            t == "verify" ||
            t.startsWith("vérifier ") ||
            t.startsWith("verifier ") ||
            t.startsWith("verify ")
    }

    private fun isAllowedForStep(step: Step, node: AccessibilityNodeInfo): Boolean {
        val text = getNodeText(node).trim()
        if (text.isEmpty() || isForbidden(text)) return false
        val lower = text.lowercase()
        return when (step) {
            Step.SELECT_TASK -> isValidInstagramTask(lower)
            Step.CLICK_START -> {
                if (lower.contains("dans ") || Regex("""\bdans\s*\d+\s*s?\b""").containsMatchIn(lower)) false
                else lower == "commencer" || lower == "start" || lower.contains("commencer") || lower.contains("start")
            }
            Step.CLICK_IG_LINK -> {
                !isStrictVerifyNode(node) &&
                    !lower.contains("vérifier") &&
                    !lower.contains("verifier") &&
                    !lower.contains("tâche suivante") &&
                    !lower.contains("tache suivante") &&
                    !lower.contains("next task") &&
                    lower != "commencer" &&
                    lower != "start" &&
                    isInstagramLinkText(lower)
            }
            Step.FOLLOW_AND_BACK -> {
                val isFollow = lower in followLabels
                val isLike = (lower == "like" || lower == "j'aime" || lower == "j’aime" || lower == "aimer" || lower == "heart") &&
                    !lower.contains("unlike") && !lower.contains("je n'aime")
                isFollow || isLike
            }
            Step.CLICK_VERIFY -> isStrictVerifyNode(node)
            Step.CLICK_NEXT_TASK -> lower.contains("tâche suivante") || lower.contains("tache suivante") || lower.contains("next task")
        }
    }

    private fun isValidInstagramTask(lower: String): Boolean {
        if (isForbidden(lower)) return false
        if (blockedPlatforms.any { lower.contains(it) }) return false
        if (lower.contains("places : 0") || lower.contains("places: 0")) return false
        return lower.contains("instagram") || lower.contains("insta") || lower.contains("ig")
    }

    private fun isInstagramLinkText(lower: String): Boolean {
        return lower.contains("instagram") ||
            lower.contains("insta") ||
            lower.startsWith("http") ||
            lower.startsWith("@") ||
            lower.contains("ouvrir") ||
            lower.contains("profil") ||
            lower.contains("publication") ||
            lower.contains("photo") ||
            lower.contains("vidéo") ||
            lower.contains("video")
    }
        private fun runOrderedSteps(event: AccessibilityEvent?) {
        if (!isRunning || isPaused) {
            if (isRunning && isPaused) {
                updateFloat("IG Bot · En pause", -1, -1, false)
            }
            return
        }

        val prefs = openBotPrefs(this)
        completedTasksCount = prefs.getInt("completed_tasks_count", completedTasksCount)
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
            prefs.edit().putBoolean("bot_paused", true).commit()
            isPaused = true
            publishLog("Pause longue (45s) après $longPauseEvery tâches · Données conservées.")
            updateFloat("Pause longue 45s", -1, -1, false)
            handler.postDelayed({
                val currentPrefs = openBotPrefs(this)
                if (currentPrefs.getBoolean("bot_running", false)) {
                    isRunning = true
                    isPaused = false
                    currentPrefs.edit().putBoolean("bot_paused", false).commit()
                    publishLog("Reprise de la boucle (${currentStep.label}).")
                    updateFloat(currentStep.label, -1, -1, false)
                }
            }, 45_000L)
            return
        }

        val root = findBestRootWindow() ?: return
        val pkg = (root.packageName?.toString() ?: event?.packageName?.toString() ?: "").lowercase()
        val isOnInstagram = pkg.contains("instagram")
        val isOnChrome = pkg.contains("chrome")

        if (!isOnChrome && !isOnInstagram) {
            updateFloat("Attente Chrome / IG...", -1, -1, false)
            logWaiting(System.currentTimeMillis(), "En veille : hors Chrome et Instagram ($pkg).")
            return
        }

        // Si l'utilisateur/système est arrivé sur Instagram après avoir cliqué le lien, on passe en 4/6
        if (isOnInstagram && igLinkClicked && currentStep != Step.FOLLOW_AND_BACK) {
            setStep(Step.FOLLOW_AND_BACK)
        }

        val now = System.currentTimeMillis()
        val allTexts = collectAllTexts(root)
        val screenText = allTexts.joinToString(" ").lowercase()

        if (
            speedMode == "Ultra Pro" &&
            currentStep == Step.CLICK_VERIFY &&
            isOnChrome &&
            !verifySent
        ) {
            if (verifyReadyAt == 0L) {
                verifyReadyAt = now
                updateFloat("5/6 Ultra Pro 2s...", -1, -1, false)
                return
            }
            val waited = now - verifyReadyAt
            if (waited < ULTRA_PRO_PRE_VERIFY_WAIT_MS) {
                val sec = ((ULTRA_PRO_PRE_VERIFY_WAIT_MS - waited + 999L) / 1000L).coerceAtLeast(1L)
                updateFloat("5/6 Vérif dans ${sec}s...", -1, -1, false)
                return
            }
        }

        val delayMs = getStepDelayMs(speedMode, minDelaySec, maxDelaySec)
        if (lastActionTime > 0L && (now - lastActionTime) < delayMs) return

        when (currentStep) {
            // 1/6 : Sélectionne uniquement une tâche Instagram
            Step.SELECT_TASK -> {
                if (!isOnChrome) return
                val taskNode = findMatchingNode(root, Step.SELECT_TASK)
                if (taskNode != null) {
                    val label = getNodeText(taskNode)
                    val key = "1_task_${label.lowercase()}_${now / 1500L}"
                    if (canClick(key, now)) {
                        lastActionTime = now
                        markClick(key, now)
                        resetTaskState()
                        isCurrentTaskLike = likeKeywords.any { label.lowercase().contains(it) }
                        clickControlled(taskNode, Step.SELECT_TASK, if (isCurrentTaskLike) "1/6 Like IG" else "1/6 Tâche IG")
                        publishLog("1/6 : tâche '$label' sélectionnée.")
                        setStep(Step.CLICK_START)
                    }
                } else {
                    updateFloat("1/6 Recherche tâche...", -1, -1, false)
                    logWaiting(now, "1/6 : recherche d'une tâche Instagram...")
                }
            }

            // 2/6 : Clique uniquement sur Commencer
            Step.CLICK_START -> {
                if (!isOnChrome) return
                val startNode = findMatchingNode(root, Step.CLICK_START)
                if (startNode != null) {
                    if (likeKeywords.any { screenText.contains(it) }) {
                        isCurrentTaskLike = true
                    }
                    val key = "2_start_${now / 1500L}"
                    if (canClick(key, now)) {
                        lastActionTime = now
                        markClick(key, now)
                        clickControlled(startNode, Step.CLICK_START, "2/6 Commencer")
                        publishLog("2/6 : clic sur 'Commencer'.")
                        setStep(Step.CLICK_IG_LINK)
                    }
                } else if ((now - stepEnteredAt) > 7000L) {
                    publishLog("2/6 : 'Commencer' introuvable -> retour 1/6.")
                    resetTaskState()
                    setStep(Step.SELECT_TASK)
                } else {
                    updateFloat("2/6 Attente Commencer...", -1, -1, false)
                    logWaiting(now, "2/6 : attente de 'Commencer'...")
                }
            }

            // 3/6 : Clique uniquement sur le lien Instagram (jamais Vérifier ni "le lien ne fonctionne pas")
            Step.CLICK_IG_LINK -> {
                if (!isOnChrome) return
                val linkNode = findMatchingNode(root, Step.CLICK_IG_LINK)
                if (linkNode != null) {
                    val key = "3_ig_link_${now / 1500L}"
                    if (canClick(key, now)) {
                        lastActionTime = now
                        markClick(key, now)
                        igLinkClicked = true
                        igActionDone = false
                        igActionAt = 0L
                        returnedToChrome = false
                        clickControlled(linkNode, Step.CLICK_IG_LINK, "3/6 Lien Insta")
                        publishLog("3/6 : clic sur le lien Instagram.")
                        setStep(Step.FOLLOW_AND_BACK)
                    }
                } else if ((now - stepEnteredAt) > 8000L) {
                    publishLog("3/6 : lien Instagram non trouvé -> retour 1/6.")
                    resetTaskState()
                    setStep(Step.SELECT_TASK)
                } else {
                    updateFloat("3/6 Recherche lien IG...", -1, -1, false)
                    logWaiting(now, "3/6 : attente du lien Instagram...")
                }
            }

            // 4/6 : Dans Instagram, clique uniquement sur Follow/Like puis revient sur Chrome
            Step.FOLLOW_AND_BACK -> {
                if (!isOnInstagram) {
                    if ((now - stepEnteredAt) > 7000L) {
                        publishLog("4/6 : Instagram non ouvert -> retour 3/6.")
                        setStep(Step.CLICK_IG_LINK)
                    } else {
                        updateFloat("4/6 Ouverture IG...", -1, -1, false)
                        logWaiting(now, "4/6 : attente de l'ouverture d'Instagram...")
                    }
                    return
                }

                if (!igActionDone) {
                    val actionNode = findInstagramActionNode(root, isCurrentTaskLike)
                    if (actionNode != null) {
                        val label = getNodeText(actionNode).ifEmpty { if (isCurrentTaskLike) "Like" else "Follow" }
                        val key = "4_action_${label.lowercase()}_${now / 1500L}"
                        if (canClick(key, now)) {
                            lastActionTime = now
                            markClick(key, now)
                            igActionDone = true
                            igActionAt = now
                            clickControlled(actionNode, Step.FOLLOW_AND_BACK, "4/6 $label")
                            publishLog("4/6 : action '$label' cliquée dans Instagram.")
                        }
                        return
                    }
                    if (followedLabels.any { lbl -> allTexts.any { it.trim().lowercase() == lbl } }) {
                        igActionDone = true
                        igActionAt = now
                        publishLog("4/6 : déjà suivi/aimé -> retour Chrome.")
                    } else if ((now - stepEnteredAt) > 6000L) {
                        returnedToChrome = true
                        lastActionTime = now
                        updateFloat("4/6 Retour Chrome", -1, -1, false)
                        publishLog("4/6 : retour vers Chrome.")
                        bringChromeToFront()
                        setStep(Step.CLICK_VERIFY)
                    } else {
                        updateFloat("4/6 Action IG...", -1, -1, false)
                        logWaiting(now, "4/6 : recherche du bouton Follow/Like...")
                    }
                    return
                }

                if (!returnedToChrome && (now - igActionAt) >= 1200L) {
                    returnedToChrome = true
                    lastActionTime = now
                    updateFloat("4/6 Retour Chrome", -1, -1, false)
                    publishLog("4/6 : retour vers Chrome pour 'Vérifier'.")
                    bringChromeToFront()
                    setStep(Step.CLICK_VERIFY)
                }
            }

            // 5/6 : Clique UNIQUEMENT sur le vrai bouton Vérifier (après 3/6 et 4/6)
            Step.CLICK_VERIFY -> {
                if (!isOnChrome) return
                if (!igLinkClicked) {
                    publishLog("Blocage : tentative de Vérifier sans lien IG -> retour 3/6.")
                    setStep(Step.CLICK_IG_LINK)
                    return
                }
                if (verifySent) {
                    val nextNode = findMatchingNode(root, Step.CLICK_NEXT_TASK)
                    val verifyNode = findMatchingNode(root, Step.CLICK_VERIFY)
                    if (nextNode != null) {
                        setStep(Step.CLICK_NEXT_TASK)
                        return
                    }
                    if (verifyNode == null && (now - verifySentAt) > 1500L) {
                        completedTasksCount++
                        prefs.edit().putInt("completed_tasks_count", completedTasksCount).commit()
                        publishLog("5/6 : tâche validée (#$completedTasksCount).")
                        resetTaskState()
                        setStep(Step.SELECT_TASK)
                        return
                    }
                    if ((now - verifySentAt) > 5000L) {
                        verifySent = false
                        verifyReadyAt = now
                    } else {
                        updateFloat("5/6 Vérification...", -1, -1, false)
                        return
                    }
                }

                val verifyNode = findMatchingNode(root, Step.CLICK_VERIFY)
                if (verifyNode != null) {
                    val key = "5_verify_${now / 1500L}"
                    if (canClick(key, now)) {
                        val btnText = getNodeText(verifyNode).ifEmpty { "Vérifier" }
                        lastActionTime = now
                        verifySent = true
                        verifySentAt = now
                        verifyReadyAt = 0L
                        markClick(key, now)
                        clickControlled(verifyNode, Step.CLICK_VERIFY, "5/6 $btnText")
                        publishLog("5/6 : clic uniquement sur '$btnText'.")
                    }
                } else if ((now - stepEnteredAt) > 7000L) {
                    publishLog("5/6 : bouton 'Vérifier' non trouvé -> retour 1/6.")
                    resetTaskState()
                    setStep(Step.SELECT_TASK)
                } else {
                    updateFloat("5/6 Attente Vérifier...", -1, -1, false)
                    logWaiting(now, "5/6 : attente du bouton 'Vérifier'...")
                }
            }

            // 6/6 : Clique uniquement sur Tâche suivante
            Step.CLICK_NEXT_TASK -> {
                if (!isOnChrome) return
                val nextNode = findMatchingNode(root, Step.CLICK_NEXT_TASK)
                if (nextNode != null) {
                    val key = "6_next_${now / 1500L}"
                    if (canClick(key, now)) {
                        lastActionTime = now
                        markClick(key, now)
                        completedTasksCount++
                        prefs.edit().putInt("completed_tasks_count", completedTasksCount).commit()
                        clickControlled(nextNode, Step.CLICK_NEXT_TASK, "6/6 Tâche suivante")
                        publishLog("6/6 : clic 'Tâche suivante' (#$completedTasksCount).")
                        resetTaskState()
                        setStep(Step.SELECT_TASK)
                    }
                } else if ((now - stepEnteredAt) > 6000L) {
                    resetTaskState()
                    setStep(Step.SELECT_TASK)
                } else {
                    updateFloat("6/6 Tâche suivante...", -1, -1, false)
                    logWaiting(now, "6/6 : attente de 'Tâche suivante'...")
                }
            }
        }
    }

    private fun clickControlled(node: AccessibilityNodeInfo, step: Step, floatLabel: String) {
        if (!isRunning || isPaused) return
        if (!isAllowedForStep(step, node)) return
        val rect = Rect()
        node.getBoundsInScreen(rect)
        if (rect.isEmpty) return

        val x = rect.centerX()
        val y = rect.centerY()
        updateFloat(floatLabel, x, y, true)

        var clicked = false
        var current: AccessibilityNodeInfo? = node
        while (current != null) {
            if (isForbidden(getNodeText(current))) return
            if (current.isClickable) {
                clicked = current.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                break
            }
            current = current.parent
        }
        if (!clicked && x > 0 && y > 0) {
            val path = Path().apply { moveTo(x.toFloat(), y.toFloat()) }
            val gesture = GestureDescription.Builder()
                .addStroke(GestureDescription.StrokeDescription(path, 0L, 45L))
                .build()
            dispatchGesture(gesture, null, null)
        }
    }

    private fun findMatchingNode(root: AccessibilityNodeInfo, step: Step): AccessibilityNodeInfo? {
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        while (queue.isNotEmpty()) {
            val node = queue.removeFirst()
            if (isAllowedForStep(step, node)) {
                val rect = Rect()
                node.getBoundsInScreen(rect)
                if (!rect.isEmpty && hasClickableOrText(node)) {
                    return node
                }
            }
            for (i in 0 until node.childCount) {
                node.getChild(i)?.let { queue.add(it) }
            }
        }
        return null
    }

    private fun findInstagramActionNode(root: AccessibilityNodeInfo, preferLike: Boolean): AccessibilityNodeInfo? {
        var followCandidate: AccessibilityNodeInfo? = null
        var likeCandidate: AccessibilityNodeInfo? = null
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        while (queue.isNotEmpty()) {
            val node = queue.removeFirst()
            val lower = getNodeText(node).trim().lowercase()
            if (lower.isNotEmpty() && !isForbidden(lower)) {
                val rect = Rect()
                node.getBoundsInScreen(rect)
                if (!rect.isEmpty) {
                    if (lower in followLabels && followCandidate == null) {
                        followCandidate = node
                    }
                    val isLike = (lower == "like" || lower == "j'aime" || lower == "j’aime" || lower == "aimer" || lower == "heart") &&
                        !lower.contains("unlike") && !lower.contains("je n'aime")
                    if (isLike && likeCandidate == null) {
                        likeCandidate = node
                    }
                }
            }
            for (i in 0 until node.childCount) {
                node.getChild(i)?.let { queue.add(it) }
            }
        }
        return if (preferLike) (likeCandidate ?: followCandidate) else (followCandidate ?: likeCandidate)
    }

    private fun hasClickableOrText(node: AccessibilityNodeInfo): Boolean {
        var current: AccessibilityNodeInfo? = node
        while (current != null) {
            if (current.isClickable) return true
            current = current.parent
        }
        return getNodeText(node).isNotEmpty()
    }

    private fun findBestRootWindow(): AccessibilityNodeInfo? {
        val active = rootInActiveWindow
        if (active != null && active.childCount > 0) return active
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
                    if (pkg != packageName.lowercase()) return root
                }
            }
            for (win in windowList) {
                val root = win.root
                if (root != null && root.childCount > 0) return root
            }
        }
        return active
    }

    private fun bringChromeToFront() {
        if (!isRunning || isPaused) return
        try {
            val launchIntent = packageManager.getLaunchIntentForPackage(CHROME_PACKAGE)
            if (launchIntent != null) {
                launchIntent.addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_SINGLE_TOP or
                        Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
                )
                startActivity(launchIntent)
            } else {
                performGlobalAction(GLOBAL_ACTION_BACK)
            }
        } catch (_: Exception) {
            performGlobalAction(GLOBAL_ACTION_BACK)
        }
    }

    private fun getStepDelayMs(speedMode: String, minDelaySec: Int, maxDelaySec: Int): Long {
        val baseMs = ((minDelaySec + maxDelaySec) / 2.0) * 1000.0
        val factor = when (speedMode) {
            "Prudent" -> 1.2
            "Normal" -> 0.85
            "Rapide" -> 0.55
            "Turbo" -> 0.35
            "Ultra Pro" -> 0.20
            else -> 0.85
        }
        return (baseMs * factor).toLong().coerceAtLeast(450L)
    }

    private fun canClick(key: String, now: Long): Boolean {
        return key != lastClickedKey || (now - lastClickedAt) > 1000L
    }

    private fun markClick(key: String, now: Long) {
        lastClickedKey = key
        lastClickedAt = now
    }

    private fun logWaiting(now: Long, message: String) {
        if (now - lastWaitingLogTime > 7000L) {
            lastWaitingLogTime = now
            publishLog(message)
        }
    }

    private fun getNodeText(node: AccessibilityNodeInfo): String {
        return (node.text?.toString() ?: node.contentDescription?.toString() ?: "").trim()
    }

    private fun collectAllTexts(root: AccessibilityNodeInfo): List<String> {
        val result = mutableListOf<String>()
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        while (queue.isNotEmpty()) {
            val node = queue.removeFirst()
            val t = getNodeText(node)
            if (t.isNotEmpty()) result.add(t)
            for (i in 0 until node.childCount) {
                node.getChild(i)?.let { queue.add(it) }
            }
        }
        return result
    }

    private fun updateFloat(text: String, x: Int, y: Int, showCursor: Boolean) {
        FloatingOverlayService.pushUpdate(this, text, x, y, showCursor)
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
