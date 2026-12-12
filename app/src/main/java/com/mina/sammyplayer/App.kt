package com.mina.sammyplayer

import android.app.Application
import com.mina.sammyplayer.data.FavoriteStore
import com.mina.sammyplayer.data.FilePrefStore
import com.mina.sammyplayer.data.FolderPrefStore
import com.mina.sammyplayer.data.HistoryStore
import com.mina.sammyplayer.data.ServerStore
import com.mina.sammyplayer.data.SettingsStore
import com.mina.sammyplayer.data.TvRepo
import com.mina.sammyplayer.data.TvStore
import com.mina.sammyplayer.smb.SmbManager
import com.mina.sammyplayer.smb.StreamServer
import com.mina.sammyplayer.subs.OpenSubtitles

class App : Application() {
    lateinit var servers: ServerStore; private set
    lateinit var history: HistoryStore; private set
    lateinit var favorites: FavoriteStore; private set
    lateinit var settings: SettingsStore; private set
    lateinit var folderPrefs: FolderPrefStore; private set
    lateinit var filePrefs: FilePrefStore; private set
    lateinit var tv: TvStore; private set
    lateinit var smb: SmbManager; private set
    lateinit var stream: StreamServer; private set

    override fun onCreate() {
        super.onCreate()
        instance = this
        servers = ServerStore(this)
        history = HistoryStore(this)
        favorites = FavoriteStore(this)
        settings = SettingsStore(this)
        folderPrefs = FolderPrefStore(this)
        filePrefs = FilePrefStore(this)
        settings.seedOpenSubtitles(unobf(BuildConfig.OS_KEY_SEED), unobf(BuildConfig.OS_USER_SEED), unobf(BuildConfig.OS_PASS_SEED))
        OpenSubtitles.VERSION = BuildConfig.VERSION_NAME
        smb = SmbManager { servers.get(it) }
        stream = StreamServer(smb)
        stream.start()
        tv = TvStore(this)
        TvRepo.nasToHttp = { id, path -> stream.url(id, path) }
    }

    private fun unobf(s: String): String {
        if (s.isEmpty()) return ""
        val k = "SammyPlayer-wa".toByteArray()
        val b = android.util.Base64.decode(s, android.util.Base64.NO_WRAP)
        return String(ByteArray(b.size) { (b[it].toInt() xor k[it % k.size].toInt()).toByte() }, Charsets.UTF_8)
    }

    companion object {
        lateinit var instance: App; private set
    }
}
