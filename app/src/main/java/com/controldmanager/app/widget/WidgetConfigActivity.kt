package com.controldmanager.app.widget

import android.appwidget.AppWidgetManager
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.CircleShape
import dev.chrisbanes.haze.hazeEffect
import dev.chrisbanes.haze.hazeSource
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.state.getAppWidgetState
import androidx.glance.appwidget.state.updateAppWidgetState
import androidx.glance.state.PreferencesGlanceStateDefinition
import androidx.lifecycle.lifecycleScope
import com.controldmanager.app.MainActivity
import com.controldmanager.app.api.ControlDApi
import com.controldmanager.app.api.TokenStore
import com.controldmanager.app.ui.CdButton
import com.controldmanager.app.ui.CdDialog
import com.controldmanager.app.ui.CdSwitch
import com.controldmanager.app.ui.CdTheme
import com.controldmanager.app.ui.GroupRow
import com.controldmanager.app.ui.Palette
import com.controldmanager.app.ui.PickerDialog
import com.controldmanager.app.ui.SectionHeader
import kotlinx.coroutines.launch

/**
 * A widget's settings, with a live preview over the home screen wallpaper (the window shows the wallpaper
 * through, so no permission is needed). Opens when a widget is added (Android 11 and older) and from the
 * widget's pencil (long-press → edit) on Android 12 and newer.
 */
class WidgetConfigActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val widgetId = intent?.extras?.getInt(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
            ?: AppWidgetManager.INVALID_APPWIDGET_ID
        // Backing out without saving leaves a newly added widget unplaced, as Android expects.
        setResult(RESULT_CANCELED, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId))
        if (widgetId == AppWidgetManager.INVALID_APPWIDGET_ID) { finish(); return }
        enableEdgeToEdge()
        val manager = AppWidgetManager.getInstance(this)
        // A widget removed meanwhile (or an id that was never one) has nothing to set up.
        val info = manager.getAppWidgetInfo(widgetId) ?: run { finish(); return }
        // The preview takes the widget's shape: its size on the home screen, or the one it's being added at.
        val options = manager.getAppWidgetOptions(widgetId)
        val wDp = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 0)
        val hDp = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, 0)
        val kind = WidgetKind.entries.firstOrNull { it.receiver.name == info.provider.className } ?: WidgetKind.STATS
        val layout = when {
            wDp > 0 && hDp > 0 -> widgetLayout(wDp.toFloat(), hDp.toFloat())
            info.provider.className.endsWith("LargeReceiver") -> WidgetLayout.LARGE
            info.provider.className.endsWith("WideReceiver") -> WidgetLayout.MEDIUM
            kind != WidgetKind.STATS -> widgetLayout(kind.wDp.toFloat(), kind.hDp.toFloat())
            else -> WidgetLayout.SMALL
        }
        val glanceId = GlanceAppWidgetManager(this).getGlanceIdBy(widgetId)
        lifecycleScope.launch {
            val state = getAppWidgetState(this@WidgetConfigActivity, PreferencesGlanceStateDefinition, glanceId)
            val saved = state.widgetConfig()
            val shown = if (kind == WidgetKind.STATS) parseStats(state[WidgetKeys.data]) else null
            val info = state[WidgetKeys.data]?.takeIf { kind != WidgetKind.STATS }?.let { runCatching { org.json.JSONObject(it) }.getOrNull() }
            setContent {
                CdTheme {
                    ConfigScreen(kind, saved, shown, info, layout, signedIn = TokenStore.load(this@WidgetConfigActivity) != null) { cfg ->
                        lifecycleScope.launch {
                            updateAppWidgetState(this@WidgetConfigActivity, glanceId) { p ->
                                p[WidgetKeys.metric] = cfg.metric
                                p[WidgetKeys.range] = cfg.range
                                p[WidgetKeys.profileId] = cfg.profileId.orEmpty()
                                p[WidgetKeys.profileName] = cfg.profileName.orEmpty()
                                p[WidgetKeys.endpointId] = cfg.endpointId.orEmpty()
                                p[WidgetKeys.endpointName] = cfg.endpointName.orEmpty()
                                p[WidgetKeys.colours] = cfg.colours
                                p[WidgetKeys.opacity] = cfg.opacity
                                p[WidgetKeys.background] = cfg.background
                                p[WidgetKeys.bgColor] = cfg.bgColor
                                p[WidgetKeys.radius] = cfg.radius
                                p[WidgetKeys.padH] = cfg.padH
                                p[WidgetKeys.padV] = cfg.padV
                                p[WidgetKeys.confirm] = cfg.confirm
                                p[WidgetKeys.notify] = cfg.notify
                                p[WidgetKeys.configVersion] = System.currentTimeMillis()
                                // Looks alone don't need a new load; for the rest, the old numbers would be for the old choices.
                                if (cfg.range != saved.range || cfg.metric != saved.metric || cfg.profileId != saved.profileId || cfg.endpointId != saved.endpointId) {
                                    p.remove(WidgetKeys.data); p.remove(WidgetKeys.updated)
                                }
                                p.remove(WidgetKeys.error)
                            }
                            kind.widget().update(this@WidgetConfigActivity, glanceId)
                            setResult(RESULT_OK, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId))
                            finish()
                        }
                    }
                }
            }
        }
    }

    @Composable
    private fun ConfigScreen(
        kind: WidgetKind, initial: WidgetConfig, shown: WidgetStats?, info: org.json.JSONObject?, layout: WidgetLayout, signedIn: Boolean, onSave: (WidgetConfig) -> Unit) {
        var cfg by remember { mutableStateOf(initial) }
        var pick by remember { mutableStateOf<String?>(null) }
        val api = remember { TokenStore.load(this)?.let { (t, org) -> ControlDApi(t, org) } }
        var profiles by remember { mutableStateOf<List<Pair<String, String>>?>(null) }
        var endpoints by remember { mutableStateOf<List<Pair<String, String>>?>(null) }
        LaunchedEffect(api) {
            if (api == null) return@LaunchedEffect
            profiles = runCatching { api.profiles().map { it.pk to it.name } }.getOrDefault(emptyList())
            endpoints = runCatching { api.devices().map { it.pk to it.name } }.getOrDefault(emptyList())
        }
        // The preview shows the real numbers for the chosen period and traffic (sample ones until they arrive).
        var stats by remember { mutableStateOf(shown) }
        LaunchedEffect(cfg.range, cfg.profileId, cfg.endpointId) {
            if (signedIn && kind == WidgetKind.STATS) runCatching { loadStats(this@WidgetConfigActivity, cfg) }.onSuccess { stats = it }
        }
        var data by remember { mutableStateOf(info ?: sampleData(kind)) }
        LaunchedEffect(cfg.range, cfg.metric, cfg.profileId, cfg.endpointId) {
            // Not for a widget that's already showing these very choices.
            if (signedIn && kind != WidgetKind.STATS && (info == null || cfg != initial)) runCatching { kind.load(this@WidgetConfigActivity, cfg, null) }.onSuccess { data = it }
        }
        val dark = widgetDark(this, cfg.colours) ?: isSystemInDarkTheme()
        // The screen is the app's background with one rounded window cut out, where the home screen wallpaper
        // shows through behind the preview (the launcher's own widget screens look the same).
        var hole by remember { mutableStateOf<androidx.compose.ui.geometry.Rect?>(null) }
        val haze = remember { dev.chrisbanes.haze.HazeState() }
        val bg = Palette.Bg
        val radius = with(androidx.compose.ui.platform.LocalDensity.current) { 28.dp.toPx() }
        Box(
            Modifier.fillMaxSize()
                .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                .drawBehind {
                    drawRect(bg)
                    hole?.let { r -> drawRoundRect(Color.Black, r.topLeft, r.size, CornerRadius(radius), blendMode = BlendMode.Clear) }
                },
        ) {
            Column(Modifier.fillMaxSize().statusBarsPadding()) {
                Row(Modifier.padding(start = 24.dp, top = 24.dp, bottom = 20.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Widget settings", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold, color = Palette.Teal)
                    Spacer(Modifier.width(10.dp))
                    // Widgets are new and still changing.
                    Text(
                        "BETA", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Palette.Teal,
                        modifier = Modifier.clip(RoundedCornerShape(50)).border(1.dp, Palette.Teal, RoundedCornerShape(50)).padding(horizontal = 8.dp, vertical = 2.dp),
                    )
                }
                Box(
                    Modifier.padding(horizontal = 12.dp).fillMaxWidth().height(260.dp).onGloballyPositioned { hole = it.boundsInRoot() },
                    contentAlignment = Alignment.Center,
                ) {
                    // A margin around the widget, so it sits on the wallpaper rather than filling the card.
                    Box(Modifier.padding(horizontal = 22.dp, vertical = 18.dp), contentAlignment = Alignment.Center) {
                        val (w, h) = when (layout) { WidgetLayout.SMALL -> 170 to 180; WidgetLayout.MEDIUM -> 350 to 180; WidgetLayout.LARGE -> 350 to 350 }
                        if (kind != WidgetKind.STATS) InfoPreview(kind, cfg, data, w, h, dark) else StatsPreview(cfg, stats ?: SampleStats, w, h, dark)
                    }
                }
                Spacer(Modifier.height(20.dp))
                Column(Modifier.fillMaxWidth().weight(1f).hazeSource(haze).background(Palette.Bg).verticalScroll(rememberScrollState()).padding(horizontal = 12.dp)) {
                    if (!signedIn) {
                        Text("Sign in to DNS OTG first, then come back to set up this widget.", color = Palette.Muted, modifier = Modifier.padding(12.dp))
                        // Its own task: this screen runs in the launcher's, where the app would vanish on Home.
                        CdButton("Open DNS OTG", {
                            startActivity(Intent(this@WidgetConfigActivity, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                            finish()
                        }, Modifier.fillMaxWidth())
                        return@Column
                    }
                    // What and when: each row names the setting, with its value in green beneath, as the launcher's lists.
                    val metrics = if (kind == WidgetKind.TOP) WidgetMetrics.filter { it.first != "total" } else WidgetMetrics
                    val traffic = kind == WidgetKind.STATS || kind == WidgetKind.TOP || kind == WidgetKind.CATEGORIES
                    val rows = buildList {
                        if (kind == WidgetKind.STATS || kind == WidgetKind.TOP) add(Triple("Show", (metrics.firstOrNull { it.first == cfg.metric } ?: metrics.first()).second, "metric"))
                        if (traffic) add(Triple("Time range", rangeName(cfg.range), "range"))
                        if (kind == WidgetKind.PAUSE) add(Triple("Profile", cfg.profileName ?: data.optString("name").ifBlank { "Choose a profile" }, "profile"))
                        if (traffic) add(Triple("Profile", cfg.profileName ?: "All profiles", "profile"))
                        if (traffic) add(Triple("Endpoint", cfg.endpointName ?: "All endpoints", "endpoint"))
                        add(Triple("Colours", (colourNames.firstOrNull { it.first == cfg.colours } ?: colourNames.first()).second, "colours"))
                    }
                    rows.forEachIndexed { i, (title, value, key) ->
                        GroupRow(title, first = i == 0, last = i == rows.lastIndex, subtitle = value, subtitleColor = Palette.Teal, fill = Palette.Card) { pick = key }
                    }
                    if (kind == WidgetKind.PAUSE) {
                        val ask = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.RequestPermission()) { ok ->
                            cfg = cfg.copy(notify = ok)
                        }
                        fun setNotify(on: Boolean) {
                            if (on && !canNotify(this@WidgetConfigActivity)) ask.launch(android.Manifest.permission.POST_NOTIFICATIONS) else cfg = cfg.copy(notify = on)
                        }
                        SectionHeader("Pausing")
                        GroupRow(
                            "Ask before pausing", first = true, last = false, fill = Palette.Card, subtitle = "Pausing takes a second tap, against accidents",
                            trailing = { CdSwitch(cfg.confirm, { cfg = cfg.copy(confirm = it) }) },
                        ) { cfg = cfg.copy(confirm = !cfg.confirm) }
                        GroupRow(
                            "Show a countdown notification", first = false, last = true, fill = Palette.Card, subtitle = "With a Resume button, also on the lock screen",
                            trailing = { CdSwitch(cfg.notify, { setNotify(it) }) },
                        ) { setNotify(!cfg.notify) }
                    }
                    // Background: on or off, then its effect and its shape (as the launcher's own background settings).
                    SectionHeader("Background")
                    GroupRow(
                        if (cfg.background) "On" else "Off", first = true, last = true, fill = Palette.Card,
                        titleColor = if (cfg.background) Palette.Teal else Palette.Text,
                        trailing = { CdSwitch(cfg.background, { cfg = cfg.copy(background = it) }) },
                    ) { cfg = cfg.copy(background = !cfg.background) }
                    val on = cfg.background
                    SectionHeader("Configuration")
                    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(Palette.Card)) {
                        Row(
                            Modifier.fillMaxWidth().clickable(enabled = on) { pick = "bgcolor" }.padding(horizontal = 16.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text("Background colour", color = if (on) Palette.Text else Palette.Muted, modifier = Modifier.weight(1f))
                            ColourSwatch(cfg.bgColor, WidgetTheme.of(this@WidgetConfigActivity, cfg.colours, dark), Modifier.size(width = 52.dp, height = 30.dp))
                        }
                        SliderRow("Alpha", cfg.opacity, 0..100, on) { cfg = cfg.copy(opacity = it) }
                        SliderRow("Corner radius", cfg.radius, 0..40, on) { cfg = cfg.copy(radius = it) }
                        SliderRow("Horizontal padding", cfg.padH, 4..28, on) { cfg = cfg.copy(padH = it) }
                        SliderRow("Vertical padding", cfg.padV, 4..28, on, last = true) { cfg = cfg.copy(padV = it) }
                    }
                    // Room for the floating Cancel / Save bar.
                    Spacer(Modifier.height(110.dp))
                }
            }
            Row(
                Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 14.dp)
                    .clip(RoundedCornerShape(50)).hazeEffect(haze, com.controldmanager.app.ui.Glass)
                    .border(1.dp, com.controldmanager.app.ui.GlassEdge, RoundedCornerShape(50)).padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(onClick = { finish() }) { Text("Cancel", color = Palette.Text, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)) }
                Box(Modifier.width(1.dp).height(22.dp).background(Palette.Outline))
                TextButton(onClick = { onSave(cfg) }, enabled = signedIn) {
                    Text("Save", color = Palette.Text, fontWeight = FontWeight.SemiBold, fontSize = 17.sp, modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp))
                }
            }
        }
        when (pick) {
            "metric" -> PickerDialog("Show", if (kind == WidgetKind.TOP) WidgetMetrics.filter { it.first != "total" } else WidgetMetrics, label = { it.second }, selected = { it.first == cfg.metric }, onDismiss = { pick = null }) {
                cfg = cfg.copy(metric = it.first)
            }
            "range" -> PickerDialog("Time range", WidgetRanges.map { it.first }, label = { rangeName(it) }, selected = { it == cfg.range }, onDismiss = { pick = null }) {
                cfg = cfg.copy(range = it)
            }
            "bgcolor" -> ColourDialog(cfg.bgColor, WidgetTheme.of(this, cfg.colours, dark), onDismiss = { pick = null }) { cfg = cfg.copy(bgColor = it) }
            "colours" -> PickerDialog("Colours", colourNames, label = { it.second }, selected = { it.first == cfg.colours }, onDismiss = { pick = null }) {
                // Wallpaper colours bring their own background, so a picked one gives way.
                cfg = if (it.first == WALLPAPER) cfg.copy(colours = it.first, bgColor = "auto") else cfg.copy(colours = it.first)
            }
            "profile" -> PickerDialog(
                "Profile", (if (kind == WidgetKind.PAUSE) emptyList() else listOf<Pair<String, String>?>(null)) + profiles.orEmpty(), label = { it?.second ?: "All profiles" },
                selected = { it?.first == cfg.profileId }, onDismiss = { pick = null },
            ) { cfg = cfg.copy(profileId = it?.first, profileName = it?.second) }
            "endpoint" -> PickerDialog(
                "Endpoint", listOf<Pair<String, String>?>(null) + endpoints.orEmpty(), label = { it?.second ?: "All endpoints" },
                selected = { it?.first == cfg.endpointId }, onDismiss = { pick = null },
            ) { cfg = cfg.copy(endpointId = it?.first, endpointName = it?.second) }
        }
    }
}

private val colourNames = listOf("app" to "Match app setting", "light" to "Light", "dark" to "Dark") +
    // Android 12 and newer make colours from the wallpaper.
    if (android.os.Build.VERSION.SDK_INT >= 31) listOf(WALLPAPER to "Wallpaper colours") else emptyList()

/** Background colours to pick from; "auto" is the theme's own card colour. */
private val BgColours = listOf("auto", "#111628", "#000000", "#2B2D31", "#1D3557", "#0E3B2E", "#2A1F4D", "#4A1F2A", "#FFFFFF", "#E8F5EE")

private fun swatchColour(key: String, t: WidgetTheme): Color =
    if (key == "auto") t.bg else runCatching { Color(android.graphics.Color.parseColor(key)) }.getOrDefault(Color.Black)

@Composable
private fun ColourSwatch(key: String, t: WidgetTheme, modifier: Modifier) {
    Box(modifier.clip(RoundedCornerShape(50)).background(swatchColour(key, t)).border(1.5.dp, Palette.Muted, RoundedCornerShape(50)), contentAlignment = Alignment.Center) {
        if (key == "auto") Text("Auto", fontSize = 10.sp, color = t.muted)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ColourDialog(selected: String, t: WidgetTheme, onDismiss: () -> Unit, onPick: (String) -> Unit) {
    CdDialog(
        onDismissRequest = onDismiss,
        title = { Text("Background colour") },
        text = {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                BgColours.forEach { key ->
                    Box(
                        Modifier.size(48.dp).clip(CircleShape).background(swatchColour(key, t))
                            .border(if (key == selected) 3.dp else 1.dp, if (key == selected) Palette.Teal else Palette.Muted, CircleShape)
                            .clickable { onPick(key); onDismiss() },
                        contentAlignment = Alignment.Center,
                    ) { if (key == "auto") Text("Auto", fontSize = 11.sp, color = t.muted) }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}

/** A label above a slider, in the Configuration list; [last] drops the divider under it. */
@Composable
private fun SliderRow(label: String, value: Int, range: IntRange, enabled: Boolean, last: Boolean = false, onChange: (Int) -> Unit) {
    androidx.compose.material3.HorizontalDivider(color = Palette.Outline, modifier = Modifier.padding(horizontal = 16.dp))
    Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = if (last) 8.dp else 4.dp)) {
        Text(label, color = if (enabled) Palette.Text else Palette.Muted)
        Slider(
            value = value.toFloat(), onValueChange = { onChange(it.toInt()) }, valueRange = range.first.toFloat()..range.last.toFloat(), enabled = enabled,
            colors = SliderDefaults.colors(thumbColor = Palette.Teal, activeTrackColor = Palette.Teal, inactiveTrackColor = Palette.Outline),
        )
    }
}

private fun rangeName(key: String) = when (key) {
    "1h" -> "Hour"; "24h" -> "Day"; "7d" -> "Week"; "30d" -> "Month"; "1y" -> "Year"; else -> key
}

/** Numbers for the preview until the real ones load. */
internal val SampleStats = WidgetStats(
    6_970, 25_230, 1_000, 33_200,
    listOf(110, 70, 60, 50, 60, 90, 170, 230, 250, 260, 300, 350, 380, 360, 330, 340, 370, 430, 480, 510, 480, 400, 270, 160).map { it.toLong() },
    listOf(700, 420, 320, 280, 300, 420, 640, 820, 900, 940, 1040, 1180, 1280, 1230, 1150, 1170, 1240, 1410, 1590, 1680, 1610, 1360, 1080, 600).map { it.toLong() },
    listOf(20, 15, 12, 10, 10, 20, 40, 60, 70, 80, 90, 110, 120, 115, 100, 105, 120, 140, 160, 170, 160, 130, 80, 40).map { it.toLong() },
)
