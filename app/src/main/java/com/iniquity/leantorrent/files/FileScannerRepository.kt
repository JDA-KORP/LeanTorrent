package com.iniquity.leantorrent.files

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import androidx.core.content.FileProvider
import androidx.documentfile.provider.DocumentFile
import com.iniquity.leantorrent.engine.TorrentCategory
import com.iniquity.leantorrent.storage.copyToSafDocument
import com.iniquity.leantorrent.storage.guessMimeType
import com.iniquity.leantorrent.storage.uniqueFileName
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

enum class FileFilterTab(val label: String) {
    ALL("All Files"),
    TORRENTS(".torrent Files"),
    COMPLETED("Completed Downloads")
}

data class ScannedFileItem(
    val id: String,
    val name: String,
    val displayLocation: String,
    val categoryLabel: String,
    val sizeBytes: Long,
    val lastModifiedMs: Long,
    val mimeType: String,
    val isTorrentFile: Boolean,
    val isImportedTorrent: Boolean,
    val localPath: String? = null,
    val safUri: String? = null
)

data class FileBatchResult(
    val processed: Int,
    val skippedProtected: Int
)

object FileScannerRepository {

    internal val opScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val importedTorrentIds = ConcurrentHashMap.newKeySet<String>()
    private val ALLOWED_MOVE_CATEGORIES: Set<String> =
        setOf("Root") + TorrentCategory.entries.map { it.folderName }
    private val ILLEGAL_FILENAME_CHARS = setOf('/', '\\', ':', '*', '?', '"', '<', '>', '|')

    fun markTorrentImported(item: ScannedFileItem) {
        importedTorrentIds.add(item.id)
    }

    suspend fun scan(
        context: Context,
        defaultSavePath: String,
        safTreeUri: String?
    ): List<ScannedFileItem> = withContext(Dispatchers.IO) {
        val results = LinkedHashMap<String, ScannedFileItem>()

        if (defaultSavePath.isNotBlank()) {
            val saveDir = File(defaultSavePath)
            if (saveDir.exists() && saveDir.isDirectory) {
                scanLocalDirectory(saveDir, saveDir, results)
            }
        }

        if (!safTreeUri.isNullOrBlank()) {
            runCatching {
                val parsedUri = Uri.parse(safTreeUri)
                val hasPermission = context.contentResolver.persistedUriPermissions.any {
                    it.uri == parsedUri && it.isReadPermission
                }
                if (hasPermission) {
                    val rootDoc = DocumentFile.fromTreeUri(context, parsedUri)
                    if (rootDoc != null && rootDoc.exists() && rootDoc.isDirectory) {
                        scanSafDirectory(rootDoc, "", results, maxDepth = 3)
                    }
                }
            }
        }

        results.values.sortedByDescending { it.lastModifiedMs }
    }

    private suspend fun scanLocalDirectory(
        root: File,
        dir: File,
        out: MutableMap<String, ScannedFileItem>,
        maxDepth: Int = 4,
        depth: Int = 0
    ) {
        if (depth > maxDepth) return
        currentCoroutineContext().ensureActive()
        val children = dir.listFiles() ?: return
        for (child in children) {
            currentCoroutineContext().ensureActive()
            if (child.name.startsWith(".")) continue
            if (child.isDirectory) {
                scanLocalDirectory(root, child, out, maxDepth, depth + 1)
            } else if (child.isFile) {
                val isTorrent = child.extension.equals("torrent", ignoreCase = true)
                val rel = child.relativeToOrNull(root)?.path ?: child.name
                val category = detectCategoryLabel(rel)
                val id = "file://${child.absolutePath}"
                out[id] = ScannedFileItem(
                    id = id,
                    name = child.name,
                    displayLocation = child.absolutePath,
                    categoryLabel = category,
                    sizeBytes = child.length(),
                    lastModifiedMs = child.lastModified(),
                    mimeType = guessMimeType(child.name),
                    isTorrentFile = isTorrent,
                    isImportedTorrent = isTorrent && importedTorrentIds.contains(id),
                    localPath = child.absolutePath
                )
            }
        }
    }

    private suspend fun scanSafDirectory(
        dir: DocumentFile,
        prefix: String,
        out: MutableMap<String, ScannedFileItem>,
        maxDepth: Int,
        depth: Int = 0
    ) {
        if (depth > maxDepth) return
        currentCoroutineContext().ensureActive()
        for (child in dir.listFiles()) {
            currentCoroutineContext().ensureActive()
            val name = child.name ?: continue
            if (name.startsWith(".")) continue
            val rel = if (prefix.isEmpty()) name else "$prefix/$name"
            if (child.isDirectory) {
                scanSafDirectory(child, rel, out, maxDepth, depth + 1)
            } else if (child.isFile) {
                val isTorrent = name.endsWith(".torrent", ignoreCase = true)
                val uriStr = child.uri.toString()
                out[uriStr] = ScannedFileItem(
                    id = uriStr,
                    name = name,
                    displayLocation = "SAF/$rel",
                    categoryLabel = detectCategoryLabel(rel),
                    sizeBytes = child.length(),
                    lastModifiedMs = child.lastModified(),
                    mimeType = child.type ?: guessMimeType(name),
                    isTorrentFile = isTorrent,
                    isImportedTorrent = isTorrent && importedTorrentIds.contains(uriStr),
                    safUri = uriStr
                )
            }
        }
    }

    private fun detectCategoryLabel(relativePath: String): String {
        val firstSegment = relativePath.replace('\\', '/').substringBefore('/', "")
        val matched = TorrentCategory.entries.firstOrNull {
            it.folderName.equals(firstSegment, ignoreCase = true)
        }
        return matched?.folderName ?: "Root"
    }

    suspend fun computeSha256(context: Context, item: ScannedFileItem): Result<String> =
        withContext(Dispatchers.IO) {
            runCatching {
                val digest = MessageDigest.getInstance("SHA-256")
                val buffer = ByteArray(16 * 1024)
                val stream = when {
                    item.localPath != null -> File(item.localPath).inputStream()
                    item.safUri != null -> context.contentResolver.openInputStream(Uri.parse(item.safUri))
                        ?: error("Unable to open SAF stream")
                    else -> error("No file source")
                }
                stream.use { input ->
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val read = input.read(buffer)
                        if (read < 0) break
                        if (read > 0) {
                            digest.update(buffer, 0, read)
                        }
                    }
                }
                digest.digest().joinToString("") { "%02x".format(it) }
            }
        }

    private fun isProtectedPath(file: File, protectedPaths: Set<String>): Boolean {
        if (protectedPaths.isEmpty()) return false
        val canonical = runCatching { file.canonicalPath }.getOrElse { file.absolutePath }
        if (canonical in protectedPaths) return true
        val prefix = "$canonical${File.separator}"
        return protectedPaths.any { it.startsWith(prefix) }
    }

    suspend fun renameItem(
        context: Context,
        item: ScannedFileItem,
        newName: String,
        protectedPaths: Set<String> = emptySet()
    ): Result<Unit> =
        withContext(Dispatchers.IO) {
            runCatching {
                val trimmed = newName.trim()
                require(
                    trimmed.isNotEmpty() &&
                        trimmed != "." &&
                        trimmed != ".." &&
                        !trimmed.endsWith('.') &&
                        trimmed.none { ch -> ch.code < 0x20 || ch == '\u007F' || ch in ILLEGAL_FILENAME_CHARS }
                ) {
                    "Invalid file name"
                }
                when {
                    item.localPath != null -> {
                        val src = File(item.localPath)
                        check(!isProtectedPath(src, protectedPaths)) {
                            "Cannot rename an active torrent file. Stop or remove the torrent first."
                        }
                        val dst = File(src.parentFile, trimmed)
                        check(!dst.exists()) { "A file named \"$trimmed\" already exists" }
                        check(src.renameTo(dst)) { "Rename failed" }
                    }
                    item.safUri != null -> {
                        val renamedUri = DocumentsContract.renameDocument(
                            context.contentResolver,
                            Uri.parse(item.safUri),
                            trimmed
                        )
                        check(renamedUri != null) { "SAF rename failed" }
                    }
                    else -> error("Unsupported file")
                }
            }
        }

    suspend fun moveItems(
        context: Context,
        items: List<ScannedFileItem>,
        targetCategory: String,
        defaultSavePath: String,
        safTreeUri: String?,
        protectedPaths: Set<String> = emptySet()
    ): Result<FileBatchResult> = withContext(Dispatchers.IO) {
        runCatching {
            require(targetCategory in ALLOWED_MOVE_CATEGORIES) {
                "Invalid target category: $targetCategory"
            }
            var movedCount = 0
            var skippedProtected = 0
            var failedCount = 0
            var lastFailureMessage: String? = null
            for (item in items) {
                currentCoroutineContext().ensureActive()
                if (item.categoryLabel.equals(targetCategory, ignoreCase = true)) {
                    continue
                }
                if (item.localPath != null && defaultSavePath.isNotBlank()) {
                    val src = File(item.localPath)
                    if (!src.exists()) continue
                    if (isProtectedPath(src, protectedPaths)) {
                        skippedProtected++
                        continue
                    }
                    val baseDir = File(defaultSavePath)
                    val destDir = if (targetCategory == "Root") baseDir else File(baseDir, targetCategory)
                    destDir.mkdirs()
                    val dest = uniqueLocalTarget(destDir, src.name)
                    val srcCanonical = runCatching { src.canonicalPath }.getOrElse { src.absolutePath }
                    val destCanonical = runCatching { dest.canonicalPath }.getOrElse { dest.absolutePath }
                    if (srcCanonical == destCanonical) continue
                    if (src.renameTo(dest)) {
                        movedCount++
                    } else {
                        val copyResult = runCatching {
                            FileOutputStream(dest).use { out ->
                                src.inputStream().use { inp -> inp.copyTo(out) }
                                out.fd.sync()
                            }
                        }
                        if (copyResult.isSuccess) {
                            if (src.delete()) {
                                movedCount++
                            } else {
                                dest.delete()
                                failedCount++
                                lastFailureMessage = "Failed to remove original file ${src.name}"
                            }
                        } else {
                            dest.delete()
                            failedCount++
                            lastFailureMessage = copyResult.exceptionOrNull()?.message
                                ?: "Failed to copy ${src.name}"
                        }
                    }
                } else if (item.safUri != null && !safTreeUri.isNullOrBlank()) {
                    val treeUri = Uri.parse(safTreeUri)
                    val hasWrite = context.contentResolver.persistedUriPermissions.any {
                        it.uri == treeUri && it.isWritePermission
                    }
                    val rootDoc = if (hasWrite) DocumentFile.fromTreeUri(context, treeUri) else null
                    if (!hasWrite || rootDoc == null || !rootDoc.canWrite()) {
                        error("SAF folder is not writable")
                    }
                    val targetDir = if (targetCategory == "Root") {
                        rootDoc
                    } else {
                        rootDoc.findFile(targetCategory)?.takeIf { it.isDirectory }
                            ?: rootDoc.createDirectory(targetCategory)
                            ?: run {
                                failedCount++
                                lastFailureMessage = "Failed to create SAF folder: $targetCategory"
                                continue
                            }
                    }
                    val srcDoc = DocumentFile.fromSingleUri(context, Uri.parse(item.safUri)) ?: run {
                        failedCount++
                        lastFailureMessage = "Unable to access ${item.name} in SAF"
                        continue
                    }
                    val targetName = uniqueFileName(item.name) { targetDir.findFile(it) != null }
                    val created = targetDir.createFile(item.mimeType, targetName) ?: run {
                        failedCount++
                        lastFailureMessage = "Failed to create SAF file: $targetName"
                        continue
                    }
                    val copied = context.contentResolver.copyToSafDocument(srcDoc.uri, created)
                    if (copied) {
                        if (srcDoc.delete()) {
                            movedCount++
                        } else {
                            created.delete()
                            failedCount++
                            lastFailureMessage = "Failed to remove original SAF file ${item.name}"
                        }
                    } else {
                        failedCount++
                        lastFailureMessage = "Failed to copy ${item.name} in SAF"
                    }
                }
            }
            if (movedCount == 0 && skippedProtected > 0) {
                error("Active torrent files cannot be moved directly. Remove or stop the torrent first.")
            }
            if (movedCount == 0 && failedCount > 0) {
                error(lastFailureMessage ?: "Failed to move $failedCount file(s)")
            }
            FileBatchResult(processed = movedCount, skippedProtected = skippedProtected)
        }
    }

    suspend fun deleteItems(
        context: Context,
        items: List<ScannedFileItem>,
        protectedPaths: Set<String> = emptySet()
    ): Result<FileBatchResult> =
        withContext(Dispatchers.IO) {
            runCatching {
                var deleted = 0
                var skippedProtected = 0
                var failedCount = 0
                for (item in items) {
                    currentCoroutineContext().ensureActive()
                    val ok = when {
                        item.localPath != null -> {
                            val target = File(item.localPath)
                            if (isProtectedPath(target, protectedPaths)) {
                                skippedProtected++
                                false
                            } else {
                                val removed = target.delete()
                                if (!removed) failedCount++
                                removed
                            }
                        }
                        item.safUri != null -> {
                            val doc = DocumentFile.fromSingleUri(context, Uri.parse(item.safUri))
                            val removed = doc != null && doc.canWrite() && doc.delete()
                            if (!removed) failedCount++
                            removed
                        }
                        else -> false
                    }
                    if (ok) {
                        importedTorrentIds.remove(item.id)
                        deleted++
                    }
                }
                if (deleted == 0 && skippedProtected > 0) {
                    error("Active torrent files cannot be deleted here. Use Remove & Delete Files in torrent details.")
                }
                if (deleted == 0 && failedCount > 0) {
                    error("Failed to delete $failedCount file(s)")
                }
                FileBatchResult(processed = deleted, skippedProtected = skippedProtected)
            }
        }

    fun resolveContentUri(context: Context, item: ScannedFileItem): Uri? {
        return when {
            item.safUri != null -> Uri.parse(item.safUri)
            item.localPath != null -> {
                val file = File(item.localPath)
                if (!file.exists()) return null
                runCatching {
                    FileProvider.getUriForFile(
                        context,
                        "${context.packageName}.fileprovider",
                        file
                    )
                }.getOrNull()
            }
            else -> null
        }
    }

    fun buildOpenIntent(context: Context, item: ScannedFileItem): Intent? {
        val uri = resolveContentUri(context, item) ?: return null
        return Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, item.mimeType)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    fun buildShareIntent(context: Context, item: ScannedFileItem): Intent? {
        val uri = resolveContentUri(context, item) ?: return null
        return Intent(Intent.ACTION_SEND).apply {
            type = item.mimeType
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    private fun uniqueLocalTarget(dir: File, fileName: String): File =
        File(dir, uniqueFileName(fileName) { File(dir, it).exists() })
}
