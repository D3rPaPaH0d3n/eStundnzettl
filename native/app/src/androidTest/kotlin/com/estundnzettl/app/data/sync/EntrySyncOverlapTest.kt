package com.estundnzettl.app.data.sync

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.estundnzettl.app.data.db.AppDatabase
import com.estundnzettl.app.data.db.AttachmentRow
import com.estundnzettl.app.data.db.EntryRow
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

private inline fun <T> AppDatabase.withReplica(block: (AppDatabase) -> T): T = try { block(this) } finally { close() }

@RunWith(AndroidJUnit4::class)
class EntrySyncOverlapTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private fun db() = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
    private val shift = EntryRow(11, date = "2026-03-01", start = "08:00", end = "12:00", netDuration = 240)

    private class Cloud : EntrySyncTransport {
        val data = linkedMapOf<String, String>()
        var loseDecisionAck = false
        override suspend fun listIds() = data.keys.toSet()
        override suspend fun read(id: String) = data.getValue(id)
        override suspend fun publish(id: String, payload: String) {
            check(data.getOrPut(id) { payload } == payload)
            if (loseDecisionAck && entryJson.decodeFromString<EntryBatch>(payload).overlap != null) throw IOException("lost ack")
        }
        fun revisions() = data.values.flatMap { entryJson.decodeFromString<EntryBatch>(it).revisions }
    }
    private suspend fun EntrySyncLedger.reviews() = observeHistory().first().filter { it.alternatives.isNotEmpty() }
    private suspend fun EntrySyncLedger.pair() = reviews().single { it.alternatives.keys.first().startsWith("overlap:") }
    private fun SyncHistoryItem.pick(id: Long) = alternatives.entries.single { it.value.startsWith("#$id · ") }.key

    @Test fun identicalHoursKeepBothOriginalIdsAndOnlyOneBookingThroughRestartAndLostAck() = runBlocking {
        val file = "overlap-${UUID.randomUUID()}.db"
        fun open() = Room.databaseBuilder(context, AppDatabase::class.java, file).build()
        val tablet = db(); var phone = open()
        val b = EntrySyncLedger(tablet); val cloud = Cloud()
        val second = shift.copy(id = 22)
        val photoA = AttachmentRow("a", shift.id, fileName = "one.jpg", storagePath = "private/one.jpg")
        val photoB = AttachmentRow("b", second.id, fileName = "two.jpg", storagePath = "private/two.jpg")
        try {
            var a = EntrySyncLedger(phone)
            phone.entryDao().upsert(shift); tablet.entryDao().upsert(second)
            phone.attachmentDao().upsert(photoA); tablet.attachmentDao().upsert(photoB)
            exchangeEntries(a, cloud); exchangeEntries(b, cloud); exchangeEntries(a, cloud)
            assertEquals(listOf(shift), phone.entryDao().getAll()); assertEquals(listOf(second), tablet.entryDao().getAll())
            for (replica in listOf(phone, tablet)) assertEquals(setOf(shift, second), replica.entrySyncDao().storedEntries().toSet())
            val review = a.pair(); assertEquals(setOf(review.pick(11), review.pick(22)), b.pair().alternatives.keys)
            val historySize = a.observeHistory().first().size
            val stale = AttachmentRow("stale-picker", 22, storagePath = "private/new.jpg")
            assertTrue(runCatching { phone.attachmentDao().upsert(stale) }.isFailure)
            phone.entryDao().deleteById(22) // simulate a missing held projection, NOT a user decision in the booking UI
            assertTrue(a.prepare().isEmpty()); assertEquals(setOf(shift, second), phone.entrySyncDao().storedEntries().toSet())
            phone.close(); phone = open(); a = EntrySyncLedger(phone)
            repeat(2) { exchangeEntries(a, cloud); exchangeEntries(b, cloud) }
            assertEquals(historySize, a.observeHistory().first().size)
            assertEquals(2, cloud.revisions().size); assertTrue(cloud.revisions().all { it.parents.isEmpty() && it.value != null })
            assertEquals(listOf(photoA), phone.attachmentDao().getForEntry(11))
            a.resolve(review.entryId, review.pick(22)); cloud.loseDecisionAck = true
            assertTrue(runCatching { exchangeEntries(a, cloud) }.exceptionOrNull() is IOException)
            val objects = cloud.data.toMap(); phone.close(); phone = open(); a = EntrySyncLedger(phone)
            cloud.loseDecisionAck = false
            repeat(2) { exchangeEntries(b, cloud); exchangeEntries(a, cloud) }
            assertEquals(objects, cloud.data); assertTrue(a.prepare().isEmpty()); assertTrue(b.prepare().isEmpty())
            assertFalse(objects.values.any { "one.jpg" in it || "private/" in it })
            for (replica in listOf(phone, tablet)) {
                assertEquals(listOf(second), replica.entryDao().getAll())
                assertEquals(240, replica.entryDao().getAll().sumOf { it.netDuration })
                val ledger = EntrySyncLedger(replica); assertTrue(ledger.reviews().isEmpty())
                assertTrue(ledger.observeHistory().first().any { "#11" in it.summary && "#22" in it.summary && it.alternatives.isEmpty() })
                for (row in listOf(shift, second)) {
                    val root = EntryRevision(row.id, emptyList(), row.syncValue())
                    assertEquals(row, entryJson.decodeFromString<EntryValue>(replica.entrySyncDao().version(root.version())!!.value!!).toRow(row.id))
                }
            }
            assertEquals(listOf(photoA.copy(entryId = 22)), phone.attachmentDao().getForEntry(22))
            assertEquals(listOf(photoB), tablet.attachmentDao().getForEntry(22))
            assertTrue(runCatching { phone.attachmentDao().upsert(stale.copy(entryId = 11)) }.isFailure)
            assertTrue(phone.attachmentDao().getForEntry(11).isEmpty())
            // A new installation receiving roots and decision in ONE pull still has both originals in its history.
            db().withReplica { fresh ->
                val c = EntrySyncLedger(fresh); c.integrate(objects.toList().reversed().toMap()); assertEquals(listOf(second), fresh.entryDao().getAll())
                assertTrue(c.observeHistory().first().any { "#11" in it.summary && "#22" in it.summary }); assertTrue(c.reviews().isEmpty())
            }
        } finally { phone.close(); tablet.close(); context.deleteDatabase(file) }
    }

    @Test fun partialCalendarOverlapNeverRecalculatesHoursOrDropsAnAdjacentShift() = runBlocking {
        db().withReplica { left -> db().withReplica { right ->
            val a = EntrySyncLedger(left); val b = EntrySyncLedger(right); val cloud = Cloud()
            val night = shift.copy(date = "2026-01-31", start = "22:00", end = "02:00", netDuration = 187)
            val partial = shift.copy(id = 22, date = "2026-02-01", start = "01:59", end = "03:00", netDuration = 38)
            val adjacent = shift.copy(id = 33, date = "2026-02-01", start = "03:00", end = "04:00", netDuration = 51)
            val otherDay = partial.copy(id = 44, date = "2026-02-02")
            val timeless = shift.copy(id = 55, date = partial.date, type = "sick", start = null, end = null, netDuration = 67)
            left.entryDao().insertAll(listOf(night, adjacent, otherDay, timeless)); right.entryDao().upsert(partial)
            exchangeEntries(a, cloud); exchangeEntries(b, cloud); exchangeEntries(a, cloud)
            val review = b.pair(); assertEquals(2, review.alternatives.size); review.pick(night.id)
            b.resolve(review.entryId, review.pick(partial.id)); exchangeEntries(b, cloud); exchangeEntries(a, cloud)
            for (replica in listOf(left, right)) assertEquals(setOf(partial, adjacent, otherDay, timeless), replica.entryDao().getAll().toSet())
        } }
    }

    @Test fun bridgeBetweenTwoLegitimateShiftsIsResolvedOnlyPairwise() = runBlocking {
        db().withReplica { left -> db().withReplica { right ->
            val a = EntrySyncLedger(left); val b = EntrySyncLedger(right); val cloud = Cloud()
            val early = shift.copy(end = "10:00", netDuration = 120)
            val late = shift.copy(id = 12, start = "10:00", netDuration = 120)
            val bridge = shift.copy(id = 33, start = "09:00", end = "11:00", netDuration = 120)
            left.entryDao().insertAll(listOf(early, late)); right.entryDao().upsert(bridge)
            exchangeEntries(a, cloud); exchangeEntries(b, cloud); exchangeEntries(a, cloud)
            assertEquals(setOf(early, late), left.entryDao().getAll().toSet())
            val review = a.pair(); a.resolve(review.entryId, review.pick(bridge.id))
            exchangeEntries(a, cloud); exchangeEntries(b, cloud)
            val remaining = b.pair(); assertTrue(remaining.alternatives.values.any { it.startsWith("#12 · ") })
            b.resolve(remaining.entryId, remaining.pick(bridge.id)); exchangeEntries(b, cloud); exchangeEntries(a, cloud)
            assertEquals(listOf(bridge), left.entryDao().getAll()); assertEquals(listOf(bridge), right.entryDao().getAll())
        } }
    }

    @Test fun lateDeviceFollowsTwoExplicitAttachmentLinksButNeverInfersOneFromTimeAlone() = runBlocking {
        db().withReplica { left -> db().withReplica { right -> db().withReplica { late ->
            val a = EntrySyncLedger(left); val b = EntrySyncLedger(right); val c = EntrySyncLedger(late); val cloud = Cloud()
            val early = shift.copy(end = "10:00", netDuration = 120)
            val lateShift = shift.copy(id = 12, start = "10:00", netDuration = 120)
            val bridge = shift.copy(id = 33, start = "09:00", end = "11:00", netDuration = 120)
            val localFile = AttachmentRow("only-here", early.id, storagePath = "private/local.jpg")
            late.entryDao().upsert(early); late.attachmentDao().upsert(localFile)
            left.entryDao().insertAll(listOf(early, lateShift)); right.entryDao().upsert(bridge)
            exchangeEntries(a, cloud); exchangeEntries(b, cloud); exchangeEntries(a, cloud)
            var pair = a.pair(); a.resolve(pair.entryId, pair.pick(bridge.id)); pair = a.pair()
            a.resolve(pair.entryId, pair.pick(lateShift.id)); exchangeEntries(a, cloud)
            exchangeEntries(c, cloud); exchangeEntries(b, cloud)
            assertEquals(listOf(lateShift), late.entryDao().getAll()); assertTrue(c.reviews().isEmpty())
            assertEquals(listOf(localFile.copy(entryId = lateShift.id)), late.attachmentDao().getForEntry(lateShift.id))
            assertFalse(cloud.data.values.any { "only-here" in it || "private/local" in it })
        } } }
    }

    @Test fun changedFrontierRejectsAnOldDialogAndAnUnseenEditSurvivesAChoice() = runBlocking {
        db().withReplica { left -> db().withReplica { right ->
            val a = EntrySyncLedger(left); val b = EntrySyncLedger(right); val second = shift.copy(id = 22, project = "Tablet")
            left.entryDao().upsert(shift); right.entryDao().upsert(second)
            val first = a.prepare(); val other = b.prepare(); a.integrate(other)
            val old = a.pair(); left.entryDao().upsert(shift.copy(project = "Phone edit"))
            assertTrue(runCatching { a.resolve(old.entryId, old.pick(11)) }.isFailure)
            val updated = a.pair(); assertNotEquals(old.alternatives.keys, updated.alternatives.keys)
            right.entryDao().upsert(second.copy(project = "Late offline edit")); val late = b.prepare()
            a.resolve(updated.entryId, updated.pick(11)); val decided = a.prepare()
            b.integrate(first + decided); a.integrate(late)
            for (replica in listOf(left, right)) {
                assertEquals(240, replica.entryDao().getAll().sumOf { it.netDuration })
                assertTrue(EntrySyncLedger(replica).reviews().any { item -> item.alternatives.values.any { "Late offline edit" in it } })
            }
        } }
    }

    @Test fun identicalOfflineChoicesCollapseAndAnIndependentNewIdReopensReview() = runBlocking {
        db().withReplica { left -> db().withReplica { right -> db().withReplica { late ->
            val a = EntrySyncLedger(left); val b = EntrySyncLedger(right); val c = EntrySyncLedger(late); val cloud = Cloud()
            left.entryDao().upsert(shift); right.entryDao().upsert(shift.copy(id = 22)); late.entryDao().upsert(shift.copy(id = 33))
            exchangeEntries(a, cloud); exchangeEntries(b, cloud); exchangeEntries(a, cloud)
            for (ledger in listOf(a, b)) { val open = ledger.pair(); ledger.resolve(open.entryId, open.pick(22)) }
            assertEquals(a.prepare(), b.prepare()); exchangeEntries(a, cloud); exchangeEntries(b, cloud)
            assertEquals(1, cloud.data.values.count { entryJson.decodeFromString<EntryBatch>(it).overlap != null })
            exchangeEntries(c, cloud); exchangeEntries(a, cloud); exchangeEntries(b, cloud)
            for (replica in listOf(left, right, late)) {
                assertEquals(240, replica.entryDao().getAll().sumOf { it.netDuration })
                val open = EntrySyncLedger(replica).pair(); open.pick(22); open.pick(33)
                assertTrue(open.alternatives.values.none { it.startsWith("#11 · ") })
            }
        } } }
    }

    @Test fun oppositeOfflineDecisionsDoNotEraseBothOriginals() = runBlocking {
        db().withReplica { left -> db().withReplica { right ->
            val a = EntrySyncLedger(left); val b = EntrySyncLedger(right); val cloud = Cloud(); val second = shift.copy(id = 22)
            left.entryDao().upsert(shift); right.entryDao().upsert(second)
            exchangeEntries(a, cloud); exchangeEntries(b, cloud); exchangeEntries(a, cloud)
            val first = a.pair(); val other = b.pair()
            a.resolve(first.entryId, first.pick(11)); b.resolve(other.entryId, other.pick(22))
            repeat(2) { exchangeEntries(a, cloud); exchangeEntries(b, cloud) }
            for (replica in listOf(left, right)) {
                assertEquals(240, replica.entryDao().getAll().sumOf { it.netDuration })
                val reviews = EntrySyncLedger(replica).reviews(); assertTrue(reviews.isNotEmpty())
                for (id in listOf(11L, 22L)) assertEquals(setOf(false, true), replica.entrySyncDao().heads(id).map { it.value == null }.toSet())
            }
            // Both previous rejections are disclosed and a single new, explicit choice settles the pair.
            val reopened = a.pair(); assertTrue(reopened.alternatives.values.all { '\n' in it })
            a.resolve(reopened.entryId, reopened.pick(22))
            exchangeEntries(a, cloud); exchangeEntries(b, cloud)
            for (replica in listOf(left, right)) { assertEquals(listOf(second), replica.entryDao().getAll()); assertTrue(EntrySyncLedger(replica).reviews().isEmpty()) }
        } }
    }
}
