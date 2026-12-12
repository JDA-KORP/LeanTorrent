package com.iniquity.leantorrent.files

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import androidx.documentfile.provider.DocumentFile
import com.iniquity.leantorrent.engine.TorrentCategory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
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

    val opScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val importedTorrentIds = ConcurrentHashMap.newKeySet<String>()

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
                scanLocalDirectory(saveDir, saveDir, results, isPublicDownloads = false)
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
        isPublicDownloads: Boolean,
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
                scanLocalDirectory(root, child, out, isPublicDownloads, maxDepth, depth + 1)
            } else if (child.isFile) {
                val isTorrent = child.extension.equals("torrent", ignoreCase = true)
                if (isPublicDownloads && !isTorrent) continue
                val rel = child.relativeToOrNull(root)?.path ?: child.name
                val category = detectCategoryLabel(rel, isPublicDownloads)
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
                    categoryLabel = detectCategoryLabel(rel, isPublicDownloads = false),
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

    private fun detectCategoryLabel(relativePath: String, isPublicDownloads: Boolean): String {
        if (isPublicDownloads) return "Downloads"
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
                        if (read <= 0) break
                        digest.update(buffer, 0, read)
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
                        !trimmed.contains('/') &&
                        !trimmed.contains('\\')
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
            var movedCount = 0
            var skippedProtected = 0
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
                    if (src.renameTo(dest)) {
                        movedCount++
                    } else {
                        val copied = runCatching {
                            src.copyTo(dest, overwrite = false)
                            true
                        }.getOrElse {
                            dest.delete()
                            false
                        }
                        if (copied) {
                            if (src.delete()) {
                                movedCount++
                            } else {
                                dest.delete()
                            }
                        }
                    }
                } else if (item.safUri != null && !safTreeUri.isNullOrBlank()) {
                    val rootDoc = DocumentFile.fromTreeUri(context, Uri.parse(safTreeUri)) ?: continue
                    if (!rootDoc.canWrite()) {
                        error("SAF folder is not writable")
                    }
                    val targetDir = if (targetCategory == "Root") {
                        rootDoc
                    } else {
                        rootDoc.findFile(targetCategory)?.takeIf { it.isDirectory }
                            ?: rootDoc.createDirectory(targetCategory)
                            ?: continue
                    }
                    val srcDoc = DocumentFile.fromSingleUri(context, Uri.parse(item.safUri)) ?: continue
                    val created = targetDir.createFile(item.mimeType, item.name) ?: continue
                    val copied = runCatching {
                        val input = context.contentResolver.openInputStream(srcDoc.uri)
                            ?: error("Unable to open source stream")
                        val out = context.contentResolver.openOutputStream(created.uri)
                            ?: error("Unable to open destination stream")
                        input.use { srcStream ->
                            out.use { dstStream ->
                                srcStream.copyTo(dstStream)
                            }
                        }
                        true
                    }.getOrElse {
                        created.delete()
                        false
                    }
                    if (copied) {
                        if (srcDoc.delete()) {
                            movedCount++
                        } else {
                            created.delete()
                        }
                    }
                }
            }
            if (movedCount == 0 && skippedProtected > 0) {
                error("Active torrent files cannot be moved directly. Remove or stop the torrent first.")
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
                for (item in items) {
                    currentCoroutineContext().ensureActive()
                    val ok = when {
                        item.localPath != null -> {
                            val target = File(item.localPath)
                            if (isProtectedPath(target, protectedPaths)) {
                                skippedProtected++
                                false
                            } else {
                                target.delete()
                            }
                        }
                        item.safUri != null -> {
                            val doc = DocumentFile.fromSingleUri(context, Uri.parse(item.safUri))
                            doc != null && doc.canWrite() && doc.delete()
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

    private fun uniqueLocalTarget(dir: File, fileName: String): File {
        var candidate = File(dir, fileName)
        if (!candidate.exists()) return candidate
        val base = fileName.substringBeforeLast('.', fileName)
        val ext = fileName.substringAfterLast('.', "")
        var index = 1
        while (candidate.exists()) {
            val nextName = if (ext.isNotEmpty() && base != fileName) "$base ($index).$ext" else "$fileName ($index)"
            candidate = File(dir, nextName)
            index++
        }
        return candidate
    }

    private fun guessMimeType(name: String): String {
        val ext = name.substringAfterLast('.', "").lowercase()
        if (ext == "torrent") return "application/x-bittorrent"
        if (ext.isBlank()) return "application/octet-stream"
        return MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "application/octet-stream"
    }
}
