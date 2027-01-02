package com.mina.sammyplayer

import com.mina.sammyplayer.subs.Cue
import com.mina.sammyplayer.subs.CueList
import com.mina.sammyplayer.subs.CueParser
import com.mina.sammyplayer.subs.MkvSubs
import com.mina.sammyplayer.subs.PlayClock
import com.mina.sammyplayer.subs.SubText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.charset.Charset

class CuesTest {
    @Test fun srt() {
        val c = CueParser.parse("\uFEFF1\r\n00:00:01,000 --> 00:00:02,500\r\n第一行\r\nLine two\r\n\r\n2\r\n00:00:03,000 --> 00:00:04,000 X1:0\r\n1984\r\n\r\n3\r\n01:00:05,5 --> 01:00:06,000\r\n\r\n4\r\n01:00:07,000 --> 01:00:08,000\r\nlast")
        assertEquals(listOf(Cue(1000, 2500, "第一行\nLine two"), Cue(3000, 4000, "1984"), Cue(3607000, 3608000, "last")), c)
    }

    @Test fun vtt() {
        val c = CueParser.parse("WEBVTT\n\nNOTE hi\n\nid-1\n00:01.000 --> 00:02.000 align:start\n<c.x>Hi</c>\n\nid-2\n00:03.000 --> 00:04.000\nyo\n")
        assertEquals(listOf("<c.x>Hi</c>", "yo"), c.map { it.raw })
        assertEquals("Hi", SubText.of(c[0].raw).text)
    }

    @Test fun encodings() {
        val s = "你說的是什麼？沒有人會來這裡了"
        assertEquals(s, CueParser.decode(s.toByteArray()))
        assertEquals(s, CueParser.decode(s.toByteArray(Charset.forName("Big5"))))
        val cn = "你说的是什么？没有人会来这里了"
        assertEquals(cn, CueParser.decode(cn.toByteArray(Charset.forName("GBK"))))
        assertEquals(s, CueParser.decode(byteArrayOf(-1, -2) + s.toByteArray(Charsets.UTF_16LE)))
    }

    @Test fun tags() {
        val t = SubText.of("{\\an8}<i>A &amp; B</i> <font color=\"#ff0000\">red</font> 3 < 4")
        assertEquals("A & B red 3 < 4", t.text); assertTrue(t.top)
        assertEquals(listOf("i", "c"), t.spans.map { it.kind.toString() })
        assertEquals("red", t.text.substring(t.spans[1].from, t.spans[1].to)); assertEquals(0xFFFF0000.toInt(), t.spans[1].color)
    }

    @Test fun list() {
        val l = CueList(listOf(Cue(1000, 5000, "a"), Cue(2000, 3000, "b"), Cue(6000, CueList.NO_END, "c")))
        assertEquals(listOf("a", "b"), l.at(2500).map { it.raw }); assertEquals(listOf("a"), l.at(3000).map { it.raw })
        assertEquals(0, l.at(999).size); assertEquals(1, l.at(7000).size); assertEquals(0, l.at(15000).size)
        l.add(Cue(2000, 3000, "b")); assertEquals(3, l.size)
    }

    @Test fun clock() {
        val k = PlayClock(); assertEquals(-1, k.position(5))
        k.report(10_000, 1000, 1f); assertEquals(10_100, k.position(1100))
        k.report(10_310, 1250, 1f); assertEquals(10_260, k.position(1250))      // leans, does not jump
        k.report(60_000, 1500, 1f); assertEquals(60_000, k.position(1500))      // a seek
        assertEquals(61_500, k.position(9000))                                  // no reports: it stops
        k.pause(1600); assertEquals(60_100, k.position(9000))
    }

    private fun file(n: String) = javaClass.classLoader!!.getResourceAsStream(n)!!.readBytes()
    private fun MkvSubs.read(b: ByteArray, from: Int, chunk: Int) {
        val s = Scanner(from.toLong()); val buf = ByteArray(chunk); var p = from
        while (p < b.size) { val n = minOf(chunk, b.size - p); System.arraycopy(b, p, buf, 0, n); s.feed(buf, n); p += n }
    }

    @Test fun mkv() {
        for (chunk in listOf(1, 7, 1000, 1 shl 20)) {
            val m = MkvSubs(); m.read(file("plain.mkv"), 0, chunk)
            assertEquals(3, m.tracks.size)
            assertNull(m.cues(1, 3))                  // styled: VLC's
            assertNull(m.cues(0, 2))                  // VLC sees other tracks than we do
            val a = m.cues(0, 3)!!; assertEquals(40, a.size); assertEquals(40, m.cues(2, 3)!!.size)
            assertEquals(listOf(Cue(15_200, 16_400, "第10句 等我一下\nLine 10")), a.at(15_500)); assertEquals(0, a.at(16_450).size)
        }
        for (n in listOf("zlib.mkv", "ff.mkv")) {
            val m = MkvSubs(); m.read(file(n), 0, 4096)
            assertEquals(n, "第10句 等我一下\nLine 10", m.cues(0, m.tracks.size)!!.at(15_500).single().raw.replace("\r", ""))
            assertEquals(n, 40, m.cues(0, m.tracks.size)!!.size)
        }
    }

    @Test fun mkvFromTheMiddle() {
        val b = file("plain.mkv")
        for (from in listOf(b.size / 2, b.size / 2 + 777, b.size - 20_000)) {
            val m = MkvSubs(); m.read(b.copyOf(12000), 0, 512)     // the headers, then a seek
            m.read(b, from, 900)
            val a = m.cues(0, 3)!!
            assertTrue("$from: ${a.size}", a.size in 2..25)
            assertNotNull(a.at(39 * 1500L + 500).singleOrNull()); assertEquals("第39句 等我一下\nLine 39", a.at(39 * 1500L + 500).single().raw)
            m.read(b, 0, 5000); assertEquals(40, a.size)           // back to the start: each once
        }
    }
}
