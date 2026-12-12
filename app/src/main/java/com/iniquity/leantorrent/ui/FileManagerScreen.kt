package com.iniquity.leantorrent.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.material.icons.automirrored.filled.DriveFileMove
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DriveFileRenameOutline
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.iniquity.leantorrent.engine.TorrentCategory
import com.iniquity.leantorrent.engine.TorrentEngine
import com.iniquity.leantorrent.files.FileFilterTab
import com.iniquity.leantorrent.files.FileScannerRepository
import com.iniquity.leantorrent.files.ScannedFileItem
import com.iniquity.leantorrent.ui.components.BadgePill
import com.iniquity.leantorrent.ui.theme.LeanColors
import com.iniquity.leantorrent.util.formatBytes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Date

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
fun FileManagerScreen(
    isPro: Boolean,
    defaultSavePath: String,
    safTreeUri: String?,
    onImportTorrentItem: (ScannedFileItem) -> Unit,
    onUpgradeToPro: () -> Unit,
    onShowMessage: (String) -> Unit
) {
    if (!isPro) {
        LockedFileManagerPreview(onUpgradeToPro = onUpgradeToPro)
        return
    }

    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var items by remember { mutableStateOf<List<ScannedFileItem>>(emptyList()) }
    var isScanning by remember { mutableStateOf(false) }
    var selectedFilter by remember { mutableStateOf(FileFilterTab.ALL) }
    var selectedIds by remember { mutableStateOf<Set<String>>(emptySet()) }

    var renameTarget by remember { mutableStateOf<ScannedFileItem?>(null) }
    var moveTargets by remember { mutableStateOf<List<ScannedFileItem>?>(null) }
    var deleteTargets by remember { mutableStateOf<List<ScannedFileItem>?>(null) }
    var infoTarget by remember { mutableStateOf<ScannedFileItem?>(null) }
    var scanJob by remember { mutableStateOf<Job?>(null) }

    fun refreshScan() {
        scanJob?.cancel()
        scanJob = scope.launch {
            isScanning = true
            try {
                val scanned = FileScannerRepository.scan(context, defaultSavePath, safTreeUri)
                items = scanned
                selectedIds = selectedIds.intersect(scanned.map { it.id }.toSet())
            } finally {
                isScanning = false
            }
        }
    }

    LaunchedEffect(defaultSavePath, safTreeUri) {
        refreshScan()
    }

    val filteredItems = remember(items, selectedFilter) {
        when (selectedFilter) {
            FileFilterTab.ALL -> items
            FileFilterTab.TORRENTS -> items.filter { it.isTorrentFile }
            FileFilterTab.COMPLETED -> items.filter { !it.isTorrentFile }
        }
    }

    val importedTorrents = remember(items) {
        items.filter { it.isTorrentFile && it.isImportedTorrent }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        FlowRow(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            FileFilterTab.entries.forEach { tab ->
                FilterChip(
                    selected = selectedFilter == tab,
                    onClick = { selectedFilter = tab },
                    label = { Text(tab.label) }
                )
            }
            IconButton(onClick = { refreshScan() }) {
                Icon(
                    imageVector = Icons.Default.Refresh,
                    contentDescription = "Rescan files",
                    tint = MaterialTheme.colorScheme.primary
                )
            }
        }

        if (selectedFilter == FileFilterTab.TORRENTS && importedTorrents.isNotEmpty()) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 4.dp),
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.surfaceVariant,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "${importedTorrents.size} imported .torrent(s)",
                        style = MaterialTheme.typography.labelLarge
                    )
                    OutlinedButton(onClick = { deleteTargets = importedTorrents }) {
                        Icon(Icons.Default.CleaningServices, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Clean Up")
                    }
                }
            }
        }

        if (selectedIds.isNotEmpty()) {
            val batch = remember(items, selectedIds) { items.filter { it.id in selectedIds } }
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 4.dp),
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.25f),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f))
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "${batch.size} selected",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        IconButton(onClick = { moveTargets = batch }) {
                            Icon(Icons.AutoMirrored.Filled.DriveFileMove, contentDescription = "Move selected")
                        }
                        IconButton(onClick = { deleteTargets = batch }) {
                            Icon(
                                Icons.Default.Delete,
                                contentDescription = "Delete selected",
                                tint = MaterialTheme.colorScheme.error
                            )
                        }
                        IconButton(onClick = { selectedIds = emptySet() }) {
                            Icon(Icons.Default.Close, contentDescription = "Clear selection")
                        }
                    }
                }
            }
        }

        PullToRefreshBox(
            isRefreshing = isScanning,
            onRefresh = { refreshScan() },
            modifier = Modifier.fillMaxSize()
        ) {
            if (filteredItems.isEmpty() && !isScanning) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.padding(24.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.FolderOpen,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(40.dp)
                        )
                        Text(
                            text = "No matching files found",
                            style = MaterialTheme.typography.titleMedium
                        )
                        Text(
                            text = "Pull down to rescan app storage and SAF folder.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(filteredItems, key = { it.id }) { item ->
                        val isSelected = item.id in selectedIds
                        ScannedFileRow(
                            item = item,
                            selectionMode = selectedIds.isNotEmpty(),
                            isSelected = isSelected,
                            onToggleSelect = {
                                selectedIds = if (isSelected) selectedIds - item.id else selectedIds + item.id
                            },
                            onImport = {
                                onImportTorrentItem(item)
                                FileScannerRepository.markTorrentImported(item)
                                refreshScan()
                            },
                            onOpen = {
                                val intent = FileScannerRepository.buildOpenIntent(context, item)
                                if (intent != null) {
                                    runCatching { context.startActivity(intent) }
                                        .onFailure { onShowMessage("No app installed to open ${item.name}") }
                                } else {
                                    onShowMessage("Unable to open ${item.name}")
                                }
                            },
                            onShare = {
                                val intent = FileScannerRepository.buildShareIntent(context, item)
                                if (intent != null) {
                                    context.startActivity(android.content.Intent.createChooser(intent, "Share ${item.name}"))
                                } else {
                                    onShowMessage("Unable to share ${item.name}")
                                }
                            },
                            onMove = { moveTargets = listOf(item) },
                            onRename = { renameTarget = item },
                            onInfo = { infoTarget = item },
                            onDelete = { deleteTargets = listOf(item) }
                        )
                    }
                }
            }
        }
    }

    renameTarget?.let { target ->
        RenameFileDialog(
            initialName = target.name,
            onDismiss = { renameTarget = null },
            onConfirm = { newName ->
                renameTarget = null
                FileScannerRepository.opScope.launch {
                    val protected = TorrentEngine.getProtectedTorrentPaths()
                    val result = FileScannerRepository.renameItem(
                        context = context,
                        item = target,
                        newName = newName,
                        protectedPaths = protected
                    )
                    withContext(Dispatchers.Main) {
                        result
                            .onSuccess {
                                onShowMessage("Renamed to $newName")
                                refreshScan()
                            }
                            .onFailure { onShowMessage(it.message ?: "Rename failed") }
                    }
                }
            }
        )
    }

    moveTargets?.let { targets ->
        MoveFilesDialog(
            count = targets.size,
            onDismiss = { moveTargets = null },
            onSelectCategory = { category ->
                moveTargets = null
                FileScannerRepository.opScope.launch {
                    val protected = TorrentEngine.getProtectedTorrentPaths()
                    val result = FileScannerRepository.moveItems(
                        context = context,
                        items = targets,
                        targetCategory = category,
                        defaultSavePath = defaultSavePath,
                        safTreeUri = safTreeUri,
                        protectedPaths = protected
                    )
                    withContext(Dispatchers.Main) {
                        result.onSuccess { batch ->
                            selectedIds = emptySet()
                            val msg = if (batch.skippedProtected > 0) {
                                "Moved ${batch.processed} file(s) to $category (${batch.skippedProtected} active skipped)"
                            } else {
                                "Moved ${batch.processed} file(s) to $category"
                            }
                            onShowMessage(msg)
                            refreshScan()
                        }.onFailure { onShowMessage(it.message ?: "Move failed") }
                    }
                }
            }
        )
    }

    deleteTargets?.let { targets ->
        AlertDialog(
            onDismissRequest = { deleteTargets = null },
            title = { Text("Delete ${targets.size} file(s)?") },
            text = {
                Text(
                    if (targets.size == 1) "Delete \"${targets.first().name}\" permanently?"
                    else "Delete ${targets.size} selected files permanently? This cannot be undone."
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val toDelete = targets
                        deleteTargets = null
                        FileScannerRepository.opScope.launch {
                            val protected = TorrentEngine.getProtectedTorrentPaths()
                            val result = FileScannerRepository.deleteItems(
                                context = context,
                                items = toDelete,
                                protectedPaths = protected
                            )
                            withContext(Dispatchers.Main) {
                                result
                                    .onSuccess { batch ->
                                        selectedIds = emptySet()
                                        val msg = if (batch.skippedProtected > 0) {
                                            "Deleted ${batch.processed} file(s) (${batch.skippedProtected} active skipped)"
                                        } else {
                                            "Deleted ${batch.processed} file(s)"
                                        }
                                        onShowMessage(msg)
                                        refreshScan()
                                    }
                                    .onFailure { onShowMessage(it.message ?: "Delete failed") }
                            }
                        }
                    }
                ) {
                    Text("Delete", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { deleteTargets = null }) {
                    Text("Cancel")
                }
            }
        )
    }

    infoTarget?.let { target ->
        FileInfoDialog(
            item = target,
            onDismiss = { infoTarget = null }
        )
    }
}

@Composable
private fun LockedFileManagerPreview(onUpgradeToPro: () -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(20.dp),
        contentAlignment = Alignment.Center
    ) {
        Surface(
            onClick = onUpgradeToPro,
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, LeanColors.AmberAccent.copy(alpha = 0.45f))
        ) {
            Column(
                modifier = Modifier.padding(20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Lock,
                    contentDescription = null,
                    tint = LeanColors.AmberAccent,
                    modifier = Modifier.size(36.dp)
                )
                BadgePill(label = "LEANTORRENT PRO")
                Text(
                    text = "On-Device File Manager & Scanner",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = "Scan Downloads & sorted category folders, one-tap import & clean up .torrent files, batch Move/Rename/Delete, Share via FileProvider, and inspect SHA-256 checksums.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Button(onClick = onUpgradeToPro) {
                    Text("Unlock with Pro ($1.99+)")
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ScannedFileRow(
    item: ScannedFileItem,
    selectionMode: Boolean,
    isSelected: Boolean,
    onToggleSelect: () -> Unit,
    onImport: () -> Unit,
    onOpen: () -> Unit,
    onShare: () -> Unit,
    onMove: () -> Unit,
    onRename: () -> Unit,
    onInfo: () -> Unit,
    onDelete: () -> Unit
) {
    var menuExpanded by remember { mutableStateOf(false) }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .combinedClickable(
                onClick = { if (selectionMode) onToggleSelect() else onOpen() },
                onLongClick = onToggleSelect
            ),
        shape = RoundedCornerShape(12.dp),
        color = if (isSelected) {
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.2f)
        } else {
            MaterialTheme.colorScheme.surface
        },
        border = BorderStroke(
            1.dp,
            if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline
        )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (selectionMode) {
                Checkbox(
                    checked = isSelected,
                    onCheckedChange = { onToggleSelect() }
                )
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = item.name,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    BadgePill(
                        label = item.categoryLabel.uppercase(),
                        color = MaterialTheme.colorScheme.primary
                    )
                    if (item.isImportedTorrent) {
                        BadgePill(label = "IMPORTED", color = LeanColors.EmeraldAccent)
                    }
                    Text(
                        text = formatBytes(item.sizeBytes),
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            if (item.isTorrentFile && !selectionMode) {
                OutlinedButton(
                    onClick = onImport,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                ) {
                    Icon(Icons.Default.UploadFile, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Import")
                }
            }

            Box {
                IconButton(onClick = { menuExpanded = true }) {
                    Icon(Icons.Default.MoreVert, contentDescription = "File actions")
                }
                DropdownMenu(
                    expanded = menuExpanded,
                    onDismissRequest = { menuExpanded = false }
                ) {
                    DropdownMenuItem(
                        text = { Text("Open") },
                        leadingIcon = { Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null) },
                        onClick = { menuExpanded = false; onOpen() }
                    )
                    DropdownMenuItem(
                        text = { Text("Share") },
                        leadingIcon = { Icon(Icons.Default.Share, contentDescription = null) },
                        onClick = { menuExpanded = false; onShare() }
                    )
                    DropdownMenuItem(
                        text = { Text("Move") },
                        leadingIcon = { Icon(Icons.AutoMirrored.Filled.DriveFileMove, contentDescription = null) },
                        onClick = { menuExpanded = false; onMove() }
                    )
                    DropdownMenuItem(
                        text = { Text("Rename") },
                        leadingIcon = { Icon(Icons.Default.DriveFileRenameOutline, contentDescription = null) },
                        onClick = { menuExpanded = false; onRename() }
                    )
                    DropdownMenuItem(
                        text = { Text("File Info / SHA-256") },
                        leadingIcon = { Icon(Icons.Default.Info, contentDescription = null) },
                        onClick = { menuExpanded = false; onInfo() }
                    )
                    HorizontalDivider()
                    DropdownMenuItem(
                        text = { Text("Delete", color = MaterialTheme.colorScheme.error) },
                        leadingIcon = {
                            Icon(Icons.Default.Delete, contentDescription = null, tint = MaterialTheme.colorScheme.error)
                        },
                        onClick = { menuExpanded = false; onDelete() }
                    )
                }
            }
        }
    }
}

@Composable
private fun RenameFileDialog(
    initialName: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    var name by remember(initialName) { mutableStateOf(initialName) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Rename File") },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                singleLine = true,
                label = { Text("File name") },
                modifier = Modifier.fillMaxWidth()
            )
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(name) },
                enabled = name.isNotBlank() && name != initialName
            ) {
                Text("Rename")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@Composable
private fun MoveFilesDialog(
    count: Int,
    onDismiss: () -> Unit,
    onSelectCategory: (String) -> Unit
) {
    val destinations = listOf("Root") + TorrentCategory.allFolderNames
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Move $count file(s) to…") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                destinations.forEach { folder ->
                    OutlinedButton(
                        onClick = { onSelectCategory(folder) },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(folder)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@Composable
private fun FileInfoDialog(
    item: ScannedFileItem,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var sha256 by remember(item.id) { mutableStateOf<String?>(null) }
    var computing by remember(item.id) { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(item.name, maxLines = 2, overflow = TextOverflow.Ellipsis) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                InfoRow("Location", item.displayLocation)
                InfoRow("Size", formatBytes(item.sizeBytes))
                InfoRow("MIME Type", item.mimeType)
                val formattedDate = remember(item.lastModifiedMs) {
                    DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
                        .format(Date(item.lastModifiedMs))
                }
                InfoRow("Modified", formattedDate)
                HorizontalDivider(color = MaterialTheme.colorScheme.outline)
                when {
                    computing -> {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                            Text("Computing SHA-256…", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    sha256 != null -> InfoRow("SHA-256", sha256!!)
                    else -> {
                        OutlinedButton(
                            onClick = {
                                scope.launch {
                                    computing = true
                                    sha256 = FileScannerRepository.computeSha256(context, item)
                                        .getOrElse { "Error: ${it.message}" }
                                    computing = false
                                }
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Compute SHA-256 Checksum")
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Close") }
        }
    )
}

@Composable
private fun InfoRow(label: String, value: String) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.primary
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace)
        )
    }
}
