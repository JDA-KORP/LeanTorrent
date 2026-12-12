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
import android.webkit.MimeTypeMap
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
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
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
import org.libtorrent4j.alerts.StorageMovedAlert
import org.libtorrent4j.alerts.StorageMovedFailedAlert
import org.libtorrent4j.alerts.TorrentErrorAlert
import org.libtorrent4j.alerts.TorrentFinishedAlert
import org.libtorrent4j.alerts.TorrentRemovedAlert
import org.libtorrent4j.swig.error_code
import org.libtorrent4j.swig.libtorrent
import org.libtorrent4j.swig.settings_pack
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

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
    val autoSortCompleted: Boolean = false,
    val accentThemeId: String = "emerald_cyan",
    val launcherIconId: String = "default",
    val dhtEnabled: Boolean = true,
    val lsdEnabled: Boolean = true,
    val pexEnabled: Boolean = true
)

object TorrentEngine {

    private const val RESUME_SAVE_INTERVAL_TICKS = 15
    private val VIDEO_EXTENSIONS = setOf("mp4", "mkv", "webm", "avi", "mov", "m4v", "ts")

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private val resumeWriteDispatcher = Dispatchers.IO.limitedParallelism(1)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val engineMutex = Mutex()
    private val prefsMutex = Mutex()
    private val persistSeq = AtomicLong(0L)
    private var lastPersistedSeq = 0L
    private val sessionManager = SessionManager()
    private val trackedHashes = ConcurrentHashMap.newKeySet<String>()
    private val guardPausedHashes = ConcurrentHashMap.newKeySet<String>()
    private val manuallyPausedHashes = ConcurrentHashMap.newKeySet<String>()
    private val fallbackNames = ConcurrentHashMap<String, String>()
    private val pendingResumeSaves = ConcurrentHashMap.newKeySet<String>()

    private val initStarted = AtomicBoolean(false)
    private val initialized = AtomicBoolean(false)
    private val _isReady = MutableStateFlow(false)
    val isReady: StateFlow<Boolean> = _isReady.asStateFlow()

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
    private val pendingSafCategory = ConcurrentHashMap<String, TorrentCategory>()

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
            AlertType.STORAGE_MOVED.swig(),
            AlertType.STORAGE_MOVED_FAILED.swig(),
            AlertType.STATE_CHANGED.swig(),
            AlertType.TORRENT_REMOVED.swig(),
            AlertType.TORRENT_ERROR.swig()
        )

        override fun alert(alert: Alert<*>) {
            when (alert) {
                is AddTorrentAlert -> {
                    val handle = alert.handle()
                    if (handle != null && handle.isValid) {
                        val hash = handle.infoHash().toHex()
                        val key = hash.lowercase()
                        trackedHashes.add(hash)
                        if (handle.status().hasMetadata()) {
                            applyJunkFileFilter(handle)
                            requestSaveResumeData(handle)
                        }
                        scope.launch {
                            engineMutex.withLock {
                                val validHandle = findHandle(hash)
                                if (validHandle != null && validHandle.isValid) {
                                    if (!BillingManager.isPatron.value &&
                                        BillingManager.hasResolvedRealPurchasesFlow.value &&
                                        (validHandle.downloadLimit != 0 || validHandle.uploadLimit != 0)
                                    ) {
                                        validHandle.setDownloadLimit(0)
                                        validHandle.setUploadLimit(0)
                                        requestSaveResumeData(validHandle)
                                    }
                                    if (_isAllPaused.value || manuallyPausedHashes.contains(key)) {
                                        manuallyPausedHashes.add(key)
                                        guardPausedHashes.remove(key)
                                        validHandle.unsetFlags(TorrentFlags.AUTO_MANAGED)
                                        validHandle.setFlags(TorrentFlags.PAUSED)
                                        validHandle.pause()
                                        requestSaveResumeData(validHandle)
                                        persistPauseStateNow()
                                    } else if (isGuardBlockedLocked()) {
                                        guardPausedHashes.add(key)
                                        validHandle.unsetFlags(TorrentFlags.AUTO_MANAGED)
                                        validHandle.setFlags(TorrentFlags.PAUSED)
                                        validHandle.pause()
                                        requestSaveResumeData(validHandle)
                                        persistPauseStateNow()
                                    }
                                }
                                evaluateGuardsLocked()
                            }
                        }
                    } else {
                        evaluateGuardsAsync()
                    }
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
                        pendingResumeSaves.remove(hash.lowercase())
                        val bytes = AddTorrentParams.writeResumeDataBuf(params)
                        scope.launch(resumeWriteDispatcher) {
                            if (trackedHashes.contains(hash)) {
                                writeResumeFile(hash, bytes)
                            }
                        }
                    }
                }
                is SaveResumeDataFailedAlert -> {
                    val hash = alert.handle()?.infoHash()?.toHex()?.lowercase()
                    if (hash != null) {
                        pendingResumeSaves.remove(hash)
                    }
                }
                is TorrentFinishedAlert -> {
                    val handle = alert.handle()
                    if (handle != null && handle.isValid) {
                        val hash = handle.infoHash().toHex().lowercase()
                        val savePath = handle.savePath()
                        val info = handle.torrentFile()
                        var moveDispatched = false
                        if (_settings.value.autoSortCompleted && info != null) {
                            val category = TorrentClassifier.classify(info, handle)
                            val targetDir = File(defaultSaveDir, category.folderName)
                            val currentDir = if (savePath.isNotBlank()) File(savePath) else null
                            if (currentDir == null || currentDir.absolutePath != targetDir.absolutePath) {
                                val payloadName = info.name()
                                val destCollision = payloadName.isNotBlank() && File(targetDir, payloadName).exists()
                                if (destCollision) {
                                    _lastError.value =
                                        "Auto-sort skipped: \"$payloadName\" already exists in ${category.folderName}"
                                    if (savePath.isNotBlank()) {
                                        exportToSafIfConfigured(File(savePath), info, category)
                                    }
                                } else {
                                    targetDir.mkdirs()
                                    pendingSafCategory[hash] = category
                                    handle.moveStorage(targetDir.absolutePath)
                                    moveDispatched = true
                                }
                            } else if (savePath.isNotBlank()) {
                                exportToSafIfConfigured(File(savePath), info, category)
                            }
                        } else if (savePath.isNotBlank() && info != null) {
                            exportToSafIfConfigured(File(savePath), info, null)
                        }
                        if (!moveDispatched) {
                            requestSaveResumeData(handle)
                        }
                    }
                    refreshTorrentsSnapshot()
                }
                is StorageMovedAlert -> {
                    val handle = alert.handle()
                    if (handle != null && handle.isValid) {
                        val hash = handle.infoHash().toHex().lowercase()
                        val category = pendingSafCategory.remove(hash)
                        requestSaveResumeData(handle)
                        val movedPath = alert.storagePath()
                        val info = handle.torrentFile()
                        if (movedPath.isNotBlank() && info != null) {
                            exportToSafIfConfigured(File(movedPath), info, category)
                        }
                    }
                    refreshTorrentsSnapshot()
                }
                is StorageMovedFailedAlert -> {
                    val handle = alert.handle()
                    if (handle != null && handle.isValid) {
                        val hash = handle.infoHash().toHex().lowercase()
                        val category = pendingSafCategory.remove(hash)
                        val savePath = handle.savePath()
                        val info = handle.torrentFile()
                        if (savePath.isNotBlank() && info != null) {
                            exportToSafIfConfigured(File(savePath), info, category)
                        }
                    }
                    _lastError.value = alert.error()?.message ?: "Failed to move completed torrent"
                    refreshTorrentsSnapshot()
                }
                is StateChangedAlert -> {
                    refreshTorrentsSnapshot()
                }
                is TorrentRemovedAlert -> {
                    val hash = alert.infoHashes.best.toHex()
                    val key = hash.lowercase()
                    trackedHashes.remove(hash)
                    pendingSafCategory.remove(key)
                    pendingResumeSaves.remove(key)
                    scope.launch {
                        engineMutex.withLock {
                            val removedGuard = guardPausedHashes.remove(key)
                            val removedManual = manuallyPausedHashes.remove(key)
                            if (removedGuard || removedManual) {
                                persistPauseStateNow()
                            }
                            withContext(resumeWriteDispatcher) {
                                deleteResumeFile(hash)
                            }
                            refreshTorrentsSnapshot()
                        }
                    }
                }
                is TorrentErrorAlert -> {
                    _lastError.value = alert.error()?.message ?: "Torrent error"
                    refreshTorrentsSnapshot()
                }
            }
        }
    }

    fun initialize(context: Context) {
        if (!initStarted.compareAndSet(false, true)) return
        appContext = context.applicationContext
        connectivityManager =
            appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager

        scope.launch {
            runCatching {
                resumeDir = File(appContext.filesDir, "torrents").apply { mkdirs() }

                // App-scoped external media storage (Android/media/com.iniquity.leantorrent/)
                // avoids MANAGE_EXTERNAL_STORAGE while keeping downloads accessible.
                @Suppress("DEPRECATION")
                val mediaDir = appContext.externalMediaDirs.firstOrNull { it != null }
                    ?: appContext.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
                    ?: appContext.filesDir
                defaultSaveDir = File(mediaDir, "Downloads").apply { mkdirs() }

                val persisted = EnginePreferences.load(appContext)
                BillingManager.seedCachedEntitlements(
                    cachedPro = persisted.cachedIsPro,
                    cachedPatron = persisted.cachedIsPatron
                )
                manuallyPausedHashes.clear()
                manuallyPausedHashes.addAll(persisted.manuallyPausedHashes.map { it.lowercase() })
                guardPausedHashes.clear()
                guardPausedHashes.addAll(persisted.guardPausedHashes.map { it.lowercase() })
                _isAllPaused.value = persisted.isGloballyPaused

                _settings.value = EngineSettings(
                    outgoingInterfaces = persisted.outgoingInterfaces,
                    safTreeUri = persisted.safTreeUri,
                    defaultSavePath = defaultSaveDir.absolutePath,
                    wifiOnly = persisted.wifiOnly,
                    pauseBelowBatteryPercent = persisted.pauseBelowBatteryPercent,
                    amoledTheme = persisted.amoledTheme,
                    autoFilterJunkFiles = persisted.autoFilterJunkFiles,
                    autoSortCompleted = persisted.autoSortCompleted,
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
                initialized.set(true)
                _isReady.value = true
                scope.launch {
                    BillingManager.isPro.collect {
                        evaluateGuards()
                    }
                }
                scope.launch {
                    combine(
                        BillingManager.isPatron,
                        BillingManager.hasResolvedRealPurchasesFlow
                    ) { patron, resolved -> patron to resolved }
                        .collect { (patron, resolved) ->
                            if (!patron && resolved) {
                                resetAllRateLimits()
                            }
                        }
                }
                evaluateGuards()
                startTicker()
            }.onFailure { err ->
                initStarted.set(false)
                _lastError.value = err.message ?: "Failed to initialize torrent engine"
            }
        }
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
                val currentList = _torrents.value
                val idlePaused = _isAllPaused.value &&
                    currentList.size == trackedHashes.size &&
                    currentList.all { it.isPaused }
                if (trackedHashes.isNotEmpty() && !idlePaused) {
                    refreshTorrentsSnapshot()
                    tickCount++
                    if (tickCount % RESUME_SAVE_INTERVAL_TICKS == 0) {
                        saveNeededResumeData()
                    }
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
            isReady.first { it }
            engineMutex.withLock {
                val (parsedHash, parsedName) = TorrentNameResolver.extractMagnetHashAndName(trimmed)
                if (parsedHash != null && parsedName != null) {
                    fallbackNames[parsedHash] = parsedName
                }
                val startManualPaused = _isAllPaused.value
                val startGuardPaused = !startManualPaused && isGuardBlockedLocked()
                val flags = if (startManualPaused || startGuardPaused) {
                    TorrentFlags.PAUSED
                } else {
                    TorrentFlags.AUTO_MANAGED
                }
                if (parsedHash != null) {
                    val key = parsedHash.lowercase()
                    if (startManualPaused) {
                        manuallyPausedHashes.add(key)
                        guardPausedHashes.remove(key)
                        persistPauseStateNow()
                    } else if (startGuardPaused) {
                        guardPausedHashes.add(key)
                        persistPauseStateNow()
                    }
                }
                runCatching {
                    sessionManager.download(trimmed, defaultSaveDir, flags)
                }.onFailure { err ->
                    _lastError.value = err.message ?: "Failed to add magnet"
                }
                refreshTorrentsSnapshot()
            }
        }
    }

    fun addTorrentFile(context: Context, uri: Uri) {
        val appContext = context.applicationContext
        scope.launch {
            isReady.first { it }
            val bytesResult = runCatching {
                appContext.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                    ?: error("Unable to open torrent file")
            }
            val bytes = bytesResult.getOrElse { err ->
                _lastError.value = err.message ?: "Failed to open .torrent file"
                return@launch
            }
            val docName = runCatching {
                DocumentFile.fromSingleUri(appContext, uri)?.name
                    ?.removeSuffix(".torrent")
            }.getOrNull()
            engineMutex.withLock {
                runCatching {
                    val torrentInfo = TorrentInfo.bdecode(bytes)
                    val hash = torrentInfo.infoHash().toHex().lowercase()
                    if (!docName.isNullOrBlank() && !TorrentNameResolver.isHashLike(docName, hash)) {
                        fallbackNames[hash] = docName
                    }
                    val startManualPaused = _isAllPaused.value
                    val startGuardPaused = !startManualPaused && isGuardBlockedLocked()
                    val flags = if (startManualPaused || startGuardPaused) {
                        TorrentFlags.PAUSED
                    } else {
                        TorrentFlags.AUTO_MANAGED
                    }
                    if (startManualPaused) {
                        manuallyPausedHashes.add(hash)
                        guardPausedHashes.remove(hash)
                        persistPauseStateNow()
                    } else if (startGuardPaused) {
                        guardPausedHashes.add(hash)
                        persistPauseStateNow()
                    }
                    sessionManager.download(torrentInfo, defaultSaveDir, null, null, null, flags)
                }.onFailure { err ->
                    _lastError.value = err.message ?: "Failed to open .torrent file"
                }
                refreshTorrentsSnapshot()
            }
        }
    }

    private fun withValidHandle(
        infoHash: String,
        saveResume: Boolean = false,
        block: suspend (TorrentHandle) -> Unit
    ) {
        scope.launch {
            isReady.first { it }
            engineMutex.withLock {
                val handle = findHandle(infoHash) ?: return@withLock
                if (!handle.isValid) return@withLock
                block(handle)
                if (saveResume) requestSaveResumeData(handle)
                refreshTorrentsSnapshot()
            }
        }
    }

    fun togglePause(infoHash: String) = withValidHandle(infoHash) { handle ->
        if (isHandlePaused(handle)) {
            resumeTorrentInternal(infoHash, handle)
        } else {
            pauseTorrentInternal(infoHash, handle)
        }
    }

    private suspend fun pauseTorrentInternal(infoHash: String, handle: TorrentHandle) {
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
        persistPauseStateNow()
    }

    private suspend fun resumeTorrentInternal(infoHash: String, handle: TorrentHandle) {
        val key = infoHash.lowercase()
        guardPausedHashes.remove(key)
        manuallyPausedHashes.remove(key)
        handle.setFlags(TorrentFlags.AUTO_MANAGED)
        handle.unsetFlags(TorrentFlags.PAUSED)
        handle.resume()
        requestSaveResumeData(handle)
        _isAllPaused.value = false
        evaluateGuardsLocked()
        persistPauseStateNow()
    }

    fun togglePauseAll() {
        scope.launch {
            isReady.first { it }
            engineMutex.withLock {
                if (_isAllPaused.value) {
                    resumeAllLocked()
                } else {
                    pauseAllLocked()
                }
            }
        }
    }

    fun pauseAll() {
        scope.launch {
            isReady.first { it }
            engineMutex.withLock {
                pauseAllLocked()
            }
        }
    }

    private suspend fun pauseAllLocked() {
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
        persistPauseStateNow()
        refreshTorrentsSnapshot()
    }

    fun resumeAll() {
        scope.launch {
            isReady.first { it }
            engineMutex.withLock {
                resumeAllLocked()
            }
        }
    }

    private suspend fun resumeAllLocked() {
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
        evaluateGuardsLocked()
        persistPauseStateNow()
    }

    fun removeTorrent(infoHash: String, deleteFiles: Boolean = false) {
        scope.launch {
            isReady.first { it }
            engineMutex.withLock {
                val key = infoHash.lowercase()
                guardPausedHashes.remove(key)
                manuallyPausedHashes.remove(key)
                pendingSafCategory.remove(key)
                pendingResumeSaves.remove(key)
                val handle = findHandle(infoHash)
                if (handle != null && handle.isValid) {
                    if (deleteFiles) {
                        sessionManager.remove(handle, SessionHandle.DELETE_FILES)
                    } else {
                        sessionManager.remove(handle)
                    }
                }
                trackedHashes.remove(infoHash)
                withContext(resumeWriteDispatcher) {
                    deleteResumeFile(infoHash)
                }
                persistPauseStateNow()
                refreshTorrentsSnapshot()
            }
        }
    }

    fun stopSeeding(infoHash: String) = withValidHandle(infoHash) { handle ->
        pauseTorrentInternal(infoHash, handle)
    }

    fun setFilePriority(infoHash: String, fileIndex: Int, enabled: Boolean) =
        withValidHandle(infoHash, saveResume = true) { handle ->
            handle.filePriority(fileIndex, if (enabled) Priority.DEFAULT else Priority.IGNORE)
        }

    fun forceRecheck(infoHash: String) = withValidHandle(infoHash) { handle ->
        handle.forceRecheck()
    }

    fun forceReannounce(infoHash: String) = withValidHandle(infoHash) { handle ->
        handle.forceReannounce()
    }

    fun setTorrentRateLimits(infoHash: String, downloadLimitKBps: Int, uploadLimitKBps: Int) {
        if (!BillingManager.isPatron.value) return
        withValidHandle(infoHash, saveResume = true) { handle ->
            if (!BillingManager.isPatron.value) return@withValidHandle
            handle.setDownloadLimit(downloadLimitKBps.coerceAtLeast(0) * 1024)
            handle.setUploadLimit(uploadLimitKBps.coerceAtLeast(0) * 1024)
        }
    }

    private suspend fun resetAllRateLimits() {
        engineMutex.withLock {
            var changed = false
            for (hash in trackedHashes) {
                val handle = findHandle(hash) ?: continue
                if (!handle.isValid) continue
                if (handle.downloadLimit != 0 || handle.uploadLimit != 0) {
                    handle.setDownloadLimit(0)
                    handle.setUploadLimit(0)
                    requestSaveResumeData(handle)
                    changed = true
                }
            }
            if (changed) {
                refreshTorrentsSnapshot()
            }
        }
    }

    fun getProtectedTorrentPaths(): Set<String> {
        if (!initialized.get()) return emptySet()
        val protected = HashSet<String>()
        for (hash in trackedHashes) {
            val handle = findHandle(hash) ?: continue
            if (!handle.isValid) continue
            val savePath = runCatching { handle.savePath() }.getOrNull().orEmpty()
            if (savePath.isBlank()) continue
            val ti = runCatching { handle.torrentFile() }.getOrNull() ?: continue
            val files = ti.files()
            for (i in 0 until files.numFiles()) {
                val rel = files.filePath(i)
                if (rel.isNullOrBlank()) continue
                val file = File(savePath, rel)
                protected.add(runCatching { file.canonicalPath }.getOrElse { file.absolutePath })
                if (rel.contains('/')) {
                    val rootFolder = File(savePath, rel.substringBefore('/'))
                    protected.add(
                        runCatching { rootFolder.canonicalPath }.getOrElse { rootFolder.absolutePath }
                    )
                }
            }
        }
        return protected
    }

    suspend fun getTorrentDetails(infoHash: String): TorrentDetails? = withContext(Dispatchers.IO) {
        if (!initialized.get()) return@withContext null
        val handle = findHandle(infoHash) ?: return@withContext null
        if (!handle.isValid) return@withContext null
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

        TorrentDetails(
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

    fun toggleSequential(infoHash: String) =
        withValidHandle(infoHash, saveResume = true) { handle ->
            if (isHandleSequential(handle)) {
                handle.unsetFlags(TorrentFlags.SEQUENTIAL_DOWNLOAD)
            } else {
                handle.setFlags(TorrentFlags.SEQUENTIAL_DOWNLOAD)
                prioritizeEdgePieces(handle)
            }
        }

    private fun updateSetting(
        transform: (EngineSettings) -> EngineSettings,
        persist: suspend () -> Unit
    ) {
        scope.launch {
            isReady.first { it }
            _settings.value = transform(_settings.value)
            persist()
        }
    }

    fun updateOutgoingInterfaces(interfaces: String) {
        val cleaned = interfaces.trim()
        updateSetting({ it.copy(outgoingInterfaces = cleaned) }) {
            EnginePreferences.setOutgoingInterfaces(appContext, cleaned)
            if (initialized.get()) {
                sessionManager.applySettings(buildSettingsPack(cleaned))
            }
        }
    }

    fun updateSafTreeUri(uri: String?) =
        updateSetting({ it.copy(safTreeUri = uri) }) {
            EnginePreferences.setSafTreeUri(appContext, uri)
        }

    fun updateWifiOnly(enabled: Boolean) =
        updateSetting({ it.copy(wifiOnly = enabled) }) {
            EnginePreferences.setWifiOnly(appContext, enabled)
            evaluateGuards()
        }

    fun updatePauseBelowBatteryPercent(percent: Int) {
        val clamped = percent.coerceIn(0, 100)
        updateSetting({ it.copy(pauseBelowBatteryPercent = clamped) }) {
            EnginePreferences.setPauseBelowBatteryPercent(appContext, clamped)
            evaluateGuards()
        }
    }

    fun updateAmoledTheme(enabled: Boolean) =
        updateSetting({ it.copy(amoledTheme = enabled) }) {
            EnginePreferences.setAmoledTheme(appContext, enabled)
        }

    fun updateAutoFilterJunkFiles(enabled: Boolean) =
        updateSetting({ it.copy(autoFilterJunkFiles = enabled) }) {
            EnginePreferences.setAutoFilterJunkFiles(appContext, enabled)
            if (enabled) {
                for (hash in trackedHashes) {
                    val handle = findHandle(hash) ?: continue
                    applyJunkFileFilter(handle)
                }
            }
        }

    fun updateAutoSortCompleted(enabled: Boolean) =
        updateSetting({ it.copy(autoSortCompleted = enabled) }) {
            EnginePreferences.setAutoSortCompleted(appContext, enabled)
        }

    fun updateAccentTheme(id: String) =
        updateSetting({ it.copy(accentThemeId = id) }) {
            EnginePreferences.setAccentThemeId(appContext, id)
        }

    fun updateLauncherIcon(id: String) =
        updateSetting({ it.copy(launcherIconId = id) }) {
            EnginePreferences.setLauncherIconId(appContext, id)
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

    suspend fun pauseAllAndSaveResume(timeoutMs: Long = 1500L) {
        if (!initialized.get()) return
        engineMutex.withLock {
            pauseAllLocked()
        }
        withTimeoutOrNull(timeoutMs) {
            while (pendingResumeSaves.isNotEmpty()) {
                delay(50L)
            }
        }
        // Barrier on resumeWriteDispatcher so queued writes finish before service stops.
        withContext(resumeWriteDispatcher) { }
    }

    fun shutdown() {
        tickerJob?.cancel()
        unregisterSystemGuards()
        if (initialized.compareAndSet(true, false)) {
            _isReady.value = false
            saveAllResumeData()
            val deadline = System.currentTimeMillis() + 1000L
            while (pendingResumeSaves.isNotEmpty() && System.currentTimeMillis() < deadline) {
                Thread.sleep(50L)
            }
            sessionManager.removeListener(alertListener)
            sessionManager.stop()
            runBlocking {
                withTimeoutOrNull(500L) {
                    withContext(resumeWriteDispatcher) { }
                }
            }
            trackedHashes.clear()
            pendingSafCategory.clear()
            pendingResumeSaves.clear()
            initStarted.set(false)
        }
    }

    private suspend fun persistPauseStateNow() {
        if (!initialized.get()) return
        val seq = persistSeq.incrementAndGet()
        val globalPaused = _isAllPaused.value
        val manualSnapshot = manuallyPausedHashes.toSet()
        val guardSnapshot = guardPausedHashes.toSet()
        prefsMutex.withLock {
            if (seq <= lastPersistedSeq) return@withLock
            lastPersistedSeq = seq
            EnginePreferences.setPauseState(
                appContext,
                globalPaused,
                manualSnapshot,
                guardSnapshot
            )
        }
    }

    private fun requestSaveResumeData(handle: TorrentHandle) {
        if (handle.isValid) {
            pendingResumeSaves.add(handle.infoHash().toHex().lowercase())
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
        val savedHashes = HashSet<String>(files.size)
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
                    savedHashes.add(hash)
                    val isGuard = guardPausedHashes.contains(hash) &&
                        !_isAllPaused.value &&
                        !manuallyPausedHashes.contains(hash)
                    val isManual = _isAllPaused.value ||
                        manuallyPausedHashes.contains(hash) ||
                        (!isGuard && params.flags.and_(TorrentFlags.PAUSED).non_zero())
                    if (isManual) {
                        manuallyPausedHashes.add(hash)
                        guardPausedHashes.remove(hash)
                        params.flags = params.flags
                            .or_(TorrentFlags.PAUSED)
                            .and_(TorrentFlags.AUTO_MANAGED.inv())
                    } else if (isGuard) {
                        guardPausedHashes.add(hash)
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
        manuallyPausedHashes.retainAll(savedHashes)
        guardPausedHashes.retainAll(savedHashes)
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

    private suspend fun evaluateGuards() {
        engineMutex.withLock {
            evaluateGuardsLocked()
        }
    }

    private fun currentGuardBlockReasonLocked(): String? {
        val isPro = BillingManager.isPro.value
        val currentSettings = _settings.value
        val wifiBlocked = isPro && currentSettings.wifiOnly && !isUnmeteredWifi
        val batteryBlocked = isPro &&
            currentSettings.pauseBelowBatteryPercent > 0 &&
            !isCharging &&
            batteryPercent < currentSettings.pauseBelowBatteryPercent
        return when {
            wifiBlocked -> "Waiting for unmetered Wi-Fi"
            batteryBlocked -> "Paused: battery below ${currentSettings.pauseBelowBatteryPercent}%"
            else -> null
        }
    }

    private fun isGuardBlockedLocked(): Boolean = currentGuardBlockReasonLocked() != null

    private suspend fun evaluateGuardsLocked() {
        if (!initialized.get()) return
        val newReason = currentGuardBlockReasonLocked()

        var guardsChanged = false
        if (newReason != null) {
            for (hash in trackedHashes) {
                val key = hash.lowercase()
                if (_isAllPaused.value || manuallyPausedHashes.contains(key)) continue
                val handle = findHandle(hash) ?: continue
                if (handle.isValid && !isHandlePaused(handle)) {
                    if (guardPausedHashes.add(key)) {
                        guardsChanged = true
                    }
                    handle.unsetFlags(TorrentFlags.AUTO_MANAGED)
                    handle.setFlags(TorrentFlags.PAUSED)
                    handle.pause()
                    requestSaveResumeData(handle)
                }
            }
        } else if (guardPausedHashes.isNotEmpty()) {
            for (key in guardPausedHashes.toList()) {
                if (_isAllPaused.value || manuallyPausedHashes.contains(key)) {
                    if (guardPausedHashes.remove(key)) {
                        guardsChanged = true
                    }
                    continue
                }
                val handle = findHandle(key)
                if (handle != null && handle.isValid) {
                    if (guardPausedHashes.remove(key)) {
                        guardsChanged = true
                    }
                    handle.setFlags(TorrentFlags.AUTO_MANAGED)
                    handle.unsetFlags(TorrentFlags.PAUSED)
                    handle.resume()
                    requestSaveResumeData(handle)
                }
            }
        }

        if (guardsChanged) {
            persistPauseStateNow()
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

        val sorted = items.sortedBy { it.name.lowercase() }
        if (sorted != _torrents.value) {
            _torrents.value = sorted
        }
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

    private fun exportToSafIfConfigured(
        saveDir: File,
        info: TorrentInfo,
        category: TorrentCategory? = null
    ) {
        val treeUriString = _settings.value.safTreeUri ?: return
        if (!saveDir.exists()) return
        val files = info.files()
        val relativePaths = (0 until files.numFiles()).mapNotNull { idx ->
            val rel = files.filePath(idx)
            if (rel.isNullOrBlank()) null else rel
        }
        if (relativePaths.isEmpty()) return

        scope.launch {
            isReady.first { it }
            runCatching {
                val treeUri = Uri.parse(treeUriString)
                val hasWrite = appContext.contentResolver.persistedUriPermissions.any {
                    it.uri == treeUri && it.isWritePermission
                }
                val rootDoc = DocumentFile.fromTreeUri(appContext, treeUri)
                if (!hasWrite || rootDoc == null || !rootDoc.canWrite()) {
                    _lastError.value = "SAF export skipped: folder lacks write permission"
                    return@runCatching
                }
                val targetRoot = if (category != null) {
                    rootDoc.findFile(category.folderName)?.takeIf { it.isDirectory }
                        ?: rootDoc.createDirectory(category.folderName)
                        ?: rootDoc
                } else {
                    rootDoc
                }
                for (relPath in relativePaths) {
                    val srcFile = File(saveDir, relPath)
                    if (!srcFile.exists() || !srcFile.isFile) continue
                    copySingleFileToSaf(srcFile, relPath, targetRoot)
                }
            }.onFailure { err ->
                _lastError.value = "SAF export failed: ${err.message}"
            }
        }
    }

    private fun copySingleFileToSaf(source: File, relativePath: String, targetRoot: DocumentFile) {
        val segments = relativePath.replace('\\', '/').split('/').filter { it.isNotBlank() }
        if (segments.isEmpty()) return
        var currentDir = targetRoot
        for (i in 0 until segments.lastIndex) {
            val dirName = segments[i]
            val existing = currentDir.findFile(dirName)
            currentDir = if (existing != null && existing.isDirectory) {
                existing
            } else {
                currentDir.createDirectory(dirName) ?: return
            }
        }
        val fileName = segments.last()
        val existing = currentDir.findFile(fileName)
        if (existing != null && existing.isFile && existing.length() == source.length()) {
            return
        }
        val targetName = if (existing == null) fileName else uniqueSafFileName(currentDir, fileName)
        val mimeType = guessMimeType(source.name)
        val destFile = currentDir.createFile(mimeType, targetName) ?: return
        val ok = runCatching {
            appContext.contentResolver.openOutputStream(destFile.uri)?.use { out ->
                source.inputStream().use { input ->
                    input.copyTo(out)
                }
            } ?: error("Unable to open SAF output stream")
            true
        }.getOrElse {
            destFile.delete()
            false
        }
        if (!ok) {
            _lastError.value = "Failed to export ${source.name} to SAF"
        }
    }

    private fun uniqueSafFileName(parent: DocumentFile, name: String): String {
        val dot = name.lastIndexOf('.')
        val base = if (dot > 0) name.substring(0, dot) else name
        val ext = if (dot > 0) name.substring(dot) else ""
        var counter = 1
        while (true) {
            val candidate = "$base ($counter)$ext"
            if (parent.findFile(candidate) == null) return candidate
            counter++
        }
    }

    private fun guessMimeType(fileName: String): String {
        val ext = fileName.substringAfterLast('.', "").lowercase()
        if (ext.isEmpty()) return "application/octet-stream"
        return MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "application/octet-stream"
    }
}
