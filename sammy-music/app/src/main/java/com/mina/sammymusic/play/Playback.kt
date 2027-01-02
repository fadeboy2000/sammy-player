package com.mina.sammymusic.play

import android.content.ComponentName
import android.content.Context
import android.net.Uri
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.audio.TeeAudioProcessor
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.MediaController
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import com.mina.sammymusic.App
import com.mina.sammymusic.data.FileKind
import com.mina.sammymusic.data.SmbBytes
import com.mina.sammymusic.data.Source
import com.mina.sammymusic.data.Track
import com.mina.sammymusic.net.Http
import com.mina.sammymusic.report.Code
import com.mina.sammymusic.report.Reporter
import com.mina.sammymusic.smb.Media
import com.mina.sammymusic.smb.RoutingFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The one player of the app, with its queue. Main thread only. */
@UnstableApi
class Playback(private val app: App) {
    val spectrum = Spectrum()

    /** NAS files whose sound begins later than the player looks for it, found out by [examine]. */
    private val starts = HashMap<String, Long>()

    val player: ExoPlayer = ExoPlayer.Builder(app, object : DefaultRenderersFactory(app) {
        override fun buildAudioSink(c: Context, float: Boolean, params: Boolean): AudioSink =
            DefaultAudioSink.Builder(c).setAudioProcessors(arrayOf<AudioProcessor>(TeeAudioProcessor(spectrum))).build()
    })
        .setMediaSourceFactory(DefaultMediaSourceFactory(RoutingFactory(app.smb,
            DefaultHttpDataSource.Factory().setUserAgent(Http.AGENT).setAllowCrossProtocolRedirects(true).setConnectTimeoutMs(10_000).setReadTimeoutMs(20_000))))
        .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(), true)
        .setHandleAudioBecomingNoisy(true)
        .setWakeMode(C.WAKE_MODE_NETWORK)
        .build()

    val current: Track? get() = player.currentMediaItem?.localConfiguration?.tag as? Track
    val queue: List<Track> get() = (0 until player.mediaItemCount).mapNotNull { player.getMediaItemAt(it).localConfiguration?.tag as? Track }

    /** What a radio station says it is playing. */
    val liveTitle: String get() = if (current?.live == true) player.mediaMetadata.title?.toString()?.takeIf { it != current?.title } ?: "" else ""

    var lastError: String? = null; private set
    private val watchers = LinkedHashSet<() -> Unit>()
    private var failures = 0
    private var link: ListenableFuture<MediaController>? = null

    /** The box can lose power at any time, so the position is written down while playing, too. */
    private val ticker = android.os.Handler(android.os.Looper.getMainLooper())
    private val tick = object : Runnable { override fun run() { if (player.isPlaying) { savePosition(); ticker.postDelayed(this, 10_000) } } }

    init {
        player.shuffleModeEnabled = app.settings.shuffle
        player.repeatMode = app.settings.repeat
        player.addListener(object : Player.Listener {
            override fun onEvents(p: Player, e: Player.Events) = watchers.toList().forEach { it() }
            override fun onIsPlayingChanged(playing: Boolean) {
                Reporter.step("playing $playing")
                if (playing) { failures = 0; lastError = null; current?.let(app.history::push) }
                savePosition(); ticker.removeCallbacks(tick); if (playing) ticker.postDelayed(tick, 10_000)
            }
            override fun onMediaItemTransition(item: MediaItem?, reason: Int) {
                if (player.isPlaying) current?.let(app.history::push)
                savePosition(); current?.let { Reporter.step("track ${it.source}") }
            }
            override fun onPlayerError(e: PlaybackException) {
                val t = current ?: return
                // 2000-2999: the network, the NAS or the station is not there; nothing is wrong with the file
                if (t.source == Source.NAS && e.errorCode !in 2000..2999) examine(t, e) else failed(t, explain(e), e, "")
            }
            /** A file without a decoder does not fail: the clock runs, but there is no sound. */
            override fun onTracksChanged(tracks: Tracks) {
                val t = current ?: return
                if (!tracks.containsType(C.TRACK_TYPE_AUDIO) || tracks.isTypeSupported(C.TRACK_TYPE_AUDIO)) return
                val f = tracks.groups.first { it.type == C.TRACK_TYPE_AUDIO }.getTrackFormat(0).sampleMimeType ?: ""
                player.stop()
                failed(t, "這台裝置沒有 ${f.substringAfter('/').uppercase()} 的解碼器", null, "no decoder for $f")
            }
        })
        val q = app.queue.all()
        if (q.isNotEmpty()) player.setMediaItems(q.map(::item), app.settings.queueIndex.coerceIn(q.indices), if (q[app.settings.queueIndex.coerceIn(q.indices)].live) 0 else app.settings.queuePos)
    }

    /** Looks into the file that could not be played: some can be played after all, and for the others the reason can be told. */
    private fun examine(t: Track, e: PlaybackException) { app.scope.launch {
        val (kind, start) = withContext(Dispatchers.IO) {
            try {
                val (sid, path) = Track.parseSmb(t.uri)!!
                app.smb.openFile(app.smb.server(sid), path).use { f ->
                    val src = SmbBytes(f, f.fileInformation.standardInformation.endOfFile)
                    val k = FileKind.of(src)
                    k to if (e.errorCode in 3000..3999 && t.uri !in starts && (k.code == "mpeg" || k.code == "wav" || k.code == "zeros" || k.code.startsWith("unknown"))) FileKind.mpegStart(src) else -1L
                }
            } catch (x: Exception) { null to -1L }
        }
        if (current?.uri != t.uri || player.playerError == null) return@launch   // the user has moved on
        if (start > 0) {
            Reporter.step("sound begins at $start")
            starts[t.uri] = start
            val i = player.currentMediaItemIndex
            player.replaceMediaItem(i, item(t)); player.seekTo(i, 0); player.prepare(); player.play()
        } else failed(t, kind?.label?.let { if (it.endsWith("格式")) "實際上是 $it，這個 App 不支援" else it } ?: explain(e), e, "file: ${kind?.code}")
    } }

    private fun failed(t: Track, why: String, e: PlaybackException?, facts: String) {
        val nas = t.source == Source.NAS
        lastError = "「${t.title}」${if (nas) "（${Media.ext(t.uri).uppercase()}）" else ""}無法播放：$why"
        app.say(lastError!!)
        if (e == null || e.errorCode !in 2000..2999) Reporter.note(Code.E301, "${e?.errorCode}|${facts.take(20)}",
            "${e?.errorCodeName ?: "NO_DECODER"} ${t.source} ${if (nas) Media.ext(t.uri) else t.uri}\n$facts\n${e?.stackTraceToString() ?: ""}", onScreen = false)
        // Move on past bad files, but do not run through a whole list when the NAS or the network is gone.
        val limit = if (e != null && e.errorCode in 2000..2999) 3 else 5
        if (++failures < limit && !t.live && player.hasNextMediaItem() && player.repeatMode != Player.REPEAT_MODE_ONE && player.mediaItemCount > failures) {
            player.seekToNextMediaItem(); player.prepare(); player.play()
        }
    }

    private fun explain(e: PlaybackException): String = when (e.errorCode) {
        PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED, PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT -> "連不上伺服器"
        PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS -> "來源已失效"
        in 3000..3999 -> "檔案格式不支援或已損壞"
        in 4000..4999 -> "這台裝置無法解碼"
        else -> e.cause?.message ?: "讀取失敗"
    }

    private fun item(t: Track): MediaItem {
        // '#' and '?' are legal in file names but would be cut off as parts of an address
        val uri = if (t.uri.startsWith("smb://")) Uri.parse("smb://" + Uri.encode(t.uri.substring(6), "/")).buildUpon().fragment(starts[t.uri]?.toString()).build() else Uri.parse(t.uri)
        return MediaItem.Builder().setMediaId(t.uri).setUri(uri).setTag(t)
            .setMediaMetadata(MediaMetadata.Builder().setTitle(t.title).setArtist(t.artist).setAlbumTitle(t.album).build()).build()
    }

    fun play(list: List<Track>, index: Int = 0) {
        if (list.isEmpty()) return
        // Very long lists (the whole library) are cut around the chosen song.
        val from = if (list.size > MAX) (index - MAX / 2).coerceIn(0, list.size - MAX) else 0
        val part = list.subList(from, minOf(list.size, from + MAX)).toList()
        failures = 0
        player.setMediaItems(part.map(::item), index - from, 0)
        go()
        app.queue.set(part); savePosition()
    }

    fun playShuffled(list: List<Track>) { setShuffle(true); play(list, list.indices.randomOrNull() ?: 0) }

    fun playNext(t: Track) {
        if (player.mediaItemCount == 0) return play(listOf(t))
        player.addMediaItem(player.currentMediaItemIndex + 1, item(t)); app.queue.set(queue); savePosition()
    }

    fun jump(i: Int) { player.seekTo(i, 0); go() }
    fun next() { if (player.hasNextMediaItem()) { player.seekToNextMediaItem(); go() } }
    fun previous() { player.seekToPrevious(); go() }
    fun toggle() { if (player.playWhenReady && player.playbackState != Player.STATE_IDLE && player.playbackState != Player.STATE_ENDED) player.pause() else go() }

    fun go() {
        Reporter.step("go, state ${player.playbackState}")
        if (player.currentMediaItem == null) return
        connect()
        if (player.playbackState == Player.STATE_ENDED) player.seekToDefaultPosition()
        if (player.playbackState == Player.STATE_IDLE) player.prepare()
        player.play()
    }

    fun setShuffle(on: Boolean) { player.shuffleModeEnabled = on; app.settings.shuffle = on }
    fun cycleRepeat() {
        player.repeatMode = when (player.repeatMode) { Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE; Player.REPEAT_MODE_ONE -> Player.REPEAT_MODE_OFF; else -> Player.REPEAT_MODE_ALL }
        app.settings.repeat = player.repeatMode
    }

    fun savePosition() { app.settings.queueIndex = player.currentMediaItemIndex; app.settings.queuePos = player.currentPosition }

    fun watch(f: () -> Unit) { watchers += f }
    fun unwatch(f: () -> Unit) { watchers -= f }

    /** A connected controller is what makes Android start [PlayerService], which keeps the music going in the background. */
    private fun connect() {
        if (link == null) link = MediaController.Builder(app, SessionToken(app, ComponentName(app, PlayerService::class.java))).buildAsync()
    }

    fun disconnect() { link?.let(MediaController::releaseFuture); link = null }

    private companion object { const val MAX = 500 }
}

@UnstableApi
class PlayerService : MediaSessionService() {
    private var session: MediaSession? = null

    override fun onCreate() {
        super.onCreate()
        session = MediaSession.Builder(this, App.instance.playback.player).build()
    }

    override fun onGetSession(c: MediaSession.ControllerInfo) = session

    /** Swiped away from the recent apps: stop. */
    override fun onTaskRemoved(i: android.content.Intent?) {
        App.instance.playback.run { savePosition(); player.pause(); disconnect() }
        stopSelf()
    }

    override fun onDestroy() { session?.release(); session = null; super.onDestroy() }
}
