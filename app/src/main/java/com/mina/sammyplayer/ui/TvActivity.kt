package com.mina.sammyplayer.ui

import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.mina.sammyplayer.R
import com.mina.sammyplayer.data.TvChannel
import com.mina.sammyplayer.data.TvRepo
import com.mina.sammyplayer.data.TvSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 電視: the channels of the user's lists. Groups on the left (全部, 最愛, the list's own groups), the channels
 * with what is on now in the middle, the focused channel's guide on the right. OK watches, a long press
 * adds to the favourites, the number keys jump to a channel.
 */
class TvActivity : ThemedActivity() {
    private lateinit var groupsView: RecyclerView
    private lateinit var channelsView: RecyclerView
    private lateinit var loading: ProgressBar
    private val h = Handler(Looper.getMainLooper())
    private var groups: List<String> = emptyList()
    private var group = TV_ALL
    private var shown: List<TvChannel> = emptyList()
    private var focused: TvChannel? = null
    private var loadJob: Job? = null
    private var typed = ""

    private val tick = object : Runnable {
        override fun run() {
            findViewById<TextView>(R.id.clock).text = fmtClock(System.currentTimeMillis())
            channelsView.adapter?.notifyItemRangeChanged(0, shown.size, "now")
            focused?.let { showDetail(it) }
            h.postDelayed(this, 30_000)
        }
    }
    private val jumpRunnable = Runnable { jumpTo(typed) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_tv)
        groupsView = findViewById(R.id.groups)
        channelsView = findViewById(R.id.channels)
        loading = findViewById(R.id.loading)
        groupsView.layoutManager = LinearLayoutManager(this)
        channelsView.layoutManager = LinearLayoutManager(this)
        groupsView.itemAnimator = null; channelsView.itemAnimator = null
        findViewById<View>(R.id.btnHome).apply { focusPop(1.15f); setOnClickListener { finish() } }
        findViewById<View>(R.id.btnRefresh).apply { focusPop(1.15f); setOnClickListener { reload(force = true) } }
        findViewById<TextView>(R.id.btnSources).apply { focusPop(1.06f); setOnClickListener { manageSources() } }
        findViewById<View>(R.id.btnAddM3u).apply { focusPop(1.06f); setOnClickListener { editSource(null, TvSource.KIND_M3U) } }
        findViewById<View>(R.id.btnAddMirakurun).apply { focusPop(1.06f); setOnClickListener { editSource(null, TvSource.KIND_MIRAKURUN) } }
        val stale = TvRepo.loadedAt == 0L || System.currentTimeMillis() - TvRepo.loadedAt > 30 * 60_000L
        if (stale) reload(force = false) else render(TvRepo.channels.firstOrNull { it.key == app.tv.lastChannel })
    }

    override fun onResume() {
        super.onResume()
        h.removeCallbacks(tick); h.post(tick)
        // back from watching: the list follows the channel that was on last
        if (TvRepo.loadedAt > 0 && loadJob?.isActive != true) {
            val last = TvRepo.channels.firstOrNull { it.key == app.tv.lastChannel }
            if (last != null && last.key != focused?.key) render(last)
            else channelsView.adapter?.notifyItemRangeChanged(0, shown.size)
        }
    }

    override fun onPause() {
        super.onPause()
        h.removeCallbacks(tick)
    }

    private fun reload(force: Boolean) {
        loadJob?.cancel()
        loading.visibility = View.VISIBLE
        findViewById<View>(R.id.emptyBox).visibility = View.GONE
        findViewById<TextView>(R.id.subtitle).text = "載入頻道清單中…"
        val keep = focused?.key ?: app.tv.lastChannel
        loadJob = lifecycleScope.launch {
            withContext(Dispatchers.IO) { TvRepo.load(app.tv, force) }
            loading.visibility = View.GONE
            render(TvRepo.channels.firstOrNull { it.key == keep })
            if (TvRepo.problems.isNotEmpty()) toast(TvRepo.problems.joinToString("\n"))
        }
    }

    /** Draws the groups and channels; focuses [want] (its group stays chosen when it holds it). */
    private fun render(want: TvChannel?) {
        val all = TvRepo.channels
        val sources = app.tv.sources()
        val favs = app.tv.favorites()
        findViewById<TextView>(R.id.subtitle).text = when {
            sources.isEmpty() -> "還沒有頻道清單"
            else -> "${all.size} 台 · " + sources.joinToString("、") { it.name }
        }
        val empty = all.isEmpty()
        findViewById<View>(R.id.body).visibility = if (empty) View.GONE else View.VISIBLE
        findViewById<View>(R.id.emptyBox).visibility = if (empty && loading.visibility != View.VISIBLE) View.VISIBLE else View.GONE
        if (empty) {
            findViewById<TextView>(R.id.emptyText).text = if (sources.isEmpty())
                "📺 還沒有頻道\n\n加入你自己的 M3U／M3U8 頻道清單網址，\n或日本自家調諧器的 Mirakurun／mirakc 伺服器位址。\n（也可以在 NAS 資料夾裡直接點 .m3u 檔匯入）"
            else "這些清單裡沒有讀到頻道 😵\n" + TvRepo.problems.joinToString("\n").ifEmpty { "請按右上角「☰ 頻道清單」檢查網址" }
            findViewById<View>(R.id.btnAddM3u).requestFocus()
            return
        }
        val g = ArrayList<String>()
        g += TV_ALL
        if (all.any { it.key in favs }) g += TV_FAV
        all.map { it.group }.distinct().filter { it.isNotEmpty() }.let { if (it.size > 1) g += it }
        groups = g
        if (group !in groups) group = TV_ALL
        if (want != null && channelsIn(group, all, favs).none { it.key == want.key }) group = TV_ALL
        groupsView.adapter = GroupAdapter()
        showGroup(want, focus = true)
    }

    private fun showGroup(want: TvChannel?, focus: Boolean) {
        shown = channelsIn(group, TvRepo.channels, app.tv.favorites())
        channelsView.adapter = ChannelAdapter()
        val i = shown.indexOfFirst { it.key == want?.key }.coerceAtLeast(0)
        shown.getOrNull(i)?.let { showDetail(it) }
        groupsView.adapter?.notifyDataSetChanged()
        if (focus && shown.isNotEmpty()) {
            channelsView.scrollToPosition(i)
            channelsView.post { channelsView.findViewHolderForAdapterPosition(i)?.itemView?.requestFocus() }
        }
    }

    private fun showDetail(c: TvChannel) {
        focused = c
        Logos.show(findViewById(R.id.dLogo), c.logo, findViewById(R.id.dNum))
        findViewById<TextView>(R.id.dNum).text = chLabel(style, c)
        findViewById<TextView>(R.id.dName).text = (if (c.logo.isNotBlank()) chLabel(style, c) + "  " else "") + c.name
        val (now, next) = TvRepo.nowNext(c)
        val hasGuide = TvRepo.programmes(c).isNotEmpty()
        findViewById<TextView>(R.id.dNow).text = now?.title ?: if (hasGuide) "（目前沒有節目資料）" else "沒有節目表"
        findViewById<TextView>(R.id.dNowTime).text = now?.let { fmtSpan(it) } ?: ""
        findViewById<ProgressBar>(R.id.dProgress).apply { visibility = if (now != null) View.VISIBLE else View.INVISIBLE; progress = progressOf(now) }
        findViewById<TextView>(R.id.dDesc).text = now?.desc ?: if (hasGuide) "" else "這個清單沒有附 XMLTV 節目表，可在「☰ 頻道清單」裡補上網址。"
        val up = TvRepo.upcoming(c, 7).filter { it !== now }.take(6)
        findViewById<View>(R.id.dNextLabel).visibility = if (up.isEmpty()) View.INVISIBLE else View.VISIBLE
        findViewById<TextView>(R.id.dNext).text = up.joinToString("\n") { fmtClock(it.start) + "  " + it.title }
        if (next == null && up.isEmpty()) findViewById<TextView>(R.id.dNext).text = ""
    }

    private fun watch(c: TvChannel) {
        app.tv.lastChannel = c.key
        startActivity(Intent(this, TvPlayerActivity::class.java)
            .putExtra(TvPlayerActivity.EXTRA_KEY, c.key).putExtra(TvPlayerActivity.EXTRA_GROUP, group))
    }

    private fun toggleFav(c: TvChannel) {
        val on = app.tv.toggleFavorite(c.key)
        toast(if (on) "★ 已加入最愛：${c.name}" else "已從最愛移除：${c.name}")
        render(c)
    }

    // ------------------------------------------------------------------ number keys

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val d = digitOf(event.keyCode)
        if (d != null && TvRepo.channels.isNotEmpty() && currentFocus !is EditText) {
            if (event.action == KeyEvent.ACTION_DOWN) {
                typed = (typed + d).takeLast(4)
                findViewById<TextView>(R.id.subtitle).text = "選台：$typed"
                h.removeCallbacks(jumpRunnable); h.postDelayed(jumpRunnable, 1500)
            }
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    private fun jumpTo(num: String) {
        typed = ""
        val n = num.toIntOrNull() ?: return
        val c = TvRepo.channels.firstOrNull { it.number == n }
        if (c == null) { toast("沒有第 $n 台"); render(focused); return }
        if (shown.none { it.key == c.key }) group = TV_ALL
        render(c)
    }

    // ------------------------------------------------------------------ the user's lists

    private fun manageSources() {
        val sources = app.tv.sources()
        val labels = sources.map { s -> "📋 ${s.name}（${TvRepo.channels.count { it.sourceId == s.id }} 台）" } +
            listOf("＋ 新增 M3U／M3U8 清單網址", "＋ 新增 Mirakurun／mirakc 伺服器", "📁 從 NAS 匯入 .m3u 檔")
        pickList("頻道清單", labels) { i ->
            when {
                i < sources.size -> sourceMenu(sources[i])
                i == sources.size -> editSource(null, TvSource.KIND_M3U)
                i == sources.size + 1 -> editSource(null, TvSource.KIND_MIRAKURUN)
                else -> pickNas()
            }
        }
    }

    private fun pickNas() {
        val servers = app.servers.all()
        if (servers.isEmpty()) { toast("還沒有設定 NAS"); return }
        val go = { id: String ->
            toast("打開放 .m3u 檔的資料夾，點一下檔案就會匯入")
            startActivity(Intent(this, BrowserActivity::class.java).putExtra(BrowserActivity.EXTRA_SERVER, id))
        }
        if (servers.size == 1) go(servers[0].id) else pickList("從哪台 NAS？", servers.map { it.displayName }) { go(servers[it].id) }
    }

    private fun sourceMenu(s: TvSource) {
        pickList(s.name + "\n" + s.describe(), listOf("✏ 修改", "🔄 重新下載", "🗑 刪除")) { c ->
            when (c) {
                0 -> editSource(s, s.kind)
                1 -> reload(force = true)
                2 -> confirm("刪除清單", "確定刪除「${s.name}」？") { app.tv.delete(s.id); reload(force = false) }
            }
        }
    }

    private fun editSource(old: TvSource?, kind: String) {
        val mira = kind == TvSource.KIND_MIRAKURUN
        val v = LayoutInflater.from(this).inflate(R.layout.dialog_tv_source, null)
        val url = v.findViewById<EditText>(R.id.url)
        val name = v.findViewById<EditText>(R.id.name)
        val epg = v.findViewById<EditText>(R.id.epg)
        v.findViewById<TextView>(R.id.urlLabel).text = if (mira) "伺服器位址（例如 192.168.1.20:40772 或 Tailscale 名稱）" else "M3U／M3U8 清單網址"
        url.hint = if (mira) "http://mirakurun.local:40772" else "https://…/channels.m3u"
        if (mira) { v.findViewById<View>(R.id.epgLabel).visibility = View.GONE; epg.visibility = View.GONE }
        val nas = old?.url?.startsWith("nas:") == true
        if (old != null) {
            url.setText(if (nas) old.describe() else old.url); name.setText(old.name); epg.setText(old.epgUrl)
            url.isEnabled = !nas
        }
        val title = (if (old == null) "新增" else "修改") + if (mira) " Mirakurun／mirakc 伺服器" else " M3U 頻道清單"
        val d = AlertDialog.Builder(this).setTitle(title).setView(v)
            .setPositiveButton("儲存", null).setNegativeButton("取消", null).create()
        d.setOnShowListener {
            d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                var u = if (nas) old!!.url else url.text.toString().trim()
                if (u.isEmpty()) { url.error = "請輸入網址"; return@setOnClickListener }
                if (!nas && !u.contains("://")) u = "http://$u"
                val n = name.text.toString().trim().ifEmpty {
                    if (mira) "日本自家電視" else u.substringAfter("://").substringBefore('/')
                }
                app.tv.upsert(TvSource(id = old?.id ?: java.util.UUID.randomUUID().toString(), name = n, kind = kind, url = u, epgUrl = epg.text.toString().trim()))
                d.dismiss()
                reload(force = true)
            }
        }
        d.show()
        url.requestFocus()
    }

    // ------------------------------------------------------------------ lists

    inner class GroupAdapter : RecyclerView.Adapter<GroupAdapter.VH>() {
        inner class VH(v: View) : RecyclerView.ViewHolder(v) { val t = v as TextView }

        override fun onCreateViewHolder(p: ViewGroup, t: Int) = VH(LayoutInflater.from(p.context).inflate(R.layout.item_tv_group, p, false))

        override fun getItemCount() = groups.size

        override fun onBindViewHolder(h: VH, i: Int) {
            val g = groups[i]
            val n = channelsIn(g, TvRepo.channels, app.tv.favorites()).size
            h.t.text = groupLabel(g) + "  " + n
            h.t.isSelected = g == group
            h.t.setOnClickListener { group = g; showGroup(null, focus = true) }
            h.t.setOnFocusChangeListener { v, f ->
                if (f && g != group) { group = g; showGroup(null, focus = false) }
                if (style.key == "paper") v.animate().translationX(if (f) dp(6f) else 0f).setDuration(120).start()
                else v.animate().scaleX(if (f) 1.04f else 1f).scaleY(if (f) 1.04f else 1f).setDuration(120).start()
            }
        }
    }

    inner class ChannelAdapter : RecyclerView.Adapter<ChannelAdapter.VH>() {
        inner class VH(v: View) : RecyclerView.ViewHolder(v) {
            val num: TextView = v.findViewById(R.id.num)
            val logo: ImageView = v.findViewById(R.id.logo)
            val icon: ImageView = v.findViewById(R.id.icon)
            val title: TextView = v.findViewById(R.id.title)
            val fav: TextView = v.findViewById(R.id.fav)
            val now: TextView = v.findViewById(R.id.now)
            val progress: ProgressBar = v.findViewById(R.id.progress)
            var item: TvChannel? = null
        }

        override fun onCreateViewHolder(p: ViewGroup, t: Int): VH {
            val v = LayoutInflater.from(p.context).inflate(R.layout.item_tv_channel, p, false)
            val h = VH(v)
            v.setOnFocusChangeListener { _, f -> if (f) h.item?.let { showDetail(it) } }
            when (style.key) {
                "paper" -> v.focusSlide(dp(10f))
                "blueprint" -> {}
                else -> v.focusPop(1.03f)
            }
            h.icon.imageTintList = ContextCompat.getColorStateList(this@TvActivity, if (style.key == "pixel") R.color.c_pill_text else R.color.c_accent2_focus)
            return h
        }

        override fun getItemCount() = shown.size

        override fun onBindViewHolder(h: VH, i: Int, payloads: MutableList<Any>) {
            if (payloads.isNotEmpty()) bindNow(h, shown[i]) else onBindViewHolder(h, i)
        }

        private fun bindNow(h: VH, c: TvChannel) {
            val (now, next) = TvRepo.nowNext(c)
            h.now.text = when {
                now != null -> fmtClock(now.start) + "  " + now.title
                next != null -> "接下來 " + fmtClock(next.start) + "  " + next.title
                else -> c.group.takeIf { it.isNotEmpty() }?.let { groupLabel(it) } ?: ""
            }
            h.progress.visibility = if (now != null) View.VISIBLE else View.GONE
            h.progress.progress = progressOf(now)
        }

        override fun onBindViewHolder(h: VH, i: Int) {
            val c = shown[i]
            h.item = c
            h.num.text = chLabel(style, c)
            h.title.text = c.name
            h.fav.visibility = if (app.tv.isFavorite(c.key)) View.VISIBLE else View.GONE
            Logos.show(h.logo, c.logo, h.icon)
            bindNow(h, c)
            h.itemView.isSelected = c.key == app.tv.lastChannel
            h.itemView.setOnClickListener { watch(c) }
            h.itemView.setOnLongClickListener {
                whenKeyReleased {
                    val fav = app.tv.isFavorite(c.key)
                    pickList(chLabel(style, c) + "  " + c.name, listOf("▶ 收看", if (fav) "☆ 從最愛移除" else "★ 加入最愛")) { k ->
                        if (k == 0) watch(c) else toggleFav(c)
                    }
                }
                true
            }
        }
    }

    companion object {
        fun digitOf(code: Int): Int? = when (code) {
            in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9 -> code - KeyEvent.KEYCODE_0
            in KeyEvent.KEYCODE_NUMPAD_0..KeyEvent.KEYCODE_NUMPAD_9 -> code - KeyEvent.KEYCODE_NUMPAD_0
            else -> null
        }
    }
}
