package com.dallas.lounge

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Log
import android.util.LruCache
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/** Cable TV shares the active profile's favorites here. */
val FAVORITES_URI: Uri = providerUri(Contract.PATH_CHANNELS)

/** The channel last watched in Cable TV, which is where Watch Live TV goes. */
val LAST_CHANNEL_URI: Uri = providerUri(Contract.PATH_LAST)

/** Jellyfin's Continue Watching, shared by Cable TV. */
val CONTINUE_URI: Uri = providerUri(Contract.PATH_CONTINUE)

/** Cable TV's version and feature list (contract v2). Older Cable TV builds don't have it. */
val META_URI: Uri = providerUri(Contract.PATH_META)

/** Every path Cable TV serves, for the change observer. */
val PROVIDER_URI: Uri = Uri.parse("content://" + Contract.AUTHORITY)

private fun providerUri(path: String): Uri = Uri.parse("content://" + Contract.AUTHORITY + "/" + path)

/**
 * Reads /meta. Null when Cable TV is missing, predates contract v2, or the read fails, which sends
 * [decideReads] to the versionCode fallback. Call off the main thread.
 */
fun loadMeta(context: Context): Meta? = try {
    context.contentResolver.query(META_URI, null, null, null, null)?.use { c ->
        fun str(col: String) = c.getColumnIndex(col).takeIf { it >= 0 && !c.isNull(it) }?.let { c.getString(it) }
        fun long(col: String) = str(col)?.toLongOrNull() ?: 0L
        if (!c.moveToFirst()) null
        else Meta(
            contract = long(COL_M_CONTRACT).toInt(),
            build = long(COL_M_BUILD),
            features = parseFeatures(str(COL_M_FEATURES)),
            busy = long(COL_M_BUSY) == 1L,
            updatedAt = long(COL_M_UPDATED_AT),
            profile = str(COL_M_PROFILE).orEmpty(),
        )
    }
} catch (e: Exception) {
    Log.w("Lounge", "Couldn't read Cable TV meta", e)
    null
}

/** What to read from Cable TV right now. Call off the main thread. */
fun readDecision(context: Context): Reads =
    decideReads(loadMeta(context), Updater.installedVersion(context, Contract.CABLETV_PACKAGE))

/** A Jellyfin title to resume. [image] is a content:// address Cable TV serves, never a Jellyfin one. */
data class ContinueItem(
    val id: String,
    val title: String,
    val subtitle: String,
    val progress: Float,
    val minutesLeft: Int?,
    val image: String?,
) {
    fun openUri(): Uri = Uri.parse(Contract.jellyfinLink(id))
}

/** Reads Continue Watching from Cable TV. Empty when Jellyfin isn't set up there. Call off the main thread. */
fun loadContinue(context: Context): List<ContinueItem> = try {
    context.contentResolver.query(CONTINUE_URI, null, null, null, null)?.use { c ->
        fun str(col: String) = c.getColumnIndex(col).takeIf { it >= 0 && !c.isNull(it) }?.let { c.getString(it) }
        buildList {
            while (c.moveToNext()) {
                val id = str(COL_C_ID) ?: continue
                add(
                    ContinueItem(
                        id = id,
                        title = str(COL_C_TITLE).orEmpty(),
                        subtitle = str(COL_C_SUBTITLE).orEmpty(),
                        progress = str(COL_C_PROGRESS)?.toFloatOrNull() ?: 0f,
                        minutesLeft = str(COL_C_MINUTES_LEFT)?.toIntOrNull(),
                        image = str(COL_C_IMAGE),
                    )
                )
            }
        }
    } ?: emptyList()
} catch (e: Exception) {
    Log.w("Lounge", "Couldn't read Continue Watching", e)
    emptyList()
}

/** One favorite channel, with what is on now from Cable TV's saved guide. */
data class FavoriteChannel(
    val id: String,
    val number: Int,
    val name: String,
    val logoUrl: String?,
    val nowTitle: String?,
    val nowStart: Long,
    val nowEnd: Long,
    val nextTitle: String?,
) {
    /** How far through the current programme we are, 0..1, or null when the guide has nothing. */
    fun progress(now: Long = System.currentTimeMillis()): Float? {
        if (nowTitle == null) return null
        return programProgress(nowStart, nowEnd, now)
    }

    fun tuneUri(): Uri = Uri.parse(Contract.channelLink(id))
}

/**
 * Reads Cable TV's favorites. Empty when Cable TV is missing, too old to share them, or hasn't
 * loaded its channels yet. Call off the main thread.
 */
fun loadFavorites(context: Context): List<FavoriteChannel> = loadChannels(context, FAVORITES_URI)

/** The channel Watch Live TV will tune to. Null when Cable TV hasn't shared one. Call off the main thread. */
fun loadLastChannel(context: Context): FavoriteChannel? = loadChannels(context, LAST_CHANNEL_URI).firstOrNull()

private fun loadChannels(context: Context, uri: Uri): List<FavoriteChannel> = try {
    context.contentResolver.query(uri, null, null, null, null)?.use { c ->
        fun str(col: String) = c.getColumnIndex(col).takeIf { it >= 0 && !c.isNull(it) }?.let { c.getString(it) }
        fun long(col: String) = c.getColumnIndex(col).takeIf { it >= 0 && !c.isNull(it) }?.let { c.getLong(it) } ?: 0L
        buildList {
            while (c.moveToNext()) {
                val id = str(COL_ID) ?: continue
                add(
                    FavoriteChannel(
                        id = id,
                        number = long(COL_NUMBER).toInt(),
                        name = str(COL_NAME).orEmpty(),
                        logoUrl = str(COL_LOGO),
                        nowTitle = str(COL_NOW_TITLE),
                        nowStart = long(COL_NOW_START),
                        nowEnd = long(COL_NOW_END),
                        nextTitle = str(COL_NEXT_TITLE),
                    )
                )
            }
        }
    } ?: emptyList()
} catch (e: Exception) {
    Log.w("Lounge", "Couldn't read channels from Cable TV", e)
    emptyList()
}

/**
 * Channel logos, kept in memory and on disk so the row draws instantly after the first time.
 * Downloads are shrunk to tile size before they are kept.
 */
object Logos {
    private val memory = LruCache<String, ImageBitmap>(64)

    fun cached(url: String): ImageBitmap? = memory.get(url)

    /** Call off the main thread. Null when the logo can't be fetched or read. */
    fun load(context: Context, url: String): ImageBitmap? {
        memory.get(url)?.let { return it }
        // Cable TV serves its pictures itself and keeps its own copies, so these are only kept in memory.
        if (url.startsWith("content://")) {
            val bytes = runCatching { context.contentResolver.openInputStream(Uri.parse(url))?.use { it.readBytes() } }.getOrNull()
            return bytes?.let { decode(it, 640) }?.asImageBitmap()?.also { memory.put(url, it) }
        }
        val file = File(File(context.cacheDir, "logos").apply { mkdirs() }, sha1(url))
        val bitmap = (if (file.exists()) decode(file.readBytes()) else null)
            ?: download(url)?.let { bytes -> decode(bytes)?.also { runCatching { file.writeBytes(bytes) } } }
        return bitmap?.asImageBitmap()?.also { memory.put(url, it) }
    }

    private fun download(url: String): ByteArray? = runCatching {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 8_000
        conn.readTimeout = 8_000
        conn.instanceFollowRedirects = true
        try {
            if (conn.responseCode !in 200..299) return null
            conn.inputStream.use { it.readBytes() }.takeIf { it.size in 1..4_000_000 }
        } finally {
            conn.disconnect()
        }
    }.getOrNull()

    private fun decode(bytes: ByteArray, maxWidth: Int = 320): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0) return null
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= maxWidth) sample *= 2
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
    }

    private fun sha1(text: String): String =
        MessageDigest.getInstance("SHA-1").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }
}
