package com.iniquity.leantorrent.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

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
        modifier = modifier
    )
}

@Composable
fun LeanTorrentHeaderBrand(
    modifier: Modifier = Modifier,
    isPatron: Boolean = false
) {
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        LeanTorrentEmblem(size = 30.dp)
        LeanTorrentWordmark()
        if (isPatron) {
            Surface(
                shape = RoundedCornerShape(5.dp),
                color = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.5f))
            ) {
                Text(
                    text = "PATRON",
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 0.6.sp
                    ),
                    color = MaterialTheme.colorScheme.primary
                )
            }
        }
    }
}
