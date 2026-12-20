package com.iniquity.leantorrent.storage

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import androidx.documentfile.provider.DocumentFile
import java.io.File
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

internal fun File.moveAtomicallyTo(target: File) {
    try {
        Files.move(
            toPath(),
            target.toPath(),
            StandardCopyOption.REPLACE_EXISTING,
            StandardCopyOption.ATOMIC_MOVE
        )
    } catch (_: AtomicMoveNotSupportedException) {
        Files.move(
            toPath(),
            target.toPath(),
            StandardCopyOption.REPLACE_EXISTING
        )
    }
}

internal fun Context.resolveDocumentDisplayName(uri: Uri, fallback: String): String {
    contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
        ?.use { cursor ->
            if (cursor.moveToFirst()) {
                val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0) {
                    val name = cursor.getString(idx)?.trim()
                    if (!name.isNullOrEmpty()) return name
                }
            }
        }
    return uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
        ?: fallback
}

private const val MAX_UNIQUE_NAME_ATTEMPTS = 100

internal fun uniqueFileName(name: String, exists: (String) -> Boolean): String {
    if (!exists(name)) return name
    val dot = name.lastIndexOf('.')
    val base = if (dot > 0) name.substring(0, dot) else name
    val ext = if (dot > 0) name.substring(dot) else ""
    for (counter in 1..MAX_UNIQUE_NAME_ATTEMPTS) {
        val candidate = "$base ($counter)$ext"
        if (!exists(candidate)) return candidate
    }
    return "$base (${System.currentTimeMillis()})$ext"
}

internal fun guessMimeType(fileName: String): String {
    val ext = fileName.substringAfterLast('.', "").lowercase()
    if (ext == "torrent") return "application/x-bittorrent"
    if (ext.isBlank()) return "application/octet-stream"
    return MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "application/octet-stream"
}

internal fun ContentResolver.copyToSafDocument(sourceUri: Uri, destDoc: DocumentFile): Boolean {
    return runCatching {
        val input = openInputStream(sourceUri) ?: error("Unable to open source stream")
        input.use { src ->
            val out = openOutputStream(destDoc.uri) ?: error("Unable to open destination stream")
            out.use { dst -> src.copyTo(dst) }
        }
        true
    }.getOrElse {
        destDoc.delete()
        false
    }
}

internal fun ContentResolver.copyFileToSafDocument(sourceFile: File, destDoc: DocumentFile): Boolean {
    return runCatching {
        sourceFile.inputStream().use { src ->
            val out = openOutputStream(destDoc.uri) ?: error("Unable to open SAF output stream")
            out.use { dst -> src.copyTo(dst) }
        }
        true
    }.getOrElse {
        destDoc.delete()
        false
    }
}
