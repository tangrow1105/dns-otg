package com.controldmanager.app.widget

import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.os.Build
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import com.controldmanager.app.ui.compact
import com.controldmanager.app.ui.smoothLine
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/*
 * How the widget looks, shared by the widget itself and the preview in its settings: colours, words, and the two
 * pictures (widgets can't draw, so the chart and the split bar are drawn into images at their own size).
 */

internal val BlockedColor = Color(0xFFE93349)
internal val BypassedColor = Color(0xFF1BC99A)
internal val RedirectedColor = Color(0xFFE69201)

/** [mono] looks have one colour, so blocked is solid and allowed faint; colour alone is never the only clue. */
internal data class WidgetTheme(
    val bg: Color, val pill: Color, val text: Color, val muted: Color,
    val blocked: Color = BlockedColor, val bypassed: Color = BypassedColor, val redirected: Color = RedirectedColor,
    val mono: Boolean = false,
    /** Good, and worth a look. */
    val accent: Color = Color(0xFF2FD8A2), val warn: Color = Color(0xFFF5A524),
) {
    companion object {
        /** The app's own palette. */
        fun app(dark: Boolean) =
            if (dark) WidgetTheme(Color(0xFF111628), Color(0xFF1A2038), Color(0xFFE8EBF7), Color(0xFF8B93B3))
            else WidgetTheme(Color(0xFFFFFFFF), Color(0xFFF2F3F8), Color(0xFF0E1018), Color(0xFF656A7A), accent = Color(0xFF18A53A), warn = Color(0xFFC77700))

        /** Android 12's colours from the wallpaper; the app's palette before that. */
        fun wallpaper(ctx: Context, dark: Boolean): WidgetTheme {
            if (Build.VERSION.SDK_INT < 31) return app(dark)
            fun c(id: Int) = Color(ctx.getColor(id))
            val main = c(if (dark) android.R.color.system_accent1_200 else android.R.color.system_accent1_600)
            return WidgetTheme(
                bg = c(if (dark) android.R.color.system_accent2_800 else android.R.color.system_accent2_50),
                pill = c(if (dark) android.R.color.system_accent2_700 else android.R.color.system_accent2_100),
                text = c(if (dark) android.R.color.system_accent1_50 else android.R.color.system_accent1_900),
                muted = c(if (dark) android.R.color.system_accent2_200 else android.R.color.system_accent2_600),
                blocked = main, bypassed = main.copy(alpha = 0.28f), redirected = main.copy(alpha = 0.58f), mono = true, accent = main, warn = main,
            )
        }

        fun of(ctx: Context, colours: String, dark: Boolean) = if (colours == WALLPAPER) wallpaper(ctx, dark) else app(dark)
    }
}

/** The "Colours" choice that follows the wallpaper. */
internal const val WALLPAPER = "wallpaper"

internal fun phoneIsDark(ctx: Context) =
    ctx.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES

internal enum class WidgetLayout { SMALL, MEDIUM, LARGE }

/** The layout for a widget this big (dp), however it was added: any of them can be stretched into another. */
internal fun widgetLayout(widthDp: Float, heightDp: Float) = when {
    widthDp < 250f -> WidgetLayout.SMALL
    heightDp < 240f -> WidgetLayout.MEDIUM
    else -> WidgetLayout.LARGE
}

/** The big number: the chosen action's share of all queries, or the total itself. */
internal fun headline(cfg: WidgetConfig, s: WidgetStats): String =
    if (cfg.metric == "total") compact(s.total) else share(metricCount(cfg, s), s.total)

/** The word for the big number: "blocked", "queries"… */
internal fun headlineWord(cfg: WidgetConfig) =
    if (cfg.metric == "total") "queries" else (WidgetMetrics.firstOrNull { it.first == cfg.metric }?.second ?: "Blocked").lowercase()

/** The line under it: "7K of 33.2K queries", or [short] "33.2K queries"; for the total, how much was blocked. */
internal fun headlineDetail(cfg: WidgetConfig, s: WidgetStats, short: Boolean = false) = when {
    cfg.metric == "total" -> "${share(s.blocked, s.total)} blocked"
    short -> "${compact(s.total)} queries"
    else -> "${compact(metricCount(cfg, s))} of ${compact(s.total)} queries"
}

/** Round times under the chart, as places from 0 (start) to 1 ("Now"): every 6 hours for a day, every other day for a week… */
internal fun axisTicks(cfg: WidgetConfig, end: Long, h24: Boolean, zone: ZoneId = ZoneId.systemDefault()): List<Pair<Float, String>> {
    val from = Instant.ofEpochMilli(end - cfg.rangeSeconds * 1000).atZone(zone)
    val day = from.toLocalDate().atStartOfDay(zone)
    val (times, pattern) = when (cfg.range) {
        "1h" -> (0L..100L).map { day.plusMinutes(from.hour * 60L + it * 15) } to (if (h24) "HH:mm" else "h:mm")
        "24h" -> (0L..8L).map { day.plusHours(it * 6) } to (if (h24) "HH:mm" else "h a")
        "7d" -> (1L..7L step 2).map { day.plusDays(it) } to "EEE"
        "30d" -> (1L..30L step 7).map { day.plusDays(it) } to "d MMM"
        else -> (1L..12L step 3).map { day.withDayOfMonth(1).plusMonths(it) } to "MMM"
    }
    val fmt = DateTimeFormatter.ofPattern(pattern, Locale.getDefault())
    val span = cfg.rangeSeconds * 1000f
    // None so close to "Now" that they'd touch.
    return times.map { (it.toInstant().toEpochMilli() - (end - cfg.rangeSeconds * 1000)) / span to it.format(fmt) }.filter { it.first in 0f..0.84f } + (1f to "Now")
}

internal fun axisBitmap(ticks: List<Pair<Float, String>>, color: Color, w: Int, h: Int, textPx: Float): Bitmap {
    val bmp = Bitmap.createBitmap(w.coerceAtLeast(1), h.coerceAtLeast(1), Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bmp)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color.toArgb(); textSize = textPx }
    var free = Float.NEGATIVE_INFINITY
    // The last one ("Now") always shows; the others only where they don't touch it or each other.
    val end = w - paint.measureText(ticks.last().second) - textPx * 0.6f
    ticks.forEachIndexed { i, (at, label) ->
        val width = paint.measureText(label)
        val x = (at * w - width / 2).coerceIn(0f, (w - width).coerceAtLeast(0f))
        if (i < ticks.lastIndex && (x < free || x + width > end)) return@forEachIndexed
        canvas.drawText(label, x, h - paint.fontMetrics.descent, paint)
        free = x + width + textPx * 0.6f
    }
    return bmp
}

/** Blocked, bypassed and redirected as one bar split by share. */
internal fun splitBitmap(s: WidgetStats, t: WidgetTheme, w: Int, h: Int, gap: Float): Bitmap {
    val bmp = Bitmap.createBitmap(w.coerceAtLeast(1), h.coerceAtLeast(1), Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bmp)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    val r = h / 2f
    val parts = listOf(s.blocked to t.blocked, s.bypassed to t.bypassed, s.redirected to t.redirected).filter { it.first > 0 }
    if (parts.isEmpty()) {
        paint.color = t.muted.copy(alpha = 0.3f).toArgb()
        canvas.drawRoundRect(0f, 0f, w.toFloat(), h.toFloat(), r, r, paint)
        return bmp
    }
    // A tiny share still shows, as a dot.
    val widths = splitWidths(parts.map { it.first }, w - gap * (parts.size - 1), h.toFloat())
    var x = 0f
    parts.forEachIndexed { i, (_, color) ->
        paint.color = color.toArgb()
        canvas.drawRoundRect(x, 0f, x + widths[i], h.toFloat(), r, r, paint)
        x += widths[i] + gap
    }
    return bmp
}

/** Shares [room] out by [counts], none narrower than [least]; what the small ones gain comes off the largest. */
internal fun splitWidths(counts: List<Long>, room: Float, least: Float): List<Float> {
    val sum = counts.sum().coerceAtLeast(1)
    val w = counts.map { (room * it / sum).coerceAtLeast(least) }.toMutableList()
    val big = w.indices.maxByOrNull { w[it] } ?: return w
    w[big] = (w[big] - (w.sum() - room)).coerceAtLeast(least)
    return w
}

/**
 * The chart: a soft line per action over a fading fill, or for one-colour looks everything as a faint hill with the
 * blocked part solid in front.
 */
internal fun chartBitmap(all: WidgetStats, t: WidgetTheme, w: Int, h: Int, stroke: Float): Bitmap {
    val bmp = Bitmap.createBitmap(w.coerceAtLeast(1), h.coerceAtLeast(1), Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bmp)
    // The newest point has only just begun, so it would look like everything stopped.
    val n = all.seriesBlocked.size
    val s = if (n < 6) all else all.copy(seriesBlocked = all.seriesBlocked.dropLast(1), seriesBypassed = all.seriesBypassed.take(n - 1), seriesRedirected = all.seriesRedirected.take(n - 1))
    val sum = s.seriesBlocked.indices.map { i -> s.seriesBlocked[i] + (s.seriesBypassed.getOrNull(i) ?: 0L) + (s.seriesRedirected.getOrNull(i) ?: 0L) }
    val top = ((if (t.mono) sum else s.seriesBlocked + s.seriesBypassed + s.seriesRedirected).maxOrNull() ?: 1L).coerceAtLeast(1L).toFloat()
    val pad = if (t.mono) 0f else stroke
    fun draw(values: List<Long>, color: Color) {
        // Next to nothing would only be a line along the bottom; the bar and the counts still tell.
        if (values.size < 2 || values.max() < top * 0.02f) return
        val path = Path()
        smoothLine(
            FloatArray(values.size) { pad + it * (w - 2 * pad) / (values.size - 1) },
            FloatArray(values.size) { h - pad - values[it] / top * (h - 2 * pad) },
            path::moveTo, path::cubicTo,
        )
        val area = Path(path).apply { lineTo(w - pad, h.toFloat()); lineTo(pad, h.toFloat()); close() }
        val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        if (t.mono) fill.color = color.toArgb()
        else fill.shader = LinearGradient(0f, 0f, 0f, h.toFloat(), color.copy(alpha = 0.26f).toArgb(), color.copy(alpha = 0f).toArgb(), Shader.TileMode.CLAMP)
        canvas.drawPath(area, fill)
        if (!t.mono) canvas.drawPath(path, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color.toArgb(); style = Paint.Style.STROKE; strokeWidth = stroke; strokeJoin = Paint.Join.ROUND; strokeCap = Paint.Cap.ROUND
        })
    }
    if (t.mono) {
        draw(sum, t.bypassed)
        draw(s.seriesBlocked, t.blocked)
    } else {
        draw(s.seriesRedirected, t.redirected)
        draw(s.seriesBypassed, t.bypassed)
        draw(s.seriesBlocked, t.blocked)
    }
    return bmp
}
