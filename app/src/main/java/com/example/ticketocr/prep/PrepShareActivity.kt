package com.example.ticketocr.prep

import android.app.Activity
import android.content.ComponentName
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.example.ticketocr.ui.components.ConfirmDialog
import com.example.ticketocr.ui.theme.AppTheme
import com.itos.coui.theme.CouiTheme

/**
 * 悬浮球分享代理。
 *
 * 微信 ACTION_SEND 默认会先经过微信自己的分享入口，可能还要再选“朋友 / 收藏”。
 * 这里直接指定微信的 ShareImgUI，一步进“发送给朋友”的联系人选择页。
 *
 * Android 的标准分享没有可靠的“微信已发送成功”回调：大多数微信版本关闭分享页后
 * 返回 RESULT_CANCELED。因此这里等分享页返回，再用 COUI 确认弹窗询问用户；
 * 只有确认后才把备货项写成 done，避免一拉起微信就误标已执行。
 */
class PrepShareActivity : ComponentActivity() {

    private var confirmVisible by mutableStateOf(false)
    private var confirmMessage by mutableStateOf("")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val text = intent.getStringExtra(EXTRA_TEXT).orEmpty()
        if (text.isBlank()) {
            finish()
            return
        }

        setContent {
            AppTheme {
                Box(Modifier.fillMaxSize().background(CouiTheme.colorScheme.background)) {
                    if (confirmVisible) {
                        ConfirmDialog(
                            title = "发送备货清单",
                            message = confirmMessage,
                            confirmText = "已发送",
                            onConfirm = { markDone() },
                            onDismiss = { cancelShare() },
                        )
                    }
                }
            }
        }

        // 进程被回收后重建时不要再次拉起微信；等系统把分享结果回调回来即可。
        if (savedInstanceState == null) launchWeChatFriendShare(text)
    }

    /** 直接打开微信“发送给朋友”的联系人选择页，绕开微信的分享目标选择。 */
    private fun launchWeChatFriendShare(text: String) {
        val direct = Intent(Intent.ACTION_SEND).apply {
            component = ComponentName("com.tencent.mm", "com.tencent.mm.ui.tools.ShareImgUI")
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, text)
            putExtra("Kdescription", text)
        }
        val directStarted = runCatching {
            startActivityForResult(direct, REQ_SHARE)
        }.isSuccess
        if (directStarted) return

        // 个别微信版本没有导出 ShareImgUI：退回指定包名的 ACTION_SEND，
        // 仍不弹系统分享面板，避免出现一堆无关应用。
        val fallback = Intent(Intent.ACTION_SEND).apply {
            setPackage("com.tencent.mm")
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, text)
        }
        runCatching {
            startActivityForResult(fallback, REQ_SHARE)
        }.onFailure {
            Toast.makeText(this, "没有可发送到微信的应用", Toast.LENGTH_LONG).show()
            refreshFloat()
            finish()
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQ_SHARE) return
        // 不依赖微信的 resultCode（通常不可靠），返回后用 COUI 弹窗让用户确认一次。
        confirmMessage = if (resultCode == Activity.RESULT_OK) {
            "微信已返回。确认清单已经发送？"
        } else {
            "微信已返回，但没有明确的“已分享”结果。确认清单已经发送？"
        }
        confirmVisible = true
    }

    private fun markDone() {
        val names = intent.getStringArrayListExtra(EXTRA_NAMES).orEmpty()
        names.forEach { name ->
            runCatching { PrepRepository.update(this, name, PrepRepository.DONE, null) }
        }
        Toast.makeText(this, "已标记 ${names.size} 项为已执行", Toast.LENGTH_SHORT).show()
        refreshFloat()
        finish()
    }

    private fun cancelShare() {
        refreshFloat()
        finish()
    }

    /** 分享返回后让悬浮球重新读取 planned 清单；已确认 done 时它会自然消失。 */
    private fun refreshFloat() {
        runCatching { startService(Intent(this, PrepFloatService::class.java)) }
    }

    companion object {
        const val EXTRA_TEXT = "extra_text"
        const val EXTRA_NAMES = "extra_names"
        private const val REQ_SHARE = 1001
    }
}
