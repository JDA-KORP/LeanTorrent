package com.iniquity.leantorrent.engine

import com.iniquity.leantorrent.storage.moveAtomicallyTo
import java.io.File
import java.io.FileOutputStream

internal object ResumeStorage {

    private const val RESUME_EXTENSION = ".resume"
    private const val TEMP_EXTENSION = ".resume.tmp"

    fun resumeFile(dir: File, infoHash: String): File {
        return File(dir, "$infoHash$RESUME_EXTENSION")
    }

    fun writeResumeFile(dir: File, infoHash: String, bytes: ByteArray) {
        if (!dir.exists()) {
            dir.mkdirs()
        }
        val tmpFile = File(dir, "$infoHash$TEMP_EXTENSION")
        val targetFile = resumeFile(dir, infoHash)
        FileOutputStream(tmpFile).use { fos ->
            fos.write(bytes)
            fos.fd.sync()
        }
        if (!tmpFile.renameTo(targetFile)) {
            tmpFile.moveAtomicallyTo(targetFile)
        }
    }

    fun quarantineCorruptResumeFile(file: File) {
        runCatching {
            val corrupt = File(file.parentFile, "${file.name}.corrupt")
            if (corrupt.exists()) corrupt.delete()
            if (!file.renameTo(corrupt)) {
                file.delete()
            }
        }
    }

    fun listResumeFiles(dir: File): List<File> {
        if (!dir.exists() || !dir.isDirectory) return emptyList()
        return dir.listFiles { file ->
            file.isFile && file.name.endsWith(RESUME_EXTENSION)
        }?.toList().orEmpty()
    }

    fun deleteResumeFile(dir: File, infoHash: String) {
        resumeFile(dir, infoHash).delete()
        File(dir, "$infoHash$TEMP_EXTENSION").delete()
    }
}
