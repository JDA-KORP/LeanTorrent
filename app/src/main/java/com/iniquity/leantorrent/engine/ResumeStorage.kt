package com.iniquity.leantorrent.engine

import java.io.File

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
        tmpFile.writeBytes(bytes)
        if (!tmpFile.renameTo(targetFile)) {
            targetFile.writeBytes(bytes)
            tmpFile.delete()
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
