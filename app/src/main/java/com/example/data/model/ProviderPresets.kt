package com.example.data.model

data class ProviderPreset(
    val id: String,
    val label: String,
    val defaultBaseUrl: String,
    val suggestedModel: String,
    val requiresApiKey: Boolean,
    val supportsVisionByDefault: Boolean,
    val hint: String,
)

object ProviderPresets {
    val all: List<ProviderPreset> = listOf(
        ProviderPreset(
            id = "arena",
            label = "Arena AI",
            defaultBaseUrl = "https://api.arena.ai/v1",
            suggestedModel = "gpt-6.3-astra",
            requiresApiKey = true,
            supportsVisionByDefault = true,
            hint = "Plateforme Arena AI (platform.arena.ai) — GPT-6.3 Astra et modèles multimodaux",
        ),
        ProviderPreset(
            id = "openrouter",
            label = "OpenRouter",
            defaultBaseUrl = "https://openrouter.ai/api/v1",
            suggestedModel = "qwen/qwen2.5-vl-72b-instruct",
            requiresApiKey = true,
            supportsVisionByDefault = true,
            hint = "Accès unifié aux modèles open source et vision (Qwen VL, Llama, DeepSeek…)",
        ),
        ProviderPreset(
            id = "openai",
            label = "OpenAI",
            defaultBaseUrl = "https://api.openai.com/v1",
            suggestedModel = "gpt-4.1-mini",
            requiresApiKey = true,
            supportsVisionByDefault = true,
            hint = "API officielle compatible vision haute précision",
        ),
        ProviderPreset(
            id = "groq",
            label = "Groq",
            defaultBaseUrl = "https://api.groq.com/openai/v1",
            suggestedModel = "meta-llama/llama-4-scout-17b-16e-instruct",
            requiresApiKey = true,
            supportsVisionByDefault = true,
            hint = "Inférence ultra-rapide pour pilotage réactif",
        ),
        ProviderPreset(
            id = "together",
            label = "Together AI",
            defaultBaseUrl = "https://api.together.xyz/v1",
            suggestedModel = "meta-llama/Llama-Vision-Free",
            requiresApiKey = true,
            supportsVisionByDefault = true,
            hint = "Modèles open source Llama Vision et Qwen",
        ),
        ProviderPreset(
            id = "mistral",
            label = "Mistral AI",
            defaultBaseUrl = "https://api.mistral.ai/v1",
            suggestedModel = "pixtral-12b-2409",
            requiresApiKey = true,
            supportsVisionByDefault = true,
            hint = "Pixtral et modèles européens compatibles OpenAI",
        ),
        ProviderPreset(
            id = "ollama",
            label = "Ollama (local)",
            defaultBaseUrl = "http://10.0.2.2:11434/v1",
            suggestedModel = "qwen2.5vl:7b",
            requiresApiKey = false,
            supportsVisionByDefault = true,
            hint = "Serveur local auto-hébergé (localhost / 10.0.2.2 / vLLM)",
        ),
        ProviderPreset(
            id = "custom",
            label = "Personnalisé",
            defaultBaseUrl = "https://api.example.com/v1",
            suggestedModel = "",
            requiresApiKey = true,
            supportsVisionByDefault = true,
            hint = "Tout endpoint compatible /v1/chat/completions",
        ),
    )

    fun byId(id: String): ProviderPreset = all.firstOrNull { it.id == id } ?: all.last()
}
