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
        SELECT_TASK("1/6 Tâche IG"),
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
    private var startClickedOnTask = false
    private var igLinkOpenedOnTask = false
    private var igLinkBlockedAfterVerify = false
    private var actionClickedOnInstagram = false
    private var actionClickedAt = 0L
    private var backSentForProfile = false

    private var verifyReadyAt = 0L
    private var verifyInProgress = false
    private var verifyClickedAt = 0L
    private var verifyAttemptsOnTask = 0

    private val forbiddenTexts = listOf(
        "le lien ne marche pas",
        "le lien ne fonctionne pas",
        "lien ne marche pas",
        "lien ne fonctionne pas",
        "ne fonctionne pas",
        "ne marche pas",
        "annuler la tâche",
        "annuler la tache",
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
        "j'aime", "j’aime", "like", "aimer", "coeur", "cœur", "heart"
    )

    private val exactFollowLabels = setOf(
        "suivre", "follow", "s'abonner", "s’abonner"
    )

    private val confirmedFollowedLabels = setOf(
        "suivi(e)", "suivi", "suivie", "abonné", "abonnée",
        "déjà abonné", "following", "requested", "demandé"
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
                    runScreenDrivenSteps(null)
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

    private fun resetTaskMemory() {
        isCurrentTaskLike = false
        startClickedOnTask = false
        igLinkOpenedOnTask = false
        igLinkBlockedAfterVerify = false
        actionClickedOnInstagram = false
        actionClickedAt = 0L
        backSentForProfile = false
        verifyReadyAt = 0L
        verifyInProgress = false
        verifyClickedAt = 0L
        verifyAttemptsOnTask = 0
        lastClickedKey = ""
        lastClickedAt = 0L
    }

    private fun isLikeText(text: String): Boolean {
        val lower = text.lowercase()
        return likeKeywords.any { lower.contains(it) }
    }

    private fun isInstagramTaskText(text: String): Boolean {
        val lower = text.lowercase()
        if (isForbidden(lower)) return false
        if (blockedPlatforms.any { lower.contains(it) }) return false
        if (lower.contains("places : 0") || lower.contains("places: 0")) return false
        return lower.contains("instagram") || lower.contains("ig") || lower.contains("insta")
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
                resetAllState()
                updateFloat("IG Bot · Arrêté", -1, -1, false)
            }
            return
        }

        val isNewSession = sessionId != activeSessionId
        val wasNotRunning = !isRunning

        if (isNewSession || wasNotRunning) {
            activeSessionId = sessionId
            isRunning = true
            isPaused = prefPaused
            resetAllState()
            publishLog("Session #$sessionId démarrée : étapes réinitialisées (1/6), compteur conservé ($completedTasksCount).")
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
                publishLog("Bot repris à l'étape ${currentStep.label}.")
            }
        }
    }

    private fun resetAllState() {
        currentStep = Step.SELECT_TASK
        stepEnteredAt = System.currentTimeMillis()
        lastActionTime = 0L
        lastWaitingLogTime = 0L
        lastHeartbeatLogTime = 0L
        resetTaskMemory()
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
        if (!isRunning || isPaused) return false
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
            "Prudent" -> 1.2
            "Normal" -> 0.85
            "Rapide" -> 0.55
            "Turbo" -> 0.35
            "Ultra Pro" -> 0.20
            else -> 0.85
        }
        return (baseMs * factor).toLong().coerceAtLeast(450L)
    }

    private fun isIgLinkAllowedNow(): Boolean {
        return !igLinkOpenedOnTask && !igLinkBlockedAfterVerify && !verifyInProgress && verifyAttemptsOnTask == 0
    }

    private fun canEnterVerifyNow(): Boolean {
        return igLinkOpenedOnTask || actionClickedOnInstagram || verifyInProgress || verifyAttemptsOnTask > 0
    }

    private fun isStrictVerifyButton(node: AccessibilityNodeInfo): Boolean {
        val text = getNodeText(node).trim().lowercase()
        if (text.isEmpty() || isForbidden(text)) return false
        if (text.contains("lien")) return false
        return text == "vérifier" ||
            text == "verifier" ||
            text == "verify" ||
            text.startsWith("vérifier ") ||
            text.startsWith("verifier ") ||
            text.startsWith("verify ")
    }

    private fun isAllowedToClickInCurrentStep(node: AccessibilityNodeInfo): Boolean {
        val text = getNodeText(node)
        if (text.isEmpty() || isForbidden(text)) return false
        return if (currentStep == Step.CLICK_VERIFY) {
            isStrictVerifyButton(node)
        } else {
            true
        }
    }

    private fun findVerifyButtonNode(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        var fallback: AccessibilityNodeInfo? = null
        while (queue.isNotEmpty()) {
            val node = queue.removeFirst()
            if (isStrictVerifyButton(node)) {
                val rect = Rect()
                node.getBoundsInScreen(rect)
                if (!rect.isEmpty && hasClickableInHierarchy(node)) {
                    val lower = getNodeText(node).lowercase()
                    if (lower.contains("abonnement") || lower.contains("vérifier") || lower.contains("verifier")) {
                        return node
                    }
                    if (fallback == null) {
                        fallback = node
                    }
                }
            }
            for (i in 0 until node.childCount) {
                node.getChild(i)?.let { queue.add(it) }
            }
        }
        return fallback
    }

    private fun runScreenDrivenSteps(event: AccessibilityEvent?) {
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
            completedTasksCount++
            prefs.edit().putInt("completed_tasks_count", completedTasksCount).putBoolean("bot_paused", true).commit()
            isPaused = true
            publishLog("Pause longue (45s) après $longPauseEvery tâches · Données conservées.")
            updateFloat("Pause longue 45s", -1, -1, false)
            handler.postDelayed({
                val currentPrefs = openBotPrefs(this)
                if (currentPrefs.getBoolean("bot_running", false)) {
                    isRunning = true
                    isPaused = false
                    currentPrefs.edit().putBoolean("bot_paused", false).commit()
                    publishLog("Reprise de la boucle.")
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
            logWaiting(System.currentTimeMillis(), "En veille : écran actif hors Chrome et Instagram ($pkg).")
            return
        }

        val now = System.currentTimeMillis()
        val allTexts = collectAllTexts(root)
        val screenText = allTexts.joinToString(" ").lowercase()

        val startNode = if (isOnChrome) findNodeByKeywords(root, listOf("commencer", "start")) else null
        val linkNode = if (isOnChrome && isIgLinkAllowedNow()) findInstagramLinkOnlyNode(root) else null
        val verifyNode = if (isOnChrome) findVerifyButtonNode(root) else null
        val nextNode = if (isOnChrome) findNodeByKeywords(root, listOf("tâche suivante", "tache suivante", "next task")) else null
        val taskNode = if (isOnChrome) findInstagramTaskNode(root) else null

        if (isOnChrome && verifyInProgress) {
            val verificationDone = nextNode != null ||
                (verifyNode == null && (startNode != null || taskNode != null || screenText.contains("valid") || screenText.contains("confirm") || screenText.contains("succès") || screenText.contains("success")))
            if (verificationDone) {
                verifyInProgress = false
                verifyClickedAt = 0L
                verifyReadyAt = 0L
                if (nextNode != null) {
                    setStep(Step.CLICK_NEXT_TASK)
                } else {
                    resetTaskMemory()
                    setStep(Step.SELECT_TASK)
                }
            } else if ((now - verifyClickedAt) < 4000L) {
                updateFloat("5/6 Vérification...", -1, -1, false)
                return
            } else {
                verifyInProgress = false
                verifyReadyAt = now
                setStep(Step.CLICK_VERIFY)
            }
        }

        val targetStep = when {
            isOnInstagram -> Step.FOLLOW_AND_BACK
            verifyInProgress || igLinkBlockedAfterVerify || verifyAttemptsOnTask > 0 -> Step.CLICK_VERIFY
            nextNode != null && !isForbidden(getNodeText(nextNode)) -> Step.CLICK_NEXT_TASK
            linkNode != null && isIgLinkAllowedNow() -> Step.CLICK_IG_LINK
            startClickedOnTask && isIgLinkAllowedNow() -> Step.CLICK_IG_LINK
            startNode != null && !isForbidden(getNodeText(startNode)) && !startClickedOnTask -> Step.CLICK_START
            canEnterVerifyNow() && verifyNode != null -> Step.CLICK_VERIFY
            taskNode != null && !isForbidden(getNodeText(taskNode)) -> Step.SELECT_TASK
            else -> currentStep
        }

        if (targetStep != currentStep) {
            if (targetStep == Step.SELECT_TASK && !igLinkOpenedOnTask) {
                resetTaskMemory()
            }
            setStep(targetStep)
        }
                if (
            speedMode == "Ultra Pro" &&
            currentStep == Step.CLICK_VERIFY &&
            isOnChrome &&
            verifyNode != null &&
            !verifyInProgress
        ) {
            if (verifyReadyAt == 0L) {
                verifyReadyAt = now
                updateFloat("5/6 Ultra Pro 2s...", -1, -1, false)
                return
            }
            val waitedMs = now - verifyReadyAt
            if (waitedMs < ULTRA_PRO_PRE_VERIFY_WAIT_MS) {
                val remainingSec = ((ULTRA_PRO_PRE_VERIFY_WAIT_MS - waitedMs + 999L) / 1000L).coerceAtLeast(1L)
                updateFloat("5/6 Vérif dans ${remainingSec}s...", -1, -1, false)
                return
            }
        }

        val delayMs = getStepDelayMs(speedMode, minDelaySec, maxDelaySec)
        if (lastActionTime > 0L && (now - lastActionTime) < delayMs) return

        when (currentStep) {
            Step.SELECT_TASK -> {
                if (!isOnChrome) return
                if (taskNode != null && !isForbidden(getNodeText(taskNode))) {
                    val label = getNodeText(taskNode)
                    val key = "1_task_${label.lowercase()}_${now / 1500L}"
                    if (canClick(key, now)) {
                        lastActionTime = now
                        markClick(key, now)
                        resetTaskMemory()
                        isCurrentTaskLike = isLikeText(label)
                        clickNode(taskNode, if (isCurrentTaskLike) "1/6 Like IG" else "1/6 Suivi IG")
                        publishLog("1/6 : tâche IG '$label' sélectionnée.")
                        setStep(Step.CLICK_START)
                    }
                } else {
                    if ((now - stepEnteredAt) > 5000L) {
                        resetTaskMemory()
                        stepEnteredAt = now
                    }
                    updateFloat("1/6 Recherche IG...", -1, -1, false)
                    logWaiting(now, "1/6 : recherche d'une tâche Instagram...")
                }
            }

            Step.CLICK_START -> {
                if (!isOnChrome) return
                if (startNode != null && !isForbidden(getNodeText(startNode))) {
                    if (isLikeText(screenText)) {
                        isCurrentTaskLike = true
                    }
                    val rawLabel = getNodeText(startNode).lowercase()
                    val isCountingDown = rawLabel.contains("dans ") || Regex("""\bdans\s*\d+\s*s?\b""").containsMatchIn(rawLabel)
                    if (isCountingDown) {
                        updateFloat("2/6 Patientez...", -1, -1, false)
                        return
                    }
                    val key = "2_start_${now / 1500L}"
                    if (canClick(key, now)) {
                        lastActionTime = now
                        markClick(key, now)
                        startClickedOnTask = true
                        igLinkOpenedOnTask = false
                        igLinkBlockedAfterVerify = false
                        verifyReadyAt = 0L
                        verifyInProgress = false
                        verifyClickedAt = 0L
                        clickNode(startNode, "2/6 Commencer")
                        publishLog("2/6 : clic sur 'Commencer'.")
                        setStep(Step.CLICK_IG_LINK)
                    }
                } else if (linkNode != null && isIgLinkAllowedNow()) {
                    setStep(Step.CLICK_IG_LINK)
                } else if ((now - stepEnteredAt) > 6000L) {
                    resetTaskMemory()
                    setStep(Step.SELECT_TASK)
                } else {
                    logWaiting(now, "2/6 : attente de 'Commencer'...")
                }
            }

            Step.CLICK_IG_LINK -> {
                if (!isOnChrome) return
                if (!isIgLinkAllowedNow()) {
                    if (canEnterVerifyNow()) {
                        setStep(Step.CLICK_VERIFY)
                    }
                    return
                }
                if (linkNode != null && !isForbidden(getNodeText(linkNode))) {
                    val key = "3_ig_link_${now / 1500L}"
                    if (canClick(key, now)) {
                        lastActionTime = now
                        markClick(key, now)
                        igLinkOpenedOnTask = true
                        actionClickedOnInstagram = false
                        actionClickedAt = 0L
                        backSentForProfile = false
                        clickLinkLeftZone(linkNode, "3/6 Lien Insta")
                        publishLog("3/6 : clic sur le lien Instagram.")
                        setStep(Step.FOLLOW_AND_BACK)
                    }
                } else if ((now - stepEnteredAt) > 6000L) {
                    if (canEnterVerifyNow() && verifyNode != null) {
                        setStep(Step.CLICK_VERIFY)
                    } else {
                        stepEnteredAt = now
                        updateFloat("3/6 Attente lien IG...", -1, -1, false)
                    }
                } else {
                    updateFloat("3/6 Recherche lien IG...", -1, -1, false)
                    logWaiting(now, "3/6 : recherche du lien Instagram...")
                }
            }

            Step.FOLLOW_AND_BACK -> {
                if (!isOnInstagram) {
                    if (isOnChrome && canEnterVerifyNow()) {
                        setStep(Step.CLICK_VERIFY)
                    } else if ((now - stepEnteredAt) > 6000L) {
                        stepEnteredAt = now
                    }
                    return
                }

                igLinkOpenedOnTask = true

                if (!actionClickedOnInstagram) {
                    val targetBtn = if (isCurrentTaskLike) {
                        findLikeButton(root) ?: findExactFollowButton(root)
                    } else {
                        findExactFollowButton(root) ?: findLikeButton(root)
                    }
                    if (targetBtn != null) {
                        val label = getNodeText(targetBtn).ifEmpty { if (isCurrentTaskLike) "Like" else "Follow" }
                        val key = "4_ig_${label.lowercase()}_${now / 1500L}"
                        if (canClick(key, now)) {
                            lastActionTime = now
                            markClick(key, now)
                            actionClickedOnInstagram = true
                            actionClickedAt = now
                            clickNode(targetBtn, "4/6 $label")
                            publishLog("4/6 : action '$label' effectuée dans Instagram.")
                        }
                        return
                    }
                    if (hasConfirmedFollowedState(allTexts)) {
                        actionClickedOnInstagram = true
                        actionClickedAt = now
                        publishLog("4/6 : action déjà active -> retour Chrome.")
                    } else if ((now - stepEnteredAt) > 5000L) {
                        backSentForProfile = true
                        lastActionTime = now
                        updateFloat("4/6 Retour Chrome", -1, -1, false)
                        publishLog("4/6 : retour vers Chrome.")
                        bringChromeToFrontImmediately()
                        setStep(Step.CLICK_VERIFY)
                    } else {
                        updateFloat("4/6 Follow IG...", -1, -1, false)
                        logWaiting(now, "4/6 : recherche de Follow/Like dans Instagram...")
                    }
                    return
                }

                if (!backSentForProfile) {
                    val confirmed = hasConfirmedFollowedState(allTexts)
                    val elapsed = (now - actionClickedAt) >= 1200L
                    if (confirmed || elapsed) {
                        backSentForProfile = true
                        lastActionTime = now
                        updateFloat("4/6 Retour Chrome", -1, -1, false)
                        publishLog("4/6 : retour vers Chrome pour vérification.")
                        bringChromeToFrontImmediately()
                        setStep(Step.CLICK_VERIFY)
                    }
                }
            }

            Step.CLICK_VERIFY -> {
                if (!isOnChrome) return
                if (!canEnterVerifyNow()) {
                    setStep(Step.CLICK_IG_LINK)
                    return
                }
                if (verifyInProgress && (now - verifyClickedAt) < 4000L) {
                    updateFloat("5/6 Vérification...", -1, -1, false)
                    return
                }
                if (verifyNode != null && isStrictVerifyButton(verifyNode)) {
                    if (verifyAttemptsOnTask >= 3) {
                        verifyInProgress = false
                        verifyReadyAt = 0L
                        publishLog("5/6 : vérifications terminées -> passage 6/6.")
                        setStep(Step.CLICK_NEXT_TASK)
                        return
                    }
                    val key = "5_verify_${verifyAttemptsOnTask}_${now / 1500L}"
                    if (canClick(key, now)) {
                        val btnLabel = getNodeText(verifyNode).ifEmpty { "Vérifier" }
                        lastActionTime = now
                        verifyClickedAt = now
                        verifyReadyAt = 0L
                        verifyInProgress = true
                        igLinkBlockedAfterVerify = true
                        igLinkOpenedOnTask = true
                        verifyAttemptsOnTask++
                        markClick(key, now)
                        completedTasksCount++
                        openBotPrefs(this).edit().putInt("completed_tasks_count", completedTasksCount).commit()
                        clickNode(verifyNode, "5/6 $btnLabel (#$completedTasksCount)")
                        publishLog("5/6 : clic uniquement sur '$btnLabel' (#$completedTasksCount).")
                    }
                } else if (nextNode != null && !isForbidden(getNodeText(nextNode))) {
                    verifyInProgress = false
                    verifyReadyAt = 0L
                    setStep(Step.CLICK_NEXT_TASK)
                } else if ((now - stepEnteredAt) > 6000L) {
                    verifyInProgress = false
                    verifyReadyAt = 0L
                    resetTaskMemory()
                    setStep(Step.SELECT_TASK)
                } else {
                    logWaiting(now, "5/6 : attente du bouton 'Vérifier'...")
                }
            }

            Step.CLICK_NEXT_TASK -> {
                if (!isOnChrome) return
                if (verifyInProgress) {
                    updateFloat("5/6 Vérification...", -1, -1, false)
                    return
                }
                if (nextNode != null && !isForbidden(getNodeText(nextNode))) {
                    val key = "6_next_${now / 1500L}"
                    if (canClick(key, now)) {
                        lastActionTime = now
                        markClick(key, now)
                        resetTaskMemory()
                        clickNode(nextNode, "6/6 Tâche suivante")
                        publishLog("6/6 : clic 'Tâche suivante'.")
                        setStep(Step.SELECT_TASK)
                    }
                } else if ((now - stepEnteredAt) > 5000L) {
                    resetTaskMemory()
                    setStep(Step.SELECT_TASK)
                } else {
                    logWaiting(now, "6/6 : attente de 'Tâche suivante'...")
                }
            }
        }
    }

    private fun canExecuteTouchAction(): Boolean {
        if (!isRunning || isPaused) return false
        val root = findBestRootWindow() ?: return false
        val pkg = (root.packageName?.toString() ?: "").lowercase()
        return pkg.contains("chrome") || pkg.contains("instagram")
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

    private fun findLikeButton(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        while (queue.isNotEmpty()) {
            val node = queue.removeFirst()
            val raw = getNodeText(node).trim().lowercase()
            val isLikeLabel = raw == "like" ||
                raw == "j'aime" ||
                raw == "j’aime" ||
                raw == "aimer" ||
                raw == "heart" ||
                raw.startsWith("like ") ||
                raw.startsWith("j'aime ") ||
                raw.startsWith("j’aime ")
            if (isLikeLabel && !raw.contains("unlike") && !raw.contains("je n'aime") && !isForbidden(raw)) {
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
        return key != lastClickedKey || (now - lastClickedAt) > 1000L
    }

    private fun markClick(key: String, now: Long) {
        lastClickedKey = key
        lastClickedAt = now
    }

    private fun findInstagramTaskNode(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        while (queue.isNotEmpty()) {
            val node = queue.removeFirst()
            val text = getNodeText(node)
            if (isInstagramTaskText(text)) {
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
        if (!isIgLinkAllowedNow()) return null
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        while (queue.isNotEmpty()) {
            val node = queue.removeFirst()
            val text = getNodeText(node).trim().lowercase()
            if (text.isNotEmpty() && !isForbidden(text)) {
                val isVerify = isStrictVerifyButton(node) || text.contains("vérifier") || text.contains("verifier")
                val isNext = text.contains("tâche suivante") || text.contains("tache suivante") || text.contains("next task")
                val isStart = text == "commencer" || text == "start"
                val looksLikeIgLink = text.contains("instagram") ||
                    text.contains("insta") ||
                    text.startsWith("http") ||
                    text.startsWith("@") ||
                    text.contains("ouvrir") ||
                    text.contains("profil") ||
                    text.contains("publication") ||
                    text.contains("photo") ||
                    text.contains("vidéo") ||
                    text.contains("video")

                if (!isVerify && !isNext && !isStart && looksLikeIgLink) {
                    val rect = Rect()
                    node.getBoundsInScreen(rect)
                    if (!rect.isEmpty && rect.width() > 20 && rect.height() > 12) {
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
        if (!canExecuteTouchAction() || !isIgLinkAllowedNow()) return
        if (currentStep == Step.CLICK_VERIFY) return
        if (!isAllowedToClickInCurrentStep(node)) return
        val rect = Rect()
        node.getBoundsInScreen(rect)
        val x = (rect.left + (rect.width() * 0.35f)).toInt().coerceAtLeast(rect.left + 12)
        val y = rect.centerY()
        updateFloat(label, x, y, true)
        performClickOnHierarchy(node)
        if (x > 0 && y > 0) {
            tapAt(x.toFloat(), y.toFloat())
        }
    }

    private fun clickNode(node: AccessibilityNodeInfo, label: String) {
        if (!canExecuteTouchAction()) return
        if (!isAllowedToClickInCurrentStep(node)) return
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
        if (!canExecuteTouchAction()) return
        if (!isAllowedToClickInCurrentStep(node)) return
        var current: AccessibilityNodeInfo? = node
        while (current != null) {
            val curText = getNodeText(current)
            if (isForbidden(curText)) return
            if (currentStep == Step.CLICK_VERIFY && !isStrictVerifyButton(current) && !isStrictVerifyButton(node)) {
                return
            }
            if (current.isClickable) {
                current.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                return
            }
            current = current.parent
        }
        if (isAllowedToClickInCurrentStep(node)) {
            node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        }
    }

    private fun tapAt(x: Float, y: Float) {
        if (!canExecuteTouchAction()) return
        val path = Path().apply { moveTo(x, y) }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0L, 45L))
            .build()
        dispatchGesture(gesture, null, null)
    }

    private fun updateFloat(text: String, x: Int, y: Int, showCursor: Boolean) {
        FloatingOverlayService.pushUpdate(this, text, x, y, showCursor)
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
