package com.mina.sammymusic.data

import java.nio.ByteBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction

/** Finds 周杰倫 from "zjl", "ㄓㄐㄌ", "周杰伦" or "杰倫". [load] gets the text made by tools/make_han_table.py. */
object Han {
    private var py = ""; private var zy = ""; private var simp = ""

    fun load(table: String) { table.split('\n').let { py = it[0]; zy = it[1]; simp = it[2] } }

    private fun idx(c: Char) = (c.code - 0x4E00).takeIf { it in simp.indices } ?: -1

    /** Lower case, full-width letters made normal, traditional made simplified. */
    fun fold(s: String): String = buildString(s.length) {
        for (ch in s) {
            val c = if (ch in '！'..'～') ch - 0xFEE0 else ch
            val i = idx(c)
            append(if (i >= 0) simp[i] else c.lowercaseChar())
        }
    }

    fun isZhuyin(c: Char) = c in 'ㄅ'..'ㄩ'

    /** "folded text|pinyin initials|zhuyin initials" */
    fun key(vararg parts: String): String = parts.filter { it.isNotBlank() }.joinToString("\n") { p ->
        val f = fold(p)
        val a = StringBuilder(); val z = StringBuilder()
        for (c in f) {
            val i = idx(c)
            if (i >= 0) { a.append(py[i]); z.append(zy[i]) } else if (c.isLetterOrDigit()) { a.append(c); z.append(c) }
        }
        if (a.toString() == f) f else "$f|$a|$z"
    }

    /** Every word of [query] must be in [key]; spaces between words are optional for the initials. */
    fun matches(key: String, query: String): Boolean {
        val words = fold(query).split(' ', '　').filter { it.isNotEmpty() }
        return words.isNotEmpty() && words.all { key.contains(it) }
    }
}

/** Decodes tags and lyrics files that do not say which Chinese encoding they use. */
object Charsets2 {
    private val BIG5: Charset = Charset.forName("Big5")
    private val GBK: Charset = Charset.forName("GBK")

    private fun strict(b: ByteArray, cs: Charset): String? = try {
        cs.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(b)).toString()
    } catch (e: java.nio.charset.CharacterCodingException) { null }

    fun decode(b: ByteArray): String {
        if (b.size >= 2 && b[0] == 0xFF.toByte() && b[1] == 0xFE.toByte()) return String(b, 2, b.size - 2, Charsets.UTF_16LE)
        if (b.size >= 2 && b[0] == 0xFE.toByte() && b[1] == 0xFF.toByte()) return String(b, 2, b.size - 2, Charsets.UTF_16BE)
        if (b.all { it >= 0 }) return String(b, Charsets.US_ASCII)
        strict(b, Charsets.UTF_8)?.let { return it.removePrefix("\uFEFF") }
        val big = common(b) { l, t -> l in 0xA4..0xC6 && (t in 0x40..0x7E || t in 0xA1..0xFE) }
        val gb = common(b) { l, t -> l in 0xB0..0xD7 && t in 0xA1..0xFE }
        val order = if (gb >= big) listOf(GBK, BIG5) else listOf(BIG5, GBK)
        // Accented Latin text has single high bytes between letters, which neither Chinese encoding explains.
        if (maxOf(big, gb) >= 0.5) order.forEach { cs -> strict(b, cs)?.let { return it } }
        return String(b, Charsets.ISO_8859_1)
    }

    /** Share of the two-byte characters that are everyday ones in the encoding described by [isCommon]. */
    private fun common(b: ByteArray, isCommon: (Int, Int) -> Boolean): Double {
        var i = 0; var all = 0; var hit = 0
        while (i < b.size) {
            val l = b[i].toInt() and 0xFF
            if (l < 0x80) { i++; continue }
            val t = b.getOrElse(i + 1) { 0 }.toInt() and 0xFF
            all++; if (isCommon(l, t)) hit++
            i += 2
        }
        return if (all == 0) 0.0 else hit.toDouble() / all
    }
}

data class LyricLine(val ms: Long, val text: String)

object Lyrics {
    private val STAMP = Regex("\\[(\\d{1,3}):(\\d{1,2})(?:[.:](\\d{1,3}))?]")
    private val OFFSET = Regex("\\[offset:\\s*([+-]?\\d+)\\s*]", RegexOption.IGNORE_CASE)
    private val WORD_STAMP = Regex("<\\d{1,3}:\\d{1,2}(?:[.:]\\d{1,3})?>")

    /** Timed lines in order; a text without times comes back with every [LyricLine.ms] = -1. */
    fun parse(text: String): List<LyricLine> {
        val shift = OFFSET.find(text)?.groupValues?.get(1)?.toLongOrNull() ?: 0
        val out = ArrayList<LyricLine>()
        for (raw in text.lines()) {
            val stamps = STAMP.findAll(raw).toList()
            if (stamps.isEmpty()) continue
            val words = WORD_STAMP.replace(STAMP.replace(raw, ""), "").trim()
            for (m in stamps) {
                val (mi, s, f) = m.destructured
                val frac = if (f.isEmpty()) 0 else f.padEnd(3, '0').toLong()
                out += LyricLine((mi.toLong() * 60_000 + s.toLong() * 1000 + frac - shift).coerceAtLeast(0), words)
            }
        }
        if (out.isNotEmpty()) return out.sortedBy { it.ms }
        return text.lines().map { it.trim() }.filter { it.isNotEmpty() && !it.matches(Regex("\\[[a-zA-Z]+:.*]")) }.map { LyricLine(-1, it) }
    }

    /** Index of the line being sung at [ms], or -1 before the first. */
    fun at(lines: List<LyricLine>, ms: Long): Int {
        var lo = 0; var hi = lines.size - 1; var r = -1
        while (lo <= hi) { val m = (lo + hi) / 2; if (lines[m].ms <= ms) { r = m; lo = m + 1 } else hi = m - 1 }
        return r
    }
}
