package com.example.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        ModelProfileEntity::class,
        AgentSessionEntity::class,
        AgentStepEntity::class,
        AgentMemoryEntity::class,
    ],
    version = 2,
    exportSchema = false,
)
abstract class SkyPilotDatabase : RoomDatabase() {
    abstract fun modelProfileDao(): ModelProfileDao
    abstract fun agentSessionDao(): AgentSessionDao
    abstract fun agentMemoryDao(): AgentMemoryDao

    companion object {
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `agent_memories` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `kind` TEXT NOT NULL,
                        `content` TEXT NOT NULL,
                        `packageName` TEXT NOT NULL DEFAULT '',
                        `relatedPrompt` TEXT NOT NULL DEFAULT '',
                        `createdAt` INTEGER NOT NULL,
                        `updatedAt` INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
            }
        }

        @Volatile
        private var instance: SkyPilotDatabase? = null

        fun getInstance(context: Context): SkyPilotDatabase {
            return instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    SkyPilotDatabase::class.java,
                    "skypilot.db",
                )
                    .addMigrations(MIGRATION_1_2)
                    .build()
                    .also { instance = it }
            }
        }
    }
}
