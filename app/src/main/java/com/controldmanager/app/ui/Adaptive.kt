package com.controldmanager.app.ui

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavHostController
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeEffect

/*
 * Bigger windows (tablets, Googlebook / ChromeOS, desktop mode). A phone-sized window keeps the floating bottom bar;
 * from tablet width the tabs move to a rail on the left, and wide windows show Profiles as a list beside the open
 * profile. Nothing changes on a phone.
 */

/** How the window is laid out: [rail] from 600dp wide, [twoPane] from 900dp, and Home in [threeColumns] from 1200dp. */
class WindowLayout(val rail: Boolean, val twoPane: Boolean, val threeColumns: Boolean = false) {
    companion object {
        fun of(width: Dp) = WindowLayout(rail = width >= 600.dp, twoPane = width >= 900.dp, threeColumns = width >= 1200.dp)
    }
}

val LocalWindowLayout = staticCompositionLocalOf { WindowLayout(rail = false, twoPane = false) }

/** Width the rail takes at the left edge, so content starts clear of it. */
val RailSpace = 96.dp

/**
 * List and detail side by side: the list opens items with [open] instead of navigating, and the detail closes itself
 * with [close] (e.g. after it was deleted). [selected] is the item showing on the right; [closed] counts closes, so
 * the list can reload after one.
 */
class DetailPane(val selected: String?, val open: (String) -> Unit, val close: () -> Unit, val closed: Int = 0)

val LocalDetailPane = compositionLocalOf<DetailPane?> { null }

/** True inside the right-hand pane: its top bar has no back arrow, since the list stays in view. */
val LocalInPane = compositionLocalOf { false }

/** Leaves a detail screen: closes the pane when it's shown beside the list, else goes back. */
@Composable
fun rememberLeave(nav: NavHostController): () -> Unit {
    val pane = LocalDetailPane.current
    val inPane = LocalInPane.current
    return { if (inPane && pane != null) pane.close() else if (nav.previousBackStackEntry != null) nav.popBackStack() }
}

private val RailItem = 64.dp

/** The tabs as a floating glass rail on the left, with the screen's main action (+) below them. */
@Composable
fun NavRail(items: List<NavItem>, selected: String?, fab: NavFab?, haze: HazeState, onSelect: (String) -> Unit) {
    val shape = RoundedCornerShape(40.dp)
    // The tabs are centred by themselves; the + hangs below them without pushing them up.
    Box(
        Modifier.fillMaxHeight().statusBarsPadding().navigationBarsPadding().padding(start = 12.dp, top = 12.dp, bottom = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        val index = items.indexOfFirst { it.route == selected }.coerceAtLeast(0)
        val indicatorY by animateDpAsState(
            RailItem * index, spring(dampingRatio = Spring.DampingRatioLowBouncy, stiffness = Spring.StiffnessMediumLow), label = "railIndicator",
        )
        Box(
            Modifier.width(72.dp).clip(shape).hazeEffect(haze, Glass).border(1.dp, GlassEdge, shape).padding(4.dp),
        ) {
            Box(
                Modifier.offset(y = indicatorY).fillMaxWidth().height(RailItem).clip(RoundedCornerShape(32.dp))
                    .background(Palette.Ink.copy(alpha = if (Palette.light) 0.08f else 0.16f)),
            )
            Column {
                items.forEach { t ->
                    val on = t.route == selected
                    val fg = animateCdColor(if (on) Palette.Text else Palette.Muted, tween(220), label = "railFg")
                    Column(
                        Modifier.fillMaxWidth().height(RailItem).clip(RoundedCornerShape(32.dp))
                            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { onSelect(t.route) },
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Icon(if (on) t.selectedIcon else t.icon, t.label, tint = fg, modifier = Modifier.size(22.dp))
                        Spacer(Modifier.height(2.dp))
                        Text(
                            t.label, color = fg, fontSize = 10.sp, lineHeight = 12.sp, maxLines = 1, textAlign = TextAlign.Center,
                            fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal,
                        )
                    }
                }
            }
        }
        // The + keeps its place while switching between two tabs that both have one.
        var shown by remember { mutableStateOf(fab) }
        LaunchedEffect(fab) { if (fab != null) shown = fab else { kotlinx.coroutines.delay(220); shown = null } }
        val f = fab ?: shown
        val railHeight = RailItem * items.size + 8.dp
        if (f != null) Box(
            Modifier.offset(y = railHeight / 2 + 12.dp + 30.dp).size(60.dp).clip(CircleShape).hazeEffect(haze, Glass).border(1.dp, GlassEdge, CircleShape).clickable(onClick = f.onClick),
            contentAlignment = Alignment.Center,
        ) { Icon(f.icon, f.label, tint = Palette.Teal, modifier = Modifier.size(26.dp)) }
    }
}

/** Reaches [by] past both sides, so a row's rounded tap highlight doesn't cut into what sits at its edges. */
internal fun Modifier.outset(by: androidx.compose.ui.unit.Dp): Modifier = layout { measurable, constraints ->
    val extra = by.roundToPx()
    val width = constraints.maxWidth + 2 * extra
    val placeable = measurable.measure(constraints.copy(minWidth = width, maxWidth = width))
    layout(constraints.maxWidth, placeable.height) { placeable.place(-extra, 0) }
}

/** Profiles on a wide window: the list on the left, the open profile on the right. */
@Composable
fun ProfilesTwoPane(nav: NavHostController) {
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    var closed by remember { mutableIntStateOf(0) }
    val pane = remember { DetailPane(null, { selected = it }, { selected = null; closed++ }) }
    val current = DetailPane(selected, pane.open, pane.close, closed)
    CompositionLocalProvider(LocalDetailPane provides current) {
        Row(Modifier.fillMaxSize()) {
            Box(Modifier.width(if (LocalWindowLayout.current.threeColumns) 420.dp else 380.dp).fillMaxHeight()) { ProfilesScreen(nav) }
            Box(Modifier.width(1.dp).fillMaxHeight().background(Palette.Outline.copy(alpha = 0.6f)))
            Box(Modifier.weight(1f).fillMaxHeight()) {
                val id = selected
                if (id == null) {
                    Column(Modifier.align(Alignment.Center).padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(Solar.Tuning, null, tint = Palette.Muted, modifier = Modifier.size(40.dp))
                        Spacer(Modifier.height(10.dp))
                        Text("Pick a profile to see its filters, services and rules", color = Palette.Muted, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center)
                    }
                } else CompositionLocalProvider(LocalInPane provides true) {
                    key(id) { ProfileScreen(nav, id) }
                }
            }
        }
    }
}

/**
 * Keyboard shortcuts for a hardware keyboard (Googlebook, tablets with a keyboard): MainActivity hands key presses
 * here, and the main screen sets [handler] while it's showing.
 */
object KeyShortcuts {
    var handler: ((android.view.KeyEvent) -> Boolean)? = null
    /** Ctrl+R on the screen in view, and Ctrl+F where there's something to type in but no search of its own. */
    var refresh: (() -> Unit)? = null
    var find: (() -> Unit)? = null
}

/** Makes Ctrl+R run [onRefresh] while this is shown. */
@Composable
fun RefreshShortcut(onRefresh: () -> Unit) {
    val latest by rememberUpdatedState(onRefresh)
    DisposableEffect(Unit) {
        val run = { latest() }
        KeyShortcuts.refresh = run
        // The next screen may have taken over already.
        onDispose { if (KeyShortcuts.refresh === run) KeyShortcuts.refresh = null }
    }
}

/** A mouse's right button (or a two-finger tap on a touchpad). */
fun Modifier.onRightClick(action: () -> Unit) = pointerInput(Unit) {
    awaitPointerEventScope {
        while (true) {
            val e = awaitPointerEvent(PointerEventPass.Initial)
            if (e.type == PointerEventType.Press && e.buttons.isSecondaryPressed) { e.changes.forEach { it.consume() }; action() }
        }
    }
}
