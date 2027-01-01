package com.dallas.lounge

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.compose.ui.graphics.toArgb
import androidx.core.content.res.ResourcesCompat
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

/**
 * Shows messages in the top right corner over whatever app is open. An accessibility service may draw
 * this kind of window without any extra permission. It never takes focus, so the remote keeps
 * controlling the app underneath. Main thread only.
 */
class NoticeOverlay(private val service: AccessibilityService) {
    private class Shown(val notice: TvNotice, val card: View, val timeout: Runnable)

    private val handler = Handler(Looper.getMainLooper())
    private val windows = service.getSystemService(WindowManager::class.java)
    private var stack: LinearLayout? = null
    // Newest first, the same order as on screen.
    private val shown = mutableListOf<Shown>()

    fun show(notice: TvNotice) {
        val stack = stack ?: openWindow() ?: return
        val same = if (notice.tag == null) null else shown.firstOrNull { it.notice.tag == notice.tag }
        if (same != null) remove(same)
        while (shown.size >= MAX_SHOWN) remove(shown.last())

        val card = noticeCard(service, notice)
        lateinit var entry: Shown
        entry = Shown(notice, card) { fadeOut(entry) }
        shown.add(0, entry)
        stack.addView(card, 0)
        // A replacement takes over in place; a new message slides in.
        if (same == null) {
            card.alpha = 0f
            card.translationX = service.dp(40).toFloat()
            card.animate().alpha(1f).translationX(0f).setDuration(220).start()
        }
        handler.postDelayed(entry.timeout, notice.seconds * 1000L)
        notice.image?.let { loadImage(it, card) }
    }

    /** Takes everything down at once, for when the service stops. */
    fun close() {
        shown.toList().forEach(::remove)
        closeWindowIfEmpty()
    }

    private fun fadeOut(entry: Shown) {
        entry.card.animate().alpha(0f).setDuration(220).withEndAction {
            remove(entry)
            closeWindowIfEmpty()
        }.start()
    }

    private fun remove(entry: Shown) {
        if (!shown.remove(entry)) return
        handler.removeCallbacks(entry.timeout)
        entry.card.animate().cancel()
        stack?.removeView(entry.card)
    }

    private fun openWindow(): LinearLayout? {
        val view = LinearLayout(service).apply { orientation = LinearLayout.VERTICAL }
        val params = WindowManager.LayoutParams(
            service.dp(CARD_WIDTH),
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.END
            x = service.dp(32)
            y = service.dp(24)
            title = "Lounge notices"
        }
        return runCatching { windows.addView(view, params) }
            .onFailure { Log.w("Lounge", "Couldn't show a notice", it) }
            .map { view.also { stack = it } }
            .getOrNull()
    }

    private fun closeWindowIfEmpty() {
        if (shown.isNotEmpty()) return
        stack?.let { runCatching { windows.removeViewImmediate(it) } }
        stack = null
    }

    /** The message is already up by now; the picture joins it when it arrives, or not at all. */
    private fun loadImage(url: String, card: View) {
        thread(name = "notice-image", isDaemon = true) {
            val bitmap = runCatching { download(url) }
                .onFailure { Log.w("Lounge", "Couldn't load a notice's picture: ${it.javaClass.simpleName}") }
                .getOrNull() ?: return@thread
            handler.post {
                card.findViewById<ImageView>(R.id.notice_image)?.apply {
                    setImageBitmap(bitmap)
                    visibility = View.VISIBLE
                }
            }
        }
    }

    private fun download(url: String): Bitmap? {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 5_000
        conn.readTimeout = 10_000
        try {
            val bytes = conn.inputStream.use { input ->
                val out = ByteArrayOutputStream()
                val buffer = ByteArray(16 * 1024)
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    out.write(buffer, 0, n)
                    if (out.size() > MAX_IMAGE_BYTES) return null
                }
                out.toByteArray()
            }
            // A 4K snapshot is decoded near the size it's shown, to spare the TV's memory.
            val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
            var sample = 1
            while (options.outWidth / (sample * 2) >= service.dp(CARD_WIDTH)) sample *= 2
            options.inJustDecodeBounds = false
            options.inSampleSize = sample
            return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
        } finally {
            conn.disconnect()
        }
    }

    private companion object {
        const val MAX_SHOWN = 3
        const val MAX_IMAGE_BYTES = 8 * 1024 * 1024
    }
}

internal const val CARD_WIDTH = 340

internal fun Context.dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

/** Plain views, because Compose needs an activity's lifecycle that a service doesn't have. */
internal fun noticeCard(context: Context, notice: TvNotice): View {
    fun text(value: String, font: Int, size: Float, color: Int, lines: Int) = TextView(context).apply {
        text = value
        typeface = ResourcesCompat.getFont(context, font)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, size)
        setTextColor(color)
        maxLines = lines
        ellipsize = TextUtils.TruncateAt.END
    }

    val words = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(context.dp(16), context.dp(13), context.dp(16), context.dp(14))
        if (notice.title.isNotEmpty()) addView(text(notice.title, R.font.figtree_bold, 17f, Ink.Text.toArgb(), 2))
        if (notice.message.isNotEmpty()) addView(text(notice.message, R.font.figtree_medium, 14f, Ink.Text2.toArgb(), 5))
    }
    val image = ImageView(context).apply {
        id = R.id.notice_image
        scaleType = ImageView.ScaleType.CENTER_CROP
        visibility = View.GONE
    }
    val column = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        addView(image, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, context.dp(180)))
        addView(words)
    }
    val stripe = View(context).apply { setBackgroundColor(notice.color) }
    return LinearLayout(context).apply {
        background = GradientDrawable().apply {
            setColor(Color.argb(0xF2, 0x17, 0x1A, 0x20))
            cornerRadius = context.dp(14).toFloat()
        }
        clipToOutline = true
        addView(stripe, LinearLayout.LayoutParams(context.dp(5), ViewGroup.LayoutParams.MATCH_PARENT))
        addView(column, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            .apply { bottomMargin = context.dp(10) }
    }
}
