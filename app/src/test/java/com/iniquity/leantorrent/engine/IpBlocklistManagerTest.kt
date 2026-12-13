package com.iniquity.leantorrent.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.GZIPOutputStream

class IpBlocklistManagerTest {

    @Test
    fun parsesPeerGuardianFormatIncludingColonsInDescription() {
        assertEquals(
            IpRangeRule("1.2.3.0", "1.2.3.255"),
            IpBlocklistManager.parseBlocklistLine("Some Range:1.2.3.0-1.2.3.255")
        )
        assertEquals(
            IpRangeRule("192.168.1.10", "192.168.1.20"),
            IpBlocklistManager.parseBlocklistLine("Org: Group: Name : 192.168.1.10-192.168.1.20")
        )
    }

    @Test
    fun parsesDirectRangeAndSingleIps() {
        assertEquals(
            IpRangeRule("10.0.0.1", "10.0.0.50"),
            IpBlocklistManager.parseBlocklistLine("10.0.0.1-10.0.0.50")
        )
        assertEquals(
            IpRangeRule("8.8.8.8", "8.8.8.8"),
            IpBlocklistManager.parseBlocklistLine("8.8.8.8 # dns")
        )
        assertEquals(
            IpRangeRule("2001:db8::1", "2001:db8::1"),
            IpBlocklistManager.parseBlocklistLine("2001:db8::1")
        )
    }

    @Test
    fun parsesIpv4CidrNotations() {
        assertEquals(
            IpRangeRule("1.2.3.0", "1.2.3.255"),
            IpBlocklistManager.parseBlocklistLine("1.2.3.0/24")
        )
        assertEquals(
            IpRangeRule("192.168.1.5", "192.168.1.5"),
            IpBlocklistManager.parseBlocklistLine("192.168.1.5/32")
        )
        assertEquals(
            IpRangeRule("0.0.0.0", "255.255.255.255"),
            IpBlocklistManager.parseBlocklistLine("0.0.0.0/0")
        )
    }

    @Test
    fun ignoresCommentsBlankAndMalformedLines() {
        assertNull(IpBlocklistManager.parseBlocklistLine(""))
        assertNull(IpBlocklistManager.parseBlocklistLine("   # comment"))
        assertNull(IpBlocklistManager.parseBlocklistLine("; semicolon comment"))
        assertNull(IpBlocklistManager.parseBlocklistLine("// slash comment"))
        assertNull(IpBlocklistManager.parseBlocklistLine("10.0.0.50-10.0.0.1"))
        assertNull(IpBlocklistManager.parseBlocklistLine("2001:db8::10-2001:db8::1"))
        assertEquals(
            IpRangeRule("2001:db8::1", "2001:db8::10"),
            IpBlocklistManager.parseBlocklistLine("2001:db8::1-2001:db8::10")
        )
        assertNull(IpBlocklistManager.parseBlocklistLine("999.1.2.3/24"))
        assertNull(IpBlocklistManager.parseBlocklistLine("1.2.3.0/33"))
        assertNull(IpBlocklistManager.parseBlocklistLine("not-an-ip"))
    }

    @Test
    fun openMaybeGzipStreamDecompressesGzipAndPassesPlainText() {
        val sample = "Test Range:1.2.3.0-1.2.3.255\n10.0.0.0/8\n"
        val gzBytes = ByteArrayOutputStream().use { baos ->
            GZIPOutputStream(baos).use { it.write(sample.toByteArray(Charsets.UTF_8)) }
            baos.toByteArray()
        }

        val decompressed = IpBlocklistManager.openMaybeGzipStream(ByteArrayInputStream(gzBytes))
            .bufferedReader(Charsets.UTF_8)
            .use { it.readText() }
        assertEquals(sample, decompressed)

        val plain = IpBlocklistManager.openMaybeGzipStream(
            ByteArrayInputStream(sample.toByteArray(Charsets.UTF_8))
        ).bufferedReader(Charsets.UTF_8).use { it.readText() }
        assertEquals(sample, plain)
    }

    @Test
    fun copyBounded_succeedsWithinLimitAndThrowsWhenExceeded() {
        val data = ByteArray(1024) { 0x41 }
        val out = ByteArrayOutputStream()
        val copied = IpBlocklistManager.copyBounded(
            input = ByteArrayInputStream(data),
            output = out,
            maxBytes = 1024L
        )
        assertEquals(1024L, copied)
        assertEquals(1024, out.size())

        val oversized = ByteArray(1025) { 0x42 }
        var threw = false
        try {
            IpBlocklistManager.copyBounded(
                input = ByteArrayInputStream(oversized),
                output = ByteArrayOutputStream(),
                maxBytes = 1024L
            )
        } catch (_: IllegalStateException) {
            threw = true
        }
        org.junit.Assert.assertTrue("Expected IllegalStateException when stream exceeds maxBytes", threw)
    }
}
