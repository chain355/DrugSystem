package com.example.ticketocr.ui.gallery

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import androidx.lifecycle.lifecycleScope
import coil.compose.AsyncImage
import com.example.ticketocr.R
import com.example.ticketocr.TicketOcrApp
import com.example.ticketocr.data.ScanMode
import com.example.ticketocr.data.ScanPurpose
import com.example.ticketocr.model.AppModel
import com.example.ticketocr.model.ModelStore
import com.example.ticketocr.scan.ScanRecognizer
import com.example.ticketocr.ui.components.AppTopBar
import com.example.ticketocr.ui.components.capturePageBlur
import com.example.ticketocr.ui.components.ModelDownloadDialog
import com.example.ticketocr.ui.components.PrimaryCapsuleButton
import com.example.ticketocr.ui.components.rememberPageBlur
import com.example.ticketocr.ui.components.SecondaryCapsuleButton
import com.example.ticketocr.ui.inventory.SellInventorySheet
import com.example.ticketocr.ui.result.RecognizeCoordinator
import com.example.ticketocr.ui.result.RecognizeLoadingPanel
import com.example.ticketocr.ui.result.ResultActivity
import com.example.ticketocr.ui.scan.ScanResultActivity
import com.example.ticketocr.ui.theme.AppTheme
import com.example.ticketocr.ui.viewer.ImageViewerActivity
import com.example.ticketocr.util.AnimUtil
import com.example.ticketocr.util.OcrDebugLog
import com.itos.coui.backdrop.couiBackdrop
import com.itos.coui.backdrop.rememberCouiBackdrop
import com.itos.coui.layout.Scaffold
import com.itos.coui.theme.CouiTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class GalleryActivity : ComponentActivity() {

    companion object {
        const val EXTRA_PATHS = "extra_paths"
        const val EXTRA_MODE = "extra_mode"
        /** 追溯码绑定模式：不拉起销库存面板，识别完成后把码值经结果页回传给调用方。 */
        const val EXTRA_TRACE_BIND = "extra_trace_bind"
        /** 空预览页进入时自动拉起系统相机拍第一张。 */
        const val EXTRA_AUTO_CAMERA = "extra_auto_camera"
        /** 绑定模式回传给票据结果页 / 库存编辑面板的追溯码列表。 */
        const val EXTRA_RESULT_TRACE_CODES = "extra_result_trace_codes"
        /** 追加识别：把新照片识别结果并入既有票据 / 表格记录末尾。 */
        const val EXTRA_APPEND_RECORD_ID = "extra_append_record_id"
        /** 追加识别：把新照片识别结果并入既有追溯码合集末尾。 */
        const val EXTRA_APPEND_SESSION_ID = "extra_append_session_id"
        /** 空预览页进入时自动拉起系统相册选图。 */
        const val EXTRA_AUTO_PICK = "extra_auto_pick"
    }

    private val paths = mutableStateListOf<String>()
    private lateinit var mode: ScanMode
    private var traceBind = false
    private var appendRecordId: String? = null
    private var appendSessionId: String? = null

    /** 本次系统相机拍照的目标文件；回调成功后写入 paths。 */
    private var pendingCapture: File? = null

    /** 页内识别加载态：加载弹窗直接叠在预览页上，不再跳转独立加载页。 */
    private var recognizing by mutableStateOf(false)
    private var recognizeProgress by mutableStateOf(0)
    private var stage by mutableStateOf("")

    /** 扫追溯码：识别一开始就同时拉起销库存面板，识别在后台跑，不干等。 */
    private var showSellSheet by mutableStateOf(false)

    /** 识别已完成、但销库存面板还开着：等用户关掉面板再进结果页，别把人从面板里拽走。 */
    private var pendingSessionId by mutableStateOf<String?>(null)

    /** 缺少本地离线模型时的确认下载弹窗。 */
    private var modelDialogMissing by mutableStateOf<List<AppModel>>(emptyList())

    /** 相册多选追加补图。 */
    private val pickLauncher = registerForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia()
    ) { uris ->
        uris.forEach { uri -> copyUriToCache(uri)?.let { paths.add(it.absolutePath) } }
    }

    /** 调起 ColorOS 系统相机拍照；返回后把照片并入预览列表。 */
    private val takePictureLauncher = registerForActivityResult(
        ActivityResultContracts.TakePicture()
    ) { success ->
        val file = pendingCapture
        if (success && file != null && file.exists() && file.length() > 0) {
            paths.add(file.absolutePath)
        }
        pendingCapture = null
    }

    /** 绑定模式：等待追溯码结果页返回，再把码值透传给票据结果页 / 库存编辑面板。 */
    private val scanResultLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (traceBind) {
            if (result.resultCode == Activity.RESULT_OK) {
                val codes = result.data
                    ?.getStringArrayListExtra(ScanResultActivity.EXTRA_RESULT_CODES)
                    .orEmpty()
                setResult(
                    Activity.RESULT_OK,
                    Intent().putStringArrayListExtra(EXTRA_RESULT_TRACE_CODES, ArrayList(codes)),
                )
            }
            finish()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        mode = intent.getSerializableExtra(EXTRA_MODE) as? ScanMode ?: ScanMode.TICKET
        traceBind = intent.getBooleanExtra(EXTRA_TRACE_BIND, false)
        appendRecordId = intent.getStringExtra(EXTRA_APPEND_RECORD_ID)
        appendSessionId = intent.getStringExtra(EXTRA_APPEND_SESSION_ID)
        paths.addAll(intent.getStringArrayListExtra(EXTRA_PATHS).orEmpty())
        val autoCamera = intent.getBooleanExtra(EXTRA_AUTO_CAMERA, false)
        val autoPick = intent.getBooleanExtra(EXTRA_AUTO_PICK, false)

        setContent {
            AppTheme {
                val context = LocalContext.current
                val colors = CouiTheme.colorScheme
                Box(Modifier.fillMaxSize()) {
                // COUI Scaffold 自动录制正文源，顶栏直接消费该源绘制原生渐变模糊。
                Scaffold(
                    modifier = Modifier.fillMaxSize(),
                    containerColor = colors.background,
                    topBar = {
                        AppTopBar(
                            title = modeTitle(),
                            onBack = { finish() },
                            useScaffoldBackdrop = true,
                        )
                    },
                ) { innerPadding ->
                    val pageBlur = rememberPageBlur()
                    val pageBackdropBg = colors.background
                    val pageBackdrop = rememberCouiBackdrop(drawSource = {
                        if (pageBlur.ready) drawLayer(pageBlur.layer) else drawRect(pageBackdropBg)
                    })
                    val blurReady = pageBlur.ready
                    var backdropEpoch by remember { mutableStateOf(0) }
                    LaunchedEffect(Unit) {
                        // 首帧录制层未就绪时重新挂一次采样节点，避免玻璃材质缓存成空源黑块。
                        delay(150)
                        backdropEpoch += 1
                    }
                    Box(Modifier.fillMaxSize()) {
                        key(blurReady, backdropEpoch) {
                            Box(Modifier.matchParentSize().couiBackdrop(pageBackdrop))
                        }
                        // 只录制网格正文作为模糊采样源；底部按钮是外层兄弟节点，
                        // 不参与录制，也不会反过来采样到自己。
                        Box(Modifier.fillMaxSize().capturePageBlur(pageBlur)) {
                            Box(Modifier.fillMaxSize().background(colors.background))
                            // 拍照预览统一为一行单图列表：每张照片独占一行，便于逐张核对与删除。
                            LazyColumn(
                                modifier = Modifier.fillMaxSize(),
                                contentPadding = PaddingValues(
                                    start = 16.dp,
                                    end = 16.dp,
                                    top = innerPadding.calculateTopPadding() + 12.dp,
                                    bottom = 176.dp + innerPadding.calculateBottomPadding(),
                                ),
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                itemsIndexed(paths) { index, path ->
                                    GalleryItem(
                                        path = path,
                                        onOpen = {
                                            ImageViewerActivity.launch(context, paths, index)
                                        },
                                        onDelete = { paths.removeAt(index) },
                                    )
                                }
                            }
                        }

                        // 底部两行：不铺不透明底色，按钮直接使用 COUI 原生模糊材质，
                        // 网格内容滚到按钮后方时能真实透出模糊效果。
                        Column(
                            Modifier
                                .align(Alignment.BottomCenter)
                                .fillMaxWidth()
                                .navigationBarsPadding()
                                .padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                SecondaryCapsuleButton(
                                    text = "再拍一张",
                                    onClick = { launchCamera() },
                                    modifier = Modifier.weight(1f),
                                    backdrop = pageBackdrop,
                                )
                                SecondaryCapsuleButton(
                                    text = "添加图片",
                                    onClick = {
                                        pickLauncher.launch(
                                            PickVisualMediaRequest(
                                                ActivityResultContracts.PickVisualMedia.ImageOnly
                                            )
                                        )
                                    },
                                    modifier = Modifier.weight(1f),
                                    backdrop = pageBackdrop,
                                )
                            }
                            PrimaryCapsuleButton(
                                text = "开始识别（${paths.size}）",
                                enabled = paths.isNotEmpty() && !recognizing,
                                onClick = { startRecognize() },
                                modifier = Modifier.fillMaxWidth(),
                                backdrop = pageBackdrop,
                            )
                        }
                    }
                }

                if (recognizing) {
                    RecognizeLoadingPanel(progress = recognizeProgress, stage = stage)
                }

                if (modelDialogMissing.isNotEmpty()) {
                    ModelDownloadDialog(
                        missing = modelDialogMissing,
                        onDismiss = { modelDialogMissing = emptyList() },
                        onDownloaded = {
                            modelDialogMissing = emptyList()
                            startRecognize()
                        },
                    )
                }

                // 销库存面板放在加载弹窗之后组合，窗口层级在上面；追溯码专属，绑定流程不弹出。
                if (mode == ScanMode.BARCODE && !traceBind) {
                    SellInventorySheet(
                        visible = showSellSheet,
                        onDismiss = {
                            showSellSheet = false
                            pendingSessionId?.let { id ->
                                pendingSessionId = null
                                openScanResult(id)
                            }
                        },
                    )
                }
                }
            }
        }
        if (autoPick) {
            window.decorView.post {
                pickLauncher.launch(
                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                )
            }
        } else if (autoCamera && paths.isEmpty()) {
            window.decorView.post { launchCamera() }
        }
    }

    private fun openScanResult(sessionId: String) {
        startActivity(
            Intent(this, ScanResultActivity::class.java)
                .putExtra(ScanResultActivity.EXTRA_SESSION_ID, sessionId)
        )
        AnimUtil.enterForward(this)
        finish()
    }

    private fun modeTitle(): String = when (mode) {
        ScanMode.TICKET -> getString(R.string.shortcut_ticket)
        ScanMode.TABLE -> "扫表格"
        ScanMode.BARCODE -> getString(R.string.shortcut_barcode)
    }

    private fun launchCamera() {
        val file = File(cacheDir, "capture_${System.currentTimeMillis()}.jpg")
        pendingCapture = file
        val uri: Uri = runCatching {
            FileProvider.getUriForFile(this, "$packageName.fileprovider", file)
        }.getOrElse {
            pendingCapture = null
            Toast.makeText(this, "无法启动系统相机", Toast.LENGTH_SHORT).show()
            return
        }
        takePictureLauncher.launch(uri)
    }

    /** 页内识别：加载弹窗叠在预览页上，成功后带记录 id 直入结果页，不再经过独立加载屏。 */
    private fun startRecognize() {
        if (paths.isEmpty()) {
            Toast.makeText(this, "请先拍摄或选择照片", Toast.LENGTH_SHORT).show()
            return
        }
        val missing = ModelStore.missing(this)
        if (missing.isNotEmpty()) {
            modelDialogMissing = missing
            return
        }
        val app = application as TicketOcrApp
        recognizing = true
        recognizeProgress = 0
        stage = ""
        val bindMode = traceBind && mode == ScanMode.BARCODE
        val appendSession = appendSessionId
        val appendRecord = appendRecordId
        // 扫追溯码：点下“开始识别”的同一刻就把销库存面板拉起，识别在后台并行跑；绑定流程与追加识别除外。
        if (mode == ScanMode.BARCODE && !bindMode && appendSession == null) showSellSheet = true
        lifecycleScope.launch {
            val result = runCatching {
                when (mode) {
                    ScanMode.BARCODE -> {
                        if (appendSession != null && !bindMode) {
                            val session = ScanRecognizer.recognizeAndAppend(
                                app = app,
                                sessionId = appendSession,
                                paths = paths,
                            ) { p, s ->
                                recognizeProgress = p
                                stage = s
                            }
                            withContext(Dispatchers.Main) {
                                recognizing = false
                                if (session == null) {
                                    throw IllegalStateException("原扫码记录不存在或已清理")
                                }
                                setResult(Activity.RESULT_OK)
                                finish()
                            }
                            return@launch
                        }
                        val session = ScanRecognizer.recognize(
                            app = app,
                            paths = paths,
                            purpose = if (bindMode) ScanPurpose.BIND else ScanPurpose.NORMAL,
                        ) { p, s ->
                            recognizeProgress = p
                            stage = s
                        }
                        withContext(Dispatchers.Main) {
                            recognizing = false
                            if (bindMode) {
                                scanResultLauncher.launch(
                                    Intent(this@GalleryActivity, ScanResultActivity::class.java)
                                        .putExtra(ScanResultActivity.EXTRA_SESSION_ID, session.id)
                                        .putExtra(ScanResultActivity.EXTRA_BIND_TRACE, true)
                                )
                            } else if (showSellSheet) {
                                // 面板还开着：先记下结果，等面板关闭再进结果页。
                                pendingSessionId = session.id
                            } else {
                                openScanResult(session.id)
                            }
                        }
                    }
                    ScanMode.TICKET, ScanMode.TABLE -> {
                        val record = RecognizeCoordinator.runRecognize(
                            context = this@GalleryActivity,
                            app = app,
                            paths = paths,
                            force = false,
                            forcedTableOnly = if (appendRecord != null) mode == ScanMode.TABLE else null,
                        ) { p, s ->
                            recognizeProgress = p
                            stage = s
                        }
                        if (appendRecord != null) {
                            withContext(Dispatchers.IO) {
                                val existing = app.repository.get(appendRecord)
                                    ?: throw IllegalStateException("原结果记录不存在或已清理")
                                val merged = RecognizeCoordinator.appendRecord(existing, record)
                                app.repository.update(merged)
                                // 临时新记录已并入原记录，清掉避免历史列表多出一条重复项。
                                app.repository.delete(record.id)
                            }
                            withContext(Dispatchers.Main) {
                                recognizing = false
                                setResult(Activity.RESULT_OK)
                                finish()
                            }
                            return@launch
                        }
                        withContext(Dispatchers.Main) {
                            startActivity(
                                Intent(this@GalleryActivity, ResultActivity::class.java)
                                    .putExtra(ResultActivity.EXTRA_RECORD_ID, record.id)
                            )
                            AnimUtil.enterForward(this@GalleryActivity)
                            finish()
                        }
                    }
                }
            }
            result.onFailure { throwable ->
                OcrDebugLog.d("trace", "识别异常 [${throwable::class.java.name}]：${throwable.message}")
                OcrDebugLog.flush(this@GalleryActivity)
                withContext(Dispatchers.Main) {
                    recognizing = false
                    pendingSessionId = null
                    showSellSheet = false
                    Toast.makeText(
                        this@GalleryActivity,
                        "识别失败：${throwable.message ?: "未知错误"}",
                        Toast.LENGTH_LONG,
                    ).show()
                }
            }
        }
    }

    /** 把补充选择的相册图片复制到缓存目录，返回本地文件。 */
    private fun copyUriToCache(uri: Uri): File? = runCatching {
        val out = File(cacheDir, "import_${System.currentTimeMillis()}_${paths.size}.jpg")
        contentResolver.openInputStream(uri)?.use { input ->
            out.outputStream().use { output -> input.copyTo(output) }
        }
        out.takeIf { it.exists() && it.length() > 0 }
    }.getOrNull()

    override fun onBackPressed() {
        finish()
    }

    @Composable
    private fun GalleryItem(path: String, onOpen: () -> Unit, onDelete: () -> Unit) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant)
                .clickable(onClick = onOpen),
        ) {
            AsyncImage(
                model = path,
                contentDescription = "票据照片",
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(4f / 3f),
                contentScale = ContentScale.Crop,
            )
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(8.dp)
                    .size(30.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.surface)
                    .clickable(onClick = onDelete),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_trash),
                    contentDescription = getString(R.string.delete),
                    tint = Color(0xFFE5484D),
                    modifier = Modifier.size(16.dp),
                )
            }
        }
    }
}
