package com.prsocial.app

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Intent
import android.content.SharedPreferences
import android.graphics.Path
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

class PrSocialAccessibilityService : AccessibilityService() {

    // ═════════════════════════════════════════════════════════════
    // 1. COMPANION / ÉTAT GLOBAL
    // ═════════════════════════════════════════════════════════════
    companion object {
        const val PREFS_NAME = "prsocial_bot_prefs"
        const val ACTION_LOG = "com.prsocial.app.ACTION_BOT_LOG"
        const val EXTRA_LOG_MSG = "extra_log_msg"
        const val CHROME_PACKAGE = "com.android.chrome"

        @Volatile var isRunning: Boolean = false
        @Volatile var isPaused: Boolean = false
        @Volatile var completedTasksCount: Int = 0
        @Volatile var instance: PrSocialAccessibilityService? = null
    }

    // ═════════════════════════════════════════════════════════════
    // 2. ÉTAPES
    // ═════════════════════════════════════════════════════════════
    private enum class Step(val label: String) {
        SELECT_TASK("1/6 Tâche IG"),
        CLICK_START("2/6 Commencer"),
        CLICK_IG_LINK("3/6 Lien Insta"),
        FOLLOW_AND_BACK("4/6 Follow & Retour"),
        CLICK_VERIFY("5/6 Vérifier"),
        CLICK_NEXT_TASK("6/6 Tâche suivante")
    }

    // ═════════════════════════════════════════════════════════════
    // 3. ÉTAT DE LA TÂCHE COURANTE (verrous stricts)
    // ═════════════════════════════════════════════════════════════
    private class TaskState {
        var isLike: Boolean = false
        var taskSelected: Boolean = false
        var startClicked: Boolean = false
        var igLinkOpened: Boolean = false
        var igFollowDone: Boolean = false
        var igFollowAt: Long = 0L
        var returnedFromIg: Boolean = false
        var verifySent: Boolean = false
        var verifySentAt: Long = 0L
        var verifyValidated: Boolean = false
        var nextClicked: Boolean = false
        var lastClickedKey: String = ""
        var lastClickedAt: Long = 0L

        fun reset() {
            isLike = false
            taskSelected = false
            startClicked = false
            igLinkOpened = false
            igFollowDone = false
            igFollowAt = 0L
            returnedFromIg = false
            verifySent = false
            verifySentAt = 0L
            verifyValidated = false
            nextClicked = false
            lastClickedKey = ""
            lastClickedAt = 0L
        }
    }

    private val task = TaskState()

    // ═════════════════════════════════════════════════════════════
    // 4. BOUCLE, TIMERS, STABILITÉ ÉCRAN & MENU FLOTTANT
    // ═════════════════════════════════════════════════════════════
    private val handler = Handler(Looper.getMainLooper())
    private var activeSessionId: Long = -1L
    private var currentStep = Step.SELECT_TASK
    private var stepEnteredAt = 0L
    private var lastActionTime = 0L
    private var lastWaitingLogTime = 0L
    private var lastHeartbeatLogTime = 0L
    private val skippedKeys = ArrayDeque<String>()

    // Suivi de stabilité de l'écran (avant tout clic)
    private var lastScreenSignature: String = ""
    private var screenStableSince: Long = 0L
    private var lastStepChangeAt: Long = 0L

    private var lastFloatLabel: String = ""
    private var lastFloatX: Int = -1
    private var lastFloatY: Int = -1

    // Délais d'observation (ms)
    private val SCREEN_STABLE_MS = 1_200L
    private val STEP_SETTLE_MS = 800L

    // ═════════════════════════════════════════════════════════════
    // 5. RÈGLES TEXTUELLES
    // ═════════════════════════════════════════════════════════════
    private object Rules {
        val IG_WORD = Regex("""\big\b""")
        val COUNTDOWN = Regex("""\bdans\s*\d+\s*s?\b""")

        val FORBIDDEN = listOf(
            "le lien ne marche pas", "le lien ne fonctionne pas",
            "lien ne marche pas", "lien ne fonctionne pas",
            "ne fonctionne pas", "ne marche pas",
            "annuler", "cancel",
            "link doesn't work", "link does not work",
            "doesn't work", "does not work"
        )

        val UNAVAILABLE = listOf(
            "indisponible", "non disponible", "plus disponible",
            "plus de places", "aucune place",
            "places : 0", "places: 0",
            "épuisé", "epuise",
            "terminé", "terminee", "terminée",
            "expiré", "expire",
            "unavailable", "no spots", "sold out", "finished"
        )

        val BLOCKED_PLATFORMS = listOf(
            "github", "tiktok", "youtube", "telegram", "twitter",
            "x.com", "facebook", "vk", "twitch", "discord", "spotify"
        )

        val LIKE_KEYWORDS = listOf(
            "j'aime", "j’aime", "like", "aimer", "heart", "cœur", "coeur"
        )

        val FOLLOW_LABELS = setOf(
            "suivre", "follow", "s'abonner", "s’abonner"
        )

        val FOLLOWED_LABELS = setOf(
            "suivi(e)", "suivi", "suivie", "abonné", "abonnée",
            "déjà abonné", "following", "requested", "demandé"
        )

        fun isForbidden(raw: String): Boolean {
            val lower = raw.trim().lowercase()
            if (lower.isEmpty()) return false
            return FORBIDDEN.any { lower.contains(it) }
        }

        fun isUnavailable(lower: String): Boolean =
            lower.isNotEmpty() && UNAVAILABLE.any { lower.contains(it) }

        fun isVerifyText(lower: String): Boolean {
            if (lower.isEmpty() || isForbidden(lower) || isUnavailable(lower)) return false
            if (lower.contains("lien")) return false
            return lower.contains("vérifier mon abonnement") ||
                lower.contains("verifier mon abonnement") ||
                lower == "vérifier" || lower == "verifier" || lower == "verify" ||
                lower.startsWith("vérifier ") ||
                lower.startsWith("verifier ") ||
                lower.startsWith("verify ")
        }

        fun isInstagramTaskText(lower: String): Boolean {
            if (lower.isEmpty() || isForbidden(lower) || isUnavailable(lower)) return false
            if (BLOCKED_PLATFORMS.any { lower.contains(it) }) return false
            if (isVerifyText(lower)) return false
            if (lower.contains("tâche suivante") || lower.contains("tache suivante")) return false
            if (lower == "commencer" || lower == "start") return false
            return lower.contains("instagram") ||
                lower.contains("insta") ||
                IG_WORD.containsMatchIn(lower)
        }

        fun isInstagramLinkText(lower: String): Boolean {
            if (lower.isEmpty() || isForbidden(lower) || isUnavailable(lower)) return false
            if (isVerifyText(lower)) return false
            if (lower.contains("vérifier") || lower.contains("verifier") || lower.contains("verify")) return false
            if (lower.contains("abonnement")) return false
            if (lower.contains("tâche suivante") || lower.contains("tache suivante") ||
                lower.contains("next task")) return false
            if (lower == "commencer" || lower == "start") return false
            return lower.contains("instagram.com") ||
                lower.contains("www.instagram") ||
                lower.contains("instagram") ||
                lower.contains("insta") ||
                IG_WORD.containsMatchIn(lower) ||
                lower.startsWith("http") ||
                lower.startsWith("@")
        }

        fun isFollowOrLikeLabel(lower: String): Boolean {
            if (lower in FOLLOW_LABELS) return true
            return (lower == "like" || lower == "j'aime" || lower == "j’aime" ||
                lower == "aimer" || lower == "heart") &&
                !lower.contains("unlike") && !lower.contains("je n'aime")
        }

        fun isNextTaskText(lower: String): Boolean =
            lower.contains("tâche suivante") ||
                lower.contains("tache suivante") ||
                lower.contains("next task")

        fun isStartText(lower: String): Boolean {
            if (lower.contains("dans ") || COUNTDOWN.containsMatchIn(lower)) return false
            return lower == "commencer" || lower == "start" ||
                lower.contains("commencer") || lower.contains("start")
        }

        fun textAllowedFor(step: Step, rawText: String): Boolean {
            val text = rawText.trim()
            if (text.isEmpty() || isForbidden(text) || isUnavailable(text.lowercase())) return false
            val lower = text.lowercase()
            return when (step) {
                Step.SELECT_TASK     -> isInstagramTaskText(lower)
                Step.CLICK_START     -> isStartText(lower)
                Step.CLICK_IG_LINK   -> isInstagramLinkText(lower)
                Step.FOLLOW_AND_BACK -> isFollowOrLikeLabel(lower)
                Step.CLICK_VERIFY    -> isVerifyText(lower)
                Step.CLICK_NEXT_TASK -> isNextTaskText(lower)
            }
        }

        fun delayMsFor(speedMode: String, minDelaySec: Int, maxDelaySec: Int): Long {
            val baseMs = ((minDelaySec + maxDelaySec) / 2.0) * 1000.0
            val factor = when (speedMode) {
                "Prudent"   -> 1.2
                "Normal"    -> 0.85
                "Rapide"    -> 0.55
                "Turbo"     -> 0.35
                "Ultra Pro" -> 0.20
                else        -> 0.85
            }
            return (baseMs * factor).toLong().coerceAtLeast(450L)
        }
    }

    // ═════════════════════════════════════════════════════════════
    // 6. BOUCLE PRINCIPALE
    // ═════════════════════════════════════════════════════════════
    private val loopRunnable = object : Runnable {
        override fun run() {
            syncSessionState()
            val now = System.currentTimeMillis()
            if (isRunning && !isPaused) {
                if (now - lastHeartbeatLogTime >= 8_000L) {
                    lastHeartbeatLogTime = now
                    publishLog("Boucle active (${currentStep.label})…")
                }
                try {
                    runScreenDrivenSteps()
                } catch (e: Exception) {
                    publishLog("Erreur boucle : ${e.message ?: "inconnue"}")
                }
            }
            handler.postDelayed(this, 500L)
        }
    }

    // ═════════════════════════════════════════════════════════════
    // 7. LIFECYCLE
    // ═════════════════════════════════════════════════════════════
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

    override fun onInterrupt() = publishLog("Service interrompu.")

    override fun onDestroy() {
        if (instance === this) instance = null
        handler.removeCallbacks(loopRunnable)
        super.onDestroy()
    }

    // ═════════════════════════════════════════════════════════════
    // 8. SYNC SESSION / PAUSE
    // ═════════════════════════════════════════════════════════════
    private fun syncSessionState() {
        val prefs = openBotPrefs(this)
        completedTasksCount = prefs.getInt("completed_tasks_count", completedTasksCount)

        val prefRunning = prefs.getBoolean("bot_running", false)
        val prefPaused = prefs.getBoolean("bot_paused", false)
        val sessionId = prefs.getLong("bot_session_id", 0L)

        if (!prefRunning) {
            if (isRunning || isPaused || lastActionTime != 0L) stopBot()
            return
        }

        if (sessionId != activeSessionId || !isRunning) {
            startSession(sessionId, prefPaused)
            return
        }

        if (prefPaused != isPaused) togglePause(prefPaused)
    }

    private fun stopBot() {
        isRunning = false
        isPaused = false
        currentStep = Step.SELECT_TASK
        stepEnteredAt = System.currentTimeMillis()
        lastScreenSignature = ""
        screenStableSince = 0L
        task.reset()
        syncFloatToScreen("IG Bot · Arrêté")
    }

    private fun startSession(sessionId: Long, startPaused: Boolean) {
        activeSessionId = sessionId
        isRunning = true
        isPaused = startPaused
        currentStep = Step.SELECT_TASK
        stepEnteredAt = System.currentTimeMillis()
        lastActionTime = 0L
        lastWaitingLogTime = 0L
        lastHeartbeatLogTime = 0L
        lastScreenSignature = ""
        screenStableSince = 0L
        skippedKeys.clear()
        task.reset()
        publishLog("Session #$sessionId démarrée (piloté par l'écran).")
        syncFloatToScreen(if (isPaused) "IG Bot · En pause" else currentStep.label)
    }

    private fun togglePause(paused: Boolean) {
        isPaused = paused
        if (paused) {
            syncFloatToScreen("IG Bot · En pause")
            publishLog("Bot mis en pause.")
        } else if (isRunning) {
            stepEnteredAt = System.currentTimeMillis()
            lastScreenSignature = ""
            screenStableSince = 0L
            syncFloatToScreen(currentStep.label)
            publishLog("Bot repris (${currentStep.label}).")
        }
    }
    // ═════════════════════════════════════════════════════════════
// 9. BOUCLE SCREEN-DRIVEN (avec observation avant action)
// ═════════════════════════════════════════════════════════════
private fun runScreenDrivenSteps() {
    if (!isRunning || isPaused) {
        if (isRunning && isPaused) syncFloatToScreen("IG Bot · En pause")
        return
    }

    val prefs = openBotPrefs(this)
    completedTasksCount = prefs.getInt("completed_tasks_count", completedTasksCount)

    val limits = Limits(
        daily     = prefs.getInt("daily_limit", 0),
        minDelay  = prefs.getInt("min_delay_sec", 2).coerceAtLeast(1),
        maxDelay  = prefs.getInt("max_delay_sec", 4),
        longEvery = prefs.getInt("long_pause_every", 40),
        speedMode = prefs.getString("speed_mode", "Normal") ?: "Normal"
    )

    if (limits.daily > 0 && completedTasksCount >= limits.daily) {
        isRunning = false
        prefs.edit().putBoolean("bot_running", false).commit()
        publishLog("Limite journalière atteinte (${limits.daily}).")
        syncFloatToScreen("Limite atteinte")
        return
    }

    if (limits.longEvery > 0 && completedTasksCount > 0 &&
        completedTasksCount % limits.longEvery == 0) {
        triggerLongPause(limits.longEvery)
        return
    }

    val root = findBestRootWindow() ?: return
    val pkg = (root.packageName?.toString() ?: "").lowercase()
    val onIg = pkg.contains("instagram")
    val onChrome = pkg.contains("chrome")

    if (!onChrome && !onIg) {
        syncFloatToScreen("Attente Chrome / IG…")
        logWaiting(System.currentTimeMillis(), "En veille : hors Chrome et Instagram ($pkg).")
        return
    }

    val now = System.currentTimeMillis()
    val snapshot = ScreenSnapshot.capture(root, onChrome, onIg)

    // ── OBSERVATION AVANT ACTION : l'écran doit être stable ──
    val signature = snapshot.joinedText
    if (signature != lastScreenSignature) {
        lastScreenSignature = signature
        screenStableSince = now
        // L'écran vient de changer → on attend avant d'agir
        syncFloatToScreen("Observation…")
        return
    }
    val screenStable = (now - screenStableSince) >= SCREEN_STABLE_MS

    // Après un changement d'étape, on laisse aussi un temps de stabilisation
    val stepSettled = (now - lastStepChangeAt) >= STEP_SETTLE_MS

    val observed = snapshot.detectStep(task)

    if (observed != currentStep) {
        setStep(observed)
        lastStepChangeAt = now
        return
    } else {
        syncFloatToScreen(currentStep.label)
    }

    if (onChrome && (currentStep == Step.CLICK_START || currentStep == Step.CLICK_IG_LINK)
        && Rules.isUnavailable(snapshot.joinedText)) {
        skipCurrentTask("tâche indisponible")
        return
    }

    if (!screenStable || !stepSettled) {
        // Écran encore en mouvement → on observe, on ne clique pas
        return
    }

    val delayMs = Rules.delayMsFor(limits.speedMode, limits.minDelay, limits.maxDelay)
    if (lastActionTime > 0L && (now - lastActionTime) < delayMs) return

    when (currentStep) {
        Step.SELECT_TASK     -> handleSelectTask(snapshot, now)
        Step.CLICK_START     -> handleStart(snapshot, now)
        Step.CLICK_IG_LINK   -> handleIgLink(snapshot, now)
        Step.FOLLOW_AND_BACK -> handleFollow(snapshot, now)
        Step.CLICK_VERIFY    -> handleVerify(snapshot, now, prefs)
        Step.CLICK_NEXT_TASK -> handleNext(snapshot, now, prefs)
    }
}

// ═════════════════════════════════════════════════════════════
// 10. HANDLERS DES 6 ÉTAPES
// ═════════════════════════════════════════════════════════════
private fun handleSelectTask(s: ScreenSnapshot, now: Long) {
    if (!s.onChrome) return
    val match = s.taskMatch
    if (match == null) {
        syncFloatToScreen("1/6 Aucune tâche IG")
        logWaiting(now, "1/6 : aucune tâche Instagram visible -> aucun clic.")
        return
    }
    val (label, node) = match
    val candidateKey = "1_task_${label.lowercase()}"
    if (isTaskSkipped(candidateKey)) {
        syncFloatToScreen("1/6 Tâche IG ignorée")
        return
    }
    val key = "${candidateKey}_${now / 2_000L}"
    if (!canClick(key, now)) return

    lastActionTime = now
    markClick(key, now)
    task.reset()
    task.lastClickedKey = candidateKey
    task.taskSelected = true
    task.isLike = Rules.LIKE_KEYWORDS.any { label.lowercase().contains(it) }

    val floatLabel = if (task.isLike) "1/6 Like IG" else "1/6 Tâche IG"
    clickRealButton(label, node, Step.SELECT_TASK, floatLabel)
    publishLog("1/6 : tâche IG '$label' cliquée.")
    lastScreenSignature = ""
    screenStableSince = 0L
}

private fun handleStart(s: ScreenSnapshot, now: Long) {
    if (!s.onChrome) return
    if (!task.taskSelected) {
        setStep(Step.SELECT_TASK)
        return
    }
    val match = s.startMatch
    if (match != null) {
        val (label, node) = match
        if (Rules.LIKE_KEYWORDS.any { s.joinedText.contains(it) }) {
            task.isLike = true
        }
        val key = "2_start_${now / 2_000L}"
        if (canClick(key, now)) {
            lastActionTime = now
            markClick(key, now)
            task.startClicked = true
            clickRealButton(label, node, Step.CLICK_START, "2/6 Commencer")
            publishLog("2/6 : '$label' cliqué.")
            lastScreenSignature = ""
            screenStableSince = 0L
        }
        return
    }
    if ((now - stepEnteredAt) > 6_000L) skipCurrentTask("pas de Commencer")
}

private fun handleIgLink(s: ScreenSnapshot, now: Long) {
    if (!s.onChrome) return
    if (!task.startClicked) {
        setStep(Step.CLICK_START)
        return
    }
    val match = s.linkMatch
    if (match != null) {
        val (label, node) = match
        val validLink = Rules.isInstagramLinkText(label.lowercase())
        val pageUnavailable = Rules.isUnavailable(s.joinedText)
        val isVerifyBtn = Rules.isVerifyText(label.lowercase())

        if (!validLink || pageUnavailable || isVerifyBtn) {
            publishLog("3/6 : lien IG ignoré (vérif préalable échouée).")
            syncFloatToScreen("3/6 Vérif. lien IG…")
            if ((now - stepEnteredAt) > 6_000L) skipCurrentTask("lien IG absent")
            return
        }

        val key = "3_ig_link_${now / 2_000L}"
        if (canClick(key, now)) {
            lastActionTime = now
            markClick(key, now)
            task.igLinkOpened = true
            task.igFollowDone = false
            task.igFollowAt = 0L
            task.returnedFromIg = false
            clickRealButton(label, node, Step.CLICK_IG_LINK, "3/6 Lien Insta")
            publishLog("3/6 : lien vers Instagram cliqué ('$label').")
            lastScreenSignature = ""
            screenStableSince = 0L
        }
        return
    }
    if ((now - stepEnteredAt) > 8_000L) skipCurrentTask("lien IG absent")
}

private fun handleFollow(s: ScreenSnapshot, now: Long) {
    if (!task.igLinkOpened) {
        setStep(Step.CLICK_IG_LINK)
        return
    }
    if (!s.onInstagram) {
        if ((now - stepEnteredAt) > 10_000L) {
            publishLog("4/6 : Instagram non ouvert -> retour 1/6.")
            skipCurrentTask("IG non ouvert")
        }
        return
    }

    if (!task.igFollowDone) {
        val match = s.followMatch
        if (match != null) {
            val (label, node) = match
            val key = "4_follow_${label.lowercase()}_${now / 2_000L}"
            if (canClick(key, now)) {
                lastActionTime = now
                markClick(key, now)
                task.igFollowDone = true
                task.igFollowAt = now
                clickRealButton(label, node, Step.FOLLOW_AND_BACK, "4/6 $label")
                publishLog("4/6 : '$label' cliqué dans Instagram.")
                lastScreenSignature = ""
                screenStableSince = 0L
            }
            return
        }

        if (Rules.FOLLOWED_LABELS.any { lbl ->
                s.texts.any { it.trim().lowercase() == lbl }
            }) {
            task.igFollowDone = true
            task.igFollowAt = now
            publishLog("4/6 : déjà suivi dans Instagram -> retour Chrome.")
            return
        }

        if ((now - stepEnteredAt) > 8_000L) {
            scheduleReturnToChrome(now, "4/6 : retour vers Chrome (timeout).")
        }
        return
    }

    if (!task.returnedFromIg && (now - task.igFollowAt) >= 2_000L) {
        scheduleReturnToChrome(now, "4/6 : retour vers Chrome après Follow.")
    }
}

private fun scheduleReturnToChrome(now: Long, logMsg: String) {
    task.returnedFromIg = true
    lastActionTime = now
    syncFloatToScreen("4/6 Retour Chrome")
    publishLog(logMsg)
    bringChromeToFront()
}

private fun handleVerify(s: ScreenSnapshot, now: Long, prefs: SharedPreferences) {
    if (!s.onChrome) return
    if (!task.igLinkOpened && !task.returnedFromIg && !task.igFollowDone) {
        setStep(Step.SELECT_TASK)
        return
    }

    if (task.verifySent) {
        // Le bouton Vérifier a disparu → vérification validée
        if (s.verifyMatch == null && (now - task.verifySentAt) > 1_500L) {
            task.verifyValidated = true
            completedTasksCount++
            prefs.edit().putInt("completed_tasks_count", completedTasksCount).commit()
            publishLog("5/6 : vérification validée (#$completedTasksCount).")
            setStep(Step.CLICK_NEXT_TASK)
            lastStepChangeAt = now
            return
        }
        if (s.nextMatch != null && task.verifyValidated) {
            setStep(Step.CLICK_NEXT_TASK)
            lastStepChangeAt = now
            return
        }
        if ((now - task.verifySentAt) > 6_000L) {
            task.verifySent = false
        } else {
            syncFloatToScreen("5/6 Vérification…")
            return
        }
    }

    val match = s.verifyMatch ?: return
    val (label, node) = match
    val key = "5_verify_${now / 2_000L}"
    if (!canClick(key, now)) return

    lastActionTime = now
    task.verifySent = true
    task.verifySentAt = now
    markClick(key, now)
    clickRealButton(label, node, Step.CLICK_VERIFY, "5/6 $label")
    publishLog("5/6 : bouton '$label' cliqué.")
    lastScreenSignature = ""
    screenStableSince = 0L
}

private fun handleNext(s: ScreenSnapshot, now: Long, prefs: SharedPreferences) {
    if (!s.onChrome) return

    // ⚠️ SÉCURITÉ : ne JAMAIS cliquer "Tâche suivante" bêtement.
    // On exige que la vérification de la tâche courante soit validée.
    if (!task.verifyValidated) {
        publishLog("6/6 : Tâche suivante ignorée (vérif. non validée).")
        syncFloatToScreen("6/6 Attente vérif…")
        return
    }

    val match = s.nextMatch ?: return
    val (label, node) = match
    val key = "6_next_${now / 2_000L}"
    if (!canClick(key, now)) return

    lastActionTime = now
    markClick(key, now)
    task.nextClicked = true
    clickRealButton(label, node, Step.CLICK_NEXT_TASK, "6/6 Tâche suivante")
    publishLog("6/6 : '$label' cliqué (#$completedTasksCount).")

    // Reset complet pour la tâche suivante
    task.reset()
    lastScreenSignature = ""
    screenStableSince = 0L
    setStep(Step.SELECT_TASK)
    lastStepChangeAt = now
}

// ═════════════════════════════════════════════════════════════
// 11. PAUSE LONGUE
// ═════════════════════════════════════════════════════════════
private fun triggerLongPause(every: Int) {
    val prefs = openBotPrefs(this)
    prefs.edit().putBoolean("bot_paused", true).commit()
    isPaused = true
    publishLog("Pause longue (45s) après $every tâches · Données conservées.")
    syncFloatToScreen("Pause longue 45s")
    handler.postDelayed({
        val p = openBotPrefs(this)
        if (p.getBoolean("bot_running", false)) {
            isRunning = true
            isPaused = false
            p.edit().putBoolean("bot_paused", false).commit()
            publishLog("Reprise de la boucle (${currentStep.label}).")
            lastScreenSignature = ""
            screenStableSince = 0L
            syncFloatToScreen(currentStep.label)
        }
    }, 45_000L)
}
    // ═════════════════════════════════════════════════════════════
    // 12. SNAPSHOT D'ÉCRAN (progression stricte)
    // ═════════════════════════════════════════════════════════════
    private class ScreenSnapshot(
        val root: AccessibilityNodeInfo,
        val onChrome: Boolean,
        val onInstagram: Boolean,
        val texts: List<String>,
        val joinedText: String,
        val taskMatch: Pair<String, AccessibilityNodeInfo>?,
        val startMatch: Pair<String, AccessibilityNodeInfo>?,
        val linkMatch: Pair<String, AccessibilityNodeInfo>?,
        val followMatch: Pair<String, AccessibilityNodeInfo>?,
        val verifyMatch: Pair<String, AccessibilityNodeInfo>?,
        val nextMatch: Pair<String, AccessibilityNodeInfo>?
    ) {
        fun detectStep(task: TaskState): Step {
            // Sur Instagram uniquement si le lien a été cliqué
            if (onInstagram) {
                return if (task.igLinkOpened) Step.FOLLOW_AND_BACK else Step.CLICK_IG_LINK
            }

            // 1. Pas encore sélectionné de tâche
            if (!task.taskSelected) return Step.SELECT_TASK

            // 2. Tâche sélectionnée mais Commencer pas encore cliqué
            if (!task.startClicked) {
                return if (startMatch != null) Step.CLICK_START
                else if (taskMatch != null) Step.SELECT_TASK
                else Step.CLICK_START
            }

            // 3. Commencer cliqué mais lien Insta pas encore ouvert
            if (!task.igLinkOpened && !task.returnedFromIg && !task.igFollowDone) {
                return Step.CLICK_IG_LINK
            }

            // 4. Lien ouvert mais pas encore de retour/follow
            if (task.igLinkOpened && !task.igFollowDone && !task.returnedFromIg) {
                return Step.FOLLOW_AND_BACK
            }

            // 5. Retour fait → Vérifier
            if (task.returnedFromIg || task.igFollowDone) {
                if (!task.verifySent && verifyMatch != null) return Step.CLICK_VERIFY
                if (task.verifySent && !task.verifyValidated) return Step.CLICK_VERIFY
                if (task.verifyValidated) return Step.CLICK_NEXT_TASK
                return Step.CLICK_VERIFY
            }

            return Step.SELECT_TASK
        }

        companion object {
            fun capture(
                root: AccessibilityNodeInfo,
                onChrome: Boolean,
                onIg: Boolean
            ): ScreenSnapshot {
                val svc = instance ?: error("Service non initialisé")
                val texts: List<String> = svc.collectAllTexts(root)
                val joined: String = texts.joinToString(" ").lowercase()
                val taskM   = if (onChrome) svc.findBestClickableButton(root, Step.SELECT_TASK) else null
                val startM  = if (onChrome) svc.findBestClickableButton(root, Step.CLICK_START) else null
                val linkM   = if (onChrome) svc.findBestClickableButton(root, Step.CLICK_IG_LINK) else null
                val verifyM = if (onChrome) svc.findBestClickableButton(root, Step.CLICK_VERIFY) else null
                val nextM   = if (onChrome) svc.findBestClickableButton(root, Step.CLICK_NEXT_TASK) else null
                val followM = if (onIg)     svc.findBestClickableButton(root, Step.FOLLOW_AND_BACK) else null
                return ScreenSnapshot(
                    root, onChrome, onIg, texts, joined,
                    taskM, startM, linkM, followM, verifyM, nextM
                )
            }
        }
    }

    // ═════════════════════════════════════════════════════════════
    // 13. RECHERCHE DU MEILLEUR BOUTON
    // ═════════════════════════════════════════════════════════════
    private fun findBestClickableButton(
        root: AccessibilityNodeInfo,
        step: Step
    ): Pair<String, AccessibilityNodeInfo>? {
        var bestLabel = ""
        var bestNode: AccessibilityNodeInfo? = null
        var bestScore = Int.MAX_VALUE

        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)

        while (queue.isNotEmpty()) {
            val node = queue.removeFirst()
            val text = getNodeText(node).trim()

            if (text.isNotEmpty() && Rules.textAllowedFor(step, text)) {
                val rect = Rect()
                node.getBoundsInScreen(rect)
                if (!rect.isEmpty && rect.width() > 4 && rect.height() > 4) {
                    val target = findClickableAncestor(node) ?: node
                    val tText = getNodeText(target).lowercase()
                    if (!Rules.isForbidden(tText) && !Rules.isUnavailable(tText)) {
                        val tRect = Rect()
                        target.getBoundsInScreen(tRect)
                        val area = if (!tRect.isEmpty) tRect.width() * tRect.height()
                                   else rect.width() * rect.height()
                        val penalty = if (target.isClickable) 0 else 10_000_000
                        val score = area + penalty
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

        return bestNode?.let { bestLabel to it }
    }

    private fun findClickableAncestor(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        var cur: AccessibilityNodeInfo? = node.parent
        var depth = 0
        while (cur != null && depth < 5) {
            val curText = getNodeText(cur).lowercase()
            if (!Rules.isForbidden(curText) && !Rules.isUnavailable(curText) &&
                !hasForbiddenOrUnavailableDescendant(cur) && cur.isClickable) {
                return cur
            }
            cur = cur.parent
            depth++
        }
        return null
    }

    private fun hasForbiddenOrUnavailableDescendant(node: AccessibilityNodeInfo): Boolean {
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(node)
        while (queue.isNotEmpty()) {
            val cur = queue.removeFirst()
            val t = getNodeText(cur).lowercase()
            if (Rules.isForbidden(t) || Rules.isUnavailable(t)) return true
            for (i in 0 until cur.childCount) {
                cur.getChild(i)?.let { queue.add(it) }
            }
        }
        return false
    }

    // ═════════════════════════════════════════════════════════════
    // 14. CLIC RÉEL
    // ═════════════════════════════════════════════════════════════
    private fun clickRealButton(
        label: String,
        node: AccessibilityNodeInfo,
        step: Step,
        floatLabel: String
    ) {
        if (!isRunning || isPaused) return
        if (!Rules.textAllowedFor(step, label)) return
        if (Rules.isForbidden(getNodeText(node)) ||
            Rules.isUnavailable(getNodeText(node).lowercase())) return

        val rect = Rect()
        node.getBoundsInScreen(rect)
        if (rect.isEmpty) return

        val x = rect.centerX()
        val y = rect.centerY()
        updateFloat(floatLabel, x, y, true)

        if (node.isClickable) node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        if (x > 0 && y > 0) {
            val path = Path().apply { moveTo(x.toFloat(), y.toFloat()) }
            val gesture = GestureDescription.Builder()
                .addStroke(GestureDescription.StrokeDescription(path, 0L, 45L))
                .build()
            dispatchGesture(gesture, null, null)
        }
    }

    // ═════════════════════════════════════════════════════════════
    // 15. MENU FLOTTANT
    // ═════════════════════════════════════════════════════════════
    private fun syncFloatToScreen(label: String) {
        if (label == lastFloatLabel) return
        lastFloatLabel = label
        lastFloatX = -1
        lastFloatY = -1
        FloatingOverlayService.pushUpdate(this, label, -1, -1, false)
    }

    private fun updateFloat(text: String, x: Int, y: Int, showCursor: Boolean) {
        if (!showCursor && text == lastFloatLabel && x == lastFloatX && y == lastFloatY) {
            return
        }
        lastFloatLabel = text
        lastFloatX = x
        lastFloatY = y
        FloatingOverlayService.pushUpdate(this, text, x, y, showCursor)
    }

    // ═════════════════════════════════════════════════════════════
    // 16. HELPERS
    // ═════════════════════════════════════════════════════════════
    private fun setStep(next: Step) {
        if (currentStep != next) {
            currentStep = next
            stepEnteredAt = System.currentTimeMillis()
            syncFloatToScreen(next.label)
        }
    }

    private fun skipCurrentTask(reason: String) {
        if (task.lastClickedKey.isNotEmpty()) {
            addSkip("${task.lastClickedKey}_$reason")
        }
        publishLog("Tâche ignorée ($reason) -> retour recherche tâche IG.")
        task.reset()
        lastScreenSignature = ""
        screenStableSince = 0L
        setStep(Step.SELECT_TASK)
    }

    private fun isTaskSkipped(candidateKey: String): Boolean =
        skippedKeys.any { it.startsWith(candidateKey) }

    private fun addSkip(key: String) {
        if (skippedKeys.size >= 50) skippedKeys.removeFirst()
        skippedKeys.addLast(key)
    }

    private fun canClick(key: String, now: Long): Boolean =
        key != task.lastClickedKey || (now - task.lastClickedAt) > 1_500L

    private fun markClick(key: String, now: Long) {
        task.lastClickedKey = key
        task.lastClickedAt = now
    }

    private fun logWaiting(now: Long, message: String) {
        if (now - lastWaitingLogTime > 7_000L) {
            lastWaitingLogTime = now
            publishLog(message)
        }
    }

    private fun getNodeText(node: AccessibilityNodeInfo): String =
        (node.text?.toString() ?: node.contentDescription?.toString() ?: "").trim()

    private fun collectAllTexts(root: AccessibilityNodeInfo): List<String> {
        val result = mutableListOf<String>()
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        while (queue.isNotEmpty()) {
            val node = queue.removeFirst()
            getNodeText(node).takeIf { it.isNotEmpty() }?.let { result.add(it) }
            for (i in 0 until node.childCount) {
                node.getChild(i)?.let { queue.add(it) }
            }
        }
        return result
    }

    private fun findBestRootWindow(): AccessibilityNodeInfo? {
        val active = rootInActiveWindow
        if (active != null && active.childCount > 0) return active

        val wins = try { windows } catch (_: Exception) { null }
        if (wins != null) {
            for (win in wins) {
                val root = win.root ?: continue
                if (root.childCount == 0) continue
                val pkg = (root.packageName?.toString() ?: "").lowercase()
                if (pkg != packageName.lowercase()) return root
            }
            for (win in wins) {
                val root = win.root ?: continue
                if (root.childCount > 0) return root
            }
        }
        return active
    }

    private fun bringChromeToFront() {
        if (!isRunning || isPaused) return
        try {
            val intent = packageManager.getLaunchIntentForPackage(CHROME_PACKAGE)
            if (intent != null) {
                intent.addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_SINGLE_TOP or
                        Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
                )
                startActivity(intent)
                return
            }
        } catch (_: Exception) { /* fallthrough */ }
        performGlobalAction(GLOBAL_ACTION_BACK)
    }

    private fun publishLog(message: String) {
        BotLogStore.add(message)
        val intent = Intent(ACTION_LOG).apply {
            setPackage(packageName)
            putExtra(EXTRA_LOG_MSG, message)
        }
        sendBroadcast(intent)
    }

    // ═════════════════════════════════════════════════════════════
    // 17. DATA CLASS UTILITAIRE
    // ═════════════════════════════════════════════════════════════
    private data class Limits(
        val daily: Int,
        val minDelay: Int,
        val maxDelay: Int,
        val longEvery: Int,
        val speedMode: String
    )
}
