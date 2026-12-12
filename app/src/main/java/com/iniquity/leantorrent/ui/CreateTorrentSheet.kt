package com.iniquity.leantorrent.ui

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.InsertDriveFile
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.DisposableEffect
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import com.iniquity.leantorrent.engine.CreatedTorrentResult
import com.iniquity.leantorrent.engine.PieceSizeOption
import com.iniquity.leantorrent.engine.TorrentCreator
import com.iniquity.leantorrent.ui.components.BadgePill
import com.iniquity.leantorrent.ui.theme.LeanColors
import com.iniquity.leantorrent.util.formatBytes
import kotlinx.coroutines.launch
import java.io.File

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun CreateTorrentSheet(
    defaultSavePath: String,
    onStartSeeding: (Uri) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    var selectedUri by remember { mutableStateOf<Uri?>(null) }
    var isTree by remember { mutableStateOf(false) }
    var trackersInput by remember { mutableStateOf("") }
    var commentInput by remember { mutableStateOf("") }
    var pieceSize by remember { mutableStateOf(PieceSizeOption.AUTO) }
    var isPrivate by remember { mutableStateOf(false) }
    var isCreating by remember { mutableStateOf(false) }
    var isPreparingSeed by remember { mutableStateOf(false) }
    var errorText by remember { mutableStateOf<String?>(null) }
    var result by remember { mutableStateOf<CreatedTorrentResult?>(null) }

    DisposableEffect(result) {
        val current = result
        onDispose {
            if (!isPreparingSeed) {
                TorrentCreator.cleanupStaging(current?.stagingDir)
            }
        }
    }

    val pickFileLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            selectedUri = uri
            isTree = false
            result = null
            errorText = null
        }
    }

    val pickFolderLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) {
            selectedUri = uri
            isTree = true
            result = null
            errorText = null
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "Create .torrent",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                BadgePill(label = "PATRON")
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = { pickFileLauncher.launch(arrayOf("*/*")) },
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.AutoMirrored.Filled.InsertDriveFile, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text("Pick File")
                }
                OutlinedButton(
                    onClick = { pickFolderLauncher.launch(null) },
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Default.CreateNewFolder, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text("Pick Folder")
                }
            }

            selectedUri?.let { uri ->
                Text(
                    text = "${if (isTree) "Folder" else "File"}: ${uri.lastPathSegment ?: uri}",
                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                    color = MaterialTheme.colorScheme.primary
                )
            }

            OutlinedTextField(
                value = trackersInput,
                onValueChange = { trackersInput = it },
                label = { Text("Tracker URLs (optional, one per line)") },
                placeholder = { Text("udp://tracker.opentrackr.org:1337/announce") },
                minLines = 2,
                maxLines = 4,
                modifier = Modifier.fillMaxWidth()
            )

            OutlinedTextField(
                value = commentInput,
                onValueChange = { commentInput = it },
                label = { Text("Comment (optional)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            Text(
                text = "Piece Size",
                style = MaterialTheme.typography.labelLarge
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                PieceSizeOption.entries.forEach { option ->
                    FilterChip(
                        selected = pieceSize == option,
                        onClick = { pieceSize = option },
                        label = { Text(option.label) }
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Private Torrent",
                        style = MaterialTheme.typography.labelLarge
                    )
                    Text(
                        text = "Disable DHT/PEX for private trackers",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = isPrivate,
                    onCheckedChange = { isPrivate = it }
                )
            }

            errorText?.let { err ->
                Text(
                    text = err,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
            }

            Button(
                onClick = {
                    val uri = selectedUri ?: return@Button
                    scope.launch {
                        isCreating = true
                        errorText = null
                        val trackers = trackersInput
                            .lines()
                            .map { it.trim() }
                            .filter { it.isNotEmpty() }
                        TorrentCreator.createFromSaf(
                            context = context,
                            sourceUri = uri,
                            isTree = isTree,
                            defaultSaveDir = File(defaultSavePath),
                            trackers = trackers,
                            pieceSize = pieceSize,
                            comment = commentInput,
                            isPrivate = isPrivate
                        ).onSuccess { created ->
                            result = created
                        }.onFailure { err ->
                            errorText = err.message ?: "Failed to create .torrent"
                        }
                        isCreating = false
                    }
                },
                enabled = selectedUri != null && !isCreating && defaultSavePath.isNotBlank(),
                modifier = Modifier.fillMaxWidth()
            ) {
                if (isCreating) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.onPrimary
                    )
                    Spacer(Modifier.width(8.dp))
                    Text("Hashing & Building…")
                } else {
                    Text("Build .torrent")
                }
            }

            result?.let { created ->
                HorizontalDivider(color = MaterialTheme.colorScheme.outline)
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(10.dp),
                    color = LeanColors.EmeraldAccent.copy(alpha = 0.10f),
                    border = BorderStroke(1.dp, LeanColors.EmeraldAccent.copy(alpha = 0.45f))
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "Created ${created.torrentFile.name}",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = LeanColors.EmeraldAccent
                        )
                        Text(
                            text = "Payload: ${formatBytes(created.totalBytes)}",
                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace)
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Button(
                                onClick = {
                                    scope.launch {
                                        isPreparingSeed = true
                                        errorText = null
                                        TorrentCreator.preparePayloadForSeeding(
                                            result = created,
                                            defaultSaveDir = File(defaultSavePath)
                                        ).onSuccess {
                                            isPreparingSeed = false
                                            onStartSeeding(Uri.fromFile(created.torrentFile))
                                            onDismiss()
                                        }.onFailure { err ->
                                            isPreparingSeed = false
                                            errorText = err.message ?: "Failed to prepare payload for seeding"
                                        }
                                    }
                                },
                                enabled = !isPreparingSeed,
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Default.PlayArrow, contentDescription = null)
                                Spacer(Modifier.width(4.dp))
                                Text("Start Seeding")
                            }
                            OutlinedButton(
                                onClick = {
                                    val shareUri = FileProvider.getUriForFile(
                                        context,
                                        "${context.packageName}.fileprovider",
                                        created.torrentFile
                                    )
                                    val shareIntent = Intent(Intent.ACTION_SEND).apply {
                                        type = "application/x-bittorrent"
                                        putExtra(Intent.EXTRA_STREAM, shareUri)
                                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                    }
                                    context.startActivity(
                                        Intent.createChooser(shareIntent, "Share ${created.torrentFile.name}")
                                    )
                                },
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Default.Share, contentDescription = null)
                                Spacer(Modifier.width(4.dp))
                                Text("Share")
                            }
                        }
                    }
                }
            }
        }
    }
}
