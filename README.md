# 青柴药库（TicketOcrApp）

面向个体诊所与中药房日常工作的原生 Android 工具：票据 / 表格 / 追溯码 OCR、药品资料库、库存与备货管理。界面基于 **COUI-Kit 17.0.3**（ColorOS 凝光视效 Jetpack Compose 组件库）。

> 工程目录与包名仍为 `TicketOcrApp` / `com.example.ticketocr`，应用显示名为「青柴药库」。

## 功能概览

- **票据识别**：拍摄中药饮片 / 药品销售清单、出库单、随货同行单，离线 PP-OCRv4 ONNX 识别并结构化解析品名、规格、数量、单价、金额、效期等字段，可导出 Excel。
- **离线模型按需下载与更新**：APK 不再内置 OCR / 扫码辅助模型；首次使用扫描类功能时弹确认弹窗，或在设置页「模型下载」下载到应用私有目录（不进入备份数据）。已下载模型右侧提供「检测更新」，从 GitHub 模型资源 `models-v*` Release 检查新版并直接覆盖更新；多个模型可同时检测更新或并发下载。
- **表格识别**：对双栏 / 合并单元格表格做结构化提取与手工校正。
- **追溯码识别**：本地 ZXing 多朝向 / 分块 / 增强解码，失败时走 OCR 兜底提取 20 位追溯码；支持相册选图。
- **销库存 / 备货**：按品种聚合多来源库存，支持近效期优先 / 库存量优先、按盒/袋/包等规格销库存与撤销；库存预警与备货清单。
- **药品资料库**：首次进入按中药 / 方剂 / 穴位 ChipTab 分类，并按搜索次数从高到低展示资料条目；列表内左右横划即可切换分类；首屏顶栏、搜索框与 ChipTab 均使用 COUI 原生渐变模糊材质；支持检索、本地编辑与字典导入。
- **可选云端 OCR**：未配置密钥时完全离线；用户可在 App 内自行录入腾讯云 OCR 密钥，密钥仅保存在本机私有目录，不随仓库或安装包分发。
- **设置页**：采用 COUI Scaffold + 大标题顶栏原生渐变模糊，统一内嵌图标与模型下载管理。
- **本地数据**：识别记录保存在应用私有目录，自动清理 7 天前记录；支持导出诊断日志与全套数据备份。

## 技术栈

- Kotlin 2.4.20 + Jetpack Compose + COUI 17.0.3（Maven Central: `io.github.itoseo:coui` / `coui-icons` / `coui-material3`）
- AGP 9.4.1 / Gradle 9.6.0 / JDK 17
- compileSdk 37（minor 2）、targetSdk 37、minSdk 31、buildTools 37.0.0
- ONNX Runtime Android 1.19.2（PP-OCRv4 本地推理）、ZXing 3.5.4、CameraX 1.5.3、Coil 2.7.0

## 工程结构

```
app/src/main/
├── java/com/example/ticketocr/
│   ├── TicketOcrApp.kt           Application：仓储 / 引擎单例与启动清理
│   ├── cloud/                    可选腾讯云 OCR（密钥仅本机保存）
│   ├── data/                     记录、扫描会话、搜索与模型
│   ├── export/                   XLSX 导出（内置 XlsxWriter，无 POI 依赖）
│   ├── inventory/                库存 / 销库存数据层
│   ├── library/                  药品资料库解析与查询
│   ├── model/                    离线模型清单、下载与本地私有目录管理
│   ├── ocr/                      OCR 引擎抽象、RapidOCR ONNX 管线、票据 / 表格解析
│   ├── prep/                     备货清单
│   ├── scan/                     追溯码扫描与导出
│   ├── settings/                 设置、备份与诊断日志
│   ├── ui/                       相机、结果、历史、资料库、查看器等页面（COUI 风格）
│   └── util/
├── assets/
│   ├── library/                  内置药品资料与图片
│   └── *.txt / *.xlsx / *.docx   企业、药品、模板等基础数据
└── res/
```

## 本地构建

环境要求：JDK 17、Android SDK `platforms;android-37.2` 与 `build-tools;37.0.0`。

```bash
# Debug 包
./gradlew :app:assembleDebug --no-daemon

# R8 Release 包（未提供 release 密钥时自动使用 debug 签名，便于安装验证）
./gradlew :app:assembleRelease --no-daemon
```

如需正式签名，在环境中设置 `RELEASE_KEYSTORE_PATH`、`RELEASE_KEYSTORE_PASSWORD`、`RELEASE_KEY_ALIAS`、`RELEASE_KEY_PASSWORD` 即可。

## CI：GitHub Actions R8 Release

工作流位于 `.github/workflows/android-release.yml`，支持手动触发（Actions → Android R8 Release → Run workflow）与推送 `v*` 标签触发。流程：

1. 安装 JDK 17、Android SDK 37.2 与 build-tools 37.0.0；
2. 执行 `./gradlew :app:assembleRelease`（开启 R8 `isMinifyEnabled`）；
3. 上传构建产物 `TicketOcr_v<versionName>_release.apk`；
4. 自动创建 / 更新对应 `v<versionName>` 的 GitHub Release 并附加 APK。

如仓库 Secrets 中未配置 `RELEASE_KEYSTORE_BASE64`（及密码、别名），工作流构建的 release 包使用 debug 签名，仅供安装验证；配置正式 keystore 后即自动切换为正式签名。

## 致谢与第三方

- 模型来源：[PaddleOCR](https://github.com/PaddlePaddle/PaddleOCR) PP-OCRv4；APK 不内置，运行时由 [models-v1 模型资源 Release](https://github.com/chain355/DrugSystem/releases/tag/models-v1) 下载到本机私有目录，并通过 GitHub Releases 的 `models-v*` 资源检测更新
- Android 端 ONNX 推理思路参考：[RapidOCR](https://github.com/RapidAI/RapidOcrAndroidOnnxCompose)
- UI 组件库：[COUI-Kit](https://github.com/ItosEO/COUI-Kit)

## 许可证

[MIT](LICENSE)
