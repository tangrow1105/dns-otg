package com.controldmanager.app.ui

import com.controldmanager.app.api.SeriesPoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class UsageTest {
    @Test
    fun `adds up a day by action, spoofed as redirected and failed only in the total`() {
        val use = ActionUse.of(listOf(SeriesPoint("a", mapOf(0 to 2L, 1 to 5L, 3 to 1L)), SeriesPoint("b", mapOf(0 to 1L, 2 to 4L, -1 to 7L))))
        assertEquals(ActionUse(total = 20, blocked = 3, bypassed = 5, redirected = 5), use)
        assertEquals(ActionUse(0, 0, 0, 0), ActionUse.of(emptyList()))
    }

    @Test
    fun `change against the day before`() {
        assertEquals(7, changePct(107, 100))
        assertEquals(-50, changePct(50, 100))
        assertNull(changePct(50, 0))
    }
}
