package com.estundnzettl.app.data.sync

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.estundnzettl.app.data.db.AppDatabase
import com.estundnzettl.app.data.db.EntryRow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.IOException

/** Same entry exchange as the worker, two independent Room replicas, no accounts or network. */
@RunWith(AndroidJUnit4::class)
class EntrySyncExchangeTest {
    private fun db() = Room.inMemoryDatabaseBuilder(InstrumentationRegistry.getInstrumentation().targetContext, AppDatabase::class.java).build()
    private class Cloud : EntrySyncTransport {
        val data = linkedMapOf<String,String>()
        var failAfterWrite = false
        var reads = 0
        override suspend fun listIds() = data.keys.toSet()
        override suspend fun read(id:String): String { reads++; return data.getValue(id) }
        override suspend fun publish(id:String, payload:String) {
            check(data.getOrPut(id) { payload } == payload)
            if (failAfterWrite) throw IOException("Simulated lost upload response")
        }
    }

    @Test fun independentEditsToOneShiftMergeWithoutPrompting() = runBlocking {
        val phone = db(); val tablet = db()
        try {
            val a = EntrySyncLedger(phone); val b = EntrySyncLedger(tablet); val cloud = Cloud()
            val base = EntryRow(id=7, date="2026-12-07", start="08:00", end="16:00", project="Old", netDuration=480)
            phone.entryDao().upsert(base); exchangeEntries(a, cloud); exchangeEntries(b, cloud)
            phone.entryDao().upsert(base.copy(project=null)); tablet.entryDao().upsert(base.copy(end="17:00", netDuration=540))
            exchangeEntries(a, cloud); exchangeEntries(b, cloud); exchangeEntries(a, cloud)
            val expected = base.copy(project=null, end="17:00", netDuration=540)
            assertEquals(expected, phone.entryDao().getById(7)); assertEquals(expected, tablet.entryDao().getById(7))
            assertFalse(a.observeHistory().first().any { it.alternatives.isNotEmpty() })
            assertFalse(b.observeHistory().first().any { it.alternatives.isNotEmpty() })
        } finally { phone.close(); tablet.close() }
    }

    @Test fun interruptedUploadConflictAndIdlePull() = runBlocking {
        val phone = db(); val tablet = db()
        try {
            val a = EntrySyncLedger(phone); val b = EntrySyncLedger(tablet); val cloud = Cloud()
            val base = EntryRow(id=73, date="2026-12-07", start="08:00", end="16:00", netDuration=480)
            exchangeEntries(a, cloud) // activate the v2 fence; this test interrupts the data upload itself
            phone.entryDao().upsert(base)
            cloud.failAfterWrite = true
            assertTrue(runCatching { exchangeEntries(a, cloud) }.exceptionOrNull() is IOException)
            assertEquals(2, cloud.data.size)
            cloud.failAfterWrite = false
            exchangeEntries(a, cloud); exchangeEntries(b, cloud)
            assertEquals(2, cloud.data.size); assertEquals(base, tablet.entryDao().getAll().single())
            // Offline on both devices, one user edits the entry while the other deletes it.
            val edit = base.copy(end="16:30", netDuration=510)
            phone.entryDao().upsert(edit); tablet.entryDao().deleteById(base.id)
            exchangeEntries(b, cloud); exchangeEntries(a, cloud); exchangeEntries(b, cloud)
            val conflict = a.observeHistory().first().first { it.alternatives.isNotEmpty() }
            assertEquals(2, conflict.alternatives.size)
            a.resolve(base.id, conflict.alternatives.entries.single { "16:30" in it.value }.key)
            exchangeEntries(a, cloud); exchangeEntries(b, cloud)
            assertEquals(edit, tablet.entryDao().getById(base.id)); assertEquals(edit, phone.entryDao().getById(base.id))
            b.markRead(); val count = cloud.data.size; val reads = cloud.reads
            exchangeEntries(a, cloud); exchangeEntries(b, cloud)
            assertEquals(count, cloud.data.size); assertEquals(reads, cloud.reads)
            assertFalse(b.observeHistory().first().any { it.unread || it.alternatives.isNotEmpty() })
            // A truncated/wiped cloud listing must NOT wipe local data or upload a replacement journal.
            cloud.data.clear()
            assertTrue(runCatching { exchangeEntries(a, cloud) }.isFailure)
            assertEquals(edit, phone.entryDao().getById(base.id)); assertTrue(cloud.data.isEmpty())
        } finally { phone.close(); tablet.close() }
    }
}
