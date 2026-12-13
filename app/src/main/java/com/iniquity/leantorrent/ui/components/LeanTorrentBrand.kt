package com.iniquity.leantorrent.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex

@Composable
fun LeanTorrentEmblem(
    modifier: Modifier = Modifier,
    size: Dp = 32.dp
) {
    Box(
        modifier = modifier
            .size(size)
            .drawWithCache {
                val w = this.size.width
                val h = this.size.height
                val stroke = w * 0.055f
                val bgBrush = Brush.linearGradient(
                    colors = listOf(Color(0xFF121821), Color(0xFF0B0F14))
                )
                val borderBrush = Brush.linearGradient(
                    colors = listOf(Color(0xFF2DD4BF), Color(0xFF38BDF8))
                )
                val chevronBrush = Brush.horizontalGradient(
                    colors = listOf(Color(0xFF38BDF8), Color(0xFF34D399))
                )
                val corner = CornerRadius(w * 0.24f, w * 0.24f)
                val hexPath = Path().apply {
                    moveTo(w * 0.50f, h * 0.16f)
                    lineTo(w * 0.80f, h * 0.33f)
                    lineTo(w * 0.80f, h * 0.67f)
                    lineTo(w * 0.50f, h * 0.84f)
                    lineTo(w * 0.20f, h * 0.67f)
                    lineTo(w * 0.20f, h * 0.33f)
                    close()
                }
                val primaryChevron = Path().apply {
                    moveTo(w * 0.33f, h * 0.43f)
                    lineTo(w * 0.50f, h * 0.60f)
                    lineTo(w * 0.67f, h * 0.43f)
                }
                val secondaryChevron = Path().apply {
                    moveTo(w * 0.37f, h * 0.59f)
                    lineTo(w * 0.50f, h * 0.72f)
                    lineTo(w * 0.63f, h * 0.59f)
                }
                val nodeRadius = w * 0.048f
                onDrawBehind {
                    drawRoundRect(
                        brush = bgBrush,
                        topLeft = Offset.Zero,
                        size = Size(w, h),
                        cornerRadius = corner
                    )
                    drawRoundRect(
                        brush = borderBrush,
                        topLeft = Offset(stroke * 0.5f, stroke * 0.5f),
                        size = Size(w - stroke, h - stroke),
                        cornerRadius = corner,
                        style = Stroke(width = stroke * 0.75f)
                    )
                    drawPath(
                        path = hexPath,
                        color = Color(0xFF1F2937),
                        style = Stroke(width = stroke * 0.7f, join = StrokeJoin.Round)
                    )
                    drawPath(
                        path = primaryChevron,
                        brush = chevronBrush,
                        style = Stroke(
                            width = stroke * 1.25f,
                            cap = StrokeCap.Round,
                            join = StrokeJoin.Round
                        )
                    )
                    drawPath(
                        path = secondaryChevron,
                        color = Color(0xFF2DD4BF),
                        style = Stroke(
                            width = stroke * 1.05f,
                            cap = StrokeCap.Round,
                            join = StrokeJoin.Round
                        )
                    )
                    drawLine(
                        color = Color(0xFF34D399),
                        start = Offset(w * 0.50f, h * 0.28f),
                        end = Offset(w * 0.50f, h * 0.58f),
                        strokeWidth = stroke * 1.1f,
                        cap = StrokeCap.Round
                    )
                    drawCircle(color = Color(0xFF38BDF8), radius = nodeRadius, center = Offset(w * 0.50f, h * 0.24f))
                    drawCircle(color = Color(0xFF2DD4BF), radius = nodeRadius * 0.85f, center = Offset(w * 0.26f, h * 0.37f))
                    drawCircle(color = Color(0xFF34D399), radius = nodeRadius * 0.85f, center = Offset(w * 0.74f, h * 0.37f))
                }
            }
    )
}

@Composable
fun LeanTorrentWordmark(modifier: Modifier = Modifier) {
    Text(
        text = buildAnnotatedString {
            withStyle(
                SpanStyle(
                    color = MaterialTheme.colorScheme.onBackground,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = (-0.5).sp
                )
            ) {
                append("Lean")
            }
            withStyle(
                SpanStyle(
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = (-0.5).sp
                )
            ) {
                append("Torrent")
            }
        },
        style = MaterialTheme.typography.titleLarge,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier
    )
}

private val LeanGlowColor = Color(0xFFE2F1FF)
private val TorrentGlowColor = Color(0xFF2DD4BF)

@Composable
fun LeanTorrentHeaderBrand(
    modifier: Modifier = Modifier,
    isPro: Boolean = false,
    isPatron: Boolean = false,
    onBadgeClick: (() -> Unit)? = null
) {
    val isPaid = isPro || isPatron
    val isLightSurface = MaterialTheme.colorScheme.background.luminance() > 0.5f
    val surfaceGlowFactor = if (isLightSurface) 0.65f else 1f
    val glowBlendMode = if (isLightSurface) BlendMode.SrcOver else BlendMode.Screen

    val titleGlowModifier = if (isPaid) {
        Modifier.drawBehind {
            val wordmarkStartX = 40.dp.toPx()
            val leanCenter = Offset(
                x = (wordmarkStartX + 23.dp.toPx()).coerceAtMost(size.width),
                y = size.height * 0.52f
            )
            val torrentCenter = Offset(
                x = (wordmarkStartX + 84.dp.toPx()).coerceAtMost(size.width),
                y = size.height * 0.52f
            )
            val leanRadius = 32.dp.toPx()
            val torrentRadius = 46.dp.toPx()

            scale(scaleX = 1.35f, scaleY = 0.82f, pivot = leanCenter) {
                drawCircle(
                    brush = Brush.radialGradient(
                        colorStops = arrayOf(
                            0.0f to LeanGlowColor.copy(alpha = 0.12f * surfaceGlowFactor),
                            1.0f to Color.Transparent
                        ),
                        center = leanCenter,
                        radius = leanRadius
                    ),
                    radius = leanRadius,
                    center = leanCenter,
                    blendMode = glowBlendMode
                )
            }

            scale(scaleX = 1.35f, scaleY = 0.82f, pivot = torrentCenter) {
                drawCircle(
                    brush = Brush.radialGradient(
                        colorStops = arrayOf(
                            0.0f to TorrentGlowColor.copy(alpha = 0.18f * surfaceGlowFactor),
                            1.0f to Color.Transparent
                        ),
                        center = torrentCenter,
                        radius = torrentRadius
                    ),
                    radius = torrentRadius,
                    center = torrentCenter,
                    blendMode = glowBlendMode
                )
            }
        }
    } else {
        Modifier
    }

    Row(
        modifier = modifier
            .graphicsLayer { clip = false }
            .then(titleGlowModifier),
        verticalAlignment = Alignment.CenterVertically
    ) {
        LeanTorrentEmblem(size = 30.dp)
        Spacer(modifier = Modifier.width(10.dp))
        LeanTorrentWordmark(modifier = Modifier.weight(1f, fill = false))
        TierHeaderBadge(
            isPro = isPro,
            isPatron = isPatron,
            onClick = onBadgeClick,
            modifier = Modifier
                .offset(x = (-8).dp, y = 2.dp)
                .zIndex(1f)
        )
    }
}
