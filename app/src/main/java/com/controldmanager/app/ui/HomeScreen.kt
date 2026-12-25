@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package com.controldmanager.app.ui

import android.content.Context
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavHostController
import com.controldmanager.app.api.*
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

/** Whether this device's DNS goes through Control D. [checked] is false when there was no way to tell (offline). */
internal class DeviceLink(val checked: Boolean, val resolver: String?, val protocol: String?, val latencyMs: Int?)

internal class Day(val series: List<SeriesPoint>, val use: ActionUse, val change: Int?, val biggest: EndpointChange? = null)

/** The endpoint whose traffic changed most against the day before. */
internal class EndpointChange(val endpointId: String, val pct: Int)

/** One entry of "Recently blocked", with what blocked it already named. */
internal class BlockedSite(val domain: String, val endpointId: String, val profileId: String, val atSec: Long, val reason: String, val icon: ImageVector)

/** Everything Home shows; null while it's loading. */
internal class HomeState(
    val devices: List<Device>? = null, val devicesError: String? = null,
    val link: DeviceLink? = null, val latency: List<Pair<Long, Int>> = emptyList(), val pop: PopLocation? = null,
    val day: Day? = null, val dayError: String? = null,
    val gap: LotteryGap? = null, val blocked: List<BlockedSite>? = null,
)

/** Whether Home lists recently blocked sites (Preferences), for those who'd rather not have domains on the first page. */
object HomePrefs {
    private const val KEY = "home_show_blocked"
    private fun prefs(ctx: Context) = ctx.getSharedPreferences("controldmanager_ui", Context.MODE_PRIVATE)
    private var shown by mutableStateOf<Boolean?>(null)
    fun showBlocked(ctx: Context) = shown ?: prefs(ctx).getBoolean(KEY, true)
    fun setShowBlocked(ctx: Context, on: Boolean) { shown = on; prefs(ctx).edit().putBoolean(KEY, on).apply() }
}

/** Profiles that block Gambling but leave Lotteries open. */
internal class LotteryGap(val profiles: List<ProfileRef>)

private const val PREF_LOTTERY_HIDDEN = "home_lotteries_hidden"

/**
 * The first tab: whether this device uses Control D, the last 24 hours, the endpoints, and why a site won't load.
 * Notes appear only while there's something to do. What was loaded last shows straight away when coming back.
 */
@Composable
fun HomeScreen(nav: NavHostController, openTab: (String) -> Unit) {
    val session = LocalSession.current
    val ctx = LocalContext.current

    val devices = rememberKeptLoader("home.devices") { session.devicesWithActivity(regionOverride(ctx)) }
    val link = rememberKeptLoader("home.link") { loadLink(ctx, session) }
    val network = rememberKeptLoader("home.network") { session.api.network() }
    val day = rememberKeptLoader("home.day") { loadDay(session) }
    val showBlocked = HomePrefs.showBlocked(ctx)
    val blocked = rememberKeptLoader("home.blocked", showBlocked) { if (showBlocked) loadBlocked(session) else emptyList() }
    LiveRefresh(blocked, 30_000)
    LiveRefresh(devices, 60_000)
    LiveRefresh(link, 60_000)
    LiveRefresh(day, 60_000)

    val list = devices.data
    val profiles = list.orEmpty().flatMap { listOfNotNull(it.profile, it.profile2) }.distinctBy { it.pk }
    val gap = rememberKeptLoader("home.lotteries", profiles.map { it.pk }) { loadLotteryGap(session, profiles) }
    val loaders = listOf(devices, link, network, day, gap, blocked)
    // The spinner is for a pull only: loading in the background shouldn't pull the page down by itself.
    var pulled by remember { mutableStateOf(false) }
    val loading = loaders.any { it.loading }
    LaunchedEffect(loading) { if (!loading) pulled = false }
    // The latency widget's readings; read again with each new one.
    var readings by remember { mutableIntStateOf(0) }
    // On a new device there'd be no line for half an hour, so the first few readings are taken one after another.
    LaunchedEffect(link.data?.resolver) {
        if (link.data?.resolver == null) return@LaunchedEffect
        repeat((5 - com.controldmanager.app.widget.latencyReadings(ctx).size).coerceAtLeast(0)) {
            kotlinx.coroutines.delay(1_100)
            runCatching { latencyNow() }.getOrNull()?.let { com.controldmanager.app.widget.recordLatency(ctx, it, always = true); readings++ }
        }
    }
    val latency = remember(link.data, readings) { com.controldmanager.app.widget.latencyReadings(ctx) }
    val refresh = { pulled = true; loaders.forEach { it.reload() } }
    RefreshShortcut(refresh)

    HomePage(
        nav, openTab,
        HomeState(
            list, devices.error, link.data, latency, network.data?.let { n -> n.locations.firstOrNull { it.code == n.currentPop } },
            day.data, day.error, gap.data, blocked.data,
        ),
        showBlocked, refreshing = pulled && loading, onRefresh = refresh,
    )
}

/** Home itself, from what was loaded. One column on a phone, two on a tablet, three in a wide window. */
@Composable
internal fun HomePage(nav: NavHostController, openTab: (String) -> Unit, h: HomeState, showBlocked: Boolean, refreshing: Boolean, onRefresh: () -> Unit) {
    val ctx = LocalContext.current
    val prefs = remember { ctx.getSharedPreferences("controldmanager_ui", Context.MODE_PRIVATE) }
    var hidden by remember { mutableStateOf(prefs.getStringSet(PREF_LOTTERY_HIDDEN, null).orEmpty().toSet()) }
    val list = h.devices
    val pop = h.pop
    val endpoint = h.link?.resolver?.let { uid -> list?.firstOrNull { it.pk == uid || it.resolvers?.uid == uid } }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Home", fontWeight = FontWeight.SemiBold) },
                actions = { IconButton(onClick = { nav.navigate("account") }) { Icon(Solar.Settings, "Preferences") } },
                colors = cdTopBarColors(),
            )
        },
        contentWindowInsets = WindowInsets(0),
    ) { pad ->
        val scroll = rememberScrollState()
        PullToRefreshBox(
            isRefreshing = refreshing,
            onRefresh = onRefresh,
            modifier = Modifier.padding(pad).fillMaxSize(),
        ) {
            TopScrollFade(isScrolled = { scroll.value > 0 }) {
                val status: @Composable () -> Unit = { StatusCard(nav, h.link, endpoint, list, pop, h.latency) }
                val notes: @Composable () -> Unit = {
                    if (pop != null && !pop.healthy) NoteCard(
                        Solar.CloudOff, "Outage in ${pop.city}", "The Control D location serving you has a problem.", onHide = null,
                    ) { nav.navigate("network") }
                    val open = h.gap?.profiles.orEmpty().filter { it.pk !in hidden }
                    if (open.isNotEmpty()) NoteCard(
                        Solar.Ticket,
                        if (open.size == 1) "Lotteries is off in ${open[0].name}" else "Lotteries is off in ${open.size} profiles",
                        "Gambling no longer blocks most lottery sites.",
                        onHide = {
                            hidden = hidden + open.map { it.pk }
                            prefs.edit().putStringSet(PREF_LOTTERY_HIDDEN, hidden).apply()
                        },
                    ) { nav.navigate("profile/${open[0].pk}") }
                }
                val usage: @Composable () -> Unit = { DayCard(h.day, h.dayError, list) }
                val tiles: @Composable () -> Unit = { EndpointTiles(nav, list, h.devicesError) { openTab("endpoints") } }
                val check: @Composable () -> Unit = { SiteCheckCard(nav, endpoint ?: list?.firstOrNull { !it.resolvers?.uid.isNullOrBlank() }) }
                val recent: @Composable () -> Unit = { if (showBlocked) {
                    // As many as fill a tall window beside the other columns; five elsewhere.
                    val room = if (LocalWindowLayout.current.threeColumns) ((androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp - 220) / 61).coerceIn(5, 12) else 5
                    BlockedCard(h.blocked?.take(room), list)
                } }

                Box(Modifier.fillMaxSize().verticalScroll(scroll).padding(horizontal = 16.dp), contentAlignment = Alignment.TopCenter) {
                    val bottom = 16.dp + LocalBottomBarSpace.current
                    val layout = LocalWindowLayout.current
                    // Filled so the columns end up about as tall as each other.
                    val columns: List<List<@Composable () -> Unit>> = when {
                        layout.threeColumns -> listOf(listOf(status, notes, tiles, check), listOf(usage), listOf(recent)).let { if (showBlocked) it else listOf(listOf(status, notes, tiles), listOf(usage, check)) }
                        layout.twoPane -> listOf(listOf(status, notes, usage), listOf(recent, tiles, check))
                        else -> emptyList()
                    }
                    if (columns.isNotEmpty()) Row(
                        Modifier.widthIn(max = if (columns.size == 3) 2000.dp else 1200.dp).align(Alignment.TopStart).padding(top = 4.dp, bottom = bottom), horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        columns.forEach { cards -> Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) { cards.forEach { it() } } }
                    } else Column(
                        Modifier.widthIn(max = 640.dp).padding(top = 4.dp, bottom = bottom), verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) { status(); notes(); usage(); tiles(); check(); recent() }
                }
            }
        }
    }
}

private suspend fun loadLink(ctx: Context, session: Session): DeviceLink {
    val dns = try {
        loadStatus().dns
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (_: Exception) {
        return DeviceLink(false, null, null, null)
    }
    // The latency widget's chart is made of the app's own readings.
    dns.latencyMs?.let { com.controldmanager.app.widget.recordLatency(ctx, it) }
    // One missed check shouldn't raise an alarm: ask again, and look at Android's Private DNS, before saying "not using it".
    val resolver = dns.resolver ?: session.currentEndpointId(ctx, session.api.devices())
    return DeviceLink(true, resolver, dns.protocol, dns.latencyMs)
}

private suspend fun loadDay(session: Session): Day = coroutineScope {
    val region = session.analyticsRegion(null)
    val now = System.currentTimeMillis()
    val current = async { session.api.statSeries(region, TimeRange("24h", DAY_SEC, end = now), StatScope(), buckets = 24) }
    val before = async {
        runCatching { ActionUse.of(session.api.statSeries(region, TimeRange("24h", DAY_SEC, end = now - DAY_SEC * 1000), StatScope(), buckets = 24)).total }.getOrDefault(0L)
    }
    val trend = async { runCatching { session.api.statTrend(region, TimeRange("24h", DAY_SEC, end = now), StatScope()) }.getOrDefault(emptyList()) }
    val use = ActionUse.of(current.await())
    Day(current.await(), use, changePct(use.total, before.await()), biggestChange(trend.await()))
}

/**
 * The endpoint that grew or shrank most (by how many times, so doubling and halving weigh the same). Small endpoints jump
 * around for no reason, and ones that stopped are already listed as quiet, so neither counts; nor does a small change.
 */
internal fun biggestChange(trend: List<TrendItem>): EndpointChange? = trend
    .filter { it.baseline >= 100 && it.current > 0 && maxOf(it.baseline, it.current) >= 500 }
    .maxByOrNull { maxOf(it.current.toDouble() / it.baseline, it.baseline.toDouble() / it.current) }
    ?.let { EndpointChange(it.endpointId, changePct(it.current, it.baseline) ?: 0) }?.takeIf { kotlin.math.abs(it.pct) >= 25 }

/** The latest blocked sites, each once per endpoint, so one busy app can't fill the list. */
private suspend fun loadBlocked(session: Session): List<BlockedSite> {
    val log = session.api.activityLog(session.analyticsRegion(null), TimeRange("24h", DAY_SEC), 0, LogQuery(action = Do.BLOCK))
    return log.filter { it.domain.isNotBlank() }.distinctBy { it.domain to it.endpointId }.take(12).map { e ->
        val source = when (e.trigger) { "service" -> "svc"; "custom" -> "rules"; else -> e.trigger }
        val (icon, reason) = verdictReason(session, DomainVerdict(source, "0", e.triggerValue, null, null))
        BlockedSite(
            e.domain, e.endpointId, e.profileId, e.epochMs / 1000,
            // "Ads & Trackers - Balanced" is more than fits; which mode it was is in the log.
            reason.substringBefore(" - ").removePrefix("the ").replaceFirstChar { it.uppercase() }, icon,
        )
    }
}

private suspend fun loadLotteryGap(session: Session, profiles: List<ProfileRef>): LotteryGap = coroutineScope {
    LotteryGap(
        profiles.take(8).map { p -> async { p.takeIf { runCatching { lotteriesLeftOpen(session.api.nativeFilters(p.pk)) }.getOrNull() != null } } }
            .mapNotNull { it.await() },
    )
}

// ---------- This device ----------

@Composable
private fun StatusCard(
    nav: NavHostController, link: DeviceLink?, endpoint: Device?, devices: List<Device>?, pop: PopLocation?, latency: List<Pair<Long, Int>>,
) {
    val using = link?.resolver != null
    val color = when {
        link == null || !link.checked -> Palette.Muted
        using -> Palette.Teal
        else -> Palette.Orange
    }
    var choosing by remember { mutableStateOf(false) }
    Column(
        Modifier.fillMaxWidth().clip(CdShape).background(Palette.Card)
            .background(Brush.linearGradient(listOf(color.copy(alpha = 0.2f), Color.Transparent)))
            .then(if (endpoint != null) Modifier.clickable { nav.navigate("resolvers/${endpoint.pk}") } else Modifier)
            .padding(16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(60.dp).clip(CircleShape).background(color.copy(alpha = 0.08f)), contentAlignment = Alignment.Center) {
                Box(Modifier.size(48.dp).clip(CircleShape).background(color.copy(alpha = 0.14f)), contentAlignment = Alignment.Center) {
                    if (link == null) CircularProgressIndicator(Modifier.size(22.dp), color = color, strokeWidth = 2.dp)
                    else Icon(if (!link.checked) Solar.CloudOff else if (using) Solar.ShieldCheck else Solar.ShieldWarning, null, Modifier.size(28.dp), tint = color)
                }
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    when {
                        link == null -> "Checking this device…"
                        !link.checked -> "Couldn't check"
                        using -> "Using Control D"
                        else -> "Not using Control D"
                    },
                    fontSize = 19.sp, fontWeight = FontWeight.SemiBold,
                )
                Text(
                    when {
                        link == null -> "Is its DNS going through Control D?"
                        !link.checked -> "You may be offline. Pull down to try again."
                        endpoint != null -> listOfNotNull(endpoint.name, endpoint.profile?.name).joinToString(" · ")
                        using && devices != null -> "Through an endpoint that isn't in this account"
                        using -> "This device"
                        else -> "This device uses another DNS, so your filters don't apply here."
                    },
                    color = Palette.Muted, style = MaterialTheme.typography.bodyMedium, maxLines = 3, overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (using) {
            val chips = buildList {
                protocolShort(link?.protocol)?.let { add(it to Palette.Teal) }
                link?.latencyMs?.let { add("$it ms" to latencyColor(it)) }
                pop?.city?.takeIf { it.isNotBlank() }?.let { add(it to Palette.Muted) }
            }
            if (chips.isNotEmpty()) FlowRow(
                Modifier.padding(top = 12.dp, start = 74.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                chips.forEach { (text, c) ->
                    Text(
                        text, color = c, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, maxLines = 1,
                        modifier = Modifier.clip(CdPill).background(c.copy(alpha = 0.14f)).padding(horizontal = 10.dp, vertical = 4.dp),
                    )
                }
            }
            // A handful, or it isn't a line yet.
            val checks = latency.takeLast(24).map { it.second }
            if (checks.size >= 5) {
                Spacer(Modifier.height(12.dp))
                LatencyLine(checks, Modifier.fillMaxWidth().height(38.dp))
                Row(Modifier.fillMaxWidth().padding(top = 2.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Last ${checks.size} checks", style = MaterialTheme.typography.labelSmall, color = Palette.Muted)
                    Text("Usually ${com.controldmanager.app.widget.median(checks)} ms", style = MaterialTheme.typography.labelSmall, color = Palette.Muted)
                }
            }
        } else if (link?.checked == true && devices != null) {
            Spacer(Modifier.height(14.dp))
            CdButton(
                "Set up this device",
                { if (devices.isEmpty()) nav.navigate("endpoint/$NEW_ENDPOINT") else choosing = true },
                Modifier.fillMaxWidth(), icon = Solar.PhoneAndroid, tint = Palette.Orange, height = 46.dp, fontSize = 15.sp,
            )
        }
    }
    if (choosing) {
        // Android endpoints first: their page has "Use on this phone".
        val options = listOf<Device?>(null) + devices.orEmpty().sortedWith(compareByDescending<Device> { it.icon == "mobile-android" }.thenBy { it.name.lowercase() })
        PickerDialog(
            "Which endpoint is this device?", options, label = { it?.name ?: "New endpoint" }, selected = { false }, onDismiss = { choosing = false },
        ) { d -> nav.navigate(if (d == null) "endpoint/$NEW_ENDPOINT" else "resolvers/${d.pk}") }
    }
}

private fun protocolShort(p: String?) = when (p?.lowercase()) {
    "doh" -> "DoH"
    "doh3" -> "DoH3"
    "dot" -> "DoT"
    "doq" -> "DoQ"
    null, "" -> null
    else -> protocolName(p)
}

// ---------- Notes ----------

/** Something worth doing, opened with a tap. [onHide] puts it away for good. */
@Composable
private fun NoteCard(icon: ImageVector, title: String, text: String, onHide: (() -> Unit)?, onOpen: () -> Unit) {
    CdCard(Modifier.fillMaxWidth(), onClick = onOpen) {
        Row(Modifier.padding(start = 16.dp, top = 12.dp, bottom = 12.dp, end = if (onHide != null) 6.dp else 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(40.dp).clip(CircleShape).background(Palette.Orange.copy(alpha = 0.14f)), contentAlignment = Alignment.Center) {
                Icon(icon, null, Modifier.size(22.dp), tint = Palette.Orange)
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(title, fontWeight = FontWeight.SemiBold)
                Text(text, color = Palette.Muted, style = MaterialTheme.typography.bodySmall)
            }
            if (onHide != null) IconButton(onClick = onHide) { Icon(Solar.Close, "Hide this note", Modifier.size(18.dp), tint = Palette.Muted) }
            else Icon(Solar.ChevronRight, null, tint = Palette.Muted)
        }
    }
}

// ---------- Last 24 hours ----------

@Composable
private fun DayCard(d: Day?, error: String?, devices: List<Device>?) {
    // Statistics opens on the same 24 hours.
    CdCard(Modifier.fillMaxWidth(), onClick = { OpenRequest.stats("24h", DAY_SEC) }) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Last 24 hours", fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                Icon(Solar.ChevronRight, null, tint = Palette.Muted)
            }
            when {
                d == null && error != null -> Text(error, color = Palette.Muted, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 8.dp))
                d == null -> LinearProgressIndicator(Modifier.fillMaxWidth().padding(vertical = 20.dp))
                d.use.total == 0L -> Text(
                    "No queries yet. Usage shows here for endpoints with Analytics on.",
                    color = Palette.Muted, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 8.dp),
                )
                else -> {
                    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, itemVerticalAlignment = Alignment.Bottom) {
                        Row(verticalAlignment = Alignment.Bottom) {
                            Text(compact(d.use.total), fontSize = 32.sp, lineHeight = 40.sp, fontWeight = FontWeight.Bold)
                            Text(" queries", color = Palette.Muted, modifier = Modifier.padding(bottom = 6.dp))
                        }
                        d.change?.let { c ->
                            Text(
                                when { c > 0 -> "Up $c% on the day before"; c < 0 -> "Down ${-c}% on the day before"; else -> "Same as the day before" },
                                color = Palette.Muted, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(bottom = 8.dp),
                            )
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    MiniChart(d.series, Modifier.fillMaxWidth().height(84.dp))
                    Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("24 h ago", style = MaterialTheme.typography.labelSmall, color = Palette.Muted)
                        Text("Now", style = MaterialTheme.typography.labelSmall, color = Palette.Muted)
                    }
                    Spacer(Modifier.height(12.dp))
                    ActionSplit(d.use)
                    val device = d.biggest?.let { b -> devices?.firstOrNull { it.pk == b.endpointId } }
                    if (device != null) {
                        val pct = d.biggest.pct
                        Box(Modifier.padding(top = 12.dp).fillMaxWidth().height(1.dp).background(Palette.Outline.copy(alpha = 0.8f)))
                        Row(
                            Modifier.padding(top = 6.dp).fillMaxWidth().outset(8.dp).clip(cdShape(10)).clickable { OpenRequest.stats("24h", DAY_SEC, endpointId = device.pk) }.padding(horizontal = 8.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            DeviceGlyph(device.icon, 20)
                            Text("Biggest change", color = Palette.Muted, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 10.dp))
                            Text(
                                device.name, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                textAlign = androidx.compose.ui.text.style.TextAlign.End, modifier = Modifier.weight(1f),
                            )
                            Text(" ${if (pct > 0) "+" else ""}$pct%", fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodyMedium, color = if (pct > 0) Palette.Orange else Palette.Muted)
                        }
                    }
                }
            }
        }
    }
}

// ---------- Endpoints ----------

/** Endpoints that used to send queries but haven't for a day, the longest quiet first. */
internal fun quietEndpoints(devices: List<Device>, nowSec: Long): List<Device> =
    devices.filter { it.status == 1 && it.lastActivity in 1..(nowSec - DAY_SEC) }.sortedBy { it.lastActivity }

@Composable
private fun EndpointTiles(nav: NavHostController, devices: List<Device>?, error: String?, onOpenAll: () -> Unit) {
    val now = System.currentTimeMillis() / 1000
    val known = devices != null && (devices.isEmpty() || devices.any { it.activityLoaded })
    val quiet = quietEndpoints(devices.orEmpty(), now)
    val active = devices.orEmpty().count { it.lastActivity > now - DAY_SEC }
    var showQuiet by remember { mutableStateOf(false) }
    // Both as tall as the taller one.
    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Tile(
            Solar.Devices, Palette.Teal,
            when { devices == null -> "-"; known -> "$active"; else -> "${devices.size}" },
            if (known) "of ${devices.orEmpty().size}" else "",
            when { devices == null -> error ?: "Loading endpoints…"; known -> "endpoints active"; else -> "endpoints" },
            Modifier.weight(1f), onOpenAll,
        )
        Tile(
            if (known && quiet.isEmpty()) Solar.CheckCircle else Solar.PauseCircle, if (quiet.isEmpty()) Palette.Muted else Palette.Orange,
            if (known) "${quiet.size}" else "-", "quiet",
            when { !known -> "No activity to show"; quiet.isEmpty() -> "Nothing went silent"; quiet.size == 1 -> quiet[0].name; else -> "${quiet[0].name}, +${quiet.size - 1}" },
            Modifier.weight(1f), if (quiet.isEmpty()) null else ({ showQuiet = true }),
        )
    }
    if (showQuiet) CdSheet(onDismissRequest = { showQuiet = false }) {
        Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 24.dp).verticalScroll(rememberScrollState())) {
            Text("Quiet endpoints", style = MaterialTheme.typography.titleLarge)
            Text("No queries for a day or more.", color = Palette.Muted, style = MaterialTheme.typography.bodyMedium)
            Spacer(Modifier.height(12.dp))
            quiet.forEachIndexed { i, d ->
                GroupRow(
                    d.name, first = i == 0, last = i == quiet.lastIndex, subtitle = "Last seen ${activityAge(d.lastActivity, now)} ago",
                    icon = { DeviceGlyph(d.icon, 22) }, trailing = { Icon(Solar.ChevronRight, null, tint = Palette.Muted) },
                ) { showQuiet = false; nav.navigate("resolvers/${d.pk}") }
            }
        }
    }
}

@Composable
private fun Tile(icon: ImageVector, color: Color, big: String, unit: String, text: String, modifier: Modifier, onClick: (() -> Unit)?) {
    CdCard(modifier.fillMaxHeight(), onClick = onClick) {
        Column(Modifier.padding(16.dp)) {
            Icon(icon, null, Modifier.size(24.dp), tint = color)
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.Bottom) {
                Text(big, fontSize = 24.sp, lineHeight = 30.sp, fontWeight = FontWeight.Bold)
                if (unit.isNotEmpty()) Text(" $unit", color = Palette.Muted, modifier = Modifier.padding(bottom = 3.dp))
            }
            Text(text, color = Palette.Muted, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

// ---------- Recently blocked ----------

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun BlockedCard(sites: List<BlockedSite>?, devices: List<Device>?) {
    val ctx = LocalContext.current
    val runner = rememberRunner()
    var allowing by remember { mutableStateOf<BlockedSite?>(null) }
    CdCard(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().clickable { OpenRequest.stats("24h", DAY_SEC, search = "", blockedOnly = true) }.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Recently blocked", fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            Icon(Solar.ChevronRight, "All blocked queries", tint = Palette.Muted)
        }
        when {
            sites == null -> LinearProgressIndicator(Modifier.fillMaxWidth().padding(16.dp))
            sites.isEmpty() -> Text(
                "Nothing blocked in the last 24 hours. This needs endpoints with Full Analytics.",
                color = Palette.Muted, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
            )
            else -> Column(Modifier.padding(horizontal = 6.dp).padding(bottom = 8.dp)) {
                sites.forEach { site ->
                    var menu by remember(site.domain, site.endpointId) { mutableStateOf(false) }
                    val device = devices?.firstOrNull { it.pk == site.endpointId }
                    val openLog = { OpenRequest.stats("24h", DAY_SEC, search = site.domain) }
                    Box {
                        Row(
                            Modifier.fillMaxWidth().clip(cdShape(14)).onRightClick { menu = true }
                                .combinedClickable(onClick = openLog, onLongClick = { menu = true }, onLongClickLabel = "More")
                                .padding(horizontal = 10.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(Modifier.size(36.dp).clip(CircleShape).background(StatBlocked.copy(alpha = 0.13f)), contentAlignment = Alignment.Center) {
                                Icon(site.icon, null, Modifier.size(18.dp), tint = Palette.Red)
                            }
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(site.domain, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(site.reason + if (device != null) " · " else "", color = Palette.Muted, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                                    if (device != null) {
                                        DeviceGlyph(device.icon, 13, Palette.Muted)
                                        Text(" ${device.name}", color = Palette.Muted, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                                    }
                                }
                            }
                            activityAge(site.atSec, LocalNowSec.current)?.let { Text(it, color = Palette.Muted, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(start = 8.dp)) }
                        }
                        CdMenu(menu, { menu = false }) {
                            CdMenuItem({ Text("Open in log") }, { menu = false; openLog() }, leadingIcon = { Icon(Solar.ListAlt, null) })
                            // Not over a rule of your own: a second one for the same domain would clash with it.
                            if (site.icon !== Solar.Rules) CdMenuItem({ Text("Allow it") }, { menu = false; allowing = site }, leadingIcon = { Icon(Solar.CheckCircle, null, tint = Palette.Teal) })
                            CdMenuItem({ Text("Copy domain") }, { menu = false; copyToClipboard(ctx, "Domain", site.domain) }, leadingIcon = { Icon(Solar.ContentCopy, null) })
                        }
                    }
                }
            }
        }
    }
    allowing?.let { site ->
        CreateRuleFromLogDialog(
            listOf(site.domain), initialProfileId = site.profileId.ifBlank { devices?.firstOrNull { it.pk == site.endpointId }?.profile?.pk }, runner = runner,
            onDismiss = { allowing = null }, initialAction = Do.BYPASS,
        )
    }
}

// ---------- Site won't load? ----------

private class SiteAnswer(val result: DomainTestResult, val icon: ImageVector?, val reason: String?)

/** The Domain Test in one step: type a site, see what blocks it, and allow it from here. */
@Composable
private fun SiteCheckCard(nav: NavHostController, endpoint: Device?) {
    val session = LocalSession.current
    val focus = LocalFocusManager.current
    val scope = rememberCoroutineScope()
    val runner = rememberRunner()
    var domain by rememberSaveable { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var answer by remember { mutableStateOf<SiteAnswer?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var allowing by remember { mutableStateOf(false) }
    val name = normalizeDomain(domain)
    // Ctrl+F lands here.
    val field = remember { androidx.compose.ui.focus.FocusRequester() }
    DisposableEffect(field) {
        val find = { runCatching { field.requestFocus() }; Unit }
        KeyShortcuts.find = find
        onDispose { if (KeyShortcuts.find === find) KeyShortcuts.find = null }
    }

    fun check() {
        val uid = endpoint?.resolvers?.uid ?: return
        if (name.isEmpty() || busy) return
        focus.clearFocus()
        busy = true; error = null; answer = null
        scope.launch {
            try {
                val r = session.api.domainTest(uid, name, "A")
                val why = r.verdict?.let { verdictReason(session, it) }
                answer = SiteAnswer(r, why?.first, why?.second)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                error = e.message ?: "Couldn't reach Control D"
            } finally {
                busy = false
            }
        }
    }

    CdCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            Text("Site won't load?", fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(10.dp))
            CdTextField(
                domain, { domain = it; answer = null; error = null },
                placeholder = { Text("Type a domain to see why") },
                trailingIcon = {
                    // Clear, then search: the ✕ is there as soon as there's something to clear.
                    Row(Modifier.padding(end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (domain.isNotEmpty()) IconButton(onClick = { domain = ""; answer = null; error = null }, enabled = !busy, modifier = Modifier.size(40.dp)) {
                            Icon(Solar.Close, "Clear", Modifier.size(20.dp), tint = Palette.Muted)
                        }
                        val ready = name.isNotEmpty() && endpoint != null
                        IconButton(onClick = { check() }, enabled = ready && !busy, modifier = Modifier.size(40.dp)) {
                            if (busy) CircularProgressIndicator(Modifier.size(20.dp), color = Palette.Teal, strokeWidth = 2.dp)
                            else Icon(Solar.MagnifierCheck, "Check", tint = if (ready) Palette.Teal else Palette.Muted)
                        }
                    }
                },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { check() }),
                modifier = Modifier.fillMaxWidth().focusRequester(field),
            )
            error?.let { Text(it, color = Palette.Red, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 10.dp)) }
            answer?.let { a ->
                val v = a.result.verdict
                val (title, color) = when {
                    v == null && a.result.rcode == 0 -> "Nothing is blocking it" to Palette.Bypass
                    v == null -> "It didn't resolve (${rcodeNames[a.result.rcode] ?: "RCODE ${a.result.rcode}"})" to Palette.Orange
                    v.action == "0" -> "Blocked by ${a.reason}" to StatBlocked
                    v.action == "1" -> "Allowed by ${a.reason}" to Palette.Bypass
                    v.action == "2" || v.action == "3" -> "Redirected by ${a.reason}" to StatRedirected
                    else -> "Control D returned an error" to Palette.Orange
                }
                Row(Modifier.padding(top = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(40.dp).clip(CircleShape).background(color.copy(alpha = 0.14f)), contentAlignment = Alignment.Center) {
                        Icon(a.icon ?: if (a.result.rcode == 0) Solar.CheckCircle else Solar.DangerTriangle, null, Modifier.size(20.dp), tint = color)
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(title, fontWeight = FontWeight.SemiBold)
                        Text(
                            when {
                                v == null && a.result.rcode == 0 -> "Control D answers it normally, so the problem is likely the site or your connection."
                                v == null -> "Check the spelling. The site may also be down."
                                else -> "Checked on ${endpoint?.name.orEmpty()}"
                            },
                            color = Palette.Muted, style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CdButton("See details", { nav.navigate("domain-test?name=${Uri.encode(name)}") }, Modifier.weight(1f), height = 44.dp, fontSize = 14.sp)
                    // A rule of your own that blocks it is changed in Rules: a second one for the same domain would clash with it.
                    if (v?.action == "0" && v.source != "rules" && v.source != "grules")
                        CdButton("Allow it", { allowing = true }, Modifier.weight(1f), tint = Palette.Teal, height = 44.dp, fontSize = 14.sp, busy = runner.busy)
                }
            }
        }
    }
    val test = answer?.result
    if (allowing && test != null) CreateRuleFromLogDialog(
        listOf(name), initialProfileId = test.verdict?.profileId ?: endpoint?.profile?.pk, runner = runner,
        onDismiss = { allowing = false }, initialAction = Do.BYPASS, onCreated = { answer = null },
    )
}
