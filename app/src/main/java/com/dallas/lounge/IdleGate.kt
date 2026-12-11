package com.dallas.lounge

import android.content.Context
import android.net.Uri

/** Whether an unattended Cable TV update may install right now. See "Overnight idle update" in contract-v2. */
object IdleGate {
    // Every Cable TV provider literal lives here, so swapping in the shared Contract.kt is one edit.
    private val META_URI = "content://${Contract.AUTHORITY}/${Contract.PATH_META}"
    private const val COL_BUSY = "busy"          // Contract.META_COLUMNS
    private const val COL_UPDATED_AT = "updated_at" // Contract.META_COLUMNS

    const val WINDOW_START_HOUR = 2
    const val WINDOW_END_HOUR = 5
    const val BUSY_STALE_MS = 6L * 60 * 60 * 1000

    /** What /meta said: [busy] is 1 or 0, [updatedAtMs] when it was last written. */
    data class Meta(val busy: Int, val updatedAtMs: Long)

    enum class Verdict { GO, OUTSIDE_WINDOW, META_UNAVAILABLE, BUSY, LOUNGE_VISIBLE, NOT_SILENT }

    /** Set by MainActivity, which is the only Lounge screen. The job runs in the same process. */
    @Volatile var loungeVisible = false

    fun inWindow(hourOfDay: Int): Boolean = hourOfDay in WINDOW_START_HOUR until WINDOW_END_HOUR

    /** busy=1 counts only while it is fresh; one older than six hours is stale, meaning not busy. */
    fun isBusy(meta: Meta, nowMs: Long): Boolean = meta.busy == 1 && nowMs - meta.updatedAtMs <= BUSY_STALE_MS

    /**
     * [silentInstallPossible] is false when Lounge is not Cable TV's installer of record, because Android
     * would then ask for confirmation, which nobody is awake to give.
     */
    fun decide(hourOfDay: Int, nowMs: Long, meta: Meta?, loungeVisible: Boolean, silentInstallPossible: Boolean): Verdict = when {
        !inWindow(hourOfDay) -> Verdict.OUTSIDE_WINDOW
        meta == null -> Verdict.META_UNAVAILABLE
        isBusy(meta, nowMs) -> Verdict.BUSY
        loungeVisible -> Verdict.LOUNGE_VISIBLE
        !silentInstallPossible -> Verdict.NOT_SILENT
        else -> Verdict.GO
    }

    /** Reads /meta, or null when Cable TV is missing, too old to have it, or it fails. */
    fun readMeta(context: Context): Meta? = runCatching {
        context.contentResolver.query(Uri.parse(META_URI), null, null, null, null)?.use { c ->
            if (!c.moveToFirst()) return null
            val busy = c.getColumnIndex(COL_BUSY).takeIf { it >= 0 } ?: return null
            val updated = c.getColumnIndex(COL_UPDATED_AT).takeIf { it >= 0 } ?: return null
            Meta(c.getInt(busy), c.getLong(updated))
        }
    }.getOrNull()
}
