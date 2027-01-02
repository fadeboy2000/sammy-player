package com.mina.sammymusic.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.util.Log
import com.hierynomus.smbj.share.File
import com.mina.sammymusic.smb.Media
import com.mina.sammymusic.smb.SmbManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

/** A NAS file read in blocks, so that walking through a tag does not cost a round trip per field. */
class SmbBytes(private val file: File, override val size: Long) : ByteSource {
    private val cache = LinkedHashMap<Long, ByteArray>()

    private fun fetch(pos: Long, len: Int): ByteArray {
        val want = minOf(len.toLong(), size - pos).coerceAtLeast(0).toInt()
        val b = ByteArray(want); var n = 0
        while (n < want) { val r = file.read(b, pos + n, n, want - n); if (r <= 0) break; n += r }
        return if (n == want) b else b.copyOf(n)
    }

    override fun read(pos: Long, len: Int): ByteArray {
        if (len > BLOCK) return fetch(pos, len)
        val out = java.io.ByteArrayOutputStream(len)
        var p = pos
        while (out.size() < len && p < size) {
            val k = p / BLOCK
            val b = cache.getOrPut(k) { if (cache.size >= 4) cache.remove(cache.keys.first()); fetch(k * BLOCK, BLOCK) }
            val at = (p - k * BLOCK).toInt()
            if (at >= b.size) break
            val n = minOf(len - out.size(), b.size - at)
            out.write(b, at, n); p += n
        }
        return out.toByteArray()
    }

    private companion object { const val BLOCK = 32 * 1024 }
}

/**
 * The songs in the chosen NAS folders. A scan first lists every file, guessing artist/album/title from the
 * folder names so that everything can be browsed at once, then reads the tags of new and changed files.
 */
class Library(ctx: Context, private val smb: SmbManager, private val settings: SettingsStore, private val scope: CoroutineScope) {
    private val db = object : SQLiteOpenHelper(ctx, "library.db", null, 1) {
        override fun onCreate(d: SQLiteDatabase) = d.execSQL(
            "CREATE TABLE tracks(uri TEXT PRIMARY KEY, size INTEGER, mtime INTEGER, tagged INTEGER, title TEXT, artist TEXT, " +
                "album TEXT, genre TEXT, year INTEGER, no INTEGER, dur INTEGER, art TEXT, added INTEGER)")
        override fun onUpgrade(d: SQLiteDatabase, a: Int, b: Int) {}
    }

    class Entry(val track: Track, val size: Long, val mtime: Long, val tagged: Boolean, val added: Long) {
        val key by lazy { Han.key(track.title, track.artist, track.album) }
    }

    val entries = MutableStateFlow<List<Entry>>(emptyList())
    /** What the scan is doing, or null when none is running. */
    val status = MutableStateFlow<String?>(null)
    /** Why the last scan stopped early. */
    val problem = MutableStateFlow<String?>(null)
    private var job: Job? = null

    init { scope.launch(Dispatchers.IO) { reload() } }

    private fun reload() {
        val l = ArrayList<Entry>()
        db.readableDatabase.rawQuery("SELECT uri,size,mtime,tagged,title,artist,album,genre,year,no,dur,art,added FROM tracks", null).use { c ->
            while (c.moveToNext()) l += Entry(
                Track(c.getString(0), Source.NAS, c.getString(4), c.getString(5), c.getString(6), c.getString(7), c.getInt(8), c.getInt(9), c.getLong(10), c.getString(11)),
                c.getLong(1), c.getLong(2), c.getInt(3) == 1, c.getLong(12),
            )
        }
        // A scan that finds nothing new must not make every page sort and draw itself again.
        val old = entries.value
        if (l.size == old.size && l.indices.all { l[it].track == old[it].track && l[it].tagged == old[it].tagged && l[it].size == old[it].size && l[it].mtime == old[it].mtime }) return
        entries.value = l
    }

    fun scan() {
        job?.cancel()
        val roots = settings.roots
        job = scope.launch(Dispatchers.IO) {
            problem.value = null
            try { run(roots) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
                Log.w("Library", "scan", e); problem.value = e.message ?: e.javaClass.simpleName
            }
            reload(); status.value = null
        }
    }

    private suspend fun run(roots: List<String>) {
        val ctx = kotlin.coroutines.coroutineContext
        val d = db.writableDatabase
        val known = HashMap<String, Entry>()
        reload(); entries.value.forEach { known[it.track.uri] = it }
        val found = HashSet<String>()
        val todo = ArrayList<Pair<String, SmbEntry>>()
        status.value = "正在找歌…"
        for (root in roots) {
            val sid = root.substringBefore('/'); val top = root.substringAfter('/')
            val server = smb.server(sid)
            val dirs = ArrayDeque(listOf(top))
            while (dirs.isNotEmpty()) {
                ctx.ensureActive()
                val dir = dirs.removeFirst()
                // A folder that cannot be opened is skipped, but the chosen folder itself must be readable:
                // otherwise a sleeping NAS would look like an empty library.
                val list = try { smb.list(server, dir) } catch (e: Exception) { if (dir == top) throw e; Log.w("Library", dir, e); markKept(known, found, sid, dir); continue }
                val cover = list.firstOrNull { !it.isDir && it.name.lowercase() in COVERS }?.let { Track.smbUri(sid, it.path) } ?: ""
                d.beginTransaction()
                try {
                    for (e in list) {
                        if (e.isDir) { if (!e.name.startsWith("@") && e.name != "#recycle") dirs += e.path; continue }
                        if (!Media.isAudio(e.name)) continue
                        val uri = Track.smbUri(sid, e.path)
                        if (!found.add(uri)) continue
                        val old = known[uri]
                        if (old != null && old.size == e.size && old.mtime == e.mtime) { if (!old.tagged) todo += uri to e; continue }
                        put(d, guess(uri, e.path, top).copy(art = cover), e, false, old?.added ?: System.currentTimeMillis())
                        todo += uri to e
                    }
                    d.setTransactionSuccessful()
                } finally { d.endTransaction() }
                status.value = "正在找歌… ${found.size} 首"
            }
        }
        for (u in known.keys) if (u !in found) d.delete("tracks", "uri=?", arrayOf(u))
        reload()
        val now = entries.value.associateBy { it.track.uri }
        todo.forEachIndexed { i, (uri, e) ->
            ctx.ensureActive()
            val sid = uri.substring(6).substringBefore('/')
            val cur = now[uri] ?: return@forEachIndexed
            try {
                smb.openFile(smb.server(sid), e.path).use { f ->
                    put(d, merge(cur.track, TagReader(SmbBytes(f, e.size)).read()), e, true, cur.added)
                }
            } catch (x: Exception) { Log.w("Library", e.path, x) }
            if (i % 10 == 0) status.value = "讀取歌曲資訊 ${i + 1}/${todo.size}"
            if (i % 300 == 299) reload()
        }
    }

    /** Songs below an unreadable folder stay in the library. */
    private fun markKept(known: Map<String, Entry>, found: MutableSet<String>, sid: String, dir: String) {
        val p = Track.smbUri(sid, dir) + "/"
        known.keys.filterTo(found) { it.startsWith(p) }
    }

    private fun put(d: SQLiteDatabase, t: Track, e: SmbEntry, tagged: Boolean, added: Long) {
        d.insertWithOnConflict("tracks", null, ContentValues().apply {
            put("uri", t.uri); put("size", e.size); put("mtime", e.mtime); put("tagged", if (tagged) 1 else 0)
            put("title", t.title); put("artist", t.artist); put("album", t.album); put("genre", t.genre)
            put("year", t.year); put("no", t.trackNo); put("dur", t.durationMs); put("art", t.art); put("added", added)
        }, SQLiteDatabase.CONFLICT_REPLACE)
    }

    // ---- grouping ----

    fun tracks() = entries.value.map { it.track }
    fun search(q: String) = entries.value.filter { Han.matches(it.key, q) }.map { it.track }

    @Volatile private var shelved: Shelves? = null
    /** The library sorted into groups. With thousands of songs that takes a while: never ask for a group on the main thread. */
    fun shelves(): Shelves { val e = entries.value; return shelved?.takeIf { it.entries === e } ?: Shelves(e).also { shelved = it } }

    /** One state of the library; each kind of group is worked out when it is first needed. */
    class Shelves(val entries: List<Entry>) {
        val artists by lazy { group({ it.artist.ifBlank { UNKNOWN_ARTIST } }, ::count) }
        val genres by lazy { val names = HashMap<String, String>(); group({ names.getOrPut(it.genre) { genreLabel(it.genre) } }, ::count) }
        val years by lazy { group({ if (it.year > 0) "${it.year / 10 * 10} 年代" else "年份不明" }, ::count).sortedByDescending { it.name } }
        val albums by lazy { group({ it.album.ifBlank { UNKNOWN_ALBUM } }, ::singers) }

        /** The newest albums; only these are sorted, not the whole library. */
        val recent by lazy {
            entries.filter { it.track.album.isNotBlank() }.groupBy { it.track.album }.entries
                .sortedByDescending { (_, l) -> l.maxOf { it.added } }.take(20)
                .map { (k, l) -> l.map { it.track }.let { Group(k, singers(it), it.sortedWith(ORDER)) } }
        }

        private fun count(l: List<Track>) = "${l.size} 首"
        private fun singers(l: List<Track>) = l.mapTo(HashSet()) { it.artist }.let { if (it.size == 1) it.first() else "合輯" }
        private fun group(key: (Track) -> String, sub: (List<Track>) -> String): List<Group> =
            entries.map { it.track }.groupBy(key).map { (k, l) -> Group(k, sub(l), l.sortedWith(ORDER)) }.sortedWith(compareBy(Media.naturalOrder) { it.name })
    }

    companion object {
        /** "Jazz" and "爵士" are one category. */
        fun genreLabel(g: String) = com.mina.sammymusic.net.Audius.GENRES.firstOrNull { it.first.equals(g, true) || it.first.split('/').any { p -> p.equals(g, true) } }?.second ?: g.ifBlank { "未分類" }

        const val UNKNOWN_ARTIST = "未知歌手"
        const val UNKNOWN_ALBUM = "未知專輯"
        private val ORDER = compareBy<Track> { it.artist }.thenBy { it.album }.thenBy { it.trackNo }.thenBy(Media.naturalOrder) { it.title }
        private val COVERS = setOf("cover.jpg", "folder.jpg", "front.jpg", "cover.png", "folder.png", "front.png", "cover.jpeg", "folder.jpeg", "albumart.jpg")
        private val NUMBERED = Regex("^(\\d{1,3})\\s*[-._、 ]\\s*(.+)$")

        /** ".../歌手/專輯/01 - 歌名.mp3" or "歌手 - 歌名.mp3"; folders above [top] say nothing about the song. */
        fun guess(uri: String, path: String, top: String): Track {
            val dirs = path.removePrefix(top).trim('/').split('/').dropLast(1)
            var name = Media.baseName(path.substringAfterLast('/')); var no = 0
            NUMBERED.find(name)?.let { no = it.groupValues[1].toInt(); name = it.groupValues[2] }
            var artist = dirs.getOrElse(dirs.size - 2) { "" }
            val dash = name.split(" - ", limit = 2)
            if (dash.size == 2) { artist = dash[0].trim(); name = dash[1].trim() }
            return Track(uri, Source.NAS, name.trim(), artist, dirs.lastOrNull() ?: "", trackNo = no)
        }

        fun merge(g: Track, t: Tags) = g.copy(
            title = t.title.ifBlank { g.title }, artist = t.artist.ifBlank { t.albumArtist.ifBlank { g.artist } }, album = t.album.ifBlank { g.album },
            genre = t.genre, year = t.year, trackNo = if (t.track > 0) t.track else g.trackNo, durationMs = t.durationMs,
            art = if (t.hasPicture) g.uri else g.art,
        )
    }
}
