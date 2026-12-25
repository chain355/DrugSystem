package com.example.ticketocr.util

import com.example.ticketocr.ocr.CompanyDictionary

/** 企业名展示处理：页面上省略组织后缀，数据库 / 导出仍保留全称。 */
object CompanyNames {

    /** 组织后缀（长词优先，避免「股份有限公司」只剥掉「有限公司」）。 */
    private val SUFFIXES = (CompanyDictionary.SUFFIX_PRESETS + listOf("公司", "厂", "店", "药房", "药店"))
        .distinct()
        .sortedByDescending { it.length }

    /**
     * 省略企业名末尾的组织后缀：「江西康成药业有限公司」→「江西康成药业」。
     * 剥到只剩空串时返回原名，避免把「公司」这类残缺值显示出来。
     */
    fun shortName(name: String): String {
        val text = name.trim()
        if (text.isEmpty()) return text
        SUFFIXES.forEach { suffix ->
            if (text.length > suffix.length + 1 && text.endsWith(suffix)) {
                return text.removeSuffix(suffix).trimEnd('（', '(', '·', ' ', '-')
            }
        }
        return text
    }
}
