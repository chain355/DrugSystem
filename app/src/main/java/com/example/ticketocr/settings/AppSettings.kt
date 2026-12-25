package com.example.ticketocr.settings

import android.content.Context

/** 应用级偏好：字体缩放与深色模式（设置页读写，AppTheme 生效）。 */
object AppSettings {

    private const val PREF = "app_settings"
    private const val KEY_FONT = "font_scale_index"
    private const val KEY_DARK = "dark_mode"
    private const val KEY_HIGH_CONTRAST = "high_contrast"
    private const val KEY_LAST_BACKUP = "last_backup_day"
    private const val KEY_HIDE_RECENTS = "hide_in_recents"
    private const val KEY_NAV_CAPSULE = "nav_selection_capsule"
    private const val KEY_NAV_ICON_ONLY = "nav_icon_only"

    const val DARK_SYSTEM = 0
    const val DARK_LIGHT = 1
    const val DARK_NIGHT = 2

    private val FONT_SCALES = floatArrayOf(0.88f, 1.0f, 1.12f, 1.25f)
    val FONT_LABELS = listOf("小", "标准", "大", "特大")

    private fun prefs(context: Context) = context.getSharedPreferences(PREF, Context.MODE_PRIVATE)

    fun fontIndex(context: Context): Int = prefs(context).getInt(KEY_FONT, 1).coerceIn(0, FONT_SCALES.lastIndex)

    fun fontScale(context: Context): Float = FONT_SCALES[fontIndex(context)]

    fun setFontIndex(context: Context, index: Int) {
        prefs(context).edit().putInt(KEY_FONT, index.coerceIn(0, FONT_SCALES.lastIndex)).apply()
    }

    fun darkMode(context: Context): Int = prefs(context).getInt(KEY_DARK, DARK_SYSTEM)

    fun setDarkMode(context: Context, mode: Int) {
        prefs(context).edit().putInt(KEY_DARK, mode).apply()
    }

    /** 深色模式下使用纯黑背景，关闭时回到莫奈取色的深色背景。默认关闭。 */
    fun highContrast(context: Context): Boolean = prefs(context).getBoolean(KEY_HIGH_CONTRAST, false)

    fun setHighContrast(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_HIGH_CONTRAST, enabled).apply()
    }

    fun lastBackupDay(context: Context): String = prefs(context).getString(KEY_LAST_BACKUP, "").orEmpty()

    fun setLastBackupDay(context: Context, day: String) {
        prefs(context).edit().putString(KEY_LAST_BACKUP, day).apply()
    }

    /** 在最近任务（多任务）中隐藏本应用。默认关闭。 */
    fun hideInRecents(context: Context): Boolean = prefs(context).getBoolean(KEY_HIDE_RECENTS, false)

    fun setHideInRecents(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_HIDE_RECENTS, enabled).apply()
    }

    /** 底部导航选中项显示半透明胶囊。默认关闭。 */
    fun navSelectionCapsule(context: Context): Boolean = prefs(context).getBoolean(KEY_NAV_CAPSULE, false)

    fun setNavSelectionCapsule(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_NAV_CAPSULE, enabled).apply()
    }

    /** 底部导航仅显示图标、隐藏文字。默认关闭。 */
    fun navIconOnly(context: Context): Boolean = prefs(context).getBoolean(KEY_NAV_ICON_ONLY, false)

    fun setNavIconOnly(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_NAV_ICON_ONLY, enabled).apply()
    }
}
