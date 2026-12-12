package com.mina.sammyplayer.data

import android.content.Context
import android.util.Xml
import org.json.JSONArray
import org.json.JSONObject
import org.xmlpull.v1.XmlPullParser
import java.io.File
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.UUID
import java.util.zip.GZIPInputStream

/**
 * Live TV ("電視"): channel lists the user brings (an M3U/M3U8 playlist from a web address or from the NAS,
 * or a Mirakurun/mirakc tuner server, which serves both a playlist and an XMLTV programme guide).
 * Nothing is built in: the app ships no channel addresses.
 */
data class TvSource(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    /** KIND_M3U or KIND_MIRAKURUN */
    val kind: String,
    /** M3U: http(s)://… or nas:<serverId>:<path>. Mirakurun: the server, e.g. http://192.168.1.20:40772 */
    val url: String,
    /** XMLTV address; blank: the one named in the playlist (url-tvg), or Mirakurun's own. */
    val epgUrl: String = "",
) {
    fun playlistUrl() = if (kind == KIND_MIRAKURUN) apiRoot() + "/iptv/playlist" else url
    fun defaultEpg() = if (kind == KIND_MIRAKURUN) apiRoot() + "/iptv/xmltv" else ""
    private fun apiRoot(): String {
        var u = url.trim().trimEnd('/')
        if (!u.contains("://")) u = "http://$u"
        if (!Regex("://[^/]+:\\d+").containsMatchIn(u) && !u.substringAfter("://").contains('/')) u += ":40772"
        return if (u.endsWith("/api")) u else "$u/api"
    }

    fun describe() = when {
        kind == KIND_MIRAKURUN -> "Mirakurun／mirakc · " + url
        url.startsWith("nas:") -> "NAS · " + url.substringAfter("nas:").substringAfter(':')
        else -> url
    }

    fun toJson() = JSONObject().put("id", id).put("name", name).put("kind", kind).put("url", url).put("epg", epgUrl)

    companion object {
        const val KIND_M3U = "m3u"
        const val KIND_MIRAKURUN = "mirakurun"
        fun fromJson(o: JSONObject) = TvSource(o.getString("id"), o.getString("name"), o.optString("kind", KIND_M3U), o.getString("url"), o.optString("epg"))
        fun nasUrl(serverId: String, path: String) = "nas:$serverId:$path"
    }
}

data class TvChannel(
    val sourceId: String,
    val name: String,
    val url: String,
    val tvgId: String = "",
    val tvgName: String = "",
    val logo: String = "",
    val group: String = "",
    /** tvg-chno, when the list gives one */
    val chno: Int = 0,
    /** #EXTVLCOPT lines (http-user-agent, http-referrer …), passed on to the player */
    val vlcOpts: List<String> = emptyList(),
) {
    /** Number on the remote; set when the lists are put together. */
    var number: Int = 0
    val key get() = "$sourceId|$url"
}

data class Programme(val start: Long, val stop: Long, val title: String, val desc: String)

/** Reads M3U/M3U8 playlists the way IPTV lists are written (#EXTINF with tvg-* attributes). */
object M3u {
    class Result(val channels: List<TvChannel>, val epgUrl: String)

    private val attr = Regex("([\\w-]+)=\"([^\"]*)\"")

    fun parse(text: String, sourceId: String): Result {
        val out = ArrayList<TvChannel>()
        var epg = ""
        var info: String? = null
        var group = ""
        val opts = ArrayList<String>()
        for (raw in text.lineSequence()) {
            val line = raw.trim().removePrefix("﻿")
            when {
                line.isEmpty() -> {}
                line.startsWith("#EXTM3U") -> {
                    val a = attr.findAll(line).associate { it.groupValues[1].lowercase() to it.groupValues[2] }
                    epg = (a["url-tvg"] ?: a["x-tvg-url"] ?: "").split(',').first().trim()
                }
                line.startsWith("#EXTINF") -> { info = line; opts.clear(); group = "" }
                line.startsWith("#EXTGRP:") -> group = line.substringAfter(':').trim()
                line.startsWith("#EXTVLCOPT:") -> opts += line.substringAfter(':').trim()
                line.startsWith("#") -> {}
                else -> {
                    val inf = info ?: "#EXTINF:-1,"
                    // the name follows the last comma that is outside the quoted attributes
                    val stripped = attr.replace(inf, "")
                    val name = stripped.substringAfter(',', "").trim()
                    val a = attr.findAll(inf).associate { it.groupValues[1].lowercase() to it.groupValues[2] }
                    out += TvChannel(
                        sourceId = sourceId,
                        name = name.ifEmpty { a["tvg-name"] ?: line.substringAfterLast('/') },
                        url = line,
                        tvgId = a["tvg-id"] ?: "",
                        tvgName = a["tvg-name"] ?: "",
                        logo = a["tvg-logo"] ?: "",
                        group = a["group-title"] ?: group,
                        chno = (a["tvg-chno"] ?: a["channel-number"])?.toIntOrNull() ?: 0,
                        vlcOpts = opts.toList(),
                    )
                    info = null; opts.clear()
                }
            }
        }
        return Result(out, epg)
    }
}

/** Reads an XMLTV guide, keeping only the hours around now. */
object XmlTv {
    class Guide(
        /** programmes by channel id, sorted by start */
        val byId: Map<String, List<Programme>>,
        /** channel ids by lower-case display name, to match lists that only give names */
        val idByName: Map<String, String>,
    )

    private fun time(s: String?): Long {
        if (s.isNullOrBlank()) return 0
        val t = s.trim()
        val fmt = if (t.length > 14) "yyyyMMddHHmmss Z" else "yyyyMMddHHmmss"
        return runCatching { SimpleDateFormat(fmt, Locale.US).parse(if (t.length > 14) t.replace(Regex("\\s+"), " ") else t)!!.time }.getOrDefault(0L)
    }

    fun parse(ins: InputStream, from: Long, until: Long): Guide {
        val p = Xml.newPullParser()
        p.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
        p.setInput(ins, null)
        val byId = HashMap<String, ArrayList<Programme>>()
        val names = HashMap<String, String>()
        var chanId: String? = null
        var progCh: String? = null; var start = 0L; var stop = 0L
        var title = ""; var desc = ""
        var ev = p.eventType
        while (ev != XmlPullParser.END_DOCUMENT) {
            if (ev == XmlPullParser.START_TAG) when (p.name) {
                "channel" -> chanId = p.getAttributeValue(null, "id")
                "display-name" -> if (chanId != null) { val n = p.nextText().trim(); if (n.isNotEmpty()) names.putIfAbsent(n.lowercase(), chanId!!) }
                "programme" -> {
                    progCh = p.getAttributeValue(null, "channel")
                    start = time(p.getAttributeValue(null, "start")); stop = time(p.getAttributeValue(null, "stop"))
                    title = ""; desc = ""
                }
                "title" -> if (progCh != null && title.isEmpty()) title = p.nextText().trim()
                "desc" -> if (progCh != null && desc.isEmpty()) desc = p.nextText().trim()
            } else if (ev == XmlPullParser.END_TAG) when (p.name) {
                "channel" -> chanId = null
                "programme" -> {
                    val c = progCh
                    if (c != null && start in 1 until until && (if (stop > 0) stop else start + 3600_000) > from)
                        byId.getOrPut(c) { ArrayList() } += Programme(start, if (stop > 0) stop else start + 3600_000, title, desc)
                    progCh = null
                }
            }
            ev = p.next()
        }
        byId.values.forEach { l -> l.sortBy { it.start } }
        return Guide(byId, names)
    }
}

/** The user's channel lists, the favourite channels and the last channel watched. */
class TvStore(ctx: Context) {
    private val sp = ctx.getSharedPreferences("tv", Context.MODE_PRIVATE)
    val cacheDir = File(ctx.filesDir, "tv").apply { mkdirs() }

    fun sources(): List<TvSource> {
        val arr = JSONArray(sp.getString("sources", "[]"))
        return (0 until arr.length()).map { TvSource.fromJson(arr.getJSONObject(it)) }
    }

    private fun saveSources(l: List<TvSource>) = sp.edit().putString("sources", JSONArray().apply { l.forEach { put(it.toJson()) } }.toString()).apply()

    fun upsert(s: TvSource) {
        val l = sources().toMutableList()
        val i = l.indexOfFirst { it.id == s.id }
        if (i >= 0) l[i] = s else l += s
        saveSources(l)
    }

    fun delete(id: String) {
        saveSources(sources().filter { it.id != id })
        cacheDir.listFiles()?.filter { it.name.startsWith("$id.") }?.forEach { it.delete() }
    }

    var lastChannel: String
        get() = sp.getString("last", "") ?: ""
        set(v) = sp.edit().putString("last", v).apply()

    fun favorites(): Set<String> = sp.getStringSet("fav", emptySet()) ?: emptySet()
    fun isFavorite(key: String) = key in favorites()
    fun toggleFavorite(key: String): Boolean {
        val s = favorites().toMutableSet()
        val now = if (!s.remove(key)) { s += key; true } else false
        sp.edit().putStringSet("fav", s).apply()
        return now
    }
}

/**
 * Loads the lists and guides (from the network, or the copy saved last time when the network fails),
 * numbers the channels and answers "what is on now".
 */
object TvRepo {
    @Volatile var channels: List<TvChannel> = emptyList(); private set
    @Volatile private var guides: Map<String, XmlTv.Guide> = emptyMap()
    @Volatile var loadedAt = 0L; private set
    /** problems met while loading, by list name */
    @Volatile var problems: List<String> = emptyList(); private set

    /** NAS files are read through the app's own SMB→HTTP bridge. */
    var nasToHttp: (serverId: String, path: String) -> String = { _, _ -> "" }

    private fun open(url: String): InputStream {
        val real = if (url.startsWith("nas:")) url.removePrefix("nas:").let { nasToHttp(it.substringBefore(':'), it.substringAfter(':')) } else url
        var u = URL(real)
        var redirects = 0
        while (true) {
            val c = u.openConnection() as HttpURLConnection
            c.connectTimeout = 10_000; c.readTimeout = 30_000
            c.instanceFollowRedirects = false
            c.setRequestProperty("User-Agent", "SammyPlayer")
            c.setRequestProperty("Accept-Encoding", "gzip")
            val code = c.responseCode
            if (code in 300..399 && redirects < 5) {
                u = URL(u, c.getHeaderField("Location")); redirects++; c.disconnect(); continue
            }
            if (code !in 200..299) { c.disconnect(); throw java.io.IOException("HTTP $code") }
            val raw = c.inputStream.buffered()
            return if (c.contentEncoding == "gzip" || u.path.endsWith(".gz")) GZIPInputStream(raw) else gunzipIfNeeded(raw)
        }
    }

    private fun gunzipIfNeeded(ins: java.io.BufferedInputStream): InputStream {
        ins.mark(2)
        val a = ins.read(); val b = ins.read()
        ins.reset()
        return if (a == 0x1f && b == 0x8b) GZIPInputStream(ins) else ins
    }

    /** Downloads into the cache file; keeps the old copy when that fails. Returns the error, if any. */
    private fun fetch(url: String, into: File): String? = try {
        val tmp = File(into.path + ".part")
        open(url).use { i -> tmp.outputStream().use { o -> i.copyTo(o) } }
        if (tmp.length() == 0L) throw java.io.IOException("空的檔案")
        tmp.renameTo(into); null
    } catch (e: Exception) {
        e.message ?: e.javaClass.simpleName
    }

    /**
     * Reloads everything. [force]: download the lists again even if a fresh copy is saved.
     * Guides are downloaded again after 6 hours.
     */
    fun load(store: TvStore, force: Boolean) {
        val all = ArrayList<TvChannel>()
        val newGuides = HashMap<String, XmlTv.Guide>()
        val errs = ArrayList<String>()
        val now = System.currentTimeMillis()
        for (s in store.sources()) {
            val list = File(store.cacheDir, "${s.id}.m3u")
            if (force || !list.exists() || now - list.lastModified() > 6 * 3600_000L) {
                fetch(s.playlistUrl(), list)?.let { e -> errs += "「${s.name}」頻道清單：$e" + if (list.exists()) "（先用上次存的）" else "" }
            }
            if (!list.exists()) continue
            val r = runCatching { M3u.parse(list.readText(), s.id) }.getOrNull() ?: continue
            all += r.channels
            val epgUrl = s.epgUrl.ifBlank { s.defaultEpg().ifBlank { r.epgUrl } }
            if (epgUrl.isNotBlank()) {
                val g = File(store.cacheDir, "${s.id}.xml")
                if (force || !g.exists() || now - g.lastModified() > 6 * 3600_000L) {
                    fetch(epgUrl, g)?.let { e -> errs += "「${s.name}」節目表：$e" }
                }
                if (g.exists()) runCatching {
                    g.inputStream().buffered().use { newGuides[s.id] = XmlTv.parse(gunzipIfNeeded(it), now - 6 * 3600_000L, now + 36 * 3600_000L) }
                }.onFailure { errs += "「${s.name}」節目表讀不懂：${it.message}" }
            }
        }
        // Numbers: the list's own channel number when it gives one and nobody else took it, else the next free one.
        val used = HashSet<Int>()
        all.filter { it.chno > 0 }.forEach { if (used.add(it.chno)) it.number = it.chno }
        var next = 1
        all.filter { it.number == 0 }.forEach { while (next in used) next++; it.number = next; used += next }
        channels = all.sortedBy { it.number }
        guides = newGuides
        problems = errs
        loadedAt = now
    }

    /** The lists changed: the TV screen loads again when it opens. */
    fun invalidate() { loadedAt = 0 }

    fun programmes(c: TvChannel): List<Programme> {
        val g = guides[c.sourceId] ?: return emptyList()
        g.byId[c.tvgId]?.let { return it }
        val id = g.idByName[c.tvgName.lowercase()] ?: g.idByName[c.name.lowercase()] ?: return emptyList()
        return g.byId[id] ?: emptyList()
    }

    /** What is on now and what comes next. */
    fun nowNext(c: TvChannel, at: Long = System.currentTimeMillis()): Pair<Programme?, Programme?> {
        val l = programmes(c)
        val i = l.indexOfFirst { it.stop > at }
        if (i < 0) return null to null
        val cur = l[i].takeIf { it.start <= at }
        return if (cur != null) cur to l.getOrNull(i + 1) else null to l[i]
    }

    fun upcoming(c: TvChannel, n: Int, at: Long = System.currentTimeMillis()) = programmes(c).filter { it.stop > at }.take(n)
}
