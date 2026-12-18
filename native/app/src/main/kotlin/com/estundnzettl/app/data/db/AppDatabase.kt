package com.estundnzettl.app.data.db

import android.content.Context
import androidx.room.AutoMigration
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import com.estundnzettl.app.data.sync.EntrySyncDao
import com.estundnzettl.app.data.sync.SyncBatchRow
import com.estundnzettl.app.data.sync.SyncHistoryRow
import com.estundnzettl.app.data.sync.SyncHoldRow
import com.estundnzettl.app.data.sync.SyncVersionRow

/**
 * Zentrale Room-Datenbank. Name und Tabellen entsprechen der SQLite-DB
 * der Capacitor-App ("estundnzettl", siehe src/db/schema.ts), damit der
 * spätere Datenimport 1:1 zeilenweise übernehmen kann.
 */
@Database(
    entities = [
        EntryRow::class,
        SettingRow::class,
        WorkCodeRow::class,
        AttachmentRow::class,
        AttachmentLabelRow::class,
        BackupMetadataRow::class,
        SyncVersionRow::class,
        SyncBatchRow::class,
        SyncHistoryRow::class,
        SyncHoldRow::class,
        DemoReview::class,
    ],
    // v2: entries.overnight (Nächtigung). Neue Spalte mit Standardwert —
    // Room erzeugt die Migration aus schemas/1.json und 2.json.
    // v3: nullable interval details; the legacy pause total stays intact.
    // v4: local-only causal sync journal (initially empty; never part of a backup export).
    // v5: reversible cross-ID holds. Existing entries, hashes, outbox bytes and receipts are unchanged.
    // v6: local, reversible review of unmarked examples. No change to entries or sync history.
    // v7: explicit end date for on-call periods. Existing bookings keep a null end date.
    version = 7,
    exportSchema = true,
    autoMigrations = [
        AutoMigration(from = 1, to = 2),
        AutoMigration(from = 2, to = 3),
        AutoMigration(from = 3, to = 4),
        AutoMigration(from = 4, to = 5),
        AutoMigration(from = 5, to = 6),
        AutoMigration(from = 6, to = 7),
    ],
)
abstract class AppDatabase : RoomDatabase() {

    abstract fun demoReviewDao(): DemoReviewDao
    abstract fun entryDao(): EntryDao
    abstract fun entrySyncDao(): EntrySyncDao
    abstract fun settingsDao(): SettingsDao
    abstract fun workCodeDao(): WorkCodeDao
    abstract fun attachmentDao(): AttachmentDao
    abstract fun attachmentLabelDao(): AttachmentLabelDao
    abstract fun backupMetadataDao(): BackupMetadataDao

    /**
     * Erzwingt einen WAL-Checkpoint (TRUNCATE), damit alle Daten in der
     * Hauptdatei landen. Ohne das lebt der komplette Datenbestand im
     * -wal-File und kann bei einem harten Prozess-Kill (z. B. App-Update)
     * verloren gehen, wenn SQLite den WAL beim nächsten Öffnen verwirft.
     */
    suspend fun checkpoint() {
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            runCatching {
                openHelper.writableDatabase
                    .query("PRAGMA wal_checkpoint(TRUNCATE)")
                    .use { it.moveToFirst() }
            }
        }
    }

    companion object {
        const val DB_NAME = "estundnzettl"

        @Volatile
        private var instance: AppDatabase? = null

        fun get(context: Context): AppDatabase =
            instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    DB_NAME,
                ).build().also { instance = it }
            }
    }
}
