package com.iniquity.leantorrent.ui.theme

import androidx.compose.runtime.Composable
import com.iniquity.core.ui.AccentTheme as CoreAccentTheme
import com.iniquity.core.ui.LeanColors as CoreLeanColors
import com.iniquity.core.ui.LeanTheme

typealias LeanColors = CoreLeanColors
typealias AccentTheme = CoreAccentTheme

@Composable
fun LeanTorrentTheme(
    amoled: Boolean = false,
    accentTheme: AccentTheme = AccentTheme.EMERALD_CYAN,
    content: @Composable () -> Unit,
) {
    LeanTheme(
        amoled = amoled,
        accentTheme = accentTheme,
        content = content,
    )
}
