package com.mina.sammyplayer

import com.mina.sammyplayer.smb.Media
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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
}
