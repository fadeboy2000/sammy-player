package com.mina.sammyplayer

import android.app.Application
import com.mina.sammyplayer.data.HistoryStore
import com.mina.sammyplayer.data.ServerStore
import com.mina.sammyplayer.data.SettingsStore
import com.mina.sammyplayer.smb.SmbManager
import com.mina.sammyplayer.smb.StreamServer

class App : Application() {
    lateinit var servers: ServerStore; private set
    lateinit var history: HistoryStore; private set
    lateinit var settings: SettingsStore; private set
    lateinit var smb: SmbManager; private set
    lateinit var stream: StreamServer; private set

    override fun onCreate() {
        super.onCreate()
        instance = this
        servers = ServerStore(this)
        history = HistoryStore(this)
        settings = SettingsStore(this)
        smb = SmbManager { servers.get(it) }
        stream = StreamServer(smb)
        stream.start()
    }

    companion object {
        lateinit var instance: App; private set
    }
}
