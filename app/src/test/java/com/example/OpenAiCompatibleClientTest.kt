package com.example

import com.example.data.model.ScreenSnapshot
import com.example.data.network.OpenAiCompatibleClient
import kotlinx.coroutines.test.runTest
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class OpenAiCompatibleClientTest {

    private fun sampleSnapshot() = ScreenSnapshot(
        widthPx = 1080,
        heightPx = 2400,
        packageName = "com.android.launcher",
        elements = emptyList(),
        installedApps = listOf("Chrome", "Paramètres", "YouTube"),
    )

    @Test
    fun `parseActionFromContent parses markdown fenced open_app json`() {
        val client = OpenAiCompatibleClient()
        val raw = """
            ```json
            {"thought":"J'ouvre les Paramètres","action":"open_app","text":"Paramètres","label":"Ouvrir Paramètres"}
            ```
        """.trimIndent()
        val action = client.parseActionFromContent(raw)
        assertEquals("open_app", action.normalizedAction)
        assertEquals("Paramètres", action.text)
        assertEquals("Ouvrir Paramètres", action.label)
    }

    @Test
    fun `requestNextAction retries with max_completion_tokens and without temperature on 400`() = runTest {
        val recordedBodies = mutableListOf<String>()
        val interceptor = Interceptor { chain ->
            val req = chain.request()
            val buf = Buffer()
            req.body?.writeTo(buf)
            val bodyStr = buf.readUtf8()
            recordedBodies.add(bodyStr)
            val json = JSONObject(bodyStr)

            val responseBody = when {
                json.has("max_tokens") -> {
                    400 to """{"error":{"message":"Unsupported parameter: 'max_tokens'. Use 'max_completion_tokens' instead."}}"""
                }
                json.has("temperature") -> {
                    400 to """{"error":{"message":"Unsupported value: 'temperature' does not support 0.2."}}"""
                }
                else -> {
                    200 to """
                        {
                          "choices": [
                            {
                              "message": {
                                "content": [
                                  {"type": "text", "text": "{\"thought\":\"Ouverture de Chrome\",\"action\":\"open_app\",\"text\":\"Chrome\",\"label\":\"Chrome\"}"}
                                ]
                              }
                            }
                          ]
                        }
                    """.trimIndent()
                }
            }
            Response.Builder()
                .request(req)
                .protocol(Protocol.HTTP_1_1)
                .code(responseBody.first)
                .message(if (responseBody.first == 200) "OK" else "Bad Request")
                .body(responseBody.second.toResponseBody("application/json".toMediaType()))
                .build()
        }

        val client = OpenAiCompatibleClient(OkHttpClient.Builder().addInterceptor(interceptor).build())
        val result = client.requestNextAction(
            baseUrl = "https://api.arena.ai/v1",
            apiKey = "test-key-123",
            model = "gpt-6.3-astra",
            userGoal = "Ouvre Chrome",
            snapshot = sampleSnapshot(),
            recentHistory = emptyList(),
            steeringNote = null,
            supportsVision = false,
            includeUiHierarchy = true,
            temperature = 0.2f,
            maxTokens = 512,
            systemPromptAddon = "",
        )

        assertTrue("Expected retry success, got ${result.exceptionOrNull()}", result.isSuccess)
        assertEquals(3, recordedBodies.size)
        val finalJson = JSONObject(recordedBodies.last())
        assertTrue(finalJson.has("max_completion_tokens"))
        assertFalse(finalJson.has("temperature"))
        val action = result.getOrThrow()
        assertEquals("open_app", action.normalizedAction)
        assertEquals("Chrome", action.text)
    }

    @Test
    fun `requestNextAction formats 401 error clearly in French`() = runTest {
        val interceptor = Interceptor { chain ->
            Response.Builder()
                .request(chain.request())
                .protocol(Protocol.HTTP_1_1)
                .code(401)
                .message("Unauthorized")
                .body("""{"error":{"message":"invalid key"}}""".toResponseBody("application/json".toMediaType()))
                .build()
        }
        val client = OpenAiCompatibleClient(OkHttpClient.Builder().addInterceptor(interceptor).build())
        val result = client.requestNextAction(
            baseUrl = "https://api.arena.ai/v1",
            apiKey = "bad-key",
            model = "gpt-6.3-astra",
            userGoal = "Ouvre Paramètres",
            snapshot = sampleSnapshot(),
            recentHistory = emptyList(),
            steeringNote = null,
            supportsVision = false,
            includeUiHierarchy = true,
            temperature = 0.2f,
            maxTokens = 512,
            systemPromptAddon = "",
        )
        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull()?.message?.contains("401") == true)
    }

    @Test
    fun `snapshot summary lists installed apps for open_app`() {
        val summary = sampleSnapshot().toCompactUiSummary()
        assertTrue(summary.contains("Applications installées lançables via open_app"))
        assertTrue(summary.contains("Chrome"))
        assertTrue(summary.contains("Paramètres"))
    }

    @Test
    fun `requestNextAction parses SSE event stream and emits live thoughts and latency`() = runTest {
        val ssePayload = buildString {
            appendLine("""data: {"choices":[{"delta":{"content":"{\"thought\":\"J'analyse "}}]}""")
            appendLine()
            appendLine("""data: {"choices":[{"delta":{"content":"le bouton Paramètres\",\"action\":\"annotate\","}}]}""")
            appendLine()
            appendLine("""data: {"choices":[{"delta":{"content":"\"annotation_type\":\"circle\",\"keep_annotations\":true,\"box\":[100,200,400,500],\"label\":\"Focus\"}"}}]}""")
            appendLine()
            appendLine("data: [DONE]")
            appendLine()
        }
        val interceptor = Interceptor { chain ->
            Response.Builder()
                .request(chain.request())
                .protocol(Protocol.HTTP_1_1)
                .code(200)
                .message("OK")
                .body(ssePayload.toResponseBody("text/event-stream; charset=utf-8".toMediaType()))
                .build()
        }

        val thoughts = mutableListOf<String>()
        var measuredLatency: Long? = null
        val client = OpenAiCompatibleClient(OkHttpClient.Builder().addInterceptor(interceptor).build())
        val result = client.requestNextAction(
            baseUrl = "https://api.arena.ai/v1",
            apiKey = "test-key",
            model = "gpt-6.3-astra",
            userGoal = "Montre Paramètres",
            snapshot = sampleSnapshot(),
            recentHistory = emptyList(),
            steeringNote = null,
            supportsVision = false,
            includeUiHierarchy = true,
            temperature = 0.2f,
            maxTokens = 512,
            systemPromptAddon = "",
            includeInstalledApps = false,
            onStreamingThought = { thoughts.add(it) },
            onLatencyMeasured = { measuredLatency = it },
        )

        assertTrue("Expected SSE parse success, got ${result.exceptionOrNull()}", result.isSuccess)
        val cmd = result.getOrThrow()
        assertEquals("annotate", cmd.normalizedAction)
        assertEquals("circle", cmd.normalizedAnnotationType)
        assertTrue(cmd.keepAnnotations)
        assertEquals(listOf(100, 200, 400, 500), cmd.box)
        assertTrue("Expected live streaming thoughts", thoughts.isNotEmpty())
        assertTrue(thoughts.last().contains("Paramètres"))
        assertTrue("Expected measured latency > 0", (measuredLatency ?: 0L) > 0L)
    }

    @Test
    fun `requestNextAction retries without stream when provider rejects stream param`() = runTest {
        val seenStreamFlags = mutableListOf<Boolean>()
        val interceptor = Interceptor { chain ->
            val req = chain.request()
            val buf = Buffer()
            req.body?.writeTo(buf)
            val json = JSONObject(buf.readUtf8())
            val hasStream = json.optBoolean("stream", false)
            seenStreamFlags.add(hasStream)
            val (code, body) = if (hasStream) {
                400 to """{"error":{"message":"Unsupported parameter: 'stream'"}}"""
            } else {
                200 to """{"choices":[{"message":{"content":"{\"thought\":\"OK\",\"action\":\"tap\",\"x\":500,\"y\":500,\"actions\":[{\"action\":\"tap\",\"x\":100,\"y\":200,\"label\":\"A\"},{\"action\":\"type\",\"text\":\"Bonjour\",\"label\":\"Saisie\"}]}"}}]}"""
            }
            Response.Builder()
                .request(req)
                .protocol(Protocol.HTTP_1_1)
                .code(code)
                .message(if (code == 200) "OK" else "Bad Request")
                .body(body.toResponseBody("application/json".toMediaType()))
                .build()
        }

        val client = OpenAiCompatibleClient(OkHttpClient.Builder().addInterceptor(interceptor).build())
        val result = client.requestNextAction(
            baseUrl = "https://api.arena.ai/v1",
            apiKey = "key",
            model = "gpt-6.3-astra",
            userGoal = "Tape Bonjour",
            snapshot = sampleSnapshot(),
            recentHistory = emptyList(),
            steeringNote = null,
            supportsVision = false,
            includeUiHierarchy = true,
            temperature = 0.2f,
            maxTokens = 512,
            systemPromptAddon = "",
        )

        assertTrue(result.isSuccess)
        assertEquals(listOf(true, false), seenStreamFlags)
        val batch = result.getOrThrow().actions
        assertEquals(2, batch?.size)
        assertEquals("tap", batch?.get(0)?.normalizedAction)
        assertEquals("type", batch?.get(1)?.normalizedAction)
        assertEquals("Bonjour", batch?.get(1)?.text)
    }

    @Test
    fun `requestNextAction recovers draw_path strokes from SSE tool_calls when content is empty`() = runTest {
        val ssePayload = buildString {
            appendLine("""data: {"choices":[{"delta":{"tool_calls":[{"index":0,"function":{"name":"draw_path","arguments":"{\"thought\":\"Je dessine un sourire\","}}]}}]}""")
            appendLine()
            appendLine("""data: {"choices":[{"delta":{"tool_calls":[{"index":0,"function":{"arguments":"\"strokes\":[[[300,400],[500,550],[700,400]]],\"label\":\"Sourire\"}"}}]}}]}""")
            appendLine()
            appendLine("""data: {"choices":[{"finish_reason":"tool_calls","delta":{}}]}""")
            appendLine()
            appendLine("data: [DONE]")
            appendLine()
        }
        val interceptor = Interceptor { chain ->
            Response.Builder()
                .request(chain.request())
                .protocol(Protocol.HTTP_1_1)
                .code(200)
                .message("OK")
                .body(ssePayload.toResponseBody("text/event-stream; charset=utf-8".toMediaType()))
                .build()
        }
        val client = OpenAiCompatibleClient(OkHttpClient.Builder().addInterceptor(interceptor).build())
        val result = client.requestNextAction(
            baseUrl = "https://api.arena.ai/v1",
            apiKey = "key",
            model = "gpt-6-luna",
            userGoal = "Dessine un sourire dans Kleki",
            snapshot = sampleSnapshot(),
            recentHistory = emptyList(),
            steeringNote = null,
            supportsVision = false,
            includeUiHierarchy = true,
            temperature = 0.2f,
            maxTokens = 1536,
            systemPromptAddon = "",
        )
        assertTrue("Expected tool_calls draw_path recovery, got ${result.exceptionOrNull()}", result.isSuccess)
        val cmd = result.getOrThrow()
        assertEquals("draw_path", cmd.normalizedAction)
        assertEquals("Sourire", cmd.label)
        assertEquals(1, cmd.effectiveStrokes().size)
        assertEquals(3, cmd.effectiveStrokes().first().size)
    }

    @Test
    fun `requestNextAction retries non-streaming with boosted max_tokens on empty truncated response`() = runTest {
        val seenRequests = mutableListOf<JSONObject>()
        val interceptor = Interceptor { chain ->
            val req = chain.request()
            val buf = Buffer()
            req.body?.writeTo(buf)
            val bodyJson = JSONObject(buf.readUtf8())
            seenRequests.add(bodyJson)

            val response = if (seenRequests.size == 1) {
                // Simulate gpt-6 luna exhausting tokens on hidden reasoning and returning empty content
                val sse = """
                    data: {"choices":[{"delta":{"reasoning_content":"Thinking about drawing lines..."}}]}

                    data: {"choices":[{"finish_reason":"length","delta":{}}]}

                    data: [DONE]
                """.trimIndent() + "\n"
                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(sse.toResponseBody("text/event-stream".toMediaType()))
                    .build()
            } else {
                val json = """
                    {"choices":[{"message":{"content":"{\"thought\":\"Rafale sur cpstest\",\"action\":\"rapid_tap\",\"x\":500,\"y\":600,\"duration_ms\":5000,\"interval_ms\":35,\"label\":\"CPS\"}"}}]}
                """.trimIndent()
                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(json.toResponseBody("application/json".toMediaType()))
                    .build()
            }
            response
        }
        val client = OpenAiCompatibleClient(OkHttpClient.Builder().addInterceptor(interceptor).build())
        val result = client.requestNextAction(
            baseUrl = "https://api.arena.ai/v1",
            apiKey = "key",
            model = "gpt-6-luna",
            userGoal = "Clique vite sur cpstest.org",
            snapshot = sampleSnapshot(),
            recentHistory = emptyList(),
            steeringNote = null,
            supportsVision = false,
            includeUiHierarchy = true,
            temperature = 0.2f,
            maxTokens = 512,
            systemPromptAddon = "",
        )
        assertTrue("Expected recovery retry success, got ${result.exceptionOrNull()}", result.isSuccess)
        assertEquals(2, seenRequests.size)
        assertFalse("Retry must disable streaming", seenRequests[1].optBoolean("stream", false))
        assertTrue("Retry must boost max_tokens >= 2048", seenRequests[1].optInt("max_tokens", 0) >= 2048)
        val cmd = result.getOrThrow()
        assertEquals("rapid_tap", cmd.normalizedAction)
        assertEquals(5000, cmd.durationMs)
        assertEquals(35, cmd.intervalMs)
    }

    @Test
    fun `requestNextAction retries without response_format when provider returns 400`() = runTest {
        val seenResponseFormats = mutableListOf<Boolean>()
        val interceptor = Interceptor { chain ->
            val req = chain.request()
            val buf = Buffer()
            req.body?.writeTo(buf)
            val json = JSONObject(buf.readUtf8())
            val hasRf = json.has("response_format")
            seenResponseFormats.add(hasRf)
            val (code, body) = if (hasRf) {
                400 to """{"error":{"message":"Unsupported parameter: 'response_format'"}}"""
            } else {
                200 to """{"choices":[{"message":{"content":"{\"thought\":\"OK\",\"action\":\"done\"}"}}]}"""
            }
            Response.Builder()
                .request(req)
                .protocol(Protocol.HTTP_1_1)
                .code(code)
                .message(if (code == 200) "OK" else "Bad Request")
                .body(body.toResponseBody("application/json".toMediaType()))
                .build()
        }
        val client = OpenAiCompatibleClient(OkHttpClient.Builder().addInterceptor(interceptor).build())
        val result = client.requestNextAction(
            baseUrl = "https://api.arena.ai/v1",
            apiKey = "key",
            model = "gpt-6-luna",
            userGoal = "Test",
            snapshot = sampleSnapshot(),
            recentHistory = emptyList(),
            steeringNote = null,
            supportsVision = false,
            includeUiHierarchy = true,
            temperature = 0.2f,
            maxTokens = 1024,
            systemPromptAddon = "",
        )
        assertTrue(result.isSuccess)
        assertEquals(listOf(true, false), seenResponseFormats)
    }

    @Test
    fun `parseActionFromContent handles trailing commas, bare arrays, and object point formats`() {
        val client = OpenAiCompatibleClient()

        // Object points + trailing comma
        val drawCmd = client.parseActionFromContent(
            """{"thought":"Tracé","action":"draw","points":[{"x":100,"y":200},{"x":300,"y":400},],}"""
        )
        assertEquals("draw_path", drawCmd.normalizedAction)
        assertEquals(listOf(100 to 200, 300 to 400), drawCmd.effectiveStrokes().first())

        // Bare JSON array of actions
        val batchCmd = client.parseActionFromContent(
            """[{"action":"click","x":100,"y":200},{"action":"burst_tap","x":500,"y":500,"clicks":50}]"""
        )
        assertEquals("batch", batchCmd.normalizedAction)
        assertEquals(2, batchCmd.actions?.size)
        assertEquals("tap", batchCmd.actions?.get(0)?.normalizedAction)
        assertEquals("rapid_tap", batchCmd.actions?.get(1)?.normalizedAction)
        assertEquals(50, batchCmd.actions?.get(1)?.count)
    }

    @Test
    fun `requestNextAction sends distinct PLANNER and DECISION prompts and parses sub_goal escalate spoken_reply`() = runTest {
        val capturedSystems = mutableListOf<String>()
        val capturedUsers = mutableListOf<String>()
        val interceptor = Interceptor { chain ->
            val req = chain.request()
            val buf = Buffer()
            req.body?.writeTo(buf)
            val json = JSONObject(buf.readUtf8())
            val msgs = json.getJSONArray("messages")
            capturedSystems.add(msgs.getJSONObject(0).getString("content"))
            capturedUsers.add(msgs.getJSONObject(1).getString("content"))

            val reply = if (capturedSystems.size == 1) {
                """{"thought":"Planification initiale","sub_goal":"Ouvrir Chrome puis aller sur cpstest.org","spoken_reply":"J'ouvre Chrome.","action":"open_app","text":"Chrome"}"""
            } else {
                """{"thought":"Écran bloqué par une pop-up","action":"wait","escalate":true}"""
            }
            val body = JSONObject()
                .put("choices", org.json.JSONArray().put(
                    JSONObject().put("message", JSONObject().put("content", reply))
                ))
                .toString()
            Response.Builder()
                .request(req)
                .protocol(Protocol.HTTP_1_1)
                .code(200)
                .message("OK")
                .body(body.toResponseBody("application/json".toMediaType()))
                .build()
        }

        val client = OpenAiCompatibleClient(OkHttpClient.Builder().addInterceptor(interceptor).build())
        val planRes = client.requestNextAction(
            baseUrl = "https://api.arena.ai/v1",
            apiKey = "key",
            model = "gpt-6.3-astra",
            userGoal = "Fais un test CPS",
            snapshot = sampleSnapshot(),
            recentHistory = emptyList(),
            steeringNote = null,
            supportsVision = false,
            includeUiHierarchy = true,
            temperature = 0.2f,
            maxTokens = 1536,
            systemPromptAddon = "",
            agentRole = "PLANNER",
        )
        assertTrue(planRes.isSuccess)
        val planCmd = planRes.getOrThrow()
        assertEquals("Ouvrir Chrome puis aller sur cpstest.org", planCmd.subGoal)
        assertEquals("J'ouvre Chrome.", planCmd.spokenReply)
        assertFalse(planCmd.escalate)
        assertTrue(capturedSystems[0].contains("PLANIFICATEUR STRATÉGIQUE"))

        val decRes = client.requestNextAction(
            baseUrl = "https://api.groq.com/openai/v1",
            apiKey = "key",
            model = "meta-llama/llama-4-scout-17b-16e-instruct",
            userGoal = "Fais un test CPS",
            snapshot = sampleSnapshot(),
            recentHistory = emptyList(),
            steeringNote = null,
            supportsVision = false,
            includeUiHierarchy = true,
            temperature = 0.1f,
            maxTokens = 1024,
            systemPromptAddon = "",
            agentRole = "DECISION",
            activeSubGoal = planCmd.subGoal,
        )
        assertTrue(decRes.isSuccess)
        val decCmd = decRes.getOrThrow()
        assertTrue(decCmd.escalate)
        assertTrue(capturedSystems[1].contains("DÉCIDEUR RÉFLEXE"))
        assertTrue(capturedUsers[1].contains("SOUS-OBJECTIF ACTIF : Ouvrir Chrome"))
    }

    @Test
    fun `transcribeAudio posts multipart request to audio transcriptions endpoint`() = runTest {
        var seenUrl = ""
        var seenContentType = ""
        val interceptor = Interceptor { chain ->
            val req = chain.request()
            seenUrl = req.url.toString()
            seenContentType = req.body?.contentType()?.toString().orEmpty()
            Response.Builder()
                .request(req)
                .protocol(Protocol.HTTP_1_1)
                .code(200)
                .message("OK")
                .body("""{"text":"Ouvre Paramètres"}""".toResponseBody("application/json".toMediaType()))
                .build()
        }
        val tmp = File.createTempFile("skypilot_test", ".m4a")
        tmp.writeBytes(byteArrayOf(1, 2, 3, 4))
        try {
            val client = OpenAiCompatibleClient(OkHttpClient.Builder().addInterceptor(interceptor).build())
            val res = client.transcribeAudio(
                baseUrl = "https://api.groq.com/openai/v1",
                apiKey = "groq-test-key",
                model = "whisper-large-v3-turbo",
                audioFile = tmp,
                language = "fr",
            )
            assertTrue(res.isSuccess)
            assertEquals("Ouvre Paramètres", res.getOrThrow())
            assertEquals("https://api.groq.com/openai/v1/audio/transcriptions", seenUrl)
            assertTrue(seenContentType.contains("multipart/form-data"))
        } finally {
            tmp.delete()
        }
    }

    @Test
    fun `transcribeAudio sends audio wav MIME type for wav recordings`() = runTest {
        var rawMultipart = ""
        val interceptor = Interceptor { chain ->
            val req = chain.request()
            val buf = Buffer()
            req.body?.writeTo(buf)
            rawMultipart = buf.readUtf8()
            Response.Builder()
                .request(req)
                .protocol(Protocol.HTTP_1_1)
                .code(200)
                .message("OK")
                .body("""{"text":"Dessine un soleil"}""".toResponseBody("application/json".toMediaType()))
                .build()
        }
        val tmp = File.createTempFile("skypilot_voice", ".wav")
        tmp.writeBytes(byteArrayOf(82, 73, 70, 70, 0, 0, 0, 0))
        try {
            val client = OpenAiCompatibleClient(OkHttpClient.Builder().addInterceptor(interceptor).build())
            val res = client.transcribeAudio(
                baseUrl = "https://api.groq.com/openai/v1",
                apiKey = "groq-test-key",
                model = "whisper-large-v3-turbo",
                audioFile = tmp,
                language = "fr",
            )
            assertTrue(res.isSuccess)
            assertTrue("Expected audio/wav MIME type in multipart body", rawMultipart.contains("audio/wav"))
        } finally {
            tmp.delete()
        }
    }

    @Test
    fun `parseActionFromContent supports draw_shape, memory_note, submit, and batches larger than 8`() {
        val client = OpenAiCompatibleClient()
        val house = client.parseActionFromContent(
            """{"thought":"Maison","action":"draw_house","cx":500,"cy":600,"radius":200,"memory_note":"Kleki canvas centré en 500,600","label":"Maison"}"""
        )
        assertEquals("draw_shape", house.normalizedAction)
        assertEquals("house", house.shape)
        assertEquals(500, house.cx)
        assertEquals(600, house.cy)
        assertEquals(200, house.radius)
        assertEquals("Kleki canvas centré en 500,600", house.memoryNote)

        val circle = client.parseActionFromContent(
            """{"action":"draw_shape","shape":"circle","cx":350,"cy":400,"radius":120}"""
        )
        assertEquals("draw_shape", circle.normalizedAction)
        assertEquals("circle", circle.shape)

        val typed = client.parseActionFromContent(
            """{"action":"type","text":"kleki.com","submit":true}"""
        )
        assertEquals("type", typed.normalizedAction)
        assertTrue(typed.submit)

        val actionsJson = (1..12).joinToString(",") { i ->
            """{"action":"tap","x":${i * 70},"y":500,"label":"T$i"}"""
        }
        val batch = client.parseActionFromContent("""{"action":"batch","actions":[$actionsJson]}""")
        assertEquals("Batch must not be truncated at 8", 12, batch.actions?.size)
    }

    @Test
    fun `requestNextAction auto-normalizes raw pixels and fractions and injects memoryContext and ratio`() = runTest {
        var capturedUser = ""
        val interceptor = Interceptor { chain ->
            val req = chain.request()
            val buf = Buffer()
            req.body?.writeTo(buf)
            val json = JSONObject(buf.readUtf8())
            capturedUser = json.getJSONArray("messages").getJSONObject(1).getString("content")
            val body = """{"choices":[{"message":{"content":"{\"thought\":\"OK\",\"action\":\"tap\",\"x\":540,\"y\":1800,\"label\":\"Bouton\"}"}}]}"""
            Response.Builder()
                .request(req)
                .protocol(Protocol.HTTP_1_1)
                .code(200)
                .message("OK")
                .body(body.toResponseBody("application/json".toMediaType()))
                .build()
        }
        val snapshot = sampleSnapshot().copy(hasCalibrationGrid = true)
        val client = OpenAiCompatibleClient(OkHttpClient.Builder().addInterceptor(interceptor).build())
        val res = client.requestNextAction(
            baseUrl = "https://api.arena.ai/v1",
            apiKey = "key",
            model = "gpt-6-luna",
            userGoal = "Continue le dessin",
            snapshot = snapshot,
            recentHistory = emptyList(),
            steeringNote = null,
            supportsVision = false,
            includeUiHierarchy = true,
            temperature = 0.2f,
            maxTokens = 1024,
            systemPromptAddon = "",
            memoryContext = "Faits & préférences durables :\n- Kleki est déjà ouvert",
        )
        assertTrue(res.isSuccess)
        val cmd = res.getOrThrow()
        assertEquals(500, cmd.x) // 540 / 1080 * 1000
        assertEquals(750, cmd.y) // 1800 / 2400 * 1000
        assertTrue("Prompt should include memoryContext", capturedUser.contains("Kleki est déjà ouvert"))
        assertTrue("Prompt should note calibration grid", capturedUser.contains("0..1000"))
        assertTrue("Prompt should note L/H aspect ratio", capturedUser.contains("L/H"))

        // Fractional coordinates 0..1
        val fracCmd = client.parseActionFromContent(
            """{"action":"tap","x":0.5,"y":0.75}""",
            screenW = snapshot.widthPx,
            screenH = snapshot.heightPx,
        )
        assertEquals(500, fracCmd.x)
        assertEquals(750, fracCmd.y)
    }

    @Test
    fun `system prompts are task-agnostic and enforce persistence, self-repair, and visual verification`() = runTest {
        val capturedSystems = mutableListOf<String>()
        val capturedUsers = mutableListOf<String>()
        val interceptor = Interceptor { chain ->
            val req = chain.request()
            val buf = Buffer()
            req.body?.writeTo(buf)
            val json = JSONObject(buf.readUtf8())
            val msgs = json.getJSONArray("messages")
            capturedSystems.add(msgs.getJSONObject(0).getString("content"))
            capturedUsers.add(msgs.getJSONObject(1).getString("content"))
            val body = """{"choices":[{"message":{"content":"{\"thought\":\"OK\",\"action\":\"wait\"}"}}]}"""
            Response.Builder()
                .request(req)
                .protocol(Protocol.HTTP_1_1)
                .code(200)
                .message("OK")
                .body(body.toResponseBody("application/json".toMediaType()))
                .build()
        }
        val client = OpenAiCompatibleClient(OkHttpClient.Builder().addInterceptor(interceptor).build())
        val longHistory = (1..35).map { idx ->
            when (idx) {
                5 -> "RÉPARATION (1/4) : Retour arrière après erreur"
                12 -> "Étape 12 (PLANNER): tap (Valider) -> échec (100, 200)"
                else -> "Étape $idx (PLANNER): tap (B$idx) -> ok (500, 500)"
            }
        }
        for (role in listOf("PLANNER", "DECISION", "SINGLE")) {
            val res = client.requestNextAction(
                baseUrl = "https://api.arena.ai/v1",
                apiKey = "key",
                model = "gpt-6-luna",
                userGoal = "Effectue une longue tâche complexe",
                snapshot = sampleSnapshot(),
                recentHistory = longHistory,
                steeringNote = null,
                supportsVision = false,
                includeUiHierarchy = false,
                temperature = 0.2f,
                maxTokens = 2048,
                systemPromptAddon = "",
                agentRole = role,
                runDigest = "Étapes: 35 | Actions OK: 34 | Échecs: 1 | Récupérations: 1",
            )
            assertTrue(res.isSuccess)
        }

        for (sys in capturedSystems) {
            val lower = sys.lowercase()
            assertTrue("Should enforce persistence", lower.contains("persévérance"))
            assertTrue("Should enforce self-repair", lower.contains("auto-réparation"))
            assertTrue("Should forbid premature fail", lower.contains("aucun abandon prématuré"))
            assertTrue("Should enforce visual validation before done", lower.contains("validation finale"))
            assertFalse("Must not hardcode Kleki", lower.contains("kleki"))
            assertFalse("Must not hardcode Paint", lower.contains("paint"))
            assertFalse("Must not hardcode Excalidraw", lower.contains("excalidraw"))
            assertFalse("Must not hardcode cpstest", lower.contains("cpstest"))
            assertFalse("Must not hardcode maison example", lower.contains("maison + soleil"))
            assertFalse("Must not hardcode Chrome example", lower.contains("barre d'adresse chrome"))
        }

        val plannerUser = capturedUsers[0]
        assertTrue("Long run digest should be injected", plannerUser.contains("RÉSUMÉ DE PROGRESSION LONGUE DURÉE"))
        assertTrue("Older entries should be compressed", plannerUser.contains("Historique compressé"))
        assertTrue("Earlier repair highlight should be preserved", plannerUser.contains("RÉPARATION (1/4)"))
        assertTrue("Most recent step should be retained", plannerUser.contains("Étape 35"))
    }

    @Test
    fun `invalid JSON retry message stays generic without domain-specific hints`() = runTest {
        val retryPrompts = mutableListOf<String>()
        var callCount = 0
        val interceptor = Interceptor { chain ->
            callCount++
            val req = chain.request()
            val buf = Buffer()
            req.body?.writeTo(buf)
            val msgs = JSONObject(buf.readUtf8()).getJSONArray("messages")
            if (callCount == 2) {
                retryPrompts.add(msgs.getJSONObject(msgs.length() - 1).getString("content"))
            }
            val body = if (callCount == 1) {
                """{"choices":[{"message":{"content":""},"finish_reason":"stop"}]}"""
            } else {
                """{"choices":[{"message":{"content":"{\"thought\":\"ok\",\"action\":\"wait\"}"}}]}"""
            }
            Response.Builder()
                .request(req)
                .protocol(Protocol.HTTP_1_1)
                .code(200)
                .message("OK")
                .body(body.toResponseBody("application/json".toMediaType()))
                .build()
        }
        val client = OpenAiCompatibleClient(OkHttpClient.Builder().addInterceptor(interceptor).build())
        val res = client.requestNextAction(
            baseUrl = "https://api.arena.ai/v1",
            apiKey = "key",
            model = "gpt-6-luna",
            userGoal = "Tâche quelconque",
            snapshot = sampleSnapshot(),
            recentHistory = emptyList(),
            steeringNote = null,
            supportsVision = false,
            includeUiHierarchy = false,
            temperature = 0.2f,
            maxTokens = 1024,
            systemPromptAddon = "",
        )
        assertTrue(res.isSuccess)
        assertEquals(1, retryPrompts.size)
        val prompt = retryPrompts.first().lowercase()
        assertTrue(prompt.contains("json valide"))
        assertFalse("Retry prompt must not bias toward draw_shape", prompt.contains("draw_shape"))
        assertFalse("Retry prompt must not bias toward draw_path", prompt.contains("draw_path"))
    }
}
