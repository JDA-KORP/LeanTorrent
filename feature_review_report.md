# LeanTorrent (`com.iniquity.leantorrent`) — Feature Completeness & Integration Review

**Review Scope:** Read-only end-to-end feature completeness, entitlement gating, and release-readiness verification across `MainActivity.kt`, `TorrentEngine.kt`, `TorrentForegroundService.kt`, `ResumeStorage.kt`, `IpBlocklistManager.kt`, `BillingManager.kt`, `BillingSecurity.kt`, `FileScannerRepository.kt`, `TorrentCreator.kt`, `TorrentClassifier.kt`, `IconManager.kt`, Compose UI screens, `AndroidManifest.xml`, `res/xml/file_paths.xml`, `proguard-rules.pro`, and `app/build.gradle.kts`.

---

## 1. Feature Status Matrix

### Area 1: Core BitTorrent Engine & Transfer Controls

| Feature | Status | Primary Files | Gaps / Edge Cases |
|---|---|---|---|
| Magnet link ingestion | **Complete** | `MainActivity.kt`, `LeanTorrentScreen.kt`, `TorrentEngine.kt` | Supports `ACTION_VIEW` (`magnet`), clipboard detection, manual dialog entry, hash/name resolution, and guard checks. |
| `.torrent` file import (Picker & `ACTION_VIEW`) | **Complete** | `MainActivity.kt`, `TorrentEngine.kt`, `AndroidManifest.xml` | `OpenDocument` picker & `ACTION_VIEW` work; rotation duplicate-import prevented (`savedInstanceState == null` + clearing `intent.action` / `intent.data`). Minor MIME gap: `AndroidManifest.xml:38-40` omits `application/octet-stream` for `ACTION_VIEW`. |
| DHT / PeX / LSD | **Partially Wired** | `TorrentEngine.kt`, `SettingsDialog.kt` | `enable_dht` and `enable_lsd` are explicitly set in `buildSettingsPack` (`TorrentEngine.kt:566-567`), but `enable_pex` is not explicitly set (relies on libtorrent4j default) and `SettingsDialog.kt:660-680` renders static `"ON"` badges with no user toggles. |
| Protocol Encryption | **Missing** | `TorrentEngine.kt`, `EnginePreferences.kt`, `SettingsDialog.kt` | No `in_enc_policy`, `out_enc_policy`, `allowed_enc_level`, or `prefer_rc4` configuration exists; relies entirely on libtorrent4j defaults. |
| Sequential download toggle | **Complete** | `TorrentEngine.kt`, `TorrentDetailsSheet.kt`, `LeanTorrentScreen.kt` | Toggles `TorrentFlags.SEQUENTIAL_DOWNLOAD` and prioritizes first/last 5% edge pieces (`prioritizeEdgePieces`). |
| Per-file selection & priority controls | **Complete** | `TorrentEngine.kt`, `TorrentDetailsSheet.kt` | Binary include (`Priority.DEFAULT`) / skip (`Priority.IGNORE`) checkboxes with resume save. (Granular `LOW`/`HIGH`/`TOP` priority levels are not exposed.) |
| Bandwidth limits & integer-overflow safety | **Partially Wired** | `TorrentEngine.kt`, `TorrentDetailsSheet.kt` | **Overflow fixed:** `TorrentEngineHelpers.clampRateLimitBytesPerSec` clamps `0..1_048_576` KB/s using `Long` math. **Per-torrent limits:** Complete (Patron-gated). **Global limits:** Missing (`download_rate_limit` / `upload_rate_limit` on `SettingsPack` are not implemented). |
| Background `dataSync` service & `PendingIntent` safety | **Complete** | `TorrentForegroundService.kt`, `AndroidManifest.xml`, `MainActivity.kt` | `foregroundServiceType="dataSync"`, Android 15 `onTimeout` graceful shutdown, `FLAG_IMMUTABLE` + `getForegroundService` on API 26+, `POST_NOTIFICATIONS` runtime request on API 33+. |
| `ResumeStorage` state restoration | **Complete** | `ResumeStorage.kt`, `TorrentEngine.kt`, `MainActivity.kt` | Atomic `.resume.tmp` -> `.resume` swaps, single-threaded `resumeWriteDispatcher`, 15s periodic saves + `ON_STOP` flush, `read_resume_data_ex` + `async_add_torrent` restoration. |

### Area 2: Modern Android Storage (SAF) & Auto-Sort

| Feature | Status | Primary Files | Gaps / Edge Cases |
|---|---|---|---|
| SAF tree URI persistence | **Complete** | `MainActivity.kt`, `TorrentEngine.kt`, `EnginePreferences.kt` | Calls `takePersistableUriPermission` (R/W), persists URI in DataStore, and validates `persistedUriPermissions` + `canWrite()` before export. |
| Internal + SD card support (no `MANAGE_EXTERNAL_STORAGE`) | **Complete** | `AndroidManifest.xml`, `TorrentEngine.kt` | Zero `MANAGE_EXTERNAL_STORAGE`. Downloads to app-scoped `externalMediaDirs` and exports completed payloads via `DocumentFile` SAF tree. |
| Post-download category auto-sorting | **Partially Wired** | `TorrentClassifier.kt`, `TorrentEngine.kt` | Local move + SAF subfolder export work for `VIDEO`, `AUDIO`, `GAMES`, `BOOKS`, `OTHER`. **`Software` and `Archives` categories are Missing** (`.exe`/`.msi`/`.apk`/`.dmg`/`.appimage` map to `GAMES`; `.zip`/`.7z`/`.rar` fall into `OTHER`). |
| `Priority.IGNORE` exclusion during SAF export | **Complete** | `TorrentEngine.kt`, `TorrentClassifier.kt` | `exportToSafIfConfigured` collects `Priority.IGNORE` indices and filters via `filterExportableRelativePaths` before copying. |

### Area 3: Network, Battery & IP Blocklist Guards

| Feature | Status | Primary Files | Gaps / Edge Cases |
|---|---|---|---|
| VPN interface binding (`tun0` / active VPN check) | **Partially Wired** | `TorrentEngine.kt`, `SettingsDialog.kt`, `LeanTorrentScreen.kt` | Manual `outgoing_interfaces` binding works, but **active VPN network verification (`TRANSPORT_VPN` / `NetworkInterface` check) is Missing**—UI pill shows `"VPN: $outgoingInterfaces"` even if the interface is down. |
| Wi-Fi-only guard | **Complete** | `TorrentEngine.kt`, `SettingsDialog.kt` | Pro-gated. Uses `ConnectivityManager.registerDefaultNetworkCallback` (`TRANSPORT_WIFI` + `NET_CAPABILITY_NOT_METERED`) with automatic pause/resume. |
| Low-battery pause threshold | **Complete** | `TorrentEngine.kt`, `SettingsDialog.kt` | Pro-gated. Monitors `ACTION_BATTERY_CHANGED` (`batteryPercent`, `!isCharging`) with configurable 5%–50% threshold and automatic pause/resume. |
| PeerGuardian (`.p2p`, `.gz`) & CIDR parsing | **Complete** | `IpBlocklistManager.kt` | Detects gzip magic bytes (`0x1F 0x8B`), parses `start-end`, `Desc:start-end`, IPv4 CIDR, and single IPv4/IPv6. Minor gap: IPv6 CIDR prefixes are not parsed. |
| Bounded stream/decompression memory safety | **Complete** | `IpBlocklistManager.kt` | Enforces `MAX_DECOMPRESSED_BYTES = 64 MiB` in `copyBounded` and `MAX_RULES = 500_000` in `loadFilterFromFile`, using atomic temp-file swap. |
| Native SWIG `address` cleanup | **Complete** | `IpBlocklistManager.kt` | Explicitly calls `startAddr?.delete()` and `endAddr?.delete()` in `finally` on every parsed rule. |
| Default GitHub mirror integration | **Complete** | `IpBlocklistManager.kt`, `EnginePreferences.kt`, `TorrentEngine.kt`, `SettingsDialog.kt` | `DEFAULT_BLOCKLIST_URL` points to `https://raw.githubusercontent.com/JDA-KORP/leantorrent-blocklist/main/blocklist.p2p.gz` with optional 7-day auto-update. |

### Area 4: Pro & Patron Paid Features + Billing Verification

| Feature | Status | Primary Files | Gaps / Edge Cases |
|---|---|---|---|
| Built-in File Manager & Storage Scanner | **Complete** | `FileManagerScreen.kt`, `FileScannerRepository.kt`, `LeanTorrentScreen.kt` | Pro-gated UI & tab badge. Scans `defaultSavePath` + `safTreeUri`, supports `.torrent` import/cleanup, batch Move/Rename/Delete (protected against active torrents), Open/Share, and SHA-256 checksums. Minor: in-memory `IMPORTED` badge resets on restart. |
| Create `.torrent` workflow + direct seeding | **Complete** | `TorrentCreator.kt`, `CreateTorrentSheet.kt`, `LeanTorrentScreen.kt`, `MainActivity.kt` | Patron-gated. Copies SAF file/tree to staging, hashes via `TorrentBuilder`, writes `.torrent`, moves payload to `defaultSaveDir`, and starts seeding via `addTorrentFile`. |
| Per-torrent upload/download speed limits | **Complete** | `TorrentDetailsSheet.kt`, `TorrentEngine.kt`, `MainActivity.kt` | Patron-gated in UI and engine (`BillingManager.isPatron.value`), clamped against overflow, persisted in resume data, and cleared on Patron lapse. |
| AMOLED dark theme, accent palettes & custom launcher icons | **Complete** | `Theme.kt`, `IconManager.kt`, `SettingsDialog.kt`, `MainActivity.kt`, `AndroidManifest.xml` | AMOLED gated on Pro; 4 Patron accent palettes + 4 `<activity-alias>` launcher icons gated on Patron with automatic lapse reset to `DEFAULT`. |
| Google Play Billing verification, acknowledgment, lapse recovery & 7-tap unlock | **Partially Wired / Broken** | `BillingManager.kt`, `BillingSecurity.kt`, `SettingsDialog.kt` | **Critical blocker:** `PLAY_LICENSE_KEY_BASE64 = ""` (`BillingManager.kt:61`) causes all real Play purchases to fail signature verification. Acknowledgment, offline cache + lapse recovery, and 7-tap `PLAY_REVIEW_PATRON` unlock are complete. |

### Area 5: Planned Enhancements & Release Hygiene

| Feature | Status | Primary Files | Gaps / Edge Cases |
|---|---|---|---|
| Native `.zip` / `.7z` archive extraction | **Missing** | `FileManagerScreen.kt`, `FileScannerRepository.kt` | Cleanly unstarted (zero references to zip/7z/extract in Kotlin sources). |
| Release hygiene (`bundleRelease`) | **Complete** | `AndroidManifest.xml`, `file_paths.xml`, `proguard-rules.pro`, `app/build.gradle.kts` | `compileSdk`/`targetSdk = 36`, `minSdk = 26`, `versionCode = 17`, `arm64-v8a`, `isMinifyEnabled = true`, `isShrinkResources = true`, `libtorrent4j` ProGuard keep rules, scoped `FileProvider` `Downloads/` paths, and no hardcoded local machine paths. |

---

## 2. Detailed Findings & Suggested Fixes

### Critical

#### CRIT-01: Empty Play Billing RSA Public Key Blocks All Real Purchases
- **Location:** `app/src/main/java/com/iniquity/leantorrent/billing/BillingManager.kt:61, 331-339` and `app/src/main/java/com/iniquity/leantorrent/billing/BillingSecurity.kt:20-22`
- **Problem & Failure Scenario:** `PLAY_LICENSE_KEY_BASE64` is hardcoded to `""`, and `BillingSecurity.verifyPurchase()` immediately returns `false` when `base64PublicKey.isBlank()`. In production Play Store builds, every purchase and `queryExistingPurchases()` check fails with `"Purchase signature verification failed"`, preventing paying users from unlocking Pro or Patron.
- **Suggested Fix:** Inject the Play Console Base64 RSA public key via `local.properties` / environment variable into `BuildConfig.PLAY_BILLING_PUBLIC_KEY` (and validate it is non-blank for `bundleRelease` tasks):
  ```kotlin
  // app/build.gradle.kts (inside defaultConfig)
  val playLicenseKey = System.getenv("PLAY_BILLING_PUBLIC_KEY")
      ?: localProps.getProperty("playBillingPublicKey")
      ?: ""
  buildConfigField("String", "PLAY_BILLING_PUBLIC_KEY", "\"$playLicenseKey\"")

  // BillingManager.kt:61
  private const val PLAY_LICENSE_KEY_BASE64 = BuildConfig.PLAY_BILLING_PUBLIC_KEY
  ```

---

### High

#### HIGH-01: Missing `Software` and `Archives` Auto-Sort Categories
- **Location:** `app/src/main/java/com/iniquity/leantorrent/engine/TorrentClassifier.kt:7-13, 25-28`
- **Problem & Failure Scenario:** `TorrentCategory` only defines `VIDEO`, `AUDIO`, `GAMES`, `BOOKS`, and `OTHER`. Desktop/Android installer extensions (`exe`, `msi`, `apk`, `xapk`, `dmg`, `appimage`) are grouped into `gameExtensions`, and archive formats (`.zip`, `.7z`, `.rar`, `.tar`, `.gz`) fall through to `OTHER`. Completed software installers or archives are sorted into `Games/` or `Other/` instead of `Software/` and `Archives/`.
- **Suggested Fix:** Add `SOFTWARE("Software")` and `ARCHIVES("Archives")` to `TorrentCategory` and separate installer/archive extensions from `gameExtensions`:
  ```kotlin
  enum class TorrentCategory(val folderName: String) {
      VIDEO("Video"),
      AUDIO("Audio"),
      BOOKS("Books"),
      GAMES("Games"),
      SOFTWARE("Software"),
      ARCHIVES("Archives"),
      OTHER("Other");
  }
  ```
  Update `classify()` scoring in `TorrentClassifier.kt` to check `softwareExtensions` (e.g., `apk`, `xapk`, `exe`, `msi`, `dmg`, `appimage`, `deb`, `rpm`) and `archiveExtensions` (e.g., `zip`, `7z`, `rar`, `tar`, `gz`, `xz`) while keeping `gameCueRegex` overrides for game repacks (`setup.exe` + `repack`/`fitgirl`/`codex`).

---

### Medium

#### MED-01: Active VPN Interface Not Verified at Runtime
- **Location:** `app/src/main/java/com/iniquity/leantorrent/engine/TorrentEngine.kt:570-577, 1017-1025` and `app/src/main/java/com/iniquity/leantorrent/ui/LeanTorrentScreen.kt:512, 531`
- **Problem & Failure Scenario:** `TorrentEngine` passes `outgoingInterfaces` (e.g., `tun0`) directly to `settings_pack.string_types.outgoing_interfaces`, and the UI displays `"VPN: $outgoingInterfaces"` whenever the string is non-blank. It never checks `ConnectivityManager` for `NetworkCapabilities.TRANSPORT_VPN` or `NetworkInterface.getByName(...)?.isUp == true`, so the user gets no warning or guard state when the VPN tunnel disconnects or is misnamed.
- **Suggested Fix:** Track `isVpnActive` inside `TorrentEngine`'s `NetworkCallback` (`allNetworks` check for `NET_CAPABILITY_NOT_VPN` absence / `TRANSPORT_VPN` presence) and surface `"VPN: $outgoingInterfaces (Down)"` or pause transfers when `outgoingInterfaces.isNotBlank() && !isVpnActive`.

#### MED-02: Missing Global Bandwidth Limits (`download_rate_limit` / `upload_rate_limit`)
- **Location:** `app/src/main/java/com/iniquity/leantorrent/engine/TorrentEngine.kt:148-159, 564-579` and `app/src/main/java/com/iniquity/leantorrent/engine/EnginePreferences.kt`
- **Problem & Failure Scenario:** Per-torrent speed limits are fully implemented (Patron-gated), but there are no global session-level `download_rate_limit` or `upload_rate_limit` settings in `EngineSettings`, `EnginePreferences`, `buildSettingsPack()`, or `SettingsDialog`. Users running multiple torrents cannot cap total aggregate bandwidth.
- **Suggested Fix:** Add `globalDownloadLimitKBps: Int = 0` and `globalUploadLimitKBps: Int = 0` to `EngineSettings` and `EnginePreferences`, apply `TorrentEngineHelpers.clampRateLimitBytesPerSec(...)` to `settings_pack.int_types.download_rate_limit` and `upload_rate_limit` in `buildSettingsPack()` / `sessionManager.applySettings(...)`, and expose inputs in `SettingsDialog.kt`.

#### MED-03: Protocol Encryption Settings Not Exposed or Configured
- **Location:** `app/src/main/java/com/iniquity/leantorrent/engine/TorrentEngine.kt:564-579` and `app/src/main/java/com/iniquity/leantorrent/ui/SettingsDialog.kt`
- **Problem & Failure Scenario:** `buildSettingsPack()` does not configure `in_enc_policy`, `out_enc_policy`, or `allowed_enc_level`, and `SettingsDialog.kt` has no protocol encryption selector. Users on ISP-throttled networks cannot require or prefer encrypted peer connections.
- **Suggested Fix:** Add an `encryptionMode` preference (`ENABLED`, `FORCED`, `DISABLED`) backed by `EnginePreferences`, map it to `settings_pack.int_types.in_enc_policy` / `out_enc_policy` (`pe_enabled`, `pe_forced`, `pe_disabled`), and expose a selector in `SettingsDialog.kt`.

#### MED-04: `enable_pex` Implicit in `buildSettingsPack` & Protocol Toggles Read-Only
- **Location:** `app/src/main/java/com/iniquity/leantorrent/engine/TorrentEngine.kt:564-569` and `app/src/main/java/com/iniquity/leantorrent/ui/SettingsDialog.kt:660-680`
- **Problem & Failure Scenario:** `EngineSettings` defines `dhtEnabled`, `lsdEnabled`, and `pexEnabled`, yet `buildSettingsPack()` hardcodes `enable_dht` and `enable_lsd` to `true`, never sets `enable_pex` (though `settings_pack.bool_types` or `dht_settings` handles defaults), and `SettingsDialog.kt` only shows static `"DHT: ON"` / `"LSD: ON"` / `"PEX: ON"` badges.
- **Suggested Fix:** Wire `settings.dhtEnabled` and `settings.lsdEnabled` into `buildSettingsPack()` and `sessionManager.applySettings(...)` (and add user toggles in `SettingsDialog.kt` if configurable discovery is desired).

---

### Low

#### LOW-01: `ACTION_VIEW` `.torrent` Filter Omits `application/octet-stream`
- **Location:** `app/src/main/AndroidManifest.xml:34-41`
- **Problem & Failure Scenario:** Some Android file managers and browsers dispatch `.torrent` files with `mimeType="application/octet-stream"` instead of `application/x-bittorrent`. While the in-app `OpenDocument` picker (`MainActivity.kt:162`) accepts both, external `ACTION_VIEW` intents with `application/octet-stream` will not match `MainActivity`'s intent filter.
- **Suggested Fix:** Add `<data android:mimeType="application/octet-stream" android:pathPattern=".*\\.torrent" />` (with `host="*"` for `file`/`content`) or keep `application/x-bittorrent` plus path-pattern matching for `.torrent` files.

#### LOW-02: IPv6 CIDR Rules Ignored in `IpBlocklistManager` & In-Memory `importedTorrentIds`
- **Location:** `app/src/main/java/com/iniquity/leantorrent/engine/IpBlocklistManager.kt:237-240` and `app/src/main/java/com/iniquity/leantorrent/files/FileScannerRepository.kt:49`
- **Problem & Failure Scenario:** `IpBlocklistManager.parseBlocklistLine` only calls `parseIpv4Cidr`, silently skipping IPv6 CIDR entries; `FileScannerRepository.importedTorrentIds` is an in-memory set, so the `IMPORTED` badge on scanned `.torrent` files clears after a cold restart.
- **Suggested Fix:** Add `parseIpv6Cidr` support if IPv6 blocklists are targeted, and optionally cross-reference `TorrentEngine.torrents` info-hashes/names when rendering `IMPORTED` badges.

---

## 3. Pre-Release Go/No-Go Summary

- **Verdict:** **NO-GO for Production Play Store Release until `CRIT-01` is wired; GO for Internal / Play Reviewer Testing.**
- **Why:**
  1. **Blocking Item (`CRIT-01`):** `BillingManager.PLAY_LICENSE_KEY_BASE64` (`BillingManager.kt:61`) is empty, so all real Play Store purchases fail RSA verification. Wire the Play Console Base64 RSA public key before promoting to production.
  2. **Play Reviewer & Core Readiness:** The 7-tap `PLAY_REVIEW_PATRON` reviewer unlock, foreground `dataSync` service + Android 15 timeout handling, `ResumeStorage` atomic persistence, SAF export with `Priority.IGNORE` exclusion, IP blocklist bounded streaming + SWIG cleanup, overflow-safe rate limits, Pro/Patron gating, `file_paths.xml`, `proguard-rules.pro`, and `app/build.gradle.kts` (`versionCode = 17`, `targetSdk = 36`, `arm64-v8a`) are all cleanly implemented and release-ready.
  3. **Post-v1.3.0 Enhancements (Non-Blocking):** `Software` / `Archives` auto-sort categories (`HIGH-01`), active `TRANSPORT_VPN` runtime verification (`MED-01`), global bandwidth caps (`MED-02`), protocol encryption settings (`MED-03`), and native `.zip`/`.7z` extraction in `FileManagerScreen.kt` can be scheduled for the next feature release.
