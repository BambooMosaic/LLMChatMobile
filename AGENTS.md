# LLMChatMobile 工作约定（跨会话记忆）

## 协作方式（用户明确要求）
- 多用子 Agent：我当核心做方案/整合/决策，写代码和跑验证尽量派子 Agent 处理（省主上下文）。
- **收工/发布时必须同步 README**（用户明确要求）：状态行（当前版本线）、
  开发记录表加当日 Token 消耗行并更新总计、更新日志加新版本小节、
  Roadmap/功能清单随新特性刷新——多处锚点逐一改，改完 grep 验证。
- 能并行的改动同时派多个子 Agent 并行跑：给每个 Agent 划定互不重叠的文件边界，
  前提必须是我核实过的代码事实（子 Agent 没有会话上下文，产出需逐 diff 复核，不当验收依据）。

## 项目事实（防止遗忘已做过的决策）
- 31 轮起 release 构建启用 R8 + 资源收缩（proguard-rules.pro 覆盖 Hilt/Room/序列化实体），
  正式包体积 ~2.1MB 是正常的（1.0.0 = 2.13MB），不要把小体积当构建异常。

## 桌面端（LLMChatDesktop，独立工程复合构建）
- 41 轮实测：本机杀软会对**新构建的未签名 fat jar（50MB 级）在创建后数秒内自动隔离**，
  且 NTFS 目录枚举与真实状态不一致（ls 看得到、stat/opens 打不开，反复横跳）。
  对策：桌面 jar 一律以 zip 包裹交付（jarAll 任务 doLast 直接产 zip 到 build/desktop-release/），
  不要试图抢在杀软扫描窗口前拷贝裸 jar。
- bash 会话 CWD 停在被删除的目录里时，后续会话行为错乱（相对路径失效、
  进程创建报错、文件存在性误报）。长流程结束后必须 cd 回有效目录；
  遇到诡异的 No such file 先用绝对路径核实 CWD 是否有效。
- 41 轮末桌面状态：beta0.1.0 已发布（tag desktop-beta0.1.0，双资产 exe.zip+jar.zip，
  均 prerelease 不打 Latest）；跟随系统主题 = SystemTheme.kt reg query 检测（3s 轮询）；
  桌面无 Agent/无实时毛玻璃；关于页品牌 LLMChatDesktop、仓库仍 LLMChatMobile。
- 移动端 LatestReleaseFetcher 已改为扫描列表过滤 _android_release.apk（41 轮下载分流），
  桌面 DesktopReleaseFetcher 扫描 Desktop+_exe.zip 含 prerelease——两平台下载互不劫持。
- 37 轮起：智能体（Agent）= 第 9 种独立模式（modeId=agent），入口在模式弹窗「对话/智能体」标签；
  工具集 = web_search/web_read/工作区文件五件套；代码执行明确不做；技能按钮仅占位。
- 省 Token 档位 1~4 任意档开启 → 智能体发送被拒（发送时门禁 + 三语横幅）。
- 数据库迁移链当前 v14（37 轮：messages.toolCalls/agentNote），新迁移必须注册 ALL_MIGRATIONS。
## 下一轮计划（用户 12-08 指定）
- **常见供应商的视觉能力**：图片输入扩展到 GLM / 通义千问 / OpenAI 等视觉模型
  （现 Providers.visionModels 仅 deepseek-flash；需按供应商适配图片消息格式与模型清单）
- **常见供应商的联网搜索**：GLM / 通义千问 / OpenAI 等的原生搜索接入
  （现仅 DeepSeek 服务端搜索 + DeepSeek 搜索代理两条路）

- 发布约定：tag=裸版本号；资产 LLMChat_<版本>_android_release.apk + LLMChat_<版本>_source.zip
  （git archive --prefix=LLMChatMobile-<tag>/）；正式版标题纯版本号不用中文；prerelease 标 prerelease。
