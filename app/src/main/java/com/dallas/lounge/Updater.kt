package com.dallas.lounge

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.content.pm.Signature
import android.os.Build
import org.json.JSONArray
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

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
        Target(Contract.LOUNGE_PACKAGE, "dallasjanssen/launcher", "Lounge"),
    )

    /** [sha256] is the asset digest from GitHub as lowercase hex, or null when the API did not provide one. */
    data class Release(val target: Target, val versionCode: Int, val apkUrl: String, val sha256: String? = null)

    /** A failure whose message is fit to show on screen. */
    class UpdateRejected(message: String) : Exception(message)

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
            runCatching { latest(context, target, installed) }.onFailure { failure = it }.getOrNull()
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

    /**
     * The newest release if it is newer than [currentCode], otherwise null. Call off the main thread.
     * The response is cached with its ETag and sent back as If-None-Match, so an unchanged repo answers
     * 304, which GitHub does not count against the unauthenticated rate limit.
     */
    fun latest(context: Context, target: Target, currentCode: Long): Release? {
        val candidates = releaseCandidates(UpdatePrefs(context), target.repo)
        return UpdateLogic.pickLatest(candidates, currentCode)?.let { Release(target, it.code, it.apkUrl, it.sha256) }
    }

    private fun releaseCandidates(store: UpdatePrefs, repo: String): List<UpdateLogic.Candidate> {
        val cached = store.cached(repo)
        val etag = store.etag(repo)
        val conn = open("https://api.github.com/repos/$repo/releases?per_page=20", 20_000)
        conn.setRequestProperty("Accept", "application/vnd.github+json")
        if (cached != null && etag != null) conn.setRequestProperty("If-None-Match", etag)
        try {
            val code = conn.responseCode
            if (code == HttpURLConnection.HTTP_NOT_MODIFIED && cached != null) return cached
            if (code !in 200..299) error("GitHub returned HTTP $code")
            val releases = JSONArray(conn.inputStream.bufferedReader().use { it.readText() })
            val found = mutableListOf<UpdateLogic.Candidate>()
            for (i in 0 until releases.length()) {
                val json = releases.optJSONObject(i) ?: continue
                val build = buildNumber(json.optString("tag_name")) ?: continue
                val assets = json.optJSONArray("assets") ?: continue
                for (a in 0 until assets.length()) {
                    val asset = assets.optJSONObject(a) ?: continue
                    if (asset.optString("name") == APK_NAME) {
                        val url = asset.optString("browser_download_url")
                        if (url.isNotEmpty()) {
                            found += UpdateLogic.Candidate(build, url, UpdateLogic.parseDigest(asset.optString("digest")))
                        }
                        break
                    }
                }
            }
            store.save(repo, conn.getHeaderField("ETag"), found)
            return found
        } finally {
            conn.disconnect()
        }
    }

    /**
     * Downloads the APK and returns the file. Bytes go to a partial file first, and only a complete
     * download replaces the APK, so the installer never sees a half-written build. When the release
     * carries a GitHub digest, the SHA-256 of the bytes must match it or the download is discarded.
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
            val sha = MessageDigest.getInstance("SHA-256")
            conn.inputStream.use { input ->
                partial.outputStream().use { out ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        sha.update(buffer, 0, n)
                        out.write(buffer, 0, n)
                    }
                }
            }
            if (expected > 0L && partial.length() != expected) {
                partial.delete()
                error("The download was incomplete.")
            }
            if (!UpdateLogic.digestMatches(release.sha256, UpdateLogic.hex(sha.digest()))) {
                partial.delete()
                throw UpdateRejected("The download doesn't match its published checksum")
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
     * Lounge's own updates are marked PACKAGE_SOURCE_STORE, as the TVs' owner chose. Without it Android
     * treats the new build as a downloaded file and applies "restricted settings" to it, which switches
     * off the Home-button accessibility service and leaves the TV on Google's home screen. Store installs
     * are exempt from that. The trade-off is that Android sees Lounge as an app store. Cable TV has no
     * accessibility service, so its updates aren't marked.
     *
     * Before a session is created the APK's signing certificate is compared with the installed one, so a
     * build signed with another key stops here with a clear message. [requireKnownSignature] makes an
     * unreadable certificate (before Android 9) count as a failure, which unattended installs use.
     * [overnight] tags the result so [InstallResultReceiver] can leave the "updated overnight" notice.
     */
    fun install(context: Context, release: Release, apk: File, requireKnownSignature: Boolean = false, overnight: Boolean = false) {
        val check = checkSignature(context, release.target.packageName, apk)
        if (!UpdateLogic.signatureAllowsInstall(check, requireKnownSignature)) {
            throw UpdateRejected(
                if (check == UpdateLogic.SignatureCheck.MISMATCH) UpdateLogic.DIFFERENT_KEY_MESSAGE
                else "This build's signature could not be checked",
            )
        }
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
                    .putExtra(InstallResultReceiver.EXTRA_OVERNIGHT, overnight)
                    .putExtra(InstallResultReceiver.EXTRA_APP_NAME, release.target.name)
                val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                    (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
                session.commit(PendingIntent.getBroadcast(context, sessionId, result, flags).intentSender)
            }
        } catch (e: Exception) {
            runCatching { installer.abandonSession(sessionId) }
            throw e
        }
    }

    /** Compares the APK's signing certificate with the installed app's. UNKNOWN before Android 9. */
    fun checkSignature(context: Context, packageName: String, apk: File): UpdateLogic.SignatureCheck {
        if (Build.VERSION.SDK_INT < 28) return UpdateLogic.SignatureCheck.UNKNOWN
        return runCatching {
            val pm = context.packageManager
            val flags = PackageManager.GET_SIGNING_CERTIFICATES
            val installed = pm.getPackageInfo(packageName, flags).signingInfo
            val archive = pm.getPackageArchiveInfo(apk.path, flags)?.signingInfo
            fun hashes(signers: Array<Signature>?) = signers?.map { UpdateLogic.sha256Hex(it.toByteArray()) }?.toSet()
            UpdateLogic.signatureCheck(
                installed = hashes(installed?.apkContentsSigners),
                installedHistory = hashes(installed?.signingCertificateHistory).orEmpty(),
                archive = hashes(archive?.apkContentsSigners),
            )
        }.getOrDefault(UpdateLogic.SignatureCheck.UNKNOWN)
    }

    /** The number in a tag like build-42, or null for any other tag. */
    fun buildNumber(tag: String): Int? = Regex("build-(\\d+)").matchEntire(tag)?.groupValues?.get(1)?.toIntOrNull()
}
