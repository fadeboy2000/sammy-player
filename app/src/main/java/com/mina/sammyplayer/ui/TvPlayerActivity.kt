package com.mina.sammyplayer.ui

import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.mina.sammyplayer.R
import com.mina.sammyplayer.data.TvChannel
import com.mina.sammyplayer.data.TvRepo
import org.videolan.libvlc.LibVLC
import org.videolan.libvlc.MediaPlayer
import org.videolan.libvlc.util.VLCVideoLayout
import org.videolan.libvlc.Media as VlcMedia

/**
 * Watching a channel. Up/down (and CH+/CH−) change channel, the number keys pick one, OK or left opens the
 * channel list, right opens audio/subtitles/favourite, BACK first hides what is on screen and then leaves.
 */
class TvPlayerActivity : ThemedActivity() {
    private var libVLC: LibVLC? = null
    private var mp: MediaPlayer? = null
    private lateinit var videoLayout: VLCVideoLayout
    private lateinit var banner: View
    private lateinit var listPanel: View
    private lateinit var list: RecyclerView
    private lateinit var osd: TextView
    private lateinit var loading: ProgressBar
    private val h = Handler(Looper.getMainLooper())

    private var group = TV_ALL
    private var channels: List<TvChannel> = emptyList()
    private var index = 0                 // the channel shown in the banner (tuned after a short pause)
    private var playing: TvChannel? = null
    private var listGroup = TV_ALL
    private var listShown: List<TvChannel> = emptyList()
    private var typed = ""
    private var retries = 0

    private val hideBanner = Runnable { banner.visibility = View.GONE }
    private val hideOsd = Runnable { osd.visibility = View.GONE }
    private val tuneRunnable = Runnable { tune() }
    private val jumpRunnable = Runnable { jump() }
    private val retryRunnable = Runnable { playing?.let { start(it) } }
    private val tick = object : Runnable {
        override fun run() {
            if (banner.visibility == View.VISIBLE) fillBanner(channels.getOrNull(index))
            h.postDelayed(this, 20_000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.BLACK))
        setContentView(R.layout.activity_tv_player)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
        videoLayout = findViewById(R.id.video)
        banner = findViewById(R.id.banner)
        listPanel = findViewById(R.id.listPanel)
        list = findViewById(R.id.list)
        osd = findViewById(R.id.osd)
        loading = findViewById(R.id.loading)
        list.layoutManager = LinearLayoutManager(this)
        list.itemAnimator = null

        group = intent.getStringExtra(EXTRA_GROUP) ?: TV_ALL
        channels = channelsIn(group, TvRepo.channels, app.tv.favorites()).ifEmpty { group = TV_ALL; TvRepo.channels }
        val key = intent.getStringExtra(EXTRA_KEY) ?: app.tv.lastChannel
        index = channels.indexOfFirst { it.key == key }.coerceAtLeast(0)
        if (channels.isEmpty()) { finish(); return }

        val lib = LibVLC(this, arrayListOf(
            "--network-caching=2000", "--live-caching=2000", "--http-reconnect",
            "--deinterlace=-1", "--deinterlace-mode=blend", "--audio-time-stretch",
            "--freetype-bold", "--freetype-background-opacity=0",
        ))
        libVLC = lib
        val p = MediaPlayer(lib)
        p.attachViews(videoLayout, null, true, false)
        p.setEventListener { ev -> onEvent(ev) }
        mp = p
        tune()
    }

    // ---------------------------------------------------------------- tuning

    private fun tune() {
        val c = channels.getOrNull(index) ?: return
        if (c.key == playing?.key && mp?.isPlaying == true) return
        retries = 0
        start(c)
    }

    private fun start(c: TvChannel) {
        val p = mp ?: return
        val lib = libVLC ?: return
        h.removeCallbacks(retryRunnable)
        playing = c
        app.tv.lastChannel = c.key
        loading.visibility = View.VISIBLE
        val m = VlcMedia(lib, Uri.parse(c.url))
        m.setHWDecoderEnabled(app.settings.hwDecode, false)
        m.addOption(":network-caching=2000")
        c.vlcOpts.forEach { m.addOption(":" + it) }
        p.media = m
        m.release()
        p.play()
        showBanner()
    }

    private fun onEvent(ev: MediaPlayer.Event) {
        when (ev.type) {
            MediaPlayer.Event.Playing -> { retries = 0; h.removeCallbacks(hideOsd); if (osd.text.startsWith("⚠")) osd.visibility = View.GONE }
            MediaPlayer.Event.Buffering -> loading.visibility = if (ev.buffering < 100f) View.VISIBLE else View.GONE
            MediaPlayer.Event.Vout -> if (ev.voutCount > 0) loading.visibility = View.GONE
            MediaPlayer.Event.EncounteredError, MediaPlayer.Event.EndReached -> failed()
        }
    }

    /** A live stream that stops is tried again a few times. */
    private fun failed() {
        loading.visibility = View.GONE
        if (retries < 3) {
            retries++
            say("⚠ 訊號中斷，重新連線中…（$retries/3）", 4000)
            h.postDelayed(retryRunnable, 3000)
        } else {
            say("⚠ 這台目前播不出來，請換台或稍後再試", 0)
        }
    }

    private fun step(d: Int) {
        if (channels.isEmpty()) return
        index = Math.floorMod(index + d, channels.size)
        showBanner()
        h.removeCallbacks(tuneRunnable); h.postDelayed(tuneRunnable, 600)
    }

    private fun jump() {
        val n = typed.toIntOrNull(); typed = ""
        osd.visibility = View.GONE
        n ?: return
        var i = channels.indexOfFirst { it.number == n }
        if (i < 0) {
            // not in this group: look in all channels
            val all = TvRepo.channels
            if (all.none { it.number == n }) { say("沒有第 $n 台", 2000); return }
            group = TV_ALL; channels = all; i = all.indexOfFirst { it.number == n }
        }
        index = i
        tune()
    }

    // ---------------------------------------------------------------- banner, messages

    private fun showBanner() {
        fillBanner(channels.getOrNull(index))
        banner.visibility = View.VISIBLE
        h.removeCallbacks(hideBanner); h.postDelayed(hideBanner, 5000)
    }

    private fun fillBanner(c: TvChannel?) {
        c ?: return
        findViewById<TextView>(R.id.bNum).text = chLabel(style, c)
        Logos.show(findViewById(R.id.bLogo), c.logo, null)
        findViewById<ImageView>(R.id.bLogo).visibility = if (c.logo.isBlank()) View.GONE else View.VISIBLE
        findViewById<TextView>(R.id.bName).text = c.name
        findViewById<View>(R.id.bFav).visibility = if (app.tv.isFavorite(c.key)) View.VISIBLE else View.GONE
        findViewById<TextView>(R.id.bClock).text = fmtClock(System.currentTimeMillis()) + if (group != TV_ALL) " · " + groupLabel(group) else ""
        val (now, next) = TvRepo.nowNext(c)
        findViewById<TextView>(R.id.bNow).text = now?.let { fmtSpan(it) + "  " + it.title } ?: "沒有節目資料"
        findViewById<ProgressBar>(R.id.bProgress).apply { visibility = if (now != null) View.VISIBLE else View.GONE; progress = progressOf(now) }
        findViewById<TextView>(R.id.bNext).apply {
            text = next?.let { "接下來  " + fmtSpan(it) + "  " + it.title } ?: ""
            visibility = if (next != null) View.VISIBLE else View.GONE
        }
    }

    private fun say(msg: String, ms: Long) {
        osd.text = msg
        osd.visibility = View.VISIBLE
        h.removeCallbacks(hideOsd)
        if (ms > 0) h.postDelayed(hideOsd, ms)
    }

    // ---------------------------------------------------------------- channel list

    private fun openList(g: String = group) {
        listGroup = g
        listShown = channelsIn(g, TvRepo.channels, app.tv.favorites())
        if (listShown.isEmpty() && g == TV_FAV) { say("還沒有最愛頻道：在清單裡長按就能加入", 2500); if (listPanel.visibility != View.VISIBLE) openList(TV_ALL); return }
        findViewById<TextView>(R.id.listTitle).text = groupLabel(g) + "  ·  " + listShown.size + " 台"
        list.adapter = ListAdapter()
        listPanel.visibility = View.VISIBLE
        banner.visibility = View.GONE
        val i = listShown.indexOfFirst { it.key == playing?.key }.coerceAtLeast(0)
        list.scrollToPosition(i)
        list.post { list.findViewHolderForAdapterPosition(i)?.itemView?.requestFocus() }
    }

    private fun closeList() {
        listPanel.visibility = View.GONE
        findViewById<View>(R.id.root).requestFocus()
    }

    private fun listGroups(): List<String> {
        val all = TvRepo.channels
        val g = arrayListOf(TV_ALL)
        if (all.any { app.tv.isFavorite(it.key) }) g += TV_FAV
        all.map { it.group }.distinct().filter { it.isNotEmpty() }.let { if (it.size > 1) g += it }
        return g
    }

    private fun pick(c: TvChannel) {
        if (listGroup != group || channels.none { it.key == c.key }) {
            group = listGroup; channels = listShown
        }
        index = channels.indexOfFirst { it.key == c.key }.coerceAtLeast(0)
        closeList()
        tune()
        showBanner()
    }

    private fun moreMenu() {
        val p = mp ?: return
        val c = playing ?: return
        val fav = app.tv.isFavorite(c.key)
        val audio = (p.audioTracks ?: emptyArray()).filter { it.id != -1 }
        val subs = (p.spuTracks ?: emptyArray()).filter { it.id != -1 }
        val labels = ArrayList<String>(); val acts = ArrayList<() -> Unit>()
        labels += if (fav) "☆ 從最愛移除" else "★ 加入最愛"; acts += { app.tv.toggleFavorite(c.key); showBanner() }
        if (audio.size > 1) { labels += "🔊 音軌（${audio.size}）"; acts += {
            pickList("音軌", audio.map { it.name ?: "音軌 ${it.id}" }, audio.indexOfFirst { it.id == p.audioTrack }) { p.setAudioTrack(audio[it].id) }
        } }
        if (subs.isNotEmpty()) { labels += "💬 字幕"; acts += {
            val names = subs.map { it.name ?: "字幕 ${it.id}" } + "🚫 關閉字幕"
            pickList("字幕", names, subs.indexOfFirst { it.id == p.spuTrack }.let { if (it < 0) names.size - 1 else it }) { i ->
                p.setSpuTrack(if (i < subs.size) subs[i].id else -1)
            }
        } }
        labels += "🔄 重新連線"; acts += { retries = 0; start(c) }
        pickList(chLabel(style, c) + "  " + c.name, labels) { acts[it]() }
    }

    // ---------------------------------------------------------------- keys

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val d = TvActivity.digitOf(event.keyCode)
        if (d != null) {
            if (event.action == KeyEvent.ACTION_DOWN) {
                typed = (typed + d).takeLast(4)
                say(typed, 0)
                h.removeCallbacks(jumpRunnable); h.postDelayed(jumpRunnable, 1500)
            }
            return true
        }
        if (listPanel.visibility == View.VISIBLE && event.action == KeyEvent.ACTION_DOWN &&
            (event.keyCode == KeyEvent.KEYCODE_DPAD_LEFT || event.keyCode == KeyEvent.KEYCODE_DPAD_RIGHT)) {
            val gs = listGroups()
            val i = gs.indexOf(listGroup).coerceAtLeast(0)
            val next = gs[Math.floorMod(i + if (event.keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) 1 else -1, gs.size)]
            if (next != listGroup) openList(next)
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (listPanel.visibility == View.VISIBLE) {
            if (keyCode == KeyEvent.KEYCODE_BACK) { closeList(); return true }
            return super.onKeyDown(keyCode, event)
        }
        when (keyCode) {
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_CHANNEL_UP, KeyEvent.KEYCODE_PAGE_UP -> { step(+1); return true }
            KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_CHANNEL_DOWN, KeyEvent.KEYCODE_PAGE_DOWN -> { step(-1); return true }
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_DPAD_LEFT -> { openList(); return true }
            KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_MENU -> { moreMenu(); return true }
            KeyEvent.KEYCODE_INFO -> { if (banner.visibility == View.VISIBLE) banner.visibility = View.GONE else showBanner(); return true }
            KeyEvent.KEYCODE_BACK -> {
                if (typed.isNotEmpty()) { typed = ""; h.removeCallbacks(jumpRunnable); osd.visibility = View.GONE; return true }
                if (banner.visibility == View.VISIBLE) { banner.visibility = View.GONE; return true }
                if (osd.visibility == View.VISIBLE) { osd.visibility = View.GONE; return true }
            }
        }
        return super.onKeyDown(keyCode, event)
    }

    inner class ListAdapter : RecyclerView.Adapter<ListAdapter.VH>() {
        inner class VH(v: View) : RecyclerView.ViewHolder(v) {
            val num: TextView = v.findViewById(R.id.num)
            val logo: ImageView = v.findViewById(R.id.logo)
            val icon: ImageView = v.findViewById(R.id.icon)
            val title: TextView = v.findViewById(R.id.title)
            val fav: TextView = v.findViewById(R.id.fav)
            val now: TextView = v.findViewById(R.id.now)
            val progress: ProgressBar = v.findViewById(R.id.progress)
        }

        override fun onCreateViewHolder(p: ViewGroup, t: Int): VH {
            val v = LayoutInflater.from(p.context).inflate(R.layout.item_tv_channel, p, false)
            if (style.key == "paper") v.focusSlide(dp(8f)) else if (style.key != "blueprint") v.focusPop(1.03f)
            return VH(v).also {
                it.icon.imageTintList = ContextCompat.getColorStateList(this@TvPlayerActivity, if (style.key == "pixel") R.color.c_pill_text else R.color.c_accent2_focus)
            }
        }

        override fun getItemCount() = listShown.size

        override fun onBindViewHolder(h: VH, i: Int) {
            val c = listShown[i]
            h.num.text = chLabel(style, c)
            h.title.text = c.name
            h.fav.visibility = if (app.tv.isFavorite(c.key)) View.VISIBLE else View.GONE
            Logos.show(h.logo, c.logo, h.icon)
            val now = TvRepo.nowNext(c).first
            h.now.text = now?.let { fmtClock(it.start) + "  " + it.title } ?: ""
            h.progress.visibility = if (now != null) View.VISIBLE else View.GONE
            h.progress.progress = progressOf(now)
            h.itemView.isSelected = c.key == playing?.key
            h.itemView.setOnClickListener { pick(c) }
            h.itemView.setOnLongClickListener {
                whenKeyReleased {
                    val on = app.tv.toggleFavorite(c.key)
                    toast(if (on) "★ 已加入最愛：${c.name}" else "已從最愛移除：${c.name}")
                    notifyItemChanged(h.bindingAdapterPosition)
                }
                true
            }
        }
    }

    // ---------------------------------------------------------------- lifecycle

    override fun onStart() {
        super.onStart()
        h.post(tick)
        if (playing != null && mp?.isPlaying == false) playing?.let { start(it) }
    }

    override fun onStop() {
        super.onStop()
        h.removeCallbacks(tick)
        h.removeCallbacks(retryRunnable)
        mp?.stop()   // live TV does not pause: come back to what is on now
    }

    override fun onDestroy() {
        h.removeCallbacksAndMessages(null)
        mp?.let { it.setEventListener(null); it.stop(); it.detachViews(); it.release() }
        libVLC?.release()
        mp = null; libVLC = null
        super.onDestroy()
    }

    companion object {
        const val EXTRA_KEY = "key"
        const val EXTRA_GROUP = "group"
    }
}
