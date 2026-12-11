package com.iniquity.leantorrent

import android.app.Application
import com.iniquity.leantorrent.engine.TorrentEngine

class LeanTorrentApp : Application() {
    override fun onCreate() {
        super.onCreate()
        TorrentEngine.initialize(this)
    }
}
