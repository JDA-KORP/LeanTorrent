package com.iniquity.leantorrent.ui

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager

enum class LauncherIconOption(
    val id: String,
    val label: String,
    val aliasClassName: String
) {
    DEFAULT("default", "Default", "com.iniquity.leantorrent.MainActivityDefault"),
    STEALTH_MONO("stealth_mono", "Stealth Mono", "com.iniquity.leantorrent.MainActivityStealthMono"),
    CRIMSON_TERMINAL("crimson_terminal", "Crimson Terminal", "com.iniquity.leantorrent.MainActivityCrimsonTerminal"),
    GOLD_PATRON("gold_patron", "Gold Patron", "com.iniquity.leantorrent.MainActivityGoldPatron");

    companion object {
        fun fromId(id: String?): LauncherIconOption {
            return entries.firstOrNull { it.id == id } ?: DEFAULT
        }
    }
}

object IconManager {
    fun applyLauncherIcon(context: Context, selected: LauncherIconOption) {
        val pm = context.packageManager
        for (option in LauncherIconOption.entries) {
            val state = if (option == selected) {
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED
            } else {
                PackageManager.COMPONENT_ENABLED_STATE_DISABLED
            }
            pm.setComponentEnabledSetting(
                ComponentName(context.packageName, option.aliasClassName),
                state,
                PackageManager.DONT_KILL_APP
            )
        }
    }
}
