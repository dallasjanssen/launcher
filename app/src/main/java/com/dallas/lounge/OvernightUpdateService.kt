package com.dallas.lounge

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.os.Build
import android.util.Log
import java.util.Calendar
import kotlin.random.Random

/**
 * Daily job that installs a pending Cable TV update while nobody is watching. It only acts between
 * 02:00 and 05:00 local time, and only when [IdleGate.decide] says go. Lounge's own update never
 * installs here, because it restarts the Home service.
 *
 * Run it by hand with: adb shell cmd jobscheduler run -f com.dallas.lounge 4201
 * (it still refuses outside the window; read the reason with: adb logcat -s LoungeOvernight)
 */
class OvernightUpdateService : JobService() {
    @Volatile private var worker: Thread? = null

    override fun onStartJob(params: JobParameters): Boolean {
        schedule(this, replace = true) // one-shot jobs, so each run books the next day first
        worker = Thread {
            runCatching { runOnce(applicationContext) }.onFailure { Log.w(TAG, "Overnight update failed: ${it.message}") }
            jobFinished(params, false)
        }.also { it.start() }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        worker?.interrupt()
        return false
    }

    companion object {
        const val JOB_ID = 4201
        private const val TAG = "LoungeOvernight"

        /** Books the next run for a random moment about 02:00 to 03:30 local time. */
        fun schedule(context: Context, replace: Boolean = false) {
            val scheduler = context.getSystemService(JobScheduler::class.java) ?: return
            if (!replace && scheduler.getPendingJob(JOB_ID) != null) return
            val now = Calendar.getInstance()
            val next = (now.clone() as Calendar).apply {
                set(Calendar.HOUR_OF_DAY, IdleGate.WINDOW_START_HOUR)
                set(Calendar.MINUTE, Random.nextInt(0, 90))
                set(Calendar.SECOND, 0)
                if (timeInMillis <= now.timeInMillis + 60_000L) add(Calendar.DAY_OF_YEAR, 1)
            }
            val latency = next.timeInMillis - now.timeInMillis
            val info = JobInfo.Builder(JOB_ID, ComponentName(context, OvernightUpdateService::class.java))
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setMinimumLatency(latency)
                .setOverrideDeadline(latency + 90L * 60_000L)
                .setPersisted(true)
                .build()
            runCatching { scheduler.schedule(info) }.onFailure { Log.w(TAG, "Could not schedule: ${it.message}") }
        }

        private fun runOnce(context: Context) {
            val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
            if (!IdleGate.inWindow(hour)) return log("outside the 02:00 to 05:00 window, skipping")
            val target = Updater.TARGETS.first { it.packageName == CABLE_TV }
            val installed = Updater.installedVersion(context, target.packageName) ?: return log("Cable TV is not installed")
            val release = Updater.latest(context, target, installed) ?: return log("Cable TV is up to date")
            if (!context.packageManager.canRequestPackageInstalls()) return log("installs are not allowed for Lounge")

            if (!gate(context)) return
            val apk = Updater.download(context, release) // verifies the GitHub digest when there is one
            if (!gate(context)) return // the download takes a while; look again before installing
            Updater.install(context, release, apk, requireKnownSignature = true, overnight = true)
            log("installing Cable TV build ${release.versionCode}")
        }

        private fun gate(context: Context): Boolean {
            val verdict = IdleGate.decide(
                hourOfDay = Calendar.getInstance().get(Calendar.HOUR_OF_DAY),
                nowMs = System.currentTimeMillis(),
                meta = IdleGate.readMeta(context),
                loungeVisible = IdleGate.loungeVisible,
                silentInstallPossible = loungeIsInstaller(context, CABLE_TV),
            )
            if (verdict != IdleGate.Verdict.GO) log("not installing: $verdict")
            return verdict == IdleGate.Verdict.GO
        }

        /** Android only skips the confirmation when Lounge installed the app last. */
        private fun loungeIsInstaller(context: Context, pkg: String): Boolean = runCatching {
            val pm = context.packageManager
            val installer = if (Build.VERSION.SDK_INT >= 30) pm.getInstallSourceInfo(pkg).installingPackageName
            else @Suppress("DEPRECATION") pm.getInstallerPackageName(pkg)
            installer == context.packageName
        }.getOrDefault(false)

        private fun log(text: String) { Log.i(TAG, text) }
    }
}
