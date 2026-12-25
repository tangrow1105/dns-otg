package com.controldmanager.app.widget

import android.content.Context
import com.controldmanager.app.api.Do
import com.controldmanager.app.api.StatScope
import com.controldmanager.app.api.TimeRange
import com.controldmanager.app.ui.loadCategoryStats
import com.controldmanager.app.ui.loadStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/*
 * What each widget shows, loaded and kept as JSON in the widget's own state. [before] is what it showed until now.
 */

/** runCatching that lets a cancelled load stop. */
private inline fun <T> soft(block: () -> T): T? = try { block() } catch (e: CancellationException) { throw e } catch (_: Exception) { null }

internal fun JSONObject.rows(key: String): List<JSONObject> = optJSONArray(key)?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) } }.orEmpty()

private fun <T> List<T>.toJson(row: (T) -> JSONObject) = JSONArray().also { a -> forEach { a.put(row(it)) } }

/** Latency readings of the last day, taken whenever a widget or Home checks: Control D only tells the current one. */
internal object LatencyLog {
    private const val DAY_SEC = 86_400L
    /** Home checks every minute while it's open; one reading in this time is plenty. */
    private const val EVERY_SEC = 300L

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("dnsotg_latency", Context.MODE_PRIVATE)

    @Synchronized
    fun record(ctx: Context, ms: Int, always: Boolean = false, nowSec: Long = System.currentTimeMillis() / 1000) {
        prefs(ctx).edit().putString("log", encode(add(decode(prefs(ctx).getString("log", null)), nowSec, ms, always))).apply()
    }

    fun read(ctx: Context): List<Pair<Long, Int>> = decode(prefs(ctx).getString("log", null))

    /** [always] keeps it beside one from the last few minutes, for the first readings on a new device. */
    fun add(log: List<Pair<Long, Int>>, nowSec: Long, ms: Int, always: Boolean = false): List<Pair<Long, Int>> {
        // Future times are from before a clock change.
        val kept = log.filter { it.first in (nowSec - DAY_SEC)..nowSec }
        val last = kept.lastOrNull()
        return (if (!always && last != null && nowSec - last.first < EVERY_SEC && kept.size > 1) kept.dropLast(1) + (last.first to ms) else kept + (nowSec to ms))
    }

    fun encode(log: List<Pair<Long, Int>>) = log.joinToString(",") { "${it.first}:${it.second}" }
    fun decode(s: String?) = s.orEmpty().split(',').mapNotNull { p ->
        val (t, ms) = p.split(':').takeIf { it.size == 2 } ?: return@mapNotNull null
        (t.toLongOrNull() ?: return@mapNotNull null) to (ms.toIntOrNull() ?: return@mapNotNull null)
    }
}

/** For Home, which checks the same thing. */
internal fun recordLatency(ctx: Context, ms: Int, always: Boolean = false) = LatencyLog.record(ctx, ms, always)

internal fun latencyReadings(ctx: Context) = LatencyLog.read(ctx)

internal fun median(values: List<Int>): Int = values.sorted().let { if (it.isEmpty()) 0 else (it[(it.size - 1) / 2] + it[it.size / 2]) / 2 }

/** The same check as Home: "on", "off", or "unknown" with the last answer when there was no way to tell. */
internal suspend fun loadConnection(ctx: Context, before: JSONObject?): JSONObject {
    val a = widgetAccount(ctx)
    val now = System.currentTimeMillis()
    val dns = soft { loadStatus().dns } ?: return JSONObject().put("state", "unknown").put("at", now).also { o ->
        val answered = before?.takeIf { it.optString("state") != "unknown" }
        o.put("last", answered?.optString("state") ?: before?.optString("last").orEmpty())
        o.put("lastAt", answered?.optLong("at") ?: before?.optLong("lastAt") ?: 0L)
        o.put("endpoint", before?.optString("endpoint").orEmpty())
    }
    dns.latencyMs?.let { LatencyLog.record(ctx, it) }
    val devices = a.api.devices()
    val uid = dns.resolver ?: a.session.currentEndpointId(ctx, devices)
    val endpoint = devices.firstOrNull { it.pk == uid || (uid != null && it.resolvers?.uid == uid) }
    val pop = soft { a.api.network() }?.let { n -> n.locations.firstOrNull { it.code == n.currentPop } }
    return JSONObject().put("state", if (uid != null) "on" else "off").put("at", now)
        .put("endpoint", endpoint?.name.orEmpty()).put("endpointId", endpoint?.pk.orEmpty()).put("profile", endpoint?.profile?.name.orEmpty())
        .put("ms", dns.latencyMs ?: -1).put("protocol", dns.protocol.orEmpty())
        .put("city", pop?.city.orEmpty()).put("healthy", pop?.healthy != false)
}

internal suspend fun loadLatency(ctx: Context): JSONObject {
    val a = widgetAccount(ctx)
    val ms = loadStatus().dns.latencyMs ?: throw java.io.IOException("No latency reading")
    LatencyLog.record(ctx, ms)
    val pop = soft { a.api.network() }?.let { n -> n.locations.firstOrNull { it.code == n.currentPop } }
    return JSONObject().put("at", System.currentTimeMillis()).put("ms", ms).put("city", pop?.city.orEmpty()).put("log", LatencyLog.encode(LatencyLog.read(ctx)))
}

/** The chosen profile, else the one this phone uses, else the first; once picked it stays the same. */
internal suspend fun loadPause(ctx: Context, cfg: WidgetConfig, before: JSONObject?): JSONObject {
    val a = widgetAccount(ctx)
    val profiles = a.api.profiles()
    val wanted = cfg.profileId ?: before?.optString("id")?.ifBlank { null } ?: soft {
        a.api.devices().let { d -> val id = a.session.currentEndpointId(ctx, d); d.firstOrNull { it.pk == id }?.profile?.pk }
    }
    val p = profiles.firstOrNull { it.pk == wanted } ?: (if (cfg.profileId != null) null else profiles.firstOrNull())
        ?: throw java.io.IOException("Profile not found")
    // Paused from the dashboard or another phone: the widget should still notice when it ends.
    if (p.isPaused) wakeAt(ctx, p.disabledUntil)
    return JSONObject().put("id", p.pk).put("name", p.name).put("until", p.disabledUntil)
}

internal fun metricActions(metric: String) = when (metric) { "bypassed" -> listOf(Do.BYPASS); "redirected" -> listOf(Do.SPOOF, Do.REDIRECT); else -> listOf(Do.BLOCK) }

internal suspend fun loadTop(ctx: Context, cfg: WidgetConfig): JSONObject = coroutineScope {
    val a = widgetAccount(ctx)
    val range = TimeRange(cfg.range, cfg.rangeSeconds)
    val totals = async { loadStats(ctx, cfg) }
    val top = a.api.statBy(a.region, range, StatScope(cfg.endpointId, cfg.profileId, actions = metricActions(cfg.metric)), "question", limit = 12)
    val t = totals.await()
    JSONObject().put("count", metricCount(cfg, t)).put("total", t.total)
        .put("rows", top.filter { it.count > 0 && it.value.isNotBlank() }.toJson { JSONObject().put("name", it.value).put("n", it.count) })
}

internal suspend fun loadCategories(ctx: Context, cfg: WidgetConfig): JSONObject {
    val a = widgetAccount(ctx)
    val s = loadCategoryStats(a.api, a.region, TimeRange(cfg.range, cfg.rangeSeconds), StatScope(cfg.endpointId, cfg.profileId))
    val rows = s.tax.groups.map { it to (s.groupCounts[it.id] ?: 0L) }.filter { it.second > 0 }.sortedByDescending { it.second }
    return JSONObject().put("total", s.total).put("rows", rows.toJson { (g, n) -> JSONObject().put("id", g.id).put("name", g.name).put("n", n) })
}

/** Active ones first (latest on top), then the quiet ones, then those that never made a query. */
internal suspend fun loadEndpoints(ctx: Context): JSONObject {
    val a = widgetAccount(ctx)
    val devices = a.session.devicesWithActivity(a.region)
    if (devices.isNotEmpty() && devices.none { it.activityLoaded }) throw java.io.IOException("No activity")
    return JSONObject().put("at", System.currentTimeMillis()).put(
        "rows",
        devices.sortedWith(compareByDescending<com.controldmanager.app.api.Device> { it.lastActivity }.thenBy { it.name.lowercase() }).toJson {
            JSONObject().put("id", it.pk).put("name", it.name).put("profile", it.profile?.name.orEmpty()).put("icon", it.icon).put("last", it.lastActivity)
        },
    )
}

internal fun yesterday(): String = LocalDate.now().minusDays(1).toString()

/** Yesterday (this phone's day), against the seven days before it. */
internal suspend fun loadDigest(ctx: Context): JSONObject = coroutineScope {
    val a = widgetAccount(ctx)
    val zone = ZoneId.systemDefault()
    val today = LocalDate.now()
    val end = today.atStartOfDay(zone).toInstant().toEpochMilli()
    val start = today.minusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
    val day = TimeRange("day", (end - start) / 1000, end = end)
    val week = TimeRange("week", 7 * 86_400L, end = start)
    val blocked = StatScope(actions = listOf(Do.BLOCK))
    val daySeries = async { a.api.statSeries(a.region, day, StatScope(), buckets = 24) }
    val weekSeries = async { a.api.statSeries(a.region, week, StatScope(), buckets = 28) }
    val names = async { a.api.devices().associate { it.pk to it.name } }
    val dayEndpoints = async { a.api.statBy(a.region, day, StatScope(), "endpointId", limit = 200) }
    val weekEndpoints = async { a.api.statBy(a.region, week, StatScope(), "endpointId", limit = 200) }
    val dayBlocked = async { a.api.statBy(a.region, day, blocked, "question", limit = 20) }
    val weekBlocked = async { a.api.statBy(a.region, week, blocked, "question", limit = 500) }

    fun sum(s: List<com.controldmanager.app.api.SeriesPoint>, action: Int? = null) = s.sumOf { p -> if (action == null) p.counts.values.sum() else p.counts[action] ?: 0L }
    val before = weekSeries.await()
    // Days with any queries, so an account that started using Analytics on Tuesday isn't averaged over a whole week.
    val days = before.filter { it.counts.values.sum() > 0 }.map { Instant.ofEpochMilli(it.epochMs).atZone(zone).toLocalDate() }.distinct().size.coerceAtMost(7)
    val enough = days >= 3 && sum(before) > 0
    val now = dayEndpoints.await().associate { it.value to it.count }
    val usual = weekEndpoints.await().associate { it.value to it.count / days.coerceAtLeast(1) }
    val known = weekBlocked.await().map { it.value }.toSet()
    val top = dayBlocked.await().filter { it.value.isNotBlank() && it.count > 0 }
    val d = writeDigest(
        DigestInput(
            queries = sum(daySeries.await()), blocked = sum(daySeries.await(), Do.BLOCK),
            usual = if (enough) sum(before) / days else null, usualBlocked = if (enough) sum(before, Do.BLOCK).toDouble() / sum(before) else null,
            endpoints = if (enough) names.await().map { (id, name) -> DigestEndpoint(id, name, now[id] ?: 0L, usual[id] ?: 0L) } else emptyList(),
            newBlocked = if (enough) top.filter { it.value !in known && it.count >= 10 }.map { it.value to it.count } else emptyList(),
            topBlocked = top.firstOrNull()?.let { it.value to it.count },
        ),
        variant = today.toEpochDay().toInt(),
    )
    JSONObject().put("day", today.minusDays(1).toString()).put("mood", d.mood).put("headline", d.headline).put("lines", d.lines.joinToString("\n"))
        .put("queries", sum(daySeries.await())).put("blocked", sum(daySeries.await(), Do.BLOCK)).also { o -> d.changePct?.let { o.put("change", it) } }
        .put("rows", d.highlights.toJson { JSONObject().put("kind", it.kind).put("id", it.id).put("title", it.title).put("detail", it.detail) })
}
