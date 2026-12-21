package com.example.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

@Dao
interface ModelProfileDao {
    @Query("SELECT * FROM model_profiles ORDER BY isActive DESC, updatedAt DESC")
    fun observeAll(): Flow<List<ModelProfileEntity>>

    @Query("SELECT * FROM model_profiles WHERE isActive = 1 LIMIT 1")
    fun observeActive(): Flow<ModelProfileEntity?>

    @Query("SELECT * FROM model_profiles WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): ModelProfileEntity?

    @Query("SELECT COUNT(*) FROM model_profiles")
    suspend fun count(): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(profile: ModelProfileEntity)

    @Query("UPDATE model_profiles SET isActive = 0")
    suspend fun clearActive()

    @Query("UPDATE model_profiles SET isActive = 1 WHERE id = :id")
    suspend fun markActive(id: String)

    @Transaction
    suspend fun setActive(id: String) {
        clearActive()
        markActive(id)
    }

    @Query("UPDATE model_profiles SET lastLatencyMs = :latencyMs WHERE id = :id")
    suspend fun updateLatency(id: String, latencyMs: Long?)

    @Query("DELETE FROM model_profiles WHERE id = :id")
    suspend fun deleteById(id: String)
}

@Dao
interface AgentSessionDao {
    @Query("SELECT * FROM agent_sessions ORDER BY startedAt DESC")
    fun observeSessions(): Flow<List<AgentSessionEntity>>

    @Query("SELECT * FROM agent_steps WHERE sessionId = :sessionId ORDER BY stepIndex ASC")
    fun observeStepsForSession(sessionId: Long): Flow<List<AgentStepEntity>>

    @Insert
    suspend fun insertSession(session: AgentSessionEntity): Long

    @Query(
        "UPDATE agent_sessions SET status = :status, stepCount = :stepCount, summary = :summary, endedAt = :endedAt WHERE id = :sessionId"
    )
    suspend fun updateSessionStatus(
        sessionId: Long,
        status: String,
        stepCount: Int,
        summary: String,
        endedAt: Long?,
    )

    @Insert
    suspend fun insertStep(step: AgentStepEntity)

    @Query("DELETE FROM agent_sessions WHERE id = :sessionId")
    suspend fun deleteSession(sessionId: Long)

    @Query("DELETE FROM agent_sessions")
    suspend fun clearAll()
}
