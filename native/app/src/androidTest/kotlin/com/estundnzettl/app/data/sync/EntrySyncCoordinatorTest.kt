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
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class EntrySyncCoordinatorTest {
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
            val backups = BackupRepository(db, SettingsRepository(db.settingsDao()))
            val snapshot = backups.analyze(checkNotNull(sync.safetyCopyText()))
            assertEquals(480, snapshot.entries.single().netDuration)
            assertTrue(cloud.isEmpty()); assertTrue(sync.runOnce()); val original = cloud.toMap()
            db.entryDao().upsert(row.copy(project="private edit")); account = "B"
            sync.runOnce(); assertEquals("auth", sync.status.value); assertEquals(original, cloud)
            sync.disable(); sync.enable("nextcloud"); assertEquals("", sync.provider.value)
            assertEquals(original, cloud)
            // Bulk local replacement must not publish the missing row as a deletion after resuming.
            sync.replaceLocalData { db.entryDao().deleteAll() }
            assertEquals("", sync.provider.value); assertTrue(sync.runOnce()); assertEquals(original, cloud)
            account = "A"; sync.enable("drive"); assertTrue(sync.runOnce()); assertEquals(row, db.entryDao().getById(7))
            assertEquals(original, cloud)
            sync.replaceLocalData(eraseCopy = true) { db.entryDao().deleteAll() }; assertNull(sync.safetyCopyText())
        } finally { db.close(); host.deleteSharedPreferences(name); dir.deleteRecursively() }
    }
}
