package com.example.ticketocr.settings

import android.content.Context
import android.net.Uri
import com.example.ticketocr.inventory.InventoryRepository
import com.example.ticketocr.library.LibraryRepository
import com.example.ticketocr.prep.PrepRepository
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * 数据备份与导入：
 *  - 备份范围：库存系统（库存明细.json / 进货销售流水.json）+ 资料系统（library_pref 快照）；
 *  - 目录：/sdcard/000/AppData/Backup/青柴药库/（旧版“青柴仓库”目录首次备份时自动迁移）；
 *  - 每天首次启动自动备份一次，并清理 15 天前的备份；
 *  - 离线模型保存在 filesDir/models，不计入备份范围（只打包上面列出的业务数据）。
 */
object BackupManager {

    private const val BACKUP_DIR = "/sdcard/000/AppData/Backup/青柴药库"
    private const val LEGACY_BACKUP_DIR = "/sdcard/000/AppData/Backup/青柴仓库"
    private const val INVENTORY = "库存明细.json"
    private const val LOGS = "进货销售流水.json"
    private const val LIBRARY = "资料系统.json"
    private const val PREP = "备货清单.json"
    private const val PRICES = "药品价格.json"
    private const val KEEP_DAYS = 15
    private const val PREFIX = "青柴药库_"

    fun backupDir(): File = File(BACKUP_DIR)

    /** 应用更名后，把旧目录里的历史备份整体迁到新目录，避免已有备份丢失。 */
    private fun migrateLegacyDir() {
        val dir = backupDir()
        val legacy = File(LEGACY_BACKUP_DIR)
        if (!dir.exists() && legacy.exists()) runCatching { legacy.renameTo(dir) }
    }

    /** 生成一份备份 zip，返回文件；失败返回 null。 */
    fun backup(context: Context, prefix: String = PREFIX): File? {
        return try {
            InventoryRepository.migrate(context)
            migrateLegacyDir()
            val dir = backupDir()
            if (!dir.exists() && !dir.mkdirs()) return null
            val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.CHINA).format(Date())
            val target = File(dir, "$prefix$stamp.zip")
            ZipOutputStream(target.outputStream().buffered()).use { zip ->
                addFile(zip, File(context.filesDir, INVENTORY), INVENTORY)
                addFile(zip, File(context.filesDir, LOGS), LOGS)
                val library = LibraryRepository.exportPrefs(context).toString()
                zip.putNextEntry(ZipEntry(LIBRARY))
                zip.write(library.toByteArray(Charsets.UTF_8))
                zip.closeEntry()
                // 备货只备份标签，待备货/数量等由 APP 导入后按库存推演。
                addText(zip, PrepRepository.exportTags(context), PREP)
                addFile(zip, File(context.filesDir, PRICES), PRICES)
            }
            target
        } catch (t: Throwable) {
            null
        }
    }

    private fun addText(zip: ZipOutputStream, text: String, entryName: String) {
        zip.putNextEntry(ZipEntry(entryName))
        zip.write(text.toByteArray(Charsets.UTF_8))
        zip.closeEntry()
    }

    private fun addFile(zip: ZipOutputStream, file: File, entryName: String) {
        if (!file.exists()) {
            val empty = if (entryName == INVENTORY || entryName == LOGS) "[]" else "{}"
            zip.putNextEntry(ZipEntry(entryName))
            zip.write(empty.toByteArray(Charsets.UTF_8))
            zip.closeEntry()
            return
        }
        zip.putNextEntry(ZipEntry(entryName))
        file.inputStream().buffered().use { it.copyTo(zip) }
        zip.closeEntry()
    }

    /** 每天首次启动：备份一次并清理过期文件。 */
    fun autoBackupDaily(context: Context) {
        runCatching {
            val today = SimpleDateFormat("yyyy-MM-dd", Locale.CHINA).format(Date())
            if (AppSettings.lastBackupDay(context) == today) return
            val file = backup(context) ?: return
            AppSettings.setLastBackupDay(context, today)
            prune()
        }
    }

    /** 清理超过 15 天的备份。 */
    fun prune() {
        runCatching {
            val cutoff = Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, -KEEP_DAYS) }.timeInMillis
            listOf(backupDir(), File(LEGACY_BACKUP_DIR)).filter { it.exists() }.forEach { d ->
                d.listFiles()?.forEach { f ->
                    if (f.isFile && f.name.endsWith(".zip") && f.lastModified() < cutoff) f.delete()
                }
            }
        }
    }

    /** 备份列表，按时间倒序。 */
    fun listBackups(): List<File> =
        (backupDir().listFiles()?.toList().orEmpty() +
            File(LEGACY_BACKUP_DIR).listFiles()?.toList().orEmpty())
            .filter { it.isFile && it.name.endsWith(".zip") }
            .sortedByDescending { it.lastModified() }

    data class ImportResult(val items: Int, val logs: Int, val libraryKeys: Int)

    /** 从备份 / 数据包 zip 导入；库存与流水会整体替换，资料系统本地数据合并写回。 */
    fun importFrom(context: Context, uri: Uri): ImportResult {
        val input = context.contentResolver.openInputStream(uri)
            ?: throw IllegalStateException("无法读取所选文件")
        var itemsText: String? = null
        var logsText: String? = null
        var libraryText: String? = null
        var prepText: String? = null
        var pricesText: String? = null
        ZipInputStream(input.buffered()).use { zip ->
            var entry: ZipEntry? = zip.nextEntry
            while (entry != null) {
                val name = entry.name.substringAfterLast('/')
                if (!entry.isDirectory && name in setOf(INVENTORY, LOGS, LIBRARY, PREP, PRICES)) {
                    val text = zip.readBytes().toString(Charsets.UTF_8)
                    when (name) {
                        INVENTORY -> itemsText = text
                        LOGS -> logsText = text
                        LIBRARY -> libraryText = text
                        PREP -> prepText = text
                        PRICES -> pricesText = text
                    }
                }
                zip.closeEntry()
                entry = zip.nextEntry
            }
        }
        if (itemsText == null && logsText == null && libraryText == null && prepText == null && pricesText == null) {
            throw IllegalStateException("不是青柴药库的数据包")
        }
        var itemCount = 0
        var logCount = 0
        var libraryKeys = 0
        itemsText?.let { text ->
            val arr = JSONArray(text)
            itemCount = arr.length()
            File(context.filesDir, INVENTORY).writeText(text, Charsets.UTF_8)
        }
        logsText?.let { text ->
            val arr = JSONArray(text)
            logCount = arr.length()
            File(context.filesDir, LOGS).writeText(text, Charsets.UTF_8)
        }
        libraryText?.let { text ->
            libraryKeys = LibraryRepository.importPrefs(context, JSONObject(text))
        }
        prepText?.let { text ->
            val obj = runCatching { JSONObject(text) }.getOrNull()
            if (obj != null) {
                if (PrepRepository.isTagBackup(text)) {
                    // 新版：只恢复 noNeed / done 两个标签，其他状态由 scan 推演。
                    PrepRepository.importTags(context, text)
                } else {
                    // 兼容旧版完整备货清单：原样落盘。
                    File(context.filesDir, PREP).writeText(text, Charsets.UTF_8)
                }
            }
        }
        pricesText?.let { text ->
            runCatching { JSONObject(text) }.getOrNull()?.let {
                File(context.filesDir, PRICES).writeText(text, Charsets.UTF_8)
            }
        }
        return ImportResult(itemCount, logCount, libraryKeys)
    }
}
