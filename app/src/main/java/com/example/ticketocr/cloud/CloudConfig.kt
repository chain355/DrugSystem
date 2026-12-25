package com.example.ticketocr.cloud

/**
 * 腾讯云 OCR / 条码识别通道的固定参数（自用项目）。
 *
 * 密钥不写进源码：由 [CloudCredentialStore] 持久化在 App 私有目录，
 * 冷启动检测缺失时弹窗录入；两项都非空云端通道才启用，留空则完全离线、不联网。
 */
object CloudConfig {

    const val REGION = "ap-guangzhou"
    const val ENDPOINT = "ocr.tencentcloudapi.com"
    const val SERVICE = "ocr"
    const val VERSION = "2018-11-19"
}
