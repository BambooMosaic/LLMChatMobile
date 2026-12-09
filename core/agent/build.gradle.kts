import org.jetbrains.kotlin.gradle.dsl.JvmTarget

// 37 轮（Agent 试点）：独立模块隔离全部 Agent 代码——引擎循环 / 工具注册表 / 内置工具。
// 仅 Android（桌面端本轮不带 Agent）；依赖 core:network 直连 SSE（绕过 ChatRepository，
// 后者只吐纯文本 Flow，拿不到 tool_calls 事件）；Hilt 与全应用同一 SingletonComponent 图。
plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
}

android {
    namespace = "com.bamboomosaic.llmchat.core.agent"
    compileSdk = 35

    defaultConfig {
        minSdk = 24
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    implementation(project(":core:domain"))
    // 引擎直接消费 OpenAiSseClient 的 SseEvent 流（含 tool_calls 拼装结果）
    implementation(project(":core:network"))
    // 37 轮：web_search 工具复用 ChatRepository.searchProxy（DeepSeek 搜索代理）与 ConfigRepository
    implementation(project(":core:data"))
    implementation(libs.squareup.okhttp)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.android)
    // 45 轮：exec_ssh 工具——纯 Java SSH 客户端（密码认证 + exec 通道）
    implementation("com.jcraft:jsch:0.1.55")

    implementation(libs.hilt.android)
    ksp(libs.hilt.android.compiler)

    testImplementation("junit:junit:4.13.2")
}
