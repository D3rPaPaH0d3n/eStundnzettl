package com.estundnzettl.app

import android.content.Context
import androidx.room.Room
import androidx.room.testing.MigrationTestHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.estundnzettl.app.data.BackupRepository
import com.estundnzettl.app.data.ImportSnapshot
import com.estundnzettl.app.data.SettingsRepository
import com.estundnzettl.app.data.db.AppDatabase
import com.estundnzettl.app.data.replaceFullSnapshot
import com.estundnzettl.app.data.toDomain
import com.estundnzettl.app.data.toRow
import com.estundnzettl.app.i18n.I18n
import com.estundnzettl.core.backup.BackupAnalysis
import com.estundnzettl.core.model.Entry
import com.estundnzettl.core.model.EntryId
import com.estundnzettl.core.model.PauseInterval
import com.estundnzettl.core.model.EntryType
import com.estundnzettl.core.calc.calculatePeriodStats
import com.estundnzettl.core.calc.hashMonthContent
import com.estundnzettl.core.calc.scheduledTarget
import com.estundnzettl.core.calc.withSchedule
import com.estundnzettl.core.locale.getLocale
import com.estundnzettl.core.model.UserData
import com.estundnzettl.core.model.WorkScheduleChange
import java.io.File
import java.nio.file.Files
import java.time.LocalDate
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DataRestoreIntegrityTest {
    private val context: Context = InstrumentationRegistry.getInstrumentation().targetContext
    private var database: AppDatabase? = null

    @get:Rule
    val migrationHelper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        AppDatabase::class.java,
        emptyList(),
        FrameworkSQLiteOpenHelperFactory(),
    )

    @After
    fun closeDatabase() {
        database?.close()
    }

    @Test
    fun versionOneSchemaCanBeCreatedFromExport() {
        val db = migrationHelper.createDatabase("schema-baseline.db", 1)
        val tables = db.query(
            "SELECT name FROM sqlite_master WHERE type='table' AND name NOT LIKE 'sqlite_%'"
        ).use { cursor ->
            buildSet { while (cursor.moveToNext()) add(cursor.getString(0)) }
        }
        db.close()

        assertTrue("entries" in tables)
        assertTrue("settings" in tables)
        assertTrue("work_codes" in tables)
        assertTrue("attachments" in tables)
        assertTrue("attachment_labels" in tables)
        assertTrue("backup_metadata" in tables)
    }

    /** v1 → v2 (Nächtigung): bestehende Einträge bleiben, overnight startet mit 0. */
    @Test
    fun versionOneMigratesToTwoWithoutLosingEntries() {
        migrationHelper.createDatabase("migration-1-2.db", 1).apply {
            execSQL(
                "INSERT INTO entries (id, type, date, start, `end`, pause, project, code, netDuration) " +
                    "VALUES (1, 'work', '2026-10-20', '06:00', '17:00', 30, 'Spielberg', 22, 630)"
            )
            close()
        }

        val migrated = migrationHelper.runMigrationsAndValidate("migration-1-2.db", 2, true)
        migrated.query("SELECT project, netDuration, overnight FROM entries WHERE id = 1").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("Spielberg", cursor.getString(0))
            assertEquals(630, cursor.getInt(1))
            assertEquals(0, cursor.getInt(2))
        }
        migrated.close()
    }

    @Test
    fun durationOnlyEntryMigratesToIntervalSchema() {
        migrationHelper.createDatabase("migration-2-3.db", 2).apply {
            execSQL("INSERT INTO entries (id, type, date, pause, netDuration) VALUES (9, 'work', '2026-10-20', 45, 435)")
            close()
        }
        migrationHelper.runMigrationsAndValidate("migration-2-3.db", 3, true).use { migrated ->
            migrated.query("SELECT pause, pauseIntervals, netDuration FROM entries WHERE id = 9").use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals(45, cursor.getInt(0))
                assertTrue(cursor.isNull(1))
                assertEquals(435, cursor.getInt(2))
            }
        }
    }

    @Test
    fun intervalEntrySurvivesDatabaseRoundtrip() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        database = db
        val timed = entry(3, "Test").copy(pauseIntervals = listOf(PauseInterval("11:45", "12:15")))
        db.entryDao().upsert(timed.toRow())
        assertEquals(timed, db.entryDao().getAll().single().toDomain())
    }

    @Test
    fun fullSnapshotReplacesEntriesAtomically() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        database = db
        db.entryDao().upsert(entry(id = 1, project = "Alt").toRow())

        db.replaceFullSnapshot(
            ImportSnapshot(entries = listOf(entry(id = 2, project = "Neu")))
        )

        val entries = db.entryDao().getAll()
        assertEquals(1, entries.size)
        assertEquals(2L, entries.single().id)
        assertEquals("Neu", entries.single().project)
    }

    /**
     * Ein Backup ohne Einträge (etwa ein Uraltstand aus der Cloud) darf
     * bestehende Einträge nicht löschen. Die leere Sektion bedeutet "nicht
     * im Backup enthalten", nicht "alles weg".
     */
    @Test
    fun backupWithoutEntriesKeepsExistingEntries() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        database = db
        db.entryDao().upsert(entry(id = 1, project = "Bestand").toRow())

        val repo = BackupRepository(
            db,
            SettingsRepository(db.settingsDao()),
        )
        val analysis = BackupAnalysis(
            valid = true,
            hasSettings = true,
            settings = kotlinx.serialization.json.buildJsonObject {
                put("name", kotlinx.serialization.json.JsonPrimitive("Testperson"))
            },
            entries = emptyList(),
        )

        val result = requireNotNull(repo.apply(analysis, "ALL"))
        val success = UiMessage("settings.toast.restoreSuccess")
        assertEquals(success, result.messageOr(success))

        val entries = db.entryDao().getAll()
        assertEquals(1, entries.size)
        assertEquals("Bestand", entries.single().project)
    }

    @Test
    fun scheduleSurvivesFullRestoreButEntriesOnlyKeepsLocalSchedule() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        database = db
        val settings = SettingsRepository(db.settingsDao())
        val backup = BackupRepository(db, settings)
        val old = com.estundnzettl.core.model.UserData(name = "Legacy", workDays = listOf(0,84,84,84,84,84,0))
        val change = com.estundnzettl.core.model.WorkScheduleChange("2026-12-01", listOf(0,264,264,264,264,264,0))
        val current = old.copy(workScheduleChanges = listOf(change))
        db.entryDao().upsert(entry(1, "Test").toRow())
        settings.setUserData(current)
        val snapshot = backup.analyze(backup.toFileContent(backup.createBackupPayload()))
        settings.setUserData(old)
        assertTrue(backup.apply(snapshot, "ENTRIES") != null)
        assertEquals(old, settings.getUserData())
        assertTrue(backup.apply(snapshot, "ALL") != null)
        assertEquals(current, settings.getUserData())
    }

    @Test
    fun legacySevenHourWeekSurvivesTwoChangesAndFullRestore() = runBlocking {
        val file = "historic-plans.db"
        migrationHelper.createDatabase(file, 2).use { legacy ->
            legacy.execSQL("INSERT INTO settings (`key`, value) VALUES (?, ?)",
                arrayOf("user", """{"name":"Testprofil","workDays":[0,84,84,84,84,84,0]}"""))
            legacy.execSQL("INSERT INTO entries (id, type, date, pause, netDuration) VALUES (9, 'work', '2026-11-30', 0, 100)")
        }
        val db = Room.databaseBuilder(context, AppDatabase::class.java, file).build()
        database = db
        val settings = SettingsRepository(db.settingsDao())
        val backup = BackupRepository(db, settings)
        val locale = getLocale("at")
        val original = requireNotNull(settings.getUserData())
        val entries = db.entryDao().getAll().map { it.toDomain() }
        assertEquals(100, entries.single().netDuration)
        fun november(user: UserData) = calculatePeriodStats(entries, user, LocalDate.parse("2026-11-01"), LocalDate.parse("2026-11-30"), locale = locale)
        fun archive(user: UserData) = hashMonthContent(entries, user, 2026, 11, locale, currentDate = LocalDate.parse("2027-02-28"))
        val expected = november(original)
        val hash = archive(original)
        fun days(minutes: Int) = listOf(0, minutes, minutes, minutes, minutes, minutes, 0)
        val first = original.withSchedule(WorkScheduleChange("2026-12-01", days(264)), locale)
        val both = first.withSchedule(WorkScheduleChange("2027-02-01", days(360)), locale)
        settings.setUserData(both)
        val snapshot = backup.analyze(backup.toFileContent(backup.createBackupPayload()))
        settings.setUserData(UserData(name = "Ohne Verlauf"))
        assertTrue(backup.apply(snapshot, "ALL") != null)
        val restored = requireNotNull(settings.getUserData())
        assertEquals(both, restored)
        assertEquals(entries, db.entryDao().getAll().map { it.toDomain() })
        for (profile in listOf(first, both, restored)) {
            assertEquals(expected, november(profile))
            assertEquals(hash, archive(profile))
        }
        assertEquals(84, scheduledTarget("2026-11-30", restored, locale, null))
        assertEquals(264, scheduledTarget("2027-01-29", restored, locale, null))
        assertEquals(360, scheduledTarget("2027-02-01", restored, locale, null))
        assertEquals(1140, calculatePeriodStats(entries, restored, LocalDate.parse("2026-11-30"), LocalDate.parse("2026-12-06"), locale = locale).totalTarget)
    }

    @Test
    fun partialRestoreKeepsTimeAndReportsOnlyAvailableDocuments() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        database = db
        val dir = Files.createTempDirectory(context.cacheDir.toPath(), "partial-restore").toFile()
        try {
            val repo = BackupRepository(db, SettingsRepository(db.settingsDao()), dir)
            val backup = repo.analyze("""{
                "entries":[{"id":1,"type":"work","date":"2026-07-17","netDuration":450}],
                "attachments":[{"id":"a","entryId":1,"storagePath":"attachments/a"},
                               {"id":"b","entryId":1,"storagePath":"attachments/b"}],
                "attachmentFiles":{"a":"YWJj"}
            }""")
            val result = requireNotNull(repo.apply(backup))
            assertEquals(450, db.entryDao().getAll().single().netDuration)
            assertEquals(2, db.attachmentDao().getAll().size)
            assertEquals("abc", File(dir, "attachments/a").readText())
            assertEquals(2, result.expected)
            assertEquals(1, result.available)
            val success = UiMessage("onboarding.toast.restoreSuccess")
            val warning = result.messageOr(success)
            assertEquals(UiMessageTone.WARNING, warning.tone)
            assertEquals(1, warning.args.toMap()["missing"])
            for ((lang, counts) in listOf("de" to "1 von 2", "en" to "1 of 2")) {
                val text = I18n.load(context, lang).t(warning.key, *warning.args.toTypedArray())
                assertTrue(text, counts in text)
            }
            // b cannot be replaced by a file. a is already available locally,
            // even though this second backup contains only b's bytes.
            assertTrue(File(dir, "attachments/b").mkdir())
            val failedWrite = requireNotNull(repo.apply(backup.copy(attachmentFiles = mapOf("b" to "Yg=="))))
            assertEquals(result, failedWrite)
            assertEquals(450, db.entryDao().getAll().single().netDuration)
        } finally {
            dir.deleteRecursively()
        }
        Unit
    }

    private fun entry(id: Long, project: String) = Entry(
        id = EntryId.of(id),
        type = EntryType.WORK,
        date = "2026-07-17",
        start = "08:00",
        end = "16:00",
        pause = 30,
        project = project,
        code = 1,
        netDuration = 450,
    )
}
