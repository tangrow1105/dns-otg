package com.controldmanager.app.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SmoothLineTest {
    @Test
    fun `goes through every point and stays between neighbours`() {
        val y = floatArrayOf(0f, 0f, 90f, 5f, 6f, 40f, 41f, 41f, 0f, 100f)
        val x = FloatArray(y.size) { it * 10f }
        val ends = mutableListOf<Float>()
        var from = Float.NaN
        smoothLine(x, y, { _, py -> from = py; ends += py }) { _, y1, _, y2, _, y3 ->
            val lo = minOf(from, y3) - 0.01f
            val hi = maxOf(from, y3) + 0.01f
            for (k in 0..50) {
                val t = k / 50f; val u = 1 - t
                val v = u * u * u * from + 3 * u * u * t * y1 + 3 * u * t * t * y2 + t * t * t * y3
                assertTrue("$v outside $lo..$hi", v in lo..hi)
            }
            from = y3; ends += y3
        }
        assertEquals(y.toList(), ends)
    }

    @Test
    fun `no points or one point is fine`() {
        smoothLine(FloatArray(0), FloatArray(0), { _, _ -> error("nothing to draw") }) { _, _, _, _, _, _ -> error("nothing to draw") }
        var moved = 0
        smoothLine(floatArrayOf(1f), floatArrayOf(2f), { _, _ -> moved++ }) { _, _, _, _, _, _ -> error("one point has no line") }
        assertEquals(1, moved)
    }
}
