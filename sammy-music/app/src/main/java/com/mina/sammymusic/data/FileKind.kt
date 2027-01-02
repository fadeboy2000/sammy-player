package com.mina.sammymusic.data

/** What a file really is, told from its first bytes: names lie, and the player only says "cannot read it". */
object FileKind {
    /** [label] is shown to the user; null when the file looks like something that should have played. */
    class Kind(val code: String, val label: String?)

    fun of(src: ByteSource): Kind {
        if (src.size == 0L) return Kind("empty", "檔案是空的")
        var b = src.read(0, 16)
        fun at(i: Int, s: String) = b.size >= i + s.length && s.indices.all { b[i + it] == s[it].code.toByte() }
        // what comes after an ID3 tag counts, not the tag
        var pos = 0L; var n = 0
        while (at(0, "ID3") && b.size >= 10 && n++ < 5) { pos = minOf(pos + tagSize(b), src.size); b = src.read(pos, 16) }
        fun hex(a: Int, vararg v: Int) = b.size >= a + v.size && v.indices.all { b[a + it].toInt() and 255 == v[it] }
        return when {
            b.isEmpty() -> Kind("tag-only", "檔案裡沒有聲音，可能沒有下載完整")
            at(0, "fLaC") -> Kind("flac", null)
            at(0, "OggS") -> Kind("ogg", null)
            at(4, "ftyp") -> Kind("mp4 " + b.copyOfRange(8, minOf(12, b.size)).toString(Charsets.ISO_8859_1).filter { it.isLetterOrDigit() }, null)
            at(0, "RIFF") || at(0, "RF64") -> Kind("wav", null)
            at(0, "ADIF") -> Kind("adif", "AAC（ADIF）格式")
            hex(0, 0x30, 0x26, 0xB2, 0x75) -> Kind("wma", "WMA 格式")
            at(0, "MAC ") -> Kind("ape", "APE 格式")
            at(0, "wvpk") -> Kind("wavpack", "WavPack 格式")
            at(0, "TTA") -> Kind("tta", "TTA 格式")
            at(0, "tBaK") -> Kind("tak", "TAK 格式")
            at(0, "MPCK") || at(0, "MP+") -> Kind("musepack", "Musepack 格式")
            at(0, "DSD ") || at(0, "FRM8") -> Kind("dsd", "DSD 格式")
            at(0, "FORM") -> Kind("aiff", "AIFF 格式")
            at(0, "caff") -> Kind("caf", "CAF 格式")
            at(0, ".RMF") -> Kind("realmedia", "RealMedia 格式")
            at(0, "CTENFDAM") -> Kind("ncm", "加密的網易雲音樂檔")
            hex(0, 0x0B, 0x77) -> Kind("ac3", null)
            at(0, "<") || at(0, "\r\n<") -> Kind("html", "網頁，不是音樂檔")
            hex(0, 0xFF) && b.size > 1 && b[1].toInt() and 0xE0 == 0xE0 -> Kind("mpeg", null)
            else -> src.read(0, 4096).let { h -> if (h.all { it == 0.toByte() }) Kind("zeros", "檔案內容是空白，可能沒有下載或複製完整") else Kind("unknown " + b.joinToString("") { "%02x".format(it) }, "認不出這個檔案，可能損壞或有加密") }
        }
    }

    private fun tagSize(t: ByteArray) = 10 + ((t[6].toLong() and 127 shl 21) or (t[7].toLong() and 127 shl 14) or (t[8].toLong() and 127 shl 7) or (t[9].toLong() and 127))

    /**
     * Where MP3 sound really begins in a file with rubbish in front of it. Some programs leave a stretch of zeros or the
     * rest of an old tag there, and the player gives up after 32 KB. -1 when there is no such place.
     */
    fun mpegStart(src: ByteSource, limit: Int = 3_000_000): Long {
        val b = src.read(0, limit)
        for (i in 0 until b.size - 4) if (b[i] == 0xFF.toByte()) {
            var p = i; var n = 0; val first = frame(b, i)
            while (n < 5) { val l = frame(b, p); if (l <= 0 || (b[p + 1].toInt() xor b[i + 1].toInt()) and 0xFE != 0) break; n++; p += l; if (p + 4 > b.size) break }
            if (first > 0 && n == 5) return i.toLong()
        }
        return -1
    }

    private val RATES = intArrayOf(44100, 48000, 32000)
    private val V1 = arrayOf(intArrayOf(32, 40, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320), intArrayOf(32, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320, 384))
    private val V2 = intArrayOf(8, 16, 24, 32, 40, 48, 56, 64, 80, 96, 112, 128, 144, 160)
    /** The length of the layer II or III frame at [p]; 0 when there is none. */
    private fun frame(b: ByteArray, p: Int): Int {
        if (p + 4 > b.size || b[p] != 0xFF.toByte() || b[p + 1].toInt() and 0xE0 != 0xE0) return 0
        val ver = b[p + 1].toInt() shr 3 and 3; val layer = b[p + 1].toInt() shr 1 and 3; val br = b[p + 2].toInt() shr 4 and 15; val sr = b[p + 2].toInt() shr 2 and 3
        if (ver == 1 || layer !in 1..2 || br == 0 || br == 15 || sr == 3) return 0
        val rate = RATES[sr] shr (when (ver) { 3 -> 0; 2 -> 1; else -> 2 })
        val kbps = if (ver == 3) V1[layer - 1][br - 1] else V2[br - 1]
        return (if (layer == 1 && ver != 3) 72 else 144) * kbps * 1000 / rate + (b[p + 2].toInt() shr 1 and 1)
    }
}
