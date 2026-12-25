package com.example.ticketocr.settings

import android.content.Context
import coil.Coil
import coil.annotation.ExperimentalCoilApi
import com.example.ticketocr.TicketOcrApp
import com.example.ticketocr.data.RecordRepository
import com.example.ticketocr.data.ScanRepository
import java.io.File
import java.util.Locale

/** 设置页「数据管理」一次统计出来的本地数据快照。 */
data class StorageUsage(
    val ticketBytes: Long = 0L,
    val ticketCount: Int = 0,
    val traceBytes: Long = 0L,
    val traceSessions: Int = 0,
    val traceImages: Int = 0,
    val cacheBytes: Long = 0L,
    val backupBytes: Long = 0L,
    val backupCount: Int = 0,
    val latestBackupAt: Long = 0L,
) {
    val totalBytes: Long get() = ticketBytes + traceBytes + cacheBytes + backupBytes

    /** 占比条用：没有任何数据时给 0，避免除零。 */
    val hasData: Boolean get() = totalBytes > 0L
}

/**
 * 设置页数据统计与清理：
 *  - 票据记录：filesDir/tickets（共享原图 + record.json），7 天自动清理；
 *  - 追溯码记录：filesDir/scan_codes（sessions.json + 合集原图），7 天自动清理；
 *  - 图片缓存：cacheDir（Coil 图片缓存、临时抓拍/导入件与导出临时件）；
 *  - 备份文件：/sdcard/000/AppData/Backup/青柴药库 下的 zip 备份，只保留最近 15 天。
 */
object StorageUsageManager {

    private const val TICKET_DIR = "tickets"
    private const val TRACE_DIR = "scan_codes"
    private const val BACKUP_DIR = "/sdcard/000/AppData/Backup/青柴药库"
    private const val LEGACY_BACKUP_DIR = "/sdcard/000/AppData/Backup/青柴仓库"

    fun load(context: Context): StorageUsage {
        val ticketsDir = File(context.filesDir, TICKET_DIR)
        val traceDir = File(context.filesDir, TRACE_DIR)
        val backupFiles = (listFiles(File(BACKUP_DIR)) + listFiles(File(LEGACY_BACKUP_DIR)))
            .filter { it.isFile && it.name.endsWith(".zip") }
            .distinctBy { it.absolutePath }
            .sortedByDescending { it.lastModified() }

        val traceRepository = runCatching { scanRepository(context) }.getOrNull()
        val sessions = runCatching { traceRepository?.listSessions().orEmpty() }.getOrDefault(emptyList())
        val traceImages = sessions.sumOf { session ->
            session.imagePaths.count { path -> path.isNotBlank() && File(path).exists() }
        }

        return StorageUsage(
            ticketBytes = dirSize(ticketsDir),
            ticketCount = countTicketRecords(ticketsDir),
            traceBytes = dirSize(traceDir),
            traceSessions = sessions.size,
            traceImages = traceImages,
            cacheBytes = dirSize(context.cacheDir),
            backupBytes = backupFiles.sumOf { it.length() },
            backupCount = backupFiles.size,
            latestBackupAt = backupFiles.maxOfOrNull { it.lastModified() } ?: 0L,
        )
    }

    /** 清理全部缓存：Coil 图片缓存 + cacheDir 下的临时抓拍/导入件/导出临时件。 */
    @OptIn(ExperimentalCoilApi::class)
    fun clearAllCaches(context: Context) {
        runCatching { Coil.imageLoader(context).diskCache?.clear() }
        context.cacheDir.listFiles()?.forEach { f ->
            // image_cache 已交给 Coil 自己的 DiskCache.clear()，保留目录避免运行中的 DiskCache 失效。
            if (f.name != "image_cache") runCatching { f.deleteRecursively() }
        }
        // 再清一次可能残留的图片缓存文件（例如 DiskCache.clear 前遗留的旧文件）。
        File(context.cacheDir, "image_cache").listFiles()?.forEach { f ->
            if (f.isFile && f.name != "journal") runCatching { f.delete() }
        }
    }

    /** 仅清理图片缓存行对应的 cacheDir，不动记录与备份。 */
    fun clearImageCache(context: Context) = clearAllCaches(context)

    /** 清理全部票据记录与共享原图。 */
    fun clearTicketRecords(context: Context) {
        RecordRepository(context).clearAll()
    }

    /** 清理全部追溯码合集与原图；优先用进程内仓储，避免历史页持有旧内存列表。 */
    fun clearTraceRecords(context: Context) {
        scanRepository(context).clearAll()
    }

    fun formatBytes(bytes: Long): String {
        if (bytes <= 0L) return "0 KB"
        val kb = bytes / 1024.0
        if (kb < 1024.0) {
            return when {
                kb < 1.0 -> "${bytes} B"
                kb < 10.0 -> "%.2f KB".format(Locale.CHINA, kb)
                else -> "%.1f KB".format(Locale.CHINA, kb)
            }
        }
        val mb = kb / 1024.0
        if (mb < 1024.0) return "%.1f MB".format(Locale.CHINA, mb)
        return "%.2f GB".format(Locale.CHINA, mb / 1024.0)
    }

    private fun scanRepository(context: Context): ScanRepository {
        val app = context.applicationContext as? TicketOcrApp
        if (app != null) {
            runCatching { return app.scanRepository }
        }
        return ScanRepository(context)
    }

    private fun countTicketRecords(ticketsDir: File): Int =
        ticketsDir.listFiles()?.count { dir ->
            dir.isDirectory && dir.name != "_shared" && File(dir, "record.json").exists()
        } ?: 0

    private fun listFiles(dir: File): List<File> =
        runCatching { dir.listFiles()?.toList().orEmpty() }.getOrDefault(emptyList())

    private fun dirSize(dir: File): Long {
        if (!dir.exists()) return 0L
        return runCatching {
            dir.walkTopDown()
                .filter { it.isFile }
                .sumOf { it.length() }
        }.getOrDefault(0L)
    }
}