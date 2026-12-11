package com.dallas.lounge

object Contract {
    const val VERSION = 2
    const val CABLETV_PACKAGE = "com.dallas.cabletv"
    const val LOUNGE_PACKAGE = "com.dallas.lounge"
    const val AUTHORITY = "com.dallas.cabletv.favorites"

    const val PATH_CHANNELS = "channels"   // v1
    const val PATH_LAST = "last"           // v1
    const val PATH_CONTINUE = "continue"   // v1
    const val PATH_IMAGE = "image"         // v1, content://AUTHORITY/image/<kind>/<id>
    const val PATH_META = "meta"           // v2

    val CHANNEL_COLUMNS = arrayOf("id", "number", "name", "logo", "now_title", "now_start", "now_end", "next_title", "next_start")
    val CONTINUE_COLUMNS = arrayOf("id", "title", "subtitle", "progress", "minutes_left", "image")
    val META_COLUMNS = arrayOf("contract", "build", "features", "busy", "updated_at", "profile")

    const val FEATURE_CHANNELS = "channels"
    const val FEATURE_LAST = "last"
    const val FEATURE_CONTINUE = "continue"
    const val FEATURE_IMAGE = "image"
    const val FEATURE_BUSY = "busy"

    const val LINK_SCHEME = "cabletv"
    const val LINK_LIVE = "cabletv://live"
    fun channelLink(id: String) = "cabletv://channel?id=" + java.net.URLEncoder.encode(id, "UTF-8")
    fun jellyfinLink(id: String) = "cabletv://jellyfin/" + java.net.URLEncoder.encode(id, "UTF-8")

    /** Cable TV builds that predate /meta, used by Lounge when /meta is unavailable. */
    const val BUILD_FAVORITES = 96     // /channels
    const val BUILD_LAST_CONTINUE = 128 // /last and /continue
}
