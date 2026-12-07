# LLMChatMobile 工作约定（跨会话记忆）

## 协作方式（用户明确要求）
- 多用子 Agent：我当核心做方案/整合/决策，写代码和跑验证尽量派子 Agent 处理（省主上下文）。
- 能并行的改动同时派多个子 Agent 并行跑：给每个 Agent 划定互不重叠的文件边界，
  前提必须是我核实过的代码事实（子 Agent 没有会话上下文，产出需逐 diff 复核，不当验收依据）。

## 项目事实（防止遗忘已做过的决策）
- 31 轮起 release 构建启用 R8 + 资源收缩（proguard-rules.pro 覆盖 Hilt/Room/序列化实体），
  正式包体积 ~2.1MB 是正常的（1.0.0 = 2.13MB），不要把小体积当构建异常。
- 37 轮起：智能体（Agent）= 第 9 种独立模式（modeId=agent），入口在模式弹窗「对话/智能体」标签；
  工具集 = web_search/web_read/工作区文件五件套；代码执行明确不做；技能按钮仅占位。
- 省 Token 档位 1~4 任意档开启 → 智能体发送被拒（发送时门禁 + 三语横幅）。
- 数据库迁移链当前 v14（37 轮：messages.toolCalls/agentNote），新迁移必须注册 ALL_MIGRATIONS。
- 发布约定：tag=裸版本号；资产 LLMChat_<版本>_android_release.apk + LLMChat_<版本>_source.zip
  （git archive --prefix=LLMChatMobile-<tag>/）；正式版标题纯版本号不用中文；prerelease 标 prerelease。
