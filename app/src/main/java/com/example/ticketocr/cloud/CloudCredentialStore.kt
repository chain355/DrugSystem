package com.example.ticketocr.cloud

import android.content.Context

/**
 * 腾讯云密钥本地持久化（App 私有 SharedPreferences，自用项目）。
 *
 * 冷启动读取：两项都非空才启用云端通道；在录入弹窗保存后立即生效，无需重启。
 * 清除即回到纯离线状态。
 */
class CloudCredentialStore(context: Context) {

    private val sp = context.getSharedPreferences(NAME, Context.MODE_PRIVATE)

    var secretId: String
        get() = sp.getString(KEY_ID, "").orEmpty().trim()
        set(value) = sp.edit().putString(KEY_ID, value.trim()).apply()

    var secretKey: String
        get() = sp.getString(KEY_KEY, "").orEmpty().trim()
        set(value) = sp.edit().putString(KEY_KEY, value.trim()).apply()

    /** 是否已配置可用密钥；false 时所有云端调用直接跳过。 */
    val has: Boolean
        get() = secretId.isNotEmpty() && secretKey.isNotEmpty()

    fun clear() = sp.edit().clear().apply()

    companion object {
        private const val NAME = "cloud_credential"
        private const val KEY_ID = "secret_id"
        private const val KEY_KEY = "secret_key"
    }
}
