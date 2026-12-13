package com.iniquity.leantorrent.ui

import android.net.Uri
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.PostAdd
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SlowMotionVideo
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.iniquity.leantorrent.R
import com.iniquity.leantorrent.billing.DebugTierOverride
import com.iniquity.leantorrent.billing.ProTier
import com.iniquity.leantorrent.engine.EngineSettings
import com.iniquity.leantorrent.engine.TorrentDetails
import com.iniquity.leantorrent.engine.TorrentStatusItem
import com.iniquity.leantorrent.engine.TorrentTransferState
import com.iniquity.leantorrent.ui.components.BadgePill
import com.iniquity.leantorrent.ui.components.LeanTorrentEmblem
import com.iniquity.leantorrent.ui.components.LeanTorrentHeaderBrand
import com.iniquity.leantorrent.ui.components.StatusPill
import java.io.File
import com.iniquity.leantorrent.ui.theme.LeanColors
import com.iniquity.leantorrent.util.formatBytes
import com.iniquity.leantorrent.util.formatEta
import com.iniquity.leantorrent.util.formatSpeed
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LeanTorrentScreen(
    torrents: List<TorrentStatusItem>,
    isAllPaused: Boolean,
    settings: EngineSettings,
    isPro: Boolean,
    isPatron: Boolean,
    isVpnActive: Boolean,
    tierPrices: Map<String, String>,
    debugOverride: DebugTierOverride,
    guardPauseReason: String?,
    clipboardMagnet: String?,
    lastError: String?,
    onTogglePauseAll: () -> Unit,
    onToggleTorrentPause: (String) -> Unit,
    onStopSeeding: (String) -> Unit,
    onToggleSequential: (String) -> Unit,
    onForceRecheck: (String) -> Unit,
    onForceReannounce: (String) -> Unit,
    onSetFilePriority: (String, Int, Boolean) -> Unit,
    onSetRateLimits: (String, Int, Int) -> Unit,
    onCopyMagnet: (String) -> Unit,
    onGetTorrentDetails: suspend (String) -> TorrentDetails?,
    onOpenVideo: (String) -> Unit,
    onRemoveTorrent: (String, Boolean) -> Unit,
    onAddMagnet: (String) -> Unit,
    onPickTorrentFile: () -> Unit,
    onImportTorrentUri: (Uri) -> Unit,
    onDismissClipboardMagnet: () -> Unit,
    onPurchaseTier: (ProTier) -> Unit,
    isImportingBlocklist: Boolean,
    settingsActions: SettingsActions,
    onClearError: () -> Unit
) {
    var showAddDialog by rememberSaveable { mutableStateOf(false) }
    var showCreateTorrentSheet by rememberSaveable { mutableStateOf(false) }
    var showSettingsDialog by rememberSaveable { mutableStateOf(false) }
    var showUpgradeDialog by rememberSaveable { mutableStateOf(false) }
    var selectedMainTab by rememberSaveable { mutableIntStateOf(0) }
    var selectedTorrentHash by rememberSaveable { mutableStateOf<String?>(null) }
    val sheetScope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(lastError) {
        if (!lastError.isNullOrBlank()) {
            snackbarHostState.showSnackbar(lastError)
            onClearError()
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                    titleContentColor = MaterialTheme.colorScheme.onBackground
                ),
                title = {
                    LeanTorrentHeaderBrand(
                        isPro = isPro,
                        isPatron = isPatron,
                        onBadgeClick = { showUpgradeDialog = true }
                    )
                },
                actions = {
                    IconButton(
                        onClick = {
                            if (isPatron) {
                                showCreateTorrentSheet = true
                            } else {
                                showUpgradeDialog = true
                            }
                        }
                    ) {
                        Icon(
                            imageVector = Icons.Default.PostAdd,
                            contentDescription = stringResource(R.string.cd_create_torrent),
                            tint = if (isPatron) MaterialTheme.colorScheme.primary else LeanColors.AmberAccent
                        )
                    }
                    IconButton(onClick = { showSettingsDialog = true }) {
                        Icon(
                            imageVector = Icons.Default.Settings,
                            contentDescription = stringResource(R.string.cd_settings),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            )
        },
        floatingActionButton = {
            FloatingActionButton(
                onClick = { showAddDialog = true },
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary
            ) {
                Icon(Icons.Default.Add, contentDescription = stringResource(R.string.cd_add_torrent))
            }
        },
        snackbarHost = { SnackbarHost(snackbarHostState) }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            val totalDown = remember(torrents) { torrents.sumOf { it.downloadRateBytes.toLong() } }
            val totalUp = remember(torrents) { torrents.sumOf { it.uploadRateBytes.toLong() } }

            GlobalTelemetryStrip(
                totalDownBytes = totalDown,
                totalUpBytes = totalUp,
                outgoingInterfaces = settings.outgoingInterfaces,
                vpnOnly = settings.vpnOnly,
                isVpnActive = isVpnActive,
                isAllPaused = isAllPaused,
                onTogglePauseAll = onTogglePauseAll
            )

            HorizontalDivider(color = MaterialTheme.colorScheme.outline)

            val context = LocalContext.current
            PrimaryTabRow(
                selectedTabIndex = selectedMainTab,
                containerColor = MaterialTheme.colorScheme.background
            ) {
                Tab(
                    selected = selectedMainTab == 0,
                    onClick = { selectedMainTab = 0 },
                    text = {
                        Text(
                            text = stringResource(R.string.tab_transfers),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                )
                Tab(
                    selected = selectedMainTab == 1,
                    onClick = { selectedMainTab = 1 },
                    text = {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = stringResource(R.string.tab_files),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            if (!isPro) {
                                BadgePill(label = stringResource(R.string.badge_pro))
                            }
                        }
                    }
                )
            }

            if (selectedMainTab == 1) {
                FileManagerScreen(
                    isPro = isPro,
                    defaultSavePath = settings.defaultSavePath,
                    safTreeUri = settings.safTreeUri,
                    onImportTorrentItem = { item ->
                        val uri = when {
                            item.localPath != null -> Uri.fromFile(File(item.localPath))
                            item.safUri != null -> Uri.parse(item.safUri)
                            else -> null
                        }
                        if (uri != null) {
                            onImportTorrentUri(uri)
                            sheetScope.launch {
                                snackbarHostState.showSnackbar(
                                    context.getString(R.string.snackbar_imported_torrent, item.name)
                                )
                            }
                        }
                    },
                    onUpgradeToPro = { showUpgradeDialog = true },
                    onShowMessage = { msg ->
                        sheetScope.launch { snackbarHostState.showSnackbar(msg) }
                    }
                )
            } else {
                AnimatedVisibility(visible = guardPauseReason != null) {
                    guardPauseReason?.let { reason ->
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 6.dp),
                            shape = RoundedCornerShape(8.dp),
                            color = LeanColors.AmberAccent.copy(alpha = 0.14f),
                            border = BorderStroke(1.dp, LeanColors.AmberAccent.copy(alpha = 0.4f))
                        ) {
                            Text(
                                text = reason,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                style = MaterialTheme.typography.labelLarge,
                                color = LeanColors.AmberAccent
                            )
                        }
                    }
                }

                AnimatedVisibility(visible = clipboardMagnet != null) {
                    clipboardMagnet?.let { magnet ->
                        ClipboardMagnetBanner(
                            magnetUri = magnet,
                            onAdd = {
                                onAddMagnet(magnet)
                                onDismissClipboardMagnet()
                            },
                            onDismiss = onDismissClipboardMagnet
                        )
                    }
                }

                if (torrents.isEmpty()) {
                    BrandedEmptyState(
                        onPasteMagnetClick = { showAddDialog = true },
                        onPickTorrentFile = onPickTorrentFile
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        items(torrents, key = { it.infoHash }) { item ->
                            TorrentCard(
                                item = item,
                                onOpenDetails = { selectedTorrentHash = item.infoHash },
                                onTogglePause = { onToggleTorrentPause(item.infoHash) },
                                onToggleSequential = { onToggleSequential(item.infoHash) },
                                onOpenVideo = onOpenVideo
                            )
                        }
                    }
                }
            }
        }
    }

    if (showAddDialog) {
        AddTorrentDialog(
            onDismiss = { showAddDialog = false },
            onAddMagnet = { uri ->
                onAddMagnet(uri)
                showAddDialog = false
            },
            onPickTorrentFile = {
                showAddDialog = false
                onPickTorrentFile()
            }
        )
    }

    if (showSettingsDialog) {
        SettingsDialog(
            settings = settings,
            isPro = isPro,
            isPatron = isPatron,
            isVpnActive = isVpnActive,
            debugOverride = debugOverride,
            isImportingBlocklist = isImportingBlocklist,
            actions = settingsActions,
            onDismiss = { showSettingsDialog = false },
            onUpgradeToPro = { showUpgradeDialog = true }
        )
    }

    LaunchedEffect(isPatron) {
        if (!isPatron) {
            showCreateTorrentSheet = false
        }
    }

    if (showCreateTorrentSheet && isPatron) {
        CreateTorrentSheet(
            defaultSavePath = settings.defaultSavePath,
            onStartSeeding = onImportTorrentUri,
            onDismiss = { showCreateTorrentSheet = false }
        )
    }

    if (showUpgradeDialog) {
        ProUpgradeDialog(
            tierPrices = tierPrices,
            isPro = isPro,
            isPatron = isPatron,
            onDismiss = { showUpgradeDialog = false },
            onSelectTier = onPurchaseTier
        )
    }

    selectedTorrentHash?.let { hash ->
        val lifecycleOwner = LocalLifecycleOwner.current
        var manualRefreshNonce by remember(hash) { mutableIntStateOf(0) }
        var loadedOnce by remember(hash) { mutableStateOf(false) }
        var details by remember(hash) { mutableStateOf<TorrentDetails?>(null) }
        LaunchedEffect(hash, lifecycleOwner, manualRefreshNonce) {
            lifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                while (isActive) {
                    details = onGetTorrentDetails(hash)
                    loadedOnce = true
                    delay(1000L)
                }
            }
        }
        LaunchedEffect(hash, loadedOnce, details) {
            if (loadedOnce && details == null) {
                selectedTorrentHash = null
            }
        }
        details?.let { currentDetails ->
            val triggerRefresh: () -> Unit = { manualRefreshNonce++ }
            TorrentDetailsSheet(
                details = currentDetails,
                isPatron = isPatron,
                onDismiss = { selectedTorrentHash = null },
                onTogglePause = {
                    onToggleTorrentPause(hash)
                    triggerRefresh()
                },
                onStopSeeding = {
                    onStopSeeding(hash)
                    triggerRefresh()
                },
                onToggleSequential = {
                    onToggleSequential(hash)
                    triggerRefresh()
                },
                onForceRecheck = {
                    onForceRecheck(hash)
                    triggerRefresh()
                },
                onForceReannounce = {
                    onForceReannounce(hash)
                    triggerRefresh()
                },
                onCopyMagnet = onCopyMagnet,
                onSetFilePriority = { fileIdx, enabled ->
                    onSetFilePriority(hash, fileIdx, enabled)
                    triggerRefresh()
                },
                onSetRateLimits = { dl, ul ->
                    onSetRateLimits(hash, dl, ul)
                    triggerRefresh()
                },
                onRequestPatronUpgrade = { showUpgradeDialog = true },
                onRemoveKeepFiles = { onRemoveTorrent(hash, false) },
                onRemoveDeleteFiles = { onRemoveTorrent(hash, true) }
            )
        }
    }
}

@Composable
private fun GlobalTelemetryStrip(
    totalDownBytes: Long,
    totalUpBytes: Long,
    outgoingInterfaces: String,
    vpnOnly: Boolean,
    isVpnActive: Boolean,
    isAllPaused: Boolean,
    onTogglePauseAll: () -> Unit
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = "↓ ${formatSpeed(totalDownBytes)}",
                    style = MaterialTheme.typography.labelMedium.copy(
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.SemiBold
                    ),
                    color = LeanColors.EmeraldAccent
                )
                Text(
                    text = "↑ ${formatSpeed(totalUpBytes)}",
                    style = MaterialTheme.typography.labelMedium.copy(
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.SemiBold
                    ),
                    color = LeanColors.CyanAccent
                )
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                val vpnLabel = when {
                    vpnOnly && isVpnActive -> stringResource(R.string.vpn_status_active)
                    vpnOnly && !isVpnActive -> stringResource(R.string.vpn_status_down)
                    outgoingInterfaces.isNotBlank() && isVpnActive -> stringResource(R.string.vpn_status_interface, outgoingInterfaces)
                    outgoingInterfaces.isNotBlank() -> stringResource(R.string.vpn_status_interface_down, outgoingInterfaces)
                    else -> stringResource(R.string.vpn_status_unbound)
                }
                val vpnColor = when {
                    (vpnOnly || outgoingInterfaces.isNotBlank()) && isVpnActive -> LeanColors.EmeraldAccent
                    vpnOnly -> LeanColors.CrimsonAccent
                    else -> LeanColors.AmberAccent
                }
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = vpnColor.copy(alpha = 0.14f),
                    border = BorderStroke(1.dp, vpnColor.copy(alpha = 0.4f))
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Security,
                            contentDescription = null,
                            tint = vpnColor,
                            modifier = Modifier.size(12.dp)
                        )
                        Text(
                            text = vpnLabel,
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.Medium
                            ),
                            color = vpnColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                IconButton(
                    onClick = onTogglePauseAll,
                    modifier = Modifier.size(32.dp)
                ) {
                    Icon(
                        imageVector = if (isAllPaused) Icons.Default.PlayArrow else Icons.Default.Pause,
                        contentDescription = stringResource(if (isAllPaused) R.string.cd_resume_all else R.string.cd_pause_all),
                        tint = if (isAllPaused) LeanColors.EmeraldAccent else MaterialTheme.colorScheme.onSurface
                    )
                }
            }
        }
    }
}

@Composable
private fun BrandedEmptyState(
    onPasteMagnetClick: () -> Unit,
    onPickTorrentFile: () -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        contentAlignment = Alignment.Center
    ) {
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                LeanTorrentEmblem(size = 56.dp)
                Text(
                    text = stringResource(R.string.empty_state_title),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = stringResource(R.string.empty_state_subtitle),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(4.dp))
                Button(
                    onClick = onPasteMagnetClick,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Icon(Icons.Default.ContentPaste, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.action_paste_magnet))
                }
                OutlinedButton(
                    onClick = onPickTorrentFile,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                ) {
                    Icon(Icons.Default.FolderOpen, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.action_open_torrent_file))
                }
            }
        }
    }
}

@Composable
private fun ClipboardMagnetBanner(
    magnetUri: String,
    onAdd: () -> Unit,
    onDismiss: () -> Unit
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        shape = RoundedCornerShape(10.dp),
        color = LeanColors.TealAccent.copy(alpha = 0.12f),
        border = BorderStroke(1.dp, LeanColors.TealAccent.copy(alpha = 0.4f))
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Default.ContentPaste,
                contentDescription = null,
                tint = LeanColors.TealAccent
            )
            Spacer(Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.clipboard_magnet_detected),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = magnetUri,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_dismiss))
            }
            TextButton(onClick = onAdd) {
                Text(stringResource(R.string.action_add))
            }
        }
    }
}

@Composable
private fun TorrentCard(
    item: TorrentStatusItem,
    onOpenDetails: () -> Unit,
    onTogglePause: () -> Unit,
    onToggleSequential: () -> Unit,
    onOpenVideo: (String) -> Unit
) {
    val (stateLabel, stateColor) = when (item.state) {
        TorrentTransferState.DOWNLOADING -> stringResource(R.string.torrent_state_downloading) to LeanColors.EmeraldAccent
        TorrentTransferState.SEEDING -> stringResource(R.string.torrent_state_seeding) to LeanColors.TealAccent
        TorrentTransferState.CHECKING -> stringResource(R.string.torrent_state_checking) to LeanColors.AmberAccent
        TorrentTransferState.METADATA -> stringResource(R.string.torrent_state_metadata) to LeanColors.CyanAccent
        TorrentTransferState.PAUSED -> stringResource(R.string.torrent_state_paused) to LeanColors.SlateMuted
        TorrentTransferState.ERROR -> stringResource(R.string.torrent_state_error) to LeanColors.CrimsonAccent
        TorrentTransferState.QUEUED -> stringResource(R.string.torrent_state_queued) to LeanColors.SlateMuted
    }

    Surface(
        onClick = onOpenDetails,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    StatusPill(label = stateLabel, color = stateColor)
                    if (item.isSequential) {
                        StatusPill(label = stringResource(R.string.badge_stream), color = LeanColors.CyanAccent)
                    }
                }
                Text(
                    text = "${(item.progress * 100).toInt()}% • ${formatBytes(item.totalDoneBytes)} / ${formatBytes(item.totalWantedBytes)}",
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = item.name,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                IconButton(onClick = onTogglePause) {
                    Icon(
                        imageVector = if (item.isPaused) Icons.Default.PlayArrow else Icons.Default.Pause,
                        contentDescription = stringResource(if (item.isPaused) R.string.action_resume else R.string.action_pause),
                        tint = if (item.isPaused) LeanColors.EmeraldAccent else MaterialTheme.colorScheme.onSurface
                    )
                }
                item.playableVideoPath?.let { videoPath ->
                    IconButton(onClick = { onOpenVideo(videoPath) }) {
                        Icon(
                            imageVector = Icons.Default.PlayCircle,
                            contentDescription = stringResource(R.string.cd_open_play_video),
                            tint = LeanColors.CyanAccent
                        )
                    }
                } ?: IconButton(onClick = onToggleSequential) {
                    Icon(
                        imageVector = Icons.Default.SlowMotionVideo,
                        contentDescription = stringResource(R.string.cd_toggle_stream_mode),
                        tint = if (item.isSequential) LeanColors.CyanAccent else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                IconButton(onClick = onOpenDetails) {
                    Icon(
                        imageVector = Icons.Default.MoreVert,
                        contentDescription = stringResource(R.string.cd_torrent_details),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            GradientProgressBar(
                progress = item.progress,
                accentColor = stateColor
            )

            val remaining = (item.totalWantedBytes - item.totalDoneBytes).coerceAtLeast(0L)
            val eta = if (item.state == TorrentTransferState.DOWNLOADING) {
                formatEta(remaining, item.downloadRateBytes)
            } else {
                "--"
            }
            val peersText = pluralStringResource(R.plurals.torrent_peers_count, item.numPeers, item.numPeers)
            Text(
                text = stringResource(
                    R.string.torrent_card_telemetry,
                    formatSpeed(item.downloadRateBytes),
                    formatSpeed(item.uploadRateBytes),
                    peersText,
                    eta
                ),
                style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun GradientProgressBar(
    progress: Float,
    accentColor: Color
) {
    val clamped = progress.coerceIn(0f, 1f)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(6.dp)
            .clip(RoundedCornerShape(3.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
    ) {
        if (clamped > 0f) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(clamped)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(3.dp))
                    .background(
                        Brush.horizontalGradient(
                            colors = listOf(accentColor, LeanColors.CyanAccent)
                        )
                    )
            )
        }
    }
}

@Composable
private fun AddTorrentDialog(
    onDismiss: () -> Unit,
    onAddMagnet: (String) -> Unit,
    onPickTorrentFile: () -> Unit
) {
    var magnetText by rememberSaveable { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
        title = { Text(stringResource(R.string.add_torrent_dialog_title)) },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                OutlinedTextField(
                    value = magnetText,
                    onValueChange = { magnetText = it },
                    label = { Text(stringResource(R.string.add_torrent_magnet_label)) },
                    placeholder = { Text(stringResource(R.string.add_torrent_magnet_placeholder)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedButton(
                    onClick = onPickTorrentFile,
                    modifier = Modifier.fillMaxWidth(),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                ) {
                    Icon(Icons.Default.FolderOpen, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.add_torrent_choose_file))
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onAddMagnet(magnetText) },
                enabled = magnetText.trim().startsWith("magnet:?", ignoreCase = true)
            ) {
                Text(stringResource(R.string.add_torrent_confirm_magnet))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_cancel))
            }
        }
    )
}
