package com.controldmanager.app.ui

/**
 * Draws a chart line through ([x], [y]) as soft curves instead of straight segments. The curves (monotone cubic,
 * Fritsch-Carlson) go through every point and never rise above or dip below the two points they join, so a line can't
 * show more queries than there were, or fewer than none. Works for Compose's Path and Android's alike: [move] starts
 * the line, [curve] is their cubicTo.
 */
internal inline fun smoothLine(
    x: FloatArray, y: FloatArray,
    move: (Float, Float) -> Unit,
    curve: (Float, Float, Float, Float, Float, Float) -> Unit,
) {
    val n = minOf(x.size, y.size)
    if (n == 0) return
    move(x[0], y[0])
    if (n == 1) return
    val slopes = smoothSlopes(x, y, n)
    for (i in 0 until n - 1) {
        val third = (x[i + 1] - x[i]) / 3f
        curve(x[i] + third, y[i] + slopes[i] * third, x[i + 1] - third, y[i + 1] - slopes[i + 1] * third, x[i + 1], y[i + 1])
    }
}

/** The line's slope at each point: flat at peaks and dips, else a mean of the slopes on either side. */
internal fun smoothSlopes(x: FloatArray, y: FloatArray, n: Int): FloatArray {
    val d = FloatArray(n - 1) { i -> (x[i + 1] - x[i]).let { dx -> if (dx > 0f) (y[i + 1] - y[i]) / dx else 0f } }
    return FloatArray(n) { i ->
        when {
            i == 0 -> d[0]
            i == n - 1 -> d[n - 2]
            d[i - 1] * d[i] <= 0f -> 0f
            // Harmonic mean: leans to the gentler side, which is what keeps the curve between its two points.
            else -> 2f * d[i - 1] * d[i] / (d[i - 1] + d[i])
        }
    }
}
