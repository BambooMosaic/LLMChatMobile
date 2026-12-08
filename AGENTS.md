# LLMChatMobile 工作约定（跨会话记忆）

## 协作方式（用户明确要求）
- 多用子 Agent：我当核心做方案/整合/决策，写代码和跑验证尽量派子 Agent 处理（省主上下文）。
- **收工/发布时必须同步 README**：状态行（当前版本线）、开发记录表加当日 Token 行并更新总计、
  更新日志加新版本小节、Roadmap/功能清单随新特性刷新——多处锚点逐一改，改完 grep 验证。
- 能并行的改动同时派多个子 Agent 并行跑：给每个 Agent 划定互不重叠的文件边界，
  前提必须是我核实过的代码事实（子 Agent 没有会话上下文，产出需逐 diff 复核，不当验收依据）。
- 子 Agent 规格里的行号可能有偏移——按内容定位而非盲跟行号（多次实测）。
- 模拟器 e2e 也派子 Agent 做（费上下文）：规格里写清 adb 命令、坐标技巧、截图路径。

## 当前版本线（43/44 轮完成后）
- **移动端**：1.1.0-snapshot.7（versionCode 45）已发布 prerelease；稳定通道仍 1.0.0
- **桌面端**：Desktop beta0.1.0 已发布 prerelease（tag desktop-beta0.1.0，首个桌面 GH release）
- 手机 f5673eee（22021211RC / munch）已通过无线调试覆盖安装 snapshot.7（versionCode 45）

## 架构关键决策（防止遗忘）
- 31 轮起 release 启用 R8 + 资源收缩，正式包 ~2.1~2.3MB 正常（1.0.0 = 2.13MB，ss7 = 2.3MB）
- 37 轮起：智能体 = 第 9 种独立模式（modeId=agent），入口在模式弹窗「对话/智能体」标签
- 智能体工具集（10 个）：web_search（DeepSeek 代理）/ web_read（静态抓取）/
  browser_read（无头 WebView 真实渲染，SPA 支持）/ run_code（JS 沙箱，无网络）/
  create_file / write_file / edit_file（精准局部替换，保留缩进）/ read_file / list_files / delete_file（工作区文件六件套）
- 代码执行（Python/Kotlin）明确不做；截图转视觉模型不做（工具结果纯文本）；技能按钮已并入超级菜单
- 省 Token 档位 1~4 任意档 → 智能体发送被拒（发送时门禁 + 三语横幅）
- 数据库迁移链 v15（39 轮：messages.agentSteps JSON 步骤时间线；37 轮：toolCalls/agentNote）
- 40 轮：多选 Skill = 逗号 id 列表存 DataStore（agent_skills + agent_skills_conv_<id>），
  旧单值键兼容读取；allowedTools 多技能取并集（任一 null → 全部）
- 41 轮：缓存命中双格式解析（DeepSeek 顶层 prompt_cache_hit_tokens vs GLM/OpenAI 嵌套
  prompt_tokens_details.cached_tokens，取 max）——GLM 无顶层字段，此前恒 0
- 41 轮：下载分流——移动端 LatestReleaseFetcher 扫描列表过滤 _android_release.apk；
  桌面 DesktopReleaseFetcher 扫描 Desktop+_exe.zip 含 prerelease
- 41 轮：锁定智能体会话点 chip 直通模式编辑器（技能/工作区运行时可调不锁），
  但补充提示词已对话后不可编辑（UI 禁用 + 三语提示 + 锁定门禁保持）
- 41 轮：模式弹窗智能体标签技能行改设置窗口 MenuRow 风格二级导航（子页面多选/导入/删除/清空）
- 41 轮：模型清单更新——Moonshot kimi-k3.1/kimi-k3.1-turbo 替换过时模型；
  OpenAI 新增 gpt-6.2-astra；visionModels 扩展至 10 模型（GLM/Qwen/Kimi/GPT 全覆盖）
- 42 轮：技能二级菜单接入与 SettingsDialog 一致的 AnimatedContent 切页动画（窄屏/宽屏同步）；
  已开始对话或首轮生成中的智能体锁定「对话」标签不可切回（视觉置灰+禁用+confirmButton 兜底）；
  TokenStatsScreen 顶部四卡改为 IntrinsicSize.Max + fillMaxHeight() 等高居中与单行紧凑数值
- 43 轮：自动化 Agent 断链根治——AgentEngine 接住 `SseEvent.Finished(length)` 截断与过渡预告空承诺自动续推（最多连续 3 次，调工具即清零）+ `AGENT_PREAMBLE` 未完成一步绝不输出最终结果硬规则；`regenerateLast`/`editAndResend` 补齐 Agent 路由；解除普通聊天默认 4096 `maxTokens` 限制；新增 `edit_file`（CODER/ORGANIZER 白名单同步开放）；写/删操作清空只读去重缓存；默认轮次 15→25（上限 100）、Token 预算 15 万→50 万；上下文/Token 统计 UI 输入项扣除 `cacheHitTokens` 对齐账单
- 44 轮：Agent 切对话/切后台/锁屏持续运行（`AgentRunCoordinator` 应用级按会话隔离 + `AgentForegroundService` `dataSync` 前台保活 + 30min `PARTIAL_WAKE_LOCK` + 侧边栏运行中主色圆点）；新增「设置 → 偏好设置 → 工作区管理」三级菜单（`WorkspaceFileManager` + `WorkspaceManagePage`：全文件列表/只读预览+复制/克隆/导出 zip/导入 zip 含 Zip Slip & Zip Bomb 防护与单顶层去壳/二次确认删除）；共 28 个 JVM 单元测试（`AgentEngineTest` 16 + `WorkspaceFileManagerTest` 12）

## 发布约定
- 移动端：tag=裸版本号（如 1.1.0-snapshot.7）；资产 LLMChat_<版本>_android_release.apk
  + LLMChat_<版本>_source.zip（git archive --prefix=LLMChatMobile-<tag>/，排除 screenshots/指令文件/outputs）；
  正式版标题纯版本号不用中文；prerelease 标 prerelease 不打 Latest
- 桌面端：tag=desktop-beta0.1.0 格式；资产 exe.zip + jar.zip（jar 以 zip 包裹防杀软隔离）；
  打包命令 cd LLMChatDesktop && ./gradlew createDistributable → zip build/compose/binaries/main/app/LLMChatDesktop/

## 已踩坑（勿重蹈）
- 本机杀软对新构建的未签名 fat jar（50MB 级）创建后数秒自动隔离，
  且 NTFS 目录枚举与真实状态不一致（ls 看得到、stat 打不开）。对策：桌面 jar 一律 zip 包裹交付。
- bash 会话 CWD 停在被删目录里时行为错乱。长流程结束后必须 cd 回有效目录。
- Compose 弹窗内容超高时 Dialog 窗口对内容施加无限高度约束 → 内部 verticalScroll 不触发、
  确认按钮被裁剪。对策：弹窗外壳显式 fillMaxHeight(0.75f) 或 heightIn(max=N)。
- updateConversationMode 的 `if (currentConversationLocked) return` 是正确行为（41 轮确认）——
  已对话智能体不可改补充提示词，UI 层禁用 + 三语提示，不走静默吞掉路径。
- GLM 的 usage 缓存命中在嵌套 prompt_tokens_details.cached_tokens（非顶层 prompt_cache_hit_tokens），
  UsageDto 两种格式取 max 兼容。
- 模拟器 UI 自动化 tap 坐标极易偏移——用 PIL 紫色像素检测定位发送按钮、
  uiautomator dump 定位 Compose 节点（但 Compose 对 uiautomator 可见性差，仅部分可见）。
- 手机无线装包：同一 Wi-Fi 下手机开「开发者选项 → 无线调试」后，直接跑
  `adb mdns services` 发现 `_adb-tls-connect._tcp` 端口再 `adb connect <ip>:<port>`
  即可免插线推送 `app-release.apk`（已配对设备免重配）。
- 模拟器测试包签名：模拟器里已装 debug 签名包（保留用户 API Key/历史），验证用
  `assembleDebug` 覆盖安装，切勿卸载清数据；真机与发布用 `assembleRelease`（~2.2~2.3MB）。
- `EditFileTool` 解析 `old_text`/`new_text` 绝不可 `.trim()`（会破坏代码缩进导致无法匹配）；
  `AgentForegroundService` 已运行时原地用 `NotificationManager.notify` 刷新通知，勿在后台重复调用
  `startForegroundService`（防 Android 12+ 后台启动异常）；`promptTokens` 含缓存命中，UI 展示未命中输入须扣减 `cacheHitTokens`（`ModelPricing` 内部已自行扣减，不要重复扣）。

## 下一轮计划（用户指定）
- **常见供应商视觉 + 联网搜索已完成（41 轮）**：visionModels 10 模型 + GLM web search 直连
- 下一轮方向待用户指定；候选：Agent 子任务委派、更多工具、1.1.0 正式版整合发布
