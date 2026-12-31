import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
}

android {
    namespace = "com.bamboomosaic.llmchat.feature.chat"
    compileSdk = 35

    defaultConfig {
        minSdk = 24
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    implementation(project(":core:domain"))
    // 27 轮：TTS 直连 DeepSeek 语音合成接口（ChatViewModel 注入 DeepSeekTtsClient）
    implementation(project(":core:network"))
    // 29 轮：一键导出/导入（ChatViewModel 注入 BackupManager）
    implementation(project(":core:data"))
    // 37 轮：Agent 循环引擎（ChatViewModel 注入 AgentEngine）
    implementation(project(":core:agent"))
    // 62 轮：本地 LLM（设置页模型管理页注入 LocalModelStore/LocalLlmEngine）
    implementation(project(":core:localllm"))

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.navigation.compose)

    implementation(libs.hilt.android)
    ksp(libs.hilt.android.compiler)
    implementation(libs.androidx.hilt.navigation.compose)
    // 45 轮：定时智能体任务——WorkManager 一次性排程 + @HiltWorker 注入
    implementation("androidx.work:work-runtime-ktx:2.9.1")
    implementation("androidx.hilt:hilt-work:1.2.0")
    ksp("androidx.hilt:hilt-compiler:1.2.0")
    implementation(libs.compose.markdown.m3)
    implementation(libs.compose.markdown.code)
    implementation(libs.kotlinx.coroutines.android)

    testImplementation("junit:junit:4.13.2")
}
