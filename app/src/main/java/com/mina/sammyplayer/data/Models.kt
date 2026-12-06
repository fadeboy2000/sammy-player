package com.mina.sammyplayer.data

import org.json.JSONObject

data class Server(
    val id: String,
    val name: String,
    val host: String,
    val share: String,      // optional default share ("" = list shares)
    val user: String,
    val pass: String,
    val domain: String,
) {
    fun toJson(enc: (String) -> String) = JSONObject().apply {
        put("id", id); put("name", name); put("host", host); put("share", share)
        put("user", user); put("pass", enc(pass)); put("domain", domain)
    }

    val displayName get() = name.ifBlank { host }

    companion object {
        fun fromJson(o: JSONObject, dec: (String) -> String) = Server(
            o.getString("id"), o.optString("name"), o.getString("host"), o.optString("share"),
            o.optString("user"), dec(o.optString("pass")), o.optString("domain"),
        )
    }
}

/** path = "share/dir/file.mkv" (forward slashes, no leading slash) */
data class HistoryItem(
    val serverId: String,
    val path: String,
    val position: Long,
    val duration: Long,
    val updatedAt: Long,
) {
    val name get() = path.substringAfterLast('/')
    val folder get() = path.substringBeforeLast('/', "")
    val key get() = "$serverId|$path"
    val finished get() = duration > 0 && position >= duration - 15_000 || (duration > 0 && position.toDouble() / duration > 0.97)

    fun toJson() = JSONObject().apply {
        put("s", serverId); put("p", path); put("pos", position); put("dur", duration); put("t", updatedAt)
    }

    companion object {
        fun fromJson(o: JSONObject) = HistoryItem(
            o.getString("s"), o.getString("p"), o.optLong("pos"), o.optLong("dur"), o.optLong("t"),
        )
    }
}

/** A folder the user marked as a favourite, shown on the home screen. path = "share/dir" (as in [SmbEntry.path]). */
data class Favorite(val serverId: String, val path: String, val addedAt: Long) {
    val name get() = path.substringAfterLast('/')
    val key get() = "$serverId|$path"
    fun toJson() = JSONObject().put("s", serverId).put("p", path).put("t", addedAt)
    companion object {
        fun fromJson(o: JSONObject) = Favorite(o.getString("s"), o.getString("p"), o.optLong("t"))
    }
}

data class SmbEntry(
    val name: String,
    val path: String,       // full path incl. share
    val isDir: Boolean,
    val size: Long,
    val isShare: Boolean = false,
)
