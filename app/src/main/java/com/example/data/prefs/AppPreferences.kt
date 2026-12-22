package com.example.data.prefs

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.ui.theme.ThemeMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.dataStore by preferencesDataStore(name = "skypilot_prefs")

enum class CursorColorPreset(val label: String, val hex: Long) {
    CYAN("Cyan", 0xFF38BDF8),
    EMERALD("Émeraude", 0xFF34D399),
    VIOLET("Violet", 0xFFA78BFA),
    AMBER("Ambre", 0xFFFBBF24),
}

data class AgentSettings(
    val themeMode: ThemeMode = ThemeMode.DARK,
    val cursorColor: CursorColorPreset = CursorColorPreset.CYAN,
    val cursorScale: Float = 1.0f,
    val cursorSpeedMs: Int = 200,
    val showCursorLabel: Boolean = true,
    val showAnnotations: Boolean = true,
    val requireConfirmationForSensitive: Boolean = true,
    val maxStepsPerTask: Int = 0, // 0 = unlimited autonomous execution
    val stepDelayMs: Int = 140,
    val includeUiHierarchy: Boolean = true,
    val autoMinimizeOnLaunch: Boolean = true,
    val memoryEnabled: Boolean = true,
    val calibrationGridEnabled: Boolean = true,
    // 3-Role Skydive-style harness
    val harnessEnabled: Boolean = true,
    val plannerProfileId: String = "preset-arena",
    val plannerModel: String = "",
    val decisionProfileId: String = "preset-arena",
    val decisionModel: String = "",
    val voiceProfileId: String = "preset-groq",
    val voiceSttModel: String = "whisper-large-v3-turbo",
    val voiceTtsEnabled: Boolean = true,
)

class AppPreferences(private val context: Context) {

    val settings: Flow<AgentSettings> = context.dataStore.data.map { prefs ->
        AgentSettings(
            themeMode = runCatching {
                ThemeMode.valueOf(prefs[KEY_THEME_MODE] ?: ThemeMode.DARK.name)
            }.getOrDefault(ThemeMode.DARK),
            cursorColor = runCatching {
                CursorColorPreset.valueOf(prefs[KEY_CURSOR_COLOR] ?: CursorColorPreset.CYAN.name)
            }.getOrDefault(CursorColorPreset.CYAN),
            cursorScale = (prefs[KEY_CURSOR_SCALE] ?: 1.0f).coerceIn(0.7f, 1.6f),
            cursorSpeedMs = (prefs[KEY_CURSOR_SPEED_MS] ?: 200).coerceIn(100, 750),
            showCursorLabel = prefs[KEY_SHOW_CURSOR_LABEL] ?: true,
            showAnnotations = prefs[KEY_SHOW_ANNOTATIONS] ?: true,
            requireConfirmationForSensitive = prefs[KEY_REQUIRE_CONFIRM] ?: true,
            maxStepsPerTask = (prefs[KEY_MAX_STEPS] ?: 0).let { if (it <= 0) 0 else it.coerceIn(5, 500) },
            stepDelayMs = (prefs[KEY_STEP_DELAY_MS] ?: 140).coerceIn(60, 2500),
            includeUiHierarchy = prefs[KEY_INCLUDE_UI_TREE] ?: true,
            autoMinimizeOnLaunch = prefs[KEY_AUTO_MINIMIZE] ?: true,
            memoryEnabled = prefs[KEY_MEMORY_ENABLED] ?: true,
            calibrationGridEnabled = prefs[KEY_CALIBRATION_GRID] ?: true,
            harnessEnabled = prefs[KEY_HARNESS_ENABLED] ?: true,
            plannerProfileId = prefs[KEY_PLANNER_PROFILE_ID]?.takeIf { it.isNotBlank() } ?: "preset-arena",
            plannerModel = prefs[KEY_PLANNER_MODEL].orEmpty(),
            decisionProfileId = prefs[KEY_DECISION_PROFILE_ID]?.takeIf { it.isNotBlank() } ?: "preset-arena",
            decisionModel = prefs[KEY_DECISION_MODEL].orEmpty(),
            voiceProfileId = prefs[KEY_VOICE_PROFILE_ID]?.takeIf { it.isNotBlank() } ?: "preset-groq",
            voiceSttModel = prefs[KEY_VOICE_STT_MODEL]?.takeIf { it.isNotBlank() } ?: "whisper-large-v3-turbo",
            voiceTtsEnabled = prefs[KEY_VOICE_TTS_ENABLED] ?: true,
        )
    }

    suspend fun setThemeMode(mode: ThemeMode) {
        context.dataStore.edit { it[KEY_THEME_MODE] = mode.name }
    }

    suspend fun setCursorColor(preset: CursorColorPreset) {
        context.dataStore.edit { it[KEY_CURSOR_COLOR] = preset.name }
    }

    suspend fun setCursorScale(scale: Float) {
        context.dataStore.edit { it[KEY_CURSOR_SCALE] = scale.coerceIn(0.7f, 1.6f) }
    }

    suspend fun setCursorSpeedMs(ms: Int) {
        context.dataStore.edit { it[KEY_CURSOR_SPEED_MS] = ms.coerceIn(100, 750) }
    }

    suspend fun setShowCursorLabel(enabled: Boolean) {
        context.dataStore.edit { it[KEY_SHOW_CURSOR_LABEL] = enabled }
    }

    suspend fun setShowAnnotations(enabled: Boolean) {
        context.dataStore.edit { it[KEY_SHOW_ANNOTATIONS] = enabled }
    }

    suspend fun setRequireConfirmation(enabled: Boolean) {
        context.dataStore.edit { it[KEY_REQUIRE_CONFIRM] = enabled }
    }

    suspend fun setMaxSteps(steps: Int) {
        context.dataStore.edit { it[KEY_MAX_STEPS] = if (steps <= 0) 0 else steps.coerceIn(5, 500) }
    }

    suspend fun setStepDelayMs(ms: Int) {
        context.dataStore.edit { it[KEY_STEP_DELAY_MS] = ms.coerceIn(60, 2500) }
    }

    suspend fun setIncludeUiHierarchy(enabled: Boolean) {
        context.dataStore.edit { it[KEY_INCLUDE_UI_TREE] = enabled }
    }

    suspend fun setAutoMinimizeOnLaunch(enabled: Boolean) {
        context.dataStore.edit { it[KEY_AUTO_MINIMIZE] = enabled }
    }

    suspend fun setMemoryEnabled(enabled: Boolean) {
        context.dataStore.edit { it[KEY_MEMORY_ENABLED] = enabled }
    }

    suspend fun setCalibrationGridEnabled(enabled: Boolean) {
        context.dataStore.edit { it[KEY_CALIBRATION_GRID] = enabled }
    }

    suspend fun setHarnessEnabled(enabled: Boolean) {
        context.dataStore.edit { it[KEY_HARNESS_ENABLED] = enabled }
    }

    suspend fun setPlannerRole(profileId: String, model: String) {
        context.dataStore.edit {
            it[KEY_PLANNER_PROFILE_ID] = profileId
            it[KEY_PLANNER_MODEL] = model.trim()
        }
    }

    suspend fun setDecisionRole(profileId: String, model: String) {
        context.dataStore.edit {
            it[KEY_DECISION_PROFILE_ID] = profileId
            it[KEY_DECISION_MODEL] = model.trim()
        }
    }

    suspend fun setVoiceRole(profileId: String, sttModel: String) {
        context.dataStore.edit {
            it[KEY_VOICE_PROFILE_ID] = profileId
            it[KEY_VOICE_STT_MODEL] = sttModel.trim()
        }
    }

    suspend fun setVoiceTtsEnabled(enabled: Boolean) {
        context.dataStore.edit { it[KEY_VOICE_TTS_ENABLED] = enabled }
    }

    companion object {
        private val KEY_THEME_MODE = stringPreferencesKey("theme_mode")
        private val KEY_CURSOR_COLOR = stringPreferencesKey("cursor_color")
        private val KEY_CURSOR_SCALE = floatPreferencesKey("cursor_scale")
        private val KEY_CURSOR_SPEED_MS = intPreferencesKey("cursor_speed_ms")
        private val KEY_SHOW_CURSOR_LABEL = booleanPreferencesKey("show_cursor_label")
        private val KEY_SHOW_ANNOTATIONS = booleanPreferencesKey("show_annotations")
        private val KEY_REQUIRE_CONFIRM = booleanPreferencesKey("require_confirm")
        private val KEY_MAX_STEPS = intPreferencesKey("max_steps")
        private val KEY_STEP_DELAY_MS = intPreferencesKey("step_delay_ms")
        private val KEY_INCLUDE_UI_TREE = booleanPreferencesKey("include_ui_tree")
        private val KEY_AUTO_MINIMIZE = booleanPreferencesKey("auto_minimize")
        private val KEY_MEMORY_ENABLED = booleanPreferencesKey("memory_enabled")
        private val KEY_CALIBRATION_GRID = booleanPreferencesKey("calibration_grid")
        private val KEY_HARNESS_ENABLED = booleanPreferencesKey("harness_enabled")
        private val KEY_PLANNER_PROFILE_ID = stringPreferencesKey("planner_profile_id")
        private val KEY_PLANNER_MODEL = stringPreferencesKey("planner_model")
        private val KEY_DECISION_PROFILE_ID = stringPreferencesKey("decision_profile_id")
        private val KEY_DECISION_MODEL = stringPreferencesKey("decision_model")
        private val KEY_VOICE_PROFILE_ID = stringPreferencesKey("voice_profile_id")
        private val KEY_VOICE_STT_MODEL = stringPreferencesKey("voice_stt_model")
        private val KEY_VOICE_TTS_ENABLED = booleanPreferencesKey("voice_tts_enabled")
    }
}
