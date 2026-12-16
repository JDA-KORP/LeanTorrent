package com.iniquity.leantorrent

import android.Manifest
import android.net.Uri
import android.os.Build
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import com.iniquity.leantorrent.billing.BillingManager
import com.iniquity.leantorrent.billing.DebugTierOverride
import com.iniquity.leantorrent.engine.IpBlocklistManager
import com.iniquity.leantorrent.engine.ResumeStorage
import com.iniquity.leantorrent.engine.TorrentEngine
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.libtorrent4j.AddTorrentParams
import org.libtorrent4j.SessionManager
import org.libtorrent4j.TorrentInfo
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest

@RunWith(AndroidJUnit4::class)
class LeanTorrentInstrumentedTest {

    @get:Rule(order = 0)
    val permissionRule: GrantPermissionRule = if (Build.VERSION.SDK_INT >= 33) {
        GrantPermissionRule.grant(Manifest.permission.POST_NOTIFICATIONS)
    } else {
        GrantPermissionRule.grant()
    }

    @get:Rule(order = 1)
    val composeRule = createAndroidComposeRule<MainActivity>()

    private lateinit var workDir: File

    @Before
    fun setUp() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        workDir = File(context.cacheDir, "leantorrent_smoke_${System.nanoTime()}").apply {
            mkdirs()
        }
        BillingManager.setDebugOverride(DebugTierOverride.FREE)
    }

    @After
    fun tearDown() {
        BillingManager.setDebugOverride(DebugTierOverride.REAL)
        TorrentEngine.clearError()
        workDir.deleteRecursively()
    }

    @Test
    fun nativeEngineBoot_sessionManagerStartsAndStopsCleanly() {
        val session = SessionManager()
        session.start()
        try {
            assertTrue("SessionManager should be running after start()", session.isRunning)
        } finally {
            session.stop()
        }
        assertFalse("SessionManager should not be running after stop()", session.isRunning)
    }

    @Test
    fun syntheticTorrentAndMagnetParsing_validatesNameAndInfoHash() {
        val torrentBytes = buildSyntheticTorrentBytes(
            fileName = "leantorrent_smoke.bin",
            payload = ByteArray(1024) { (it % 251).toByte() },
        )
        val info = TorrentInfo.bdecode(torrentBytes)
        assertEquals("leantorrent_smoke.bin", info.name())
        val infoHash = info.infoHash().toHex().lowercase()
        assertEquals(40, infoHash.length)

        val magnet = "magnet:?xt=urn:btih:$infoHash&dn=leantorrent_smoke.bin"
        val parsed = AddTorrentParams.parseMagnetUri(magnet)
        assertEquals("leantorrent_smoke.bin", parsed.name)
        assertEquals(infoHash, parsed.infoHashes.v1.toHex().lowercase())
    }

    @Test
    fun pausePersistenceRegression_pausedTorrentRemainsPausedAfterSave() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        TorrentEngine.initialize(context)

        val torrentBytes = buildSyntheticTorrentBytes(
            fileName = "pause_regression.bin",
            payload = ByteArray(2048) { (it % 199).toByte() },
        )
        val expectedHash = TorrentInfo.bdecode(torrentBytes).infoHash().toHex().lowercase()
        val torrentFile = File(workDir, "pause_regression.torrent").apply {
            writeBytes(torrentBytes)
        }

        try {
            TorrentEngine.addTorrentFile(context, Uri.fromFile(torrentFile))

            val added = waitUntil(timeoutMs = 5_000L) {
                TorrentEngine.torrents.value.any { it.infoHash.equals(expectedHash, ignoreCase = true) }
            }
            assertTrue("Synthetic torrent was not added to TorrentEngine", added)

            val initial = TorrentEngine.torrents.value.first { it.infoHash.equals(expectedHash, ignoreCase = true) }
            if (!initial.isPaused) {
                TorrentEngine.togglePause(expectedHash)
            }

            val becamePaused = waitUntil(timeoutMs = 5_000L) {
                TorrentEngine.torrents.value
                    .firstOrNull { it.infoHash.equals(expectedHash, ignoreCase = true) }
                    ?.isPaused == true
            }
            assertTrue("Torrent should transition to paused state", becamePaused)

            TorrentEngine.saveAllResumeDataNow()
            val resumeDir = File(context.filesDir, "torrents")
            val resumeFile = ResumeStorage.resumeFile(resumeDir, expectedHash)
            val persisted = waitUntil(timeoutMs = 5_000L) { resumeFile.exists() && resumeFile.length() > 0L }
            assertTrue("Resume data should be persisted for paused torrent", persisted)

            val stillPaused = TorrentEngine.torrents.value
                .firstOrNull { it.infoHash.equals(expectedHash, ignoreCase = true) }
                ?.isPaused == true
            assertTrue("Torrent must remain paused after saving resume state", stillPaused)
        } finally {
            TorrentEngine.removeTorrent(expectedHash, deleteFiles = true)
        }
    }

    @Test
    fun malformedMagnetAndBlocklistParsing_handledGracefully() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        TorrentEngine.initialize(context)
        TorrentEngine.clearError()

        TorrentEngine.addMagnet("magnet:?xt=urn:btih:NOT_A_VALID_HASH")
        val gotError = waitUntil(timeoutMs = 3_000L) { TorrentEngine.lastError.value != null }
        assertTrue("Malformed magnet should report an error instead of crashing", gotError)

        val p2pRule = IpBlocklistManager.parseBlocklistLine("BadPeers:10.0.0.1-10.0.0.254")
        assertNotNull("Valid P2P blocklist line should parse", p2pRule)
        assertEquals("10.0.0.1", p2pRule?.startIp)
        assertEquals("10.0.0.254", p2pRule?.endIp)

        val cidrRule = IpBlocklistManager.parseBlocklistLine("192.168.10.0/24")
        assertNotNull("Valid CIDR blocklist line should parse", cidrRule)
        assertEquals("192.168.10.0", cidrRule?.startIp)
        assertEquals("192.168.10.255", cidrRule?.endIp)

        assertNull("Comment line should be ignored", IpBlocklistManager.parseBlocklistLine("# comment"))
    }

    @Test
    fun mainActivity_rendersTabsAndProControlOpensUpgradeDialogWhenFree() {
        val context = composeRule.activity
        val transfersTab = context.getString(R.string.tab_transfers)
        val filesTab = context.getString(R.string.tab_files)
        val settingsCd = context.getString(R.string.cd_settings)
        val chooseTierBtn = context.getString(R.string.settings_banner_choose_tier)
        val upgradeDialogTitle = context.getString(R.string.billing_dialog_title)

        composeRule.onAllNodesWithText(transfersTab).onFirst().assertIsDisplayed()
        composeRule.onAllNodesWithText(filesTab).onFirst().assertIsDisplayed()

        composeRule.onNodeWithContentDescription(settingsCd).performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithText(chooseTierBtn, substring = true).performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithText(upgradeDialogTitle).assertIsDisplayed()
    }

    private fun buildSyntheticTorrentBytes(fileName: String, payload: ByteArray): ByteArray {
        val pieceLength = 16384
        val sha1 = MessageDigest.getInstance("SHA-1").digest(payload)
        val out = ByteArrayOutputStream()
        fun writeAscii(s: String) = out.write(s.toByteArray(Charsets.US_ASCII))
        val nameBytes = fileName.toByteArray(Charsets.UTF_8)

        writeAscii("d4:infod")
        writeAscii("6:lengthi${payload.size}e")
        writeAscii("4:name${nameBytes.size}:")
        out.write(nameBytes)
        writeAscii("12:piece lengthi${pieceLength}e")
        writeAscii("6:pieces${sha1.size}:")
        out.write(sha1)
        writeAscii("ee")
        return out.toByteArray()
    }

    private fun waitUntil(timeoutMs: Long, condition: () -> Boolean): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (condition()) return true
            Thread.sleep(100L)
        }
        return condition()
    }
}
