package com.iniquity.leantorrent.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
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
import androidx.compose.foundation.layout.navigationBarsPadding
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
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import com.iniquity.leantorrent.R
import com.iniquity.leantorrent.engine.CreatedTorrentResult
import com.iniquity.leantorrent.engine.PieceSizeOption
import com.iniquity.leantorrent.engine.TorrentCreator
import com.iniquity.leantorrent.ui.components.BadgePill
import com.iniquity.leantorrent.ui.components.SettingToggleRow
import com.iniquity.leantorrent.ui.theme.LeanColors
import com.iniquity.leantorrent.util.formatBytes
import kotlinx.coroutines.launch
import java.io.File

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

private val CreatedTorrentResultSaver = listSaver<CreatedTorrentResult?, Any?>(
    save = { item ->
        if (item == null) {
            emptyList()
        } else {
            listOf(
                item.torrentFile.absolutePath,
                item.displayName,
                item.totalBytes,
                item.stagingDir?.absolutePath,
                item.stagedPayload?.absolutePath
            )
        }
    },
    restore = { list ->
        if (list.isEmpty()) {
            null
        } else {
            CreatedTorrentResult(
                torrentFile = File(list[0] as String),
                displayName = list[1] as String,
                totalBytes = (list[2] as Number).toLong(),
                stagingDir = (list[3] as? String)?.let(::File),
                stagedPayload = (list[4] as? String)?.let(::File)
            )
        }
    }
)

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

    var selectedUri by rememberSaveable { mutableStateOf<Uri?>(null) }
    var isTree by rememberSaveable { mutableStateOf(false) }
    var trackersInput by rememberSaveable { mutableStateOf("") }
    var commentInput by rememberSaveable { mutableStateOf("") }
    var pieceSize by rememberSaveable { mutableStateOf(PieceSizeOption.AUTO) }
    var isPrivate by rememberSaveable { mutableStateOf(false) }
    var isCreating by remember { mutableStateOf(false) }
    var isPreparingSeed by remember { mutableStateOf(false) }
    var errorText by remember { mutableStateOf<String?>(null) }
    var result by rememberSaveable(stateSaver = CreatedTorrentResultSaver) {
        mutableStateOf<CreatedTorrentResult?>(null)
    }

    DisposableEffect(result) {
        val current = result
        onDispose {
            val isChangingConfig = context.findActivity()?.isChangingConfigurations == true
            if (!isPreparingSeed && !isChangingConfig) {
                TorrentCreator.cleanupStagingAsync(current?.stagingDir)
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
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = stringResource(R.string.create_torrent_title),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                BadgePill(label = stringResource(R.string.badge_patron))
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
                    Text(
                        text = stringResource(R.string.create_torrent_pick_file),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                OutlinedButton(
                    onClick = { pickFolderLauncher.launch(null) },
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Default.CreateNewFolder, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = stringResource(R.string.create_torrent_pick_folder),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            selectedUri?.let { uri ->
                val targetName = uri.lastPathSegment ?: uri.toString()
                Text(
                    text = stringResource(
                        if (isTree) R.string.create_torrent_selected_folder else R.string.create_torrent_selected_file,
                        targetName
                    ),
                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                    color = MaterialTheme.colorScheme.primary
                )
            }

            OutlinedTextField(
                value = trackersInput,
                onValueChange = { trackersInput = it },
                label = { Text(stringResource(R.string.create_torrent_trackers_label)) },
                placeholder = { Text(stringResource(R.string.create_torrent_trackers_placeholder)) },
                minLines = 2,
                maxLines = 4,
                modifier = Modifier.fillMaxWidth()
            )

            OutlinedTextField(
                value = commentInput,
                onValueChange = { commentInput = it },
                label = { Text(stringResource(R.string.create_torrent_comment_label)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            Text(
                text = stringResource(R.string.create_torrent_piece_size),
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
                        label = { Text(option.localizedLabel()) }
                    )
                }
            }

            SettingToggleRow(
                title = stringResource(R.string.create_torrent_private_title),
                subtitle = stringResource(R.string.create_torrent_private_subtitle),
                checked = isPrivate,
                onCheckedChange = { isPrivate = it }
            )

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
                            errorText = err.message ?: context.getString(R.string.create_torrent_error_failed)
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
                    Text(stringResource(R.string.create_torrent_hashing))
                } else {
                    Text(stringResource(R.string.create_torrent_build_action))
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
                            text = stringResource(R.string.create_torrent_created_title, created.torrentFile.name),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = LeanColors.EmeraldAccent
                        )
                        Text(
                            text = stringResource(R.string.create_torrent_payload_size, formatBytes(created.totalBytes)),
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
                                            errorText = err.message ?: context.getString(R.string.create_torrent_error_prepare_seed)
                                        }
                                    }
                                },
                                enabled = !isPreparingSeed,
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Default.PlayArrow, contentDescription = null)
                                Spacer(Modifier.width(4.dp))
                                Text(
                                    text = stringResource(R.string.create_torrent_start_seeding),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            OutlinedButton(
                                onClick = {
                                    runCatching {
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
                                            Intent.createChooser(
                                                shareIntent,
                                                context.getString(R.string.create_torrent_share_chooser, created.torrentFile.name)
                                            )
                                        )
                                    }.onFailure { err ->
                                        errorText = err.message
                                            ?: context.getString(R.string.file_manager_unable_to_share, created.torrentFile.name)
                                    }
                                },
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Default.Share, contentDescription = null)
                                Spacer(Modifier.width(4.dp))
                                Text(
                                    text = stringResource(R.string.action_share),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
