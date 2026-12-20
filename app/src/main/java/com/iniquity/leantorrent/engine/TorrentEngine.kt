package com.iniquity.leantorrent.engine

import android.content.Context
import android.net.Uri
import android.os.Environment
import com.iniquity.leantorrent.billing.BillingManager
import com.iniquity.leantorrent.storage.resolveDocumentDisplayName
import com.iniquity.leantorrent.util.computeShareRatio
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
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
import org.libtorrent4j.swig.ip_filter
import org.libtorrent4j.swig.libtorrent
import org.libtorrent4j.swig.settings_pack
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

object TorrentEngine {

    const val MAX_RATE_LIMIT_KBPS = TorrentEngineHelpers.MAX_RATE_LIMIT_KBPS
    private const val RESUME_SAVE_INTERVAL_TICKS = 15
    private const val WEEKLY_UPDATE_INTERVAL_MS = 7L * 24L * 60L * 60L * 1000L
    private val VIDEO_EXTENSIONS = setOf("mp4", "mkv", "webm", "avi", "mov", "m4v", "ts")

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private val resumeWriteDispatcher = Dispatchers.IO.limitedParallelism(1)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val engineMutex = Mutex()
    private val blocklistMutex = Mutex()
    private val snapshotChannel = Channel<Unit>(Channel.CONFLATED)
    private var snapshotJob: Job? = null
    private val videoPathCache = ConcurrentHashMap<String, VideoCacheEntry>()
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

    private lateinit var appContext: Context
    private lateinit var defaultSaveDir: File
    private lateinit var resumeDir: File
    private var tickerJob: Job? = null
    private var proCollectorJob: Job? = null
    private var patronCollectorJob: Job? = null

    private val _torrents = MutableStateFlow<List<TorrentStatusItem>>(emptyList())
    val torrents: StateFlow<List<TorrentStatusItem>> = _torrents.asStateFlow()

    private val _isAllPaused = MutableStateFlow(false)
    val isAllPaused: StateFlow<Boolean> = _isAllPaused.asStateFlow()

    private val _settings = MutableStateFlow(EngineSettings())
    val settings: StateFlow<EngineSettings> = _settings.asStateFlow()

    private val _guardPauseReason = MutableStateFlow<String?>(null)
    val guardPauseReason: StateFlow<String?> = _guardPauseReason.asStateFlow()

    private val guardController = SystemGuardController { evaluateGuardsAsync() }
    val isVpnActive: StateFlow<Boolean> = guardController.isVpnActive

    private val safExporter = SafExporter(scope, isReady) { message ->
        _lastError.value = message
    }

    private val _pausedByVpnGuard = MutableStateFlow(false)
    val pausedByVpnGuard: StateFlow<Boolean> = _pausedByVpnGuard.asStateFlow()

    private val _lastError = MutableStateFlow<String?>(null)
    val lastError: StateFlow<String?> = _lastError.asStateFlow()

    private val _isImportingBlocklist = MutableStateFlow(false)
    val isImportingBlocklist: StateFlow<Boolean> = _isImportingBlocklist.asStateFlow()

    private var cachedIpFilter: ip_filter? = null
    private var cachedIpFilterLastModified: Long = -1L
    private var cachedIpFilterRuleCount: Int = 0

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
                        val key = runCatching { handle.infoHash().toHex().lowercase() }.getOrNull()
                        if (key != null) {
                            trackedHashes.add(key)
                            val hasMeta = runCatching { handle.isValid && handle.status().hasMetadata() }
                                .getOrDefault(false)
                            if (hasMeta) {
                                applyJunkFileFilter(handle)
                                requestSaveResumeData(handle)
                            }
                            scope.launch {
                                engineMutex.withLock {
                                    val validHandle = findHandle(key)
                                    if (validHandle != null && validHandle.isValid) {
                                        runCatching {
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
                                    }
                                    evaluateGuardsLocked()
                                }
                            }
                        } else {
                            evaluateGuardsAsync()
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
                        val key = runCatching { handle.infoHash().toHex().lowercase() }.getOrNull()
                        if (key != null) {
                            val bytes = runCatching { AddTorrentParams.writeResumeDataBuf(params) }.getOrNull()
                            if (bytes != null) {
                                scope.launch(resumeWriteDispatcher) {
                                    try {
                                        if (trackedHashes.contains(key)) {
                                            writeResumeFile(key, bytes)
                                        }
                                    } finally {
                                        pendingResumeSaves.remove(key)
                                    }
                                }
                            } else {
                                pendingResumeSaves.remove(key)
                            }
                        }
                    }
                }
                is SaveResumeDataFailedAlert -> {
                    val hash = runCatching { alert.handle()?.infoHash()?.toHex()?.lowercase() }.getOrNull()
                    if (hash != null) {
                        pendingResumeSaves.remove(hash)
                    }
                }
                is TorrentFinishedAlert -> {
                    val handle = alert.handle()
                    if (handle != null && handle.isValid) {
                        runCatching {
                            val hash = handle.infoHash().toHex().lowercase()
                            val savePath = handle.savePath()
                            val info = handle.torrentFile()
                            val priorities = runCatching { handle.filePriorities() }.getOrNull()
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
                                            exportToSafIfConfigured(hash, File(savePath), info, priorities, category)
                                        }
                                    } else {
                                        targetDir.mkdirs()
                                        safExporter.setPendingCategory(hash, category)
                                        handle.moveStorage(targetDir.absolutePath)
                                        moveDispatched = true
                                    }
                                } else if (savePath.isNotBlank()) {
                                    exportToSafIfConfigured(hash, File(savePath), info, priorities, category)
                                }
                            } else if (savePath.isNotBlank() && info != null) {
                                exportToSafIfConfigured(hash, File(savePath), info, priorities, null)
                            }
                            if (!moveDispatched) {
                                requestSaveResumeData(handle)
                            }
                        }
                    }
                    refreshTorrentsSnapshot()
                }
                is StorageMovedAlert -> {
                    val handle = alert.handle()
                    if (handle != null && handle.isValid) {
                        runCatching {
                            val hash = handle.infoHash().toHex().lowercase()
                            val category = safExporter.removePendingCategory(hash)
                            requestSaveResumeData(handle)
                            val movedPath = alert.storagePath()
                            val info = handle.torrentFile()
                            val priorities = runCatching { handle.filePriorities() }.getOrNull()
                            if (movedPath.isNotBlank() && info != null) {
                                exportToSafIfConfigured(hash, File(movedPath), info, priorities, category)
                            }
                        }
                    }
                    refreshTorrentsSnapshot()
                }
                is StorageMovedFailedAlert -> {
                    val handle = alert.handle()
                    if (handle != null && handle.isValid) {
                        runCatching {
                            val hash = handle.infoHash().toHex().lowercase()
                            val category = safExporter.removePendingCategory(hash)
                            val savePath = handle.savePath()
                            val info = handle.torrentFile()
                            val priorities = runCatching { handle.filePriorities() }.getOrNull()
                            if (savePath.isNotBlank() && info != null) {
                                exportToSafIfConfigured(hash, File(savePath), info, priorities, category)
                            }
                        }
                    }
                    _lastError.value = alert.error()?.message ?: "Failed to move completed torrent"
                    refreshTorrentsSnapshot()
                }
                is StateChangedAlert -> {
                    refreshTorrentsSnapshot()
                }
                is TorrentRemovedAlert -> {
                    val key = alert.infoHashes.best.toHex().lowercase()
                    trackedHashes.remove(key)
                    safExporter.removePendingCategory(key)
                    pendingResumeSaves.remove(key)
                    scope.launch {
                        engineMutex.withLock {
                            val removedGuard = guardPausedHashes.remove(key)
                            val removedManual = manuallyPausedHashes.remove(key)
                            if (removedGuard || removedManual) {
                                persistPauseStateNow()
                            }
                            withContext(resumeWriteDispatcher) {
                                deleteResumeFile(key)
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
                    vpnOnly = persisted.vpnOnly,
                    wifiOnly = persisted.wifiOnly,
                    pauseBelowBatteryPercent = persisted.pauseBelowBatteryPercent,
                    globalDownloadLimitKBps = persisted.globalDownloadLimitKBps,
                    globalUploadLimitKBps = persisted.globalUploadLimitKBps,
                    encryptionMode = persisted.encryptionMode,
                    amoledTheme = persisted.amoledTheme,
                    autoFilterJunkFiles = persisted.autoFilterJunkFiles,
                    autoSortCompleted = persisted.autoSortCompleted,
                    accentThemeId = persisted.accentThemeId,
                    launcherIconId = persisted.launcherIconId,
                    dhtEnabled = persisted.dhtEnabled,
                    lsdEnabled = persisted.lsdEnabled,
                    pexEnabled = persisted.pexEnabled,
                    ipBlocklistEnabled = persisted.ipBlocklistEnabled,
                    ipBlocklistUrl = persisted.ipBlocklistUrl,
                    ipBlocklistAutoUpdateWeekly = persisted.ipBlocklistAutoUpdateWeekly,
                    ipBlocklistRuleCount = persisted.ipBlocklistRuleCount,
                    ipBlocklistLastUpdated = persisted.ipBlocklistLastUpdated,
                    ipBlocklistFileName = persisted.ipBlocklistFileName
                )

                val settingsPack = buildSettingsPack(_settings.value)
                sessionManager.addListener(alertListener)
                sessionManager.start(SessionParams(settingsPack))
                val weeklyUpdateDue = persisted.ipBlocklistEnabled &&
                    persisted.ipBlocklistAutoUpdateWeekly &&
                    System.currentTimeMillis() - persisted.ipBlocklistLastUpdated >= WEEKLY_UPDATE_INTERVAL_MS
                val blocklistFile = IpBlocklistManager.blocklistFile(appContext)
                if (persisted.ipBlocklistEnabled && !weeklyUpdateDue && blocklistFile.exists()) {
                    val loaded = IpBlocklistManager.loadActiveFilter(appContext)
                    replaceCachedIpFilter(loaded.filter, blocklistFile.lastModified(), loaded.ruleCount)
                    sessionManager.swig()?.set_ip_filter(loaded.filter)
                    if (loaded.ruleCount != persisted.ipBlocklistRuleCount) {
                        _settings.value = _settings.value.copy(ipBlocklistRuleCount = loaded.ruleCount)
                        EnginePreferences.setIpBlocklistMetadata(
                            appContext,
                            loaded.ruleCount,
                            persisted.ipBlocklistFileName,
                            persisted.ipBlocklistLastUpdated
                        )
                    }
                }
                guardController.register(appContext)
                loadSavedTorrents()
                initialized.set(true)
                _isReady.value = true
                snapshotJob?.cancel()
                snapshotJob = scope.launch {
                    for (ignored in snapshotChannel) {
                        refreshTorrentsSnapshotInternal()
                    }
                }
                if (weeklyUpdateDue) {
                    fetchIpBlocklistFromUrl(persisted.ipBlocklistUrl)
                }
                proCollectorJob?.cancel()
                proCollectorJob = scope.launch {
                    BillingManager.isPro.collect {
                        evaluateGuards()
                    }
                }
                patronCollectorJob?.cancel()
                patronCollectorJob = scope.launch {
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

    private fun buildSettingsPack(settings: EngineSettings): SettingsPack {
        val encSpec = TorrentEngineHelpers.mapEncryptionMode(settings.encryptionMode)
        val encPolicy = when (encSpec.policy) {
            EncPolicyType.ENABLED -> settings_pack.enc_policy.pe_enabled.swigValue()
            EncPolicyType.FORCED -> settings_pack.enc_policy.pe_forced.swigValue()
            EncPolicyType.DISABLED -> settings_pack.enc_policy.pe_disabled.swigValue()
        }
        val encLevel = when (encSpec.level) {
            EncLevelType.BOTH -> settings_pack.enc_level.pe_both.swigValue()
            EncLevelType.RC4 -> settings_pack.enc_level.pe_rc4.swigValue()
            EncLevelType.PLAINTEXT -> settings_pack.enc_level.pe_plaintext.swigValue()
        }
        val allowPortMapping = !settings.vpnOnly && settings.outgoingInterfaces.isBlank()
        return SettingsPack().apply {
            setBoolean(settings_pack.bool_types.enable_dht.swigValue(), settings.dhtEnabled)
            setBoolean(settings_pack.bool_types.enable_lsd.swigValue(), settings.lsdEnabled)
            setBoolean(settings_pack.bool_types.enable_upnp.swigValue(), allowPortMapping)
            setBoolean(settings_pack.bool_types.enable_natpmp.swigValue(), allowPortMapping)
            downloadRateLimit(TorrentEngineHelpers.clampRateLimitBytesPerSec(settings.globalDownloadLimitKBps))
            uploadRateLimit(TorrentEngineHelpers.clampRateLimitBytesPerSec(settings.globalUploadLimitKBps))
            setInteger(settings_pack.int_types.out_enc_policy.swigValue(), encPolicy)
            setInteger(settings_pack.int_types.in_enc_policy.swigValue(), encPolicy)
            setInteger(settings_pack.int_types.allowed_enc_level.swigValue(), encLevel)
            setBoolean(settings_pack.bool_types.prefer_rc4.swigValue(), encSpec.preferRc4)
            setString(
                settings_pack.string_types.outgoing_interfaces.swigValue(),
                settings.outgoingInterfaces.trim()
            )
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
                val baseFlags = if (startManualPaused || startGuardPaused) {
                    TorrentFlags.PAUSED
                } else {
                    TorrentFlags.AUTO_MANAGED
                }
                val flags = if (_settings.value.pexEnabled) {
                    baseFlags
                } else {
                    baseFlags.or_(TorrentFlags.DISABLE_PEX)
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
                appContext.resolveDocumentDisplayName(uri, "")
                    .removeSuffix(".torrent")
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
                    val baseFlags = if (startManualPaused || startGuardPaused) {
                        TorrentFlags.PAUSED
                    } else {
                        TorrentFlags.AUTO_MANAGED
                    }
                    val flags = if (_settings.value.pexEnabled) {
                        baseFlags
                    } else {
                        baseFlags.or_(TorrentFlags.DISABLE_PEX)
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
        manuallyPausedHashes.remove(key)
        _isAllPaused.value = false
        if (isGuardBlockedLocked()) {
            guardPausedHashes.add(key)
            if (handle.isValid) {
                runCatching {
                    handle.unsetFlags(TorrentFlags.AUTO_MANAGED)
                    handle.setFlags(TorrentFlags.PAUSED)
                    handle.pause()
                    requestSaveResumeData(handle)
                }
            }
            evaluateGuardsLocked()
            persistPauseStateNow()
            return
        }
        guardPausedHashes.remove(key)
        if (handle.isValid) {
            runCatching {
                handle.setFlags(TorrentFlags.AUTO_MANAGED)
                handle.unsetFlags(TorrentFlags.PAUSED)
                handle.resume()
                requestSaveResumeData(handle)
            }
        }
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
        manuallyPausedHashes.clear()
        _isAllPaused.value = false
        if (isGuardBlockedLocked()) {
            for (hash in trackedHashes) {
                val key = hash.lowercase()
                guardPausedHashes.add(key)
                val handle = findHandle(hash) ?: continue
                if (handle.isValid) {
                    runCatching {
                        handle.unsetFlags(TorrentFlags.AUTO_MANAGED)
                        handle.setFlags(TorrentFlags.PAUSED)
                        handle.pause()
                        requestSaveResumeData(handle)
                    }
                }
            }
            evaluateGuardsLocked()
            persistPauseStateNow()
            return
        }
        guardPausedHashes.clear()
        for (hash in trackedHashes) {
            val handle = findHandle(hash) ?: continue
            if (handle.isValid) {
                runCatching {
                    handle.setFlags(TorrentFlags.AUTO_MANAGED)
                    handle.unsetFlags(TorrentFlags.PAUSED)
                    handle.resume()
                    requestSaveResumeData(handle)
                }
            }
        }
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
                safExporter.removePendingCategory(key)
                pendingResumeSaves.remove(key)
                val handle = findHandle(infoHash)
                if (handle != null && handle.isValid) {
                    if (deleteFiles) {
                        sessionManager.remove(handle, SessionHandle.DELETE_FILES)
                    } else {
                        sessionManager.remove(handle)
                    }
                }
                trackedHashes.remove(key)
                withContext(resumeWriteDispatcher) {
                    deleteResumeFile(key)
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

    internal fun clampRateLimitBytesPerSec(limitKBps: Int): Int =
        TorrentEngineHelpers.clampRateLimitBytesPerSec(limitKBps)

    fun setTorrentRateLimits(infoHash: String, downloadLimitKBps: Int, uploadLimitKBps: Int) {
        if (!BillingManager.isPatron.value) return
        val dlBytes = clampRateLimitBytesPerSec(downloadLimitKBps)
        val ulBytes = clampRateLimitBytesPerSec(uploadLimitKBps)
        withValidHandle(infoHash, saveResume = true) { handle ->
            if (!BillingManager.isPatron.value) return@withValidHandle
            handle.setDownloadLimit(dlBytes)
            handle.setUploadLimit(ulBytes)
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
            runCatching {
                val savePath = handle.savePath().orEmpty()
                if (savePath.isBlank()) return@runCatching
                val ti = handle.torrentFile() ?: return@runCatching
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
        }
        return protected
    }

    suspend fun getTorrentDetails(infoHash: String): TorrentDetails? = withContext(Dispatchers.IO) {
        if (!initialized.get()) return@withContext null
        engineMutex.withLock {
            runCatching {
                val handle = findHandle(infoHash) ?: return@runCatching null
                if (!handle.isValid) return@runCatching null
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
            }.getOrNull()
        }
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
        afterPersist: suspend () -> Unit = {},
        persist: suspend () -> Unit
    ) {
        scope.launch {
            isReady.first { it }
            _settings.update(transform)
            persist()
            afterPersist()
        }
    }

    fun updateOutgoingInterfaces(interfaces: String) {
        val cleaned = interfaces.trim()
        updateSetting(
            transform = { it.copy(outgoingInterfaces = cleaned) },
            afterPersist = {
                if (initialized.get()) {
                    sessionManager.applySettings(buildSettingsPack(_settings.value))
                }
            }
        ) {
            EnginePreferences.set(appContext, EnginePreferences.KEY_OUTGOING_IFACES, cleaned)
        }
    }

    fun updateVpnOnly(enabled: Boolean) =
        updateSetting(
            transform = { it.copy(vpnOnly = enabled) },
            afterPersist = {
                if (initialized.get()) {
                    sessionManager.applySettings(buildSettingsPack(_settings.value))
                }
                guardController.refreshVpnActive()
                evaluateGuards()
            }
        ) {
            EnginePreferences.set(appContext, EnginePreferences.KEY_VPN_ONLY, enabled)
        }

    fun updateSafTreeUri(uri: String?) =
        updateSetting({ it.copy(safTreeUri = uri) }) {
            EnginePreferences.setSafTreeUri(appContext, uri)
        }

    fun updateWifiOnly(enabled: Boolean) =
        updateSetting(
            transform = { it.copy(wifiOnly = enabled) },
            afterPersist = { evaluateGuards() }
        ) {
            EnginePreferences.set(appContext, EnginePreferences.KEY_WIFI_ONLY, enabled)
        }

    fun updatePauseBelowBatteryPercent(percent: Int) {
        val clamped = percent.coerceIn(0, 100)
        updateSetting(
            transform = { it.copy(pauseBelowBatteryPercent = clamped) },
            afterPersist = { evaluateGuards() }
        ) {
            EnginePreferences.setPauseBelowBatteryPercent(appContext, clamped)
        }
    }

    fun updateGlobalRateLimits(downloadLimitKBps: Int, uploadLimitKBps: Int) {
        val dl = downloadLimitKBps.coerceIn(0, MAX_RATE_LIMIT_KBPS)
        val ul = uploadLimitKBps.coerceIn(0, MAX_RATE_LIMIT_KBPS)
        updateSetting(
            transform = { it.copy(globalDownloadLimitKBps = dl, globalUploadLimitKBps = ul) },
            afterPersist = {
                if (initialized.get()) {
                    sessionManager.applySettings(buildSettingsPack(_settings.value))
                }
            }
        ) {
            EnginePreferences.setGlobalRateLimits(appContext, dl, ul)
        }
    }

    fun updateEncryptionMode(mode: EncryptionMode) {
        updateSetting(
            transform = { it.copy(encryptionMode = mode) },
            afterPersist = {
                if (initialized.get()) {
                    sessionManager.applySettings(buildSettingsPack(_settings.value))
                }
            }
        ) {
            EnginePreferences.setEncryptionMode(appContext, mode)
        }
    }

    fun updateDhtEnabled(enabled: Boolean) {
        updateSetting(
            transform = { it.copy(dhtEnabled = enabled) },
            afterPersist = {
                if (initialized.get()) {
                    sessionManager.applySettings(buildSettingsPack(_settings.value))
                }
            }
        ) {
            EnginePreferences.set(appContext, EnginePreferences.KEY_DHT_ENABLED, enabled)
        }
    }

    fun updatePexEnabled(enabled: Boolean) {
        updateSetting(
            transform = { it.copy(pexEnabled = enabled) },
            afterPersist = {
                if (initialized.get()) {
                    for (hash in trackedHashes) {
                        val handle = findHandle(hash) ?: continue
                        if (handle.isValid) {
                            if (enabled) {
                                handle.unsetFlags(TorrentFlags.DISABLE_PEX)
                            } else {
                                handle.setFlags(TorrentFlags.DISABLE_PEX)
                            }
                        }
                    }
                }
            }
        ) {
            EnginePreferences.set(appContext, EnginePreferences.KEY_PEX_ENABLED, enabled)
        }
    }

    fun updateLsdEnabled(enabled: Boolean) {
        updateSetting(
            transform = { it.copy(lsdEnabled = enabled) },
            afterPersist = {
                if (initialized.get()) {
                    sessionManager.applySettings(buildSettingsPack(_settings.value))
                }
            }
        ) {
            EnginePreferences.set(appContext, EnginePreferences.KEY_LSD_ENABLED, enabled)
        }
    }

    fun updateAmoledTheme(enabled: Boolean) =
        updateSetting({ it.copy(amoledTheme = enabled) }) {
            EnginePreferences.set(appContext, EnginePreferences.KEY_AMOLED_THEME, enabled)
        }

    fun updateAutoFilterJunkFiles(enabled: Boolean) =
        updateSetting({ it.copy(autoFilterJunkFiles = enabled) }) {
            EnginePreferences.set(appContext, EnginePreferences.KEY_AUTO_FILTER_JUNK, enabled)
            if (enabled) {
                for (hash in trackedHashes) {
                    val handle = findHandle(hash) ?: continue
                    applyJunkFileFilter(handle)
                }
            }
        }

    fun updateAutoSortCompleted(enabled: Boolean) =
        updateSetting({ it.copy(autoSortCompleted = enabled) }) {
            EnginePreferences.set(appContext, EnginePreferences.KEY_AUTO_SORT_COMPLETED, enabled)
        }

    fun updateAccentTheme(id: String) =
        updateSetting({ it.copy(accentThemeId = id) }) {
            EnginePreferences.set(appContext, EnginePreferences.KEY_ACCENT_THEME, id)
        }

    fun updateLauncherIcon(id: String) =
        updateSetting({ it.copy(launcherIconId = id) }) {
            EnginePreferences.set(appContext, EnginePreferences.KEY_LAUNCHER_ICON, id)
        }

    fun updateIpBlocklistEnabled(enabled: Boolean) {
        scope.launch {
            isReady.first { it }
            blocklistMutex.withLock {
                _settings.update { it.copy(ipBlocklistEnabled = enabled) }
                EnginePreferences.set(appContext, EnginePreferences.KEY_IP_BLOCKLIST_ENABLED, enabled)
                if (enabled) {
                    val file = IpBlocklistManager.blocklistFile(appContext)
                    if (file.exists()) {
                        val existingFilter = cachedIpFilter
                        if (existingFilter != null && file.lastModified() == cachedIpFilterLastModified) {
                            sessionManager.swig()?.set_ip_filter(existingFilter)
                        } else {
                            _isImportingBlocklist.value = true
                            try {
                                val loaded = IpBlocklistManager.loadActiveFilter(appContext)
                                replaceCachedIpFilter(loaded.filter, file.lastModified(), loaded.ruleCount)
                                sessionManager.swig()?.set_ip_filter(loaded.filter)
                                if (loaded.ruleCount != _settings.value.ipBlocklistRuleCount) {
                                    _settings.update { it.copy(ipBlocklistRuleCount = loaded.ruleCount) }
                                    EnginePreferences.setIpBlocklistMetadata(
                                        appContext,
                                        loaded.ruleCount,
                                        _settings.value.ipBlocklistFileName,
                                        _settings.value.ipBlocklistLastUpdated
                                    )
                                }
                            } finally {
                                _isImportingBlocklist.value = false
                            }
                        }
                    }
                } else {
                    clearSessionIpFilter()
                }
            }
        }
    }

    fun updateIpBlocklistUrl(url: String) {
        val cleaned = url.trim().ifEmpty { IpBlocklistManager.DEFAULT_BLOCKLIST_URL }
        updateSetting({ it.copy(ipBlocklistUrl = cleaned) }) {
            EnginePreferences.set(appContext, EnginePreferences.KEY_IP_BLOCKLIST_URL, cleaned)
        }
    }

    fun updateIpBlocklistAutoUpdateWeekly(enabled: Boolean) {
        updateSetting({ it.copy(ipBlocklistAutoUpdateWeekly = enabled) }) {
            EnginePreferences.set(
                appContext,
                EnginePreferences.KEY_IP_BLOCKLIST_AUTO_UPDATE_WEEKLY,
                enabled
            )
        }
    }

    fun fetchIpBlocklistFromUrl(url: String) {
        val cleaned = url.trim().ifEmpty { IpBlocklistManager.DEFAULT_BLOCKLIST_URL }
        scope.launch {
            isReady.first { it }
            blocklistMutex.withLock {
                _isImportingBlocklist.value = true
                try {
                    IpBlocklistManager.fetchFromUrl(appContext, cleaned)
                        .onSuccess { result ->
                            val now = System.currentTimeMillis()
                            EnginePreferences.set(
                                appContext,
                                EnginePreferences.KEY_IP_BLOCKLIST_URL,
                                cleaned
                            )
                            EnginePreferences.setIpBlocklistMetadata(
                                appContext,
                                result.ruleCount,
                                result.fileName,
                                now
                            )
                            EnginePreferences.set(
                                appContext,
                                EnginePreferences.KEY_IP_BLOCKLIST_ENABLED,
                                true
                            )
                            _settings.update {
                                it.copy(
                                    ipBlocklistEnabled = true,
                                    ipBlocklistUrl = cleaned,
                                    ipBlocklistRuleCount = result.ruleCount,
                                    ipBlocklistLastUpdated = now,
                                    ipBlocklistFileName = result.fileName
                                )
                            }
                            replaceCachedIpFilter(
                                result.filter,
                                IpBlocklistManager.blocklistFile(appContext).lastModified(),
                                result.ruleCount
                            )
                            sessionManager.swig()?.set_ip_filter(result.filter)
                        }
                        .onFailure { err ->
                            _lastError.value = err.message ?: "Failed to fetch IP blocklist"
                            val localFile = IpBlocklistManager.blocklistFile(appContext)
                            if (_settings.value.ipBlocklistEnabled && cachedIpFilter == null && localFile.exists()) {
                                val loaded = IpBlocklistManager.loadActiveFilter(appContext)
                                replaceCachedIpFilter(loaded.filter, localFile.lastModified(), loaded.ruleCount)
                                sessionManager.swig()?.set_ip_filter(loaded.filter)
                            }
                        }
                } finally {
                    _isImportingBlocklist.value = false
                }
            }
        }
    }

    fun importIpBlocklist(uri: Uri) {
        scope.launch {
            isReady.first { it }
            blocklistMutex.withLock {
                _isImportingBlocklist.value = true
                try {
                    IpBlocklistManager.importBlocklist(appContext, uri)
                        .onSuccess { result ->
                            val now = System.currentTimeMillis()
                            EnginePreferences.setIpBlocklistMetadata(
                                appContext,
                                result.ruleCount,
                                result.fileName,
                                now
                            )
                            EnginePreferences.set(
                                appContext,
                                EnginePreferences.KEY_IP_BLOCKLIST_ENABLED,
                                true
                            )
                            _settings.update {
                                it.copy(
                                    ipBlocklistEnabled = true,
                                    ipBlocklistRuleCount = result.ruleCount,
                                    ipBlocklistLastUpdated = now,
                                    ipBlocklistFileName = result.fileName
                                )
                            }
                            replaceCachedIpFilter(
                                result.filter,
                                IpBlocklistManager.blocklistFile(appContext).lastModified(),
                                result.ruleCount
                            )
                            sessionManager.swig()?.set_ip_filter(result.filter)
                        }
                        .onFailure { err ->
                            _lastError.value = err.message ?: "Failed to import IP blocklist"
                        }
                } finally {
                    _isImportingBlocklist.value = false
                }
            }
        }
    }

    fun clearIpBlocklist() {
        scope.launch {
            isReady.first { it }
            blocklistMutex.withLock {
                IpBlocklistManager.clearBlocklist(appContext)
                EnginePreferences.set(appContext, EnginePreferences.KEY_IP_BLOCKLIST_ENABLED, false)
                EnginePreferences.setIpBlocklistMetadata(appContext, 0, null, 0L)
                _settings.update {
                    it.copy(
                        ipBlocklistEnabled = false,
                        ipBlocklistRuleCount = 0,
                        ipBlocklistLastUpdated = 0L,
                        ipBlocklistFileName = null
                    )
                }
                replaceCachedIpFilter(null, -1L, 0)
                clearSessionIpFilter()
            }
        }
    }

    private fun replaceCachedIpFilter(newFilter: ip_filter?, lastModified: Long, ruleCount: Int) {
        val old = cachedIpFilter
        cachedIpFilter = newFilter
        cachedIpFilterLastModified = lastModified
        cachedIpFilterRuleCount = ruleCount
        if (old != null && old !== newFilter) {
            runCatching { old.delete() }
        }
    }

    private fun clearSessionIpFilter() {
        val empty = ip_filter()
        try {
            sessionManager.swig()?.set_ip_filter(empty)
        } finally {
            runCatching { empty.delete() }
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

    fun pauseAllAndSaveResumeAsync(timeoutMs: Long = 1500L) {
        if (!initialized.get()) return
        scope.launch {
            pauseAllAndSaveResume(timeoutMs)
        }
    }

    suspend fun pauseAllAndSaveResume(timeoutMs: Long = 1500L) {
        if (!initialized.get()) return
        withTimeoutOrNull(timeoutMs) {
            engineMutex.withLock {
                pauseAllLocked()
            }
            while (pendingResumeSaves.isNotEmpty()) {
                delay(50L)
            }
            // Barrier on resumeWriteDispatcher so queued writes finish before service stops.
            withContext(resumeWriteDispatcher) { }
        }
    }

    fun shutdown() {
        tickerJob?.cancel()
        snapshotJob?.cancel()
        proCollectorJob?.cancel()
        proCollectorJob = null
        patronCollectorJob?.cancel()
        patronCollectorJob = null
        guardController.unregister()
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
            safExporter.clear()
            pendingResumeSaves.clear()
            videoPathCache.clear()
            replaceCachedIpFilter(null, -1L, 0)
            initStarted.set(false)
        }
    }

    private suspend fun persistPauseStateNow() {
        if (!initialized.get()) return
        EnginePreferences.setPauseState(
            appContext,
            _isAllPaused.value,
            manuallyPausedHashes.toSet(),
            guardPausedHashes.toSet()
        )
    }

    private fun requestSaveResumeData(handle: TorrentHandle) {
        if (!handle.isValid) return
        runCatching {
            val hash = handle.infoHash().toHex().lowercase()
            pendingResumeSaves.add(hash)
            handle.saveResumeData(TorrentHandle.SAVE_INFO_DICT)
        }
    }

    private fun saveNeededResumeData() {
        for (hash in trackedHashes) {
            val handle = findHandle(hash) ?: continue
            if (handle.isValid && runCatching { handle.needSaveResumeData() }.getOrDefault(false)) {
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
        val initialGuardBlocked = isGuardBlockedLocked() ||
            (_settings.value.vpnOnly && !guardController.isVpnActive.value)
        for (file in files) {
            runCatching {
                val bytes = file.readBytes()
                if (bytes.isEmpty()) {
                    ResumeStorage.quarantineCorruptResumeFile(file)
                    return@runCatching
                }
                val ec = error_code()
                val vec = Vectors.bytes2byte_vector(bytes)
                var params: org.libtorrent4j.swig.add_torrent_params? = null
                try {
                    params = libtorrent.read_resume_data_ex(vec, ec)
                    if (ec.value() == 0) {
                        if (params.save_path.isNullOrBlank()) {
                            params.save_path = defaultSaveDir.absolutePath
                        }
                        val hash = file.nameWithoutExtension.lowercase()
                        savedHashes.add(hash)
                        val isManual = _isAllPaused.value ||
                            manuallyPausedHashes.contains(hash) ||
                            (!guardPausedHashes.contains(hash) && params.flags.and_(TorrentFlags.PAUSED).non_zero())
                        val isGuard = !isManual && (guardPausedHashes.contains(hash) || initialGuardBlocked)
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
                        params.flags = if (_settings.value.pexEnabled) {
                            params.flags.and_(TorrentFlags.DISABLE_PEX.inv())
                        } else {
                            params.flags.or_(TorrentFlags.DISABLE_PEX)
                        }
                        sessionManager.swig()?.async_add_torrent(params)
                    } else {
                        ResumeStorage.quarantineCorruptResumeFile(file)
                        _lastError.value = "Failed to load ${file.name}: ${ec.message()}"
                    }
                } finally {
                    runCatching { params?.delete() }
                    runCatching { vec.delete() }
                    runCatching { ec.delete() }
                }
            }.onFailure { err ->
                ResumeStorage.quarantineCorruptResumeFile(file)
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
        if (!handle.isValid) return true
        return runCatching {
            val status = handle.status()
            status.flags().and_(TorrentFlags.PAUSED).non_zero()
        }.getOrDefault(true)
    }

    private fun isHandleSequential(handle: TorrentHandle): Boolean {
        if (!handle.isValid) return false
        return runCatching {
            val status = handle.status()
            status.flags().and_(TorrentFlags.SEQUENTIAL_DOWNLOAD).non_zero()
        }.getOrDefault(false)
    }

    private fun applyJunkFileFilter(handle: TorrentHandle) {
        if (!_settings.value.autoFilterJunkFiles) return
        if (!handle.isValid) return
        runCatching {
            if (!handle.status().hasMetadata()) return@runCatching
            val ti = handle.torrentFile() ?: return@runCatching
            val fs = ti.files()
            for (i in 0 until fs.numFiles()) {
                val path = fs.filePath(i) ?: continue
                if (TorrentFileFilter.shouldDeselect(path)) {
                    handle.filePriority(i, Priority.IGNORE)
                }
            }
        }
    }

    private fun prioritizeEdgePieces(handle: TorrentHandle) {
        if (!handle.isValid) return
        runCatching {
            if (!handle.status().hasMetadata()) return@runCatching
            val ti = handle.torrentFile() ?: return@runCatching
            val totalPieces = ti.numPieces()
            if (totalPieces <= 0) return@runCatching

            val edgeCount = (totalPieces * 0.05).toInt().coerceIn(1, 5)
            for (i in 0 until minOf(edgeCount, totalPieces)) {
                handle.piecePriority(i, Priority.TOP_PRIORITY)
            }
            val tailStart = (totalPieces - edgeCount).coerceAtLeast(0)
            for (i in tailStart until totalPieces) {
                handle.piecePriority(i, Priority.TOP_PRIORITY)
            }
        }
    }

    private data class VideoCacheEntry(
        val savePath: String,
        val totalDone: Long,
        val numFiles: Int,
        val videoPath: String?
    )

    private fun findLargestVideoPath(
        hash: String,
        handle: TorrentHandle,
        status: TorrentStatus
    ): String? {
        if (!handle.isValid || !status.hasMetadata()) return null
        val ti = handle.torrentFile() ?: return null
        val fs = ti.files()
        val baseDir = handle.savePath().ifBlank { defaultSaveDir.absolutePath }
        val numFiles = fs.numFiles()
        val totalDone = status.totalDone()
        val cached = videoPathCache[hash]
        if (cached != null &&
            cached.savePath == baseDir &&
            cached.totalDone == totalDone &&
            cached.numFiles == numFiles
        ) {
            return cached.videoPath
        }

        var bestPath: String? = null
        var bestSize = -1L

        for (i in 0 until numFiles) {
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
        val chosen = bestPath
        val resolved = if (chosen != null) {
            val file = File(baseDir, chosen)
            if (file.exists() && file.length() > 0L) file.absolutePath else null
        } else {
            null
        }
        videoPathCache[hash] = VideoCacheEntry(baseDir, totalDone, numFiles, resolved)
        return resolved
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

    private fun evaluateGuardLocked(): GuardEvaluationResult {
        val currentSettings = _settings.value
        return TorrentEngineHelpers.evaluateGuardState(
            vpnOnly = currentSettings.vpnOnly,
            isVpnActive = guardController.isVpnActive.value,
            isPro = BillingManager.isPro.value,
            wifiOnly = currentSettings.wifiOnly,
            isUnmeteredWifi = guardController.isUnmeteredWifi,
            pauseBelowBatteryPercent = currentSettings.pauseBelowBatteryPercent,
            isCharging = guardController.isCharging,
            batteryPercent = guardController.batteryPercent
        )
    }

    private fun isGuardBlockedLocked(): Boolean = evaluateGuardLocked().blockReason != null

    private suspend fun evaluateGuardsLocked() {
        if (!initialized.get()) return
        val guardEval = evaluateGuardLocked()
        val newReason = guardEval.blockReason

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
        _pausedByVpnGuard.value = guardEval.pausedByVpnGuard
        _guardPauseReason.value = newReason
        refreshTorrentsSnapshot()
    }

    private fun refreshTorrentsSnapshot() {
        if (initialized.get()) {
            snapshotChannel.trySend(Unit)
        }
    }

    private fun refreshTorrentsSnapshotInternal() {
        if (!initialized.get()) return
        val items = mutableListOf<TorrentStatusItem>()
        val deadHashes = mutableListOf<String>()

        for (hash in trackedHashes) {
            val handle = findHandle(hash)
            if (handle == null || !handle.isValid) {
                deadHashes.add(hash)
                continue
            }
            val item = runCatching {
                val status = handle.status()
                val paused = status.flags().and_(TorrentFlags.PAUSED).non_zero()
                val sequential = status.flags().and_(TorrentFlags.SEQUENTIAL_DOWNLOAD).non_zero()
                val videoPath = findLargestVideoPath(hash, handle, status)
                val errorMsg = status.errorCode()?.let { code ->
                    if (code.isError) code.message else null
                }
                val mappedState = mapTransferState(status, paused, errorMsg)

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
                    playableVideoPath = videoPath,
                    savePath = handle.savePath().ifBlank { defaultSaveDir.absolutePath },
                    errorMessage = errorMsg
                )
            }.getOrNull()
            if (item == null) {
                deadHashes.add(hash)
            } else {
                items.add(item)
            }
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

    internal fun filterExportableRelativePaths(
        relativePaths: List<String?>,
        priorities: Array<Priority>?
    ): List<String> = safExporter.filterExportableRelativePaths(relativePaths, priorities)

    private fun exportToSafIfConfigured(
        infoHash: String,
        saveDir: File,
        info: TorrentInfo,
        priorities: Array<Priority>?,
        category: TorrentCategory? = null
    ) {
        safExporter.exportIfConfigured(
            context = appContext,
            treeUriString = _settings.value.safTreeUri,
            infoHash = infoHash,
            saveDir = saveDir,
            info = info,
            priorities = priorities,
            category = category
        )
    }
}
