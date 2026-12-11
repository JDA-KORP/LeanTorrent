package com.iniquity.leantorrent.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BatteryAlert
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.FilterAlt
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.PrivacyTip
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.iniquity.leantorrent.engine.EngineSettings
import com.iniquity.leantorrent.ui.theme.LeanColors

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsDialog(
    settings: EngineSettings,
    isPro: Boolean,
    proPrice: String?,
    onDismiss: () -> Unit,
    onUpgradeToPro: () -> Unit,
    onSaveOutgoingInterfaces: (String) -> Unit,
    onSaveWifiOnly: (Boolean) -> Unit,
    onSaveBatteryThreshold: (Int) -> Unit,
    onSaveAmoledTheme: (Boolean) -> Unit,
    onSaveAutoFilterJunk: (Boolean) -> Unit,
    onPickSafFolder: () -> Unit,
    onClearSafFolder: () -> Unit
) {
    var ifaceInput by remember(settings.outgoingInterfaces) {
        mutableStateOf(settings.outgoingInterfaces)
    }
    var wifiOnly by remember(settings.wifiOnly) {
        mutableStateOf(settings.wifiOnly)
    }
    var batteryThreshold by remember(settings.pauseBelowBatteryPercent) {
        mutableIntStateOf(settings.pauseBelowBatteryPercent)
    }
    var amoledTheme by remember(settings.amoledTheme) {
        mutableStateOf(settings.amoledTheme)
    }
    var autoFilterJunk by remember(settings.autoFilterJunkFiles) {
        mutableStateOf(settings.autoFilterJunkFiles)
    }
    var showPrivacyPolicy by remember { mutableStateOf(false) }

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
                                text = if (isPro) "LeanTorrent Pro Active" else "Upgrade to LeanTorrent Pro",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                        Text(
                            text = if (isPro) {
                                "AMOLED #000000 theme, Wi-Fi Only guard, and Battery threshold auto-pause unlocked."
                            } else {
                                "Unlock pure #000000 AMOLED theme, Wi-Fi Only guard, and Battery threshold auto-pause."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (!isPro) {
                            Button(
                                onClick = onUpgradeToPro,
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(8.dp)
                            ) {
                                Text(
                                    if (proPrice != null) "Unlock Pro ($proPrice)" else "Unlock Pro"
                                )
                            }
                        }
                    }
                }

                SettingsSectionCard(title = "File Filtering") {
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
                                imageVector = Icons.Default.FilterAlt,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary
                            )
                            Column {
                                Text(
                                    text = "Auto-skip junk files",
                                    style = MaterialTheme.typography.labelLarge
                                )
                                Text(
                                    text = "Deselect .exe, .url, and *sample* automatically",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        Switch(
                            checked = autoFilterJunk,
                            onCheckedChange = { autoFilterJunk = it }
                        )
                    }
                }

                SettingsSectionCard(title = "LeanTorrent Pro Controls") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .then(
                                if (!isPro) Modifier.clickable(onClick = onUpgradeToPro) else Modifier
                            ),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(
                                imageVector = Icons.Default.DarkMode,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary
                            )
                            Column {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Text(
                                        text = "AMOLED Black (#000000)",
                                        style = MaterialTheme.typography.labelLarge
                                    )
                                    if (!isPro) ProBadge()
                                }
                                Text(
                                    text = "Pure black surfaces for OLED displays",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        Switch(
                            checked = isPro && amoledTheme,
                            enabled = isPro,
                            onCheckedChange = if (isPro) {
                                { amoledTheme = it }
                            } else {
                                null
                            }
                        )
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outline)

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .then(
                                if (!isPro) Modifier.clickable(onClick = onUpgradeToPro) else Modifier
                            ),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Wifi,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary
                            )
                            Column {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Text(
                                        text = "Wi-Fi Only",
                                        style = MaterialTheme.typography.labelLarge
                                    )
                                    if (!isPro) ProBadge()
                                }
                                Text(
                                    text = "Auto-pause on cellular or metered networks",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        Switch(
                            checked = isPro && wifiOnly,
                            enabled = isPro,
                            onCheckedChange = if (isPro) {
                                { wifiOnly = it }
                            } else {
                                null
                            }
                        )
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outline)

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .then(
                                if (!isPro) Modifier.clickable(onClick = onUpgradeToPro) else Modifier
                            ),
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
                                    if (!isPro) ProBadge()
                                }
                            }
                            Switch(
                                checked = isPro && batteryThreshold > 0,
                                enabled = isPro,
                                onCheckedChange = if (isPro) {
                                    { enabled ->
                                        batteryThreshold = if (enabled) 20 else 0
                                    }
                                } else {
                                    null
                                }
                            )
                        }
                        if (isPro && batteryThreshold > 0) {
                            Slider(
                                value = batteryThreshold.toFloat(),
                                onValueChange = { batteryThreshold = it.toInt() },
                                valueRange = 5f..50f,
                                steps = 8
                            )
                        }
                    }
                }

                SettingsSectionCard(title = "Network Interface") {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Security,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Text(
                            text = "VPN Kill-Switch (outgoing_interfaces)",
                            style = MaterialTheme.typography.labelLarge
                        )
                    }

                    OutlinedTextField(
                        value = ifaceInput,
                        onValueChange = { ifaceInput = it },
                        label = { Text("Interface name (e.g. tun0)") },
                        placeholder = { Text("Leave blank for all interfaces") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )

                    Text(
                        text = "Binding to tun0 blocks all BitTorrent traffic when your VPN disconnects.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                SettingsSectionCard(title = "Scoped Storage") {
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

                SettingsSectionCard(title = "Privacy & Protocol") {
                    OutlinedButton(
                        onClick = { showPrivacyPolicy = true },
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
                        ProtocolBadge("DHT: ON")
                        ProtocolBadge("LSD: ON")
                        ProtocolBadge("PEX: ON")
                        ProtocolBadge("ZERO TELEMETRY")
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    onSaveOutgoingInterfaces(ifaceInput)
                    onSaveAutoFilterJunk(autoFilterJunk)
                    if (isPro) {
                        onSaveWifiOnly(wifiOnly)
                        onSaveBatteryThreshold(batteryThreshold)
                        onSaveAmoledTheme(amoledTheme)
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
private fun SettingsSectionCard(
    title: String,
    content: @Composable ColumnScope.() -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = title.uppercase(),
                style = MaterialTheme.typography.labelSmall.copy(
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.SemiBold
                ),
                color = MaterialTheme.colorScheme.primary
            )
            content()
        }
    }
}

@Composable
private fun ProBadge() {
    Surface(
        shape = RoundedCornerShape(4.dp),
        color = LeanColors.AmberAccent.copy(alpha = 0.14f),
        border = BorderStroke(1.dp, LeanColors.AmberAccent.copy(alpha = 0.45f))
    ) {
        Text(
            text = "PRO",
            modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp),
            style = MaterialTheme.typography.labelSmall.copy(
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Bold
            ),
            color = LeanColors.AmberAccent
        )
    }
}

@Composable
private fun ProtocolBadge(label: String) {
    Surface(
        shape = RoundedCornerShape(6.dp),
        color = LeanColors.TealAccent.copy(alpha = 0.12f),
        border = BorderStroke(1.dp, LeanColors.TealAccent.copy(alpha = 0.35f))
    ) {
        Text(
            text = label,
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
            style = MaterialTheme.typography.labelSmall.copy(
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Medium
            ),
            color = LeanColors.TealAccent
        )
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
                Text(
                    text = "Zero Data Collection",
                    style = MaterialTheme.typography.labelLarge
                )
                Text(
                    text = "LeanTorrent collects zero user data, device identifiers, usage analytics, or crash reports.",
                    style = MaterialTheme.typography.bodySmall
                )
                Text(
                    text = "No Third-Party Tracking or Ad SDKs",
                    style = MaterialTheme.typography.labelLarge
                )
                Text(
                    text = "This app includes no analytics, crashlytics, ad networks, or built-in torrent search scrapers.",
                    style = MaterialTheme.typography.bodySmall
                )
                Text(
                    text = "Strictly On-Device Activity",
                    style = MaterialTheme.typography.labelLarge
                )
                Text(
                    text = "All torrent metadata, resume files, preferences, and peer-to-peer connections stay strictly on your device. Optional LeanTorrent Pro purchases are handled directly by Google Play Billing with local signature verification.",
                    style = MaterialTheme.typography.bodySmall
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
