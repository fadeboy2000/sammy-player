package com.mina.sammyplayer.ui

import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.os.Bundle
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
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

class BrowserActivity : AppCompatActivity() {
    private lateinit var server: Server
    private lateinit var list: RecyclerView
    private lateinit var loading: View
    private lateinit var errorBox: View
    private lateinit var playAll: View
    private var rootPath = ""
    private var path = ""
    private var entries: List<SmbEntry> = emptyList()
    private val focusMemory = HashMap<String, String>()   // folder -> last focused child name
    private var loadJob: Job? = null
    private var pendingFocus: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_browser)
        server = app.servers.get(intent.getStringExtra(EXTRA_SERVER) ?: "") ?: run { finish(); return }
        list = findViewById(R.id.list)
        loading = findViewById(R.id.loading)
        errorBox = findViewById(R.id.errorBox)
        playAll = findViewById(R.id.btnPlayAll)
        list.layoutManager = LinearLayoutManager(this)
        list.itemAnimator = null
        findViewById<TextView>(R.id.title).text = server.displayName
        listOf(R.id.btnHome, R.id.btnRefresh).forEach { findViewById<View>(it).focusPop(1.15f) }
        listOf(R.id.btnRetry, R.id.btnEdit, R.id.btnPlayAll).forEach { findViewById<View>(it).focusPop(1.08f) }
        findViewById<View>(R.id.btnHome).setOnClickListener { finish() }
        findViewById<View>(R.id.btnRefresh).setOnClickListener { load(path) }
        findViewById<View>(R.id.btnRetry).setOnClickListener { load(path) }
        findViewById<View>(R.id.btnEdit).setOnClickListener {
            startActivity(Intent(this, ServerEditActivity::class.java).putExtra(ServerEditActivity.EXTRA_ID, server.id)); finish()
        }
        playAll.setOnClickListener { entries.firstOrNull { !it.isDir }?.let { openVideo(it, askResume = true) } }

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

    private fun load(p: String) {
        loadJob?.cancel()
        path = p
        findViewById<TextView>(R.id.path).text = if (p.isEmpty()) "\\\\${server.host}" else "\\\\${server.host}\\${p.replace('/', '\\')}"
        loading.visibility = View.VISIBLE; errorBox.visibility = View.GONE
        loadJob = lifecycleScope.launch {
            val res = withContext(Dispatchers.IO) {
                runCatching {
                    if (p.isEmpty()) app.smb.listShares(server)
                    else app.smb.list(server, p)
                        .filter { it.isDir || Media.isVideo(it.name) }
                        .sortedWith(compareBy<SmbEntry> { !it.isDir }.thenComparator { a, b -> Media.naturalOrder.compare(a.name, b.name) })
                }
            }
            loading.visibility = View.GONE
            res.onSuccess { l ->
                entries = l
                app.servers.setLastFolder(server.id, p)
                list.adapter = Adapter()
                playAll.visibility = if (l.count { !it.isDir } > 1) View.VISIBLE else View.GONE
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

    inner class Adapter : RecyclerView.Adapter<Adapter.VH>() {
        inner class VH(v: View) : RecyclerView.ViewHolder(v) {
            val icon: ImageView = v.findViewById(R.id.icon)
            val title: TextView = v.findViewById(R.id.title)
            val meta: TextView = v.findViewById(R.id.meta)
            val progress: ProgressBar = v.findViewById(R.id.progress)
        }

        override fun onCreateViewHolder(p: ViewGroup, t: Int) =
            VH(LayoutInflater.from(p.context).inflate(R.layout.item_file, p, false).apply { focusPop(1.02f) })

        override fun getItemCount() = entries.size

        override fun onBindViewHolder(h: VH, i: Int) {
            val e = entries[i]
            h.title.text = e.name
            if (e.isDir) {
                h.icon.setImageResource(if (e.isShare) R.drawable.ic_nas else R.drawable.ic_folder)
                h.icon.imageTintList = ColorStateList.valueOf(Color.parseColor(if (e.isShare) "#5DB7C8" else "#EBB54A"))
                h.meta.text = ""
                h.progress.visibility = View.GONE
                h.itemView.setOnClickListener { focusMemory[path] = e.name; load(e.path) }
            } else {
                h.icon.setImageResource(R.drawable.ic_movie)
                h.icon.imageTintList = ColorStateList.valueOf(Color.parseColor("#E0472F"))
                val hist = app.history.get(server.id, e.path)
                when {
                    hist == null -> { h.meta.text = fmtSize(e.size); h.progress.visibility = View.GONE }
                    hist.finished -> { h.meta.text = "✔ 看完了 · ${fmtSize(e.size)}"; h.progress.visibility = View.VISIBLE; h.progress.progress = 1000 }
                    else -> {
                        h.meta.text = "看到 ${fmtTime(hist.position)} · ${fmtSize(e.size)}"
                        h.progress.visibility = View.VISIBLE
                        h.progress.progress = if (hist.duration > 0) (hist.position * 1000 / hist.duration).toInt() else 0
                    }
                }
                h.itemView.setOnClickListener { openVideo(e, askResume = true) }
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
