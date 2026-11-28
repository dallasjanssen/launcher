package com.dallas.lounge

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.graphics.drawable.toBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope

const val CABLE_TV = "com.dallas.cabletv"

/** Launchers and the stock home screen never show up as tiles. */
private val NEVER_SHOWN = setOf(
    "com.dallas.lounge",
    "com.spocky.projengmenu",
    "com.google.android.apps.tv.launcherx",
    "com.google.android.tvlauncher",
)

/** One TV app on the home screen. [banner] is its 16:9 art; apps without one use [icon]. */
class AppEntry(
    val packageName: String,
    val label: String,
    val component: ComponentName,
    val banner: ImageBitmap?,
    val icon: ImageBitmap?,
) {
    fun launchIntent(): Intent = Intent(Intent.ACTION_MAIN)
        .addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER)
        .setComponent(component)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
}

/** Every TV app installed, as drawn bitmaps. Each app is drawn on its own IO thread. */
suspend fun loadApps(context: Context): List<AppEntry> = coroutineScope {
    val pm = context.packageManager
    val query = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER)
    pm.queryIntentActivities(query, PackageManager.MATCH_ALL)
        .distinctBy { it.activityInfo.packageName }
        .filter { it.activityInfo.packageName !in NEVER_SHOWN }
        .map { info ->
            async(Dispatchers.IO) {
                val ai = info.activityInfo
                AppEntry(
                    packageName = ai.packageName,
                    label = info.loadLabel(pm).toString(),
                    component = ComponentName(ai.packageName, ai.name),
                    banner = (ai.loadBanner(pm) ?: ai.applicationInfo.loadBanner(pm))?.render(480, 270),
                    icon = ai.loadIcon(pm)?.render(192, 192),
                )
            }
        }
        .awaitAll()
}

private fun Drawable.render(w: Int, h: Int): ImageBitmap? =
    runCatching { toBitmap(w, h).asImageBitmap() }.getOrNull()

/** The order and hidden set the viewer chose, kept in shared preferences. */
class AppPrefs(context: Context) {
    private val prefs = context.getSharedPreferences("lounge", Context.MODE_PRIVATE)

    var order: List<String>
        get() = prefs.getString("order", "")!!.split(',').filter { it.isNotBlank() }
        set(value) = prefs.edit().putString("order", value.joinToString(",")).apply()

    var hidden: Set<String>
        get() = prefs.getStringSet("hidden", emptySet())!!.toSet()
        set(value) = prefs.edit().putStringSet("hidden", value).apply()

    var autoStartCableTv: Boolean
        get() = prefs.getBoolean("autostart", true)
        set(value) = prefs.edit().putBoolean("autostart", value).apply()

    var lastBootCount: Int
        get() = prefs.getInt("lastBoot", -2)
        set(value) = prefs.edit().putInt("lastBoot", value).apply()

    /** Saved order first; apps installed since then go after it, alphabetically. */
    fun sort(apps: List<AppEntry>): List<AppEntry> {
        val rank = order.withIndex().associate { (i, p) -> p to i }
        return apps.sortedWith(compareBy<AppEntry> { rank[it.packageName] ?: Int.MAX_VALUE }.thenBy { it.label.lowercase() })
    }

    /** Moves [pkg] one place left (-1) or right (+1) within [current] and saves it. */
    fun move(current: List<AppEntry>, pkg: String, by: Int) {
        val list = current.map { it.packageName }.toMutableList()
        val i = list.indexOf(pkg)
        val j = i + by
        if (i < 0 || j !in list.indices) return
        list.add(j, list.removeAt(i))
        order = list
    }
}
