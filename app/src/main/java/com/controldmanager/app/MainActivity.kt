package com.controldmanager.app

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.controldmanager.app.ui.CdApp
import com.controldmanager.app.ui.OpenRequest

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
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
