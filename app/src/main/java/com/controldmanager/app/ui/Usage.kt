package com.controldmanager.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.controldmanager.app.api.Do
import com.controldmanager.app.api.SeriesPoint
import com.controldmanager.app.api.Session
import com.controldmanager.app.api.StatScope
import com.controldmanager.app.api.TimeRange
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/** What happened to a period's queries. [total] also counts failed ones, so the three can add up to a little less. */
internal data class ActionUse(val total: Long, val blocked: Long, val bypassed: Long, val redirected: Long) {
    companion object {
        fun of(series: List<SeriesPoint>): ActionUse {
            fun sum(vararg actions: Int) = series.sumOf { p -> actions.sumOf { p.counts[it] ?: 0L } }
            return ActionUse(series.sumOf { it.counts.values.sum() }, sum(Do.BLOCK), sum(Do.BYPASS), sum(Do.SPOOF, Do.REDIRECT))
        }
    }
}

/** How much busier (or quieter, negative) [now] is than [before], in percent; null when there's nothing to compare with. */
internal fun changePct(now: Long, before: Long): Int? = if (before <= 0) null else Math.round((now - before) * 100.0 / before).toInt()

internal const val DAY_SEC = 86_400L

/** The last 24 hours of each profile, one small request each and a few at a time. Profiles that fail are left out. */
internal suspend fun loadProfileUse(session: Session, profileIds: List<String>): Map<String, ActionUse> = coroutineScope {
    val region = session.analyticsRegion(null)
    val range = TimeRange("24h", DAY_SEC)
    val gate = Semaphore(4)
    profileIds.map { id ->
        async {
            gate.withPermit {
                try {
                    id to ActionUse.of(session.api.statSeries(region, range, StatScope(profileId = id), buckets = 24))
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (_: Exception) {
                    null
                }
            }
        }
    }.awaitAll().filterNotNull().toMap()
}

/** Blocked, bypassed and redirected as one bar split by share, with each share named underneath. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ActionSplit(use: ActionUse, modifier: Modifier = Modifier) {
    val parts = listOf(
        Triple(use.blocked, StatBlocked, "blocked"), Triple(use.bypassed, StatBypassed, "bypassed"), Triple(use.redirected, StatRedirected, "redirected"),
    ).filter { it.first > 0 }
    if (parts.isEmpty()) return
    val sum = parts.sumOf { it.first }.toFloat()
    Column(modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().height(6.dp), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            // A tiny share still gets a visible sliver.
            parts.forEach { (n, color, _) -> Box(Modifier.weight((n / sum).coerceAtLeast(0.02f)).fillMaxHeight().clip(CdPill).background(color)) }
        }
        Spacer(Modifier.height(8.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            parts.forEach { (n, color, label) ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(7.dp).clip(CircleShape).background(color))
                    Spacer(Modifier.width(5.dp))
                    Text(sharePct(n.toFloat() / use.total.coerceAtLeast(1)), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = Palette.Text)
                    Text(" $label", style = MaterialTheme.typography.labelMedium, color = Palette.Muted)
                }
            }
        }
    }
}

/** Home's small chart: the three actions as soft lines, without axes. Details are a tap away in Analytics. */
@Composable
internal fun MiniChart(all: List<SeriesPoint>, modifier: Modifier = Modifier) {
    // The newest hour has only just begun, so it would look like everything stopped.
    val points = if (all.size < 6) all else all.dropLast(1)
    val lines = remember(points) {
        listOf(
            points.map { (it.counts[Do.REDIRECT] ?: 0L) + (it.counts[Do.SPOOF] ?: 0L) },
            points.map { it.counts[Do.BYPASS] ?: 0L },
            points.map { it.counts[Do.BLOCK] ?: 0L },
        )
    }
    val colors = listOf(StatRedirected, StatBypassed, StatBlocked)
    Canvas(modifier) {
        if (points.size < 2) return@Canvas
        val stroke = 2.dp.toPx()
        val top = lines.maxOf { it.max() }.coerceAtLeast(1L).toFloat()
        val xs = FloatArray(points.size) { stroke + it * (size.width - 2 * stroke) / (points.size - 1) }
        lines.forEachIndexed { i, values ->
            // An action with nothing in the period would only draw a line along the bottom.
            if (values.max() < top * 0.02f) return@forEachIndexed
            val color: Color = colors[i]
            val path = Path()
            smoothLine(xs, FloatArray(values.size) { size.height - stroke - values[it] / top * (size.height - 2 * stroke) }, path::moveTo, path::cubicTo)
            val area = Path().apply { addPath(path); lineTo(xs.last(), size.height); lineTo(xs.first(), size.height); close() }
            drawPath(area, Brush.verticalGradient(listOf(color.copy(alpha = 0.24f), color.copy(alpha = 0f))))
            drawPath(path, color, style = Stroke(stroke, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
    }
}

/** This device's latency over the last day, in the accent colour, with gaps where nothing was measured. */
@Composable
internal fun LatencyLine(log: List<Pair<Long, Int>>, modifier: Modifier = Modifier) {
    val color = Palette.Teal
    Canvas(modifier) {
        val stroke = 2.dp.toPx()
        val now = System.currentTimeMillis() / 1000
        val lo = log.minOf { it.second } * 0.8f
        val hi = (log.maxOf { it.second } * 1.05f).coerceAtLeast(lo + 10)
        fun x(sec: Long) = stroke + (1 - (now - sec) / DAY_SEC.toFloat()).coerceIn(0f, 1f) * (size.width - 2 * stroke)
        fun y(ms: Int) = size.height - stroke - (ms - lo) / (hi - lo) * (size.height - 2 * stroke)
        com.controldmanager.app.widget.latencyRuns(log).filter { it.size > 1 }.forEach { run ->
            val path = Path()
            smoothLine(FloatArray(run.size) { x(run[it].first) }, FloatArray(run.size) { y(run[it].second) }, path::moveTo, path::cubicTo)
            val area = Path().apply { addPath(path); lineTo(x(run.last().first), size.height); lineTo(x(run.first().first), size.height); close() }
            drawPath(area, Brush.verticalGradient(listOf(color.copy(alpha = 0.24f), color.copy(alpha = 0f))))
            drawPath(path, color, style = Stroke(stroke, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
    }
}
