# LLMChatMobile 工作约定（跨会话记忆）

## 协作方式（用户明确要求）
- 多用子 Agent：我当核心做方案/整合/决策，写代码和跑验证尽量派子 Agent 处理（省主上下文）。
- **收工/发布时必须同步 README**：状态行（当前版本线）、开发记录表加当日 Token 行并更新总计、
  更新日志加新版本小节、Roadmap/功能清单随新特性刷新——多处锚点逐一改，改完 grep 验证。
- 能并行的改动同时派多个子 Agent 并行跑：给每个 Agent 划定互不重叠的文件边界，
  前提必须是我核实过的代码事实（子 Agent 没有会话上下文，产出需逐 diff 复核，不当验收依据）。
- 子 Agent 规格里的行号可能有偏移——按内容定位而非盲跟行号（多次实测）。
- 模拟器 e2e 也派子 Agent 做（费上下文）：规格里写清 adb 命令、坐标技巧、截图路径。

## 当前版本线（稳定 1.1.2（vc63，Latest）+ 历史稳定 1.1.1 / 1.1.0，61 轮+追加）
- **移动端**：稳定通道 **1.1.2（vc63，Latest，= prerelease.2 + 61 轮全部）**；历史稳定版 1.1.1（vc60）、1.1.0（vc54）仍可从 Releases 获取
- **桌面端**：Desktop beta0.1.0 已发布 prerelease（tag desktop-beta0.1.0，首个桌面 GH release）；beta0.2 待对齐移动端 1.1.2
- 手机 f5673eee（22021211RC / munch）已装 1.1.2 正式版（vc63，12-29）；发布前静态审查 0 问题 + 双模拟器全量矩阵 33 项全 PASS（GLM 4 发）
- 注：开发记录 12-23 行已合并 12-24 凌晨内容（prerelease.4/rc.1），12-23/12-24 拆分行待 Token 数字回填时定；12-28 已入账 77M；12-29 已入账 32M（含检测 e2e）

## 架构关键决策（防止遗忘）
- 31 轮起 release 启用 R8 + 资源收缩，正式包 2.1~2.6MB 正常（1.0.0 = 2.13MB，1.1.0 = 2.51MB）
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
- 45 轮：智能体工具 10 → **17**——新增 ask_user（提问桥 `ToolContext.askUser` + Coordinator `CompletableDeferred` 挂起/`answerQuestion` 恢复，ChatScreen 提问卡片选项即点即答+输入兜底）/ download_file（50MB 上限+协议门禁）/ exec_ssh（JSch 密码认证）/ exec_termux（RUN_COMMAND Intent + /sdcard 桥文件轮询）/ create_docx + create_xlsx（纯 Kotlin OOXML）/ svg_to_png（WebView 渲染）；新增 RESEARCH_MD 研究员报告技能；ask_user 挂起不消耗 token、切会话保留、停止即取消；MUTATING_TOOLS 扩至全部 7 个新工具（副作用类不入只读缓存）；**定时任务**：`AgentScheduleManager`（WorkManager 唯一任务名 REPLACE）+ `AgentRunWorker`（静态桥 AgentWorkerDeps 取依赖）+ 智能体面板「定时任务 ›」三档时间；折叠语义显式化：思考步骤永远默认折叠、步骤时间线完成沿（isStreaming true→false）自动收起并清用户覆盖；上下文统计加缓存命中率行；统计卡片标签简化「输入/输出」；智能体重新生成加确认弹窗（GlassAlertDialog）；单测 37（AgentEngine 16 + OfficeTools 9 + WorkspaceFileManager 12）
- 46 轮：工具 17 → **18**——新增 `search_files`（content/filename 双模式 + regex + 大小写开关 + max_results 50/200 + 跳过 .git/node_modules 等目录与二进制/大文件，零匹配 success=true 引导调整）；**exec_ssh 支持 alias 查表免传密码**（`ToolContext.sshHosts` + `AgentRunParams.sshHosts`，VM 每次 Agent 运行注入解密后的主机表，required 收敛为仅 command）；**SSH 主机持久化**（`SshHostConfig` domain 模型 + SettingsRepository observeSshHosts/setSshHosts + DataStore JSON，密码复用通用 `ApiKeyCrypto` Keystore 加密且排除备份导出）；**设置 → 偏好设置 → 「执行环境」三级页**（`ExecEnvPage`：Termux 状态卡/开通三步/打开应用/发送测试命令 + SSH 主机增删改/设为默认/测试连接 `SshProbe.probe`）；单测 48（+SearchToolTest 11）
- 47 轮：**内置技能全删**（DEFAULT/CODER/RESEARCHER/ORGANIZER/RESEARCH_MD 全移除——`AgentSkill` 模型平移独立文件，技能注册表=仅用户导入/保存技能，空表 allowedTools=null 全工具天然成立）；**智能体设置独立菜单**（LANGUAGE 与 PREFERENCES 之间的 SettingsPage.AGENT：开关/迭代轮次/工作区位置/导出/工作区管理/执行环境/模式管理全迁入，PreferencesPage 仅剩环境注入/称呼/默认模式）；**Agent 五模式**（`AgentModes`：standard 默认无附加 / dev 开发 / file 文件 / max 迭代×2 / econ 迭代 max(3,÷2)，`agentModePrompt` 追加在技能之后，`adjustedIterations` 调整轮次；绑定会话+全局双写同 workspace 口径，对话开始后随 agentPromptEditable 锁定）；**DIY Agent**：`save_skill`（复用导入机制写 filesDir/skills/<id>.md，去重后缀必须进 frontmatter name）+ `save_agent_mode`（UserAgentMode 列表）两工具；删除在用自定义模式回退 standard 并清理绑定；单测 72（AgentEngine 17 + AgentModes 6 + SaveSkill 10 + SaveAgentMode 7 + Office 9 + Search 11 + WorkspaceFileMgr 12）

- 48 轮：快照线收口发 **1.1.0-prerelease.1**（vc50）——修复：JSch R8 keep 规则（release SSH
  ClassNotFoundException，dex 二进制 grep 验证类名保留 3 处）；聊天模式发送/regen/编辑重发后
  自动滚底（VM scrollToBottomTick 三处递增 + ChatScreen LaunchedEffect 清 userScrolledUp 后
  scrollToItem(messages.size, BOTTOM_SCROLL_OFFSET)，智能体钉底逻辑未动）；技能/模式管理三级页
  （删除二次确认 + 导出 SKILL.md/JSON）；save_skill 增 description 参数（副标题智能体自写，
  删 SAVED_DESCRIPTION 回退）；删除在用模式回退 standard 并清绑定；模式/技能导出文件名友好化；
  宽表格 BorderedTable 横向滚动（容器无条件 horizontalScroll + 内容 widthIn 分离视口/内容宽）；
  单测 75（+SaveSkillToolTest 13 含 description 校验）。BUG 查猎 e2e 备案：⊙ 环形按钮与命中率行
  正常（扫猎误报系误点右上分支图标；命中为 0 时命中率行按设计隐藏）；省 Token 档位现位于
  「其他设置」且 5 档改名 关/质量/中等/最大/终极（AGENTS.md 40 轮描述已过时勿引用）；
  发送后不滚底曾两轮 e2e 误判为 bug 未修——本轮 root cause：userScrolledUp 手势标志锁死自动跟随。

- 49 轮：**内置技能回归 12 项**（skills.sh 热门榜 + anthropics/skills 官方仓库调研改装：
  find-skills/skill-creator/office-docs/summarizer/ui-design/html-dev/polyglot-dev/research/
  code-review/data-analysis/copywriting/automation-script；白名单逐个对照真实工具名，单测硬编码防漂移）；
  **限制放宽**：read_file 读取与引擎结果回传双上限 10 万字符（截断附「显示前 N/完整共 M」提示——
  根因是 37 轮引擎单工具结果 6k 闸，工具层放宽不生效）、导入技能 prompt 10 万、自建 prompt 2 万；
  **browser_read 新增 path 参数**（工作区 HTML 经 loadDataWithBaseURL 本地渲染自检，html-dev 技能
  自检链路打通，1MB 上限）；**预算优雅收尾轮**（首次触顶注入收尾指令让模型总结进度后再停）；
  **表格渲染**：网格线补回（外框+行分隔+列间竖线 drawBehind 按列宽比例定位）+ 表头底色
  第一行/第一列统一 + 单元格行内 Markdown 扩展（链接 LinkAnnotation.Url 可点击/斜体/行内代码/
  删除线，tokenizeInline 单趟扫描 + 递归嵌套，列宽测量用解析后纯文本）；单测 84

- 50 轮：**双路检测专项**（静态审查 13 项 + 模拟器深水区 12 检查点 0 功能 bug）+ 修复全落地；
  **模式三能力**：`UserAgentMode`/`ModeDef` 增 allowedTools（与技能并集取交集，内置预设 null）、
  readFileMaxChars（引擎 read_file 结果上限 min(100k, 模式值)）、workStyle（one_shot/incremental
  提示行追加，内置预设空）；`save_agent_mode` schema 增 allowed_tools（逐个对照注册表校验）/
  read_file_max_chars（clamp 5k~100k）/work_style（枚举外忽略）；**模式制作技能 mode-creator**
  （第 13 个内置技能，教模式字段规则+ask_user 确认流程）；**SSE 停滞看门狗**（OpenAiSseClient
  60s 无事件看门狗线程 call.cancel()→引擎重试，AtomicBoolean 开关，异常低信息量才包装）；
  **ask_user 卡片键盘遮挡修复**（根因：卡片测量不给输入栏预留高度致其被挤成 0——输入栏
  onSizeChanged 实测高度，卡片 BoxWithConstraints heightIn(max=可用-输入栏-8dp, 下限 72dp)
  +verticalScroll+获焦自动滚底）；**50 轮检测修复 13 项随 prerelease.3 首发**；单测 117

- 51 轮：**检测收敛四修复随 1.1.0 正式版发布**——预算软线提前收尾（AgentEngine 80% 触发
  softWrapUpSent 注入收尾指令，总结进度后优雅停止，硬顶仍保留）；SSH TOFU 指纹校验
  （`SshKnownHostsStore` ssh_known_hosts.json，connectAndVerify 首连记录/变更告警/删除主机 forget，
  ChatViewModel.deleteSshHost 接线）；ask_user 后台挂起普通通知（AgentForegroundService
  notifyAskUser/cancelAskNotification，切后台/锁屏不再静默等待）；失败提示透出服务端原因（TTS/搜索）
  + 错误横幅前缀去重；抽屉首帧偶发旧列表=渲染瞬态（数据层无恙，备案不改）；dex 验证：
  SshKnownHostsStore 被 R8 改名属预期（直接引用无反射），known_hosts/fingerprint 字符串常量存活；
  单测 127（+SshKnownHostsStoreTest）

- 52 轮（12-21，换机重建后首轮，修复未发版并入 1.1.1）：**工具调用即时显示**——根因是 SSE 层
  聚合 tool_calls 参数 JSON 全程静默（引擎 ToolStarted→协调器→UI「执行中」链路本就齐全，缺口
  在底层）：新增 `SseEvent.ToolCallPending(name)`（每 buffer 名字首片到达只发一次）→
  `AgentEvent.ToolCallPending` 透传 → 协调器用 `pending-` 前缀临时 id 插占位卡（同名+空白参数+前缀
  匹配替换，防同名并行调用双卡），`agentToolRunning` 三语改「正在调用…」；ChatRepositoryImpl 两处
  穷尽 when 补忽略；**折叠行「已工作 N 秒」**——`LiveAgentRun.startedAtElapsedMillis`（elapsedRealtime
  锚点，协调器应用级存活）→ UiMessage.runStartedAtElapsed → UI 按 `remember(anchor)` 换算，
  切会话/切后台/重建组合均不清零；**默认轮次 25→100**（AgentRunParams/AppSettings/SettingsStore
  三处默认 + `AgentModes.adjustedIterations` 统一 `.coerceAtMost(100)`——发现并堵住最大档 ×2
  无封顶的暗坑，注释「上限仍 100」与实际不符已修正）；AgentToolCallCard 参数区块补 isNotBlank
  守卫（pending 占位卡不渲染空参数区）；单测仍 127（改默认值断言 + 新增 4 条封顶断言）；
  真机验证通过（GLM 连续 4 次长推理为模型行为非回归）

- 53 轮（12-22，**1.1.1-prerelease.1 已发布**，vc55）：**智能体运行状态栏**——输入区上方 1~3 枚
  居中悬浮小窗（shadow 3dp + 0.5dp outlineVariant 描边 + surfaceVariant 底，浮在消息列表上层、
  列表底部锚点悬浮时自动留 52dp 防遮最新消息）；状态圆点 绿=运行中/红=失败或 wasCancelled
  手动停止/灰=历史摘要；任务计划进度 + 文件变更去重计数与 ±行数（settleToolResult 拦截
  ToolFinished(success=true) 的 argumentsJson 记账，create/write 记 +行、edit_file 记 ±行
  绝不 trim、delete 记文件；口径与 VM rebuildStatusBarFromMessages 完全一致）+ ask_user
  黄点等待提示；普通聊天模式不显示；**任务计划三工具** `create_task_plan`（1~20 项）/ 
  `update_task_status`（五状态，id 未命中回执附计划全貌）/ `mark_task_completed`——工具本体
  只做校验回执 + 共享 TaskPlanStore（按 sessionId 隔离）做合法性校验，**真实记账在协调器拦截**，
  两边同源天然一致；工具 20 → 23；AgentStep.Plan 快照随完成消息持久化（agentSteps JSON 加
  "plan" tag，零 DB 迁移，decode 未知 tag 静默跳过双向兼容）；ChatScreen 悬浮层用全限定
  `androidx.compose.animation.AnimatedVisibility`（Box 内会被外层 ColumnScope 同名扩展遮蔽，
  编译实测踩坑）；时间线折叠头计数排除 Plan 步；**53 轮修复**：自动续推提示加「勿重新长篇
  推理」+ 续推耗尽自停透出停止原因（GLM 思考模型开放任务空转 11 分钟诊断：每轮续推从头
  重新推理所致，上限 3 次机制本身正常）；**双 agent 并行实现**（core 层/feature 层文件边界
  互斥 + 锁死 API 契约，集成编译一次通过零修缝）；单测 141（core:agent 129 含 PlanToolsTest
  14 + feature:chat 12）；e2e 平板模拟器全矩阵通过（GLM 429 横幅透出顺带复验）；悬浮样式
  经用户反馈一版修正（原为右对齐占布局位胶囊行，压列表致半行裁切）；prerelease 直接发
  （snapshot 线废弃，用户指定）

- 54 轮（12-23，**1.1.1-prerelease.2 已发布**，vc56）：**任务面板展开**——chips 行可点击
  （有计划时）展开 `AgentPlanPanel` 大悬浮窗（fillMaxWidth(0.94f)+heightIn(max=300dp)+
  verticalScroll，浮层非居中弹窗）：逐项任务标题/可选描述 + 状态圆点（DONE 绿划线置灰 /
  IN_PROGRESS 主题色 / FAILED 红 / PENDING·CANCELLED 灰）+ 头部「任务计划 + 已完成 x/y」；
  **点击屏幕其他位置收起**——展开态提升至 chatBody 层（`planPanelExpanded`），展开时列表区
  挂透明拦截层（pointerInput + detectTapGestures，置于 LazyColumn 之上、面板之下）；
  **涟漪限定胶囊内**（clickable 从整行挪到 chip① 内、置于 clip 之后）；
  **半透明材质适配**——chips 82% / 面板 92% 透明（`LocalGlassLevel.current >= 1` 时
  surfaceVariant.copy(alpha)，面板文字密故 0.92，玻璃档投影归零对齐 ChatInputBar 0.82 口径）；
  **无头浏览器静音**（BrowserTool：`mediaPlaybackRequiresUserGesture = true` + onPageFinished
  注入 JS muted+pause 全部 video/audio——修华为 ROM browser_read 外放）；
  AgentStatusBarData 增 planTasks 字段（三处构造：live/lastFinalBar/rebuild 全接）；
  发布流程注：gh release create 会按远端 main HEAD 自动建 tag——文档同步提交后发版要
  把 tag 挪到最终提交（`gh api -X PATCH .../git/refs/tags/<tag> -f sha=<sha> -F force=true`，
  -f 传的 force 是字符串会 422，必须 -F）；单测 141 不变（纯 UI/交互改动）

- 55 轮（12-23，**1.1.1-prerelease.3 已发布**，vc57）：**文件面板**（chip② 可点击 →
  AgentFilePanel 逐文件名/相对路径/累计 ±行；`fileStats: LinkedHashMap<String, IntArray>` 按路径
  累计，汇总值（filesChanged/两行数）全部由 map 派生，协调器/VM rebuild 同源）+
  **输出附带文件**（最终消息底部附件卡：`deriveAttachmentPaths` 从消息 toolCalls 渲染期派生
  ——零持久化改动，历史自动回显；delete 为某路径末次操作时剔除；图片「查看图片」采样解码
  ≤2048px 深底 Dialog / 文本「查看代码」限长 10 万流式读取+截断提示 / 均可「使用外部打开」
  FileProvider cacheDir/shared + ACTION_VIEW ≤50MB 拷贝 IO 化）；manifest 加 FileProvider
  （authorities=${applicationId}.fileprovider）+ res/xml/file_paths.xml 仅开放 cache/shared；
  **双路检测修复 5 项**：外部打开拷贝 Dispatchers.IO（原主线程可 ANR）/ 代码查看器限长流式读
  （原 readText 全量载入 50MB 级附件可 OOM）/ 切会话 LaunchedEffect(currentId) 重置双面板
  展开态 / 附件剔除已删除文件（lastOp 顺序感知）/ 行数统计 countContentLines
  （trimEnd 尾换行修多计 1，协调器+VM 三处同口径）；单测 141 不变；双路检测（静态
  2P1+3P2 全修 + 平板 e2e 六场景全 PASS，GLM 429 限流横幅再验）；54/55 两轮由三个顺序
  子 agent 实现（文件面板 → 附件 → 检测修复），主会话逐 diff 复核；发布约定补充：
  **版本标题一律纯版本号（prerelease 也是）**，说明尾部统一加「下载 …apk 安装后即可使用
  （同签名覆盖安装，数据无损）」+ 单测/包体行

- 56 轮（12-24，**1.1.1-prerelease.4 已发布**，vc58）：**API 思考强度**（每配置 ApiConfig
  .thinkingEffort: String?，null=跟随默认**零参数直连**防自定义供应商 400；off/low/medium/high
  五档 UI；请求层按供应商映射 thinkingParamsFor——DeepSeek reasoning_effort+thinking 开关 /
  其他 reasoning_effort（off=none）/ 智谱仅 thinking 开关诚实降级；显式档位覆盖聊天页
  thinkingEnabled 现状行为，null 保持逐字不变；Room **迁移 v16** api_configs 加
  thinking_effort TEXT——**既有表列名全 camelCase，新列必须 @ColumnInfo(name=snake_case)
  对齐否则 Room schema 校验升级即崩**）+ **模式思考方式/强度**（UserAgentMode.thinkingStyle/
  thinkingEffort 字段本轮只存不用——模式编辑器 agent 面板加「思考方式」多行文本（注入
  `[思考偏好]` 段拼在 agentModePrompt）与「思考强度」五档（**会话级+全局双写**
  agent_thinking_style(_conv_<id>)/agent_thinking_effort(_conv_<id>)，SettingsRepository 新接口
  observeAgentThinkingStyle/Effort(conversationId) 会话优先合并读 + set 双写）；
  强度解析链：会话设置 > ApiConfig > null（VM resolveAgentThinkingEffort.first() 一次性解析
  保证定时任务后台触发也拿新鲜值）；普通聊天路径 cfg.thinkingEffort 由
  ChatRepositoryImpl 内部透传；模型菜单底部加「思考强度」二级菜单（无 isAgentMode 门禁，
  API 级设置全模式可见）；供应商参数调研结论：DeepSeek reasoning_effort（low/medium/high
  服务端映射档位）+ thinking 开关 / OpenAI reasoning_effort（none~max）/ GLM thinking 仅
  开关（档位诚实降级为 enabled）/ 通义 enable_thinking+thinking_budget / 自定义不发；
  单测 143（+2 payload 断言：off→disabled、low→reasoning_effort）；56 轮由双 agent 并行实现
  （core 四模块 / feature 五文件），主会话逐 diff 复核

- 57 轮（12-24，**1.1.1-rc.1 已发布**，vc59）：**状态栏双面板展开/折叠动画**（AnimatedVisibility
  expandVertically+fadeIn / shrinkVertically+fadeOut）+ **思考预设双语义收编**（ThinkingPresets
  .isSharedId/lineFor——共享 id 走模板、其他非空文本=模式专属预设原文原样注入；SaveAgentModeTool
  thinking_preset 收编自定义文本不再失败；promptFor/defFor/thinkingPresetFor 三处同口径透传）+
  **内置模式预设可选**（用户覆盖存储 mode_thinking_preset_overrides_json 单键 Map + SettingsRepository
  三方法 + promptFor 加 presetOverrides 参数；「模式预设」空覆盖=回落 ModeDef 内置默认——UI 文案
  「跟随默认」已按用户指示改名「模式预设」）+ **思考强度子菜单锚点回归**（嵌套 Popup/窗口坐标
  两版均因锚点飞出废弃，最终=模型菜单收起、子菜单与模型菜单共用模型按钮锚点 offset 右移按钮
  右缘——位置由 Material3 保证）+ **双路检测**（静态无 P0/P1：迁移 v16/payload 等价性/预设路由/
  双语义/Compose 状态/七大回归面全净；平板横屏+竖屏手机双模拟器 e2e 全 PASS：GLM 关闭档实测
  思考流从分钟级压至一行、任务 13~20 秒完整交付、窄屏适配全项不溢出、重启无残留）；
  检测备案 5 项 P2（横幅过时路径/向导 1.0 文案/深度思考 chip 被 effort 接管无提示/cacheDir
  shared 累积/zhTW 字元措辞）随后续收编；57 轮由顺序子 agent 链实现（core 预设注册 → feature
  UI/清理 → 内置可选+右弹修复 → 双语义收编 → 双路检测），主会话逐 diff 复核


- 58 轮（12-24 开发，12-26 随 **1.1.2-prerelease.1** 发布）：**有头浏览器 v1**——browser_read 可见路由：ToolContext 加 headedBrowser 回调（askUser 同款桥）+ AgentRunParams.headedBrowserEnabled/Bridge（VM 组装：headedBrowserEnabled=settings.headedBrowserEnabled、Bridge=HeadedBrowserController::operate @Singleton Hilt）+ BrowserTool 有头路由（回调存在→可见 WebView 执行：path 读工作区文件 LoadHtml/url Navigate，无头路径逐字节不变；mainHandler 改 by lazy 供 JVM 测试）+ **HeadedBrowserController**（feature 新文件 @Singleton：全屏 Dialog usePlatformDefaultWidth=false + AndroidView 包 WebView【项目首个】；Mutex 串行 + Handler 主线程桥 + 25s 熔断 + evaluateJavascript 提取 title/innerText 双重编码兜底；hide=Dialog 收起 WebView 留存 / close=destroy；返回键=hide；静音注入沿用）+ **状态栏浏览器 chip④**「浏览器 · N」（N=有头打开数 v1 恒 0/1，无头瞬态不计数；点击 show 调出；AgentStatusBarChips 加 browsersActive 参数由 chatBody 层控制器状态并入）+ **附件试运行入口**（网页类附件 html/htm/svg/xhtml 长按菜单「在浏览器中打开」+ **单击卡片直接预览**（onOpenInBrowser nullable invoke）；svg 包最小 HTML 壳内联）+ **智能体设置页有头开关**（headed_browser_enabled key 默认 false，SettingsRepository set/字段/AppSettings 字段；开关 UI 在 AgentSettingsPage 启用 Agent 行下）+ **agent 总开关默认开**（AppSettings/SettingsStore 两处 false→true；显式关过者保持）+ **模式思考预设三档共享**（ThinkingPresets 注册表 NONE/SHORT_DIRECT/STANDARD/DEEP_PLAN + lineFor 双语义【共享 id 走模板、其他非空文本=模式专属原文】+ UserAgentMode.thinkingPreset + ModeDef 内置预配 standard=NONE/dev·file·econ=SHORT_DIRECT/max=DEEP_PLAN + save_agent_mode thinking_preset 参数【共享 id 或专属文本，原样注入只写本模式】+ promptFor 内置覆盖分支 presetOverrides[modeId] 空串删除回退内置默认）+ **模式编辑器工作区选择移除**（超级菜单提供）+ **双面板展开/折叠动画**（AnimatedVisibility expandVertically+fadeIn/shrinkVertically+fadeOut）+ **文案修复**（智能体设置页标题去「(实验)」三语、testNotice 改版本无关文案三语、向导关于页补动态版本行 packageManager、横幅路径改智能体设置三语）；单测 146（core:agent 146=AgentEngine 22+AgentModes 21+SaveAgentModeTool 23+PlanTools 14+BrowserTool 5+其余 61…；BrowserToolTest 5 含有头路由 3+无头回归 2；mainHandler 改 by lazy 供 JVM 测试 allocateInstance 绕构造器）；检测备案 5 项 P2（横幅过时路径已修/向导 1.0 文案已修/深度思考 chip 被 effort 接管无提示/cacheDir shared 累积/zhTW 字元措辞）；58 轮由双 agent 并行实现（core 路由 / feature 控制器与 UI），主会话逐 diff 复核 + 集成编译修缝（positionInWindow import/nullable invoke/ThinkingPresets 全限定）
- 59 轮（12-26，已随 **1.1.2-prerelease.1** 发布）：**预览多文件支持**——根因实锤（真机截图 + agent 自诊「裸
  HTML」）：三条 HTML 装载路径（无头 browser_read path 模式/有头 LoadHtml/附件试运行）全用
  loadDataWithBaseURL(null,…)，文档源=about:blank，css/js/图片相对引用无处解析；修复=LoadHtml
  加 baseUrl（源文件自身 file:// URL 作 base，相对引用落回工作区真实文件）+ AgentTypes 顶层
  新增 `localFileUrl(file)`（纯 JDK java.net.URI 编码空格/中文，Windows 分隔符归一；**authority
  必须传空串而非 null——null 不产出 "//" 前缀会得到 file:/C:/… 非典型形式，单测实锤**；不用
  android.net.Uri 因 BrowserTool 有头路由单测在 JVM 跑完整路径分支）+ 两条 WebView
  （BrowserTool.ensureWebView/HeadedBrowserController.ensureWebView）显式 allowFileAccess=true
  （targetSdk 30+ 默认 false，不开则 file:// 子资源全拦；XHR/fetch 级本地访问保持默认关闭不放大
  攻击面）+ 有头地址栏显示源文件路径（baseUrl 非空时 url 字段=file:// 路径，不再恒 about:blank）+
  browser_read 工具描述更新（告知模型多文件页面可完整渲染自检）；单测 148（BrowserToolTest +2：
  LoadHtml 带 base 断言/localFileUrl 格式与 %20 编码）；平板 e2e 6/6 PASS（GLM 一次发送 45.4k
  Token：三文件站 index+css+js、背景 #fff3cd 像素级精确、地址栏 file:///…/site/…、**JS 相对引用
  <script src> 真实加载**——附件预览页按钮点击 h1 变文字的最强端到端证据；hide 后经 chip 调出
  页面状态留存；✕ 关闭时 chromium 渲染进程终止日志=close destroy 预期路径非 bug）；59 轮主会话
  直接实现（改动面小：core 两文件+feature 两文件），e2e 派子 agent（后台 Python PIL 轮询截图
  自动捕获浮层出现瞬间）；GitHub 直连推又断（exit 35）→ Vortex 代理 127.0.0.1:7897 可用

- 60 轮（12-28，未发版，随 1.1.2 线）：**按钮点击震动反馈**——Haptics.kt 新文件：
  `LocalTapHapticEnabled`（staticCompositionLocalOf，ChatScreen 根部由 settings.hapticFeedbackEnabled
  下发，包住布局区 + 全部弹窗区到函数尾）+ `rememberTapHaptic()`（onClick 首行调用约定）；
  **触感策略双层**（用户同日追加「X 轴马达震动」需求）：TapHaptic 进程级探测
  （VibratorManager.defaultVibrator API31+ / Vibrator 服务低版本；arePrimitivesSupported
  (PRIMITIVE_CLICK) API30+）通过 → `VibrationEffect.createPredefined(EFFECT_CLICK)`——厂商 HAL
  渲染本机马达最佳点击，X 轴线性马达（MIUI 对该路径专门调校）吃满质感；不支持/异常回退
  view.performHapticFeedback(VIRTUAL_KEY)；**直接走 Vibrator 不受系统全局触摸反馈开关管，
  应用内开关是唯一控制面**；VIBRATE 权限已加 app manifest（normal 级自动授予）；设置链路照 headedBrowserEnabled
  模板（AppSettings.hapticFeedbackEnabled 默认 **true** + SettingsRepository 接口 no-op 默认方法
  兼容 core/agent 测试 Fake + SettingsStore haptic_feedback_enabled key + VM setter + 偏好设置页
  Switch 行 + AppStrings 三语 hapticFeedbackLabel）；接入点：发送/停止 FilledIconButton、输入栏
  工具行（模型/工作区/搜索/思考/上传）、状态栏 chips①②④、网页附件卡单击预览、有头浮层收回/✕、
  ask_user 选项胶囊与提交键（菜单项内部与 Switch 不震，避免密集噪音；气泡长按 LongPress 震动
  为 34 轮既有独立通道不受开关管）；EditFileTool 无关提醒：ChatScreen 根部 wrap 用 CompositionLocal
  Provider 开括号不重排缩进、闭括号带注释标记（最小 diff 手法）；单测 148 不变（纯 UI/设置透传）；
  GitHub 断连升级实锤：Vortex 代理只放行 api.github.com（200）而 github.com 主站 000 → git push
  与 gh token 刷新（需 github.com/login/oauth）双双失效，代理推法本轮不可用，待 Watt Toolkit 开启
  直连推
- 60 轮扩展（12-28，未发版）：**分档触感**——HapticKind 六档：TAP 咔哒（工具行/chips/附件卡/
  ask_user）/ HEAVY 重击（创建对话 Button/发送键）/ MENU 轻滴答（模式 chip、Token 统计与设置入口、
  上下文环形、模型/工作区/上传菜单键、MenuRow 设置导航行【组件级一处覆盖两页】）/ TOGGLE 滴答
  （HapticSwitch 新组件全设置页 Switch 换装 sed 批量：SettingsDialog 8 处+AgentSettingsPage 2 处+
  ModeEditorDialog 1 处）/ SLIDER 步进滴答 60ms 节流（LevelSlider 组件级一处覆盖三处使用，仅档位
  实际变化时震）/ LAUNCH 启动动画轻度长震 ~1 秒（SplashScreen 起始触发，hasAmplitudeControl→
  振幅 60 否则 DEFAULT_AMPLITUDE；旋转 rememberSaveable 不重播）；开关改 **MainActivity 进程级同步
  TapHaptic.enabled**（CompositionLocal 方案废弃回退——splash 在 ChatScreen 之外拿不到；
  MainActivity 本就持有 settings 流，SplashScreen 显式传参双保险）；技术坑备案：
  **areEffectsSupported 在 API 34 改返回类型（boolean[]→List，编译期重载歧义实锤）→ 弃查询改
  createPredefined 直接构造（HAL 自动渲染最近似形态）+ vibrate 包 runCatching 兜底**；
  PRIMITIVE_HEAVY_CLICK 不存在（HEAVY_CLICK 只有预定义效果档）；LevelSlider selectWithHaptic
  须声明在 Column 层（标签行与轨道层两作用域共用）；单测 148 不变；有头浏览器发布后独立验证
  e2e 全 PASS（GLM 3 次发送=上限：平板 5 项【版本核对/附件预览+JS 点击/chip 生命周期/长按菜单/
  开关关=无头回退/url 模式可见导航】+竖屏三文件站窄屏矩阵；实测「有头浏览器」开关默认 false
  需手动开——竖屏 agent 路径因未开开关走了无头，属执行口径偏差非 bug）；GitHub 直连恢复后
  一次性补推 4+1 提交
- 60 轮修复（12-28，未发版）：**「模式预设」在 dev/file/max/econ 选不到**（用户真机实锤）——根因：
  56 轮的「显示值与实际生效值同步」映射把 无覆盖态 显示成内置预设名（presetInitial 的
  `?: builtinDefaultPreset` + presetSelDisplay 的 NONE→builtin 重映射双重叠加），自带预设的
  四模式选「模式预设」后立即回落显示成 简短直接/深度规划，用户视角即「改不到」；修复=「模式预设」
  升一等可选态：presetInitial 内置分支改 `presetOverrides[modeId]?.takeIf{非空} ?: NONE`（无覆盖
  ≡ 模式预设态）+ 删 presetSelDisplay 重映射（触发行原样显示当前选择）+ 删 feature 侧
  builtinDefaultPreset 对照表（连同其「改 core 内置预设必须同步改这里」的维护负担）；生效值路径
  未动（选模式预设=清覆盖=promptFor 回退 core ModeDef 内置默认）；standard 不受影响（内置默认
  本就是 NONE，前后行为一致）；写路径确认：setModeThinkingPresetOverride 空串=物理删 key
  （SettingsStore 631 行），无需改
- 61 轮（12-28，未发版，随 1.1.2 线）：四组改动——①**有头浏览器自动弹出设置项**（headedBrowserAutoShow
  默认关；HeadedBrowserController 注入 SettingsRepository（**在 core.domain 不在 core.data**——
  KSP 构造器注入错包/FQN 两种写法均报 "could not be resolved"，import 正确包名即愈）；operate() 内
  observeSettings().first() 读现值即时生效，`visible = it.visible || autoShow`（已开则保持）；
  **runCatching 包挂起调用会吞 CancellationException（P2-a）→ try/catch 分 catch 重抛**；附件预览
  成功后显式 show()——用户显式点击无视开关）②触感扩面（API「新增配置」HEAVY/模式编辑器页签+下拉
  两模式行+ModeListRow MENU/流程图+☰ MENU）③**对话/智能体页签涟漪裁剪修复**（Surface 的 shape 只裁
  内容绘制，外层 modifier 的 clickable 涟漪不被裁——clip(RoundedCornerShape) 挂 clickable 之前即愈；
  检测用按住 3s 截屏 + 像素 diff 实锤四角零溢出）④统计环：窄屏触区 20→40dp（padding end 56→46 /
  bottom 12→2，中心 (66,22) 不变）、宽屏 36dp 包 24dp（Compose 最小触控放大实测 48dp）；环内命中率
  数字 6sp（cacheHit*100/prompt，与 ContextPanelDialog 同式 floor 口径一致）；无数据（prompt=0）不显示；
  **静态审查 P0：自动弹出开关 UI 行漏渲染**——早前编辑批被「文件未读」拦下后重做漏了 UI 行（参数链在
  而开关行无，发布即假特性），真机双向印证后补行（93234b6）——**教训：编辑失败批的每一项都要逐条重做
  清点，不能只补最后一处**；三路并行检测（静态 11 检查点 + 平板 A~F + 竖屏 A~E）全 PASS，GLM 共
  3 发（2+1）；检测修复：P0 上文 + P2-d 模式下拉整行触感 + P2-e LevelSlider remember(selectedIndex)；
  备案 P2 不阻塞：环触区与输入框右下 ~6dp 窄条重叠/宽屏功能栏行高 +4dp/浮层地址栏标题暗灰低对比；
  坑备案：竖屏模拟器 `input text` 不支持中文（NPE）→ 英文等价指令；`input swipe` 同点坐标=瞬时 tap
  （按住需 1px 偏移）；uiautomator 对 Compose 弹窗内容坐标偏 ~40px

## 发布约定
- 移动端：tag=裸版本号；资产 LLMChat_<版本>_android_release.apk
  + LLMChat_<版本>_source.zip（git archive --prefix=LLMChatMobile-<tag>/，outputs 与指令文件
  untracked 天然不入；screenshots/ 已于 62 轮整包删除）；正式版标题纯版本号不用中文；
  prerelease 标 prerelease 不打 Latest
- **发布线实际轨迹**：snapshot.N → prerelease.N（1~3）→ rc.1 → **1.1.0 正式**。GitHub Release 侧栏
  排序按字母序混杂（p<s、r<s），prerelease.N 插进 snapshot 序列中间的 quirk 用户已接受不强求；
  1.1.0-prerelease.1 的 release/tag 已删（功能并入后续版本）。1.1.0 已接管 Latest 与稳定通道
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
- 45 轮 e2e 实锤（勿重蹈）：**离树 WebView 的 setInitialScale 是绝对替换密度缩放**（不叠乘 DPR）——
  svg_to_png 必须传 100（1 CSS px = 1 物理 px），传 100/DPR 反而把内容缩成 1/DPR；capturePicture
  在 onPageFinished 立即截帧会 6 连 0x0（须等 400ms + 0x0 重试一次）；切软件层后 view.draw 画布
  会触发渲染进程崩溃（黑帧）——capturePicture 路径才稳；svg renderer 偶发崩溃会自愈、产物正确。
- **@HiltWorker 与 @EntryPoint 的聚合在本项目 KSP 链路未生效**（触发时 NoSuchMethodException 落到
  默认反射工厂，e2e 两轮实锤）——Worker 依赖一律走静态桥（`AgentWorkerDeps` + `AgentWorkerDepsRegistrar`
  由 MyApplication @Inject 注册）；AgentRunWorker 构造现为标准 (Context, WorkerParameters) 双保险。
- 定时任务端到端验证只能真等时钟（排 15 分钟档纯等待，装包/杀进程会清 JobScheduler 任务）。
- 46 轮：SSH 密码存储复用通用 `ApiKeyCrypto`（字符串级 Keystore 加解密，enc:v1: 前缀兼容明文），
  SettingsStore 读写时加解密、repository 读出即明文；ssh_hosts_json 已排除备份导出（同 API Key 约定）。
- 模拟器 37.2.13 在 TITAN Xp（Pascal 旧卡）上 gfxstream 启动挂死/崩溃：卡死时日志停在
  "Graphics backend: gfxstream" 三行、或在 "Selecting Vulkan device" 处直接崩（exit 2816）。
  可用启动命令：`emulator -avd llmchat_tablet -gpu swiftshader_indirect -no-snapshot`（软渲染，
  功能 e2e 够用）。三个连环坑：①崩溃会把 AVD config.ini 的 hw.gpu.enabled 改写成 no 形成重试死循环
  （对照 D 盘备份 AVD配置/ 正常值 gpu host 可发现）；②崩报对话框开着时进程不退，锁文件清不掉——
  先 taskkill qemu-system-x86_64/emulator 再删 .android/avd/<avd>.avd/ 下
  hardware-qemu.ini.lock/ multiinstance.lock；③同一台机当天上午 gpu host 还能起、下午挂死，诱因未查明。
- 52 轮（12-21 换机重建实测）：**工作区已迁至 `X:\workspace\workspace1`**（旧 C 盘路径已亡）；换机
  备份全体存活于 **`X:\全部备份\LLMChat备份_20261214\`**（keystore 三件套 / AVD ini / 环境重建清单.md，
  原 D 盘另存 D_2.zip.001~006 分卷）；**新机模拟器必须装 AEHD 提权驱动**（sdkmanager 渠道无此包，
  从 google/android-emulator-hypervisor-driver GitHub release 装，BIOS SVM 需开），启动仍用
  swiftshader_indirect；Java 21 在 `Z:\software\Java`（JAVA_HOME 已配）；手机无线 adb 换机后须
  重新配对（12-21 已配好，`adb connect <ip>:<port>` 直连）；**`X:\workspace\deepseekAPI.txt` 是已删
  旧 key（尾号 9ba6）恒 401，勿再用于 e2e**；换盘后 Gradle 配置缓存残留旧盘符会报 "different
  roots"——`--stop` + 删项目 `.gradle` 即愈；非管理员 shell 里 winget/MSI 静默安装会因 UAC 静默
  失败（EXITCODE≠0 无提示），装前先跟用户说一声点「是」。
- 53 轮补充（12-22 实锤）：**GitHub 解析成 127.0.0.1 的真凶是 Steam++（Watt Toolkit）「GitHub
  加速」的 hosts 残留**——它在 `C:\Windows\System32\drivers\etc\hosts` 写入 249 条
  `127.0.0.1 <域名>`（# Steam++ Start/End 包裹，含 github 全家桶/Steam 社区/imgur 等），工具关闭
  后**不清场**，导致关掉加速器也无法直连。修复 = 提权删该段 + flushdns（hosts 改动需管理员；
  备份 hosts.bak-53 已留）。注意：**hosts 里还有一段 GitHub520 条目（真实 IP 加速，无害可留）**；
  A 盘（A:\Windows\...）是旧系统盘，别把它上面的 hosts 当成现用文件；Vortex 游戏加速器是另一
  回事——它开着时在 127.0.0.1:7897 开 HTTP 代理可给 git/gh 走（gh 需 HTTPS_PROXY），关了就没。
- 52 轮（12-22 实测）：**GitHub 全线被断时的解法**——用户开游戏加速器（Vortex，com.vortex.helper.exe）
  后其 helper 在 `127.0.0.1:7897` 开 HTTP 代理；加速器会把非白名单域 DNS 劫持到 127.0.0.1（直连
  秒拒、curl 显示 dial tcp 127.0.0.1:443）。走法：`git -c http.proxy=http://127.0.0.1:7897 push`；
  gh 系命令要 `export HTTPS_PROXY=http://127.0.0.1:7897`。另：gh 设备码授权的 access token 约
  8 小时过期，凭据助手不自动刷新会让 git push 报 "Invalid username or token"——先
  `gh api user`（走代理）触发自动刷新再推。

## 下一轮计划（用户指定，12-21 规划；1.1.1 状态栏已随 53 轮发布）
- **1.1.2 后续迭代**：有头浏览器 v1 已随 prerelease.1 发布；候选增强：地址栏手动导航输入 / 多标签 /
  「浏览器 · N」计数升级（v1 恒 0/1）/ 有头模式后台运行通知
- **Desktop beta0.2**：对齐移动端 1.1.1（52~57 轮修复与状态栏随线并入）
- **1.2.0**：本地部署 LLM + 本地 TTS——**选型已定（2027-01-01 调研+实测 AAR，带来源）**：
  **LLM=llama.cpp 本体**（GGUF 原生/ARM 深度优化/引擎本体数 MB/全行业最热门，四条件全中）。
  用户否决 LiteRT-LM（**只吃 .litertlm 不支持 GGUF**，官方工具链无 GGUF 直转，社区 gguf-to-litertlm
  需 Python 工具链逐模型转）；集成路线三选一评估：Llamatik（com.llamatik:core Maven Central 2.7.0、
  MIT、263 星活跃【昨日仍有提交】、KMP）**实测 AAR 88MB 全 ABI，arm64 内 libllama_jni.so 未 strip
  39MB**——体积不达标；llama.kt（tensai-app）仅 3 星太小众；**定=官方 examples/llama.android 的
  lib/ 模块嫁接自维护**（gh api 核实：lib=独立 Android library 模块，含 CMakeLists+ai_chat.cpp JNI+
  Kotlin 门面 AiChat/InferenceEngine/GgufMetadataReader【GGUF 元数据可直接从 SAF Uri 读】+ Flow
  流式 + R8 consumer rules + 自动硬件内核选择【ARM SME2→老设备全覆盖，与 Arm 官方团队合作，
  Google Play 的 Arm AI Chat 即基于它】；llama.cpp 以 submodule 锁版本 + NDK 构建，CPU-only 后端
  .so 合计估 ~6-10MB；Cyera 披露的 JNI 边界 10 漏洞=跟进项非阻塞）。
  默认模型档 Qwen3 0.6B~1.7B GGUF（CPU 15~30 tok/s），RAM 门禁复用；MLC/MediaPipe/Piper(GPL)/
  ExecuTorch/ORT 不做。
  **TTS=sherpa-onnx AAR 进 libs**（无 Maven 坐标）+ Kokoro 中文包 int8 ~190MB / vits-zh int8 39.9MB
  用户导入档，系统 TTS 保持默认双轨；Kokoro 质量标杆（103 中文音色）。
  **模型分发=导入制**（SAF 拾取，不做下载管理）——LLM 单文件 GGUF 拷 models/ 自动发现；TTS 多文件
  导入 zip（复用工作区 zip 导入的 Zip Slip 防护）。
  接入面：ChatRepositoryImpl 分流（本地会话不走 HTTP SSE，引擎 Flow 产 ChatEvent，UI 零改动）+
  TTS 多引擎管道加「离线语音包」引擎 + RAM 门禁。
  **体积预估（自维护 CPU-only 路线）**：llama.cpp .so ~5-8MB + JNI ~1MB → APK 2.6→**约 9~11MB**；
  若换 Llamatik 路线 ~28-38MB（不选主因）；全程 abiFilters=arm64-v8a。
  **工期**：TTS 3~4 天 → LLM 2~2.5 周（自维护 JNI 比现成库多 3~5 天，换体积最小化）
- 顺带：exec_termux/exec_ssh 真机实测、看守任务周期化、横屏+键盘低优先、1.1.x 反馈跟踪；
  思考空转的进一步优化候选（思考模型连续无工具轮的更聪明收束）
