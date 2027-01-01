package com.mina.sammymusic

import com.mina.sammymusic.data.Library
import com.mina.sammymusic.data.Track
import com.mina.sammymusic.net.Audius
import com.mina.sammymusic.net.Radio
import org.junit.Assert.*
import org.junit.Test

class OnlineTest {
    @Test fun audius() {
        val l = Audius.parse("""{"data":[
          {"id":"D7KyD","title":"Song","genre":"Jazz","duration":200,"is_streamable":true,"release_date":"2023-01-02T00:00:00Z","user":{"name":"Someone"},"artwork":{"150x150":"s","480x480":"m"}},
          {"id":"x","title":"Paid","duration":2,"is_stream_gated":true,"user":{"name":"n"},"artwork":null},
          {"id":"y","title":"Bare","duration":2,"genre":null,"user":{"name":"n"},"artwork":null}]}""")
        assertEquals(listOf("Song", "Bare"), l.map { it.title })
        assertEquals("爵士", l[0].genre); assertEquals(2023, l[0].year); assertEquals(200_000, l[0].durationMs); assertEquals("m", l[0].art)
        assertTrue(l[0].uri.contains("/tracks/D7KyD/stream")); assertEquals("", l[1].genre)
    }

    @Test fun radio() {
        val l = Radio.parse("""[{"name":" ICRT ","url":"http://a/x.pls","url_resolved":"http://a/x","countrycode":"TW","bitrate":128,"tags":"pop,news","favicon":""},
          {"name":"ICRT","url_resolved":"http://a/y","url":""},{"name":"none","url":"","url_resolved":""}]""")
        assertEquals(1, l.size); assertEquals("http://a/x", l[0].uri); assertEquals("台灣・128 kbps", l[0].artist); assertTrue(l[0].live)
    }

    @Test fun guessFromPath() {
        val a = Library.guess("u", "music/流行/周杰倫/葉惠美/03 - 晴天.flac", "music/流行")
        assertEquals(listOf("周杰倫", "葉惠美", "晴天"), listOf(a.artist, a.album, a.title)); assertEquals(3, a.trackNo)
        val b = Library.guess("u", "music/陳綺貞 - 旅行的意義.mp3", "music")
        assertEquals(listOf("陳綺貞", "", "旅行的意義"), listOf(b.artist, b.album, b.title))
    }

    @Test fun genreLabels() = assertEquals(listOf("爵士", "爵士", "嘻哈饒舌", "未分類"), listOf("Jazz", "爵士", "hip-hop", "").map(Library::genreLabel))

    @Test fun smbAddress() = assertEquals("ab12" to "music/a b/c#1.mp3", Track.parseSmb(Track.smbUri("ab12", "music/a b/c#1.mp3")))
}
