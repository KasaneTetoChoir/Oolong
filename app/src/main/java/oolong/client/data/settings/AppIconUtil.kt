package oolong.client.data.settings

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import kotlinx.collections.immutable.persistentListOf

object LauncherIcons {
    const val NEW_ICON = "oolong.client.MainActivity"
    const val NEW_ICON_THEMED = "oolong.client.MainActivityIconThemed"
    const val NEW_ICON_INVERT = "oolong.client.MainActivityIconInvert"
    const val OLD_ICON = "oolong.client.MainActivityIconOld"

    const val DEFAULT_ICON = NEW_ICON

    val ICONS = persistentListOf(NEW_ICON, NEW_ICON_THEMED, NEW_ICON_INVERT, OLD_ICON)

    val SUPPORT_THEMED_ICON = persistentListOf(NEW_ICON)
    val THEMED_ICON_MAPPING = mapOf(
        NEW_ICON to NEW_ICON_THEMED,
    )
}

object AppIconUtil {
    const val PREF_KEY_APP_ICON = "app_icon"

    fun setIcon(
        context: Context,
        icon: String = Settings.of(context)[SettingKeys.AppIcon],
        isThemed: Boolean = Settings.of(context)[SettingKeys.UseThemedIcon],
    ) {
        val useThemedIcon = isThemed && LauncherIcons.SUPPORT_THEMED_ICON.contains(icon)
        var newIcon = if (LauncherIcons.ICONS.contains(icon)) {
            icon
        } else LauncherIcons.DEFAULT_ICON
        if (useThemedIcon) {
            newIcon = LauncherIcons.THEMED_ICON_MAPPING[newIcon] ?: newIcon
        }
        val pm = context.packageManager
        LauncherIcons.ICONS.forEach {
            val component = ComponentName(context, it)
            val wantEnabled = it == newIcon
            val current = pm.getComponentEnabledSetting(component)
            val isEnabled = when (current) {
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED -> true
                PackageManager.COMPONENT_ENABLED_STATE_DISABLED -> false
                else -> it == LauncherIcons.DEFAULT_ICON
            }
            if (isEnabled != wantEnabled) {
                if (wantEnabled) pm.enableComponent(component) else pm.disableComponent(component)
            }
        }
    }

    /**
     * 启用组件
     *
     * @param componentName 组件名
     */
    fun PackageManager.enableComponent(componentName: ComponentName) {
        setComponentEnabledSetting(
            componentName,
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
            PackageManager.DONT_KILL_APP
        )
    }

    /**
     * 禁用组件
     *
     * @param componentName 组件名
     */
    fun PackageManager.disableComponent(componentName: ComponentName) {
        setComponentEnabledSetting(
            componentName,
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
            PackageManager.DONT_KILL_APP
        )
    }
}
