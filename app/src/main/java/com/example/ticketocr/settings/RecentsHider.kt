package com.example.ticketocr.settings

import android.app.ActivityManager
import android.content.Context

/** 根据设置项把本应用的任务从系统最近任务列表中隐藏/恢复。 */
object RecentsHider {

    fun apply(context: Context) {
        val enabled = AppSettings.hideInRecents(context)
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return
        runCatching {
            am.appTasks.forEach { task -> task.setExcludeFromRecents(enabled) }
        }
    }
}
