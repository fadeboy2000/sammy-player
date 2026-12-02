package com.mina.sammyplayer

import com.mina.sammyplayer.subs.OpenSubtitles
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * Talks to the real OpenSubtitles API; skipped unless OS_LIVE is set. Never prints secrets.
 * Note: from cloud machines the API refuses every uncached request (403), so only a cached
 * search (the CDN serves "languages=en&query=the+matrix") can be exercised there.
 */
class OpenSubtitlesLiveTest {
    @Test fun searchParsesRealResponse() {
        assumeTrue(System.getenv("OS_LIVE") != null)
        val os = OpenSubtitles(System.getenv("OS_API_KEY") ?: "x", "", "")
        val res = os.search("The Matrix", null, "en")
        println("results=${res.size}")
        res.take(5).forEach { println("  [${it.language}] ${it.release.take(60)} dl=${it.downloads} id=${it.fileId} file=${it.fileName.take(40)}") }
        assertTrue(res.isNotEmpty())
        assertTrue(res.all { it.fileId > 0 && it.language == "en" })
    }
}
