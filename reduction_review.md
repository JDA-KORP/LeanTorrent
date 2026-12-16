# LeanTorrent — Code Reduction, Deduplication & Structural Review

**Scope:** Read-only audit of `com.iniquity.leantorrent` (`engine`, `service`, `files`, `billing`, `ui`, `util`, Gradle build, manifest, ProGuard, and resources).  
**Note:** `ArchiveExtractor.kt` was checked and confirmed **absent** from the repository.

---

## Executive Summary

- **Estimated Total Net Reduction:** **~924 lines** (~12–14% of application/build code) with **zero feature or guard regressions**.
- **Top Architectural Wins:**
  1. **Decompose `TorrentEngine.kt` (2,008 lines) & `SettingsDialog.kt` (1,077 lines):** Split `TorrentEngine.kt` into `TorrentModels.kt`, `SafExporter.kt`, `SystemGuardController.kt`, and core session management (~1,150 lines); split `SettingsDialog` (938 lines in one composable) into focused section composables backed by a `@Immutable SettingsActions` holder.
  2. **Shared Storage & SAF Primitives (`StorageUtils.kt`):** Collapse 5 duplicated file/SAF helpers (`moveAtomicallyTo`, `resolveDocumentDisplayName`, `uniqueFileName`, `guessMimeType`, `copyToSafDocument`) across `TorrentEngine`, `FileScannerRepository`, `IpBlocklistManager`, `ResumeStorage`, and `TorrentCreator` (`-73 lines`).
  3. **Compose Primitives in `LeanComponents.kt` & `Formatters.kt`:** Eliminate repeated bordered cards, subheaders, `LabeledValue` rows, confirmation dialogs, rate-limit `OutlinedTextField`s, `Toast` wrappers, and 26 `remember { { ... } }` pass-through lambdas in `MainActivity.kt` (`-385 lines`).
  4. **Hot-Path & Concurrency Cleanup:** Coalesce `refreshTorrentsSnapshot()` onto a `Channel.CONFLATED` coroutine (offloading `findLargestVideoFile` disk `stat()` calls off libtorrent's alert thread), remove redundant `prefsMutex`, `isVpnActiveState`, and `hasResolvedRealPurchases` mirrors, and consolidate `EnginePreferences` setters (`-65 lines`).

| Category | Est. Net Reduction |
| :--- | ---: |
| 1. Dead Code & Dependencies | `-95 lines` |
| 2. UI & Compose Deduplication | `-385 lines` |
| 3. Storage/SAF & Engine Simplification | `-296 lines` |
| 4. Maintainability & Signal-to-Noise | `-148 lines` |
| **Total** | **`-924 lines`** |

---

## 1. Dead Code & Dependencies

### 1.1 Unused `androidx-fragment-ktx` Dependency (`-3 lines`)
- **Location:** `gradle/libs.versions.toml:11,30`, `app/build.gradle.kts:115`
- **Problem:** `fragmentKtx = "1.8.5"` / `androidx-fragment-ktx` has **0** imports or usages in `app/src/main` or `app/src/test`.
- **Fix:** Remove `fragmentKtx`, `androidx-fragment-ktx`, and `implementation(libs.androidx.fragment.ktx)`.

### 1.2 Unused `testInstrumentationRunner` Config (`-1 line`)
- **Location:** `app/build.gradle.kts:29`
- **Problem:** `testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"` is declared, but `app/src/androidTest` does not exist and no `androidTestImplementation` dependencies are configured.
- **Fix:** Remove line 29.

### 1.3 Unused `CHANGE_WIFI_MULTICAST_STATE` Permission (`-1 line`)
- **Location:** `app/src/main/AndroidManifest.xml:7`
- **Problem:** Declared in the manifest, but `WifiManager.MulticastLock` (`createMulticastLock`) is never acquired anywhere in `app/src/main`.
- **Fix:** Remove line 7 (re-add only if `MulticastLock` is ever implemented).

### 1.4 Unused `<files-path>` Entry in `file_paths.xml` (`-1 line`)
- **Location:** `app/src/main/res/xml/file_paths.xml:5`
- **Problem:** `<files-path name="files" path="Downloads/" />` is unused; `TorrentEngine.kt:568-569` only resolves download directories via `externalMediaDirs` (`external-media-path`) and `getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)` (`external-files-path`).
- **Fix:** Remove line 5.

### 1.5 Unused `EnginePreferences` Pause Setters & Redundant `.toSet()` (`-13 lines`)
- **Location:** `EnginePreferences.kt:212-213, 217-227`
- **Problem:** `setGloballyPaused`, `setManuallyPausedHashes`, and `setGuardPausedHashes` are never called (`TorrentEngine.persistPauseStateNow()` at `TorrentEngine.kt:1493-1498` exclusively uses `setPauseState`). Additionally, `setPauseState` (`212-213`) calls `.toSet()` on sets already snapshotted via `.toSet()` at `TorrentEngine.kt:1488-1489`.
- **Fix:** Delete the 3 unused setters and redundant `.toSet()` calls.

### 1.6 Unused `IpBlocklistManager.importFromStream` (`-9 lines`)
- **Location:** `IpBlocklistManager.kt:67-75`
- **Problem:** Never referenced in `main` or `test` sources.
- **Fix:** Remove `importFromStream`.

### 1.7 Dead `isPublicDownloads` Parameter & Branches (`-5 lines`)
- **Location:** `FileScannerRepository.kt:65, 87-122, 148, 160-161`
- **Problem:** Both callers (`65`, `148`) hardcode `isPublicDownloads = false`, leaving `if (isPublicDownloads && !isTorrent) continue` (`105`) and `if (isPublicDownloads) return "Downloads"` (`161`) unreachable.
- **Fix:** Remove the `isPublicDownloads` parameter and its dead branches.

### 1.8 Bypassed `filterExportableRelativePaths` & Single-Use Wrappers in `TorrentEngine.kt` (`-20 lines`)
- **Location:** `TorrentEngine.kt:974-975` (`clampRateLimitBytesPerSec`), `1582-1588` (`writeResumeFile`, `deleteResumeFile`), `1613-1621` (`isHandlePaused`, `isHandleSequential` vs inline bitmasks at `1832-1833`), `1889-1898, 1911-1915` (`filterExportableRelativePaths`).
- **Problem:** `exportToSafIfConfigured` (`1911-1915`) rebuilds `ignoredIndices` inline instead of calling `filterExportableRelativePaths(rawPaths, priorities)` (otherwise only called by tests), and 5 tiny forwarding methods wrap `TorrentEngineHelpers` / `ResumeStorage` / bitmask checks.
- **Fix:** Call `filterExportableRelativePaths` directly in `exportToSafIfConfigured`, call `TorrentEngineHelpers` / `ResumeStorage` directly, and replace flag checks with a `TorrentStatus.hasFlag(flag)` extension.

### 1.9 Redundant `hasResolvedRealPurchases` & Duplicate `initialize()` Calls (`-6 lines`)
- **Location:** `BillingManager.kt:68-69, 134-135, 198, 319-320, 391, 394`; `MainActivity.kt:78-79` vs `LeanTorrentApp.kt:10-11`
- **Problem:** `@Volatile private var hasResolvedRealPurchases` mirrors `_billingHasResolvedRealPurchasesFlow.value` in lockstep; `MainActivity.onCreate` re-calls `BillingManager.initialize(this)` and `TorrentEngine.initialize(this)` already called in `LeanTorrentApp.onCreate()`.
- **Fix:** Read `_billingHasResolvedRealPurchasesFlow.value` directly (`-4 lines`) and remove the duplicate `initialize()` calls in `MainActivity.kt` (`-2 lines`).

### 1.10 Redundant UI Arguments, Subheader & Duplicate `PATRON` Badge (`-36 lines`)
- **Location:** `SettingsDialog.kt:515, 799, 808, 817` (`enabled = true`), `SettingsDialog.kt:484-497` vs `510-517`, `LeanTorrentBrand.kt:169-186` (and imports `3, 9, 11, 12, 28, 29`)
- **Problem:**
  - `SettingToggleRow` already defaults `enabled: Boolean = true` (`LeanComponents.kt:128`).
  - Inside `"Privacy & Network"`, a standalone `Row` (`484-497`) renders `Icons.Default.Security` + `"VPN Kill-Switch (outgoing_interfaces)"` right above `SettingToggleRow(icon = Icons.Default.Security, title = "VPN-Only Guard", ...)`.
  - `LeanTorrentBrand.kt:169-186` re-implements `BadgePill` (`LeanComponents.kt:66-88`) with raw `Surface` + `Text("PATRON")`, pulling in 5 otherwise-unused imports.
- **Fix:** Drop `enabled = true` (`-4 lines`), remove the redundant subheader (`-14 lines`, moving `"outgoing_interfaces"` into the `OutlinedTextField` label at `L536`), and replace `LeanTorrentBrand.kt:170-185` with `BadgePill` (`-18 lines`).

> **Verified Clean (Keep As-Is):** `app/proguard-rules.pro:1-7` has no unused rules; all 4 `<activity-alias>` entries in `AndroidManifest.xml:44-94` and adaptive icon XMLs are actively used by `IconManager.kt`. *(Note: `androidx-lifecycle-runtime-ktx` at `app/build.gradle.kts:104` and `androidx-ui-graphics` at `L109` are likely redundant transitive dependencies, `not verified` via `:app:dependencies`.)*

---

## 2. UI & Compose Deduplication

### 2.1 Consolidate Repeated Primitives into `LeanComponents.kt` (`-240 lines`)

| Primitive to Add/Extend | Replaces / Eliminates | Locations | Est. Savings |
| :--- | :--- | :--- | ---: |
| `SettingToggleRow(icon: ImageVector? = null, ...)` | Inline `Switch` row for `"Private Torrent"` | `CreateTorrentSheet.kt:206-226` | `-14 lines` |
| `SettingActionRow(icon, title, subtitle, onClick, badgeLabel, monospaceSubtitle)` | Clickable `Surface`+`Row`+`Icon`+`Column`+`BadgePill` | `TorrentDetailsSheet.kt:317-358` | `-22 lines` |
| `SectionSubheader(icon, title, badgeLabel = null)` | 5 identical `Row(spacedBy = 8.dp)` subheaders | `SettingsDialog.kt:397-411, 445-459, 484-497, 713-726, 758-771` | `-35 lines` |
| `LeanCard(accentColor, cornerRadius, onClick, content)` | 8 repeated bordered `Surface(10.dp)` banners & info cards | `LeanTorrentScreen.kt:286-300, 651-692`, `FileManagerScreen.kt:169-195, 199-236`, `ProUpgradeDialog.kt:66-86`, `CreateTorrentSheet.kt:281-354`, `TorrentDetailsSheet.kt:247-267, 517-543` | `-45 lines` |
| `LabeledValue(label, value, monospace = false)` | `PerkLine`, `InfoRow`, Save Path block, Privacy Policy pairs | `ProUpgradeDialog.kt:173-186`, `FileManagerScreen.kt:738-750`, `TorrentDetailsSheet.kt:257-265`, `SettingsDialog.kt:1045-1068` | `-25 lines` |
| `ConfirmActionDialog(title, message, confirmLabel, isDestructive, onConfirm, onDismiss)` | Destructive `AlertDialog` boilerplate | `TorrentDetailsSheet.kt:166-191`, `FileManagerScreen.kt:378-426` | `-22 lines` |
| `RateLimitField` + `Formatters.parseRateLimitKBps(raw, maxKBps)` | 4 identical 7-digit numeric `OutlinedTextField`s & clamping | `SettingsDialog.kt:732-753, 910-913`, `TorrentDetailsSheet.kt:575-592, 598-600` | `-24 lines` |
| `BadgePill(..., leadingIcon: ImageVector? = null)` + `CompactPill` defaults | 5 repeated 4-arg `BadgePill` overrides + custom VPN pill | `SettingsDialog.kt:524-530, 838-865`, `LeanTorrentScreen.kt:542-568` | `-25 lines` |
| `ChipFlowRow` / `FilterChipGroup<T>` | 6 repeated `FlowRow` + `FilterChip` selector groups | `SettingsDialog.kt:380-392, 413-441, 461-480, 773-785`, `CreateTorrentSheet.kt:193-204`, `FileManagerScreen.kt:145-166` | `-25 lines` |
| `Formatters.formatTimestamp(epochMs)` | Duplicate `DateFormat.getDateTimeInstance(MEDIUM, SHORT)` | `SettingsDialog.kt:642-649`, `FileManagerScreen.kt:696-699` | `-6 lines` |

### 2.2 Eliminate 26 Pass-Through Lambdas & Boilerplate in `MainActivity.kt` (`-70 lines`)
- **Location:** `MainActivity.kt:46-49, 134-152, 166-171, 183-204, 212-220, 302-311`
- **Problem:** `MainActivity` wraps 26 single-call methods (`TorrentEngine.stopSeeding`, `BillingManager.setDebugOverride`, `copyMagnetToClipboard`, `openVideoFile`, etc.) in `remember { { ... -> ... } }`, even though `L253` already passes `TorrentEngine::getTorrentDetails` directly. `TorrentForegroundService.start(this)` + `TorrentEngine.addTorrentFile(this, uri)` is also duplicated 3 times.
- **Fix:** Pass bound method references directly (`TorrentEngine::stopSeeding`, `::copyMagnetToClipboard`) and extract `private fun importTorrentUri(uri: Uri)`.

### 2.3 Collapse 32/54 Positional Callbacks into `@Immutable SettingsActions` (`-60 lines`)
- **Location:** `MainActivity.kt`, `LeanTorrentScreen.kt:97-151, 358-390`, `SettingsDialog.kt:92-130`
- **Problem:** `LeanTorrentScreen` takes 54 parameters and forwards 25 individual `onSave*` / `onToggle*` lambdas verbatim to `SettingsDialog`.
- **Fix:** Group them into `@Immutable data class SettingsActions(...)` passed from `MainActivity` through `LeanTorrentScreen` to `SettingsDialog`.

### 2.4 Local `showToast` Helper in `SettingsDialog.kt` (`-12 lines`)
- **Location:** `SettingsDialog.kt:892-897, 991-996, 1009-1014`
- **Fix:** Replace 3 identical cancel-and-show `Toast` blocks with a local `fun showToast(msg: String)`.

---

## 3. Storage/SAF & Engine Simplification

### 3.1 Extract Shared `StorageUtils.kt` (`-73 lines`)
- **Locations & Duplication:**
  - `moveAtomically`: `ResumeStorage.kt:24-39` == `IpBlocklistManager.kt:353-368` (`-18 lines`)
  - `OpenableColumns.DISPLAY_NAME` query: `IpBlocklistManager.kt:338-351` == `TorrentCreator.kt:187-203` == `TorrentEngine.kt:770-773` (`-22 lines`)
  - `"name (n).ext"` collision loop: `FileScannerRepository.kt:405-417` == `TorrentEngine.kt:1991-2001` (`-15 lines`)
  - `guessMimeType`: `FileScannerRepository.kt:419-424` == `TorrentEngine.kt:2003-2007` (`-6 lines`)
  - SAF stream copy + delete-on-failure: `FileScannerRepository.kt:300-314` == `TorrentEngine.kt:1975-1985` (`-12 lines`)
- **Fix:** Consolidate into `StorageUtils.kt` (`File.moveAtomicallyTo`, `Context.resolveDocumentDisplayName`, `uniqueFileName`, `guessMimeType`, `ContentResolver.copyToSafDocument`).

### 3.2 Deduplicate `TorrentEngine.kt` Control Flows (`-106 lines`)
- **`prepareAddFlagsLocked(hash: String?)` (`-20 lines`):** `addMagnet` (`725-747`) and `addTorrentFile` (`781-800`) repeat identical `PAUSED`/`AUTO_MANAGED`/`DISABLE_PEX` flag and pause-state setup.
- **`TorrentHandle.setPausedState(paused: Boolean)` (`-18 lines`):** Replaces 7 identical `unsetFlags/setFlags/pause/resume` blocks (`401-403, 408-410, 839-841, 855-857, 893-895, 919-921, 1785-1787, 1804-1806`).
- **`runBlocklistImport(...)` (`-32 lines`):** `fetchIpBlocklistFromUrl` (`1344-1373`) and `importIpBlocklist` (`1382-1409`) duplicate `_isImportingBlocklist`, metadata persistence, `_settings.update`, `set_ip_filter`, and error handling.
- **`dispatchSafExport(...)` (`-16 lines`):** Consolidates 5 identical `torrentFile()` / `filePriorities()` / `exportToSafIfConfigured` dispatches in alert handlers (`474-476, 483-488, 504-506, 518-520`).
- **`updateSetting(..., applySessionSettings = true)` (`-20 lines`):** Removes 5 duplicate `afterPersist = { if (initialized.get()) sessionManager.applySettings(...) }` lambdas (`1139-1261`).

### 3.3 Remove Redundant State Mirrors & Offload Hot-Path Alert Work (`-9 lines`, Major Perf Win)
- **Duplicate `isVpnActiveState` (`TorrentEngine.kt:279-280, 309-310, 1708-1712, 1758`):** Always identical to `_isVpnActive.value`. Remove `isVpnActiveState` (`-4 lines`).
- **Redundant `prefsMutex` (`TorrentEngine.kt:260, 1132-1134, 1490-1499`):** `DataStore.edit` is already internally serialized by its own mutex (`-5 lines`).
- **Hot-path `refreshTorrentsSnapshot()` (`TorrentEngine.kt:431, 493, 508, 523, 526, 543, 549, 701, 1820-1869`):** Runs synchronously on libtorrent's `AlertListener` thread on every `StateChangedAlert` and every 1s ticker, invoking `findLargestVideoFile(handle)` (`1652-1674`) which performs synchronous `File.exists()` / `File.length()` `stat()` calls for every file of every torrent.
  - **Fix:** Send triggers to a `Channel<Unit>(Channel.CONFLATED)` consumed on `scope` (coalescing bursty alerts off the JNI alert thread) and cache `largestVideoPath` keyed by `(infoHash, savePath, totalDone)`.

### 3.4 Simplify `EnginePreferences.kt` & `TorrentForegroundService.kt` (`-108 lines`)
- **`EnginePreferences.kt:129-267` (`-65 lines`):** Replace 20+ repetitive 3-line `set*` functions with a generic `suspend fun <T> set(context: Context, key: Preferences.Key<T>, value: T)` (or `edit(context) { ... }`).
- **`PersistedSettings.toEngineSettings(defaultSavePath)` (`-24 lines`):** Replaces the 25-line field-by-field copy in `TorrentEngine.kt:584-608`.
- **`TorrentForegroundService.kt:120-121, 177-178, 210-242` (`-19 lines`):** Extract `serviceActionPendingIntent(requestCode, action)` (`-16 lines`) and cache `notificationManager by lazy { ... }` (`-3 lines`).

---

## 4. Maintainability & Signal-to-Noise Improvements

### 4.1 Split Monolithic Files into Cohesive Units
- **`TorrentEngine.kt` (2,008 lines -> ~1,150 lines):**
  - `TorrentModels.kt`: Public data classes/enums (`71-166`).
  - `SafExporter.kt`: SAF export & category auto-sort (`1889-2007`).
  - `SystemGuardController.kt`: `ConnectivityManager.NetworkCallback`, battery, Wi-Fi, and VPN guard evaluation (`321-358, 1676-1818`).
  - `TorrentEngine.kt`: Core session, alerts, and torrent handle lifecycle.
- **`SettingsDialog.kt` (1,077 lines -> `-30 lines` + scoped recompositions):** Break the 938-line `SettingsDialog` function into private section composables (`ProUpgradeBanner`, `ProControlsSection`, `PatronCustomizationSection`, `PrivacyNetworkSection`, `IpBlocklistSection`, `BandwidthProtocolSection`, `ReviewerAccessDialog`).
- **`LeanTorrentScreen.kt:417-476`:** Extract the 60-line `repeatOnLifecycle` details polling block into `private fun TorrentDetailsHost(...)` to isolate recompositions.

### 4.2 Collapse Repetitive Coroutine & Menu Boilerplate in `FileManagerScreen.kt` (`-50 lines`)
- **Location:** `FileManagerScreen.kt:324-340, 351-373, 393-414` and `578-610`
- **Fix:** Extract `fun runFileOp(block: suspend (Set<String>) -> Result<String>)` for the 3 dialog handlers (`-35 lines`), and replace the 6 repeated `DropdownMenuItem` blocks with a `data class FileMenuAction(label, icon, isDestructive, onClick)` list (`-15 lines`).

### 4.3 Replace `when` Chains with Data-Driven Maps & Helpers (`-68 lines`)
- **`TorrentEngine.kt:190-208, 663-672` (`-18 lines`):** Replace 3 `when` blocks for `EncryptionMode` / `EncPolicyType` / `EncLevelType` with lookup maps (`Map<EncryptionMode, EncryptionSpec>`).
- **`TorrentEngine.kt:1871-1887` (`-6 lines`):** Replace `mapTransferState` `when (status.state())` chain with `STATE_MAP: Map<TorrentStatus.State, TorrentTransferState>`.
- **`LeanTorrentScreen.kt:703-711`:** Move `TorrentTransferState` badge `(label, color)` mapping into a lookup map / extension property.
- **`SettingsDialog.kt:1045-1068` (`-10 lines`):** Replace 3 hardcoded sections in `PrivacyPolicyDialog` with a `listOf(...)` rendered via `LabeledValue`.
- **`BillingManager.kt` (`-28 lines`):**
  - Add `pro: Boolean? = null, patron: Boolean? = null` to `DebugTierOverride` (`49-54`), collapsing the 20-line `when` in `recomputeEntitlements()` (`366-385`) to 5 lines (`-14 lines`).
  - Replace the 4-branch `||` check (`252-259`) with `billingResult.responseCode in RETRYABLE_BILLING_CODES` (`-4 lines`).
  - Extract `setReviewerPatronUnlocked(unlocked: Boolean)` (`209-224`) and `recordOwnedProducts(products)` (`347-360`) (`-10 lines`).
- **`app/build.gradle.kts:11-16, 86-91` (`-6 lines`):** Extract `fun loadProperties(name: String): Properties` to deduplicate `keystore.properties` and `local.properties` loading.
