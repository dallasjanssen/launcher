package com.dallas.lounge

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent

/**
 * Makes Lounge the home screen while Google's own home screen stays installed and enabled.
 *
 * Google TV won't let another launcher be the default Home, and disabling Google's home screen
 * breaks the setup app (which owns the Wi-Fi settings), so instead this service:
 *  - catches the remote's Home button and opens Lounge, and
 *  - opens Lounge whenever Google's home screen appears anyway, such as at power-on.
 *    The first time after each power-on it opens Cable TV on top of Lounge.
 *
 * Its config only subscribes to window changes from Google's home screen package, so it never
 * sees anything from other apps.
 */
class HomeButtonService : AccessibilityService() {
    private var lastOpen = 0L
    private var bootLaunchAt = 0L

    override fun onKeyEvent(event: KeyEvent): Boolean {
        if (event.keyCode != KeyEvent.KEYCODE_HOME) return false
        if (event.action == KeyEvent.ACTION_UP && !event.isCanceled) openLounge()
        return true
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        if (event.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        if (event.packageName != GOOGLE_HOME) return
        if (shouldStartCableTv()) startCableTv() else openLounge()
    }

    override fun onInterrupt() {}

    /**
     * True once per power-on, and again if Google's home screen covers Cable TV within the first
     * 30 seconds after that, which it can do while the system finishes starting.
     */
    private fun shouldStartCableTv(): Boolean {
        val prefs = AppPrefs(this)
        if (!prefs.autoStartCableTv) return false
        val now = SystemClock.elapsedRealtime()
        if (bootLaunchAt != 0L) return now - bootLaunchAt < 30_000
        if (now > 5 * 60_000) return false
        val boot = Settings.Global.getInt(contentResolver, Settings.Global.BOOT_COUNT, -1)
        if (boot < 0 || prefs.lastBootCount == boot) return false
        prefs.lastBootCount = boot
        bootLaunchAt = now
        return true
    }

    private fun loungeIntent() = Intent(this, MainActivity::class.java)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)

    private fun openLounge() {
        val now = SystemClock.uptimeMillis()
        if (now - lastOpen < 600) return
        lastOpen = now
        runCatching { startActivity(loungeIntent()) }.onFailure { Log.w(TAG, "Couldn't open Lounge", it) }
    }

    /** Lounge underneath, Cable TV on top, so Back from Cable TV lands on Lounge. */
    private fun startCableTv() {
        val cable = packageManager.getLeanbackLaunchIntentForPackage(CABLE_TV)
            ?: packageManager.getLaunchIntentForPackage(CABLE_TV)
            ?: return openLounge()
        lastOpen = SystemClock.uptimeMillis()
        runCatching { startActivities(arrayOf(loungeIntent(), cable.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))) }
            .onFailure { Log.w(TAG, "Couldn't open Cable TV", it) }
    }

    private companion object {
        const val TAG = "Lounge"
        const val GOOGLE_HOME = "com.google.android.apps.tv.launcherx"
    }
}
