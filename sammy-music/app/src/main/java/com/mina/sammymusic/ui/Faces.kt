package com.mina.sammymusic.ui

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import com.mina.sammymusic.data.LyricLine
import com.mina.sammymusic.data.Lyrics
import com.mina.sammymusic.play.Spectrum
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** Everything a player face needs to draw one frame. */
class Scene {
    var title = ""; var artist = ""; var album = ""
    var art: Bitmap = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
    var colors = CoverColors(Pal.SUN, Pal.INK)
    var pos = 0L; var dur = 0L; var playing = false; var live = false
    var lyrics: List<LyricLine> = emptyList()
    var spectrum: Spectrum? = null
    /** turns of the record or reels so far; stands still while paused */
    var spin = 0f
    val progress get() = if (dur > 0) (pos.toFloat() / dur).coerceIn(0f, 1f) else 0f
    val time get() = if (live) "直播中" else if (dur > 0) "${clock(pos)} / ${clock(dur)}" else clock(pos)
}

/** A look for the player. Faces draw on a 1920 x 1080 stage whatever the real screen is. */
abstract class Face(val name: String) {
    protected val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val tp = TextPaint(Paint.ANTI_ALIAS_FLAG)
    private val texts = HashMap<String, StaticLayout>()
    private var shader: BitmapShader? = null; private var shaderOf: Bitmap? = null; private val m = Matrix()

    abstract fun draw(c: Canvas, s: Scene)

    /** Draws wrapped text and returns its height. */
    protected fun text(c: Canvas, t: String, x: Float, y: Float, w: Int, size: Float, color: Int, bold: Boolean = false, lines: Int = 1, center: Boolean = false, face: Typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT): Int {
        if (t.isEmpty()) return 0
        val l = texts.getOrPut("$t|$size|$w|$color|$lines|$center|${face.hashCode()}") {
            if (texts.size > 120) texts.clear()
            val q = TextPaint(tp).apply { textSize = size; this.color = color; typeface = face }
            StaticLayout.Builder.obtain(t, 0, t.length, q, w).setMaxLines(lines).setEllipsize(TextUtils.TruncateAt.END)
                .setAlignment(if (center) Layout.Alignment.ALIGN_CENTER else Layout.Alignment.ALIGN_NORMAL).setIncludePad(false).build()
        }
        c.save(); c.translate(x, y); l.draw(c); c.restore()
        return l.height
    }

    protected fun fill(c: Int) = p.apply { shader = null; style = Paint.Style.FILL; color = c }
    protected fun line(c: Int, w: Float) = p.apply { shader = null; style = Paint.Style.STROKE; color = c; strokeWidth = w; strokeCap = Paint.Cap.ROUND }

    /** The cover cut to a circle and turned by [deg]. */
    protected fun disc(c: Canvas, art: Bitmap, x: Float, y: Float, r: Float, deg: Float = 0f) {
        if (shaderOf !== art) { shaderOf = art; shader = BitmapShader(art, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP) }
        val k = 2 * r / art.width
        m.setScale(k, k); m.postTranslate(x - r, y - r); m.postRotate(deg, x, y)
        shader!!.setLocalMatrix(m)
        fill(Color.WHITE); p.shader = shader
        c.drawCircle(x, y, r, p); p.shader = null
    }

    protected fun bar(c: Canvas, s: Scene, x: Float, y: Float, w: Float, back: Int, front: Int, h: Float = 8f) {
        if (s.dur <= 0) return
        fill(back); c.drawRoundRect(x, y, x + w, y + h, h / 2, h / 2, p)
        fill(front); c.drawRoundRect(x, y, x + maxOf(h, w * s.progress), y + h, h / 2, h / 2, p)
    }

    /** Song, singer and time in one block. */
    protected fun words(c: Canvas, s: Scene, x: Float, y: Float, w: Int, main: Int, soft: Int, size: Float = 76f) {
        var t = y
        t += text(c, s.title, x, t, w, size, main, true, 3) + 26
        t += text(c, s.artist, x, t, w, 42f, main, lines = 2) + 12
        t += text(c, s.album, x, t, w, 32f, soft, lines = 2) + 44
        bar(c, s, x, t, w * .86f, withAlpha(main, 60), s.colors.glow); if (s.dur > 0) t += 30
        text(c, s.time, x, t, w, 30f, soft)
    }

    companion object { fun all() = listOf(VinylFace(), CassetteFace(), HaloFace(), LyricsFace(), PixelFace(), PosterFace()) }
}

class VinylFace : Face("黑膠唱盤") {
    private val arm = Path()
    override fun draw(c: Canvas, s: Scene) {
        c.drawColor(s.colors.deep)
        fill(s.colors.glow); c.drawRoundRect(110f, 110f, 1090f, 970f, 56f, 56f, p)           // the turntable
        fill(mix(s.colors.glow, Pal.INK, .22f)); c.drawRoundRect(110f, 930f, 1090f, 970f, 40f, 40f, p)
        val x = 535f; val y = 530f; val r = 375f
        fill(Pal.INK); c.drawCircle(x, y, r + 22, p)
        fill(Color.rgb(20, 20, 22)); c.drawCircle(x, y, r, p)
        for (i in 0 until 17) { line(if (i % 5 == 4) Color.rgb(8, 8, 9) else Color.rgb(38, 38, 42), if (i % 5 == 4) 5f else 2f); c.drawCircle(x, y, 168f + i * 12.2f, p) }
        // light on the grooves does not turn with the record
        fill(Color.argb(26, 255, 255, 255))
        for (a in listOf(-62f, 118f)) c.drawArc(x - r, y - r, x + r, y + r, a, 24f, true, p)
        disc(c, s.art, x, y, 148f, s.spin * 360f)
        fill(Pal.CREAM); c.drawCircle(x, y, 12f, p)
        // the arm swings from the edge to the label while the song plays
        val a = if (!s.playing && s.pos == 0L) -4f else 15f + 21f * s.progress
        c.save(); c.translate(985f, 215f); c.rotate(a)
        fill(Pal.INK); c.drawCircle(0f, 0f, 50f, p); fill(Pal.CREAM); c.drawCircle(0f, 0f, 30f, p)
        arm.rewind(); arm.moveTo(0f, 0f); arm.lineTo(0f, 400f); arm.lineTo(-38f, 470f)
        line(Pal.CREAM, 16f); p.strokeJoin = Paint.Join.ROUND; c.drawPath(arm, p)
        c.save(); c.translate(-38f, 470f); c.rotate(28f); fill(Pal.INK); c.drawRoundRect(-20f, -12f, 20f, 62f, 8f, 8f, p); c.restore()
        c.restore()
        fill(Pal.INK); c.drawCircle(1000f, 885f, 24f, p); fill(if (s.playing) Color.WHITE else mix(s.colors.glow, Pal.INK, .5f)); c.drawCircle(1000f, 885f, 11f, p)
        words(c, s, 1190f, 300f, 640, Pal.CREAM, Pal.DIM)
    }
}

class CassetteFace : Face("復古卡帶") {
    override fun draw(c: Canvas, s: Scene) {
        c.drawColor(Pal.CREAM)
        // printed stripes behind the tape, moving with the bass
        val cols = intArrayOf(Pal.TOMATO, Pal.SUN, Pal.MINT, Pal.SKY)
        val beat = s.spectrum?.beat ?: 0f
        for (i in cols.indices) { fill(cols[i]); val h = 46f + beat * 26f; val y = 356f + i * 92f; c.drawRect(0f, y - h / 2 + 23, 1920f, y + h / 2 + 23, p) }
        val l = 410f; val t = 110f; val r = 1510f; val b = 820f
        fill(Pal.INK); c.drawRoundRect(l, t, r, b, 46f, 46f, p)
        fill(mix(Pal.INK, Color.WHITE, .12f)); c.drawRoundRect(l + 10, t + 10, r - 10, b - 10, 38f, 38f, p)
        fill(Color.WHITE); c.drawRoundRect(l + 60, t + 50, r - 60, b - 165, 24f, 24f, p)
        fill(s.colors.glow); c.drawRect(l + 60, t + 190, r - 60, b - 205, p)
        fill(mix(s.colors.glow, Pal.INK, .25f)); c.drawRect(l + 60, b - 205, r - 60, b - 190, p)
        text(c, s.title, l + 100, t + 72, 870, 52f, Pal.INK, true)
        line(Color.rgb(200, 205, 205), 3f); c.drawLine(l + 100, t + 136, r - 100, t + 136, p)
        text(c, listOf(s.artist, s.album).filter { it.isNotEmpty() }.joinToString("・"), l + 100, t + 146, 870, 32f, Color.rgb(90, 105, 110))
        // the window: tape moves from the left reel to the right one
        fill(Pal.INK); c.drawRoundRect(l + 210, t + 235, r - 210, t + 475, 120f, 120f, p)
        val lx = l + 340; val rx = r - 340; val y = t + 355
        val full = 150f; val core = 62f
        fun wound(f: Float) = sqrt(core * core + (full * full - core * core) * f)
        c.save(); c.clipPath(Path().apply { addRoundRect(l + 216, t + 241, r - 216, t + 469, 114f, 114f, Path.Direction.CW) })
        fill(Color.rgb(92, 58, 44)); c.drawCircle(lx, y, wound(1 - s.progress), p); c.drawCircle(rx, y, wound(s.progress), p); c.restore()
        reel(c, lx, y, s.spin * 300f); reel(c, rx, y, s.spin * 300f)
        // the trapezoid at the bottom and the screws
        val path = Path().apply { moveTo(l + 230, b); lineTo(l + 270, b - 110); lineTo(r - 270, b - 110); lineTo(r - 230, b); close() }
        fill(mix(Pal.INK, Color.WHITE, .22f)); c.drawPath(path, p)
        fill(Pal.INK); for (x in listOf(l + 360, r - 360)) c.drawCircle(x, b - 48, 20f, p); for (x in listOf(l + 490, r - 490)) c.drawRoundRect(x - 16, b - 66, x + 16, b - 34, 6f, 6f, p)
        fill(Color.rgb(150, 160, 162)); for (x in listOf(l + 34, r - 34)) for (v in listOf(t + 34, b - 34)) c.drawCircle(x, v, 11f, p)
        bar(c, s, 410f, 880f, 1100f, withAlpha(Pal.INK, 50), Pal.TOMATO, 12f)
        text(c, s.time, 410f, if (s.dur > 0) 912f else 880f, 1100, 34f, Pal.INK, true, center = true)
    }

    private fun reel(c: Canvas, x: Float, y: Float, deg: Float) {
        fill(Color.WHITE); c.drawCircle(x, y, 60f, p); fill(Pal.INK); c.drawCircle(x, y, 40f, p)
        c.save(); c.rotate(-deg, x, y); fill(Color.WHITE)
        for (i in 0 until 6) { c.drawRect(x - 7, y - 44, x + 7, y - 22, p); c.rotate(60f, x, y) }
        c.restore()
    }
}

class HaloFace : Face("頻譜光環") {
    override fun draw(c: Canvas, s: Scene) {
        c.drawColor(mix(s.colors.deep, Color.BLACK, .45f))
        val x = 960f; val y = 455f
        val beat = s.spectrum?.beat ?: 0f
        fill(Color.WHITE); p.shader = RadialGradient(x, y, 820f, withAlpha(s.colors.glow, (55 + beat * 90).toInt()), withAlpha(s.colors.glow, 0), Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, 1920f, 1080f, p); p.shader = null
        val r = 232f + beat * 16
        val bands = s.spectrum?.bands
        // the low notes start at the bottom and both halves mirror each other
        val n = Spectrum.BANDS
        for (side in intArrayOf(-1, 1)) for (i in 0 until n) {
            val v = bands?.get(i) ?: 0f
            val a = PI / 2 + side * (i + .5) / n * PI
            val ca = cos(a).toFloat(); val sa = sin(a).toFloat()
            line(mix(s.colors.glow, Color.WHITE, v * .7f), 11f)
            c.drawLine(x + ca * (r + 26), y + sa * (r + 26), x + ca * (r + 30 + v * 165), y + sa * (r + 30 + v * 165), p)
        }
        disc(c, s.art, x, y, r)
        if (s.dur > 0) { line(Color.WHITE, 7f); c.drawArc(x - r - 10, y - r - 10, x + r + 10, y + r + 10, -90f, 360 * s.progress, false, p) }
        text(c, s.title, 260f, 892f, 1400, 56f, Color.WHITE, true, center = true)
        text(c, listOf(s.artist, s.time).filter { it.isNotEmpty() }.joinToString("　"), 260f, 972f, 1400, 32f, mix(s.colors.glow, Color.WHITE, .5f), center = true)
    }
}

class LyricsFace : Face("動態歌詞") {
    private var at = 0f; private var of: List<LyricLine>? = null
    override fun draw(c: Canvas, s: Scene) {
        fill(Color.WHITE); p.shader = LinearGradient(0f, 0f, 1920f, 1080f, mix(s.colors.deep, s.colors.glow, .22f), mix(s.colors.deep, Color.BLACK, .4f), Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, 1920f, 1080f, p); p.shader = null
        fill(Color.WHITE); c.drawBitmap(s.art, null, RectF(110f, 190f, 610f, 690f), p)
        val h = text(c, s.title, 110f, 725f, 500, 44f, Color.WHITE, true, 2)
        text(c, s.artist, 110f, 741f + h, 500, 32f, mix(s.colors.glow, Color.WHITE, .45f))
        bar(c, s, 110f, 905f, 500f, withAlpha(Color.WHITE, 60), s.colors.glow); text(c, s.time, 110f, 930f, 500, 26f, withAlpha(Color.WHITE, 170))
        val l = s.lyrics
        if (l.isEmpty()) {
            text(c, if (s.live) "電台沒有歌詞" else "這首歌沒有歌詞", 740f, 440f, 1070, 52f, withAlpha(Color.WHITE, 210), true)
            text(c, if (s.live) "按上或下可以換成別的播放介面。" else "把同名的 .lrc 檔放在歌曲旁邊，這裡就會跟著播放捲動。\n例如：晴天.flac 和 晴天.lrc", 740f, 530f, 1070, 32f, withAlpha(Color.WHITE, 150), lines = 4)
            return
        }
        if (of !== l) { of = l; at = 0f }
        val timed = l[0].ms >= 0
        // lyrics without times move along with the song as a whole
        val want = if (timed) Lyrics.at(l, s.pos + 150).coerceAtLeast(0).toFloat() else s.progress * (l.size - 1)
        at += (want - at) * .16f
        val cur = if (timed) Lyrics.at(l, s.pos + 150) else -1
        c.save(); c.clipRect(700f, 60f, 1900f, 1020f)
        for (i in l.indices) {
            val d = i - at
            if (d < -4.5f || d > 4.5f) continue
            val a = (255 * (1 - Math.abs(d) / 4.6f)).toInt().coerceIn(0, 255)
            val big = i == cur
            // whole steps of alpha keep the text cache small
            text(c, l[i].text, 740f, 490f + d * 118f, 1120, if (big) 64f else 46f, if (big) s.colors.bright else withAlpha(Color.WHITE, (if (timed) a * 6 / 10 else a) / 16 * 16), big)
        }
        c.restore()
    }
}

class PixelFace : Face("像素街機") {
    private var small: Bitmap? = null; private var of: Bitmap? = null
    private val crisp = Paint()
    private val peak = FloatArray(24)
    override fun draw(c: Canvas, s: Scene) {
        c.drawColor(Color.rgb(13, 13, 26))
        if (of !== s.art) { of = s.art; small = Bitmap.createScaledBitmap(Bitmap.createScaledBitmap(s.art, 96, 96, true), 24, 24, true) }
        val beat = s.spectrum?.beat ?: 0f
        fill(Pal.PINK); stairs(c, 120f, 110f, 540f, 540f)
        val hop = (beat * 3).toInt() * 6f
        c.drawBitmap(small!!, null, RectF(150f, 140f - hop, 630f, 620f - hop), crisp)
        val mono = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        text(c, if (s.live) "ON AIR" else if (s.playing) "1P  PLAY" else "1P  PAUSE", 740f, 120f, 1060, 36f, Pal.SUN, face = mono)
        val h = text(c, s.title, 740f, 190f, 1060, 76f, Color.WHITE, true, 3, face = mono)
        text(c, s.artist, 740f, 214f + h, 1060, 40f, Pal.MINT, lines = 1, face = mono)
        // the progress is a row of hearts' worth of blocks
        if (s.dur > 0) { val n = 30; for (i in 0 until n) { fill(if (i < s.progress * n) Pal.TOMATO else Color.rgb(44, 44, 72)); c.drawRect(740f + i * 35, 560f, 740f + i * 35 + 29, 589f, p) } }
        text(c, s.time, 740f, 608f, 1060, 32f, Color.rgb(150, 150, 190), face = mono)
        val b = s.spectrum?.bands ?: return
        for (i in 0 until 24) {
            val v = maxOf(b[i * 2], b[i * 2 + 1]); peak[i] = maxOf(v, peak[i] - .012f)
            val lit = (v * 12 + .5f).toInt(); val top = (peak[i] * 12 + .5f).toInt()
            for (k in 0 until 12) {
                fill(when { k >= lit -> Color.rgb(24, 24, 44); k > 9 -> Pal.TOMATO; k > 6 -> Pal.SUN; else -> Pal.MINT })
                if (k == top && top > 0) p.color = Color.WHITE
                val x = 120f + i * 70; val y = 1010f - k * 26
                c.drawRect(x, y, x + 62, y + 20, p)
            }
        }
    }
    /** A box with stepped corners. */
    private fun stairs(c: Canvas, x: Float, y: Float, w: Float, h: Float) { val q = 15f; c.drawRect(x + q, y, x + w - q, y + h, p); c.drawRect(x, y + q, x + w, y + h - q, p) }
}

class PosterFace : Face("大封面") {
    override fun draw(c: Canvas, s: Scene) {
        val ink = s.colors.ink
        c.drawColor(s.colors.glow)
        fill(Color.WHITE); c.drawBitmap(s.art, null, Rect(0, 0, 1080, 1080), p)
        val h = text(c, s.title, 1160f, 130f, 680, 104f, ink, true, 4)
        fill(ink); c.drawRect(1160f, 166f + h, 1250f, 178f + h, p)
        val a = text(c, s.artist, 1160f, 212f + h, 680, 46f, ink, true, 2)
        text(c, s.album, 1160f, 226f + h + a, 680, 34f, mix(ink, s.colors.glow, .25f), lines = 2)
        bar(c, s, 1160f, 930f, 680f, withAlpha(ink, 50), ink, 10f)
        text(c, s.time, 1160f, 960f, 680, 30f, ink, true)
    }
}
