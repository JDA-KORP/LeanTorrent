package com.iniquity.leantorrent

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.webkit.MimeTypeMap
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.iniquity.leantorrent.billing.BillingManager
import com.iniquity.leantorrent.engine.TorrentEngine
import com.iniquity.leantorrent.service.TorrentForegroundService
import com.iniquity.leantorrent.ui.IconManager
import com.iniquity.leantorrent.ui.LauncherIconOption
import com.iniquity.leantorrent.ui.LeanTorrentScreen
import com.iniquity.leantorrent.ui.SettingsActions
import com.iniquity.leantorrent.ui.theme.AccentTheme
import com.iniquity.leantorrent.ui.theme.LeanTorrentTheme
import java.io.File

class MainActivity : ComponentActivity() {

    private var clipboardMagnet by mutableStateOf<String?>(null)
    private var lastDismissedMagnet: String? = null

    private val openTorrentLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) importTorrentUri(uri)
    }

    private val openSafTreeLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { uri: Uri? ->
        if (uri != null) {
            val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or
                Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            runCatching {
                contentResolver.takePersistableUriPermission(uri, flags)
            }.onSuccess {
                TorrentEngine.updateSafTreeUri(uri.toString())
            }.onFailure {
                Toast.makeText(this, getString(R.string.toast_folder_permission_failed), Toast.LENGTH_SHORT).show()
            }
        }
    }

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { _ ->
        startServiceIfActiveTransfers()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        requestNotificationPermissionAndStartService()
        if (savedInstanceState == null) {
            handleIncomingIntent(intent)
        }

        lifecycle.addObserver(LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> {
                    sniffClipboardForMagnet()
                    BillingManager.refreshPurchases()
                }
                Lifecycle.Event.ON_STOP -> TorrentEngine.saveAllResumeDataNow()
                else -> Unit
            }
        })

        setContent {
            val torrents by TorrentEngine.torrents.collectAsStateWithLifecycle()
            val isAllPaused by TorrentEngine.isAllPaused.collectAsStateWithLifecycle()
            val settings by TorrentEngine.settings.collectAsStateWithLifecycle()
            val isPro by BillingManager.isPro.collectAsStateWithLifecycle()
            val isPatron by BillingManager.isPatron.collectAsStateWithLifecycle()
            val hasResolvedPurchases by BillingManager.hasResolvedRealPurchasesFlow.collectAsStateWithLifecycle()

            val hasActiveTransfers = torrents.any { !it.isPaused } && !isAllPaused
            LaunchedEffect(hasActiveTransfers) {
                if (hasActiveTransfers) {
                    TorrentForegroundService.start(this@MainActivity)
                }
            }

            LaunchedEffect(isPatron, hasResolvedPurchases, settings.launcherIconId) {
                if (!isPatron && hasResolvedPurchases && settings.launcherIconId != LauncherIconOption.DEFAULT.id) {
                    TorrentEngine.updateLauncherIcon(LauncherIconOption.DEFAULT.id)
                    IconManager.applyLauncherIcon(this@MainActivity, LauncherIconOption.DEFAULT)
                }
            }
            val tierPrices by BillingManager.tierPrices.collectAsStateWithLifecycle()
            val debugOverride by BillingManager.debugOverride.collectAsStateWithLifecycle()
            val billingError by BillingManager.billingError.collectAsStateWithLifecycle()
            val guardPauseReason by TorrentEngine.guardPauseReason.collectAsStateWithLifecycle()
            val isVpnActive by TorrentEngine.isVpnActive.collectAsStateWithLifecycle()
            val lastError by TorrentEngine.lastError.collectAsStateWithLifecycle()
            val isImportingBlocklist by TorrentEngine.isImportingBlocklist.collectAsStateWithLifecycle()

            val activeAccent = remember(isPatron, settings.accentThemeId) {
                if (isPatron) AccentTheme.fromId(settings.accentThemeId) else AccentTheme.EMERALD_CYAN
            }

            val onTogglePauseAllCb = remember {
                {
                    TorrentForegroundService.start(this@MainActivity)
                    TorrentEngine.togglePauseAll()
                }
            }
            val onToggleTorrentPauseCb = remember {
                { hash: String ->
                    TorrentForegroundService.start(this@MainActivity)
                    TorrentEngine.togglePause(hash)
                }
            }
            val onAddMagnetCb = remember {
                { magnet: String ->
                    TorrentForegroundService.start(this@MainActivity)
                    TorrentEngine.addMagnet(magnet)
                }
            }
            val onPickTorrentFileCb = remember {
                {
                    openTorrentLauncher.launch(
                        arrayOf("application/x-bittorrent", "application/octet-stream")
                    )
                }
            }
            val onDismissClipboardMagnetCb = remember {
                {
                    lastDismissedMagnet = clipboardMagnet
                    clipboardMagnet = null
                }
            }
            val onPurchaseTierCb = remember {
                { tier: com.iniquity.leantorrent.billing.ProTier ->
                    BillingManager.launchPurchaseFlow(this@MainActivity, tier.productId)
                }
            }
            val settingsActions = remember {
                SettingsActions(
                    onSelectDebugOverride = BillingManager::setDebugOverride,
                    onSaveOutgoingInterfaces = TorrentEngine::updateOutgoingInterfaces,
                    onSaveVpnOnly = TorrentEngine::updateVpnOnly,
                    onSaveWifiOnly = TorrentEngine::updateWifiOnly,
                    onSaveBatteryThreshold = TorrentEngine::updatePauseBelowBatteryPercent,
                    onSaveGlobalRateLimits = TorrentEngine::updateGlobalRateLimits,
                    onSaveEncryptionMode = TorrentEngine::updateEncryptionMode,
                    onSaveDhtEnabled = TorrentEngine::updateDhtEnabled,
                    onSavePexEnabled = TorrentEngine::updatePexEnabled,
                    onSaveLsdEnabled = TorrentEngine::updateLsdEnabled,
                    onSaveAmoledTheme = TorrentEngine::updateAmoledTheme,
                    onSaveAutoFilterJunk = TorrentEngine::updateAutoFilterJunkFiles,
                    onSaveAutoSortCompleted = TorrentEngine::updateAutoSortCompleted,
                    onSaveAccentTheme = TorrentEngine::updateAccentTheme,
                    onSelectLauncherIcon = { option ->
                        TorrentEngine.updateLauncherIcon(option.id)
                        IconManager.applyLauncherIcon(this@MainActivity, option)
                    },
                    onPickSafFolder = { openSafTreeLauncher.launch(null) },
                    onClearSafFolder = { TorrentEngine.updateSafTreeUri(null) },
                    onToggleIpBlocklist = TorrentEngine::updateIpBlocklistEnabled,
                    onSaveIpBlocklistUrl = TorrentEngine::updateIpBlocklistUrl,
                    onFetchIpBlocklistUrl = TorrentEngine::fetchIpBlocklistFromUrl,
                    onToggleIpBlocklistAutoUpdateWeekly = TorrentEngine::updateIpBlocklistAutoUpdateWeekly,
                    onImportIpBlocklist = TorrentEngine::importIpBlocklist,
                    onClearIpBlocklist = TorrentEngine::clearIpBlocklist
                )
            }
            val onClearErrorCb = remember {
                {
                    TorrentEngine.clearError()
                    BillingManager.clearError()
                }
            }

            LeanTorrentTheme(
                amoled = isPro && settings.amoledTheme,
                accentTheme = activeAccent
            ) {
                LeanTorrentScreen(
                    torrents = torrents,
                    isAllPaused = isAllPaused,
                    settings = settings,
                    isPro = isPro,
                    isPatron = isPatron,
                    isVpnActive = isVpnActive,
                    tierPrices = tierPrices,
                    debugOverride = debugOverride,
                    guardPauseReason = guardPauseReason,
                    clipboardMagnet = clipboardMagnet,
                    lastError = lastError ?: billingError,
                    onTogglePauseAll = onTogglePauseAllCb,
                    onToggleTorrentPause = onToggleTorrentPauseCb,
                    onStopSeeding = TorrentEngine::stopSeeding,
                    onToggleSequential = TorrentEngine::toggleSequential,
                    onForceRecheck = TorrentEngine::forceRecheck,
                    onForceReannounce = TorrentEngine::forceReannounce,
                    onSetFilePriority = TorrentEngine::setFilePriority,
                    onSetRateLimits = TorrentEngine::setTorrentRateLimits,
                    onCopyMagnet = ::copyMagnetToClipboard,
                    onGetTorrentDetails = TorrentEngine::getTorrentDetails,
                    onOpenVideo = ::openVideoFile,
                    onRemoveTorrent = TorrentEngine::removeTorrent,
                    onAddMagnet = onAddMagnetCb,
                    onPickTorrentFile = onPickTorrentFileCb,
                    onImportTorrentUri = ::importTorrentUri,
                    onDismissClipboardMagnet = onDismissClipboardMagnetCb,
                    onPurchaseTier = onPurchaseTierCb,
                    isImportingBlocklist = isImportingBlocklist,
                    settingsActions = settingsActions,
                    onClearError = onClearErrorCb
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    private fun handleIncomingIntent(intent: Intent?) {
        if (intent?.action != Intent.ACTION_VIEW) return
        val data = intent.data ?: return
        intent.action = Intent.ACTION_MAIN
        intent.data = null
        when (data.scheme?.lowercase()) {
            "magnet" -> {
                TorrentForegroundService.start(this)
                TorrentEngine.addMagnet(data.toString())
            }
            "content", "file" -> importTorrentUri(data)
        }
    }

    private fun importTorrentUri(uri: Uri) {
        TorrentForegroundService.start(this)
        TorrentEngine.addTorrentFile(this, uri)
    }

    private fun sniffClipboardForMagnet() {
        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        if (!clipboard.hasPrimaryClip()) return
        val item = clipboard.primaryClip?.getItemAt(0) ?: return
        val text = item.coerceToText(this)?.toString()?.trim() ?: return
        if (text.startsWith("magnet:?", ignoreCase = true) && text != lastDismissedMagnet) {
            clipboardMagnet = text
        }
    }

    private fun copyMagnetToClipboard(magnetUri: String) {
        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        clipboard.setPrimaryClip(ClipData.newPlainText(getString(R.string.clipboard_label_magnet_uri), magnetUri))
        Toast.makeText(this, getString(R.string.toast_magnet_copied), Toast.LENGTH_SHORT).show()
    }

    private fun openVideoFile(path: String) {
        val file = File(path)
        if (!file.exists()) {
            Toast.makeText(this, getString(R.string.toast_video_not_ready), Toast.LENGTH_SHORT).show()
            return
        }
        val uri = runCatching {
            FileProvider.getUriForFile(this, "${packageName}.fileprovider", file)
        }.getOrElse {
            Toast.makeText(this, getString(R.string.toast_video_open_failed), Toast.LENGTH_SHORT).show()
            return
        }
        val ext = file.extension.lowercase()
        val mimeType = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "video/*"
        val viewIntent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, mimeType)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        runCatching {
            startActivity(viewIntent)
        }.onFailure {
            Toast.makeText(this, getString(R.string.toast_no_video_player), Toast.LENGTH_SHORT).show()
        }
    }

    private fun startServiceIfActiveTransfers() {
        val hasActive = TorrentEngine.torrents.value.any { !it.isPaused } &&
            !TorrentEngine.isAllPaused.value
        if (hasActive) {
            TorrentForegroundService.start(this)
        }
    }

    private fun requestNotificationPermissionAndStartService() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (granted) {
                startServiceIfActiveTransfers()
            } else {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        } else {
            startServiceIfActiveTransfers()
        }
    }
}
