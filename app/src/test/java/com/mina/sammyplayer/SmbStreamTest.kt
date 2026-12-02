package com.mina.sammyplayer

import com.mina.sammyplayer.data.Server
import com.mina.sammyplayer.smb.Media
import com.mina.sammyplayer.smb.SmbManager
import com.mina.sammyplayer.smb.StreamServer
import com.mina.sammyplayer.subs.OpenSubtitles
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/** Integration test against a local Samba server (skipped when SAMMY_SMB_TEST is not set). */
class SmbStreamTest {
    private val srv = Server("t1", "test", "127.0.0.1", "", "mina", "secret pw", "")

    @Test fun naturalSort() {
        val l = listOf("第 10 集.mkv", "第 2 集.mkv", "第 1 集.mkv").sortedWith(Media.naturalOrder)
        assertEquals(listOf("第 1 集.mkv", "第 2 集.mkv", "第 10 集.mkv"), l)
        assertEquals("Some Movie 2019", OpenSubtitles.cleanQuery("Some.Movie.2019.1080p.BluRay.x264.mkv"))
    }

    @Test fun missingFileFailsCleanly() {
        assumeTrue(System.getenv("SAMMY_SMB_TEST") != null)
        val smb = SmbManager { if (it == srv.id) srv else null }
        val stream = StreamServer(smb); stream.start()
        val t0 = System.currentTimeMillis()
        val path = "影片/動畫/沒有這集.mkv"
        val c = URL(stream.url(srv.id, path)).openConnection() as HttpURLConnection
        assertEquals(503, c.responseCode)
        assertTrue(stream.lastFailure(srv.id, path) >= t0)
        assertEquals(0L, stream.lastFailure(srv.id, "影片/動畫/第 1 集.mkv"))
        assertEquals(0L, stream.stalledMs())
    }

    @Test fun smbAndStream() {
        assumeTrue(System.getenv("SAMMY_SMB_TEST") != null)
        val smb = SmbManager { if (it == srv.id) srv else null }
        val shares = smb.listShares(srv).map { it.name }
        println("shares=$shares")
        assertTrue("影片" in shares)
        val files = smb.list(srv, "影片/動畫").map { it.name }.sortedWith(Media.naturalOrder)
        println("files=$files")
        assertEquals(listOf("第 1 集.mkv", "第 1 集.zh-tw.srt", "第 10 集.mkv", "第 2 集.mkv").sorted(), files.sorted())

        val stream = StreamServer(smb); stream.start()
        val url = stream.url(srv.id, "影片/動畫/第 1 集.mkv")
        println("url=$url")
        val local = File("/srv/nas/影片/動畫/第 1 集.mkv").readBytes()
        // full GET
        val full = (URL(url).openConnection() as HttpURLConnection).inputStream.use { it.readBytes() }
        assertArrayEquals(local, full)
        // range GET
        val c = URL(url).openConnection() as HttpURLConnection
        c.setRequestProperty("Range", "bytes=1000-1999")
        assertEquals(206, c.responseCode)
        assertEquals("bytes 1000-1999/${local.size}", c.getHeaderField("Content-Range"))
        assertArrayEquals(local.copyOfRange(1000, 2000), c.inputStream.use { it.readBytes() })
        // open-ended range
        val c2 = URL(url).openConnection() as HttpURLConnection
        c2.setRequestProperty("Range", "bytes=${local.size - 500}-")
        assertArrayEquals(local.copyOfRange(local.size - 500, local.size), c2.inputStream.use { it.readBytes() })
        // movie hash
        val h = smb.openFile(srv, "影片/動畫/第 1 集.mkv").use { OpenSubtitles.hash(it, it.fileInformation.standardInformation.endOfFile) }
        println("hash=$h")
        // let ffprobe read it over HTTP (with seeking) like a player would
        if (System.getenv("SAMMY_FFPROBE") != null) {
            val p = ProcessBuilder("ffmpeg", "-v", "error", "-ss", "12", "-i", url, "-t", "3", "-f", "null", "-").redirectErrorStream(true).start()
            val out = p.inputStream.bufferedReader().readText()
            assertEquals("ffmpeg output: $out", 0, p.waitFor())
            val sub = stream.url(srv.id, "影片/動畫/第 1 集.zh-tw.srt")
            val txt = URL(sub).readText()
            assertTrue(txt.contains("測試字幕"))
        }
        // wrong password gives a clear error
        val bad = srv.copy(id = "t2", pass = "nope")
        val err = runCatching { SmbManager { bad }.listShares(bad) }.exceptionOrNull()
        println("bad pw -> ${err?.message}")
        assertTrue(err?.message?.contains("登入失敗") == true)
    }
}
