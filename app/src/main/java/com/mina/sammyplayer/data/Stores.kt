package com.mina.sammyplayer.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.security.KeyStore
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Encrypts saved passwords with an Android Keystore key; falls back to plain text if the keystore is broken. */
object Crypto {
    private const val ALIAS = "sammy_pw"
    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val kg = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        kg.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build()
        )
        return kg.generateKey()
    }

    fun enc(s: String): String {
        if (s.isEmpty()) return ""
        return try {
            val c = Cipher.getInstance("AES/GCM/NoPadding"); c.init(Cipher.ENCRYPT_MODE, key())
            "k1:" + Base64.encodeToString(c.iv, Base64.NO_WRAP) + ":" +
                Base64.encodeToString(c.doFinal(s.toByteArray()), Base64.NO_WRAP)
        } catch (e: Exception) { "p:$s" }
    }

    fun dec(s: String): String {
        if (s.startsWith("p:")) return s.substring(2)
        if (!s.startsWith("k1:")) return s
        return try {
            val parts = s.split(":")
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, Base64.decode(parts[1], Base64.NO_WRAP)))
            String(c.doFinal(Base64.decode(parts[2], Base64.NO_WRAP)))
        } catch (e: Exception) { "" }
    }
}

class ServerStore(ctx: Context) {
    private val sp = ctx.getSharedPreferences("servers", Context.MODE_PRIVATE)
    @Volatile private var cache: List<Server>? = null

    fun all(): List<Server> = cache ?: run {
        val arr = JSONArray(sp.getString("list", "[]"))
        (0 until arr.length()).map { Server.fromJson(arr.getJSONObject(it), Crypto::dec) }.also { cache = it }
    }

    fun get(id: String) = all().firstOrNull { it.id == id }

    fun save(s: Server) {
        val list = all().toMutableList()
        val i = list.indexOfFirst { it.id == s.id }
        if (i >= 0) list[i] = s else list.add(s)
        write(list)
    }

    fun delete(id: String) = write(all().filterNot { it.id == id })

    private fun write(list: List<Server>) {
        val arr = JSONArray(); list.forEach { arr.put(it.toJson(Crypto::enc)) }
        sp.edit().putString("list", arr.toString()).apply()
        cache = list
    }

    fun lastFolder(id: String): String? = sp.getString("last_$id", null)
    fun setLastFolder(id: String, path: String) = sp.edit().putString("last_$id", path).apply()

    companion object { fun newId() = UUID.randomUUID().toString().take(8) }
}

class HistoryStore(ctx: Context) {
    private val sp = ctx.getSharedPreferences("history", Context.MODE_PRIVATE)
    private val lock = Any()
    private var cache: MutableList<HistoryItem>? = null

    private fun load(): MutableList<HistoryItem> = cache ?: run {
        val arr = JSONArray(sp.getString("list", "[]"))
        (0 until arr.length()).map { HistoryItem.fromJson(arr.getJSONObject(it)) }.toMutableList().also { cache = it }
    }

    fun all(): List<HistoryItem> = synchronized(lock) { load().sortedByDescending { it.updatedAt } }

    fun get(serverId: String, path: String) = synchronized(lock) { load().firstOrNull { it.serverId == serverId && it.path == path } }

    fun put(item: HistoryItem) = synchronized(lock) {
        val l = load(); l.removeAll { it.key == item.key }; l.add(item)
        l.sortByDescending { it.updatedAt }
        while (l.size > 300) l.removeAt(l.size - 1)
        persist(l)
    }

    fun remove(key: String) = synchronized(lock) { val l = load(); l.removeAll { it.key == key }; persist(l) }
    fun clear() = synchronized(lock) { persist(mutableListOf()) }

    private fun persist(l: MutableList<HistoryItem>) {
        val arr = JSONArray(); l.forEach { arr.put(it.toJson()) }
        sp.edit().putString("list", arr.toString()).apply()
        cache = l
    }
}

/** Favourite folders, newest first. */
class FavoriteStore(ctx: Context) {
    private val sp = ctx.getSharedPreferences("favorites", Context.MODE_PRIVATE)
    private val lock = Any()
    private var cache: MutableList<Favorite>? = null

    private fun load(): MutableList<Favorite> = cache ?: run {
        val arr = runCatching { JSONArray(sp.getString("list", "[]")) }.getOrElse { JSONArray() }
        (0 until arr.length()).mapNotNull { runCatching { Favorite.fromJson(arr.getJSONObject(it)) }.getOrNull() }.toMutableList().also { cache = it }
    }

    fun all(): List<Favorite> = synchronized(lock) { load().toList() }
    fun contains(serverId: String, path: String) = synchronized(lock) { load().any { it.serverId == serverId && it.path == path } }

    fun add(serverId: String, path: String) = synchronized(lock) {
        val l = load(); l.removeAll { it.serverId == serverId && it.path == path }
        l.add(0, Favorite(serverId, path, System.currentTimeMillis())); persist(l)
    }

    fun remove(serverId: String, path: String) = synchronized(lock) { val l = load(); l.removeAll { it.serverId == serverId && it.path == path }; persist(l) }
    fun removeServer(serverId: String) = synchronized(lock) { val l = load(); l.removeAll { it.serverId == serverId }; persist(l) }

    /** Adds the folder if it is not a favourite yet, otherwise removes it. Returns true when it is a favourite afterwards. */
    fun toggle(serverId: String, path: String): Boolean =
        synchronized(lock) { if (contains(serverId, path)) { remove(serverId, path); false } else { add(serverId, path); true } }

    private fun persist(l: MutableList<Favorite>) {
        val arr = JSONArray(); l.forEach { arr.put(it.toJson()) }
        sp.edit().putString("list", arr.toString()).apply()
        cache = l
    }
}

class SettingsStore(ctx: Context) {
    private val sp = ctx.getSharedPreferences("settings", Context.MODE_PRIVATE)
    var osApiKey: String get() = sp.getString("os_key", "")!!; set(v) = sp.edit().putString("os_key", v.trim()).apply()
    var osUser: String get() = sp.getString("os_user", "")!!; set(v) = sp.edit().putString("os_user", v.trim()).apply()
    var osPass: String get() = Crypto.dec(sp.getString("os_pass", "")!!); set(v) = sp.edit().putString("os_pass", Crypto.enc(v)).apply()
    var osLangs: String get() = sp.getString("os_langs", "zh-tw,zh-cn,en")!!; set(v) = sp.edit().putString("os_langs", v.trim()).apply()
    var subEncoding: String get() = sp.getString("sub_enc", "")!!; set(v) = sp.edit().putString("sub_enc", v).apply()
    var subSize: Int get() = sp.getInt("sub_size", 1); set(v) = sp.edit().putInt("sub_size", v).apply()  // 0 small 1 normal 2 large 3 huge
    /** Typeface and weight of subtitles: a key in subs/SubFonts.kt, and 0 light 1 normal 2 bold. */
    var subFont: String get() = sp.getString("sub_font", "gothic")!!; set(v) = sp.edit().putString("sub_font", v).apply()
    var subWeight: Int get() = sp.getInt("sub_weight", 1); set(v) = sp.edit().putInt("sub_weight", v).apply()
    /** How far a subtitle's lower edge is from the bottom of the screen, in thousandths of its height; -1: VLC's own place. */
    var subPos: Int get() = sp.getInt("sub_pos", -1); set(v) = sp.edit().putInt("sub_pos", v).apply()
    var seekStep: Int get() = sp.getInt("seek_step", 10); set(v) = sp.edit().putInt("seek_step", v).apply()
    var autoNext: Boolean get() = sp.getBoolean("auto_next", true); set(v) = sp.edit().putBoolean("auto_next", v).apply()
    var hwDecode: Boolean get() = sp.getBoolean("hw", true); set(v) = sp.edit().putBoolean("hw", v).apply()
    /** Switch the TV to a refresh rate that fits each video (the HDMI picture goes black for a moment). */
    var matchRate: Boolean get() = sp.getBoolean("match_rate", false); set(v) = sp.edit().putBoolean("match_rate", v).apply()
    var autoResume: Boolean get() = sp.getBoolean("auto_resume", false); set(v) = sp.edit().putBoolean("auto_resume", v).apply()
    /** The look of the app: one of the keys in ui/Themes.kt (icon, colours and layouts change together). */
    var uiTheme: String get() = sp.getString("ui_theme", "brass")!!; set(v) = sp.edit().putString("ui_theme", v).apply()
    /** Look for a newer release on GitHub each time the app starts. */
    var autoUpdate: Boolean get() = sp.getBoolean("auto_update", true); set(v) = sp.edit().putBoolean("auto_update", v).apply()
    /** A release the user chose to skip ("略過這一版"); the start-up check stays quiet about it. */
    var skipVersion: String get() = sp.getString("skip_version", "")!!; set(v) = sp.edit().putString("skip_version", v).apply()

    /** The place and size last given to a cover box, for the next folder that gets one. */
    var coverGeom: CoverPref
        get() = CoverPref(CoverPref.OFF, sp.getInt("cover_b", CoverPref.DEF_BOTTOM), sp.getInt("cover_h", CoverPref.DEF_HEIGHT), sp.getInt("cover_w", CoverPref.DEF_WIDTH))
        set(v) = sp.edit().putInt("cover_b", v.bottom).putInt("cover_h", v.height).putInt("cover_w", v.width).apply()

    /**
     * Applies the OpenSubtitles account baked into this build. It runs once for each distinct baked-in
     * value: it replaces whatever was typed before (e.g. a mistyped key), and later edits made in
     * Settings are kept. A build without baked-in values changes nothing.
     */
    fun seedOpenSubtitles(key: String, user: String, pass: String) {
        if (key.isBlank() && user.isBlank() && pass.isBlank()) return
        val id = listOf(key, user, pass).joinToString("\u0000").hashCode()
        if (sp.contains("os_seed_id") && sp.getInt("os_seed_id", 0) == id) return
        val e = sp.edit()
        if (key.isNotBlank()) e.putString("os_key", key.trim())
        if (user.isNotBlank()) e.putString("os_user", user.trim())
        if (pass.isNotEmpty()) e.putString("os_pass", Crypto.enc(pass))
        e.putInt("os_seed_id", id).apply()
    }
}

/**
 * A remembered track: VLC's name for it ("日語 - [Japanese]"), the language in that name and its position
 * among the file's tracks. Episodes of one release name their tracks the same way, so the name usually
 * matches; the language and then the position are the fallbacks.
 */
data class TrackPref(val name: String?, val lang: String?, val index: Int) {
    fun toJson(): JSONObject = JSONObject().put("n", name ?: "").put("l", lang ?: "").put("i", index)
    companion object {
        fun fromJson(o: JSONObject?) = o?.let { TrackPref(it.optString("n").ifEmpty { null }, it.optString("l").ifEmpty { null }, it.optInt("i", -1)) }
    }
}

/**
 * Subtitle choice for a folder: [OFF], an embedded track ([EMBEDDED]) or a subtitle file in the folder ([FILE]),
 * remembered as the [file] that was picked for the [video] then playing, so the matching file of another episode can be found.
 */
data class SubPref(val kind: String, val track: TrackPref? = null, val file: String? = null, val video: String? = null) {
    fun toJson(): JSONObject = JSONObject().put("k", kind).put("t", track?.toJson()).put("f", file ?: "").put("v", video ?: "")
    companion object {
        const val OFF = "off"; const val EMBEDDED = "emb"; const val FILE = "file"
        fun fromJson(o: JSONObject?) = o?.let {
            SubPref(it.optString("k"), TrackPref.fromJson(it.optJSONObject("t")), it.optString("f").ifEmpty { null }, it.optString("v").ifEmpty { null })
        }
    }
}

/**
 * A box over the picture that hides subtitles burned into the video; the player's own subtitles are drawn on
 * top of it. Sizes are thousandths of the picture: [bottom] is the gap between the box and the picture's lower
 * edge, [height] and [width] are the box's size (it is centred across). Turned off, it keeps its place and size.
 */
data class CoverPref(val color: Int, val bottom: Int = DEF_BOTTOM, val height: Int = DEF_HEIGHT, val width: Int = DEF_WIDTH) {
    val on get() = color == BLACK || color == WHITE
    fun toJson(): JSONObject = JSONObject().put("c", color).put("b", bottom).put("h", height).put("w", width)
    companion object {
        const val OFF = 0; const val BLACK = 1; const val WHITE = 2
        const val DEF_BOTTOM = 20; const val DEF_HEIGHT = 160; const val DEF_WIDTH = 1000
        fun fromJson(o: JSONObject?) = o?.let { CoverPref(it.optInt("c"), it.optInt("b", DEF_BOTTOM), it.optInt("h", DEF_HEIGHT), it.optInt("w", DEF_WIDTH)) }
    }
}

data class FolderPref(val audio: TrackPref? = null, val sub: SubPref? = null, val cover: CoverPref? = null)

/** Audio and subtitle choices remembered per folder, so every episode in it plays the same way. */
class FolderPrefStore(ctx: Context) {
    private val sp = ctx.getSharedPreferences("folder_prefs", Context.MODE_PRIVATE)
    private fun key(serverId: String, folder: String) = "$serverId|$folder"

    fun get(serverId: String, folder: String): FolderPref? {
        val o = sp.getString(key(serverId, folder), null)?.let { runCatching { JSONObject(it) }.getOrNull() } ?: return null
        return FolderPref(TrackPref.fromJson(o.optJSONObject("a")), SubPref.fromJson(o.optJSONObject("s")), CoverPref.fromJson(o.optJSONObject("c")))
    }

    fun setAudio(serverId: String, folder: String, t: TrackPref) = put(serverId, folder) { it.copy(audio = t) }
    fun setSub(serverId: String, folder: String, sub: SubPref) = put(serverId, folder) { it.copy(sub = sub) }
    fun setCover(serverId: String, folder: String, cover: CoverPref) = put(serverId, folder) { it.copy(cover = cover) }

    private fun put(serverId: String, folder: String, change: (FolderPref) -> FolderPref) {
        val p = change(get(serverId, folder) ?: FolderPref())
        val o = JSONObject().put("a", p.audio?.toJson()).put("s", p.sub?.toJson()).put("c", p.cover?.toJson()).put("t", System.currentTimeMillis())
        sp.edit().putString(key(serverId, folder), o.toString()).apply()
    }
}

/**
 * The subtitle picked by hand while one file played. It wins over the folder's choice and over a subtitle
 * file named after the video, so that file plays the same way next time.
 */
class FilePrefStore(ctx: Context) {
    private val sp = ctx.getSharedPreferences("file_prefs", Context.MODE_PRIVATE)
    private fun key(serverId: String, path: String) = "$serverId|$path"

    fun sub(serverId: String, path: String): SubPref? =
        sp.getString(key(serverId, path), null)?.let { runCatching { JSONObject(it) }.getOrNull() }?.let { SubPref.fromJson(it.optJSONObject("s")) }

    fun setSub(serverId: String, path: String, sub: SubPref) {
        val e = sp.edit().putString(key(serverId, path), JSONObject().put("s", sub.toJson()).put("t", System.currentTimeMillis()).toString())
        // keep the newest 500 files
        val all = sp.all
        if (all.size > 600) {
            fun time(v: Any?) = (v as? String)?.let { runCatching { JSONObject(it).optLong("t") }.getOrNull() } ?: 0L
            all.entries.sortedBy { time(it.value) }.take(all.size - 500).forEach { e.remove(it.key) }
        }
        e.apply()
    }
}
