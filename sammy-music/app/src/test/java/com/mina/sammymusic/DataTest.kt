package com.mina.sammymusic

import com.mina.sammymusic.data.*
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.charset.Charset

class DataTest {
    @Before fun table() = Han.load(File("src/main/assets/han.txt").readText())

    private fun src(f: File) = object : ByteSource {
        override val size = f.length()
        override fun read(pos: Long, len: Int): ByteArray = java.io.RandomAccessFile(f, "r").use {
            it.seek(pos); val b = ByteArray(minOf(len.toLong(), maxOf(0, size - pos)).toInt()); it.readFully(b); b
        }
    }

    private fun src(b: ByteArray) = object : ByteSource { override val size = b.size.toLong(); override fun read(pos: Long, len: Int) = if (pos >= size) ByteArray(0) else b.copyOfRange(pos.toInt(), minOf(size, pos + len).toInt()) }

    @Test fun whatFilesReallyAre() {
        val mp3 = File("src/test/resources/a.mp3").readBytes()
        assertEquals("mpeg", FileKind.of(src(mp3)).code)
        for ((n, k) in listOf("a.flac" to "flac", "a.ogg" to "ogg", "a.wav" to "wav")) assertEquals(k, FileKind.of(src(File("src/test/resources/$n"))).code)
        assertEquals("empty", FileKind.of(src(ByteArray(0))).code); assertEquals("zeros", FileKind.of(src(ByteArray(9000))).code)
        assertEquals("WMA 格式", FileKind.of(src(byteArrayOf(0x30, 0x26, 0xB2.toByte(), 0x75) + ByteArray(50))).label)
        assertTrue(FileKind.of(src(ByteArray(50) { (it * 7 + 1).toByte() })).code.startsWith("unknown"))
        val tag = 10 + ((mp3[6].toInt() shl 21) or (mp3[7].toInt() shl 14) or (mp3[8].toInt() shl 7) or mp3[9].toInt())
        val padded = mp3.copyOf(tag) + ByteArray(70_000) + mp3.copyOfRange(tag, mp3.size)
        assertEquals(tag + 70_000L, FileKind.mpegStart(src(padded)))
        val riff = "RIFF".toByteArray() + ByteArray(66) + mp3.copyOfRange(tag, mp3.size)   // an MP3 in a WAV header
        assertEquals("wav", FileKind.of(src(riff)).code); assertEquals(70L, FileKind.mpegStart(src(riff)))
        assertEquals(-1L, FileKind.mpegStart(src(File("src/test/resources/a.wav"))))
        assertEquals(-1L, FileKind.mpegStart(src(java.util.Random(1).let { r -> ByteArray(500_000).also(r::nextBytes) })))
    }

    @Test fun tagsOfEveryFormat() {
        // made by tools/make_test_audio.py: 3 seconds each, same tags and cover
        for (name in listOf("a.mp3", "a.flac", "a.m4a", "a.ogg", "a.opus", "a.wav")) {
            val f = File("src/test/resources/$name")
            val t = TagReader(src(f), full = true).read()
            assertEquals(name, "晴天測試", t.title)
            assertEquals(name, "示範歌手", t.artist)
            assertEquals(name, "示範專輯", t.album)
            assertEquals(name, "Jazz", t.genre)
            assertEquals(name, 2019, t.year)
            assertEquals(name, 7, t.track)
            assertEquals(name, 3000.0, t.durationMs.toDouble(), 120.0)
            if (name != "a.wav") {
                assertTrue(name, t.picture!!.size > 100 && t.picture!![0] == 0xFF.toByte() && t.picture!![1] == 0xD8.toByte())
                assertTrue(name, t.lyrics.contains("第一句"))
            }
            val quick = TagReader(src(f)).read()
            assertNull(quick.picture); assertEquals(name != "a.wav", quick.hasPicture)
        }
    }

    @Test fun oldChineseEncodings() {
        assertEquals("周杰倫的歌", Charsets2.decode("周杰倫的歌".toByteArray(Charset.forName("Big5"))))
        assertEquals("周杰伦的歌", Charsets2.decode("周杰伦的歌".toByteArray(Charset.forName("GBK"))))
        assertEquals("Café del Mar", Charsets2.decode("Café del Mar".toByteArray(Charsets.ISO_8859_1)))
        assertEquals("中文", Charsets2.decode("中文".toByteArray()))
    }

    @Test fun search() {
        val k = Han.key("晴天", "周杰倫", "葉惠美")
        for (q in listOf("晴天", "zjl", "ZJL", "ㄓㄐㄌ", "周杰伦", "杰倫", "周杰倫 晴", "qt")) assertTrue(q, Han.matches(k, q))
        for (q in listOf("", " ", "雨天", "zjx")) assertFalse(q, Han.matches(k, q))
        assertTrue(Han.matches(Han.key("Blue Train", "John Coltrane"), "train john"))
    }

    @Test fun lyrics() {
        val l = Lyrics.parse("[ti:x]\n[offset:500]\n[00:10.50][01:00.5]副歌\n[00:02]第一句\n")
        assertEquals(listOf(1500L to "第一句", 10000L to "副歌", 60000L to "副歌"), l.map { it.ms to it.text })
        assertEquals(-1, Lyrics.at(l, 0)); assertEquals(1, Lyrics.at(l, 59_999)); assertEquals(2, Lyrics.at(l, 999_999))
        assertEquals(listOf(-1L, -1L), Lyrics.parse("[ar:a]\n一\n\n二").map { it.ms })
    }

    @Test fun genres() {
        assertEquals("Rock", TagReader.genreName("(17)")); assertEquals("Rock", TagReader.genreName("17"))
        assertEquals("華語流行", TagReader.genreName("華語流行"))
    }
}
