package com.estundnzettl.app.data.sync

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import com.estundnzettl.app.data.db.EntryRow
import com.estundnzettl.app.data.db.SEPARATE
import kotlinx.coroutines.flow.Flow

// Deliberately not settings or backup data. The projection, receipts and outbox must commit
// in the SAME SQLite transaction as the entries they describe. No network I/O in this DAO.
@Entity(tableName = "entry_sync_versions", indices = [Index("entryId"), Index("visible")])
data class SyncVersionRow(
    @PrimaryKey val version: String,
    val entryId: Long,
    val value: String?, // canonical entry JSON; null is a tombstone, not an unknown version
    val singleParent: String?, // common base for safe independent-field merges
    val head: Boolean,
    val visible: Boolean, // last local per-ID baseline; not necessarily booked when a SyncHoldRow exists
)

@Entity(tableName = "entry_sync_batches")
data class SyncBatchRow(
    @PrimaryKey val id: String,
    val digest: String,
    val pendingPayload: String?, // exact bytes for retry, then null; immutable receipt survives
)

data class SyncReceipt(val id: String, val digest: String)
data class SyncVersionRef(val version: String, val entryId: Long)

/** Local projection only. Its raw entry can still own attachments, but does not contribute any
 * hours. historyId points to the currently actionable comparison of the two immutable originals. */
@Entity(tableName = "entry_sync_holds")
data class SyncHoldRow(@PrimaryKey val heldId: Long, val bookedId: Long, val frontier: String, val historyId: Long)

@Entity(tableName = "entry_sync_history", indices = [Index("entryId")])
data class SyncHistoryRow(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val entryId: Long,
    val timestamp: Long,
    val summary: String,
    val unread: Boolean,
    val choices: String?, // only the current, unresolved event for each entry has choices
)

@Dao
interface EntrySyncDao {
    @Query("SELECT * FROM entries ORDER BY date DESC, id DESC") suspend fun storedEntries(): List<EntryRow>

    @Query("SELECT EXISTS(SELECT 1 FROM entry_sync_versions)") suspend fun hasVersions(): Boolean

    @Query("SELECT * FROM entry_sync_versions WHERE version = :version")
    suspend fun version(version: String): SyncVersionRow?

    @Query("SELECT * FROM entry_sync_versions WHERE visible = 1")
    suspend fun visible(): List<SyncVersionRow>

    @Query("SELECT * FROM entry_sync_versions WHERE visible = 1 AND entryId = :id")
    suspend fun visible(id: Long): SyncVersionRow?

    @Query("SELECT * FROM entry_sync_versions WHERE head = 1 AND entryId = :id ORDER BY version")
    suspend fun heads(id: Long): List<SyncVersionRow>

    @Query("SELECT version,entryId FROM entry_sync_versions WHERE version IN (:versions)")
    suspend fun known(versions: List<String>): List<SyncVersionRef>

    @Insert
    suspend fun insertVersions(rows: List<SyncVersionRow>)

    @Query("UPDATE entry_sync_versions SET head = 0 WHERE version IN (:versions)")
    suspend fun consume(versions: List<String>)

    @Query("UPDATE entry_sync_versions SET visible = 0 WHERE entryId = :id AND visible = 1")
    suspend fun clearVisible(id: Long)

    @Query("UPDATE entry_sync_versions SET visible = 1 WHERE version = :version AND head = 1")
    suspend fun show(version: String): Int

    @Query("SELECT id,digest FROM entry_sync_batches WHERE id IN (:ids)")
    suspend fun receipts(ids: List<String>): List<SyncReceipt>

    @Insert
    suspend fun insertBatches(rows: List<SyncBatchRow>)

    @Query("SELECT id FROM entry_sync_batches WHERE pendingPayload IS NULL")
    suspend fun confirmedIds(): List<String>

    @Query("SELECT EXISTS(SELECT 1 FROM attachments WHERE entryId = :entryId)")
    suspend fun hasAttachments(entryId: Long): Boolean

    @Query("SELECT DISTINCT entryId FROM attachments")
    suspend fun attachedIds(): List<Long>

    @Query("UPDATE attachments SET entryId = :kept WHERE entryId = :skipped")
    suspend fun relinkAttachments(skipped: Long, kept: Long)

    @Query("SELECT * FROM entry_sync_holds") suspend fun holds(): List<SyncHoldRow>
    @Insert suspend fun hold(row: SyncHoldRow)
    @Query("DELETE FROM entry_sync_holds WHERE heldId = :id") suspend fun release(id: Long)
    @Query("DELETE FROM entry_sync_holds") suspend fun clearHolds()

    @Query("SELECT * FROM entry_sync_batches WHERE pendingPayload IS NOT NULL ORDER BY rowid")
    suspend fun pending(): List<SyncBatchRow>

    @Query("UPDATE entry_sync_batches SET pendingPayload = NULL WHERE id IN (:ids)")
    suspend fun acknowledge(ids: List<String>)

    @Insert
    suspend fun record(row: SyncHistoryRow): Long

    @Query("UPDATE entry_sync_history SET choices = NULL WHERE entryId = :entryId AND choices IS NOT NULL AND id NOT IN (SELECT historyId FROM entry_sync_holds)")
    suspend fun retireChoices(entryId: Long)

    @Query("UPDATE entry_sync_history SET choices = NULL WHERE id = :id") suspend fun retireHold(id: Long)

    // Retain every original event in the journal. Keep separated entries out of the
    // normal change feed, unread badges and conflict dialogs as well as hour totals.
    @Query("SELECT * FROM entry_sync_history WHERE entryId NOT IN " + SEPARATE + " ORDER BY id DESC")
    fun observeHistory(): Flow<List<SyncHistoryRow>>

    @Query("UPDATE entry_sync_history SET unread = 0 WHERE unread = 1 AND entryId NOT IN " + SEPARATE)
    suspend fun markRead()

    @Query("DELETE FROM entry_sync_history") suspend fun clearHistory()
    @Query("DELETE FROM entry_sync_versions") suspend fun clearVersions()
    @Query("DELETE FROM entry_sync_batches") suspend fun clearBatches()
}
