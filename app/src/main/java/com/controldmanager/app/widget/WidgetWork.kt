package com.controldmanager.app.widget

import android.content.Context
import androidx.glance.GlanceId
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.state.getAppWidgetState
import androidx.glance.state.PreferencesGlanceStateDefinition
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.controldmanager.app.api.TokenStore
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * Keeps placed widgets fresh with the app closed. Android's own widget wake-ups come whether or not there's a connection,
 * and one missed is half an hour lost; this waits for a connection, and tries again after a failure.
 */
class WidgetWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        val ctx = applicationContext
        val manager = GlanceAppWidgetManager(ctx)
        val placed = WidgetKind.entries.flatMap { kind -> kind.widget().let { w -> manager.getGlanceIds(w::class.java).map { Triple(kind, w, it) } } }
        if (placed.isEmpty()) { WorkManager.getInstance(ctx).cancelUniqueWork(PERIODIC); return Result.success() }
        if (TokenStore.load(ctx) == null) return Result.success()
        var failed = false
        // One by one: it's in the background, so easy on the phone and on Control D.
        placed.forEach { (kind, widget, id) ->
            val prefs = state(ctx, id) ?: return@forEach
            val data = prefs[WidgetKeys.data]?.let { runCatching { JSONObject(it) }.getOrNull() }
            val age = System.currentTimeMillis() - (prefs[WidgetKeys.updated] ?: 0L)
            if (!needsRefresh(kind, data, prefs[WidgetKeys.error] != null, age)) return@forEach
            refreshWidget(ctx, id, widget)
            if (state(ctx, id)?.get(WidgetKeys.error) != null) failed = true
        }
        // The half-hourly run comes back by itself; its failures are picked up by the one-time run (see refreshWidget).
        return if (failed && tags.contains(ONCE) && runAttemptCount < 4) Result.retry() else Result.success()
    }

    private suspend fun state(ctx: Context, id: GlanceId) = runCatching { getAppWidgetState(ctx, PreferencesGlanceStateDefinition, id) }.getOrNull()

    companion object {
        private const val PERIODIC = "widgets"
        private const val ONCE = "widgets_once"
        private val online = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

        internal fun needsRefresh(kind: WidgetKind, data: JSONObject?, failed: Boolean, ageMs: Long) = failed || data == null || kind.isStale(data, ageMs)

        /** Starts the half-hourly refresh, or leaves the running one alone. It ends itself once no widget is left. */
        internal fun keep(ctx: Context) {
            runCatching {
                WorkManager.getInstance(ctx).enqueueUniquePeriodicWork(
                    PERIODIC, ExistingPeriodicWorkPolicy.KEEP,
                    PeriodicWorkRequestBuilder<WidgetWorker>(30, TimeUnit.MINUTES).setConstraints(online).build(),
                )
            }
        }

        /** Refreshes what's old or failed, as soon as there's a connection. */
        internal fun once(ctx: Context, delaySec: Long = 0) {
            runCatching {
                WorkManager.getInstance(ctx).enqueueUniqueWork(
                    ONCE, ExistingWorkPolicy.KEEP,
                    OneTimeWorkRequestBuilder<WidgetWorker>().addTag(ONCE).setConstraints(online)
                        .setInitialDelay(delaySec, TimeUnit.SECONDS).setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 1, TimeUnit.MINUTES).build(),
                )
            }
        }
    }
}
