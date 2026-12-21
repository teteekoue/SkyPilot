package com.example.data.repository

import com.example.data.db.AgentSessionDao
import com.example.data.db.AgentSessionEntity
import com.example.data.db.AgentStepEntity
import com.example.data.db.ModelProfileDao
import com.example.data.db.ModelProfileEntity
import com.example.data.model.ProviderPresets
import com.example.data.network.ConnectionTestResult
import com.example.data.network.OpenAiCompatibleClient
import com.example.data.security.SecureKeyVault
import kotlinx.coroutines.flow.Flow
import java.util.UUID

class SkyPilotRepository(
    private val profileDao: ModelProfileDao,
    private val sessionDao: AgentSessionDao,
    private val keyVault: SecureKeyVault,
    val apiClient: OpenAiCompatibleClient,
) {
    val profiles: Flow<List<ModelProfileEntity>> = profileDao.observeAll()
    val activeProfile: Flow<ModelProfileEntity?> = profileDao.observeActive()
    val sessions: Flow<List<AgentSessionEntity>> = sessionDao.observeSessions()

    fun observeSteps(sessionId: Long): Flow<List<AgentStepEntity>> =
        sessionDao.observeStepsForSession(sessionId)

    suspend fun getProfileById(id: String): ModelProfileEntity? = profileDao.getById(id)

    suspend fun ensureDefaultPresetsSeeded() {
        val existingArena = profileDao.getById(ARENA_PRESET_PROFILE_ID)
        val countBefore = profileDao.count()
        val arena = ProviderPresets.byId("arena")

        if (existingArena == null) {
            if (countBefore > 0) {
                profileDao.clearActive()
            }
            profileDao.upsert(
                ModelProfileEntity(
                    id = ARENA_PRESET_PROFILE_ID,
                    presetId = arena.id,
                    name = arena.label,
                    baseUrl = arena.defaultBaseUrl,
                    selectedModel = arena.suggestedModel,
                    supportsVision = arena.supportsVisionByDefault,
                    isActive = true,
                )
            )
        }

        if (profileDao.getById(OPENROUTER_PRESET_PROFILE_ID) == null) {
            val openRouter = ProviderPresets.byId("openrouter")
            profileDao.upsert(
                ModelProfileEntity(
                    id = OPENROUTER_PRESET_PROFILE_ID,
                    presetId = openRouter.id,
                    name = openRouter.label,
                    baseUrl = openRouter.defaultBaseUrl,
                    selectedModel = openRouter.suggestedModel,
                    supportsVision = openRouter.supportsVisionByDefault,
                    isActive = false,
                )
            )
        }

        if (profileDao.getById(GROQ_PRESET_PROFILE_ID) == null) {
            val groq = ProviderPresets.byId("groq")
            profileDao.upsert(
                ModelProfileEntity(
                    id = GROQ_PRESET_PROFILE_ID,
                    presetId = groq.id,
                    name = groq.label,
                    baseUrl = groq.defaultBaseUrl,
                    selectedModel = groq.suggestedModel,
                    supportsVision = groq.supportsVisionByDefault,
                    isActive = false,
                )
            )
        }

        if (countBefore == 0 && profileDao.getById("preset-ollama") == null) {
            val ollama = ProviderPresets.byId("ollama")
            profileDao.upsert(
                ModelProfileEntity(
                    id = "preset-ollama",
                    presetId = ollama.id,
                    name = ollama.label,
                    baseUrl = ollama.defaultBaseUrl,
                    selectedModel = ollama.suggestedModel,
                    supportsVision = ollama.supportsVisionByDefault,
                    isActive = false,
                )
            )
        }
    }

    fun getApiKey(profileId: String): String =
        keyVault.getApiKey(profileId)

    fun hasApiKey(profileId: String): Boolean =
        keyVault.hasApiKey(profileId)

    fun maskApiKey(profileId: String): String =
        keyVault.maskKey(keyVault.getApiKey(profileId))

    fun clearApiKey(profileId: String) {
        keyVault.deleteApiKey(profileId)
    }

    companion object {
        const val ARENA_PRESET_PROFILE_ID = "preset-arena"
        const val GROQ_PRESET_PROFILE_ID = "preset-groq"
        const val OPENROUTER_PRESET_PROFILE_ID = "preset-openrouter"
    }

    suspend fun saveProfile(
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
    ): String {
        val id = existingId ?: UUID.randomUUID().toString()
        val entity = ModelProfileEntity(
            id = id,
            presetId = presetId,
            name = name.trim().ifEmpty { ProviderPresets.byId(presetId).label },
            baseUrl = baseUrl.trim().trimEnd('/'),
            selectedModel = selectedModel.trim(),
            supportsVision = supportsVision,
            temperature = temperature.coerceIn(0f, 1.5f),
            maxTokens = maxTokens.coerceIn(512, 4096),
            systemPromptAddon = systemPromptAddon.trim(),
            isActive = makeActive || (existingId?.let { profileDao.getById(it)?.isActive } == true),
            updatedAt = System.currentTimeMillis(),
        )
        if (makeActive) {
            profileDao.clearActive()
        }
        profileDao.upsert(entity)
        if (apiKeyInput != null) {
            keyVault.saveApiKey(id, apiKeyInput)
        }
        return id
    }

    suspend fun setActiveProfile(id: String) {
        profileDao.setActive(id)
    }

    suspend fun deleteProfile(id: String) {
        val existing = profileDao.getById(id)
        keyVault.deleteApiKey(id)
        profileDao.deleteById(id)
        if (existing?.isActive == true) {
            // Leave active empty or let user pick another
        }
    }

    suspend fun testProfileConnection(
        profileId: String?,
        baseUrl: String,
        apiKeyOverride: String?,
    ): ConnectionTestResult {
        val key = apiKeyOverride?.takeIf { it.isNotBlank() }
            ?: (profileId?.let { getApiKey(it) } ?: "")
        val result = apiClient.testConnection(baseUrl, key)
        if (profileId != null) {
            profileDao.updateLatency(profileId, if (result.success) result.latencyMs else null)
        }
        return result
    }

    suspend fun fetchModels(baseUrl: String, apiKey: String): Result<List<String>> =
        apiClient.fetchModels(baseUrl, apiKey)

    suspend fun createSession(prompt: String, modelName: String, providerName: String): Long =
        sessionDao.insertSession(
            AgentSessionEntity(
                prompt = prompt,
                modelName = modelName,
                providerName = providerName,
                status = "RUNNING",
            )
        )

    suspend fun finishSession(
        sessionId: Long,
        status: String,
        stepCount: Int,
        summary: String,
    ) {
        sessionDao.updateSessionStatus(
            sessionId = sessionId,
            status = status,
            stepCount = stepCount,
            summary = summary,
            endedAt = System.currentTimeMillis(),
        )
    }

    suspend fun recordStep(step: AgentStepEntity) {
        sessionDao.insertStep(step)
    }

    suspend fun deleteSession(sessionId: Long) = sessionDao.deleteSession(sessionId)

    suspend fun clearAllSessions() = sessionDao.clearAll()
}
