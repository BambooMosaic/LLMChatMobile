import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
}

// 从 keystore.properties 读取签名信息（该文件已 gitignore，不入库）
val keystorePropertiesFile = rootProject.file("keystore.properties")
val keystoreProperties = Properties().apply {
    if (keystorePropertiesFile.exists()) {
        keystorePropertiesFile.inputStream().use { load(it) }
    }
}

android {
    namespace = "com.bamboomosaic.llmchat"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.bamboomosaic.llmchat"
        minSdk = 24
        targetSdk = 35
        // 1.2.0-snapshot1（本地 LLM 部署 v1：llama.cpp + GGUF 导入/离线对话/本地智能体）
        versionCode = 64
        versionName = "1.2.0-snapshot1"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    lint {
        // AGP 8.7 的 lint 内嵌 Kotlin 2.0 无法解析 datastore 1.3 的 Kotlin 2.2 metadata
        //（core:data KMP 化后 lintVitalRelease 触发读取依赖 jar）。1.0 后升级 AGP 再恢复。
        checkReleaseBuilds = false
    }

    buildFeatures {
        compose = true
    }

    signingConfigs {
        // 正式发布签名：从 keystore.properties 读取
        create("release") {
            if (keystorePropertiesFile.exists()) {
                storeFile = rootProject.file(keystoreProperties.getProperty("storeFile"))
                storePassword = keystoreProperties.getProperty("storePassword")
                keyAlias = keystoreProperties.getProperty("keyAlias")
                keyPassword = keystoreProperties.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            // 36 轮：必须正式签名——原先缺失 keystore.properties 时静默回退 debug 签名，
            // 会产出无法覆盖升级的 debug 包且无报错；缺失直接让构建失败
            signingConfig = signingConfigs.getByName("release")
            // 31 轮：启用 R8（混淆 + 裁剪）——keep 规则见 proguard-rules.pro，覆盖
            // Hilt / Room / kotlinx-serialization 序列化实体 / SSE 数据模型，防运行时反射失效。
            // 仅 release 变体开启，debug 保持不混淆（调试堆栈可读）。
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    implementation(project(":feature:chat"))
    implementation(project(":core:domain"))
    implementation(project(":core:data"))
    implementation(project(":core:network"))
    // 62 轮：本地 LLM 引擎（llama.cpp JNI + Hilt 绑定；release 仅 arm64-v8a，debug 含 x86_64）
    implementation(project(":core:localllm"))

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.navigation.compose)

    implementation(libs.hilt.android)
    ksp(libs.hilt.android.compiler)

    // 45 轮：MyApplication 实现 WorkManager Configuration.Provider（注入 HiltWorkerFactory）；
    // feature/chat 里是 implementation 依赖，不会传递，这里需自行声明
    implementation("androidx.work:work-runtime-ktx:2.9.1")
    implementation("androidx.hilt:hilt-work:1.2.0")
}
