# 62 轮：core/localllm R8 consumer 规则（源自官方 llama.android/lib consumer-rules.pro，包名适配）
# JNI 符号按类全限定名绑定——引擎桥与 GGUF 读取器类不可混淆/裁剪。
-keep class com.bamboomosaic.llmchat.core.localllm.nativebridge.** { *; }
-keep class com.bamboomosaic.llmchat.core.localllm.arm.** { *; }

-keepclasseswithmembernames class * {
    native <methods>;
}

-keep class kotlin.Metadata { *; }
