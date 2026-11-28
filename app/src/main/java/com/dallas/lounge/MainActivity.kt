package com.dallas.lounge

import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.os.Bundle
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

class MainActivity : ComponentActivity(), HomeActions {
    private lateinit var prefs: AppPrefs
    private var resumeTick by mutableIntStateOf(0)
    private var packageTick by mutableIntStateOf(0)
    private var resumed by mutableStateOf(false)

    private val packageReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) { packageTick++ }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = AppPrefs(this)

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

        setContent { HomeScreen(prefs, resumeTick, packageTick, resumed, this) }
    }

    override fun onResume() {
        super.onResume()
        resumed = true
        resumeTick++
    }

    override fun onPause() {
        resumed = false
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

    override fun openSettings() = start(Intent(Settings.ACTION_SETTINGS))

    override fun openAppInfo(pkg: String) =
        start(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", pkg, null)))
}
