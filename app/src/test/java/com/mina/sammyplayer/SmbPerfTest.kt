package com.mina.sammyplayer

import com.mina.sammyplayer.data.Server
import com.mina.sammyplayer.smb.SmbManager
import com.mina.sammyplayer.smb.StreamServer
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

/** Throughput / large-offset checks against the local Samba server (SAMMY_SMB_TEST + SAMMY_PERF). */
class SmbPerfTest {
    private val srv = Server("t1", "test", "127.0.0.1", "", "mina", "secret pw", "")

    private fun mbps(bytes: Long, ms: Long) = "%.1f MB/s".format(bytes / 1048576.0 / (ms / 1000.0))

    @Test fun throughput() {
        assumeTrue(System.getenv("SAMMY_SMB_TEST") != null && System.getenv("SAMMY_PERF") != null)
        val smb = SmbManager { if (it == srv.id) srv else null }
        val path = "影片/perf/real 1080p.mkv"

        // 1) raw smbj reads
        var t = System.currentTimeMillis(); var total = 0L
        smb.openFile(srv, path).use { f ->
            val size = f.fileInformation.standardInformation.endOfFile
            val buf = ByteArray(1 shl 20); var pos = 0L
            while (pos < size) { val n = f.read(buf, pos, 0, buf.size); if (n <= 0) break; pos += n }
            total = pos
        }
        println("smbj direct: $total bytes, ${mbps(total, System.currentTimeMillis() - t)}")

        // 2) through the local HTTP server
        val stream = StreamServer(smb); stream.start()
        val url = stream.url(srv.id, path)
        t = System.currentTimeMillis()
        val n = (URL(url).openConnection() as HttpURLConnection).inputStream.use { ins ->
            val b = ByteArray(65536); var c = 0L; while (true) { val r = ins.read(b); if (r < 0) break; c += r }; c
        }
        println("http full GET: $n bytes, ${mbps(n, System.currentTimeMillis() - t)}")

        // 3) offsets past 4 GB
        val big = stream.url(srv.id, "影片/perf/big sparse.bin")
        val size = 6L shl 30
        val c = URL(big).openConnection() as HttpURLConnection
        c.setRequestProperty("Range", "bytes=${size - 1048576}-")
        assertEquals(206, c.responseCode)
        assertEquals("bytes ${size - 1048576}-${size - 1}/$size", c.getHeaderField("Content-Range"))
        assertEquals(1048576, c.inputStream.use { it.readBytes() }.size)
        println("range past 4GB ok")

        // 4) two streams at once (player reading + seeking to the end for the index)
        t = System.currentTimeMillis()
        val counts = LongArray(2)
        val th = listOf(0, 1).map { i ->
            thread {
                val cc = URL(url).openConnection() as HttpURLConnection
                if (i == 1) cc.setRequestProperty("Range", "bytes=20000000-")
                cc.inputStream.use { ins -> val b = ByteArray(65536); while (true) { val r = ins.read(b); if (r < 0) break; counts[i] += r.toLong() } }
            }
        }
        th.forEach { it.join() }
        println("2 parallel GETs: ${counts.toList()} in ${System.currentTimeMillis() - t} ms")

        // 5) ffmpeg demuxing the whole file through HTTP as fast as it can
        t = System.currentTimeMillis()
        val p = ProcessBuilder("ffmpeg", "-v", "error", "-i", url, "-map", "0", "-c", "copy", "-f", "null", "-").redirectErrorStream(true).start()
        val out = p.inputStream.bufferedReader().readText()
        assertEquals("ffmpeg: $out", 0, p.waitFor())
        println("ffmpeg copy through http: ${System.currentTimeMillis() - t} ms for 40 s of 8 Mbps video")
    }
}
