package com.controldmanager.app.widget

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.widget.FrameLayout
import android.widget.RemoteViews
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.VectorPath
import androidx.compose.ui.graphics.vector.toPath
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.glance.appwidget.ExperimentalGlanceRemoteViewsApi
import androidx.glance.appwidget.GlanceRemoteViews
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.allowHardware
import coil3.toBitmap
import com.controldmanager.app.ui.deviceIconAsset
import com.controldmanager.app.ui.smoothLine
import org.json.JSONObject

// ---------- Icons as pictures (widgets can't draw vectors made in code) ----------

private val iconCache = java.util.concurrent.ConcurrentHashMap<String, Bitmap>()
private const val ICON_PX = 96

/** A Solar icon as a mask in its two tones, coloured where it's shown. */
internal fun iconBitmap(icon: ImageVector): Bitmap = iconCache.getOrPut(icon.name) {
    val bmp = Bitmap.createBitmap(ICON_PX, ICON_PX, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bmp).apply { scale(ICON_PX / icon.viewportWidth, ICON_PX / icon.viewportHeight) }
    icon.root.forEach { node ->
        if (node !is VectorPath) return@forEach
        val path = node.pathData.toPath().asAndroidPath().apply { fillType = if (node.pathFillType == PathFillType.EvenOdd) Path.FillType.EVEN_ODD else Path.FillType.WINDING }
        if (node.fill != null) canvas.drawPath(path, Paint(Paint.ANTI_ALIAS_FLAG).apply { alpha = (node.fillAlpha * 255).toInt() })
        if (node.stroke != null) canvas.drawPath(path, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; strokeWidth = node.strokeLineWidth; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND; alpha = (node.strokeAlpha * 255).toInt()
        })
    }
    bmp
}

/** The endpoints' own icons (Android, a router, a TV…), as in the Endpoints tab. */
internal object DeviceIcons {
    @Volatile
    var ready: Map<String, Bitmap> = emptyMap()
        private set

    suspend fun load(ctx: Context, icons: List<String>): Map<String, Bitmap> {
        val more = icons.distinct().filter { it !in ready }.mapNotNull { icon ->
            val request = ImageRequest.Builder(ctx).data("file:///android_asset/device_icons/${deviceIconAsset(icon)}.svg").size(72).allowHardware(false).build()
            SingletonImageLoader.get(ctx).execute(request).image?.toBitmap()?.let { icon to it }
        }
        if (more.isNotEmpty()) ready = ready + more
        return ready
    }
}

// ---------- Charts ----------

/** The day's readings with the usual value dashed; where nothing was measured for a while (the phone asleep), a faint line joins them. */
internal fun latencyBitmap(log: List<Pair<Long, Int>>, nowSec: Long, color: Color, muted: Color, w: Int, h: Int, stroke: Float): Bitmap {
    val bmp = Bitmap.createBitmap(w.coerceAtLeast(1), h.coerceAtLeast(1), Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bmp)
    if (log.isEmpty()) return bmp
    val dot = stroke * 1.8f
    // At least 40 ms from bottom to top, so a few ms up or down stay a ripple.
    val mid = (log.minOf { it.second } + log.maxOf { it.second }) / 2f
    val half = ((log.maxOf { it.second } - log.minOf { it.second }) * 0.56f).coerceAtLeast(20f)
    val lo = mid - half
    val hi = mid + half
    fun x(sec: Long) = (1 - (nowSec - sec) / 86_400f).coerceIn(0f, 1f) * (w - 2 * dot) + dot
    fun y(ms: Int) = h - dot - (ms - lo) / (hi - lo) * (h - 2 * dot)
    if (log.size >= 3) median(log.map { it.second }).let { m ->
        canvas.drawLine(0f, y(m), w.toFloat(), y(m), Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = muted.copy(alpha = 0.6f).toArgb(); strokeWidth = stroke / 2; pathEffect = DashPathEffect(floatArrayOf(stroke * 1.6f, stroke * 2f), 0f)
        })
    }
    val runs = latencyRuns(log)
    runs.zipWithNext { a, b ->
        canvas.drawLine(x(a.last().first), y(a.last().second), x(b.first().first), y(b.first().second), Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color.copy(alpha = 0.4f).toArgb(); strokeWidth = stroke * 0.8f; strokeCap = Paint.Cap.ROUND
        })
    }
    runs.forEach { run ->
        if (run.size == 1) { canvas.drawCircle(x(run[0].first), y(run[0].second), stroke * 0.8f, Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color.toArgb() }); return@forEach }
        val path = Path()
        smoothLine(FloatArray(run.size) { x(run[it].first) }, FloatArray(run.size) { y(run[it].second) }, path::moveTo, path::cubicTo)
        val area = Path(path).apply { lineTo(x(run.last().first), h.toFloat()); lineTo(x(run.first().first), h.toFloat()); close() }
        canvas.drawPath(area, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(0f, 0f, 0f, h.toFloat(), color.copy(alpha = 0.28f).toArgb(), color.copy(alpha = 0f).toArgb(), Shader.TileMode.CLAMP)
        })
        canvas.drawPath(path, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color.toArgb(); style = Paint.Style.STROKE; strokeWidth = stroke; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
        })
    }
    log.last().let { canvas.drawCircle(x(it.first), y(it.second), dot, Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color.toArgb() }) }
    return bmp
}

/** Splits the readings where more than two hours are missing. */
internal fun latencyRuns(log: List<Pair<Long, Int>>): List<List<Pair<Long, Int>>> {
    val runs = mutableListOf<MutableList<Pair<Long, Int>>>()
    log.forEach { p -> if (runs.isEmpty() || p.first - runs.last().last().first > 7_200) runs += mutableListOf(p) else runs.last() += p }
    return runs
}

/** One block per endpoint, lit for the active ones; a plain split bar when there are too many to tell apart. */
internal fun segmentsBitmap(on: Int, total: Int, lit: Color, dim: Color, w: Int, h: Int, gap: Float): Bitmap {
    val bmp = Bitmap.createBitmap(w.coerceAtLeast(1), h.coerceAtLeast(1), Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bmp)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    val n = total.coerceIn(1, 24)
    val litN = if (total <= 24) on else Math.round(on * 24f / total)
    val one = (w - gap * (n - 1)) / n
    repeat(n) { i ->
        paint.color = (if (i < litN) lit else dim).toArgb()
        val x = i * (one + gap)
        canvas.drawRoundRect(x, 0f, x + one, h.toFloat(), h / 2f, h / 2f, paint)
    }
    return bmp
}

// ---------- Previews in the app ----------

/** The widget itself (the same views a launcher shows), shrunk to fit; taps don't reach its buttons. */
@Composable
internal fun InfoPreview(kind: WidgetKind, cfg: WidgetConfig, data: JSONObject, w: Int, h: Int, dark: Boolean, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    ViewsPreview(w, h, modifier, kind, cfg, data, dark) {
        val icons = if (kind == WidgetKind.ENDPOINTS) DeviceIcons.load(ctx, data.rows("rows").map { it.optString("icon") }) else emptyMap()
        return@ViewsPreview { InfoContent(ctx, kind, cfg, data, null, false, System.currentTimeMillis(), widgetColors(ctx, cfg, dark), icons, preview = true) }
    }
}

@Composable
internal fun StatsPreview(cfg: WidgetConfig, stats: WidgetStats, w: Int, h: Int, dark: Boolean, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    ViewsPreview(w, h, modifier, cfg, stats, dark) {
        return@ViewsPreview { WidgetContent(ctx, cfg, stats, null, false, System.currentTimeMillis(), widgetColors(ctx, cfg, dark)) }
    }
}

/** [content] prepares what the widget needs and gives back the widget; run again when a key changes. */
@OptIn(ExperimentalGlanceRemoteViewsApi::class)
@Composable
private fun ViewsPreview(w: Int, h: Int, modifier: Modifier, vararg keys: Any?, content: suspend () -> @Composable () -> Unit) {
    val ctx = LocalContext.current
    val views by produceState<RemoteViews?>(null, w, h, *keys) {
        value = runCatching { content().let { widget -> GlanceRemoteViews().compose(ctx, DpSize(w.dp, h.dp)) { widget() }.remoteViews } }
            .onFailure { if (it is kotlinx.coroutines.CancellationException) throw it }.getOrNull()
    }
    BoxWithConstraints(modifier, contentAlignment = Alignment.Center) {
        val scale = minOf(1f, maxWidth / w.dp, maxHeight / h.dp)
        Box(Modifier.size(w.dp * scale, h.dp * scale), contentAlignment = Alignment.Center) {
            AndroidView(
                factory = { FrameLayout(it) },
                update = { box ->
                    if (box.tag !== views) {
                        box.tag = views
                        box.removeAllViews()
                        views?.let { v -> runCatching { box.addView(v.apply(box.context, box)) } }
                    }
                },
                modifier = Modifier.requiredSize(w.dp, h.dp).graphicsLayer { scaleX = scale; scaleY = scale },
            )
            Box(Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures { } })
        }
    }
}

/** Made-up numbers for the previews, until a widget has its own. */
internal fun sampleData(kind: WidgetKind): JSONObject {
    val now = System.currentTimeMillis()
    val sec = now / 1000
    fun rows(vararg r: String) = r.joinToString(",", "[", "]")
    return JSONObject(
        when (kind) {
            WidgetKind.CONNECTION -> """{"state":"on","at":$now,"endpoint":"My phone","endpointId":"x","profile":"Home","ms":14,"protocol":"doh3","city":"Singapore","healthy":true}"""
            WidgetKind.LATENCY -> {
                val v = listOf(22, 20, 24, 21, 19, 18, 21, 20, 23, 26, 24, 28, 25, 27, 24, 30, 28, 44, 47, 33, 27, 25, 23, 22)
                """{"at":$now,"ms":22,"city":"Singapore","log":"${LatencyLog.encode(v.mapIndexed { i, ms -> sec - (23 - i) * 3600L to ms })}"}"""
            }
            WidgetKind.PAUSE -> """{"id":"x","name":"Home","until":0}"""
            WidgetKind.TOP -> """{"count":6972,"total":33200,"rows":${rows(
                """{"name":"ads.example.com","n":1900}""", """{"name":"telemetry.example.net","n":1200}""", """{"name":"tracker.example.org","n":877}""",
                """{"name":"metrics.example.com","n":640}""", """{"name":"pixel.example.net","n":512}""", """{"name":"beacon.example.org","n":430}""",
                """{"name":"stats.example.org","n":288}""", """{"name":"log.example.net","n":153}""",
            )}}"""
            WidgetKind.CATEGORIES -> """{"total":100,"rows":${rows(
                """{"id":"a","name":"Tech & Tools","n":61}""", """{"id":"b","name":"Advertising","n":26}""", """{"id":"c","name":"Social","n":25}""",
                """{"id":"d","name":"Streaming","n":22}""", """{"id":"e","name":"Shopping","n":9}""", """{"id":"f","name":"News","n":6}""", """{"id":"g","name":"Gaming","n":4}""",
            )}}"""
            WidgetKind.ENDPOINTS -> """{"at":$now,"rows":${rows(
                """{"id":"1","name":"My phone","profile":"Home","icon":"mobile-android","last":${sec - 60}}""",
                """{"id":"2","name":"Laptop","profile":"Work","icon":"desktop-mac","last":${sec - 240}}""",
                """{"id":"3","name":"Router","profile":"Home","icon":"router","last":${sec - 300}}""",
                """{"id":"4","name":"TV","profile":"Kids","icon":"tv-android","last":${sec - 5000}}""",
                """{"id":"5","name":"Tablet","profile":"Kids","icon":"mobile-ios","last":${sec - 3 * 86_400}}""",
                """{"id":"6","name":"Browser","profile":"Work","icon":"browser-chrome","last":${sec - 20 * 86_400}}""",
            )}}"""
            WidgetKind.DIGEST -> """{"day":"${yesterday()}","mood":"A busy day","headline":"A busy day: 18,420 queries, 2,950 blocked.","lines":"Tablet made about twice as many queries as usual.\n3 new domains got blocked, including ads.example.net.","queries":18420,"blocked":2950,"change":30,"rows":${rows(
                """{"kind":"endpoint","id":"5","title":"Tablet","detail":"4,200 queries, usually 2,100"}""", """{"kind":"domain","id":"ads.example.net","title":"ads.example.net","detail":"New, blocked 212 times"}""",
            )}}"""
            WidgetKind.STATS -> "{}"
        },
    )
}
