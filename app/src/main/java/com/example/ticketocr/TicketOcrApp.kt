package com.example.ticketocr

import android.app.Activity
import android.app.Application
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import com.example.ticketocr.inventory.InventoryRepository
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.disk.DiskCache
import com.example.ticketocr.cloud.CloudCredentialStore
import com.example.ticketocr.cloud.CompositeOcrEngine
import com.example.ticketocr.cloud.TencentCloudClient
import com.example.ticketocr.data.RecordRepository
import com.example.ticketocr.data.ScanRepository
import com.example.ticketocr.ocr.CompanyDictionary
import com.example.ticketocr.ocr.DrugDictionary
import com.example.ticketocr.ocr.OcrEngine
import com.example.ticketocr.ocr.PersonDictionary
import com.example.ticketocr.ocr.RapidOcrEngine
import com.example.ticketocr.scan.ScanDailyExporter
import com.example.ticketocr.settings.BackupManager
import com.example.ticketocr.settings.RecentsHider
import com.example.ticketocr.util.CrashReport
import com.itos.coui.material3.CouiMaterial3Style
import com.itos.coui.theme.Coui
import java.io.File

class TicketOcrApp : Application(), ImageLoaderFactory {

    lateinit var repository: RecordRepository
        private set
    lateinit var scanRepository: ScanRepository
        private set
    lateinit var ocrEngine: OcrEngine
        private set
    /** 纯本地离线 OCR 引擎：追溯码兜底抽码等不触发云端的场景使用。 */
    lateinit var localOcr: OcrEngine
        private set
    lateinit var cloudCredential: CloudCredentialStore
        private set
    lateinit var cloudClient: TencentCloudClient
        private set

    override fun onCreate() {
        super.onCreate()
        installCrashHandler()
        // 每个页面回到前台时按设置同步“在最近任务内隐藏应用”。
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {}
            override fun onActivityStarted(activity: Activity) {}
            override fun onActivityResumed(activity: Activity) { RecentsHider.apply(activity) }
            override fun onActivityPaused(activity: Activity) {}
            override fun onActivityStopped(activity: Activity) {}
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}
            override fun onActivityDestroyed(activity: Activity) {}
        })

        runCatching {
            // 按 COUI 参考工程初始化 Material3 适配样式
            Coui.initialize(defaultStyle = CouiMaterial3Style())
            instance = this
            repository = RecordRepository(this)
            scanRepository = ScanRepository(this)
            // 库存数据统一私有化：老公开目录 / 旧文件名在这里一次性迁移并清理。
            InventoryRepository.migrate(this)
            DrugDictionary.load(this)
            CompanyDictionary.load(this)
            PersonDictionary.load(this)
            cloudCredential = CloudCredentialStore(this)
            cloudClient = TencentCloudClient(cloudCredential)
            val local = RapidOcrEngine(this)
            localOcr = local
            ocrEngine = CompositeOcrEngine(local, cloudClient, cloudCredential)
            // 每次打开 APP 自动清理 7 天前的拍摄数据；旧版缓存目录照片迁入持久目录。
            Thread {
                runCatching {
                    repository.cleanupExpired(RETENTION_DAYS)
                    scanRepository.cleanupExpired(RETENTION_DAYS)
                    scanRepository.migrateLegacyImages()
                    cleanupCacheTemp()
                    // 每天首次启动自动备份库存 + 资料系统，并清理 15 天前的备份。
                    BackupManager.autoBackupDaily(this)
                    // 每天首次启动把昨天的追溯码合集合并导出，成功后 toast 提示。
                    val scanExportMessage = ScanDailyExporter.exportYesterday(this, scanRepository)
                    if (scanExportMessage != null) {
                        Handler(Looper.getMainLooper()).post {
                            Toast.makeText(this, scanExportMessage, Toast.LENGTH_LONG).show()
                        }
                    }
                }
            }.start()
        }.onFailure {
            CrashReport.record(this, CrashReport.format(Thread.currentThread(), it))
            throw it
        }
    }

    /** 图片磁盘缓存设上限，避免缩略图/大图缓存无限增长。 */
    override fun newImageLoader(): ImageLoader =
        ImageLoader.Builder(this)
            .diskCache {
                DiskCache.Builder()
                    .directory(File(cacheDir, "image_cache"))
                    .maxSizeBytes(IMAGE_CACHE_BYTES)
                    .build()
            }
            .build()

    /** 清理上次会话遗留的抓拍/导入临时图与已分享的导出临时件；保留 24h 内的在途件。 */
    private fun cleanupCacheTemp() {
        val cutoff = System.currentTimeMillis() - DAY_MILLIS
        cacheDir.listFiles()?.forEach { f ->
            if (f.isFile &&
                (f.name.startsWith("capture_") || f.name.startsWith("import_")) &&
                f.lastModified() < cutoff
            ) {
                f.delete()
            }
        }
        File(cacheDir, "export").listFiles()?.forEach { it.delete() }
    }

    /** 未捕获异常落盘到外部私有目录 crash.log，便于手机端直接导出。 */
    private fun installCrashHandler() {
        val defaultHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            val report = CrashReport.format(thread, throwable)
            CrashReport.record(this, report)
            defaultHandler?.uncaughtException(thread, throwable)
        }
    }

    companion object {
        private const val RETENTION_DAYS = 7
        private const val DAY_MILLIS = 24L * 60 * 60 * 1000
        private const val IMAGE_CACHE_BYTES = 100L * 1024 * 1024
        lateinit var instance: TicketOcrApp
            private set
    }
}
