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
import androidx.compose.runtime.saveable.rememberSaveable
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
import com.iniquity.leantorrent.ui.components.ConfirmActionDialog
import com.iniquity.leantorrent.ui.theme.LeanColors
import com.iniquity.leantorrent.util.formatBytes
import kotlinx.coroutines.Dispatchers
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import com.iniquity.leantorrent.R
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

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
    var selectedFilter by rememberSaveable { mutableStateOf(FileFilterTab.ALL) }
    var selectedIds by rememberSaveable { mutableStateOf<Set<String>>(emptySet()) }

    var renameTargetId by rememberSaveable { mutableStateOf<String?>(null) }
    var moveTargetIds by rememberSaveable { mutableStateOf<List<String>>(emptyList()) }
    var deleteTargetIds by rememberSaveable { mutableStateOf<List<String>>(emptyList()) }
    var infoTargetId by rememberSaveable { mutableStateOf<String?>(null) }
    val renameTarget = remember(items, renameTargetId) {
        renameTargetId?.let { id -> items.firstOrNull { it.id == id } }
    }
    val moveTargets = remember(items, moveTargetIds) {
        if (moveTargetIds.isEmpty()) null else items.filter { it.id in moveTargetIds }.takeIf { it.isNotEmpty() }
    }
    val deleteTargets = remember(items, deleteTargetIds) {
        if (deleteTargetIds.isEmpty()) null else items.filter { it.id in deleteTargetIds }.takeIf { it.isNotEmpty() }
    }
    val infoTarget = remember(items, infoTargetId) {
        infoTargetId?.let { id -> items.firstOrNull { it.id == id } }
    }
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
                    label = { Text(stringResource(tab.labelRes())) }
                )
            }
            IconButton(onClick = { refreshScan() }) {
                Icon(
                    imageVector = Icons.Default.Refresh,
                    contentDescription = stringResource(R.string.cd_rescan_files),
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
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = pluralStringResource(
                            R.plurals.file_manager_imported_torrents,
                            importedTorrents.size,
                            importedTorrents.size
                        ),
                        style = MaterialTheme.typography.labelLarge,
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedButton(onClick = { deleteTargetIds = importedTorrents.map { it.id } }) {
                        Icon(Icons.Default.CleaningServices, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.file_manager_action_cleanup))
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
                        text = stringResource(R.string.file_manager_selected_count, batch.size),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        IconButton(onClick = { moveTargetIds = batch.map { it.id } }) {
                            Icon(Icons.AutoMirrored.Filled.DriveFileMove, contentDescription = stringResource(R.string.cd_move_selected))
                        }
                        IconButton(onClick = { deleteTargetIds = batch.map { it.id } }) {
                            Icon(
                                Icons.Default.Delete,
                                contentDescription = stringResource(R.string.cd_delete_selected),
                                tint = MaterialTheme.colorScheme.error
                            )
                        }
                        IconButton(onClick = { selectedIds = emptySet() }) {
                            Icon(Icons.Default.Close, contentDescription = stringResource(R.string.cd_clear_selection))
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
                            text = stringResource(R.string.file_manager_empty_title),
                            style = MaterialTheme.typography.titleMedium
                        )
                        Text(
                            text = stringResource(R.string.file_manager_empty_subtitle),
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
                                        .onFailure {
                                            onShowMessage(context.getString(R.string.file_manager_no_app_to_open, item.name))
                                        }
                                } else {
                                    onShowMessage(context.getString(R.string.file_manager_unable_to_open, item.name))
                                }
                            },
                            onShare = {
                                val intent = FileScannerRepository.buildShareIntent(context, item)
                                if (intent != null) {
                                    runCatching {
                                        context.startActivity(
                                            android.content.Intent.createChooser(
                                                intent,
                                                context.getString(R.string.file_manager_share_chooser, item.name)
                                            )
                                        )
                                    }.onFailure {
                                        onShowMessage(context.getString(R.string.file_manager_unable_to_share, item.name))
                                    }
                                } else {
                                    onShowMessage(context.getString(R.string.file_manager_unable_to_share, item.name))
                                }
                            },
                            onMove = { moveTargetIds = listOf(item.id) },
                            onRename = { renameTargetId = item.id },
                            onInfo = { infoTargetId = item.id },
                            onDelete = { deleteTargetIds = listOf(item.id) }
                        )
                    }
                }
            }
        }
    }

    renameTarget?.let { target ->
        RenameFileDialog(
            initialName = target.name,
            onDismiss = { renameTargetId = null },
            onConfirm = { newName ->
                renameTargetId = null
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
                                onShowMessage(context.getString(R.string.file_manager_renamed_to, newName))
                                refreshScan()
                            }
                            .onFailure {
                                onShowMessage(it.message ?: context.getString(R.string.file_manager_rename_failed))
                            }
                    }
                }
            }
        )
    }

    moveTargets?.let { targets ->
        MoveFilesDialog(
            count = targets.size,
            onDismiss = { moveTargetIds = emptyList() },
            onSelectCategory = { category ->
                moveTargetIds = emptyList()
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
                                context.resources.getQuantityString(
                                    R.plurals.file_manager_moved_files_skipped,
                                    batch.processed,
                                    batch.processed,
                                    category,
                                    batch.skippedProtected
                                )
                            } else {
                                context.resources.getQuantityString(
                                    R.plurals.file_manager_moved_files,
                                    batch.processed,
                                    batch.processed,
                                    category
                                )
                            }
                            onShowMessage(msg)
                            refreshScan()
                        }.onFailure {
                            onShowMessage(it.message ?: context.getString(R.string.file_manager_move_failed))
                        }
                    }
                }
            }
        )
    }

    deleteTargets?.let { targets ->
        ConfirmActionDialog(
            title = pluralStringResource(R.plurals.file_manager_delete_title, targets.size, targets.size),
            message = if (targets.size == 1) {
                stringResource(R.string.file_manager_delete_single_message, targets.first().name)
            } else {
                stringResource(R.string.file_manager_delete_multi_message, targets.size)
            },
            confirmLabel = stringResource(R.string.action_delete),
            onConfirm = {
                val toDelete = targets
                deleteTargetIds = emptyList()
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
                                    context.resources.getQuantityString(
                                        R.plurals.file_manager_deleted_files_skipped,
                                        batch.processed,
                                        batch.processed,
                                        batch.skippedProtected
                                    )
                                } else {
                                    context.resources.getQuantityString(
                                        R.plurals.file_manager_deleted_files,
                                        batch.processed,
                                        batch.processed
                                    )
                                }
                                onShowMessage(msg)
                                refreshScan()
                            }
                            .onFailure {
                                onShowMessage(it.message ?: context.getString(R.string.file_manager_delete_failed))
                            }
                    }
                }
            },
            onDismiss = { deleteTargetIds = emptyList() }
        )
    }

    infoTarget?.let { target ->
        FileInfoDialog(
            item = target,
            onDismiss = { infoTargetId = null }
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
                BadgePill(label = stringResource(R.string.file_manager_locked_badge))
                Text(
                    text = stringResource(R.string.file_manager_locked_title),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = stringResource(R.string.file_manager_locked_subtitle),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Button(onClick = onUpgradeToPro) {
                    Text(stringResource(R.string.file_manager_unlock_pro))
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
                        BadgePill(label = stringResource(R.string.file_manager_badge_imported), color = LeanColors.EmeraldAccent)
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
                    Text(stringResource(R.string.file_manager_action_import), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }

            Box {
                IconButton(onClick = { menuExpanded = true }) {
                    Icon(Icons.Default.MoreVert, contentDescription = stringResource(R.string.cd_file_actions))
                }
                DropdownMenu(
                    expanded = menuExpanded,
                    onDismissRequest = { menuExpanded = false }
                ) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.action_open)) },
                        leadingIcon = { Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null) },
                        onClick = { menuExpanded = false; onOpen() }
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.action_share)) },
                        leadingIcon = { Icon(Icons.Default.Share, contentDescription = null) },
                        onClick = { menuExpanded = false; onShare() }
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.file_manager_action_move)) },
                        leadingIcon = { Icon(Icons.AutoMirrored.Filled.DriveFileMove, contentDescription = null) },
                        onClick = { menuExpanded = false; onMove() }
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.file_manager_action_rename)) },
                        leadingIcon = { Icon(Icons.Default.DriveFileRenameOutline, contentDescription = null) },
                        onClick = { menuExpanded = false; onRename() }
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.file_manager_action_info_sha256)) },
                        leadingIcon = { Icon(Icons.Default.Info, contentDescription = null) },
                        onClick = { menuExpanded = false; onInfo() }
                    )
                    HorizontalDivider()
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.action_delete), color = MaterialTheme.colorScheme.error) },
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
    var name by rememberSaveable(initialName) { mutableStateOf(initialName) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.file_manager_rename_dialog_title)) },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                singleLine = true,
                label = { Text(stringResource(R.string.file_manager_rename_field_label)) },
                modifier = Modifier.fillMaxWidth()
            )
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(name) },
                enabled = name.isNotBlank() && name != initialName
            ) {
                Text(stringResource(R.string.file_manager_action_rename))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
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
        title = { Text(pluralStringResource(R.plurals.file_manager_move_dialog_title, count, count)) },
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
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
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
                com.iniquity.leantorrent.ui.components.LabeledValue(stringResource(R.string.file_manager_info_location), item.displayLocation, monospace = true, compactLabel = true)
                com.iniquity.leantorrent.ui.components.LabeledValue(stringResource(R.string.file_manager_info_size), formatBytes(item.sizeBytes), monospace = true, compactLabel = true)
                com.iniquity.leantorrent.ui.components.LabeledValue(stringResource(R.string.file_manager_info_mime_type), item.mimeType, monospace = true, compactLabel = true)
                val formattedDate = remember(item.lastModifiedMs) {
                    com.iniquity.leantorrent.util.formatTimestamp(item.lastModifiedMs)
                }
                com.iniquity.leantorrent.ui.components.LabeledValue(stringResource(R.string.file_manager_info_modified), formattedDate, monospace = true, compactLabel = true)
                HorizontalDivider(color = MaterialTheme.colorScheme.outline)
                when {
                    computing -> {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                            Text(stringResource(R.string.file_manager_computing_sha256), style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    sha256 != null -> com.iniquity.leantorrent.ui.components.LabeledValue(stringResource(R.string.file_manager_sha256_label), sha256!!, monospace = true, compactLabel = true)
                    else -> {
                        OutlinedButton(
                            onClick = {
                                scope.launch {
                                    computing = true
                                    sha256 = FileScannerRepository.computeSha256(context, item)
                                        .getOrElse { context.getString(R.string.file_manager_sha256_error, it.message.orEmpty()) }
                                    computing = false
                                }
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(stringResource(R.string.file_manager_compute_sha256))
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_close)) }
        }
    )
}
