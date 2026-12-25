package com.example.ticketocr.data

/**
 * 首页扫描入口模式：决定预览页“开始识别”后走哪条识别链路。
 *  - [TICKET] 票据：走票据结构化整理（OCR 协调器自动分流）。
 *  - [TABLE] 表格：走表格提取（同一 OCR 协调器，按内容判定普通表格）。
 *  - [BARCODE] 追溯码：走扫码结果页离线解码。
 */
enum class ScanMode { TICKET, TABLE, BARCODE }
