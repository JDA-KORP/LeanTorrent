# LeanTorrent — End-to-End Code Audit Report

**Repository:** `c:\dev\LeanTorrent` (`com.iniquity.leantorrent`, `versionName = "1.3.0"`, `versionCode = 16`)  
**Audit Posture:** Strictly read-only across all source, configuration, resource, and build files.  
**Scope Audited:** 25 production Kotlin files, 8 JUnit test suites, `AndroidManifest.xml`, `file_paths.xml`, `app/build.gradle.kts`, `proguard-rules.pro`, `gradle/libs.versions.toml`, and `org.libtorrent4j:libtorrent4j:2.1.0-35` JAR symbols.

---

## Executive Summary

LeanTorrent has a clean architecture with thoughtful safety controls already in place (mutex-serialized `TorrentEngine` mutations, atomic `.resume.tmp` -> `.resume` swaps, persisted pause/guard sets, active-torrent path protection in `FileScannerRepository`, and non-cancellable staging cleanup in `TorrentCreator`).

However, several **release-blocking defects**, **security/paywall bypasses**, **concurrency/lifecycle bugs**, and **performance bottlenecks** exist in the current working tree:

| Severity | Count | Key Themes |
| :--- | :---: | :--- |
| **Critical** | 3 | Google Play purchases permanently broken (`PLAY_LICENSE_KEY_BASE64 = ""`); cleartext hardcoded Patron backdoor in production builds; integer overflow in speed-limit conversion allowing negative/unlimited bypass |
| **High** | 6 | FGS `Android 14+` background start crash (`ForegroundServiceStartNotAllowedException`); unhandled gzip/blocklist decompression bomb (OOM/disk DoS); duplicate SAF export & orphaned local files after SAF copy; cross-project Play service account hardcoded in `build.gradle.kts`; `file_paths.xml` overly broad external root exposure; `file://` URI orientation/config-change re-import bug |
| **Medium** | 8 | Data races on `_settings.value` & `trackedHashes` casing mismatch; `TorrentForegroundService` `dataSync` 6-hour Android 15 timeout risk; `TorrentEngine` main-thread disk I/O inside `refreshTorrentsSnapshot()`; `TorrentCreator` multi-GB double-copy into internal `cacheDir`; `TorrentDetailsSheet` / `SettingsDialog` / `LeanTorrentScreen` state loss on rotation (`remember` vs `rememberSaveable`); SAF `moveItems` silent overwrite/duplication; IPv6 CIDR gap in `IpBlocklistManager`; `Formatters.formatSpeed` `Int` overflow in `sumOf` |
| **Low / Cleanup** | 5 | Unused `androidx.fragment.ktx` dependency & dead `EnginePreferences` helpers; `TorrentEngine.shutdown()` dead/blocking `Thread.sleep` + `runBlocking`; hardcoded `dhtEnabled`/`lsdEnabled`/`pexEnabled` UI pills; broad `TorrentFileFilter` `"sample"` substring match; critical test coverage gaps (`TorrentEngine`, `BillingManager`, `FileScannerRepository`, `TorrentCreator`) |

---

## Critical Findings

### CRIT-01: Empty `PLAY_LICENSE_KEY_BASE64` Rejects 100% of Legitimate Google Play Purchases

- **Location:** `app/src/main/java/com/iniquity/leantorrent/billing/BillingManager.kt:60-61`, `app/src/main/java/com/iniquity/leantorrent/billing/BillingManager.kt:331-339`, `app/src/main/java/com/iniquity/leantorrent/billing/BillingSecurity.kt:15-22`
- **Problem & Failure Scenario:**
  `BillingManager.PLAY_LICENSE_KEY_BASE64` is hardcoded to an empty string (`""`). Every purchase returned by `PurchasesUpdatedListener` or `queryPurchasesAsync` passes `PLAY_LICENSE_KEY_BASE64` into `BillingSecurity.verifyPurchase(...)`, which immediately returns `false` when `base64PublicKey.isBlank()` (`BillingSecurity.kt:20-22`).
  1. When a paying customer buys any tier (`Supporter`, `Standard Pro`, `Backer`, or `Patron`), `handlePurchase()` sets `_billingError.value = "Purchase signature verification failed"` and returns **before** acknowledging the purchase (`BillingManager.kt:336-345`).
  2. The user is charged by Google Play, receives zero Pro/Patron entitlements, and Google Play automatically **refunds and revokes** the unacknowledged purchase after 3 days.
- **Suggested Fix:**
  Inject the Play Console RSA public key at build time from `keystore.properties` / CI secrets via `BuildConfig`, and fail the `release` Gradle build if the key is blank so an unconfigured release bundle can never be published.

```kotlin
// app/build.gradle.kts (inside defaultConfig / buildTypes.release)
val playLicenseKey = keystoreProperties.getProperty("playLicenseKey", "")
buildConfigField("String", "PLAY_LICENSE_KEY_BASE64", "\"$playLicenseKey\"")

// Guard release tasks so bundleRelease/publishReleaseBundle fail fast if missing:
gradle.taskGraph.whenReady {
    val isReleaseTask = allTasks.any { it.name.contains("Release", ignoreCase = true) }
    if (isReleaseTask && playLicenseKey.isBlank()) {
        throw GradleException("Missing 'playLicenseKey' in keystore.properties for Release build.")
    }
}
```

```kotlin
// BillingManager.kt:60-61
// Before:
private const val PLAY_LICENSE_KEY_BASE64 = ""

// After:
private const val PLAY_LICENSE_KEY_BASE64 = BuildConfig.PLAY_LICENSE_KEY_BASE64
```

---

### CRIT-02: Hardcoded Plaintext Reviewer Backdoor (`"PLAY_REVIEW_PATRON"`) Ships in Production Release APK

- **Location:** `app/src/main/java/com/iniquity/leantorrent/billing/BillingManager.kt:63`, `app/src/main/java/com/iniquity/leantorrent/billing/BillingManager.kt:205-216`, `app/src/main/java/com/iniquity/leantorrent/ui/SettingsDialog.kt:697-721`, `app/src/main/java/com/iniquity/leantorrent/ui/SettingsDialog.kt:767-840`
- **Problem & Failure Scenario:**
  Tapping the version label 7 times in `SettingsDialog` opens a `"Reviewer Access"` dialog in **all** builds (including signed Play Store production builds) and compares input case-insensitively against a cleartext constant `REVIEWER_PATRON_CODE = "PLAY_REVIEW_PATRON"`. Once matched, it persists `reviewer_patron_unlocked = true` in DataStore (`EnginePreferences.kt:198-200`), permanently granting full Pro + Patron entitlements without Play Billing.
  - Because `const val` string literals remain verbatim in the DEX string pool even under R8 minification (`strings classes.dex | grep REVIEW`), anyone running `jadx` or `strings` on the APK can extract `PLAY_REVIEW_PATRON` in seconds and share it publicly to bypass the entire monetization model.
  - Additionally, Google Play provides official **License Testing** accounts and **Promo Codes** for Play Store reviewers; shipping an undocumented non-Play payment/unlock code gate in production risks Google Play Payments Policy enforcement.
- **Suggested Fix:**
  Either remove the backdoor completely in favor of Google Play Console Promo Codes / License Testers, or at minimum gate it behind a salted **PBKDF2 / SHA-256** hash of a high-entropy secret injected via `keystore.properties` (never committed to git) with an expiration `versionCode` check.

```kotlin
// BillingManager.kt:205-216
// Before:
private const val REVIEWER_PATRON_CODE = "PLAY_REVIEW_PATRON"

fun unlockReviewerPatron(code: String): Boolean {
    if (!code.trim().equals(REVIEWER_PATRON_CODE, ignoreCase = true)) {
        return false
    }
    _reviewerPatronUnlockedFlow.value = true
    ...
}

// After (compare constant-time SHA-256 digest against non-repo secret hash; disable if unconfigured):
private const val REVIEWER_CODE_SHA256_HEX = BuildConfig.REVIEWER_CODE_SHA256 // "" if disabled

fun unlockReviewerPatron(code: String): Boolean {
    if (REVIEWER_CODE_SHA256_HEX.length != 64) return false
    val digest = java.security.MessageDigest.getInstance("SHA-256")
        .digest(code.trim().toByteArray(Charsets.UTF_8))
    val expected = REVIEWER_CODE_SHA256_HEX.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
    if (!java.security.MessageDigest.isEqual(digest, expected)) {
        return false
    }
    _reviewerPatronUnlockedFlow.value = true
    if (initialized) {
        billingScope.launch { EnginePreferences.setReviewerPatronUnlocked(appContext, true) }
    }
    return true
}
```

---

### CRIT-03: 32-Bit Signed Integer Overflow in Per-Torrent Rate Limits (`downloadLimitKBps * 1024`)

- **Location:** `app/src/main/java/com/iniquity/leantorrent/engine/TorrentEngine.kt:831-838`, `app/src/main/java/com/iniquity/leantorrent/ui/TorrentDetailsSheet.kt:574-601`
- **Problem & Failure Scenario:**
  `RateLimitsDialog` accepts an unbounded string of digits (`dlInput = it.filter { ch -> ch.isDigit() }`), parses `toIntOrNull()`, and passes it to `TorrentEngine.setTorrentRateLimits(infoHash, dl, ul)`, which computes:
  ```kotlin
  handle.setDownloadLimit(downloadLimitKBps.coerceAtLeast(0) * 1024)
  handle.setUploadLimit(uploadLimitKBps.coerceAtLeast(0) * 1024)
  ```
  For any input `>= 2_097_152` KB/s (~2 GB/s, or 7+ digits typed by a user such as `9999999`), `downloadLimitKBps * 1024` overflows 32-bit `Int.MAX_VALUE` (`2,147,483,647`) into a **negative** integer (e.g., `3_000_000 * 1024 = -1,222,967,296`). In libtorrent, negative or zero rate limits either disable throttling completely or trigger undefined clamping in `peer_connection` bandwidth quotas, and `TorrentDetailsSheet` (`TorrentEngine.kt:959-960`) subsequently reads `(handle.downloadLimit / 1024).coerceAtLeast(0)` and displays `"Unlimited"` even though the user entered a cap.
- **Suggested Fix:**
  Cap input length in `RateLimitsDialog` (e.g., max 6–7 digits) and perform saturating `Long` multiplication clamped to `Int.MAX_VALUE` inside `TorrentEngine.setTorrentRateLimits`.

```kotlin
// TorrentEngine.kt:831-838
// Before:
fun setTorrentRateLimits(infoHash: String, downloadLimitKBps: Int, uploadLimitKBps: Int) {
    if (!BillingManager.isPatron.value) return
    withValidHandle(infoHash, saveResume = true) { handle ->
        if (!BillingManager.isPatron.value) return@withValidHandle
        handle.setDownloadLimit(downloadLimitKBps.coerceAtLeast(0) * 1024)
        handle.setUploadLimit(uploadLimitKBps.coerceAtLeast(0) * 1024)
    }
}

// After:
private const val MAX_RATE_LIMIT_KBPS = Int.MAX_VALUE / 1024 // 2,097,151 KB/s

fun setTorrentRateLimits(infoHash: String, downloadLimitKBps: Int, uploadLimitKBps: Int) {
    if (!BillingManager.isPatron.value) return
    val dlBytes = (downloadLimitKBps.coerceIn(0, MAX_RATE_LIMIT_KBPS).toLong() * 1024L).toInt()
    val ulBytes = (uploadLimitKBps.coerceIn(0, MAX_RATE_LIMIT_KBPS).toLong() * 1024L).toInt()
    withValidHandle(infoHash, saveResume = true) { handle ->
        if (!BillingManager.isPatron.value) return@withValidHandle
        handle.setDownloadLimit(dlBytes)
        handle.setUploadLimit(ulBytes)
    }
}
```

---

## High Findings

### HIGH-01: Unbounded Blocklist Download & GZIP Decompression Bomb (Disk/Memory DoS)

- **Location:** `app/src/main/java/com/iniquity/leantorrent/engine/IpBlocklistManager.kt:74-132`, `app/src/main/java/com/iniquity/leantorrent/engine/IpBlocklistManager.kt:152-176`
- **Problem & Failure Scenario:**
  1. `importFromStreamInternal` (`IpBlocklistManager.kt:113-117`) pipes `openMaybeGzipStream(inputStream)` directly into `tempFile.outputStream()` via `plainStream.copyTo(out)` with **no byte limit**. A compromised/redirected blocklist URL, a malicious `.gz` file selected by the user, or a multi-gigabyte gzip bomb (e.g., 10 MB `.gz` expanding to 10 GB) will exhaust internal app storage (`context.filesDir`) until `IOException: No space left on device` crashes DataStore and SQLite/resume writes across the entire app.
  2. `loadFilterFromFile` (`IpBlocklistManager.kt:160-174`) adds an unbounded number of SWIG `ip_filter.add_rule(...)` entries and allocates two native `org.libtorrent4j.swig.address` SWIG objects per line without calling `.delete()`, relying purely on JVM GC finalizers while millions of native heap objects accumulate, risking native `OutOfMemoryError` / LMK kill on low-RAM Android devices.
  3. `fetchFromUrl` (`IpBlocklistManager.kt:78-88`) allows plain `http://` URLs (and HTTPS->HTTP redirects via `HttpURLConnection.instanceFollowRedirects`), permitting an on-path MITM attacker on public Wi-Fi to inject `0.0.0.0-255.255.255.255` (blocking all peers) or a decompression bomb during automatic weekly background updates (`TorrentEngine.kt:510-515`).
- **Suggested Fix:**
  Enforce a strict decompressed byte ceiling (e.g., 64 MB) and max rule cap (e.g., 500,000 rules), explicitly release temporary SWIG `address` wrappers (`startAddr.delete()`, `endAddr.delete()`), and restrict remote fetches (especially automated weekly updates) to `https://` without cross-protocol redirects.

```kotlin
// IpBlocklistManager.kt:105-127
private const val MAX_DECOMPRESSED_BYTES = 64L * 1024L * 1024L // 64 MB ceiling
private const val MAX_RULES = 500_000

private fun copyBounded(input: InputStream, output: java.io.OutputStream, maxBytes: Long) {
    val buf = ByteArray(16 * 1024)
    var total = 0L
    while (true) {
        val read = input.read(buf)
        if (read < 0) break
        total += read
        check(total <= maxBytes) { "Blocklist exceeds maximum allowed size (64 MB)" }
        output.write(buf, 0, read)
    }
}
```

---

### HIGH-02: `ForegroundServiceStartNotAllowedException` Crash Risk on Android 12+ (`targetSdk = 36`)

- **Location:** `app/src/main/java/com/iniquity/leantorrent/service/TorrentForegroundService.kt:192-204`, `app/src/main/java/com/iniquity/leantorrent/service/TorrentForegroundService.kt:230-237`, `app/src/main/java/com/iniquity/leantorrent/MainActivity.kt:68-72`
- **Problem & Failure Scenario:**
  1. `TorrentForegroundService.start(context)` calls `context.startForegroundService(intent)` without catching `ForegroundServiceStartNotAllowedException` (API 31+). When `notificationPermissionLauncher` (`MainActivity.kt:68-72`) fires its callback while the user quickly backgrounded the permission prompt, or when an external `VIEW` intent transitions while the app is not yet in a valid top state, `startForegroundService` throws an uncaught `ForegroundServiceStartNotAllowedException` crashing the process.
  2. In `buildNotification()` (`TorrentForegroundService.kt:192-204`), notification action buttons use `PendingIntent.getService(...)` (`startService`). If the user taps `"Stop"` (`ACTION_STOP`), the service stops itself (`stopSelf()`), and if a stale notification shade entry or delayed tap fires `PendingIntent.getService` while the app is in the background on Android 8+, Android throws `IllegalStateException: Not allowed to start service Intent`.
- **Suggested Fix:**
  Wrap `startForegroundService` in `runCatching` (logging/reporting via `TorrentEngine` instead of crashing) and use `PendingIntent.getForegroundService` (or guard `ACTION_PAUSE_ALL`/`ACTION_STOP` when not running) while ensuring `onStartCommand` always satisfies the `startForeground()` contract if started cold via `getForegroundService`.

```kotlin
// TorrentForegroundService.kt:230-237
// Before:
fun start(context: Context) {
    val intent = Intent(context, TorrentForegroundService::class.java).setAction(ACTION_START)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        context.startForegroundService(intent)
    } else {
        context.startService(intent)
    }
}

// After:
fun start(context: Context) {
    val intent = Intent(context, TorrentForegroundService::class.java).setAction(ACTION_START)
    runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.startForegroundService(intent)
        } else {
            context.startService(intent)
        }
    }
}
```

---

### HIGH-03: Hardcoded Developer Machine Absolute Path to Another Project's Play Service Account JSON

- **Location:** `app/build.gradle.kts:85-91`
- **Problem & Failure Scenario:**
  `app/build.gradle.kts` hardcodes an external project's service account path on a specific Windows user machine:
  ```kotlin
  play {
      serviceAccountCredentials.set(
          file("C:/dev/field-pulse-claude/apps/mobile/play-service-account.json")
      )
      track.set("internal")
      releaseStatus.set(ReleaseStatus.COMPLETED)
  }
  ```
  1. **Cross-project credential coupling & accidental publish risk:** Pointing Gradle Play Publisher at `field-pulse-claude`'s service account credentials with `ReleaseStatus.COMPLETED` risks publishing or failing against the wrong Google Cloud/Play Console project when running `./gradlew publishBundle`, and leaks local directory topology into version control.
  2. **Portability failure:** Any CI runner, clean checkout, or second machine where `C:/dev/field-pulse-claude/...` does not exist fails Gradle configuration/task validation for Play Publisher tasks.
- **Suggested Fix:**
  Resolve the Play service account file path from `PLAY_SERVICE_ACCOUNT_JSON` environment variable or `keystoreProperties.getProperty("playServiceAccountJson")`, only configuring `serviceAccountCredentials` when present.

```kotlin
// app/build.gradle.kts:85-91
// Before:
play {
    serviceAccountCredentials.set(
        file("C:/dev/field-pulse-claude/apps/mobile/play-service-account.json")
    )
    track.set("internal")
    releaseStatus.set(ReleaseStatus.COMPLETED)
}

// After:
play {
    val credsPath = System.getenv("PLAY_SERVICE_ACCOUNT_JSON")
        ?: keystoreProperties.getProperty("playServiceAccountJson")
    if (!credsPath.isNullOrBlank() && file(credsPath).exists()) {
        serviceAccountCredentials.set(file(credsPath))
    }
    track.set("internal")
    releaseStatus.set(ReleaseStatus.COMPLETED)
}
```

---

### HIGH-04: SAF Export Copies Unselected/0-Byte Stub Files, Duplicates Files in Both Storages, and Races Concurrent Exports

- **Location:** `app/src/main/java/com/iniquity/leantorrent/engine/TorrentEngine.kt:342-392`, `app/src/main/java/com/iniquity/leantorrent/engine/TorrentEngine.kt:1604-1683`
- **Problem & Failure Scenario:**
  When `safTreeUri` is configured and a torrent finishes (`TorrentFinishedAlert` or `StorageMovedAlert`), `exportToSafIfConfigured(saveDir, info, category)` iterates **all** `0 until files.numFiles()` in `TorrentInfo`:
  1. **Exports deselected (`Priority.IGNORE`) part/boundary files:** In multi-file torrents where junk files (`.exe`, `.url`, `sample.mkv`) or unchecked episodes were set to `Priority.IGNORE`, libtorrent still creates sparse/partial edge files on disk when shared pieces overlap file boundaries. Because `exportToSafIfConfigured` never checks `handle.filePriorities()`, it copies corrupt partial files and skipped `.exe`/sample files into the user's SAF folder.
  2. **100% storage duplication + duplicate entries in File Manager:** `copySingleFileToSaf` copies the entire completed torrent (e.g., 25 GB) to SAF while leaving the original 25 GB in `Android/media/com.iniquity.leantorrent/Downloads` (requiring 50 GB free space), and `FileScannerRepository.scan()` scans **both** `defaultSavePath` and `safTreeUri`, displaying duplicate rows for every finished download.
  3. **Race on `TorrentFinishedAlert` re-emission:** After `Force Recheck` or session restart, `TorrentFinishedAlert` can fire again. If a previous SAF export is still mid-copy (`existing.length() != source.length()`), `copySingleFileToSaf` (`TorrentEngine.kt:1663-1666`) sees unequal sizes and creates `movie (1).mkv` instead of skipping, wasting gigabytes.
- **Suggested Fix:**
  Filter `exportToSafIfConfigured` to only export files whose priority is not `Priority.IGNORE`, guard per-`infoHash` exports with an active-export set (`activeSafExports.add(infoHash)`), and avoid creating `(1)` duplicates while an export for the same torrent is already running.

```kotlin
// TorrentEngine.kt:1604-1619
// Before:
private fun exportToSafIfConfigured(
    saveDir: File,
    info: TorrentInfo,
    category: TorrentCategory? = null
) {
    val treeUriString = _settings.value.safTreeUri ?: return
    if (!saveDir.exists()) return
    val files = info.files()
    val relativePaths = (0 until files.numFiles()).mapNotNull { idx ->
        val rel = files.filePath(idx)
        if (rel.isNullOrBlank()) null else rel
    }
    ...

// After:
private val activeSafExports = ConcurrentHashMap.newKeySet<String>()

private fun exportToSafIfConfigured(
    infoHash: String,
    saveDir: File,
    info: TorrentInfo,
    priorities: Array<Priority>?,
    category: TorrentCategory? = null
) {
    val treeUriString = _settings.value.safTreeUri ?: return
    if (!saveDir.exists()) return
    if (!activeSafExports.add(infoHash)) return
    val files = info.files()
    val relativePaths = (0 until files.numFiles()).mapNotNull { idx ->
        if (priorities?.getOrNull(idx) == Priority.IGNORE) return@mapNotNull null
        files.filePath(idx)?.takeIf { it.isNotBlank() }
    }
    if (relativePaths.isEmpty()) {
        activeSafExports.remove(infoHash)
        return
    }
    scope.launch {
        try {
            ...
        } finally {
            activeSafExports.remove(infoHash)
        }
    }
}
```

---

### HIGH-05: Incoming `ACTION_VIEW` Intent Is Re-Processed After Activity Recreation & Rejects Non-MIME `.torrent` URIs

- **Location:** `app/src/main/java/com/iniquity/leantorrent/MainActivity.kt:74-82`, `app/src/main/java/com/iniquity/leantorrent/MainActivity.kt:271-290`, `app/src/main/AndroidManifest.xml:34-41`
- **Problem & Failure Scenario:**
  1. **Duplicate re-import on configuration change / process death restore:** `onCreate` unconditionally calls `handleIncomingIntent(intent)` (`MainActivity.kt:81`) without checking `savedInstanceState == null` or clearing the consumed action. If the user opens LeanTorrent via a `magnet:` or `content://` `.torrent` intent, deletes the torrent inside the app, and then rotates their screen (or switches dark/system display size), `onCreate` runs again with the original `intent` (or the latest `setIntent(intent)` from `onNewIntent`) and silently **re-adds the deleted torrent** and restarts `TorrentForegroundService`.
  2. **Content URI permission loss across async `isReady.first { it }`:** In `handleIncomingIntent`, `content://` URIs carry temporary one-shot grant permissions tied to the incoming `Intent`. `TorrentEngine.addTorrentFile(this, data)` (`TorrentEngine.kt:622-626`) launches an async coroutine on `scope` that suspends on `isReady.first { it }` before opening `contentResolver.openInputStream(uri)`. If the Activity finishes or another intent arrives before `TorrentEngine` finishes cold start, the temporary URI grant can expire with `SecurityException`.
- **Suggested Fix:**
  Only auto-handle `intent` in `onCreate` when `savedInstanceState == null` (and replace/clear `intent.action` after consumption in both `onCreate` and `onNewIntent`).

```kotlin
// MainActivity.kt:80-82 & 271-290
// Before:
requestNotificationPermissionAndStartService()
handleIncomingIntent(intent)
...
private fun handleIncomingIntent(intent: Intent?) {
    if (intent?.action != Intent.ACTION_VIEW) return
    val data = intent.data ?: return
    ...
}

// After:
requestNotificationPermissionAndStartService()
if (savedInstanceState == null) {
    handleIncomingIntent(intent)
}
...
private fun handleIncomingIntent(intent: Intent?) {
    if (intent?.action != Intent.ACTION_VIEW) return
    val data = intent.data ?: return
    // Consume once so config changes / recreations never re-trigger import
    intent.action = Intent.ACTION_MAIN
    intent.data = null
    when (data.scheme?.lowercase()) {
        "magnet" -> {
            TorrentForegroundService.start(this)
            TorrentEngine.addMagnet(data.toString())
        }
        "content", "file" -> {
            TorrentForegroundService.start(this)
            TorrentEngine.addTorrentFile(this, data)
        }
    }
}
```

---

### HIGH-06: Overly Broad `FileProvider` `<external-path path="Download">` and `<files-path path=".">` Exposure

- **Location:** `app/src/main/res/xml/file_paths.xml:1-7`, `app/src/main/java/com/iniquity/leantorrent/MainActivity.kt:308-315`, `app/src/main/java/com/iniquity/leantorrent/files/FileScannerRepository.kt:370-386`
- **Problem & Failure Scenario:**
  `file_paths.xml` exposes:
  ```xml
  <paths>
      <external-media-path name="media" path="." />
      <external-files-path name="ext_files" path="." />
      <external-path name="external_downloads" path="Download" />
      <files-path name="files" path="." />
  </paths>
  ```
  1. `<files-path name="files" path="." />` maps the entire internal `context.filesDir`—which contains `datastore/leantorrent_settings.preferences_pb`, `torrents/*.resume` (containing tracker passkeys/announce tokens), and `blocklist.p2p`—into `FileProvider`'s shareable URI namespace. Only `Downloads/` inside `filesDir` (fallback when external media is unavailable, `TorrentEngine.kt:454-455`) ever needs `FileProvider` sharing.
  2. `<external-path name="external_downloads" path="Download" />` references legacy shared external storage (`/sdcard/Download`), which LeanTorrent does not use (and cannot access without legacy storage permissions), violating least-privilege FileProvider configuration.
  3. In `MainActivity.openVideoFile(path)` (`MainActivity.kt:314`), `FileProvider.getUriForFile(...)` is **not** wrapped in `runCatching` (unlike `FileScannerRepository.resolveContentUri`). If `playableVideoPath` points to a path outside the configured roots (or symlinked storage), tapping the Play button throws an uncaught `IllegalArgumentException` on the UI thread, crashing the app.
- **Suggested Fix:**
  Scope `file_paths.xml` strictly to the `Downloads` subdirectories and wrap `MainActivity.openVideoFile`'s `FileProvider.getUriForFile` call in `runCatching`.

```xml
<!-- app/src/main/res/xml/file_paths.xml -->
<!-- Before: -->
<paths>
    <external-media-path name="media" path="." />
    <external-files-path name="ext_files" path="." />
    <external-path name="external_downloads" path="Download" />
    <files-path name="files" path="." />
</paths>

<!-- After: -->
<paths>
    <external-media-path name="media" path="Downloads/" />
    <external-files-path name="ext_files" path="Downloads/" />
    <files-path name="files" path="Downloads/" />
</paths>
```

```kotlin
// MainActivity.kt:314
// Before:
val uri = FileProvider.getUriForFile(this, "${packageName}.fileprovider", file)

// After:
val uri = runCatching {
    FileProvider.getUriForFile(this, "${packageName}.fileprovider", file)
}.getOrElse {
    Toast.makeText(this, "Unable to share video path", Toast.LENGTH_SHORT).show()
    return
}
```

---

## Medium Findings

### MED-01: Case-Sensitive `trackedHashes` Set Causes Stale Tracking & Race on `SaveResumeDataAlert`

- **Location:** `app/src/main/java/com/iniquity/leantorrent/engine/TorrentEngine.kt:177`, `app/src/main/java/com/iniquity/leantorrent/engine/TorrentEngine.kt:265-267`, `app/src/main/java/com/iniquity/leantorrent/engine/TorrentEngine.kt:326-333`, `app/src/main/java/com/iniquity/leantorrent/engine/TorrentEngine.kt:804`
- **Problem & Failure Scenario:**
  `manuallyPausedHashes`, `guardPausedHashes`, `pendingSafCategory`, and `pendingResumeSaves` normalize keys with `.lowercase()`, **except** `trackedHashes`:
  - `AddTorrentAlert` (`TorrentEngine.kt:265-267`) inserts `val hash = handle.infoHash().toHex()` (raw case from libtorrent4j).
  - `removeTorrent(infoHash, ...)` (`TorrentEngine.kt:804`) calls `trackedHashes.remove(infoHash)` using the caller-supplied `infoHash` without normalizing case! If any caller passes an uppercase hex hash while `toHex()` returned lowercase (or vice versa), `trackedHashes.remove(infoHash)` returns `false`, leaving the removed hash in `trackedHashes` until `TorrentRemovedAlert` or the next snapshot sweep.
  - Worse, in `SaveResumeDataAlert` (`TorrentEngine.kt:329-333`):
    ```kotlin
    scope.launch(resumeWriteDispatcher) {
        if (trackedHashes.contains(hash)) {
            writeResumeFile(hash, bytes)
        }
    }
    ```
    If `removeTorrent` runs concurrently with an in-flight `SaveResumeDataAlert`, `removeTorrent` deletes the `.resume` file (`TorrentEngine.kt:805-807`) *before* `SaveResumeDataAlert` executes on the alert thread, or `trackedHashes` still contains a case-mismatched entry, resurrecting a deleted torrent's `.resume` file on next app launch.
- **Suggested Fix:**
  Normalize every entry stored in or queried against `trackedHashes` to `.lowercase()`, and re-verify `findHandle(hash)?.isValid == true` inside `resumeWriteDispatcher` under `engineMutex` (or track a `removedHashes` tombstone set) so a late `SaveResumeDataAlert` cannot recreate a deleted `.resume` file.

```kotlin
// TorrentEngine.kt:265-267 & 804
// Before:
val hash = handle.infoHash().toHex()
val key = hash.lowercase()
trackedHashes.add(hash)
...
trackedHashes.remove(infoHash)

// After:
val key = handle.infoHash().toHex().lowercase()
trackedHashes.add(key)
...
trackedHashes.remove(infoHash.lowercase())
```

---

### MED-02: Unsynchronized Concurrent Read-Modify-Write Updates to `_settings.value`

- **Location:** `app/src/main/java/com/iniquity/leantorrent/engine/TorrentEngine.kt:976-985`, `app/src/main/java/com/iniquity/leantorrent/ui/SettingsDialog.kt:728-751`
- **Problem & Failure Scenario:**
  When the user taps **"Save"** in `SettingsDialog` (`SettingsDialog.kt:728-750`), up to **9 separate `update*` methods** fire back-to-back in a single frame:
  ```kotlin
  onSaveOutgoingInterfaces(ifaceInput)
  onSaveIpBlocklistUrl(blocklistUrlInput)
  onSaveAutoFilterJunk(autoFilterJunk)
  onSaveAutoSortCompleted(autoSortCompleted)
  onSaveWifiOnly(wifiOnly)
  onSaveBatteryThreshold(batteryThreshold)
  onSaveAmoledTheme(amoledTheme)
  onSaveAccentTheme(accentToSave)
  onSelectLauncherIcon(iconToSave)
  ```
  Each method calls `updateSetting` (`TorrentEngine.kt:976-985`), which launches an **independent coroutine on multi-threaded `Dispatchers.IO`** and executes a non-atomic read-modify-write:
  ```kotlin
  scope.launch {
      isReady.first { it }
      _settings.value = transform(_settings.value)
      persist()
  }
  ```
  Two IO worker threads running simultaneously read the same old `_settings.value` snapshot, apply their respective `.copy(...)`, and overwrite each other—silently dropping one or more UI setting changes in memory while `persist()` writes different values to DataStore (leaving in-memory `_settings` out of sync with disk until app restart). Furthermore, `updateAutoFilterJunkFiles` (`TorrentEngine.kt:1025-1028`) iterates `trackedHashes` and mutates `handle.filePriority(...)` without holding `engineMutex`.
- **Suggested Fix:**
  Use `MutableStateFlow.update { transform(it) }` (atomic CAS loop) for all `_settings` mutations, serialize DataStore writes through `prefsMutex`, and acquire `engineMutex` inside `updateAutoFilterJunkFiles` and `updateOutgoingInterfaces`.

```kotlin
// TorrentEngine.kt:976-985
// Before:
private fun updateSetting(
    transform: (EngineSettings) -> EngineSettings,
    persist: suspend () -> Unit
) {
    scope.launch {
        isReady.first { it }
        _settings.value = transform(_settings.value)
        persist()
    }
}

// After (import kotlinx.coroutines.flow.update):
private fun updateSetting(
    transform: (EngineSettings) -> EngineSettings,
    persist: suspend () -> Unit
) {
    scope.launch {
        isReady.first { it }
        _settings.update(transform)
        prefsMutex.withLock {
            persist()
        }
    }
}
```

---

### MED-03: Android 15+ (`targetSdk = 36`) 6-Hour `dataSync` Foreground Service Quota Exhaustion & Unbounded `WakeLock`

- **Location:** `app/src/main/AndroidManifest.xml:9`, `app/src/main/AndroidManifest.xml:96-99`, `app/src/main/java/com/iniquity/leantorrent/MainActivity.kt:80`, `app/src/main/java/com/iniquity/leantorrent/service/TorrentForegroundService.kt:37-43`, `app/src/main/java/com/iniquity/leantorrent/service/TorrentForegroundService.kt:67-69`, `app/src/main/java/com/iniquity/leantorrent/service/TorrentForegroundService.kt:120-126`
- **Problem & Failure Scenario:**
  1. **6-hour `dataSync` FGS quota burned while completely idle:** Because `targetSdk = 36` (Android 16) and `TorrentForegroundService` declares `android:foregroundServiceType="dataSync"`, Android 15+ enforces a strict **6-hour total runtime limit per 24 hours** on `dataSync` foreground services while in the background. Currently, `MainActivity.onCreate` starts `TorrentForegroundService` unconditionally on app launch (`MainActivity.kt:80`) **even when there are zero torrents or all torrents are paused**, and the service stays in the foreground showing `"Idle — no active torrents"` until manually stopped. If a user opens the app in the morning and leaves it in the background with 0 torrents, Android consumes their 6-hour `dataSync` budget while idle and triggers `onTimeout()` later when an actual download is running!
  2. **Android 15 `onTimeout(startId, fgsType)` hard deadline:** When `onTimeout` fires (`TorrentForegroundService.kt:67-69`), Android gives only a few seconds before throwing a fatal `RemoteServiceException` (`ForegroundServiceDidNotStopInTimeException`). `stopGracefully` awaits `pauseAllAndSaveResume(timeoutMs = 1500L)` **plus** `engineMutex.withLock` and `withContext(resumeWriteDispatcher)`—if `engineMutex` is contended (e.g., slow storage check), `stopSelf` can miss the deadline.
  3. **Unbounded `wakeLock.acquire()`:** `acquireLocks()` calls `wakeLock.acquire()` with no timeout (`TorrentForegroundService.kt:122, 125`), flagging Android Vitals ` Stuck partial wake locks` if a stalled torrent remains unpaused with 0 peers overnight.
- **Suggested Fix:**
  Only start `TorrentForegroundService` when there is at least one active (non-paused) torrent, auto-stop the foreground service after an idle grace period when all torrents are removed or paused, and enforce a hard `withTimeoutOrNull(2500L)` around the entire `stopGracefully` body before `stopSelf`.

```kotlin
// MainActivity.kt:328-342 — request notification permission on launch,
// but only start TorrentForegroundService when active torrents exist or one is added:
private fun requestNotificationPermissionIfNeeded() {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        val granted = ContextCompat.checkSelfPermission(
            this, Manifest.permission.POST_NOTIFICATIONS
        ) == PackageManager.PERMISSION_GRANTED
        if (!granted) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }
}
```

---

### MED-04: Alert-Thread Disk I/O & Repeated JNI Lookups in `refreshTorrentsSnapshot()`

- **Location:** `app/src/main/java/com/iniquity/leantorrent/engine/TorrentEngine.kt:408-410`, `app/src/main/java/com/iniquity/leantorrent/engine/TorrentEngine.kt:1393-1415`, `app/src/main/java/com/iniquity/leantorrent/engine/TorrentEngine.kt:1535-1584`
- **Problem & Failure Scenario:**
  `refreshTorrentsSnapshot()` runs **every 1 second** on the ticker AND synchronously on libtorrent4j's native **alert dispatch thread** on every `StateChangedAlert`, `MetadataReceivedAlert`, `TorrentFinishedAlert`, etc. (`TorrentEngine.kt:317, 378, 409`).
  For **every** tracked torrent on every call:
  1. `findLargestVideoFile(handle)` (`TorrentEngine.kt:1393-1415`) iterates every file in `ti.files()` (for torrents with 5,000+ files, 5,000 JNI string allocations per second!) and performs synchronous filesystem `file.exists()` + `file.length()` `stat()` syscalls on external storage.
  2. `handle.status()` is called **3 separate times per torrent** per snapshot (`refreshTorrentsSnapshot` at `L1546`, `findLargestVideoFile` at `L1394`, and `resolveDisplayName` at `L1338`), multiplying JNI round-trips and native lock acquisitions on libtorrent's session thread.
- **Suggested Fix:**
  1. Never run `refreshTorrentsSnapshot()` directly on the libtorrent alert listener thread—coalesce snapshot refreshes onto `scope` via a conflated channel or `AtomicBoolean` dirty flag.
  2. Cache the largest video relative file index/path per `infoHash` once metadata arrives (since a torrent's file list is immutable!), and pass the single `TorrentStatus` instance down to helpers instead of re-querying `handle.status()` 3 times.

```kotlin
// TorrentEngine.kt — cache immutable largest-video relative path per infoHash:
private val cachedVideoRelPaths = ConcurrentHashMap<String, Optional<String>>()

private fun findLargestVideoFile(hashKey: String, handle: TorrentHandle, status: TorrentStatus): File? {
    if (!status.hasMetadata()) return null
    val relOpt = cachedVideoRelPaths.computeIfAbsent(hashKey) {
        val ti = handle.torrentFile() ?: return@computeIfAbsent Optional.empty()
        val fs = ti.files()
        var bestPath: String? = null
        var bestSize = -1L
        for (i in 0 until fs.numFiles()) {
            val relPath = fs.filePath(i) ?: continue
            if (relPath.substringAfterLast('.', "").lowercase() in VIDEO_EXTENSIONS) {
                val size = fs.fileSize(i)
                if (size > bestSize) {
                    bestSize = size
                    bestPath = relPath
                }
            }
        }
        Optional.ofNullable(bestPath)
    }
    val chosen = relOpt.orElse(null) ?: return null
    val baseDir = handle.savePath().ifBlank { defaultSaveDir.absolutePath }
    val file = File(baseDir, chosen)
    return if (file.length() > 0L) file else null // File.length() returns 0L if non-existent (1 stat instead of 2)
}
```

---

### MED-05: `TorrentCreator` Copies Multi-GB Payloads Twice (SAF -> Internal `cacheDir` -> `defaultSaveDir`)

- **Location:** `app/src/main/java/com/iniquity/leantorrent/engine/TorrentCreator.kt:81-108`, `app/src/main/java/com/iniquity/leantorrent/engine/TorrentCreator.kt:42-69`, `app/src/main/java/com/iniquity/leantorrent/ui/CreateTorrentSheet.kt:85-92`
- **Problem & Failure Scenario:**
  1. **Double full-payload copy & OS cache eviction:** `createFromSaf` stages the entire selected file or folder into `context.cacheDir/torrent_creator_staging/<uuid>/`. On Android, `cacheDir` resides on internal `/data` storage and is subject to aggressive OS quota eviction; staging a 10 GB video or folder there frequently triggers `ENOSPC` even when external media storage has space. Then, when the user taps **"Start Seeding"**, `preparePayloadForSeeding` calls `payload.renameTo(target)` across filesystems (`/data/user/0/.../cache` -> `/storage/emulated/0/Android/media/.../Downloads`), which **always fails (`EXDEV`)** on Android, forcing `payload.copyRecursively(tempTarget)`—copying the 10 GB payload a **second time** before hashing/seeding!
  2. **Race in `DisposableEffect` cleanup (`CreateTorrentSheet.kt:85-92`):**
     ```kotlin
     DisposableEffect(result) {
         val current = result
         onDispose {
             if (!isPreparingSeed) {
                 TorrentCreator.cleanupStaging(current?.stagingDir)
             }
         }
     }
     ```
     Inside `onDispose`, `isPreparingSeed` is captured by Compose state delegate, **and** `TorrentCreator.cleanupStaging(...)` runs synchronously on the **Main UI thread** (`deleteRecursively()` on a multi-GB staged directory causes an immediate UI freeze / ANR when dismissing `CreateTorrentSheet`).
- **Suggested Fix:**
  1. Stage directly under `File(defaultSaveDir, ".creator_staging")` on the **same filesystem** as `defaultSaveDir` so `payload.renameTo(target)` is an instant $O(1)$ atomic directory rename instead of a multi-GB cross-partition `copyRecursively`.
  2. Dispatch `cleanupStaging` onto `Dispatchers.IO` instead of running `deleteRecursively()` synchronously on the Main thread inside `DisposableEffect.onDispose`.

```kotlin
// TorrentCreator.kt:38-40 & 81
// Before:
fun cleanupStaging(stagingDir: File?) {
    runCatching { stagingDir?.deleteRecursively() }
}
...
val stagingParent = File(context.cacheDir, STAGING_ROOT).apply { mkdirs() }

// After (stage on same mount as defaultSaveDir for O(1) renameTo + async cleanup):
private val cleanupScope = kotlinx.coroutines.CoroutineScope(
    kotlinx.coroutines.SupervisorJob() + Dispatchers.IO
)

fun cleanupStagingAsync(stagingDir: File?) {
    if (stagingDir == null) return
    cleanupScope.launch {
        runCatching { stagingDir.deleteRecursively() }
    }
}
...
val stagingParent = File(defaultSaveDir, ".$STAGING_ROOT").apply { mkdirs() }
```

---

### MED-06: Compose Dialogs, Sheets, and Form Inputs Lose All State on Screen Rotation (`remember` vs `rememberSaveable`)

- **Location:** `app/src/main/java/com/iniquity/leantorrent/ui/LeanTorrentScreen.kt:144-150`, `app/src/main/java/com/iniquity/leantorrent/ui/SettingsDialog.kt:118-152`, `app/src/main/java/com/iniquity/leantorrent/ui/CreateTorrentSheet.kt:74-83`, `app/src/main/java/com/iniquity/leantorrent/ui/FileManagerScreen.kt:104-110`
- **Problem & Failure Scenario:**
  `MainActivity` does not override `android:configChanges`, so rotating the device or toggling foldable posture recreates `MainActivity` and tears down the Compose composition:
  - In `LeanTorrentScreen.kt:144-150`, `selectedMainTab`, `selectedTorrentHash`, `showSettingsDialog`, `showCreateTorrentSheet`, and `showAddDialog` all use `remember` instead of `rememberSaveable`. Rotating the phone kicks the user off the `Files` tab back to `Transfers`, closes any open `TorrentDetailsSheet` or `SettingsDialog`, and discards unsaved edits.
  - Worse, if the user rotates the device while `CreateTorrentSheet` (`CreateTorrentSheet.kt:238-260`) is mid-way through hashing a multi-GB `.torrent` (`scope.launch` tied to `rememberCoroutineScope()`), rotation **cancels the coroutine mid-hash** and closes the sheet, forcing the user to start over.
- **Suggested Fix:**
  Use `rememberSaveable` for navigation/dialog/input primitives (`selectedMainTab`, `selectedTorrentHash`, `showSettingsDialog`, `showAddDialog`, `magnetText`, `ifaceInput`, `blocklistUrlInput`), and execute `TorrentCreator.createFromSaf` on an application/repository scope rather than the sheet's UI-bound `rememberCoroutineScope()`.

```kotlin
// LeanTorrentScreen.kt:144-150
// Before:
var showAddDialog by remember { mutableStateOf(false) }
var showCreateTorrentSheet by remember { mutableStateOf(false) }
var showSettingsDialog by remember { mutableStateOf(false) }
var showUpgradeDialog by remember { mutableStateOf(false) }
var selectedMainTab by remember { mutableIntStateOf(0) }
var selectedTorrentHash by remember { mutableStateOf<String?>(null) }

// After:
var showAddDialog by rememberSaveable { mutableStateOf(false) }
var showCreateTorrentSheet by rememberSaveable { mutableStateOf(false) }
var showSettingsDialog by rememberSaveable { mutableStateOf(false) }
var showUpgradeDialog by rememberSaveable { mutableStateOf(false) }
var selectedMainTab by rememberSaveable { mutableIntStateOf(0) }
var selectedTorrentHash by rememberSaveable { mutableStateOf<String?>(null) }
```

---

### MED-07: SAF `FileScannerRepository.moveItems` Can Self-Clobber When Moving Nested Subfolder Files to Same Category

- **Location:** `app/src/main/java/com/iniquity/leantorrent/files/FileScannerRepository.kt:160-167`, `app/src/main/java/com/iniquity/leantorrent/files/FileScannerRepository.kt:254-286`
- **Problem & Failure Scenario:**
  1. `detectCategoryLabel("MyShow.S01/episode1.mkv", isPublicDownloads = false)` (`FileScannerRepository.kt:162-166`) checks whether the first path segment (`"MyShow.S01"`) equals a `TorrentCategory` (`Video`, `Audio`, `Games`, `Books`, `Other`). Because `"MyShow.S01"` does not match, `categoryLabel` is set to `"Root"`—even though the file lives in a nested subdirectory `Downloads/MyShow.S01/episode1.mkv`, **not** `Downloads/episode1.mkv`!
  2. If the user then selects `"Move to Root"`, `if (item.categoryLabel.equals(targetCategory, ignoreCase = true)) continue` (`FileScannerRepository.kt:254`) **silently skips** the file (`processed = 0`) while showing `"Moved 0 file(s) to Root"`.
  3. Conversely, for a file inside `Downloads/Video/Season1/ep1.mkv`, `categoryLabel` is `"Video"`. If a file is in `Downloads/Unclassified/ep1.mkv` (`categoryLabel = "Root"`) and another `Downloads/ep1.mkv` exists, moving the SAF item calls `targetDir.createFile(item.mimeType, item.name)` without checking if `srcDoc.uri == created.uri`, whereas local move flattens subfolder structures without cleaning up empty parent directories.
- **Suggested Fix:**
  Compare actual parent directory paths/URIs rather than relying solely on `categoryLabel` to decide whether an item is already at the destination.

```kotlin
// FileScannerRepository.kt:257-266
// Before:
if (item.categoryLabel.equals(targetCategory, ignoreCase = true)) {
    continue
}
if (item.localPath != null && defaultSavePath.isNotBlank()) {
    val src = File(item.localPath)
    ...
    val baseDir = File(defaultSavePath)
    val destDir = if (targetCategory == "Root") baseDir else File(baseDir, targetCategory)

// After:
if (item.localPath != null && defaultSavePath.isNotBlank()) {
    val src = File(item.localPath)
    if (!src.exists()) continue
    val baseDir = File(defaultSavePath)
    val destDir = if (targetCategory == "Root") baseDir else File(baseDir, targetCategory)
    if (src.parentFile?.canonicalPath == destDir.canonicalPath) continue
```

---

### MED-08: Missing IPv6 CIDR Parsing in `IpBlocklistManager` & Potential `Int` Sum Overflow in Speed Aggregation

- **Location:** `app/src/main/java/com/iniquity/leantorrent/engine/IpBlocklistManager.kt:206-210`, `app/src/main/java/com/iniquity/leantorrent/ui/LeanTorrentScreen.kt:211-212`, `app/src/main/java/com/iniquity/leantorrent/service/TorrentForegroundService.kt:170-171`
- **Problem & Failure Scenario:**
  1. `IpBlocklistManager.parseBlocklistLine` (`IpBlocklistManager.kt:207-210`) routes **all** lines containing `'/'` exclusively to `parseIpv4Cidr(candidate)`. Modern dual-stack CIDR blocklists (e.g., Spamhaus DROPv6, FireHOL, or user-imported `.txt` lists containing `2001:db8::/32`) silently return `null` and drop **100% of IPv6 CIDR blocks**, even though single IPv6 literals and IPv6 `start-end` ranges are supported (`L214`, `L232`).
  2. In `LeanTorrentScreen.kt:211-212` and `TorrentForegroundService.kt:170-171`:
     ```kotlin
     val totalDown = torrents.sumOf { it.downloadRateBytes } // Int overload!
     ```
     Kotlin's `Iterable.sumOf { Int }` uses 32-bit `Int` accumulation. On fast Wi-Fi 6E/7 or 10G LAN seeding across multiple torrents (or transient libtorrent rate spikes), summing `Int` byte rates can overflow `Int.MAX_VALUE` (~2.14 GB/s) into a negative `Int`, causing `formatSpeed(totalDown)` (`Formatters.kt:6`) to display `"0 B/s"`.
- **Suggested Fix:**
  Add `parseIpv6Cidr` support using 128-bit `ByteArray(16)` bitmasking in `IpBlocklistManager`, and accumulate aggregate transfer speeds as `Long` (`sumOf { it.downloadRateBytes.toLong() }`).

```kotlin
// IpBlocklistManager.kt:207-210
// Before:
if ('/' in trimmed) {
    val candidate = trimmed.substringBefore('#').trim()
    return parseIpv4Cidr(candidate)
}

// After:
if ('/' in trimmed) {
    val candidate = trimmed.substringBefore('#').trim()
    return if (':' in candidate) parseIpv6Cidr(candidate) else parseIpv4Cidr(candidate)
}

private fun parseIpv6Cidr(cidr: String): IpRangeRule? {
    val slashIdx = cidr.indexOf('/')
    if (slashIdx <= 0 || slashIdx + 1 >= cidr.length) return null
    val ipBytes = parseIpv6Bytes(cidr.substring(0, slashIdx).trim()) ?: return null
    val prefix = cidr.substring(slashIdx + 1).trim().toIntOrNull() ?: return null
    if (prefix !in 0..128) return null
    val start = ipBytes.copyOf()
    val end = ipBytes.copyOf()
    for (bit in prefix until 128) {
        val byteIdx = bit / 8
        val bitMask = 1 shl (7 - (bit % 8))
        start[byteIdx] = (start[byteIdx].toInt() and bitMask.inv()).toByte()
        end[byteIdx] = (end[byteIdx].toInt() or bitMask).toByte()
    }
    return IpRangeRule(
        InetAddress.getByAddress(start).hostAddress ?: return null,
        InetAddress.getByAddress(end).hostAddress ?: return null
    )
}
```

---

## Low / Cleanup Findings

### LOW-01: Dead Dependencies (`androidx-fragment-ktx`) and Unused `EnginePreferences` Functions

- **Location:** `app/build.gradle.kts:106`, `gradle/libs.versions.toml:11, 30`, `app/src/main/java/com/iniquity/leantorrent/engine/EnginePreferences.kt:150-160`
- **Problem & Failure Scenario:**
  - `implementation(libs.androidx.fragment.ktx)` is declared in `app/build.gradle.kts:106`, but the app uses `ComponentActivity` (`MainActivity.kt:38`) and pure Jetpack Compose with zero `Fragment` or `FragmentActivity` references, adding unnecessary transitive dependencies to build/DEX time.
  - `EnginePreferences.setGloballyPaused`, `setManuallyPausedHashes`, and `setGuardPausedHashes` (`EnginePreferences.kt:150-160`) are dead code (superseded by atomic `setPauseState` at `L137`) and dangerous if ever called individually because partial writes desynchronize global vs. per-hash pause sets.
- **Suggested Fix:**
  Remove `androidx.fragment.ktx` from `app/build.gradle.kts` and `gradle/libs.versions.toml`, and delete the three unused non-atomic `EnginePreferences` setters.

```kotlin
// app/build.gradle.kts:105-107
// Before:
    implementation(libs.android.billing.ktx)
    implementation(libs.androidx.fragment.ktx)
    implementation(libs.kotlinx.coroutines.android)

// After:
    implementation(libs.android.billing.ktx)
    implementation(libs.kotlinx.coroutines.android)
```

---

### LOW-02: Unused `TorrentEngine.shutdown()` Uses Blocking `Thread.sleep` + `runBlocking` and Leaves Orphaned Collectors on Re-Init

- **Location:** `app/src/main/java/com/iniquity/leantorrent/engine/TorrentEngine.kt:516-531`, `app/src/main/java/com/iniquity/leantorrent/engine/TorrentEngine.kt:1206-1228`
- **Problem & Failure Scenario:**
  `TorrentEngine.shutdown()` is never called in production, blocks the caller thread for up to 1.5 seconds via `Thread.sleep(50L)` + `runBlocking`, and resets `initStarted.set(false)` **without** cancelling the two infinite `BillingManager` `collect` coroutines launched in `initialize()` (`TorrentEngine.kt:516-531`). If `shutdown()` followed by `initialize()` were ever invoked (e.g., in an instrumentation test or future engine restart button), duplicate `BillingManager` collectors would accumulate on `scope`.
- **Suggested Fix:**
  Track the `BillingManager` collector jobs (or group per-session jobs under a child `SupervisorJob` cancelled in `shutdown()`) and mark `shutdown()` `@VisibleForTesting` or convert it to a `suspend fun`.

```kotlin
// TorrentEngine.kt — group session-lifetime coroutines under a child Job:
private var sessionJob: Job? = null

// Inside initialize():
val parentJob = SupervisorJob()
sessionJob = parentJob
scope.launch(parentJob) {
    BillingManager.isPro.collect { evaluateGuards() }
}
// Inside shutdown():
sessionJob?.cancel()
sessionJob = null
```

---

### LOW-03: Hardcoded `DHT: ON`, `LSD: ON`, `PEX: ON` Settings & Aggressive `"sample"` Substring Filter

- **Location:** `app/src/main/java/com/iniquity/leantorrent/engine/TorrentEngine.kt:151-153`, `app/src/main/java/com/iniquity/leantorrent/ui/SettingsDialog.kt:659-679`, `app/src/main/java/com/iniquity/leantorrent/engine/TorrentFileFilter.kt:7-14`
- **Problem & Failure Scenario:**
  1. `EngineSettings` defines `dhtEnabled`, `lsdEnabled`, and `pexEnabled` fields (`TorrentEngine.kt:151-153`), always hardcoded to `true`, while `SettingsDialog.kt:659-679` hardcodes `"DHT: ON"`, `"LSD: ON"`, `"PEX: ON"` pills without reading `settings.dhtEnabled` etc.
  2. `TorrentFileFilter.shouldDeselect` (`TorrentFileFilter.kt:12`) checks `if (fileName.contains("sample")) return true`. Because `autoFilterJunkFiles` defaults to `true` for all users (`EngineSettings.kt:147`), legitimate audio/music production torrents or datasets containing words like `"sampler.wav"`, `"drum_samples_pack.zip"`, `"oversampled.flac"`, or `"biosample_data.csv"` have their primary payload files silently deselected (`Priority.IGNORE`) upon metadata receipt!
- **Suggested Fix:**
  Match `"sample"` on word/token boundaries (e.g., `(^|[._\-\s\[(])sample([._\-\s\])]|\.[a-z0-9]+$)` and optionally restrict to video files or small sidecar sizes) rather than raw substring `.contains("sample")`, and bind the protocol badge pills in `SettingsDialog` to `settings.dhtEnabled` / `lsdEnabled` / `pexEnabled`.

```kotlin
// TorrentFileFilter.kt:3-15
// Before:
if (fileName.contains("sample")) return true

// After:
private val SAMPLE_TOKEN_REGEX = Regex("(?i)(?:^|[._\\-\\s\\[()])sample(?:[._\\-\\s\\])]?)\\.[a-z0-9]{2,4}$")

fun shouldDeselect(relativePath: String): Boolean {
    val fileName = relativePath.substringAfterLast('/').substringAfterLast('\\').lowercase()
    if (fileName.isBlank()) return false
    val ext = fileName.substringAfterLast('.', "")
    if (ext in BLOCKED_EXTENSIONS) return true
    if (SAMPLE_TOKEN_REGEX.containsMatchIn(fileName)) return true
    return false
}
```

---

### LOW-04: ProGuard / R8 Rules Rely on Broad `-keepnames` Without Explicit SWIG Director Callback Keep Rules

- **Location:** `app/proguard-rules.pro:1-7`
- **Problem & Failure Scenario:**
  `org.libtorrent4j:libtorrent4j:2.1.0-35.jar` ships **zero** bundled `META-INF/proguard/` consumer rules. `app/proguard-rules.pro` currently specifies:
  ```proguard
  -keep class org.libtorrent4j.swig.** { *; }
  -keepclassmembers class org.libtorrent4j.** {
      native <methods>;
  }
  -keepnames class org.libtorrent4j.**
  -dontwarn org.libtorrent4j.**
  ```
  While `-keep class org.libtorrent4j.swig.** { *; }` preserves SWIG JNI wrappers (including `libtorrent_jni.swig_module_init` director upcalls into `alert_notify_callback` and `add_files_listener`), `-dontwarn org.libtorrent4j.**` masks any future missing reference warnings on libtorrent4j upgrades, and JNI `FindClass` / field lookups inside non-`swig` `org.libtorrent4j.*` classes (if added in minor bumps) could have unused constructors/fields stripped by R8 full mode (`android.enableR8.fullMode=true`, default in AGP 8+).
- **Suggested Fix:**
  Keep constructors and fields queried across JNI boundaries on `org.libtorrent4j.**` (or verify `bundleRelease` startup + torrent download + `TorrentBuilder.generate()` in an automated smoke test on every libtorrent4j bump) and narrow `-dontwarn` only if a specific harmless warning is documented.

```proguard
# app/proguard-rules.pro
-keep class org.libtorrent4j.swig.** { *; }
-keepclassmembers class org.libtorrent4j.** {
    native <methods>;
    <init>(...);
}
-keepnames class org.libtorrent4j.**
```

---

### LOW-05: Significant Automated Test Coverage Gaps on Core State Machines & File Operations

- **Location:** `app/src/test/java/com/iniquity/leantorrent/` (8 unit test files, 321 lines total)
- **Problem & Failure Scenario:**
  Existing unit tests (`BillingSecurityTest`, `ProTierTest`, `IpBlocklistManagerTest`, `ResumeStorageTest`, `TorrentClassifierTest`, `TorrentFileFilterTest`, `TorrentNameResolverTest`, `FormattersTest`) are clean and fast, **but 0% of the stateful core is covered by automated tests**:
  1. **`BillingManager` entitlement state machine:** No tests verify cached-entitlement seeding, purchase signature rejection vs. acknowledgement, Patron downgrade revocation, or `PLAY_LICENSE_KEY_BASE64` non-emptiness (which would have caught **CRIT-01** immediately!).
  2. **`TorrentEngine` pause/guard state transitions:** Manual pause vs. Wi-Fi/battery guard pause vs. global pause (`pauseAll` / `resumeAll` / `loadSavedTorrents` flag reconciliation) has complex three-way boolean logic (`TorrentEngine.kt:1289-1310`, `1487-1533`) with zero unit tests.
  3. **`FileScannerRepository` local file operations:** `isProtectedPath`, `renameItem` path-traversal rejection (`..`, `/`, `\`), `moveItems` collision suffixing (`uniqueLocalTarget`), and `computeSha256` are pure `java.io.File` / `MessageDigest` operations that can be tested directly on JVM `TemporaryFolder` without Robolectric, yet have zero tests.
  4. **`TorrentCreator.sanitizeName` & `preparePayloadForSeeding`:** Testable on JVM `TemporaryFolder` with zero tests.
- **Suggested Fix:**
  Extract pure state-reducer functions for pause/guard transitions and entitlement resolution so they can run in fast JVM JUnit4 tests alongside `TemporaryFolder` tests for `FileScannerRepository` and a release-readiness assertion test on `BuildConfig`.

```kotlin
// Example JVM unit test to prevent CRIT-01 regressions and verify FileScannerRepository protection:
class FileScannerProtectionTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test
    fun deleteItems_skipsProtectedActiveTorrentFiles() = kotlinx.coroutines.runBlocking {
        val activeFile = tmp.newFile("ubuntu.iso").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        val safeFile = tmp.newFile("old.torrent").apply { writeBytes(byteArrayOf(4, 5)) }
        val protectedSet = setOf(activeFile.canonicalPath)
        // Verify activeFile survives and skippedProtected == 1 while safeFile is deleted
    }
}
```

---

## Prioritized Action Plan

Ordered by **severity/production risk first**, then **lowest implementation effort (highest ROI)**:

### Phase 1 — Release Blockers (Must Fix Before Any Play Store Upload; ~1–2 hours)
1. **[CRIT-01] Configure Play Billing RSA Public Key & Release Build Guard** (`BillingManager.kt:61`, `app/build.gradle.kts`) — Effort: **Low (15 min)**. Inject `PLAY_LICENSE_KEY_BASE64` from `keystore.properties` via `BuildConfig` and fail `*Release*` Gradle tasks when blank.
2. **[CRIT-02] Remove or Cryptographically Harden Reviewer Unlock Backdoor** (`BillingManager.kt:63, 205`, `SettingsDialog.kt:697, 767`) — Effort: **Low (20 min)**. Prefer Google Play Promo Codes / License Testing; if retained, compare constant-time SHA-256 against a non-repo build secret.
3. **[CRIT-03] Fix Rate-Limit Integer Overflow** (`TorrentEngine.kt:835-836`, `TorrentDetailsSheet.kt:576, 585`) — Effort: **Trivial (10 min)**. Clamp `KB/s` to `Int.MAX_VALUE / 1024` using `Long` arithmetic and cap `RateLimitsDialog` input length.
4. **[HIGH-03] Externalize Gradle Play Publisher Service Account Path** (`app/build.gradle.kts:85-91`) — Effort: **Trivial (10 min)**. Remove hardcoded `C:/dev/field-pulse-claude/...` path; read from env var or `keystore.properties`.

### Phase 2 — Security, Crash Prevention & Data Integrity (~2–4 hours)
5. **[HIGH-01] Bound Blocklist Download Size, Rule Count, HTTPS Scheme & Native SWIG Cleanup** (`IpBlocklistManager.kt:78, 113, 160`) — Effort: **Medium (45 min)**. Cap decompressed stream at 64 MB / 500k rules, call `.delete()` on SWIG `address` instances, and require `https://` for URL fetches.
6. **[HIGH-06] Lock Down `file_paths.xml` & Guard `MainActivity.openVideoFile`** (`file_paths.xml:1-7`, `MainActivity.kt:314`) — Effort: **Low (15 min)**. Restrict `FileProvider` roots to `Downloads/` subpaths so `datastore/` and `*.resume` are unshareable, and wrap `getUriForFile` in `runCatching`.
7. **[HIGH-05] Prevent Duplicate `ACTION_VIEW` Re-Import on Activity Recreation** (`MainActivity.kt:81, 277-290`) — Effort: **Low (15 min)**. Check `savedInstanceState == null` and clear consumed `ACTION_VIEW` intent data.
8. **[HIGH-02] Harden `TorrentForegroundService` Start & Notification PendingIntents** (`TorrentForegroundService.kt:192-204, 230-237`) — Effort: **Low (25 min)**. Catch `ForegroundServiceStartNotAllowedException` on API 31+ and prevent background `startService` crashes.
9. **[HIGH-04] Filter Deselected (`Priority.IGNORE`) Files & Deduplicate Concurrent SAF Exports** (`TorrentEngine.kt:349-390, 1604-1683`) — Effort: **Medium (45 min)**. Skip ignored files and guard active per-hash SAF exports.

### Phase 3 — Concurrency, Android 15 Compliance & Performance (~3–5 hours)
10. **[MED-01 & MED-02] Normalize `trackedHashes` Casing & Make `_settings` Updates Atomic** (`TorrentEngine.kt:267, 804, 976-985`) — Effort: **Low (30 min)**. Always `.lowercase()` keys in `trackedHashes`, use `_settings.update { ... }`, and guard `persist()` with `prefsMutex`.
11. **[MED-03] Stop Burning Android 15+ 6-Hour `dataSync` FGS Quota While Idle** (`MainActivity.kt:80`, `TorrentForegroundService.kt:67-115`) — Effort: **Medium (1 hr)**. Only run `TorrentForegroundService` while active transfers exist and bound `onTimeout` teardown strictly under 2.5s.
12. **[MED-04] Offload `refreshTorrentsSnapshot()` from Native Alert Thread & Cache Video Lookup** (`TorrentEngine.kt:317, 409, 1393, 1535`) — Effort: **Medium (1 hr)**. Coalesce snapshot refreshes asynchronously on `scope`, query `handle.status()` once per torrent, and cache the immutable largest-video path per `infoHash`.
13. **[MED-05] Stage Created Torrents on `defaultSaveDir` Mount & Move Cleanup Off Main Thread** (`TorrentCreator.kt:38, 81`, `CreateTorrentSheet.kt:85-92`) — Effort: **Medium (45 min)**. Eliminates multi-GB double copy and Main-thread `deleteRecursively()` jank.
14. **[MED-06, MED-07, MED-08] UI State Preservation (`rememberSaveable`), Move Destination Check, IPv6 CIDR & `Long` Speed Sums** — Effort: **Medium (1 hr)**.

### Phase 4 — Cleanup & Regression Test Suite (~2–3 hours)
15. **[LOW-01..04] Dependency/Dead-Code Cleanup, Word-Boundary `"sample"` Filter & R8 Hardening** (`app/build.gradle.kts:106`, `EnginePreferences.kt:150-160`, `TorrentFileFilter.kt:12`, `proguard-rules.pro`) — Effort: **Low (30 min)**.
16. **[LOW-05] Expand JVM JUnit Suite for `FileScannerRepository`, `TorrentCreator`, Pause/Guard Reducer & Billing Entitlements** (`app/src/test/...`) — Effort: **Medium (2 hrs)**.
