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
import java.text.SimpleDateFormat
import java.util.Date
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

/** The line under it: "7K of 33.2K blocked", or "queries, 21% blocked" for the total. */
internal fun headlineDetail(cfg: WidgetConfig, s: WidgetStats) =
    if (cfg.metric == "total") "queries, ${share(s.blocked, s.total)} blocked"
    else "${compact(metricCount(cfg, s))} of ${compact(s.total)} ${headlineWord(cfg)}"

/** Under the chart: when it starts, its middle, and "Now". */
internal fun axisLabels(ctx: Context, cfg: WidgetConfig, end: Long): List<String> {
    val pattern = when (cfg.range) {
        "1h", "24h" -> if (android.text.format.DateFormat.is24HourFormat(ctx)) "HH:mm" else "h:mm a"
        "1y" -> "MMM yyyy"
        else -> "d MMM"
    }
    val fmt = SimpleDateFormat(pattern, Locale.getDefault())
    return listOf(fmt.format(Date(end - cfg.rangeSeconds * 1000)), fmt.format(Date(end - cfg.rangeSeconds * 500)), "Now")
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
internal fun chartBitmap(s: WidgetStats, t: WidgetTheme, w: Int, h: Int, stroke: Float): Bitmap {
    val bmp = Bitmap.createBitmap(w.coerceAtLeast(1), h.coerceAtLeast(1), Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bmp)
    val all = s.seriesBlocked.indices.map { i -> s.seriesBlocked[i] + (s.seriesBypassed.getOrNull(i) ?: 0L) + (s.seriesRedirected.getOrNull(i) ?: 0L) }
    val top = ((if (t.mono) all else s.seriesBlocked + s.seriesBypassed + s.seriesRedirected).maxOrNull() ?: 1L).coerceAtLeast(1L).toFloat()
    val pad = if (t.mono) 0f else stroke
    fun draw(values: List<Long>, color: Color) {
        if (values.size < 2 || values.all { it == 0L }) return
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
        draw(all, t.bypassed)
        draw(s.seriesBlocked, t.blocked)
    } else {
        draw(s.seriesRedirected, t.redirected)
        draw(s.seriesBypassed, t.bypassed)
        draw(s.seriesBlocked, t.blocked)
    }
    return bmp
}
