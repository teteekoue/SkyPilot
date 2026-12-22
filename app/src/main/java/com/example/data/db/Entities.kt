package com.example.data.db

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "model_profiles")
data class ModelProfileEntity(
    @PrimaryKey val id: String,
    val presetId: String,
    val name: String,
    val baseUrl: String,
    val selectedModel: String,
    val supportsVision: Boolean = true,
    val temperature: Float = 0.2f,
    val maxTokens: Int = 1536,
    val systemPromptAddon: String = "",
    val isActive: Boolean = false,
    val lastLatencyMs: Long? = null,
    val updatedAt: Long = System.currentTimeMillis(),
)

@Entity(tableName = "agent_sessions")
data class AgentSessionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val prompt: String,
    val modelName: String,
    val providerName: String,
    val status: String, // RUNNING, DONE, STOPPED, ERROR
    val stepCount: Int = 0,
    val summary: String = "",
    val startedAt: Long = System.currentTimeMillis(),
    val endedAt: Long? = null,
)

@Entity(
    tableName = "agent_steps",
    foreignKeys = [
        ForeignKey(
            entity = AgentSessionEntity::class,
            parentColumns = ["id"],
            childColumns = ["sessionId"],
            onDelete = ForeignKey.CASCADE,
        )
    ],
    indices = [Index("sessionId")],
)
data class AgentStepEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val sessionId: Long,
    val stepIndex: Int,
    val thought: String,
    val actionType: String,
    val label: String,
    val x: Int?,
    val y: Int?,
    val endX: Int?,
    val endY: Int?,
    val textPayload: String?,
    val success: Boolean,
    val errorMessage: String? = null,
    val timestamp: Long = System.currentTimeMillis(),
)

@Entity(tableName = "agent_memories")
data class AgentMemoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val kind: String, // "FACT" or "EPISODE"
    val content: String,
    val packageName: String = "",
    val relatedPrompt: String = "",
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
)
