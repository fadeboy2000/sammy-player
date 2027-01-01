package com.mina.sammymusic.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.util.LruCache
import android.widget.ImageView
import com.mina.sammymusic.App
import com.mina.sammymusic.data.SmbEntry
import com.mina.sammymusic.data.TagReader
import com.mina.sammymusic.data.Track
import com.mina.sammymusic.data.SmbBytes
import com.mina.sammymusic.net.Http
import com.mina.sammymusic.smb.Media
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest
import kotlin.random.Random

/** Draws a record sleeve of plain shapes for anything without a picture; the same name always gets the same sleeve. */
object Sleeve {
    fun draw(seed: String, size: Int = 360): Bitmap {
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp); val p = Paint(Paint.ANTI_ALIAS_FLAG)
        val r = Random(seed.hashCode())
        val cols = Pal.SLEEVES.toMutableList().apply { shuffle(r) }
        val s = size.toFloat()
        c.drawColor(cols[0])
        when (r.nextInt(6)) {
            0 -> for (i in 5 downTo 1) { p.color = cols[if (i % 2 == 0) 0 else 1 + i / 2 % 2]; c.drawCircle(s, s, s * i * 0.19f, p) }   // sound waves from a corner
            1 -> { val n = 4; val q = s / n
                for (y in 0 until n) for (x in 0 until n) { p.color = cols[1 + r.nextInt(3)]
                    when (r.nextInt(4)) { 0 -> c.drawCircle((x + .5f) * q, (y + .5f) * q, q * .38f, p)
                        1 -> c.drawArc(RectF(x * q, y * q, (x + 2) * q, (y + 2) * q), 180f, 90f, true, p)
                        2 -> c.drawRect(x * q, y * q, (x + .5f) * q, (y + 1) * q, p) } } }
            2 -> { p.color = cols[1]; c.drawCircle(s * .5f, s * .42f, s * .27f, p); p.color = Pal.INK
                for (i in 0..5) c.drawRect(0f, s * (.45f + i * .09f), s, s * (.45f + i * .09f) + s * (.02f + i * .01f), p) }   // sunset
            3 -> { val n = 7; for (i in 0 until n) { p.color = cols[1 + i % 3]; val h = s * (.2f + r.nextFloat() * .65f); c.drawRoundRect(RectF(s * (i + .15f) / n, s - h, s * (i + .85f) / n, s * 1.1f), s * .05f, s * .05f, p) } }   // equaliser
            4 -> { p.style = Paint.Style.STROKE; p.strokeWidth = s * .075f
                for (i in 0..4) { p.color = cols[1 + i % 3]; val w = Path(); w.moveTo(-s * .1f, s * (.15f + i * .18f)); var x = -s * .1f
                    while (x < s * 1.1f) { w.rQuadTo(s * .125f, -s * .17f, s * .25f, 0f); w.rQuadTo(s * .125f, s * .17f, s * .25f, 0f); x += s * .5f }; c.drawPath(w, p) } }   // waves
            else -> { p.color = Pal.INK; c.drawCircle(s * .5f, s * .5f, s * .4f, p); p.style = Paint.Style.STROKE; p.strokeWidth = s * .006f; p.color = Pal.LINE
                for (i in 0..5) c.drawCircle(s * .5f, s * .5f, s * (.2f + i * .032f), p); p.style = Paint.Style.FILL
                p.color = cols[1]; c.drawCircle(s * .5f, s * .5f, s * .15f, p); p.color = cols[0]; c.drawCircle(s * .5f, s * .5f, s * .025f, p) }   // a record
        }
        return bmp
    }
}

/** Loads covers from the web, from songs on the NAS and from cover files next to them; keeps small copies on disk. */
class ArtLoader(ctx: Context) {
    private val dir = File(ctx.cacheDir, "art").apply { mkdirs() }
    private val mem = object : LruCache<String, Bitmap>(40_000) { override fun sizeOf(k: String, v: Bitmap) = v.byteCount / 1024 }
    private val missing = HashSet<String>()
    private val gate = Semaphore(3)

    fun seed(t: Track) = if (t.live) t.title else t.album.ifBlank { t.artist.ifBlank { t.title } }

    private fun sleeve(seed: String): Bitmap = mem.get("*$seed") ?: Sleeve.draw(seed).also { mem.put("*$seed", it) }

    fun into(v: ImageView, art: String, seed: String) {
        (v.tag as? Job)?.cancel(); v.tag = null
        mem.get(art)?.let { v.setImageBitmap(it); return }
        v.setImageBitmap(sleeve(seed))
        if (art.isEmpty() || synchronized(missing) { art in missing }) return
        v.tag = App.instance.scope.launch { fetch(art)?.let { v.setImageBitmap(it) } }
    }

    /** The cover, or a drawn sleeve when there is none. */
    suspend fun get(t: Track): Bitmap = (if (t.art.isEmpty()) null else mem.get(t.art) ?: fetch(t.art)) ?: sleeve(seed(t))

    private suspend fun fetch(art: String): Bitmap? = withContext(Dispatchers.IO) { gate.withPermit {
        mem.get(art)?.let { return@withPermit it }
        val f = File(dir, MessageDigest.getInstance("MD5").digest(art.toByteArray()).joinToString("") { "%02x".format(it) })
        val b = try {
            if (f.exists()) BitmapFactory.decodeFile(f.path) else shrink(load(art))?.also { b -> f.outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 88, it) }; trim() }
        } catch (e: CancellationException) { throw e } catch (e: Exception) { null }
        if (b != null) mem.put(art, b) else synchronized(missing) { missing += art }
        b
    } }

    private fun load(art: String): ByteArray? {
        val (sid, path) = Track.parseSmb(art) ?: return Http.bytes(art)
        val smb = App.instance.smb
        return smb.openFile(smb.server(sid), path).use { f ->
            val src = SmbBytes(f, f.fileInformation.standardInformation.endOfFile)
            if (Media.isAudio(path)) TagReader(src, full = true).read().picture else if (src.size < 12_000_000) src.read(0, src.size.toInt()) else null
        }
    }

    private fun shrink(b: ByteArray?): Bitmap? {
        if (b == null) return null
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(b, 0, b.size, o)
        if (o.outWidth <= 0) return null
        o.inSampleSize = 1; while (minOf(o.outWidth, o.outHeight) / (o.inSampleSize * 2) >= SIDE) o.inSampleSize *= 2
        o.inJustDecodeBounds = false
        val raw = BitmapFactory.decodeByteArray(b, 0, b.size, o) ?: return null
        // covers are square: cut the middle, on cream because station logos are often transparent
        val side = minOf(raw.width, raw.height); val out = minOf(side, SIDE)
        val sq = Bitmap.createBitmap(out, out, Bitmap.Config.ARGB_8888); val c = Canvas(sq)
        c.drawColor(Color.WHITE)
        c.scale(out / side.toFloat(), out / side.toFloat())
        c.drawBitmap(raw, -(raw.width - side) / 2f, -(raw.height - side) / 2f, Paint(Paint.FILTER_BITMAP_FLAG))
        return sq
    }

    private fun trim() {
        val l = dir.listFiles() ?: return
        if (l.size > 1500) l.sortedBy { it.lastModified() }.take(300).forEach { it.delete() }
    }

    private companion object { const val SIDE = 480 }
}

/** Two colours taken from a cover: a strong one to shine, and a dark one to stand on. */
class CoverColors(val glow: Int, val deep: Int) {
    private val light = (Color.red(glow) * 299 + Color.green(glow) * 587 + Color.blue(glow) * 114) / 255_000f
    /** text on [glow] */
    val ink = if (light > .45f) Pal.INK else Color.WHITE
    /** [glow] made light enough to read as text on [deep] */
    val bright = if (light > .6f) glow else mix(glow, Color.WHITE, (.68f - light) / (1 - light))

    companion object {
        fun of(b: Bitmap): CoverColors {
            val s = Bitmap.createScaledBitmap(b, 20, 20, true)
            val hsv = FloatArray(3); val weight = FloatArray(12); val sum = Array(12) { FloatArray(3) }
            for (y in 0 until 20) for (x in 0 until 20) {
                val c = s.getPixel(x, y); Color.colorToHSV(c, hsv)
                val w = hsv[1] * hsv[2]; val k = (hsv[0] / 30).toInt().coerceIn(0, 11)
                weight[k] += w; sum[k][0] += Color.red(c) * w; sum[k][1] += Color.green(c) * w; sum[k][2] += Color.blue(c) * w
            }
            val k = weight.indices.maxByOrNull { weight[it] }!!
            if (weight[k] < 6f) return CoverColors(Pal.SUN, Pal.INK)   // a grey cover
            Color.colorToHSV(Color.rgb((sum[k][0] / weight[k]).toInt(), (sum[k][1] / weight[k]).toInt(), (sum[k][2] / weight[k]).toInt()), hsv)
            return CoverColors(
                Color.HSVToColor(floatArrayOf(hsv[0], hsv[1].coerceIn(.45f, .9f), 1f)),
                Color.HSVToColor(floatArrayOf(hsv[0], (hsv[1] * .9f).coerceAtMost(.75f), .2f)),
            )
        }
    }
}
