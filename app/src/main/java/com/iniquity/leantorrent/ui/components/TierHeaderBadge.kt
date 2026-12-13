package com.iniquity.leantorrent.ui.components

import android.graphics.BitmapFactory
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private enum class HeaderBadgeTier(
    val assetFileName: String,
    val contentDescription: String,
    val badgeHeight: Dp,
    val coreGlowColor: Color,
    val coreGlowAlpha: Float,
    val midGlowColor: Color,
    val midGlowAlpha: Float
) {
    PATRON(
        assetFileName = "patron.webp",
        contentDescription = "Patron tier active",
        badgeHeight = 28.dp,
        coreGlowColor = Color(0xFFFFD54F),
        coreGlowAlpha = 0.28f,
        midGlowColor = Color(0xFFFF9800),
        midGlowAlpha = 0.16f
    ),
    PRO(
        assetFileName = "pro.webp",
        contentDescription = "Pro tier active",
        badgeHeight = 26.dp,
        coreGlowColor = Color(0xFFFF4D79),
        coreGlowAlpha = 0.30f,
        midGlowColor = Color(0xFFFF1744),
        midGlowAlpha = 0.16f
    )
}

private object TierBadgeBitmapCache {
    private val cache = ConcurrentHashMap<String, ImageBitmap>()

    fun get(assetName: String): ImageBitmap? = cache[assetName]

    fun put(assetName: String, bitmap: ImageBitmap) {
        cache[assetName] = bitmap
    }
}

@Composable
fun TierHeaderBadge(
    isPro: Boolean,
    isPatron: Boolean,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null
) {
    val activeTier = when {
        isPatron -> HeaderBadgeTier.PATRON
        isPro -> HeaderBadgeTier.PRO
        else -> null
    }
    var lastRenderedTier by remember { mutableStateOf(activeTier) }
    if (activeTier != null) {
        lastRenderedTier = activeTier
    }

    AnimatedVisibility(
        visible = activeTier != null,
        enter = fadeIn(animationSpec = tween(durationMillis = 220)) +
            scaleIn(initialScale = 0.88f, animationSpec = tween(durationMillis = 220)),
        exit = fadeOut(animationSpec = tween(durationMillis = 180)) +
            scaleOut(targetScale = 0.88f, animationSpec = tween(durationMillis = 180)),
        modifier = modifier.graphicsLayer { clip = false }
    ) {
        val tier = lastRenderedTier ?: return@AnimatedVisibility
        TierHeaderBadgeContent(
            tier = tier,
            onClick = onClick
        )
    }
}

@Composable
private fun TierHeaderBadgeContent(
    tier: HeaderBadgeTier,
    onClick: (() -> Unit)?
) {
    val context = LocalContext.current
    var bitmap by remember(tier.assetFileName) {
        mutableStateOf(TierBadgeBitmapCache.get(tier.assetFileName))
    }

    LaunchedEffect(tier.assetFileName) {
        if (bitmap == null) {
            val decoded = withContext(Dispatchers.IO) {
                runCatching {
                    context.assets.open(tier.assetFileName).use { stream ->
                        BitmapFactory.decodeStream(stream)?.asImageBitmap()
                    }
                }.getOrNull()
            }
            if (decoded != null) {
                TierBadgeBitmapCache.put(tier.assetFileName, decoded)
                bitmap = decoded
            }
        }
    }

    val isLightSurface = MaterialTheme.colorScheme.background.luminance() > 0.5f
    val surfaceGlowFactor = if (isLightSurface) 0.65f else 1f

    val clickModifier = if (onClick != null) {
        Modifier.clickable(
            interactionSource = remember { MutableInteractionSource() },
            indication = null,
            role = Role.Button,
            onClick = onClick
        )
    } else {
        Modifier
    }

    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .graphicsLayer { clip = false }
            .offset(y = 1.dp)
            .then(clickModifier)
            .drawBehind {
                val radius = maxOf(size.width, size.height) * 0.72f
                if (radius > 0f) {
                    scale(scaleX = 1.65f, scaleY = 1.05f, pivot = center) {
                        drawCircle(
                            brush = Brush.radialGradient(
                                colorStops = arrayOf(
                                    0.0f to tier.coreGlowColor.copy(
                                        alpha = tier.coreGlowAlpha * surfaceGlowFactor
                                    ),
                                    0.48f to tier.midGlowColor.copy(
                                        alpha = tier.midGlowAlpha * surfaceGlowFactor
                                    ),
                                    1.0f to Color.Transparent
                                ),
                                center = center,
                                radius = radius
                            ),
                            radius = radius,
                            center = center
                        )
                    }
                }
            }
    ) {
        bitmap?.let { img ->
            Image(
                bitmap = img,
                contentDescription = tier.contentDescription,
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .height(tier.badgeHeight)
                    .wrapContentWidth()
            )
        }
    }
}
