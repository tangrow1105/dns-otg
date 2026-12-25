package com.controldmanager.app.widget

import android.content.Context
import android.content.Intent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.glance.ColorFilter
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalSize
import androidx.glance.action.ActionParameters
import androidx.glance.action.actionParametersOf
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.appwidget.state.getAppWidgetState
import androidx.glance.appwidget.state.updateAppWidgetState
import androidx.glance.background
import androidx.glance.currentState
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.ColumnScope
import androidx.glance.layout.ContentScale
import androidx.glance.layout.Row
import androidx.glance.layout.RowScope
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxHeight
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.state.GlanceStateDefinition
import androidx.glance.state.PreferencesGlanceStateDefinition
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextAlign
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import com.controldmanager.app.MainActivity
import com.controldmanager.app.R
import com.controldmanager.app.api.ControlDApi
import com.controldmanager.app.api.Do
import com.controldmanager.app.api.StatScope
import com.controldmanager.app.api.TimeRange
import com.controldmanager.app.api.TokenStore
import com.controldmanager.app.ui.OpenRequest
import com.controldmanager.app.ui.compact
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.roundToInt
import androidx.glance.color.ColorProvider as DayNight

/** What a widget shows, chosen in [WidgetConfigActivity]; kept in the widget's own state. */
internal data class WidgetConfig(
    val metric: String = "blocked",
    val range: String = "24h",
    val profileId: String? = null,
    val profileName: String? = null,
    val endpointId: String? = null,
    val endpointName: String? = null,
    /** "app" follows the app's Appearance setting; "light" or "dark" fixes it; [WALLPAPER] takes the wallpaper's colours. */
    val colours: String = "app",
    /** Whether the widget has a background at all, and how opaque it is (0 to 100). */
    val background: Boolean = true,
    val opacity: Int = 100,
    /** "auto" uses the theme's card colour; otherwise a colour as #RRGGBB. */
    val bgColor: String = "auto",
    val radius: Int = 22,
    val padH: Int = 14,
    val padV: Int = 14,
    /** Pause widget: ask for a second tap, and show the countdown as a notification. */
    val confirm: Boolean = false,
    val notify: Boolean = false,
) {
    val rangeSeconds: Long get() = WidgetRanges.firstOrNull { it.first == range }?.second ?: 86_400
}

internal val WidgetMetrics = listOf("blocked" to "Blocked", "bypassed" to "Bypassed", "redirected" to "Redirected", "total" to "Total")
internal val WidgetRanges = listOf("1h" to 3600L, "24h" to 86_400L, "7d" to 7 * 86_400L, "30d" to 30 * 86_400L, "1y" to 365 * 86_400L)

/** Totals for the period, and per time bucket for the chart. */
internal data class WidgetStats(
    val blocked: Long, val bypassed: Long, val redirected: Long, val total: Long,
    val seriesBlocked: List<Long>, val seriesBypassed: List<Long>, val seriesRedirected: List<Long>,
)

internal object WidgetKeys {
    val metric = stringPreferencesKey("metric")
    val range = stringPreferencesKey("range")
    val profileId = stringPreferencesKey("profile_id")
    val profileName = stringPreferencesKey("profile_name")
    val endpointId = stringPreferencesKey("endpoint_id")
    val endpointName = stringPreferencesKey("endpoint_name")
    val colours = stringPreferencesKey("colours")
    val opacity = intPreferencesKey("opacity")
    val background = booleanPreferencesKey("background")
    val bgColor = stringPreferencesKey("bg_color")
    val radius = intPreferencesKey("radius")
    val padH = intPreferencesKey("pad_h")
    val padV = intPreferencesKey("pad_v")
    /** Bumped on every settings change, so the widget loads again for the new settings. */
    val configVersion = longPreferencesKey("config_version")
    val data = stringPreferencesKey("data")
    val updated = longPreferencesKey("updated")
    val error = stringPreferencesKey("error")
    val refreshing = booleanPreferencesKey("refreshing")
    val confirm = booleanPreferencesKey("confirm")
    val notify = booleanPreferencesKey("notify")
    /** Pause widget: the button waiting for its second tap (in minutes), and since when. */
    val armed = intPreferencesKey("armed")
    val armedAt = longPreferencesKey("armed_at")
}

internal fun Preferences.widgetConfig() = WidgetConfig(
    metric = this[WidgetKeys.metric] ?: "blocked",
    range = this[WidgetKeys.range] ?: "24h",
    profileId = this[WidgetKeys.profileId]?.ifBlank { null },
    profileName = this[WidgetKeys.profileName]?.ifBlank { null },
    endpointId = this[WidgetKeys.endpointId]?.ifBlank { null },
    endpointName = this[WidgetKeys.endpointName]?.ifBlank { null },
    colours = this[WidgetKeys.colours] ?: "app",
    opacity = this[WidgetKeys.opacity] ?: 100,
    background = this[WidgetKeys.background] ?: true,
    bgColor = this[WidgetKeys.bgColor] ?: "auto",
    radius = this[WidgetKeys.radius] ?: 22,
    padH = this[WidgetKeys.padH] ?: 14,
    padV = this[WidgetKeys.padV] ?: 14,
    confirm = this[WidgetKeys.confirm] ?: false,
    notify = this[WidgetKeys.notify] ?: false,
)

/** The background colour as set, at the chosen alpha; null for "auto" (the theme's own). */
internal fun WidgetConfig.customBg(): Color? = bgColor.takeIf { it != "auto" }
    ?.let { runCatching { Color(android.graphics.Color.parseColor(it)) }.getOrNull() }
    ?.copy(alpha = opacity.coerceIn(0, 100) / 100f)

internal fun WidgetStats.toJson() = JSONObject()
    .put("b", blocked).put("p", bypassed).put("r", redirected).put("t", total)
    .put("sb", JSONArray(seriesBlocked)).put("sp", JSONArray(seriesBypassed)).put("sr", JSONArray(seriesRedirected))
    .toString()

internal fun parseStats(s: String?): WidgetStats? = s?.let {
    runCatching {
        val o = JSONObject(it)
        fun list(k: String) = o.optJSONArray(k)?.let { a -> (0 until a.length()).map { i -> a.optLong(i) } }.orEmpty()
        WidgetStats(o.optLong("b"), o.optLong("p"), o.optLong("r"), o.optLong("t"), list("sb"), list("sp"), list("sr"))
    }.getOrNull()
}

/** Older than this, a shown widget loads again (Android wakes widgets about every 30 minutes). */
internal const val STALE_MS = 25 * 60_000L

private class NotSignedIn : Exception("Sign in to DNS OTG to see your stats")

/** The analytics region, kept so a widget update is a single request. Cleared on sign-in/out and region changes. */
private fun regionPrefs(ctx: Context) = ctx.getSharedPreferences("dnsotg_widget", Context.MODE_PRIVATE)

/** The signed-in account, as the widgets use it. */
internal class WidgetAccount(val api: ControlDApi, val session: com.controldmanager.app.api.Session, val region: String)

internal suspend fun widgetAccount(ctx: Context): WidgetAccount {
    val (token, org) = TokenStore.load(ctx) ?: throw NotSignedIn()
    val api = ControlDApi(token, org)
    val region = regionPrefs(ctx).getString("region", null)
        ?: (api.user().statsRegion ?: "america").also { regionPrefs(ctx).edit().putString("region", it).apply() }
    return WidgetAccount(api, com.controldmanager.app.api.Session(api, org), region)
}

/** The same query-over-time call as Statistics' chart: one request gives the totals and the chart. */
internal suspend fun loadStats(ctx: Context, cfg: WidgetConfig): WidgetStats {
    val a = widgetAccount(ctx)
    val series = a.api.statSeries(a.region, TimeRange(cfg.range, cfg.rangeSeconds), StatScope(cfg.endpointId, cfg.profileId), // Fewer points for a day make a calmer line: one per hour.
        buckets = if (cfg.range == "24h") 24 else 30)
    fun at(p: com.controldmanager.app.api.SeriesPoint, vararg actions: Int) = actions.sumOf { p.counts[it] ?: 0L }
    val blocked = series.map { at(it, Do.BLOCK) }
    val bypassed = series.map { at(it, Do.BYPASS) }
    val redirected = series.map { at(it, Do.SPOOF, Do.REDIRECT) }
    return WidgetStats(blocked.sum(), bypassed.sum(), redirected.sum(), series.sumOf { p -> p.counts.values.sum() }, blocked, bypassed, redirected)
}

/** Widgets with a load running: a widget is drawn once for each of its sizes, and each would start its own. */
internal val loadingWidgets = java.util.Collections.synchronizedSet(mutableSetOf<GlanceId>())

/** Bumped on sign-in/out and region changes, so a load that started before one of them runs again. */
private val widgetEpoch = java.util.concurrent.atomic.AtomicInteger()

/** A widget whose content is loaded by [refreshWidget] and kept as text in its state. */
abstract class DataWidget : GlanceAppWidget() {
    internal abstract suspend fun load(ctx: Context, cfg: WidgetConfig, before: String?): String
}

/** Loads the widget's numbers and redraws it; failures keep the last numbers and say why. */
internal suspend fun refreshWidget(ctx: Context, id: GlanceId, widget: DataWidget) {
    if (!loadingWidgets.add(id)) return
    WidgetWorker.keep(ctx)
    var done = false
    var retry = true
    try {
        updateAppWidgetState(ctx, id) { it[WidgetKeys.refreshing] = true }
        widget.update(ctx, id)
        while (!done) {
            val prefs = getAppWidgetState(ctx, PreferencesGlanceStateDefinition, id)
            val epoch = widgetEpoch.get()
            val result = runCatching { widget.load(ctx, prefs.widgetConfig(), prefs[WidgetKeys.data]) }
                .onFailure { if (it is kotlinx.coroutines.CancellationException) throw it }
            updateAppWidgetState(ctx, id) { p ->
                // New settings or another account while it loaded: these numbers are for the old ones, so load again.
                if (p[WidgetKeys.configVersion] != prefs[WidgetKeys.configVersion] || epoch != widgetEpoch.get()) return@updateAppWidgetState
                p[WidgetKeys.refreshing] = false
                p[WidgetKeys.updated] = System.currentTimeMillis()
                result.onSuccess { p[WidgetKeys.data] = it; p.remove(WidgetKeys.error) }
                result.onFailure { p[WidgetKeys.error] = if (it is NotSignedIn) it.message.orEmpty() else "Couldn't update" }
                if (result.exceptionOrNull() is NotSignedIn) p.remove(WidgetKeys.data)
                done = true
                retry = result.isFailure && result.exceptionOrNull() !is NotSignedIn
            }
        }
        widget.update(ctx, id)
    } finally {
        // Stopped mid-load (the widget's session timed out): say so rather than "Updating…", and count it as a try,
        // so the widget doesn't start loading again straight away. The widget may be gone, hence runCatching.
        if (!done) kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) {
            runCatching {
                updateAppWidgetState(ctx, id) { p ->
                    p[WidgetKeys.refreshing] = false
                    p[WidgetKeys.updated] = System.currentTimeMillis()
                    p[WidgetKeys.error] = "Couldn't update"
                }
                widget.update(ctx, id)
            }
        }
        loadingWidgets.remove(id)
        // Often just no connection as the phone woke: again once there is one, not in half an hour.
        if (retry) WidgetWorker.once(ctx, delaySec = 30)
    }
}

private val widgetScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

/** After signing in or out, or a storage region change: every widget loads again (and forgets the old region). */
fun refreshAllWidgets(ctx: Context) {
    val app = ctx.applicationContext
    regionPrefs(app).edit().clear().apply()
    widgetEpoch.incrementAndGet()
    widgetScope.launch {
        runCatching {
            // Side by side: one slow or failing widget shouldn't hold up the others.
            kotlinx.coroutines.supervisorScope {
                WidgetKind.entries.forEach { kind ->
                    val widget = kind.widget()
                    GlanceAppWidgetManager(app).getGlanceIds(widget::class.java).forEach { id -> launch { runCatching { refreshWidget(app, id, widget) } } }
                }
            }
        }
    }
}

class RefreshWidgetAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        val kind = WidgetKind.entries.firstOrNull { it.name == parameters[KIND] } ?: WidgetKind.STATS
        refreshWidget(context, glanceId, kind.widget())
    }

    companion object { val KIND = ActionParameters.Key<String>("kind") }
}

/** The 2×2 (blocked %) widget; the same widget grows into the chart layout when made wide enough. */
class StatsWidgetSmallReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = StatsWidget()
}

/** The 4×2 widget with the activity chart. */
class StatsWidgetWideReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = StatsWidget()
}

/** The 4×4 widget: a bigger chart, and every action with its count and share. */
class StatsWidgetLargeReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = StatsWidget()
}

class StatsWidget : DataWidget() {
    // The real size (not the nearest of a few), so the chart can be drawn to fit instead of stretched.
    override val sizeMode = SizeMode.Exact
    override val stateDefinition: GlanceStateDefinition<*> = PreferencesGlanceStateDefinition

    internal override suspend fun load(ctx: Context, cfg: WidgetConfig, before: String?) = loadStats(ctx, cfg).toJson()

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        provideContent {
            val prefs = currentState<Preferences>()
            val stats = remember(prefs[WidgetKeys.data]) { parseStats(prefs[WidgetKeys.data]) }
            // Loads when first shown, after a settings change, and when Android wakes a widget whose numbers are old.
            LaunchedEffect(prefs[WidgetKeys.configVersion], stats == null) {
                val age = System.currentTimeMillis() - (prefs[WidgetKeys.updated] ?: 0L)
                if (stats == null && prefs[WidgetKeys.error] == null || age > STALE_MS) refreshWidget(context, id, this@StatsWidget)
            }
            val cfg = prefs.widgetConfig()
            // Only while a load really runs: one cut off when the app was closed leaves the flag behind.
            val refreshing = prefs[WidgetKeys.refreshing] == true && id in loadingWidgets
            val c = widgetColors(context, cfg)
            WidgetContent(context, cfg, stats, prefs[WidgetKeys.error], refreshing, prefs[WidgetKeys.updated] ?: System.currentTimeMillis(), c)
        }
    }
}

/** True or false for a fixed theme; null follows the phone (the app's System setting). */
internal fun widgetDark(ctx: Context, colours: String): Boolean? {
    val mode = if (colours == "app") ctx.getSharedPreferences("controldmanager_ui", Context.MODE_PRIVATE).getString("theme", "system") else colours
    return when (mode) { "light" -> false; "dark" -> true; else -> null }
}

/** Wallpaper colours are read when the widget is drawn, so they're for the phone's theme at that moment. */
internal fun widgetColors(ctx: Context, cfg: WidgetConfig, fixedDark: Boolean? = null): WidgetColors {
    val dark = fixedDark ?: widgetDark(ctx, cfg.colours) ?: if (cfg.colours == WALLPAPER) phoneIsDark(ctx) else null
    return WidgetColors(dark, WidgetTheme.of(ctx, cfg.colours, true), WidgetTheme.of(ctx, cfg.colours, false), cfg.opacity)
}

internal class WidgetColors(private val dark: Boolean?, private val d: WidgetTheme, private val l: WidgetTheme, opacity: Int) {
    private val pick: ((WidgetTheme) -> Color) -> ColorProvider = { f ->
        when (dark) {
            true -> ColorProvider(f(d))
            false -> ColorProvider(f(l))
            null -> DayNight(day = f(l), night = f(d))
        }
    }
    /** For the pictures, which can't switch by themselves: the app looks use the same action colours in both themes. */
    val drawn = if (dark == false) l else d
    val bg = pick { it.bg.copy(alpha = opacity.coerceIn(0, 100) / 100f) }
    val pill = pick { it.pill }
    val text = pick { it.text }
    val muted = pick { it.muted }
    val accent = pick { it.accent }
    val warn = pick { it.warn }
    val accentSoft = pick { it.accent.copy(alpha = 0.15f) }
    val warnSoft = pick { it.warn.copy(alpha = 0.15f) }
    val mutedSoft = pick { it.muted.copy(alpha = 0.15f) }

    /** One fixed colour, for the places that can't switch with the phone's theme. */
    fun now(ctx: Context, f: (WidgetTheme) -> Color): Color = f(if (dark ?: phoneIsDark(ctx)) d else l)
}

internal fun metricCount(cfg: WidgetConfig, s: WidgetStats) = when (cfg.metric) {
    "bypassed" -> s.bypassed
    "redirected" -> s.redirected
    "total" -> s.total
    else -> s.blocked
}

@Composable
internal fun WidgetContent(
    context: Context, cfg: WidgetConfig, stats: WidgetStats?, error: String?, refreshing: Boolean, updated: Long, c: WidgetColors,
) {
    val size = LocalSize.current
    // Tapping opens Statistics as the widget shows it: same period, endpoint and profile.
    val open = remember(cfg.range, cfg.endpointId, cfg.profileId) { openStats(context, cfg) }
    val bg = widgetBackground(cfg, c)
    // The room inside the padding, and under the header.
    val w = (size.width.value - cfg.padH * 2).coerceAtLeast(60f)
    val h = (size.height.value - cfg.padV * 2 - HEADER_DP).coerceAtLeast(40f)
    val layout = widgetLayout(size.width.value, size.height.value)
    Column(
        GlanceModifier.fillMaxSize().cornerRadius(cfg.radius.dp).background(bg).clickable(actionStartActivity(open))
            .padding(horizontal = cfg.padH.dp, vertical = cfg.padV.dp),
    ) {
        Header(cfg, refreshing, failed = error != null && stats != null && layout != WidgetLayout.SMALL, c)
        when {
            stats == null -> {
                Spacer(GlanceModifier.defaultWeight())
                Text(error ?: "Loading…", style = TextStyle(color = c.muted, fontSize = 12.sp), maxLines = 3)
            }
            layout == WidgetLayout.LARGE -> LargeBody(context, cfg, stats, updated, w, h, c)
            layout == WidgetLayout.MEDIUM -> Row(GlanceModifier.fillMaxWidth().defaultWeight()) {
                Column(GlanceModifier.width(LEFT_DP.dp).fillMaxHeight()) { Headline(context, cfg, stats, LEFT_DP, h, c) }
                Spacer(GlanceModifier.width(12.dp))
                val chartW = (w - LEFT_DP - 12).coerceAtLeast(40f)
                // On a short widget the times go first, so the chart keeps its height.
                val times = h >= 84
                Column(GlanceModifier.defaultWeight().fillMaxHeight()) {
                    Chart(context, stats, c.drawn, chartW, (h - LEGEND_DP - (if (times) AXIS_DP else 0f) - 12).coerceAtLeast(20f), GlanceModifier.fillMaxWidth().defaultWeight().padding(top = 8.dp, bottom = 4.dp))
                    if (times) Axis(context, cfg, updated, chartW, c)
                    // Always labelled: a coloured dot alone says nothing. Redirected is in the bar, and here where it fits.
                    Row(GlanceModifier.fillMaxWidth().height(LEGEND_DP.dp), verticalAlignment = Alignment.CenterVertically) {
                        Legend(compact(stats.blocked), "Block", c.drawn.blocked, c)
                        Legend(compact(stats.bypassed), "Allow", c.drawn.bypassed, c)
                        if (chartW >= 230) Legend(compact(stats.redirected), "Redirect", c.drawn.redirected, c)
                    }
                }
            }
            else -> Headline(context, cfg, stats, w, h, c)
        }
    }
}

// Fixed heights and widths in dp, so the chart knows how much room is left for it.
internal const val HEADER_DP = 26f
private const val LEFT_DP = 128f
private const val LEGEND_DP = 18f
internal const val AXIS_DP = 14f
private const val ROW_DP = 21f

internal fun widgetBackground(cfg: WidgetConfig, c: WidgetColors): ColorProvider =
    if (!cfg.background) ColorProvider(Color.Transparent) else cfg.customBg()?.let { ColorProvider(it) } ?: c.bg

/** Opens the app at [route] (a tab, "profile/…" or "resolvers/…"). */
internal fun openApp(ctx: Context, route: String? = null): Intent = Intent(ctx, MainActivity::class.java)
    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
    .apply { route?.let { putExtra(OpenRequest.EXTRA_ROUTE, it) } }

/** Opens Statistics for the widget's period, endpoint and profile, optionally on a [category]; or the log for a [search]. */
internal fun openStats(ctx: Context, cfg: WidgetConfig, category: String? = null, search: String? = null): Intent = openApp(ctx)
    .putExtra(OpenRequest.EXTRA_RANGE, cfg.range).putExtra(OpenRequest.EXTRA_SECONDS, cfg.rangeSeconds)
    .putExtra(OpenRequest.EXTRA_ENDPOINT, cfg.endpointId).putExtra(OpenRequest.EXTRA_PROFILE, cfg.profileId)
    .putExtra(OpenRequest.EXTRA_CATEGORY, category).putExtra(OpenRequest.EXTRA_SEARCH, search)

@Composable
private fun Header(cfg: WidgetConfig, refreshing: Boolean, failed: Boolean, c: WidgetColors) =
    TitleRow(cfg.endpointName ?: cfg.profileName ?: "DNS OTG", if (refreshing) "…" else cfg.range, failed && !refreshing, WidgetKind.STATS, c)

/** App icon and title, a small pill (the time range, or when it was checked) and the refresh button. */
@Composable
internal fun TitleRow(title: String, pill: String?, failed: Boolean, kind: WidgetKind, c: WidgetColors) {
    Row(GlanceModifier.fillMaxWidth().height(HEADER_DP.dp), verticalAlignment = Alignment.CenterVertically) {
        LogoTile(c)
        Spacer(GlanceModifier.width(7.dp))
        Text(title, maxLines = 1, style = TextStyle(color = c.text, fontSize = 13.sp, fontWeight = FontWeight.Bold), modifier = GlanceModifier.defaultWeight())
        if (failed) Text("Couldn't update ", style = TextStyle(color = c.muted, fontSize = 11.sp), maxLines = 1)
        // On a narrow widget the title matters more than the pill.
        val room = LocalSize.current.width.value.let { if (it < 150) 0 else if (it < 200) 11 else Int.MAX_VALUE }
        pill?.takeIf { title.length + it.length <= room || it == "…" }?.let { Spacer(GlanceModifier.width(4.dp)); WidgetPill(it, c) }
        RefreshButton(kind, c, narrow = LocalSize.current.width.value < 200)
    }
}

/** The app's mark on a small tile, like its icon. */
@Composable
internal fun LogoTile(c: WidgetColors) = Box(GlanceModifier.size(20.dp).cornerRadius(6.dp).background(c.accentSoft), contentAlignment = Alignment.Center) {
    Image(ImageProvider(R.drawable.app_logo), null, GlanceModifier.size(13.dp), colorFilter = ColorFilter.tint(c.accent))
}

@Composable
internal fun WidgetPill(text: String, c: WidgetColors) {
    Box(GlanceModifier.cornerRadius(8.dp).background(c.pill).padding(horizontal = 6.dp, vertical = 1.dp)) {
        Text(text, style = TextStyle(color = c.muted, fontSize = 11.sp), maxLines = 1)
    }
}

internal fun refreshAction(kind: WidgetKind) = actionRunCallback<RefreshWidgetAction>(actionParametersOf(RefreshWidgetAction.KIND to kind.name))

@Composable
internal fun RefreshButton(kind: WidgetKind, c: WidgetColors, narrow: Boolean = false) {
    // Tappable around it, but drawn at the very edge, in line with everything below.
    Box(GlanceModifier.width(if (narrow) 21.dp else 28.dp).height(26.dp).clickable(refreshAction(kind)), contentAlignment = Alignment.CenterEnd) {
        Image(ImageProvider(iconBitmap(com.controldmanager.app.ui.Solar.Refresh)), "Refresh", GlanceModifier.size(16.dp), colorFilter = ColorFilter.tint(c.muted))
    }
}

/** The big number, the counts behind it and the split bar, at the bottom of the space it has ([w] × [h] dp). */
@Composable
private fun ColumnScope.Headline(context: Context, cfg: WidgetConfig, s: WidgetStats, w: Float, h: Float, c: WidgetColors) {
    val size = if (h >= 110) 40 else if (h >= 78) 34 else 26
    val number = headline(cfg, s)
    val word = headlineWord(cfg)
    // "29% blocked" on one line where it fits, else the word goes under it. A guess, as widgets can't measure text.
    val scale = context.resources.configuration.fontScale
    val inline = (number.length * 0.6f * size + (word.length + 1) * 0.56f * 13) * scale <= w
    Spacer(GlanceModifier.defaultWeight())
    NumberAndWord(number, if (inline) word else null, size, c)
    if (!inline) Text(word, style = TextStyle(color = c.muted, fontSize = 13.sp), maxLines = 1)
    if (if (inline) h >= 66 else h >= 84) Text(headlineDetail(cfg, s, short = w < 138), style = TextStyle(color = c.muted, fontSize = 12.sp), maxLines = 1)
    Spacer(GlanceModifier.height(8.dp))
    SplitBar(context, s, c.drawn, w)
}

/** A big number with a small word beside it, standing on the same line. */
@Composable
internal fun NumberAndWord(number: String, word: String?, size: Int, c: WidgetColors, modifier: GlanceModifier = GlanceModifier, wordSize: Int = 13) {
    Row(modifier, verticalAlignment = Alignment.Bottom) {
        Text(number, style = TextStyle(color = c.text, fontSize = size.sp, fontWeight = FontWeight.Bold), maxLines = 1)
        // Glance aligns the boxes, not the letters: this lifts the small text by the difference in their descents.
        word?.let { Text(" $it", style = TextStyle(color = c.muted, fontSize = wordSize.sp), maxLines = 1, modifier = GlanceModifier.padding(bottom = ((size - wordSize) * 0.21f).dp)) }
    }
}

@Composable
private fun ColumnScope.LargeBody(context: Context, cfg: WidgetConfig, s: WidgetStats, updated: Long, w: Float, h: Float, c: WidgetColors) {
    Row(GlanceModifier.fillMaxWidth().height(54.dp), verticalAlignment = Alignment.CenterVertically) {
        NumberAndWord(headline(cfg, s), headlineWord(cfg), 40, c, GlanceModifier.defaultWeight())
        // The other half of the story: all queries, or how much was blocked when the total is the big number.
        if (cfg.metric == "total") NumberAndWord(share(s.blocked, s.total), "blocked", 20, c) else NumberAndWord(compact(s.total), "queries", 20, c)
    }
    SplitBar(context, s, c.drawn, w)
    val chartH = (h - 54 - BAR_DP - AXIS_DP - 3 * ROW_DP - 20).coerceAtLeast(24f)
    Chart(context, s, c.drawn, w, chartH, GlanceModifier.fillMaxWidth().defaultWeight().padding(top = 10.dp, bottom = 4.dp))
    Axis(context, cfg, updated, w, c)
    Spacer(GlanceModifier.height(6.dp))
    Column(GlanceModifier.fillMaxWidth()) {
        ActionRow("Blocked", s.blocked, s.total, c.drawn.blocked, c)
        ActionRow("Bypassed", s.bypassed, s.total, c.drawn.bypassed, c)
        ActionRow("Redirected", s.redirected, s.total, c.drawn.redirected, c)
    }
}

/** "● Blocked      7K  21%" */
@Composable
private fun ActionRow(label: String, count: Long, total: Long, color: Color, c: WidgetColors) {
    Row(GlanceModifier.fillMaxWidth().height(ROW_DP.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("●", style = TextStyle(color = ColorProvider(color), fontSize = 9.sp))
        Text("  $label", style = TextStyle(color = c.muted, fontSize = 13.sp), maxLines = 1, modifier = GlanceModifier.defaultWeight())
        Text(compact(count), style = TextStyle(color = c.text, fontSize = 13.sp, fontWeight = FontWeight.Bold), maxLines = 1)
        Text(share(count, total), style = TextStyle(color = c.muted, fontSize = 13.sp, textAlign = TextAlign.End), maxLines = 1, modifier = GlanceModifier.width(46.dp))
    }
}

/** The times under a chart, each at its own place; drawn, since a widget can't position text freely. */
@Composable
internal fun Axis(context: Context, cfg: WidgetConfig, end: Long, wDp: Float, c: WidgetColors) {
    val px = minOf(context.resources.displayMetrics.density, 900f / wDp)
    val color = c.now(context) { it.muted }
    val bitmap = remember(cfg.range, end, wDp, color) {
        axisBitmap(axisTicks(cfg, end, android.text.format.DateFormat.is24HourFormat(context)), color, (wDp * px).toInt(), (AXIS_DP * px).toInt(), 10.5f * px)
    }
    Image(ImageProvider(bitmap), null, GlanceModifier.fillMaxWidth().height(AXIS_DP.dp), contentScale = ContentScale.FillBounds)
}

/**
 * One legend item, an equal share of the row. The number and its word are one text, so a launcher that runs short of
 * room shortens the item instead of dropping the word (separate texts lost their labels on some phones).
 */
@Composable
private fun RowScope.Legend(value: String, label: String, color: Color, c: WidgetColors) {
    Row(GlanceModifier.defaultWeight(), verticalAlignment = Alignment.CenterVertically) {
        Text("●", style = TextStyle(color = ColorProvider(color), fontSize = 9.sp))
        Text(" $value $label", style = TextStyle(color = c.text, fontSize = 11.sp, fontWeight = FontWeight.Medium), maxLines = 1)
    }
}

internal fun share(part: Long, whole: Long): String {
    if (whole <= 0) return "0%"
    val p = part * 100.0 / whole
    return if (p > 0 && p < 1) "<1%" else "${p.roundToInt()}%"
}

private const val BAR_DP = 7f

@Composable
private fun SplitBar(context: Context, s: WidgetStats, t: WidgetTheme, wDp: Float) {
    val px = minOf(context.resources.displayMetrics.density, 900f / wDp)
    val bitmap = remember(s, t, wDp) { splitBitmap(s, t, (wDp * px).toInt(), (BAR_DP * px).toInt(), 3f * px) }
    val words = "${share(s.blocked, s.total)} blocked, ${share(s.bypassed, s.total)} bypassed, ${share(s.redirected, s.total)} redirected"
    Image(ImageProvider(bitmap), words, GlanceModifier.fillMaxWidth().height(BAR_DP.dp), contentScale = ContentScale.FillBounds)
}

/**
 * The chart, drawn at its own size ([wDp] × [hDp]) so the lines stay sharp and thin however the widget is sized.
 * Capped so a huge widget stays within the memory widgets get.
 */
@Composable
private fun Chart(context: Context, s: WidgetStats, t: WidgetTheme, wDp: Float, hDp: Float, modifier: GlanceModifier) {
    val px = minOf(context.resources.displayMetrics.density, 900f / wDp, 900f / hDp)
    val bitmap = remember(s, t, wDp, hDp) { chartBitmap(s, t, (wDp * px).toInt(), (hDp * px).toInt(), 2f * px) }
    Image(ImageProvider(bitmap), "Queries over time", modifier, contentScale = ContentScale.FillBounds)
}
