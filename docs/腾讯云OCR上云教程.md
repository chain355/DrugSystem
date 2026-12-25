# TicketOcrApp 腾讯云 OCR / 条码识别上云教程（自用版）

> 适用版本：v1.11.0（vc62）。本项目为开源项目，仓库不包含任何密钥；密钥仅保存在用户本机私有目录，隐私与用量由使用者自行知情同意并承担。

## 一、整体识别链路（云端优先，本地兜底）

```
拍照 / 选图
  ├─ 票据文字：云端 GeneralBasicOCR 优先 → 出文本即采用
  │            └─ 云端无文本 / 失败 / 超时 / 无网 → 回落本地 PP-OCRv4 离线识别
  └─ 追溯码：  云端 QrcodeOCR 优先 → 出码即采用
               └─ 云端无码 / 失败 → 本地 ZXing → 本地 OCR 文本抽码兜底
```

- 云端只负责回传**文本行 / 码值**；药品名、厂商、供应商、规格、单位等字段判定与字典匹配，仍全部走本地规则层。
- 云端未出结果、网络超时、服务端报错，一律回落本地离线结果；弱网 / 无网时 App 行为与纯离线版一致。
- 未配置密钥时，不发起任何网络请求，直接走本地。

## 二、账号侧所需条件

1. **注册并实名认证**：腾讯云账号完成个人实名认证（个人即可，无需企业资质）。
2. **开通两项服务**（在腾讯云控制台对应产品页点「开通 / 立即使用」）：
   - 文字识别 OCR —— 通用印刷体识别；
   - 智能扫码 —— 二维码和条形码识别。
3. **创建 API 密钥**：控制台 → 访问管理（CAM）→ 访问密钥 → API 密钥管理 → 新建密钥，得到一对 `SecretId` 与 `SecretKey`。
4. **免费额度**（每月 1 号自动发放、当月有效）：
   - 通用印刷体识别：1000 次 / 月；
   - 二维码和条形码识别：1000 次 / 月；
   - 扣费顺序：免费资源包 → 付费资源包 → 后付费。扫码后付费阶梯：≤1 万次 0.12 元/次，1 万–10 万次 0.09 元/次，10 万–100 万次 0.06 元/次，100 万以上 0.03 元/次。
5. **网络**：手机需能以 HTTPS（443）访问 `ocr.tencentcloudapi.com`。

## 三、把密钥填进 App（弹窗录入，无需改源码）

1. 安装并冷启动 App；检测到未配置密钥时，自动弹出「配置云端识别」对话框。
2. 在 `SecretId`、`SecretKey` 两栏粘贴控制台拿到的密钥（SecretKey 可点「显示」核对）。
3. 点「保存」：密钥写入本机私有目录（SharedPreferences），本次即启用云端优先；点「暂不配置」则本次纯离线，下次冷启动仍会提示。
4. 密钥不写进源码、不打进安装包明文常量；卸载 App 即清除。

- 地域默认 `ap-guangzhou`；智能扫码仅支持 `ap-beijing`、`ap-guangzhou`，一般无需改。
- 后续要修改密钥：清空本机应用数据后重新冷启动，或在代码里读取 `CloudCredentialStore` 重置。

## 四、本轮落地的代码结构

| 文件 | 职责 |
| --- | --- |
| `cloud/CloudConfig.kt` | 地域、端点、服务名、版本号等固定参数（不含密钥） |
| `cloud/CloudCredentialStore.kt` | SecretId / SecretKey 的私有持久化与启用判断 |
| `cloud/TencentCloudClient.kt` | TC3-HMAC-SHA256 签名 + HttpURLConnection 调用；`recognizeText` / `recognizeBarcodes` |
| `cloud/CompositeOcrEngine.kt` | 云端优先 + 本地兜底组合引擎；云端失败 / 空结果回落本地 |
| `ui/components/CloudCredentialDialog.kt` | 冷启动密钥录入弹窗（含显隐切换、非空校验） |
| `TicketOcrApp.kt` | 装配 `CloudCredentialStore`、`TencentCloudClient`、`CompositeOcrEngine` |
| `ui/scan/ScanResultActivity.kt` | 追溯码云端优先，失败后本地 ZXing + 本地 OCR 兜底 |
| `AndroidManifest.xml` | 已声明 `INTERNET` 权限 |

## 五、对接的两个云 API

| 用途 | Action | Version | 入参 | 主要出参 |
| --- | --- | --- | --- | --- |
| 通用印刷体识别（标准版） | `GeneralBasicOCR` | `2018-11-19` | `ImageBase64` | `TextDetections[].DetectedText` / `Confidence` / `Polygon` |
| 二维码 / 条形码识别 | `QrcodeOCR` | `2018-11-19` | `ImageBase64` | `CodeResults[].Url` / `TypeName` |

- 请求地址：`https://ocr.tencentcloudapi.com/`，服务名 `ocr`，签名算法 `TC3-HMAC-SHA256`。
- 图片以 Base64 放入 JSON Body；标准版图片 Base64 后不超过 **10M**，建议分辨率 600×800 以上，支持 PNG / JPG / JPEG / BMP。
- 通用印刷体标准版默认频控 **10 次/秒**。
- 追溯码只从码值文本中抽取 **20 位纯数字**，其余格式（EAN、QR 文本等）按既有规则丢弃。

### 接口档位可选

| 档位 | Action | 准确率 | 价格 | 适用 |
| --- | --- | --- | --- | --- |
| 精简版 | `GeneralEfficientOCR` | 91% | 低 | 快速文本 |
| 标准版（当前） | `GeneralBasicOCR` | 96% | 中 | 通用印刷体 |
| 高精度版 | `GeneralAccurateOCR` | 99% | 高 | 小字、模糊、长串数字、倾斜文本 |

切换档位只需改 `TencentCloudClient.recognizeText` 里的 Action 字符串。

## 六、验证步骤

1. 冷启动 App，在弹窗填入密钥并保存；提示「云端识别已启用」。
2. 票据：扫一张票据，导出日志包，`ocr-debug.log` 中应出现 `cloud` 标签，形如 `GeneralBasicOCR http=200`、`云端 OCR 行数=N`。
3. 追溯码：提交照片，日志形如 `QrcodeOCR http=200`。
4. 若云端失败，日志会记录 `云端 OCR 失败，回落本地：<原因>`，结果仍以本地为准。

## 七、常见报错与排查

| 现象 / 错误码 | 原因与处理 |
| --- | --- |
| `AuthFailure.SecretIdNotFound` | SecretId 填错、复制时带了空格或换行 |
| `SignatureDoesNotMatch` | SecretKey 错误，或密钥与 SecretId 不配对 |
| 签名过期 / 时间偏差 | 手机系统时间未自动同步；签名时间戳与服务端相差超过 5 分钟会判过期，开启「自动设置时间」 |
| `FailedOperation.ImageDecodeFailed` | 原图损坏或格式不支持 |
| 图片超限 / 上传失败 | Base64 后超过 10M；需先压缩或降采样再上传 |
| 额度耗尽 | 控制台查看资源包余量；免费包耗尽后自动转后付费月结 |
| 网络超时 | 检查网络 / 代理；客户端连接超时 10s、读取超时 15s，失败自动回落本地 |

## 八、自用注意事项（按当前决定）

- **密钥存放**：保存在本机私有目录、不写入源码常量；开源分发时，仓库与安装包均不内置密钥；生产分发建议改为服务端签发临时密钥，避免用户长期密钥暴露风险。
- **隐私**：票据含药品、供应商及个人信息，上云由本人知情同意；本项目不额外留存云端原图、不向第三方披露。
- **离线兜底**：未配密钥、断网或云端不可用时，本地离线识别照常工作。

## 九、常用调整项

- 关闭云端：在弹窗「暂不配置」，或清除本机已存密钥；识别自动回到纯离线。
- 换高精度：按第五节表格把 Action 改为 `GeneralAccurateOCR`。
- 改回本地优先：在 `CompositeOcrEngine.recognize` 中调换本地 / 云端先后顺序。

## 参考文档

- 文字识别免费额度：https://cloud.tencent.com/document/product/866/35945
- 通用印刷体识别（精简版）接口：https://cloud.tencent.com/document/product/866/37831
- 二维码和条形码识别接口：https://cloud.tencent.com/document/product/866/38292
- 智能扫码购买指南：https://cloud.tencent.com/document/product/1214/42830
- 公共参数与签名方法 v3：https://cloud.tencent.com/document/product/866/33518 ，https://cloud.tencent.com/document/product/866/33519
