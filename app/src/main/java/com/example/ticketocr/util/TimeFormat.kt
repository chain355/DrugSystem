package com.example.ticketocr.util

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object TimeFormat {
    private val dateTime = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault())
    private val date = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault())

    fun dateTime(millis: Long): Date = Date(millis)
    fun formatDateTime(millis: Long): String = dateTime.format(Date(millis))
    fun formatDate(millis: Long): String = date.format(Date(millis))

    /** 分组标题用的日期文案：2026-12-08 周一。 */
    fun dateLabel(date: String): String {
        val parsed = runCatching { this.date.parse(date) }.getOrNull() ?: return date
        val week = SimpleDateFormat("EEE", Locale.CHINA).format(parsed)
        return "$date $week"
    }
}
