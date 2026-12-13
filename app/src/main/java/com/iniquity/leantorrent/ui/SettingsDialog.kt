package com.iniquity.leantorrent.ui

import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AppShortcut
import androidx.compose.material.icons.filled.BatteryAlert
import androidx.compose.material.icons.filled.Category
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.FilterAlt
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.PrivacyTip
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.iniquity.leantorrent.BuildConfig
import com.iniquity.leantorrent.billing.BillingManager
import com.iniquity.leantorrent.billing.DebugTierOverride
import com.iniquity.leantorrent.engine.EncryptionMode
import com.iniquity.leantorrent.engine.EngineSettings
import com.iniquity.leantorrent.engine.IpBlocklistManager
import com.iniquity.leantorrent.ui.components.BadgePill
import com.iniquity.leantorrent.ui.components.LabeledValue
import com.iniquity.leantorrent.ui.components.RateLimitField
import com.iniquity.leantorrent.ui.components.SectionCard
import com.iniquity.leantorrent.ui.components.SectionSubheader
import com.iniquity.leantorrent.ui.components.SettingToggleRow
import com.iniquity.leantorrent.ui.theme.AccentTheme
import com.iniquity.leantorrent.ui.theme.LeanColors
import com.iniquity.leantorrent.util.formatTimestamp
import com.iniquity.leantorrent.util.parseRateLimitKBps
import java.text.NumberFormat

@Immutable
data class SettingsActions(
    val onSelectDebugOverride: (DebugTierOverride) -> Unit,
    val onSaveOutgoingInterfaces: (String) -> Unit,
    val onSaveVpnOnly: (Boolean) -> Unit,
    val onSaveWifiOnly: (Boolean) -> Unit,
    val onSaveBatteryThreshold: (Int) -> Unit,
    val onSaveGlobalRateLimits: (Int, Int) -> Unit,
    val onSaveEncryptionMode: (EncryptionMode) -> Unit,
    val onSaveDhtEnabled: (Boolean) -> Unit,
    val onSavePexEnabled: (Boolean) -> Unit,
    val onSaveLsdEnabled: (Boolean) -> Unit,
    val onSaveAmoledTheme: (Boolean) -> Unit,
    val onSaveAutoFilterJunk: (Boolean) -> Unit,
    val onSaveAutoSortCompleted: (Boolean) -> Unit,
    val onSaveAccentTheme: (String) -> Unit,
    val onSelectLauncherIcon: (LauncherIconOption) -> Unit,
    val onPickSafFolder: () -> Unit,
    val onClearSafFolder: () -> Unit,
    val onToggleIpBlocklist: (Boolean) -> Unit,
    val onSaveIpBlocklistUrl: (String) -> Unit,
    val onFetchIpBlocklistUrl: (String) -> Unit,
    val onToggleIpBlocklistAutoUpdateWeekly: (Boolean) -> Unit,
    val onImportIpBlocklist: (Uri) -> Unit,
    val onClearIpBlocklist: () -> Unit
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsDialog(
    settings: EngineSettings,
    isPro: Boolean,
    isPatron: Boolean,
    isVpnActive: Boolean,
    debugOverride: DebugTierOverride,
    isImportingBlocklist: Boolean,
    actions: SettingsActions,
    onDismiss: () -> Unit,
    onUpgradeToPro: () -> Unit
) {
    val blocklistPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            actions.onImportIpBlocklist(uri)
        }
    }
    var ifaceInput by rememberSaveable(settings.outgoingInterfaces) {
        mutableStateOf(settings.outgoingInterfaces)
    }
    var blocklistUrlInput by rememberSaveable(settings.ipBlocklistUrl) {
        mutableStateOf(settings.ipBlocklistUrl)
    }
    var vpnOnly by rememberSaveable(settings.vpnOnly) {
        mutableStateOf(settings.vpnOnly)
    }
    var wifiOnly by rememberSaveable(settings.wifiOnly) {
        mutableStateOf(settings.wifiOnly)
    }
    var batteryThreshold by rememberSaveable(settings.pauseBelowBatteryPercent) {
        mutableIntStateOf(settings.pauseBelowBatteryPercent)
    }
    var globalDlInput by rememberSaveable(settings.globalDownloadLimitKBps) {
        mutableStateOf(settings.globalDownloadLimitKBps.takeIf { it > 0 }?.toString().orEmpty())
    }
    var globalUlInput by rememberSaveable(settings.globalUploadLimitKBps) {
        mutableStateOf(settings.globalUploadLimitKBps.takeIf { it > 0 }?.toString().orEmpty())
    }
    var encryptionModeId by rememberSaveable(settings.encryptionMode.id) {
        mutableStateOf(settings.encryptionMode.id)
    }
    var dhtEnabled by rememberSaveable(settings.dhtEnabled) {
        mutableStateOf(settings.dhtEnabled)
    }
    var pexEnabled by rememberSaveable(settings.pexEnabled) {
        mutableStateOf(settings.pexEnabled)
    }
    var lsdEnabled by rememberSaveable(settings.lsdEnabled) {
        mutableStateOf(settings.lsdEnabled)
    }
    var amoledTheme by rememberSaveable(settings.amoledTheme) {
        mutableStateOf(settings.amoledTheme)
    }
    var autoFilterJunk by rememberSaveable(settings.autoFilterJunkFiles) {
        mutableStateOf(settings.autoFilterJunkFiles)
    }
    var autoSortCompleted by rememberSaveable(settings.autoSortCompleted) {
        mutableStateOf(settings.autoSortCompleted)
    }
    var selectedAccentId by rememberSaveable(settings.accentThemeId) {
        mutableStateOf(settings.accentThemeId)
    }
    var selectedIconId by rememberSaveable(settings.launcherIconId) {
        mutableStateOf(settings.launcherIconId)
    }
    var showPrivacyPolicy by rememberSaveable { mutableStateOf(false) }
    val context = LocalContext.current
    val reviewerPatronUnlocked by BillingManager.reviewerPatronUnlockedFlow.collectAsStateWithLifecycle()
    var versionTapCount by remember { mutableIntStateOf(0) }
    var lastVersionTapMs by remember { mutableLongStateOf(0L) }
    var activeToast by remember { mutableStateOf<Toast?>(null) }
    fun showToast(message: String) {
        activeToast?.cancel()
        activeToast = Toast.makeText(context, message, Toast.LENGTH_SHORT).also { it.show() }
    }

    LaunchedEffect(isPatron) {
        if (!isPatron) {
            selectedAccentId = AccentTheme.EMERALD_CYAN.id
            selectedIconId = LauncherIconOption.DEFAULT.id
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
        title = {
            Text(
                text = "Engine & Privacy Settings",
                fontWeight = FontWeight.SemiBold
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                ProUpgradeBanner(
                    isPro = isPro,
                    isPatron = isPatron,
                    onUpgradeToPro = onUpgradeToPro
                )

                SectionCard(title = "File Filtering & Auto-Sort") {
                    SettingToggleRow(
                        icon = Icons.Default.FilterAlt,
                        title = "Auto-skip junk files",
                        subtitle = "Deselect .exe, .url, and *sample* automatically",
                        checked = autoFilterJunk,
                        onCheckedChange = { autoFilterJunk = it }
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.outline)
                    SettingToggleRow(
                        icon = Icons.Default.Category,
                        title = "Auto-Sort Completed Downloads",
                        subtitle = "Sort into Video, Audio, Games, Books, or Other",
                        checked = autoSortCompleted,
                        onCheckedChange = { autoSortCompleted = it }
                    )
                }

                AppearanceSettingsSection(
                    isPro = isPro,
                    isPatron = isPatron,
                    amoledTheme = amoledTheme,
                    onAmoledThemeChange = { amoledTheme = it },
                    wifiOnly = wifiOnly,
                    onWifiOnlyChange = { wifiOnly = it },
                    batteryThreshold = batteryThreshold,
                    onBatteryThresholdChange = { batteryThreshold = it },
                    debugOverride = debugOverride,
                    onSelectDebugOverride = actions.onSelectDebugOverride,
                    selectedAccentId = selectedAccentId,
                    onAccentIdChange = { selectedAccentId = it },
                    selectedIconId = selectedIconId,
                    onIconIdChange = { selectedIconId = it },
                    onUpgradeToPro = onUpgradeToPro
                )

                NetworkGuardSettingsSection(
                    settings = settings,
                    isVpnActive = isVpnActive,
                    isImportingBlocklist = isImportingBlocklist,
                    vpnOnly = vpnOnly,
                    onVpnOnlyChange = { vpnOnly = it },
                    ifaceInput = ifaceInput,
                    onIfaceInputChange = { ifaceInput = it },
                    blocklistUrlInput = blocklistUrlInput,
                    onBlocklistUrlInputChange = { blocklistUrlInput = it },
                    onToggleIpBlocklist = actions.onToggleIpBlocklist,
                    onFetchIpBlocklistUrl = actions.onFetchIpBlocklistUrl,
                    onSaveIpBlocklistUrl = actions.onSaveIpBlocklistUrl,
                    onPickBlocklistFile = {
                        blocklistPickerLauncher.launch(
                            arrayOf("text/plain", "application/gzip", "application/x-gzip", "*/*")
                        )
                    },
                    onClearIpBlocklist = actions.onClearIpBlocklist,
                    onToggleIpBlocklistAutoUpdateWeekly = actions.onToggleIpBlocklistAutoUpdateWeekly
                )

                StorageSettingsSection(
                    settings = settings,
                    onPickSafFolder = actions.onPickSafFolder,
                    onClearSafFolder = actions.onClearSafFolder
                )

                TransferSettingsSection(
                    globalDlInput = globalDlInput,
                    onGlobalDlInputChange = { globalDlInput = it },
                    globalUlInput = globalUlInput,
                    onGlobalUlInputChange = { globalUlInput = it },
                    encryptionModeId = encryptionModeId,
                    onEncryptionModeIdChange = { encryptionModeId = it },
                    dhtEnabled = dhtEnabled,
                    onDhtEnabledChange = { dhtEnabled = it },
                    pexEnabled = pexEnabled,
                    onPexEnabledChange = { pexEnabled = it },
                    lsdEnabled = lsdEnabled,
                    onLsdEnabledChange = { lsdEnabled = it }
                )

                AboutSupportSection(
                    dhtEnabled = dhtEnabled,
                    lsdEnabled = lsdEnabled,
                    pexEnabled = pexEnabled,
                    onOpenPrivacyPolicy = { showPrivacyPolicy = true }
                )

                Text(
                    text = "LeanTorrent v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            val now = System.currentTimeMillis()
                            val nextCount = if (now - lastVersionTapMs <= 2000L) {
                                versionTapCount + 1
                            } else {
                                1
                            }
                            lastVersionTapMs = now
                            if (nextCount >= 7) {
                                versionTapCount = 0
                                if (reviewerPatronUnlocked) {
                                    BillingManager.clearReviewerPatronUnlock()
                                    showToast("Reviewer Pro mode disabled")
                                } else {
                                    BillingManager.unlockReviewerPatron(BillingManager.REVIEWER_PATRON_CODE)
                                    showToast("Reviewer Pro mode enabled")
                                }
                            } else {
                                versionTapCount = nextCount
                                if (nextCount in 4..6) {
                                    val action = if (reviewerPatronUnlocked) "disable" else "enable"
                                    showToast("${7 - nextCount} steps away to $action reviewer Pro mode")
                                }
                            }
                        }
                        .padding(vertical = 6.dp)
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    actions.onSaveOutgoingInterfaces(ifaceInput)
                    actions.onSaveVpnOnly(vpnOnly)
                    actions.onSaveGlobalRateLimits(
                        parseRateLimitKBps(globalDlInput),
                        parseRateLimitKBps(globalUlInput)
                    )
                    actions.onSaveEncryptionMode(EncryptionMode.fromId(encryptionModeId))
                    actions.onSaveDhtEnabled(dhtEnabled)
                    actions.onSavePexEnabled(pexEnabled)
                    actions.onSaveLsdEnabled(lsdEnabled)
                    if (blocklistUrlInput.trim() != settings.ipBlocklistUrl) {
                        actions.onSaveIpBlocklistUrl(blocklistUrlInput)
                    }
                    actions.onSaveAutoFilterJunk(autoFilterJunk)
                    actions.onSaveAutoSortCompleted(autoSortCompleted)
                    if (isPro) {
                        actions.onSaveWifiOnly(wifiOnly)
                        actions.onSaveBatteryThreshold(batteryThreshold)
                        actions.onSaveAmoledTheme(amoledTheme)
                    }
                    val accentToSave = if (isPatron) selectedAccentId else AccentTheme.EMERALD_CYAN.id
                    actions.onSaveAccentTheme(accentToSave)
                    val iconToSave = if (isPatron) {
                        LauncherIconOption.fromId(selectedIconId)
                    } else {
                        LauncherIconOption.DEFAULT
                    }
                    if (iconToSave.id != settings.launcherIconId) {
                        actions.onSelectLauncherIcon(iconToSave)
                    }
                    onDismiss()
                }
            ) {
                Text("Save")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )

    if (showPrivacyPolicy) {
        PrivacyPolicyDialog(onDismiss = { showPrivacyPolicy = false })
    }
}

@Composable
private fun ProUpgradeBanner(
    isPro: Boolean,
    isPatron: Boolean,
    onUpgradeToPro: () -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = if (isPro) {
            LeanColors.TealAccent.copy(alpha = 0.12f)
        } else {
            MaterialTheme.colorScheme.surfaceVariant
        },
        border = BorderStroke(
            1.dp,
            if (isPro) LeanColors.TealAccent.copy(alpha = 0.4f) else MaterialTheme.colorScheme.outline
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Star,
                    contentDescription = null,
                    tint = if (isPro) LeanColors.TealAccent else LeanColors.AmberAccent
                )
                Text(
                    text = when {
                        isPatron -> "LeanTorrent Patron Active"
                        isPro -> "LeanTorrent Pro Active"
                        else -> "Upgrade to LeanTorrent Pro"
                    },
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold
                )
            }
            Text(
                text = when {
                    isPatron -> "All Pro & Patron extras unlocked (HUD themes, custom icons, speed limits)."
                    isPro -> "Pro active. Upgrade to Backer/Patron for HUD themes, custom icons & speed limits."
                    else -> "Unlock pure #000000 AMOLED theme, Wi-Fi Only guard, Battery auto-pause & Patron extras."
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (!isPatron) {
                Button(
                    onClick = onUpgradeToPro,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(8.dp)
                ) {
                    Text(if (isPro) "View Backer / Patron Tiers" else "Choose Support Tier")
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AppearanceSettingsSection(
    isPro: Boolean,
    isPatron: Boolean,
    amoledTheme: Boolean,
    onAmoledThemeChange: (Boolean) -> Unit,
    wifiOnly: Boolean,
    onWifiOnlyChange: (Boolean) -> Unit,
    batteryThreshold: Int,
    onBatteryThresholdChange: (Int) -> Unit,
    debugOverride: DebugTierOverride,
    onSelectDebugOverride: (DebugTierOverride) -> Unit,
    selectedAccentId: String,
    onAccentIdChange: (String) -> Unit,
    selectedIconId: String,
    onIconIdChange: (String) -> Unit,
    onUpgradeToPro: () -> Unit
) {
    SectionCard(title = "LeanTorrent Pro Controls") {
        SettingToggleRow(
            icon = Icons.Default.DarkMode,
            title = "AMOLED Black (#000000)",
            subtitle = "Pure black surfaces for OLED displays",
            checked = amoledTheme,
            onCheckedChange = onAmoledThemeChange,
            locked = !isPro,
            badgeLabel = if (!isPro) "PRO" else null,
            onLockedClick = onUpgradeToPro
        )

        HorizontalDivider(color = MaterialTheme.colorScheme.outline)

        SettingToggleRow(
            icon = Icons.Default.Wifi,
            title = "Wi-Fi Only",
            subtitle = "Auto-pause on cellular or metered networks",
            checked = wifiOnly,
            onCheckedChange = onWifiOnlyChange,
            locked = !isPro,
            badgeLabel = if (!isPro) "PRO" else null,
            onLockedClick = onUpgradeToPro
        )

        HorizontalDivider(color = MaterialTheme.colorScheme.outline)

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .then(if (!isPro) Modifier.clickable(onClick = onUpgradeToPro) else Modifier),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Default.BatteryAlert,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = if (isPro && batteryThreshold > 0) {
                                "Pause below $batteryThreshold% battery"
                            } else {
                                "Battery guard"
                            },
                            style = MaterialTheme.typography.labelLarge
                        )
                        if (!isPro) BadgePill(label = "PRO")
                    }
                }
                Switch(
                    checked = isPro && batteryThreshold > 0,
                    enabled = isPro,
                    onCheckedChange = if (isPro) {
                        { enabled -> onBatteryThresholdChange(if (enabled) 20 else 0) }
                    } else {
                        null
                    }
                )
            }
            if (isPro && batteryThreshold > 0) {
                Slider(
                    value = batteryThreshold.toFloat(),
                    onValueChange = { onBatteryThresholdChange(it.toInt()) },
                    valueRange = 5f..50f,
                    steps = 8
                )
            }
        }
    }

    if (BuildConfig.DEBUG) {
        SectionCard(title = "Debug Tier Preview") {
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                DebugTierOverride.entries.forEach { mode ->
                    FilterChip(
                        selected = debugOverride == mode,
                        onClick = { onSelectDebugOverride(mode) },
                        label = { Text(mode.name) }
                    )
                }
            }
        }
    }

    SectionCard(title = "Patron Customization") {
        SectionSubheader(
            icon = Icons.Default.Palette,
            title = "HUD Accent Theme",
            badgeLabel = if (!isPatron) "PATRON" else null
        )

        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            AccentTheme.entries.forEach { theme ->
                val allowed = !theme.requiresPatron || isPatron
                FilterChip(
                    selected = (selectedAccentId == theme.id) && allowed,
                    onClick = {
                        if (allowed) onAccentIdChange(theme.id) else onUpgradeToPro()
                    },
                    leadingIcon = {
                        Box(
                            modifier = Modifier
                                .size(10.dp)
                                .clip(CircleShape)
                                .background(theme.primary)
                        )
                    },
                    label = { Text(theme.label) }
                )
            }
        }

        HorizontalDivider(color = MaterialTheme.colorScheme.outline)

        SectionSubheader(
            icon = Icons.Default.AppShortcut,
            title = "Launcher Icon",
            badgeLabel = if (!isPatron) "PATRON" else null
        )

        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            LauncherIconOption.entries.forEach { option ->
                val allowed = option == LauncherIconOption.DEFAULT || isPatron
                FilterChip(
                    selected = (selectedIconId == option.id) && allowed,
                    onClick = {
                        if (allowed) onIconIdChange(option.id) else onUpgradeToPro()
                    },
                    label = { Text(option.label) }
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun NetworkGuardSettingsSection(
    settings: EngineSettings,
    isVpnActive: Boolean,
    isImportingBlocklist: Boolean,
    vpnOnly: Boolean,
    onVpnOnlyChange: (Boolean) -> Unit,
    ifaceInput: String,
    onIfaceInputChange: (String) -> Unit,
    blocklistUrlInput: String,
    onBlocklistUrlInputChange: (String) -> Unit,
    onToggleIpBlocklist: (Boolean) -> Unit,
    onFetchIpBlocklistUrl: (String) -> Unit,
    onSaveIpBlocklistUrl: (String) -> Unit,
    onPickBlocklistFile: () -> Unit,
    onClearIpBlocklist: () -> Unit,
    onToggleIpBlocklistAutoUpdateWeekly: (Boolean) -> Unit
) {
    SectionCard(title = "Privacy & Network") {
        val vpnStatusLabel = when {
            isVpnActive -> "Connected"
            vpnOnly -> "Paused — No VPN detected"
            else -> "No VPN detected"
        }
        val vpnStatusColor = when {
            isVpnActive -> LeanColors.EmeraldAccent
            vpnOnly -> LeanColors.CrimsonAccent
            else -> LeanColors.AmberAccent
        }

        SettingToggleRow(
            icon = Icons.Default.Security,
            title = "VPN-Only Guard",
            subtitle = "Pause transfers automatically when no active VPN tunnel is detected. Status: $vpnStatusLabel",
            checked = vpnOnly,
            onCheckedChange = onVpnOnlyChange
        )

        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            BadgePill(
                label = "VPN: $vpnStatusLabel",
                color = vpnStatusColor,
                cornerRadius = 6.dp,
                fontWeight = FontWeight.Medium,
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
            )
        }

        OutlinedTextField(
            value = ifaceInput,
            onValueChange = onIfaceInputChange,
            label = { Text("Outgoing interface (outgoing_interfaces, e.g. tun0)") },
            placeholder = { Text("Leave blank for all interfaces") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )

        Text(
            text = "Binding to tun0 blocks all BitTorrent traffic when your VPN disconnects.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        HorizontalDivider(color = MaterialTheme.colorScheme.outline)

        SettingToggleRow(
            icon = Icons.Default.Security,
            title = "Enable IP Blocklist",
            subtitle = "Filter peers via .p2p, .gz, or CIDR .txt lists. Zero outbound requests unless you fetch or opt in.",
            checked = settings.ipBlocklistEnabled,
            enabled = !isImportingBlocklist,
            onCheckedChange = onToggleIpBlocklist
        )

        OutlinedTextField(
            value = blocklistUrlInput,
            onValueChange = onBlocklistUrlInputChange,
            label = { Text("Blocklist URL") },
            placeholder = { Text(IpBlocklistManager.DEFAULT_BLOCKLIST_URL) },
            singleLine = true,
            enabled = !isImportingBlocklist,
            modifier = Modifier.fillMaxWidth()
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Button(
                onClick = { onFetchIpBlocklistUrl(blocklistUrlInput) },
                enabled = !isImportingBlocklist && blocklistUrlInput.isNotBlank(),
                modifier = Modifier.weight(1f)
            ) {
                if (isImportingBlocklist) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp
                    )
                    Spacer(Modifier.width(8.dp))
                    Text("Fetching...")
                } else {
                    Text("Fetch & Apply")
                }
            }
            TextButton(
                onClick = {
                    onBlocklistUrlInputChange(IpBlocklistManager.DEFAULT_BLOCKLIST_URL)
                    onSaveIpBlocklistUrl(IpBlocklistManager.DEFAULT_BLOCKLIST_URL)
                },
                enabled = !isImportingBlocklist &&
                    blocklistUrlInput != IpBlocklistManager.DEFAULT_BLOCKLIST_URL
            ) {
                Text("Reset Default")
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedButton(
                onClick = onPickBlocklistFile,
                enabled = !isImportingBlocklist,
                modifier = Modifier.weight(1f),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
            ) {
                Icon(Icons.Default.FolderOpen, contentDescription = null)
                Spacer(Modifier.width(6.dp))
                Text("Import Local File")
            }
            if ((settings.ipBlocklistFileName != null || settings.ipBlocklistRuleCount > 0) &&
                !isImportingBlocklist
            ) {
                TextButton(onClick = onClearIpBlocklist) {
                    Text("Clear")
                }
            }
        }

        SettingToggleRow(
            icon = Icons.Default.Security,
            title = "Auto-Update Weekly",
            subtitle = "Off by default. Refreshes from URL every 7 days when blocklist is enabled.",
            checked = settings.ipBlocklistAutoUpdateWeekly,
            enabled = !isImportingBlocklist,
            onCheckedChange = onToggleIpBlocklistAutoUpdateWeekly
        )

        val formattedCount = remember(settings.ipBlocklistRuleCount) {
            NumberFormat.getIntegerInstance().format(settings.ipBlocklistRuleCount)
        }
        val lastUpdatedText = remember(settings.ipBlocklistLastUpdated) {
            settings.ipBlocklistLastUpdated.takeIf { it > 0L }?.let(::formatTimestamp)
        }
        val blocklistStatus = when {
            isImportingBlocklist -> "Downloading / parsing blocklist locally..."
            settings.ipBlocklistRuleCount > 0 && settings.ipBlocklistEnabled -> {
                val namePart = settings.ipBlocklistFileName?.let { "$it · " }.orEmpty()
                val datePart = lastUpdatedText?.let { " · Updated $it" }.orEmpty()
                "$namePart$formattedCount ranges active$datePart"
            }
            settings.ipBlocklistRuleCount > 0 -> {
                val namePart = settings.ipBlocklistFileName?.let { "$it · " }.orEmpty()
                "$namePart$formattedCount ranges loaded (disabled)"
            }
            else -> "No blocklist loaded"
        }
        Text(
            text = blocklistStatus,
            style = MaterialTheme.typography.bodySmall,
            color = if (settings.ipBlocklistEnabled && settings.ipBlocklistRuleCount > 0) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            }
        )
    }
}

@Composable
private fun StorageSettingsSection(
    settings: EngineSettings,
    onPickSafFolder: () -> Unit,
    onClearSafFolder: () -> Unit
) {
    SectionCard(title = "Scoped Storage") {
        Text(
            text = settings.defaultSavePath,
            style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedButton(
                onClick = onPickSafFolder,
                modifier = Modifier.weight(1f),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
            ) {
                Icon(Icons.Default.FolderOpen, contentDescription = null)
                Spacer(Modifier.width(6.dp))
                Text(if (settings.safTreeUri == null) "Pick SAF Folder" else "Change SAF")
            }
            if (settings.safTreeUri != null) {
                TextButton(onClick = onClearSafFolder) {
                    Text("Reset")
                }
            }
        }

        if (settings.safTreeUri != null) {
            Text(
                text = "SAF Export: ${settings.safTreeUri}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary,
                maxLines = 2
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TransferSettingsSection(
    globalDlInput: String,
    onGlobalDlInputChange: (String) -> Unit,
    globalUlInput: String,
    onGlobalUlInputChange: (String) -> Unit,
    encryptionModeId: String,
    onEncryptionModeIdChange: (String) -> Unit,
    dhtEnabled: Boolean,
    onDhtEnabledChange: (Boolean) -> Unit,
    pexEnabled: Boolean,
    onPexEnabledChange: (Boolean) -> Unit,
    lsdEnabled: Boolean,
    onLsdEnabledChange: (Boolean) -> Unit
) {
    SectionCard(title = "Bandwidth & Protocol") {
        SectionSubheader(
            icon = Icons.Default.Speed,
            title = "Global Speed Limits (0 = Unlimited)"
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            RateLimitField(
                value = globalDlInput,
                onValueChange = onGlobalDlInputChange,
                label = "Download KB/s",
                modifier = Modifier.weight(1f)
            )
            RateLimitField(
                value = globalUlInput,
                onValueChange = onGlobalUlInputChange,
                label = "Upload KB/s",
                modifier = Modifier.weight(1f)
            )
        }

        HorizontalDivider(color = MaterialTheme.colorScheme.outline)

        SectionSubheader(
            icon = Icons.Default.Lock,
            title = "Protocol Encryption"
        )

        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            EncryptionMode.entries.forEach { mode ->
                FilterChip(
                    selected = encryptionModeId == mode.id,
                    onClick = { onEncryptionModeIdChange(mode.id) },
                    label = { Text(mode.label) }
                )
            }
        }

        HorizontalDivider(color = MaterialTheme.colorScheme.outline)

        Text(
            text = "Peer Discovery",
            style = MaterialTheme.typography.labelLarge
        )

        SettingToggleRow(
            icon = Icons.Default.Wifi,
            title = "DHT (Distributed Hash Table)",
            subtitle = "Discover peers without relying solely on trackers",
            checked = dhtEnabled,
            onCheckedChange = onDhtEnabledChange
        )

        SettingToggleRow(
            icon = Icons.Default.Wifi,
            title = "PeX (Peer Exchange)",
            subtitle = "Share known peer lists directly with connected peers",
            checked = pexEnabled,
            onCheckedChange = onPexEnabledChange
        )

        SettingToggleRow(
            icon = Icons.Default.Wifi,
            title = "LSD (Local Service Discovery)",
            subtitle = "Find peers on the same local Wi-Fi network",
            checked = lsdEnabled,
            onCheckedChange = onLsdEnabledChange
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AboutSupportSection(
    dhtEnabled: Boolean,
    lsdEnabled: Boolean,
    pexEnabled: Boolean,
    onOpenPrivacyPolicy: () -> Unit
) {
    SectionCard(title = "Privacy & Protocol") {
        OutlinedButton(
            onClick = onOpenPrivacyPolicy,
            modifier = Modifier.fillMaxWidth(),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
        ) {
            Icon(Icons.Default.PrivacyTip, contentDescription = null)
            Spacer(Modifier.width(6.dp))
            Text("Privacy Policy (Offline)")
        }

        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            BadgePill(
                label = if (dhtEnabled) "DHT: ON" else "DHT: OFF",
                color = if (dhtEnabled) LeanColors.TealAccent else LeanColors.AmberAccent,
                cornerRadius = 6.dp,
                fontWeight = FontWeight.Medium,
                contentPadding = PaddingValues(horizontal = 7.dp, vertical = 3.dp)
            )
            BadgePill(
                label = if (lsdEnabled) "LSD: ON" else "LSD: OFF",
                color = if (lsdEnabled) LeanColors.TealAccent else LeanColors.AmberAccent,
                cornerRadius = 6.dp,
                fontWeight = FontWeight.Medium,
                contentPadding = PaddingValues(horizontal = 7.dp, vertical = 3.dp)
            )
            BadgePill(
                label = if (pexEnabled) "PEX: ON" else "PEX: OFF",
                color = if (pexEnabled) LeanColors.TealAccent else LeanColors.AmberAccent,
                cornerRadius = 6.dp,
                fontWeight = FontWeight.Medium,
                contentPadding = PaddingValues(horizontal = 7.dp, vertical = 3.dp)
            )
            BadgePill(
                label = "ZERO TELEMETRY",
                color = LeanColors.TealAccent,
                cornerRadius = 6.dp,
                fontWeight = FontWeight.Medium,
                contentPadding = PaddingValues(horizontal = 7.dp, vertical = 3.dp)
            )
        }
    }
}

@Composable
private fun PrivacyPolicyDialog(onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
        title = { Text("Privacy Policy") },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                LabeledValue(
                    label = "Zero Data Collection",
                    value = "LeanTorrent collects zero user data, device identifiers, usage analytics, or crash reports."
                )
                LabeledValue(
                    label = "No Third-Party Tracking or Ad SDKs",
                    value = "This app includes no analytics, crashlytics, ad networks, or built-in torrent search scrapers."
                )
                LabeledValue(
                    label = "Strictly On-Device Activity",
                    value = "All torrent metadata, resume files, preferences, and peer-to-peer connections stay strictly on your device. Optional LeanTorrent Pro purchases are handled directly by Google Play Billing with local signature verification."
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Close")
            }
        }
    )
}
