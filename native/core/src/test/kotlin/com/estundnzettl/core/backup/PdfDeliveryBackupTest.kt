package com.estundnzettl.core.backup

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PdfDeliveryBackupTest {
    private val delivery = PdfDeliverySettings(
        "example.mail/.Compose", true, "demo+project@example.invalid", "", "  Grüße {{name}}\n{{period}} 🌸  ",
    )

    private fun payload(value: PdfDeliverySettings?) = composeBackupPayload(
        BackupSections(user = JsonObject(emptyMap()), pdfDelivery = value), "test", "now", "UTC",
    )

    @Test fun `verified backup round trips formatting and distinguishes reset from an empty template`() {
        for (settings in listOf(delivery, delivery.copy(customSubjectTemplate = null), PdfDeliverySettings())) {
            val blob = payload(settings).toString()
            val analysis = analyzeBackupData(Json.parseToJsonElement(blob))
            assertEquals(BackupIntegrity.VERIFIED, analysis.integrity)
            assertEquals(settings, analysis.pdfDelivery)
            assertFalse(blob.contains("chosen_at"))
        }
    }

    @Test fun `omitted section stays absent and delivery without a profile still requires an import decision`() {
        val old = payload(null)
        assertFalse("pdfDelivery" in old)
        assertNull(analyzeBackupData(old).pdfDelivery)
        val onlyDelivery = composeBackupPayload(BackupSections(pdfDelivery = delivery), "test", "now", "UTC")
        val analysis = analyzeBackupData(onlyDelivery)
        assertTrue(analysis.valid && analysis.hasRestorableSettings)
        assertFalse(analysis.hasSettings)
        assertEquals(delivery, analysis.pdfDelivery)
    }

    @Test fun `changed recipient without a matching checksum cannot redirect reports`() {
        val blob = payload(delivery)
        val changed = delivery.copy(emailRecipient = "other@example.invalid").toJson()
        val damaged = JsonObject(blob + ("pdfDelivery" to changed))
        val analysis = analyzeBackupData(damaged)
        assertTrue(analysis.valid)
        assertEquals(BackupIntegrity.MISMATCH, analysis.integrity)
        assertNull(analysis.pdfDelivery)
        assertNull(analyzeBackupData(JsonObject(damaged - "checksum")).pdfDelivery)
    }

    @Test fun `invalid and partial records do not become implicit resets`() {
        val fields = delivery.toJson()
        for (record in listOf(
            fields - "customMessageTemplate",
            fields + ("emailRecipient" to JsonPrimitive(3)),
            fields + ("usePreferredTarget" to JsonPrimitive("true")),
            delivery.copy(preferredComponent = null).toJson(),
            delivery.copy(preferredComponent = "not a component").toJson(),
        )) {
            val malformed = attachBackupChecksum(JsonObject(payload(null) + ("pdfDelivery" to JsonObject(record))))
            assertNull(analyzeBackupData(malformed).pdfDelivery)
        }
    }
}
