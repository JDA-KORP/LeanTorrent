package com.iniquity.leantorrent.engine

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import com.iniquity.leantorrent.storage.copyFileToSafDocument
import com.iniquity.leantorrent.storage.guessMimeType
import com.iniquity.leantorrent.storage.uniqueFileName
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.libtorrent4j.Priority
import org.libtorrent4j.TorrentInfo
import java.io.File
import java.util.concurrent.ConcurrentHashMap

internal class SafExporter(
    private val scope: CoroutineScope,
    private val isReady: StateFlow<Boolean>,
    private val onError: (String) -> Unit
) {
    private val pendingSafCategory = ConcurrentHashMap<String, TorrentCategory>()
    private val activeSafExports = ConcurrentHashMap.newKeySet<String>()

    fun setPendingCategory(hash: String, category: TorrentCategory) {
        pendingSafCategory[hash] = category
    }

    fun removePendingCategory(hash: String): TorrentCategory? = pendingSafCategory.remove(hash)

    fun clear() {
        pendingSafCategory.clear()
        activeSafExports.clear()
    }

    fun filterExportableRelativePaths(
        relativePaths: List<String?>,
        priorities: Array<Priority>?
    ): List<String> {
        val ignoredIndices = priorities
            ?.mapIndexedNotNull { idx, priority -> if (priority == Priority.IGNORE) idx else null }
            ?.toSet()
            .orEmpty()
        return TorrentEngineHelpers.filterExportableRelativePaths(relativePaths, ignoredIndices)
    }

    fun exportIfConfigured(
        context: Context,
        treeUriString: String?,
        infoHash: String,
        saveDir: File,
        info: TorrentInfo,
        priorities: Array<Priority>?,
        category: TorrentCategory? = null
    ) {
        if (treeUriString == null || !saveDir.exists()) return
        val files = info.files()
        val rawPaths = (0 until files.numFiles()).map { idx -> files.filePath(idx) }
        val relativePaths = filterExportableRelativePaths(rawPaths, priorities)
        if (relativePaths.isEmpty()) return
        val hashKey = infoHash.lowercase()
        if (!activeSafExports.add(hashKey)) return

        scope.launch {
            try {
                isReady.first { it }
                runCatching {
                    val treeUri = Uri.parse(treeUriString)
                    val hasWrite = context.contentResolver.persistedUriPermissions.any {
                        it.uri == treeUri && it.isWritePermission
                    }
                    val rootDoc = DocumentFile.fromTreeUri(context, treeUri)
                    if (!hasWrite || rootDoc == null || !rootDoc.canWrite()) {
                        onError("SAF export skipped: folder lacks write permission")
                        return@runCatching
                    }
                    val targetRoot = if (category != null) {
                        rootDoc.findFile(category.folderName)?.takeIf { it.isDirectory }
                            ?: rootDoc.createDirectory(category.folderName)
                            ?: rootDoc
                    } else {
                        rootDoc
                    }
                    for (relPath in relativePaths) {
                        val srcFile = File(saveDir, relPath)
                        if (!srcFile.exists() || !srcFile.isFile) continue
                        copySingleFileToSaf(context, srcFile, relPath, targetRoot)
                    }
                }.onFailure { err ->
                    onError("SAF export failed: ${err.message}")
                }
            } finally {
                activeSafExports.remove(hashKey)
            }
        }
    }

    private fun copySingleFileToSaf(
        context: Context,
        source: File,
        relativePath: String,
        targetRoot: DocumentFile
    ) {
        val segments = relativePath.replace('\\', '/').split('/').filter { it.isNotBlank() }
        if (segments.isEmpty()) return
        var currentDir = targetRoot
        for (i in 0 until segments.lastIndex) {
            val dirName = segments[i]
            val existing = currentDir.findFile(dirName)
            currentDir = if (existing != null && existing.isDirectory) {
                existing
            } else {
                currentDir.createDirectory(dirName) ?: run {
                    onError("Failed to create SAF folder: $dirName")
                    return
                }
            }
        }
        val fileName = segments.last()
        val existing = currentDir.findFile(fileName)
        if (existing != null &&
            existing.isFile &&
            existing.length() == source.length() &&
            existing.lastModified() >= source.lastModified()
        ) {
            return
        }
        val targetName = if (existing == null) {
            fileName
        } else {
            uniqueFileName(fileName) { currentDir.findFile(it) != null }
        }
        val mimeType = guessMimeType(source.name)
        val destFile = currentDir.createFile(mimeType, targetName) ?: run {
            onError("Failed to create SAF file: $targetName")
            return
        }
        val ok = context.contentResolver.copyFileToSafDocument(source, destFile)
        if (!ok) {
            onError("Failed to export ${source.name} to SAF")
        }
    }
}
