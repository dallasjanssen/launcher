package com.dallas.lounge

import org.json.JSONException
import org.json.JSONObject

/** One message to show over whatever is on screen. */
data class TvNotice(
    val title: String,
    val message: String,
    /** An http or https picture, such as a camera snapshot. */
    val image: String? = null,
    /** The stripe down the side, as an opaque ARGB color. */
    val color: Int = DEFAULT_COLOR,
    val seconds: Int = DEFAULT_SECONDS,
    /** A new message with the same tag takes the place of the one on screen. */
    val tag: String? = null,
) {
    class Invalid(message: String) : Exception(message)

    companion object {
        const val DEFAULT_COLOR = 0xFFF6A723.toInt()
        const val DEFAULT_SECONDS = 8
        private const val MAX_SECONDS = 120

        /** Reads the JSON Home Assistant sends. Throws [Invalid] with a reason worth showing in its log. */
        fun parse(json: String): TvNotice {
            val o = try {
                JSONObject(json)
            } catch (e: JSONException) {
                throw Invalid("The body must be a JSON object")
            }
            fun text(name: String, max: Int): String =
                if (o.isNull(name)) "" else o.get(name).toString().trim().take(max)

            val title = text("title", 120)
            val message = text("message", 600)
            if (title.isEmpty() && message.isEmpty()) throw Invalid("Send a title or a message")

            val image = text("image", 2000).ifEmpty { null }
            if (image != null && !image.startsWith("http://", true) && !image.startsWith("https://", true)) {
                throw Invalid("image must start with http:// or https://")
            }
            val hex = text("color", 20).removePrefix("#")
            val color = when {
                hex.isEmpty() -> DEFAULT_COLOR
                Regex("[0-9a-fA-F]{6}").matches(hex) -> hex.toInt(16) or 0xFF000000.toInt()
                else -> throw Invalid("color must look like #FF5252")
            }
            val duration = text("duration", 20)
            val seconds = if (duration.isEmpty()) DEFAULT_SECONDS else {
                duration.toDoubleOrNull()?.takeIf { it > 0 }?.toInt()?.coerceIn(1, MAX_SECONDS)
                    ?: throw Invalid("duration must be a number of seconds")
            }
            return TvNotice(title, message, image, color, seconds, text("tag", 100).ifEmpty { null })
        }
    }
}
