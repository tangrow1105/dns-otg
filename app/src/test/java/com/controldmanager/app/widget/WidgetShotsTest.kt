package com.controldmanager.app.widget

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Outline
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.glance.appwidget.ExperimentalGlanceRemoteViewsApi
import androidx.glance.appwidget.GlanceRemoteViews
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * Draws the real widgets at real sizes into app/build/widget-shots, to look at without a phone. Only runs in the
 * "Widget pictures" workflow (WIDGET_SHOTS set); it checks nothing by itself.
 */
@OptIn(ExperimentalGlanceRemoteViewsApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = android.app.Application::class, qualifiers = "w412dp-h915dp-xhdpi")
class WidgetShotsTest {
    private val out = File("build/widget-shots")
    // A Samsung home screen's cells, plus a tight and a short one.
    private val sizes = listOf("small" to (168 to 190), "medium" to (358 to 190), "large" to (358 to 300), "tight" to (140 to 110), "short" to (330 to 110), "wide" to (690 to 430), "square" to (294 to 209))

    @Test
    fun draw() = runBlocking {
        assumeTrue(System.getenv("WIDGET_SHOTS") != null)
        out.mkdirs()
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val cfg = WidgetConfig()
        sizes.forEach { (name, size) ->
            listOf(true, false).forEach { dark ->
                if (!dark && name != "medium") return@forEach
                val c = widgetColors(activity, cfg, dark)
                val tone = if (dark) "" else "-light"
                shot(activity, "stats-$name$tone", size) { WidgetContent(activity, cfg, SampleStats, null, false, System.currentTimeMillis(), c) }
                WidgetKind.entries.filter { it != WidgetKind.STATS }.forEach { kind ->
                    val icons = if (kind == WidgetKind.ENDPOINTS) runCatching { DeviceIcons.load(activity, sampleData(kind).rows("rows").map { it.optString("icon") }) }.getOrDefault(emptyMap()) else emptyMap()
                    fun draw(suffix: String, data: JSONObject) = runBlocking {
                        shot(activity, "${kind.name.lowercase()}$suffix-$name$tone", size) { InfoContent(activity, kind, cfg, data, null, false, System.currentTimeMillis(), c, icons, preview = true) }
                    }
                    draw("", sampleData(kind))
                    if (kind == WidgetKind.PAUSE) draw("-on", sampleData(kind).put("until", System.currentTimeMillis() / 1000 + 648))
                    if (kind == WidgetKind.LATENCY) {
                        val now = System.currentTimeMillis() / 1000
                        val patchy = listOf(58, 63, 60, 49, 47, 66, 52, 61, 62, 66).mapIndexed { i, v -> now - (if (i < 5) 60_000 - i * 1_500 else (9 - i) * 400) to v }
                        draw("-patchy", sampleData(kind).put("ms", 66).put("log", LatencyLog.encode(patchy)))
                    }
                    if (kind == WidgetKind.DIGEST) draw("-usual", sampleData(kind).put("lines", "All as usual.\nads.example.com was blocked most, 702 times.")
                        .put("rows", org.json.JSONArray().put(JSONObject("""{"kind":"domain","id":"ads.example.com","title":"ads.example.com","detail":"Blocked most, 702 times"}"""))))
                    if (kind == WidgetKind.CONNECTION) draw("-off", sampleData(kind).put("state", "off"))
                }
            }
        }
    }

    /** The pictures the launcher's widget list shows (res/drawable-nodpi and -night-nodpi), at the size each one is added. */
    @Test
    @Config(qualifiers = "w412dp-h915dp-xxxhdpi")
    fun previews() = runBlocking {
        assumeTrue(System.getenv("WIDGET_SHOTS") != null)
        File(out, "previews").mkdirs()
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val cfg = WidgetConfig()
        listOf(true, false).forEach { dark ->
            val c = widgetColors(activity, cfg, dark)
            val tone = if (dark) "night" else "day"
            listOf("small" to (170 to 180), "wide" to (350 to 180), "large" to (350 to 330)).forEach { (name, size) ->
                shot(activity, "previews/$tone-$name", size) { WidgetContent(activity, cfg, SampleStats, null, false, System.currentTimeMillis(), c) }
            }
            WidgetKind.entries.filter { it != WidgetKind.STATS }.forEach { kind ->
                val icons = if (kind == WidgetKind.ENDPOINTS) DeviceIcons.load(activity, sampleData(kind).rows("rows").map { it.optString("icon") }) else emptyMap()
                shot(activity, "previews/$tone-${kind.name.lowercase()}", 350 to if (kind == WidgetKind.ENDPOINTS) 330 else 180) {
                    InfoContent(activity, kind, cfg, sampleData(kind), null, false, System.currentTimeMillis(), c, icons, preview = true)
                }
            }
        }
    }

    /** Draws a view with its rounded corners, which plain [View.draw] leaves square. */
    private fun paint(v: View, canvas: Canvas) {
        if (v.visibility != View.VISIBLE) return
        canvas.save()
        canvas.translate(v.left.toFloat() + v.translationX, v.top.toFloat() + v.translationY)
        val outline = Outline()
        val r = Rect()
        if (v.clipToOutline) v.outlineProvider?.getOutline(v, outline)
        if (v.clipToOutline && outline.getRect(r) && outline.radius > 0) canvas.clipPath(Path().apply { addRoundRect(RectF(r), outline.radius, outline.radius, Path.Direction.CW) })
        if (v is ViewGroup) {
            v.background?.let { it.setBounds(0, 0, v.width, v.height); it.draw(canvas) }
            for (i in 0 until v.childCount) paint(v.getChildAt(i), canvas)
        } else v.draw(canvas)
        canvas.restore()
    }

    private suspend fun shot(activity: Activity, name: String, size: Pair<Int, Int>, content: @Composable () -> Unit) {
        val views = GlanceRemoteViews().compose(activity, DpSize(size.first.dp, size.second.dp)) { content() }.remoteViews
        val px = activity.resources.displayMetrics.density
        val w = (size.first * px).toInt()
        val h = (size.second * px).toInt()
        val box = FrameLayout(activity)
        activity.setContentView(box, FrameLayout.LayoutParams(w, h))
        box.addView(views.apply(activity, box), FrameLayout.LayoutParams(w, h))
        box.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
        box.layout(0, 0, w, h)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.clipPath(Path().apply { addRoundRect(0f, 0f, w.toFloat(), h.toFloat(), 22 * px, 22 * px, Path.Direction.CW) })
        paint(box, canvas)
        File(out, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
