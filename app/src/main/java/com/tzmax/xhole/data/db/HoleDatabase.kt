package com.tzmax.xhole.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        ScriptEntity::class,
        ExecutionLogEntity::class,
        CustomEndpointEntity::class,
        ExclusionRuleEntity::class
    ],
    version = 2,
    exportSchema = true
)
abstract class HoleDatabase : RoomDatabase() {
    abstract fun scriptDao(): ScriptDao
    abstract fun executionLogDao(): ExecutionLogDao
    abstract fun customEndpointDao(): CustomEndpointDao
    abstract fun exclusionRuleDao(): ExclusionRuleDao

    companion object {
        private const val DB_NAME = "hole_console.db"

        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE scripts ADD COLUMN run_at TEXT NOT NULL DEFAULT 'DOCUMENT_IDLE'"
                )
                db.execSQL(
                    "ALTER TABLE scripts ADD COLUMN exclude_url_rule TEXT"
                )
                db.execSQL(
                    "ALTER TABLE scripts ADD COLUMN target_packages TEXT NOT NULL DEFAULT ''"
                )

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS custom_endpoints (
                        id TEXT NOT NULL PRIMARY KEY,
                        name TEXT NOT NULL,
                        host TEXT NOT NULL,
                        port INTEGER NOT NULL,
                        enabled INTEGER NOT NULL,
                        created_at INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS index_custom_endpoints_host_port ON custom_endpoints (host, port)"
                )

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS exclusion_rules (
                        id TEXT NOT NULL PRIMARY KEY,
                        rule_type TEXT NOT NULL,
                        pattern TEXT NOT NULL,
                        note TEXT,
                        enabled INTEGER NOT NULL,
                        created_at INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS index_exclusion_rules_rule_type ON exclusion_rules (rule_type)"
                )
                db.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS index_exclusion_rules_rule_type_pattern ON exclusion_rules (rule_type, pattern)"
                )
            }
        }

        fun create(context: Context): HoleDatabase {
            return Room.databaseBuilder(
                context.applicationContext,
                HoleDatabase::class.java,
                DB_NAME
            )
                .addMigrations(MIGRATION_1_2)
                .build()
        }
    }
}
