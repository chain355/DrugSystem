package com.example.ticketocr.util

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Environment
import android.provider.Settings
import androidx.core.content.ContextCompat

object PermissionUtil {

    fun hasCamera(context: Context): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED

    /** Android 11+ 是否持有“所有文件访问”权限（用于把日志写入公共目录 /sdcard/000/Cache/）。 */
    fun hasAllFilesAccess(): Boolean = Environment.isExternalStorageManager()

    /** 跳转系统“所有文件访问”授权页；授权一次后长期有效，后续导出无需再选目录。 */
    fun allFilesAccessIntent(context: Context): Intent {
        val uri = Uri.parse("package:${context.packageName}")
        return Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, uri)
    }
}
