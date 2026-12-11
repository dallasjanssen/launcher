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
import java.net.URLEncoder
import java.security.MessageDigest

/** Cable TV shares the active profile's favorites here. */
val FAVORITES_URI: Uri = Uri.parse("content://com.dallas.cabletv.favorites/channels")

/** The channel last watched in Cable TV, which is where Watch Live TV goes. */
val LAST_CHANNEL_URI: Uri = Uri.parse("content://com.dallas.cabletv.favorites/last")

/** Jellyfin's Continue Watching, shared by Cable TV. */
val CONTINUE_URI: Uri = Uri.parse("content://com.dallas.cabletv.favorites/continue")

/** A Jellyfin title to resume. [image] is a content:// address Cable TV serves, never a Jellyfin one. */
data class ContinueItem(
    val id: String,
    val title: String,
    val subtitle: String,
    val progress: Float,
    val minutesLeft: Int?,
    val image: String?,
) {
    fun openUri(): Uri = Uri.parse("cabletv://jellyfin/" + URLEncoder.encode(id, "UTF-8"))
}

/** Reads Continue Watching from Cable TV. Empty when Jellyfin isn't set up there. Call off the main thread. */
fun loadContinue(context: Context): List<ContinueItem> = try {
    context.contentResolver.query(CONTINUE_URI, null, null, null, null)?.use { c ->
        fun str(col: String) = c.getColumnIndex(col).takeIf { it >= 0 && !c.isNull(it) }?.let { c.getString(it) }
        buildList {
            while (c.moveToNext()) {
                val id = str("id") ?: continue
                add(
                    ContinueItem(
                        id = id,
                        title = str("title").orEmpty(),
                        subtitle = str("subtitle").orEmpty(),
                        progress = str("progress")?.toFloatOrNull() ?: 0f,
                        minutesLeft = str("minutes_left")?.toIntOrNull(),
                        image = str("image"),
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
        if (nowTitle == null || nowEnd <= nowStart) return null
        return ((now - nowStart).toFloat() / (nowEnd - nowStart)).coerceIn(0f, 1f)
    }

    fun tuneUri(): Uri = Uri.parse("cabletv://channel?id=" + URLEncoder.encode(id, "UTF-8"))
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
                val id = str("id") ?: continue
                add(
                    FavoriteChannel(
                        id = id,
                        number = long("number").toInt(),
                        name = str("name").orEmpty(),
                        logoUrl = str("logo"),
                        nowTitle = str("now_title"),
                        nowStart = long("now_start"),
                        nowEnd = long("now_end"),
                        nextTitle = str("next_title"),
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
