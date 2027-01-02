package com.mina.sammyplayer.smb

import java.net.URLDecoder
import java.net.URLEncoder
import android.util.Log
import java.io.BufferedOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong
import com.mina.sammyplayer.subs.MkvSubs
import com.hierynomus.smbj.share.File

/**
 * Tiny HTTP server on 127.0.0.1 that streams SMB files to the player with Range support.
 * URL: http://127.0.0.1:PORT/f/{serverId}/{encoded path}
 */
class StreamServer(private val smb: SmbManager) {
    private lateinit var socket: ServerSocket
    private val pool = Executors.newCachedThreadPool()
    val port get() = socket.localPort

    fun start() {
        socket = ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"))
        Thread({
            while (!socket.isClosed) {
                try { val s = socket.accept(); pool.execute { handle(s) } } catch (e: Exception) { if (socket.isClosed) break }
            }
        }, "stream-accept").apply { isDaemon = true }.start()
    }

    fun url(serverId: String, path: String): String =
        "http://127.0.0.1:$port/f/$serverId/" + path.split('/').joinToString("/") { URLEncoder.encode(it, "UTF-8").replace("+", "%20") }

    private fun readLine(ins: InputStream): String? {
        val sb = StringBuilder()
        while (true) {
            val c = ins.read()
            if (c < 0) return if (sb.isEmpty()) null else sb.toString()
            if (c == '\n'.code) return sb.toString().trimEnd('\r')
            sb.append(c.toChar())
        }
    }

    /** SMB calls in progress, by request: when each started. */
    private val pending = ConcurrentHashMap<Long, Long>()
    private val requestIds = AtomicLong()
    /** When streaming a file last failed because the NAS did not deliver it, by "serverId/path". */
    private val failures = ConcurrentHashMap<String, Long>()

    /** How long the oldest SMB call in progress has been waiting (0 when none is), e.g. for a NAS waking up. */
    fun stalledMs(): Long {
        val now = System.currentTimeMillis()
        return pending.values.maxOfOrNull { now - it } ?: 0L
    }

    /** When the NAS last failed to deliver this file to the player (0 if it never did). */
    fun lastFailure(serverId: String, path: String): Long = failures["$serverId/$path"] ?: 0L

    /** Subtitles found in the Matroska file streamed last, by "serverId/path". */
    @Volatile private var mkv: Pair<String, MkvSubs>? = null

    fun mkvSubs(serverId: String, path: String): MkvSubs? = mkv?.takeIf { it.first == "$serverId/$path" }?.second

    @Synchronized private fun mkvFor(key: String): MkvSubs =
        mkv?.takeIf { it.first == key }?.second ?: MkvSubs().also { mkv = key to it }

    /** An SMB call failed; kept apart from SocketException, which means the player hung up. */
    private class NasException(cause: Throwable) : IOException(cause.message, cause)

    private inline fun <T> nas(id: Long, block: () -> T): T {
        pending[id] = System.currentTimeMillis()
        try { return block() } catch (e: Exception) { throw NasException(e) } finally { pending.remove(id) }
    }

    private fun handle(sock: Socket) {
        val id = requestIds.incrementAndGet()
        var file: File? = null
        var headerSent = false
        var key: String? = null
        sock.use { s ->
            try {
                s.tcpNoDelay = true
                val ins = s.getInputStream()
                val out = BufferedOutputStream(s.getOutputStream(), 256 * 1024)
                val req = readLine(ins) ?: return
                val headers = HashMap<String, String>()
                while (true) {
                    val l = readLine(ins) ?: break
                    if (l.isEmpty()) break
                    val i = l.indexOf(':'); if (i > 0) headers[l.substring(0, i).trim().lowercase()] = l.substring(i + 1).trim()
                }
                val parts = req.split(' ')
                if (parts.size < 2) return
                val method = parts[0]
                val rawPath = parts[1].substringBefore('?')
                if (!rawPath.startsWith("/f/")) { out.write("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\n\r\n".toByteArray()); out.flush(); return }
                val rest = rawPath.removePrefix("/f/")
                val serverId = rest.substringBefore('/')
                val path = rest.substringAfter('/').split('/').joinToString("/") { URLDecoder.decode(it.replace("+", "%2B"), "UTF-8") }
                key = "$serverId/$path"
                val server = smb.server(serverId)
                var f = nas(id) { smb.openFile(server, path) }
                file = f
                val size = nas(id) { f.fileInformation.standardInformation.endOfFile }
                var start = 0L; var end = size - 1; var partial = false
                headers["range"]?.let { r ->
                    val m = Regex("bytes=(\\d*)-(\\d*)").find(r)
                    if (m != null) {
                        val a = m.groupValues[1]; val b = m.groupValues[2]
                        if (a.isNotEmpty()) { start = a.toLong(); if (b.isNotEmpty()) end = minOf(b.toLong(), size - 1) }
                        else if (b.isNotEmpty()) { start = maxOf(0, size - b.toLong()) }
                        partial = true
                    }
                }
                if (start >= size && size > 0) {
                    out.write("HTTP/1.1 416 Range Not Satisfiable\r\nContent-Range: bytes */$size\r\nContent-Length: 0\r\n\r\n".toByteArray()); out.flush(); return
                }
                val len = end - start + 1
                val sb = StringBuilder()
                sb.append(if (partial) "HTTP/1.1 206 Partial Content\r\n" else "HTTP/1.1 200 OK\r\n")
                sb.append("Content-Type: ").append(mime(path)).append("\r\n")
                sb.append("Accept-Ranges: bytes\r\n")
                sb.append("Content-Length: ").append(len).append("\r\n")
                if (partial) sb.append("Content-Range: bytes $start-$end/$size\r\n")
                sb.append("Connection: close\r\n\r\n")
                val header = sb.toString().toByteArray()
                if (method == "HEAD") { out.write(header); out.flush(); return }
                val buf = ByteArray(1 shl 20)
                var pos = start; var remaining = len; var reopens = 0
                var scan = if (Media.ext(path) in setOf("mkv", "webm")) mkvFor("$serverId/$path").Scanner(start) else null
                while (remaining > 0) {
                    val want = minOf(buf.size.toLong(), remaining).toInt()
                    val n = try {
                        nas(id) { f.read(buf, pos, 0, want) }
                    } catch (e: NasException) {
                        // The SMB connection dropped or timed out (NAS asleep, Wi-Fi hiccup): open the file
                        // again and carry on from the same spot, so the player does not see a broken stream.
                        if (++reopens > 3) throw e
                        runCatching { Log.w("StreamServer", "read failed at $pos, reopening ($reopens)", e) }
                        runCatching { f.close() }
                        f = nas(id) { smb.openFile(server, path) }
                        file = f
                        continue
                    }
                    if (n <= 0) break
                    // the header goes out with the first data, so a file that cannot be read gets a clean error
                    if (!headerSent) { out.write(header); headerSent = true }
                    try { scan?.feed(buf, n) } catch (e: Exception) { runCatching { Log.w("StreamServer", "mkv subtitles", e) }; scan = null }
                    out.write(buf, 0, n)
                    pos += n; remaining -= n
                }
                if (!headerSent) { out.write(header); headerSent = true }
                out.flush()
            } catch (e: SocketException) {
                // client closed (seek) – normal
            } catch (e: Exception) {
                runCatching { Log.w("StreamServer", "stream error", e) }
                if (e is NasException) key?.let { failures[it] = System.currentTimeMillis() }
                if (!headerSent) {
                    try { s.getOutputStream().write("HTTP/1.1 503 Service Unavailable\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray()) } catch (_: Exception) {}
                }
            } finally {
                runCatching { file?.close() }
                pending.remove(id)
            }
        }
    }

    private fun mime(p: String) = when (Media.ext(p)) {
        "mp4", "m4v" -> "video/mp4"; "mkv" -> "video/x-matroska"; "webm" -> "video/webm"
        "avi" -> "video/x-msvideo"; "mov" -> "video/quicktime"; "ts", "m2ts", "mts" -> "video/mp2t"
        "srt" -> "application/x-subrip"; "ass", "ssa" -> "text/x-ssa"; "vtt" -> "text/vtt"
        else -> "application/octet-stream"
    }
}
