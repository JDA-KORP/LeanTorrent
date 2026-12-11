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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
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
            }
            TorrentEngine.updateSafTreeUri(uri.toString())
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
                Lifecycle.Event.ON_RESUME -> sniffClipboardForMagnet()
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
            val tierPrices by BillingManager.tierPrices.collectAsStateWithLifecycle()
            val debugOverride by BillingManager.debugOverride.collectAsStateWithLifecycle()
            val billingError by BillingManager.billingError.collectAsStateWithLifecycle()
            val guardPauseReason by TorrentEngine.guardPauseReason.collectAsStateWithLifecycle()
            val lastError by TorrentEngine.lastError.collectAsStateWithLifecycle()

            val activeAccent = if (isPatron) {
                AccentTheme.fromId(settings.accentThemeId)
            } else {
                AccentTheme.EMERALD_CYAN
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
                    onTogglePauseAll = {
                        TorrentForegroundService.start(this)
                        TorrentEngine.togglePauseAll()
                    },
                    onToggleTorrentPause = { hash ->
                        TorrentForegroundService.start(this)
                        TorrentEngine.togglePause(hash)
                    },
                    onStopSeeding = { hash ->
                        TorrentEngine.stopSeeding(hash)
                    },
                    onToggleSequential = { hash ->
                        TorrentEngine.toggleSequential(hash)
                    },
                    onForceRecheck = { hash ->
                        TorrentEngine.forceRecheck(hash)
                    },
                    onForceReannounce = { hash ->
                        TorrentEngine.forceReannounce(hash)
                    },
                    onSetFilePriority = { hash, fileIndex, enabled ->
                        TorrentEngine.setFilePriority(hash, fileIndex, enabled)
                    },
                    onSetRateLimits = { hash, dl, ul ->
                        TorrentEngine.setTorrentRateLimits(hash, dl, ul)
                    },
                    onCopyMagnet = { magnet ->
                        copyMagnetToClipboard(magnet)
                    },
                    onGetTorrentDetails = { hash ->
                        TorrentEngine.getTorrentDetails(hash)
                    },
                    onOpenVideo = { path ->
                        openVideoFile(path)
                    },
                    onRemoveTorrent = { hash, deleteFiles ->
                        TorrentEngine.removeTorrent(hash, deleteFiles)
                    },
                    onAddMagnet = { magnet ->
                        TorrentForegroundService.start(this)
                        TorrentEngine.addMagnet(magnet)
                    },
                    onPickTorrentFile = {
                        openTorrentLauncher.launch(
                            arrayOf("application/x-bittorrent", "application/octet-stream")
                        )
                    },
                    onDismissClipboardMagnet = {
                        lastDismissedMagnet = clipboardMagnet
                        clipboardMagnet = null
                    },
                    onPurchaseTier = { tier ->
                        BillingManager.launchPurchaseFlow(this, tier.productId)
                    },
                    onSelectDebugOverride = { override ->
                        BillingManager.setDebugOverride(override)
                    },
                    onSaveOutgoingInterfaces = { ifaces ->
                        TorrentEngine.updateOutgoingInterfaces(ifaces)
                    },
                    onSaveWifiOnly = { enabled ->
                        TorrentEngine.updateWifiOnly(enabled)
                    },
                    onSaveBatteryThreshold = { percent ->
                        TorrentEngine.updatePauseBelowBatteryPercent(percent)
                    },
                    onSaveAmoledTheme = { enabled ->
                        TorrentEngine.updateAmoledTheme(enabled)
                    },
                    onSaveAutoFilterJunk = { enabled ->
                        TorrentEngine.updateAutoFilterJunkFiles(enabled)
                    },
                    onSaveAccentTheme = { id ->
                        TorrentEngine.updateAccentTheme(id)
                    },
                    onSelectLauncherIcon = { option ->
                        TorrentEngine.updateLauncherIcon(option.id)
                        IconManager.applyLauncherIcon(this, option)
                    },
                    onPickSafFolder = {
                        openSafTreeLauncher.launch(null)
                    },
                    onClearSafFolder = {
                        TorrentEngine.updateSafTreeUri(null)
                    },
                    onClearError = {
                        TorrentEngine.clearError()
                        BillingManager.clearError()
                    }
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
