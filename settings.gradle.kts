pluginManagement {
    repositories {
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "LLMChatMobile"

include(":app")
include(":core:domain")
include(":core:data")
include(":core:network")
// 37 轮（Agent 试点）：独立 Android 库模块——引擎/工具注册表/内置工具全部隔离在此，
// 桌面端复合构建不引用（Agent 本轮仅移动端），不影响现有模块构建
include(":core:agent")
// 62 轮（本地 LLM）：llama.cpp JNI 引擎 + GGUF 模型仓库——独立 Android 库模块（NDK/CMake），
// 桌面端复合构建不引用；上游源码快照见 extern/llama.cpp/PINNED.md
include(":core:localllm")
include(":feature:chat")

// 23 轮：桌面端子项目占位（见 LLMChatDesktop/README.md）。
// 26 轮决策：桌面端作为独立 Gradle 工程根单独构建（cd LLMChatDesktop && gradlew run），
// 不并入本工程 include——避免 KMP/Compose 插件影响 Android 构建；共享核心按阶段以复合构建接入。
// include(":LLMChatDesktop")
