package com.estundnzettl.app.data.db

import androidx.room.Dao
import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import com.estundnzettl.app.data.sync.digest
import com.estundnzettl.app.data.sync.entryJson
import com.estundnzettl.app.data.sync.syncValue
import com.estundnzettl.core.calc.WorkCodes
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.encodeToString

/** Device-local projection only. Neither discard nor sync a row because of a heuristic.
 * Decisions apply to one exact revision, not the ID or project of future entries. */
@Entity(tableName = "demo_review")
data class DemoReview(@PrimaryKey val entryId: Long, val fingerprint: String, val state: String) {
    companion object {
        const val SEPARATE = "separate"
        const val REAL = "real"
    }
}

data class DemoItem(@Embedded val entry: EntryRow, @Embedded val review: DemoReview, val hasFiles: Boolean)

@Dao
interface DemoReviewDao {
    // The normal UI needs only existence, never the originals or their attachments.
    @Query("SELECT EXISTS(SELECT 1 FROM demo_review)") fun observeAvailable(): Flow<Boolean>
    @Query("SELECT EXISTS(SELECT 1 FROM demo_review)") suspend fun available(): Boolean

    @Query("SELECT entries.*, demo_review.*, EXISTS(SELECT 1 FROM attachments a WHERE a.entryId=entries.id) AS hasFiles " +
        "FROM demo_review JOIN entries ON entries.id=demo_review.entryId ORDER BY entries.date DESC, entries.id")
    fun observe(): Flow<List<DemoItem>>

    @Query("SELECT * FROM entries WHERE id BETWEEN :first AND :last")
    suspend fun range(first: Long, last: Long): List<EntryRow>

    @Query("SELECT * FROM demo_review") suspend fun all(): List<DemoReview>
    @Query("DELETE FROM demo_review WHERE entryId = :id") suspend fun forget(id: Long)
    @Query("DELETE FROM demo_review") suspend fun clear()
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun put(row: DemoReview)
}

// The native generator used sequential IDs for at most 65 weekdays x two rows.
// A date, title, code, profile or legacy millisecond ID alone is NOT provenance.
private const val FIRST = 1_700_000_000_000L
private const val LAST = FIRST + 129
private val projects = setOf("Projekt A", "Projekt B", "Projekt Gemeinde", "Büro / Werkstatt", "Projekt C")
private val codes = setOf(1, 3, 4, 5, 6, WorkCodes.ARRIVAL)

internal fun EntryRow.possibleDemo(): Boolean = id in FIRST..LAST && when (type) {
    "work" -> project in projects && code in codes && start != null && end != null
    "sick" -> project == "Krank" && start == null && end == null && code == null
    "vacation" -> project == "Urlaub" && start == null && end == null && code == null
    else -> false
}

internal fun EntryRow.reviewKey() = digest(entryJson.encodeToString(syncValue()))

/** Caller owns the Room transaction (restore, startup, worker or projection). */
internal suspend fun AppDatabase.refreshDemoReview(): List<DemoReview> {
    val dao = demoReviewDao()
    val existing = dao.all().associateBy { it.entryId }.toMutableMap()
    val result = dao.range(FIRST, LAST).filter { it.possibleDemo() }.map { entry ->
        val fingerprint = entry.reviewKey()
        // Old build 41 'pending' rows were already excluded from hours. Preserve that
        // exclusion without a to-do list. Only an explicit, exact approval opts back in.
        val previous = existing.remove(entry.id)
        val state = if (previous?.state == DemoReview.REAL && previous.fingerprint == fingerprint) {
            DemoReview.REAL
        } else DemoReview.SEPARATE
        DemoReview(entry.id, fingerprint, state).also { if (it != previous) dao.put(it) }
    }
    for (id in existing.keys) dao.forget(id)
    return result
}

internal fun Collection<DemoReview>.separateIds(): Set<Long> =
    filter { it.state != DemoReview.REAL }.mapTo(mutableSetOf()) { it.entryId }
