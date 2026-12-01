package com.estundnzettl.app

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SetupProgressTest {
    @Test fun `every chapter can be skipped and stays open on resume`() {
        var progress = SetupProgress()
        for (chapter in SetupChapter.entries) {
            assertEquals(chapter, progress.chapter)
            val (next, exit) = progress.advance(confirm = false)
            assertEquals(chapter == SetupChapter.OTHER, exit)
            progress = next
        }
        assertEquals(SetupProgress(), SetupProgress.decode(progress.encode()))
    }

    @Test fun `confirmed chapters survive pause and skipped chapters can be completed later`() {
        var progress = SetupProgress()
        for (chapter in SetupChapter.entries) {
            progress = progress.advance(confirm = chapter != SetupChapter.WEEK).first
        }
        val resumed = requireNotNull(SetupProgress.decode(progress.encode()))
        assertEquals(SetupChapter.WEEK, resumed.chapter)
        assertFalse(resumed.finished)
        val (complete, exit) = resumed.advance(true)
        assertTrue(exit)
        assertTrue(complete.finished)
    }
}
