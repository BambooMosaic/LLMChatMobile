import org.jetbrains.kotlin.gradle.dsl.JvmTarget

// 62 轮：本地 LLM 引擎模块——llama.cpp（vendored 固定快照，见 extern/llama.cpp/PINNED.md）
// + JNI 桥（ai_chat.cpp，源自官方 examples/llama.android/lib，符号与扩展隔离在本模块）。
// 仅 Android：桌面端复合构建不引用（ChatRepositoryImpl 分流经可空参数默认关）。
// NDK 需求：NDK 27.3+ / CMake 3.31.6（SDK Manager 安装 ndk;27.3.13750724 cmake;3.31.6）。
plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
}

android {
    namespace = "com.bamboomosaic.llmchat.core.localllm"
    compileSdk = 35

    defaultConfig {
        minSdk = 24

        consumerProguardFiles("consumer-rules.pro")

        externalNativeBuild {
            cmake {
                arguments += listOf(
                    // 强制 Release 优化级别（app debug 构建时 native 层也不跑 -O0，否则推理慢一个量级）
                    "-DCMAKE_BUILD_TYPE=Release",
                    "-DCMAKE_MESSAGE_LOG_LEVEL=STATUS",
                )
            }
        }
    }

    buildTypes {
        release {
            // release 只出 arm64（体积门禁，规格 §二.3）
            ndk {
                abiFilters += listOf("arm64-v8a")
            }
        }
        debug {
            // debug 追加 x86_64 供模拟器 e2e（本机模拟器为 x86_64 镜像，arm64-only .so 无法运行）
            ndk {
                abiFilters += listOf("arm64-v8a", "x86_64")
            }
        }
    }

    externalNativeBuild {
        cmake {
            path("src/main/cpp/CMakeLists.txt")
            version = "3.31.6"
        }
    }

    // NDK 27.3 与 AGP 8.7.3 兼容线（官方示例用 NDK 29，其 KleidiAI 路径在 27.3 同样可用）
    ndkVersion = "27.3.13750724"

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
    // 只依赖 domain（SettingsRepository/LocalLlmEngine 接口面）；注册表读写经接口多态，
    // Hilt 绑定在 app 图聚合（core:data 提供 SettingsRepository 实现）
    implementation(project(":core:domain"))
    implementation(libs.kotlinx.coroutines.android)
    // 63 轮：LocalWireJson 构造 OpenAI 格式 messages/tools JSON（Agent 本地路径）
    implementation(libs.kotlinx.serialization.json)
    // Hilt（@Module/@Binds/@Inject/@Singleton + dagger.Lazy；与全应用同一 SingletonComponent 图）
    implementation(libs.hilt.android)
    ksp(libs.hilt.android.compiler)

    testImplementation("junit:junit:4.13.2")
    testImplementation(libs.kotlinx.coroutines.core)
}
