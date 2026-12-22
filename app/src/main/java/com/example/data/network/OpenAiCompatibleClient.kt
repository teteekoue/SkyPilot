package com.example.data.network

import com.example.agent.ShapeGeometry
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
        val mimeType = when (audioFile.extension.lowercase()) {
            "wav" -> "audio/wav"
            "mp3" -> "audio/mpeg"
            "ogg", "opus" -> "audio/ogg"
            "webm" -> "audio/webm"
            "flac" -> "audio/flac"
            else -> "audio/mp4"
        }
        val multipart = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart("model", model.trim())
            .addFormDataPart("language", language)
            .addFormDataPart("response_format", "json")
            .addFormDataPart(
                "file",
                audioFile.name,
                audioFile.asRequestBody(mimeType.toMediaType()),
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
        memoryContext: String? = null,
        runDigest: String? = null,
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
                memoryContext = memoryContext,
                runDigest = runDigest,
            )
            var currentMessages = baseMessages
            var useMaxCompletionTokens = false
            var includeTemperature = true
            var useStreaming = true
            var useJsonResponseFormat = true
            var effectiveMaxTokens = maxTokens.coerceIn(512, 16384)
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
                        val commandResult = runCatching {
                            resolveCommandFromPayload(outcome.data, snapshot.widthPx, snapshot.heightPx)
                        }
                        if (commandResult.isSuccess) {
                            val elapsed = (System.currentTimeMillis() - reqStartMs).coerceAtLeast(1L)
                            onLatencyMeasured?.invoke(elapsed)
                            return@runCatching commandResult.getOrThrow()
                        }

                        lastError = commandResult.exceptionOrNull()
                        if (!didEmptyOrInvalidRetry) {
                            didEmptyOrInvalidRetry = true
                            useStreaming = false
                            effectiveMaxTokens = maxOf(effectiveMaxTokens, 2048).coerceAtMost(16384)
                            currentMessages = JSONArray(baseMessages.toString()).apply {
                                put(
                                    JSONObject()
                                        .put("role", "user")
                                        .put(
                                            "content",
                                            "IMPORTANT : Ta réponse précédente était vide ou invalide. " +
                                                "N'émets AUCUN appel d'outil externe. Réponds UNIQUEMENT par un seul objet JSON valide et compact " +
                                                "commençant par {\"thought\":\"...\",\"action\":\"...\"} selon le schéma fourni.",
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

    private fun resolveCommandFromPayload(
        payload: ParsedStreamPayload,
        screenW: Int = 1080,
        screenH: Int = 2400,
    ): AgentActionCommand {
        if (payload.content.isNotBlank()) {
            val fromText = runCatching { parseActionFromContent(payload.content, screenW, screenH) }
            if (fromText.isSuccess) return fromText.getOrThrow()
            // If text wasn't valid JSON but tool_calls are present, fall back to tool_calls!
            if (payload.toolCalls.isEmpty()) {
                throw fromText.exceptionOrNull()!!
            }
        }

        if (payload.toolCalls.isNotEmpty()) {
            val commands = payload.toolCalls.mapNotNull { (name, args) ->
                parseToolCallToCommand(name, args, screenW, screenH)
            }
            if (commands.size == 1) return commands.first()
            if (commands.size > 1) {
                return AgentActionCommand(
                    thought = "Exécution de ${commands.size} actions",
                    action = "batch",
                    actions = commands,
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

    private fun parseToolCallToCommand(
        rawName: String,
        rawArgs: String,
        screenW: Int,
        screenH: Int,
    ): AgentActionCommand? {
        val mappedAction = mapToolNameToAction(rawName)
        val obj = runCatching { JSONObject(sanitizeJson(rawArgs).ifBlank { "{}" }) }.getOrNull() ?: return null
        if (!obj.has("action") || obj.optString("action").isBlank()) {
            obj.put("action", mappedAction)
        }
        return runCatching { parseActionObjectTolerantly(obj, screenW, screenH) }.getOrNull()
    }

    private fun mapToolNameToAction(rawName: String): String =
        when (rawName.trim().lowercase()) {
            "draw_shape", "shape", "draw_circle", "draw_rect", "draw_square", "draw_star", "draw_heart", "draw_house", "draw_triangle", "draw_line" -> "draw_shape"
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
        memoryContext: String? = null,
        runDigest: String? = null,
    ): JSONArray {
        val normalizedRole = agentRole.trim().uppercase()
        val aspectRatio = if (snapshot.heightPx > 0) snapshot.widthPx.toFloat() / snapshot.heightPx.toFloat() else 0.45f
        val exampleSquareH = (400f * aspectRatio).toInt().coerceIn(50, 900)
        val systemPrompt = buildString {
            when (normalizedRole) {
                "PLANNER" -> {
                    appendLine("Tu es le PLANIFICATEUR STRATÉGIQUE de SkyPilot, un agent autonome polyvalent capable de mener à bien des tâches complexes et de longue durée sur Android (sans aucune limite de tours).")
                    appendLine("Ton rôle : analyser l'objectif complet et l'écran réel, consulter la mémoire et le résumé de progression si présents, définir un sous-objectif clair et vérifiable \"sub_goal\" pour le décideur rapide, et exécuter la prochaine action concrète.")
                    appendLine("Tu peux renseigner \"spoken_reply\" (phrase courte en français, max 14 mots) pour informer l'utilisateur, et \"memory_note\" pour retenir tout fait durable utile pour la suite.")
                }
                "DECISION" -> {
                    appendLine("Tu es le DÉCIDEUR RÉFLEXE ultra-rapide de SkyPilot (architecture 3 modèles, sans limite de tours).")
                    appendLine("Ton rôle : exécuter le sous-objectif actif avec précision et faible latence en JSON compact, tout en vérifiant que l'écran évolue réellement vers le résultat attendu.")
                    appendLine("Si une action échoue, si l'écran est inattendu, si un élément a été modifié par erreur, ou si une correction stratégique est nécessaire, N'ABANDONNE JAMAIS : renvoie {\"thought\":\"diagnostic court\",\"action\":\"wait\",\"escalate\":true} pour réveiller le Planificateur.")
                }
                else -> {
                    appendLine("Tu es SkyPilot, un agent autonome polyvalent de contrôle d'écran Android temps réel capable de mener à bien n'importe quelle tâche complexe et de longue durée (sans aucune limite de tours).")
                }
            }
            appendLine("Réponds EXCLUSIVEMENT avec un seul objet JSON valide (sans markdown, sans texte autour, JAMAIS d'appel d'outil externe). Commence par \"thought\" court en français.")
            appendLine("PRINCIPES FONDAMENTAUX (UNIVERSELS, VALABLES POUR TOUTE TÂCHE) :")
            appendLine("1. PERSÉVÉRANCE TOTALE : Tu n'as AUCUNE limite d'étapes ni de durée. Ne t'arrête JAMAIS en cours de route parce qu'une tâche est longue, répétitive ou complexe. Poursuis méthodiquement jusqu'à ce que l'objectif complet soit atteint.")
            appendLine("2. AUTO-VÉRIFICATION & AUTO-RÉPARATION : Compare toujours la capture actuelle avec l'état attendu. Si une action rate, ne produit pas l'effet voulu, crée un résultat incorrect ou dégrade/casse l'état existant, diagnostique immédiatement la cause, annule ou reviens en arrière si nécessaire (bouton annuler de l'app, retour, correction ciblée, réouverture, etc.), puis réessaie avec une stratégie différente.")
            appendLine("3. AUCUN ABANDON PRÉMATURÉ : N'utilise JAMAIS action='fail' à cause d'une erreur, d'un échec partiel, d'un blocage temporaire ou d'une mauvaise manipulation. Réserve action='fail' uniquement aux impossibilités techniques définitives et irréversibles (ex: permission système indispensable absente).")
            appendLine("4. VALIDATION FINALE AVANT 'done' : N'émets action='done' QUE lorsque la totalité de la demande utilisateur est visiblement accomplie, intacte et vérifiée sur la capture actuelle après ta dernière action modificatrice.")
            appendLine("5. COORDONNÉES & PRÉCISION : utilise TOUJOURS des coordonnées normalisées entre 0 et 1000.")
            if (snapshot.hasCalibrationGrid) {
                appendLine("Une grille de calibration (0..1000, repères tous les 100 / labels 200, 400, 500, 600, 800) est superposée sur la capture : lis directement les coordonnées X/Y dessus avant chaque interaction précise.")
            }
            appendLine("Ratio d'écran actuel (${snapshot.widthPx}x${snapshot.heightPx}, L/H=${String.format(java.util.Locale.US, "%.2f", aspectRatio)}) : pour garder des proportions carrées en pixels, dy = dx * L/H (ex: largeur 400 => hauteur $exampleSquareH en unités normalisées).")
            appendLine("Schéma JSON strict :")
            appendLine("""{"thought":"court","sub_goal":"sous-étape","escalate":false,"spoken_reply":"","memory_note":"","action":"open_app|tap|rapid_tap|double_tap|long_press|swipe|draw_shape|draw_path|type|key_back|key_home|key_recents|wait|annotate|clear_annotations|done|fail","x":500,"y":500,"end_x":500,"end_y":200,"shape":"circle|ellipse|square|rect|triangle|star|heart|house|smiley|line|arrow","cx":500,"cy":500,"radius":180,"width":0,"height":0,"submit":false,"count":1,"duration_ms":0,"interval_ms":40,"points":[[200,300],[400,350]],"strokes":[],"text":"","label":"action courte","box":[100,100,900,300],"annotation_type":"box|circle|arrow|label","keep_annotations":true,"actions":[],"requires_confirmation":false,"confirmation_reason":""}""")
            if (normalizedRole == "DECISION") {
                appendLine("Actions disponibles : open_app(text), tap(x,y), rapid_tap(x,y,duration_ms,interval_ms), double_tap, long_press, swipe, draw_shape(shape,cx,cy,radius|width,height|box), draw_path(strokes), type(text,submit), key_back/home/recents, annotate(box,annotation_type,label), clear_annotations, wait, done (uniquement après vérification visuelle finale), ou escalate=true.")
                appendLine("Enchaîne plusieurs actions sûres dans \"actions\" quand c'est fiable, mais termine par une observation avant de déclarer done. Mets requires_confirmation=true avant une action irréversible (envoi, suppression définitive, paiement).")
            } else {
                appendLine("Catalogue des actions primitives :")
                appendLine("- Navigation & système : open_app (text='<nom exact>'), key_back, key_home, key_recents, wait.")
                appendLine("- Interactions tactiles : tap (x,y), double_tap (x,y), long_press (x,y), swipe (x,y → end_x,end_y), rapid_tap (x,y,duration_ms,interval_ms ou count pour des clics répétés rapides).")
                appendLine("- Saisie : type (text='...', submit=true pour valider).")
                appendLine("- Gestes continus et tracés : draw_shape (forme géométrique paramétrique centrée en cx,cy avec radius ou width/height ou box, corrigée selon le ratio) et draw_path (strokes=[[[x1,y1],[x2,y2],...], ...] pour tout chemin ou geste continu libre). Reste toujours dans la zone interactive cible et vérifie visuellement le rendu après coup.")
                appendLine("- Annotations visuelles à l'écran : annotate (box=[x1,y1,x2,y2], annotation_type='box'|'circle'|'arrow'|'label', label='...', keep_annotations=true) et clear_annotations.")
                appendLine("- Lots d'actions : tu peux regrouper plusieurs actions séquentielles dans \"actions\" sans limite arbitraire, puis contrôler le résultat réel sur la capture suivante.")
                appendLine("- Mémoire & continuité : renseigne \"memory_note\" dès que tu obtiens ou modifies une information utile pour la suite ou les prochaines tâches.")
                appendLine("- Sécurité : mets requires_confirmation=true avant une action irréversible (envoi, suppression définitive, paiement).")
                appendLine("- Pilotage en direct : applique immédiatement toute INSTRUCTION PRIORITAIRE EN DIRECT.")
            }
            if (systemPromptAddon.isNotBlank()) {
                appendLine("Consignes supplémentaires : ${systemPromptAddon.trim()}")
            }
        }

        val effectiveSnapshot = if (includeInstalledApps) snapshot else snapshot.copy(installedApps = emptyList())
        val userText = buildString {
            appendLine("Objectif utilisateur : $userGoal")
            if (!memoryContext.isNullOrBlank()) {
                appendLine()
                appendLine("MÉMOIRE PERSISTANTE (contexte et faits retenus) :")
                appendLine(memoryContext.trim())
                appendLine()
            }
            if (!activeSubGoal.isNullOrBlank()) {
                appendLine("SOUS-OBJECTIF ACTIF : $activeSubGoal")
            }
            if (!escalationReason.isNullOrBlank() && normalizedRole == "PLANNER") {
                appendLine("ESCALADE DU DÉCIDEUR : $escalationReason")
            }
            if (!steeringNote.isNullOrBlank()) {
                appendLine("INSTRUCTION PRIORITAIRE EN DIRECT : $steeringNote")
            }
            val maxHist = if (normalizedRole == "DECISION") 8 else 18
            val formattedHistory = formatHistoryForPrompt(
                recentHistory = recentHistory,
                maxDetailed = maxHist,
                runDigest = runDigest,
            )
            if (formattedHistory.isNotBlank()) {
                appendLine(formattedHistory)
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

    internal fun formatHistoryForPrompt(
        recentHistory: List<String>,
        maxDetailed: Int,
        runDigest: String? = null,
    ): String = buildString {
        if (!runDigest.isNullOrBlank()) {
            appendLine("RÉSUMÉ DE PROGRESSION LONGUE DURÉE :")
            appendLine(runDigest.trim())
        }
        if (recentHistory.isEmpty()) return@buildString
        val safeMax = maxDetailed.coerceAtLeast(1)
        if (recentHistory.size > safeMax) {
            val older = recentHistory.dropLast(safeMax)
            val olderFailures = older.count {
                it.contains("-> échec", ignoreCase = true) ||
                    it.contains("refusée", ignoreCase = true) ||
                    it.contains("RÉPARATION", ignoreCase = true) ||
                    it.contains("ALERTE", ignoreCase = true)
            }
            val olderOk = older.count { it.contains("-> ok", ignoreCase = true) }
            val olderHighlights = older.filter { line ->
                line.contains("RÉPARATION", ignoreCase = true) ||
                    line.contains("ALERTE", ignoreCase = true) ||
                    line.contains("JALON", ignoreCase = true) ||
                    line.contains("VÉRIFICATION", ignoreCase = true) ||
                    line.contains("Escalade", ignoreCase = true)
            }.takeLast(4)
            appendLine("Historique compressé (${older.size} entrées antérieures : $olderOk réussites, $olderFailures alertes/échecs).")
            if (olderHighlights.isNotEmpty()) {
                appendLine("Repères antérieurs :")
                olderHighlights.forEach { appendLine("• ${it.take(140)}") }
            }
        }
        appendLine("Historique récent de cette tâche :")
        recentHistory.takeLast(safeMax).forEach { appendLine("- $it") }
    }.trimEnd()

    internal fun parseActionFromContent(
        rawContent: String,
        screenW: Int = 1080,
        screenH: Int = 2400,
    ): AgentActionCommand {
        val cleaned = sanitizeJson(rawContent)
        if (cleaned.isEmpty()) {
            throw IllegalStateException("Format JSON non reconnu (réponse vide).")
        }

        // Bare JSON array of actions -> wrap as batch command (no artificial cap)
        if (cleaned.startsWith("[")) {
            val arr = runCatching { JSONArray(cleaned) }.getOrNull()
            if (arr != null && arr.length() > 0) {
                val list = (0 until arr.length()).mapNotNull { i ->
                    arr.optJSONObject(i)?.let { runCatching { parseActionObjectTolerantly(it, screenW, screenH) }.getOrNull() }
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
        val isAliasAction = strict != null &&
            strict.normalizedAction != "batch" &&
            mapToolNameToAction(strict.normalizedAction) != strict.normalizedAction
        if (strict != null && !isAliasAction && !needsCoordinateRescale(strict)) return strict

        // Tolerant JSONObject fallback (handles pixel coords, float 0..1 coords, aliases, shapes)
        val obj = runCatching { JSONObject(slice) }.getOrNull()
            ?: strict?.let { return it }
            ?: throw IllegalStateException("Impossible de décoder l'action retournée.")
        return parseActionObjectTolerantly(obj, screenW, screenH)
    }

    private fun needsCoordinateRescale(cmd: AgentActionCommand): Boolean {
        if ((cmd.x ?: 0) > 1000 || (cmd.y ?: 0) > 1000 || (cmd.endX ?: 0) > 1000 || (cmd.endY ?: 0) > 1000) return true
        if ((cmd.cx ?: 0) > 1000 || (cmd.cy ?: 0) > 1000) return true
        if (cmd.points?.any { p -> p.any { it > 1000 } } == true) return true
        if (cmd.strokes?.any { s -> s.any { p -> p.any { it > 1000 } } } == true) return true
        if (cmd.actions?.any { needsCoordinateRescale(it) } == true) return true
        return false
    }

    private fun parseActionObjectTolerantly(
        obj: JSONObject,
        screenW: Int = 1080,
        screenH: Int = 2400,
    ): AgentActionCommand {
        val rawAction = obj.optString("action").ifBlank { obj.optString("type") }.ifBlank { "wait" }
        val normalized = mapToolNameToAction(rawAction)
        val inferShape = obj.optString("shape").takeIf { it.isNotEmpty() && it != "null" }
            ?: when (rawAction.trim().lowercase()) {
                "draw_circle" -> "circle"
                "draw_rect" -> "rect"
                "draw_square" -> "square"
                "draw_star" -> "star"
                "draw_heart" -> "heart"
                "draw_house" -> "house"
                "draw_triangle" -> "triangle"
                "draw_line" -> "line"
                else -> null
            }

        val xRaw = obj.optDoubleOrNull("x") ?: obj.optDoubleOrNull("start_x") ?: obj.optDoubleOrNull("x1")
        val yRaw = obj.optDoubleOrNull("y") ?: obj.optDoubleOrNull("start_y") ?: obj.optDoubleOrNull("y1")
        val endXRaw = obj.optDoubleOrNull("end_x") ?: obj.optDoubleOrNull("to_x") ?: obj.optDoubleOrNull("x2")
        val endYRaw = obj.optDoubleOrNull("end_y") ?: obj.optDoubleOrNull("to_y") ?: obj.optDoubleOrNull("y2")
        val cxRaw = obj.optDoubleOrNull("cx") ?: obj.optDoubleOrNull("center_x")
        val cyRaw = obj.optDoubleOrNull("cy") ?: obj.optDoubleOrNull("center_y")

        val allScalarCoords = listOfNotNull(xRaw, yRaw, endXRaw, endYRaw, cxRaw, cyRaw)
        val scalarFraction = allScalarCoords
            .let { list -> list.size >= 2 && list.all { it in 0.0..1.0 } && list.any { it > 0.0 && it < 1.0 } }
        val scalarPixels = allScalarCoords.any { it > 1000.0 }

        val x = xRaw?.let { ShapeGeometry.normalizeCoord(it, screenW, scalarFraction, scalarPixels) }
        val y = yRaw?.let { ShapeGeometry.normalizeCoord(it, screenH, scalarFraction, scalarPixels) }
        val endX = endXRaw?.let { ShapeGeometry.normalizeCoord(it, screenW, scalarFraction, scalarPixels) }
        val endY = endYRaw?.let { ShapeGeometry.normalizeCoord(it, screenH, scalarFraction, scalarPixels) }
        val cx = cxRaw?.let { ShapeGeometry.normalizeCoord(it, screenW, scalarFraction, scalarPixels) }
        val cy = cyRaw?.let { ShapeGeometry.normalizeCoord(it, screenH, scalarFraction, scalarPixels) }
        val minDim = minOf(screenW, screenH).coerceAtLeast(1)
        val radius = obj.optDoubleOrNull("radius")?.let { ShapeGeometry.normalizeCoord(it, minDim, it > 0.0 && it < 1.0, scalarPixels) }
        val width = obj.optDoubleOrNull("width")?.let { ShapeGeometry.normalizeCoord(it, screenW, it > 0.0 && it < 1.0, scalarPixels) }
        val height = obj.optDoubleOrNull("height")?.let { ShapeGeometry.normalizeCoord(it, screenH, it > 0.0 && it < 1.0, scalarPixels) }

        val count = obj.optIntOrNull("count") ?: obj.optIntOrNull("clicks") ?: obj.optIntOrNull("repeat")
        val durationMs = obj.optIntOrNull("duration_ms") ?: obj.optIntOrNull("duration")
        val intervalMs = obj.optIntOrNull("interval_ms") ?: obj.optIntOrNull("delay_ms")

        val points = parsePointsArray(
            obj.optJSONArray("points")
                ?: obj.optJSONArray("path")
                ?: obj.optJSONArray("coordinates")
                ?: obj.optJSONArray("coords"),
            screenW,
            screenH,
        )
        val strokes = parseStrokesArray(
            obj.optJSONArray("strokes") ?: obj.optJSONArray("paths"),
            screenW,
            screenH,
        )
        val box = obj.optJSONArray("box")?.let { arr ->
            if (arr.length() == 4) {
                val vals = (0 until 4).map { arr.optDouble(it, 0.0) }
                val isFrac = vals.all { it in 0.0..1.0 } && vals.any { it > 0.0 && it < 1.0 }
                listOf(
                    ShapeGeometry.normalizeCoord(vals[0], screenW, isFrac),
                    ShapeGeometry.normalizeCoord(vals[1], screenH, isFrac),
                    ShapeGeometry.normalizeCoord(vals[2], screenW, isFrac),
                    ShapeGeometry.normalizeCoord(vals[3], screenH, isFrac),
                )
            } else {
                null
            }
        }
        val nestedActions = obj.optJSONArray("actions")?.let { arr ->
            (0 until arr.length()).mapNotNull { idx ->
                arr.optJSONObject(idx)?.let { runCatching { parseActionObjectTolerantly(it, screenW, screenH) }.getOrNull() }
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
            shape = inferShape,
            cx = cx,
            cy = cy,
            radius = radius,
            width = width,
            height = height,
            submit = obj.optBoolean("submit", false),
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
            memoryNote = obj.optString("memory_note").takeIf { it.isNotEmpty() && it != "null" },
        )
    }

    private fun parsePointsArray(
        arr: JSONArray?,
        screenW: Int = 1080,
        screenH: Int = 2400,
        forcePixels: Boolean = false,
    ): List<List<Int>>? {
        if (arr == null || arr.length() == 0) return null
        val rawPairs = mutableListOf<Pair<Double, Double>>()
        val first = arr.opt(0)
        when (first) {
            is JSONArray -> {
                for (i in 0 until arr.length()) {
                    val p = arr.optJSONArray(i) ?: continue
                    if (p.length() >= 2) rawPairs.add(p.optDouble(0, 0.0) to p.optDouble(1, 0.0))
                }
            }
            is JSONObject -> {
                for (i in 0 until arr.length()) {
                    val p = arr.optJSONObject(i) ?: continue
                    rawPairs.add(p.optDouble("x", 0.0) to p.optDouble("y", 0.0))
                }
            }
            is Number -> {
                var i = 0
                while (i + 1 < arr.length()) {
                    rawPairs.add(arr.optDouble(i, 0.0) to arr.optDouble(i + 1, 0.0))
                    i += 2
                }
            }
            else -> return null
        }
        if (rawPairs.isEmpty()) return null
        val allUnit = !forcePixels &&
            rawPairs.all { (px, py) -> px in 0.0..1.0 && py in 0.0..1.0 } &&
            rawPairs.any { (px, py) -> (px > 0.0 && px < 1.0) || (py > 0.0 && py < 1.0) }
        val anyPixels = forcePixels || rawPairs.any { (px, py) -> px > 1000.0 || py > 1000.0 }
        return rawPairs.map { (px, py) ->
            listOf(
                ShapeGeometry.normalizeCoord(px, screenW, allUnit, anyPixels),
                ShapeGeometry.normalizeCoord(py, screenH, allUnit, anyPixels),
            )
        }
    }

    private fun parseStrokesArray(
        arr: JSONArray?,
        screenW: Int = 1080,
        screenH: Int = 2400,
    ): List<List<List<Int>>>? {
        if (arr == null || arr.length() == 0) return null
        var anyPixels = false
        for (i in 0 until arr.length()) {
            val strokeArr = arr.optJSONArray(i) ?: continue
            for (j in 0 until strokeArr.length()) {
                val p = strokeArr.opt(j)
                when (p) {
                    is JSONArray -> if (p.length() >= 2 && (p.optDouble(0, 0.0) > 1000.0 || p.optDouble(1, 0.0) > 1000.0)) anyPixels = true
                    is JSONObject -> if (p.optDouble("x", 0.0) > 1000.0 || p.optDouble("y", 0.0) > 1000.0) anyPixels = true
                    is Number -> if (p.toDouble() > 1000.0) anyPixels = true
                }
                if (anyPixels) break
            }
            if (anyPixels) break
        }
        val strokes = mutableListOf<List<List<Int>>>()
        for (i in 0 until arr.length()) {
            val pts = parsePointsArray(arr.optJSONArray(i), screenW, screenH, forcePixels = anyPixels)
            if (!pts.isNullOrEmpty() && pts.size >= 2) {
                strokes.add(pts)
            }
        }
        return strokes.takeIf { it.isNotEmpty() }
    }

    private fun JSONObject.optDoubleOrNull(key: String): Double? =
        if (has(key) && !isNull(key)) {
            runCatching { getDouble(key) }.getOrNull()
        } else {
            null
        }

    private fun JSONObject.optIntOrNull(key: String): Int? =
        optDoubleOrNull(key)?.toInt()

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
