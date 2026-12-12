package com.estundnzettl.app.data.sync

import androidx.room.Room
import androidx.room.testing.MigrationTestHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import org.junit.Rule
import kotlinx.serialization.encodeToString
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.estundnzettl.app.DemoSession
import com.estundnzettl.app.data.*
import com.estundnzettl.app.data.db.*
import com.estundnzettl.core.backup.BackupSections
import com.estundnzettl.core.calc.generateDemoEntries
import java.time.LocalDate
import java.util.UUID
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlin.random.Random
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DemoIsolationTest {
    @get:Rule val migrations = MigrationTestHelper(InstrumentationRegistry.getInstrumentation(), AppDatabase::class.java,
        emptyList(), FrameworkSQLiteOpenHelperFactory())
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
    private val ledger = EntrySyncLedger(db)
    private val repo = BackupRepository(db, SettingsRepository(db.settingsDao()))
    private val today = LocalDate.of(2042, 4, 15)
    private val sample: EntryRow = generateDemoEntries(today, Random(12)).map { it.toRow() }
        .first { it.pause >= 30 && it.netDuration > 400 }
    private val first: EntryRow = EntryRow(8000000000101L, date = sample.date, start = "08:10", end = "10:15", project = "Test Alpha", netDuration = 125)
    private val second: EntryRow = first.copy(id = first.id + 1, start = "10:15", end = "12:25", project = "Test Beta", netDuration = 130)
    private val document = AttachmentRow("doc", sample.id, fileName = "test.pdf", storagePath = "attachments/test.pdf")
    private fun batch(row: EntryRow): SyncBatchRow = EntryBatch(2, UUID.randomUUID().toString(),
        listOf(EntryRevision(row.id, emptyList(), row.syncValue()))).stored()
    private class Cloud : EntrySyncTransport {
        val files = linkedMapOf<String, String>()
        var writes = 0
        override suspend fun listIds() = files.keys.toSet()
        override suspend fun read(id: String) = files.getValue(id)
        override suspend fun publish(id: String, payload: String) { writes++; check(files.getOrPut(id) { payload } == payload) }
        fun values() = files.values.flatMap { entryJson.decodeFromString<EntryBatch>(it).revisions }
    }
    @After fun close() { db.close() }

    @Test fun aGuestCanEditAndLeaveWithoutTouchingARealBackupOrJournal() = runBlocking {
        db.entryDao().upsert(first)
        val guest = DemoSession(today)
        val before = guest.entries.size
        guest.add(today.plusDays(5)); guest.update { it.copy(project = "Guest only") }
        assertNull(guest.save()); assertEquals(before + 1, guest.entries.size)
        assertFalse(DemoSession(today).entries.any { it.project == "Guest only" })
        assertEquals(listOf(first.toDomain()), repo.collectSections().entries)
        val cloud = Cloud(); exchangeEntries(ledger, cloud)
        assertEquals(listOf(first.id), cloud.values().map { it.entryId })
    }

    @Test fun realOnlyRestoreThenPartialRestoreNeverCreatesExamples() = runBlocking {
        val payload = repo.createBackupPayload(sections = BackupSections(entries = listOf(first.toDomain())))
        val backup = repo.analyze(repo.toFileContent(payload))
        assertEquals(0, backup.demoCount); assertNotNull(repo.apply(backup))
        db.replaceFullSnapshot(ImportSnapshot(theme = "dark"))
        assertEquals(listOf(first), db.entryDao().getAll()); assertTrue(db.demoReviewDao().all().isEmpty())
        assertEquals(listOf(first.toDomain()), repo.collectSections().entries)
    }

    @Test fun mixedRestoreKeepsOriginalAndDocumentAndBacksUpRealHoursWithoutAnyReview() = runBlocking {
        val payload = repo.createBackupPayload(sections = BackupSections(entries = listOf(first, sample).map { it.toDomain() },
            attachments = listOf(document.toDomain())))
        val analysis = repo.analyze(repo.toFileContent(payload))
        assertEquals(1, analysis.demoCount); assertNotNull(repo.apply(analysis, "ENTRIES_ONLY"))
        val item = db.demoReviewDao().observe().first().single()
        assertEquals(sample, item.entry); assertTrue(item.hasFiles)
        assertEquals(listOf(first), db.entryDao().getAll())
        assertEquals(listOf(first.toDomain()), repo.collectSections().entries)
        val cloud = Cloud(); repeat(2) { exchangeEntries(ledger, cloud) }
        assertEquals(listOf(first.id), cloud.values().map { it.entryId })
        assertEquals(DemoReview.SEPARATE, item.review.state)
        val clean = repo.collectSections(); assertEquals(listOf(first.toDomain()), clean.entries); assertTrue(clean.attachments.isEmpty())
        assertEquals(listOf(document), db.attachmentDao().getForEntry(sample.id))
        assertEquals(setOf(first, sample), db.entrySyncDao().storedEntries().toSet())
        assertTrue(runCatching { ledger.reviewDemo(listOf(item.review), real = true) }.isFailure)
        assertTrue(db.entrySyncDao().holds().isEmpty())
    }

    @Test fun oldRemoteExampleNeverDisplacesTwoRealShiftsOrCausesADelete() = runBlocking {
        db.entryDao().insertAll(listOf(first, second))
        val cloud = Cloud(); val legacy = batch(sample); cloud.files[legacy.id] = legacy.pendingPayload!!
        repeat(3) { exchangeEntries(ledger, cloud) }
        assertEquals(setOf(first, second), db.entryDao().getAll().toSet())
        assertEquals(255, db.entryDao().getAll().sumOf { it.netDuration })
        assertEquals(sample, db.demoReviewDao().observe().first().single().entry)
        assertTrue(ledger.observeHistory().first().isEmpty())
        assertEquals(setOf(first, second), repo.collectSections().entries.map { it.toRow() }.toSet())
        assertTrue(db.entrySyncDao().holds().isEmpty()); assertEquals(3, cloud.values().size)
        assertTrue(cloud.values().all { it.value != null }); assertEquals(legacy.pendingPayload, cloud.files[legacy.id])
    }

    @Test fun confirmFalsePositiveOnlyForTheReviewedValue() = runBlocking {
        db.entryDao().upsert(sample); ledger.inspectDemoRows()
        val choice = db.demoReviewDao().all().single(); assertFalse(db.entrySyncDao().hasVersions())
        ledger.reviewDemo(listOf(choice), real = true)
        assertEquals(listOf(sample), db.entryDao().getAll()); assertFalse(db.entrySyncDao().hasVersions())
        val cloud = Cloud(); exchangeEntries(ledger, cloud); assertEquals(1, cloud.values().size)
        db.entryDao().upsert(sample.copy(date = today.plusDays(7).toString()))
        exchangeEntries(ledger, cloud)
        assertEquals(DemoReview.SEPARATE, db.demoReviewDao().all().single().state)
        assertTrue(db.entryDao().getAll().isEmpty()); assertEquals(1, cloud.values().size)
    }

    @Test fun queuedJobBeforeTheFirstActivityAndAnOldMixedOutboxFailClosed() = runBlocking {
        db.entryDao().insertAll(listOf(first, sample))
        assertEquals(listOf(first.toDomain()), repo.collectSections().entries)
        val pending = EntryBatch(2, UUID.randomUUID().toString(), listOf(first, sample).map {
            EntryRevision(it.id, emptyList(), it.syncValue())
        }).stored()
        db.entrySyncDao().insertBatches(listOf(pending))
        val cloud = Cloud()
        assertTrue(runCatching { exchangeEntries(ledger, cloud) }.exceptionOrNull() is DemoSyncPaused)
        assertTrue(cloud.files.isEmpty()); assertTrue(pending in db.entrySyncDao().pending())
    }

    @Test fun collidingLocalAndRemoteOriginalsAreNotReplacedById() = runBlocking {
        db.entryDao().upsert(sample); ledger.inspectDemoRows()
        val cloud = Cloud(); val other = batch(first.copy(id = sample.id)); cloud.files[other.id] = other.pendingPayload!!
        assertTrue(runCatching { exchangeEntries(ledger, cloud) }.exceptionOrNull() is DemoSyncPaused)
        assertEquals(listOf(sample), db.entrySyncDao().storedEntries()); assertEquals(1, cloud.files.size)
        assertTrue(ledger.knownBatchIds().isEmpty()); assertTrue(db.entrySyncDao().pending().isEmpty())
    }

    @Test fun verifiedRemoteEchoOfLostAcknowledgementNeedsNoSecondUpload() = runBlocking {
        db.entryDao().upsert(sample)
        val root = EntryRevision(sample.id, emptyList(), sample.syncValue())
        db.entrySyncDao().insertVersions(listOf(root.asNode(root.version()).copy(visible = true)))
        val pending = batch(sample)
        db.entrySyncDao().insertBatches(listOf(pending))
        val cloud = Cloud()
        cloud.files[OVERLAP_FENCE_ID] = overlapFence
        cloud.files[pending.id] = pending.pendingPayload!!
        val before = cloud.files.toMap()
        repeat(2) { exchangeEntries(ledger, cloud) }
        assertEquals(before, cloud.files); assertEquals(0, cloud.writes)
        assertTrue(db.entrySyncDao().pending().isEmpty()); assertEquals(setOf(pending.id, OVERLAP_FENCE_ID), ledger.knownBatchIds())
        assertEquals(sample, db.demoReviewDao().observe().first().single().entry)
        assertTrue(db.entryDao().getAll().isEmpty())
    }

    @Test fun aRestoredAndCloudExampleWithIdenticalIdAndValueStaysSeparateOnRepeatedSync() = runBlocking {
        db.replaceFullSnapshot(ImportSnapshot(entries = listOf(sample.toDomain(), first.toDomain())))
        val cloud = Cloud(); val legacy = batch(sample); cloud.files[legacy.id] = legacy.pendingPayload!!
        repeat(2) { exchangeEntries(ledger, cloud) }
        assertEquals(listOf(first), db.entryDao().getAll()); assertEquals(2, cloud.values().size)
        assertEquals(1, cloud.values().count { it.entryId == sample.id }); assertTrue(cloud.values().all { it.value != null })
        db.replaceFullSnapshot(ImportSnapshot(theme = "light"))
        assertEquals(DemoReview.SEPARATE, db.demoReviewDao().all().single().state)
        assertEquals(listOf(first.toDomain()), repo.collectSections().entries)
    }

    @Test fun build41PendingSetIsAutomaticallySeparatedAndExplicitApprovalsSurviveOnlyUnchanged() = runBlocking {
        val examples = generateDemoEntries(today, Random(12)).map { it.toRow() }
        val accepted = examples.first { it.date != sample.date && it.type == "work" }
        assertTrue(examples.size > 50)
        val rows = examples + listOf(first, second)
        db.entryDao().insertAll(rows)
        db.attachmentDao().insertAll(listOf(document))
        for (row in examples) {
            val state = if (row.id == accepted.id) DemoReview.REAL else "pending" // Build 41
            db.demoReviewDao().put(DemoReview(row.id, row.reviewKey(), state))
        }
        val real = setOf(first, second, accepted)
        val automatic = repo.collectSections()
        assertEquals(real, automatic.entries.map { it.toRow() }.toSet())
        assertTrue(automatic.attachments.isEmpty())
        repeat(2) { ledger.inspectDemoRows() }
        assertEquals(examples.size - 1, db.demoReviewDao().all().count { it.state == DemoReview.SEPARATE })
        assertEquals(rows.toSet(), db.entrySyncDao().storedEntries().toSet())
        assertEquals(listOf(document), db.attachmentDao().getForEntry(sample.id))
        assertEquals(real, db.entryDao().observeAll().first().toSet())
        assertTrue(db.entrySyncDao().pending().isEmpty()); assertTrue(ledger.observeHistory().first().isEmpty())
        db.replaceFullSnapshot(ImportSnapshot(entries = rows.map { it.toDomain() }))
        assertEquals(real, db.entryDao().getAll().toSet())
        val edited = accepted.copy(date = today.plusYears(3).toString())
        db.replaceFullSnapshot(ImportSnapshot(entries = listOf(first, second, edited).map { it.toDomain() }))
        assertEquals(DemoReview.SEPARATE, db.demoReviewDao().all().single().state)
        assertEquals(setOf(first, second), db.entryDao().getAll().toSet())
        val cloud = Cloud(); repeat(2) { exchangeEntries(ledger, cloud) }
        assertEquals(setOf(first.id, second.id), cloud.values().map { it.entryId }.toSet())
        assertTrue(cloud.values().all { it.value != null })
    }

    @Test fun remoteExampleDoesNotCreateAnUnreadBadgeButItsHistoryIsRecoverable() = runBlocking {
        val old = batch(sample)
        ledger.integrate(mapOf(old.id to old.pendingPayload!!))
        assertTrue(ledger.observeHistory().first().isEmpty()); ledger.markRead()
        val item = db.demoReviewDao().observe().first().single()
        ledger.reviewDemo(listOf(item.review), real = true)
        assertEquals(sample, db.entryDao().getAll().single())
        assertTrue(ledger.observeHistory().first().single().unread)
        ledger.reviewDemo(db.demoReviewDao().all(), real = false)
        assertTrue(ledger.observeHistory().first().isEmpty())
        assertTrue(db.entrySyncDao().pending().isEmpty())
        assertEquals(listOf(sample), db.entrySyncDao().storedEntries())
    }

    @Test fun v5UpgradeReleasesBothRealShiftsOfflineAndKeepsEvidence() = runBlocking {
        val file = "demo-upgrade-${UUID.randomUUID()}.db"
        try {
            migrations.createDatabase(file, 5).use { sql ->
                for (row in listOf(first, second, sample)) {
                    sql.execSQL("INSERT INTO entries VALUES (?,?,?,?,?,?,?,?,?,?,?)", arrayOf<Any?>(row.id, row.type, row.date,
                        row.start, row.end, row.pause, row.project, row.code, row.netDuration, 0, row.pauseIntervals))
                    val root = EntryRevision(row.id, emptyList(), row.syncValue())
                    sql.execSQL("INSERT INTO entry_sync_versions VALUES (?,?,?,?,?,?)", arrayOf<Any?>(root.version(), row.id,
                        entryJson.encodeToString(row.syncValue()), null, 1, 1))
                }
                for ((i, row) in listOf(first, second).withIndex()) {
                    sql.execSQL("INSERT INTO entry_sync_history (id,entryId,timestamp,summary,unread,choices) VALUES (?,?,?,?,?,?)",
                        arrayOf<Any>(i + 1, sample.id, 100, "Old comparison", 1, "{}"))
                    sql.execSQL("INSERT INTO entry_sync_holds (heldId,bookedId,frontier,historyId) VALUES (?,?,?,?)",
                        arrayOf<Any>(row.id, sample.id, "old", i + 1))
                }
                sql.execSQL("INSERT INTO attachments VALUES (?,?,?,?,?,?,?,?)",
                    arrayOf<Any>(document.id, sample.id, "", document.fileName, "", document.storagePath, 0, ""))
            }
            migrations.runMigrationsAndValidate(file, 6, true).close()
            val upgraded = Room.databaseBuilder(context, AppDatabase::class.java, file).build()
            try {
                val local = EntrySyncLedger(upgraded)
                // A background backup can be first, before the upgraded Activity opens.
                val early = BackupRepository(upgraded, SettingsRepository(upgraded.settingsDao())).collectSections()
                assertEquals(setOf(first, second), early.entries.map { it.toRow() }.toSet())
                assertTrue(early.attachments.isEmpty())
                repeat(2) { local.inspectDemoRows() }
                assertEquals(setOf(first, second), upgraded.entryDao().getAll().toSet())
                assertEquals(3, upgraded.entrySyncDao().storedEntries().size)
                assertTrue(upgraded.entrySyncDao().holds().isEmpty()); assertTrue(upgraded.entrySyncDao().pending().isEmpty())
                assertTrue(local.observeHistory().first().isEmpty())
                upgraded.query("SELECT COUNT(*) FROM entry_sync_history WHERE choices IS NULL", emptyArray()).use {
                    assertTrue(it.moveToFirst()); assertEquals(2, it.getInt(0))
                }
                assertEquals(document.id, upgraded.attachmentDao().getForEntry(sample.id).single().id)
                assertEquals(sample, upgraded.demoReviewDao().observe().first().single().entry)
            } finally { upgraded.close() }
        } finally { context.deleteDatabase(file) }
    }
}
