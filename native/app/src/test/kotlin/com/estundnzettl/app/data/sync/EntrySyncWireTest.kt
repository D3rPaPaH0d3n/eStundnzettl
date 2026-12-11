package com.estundnzettl.app.data.sync

import com.estundnzettl.app.data.db.EntryRow
import kotlinx.serialization.encodeToString
import org.junit.Assert.*
import org.junit.Test

class EntrySyncWireTest {
    private val row = EntryRow(78, date = "2026-03-04")
    private fun root(r: EntryRow) = EntryRevision(r.id, emptyList(), r.syncValue())

    @Test fun v1RevisionHashIsStableAcrossInstallationsAndAppUpgrades() {
        val expected = "f67267755a63097a34129e80da95e800aa2a2e9cc7f307512307256fef57d18f"
        assertEquals(expected, root(row).version())
        assertEquals(expected, root(row.copy(project = "", start = "", pauseIntervals = "[]")).version())
        val sameValueLater = root(row).copy(parents = listOf(expected))
        assertNotEquals(expected, sameValueLater.version())
        assertNotEquals(expected, root(row.copy(overnight = true)).version())
    }

    @Test fun initialImportIsSplitByCountAndEncodedBytes() {
        val operations = (0..256).map { root(row.copy(id = it.toLong(), project = "🏗".repeat(2000))) }
        val batches = operations.batches()
        assertTrue(batches.size > 3); assertEquals(batches.size, batches.map { it.id }.distinct().size)
        val decoded = batches.flatMap { stored ->
            val payload = checkNotNull(stored.pendingPayload)
            assertTrue(payload.encodeToByteArray().size <= JOURNAL_BATCH_BYTES)
            assertEquals(stored.digest, digest(payload))
            val batch = entryJson.decodeFromString<EntryBatch>(payload)
            batch.checkValid(stored.id)
            batch.revisions
        }
        assertEquals(operations, decoded)
    }

    @Test fun rejectsMalformedDataOrAPartiallyUnderstoodFutureVersion() {
        fun invalid(r: EntryRevision) = assertTrue(runCatching { r.checkValid() }.isFailure)
        invalid(root(row.copy(date = "2026-02-31")))
        invalid(root(row.copy(type = "new-type")))
        invalid(root(row.copy(start = "x")))
        invalid(EntryRevision(row.id, emptyList(), null))
        invalid(EntryRevision(row.id, listOf("not-a-parent-hash"), null))
        val original = root(row).batchesForTest()
        assertTrue(runCatching { original.copy(schema = 3).checkValid(original.id) }.isFailure)
        val changed = entryJson.encodeToString(original).replace("\"pause\":0", "\"futureColumn\":true,\"pause\":0")
        assertTrue(runCatching { entryJson.decodeFromString<EntryBatch>(changed) }.isFailure)
    }

    private fun EntryRevision.batchesForTest() = EntryBatch(1, "00000000-0000-0000-0000-000000000001", listOf(this))

    @Test fun v1SeedsStillReadButTheFenceAndNewOutboxAreNotV1() {
        val old = root(row).batchesForTest()
        val body = entryJson.encodeToString(old)
        assertFalse("v1 envelope must round-trip without adding fields", "overlap" in body)
        entryJson.decodeFromString<EntryBatch>(body).checkValid(old.id)
        val fence = entryJson.decodeFromString<EntryBatch>(overlapFence)
        fence.checkValid(OVERLAP_FENCE_ID)
        assertEquals(OVERLAP_FENCE_ID, batchId(batchName(OVERLAP_FENCE_ID))) // both transports use the v1 listing namespace
        // The shipping v1 preview requires BOTH schema == 1 and at least one revision.
        assertEquals(2, fence.schema); assertTrue(fence.revisions.isEmpty())
        val new = entryJson.decodeFromString<EntryBatch>(root(row).let { listOf(it).batches().single().pendingPayload!! })
        assertEquals(2, new.schema); assertEquals(old.revisions.single().version(), new.revisions.single().version())
        assertTrue(runCatching { old.copy(overlap = OverlapDecision("x", "y")).checkValid(old.id) }.isFailure)
    }
}
