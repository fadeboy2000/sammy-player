package com.mina.sammyplayer.ui

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.mina.sammyplayer.R
import com.mina.sammyplayer.data.HistoryItem
import com.mina.sammyplayer.data.Server

class MainActivity : AppCompatActivity() {
    private lateinit var historyList: RecyclerView
    private lateinit var serverList: RecyclerView
    private lateinit var historyEmpty: TextView
    private var firstResume = true

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        historyList = findViewById(R.id.historyList)
        serverList = findViewById(R.id.serverList)
        historyEmpty = findViewById(R.id.historyEmpty)
        historyList.layoutManager = LinearLayoutManager(this, RecyclerView.HORIZONTAL, false)
        serverList.layoutManager = LinearLayoutManager(this, RecyclerView.HORIZONTAL, false)
        findViewById<View>(R.id.btnSettings).apply {
            focusPop(1.15f)
            setOnClickListener { startActivity(Intent(this@MainActivity, SettingsActivity::class.java)) }
        }
        if (app.servers.all().isEmpty() && savedInstanceState == null) {
            startActivity(Intent(this, ServerEditActivity::class.java))
        }
    }

    override fun onResume() {
        super.onResume()
        findViewById<ImageView>(R.id.appIcon).setImageResource(AppIcons.current(this).preview)
        val hist = app.history.all().filter { app.servers.get(it.serverId) != null }.take(40)
        historyList.adapter = HistoryAdapter(hist)
        historyEmpty.visibility = if (hist.isEmpty()) View.VISIBLE else View.GONE
        historyList.visibility = if (hist.isEmpty()) View.GONE else View.VISIBLE
        findViewById<View>(R.id.historyHint).visibility = if (hist.isEmpty()) View.GONE else View.VISIBLE
        serverList.adapter = ServerAdapter(app.servers.all())
        // Most visible spot: focus the latest history card.
        historyList.post {
            if (hist.isNotEmpty()) {
                historyList.scrollToPosition(0)
                historyList.post { historyList.findViewHolderForAdapterPosition(0)?.itemView?.requestFocus() }
            } else serverList.post { serverList.findViewHolderForAdapterPosition(0)?.itemView?.requestFocus() }
        }
        firstResume = false
    }

    private val cardColors = intArrayOf(0xFFE0472F.toInt(), 0xFF3F6FA8.toInt(), 0xFF8DB255.toInt(), 0xFFF2A93B.toInt(), 0xFFE7A1B0.toInt(), 0xFF9079B6.toInt())

    private fun play(h: HistoryItem, fromStart: Boolean) {
        startActivity(Intent(this, PlayerActivity::class.java).apply {
            putExtra(PlayerActivity.EXTRA_SERVER, h.serverId)
            putExtra(PlayerActivity.EXTRA_PATH, h.path)
            putExtra(PlayerActivity.EXTRA_RESUME, if (fromStart) PlayerActivity.RESUME_NO else PlayerActivity.RESUME_YES)
        })
    }

    inner class HistoryAdapter(private val items: List<HistoryItem>) : RecyclerView.Adapter<HistoryAdapter.VH>() {
        inner class VH(v: View) : RecyclerView.ViewHolder(v) {
            val thumb: View = v.findViewById(R.id.thumb)
            val icon: ImageView = v.findViewById(R.id.thumbIcon)
            val badge: TextView = v.findViewById(R.id.badge)
            val progress: ProgressBar = v.findViewById(R.id.progress)
            val title: TextView = v.findViewById(R.id.title)
            val sub: TextView = v.findViewById(R.id.sub)
        }

        override fun onCreateViewHolder(p: ViewGroup, t: Int) =
            VH(LayoutInflater.from(p.context).inflate(R.layout.item_history, p, false).apply { focusPop(1.07f) })

        override fun getItemCount() = items.size

        override fun onBindViewHolder(h: VH, i: Int) {
            val it = items[i]
            val color = cardColors[Math.floorMod(it.folder.hashCode(), cardColors.size)]
            h.thumb.background = android.graphics.drawable.GradientDrawable().apply { cornerRadius = 14f; setColor(color) }
            h.title.text = it.name.substringBeforeLast('.')
            val server = app.servers.get(it.serverId)
            val folderName = it.folder.substringAfterLast('/')
            h.sub.text = "${fmtAgo(it.updatedAt)} · ${server?.displayName ?: ""} / $folderName"
            if (it.finished) {
                h.badge.text = "✔ 已看完"; h.progress.progress = 1000; h.icon.setImageResource(R.drawable.ic_refresh)
            } else {
                h.badge.text = if (it.duration > 0) "${fmtTime(it.position)} / ${fmtTime(it.duration)}" else fmtTime(it.position)
                h.progress.progress = if (it.duration > 0) (it.position * 1000 / it.duration).toInt() else 0
                h.icon.setImageResource(R.drawable.ic_play)
            }
            h.icon.imageTintList = android.content.res.ColorStateList.valueOf(Color.parseColor("#1B1B22"))
            h.itemView.setOnClickListener { _ -> play(it, it.finished) }
            h.itemView.setOnLongClickListener { _ ->
                pickList(it.name, listOf("▶ 繼續播放", "⏮ 從頭播放", "📁 開啟所在資料夾", "🗑 刪除這筆紀錄", "🧹 清除全部紀錄")) { c ->
                    when (c) {
                        0 -> play(it, false)
                        1 -> play(it, true)
                        2 -> startActivity(Intent(this@MainActivity, BrowserActivity::class.java)
                            .putExtra(BrowserActivity.EXTRA_SERVER, it.serverId).putExtra(BrowserActivity.EXTRA_PATH, it.folder)
                            .putExtra(BrowserActivity.EXTRA_FOCUS, it.name))
                        3 -> { app.history.remove(it.key); onResume() }
                        4 -> confirm("清除全部紀錄", "確定要清除所有播放紀錄嗎？") { app.history.clear(); onResume() }
                    }
                }
                true
            }
        }
    }

    inner class ServerAdapter(private val items: List<Server>) : RecyclerView.Adapter<ServerAdapter.VH>() {
        inner class VH(v: View) : RecyclerView.ViewHolder(v) {
            val icon: ImageView = v.findViewById(R.id.icon)
            val title: TextView = v.findViewById(R.id.title)
            val sub: TextView = v.findViewById(R.id.sub)
        }

        override fun onCreateViewHolder(p: ViewGroup, t: Int) =
            VH(LayoutInflater.from(p.context).inflate(R.layout.item_server, p, false).apply { focusPop(1.08f) })

        override fun getItemCount() = items.size + 1

        override fun onBindViewHolder(h: VH, i: Int) {
            if (i == items.size) {
                h.icon.setImageResource(R.drawable.ic_add)
                h.icon.imageTintList = android.content.res.ColorStateList.valueOf(Color.parseColor("#E0472F"))
                h.title.text = "新增 NAS"; h.sub.text = "SMB 共用資料夾"
                h.itemView.setOnClickListener { startActivity(Intent(this@MainActivity, ServerEditActivity::class.java)) }
                h.itemView.setOnLongClickListener(null)
                return
            }
            val s = items[i]
            h.icon.setImageResource(R.drawable.ic_nas)
            h.icon.imageTintList = android.content.res.ColorStateList.valueOf(Color.parseColor("#5DB7C8"))
            h.title.text = s.displayName
            h.sub.text = (s.host + if (s.share.isNotBlank()) "/" + s.share else "")
            h.itemView.setOnClickListener {
                startActivity(Intent(this@MainActivity, BrowserActivity::class.java).putExtra(BrowserActivity.EXTRA_SERVER, s.id))
            }
            h.itemView.setOnLongClickListener {
                pickList(s.displayName, listOf("✏ 編輯連線設定", "🏠 從最上層開始瀏覽", "🗑 刪除這台 NAS")) { c ->
                    when (c) {
                        0 -> startActivity(Intent(this@MainActivity, ServerEditActivity::class.java).putExtra(ServerEditActivity.EXTRA_ID, s.id))
                        1 -> startActivity(Intent(this@MainActivity, BrowserActivity::class.java)
                            .putExtra(BrowserActivity.EXTRA_SERVER, s.id).putExtra(BrowserActivity.EXTRA_PATH, ""))
                        2 -> confirm("刪除 NAS", "確定刪除「${s.displayName}」的連線設定？") {
                            app.servers.delete(s.id); app.smb.forget(s.id); onResume()
                        }
                    }
                }
                true
            }
        }
    }
}
