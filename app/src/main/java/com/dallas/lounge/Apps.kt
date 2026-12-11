package com.dallas.lounge

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.graphics.drawable.toBitmap
import android.util.LruCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

const val CABLE_TV = Contract.CABLETV_PACKAGE

/** Launchers and the stock home screen never show up as tiles. */
private val NEVER_SHOWN = setOf(
    Contract.LOUNGE_PACKAGE,
    "com.spocky.projengmenu",
    "com.google.android.apps.tv.launcherx",
    "com.google.android.tvlauncher",
)

/** One TV app on the home screen. Cheap to hold: its art is decoded on demand, see [AppArtCache]. */
class AppEntry(
    val packageName: String,
    val label: String,
    val component: ComponentName,
) {
    fun launchIntent(): Intent = Intent(Intent.ACTION_MAIN)
        .addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER)
        .setComponent(component)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
}

/** An app's 16:9 [banner] and square [icon]. Apps without a banner draw the icon instead. */
class AppArt(val banner: ImageBitmap?, val icon: ImageBitmap?)

/**
 * Banners and icons, decoded when a tile is about to be seen and kept in a bounded LRU (about 12 MB),
 * so memory stays flat however many apps are installed.
 */
object AppArtCache {
    private const val MAX_BYTES = 12 * 1024 * 1024
    private val memory = object : LruCache<String, AppArt>(MAX_BYTES) {
        override fun sizeOf(key: String, value: AppArt): Int =
            ((value.banner?.asAndroidBitmap()?.allocationByteCount ?: 0) +
                (value.icon?.asAndroidBitmap()?.allocationByteCount ?: 0)).coerceAtLeast(1)
    }
    // A few decodes at a time, so a long row doesn't start dozens of them at once.
    private val decodes = Semaphore(3)

    fun cached(app: AppEntry): AppArt? = memory.get(app.packageName)

    /** Decodes on an IO thread. Always returns art, empty when the app has neither picture. */
    suspend fun load(context: Context, app: AppEntry): AppArt {
        memory.get(app.packageName)?.let { return it }
        return decodes.withPermit {
            memory.get(app.packageName) ?: withContext(Dispatchers.IO) { decode(context, app) }
                .also { memory.put(app.packageName, it) }
        }
    }

    private fun decode(context: Context, app: AppEntry): AppArt {
        val pm = context.packageManager
        val ai = runCatching { pm.getActivityInfo(app.component, 0) }.getOrNull() ?: return AppArt(null, null)
        return AppArt(
            banner = (ai.loadBanner(pm) ?: ai.applicationInfo.loadBanner(pm))?.render(480, 270),
            icon = ai.loadIcon(pm)?.render(192, 192),
        )
    }
}

/** Every TV app installed: package, label and component only. The art loads later, per tile. */
fun loadApps(context: Context): List<AppEntry> {
    val pm = context.packageManager
    val query = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER)
    return pm.queryIntentActivities(query, PackageManager.MATCH_ALL)
        .distinctBy { it.activityInfo.packageName }
        .filter { it.activityInfo.packageName !in NEVER_SHOWN }
        .map { info ->
            val ai = info.activityInfo
            AppEntry(
                packageName = ai.packageName,
                label = info.loadLabel(pm).toString(),
                component = ComponentName(ai.packageName, ai.name),
            )
        }
}

private fun Drawable.render(w: Int, h: Int): ImageBitmap? =
    runCatching { toBitmap(w, h).asImageBitmap() }.getOrNull()

/** Saved order first; items installed since then go after it, alphabetically. Pure, so it can be tested. */
fun <T> sortByOrder(items: List<T>, order: List<String>, packageOf: (T) -> String, labelOf: (T) -> String): List<T> {
    val rank = order.withIndex().associate { (i, p) -> p to i }
    return items.sortedWith(compareBy<T> { rank[packageOf(it)] ?: Int.MAX_VALUE }.thenBy { labelOf(it).lowercase() })
}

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

    /** The versionCode the Home-button service last ran as, to notice that Lounge just updated. */
    var lastRunVersion: Int
        get() = prefs.getInt("lastRunVersion", 0)
        set(value) = prefs.edit().putInt("lastRunVersion", value).apply()

    /** Saved order first; apps installed since then go after it, alphabetically. */
    fun sort(apps: List<AppEntry>): List<AppEntry> {
        return sortByOrder(apps, order, { it.packageName }, { it.label })
    }
}
