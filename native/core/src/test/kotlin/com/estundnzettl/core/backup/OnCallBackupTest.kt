package com.estundnzettl.core.backup

import com.estundnzettl.core.model.Entry
import com.estundnzettl.core.model.EntryId
import com.estundnzettl.core.model.EntryType
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse

class OnCallBackupTest {
    private val period = Entry(EntryId.of(1), EntryType.ON_CALL, "2026-12-18", "12:00", "06:00", endDate = "2026-12-21")
    private val work = Entry(EntryId.of(2), EntryType.WORK, "2026-12-19", "14:00", "14:45", netDuration = 45)

    @Test fun weekendAndCallOutRoundTripSeparately() {
        val entries = listOf(period, work)
        val backup = composeBackupPayload(BackupSections(entries = entries), "test", "2026-12-21T07:00:00Z", "Europe/Vienna")
        val rows = backup.getValue("entries").jsonArray
        assertEquals(JsonPrimitive(period.endDate), rows[0].jsonObject["endDate"])
        assertFalse("endDate" in rows[1].jsonObject)
        val restored = analyzeBackupData(backup)
        assertEquals(BackupIntegrity.VERIFIED, restored.integrity)
        assertEquals(entries, restored.entries)
    }

    @Test fun invalidPeriodsAreNotRestoredAsWork() {
        val row = period.toBackupJson()
        val backup = JsonArray(listOf(
            JsonObject(row - "endDate"),
            JsonObject(row + ("endDate" to JsonPrimitive(period.date))),
            JsonObject(row + ("type" to JsonPrimitive("unknown"))),
            JsonObject(row + ("netDuration" to JsonPrimitive(45))),
            work.toBackupJson(),
        ))
        assertEquals(listOf(work), analyzeBackupData(backup).entries)
        assertFailsWith<IllegalArgumentException> { period.copy(endDate = null).toBackupJson() }
    }
}
