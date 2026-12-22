package com.example

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.test.core.app.ApplicationProvider
import com.example.data.db.SkyPilotDatabase
import com.example.data.network.OpenAiCompatibleClient
import com.example.data.prefs.AgentSettings
import com.example.data.repository.SkyPilotRepository
import com.example.data.security.SecretKeys
import com.example.data.security.SecureKeyVault
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AgentMemoryAndRepositoryRobolectricTest {

    private lateinit var context: Context
    private lateinit var db: SkyPilotDatabase
    private lateinit var repo: SkyPilotRepository

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, SkyPilotDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val fakeVault = object : SecureKeyVault(context) {
            private val store = mutableMapOf<String, String>()
            override fun saveApiKey(profileId: String, apiKey: String) {
                if (apiKey.isBlank()) store.remove(profileId) else store[profileId] = apiKey.trim()
            }
            override fun getApiKey(profileId: String): String = store[profileId].orEmpty()
            override fun hasApiKey(profileId: String): Boolean = !store[profileId].isNullOrEmpty()
            override fun deleteApiKey(profileId: String) { store.remove(profileId) }
        }
        repo = SkyPilotRepository(
            profileDao = db.modelProfileDao(),
            sessionDao = db.agentSessionDao(),
            memoryDao = db.agentMemoryDao(),
            keyVault = fakeVault,
            apiClient = OpenAiCompatibleClient(),
        )
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun `agent defaults remove artificial step limits and enable memory and calibration grid`() {
        val defaults = AgentSettings()
        assertEquals("Default maxStepsPerTask must be 0 (unlimited)", 0, defaults.maxStepsPerTask)
        assertTrue(defaults.memoryEnabled)
        assertTrue(defaults.calibrationGridEnabled)
    }

    @Test
    fun `saveFactMemory deduplicates case-insensitively and deleteMemory removes single row`() = runTest {
        val firstId = repo.saveFactMemory("L'utilisateur préfère Chrome pour dessiner", "com.android.chrome")
        val dupId = repo.saveFactMemory("l'utilisateur préfère chrome pour dessiner", "com.android.chrome")
        assertNotNull(firstId)
        assertNull("Duplicate fact should be ignored", dupId)
        assertEquals(1, repo.memoryCount.first())

        repo.updateMemory(firstId!!, "L'utilisateur préfère Chrome pour naviguer")
        val updatedList = repo.memories.first()
        assertEquals("L'utilisateur préfère Chrome pour naviguer", updatedList.first().content)

        repo.deleteMemory(firstId)
        assertEquals(0, repo.memoryCount.first())
    }

    @Test
    fun `buildMemoryContext prioritizes matching packageName and goal keywords`() = runTest {
        repo.saveFactMemory("Toujours fermer les bannières cookies")
        repo.recordEpisodeMemory(
            goal = "Regarder une vidéo de chat",
            status = "DONE",
            stepCount = 4,
            summary = "Vidéo lancée",
            packageName = "com.google.android.youtube",
        )
        repo.recordEpisodeMemory(
            goal = "Dessiner une maison sur Kleki",
            status = "DONE",
            stepCount = 7,
            summary = "Maison rouge terminée au centre",
            packageName = "com.android.chrome",
        )
        for (i in 1..8) {
            repo.recordEpisodeMemory(
                goal = "Tâche diverse numéro $i",
                status = "STOPPED",
                stepCount = 2,
                summary = "Arrêt",
                packageName = "com.other.app$i",
            )
        }

        val ctx = repo.buildMemoryContext(
            currentGoal = "Continue le dessin de la maison sur Kleki",
            currentPackage = "com.android.chrome",
            maxFacts = 5,
            maxEpisodes = 3,
        )
        assertTrue(ctx.contains("Toujours fermer les bannières cookies"))
        assertTrue("Matching Chrome/Kleki episode should rank in top 3", ctx.contains("Maison rouge terminée au centre"))
        repo.clearAllMemories()
        assertEquals(0, repo.memoryCount.first())
    }

    @Test
    fun `deleteProfile auto-promotes another profile when active profile is deleted`() = runTest {
        repo.ensureDefaultPresetsSeeded()
        val initialActive = repo.activeProfile.first()
        assertNotNull(initialActive)
        val groqId = SkyPilotRepository.GROQ_PRESET_PROFILE_ID
        // Save a key on Groq so it should be preferred when promoting
        repo.saveProfile(
            existingId = groqId,
            presetId = "groq",
            name = "Groq",
            baseUrl = "https://api.groq.com/openai/v1",
            selectedModel = "whisper-large-v3-turbo",
            supportsVision = false,
            temperature = 0.2f,
            maxTokens = 1024,
            systemPromptAddon = "",
            apiKeyInput = "gsk_test_key_999",
            makeActive = false,
        )

        repo.deleteProfile(initialActive!!.id)
        val promoted = repo.activeProfile.first()
        assertNotNull("Another profile must become active", promoted)
        assertEquals("Profile with API key should be preferred", groqId, promoted?.id)
    }

    @Test
    fun `MIGRATION_1_2 creates agent_memories table without losing existing v1 data`() {
        val dbFile = context.getDatabasePath("migration_test_v1.db")
        dbFile.delete()
        val sqlite = SQLiteDatabase.openOrCreateDatabase(dbFile, null)
        sqlite.execSQL(
            """
            CREATE TABLE model_profiles (
                id TEXT NOT NULL PRIMARY KEY,
                presetId TEXT NOT NULL,
                name TEXT NOT NULL,
                baseUrl TEXT NOT NULL,
                selectedModel TEXT NOT NULL,
                supportsVision INTEGER NOT NULL,
                temperature REAL NOT NULL,
                maxTokens INTEGER NOT NULL,
                systemPromptAddon TEXT NOT NULL,
                isActive INTEGER NOT NULL,
                lastLatencyMs INTEGER,
                updatedAt INTEGER NOT NULL
            )
            """.trimIndent()
        )
        sqlite.execSQL(
            """
            INSERT INTO model_profiles VALUES ('p1','arena','Arena','https://api.arena.ai/v1','gpt-6-luna',1,0.2,1024,'',1,NULL,100)
            """.trimIndent()
        )
        sqlite.version = 1
        sqlite.close()

        val helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(dbFile.absolutePath)
                .callback(object : SupportSQLiteOpenHelper.Callback(2) {
                    override fun onCreate(db: SupportSQLiteDatabase) = Unit
                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) {
                        SkyPilotDatabase.MIGRATION_1_2.migrate(db)
                    }
                }).build()
        )
        val upgraded = helper.writableDatabase
        // Existing v1 row preserved
        upgraded.query("SELECT id FROM model_profiles").use { c ->
            assertTrue(c.moveToFirst())
            assertEquals("p1", c.getString(0))
        }
        // New agent_memories table usable
        upgraded.execSQL(
            "INSERT INTO agent_memories (kind, content, packageName, relatedPrompt, createdAt, updatedAt) VALUES ('FACT','Mémoire OK','com.android.chrome','',1,1)"
        )
        upgraded.query("SELECT content FROM agent_memories").use { c ->
            assertTrue(c.moveToFirst())
            assertEquals("Mémoire OK", c.getString(0))
        }
        helper.close()
        dbFile.delete()
    }

    @Test
    fun `SecretKeys filters placeholders and SkyPilotRepository falls back to secrets then honors local override`() = runTest {
        assertEquals("", SecretKeys.cleanSecret("", "MY_ARENA_API_KEY"))
        assertEquals("", SecretKeys.cleanSecret("MY_ARENA_API_KEY", "MY_ARENA_API_KEY"))
        assertEquals("", SecretKeys.cleanSecret("MY_CUSTOM_KEY", "OTHER"))
        assertEquals("sk-live-1234", SecretKeys.cleanSecret("  sk-live-1234  ", "MY_ARENA_API_KEY"))

        val fakeVault = object : SecureKeyVault(context) {
            private val store = mutableMapOf<String, String>()
            override fun saveApiKey(profileId: String, apiKey: String) {
                if (apiKey.isBlank()) store.remove(profileId) else store[profileId] = apiKey.trim()
            }
            override fun getApiKey(profileId: String): String = store[profileId].orEmpty()
            override fun hasApiKey(profileId: String): Boolean = !store[profileId].isNullOrEmpty()
            override fun deleteApiKey(profileId: String) { store.remove(profileId) }
        }
        val secretRepo = SkyPilotRepository(
            profileDao = db.modelProfileDao(),
            sessionDao = db.agentSessionDao(),
            memoryDao = db.agentMemoryDao(),
            keyVault = fakeVault,
            apiClient = OpenAiCompatibleClient(),
            secretResolver = { id ->
                when (id) {
                    SkyPilotRepository.ARENA_PRESET_PROFILE_ID -> "ar_secret_9876"
                    SkyPilotRepository.GROQ_PRESET_PROFILE_ID -> "gsk_secret_5432"
                    else -> ""
                }
            },
        )
        val arenaId = SkyPilotRepository.ARENA_PRESET_PROFILE_ID
        assertTrue(secretRepo.hasApiKey(arenaId))
        assertTrue(secretRepo.isUsingSecretKey(arenaId))
        assertEquals("ar_secret_9876", secretRepo.getApiKey(arenaId))
        assertEquals("", secretRepo.getLocalApiKey(arenaId))
        assertEquals("ar_s••••9876", secretRepo.maskApiKey(arenaId))

        // Manual local override takes precedence while built-in secret remains available
        fakeVault.saveApiKey(arenaId, "ar_manual_1111")
        assertTrue(secretRepo.hasApiKey(arenaId))
        assertTrue(secretRepo.hasSecretKey(arenaId))
        assertEquals("ar_s••••9876", secretRepo.maskSecretKey(arenaId))
        assertTrue(!secretRepo.isUsingSecretKey(arenaId))
        assertEquals("ar_manual_1111", secretRepo.getApiKey(arenaId))

        // Clearing local override reverts cleanly to the injected secret
        secretRepo.clearApiKey(arenaId)
        assertTrue(secretRepo.isUsingSecretKey(arenaId))
        assertEquals("ar_secret_9876", secretRepo.getApiKey(arenaId))
    }

    @Test
    fun `overlayWanted persists intent and isEnabledInSettings detects enabled service accurately`() {
        com.example.service.FloatingAgentService.setOverlayWanted(context, true)
        assertTrue(com.example.service.FloatingAgentService.isOverlayWanted(context))
        com.example.service.FloatingAgentService.setOverlayWanted(context, false)
        assertTrue(!com.example.service.FloatingAgentService.isOverlayWanted(context))

        android.provider.Settings.Secure.putString(
            context.contentResolver,
            android.provider.Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
            "",
        )
        assertTrue(!com.example.service.SkyPilotAccessibilityService.isEnabledInSettings(context))

        android.provider.Settings.Secure.putString(
            context.contentResolver,
            android.provider.Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
            "${context.packageName}/.service.SkyPilotAccessibilityService",
        )
        assertTrue(com.example.service.SkyPilotAccessibilityService.isEnabledInSettings(context))
    }
}

