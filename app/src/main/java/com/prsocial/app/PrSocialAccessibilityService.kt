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
    private var startClicked = false
    private var startClickedAt = 0L
    private var igLinkOpened = false
    private var igLinkClickedAt = 0L
    private var igFollowDone = false
    private var igFollowAt = 0L
    private var returnedFromIg = false

    private var verifyReadyAt = 0L
    private var verifySent = false
    private var verifySentAt = 0L

    private val skippedTaskKeys = LinkedHashSet<String>()

    private val igWordRegex = Regex("""\big\b""")
    private val countdownRegex = Regex("""\bdans\s*\d+\s*s?\b""")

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

    private val unavailableKeywords = listOf(
        "indisponible",
        "non disponible",
        "plus disponible",
        "plus de places",
        "aucune place",
        "places : 0",
        "places: 0",
        "épuisé",
        "epuise",
        "terminé",
        "terminee",
        "terminée",
        "expiré",
        "expire",
        "unavailable",
        "no spots",
        "sold out",
        "finished"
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
                    runSyncedSteps(null)
                } catch (e: Exception) {
                    publishLog("Erreur boucle : ${e.message ?: "inconnue"}")
                }
            }
            handler.postDelayed(this, 600L)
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
        startClicked = false
        startClickedAt = 0L
        igLinkOpened = false
        igLinkClickedAt = 0L
        igFollowDone = false
        igFollowAt = 0L
        returnedFromIg = false
        verifyReadyAt = 0L
        verifySent = false
        verifySentAt = 0L
        lastClickedKey = ""
        lastClickedAt = 0L
    }

    private fun markCurrentTaskSkipped(reason: String) {
        if (skippedTaskKeys.size > 50) {
            val first = skippedTaskKeys.firstOrNull()
            if (first != null) skippedTaskKeys.remove(first)
        }
        if (lastClickedKey.isNotEmpty()) {
            skippedTaskKeys.add("${lastClickedKey}_$reason")
        }
        publishLog("Tâche ignorée ($reason) -> retour 1/6 Tâche IG.")
        resetTaskState()
        setStep(Step.SELECT_TASK)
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
            skippedTaskKeys.clear()
            resetTaskState()
            publishLog("Session #$sessionId démarrée (1/6 Tâche IG).")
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
        handler.postDelayed(loopRunnable, 600L)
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

    private fun isUnavailableText(lower: String): Boolean {
        if (lower.isEmpty()) return false
        return unavailableKeywords.any { lower.contains(it) }
    }

    private fun isStrictVerifyText(lower: String): Boolean {
        if (lower.isEmpty() || isForbidden(lower) || isUnavailableText(lower)) return false
        if (lower.contains("lien")) return false
        return lower == "vérifier" ||
            lower == "verifier" ||
            lower == "verify" ||
            lower.startsWith("vérifier ") ||
            lower.startsWith("verifier ") ||
            lower.startsWith("verify ")
    }

    private fun isValidInstagramTaskText(lower: String): Boolean {
        if (lower.isEmpty() || isForbidden(lower) || isUnavailableText(lower)) return false
        if (blockedPlatforms.any { lower.contains(it) }) return false
        if (isStrictVerifyText(lower) || lower.contains("tâche suivante") || lower.contains("tache suivante")) return false
        if (lower == "commencer" || lower == "start") return false
        return lower.contains("instagram") || lower.contains("insta") || igWordRegex.containsMatchIn(lower)
    }

    private fun isInstagramLinkText(lower: String): Boolean {
        if (lower.isEmpty() || isForbidden(lower) || isUnavailableText(lower)) return false
        if (isStrictVerifyText(lower)) return false
        if (lower.contains("vérifier") || lower.contains("verifier")) return false
        if (lower.contains("tâche suivante") || lower.contains("tache suivante") || lower.contains("next task")) return false
        if (lower == "commencer" || lower == "start") return false
        return lower.contains("instagram.com") ||
            lower.contains("www.instagram") ||
            lower.contains("instagram") ||
            lower.contains("insta") ||
            igWordRegex.containsMatchIn(lower) ||
            lower.startsWith("http") ||
            lower.startsWith("@")
    }

    private fun isTextAllowedForStep(step: Step, rawText: String): Boolean {
        val text = rawText.trim()
        if (text.isEmpty() || isForbidden(text) || isUnavailableText(text.lowercase())) return false
        val lower = text.lowercase()
        return when (step) {
            Step.SELECT_TASK -> isValidInstagramTaskText(lower)
            Step.CLICK_START -> {
                if (lower.contains("dans ") || countdownRegex.containsMatchIn(lower)) false
                else lower == "commencer" || lower == "start" || lower.contains("commencer") || lower.contains("start")
            }
            Step.CLICK_IG_LINK -> isInstagramLinkText(lower)
            Step.FOLLOW_AND_BACK -> {
                val isFollow = lower in followLabels
                val isLike = (lower == "like" || lower == "j'aime" || lower == "j’aime" || lower == "aimer" || lower == "heart") &&
                    !lower.contains("unlike") && !lower.contains("je n'aime")
                isFollow || isLike
            }
            Step.CLICK_VERIFY -> isStrictVerifyText(lower)
            Step.CLICK_NEXT_TASK -> lower.contains("tâche suivante") || lower.contains("tache suivante") || lower.contains("next task")
        }
    }

    private fun hasForbiddenOrUnavailableDescendant(node: AccessibilityNodeInfo): Boolean {
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(node)
        while (queue.isNotEmpty()) {
            val cur = queue.removeFirst()
            val curText = getNodeText(cur).lowercase()
            if (isForbidden(curText) || isUnavailableText(curText)) return true
            for (i in 0 until cur.childCount) {
                cur.getChild(i)?.let { queue.add(it) }
            }
        }
        return false
    }

    private fun findBestClickableButton(root: AccessibilityNodeInfo, step: Step): Pair<String, AccessibilityNodeInfo>? {
        var bestLabel = ""
        var bestNode: AccessibilityNodeInfo? = null
        var bestScore = Int.MAX_VALUE

        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        while (queue.isNotEmpty()) {
            val node = queue.removeFirst()
            val text = getNodeText(node).trim()
            if (text.isNotEmpty() && isTextAllowedForStep(step, text)) {
                val rect = Rect()
                node.getBoundsInScreen(rect)
                if (!rect.isEmpty && rect.width() > 4 && rect.height() > 4) {
                    var target = node
                    var depth = 0
                    var cur: AccessibilityNodeInfo? = node.parent
                    while (cur != null && depth < 5) {
                        val curText = getNodeText(cur).lowercase()
                        if (!isForbidden(curText) && !isUnavailableText(curText) && !hasForbiddenOrUnavailableDescendant(cur) && cur.isClickable) {
                            target = cur
                            break
                        }
                        cur = cur.parent
                        depth++
                    }
                    val tText = getNodeText(target).lowercase()
                    if (!isForbidden(tText) && !isUnavailableText(tText)) {
                        val tRect = Rect()
                        target.getBoundsInScreen(tRect)
                        val area = if (!tRect.isEmpty) tRect.width() * tRect.height() else rect.width() * rect.height()
                        val bonus = if (target.isClickable) 0 else 10_000_000
                        val score = area + bonus
                        if (score < bestScore) {
                            bestScore = score
                            bestLabel = text
                            bestNode = target
                        }
                    }
                }
            }
            for (i in 0 until node.childCount) {
                node.getChild(i)?.let { queue.add(it) }
            }
        }
        return if (bestNode != null) Pair(bestLabel, bestNode) else null
    }
        private fun runSyncedSteps(event: AccessibilityEvent?) {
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

        val now = System.currentTimeMillis()
        val allTexts = collectAllTexts(root)
        val screenText = allTexts.joinToString(" ").lowercase()

        // Passage automatique en 4/6 uniquement quand Instagram est réellement au premier plan après le lien IG
        if (isOnInstagram && igLinkOpened && currentStep != Step.FOLLOW_AND_BACK) {
            setStep(Step.FOLLOW_AND_BACK)
        }

        if (isOnChrome && (currentStep == Step.CLICK_START || currentStep == Step.CLICK_IG_LINK) && isUnavailableText(screenText)) {
            markCurrentTaskSkipped("tâche indisponible")
            return
        }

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
            // 1/6 : Clique uniquement sur une tâche IG visible ; reste sur 1/6 tant que l'écran n'a pas changé
            Step.SELECT_TASK -> {
                if (!isOnChrome) return
                val match = findBestClickableButton(root, Step.SELECT_TASK)
                if (match != null) {
                    val (label, btnNode) = match
                    val candidateKey = "1_task_${label.lowercase()}"
                    if (skippedTaskKeys.any { it.startsWith(candidateKey) }) {
                        updateFloat("1/6 Tâche IG ignorée", -1, -1, false)
                        return
                    }
                    val key = "${candidateKey}_${now / 2000L}"
                    if (canClick(key, now)) {
                        lastActionTime = now
                        markClick(key, now)
                        resetTaskState()
                        lastClickedKey = candidateKey
                        isCurrentTaskLike = likeKeywords.any { label.lowercase().contains(it) }
                        clickRealButton(label, btnNode, Step.SELECT_TASK, if (isCurrentTaskLike) "1/6 Like IG" else "1/6 Tâche IG")
                        publishLog("1/6 : tâche IG '$label' cliquée.")
                        setStep(Step.CLICK_START)
                    }
                } else {
                    updateFloat("1/6 Aucune tâche IG", -1, -1, false)
                    logWaiting(now, "1/6 : aucune tâche Instagram visible -> aucun clic.")
                }
            }

            // 2/6 : Clique sur Commencer ; ne passe à 3/6 que si Commencer n'est plus là ou si le lien IG est visible
            Step.CLICK_START -> {
                if (!isOnChrome) return
                val startMatch = findBestClickableButton(root, Step.CLICK_START)
                val linkMatch = findBestClickableButton(root, Step.CLICK_IG_LINK)

                if (linkMatch != null) {
                    setStep(Step.CLICK_IG_LINK)
                    return
                }

                if (startMatch != null) {
                    val (label, btnNode) = startMatch
                    if (likeKeywords.any { screenText.contains(it) }) {
                        isCurrentTaskLike = true
                    }
                    if (!startClicked || (now - startClickedAt) > 2500L) {
                        val key = "2_start_${now / 2000L}"
                        if (canClick(key, now)) {
                            lastActionTime = now
                            markClick(key, now)
                            startClicked = true
                            startClickedAt = now
                            clickRealButton(label, btnNode, Step.CLICK_START, "2/6 Commencer")
                            publishLog("2/6 : '$label' cliqué.")
                        }
                    } else {
                        updateFloat("2/6 Chargement...", -1, -1, false)
                    }
                } else if (startClicked) {
                    // Commencer a disparu après le clic : on passe à 3/6 Lien Insta
                    setStep(Step.CLICK_IG_LINK)
                } else if ((now - stepEnteredAt) > 3500L) {
                    markCurrentTaskSkipped("pas de Commencer")
                } else {
                    updateFloat("2/6 Attente Commencer", -1, -1, false)
                }
            }

            // 3/6 : Clique sur le lien vers Instagram ; reste en 3/6 tant qu'Instagram ne s'ouvre pas
            Step.CLICK_IG_LINK -> {
                if (!isOnChrome) return
                val linkMatch = findBestClickableButton(root, Step.CLICK_IG_LINK)
                if (linkMatch != null) {
                    val (label, btnNode) = linkMatch
                    if (!igLinkOpened || (now - igLinkClickedAt) > 3000L) {
                        val key = "3_ig_link_${now / 2000L}"
                        if (canClick(key, now)) {
                            lastActionTime = now
                            markClick(key, now)
                            igLinkOpened = true
                            igLinkClickedAt = now
                            igFollowDone = false
                            igFollowAt = 0L
                            returnedFromIg = false
                            clickRealButton(label, btnNode, Step.CLICK_IG_LINK, "3/6 Lien Insta")
                            publishLog("3/6 : lien vers Instagram cliqué ('$label').")
                        }
                    } else {
                        updateFloat("3/6 Ouverture IG...", -1, -1, false)
                    }
                } else if (igLinkOpened && (now - igLinkClickedAt) > 5000L) {
                    markCurrentTaskSkipped("lien IG sans ouverture")
                } else if (!igLinkOpened && (now - stepEnteredAt) > 4000L) {
                    markCurrentTaskSkipped("lien IG absent")
                } else {
                    updateFloat("3/6 Recherche lien IG...", -1, -1, false)
                }
            }

            // 4/6 : Dans Instagram, clique sur Suivre/Follow puis revient sur Chrome
            Step.FOLLOW_AND_BACK -> {
                if (!isOnInstagram) {
                    if (isOnChrome && igLinkOpened && (now - stepEnteredAt) > 6000L) {
                        publishLog("4/6 : pas d'ouverture IG détectée -> retour 3/6.")
                        igLinkOpened = false
                        setStep(Step.CLICK_IG_LINK)
                    } else {
                        updateFloat("4/6 Ouverture IG...", -1, -1, false)
                    }
                    return
                }

                if (!igFollowDone) {
                    val match = findBestClickableButton(root, Step.FOLLOW_AND_BACK)
                    if (match != null) {
                        val (label, btnNode) = match
                        val key = "4_follow_${label.lowercase()}_${now / 2000L}"
                        if (canClick(key, now)) {
                            lastActionTime = now
                            markClick(key, now)
                            igFollowDone = true
                            igFollowAt = now
                            clickRealButton(label, btnNode, Step.FOLLOW_AND_BACK, "4/6 $label")
                            publishLog("4/6 : '$label' cliqué dans Instagram.")
                        }
                        return
                    }
                    if (followedLabels.any { lbl -> allTexts.any { it.trim().lowercase() == lbl } }) {
                        igFollowDone = true
                        igFollowAt = now
                        publishLog("4/6 : déjà suivi dans Instagram -> retour Chrome.")
                    } else if ((now - stepEnteredAt) > 6000L) {
                        returnedFromIg = true
                        lastActionTime = now
                        updateFloat("4/6 Retour Chrome", -1, -1, false)
                        publishLog("4/6 : retour vers Chrome.")
                        bringChromeToFront()
                        setStep(Step.CLICK_VERIFY)
                    } else {
                        updateFloat("4/6 Suivre IG...", -1, -1, false)
                    }
                    return
                }

                if (!returnedFromIg && (now - igFollowAt) >= 1200L) {
                    returnedFromIg = true
                    lastActionTime = now
                    updateFloat("4/6 Retour Chrome", -1, -1, false)
                    publishLog("4/6 : retour vers Chrome après Follow.")
                    bringChromeToFront()
                    setStep(Step.CLICK_VERIFY)
                }
            }

            // 5/6 : Clique sur le bouton Vérifier uniquement après lien IG + Follow/retour
            Step.CLICK_VERIFY -> {
                if (!isOnChrome) return
                if (!igLinkOpened) {
                    setStep(Step.CLICK_IG_LINK)
                    return
                }
                if (verifySent) {
                    val nextMatch = findBestClickableButton(root, Step.CLICK_NEXT_TASK)
                    val verifyMatch = findBestClickableButton(root, Step.CLICK_VERIFY)
                    if (nextMatch != null) {
                        setStep(Step.CLICK_NEXT_TASK)
                        return
                    }
                    if (verifyMatch == null && (now - verifySentAt) > 1500L) {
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

                val match = findBestClickableButton(root, Step.CLICK_VERIFY)
                if (match != null) {
                    val (label, btnNode) = match
                    val key = "5_verify_${now / 2000L}"
                    if (canClick(key, now)) {
                        lastActionTime = now
                        verifySent = true
                        verifySentAt = now
                        verifyReadyAt = 0L
                        markClick(key, now)
                        clickRealButton(label, btnNode, Step.CLICK_VERIFY, "5/6 $label")
                        publishLog("5/6 : bouton '$label' cliqué.")
                    }
                } else if ((now - stepEnteredAt) > 6500L) {
                    publishLog("5/6 : 'Vérifier' absent -> retour 1/6.")
                    resetTaskState()
                    setStep(Step.SELECT_TASK)
                } else {
                    updateFloat("5/6 Attente Vérifier", -1, -1, false)
                }
            }

            // 6/6 : Clique sur Tâche suivante puis revient à 1/6
            Step.CLICK_NEXT_TASK -> {
                if (!isOnChrome) return
                val match = findBestClickableButton(root, Step.CLICK_NEXT_TASK)
                if (match != null) {
                    val (label, btnNode) = match
                    val key = "6_next_${now / 2000L}"
                    if (canClick(key, now)) {
                        lastActionTime = now
                        markClick(key, now)
                        completedTasksCount++
                        prefs.edit().putInt("completed_tasks_count", completedTasksCount).commit()
                        clickRealButton(label, btnNode, Step.CLICK_NEXT_TASK, "6/6 Tâche suivante")
                        publishLog("6/6 : '$label' cliqué (#$completedTasksCount).")
                        resetTaskState()
                        setStep(Step.SELECT_TASK)
                    }
                } else if ((now - stepEnteredAt) > 5500L) {
                    resetTaskState()
                    setStep(Step.SELECT_TASK)
                } else {
                    updateFloat("6/6 Tâche suivante...", -1, -1, false)
                }
            }
        }
    }

    private fun clickRealButton(
        label: String,
        buttonNode: AccessibilityNodeInfo,
        step: Step,
        floatLabel: String
    ) {
        if (!isRunning || isPaused) return
        if (!isTextAllowedForStep(step, label)) return
        if (isForbidden(getNodeText(buttonNode)) || isUnavailableText(getNodeText(buttonNode).lowercase())) return

        val rect = Rect()
        buttonNode.getBoundsInScreen(rect)
        if (rect.isEmpty) return

        val x = rect.centerX()
        val y = rect.centerY()
        updateFloat(floatLabel, x, y, true)

        if (buttonNode.isClickable) {
            buttonNode.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        }
        if (x > 0 && y > 0) {
            val path = Path().apply { moveTo(x.toFloat(), y.toFloat()) }
            val gesture = GestureDescription.Builder()
                .addStroke(GestureDescription.StrokeDescription(path, 0L, 45L))
                .build()
            dispatchGesture(gesture, null, null)
        }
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
        return key != lastClickedKey || (now - lastClickedAt) > 1200L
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
