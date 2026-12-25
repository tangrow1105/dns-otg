package com.controldmanager.app.ui

import com.controldmanager.app.api.SeriesPoint
import com.controldmanager.app.api.TrendItem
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

    @Test
    fun `biggest change leaves out small, stopped and steady endpoints`() {
        val t = listOf(
            TrendItem("tiny", 2, 10), TrendItem("stopped", 5_000, 0), TrendItem("steady", 5_000, 5_400), TrendItem("router", 10_000, 19_000), TrendItem("halved", 4_000, 2_200),
        )
        assertEquals("router", biggestChange(t)?.endpointId)
        assertEquals(90, biggestChange(t)?.pct)
        assertNull(biggestChange(t.take(3)))
    }
}
