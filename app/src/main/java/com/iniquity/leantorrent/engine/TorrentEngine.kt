package com.iniquity.leantorrent.engine

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.BatteryManager
import android.os.Environment
import androidx.documentfile.provider.DocumentFile
import com.iniquity.leantorrent.billing.BillingManager
import com.iniquity.leantorrent.util.computeShareRatio
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.libtorrent4j.AddTorrentParams
import org.libtorrent4j.AlertListener
import org.libtorrent4j.Priority
import org.libtorrent4j.SessionHandle
import org.libtorrent4j.SessionManager
import org.libtorrent4j.SessionParams
import org.libtorrent4j.SettingsPack
import org.libtorrent4j.Sha1Hash
import org.libtorrent4j.TorrentFlags
import org.libtorrent4j.TorrentHandle
import org.libtorrent4j.TorrentInfo
import org.libtorrent4j.TorrentStatus
import org.libtorrent4j.Vectors
import org.libtorrent4j.alerts.AddTorrentAlert
import org.libtorrent4j.alerts.Alert
import org.libtorrent4j.alerts.AlertType
import org.libtorrent4j.alerts.BlockFinishedAlert
import org.libtorrent4j.alerts.MetadataReceivedAlert
import org.libtorrent4j.alerts.SaveResumeDataAlert
import org.libtorrent4j.alerts.SaveResumeDataFailedAlert
import org.libtorrent4j.alerts.StateChangedAlert
import org.libtorrent4j.alerts.TorrentErrorAlert
import org.libtorrent4j.alerts.TorrentFinishedAlert
import org.libtorrent4j.alerts.TorrentRemovedAlert
import org.libtorrent4j.swig.error_code
import org.libtorrent4j.swig.libtorrent
import org.libtorrent4j.swig.settings_pack
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

enum class TorrentTransferState {
    METADATA,
    CHECKING,
    DOWNLOADING,
    SEEDING,
    PAUSED,
    ERROR,
    QUEUED
}

data class TorrentStatusItem(
    val infoHash: String,
    val name: String,
    val progress: Float,
    val downloadRateBytes: Int,
    val uploadRateBytes: Int,
    val numPeers: Int,
    val numSeeds: Int,
    val totalWantedBytes: Long,
    val totalDoneBytes: Long,
    val state: TorrentTransferState,
    val isPaused: Boolean,
    val isSequential: Boolean = false,
    val playableVideoPath: String? = null,
    val savePath: String,
    val errorMessage: String? = null
)

data class TorrentFileItem(
    val index: Int,
    val path: String,
    val sizeBytes: Long,
    val downloadedBytes: Long,
    val priority: Priority
) {
    val isEnabled: Boolean get() = priority != Priority.IGNORE
    val progress: Float
        get() = if (sizeBytes <= 0L) 1f else (downloadedBytes.toFloat() / sizeBytes.toFloat()).coerceIn(0f, 1f)
}

data class TorrentTrackerItem(
    val url: String,
    val tier: Int,
    val status: String,
    val isWorking: Boolean
)

data class TorrentDetails(
    val infoHash: String,
    val name: String,
    val state: TorrentTransferState,
    val isPaused: Boolean,
    val isSequential: Boolean,
    val progress: Float,
    val downloadRateBytes: Int,
    val uploadRateBytes: Int,
    val connectedSeeds: Int,
    val swarmSeeds: Int,
    val connectedPeers: Int,
    val swarmPeers: Int,
    val totalDownloadedBytes: Long,
    val totalUploadedBytes: Long,
    val shareRatio: Float,
    val savePath: String,
    val magnetUri: String?,
    val downloadLimitKBps: Int = 0,
    val uploadLimitKBps: Int = 0,
    val files: List<TorrentFileItem>,
    val trackers: List<TorrentTrackerItem>
)

data class EngineSettings(
    val outgoingInterfaces: String = "",
    val safTreeUri: String? = null,
    val defaultSavePath: String = "",
    val wifiOnly: Boolean = false,
    val pauseBelowBatteryPercent: Int = 20,
    val amoledTheme: Boolean = false,
    val autoFilterJunkFiles: Boolean = true,
    val accentThemeId: String = "emerald_cyan",
    val launcherIconId: String = "default",
    val dhtEnabled: Boolean = true,
    val lsdEnabled: Boolean = true,
    val pexEnabled: Boolean = true
)

object TorrentEngine {

    private const val RESUME_SAVE_INTERVAL_TICKS = 15
    private val VIDEO_EXTENSIONS = setOf("mp4", "mkv", "webm", "avi", "mov", "m4v", "ts")

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val sessionManager = SessionManager()
    private val trackedHashes = ConcurrentHashMap.newKeySet<String>()
    private val guardPausedHashes = ConcurrentHashMap.newKeySet<String>()
    private val manuallyPausedHashes = ConcurrentHashMap.newKeySet<String>()
    private val fallbackNames = ConcurrentHashMap<String, String>()

    private val initialized = AtomicBoolean(false)

    @Volatile
    private var isUnmeteredWifi = true

    @Volatile
    private var batteryPercent = 100

    @Volatile
    private var isCharging = true

    private lateinit var appContext: Context
    private lateinit var connectivityManager: ConnectivityManager
    private lateinit var defaultSaveDir: File
    private lateinit var resumeDir: File
    private var tickerJob: Job? = null
    private var guardsRegistered = false

    private val _torrents = MutableStateFlow<List<TorrentStatusItem>>(emptyList())
    val torrents: StateFlow<List<TorrentStatusItem>> = _torrents.asStateFlow()

    private val _isAllPaused = MutableStateFlow(false)
    val isAllPaused: StateFlow<Boolean> = _isAllPaused.asStateFlow()

    private val _settings = MutableStateFlow(EngineSettings())
    val settings: StateFlow<EngineSettings> = _settings.asStateFlow()

    private val _guardPauseReason = MutableStateFlow<String?>(null)
    val guardPauseReason: StateFlow<String?> = _guardPauseReason.asStateFlow()

    private val _lastError = MutableStateFlow<String?>(null)
    val lastError: StateFlow<String?> = _lastError.asStateFlow()

    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
            isUnmeteredWifi =
                capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) &&
                capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
            evaluateGuardsAsync()
        }

        override fun onLost(network: Network) {
            isUnmeteredWifi = checkIsUnmeteredWifi()
            evaluateGuardsAsync()
        }
    }

    private val batteryReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action != Intent.ACTION_BATTERY_CHANGED) return
            updateBatteryFromIntent(intent)
            evaluateGuardsAsync()
        }
    }

    private val alertListener = object : AlertListener {
        override fun types(): IntArray = intArrayOf(
            AlertType.ADD_TORRENT.swig(),
            AlertType.METADATA_RECEIVED.swig(),
            AlertType.BLOCK_FINISHED.swig(),
            AlertType.SAVE_RESUME_DATA.swig(),
            AlertType.SAVE_RESUME_DATA_FAILED.swig(),
            AlertType.TORRENT_FINISHED.swig(),
            AlertType.STATE_CHANGED.swig(),
            AlertType.TORRENT_REMOVED.swig(),
            AlertType.TORRENT_ERROR.swig()
        )

        override fun alert(alert: Alert<*>) {
            when (alert) {
                is AddTorrentAlert -> {
                    val handle = alert.handle()
                    if (handle != null && handle.isValid) {
                        trackedHashes.add(handle.infoHash().toHex())
                        if (handle.status().hasMetadata()) {
                            applyJunkFileFilter(handle)
                            requestSaveResumeData(handle)
                        }
                    }
                    evaluateGuardsAsync()
                }
                is MetadataReceivedAlert -> {
                    val handle = alert.handle()
                    if (handle != null && handle.isValid) {
                        applyJunkFileFilter(handle)
                        if (isHandleSequential(handle)) {
                            prioritizeEdgePieces(handle)
                        }
                        requestSaveResumeData(handle)
                    }
                    refreshTorrentsSnapshot()
                }
                is BlockFinishedAlert -> {
                    // Throttled by 1s ticker; no heavy work on alert thread.
                }
                is SaveResumeDataAlert -> {
                    val handle = alert.handle()
                    val params = alert.params()
                    if (handle != null && handle.isValid && params != null) {
                        val hash = handle.infoHash().toHex()
                        val bytes = AddTorrentParams.writeResumeDataBuf(params)
                        writeResumeFile(hash, bytes)
                    }
                }
                is SaveResumeDataFailedAlert -> {
                    // Ignored when torrent has no changes or is being removed.
                }
                is TorrentFinishedAlert -> {
                    val handle = alert.handle()
                    if (handle != null && handle.isValid) {
                        requestSaveResumeData(handle)
                        val savePath = handle.savePath()
                        val name = handle.status().name()
                        if (savePath.isNotBlank() && name.isNotBlank()) {
                            exportToSafIfConfigured(File(savePath, name))
                        }
                    }
                    refreshTorrentsSnapshot()
                }
                is StateChangedAlert -> {
                    refreshTorrentsSnapshot()
                }
                is TorrentRemovedAlert -> {
                    val hash = alert.infoHashes.best.toHex()
                    trackedHashes.remove(hash)
                    guardPausedHashes.remove(hash)
                    if (manuallyPausedHashes.remove(hash)) {
                        persistPauseStateAsync()
                    }
                    deleteResumeFile(hash)
                    refreshTorrentsSnapshot()
                }
                is TorrentErrorAlert -> {
                    _lastError.value = alert.error()?.message ?: "Torrent error"
                    refreshTorrentsSnapshot()
                }
            }
        }
    }

    fun start(context: Context) {
        initialize(context)
    }

    fun initialize(context: Context) {
        if (!initialized.compareAndSet(false, true)) return
        appContext = context.applicationContext
        connectivityManager =
            appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        resumeDir = File(appContext.filesDir, "torrents").apply { mkdirs() }

        // App-scoped external media storage (Android/media/com.iniquity.leantorrent/)
        // avoids MANAGE_EXTERNAL_STORAGE while keeping downloads accessible.
        @Suppress("DEPRECATION")
        val mediaDir = appContext.externalMediaDirs.firstOrNull { it != null }
            ?: appContext.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
            ?: appContext.filesDir
        defaultSaveDir = File(mediaDir, "Downloads").apply { mkdirs() }

        val persisted = runBlocking { EnginePreferences.load(appContext) }
        manuallyPausedHashes.clear()
        manuallyPausedHashes.addAll(persisted.manuallyPausedHashes.map { it.lowercase() })
        _isAllPaused.value = persisted.isGloballyPaused

        _settings.value = EngineSettings(
            outgoingInterfaces = persisted.outgoingInterfaces,
            safTreeUri = persisted.safTreeUri,
            defaultSavePath = defaultSaveDir.absolutePath,
            wifiOnly = persisted.wifiOnly,
            pauseBelowBatteryPercent = persisted.pauseBelowBatteryPercent,
            amoledTheme = persisted.amoledTheme,
            autoFilterJunkFiles = persisted.autoFilterJunkFiles,
            accentThemeId = persisted.accentThemeId,
            launcherIconId = persisted.launcherIconId,
            dhtEnabled = true,
            lsdEnabled = true,
            pexEnabled = true
        )

        val settingsPack = buildSettingsPack(persisted.outgoingInterfaces)
        sessionManager.addListener(alertListener)
        sessionManager.start(SessionParams(settingsPack))
        registerSystemGuards()
        loadSavedTorrents()
        scope.launch {
            BillingManager.isPro.collect {
                evaluateGuards()
            }
        }
        evaluateGuardsAsync()
        startTicker()
    }

    private fun buildSettingsPack(outgoingInterfaces: String): SettingsPack {
        return SettingsPack().apply {
            setBoolean(settings_pack.bool_types.enable_dht.swigValue(), true)
            setBoolean(settings_pack.bool_types.enable_lsd.swigValue(), true)
            setBoolean(settings_pack.bool_types.enable_upnp.swigValue(), true)
            setBoolean(settings_pack.bool_types.enable_natpmp.swigValue(), true)
            if (outgoingInterfaces.isNotBlank()) {
                setString(
                    settings_pack.string_types.outgoing_interfaces.swigValue(),
                    outgoingInterfaces.trim()
                )
            } else {
                setString(settings_pack.string_types.outgoing_interfaces.swigValue(), "")
            }
        }
    }

    private fun startTicker() {
        tickerJob?.cancel()
        tickerJob = scope.launch {
            var tickCount = 0
            while (isActive) {
                refreshTorrentsSnapshot()
                tickCount++
                if (tickCount % RESUME_SAVE_INTERVAL_TICKS == 0) {
                    saveNeededResumeData()
                }
                delay(1000L)
            }
        }
    }

    fun addMagnet(magnetUri: String) {
        val trimmed = magnetUri.trim()
        if (!trimmed.startsWith("magnet:?", ignoreCase = true)) {
            _lastError.value = "Invalid magnet URI"
            return
        }
        scope.launch {
            val (parsedHash, parsedName) = TorrentNameResolver.extractMagnetHashAndName(trimmed)
            if (parsedHash != null && parsedName != null) {
                fallbackNames[parsedHash] = parsedName
            }
            runCatching {
                sessionManager.download(trimmed, defaultSaveDir, TorrentFlags.AUTO_MANAGED)
            }.onFailure { err ->
                _lastError.value = err.message ?: "Failed to add magnet"
            }
            refreshTorrentsSnapshot()
        }
    }

    fun addTorrentFile(context: Context, uri: Uri) {
        val appContext = context.applicationContext
        scope.launch {
            runCatching {
                val bytes = appContext.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                    ?: error("Unable to open torrent file")
                val torrentInfo = TorrentInfo.bdecode(bytes)
                val docName = runCatching {
                    DocumentFile.fromSingleUri(appContext, uri)?.name
                        ?.removeSuffix(".torrent")
                }.getOrNull()
                val hash = torrentInfo.infoHash().toHex().lowercase()
                if (!docName.isNullOrBlank() && !TorrentNameResolver.isHashLike(docName, hash)) {
                    fallbackNames[hash] = docName
                }
                sessionManager.download(torrentInfo, defaultSaveDir)
            }.onFailure { err ->
                _lastError.value = err.message ?: "Failed to open .torrent file"
            }
            refreshTorrentsSnapshot()
        }
    }

    fun togglePause(infoHash: String) {
        scope.launch {
            val handle = findHandle(infoHash) ?: return@launch
            if (!handle.isValid) return@launch
            if (isHandlePaused(handle)) {
                resumeTorrentInternal(infoHash, handle)
            } else {
                pauseTorrentInternal(infoHash, handle)
            }
            refreshTorrentsSnapshot()
        }
    }

    fun pauseTorrent(infoHash: String) {
        scope.launch {
            val handle = findHandle(infoHash) ?: return@launch
            if (!handle.isValid) return@launch
            pauseTorrentInternal(infoHash, handle)
            refreshTorrentsSnapshot()
        }
    }

    fun resumeTorrent(infoHash: String) {
        scope.launch {
            val handle = findHandle(infoHash) ?: return@launch
            if (!handle.isValid) return@launch
            resumeTorrentInternal(infoHash, handle)
            refreshTorrentsSnapshot()
        }
    }

    private fun pauseTorrentInternal(infoHash: String, handle: TorrentHandle) {
        val key = infoHash.lowercase()
        guardPausedHashes.remove(key)
        manuallyPausedHashes.add(key)
        handle.unsetFlags(TorrentFlags.AUTO_MANAGED)
        handle.setFlags(TorrentFlags.PAUSED)
        handle.pause()
        requestSaveResumeData(handle)
        val allPausedNow = trackedHashes.all { h ->
            val th = findHandle(h)
            th == null || !th.isValid || isHandlePaused(th)
        }
        _isAllPaused.value = allPausedNow
        persistPauseStateAsync()
    }

    private fun resumeTorrentInternal(infoHash: String, handle: TorrentHandle) {
        val key = infoHash.lowercase()
        guardPausedHashes.remove(key)
        manuallyPausedHashes.remove(key)
        handle.setFlags(TorrentFlags.AUTO_MANAGED)
        handle.unsetFlags(TorrentFlags.PAUSED)
        handle.resume()
        requestSaveResumeData(handle)
        _isAllPaused.value = false
        persistPauseStateAsync()
    }

    fun togglePauseAll() {
        if (_isAllPaused.value) {
            resumeAll()
        } else {
            pauseAll()
        }
    }

    fun pauseAll() {
        scope.launch {
            guardPausedHashes.clear()
            for (hash in trackedHashes) {
                val key = hash.lowercase()
                manuallyPausedHashes.add(key)
                val handle = findHandle(hash) ?: continue
                if (handle.isValid) {
                    handle.unsetFlags(TorrentFlags.AUTO_MANAGED)
                    handle.setFlags(TorrentFlags.PAUSED)
                    handle.pause()
                    requestSaveResumeData(handle)
                }
            }
            _isAllPaused.value = true
            persistPauseStateAsync()
            refreshTorrentsSnapshot()
        }
    }

    fun resumeAll() {
        scope.launch {
            guardPausedHashes.clear()
            manuallyPausedHashes.clear()
            for (hash in trackedHashes) {
                val handle = findHandle(hash) ?: continue
                if (handle.isValid) {
                    handle.setFlags(TorrentFlags.AUTO_MANAGED)
                    handle.unsetFlags(TorrentFlags.PAUSED)
                    handle.resume()
                    requestSaveResumeData(handle)
                }
            }
            _isAllPaused.value = false
            persistPauseStateAsync()
            evaluateGuards()
        }
    }

    fun removeTorrent(infoHash: String, deleteFiles: Boolean = false) {
        scope.launch {
            val key = infoHash.lowercase()
            guardPausedHashes.remove(key)
            manuallyPausedHashes.remove(key)
            val handle = findHandle(infoHash)
            if (handle != null && handle.isValid) {
                if (deleteFiles) {
                    sessionManager.remove(handle, SessionHandle.DELETE_FILES)
                } else {
                    sessionManager.remove(handle)
                }
            }
            trackedHashes.remove(infoHash)
            deleteResumeFile(infoHash)
            persistPauseStateAsync()
            refreshTorrentsSnapshot()
        }
    }

    fun stopSeeding(infoHash: String) {
        scope.launch {
            val handle = findHandle(infoHash) ?: return@launch
            if (!handle.isValid) return@launch
            pauseTorrentInternal(infoHash, handle)
            refreshTorrentsSnapshot()
        }
    }

    fun setFilePriority(infoHash: String, fileIndex: Int, enabled: Boolean) {
        scope.launch {
            val handle = findHandle(infoHash) ?: return@launch
            if (!handle.isValid) return@launch
            handle.filePriority(fileIndex, if (enabled) Priority.DEFAULT else Priority.IGNORE)
            requestSaveResumeData(handle)
            refreshTorrentsSnapshot()
        }
    }

    fun forceRecheck(infoHash: String) {
        scope.launch {
            val handle = findHandle(infoHash) ?: return@launch
            if (!handle.isValid) return@launch
            handle.forceRecheck()
            refreshTorrentsSnapshot()
        }
    }

    fun forceReannounce(infoHash: String) {
        scope.launch {
            val handle = findHandle(infoHash) ?: return@launch
            if (!handle.isValid) return@launch
            handle.forceReannounce()
            refreshTorrentsSnapshot()
        }
    }

    fun setTorrentRateLimits(infoHash: String, downloadLimitKBps: Int, uploadLimitKBps: Int) {
        scope.launch {
            val handle = findHandle(infoHash) ?: return@launch
            if (!handle.isValid) return@launch
            handle.setDownloadLimit(downloadLimitKBps.coerceAtLeast(0) * 1024)
            handle.setUploadLimit(uploadLimitKBps.coerceAtLeast(0) * 1024)
            requestSaveResumeData(handle)
            refreshTorrentsSnapshot()
        }
    }

    fun getMagnetUri(infoHash: String): String? {
        val handle = findHandle(infoHash) ?: return null
        if (!handle.isValid) return null
        return runCatching { handle.makeMagnetUri() }.getOrNull()
    }

    fun getTorrentDetails(infoHash: String): TorrentDetails? {
        if (!initialized.get()) return null
        val handle = findHandle(infoHash) ?: return null
        if (!handle.isValid) return null
        val status = handle.status()
        val paused = isHandlePaused(handle)
        val sequential = isHandleSequential(handle)
        val mappedState = mapTransferState(status, paused)

        val totalDownloaded = status.allTimeDownload()
        val totalUploaded = status.allTimeUpload()

        val files = if (status.hasMetadata()) {
            val ti = handle.torrentFile()
            if (ti != null) {
                val fs = ti.files()
                val progresses = runCatching { handle.fileProgress() }.getOrNull()
                val priorities = runCatching { handle.filePriorities() }.getOrNull()
                (0 until fs.numFiles()).map { i ->
                    TorrentFileItem(
                        index = i,
                        path = fs.filePath(i) ?: "file_$i",
                        sizeBytes = fs.fileSize(i),
                        downloadedBytes = progresses?.getOrNull(i) ?: 0L,
                        priority = priorities?.getOrNull(i) ?: Priority.DEFAULT
                    )
                }
            } else {
                emptyList()
            }
        } else {
            emptyList()
        }

        val trackers = runCatching {
            handle.trackers().map { entry ->
                val ep = entry.endpoints().firstOrNull()
                val info = ep?.infohashV1() ?: ep?.infohashV2()
                val working = info?.isWorking ?: false
                val trackerStatus = when {
                    info == null -> "Pending"
                    working -> "Working"
                    info.updating() -> "Updating..."
                    info.message().isNotBlank() -> info.message()
                    info.fails() > 0 -> "Failed (${info.fails()})"
                    else -> "Idle"
                }
                TorrentTrackerItem(
                    url = entry.url().orEmpty(),
                    tier = entry.tier(),
                    status = trackerStatus,
                    isWorking = working
                )
            }
        }.getOrDefault(emptyList())

        return TorrentDetails(
            infoHash = infoHash,
            name = resolveDisplayName(handle, fallbackNames[infoHash.lowercase()]),
            state = mappedState,
            isPaused = paused,
            isSequential = sequential,
            progress = status.progress().coerceIn(0f, 1f),
            downloadRateBytes = status.downloadPayloadRate(),
            uploadRateBytes = status.uploadPayloadRate(),
            connectedSeeds = status.numSeeds(),
            swarmSeeds = status.listSeeds(),
            connectedPeers = status.numPeers(),
            swarmPeers = status.listPeers(),
            totalDownloadedBytes = totalDownloaded,
            totalUploadedBytes = totalUploaded,
            shareRatio = computeShareRatio(totalUploaded, totalDownloaded),
            savePath = handle.savePath().ifBlank { defaultSaveDir.absolutePath },
            magnetUri = runCatching { handle.makeMagnetUri() }.getOrNull(),
            downloadLimitKBps = (handle.downloadLimit / 1024).coerceAtLeast(0),
            uploadLimitKBps = (handle.uploadLimit / 1024).coerceAtLeast(0),
            files = files,
            trackers = trackers
        )
    }

    fun toggleSequential(infoHash: String) {
        scope.launch {
            val handle = findHandle(infoHash) ?: return@launch
            if (!handle.isValid) return@launch
            if (isHandleSequential(handle)) {
                handle.unsetFlags(TorrentFlags.SEQUENTIAL_DOWNLOAD)
            } else {
                handle.setFlags(TorrentFlags.SEQUENTIAL_DOWNLOAD)
                prioritizeEdgePieces(handle)
            }
            requestSaveResumeData(handle)
            refreshTorrentsSnapshot()
        }
    }

    fun updateOutgoingInterfaces(interfaces: String) {
        val cleaned = interfaces.trim()
        _settings.value = _settings.value.copy(outgoingInterfaces = cleaned)
        scope.launch {
            EnginePreferences.setOutgoingInterfaces(appContext, cleaned)
            if (initialized.get()) {
                sessionManager.applySettings(buildSettingsPack(cleaned))
            }
        }
    }

    fun updateSafTreeUri(uri: String?) {
        _settings.value = _settings.value.copy(safTreeUri = uri)
        scope.launch {
            EnginePreferences.setSafTreeUri(appContext, uri)
        }
    }

    fun updateWifiOnly(enabled: Boolean) {
        _settings.value = _settings.value.copy(wifiOnly = enabled)
        scope.launch {
            EnginePreferences.setWifiOnly(appContext, enabled)
            evaluateGuards()
        }
    }

    fun updatePauseBelowBatteryPercent(percent: Int) {
        val clamped = percent.coerceIn(0, 100)
        _settings.value = _settings.value.copy(pauseBelowBatteryPercent = clamped)
        scope.launch {
            EnginePreferences.setPauseBelowBatteryPercent(appContext, clamped)
            evaluateGuards()
        }
    }

    fun updateAmoledTheme(enabled: Boolean) {
        _settings.value = _settings.value.copy(amoledTheme = enabled)
        scope.launch {
            EnginePreferences.setAmoledTheme(appContext, enabled)
        }
    }

    fun updateAutoFilterJunkFiles(enabled: Boolean) {
        _settings.value = _settings.value.copy(autoFilterJunkFiles = enabled)
        scope.launch {
            EnginePreferences.setAutoFilterJunkFiles(appContext, enabled)
            if (enabled) {
                for (hash in trackedHashes) {
                    val handle = findHandle(hash) ?: continue
                    applyJunkFileFilter(handle)
                }
            }
        }
    }

    fun updateAccentTheme(id: String) {
        _settings.value = _settings.value.copy(accentThemeId = id)
        scope.launch {
            EnginePreferences.setAccentThemeId(appContext, id)
        }
    }

    fun updateLauncherIcon(id: String) {
        _settings.value = _settings.value.copy(launcherIconId = id)
        scope.launch {
            EnginePreferences.setLauncherIconId(appContext, id)
        }
    }

    fun clearError() {
        _lastError.value = null
    }

    fun saveAllResumeDataNow() {
        if (!initialized.get()) return
        scope.launch {
            saveAllResumeData()
        }
    }

    fun stop() {
        shutdown()
    }

    fun shutdown() {
        tickerJob?.cancel()
        unregisterSystemGuards()
        if (initialized.compareAndSet(true, false)) {
            saveAllResumeData()
            Thread.sleep(300L)
            sessionManager.removeListener(alertListener)
            sessionManager.stop()
        }
    }

    private fun persistPauseStateAsync() {
        if (!initialized.get()) return
        val globalPaused = _isAllPaused.value
        val manualSnapshot = manuallyPausedHashes.toSet()
        scope.launch {
            EnginePreferences.setGloballyPaused(appContext, globalPaused)
            EnginePreferences.setManuallyPausedHashes(appContext, manualSnapshot)
        }
    }

    private fun requestSaveResumeData(handle: TorrentHandle) {
        if (handle.isValid) {
            handle.saveResumeData(TorrentHandle.SAVE_INFO_DICT)
        }
    }

    private fun saveNeededResumeData() {
        for (hash in trackedHashes) {
            val handle = findHandle(hash) ?: continue
            if (handle.isValid && handle.needSaveResumeData()) {
                requestSaveResumeData(handle)
            }
        }
    }

    private fun saveAllResumeData() {
        for (hash in trackedHashes) {
            val handle = findHandle(hash) ?: continue
            requestSaveResumeData(handle)
        }
    }

    private fun loadSavedTorrents() {
        val files = ResumeStorage.listResumeFiles(resumeDir)
        for (file in files) {
            runCatching {
                val bytes = file.readBytes()
                if (bytes.isEmpty()) return@runCatching
                val ec = error_code()
                val params = libtorrent.read_resume_data_ex(
                    Vectors.bytes2byte_vector(bytes),
                    ec
                )
                if (ec.value() == 0) {
                    if (params.save_path.isNullOrBlank()) {
                        params.save_path = defaultSaveDir.absolutePath
                    }
                    val hash = file.nameWithoutExtension.lowercase()
                    val shouldStayPaused = _isAllPaused.value ||
                        manuallyPausedHashes.contains(hash) ||
                        params.flags.and_(TorrentFlags.PAUSED).non_zero()
                    if (shouldStayPaused) {
                        manuallyPausedHashes.add(hash)
                        params.flags = params.flags
                            .or_(TorrentFlags.PAUSED)
                            .and_(TorrentFlags.AUTO_MANAGED.inv())
                    } else {
                        params.flags = params.flags
                            .or_(TorrentFlags.AUTO_MANAGED)
                            .and_(TorrentFlags.PAUSED.inv())
                    }
                    sessionManager.swig().async_add_torrent(params)
                } else {
                    _lastError.value = "Failed to load ${file.name}: ${ec.message()}"
                }
            }.onFailure { err ->
                _lastError.value = "Failed to restore ${file.name}: ${err.message}"
            }
        }
    }

    private fun writeResumeFile(infoHash: String, bytes: ByteArray) {
        ResumeStorage.writeResumeFile(resumeDir, infoHash, bytes)
    }

    private fun deleteResumeFile(infoHash: String) {
        ResumeStorage.deleteResumeFile(resumeDir, infoHash)
    }

    fun resolveDisplayName(handle: TorrentHandle, fallbackName: String? = null): String {
        val infoHash = runCatching { handle.infoHash().toHex() }.getOrDefault("")
        val ti = runCatching { handle.torrentFile() }.getOrNull()
        val firstFilePath = runCatching {
            val fs = ti?.files()
            if (fs != null && fs.numFiles() > 0) fs.filePath(0) else null
        }.getOrNull()
        val statusName = runCatching { handle.status().name() }.getOrNull()
        return TorrentNameResolver.resolve(
            infoHash = infoHash,
            torrentInfoName = ti?.name(),
            firstFilePath = firstFilePath,
            statusName = statusName,
            fallbackName = fallbackName ?: fallbackNames[infoHash.lowercase()]
        )
    }

    private fun findHandle(infoHash: String): TorrentHandle? {
        return runCatching {
            sessionManager.find(Sha1Hash.parseHex(infoHash))
        }.getOrNull()
    }

    private fun isHandlePaused(handle: TorrentHandle): Boolean {
        val status = handle.status()
        return status.flags().and_(TorrentFlags.PAUSED).non_zero()
    }

    private fun isHandleSequential(handle: TorrentHandle): Boolean {
        val status = handle.status()
        return status.flags().and_(TorrentFlags.SEQUENTIAL_DOWNLOAD).non_zero()
    }

    private fun applyJunkFileFilter(handle: TorrentHandle) {
        if (!_settings.value.autoFilterJunkFiles) return
        if (!handle.isValid || !handle.status().hasMetadata()) return
        val ti = handle.torrentFile() ?: return
        val fs = ti.files()
        for (i in 0 until fs.numFiles()) {
            val path = fs.filePath(i) ?: continue
            if (TorrentFileFilter.shouldDeselect(path)) {
                handle.filePriority(i, Priority.IGNORE)
            }
        }
    }

    private fun prioritizeEdgePieces(handle: TorrentHandle) {
        if (!handle.isValid || !handle.status().hasMetadata()) return
        val ti = handle.torrentFile() ?: return
        val totalPieces = ti.numPieces()
        if (totalPieces <= 0) return

        val edgeCount = (totalPieces * 0.05).toInt().coerceIn(1, 5)
        for (i in 0 until minOf(edgeCount, totalPieces)) {
            handle.piecePriority(i, Priority.TOP_PRIORITY)
        }
        val tailStart = (totalPieces - edgeCount).coerceAtLeast(0)
        for (i in tailStart until totalPieces) {
            handle.piecePriority(i, Priority.TOP_PRIORITY)
        }
    }

    private fun findLargestVideoFile(handle: TorrentHandle): File? {
        if (!handle.isValid || !handle.status().hasMetadata()) return null
        val ti = handle.torrentFile() ?: return null
        val fs = ti.files()
        var bestPath: String? = null
        var bestSize = -1L

        for (i in 0 until fs.numFiles()) {
            val relPath = fs.filePath(i) ?: continue
            val ext = relPath.substringAfterLast('.', "").lowercase()
            if (ext in VIDEO_EXTENSIONS) {
                val size = fs.fileSize(i)
                if (size > bestSize) {
                    bestSize = size
                    bestPath = relPath
                }
            }
        }
        val chosen = bestPath ?: return null
        val baseDir = handle.savePath().ifBlank { defaultSaveDir.absolutePath }
        val file = File(baseDir, chosen)
        return if (file.exists() && file.length() > 0L) file else null
    }

    private fun registerSystemGuards() {
        if (guardsRegistered) return
        isUnmeteredWifi = checkIsUnmeteredWifi()
        runCatching {
            connectivityManager.registerDefaultNetworkCallback(networkCallback)
        }
        val stickyBattery = appContext.registerReceiver(
            batteryReceiver,
            IntentFilter(Intent.ACTION_BATTERY_CHANGED)
        )
        if (stickyBattery != null) {
            updateBatteryFromIntent(stickyBattery)
        }
        guardsRegistered = true
    }

    private fun unregisterSystemGuards() {
        if (!guardsRegistered) return
        runCatching { connectivityManager.unregisterNetworkCallback(networkCallback) }
        runCatching { appContext.unregisterReceiver(batteryReceiver) }
        guardsRegistered = false
    }

    private fun checkIsUnmeteredWifi(): Boolean {
        val active = connectivityManager.activeNetwork ?: return false
        val caps = connectivityManager.getNetworkCapabilities(active) ?: return false
        return caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
    }

    private fun updateBatteryFromIntent(intent: Intent) {
        val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
        if (level >= 0) {
            batteryPercent = (level * 100) / scale
        }
        val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
        isCharging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
            status == BatteryManager.BATTERY_STATUS_FULL
    }

    private fun evaluateGuardsAsync() {
        scope.launch {
            evaluateGuards()
        }
    }

    private fun evaluateGuards() {
        if (!initialized.get()) return
        val isPro = BillingManager.isPro.value
        val currentSettings = _settings.value
        val wifiBlocked = isPro && currentSettings.wifiOnly && !isUnmeteredWifi
        val batteryBlocked = isPro &&
            currentSettings.pauseBelowBatteryPercent > 0 &&
            !isCharging &&
            batteryPercent < currentSettings.pauseBelowBatteryPercent

        val newReason = when {
            wifiBlocked -> "Waiting for unmetered Wi-Fi"
            batteryBlocked -> "Paused: battery below ${currentSettings.pauseBelowBatteryPercent}%"
            else -> null
        }

        if (newReason != null) {
            for (hash in trackedHashes) {
                val key = hash.lowercase()
                if (manuallyPausedHashes.contains(key)) continue
                val handle = findHandle(hash) ?: continue
                if (handle.isValid && !isHandlePaused(handle)) {
                    guardPausedHashes.add(key)
                    handle.unsetFlags(TorrentFlags.AUTO_MANAGED)
                    handle.setFlags(TorrentFlags.PAUSED)
                    handle.pause()
                    requestSaveResumeData(handle)
                }
            }
        } else if (guardPausedHashes.isNotEmpty()) {
            for (key in guardPausedHashes.toList()) {
                if (_isAllPaused.value || manuallyPausedHashes.contains(key)) {
                    continue
                }
                val handle = findHandle(key)
                if (handle != null && handle.isValid) {
                    handle.setFlags(TorrentFlags.AUTO_MANAGED)
                    handle.unsetFlags(TorrentFlags.PAUSED)
                    handle.resume()
                    requestSaveResumeData(handle)
                }
            }
            guardPausedHashes.clear()
        }

        _guardPauseReason.value = newReason
        refreshTorrentsSnapshot()
    }

    private fun refreshTorrentsSnapshot() {
        if (!initialized.get()) return
        val items = mutableListOf<TorrentStatusItem>()
        val deadHashes = mutableListOf<String>()

        for (hash in trackedHashes) {
            val handle = findHandle(hash)
            if (handle == null || !handle.isValid) {
                deadHashes.add(hash)
                continue
            }
            val status = handle.status()
            val paused = status.flags().and_(TorrentFlags.PAUSED).non_zero()
            val sequential = status.flags().and_(TorrentFlags.SEQUENTIAL_DOWNLOAD).non_zero()
            val videoFile = findLargestVideoFile(handle)
            val errorMsg = status.errorCode()?.let { code ->
                if (code.isError) code.message else null
            }
            val mappedState = mapTransferState(status, paused, errorMsg)

            items.add(
                TorrentStatusItem(
                    infoHash = hash,
                    name = resolveDisplayName(handle, fallbackNames[hash.lowercase()]),
                    progress = status.progress().coerceIn(0f, 1f),
                    downloadRateBytes = status.downloadPayloadRate(),
                    uploadRateBytes = status.uploadPayloadRate(),
                    numPeers = status.numPeers(),
                    numSeeds = status.numSeeds(),
                    totalWantedBytes = status.totalWanted(),
                    totalDoneBytes = status.totalDone(),
                    state = mappedState,
                    isPaused = paused,
                    isSequential = sequential,
                    playableVideoPath = videoFile?.absolutePath,
                    savePath = handle.savePath().ifBlank { defaultSaveDir.absolutePath },
                    errorMessage = errorMsg
                )
            )
        }

        if (deadHashes.isNotEmpty()) {
            trackedHashes.removeAll(deadHashes.toSet())
        }

        _torrents.value = items.sortedBy { it.name.lowercase() }
    }

    private fun mapTransferState(
        status: TorrentStatus,
        paused: Boolean,
        errorMsg: String? = status.errorCode()?.let { if (it.isError) it.message else null }
    ): TorrentTransferState {
        return when {
            errorMsg != null -> TorrentTransferState.ERROR
            paused -> TorrentTransferState.PAUSED
            status.state() == TorrentStatus.State.CHECKING_FILES ||
                status.state() == TorrentStatus.State.CHECKING_RESUME_DATA -> TorrentTransferState.CHECKING
            status.state() == TorrentStatus.State.DOWNLOADING_METADATA -> TorrentTransferState.METADATA
            status.state() == TorrentStatus.State.DOWNLOADING -> TorrentTransferState.DOWNLOADING
            status.state() == TorrentStatus.State.SEEDING ||
                status.state() == TorrentStatus.State.FINISHED -> TorrentTransferState.SEEDING
            else -> TorrentTransferState.QUEUED
        }
    }

    private fun exportToSafIfConfigured(source: File) {
        val treeUriString = _settings.value.safTreeUri ?: return
        if (!source.exists()) return
        scope.launch {
            runCatching {
                val treeUri = Uri.parse(treeUriString)
                val rootDoc = DocumentFile.fromTreeUri(appContext, treeUri) ?: return@runCatching
                copyFileOrDirToSaf(source, rootDoc)
            }.onFailure { err ->
                _lastError.value = "SAF export failed: ${err.message}"
            }
        }
    }

    private fun copyFileOrDirToSaf(source: File, targetParent: DocumentFile) {
        if (source.isDirectory) {
            val existingDir = targetParent.findFile(source.name)
            val targetDir = if (existingDir != null && existingDir.isDirectory) {
                existingDir
            } else {
                targetParent.createDirectory(source.name) ?: return
            }
            source.listFiles()?.forEach { child ->
                copyFileOrDirToSaf(child, targetDir)
            }
        } else {
            val existing = targetParent.findFile(source.name)
            if (existing != null && existing.length() == source.length()) return
            existing?.delete()
            val destFile = targetParent.createFile("application/octet-stream", source.name) ?: return
            appContext.contentResolver.openOutputStream(destFile.uri)?.use { out ->
                source.inputStream().use { input ->
                    input.copyTo(out)
                }
            }
        }
    }
}
