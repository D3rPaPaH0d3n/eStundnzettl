package com.estundnzettl.app.data.sync

import android.content.Context
import android.content.ContextWrapper
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.estundnzettl.app.data.BackupRepository
import com.estundnzettl.app.data.SettingsRepository
import com.estundnzettl.app.data.db.AppDatabase
import com.estundnzettl.app.data.db.EntryRow
import com.estundnzettl.app.data.db.reviewKey
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class EntrySyncCoordinatorTest {
    @Test fun pausedBoundPreviewRepairsExistingProjectionOnOpenWithoutAccountLookupOrNetwork() = runBlocking {
        val host = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "paused-preview-${UUID.randomUUID()}"
        val ctx = object : ContextWrapper(host) {
            override fun getSharedPreferences(n: String, mode: Int) = host.getSharedPreferences(name, mode)
        }
        val config = ctx.getSharedPreferences("entry-sync-local-v1", Context.MODE_PRIVATE)
        check(config.edit().putString("target", "drive").putString("account", "synthetic-paused").commit())
        val db = Room.inMemoryDatabaseBuilder(ctx, AppDatabase::class.java).build()
        try {
            val row = EntryRow(11, date = "2026-03-01", start = "08:00", end = "12:00", netDuration = 240)
            for (original in listOf(row, row.copy(id = 22))) {
                db.entryDao().upsert(original)
                val root = EntryRevision(original.id, emptyList(), original.syncValue())
                db.entrySyncDao().insertVersions(listOf(root.asNode(root.version()).copy(visible = true)))
            }
            val sync = EntrySyncCoordinator(ctx, db, { _, _ -> error("must stay offline") },
                { _, _, _ -> error("must stay offline") }, object : EntrySyncSchedule {
                    override fun request(context: Context, afterEdit: Boolean) = error("paused")
                    override fun schedule(context: Context) = error("paused")
                    override fun cancel(context: Context) = error("paused")
                })
            repeat(2) { sync.scheduleAtOpen() }
            assertEquals("", sync.provider.value); assertEquals("idle", sync.status.value)
            assertEquals(listOf(row), db.entryDao().getAll()); assertTrue(db.entrySyncDao().pending().isEmpty())
            assertEquals(2, sync.history.first().single { it.alternatives.isNotEmpty() }.alternatives.size)
        } finally { db.close(); host.deleteSharedPreferences(name) }
    }

    @Test fun settingsOnlyRestorePausesButDoesNotRebookHiddenOriginalsOrLoseTheStartCopy() = runBlocking {
        val host = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "partial-${UUID.randomUUID()}"
        val dir = File(host.cacheDir, name).apply { mkdir() }
        val ctx = object : ContextWrapper(host) {
            override fun getNoBackupFilesDir() = dir
            override fun getSharedPreferences(n: String, mode: Int) = host.getSharedPreferences(name, mode)
        }
        val db = Room.inMemoryDatabaseBuilder(ctx, AppDatabase::class.java).build()
        try {
            val row = EntryRow(613, date = "2042-06-11", start = "10:05", end = "14:20", netDuration = 255)
            db.entryDao().insertAll(listOf(row, row.copy(id = 614)))
            val sync = EntrySyncCoordinator(ctx, db, { _, _ -> "synthetic" }, { _, _, _ -> error("no network") },
                object : EntrySyncSchedule {
                    override fun schedule(context: Context) = Unit
                    override fun request(context: Context, afterEdit: Boolean) = Unit
                    override fun cancel(context: Context) = Unit
                })
            sync.enable("drive")
            val ledger = EntrySyncLedger(db)
            val pending = ledger.prepare(); val copy = sync.safetyCopyText()
            val holds = db.entrySyncDao().holds(); assertEquals(1, holds.size); assertNotNull(copy)
            sync.restoreBackup(hasEntries = false) { SettingsRepository(db.settingsDao()).setString("theme", "light") }
            assertEquals("", sync.provider.value); assertEquals(holds, db.entrySyncDao().holds())
            assertEquals(listOf(row), db.entryDao().getAll()); assertEquals(pending, ledger.prepare())
            sync.enable("drive"); assertEquals(copy, sync.safetyCopyText()); assertEquals(2, sync.preSyncFingerprints()?.size)
        } finally { db.close(); host.deleteSharedPreferences(name); dir.deleteRecursively() }
    }

    @Test fun offByDefaultPausesOnReplacementAndNeverSendsToAnotherAccount() = runBlocking {
        val host = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "sync-test-${UUID.randomUUID()}"
        val dir = File(host.cacheDir, name).apply { mkdir() }
        val ctx = object : ContextWrapper(host) {
            override fun getNoBackupFilesDir() = dir
            override fun getSharedPreferences(n: String, mode: Int) = host.getSharedPreferences(name, mode)
        }
        val db = Room.inMemoryDatabaseBuilder(ctx, AppDatabase::class.java).build()
        var account = "A"; var scheduled = 0
        val cloud = linkedMapOf<String,String>()
        val sync = EntrySyncCoordinator(ctx, db, { _, _ -> account }, { _, _, bound ->
            if (account != bound) throw SecurityException()
            object : EntrySyncTransport {
                override suspend fun listIds() = cloud.keys.toSet()
                override suspend fun read(id:String) = cloud.getValue(id)
                override suspend fun publish(id:String, payload:String) { check(cloud.getOrPut(id) { payload } == payload) }
            }
        }, object : EntrySyncSchedule {
            override fun request(context:Context, afterEdit:Boolean) { scheduled++ }
            override fun schedule(context:Context) { scheduled++ }
            override fun cancel(context:Context) { }
        })
        try {
            sync.scheduleAtOpen(); assertEquals(0, scheduled); assertTrue(sync.runOnce()); assertTrue(cloud.isEmpty())
            val row = EntryRow(id=7, date="2026-12-01", start="08:00", end="16:00", netDuration=480)
            db.entryDao().upsert(row)
            sync.enable("drive"); assertEquals("drive", sync.provider.value); assertTrue(scheduled > 0)
            assertEquals(0L, sync.lastSuccess.value)
            val backups = BackupRepository(db, SettingsRepository(db.settingsDao()))
            val snapshot = backups.analyze(checkNotNull(sync.safetyCopyText()))
            assertEquals(480, snapshot.entries.single().netDuration)
            assertEquals(mapOf(row.id to row.reviewKey()), sync.preSyncFingerprints())
            val saved = File(dir, "entries-before-sync.json")
            val originalCopy = saved.readText()
            saved.writeText(originalCopy.replace("480", "481"))
            assertNull(sync.preSyncFingerprints())
            saved.writeText(originalCopy)
            assertTrue(cloud.isEmpty()); assertTrue(sync.runOnce()); val original = cloud.toMap()
            val completed = sync.lastSuccess.value
            assertTrue(completed > 0)
            assertEquals(completed, EntrySyncCoordinator(ctx, db).lastSuccess.value)
            db.entryDao().upsert(row.copy(project="private edit")); account = "B"
            sync.runOnce(); assertEquals("auth", sync.status.value); assertEquals(original, cloud)
            assertEquals(completed, sync.lastSuccess.value)
            sync.disable(); sync.enable("nextcloud"); assertEquals("", sync.provider.value)
            assertEquals(original, cloud)
            // Bulk local replacement must not publish the missing row as a deletion after resuming.
            sync.replaceLocalData { db.entryDao().deleteAll() }
            assertEquals(0L, sync.lastSuccess.value)
            assertNotNull(sync.safetyCopyText()); assertNull(sync.preSyncFingerprints())
            assertEquals("", sync.provider.value); assertTrue(sync.runOnce()); assertEquals(original, cloud)
            account = "A"; sync.enable("drive"); assertTrue(sync.runOnce()); assertEquals(row, db.entryDao().getById(7))
            assertEquals(original, cloud)
            sync.replaceLocalData(eraseCopy = true) { db.entryDao().deleteAll() }; assertNull(sync.safetyCopyText())
        } finally { db.close(); host.deleteSharedPreferences(name); dir.deleteRecursively() }
    }
}
