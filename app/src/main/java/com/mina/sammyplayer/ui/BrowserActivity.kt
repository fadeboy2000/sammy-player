package com.mina.sammyplayer.ui

import android.content.Intent
import android.os.Bundle
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.mina.sammyplayer.R
import com.mina.sammyplayer.data.Server
import com.mina.sammyplayer.data.SmbEntry
import com.mina.sammyplayer.smb.Media
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** A folder on the NAS: rows in 黃銅劇院 and 剪紙戲台, two columns of rows in 藍圖工坊, tiles in 霓虹夜幕 and 像素街機. */
class BrowserActivity : ThemedActivity() {
    private lateinit var server: Server
    private lateinit var list: RecyclerView
    private lateinit var loading: View
    private lateinit var errorBox: View
    private lateinit var playAll: View
    private lateinit var favBtn: TextView
    private var rootPath = ""
    private var path = ""
    private var entries: List<SmbEntry> = emptyList()
    private val focusMemory = HashMap<String, String>()   // folder -> last focused child name
    private var loadJob: Job? = null
    private var pendingFocus: String? = null
    private val tiles get() = style.browse == Themes.Browse.GRID3 || style.browse == Themes.Browse.GRID4
    /** episode numbers in front of the videos */
    private val numbered get() = style.key == "paper" || style.key == "blueprint" || style.key == "pixel"

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_browser)
        server = app.servers.get(intent.getStringExtra(EXTRA_SERVER) ?: "") ?: run { finish(); return }
        list = findViewById(R.id.list)
        loading = findViewById(R.id.loading)
        errorBox = findViewById(R.id.errorBox)
        playAll = findViewById(R.id.btnPlayAll)
        favBtn = findViewById(R.id.btnFav)
        list.layoutManager = when (style.browse) {
            Themes.Browse.LIST -> LinearLayoutManager(this)
            Themes.Browse.LIST2 -> GridLayoutManager(this, 2)
            Themes.Browse.GRID3 -> GridLayoutManager(this, 3)
            Themes.Browse.GRID4 -> GridLayoutManager(this, 4)
        }
        list.itemAnimator = null
        findViewById<TextView>(R.id.title).text = server.displayName
        listOf(R.id.btnHome, R.id.btnRefresh).forEach { findViewById<View>(it).focusPop(1.15f) }
        listOf(R.id.btnRetry, R.id.btnEdit, R.id.btnPlayAll, R.id.btnFav).forEach { findViewById<View>(it).focusPop(1.08f) }
        findViewById<View>(R.id.btnHome).setOnClickListener { finish() }
        findViewById<View>(R.id.btnRefresh).setOnClickListener { load(path) }
        findViewById<View>(R.id.btnRetry).setOnClickListener { load(path) }
        findViewById<View>(R.id.btnEdit).setOnClickListener {
            startActivity(Intent(this, ServerEditActivity::class.java).putExtra(ServerEditActivity.EXTRA_ID, server.id)); finish()
        }
        favBtn.setOnClickListener { toggleFavorite(path) }
        playAll.setOnClickListener { entries.firstOrNull { !it.isDir && Media.isVideo(it.name) }?.let { openVideo(it, askResume = true) } }

        rootPath = server.share
        val start = intent.getStringExtra(EXTRA_PATH) ?: app.servers.lastFolder(server.id) ?: rootPath
        pendingFocus = intent.getStringExtra(EXTRA_FOCUS)
        load(if (start.startsWith(rootPath)) start else rootPath)
    }

    override fun onResume() {
        super.onResume()
        // refresh progress bars after returning from the player
        list.adapter?.notifyDataSetChanged()
    }

    /** The header button shows whether the folder on screen is a favourite. */
    private fun updateFavButton() {
        favBtn.visibility = if (path.isEmpty()) View.GONE else View.VISIBLE
        favBtn.text = if (app.favorites.contains(server.id, path)) "★ 已加入最愛" else "☆ 加入最愛"
    }

    private fun toggleFavorite(p: String) {
        if (p.isEmpty()) return
        val on = app.favorites.toggle(server.id, p)
        toast(if (on) "★ 已加入最愛，首頁看得到「${p.substringAfterLast('/')}」" else "已從最愛移除「${p.substringAfterLast('/')}」")
        updateFavButton()
        // only the changed row: rebinding everything would drop the focus to the header
        entries.indexOfFirst { it.path == p }.takeIf { it >= 0 }?.let { list.adapter?.notifyItemChanged(it) }
    }

    private fun load(p: String) {
        loadJob?.cancel()
        path = p
        updateFavButton()
        findViewById<TextView>(R.id.path).text = if (p.isEmpty()) "\\\\${server.host}" else "\\\\${server.host}\\${p.replace('/', '\\')}"
        findViewById<ImageView>(R.id.folderIcon).setImageResource(if (p.isEmpty()) R.drawable.ic_nas else R.drawable.ic_folder)
        findViewById<TextView>(R.id.count).text = ""
        loading.visibility = View.VISIBLE; errorBox.visibility = View.GONE
        loadJob = lifecycleScope.launch {
            val res = withContext(Dispatchers.IO) {
                runCatching {
                    if (p.isEmpty()) app.smb.listShares(server)
                    else app.smb.list(server, p)
                        .filter { it.isDir || Media.isVideo(it.name) || Media.isPlaylist(it.name) }
                        .sortedWith(compareBy<SmbEntry> { !it.isDir }.thenBy { Media.isPlaylist(it.name) }.thenComparator { a, b -> Media.naturalOrder.compare(a.name, b.name) })
                }
            }
            loading.visibility = View.GONE
            res.onSuccess { l ->
                entries = l
                app.servers.setLastFolder(server.id, p)
                list.adapter = Adapter()
                playAll.visibility = if (l.count { !it.isDir && Media.isVideo(it.name) } > 1) View.VISIBLE else View.GONE
                val nDirs = l.count { it.isDir }; val nVideos = l.count { !it.isDir && Media.isVideo(it.name) }
                findViewById<TextView>(R.id.count).text = listOfNotNull(
                    if (nVideos > 0) "$nVideos 部影片" else null,
                    if (nDirs > 0) (if (p.isEmpty()) "$nDirs 個共用資料夾" else "$nDirs 個資料夾") else null,
                ).joinToString(" · ")
                if (l.isEmpty()) {
                    errorBox.visibility = View.VISIBLE
                    findViewById<TextView>(R.id.errorText).text = "這個資料夾裡沒有影片 🙈\n按「返回」回上一層"
                    findViewById<View>(R.id.btnEdit).visibility = View.GONE
                    findViewById<View>(R.id.btnRetry).requestFocus()
                } else {
                    val want = pendingFocus ?: focusMemory[p]
                    pendingFocus = null
                    val idx = l.indexOfFirst { it.name == want }.coerceAtLeast(0)
                    list.scrollToPosition(idx)
                    list.post { list.findViewHolderForAdapterPosition(idx)?.itemView?.requestFocus() ?: list.requestFocus() }
                }
            }.onFailure { e ->
                if (p.isNotEmpty() && p != rootPath && e.message?.contains("STATUS_OBJECT") == true) { load(rootPath); return@onFailure }
                entries = emptyList(); list.adapter = Adapter()
                errorBox.visibility = View.VISIBLE
                findViewById<View>(R.id.btnEdit).visibility = View.VISIBLE
                findViewById<TextView>(R.id.errorText).text = "連不上 NAS 😵\n${e.message ?: e.javaClass.simpleName}"
                findViewById<View>(R.id.btnRetry).requestFocus()
            }
        }
    }

    private fun parentOf(p: String) = if (p.contains('/')) p.substringBeforeLast('/') else ""

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode == KeyEvent.KEYCODE_BACK && path != rootPath && path.isNotEmpty()) {
            val child = path.substringAfterLast('/')
            val parent = parentOf(path)
            focusMemory[parent] = child
            load(if (parent.length < rootPath.length) rootPath else parent)
            return true
        }
        if (keyCode == KeyEvent.KEYCODE_BACK && path.isEmpty() && rootPath.isNotEmpty()) { load(rootPath); return true }
        return super.onKeyDown(keyCode, event)
    }

    private fun openVideo(e: SmbEntry, askResume: Boolean) {
        focusMemory[path] = e.name
        startActivity(Intent(this, PlayerActivity::class.java).apply {
            putExtra(PlayerActivity.EXTRA_SERVER, server.id)
            putExtra(PlayerActivity.EXTRA_PATH, e.path)
            putExtra(PlayerActivity.EXTRA_RESUME, if (askResume) PlayerActivity.RESUME_ASK else PlayerActivity.RESUME_YES)
        })
    }

    /** An .m3u/.m3u8 file on the NAS becomes a channel list of 電視 (read again from the NAS on every refresh). */
    private fun importPlaylist(e: SmbEntry) {
        val url = com.mina.sammyplayer.data.TvSource.nasUrl(server.id, e.path)
        val have = app.tv.sources().firstOrNull { it.url == url }
        confirm("匯入電視頻道清單", "把「${e.name}」加入電視的頻道清單？" + if (have != null) "\n（已經加過了，會更新它）" else "", "匯入並開啟電視") {
            app.tv.upsert(com.mina.sammyplayer.data.TvSource(id = have?.id ?: java.util.UUID.randomUUID().toString(),
                name = Media.baseName(e.name), kind = com.mina.sammyplayer.data.TvSource.KIND_M3U, url = url, epgUrl = have?.epgUrl ?: ""))
            com.mina.sammyplayer.data.TvRepo.invalidate()
            startActivity(Intent(this, TvActivity::class.java))
        }
    }

    inner class Adapter : RecyclerView.Adapter<Adapter.VH>() {
        inner class VH(v: View) : RecyclerView.ViewHolder(v) {
            val icon: ImageView = v.findViewById(R.id.icon)
            val title: TextView = v.findViewById(R.id.title)
            val meta: TextView = v.findViewById(R.id.meta)
            val progress: ProgressBar = v.findViewById(R.id.progress)
            val idx: TextView = v.findViewById(R.id.idx)
        }

        private val firstVideo = entries.indexOfFirst { !it.isDir }

        override fun onCreateViewHolder(p: ViewGroup, t: Int): VH {
            val v = LayoutInflater.from(p.context).inflate(if (tiles) R.layout.item_file_tile else R.layout.item_file, p, false)
            when (style.key) {
                "paper" -> v.focusSlide(dp(8f))
                "blueprint" -> {}
                "neon", "pixel" -> v.focusPop(1.06f)
                else -> v.focusPop(1.02f)
            }
            val h = VH(v)
            if (style.browse == Themes.Browse.LIST2) {
                // Half-width rows: the size and progress line goes under the name, so the name keeps the width.
                (h.meta.parent as ViewGroup).removeView(h.meta)
                (h.title.parent as ViewGroup).addView(h.meta, 1,
                    LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(2f).toInt() })
            }
            return h
        }

        override fun getItemCount() = entries.size

        override fun onBindViewHolder(h: VH, i: Int) {
            val e = entries[i]
            h.title.text = e.name
            h.idx.visibility = when {
                !numbered -> View.GONE
                e.isDir -> if (tiles) View.GONE else View.INVISIBLE
                else -> View.VISIBLE
            }
            if (!e.isDir) h.idx.text = if (style.key == "pixel") "No.${i - firstVideo + 1}" else "%02d".format(i - firstVideo + 1)
            val twoCols = style.browse == Themes.Browse.LIST2
            val noBar = if (twoCols) View.INVISIBLE else View.GONE   // side-by-side rows keep one height
            if (e.isDir) {
                h.icon.setImageResource(if (e.isShare) R.drawable.ic_nas else R.drawable.ic_folder)
                h.icon.imageTintList = ContextCompat.getColorStateList(this@BrowserActivity, if (e.isShare) R.color.c_accent2_focus else R.color.c_accent3_focus)
                val fav = app.favorites.contains(server.id, e.path)
                h.meta.text = when {
                    fav -> "★ 最愛"
                    !tiles && !twoCols -> ""
                    e.isShare -> "共用資料夾"
                    else -> "資料夾"
                }
                h.progress.visibility = noBar
                h.itemView.setOnClickListener { focusMemory[path] = e.name; load(e.path) }
                h.itemView.setOnLongClickListener {
                    whenKeyReleased {
                        pickList(e.name, listOf("📂 開啟資料夾", if (fav) "☆ 從最愛移除" else "★ 加入最愛")) { c ->
                            when (c) {
                                0 -> { focusMemory[path] = e.name; load(e.path) }
                                1 -> toggleFavorite(e.path)
                            }
                        }
                    }
                    true
                }
                return
            } else {
                h.icon.setImageResource(R.drawable.ic_movie)
                h.icon.imageTintList = ContextCompat.getColorStateList(this@BrowserActivity, R.color.c_accent_focus)
                val hist = app.history.get(server.id, e.path)
                when {
                    hist == null -> { h.meta.text = fmtSize(e.size); h.progress.visibility = noBar }
                    hist.finished -> { h.meta.text = "✔ 看完了 · ${fmtSize(e.size)}"; h.progress.visibility = View.VISIBLE; h.progress.progress = 1000 }
                    else -> {
                        h.meta.text = "看到 ${fmtTime(hist.position)} · ${fmtSize(e.size)}"
                        h.progress.visibility = View.VISIBLE
                        h.progress.progress = if (hist.duration > 0) (hist.position * 1000 / hist.duration).toInt() else 0
                    }
                }
                h.itemView.setOnClickListener { openVideo(e, askResume = true) }
                if (Media.isPlaylist(e.name)) {
                    h.icon.setImageResource(R.drawable.ic_tv)
                    h.meta.text = "電視頻道清單"
                    h.progress.visibility = noBar
                    h.itemView.setOnClickListener { importPlaylist(e) }
                }
            }
            h.itemView.setOnLongClickListener(null)
        }
    }

    companion object {
        const val EXTRA_SERVER = "server"
        const val EXTRA_PATH = "path"
        const val EXTRA_FOCUS = "focus"
    }
}
