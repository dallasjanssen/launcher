package com.dallas.lounge

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** The updater's own small store: per repo ETag plus parsed releases, and the one-time overnight notice. */
class UpdatePrefs(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("updater", Context.MODE_PRIVATE)

    fun etag(repo: String): String? = prefs.getString("etag:$repo", null)

    fun cached(repo: String): List<UpdateLogic.Candidate>? = runCatching {
        val array = JSONArray(prefs.getString("releases:$repo", null) ?: return null)
        (0 until array.length()).map {
            val o = array.getJSONObject(it)
            UpdateLogic.Candidate(o.getInt("code"), o.getString("url"), o.optString("sha256").ifEmpty { null })
        }
    }.getOrNull()

    fun save(repo: String, etag: String?, candidates: List<UpdateLogic.Candidate>) {
        val array = JSONArray()
        candidates.forEach { array.put(JSONObject().put("code", it.code).put("url", it.apkUrl).put("sha256", it.sha256 ?: "")) }
        prefs.edit().putString("releases:$repo", array.toString()).apply {
            if (etag != null) putString("etag:$repo", etag) else remove("etag:$repo")
        }.apply()
    }

    /** Remembers that an unattended install finished, to be shown once on the home screen. */
    fun setOvernightNotice(text: String) = prefs.edit().putString("overnight_notice", text).apply()

    /** Returns the notice and clears it, so it is shown once. */
    fun takeOvernightNotice(): String? {
        val text = prefs.getString("overnight_notice", null) ?: return null
        prefs.edit().remove("overnight_notice").apply()
        return text
    }
}
