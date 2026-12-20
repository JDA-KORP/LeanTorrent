package com.iniquity.leantorrent.engine

import android.content.Context
import android.net.Uri
import com.iniquity.leantorrent.storage.moveAtomicallyTo
import com.iniquity.leantorrent.storage.resolveDocumentDisplayName
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.libtorrent4j.swig.address
import org.libtorrent4j.swig.error_code
import org.libtorrent4j.swig.ip_filter
import java.io.BufferedInputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.io.PushbackInputStream
import java.net.HttpURLConnection
import java.net.Inet6Address
import java.net.InetAddress
import java.net.URL
import java.util.zip.GZIPInputStream

internal data class IpRangeRule(
    val startIp: String,
    val endIp: String
)

internal data class BlocklistLoadResult(
    val filter: ip_filter,
    val ruleCount: Int
)

internal data class BlocklistImportResult(
    val fileName: String,
    val ruleCount: Int,
    val filter: ip_filter
)

internal object IpBlocklistManager {

    private const val BLOCKLIST_FILENAME = "blocklist.p2p"
    private const val CONNECT_TIMEOUT_MS = 15_000
    private const val READ_TIMEOUT_MS = 15_000
    private const val USER_AGENT = "LeanTorrent"
    internal const val MAX_DECOMPRESSED_BYTES = 64L * 1024L * 1024L
    internal const val MAX_RULES = 500_000

    const val DEFAULT_BLOCKLIST_URL =
        "https://raw.githubusercontent.com/JDA-KORP/leantorrent-blocklist/main/blocklist.p2p.gz"

    fun blocklistFile(context: Context): File = File(context.filesDir, BLOCKLIST_FILENAME)

    suspend fun importBlocklist(context: Context, uri: Uri): Result<BlocklistImportResult> =
        withContext(Dispatchers.IO) {
            runCatching {
                val displayName = context.resolveDocumentDisplayName(uri, BLOCKLIST_FILENAME)
                val input = context.contentResolver.openInputStream(uri)
                    ?: error("Unable to open selected blocklist file")
                input.use { stream ->
                    importFromStreamInternal(context, stream, displayName)
                }
            }
        }

    suspend fun fetchFromUrl(context: Context, rawUrl: String): Result<BlocklistImportResult> =
        withContext(Dispatchers.IO) {
            runCatching {
                val urlString = rawUrl.trim()
                require(urlString.startsWith("https://", ignoreCase = true) ||
                    urlString.startsWith("http://", ignoreCase = true)) {
                    "Blocklist URL must start with https:// or http://"
                }
                val connection = (URL(urlString).openConnection() as HttpURLConnection).apply {
                    connectTimeout = CONNECT_TIMEOUT_MS
                    readTimeout = READ_TIMEOUT_MS
                    instanceFollowRedirects = true
                    requestMethod = "GET"
                    setRequestProperty("User-Agent", USER_AGENT)
                }
                try {
                    val code = connection.responseCode
                    if (code !in 200..299) {
                        error("HTTP $code while fetching blocklist")
                    }
                    val fileName = urlString.substringAfterLast('/').substringBefore('?')
                        .takeIf { it.isNotBlank() } ?: BLOCKLIST_FILENAME
                    connection.inputStream.use { stream ->
                        importFromStreamInternal(context, stream, fileName)
                    }
                } finally {
                    connection.disconnect()
                }
            }
        }

    private fun importFromStreamInternal(
        context: Context,
        inputStream: InputStream,
        fileName: String
    ): BlocklistImportResult {
        val targetFile = blocklistFile(context)
        val tempFile = File(context.filesDir, "$BLOCKLIST_FILENAME.tmp")
        try {
            openMaybeGzipStream(inputStream).use { plainStream ->
                tempFile.outputStream().use { out ->
                    copyBounded(plainStream, out, MAX_DECOMPRESSED_BYTES)
                }
            }
            val loaded = loadFilterFromFile(tempFile)
            if (loaded.ruleCount <= 0) {
                error("No valid IP blocklist rules found")
            }
            tempFile.moveAtomicallyTo(targetFile)
            return BlocklistImportResult(
                fileName = fileName,
                ruleCount = loaded.ruleCount,
                filter = loaded.filter
            )
        } catch (t: Throwable) {
            tempFile.delete()
            throw t
        }
    }

    internal fun copyBounded(
        input: InputStream,
        output: OutputStream,
        maxBytes: Long = MAX_DECOMPRESSED_BYTES
    ): Long {
        val buffer = ByteArray(16 * 1024)
        var total = 0L
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            total += read
            check(total <= maxBytes) {
                "Blocklist exceeds maximum allowed size (${maxBytes / (1024 * 1024)} MB)"
            }
            output.write(buffer, 0, read)
        }
        return total
    }

    internal fun openMaybeGzipStream(inputStream: InputStream): InputStream {
        val pushback = PushbackInputStream(BufferedInputStream(inputStream), 2)
        val header = ByteArray(2)
        val read = pushback.read(header)
        if (read > 0) {
            pushback.unread(header, 0, read)
        }
        val isGzip = read == 2 &&
            (header[0].toInt() and 0xFF) == 0x1F &&
            (header[1].toInt() and 0xFF) == 0x8B
        return if (isGzip) GZIPInputStream(pushback) else pushback
    }

    suspend fun loadActiveFilter(context: Context): BlocklistLoadResult =
        withContext(Dispatchers.IO) {
            loadFilterFromFile(blocklistFile(context))
        }

    private fun loadFilterFromFile(file: File): BlocklistLoadResult {
        if (!file.exists() || !file.isFile) {
            return BlocklistLoadResult(ip_filter(), 0)
        }
        val filter = ip_filter()
        val blockedFlag = ip_filter.access_flags.blocked.swigValue().toLong()
        val ec = error_code()
        var count = 0
        try {
            file.bufferedReader().use { reader ->
                while (count < MAX_RULES) {
                    val rawLine = reader.readLine() ?: break
                    val rule = parseBlocklistLine(rawLine) ?: continue
                    var startAddr: address? = null
                    var endAddr: address? = null
                    try {
                        ec.clear()
                        startAddr = address.from_string(rule.startIp, ec)
                        if (ec.value() != 0) continue
                        ec.clear()
                        endAddr = address.from_string(rule.endIp, ec)
                        if (ec.value() != 0) continue
                        val added = runCatching {
                            filter.add_rule(startAddr, endAddr, blockedFlag)
                        }.isSuccess
                        if (added) count++
                    } finally {
                        startAddr?.delete()
                        endAddr?.delete()
                    }
                }
            }
        } finally {
            runCatching { ec.delete() }
        }
        return BlocklistLoadResult(filter = filter, ruleCount = count)
    }

    suspend fun clearBlocklist(context: Context) = withContext(Dispatchers.IO) {
        blocklistFile(context).delete()
        File(context.filesDir, "$BLOCKLIST_FILENAME.tmp").delete()
        Unit
    }

    internal fun parseBlocklistLine(rawLine: String): IpRangeRule? {
        val trimmed = rawLine.trim()
        if (trimmed.isEmpty() ||
            trimmed.startsWith('#') ||
            trimmed.startsWith(';') ||
            trimmed.startsWith("//")
        ) {
            return null
        }

        // 1. Direct IP range: startIP-endIP
        if ('-' in trimmed) {
            parseRangeExpression(trimmed)?.let { return it }
            // 2. PeerGuardian format: Description:startIP-endIP
            val colonIdx = trimmed.lastIndexOf(':')
            if (colonIdx >= 0 && colonIdx + 1 < trimmed.length) {
                val candidate = trimmed.substring(colonIdx + 1).trim()
                parseRangeExpression(candidate)?.let { return it }
            }
            return null
        }

        // 3. CIDR notation: a.b.c.d/prefix
        if ('/' in trimmed) {
            val candidate = trimmed.substringBefore('#').trim()
            return parseIpv4Cidr(candidate)
        }

        // 4. Single IPv4 or IPv6 address
        val candidate = trimmed.substringBefore('#').trim()
        if (parseIpv4ToLong(candidate) != null || parseIpv6Bytes(candidate) != null) {
            return IpRangeRule(candidate, candidate)
        }
        return null
    }

    private fun parseRangeExpression(expr: String): IpRangeRule? {
        val dashIdx = expr.indexOf('-')
        if (dashIdx <= 0 || dashIdx + 1 >= expr.length) return null
        val start = expr.substring(0, dashIdx).trim()
        val end = expr.substring(dashIdx + 1).trim()

        val startNum = parseIpv4ToLong(start)
        val endNum = parseIpv4ToLong(end)
        if (startNum != null && endNum != null) {
            return if (startNum <= endNum) IpRangeRule(start, end) else null
        }

        val startV6 = parseIpv6Bytes(start)
        val endV6 = parseIpv6Bytes(end)
        if (startV6 != null && endV6 != null) {
            return if (compareUnsignedBytes(startV6, endV6) <= 0) IpRangeRule(start, end) else null
        }
        return null
    }

    private fun parseIpv4Cidr(cidr: String): IpRangeRule? {
        val slashIdx = cidr.indexOf('/')
        if (slashIdx <= 0 || slashIdx + 1 >= cidr.length) return null
        val ipPart = cidr.substring(0, slashIdx).trim()
        val prefix = cidr.substring(slashIdx + 1).trim().toIntOrNull() ?: return null
        if (prefix !in 0..32) return null
        val ipNum = parseIpv4ToLong(ipPart) ?: return null

        val mask = if (prefix == 0) 0L else (0xFFFFFFFFL shl (32 - prefix)) and 0xFFFFFFFFL
        val network = ipNum and mask
        val broadcast = network or (mask.inv() and 0xFFFFFFFFL)
        return IpRangeRule(longToIpv4(network), longToIpv4(broadcast))
    }

    private fun parseIpv4ToLong(ip: String): Long? {
        if (ip.isEmpty() || ip.length > 15) return null
        var result = 0L
        var octet = 0
        var digits = 0
        var dots = 0
        for (i in 0 until ip.length) {
            val ch = ip[i]
            if (ch == '.') {
                if (digits == 0 || dots >= 3) return null
                result = (result shl 8) or octet.toLong()
                octet = 0
                digits = 0
                dots++
            } else if (ch in '0'..'9') {
                octet = octet * 10 + (ch - '0')
                digits++
                if (octet > 255 || digits > 3) return null
            } else {
                return null
            }
        }
        if (dots != 3 || digits == 0) return null
        return (result shl 8) or octet.toLong()
    }

    private fun longToIpv4(value: Long): String {
        val b1 = (value shr 24) and 0xFF
        val b2 = (value shr 16) and 0xFF
        val b3 = (value shr 8) and 0xFF
        val b4 = value and 0xFF
        return "$b1.$b2.$b3.$b4"
    }

    private fun isValidIpv6Literal(ip: String): Boolean {
        if (ip.length < 2 || ':' !in ip) return false
        return ip.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' || it == ':' || it == '.' }
    }

    private fun parseIpv6Bytes(ip: String): ByteArray? {
        if (!isValidIpv6Literal(ip)) return null
        val addr = runCatching { InetAddress.getByName(ip) }.getOrNull() as? Inet6Address ?: return null
        return addr.address
    }

    private fun compareUnsignedBytes(a: ByteArray, b: ByteArray): Int {
        val len = minOf(a.size, b.size)
        for (i in 0 until len) {
            val diff = (a[i].toInt() and 0xFF) - (b[i].toInt() and 0xFF)
            if (diff != 0) return diff
        }
        return a.size.compareTo(b.size)
    }
}
