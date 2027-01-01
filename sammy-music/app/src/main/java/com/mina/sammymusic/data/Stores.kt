package com.mina.sammymusic.data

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

    companion object { fun newId() = UUID.randomUUID().toString().take(8) }
}

/** A list of tracks kept in preferences, newest first: recently played, favourites, the play queue. */
class TrackStore(ctx: Context, private val name: String, private val max: Int) {
    private val sp = ctx.getSharedPreferences(name, Context.MODE_PRIVATE)
    private var list: List<Track>? = null

    @Synchronized fun all(): List<Track> = list ?: run {
        val arr = JSONArray(sp.getString("list", "[]"))
        (0 until arr.length()).map { Track.fromJson(arr.getJSONObject(it)) }.also { list = it }
    }

    fun has(uri: String) = all().any { it.uri == uri }
    @Synchronized fun push(t: Track) = set((listOf(t) + all().filterNot { it.uri == t.uri }).take(max))
    @Synchronized fun remove(uri: String) = set(all().filterNot { it.uri == uri })

    @Synchronized fun set(l: List<Track>) {
        list = l
        val arr = JSONArray(); l.forEach { arr.put(it.toJson()) }
        sp.edit().putString("list", arr.toString()).apply()
    }
}

class SettingsStore(ctx: Context) {
    private val sp = ctx.getSharedPreferences("settings", Context.MODE_PRIVATE)
    var face: Int get() = sp.getInt("face", 0); set(v) = sp.edit().putInt("face", v).apply()
    var shuffle: Boolean get() = sp.getBoolean("shuffle", false); set(v) = sp.edit().putBoolean("shuffle", v).apply()
    /** Media3's Player.REPEAT_MODE_*; 2 = the whole list */
    var repeat: Int get() = sp.getInt("repeat", 2); set(v) = sp.edit().putInt("repeat", v).apply()
    var queueIndex: Int get() = sp.getInt("queueIndex", 0); set(v) = sp.edit().putInt("queueIndex", v).apply()
    var queuePos: Long get() = sp.getLong("queuePos", 0); set(v) = sp.edit().putLong("queuePos", v).apply()
    var playerHintShown: Boolean get() = sp.getBoolean("playerHint", false); set(v) = sp.edit().putBoolean("playerHint", v).apply()

    var autoUpdate: Boolean get() = sp.getBoolean("autoUpdate", true); set(v) = sp.edit().putBoolean("autoUpdate", v).apply()
    var skipVersion: String get() = sp.getString("skipVersion", "")!!; set(v) = sp.edit().putString("skipVersion", v).apply()
    /** Draw the player without the graphics chip; turned on by itself after the app got stuck in it. */
    var lightDraw: Boolean get() = sp.getBoolean("lightDraw", false); set(v) { sp.edit().putBoolean("lightDraw", v).commit() }
    var autoReport: Boolean get() = sp.getBoolean("autoReport", true); set(v) = sp.edit().putBoolean("autoReport", v).apply()

    /** The NAS folders the library is made from: "<server id>/<share/path>" */
    var roots: List<String>
        get() = sp.getString("roots", "")!!.split('\n').filter { it.isNotEmpty() }
        set(v) = sp.edit().putString("roots", v.joinToString("\n")).apply()
}
