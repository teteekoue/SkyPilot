package com.example

import android.app.Application
import com.example.agent.AgentLoopEngine
import com.example.data.db.SkyPilotDatabase
import com.example.data.network.OpenAiCompatibleClient
import com.example.data.prefs.AppPreferences
import com.example.data.repository.SkyPilotRepository
import com.example.data.security.SecureKeyVault
import com.example.service.AgentRuntimeBridge
import com.example.service.CursorVisualConfig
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
            keyVault = vault,
            apiClient = client,
        )
        agentEngine = AgentLoopEngine(this, repository)

        appScope.launch {
            repository.ensureDefaultPresetsSeeded()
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
                        com.example.service.AgentRunStatus.ERROR,
                        thought = err,
                        error = err,
                    )
                }
            }
        }
    }
}
