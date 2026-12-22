package com.example.data.repository

import com.example.data.db.AgentMemoryDao
import com.example.data.db.AgentMemoryEntity
import com.example.data.db.AgentSessionDao
import com.example.data.db.AgentSessionEntity
import com.example.data.db.AgentStepEntity
import com.example.data.db.ModelProfileDao
import com.example.data.db.ModelProfileEntity
import com.example.data.model.ProviderPresets
import com.example.data.network.ConnectionTestResult
import com.example.data.network.OpenAiCompatibleClient
import com.example.data.security.SecretKeys
import com.example.data.security.SecureKeyVault
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

class SkyPilotRepository(
    private val profileDao: ModelProfileDao,
    private val sessionDao: AgentSessionDao,
    private val memoryDao: AgentMemoryDao? = null,
    private val keyVault: SecureKeyVault,
    val apiClient: OpenAiCompatibleClient,
    private val secretResolver: (String) -> String = { SecretKeys.forProfile(it) },
) {
    val profiles: Flow<List<ModelProfileEntity>> = profileDao.observeAll()
    val activeProfile: Flow<ModelProfileEntity?> = profileDao.observeActive()
    val sessions: Flow<List<AgentSessionEntity>> = sessionDao.observeSessions()
    val memories: Flow<List<AgentMemoryEntity>> = memoryDao?.observeAll()
        ?: kotlinx.coroutines.flow.flowOf(emptyList())
    val memoryCount: Flow<Int> = memoryDao?.observeCount()
        ?: kotlinx.coroutines.flow.flowOf(0)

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

    fun getLocalApiKey(profileId: String): String =
        keyVault.getApiKey(profileId)

    fun isUsingSecretKey(profileId: String): Boolean =
        !keyVault.hasApiKey(profileId) && secretResolver(profileId).isNotBlank()

    fun hasSecretKey(profileId: String): Boolean =
        secretResolver(profileId).isNotBlank()

    fun maskSecretKey(profileId: String): String =
        keyVault.maskKey(secretResolver(profileId))

    fun getApiKey(profileId: String): String =
        keyVault.getApiKey(profileId).ifBlank { secretResolver(profileId) }

    fun hasApiKey(profileId: String): Boolean =
        keyVault.hasApiKey(profileId) || secretResolver(profileId).isNotBlank()

    fun maskApiKey(profileId: String): String =
        keyVault.maskKey(getApiKey(profileId))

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
            val remaining = profileDao.observeAll().first()
            val replacement = remaining.firstOrNull { hasApiKey(it.id) } ?: remaining.firstOrNull()
            if (replacement != null) {
                profileDao.setActive(replacement.id)
            }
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

    // --- Persistent Cross-Task Memory ---
    suspend fun saveFactMemory(content: String, packageName: String = ""): Long? {
        val clean = content.trim()
        if (clean.isEmpty() || memoryDao == null) return null
        val existing = memoryDao.getFacts(30)
        if (existing.any { it.content.equals(clean, ignoreCase = true) }) return null
        val now = System.currentTimeMillis()
        return memoryDao.insert(
            AgentMemoryEntity(
                kind = "FACT",
                content = clean.take(400),
                packageName = packageName.trim(),
                createdAt = now,
                updatedAt = now,
            )
        )
    }

    suspend fun recordEpisodeMemory(
        goal: String,
        status: String,
        stepCount: Int,
        summary: String,
        packageName: String,
    ): Long? {
        val dao = memoryDao ?: return null
        val cleanGoal = goal.trim()
        if (cleanGoal.isEmpty()) return null
        val statusLabel = when (status) {
            "DONE" -> "Terminée"
            "STOPPED" -> "Interrompue"
            else -> "Erreur"
        }
        val detail = summary.trim().take(260)
        val pkgPart = if (packageName.isNotBlank() && packageName != "inconnu") " [$packageName]" else ""
        val content = "$statusLabel ($stepCount ét.$pkgPart) : « ${cleanGoal.take(120)} » → $detail"
        val now = System.currentTimeMillis()
        return dao.insert(
            AgentMemoryEntity(
                kind = "EPISODE",
                content = content.take(480),
                packageName = packageName.trim(),
                relatedPrompt = cleanGoal.take(200),
                createdAt = now,
                updatedAt = now,
            )
        )
    }

    suspend fun buildMemoryContext(
        currentGoal: String,
        currentPackage: String = "",
        maxFacts: Int = 12,
        maxEpisodes: Int = 8,
    ): String {
        val dao = memoryDao ?: return ""
        val facts = dao.getFacts(maxFacts)
        val episodes = dao.getRecentEpisodes(25)
        if (facts.isEmpty() && episodes.isEmpty()) return ""

        val goalTokens = currentGoal.lowercase()
            .split(Regex("[^a-z0-9àâäéèêëîïôöùûüç]+"))
            .filter { it.length >= 4 }
            .toSet()

        val rankedEpisodes = episodes.sortedByDescending { ep ->
            var score = 0
            if (currentPackage.isNotBlank() && ep.packageName == currentPackage) score += 3
            val hay = "${ep.relatedPrompt} ${ep.content}".lowercase()
            score += goalTokens.count { hay.contains(it) } * 2
            score
        }.take(maxEpisodes)

        val fmt = SimpleDateFormat("dd/MM HH:mm", Locale.FRENCH)
        return buildString {
            if (facts.isNotEmpty()) {
                appendLine("Faits & préférences durables :")
                facts.forEach { f ->
                    append("- ").append(f.content).append('\n')
                }
            }
            if (rankedEpisodes.isNotEmpty()) {
                appendLine("Tâches précédentes récentes :")
                rankedEpisodes.forEach { ep ->
                    append("- [").append(fmt.format(Date(ep.updatedAt))).append("] ")
                        .append(ep.content).append('\n')
                }
            }
        }.trim()
    }

    suspend fun updateMemory(id: Long, content: String) {
        val clean = content.trim()
        if (clean.isEmpty()) return
        memoryDao?.updateContent(id, clean.take(480), System.currentTimeMillis())
    }

    suspend fun deleteMemory(id: Long) {
        memoryDao?.deleteById(id)
    }

    suspend fun clearAllMemories() {
        memoryDao?.clearAll()
    }
}
