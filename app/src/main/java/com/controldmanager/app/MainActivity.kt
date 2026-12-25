package com.controldmanager.app

import android.content.Intent
import android.content.pm.ActivityInfo
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.controldmanager.app.ui.CdApp
import com.controldmanager.app.ui.OpenRequest

class MainActivity : ComponentActivity() {
    override fun onStart() {
        super.onStart()
        // Widgets that fell behind catch up whenever the app is opened.
        com.controldmanager.app.widget.WidgetWorker.once(applicationContext)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // Phones stay upright: sideways, the bars would leave hardly any height. Anything bigger turns and resizes freely
        // (an unfolded phone or another display starts this activity again, so it's decided anew).
        requestedOrientation = if (onPhoneScreen()) ActivityInfo.SCREEN_ORIENTATION_PORTRAIT else ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        // In a desktop window (Googlebook, desktop mode), the title bar goes see-through, so the app's own background
        // runs up behind the window buttons instead of a separate grey bar. Content keeps clear of them (systemBars).
        if (android.os.Build.VERSION.SDK_INT >= 35) window.insetsController?.setSystemBarsAppearance(
            android.view.WindowInsetsController.APPEARANCE_TRANSPARENT_CAPTION_BAR_BACKGROUND,
            android.view.WindowInsetsController.APPEARANCE_TRANSPARENT_CAPTION_BAR_BACKGROUND,
        )
        // A restored activity gets its first intent again, widget tap included; that tap was handled back then.
        if (savedInstanceState == null) OpenRequest.from(intent)
        setContent { CdApp() }
    }

    /** By the screen, not the window: a small window on a Googlebook is no phone. */
    private fun onPhoneScreen(): Boolean {
        if (android.os.Build.VERSION.SDK_INT < 30) return resources.configuration.smallestScreenWidthDp < 600
        val screen = windowManager.maximumWindowMetrics.bounds
        return minOf(screen.width(), screen.height()) / resources.displayMetrics.density < 600
    }

    /** Keyboard shortcuts (see KeyShortcuts); Esc goes back like the Back gesture when nothing else used it. */
    override fun dispatchKeyEvent(event: android.view.KeyEvent): Boolean {
        if (com.controldmanager.app.ui.KeyShortcuts.handler?.invoke(event) == true) return true
        if (super.dispatchKeyEvent(event)) return true
        if (event.keyCode == android.view.KeyEvent.KEYCODE_ESCAPE && event.action == android.view.KeyEvent.ACTION_UP) {
            onBackPressedDispatcher.onBackPressed(); return true
        }
        return false
    }

    /** A widget tapped while the app is already open. */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        OpenRequest.from(intent)
    }
}
