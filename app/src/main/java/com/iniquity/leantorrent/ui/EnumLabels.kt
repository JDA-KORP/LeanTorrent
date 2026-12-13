package com.iniquity.leantorrent.ui

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.iniquity.leantorrent.R
import com.iniquity.leantorrent.engine.EncryptionMode
import com.iniquity.leantorrent.engine.PieceSizeOption
import com.iniquity.leantorrent.files.FileFilterTab
import com.iniquity.leantorrent.ui.theme.AccentTheme

@StringRes
fun FileFilterTab.labelRes(): Int = when (this) {
    FileFilterTab.ALL -> R.string.file_filter_all
    FileFilterTab.TORRENTS -> R.string.file_filter_torrents
    FileFilterTab.COMPLETED -> R.string.file_filter_completed
}

@StringRes
fun EncryptionMode.labelRes(): Int = when (this) {
    EncryptionMode.PREFER -> R.string.encryption_mode_prefer
    EncryptionMode.FORCE -> R.string.encryption_mode_force
    EncryptionMode.DISABLE -> R.string.encryption_mode_disable
}

@StringRes
fun AccentTheme.labelRes(): Int = when (this) {
    AccentTheme.EMERALD_CYAN -> R.string.accent_theme_emerald_cyan
    AccentTheme.PHOSPHOR_AMBER -> R.string.accent_theme_phosphor_amber
    AccentTheme.CRIMSON_HUD -> R.string.accent_theme_crimson_hud
    AccentTheme.ULTRAVIOLET -> R.string.accent_theme_ultraviolet
    AccentTheme.STEALTH_MONO -> R.string.accent_theme_stealth_mono
}

@StringRes
fun LauncherIconOption.labelRes(): Int = when (this) {
    LauncherIconOption.DEFAULT -> R.string.launcher_icon_default
    LauncherIconOption.STEALTH_MONO -> R.string.launcher_icon_stealth_mono
    LauncherIconOption.CRIMSON_TERMINAL -> R.string.launcher_icon_crimson_terminal
    LauncherIconOption.GOLD_PATRON -> R.string.launcher_icon_gold_patron
}

@Composable
fun PieceSizeOption.localizedLabel(): String = when (this) {
    PieceSizeOption.AUTO -> stringResource(R.string.piece_size_auto)
    else -> label
}
