# LLMChatMobile core/localllm —— 本地 LLM 引擎 JNI 层（62 轮）
# 基于 llama.cpp 官方 examples/llama.android/lib/src/main/cpp/CMakeLists.txt（v1.3.0）适配：
# 1. LLAMA_SRC 指向本工程 vendored 快照 extern/llama.cpp（固定 commit v1.3.0，见 PINNED.md）；
# 2. 只开 CPU 后端：GGML_BACKEND_DL=OFF + GGML_CPU_ALL_VARIANTS=OFF（不做 SME2 多变体内核
#    自动选择——规格 §六.7 明确不作为验收前提；单一通用 arm64 内核，体积最小化）；
# 3. LLAMA_BUILD_* 全 OFF（只产出 llama / ggml / llama-common 三个目标）；
# 4. OpenMP：arm64 开（NDK 自带 libomp，官方同款配置）、x86_64 关（官方同款）。
cmake_minimum_required(VERSION 3.22)

project("llmchat-native" VERSION 1.0.0 LANGUAGES C CXX)

set(CMAKE_C_STANDARD 11)
set(CMAKE_C_STANDARD_REQUIRED true)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED true)

# vendored llama.cpp 快照路径：默认相对本文件 ../../../../../extern/llama.cpp
# （cpp → main → src → localllm → core → 工程根），可被 -DLLAMA_SRC=<path> 覆盖。
get_filename_component(LLAMA_SRC_DEFAULT "${CMAKE_CURRENT_LIST_DIR}/../../../../../extern/llama.cpp" ABSOLUTE)
set(LLAMA_SRC "${LLAMA_SRC_DEFAULT}" CACHE PATH "Path to vendored llama.cpp snapshot")

# KleidiAI 本地供给：ggml 的 GGML_CPU_KLEIDIAI 走 FetchContent 从 github.com 拉取（本机被断），
# 用 FETCHCONTENT_SOURCE_DIR_<name> 覆盖为 vendored 快照（extern/kleidiai，v1.32.0 固定 tag），
# 完全离线可复现。目录缺失时回退上游 FetchContent（有网环境仍走原逻辑）。
get_filename_component(KLEIDIAI_LOCAL_DEFAULT "${LLAMA_SRC}/../kleidiai" ABSOLUTE)
if(EXISTS "${KLEIDIAI_LOCAL_DEFAULT}/CMakeLists.txt")
    set(FETCHCONTENT_SOURCE_DIR_KLEIDIAI "${KLEIDIAI_LOCAL_DEFAULT}" CACHE PATH "Local kleidiai snapshot")
    message(STATUS "KleidiAI vendored at: ${FETCHCONTENT_SOURCE_DIR_KLEIDIAI}")
endif()

if(NOT EXISTS "${LLAMA_SRC}/CMakeLists.txt")
    message(FATAL_ERROR "LLAMA_SRC not found: ${LLAMA_SRC} (vendored llama.cpp snapshot missing)")
endif()

if(DEFINED ANDROID_ABI)
    message(STATUS "Detected Android ABI: ${ANDROID_ABI}")
    if(ANDROID_ABI STREQUAL "arm64-v8a")
        set(GGML_SYSTEM_ARCH "ARM")
        set(GGML_CPU_KLEIDIAI ON)
        set(GGML_OPENMP ON)
    elseif(ANDROID_ABI STREQUAL "x86_64")
        set(GGML_SYSTEM_ARCH "x86")
        set(GGML_CPU_KLEIDIAI OFF)
        set(GGML_OPENMP OFF)
    else()
        message(FATAL_ERROR "Unsupported ABI: ${ANDROID_ABI}")
    endif()
endif()

set(LLAMA_BUILD_IS_DEV     OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_TESTS      OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_TOOLS      OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_EXAMPLES   OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_SERVER     OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_APP        OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_UI         OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_MTMD       OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_COMMON     ON  CACHE BOOL "" FORCE)
set(LLAMA_OPENSSL          OFF CACHE BOOL "" FORCE)
set(LLAMA_SUBPROCESS       OFF CACHE BOOL "" FORCE)
set(LLAMA_LLGUIDANCE       OFF CACHE BOOL "" FORCE)
set(LLAMA_CURL             OFF CACHE BOOL "" FORCE)

set(GGML_NATIVE           OFF CACHE BOOL "" FORCE)
set(GGML_BACKEND_DL       OFF CACHE BOOL "" FORCE)
set(GGML_CPU_ALL_VARIANTS OFF CACHE BOOL "" FORCE)
set(GGML_LLAMAFILE        OFF CACHE BOOL "" FORCE)
set(GGML_OPENMP           ${GGML_OPENMP} CACHE BOOL "" FORCE)

# 62 轮体积门禁：链接期剥离符号表（-s）。实测 AGP release 的 stripReleaseDebugSymbols
# 对本项目产出未生效（out 目录空，APK 打进未剥离 .so，libllama 56MB 级），改为构建期直接剥离；
# 代价是 native 崩溃栈无符号名（与 AGP strip 后行为一致，可接受）。
set(CMAKE_SHARED_LINKER_FLAGS "${CMAKE_SHARED_LINKER_FLAGS} -s")

add_subdirectory(${LLAMA_SRC} build-llama)

add_library(${CMAKE_PROJECT_NAME} SHARED
        ai_chat.cpp)

target_compile_definitions(${CMAKE_PROJECT_NAME} PRIVATE
        GGML_SYSTEM_ARCH=${GGML_SYSTEM_ARCH}
        GGML_CPU_KLEIDIAI=$<BOOL:${GGML_CPU_KLEIDIAI}>
        GGML_OPENMP=$<BOOL:${GGML_OPENMP}>
)

target_include_directories(${CMAKE_PROJECT_NAME} PRIVATE
        ${LLAMA_SRC}
        ${LLAMA_SRC}/common
        ${LLAMA_SRC}/include
        ${LLAMA_SRC}/ggml/include
        ${LLAMA_SRC}/ggml/src)

target_link_libraries(${CMAKE_PROJECT_NAME}
        llama
        llama-common
        android
        log)
