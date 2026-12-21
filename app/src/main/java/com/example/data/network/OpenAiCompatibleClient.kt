package com.example.data.network

import com.example.data.model.AgentActionCommand
import com.example.data.model.ScreenSnapshot
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.ConnectionPool
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.TimeUnit

data class ConnectionTestResult(
    val success: Boolean,
    val latencyMs: Long,
    val modelCount: Int,
    val message: String,
)

class OpenAiCompatibleClient(
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectionPool(ConnectionPool(5, 5, TimeUnit.MINUTES))
        .protocols(listOf(Protocol.HTTP_2, Protocol.HTTP_1_1))
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(25, TimeUnit.SECONDS)
        .build(),
) {

    private val moshi: Moshi = Moshi.Builder()
        .addLast(KotlinJsonAdapterFactory())
        .build()

    private val actionAdapter = moshi.adapter(AgentActionCommand::class.java)
    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()
    private val partialThoughtRegex = Regex(""""thought"\s*:\s*"((?:\\.|[^"\\])*)""")
    private val trailingCommaRegex = Regex(""",\s*([}\]])""")

    private class ToolCallBuffer {
        var name: String = ""
        val arguments = StringBuilder()
    }

    private data class ParsedStreamPayload(
        val content: String,
        val toolCalls: List<Pair<String, String>>,
        val finishReason: String,
        val refusal: String,
        val reasoningSnippet: String,
    )

    suspend fun fetchModels(baseUrl: String, apiKey: String): Result<List<String>> =
        withContext(Dispatchers.IO) {
            val validation = UrlValidator.validateBaseUrl(baseUrl)
            if (validation is UrlValidationResult.Invalid) {
                return@withContext Result.failure(IllegalArgumentException(validation.reason))
            }
            val cleanBase = (validation as UrlValidationResult.Valid).normalizedUrl
            val requestBuilder = Request.Builder()
                .url("$cleanBase/models")
                .header("Accept", "application/json")
                .get()
            if (apiKey.isNotBlank()) {
                requestBuilder.header("Authorization", "Bearer ${apiKey.trim()}")
            }
            runCatching {
                httpClient.newCall(requestBuilder.build()).execute().use { response ->
                    val bodyStr = response.body?.string().orEmpty()
                    if (!response.isSuccessful) {
                        throw IllegalStateException(formatHttpError(response.code, bodyStr))
                    }
                    val root = JSONObject(bodyStr)
                    val data = root.optJSONArray("data") ?: JSONArray()
                    val models = mutableListOf<String>()
                    for (i in 0 until data.length()) {
                        val item = data.optJSONObject(i) ?: continue
                        val id = item.optString("id").trim()
                        if (id.isNotEmpty()) models.add(id)
                    }
                    models.distinct().sorted()
                }
            }
        }

    suspend fun testConnection(baseUrl: String, apiKey: String): ConnectionTestResult =
        withContext(Dispatchers.IO) {
            val start = System.currentTimeMillis()
            val result = fetchModels(baseUrl, apiKey)
            val latency = (System.currentTimeMillis() - start).coerceAtLeast(1L)
            result.fold(
                onSuccess = { models ->
                    ConnectionTestResult(
                        success = true,
                        latencyMs = latency,
                        modelCount = models.size,
                        message = if (models.isNotEmpty()) {
                            "Connexion réussie (${models.size} modèles disponibles)"
                        } else {
                            "Serveur joignable"
                        },
                    )
                },
                onFailure = { error ->
                    ConnectionTestResult(
                        success = false,
                        latencyMs = latency,
                        modelCount = 0,
                        message = error.message ?: "Échec de la connexion",
                    )
                },
            )
        }

    suspend fun transcribeAudio(
        baseUrl: String,
        apiKey: String,
        model: String,
        audioFile: File,
        language: String = "fr",
    ): Result<String> = withContext(Dispatchers.IO) {
        val validation = UrlValidator.validateBaseUrl(baseUrl)
        if (validation is UrlValidationResult.Invalid) {
            return@withContext Result.failure(IllegalArgumentException(validation.reason))
        }
        val cleanBase = (validation as UrlValidationResult.Valid).normalizedUrl
        if (model.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("Aucun modèle STT sélectionné."))
        }
        if (!audioFile.exists() || audioFile.length() == 0L) {
            return@withContext Result.failure(IllegalArgumentException("Fichier audio vide."))
        }
        val multipart = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart("model", model.trim())
            .addFormDataPart("language", language)
            .addFormDataPart("response_format", "json")
            .addFormDataPart(
                "file",
                audioFile.name,
                audioFile.asRequestBody("audio/mp4".toMediaType()),
            )
            .build()

        val requestBuilder = Request.Builder()
            .url("$cleanBase/audio/transcriptions")
            .header("Accept", "application/json")
            .post(multipart)
        if (apiKey.isNotBlank()) {
            requestBuilder.header("Authorization", "Bearer ${apiKey.trim()}")
        }
        runCatching {
            httpClient.newCall(requestBuilder.build()).execute().use { response ->
                val bodyStr = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    throw IllegalStateException(formatHttpError(response.code, bodyStr))
                }
                val text = JSONObject(bodyStr).optString("text").trim()
                if (text.isEmpty()) throw IllegalStateException("Transcription vide.")
                text
            }
        }
    }

    suspend fun requestNextAction(
        baseUrl: String,
        apiKey: String,
        model: String,
        userGoal: String,
        snapshot: ScreenSnapshot,
        recentHistory: List<String>,
        steeringNote: String?,
        supportsVision: Boolean,
        includeUiHierarchy: Boolean,
        temperature: Float,
        maxTokens: Int,
        systemPromptAddon: String,
        includeInstalledApps: Boolean = true,
        agentRole: String = "SINGLE",
        activeSubGoal: String? = null,
        escalationReason: String? = null,
        onStreamingThought: ((String) -> Unit)? = null,
        onLatencyMeasured: ((Long) -> Unit)? = null,
    ): Result<AgentActionCommand> = withContext(Dispatchers.IO) {
        val validation = UrlValidator.validateBaseUrl(baseUrl)
        if (validation is UrlValidationResult.Invalid) {
            return@withContext Result.failure(IllegalArgumentException(validation.reason))
        }
        val cleanBase = (validation as UrlValidationResult.Valid).normalizedUrl
        if (model.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("Aucun modèle sélectionné."))
        }

        val reqStartMs = System.currentTimeMillis()
        runCatching {
            val baseMessages = buildMessages(
                userGoal = userGoal,
                snapshot = snapshot,
                recentHistory = recentHistory,
                steeringNote = steeringNote,
                supportsVision = supportsVision,
                includeUiHierarchy = includeUiHierarchy,
                includeInstalledApps = includeInstalledApps,
                systemPromptAddon = systemPromptAddon,
                agentRole = agentRole,
                activeSubGoal = activeSubGoal,
                escalationReason = escalationReason,
            )
            var currentMessages = baseMessages
            var useMaxCompletionTokens = false
            var includeTemperature = true
            var useStreaming = true
            var useJsonResponseFormat = true
            var effectiveMaxTokens = maxTokens.coerceIn(512, 4096)
            var didEmptyOrInvalidRetry = false
            var lastError: Throwable? = null

            for (attempt in 0 until 6) {
                val payload = JSONObject().apply {
                    put("model", model.trim())
                    if (includeTemperature) {
                        put("temperature", temperature.toDouble())
                    }
                    if (useMaxCompletionTokens) {
                        put("max_completion_tokens", effectiveMaxTokens)
                    } else {
                        put("max_tokens", effectiveMaxTokens)
                    }
                    if (useJsonResponseFormat) {
                        put("response_format", JSONObject().put("type", "json_object"))
                    }
                    if (useStreaming) {
                        put("stream", true)
                    }
                    put("messages", currentMessages)
                }

                val requestBuilder = Request.Builder()
                    .url("$cleanBase/chat/completions")
                    .header("Accept", if (useStreaming) "text/event-stream, application/json" else "application/json")
                    .post(payload.toString().toRequestBody(jsonMediaType))
                if (apiKey.isNotBlank()) {
                    requestBuilder.header("Authorization", "Bearer ${apiKey.trim()}")
                }
                if (cleanBase.contains("openrouter.ai")) {
                    requestBuilder.header("X-Title", "SkyPilot Android Agent")
                }

                val outcome = httpClient.newCall(requestBuilder.build()).execute().use { resp ->
                    val code = resp.code
                    val contentType = resp.header("Content-Type").orEmpty().lowercase()
                    if (code in 200..299) {
                        val isEventStream = useStreaming && (
                            contentType.contains("text/event-stream") ||
                                contentType.contains("event-stream")
                            )
                        val parsed = if (isEventStream) {
                            readSsePayload(resp.body?.source(), onStreamingThought)
                        } else {
                            val rawBody = resp.body?.string().orEmpty()
                            if (rawBody.trimStart().startsWith("data:")) {
                                readSsePayloadFromString(rawBody, onStreamingThought)
                            } else {
                                extractPayloadFromJsonResponse(rawBody)
                            }
                        }
                        StreamOutcome.Payload(parsed)
                    } else {
                        StreamOutcome.HttpError(code, resp.body?.string().orEmpty())
                    }
                }

                when (outcome) {
                    is StreamOutcome.Payload -> {
                        val commandResult = runCatching { resolveCommandFromPayload(outcome.data) }
                        if (commandResult.isSuccess) {
                            val elapsed = (System.currentTimeMillis() - reqStartMs).coerceAtLeast(1L)
                            onLatencyMeasured?.invoke(elapsed)
                            return@runCatching commandResult.getOrThrow()
                        }

                        lastError = commandResult.exceptionOrNull()
                        if (!didEmptyOrInvalidRetry) {
                            didEmptyOrInvalidRetry = true
                            useStreaming = false
                            effectiveMaxTokens = maxOf(effectiveMaxTokens, 2048).coerceAtMost(4096)
                            currentMessages = JSONArray(baseMessages.toString()).apply {
                                put(
                                    JSONObject()
                                        .put("role", "user")
                                        .put(
                                            "content",
                                            "IMPORTANT : Ta réponse précédente était vide ou invalide. " +
                                                "N'émets AUCUN appel d'outil externe. Réponds UNIQUEMENT par un seul objet JSON valide et compact " +
                                                "commençant par {\"thought\":\"...\",\"action\":\"...\"}. " +
                                                "Pour dessiner, utilise action=\"draw_path\" avec strokes=[[[x,y],...]] (8 à 20 points max par trait).",
                                        ),
                                )
                            }
                            continue
                        }
                        break
                    }
                    is StreamOutcome.HttpError -> {
                        val lowerBody = outcome.body.lowercase()
                        if (outcome.code == 400 && useJsonResponseFormat && lowerBody.contains("response_format")) {
                            useJsonResponseFormat = false
                            continue
                        }
                        if (outcome.code == 400 && useStreaming && lowerBody.contains("stream")) {
                            useStreaming = false
                            continue
                        }
                        if (outcome.code == 400 && !useMaxCompletionTokens && lowerBody.contains("max_completion_tokens")) {
                            useMaxCompletionTokens = true
                            continue
                        }
                        if (outcome.code == 400 && includeTemperature && lowerBody.contains("temperature")) {
                            includeTemperature = false
                            continue
                        }
                        lastError = IllegalStateException(formatHttpError(outcome.code, outcome.body))
                        break
                    }
                }
            }
            throw lastError ?: IllegalStateException("Échec de la requête modèle.")
        }
    }

    private sealed interface StreamOutcome {
        data class Payload(val data: ParsedStreamPayload) : StreamOutcome
        data class HttpError(val code: Int, val body: String) : StreamOutcome
    }

    private fun readSsePayload(
        source: okio.BufferedSource?,
        onStreamingThought: ((String) -> Unit)?,
    ): ParsedStreamPayload {
        if (source == null) return ParsedStreamPayload("", emptyList(), "", "", "")
        val accumulated = StringBuilder()
        val reasoning = StringBuilder()
        val refusal = StringBuilder()
        val toolCallBuffers = linkedMapOf<Int, ToolCallBuffer>()
        var finishReason = ""
        var lastThoughtSent = ""

        while (!source.exhausted()) {
            val line = source.readUtf8Line() ?: break
            val shouldStop = processSseLine(
                rawLine = line,
                accumulated = accumulated,
                reasoning = reasoning,
                refusal = refusal,
                toolCallBuffers = toolCallBuffers,
                onFinishReason = { if (it.isNotBlank()) finishReason = it },
                onStreamingThought = onStreamingThought,
                getLastThought = { lastThoughtSent },
                onThoughtTracker = { lastThoughtSent = it },
            )
            if (shouldStop) break
            if (toolCallBuffers.isEmpty() && isCompleteActionJson(accumulated)) break
        }
        return ParsedStreamPayload(
            content = accumulated.toString(),
            toolCalls = toolCallBuffers.values.map { it.name to it.arguments.toString() },
            finishReason = finishReason,
            refusal = refusal.toString(),
            reasoningSnippet = reasoning.toString().take(120),
        )
    }

    private fun readSsePayloadFromString(
        rawBody: String,
        onStreamingThought: ((String) -> Unit)?,
    ): ParsedStreamPayload {
        val accumulated = StringBuilder()
        val reasoning = StringBuilder()
        val refusal = StringBuilder()
        val toolCallBuffers = linkedMapOf<Int, ToolCallBuffer>()
        var finishReason = ""
        var lastThoughtSent = ""

        for (line in rawBody.lineSequence()) {
            val shouldStop = processSseLine(
                rawLine = line,
                accumulated = accumulated,
                reasoning = reasoning,
                refusal = refusal,
                toolCallBuffers = toolCallBuffers,
                onFinishReason = { if (it.isNotBlank()) finishReason = it },
                onStreamingThought = onStreamingThought,
                getLastThought = { lastThoughtSent },
                onThoughtTracker = { lastThoughtSent = it },
            )
            if (shouldStop) break
            if (toolCallBuffers.isEmpty() && isCompleteActionJson(accumulated)) break
        }
        return ParsedStreamPayload(
            content = accumulated.toString(),
            toolCalls = toolCallBuffers.values.map { it.name to it.arguments.toString() },
            finishReason = finishReason,
            refusal = refusal.toString(),
            reasoningSnippet = reasoning.toString().take(120),
        )
    }

    private fun processSseLine(
        rawLine: String,
        accumulated: StringBuilder,
        reasoning: StringBuilder,
        refusal: StringBuilder,
        toolCallBuffers: MutableMap<Int, ToolCallBuffer>,
        onFinishReason: (String) -> Unit,
        onStreamingThought: ((String) -> Unit)?,
        getLastThought: () -> String,
        onThoughtTracker: (String) -> Unit,
    ): Boolean {
        val line = rawLine.trim()
        if (!line.startsWith("data:")) return false
        val data = line.removePrefix("data:").trim()
        if (data.isEmpty()) return false
        if (data == "[DONE]") return true

        runCatching {
            val root = JSONObject(data)
            val choices = root.optJSONArray("choices") ?: return@runCatching
            if (choices.length() == 0) return@runCatching
            val choice = choices.getJSONObject(0)
            val fr = choice.optString("finish_reason").takeIf { it.isNotBlank() && it != "null" }
            if (fr != null) onFinishReason(fr)

            val container = choice.optJSONObject("delta") ?: choice.optJSONObject("message") ?: return@runCatching
            val text = extractTextContent(container)
            if (text.isNotEmpty()) {
                accumulated.append(text)
                if (onStreamingThought != null) {
                    val match = partialThoughtRegex.find(accumulated)
                    val thought = match?.groupValues?.getOrNull(1)
                        ?.replace("\\n", " ")
                        ?.replace("\\\"", "\"")
                        ?.replace("\\\\", "\\")
                        ?.trim()
                        .orEmpty()
                    if (thought.length >= 4 && thought != getLastThought()) {
                        onThoughtTracker(thought)
                        onStreamingThought.invoke(thought)
                    }
                }
            }
            val rc = container.optString("reasoning_content")
                .ifBlank { container.optString("reasoning") }
            if (rc.isNotEmpty() && rc != "null") {
                reasoning.append(rc)
                if (accumulated.isEmpty() && onStreamingThought != null && reasoning.length >= 12) {
                    val snippet = reasoning.toString().replace('\n', ' ').trim().take(70)
                    if (snippet != getLastThought()) {
                        onThoughtTracker(snippet)
                        onStreamingThought.invoke("…$snippet")
                    }
                }
            }
            val ref = container.optString("refusal")
            if (ref.isNotEmpty() && ref != "null") refusal.append(ref)

            val tcArray = container.optJSONArray("tool_calls")
            if (tcArray != null) {
                for (i in 0 until tcArray.length()) {
                    val tc = tcArray.optJSONObject(i) ?: continue
                    val idx = tc.optInt("index", i)
                    val buf = toolCallBuffers.getOrPut(idx) { ToolCallBuffer() }
                    val fn = tc.optJSONObject("function") ?: continue
                    val fnName = fn.optString("name")
                    if (fnName.isNotBlank() && fnName != "null") buf.name = fnName
                    val fnArgs = fn.optString("arguments")
                    if (fnArgs.isNotEmpty() && fnArgs != "null") buf.arguments.append(fnArgs)
                }
            }
            // Legacy function_call fallback
            val legacyFn = container.optJSONObject("function_call")
            if (legacyFn != null) {
                val buf = toolCallBuffers.getOrPut(0) { ToolCallBuffer() }
                val fnName = legacyFn.optString("name")
                if (fnName.isNotBlank() && fnName != "null") buf.name = fnName
                val fnArgs = legacyFn.optString("arguments")
                if (fnArgs.isNotEmpty() && fnArgs != "null") buf.arguments.append(fnArgs)
            }
        }
        return false
    }

    private fun isCompleteActionJson(buffer: CharSequence): Boolean {
        if (!isBalancedJsonObject(buffer)) return false
        return buffer.contains("\"action\"") || buffer.contains("\"actions\"")
    }

    private fun isBalancedJsonObject(buffer: CharSequence): Boolean {
        var started = false
        var depth = 0
        var inString = false
        var escaped = false
        for (i in 0 until buffer.length) {
            val c = buffer[i]
            if (escaped) {
                escaped = false
                continue
            }
            if (c == '\\' && inString) {
                escaped = true
                continue
            }
            if (c == '"') {
                inString = !inString
                continue
            }
            if (inString) continue
            if (c == '{') {
                started = true
                depth++
            } else if (c == '}' && started) {
                depth--
                if (depth == 0) return true
            }
        }
        return false
    }

    private fun extractPayloadFromJsonResponse(rawBody: String): ParsedStreamPayload {
        val root = JSONObject(rawBody)
        val choices = root.optJSONArray("choices")
            ?: throw IllegalStateException("Réponse API sans champ 'choices'.")
        if (choices.length() == 0) {
            throw IllegalStateException("Le modèle n'a retourné aucune action.")
        }
        val choice = choices.getJSONObject(0)
        val finishReason = choice.optString("finish_reason").takeIf { it != "null" }.orEmpty()
        val messageObj = choice.optJSONObject("message")
            ?: throw IllegalStateException("Réponse API sans message.")
        val content = extractTextContent(messageObj)
        val refusal = messageObj.optString("refusal").takeIf { it != "null" }.orEmpty()
        val reasoning = messageObj.optString("reasoning_content")
            .ifBlank { messageObj.optString("reasoning") }
            .takeIf { it != "null" }
            .orEmpty()
            .take(120)

        val toolCalls = mutableListOf<Pair<String, String>>()
        val tcArray = messageObj.optJSONArray("tool_calls")
        if (tcArray != null) {
            for (i in 0 until tcArray.length()) {
                val tc = tcArray.optJSONObject(i) ?: continue
                val fn = tc.optJSONObject("function") ?: continue
                val name = fn.optString("name")
                val args = fn.optString("arguments")
                if (name.isNotBlank() || args.isNotBlank()) {
                    toolCalls.add(name to args)
                }
            }
        }
        messageObj.optJSONObject("function_call")?.let { fn ->
            val name = fn.optString("name")
            val args = fn.optString("arguments")
            if (name.isNotBlank() || args.isNotBlank()) {
                toolCalls.add(name to args)
            }
        }
        return ParsedStreamPayload(content, toolCalls, finishReason, refusal, reasoning)
    }

    private fun resolveCommandFromPayload(payload: ParsedStreamPayload): AgentActionCommand {
        if (payload.content.isNotBlank()) {
            val fromText = runCatching { parseActionFromContent(payload.content) }
            if (fromText.isSuccess) return fromText.getOrThrow()
            // If text wasn't valid JSON but tool_calls are present, fall back to tool_calls!
            if (payload.toolCalls.isEmpty()) {
                throw fromText.exceptionOrNull()!!
            }
        }

        if (payload.toolCalls.isNotEmpty()) {
            val commands = payload.toolCalls.mapNotNull { (name, args) ->
                parseToolCallToCommand(name, args)
            }
            if (commands.size == 1) return commands.first()
            if (commands.size > 1) {
                return AgentActionCommand(
                    thought = "Exécution de ${commands.size} actions",
                    action = "batch",
                    actions = commands.take(8),
                )
            }
        }

        val reasonDetail = when {
            payload.refusal.isNotBlank() -> "Refus du modèle : ${payload.refusal.take(90)}"
            payload.finishReason == "length" -> "Réponse tronquée (limite max_tokens atteinte)"
            payload.reasoningSnippet.isNotBlank() -> "Tokens consommés en réflexion sans JSON final"
            payload.finishReason.isNotBlank() -> "Réponse vide (raison: ${payload.finishReason})"
            else -> "Réponse vide du modèle"
        }
        throw IllegalStateException("Format JSON non reconnu ($reasonDetail).")
    }

    private fun parseToolCallToCommand(rawName: String, rawArgs: String): AgentActionCommand? {
        val mappedAction = mapToolNameToAction(rawName)
        val obj = runCatching { JSONObject(sanitizeJson(rawArgs).ifBlank { "{}" }) }.getOrNull() ?: return null
        if (!obj.has("action") || obj.optString("action").isBlank()) {
            obj.put("action", mappedAction)
        }
        return runCatching { parseActionObjectTolerantly(obj) }.getOrNull()
    }

    private fun mapToolNameToAction(rawName: String): String =
        when (rawName.trim().lowercase()) {
            "draw", "draw_path", "draw_stroke", "draw_strokes", "sketch", "freehand", "stroke", "paint" -> "draw_path"
            "click", "tap", "left_click", "mouse_click", "press", "touch" -> "tap"
            "double_click", "double_tap" -> "double_tap"
            "long_press", "hold" -> "long_press"
            "rapid_tap", "rapid_click", "burst_tap", "cps_tap", "multi_tap", "spam_click", "spam_tap" -> "rapid_tap"
            "swipe", "drag", "drag_and_drop", "scroll", "move_drag" -> "swipe"
            "type", "type_text", "input_text", "write", "enter_text" -> "type"
            "open_app", "launch_app", "open" -> "open_app"
            "annotate", "highlight", "mark", "callout" -> "annotate"
            "clear_annotations", "clear_screen" -> "clear_annotations"
            "back", "key_back", "go_back" -> "key_back"
            "home", "key_home", "go_home" -> "key_home"
            "recents", "key_recents" -> "key_recents"
            "done", "finish", "complete" -> "done"
            "fail", "error", "abort" -> "fail"
            else -> "wait"
        }

    private fun extractTextContent(messageObj: JSONObject): String {
        val raw = messageObj.opt("content")
        return when (raw) {
            is String -> raw
            is JSONArray -> buildString {
                for (i in 0 until raw.length()) {
                    val part = raw.optJSONObject(i) ?: continue
                    val txt = part.optString("text")
                    if (txt.isNotEmpty()) append(txt)
                }
            }
            null -> ""
            else -> ""
        }
    }

    private fun buildMessages(
        userGoal: String,
        snapshot: ScreenSnapshot,
        recentHistory: List<String>,
        steeringNote: String?,
        supportsVision: Boolean,
        includeUiHierarchy: Boolean,
        includeInstalledApps: Boolean,
        systemPromptAddon: String,
        agentRole: String = "SINGLE",
        activeSubGoal: String? = null,
        escalationReason: String? = null,
    ): JSONArray {
        val normalizedRole = agentRole.trim().uppercase()
        val systemPrompt = buildString {
            when (normalizedRole) {
                "PLANNER" -> {
                    appendLine("Tu es le PLANIFICATEUR STRATÉGIQUE de SkyPilot (architecture 3 modèles style Skydive).")
                    appendLine("Ton rôle : comprendre la tâche globale, l'écran actuel, définir un sous-objectif tactique clair \"sub_goal\" pour le modèle de décision ultra-rapide, et fournir la première action concrète.")
                    appendLine("Tu peux ajouter \"spoken_reply\" (phrase très courte en français, max 12 mots) pour informer l'utilisateur à l'oral.")
                }
                "DECISION" -> {
                    appendLine("Tu es le DÉCIDEUR RÉFLEXE ultra-rapide de SkyPilot (architecture 3 modèles style Skydive).")
                    appendLine("Ton rôle : exécuter IMMÉDIATEMENT le sous-objectif actif avec une latence minimale en JSON compact.")
                    appendLine("Si l'écran est inattendu, bloqué ou nécessite une replanification complexe, renvoie {\"thought\":\"raison courte\",\"action\":\"wait\",\"escalate\":true} pour réveiller le Planificateur.")
                }
                else -> {
                    appendLine("Tu es SkyPilot, un agent de contrôle, dessin et annotation d'écran Android temps réel (style Skydive).")
                }
            }
            appendLine("Réponds EXCLUSIVEMENT avec un objet JSON valide (sans markdown, sans texte autour, JAMAIS d'appel d'outil externe). Commence par \"thought\" très court en français.")
            appendLine("Coordonnées x, y, end_x, end_y et points normalisées entre 0 et 1000.")
            appendLine("Schéma JSON strict :")
            appendLine("""{"thought":"court","sub_goal":"sous-étape courte","escalate":false,"spoken_reply":"","action":"open_app|tap|rapid_tap|double_tap|long_press|swipe|draw_path|type|key_back|key_home|key_recents|wait|annotate|clear_annotations|done|fail","x":500,"y":500,"end_x":500,"end_y":200,"count":1,"duration_ms":0,"interval_ms":40,"points":[[200,300],[400,350]],"strokes":[],"text":"","label":"action courte","box":[100,100,900,300],"annotation_type":"box|circle|arrow|label","keep_annotations":true,"actions":[],"requires_confirmation":false,"confirmation_reason":""}""")
            if (normalizedRole == "DECISION") {
                appendLine("Règles rapides : open_app(text), tap(x,y), rapid_tap(x,y,duration_ms=5000,interval_ms=35), draw_path(strokes), swipe, type(text), annotate(box,annotation_type,label), clear_annotations, done, ou escalate=true.")
                appendLine("Enchaîne jusqu'à 4 actions sûres dans \"actions\" si évident. Mets requires_confirmation=true avant envoi/paiement/suppression.")
            } else {
                appendLine("Règles clés :")
                appendLine("- OUVRIR UNE APP : action='open_app' avec text='<nom exact de l'app>'.")
                appendLine("- DESSINER À LA MAIN (Kleki, Paint, toile, croquis, signature) : utilise action='draw_path' avec \"strokes\": [[[x1,y1],[x2,y2],...], ...] (jusqu'à 8 traits lissés, 6 à 18 points par trait, reste concis pour éviter toute troncature !). N'utilise JAMAIS de tool_calls externes.")
                appendLine("- TEST CPS / CLICS RAPIDES (cpstest.org, clics répétés) : utilise action='rapid_tap' avec x, y, duration_ms=5000 (ou count=50..200) et interval_ms=35. Cela clique en rafale à 15-25 CPS sans latence réseau !")
                appendLine("- ANNOTATIONS (style Skydive) : action='annotate' avec box=[x1,y1,x2,y2], annotation_type='box'|'circle'|'arrow'|'label', label='...' et keep_annotations=true. action='clear_annotations' efface tout.")
                appendLine("- Tu peux enchaîner jusqu'à 4 actions sûres dans \"actions\": [{...}, ...] pour réduire la latence.")
                appendLine("- Action irréversible (envoi, suppression, paiement) : mets requires_confirmation=true.")
                appendLine("- Applique immédiatement toute INSTRUCTION PRIORITAIRE EN DIRECT (vocale ou écrite).")
                appendLine("- Objectif atteint : renvoie action='done' avec un résumé dans thought.")
            }
            if (systemPromptAddon.isNotBlank()) {
                appendLine("Consignes supplémentaires : ${systemPromptAddon.trim()}")
            }
        }

        val effectiveSnapshot = if (includeInstalledApps) snapshot else snapshot.copy(installedApps = emptyList())
        val userText = buildString {
            appendLine("Objectif utilisateur : $userGoal")
            if (!activeSubGoal.isNullOrBlank()) {
                appendLine("SOUS-OBJECTIF ACTIF : $activeSubGoal")
            }
            if (!escalationReason.isNullOrBlank() && normalizedRole == "PLANNER") {
                appendLine("ESCALADE DU DÉCIDEUR : $escalationReason")
            }
            if (!steeringNote.isNullOrBlank()) {
                appendLine("INSTRUCTION PRIORITAIRE EN DIRECT : $steeringNote")
            }
            if (recentHistory.isNotEmpty()) {
                val maxHist = if (normalizedRole == "DECISION") 3 else 5
                appendLine("Historique récent :")
                recentHistory.takeLast(maxHist).forEach { appendLine("- $it") }
            }
            if (includeUiHierarchy) {
                appendLine()
                appendLine(effectiveSnapshot.toCompactUiSummary())
            }
            appendLine("Renvoie uniquement le JSON.")
        }

        val userContent: Any = if (supportsVision && !snapshot.screenshotBase64Jpeg.isNullOrBlank()) {
            JSONArray().apply {
                put(JSONObject().put("type", "text").put("text", userText))
                put(
                    JSONObject()
                        .put("type", "image_url")
                        .put(
                            "image_url",
                            JSONObject().put(
                                "url",
                                "data:image/jpeg;base64,${snapshot.screenshotBase64Jpeg}",
                            ),
                        ),
                )
            }
        } else {
            userText
        }

        return JSONArray().apply {
            put(JSONObject().put("role", "system").put("content", systemPrompt))
            put(JSONObject().put("role", "user").put("content", userContent))
        }
    }

    internal fun parseActionFromContent(rawContent: String): AgentActionCommand {
        val cleaned = sanitizeJson(rawContent)
        if (cleaned.isEmpty()) {
            throw IllegalStateException("Format JSON non reconnu (réponse vide).")
        }

        // Bare JSON array of actions -> wrap as batch command
        if (cleaned.startsWith("[")) {
            val arr = runCatching { JSONArray(cleaned) }.getOrNull()
            if (arr != null && arr.length() > 0) {
                val list = (0 until minOf(arr.length(), 8)).mapNotNull { i ->
                    arr.optJSONObject(i)?.let { runCatching { parseActionObjectTolerantly(it) }.getOrNull() }
                }
                if (list.isNotEmpty()) {
                    return AgentActionCommand(
                        thought = list.first().thought.ifBlank { "Exécution de ${list.size} actions" },
                        action = "batch",
                        actions = list,
                    )
                }
            }
        }

        val jsonStart = cleaned.indexOf('{')
        val jsonEnd = cleaned.lastIndexOf('}')
        if (jsonStart == -1 || jsonEnd <= jsonStart) {
            val preview = cleaned.take(60).replace('\n', ' ')
            throw IllegalStateException("Format JSON non reconnu (${preview.ifBlank { "réponse vide" }}).")
        }
        val slice = sanitizeJson(cleaned.substring(jsonStart, jsonEnd + 1))

        val strict = runCatching { actionAdapter.fromJson(slice) }.getOrNull()
        if (strict != null) return strict

        // Tolerant JSONObject fallback (handles [{"x":..,"y":..}], flat points, alternate aliases)
        val obj = runCatching { JSONObject(slice) }.getOrNull()
            ?: throw IllegalStateException("Impossible de décoder l'action retournée.")
        return parseActionObjectTolerantly(obj)
    }

    private fun parseActionObjectTolerantly(obj: JSONObject): AgentActionCommand {
        val rawAction = obj.optString("action").ifBlank { obj.optString("type") }.ifBlank { "wait" }
        val normalized = mapToolNameToAction(rawAction)
        val x = obj.optIntOrNull("x") ?: obj.optIntOrNull("start_x") ?: obj.optIntOrNull("x1")
        val y = obj.optIntOrNull("y") ?: obj.optIntOrNull("start_y") ?: obj.optIntOrNull("y1")
        val endX = obj.optIntOrNull("end_x") ?: obj.optIntOrNull("to_x") ?: obj.optIntOrNull("x2")
        val endY = obj.optIntOrNull("end_y") ?: obj.optIntOrNull("to_y") ?: obj.optIntOrNull("y2")
        val count = obj.optIntOrNull("count") ?: obj.optIntOrNull("clicks") ?: obj.optIntOrNull("repeat")
        val durationMs = obj.optIntOrNull("duration_ms") ?: obj.optIntOrNull("duration")
        val intervalMs = obj.optIntOrNull("interval_ms") ?: obj.optIntOrNull("delay_ms")

        val points = parsePointsArray(
            obj.optJSONArray("points")
                ?: obj.optJSONArray("path")
                ?: obj.optJSONArray("coordinates")
                ?: obj.optJSONArray("coords"),
        )
        val strokes = parseStrokesArray(obj.optJSONArray("strokes") ?: obj.optJSONArray("paths"))
        val box = obj.optJSONArray("box")?.let { arr ->
            if (arr.length() == 4) (0 until 4).map { arr.optInt(it, 0) } else null
        }
        val nestedActions = obj.optJSONArray("actions")?.let { arr ->
            (0 until minOf(arr.length(), 8)).mapNotNull { idx ->
                arr.optJSONObject(idx)?.let { runCatching { parseActionObjectTolerantly(it) }.getOrNull() }
            }
        }
        return AgentActionCommand(
            thought = obj.optString("thought").takeIf { it != "null" }.orEmpty(),
            action = if (rawAction.equals("annotate", true) || rawAction.equals("batch", true) || rawAction.equals("wait", true)) rawAction else normalized,
            x = x,
            y = y,
            endX = endX,
            endY = endY,
            text = obj.optString("text").takeIf { it.isNotEmpty() && it != "null" },
            label = obj.optString("label").takeIf { it.isNotEmpty() && it != "null" },
            box = box,
            points = points?.takeIf { it.isNotEmpty() },
            strokes = strokes?.takeIf { it.isNotEmpty() },
            count = count,
            durationMs = durationMs,
            intervalMs = intervalMs,
            annotationType = obj.optString("annotation_type").takeIf { it.isNotEmpty() && it != "null" },
            keepAnnotations = obj.optBoolean("keep_annotations", true),
            skipScreenshot = obj.optBoolean("skip_screenshot", false),
            actions = nestedActions?.takeIf { it.isNotEmpty() },
            requiresConfirmation = obj.optBoolean("requires_confirmation", false),
            confirmationReason = obj.optString("confirmation_reason").takeIf { it.isNotEmpty() && it != "null" },
            subGoal = obj.optString("sub_goal").takeIf { it.isNotEmpty() && it != "null" },
            escalate = obj.optBoolean("escalate", false),
            spokenReply = obj.optString("spoken_reply").takeIf { it.isNotEmpty() && it != "null" },
        )
    }

    private fun parsePointsArray(arr: JSONArray?): List<List<Int>>? {
        if (arr == null || arr.length() == 0) return null
        val first = arr.opt(0)
        return when (first) {
            is JSONArray -> buildList {
                for (i in 0 until arr.length()) {
                    val p = arr.optJSONArray(i) ?: continue
                    if (p.length() >= 2) add(listOf(p.optInt(0), p.optInt(1)))
                }
            }
            is JSONObject -> buildList {
                for (i in 0 until arr.length()) {
                    val p = arr.optJSONObject(i) ?: continue
                    add(listOf(p.optInt("x", 0), p.optInt("y", 0)))
                }
            }
            is Number -> buildList {
                var i = 0
                while (i + 1 < arr.length()) {
                    add(listOf(arr.optInt(i), arr.optInt(i + 1)))
                    i += 2
                }
            }
            else -> null
        }
    }

    private fun parseStrokesArray(arr: JSONArray?): List<List<List<Int>>>? {
        if (arr == null || arr.length() == 0) return null
        val strokes = mutableListOf<List<List<Int>>>()
        for (i in 0 until arr.length()) {
            val pts = parsePointsArray(arr.optJSONArray(i))
            if (!pts.isNullOrEmpty() && pts.size >= 2) {
                strokes.add(pts)
            }
        }
        return strokes.takeIf { it.isNotEmpty() }
    }

    private fun JSONObject.optIntOrNull(key: String): Int? =
        if (has(key) && !isNull(key)) {
            runCatching { getDouble(key).toInt() }.getOrNull()
        } else {
            null
        }

    private fun sanitizeJson(raw: String): String =
        raw.trim()
            .removePrefix("```json")
            .removePrefix("```JSON")
            .removePrefix("```")
            .removeSuffix("```")
            .trim()
            .replace(trailingCommaRegex, "$1")

    private fun formatHttpError(code: Int, body: String): String {
        val snippet = runCatching {
            val obj = JSONObject(body)
            obj.optJSONObject("error")?.optString("message")
                ?.takeIf { it.isNotBlank() }
                ?: obj.optString("message").takeIf { it.isNotBlank() }
        }.getOrNull()
        return when (code) {
            401 -> "Clé API invalide ou expirée (401)."
            403 -> "Accès refusé par le fournisseur (403)."
            404 -> "Endpoint ou modèle introuvable (404)."
            429 -> "Quota ou limite atteinte (429)."
            in 500..599 -> "Erreur serveur fournisseur ($code)."
            else -> snippet?.take(120) ?: "Erreur HTTP $code"
        }
    }
}
