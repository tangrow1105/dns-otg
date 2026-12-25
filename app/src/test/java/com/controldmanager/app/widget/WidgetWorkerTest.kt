package com.controldmanager.app.widget

import org.json.JSONObject
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WidgetWorkerTest {
    private val data = JSONObject().put("ms", 20)
    private fun needs(kind: WidgetKind, failed: Boolean, minutes: Int, d: JSONObject? = data) = WidgetWorker.needsRefresh(kind, d, failed, minutes * 60_000L)

    @Test
    fun `only old, failed or empty widgets load again`() {
        assertFalse(needs(WidgetKind.LATENCY, false, 10))
        assertTrue(needs(WidgetKind.LATENCY, false, 30))
        assertTrue(needs(WidgetKind.LATENCY, true, 1))
        assertTrue(needs(WidgetKind.STATS, false, 1, null))
        assertFalse(needs(WidgetKind.CATEGORIES, false, 30))
    }
}
