package com.iniquity.leantorrent.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.iniquity.leantorrent.MainActivity
import com.iniquity.leantorrent.R
import com.iniquity.leantorrent.engine.TorrentEngine
import com.iniquity.leantorrent.engine.TorrentStatusItem
import com.iniquity.leantorrent.util.formatSpeed
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

class TorrentForegroundService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private var observerJob: Job? = null
    private var stopJob: Job? = null
    private var idleStopJob: Job? = null
    private var isStopping = false
    private var lastNotificationKey: Pair<String, Boolean>? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private var lastWakeLockRenewElapsedMs: Long = 0L

    override fun onCreate() {
        super.onCreate()
        TorrentEngine.initialize(applicationContext)
        createNotificationChannel()
        val foregroundStarted = promoteToForeground(buildNotification(emptyList(), false, null))
        if (!foregroundStarted) {
            stopSelf()
            return
        }
        observeEngineState()
    }

    private fun promoteToForeground(notification: Notification): Boolean {
        return runCatching {
            val fgsType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            } else {
                0
            }
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, fgsType)
        }.isSuccess
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> {
                if (isStopping) {
                    stopJob?.cancel()
                    stopJob = null
                    isStopping = false
                    val promoted = promoteToForeground(
                        buildNotification(
                            TorrentEngine.torrents.value,
                            TorrentEngine.isAllPaused.value,
                            TorrentEngine.guardPauseReason.value
                        )
                    )
                    if (!promoted) {
                        stopSelf()
                        return START_NOT_STICKY
                    }
                    lastNotificationKey = null
                    observeEngineState()
                }
            }
            ACTION_PAUSE_ALL -> TorrentEngine.pauseAll()
            ACTION_RESUME_ALL -> TorrentEngine.resumeAll()
            ACTION_STOP -> {
                stopGracefully(startId = null)
                return START_NOT_STICKY
            }
        }
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onTimeout(startId: Int, fgsType: Int) {
        isStopping = true
        idleStopJob?.cancel()
        idleStopJob = null
        observerJob?.cancel()
        observerJob = null
        stopJob?.cancel()
        stopJob = null
        TorrentEngine.pauseAllAndSaveResumeAsync(timeoutMs = 1500L)
        releaseLocks()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf(startId)
    }

    private fun stopGracefully(startId: Int?) {
        if (isStopping) return
        isStopping = true
        idleStopJob?.cancel()
        idleStopJob = null
        observerJob?.cancel()
        observerJob = null
        stopJob?.cancel()
        stopJob = serviceScope.launch {
            TorrentEngine.pauseAllAndSaveResume(timeoutMs = 1500L)
            if (!isStopping) return@launch
            releaseLocks()
            stopForeground(STOP_FOREGROUND_REMOVE)
            if (startId != null) {
                stopSelf(startId)
            } else {
                stopSelf()
            }
        }
    }

    override fun onDestroy() {
        releaseLocks()
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun observeEngineState() {
        observerJob?.cancel()
        observerJob = serviceScope.launch {
            combine(
                TorrentEngine.torrents,
                TorrentEngine.isAllPaused,
                TorrentEngine.guardPauseReason,
                TorrentEngine.isReady
            ) { torrents, allPaused, guardReason, isReady ->
                ServiceStateSnapshot(torrents, allPaused, guardReason, isReady)
            }.collect { (torrents, allPaused, guardReason, isReady) ->
                if (isStopping) return@collect
                val hasActiveTransfer = torrents.any { !it.isPaused } && !allPaused && guardReason == null
                val totalTransferRate = torrents.sumOf {
                    it.downloadRateBytes.toLong() + it.uploadRateBytes.toLong()
                }
                if (hasActiveTransfer) {
                    idleStopJob?.cancel()
                    idleStopJob = null
                    acquireWifiLock()
                    if (totalTransferRate > 0L) {
                        acquireOrRenewWakeLock()
                    } else {
                        releaseWakeLock()
                    }
                } else {
                    releaseLocks()
                    val shouldStopWhenIdle = isReady && (
                        torrents.isEmpty() ||
                            (guardReason == null && (allPaused || torrents.all { it.isPaused }))
                        )
                    if (shouldStopWhenIdle && idleStopJob?.isActive != true) {
                        idleStopJob = serviceScope.launch {
                            delay(IDLE_STOP_DELAY_MS)
                            if (!isStopping) {
                                stopGracefully(startId = null)
                            }
                        }
                    } else if (!shouldStopWhenIdle) {
                        idleStopJob?.cancel()
                        idleStopJob = null
                    }
                }

                val contentText = buildContentText(torrents, allPaused, guardReason)
                val effectivelyPaused = allPaused || (torrents.isNotEmpty() && torrents.all { it.isPaused })
                val notificationKey = contentText to effectivelyPaused
                if (notificationKey != lastNotificationKey) {
                    lastNotificationKey = notificationKey
                    val notificationManager =
                        getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                    notificationManager.notify(
                        NOTIFICATION_ID,
                        buildNotification(torrents, allPaused, guardReason)
                    )
                }
            }
        }
    }

    private fun acquireOrRenewWakeLock() {
        if (wakeLock == null) {
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, WAKE_LOCK_TAG).apply {
                setReferenceCounted(false)
            }
        }
        val now = SystemClock.elapsedRealtime()
        if (wakeLock?.isHeld != true || (now - lastWakeLockRenewElapsedMs) >= WAKE_LOCK_RENEW_INTERVAL_MS) {
            wakeLock?.acquire(WAKE_LOCK_TIMEOUT_MS)
            lastWakeLockRenewElapsedMs = now
        }
    }

    private fun releaseWakeLock() {
        if (wakeLock?.isHeld == true) {
            wakeLock?.release()
        }
        lastWakeLockRenewElapsedMs = 0L
    }

    private fun acquireWifiLock() {
        if (wifiLock == null) {
            val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
            @Suppress("DEPRECATION")
            val lockMode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                WifiManager.WIFI_MODE_FULL_LOW_LATENCY
            } else {
                WifiManager.WIFI_MODE_FULL_HIGH_PERF
            }
            wifiLock = wm.createWifiLock(lockMode, WIFI_LOCK_TAG).apply {
                setReferenceCounted(false)
                acquire()
            }
        } else if (wifiLock?.isHeld == false) {
            wifiLock?.acquire()
        }
    }

    private fun releaseLocks() {
        releaseWakeLock()
        if (wifiLock?.isHeld == true) {
            wifiLock?.release()
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.notification_channel_transfers_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = getString(R.string.notification_channel_transfers_desc)
                setShowBadge(false)
            }
            val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            manager.createNotificationChannel(channel)
        }
    }

    private data class ServiceStateSnapshot(
        val torrents: List<TorrentStatusItem>,
        val allPaused: Boolean,
        val guardReason: String?,
        val isReady: Boolean
    )

    private fun buildContentText(
        torrents: List<TorrentStatusItem>,
        allPaused: Boolean,
        guardPauseReason: String?
    ): String {
        val totalDown = torrents.sumOf { it.downloadRateBytes.toLong() }
        val totalUp = torrents.sumOf { it.uploadRateBytes.toLong() }
        val activeCount = torrents.count { !it.isPaused }

        return when {
            guardPauseReason != null && torrents.isNotEmpty() -> guardPauseReason
            torrents.isEmpty() -> getString(R.string.notification_status_idle)
            allPaused || activeCount == 0 -> resources.getQuantityString(
                R.plurals.notification_status_paused_queued,
                torrents.size,
                torrents.size
            )
            else -> getString(
                R.string.notification_status_active,
                activeCount,
                formatSpeed(totalDown),
                formatSpeed(totalUp)
            )
        }
    }

    private fun buildNotification(
        torrents: List<TorrentStatusItem>,
        allPaused: Boolean,
        guardPauseReason: String?
    ): Notification {
        val contentText = buildContentText(torrents, allPaused, guardPauseReason)

        val openAppIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val effectivelyPaused = allPaused || (torrents.isNotEmpty() && torrents.all { it.isPaused })
        val toggleAction = if (effectivelyPaused) ACTION_RESUME_ALL else ACTION_PAUSE_ALL
        val toggleLabel = if (effectivelyPaused) {
            getString(R.string.action_resume)
        } else {
            getString(R.string.action_pause)
        }
        val toggleIntent = Intent(this, TorrentForegroundService::class.java).setAction(toggleAction)
        val togglePendingIntent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            PendingIntent.getForegroundService(
                this,
                1,
                toggleIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        } else {
            PendingIntent.getService(
                this,
                1,
                toggleIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }

        val stopIntent = Intent(this, TorrentForegroundService::class.java).setAction(ACTION_STOP)
        val stopPendingIntent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            PendingIntent.getForegroundService(
                this,
                2,
                stopIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        } else {
            PendingIntent.getService(
                this,
                2,
                stopIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(contentText)
            .setContentIntent(openAppIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .addAction(0, toggleLabel, togglePendingIntent)
            .addAction(0, getString(R.string.action_stop), stopPendingIntent)
            .build()
    }

    companion object {
        const val CHANNEL_ID = "leantorrent_transfers"
        const val NOTIFICATION_ID = 1001
        const val ACTION_START = "com.iniquity.leantorrent.action.START"
        const val ACTION_PAUSE_ALL = "com.iniquity.leantorrent.action.PAUSE_ALL"
        const val ACTION_RESUME_ALL = "com.iniquity.leantorrent.action.RESUME_ALL"
        const val ACTION_STOP = "com.iniquity.leantorrent.action.STOP"

        private const val WAKE_LOCK_TAG = "LeanTorrent:TransferWakeLock"
        private const val WIFI_LOCK_TAG = "LeanTorrent:TransferWifiLock"
        private const val WAKE_LOCK_TIMEOUT_MS = 20L * 60L * 1000L
        private const val WAKE_LOCK_RENEW_INTERVAL_MS = 10L * 60L * 1000L
        private const val IDLE_STOP_DELAY_MS = 3000L

        fun start(context: Context) {
            val intent = Intent(context, TorrentForegroundService::class.java).setAction(ACTION_START)
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            }
        }
    }
}
