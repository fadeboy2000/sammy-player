package com.mina.sammyplayer.subs

import com.hierynomus.smbj.share.File
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.GZIPInputStream

data class SubResult(val fileId: Long, val language: String, val release: String, val downloads: Int, val fileName: String, val hashMatch: Boolean)

/**
 * OpenSubtitles.com REST API.
 * Needs an API key (opensubtitles.com → API consumers). Username/password are optional:
 * without them downloads run anonymously (if the consumer allows it) with a smaller daily quota.
 */
class OpenSubtitles(private val apiKey: String, private val user: String, private val pass: String) {
    private var base = "https://api.opensubtitles.com/api/v1"
    private val ua = "SammyPlayer v$VERSION"
    private var token: String? = null
    val loggedIn get() = token != null

    private fun conn(url: String, method: String = "GET"): HttpURLConnection =
        (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 15000; readTimeout = 20000
            instanceFollowRedirects = false   // we follow redirects ourselves so the Api-Key header is kept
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
            val hint = when {
                code == 403 && msg.contains("consume", true) -> "API 金鑰無效或連線被拒絕（請確認金鑰一字不差，大小寫 I/l、O/0 要分清楚）"
                code == 401 -> "帳號或密碼不正確"
                code == 406 || code == 429 -> "今天的下載/搜尋次數已用完，明天再試（$msg）"
                else -> msg
            }
            throw IOException("OpenSubtitles $code：$hint")
        }
        return s
    }

    /** GET that follows the API's canonical-URL redirects while keeping our headers. */
    private fun get(url: String): String {
        var u = url
        repeat(4) {
            val c = conn(u)
            if (c.responseCode in 301..308) {
                val loc = c.getHeaderField("Location") ?: return c.body()
                c.disconnect()
                u = URL(URL(u), loc).toString()
            } else return c.body()
        }
        throw IOException("OpenSubtitles：重新導向太多次")
    }

    private fun postJson(url: String, json: JSONObject): JSONObject {
        val c = conn(url, "POST"); c.doOutput = true
        c.setRequestProperty("Content-Type", "application/json")
        c.outputStream.use { it.write(json.toString().toByteArray()) }
        return JSONObject(c.body())
    }

    /** Logs in (once). Throws with the server's message on failure. */
    fun login() {
        if (token != null || user.isBlank()) return
        val res = postJson("$base/login", JSONObject().put("username", user).put("password", pass))
        token = res.optString("token").ifBlank { null }
        // VIP accounts are told to use another host for the following calls
        res.optString("base_url").takeIf { it.isNotBlank() }?.let { host ->
            base = "https://" + host.removePrefix("https://").removePrefix("http://").trimEnd('/') + "/api/v1"
        }
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")   // the API's canonical form uses "+" for spaces

    fun search(query: String, hash: String?, langs: String): List<SubResult> {
        // the API wants parameters in alphabetical order, lower-case values, languages sorted
        val languages = langs.lowercase().split(',', ' ', ';').map { it.trim() }.filter { it.isNotEmpty() }.sorted().joinToString(",")
        val params = sortedMapOf<String, String>()
        if (languages.isNotEmpty()) params["languages"] = languages
        if (hash != null) params["moviehash"] = hash
        params["query"] = query.lowercase()
        val url = "$base/subtitles?" + params.entries.joinToString("&") { "${it.key}=${enc(it.value)}" }
        return parseResults(get(url))
    }

    fun download(fileId: Long): Pair<String, ByteArray> {
        runCatching { login() }   // logged-in users get a bigger daily quota; anonymous still works
        val res = postJson("$base/download", JSONObject().put("file_id", fileId))
        val link = res.optString("link").ifBlank { throw IOException("OpenSubtitles：${res.optString("message", "下載失敗")}") }
        val c = URL(link).openConnection() as HttpURLConnection
        c.setRequestProperty("User-Agent", ua)
        c.connectTimeout = 15000; c.readTimeout = 30000
        var bytes = c.inputStream.use { it.readBytes() }
        if (bytes.size > 2 && bytes[0] == 0x1f.toByte() && bytes[1] == 0x8b.toByte()) bytes = GZIPInputStream(bytes.inputStream()).readBytes()
        return res.optString("file_name", "sub.srt") to bytes
    }

    companion object {
        var VERSION = "1.5.0"

        fun parseResults(body: String): List<SubResult> {
            val arr = JSONObject(body).optJSONArray("data") ?: return emptyList()
            val out = ArrayList<SubResult>()
            for (i in 0 until arr.length()) {
                val a = arr.getJSONObject(i).optJSONObject("attributes") ?: continue
                val files = a.optJSONArray("files") ?: continue
                if (files.length() == 0) continue
                val f = files.getJSONObject(0)
                out += SubResult(f.getLong("file_id"), a.optString("language"), a.optString("release"),
                    a.optInt("download_count"), f.optString("file_name"), a.optBoolean("moviehash_match"))
            }
            return out.sortedWith(compareByDescending<SubResult> { it.hashMatch }.thenByDescending { it.downloads })
        }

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
