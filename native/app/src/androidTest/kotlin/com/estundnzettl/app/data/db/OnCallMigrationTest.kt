package com.estundnzettl.app.data.db

import androidx.room.Room
import androidx.room.testing.MigrationTestHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.estundnzettl.app.data.sync.EntrySyncLedger
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class OnCallMigrationTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    @get:Rule val migrations = MigrationTestHelper(instrumentation, AppDatabase::class.java,
        emptyList(), FrameworkSQLiteOpenHelperFactory())

    @Test fun upgradePreservesWorkAndAllowsAnOverlappingPeriod() = runBlocking {
        val context = instrumentation.targetContext
        val file = "on-call-v6.db"
        val work = EntryRow(2, "work", "2026-12-19", "14:00", "14:45", netDuration = 45)
        val period = EntryRow(1, "on_call", "2026-12-18", "12:00", "06:00", endDate = "2026-12-21")
        try {
            migrations.createDatabase(file, 6).use { sql ->
                sql.execSQL("INSERT INTO entries (id, type, date, start, `end`, pause, netDuration) " +
                    "VALUES (2, 'work', '2026-12-19', '14:00', '14:45', 0, 45)")
            }
            migrations.runMigrationsAndValidate(file, 7, true).close()
            val db = Room.databaseBuilder(context, AppDatabase::class.java, file).build()
            try {
                db.entryDao().upsert(period)
                EntrySyncLedger(db).prepare()
                assertEquals(listOf(work, period), db.entryDao().getAll())
            } finally { db.close() }
        } finally { context.deleteDatabase(file) }
    }
}
