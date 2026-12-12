package com.estundnzettl.app.data

import com.estundnzettl.app.data.SettingsRepository.Keys.PDF_DELIVERY
import com.estundnzettl.core.backup.PdfDeliverySettings
import kotlinx.coroutines.runBlocking
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull

class PdfDeliveryStoreTest {
    private val legacy = mapOf(
        "preferred_component" to "example.mail/.Compose",
        "use_preferred_target" to true,
        "email_recipient" to "team@example.invalid",
        "custom_subject_template" to "{{period}} – Bericht",
        "custom_message_template" to "  Test\n{{name}}  ",
        "chosen_at" to 987L,
    )
    private val expected = PdfDeliverySettings(
        "example.mail/.Compose", true, "team@example.invalid", "{{period}} – Bericht", "  Test\n{{name}}  ",
    )
    private val dao = RecordingSettingsDao()
    private val settings = SettingsRepository(dao)
    private val store = PdfDeliveryStore(settings) { legacy }

    @Test fun `worker first migration is idempotent and explicit resets survive a cold start`() = runBlocking {
        settings.setString("unrelated", "keep")
        assertEquals(expected, store.snapshot())
        assertFalse(dao.values.getValue(PDF_DELIVERY).contains("chosen_at"))
        assertEquals(expected, PdfDeliveryStore(settings) { error("do not read twice") }.snapshot())
        assertEquals(2, dao.putCalls)
        store.edit { PdfDeliverySettings() }
        assertEquals(PdfDeliverySettings(), store.snapshot())
        assertEquals(PdfDeliverySettings(), PdfDeliveryStore(settings) { legacy }.snapshot())
        assertEquals("keep", settings.getString("unrelated"))
    }

    @Test fun `partial legacy values survive a missing target but empty and unusable files create no record`() = runBlocking {
        assertEquals(expected.copy(preferredComponent = null, usePreferredTarget = false),
            legacyPdfDelivery(legacy - "preferred_component"))
        assertNull(legacyPdfDelivery(mapOf("chosen_at" to 10L, "use_preferred_target" to false)))
        assertNull(legacyPdfDelivery(mapOf("preferred_component" to "bad", "custom_subject_template" to 1)))
        assertNull(PdfDeliveryStore(settings).snapshot())
        assertNull(PdfDeliveryStore(settings) { error("unreadable XML") }.snapshot())
        assertEquals(0, dao.putCalls)
        assertEquals(expected, PdfDeliveryStore(settings) { legacy }.snapshot())
    }

    @Test fun `rapid edits and a late chooser callback cannot lose the latest text or replace the target`() = runBlocking {
        store.snapshot()
        repeat(50) { index -> store.edit { it.copy(customMessageTemplate = "line $index") } }
        store.edit { it.copy(customSubjectTemplate = "") }
        store.rememberChoice("example.other/.Send")
        val edited = expected.copy(customSubjectTemplate = "", customMessageTemplate = "line 49")
        assertEquals(edited, store.state.value)
        assertEquals(edited, PdfDeliveryStore(settings).snapshot())
    }

    @Test fun `generic picker can suggest but not enable a direct target`() = runBlocking {
        val empty = PdfDeliveryStore(settings)
        empty.rememberChoice("example.mail/.Compose")
        assertEquals(PdfDeliverySettings(preferredComponent = "example.mail/.Compose"), empty.snapshot())
    }

    @Test fun `a failed restore keeps the current draft and a successful one wins over old preferences`() = runBlocking {
        store.snapshot()
        val restored = expected.copy(emailRecipient = "restore@example.invalid", customMessageTemplate = null)
        runCatching { store.restore(restored) { error("rollback") } }
        assertEquals(expected, store.state.value)
        store.restore(restored) { settings.setRaw(PDF_DELIVERY, restored.toJson()) }
        assertEquals(restored, store.state.value)
        assertEquals(restored, PdfDeliveryStore(settings) { legacy }.snapshot())
    }
}
