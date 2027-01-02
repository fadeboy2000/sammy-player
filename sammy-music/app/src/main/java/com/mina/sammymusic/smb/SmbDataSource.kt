package com.mina.sammymusic.smb

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import com.hierynomus.mssmb2.SMBApiException
import com.hierynomus.smbj.share.File
import com.mina.sammymusic.data.Track
import java.io.IOException

/** Lets the player read "smb://<server id>/<path>"; see [Track.smbUri]. */
@UnstableApi
class SmbDataSource(private val smb: SmbManager) : BaseDataSource(true) {
    private var uri: Uri? = null
    private var file: File? = null
    private var pos = 0L; private var left = 0L
    private val buf = ByteArray(256 * 1024); private var bufAt = 0; private var bufLen = 0

    override fun open(spec: DataSpec): Long {
        uri = spec.uri
        transferInitializing(spec)
        val (sid, path) = Track.parseSmb(Uri.decode(spec.uri.buildUpon().fragment(null).build().toString())) ?: throw IOException("bad address")
        val f = io { smb.openFile(smb.server(sid), path) }
        file = f
        // "#123": the sound begins 123 bytes into the file, see FileKind.mpegStart
        val skip = spec.uri.fragment?.toLongOrNull() ?: 0
        val size = io { f.fileInformation.standardInformation.endOfFile }
        pos = spec.position + skip
        if (pos > size) throw androidx.media3.datasource.DataSourceException(androidx.media3.common.PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE)
        left = if (spec.length == C.LENGTH_UNSET.toLong()) size - pos else minOf(spec.length, size - pos)
        bufAt = 0; bufLen = 0
        transferStarted(spec)
        return left
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        if (len == 0) return 0
        if (left <= 0) return C.RESULT_END_OF_INPUT
        if (bufAt >= bufLen) {
            bufLen = io { file!!.read(buf, pos, 0, minOf(buf.size.toLong(), left).toInt()) }
            bufAt = 0
            if (bufLen <= 0) { bufLen = 0; throw IOException("檔案提早結束") }
        }
        val n = minOf(len.toLong(), (bufLen - bufAt).toLong(), left).toInt()
        System.arraycopy(buf, bufAt, b, off, n)
        bufAt += n; pos += n; left -= n
        bytesTransferred(n)
        return n
    }

    override fun getUri() = uri

    override fun close() {
        uri = null
        val f = file ?: return
        file = null
        try { f.close() } catch (_: Exception) {}
        transferEnded()
    }

    /** smbj reports trouble with unchecked exceptions, which would crash the player instead of making it retry. */
    private inline fun <T> io(block: () -> T): T = try { block() } catch (e: IOException) { throw e } catch (e: RuntimeException) {
        throw IOException(if (e is SMBApiException) "NAS：${e.status}" else e.message, e)
    }
}

/** NAS addresses go to [SmbDataSource], everything else to [web]. */
@UnstableApi
class RoutingFactory(private val smb: SmbManager, private val web: DataSource.Factory) : DataSource.Factory {
    override fun createDataSource() = object : DataSource {
        private val listeners = ArrayList<TransferListener>()
        private var cur: DataSource? = null
        override fun addTransferListener(l: TransferListener) { listeners += l }
        override fun open(spec: DataSpec): Long {
            val s = if (spec.uri.scheme == "smb") SmbDataSource(smb) else web.createDataSource()
            listeners.forEach(s::addTransferListener); cur = s
            return s.open(spec)
        }
        override fun read(b: ByteArray, o: Int, l: Int) = cur!!.read(b, o, l)
        override fun getUri() = cur?.uri
        override fun getResponseHeaders() = cur?.responseHeaders ?: emptyMap()
        override fun close() { cur?.close() }
    }
}
