package com.tzmax.xhole.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [ScriptEntity::class, ExecutionLogEntity::class],
    version = 1,
    exportSchema = true
)
abstract class HoleDatabase : RoomDatabase() {
    abstract fun scriptDao(): ScriptDao
    abstract fun executionLogDao(): ExecutionLogDao

    companion object {
        private const val DB_NAME = "hole_console.db"

        fun create(context: Context): HoleDatabase {
            return Room.databaseBuilder(
                context.applicationContext,
                HoleDatabase::class.java,
                DB_NAME
            ).build()
        }
    }
}
