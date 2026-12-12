package com.iniquity.leantorrent.engine

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.documentfile.provider.DocumentFile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.libtorrent4j.TorrentBuilder
import java.io.File
import java.util.UUID

enum class PieceSizeOption(val label: String, val bytes: Int) {
    AUTO("Auto", 0),
    KB_256("256 KB", 256 * 1024),
    KB_512("512 KB", 512 * 1024),
    MB_1("1 MB", 1024 * 1024),
    MB_4("4 MB", 4 * 1024 * 1024)
}

data class CreatedTorrentResult(
    val torrentFile: File,
    val displayName: String,
    val totalBytes: Long,
    val stagingDir: File? = null,
    val stagedPayload: File? = null
)

object TorrentCreator {

    private const val STAGING_ROOT = "torrent_creator_staging"
    private const val STAGING_TTL_MS = 2 * 60 * 60 * 1000L

    fun cleanupStaging(stagingDir: File?) {
        runCatching { stagingDir?.deleteRecursively() }
    }

    suspend fun preparePayloadForSeeding(
        result: CreatedTorrentResult,
        defaultSaveDir: File
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val payload = result.stagedPayload ?: return@runCatching
            check(payload.exists()) { "Staged payload no longer exists" }
            defaultSaveDir.mkdirs()
            val target = File(defaultSaveDir, payload.name)
            if (!target.exists()) {
                if (!payload.renameTo(target)) {
                    val tempTarget = File(defaultSaveDir, ".staging_${UUID.randomUUID()}_${payload.name}")
                    try {
                        payload.copyRecursively(tempTarget, overwrite = true)
                        check(tempTarget.renameTo(target)) { "Failed to finalize staged payload" }
                    } catch (t: Throwable) {
                        withContext(NonCancellable) {
                            runCatching { tempTarget.deleteRecursively() }
                        }
                        throw t
                    }
                }
            }
            withContext(NonCancellable) {
                cleanupStaging(result.stagingDir)
            }
        }
    }

    suspend fun createFromSaf(
        context: Context,
        sourceUri: Uri,
        isTree: Boolean,
        defaultSaveDir: File,
        trackers: List<String>,
        pieceSize: PieceSizeOption,
        comment: String,
        isPrivate: Boolean
    ): Result<CreatedTorrentResult> = withContext(Dispatchers.IO) {
        val stagingParent = File(context.cacheDir, STAGING_ROOT).apply { mkdirs() }
        // Clean only expired staging folders so concurrent or open sheets aren't disrupted
        val cutoff = System.currentTimeMillis() - STAGING_TTL_MS
        stagingParent.listFiles()?.forEach { old ->
            if (old.isDirectory && old.lastModified() < cutoff) {
                runCatching { old.deleteRecursively() }
            }
        }
        val stagingDir = File(stagingParent, UUID.randomUUID().toString()).apply { mkdirs() }
        var succeeded = false
        try {
            defaultSaveDir.mkdirs()
            val stagedRoot = if (isTree) {
                val treeDoc = DocumentFile.fromTreeUri(context, sourceUri)
                    ?: error("Unable to open selected folder")
                val folderName = sanitizeName(treeDoc.name ?: "torrent_bundle")
                val destDir = File(stagingDir, folderName)
                copyDocumentTree(context, treeDoc, destDir)
                destDir
            } else {
                val fileName = resolveDocumentName(context, sourceUri)
                val destFile = File(stagingDir, fileName)
                context.contentResolver.openInputStream(sourceUri)?.use { input ->
                    destFile.outputStream().use { out -> input.copyTo(out) }
                } ?: error("Unable to read selected file")
                destFile
            }

            currentCoroutineContext().ensureActive()
            val totalBytes = stagedRoot.walkTopDown().filter { it.isFile }.sumOf { it.length() }
            check(totalBytes > 0L) { "Selected source contains no files" }

            val builder = TorrentBuilder()
                .path(stagedRoot)
                .pieceSize(pieceSize.bytes)
                .creator("LeanTorrent")
                .setPrivate(isPrivate)

            trackers
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .forEachIndexed { idx, tracker ->
                    builder.addTracker(tracker, idx)
                }

            if (comment.isNotBlank()) {
                builder.comment(comment.trim())
            }

            currentCoroutineContext().ensureActive()
            val built = builder.generate()
            val bytes = built.entry().bencode()
            val outFile = File(defaultSaveDir, "${stagedRoot.name}.torrent")
            outFile.writeBytes(bytes)

            succeeded = true
            Result.success(
                CreatedTorrentResult(
                    torrentFile = outFile,
                    displayName = stagedRoot.name,
                    totalBytes = totalBytes,
                    stagingDir = stagingDir,
                    stagedPayload = stagedRoot
                )
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            Result.failure(t)
        } finally {
            if (!succeeded) {
                cleanupStaging(stagingDir)
            }
        }
    }

    private suspend fun copyDocumentTree(context: Context, source: DocumentFile, targetDir: File) {
        currentCoroutineContext().ensureActive()
        targetDir.mkdirs()
        for (child in source.listFiles()) {
            currentCoroutineContext().ensureActive()
            val childName = sanitizeName(child.name ?: continue)
            if (child.isDirectory) {
                copyDocumentTree(context, child, File(targetDir, childName))
            } else if (child.isFile) {
                val dest = File(targetDir, childName)
                val input = context.contentResolver.openInputStream(child.uri)
                    ?: error("Unable to read ${child.name}")
                input.use { src ->
                    dest.outputStream().use { out -> src.copyTo(out) }
                }
            }
        }
    }

    private fun resolveDocumentName(context: Context, uri: Uri): String {
        val queried = context.contentResolver.query(
            uri,
            arrayOf(OpenableColumns.DISPLAY_NAME),
            null,
            null,
            null
        )?.use { cursor ->
            if (cursor.moveToFirst()) {
                val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0) cursor.getString(idx) else null
            } else {
                null
            }
        }
        return sanitizeName(queried ?: uri.lastPathSegment ?: "shared_file")
    }

    private fun sanitizeName(raw: String): String {
        return raw.replace(Regex("[\\\\/:*?\"<>|]"), "_").ifBlank { "torrent_item" }
    }
}
