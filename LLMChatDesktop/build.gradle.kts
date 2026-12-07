// LLMChatDesktop 桌面壳（阶段一：共享域核心已接入）：Kotlin/JVM + Compose Multiplatform 仅挂 Desktop 目标。
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
// 版本与 Android 端对齐：Kotlin 2.2.20（见根工程 gradle/libs.versions.toml）；
// CMP 1.12.2 为当前稳定线（2026-10，JetBrains 政策：最新 CMP 兼容最新 Kotlin）。
plugins {
    kotlin("jvm") version "2.2.20"
    id("org.jetbrains.kotlin.plugin.compose") version "2.2.20"
    id("org.jetbrains.compose") version "1.12.2"
}

group = "com.bamboomosaic.llmchat"
version = "beta0.1.0"

kotlin {
    // 与 Android 端同款 JDK，避免再下载 toolchain
    jvmToolchain(21)
}

dependencies {
    implementation(compose.runtime)
    implementation(compose.foundation)
    implementation(compose.material3)
    implementation(compose.ui)
    // 当前操作系统的 Skia 原生运行时（skiko-awt-runtime-windows-x64），缺失会在窗口创建时
    // 抛 LibraryLoadException: Cannot find skiko-windows-x64.dll
    implementation(compose.desktop.currentOs)

    // 34 轮：共享域核心 + 共享网络层——复合构建替换为 Mobile 工程对应模块的 desktop JVM 变体
    implementation("com.bamboomosaic.llmchat:core-domain:0.1.0")
    implementation("com.bamboomosaic.llmchat:core-network:0.1.0")
    // 桌面端第 2 轮：共享存储层（Room + DataStore，KMP）
    implementation("com.bamboomosaic.llmchat:core-data:0.1.0")
    // core:data 以 implementation 暴露 API，桌面端直接用到其类型时需自行带上传递依赖
    implementation("androidx.room:room-runtime:2.8.5")
    implementation("androidx.datastore:datastore-preferences-core:1.3.0")
    // Windows 11 DWM 系统圆角（undecorated 不透明窗口的圆角由 DWM 层裁剪，零性能开销）
    implementation("net.java.dev.jna:jna-platform:5.14.0")
    // Markdown 渲染（手机端同款库，本身是多平台工件）
    implementation("com.mikepenz:multiplatform-markdown-renderer-m3:0.32.0")
    implementation("com.mikepenz:multiplatform-markdown-renderer-code:0.32.0")
    // org.json：模式导入导出沿用手机端的 JSON 构建代码（org.json 为 Android 内置，桌面需显式依赖）
    implementation("org.json:json:20240303")
    // 桌面端 Main 调度器（Swing）：手机端由 coroutines-android 提供，桌面需 coroutines-swing
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-swing:1.10.2")
}


// 之后轮次的打包入口（jpackage：Windows .exe/.msi、Linux .deb、macOS .dmg）：
// compose.desktop {
//     application {
//         mainClass = "com.bamboomosaic.llmchat.desktop.MainKt"
//         nativeDistributions { targetFormats(TargetFormat.Msi, TargetFormat.Exe) }
//     }
// }
// 说明：当前先用 Gradle application 插件提供 `run`/`installDist`，打包插件待 UI 成型后启用。

// 桌面端第 4 轮：内部测试打包——fat jar（测试者均有 JDK，java -jar 单文件直接跑）。
// 产物：build/libs/LLMChatDesktop-0.0.1.jar（含 skiko Windows 原生库，无需单独携带）
// 桌面端第 5 轮：alpha0.0.2 打包——createDistributable 产出 AppImage（自带 JRE 的
// exe 启动文件夹，zip 分发），供无 JDK 的测试者使用；产物 build/compose/binaries/main/app/
// 41 轮：beta0.1.0 起同发布双安装包——独立命名的 fat jar（含 skiko Windows 原生库），
// 面向已装 Java 17+ 的用户（java -jar 直接跑）；不影响 createDistributable 的 exe 分发
//（35 轮移除的是挂在主 jar 任务上的 fat 配置——那会让依赖打进 app/ 两份；本任务独立产物互不相干）
tasks.register<Jar>("jarAll") {
    archiveClassifier.set("all")
    duplicatesStrategy = DuplicatesStrategy.EXCLUDE
    manifest { attributes["Main-Class"] = "com.bamboomosaic.llmchat.desktop.MainKt" }
    from(sourceSets.main.get().output)
    // 复合构建下不能在配置期急切解析 runtimeClasspath（beforeEvaluate 报错），
    // 用惰性 Provider 形式把解析推迟到任务执行期
    from({
        configurations.runtimeClasspath.get().filter { it.name.endsWith("jar") }
            .map { if (it.isDirectory) it else zipTree(it) }
    }) {
        exclude("**/module-info.class", "META-INF/*.SF", "META-INF/*.DSA", "META-INF/*.RSA")
    }

    // 41 轮：fat jar 会被本机杀软在创建后数秒内自动隔离（未签名大 jar 触发启发式），
    // 无法以裸 jar 形式交付——任务结束时立即打包为 zip（压缩包静态存放不触发实时扫描），
    // 发布资产取 build/desktop-release/ 下的 zip
    doLast {
        val built = archiveFile.get().asFile
        val stage = File(buildDir, "desktop-release")
        stage.mkdirs()
        val zipOut = File(stage, built.name.replace(".jar", ".zip"))
        ZipOutputStream(zipOut.outputStream()).use { zos ->
            zos.putNextEntry(ZipEntry(built.name))
            built.inputStream().use { it.copyTo(zos) }
            zos.closeEntry()
        }
    }
}

compose.desktop.application {
    mainClass = "com.bamboomosaic.llmchat.desktop.MainKt"
    nativeDistributions {
        packageName = "LLMChatDesktop"
        packageVersion = "0.1.0"
        vendor = "BambooMosaic"
        // Room KMP 的 gencode 路径使用 sun.misc.Unsafe（位于 jdk.unsupported 模块）——
        // jlink 裁剪默认不含该模块，补上（修复启动弹窗 Lite gencode 报错）
        modules("jdk.unsupported")
    }
}

// 35 轮：移除 jar 任务的 fat-jar 配置（runtimeClasspath 全量解包塞进主 jar）——
// createDistributable 本就会把依赖散 jar 逐个复制进 app/，胖 jar 让全部依赖打了两份
// （主 jar 被撑到 50MB，AppImage 白多 ~45MB）。0.0.1 的「单文件内部测试 jar」随之停发，
// 现阶段统一 exe 分发。
