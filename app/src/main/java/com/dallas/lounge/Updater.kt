package com.dallas.lounge

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import org.json.JSONArray
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * Keeps Lounge and Cable TV up to date from their public GitHub repos, the same way Cable TV updates
 * itself. Each release is tagged build-<number>, where the number is the versionCode.
 */
object Updater {
    private const val APK_NAME = "app-release.apk"

    /** An app Lounge updates: its package, the repo its releases come from, and its name on screen. */
    data class Target(val packageName: String, val repo: String, val name: String)

    /** Cable TV first: installing Lounge restarts Lounge, so it goes last. */
    val TARGETS = listOf(
        Target(CABLE_TV, "dallasjanssen/cabletv", "Cable TV"),
        Target("com.dallas.lounge", "dallasjanssen/launcher", "Lounge"),
    )

    data class Release(val target: Target, val versionCode: Int, val apkUrl: String)

    /** The installed versionCode of [packageName], or null when it isn't installed. */
    fun installedVersion(context: Context, packageName: String): Long? = runCatching {
        val info = context.packageManager.getPackageInfo(packageName, 0)
        if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else @Suppress("DEPRECATION") info.versionCode.toLong()
    }.getOrNull()

    /** Every installed target with a newer build on GitHub, Cable TV first. Call off the main thread. */
    fun available(context: Context): List<Release> {
        var failure: Throwable? = null
        val found = TARGETS.mapNotNull { target ->
            val installed = installedVersion(context, target.packageName) ?: return@mapNotNull null
            runCatching { latest(target, installed) }.onFailure { failure = it }.getOrNull()
        }
        // Only report a failure when nothing could be checked, so one slow repo doesn't hide the other.
        failure?.let { if (found.isEmpty()) throw it }
        return found
    }

    private fun open(url: String, readTimeoutMs: Int): HttpURLConnection =
        (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = readTimeoutMs
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "Lounge/1.0")
        }

    /** The newest release if it is newer than [currentCode], otherwise null. Call off the main thread. */
    fun latest(target: Target, currentCode: Long): Release? {
        val conn = open("https://api.github.com/repos/${target.repo}/releases?per_page=20", 20_000)
        conn.setRequestProperty("Accept", "application/vnd.github+json")
        try {
            if (conn.responseCode !in 200..299) error("GitHub returned HTTP ${conn.responseCode}")
            val releases = JSONArray(conn.inputStream.bufferedReader().use { it.readText() })
            var best: Release? = null
            for (i in 0 until releases.length()) {
                val json = releases.optJSONObject(i) ?: continue
                val code = buildNumber(json.optString("tag_name")) ?: continue
                if (code <= currentCode || code <= (best?.versionCode ?: 0)) continue
                val assets = json.optJSONArray("assets") ?: continue
                for (a in 0 until assets.length()) {
                    val asset = assets.optJSONObject(a) ?: continue
                    if (asset.optString("name") == APK_NAME) {
                        asset.optString("browser_download_url").takeIf { it.isNotEmpty() }?.let { best = Release(target, code, it) }
                        break
                    }
                }
            }
            return best
        } finally {
            conn.disconnect()
        }
    }

    /**
     * Downloads the APK and returns the file. Bytes go to a partial file first, and only a complete
     * download replaces the APK, so the installer never sees a half-written build.
     */
    fun download(context: Context, release: Release): File {
        val dir = File(context.cacheDir, "updates").apply { mkdirs() }
        val file = File(dir, "${release.target.packageName}.apk")
        val partial = File(dir, "${release.target.packageName}.apk.part")
        partial.delete()
        val conn = open(release.apkUrl, 120_000)
        try {
            if (conn.responseCode !in 200..299) error("Download returned HTTP ${conn.responseCode}")
            val expected = conn.contentLengthLong
            conn.inputStream.use { input -> partial.outputStream().use { input.copyTo(it) } }
            if (expected > 0L && partial.length() != expected) {
                partial.delete()
                error("The download was incomplete.")
            }
        } finally {
            conn.disconnect()
        }
        file.delete()
        if (!partial.renameTo(file)) {
            partial.delete()
            error("The update could not be saved.")
        }
        return file
    }

    /**
     * Installs the APK through a PackageInstaller session, so Lounge becomes the app's installer of
     * record and Android 12+ may let later updates through without asking. When Android does ask,
     * [InstallResultReceiver] shows the confirmation.
     *
     * Lounge's own updates name Lounge as a store, as the TVs' owner chose. Otherwise Android marks them
     * as a downloaded file and applies "restricted settings", which switches off the Home-button
     * accessibility service. Cable TV has no such service, so its updates aren't marked.
     */
    fun install(context: Context, release: Release, apk: File) {
        val installer = context.packageManager.packageInstaller
        val self = release.target.packageName == context.packageName
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(release.target.packageName)
            setSize(apk.length())
            if (self && Build.VERSION.SDK_INT >= 33) setPackageSource(PackageInstaller.PACKAGE_SOURCE_STORE)
            if (Build.VERSION.SDK_INT >= 31) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        }
        val sessionId = installer.createSession(params)
        try {
            installer.openSession(sessionId).use { session ->
                session.openWrite("update.apk", 0, apk.length()).use { out ->
                    apk.inputStream().use { it.copyTo(out) }
                    session.fsync(out)
                }
                val result = Intent(context, InstallResultReceiver::class.java).setPackage(context.packageName)
                val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                    (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
                session.commit(PendingIntent.getBroadcast(context, sessionId, result, flags).intentSender)
            }
        } catch (e: Exception) {
            runCatching { installer.abandonSession(sessionId) }
            throw e
        }
    }

    /** The number in a tag like build-42, or null for any other tag. */
    fun buildNumber(tag: String): Int? = Regex("build-(\\d+)").matchEntire(tag)?.groupValues?.get(1)?.toIntOrNull()
}
