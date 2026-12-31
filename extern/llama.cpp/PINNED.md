# extern/llama.cpp — 固定版本快照（62 轮）

本目录是 **llama.cpp 上游仓库在固定 commit 的源码快照**（非 git submodule），作为
`core/localllm` 模块的 C++ 构建输入。

- 上游仓库：<https://github.com/ggml-org/llama.cpp>
- 固定版本：**v1.3.0**（上游最新 release tag，2026-12-31 发布）
- 固定 commit：`e805ea6e42950253a1e01e3eb66f7fb147d5648b`
- 获取方式：`curl -L https://codeload.github.com/ggml-org/llama.cpp/tar.gz/e805ea6e42950253a1e01e3eb66f7fb147d5648b`
- 为什么不用 git submodule：本机（及该 app 用户的典型网络环境）`github.com` 主站被断，
  只有 `api.github.com` / `codeload.github.com` 可达，`git clone` 无法完成；
  固定 commit 的源码快照在离线环境下永远可复现构建，效果与 submodule 锁 commit 等价
  （规格 §二.2 允许「固定 commit、tag 或 git submodule」任一方式）。

## 快照内容（只保留 Android CPU 构建所需）

| 目录 | 用途 |
| --- | --- |
| `CMakeLists.txt` | 上游根构建脚本（`LLAMA_BUILD_*` 全 OFF，只产出 llama + ggml + common） |
| `cmake/` | build-info / common / license 等辅助脚本（无 .git 时 build info 回退 unknown，无害） |
| `common/` | 聊天模板 / tokenize / sampler（`llama-common`，ai_chat.cpp 直接链接） |
| `ggml/` | 张量库 + CPU 后端 |
| `include/` | llama.h / ggml.h 公共头 |
| `src/` | llama.cpp 核心实现 |
| `vendor/` | nlohmann/json、cpp-httplib、miniaudio、hash、sheredom、wuffs（common/ggml 依赖） |

**不含**：examples/、tools/、tests/、app/、ui/、docs/、models/、media/、脚本与 Python 工具。

## 升级流程（后续轮次）

1. 选取上游 release tag（或固定 commit）；
2. 下载对应 tarball，按上表替换本目录同名子集；
3. 回归 `core/localllm` 编译 + 本地对话 e2e；
4. 更新本文件的版本号与 commit 哈希。

## 相邻快照：extern/kleidiai

`extern/kleidiai/` 是 **ARM KleidiAI v1.32.0**（tag 固定）的源码快照：
ggml 开启 `GGML_CPU_KLEIDIAI`（arm64 优化内核）时经 CMake FetchContent 拉取
`github.com/ARM-software/kleidiai`，本机网络不通故 vendored 本地供给
（构建时以 `FETCHCONTENT_SOURCE_DIR_KLEIDIAI` 指向，见 core/localllm 的 CMakeLists）。
获取方式：`curl -L https://codeload.github.com/ARM-software/kleidiai/tar.gz/refs/tags/v1.32.0`。

## 约定

- **绝不**把 GGUF 模型文件放进本目录（或仓库任何位置）；
- 上游代码在本仓库保持原样（不直接改 extern/ 内容），所有适配隔离在
  `core/localllm`（JNI 符号重命名、构建参数、扩展函数）。
