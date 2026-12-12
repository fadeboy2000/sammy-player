package com.mina.sammyplayer.ui

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Rect
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.mina.sammyplayer.R
import com.mina.sammyplayer.data.Favorite
import com.mina.sammyplayer.data.HistoryItem
import com.mina.sammyplayer.data.Server

/**
 * Home: the play history (the most visible spot), the favourite folders under it, and the NAS list. Every style has its own layout:
 * 黃銅劇院 a spotlight card and rows, 霓虹夜幕 a side rail and grids, 剪紙戲台 a programme list with the NAS
 * in a side column, 藍圖工坊 a compact list with a big preview, 像素街機 a carousel of big cards.
 */
class MainActivity : ThemedActivity() {
    private lateinit var historyList: RecyclerView
    private lateinit var serverList: RecyclerView
    private lateinit var favList: RecyclerView
    private lateinit var historyEmpty: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(style.home)
        Themes.syncLauncher(this)
        historyList = findViewById(R.id.historyList)
        serverList = findViewById(R.id.serverList)
        favList = findViewById(R.id.favList)
        favList.itemAnimator = null
        historyEmpty = findViewById(R.id.historyEmpty)
        findViewById<ImageView>(R.id.appIcon).setImageResource(style.icon)
        historyList.itemAnimator = null
        serverList.itemAnimator = null
        val across = RecyclerView.HORIZONTAL
        when (style.key) {
            "neon" -> {
                historyList.layoutManager = GridLayoutManager(this, 3)
                serverList.layoutManager = GridLayoutManager(this, 3)
                favList.layoutManager = GridLayoutManager(this, 3)
                setupRail()
            }
            "paper" -> {
                historyList.layoutManager = LinearLayoutManager(this)
                serverList.layoutManager = LinearLayoutManager(this)
                favList.layoutManager = LinearLayoutManager(this)
            }
            "blueprint" -> {
                historyList.layoutManager = LinearLayoutManager(this)
                serverList.layoutManager = LinearLayoutManager(this, across, false)
                favList.layoutManager = LinearLayoutManager(this, across, false)
            }
            "pixel" -> {
                historyList.layoutManager = CenteringLayoutManager(this)
                serverList.layoutManager = LinearLayoutManager(this, across, false)
                favList.layoutManager = LinearLayoutManager(this, across, false)
            }
            else -> {
                historyList.layoutManager = LinearLayoutManager(this, across, false)
                serverList.layoutManager = LinearLayoutManager(this, across, false)
                favList.layoutManager = LinearLayoutManager(this, across, false)
            }
        }
        findViewById<View>(R.id.btnSettings).apply {
            when (this) { is ImageView -> focusPop(1.15f); is TextView -> focusPop(1.08f) }  // 霓虹夜幕: a rail row, lit by its background
            setOnClickListener { startActivity(Intent(this@MainActivity, SettingsActivity::class.java)) }
        }
        if (app.servers.all().isEmpty() && savedInstanceState == null) {
            startActivity(Intent(this, ServerEditActivity::class.java))
        }
    }

    /** 霓虹夜幕: the rail's entries jump to their section. */
    private fun setupRail() {
        val scroll = findViewById<ScrollView>(R.id.scroll)
        findViewById<View>(R.id.navHistory).setOnClickListener {
            scroll.smoothScrollTo(0, 0)
            (historyList.findViewHolderForAdapterPosition(0)?.itemView?.takeIf { historyList.visibility == View.VISIBLE }
                ?: serverList.findViewHolderForAdapterPosition(0)?.itemView)?.requestFocus()
        }
        findViewById<View>(R.id.navFav).setOnClickListener {
            scroll.smoothScrollTo(0, findViewById<View>(R.id.secFav).top)
            favList.findViewHolderForAdapterPosition(0)?.itemView?.requestFocus()
        }
        findViewById<View>(R.id.navNas).setOnClickListener {
            scroll.smoothScrollTo(0, findViewById<View>(R.id.secNas).top)
            serverList.findViewHolderForAdapterPosition(0)?.itemView?.requestFocus()
        }
    }

    override fun onResume() {
        super.onResume()
        val hist = app.history.all().filter { app.servers.get(it.serverId) != null }.take(40)
        val empty = hist.isEmpty()
        historyList.adapter = HistoryAdapter(hist)
        historyEmpty.visibility = if (empty) View.VISIBLE else View.GONE
        historyList.visibility = if (empty) View.GONE else View.VISIBLE
        findViewById<View>(R.id.historyHint).visibility = if (empty) View.GONE else View.VISIBLE
        serverList.adapter = ServerAdapter(app.servers.all())
        val favs = app.favorites.all().filter { app.servers.get(it.serverId) != null }
        favList.adapter = FavAdapter(favs)
        val favVis = if (favs.isEmpty()) View.GONE else View.VISIBLE
        favList.visibility = favVis
        findViewById<View>(R.id.secFav).visibility = favVis
        findViewById<View?>(R.id.navFav)?.visibility = favVis
        if (style.key == "blueprint") showDetail(hist.firstOrNull())
        // Most visible spot: focus the latest history entry.
        historyList.post {
            if (!empty) {
                historyList.scrollToPosition(0)
                historyList.post { historyList.findViewHolderForAdapterPosition(0)?.itemView?.requestFocus() }
            } else serverList.post { serverList.findViewHolderForAdapterPosition(0)?.itemView?.requestFocus() }
        }
    }

    /**
     * Leaving the play history lands on the first favourite (or the first NAS when there are none), and leaving
     * the favourites lands on the first NAS, not on whichever card is nearest (often 新增 NAS).
     */
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN) {
            val dir = when (event.keyCode) {
                KeyEvent.KEYCODE_DPAD_DOWN -> View.FOCUS_DOWN
                KeyEvent.KEYCODE_DPAD_RIGHT -> View.FOCUS_RIGHT
                else -> 0
            }
            val from = currentFocus
            val hasFavs = favList.visibility == View.VISIBLE && (favList.adapter?.itemCount ?: 0) > 0
            val below = when {
                from == null || dir == 0 -> emptyList()
                historyList.findContainingItemView(from) != null -> if (hasFavs) listOf(favList, serverList) else listOf(serverList)
                favList.findContainingItemView(from) != null -> listOf(serverList)
                else -> emptyList()
            }
            if (below.isNotEmpty()) {
                val next = from!!.focusSearch(dir)
                val first = below[0].findViewHolderForAdapterPosition(0)?.itemView
                if (next != null && first != null && next !== first && below.any { it.findContainingItemView(next) != null }) {
                    first.requestFocus()
                    return true
                }
            }
        }
        return super.dispatchKeyEvent(event)
    }

    // ------------------------------------------------------------------ how each style draws an entry

    private fun colorFor(h: HistoryItem) = style.thumbColors[Math.floorMod(h.folder.hashCode(), style.thumbColors.size)]

    /** The placeholder picture behind the play icon. */
    private fun thumbBg(color: Int): Drawable = when (style.key) {
        "brass" -> GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(ColorUtils.blendARGB(color, Color.WHITE, 0.16f), ColorUtils.blendARGB(color, Color.BLACK, 0.45f))).apply { cornerRadius = dp(6f) }
        "neon" -> GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(color, 0xFF120822.toInt())).apply { cornerRadius = dp(12f) }
        "paper" -> GradientDrawable().apply { setColor(color); cornerRadius = dp(2f) }
        "blueprint" -> GradientDrawable().apply { setColor(color); setStroke(dp(1.5f).toInt(), 0xFF8FBCE6.toInt()) }
        else -> GradientDrawable().apply { setColor(color); setStroke(dp(3f).toInt(), 0xFF0D0B1A.toInt()) }
    }

    private fun subLine(h: HistoryItem): String {
        val server = app.servers.get(h.serverId)
        return "${fmtAgo(h.updatedAt)} · ${server?.displayName ?: ""} / ${h.folder.substringAfterLast('/')}"
    }

    private fun badgeText(h: HistoryItem) = when {
        h.finished -> if (style.key == "pixel") "★ CLEAR" else "✔ 已看完"
        h.duration > 0 -> "${fmtTime(h.position)} / ${fmtTime(h.duration)}"
        else -> fmtTime(h.position)
    }

    private fun progressOf(h: HistoryItem) = when {
        h.finished -> 1000
        h.duration > 0 -> (h.position * 1000 / h.duration).toInt()
        else -> 0
    }

    private fun idxText(i: Int) = if (style.key == "pixel") "${i + 1}UP" else "%02d".format(i + 1)

    /** Focus effect: cards pop out, 剪紙 rows slide, 藍圖 rows only light up. */
    private fun focusFx(v: View, scale: Float) {
        when (style.key) {
            "paper" -> v.focusSlide(dp(10f))
            "blueprint" -> if (scale > 1f) v.focusPop(scale)
            else -> v.focusPop(scale)
        }
    }

    /** 藍圖工坊: the big preview shows the focused favourite folder. */
    private fun showFavDetail(f: Favorite) {
        val icon = findViewById<ImageView>(R.id.detailIcon)
        findViewById<View>(R.id.detailThumb).background = thumbBg(style.thumbColors[Math.floorMod(f.path.hashCode(), style.thumbColors.size)])
        findViewById<TextView>(R.id.detailTitle).text = "★ " + f.name
        findViewById<TextView>(R.id.detailSub).text = favSub(f)
        findViewById<ProgressBar>(R.id.detailProgress).progress = 0
        icon.setImageResource(R.drawable.ic_folder)
        icon.imageTintList = attrTint(R.attr.sThumbIcon)
        findViewById<TextView>(R.id.detailBadge).apply { visibility = View.VISIBLE; text = "最愛資料夾" }
    }

    private fun favSub(f: Favorite): String {
        val parent = f.path.substringBeforeLast('/', "")
        return (app.servers.get(f.serverId)?.displayName ?: "") + if (parent.isEmpty()) " · 共用資料夾" else " / " + parent.replace("/", " / ")
    }

    private fun openFolder(f: Favorite) = startActivity(Intent(this, BrowserActivity::class.java)
        .putExtra(BrowserActivity.EXTRA_SERVER, f.serverId).putExtra(BrowserActivity.EXTRA_PATH, f.path))

    /** 藍圖工坊: the big preview of the focused entry. */
    private fun showDetail(it: HistoryItem?) {
        val icon = findViewById<ImageView>(R.id.detailIcon)
        val badge = findViewById<TextView>(R.id.detailBadge)
        icon.imageTintList = attrTint(R.attr.sThumbIcon)
        if (it == null) {
            findViewById<View>(R.id.detailThumb).background = thumbBg(style.thumbColors[0])
            findViewById<TextView>(R.id.detailTitle).text = "還沒有播放紀錄"
            findViewById<TextView>(R.id.detailSub).text = "// 從下方的 NAS 挑一部片"
            findViewById<ProgressBar>(R.id.detailProgress).progress = 0
            icon.setImageResource(R.drawable.ic_movie)
            badge.visibility = View.GONE
            return
        }
        findViewById<View>(R.id.detailThumb).background = thumbBg(colorFor(it))
        findViewById<TextView>(R.id.detailTitle).text = it.name.substringBeforeLast('.')
        findViewById<TextView>(R.id.detailSub).text = subLine(it)
        findViewById<ProgressBar>(R.id.detailProgress).progress = progressOf(it)
        icon.setImageResource(if (it.finished) R.drawable.ic_refresh else R.drawable.ic_play)
        badge.visibility = View.VISIBLE
        badge.text = badgeText(it)
    }

    private fun play(h: HistoryItem, fromStart: Boolean) {
        startActivity(Intent(this, PlayerActivity::class.java).apply {
            putExtra(PlayerActivity.EXTRA_SERVER, h.serverId)
            putExtra(PlayerActivity.EXTRA_PATH, h.path)
            putExtra(PlayerActivity.EXTRA_RESUME, if (fromStart) PlayerActivity.RESUME_NO else PlayerActivity.RESUME_YES)
        })
    }

    inner class HistoryAdapter(private val items: List<HistoryItem>) : RecyclerView.Adapter<HistoryAdapter.VH>() {
        inner class VH(v: View) : RecyclerView.ViewHolder(v) {
            val thumb: View? = v.findViewById(R.id.thumb)
            val icon: ImageView? = v.findViewById(R.id.thumbIcon)
            val badge: TextView? = v.findViewById(R.id.badge)
            val idx: TextView? = v.findViewById(R.id.idx)
            val progress: ProgressBar = v.findViewById(R.id.progress)
            val title: TextView = v.findViewById(R.id.title)
            val sub: TextView? = v.findViewById(R.id.sub)
            var item: HistoryItem? = null
        }

        /** 黃銅劇院 puts the latest show in a bigger spotlight card. */
        override fun getItemViewType(position: Int) = if (style.key == "brass" && position == 0) 1 else 0

        override fun onCreateViewHolder(p: ViewGroup, type: Int): VH {
            val v = LayoutInflater.from(p.context).inflate(if (type == 1) R.layout.item_history_brass_hero else style.historyItem, p, false)
            val h = VH(v)
            if (style.key == "blueprint") v.setOnFocusChangeListener { _, f -> if (f) showDetail(h.item) }
            focusFx(v, when (style.key) { "brass" -> if (type == 1) 1.04f else 1.07f; "neon" -> 1.05f; "pixel" -> 1.07f; else -> 1f })
            return h
        }

        override fun getItemCount() = items.size

        override fun onBindViewHolder(h: VH, i: Int) {
            val it = items[i]
            h.item = it
            h.thumb?.background = thumbBg(colorFor(it))
            h.title.text = it.name.substringBeforeLast('.')
            h.sub?.text = subLine(it)
            h.badge?.text = badgeText(it)
            h.idx?.text = idxText(i)
            h.progress.progress = progressOf(it)
            h.icon?.setImageResource(if (it.finished) R.drawable.ic_refresh else R.drawable.ic_play)
            h.icon?.imageTintList = attrTint(R.attr.sThumbIcon)
            h.itemView.setOnClickListener { _ -> play(it, it.finished) }
            h.itemView.setOnLongClickListener { _ ->
                whenKeyReleased {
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
                }
                true
            }
        }
    }

    /** Favourite folders: drawn like the NAS entries of the style, with a star. */
    inner class FavAdapter(private val items: List<Favorite>) : RecyclerView.Adapter<FavAdapter.VH>() {
        inner class VH(v: View) : RecyclerView.ViewHolder(v) {
            val icon: ImageView = v.findViewById(R.id.icon)
            val title: TextView = v.findViewById(R.id.title)
            val sub: TextView = v.findViewById(R.id.sub)
            var item: Favorite? = null
        }

        override fun onCreateViewHolder(p: ViewGroup, t: Int): VH {
            val v = LayoutInflater.from(p.context).inflate(style.serverItem, p, false)
            val h = VH(v)
            if (style.key == "blueprint") v.setOnFocusChangeListener { _, f -> if (f) h.item?.let { showFavDetail(it) } }
            focusFx(v, when (style.key) { "brass" -> 1.07f; "neon" -> 1.05f; "pixel" -> 1.06f; "blueprint" -> 1.04f; else -> 1f })
            return h
        }

        override fun getItemCount() = items.size

        override fun onBindViewHolder(h: VH, i: Int) {
            val f = items[i]
            h.item = f
            h.icon.setImageResource(R.drawable.ic_star)
            h.icon.imageTintList = ContextCompat.getColorStateList(this@MainActivity, if (style.key == "pixel") R.color.c_pill_text else R.color.c_accent3_focus)
            h.title.text = f.name
            h.sub.text = favSub(f)
            h.itemView.setOnClickListener { openFolder(f) }
            h.itemView.setOnLongClickListener {
                whenKeyReleased {
                    pickList("★ " + f.name, listOf("📂 開啟資料夾", "☆ 從最愛移除")) { c ->
                        when (c) {
                            0 -> openFolder(f)
                            1 -> { app.favorites.remove(f.serverId, f.path); toast("已從最愛移除「${f.name}」"); onResume() }
                        }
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
            VH(LayoutInflater.from(p.context).inflate(style.serverItem, p, false).also {
                focusFx(it, when (style.key) { "brass" -> 1.07f; "neon" -> 1.05f; "pixel" -> 1.06f; "blueprint" -> 1.04f; else -> 1f })
            })

        override fun getItemCount() = items.size + 2

        override fun onBindViewHolder(h: VH, i: Int) {
            if (i == items.size) {
                // 電視: the user's own channel lists (IPTV)
                h.icon.setImageResource(R.drawable.ic_tv)
                h.icon.imageTintList = ContextCompat.getColorStateList(this@MainActivity, if (style.key == "pixel") R.color.c_pill_text else R.color.c_accent3_focus)
                val n = app.tv.sources().size
                h.title.text = "電視"; h.sub.text = if (n == 0) "加入 IPTV 頻道清單" else "直播頻道 · $n 個清單"
                h.itemView.setOnClickListener { startActivity(Intent(this@MainActivity, TvActivity::class.java)) }
                h.itemView.setOnLongClickListener(null)
                return
            }
            if (i == items.size + 1) {
                h.icon.setImageResource(R.drawable.ic_add)
                h.icon.imageTintList = ContextCompat.getColorStateList(this@MainActivity, if (style.key == "pixel") R.color.c_pill_text else R.color.c_accent_focus)
                h.title.text = "新增 NAS"; h.sub.text = "SMB 共用資料夾"
                h.itemView.setOnClickListener { startActivity(Intent(this@MainActivity, ServerEditActivity::class.java)) }
                h.itemView.setOnLongClickListener(null)
                return
            }
            val s = items[i]
            h.icon.setImageResource(R.drawable.ic_nas)
            // 像素街機 draws the NAS as red arcade buttons: icons take the button's text colour
            h.icon.imageTintList = ContextCompat.getColorStateList(this@MainActivity, if (style.key == "pixel") R.color.c_pill_text else R.color.c_accent2_focus)
            h.title.text = s.displayName
            h.sub.text = (s.host + if (s.share.isNotBlank()) "/" + s.share else "")
            h.itemView.setOnClickListener {
                startActivity(Intent(this@MainActivity, BrowserActivity::class.java).putExtra(BrowserActivity.EXTRA_SERVER, s.id))
            }
            h.itemView.setOnLongClickListener {
                whenKeyReleased {
                    pickList(s.displayName, listOf("✏ 編輯連線設定", "🏠 從最上層開始瀏覽", "🗑 刪除這台 NAS")) { c ->
                        when (c) {
                            0 -> startActivity(Intent(this@MainActivity, ServerEditActivity::class.java).putExtra(ServerEditActivity.EXTRA_ID, s.id))
                            1 -> startActivity(Intent(this@MainActivity, BrowserActivity::class.java)
                                .putExtra(BrowserActivity.EXTRA_SERVER, s.id).putExtra(BrowserActivity.EXTRA_PATH, ""))
                            2 -> confirm("刪除 NAS", "確定刪除「${s.displayName}」的連線設定？") {
                                app.servers.delete(s.id); app.smb.forget(s.id); app.favorites.removeServer(s.id); onResume()
                            }
                        }
                    }
                }
                true
            }
        }
    }
}

/** 像素街機: the carousel keeps the focused card in the middle of the screen. */
private class CenteringLayoutManager(ctx: Context) : LinearLayoutManager(ctx, HORIZONTAL, false) {
    override fun requestChildRectangleOnScreen(parent: RecyclerView, child: View, rect: Rect, immediate: Boolean, focusedChildVisible: Boolean): Boolean {
        val dx = (getDecoratedLeft(child) + getDecoratedRight(child)) / 2 - parent.width / 2
        if (dx == 0) return false
        if (immediate) parent.scrollBy(dx, 0) else parent.smoothScrollBy(dx, 0)
        return true
    }
}
