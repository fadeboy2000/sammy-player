package com.mina.sammyplayer.subs

import java.nio.ByteBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction

/** One subtitle: when it shows (ms) and what it says, with the few tags SubRip files use still in [raw]. */
data class Cue(val start: Long, val end: Long, val raw: String)

/** Subtitles in order of time. They may still be arriving while the video plays (see MkvSubs). */
class CueList(initial: List<Cue> = emptyList()) {
    private val cues = ArrayList(initial.sortedBy { it.start })
    val size get() = synchronized(cues) { cues.size }

    /** Index of the first cue that starts after [t]. */
    private fun after(t: Long): Int {
        var lo = 0; var hi = cues.size
        while (lo < hi) { val m = (lo + hi) ushr 1; if (cues[m].start <= t) lo = m + 1 else hi = m }
        return lo
    }

    fun add(c: Cue) = synchronized(cues) {
        val i = after(c.start)
        var j = i - 1
        while (j >= 0 && cues[j].start == c.start) { if (cues[j].raw == c.raw) return; j-- }   // the same part of the file again
        cues.add(i, c)
    }

    /** What is on screen at [t], the earliest first. */
    fun at(t: Long): List<Cue> = synchronized(cues) {
        val n = after(t)
        (maxOf(0, n - 16) until n).map { cues[it] }.filter { c ->
            if (c.end != NO_END) c.end > t else t < c.start + 8000 && cues[n - 1].start == c.start
        }
    }

    companion object { const val NO_END = Long.MAX_VALUE }
}

/** Reads SubRip (.srt) and WebVTT (.vtt) files. */
object CueParser {
    private val TIMES = Regex("""(?:(\d+):)?(\d{1,2}):(\d{1,2})[,.](\d{1,3})\s*-->\s*(?:(\d+):)?(\d{1,2}):(\d{1,2})[,.](\d{1,3})""")

    fun canRead(name: String) = name.substringAfterLast('.', "").lowercase() in setOf("srt", "vtt")

    fun parse(text: String): List<Cue> {
        val lines = text.removePrefix("\uFEFF").replace("\r\n", "\n").replace('\r', '\n').split('\n')
        val out = ArrayList<Cue>()
        var i = 0
        while (i < lines.size) {
            val m = TIMES.find(lines[i++]) ?: continue
            val g = m.groupValues
            fun ms(k: Int) = ((g[k].ifEmpty { "0" }.toLong() * 60 + g[k + 1].toLong()) * 60 + g[k + 2].toLong()) * 1000 + g[k + 3].padEnd(3, '0').toLong()
            val body = ArrayList<String>()
            // a blank line ends it, except one inside the text: then no new cue follows it
            while (i < lines.size && TIMES.find(lines[i]) == null) body += lines[i++]
            if (i < lines.size) {   // the last line before the next cue's time is its number
                while (body.isNotEmpty() && body.last().isBlank()) body.removeAt(body.size - 1)
                if (body.size > 0 && body.last().trim().all { it.isDigit() } && (body.size == 1 || body[body.size - 2].isBlank())) body.removeAt(body.size - 1)
            }
            val end = if (text.startsWith("WEBVTT") || text.startsWith("\uFEFFWEBVTT")) body.takeWhile { it.isNotBlank() } else body
            val t = end.joinToString("\n") { it.trim() }.trim('\n')
            if (t.isNotBlank() && ms(5) > ms(1)) out += Cue(ms(1), ms(5), t)
        }
        return out
    }

    private fun strict(b: ByteArray, cs: Charset): String? = runCatching {
        cs.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(b)).toString()
    }.getOrNull()

    private const val COMMON = "的一是不我你他了在有人這这個个們们來来說说到要就會会沒没那去好嗎吗什麼么為为"

    /** The text of a file: in [encoding] when one is set, else found out. */
    fun decode(b: ByteArray, encoding: String = ""): String {
        if (b.size >= 2 && b[0] == 0xFF.toByte() && b[1] == 0xFE.toByte()) return String(b, 2, b.size - 2, Charsets.UTF_16LE)
        if (b.size >= 2 && b[0] == 0xFE.toByte() && b[1] == 0xFF.toByte()) return String(b, 2, b.size - 2, Charsets.UTF_16BE)
        strict(b, Charsets.UTF_8)?.let { return it }
        if (encoding.isNotBlank()) runCatching { return String(b, Charset.forName(encoding)) }
        // Big5 and GBK use the same bytes: the right one gives the everyday characters, and few unreadable ones
        return listOf("Big5", "GB18030").map { String(b, Charset.forName(it)) }
            .maxByOrNull { s -> s.count { it in COMMON } * 3 - s.count { it == '\uFFFD' } * 10 }!!
    }
}

/** A cue's text without its tags, and where its italic, bold, underlined and coloured parts are. */
class SubText(val text: String, val spans: List<Span>, val top: Boolean) {
    class Span(val from: Int, val to: Int, val kind: Char, val color: Int = 0)   // kind: i b u c

    companion object {
        private val TAG = Regex("""<(/?)([A-Za-z]+)([^<>]*)>|\{\\[^}]*\}|<\d[\d:.]*>""")
        private val COLOR = Regex("""color\s*=\s*["']?#?([0-9A-Fa-f]{6})\b""")
        private val ENTITIES = mapOf("&amp;" to "&", "&lt;" to "<", "&gt;" to ">", "&nbsp;" to "\u00A0", "&lrm;" to "", "&rlm;" to "")
        private val ENTITY = Regex("&(amp|lt|gt|nbsp|lrm|rlm);")

        fun of(raw: String): SubText {
            val sb = StringBuilder(); val spans = ArrayList<Span>()
            val open = ArrayList<Triple<Char, Int, Int>>()
            var top = false; var at = 0
            fun plain(s: String) { sb.append(ENTITY.replace(s) { ENTITIES[it.value]!! }.replace("\\N", "\n").replace("\\h", " ")) }
            fun close(o: Triple<Char, Int, Int>) { if (o.second < sb.length && o.first != 'x') spans += Span(o.second, sb.length, o.first, o.third) }
            for (m in TAG.findAll(raw)) {
                plain(raw.substring(at, m.range.first)); at = m.range.last + 1
                if (Regex("""\\an?[789]\b|\\an[789]""").containsMatchIn(m.value)) top = true
                val name = m.groupValues[2].lowercase()
                val kind = when (name) { "i", "b", "u" -> name[0]; "font" -> 'c'; else -> continue }
                if (m.groupValues[1].isEmpty()) {
                    val color = COLOR.find(m.groupValues[3])?.groupValues?.get(1)?.toLong(16)
                    open += Triple(if (kind == 'c' && color == null) 'x' else kind, sb.length, (0xFF000000L or (color ?: 0L)).toInt())
                } else open.indexOfLast { it.first == kind || (kind == 'c' && it.first == 'x') }.takeIf { it >= 0 }?.let { close(open.removeAt(it)) }
            }
            plain(raw.substring(at))
            open.forEach { close(it) }
            return SubText(sb.toString(), spans, top)
        }
    }
}

/** Where playback is between VLC's time reports (about four a second), in ms. */
class PlayClock {
    private var base = 0L; private var at = 0L; private var lastReport = 0L
    private var known = false
    var running = false; private set
    private var rate = 1f

    fun reset() { known = false; running = false }

    fun position(now: Long): Long = when {
        !known -> -1
        running -> base + ((minOf(now, lastReport + 1500) - at).coerceAtLeast(0) * rate).toLong()   // no reports: it stands still
        else -> base
    }

    fun report(time: Long, now: Long, rate: Float) {
        val p = position(now)
        // small differences are the reports' own unevenness: lean towards them instead of jumping
        base = if (known && running && rate == this.rate && kotlin.math.abs(time - p) < 400) p + (time - p) / 6 else time
        at = now; lastReport = now; known = true; running = true; this.rate = rate
    }

    fun pause(now: Long) { base = position(now).coerceAtLeast(0); at = now; running = false }
}
