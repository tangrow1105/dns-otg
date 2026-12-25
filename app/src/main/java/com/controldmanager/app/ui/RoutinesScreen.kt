package com.controldmanager.app.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.navigation.NavHostController
import com.controldmanager.app.api.Device
import com.controldmanager.app.api.Profile
import com.controldmanager.app.routine.Routine
import com.controldmanager.app.routine.RoutineWorker
import com.controldmanager.app.routine.Routines

private val kinds = listOf(
    Routine.Kind.PAUSE to "Pause a profile", Routine.Kind.RESUME to "Resume a profile", Routine.Kind.SWITCH to "Switch an endpoint's profile", Routine.Kind.ANALYTICS to "Open Analytics",
)
private val lengths = listOf(15, 30, 60, 120, 240, 480, 1440)

/** Making and removing the shortcuts other apps can run (see [Routine]). */
@Composable
fun RoutinesScreen(nav: NavHostController) {
    val ctx = LocalContext.current
    val session = LocalSession.current
    var list by remember { mutableStateOf(Routines.all(ctx)) }
    val profiles = rememberLoader { session.api.profiles() }
    val devices = rememberLoader { session.api.devices() }
    // Making one is a few questions in a row: what, then which endpoint, which profile, and for how long.
    var step by remember { mutableStateOf<String?>(null) }
    var kind by remember { mutableStateOf(Routine.Kind.PAUSE) }
    var endpoint by remember { mutableStateOf<Device?>(null) }
    var profile by remember { mutableStateOf<Profile?>(null) }
    var deleting by remember { mutableStateOf<Routine?>(null) }

    fun create(minutes: Int = 0) {
        val r = Routine(java.util.UUID.randomUUID().toString(), kind, profile?.pk.orEmpty(), profile?.name.orEmpty(), endpoint?.pk.orEmpty(), endpoint?.name.orEmpty(), minutes)
        if (list.any { it.copy(id = "") == r.copy(id = "") }) { showToast(ctx, "You already have that one"); return }
        Routines.add(ctx, r)
        list = Routines.all(ctx)
        showToast(ctx, "\"${r.label}\" is ready")
    }

    Scaffold(topBar = { BackTopBar(nav, "Routine shortcuts") }, contentWindowInsets = WindowInsets(0)) { pad ->
        Box(Modifier.padding(pad).fillMaxSize().verticalScroll(rememberScrollState()), contentAlignment = Alignment.TopCenter) {
            Column(Modifier.widthIn(max = 640.dp).padding(horizontal = 16.dp).padding(bottom = 40.dp)) {
                Text(
                    "Ready-made actions for Samsung's Modes and Routines, your home screen and automation apps. In a routine, look under Apps for " +
                        "\"Open an app or do an app action\", then DNS OTG. You can also hold the app's icon.",
                    color = Palette.Muted, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(horizontal = 4.dp, vertical = 8.dp),
                )
                Spacer(Modifier.height(8.dp))
                list.forEachIndexed { i, r ->
                    var menu by remember(r.id) { mutableStateOf(false) }
                    Box {
                        GroupRow(
                            r.label, first = i == 0, last = i == list.lastIndex, fill = Palette.Card,
                            icon = { Icon(r.icon, null, tint = Palette.Teal) }, trailing = { Icon(Solar.MoreVert, "More", tint = Palette.Muted) },
                        ) { menu = true }
                        CdMenu(menu, { menu = false }) {
                            if (r.kind != Routine.Kind.ANALYTICS) CdMenuItem({ Text("Run it now") }, { menu = false; RoutineWorker.start(ctx, r.id) }, leadingIcon = { Icon(Solar.PlayCircle, null) })
                            if (ShortcutManagerCompat.isRequestPinShortcutSupported(ctx)) CdMenuItem(
                                { Text("Add to home screen") }, { menu = false; runCatching { ShortcutManagerCompat.requestPinShortcut(ctx, Routines.info(ctx, r), null) } }, leadingIcon = { Icon(Solar.PhoneAndroid, null) },
                            )
                            CdMenuItem({ Text("Delete") }, { menu = false; deleting = r }, leadingIcon = { Icon(Solar.Delete, null, tint = Palette.Red) })
                        }
                    }
                }
                Spacer(Modifier.height(16.dp))
                val full = list.size >= Routines.limit(ctx)
                CdButton("New shortcut", { step = "kind" }, Modifier.fillMaxWidth(), icon = Solar.Add, tint = Palette.Teal, enabled = !full)
                if (full) Text("Android allows ${Routines.limit(ctx)} per app. Delete one to make room.", color = Palette.Muted, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(8.dp))
                (profiles.error ?: devices.error)?.let { Text(it, color = Palette.Red, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(8.dp)) }
            }
        }
    }

    // A picker calls onPick, then onDismiss: closing only ends the questions when no next one was asked.
    fun close(from: String): () -> Unit = { if (step == from) step = null }
    when (step) {
        "kind" -> PickerDialog("What should it do?", kinds, label = { it.second }, selected = { false }, onDismiss = close("kind")) { (k, _) ->
            kind = k; endpoint = null; profile = null
            when (k) { Routine.Kind.ANALYTICS -> create(); Routine.Kind.SWITCH -> step = "endpoint"; else -> step = "profile" }
        }
        "endpoint" -> PickerDialog("Which endpoint?", devices.data.orEmpty(), label = { it.name }, selected = { false }, onDismiss = close("endpoint")) { endpoint = it; step = "profile" }
        "profile" -> PickerDialog(
            when (kind) { Routine.Kind.SWITCH -> "Switch to which profile?"; Routine.Kind.RESUME -> "Resume which profile?"; else -> "Pause which profile?" },
            profiles.data.orEmpty(), label = { it.name }, selected = { false }, onDismiss = close("profile"),
        ) { profile = it; if (kind == Routine.Kind.PAUSE) step = "length" else create() }
        "length" -> PickerDialog("For how long?", lengths, label = { Routine.duration(it) }, selected = { false }, onDismiss = close("length")) { create(it) }
    }
    deleting?.let { r ->
        ConfirmDialog(
            "Delete \"${r.label}\"?", "Routines and home screen icons that use it will stop working.", confirmLabel = "Delete", onDismiss = { deleting = null },
        ) { Routines.remove(ctx, r.id); list = Routines.all(ctx); deleting = null }
    }
}
