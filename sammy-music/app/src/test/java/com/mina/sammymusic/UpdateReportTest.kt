package com.mina.sammymusic

import com.mina.sammymusic.report.Ledger
import com.mina.sammymusic.report.Outbox
import com.mina.sammymusic.report.Reporter
import com.mina.sammymusic.report.Upload
import com.mina.sammymusic.update.Updater
import org.junit.Assert.*
import org.junit.Test
import java.nio.file.Files

class UpdateReportTest {
    private fun rel(tag: String, apk: String, draft: Boolean = false) =
        """{"tag_name":"$tag","draft":$draft,"prerelease":true,"body":"- x\r\n","assets":[{"name":"n.txt","browser_download_url":"n","size":1},{"name":"$apk","browser_download_url":"https://e/$apk","size":9}]}"""

    @Test fun onlyThisAppsReleases() {
        val r = Updater.parse("[" + listOf(rel("V1.9.0", "SammyPlayer-v1.9.0.apk"), rel("music-v1.2.0", "SammyMusic-v1.2.0.apk"),
            rel("Music-V1.10.0", "SammyMusic-v1.10.0.APK"), rel("music-v2.0.0", "SammyMusic-v2.0.0.apk", draft = true)).joinToString() + "]")!!
        assertEquals("1.10.0", r.version); assertEquals("https://e/SammyMusic-v1.10.0.APK", r.apkUrl); assertEquals("- x", r.notes)
        assertNull(Updater.parse("[" + rel("V1.9.0", "SammyPlayer-v1.9.0.apk") + "]"))
        assertNull("the other app's APK is never taken", Updater.parse("[" + rel("music-v3", "SammyPlayer.apk") + "]")!!.apkUrl)
        assertTrue(Updater.compareVersions("1.10.0", "1.9.3") > 0); assertEquals(0, Updater.compareVersions("1.1", "1.1.0"))
    }

    @Test fun repeatsAreOnlyCounted() {
        var saved = "{}"; val l = Ledger({ saved }, { saved = it }); val h = 3_600_000L; val t = 1_800_000_000_000L
        assertTrue(l.allow("a", t)); assertFalse(l.allow("a", t + h)); assertTrue(l.allow("a", t + 6 * h))
        for (i in 1..30) l.allow("x$i", t + 6 * h)
        assertFalse("no more than 20 a day", l.allow("new", t + 7 * h)); assertTrue(l.allow("new", t + 40 * h))
        l.count("E301", "one", t); l.count("E301", "one", t + h); l.count("E301", "two", t + h)
        assertNull(l.digest(t + 23 * h)); assertEquals("E301 × 3\n  - one\n  - two", l.digest(t + 24 * h)); assertNull(l.digest(t + 90 * h))
    }

    @Test fun outboxKeepsTheNewest() {
        var t = 1_800_000_000_000L; val b = Outbox(Files.createTempDirectory("r").toFile()) { t }
        repeat(35) { t += 1000; b.add("E101", "1.1.0", "n$it") }
        assertEquals(30, b.files().size); assertEquals("n34", b.files().last().readText())
        b.setAside(b.files().first()); assertEquals(29, b.files().size)
    }

    @Test fun whatGitHubAnswers() {
        assertEquals(Upload.Result.DONE, Upload.judge(201) { false }); assertEquals(Upload.Result.DONE, Upload.judge(422) { true })
        assertEquals(Upload.Result.REFUSED, Upload.judge(422) { false }); assertEquals(Upload.Result.RETRY, Upload.judge(401) { false }); assertEquals(Upload.Result.RETRY, Upload.judge(502) { false })
        val c = """{"verbose":{"E301":"2027-01-10"}}"""
        assertTrue(Upload.asks(c, "E301", "2027-01-10")); assertFalse(Upload.asks(c, "E301", "2027-01-11")); assertFalse(Upload.asks(c, "E501", "2027-01-01")); assertFalse(Upload.asks("{}", "E301", "2027-01-01"))
    }

    @Test fun nothingPrivate() {
        val s = Reporter.scrub("open smb://ab12/music/周杰倫/01 晴天.flac\nlogin mina s3cret at 192.168.1.5 token=abc", listOf("s3cret", "mina", "192.168.1.5", ""))
        for (x in listOf("周杰倫", "晴天", "s3cret", "mina", "192.168", "abc")) assertFalse(x, x in s)
        assertTrue(".flac" in s)
    }
}
