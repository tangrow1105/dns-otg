package com.controldmanager.app.widget

import android.Manifest
import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.datastore.preferences.core.Preferences
import androidx.glance.GlanceId
import androidx.glance.action.ActionParameters
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.state.getAppWidgetState
import androidx.glance.appwidget.state.updateAppWidgetState
import androidx.glance.appwidget.updateAll
import androidx.glance.state.PreferencesGlanceStateDefinition
import com.controldmanager.app.R
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONObject

/** With "Ask before pausing", how long the first tap waits for the second. */
internal const val ARMED_MS = 7_000L

private const val CHANNEL = "pause"
private const val EXTRA_PROFILE = "profile"
private const val ACTION_RESUME = "app.dnsotg.RESUME"

/** A Pause widget's buttons: pause for [MINUTES], or resume with 0. */
class PauseAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        val minutes = parameters[MINUTES] ?: return
        val widget = PauseWidget()
        val prefs = getAppWidgetState(context, PreferencesGlanceStateDefinition, glanceId)
        val cfg = prefs.widgetConfig()
        val profile = prefs.pauseData() ?: return
        val now = System.currentTimeMillis()
        val confirmed = prefs[WidgetKeys.armed] == minutes && now - (prefs[WidgetKeys.armedAt] ?: 0L) < ARMED_MS
        if (minutes > 0 && cfg.confirm && !confirmed) {
            updateAppWidgetState(context, glanceId) { it[WidgetKeys.armed] = minutes; it[WidgetKeys.armedAt] = now }
            widget.update(context, glanceId)
            delay(ARMED_MS)
            // Not tapped again: back to the plain buttons.
            if (getAppWidgetState(context, PreferencesGlanceStateDefinition, glanceId)[WidgetKeys.armedAt] == now) {
                updateAppWidgetState(context, glanceId) { it[WidgetKeys.armed] = 0; it[WidgetKeys.armedAt] = 0L }
                widget.update(context, glanceId)
            }
            return
        }
        if (!loadingWidgets.add(glanceId)) return
        try {
            updateAppWidgetState(context, glanceId) { it[WidgetKeys.refreshing] = true; it[WidgetKeys.armed] = 0; it[WidgetKeys.armedAt] = 0L; it.remove(WidgetKeys.error) }
            widget.update(context, glanceId)
            setPause(context, profile.optString("id"), profile.optString("name"), if (minutes > 0) now / 1000 + minutes * 60L else 0L, cfg.notify)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Control D's own reason when it gives one (a locked profile), so a refusal never looks like it worked.
            val why = (e as? com.controldmanager.app.api.ApiException)?.message
            updateAppWidgetState(context, glanceId) { it[WidgetKeys.error] = why ?: "Couldn't ${if (minutes > 0) "pause" else "resume"}. Try again." }
        } finally {
            loadingWidgets.remove(glanceId)
            kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) {
                updateAppWidgetState(context, glanceId) { it[WidgetKeys.refreshing] = false }
                widget.update(context, glanceId)
            }
        }
    }

    companion object { val MINUTES = ActionParameters.Key<Int>("minutes") }
}

internal fun Preferences.pauseData(): JSONObject? =
    this[WidgetKeys.data]?.let { runCatching { JSONObject(it) }.getOrNull() }?.takeIf { it.optString("id").isNotBlank() }

/** Pauses a profile until [untilSec] (0 resumes it) and shows it on every Pause widget for that profile. */
private suspend fun setPause(ctx: Context, id: String, name: String, untilSec: Long, notify: Boolean) {
    widgetAccount(ctx).api.pauseProfile(id, untilSec)
    showPause(ctx, id, untilSec)
    if (untilSec > 0) {
        wakeAt(ctx, untilSec)
        if (notify) notifyPaused(ctx, id, name, untilSec)
    } else NotificationManagerCompat.from(ctx).cancel(id, 1)
}

/** Puts a pause made anywhere in the app (or its end) on the widgets for that profile. */
private suspend fun showPause(ctx: Context, id: String, untilSec: Long) {
    GlanceAppWidgetManager(ctx).getGlanceIds(PauseWidget::class.java).forEach { g ->
        updateAppWidgetState(ctx, g) { p -> p.pauseData()?.takeIf { it.optString("id") == id }?.let { p[WidgetKeys.data] = it.put("until", untilSec).toString() } }
        PauseWidget().update(ctx, g)
    }
}

private val pauseScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

/** After pausing or resuming a profile inside the app. */
fun pausedInApp(ctx: Context, profileId: String, untilSec: Long) {
    val app = ctx.applicationContext
    pauseScope.launch {
        runCatching {
            showPause(app, profileId, untilSec)
            if (untilSec > 0) wakeAt(app, untilSec) else NotificationManagerCompat.from(app).cancel(profileId, 1)
        }
    }
}

/** Draws the widgets again when the pause is over. Control D ends it by itself; this only updates what's shown. */
internal fun wakeAt(ctx: Context, untilSec: Long) {
    if (untilSec - System.currentTimeMillis() / 1000 > 2 * 86_400) return
    val pi = PendingIntent.getBroadcast(ctx, (untilSec % Int.MAX_VALUE).toInt(), Intent(ctx, PauseEventReceiver::class.java), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    ctx.getSystemService(AlarmManager::class.java).setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, untilSec * 1000 + 500, pi)
}

internal fun canNotify(ctx: Context) =
    Build.VERSION.SDK_INT < 33 || ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

/** A counting-down notification that goes away when time's up; phones with live notifications can show it in their bar. */
@android.annotation.SuppressLint("MissingPermission")
private fun notifyPaused(ctx: Context, id: String, name: String, untilSec: Long) {
    if (!canNotify(ctx)) return
    val m = NotificationManagerCompat.from(ctx)
    m.createNotificationChannel(NotificationChannelCompat.Builder(CHANNEL, NotificationManagerCompat.IMPORTANCE_LOW).setName("Paused profiles").build())
    val resume = PendingIntent.getBroadcast(
        ctx, id.hashCode(), Intent(ctx, PauseEventReceiver::class.java).setAction(ACTION_RESUME).putExtra(EXTRA_PROFILE, id), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )
    val open = PendingIntent.getActivity(ctx, id.hashCode(), openApp(ctx, route = "profile/$id"), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    m.notify(
        id, 1,
        NotificationCompat.Builder(ctx, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_pause)
            .setContentTitle("$name is paused")
            .setContentText("Filtering comes back by itself")
            .setContentIntent(open)
            .setOngoing(true).setOnlyAlertOnce(true).setSilent(true)
            .setWhen(untilSec * 1000).setShowWhen(true).setUsesChronometer(true).setChronometerCountDown(true)
            .setTimeoutAfter((untilSec * 1000 - System.currentTimeMillis()).coerceAtLeast(1000))
            .setRequestPromotedOngoing(true)
            .addAction(0, "Resume now", resume)
            .build(),
    )
}

/** The end of a pause, and "Resume now" in its notification. */
class PauseEventReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val pending = goAsync()
        val app = context.applicationContext
        pauseScope.launch {
            try {
                val id = intent.getStringExtra(EXTRA_PROFILE)
                if (intent.action == ACTION_RESUME && id != null) setPause(app, id, "", 0L, notify = false) else PauseWidget().updateAll(app)
            } catch (_: Exception) {
                // Couldn't resume: the notification and its button stay.
            } finally {
                pending.finish()
            }
        }
    }
}
