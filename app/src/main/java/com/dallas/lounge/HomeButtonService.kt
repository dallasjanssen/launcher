package com.dallas.lounge

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.os.Handler
import android.os.Looper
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
 * It also shows messages from Home Assistant over any app (see [NoticeServer] and [NoticeOverlay]),
 * because it is the one part of Lounge that is always running and may draw over other apps.
 *
 * Its config only subscribes to window changes from Google's home screen package, so it never
 * sees anything from other apps.
 */
class HomeButtonService : AccessibilityService() {
    private var lastOpen = 0L
    private val handler = Handler(Looper.getMainLooper())
    private val retryOpen = Runnable { openLounge() }
    private var bootLaunchAt = 0L
    private var notices: NoticeServer? = null
    private var overlay: NoticeOverlay? = null

    override fun onKeyEvent(event: KeyEvent): Boolean {
        if (event.keyCode != KeyEvent.KEYCODE_HOME) return false
        if (event.action == KeyEvent.ACTION_UP && !event.isCanceled) openLounge()
        return true
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        if (event.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        if (event.packageName != GOOGLE_HOME) return
        // The first time after power-on, Lounge goes underneath Cable TV. If Google's home screen comes
        // back over Cable TV in the next few seconds, only Cable TV is brought back, so nothing flickers.
        val firstAfterBoot = bootLaunchAt == 0L
        if (shouldStartCableTv()) startCableTv(withLounge = firstAfterBoot) else openLounge()
    }

    override fun onInterrupt() {}

    override fun onUnbind(intent: Intent?): Boolean {
        stopNotices()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        stopNotices()
        super.onDestroy()
    }

    private fun startNotices() {
        stopNotices()
        val screen = NoticeOverlay(this).also { overlay = it }
        notices = NoticeServer(NoticeServer.PORT, AppPrefs(this).noticeKey) { notice ->
            // Skipped if the service stopped while the message was on its way here.
            handler.post { if (overlay === screen) screen.show(notice) }
        }.also { it.start() }
        running = this
    }

    private fun stopNotices() {
        notices?.stop()
        notices = null
        overlay?.close()
        overlay = null
        if (running === this) running = null
    }

    /**
     * Installing an update closes Lounge, which leaves Google's home screen showing. When the service
     * comes back on a newer version, put Lounge back on screen. The first run after install doesn't count.
     */
    override fun onServiceConnected() {
        super.onServiceConnected()
        startNotices()
        val prefs = AppPrefs(this)
        val previous = prefs.lastRunVersion
        prefs.lastRunVersion = BuildConfig.VERSION_CODE
        if (previous in 1 until BuildConfig.VERSION_CODE) openLounge()
    }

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
        handler.removeCallbacks(retryOpen)
        // Google's home screen sometimes reopens itself right after Lounge covers it. Opening again at
        // once would stack up launches, so wait out the rest of the interval, but never drop the request.
        val wait = lastOpen + 600 - now
        if (wait > 0) {
            handler.postDelayed(retryOpen, wait)
            return
        }
        lastOpen = now
        runCatching { startActivity(loungeIntent()) }.onFailure { Log.w(TAG, "Couldn't open Lounge", it) }
    }

    /** Cable TV on top, with Lounge underneath when [withLounge], so Back from Cable TV lands on Lounge. */
    private fun startCableTv(withLounge: Boolean) {
        val cable = packageManager.getLeanbackLaunchIntentForPackage(CABLE_TV)
            ?: packageManager.getLaunchIntentForPackage(CABLE_TV)
            ?: return openLounge()
        handler.removeCallbacks(retryOpen)
        lastOpen = SystemClock.uptimeMillis()
        cable.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { if (withLounge) startActivities(arrayOf(loungeIntent(), cable)) else startActivity(cable) }
            .onFailure { Log.w(TAG, "Couldn't open Cable TV", it) }
    }

    companion object {
        private const val TAG = "Lounge"
        private const val GOOGLE_HOME = "com.google.android.apps.tv.launcherx"

        /** The running service. Lounge's own screen is in the same process. Main thread only. */
        private var running: HomeButtonService? = null

        /** Shows [notice] on this TV, or returns false when the service is switched off. */
        fun show(notice: TvNotice): Boolean {
            val screen = running?.overlay ?: return false
            screen.show(notice)
            return true
        }
    }
}
