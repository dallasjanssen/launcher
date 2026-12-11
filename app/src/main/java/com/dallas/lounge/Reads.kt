package com.dallas.lounge

/** What Cable TV's /meta row said. Plain data, so the decisions below can be tested on the JVM. */
data class Meta(
    val contract: Int,
    val build: Long,
    val features: Set<String>,
    val busy: Boolean,
    val updatedAt: Long,
    val profile: String,
) {
    /** A busy flag older than six hours is stale and counts as not busy. */
    fun busyNow(now: Long): Boolean = busy && updatedAt > 0L && now - updatedAt <= STALE_BUSY_MS

    companion object {
        const val STALE_BUSY_MS = 6L * 60 * 60 * 1000
    }
}

/** Which Cable TV paths Lounge may read, and whether to nudge the viewer to update Cable TV. */
data class Reads(
    val channels: Boolean,
    val last: Boolean,
    val cont: Boolean,
    val promptUpdateCableTv: Boolean,
) {
    companion object {
        val NONE = Reads(channels = false, last = false, cont = false, promptUpdateCableTv = false)
    }
}

/** Splits the /meta features column into a set. */
fun parseFeatures(text: String?): Set<String> =
    text.orEmpty().split(',').map { it.trim() }.filter { it.isNotEmpty() }.toSet()

/**
 * The version fallback from the contract. When /meta answered, its features decide, and a path whose
 * feature is absent is never read. Otherwise the installed Cable TV versionCode decides: from
 * BUILD_LAST_CONTINUE all three v1 paths, from BUILD_FAVORITES channels only, below that nothing and the
 * "Update Cable TV" prompt. Not installed means nothing and no prompt, since there is nothing to update.
 */
fun decideReads(meta: Meta?, cableTvBuild: Long?): Reads {
    if (meta != null) {
        return Reads(
            channels = Contract.FEATURE_CHANNELS in meta.features,
            last = Contract.FEATURE_LAST in meta.features,
            cont = Contract.FEATURE_CONTINUE in meta.features,
            promptUpdateCableTv = false,
        )
    }
    return when {
        cableTvBuild == null -> Reads.NONE
        cableTvBuild >= Contract.BUILD_LAST_CONTINUE -> Reads(channels = true, last = true, cont = true, promptUpdateCableTv = false)
        cableTvBuild >= Contract.BUILD_FAVORITES -> Reads(channels = true, last = false, cont = false, promptUpdateCableTv = false)
        else -> Reads(channels = false, last = false, cont = false, promptUpdateCableTv = true)
    }
}

/**
 * Milliseconds until the earliest programme end among [nowEnds] that is still in the future, plus one
 * second, so the rows can be read again right after what is on changes. Null when there is none. Ends that
 * already passed (a stale guide) are ignored, so they can never cause a tight reload loop.
 */
fun millisUntilNextRefresh(nowEnds: List<Long>, now: Long): Long? =
    nowEnds.filter { it > now }.minOrNull()?.let { it - now + 1_000L }

/** How far through a programme [now] is, 0..1, or null when the times are unusable. */
fun programProgress(nowStart: Long, nowEnd: Long, now: Long): Float? {
    if (nowEnd <= nowStart) return null
    return ((now - nowStart).toFloat() / (nowEnd - nowStart)).coerceIn(0f, 1f)
}
