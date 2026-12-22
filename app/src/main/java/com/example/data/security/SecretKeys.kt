package com.example.data.security

import com.example.BuildConfig
import com.example.data.repository.SkyPilotRepository

/**
 * Reads third-party API keys injected from the AI Studio Secrets panel into [BuildConfig]
 * via the Secrets Gradle Plugin (`.env` / `.env.example`), ignoring blank or placeholder values.
 */
object SecretKeys {
    fun arenaApiKey(): String = cleanSecret(BuildConfig.ARENA_API_KEY, "MY_ARENA_API_KEY")
    fun groqApiKey(): String = cleanSecret(BuildConfig.GROQ_API_KEY, "MY_GROQ_API_KEY")
    fun openRouterApiKey(): String = cleanSecret(BuildConfig.OPENROUTER_API_KEY, "MY_OPENROUTER_API_KEY")

    fun forPreset(presetId: String): String = when (presetId.trim().lowercase()) {
        "arena" -> arenaApiKey()
        "groq" -> groqApiKey()
        "openrouter" -> openRouterApiKey()
        else -> ""
    }

    fun forProfile(profileId: String, presetId: String = ""): String = when (profileId) {
        SkyPilotRepository.ARENA_PRESET_PROFILE_ID -> arenaApiKey()
        SkyPilotRepository.GROQ_PRESET_PROFILE_ID -> groqApiKey()
        SkyPilotRepository.OPENROUTER_PRESET_PROFILE_ID -> openRouterApiKey()
        else -> forPreset(presetId)
    }

    internal fun cleanSecret(raw: String, placeholder: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return ""
        if (trimmed.equals(placeholder, ignoreCase = true)) return ""
        if (trimmed.startsWith("MY_") && trimmed.endsWith("_KEY")) return ""
        return trimmed
    }
}
