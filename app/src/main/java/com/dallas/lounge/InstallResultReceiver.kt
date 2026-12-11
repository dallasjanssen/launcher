package com.dallas.lounge

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import android.util.Log

/**
 * Hears back from an update's install session. When Android wants the viewer to confirm, this opens
 * its confirmation screen; otherwise the update just installs and Lounge restarts on the new build.
 */
class InstallResultReceiver : BroadcastReceiver() {
    companion object {
        const val EXTRA_OVERNIGHT = "com.dallas.lounge.OVERNIGHT"
        const val EXTRA_APP_NAME = "com.dallas.lounge.APP_NAME"
    }

    override fun onReceive(context: Context, intent: Intent) {
        when (val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val confirm = if (Build.VERSION.SDK_INT >= 33) {
                    intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                } else {
                    @Suppress("DEPRECATION") intent.getParcelableExtra(Intent.EXTRA_INTENT)
                }
                confirm?.let { runCatching { context.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } }
            }
            PackageInstaller.STATUS_SUCCESS -> {
                Log.i("Lounge", "Update installed")
                if (intent.getBooleanExtra(EXTRA_OVERNIGHT, false)) {
                    val name = intent.getStringExtra(EXTRA_APP_NAME) ?: "Cable TV"
                    UpdatePrefs(context).setOvernightNotice("$name was updated overnight")
                }
            }
            else -> Log.w("Lounge", "Update failed ($status): ${intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)}")
        }
    }
}
