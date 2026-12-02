package com.mina.sammyplayer.smb

import com.hierynomus.msdtyp.AccessMask
import com.hierynomus.msfscc.FileAttributes
import com.hierynomus.mssmb2.SMB2CreateDisposition
import com.hierynomus.mssmb2.SMB2ShareAccess
import com.hierynomus.security.bc.BCSecurityProvider
import com.hierynomus.smbj.SMBClient
import com.hierynomus.smbj.SmbConfig
import com.hierynomus.smbj.auth.AuthenticationContext
import com.hierynomus.smbj.connection.Connection
import com.hierynomus.smbj.session.Session
import com.hierynomus.smbj.share.DiskShare
import com.hierynomus.smbj.share.File
import com.mina.sammyplayer.data.Server
import com.mina.sammyplayer.data.SmbEntry
import com.rapid7.client.dcerpc.mssrvs.ServerService
import com.rapid7.client.dcerpc.transport.SMBTransportFactories
import java.io.IOException
import java.util.EnumSet
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

object Media {
    val VIDEO = setOf(
        "mp4", "m4v", "mkv", "mov", "avi", "wmv", "flv", "f4v", "webm", "ts", "m2ts", "mts", "tp", "trp",
        "mpg", "mpeg", "mpe", "m1v", "m2v", "vob", "3gp", "3g2", "ogv", "ogm", "rm", "rmvb", "asf", "divx",
        "xvid", "dv", "mxf", "nut", "y4m", "dat", "evo", "wtv", "hevc", "h264", "h265", "264", "265", "amv",
    )
    val SUBS = setOf("srt", "ass", "ssa", "sub", "vtt", "smi", "sami", "idx", "sup", "usf", "jss", "psb", "rt", "txt")
    val AUDIO_EXT = setOf("mka", "ac3", "dts", "eac3", "aac", "flac", "mp3")

    fun ext(name: String) = name.substringAfterLast('.', "").lowercase()
    fun isVideo(name: String) = ext(name) in VIDEO
    fun isSub(name: String) = ext(name) in SUBS && ext(name) != "txt"
    fun baseName(name: String) = name.substringBeforeLast('.')

    /** natural sort: "ep2" < "ep10" */
    val naturalOrder = Comparator<String> { a, b ->
        val ra = Regex("\\d+|\\D+").findAll(a.lowercase()).map { it.value }.toList()
        val rb = Regex("\\d+|\\D+").findAll(b.lowercase()).map { it.value }.toList()
        for (i in 0 until minOf(ra.size, rb.size)) {
            val x = ra[i]; val y = rb[i]
            val c = if (x[0].isDigit() && y[0].isDigit()) {
                val bx = x.trimStart('0').ifEmpty { "0" }; val by = y.trimStart('0').ifEmpty { "0" }
                if (bx.length != by.length) bx.length - by.length else bx.compareTo(by)
            } else x.compareTo(y)
            if (c != 0) return@Comparator c
        }
        ra.size - rb.size
    }
}

class SmbManager(private val lookup: (String) -> Server?) {
    private val client = SMBClient(
        SmbConfig.builder()
            .withSecurityProvider(BCSecurityProvider())
            .withTimeout(30, TimeUnit.SECONDS)
            .withSoTimeout(60, TimeUnit.SECONDS)
            .withReadBufferSize(1 shl 20)
            .withMultiProtocolNegotiate(true)
            .withDfsEnabled(false)
            .build()
    )

    private class Conn(val connection: Connection, val session: Session) {
        val shares = ConcurrentHashMap<String, DiskShare>()
    }

    private val conns = ConcurrentHashMap<String, Conn>()

    private fun auth(s: Server): AuthenticationContext =
        if (s.user.isBlank()) AuthenticationContext.guest()
        else AuthenticationContext(s.user, s.pass.toCharArray(), s.domain.ifBlank { null })

    @Synchronized
    private fun conn(s: Server, fresh: Boolean = false): Conn {
        val old = conns[s.id]
        if (!fresh && old != null && old.connection.isConnected) return old
        try { old?.connection?.close(true) } catch (_: Exception) {}
        val host = s.host.trim().removePrefix("smb://").removePrefix("\\\\").trimEnd('/')
        val (h, port) = if (host.contains(':') && host.count { it == ':' } == 1)
            host.substringBefore(':') to (host.substringAfter(':').toIntOrNull() ?: 445) else host to 445
        val c = client.connect(h, port)
        val sess = try { c.authenticate(auth(s)) } catch (e: Exception) {
            c.close(true); throw IOException("登入失敗：請確認帳號密碼" + (e.message?.substringBefore(":")?.let { "（$it）" } ?: ""), e)
        }
        return Conn(c, sess).also { conns[s.id] = it }
    }

    private fun share(s: Server, name: String, fresh: Boolean = false): DiskShare {
        val c = conn(s, fresh)
        c.shares[name]?.let { if (it.isConnected) return it }
        val sh = c.session.connectShare(name) as? DiskShare ?: throw IOException("「$name」不是檔案共用資料夾")
        c.shares[name] = sh
        return sh
    }

    private fun <T> retry(block: (fresh: Boolean) -> T): T = try { block(false) } catch (e: Exception) {
        if (e.message?.startsWith("登入失敗") == true) throw e
        block(true)
    }

    fun server(id: String) = lookup(id) ?: throw IOException("找不到這台 NAS 的設定")

    /** Lists disk shares on the server. */
    fun listShares(s: Server): List<SmbEntry> = retry { fresh ->
        val c = conn(s, fresh)
        val transport = SMBTransportFactories.SRVSVC.getTransport(c.session)
        ServerService(transport).shares1
            .filter { (it.type and 0xFFFF) == 0 && !it.netName.endsWith("$") }
            .map { SmbEntry(it.netName, it.netName, true, 0, isShare = true) }
            .sortedWith(compareBy(Media.naturalOrder) { it.name })
    }

    /** path: "share" or "share/dir/sub" */
    fun list(s: Server, path: String): List<SmbEntry> = retry { fresh ->
        val shareName = path.substringBefore('/')
        val inner = path.substringAfter('/', "").replace('/', '\\')
        share(s, shareName, fresh).list(inner)
            .filter { it.fileName != "." && it.fileName != ".." && !it.fileName.startsWith(".") &&
                (it.fileAttributes and FileAttributes.FILE_ATTRIBUTE_HIDDEN.value) == 0L }
            .map {
                val dir = (it.fileAttributes and FileAttributes.FILE_ATTRIBUTE_DIRECTORY.value) != 0L
                SmbEntry(it.fileName, "$path/${it.fileName}", dir, it.endOfFile)
            }
    }

    fun openFile(s: Server, path: String): File = retry { fresh ->
        val shareName = path.substringBefore('/')
        val inner = path.substringAfter('/', "").replace('/', '\\')
        share(s, shareName, fresh).openFile(
            inner, EnumSet.of(AccessMask.GENERIC_READ), null, SMB2ShareAccess.ALL,
            SMB2CreateDisposition.FILE_OPEN, null,
        )
    }

    /** Quick connection test; returns share names. */
    fun test(s: Server): List<String> {
        conns.remove(s.id)?.let { try { it.connection.close(true) } catch (_: Exception) {} }
        val c = conn(s, true)
        return try {
            if (s.share.isNotBlank()) { share(s, s.share.trim('/').substringBefore('/')); listOf(s.share) }
            else listShares(s).map { it.name }
        } finally { if (s.id.startsWith("test")) { conns.remove(s.id); try { c.connection.close(true) } catch (_: Exception) {} } }
    }

    fun forget(id: String) { conns.remove(id)?.let { try { it.connection.close(true) } catch (_: Exception) {} } }
}
