package com.controldmanager.app.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.navigation.compose.rememberNavController
import com.controldmanager.app.api.ControlDApi
import com.controldmanager.app.api.Device
import com.controldmanager.app.api.PopLocation
import com.controldmanager.app.api.ProfileRef
import com.controldmanager.app.api.SeriesPoint
import com.controldmanager.app.api.Session
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.util.concurrent.TimeUnit

/** Draws Home with example data at phone, tablet and Googlebook sizes, for the "Widget pictures" workflow. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = android.app.Application::class)
class HomeShotsTest {
    private val now = System.currentTimeMillis() / 1000

    private fun device(id: String, name: String, icon: String, profile: String, ago: Long) = Device(
        pk = id, name = name, icon = icon, status = 1, stats = 2, desc = "", learnIp = false, restricted = false, legacyIpv4 = null, legacyIpv4Enabled = false,
        profile = ProfileRef(profile, profile), profile2 = null, resolvers = null, ctrldVersion = null, clientCount = 0, lastActivity = now - ago, clients = 0, activityLoaded = true,
    )

    private val devices = listOf(
        device("phone", "Pixel 9", "mobile-android", "Home", 20), device("router", "Home Router", "router", "Home", 34), device("tablet", "Kids Tablet", "mobile-ios", "Kids", 240),
        device("tv", "Bedroom TV", "tv-android", "Kids", 600), device("browser", "Browser", "browser-chrome", "Work", 9 * 86_400), device("old", "Living Room TV", "tv-samsung", "Home", 3 * 86_400),
    )

    private val state: HomeState = run {
        val all = listOf(700, 420, 320, 280, 300, 420, 640, 820, 900, 940, 1040, 1180, 1280, 1230, 1150, 1170, 1240, 1410, 1590, 1680, 1610, 1360, 1080, 600)
        val series = all.map { SeriesPoint("", mapOf(1 to it.toLong(), 0 to it * 28L / 100, 3 to it * 4L / 100)) }
        HomeState(
            devices = devices, link = DeviceLink(true, "phone", "doh3", 66), // Patchy, as on a real phone: a few checks last night and a few just now.
            latency = listOf(58, 63, 60, 49, 47, 66, 52, 61, 62, 66).mapIndexed { i, v -> now - (if (i < 5) 60_000 - i * 1_500 else (9 - i) * 400) to v },
            pop = PopLocation("SIN", "Singapore", "Singapore", 1, 1, 1), day = Day(series, ActionUse.of(series), 7, EndpointChange("router", 90)), gap = LotteryGap(emptyList()),
            blocked = listOf(
                BlockedSite("metrics.example.com", "router", "Home", now - 34, "Ads & Trackers", Solar.Eye), BlockedSite("codec.example.net", "tablet", "Kids", now - 240, "Malware", Solar.Bug),
                BlockedSite("ads.example.com", "tv", "Kids", now - 600, "Ads & Trackers", Solar.Eye), BlockedSite("login.example.org", "browser", "Work", now - 1_140, "Phishing", Solar.DangerTriangle),
                BlockedSite("a-very-long-subdomain.of.some.tracker.example.com", "tablet", "Kids", now - 4_000, "Your rule *.example.com", Solar.Rules),
            ),
        )
    }

    @Test
    fun draw() {
        assumeTrue(System.getenv("WIDGET_SHOTS") != null)
        val out = File("build/widget-shots/home").apply { mkdirs() }
        listOf("phone" to (412 to 1500), "tablet" to (1000 to 800), "googlebook" to (1366 to 768)).forEach { (name, size) ->
            listOf("night", "notnight").forEach { tone ->
                val (w, h) = size
                RuntimeEnvironment.setQualifiers("w${w}dp-h${h}dp-$tone-xhdpi")
                val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
                activity.setContent {
                    CdTheme {
                        CompositionLocalProvider(
                            LocalSession provides Session(ControlDApi("x", null), null), LocalSnackbar provides SnackbarHostState(), LocalWindowLayout provides WindowLayout.of(w.dp),
                        ) {
                            Box(Modifier.fillMaxSize().background(Palette.Bg).padding(start = if (w >= 600) RailSpace else 0.dp)) {
                                HomePage(rememberNavController(), {}, state, showBlocked = true, refreshing = false, onRefresh = {})
                            }
                            // The side nav; with the + (as on Profiles) in light, without it (as here) in dark.
                            if (w >= 600) NavRail(
                                listOf(
                                    NavItem("home", "Home", Solar.SmartHome, Solar.SmartHome), NavItem("profiles", "Profiles", Solar.Tuning, Solar.TuningSelected),
                                    NavItem("endpoints", "Endpoints", Solar.Devices, Solar.DevicesSelected), NavItem("analytics", "Analytics", Solar.Insights, Solar.InsightsSelected),
                                ),
                                "home", if (tone == "night") null else NavFab("x", Solar.Add, "New") {}, androidx.compose.runtime.remember { dev.chrisbanes.haze.HazeState() },
                            ) {}
                        }
                    }
                }
                // Icons come in from the background.
                repeat(6) { shadowOf(Looper.getMainLooper()).idleFor(300, TimeUnit.MILLISECONDS); Thread.sleep(200) }
                val view = activity.window.decorView
                val bmp = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
                view.draw(Canvas(bmp))
                File(out, "$name-${if (tone == "night") "dark" else "light"}.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
            }
        }
    }
}
