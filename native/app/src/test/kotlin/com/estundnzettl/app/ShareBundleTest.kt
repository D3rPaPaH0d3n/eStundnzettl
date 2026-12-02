package com.estundnzettl.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.concurrent.TimeUnit

class ShareBundleTest {
    @get:Rule val cache = TemporaryFolder()

    @Test
    fun `later share cannot overwrite a report or original with the same name`() {
        fun share(content: String) = createReportShareDirectory(cache.root).also { bundle ->
            bundle.resolve("Rapport.pdf").writeText("report $content")
            bundle.resolve("originals").mkdir()
            bundle.resolve("originals/Beleg.pdf").writeText("receipt $content")
        }
        val first = share("one")
        val second = share("two")
        assertNotEquals(first, second)
        assertEquals("report one", first.resolve("Rapport.pdf").readText())
        assertEquals("receipt one", first.resolve("originals/Beleg.pdf").readText())
        assertEquals("report two", second.resolve("Rapport.pdf").readText())
        assertEquals("receipt two", second.resolve("originals/Beleg.pdf").readText())
    }

    @Test
    fun `cleanup only removes expired share directories`() {
        val expired = createReportShareDirectory(cache.root)
        expired.resolve("originals").mkdir()
        expired.resolve("originals/Beleg.pdf").writeText("receipt")
        val recent = createReportShareDirectory(cache.root)
        val unrelated = expired.parentFile.resolve("other").apply { mkdir() }
        val legacy = cache.root.resolve("reports/originals").apply { mkdir() }
        val now = System.currentTimeMillis()
        for (dir in listOf(expired, unrelated, legacy)) {
            assertTrue(dir.setLastModified(now - TimeUnit.DAYS.toMillis(8)))
        }
        createReportShareDirectory(cache.root, now)
        assertFalse(expired.exists())
        assertTrue(recent.isDirectory)
        assertTrue(unrelated.isDirectory)
        assertTrue(legacy.isDirectory)
    }

    @Test
    fun `report with pdf originals is shared as pdf`() {
        assertEquals(
            "application/pdf",
            commonShareMimeType(listOf("application/pdf", "application/pdf")),
        )
    }

    @Test
    fun `images only share the image family`() {
        assertEquals("image/*", commonShareMimeType(listOf("image/jpeg", "image/png")))
    }

    @Test
    fun `mixed families fall back to wildcard`() {
        assertEquals("*/*", commonShareMimeType(listOf("application/pdf", "image/jpeg")))
        assertEquals("*/*", commonShareMimeType(emptyList()))
    }

    @Test
    fun `original gets date and label instead of storage id`() {
        val taken = mutableSetOf<String>()
        assertEquals(
            "2026-10-14_Krankenstand.pdf",
            attachmentShareFileName("Krankenstand", "2026-10-14", "application/pdf", "attachments/att_1_x.pdf", taken),
        )
    }

    @Test
    fun `duplicate names get a counter and unsafe characters are replaced`() {
        val taken = mutableSetOf<String>()
        val first = attachmentShareFileName("Arzt / Befund", "2026-10-14", "image/jpeg", "attachments/a.jpeg", taken)
        val second = attachmentShareFileName("Arzt / Befund", "2026-10-14", "image/jpeg", "attachments/b.jpeg", taken)
        assertEquals("2026-10-14_Arzt_Befund.jpg", first)
        assertEquals("2026-10-14_Arzt_Befund_2.jpg", second)
    }

    @Test
    fun `unknown type keeps the stored extension`() {
        assertEquals(
            "Dokument.heic",
            attachmentShareFileName("  ", null, "application/octet-stream", "attachments/att_1.HEIC", mutableSetOf()),
        )
    }
}
