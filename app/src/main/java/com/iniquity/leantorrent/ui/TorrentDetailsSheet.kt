package com.iniquity.leantorrent.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SlowMotionVideo
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.iniquity.leantorrent.engine.TorrentDetails
import com.iniquity.leantorrent.engine.TorrentFileItem
import com.iniquity.leantorrent.engine.TorrentNameResolver
import com.iniquity.leantorrent.engine.TorrentTrackerItem
import com.iniquity.leantorrent.engine.TorrentTransferState
import com.iniquity.leantorrent.ui.theme.LeanColors
import com.iniquity.leantorrent.util.formatBytes
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TorrentDetailsSheet(
    details: TorrentDetails,
    isPatron: Boolean,
    onDismiss: () -> Unit,
    onTogglePause: () -> Unit,
    onStopSeeding: () -> Unit,
    onToggleSequential: () -> Unit,
    onForceRecheck: () -> Unit,
    onForceReannounce: () -> Unit,
    onCopyMagnet: (String) -> Unit,
    onSetFilePriority: (Int, Boolean) -> Unit,
    onSetRateLimits: (Int, Int) -> Unit,
    onRequestPatronUpgrade: () -> Unit,
    onRemoveKeepFiles: () -> Unit,
    onRemoveDeleteFiles: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var selectedTab by remember { mutableIntStateOf(0) }
    var confirmDeleteFiles by remember { mutableStateOf(false) }
    var showRateLimitDialog by remember { mutableStateOf(false) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = details.name,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )

            val tabs = listOf("Overview", "Files (${details.files.size})", "Trackers (${details.trackers.size})")
            PrimaryTabRow(selectedTabIndex = selectedTab) {
                tabs.forEachIndexed { index, title ->
                    Tab(
                        selected = selectedTab == index,
                        onClick = { selectedTab = index },
                        text = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                    )
                }
            }

            when (selectedTab) {
                0 -> OverviewTab(
                    details = details,
                    isPatron = isPatron,
                    onTogglePause = onTogglePause,
                    onStopSeeding = onStopSeeding,
                    onToggleSequential = onToggleSequential,
                    onForceRecheck = onForceRecheck,
                    onCopyMagnet = onCopyMagnet,
                    onOpenRateLimits = {
                        if (isPatron) {
                            showRateLimitDialog = true
                        } else {
                            onRequestPatronUpgrade()
                        }
                    },
                    onRemoveKeepFiles = {
                        onRemoveKeepFiles()
                        onDismiss()
                    },
                    onRequestDeleteFiles = { confirmDeleteFiles = true }
                )
                1 -> FilesTab(
                    files = details.files,
                    onSetFilePriority = onSetFilePriority
                )
                2 -> TrackersTab(
                    trackers = details.trackers,
                    onForceReannounce = onForceReannounce
                )
            }
        }
    }

    if (confirmDeleteFiles) {
        AlertDialog(
            onDismissRequest = { confirmDeleteFiles = false },
            containerColor = MaterialTheme.colorScheme.surface,
            title = { Text("Delete Torrent & Files?") },
            text = {
                Text("This removes \"${details.name}\" and permanently deletes its downloaded files from storage.")
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmDeleteFiles = false
                        onRemoveDeleteFiles()
                        onDismiss()
                    }
                ) {
                    Text("Delete Files", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmDeleteFiles = false }) {
                    Text("Cancel")
                }
            }
        )
    }

    if (showRateLimitDialog) {
        RateLimitsDialog(
            initialDownloadKBps = details.downloadLimitKBps,
            initialUploadKBps = details.uploadLimitKBps,
            onDismiss = { showRateLimitDialog = false },
            onSave = { dl, ul ->
                onSetRateLimits(dl, ul)
                showRateLimitDialog = false
            }
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun OverviewTab(
    details: TorrentDetails,
    isPatron: Boolean,
    onTogglePause: () -> Unit,
    onStopSeeding: () -> Unit,
    onToggleSequential: () -> Unit,
    onForceRecheck: () -> Unit,
    onCopyMagnet: (String) -> Unit,
    onOpenRateLimits: () -> Unit,
    onRemoveKeepFiles: () -> Unit,
    onRequestDeleteFiles: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = 460.dp)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            StatChip("Seeds", "${details.connectedSeeds} / ${details.swarmSeeds}")
            StatChip("Peers", "${details.connectedPeers} / ${details.swarmPeers}")
            StatChip("Ratio", String.format(Locale.US, "%.2f", details.shareRatio))
            StatChip(
                "Down / Up",
                "${formatBytes(details.totalDownloadedBytes)} / ${formatBytes(details.totalUploadedBytes)}"
            )
        }

        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(10.dp),
            color = MaterialTheme.colorScheme.surfaceVariant,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
        ) {
            Column(
                modifier = Modifier.padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = "Save Path",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = details.savePath,
                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace)
                )
            }
        }

        HorizontalDivider(color = MaterialTheme.colorScheme.outline)

        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedButton(onClick = onTogglePause) {
                Icon(
                    imageVector = if (details.isPaused) Icons.Default.PlayArrow else Icons.Default.Pause,
                    contentDescription = null
                )
                Spacer(Modifier.width(6.dp))
                Text(if (details.isPaused) "Resume" else "Pause")
            }

            if (details.state == TorrentTransferState.SEEDING) {
                OutlinedButton(onClick = onStopSeeding) {
                    Icon(Icons.Default.Stop, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text("Stop Seeding")
                }
            }

            FilterChip(
                selected = details.isSequential,
                onClick = onToggleSequential,
                label = { Text("Stream Mode") },
                leadingIcon = {
                    Icon(Icons.Default.SlowMotionVideo, contentDescription = null)
                }
            )

            OutlinedButton(onClick = onForceRecheck) {
                Icon(Icons.Default.Sync, contentDescription = null)
                Spacer(Modifier.width(6.dp))
                Text("Force Recheck")
            }

            details.magnetUri?.takeIf { it.isNotBlank() }?.let { magnet ->
                OutlinedButton(onClick = { onCopyMagnet(magnet) }) {
                    Icon(Icons.Default.ContentCopy, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text("Copy Magnet")
                }
            }
        }

        Surface(
            onClick = onOpenRateLimits,
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(10.dp),
            color = MaterialTheme.colorScheme.surfaceVariant,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Speed,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary
                    )
                    Column {
                        Text(
                            text = if (isPatron) "Speed Limits" else "Speed Limits (Patron)",
                            style = MaterialTheme.typography.labelLarge
                        )
                        val dlText = if (details.downloadLimitKBps > 0) "${details.downloadLimitKBps} KB/s" else "Unlimited"
                        val ulText = if (details.uploadLimitKBps > 0) "${details.uploadLimitKBps} KB/s" else "Unlimited"
                        Text(
                            text = "DL: $dlText · UL: $ulText",
                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                if (!isPatron) {
                    Surface(
                        shape = RoundedCornerShape(4.dp),
                        color = LeanColors.AmberAccent.copy(alpha = 0.14f),
                        border = BorderStroke(1.dp, LeanColors.AmberAccent.copy(alpha = 0.45f))
                    ) {
                        Text(
                            text = "PATRON",
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.Bold
                            ),
                            color = LeanColors.AmberAccent
                        )
                    }
                }
            }
        }

        HorizontalDivider(color = MaterialTheme.colorScheme.outline)

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedButton(
                onClick = onRemoveKeepFiles,
                modifier = Modifier.weight(1f)
            ) {
                Icon(Icons.Default.Delete, contentDescription = null)
                Spacer(Modifier.width(4.dp))
                Text("Remove (Keep)", maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            OutlinedButton(
                onClick = onRequestDeleteFiles,
                modifier = Modifier.weight(1f),
                colors = ButtonDefaults.outlinedButtonColors(
                    contentColor = MaterialTheme.colorScheme.error
                )
            ) {
                Icon(Icons.Default.DeleteForever, contentDescription = null)
                Spacer(Modifier.width(4.dp))
                Text("Delete Files", maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun StatChip(label: String, value: String) {
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
    ) {
        Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = value,
                style = MaterialTheme.typography.labelLarge.copy(fontFamily = FontFamily.Monospace),
                fontWeight = FontWeight.SemiBold
            )
        }
    }
}

@Composable
private fun FilesTab(
    files: List<TorrentFileItem>,
    onSetFilePriority: (Int, Boolean) -> Unit
) {
    if (files.isEmpty()) {
        Text(
            text = "Waiting for torrent metadata...",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(vertical = 24.dp)
        )
        return
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = 420.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        items(files, key = { it.index }) { file ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Checkbox(
                    checked = file.isEnabled,
                    onCheckedChange = { checked ->
                        onSetFilePriority(file.index, checked)
                    }
                )
                Column(modifier = Modifier.weight(1f)) {
                    val (leafName, subfolderPath) = TorrentNameResolver.splitFilePath(file.path)
                    Text(
                        text = leafName,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (subfolderPath != null) {
                        Text(
                            text = subfolderPath,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Text(
                        text = "${formatBytes(file.downloadedBytes)} / ${formatBytes(file.sizeBytes)} · ${(file.progress * 100).toInt()}%",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(4.dp))
                    LinearProgressIndicator(
                        progress = { file.progress },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(4.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun TrackersTab(
    trackers: List<TorrentTrackerItem>,
    onForceReannounce: () -> Unit
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        OutlinedButton(
            onClick = onForceReannounce,
            modifier = Modifier.fillMaxWidth()
        ) {
            Icon(Icons.Default.Refresh, contentDescription = null)
            Spacer(Modifier.width(6.dp))
            Text("Re-announce")
        }

        if (trackers.isEmpty()) {
            Text(
                text = "No trackers configured (using DHT / PEX / LSD).",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(vertical = 16.dp)
            )
        } else {
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 360.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                itemsIndexed(
                    trackers,
                    key = { index, tracker -> "$index:${tracker.tier}:${tracker.url}" }
                ) { _, tracker ->
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(8.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                    ) {
                        Column(
                            modifier = Modifier.padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Text(
                                text = tracker.url,
                                style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "Tier ${tracker.tier} · ${tracker.status}",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (tracker.isWorking) {
                                    LeanColors.EmeraldAccent
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RateLimitsDialog(
    initialDownloadKBps: Int,
    initialUploadKBps: Int,
    onDismiss: () -> Unit,
    onSave: (Int, Int) -> Unit
) {
    var dlInput by remember(initialDownloadKBps) {
        mutableStateOf(if (initialDownloadKBps > 0) initialDownloadKBps.toString() else "")
    }
    var ulInput by remember(initialUploadKBps) {
        mutableStateOf(if (initialUploadKBps > 0) initialUploadKBps.toString() else "")
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
        title = { Text("Per-Torrent Speed Limits") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "Set 0 or leave blank for Unlimited.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = dlInput,
                    onValueChange = { dlInput = it.filter { ch -> ch.isDigit() } },
                    label = { Text("Max Download (KB/s)") },
                    placeholder = { Text("0 (Unlimited)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = ulInput,
                    onValueChange = { ulInput = it.filter { ch -> ch.isDigit() } },
                    label = { Text("Max Upload (KB/s)") },
                    placeholder = { Text("0 (Unlimited)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val dl = dlInput.toIntOrNull()?.coerceAtLeast(0) ?: 0
                    val ul = ulInput.toIntOrNull()?.coerceAtLeast(0) ?: 0
                    onSave(dl, ul)
                }
            ) {
                Text("Apply")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}
