package com.example.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [
        ScheduledTaskEntity::class,
        CommandLogEntity::class,
        ProtectedAppEntity::class,
    ],
    version = 1,
    exportSchema = false,
)
abstract class MacDiveDatabase : RoomDatabase() {
    abstract fun taskDao(): ScheduledTaskDao
    abstract fun logDao(): CommandLogDao
    abstract fun protectedAppDao(): ProtectedAppDao

    companion object {
        @Volatile
        private var INSTANCE: MacDiveDatabase? = null

        fun getInstance(context: Context): MacDiveDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    MacDiveDatabase::class.java,
                    "macdive_local.db",
                ).fallbackToDestructiveMigration(dropAllTables = true)
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}
