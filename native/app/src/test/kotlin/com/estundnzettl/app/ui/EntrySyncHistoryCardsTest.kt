package com.estundnzettl.app.ui

import com.estundnzettl.app.data.sync.SyncHistoryItem
import com.estundnzettl.core.model.EntryType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class EntrySyncHistoryCardsTest {
    private val first = "2026-09-08 · Arbeit · Projekt · Gemeinde #84 → Ost · 07:00–17:15 · 585 min · Pause 30 min · 12:00–12:30 · Code 6 · Nächtigung"
    private val other = "2026-09-08 · Arbeit · Dion 3.1 · 11:00–16:30 · 330 min · Code 22"
    private val overlap = "Zwei Zeiteinträge überschneiden sich. Vorläufig zählt nur #11.\n#11 · $first\n#22 · $other"
    private fun event(summary: String, choices: Map<String, String> = emptyMap()) =
        SyncHistoryItem(11, summary, false, choices).historyCards()

    @Test fun `the booked snapshot is marked by ID rather than list order and tokens keep their full evidence`() {
        val warning = "Auch als gelöscht markiert. Wählst du diesen Eintrag, bleibt er; wählst du den anderen, wird die Entfernung bestätigt."
        val cards = event(overlap, linkedMapOf("overlap:b:second" to "#22 · $other", "overlap:b:first" to "#11 · $first\n$warning"))
        assertEquals("Zwei Zeiteinträge überschneiden sich", cards.title)
        assertEquals(2, cards.cards.size)
        assertNull(cards.choices.getValue("overlap:b:second").caption)
        val booked = cards.choices.getValue("overlap:b:first")
        assertEquals(SnapshotCaption.PROVISIONAL, booked.caption)
        assertEquals("12:00–12:30\n$warning", booked.note)
        val entry = assertNotNull(booked.entry)
        assertEquals("Projekt · Gemeinde #84 → Ost", entry.project)
        assertEquals("07:00", entry.start)
        assertEquals("17:15", entry.end)
        assertEquals(585, entry.netDuration)
        assertEquals(30, entry.pause)
        assertEquals(6, entry.code)
        assertEquals(true, entry.overnight)
    }

    @Test fun `closed overlap and subsequent decision do not present either original as provisionally active`() {
        val retired = event(overlap)
        assertEquals(listOf(585, 330), retired.cards.map { it.entry?.netDuration })
        assertEquals(listOf(null, null), retired.cards.map { it.caption })
        val english = event("Overlapping time entries. For now only #11 counts.\n#11 · $first\n#22 · $other")
        assertEquals("Overlapping time entries", english.title)
        assertEquals(retired.cards, english.cards)
        val result = event("Overlap reviewed. Chosen: #22 · $other\nNot booked: #11 · $first")
        assertEquals("Overlap reviewed", result.title)
        assertEquals(listOf(SnapshotCaption.CHOSEN, SnapshotCaption.NOT_BOOKED), result.cards.map { it.caption })
        assertEquals(listOf(330, 585), result.cards.map { it.entry?.netDuration })
    }

    @Test fun `ordinary edits show the two dated snapshots and preserve recorded not recomputed minutes`() {
        val old = "2026-02-28 · Work · Night\nsite · 22:00–02:00 · 187 min · Break 15 min · Code 22 · Overnight"
        val new = "2026-03-01 · Time off in lieu · 480 min"
        val history = event("Updated: $old → $new")
        val (before, after) = history.cards.toList()
        assertEquals(SnapshotCaption.BEFORE, before.caption)
        assertEquals("Night\nsite", before.entry?.project)
        assertEquals(187, before.entry?.netDuration)
        assertEquals(15, before.entry?.pause)
        assertEquals(SnapshotCaption.AFTER, after.caption)
        assertEquals(EntryType.TIME_COMP, after.entry?.type)
        assertEquals("2026-03-01", after.entry?.date)
        assertEquals("Deleted", event("Conflict resolved: $old → Deleted").cards.last().note)
        assertEquals(EntryType.TIME_COMP, event("Added: $new").cards.single().entry?.type)
    }

    @Test fun `deletion warnings and unfamiliar summaries stay readable without journal identifiers`() {
        val deleted = "Deleted (remove local attachments before choosing this version)"
        val cards = event("Conflicting versions: $other", mapOf("a" to deleted, "b" to other))
        assertEquals(deleted, cards.choices.getValue("a").note)
        assertNull(cards.choices.getValue("b").caption)
        assertEquals("Deleted", event("Deleted: #11").title)
        assertEquals("Legacy: note", event("Legacy: #12345678 · note").title)
        assertEquals("Synthetic shift: 15:30 → 16:00", event("Synthetic shift: 15:30 → 16:00").title)
        assertEquals("Added: 2026-02-31 · Work · 3 min", event("Added: 2026-02-31 · Work · 3 min").title)
    }
}
