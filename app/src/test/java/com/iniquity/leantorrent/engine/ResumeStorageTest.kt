package com.iniquity.leantorrent.engine

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ResumeStorageTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun writeListAndDeleteResumeFile_roundTripsCleanly() {
        val dir = tempFolder.newFolder("torrents")
        val hash = "0123456789abcdef0123456789abcdef01234567"
        val payload = byteArrayOf(10, 20, 30, 40)

        ResumeStorage.writeResumeFile(dir, hash, payload)
        File(dir, "ignored.resume.tmp").writeBytes(byteArrayOf(1))

        val files = ResumeStorage.listResumeFiles(dir)
        assertEquals(1, files.size)
        assertEquals("$hash.resume", files.first().name)
        assertArrayEquals(payload, files.first().readBytes())

        ResumeStorage.deleteResumeFile(dir, hash)
        assertFalse(ResumeStorage.resumeFile(dir, hash).exists())
        assertTrue(ResumeStorage.listResumeFiles(dir).isEmpty())
    }
}
