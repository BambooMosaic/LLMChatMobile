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
        // 43 轮：自动化 Agent 断链根治（自动续推 / 重新生成路由 / 解除 4096 限制 / edit_file / 轮次上限放宽）+ 未命中输入统计修复
        versionCode = 45
        versionName = "1.1.0-snapshot.7"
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

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.navigation.compose)

    implementation(libs.hilt.android)
    ksp(libs.hilt.android.compiler)
}
