package com.example.ticketocr.data

import java.io.File

/**
 * 定期清理的边界。
 *
 * 只允许清理三类识别结果（拍照扫码、扫票据、扫表格）与临时缓存；
 * 资料库（中药 / 方剂 / 穴位）与库存仓储数据属于用户长期资产，永久保留。
 * 清理循环统一先过 [keepProtected]，避免以后新增目录时误删。
 */
object RetentionPolicy {

    private val PROTECTED_DIRS = setOf("library", "inventory", "stock", "logs")
    private val PROTECTED_FILES = setOf(
        "inventory.json",
        "inventory_logs.json",
        "user_drugs.txt",
        "user_formulas.txt",
        "user_points.txt",
    )

    /** true 表示这个文件/目录受保护，不允许被定期清理删除。 */
    fun keepProtected(file: File): Boolean {
        if (file.name in PROTECTED_DIRS || file.name in PROTECTED_FILES) return true
        var p: File? = file
        while (p != null) {
            if (p.name in PROTECTED_DIRS) return true
            p = p.parentFile
        }
        return false
    }
}
