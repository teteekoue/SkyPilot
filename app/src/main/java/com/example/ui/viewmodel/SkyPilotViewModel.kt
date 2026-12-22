package com.example.ui.viewmodel

import android.Manifest
import android.app.Application
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.SkyPilotApp
import com.example.data.db.AgentMemoryEntity
import com.example.data.db.AgentSessionEntity
import com.example.data.db.AgentStepEntity
import com.example.data.db.ModelProfileEntity
import com.example.data.network.ConnectionTestResult
import com.example.data.prefs.AgentSettings
import com.example.data.prefs.CursorColorPreset
import com.example.service.AgentRuntimeBridge
import com.example.service.AgentRuntimeState
import com.example.service.FloatingAgentService
import com.example.service.SkyPilotAccessibilityService
import com.example.ui.theme.ThemeMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class PermissionSnapshot(
    val overlayGranted: Boolean = false,
    val accessibilityEnabled: Boolean = false,
    val accessibilityEnabledInSettings: Boolean = false,
    val batteryUnrestricted: Boolean = false,
    val micGranted: Boolean = false,
)

enum class HarnessRoleKind { PLANNER, DECISION, VOICE }

data class RoleModelPickerState(
    val role: HarnessRoleKind,
    val profileId: String,
    val providerName: String,
    val isLoading: Boolean = false,
    val models: List<String> = emptyList(),
    val errorMessage: String? = null,
)

data class ModelUiFeedback(
    val isTesting: Boolean = false,
    val testResult: ConnectionTestResult? = null,
    val isFetchingModels: Boolean = false,
    val fetchedModels: List<String> = emptyList(),
    val fetchError: String? = null,
)

class SkyPilotViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as SkyPilotApp
    private val repo = app.repository
    private val prefs = app.preferences
    private val engine = app.agentEngine

    val settings: StateFlow<AgentSettings> = prefs.settings
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), AgentSettings())

    val profiles: StateFlow<List<ModelProfileEntity>> = repo.profiles
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val activeProfile: StateFlow<ModelProfileEntity?> = repo.activeProfile
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    val sessions: StateFlow<List<AgentSessionEntity>> = repo.sessions
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val memories: StateFlow<List<AgentMemoryEntity>> = repo.memories
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val runtimeState: StateFlow<AgentRuntimeState> = AgentRuntimeBridge.state

    private val _permissions = MutableStateFlow(PermissionSnapshot())
    val permissions: StateFlow<PermissionSnapshot> = _permissions.asStateFlow()

    private val _taskDraft = MutableStateFlow("")
    val taskDraft: StateFlow<String> = _taskDraft.asStateFlow()

    private val _bannerMessage = MutableStateFlow<String?>(null)
    val bannerMessage: StateFlow<String?> = _bannerMessage.asStateFlow()

    private val _modelFeedback = MutableStateFlow(ModelUiFeedback())
    val modelFeedback: StateFlow<ModelUiFeedback> = _modelFeedback.asStateFlow()

    private val _rolePickerState = MutableStateFlow<RoleModelPickerState?>(null)
    val rolePickerState: StateFlow<RoleModelPickerState?> = _rolePickerState.asStateFlow()

    private val roleModelsCache = mutableMapOf<String, List<String>>()

    private val _historyFilter = MutableStateFlow("ALL")
    val historyFilter: StateFlow<String> = _historyFilter.asStateFlow()

    init {
        refreshPermissions()
    }

    fun refreshPermissions() {
        val ctx = getApplication<Application>()
        val overlayOk = Settings.canDrawOverlays(ctx)
        val a11yInSettings = SkyPilotAccessibilityService.isEnabledInSettings(ctx)
        val a11yConnected = AgentRuntimeBridge.getAccessibilityService() != null ||
            AgentRuntimeBridge.state.value.isAccessibilityConnected
        val pm = ctx.getSystemService(PowerManager::class.java)
        val batteryOk = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && pm != null) {
            pm.isIgnoringBatteryOptimizations(ctx.packageName)
        } else {
            true
        }
        val micOk = ContextCompat.checkSelfPermission(
            ctx,
            Manifest.permission.RECORD_AUDIO,
        ) == PackageManager.PERMISSION_GRANTED
        _permissions.value = PermissionSnapshot(
            overlayGranted = overlayOk,
            accessibilityEnabled = a11yConnected,
            accessibilityEnabledInSettings = a11yInSettings,
            batteryUnrestricted = batteryOk,
            micGranted = micOk,
        )
        // If user expects the overlay active and it's granted, make sure the bubble service stays up
        if (overlayOk && FloatingAgentService.isOverlayWanted(ctx) && !AgentRuntimeBridge.state.value.isOverlayActive) {
            FloatingAgentService.start(ctx)
        }
    }

    fun updateTaskDraft(text: String) {
        _taskDraft.value = text
    }

    fun clearBanner() {
        _bannerMessage.value = null
    }

    fun showMessage(message: String) {
        _bannerMessage.value = message
    }

    fun toggleFloatingBubble() {
        val ctx = getApplication<Application>()
        refreshPermissions()
        if (!_permissions.value.overlayGranted) {
            _bannerMessage.value = "Autorisez la superposition pour afficher la bulle flottante."
            return
        }
        if (runtimeState.value.isOverlayActive) {
            engine.stopCurrent()
            FloatingAgentService.stop(ctx)
        } else {
            FloatingAgentService.start(ctx)
        }
    }

    fun launchAgent(onMinimizeRequested: () -> Unit) {
        viewModelScope.launch {
            val err = engine.startTaskWithSettings(_taskDraft.value, activeProfile.value, settings.value)
            if (err != null) {
                _bannerMessage.value = err
            } else if (settings.value.autoMinimizeOnLaunch) {
                onMinimizeRequested()
            }
        }
    }

    fun startOverlayMenu(onMinimizeRequested: (() -> Unit)? = null) {
        val ctx = getApplication<Application>()
        refreshPermissions()
        if (!_permissions.value.overlayGranted) {
            _bannerMessage.value = "Autorisez d'abord la superposition pour activer le menu flottant."
            return
        }
        FloatingAgentService.start(ctx)
        if (settings.value.autoMinimizeOnLaunch) {
            onMinimizeRequested?.invoke()
        }
    }

    fun stopOverlayMenu() {
        val ctx = getApplication<Application>()
        engine.stopCurrent()
        FloatingAgentService.stop(ctx)
    }

    fun replayTaskFromHistory(prompt: String, onMinimizeRequested: () -> Unit) {
        val ctx = getApplication<Application>()
        refreshPermissions()
        if (!_permissions.value.overlayGranted) {
            _bannerMessage.value = "Autorisez la superposition pour relancer une tâche depuis le menu flottant."
            return
        }
        FloatingAgentService.start(ctx)
        viewModelScope.launch {
            val err = engine.startTaskWithSettings(prompt, activeProfile.value, settings.value)
            if (err != null) {
                _bannerMessage.value = err
            } else if (settings.value.autoMinimizeOnLaunch) {
                onMinimizeRequested()
            }
        }
    }

    fun stopAgent() {
        engine.stopCurrent()
    }

    fun togglePauseAgent() {
        engine.togglePause()
    }

    fun runCursorDemo() {
        val err = engine.runVisualCursorDemo()
        if (err != null) {
            _bannerMessage.value = err
        }
    }

    fun openAccessibilitySettings() {
        val ctx = getApplication<Application>()
        runCatching {
            ctx.startActivity(
                Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            )
        }
    }

    fun openOverlaySettings() {
        val ctx = getApplication<Application>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            runCatching {
                ctx.startActivity(
                    Intent(
                        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:${ctx.packageName}"),
                    ).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                )
            }
        }
    }

    fun openBatteryOptimizationSettings() {
        val ctx = getApplication<Application>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            runCatching {
                ctx.startActivity(
                    Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                )
            }.onFailure {
                runCatching {
                    ctx.startActivity(
                        Intent(
                            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            Uri.parse("package:${ctx.packageName}"),
                        ).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
                    )
                }
            }
        }
    }

    // --- Models ---
    fun getApiKey(profileId: String): String = repo.getApiKey(profileId)
    fun getLocalApiKey(profileId: String): String = repo.getLocalApiKey(profileId)
    fun isUsingSecretKey(profileId: String): Boolean = repo.isUsingSecretKey(profileId)
    fun hasSecretKey(profileId: String): Boolean = repo.hasSecretKey(profileId)
    fun maskSecretKey(profileId: String): String = repo.maskSecretKey(profileId)
    fun hasApiKey(profileId: String): Boolean = repo.hasApiKey(profileId)
    fun maskApiKey(profileId: String): String = repo.maskApiKey(profileId)
    fun clearLocalApiKey(profileId: String) {
        repo.clearApiKey(profileId)
        _bannerMessage.value = "Clé manuelle supprimée — retour au secret intégré."
    }

    fun clearModelFeedback() {
        _modelFeedback.value = ModelUiFeedback()
    }

    fun saveProfile(
        existingId: String?,
        presetId: String,
        name: String,
        baseUrl: String,
        selectedModel: String,
        supportsVision: Boolean,
        temperature: Float,
        maxTokens: Int,
        systemPromptAddon: String,
        apiKeyInput: String?,
        makeActive: Boolean,
    ) {
        viewModelScope.launch {
            repo.saveProfile(
                existingId = existingId,
                presetId = presetId,
                name = name,
                baseUrl = baseUrl,
                selectedModel = selectedModel,
                supportsVision = supportsVision,
                temperature = temperature,
                maxTokens = maxTokens,
                systemPromptAddon = systemPromptAddon,
                apiKeyInput = apiKeyInput,
                makeActive = makeActive,
            )
            _bannerMessage.value = "Profil « $name » enregistré."
        }
    }

    fun setActiveProfile(id: String) {
        viewModelScope.launch { repo.setActiveProfile(id) }
    }

    fun deleteProfile(id: String) {
        viewModelScope.launch {
            repo.deleteProfile(id)
            _bannerMessage.value = "Profil supprimé."
        }
    }

    fun testConnection(profileId: String?, baseUrl: String, apiKeyOverride: String?) {
        viewModelScope.launch {
            _modelFeedback.update { it.copy(isTesting = true, testResult = null) }
            val result = repo.testProfileConnection(profileId, baseUrl, apiKeyOverride)
            _modelFeedback.update { it.copy(isTesting = false, testResult = result) }
        }
    }

    fun fetchModels(profileId: String?, baseUrl: String, apiKeyInput: String) {
        viewModelScope.launch {
            val resolvedKey = apiKeyInput.takeIf { it.isNotBlank() }
                ?: (profileId?.let { repo.getApiKey(it) } ?: "")
            _modelFeedback.update { it.copy(isFetchingModels = true, fetchError = null) }
            val res = repo.fetchModels(baseUrl, resolvedKey)
            res.fold(
                onSuccess = { list ->
                    _modelFeedback.update {
                        it.copy(
                            isFetchingModels = false,
                            fetchedModels = list,
                            fetchError = if (list.isEmpty()) "Aucun modèle retourné par l'endpoint." else null,
                        )
                    }
                },
                onFailure = { error ->
                    _modelFeedback.update {
                        it.copy(
                            isFetchingModels = false,
                            fetchedModels = emptyList(),
                            fetchError = error.message ?: "Impossible de charger les modèles.",
                        )
                    }
                },
            )
        }
    }

    // --- History ---
    fun setHistoryFilter(filter: String) {
        _historyFilter.value = filter
    }

    fun observeSteps(sessionId: Long): Flow<List<AgentStepEntity>> = repo.observeSteps(sessionId)

    fun deleteSession(sessionId: Long) {
        viewModelScope.launch { repo.deleteSession(sessionId) }
    }

    fun clearAllHistory() {
        viewModelScope.launch {
            repo.clearAllSessions()
            _bannerMessage.value = "Historique effacé."
        }
    }

    // --- Persistent Memory ---
    fun addMemoryFact(content: String) {
        val clean = content.trim()
        if (clean.isEmpty()) return
        viewModelScope.launch {
            repo.saveFactMemory(clean)
            _bannerMessage.value = "Souvenir ajouté à la mémoire."
        }
    }

    fun updateMemory(id: Long, content: String) {
        val clean = content.trim()
        if (clean.isEmpty()) return
        viewModelScope.launch {
            repo.updateMemory(id, clean)
            _bannerMessage.value = "Souvenir mis à jour."
        }
    }

    fun deleteMemory(id: Long) {
        viewModelScope.launch { repo.deleteMemory(id) }
    }

    fun clearAllMemories() {
        viewModelScope.launch {
            repo.clearAllMemories()
            _bannerMessage.value = "Mémoire de l'agent effacée."
        }
    }

    // --- 3-Role Harness ---
    fun setHarnessEnabled(enabled: Boolean) = viewModelScope.launch {
        prefs.setHarnessEnabled(enabled)
    }

    fun setPlannerRole(profileId: String, model: String) = viewModelScope.launch {
        prefs.setPlannerRole(profileId, model)
    }

    fun setDecisionRole(profileId: String, model: String) = viewModelScope.launch {
        prefs.setDecisionRole(profileId, model)
    }

    fun setVoiceRole(profileId: String, sttModel: String) = viewModelScope.launch {
        prefs.setVoiceRole(profileId, sttModel)
    }

    fun setVoiceTtsEnabled(enabled: Boolean) = viewModelScope.launch {
        prefs.setVoiceTtsEnabled(enabled)
    }

    fun openRoleModelPicker(role: HarnessRoleKind, profile: ModelProfileEntity) {
        val suggested = suggestedModelsForRole(profile, role)
        val cached = roleModelsCache[profile.id]
        if (!cached.isNullOrEmpty()) {
            val merged = mergeModelsForRole(cached, suggested, role)
            _rolePickerState.value = RoleModelPickerState(
                role = role,
                profileId = profile.id,
                providerName = profile.name,
                isLoading = false,
                models = merged,
                errorMessage = null,
            )
            return
        }
        _rolePickerState.value = RoleModelPickerState(
            role = role,
            profileId = profile.id,
            providerName = profile.name,
            isLoading = true,
            models = suggested,
            errorMessage = null,
        )
        viewModelScope.launch {
            val key = repo.getApiKey(profile.id)
            val res = repo.fetchModels(profile.baseUrl, key)
            res.fold(
                onSuccess = { fetched ->
                    roleModelsCache[profile.id] = fetched
                    val merged = mergeModelsForRole(fetched, suggested, role)
                    _rolePickerState.update { cur ->
                        if (cur != null && cur.role == role && cur.profileId == profile.id) {
                            cur.copy(isLoading = false, models = merged, errorMessage = null)
                        } else {
                            cur
                        }
                    }
                },
                onFailure = { err ->
                    _rolePickerState.update { cur ->
                        if (cur != null && cur.role == role && cur.profileId == profile.id) {
                            cur.copy(
                                isLoading = false,
                                models = suggested,
                                errorMessage = if (suggested.isEmpty()) err.message ?: "Impossible de charger les modèles." else null,
                            )
                        } else {
                            cur
                        }
                    }
                },
            )
        }
    }

    fun refreshRoleModels(role: HarnessRoleKind, profile: ModelProfileEntity) {
        roleModelsCache.remove(profile.id)
        openRoleModelPicker(role, profile)
    }

    fun dismissRolePicker() {
        _rolePickerState.value = null
    }

    fun applyPickedRoleModel(modelId: String) {
        val picker = _rolePickerState.value ?: return
        when (picker.role) {
            HarnessRoleKind.PLANNER -> setPlannerRole(picker.profileId, modelId)
            HarnessRoleKind.DECISION -> setDecisionRole(picker.profileId, modelId)
            HarnessRoleKind.VOICE -> setVoiceRole(picker.profileId, modelId)
        }
        _rolePickerState.value = null
    }

    private fun suggestedModelsForRole(profile: ModelProfileEntity, role: HarnessRoleKind): List<String> =
        when (role) {
            HarnessRoleKind.VOICE -> when (profile.presetId) {
                "groq" -> listOf("whisper-large-v3-turbo", "whisper-large-v3", "distil-whisper-large-v3-en", "Android local")
                "openai" -> listOf("gpt-4o-mini-transcribe", "whisper-1", "Android local")
                else -> listOf("Android local", "whisper-large-v3-turbo")
            }
            HarnessRoleKind.DECISION -> when (profile.presetId) {
                "arena" -> listOf("gpt-6-luna", "gpt-6.3-astra", profile.selectedModel)
                "groq" -> listOf("meta-llama/llama-4-scout-17b-16e-instruct", "llama-3.3-70b-versatile", profile.selectedModel)
                "openrouter" -> listOf("qwen/qwen2.5-vl-72b-instruct", "google/gemini-2.5-flash", "openai/gpt-4.1-mini", profile.selectedModel)
                else -> listOf(profile.selectedModel)
            }.filter { it.isNotBlank() }.distinct()
            HarnessRoleKind.PLANNER -> when (profile.presetId) {
                "arena" -> listOf("gpt-6.3-astra", "gpt-6-luna", profile.selectedModel)
                "groq" -> listOf("meta-llama/llama-4-maverick-17b-128e-instruct", "meta-llama/llama-4-scout-17b-16e-instruct", profile.selectedModel)
                "openrouter" -> listOf("anthropic/claude-sonnet-4", "openai/gpt-4.1", "qwen/qwen2.5-vl-72b-instruct", profile.selectedModel)
                else -> listOf(profile.selectedModel)
            }.filter { it.isNotBlank() }.distinct()
        }

    private fun mergeModelsForRole(
        fetched: List<String>,
        suggested: List<String>,
        role: HarnessRoleKind,
    ): List<String> {
        val base = if (role == HarnessRoleKind.VOICE) {
            val audioLike = fetched.filter { id ->
                val l = id.lowercase()
                l.contains("whisper") || l.contains("transcribe") || l.contains("audio") || l.contains("speech") || l.contains("tts")
            }
            if (audioLike.isNotEmpty()) audioLike else fetched
        } else {
            fetched
        }
        return (suggested + base).filter { it.isNotBlank() }.distinct()
    }

    // --- Settings ---
    fun setThemeMode(mode: ThemeMode) = viewModelScope.launch { prefs.setThemeMode(mode) }
    fun setCursorColor(preset: CursorColorPreset) = viewModelScope.launch { prefs.setCursorColor(preset) }
    fun setCursorScale(scale: Float) = viewModelScope.launch { prefs.setCursorScale(scale) }
    fun setCursorSpeedMs(ms: Int) = viewModelScope.launch { prefs.setCursorSpeedMs(ms) }
    fun setShowCursorLabel(enabled: Boolean) = viewModelScope.launch { prefs.setShowCursorLabel(enabled) }
    fun setShowAnnotations(enabled: Boolean) = viewModelScope.launch { prefs.setShowAnnotations(enabled) }
    fun setRequireConfirmation(enabled: Boolean) = viewModelScope.launch { prefs.setRequireConfirmation(enabled) }
    fun setMaxSteps(steps: Int) = viewModelScope.launch { prefs.setMaxSteps(steps) }
    fun setStepDelayMs(ms: Int) = viewModelScope.launch { prefs.setStepDelayMs(ms) }
    fun setIncludeUiHierarchy(enabled: Boolean) = viewModelScope.launch { prefs.setIncludeUiHierarchy(enabled) }
    fun setAutoMinimizeOnLaunch(enabled: Boolean) = viewModelScope.launch { prefs.setAutoMinimizeOnLaunch(enabled) }
    fun setMemoryEnabled(enabled: Boolean) = viewModelScope.launch { prefs.setMemoryEnabled(enabled) }
    fun setCalibrationGridEnabled(enabled: Boolean) = viewModelScope.launch { prefs.setCalibrationGridEnabled(enabled) }
}
