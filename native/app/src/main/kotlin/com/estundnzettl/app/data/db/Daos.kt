package com.estundnzettl.app.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

/**
 * DAOs — Query-Semantik (Sortierung, Konfliktverhalten, gekoppelte
 * Löschungen) entspricht den Repositories der TS-App
 * (src/db/repositories/).
 */

// Dashboard, reports, timer/defaults and ordinary forms see only booked entries. The raw
// original (including local attachment links) survives unchanged until an explicit decision.
internal const val SEPARATE = "(SELECT entryId FROM demo_review WHERE state != 'real')"
private const val BOOKED = "id NOT IN (SELECT heldId FROM entry_sync_holds) AND id NOT IN " + SEPARATE

@Dao
interface EntryDao {

    /** Alle Entries, sortiert nach Datum absteigend (neueste zuerst). */
    @Query("SELECT * FROM entries WHERE " + BOOKED + " ORDER BY date DESC, id DESC")
    fun observeAll(): Flow<List<EntryRow>>

    @Query("SELECT * FROM entries WHERE " + BOOKED + " ORDER BY date DESC, id DESC")
    suspend fun getAll(): List<EntryRow>

    @Query("SELECT * FROM entries WHERE id = :id AND " + BOOKED)
    suspend fun getById(id: Long): EntryRow?

    /** A fresh form may never replace another original, including a held sync entry. */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertNew(entry: EntryRow): Long

    /** INSERT OR REPLACE, wie insertEntry in der TS-App. */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entry: EntryRow)

    /**
     * Entry + zugehörige Attachments atomar löschen
     * (Verhalten von deleteEntryFromDb).
     */
    @Transaction
    suspend fun deleteWithAttachments(id: Long) {
        deleteAttachmentsForEntry(id)
        deleteById(id)
    }

    @Query("DELETE FROM attachments WHERE entryId = :entryId")
    suspend fun deleteAttachmentsForEntry(entryId: Long)

    @Query("DELETE FROM entries WHERE id = :id")
    suspend fun deleteById(id: Long)

    /** Alle Entries + Attachments löschen (deleteAllEntriesFromDb). */
    @Transaction
    suspend fun deleteAllWithAttachments() {
        deleteAllAttachments()
        deleteAll()
    }

    @Query("DELETE FROM attachments")
    suspend fun deleteAllAttachments()

    @Query("DELETE FROM entries")
    suspend fun deleteAll()

    /** Bulk-Insert für Migration/Import — ersetzt alle bestehenden Entries. */
    @Transaction
    suspend fun replaceAll(entries: List<EntryRow>) {
        deleteAll()
        insertAll(entries)
    }

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(entries: List<EntryRow>)
}

@Dao
interface SettingsDao {

    @Query("SELECT value FROM settings WHERE `key` = :key")
    suspend fun getValue(key: String): String?

    @Query("SELECT * FROM settings WHERE `key` IN (:keys)")
    fun observeValues(keys: List<String>): Flow<List<SettingRow>>

    @Query("SELECT * FROM settings")
    suspend fun getAll(): List<SettingRow>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun put(setting: SettingRow)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putAll(settings: List<SettingRow>)

    @Query("DELETE FROM settings WHERE `key` = :key")
    suspend fun delete(key: String)
}

@Dao
interface WorkCodeDao {

    @Query("SELECT * FROM work_codes ORDER BY id ASC")
    fun observeAll(): Flow<List<WorkCodeRow>>

    @Query("SELECT * FROM work_codes ORDER BY id ASC")
    suspend fun getAll(): List<WorkCodeRow>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(code: WorkCodeRow)

    @Query("DELETE FROM work_codes WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM work_codes")
    suspend fun deleteAll()

    @Transaction
    suspend fun replaceAll(codes: List<WorkCodeRow>) {
        deleteAll()
        insertAll(codes)
    }

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(codes: List<WorkCodeRow>)
}

@Dao
interface AttachmentDao {

    @Query("SELECT * FROM attachments WHERE entryId = :entryId ORDER BY createdAt ASC")
    suspend fun getForEntry(entryId: Long): List<AttachmentRow>

    @Query("SELECT * FROM attachments WHERE entryId NOT IN " + SEPARATE)
    suspend fun getAll(): List<AttachmentRow>

    // An attachment picker can return AFTER a sync choice retired its entry. Protect the
    // existence check and write in the same transaction. The caller removes its new temporary
    // file on failure. Snapshot imports deliberately use the separate bulk path below.
    @Query("SELECT :id IN " + SEPARATE + " OR EXISTS(SELECT 1 FROM entry_sync_versions WHERE entryId = :id AND visible = 1) " +
        "AND NOT EXISTS(SELECT 1 FROM entries WHERE id = :id AND " + BOOKED + ")")
    suspend fun isUnbookedSyncEntry(id: Long): Boolean

    @Transaction
    suspend fun upsert(attachment: AttachmentRow) {
        check(!isUnbookedSyncEntry(attachment.entryId)) { "Attachment target is no longer booked" }
        put(attachment)
    }

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun put(attachment: AttachmentRow)

    @Query("DELETE FROM attachments WHERE id = :id")
    suspend fun deleteById(id: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(attachments: List<AttachmentRow>)
}

@Dao
interface AttachmentLabelDao {

    @Query("SELECT * FROM attachment_labels ORDER BY position ASC")
    suspend fun getAll(): List<AttachmentLabelRow>

    /** MRU-Liste komplett ersetzen (max. 20 Einträge, position 0 = neueste). */
    @Transaction
    suspend fun replaceAll(labels: List<AttachmentLabelRow>) {
        deleteAll()
        insertAll(labels)
    }

    @Query("DELETE FROM attachment_labels")
    suspend fun deleteAll()

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(labels: List<AttachmentLabelRow>)

    /**
     * Ein Label an Position 0 einfügen (MRU-Update, max. 20 Einträge) —
     * Ablauf identisch zu pushLabelSuggestion in attachmentsRepo.ts.
     */
    @Transaction
    suspend fun pushLabel(label: String) {
        deleteByLabel(label)
        shiftPositions()
        insertAll(listOf(AttachmentLabelRow(label = label, position = 0)))
        trimToLimit()
    }

    @Query("DELETE FROM attachment_labels WHERE label = :label")
    suspend fun deleteByLabel(label: String)

    @Query("UPDATE attachment_labels SET position = position + 1")
    suspend fun shiftPositions()

    @Query("DELETE FROM attachment_labels WHERE position >= 20")
    suspend fun trimToLimit()
}

@Dao
interface BackupMetadataDao {

    @Query("SELECT * FROM backup_metadata ORDER BY id DESC")
    suspend fun getAll(): List<BackupMetadataRow>

    @Insert
    suspend fun insert(row: BackupMetadataRow): Long

    @Query("DELETE FROM backup_metadata")
    suspend fun deleteAll()
}
