package com.mina.sammymusic.ui

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.graphics.PathParser
import com.mina.sammymusic.data.Track

/** The app's colours: a dark record shop with brightly printed sleeves. */
object Pal {
    val INK = Color.parseColor("#122027")
    val PANEL = Color.parseColor("#1D323B")
    val LINE = Color.parseColor("#33505B")
    val CREAM = Color.parseColor("#FFF3DC")
    val DIM = Color.parseColor("#A9BDC2")
    val TOMATO = Color.parseColor("#FF5638")
    val SUN = Color.parseColor("#FFC928")
    val MINT = Color.parseColor("#35D6AE")
    val SKY = Color.parseColor("#57B8FF")
    val PINK = Color.parseColor("#FF8DB0")
    val SLEEVES = intArrayOf(TOMATO, SUN, MINT, SKY, PINK, CREAM)
}

fun Context.dp(v: Number): Int = (v.toFloat() * resources.displayMetrics.density + 0.5f).toInt()
fun View.dp(v: Number): Int = context.dp(v)
fun withAlpha(c: Int, a: Int) = Color.argb(a, Color.red(c), Color.green(c), Color.blue(c))
fun mix(a: Int, b: Int, f: Float) = Color.rgb(
    (Color.red(a) + (Color.red(b) - Color.red(a)) * f).toInt(), (Color.green(a) + (Color.green(b) - Color.green(a)) * f).toInt(), (Color.blue(a) + (Color.blue(b) - Color.blue(a)) * f).toInt())

fun clock(ms: Long): String { val s = ms.coerceAtLeast(0) / 1000; return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60) }

object Icons {
    const val HOME = "M10,20v-6h4v6h5v-8h3L12,3 2,12h3v8z"
    const val GRID = "M3,3h8v8H3zM13,3h8v8h-8zM3,13h8v8H3zM13,13h8v8h-8z"
    const val SEARCH = "M15.5,14h-0.79l-0.28,-0.27C15.41,12.59 16,11.11 16,9.5 16,5.91 13.09,3 9.5,3S3,5.91 3,9.5 5.91,16 9.5,16c1.61,0 3.09,-0.59 4.23,-1.57l0.27,0.28v0.79l5,4.99L20.49,19l-4.99,-5zM9.5,14C7.01,14 5,11.99 5,9.5S7.01,5 9.5,5 14,7.01 14,9.5 11.99,14 9.5,14z"
    const val NAS = "M4,3h16a1,1 0 0 1 1,1v6a1,1 0 0 1 -1,1H4a1,1 0 0 1 -1,-1V4a1,1 0 0 1 1,-1zM6,6v2h2V6zM4,13h16a1,1 0 0 1 1,1v6a1,1 0 0 1 -1,1H4a1,1 0 0 1 -1,-1v-6a1,1 0 0 1 1,-1zM6,16v2h2v-2z"
    const val PLAY = "M8,5v14l11,-7z"
    const val PAUSE = "M6,19h4V5H6v14zM14,5v14h4V5h-4z"
    const val NEXT = "M6,18l8.5,-6L6,6v12zM16,6v12h2V6h-2z"
    const val PREV = "M6,6h2v12H6zM9.5,12l8.5,6V6z"
    const val SHUFFLE = "M10.59,9.17L5.41,4 4,5.41l5.17,5.17 1.42,-1.41zM14.5,4l2.04,2.04L4,18.59 5.41,20 17.96,7.46 20,9.5V4h-5.5zM14.83,13.41l-1.41,1.41 3.13,3.13L14.5,20H20v-5.5l-2.04,2.04 -3.13,-3.13z"
    const val REPEAT = "M7,7h10v3l4,-4 -4,-4v3H5v6h2V7zM17,17H7v-3l-4,4 4,4v-3h12v-6h-2v4z"
    const val REPEAT_ONE = "M7,7h10v3l4,-4 -4,-4v3H5v6h2V7zM17,17H7v-3l-4,4 4,4v-3h12v-6h-2v4zM13,15V9h-1l-2,1v1h1.5v4H13z"
    const val HEART = "M12,21.35l-1.45,-1.32C5.4,15.36 2,12.28 2,8.5 2,5.42 4.42,3 7.5,3c1.74,0 3.41,0.81 4.5,2.09C13.09,3.81 14.76,3 16.5,3 19.58,3 22,5.42 22,8.5c0,3.78 -3.4,6.86 -8.55,11.54L12,21.35z"
    const val HEART_LINE = "M16.5,3c-1.74,0 -3.41,0.81 -4.5,2.09C10.91,3.81 9.24,3 7.5,3 4.42,3 2,5.42 2,8.5c0,3.78 3.4,6.86 8.55,11.54L12,21.35l1.45,-1.32C18.6,15.36 22,12.28 22,8.5 22,5.42 19.58,3 16.5,3zM12.1,18.55l-0.1,0.1 -0.1,-0.1C7.14,14.24 4,11.39 4,8.5 4,6.5 5.5,5 7.5,5c1.54,0 3.04,0.99 3.57,2.36h1.87C13.46,5.99 14.96,5 16.5,5c2,0 3.5,1.5 3.5,3.5 0,2.89 -3.14,5.74 -7.9,10.05z"
    const val LIST = "M3,6h13v2H3zM3,11h13v2H3zM3,16h9v2H3zM18,11l5,3.5 -5,3.5z"
    const val FACES = "M12,2a10,10 0 1,0 0,20a10,10 0 1,0 0,-20zM12,8.5a3.5,3.5 0 1,1 0,7a3.5,3.5 0 1,1 0,-7zM12,11a1,1 0 1,0 0,2a1,1 0 1,0 0,-2z"
    const val FOLDER = "M10,4H4c-1.1,0 -2,0.9 -2,2v12c0,1.1 0.9,2 2,2h16c1.1,0 2,-0.9 2,-2V8c0,-1.1 -0.9,-2 -2,-2h-8l-2,-2z"
    const val NOTE = "M12,3v10.55c-0.59,-0.34 -1.27,-0.55 -2,-0.55 -2.21,0 -4,1.79 -4,4s1.79,4 4,4 4,-1.79 4,-4V7h4V3h-6z"
    const val GEAR = "M19.14,12.94c0.04,-0.3 0.06,-0.61 0.06,-0.94 0,-0.32 -0.02,-0.64 -0.07,-0.94l2.03,-1.58c0.18,-0.14 0.23,-0.41 0.12,-0.61l-1.92,-3.32c-0.12,-0.22 -0.37,-0.29 -0.59,-0.22l-2.39,0.96c-0.5,-0.38 -1.03,-0.7 -1.62,-0.94l-0.36,-2.54c-0.04,-0.24 -0.24,-0.41 -0.48,-0.41h-3.84c-0.24,0 -0.43,0.17 -0.47,0.41l-0.36,2.54c-0.59,0.24 -1.13,0.57 -1.62,0.94l-2.39,-0.96c-0.22,-0.08 -0.47,0 -0.59,0.22L2.74,8.87c-0.12,0.21 -0.08,0.47 0.12,0.61l2.03,1.58c-0.05,0.3 -0.09,0.63 -0.09,0.94s0.02,0.64 0.07,0.94l-2.03,1.58c-0.18,0.14 -0.23,0.41 -0.12,0.61l1.92,3.32c0.12,0.22 0.37,0.29 0.59,0.22l2.39,-0.96c0.5,0.38 1.03,0.7 1.62,0.94l0.36,2.54c0.05,0.24 0.24,0.41 0.48,0.41h3.84c0.24,0 0.44,-0.17 0.47,-0.41l0.36,-2.54c0.59,-0.24 1.13,-0.56 1.62,-0.94l2.39,0.96c0.22,0.08 0.47,0 0.59,-0.22l1.92,-3.32c0.12,-0.22 0.07,-0.47 -0.12,-0.61l-2.01,-1.58zM12,15.6c-1.98,0 -3.6,-1.62 -3.6,-3.6s1.62,-3.6 3.6,-3.6 3.6,1.62 3.6,3.6 -1.62,3.6 -3.6,3.6z"
    const val PLUS = "M19,13h-6v6h-2v-6H5v-2h6V5h2v6h6v2z"
}

/** A 24x24 icon path that takes its colour from the view's state. */
class IconDrawable(data: String, private val size: Int, var color: Int) : Drawable() {
    private val path: Path = PathParser.createPathFromPathData(data).apply { fillType = Path.FillType.EVEN_ODD }
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    override fun draw(c: Canvas) {
        p.color = color
        c.save(); c.translate(bounds.left.toFloat(), bounds.top.toFloat()); c.scale(bounds.width() / 24f, bounds.height() / 24f); c.drawPath(path, p); c.restore()
    }
    override fun getIntrinsicWidth() = size
    override fun getIntrinsicHeight() = size
    override fun setAlpha(a: Int) { p.alpha = a }
    override fun setColorFilter(f: ColorFilter?) { p.colorFilter = f }
    @Deprecated("Deprecated in Java") override fun getOpacity() = PixelFormat.TRANSLUCENT
}

fun box(color: Int, radius: Int, stroke: Int = 0, strokeColor: Int = 0) = GradientDrawable().apply {
    setColor(color); cornerRadius = radius.toFloat(); if (stroke > 0) setStroke(stroke, strokeColor)
}

/** Focus is one thing everywhere: a sun-yellow block with ink-coloured text. */
fun Context.focusable(normal: Int = Color.TRANSPARENT, selected: Int = Pal.LINE, radius: Int = dp(10)) = StateListDrawable().apply {
    addState(intArrayOf(android.R.attr.state_focused), box(Pal.SUN, radius))
    addState(intArrayOf(android.R.attr.state_selected), box(selected, radius))
    addState(intArrayOf(), box(normal, radius))
}

fun inks(normal: Int, selected: Int = normal) = android.content.res.ColorStateList(
    arrayOf(intArrayOf(android.R.attr.state_focused), intArrayOf(android.R.attr.state_selected), intArrayOf()), intArrayOf(Pal.INK, selected, normal))

fun Context.label(s: CharSequence, sp: Number, color: Int = Pal.CREAM, bold: Boolean = false, lines: Int = 1) = TextView(this).apply {
    text = s; setTextSize(TypedValue.COMPLEX_UNIT_SP, sp.toFloat()); setTextColor(color); includeFontPadding = false
    if (bold) typeface = Typeface.DEFAULT_BOLD
    maxLines = lines; ellipsize = TextUtils.TruncateAt.END
    if (lines == 1) isSingleLine = true
}

fun Context.button(s: String, icon: String? = null, onClick: (View) -> Unit) = label(s, 15, Pal.CREAM, true).apply {
    isFocusable = true; isClickable = true
    gravity = Gravity.CENTER
    setPadding(dp(16), dp(10), dp(16), dp(10))
    background = focusable(Pal.PANEL)
    setTextColor(inks(Pal.CREAM))
    if (icon != null) {
        val d = IconDrawable(icon, dp(18), Pal.CREAM); d.setBounds(0, 0, dp(18), dp(18))
        setCompoundDrawables(d, null, null, null); compoundDrawablePadding = dp(8)
    }
    setOnFocusChangeListener { _, f -> (compoundDrawables[0] as? IconDrawable)?.let { it.color = if (f) Pal.INK else Pal.CREAM; it.invalidateSelf() } }
    setOnClickListener(onClick)
}

fun Context.column(vararg v: View) = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; v.forEach { addView(it) } }
fun Context.row(vararg v: View) = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; v.forEach { addView(it) } }

fun lp(w: Int, h: Int, weight: Float = 0f, l: Int = 0, t: Int = 0, r: Int = 0, b: Int = 0) = LinearLayout.LayoutParams(w, h, weight).apply { setMargins(l, t, r, b) }
const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT

class SquareImage(ctx: Context) : ImageView(ctx) {
    init { scaleType = ScaleType.CENTER_CROP }
    override fun onMeasure(w: Int, h: Int) = super.onMeasure(w, w)
}

/**
 * Menus opened while OK is still held down never get the focus on Android 9, so a long press only
 * remembers what to open, and the activity opens it when the key comes up.
 */
open class KeyActivity : androidx.activity.ComponentActivity() {
    private var onRelease: (() -> Unit)? = null
    fun whenKeyReleased(f: () -> Unit) { if (keyDown) onRelease = f else f() }
    private var keyDown = false

    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        if (e.keyCode == KeyEvent.KEYCODE_DPAD_CENTER || e.keyCode == KeyEvent.KEYCODE_ENTER) keyDown = e.action == KeyEvent.ACTION_DOWN
        val r = super.dispatchKeyEvent(e)
        if (e.action == KeyEvent.ACTION_UP) onRelease?.let { onRelease = null; it() }
        return r
    }
}

fun Activity.menu(title: String, items: List<Pair<String, () -> Any>>, message: String? = null) {
    var d: AlertDialog? = null
    val list = column(label(title, 18, Pal.CREAM, true, 2).apply { setPadding(dp(16), dp(6), dp(16), dp(14)) })
    if (message != null) list.addView(label(message, 14, Pal.DIM, lines = 14).apply { setLineSpacing(dp(4).toFloat(), 1f); setPadding(dp(16), 0, dp(16), dp(14)) })
    items.forEach { (s, f) -> list.addView(button(s) { d?.dismiss(); f() }.apply { gravity = Gravity.START; background = focusable() }, lp(MATCH, WRAP)) }
    list.setPadding(dp(14), dp(16), dp(14), dp(14))
    list.background = box(Pal.PANEL, dp(18), dp(1), Pal.LINE)
    d = AlertDialog.Builder(this).setView(android.widget.ScrollView(this).apply { addView(list) }).create()
    d.window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(0))
    d.show()
    d.window?.setLayout(dp(400), WRAP)
    (if (items.isNotEmpty()) list.getChildAt(if (message != null) 2 else 1) else null)?.requestFocus()
}

fun trackMenu(a: KeyActivity, t: Track, extra: List<Pair<String, () -> Any>> = emptyList()) = a.whenKeyReleased {
    val app = com.mina.sammymusic.App.instance
    a.menu(t.title, listOf(
        "下一首播放" to { app.playback.playNext(t); app.say("已排在下一首") },
        if (app.favorites.has(t.uri)) "從我的最愛移除" to { app.favorites.remove(t.uri); app.say("已移除") }
        else "加入我的最愛" to { app.favorites.push(t); app.say("已加入我的最愛") },
    ) + extra)
}
