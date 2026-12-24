package com.controldmanager.app.widget

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WidgetLookTest {
    private val stats = WidgetStats(7_000, 25_200, 996, 33_200, emptyList(), emptyList(), emptyList())

    @Test
    fun `layout follows the size, not how it was added`() {
        assertEquals(WidgetLayout.SMALL, widgetLayout(160f, 400f))
        assertEquals(WidgetLayout.MEDIUM, widgetLayout(340f, 160f))
        assertEquals(WidgetLayout.LARGE, widgetLayout(340f, 340f))
    }

    @Test
    fun `words for the big number`() {
        assertEquals("21%", headline(WidgetConfig(), stats))
        assertEquals("7K of 33.2K queries", headlineDetail(WidgetConfig(), stats))
        assertEquals("33.2K queries", headlineDetail(WidgetConfig(), stats, short = true))
        assertEquals("21% blocked", headlineDetail(WidgetConfig(metric = "total"), stats))
    }

    @Test
    fun `split bar fills its room and keeps a tiny share visible`() {
        val w = splitWidths(listOf(210, 789, 1), 100f, 7f)
        assertEquals(100f, w.sum(), 0.01f)
        assertTrue(w.all { it >= 7f })
        assertEquals(listOf(100f), splitWidths(listOf(5), 100f, 7f))
    }

    @Test
    fun `round times under the chart`() {
        val utc = java.time.ZoneId.of("UTC")
        val end = java.time.Instant.parse("2026-12-25T01:30:00Z").toEpochMilli()
        val day = axisTicks(WidgetConfig(range = "24h"), end, h24 = true, zone = utc)
        assertEquals(listOf("06:00", "12:00", "18:00", "Now"), day.map { it.second })
        assertEquals(4.5f / 24, day[0].first, 0.001f)
        assertEquals("Now", axisTicks(WidgetConfig(range = "1y"), end, h24 = true, zone = utc).last().second)
    }
}
