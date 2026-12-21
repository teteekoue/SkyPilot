package com.example.agent

import android.content.Context
import android.os.Build
import android.provider.Settings
import com.example.data.db.AgentStepEntity
import com.example.data.db.ModelProfileEntity
import com.example.data.model.AgentActionCommand
import com.example.data.prefs.AgentSettings
import com.example.data.repository.SkyPilotRepository
import com.example.service.ActiveAgentRole
import com.example.service.AgentRunStatus
import com.example.service.AgentRuntimeBridge
import com.example.service.AnnotationStyle
import com.example.service.CursorCommand
import com.example.service.FloatingAgentService
import com.example.service.LiveStepLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

class AgentLoopEngine(
    private val context: Context,
    private val repository: SkyPilotRepository,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var activeJob: Job? = null
    private var demoJob: Job? = null

    @Volatile
    private var paused: Boolean = false

    data class ResolvedHarnessRole(
        val profile: ModelProfileEntity,
        val modelName: String,
        val apiKey: String,
    )

    suspend fun startTaskWithSettings(
        goal: String,
        fallbackProfile: ModelProfileEntity?,
        settings: AgentSettings,
    ): String? {
        if (!settings.harnessEnabled) {
            val active = fallbackProfile ?: return "Ajoutez et activez d'abord un modèle dans l'onglet Modèles."
            return startTask(goal, active, settings)
        }
        val plannerProfile = repository.getProfileById(settings.plannerProfileId) ?: fallbackProfile
            ?: return "Configurez le modèle Planificateur dans l'onglet Modèles."
        val decisionProfile = repository.getProfileById(settings.decisionProfileId) ?: plannerProfile
        val plannerModel = settings.plannerModel.ifBlank { plannerProfile.selectedModel }
        val decisionModel = settings.decisionModel.ifBlank { decisionProfile.selectedModel }
        val plannerRole = ResolvedHarnessRole(
            profile = plannerProfile,
            modelName = plannerModel,
            apiKey = repository.getApiKey(plannerProfile.id),
        )
        val decisionRole = ResolvedHarnessRole(
            profile = decisionProfile,
            modelName = decisionModel,
            apiKey = repository.getApiKey(decisionProfile.id),
        )
        return startTask(
            goal = goal,
            profile = plannerProfile,
            settings = settings,
            plannerRole = plannerRole,
            decisionRole = decisionRole,
        )
    }

    fun startTask(
        goal: String,
        profile: ModelProfileEntity,
        settings: AgentSettings,
        plannerRole: ResolvedHarnessRole? = null,
        decisionRole: ResolvedHarnessRole? = null,
    ): String? {
        val cleanGoal = goal.trim()
        if (cleanGoal.isEmpty()) return "Décrivez d'abord une tâche pour l'agent."

        if (!Settings.canDrawOverlays(context)) {
            return "Activez la permission de superposition pour afficher la bulle et le curseur."
        }
        val a11y = AgentRuntimeBridge.getAccessibilityService()
        if (a11y == null) {
            val err = "Activez le service d'accessibilité SkyPilot dans les réglages Android."
            if (AgentRuntimeBridge.state.value.isOverlayActive) {
                AgentRuntimeBridge.setStatus(AgentRunStatus.ERROR, thought = err, phaseLabel = "Accessibilité requise", error = err)
            }
            return err
        }

        val resolvedPlanner = plannerRole ?: ResolvedHarnessRole(
            profile = profile,
            modelName = profile.selectedModel,
            apiKey = repository.getApiKey(profile.id),
        )
        val resolvedDecision = decisionRole ?: resolvedPlanner
        val useHarnessRoles = settings.harnessEnabled && plannerRole != null && decisionRole != null

        if (resolvedPlanner.modelName.isBlank()) {
            val err = "Sélectionnez un modèle Planificateur dans l'onglet Modèles."
            if (AgentRuntimeBridge.state.value.isOverlayActive) {
                AgentRuntimeBridge.setStatus(AgentRunStatus.ERROR, thought = err, phaseLabel = "Modèle manquant", error = err)
            }
            return err
        }
        if (resolvedPlanner.profile.presetId != "ollama" && resolvedPlanner.apiKey.isBlank()) {
            val err = "Ajoutez une clé API pour « ${resolvedPlanner.profile.name} » dans l'onglet Modèles."
            if (AgentRuntimeBridge.state.value.isOverlayActive) {
                AgentRuntimeBridge.setStatus(AgentRunStatus.ERROR, thought = err, phaseLabel = "Clé API manquante", error = err)
            }
            return err
        }
        if (useHarnessRoles && resolvedDecision.profile.presetId != "ollama" && resolvedDecision.apiKey.isBlank()) {
            val err = "Ajoutez une clé API pour le décideur « ${resolvedDecision.profile.name} » dans l'onglet Modèles."
            if (AgentRuntimeBridge.state.value.isOverlayActive) {
                AgentRuntimeBridge.setStatus(AgentRunStatus.ERROR, thought = err, phaseLabel = "Clé API manquante", error = err)
            }
            return err
        }

        stopCurrent()
        paused = false
        FloatingAgentService.start(context)
        AgentRuntimeBridge.beginSession(
            goal = cleanGoal,
            modelName = resolvedPlanner.modelName,
            maxSteps = settings.maxStepsPerTask,
        )

        val sessionModelLabel = if (useHarnessRoles) {
            val pShort = resolvedPlanner.modelName.substringAfterLast('/')
            val dShort = resolvedDecision.modelName.substringAfterLast('/')
            if (pShort == dShort) pShort else "$pShort → $dShort"
        } else {
            resolvedPlanner.modelName
        }

        activeJob = scope.launch {
            val sessionId = repository.createSession(
                prompt = cleanGoal,
                modelName = sessionModelLabel,
                providerName = if (useHarnessRoles) "Harness 3 rôles" else resolvedPlanner.profile.name,
            )
            val historyLines = mutableListOf<String>()
            var executedSteps = 0
            var skipNextScreenshot = false
            var activeSubGoal = ""
            var forcePlannerNext = true
            var consecutiveFailures = 0
            var escalationReason: String? = null

            try {
                delay(if (settings.autoMinimizeOnLaunch) 400L else 100L)

                while (executedSteps < settings.maxStepsPerTask) {
                    while (paused) {
                        AgentRuntimeBridge.setActiveRole(ActiveAgentRole.IDLE)
                        AgentRuntimeBridge.setStatus(
                            AgentRunStatus.PAUSED,
                            thought = "Agent en pause — reprenez depuis la bulle.",
                            phaseLabel = "En pause",
                        )
                        delay(180L)
                    }

                    val stepIndex = executedSteps + 1
                    val steering = AgentRuntimeBridge.consumeSteeringNote()
                    if (!steering.isNullOrBlank()) {
                        forcePlannerNext = true
                        escalationReason = "Nouvelle instruction utilisateur en direct."
                    }

                    val usePlannerThisTurn = !useHarnessRoles ||
                        forcePlannerNext ||
                        consecutiveFailures >= 2 ||
                        activeSubGoal.isBlank()

                    val turnRole = if (usePlannerThisTurn) resolvedPlanner else resolvedDecision
                    val roleTag = when {
                        !useHarnessRoles -> "SINGLE"
                        usePlannerThisTurn -> "PLANNER"
                        else -> "DECISION"
                    }
                    val visualRole = if (usePlannerThisTurn) ActiveAgentRole.PLANNING else ActiveAgentRole.DECIDING
                    val roleShortPrefix = when (roleTag) {
                        "PLANNER" -> "Plan"
                        "DECISION" -> "Déc."
                        else -> ""
                    }
                    val shortModel = turnRole.modelName.substringAfterLast('/').take(18)
                    val displayModel = if (roleShortPrefix.isNotEmpty()) "$roleShortPrefix · $shortModel" else shortModel

                    forcePlannerNext = false
                    val reasonForTurn = if (usePlannerThisTurn) escalationReason else null
                    if (usePlannerThisTurn) escalationReason = null

                    val includeApps = shouldIncludeAppsList(stepIndex, cleanGoal, steering)
                    val isDrawingGoal = isDrawingRequest("$cleanGoal ${steering.orEmpty()} $activeSubGoal")
                    val minTokens = when {
                        isDrawingGoal -> 2048
                        roleTag == "DECISION" -> 1024
                        else -> 1536
                    }
                    val effectiveMaxTokens = maxOf(turnRole.profile.maxTokens, minTokens).coerceAtMost(4096)

                    AgentRuntimeBridge.setActiveRole(visualRole, modelName = turnRole.modelName)
                    if (!skipNextScreenshot) {
                        AgentRuntimeBridge.setStatus(
                            AgentRunStatus.THINKING,
                            thought = "Observation de l'écran (étape $stepIndex/${settings.maxStepsPerTask})…",
                            phaseLabel = if (roleShortPrefix.isNotEmpty()) "$roleShortPrefix · écran…" else "Observation écran…",
                        )
                    }

                    val serviceNow = AgentRuntimeBridge.getAccessibilityService() ?: a11y
                    val snapshot = serviceNow.captureSnapshot(
                        includeScreenshot = !skipNextScreenshot && turnRole.profile.supportsVision && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R,
                        includeInstalledApps = includeApps,
                    )
                    skipNextScreenshot = false

                    AgentRuntimeBridge.setStatus(
                        AgentRunStatus.THINKING,
                        thought = if (roleTag == "DECISION" && activeSubGoal.isNotBlank()) {
                            "Sous-étape : $activeSubGoal"
                        } else {
                            "Flux SSE vers $displayModel…"
                        },
                        phaseLabel = "$displayModel · 0s",
                    )

                    val tickerJob = launch {
                        var elapsed = 0
                        while (true) {
                            delay(1000L)
                            elapsed += 1
                            AgentRuntimeBridge.setThinkingElapsed(elapsed, displayModel)
                        }
                    }

                    var streamingStarted = false
                    val commandResult = try {
                        repository.apiClient.requestNextAction(
                            baseUrl = turnRole.profile.baseUrl,
                            apiKey = turnRole.apiKey,
                            model = turnRole.modelName,
                            userGoal = cleanGoal,
                            snapshot = snapshot,
                            recentHistory = historyLines,
                            steeringNote = steering,
                            supportsVision = turnRole.profile.supportsVision,
                            includeUiHierarchy = settings.includeUiHierarchy,
                            temperature = if (roleTag == "DECISION") minOf(turnRole.profile.temperature, 0.25f) else turnRole.profile.temperature,
                            maxTokens = effectiveMaxTokens,
                            systemPromptAddon = turnRole.profile.systemPromptAddon,
                            includeInstalledApps = includeApps,
                            agentRole = roleTag,
                            activeSubGoal = activeSubGoal.takeIf { it.isNotBlank() },
                            escalationReason = reasonForTurn,
                            onStreamingThought = { partialThought ->
                                if (!streamingStarted) {
                                    streamingStarted = true
                                    tickerJob.cancel()
                                }
                                AgentRuntimeBridge.updateStreamingThought(partialThought, displayModel)
                            },
                            onLatencyMeasured = { latencyMs ->
                                AgentRuntimeBridge.setLastLatencyMs(latencyMs)
                            },
                        )
                    } finally {
                        tickerJob.cancel()
                    }

                    val command = commandResult.getOrElse { error ->
                        val msg = error.message ?: "Erreur réseau ou format de réponse."
                        AgentRuntimeBridge.setActiveRole(ActiveAgentRole.IDLE)
                        AgentRuntimeBridge.setStatus(
                            AgentRunStatus.ERROR,
                            thought = msg,
                            phaseLabel = "Erreur $displayModel",
                            error = msg,
                        )
                        AgentRuntimeBridge.emitCursorCommand(CursorCommand.HideCursor)
                        repository.finishSession(sessionId, "ERROR", executedSteps, msg)
                        return@launch
                    }

                    if (!command.subGoal.isNullOrBlank()) {
                        activeSubGoal = command.subGoal.trim()
                        AgentRuntimeBridge.setActiveSubGoal(activeSubGoal)
                    }
                    if (settings.voiceTtsEnabled && !command.spokenReply.isNullOrBlank()) {
                        AgentRuntimeBridge.onSpeakFeedback?.invoke(command.spokenReply.trim())
                    }

                    // Decision model asks Planner to take over cleanly
                    if (useHarnessRoles && roleTag == "DECISION" && command.escalate) {
                        escalationReason = command.thought.ifBlank { "Écran inattendu ou tâche complexe." }
                        forcePlannerNext = true
                        consecutiveFailures = 0
                        historyLines.add("Escalade vers Planificateur : $escalationReason")
                        AgentRuntimeBridge.appendLog(
                            LiveStepLog(stepIndex, escalationReason, "escalate", "Escalade → Plan", "-", true)
                        )
                        delay(80L)
                        continue
                    }

                    executedSteps = stepIndex
                    val label = command.label?.takeIf { it.isNotBlank() } ?: when (command.normalizedAction) {
                        "open_app" -> "Ouvrir ${command.text.orEmpty()}"
                        "draw_path", "draw", "draw_strokes", "stroke" -> "Dessin (${command.effectiveStrokes().size} trait(s))"
                        "rapid_tap", "burst_tap", "multi_tap", "cps_tap", "spam_tap" -> "Rafale clics"
                        else -> command.normalizedAction
                    }
                    AgentRuntimeBridge.setStepProgress(stepIndex, command.thought, label)

                    if (settings.requireConfirmationForSensitive && command.requiresConfirmation) {
                        val approved = AgentRuntimeBridge.requestUserConfirmation(
                            label = label,
                            reason = command.confirmationReason.orEmpty(),
                            action = command.normalizedAction,
                        )
                        if (!approved) {
                            historyLines.add("Étape $stepIndex refusée par l'utilisateur: $label")
                            AgentRuntimeBridge.appendLog(
                                LiveStepLog(stepIndex, command.thought, command.normalizedAction, "Refusé : $label", "-", false)
                            )
                            repository.recordStep(
                                AgentStepEntity(
                                    sessionId = sessionId,
                                    stepIndex = stepIndex,
                                    thought = command.thought,
                                    actionType = command.normalizedAction,
                                    label = "Refusé : $label",
                                    x = command.x,
                                    y = command.y,
                                    endX = command.endX,
                                    endY = command.endY,
                                    textPayload = command.text,
                                    success = false,
                                    errorMessage = "Refusé par l'utilisateur",
                                )
                            )
                            forcePlannerNext = true
                            continue
                        }
                    }

                    when (command.normalizedAction) {
                        "done" -> {
                            AgentRuntimeBridge.emitCursorCommand(CursorCommand.ClearAnnotation)
                            AgentRuntimeBridge.emitCursorCommand(CursorCommand.HideCursor)
                            val summary = command.thought.ifBlank { "Tâche terminée." }
                            AgentRuntimeBridge.appendLog(
                                LiveStepLog(stepIndex, summary, "done", label, "-", true)
                            )
                            repository.recordStep(
                                AgentStepEntity(
                                    sessionId = sessionId,
                                    stepIndex = stepIndex,
                                    thought = summary,
                                    actionType = "done",
                                    label = label,
                                    x = null, y = null, endX = null, endY = null, textPayload = null,
                                    success = true,
                                )
                            )
                            AgentRuntimeBridge.setActiveRole(ActiveAgentRole.IDLE, subGoal = "")
                            AgentRuntimeBridge.setStatus(
                                AgentRunStatus.DONE,
                                thought = summary,
                                actionLabel = "Terminé",
                                phaseLabel = "Terminé ✓",
                            )
                            if (settings.voiceTtsEnabled && command.spokenReply.isNullOrBlank()) {
                                AgentRuntimeBridge.onSpeakFeedback?.invoke("Tâche terminée.")
                            }
                            repository.finishSession(sessionId, "DONE", executedSteps, summary)
                            return@launch
                        }
                        "fail" -> {
                            AgentRuntimeBridge.emitCursorCommand(CursorCommand.HideCursor)
                            val msg = command.thought.ifBlank { "L'agent n'a pas pu accomplir la tâche." }
                            AgentRuntimeBridge.appendLog(
                                LiveStepLog(stepIndex, msg, "fail", label, "-", false)
                            )
                            AgentRuntimeBridge.setActiveRole(ActiveAgentRole.IDLE, subGoal = "")
                            AgentRuntimeBridge.setStatus(
                                AgentRunStatus.ERROR,
                                thought = msg,
                                phaseLabel = "Impossible",
                                error = msg,
                            )
                            repository.finishSession(sessionId, "ERROR", executedSteps, msg)
                            return@launch
                        }
                    }

                    AgentRuntimeBridge.setActiveRole(ActiveAgentRole.ACTING)
                    AgentRuntimeBridge.setStatus(
                        AgentRunStatus.ACTING,
                        thought = command.thought,
                        actionLabel = label,
                        phaseLabel = label,
                    )

                    val batch = command.actions?.takeIf { it.isNotEmpty() }?.take(8)
                    if (batch != null) {
                        var batchTerminated = false
                        var batchOk = true
                        for ((idx, subCmd) in batch.withIndex()) {
                            val subLabel = subCmd.label?.takeIf { it.isNotBlank() } ?: subCmd.normalizedAction
                            if (subCmd.normalizedAction == "done") {
                                AgentRuntimeBridge.emitCursorCommand(CursorCommand.ClearAnnotation)
                                AgentRuntimeBridge.emitCursorCommand(CursorCommand.HideCursor)
                                val summary = subCmd.thought.ifBlank { command.thought }.ifBlank { "Tâche terminée." }
                                AgentRuntimeBridge.setActiveRole(ActiveAgentRole.IDLE, subGoal = "")
                                AgentRuntimeBridge.setStatus(AgentRunStatus.DONE, thought = summary, actionLabel = "Terminé", phaseLabel = "Terminé ✓")
                                repository.finishSession(sessionId, "DONE", executedSteps, summary)
                                return@launch
                            }
                            if (subCmd.normalizedAction == "fail") {
                                val msg = subCmd.thought.ifBlank { command.thought }.ifBlank { "Impossible de poursuivre." }
                                AgentRuntimeBridge.setActiveRole(ActiveAgentRole.IDLE, subGoal = "")
                                AgentRuntimeBridge.setStatus(AgentRunStatus.ERROR, thought = msg, phaseLabel = "Impossible", error = msg)
                                repository.finishSession(sessionId, "ERROR", executedSteps, msg)
                                return@launch
                            }
                            if (settings.requireConfirmationForSensitive && subCmd.requiresConfirmation) {
                                val approved = AgentRuntimeBridge.requestUserConfirmation(
                                    label = subLabel,
                                    reason = subCmd.confirmationReason.orEmpty(),
                                    action = subCmd.normalizedAction,
                                )
                                if (!approved) {
                                    historyLines.add("Sous-action refusée : $subLabel")
                                    batchTerminated = true
                                    batchOk = false
                                    break
                                }
                            }
                            val (ok, coordsText) = executeCommand(
                                command = subCmd,
                                screenW = snapshot.widthPx,
                                screenH = snapshot.heightPx,
                            )
                            if (!ok) batchOk = false
                            historyLines.add("Lot $stepIndex.${idx + 1}: ${subCmd.normalizedAction} ($subLabel) -> ${if (ok) "ok" else "échec"}")
                            AgentRuntimeBridge.appendLog(
                                LiveStepLog(stepIndex, subCmd.thought.ifBlank { command.thought }, subCmd.normalizedAction, subLabel, coordsText, ok)
                            )
                            repository.recordStep(
                                AgentStepEntity(
                                    sessionId = sessionId,
                                    stepIndex = stepIndex,
                                    thought = subCmd.thought.ifBlank { command.thought },
                                    actionType = subCmd.normalizedAction,
                                    label = subLabel,
                                    x = subCmd.x,
                                    y = subCmd.y,
                                    endX = subCmd.endX,
                                    endY = subCmd.endY,
                                    textPayload = subCmd.text,
                                    success = ok,
                                    errorMessage = if (ok) null else "Action non exécutée",
                                )
                            )
                            if (subCmd.skipScreenshot) skipNextScreenshot = true
                            if (!ok || idx == batch.lastIndex) break
                            if (awaitStepDelayOrSteering(65L)) {
                                batchTerminated = true
                                break
                            }
                        }
                        consecutiveFailures = if (batchOk) 0 else consecutiveFailures + 1
                        if (consecutiveFailures >= 2) escalationReason = "2 échecs d'exécution consécutifs."
                        if (!batchTerminated) {
                            awaitStepDelayOrSteering(settings.stepDelayMs.toLong())
                        }
                    } else {
                        val (ok, coordsText) = executeCommand(
                            command = command,
                            screenW = snapshot.widthPx,
                            screenH = snapshot.heightPx,
                        )
                        consecutiveFailures = if (ok) 0 else consecutiveFailures + 1
                        if (consecutiveFailures >= 2) escalationReason = "2 échecs consécutifs sur « $label »."
                        skipNextScreenshot = command.skipScreenshot
                        historyLines.add("Étape $stepIndex ($roleTag): ${command.normalizedAction} ($label) -> ${if (ok) "ok" else "échec"} ($coordsText)")
                        AgentRuntimeBridge.appendLog(
                            LiveStepLog(stepIndex, command.thought, command.normalizedAction, label, coordsText, ok)
                        )
                        repository.recordStep(
                            AgentStepEntity(
                                sessionId = sessionId,
                                stepIndex = stepIndex,
                                thought = command.thought,
                                actionType = command.normalizedAction,
                                label = label,
                                x = command.x,
                                y = command.y,
                                endX = command.endX,
                                endY = command.endY,
                                textPayload = command.text,
                                success = ok,
                                errorMessage = if (ok) null else "Action non exécutée",
                            )
                        )
                        val postDelay = when (command.normalizedAction) {
                            "rapid_tap", "burst_tap", "multi_tap", "cps_tap", "spam_tap" -> 60L
                            "draw_path", "draw", "draw_strokes", "stroke" -> 120L
                            else -> settings.stepDelayMs.toLong()
                        }
                        awaitStepDelayOrSteering(postDelay)
                    }
                }

                val limitMsg = "Nombre maximal d'étapes atteint (${settings.maxStepsPerTask})."
                AgentRuntimeBridge.emitCursorCommand(CursorCommand.HideCursor)
                AgentRuntimeBridge.setActiveRole(ActiveAgentRole.IDLE, subGoal = "")
                AgentRuntimeBridge.setStatus(AgentRunStatus.STOPPED, thought = limitMsg, phaseLabel = "Limite atteinte")
                repository.finishSession(sessionId, "STOPPED", executedSteps, limitMsg)
            } catch (_: CancellationException) {
                AgentRuntimeBridge.emitCursorCommand(CursorCommand.ClearAnnotation)
                AgentRuntimeBridge.emitCursorCommand(CursorCommand.HideCursor)
                AgentRuntimeBridge.setActiveRole(ActiveAgentRole.IDLE, subGoal = "")
                AgentRuntimeBridge.setStatus(AgentRunStatus.STOPPED, thought = "Agent arrêté par l'utilisateur.", phaseLabel = "Arrêté")
                repository.finishSession(sessionId, "STOPPED", executedSteps, "Arrêt d'urgence")
            } catch (t: Throwable) {
                val msg = t.message ?: "Erreur inattendue."
                AgentRuntimeBridge.emitCursorCommand(CursorCommand.HideCursor)
                AgentRuntimeBridge.setActiveRole(ActiveAgentRole.IDLE, subGoal = "")
                AgentRuntimeBridge.setStatus(AgentRunStatus.ERROR, thought = msg, phaseLabel = "Erreur", error = msg)
                repository.finishSession(sessionId, "ERROR", executedSteps, msg)
            }
        }
        return null
    }

    private fun shouldIncludeAppsList(stepIndex: Int, goal: String, steering: String?): Boolean {
        if (stepIndex == 1) return true
        val combined = "$goal ${steering.orEmpty()}".lowercase()
        return combined.contains("ouvr") ||
            combined.contains("lanc") ||
            combined.contains("open") ||
            combined.contains("app") ||
            combined.contains("application")
    }

    private fun isDrawingRequest(text: String): Boolean {
        val lower = text.lowercase()
        return lower.contains("dessin") ||
            lower.contains("draw") ||
            lower.contains("kleki") ||
            lower.contains("kekki") ||
            lower.contains("croquis") ||
            lower.contains("paint") ||
            lower.contains("signature") ||
            lower.contains("trace") ||
            lower.contains("toile")
    }

    /**
     * Waits up to [delayMs], returning immediately as soon as a new live voice/text
     * steering instruction arrives.
     */
    private suspend fun awaitStepDelayOrSteering(delayMs: Long): Boolean {
        if (delayMs <= 0L) return !AgentRuntimeBridge.steeringNote.value.isNullOrBlank()
        if (!AgentRuntimeBridge.steeringNote.value.isNullOrBlank()) return true
        val woke = withTimeoutOrNull(delayMs) {
            AgentRuntimeBridge.steeringWake.first()
            true
        }
        return woke == true
    }

    private fun parseAnnotationStyle(raw: String): AnnotationStyle = when (raw) {
        "circle", "cercle" -> AnnotationStyle.CIRCLE
        "arrow", "fleche", "flèche" -> AnnotationStyle.ARROW
        "label", "note", "etiquette" -> AnnotationStyle.LABEL
        else -> AnnotationStyle.BOX
    }

    private suspend fun executeCommand(
        command: AgentActionCommand,
        screenW: Int,
        screenH: Int,
    ): Pair<Boolean, String> {
        val service = AgentRuntimeBridge.getAccessibilityService() ?: return false to "-"
        val label = command.label?.takeIf { it.isNotBlank() } ?: command.normalizedAction
        val xNorm = (command.x ?: 500).coerceIn(0, 1000)
        val yNorm = (command.y ?: 500).coerceIn(0, 1000)
        val xPx = (xNorm / 1000f) * screenW
        val yPx = (yNorm / 1000f) * screenH

        return when (command.normalizedAction) {
            "open_app" -> {
                val appName = command.text.orEmpty().ifBlank { label }
                AgentRuntimeBridge.emitCursorCommand(
                    CursorCommand.MoveAndTap(screenW * 0.5f, screenH * 0.45f, "Ouvrir $appName")
                )
                val ok = service.launchAppByName(appName)
                awaitStepDelayOrSteering(480L)
                AgentRuntimeBridge.emitCursorCommand(CursorCommand.HideCursor)
                ok to if (ok) "APP:$appName" else "INTROUVABLE"
            }
            "tap" -> {
                val tapCount = (command.count ?: 1).coerceIn(1, 500)
                if (tapCount > 1) {
                    val startedAt = System.currentTimeMillis()
                    AgentRuntimeBridge.emitCursorCommand(CursorCommand.RapidTap(xPx, yPx, tapCount, "Rafale x$tapCount"))
                    val done = service.performRapidTap(
                        xPx = xPx,
                        yPx = yPx,
                        targetCount = tapCount,
                        durationMs = command.durationMs?.toLong(),
                        intervalMs = command.intervalMs?.toLong(),
                        onBatchProgress = { clicks ->
                            val sec = ((System.currentTimeMillis() - startedAt) / 1000f).coerceAtLeast(0.1f)
                            val cps = clicks / sec
                            AgentRuntimeBridge.setStatus(
                                AgentRunStatus.ACTING,
                                thought = "$clicks clics exécutés (${String.format("%.1f", cps)} CPS)",
                                actionLabel = "Rafale $clicks",
                                phaseLabel = String.format("⚡ %.1f CPS · %d", cps, clicks),
                            )
                        },
                    )
                    (done > 0) to "$done clics"
                } else {
                    AgentRuntimeBridge.emitCursorCommand(CursorCommand.MoveAndTap(xPx, yPx, label))
                    delay(40L)
                    service.performTap(xPx, yPx) to "$xNorm, $yNorm"
                }
            }
            "rapid_tap", "burst_tap", "multi_tap", "cps_tap", "spam_tap" -> {
                val startedAt = System.currentTimeMillis()
                val targetDur = command.durationMs?.toLong() ?: if (command.count == null) 5000L else null
                val targetCount = command.count?.coerceIn(1, 500)
                AgentRuntimeBridge.emitCursorCommand(
                    CursorCommand.RapidTap(xPx, yPx, targetCount ?: 100, label)
                )
                val done = service.performRapidTap(
                    xPx = xPx,
                    yPx = yPx,
                    targetCount = targetCount,
                    durationMs = targetDur,
                    intervalMs = command.intervalMs?.toLong() ?: 38L,
                    onBatchProgress = { clicks ->
                        val sec = ((System.currentTimeMillis() - startedAt) / 1000f).coerceAtLeast(0.1f)
                        val cps = clicks / sec
                        AgentRuntimeBridge.setStatus(
                            AgentRunStatus.ACTING,
                            thought = "$clicks clics en rafale (${String.format("%.1f", cps)} CPS)",
                            actionLabel = "Rafale $clicks",
                            phaseLabel = String.format("⚡ %.1f CPS · %d", cps, clicks),
                        )
                    },
                )
                val totalSec = ((System.currentTimeMillis() - startedAt) / 1000f).coerceAtLeast(0.1f)
                val avgCps = done / totalSec
                (done > 0) to String.format("%d clics (%.1f CPS)", done, avgCps)
            }
            "double_tap" -> {
                AgentRuntimeBridge.emitCursorCommand(CursorCommand.MoveAndTap(xPx, yPx, label, doubleTap = true))
                delay(45L)
                service.performDoubleTap(xPx, yPx) to "$xNorm, $yNorm"
            }
            "long_press" -> {
                AgentRuntimeBridge.emitCursorCommand(CursorCommand.LongPress(xPx, yPx, label))
                delay(55L)
                service.performLongPress(xPx, yPx) to "$xNorm, $yNorm"
            }
            "draw_path", "draw", "draw_strokes", "stroke" -> {
                val strokesNorm = command.effectiveStrokes()
                if (strokesNorm.isEmpty()) {
                    false to "0 trait"
                } else {
                    val strokesPx = strokesNorm.map { stroke ->
                        stroke.map { (px, py) -> (px / 1000f) * screenW to (py / 1000f) * screenH }
                    }
                    val perStrokeMs = (command.durationMs?.toLong() ?: 460L).coerceIn(160L, 2800L)
                    val drawn = service.performDrawStrokes(
                        strokesPx = strokesPx,
                        perStrokeDurationMs = perStrokeMs,
                        onStrokeStart = { strokePts ->
                            AgentRuntimeBridge.emitCursorCommand(CursorCommand.DrawPath(strokePts, label))
                        },
                    )
                    (drawn > 0) to "$drawn/${strokesPx.size} trait(s)"
                }
            }
            "swipe" -> {
                val exNorm = (command.endX ?: xNorm).coerceIn(0, 1000)
                val eyNorm = (command.endY ?: (yNorm - 350).coerceAtLeast(100)).coerceIn(0, 1000)
                val exPx = (exNorm / 1000f) * screenW
                val eyPx = (eyNorm / 1000f) * screenH
                AgentRuntimeBridge.emitCursorCommand(CursorCommand.Swipe(xPx, yPx, exPx, eyPx, label))
                delay(45L)
                service.performSwipe(xPx, yPx, exPx, eyPx, durationMs = command.durationMs?.toLong() ?: 260L) to "$xNorm,$yNorm → $exNorm,$eyNorm"
            }
            "type" -> {
                val payload = command.text.orEmpty()
                AgentRuntimeBridge.emitCursorCommand(CursorCommand.SetStatusLabel("Saisie : ${payload.take(18)}"))
                service.performTypeText(payload) to "texte"
            }
            "annotate" -> {
                val box = command.box
                val style = parseAnnotationStyle(command.normalizedAnnotationType)
                if (box != null && box.size == 4) {
                    val left = (box[0].coerceIn(0, 1000) / 1000f) * screenW
                    val top = (box[1].coerceIn(0, 1000) / 1000f) * screenH
                    val right = (box[2].coerceIn(0, 1000) / 1000f) * screenW
                    val bottom = (box[3].coerceIn(0, 1000) / 1000f) * screenH
                    AgentRuntimeBridge.emitCursorCommand(
                        CursorCommand.ShowAnnotation(
                            left = left,
                            top = top,
                            right = right,
                            bottom = bottom,
                            label = label,
                            style = style,
                            keepExisting = command.keepAnnotations,
                        )
                    )
                    // Non-blocking annotation: keep persistent overlay visible and move on rapidly
                    delay(120L)
                    true to "${style.name.lowercase()}"
                } else {
                    false to "zone"
                }
            }
            "clear_annotations" -> {
                AgentRuntimeBridge.emitCursorCommand(CursorCommand.ClearAnnotation)
                true to "effacé"
            }
            "key_back" -> {
                AgentRuntimeBridge.emitCursorCommand(CursorCommand.SetStatusLabel("Retour"))
                service.performNavBack() to "BACK"
            }
            "key_home" -> {
                AgentRuntimeBridge.emitCursorCommand(CursorCommand.SetStatusLabel("Accueil"))
                service.performNavHome() to "HOME"
            }
            "key_recents" -> {
                AgentRuntimeBridge.emitCursorCommand(CursorCommand.SetStatusLabel("Applications récentes"))
                service.performNavRecents() to "RECENTS"
            }
            "wait" -> {
                AgentRuntimeBridge.emitCursorCommand(CursorCommand.SetStatusLabel("Pause…"))
                awaitStepDelayOrSteering(650L)
                true to "WAIT"
            }
            else -> false to command.normalizedAction
        }
    }

    /**
     * Clearly-labeled local visual preview of the real overlay cursor & Skydive multi-annotation engine.
     * Does NOT invoke any AI model or fabricate AI decisions.
     */
    fun runVisualCursorDemo(): String? {
        if (!Settings.canDrawOverlays(context)) {
            return "Activez d'abord la permission « Superposer aux autres applications »."
        }
        demoJob?.cancel()
        FloatingAgentService.start(context)
        val metrics = context.resources.displayMetrics
        val w = metrics.widthPixels.toFloat()
        val h = metrics.heightPixels.toFloat()

        demoJob = scope.launch {
            AgentRuntimeBridge.setDemoCursorRunning(true)
            try {
                AgentRuntimeBridge.setStatus(
                    AgentRunStatus.THINKING,
                    thought = "Aperçu local du curseur et des annotations Skydive…",
                    phaseLabel = "Démo visuelle…",
                )
                delay(550L)
                AgentRuntimeBridge.setStatus(
                    AgentRunStatus.ACTING,
                    thought = "Encadrement, cercle, flèche et étiquette simultanés",
                    actionLabel = "Multi-annotations",
                    phaseLabel = "Démo : annotations",
                )
                AgentRuntimeBridge.emitCursorCommand(
                    CursorCommand.ShowAnnotation(
                        left = w * 0.10f,
                        top = h * 0.24f,
                        right = w * 0.90f,
                        bottom = h * 0.34f,
                        label = "Zone encadrée",
                        style = AnnotationStyle.BOX,
                        keepExisting = false,
                    )
                )
                delay(420L)
                AgentRuntimeBridge.emitCursorCommand(
                    CursorCommand.ShowAnnotation(
                        left = w * 0.56f,
                        top = h * 0.42f,
                        right = w * 0.88f,
                        bottom = h * 0.54f,
                        label = "Cercle focus",
                        style = AnnotationStyle.CIRCLE,
                        keepExisting = true,
                    )
                )
                delay(420L)
                AgentRuntimeBridge.emitCursorCommand(
                    CursorCommand.ShowAnnotation(
                        left = w * 0.20f,
                        top = h * 0.56f,
                        right = w * 0.58f,
                        bottom = h * 0.48f,
                        label = "Pointez ici",
                        style = AnnotationStyle.ARROW,
                        keepExisting = true,
                    )
                )
                delay(420L)
                AgentRuntimeBridge.emitCursorCommand(
                    CursorCommand.ShowAnnotation(
                        left = w * 0.14f,
                        top = h * 0.64f,
                        right = w * 0.62f,
                        bottom = h * 0.70f,
                        label = "Note persistante Skydive",
                        style = AnnotationStyle.LABEL,
                        keepExisting = true,
                    )
                )
                AgentRuntimeBridge.emitCursorCommand(
                    CursorCommand.MoveAndTap(w * 0.72f, h * 0.48f, "Démo : clic", doubleTap = true)
                )
                delay(1400L)
                AgentRuntimeBridge.setStatus(
                    AgentRunStatus.ACTING,
                    thought = "Défilement fluide",
                    actionLabel = "Glissement",
                    phaseLabel = "Démo : glissement",
                )
                AgentRuntimeBridge.emitCursorCommand(
                    CursorCommand.Swipe(w * 0.50f, h * 0.74f, w * 0.50f, h * 0.34f, "Démo : glissement")
                )
                delay(1000L)
                AgentRuntimeBridge.emitCursorCommand(CursorCommand.ClearAnnotation)
                AgentRuntimeBridge.emitCursorCommand(CursorCommand.HideCursor)
                AgentRuntimeBridge.setStatus(
                    AgentRunStatus.DONE,
                    thought = "Aperçu visuel local terminé.",
                    phaseLabel = "Démo terminée ✓",
                )
            } finally {
                AgentRuntimeBridge.setDemoCursorRunning(false)
            }
        }
        return null
    }

    fun togglePause() {
        paused = !paused
    }

    fun stopCurrent() {
        paused = false
        demoJob?.cancel()
        demoJob = null
        activeJob?.cancel()
        activeJob = null
        AgentRuntimeBridge.resolveConfirmation(false)
        AgentRuntimeBridge.emitCursorCommand(CursorCommand.ClearAnnotation)
        AgentRuntimeBridge.emitCursorCommand(CursorCommand.HideCursor)
        val st = AgentRuntimeBridge.state.value.status
        if (st == AgentRunStatus.THINKING || st == AgentRunStatus.ACTING || st == AgentRunStatus.PAUSED || st == AgentRunStatus.WAITING_CONFIRM) {
            AgentRuntimeBridge.setStatus(AgentRunStatus.STOPPED, thought = "Agent arrêté.")
        }
    }
}
