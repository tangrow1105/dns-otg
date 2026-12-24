package com.controldmanager.app.widget

import org.junit.Assert.assertEquals
import org.junit.Test

class LatencyLogTest {
    private val now = 1_800_000_000L

    @Test
    fun `keeps a day, and one reading per five minutes`() {
        var log = LatencyLog.add(listOf(now - 90_000 to 50, now - 3_600 to 20), now, 30)
        assertEquals(listOf(now - 3_600 to 20, now to 30), log)
        log = LatencyLog.add(log, now + 60, 32)
        assertEquals(listOf(now - 3_600 to 20, now to 32), log)
        assertEquals(log, LatencyLog.decode(LatencyLog.encode(log)))
        assertEquals(emptyList<Pair<Long, Int>>(), LatencyLog.decode("junk,1:x"))
    }

    @Test
    fun `median and gaps`() {
        assertEquals(24, median(listOf(47, 24, 18)))
        assertEquals(22, median(listOf(20, 24)))
        assertEquals(listOf(2, 1), latencyRuns(listOf(0L to 1, 1_800L to 2, 20_000L to 3)).map { it.size })
    }
}
