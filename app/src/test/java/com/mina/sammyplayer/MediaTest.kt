package com.mina.sammyplayer

import com.mina.sammyplayer.data.SubPref
import com.mina.sammyplayer.data.TrackPref
import com.mina.sammyplayer.smb.Media
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaTest {
    @Test fun matchingSubFollowsTheEpisode() {
        val subs = listOf("Show 01.cht.srt", "Show 02.cht.srt", "Show 02.chs.srt", "Show 03.cht.srt", "Show 10.cht.srt")
        assertEquals("Show 02.cht.srt", Media.matchingSub("Show 01.cht.srt", "Show 01.mkv", "Show 02.mkv", subs))
        assertEquals("Show 10.cht.srt", Media.matchingSub("Show 03.cht.srt", "Show 03.mkv", "Show 10.mkv", subs))
        // nothing for this episode
        assertNull(Media.matchingSub("Show 01.cht.srt", "Show 01.mkv", "Show 05.mkv", subs))
        // the same video again
        assertEquals("Show 02.chs.srt", Media.matchingSub("show 02.chs.srt", "Show 02.mkv", "Show 02.mkv", subs))
    }

    @Test fun matchingSubNamedAfterTheVideo() {
        val v3 = "[G] Show - 03 [1080p][5F3A2B91].mkv"; val v4 = "[G] Show - 04 [1080p][0C8D4E17].mkv"
        val subs = listOf("[G] Show - 03 [1080p][5F3A2B91].cht.ass", "[G] Show - 04 [1080p][0C8D4E17].chs.ass", "[G] Show - 04 [1080p][0C8D4E17].cht.ass")
        assertEquals("[G] Show - 04 [1080p][0C8D4E17].cht.ass", Media.matchingSub(subs[0], v3, v4, subs))
        // shorter subtitle names; the CRC tags in the video names are not episode numbers
        val short = listOf("[G] Show - 03.cht.ass", "[G] Show - 04.chs.ass", "[G] Show - 04.cht.ass", "[G] Show - 08.cht.ass")
        assertEquals("[G] Show - 04.cht.ass", Media.matchingSub(short[0], v3, v4, short))
    }

    @Test fun matchingSubChangesOnlyTheEpisodeNumber() {
        val subs = listOf("Show.S01E01.zh.srt", "Show.S02E02.zh.srt", "Show.S01E02.zh.srt")
        assertEquals("Show.S01E02.zh.srt", Media.matchingSub(subs[0], "Show.S01E01.1080p.WEB.mkv", "Show.S01E02.1080p.WEB.mkv", subs))
        assertEquals("第10集.繁中.srt", Media.matchingSub("第09集.繁中.srt", "第9集.mp4", "第10集.mp4", listOf("第09集.繁中.srt", "第10集.繁中.srt")))
        // episode titles in the names
        assertEquals("劇名 - 04.srt", Media.matchingSub("劇名 - 03.srt", "劇名 - 03 - 開始.mkv", "劇名 - 04 - 結束.mkv", listOf("劇名 - 03.srt", "劇名 - 04.srt")))
    }

    @Test fun namedSubsBestFirst() {
        val subs = listOf("Watchmen 01.en.srt", "Watchmen 01.zh-tw.srt", "Watchmen 01.chs.ass", "Watchmen 02.zh-tw.srt", "Watchmen 010.srt")
        // scored on the part after the video's name: "Watchmen" itself contains "tc"
        assertEquals(listOf("Watchmen 01.zh-tw.srt", "Watchmen 01.chs.ass", "Watchmen 01.en.srt"), Media.namedSubs("Watchmen 01.mkv", subs))
        assertEquals(emptyList<String>(), Media.namedSubs("Watchmen 03.mkv", subs))
    }

    private val emb = SubPref(SubPref.EMBEDDED, TrackPref("英文 - [English]", "English", 0))
    private val subs = listOf("劇 第01集.繁中.srt", "劇 第01集.簡中.srt", "劇 第02集.繁中.srt", "劇 第02集.簡中.srt", "劇 第03集.繁中.srt")

    @Test fun namedFileWinsOverTheFolderOnFirstPlay() {
        // the folder says "embedded track" or "no subtitles": a file named after this episode still comes first
        for (folder in listOf(emb, SubPref(SubPref.OFF), null)) {
            val st = Media.startSub(null, folder, "劇 第02集.mkv", subs)
            assertTrue(st.named)
            assertEquals("劇 第02集.繁中.srt", st.file)
            assertEquals(SubPref.FILE, st.pref?.kind)
        }
        // with several named files, the folder's kind of file (簡中 picked in episode 1)
        val picked = SubPref(SubPref.FILE, file = "劇 第01集.簡中.srt", video = "劇 第01集.mkv")
        assertEquals("劇 第02集.簡中.srt", Media.startSub(null, picked, "劇 第02集.mkv", subs).file)
    }

    @Test fun withoutANamedFileTheFolderDecides() {
        val st = Media.startSub(null, emb, "劇 第04集.mkv", subs)
        assertFalse(st.named)
        assertEquals(emb, st.pref)
        assertNull(st.file)
        assertNull(Media.startSub(null, null, "劇 第04集.mkv", subs).pref)
    }

    @Test fun aPickForThisFileWins() {
        // picked by hand while this episode played: kept, even though a named file exists
        val st = Media.startSub(emb, SubPref(SubPref.OFF), "劇 第02集.mkv", subs)
        assertFalse(st.named)
        assertEquals(emb, st.pref)
        val own = SubPref(SubPref.FILE, file = "劇 第02集.簡中.srt", video = "劇 第02集.mkv")
        assertEquals("劇 第02集.簡中.srt", Media.startSub(own, emb, "劇 第02集.mkv", subs).file)
    }
}
