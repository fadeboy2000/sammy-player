package com.mina.sammyplayer.ui

import android.graphics.Color
import android.graphics.RectF
import android.hardware.display.DisplayManager
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Display
import android.view.Gravity
import android.view.KeyEvent
import android.view.SurfaceView
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.SeekBar
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AlertDialog
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import com.mina.sammyplayer.R
import com.mina.sammyplayer.data.CoverPref
import com.mina.sammyplayer.data.FolderPref
import com.mina.sammyplayer.data.HistoryItem
import com.mina.sammyplayer.data.Server
import com.mina.sammyplayer.data.SmbEntry
import com.mina.sammyplayer.data.SubPref
import com.mina.sammyplayer.data.TrackPref
import com.mina.sammyplayer.smb.Media
import com.mina.sammyplayer.subs.CueList
import com.mina.sammyplayer.subs.CueParser
import com.mina.sammyplayer.subs.OpenSubtitles
import com.mina.sammyplayer.subs.PlayClock
import com.mina.sammyplayer.subs.SubFonts
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.videolan.libvlc.LibVLC
import org.videolan.libvlc.MediaPlayer
import org.videolan.libvlc.interfaces.IMedia
import org.videolan.libvlc.util.VLCVideoLayout
import java.io.File
import kotlin.math.roundToInt
import org.videolan.libvlc.Media as VlcMedia

class PlayerActivity : ThemedActivity() {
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
    private lateinit var coverBox: View
    private lateinit var subLine: View              // shows where subtitles stand while they are being moved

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
    // VLC names a subtitle file we add just "Track N". Remember which track came from which file (by url):
    // the file's own tracks exist once it starts playing, and ours are created after that, in order.
    private val extSubs = HashMap<Int, String>()
    private val pendingSubs = ArrayDeque<String>()
    private var ownTracksKnown = false

    // Plain text subtitles are drawn by the app (SubtitleView), so that the picture does not wait for them. Their
    // track is then off in VLC, and [ownSpu] is the one on screen: read and change it with spu() and selectSpu().
    private lateinit var subView: SubtitleView
    private var ownSpu = -1
    private var ownCues: CueList? = null
    private val fileCues = HashMap<String, CueList>()   // subtitle files read so far, by url
    private val clock = PlayClock()
    private var spuChangedAt = 0L
    private val subTick = object : Runnable {
        override fun run() {
            val t = clock.position(SystemClock.uptimeMillis())
            subView.show(ownCues?.takeIf { t >= 0 }?.at(t - subDelayMs) ?: emptyList())
            h.postDelayed(this, 30)
        }
    }

    // Audio and subtitle choices made in one episode are remembered for its folder and used for the others.
    private var folderPref: FolderPref? = null
    private var fileSub: SubPref? = null            // the subtitle picked by hand for this very file, earlier
    private var subChoice: SubPref? = null          // the subtitle this file starts with (Media.startSub)
    private var subSource = SUB_NONE                // ... and where that choice comes from
    private var wantedSubUrl: String? = null        // the subtitle file that choice means, for this episode
    private var pickedAudio = false                 // chosen by hand for this file: leave it alone
    private var pickedSub = false
    private var tracksReady = false
    private var choiceUntil = 0L                    // tracks that show up until then still get the choice
    private val announced = HashSet<String>()
    private var restoreTracks: TrackState? = null   // the same file playing again: put its tracks back
    private var lastState: TrackState? = null       // tracks on screen while it last played (gone once it fails)
    private var lastStateAt = 0L
    private val tracksReadyRunnable = Runnable { tracksReady = true; applyTrackChoice(); if (videoW == 0) { readVideoSize(); placeCover() } }
    private val applyTracksRunnable = Runnable { applyTrackChoice() }

    // Did the file really play? A NAS that does not answer must not count as watched or skip to the next episode.
    private var currentUrl: String? = null
    private var currentStart = 0L
    private var playStartedAt = 0L
    private var lastTimeSeen = -1L
    private var playedMs = 0L
    private var retriedAfterError = false
    private var firstTryAt = 0L
    private var gaveUp = false                      // failed twice: ▶ tries again
    private var retryRunnable: Runnable? = null
    @Volatile private var listingSince = 0L
    private var waitingForNas = false

    // A box over subtitles burned into the picture, remembered per folder; ours are drawn on top of it.
    private var cover: CoverPref? = null
    private var adjusting = ADJ_NONE                // moving and sizing the box, or moving subtitles, with the remote
    private var swallowBackUp = false               // the BACK that ended adjusting must not also leave the player
    private var videoW = 0; private var videoH = 0; private var videoSar = 1f   // the current file's picture

    private val hideRunnable = Runnable { hideControls() }
    private val hideOsdRunnable = Runnable {
        if (adjusting != ADJ_NONE) showAdjustHint() else { osd.visibility = View.GONE; miniProgress.visibility = View.GONE }
    }
    private var info: TextView? = null              // "播放資訊", while it is on
    private val infoRunnable = object : Runnable { override fun run() { updateInfo(); h.postDelayed(this, 1000) } }

    // The TV's refresh rate follows the video's frame rate (a setting). The picture waits while the TV switches.
    private var videoFps = 0f
    private var switchingRate = false
    private val displays by lazy { getSystemService(DisplayManager::class.java) }
    private val rateSwitched = Runnable { endRateSwitch() }
    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(id: Int) {}
        override fun onDisplayRemoved(id: Int) {}
        override fun onDisplayChanged(id: Int) {
            if (switchingRate) { h.removeCallbacks(rateSwitched); h.postDelayed(rateSwitched, 1500) }   // the TV needs a moment to show a picture again
        }
    }
    private val applySeekRunnable = Runnable { applySeek() }

    /** While the NAS keeps the player waiting (its disks spinning up), say so instead of showing a black screen. */
    private val nasWatch = object : Runnable {
        override fun run() {
            val now = System.currentTimeMillis()
            val waited = maxOf(app.stream.stalledMs(), if (listingSince > 0) now - listingSince else 0L)
            if (waited >= 4000) {
                waitingForNas = true
                loading.visibility = View.VISIBLE
                osd.text = "⏳ NAS 喚醒中，請稍候…（${waited / 1000} 秒）"
                osd.visibility = View.VISIBLE; miniProgress.visibility = View.GONE; placeOsd()
                h.removeCallbacks(hideOsdRunnable)
            } else if (waitingForNas) {
                waitingForNas = false
                if (adjusting != ADJ_NONE) showAdjustHint() else osd.visibility = View.GONE
                if (ownTracksKnown && mp?.isPlaying == true) loading.visibility = View.GONE
            }
            h.postDelayed(this, 1000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.BLACK))  // the style's page would show around the picture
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
        coverBox = findViewById(R.id.coverBox)
        subLine = findViewById(R.id.subLine)
        subView = findViewById(R.id.subs)

        server = app.servers.get(intent.getStringExtra(EXTRA_SERVER) ?: "") ?: run { finish(); return }
        val path = intent.getStringExtra(EXTRA_PATH) ?: run { finish(); return }
        folder = path.substringBeforeLast('/', "")
        findViewById<TextView>(R.id.title).text = path.substringAfterLast('/')
        cover = app.folderPrefs.get(server.id, folder)?.cover   // before the player: it changes its options
        videoLayout.addOnLayoutChangeListener { _, l, t, r, b, ol, ot, or, ob -> if (r - l != or - ol || b - t != ob - ot) placeCover() }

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
            listingSince = System.currentTimeMillis()
            val res = withContext(Dispatchers.IO) { runCatching { app.smb.list(server, folder) } }
            listingSince = 0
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
            "--freetype-background-opacity=0",
            "--freetype-rel-fontsize=" + intArrayOf(20, 16, 12, 9).getOrElse(s.subSize) { 16 },
            "--no-sub-autodetect-file",
            // VLC draws subtitles on the thread that shows the frames, at the video's own size. For a 4K video a
            // line took longer than a frame lasts, and the picture froze whenever a new subtitle came up. The
            // shadow is about a third of that work; the outline keeps the text readable without it.
            "--freetype-shadow-opacity=0",
        )
        SubFonts.install(this, s.subFont, s.subWeight)?.let { opts += listOf("--freetype-font=$it", "--freetype-monofont=$it") }
        if (s.subEncoding.isNotBlank()) opts += "--subsdec-encoding=" + s.subEncoding
        // A box lies between the picture and the subtitle layer, and moving subtitles moves that layer. Keep them
        // on it when a file is decoded in software too: the OpenGL output would paint them into the picture.
        if (cover?.on == true || s.subPos >= 0 || adjusting == ADJ_POS) opts += "--vout=android_display,gles2"
        cover?.takeIf { it.on }?.let { c ->
            // on white: black text with a white edge
            if (c.color == CoverPref.WHITE) opts += listOf("--freetype-color=0", "--freetype-outline-color=16777215")
        }
        return opts
    }

    private fun createPlayer() {
        val lib = LibVLC(this, vlcOptions())
        SubFonts.setup(this)
        val p = MediaPlayer(lib)
        p.attachViews(videoLayout, null, true, false)
        // Subtitles get a layer above the window, so a box over burned-in subtitles (a view) stays under them.
        videoLayout.findViewById<SurfaceView>(org.videolan.R.id.surface_subtitles)?.setZOrderOnTop(true)
        p.setEventListener { ev -> onPlayerEvent(ev) }
        libVLC = lib; mp = p
        applyScale()
        val font = app.settings.subFont; val weight = app.settings.subWeight
        lifecycleScope.launch { subView.setFace(withContext(Dispatchers.IO) { SubFonts.typeface(this@PlayerActivity, font, weight) }) }
        placeSubtitles()
    }

    // ---------------------------------------------------------------- text subtitles drawn by the app

    /** The subtitle track on screen, whoever draws it; -1: none. */
    private fun spu(): Int = if (ownSpu != -1) ownSpu else mp?.spuTrack ?: -1

    private fun selectSpu(id: Int) {
        val p = mp ?: return
        ownCues = if (id == -1) null else cuesOf(id)
        ownSpu = if (ownCues != null) id else -1
        spuChangedAt = SystemClock.uptimeMillis()
        val vlc = if (ownCues != null) -1 else id
        if (p.spuTrack != vlc) p.setSpuTrack(vlc)
    }

    /** The subtitles of a track the app can draw; null: VLC draws it (styled, pictures, not read yet). */
    private fun cuesOf(id: Int): CueList? {
        extSubs[id]?.let { return fileCues[it] }
        val e = current ?: return null
        val own = embeddedSubs()
        val i = own.indexOfFirst { it.id == id }
        return if (i < 0) null else app.stream.mkvSubs(server.id, e.path)?.cues(i, own.size)
    }

    /** VLC turns tracks on by itself (the file's default one, a file just added): take over the ones the app can draw. */
    private fun adoptSpu() {
        if (SystemClock.uptimeMillis() - spuChangedAt < 1500) return   // VLC may still name the track from before
        val s = mp?.spuTrack ?: return
        if (s != -1 && cuesOf(s) != null) selectSpu(s)
    }

    private fun readSubFile(url: String) {
        fileCues.remove(url)
        if (!CueParser.canRead(subFileName(url))) return
        val smbPath = folderSubs.firstOrNull { app.stream.url(server.id, it.path) == url }?.path
        val encoding = app.settings.subEncoding
        lifecycleScope.launch {
            val cues = withContext(Dispatchers.IO) {
                runCatching {
                    val bytes = if (smbPath != null) app.smb.openFile(server, smbPath).use { f -> f.inputStream.use { it.readBytes() } }
                        else File(Uri.parse(url).path!!).readBytes()
                    CueParser.parse(CueParser.decode(bytes, encoding))
                }.getOrNull()
            }
            if (cues.isNullOrEmpty() || url !in externalSubs) return@launch   // not what its name says: VLC tries it
            fileCues[url] = CueList(cues)
            adoptSpu()
        }
    }

    private fun releasePlayer() {
        mp?.let { it.setEventListener(null); it.stop(); it.detachViews(); it.release() }
        libVLC?.release()
        mp = null; libVLC = null
    }

    /** Re-create LibVLC (needed for subtitle size / encoding changes) and continue at the same spot. */
    private fun restartPlayer() {
        val pos = mp?.time?.takeIf { it > 0 } ?: currentStart
        val state = if (ownTracksKnown && !endHandled) trackState() else lastState
        val subs = ArrayList(externalSubs)
        releasePlayer(); createPlayer()
        currentUrl?.let { replay(it, pos, state, subs) }
    }

    /** The audio track and subtitle on screen now, to put back when the same file is played again. */
    private class TrackState(val audio: Int, val spu: Int, val spuUrl: String?)

    private fun trackState(): TrackState? {
        val p = mp ?: return null
        if (!ownTracksKnown) return null
        val spu = spu()
        return TrackState(p.audioTrack, spu, extSubs[spu])
    }

    /** Plays the current file again from [pos], with its subtitle files and the tracks that were on. */
    private fun replay(url: String, pos: Long, state: TrackState?, subs: List<String>) {
        if (state != null) playUrl(url, pos, sameFile = true, keepSubs = subs, restore = state)
        else playUrl(url, pos, sameFile = true)
    }

    private fun startItem(i: Int, resumeMode: Int) {
        if (i !in playlist.indices) { finish(); return }
        retryRunnable?.let { h.removeCallbacks(it) }; retryRunnable = null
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

    /**
     * [sameFile]: the file that was playing, again (new player, retry): what was chosen for it stays.
     * [keepSubs]: load exactly these subtitle files and put the [restore]d tracks back.
     */
    private fun playUrl(url: String, startMs: Long, sameFile: Boolean = false, keepSubs: List<String>? = null, restore: TrackState? = null) {
        val p = mp ?: return
        val lib = libVLC ?: return
        retryRunnable?.let { h.removeCallbacks(it) }; retryRunnable = null
        h.removeCallbacks(tracksReadyRunnable); h.removeCallbacks(applyTracksRunnable)
        gaveUp = false
        loading.visibility = View.VISIBLE
        tracksChecked = false; endHandled = false; length = 0
        ownSpu = -1; ownCues = null; spuChangedAt = 0; clock.reset(); subView.show(emptyList())
        externalSubs.clear(); extSubs.clear(); pendingSubs.clear(); ownTracksKnown = false
        tracksReady = false; choiceUntil = 0; restoreTracks = restore
        lastTimeSeen = -1; playedMs = 0; playStartedAt = System.currentTimeMillis()
        if (!sameFile) {
            pickedAudio = false; pickedSub = false; announced.clear(); retriedAfterError = false; lastState = null
            folderPref = app.folderPrefs.get(server.id, folder)
            fileSub = current?.let { app.filePrefs.sub(server.id, it.path) }
            videoW = 0; videoH = 0; videoFps = 0f; placeCover()
        }
        currentUrl = url; currentStart = startMs
        val m = VlcMedia(lib, Uri.parse(url))
        m.setHWDecoderEnabled(app.settings.hwDecode, false)
        m.addOption(":network-caching=3000")
        if (startMs > 0) m.addOption(":start-time=" + (startMs / 1000.0))
        p.media = m
        m.release()
        p.rate = rate
        p.play()
        if (subDelayMs != 0L) p.spuDelay = subDelayMs * 1000
        if (keepSubs != null) { keepSubs.forEach { addSub(it, it == restore?.spuUrl) }; return }
        // Auto-load the subtitle files named after the video (movie.mkv -> movie.zh.srt, movie.ass ...).
        // The subtitle the file starts with: the one picked by hand for it; else, until then, a file named after
        // it; else the folder's choice. A file goes first and is shown; with another choice (a track of the video,
        // or none) the files are only loaded, and the choice is made once the tracks are known.
        val name = current?.name ?: ""
        val subNames = folderSubs.map { it.name }
        val named = Media.namedSubs(name, subNames)
        val auto = if (named.isEmpty() && playlist.size == 1 && folderSubs.size == 1) subNames else named
        val start = Media.startSub(fileSub, folderPref?.sub, name, subNames)
        val sub = start.pref
        subChoice = sub
        subSource = when { sub == null -> SUB_NONE; fileSub != null -> SUB_OWN; start.named -> SUB_NAMED; else -> SUB_FOLDER }
        wantedSubUrl = start.file?.let { folderSubUrl(it) }
        val show = start.file != null || sub == null || sub.kind == SubPref.FILE
        (listOfNotNull(start.file) + auto.filter { it != start.file })
            .forEachIndexed { i, n -> addSub(folderSubUrl(n), show && i == 0) }
    }

    private fun folderSubUrl(name: String) = app.stream.url(server.id, folderSubs.first { it.name == name }.path)

    private fun addSub(url: String, select: Boolean) {
        mp?.addSlave(IMedia.Slave.Type.Subtitle, Uri.parse(url), select)
        externalSubs += url
        pendingSubs += url
        readSubFile(url)
    }

    /** A folder file's url, or a downloaded "1733123456789_Movie.zh.srt" -> the file's name. */
    private fun subFileName(url: String) = Uri.decode(url.substringAfterLast('/')).replace(Regex("^\\d{13}_"), "")

    private fun subTrackOf(url: String) = extSubs.entries.firstOrNull { it.value == url }?.key

    private fun onPlayerEvent(ev: MediaPlayer.Event) {
        val p = mp ?: return
        when (ev.type) {
            MediaPlayer.Event.Playing -> {
                ownTracksKnown = true
                adoptSpu()
                endHandled = false   // e.g. play pressed again after it gave up
                loading.visibility = View.GONE
                btnPlay.setImageResource(R.drawable.ic_pause)
                if (!tracksChecked) {
                    tracksChecked = true
                    choiceUntil = System.currentTimeMillis() + 30_000
                    h.postDelayed(tracksReadyRunnable, 1200)
                }
                scheduleHide()
            }
            MediaPlayer.Event.Paused -> { clock.pause(SystemClock.uptimeMillis()); btnPlay.setImageResource(R.drawable.ic_play); saveProgress() }
            MediaPlayer.Event.Buffering -> loading.visibility = if (ev.buffering < 100f) View.VISIBLE else View.GONE
            MediaPlayer.Event.LengthChanged -> { length = ev.lengthChanged; timeTotal.text = fmtTime(length) }
            MediaPlayer.Event.TimeChanged -> {
                val t = ev.timeChanged
                if (p.isPlaying) clock.report(t, SystemClock.uptimeMillis(), rate) else { clock.report(t, SystemClock.uptimeMillis(), rate); clock.pause(SystemClock.uptimeMillis()) }
                if (lastTimeSeen >= 0 && t - lastTimeSeen in 1L..4999L) playedMs += t - lastTimeSeen
                lastTimeSeen = t
                if (playedMs > 30_000) retriedAfterError = false   // playing fine again: a later failure gets its retry
                if (length <= 0) { length = p.length; timeTotal.text = fmtTime(length) }
                if (pendingSeek == null && !userDragging) updateTime(ev.timeChanged)
                val now = System.currentTimeMillis()
                if (now - lastSave > 5000) { lastSave = now; saveProgress() }
                if (tracksReady && now - lastStateAt > 1000) { lastStateAt = now; adoptSpu(); lastState = trackState() }
            }
            MediaPlayer.Event.ESAdded -> {
                if (ev.esChangedType == IMedia.Track.Type.Text && ownTracksKnown && pendingSubs.isNotEmpty())
                    extSubs[ev.esChangedID] = pendingSubs.removeFirst()
                // a subtitle file or track that shows up late still gets the folder's choice
                if (tracksReady && System.currentTimeMillis() < choiceUntil) {
                    h.removeCallbacks(applyTracksRunnable); h.postDelayed(applyTracksRunnable, 400)
                }
            }
            MediaPlayer.Event.Vout -> if (ev.voutCount > 0) { readVideoSize(); placeCover() }
            MediaPlayer.Event.EndReached -> onEnd()
            MediaPlayer.Event.EncounteredError -> if (!endHandled) { endHandled = true; handleFailure() }
        }
    }

    // ---------------------------------------------------------------- tracks remembered per folder

    private fun audioTracks() = (mp?.audioTracks ?: emptyArray()).filter { it.id != -1 }
    private fun embeddedSubs() = (mp?.spuTracks ?: emptyArray()).filter { it.id != -1 && it.id !in extSubs }

    /** VLC's "日語 - [Japanese]" -> "Japanese". */
    private fun langOf(name: String?) = name?.let { Regex("\\[([^\\]]+)]\\s*$").find(it)?.groupValues?.get(1) }

    /**
     * The track that best fits one remembered from another episode: the same name, else the same language,
     * else (when no track says its language) the same position.
     */
    private fun matchTrack(tracks: List<MediaPlayer.TrackDescription>, want: TrackPref): MediaPlayer.TrackDescription? {
        if (tracks.isEmpty()) return null
        val atIndex = tracks.getOrNull(want.index)
        fun best(c: List<MediaPlayer.TrackDescription>) = if (atIndex != null && c.any { it === atIndex }) atIndex else c.firstOrNull()
        if (want.name != null) best(tracks.filter { it.name == want.name })?.let { return it }
        if (want.lang != null) {
            best(tracks.filter { langOf(it.name) == want.lang })?.let { return it }
            if (tracks.any { langOf(it.name) != null }) return null
        }
        return atIndex
    }

    private fun chineseTrack() = embeddedSubs().firstOrNull { Regex("(?i)chi|zho|chinese|中|繁|簡|简|cht|chs|big5|\\bzh").containsMatchIn(it.name ?: "") }?.id

    /** Without a remembered choice: the best-named subtitle file is on already, else a Chinese track if none is. */
    private fun pickDefaultSubtitle() {
        val p = mp ?: return
        if (spu() != -1 || externalSubs.isNotEmpty()) return
        chineseTrack()?.let { selectSpu(it) }
    }

    /** The subtitle a file gets when the folder's choice does not exist in it; null: leave it as it is. */
    private fun defaultSubtitle(): Int? {
        val p = mp ?: return null
        externalSubs.firstOrNull()?.let { return subTrackOf(it) }   // null while it is still loading
        return if (spu() == -1) chineseTrack() else null
    }

    /** Puts back the tracks of a file played again, or makes the folder's remembered choice, or the default one. */
    private fun applyTrackChoice() {
        val p = mp ?: return
        restoreTracks?.let { r ->
            if (r.audio >= 0 && r.audio != p.audioTrack && audioTracks().any { it.id == r.audio }) p.setAudioTrack(r.audio)
            val spu = if (r.spuUrl != null) subTrackOf(r.spuUrl) else r.spu
            if (spu != null && spu != spu()) selectSpu(spu)
            return
        }
        val pref = folderPref
        val applied = ArrayList<String>()   // what the folder's choices did
        var namedLabel: String? = null      // the subtitle file named after this video, used on its first play
        if (!pickedAudio) pref?.audio?.let { a ->
            matchTrack(audioTracks(), a)?.let { t ->
                if (t.id != p.audioTrack) p.setAudioTrack(t.id)
                applied += "🎵 " + trackLabel(t.name, t.id, "音軌")
            }
        }
        val s = subChoice
        if (!pickedSub && s == null) pickDefaultSubtitle()
        if (!pickedSub && s != null) {
            var label: String? = null
            val spu: Int? = when (s.kind) {
                SubPref.OFF -> { label = "不顯示字幕"; -1 }
                SubPref.FILE -> wantedSubUrl.let { u ->
                    if (u == null) defaultSubtitle() else subTrackOf(u)?.also { label = "📄 " + subFileName(u) }
                }
                SubPref.EMBEDDED -> s.track?.let { matchTrack(embeddedSubs(), it) }
                    ?.let { t -> label = "💬 " + trackLabel(t.name, t.id, "字幕"); t.id } ?: defaultSubtitle()
                else -> null
            }
            if (spu != null && spu != spu()) selectSpu(spu)
            when (subSource) {
                SUB_FOLDER -> label?.let { applied += it }
                SUB_NAMED -> namedLabel = label
            }
        }
        val news = (applied + listOfNotNull(namedLabel)).filter { it !in announced }
        if (news.isNotEmpty()) {
            announced += news
            val lines = ArrayList<String>()
            if (applied.isNotEmpty()) lines += "📁 照這個資料夾的設定：" + applied.joinToString("　")
            namedLabel?.let { lines += "📄 這集有同名字幕檔，先用它：" + it.removePrefix("📄 ") }
            flashOsd(lines.joinToString("\n"), 3500)
        }
    }

    private fun rememberAudio(t: MediaPlayer.TrackDescription, index: Int) {
        pickedAudio = true
        app.folderPrefs.setAudio(server.id, folder, TrackPref(t.name, langOf(t.name), index))
        flashOsd("✔ 已記住，這個資料夾都用 🎵 " + trackLabel(t.name, t.id, "音軌"), 3500)
    }

    private fun rememberSub(pref: SubPref, msg: String) {
        pickedSub = true
        app.folderPrefs.setSub(server.id, folder, pref)
        current?.let { app.filePrefs.setSub(server.id, it.path, pref); fileSub = pref }
        flashOsd(msg, 3500)
    }

    /** A subtitle file was picked: the folder remembers it when it is one of the folder's files (not a download). */
    private fun rememberSubFile(url: String) {
        pickedSub = true
        val e = current ?: return
        val f = folderSubs.firstOrNull { app.stream.url(server.id, it.path) == url }
        if (f == null) { flashOsd("✔ 已換成 📄 ${subFileName(url)}"); return }
        rememberSub(SubPref(SubPref.FILE, file = f.name, video = e.name), "✔ 已記住，這個資料夾都用 📄 外掛字幕（${f.name}）")
    }

    // ---------------------------------------------------------------- end / failure

    /** The file did not play (NAS asleep or gone, network down): try once more from the same spot, then say so. */
    private fun handleFailure() {
        loading.visibility = View.GONE
        val url = currentUrl ?: return
        if (!retriedAfterError && !isFinishing) {
            retriedAfterError = true
            firstTryAt = playStartedAt
            val at = if (lastTimeSeen > 0) lastTimeSeen else currentStart
            val state = lastState; val subs = ArrayList(externalSubs)
            flashOsd("😵 讀取失敗，重新連線再試一次…", 4000)
            val r = Runnable { retryRunnable = null; if (currentUrl == url) replay(url, at, state, subs) }
            retryRunnable = r
            h.postDelayed(r, 2000)
        } else {
            val failedAt = current?.let { app.stream.lastFailure(server.id, it.path) } ?: 0L
            val nas = failedAt > 0 && failedAt >= firstTryAt   // the NAS did not deliver it, in either try
            flashOsd(if (nas) "😵 NAS 沒有回應，這個檔案現在播不了" else "😵 無法播放這個檔案（可能損壞或格式不支援）", 6000)
            gaveUp = true
            btnPlay.setImageResource(R.drawable.ic_play)
            showControls()
        }
    }

    private fun onEnd() {
        if (endHandled) return
        endHandled = true
        val e = current ?: return
        // Not the end of the video when the NAS stopped delivering it, or when it never really played.
        val nearEnd = length > 0 && lastTimeSeen >= length - 30_000
        val nasFailed = app.stream.lastFailure(server.id, e.path) >= playStartedAt
        if (!nearEnd && (nasFailed || playedMs < 2000)) { handleFailure(); return }
        app.history.put(HistoryItem(server.id, e.path, if (length > 0) length else 1, if (length > 0) length else 1, System.currentTimeMillis()))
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
            placeSubtitles()
            placeOsd()
        } else focus?.requestFocus()
        scheduleHide()
    }

    private fun hideControls() {
        if (!controlsVisible) return
        controlsVisible = false
        h.removeCallbacks(hideRunnable)
        for (v in listOf(controls, topBar)) v.animate().alpha(0f).setDuration(150).withEndAction { if (!controlsVisible) v.visibility = View.GONE }.start()
        findViewById<View>(R.id.root).requestFocus()
        placeSubtitles()
        placeOsd()
    }

    /**
     * Subtitles sit at the bottom of the picture, or where they were moved to on the screen. With a box over burned-in subtitles they move into the box,
     * and while the control bar is shown, above it.
     */
    private fun placeSubtitles() {
        val sv = videoLayout.findViewById<View>(org.videolan.R.id.surface_subtitles) ?: return
        var lift = 0f
        val c = cover; val r = videoRect()
        // VLC puts a subtitle's lower edge about SUB_MARGIN above the picture's: put it just inside the box
        if (c != null && c.on) { if (r != null) lift = r.height() * (c.bottom + SUB_GAP - SUB_MARGIN) / 1000f }
        else if (app.settings.subPos >= 0 && r != null) lift = videoLayout.height * app.settings.subPos / 1000f - ownSubGap(r)
        if (controlsVisible) {
            val root = findViewById<View>(R.id.root)
            val lp = controls.layoutParams as ViewGroup.MarginLayoutParams
            val barTop = root.height - lp.height - lp.bottomMargin
            val a = IntArray(2); val rr = IntArray(2)
            sv.getLocationInWindow(a); root.getLocationInWindow(rr)
            val subBottom = a[1] - rr[1] - sv.translationY + sv.height
            lift = maxOf(lift, (subBottom - barTop).coerceIn(0f, root.height / 3f))
        }
        r?.let {
            val rel = intArrayOf(20, 16, 12, 9).getOrElse(app.settings.subSize) { 16 }
            subView.place(it.height() / rel, ownSubGap(it) + lift, it.top + it.height() * SUB_MARGIN / 1000f, c != null && c.on && c.color == CoverPref.WHITE)
        }
        if (sv.translationY != -lift) sv.animate().translationY(-lift).setDuration(150).start()
    }

    /** From the bottom of the screen to where VLC puts a subtitle's lower edge, for the picture [r]. */
    private fun ownSubGap(r: RectF) = videoLayout.height - r.bottom + r.height() * SUB_MARGIN / 1000f

    /** Where subtitles stand now, in thousandths of the screen's height from its bottom. */
    private fun subPosNow(): Int {
        val p = app.settings.subPos
        if (p >= 0) return p
        val r = videoRect() ?: return SUB_MARGIN
        return (ownSubGap(r) * 1000 / videoLayout.height).roundToInt()
    }

    /** The remote moves subtitles up and down the screen, black bars included; BACK keeps the place for every video. */
    private fun adjustSubPos() {
        val before = vlcOptions()
        adjusting = ADJ_POS
        hideControls()
        if (vlcOptions() != before) restartPlayer()
        showAdjustHint()
    }

    private fun moveSubs(to: Int) {
        app.settings.subPos = if (to < 0) -1 else to.coerceAtMost(SUB_POS_MAX)
        placeSubtitles(); showAdjustHint()
    }

    private fun placeSubLine() {
        subLine.visibility = if (adjusting == ADJ_POS) View.VISIBLE else View.GONE
        subLine.translationY = -videoLayout.height * subPosNow() / 1000f
    }

    // ---------------------------------------------------------------- box over burned-in subtitles

    private fun readVideoSize() {
        val t = mp?.currentVideoTrack ?: return
        if (t.width <= 0 || t.height <= 0) return
        videoW = t.width; videoH = t.height
        videoSar = if (t.sarNum > 0 && t.sarDen > 0) t.sarNum.toFloat() / t.sarDen else 1f
        val fps = if (t.frameRateNum > 0 && t.frameRateDen > 0) t.frameRateNum.toFloat() / t.frameRateDen else 0f
        if (fps != videoFps || fps == 0f) { videoFps = fps; matchRefreshRate() }
    }

    private fun currentMode() = videoLayout.display?.mode

    private fun matchRefreshRate() {
        if (!app.settings.matchRate) return
        val d = videoLayout.display ?: return
        fun conv(m: Display.Mode) = FrameRate.Mode(m.modeId, m.physicalWidth, m.physicalHeight, m.refreshRate)
        val asked = window.attributes.preferredDisplayModeId
        val cur = conv(d.mode)
        val to = FrameRate.pick(videoFps, cur, d.supportedModes.map { conv(it) })?.id
            ?: if (asked != 0 && !FrameRate.fits(videoFps, cur.hz)) 0 else return   // the rate of the episode before does not suit this one
        if (asked == to) return   // asked for already; the system did not do it
        val wasSwitching = switchingRate
        switchingRate = true
        if (!wasSwitching) { displays.registerDisplayListener(displayListener, h); mp?.pause() }
        window.attributes = window.attributes.apply { preferredDisplayModeId = to }
        h.removeCallbacks(rateSwitched); h.postDelayed(rateSwitched, 4000)   // in case the TV never says it switched
    }

    private fun endRateSwitch(resume: Boolean = true) {
        if (!switchingRate) return
        switchingRate = false
        h.removeCallbacks(rateSwitched)
        displays.unregisterDisplayListener(displayListener)
        if (resume) mp?.play()
    }

    private fun toggleInfo() {
        info?.let { h.removeCallbacks(infoRunnable); (it.parent as ViewGroup).removeView(it); info = null; return }
        val v = TextView(this).apply {
            setTextColor(Color.WHITE); setBackgroundColor(0xB0000000.toInt()); textSize = 13f
            val p = dp(10f).toInt(); setPadding(p, p, p, p)
        }
        findViewById<FrameLayout>(R.id.root).addView(v, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.END).apply { topMargin = dp(70f).toInt(); marginEnd = dp(24f).toInt() })
        info = v
        infoRunnable.run()
    }

    /** What to read out when playback is not smooth: frames lost means this box was late, none lost points to the TV's rate. */
    private fun updateInfo() {
        val p = mp ?: return
        val m = p.media
        val st = m?.stats
        m?.release()
        val lines = arrayListOf(
            "影片　${videoW}×$videoH　" + (if (videoFps > 0) "%.3f 格／秒".format(videoFps) else "格數不明"),
            "電視　" + (currentMode()?.let { "${it.physicalWidth}×${it.physicalHeight}　%.2f Hz".format(it.refreshRate) } ?: "—"),
        )
        if (st != null) lines += listOf("已顯示　${st.displayedPictures} 格", "掉格　　${st.lostPictures} 格")
        lines += "字幕　　" + when { ownSpu != -1 -> "App 繪製"; p.spuTrack != -1 -> "VLC 繪製"; else -> "無" }
        lines += "硬體解碼　" + if (app.settings.hwDecode) "開" else "關"
        info?.text = lines.joinToString("\n")
    }

    /** Where the picture is, in the video layout: from its size and the chosen scaling. Null until it is known. */
    private fun videoRect(): RectF? {
        val lw = videoLayout.width.toFloat(); val lh = videoLayout.height.toFloat()
        if (lw <= 0 || lh <= 0 || videoW <= 0 || videoH <= 0) return null
        val pw = videoW * videoSar; val ph = videoH.toFloat()
        fun fit(ar: Float) = if (lw / lh > ar) lh * ar to lh else lw to lw / ar
        val (w, h) = when (scales[scaleIdx].first) {
            MediaPlayer.ScaleType.SURFACE_FILL -> lw to lh
            MediaPlayer.ScaleType.SURFACE_FIT_SCREEN -> maxOf(lw / pw, lh / ph).let { k -> pw * k to ph * k }
            MediaPlayer.ScaleType.SURFACE_16_9 -> fit(16f / 9f)
            MediaPlayer.ScaleType.SURFACE_4_3 -> fit(4f / 3f)
            MediaPlayer.ScaleType.SURFACE_ORIGINAL -> pw to ph
            else -> fit(pw / ph)
        }
        return RectF((lw - w) / 2, (lh - h) / 2, (lw + w) / 2, (lh + h) / 2)
    }

    private fun placeCover() {
        val c = cover
        val r = if (c != null && c.on) videoRect() else null
        if (c == null || r == null) { coverBox.visibility = View.GONE; placeSubtitles(); return }
        val w = r.width() * c.width / 1000f; val hgt = r.height() * c.height / 1000f
        val bottom = r.bottom - r.height() * c.bottom / 1000f
        val lp = coverBox.layoutParams as FrameLayout.LayoutParams
        lp.gravity = Gravity.TOP or Gravity.START
        lp.width = w.roundToInt(); lp.height = hgt.roundToInt()
        lp.leftMargin = (r.centerX() - w / 2).roundToInt(); lp.topMargin = (bottom - hgt).roundToInt()
        coverBox.layoutParams = lp
        coverBox.setBackgroundColor(if (c.color == CoverPref.WHITE) Color.WHITE else Color.BLACK)
        coverBox.visibility = View.VISIBLE
        placeSubtitles()
    }

    private fun coverName(c: CoverPref?) = when (c?.color) {
        CoverPref.BLACK -> "反黑（黑框白字）"; CoverPref.WHITE -> "反白（白框黑字）"; else -> "關"
    }

    private fun styleMenu() {
        val on = cover?.on == true
        val st = app.settings
        val labels = arrayListOf(
            "🎬 字幕字型：${SubFonts.face(st.subFont).label}",
            "✒️ 字幕粗細：${SubFonts.weights[st.subWeight.coerceIn(SubFonts.weights.indices)]}",
            "🔤 字幕大小：${arrayOf("小", "標準", "大", "特大")[st.subSize.coerceIn(0, 3)]}",
        )
        val actions = arrayListOf<() -> Unit>({ pickSubFont { restartPlayer() } }, { pickSubWeight { restartPlayer() } }, { subSizeMenu() })
        // with a box over burned-in subtitles, ours stand inside it
        if (!on) { labels += "📐 調整字幕位置：${if (st.subPos < 0) "預設" else "離螢幕底 " + pct(st.subPos)}…"; actions += { adjustSubPos() } }
        labels += "⬛ 遮蓋影片內建的字幕：${coverName(cover)}"; actions += { coverMenu() }
        if (on) { labels += "📐 調整遮蓋框的位置與大小…"; actions += { adjustCover() } }
        pickList("字幕樣式", labels) { actions[it]() }.setOnDismissListener { scheduleHide() }
    }

    private fun coverMenu() {
        val cur = cover?.takeIf { it.on }?.color ?: CoverPref.OFF
        pickList("遮蓋影片內建的字幕", listOf("關閉", "反黑：黑框蓋住，字幕用白字", "反白：白框蓋住，字幕用黑字"), cur) { i ->
            if (i == cur) return@pickList
            setCover((cover ?: app.settings.coverGeom).copy(color = i))
            when {
                i == CoverPref.OFF -> flashOsd("✔ 已關閉遮蓋框（這個資料夾）", 2500)
                cur == CoverPref.OFF -> adjustCover()   // just switched on: place it over the burned-in subtitles now
                else -> flashOsd("✔ 已記住，這個資料夾都用${coverName(cover)}", 2500)
            }
        }.setOnDismissListener { scheduleHide() }
    }

    /** Remembers the box for this folder (and its place and size for the next folder); options may need a new player. */
    private fun setCover(c: CoverPref) {
        val before = vlcOptions()
        cover = c
        app.folderPrefs.setCover(server.id, folder, c)
        if (c.on) app.settings.coverGeom = c
        if (vlcOptions() != before) restartPlayer()
        placeCover()
    }

    /** The remote moves and sizes the box on the picture; BACK keeps it. */
    private fun adjustCover() {
        if (cover?.on != true) return
        adjusting = ADJ_HEIGHT
        hideControls()
        placeCover()
        showAdjustHint()
    }

    private fun pct(v: Int) = if (v % 10 == 0) "${v / 10}%" else "%.1f%%".format(v / 10f)

    private fun showAdjustHint() {
        placeSubLine()
        if (adjusting == ADJ_POS) {
            osd.text = "📐 調整字幕位置：離螢幕底 ${pct(subPosNow())}${if (app.settings.subPos < 0) "（預設）" else ""}\n↑↓ 移動　OK 回到預設　返回 完成"
            osd.visibility = View.VISIBLE; miniProgress.visibility = View.GONE; placeOsd()
            h.removeCallbacks(hideOsdRunnable)
            return
        }
        val c = cover ?: return
        val what = if (adjusting == ADJ_WIDTH) "寬度" else "高度"
        val other = if (adjusting == ADJ_WIDTH) "高度" else "寬度"
        osd.text = "📐 調整遮蓋框：高 ${pct(c.height)}　寬 ${pct(c.width)}　離底 ${pct(c.bottom)}\n↑↓ 移動　←→ $what　OK 改調$other　返回 完成"
        osd.visibility = View.VISIBLE; miniProgress.visibility = View.GONE; placeOsd()
        h.removeCallbacks(hideOsdRunnable)
    }

    private fun moveCover(dBottom: Int = 0, dHeight: Int = 0, dWidth: Int = 0) {
        val c = cover ?: return
        val height = (c.height + dHeight).coerceIn(40, 500)
        val bottom = (c.bottom + dBottom).coerceIn(0, 1000 - height)
        val width = (c.width + dWidth).coerceIn(300, 1000)
        cover = c.copy(bottom = bottom, height = height, width = width)
        placeCover(); showAdjustHint()
    }

    private fun finishAdjust(say: Boolean = true) {
        if (adjusting == ADJ_NONE) return
        val subs = adjusting == ADJ_POS
        adjusting = ADJ_NONE
        if (subs) {
            placeSubLine()
            if (say) flashOsd("✔ 已記住，所有影片的字幕都放這裡", 2500) else osd.visibility = View.GONE
            return
        }
        cover?.let { c -> app.folderPrefs.setCover(server.id, folder, c); if (c.on) app.settings.coverGeom = c }
        if (say) flashOsd("✔ 已記住，這個資料夾都用這個遮蓋框", 2500) else osd.visibility = View.GONE
    }

    /** Keys while the box is being adjusted; false: not one of ours. */
    private fun adjustKey(event: KeyEvent): Boolean {
        val down = event.action == KeyEvent.ACTION_DOWN
        val step = if (event.repeatCount > 4) 20 else 10   // 1% of the picture a press, faster when held
        if (adjusting == ADJ_POS) when (event.keyCode) {
            KeyEvent.KEYCODE_DPAD_UP -> { if (down) moveSubs((subPosNow() / 10 * 10) + step); return true }
            KeyEvent.KEYCODE_DPAD_DOWN -> { if (down) moveSubs(((subPosNow() + 9) / 10 * 10 - step).coerceAtLeast(0)); return true }
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> return true
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                if (down && event.repeatCount == 0) moveSubs(-1)
                return true
            }
        }
        when (event.keyCode) {
            KeyEvent.KEYCODE_DPAD_UP -> if (down) moveCover(dBottom = step)
            KeyEvent.KEYCODE_DPAD_DOWN -> if (down) moveCover(dBottom = -step)
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> if (down) {
                val d = if (event.keyCode == KeyEvent.KEYCODE_DPAD_LEFT) -step else step
                if (adjusting == ADJ_WIDTH) moveCover(dWidth = d * 5) else moveCover(dHeight = d)
            }
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> if (down && event.repeatCount == 0) {
                adjusting = if (adjusting == ADJ_WIDTH) ADJ_HEIGHT else ADJ_WIDTH
                showAdjustHint()
            }
            KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE, KeyEvent.KEYCODE_MENU, KeyEvent.KEYCODE_INFO ->
                if (down && event.repeatCount == 0) { swallowBackUp = event.keyCode == KeyEvent.KEYCODE_BACK; finishAdjust() }
            else -> return false
        }
        return true
    }

    private fun scheduleHide() {
        h.removeCallbacks(hideRunnable)
        if (controlsVisible && mp?.isPlaying == true) h.postDelayed(hideRunnable, 5000)
    }

    private fun togglePlay() {
        val p = mp ?: return
        if (gaveUp) {   // it failed twice: play means "try again now" (e.g. the NAS is awake by now)
            currentUrl?.let { u -> retriedAfterError = false; flashOsd("🔄 再試一次…"); playUrl(u, if (lastTimeSeen > 0) lastTimeSeen else currentStart, sameFile = true) }
            return
        }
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
        osd.visibility = View.VISIBLE; placeOsd()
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

    /** Messages sit at the top of the picture; with the control bar shown, just below its title row. */
    private fun placeOsd() {
        // the bar has no size until it has been laid out once
        if (controlsVisible && topBar.height == 0) { topBar.post { placeOsd() }; return }
        val y = if (controlsVisible) (topBar.height - topBar.paddingBottom).toFloat() else 0f
        if (osd.translationY != y) osd.animate().translationY(y).setDuration(150).start()
    }

    private fun flashOsd(msg: String, ms: Long = 1800) {
        osd.text = msg; osd.visibility = View.VISIBLE; placeOsd()
        miniProgress.visibility = View.GONE
        h.removeCallbacks(hideOsdRunnable); h.postDelayed(hideOsdRunnable, ms)
    }

    private fun stepFor(repeat: Int): Long {
        val base = app.settings.seekStep * 1000L
        return when { repeat > 30 -> base * 12; repeat > 15 -> base * 6; repeat > 5 -> base * 3; else -> base }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val code = event.keyCode
        if (adjusting != ADJ_NONE && adjustKey(event)) return true
        if (code == KeyEvent.KEYCODE_BACK && event.action == KeyEvent.ACTION_UP && swallowBackUp) { swallowBackUp = false; return true }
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
        val cur = spu()
        val labels = ArrayList<String>()
        val actions = ArrayList<() -> Unit>()
        labels += "🚫 關閉字幕"; actions += { selectSpu(-1); rememberSub(SubPref(SubPref.OFF), "✔ 已記住，這個資料夾都不顯示字幕") }
        var checked = if (cur == -1) 0 else -1
        val embedded = tracks.filter { it.id !in extSubs }
        tracks.forEach { t ->
            if (t.id == cur) checked = labels.size
            val vlcName: String? = t.name
            val url = extSubs[t.id]
            val file = url?.let { subFileName(it) }?.takeIf { vlcName == null || Regex("^Track \\d+$").matches(vlcName) }
            val label = trackLabel(t.name, t.id, "字幕")
            labels += if (file != null) "📄 外掛字幕：$file" else "💬 $label"
            actions += {
                selectSpu(t.id)
                if (url != null) rememberSubFile(url)
                else rememberSub(SubPref(SubPref.EMBEDDED, TrackPref(t.name, langOf(t.name), embedded.indexOf(t))), "✔ 已記住，這個資料夾都用 💬 $label")
            }
        }
        labels += "📂 載入資料夾中的字幕檔…"; actions += { folderSubMenu() }
        labels += "🔍 線上搜尋字幕…"; actions += { onlineSubSearch() }
        labels += "⏱ 字幕時間調整（目前 ${"%+.1f".format(subDelayMs / 1000.0)} 秒）"; actions += { subDelayMenu() }
        labels += "🎨 字幕樣式：字型、粗細、大小、位置、遮蓋內建字幕…"; actions += { styleMenu() }
        labels += "🈶 字幕編碼（${encLabel(app.settings.subEncoding)}）"; actions += { subEncMenu() }
        pickList("字幕", labels, checked) { actions[it]() }.setOnDismissListener { scheduleHide() }
    }

    private fun folderSubMenu() {
        if (folderSubs.isEmpty()) { flashOsd("這個資料夾裡沒有字幕檔"); return }
        val base = Media.baseName(current?.name ?: "").lowercase()
        val sorted = folderSubs.sortedByDescending { if (it.name.lowercase().startsWith(base)) 1 else 0 }
        pickList("選擇字幕檔", sorted.map { it.name }) { i ->
            val url = app.stream.url(server.id, sorted[i].path)
            val loaded = subTrackOf(url)
            if (loaded != null) selectSpu(loaded) else addSub(url, true)
            rememberSubFile(url)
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
                        dl.onSuccess { f -> addSub(Uri.fromFile(f).toString(), true); pickedSub = true; flashOsd("✔ 已載入線上字幕") }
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
        tracks.forEachIndexed { i, t ->
            if (t.id == p.audioTrack) checked = labels.size
            labels += "🎵 " + trackLabel(t.name, t.id, "音軌"); actions += { p.setAudioTrack(t.id); rememberAudio(t, i) }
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
            "🎞 電視更新率跟隨影片：${if (app.settings.matchRate) "開" else "關"}",
            "📊 播放資訊：${if (info != null) "開" else "關"}",
        )
        pickList("更多", labels) { i ->
            when (i) {
                0 -> pickList("選集", playlist.map { e ->
                    val hst = app.history.get(server.id, e.path)
                    e.name + when { hst == null -> ""; hst.finished -> "  ✔"; else -> "  （看到 ${fmtTime(hst.position)}）" }
                }, index) { j -> if (j != index) startItem(j, RESUME_ASK) }
                1 -> pickList("畫面比例", scales.map { it.second }, scaleIdx) { j -> scaleIdx = j; applyScale(); placeCover(); flashOsd(scales[j].second) }
                2 -> {
                    val rates = listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f)
                    pickList("播放速度", rates.map { "${it}x" }, rates.indexOf(rate)) { j -> rate = rates[j]; mp?.rate = rate; flashOsd("速度 ${rate}x") }
                }
                3 -> { app.settings.autoNext = !app.settings.autoNext; flashOsd("自動下一集：${if (app.settings.autoNext) "開" else "關"}") }
                4 -> { app.settings.hwDecode = !app.settings.hwDecode; flashOsd("硬體解碼：${if (app.settings.hwDecode) "開" else "關"}"); restartPlayer() }
                5 -> {
                    app.settings.matchRate = !app.settings.matchRate
                    flashOsd("電視更新率跟隨影片：${if (app.settings.matchRate) "開" else "關"}")
                    if (app.settings.matchRate) matchRefreshRate()
                    else { endRateSwitch(); window.attributes = window.attributes.apply { preferredDisplayModeId = 0 } }
                }
                6 -> toggleInfo()
            }
        }.setOnDismissListener { scheduleHide() }
    }

    // ---------------------------------------------------------------- lifecycle

    override fun onStart() {
        super.onStart()
        h.removeCallbacks(nasWatch); h.post(nasWatch)
        h.removeCallbacks(subTick); h.post(subTick)
    }

    override fun onPause() {
        super.onPause()
        saveProgress()
        finishAdjust(say = false)
    }

    override fun onStop() {
        super.onStop()
        h.removeCallbacks(nasWatch); h.removeCallbacks(subTick)
        endRateSwitch(resume = false)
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

        private const val SUB_NONE = 0; private const val SUB_OWN = 1; private const val SUB_NAMED = 2; private const val SUB_FOLDER = 3
        private const val ADJ_NONE = 0; private const val ADJ_HEIGHT = 1; private const val ADJ_WIDTH = 2; private const val ADJ_POS = 3
        private const val SUB_POS_MAX = 900
        /** VLC's gap under a subtitle, and ours inside the box, in thousandths of the picture's height. */
        private const val SUB_MARGIN = 40
        private const val SUB_GAP = 15

        /** VLC writes track languages in English. */
        private val LANG_ZH = mapOf(
            "Chinese" to "中文", "Cantonese" to "粵語", "Japanese" to "日文", "English" to "英文", "Korean" to "韓文",
            "Thai" to "泰文", "Vietnamese" to "越南文", "Indonesian" to "印尼文", "Malay" to "馬來文",
            "French" to "法文", "German" to "德文", "Spanish" to "西班牙文", "Italian" to "義大利文",
            "Portuguese" to "葡萄牙文", "Russian" to "俄文", "Arabic" to "阿拉伯文", "Hindi" to "印地文",
        )
    }
}
