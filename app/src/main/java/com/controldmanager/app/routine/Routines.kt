package com.controldmanager.app.routine

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.RectF
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import com.controldmanager.app.ui.Solar
import com.controldmanager.app.widget.iconBitmap
import org.json.JSONArray
import org.json.JSONObject

/**
 * One ready-made action ("Pause Kids for 1 h"), offered to Android as an app shortcut: Samsung's Modes and Routines,
 * launchers and automation apps can run it. Shortcuts can't ask anything, so everything is chosen when it's made.
 */
internal data class Routine(
    /** Random: other apps may start a shortcut by its id, so it mustn't be guessable. */
    val id: String,
    val kind: Kind,
    val profileId: String = "", val profileName: String = "",
    val endpointId: String = "", val endpointName: String = "",
    val minutes: Int = 0,
) {
    enum class Kind { PAUSE, RESUME, SWITCH, ANALYTICS }

    val label get() = when (kind) {
        Kind.PAUSE -> "Pause $profileName for ${duration(minutes)}"
        Kind.RESUME -> "Resume $profileName"
        Kind.SWITCH -> "$endpointName to $profileName"
        Kind.ANALYTICS -> "Open Analytics"
    }

    val icon: ImageVector get() = when (kind) { Kind.PAUSE -> Solar.PauseCircle; Kind.RESUME -> Solar.PlayCircle; Kind.SWITCH -> Solar.TransferVertical; Kind.ANALYTICS -> Solar.Insights }

    fun toJson(): JSONObject = JSONObject().put("id", id).put("kind", kind.name).put("pid", profileId).put("pname", profileName).put("eid", endpointId).put("ename", endpointName).put("min", minutes)

    companion object {
        fun from(o: JSONObject): Routine? {
            val kind = Kind.entries.firstOrNull { it.name == o.optString("kind") } ?: return null
            return Routine(o.optString("id").ifBlank { return null }, kind, o.optString("pid"), o.optString("pname"), o.optString("eid"), o.optString("ename"), o.optInt("min"))
        }

        fun duration(minutes: Int) = if (minutes % 60 == 0) "${minutes / 60} h" else "$minutes min"
    }
}

/** The saved shortcuts, and handing them to Android. */
internal object Routines {
    const val ACTION = "app.dnsotg.RUN_ROUTINE"
    const val EXTRA_ID = "routine"

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("dnsotg_routines", Context.MODE_PRIVATE)

    fun parse(s: String?): List<Routine> = runCatching {
        JSONArray(s.orEmpty()).let { a -> (0 until a.length()).mapNotNull { i -> a.optJSONObject(i)?.let(Routine::from) } }
    }.getOrDefault(emptyList())

    fun encode(list: List<Routine>) = JSONArray().also { a -> list.forEach { a.put(it.toJson()) } }.toString()

    fun all(ctx: Context): List<Routine> = parse(prefs(ctx).getString("list", null))

    fun find(ctx: Context, id: String?): Routine? = all(ctx).firstOrNull { it.id == id }

    /** How many Android takes from one app (15 on most phones). */
    fun limit(ctx: Context) = ShortcutManagerCompat.getMaxShortcutCountPerActivity(ctx).coerceAtLeast(4)

    fun add(ctx: Context, r: Routine) = save(ctx, all(ctx) + r)

    fun remove(ctx: Context, id: String) {
        save(ctx, all(ctx).filter { it.id != id })
        // One already on a home screen or in a routine can only be greyed out.
        runCatching { ShortcutManagerCompat.disableShortcuts(ctx, listOf(id), "This shortcut was deleted in DNS OTG") }
    }

    private fun save(ctx: Context, list: List<Routine>) {
        prefs(ctx).edit().putString("list", encode(list)).apply()
        runCatching { ShortcutManagerCompat.setDynamicShortcuts(ctx, list.take(limit(ctx)).mapIndexed { i, r -> info(ctx, r, i) }) }
    }

    fun info(ctx: Context, r: Routine, rank: Int = 0): ShortcutInfoCompat = ShortcutInfoCompat.Builder(ctx, r.id)
        .setShortLabel(r.label).setLongLabel(r.label).setRank(rank)
        .setIcon(IconCompat.createWithAdaptiveBitmap(picture(r.icon)))
        .setIntent(Intent(ctx, RunRoutineActivity::class.java).setAction(ACTION).putExtra(EXTRA_ID, r.id).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
        .build()

    /** The app's icon colours with the action's own sign. */
    private fun picture(icon: ImageVector): Bitmap {
        val size = 216
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val sign = size * 0.4f
        val at = (size - sign) / 2
        Canvas(bmp).apply {
            drawColor(Color.parseColor("#0B1022"))
            drawBitmap(iconBitmap(icon), null, RectF(at, at, at + sign, at + sign), Paint(Paint.FILTER_BITMAP_FLAG).apply { colorFilter = PorterDuffColorFilter(Color.parseColor("#2FD8A2"), PorterDuff.Mode.SRC_IN) })
        }
        return bmp
    }
}
