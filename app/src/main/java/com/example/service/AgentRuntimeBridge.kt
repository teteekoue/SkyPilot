package com.example.service

import com.example.data.prefs.CursorColorPreset
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.lang.ref.WeakReference

enum class AgentRunStatus(val label: String) {
    IDLE("Prêt"),
    THINKING("Analyse de l'écran…"),
    ACTING("Action en cours"),
    WAITING_CONFIRM("Validation requise"),
    PAUSED("En pause"),
    DONE("Terminé"),
    STOPPED("Arrêté"),
    ERROR("Erreur"),
}

data class LiveStepLog(
    val stepIndex: Int,
    val thought: String,
    val action: String,
    val label: String,
    val coordsText: String,
    val success: Boolean,
    val timestamp: Long = System.currentTimeMillis(),
)

data class PendingConfirmation(
    val label: String,
    val reason: String,
    val action: String,
    val deferred: CompletableDeferred<Boolean>,
)

data class CursorVisualConfig(
    val colorPreset: CursorColorPreset = CursorColorPreset.CYAN,
    val scale: Float = 1.0f,
    val animationDurationMs: Int = 340,
    val showLabel: Boolean = true,
    val showAnnotations: Boolean = true,
)

enum class AnnotationStyle { BOX, CIRCLE, ARROW, LABEL }

sealed interface CursorCommand {
    data class MoveAndTap(val xPx: Float, val yPx: Float, val label: String, val doubleTap: Boolean = false) : CursorCommand
    data class LongPress(val xPx: Float, val yPx: Float, val label: String) : CursorCommand
    data class Swipe(val startX: Float, val startY: Float, val endX: Float, val endY: Float, val label: String) : CursorCommand
    data class DrawPath(val pointsPx: List<Pair<Float, Float>>, val label: String) : CursorCommand
    data class RapidTap(val xPx: Float, val yPx: Float, val count: Int, val label: String) : CursorCommand
    data class ShowAnnotation(
        val left: Float,
        val top: Float,
        val right: Float,
        val bottom: Float,
        val label: String,
        val style: AnnotationStyle = AnnotationStyle.BOX,
        val keepExisting: Boolean = false,
    ) : CursorCommand
    data class SetStatusLabel(val label: String) : CursorCommand
    data object HideCursor : CursorCommand
    data object ClearAnnotation : CursorCommand
}

enum class ActiveAgentRole(val badge: String) {
    IDLE("Veille"),
    PLANNING("Raisonnement"),
    DECIDING("Décision"),
    ACTING("Exécution"),
    LISTENING("Écoute"),
    SPEAKING("Parole"),
}

data class AgentRuntimeState(
    val isAccessibilityConnected: Boolean = false,
    val isOverlayActive: Boolean = false,
    val isDemoCursorRunning: Boolean = false,
    val isContinuousVoiceActive: Boolean = false,
    val isSpeaking: Boolean = false,
    val liveVoiceTranscript: String = "",
    val hasVisibleAnnotations: Boolean = false,
    val status: AgentRunStatus = AgentRunStatus.IDLE,
    val activeRole: ActiveAgentRole = ActiveAgentRole.IDLE,
    val activeSubGoal: String = "",
    val activeGoal: String = "",
    val activeModelName: String = "",
    val currentStep: Int = 0,
    val maxSteps: Int = 0,
    val memoryCount: Int = 0,
    val phaseLabel: String = "",
    val thinkingElapsedSeconds: Int = 0,
    val lastLatencyMs: Long? = null,
    val hudDismissed: Boolean = false,
    val lastThought: String = "",
    val lastActionLabel: String = "",
    val errorMessage: String? = null,
    val pendingConfirmation: PendingConfirmation? = null,
    val liveLogs: List<LiveStepLog> = emptyList(),
    val cursorConfig: CursorVisualConfig = CursorVisualConfig(),
)

data class ResolvedVoiceConfig(
    val useCloudStt: Boolean,
    val providerName: String = "",
    val baseUrl: String = "",
    val apiKey: String = "",
    val model: String = "",
)

object AgentRuntimeBridge {
    private val _state = MutableStateFlow(AgentRuntimeState())
    val state: StateFlow<AgentRuntimeState> = _state.asStateFlow()

    // Dedicated high-frequency flow so real-time RMS audio waves animate the 3D orb at 60fps
    // without triggering full StateFlow / HUD / notification updates.
    private val _voiceAmplitude = MutableStateFlow(0f)
    val voiceAmplitude: StateFlow<Float> = _voiceAmplitude.asStateFlow()

    private val _cursorCommands = MutableSharedFlow<CursorCommand>(extraBufferCapacity = 48)
    val cursorCommands: SharedFlow<CursorCommand> = _cursorCommands.asSharedFlow()

    private val _steeringQueue = MutableStateFlow<String?>(null)
    val steeringNote: StateFlow<String?> = _steeringQueue.asStateFlow()

    private val _steeringWake = MutableSharedFlow<Unit>(extraBufferCapacity = 8)
    val steeringWake: SharedFlow<Unit> = _steeringWake.asSharedFlow()

    private var accessibilityServiceRef: WeakReference<SkyPilotAccessibilityService>? = null

    var onStartTaskFromOverlay: ((String) -> Unit)? = null
    var onStopTaskFromOverlay: (() -> Unit)? = null
    var onTogglePauseFromOverlay: (() -> Unit)? = null
    var onSpeakFeedback: ((String) -> Unit)? = null
    var onSetOverlayHiddenForCapture: ((Boolean) -> Unit)? = null
    var onResolveVoiceConfig: (suspend () -> ResolvedVoiceConfig)? = null

    fun attachAccessibilityService(service: SkyPilotAccessibilityService) {
        accessibilityServiceRef = WeakReference(service)
        _state.update { it.copy(isAccessibilityConnected = true) }
    }

    fun detachAccessibilityService() {
        accessibilityServiceRef?.clear()
        accessibilityServiceRef = null
        _state.update { it.copy(isAccessibilityConnected = false) }
    }

    fun getAccessibilityService(): SkyPilotAccessibilityService? = accessibilityServiceRef?.get()

    fun setOverlayActive(active: Boolean) {
        _state.update { it.copy(isOverlayActive = active) }
    }

    fun setDemoCursorRunning(running: Boolean) {
        _state.update { it.copy(isDemoCursorRunning = running) }
    }

    fun setContinuousVoiceActive(active: Boolean) {
        if (!active) _voiceAmplitude.value = 0f
        _state.update {
            it.copy(
                isContinuousVoiceActive = active,
                liveVoiceTranscript = if (active) it.liveVoiceTranscript else "",
                activeRole = when {
                    active && it.status == AgentRunStatus.IDLE -> ActiveAgentRole.LISTENING
                    !active && it.activeRole == ActiveAgentRole.LISTENING -> ActiveAgentRole.IDLE
                    else -> it.activeRole
                },
            )
        }
    }

    fun setVoiceAmplitude(amplitude: Float) {
        _voiceAmplitude.value = amplitude.coerceIn(0f, 1f)
    }

    fun setSpeaking(speaking: Boolean) {
        _state.update {
            it.copy(
                isSpeaking = speaking,
                activeRole = when {
                    speaking -> ActiveAgentRole.SPEAKING
                    it.activeRole == ActiveAgentRole.SPEAKING -> when {
                        it.isContinuousVoiceActive -> ActiveAgentRole.LISTENING
                        it.status == AgentRunStatus.ACTING -> ActiveAgentRole.ACTING
                        it.status == AgentRunStatus.THINKING -> ActiveAgentRole.DECIDING
                        else -> ActiveAgentRole.IDLE
                    }
                    else -> it.activeRole
                },
            )
        }
    }

    fun setActiveRole(role: ActiveAgentRole, subGoal: String? = null, modelName: String? = null) {
        _state.update {
            it.copy(
                activeRole = role,
                activeSubGoal = subGoal ?: it.activeSubGoal,
                activeModelName = modelName ?: it.activeModelName,
            )
        }
    }

    fun setActiveSubGoal(subGoal: String) {
        _state.update { it.copy(activeSubGoal = subGoal.trim()) }
    }

    fun setLiveVoiceTranscript(transcript: String) {
        _state.update { it.copy(liveVoiceTranscript = transcript) }
    }

    fun setLastLatencyMs(latencyMs: Long?) {
        _state.update { it.copy(lastLatencyMs = latencyMs) }
    }

    fun setMemoryCount(count: Int) {
        _state.update { it.copy(memoryCount = count.coerceAtLeast(0)) }
    }

    fun updateCursorConfig(config: CursorVisualConfig) {
        _state.update { it.copy(cursorConfig = config) }
    }

    fun beginSession(goal: String, modelName: String, maxSteps: Int) {
        _steeringQueue.value = null
        _state.update {
            it.copy(
                status = AgentRunStatus.THINKING,
                activeRole = ActiveAgentRole.PLANNING,
                activeSubGoal = "",
                activeGoal = goal,
                activeModelName = modelName,
                currentStep = 0,
                maxSteps = maxSteps,
                phaseLabel = "Planification…",
                thinkingElapsedSeconds = 0,
                lastLatencyMs = null,
                hudDismissed = false,
                lastThought = "Initialisation de l'agent…",
                lastActionLabel = "",
                errorMessage = null,
                pendingConfirmation = null,
                liveLogs = emptyList(),
            )
        }
    }

    fun setStatus(
        status: AgentRunStatus,
        thought: String? = null,
        actionLabel: String? = null,
        phaseLabel: String? = null,
        error: String? = null,
    ) {
        _state.update {
            it.copy(
                status = status,
                phaseLabel = phaseLabel ?: status.label,
                thinkingElapsedSeconds = if (status == AgentRunStatus.THINKING) it.thinkingElapsedSeconds else 0,
                hudDismissed = if (status != AgentRunStatus.IDLE) false else it.hudDismissed,
                lastThought = thought ?: it.lastThought,
                lastActionLabel = actionLabel ?: it.lastActionLabel,
                errorMessage = error,
            )
        }
    }

    fun updateStreamingThought(thought: String, modelShortName: String) {
        val cleaned = thought.trim()
        if (cleaned.isEmpty()) return
        _state.update {
            if (it.status == AgentRunStatus.THINKING) {
                it.copy(
                    lastThought = cleaned,
                    phaseLabel = "⚡ $modelShortName · en direct",
                    hudDismissed = false,
                )
            } else {
                it
            }
        }
    }

    fun setThinkingElapsed(seconds: Int, modelShortName: String) {
        _state.update {
            if (it.status == AgentRunStatus.THINKING) {
                it.copy(
                    thinkingElapsedSeconds = seconds,
                    phaseLabel = "Réflexion $modelShortName · ${seconds}s",
                )
            } else {
                it
            }
        }
    }

    fun dismissHud() {
        _state.update { it.copy(hudDismissed = true) }
    }

    fun setStepProgress(step: Int, thought: String, actionLabel: String) {
        _state.update {
            it.copy(
                currentStep = step,
                lastThought = thought,
                lastActionLabel = actionLabel,
                hudDismissed = false,
            )
        }
    }

    fun appendLog(log: LiveStepLog) {
        _state.update {
            it.copy(liveLogs = (listOf(log) + it.liveLogs).take(40))
        }
    }

    fun emitCursorCommand(command: CursorCommand) {
        when (command) {
            is CursorCommand.ShowAnnotation -> _state.update { it.copy(hasVisibleAnnotations = true) }
            CursorCommand.ClearAnnotation -> _state.update { it.copy(hasVisibleAnnotations = false) }
            else -> {}
        }
        _cursorCommands.tryEmit(command)
    }

    fun enqueueSteeringNote(note: String) {
        val cleaned = note.trim()
        if (cleaned.isNotEmpty()) {
            val existing = _steeringQueue.value
            val merged = if (existing.isNullOrBlank()) cleaned else "$existing | $cleaned"
            _steeringQueue.value = merged
            _state.update {
                it.copy(
                    lastThought = "Instruction vocale/texte reçue : $cleaned",
                    hudDismissed = false,
                )
            }
            _steeringWake.tryEmit(Unit)
        }
    }

    fun consumeSteeringNote(): String? {
        val note = _steeringQueue.value
        _steeringQueue.value = null
        return note
    }

    suspend fun requestUserConfirmation(label: String, reason: String, action: String): Boolean {
        val deferred = CompletableDeferred<Boolean>()
        _state.update {
            it.copy(
                status = AgentRunStatus.WAITING_CONFIRM,
                pendingConfirmation = PendingConfirmation(
                    label = label,
                    reason = reason.ifBlank { "Cette action pourrait modifier ou envoyer des données." },
                    action = action,
                    deferred = deferred,
                ),
            )
        }
        return try {
            deferred.await()
        } finally {
            _state.update { it.copy(pendingConfirmation = null) }
        }
    }

    fun resolveConfirmation(approved: Boolean) {
        val pending = _state.value.pendingConfirmation ?: return
        pending.deferred.complete(approved)
        _state.update {
            it.copy(
                pendingConfirmation = null,
                status = if (approved) AgentRunStatus.ACTING else AgentRunStatus.THINKING,
            )
        }
    }
}
