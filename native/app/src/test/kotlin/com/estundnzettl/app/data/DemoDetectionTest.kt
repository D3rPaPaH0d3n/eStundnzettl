package com.estundnzettl.app.data

import com.estundnzettl.app.data.db.possibleDemo
import com.estundnzettl.app.data.db.reviewKey
import com.estundnzettl.core.calc.generateDemoEntries
import java.time.LocalDate
import kotlin.random.Random
import kotlin.test.*

class DemoDetectionTest {
    private val today = LocalDate.of(2042, 4, 15)

    @Test fun allOriginalDemoShapesIncludingDriveAndLeaveAreReviewable() {
        repeat(24) { seed ->
            val examples = generateDemoEntries(today.plusDays(seed.toLong()), Random(seed))
            assertTrue(examples.isNotEmpty())
            assertTrue(examples.all { it.toRow().possibleDemo() })
        }
    }

    @Test fun matchingIdOrNameAloneIsNotEnoughAndChangedValuesNeedNewApproval() {
        val row = generateDemoEntries(today, Random(45)).first { it.start != null }.toRow()
        assertFalse(row.copy(project = "Synthetic observatory").possibleDemo())
        assertFalse(row.copy(id = 813L).possibleDemo())
        assertFalse(row.copy(code = 93).possibleDemo())
        assertNotEquals(row.reviewKey(), row.copy(date = today.plusYears(1).toString()).reviewKey())
        assertEquals(row.reviewKey(), row.toDomain().toRow().reviewKey())
    }
}
