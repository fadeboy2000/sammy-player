package com.mina.sammyplayer.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import android.view.View
import android.widget.ImageView
import com.mina.sammyplayer.data.Programme
import com.mina.sammyplayer.data.TvChannel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Collections
import java.util.Date
import java.util.Locale

/** Channel logos (tvg-logo), small and kept in memory; a logo that fails is not asked for again. */
object Logos {
    private val cache = object : LruCache<String, Bitmap>(12 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }
    private val failed = Collections.synchronizedSet(HashSet<String>())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    /** Shows the logo in [iv]; [fallback] (the channel icon) stays visible when there is none. */
    fun show(iv: ImageView, url: String, fallback: View?) {
        iv.tag = url
        val hit = if (url.isBlank()) null else cache.get(url)
        iv.setImageBitmap(hit)
        fallback?.visibility = if (hit != null) View.GONE else View.VISIBLE
        if (hit != null || url.isBlank() || url in failed) return
        scope.launch {
            val bmp = withContext(Dispatchers.IO) { runCatching { fetch(url) }.getOrNull() }
            if (bmp == null) { failed += url; return@launch }
            cache.put(url, bmp)
            if (iv.tag == url) { iv.setImageBitmap(bmp); fallback?.visibility = View.GONE }
        }
    }

    private fun fetch(url: String): Bitmap? {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 8000; c.readTimeout = 10000
        c.setRequestProperty("User-Agent", "SammyPlayer")
        return try {
            if (c.responseCode !in 200..299) return null
            val bytes = c.inputStream.use { it.readBytes() }
            val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o)
            var s = 1
            while (o.outWidth / (s * 2) >= 160 && o.outHeight / (s * 2) >= 100) s *= 2
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = s })
        } finally { c.disconnect() }
    }
}

private val hm = SimpleDateFormat("HH:mm", Locale.US)
fun fmtClock(t: Long): String = hm.format(Date(t))
fun fmtSpan(p: Programme) = fmtClock(p.start) + "–" + fmtClock(p.stop)
fun progressOf(p: Programme?, now: Long = System.currentTimeMillis()) =
    if (p == null || p.stop <= p.start) 0 else (((now - p.start) * 1000) / (p.stop - p.start)).toInt().coerceIn(0, 1000)

/** "CH 3", "No.03" … the channel number the way the style writes numbers. */
fun chLabel(style: Themes.Style, c: TvChannel) = when (style.key) {
    "pixel" -> "CH" + "%02d".format(c.number)
    "blueprint" -> "%03d".format(c.number)
    else -> c.number.toString()
}

const val TV_ALL = "\u0000all"
const val TV_FAV = "\u0000fav"

/** Mirakurun names its groups by broadcast type. */
fun groupLabel(g: String) = when (g) {
    TV_ALL -> "全部頻道"
    TV_FAV -> "★ 最愛"
    "GR" -> "地上波"
    "BS" -> "BS"
    "CS" -> "CS"
    "SKY" -> "スカパー"
    "" -> "未分類"
    else -> g
}

fun channelsIn(group: String, all: List<TvChannel>, favs: Set<String>): List<TvChannel> = when (group) {
    TV_ALL -> all
    TV_FAV -> all.filter { it.key in favs }
    else -> all.filter { it.group == group }
}
