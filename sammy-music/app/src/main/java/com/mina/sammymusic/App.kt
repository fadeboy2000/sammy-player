package com.mina.sammymusic

import android.app.Application
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import com.mina.sammymusic.data.Han
import com.mina.sammymusic.data.Library
import com.mina.sammymusic.data.ServerStore
import com.mina.sammymusic.data.SettingsStore
import com.mina.sammymusic.data.TrackStore
import com.mina.sammymusic.play.Playback
import com.mina.sammymusic.report.Reporter
import com.mina.sammymusic.smb.SmbManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

class App : Application() {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    lateinit var servers: ServerStore; private set
    lateinit var settings: SettingsStore; private set
    lateinit var history: TrackStore; private set
    lateinit var favorites: TrackStore; private set
    lateinit var queue: TrackStore; private set
    lateinit var smb: SmbManager; private set
    lateinit var library: Library; private set
    val playback by lazy { Playback(this) }
    val art by lazy { com.mina.sammymusic.ui.ArtLoader(this) }

    override fun onCreate() {
        super.onCreate()
        instance = this
        if (processName().endsWith(":trouble")) return   // that page needs nothing of the rest
        Reporter.install(this)
        Han.load(assets.open("han.txt").use { String(it.readBytes(), Charsets.UTF_8) })
        servers = ServerStore(this); settings = SettingsStore(this)
        history = TrackStore(this, "history", 60)
        favorites = TrackStore(this, "favorites", 500)
        queue = TrackStore(this, "queue", 500)
        smb = SmbManager { servers.get(it) }
        library = Library(this, smb, settings, scope)
        if (settings.roots.isNotEmpty()) library.scan()
        Reporter.start()
    }

    private fun processName(): String = if (android.os.Build.VERSION.SDK_INT >= 28) getProcessName() else runCatching { java.io.File("/proc/self/cmdline").readText().trim('\u0000') }.getOrDefault("")

    fun say(msg: String) = Handler(Looper.getMainLooper()).post { Toast.makeText(this, msg, Toast.LENGTH_LONG).show() }

    companion object { lateinit var instance: App; private set }
}
