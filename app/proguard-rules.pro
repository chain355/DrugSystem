# ONNX Runtime：Java 类名、native 方法与 JNI 回调类名必须保留。
# 注意包名是 ai.onnxruntime（不是 com.microsoft.onnxruntime），
# 否则 R8 会裁掉 OrtException / TensorInfo 等 JNI 按类名查找的类，导致本地 OCR 在 release 包失效。
-keep class ai.onnxruntime.** { *; }
-dontwarn ai.onnxruntime.**

# ONNX Runtime 旧坐标兜底（当前依赖实际为 ai.onnxruntime）
-keep class com.microsoft.onnxruntime.** { *; }
-dontwarn com.microsoft.onnxruntime.**

# 数据模型与枚举（Intent 传递 / JSON 序列化）
-keep class com.example.ticketocr.data.** { *; }

# Kotlin / Compose 由默认规则保留
