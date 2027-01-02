package com.mina.sammymusic

import com.mina.sammymusic.data.Library
import com.mina.sammymusic.data.Source
import com.mina.sammymusic.data.Track
import com.mina.sammymusic.smb.Media
import org.junit.Assert.*
import org.junit.Test

class BigLibraryTest {
    private fun entry(title: String, artist: String, album: String, no: Int, added: Long, genre: String = "", year: Int = 0) =
        Library.Entry(Track("smb://a/$artist/$album/$title.mp3", Source.NAS, title, artist, album, genre, year, no), 1, 1, true, added)

    @Test fun numbersSortAsNumbers() {
        val want = listOf("", "01 a", "1 b", "2", "010", "Ep2", "ep10", "ep10b", "海1", "海02", "海11")
        assertEquals(want, want.shuffled(java.util.Random(3)).sortedWith(Media.naturalOrder))
        assertEquals(0, Media.naturalOrder.compare("ABC 007", "abc 7"))
    }

    @Test fun groups() {
        val s = Library.Shelves(listOf(entry("b10", "甲", "一", 0, 5, "Jazz", 1994), entry("b9", "甲", "一", 0, 9, "爵士", 1999), entry("x", "乙", "二", 1, 7), entry("y", "丙", "二", 2, 1), entry("z", "", "", 0, 99)))
        assertEquals(listOf("一", "二"), s.recent.map { it.name })
        assertEquals(listOf("b9", "b10"), s.recent[0].tracks.map { it.title })
        assertEquals(listOf("甲", "合輯"), s.recent.map { it.sub })
        assertEquals(2, s.genres.first { it.name == "爵士" }.tracks.size)
        assertTrue(s.years.any { it.name == "1990 年代" && it.tracks.size == 2 }); assertTrue(s.albums.any { it.name == Library.UNKNOWN_ALBUM }); assertEquals(4, s.artists.size)
    }

    /** Mina's box stood still for minutes sorting a large library. */
    @Test(timeout = 5000) fun thirtyThousandSongs() {
        val r = java.util.Random(1)
        val s = Library.Shelves(List(30_000) { entry("Track ${r.nextInt(5000)} 歌", "歌手 ${it / 100}", "專輯 ${it / 12}", 0, it.toLong(), "g${it % 40}", 1970 + it % 50) })
        assertEquals(20, s.recent.size); assertEquals(2500, s.albums.size); assertEquals(300, s.artists.size); assertEquals(40, s.genres.size); assertEquals(5, s.years.size)
    }
}
