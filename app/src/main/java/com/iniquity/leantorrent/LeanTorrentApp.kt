package com.iniquity.leantorrent

import android.app.Application
import com.iniquity.leantorrent.billing.BillingManager
import com.iniquity.leantorrent.engine.TorrentEngine

class LeanTorrentApp : Application() {
    override fun onCreate() {
        super.onCreate()
        BillingManager.initialize(this)
        TorrentEngine.initialize(this)
    }
}
