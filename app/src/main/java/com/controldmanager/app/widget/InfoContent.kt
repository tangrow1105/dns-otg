package com.controldmanager.app.widget

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.SystemClock
import android.util.TypedValue
import android.widget.RemoteViews
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.ColorFilter
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalSize
import androidx.glance.action.actionParametersOf
import androidx.glance.action.clickable
import androidx.glance.appwidget.AndroidRemoteViews
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.lazy.LazyColumn
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.ColumnScope
import androidx.glance.layout.ContentScale
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxHeight
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextAlign
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import com.controldmanager.app.R
import com.controldmanager.app.ui.Solar
import com.controldmanager.app.ui.compact
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/*
 * What the widgets other than Stats look like. Glance keeps at most 10 children in a row or column, so lists are
 * wrapped in columns of their own.
 */

/** What every part needs; [w] × [h] is the room in dp under the padding. [preview] draws lists without scrolling. */
private class Look(
    val ctx: Context, val kind: WidgetKind, val cfg: WidgetConfig, val c: WidgetColors, val layout: WidgetLayout, val w: Float, val h: Float,
    val refreshing: Boolean, val error: String?, val updated: Long, val icons: Map<String, Bitmap>, val armed: Int, val preview: Boolean,
) {
    val small get() = layout == WidgetLayout.SMALL
    /** Room under the title row. */
    val body get() = (h - HEADER_DP).coerceAtLeast(30f)
}

@Composable
internal fun InfoContent(
    ctx: Context, kind: WidgetKind, cfg: WidgetConfig, data: JSONObject?, error: String?, refreshing: Boolean, updated: Long,
    c: WidgetColors, icons: Map<String, Bitmap> = emptyMap(), armed: Int = 0, preview: Boolean = false,
) {
    val size = LocalSize.current
    val look = Look(
        ctx, kind, cfg, c, widgetLayout(size.width.value, size.height.value),
        (size.width.value - cfg.padH * 2).coerceAtLeast(60f), (size.height.value - cfg.padV * 2).coerceAtLeast(40f),
        refreshing, error, updated, icons, armed, preview,
    )
    val open: Intent = when (kind) {
        WidgetKind.TOP, WidgetKind.CATEGORIES -> openStats(ctx, cfg)
        WidgetKind.DIGEST -> openStats(ctx, WidgetConfig(range = "7d"))
        WidgetKind.ENDPOINTS -> openApp(ctx, "endpoints")
        WidgetKind.PAUSE -> openApp(ctx, data?.optString("id")?.ifBlank { null }?.let { "profile/$it" } ?: "profiles")
        else -> openApp(ctx, "home")
    }
    Column(
        GlanceModifier.fillMaxSize().cornerRadius(cfg.radius.dp).background(widgetBackground(cfg, c)).clickable(actionStartActivity(open))
            .padding(horizontal = cfg.padH.dp, vertical = cfg.padV.dp),
    ) {
        if (data == null) {
            TitleRow(kind.title, if (refreshing) "…" else null, false, kind, c)
            Spacer(GlanceModifier.defaultWeight())
            T(error ?: "Loading…", c.muted, 12, lines = 3)
        } else when (kind) {
            WidgetKind.CONNECTION -> Connection(look, data)
            WidgetKind.LATENCY -> Latency(look, data)
            WidgetKind.PAUSE -> Pause(look, data)
            WidgetKind.TOP -> Top(look, data)
            WidgetKind.CATEGORIES -> Categories(look, data)
            WidgetKind.ENDPOINTS -> Endpoints(look, data)
            WidgetKind.DIGEST -> DigestBody(look, data)
            WidgetKind.STATS -> {}
        }
    }
}

// ---------- Small parts ----------

@Composable
private fun T(
    text: String, color: ColorProvider, size: Int, bold: Boolean = false, lines: Int = 1, modifier: GlanceModifier = GlanceModifier, align: TextAlign? = null,
) = Text(text, modifier, TextStyle(color = color, fontSize = size.sp, fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal, textAlign = align), lines)

@Composable
private fun Glyph(icon: ImageVector, sizeDp: Int, tint: ColorProvider) =
    Image(ImageProvider(iconBitmap(icon)), null, GlanceModifier.size(sizeDp.dp), colorFilter = ColorFilter.tint(tint))

/** The status in a soft circle, as on Home. */
@Composable
private fun Orb(icon: ImageVector, sizeDp: Int, tint: ColorProvider, soft: ColorProvider, modifier: GlanceModifier = GlanceModifier) =
    Box(modifier.size(sizeDp.dp).cornerRadius((sizeDp / 2).dp).background(soft), contentAlignment = Alignment.Center) { Glyph(icon, sizeDp * 6 / 10, tint) }

@Composable
private fun Title(l: Look, title: String, pill: String?) = TitleRow(title, if (l.refreshing) "…" else pill, l.error != null && !l.refreshing && !l.small, l.kind, l.c)

private fun clock(ctx: Context, ms: Long): String =
    SimpleDateFormat(if (android.text.format.DateFormat.is24HourFormat(ctx)) "HH:mm" else "h:mm a", Locale.getDefault()).format(Date(ms))

/** When something was last seen: "9:40" today, "Tue" this week, "15 Dec" before that. */
internal fun seen(ctx: Context, sec: Long, nowMs: Long = System.currentTimeMillis()): String {
    if (sec <= 0) return "Never"
    val zone = java.time.ZoneId.systemDefault()
    val then = java.time.Instant.ofEpochSecond(sec).atZone(zone).toLocalDate()
    val today = java.time.Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()
    return when {
        !then.isBefore(today) -> clock(ctx, sec * 1000)
        then.isAfter(today.minusDays(7)) -> SimpleDateFormat("EEE", Locale.getDefault()).format(Date(sec * 1000))
        else -> SimpleDateFormat("d MMM", Locale.getDefault()).format(Date(sec * 1000))
    }
}

private fun protocol(p: String) = when (p.lowercase()) { "doh" -> "DoH"; "doh3" -> "DoH3"; "dot" -> "DoT"; "doq" -> "DoQ"; "legacy", "dns", "udp" -> "Do53"; else -> p.uppercase() }

// ---------- Connection ----------

@Composable
private fun ColumnScope.Connection(l: Look, d: JSONObject) {
    val c = l.c
    val state = d.optString("state")
    val (icon, title) = when (state) {
        "on" -> Solar.ShieldCheck to "Using Control D"
        "off" -> Solar.ShieldWarning to "Not using Control D"
        else -> Solar.CloudOff to "Couldn't check"
    }
    val (tint, soft) = when (state) { "on" -> c.accent to c.accentSoft; "off" -> c.warn to c.warnSoft; else -> c.muted to c.mutedSoft }
    val endpoint = d.optString("endpoint")
    val last = when (d.optString("last")) { "on" -> "Was using it"; "off" -> "Wasn't using it"; else -> null }
        ?.let { "$it, ${seen(l.ctx, d.optLong("lastAt") / 1000)}" }
    val at = clock(l.ctx, d.optLong("at"))
    val ms = d.optInt("ms", -1)
    if (l.small) {
        Row(GlanceModifier.fillMaxWidth()) {
            Orb(icon, if (l.h >= 110) 42 else 30, tint, soft)
            Spacer(GlanceModifier.defaultWeight())
            Row(GlanceModifier.height(HEADER_DP.dp), verticalAlignment = Alignment.CenterVertically) { WidgetPill(if (l.refreshing) "…" else at, c); RefreshButton(l.kind, c) }
        }
        Spacer(GlanceModifier.defaultWeight())
        T(title, c.text, 14, bold = true)
        T(
            when (state) {
                "on" -> listOf(endpoint, d.optString("profile")).filter { it.isNotBlank() }.joinToString(" · ").ifBlank { "Another account's endpoint" }
                "off" -> "Tap to set it up"
                else -> last ?: "You may be offline"
            }, c.muted, 12,
        )
        if (state == "on" && l.h >= 110) T(listOfNotNull("$ms ms".takeIf { ms >= 0 }, protocol(d.optString("protocol")).ifBlank { null }).joinToString(" · "), c.accent, 12, bold = true)
        return
    }
    Title(l, "Connection", at)
    Row(GlanceModifier.fillMaxWidth().defaultWeight(), verticalAlignment = Alignment.CenterVertically) {
        // The protocol goes under the title where there's room, so the latency's line isn't cut short.
        val under = protocol(d.optString("protocol")).takeIf { state == "on" && l.body >= 104 }.orEmpty()
        Column(GlanceModifier.width(if (state == "on") 112.dp else 128.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Orb(icon, if (l.body >= 180) 76 else if (l.body >= 84) 56 else 30, tint, soft)
            Spacer(GlanceModifier.height(if (l.body >= 84) 7.dp else 2.dp))
            T(title, c.text, 13, bold = true, align = TextAlign.Center)
            if (under.isNotEmpty()) T(under, c.muted, 12, align = TextAlign.Center)
        }
        Spacer(GlanceModifier.width(12.dp))
        Column(GlanceModifier.defaultWeight()) {
            when (state) {
                "on" -> {
                    val rows = listOf(
                        Triple(Solar.Devices, "Endpoint", endpoint.ifBlank { "Not in this account" }),
                        Triple(Solar.Stopwatch, "Latency", listOfNotNull("$ms ms".takeIf { ms >= 0 }, protocol(d.optString("protocol")).takeIf { it.isNotBlank() && under.isEmpty() }).joinToString(" · ").ifBlank { "-" }),
                        Triple(Solar.Tuning, "Profile", d.optString("profile").ifBlank { "-" }),
                        Triple(Solar.Global, d.optString("city").ifBlank { "Service" }, if (d.optBoolean("healthy", true)) "Healthy" else "Outage"),
                    )
                    // Roomier lines on a taller widget.
                    val line = (l.body / 4 * 0.85f).coerceIn(21f, 34f)
                    rows.take((l.body / line).toInt().coerceIn(1, 4)).forEach { (i, k, v) ->
                        Row(GlanceModifier.fillMaxWidth().height(line.dp), verticalAlignment = Alignment.CenterVertically) {
                            Glyph(i, 15, if (v == "Outage") c.warn else c.muted)
                            T("  $k ", c.muted, 12)
                            T(v, if (v == "Outage") c.warn else c.text, 12, bold = true, modifier = GlanceModifier.defaultWeight(), align = TextAlign.End)
                        }
                    }
                }
                "off" -> {
                    T("This device uses another DNS, so your filters don't apply here.", c.muted, 12, lines = 3)
                    Spacer(GlanceModifier.height(6.dp))
                    T("Tap to set it up", c.warn, 13, bold = true)
                }
                else -> {
                    T("You may be offline.", c.muted, 12, lines = 2)
                    last?.let { T(it, c.muted, 12, lines = 2) }
                }
            }
        }
    }
}

// ---------- Latency ----------

@Composable
private fun ColumnScope.Latency(l: Look, d: JSONObject) {
    val c = l.c
    // The last day, as many as a line this small can show.
    val values = remember(d) { LatencyLog.decode(d.optString("log")).map { it.second }.takeLast(36) }
    val at = d.optLong("at")
    // A median of one or two readings says nothing yet.
    val usual = if (values.size >= 3) "${median(values)} ms" else null
    Title(l, "Latency", clock(l.ctx, at))
    @Composable
    fun Big(size: Int) = NumberAndWord("${d.optInt("ms")}", "ms", size, c, wordSize = 14)
    if (l.small) {
        Big(if (l.h >= 110) 32 else 26)
        if (l.h >= 110) LatencyChart(l, values, l.w, l.h - HEADER_DP - 40 - 18 - 8, GlanceModifier.fillMaxWidth().defaultWeight().padding(vertical = 4.dp)) else Spacer(GlanceModifier.defaultWeight())
        T(usual?.let { "Usually $it" } ?: "Collecting readings", c.muted, 12)
        return
    }
    val left = 118f
    Row(GlanceModifier.fillMaxWidth().defaultWeight()) {
        Column(GlanceModifier.width(left.dp).fillMaxHeight()) {
            Spacer(GlanceModifier.defaultWeight())
            Big(34)
            val facts = listOfNotNull(
                usual?.let { "Usually" to it }, usual?.let { "Range" to "${values.min()}–${values.max()} ms" }, d.optString("city").ifBlank { null }?.let { "From" to it },
            )
            if (usual == null) T("Collecting readings", c.muted, 12)
            facts.take(((l.body - 44) / 17).toInt().coerceIn(0, 3)).forEach { (k, v) ->
                Row(GlanceModifier.fillMaxWidth().height(17.dp)) { T("$k ", c.muted, 12); T(v, c.text, 12, bold = true, modifier = GlanceModifier.defaultWeight(), align = TextAlign.End) }
            }
        }
        Spacer(GlanceModifier.width(14.dp))
        Column(GlanceModifier.defaultWeight().fillMaxHeight()) {
            LatencyChart(l, values, l.w - left - 14, l.body - AXIS_DP - 8, GlanceModifier.fillMaxWidth().defaultWeight().padding(vertical = 4.dp))
            Row(GlanceModifier.fillMaxWidth().height(AXIS_DP.dp)) {
                T(if (values.size > 1) "Last ${values.size} checks" else "", c.muted, 10, modifier = GlanceModifier.defaultWeight())
                T("Now", c.muted, 10)
            }
        }
    }
}

@Composable
private fun LatencyChart(l: Look, checks: List<Int>, w: Float, h: Float, modifier: GlanceModifier) {
    val wd = w.coerceAtLeast(40f)
    val hd = h.coerceAtLeast(16f)
    val px = minOf(l.ctx.resources.displayMetrics.density, 900f / wd, 900f / hd)
    val line = l.c.now(l.ctx) { it.accent }
    val muted = l.c.now(l.ctx) { it.muted }
    val bmp = remember(checks, wd, hd, line) { latencyBitmap(checks, line, muted, (wd * px).toInt(), (hd * px).toInt(), 2f * px) }
    Image(ImageProvider(bmp), "Latency of the last checks", modifier, contentScale = ContentScale.FillBounds)
}

// ---------- Pause ----------

@Composable
private fun ColumnScope.Pause(l: Look, d: JSONObject) {
    val c = l.c
    val until = d.optLong("until")
    val left = until * 1000 - System.currentTimeMillis()
    val paused = left > 0
    val name = d.optString("name")
    // The status doubles as the refresh button, which these buttons leave no room for.
    Row(GlanceModifier.fillMaxWidth().height(HEADER_DP.dp), verticalAlignment = Alignment.CenterVertically) {
        LogoTile(c)
        T("  $name", c.text, 13, bold = true, modifier = GlanceModifier.defaultWeight())
        Row(GlanceModifier.clickable(refreshAction(l.kind)), verticalAlignment = Alignment.CenterVertically) {
            if (!l.small) T(if (l.refreshing) "…  " else if (paused) "Paused  " else "Filtering  ", if (paused) c.warn else c.accent, 12, bold = true)
            Glyph(if (paused) Solar.PauseCircle else Solar.ShieldCheck, 18, if (paused) c.warn else c.accent)
        }
    }
    if (paused) {
        val size = if (l.body >= 84) 34f else if (l.body >= 64) 24f else 19f
        if (l.small) {
            Spacer(GlanceModifier.defaultWeight())
            Countdown(l, left, size)
            if (l.body >= 100) T(l.error ?: "Back at ${clock(l.ctx, until * 1000)}", c.muted, 12)
            Spacer(GlanceModifier.height(if (l.body >= 64) 6.dp else 2.dp))
            PauseButton(l, "Resume now", 0, GlanceModifier.fillMaxWidth(), if (l.body >= 100) 38 else 28)
        } else Row(GlanceModifier.fillMaxWidth().defaultWeight(), verticalAlignment = Alignment.CenterVertically) {
            Column(GlanceModifier.defaultWeight()) {
                Countdown(l, left, size)
                T(l.error ?: "Filtering is back at ${clock(l.ctx, until * 1000)}", c.muted, 12, lines = 2)
            }
            Spacer(GlanceModifier.width(10.dp))
            PauseButton(l, "Resume now", 0, GlanceModifier.width(124.dp), 44)
        }
        return
    }
    Spacer(GlanceModifier.defaultWeight())
    // An error (say, the profile is locked) takes the label's place.
    val label = l.error ?: if (l.armed > 0) "Tap again to pause for everyone on it" else if (l.small) "Pause filtering" else "Pause filtering for"
    if (l.body >= 64) { T(label, if (l.error != null || l.armed > 0) c.warn else c.muted, 12, lines = if (l.body >= 100) 2 else 1); Spacer(GlanceModifier.height(6.dp)) }
    if (l.small && l.body >= 96) {
        PauseButton(l, "15 min", 15, GlanceModifier.fillMaxWidth(), 34)
        Spacer(GlanceModifier.height(6.dp))
        Row(GlanceModifier.fillMaxWidth()) {
            PauseButton(l, "5 min", 5, GlanceModifier.defaultWeight(), 32)
            Spacer(GlanceModifier.width(6.dp))
            PauseButton(l, "1 h", 60, GlanceModifier.defaultWeight(), 32)
        }
    } else Row(GlanceModifier.fillMaxWidth()) {
        // Bigger buttons rather than empty space on a taller widget.
        val tall = if (l.body >= 80) (l.body * 0.5f).toInt().coerceIn(46, 84) else 34
        PauseButton(l, if (l.small) "5m" else "5 min", 5, GlanceModifier.defaultWeight(), tall)
        Spacer(GlanceModifier.width(8.dp))
        PauseButton(l, if (l.small) "15m" else "15 min", 15, GlanceModifier.defaultWeight(), tall)
        Spacer(GlanceModifier.width(8.dp))
        PauseButton(l, if (l.small) "1h" else "1 h", 60, GlanceModifier.defaultWeight(), tall)
    }
}

/** [minutes] 0 resumes. */
@Composable
private fun PauseButton(l: Look, text: String, minutes: Int, modifier: GlanceModifier, heightDp: Int) {
    val warm = minutes == 0 || l.armed == minutes
    Box(
        modifier.height(heightDp.dp).cornerRadius(14.dp).background(if (warm) l.c.warnSoft else l.c.pill)
            .clickable(actionRunCallback<PauseAction>(actionParametersOf(PauseAction.MINUTES to minutes))),
        contentAlignment = Alignment.Center,
    ) { T(if (l.refreshing) "…" else text, if (warm) l.c.warn else l.c.text, 13, bold = true) }
}

/** Android's own ticking clock, so it counts down without waking the app. */
@Composable
private fun Countdown(l: Look, leftMs: Long, size: Float) {
    val rv = RemoteViews(l.ctx.packageName, R.layout.widget_countdown).apply {
        setChronometer(R.id.countdown, SystemClock.elapsedRealtime() + leftMs, null, true)
        setTextColor(R.id.countdown, l.c.now(l.ctx) { it.text }.toArgb())
        setTextViewTextSize(R.id.countdown, TypedValue.COMPLEX_UNIT_SP, size)
    }
    AndroidRemoteViews(rv, GlanceModifier.fillMaxWidth().height((size * 1.25f).dp))
}

// ---------- Top domains ----------

@Composable
private fun ColumnScope.Top(l: Look, d: JSONObject) {
    val c = l.c
    val word = if (l.cfg.metric == "total") "blocked" else headlineWord(l.cfg)
    val rows = d.rows("rows")
    Title(l, "Top $word", l.cfg.range)
    if (l.layout == WidgetLayout.LARGE) Row(GlanceModifier.fillMaxWidth().height(42.dp), verticalAlignment = Alignment.CenterVertically) {
        NumberAndWord(compact(d.optLong("count")), "$word, ${share(d.optLong("count"), d.optLong("total"))} of all queries", 32, c)
    }
    if (rows.isEmpty()) {
        Spacer(GlanceModifier.defaultWeight())
        T("Nothing was $word in this period.", c.muted, 13, lines = 2)
        return
    }
    val room = l.body - (if (l.layout == WidgetLayout.LARGE) 42 else 0)
    val most = rows.maxOf { it.optLong("n") }.coerceAtLeast(1)
    val color = when (l.cfg.metric) { "bypassed" -> c.drawn.bypassed; "redirected" -> c.drawn.redirected; else -> c.drawn.blocked }
    val fill = ColorProvider(if (c.drawn.mono) c.drawn.blocked.copy(alpha = 0.28f) else color.copy(alpha = 0.24f))
    Column(GlanceModifier.fillMaxWidth().defaultWeight()) {
        rows.take((room / 27).toInt().coerceIn(1, 10)).forEach { r ->
            val host = r.optString("name")
            Box(
                GlanceModifier.fillMaxWidth().height(27.dp).padding(top = 4.dp).clickable(actionStartActivity(openStats(l.ctx, l.cfg, search = host))),
                contentAlignment = Alignment.CenterStart,
            ) {
                Box(GlanceModifier.width((l.w * r.optLong("n") / most).coerceAtLeast(8f).dp).fillMaxHeight().cornerRadius(8.dp).background(fill)) {}
                Row(GlanceModifier.fillMaxSize().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    T(host, c.text, 12, modifier = GlanceModifier.defaultWeight())
                    T(" " + compact(r.optLong("n")), c.text, 12, bold = true)
                }
            }
        }
    }
}

// ---------- Categories ----------

@Composable
private fun ColumnScope.Categories(l: Look, d: JSONObject) {
    val c = l.c
    val rows = d.rows("rows")
    val total = d.optLong("total")
    val large = l.layout == WidgetLayout.LARGE
    Title(l, "Categories", l.cfg.range)
    if (rows.isEmpty()) {
        Spacer(GlanceModifier.defaultWeight())
        T("No queries in this period.", c.muted, 13, lines = 2)
        return
    }
    if (large) Row(GlanceModifier.fillMaxWidth().height(42.dp), verticalAlignment = Alignment.CenterVertically) {
        NumberAndWord(compact(total), "queries", 32, c)
    }
    @Composable
    fun Cell(r: JSONObject, w: Float) {
        val n = r.optLong("n")
        Column(GlanceModifier.width(w.dp).height(31.dp).clickable(actionStartActivity(openStats(l.ctx, l.cfg, category = "group:${r.optString("id")}")))) {
            Spacer(GlanceModifier.height(5.dp))
            Row(GlanceModifier.fillMaxWidth()) {
                T(r.optString("name"), c.text, 12, modifier = GlanceModifier.defaultWeight())
                T(" " + share(n, total), c.text, 12, bold = true)
            }
            Spacer(GlanceModifier.height(3.dp))
            Box(GlanceModifier.fillMaxWidth().height(4.dp).cornerRadius(2.dp).background(c.pill)) {
                Box(GlanceModifier.width((w * n / total.coerceAtLeast(1)).coerceIn(4f, w).dp).fillMaxHeight().cornerRadius(2.dp).background(c.accent)) {}
            }
        }
    }
    val room = l.body - (if (large) 42 + 16 else 0)
    val fit = (room / 31).toInt().coerceIn(1, 9)
    Column(GlanceModifier.fillMaxWidth().defaultWeight()) {
        if (l.layout == WidgetLayout.MEDIUM) {
            val half = (l.w - 18) / 2
            // An even number, so no row is left half empty.
            rows.take(fit * 2).let { if (it.size > 2) it.take(it.size / 2 * 2) else it }.chunked(2).forEach { pair -> Row { Cell(pair[0], half); Spacer(GlanceModifier.width(18.dp)); pair.getOrNull(1)?.let { Cell(it, half) } } }
        } else rows.take(fit).forEach { Cell(it, l.w) }
    }
    if (large) T("A query can count in several categories.", c.muted, 11)
}

// ---------- Endpoints ----------

@Composable
private fun ColumnScope.Endpoints(l: Look, d: JSONObject) {
    val c = l.c
    val rows = d.rows("rows")
    val since = System.currentTimeMillis() / 1000 - 86_400
    val active = rows.count { it.optLong("last") > since }
    val at = clock(l.ctx, d.optLong("at"))
    Title(l, if (l.layout == WidgetLayout.LARGE) "Endpoints" else "$active of ${rows.size} active", at)
    if (rows.isEmpty()) {
        Spacer(GlanceModifier.defaultWeight())
        T("No endpoints yet.", c.muted, 13)
        return
    }
    @Composable
    fun Dot(last: Long) = if (last > since) T("●", c.accent, 10) else T("○", if (last > 0) c.warn else c.muted, 10)
    @Composable
    fun DeviceIcon(r: JSONObject) {
        val tint = if (r.optLong("last") > since) c.text else c.muted
        l.icons[r.optString("icon")]?.let { Image(ImageProvider(it), null, GlanceModifier.size(20.dp), colorFilter = ColorFilter.tint(tint)) } ?: Spacer(GlanceModifier.size(20.dp))
    }
    fun open(r: JSONObject) = actionStartActivity(openApp(l.ctx, "resolvers/${r.optString("id")}"))
    if (l.layout != WidgetLayout.LARGE) {
        val columns = if (l.small) 1 else 2
        val cell = (l.w - 14 * (columns - 1)) / columns
        Column(GlanceModifier.fillMaxWidth().defaultWeight()) {
            rows.take((l.body / 35).toInt().coerceIn(1, 9) * columns).chunked(columns).forEach { line ->
                Row(GlanceModifier.height(35.dp), verticalAlignment = Alignment.CenterVertically) {
                    line.forEachIndexed { i, r ->
                        if (i > 0) Spacer(GlanceModifier.width(14.dp))
                        Row(GlanceModifier.width(cell.dp).clickable(open(r)), verticalAlignment = Alignment.CenterVertically) {
                            DeviceIcon(r)
                            Spacer(GlanceModifier.width(8.dp))
                            Column(GlanceModifier.defaultWeight()) {
                                T(r.optString("name"), c.text, 12, bold = true)
                                Row(verticalAlignment = Alignment.CenterVertically) { Dot(r.optLong("last")); T(" " + seen(l.ctx, r.optLong("last")), c.muted, 11) }
                            }
                        }
                    }
                }
            }
        }
        return
    }
    Row(GlanceModifier.fillMaxWidth().height(40.dp), verticalAlignment = Alignment.CenterVertically) {
        NumberAndWord("$active", "of ${rows.size} active in 24 h", 32, c)
    }
    val px = minOf(l.ctx.resources.displayMetrics.density, 900f / l.w)
    val on = c.now(l.ctx) { it.accent }
    val off = c.now(l.ctx) { it.muted }.copy(alpha = 0.25f)
    val bar = remember(active, rows.size, l.w, on) { segmentsBitmap(active, rows.size, on, off, (l.w * px).toInt(), (6 * px).toInt(), 4 * px) }
    Image(ImageProvider(bar), null, GlanceModifier.fillMaxWidth().height(6.dp), contentScale = ContentScale.FillBounds)
    Spacer(GlanceModifier.height(6.dp))
    @Composable
    fun Line(r: JSONObject, modifier: GlanceModifier) = Row(modifier.height(38.dp).clickable(open(r)), verticalAlignment = Alignment.CenterVertically) {
        DeviceIcon(r)
        Spacer(GlanceModifier.width(10.dp))
        Column(GlanceModifier.defaultWeight()) {
            T(r.optString("name"), c.text, 13, bold = true)
            T(r.optString("profile").ifBlank { "No profile" }, c.muted, 11)
        }
        T(seen(l.ctx, r.optLong("last")) + "  ", c.muted, 12)
        Dot(r.optLong("last"))
    }
    // Side by side on a wide widget, so more fit without scrolling.
    val columns = if (l.w >= 460) 2 else 1
    val cell = (l.w - 24 * (columns - 1)) / columns
    val pairs = rows.chunked(columns)
    @Composable
    fun Pair(pair: List<JSONObject>) = Row(GlanceModifier.fillMaxWidth()) {
        pair.forEachIndexed { i, r -> if (i > 0) Spacer(GlanceModifier.width(24.dp)); Line(r, GlanceModifier.width(cell.dp)) }
    }
    if (l.preview) Column(GlanceModifier.fillMaxWidth().defaultWeight()) { pairs.take(((l.body - 52) / 38).toInt().coerceIn(1, 9)).forEach { Pair(it) } }
    else LazyColumn(GlanceModifier.fillMaxWidth().defaultWeight()) { items(pairs.size) { i -> Pair(pairs[i]) } }
}

// ---------- Daily digest ----------

@Composable
private fun ColumnScope.DigestBody(l: Look, d: JSONObject) {
    val c = l.c
    val lines = d.optString("lines").split('\n').filter { it.isNotBlank() }
    val day = remember(d.optString("day")) {
        runCatching { java.time.LocalDate.parse(d.optString("day")).format(java.time.format.DateTimeFormatter.ofPattern("EEE d MMM", Locale.getDefault())) }.getOrDefault("")
    }
    if (l.small) {
        Title(l, if (d.optString("day") == yesterday()) "Yesterday" else day, null)
        Spacer(GlanceModifier.defaultWeight())
        T(d.optString("mood"), c.text, 17, bold = true)
        T(lines.firstOrNull().orEmpty(), c.muted, 12, lines = ((l.body - 26) / 16).toInt().coerceIn(1, 4))
        return
    }
    Title(l, "Daily digest", day)
    val large = l.layout == WidgetLayout.LARGE
    val room = l.body - 168
    val spots = if (large && room >= 38) d.rows("rows").take((room / 38).toInt().coerceIn(1, 2)) else emptyList()
    // The most blocked domain has its own row below: no need to say it twice.
    val text = lines.filterNot { line -> spots.any { it.optString("detail").startsWith("Blocked most") && it.optString("title") in line } }
    if (large) Spacer(GlanceModifier.height(6.dp)) else Spacer(GlanceModifier.defaultWeight())
    T(d.optString("headline"), c.text, if (large) 17 else 15, bold = true, lines = 2)
    Spacer(GlanceModifier.height(4.dp))
    T(text.joinToString(" "), c.muted, if (l.body >= 84) 13 else 12, lines = if (large) 3 else ((l.body - 40) / 16).toInt().coerceIn(1, 4))
    Spacer(GlanceModifier.defaultWeight())
    if (!large) return
    Row(GlanceModifier.fillMaxWidth()) {
        val facts = listOfNotNull(
            Triple(compact(d.optLong("queries")), "queries", c.text),
            Triple(share(d.optLong("blocked"), d.optLong("queries")), "blocked", ColorProvider(c.drawn.blocked)),
            if (d.has("change")) d.optInt("change").let { Triple((if (it > 0) "+" else "") + "$it%", "vs usual", c.text) } else null,
        )
        facts.forEachIndexed { i, (v, k, color) ->
            if (i > 0) Spacer(GlanceModifier.width(8.dp))
            Column(GlanceModifier.defaultWeight().cornerRadius(14.dp).background(c.pill).padding(horizontal = 10.dp, vertical = 7.dp)) { T(v, color, 15, bold = true); T(k, c.muted, 11) }
        }
    }
    if (spots.isEmpty()) return
    Spacer(GlanceModifier.height(6.dp))
    Column(GlanceModifier.fillMaxWidth()) {
        spots.forEach { r ->
            val endpoint = r.optString("kind") == "endpoint"
            val go = if (endpoint) openApp(l.ctx, "resolvers/${r.optString("id")}") else openStats(l.ctx, WidgetConfig(range = "7d"), search = r.optString("id"))
            Row(GlanceModifier.fillMaxWidth().height(38.dp).clickable(actionStartActivity(go)), verticalAlignment = Alignment.CenterVertically) {
                Glyph(if (endpoint) Solar.Devices else Solar.ForbiddenCircle, 20, c.accent)
                Spacer(GlanceModifier.width(10.dp))
                Column(GlanceModifier.defaultWeight()) { T(r.optString("title"), c.text, 13, bold = true); T(r.optString("detail"), c.muted, 11) }
                Glyph(Solar.ChevronRight, 15, c.muted)
            }
        }
    }
}
