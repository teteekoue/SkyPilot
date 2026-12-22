package com.example

import android.app.Application
import com.example.agent.AgentLoopEngine
import com.example.data.db.SkyPilotDatabase
import com.example.data.network.OpenAiCompatibleClient
import com.example.data.prefs.AppPreferences
import com.example.data.repository.SkyPilotRepository
import com.example.data.security.SecureKeyVault
import com.example.service.AgentRunStatus
import com.example.service.AgentRuntimeBridge
import com.example.service.CursorVisualConfig
import com.example.service.ResolvedVoiceConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class SkyPilotApp : Application() {

    lateinit var preferences: AppPreferences
        private set
    lateinit var repository: SkyPilotRepository
        private set
    lateinit var agentEngine: AgentLoopEngine
        private set

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        val db = SkyPilotDatabase.getInstance(this)
        val vault = SecureKeyVault(this)
        val client = OpenAiCompatibleClient()

        preferences = AppPreferences(this)
        repository = SkyPilotRepository(
            profileDao = db.modelProfileDao(),
            sessionDao = db.agentSessionDao(),
            memoryDao = db.agentMemoryDao(),
            keyVault = vault,
            apiClient = client,
        )
        agentEngine = AgentLoopEngine(this, repository)

        appScope.launch {
            repository.ensureDefaultPresetsSeeded()
        }

        appScope.launch {
            repository.memoryCount.collectLatest { count ->
                AgentRuntimeBridge.setMemoryCount(count)
            }
        }

        appScope.launch {
            preferences.settings.collectLatest { s ->
                AgentRuntimeBridge.updateCursorConfig(
                    CursorVisualConfig(
                        colorPreset = s.cursorColor,
                        scale = s.cursorScale,
                        animationDurationMs = s.cursorSpeedMs,
                        showLabel = s.showCursorLabel,
                        showAnnotations = s.showAnnotations,
                    )
                )
            }
        }

        AgentRuntimeBridge.onResolveVoiceConfig = {
            val s = preferences.settings.first()
            val model = s.voiceSttModel.trim()
            val isLocal = model.isBlank() || model.equals("Android local", ignoreCase = true)
            if (isLocal) {
                ResolvedVoiceConfig(useCloudStt = false)
            } else {
                val profile = repository.getProfileById(s.voiceProfileId)
                val key = profile?.let { repository.getApiKey(it.id) }.orEmpty()
                if (profile != null && (profile.presetId == "ollama" || key.isNotBlank())) {
                    ResolvedVoiceConfig(
                        useCloudStt = true,
                        providerName = profile.name,
                        baseUrl = profile.baseUrl,
                        apiKey = key,
                        model = model,
                    )
                } else {
                    ResolvedVoiceConfig(useCloudStt = false)
                }
            }
        }

        AgentRuntimeBridge.onStopTaskFromOverlay = {
            agentEngine.stopCurrent()
        }
        AgentRuntimeBridge.onTogglePauseFromOverlay = {
            agentEngine.togglePause()
        }
        AgentRuntimeBridge.onStartTaskFromOverlay = { goal ->
            appScope.launch {
                val active = repository.activeProfile.first()
                val settings = preferences.settings.first()
                val err = agentEngine.startTaskWithSettings(goal, active, settings)
                if (err != null) {
                    AgentRuntimeBridge.setStatus(
                        AgentRunStatus.ERROR,
                        thought = err,
                        error = err,
                    )
                }
            }
        }
    }
}
