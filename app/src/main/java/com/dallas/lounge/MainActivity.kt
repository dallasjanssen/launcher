package com.dallas.lounge

import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.addCallback
import androidx.activity.compose.setContent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Newer builds of Lounge or Cable TV on GitHub, and what installing them is doing. Shown next to Settings. */
data class UpdateState(val label: String, val status: String? = null, val busy: Boolean = false)

class MainActivity : ComponentActivity(), HomeActions {
    private lateinit var prefs: AppPrefs
    private var resumeTick by mutableIntStateOf(0)
    private var packageTick by mutableIntStateOf(0)
    private var resumed by mutableStateOf(false)
    private var update by mutableStateOf<UpdateState?>(null)
    private var checkingUpdates by mutableStateOf(false)
    // Builds waiting to install, Cable TV first. Each one starts once the one before it is installed.
    private var releases: List<Updater.Release> = emptyList()
    private var updateCheckedAt = 0L
    // The build waiting for the install permission; the install carries on when the viewer comes back.
    private var pendingInstall = false
    // "Cable TV was updated overnight", read once from the updater and shown until the next update check.
    private var overnightNotice: String? = null

    private val packageReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            packageTick++
            // Cable TV finished updating: drop it from the list and carry on with the next app.
            val pkg = intent.data?.schemeSpecificPart ?: return
            if (intent.action == Intent.ACTION_PACKAGE_REPLACED && releases.any { it.target.packageName == pkg }) {
                val wasInstalling = update?.status?.startsWith("Installing") == true
                setReleases(releases.filter { it.target.packageName != pkg })
                if (wasInstalling && releases.isNotEmpty()) installUpdate()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = AppPrefs(this)
        OvernightUpdateService.schedule(this)

        // Back does nothing on the home screen; the app menu's own Back handler still wins.
        onBackPressedDispatcher.addCallback(this) {}

        ContextCompat.registerReceiver(
            this, packageReceiver,
            IntentFilter().apply {
                addAction(Intent.ACTION_PACKAGE_ADDED)
                addAction(Intent.ACTION_PACKAGE_REMOVED)
                addAction(Intent.ACTION_PACKAGE_CHANGED)
                addAction(Intent.ACTION_PACKAGE_REPLACED)
                addDataScheme("package")
            },
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )

        setContent { HomeScreen(prefs, resumeTick, packageTick, resumed, update, checkingUpdates, this) }
    }

    override fun onResume() {
        super.onResume()
        resumed = true
        IdleGate.loungeVisible = true
        UpdatePrefs(this).takeOvernightNotice()?.let { overnightNotice = it; if (releases.isEmpty()) setReleases(releases) }
        resumeTick++
        if (pendingInstall && packageManager.canRequestPackageInstalls()) {
            pendingInstall = false
            installUpdate()
        }
        // Each time Lounge comes on screen, at most once an hour, it looks for a new build.
        val now = SystemClock.elapsedRealtime()
        if (updateCheckedAt == 0L || now - updateCheckedAt >= 3_600_000L) {
            updateCheckedAt = now
            checkForUpdate(manual = false)
        }
    }

    /** The check-for-updates button: asks GitHub now, whatever the hourly timer says. */
    override fun checkForUpdates() {
        updateCheckedAt = SystemClock.elapsedRealtime()
        overnightNotice = null
        checkForUpdate(manual = true)
    }

    /** An automatic check stays quiet. A manual one says when everything is up to date, or the check failed. */
    private fun checkForUpdate(manual: Boolean) {
        if (checkingUpdates || update?.busy == true) return
        checkingUpdates = true
        lifecycleScope.launch {
            val found = withContext(Dispatchers.IO) { runCatching { Updater.available(this@MainActivity) } }
            checkingUpdates = false
            found
                .onSuccess { list ->
                    if (update?.busy != true) setReleases(list)
                    if (manual && list.isEmpty()) toast("Lounge and Cable TV are up to date")
                }
                .onFailure { if (manual) toast("Couldn't check for updates. Try again in a minute.") }
        }
    }

    private fun toast(text: String) = Toast.makeText(this, text, Toast.LENGTH_LONG).show()

    private fun setReleases(list: List<Updater.Release>) {
        releases = list
        update = when (list.size) {
            0 -> overnightNotice?.let { UpdateState(it) }
            1 -> UpdateState("Update ${list[0].target.name}")
            else -> UpdateState("Update apps")
        }
    }

    /** Downloads the next build and installs it. Android may ask the viewer to confirm. */
    override fun installUpdate() {
        val target = releases.firstOrNull() ?: return
        val label = update?.label ?: "Update"
        if (update?.busy == true) return
        if (!packageManager.canRequestPackageInstalls()) {
            pendingInstall = true
            update = UpdateState(label, "Allow installs on the next screen")
            start(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName")))
            return
        }
        val name = target.target.name
        update = UpdateState(label, "Downloading $name", busy = true)
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) { runCatching { Updater.download(this@MainActivity, target) } }
            result
                .mapCatching { Updater.install(this@MainActivity, target, it) }
                .onSuccess { update = UpdateState(label, "Installing $name") }
                .onFailure {
                    // A rejected build says why (wrong key, bad checksum); anything else is a plain retry.
                    val why = (it as? Updater.UpdateRejected)?.message
                    update = UpdateState(label, if (why != null) "$name: $why" else "$name didn't update, try again")
                }
        }
    }

    override fun onPause() {
        resumed = false
        IdleGate.loungeVisible = false
        super.onPause()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        resumeTick++
    }

    override fun onDestroy() {
        unregisterReceiver(packageReceiver)
        super.onDestroy()
    }

    private fun start(intent: Intent) {
        try {
            startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: ActivityNotFoundException) {
            Toast.makeText(this, "That app isn't available", Toast.LENGTH_SHORT).show()
        } catch (e: SecurityException) {
            Toast.makeText(this, "That app can't be opened from here", Toast.LENGTH_SHORT).show()
        }
    }

    override fun launch(app: AppEntry) = start(app.launchIntent())

    override fun watchLive() = start(Intent(Intent.ACTION_VIEW, Uri.parse("cabletv://live")).setPackage(CABLE_TV))

    override fun openCableTv() {
        val intent = packageManager.getLeanbackLaunchIntentForPackage(CABLE_TV)
            ?: packageManager.getLaunchIntentForPackage(CABLE_TV)
        if (intent != null) start(intent) else Toast.makeText(this, "Cable TV isn't installed", Toast.LENGTH_SHORT).show()
    }

    override fun watchChannel(channel: FavoriteChannel) =
        start(Intent(Intent.ACTION_VIEW, channel.tuneUri()).setPackage(CABLE_TV))

    override fun resume(item: ContinueItem) =
        start(Intent(Intent.ACTION_VIEW, item.openUri()).setPackage(CABLE_TV))

    override fun openSettings() = start(Intent(Settings.ACTION_SETTINGS))

    override fun openAppInfo(pkg: String) =
        start(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", pkg, null)))
}
