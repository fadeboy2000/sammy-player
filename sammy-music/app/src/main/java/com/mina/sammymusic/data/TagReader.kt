package com.mina.sammymusic.data

/** Random access to a file, wherever it is. [read] returns fewer bytes only at the end of the file. */
interface ByteSource {
    val size: Long
    fun read(pos: Long, len: Int): ByteArray
}

class Tags {
    var title = ""; var artist = ""; var album = ""; var albumArtist = ""; var genre = ""
    var year = 0; var track = 0; var durationMs = 0L
    var lyrics = ""
    var picture: ByteArray? = null
    /** true when the file holds a picture, also when it was not loaded */
    var hasPicture = false
}

/**
 * Reads the tags of MP3, FLAC, M4A, Ogg/Opus and WAV files with few small reads, because every read is a
 * round trip to the NAS. Pictures and lyrics are only loaded when asked for.
 */
class TagReader(private val src: ByteSource, private val full: Boolean = false) {
    private val t = Tags()

    fun read(): Tags {
        val head = src.read(0, 12)
        try {
            when {
                head.size < 12 -> {}
                head.ascii(0, 3) == "ID3" -> id3()
                head.ascii(0, 4) == "fLaC" -> flac(0)
                head.ascii(0, 4) == "OggS" -> ogg()
                head.ascii(4, 4) == "ftyp" -> mp4()
                head.ascii(0, 4) == "RIFF" -> wav()
                else -> mpegAudio(0)
            }
        } catch (e: IndexOutOfBoundsException) { /* damaged tag: keep what was read */ }
        if (t.title.isEmpty() && head.size == 12 && head.ascii(0, 4) !in listOf("fLaC", "OggS", "RIFF") && head.ascii(4, 4) != "ftyp") id3v1()
        return t
    }

    // ---- MP3 ----

    private fun id3() {
        val h = src.read(0, 10)
        val ver = h.u8(3); val flags = h.u8(5)
        val size = h.syncsafe(6)
        val end = 10L + size
        var pos = 10L
        if (flags and 0x40 != 0 && ver >= 3) { val e = src.read(10, 4); pos += if (ver == 4) e.syncsafe(0) else e.be32(0) + 4 }
        val hl = if (ver == 2) 6 else 10
        while (pos + hl < end) {
            val f = src.read(pos, hl)
            if (f.size < hl || f[0] == 0.toByte()) break
            val id = f.ascii(0, if (ver == 2) 3 else 4)
            val len = when (ver) { 2 -> f.be24(3); 3 -> f.be32(4); else -> f.syncsafe(4) }
            if (len <= 0 || pos + hl + len > end) break
            val unsync = (ver == 4 && f.u8(9) and 2 != 0) || (ver < 4 && flags and 0x80 != 0)
            fun body(): ByteArray {
                var b = src.read(pos + hl, len)
                if (ver == 4 && f.u8(9) and 1 != 0) b = b.copyOfRange(4, b.size)   // data length indicator
                return if (unsync) deUnsync(b) else b
            }
            when (id) {
                "TIT2", "TT2" -> t.title = id3Text(body())
                "TPE1", "TP1" -> t.artist = id3Text(body())
                "TALB", "TAL" -> t.album = id3Text(body())
                "TPE2", "TP2" -> t.albumArtist = id3Text(body())
                "TCON", "TCO" -> t.genre = genreName(id3Text(body()))
                "TYER", "TYE", "TDRC", "TDRL" -> if (t.year == 0) t.year = year(id3Text(body()))
                "TRCK", "TRK" -> t.track = num(id3Text(body()))
                "TLEN", "TLE" -> t.durationMs = id3Text(body()).toLongOrNull() ?: 0
                "USLT", "ULT" -> if (full && t.lyrics.isEmpty()) {
                    val b = body(); val at = skipText(b, 4, b.u8(0)); t.lyrics = text(b, at, b.size, b.u8(0))
                }
                "APIC", "PIC" -> {
                    t.hasPicture = true
                    if (full && t.picture == null) {
                        val b = body()
                        var at = if (ver == 2) 4 else skipText(b, 1, 0)
                        at = skipText(b, at + 1, b.u8(0))
                        t.picture = b.copyOfRange(at, b.size)
                    }
                }
            }
            pos += hl + len
        }
        val next = src.read(end, 4)
        if (next.size == 4 && next.ascii(0, 4) == "fLaC") flac(end) else mpegAudio(end)
    }

    private fun deUnsync(b: ByteArray): ByteArray {
        val o = java.io.ByteArrayOutputStream(b.size)
        var i = 0
        while (i < b.size) { o.write(b[i].toInt()); if (b[i] == 0xFF.toByte() && i + 1 < b.size && b[i + 1] == 0.toByte()) i++; i++ }
        return o.toByteArray()
    }

    private fun id3Text(b: ByteArray) = if (b.size < 2) "" else text(b, 1, b.size, b.u8(0)).replace('\u0000', '/').trim('/', ' ')

    private fun text(b: ByteArray, from: Int, to: Int, enc: Int): String {
        if (from >= to) return ""
        val part = b.copyOfRange(from, to)
        return when (enc) {
            1 -> Charsets2.decode(part).let { if (part.u8(0) < 0xFE) String(part, Charsets.UTF_16LE) else it }
            2 -> String(part, Charsets.UTF_16BE)
            3 -> String(part, Charsets.UTF_8)
            else -> Charsets2.decode(part)   // says Latin-1, but is often Big5 or GBK
        }.replace("\uFEFF", "").trimEnd('\u0000', ' ')
    }

    /** Position after the zero-terminated text at [from]. */
    private fun skipText(b: ByteArray, from: Int, enc: Int): Int {
        var i = from
        if (enc == 1 || enc == 2) { while (i + 1 < b.size && (b[i] != 0.toByte() || b[i + 1] != 0.toByte())) i += 2; return i + 2 }
        while (i < b.size && b[i] != 0.toByte()) i++
        return i + 1
    }

    private fun id3v1() {
        if (src.size < 128) return
        val b = src.read(src.size - 128, 128)
        if (b.size < 128 || b.ascii(0, 3) != "TAG") return
        fun f(at: Int, n: Int): String { val p = b.copyOfRange(at, at + n); val z = p.indexOf(0); return Charsets2.decode(if (z >= 0) p.copyOf(z) else p).trim() }
        t.title = f(3, 30); if (t.artist.isEmpty()) t.artist = f(33, 30); if (t.album.isEmpty()) t.album = f(63, 30)
        if (t.year == 0) t.year = year(f(93, 4))
        if (b[125] == 0.toByte() && t.track == 0) t.track = b.u8(126)
        if (t.genre.isEmpty()) t.genre = GENRES.getOrElse(b.u8(127)) { "" }
    }

    /** Duration from the first MPEG frame: the Xing/VBRI frame count when there is one, else the bit rate. */
    private fun mpegAudio(start: Long) {
        if (t.durationMs > 0) return
        val b = src.read(start, 8192)
        var i = 0
        while (i + 200 < b.size) {
            if (b.u8(i) == 0xFF && b.u8(i + 1) and 0xE0 == 0xE0) {
                val v = b.u8(i + 1) shr 3 and 3; val layer = b.u8(i + 1) shr 1 and 3
                val br = b.u8(i + 2) shr 4; val sr = b.u8(i + 2) shr 2 and 3
                if (v != 1 && layer == 1 && br in 1..14 && sr != 3) {
                    val rate = intArrayOf(44100, 48000, 32000)[sr] / when (v) { 3 -> 1; 2 -> 2; else -> 4 }
                    val kbps = (if (v == 3) intArrayOf(0, 32, 40, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320) else intArrayOf(0, 8, 16, 24, 32, 40, 48, 56, 64, 80, 96, 112, 128, 144, 160))[br]
                    val perFrame = if (v == 3) 1152 else 576
                    val mono = b.u8(i + 3) shr 6 == 3
                    val x = i + 4 + if (v == 3) (if (mono) 17 else 32) else (if (mono) 9 else 17)
                    val frames = when {
                        b.ascii(x, 4) in listOf("Xing", "Info") && b.be32(x + 4) and 1 != 0 -> b.be32(x + 8)
                        b.ascii(i + 36, 4) == "VBRI" -> b.be32(i + 36 + 14)
                        else -> 0
                    }
                    t.durationMs = if (frames > 0) frames.toLong() * perFrame * 1000 / rate else (src.size - start) * 8 / kbps
                    return
                }
            }
            i++
        }
    }

    // ---- FLAC, Ogg ----

    private fun flac(start: Long) {
        var pos = start + 4
        while (true) {
            val h = src.read(pos, 4)
            if (h.size < 4) return
            val type = h.u8(0) and 0x7F; val len = h.be24(1)
            when (type) {
                0 -> {
                    val b = src.read(pos + 4, 34)
                    val rate = b.be24(10) shr 4
                    val samples = ((b.u8(13) and 0x0F).toLong() shl 32) or (b.be32(14).toLong() and 0xFFFFFFFFL)
                    if (rate > 0) t.durationMs = samples * 1000 / rate
                }
                4 -> vorbisComment(src.read(pos + 4, len), 0)
                6 -> { t.hasPicture = true; if (full && t.picture == null) t.picture = flacPicture(src.read(pos + 4, len)) }
            }
            if (h.u8(0) and 0x80 != 0) return
            pos += 4 + len
        }
    }

    private fun flacPicture(b: ByteArray): ByteArray {
        var i = 4
        i += 4 + b.be32(i); i += 4 + b.be32(i); i += 16
        return b.copyOfRange(i + 4, i + 4 + b.be32(i))
    }

    private fun vorbisComment(b: ByteArray, from: Int) {
        var i = from
        i += 4 + b.le32(i)
        val n = b.le32(i); i += 4
        repeat(n) {
            val len = b.le32(i); i += 4
            if (len < 0 || i + len > b.size) return
            val eq = (i until i + len).firstOrNull { b[it] == '='.code.toByte() } ?: run { i += len; return@repeat }
            val key = b.ascii(i, eq - i).uppercase()
            if (key == "METADATA_BLOCK_PICTURE") {
                t.hasPicture = true
                if (full && t.picture == null) t.picture = flacPicture(base64(b.ascii(eq + 1, i + len - eq - 1)))
            } else {
                val v = String(b, eq + 1, i + len - eq - 1, Charsets.UTF_8).trim()
                when (key) {
                    "TITLE" -> t.title = v
                    "ARTIST" -> t.artist = if (t.artist.isEmpty()) v else "${t.artist}/$v"
                    "ALBUM" -> t.album = v
                    "ALBUMARTIST", "ALBUM ARTIST" -> t.albumArtist = v
                    "GENRE" -> if (t.genre.isEmpty()) t.genre = genreName(v)
                    "DATE", "YEAR" -> if (t.year == 0) t.year = year(v)
                    "TRACKNUMBER" -> t.track = num(v)
                    "LYRICS", "UNSYNCEDLYRICS", "SYNCEDLYRICS" -> if (full) t.lyrics = v
                }
            }
            i += len
        }
    }

    private fun base64(s: String): ByteArray {
        val abc = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"
        val o = java.io.ByteArrayOutputStream(s.length * 3 / 4)
        var acc = 0; var bits = 0
        for (c in s) { val v = abc.indexOf(c); if (v < 0) continue; acc = (acc shl 6 or v) and 0xFFFFFF; bits += 6; if (bits >= 8) { bits -= 8; o.write(acc shr bits) } }
        return o.toByteArray()
    }

    private fun ogg() {
        // The comment packet is the second one; pictures can spread it over many pages.
        val packet = java.io.ByteArrayOutputStream()
        var pos = 0L; var packets = 0; var rate = 48000; var skip = 0; var serial = 0
        pages@ while (pos < src.size) {
            val h = src.read(pos, 27)
            if (h.size < 27 || h.ascii(0, 4) != "OggS") break
            serial = h.le32(14)
            val segs = src.read(pos + 27, h.u8(26))
            val body = src.read(pos + 27 + segs.size, segs.sumOf { it.toInt() and 0xFF })
            var at = 0
            for (s in segs) {
                val n = s.toInt() and 0xFF
                if (packets == 1) packet.write(body, at, n)
                at += n
                if (n < 255) {
                    if (packets == 0) { if (body.ascii(0, 8) == "OpusHead") skip = body.le16(10) else if (body.ascii(1, 6) == "vorbis") rate = body.le32(12) }
                    if (++packets == 2) break@pages
                }
            }
            if (packet.size() > 24_000_000) break
            pos += 27 + segs.size + body.size
        }
        val p = packet.toByteArray()
        if (p.size > 8) vorbisComment(p, if (p.ascii(0, 8) == "OpusTags") 8 else 7)
        // The last page's position is the length in samples.
        val tailAt = maxOf(0, src.size - 65_536)
        val tail = src.read(tailAt, 65_536)
        for (i in tail.size - 27 downTo 0) if (tail[i] == 'O'.code.toByte() && tail.ascii(i, 4) == "OggS" && tail.le32(i + 14) == serial) {
            val samples = (tail.le32(i + 6).toLong() and 0xFFFFFFFFL) or (tail.le32(i + 10).toLong() shl 32)
            if (samples > 0) { t.durationMs = (samples - skip) * 1000 / rate; break }
        }
    }

    // ---- MP4 ----

    private fun boxes(from: Long, to: Long, each: (type: String, start: Long, end: Long) -> Unit) {
        var pos = from
        while (pos + 8 <= to) {
            val h = src.read(pos, 16)
            if (h.size < 8) return
            var len = h.be32(0).toLong() and 0xFFFFFFFFL; var hl = 8
            if (len == 1L) { len = (h.be32(8).toLong() shl 32) or (h.be32(12).toLong() and 0xFFFFFFFFL); hl = 16 }
            if (len == 0L) len = to - pos
            if (len < hl) return
            each(h.ascii(4, 4), pos + hl, minOf(pos + len, to))
            pos += len
        }
    }

    private fun mp4() = boxes(0, src.size) { type, s, e ->
        if (type == "moov") boxes(s, e) { t2, s2, e2 ->
            when (t2) {
                "mvhd" -> {
                    val b = src.read(s2, 32)
                    val (scale, dur) = if (b.u8(0) == 1) b.be32(20) to ((b.be32(24).toLong() shl 32) or (b.be32(28).toLong() and 0xFFFFFFFFL)) else b.be32(12) to (b.be32(16).toLong() and 0xFFFFFFFFL)
                    if (scale > 0) t.durationMs = dur * 1000 / scale
                }
                "udta" -> boxes(s2, e2) { t3, s3, e3 -> if (t3 == "meta") boxes(s3 + 4, e3) { t4, s4, e4 -> if (t4 == "ilst") boxes(s4, e4, ::mp4Item) } }
            }
        }
    }

    private fun mp4Item(type: String, s: Long, e: Long) {
        val cover = type == "covr"
        if (cover) { t.hasPicture = true; if (!full) return }
        if (!cover && e - s > 200_000) return
        if (type == "\u00A9lyr" && !full) return
        val b = src.read(s, (e - s).toInt())
        if (b.size < 16 || b.ascii(4, 4) != "data") return
        val len = b.be32(0).coerceAtMost(b.size)
        fun str() = String(b, 16, len - 16, Charsets.UTF_8).trim()
        when (type) {
            "\u00A9nam" -> t.title = str(); "\u00A9ART" -> t.artist = str(); "\u00A9alb" -> t.album = str()
            "aART" -> t.albumArtist = str(); "\u00A9gen" -> t.genre = genreName(str()); "\u00A9day" -> t.year = year(str())
            "gnre" -> if (t.genre.isEmpty()) t.genre = GENRES.getOrElse(b.be16(16) - 1) { "" }
            "trkn" -> t.track = b.be16(18); "\u00A9lyr" -> t.lyrics = str()
            "covr" -> t.picture = b.copyOfRange(16, len)
        }
    }

    // ---- WAV ----

    private fun wav() {
        var pos = 12L; var rate = 0
        while (pos + 8 <= src.size) {
            val h = src.read(pos, 8)
            if (h.size < 8) return
            val len = h.le32(4).toLong() and 0xFFFFFFFFL
            when (h.ascii(0, 4)) {
                "fmt " -> rate = src.read(pos + 8, 16).le32(8)
                "data" -> if (rate > 0) t.durationMs = minOf(len, src.size - pos - 8) * 1000 / rate
                "LIST" -> if (len in 5..200_000) {
                    val b = src.read(pos + 8, len.toInt())
                    if (b.ascii(0, 4) == "INFO") {
                        var i = 4
                        while (i + 8 <= b.size) {
                            val n = b.le32(i + 4); if (n < 0 || i + 8 + n > b.size) break
                            val v = Charsets2.decode(b.copyOfRange(i + 8, i + 8 + n).let { x -> val z = x.indexOf(0); if (z >= 0) x.copyOf(z) else x }).trim()
                            when (b.ascii(i, 4)) { "INAM" -> t.title = v; "IART" -> t.artist = v; "IPRD" -> t.album = v; "IGNR" -> t.genre = genreName(v); "ICRD" -> t.year = year(v); "IPRT", "ITRK" -> t.track = num(v) }
                            i += 8 + n + (n and 1)
                        }
                    }
                }
            }
            pos += 8 + len + (len and 1)
        }
    }

    companion object {
        private val YEAR = Regex("(19|20)\\d\\d")
        fun year(s: String) = YEAR.find(s)?.value?.toInt() ?: 0
        fun num(s: String) = s.trim().takeWhile { it.isDigit() }.toIntOrNull() ?: 0

        /** "(17)Rock", "(17)" and "17" all mean Rock. */
        fun genreName(s: String): String {
            val m = Regex("^\\((\\d+)\\)(.*)$").find(s.trim())
            if (m != null) return m.groupValues[2].ifBlank { GENRES.getOrElse(m.groupValues[1].toInt()) { "" } }.trim()
            return s.trim().toIntOrNull()?.let { GENRES.getOrElse(it) { "" } } ?: s.substringBefore('/').substringBefore(';').trim()
        }

        val GENRES = ("Blues,Classic Rock,Country,Dance,Disco,Funk,Grunge,Hip-Hop,Jazz,Metal,New Age,Oldies,Other,Pop,R&B,Rap,Reggae,Rock,Techno," +
            "Industrial,Alternative,Ska,Death Metal,Pranks,Soundtrack,Euro-Techno,Ambient,Trip-Hop,Vocal,Jazz+Funk,Fusion,Trance,Classical," +
            "Instrumental,Acid,House,Game,Sound Clip,Gospel,Noise,AlternRock,Bass,Soul,Punk,Space,Meditative,Instrumental Pop,Instrumental Rock," +
            "Ethnic,Gothic,Darkwave,Techno-Industrial,Electronic,Pop-Folk,Eurodance,Dream,Southern Rock,Comedy,Cult,Gangsta,Top 40,Christian Rap," +
            "Pop/Funk,Jungle,Native American,Cabaret,New Wave,Psychadelic,Rave,Showtunes,Trailer,Lo-Fi,Tribal,Acid Punk,Acid Jazz,Polka,Retro," +
            "Musical,Rock & Roll,Hard Rock").split(',')
    }
}

private fun ByteArray.u8(i: Int) = this[i].toInt() and 0xFF
private fun ByteArray.ascii(i: Int, n: Int) = if (i < 0 || i + n > size) "" else String(this, i, n, Charsets.ISO_8859_1)
private fun ByteArray.be16(i: Int) = (u8(i) shl 8) or u8(i + 1)
private fun ByteArray.be24(i: Int) = (u8(i) shl 16) or (u8(i + 1) shl 8) or u8(i + 2)
private fun ByteArray.be32(i: Int) = (u8(i) shl 24) or be24(i + 1)
private fun ByteArray.le16(i: Int) = u8(i) or (u8(i + 1) shl 8)
private fun ByteArray.le32(i: Int) = le16(i) or (le16(i + 2) shl 16)
private fun ByteArray.syncsafe(i: Int) = (u8(i) shl 21) or (u8(i + 1) shl 14) or (u8(i + 2) shl 7) or u8(i + 3)
