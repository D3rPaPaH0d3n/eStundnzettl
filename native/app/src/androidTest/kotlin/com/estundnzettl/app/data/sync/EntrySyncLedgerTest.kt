package com.estundnzettl.app.data.sync

import androidx.room.Room
import androidx.room.testing.MigrationTestHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.estundnzettl.app.data.db.AppDatabase
import com.estundnzettl.app.data.db.AttachmentRow
import com.estundnzettl.app.data.db.EntryRow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import org.junit.After
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class EntrySyncLedgerTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    @get:Rule val migrations = MigrationTestHelper(InstrumentationRegistry.getInstrumentation(), AppDatabase::class.java,
        emptyList(), FrameworkSQLiteOpenHelperFactory())
    private val databases = mutableListOf<AppDatabase>()
    private fun replica() = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build().also(databases::add)
    private val original = EntryRow(1234567890123456L, date = "2026-12-03", start = "07:00", end = "17:00",
        project = "First site", netDuration = 570, pause = 30, pauseIntervals = "[{\"start\":\"12:00\",\"end\":\"12:30\"}]", overnight = true)
    private val id = original.id
    private suspend fun EntrySyncLedger.conflict() = observeHistory().first().single { it.alternatives.isNotEmpty() }
    private suspend fun EntrySyncLedger.choice(site: String) = conflict().alternatives.entries.single { site in it.value }.key
    private suspend fun reject(block: suspend () -> Unit) {
        val error = runCatching { block() }.exceptionOrNull()
        assertNotNull("expected operation to fail closed", error)
    }

    @After fun close() { databases.forEach { it.close() } }

    @Test fun v3MigrationAddsEmptyJournalWithoutReseedingOrChangingEntries() {
        val file = "entry-sync-v3-test.db"
        migrations.createDatabase(file, 3).use {
            it.execSQL("INSERT INTO entries (id, type, date, pause, netDuration) VALUES (9, 'work', '2026-03-01', 0, 60)")
        }
        migrations.runMigrationsAndValidate(file, 4, true).use { db ->
            db.query("SELECT netDuration FROM entries WHERE id=9").use { assertTrue(it.moveToFirst()); assertEquals(60, it.getInt(0)) }
            for (table in listOf("entry_sync_batches", "entry_sync_versions", "entry_sync_history")) {
                db.query("SELECT COUNT(*) FROM $table").use { assertTrue(it.moveToFirst()); assertEquals(0, it.getInt(0)) }
            }
        }
    }

    @Test fun v4PreviewUpgradeKeepsImmutableOutboxAndReviewsAlreadyBookedDuplicatesWithoutNetwork() = runBlocking {
        val file = "entry-sync-v4-${java.util.UUID.randomUUID()}.db"
        val other = original.copy(id = id + 1, project = "Second original")
        val seeds = listOf(original, other).map { row ->
            val r = EntryRevision(row.id, emptyList(), row.syncValue())
            val key = java.util.UUID.randomUUID().toString()
            val body = entryJson.encodeToString(EntryBatch(1, key, listOf(r)))
            Triple(row, r, SyncBatchRow(key, digest(body), body))
        }
        try {
            migrations.createDatabase(file, 4).use { sql ->
                for ((i, seed) in seeds.withIndex()) {
                    val (row, r, batch) = seed
                    sql.execSQL("INSERT INTO entries VALUES (?,?,?,?,?,?,?,?,?,?,?)", arrayOf<Any?>(row.id, row.type, row.date,
                        row.start, row.end, row.pause, row.project, row.code, row.netDuration, 1, row.pauseIntervals))
                    sql.execSQL("INSERT INTO entry_sync_versions VALUES (?,?,?,?,?,?)", arrayOf<Any?>(r.version(), row.id,
                        entryJson.encodeToString(row.syncValue()), null, 1, 1))
                    sql.execSQL("INSERT INTO entry_sync_batches VALUES (?,?,?)", arrayOf<Any?>(batch.id, batch.digest,
                        if (i == 0) null else batch.pendingPayload))
                    sql.execSQL("INSERT INTO attachments VALUES (?,?,?,?,?,?,?,?)",
                        arrayOf<Any?>("local-$i", row.id, "", "$i.jpg", "image/jpeg", "private/$i.jpg", 1, ""))
                }
            }
            migrations.runMigrationsAndValidate(file, 5, true).use { sql ->
                sql.query("SELECT sum(netDuration) FROM entries").use { assertTrue(it.moveToFirst()); assertEquals(1140, it.getInt(0)) }
                sql.query("SELECT count(*) FROM entry_sync_holds").use { assertTrue(it.moveToFirst()); assertEquals(0, it.getInt(0)) }
            }
            val db = Room.databaseBuilder(context, AppDatabase::class.java, file).build()
            try {
                val ledger = EntrySyncLedger(db); ledger.reviewExistingReplica()
                assertEquals(listOf(original), db.entryDao().getAll()); assertEquals(2, ledger.conflict().alternatives.size)
                assertEquals(setOf(original, other), db.entrySyncDao().storedEntries().toSet())
                assertEquals("local-0", db.attachmentDao().getForEntry(original.id).single().id)
                assertEquals("local-1", db.attachmentDao().getForEntry(other.id).single().id)
                val known = seeds[0].third; val pending = seeds[1].third
                assertEquals(setOf(known.id), ledger.knownBatchIds())
                assertEquals(mapOf(pending.id to pending.pendingPayload), ledger.prepare()) // byte-for-byte unchanged v1 outbox
                val objects = linkedMapOf(known.id to checkNotNull(known.pendingPayload)); val writes = mutableListOf<String>()
                exchangeEntries(ledger, object : EntrySyncTransport {
                    override suspend fun listIds() = objects.keys.toSet()
                    override suspend fun read(id: String) = objects.getValue(id)
                    override suspend fun publish(id: String, payload: String) { writes += id; check(objects.getOrPut(id) { payload } == payload) }
                })
                assertEquals(listOf(OVERLAP_FENCE_ID, pending.id), writes)
                assertEquals(2, ledger.conflict().alternatives.size); assertTrue(ledger.prepare().isEmpty())
                ledger.resolve(ledger.conflict().entryId, ledger.choice("Second original"))
                assertEquals(listOf(other), db.entryDao().getAll())
                assertEquals(setOf("local-0", "local-1"), db.attachmentDao().getForEntry(other.id).map { it.id }.toSet())
            } finally { db.close() }
        } finally { context.deleteDatabase(file) }
    }

    @Test fun identicalSeedsCausallyCollapseAndDeletionSurvivesReplay() = runBlocking {
        val a = replica(); val b = replica()
        val left = EntrySyncLedger(a); val right = EntrySyncLedger(b)
        a.entryDao().upsert(original); b.entryDao().upsert(original)
        val seed = left.prepare(); val duplicateSeed = right.prepare()
        assertEquals(seed, EntrySyncLedger(a).prepare()) // retry returns the original UUID and exact bytes
        left.integrate(duplicateSeed); right.integrate(seed)
        assertTrue(left.observeHistory().first().isEmpty())
        left.acknowledge(seed.keys); right.acknowledge(duplicateSeed.keys)
        a.entryDao().upsert(original.copy(project = "Edited"))
        val edited = left.prepare(); right.integrate(edited); left.acknowledge(edited.keys)
        assertEquals(original.copy(project = "Edited"), b.entryDao().getById(id))
        assertTrue(right.observeHistory().first().single().unread)
        right.markRead(); assertFalse(right.observeHistory().first().single().unread)
        b.entryDao().deleteWithAttachments(id)
        val deleted = right.prepare(); left.integrate(deleted)
        left.integrate(duplicateSeed + seed + edited + deleted)
        assertNull(a.entryDao().getById(id))
        assertTrue(left.observeHistory().first().all { it.alternatives.isEmpty() })
        val fresh = replica(); val third = EntrySyncLedger(fresh)
        third.integrate(deleted + edited + seed) // descendant before ancestor in the same read
        assertNull(fresh.entryDao().getById(id))
        assertTrue(third.prepare().isEmpty())
    }

    @Test fun collidingIndependentRootsKeepLocalRowsAndExplicitResolutionConverges() = runBlocking {
        val a = replica(); val b = replica()
        val left = EntrySyncLedger(a); val right = EntrySyncLedger(b)
        a.entryDao().upsert(original); b.entryDao().upsert(original.copy(project = "Other site"))
        val one = left.prepare(); val two = right.prepare()
        left.integrate(two); right.integrate(one)
        assertEquals("First site", a.entryDao().getById(id)?.project)
        assertEquals("Other site", b.entryDao().getById(id)?.project)
        assertEquals(2, left.conflict().alternatives.size)
        // Both replicas see the same causal frontier even though their materialized rows differ.
        assertEquals(left.conflict().alternatives.keys, right.conflict().alternatives.keys)
        left.resolve(id, left.choice("Other site"))
        val merged = left.prepare(); right.integrate(merged)
        assertEquals(b.entryDao().getById(id), a.entryDao().getById(id))
        assertEquals("Other site", a.entryDao().getById(id)?.project)
        assertTrue(right.observeHistory().first().all { it.alternatives.isEmpty() })
        val count = right.observeHistory().first().size
        right.integrate(merged); assertEquals(count, right.observeHistory().first().size)
    }

    @Test fun changesWhileDownloadingAndWhileChoosingNeverConsumeUnseenBranches() = runBlocking {
        val a = replica(); val b = replica()
        val left = EntrySyncLedger(a); val right = EntrySyncLedger(b)
        a.entryDao().upsert(original)
        val seed = left.prepare(); right.integrate(seed); left.acknowledge(seed.keys)
        a.entryDao().upsert(original.copy(project = "Office")); val office = left.prepare()
        // B has not called prepare yet. Incoming sync itself must discover this change.
        b.entryDao().upsert(original.copy(project = "Warehouse")); right.integrate(office)
        val choiceBeforeDialog = right.choice("Office")
        b.entryDao().upsert(original.copy(project = "New warehouse"))
        reject { right.resolve(id, choiceBeforeDialog) }
        assertEquals("New warehouse", b.entryDao().getById(id)?.project)
        assertEquals(2, right.conflict().alternatives.size)
        val selection = right.choice("Office")
        // A's offline child of Office is not part of B's decision.
        a.entryDao().upsert(original.copy(project = "New office")); val later = left.prepare()
        right.resolve(id, selection)
        left.integrate(right.prepare()); right.integrate(later)
        assertEquals(2, right.conflict().alternatives.size)
        assertEquals(left.conflict().alternatives.keys, right.conflict().alternatives.keys)
        assertNotNull(right.choice("New office"))
    }

    @Test fun remoteDeleteWithLocalAttachmentBecomesARecoverableDistributedConflict() = runBlocking {
        val a = replica(); val b = replica()
        val left = EntrySyncLedger(a); val right = EntrySyncLedger(b)
        a.entryDao().upsert(original); val seed = left.prepare(); right.integrate(seed)
        val photo = AttachmentRow("local", id, fileName = "photo.jpg", storagePath = "private/local.jpg")
        b.attachmentDao().upsert(photo)
        a.entryDao().deleteWithAttachments(id); val deletion = left.prepare(); right.integrate(deletion)
        assertEquals(original, b.entryDao().getById(id)); assertEquals(listOf(photo), b.attachmentDao().getForEntry(id))
        val keeping = right.choice("First site")
        val deleting = right.conflict().alternatives.keys.single { it != keeping }
        reject { right.resolve(id, deleting) }
        assertEquals(original, b.entryDao().getById(id)); assertEquals(photo, b.attachmentDao().getForEntry(id).single())
        val protection = right.prepare(); assertFalse(protection.values.any { "photo.jpg" in it || "private/local" in it })
        left.integrate(protection); assertEquals(2, left.conflict().alternatives.size)
        right.resolve(id, keeping); left.integrate(right.prepare())
        assertEquals(original, a.entryDao().getById(id)); assertEquals(original, b.entryDao().getById(id))
        assertEquals(photo, b.attachmentDao().getForEntry(id).single())
    }

    @Test fun incompleteOrMutatedHistoryDoesNotPartiallyCommit() = runBlocking {
        val a = replica(); val b = replica()
        val left = EntrySyncLedger(a); val right = EntrySyncLedger(b)
        a.entryDao().upsert(original); val seed = left.prepare(); left.acknowledge(seed.keys)
        a.entryDao().upsert(original.copy(project = "Later")); val child = left.prepare()
        reject { right.integrate(child) } // missing root
        assertTrue(right.knownBatchIds().isEmpty()); assertNull(b.entryDao().getById(id))
        val rootId = seed.keys.single()
        reject { right.integrate(child + mapOf(rootId to seed.getValue(rootId).replace("\"schema\":2", "\"schema\":3"))) }
        assertTrue(right.knownBatchIds().isEmpty()); assertNull(b.entryDao().getById(id))
        right.integrate(seed); val priorHistory = right.observeHistory().first()
        reject { right.integrate(child + mapOf(rootId to (seed.getValue(rootId) + " "))) }
        assertEquals(priorHistory, right.observeHistory().first()); assertEquals(original, b.entryDao().getById(id))
        right.integrate(child); assertEquals("Later", b.entryDao().getById(id)?.project)
        assertEquals(seed.keys + child.keys, right.knownBatchIds())
    }

    @Test fun crashAfterUploadBeforeAckReusesDurablePayload() = runBlocking {
        val file = "entry-sync-${java.util.UUID.randomUUID()}.db"
        fun open() = Room.databaseBuilder(context, AppDatabase::class.java, file).build()
        try {
            val pending = open().let { db -> try {
                db.entryDao().upsert(original); EntrySyncLedger(db).prepare()
            } finally { db.close() } }
            open().let { db -> try {
                val ledger = EntrySyncLedger(db)
                ledger.integrate(pending) // found our own upload again
                assertEquals(pending, ledger.prepare()); assertTrue(ledger.knownBatchIds().isEmpty())
                ledger.acknowledge(pending.keys); ledger.acknowledge(pending.keys)
            } finally { db.close() } }
            open().let { db -> try {
                val ledger = EntrySyncLedger(db)
                assertTrue(ledger.prepare().isEmpty()); assertEquals(pending.keys, ledger.knownBatchIds())
                assertEquals(original, db.entryDao().getById(id))
            } finally { db.close() } }
        } finally { context.deleteDatabase(file) }
    }
}
