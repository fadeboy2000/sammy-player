package com.mina.sammymusic.net

import com.mina.sammymusic.BuildConfig
import com.mina.sammymusic.data.Source
import com.mina.sammymusic.data.Track
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

object Http {
    val AGENT = "SammyMusic/" + BuildConfig.VERSION_NAME

    fun bytes(url: String, max: Int = 8_000_000): ByteArray {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 8000; c.readTimeout = 15000
            c.setRequestProperty("User-Agent", AGENT)
            if (c.responseCode !in 200..299) throw IOException("伺服器回應 ${c.responseCode}")
            val out = java.io.ByteArrayOutputStream(); val buf = ByteArray(16384)
            c.inputStream.use { i -> while (true) { val n = i.read(buf); if (n < 0) break; out.write(buf, 0, n); if (out.size() > max) throw IOException("檔案太大") } }
            return out.toByteArray()
        } finally { c.disconnect() }
    }

    fun text(url: String) = String(bytes(url), Charsets.UTF_8)
    fun enc(s: String): String = URLEncoder.encode(s, "UTF-8").replace("+", "%20")
}

/** Music that its makers publish on audius.co for free listening. */
object Audius {
    private const val BASE = BuildConfig.AUDIUS_API
    private const val APP = "app_name=SammyMusic"

    /** Audius's genre name to the label shown. */
    val GENRES = listOf(
        "Electronic" to "電子", "Hip-Hop/Rap" to "嘻哈饒舌", "Pop" to "流行", "R&B/Soul" to "節奏藍調・靈魂", "Lo-Fi" to "Lo-Fi",
        "Rock" to "搖滾", "Alternative" to "另類", "Jazz" to "爵士", "Classical" to "古典", "Ambient" to "氛圍", "Acoustic" to "原聲",
        "Folk" to "民謠", "Latin" to "拉丁", "World" to "世界音樂", "Soundtrack" to "原聲帶", "Funk" to "放克", "Disco" to "迪斯可",
        "House" to "House", "Deep House" to "Deep House", "Techno" to "Techno", "Trance" to "Trance", "Drum & Bass" to "Drum & Bass",
        "Reggae" to "雷鬼", "Blues" to "藍調", "Country" to "鄉村", "Metal" to "金屬", "Punk" to "龐克", "Experimental" to "實驗", "Kids" to "兒童",
    )

    fun trending(genre: String? = null): List<Track> =
        parse(Http.text("$BASE/tracks/trending?${genre?.let { "genre=${Http.enc(it)}&" } ?: ""}$APP"))

    fun search(q: String): List<Track> = parse(Http.text("$BASE/tracks/search?query=${Http.enc(q)}&$APP"))

    fun parse(json: String): List<Track> {
        val a = JSONObject(json).optJSONArray("data") ?: return emptyList()
        return (0 until a.length()).mapNotNull { i ->
            val o = a.getJSONObject(i)
            // Tracks that are sold or reserved for holders cannot be played for free.
            if (!o.optBoolean("is_streamable", true) || o.optBoolean("is_delete") || o.optBoolean("is_stream_gated")) return@mapNotNull null
            val art = o.optJSONObject("artwork")
            val genre = o.str("genre")
            Track(
                "$BASE/tracks/${o.getString("id")}/stream?$APP", Source.AUDIUS, o.str("title"), o.optJSONObject("user")?.str("name") ?: "", "",
                GENRES.firstOrNull { it.first == genre }?.second ?: genre, o.str("release_date").take(4).toIntOrNull() ?: 0, 0,
                o.optLong("duration") * 1000, art?.str("480x480")?.ifEmpty { art.str("150x150") } ?: "",
            )
        }
    }
}

/** Internet radio from the public directory radio-browser.info. */
object Radio {
    private val HOSTS = listOf("de1", "de2", "fi1", "all").map { "https://$it.api.radio-browser.info" }.let { l -> BuildConfig.RADIO_API.let { if (it.isEmpty()) l else listOf(it) } }
    @Volatile private var host = 0

    val TAGS = listOf(
        "pop" to "流行", "jazz" to "爵士", "classical" to "古典", "rock" to "搖滾", "lofi" to "Lo-Fi", "chillout" to "放鬆", "ambient" to "氛圍",
        "electronic" to "電子", "house" to "House", "dance" to "舞曲", "hiphop" to "嘻哈", "rnb" to "節奏藍調", "soul" to "靈魂", "funk" to "放克",
        "blues" to "藍調", "country" to "鄉村", "folk" to "民謠", "latin" to "拉丁", "reggae" to "雷鬼", "metal" to "金屬", "oldies" to "懷舊",
        "80s" to "80 年代", "90s" to "90 年代", "soundtrack" to "原聲帶", "anime" to "動漫", "news" to "新聞",
    )
    val COUNTRIES = listOf(
        "TW" to "台灣", "JP" to "日本", "HK" to "香港", "KR" to "韓國", "CN" to "中國", "SG" to "新加坡", "MY" to "馬來西亞", "TH" to "泰國",
        "US" to "美國", "CA" to "加拿大", "GB" to "英國", "FR" to "法國", "DE" to "德國", "IT" to "義大利", "ES" to "西班牙", "NL" to "荷蘭",
        "CH" to "瑞士", "AT" to "奧地利", "SE" to "瑞典", "BR" to "巴西", "AR" to "阿根廷", "AU" to "澳洲", "NZ" to "紐西蘭",
    )

    private fun stations(query: String): List<Track> {
        var last: Exception? = null
        // The directory is run by volunteers on several servers: when one does not answer, ask the next.
        for (i in HOSTS.indices) {
            val h = (host + i) % HOSTS.size
            try { return parse(Http.text("${HOSTS[h]}/json/stations/search?$query&hidebroken=true&order=clickcount&reverse=true&limit=80")).also { host = h } }
            catch (e: IOException) { last = e }
        }
        throw last!!
    }

    fun byTag(tag: String) = stations("tag=${Http.enc(tag)}")
    fun byCountry(code: String) = stations("countrycode=$code")
    fun search(q: String) = stations("name=${Http.enc(q)}")

    fun parse(json: String): List<Track> {
        val a = JSONArray(json)
        return (0 until a.length()).mapNotNull { i ->
            val o = a.getJSONObject(i)
            val url = o.str("url_resolved").ifEmpty { o.str("url") }
            val name = o.str("name").trim()
            if (!url.startsWith("http") || name.isEmpty()) return@mapNotNull null
            val code = o.str("countrycode")
            val place = COUNTRIES.firstOrNull { it.first == code }?.second ?: o.str("country")
            val rate = o.optInt("bitrate").let { if (it > 0) "$it kbps" else "" }
            Track(url, Source.RADIO, name, listOf(place, rate).filter { it.isNotEmpty() }.joinToString("・"),
                genre = o.str("tags").split(',').take(3).joinToString("・"), art = o.str("favicon"))
        }.distinctBy { it.uri }.distinctBy { it.title }
    }
}

private fun JSONObject.str(k: String) = if (isNull(k)) "" else optString(k)
