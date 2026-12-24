package com.controldmanager.app.widget

import android.content.Context
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.datastore.preferences.core.Preferences
import androidx.glance.GlanceId
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.provideContent
import androidx.glance.currentState
import androidx.glance.state.GlanceStateDefinition
import androidx.glance.state.PreferencesGlanceStateDefinition
import org.json.JSONObject

/** Every widget. [wDp] × [hDp] is the size its settings preview has before it is placed. */
enum class WidgetKind(val title: String, internal val receiver: Class<out GlanceAppWidgetReceiver>, val wDp: Int, val hDp: Int) {
    STATS("Stats", StatsWidgetWideReceiver::class.java, 330, 170),
    CONNECTION("Connection", ConnectionReceiver::class.java, 330, 170),
    PAUSE("Pause", PauseReceiver::class.java, 330, 170),
    TOP("Top domains", TopReceiver::class.java, 330, 170),
    ENDPOINTS("Endpoints", EndpointsReceiver::class.java, 330, 330),
    CATEGORIES("Categories", CategoriesReceiver::class.java, 330, 170),
    LATENCY("Latency", LatencyReceiver::class.java, 330, 170),
    DIGEST("Daily digest", DigestReceiver::class.java, 330, 170);

    internal fun widget(): DataWidget = when (this) {
        STATS -> StatsWidget()
        CONNECTION -> ConnectionWidget()
        PAUSE -> PauseWidget()
        TOP -> TopWidget()
        ENDPOINTS -> EndpointsWidget()
        CATEGORIES -> CategoriesWidget()
        LATENCY -> LatencyWidget()
        DIGEST -> DigestWidget()
    }

    internal suspend fun load(ctx: Context, cfg: WidgetConfig, before: JSONObject?): JSONObject = when (this) {
        STATS -> JSONObject(loadStats(ctx, cfg).toJson())
        CONNECTION -> loadConnection(ctx, before)
        PAUSE -> loadPause(ctx, cfg, before)
        TOP -> loadTop(ctx, cfg)
        ENDPOINTS -> loadEndpoints(ctx)
        CATEGORIES -> loadCategories(ctx, cfg)
        LATENCY -> loadLatency(ctx)
        DIGEST -> loadDigest(ctx)
    }

    /** Whether [data], loaded [ageMs] ago, should be loaded again. Android wakes widgets about every 30 minutes. */
    internal fun isStale(data: JSONObject?, ageMs: Long): Boolean = when (this) {
        // One request per category group, and slow to change: every other time is enough.
        CATEGORIES -> ageMs > 55 * 60_000L
        // Once a day; after a failure, at the next wake-up.
        DIGEST -> ageMs > STALE_MS && data?.optString("day") != yesterday()
        else -> ageMs > STALE_MS
    }
}

/** The widgets other than Stats: same settings, refreshing and frame, each with its own data and [InfoContent]. */
abstract class InfoWidget(private val kind: WidgetKind) : DataWidget() {
    override val sizeMode = SizeMode.Exact
    override val stateDefinition: GlanceStateDefinition<*> = PreferencesGlanceStateDefinition

    internal override suspend fun load(ctx: Context, cfg: WidgetConfig, before: String?): String =
        kind.load(ctx, cfg, before?.let { runCatching { JSONObject(it) }.getOrNull() }).toString()

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        provideContent {
            val prefs = currentState<Preferences>()
            val raw = prefs[WidgetKeys.data]
            val data = remember(raw) { raw?.let { runCatching { JSONObject(it) }.getOrNull() } }
            LaunchedEffect(prefs[WidgetKeys.configVersion], data == null) {
                val age = System.currentTimeMillis() - (prefs[WidgetKeys.updated] ?: 0L)
                if (data == null && prefs[WidgetKeys.error] == null || kind.isStale(data, age)) refreshWidget(context, id, this@InfoWidget)
            }
            // The endpoints' own icons are pictures, drawn after the first frame.
            var icons by remember { mutableStateOf(DeviceIcons.ready) }
            if (kind == WidgetKind.ENDPOINTS) LaunchedEffect(raw) { data?.let { icons = DeviceIcons.load(context, it.rows("rows").map { r -> r.optString("icon") }) } }
            val cfg = prefs.widgetConfig()
            val armed = (prefs[WidgetKeys.armed] ?: 0).takeIf { System.currentTimeMillis() - (prefs[WidgetKeys.armedAt] ?: 0L) < ARMED_MS } ?: 0
            InfoContent(
                context, kind, cfg, data, prefs[WidgetKeys.error], prefs[WidgetKeys.refreshing] == true && id in loadingWidgets,
                prefs[WidgetKeys.updated] ?: System.currentTimeMillis(), widgetColors(context, cfg), icons, armed,
            )
        }
    }
}

class ConnectionWidget : InfoWidget(WidgetKind.CONNECTION)
class LatencyWidget : InfoWidget(WidgetKind.LATENCY)
class PauseWidget : InfoWidget(WidgetKind.PAUSE)
class TopWidget : InfoWidget(WidgetKind.TOP)
class CategoriesWidget : InfoWidget(WidgetKind.CATEGORIES)
class EndpointsWidget : InfoWidget(WidgetKind.ENDPOINTS)
class DigestWidget : InfoWidget(WidgetKind.DIGEST)

class ConnectionReceiver : GlanceAppWidgetReceiver() { override val glanceAppWidget = ConnectionWidget() }
class LatencyReceiver : GlanceAppWidgetReceiver() { override val glanceAppWidget = LatencyWidget() }
class PauseReceiver : GlanceAppWidgetReceiver() { override val glanceAppWidget = PauseWidget() }
class TopReceiver : GlanceAppWidgetReceiver() { override val glanceAppWidget = TopWidget() }
class CategoriesReceiver : GlanceAppWidgetReceiver() { override val glanceAppWidget = CategoriesWidget() }
class EndpointsReceiver : GlanceAppWidgetReceiver() { override val glanceAppWidget = EndpointsWidget() }
class DigestReceiver : GlanceAppWidgetReceiver() { override val glanceAppWidget = DigestWidget() }
