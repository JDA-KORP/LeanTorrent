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
import com.iniquity.leantorrent.ui.theme.AccentTheme
import com.iniquity.leantorrent.ui.theme.LeanTorrentTheme
import java.io.File

class MainActivity : ComponentActivity() {

    private var clipboardMagnet by mutableStateOf<String?>(null)
    private var lastDismissedMagnet: String? = null

    private val openTorrentLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            TorrentForegroundService.start(this)
            TorrentEngine.addTorrentFile(this, uri)
        }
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
                Toast.makeText(this, "Unable to persist folder permission", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { _ ->
        TorrentForegroundService.start(this)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        TorrentEngine.initialize(applicationContext)
        BillingManager.initialize(applicationContext)
        requestNotificationPermissionAndStartService()
        handleIncomingIntent(intent)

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
            val lastError by TorrentEngine.lastError.collectAsStateWithLifecycle()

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
            val onStopSeedingCb = remember { { hash: String -> TorrentEngine.stopSeeding(hash) } }
            val onToggleSequentialCb = remember { { hash: String -> TorrentEngine.toggleSequential(hash) } }
            val onForceRecheckCb = remember { { hash: String -> TorrentEngine.forceRecheck(hash) } }
            val onForceReannounceCb = remember { { hash: String -> TorrentEngine.forceReannounce(hash) } }
            val onSetFilePriorityCb = remember {
                { hash: String, fileIndex: Int, enabled: Boolean ->
                    TorrentEngine.setFilePriority(hash, fileIndex, enabled)
                }
            }
            val onSetRateLimitsCb = remember {
                { hash: String, dl: Int, ul: Int ->
                    TorrentEngine.setTorrentRateLimits(hash, dl, ul)
                }
            }
            val onCopyMagnetCb = remember { { magnet: String -> copyMagnetToClipboard(magnet) } }
            val onOpenVideoCb = remember { { path: String -> openVideoFile(path) } }
            val onRemoveTorrentCb = remember {
                { hash: String, deleteFiles: Boolean -> TorrentEngine.removeTorrent(hash, deleteFiles) }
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
            val onImportTorrentUriCb = remember {
                { uri: Uri ->
                    TorrentForegroundService.start(this@MainActivity)
                    TorrentEngine.addTorrentFile(this@MainActivity, uri)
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
            val onSelectDebugOverrideCb = remember {
                { override: com.iniquity.leantorrent.billing.DebugTierOverride ->
                    BillingManager.setDebugOverride(override)
                }
            }
            val onSaveOutgoingInterfacesCb = remember { { ifaces: String -> TorrentEngine.updateOutgoingInterfaces(ifaces) } }
            val onSaveWifiOnlyCb = remember { { enabled: Boolean -> TorrentEngine.updateWifiOnly(enabled) } }
            val onSaveBatteryThresholdCb = remember { { percent: Int -> TorrentEngine.updatePauseBelowBatteryPercent(percent) } }
            val onSaveAmoledThemeCb = remember { { enabled: Boolean -> TorrentEngine.updateAmoledTheme(enabled) } }
            val onSaveAutoFilterJunkCb = remember { { enabled: Boolean -> TorrentEngine.updateAutoFilterJunkFiles(enabled) } }
            val onSaveAutoSortCompletedCb = remember { { enabled: Boolean -> TorrentEngine.updateAutoSortCompleted(enabled) } }
            val onSaveAccentThemeCb = remember { { id: String -> TorrentEngine.updateAccentTheme(id) } }
            val onSelectLauncherIconCb = remember {
                { option: LauncherIconOption ->
                    TorrentEngine.updateLauncherIcon(option.id)
                    IconManager.applyLauncherIcon(this@MainActivity, option)
                }
            }
            val onPickSafFolderCb = remember { { openSafTreeLauncher.launch(null) } }
            val onClearSafFolderCb = remember { { TorrentEngine.updateSafTreeUri(null) } }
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
                    tierPrices = tierPrices,
                    debugOverride = debugOverride,
                    guardPauseReason = guardPauseReason,
                    clipboardMagnet = clipboardMagnet,
                    lastError = lastError ?: billingError,
                    onTogglePauseAll = onTogglePauseAllCb,
                    onToggleTorrentPause = onToggleTorrentPauseCb,
                    onStopSeeding = onStopSeedingCb,
                    onToggleSequential = onToggleSequentialCb,
                    onForceRecheck = onForceRecheckCb,
                    onForceReannounce = onForceReannounceCb,
                    onSetFilePriority = onSetFilePriorityCb,
                    onSetRateLimits = onSetRateLimitsCb,
                    onCopyMagnet = onCopyMagnetCb,
                    onGetTorrentDetails = TorrentEngine::getTorrentDetails,
                    onOpenVideo = onOpenVideoCb,
                    onRemoveTorrent = onRemoveTorrentCb,
                    onAddMagnet = onAddMagnetCb,
                    onPickTorrentFile = onPickTorrentFileCb,
                    onImportTorrentUri = onImportTorrentUriCb,
                    onDismissClipboardMagnet = onDismissClipboardMagnetCb,
                    onPurchaseTier = onPurchaseTierCb,
                    onSelectDebugOverride = onSelectDebugOverrideCb,
                    onSaveOutgoingInterfaces = onSaveOutgoingInterfacesCb,
                    onSaveWifiOnly = onSaveWifiOnlyCb,
                    onSaveBatteryThreshold = onSaveBatteryThresholdCb,
                    onSaveAmoledTheme = onSaveAmoledThemeCb,
                    onSaveAutoFilterJunk = onSaveAutoFilterJunkCb,
                    onSaveAutoSortCompleted = onSaveAutoSortCompletedCb,
                    onSaveAccentTheme = onSaveAccentThemeCb,
                    onSelectLauncherIcon = onSelectLauncherIconCb,
                    onPickSafFolder = onPickSafFolderCb,
                    onClearSafFolder = onClearSafFolderCb,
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
        when (data.scheme?.lowercase()) {
            "magnet" -> {
                TorrentForegroundService.start(this)
                TorrentEngine.addMagnet(data.toString())
            }
            "content", "file" -> {
                TorrentForegroundService.start(this)
                TorrentEngine.addTorrentFile(this, data)
            }
        }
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
        clipboard.setPrimaryClip(ClipData.newPlainText("Magnet URI", magnetUri))
        Toast.makeText(this, "Magnet link copied", Toast.LENGTH_SHORT).show()
    }

    private fun openVideoFile(path: String) {
        val file = File(path)
        if (!file.exists()) {
            Toast.makeText(this, "Video file not ready yet", Toast.LENGTH_SHORT).show()
            return
        }
        val uri = FileProvider.getUriForFile(this, "${packageName}.fileprovider", file)
        val ext = file.extension.lowercase()
        val mimeType = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "video/*"
        val viewIntent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, mimeType)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        runCatching {
            startActivity(viewIntent)
        }.onFailure {
            Toast.makeText(this, "No video player found", Toast.LENGTH_SHORT).show()
        }
    }

    private fun requestNotificationPermissionAndStartService() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (granted) {
                TorrentForegroundService.start(this)
            } else {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        } else {
            TorrentForegroundService.start(this)
        }
    }
}
