package com.mina.sammyplayer.ui

import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.SeekBar
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import com.mina.sammyplayer.R
import com.mina.sammyplayer.data.HistoryItem
import com.mina.sammyplayer.data.Server
import com.mina.sammyplayer.data.SmbEntry
import com.mina.sammyplayer.smb.Media
import com.mina.sammyplayer.subs.OpenSubtitles
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.videolan.libvlc.LibVLC
import org.videolan.libvlc.MediaPlayer
import org.videolan.libvlc.interfaces.IMedia
import org.videolan.libvlc.util.VLCVideoLayout
import java.io.File
import org.videolan.libvlc.Media as VlcMedia

class PlayerActivity : AppCompatActivity() {
    private var libVLC: LibVLC? = null
    private var mp: MediaPlayer? = null

    private lateinit var server: Server
    private var folder = ""
    private var playlist: List<SmbEntry> = emptyList()
    private var folderSubs: List<SmbEntry> = emptyList()
    private var index = -1
    private val current get() = playlist.getOrNull(index)

    private lateinit var videoLayout: VLCVideoLayout
    private lateinit var controls: View
    private lateinit var topBar: View
    private lateinit var osd: TextView
    private lateinit var loading: View
    private lateinit var miniProgress: ProgressBar
    private lateinit var seek: SeekBar
    private lateinit var timeCur: TextView
    private lateinit var timeTotal: TextView
    private lateinit var btnPlay: ImageView

    private val h = Handler(Looper.getMainLooper())
    private var controlsVisible = false
    private var pendingSeek: Long? = null
    private var userDragging = false
    private var lastSave = 0L
    private var length = 0L
    private var tracksChecked = false
    private var endHandled = false
    private var scaleIdx = 0
    private var rate = 1f
    private var subDelayMs = 0L
    private var audioDelayMs = 0L
    private val externalSubs = ArrayList<String>()   // urls added as slaves for the current file
    // VLC names a subtitle file we add just "Track N". Remember which track came from which file:
    // the file's own tracks exist once it starts playing, and ours are created after that, in order.
    private val extSubNames = HashMap<Int, String>()
    private val pendingSubNames = ArrayDeque<String>()
    private var ownTracksKnown = false

    private val hideRunnable = Runnable { hideControls() }
    private val hideOsdRunnable = Runnable { osd.visibility = View.GONE; miniProgress.visibility = View.GONE }
    private val applySeekRunnable = Runnable { applySeek() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_player)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }

        videoLayout = findViewById(R.id.video)
        controls = findViewById(R.id.controls)
        topBar = findViewById(R.id.topBar)
        osd = findViewById(R.id.osd)
        loading = findViewById(R.id.loading)
        miniProgress = findViewById(R.id.miniProgress)
        seek = findViewById(R.id.seek)
        timeCur = findViewById(R.id.timeCur)
        timeTotal = findViewById(R.id.timeTotal)
        btnPlay = findViewById(R.id.btnPlay)

        server = app.servers.get(intent.getStringExtra(EXTRA_SERVER) ?: "") ?: run { finish(); return }
        val path = intent.getStringExtra(EXTRA_PATH) ?: run { finish(); return }
        folder = path.substringBeforeLast('/', "")
        findViewById<TextView>(R.id.title).text = path.substringAfterLast('/')

        setupControls()
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                // 1st back: hide controls; 2nd back: leave
                if (controlsVisible) hideControls() else { saveProgress(); finish() }
            }
        })
        findViewById<View>(R.id.root).requestFocus()

        createPlayer()
        loading.visibility = View.VISIBLE
        lifecycleScope.launch {
            val res = withContext(Dispatchers.IO) { runCatching { app.smb.list(server, folder) } }
            val all = res.getOrNull()
            if (all == null) {
                // still try to play the single file
                playlist = listOf(SmbEntry(path.substringAfterLast('/'), path, false, 0))
            } else {
                playlist = all.filter { !it.isDir && Media.isVideo(it.name) }.sortedWith { a, b -> Media.naturalOrder.compare(a.name, b.name) }
                folderSubs = all.filter { !it.isDir && Media.isSub(it.name) }.sortedWith { a, b -> Media.naturalOrder.compare(a.name, b.name) }
                if (playlist.none { it.path == path }) playlist = playlist + SmbEntry(path.substringAfterLast('/'), path, false, 0)
            }
            startItem(playlist.indexOfFirst { it.path == path }, intent.getIntExtra(EXTRA_RESUME, RESUME_ASK))
        }
    }

    // ---------------------------------------------------------------- player

    private fun vlcOptions(): ArrayList<String> {
        val s = app.settings
        val opts = arrayListOf(
            "--network-caching=3000",
            "--http-reconnect",
            "--audio-time-stretch",
            "--freetype-bold",
            "--freetype-background-opacity=0",
            "--freetype-rel-fontsize=" + intArrayOf(20, 16, 12, 9).getOrElse(s.subSize) { 16 },
            "--no-sub-autodetect-file",
        )
        if (s.subEncoding.isNotBlank()) opts += "--subsdec-encoding=" + s.subEncoding
        return opts
    }

    private fun createPlayer() {
        val lib = LibVLC(this, vlcOptions())
        val p = MediaPlayer(lib)
        p.attachViews(videoLayout, null, true, false)
        p.setEventListener { ev -> onPlayerEvent(ev) }
        libVLC = lib; mp = p
        applyScale()
    }

    private fun releasePlayer() {
        mp?.let { it.setEventListener(null); it.stop(); it.detachViews(); it.release() }
        libVLC?.release()
        mp = null; libVLC = null
    }

    /** Re-create LibVLC (needed for subtitle size / encoding changes) and continue at the same spot. */
    private fun restartPlayer() {
        val pos = mp?.time ?: 0L
        val subs = ArrayList(externalSubs)
        val spu = mp?.spuTrack ?: -1
        val audio = mp?.audioTrack ?: -1
        releasePlayer(); createPlayer()
        current?.let { playUrl(app.stream.url(server.id, it.path), pos, keepSubs = subs) }
        h.postDelayed({
            if (audio >= 0) mp?.setAudioTrack(audio)
            if (spu >= 0 && subs.isEmpty()) mp?.setSpuTrack(spu)
        }, 1500)
    }

    private fun startItem(i: Int, resumeMode: Int) {
        if (i !in playlist.indices) { finish(); return }
        saveProgress()
        index = i
        val e = playlist[i]
        findViewById<TextView>(R.id.title).text = e.name
        findViewById<TextView>(R.id.episode).text = if (playlist.size > 1) "${i + 1} / ${playlist.size}" else ""
        findViewById<ImageView>(R.id.btnPrev).alpha = if (i > 0) 1f else 0.35f
        findViewById<ImageView>(R.id.btnNext).alpha = if (i < playlist.size - 1) 1f else 0.35f
        val hist = app.history.get(server.id, e.path)
        val resumePos = if (hist != null && !hist.finished && hist.position > 10_000) hist.position else 0L
        val url = app.stream.url(server.id, e.path)
        when {
            resumeMode == RESUME_NO || resumePos == 0L -> playUrl(url, 0)
            resumeMode == RESUME_YES || app.settings.autoResume -> { playUrl(url, resumePos); flashOsd("▶ 從 ${fmtTime(resumePos)} 繼續播放") }
            else -> {
                loading.visibility = View.GONE
                mp?.pause()
                var chosen = false
                pickList(e.name, listOf("▶  從 ${fmtTime(resumePos)} 繼續看", "⏮  從頭開始")) { w ->
                    chosen = true; playUrl(url, if (w == 0) resumePos else 0)
                }.setOnCancelListener { if (!chosen) { chosen = true; finish() } }
            }
        }
    }

    private fun playUrl(url: String, startMs: Long, keepSubs: List<String> = emptyList()) {
        val p = mp ?: return
        val lib = libVLC ?: return
        loading.visibility = View.VISIBLE
        tracksChecked = false; endHandled = false; length = 0
        externalSubs.clear(); extSubNames.clear(); pendingSubNames.clear(); ownTracksKnown = false
        val m = VlcMedia(lib, Uri.parse(url))
        m.setHWDecoderEnabled(app.settings.hwDecode, false)
        m.addOption(":network-caching=3000")
        if (startMs > 0) m.addOption(":start-time=" + (startMs / 1000.0))
        p.media = m
        m.release()
        p.rate = rate
        p.play()
        if (subDelayMs != 0L) p.spuDelay = subDelayMs * 1000
        // auto-load external subtitles that share the video's name (movie.mkv -> movie.zh.srt, movie.ass ...)
        if (keepSubs.isNotEmpty()) keepSubs.forEachIndexed { i, s -> addSub(s, i == keepSubs.lastIndex) }
        else {
            val base = Media.baseName(current?.name ?: "").lowercase()
            val matches = folderSubs.filter { Media.baseName(it.name).lowercase().let { b -> b == base || b.startsWith("$base.") || b.startsWith("${base}_") || b.startsWith("$base ") } }
                .sortedByDescending { subScore(it.name) }
            val pick = if (matches.isEmpty() && playlist.size == 1 && folderSubs.size == 1) folderSubs else matches
            pick.forEachIndexed { i, s -> addSub(app.stream.url(server.id, s.path), i == 0) }
        }
    }

    private fun subScore(n: String): Int {
        val l = n.lowercase()
        return when {
            Regex("cht|tc|big5|zh-tw|zh_tw|繁|trad").containsMatchIn(l) -> 5
            Regex("chs|sc|gb|zh-cn|zh_cn|簡|简|chi|zho|zh|chinese|中").containsMatchIn(l) -> 4
            Regex("\\.ass$|\\.ssa$").containsMatchIn(l) -> 2
            else -> 1
        }
    }

    private fun addSub(url: String, select: Boolean) {
        mp?.addSlave(IMedia.Slave.Type.Subtitle, Uri.parse(url), select)
        externalSubs += url
        pendingSubNames += Uri.decode(url.substringAfterLast('/')).replace(Regex("^\\d{13}_"), "")
    }

    private fun onPlayerEvent(ev: MediaPlayer.Event) {
        val p = mp ?: return
        when (ev.type) {
            MediaPlayer.Event.Playing -> {
                ownTracksKnown = true
                loading.visibility = View.GONE
                btnPlay.setImageResource(R.drawable.ic_pause)
                if (!tracksChecked) { tracksChecked = true; h.postDelayed({ pickDefaultSubtitle() }, 1200) }
                scheduleHide()
            }
            MediaPlayer.Event.Paused -> { btnPlay.setImageResource(R.drawable.ic_play); saveProgress() }
            MediaPlayer.Event.Buffering -> loading.visibility = if (ev.buffering < 100f) View.VISIBLE else View.GONE
            MediaPlayer.Event.LengthChanged -> { length = ev.lengthChanged; timeTotal.text = fmtTime(length) }
            MediaPlayer.Event.TimeChanged -> {
                if (length <= 0) { length = p.length; timeTotal.text = fmtTime(length) }
                if (pendingSeek == null && !userDragging) updateTime(ev.timeChanged)
                val now = System.currentTimeMillis()
                if (now - lastSave > 5000) { lastSave = now; saveProgress() }
            }
            MediaPlayer.Event.ESAdded ->
                if (ev.esChangedType == IMedia.Track.Type.Text && ownTracksKnown && pendingSubNames.isNotEmpty())
                    extSubNames[ev.esChangedID] = pendingSubNames.removeFirst()
            MediaPlayer.Event.EndReached -> onEnd()
            MediaPlayer.Event.EncounteredError -> {
                loading.visibility = View.GONE
                flashOsd("😵 無法播放這個檔案", 4000)
                showControls()
            }
        }
    }

    private fun pickDefaultSubtitle() {
        val p = mp ?: return
        if (p.spuTrack != -1 || externalSubs.isNotEmpty()) return
        val tracks = p.spuTracks ?: return
        val zh = tracks.firstOrNull { it.id != -1 && Regex("(?i)chi|zho|chinese|中|繁|簡|简|cht|chs|big5|\\bzh").containsMatchIn(it.name ?: "") }
        if (zh != null) p.setSpuTrack(zh.id)
    }

    private fun onEnd() {
        if (endHandled) return
        endHandled = true
        current?.let { app.history.put(HistoryItem(server.id, it.path, if (length > 0) length else 1, if (length > 0) length else 1, System.currentTimeMillis())) }
        if (app.settings.autoNext && index < playlist.size - 1) {
            flashOsd("⏭ 下一集：${playlist[index + 1].name}", 2500)
            h.postDelayed({ startItem(index + 1, RESUME_YES) }, 600)
        } else {
            toast("播完囉！")
            finish()
        }
    }

    private fun saveProgress() {
        val p = mp ?: return
        val e = current ?: return
        if (endHandled) return
        val pos = p.time
        val len = if (length > 0) length else p.length
        if (pos < 3000 && app.history.get(server.id, e.path) == null) return
        if (pos <= 0) return
        app.history.put(HistoryItem(server.id, e.path, pos, len, System.currentTimeMillis()))
    }

    // ---------------------------------------------------------------- controls

    private fun setupControls() {
        val ids = intArrayOf(R.id.btnBack, R.id.btnPrev, R.id.btnRew, R.id.btnPlay, R.id.btnFf, R.id.btnNext, R.id.btnSubs, R.id.btnAudio, R.id.btnMore)
        ids.forEach { findViewById<View>(it).focusPop(1.2f) }
        // on-screen back behaves exactly like the remote's back
        findViewById<View>(R.id.btnBack).setOnClickListener { onBackPressedDispatcher.onBackPressed() }
        findViewById<View>(R.id.btnPrev).setOnClickListener { prev() }
        findViewById<View>(R.id.btnNext).setOnClickListener { next() }
        findViewById<View>(R.id.btnRew).setOnClickListener { seekBy(-app.settings.seekStep * 1000L) }
        findViewById<View>(R.id.btnFf).setOnClickListener { seekBy(30_000) }
        btnPlay.setOnClickListener { togglePlay() }
        findViewById<View>(R.id.btnSubs).setOnClickListener { subtitleMenu() }
        findViewById<View>(R.id.btnAudio).setOnClickListener { audioMenu() }
        findViewById<View>(R.id.btnMore).setOnClickListener { moreMenu() }
        seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar, progress: Int, fromUser: Boolean) {
                if (fromUser && userDragging && length > 0) timeCur.text = fmtTime(progress * length / 1000)
            }
            override fun onStartTrackingTouch(sb: SeekBar) { userDragging = true; h.removeCallbacks(hideRunnable) }
            override fun onStopTrackingTouch(sb: SeekBar) {
                userDragging = false
                if (length > 0) { pendingSeek = sb.progress * length / 1000; applySeek() }
                scheduleHide()
            }
        })
        seek.keyProgressIncrement = 0  // we handle D-pad seeking ourselves
    }

    private fun updateTime(t: Long) {
        timeCur.text = fmtTime(t)
        if (length > 0) seek.progress = (t * 1000 / length).toInt()
    }

    private fun showControls(focus: View? = null) {
        if (!controlsVisible) {
            controlsVisible = true
            for (v in listOf(controls, topBar)) { v.alpha = 0f; v.visibility = View.VISIBLE; v.animate().alpha(1f).setDuration(150).start() }
            mp?.let { updateTime(it.time) }
            (focus ?: btnPlay).requestFocus()
            liftSubtitles(true)
        } else focus?.requestFocus()
        scheduleHide()
    }

    private fun hideControls() {
        if (!controlsVisible) return
        controlsVisible = false
        h.removeCallbacks(hideRunnable)
        for (v in listOf(controls, topBar)) v.animate().alpha(0f).setDuration(150).withEndAction { if (!controlsVisible) v.visibility = View.GONE }.start()
        findViewById<View>(R.id.root).requestFocus()
        liftSubtitles(false)
    }

    /** Subtitles sit at the bottom of the picture, behind the control bar; move them above it while it is shown. */
    private fun liftSubtitles(up: Boolean) {
        val sv = videoLayout.findViewById<View>(org.videolan.R.id.surface_subtitles) ?: return
        var lift = 0f
        if (up) {
            val root = findViewById<View>(R.id.root)
            val lp = controls.layoutParams as ViewGroup.MarginLayoutParams
            val barTop = root.height - lp.height - lp.bottomMargin
            val a = IntArray(2); val r = IntArray(2)
            sv.getLocationInWindow(a); root.getLocationInWindow(r)
            val subBottom = a[1] - r[1] - sv.translationY + sv.height
            lift = (subBottom - barTop).coerceIn(0f, root.height / 3f)
        }
        sv.animate().translationY(-lift).setDuration(150).start()
    }

    private fun scheduleHide() {
        h.removeCallbacks(hideRunnable)
        if (controlsVisible && mp?.isPlaying == true) h.postDelayed(hideRunnable, 5000)
    }

    private fun togglePlay() {
        val p = mp ?: return
        if (p.isPlaying) { p.pause(); flashOsd("⏸ 暫停", 800) } else { p.play(); flashOsd("▶ 播放", 800) }
        scheduleHide()
    }

    private fun prev() {
        val p = mp
        if (p != null && p.time > 5000 && index == 0) { p.time = 0; return }
        if (index > 0) startItem(index - 1, RESUME_ASK) else flashOsd("已經是第一個檔案")
    }

    private fun next() {
        if (index < playlist.size - 1) startItem(index + 1, RESUME_ASK) else flashOsd("已經是最後一個檔案")
    }

    private fun seekBy(delta: Long) {
        val p = mp ?: return
        val len = if (length > 0) length else p.length
        val base = pendingSeek ?: p.time
        val target = if (len > 0) (base + delta).coerceIn(0, maxOf(0, len - 2000)) else maxOf(0, base + delta)
        pendingSeek = target
        val sign = if (delta >= 0) "⏩ +" else "⏪ -"
        osd.text = "$sign${Math.abs(delta) / 1000}s   ${fmtTime(target)} / ${fmtTime(len)}"
        osd.visibility = View.VISIBLE
        if (len > 0) {
            val prog = (target * 1000 / len).toInt()
            miniProgress.progress = prog
            if (controlsVisible) { seek.progress = prog; timeCur.text = fmtTime(target) } else miniProgress.visibility = View.VISIBLE
        }
        h.removeCallbacks(hideOsdRunnable)
        h.removeCallbacks(applySeekRunnable)
        h.postDelayed(applySeekRunnable, 550)
        scheduleHide()
    }

    private fun applySeek() {
        val t = pendingSeek ?: return
        mp?.setTime(t, false)
        pendingSeek = null
        h.postDelayed(hideOsdRunnable, 1200)
    }

    private fun flashOsd(msg: String, ms: Long = 1800) {
        osd.text = msg; osd.visibility = View.VISIBLE
        miniProgress.visibility = View.GONE
        h.removeCallbacks(hideOsdRunnable); h.postDelayed(hideOsdRunnable, ms)
    }

    private fun stepFor(repeat: Int): Long {
        val base = app.settings.seekStep * 1000L
        return when { repeat > 30 -> base * 12; repeat > 15 -> base * 6; repeat > 5 -> base * 3; else -> base }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val code = event.keyCode
        if (event.action == KeyEvent.ACTION_DOWN) {
            // media keys work in every state
            when (code) {
                KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_SPACE -> { togglePlay(); return true }
                KeyEvent.KEYCODE_MEDIA_PLAY -> { mp?.play(); return true }
                KeyEvent.KEYCODE_MEDIA_PAUSE -> { mp?.pause(); return true }
                KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> { seekBy(30_000); return true }
                KeyEvent.KEYCODE_MEDIA_REWIND -> { seekBy(-app.settings.seekStep * 1000L); return true }
                KeyEvent.KEYCODE_MEDIA_NEXT, KeyEvent.KEYCODE_CHANNEL_UP -> { if (event.repeatCount == 0) next(); return true }
                KeyEvent.KEYCODE_MEDIA_PREVIOUS, KeyEvent.KEYCODE_CHANNEL_DOWN -> { if (event.repeatCount == 0) prev(); return true }
                KeyEvent.KEYCODE_CAPTIONS -> { subtitleMenu(); return true }
                KeyEvent.KEYCODE_MENU, KeyEvent.KEYCODE_INFO -> { if (event.repeatCount == 0) { if (controlsVisible) moreMenu() else showControls() }; return true }
            }
            if (!controlsVisible) {
                when (code) {
                    KeyEvent.KEYCODE_DPAD_LEFT -> { seekBy(-stepFor(event.repeatCount)); return true }
                    KeyEvent.KEYCODE_DPAD_RIGHT -> { seekBy(stepFor(event.repeatCount)); return true }
                    KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                        if (event.repeatCount == 0) { togglePlay(); showControls(btnPlay) }
                        return true
                    }
                    KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN -> { if (event.repeatCount == 0) showControls(); return true }
                }
            } else {
                scheduleHide()
                // The seek bar is not focusable (it used to swallow LEFT/RIGHT, so the subtitle, audio and
                // more buttons after it could not be reached with the remote). With the bar shown, LEFT/RIGHT
                // move between buttons; seeking is done with ⏪/⏩ here or LEFT/RIGHT while the bar is hidden.
                if (code == KeyEvent.KEYCODE_DPAD_UP && currentFocus?.parent === controls) {
                    findViewById<View>(R.id.btnBack).requestFocus(); return true
                }
                if (code == KeyEvent.KEYCODE_DPAD_DOWN && currentFocus?.parent === topBar) {
                    btnPlay.requestFocus(); return true
                }
            }
        } else if (event.action == KeyEvent.ACTION_UP && !controlsVisible) {
            when (code) {
                KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_CENTER,
                KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN -> return true
            }
        }
        return super.dispatchKeyEvent(event)
    }

    // ---------------------------------------------------------------- menus

    /** VLC's "Track 2 - [Japanese]" -> "字幕 2 - [日文]"; "日文 - [Japanese]" -> "日文". */
    private fun trackLabel(name: String?, id: Int, noun: String): String {
        var s = (name ?: "Track $id").replace(Regex("^Track "), "$noun ")
        s = s.replace(Regex("\\[([^\\]]+)]")) { m -> "[" + (LANG_ZH[m.groupValues[1]] ?: m.groupValues[1]) + "]" }
        Regex("^(.+) - \\[(.+)]$").matchEntire(s)?.let { if (it.groupValues[1] == it.groupValues[2]) s = it.groupValues[1] }
        return s
    }

    private fun subtitleMenu() {
        val p = mp ?: return
        h.removeCallbacks(hideRunnable)
        val tracks = (p.spuTracks ?: emptyArray()).filter { it.id != -1 }
        val cur = p.spuTrack
        val labels = ArrayList<String>()
        val actions = ArrayList<() -> Unit>()
        labels += "🚫 關閉字幕"; actions += { p.setSpuTrack(-1) }
        var checked = if (cur == -1) 0 else -1
        tracks.forEach { t ->
            if (t.id == cur) checked = labels.size
            val vlcName: String? = t.name
            val file = extSubNames[t.id]?.takeIf { vlcName == null || Regex("^Track \\d+$").matches(vlcName) }
            labels += if (file != null) "📄 外掛字幕：$file" else "💬 " + trackLabel(t.name, t.id, "字幕")
            actions += { p.setSpuTrack(t.id) }
        }
        labels += "📂 載入資料夾中的字幕檔…"; actions += { folderSubMenu() }
        labels += "🔍 線上搜尋字幕…"; actions += { onlineSubSearch() }
        labels += "⏱ 字幕時間調整（目前 ${"%+.1f".format(subDelayMs / 1000.0)} 秒）"; actions += { subDelayMenu() }
        labels += "🔤 字幕大小（${arrayOf("小", "標準", "大", "特大")[app.settings.subSize.coerceIn(0, 3)]}）"; actions += { subSizeMenu() }
        labels += "🈶 字幕編碼（${encLabel(app.settings.subEncoding)}）"; actions += { subEncMenu() }
        pickList("字幕", labels, checked) { actions[it]() }.setOnDismissListener { scheduleHide() }
    }

    private fun folderSubMenu() {
        if (folderSubs.isEmpty()) { flashOsd("這個資料夾裡沒有字幕檔"); return }
        val base = Media.baseName(current?.name ?: "").lowercase()
        val sorted = folderSubs.sortedByDescending { if (it.name.lowercase().startsWith(base)) 1 else 0 }
        pickList("選擇字幕檔", sorted.map { it.name }) { i ->
            addSub(app.stream.url(server.id, sorted[i].path), true)
            flashOsd("已載入字幕：${sorted[i].name}")
        }
    }

    private fun onlineSubSearch() {
        val s = app.settings
        if (s.osApiKey.isBlank()) {
            AlertDialog.Builder(this).setTitle("需要 OpenSubtitles API 金鑰")
                .setMessage("線上搜尋字幕使用 OpenSubtitles.com。\n請到「設定」填入免費的 API 金鑰（opensubtitles.com → 登入 → API Consumers 建立）。\n建議同時填入帳號密碼，下載次數會比較多。")
                .setPositiveButton("知道了", null).show()
            return
        }
        val e = current ?: return
        val query = OpenSubtitles.cleanQuery(e.name)
        flashOsd("🔍 搜尋「$query」的字幕中…", 15000)
        lifecycleScope.launch {
            val res = withContext(Dispatchers.IO) {
                runCatching {
                    val os = OpenSubtitles(s.osApiKey, s.osUser, s.osPass)
                    val hash = runCatching {
                        app.smb.openFile(server, e.path).use { f -> OpenSubtitles.hash(f, f.fileInformation.standardInformation.endOfFile) }
                    }.getOrNull()
                    os to os.search(query, hash, s.osLangs)
                }
            }
            res.onFailure { flashOsd("😵 搜尋失敗：${it.message}", 4000) }
            res.onSuccess { (os, list) ->
                if (list.isEmpty()) { flashOsd("找不到「$query」的字幕", 3000); return@onSuccess }
                osd.visibility = View.GONE
                pickList("線上字幕（${list.size}）", list.take(40).map { r ->
                    (if (r.hashMatch) "🎯 " else "") + "[${r.language}] ${r.release.ifBlank { r.fileName }}  ⬇${r.downloads}"
                }) { i ->
                    val r = list[i]
                    flashOsd("⬇ 下載字幕中…", 15000)
                    lifecycleScope.launch {
                        val dl = withContext(Dispatchers.IO) {
                            runCatching {
                                val (name, bytes) = os.download(r.fileId)
                                val dir = File(cacheDir, "subs").apply { mkdirs() }
                                val safe = name.replace(Regex("[\\\\/:*?\"<>|]"), "_").ifBlank { "sub.srt" }
                                File(dir, "${System.currentTimeMillis()}_$safe").apply { writeBytes(bytes) }
                            }
                        }
                        dl.onSuccess { f -> addSub(Uri.fromFile(f).toString(), true); flashOsd("✔ 已載入線上字幕") }
                        dl.onFailure { flashOsd("😵 下載失敗：${it.message}", 4000) }
                    }
                }
            }
        }
    }

    private fun subDelayMenu() {
        val values = (-20..20).map { it * 500L }
        val labels = values.map { if (it == 0L) "0 秒（不調整）" else "%+.1f 秒".format(it / 1000.0) + if (it < 0) "（字幕提早）" else "（字幕延後）" }
        pickList("字幕時間調整", labels, values.indexOf(subDelayMs)) { i ->
            subDelayMs = values[i]; mp?.spuDelay = subDelayMs * 1000
            flashOsd("字幕 ${"%+.1f".format(subDelayMs / 1000.0)} 秒")
        }
    }

    private fun subSizeMenu() {
        pickList("字幕大小", listOf("小", "標準", "大", "特大"), app.settings.subSize) { i ->
            if (i != app.settings.subSize) { app.settings.subSize = i; restartPlayer() }
        }
    }

    private val encodings = listOf("" to "自動", "UTF-8" to "UTF-8", "Big5" to "繁體 Big5", "GB18030" to "簡體 GBK/GB18030", "Shift_JIS" to "日文 Shift-JIS", "CP949" to "韓文 CP949")
    private fun encLabel(v: String) = encodings.firstOrNull { it.first == v }?.second ?: v

    private fun subEncMenu() {
        pickList("字幕編碼（亂碼時切換）", encodings.map { it.second }, encodings.indexOfFirst { it.first == app.settings.subEncoding }) { i ->
            if (encodings[i].first != app.settings.subEncoding) { app.settings.subEncoding = encodings[i].first; restartPlayer() }
        }
    }

    private fun audioMenu() {
        val p = mp ?: return
        h.removeCallbacks(hideRunnable)
        val tracks = (p.audioTracks ?: emptyArray()).filter { it.id != -1 }
        val labels = ArrayList<String>(); val actions = ArrayList<() -> Unit>()
        var checked = -1
        tracks.forEach { t ->
            if (t.id == p.audioTrack) checked = labels.size
            labels += "🎵 " + trackLabel(t.name, t.id, "音軌"); actions += { p.setAudioTrack(t.id) }
        }
        if (tracks.isEmpty()) { labels += "（沒有可選的音軌）"; actions += {} }
        labels += "⏱ 聲音時間調整（目前 ${"%+.1f".format(audioDelayMs / 1000.0)} 秒）"
        actions += {
            val values = (-20..20).map { it * 250L }
            pickList("聲音時間調整", values.map { if (it == 0L) "0 秒" else "%+.2f 秒".format(it / 1000.0) }, values.indexOf(audioDelayMs)) { i ->
                audioDelayMs = values[i]; p.audioDelay = audioDelayMs * 1000
            }
        }
        pickList("音軌", labels, checked) { actions[it]() }.setOnDismissListener { scheduleHide() }
    }

    private val scales = listOf(
        MediaPlayer.ScaleType.SURFACE_BEST_FIT to "最佳大小", MediaPlayer.ScaleType.SURFACE_FILL to "拉伸填滿",
        MediaPlayer.ScaleType.SURFACE_FIT_SCREEN to "放大裁切", MediaPlayer.ScaleType.SURFACE_16_9 to "16:9",
        MediaPlayer.ScaleType.SURFACE_4_3 to "4:3", MediaPlayer.ScaleType.SURFACE_ORIGINAL to "原始大小",
    )

    private fun applyScale() { mp?.videoScale = scales[scaleIdx].first }

    private fun moreMenu() {
        h.removeCallbacks(hideRunnable)
        val labels = listOf(
            "📃 選集（${index + 1}/${playlist.size}）",
            "🖼 畫面比例：${scales[scaleIdx].second}",
            "⚡ 播放速度：${rate}x",
            "🔁 播完自動下一集：${if (app.settings.autoNext) "開" else "關"}",
            "🧩 硬體解碼：${if (app.settings.hwDecode) "開" else "關（相容模式）"}",
        )
        pickList("更多", labels) { i ->
            when (i) {
                0 -> pickList("選集", playlist.map { e ->
                    val hst = app.history.get(server.id, e.path)
                    e.name + when { hst == null -> ""; hst.finished -> "  ✔"; else -> "  （看到 ${fmtTime(hst.position)}）" }
                }, index) { j -> if (j != index) startItem(j, RESUME_ASK) }
                1 -> pickList("畫面比例", scales.map { it.second }, scaleIdx) { j -> scaleIdx = j; applyScale(); flashOsd(scales[j].second) }
                2 -> {
                    val rates = listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f)
                    pickList("播放速度", rates.map { "${it}x" }, rates.indexOf(rate)) { j -> rate = rates[j]; mp?.rate = rate; flashOsd("速度 ${rate}x") }
                }
                3 -> { app.settings.autoNext = !app.settings.autoNext; flashOsd("自動下一集：${if (app.settings.autoNext) "開" else "關"}") }
                4 -> { app.settings.hwDecode = !app.settings.hwDecode; flashOsd("硬體解碼：${if (app.settings.hwDecode) "開" else "關"}"); restartPlayer() }
            }
        }.setOnDismissListener { scheduleHide() }
    }

    // ---------------------------------------------------------------- lifecycle

    override fun onPause() {
        super.onPause()
        saveProgress()
    }

    override fun onStop() {
        super.onStop()
        mp?.let { if (it.isPlaying) it.pause() }
    }

    override fun onDestroy() {
        h.removeCallbacksAndMessages(null)
        saveProgress()
        releasePlayer()
        super.onDestroy()
    }

    companion object {
        const val EXTRA_SERVER = "server"
        const val EXTRA_PATH = "path"
        const val EXTRA_RESUME = "resume"
        const val RESUME_ASK = 0
        const val RESUME_YES = 1
        const val RESUME_NO = 2

        /** VLC writes track languages in English. */
        private val LANG_ZH = mapOf(
            "Chinese" to "中文", "Cantonese" to "粵語", "Japanese" to "日文", "English" to "英文", "Korean" to "韓文",
            "Thai" to "泰文", "Vietnamese" to "越南文", "Indonesian" to "印尼文", "Malay" to "馬來文",
            "French" to "法文", "German" to "德文", "Spanish" to "西班牙文", "Italian" to "義大利文",
            "Portuguese" to "葡萄牙文", "Russian" to "俄文", "Arabic" to "阿拉伯文", "Hindi" to "印地文",
        )
    }
}
