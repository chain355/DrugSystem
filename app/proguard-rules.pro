# ONNX Runtime
-keep class com.microsoft.onnxruntime.** { *; }
-dontwarn com.microsoft.onnxruntime.**

# Kotlin / Compose 由默认规则保留

# 数据模型（JSON 序列化反射如需开启可保留）
-keep class com.example.ticketocr.data.** { *; }
