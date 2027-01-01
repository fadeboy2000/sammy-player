package com.mina.sammymusic.data

import org.json.JSONObject

data class Server(
    val id: String, val name: String, val host: String, val share: String = "",
    val user: String = "", val pass: String = "", val domain: String = "",
) {
    val displayName get() = name.ifBlank { host }

    fun toJson(enc: (String) -> String) = JSONObject().put("id", id).put("name", name).put("host", host)
        .put("share", share).put("user", user).put("pass", enc(pass)).put("domain", domain)

    companion object {
        fun fromJson(o: JSONObject, dec: (String) -> String) = Server(
            o.getString("id"), o.optString("name"), o.getString("host"), o.optString("share"),
            o.optString("user"), dec(o.optString("pass")), o.optString("domain"),
        )
    }
}

data class SmbEntry(val name: String, val path: String, val isDir: Boolean, val size: Long, val isShare: Boolean = false, val mtime: Long = 0)

enum class Source(val label: String) { NAS("我的 NAS"), AUDIUS("Audius"), RADIO("電台") }

/**
 * Anything that can be played. [uri] identifies it: "smb://<server id>/<share/path>" for the NAS
 * (see [smbUri]), otherwise the stream address. [art] is a picture address, or the NAS file itself.
 */
data class Track(
    val uri: String,
    val source: Source,
    val title: String,
    val artist: String = "",
    val album: String = "",
    val genre: String = "",
    val year: Int = 0,
    val trackNo: Int = 0,
    val durationMs: Long = 0,
    val art: String = "",
) {
    val live get() = source == Source.RADIO
    val subtitle get() = listOf(artist, album).filter { it.isNotBlank() }.joinToString("・").ifBlank { source.label }

    fun toJson(): JSONObject = JSONObject().put("uri", uri).put("source", source.name).put("title", title)
        .put("artist", artist).put("album", album).put("genre", genre).put("year", year).put("no", trackNo)
        .put("dur", durationMs).put("art", art)

    companion object {
        fun fromJson(o: JSONObject) = Track(
            o.getString("uri"), runCatching { Source.valueOf(o.getString("source")) }.getOrDefault(Source.NAS),
            o.optString("title"), o.optString("artist"), o.optString("album"), o.optString("genre"),
            o.optInt("year"), o.optInt("no"), o.optLong("dur"), o.optString("art"),
        )

        fun smbUri(serverId: String, path: String) = "smb://$serverId/$path"

        /** server id to path, or null when [uri] is not on the NAS */
        fun parseSmb(uri: String): Pair<String, String>? {
            if (!uri.startsWith("smb://")) return null
            val rest = uri.substring(6)
            return rest.substringBefore('/') to rest.substringAfter('/', "")
        }
    }
}

/** A named group of tracks: an album, an artist, a genre... */
data class Group(val name: String, val sub: String, val tracks: List<Track>) {
    val art get() = tracks.firstOrNull { it.art.isNotEmpty() }?.art ?: ""
}
