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
        // Enable target alias first so launcher never observes zero active entry points.
        val selectedComponent = ComponentName(context.packageName, selected.aliasClassName)
        if (pm.getComponentEnabledSetting(selectedComponent) != PackageManager.COMPONENT_ENABLED_STATE_ENABLED) {
            pm.setComponentEnabledSetting(
                selectedComponent,
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                PackageManager.DONT_KILL_APP
            )
        }
        for (option in LauncherIconOption.entries) {
            if (option == selected) continue
            val component = ComponentName(context.packageName, option.aliasClassName)
            if (pm.getComponentEnabledSetting(component) != PackageManager.COMPONENT_ENABLED_STATE_DISABLED) {
                pm.setComponentEnabledSetting(
                    component,
                    PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                    PackageManager.DONT_KILL_APP
                )
            }
        }
    }
}
