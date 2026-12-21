package com.example.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [ModelProfileEntity::class, AgentSessionEntity::class, AgentStepEntity::class],
    version = 1,
    exportSchema = false,
)
abstract class SkyPilotDatabase : RoomDatabase() {
    abstract fun modelProfileDao(): ModelProfileDao
    abstract fun agentSessionDao(): AgentSessionDao

    companion object {
        @Volatile
        private var instance: SkyPilotDatabase? = null

        fun getInstance(context: Context): SkyPilotDatabase {
            return instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    SkyPilotDatabase::class.java,
                    "skypilot.db",
                ).build().also { instance = it }
            }
        }
    }
}
