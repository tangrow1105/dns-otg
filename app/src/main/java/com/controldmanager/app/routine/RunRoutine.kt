package com.controldmanager.app.routine

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.controldmanager.app.MainActivity
import com.controldmanager.app.api.ControlDApi
import com.controldmanager.app.api.TokenStore
import com.controldmanager.app.widget.openApp
import com.controldmanager.app.widget.pausedInApp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * What a shortcut starts: no screen, it only hands the work over and is gone. Exported, as some automation apps start
 * shortcuts themselves rather than through Android; without a saved shortcut's random id it does nothing.
 */
class RunRoutineActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val r = Routines.find(this, intent?.getStringExtra(Routines.EXTRA_ID))
        when {
            r == null -> Toast.makeText(applicationContext, "This shortcut was deleted in DNS OTG", Toast.LENGTH_SHORT).show()
            r.kind == Routine.Kind.ANALYTICS -> startActivity(openApp(this, "analytics"))
            else -> RoutineWorker.start(this, r.id)
        }
        finish()
    }
}

/** For launchers and automation apps that ask an app to make them a shortcut: pick one of the saved ones. */
class PickRoutineActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setResult(RESULT_CANCELED)
        val list = Routines.all(this)
        val dialog = AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert).setTitle("DNS OTG shortcut").setOnDismissListener { finish() }
        if (list.isEmpty()) dialog.setMessage("Make one first, in DNS OTG under Preferences, Routine shortcuts.")
            .setPositiveButton("Open DNS OTG") { _, _ -> startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        else dialog.setItems(list.map { it.label }.toTypedArray()) { _, i -> setResult(RESULT_OK, ShortcutManagerCompat.createShortcutResultIntent(this, Routines.info(this, list[i]))) }
        dialog.show()
    }
}

/** Does it, once there's a connection: a routine may run just as the phone wakes or changes network. */
class RoutineWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        val ctx = applicationContext
        val r = Routines.find(ctx, inputData.getString("id")) ?: return Result.success()
        val asked = inputData.getLong("at", 0)
        // Hours late (no connection until now), doing it would only surprise.
        if (System.currentTimeMillis() - asked > LATE_MS) return say("${r.label}: no connection, so it was skipped")
        val (token, org) = TokenStore.load(ctx) ?: return say("Sign in to DNS OTG to use its shortcuts")
        val api = ControlDApi(token, org)
        return try {
            when (r.kind) {
                Routine.Kind.PAUSE -> {
                    // From when it was asked for, so a late start doesn't leave it off for longer.
                    val until = asked / 1000 + r.minutes * 60L
                    if (until <= System.currentTimeMillis() / 1000 + 30) return Result.success()
                    api.pauseProfile(r.profileId, until)
                    pausedInApp(ctx, r.profileId, until)
                    say("${r.profileName} is paused for ${Routine.duration(r.minutes)}")
                }
                Routine.Kind.RESUME -> { api.pauseProfile(r.profileId, 0); pausedInApp(ctx, r.profileId, 0); say("${r.profileName} is filtering again") }
                Routine.Kind.SWITCH -> { api.modifyDevice(r.endpointId, listOf("profile_id" to r.profileId)); say("${r.endpointName} now uses ${r.profileName}") }
                Routine.Kind.ANALYTICS -> Result.success()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: java.io.IOException) {
            // The network let it down: once more in a bit.
            if (runAttemptCount < 3) Result.retry() else say("Couldn't run \"${r.label}\"")
        } catch (e: Exception) {
            say("${r.label}: ${e.message ?: "didn't work"}")
        }
    }

    private suspend fun say(text: String): Result {
        withContext(Dispatchers.Main) { Toast.makeText(applicationContext, text, Toast.LENGTH_LONG).show() }
        return Result.success()
    }

    companion object {
        private const val LATE_MS = 2 * 3_600_000L

        fun start(ctx: Context, id: String) {
            val work = OneTimeWorkRequestBuilder<RoutineWorker>()
                .setInputData(workDataOf("id" to id, "at" to System.currentTimeMillis()))
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                // Before Android 12, "right away" would need a notification.
                .apply { if (android.os.Build.VERSION.SDK_INT >= 31) setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST) }
                .build()
            // One after another: "pause" then "resume" must end up resumed.
            WorkManager.getInstance(ctx).enqueueUniqueWork("routine", ExistingWorkPolicy.APPEND_OR_REPLACE, work)
        }
    }
}
