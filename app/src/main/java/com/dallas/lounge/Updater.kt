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
 * Checks the public GitHub repo for a newer Lounge and installs it, the same way Cable TV updates.
 * Each release is tagged build-<number>, where the number is the versionCode.
 */
object Updater {
    private const val REPO = "dallasjanssen/launcher"
    private const val APK_NAME = "app-release.apk"

    data class Release(val versionCode: Int, val apkUrl: String)

    private fun open(url: String, readTimeoutMs: Int): HttpURLConnection =
        (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = readTimeoutMs
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "Lounge/1.0")
        }

    /** The newest release if it is newer than [currentCode], otherwise null. Call off the main thread. */
    fun latest(currentCode: Int): Release? {
        val conn = open("https://api.github.com/repos/$REPO/releases?per_page=20", 20_000)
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
                        asset.optString("browser_download_url").takeIf { it.isNotEmpty() }?.let { best = Release(code, it) }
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
        val file = File(dir, "lounge-update.apk")
        val partial = File(dir, "lounge-update.apk.part")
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
     * Installs the APK through a PackageInstaller session that names Lounge as a store, as the TV's
     * owner chose. Handing the file to the installer screen instead marks the update as a downloaded
     * file, and Android then applies "restricted settings", which switches off Lounge's Home-button
     * accessibility service. Once Lounge has installed itself this way it is the installer of record,
     * and Android 12+ may let it update without asking; when Android does ask, [InstallResultReceiver]
     * shows the confirmation.
     */
    fun install(context: Context, apk: File) {
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(context.packageName)
            setSize(apk.length())
            if (Build.VERSION.SDK_INT >= 33) setPackageSource(PackageInstaller.PACKAGE_SOURCE_STORE)
            if (Build.VERSION.SDK_INT >= 31) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        }
        val sessionId = installer.createSession(params)
        try {
            installer.openSession(sessionId).use { session ->
                session.openWrite("lounge.apk", 0, apk.length()).use { out ->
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
