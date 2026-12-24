@file:OptIn(ExperimentalMaterial3Api::class)

package com.controldmanager.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.ui.text.style.TextAlign
import com.controldmanager.app.R
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.sp
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.alpha
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.controldmanager.app.api.ControlDApi
import com.controldmanager.app.api.Session
import com.controldmanager.app.api.TokenStore
import kotlinx.coroutines.launch
import dev.chrisbanes.haze.hazeSource
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun CdApp() {
    CdTheme {
        val ctx = LocalContext.current
        var session by remember {
            mutableStateOf(TokenStore.load(ctx)?.let { (t, org) -> Session(ControlDApi(t, org), org) })
        }
        val snackbar = remember { SnackbarHostState() }
        // The last crash, if there was one: shown once so it can be copied into a bug report.
        var crash by remember { mutableStateOf(com.controldmanager.app.CrashLog.read(ctx)) }
        crash?.let { report ->
            val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
            fun close() { com.controldmanager.app.CrashLog.clear(ctx); crash = null }
            CdDialog(
                onDismissRequest = { close() },
                title = { Text("DNS OTG crashed last time") },
                text = {
                    Column {
                        Text("Sorry about that. Copy the details below and send them to the developer, so it can be fixed.", color = Palette.Muted)
                        Spacer(Modifier.height(10.dp))
                        Text(
                            report, style = MaterialTheme.typography.labelSmall, fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                            modifier = Modifier.heightIn(max = 260.dp).verticalScroll(rememberScrollState()),
                        )
                    }
                },
                confirmButton = {
                    TextButton(onClick = { clipboard.setText(androidx.compose.ui.text.AnnotatedString(report)); showToast(ctx, "Copied"); close() }) { Text("Copy") }
                },
                dismissButton = { TextButton(onClick = { close() }) { Text("Close") } },
            )
        }
        CompositionLocalProvider(LocalSnackbar provides snackbar) {
            val s = session
            if (s == null) {
                LoginScreen(onLoggedIn = { token, org ->
                    TokenStore.save(ctx, token, org)
                    session = Session(ControlDApi(token, org), org)
                    com.controldmanager.app.widget.refreshAllWidgets(ctx)
                })
            } else {
                CompositionLocalProvider(LocalSession provides s) {
                    ProvideTickingClock {
                        MainScaffold(onLogout = {
                            TokenStore.clear(ctx)
                            session = null
                            com.controldmanager.app.widget.refreshAllWidgets(ctx)
                        })
                    }
                }
            }
        }
    }
}

private val tabs = listOf(
    NavItem("home", "Home", Solar.SmartHome, Solar.SmartHome),
    NavItem("profiles", "Profiles", Solar.Tuning, Solar.TuningSelected),
    NavItem("endpoints", "Endpoints", Solar.Devices, Solar.DevicesSelected),
    NavItem("analytics", "Analytics", Solar.Insights, Solar.InsightsSelected),
)

@Composable
private fun MainScaffold(onLogout: () -> Unit) {
    val nav = rememberNavController()
    val entry by nav.currentBackStackEntryAsState()
    val route = entry?.destination?.route
    val snackbar = LocalSnackbar.current
    val fabState = remember { NavFabState() }
    val haze = remember { dev.chrisbanes.haze.HazeState() }
    val menuHost = remember { MenuHostState() }
    val sheetHost = remember { SheetHostState() }
    val actionBarHost = remember { ActionBarHostState() }
    val searchHost = remember { SearchHostState() }
    val dialogHost = remember { DialogHostState() }
    DisposableEffect(snackbar) { AppToast.host = snackbar; onDispose { if (AppToast.host === snackbar) AppToast.host = null } }
    // GitHub installs: mention a newer release once per version (it also stays listed in Preferences).
    val updCtx = LocalContext.current
    val updUri = LocalUriHandler.current
    LaunchedEffect(Unit) {
        val r = AppUpdates.check(updCtx).release ?: return@LaunchedEffect
        val seen = updCtx.getSharedPreferences("controldmanager_ui", android.content.Context.MODE_PRIVATE)
        if (seen.getString("update_toast_for", null) == r.version) return@LaunchedEffect
        seen.edit().putString("update_toast_for", r.version).apply()
        val res = snackbar.showSnackbar("DNS OTG ${r.version} is available", actionLabel = "Download", duration = SnackbarDuration.Long)
        if (res == SnackbarResult.ActionPerformed) runCatching { updUri.openUri(r.downloadUrl) }
    }
    val onTab = tabs.any { it.route == route }
    val navInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    // Tablet and desktop windows: the tabs move to a rail on the left (see Adaptive.kt).
    val windowWidth = androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp.dp
    val layout = WindowLayout.of(windowWidth)
    val rail = layout.rail
    fun goTab(r: String) = nav.navigate(r) {
        popUpTo(nav.graph.startDestinationId) { saveState = true }
        launchSingleTop = true
        restoreState = true
    }
    // Hardware keyboard: Ctrl+1 to 4 switch tabs, Ctrl+N is the screen's +, Ctrl+F searches.
    DisposableEffect(nav) {
        KeyShortcuts.handler = { e ->
            if (e.action != android.view.KeyEvent.ACTION_DOWN || !e.isCtrlPressed) false
            else when (e.keyCode) {
                in android.view.KeyEvent.KEYCODE_1..android.view.KeyEvent.KEYCODE_4 -> { goTab(tabs[e.keyCode - android.view.KeyEvent.KEYCODE_1].route); true }
                android.view.KeyEvent.KEYCODE_N -> {
                    val f = searchHost.active?.action ?: nav.currentBackStackEntry?.destination?.route?.let { fabState.fabs[it] }
                    f?.onClick?.invoke(); f != null
                }
                android.view.KeyEvent.KEYCODE_F -> { searchHost.active?.state?.let { it.open = true; true } ?: false }
                else -> false
            }
        }
        onDispose { KeyShortcuts.handler = null }
    }

    // Tab screens draw under a floating pill nav; they leave LocalBottomBarSpace free at the end of their lists.
    CompositionLocalProvider(
        LocalNavFab provides fabState,
        LocalHaze provides haze,
        LocalMenuHost provides menuHost,
        LocalSheetHost provides sheetHost,
        LocalActionBarHost provides actionBarHost,
        LocalSearchHost provides searchHost,
        LocalDialogHost provides dialogHost,
        LocalBottomBarSpace provides if (onTab && !rail) FloatingNavHeight + navInset else 0.dp,
        LocalWindowLayout provides layout,
    ) {
    // A widget was tapped: go to Analytics, which then shows Statistics for the widget's range.
    LaunchedEffect(OpenRequest.statsRange) {
        if (OpenRequest.statsRange != null) nav.navigate("analytics") {
            popUpTo(nav.graph.startDestinationId) { saveState = true }
            launchSingleTop = true
        }
    }
    // Themed root background, so screens without their own (e.g. Preferences) follow light / dark.
    Box(Modifier.fillMaxSize().background(Palette.Bg)) {
        // Screens end above the keyboard, so the field being typed in scrolls into view instead of hiding under it.
        NavHost(nav, startDestination = "home", modifier = Modifier.fillMaxSize().imePadding().hazeSource(haze)) {
            composable("home") { TabPage(rail) { HomeScreen(nav) { goTab(it) } } }
            composable("profiles") { TabPage(rail) { if (layout.twoPane) ProfilesTwoPane(nav) else ProfilesScreen(nav) } }
            composable("endpoints") { TabPage(rail) { EndpointsScreen(nav) } }
            composable("analytics") { TabPage(rail) { AnalyticsScreen(nav) } }
            composable("account") { AccountScreen(nav, onLogout) }
            composable("billing") { BillingScreen(nav) }
            composable(
                "domain-test?name={name}",
                arguments = listOf(navArgument("name") { type = NavType.StringType; nullable = true; defaultValue = null }),
            ) { DomainTestScreen(nav, it.arguments?.getString("name")) }
            composable("network") { NetworkScreen(nav) }
            composable("account-settings") { AccountSettingsScreen(nav) }
            composable("profile/{id}", arguments = listOf(navArgument("id") { type = NavType.StringType })) {
                ProfileScreen(nav, it.arguments!!.getString("id")!!)
            }
            composable(
                "folder/{pid}/{fid}",
                arguments = listOf(navArgument("pid") { type = NavType.StringType }, navArgument("fid") { type = NavType.IntType }),
            ) {
                FolderScreen(nav, it.arguments!!.getString("pid")!!, it.arguments!!.getInt("fid"))
            }
            composable("endpoint/{id}", arguments = listOf(navArgument("id") { type = NavType.StringType })) {
                EndpointScreen(nav, it.arguments!!.getString("id")!!)
            }
            composable("access/{id}", arguments = listOf(navArgument("id") { type = NavType.StringType })) {
                EndpointAccessScreen(nav, it.arguments!!.getString("id")!!)
            }
            composable("resolvers/{id}", arguments = listOf(navArgument("id") { type = NavType.StringType })) {
                EndpointResolversScreen(nav, it.arguments!!.getString("id")!!)
            }
        }
        // Fade under the floating bars (nav bar, action bar, search) so content scrolls away beneath them.
        val scrimAlpha by androidx.compose.animation.core.animateFloatAsState(
            if ((onTab && !rail) || actionBarHost.bars.isNotEmpty() || searchHost.active != null) 1f else 0f, androidx.compose.animation.core.tween(220), label = "bottomScrim",
        )
        if (scrimAlpha > 0f) Box(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                .height(with(androidx.compose.ui.platform.LocalDensity.current) { WindowInsets.navigationBars.getBottom(this).toDp() } + 120.dp)
                .alpha(scrimAlpha)
                .background(androidx.compose.ui.graphics.Brush.verticalGradient(listOf(Palette.Bg.copy(alpha = 0f), Palette.Bg.copy(alpha = 0.75f), Palette.Bg))),
        )
        Column(
            Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            // The floating search bar takes the nav bar's place while open.
            if (onTab && !rail && !(searchHost.expanded && searchHost.active?.collapsed == false)) FloatingNavBar(tabs, route, route?.let { fabState.fabs[it] }, haze) { goTab(it) }
        }
        if (onTab && rail) Box(Modifier.align(Alignment.CenterStart)) { NavRail(tabs, route, route?.let { fabState.fabs[it] }, haze) { goTab(it) } }
        ActionBarOverlay(actionBarHost, haze, hidden = (onTab && !rail) || searchHost.expanded)
        SearchOverlay(searchHost, haze, onTab = onTab && !rail)
        SheetOverlay(sheetHost, haze)
        MenuOverlay(menuHost, haze)
        DialogOverlay(dialogHost, haze)
        // Toasts sit above every layer: over sheets and dialogs they show at the top of the screen,
        // otherwise just above the bottom bar (nav bar or the floating action/search bar).
        val coveredBottom = dialogHost.dialogs.isNotEmpty() || sheetHost.sheet != null
        val barAbove = when {
            onTab && !rail && !searchHost.expanded -> FloatingNavHeight
            actionBarHost.bars.isNotEmpty() || searchHost.active != null -> 74.dp
            else -> 0.dp
        }
        // Raw status-bar height (an outer layout has already consumed the inset).
        val density = androidx.compose.ui.platform.LocalDensity.current
        val statusTop = with(density) { WindowInsets.statusBars.getTop(density).toDp() }
        Box(
            Modifier.fillMaxSize().then(if (coveredBottom) Modifier.padding(top = statusTop + 12.dp) else Modifier.navigationBarsPadding().imePadding().padding(bottom = 10.dp + barAbove)),
            contentAlignment = if (coveredBottom) Alignment.TopCenter else Alignment.BottomCenter,
        ) { SnackbarHost(snackbar) { GlassToast(it, haze) } }
    }
    }
}

/** A tab's screen; with the rail showing it starts to the right of it. */
@Composable
private fun TabPage(rail: Boolean, content: @Composable () -> Unit) {
    Box(Modifier.fillMaxSize().padding(start = if (rail) RailSpace else 0.dp)) { content() }
}

@Composable
fun BackTopBar(nav: NavHostController, title: String, subtitle: String? = null, actions: @Composable RowScope.() -> Unit = {}) {
    TopAppBar(
        title = {
            Column {
                Text(title, fontWeight = FontWeight.SemiBold, maxLines = 1)
                subtitle?.let { Text(it, style = MaterialTheme.typography.labelMedium, color = Palette.Muted, maxLines = 1) }
            }
        },
        // A second tap while the screen slides away would pop the screen under it too, down to an empty app.
        // Beside the list on a wide window there's nothing to go back to: the list is already in view.
        navigationIcon = { if (!LocalInPane.current) IconButton(onClick = { if (nav.previousBackStackEntry != null) nav.popBackStack() }) { Icon(Solar.ArrowBack, "Back") } },
        actions = actions,
        colors = cdTopBarColors(),
    )
}

// ---------- Login ----------

@Composable
private fun LoginScreen(onLoggedIn: (String, String?) -> Unit) {
    var token by remember { mutableStateOf("") }
    var org by remember { mutableStateOf("") }
    var show by remember { mutableStateOf(false) }
    var manual by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var clipToken by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val uri = LocalUriHandler.current
    val ctx = LocalContext.current

    fun connect(t: String) {
        busy = true; error = null
        scope.launch {
            try {
                ControlDApi(t, org.ifBlank { null }).user()
                onLoggedIn(t, org.ifBlank { null })
            } catch (e: Exception) {
                error = "Couldn't sign in: ${e.message}"
            } finally {
                busy = false
            }
        }
    }

    // Coming back from the browser with a token copied: offer it straight away.
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val obs = androidx.lifecycle.LifecycleEventObserver { _, e ->
            if (e == androidx.lifecycle.Lifecycle.Event.ON_RESUME) scope.launch {
                kotlinx.coroutines.delay(400) // the clipboard is readable once the window has focus
                val cm = ctx.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                val text = runCatching { cm.primaryClip?.getItemAt(0)?.coerceToText(ctx)?.toString()?.trim() }.getOrNull()
                // Control D tokens are "api." plus a long random part, so domains and other text don't match.
                clipToken = text?.takeIf { Regex("^api\\.[A-Za-z0-9_-]{16,128}$").matches(it) }
            }
        }
        lifecycle.addObserver(obs)
        onDispose { lifecycle.removeObserver(obs) }
    }

    // Sign-in happens on Control D's own dashboard in the user's browser (any account type, 2FA and passkeys
    // included); the app only ever gets the API token they create there.
    fun openDashboard() {
        manual = true
        runCatching {
            androidx.browser.customtabs.CustomTabsIntent.Builder()
                .setDefaultColorSchemeParams(
                    androidx.browser.customtabs.CustomTabColorSchemeParams.Builder()
                        .setToolbarColor(android.graphics.Color.parseColor("#080B17")).build(),
                )
                .setShowTitle(true)
                .build()
                .launchUrl(ctx, android.net.Uri.parse("https://controld.com/dashboard/api"))
        }.onFailure { uri.openUri("https://controld.com/dashboard/api") }
    }

    Scaffold { pad ->
        Column(
            Modifier.padding(pad).consumeWindowInsets(pad).imePadding().fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
            verticalArrangement = Arrangement.Center,
        ) {
            Icon(painterResource(R.drawable.app_logo), null, tint = Palette.Teal, modifier = Modifier.size(44.dp, 52.dp))
            Spacer(Modifier.height(18.dp))
            Text("DNS OTG", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
            Text("Manage your Control D profiles and endpoints on the go.", color = Palette.Muted)
            Text("Unofficial app, not affiliated with Control D.", color = Palette.Muted, style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(top = 6.dp))
            Spacer(Modifier.height(28.dp))

            clipToken?.let { t ->
                GroupRow(
                    "Use the copied token?", first = true, last = true, fill = Palette.Card,
                    subtitle = "A token is on your clipboard (…${t.takeLast(4)}).",
                    icon = { Icon(Solar.ContentPaste, null, tint = Palette.Teal) },
                    trailing = { CdButton("Use", { connect(t) }, busy = busy, tint = Palette.Teal, height = 38.dp, fontSize = 14.sp) },
                )
                Spacer(Modifier.height(16.dp))
            }

            // How to get a token, always in view.
            Column(
                Modifier.fillMaxWidth().clip(CdShape).background(Palette.Card).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text("Sign in with an API token", fontWeight = FontWeight.SemiBold)
                listOf(
                    "Tap Open Control D. The dashboard opens in your browser; sign in there if it asks (email, Google or SSO all work).",
                    "Tap + to create a token, choose Write, then copy it.",
                    "Come back here and tap Use on the copied token, or paste it below.",
                ).forEachIndexed { i, step ->
                    Row(verticalAlignment = Alignment.Top) {
                        Box(Modifier.size(24.dp).clip(androidx.compose.foundation.shape.CircleShape).background(Palette.Teal.copy(alpha = 0.18f)), contentAlignment = Alignment.Center) {
                            Text("${i + 1}", color = Palette.Teal, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                        }
                        Spacer(Modifier.width(10.dp))
                        Text(step, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
            CdButton(
                "Open Control D", { openDashboard() }, Modifier.fillMaxWidth(),
                iconContent = { Icon(painterResource(R.drawable.ic_sign_in), null, tint = Palette.Teal, modifier = Modifier.size(22.dp)) },
                tint = Palette.Teal, height = 56.dp,
            )

            error?.let {
                Spacer(Modifier.height(12.dp))
                Text(it, color = Palette.Red, style = MaterialTheme.typography.bodySmall)
            }

            // The token box comes up once the browser has been opened (or for someone who already has a token).
            if (!manual) TextButton(onClick = { manual = true }, modifier = Modifier.align(Alignment.CenterHorizontally).padding(top = 8.dp)) {
                Text("Paste an API token", color = Palette.Muted)
            }
            androidx.compose.animation.AnimatedVisibility(manual) {
                Column(Modifier.padding(top = 16.dp)) {
                    CdTextField(
                        token, { token = it.trim(); error = null },
                        label = { Text("API token") },
                        singleLine = true,
                        visualTransformation = if (show) VisualTransformation.None else PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        trailingIcon = {
                            IconButton(onClick = { show = !show }) {
                                Icon(if (show) Solar.EyeClosed else Solar.Visibility, null)
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(8.dp))
                    CdTextField(
                        org, { org = it.trim() },
                        label = { Text("Sub-organization ID (optional)") },
                        supportingText = { Text("Sent as X-Force-Org-Id to manage a sub-org with a parent token.") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(8.dp))
                    CdButton("Connect", { connect(token) }, Modifier.fillMaxWidth(), enabled = token.isNotBlank(), busy = busy, tint = Palette.Teal)
                }
            }
            Spacer(Modifier.height(16.dp))
            Text(
                "Your token is encrypted with the Android Keystore and only sent to api.controld.com. The app never sees your password.",
                style = MaterialTheme.typography.bodySmall, color = Palette.Muted, textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

// ---------- Account ----------

@Composable
private fun AccountScreen(nav: NavHostController, onLogout: () -> Unit) {
    val session = LocalSession.current
    val ctx = LocalContext.current
    val uri = LocalUriHandler.current
    var confirmLogout by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize()) {
        BackTopBar(nav, "Preferences")
        TopScrollFade {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
            LaunchedEffect(Unit) { AppUpdates.check(ctx) }
            AppUpdates.available?.let { r ->
                SectionHeader("Update")
                GroupRow(
                    "DNS OTG ${r.version} is available", first = true, last = true, subtitle = "Download the new version from GitHub", fill = Palette.Card,
                    icon = { Icon(Solar.FileDownload, null, tint = Palette.Teal) },
                    trailing = { Icon(Solar.OpenInNew, null, tint = Palette.Muted) },
                ) { uri.openUri(r.downloadUrl) }
            }
            SectionHeader("Settings")
            GroupRow(
                "Account", first = true, last = false, subtitle = "Email, password, passkeys, analytics storage", fill = Palette.Card,
                icon = { Icon(Solar.ManageAccounts, null, tint = Palette.Teal) },
                trailing = { Icon(Solar.ChevronRight, null, tint = Palette.Muted) },
            ) { nav.navigate("account-settings") }
            GroupRow(
                "Billing", first = false, last = false, subtitle = "Plan, renewal and receipts", fill = Palette.Card,
                icon = { Icon(Solar.CreditCard, null, tint = Palette.Teal) },
                trailing = { Icon(Solar.ChevronRight, null, tint = Palette.Muted) },
            ) { nav.navigate("billing") }
            GroupRow(
                "API tokens", first = false, last = false, subtitle = "Manage tokens on the dashboard", fill = Palette.Card,
                icon = { Icon(Solar.Key, null, tint = Palette.Teal) },
                trailing = { Icon(Solar.OpenInNew, null, tint = Palette.Muted) },
            ) { uri.openUri("https://controld.com/dashboard/api") }
            val updScope = rememberCoroutineScope()
            val canCheck = remember { AppUpdates.enabled(ctx) }
            val appVersion = remember { runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull().orEmpty() }
            GroupRow(
                "Documentation", first = false, last = false, subtitle = "docs.controld.com", fill = Palette.Card,
                icon = { Icon(Solar.MenuBook, null, tint = Palette.Teal) },
                trailing = { Icon(Solar.OpenInNew, null, tint = Palette.Muted) },
            ) { uri.openUri("https://docs.controld.com/docs/getting-started") }
            // Control D's latest release (public changelog feed); opens their changelog.
            val release = rememberLoader { runCatching { session.api.latestRelease() }.getOrNull() }
            GroupRow(
                release.data?.let { "Control D ${it.version}" } ?: "Control D changelog", first = false, last = !canCheck,
                subtitle = release.data?.date?.let { "Updated " + java.time.format.DateTimeFormatter.ofPattern("d MMM yyyy").format(java.time.Instant.ofEpochSecond(it).atZone(java.time.ZoneId.systemDefault())) }
                    ?: "What's new in Control D",
                fill = Palette.Card,
                icon = { Icon(Solar.Stars, null, tint = Palette.Teal) },
                trailing = { Icon(Solar.OpenInNew, null, tint = Palette.Muted) },
            ) { uri.openUri("https://docs.controld.com/changelog") }
            // GitHub installs only: Play keeps its own installs up to date.
            if (canCheck) GroupRow(
                "Check for updates", first = false, last = true, subtitle = "You have version $appVersion", fill = Palette.Card,
                icon = { Icon(Solar.Refresh, null, tint = Palette.Teal) },
                trailing = {
                    if (AppUpdates.checking) CircularProgressIndicator(Modifier.size(20.dp), color = Palette.Teal, strokeWidth = 2.dp)
                },
            ) {
                updScope.launch {
                    val res = AppUpdates.check(ctx, force = true)
                    showToast(ctx, when {
                        res.release != null -> "DNS OTG ${res.release.version} is available"
                        res.failed -> "Couldn't reach GitHub. Try again later."
                        else -> "You're on the latest version"
                    })
                }
            }

            SectionHeader("Appearance")
            SlideSelector(
                listOf(
                    SlideOption("System", Solar.AutoMode),
                    SlideOption("Light", Solar.LightMode),
                    SlideOption("Dark", Solar.DarkMode),
                ),
                when (ThemePref.mode) { "light" -> 1; "dark" -> 2; else -> 0 },
                { ThemePref.set(ctx, listOf("system", "light", "dark")[it]) },
            )
            AppearanceOptions()

            // One tap asks the launcher to place a widget; launchers that can't get the long-press way instead.
            SectionHeader("Widgets (beta)")
            fun addWidget(size: com.controldmanager.app.widget.WidgetSize) {
                if (!com.controldmanager.app.widget.pinWidget(ctx, size))
                    showToast(ctx, "Long-press your home screen, tap Widgets and find DNS OTG")
            }
            GroupRow(
                "Add stats widget", first = true, last = false, subtitle = "Small: blocked share and counts", fill = Palette.Card,
                icon = { Icon(Solar.Widget, null, tint = Palette.Teal) },
                trailing = { Icon(Solar.Add, null, tint = Palette.Muted) },
            ) { addWidget(com.controldmanager.app.widget.WidgetSize.SMALL) }
            GroupRow(
                "Add activity widget", first = false, last = false, subtitle = "Wide: the same with an activity chart", fill = Palette.Card,
                icon = { Icon(Solar.ShowChart, null, tint = Palette.Teal) },
                trailing = { Icon(Solar.Add, null, tint = Palette.Muted) },
            ) { addWidget(com.controldmanager.app.widget.WidgetSize.MEDIUM) }
            GroupRow(
                "Add overview widget", first = false, last = true, subtitle = "Large: a bigger chart and every action's share", fill = Palette.Card,
                icon = { Icon(Solar.BarChart, null, tint = Palette.Teal) },
                trailing = { Icon(Solar.Add, null, tint = Palette.Muted) },
            ) { addWidget(com.controldmanager.app.widget.WidgetSize.LARGE) }

            // Same as controld.com/config: what this device looks like to Control D.
            StatusSection()
            // Whether Control D's own locations are up, so a problem on their side is easy to spot.
            Spacer(Modifier.height(12.dp))
            NetworkStatusRow(nav)

            Spacer(Modifier.height(20.dp))
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                CdButton("Sign out", { confirmLogout = true }, Modifier.fillMaxWidth(0.72f), icon = Solar.Logout, height = 58.dp, fontSize = 18.sp)
            }
            // About: app version, the unofficial-app note, and icon credits (Solar asks for attribution).
            val version = remember { runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull() }
            Text(
                "DNS OTG ${version.orEmpty()}\nUnofficial app, not affiliated with Control D.\n" +
                    "Icons: Solar by 480 Design (CC BY 4.0), brand logos from Simple Icons.",
                color = Palette.Muted, style = MaterialTheme.typography.labelSmall,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(top = 18.dp),
            )
            Spacer(Modifier.height(40.dp))
        }
        }
    }
    if (confirmLogout) {
        ConfirmDialog(
            "Sign out?", "The saved API token will be removed from this device. The token itself stays valid until you delete it in the dashboard.",
            confirmLabel = "Sign out", onDismiss = { confirmLogout = false }, onConfirm = onLogout,
        )
    }
}

@Composable
private fun LinkRow(icon: ImageVector, text: String, onClick: () -> Unit) {
    ListItem(
        headlineContent = { Text(text) },
        leadingContent = { Icon(icon, null, tint = Palette.Teal) },
        trailingContent = { Icon(Solar.OpenInNew, null, tint = Palette.Muted) },
        colors = ListItemDefaults.colors(containerColor = Palette.Card),
        modifier = Modifier.clickable(onClick = onClick),
    )
}

fun formatTime(epochSec: Long): String =
    if (epochSec <= 0) "-" else SimpleDateFormat("d MMM yyyy, HH:mm", Locale.getDefault()).format(Date(epochSec * 1000))
