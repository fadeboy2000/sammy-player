package com.mina.sammyplayer.smb

import com.hierynomus.msdtyp.AccessMask
import com.hierynomus.mserref.NtStatus
import com.hierynomus.msfscc.FileAttributes
import com.hierynomus.mssmb2.SMB2CreateDisposition
import com.hierynomus.mssmb2.SMB2ShareAccess
import com.hierynomus.mssmb2.SMBApiException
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
import com.mina.sammyplayer.data.SubPref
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
    fun isPlaylist(name: String) = ext(name) in setOf("m3u", "m3u8")
    fun isSub(name: String) = ext(name) in SUBS && ext(name) != "txt"
    fun baseName(name: String) = name.substringBeforeLast('.')

    private val DIGITS = Regex("\\d+")
    private val CRC_TAG = Regex("\\[[0-9A-Fa-f]{8}]")   // "[5F3A2B91]" in anime release names
    private fun numbers(s: String) = DIGITS.findAll(s).map { it.value.trimStart('0').ifEmpty { "0" } }.toList()

    /**
     * The file in [subs] that is to [video] what [pickedSub] was to [pickedVideo], e.g. "Show 03.cht.srt" picked
     * for "Show 03.mkv" gives "Show 04.cht.srt" for "Show 04.mkv"; null when there is none.
     */
    fun matchingSub(pickedSub: String, pickedVideo: String, video: String, subs: List<String>): String? {
        if (video.equals(pickedVideo, ignoreCase = true)) return subs.firstOrNull { it.equals(pickedSub, ignoreCase = true) }
        val b0 = baseName(pickedVideo); val b1 = baseName(video)
        // named after the video plus an ending ("<video>.cht.ass"): the other video's name with the same ending
        if (pickedSub.startsWith(b0, ignoreCase = true)) {
            val want = b1 + pickedSub.substring(b0.length)
            subs.firstOrNull { it.equals(want, ignoreCase = true) }?.let { return it }
        }
        // otherwise the numbers that differ between the two video names (the episode) differ the same way
        // between the two subtitle names, and the rest of the name is the same
        val n0 = numbers(CRC_TAG.replace(b0, "")); val n1 = numbers(CRC_TAG.replace(b1, ""))
        if (n0.size != n1.size) return null
        val change = HashMap<String, String>()
        for (i in n0.indices) if (n0[i] != n1[i] && change.put(n0[i], n1[i]).let { it != null && it != n1[i] }) return null
        if (change.isEmpty()) return null
        val shape = DIGITS.replace(pickedSub, "#").lowercase()
        val p = numbers(pickedSub)
        return subs.filter { DIGITS.replace(it, "#").lowercase() == shape }.mapNotNull { c ->
            val q = numbers(c)
            var diff = 0
            for (j in p.indices) if (p[j] != q[j]) { if (change[p[j]] != q[j]) return@mapNotNull null; diff++ }
            if (diff == 0) null else c to diff
        }.minByOrNull { it.second }?.first
    }

    /** Subtitle files named after [video] ("Ep 01.mkv": "Ep 01.srt", "Ep 01.zh-tw.srt", "Ep 01_chs.ass"), the best first. */
    fun namedSubs(video: String, subs: List<String>): List<String> {
        val base = baseName(video).lowercase()
        return subs.filter { baseName(it).lowercase().let { b -> b == base || b.startsWith("$base.") || b.startsWith("${base}_") || b.startsWith("$base ") } }
            .sortedByDescending { subScore(it.substring(base.length)) }
    }

    /** Traditional Chinese first, then other Chinese, then styled (.ass) files. */
    fun subScore(n: String): Int {
        val l = n.lowercase()
        return when {
            Regex("cht|tc|big5|zh-tw|zh_tw|繁|trad").containsMatchIn(l) -> 5
            Regex("chs|sc|gb|zh-cn|zh_cn|簡|简|chi|zho|zh|chinese|中").containsMatchIn(l) -> 4
            Regex("\\.ass$|\\.ssa$").containsMatchIn(l) -> 2
            else -> 1
        }
    }

    /** The subtitle a video starts with; [file] is the subtitle file in its folder that [pref] means, if any. */
    data class SubStart(val pref: SubPref?, val file: String?, val named: Boolean)

    /**
     * The subtitle picked by hand for this very file ([own]); else, until one is picked, a subtitle file named
     * after the video (the folder's kind of file when it has several); else the folder's choice ([folder]).
     */
    fun startSub(own: SubPref?, folder: SubPref?, video: String, subs: List<String>): SubStart {
        fun fileOf(p: SubPref?) = if (p?.kind == SubPref.FILE && p.file != null && p.video != null) matchingSub(p.file, p.video, video, subs) else null
        if (own != null) return SubStart(own, fileOf(own), false)
        val named = namedSubs(video, subs)
        if (named.isNotEmpty()) {
            val f = fileOf(folder)?.takeIf { it in named } ?: named.first()
            return SubStart(SubPref(SubPref.FILE, file = f, video = video), f, true)
        }
        return SubStart(folder, fileOf(folder), false)
    }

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
            .withTransactTimeout(30, TimeUnit.SECONDS)   // listing, opening files
            .withWriteTimeout(60, TimeUnit.SECONDS)
            // A NAS whose disks are asleep answers the first read only after spinning them up.
            .withReadTimeout(120, TimeUnit.SECONDS)
            // The socket timeout must outlast a read: when it fires, smbj drops the whole connection.
            .withSoTimeout(150, TimeUnit.SECONDS)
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

    /** Runs [block]; if the connection itself failed, runs it once more on a new connection. */
    private fun <T> retry(block: (fresh: Boolean) -> T): T = try { block(false) } catch (e: Exception) {
        if (e.message?.startsWith("登入失敗") == true || !isConnectionProblem(e)) throw e
        block(true)
    }

    /**
     * A missing file or a permission error is not fixed by reconnecting, and reconnecting closes the
     * connection that other videos may be streaming from, so only connection failures count.
     */
    private fun isConnectionProblem(e: Throwable): Boolean {
        var t: Throwable? = e
        while (t != null) {
            if (t is SMBApiException) return t.status in DEAD_LINK
            t = t.cause
        }
        return true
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

    private companion object {
        val DEAD_LINK = setOf(
            NtStatus.STATUS_NETWORK_NAME_DELETED, NtStatus.STATUS_USER_SESSION_DELETED, NtStatus.STATUS_NETWORK_SESSION_EXPIRED,
            NtStatus.STATUS_CONNECTION_DISCONNECTED, NtStatus.STATUS_FILE_CLOSED, NtStatus.STATUS_IO_TIMEOUT,
        )
    }
}
