package com.mina.sammymusic.ui

import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.SystemClock
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.Player
import com.mina.sammymusic.App
import com.mina.sammymusic.data.Charsets2
import com.mina.sammymusic.data.LyricLine
import com.mina.sammymusic.data.Lyrics
import com.mina.sammymusic.data.SmbBytes
import com.mina.sammymusic.data.Source
import com.mina.sammymusic.data.TagReader
import com.mina.sammymusic.data.Track
import com.mina.sammymusic.smb.Media
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Draws the chosen [Face] about 30 times a second, and hardly at all while paused. */
class FaceView(ctx: Context) : View(ctx) {
    val scene = Scene()
    lateinit var face: Face
    private var last = 0L
    private val pb = App.instance.playback
    /** see SettingsStore.lightDraw: the processor draws a half-size picture, the graphics chip only shows it */
    private val light = App.instance.settings.lightDraw
    private var small: android.graphics.Bitmap? = null
    private val smooth = Paint(Paint.FILTER_BITMAP_FLAG)

    override fun onDraw(c: Canvas) {
        val now = SystemClock.uptimeMillis()
        val dt = if (last == 0L) 0f else (now - last).coerceAtMost(200) / 1000f
        last = now
        val s = scene; val pl = pb.player
        s.playing = pl.isPlaying
        s.pos = pl.currentPosition; s.dur = if (s.live) 0 else pl.duration.let { if (it > 0) it else pb.current?.durationMs ?: 0 }
        if (s.playing) s.spin = (s.spin + dt * .55f) % 1000f
        pb.spectrum.update(s.playing); s.spectrum = pb.spectrum
        if (light) {
            val b = small ?: android.graphics.Bitmap.createBitmap(960, 540, android.graphics.Bitmap.Config.ARGB_8888).also { small = it }
            val k = Canvas(b); k.scale(.5f, .5f); face.draw(k, s)
            c.drawBitmap(b, null, android.graphics.Rect(0, 0, width, height), smooth)
        } else { c.save(); c.scale(width / 1920f, height / 1080f); face.draw(c, s); c.restore() }
        if (isShown) postInvalidateDelayed(if (s.playing || pb.spectrum.bands.any { it > 0 }) (if (light) maxOf(60, 2 * (SystemClock.uptimeMillis() - now)) else 28L) else 250L)   // slow drawing must leave time for the remote
    }
}

/** The thin line above the buttons; left and right move through the song while it has the focus. */
class SeekLine(ctx: Context) : View(ctx) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val pl = App.instance.playback.player
    private var target = -1L
    private val apply = Runnable { if (target >= 0) pl.seekTo(target); target = -1 }
    init { isFocusable = true }
    override fun onDraw(c: Canvas) {
        val d = pl.duration.coerceAtLeast(0); val x = if (d > 0) (if (target >= 0) target else pl.currentPosition).toFloat() / d * width else 0f
        val h = dp(if (isFocused) 6 else 3).toFloat(); val y = height / 2f
        p.color = Color.argb(80, 255, 255, 255); c.drawRoundRect(0f, y - h / 2, width.toFloat(), y + h / 2, h, h, p)
        p.color = if (isFocused) Pal.SUN else Color.WHITE; c.drawRoundRect(0f, y - h / 2, x, y + h / 2, h, h, p)
        if (isFocused) c.drawCircle(x.coerceIn(dp(8).toFloat(), width - dp(8).toFloat()), y, dp(8).toFloat(), p)
        if (isShown) postInvalidateDelayed(300)
    }
    override fun onKeyDown(k: Int, e: KeyEvent): Boolean {
        val dir = when (k) { KeyEvent.KEYCODE_DPAD_LEFT -> -1; KeyEvent.KEYCODE_DPAD_RIGHT -> 1; else -> return super.onKeyDown(k, e) }
        if (!pl.isCurrentMediaItemSeekable || pl.duration <= 0) return true
        target = ((if (target >= 0) target else pl.currentPosition) + dir * (if (e.repeatCount > 8) 20_000L else 10_000L)).coerceIn(0, pl.duration - 1000)
        removeCallbacks(apply); postDelayed(apply, 350); invalidate()
        return true
    }
}

class PlayerActivity : KeyActivity() {
    private val app get() = App.instance
    private val pb get() = app.playback
    private val faces = Face.all()
    private lateinit var view: FaceView
    private lateinit var bar: LinearLayout; private lateinit var seek: SeekLine
    private lateinit var play: ImageView; private lateinit var shuffle: ImageView; private lateinit var repeat: ImageView; private lateinit var heart: ImageView
    private lateinit var tip: android.widget.TextView
    private var shown: Track? = null
    private var loading: Job? = null
    private val hide = Runnable { showBar(false) }
    private val hideTip = Runnable { tip.animate().alpha(0f).setDuration(300).start() }
    private val refresh: () -> Unit = { update() }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        view = FaceView(this).apply { face = faces[app.settings.face.coerceIn(faces.indices)] }
        play = icon(Icons.PAUSE) { pb.toggle() }; shuffle = icon(Icons.SHUFFLE) { pb.setShuffle(!pb.player.shuffleModeEnabled); note(if (pb.player.shuffleModeEnabled) "隨機播放：開" else "隨機播放：關") }
        repeat = icon(Icons.REPEAT) { pb.cycleRepeat(); note(when (pb.player.repeatMode) { Player.REPEAT_MODE_ALL -> "重複播放整個清單"; Player.REPEAT_MODE_ONE -> "重複播放這一首"; else -> "播完就停" }) }
        heart = icon(Icons.HEART_LINE) { pb.current?.let { t -> if (app.favorites.has(t.uri)) app.favorites.remove(t.uri) else app.favorites.push(t); update(); note(if (app.favorites.has(t.uri)) "已加入我的最愛" else "已從我的最愛移除") } }
        seek = SeekLine(this)
        val buttons = row(shuffle, icon(Icons.PREV) { pb.previous() }, play, icon(Icons.NEXT) { pb.next() }, repeat, heart, icon(Icons.LIST) { queueMenu() }, icon(Icons.FACES) { faceMenu() })
        bar = column().apply {
            gravity = Gravity.CENTER_HORIZONTAL
            addView(seek, lp(dp(430), dp(20))); addView(buttons, lp(WRAP, WRAP, t = dp(2)))
            setPadding(dp(14), dp(6), dp(14), dp(8)); background = box(Color.argb(222, 10, 16, 20), dp(22)); visibility = View.GONE
        }
        tip = label("", 16, Pal.INK, true, 2).apply { setPadding(dp(18), dp(10), dp(18), dp(10)); background = box(Pal.SUN, dp(20)); alpha = 0f; gravity = Gravity.CENTER }
        setContentView(FrameLayout(this).apply {
            addView(view); addView(bar, FrameLayout.LayoutParams(WRAP, WRAP, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = dp(18) })
            addView(tip, FrameLayout.LayoutParams(WRAP, WRAP, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply { topMargin = dp(20) })
        })
        onBackPressedDispatcher.addCallback(this, object : androidx.activity.OnBackPressedCallback(true) {
            override fun handleOnBackPressed() { if (bar.visibility == View.VISIBLE) showBar(false) else finish() }
        })
        if (!app.settings.playerHintShown) { app.settings.playerHintShown = true; note("上／下換播放介面　左／右換歌　OK 叫出控制列", 7000) }
    }

    private fun icon(path: String, f: () -> Unit) = ImageView(this).apply {
        setPadding(dp(8), dp(8), dp(8), dp(8)); layoutParams = lp(dp(38), dp(38), l = dp(4), r = dp(4))
        isFocusable = true; isClickable = true; background = focusable(radius = dp(19))
        setImageDrawable(IconDrawable(path, dp(22), Color.WHITE)); tag = path
        setOnFocusChangeListener { _, _ -> tint(this) }
        setOnClickListener { f() }
    }

    private var on = HashSet<View>()
    private fun tint(v: ImageView) { (v.drawable as IconDrawable).color = if (v.isFocused) Pal.INK else if (v in on) Pal.SUN else Color.WHITE; v.invalidate() }
    private fun set(v: ImageView, path: String, lit: Boolean) {
        if (v.tag != path) { v.tag = path; v.setImageDrawable(IconDrawable(path, dp(22), Color.WHITE)) }
        if (lit) on.add(v) else on.remove(v); tint(v)
    }

    override fun onStart() { super.onStart(); com.mina.sammymusic.report.Reporter.step("player, ${view.face.javaClass.simpleName}"); pb.watch(refresh); update(); view.invalidate() }
    override fun onStop() { pb.unwatch(refresh); pb.savePosition(); super.onStop() }

    private fun update() {
        val t = pb.current ?: run { finish(); return }
        val pl = pb.player
        val going = pl.playWhenReady && pl.playbackState != Player.STATE_ENDED && pl.playbackState != Player.STATE_IDLE
        // The pictures move, so the screen saver would only interrupt them; paused, it may come.
        if (going) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        set(play, if (going) Icons.PAUSE else Icons.PLAY, false); set(shuffle, Icons.SHUFFLE, pl.shuffleModeEnabled)
        set(repeat, if (pl.repeatMode == Player.REPEAT_MODE_ONE) Icons.REPEAT_ONE else Icons.REPEAT, pl.repeatMode != Player.REPEAT_MODE_OFF)
        app.favorites.has(t.uri).let { set(heart, if (it) Icons.HEART else Icons.HEART_LINE, it) }
        seek.visibility = if (t.live) View.GONE else View.VISIBLE
        val s = view.scene
        s.live = t.live; s.album = if (t.live) t.artist else t.album; s.artist = if (t.live) pb.liveTitle.ifEmpty { t.genre } else t.artist; s.title = t.title
        if (shown?.uri != t.uri) {
            shown = t; s.lyrics = emptyList()
            loading?.cancel()
            loading = lifecycleScope.launch {
                val quick = Sleeve.draw(app.art.seed(t)); s.art = quick; s.colors = CoverColors.of(quick)
                val b = app.art.get(t); s.art = b; s.colors = withContext(Dispatchers.Default) { CoverColors.of(b) }; view.invalidate()
                s.lyrics = withContext(Dispatchers.IO) { lyrics(t) }; view.invalidate()
            }
        }
        view.invalidate()
    }

    /** "<song>.lrc" next to the song, else the lyrics inside the file. */
    private fun lyrics(t: Track): List<LyricLine> {
        val (sid, path) = Track.parseSmb(t.uri) ?: return emptyList()
        return try {
            val server = app.smb.server(sid)
            fun read(p: String) = app.smb.openFile(server, p).use { f -> SmbBytes(f, f.fileInformation.standardInformation.endOfFile).let { it.read(0, it.size.coerceAtMost(500_000).toInt()) } }
            val side = runCatching { Charsets2.decode(read(Media.baseName(path) + ".lrc")) }.getOrNull()
            Lyrics.parse(side ?: app.smb.openFile(server, path).use { f -> TagReader(SmbBytes(f, f.fileInformation.standardInformation.endOfFile), full = true).read().lyrics })
        } catch (e: Exception) { emptyList() }
    }

    private fun note(s: String, ms: Long = 2200) { tip.text = s; tip.animate().cancel(); tip.alpha = 1f; tip.removeCallbacks(hideTip); tip.postDelayed(hideTip, ms) }

    private fun showBar(v: Boolean) {
        bar.removeCallbacks(hide)
        if (v) { if (bar.visibility != View.VISIBLE) { bar.visibility = View.VISIBLE; play.requestFocus() }; bar.postDelayed(hide, 5000) } else bar.visibility = View.GONE
    }

    private fun face(i: Int) { val k = Math.floorMod(i, faces.size); app.settings.face = k; view.face = faces[k]; view.invalidate(); note("${faces[k].name}　${k + 1}/${faces.size}") }

    private fun faceMenu() = menu("播放介面", faces.mapIndexed { i, f -> (if (f === view.face) "● ${f.name}" else "　 ${f.name}") to { face(i) } })

    private fun queueMenu() {
        var d: android.app.AlertDialog? = null
        val (rv, ad) = grid(1)
        val q = pb.queue; val cur = pb.player.currentMediaItemIndex
        ad.set(q.mapIndexed { i, t -> Item.Row(t, i + 1, null) { d?.dismiss(); pb.jump(i) } })
        val col = column(label("播放清單（${q.size}）", 18, Pal.CREAM, true).apply { setPadding(dp(10), dp(4), 0, dp(8)) }).apply { addView(rv, lp(MATCH, dp(400))); setPadding(dp(14), dp(16), dp(4), 0); background = box(Pal.PANEL, dp(18), dp(1), Pal.LINE) }
        d = android.app.AlertDialog.Builder(this).setView(col).create()
        d.window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(0)); d.show(); d.window?.setLayout(dp(520), WRAP)
        rv.scrollToPosition(cur); rv.post { rv.findViewHolderForAdapterPosition(cur)?.itemView?.requestFocus() }
    }

    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        val open = bar.visibility == View.VISIBLE
        if (e.action == KeyEvent.ACTION_DOWN) {
            when (e.keyCode) {
                KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> { pb.toggle(); return true }
                KeyEvent.KEYCODE_MEDIA_PLAY -> { pb.go(); return true }
                KeyEvent.KEYCODE_MEDIA_PAUSE, KeyEvent.KEYCODE_MEDIA_STOP -> { pb.player.pause(); return true }
                KeyEvent.KEYCODE_MEDIA_NEXT -> { pb.next(); return true }
                KeyEvent.KEYCODE_MEDIA_PREVIOUS -> { pb.previous(); return true }
                KeyEvent.KEYCODE_MENU -> { showBar(true); return true }
            }
            if (open) { if (e.keyCode != KeyEvent.KEYCODE_BACK) showBar(true) }
            else if (e.repeatCount == 0) when (e.keyCode) {
                KeyEvent.KEYCODE_DPAD_UP -> { face(app.settings.face - 1); return true }
                KeyEvent.KEYCODE_DPAD_DOWN -> { face(app.settings.face + 1); return true }
                KeyEvent.KEYCODE_DPAD_LEFT -> { pb.previous(); return true }
                KeyEvent.KEYCODE_DPAD_RIGHT -> { pb.next(); return true }
                // opened on the way up, so that the same press does not also push the pause button
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> { whenUp = true; return true }
            } else return e.keyCode != KeyEvent.KEYCODE_BACK || super.dispatchKeyEvent(e)
        } else if (whenUp && e.action == KeyEvent.ACTION_UP && (e.keyCode == KeyEvent.KEYCODE_DPAD_CENTER || e.keyCode == KeyEvent.KEYCODE_ENTER)) { whenUp = false; showBar(true); return true }
        return super.dispatchKeyEvent(e)
    }
    private var whenUp = false

    companion object { fun open(c: Context) = c.startActivity(Intent(c, PlayerActivity::class.java)) }
}
