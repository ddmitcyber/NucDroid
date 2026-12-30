package com.nucdroid.app.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [ScanEntity::class, FindingEntity::class, FindingAnalysisEntity::class],
    version = 3,
    exportSchema = false
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun scanDao(): ScanDao

    companion object {
        /**
         * Migrasi 1 -> 2: hanya menambah tabel finding_analyses. Tabel scans dan
         * findings lama tidak disentuh, jadi riwayat scan dan temuan tetap utuh.
         */
        val MIGRATION_1_2: Migration = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `finding_analyses` (" +
                        "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`findingId` INTEGER NOT NULL, " +
                        "`analysis` TEXT NOT NULL, " +
                        "`model` TEXT NOT NULL, " +
                        "`analyzedAt` INTEGER NOT NULL, " +
                        "FOREIGN KEY(`findingId`) REFERENCES `findings`(`id`) " +
                        "ON UPDATE NO ACTION ON DELETE CASCADE )"
                )
                db.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS `index_finding_analyses_findingId` " +
                        "ON `finding_analyses` (`findingId`)"
                )
            }
        }

        /**
         * Migrasi 2 -> 3: menambah metadata scan (preset, durasi, template
         * dieksekusi, HTTP connections, versi template) ke tabel scans.
         * Tabel findings dan finding_analyses tidak disentuh.
         */
        val MIGRATION_2_3: Migration = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `scans` ADD COLUMN `presetId` TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE `scans` ADD COLUMN `durationMs` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `scans` ADD COLUMN `executedTemplates` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `scans` ADD COLUMN `httpConnections` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `scans` ADD COLUMN `templateVersion` TEXT NOT NULL DEFAULT ''")
            }
        }

        @Volatile
        private var instance: AppDatabase? = null

        fun get(context: Context): AppDatabase {
            return instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "nucdroid.db"
                )
                    .addMigrations(MIGRATION_1_2, MIGRATION_2_3)
                    .build()
                    .also { instance = it }
            }
        }
    }
}
