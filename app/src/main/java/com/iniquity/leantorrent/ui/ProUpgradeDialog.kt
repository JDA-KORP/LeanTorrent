package com.iniquity.leantorrent.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.iniquity.leantorrent.R
import com.iniquity.leantorrent.billing.ProTier
import com.iniquity.leantorrent.ui.components.BadgePill
import com.iniquity.leantorrent.ui.components.LabeledValue
import com.iniquity.leantorrent.ui.components.LeanCard
import com.iniquity.leantorrent.ui.theme.LeanColors

@Composable
fun ProUpgradeDialog(
    tierPrices: Map<String, String>,
    isPro: Boolean,
    isPatron: Boolean,
    onDismiss: () -> Unit,
    onSelectTier: (ProTier) -> Unit,
    onRestorePurchases: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Star,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary
                )
                Text(
                    text = stringResource(R.string.billing_dialog_title),
                    fontWeight = FontWeight.SemiBold
                )
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                LeanCard(padding = 10.dp) {
                    LabeledValue(
                        label = stringResource(R.string.billing_pro_summary_label),
                        value = stringResource(R.string.billing_pro_summary_desc)
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.outline)
                    LabeledValue(
                        label = stringResource(R.string.billing_patron_summary_label),
                        value = stringResource(R.string.billing_patron_summary_desc)
                    )
                }

                ProTier.entries.forEach { tier ->
                    val priceLabel = tierPrices[tier.productId]
                    val owned = if (tier.isPatronTier) isPatron else isPro
                    val accent = if (tier.isPatronTier) LeanColors.AmberAccent else MaterialTheme.colorScheme.primary

                    Surface(
                        onClick = {
                            onSelectTier(tier)
                            onDismiss()
                        },
                        enabled = !owned,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(10.dp),
                        color = if (tier.isPatronTier) {
                            accent.copy(alpha = 0.10f)
                        } else {
                            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f)
                        },
                        border = BorderStroke(1.dp, accent.copy(alpha = 0.45f))
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Text(
                                        text = stringResource(
                                            when (tier) {
                                                ProTier.PRO -> R.string.billing_tier_standard_pro
                                                ProTier.PATRON -> R.string.billing_tier_patron
                                            }
                                        ),
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    if (tier.isPatronTier) {
                                        BadgePill(label = stringResource(R.string.badge_patron))
                                    }
                                }
                                Text(
                                    text = stringResource(
                                        if (tier.isPatronTier) {
                                            R.string.billing_unlocks_patron
                                        } else {
                                            R.string.billing_unlocks_pro
                                        }
                                    ),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }

                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                if (owned) {
                                    Icon(
                                        imageVector = Icons.Default.CheckCircle,
                                        contentDescription = stringResource(R.string.cd_tier_owned),
                                        tint = LeanColors.EmeraldAccent
                                    )
                                }
                                if (!priceLabel.isNullOrBlank()) {
                                    Text(
                                        text = priceLabel,
                                        style = MaterialTheme.typography.titleSmall.copy(
                                            fontFamily = FontFamily.Monospace,
                                            fontWeight = FontWeight.Bold
                                        ),
                                        color = accent
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_close))
            }
        },
        dismissButton = {
            TextButton(
                onClick = {
                    onRestorePurchases()
                    onDismiss()
                }
            ) {
                Text(stringResource(R.string.billing_action_restore))
            }
        }
    )
}
