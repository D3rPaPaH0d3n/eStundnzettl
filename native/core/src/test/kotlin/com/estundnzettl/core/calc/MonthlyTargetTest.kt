package com.estundnzettl.core.calc

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class MonthlyTargetTest {
    @Test fun `invalid persisted targets are rejected`() {
        listOf(null, 0, -1, MAX_MONTHLY_TARGET_MINUTES + 1).forEach {
            assertNull(normalizeMonthlyTargetMinutes(it))
        }
    }

    @Test fun `input parses and formats HH MM`() {
        assertEquals(1815, parseMonthlyTargetInput("30:15"))
        assertEquals("30:15", formatMonthlyTargetInput(1815))
        assertNull(parseMonthlyTargetInput("30:75"))
        assertNull(parseMonthlyTargetInput("0:00"))
        assertNull(parseMonthlyTargetInput("744:01"))
    }
}
