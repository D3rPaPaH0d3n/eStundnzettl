package com.estundnzettl.app.data.sync

import com.estundnzettl.app.data.db.EntryRow
import com.estundnzettl.app.data.toDomain
import com.estundnzettl.app.data.toRow
import com.estundnzettl.core.model.EntryType
import kotlinx.serialization.encodeToString
import org.junit.Assert.*
import org.junit.Test

class OnCallSyncTest {
    private val period = EntryRow(1, "on_call", "2026-12-18", "12:00", "06:00", endDate = "2026-12-21")
    private val work = EntryRow(2, "work", "2026-12-19", "14:00", "14:45", netDuration = 45)
    private fun root(row: EntryRow) = EntryRevision(row.id, emptyList(), row.syncValue())

    @Test fun endDateSurvivesRoomAndSyncWithoutChangingOrdinaryRevisions() {
        val entry = period.toDomain()
        assertEquals(EntryType.ON_CALL, entry.type)
        assertEquals(period, entry.toRow())
        val revisions = listOf(root(period), root(work))
        val stored = revisions.batches().single()
        val batch = entryJson.decodeFromString<EntryBatch>(checkNotNull(stored.pendingPayload))
        batch.checkValid(stored.id)
        assertEquals(listOf(period, work), batch.revisions.map { checkNotNull(it.value).toRow(it.entryId) })
        assertNotEquals(root(period).version(), root(period.copy(endDate = "2026-12-22")).version())
        assertFalse("endDate" in entryJson.encodeToString(root(work)))
    }

    @Test fun rejectsInvalidPeriodsAndEndDatesOnOtherTypes() {
        for (row in listOf(period.copy(endDate = null), period.copy(endDate = period.date),
            period.copy(endDate = "2026-12-32"), period.copy(netDuration = 45), work.copy(endDate = period.endDate))) {
            assertTrue(runCatching { root(row).checkValid() }.isFailure)
            assertTrue(runCatching { row.toDomain().toRow() }.isFailure)
        }
        assertNull(mergeIndependent(work.syncValue(), listOf(period.syncValue(), work.copy(overnight = true).syncValue())))
    }

    @Test fun holdsOnlyIntersectingEntriesOnTheSameTimeline() {
        val rows = listOf(period, work,
            period.copy(id = 3, date = "2026-12-20", endDate = "2026-12-20", start = "08:00", end = "10:00"),
            work.copy(id = 4, start = "14:15", end = "15:00"),
            period.copy(id = 5, date = "2026-12-21", start = "06:00", end = "08:00"),
        )
        val spans = rows.associate { it.id to checkNotNull(it.syncValue().span()) }
        assertFalse(spans.getValue(period.id).overlaps(spans.getValue(work.id)))
        assertEquals(mapOf(3L to 1L, 4L to 2L), planHolds(spans, emptySet()))
    }
}
