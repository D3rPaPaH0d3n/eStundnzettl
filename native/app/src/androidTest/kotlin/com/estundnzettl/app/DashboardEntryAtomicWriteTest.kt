package com.estundnzettl.app

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.estundnzettl.app.data.db.AppDatabase
import com.estundnzettl.app.data.toDomain
import com.estundnzettl.app.data.toRow
import com.estundnzettl.core.model.Entry
import com.estundnzettl.core.model.EntryId
import com.estundnzettl.core.model.EntryType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DashboardEntryAtomicWriteTest {
    // A local Room DB only: no sync account, journal, or coordinator participates in the guard.
    private val db = Room.inMemoryDatabaseBuilder(
        InstrumentationRegistry.getInstrumentation().targetContext, AppDatabase::class.java,
    ).build()
    private val id = 1L
    private val sick = Entry(EntryId.of(id), type = EntryType.SICK, date = "2026-06-15", netDuration = 510)
    private val edited = sick.copy(netDuration = 480).toRow()

    @After fun close() = db.close()

    @Test fun displayedCapDoesNotBlockEditOrConfirmedDeletionOfAnUnchangedRow() = runBlocking {
        suspend fun selectDisplayedAbsence(): Entry {
            val original = checkNotNull(db.entryDao().getById(id)).toDomain()
            val selected = mutableListOf<Entry>()
            val action = MainUiState(dashboardOriginals = listOf(original)).dashboardEntryAction { selected += it }
            action(original.copy(netDuration = 330))
            return selected.single()
        }

        db.entryDao().upsert(sick.toRow())
        assertTrue(db.writeEntryIfUnchanged(selectDisplayedAbsence(), edited))
        assertEquals(edited, db.entryDao().getById(id))
        assertTrue(db.writeEntryIfUnchanged(selectDisplayedAbsence(), replacement = null))
        assertNull(db.entryDao().getById(id))
    }

    @Test fun staleEditsAndDeletesNeverOverwriteAnotherRowOrRecreateAMissingOne() = runBlocking {
        val concurrent = sick.copy(netDuration = 330).toRow() // Looks exactly like the old displayed row.
        db.entryDao().upsert(concurrent)
        assertFalse(db.writeEntryIfUnchanged(sick, edited))
        assertFalse(db.writeEntryIfUnchanged(sick, replacement = null))
        assertFalse(db.writeEntryIfUnchanged(original = null, replacement = edited)) // New ID collided.
        assertEquals(concurrent, db.entryDao().getById(id))

        db.entryDao().deleteWithAttachments(id)
        assertFalse(db.writeEntryIfUnchanged(sick, edited))
        assertFalse(db.writeEntryIfUnchanged(sick, replacement = null))
        assertNull(db.entryDao().getById(id))
    }

    @Test fun newFormCannotReplaceAnOriginalHeldByAnOverlap() = runBlocking {
        db.entryDao().upsert(sick.toRow())
        db.entrySyncDao().hold(com.estundnzettl.app.data.sync.SyncHoldRow(id, 2L, "fixture-frontier", 1L))
        assertNull(db.entryDao().getById(id)) // not in reports, but still physically present
        assertFalse(db.writeEntryIfUnchanged(original = null, replacement = edited))
        db.entrySyncDao().release(id)
        assertEquals(sick.toRow(), db.entryDao().getById(id))
    }

    @Test fun onlyOneWriterCanCommitAgainstTheSameOriginal() = runBlocking {
        assertTrue(db.writeEntryIfUnchanged(original = null, replacement = sick.toRow()))
        val candidates = listOf(edited, sick.copy(netDuration = 300).toRow())
        val accepted = candidates.map { row ->
            async(Dispatchers.IO) { db.writeEntryIfUnchanged(sick, row) }
        }.awaitAll()
        assertEquals(1, accepted.count { it })
        assertEquals(candidates[accepted.indexOf(true)], db.entryDao().getById(id))
    }
}
