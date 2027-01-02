package com.mina.sammyplayer.subs

import java.io.ByteArrayOutputStream
import java.util.zip.Inflater

/**
 * The text subtitles inside a Matroska file, picked up from its bytes while they stream to VLC. VLC reads some
 * seconds ahead of the picture, so a subtitle is here before it is due, and nothing is read from the NAS twice.
 */
class MkvSubs {
    class Track(val number: Long, codec: String, private val compression: Int, private val stripped: ByteArray) {
        /** Plain text, in a form that can be read here. Styled (ASS) and picture subtitles are left to VLC. */
        val readable = codec in setOf("S_TEXT/UTF8", "S_TEXT/ASCII") && compression in listOf(NONE, ZLIB, STRIP)
        val cues = CueList()

        fun text(b: ByteArray): String = String(when (compression) { ZLIB -> inflate(b); STRIP -> stripped + b; else -> b }, Charsets.UTF_8).trimEnd('\u0000')

        private fun inflate(b: ByteArray): ByteArray {
            val inf = Inflater(); val out = ByteArrayOutputStream(); val buf = ByteArray(4096)
            try {
                inf.setInput(b)
                while (!inf.finished() && out.size() < 1 shl 20) { val n = inf.inflate(buf); if (n == 0) break; out.write(buf, 0, n) }
            } finally { inf.end() }
            return out.toByteArray()
        }
    }

    @Volatile var scaleNs = 1_000_000L; private set
    /** Every subtitle track in the file's order, the unreadable ones too. */
    @Volatile var tracks: List<Track> = emptyList(); private set

    /** The subtitles of the [index]th of [count] tracks VLC found in the file; null: leave it to VLC. */
    fun cues(index: Int, count: Int): CueList? = tracks.takeIf { it.size == count }?.getOrNull(index)?.takeIf { it.readable }?.cues

    // ---- headers

    private class El(val id: Long, val from: Int, val to: Int)

    private fun children(b: ByteArray, from: Int, to: Int): List<El> {
        val out = ArrayList<El>(); var p = from
        while (p < to) {
            val il = lengthOf(b[p]); if (il > 4 || p + il >= to) break
            var id = 0L; for (i in 0 until il) id = (id shl 8) or (b[p + i].toLong() and 0xFF)
            p += il
            val sl = lengthOf(b[p]); if (sl > 8 || p + sl > to) break
            val size = vint(b, p, sl); p += sl
            if (size < 0 || size > to - p) break
            out += El(id, p, p + size.toInt()); p += size.toInt()
        }
        return out
    }

    private fun uint(b: ByteArray, e: El): Long { var v = 0L; for (i in e.from until e.to) v = (v shl 8) or (b[i].toLong() and 0xFF); return v }

    internal fun readInfo(b: ByteArray) { children(b, 0, b.size).firstOrNull { it.id == 0x2AD7B1L }?.let { e -> uint(b, e).takeIf { it > 0 }?.let { scaleNs = it } } }

    internal fun readTracks(b: ByteArray) {
        if (tracks.isNotEmpty()) return   // opened again after a seek: the subtitles so far stay
        tracks = children(b, 0, b.size).filter { it.id == 0xAEL }.mapNotNull { t ->
            val c = children(b, t.from, t.to)
            fun el(id: Long) = c.firstOrNull { it.id == id }
            if (el(0x83)?.let { uint(b, it) } != 17L) return@mapNotNull null
            var compression = NONE; var strip = ByteArray(0)
            val encodings = el(0x6D80)?.let { children(b, it.from, it.to) }?.filter { it.id == 0x6240L } ?: emptyList()
            encodings.forEach { enc ->
                val comp = children(b, enc.from, enc.to).firstOrNull { it.id == 0x5034L }
                val parts = comp?.let { children(b, it.from, it.to) } ?: emptyList()
                compression = if (comp == null || encodings.size > 1) OTHER else parts.firstOrNull { it.id == 0x4254L }?.let { uint(b, it).toInt() } ?: ZLIB
                parts.firstOrNull { it.id == 0x4255L }?.let { strip = b.copyOfRange(it.from, it.to) }
            }
            Track(el(0xD7)?.let { uint(b, it) } ?: 0, el(0x86)?.let { String(b, it.from, it.to - it.from, Charsets.US_ASCII).trimEnd('\u0000') } ?: "", compression, strip)
        }
    }

    /** Follows one connection's bytes, which start at [offset] in the file. Feed it every byte, in order. */
    inner class Scanner(offset: Long) {
        private var skip = 0L
        private val head = ByteArray(12); private var headLen = 0
        private var syncing = offset > 0; private var last4 = 0
        private var checkChild = false                 // the cluster was found by searching: make sure it is one
        private var want = 0L                          // the element being collected, and how much of it
        private var data = ByteArray(0); private var dataLen = 0
        private var blockRest = -1L                    // of a block whose first bytes are being collected
        private var clusterTime = -1L
        private var pending: Pair<Track, Cue>? = null  // a block whose duration comes after it

        fun feed(b: ByteArray, n: Int) {
            var p = 0
            while (p < n) {
                if (skip > 0) { val k = minOf(skip, (n - p).toLong()); skip -= k; p += k.toInt(); continue }
                if (syncing) {
                    last4 = (last4 shl 8) or (b[p++].toInt() and 0xFF)
                    if (last4 == CLUSTER.toInt()) {
                        syncing = false; checkChild = true; last4 = 0
                        for (i in 0..3) head[i] = (CLUSTER shr (24 - 8 * i)).toByte()
                        headLen = 4
                    }
                    continue
                }
                if (want != 0L) {
                    val k = minOf(data.size - dataLen, n - p)
                    System.arraycopy(b, p, data, dataLen, k); dataLen += k; p += k
                    if (dataLen == data.size) collected()
                    continue
                }
                head[headLen++] = b[p++]
                header()
            }
        }

        private fun lost() { syncing = true; last4 = 0; headLen = 0; clusterTime = -1; pending = null; want = 0; checkChild = false }

        private fun collect(id: Long, size: Int) {
            headLen = 0
            if (size == 0) return
            want = id; data = ByteArray(size); dataLen = 0
        }

        private fun header() {
            val il = lengthOf(head[0]); if (il > 4) return lost()
            if (headLen <= il) return
            val sl = lengthOf(head[il]); if (sl > 8) return lost()
            if (headLen < il + sl) return
            var id = 0L; for (i in 0 until il) id = (id shl 8) or (head[i].toLong() and 0xFF)
            val size = vint(head, il, sl)
            if (checkChild && id != CLUSTER) { checkChild = false; if (id != 0xE7L && id != 0xBFL && id != 0xECL) return lost() }
            when (id) {
                SEGMENT -> headLen = 0
                CLUSTER -> { flush(); clusterTime = -1; headLen = 0 }
                0xA0L -> { flush(); headLen = 0 }                       // BlockGroup
                0xE7L, 0x9BL -> if (size in 1..8) collect(id, size.toInt()) else lost()
                0xA3L, 0xA1L -> {                                       // SimpleBlock, Block
                    if (id == 0xA3L) flush()
                    if (size < 4) return lost()
                    val first = minOf(size, 12L)
                    collect(id, first.toInt()); blockRest = size - first
                }
                INFO, TRACKS -> if (size in 0..(8L shl 20)) collect(id, size.toInt()) else lost()
                else -> if (size < 0) lost() else { skip = size; headLen = 0 }
            }
        }

        private fun collected() {
            val id = want; want = 0
            fun num(): Long { var v = 0L; for (x in data) v = (v shl 8) or (x.toLong() and 0xFF); return v }
            when (id) {
                0xE7L -> clusterTime = num()
                0x9BL -> { pending?.let { (t, c) -> pending = t to c.copy(end = c.start + num() * scaleNs / 1_000_000) }; flush() }
                INFO -> readInfo(data)
                TRACKS -> readTracks(data)
                0xA3L, 0xA1L -> {
                    val nl = lengthOf(data[0]); if (nl > 8) return lost()
                    val track = tracks.firstOrNull { it.number == vint(data, 0, nl) }?.takeIf { it.readable }
                    if (track == null || clusterTime < 0 || blockRest > 1 shl 20) { skip = blockRest.coerceAtLeast(0); blockRest = -1; return }
                    if (blockRest > 0) {                                 // one of ours: get the rest of it
                        val whole = data.copyOf(data.size + blockRest.toInt())
                        want = id; dataLen = data.size; data = whole; blockRest = -1
                        return
                    }
                    blockRest = -1
                    if (data.size < nl + 3) return
                    val rel = (data[nl].toInt() shl 8) or (data[nl + 1].toInt() and 0xFF)
                    val start = (clusterTime + rel) * scaleNs / 1_000_000
                    val text = runCatching { track.text(data.copyOfRange(nl + 3, data.size)) }.getOrDefault("")
                    pending = track to Cue(start, CueList.NO_END, text.replace("\r", "").trim('\n'))
                    if (id == 0xA3L) flush()
                }
            }
        }

        private fun flush() { pending?.let { (t, c) -> if (c.raw.isNotBlank()) t.cues.add(c) }; pending = null }
    }

    private companion object {
        const val NONE = -1; const val ZLIB = 0; const val STRIP = 3; const val OTHER = 99
        const val SEGMENT = 0x18538067L; const val CLUSTER = 0x1F43B675L; const val INFO = 0x1549A966L; const val TRACKS = 0x1654AE6BL

        fun lengthOf(b: Byte): Int = Integer.numberOfLeadingZeros(b.toInt() and 0xFF) - 24 + 1   // 9 for a zero byte

        /** The number in [len] bytes at [at]; -1 when all its bits are set ("size unknown"). */
        fun vint(b: ByteArray, at: Int, len: Int): Long {
            var v = (b[at].toLong() and 0xFF) and ((1L shl (8 - len)) - 1)
            for (i in 1 until len) v = (v shl 8) or (b[at + i].toLong() and 0xFF)
            return if (v == (1L shl (7 * len)) - 1) -1 else v
        }
    }
}
