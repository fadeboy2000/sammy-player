package com.mina.sammyplayer.subs

import com.hierynomus.smbj.share.File
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.GZIPInputStream

data class SubResult(val fileId: Long, val language: String, val release: String, val downloads: Int, val fileName: String, val hashMatch: Boolean)

/** OpenSubtitles.com REST API (needs a free API key from opensubtitles.com/consumers). */
class OpenSubtitles(private val apiKey: String, private val user: String, private val pass: String) {
    private val base = "https://api.opensubtitles.com/api/v1"
    private val ua = "SammyPlayer v1.1.0"
    private var token: String? = null

    private fun conn(url: String, method: String = "GET"): HttpURLConnection =
        (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 15000; readTimeout = 20000
            setRequestProperty("Api-Key", apiKey)
            setRequestProperty("User-Agent", ua)
            setRequestProperty("Accept", "application/json")
            token?.let { setRequestProperty("Authorization", "Bearer $it") }
        }

    private fun HttpURLConnection.body(): String {
        val code = responseCode
        val s = (if (code in 200..299) inputStream else errorStream)?.bufferedReader()?.readText() ?: ""
        if (code !in 200..299) {
            val msg = runCatching { JSONObject(s).optString("message") }.getOrNull()?.takeIf { it.isNotBlank() } ?: s.take(200)
            throw IOException("OpenSubtitles 錯誤 $code：$msg")
        }
        return s
    }

    private fun postJson(url: String, json: JSONObject): JSONObject {
        val c = conn(url, "POST"); c.doOutput = true
        c.setRequestProperty("Content-Type", "application/json")
        c.outputStream.use { it.write(json.toString().toByteArray()) }
        return JSONObject(c.body())
    }

    private fun login() {
        if (token != null || user.isBlank()) return
        token = postJson("$base/login", JSONObject().put("username", user).put("password", pass)).optString("token").ifBlank { null }
    }

    fun search(query: String, hash: String?, langs: String): List<SubResult> {
        val q = StringBuilder("$base/subtitles?languages=").append(URLEncoder.encode(langs.lowercase().replace(" ", ""), "UTF-8"))
        if (hash != null) q.append("&moviehash=").append(hash)
        q.append("&query=").append(URLEncoder.encode(query, "UTF-8"))
        val arr = JSONObject(conn(q.toString()).body()).optJSONArray("data") ?: return emptyList()
        val out = ArrayList<SubResult>()
        for (i in 0 until arr.length()) {
            val a = arr.getJSONObject(i).getJSONObject("attributes")
            val files = a.optJSONArray("files") ?: continue
            if (files.length() == 0) continue
            val f = files.getJSONObject(0)
            out += SubResult(f.getLong("file_id"), a.optString("language"), a.optString("release"),
                a.optInt("download_count"), f.optString("file_name"), a.optBoolean("moviehash_match"))
        }
        return out.sortedWith(compareByDescending<SubResult> { it.hashMatch }.thenByDescending { it.downloads })
    }

    fun download(fileId: Long): Pair<String, ByteArray> {
        runCatching { login() }
        val res = postJson("$base/download", JSONObject().put("file_id", fileId))
        val link = res.getString("link")
        val c = URL(link).openConnection() as HttpURLConnection
        c.setRequestProperty("User-Agent", ua)
        var bytes = c.inputStream.use { it.readBytes() }
        if (bytes.size > 2 && bytes[0] == 0x1f.toByte() && bytes[1] == 0x8b.toByte()) bytes = GZIPInputStream(bytes.inputStream()).readBytes()
        return res.optString("file_name", "sub.srt") to bytes
    }

    companion object {
        /** OpenSubtitles movie hash: size + 64-bit sums of the first and last 64 KB. */
        fun hash(f: File, size: Long): String? {
            if (size < 131072) return null
            val chunk = 65536
            fun read(off: Long): ByteArray {
                val b = ByteArray(chunk); var got = 0
                while (got < chunk) { val n = f.read(b, off + got, got, chunk - got); if (n <= 0) break; got += n }
                return b
            }
            var h = size
            for (b in listOf(read(0), read(size - chunk))) {
                val bb = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN).asLongBuffer()
                while (bb.hasRemaining()) h += bb.get()
            }
            return "%016x".format(h)
        }

        /** "Some.Movie.2019.1080p.BluRay.x264.mkv" -> "Some Movie 2019" */
        fun cleanQuery(name: String): String {
            var s = name.substringBeforeLast('.').replace(Regex("[._]"), " ")
            s = s.replace(Regex("\\[[^]]*]|\\([^)]*\\)"), " ")
            val cut = Regex("(?i)\\b(2160p|1080p|720p|480p|4k|bluray|blu-ray|web-?dl|webrip|hdtv|x264|x265|h264|h265|hevc|aac|dts|remux|hdr|10bit)\\b").find(s)
            if (cut != null) s = s.substring(0, cut.range.first)
            return s.replace(Regex("\\s+"), " ").trim().ifEmpty { name }
        }
    }
}
