package com.example.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

@Database(
    entities = [
        PcProfileEntity::class,
        ControlPresetEntity::class,
        SessionLogEntity::class
    ],
    version = 4,
    exportSchema = false
)
abstract class PulseDeckDatabase : RoomDatabase() {
    abstract fun pcProfileDao(): PcProfileDao
    abstract fun controlPresetDao(): ControlPresetDao
    abstract fun sessionLogDao(): SessionLogDao

    companion object {
        @Volatile
        private var INSTANCE: PulseDeckDatabase? = null

        private val MIGRATION_1_2 = object : androidx.room.migration.Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE pc_profiles ADD COLUMN useTls INTEGER NOT NULL DEFAULT 0")
            }
        }

        private val MIGRATION_2_3 = object : androidx.room.migration.Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE control_presets ADD COLUMN customButtonsJson TEXT NOT NULL DEFAULT '[]'")
                db.execSQL("ALTER TABLE control_presets ADD COLUMN customTouchpadEnabled INTEGER NOT NULL DEFAULT 1")
            }
        }

        private val MIGRATION_3_4 = object : androidx.room.migration.Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE pc_profiles ADD COLUMN hostId TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE pc_profiles ADD COLUMN tailscaleIp TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE pc_profiles ADD COLUMN autoWake INTEGER NOT NULL DEFAULT 1")
            }
        }

        fun getInstance(context: Context): PulseDeckDatabase {
            return INSTANCE ?: synchronized(this) {
                val instance = Room.databaseBuilder(
                    context.applicationContext,
                    PulseDeckDatabase::class.java,
                    "pulsedeck.db"
                )
                    .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4)
                    .addCallback(SeedPresetsCallback())
                    .build()
                INSTANCE = instance
                instance
            }
        }

        private class SeedPresetsCallback : Callback() {
            override fun onCreate(db: SupportSQLiteDatabase) {
                super.onCreate(db)
                CoroutineScope(Dispatchers.IO).launch {
                    db.execSQL(
                        """
                        INSERT INTO control_presets 
                        (name, overlayOpacity, controlScale, mouseSensitivity, invertYAxis, deadzone, hapticsEnabled, showShoulderTriggers, showDpad, defaultMouseMode)
                        VALUES 
                        ('Экшен / Геймпад', 0.72, 1.0, 1.25, 0, 0.12, 1, 1, 1, 'ABSOLUTE'),
                        ('Шутер / Тачпад + FPS', 0.62, 0.92, 1.85, 0, 0.08, 1, 1, 0, 'RELATIVE')
                        """.trimIndent()
                    )
                }
            }
        }
    }
}
