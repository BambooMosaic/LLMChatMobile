package com.bamboomosaic.llmchat.feature.chat.i18n

import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.staticCompositionLocalOf
import com.bamboomosaic.llmchat.core.domain.AppLanguage

/** 全应用界面文案。切换语言时整体替换。 */
interface AppStrings {
    val appName: String
    val newConversation: String
    val settings: String
    val emptyConversations: String
    val inputPlaceholder: String
    val send: String
    val thinking: String
    val attachFile: String
    val sessionTokens: String
    val tokenSummary: String
    val inputTokens: String
    val outputTokens: String
    val totalTokens: String
    val tokenHitRateLabel: String
    val tokenCardInput: String
    val tokenCardOutput: String
    val thisRoundFormat: String
    val rename: String
    val renameTitle: String
    val cancel: String
    val save: String
    val back: String
    val apiConfig: String
    val appearance: String
    val languageSetting: String
    val provider: String
    val custom: String
    val baseUrl: String
    val apiKey: String
    val model: String
    val modelHint: String
    val systemPrompt: String
    val darkMode: String
    val lightMode: String
    val simplifiedChinese: String
    val traditionalChinese: String
    val english: String
    val requestFailed: String
    val loading: String
    val expandMenu: String
    val otherSettings: String
    val maxContext: String
    val maxOutput: String
    val autoCompress: String
    val copy: String
    val exportCrashLogs: String
    val quote: String
    val copied: String
    val archive: String
    val archivedConversations: String
    val noArchivedConversations: String
    /** 26 轮：设置页【使用教程】入口 / 页面标题。 */
    val tutorialLabel: String

    // ===== 27 轮：提示词模板库 / 流程图 / TTS =====
    /** 模式弹窗里的提示词模板库入口 / 标题。 */
    val promptTemplateLibrary: String
    /** 流程图面板标题。 */
    val flowTitle: String
    /** 流程图空会话占位。 */
    val flowEmpty: String
    /** 流程图非当前版本分支的提示（点按切换）。 */
    val flowTapToSwitch: String
    /** 其他设置：语音朗读（TTS）区块标题 / 开关。 */
    val ttsSection: String
    /** TTS 音色选择标签。 */
    val ttsVoiceLabel: String
    /** 音色：stella。 */
    val ttsVoiceStella: String
    /** 音色：tide。 */
    val ttsVoiceTide: String
    /** TTS 合成失败 toast。 */
    val ttsFailed: String
    /** 自动朗读开关。 */
    val ttsAutoRead: String
    /** TTS 计费提示。 */
    val ttsCostHint: String
    /** 29 轮：多引擎 TTS——引擎选择标签与三家引擎名。 */
    val ttsEngineLabel: String
    val ttsEngineDeepseek: String
    val ttsEngineQwen: String
    val ttsEngineGlm: String
    /** 29 轮：千问 / GLM 引擎的 key 来源与字数上限提示。 */
    val ttsHintQwen: String
    val ttsHintGlm: String
    /** 长按菜单：朗读回复。 */
    val ttsMenuSpeak: String
    /** 长按菜单：停止朗读。 */
    val ttsMenuStop: String
    /** 28 轮：网络重试次数标签 / 提示。 */
    val netRetryLabel: String
    val netRetryHint: String
    /** 29 轮：一键导出 / 导入全部数据。 */
    val exportAllData: String
    val importAllData: String
    val backupHint: String
    val importConfirmTitle: String
    val importConfirmBody: String
    val importConfirmConfirm: String
    val importRestartTitle: String
    val importRestartBody: String
    val importRestartButton: String
    /** 28 轮：网络重试横幅文案（%1$d=本次第几次，%2$d=上限）。 */
    val netRetryBannerFormat: String
    val restore: String
    val delete: String
    val deleteConfirmTitle: String
    val addConfig: String
    val edit: String
    val setDefault: String
    val defaultLabel: String
    val noConfig: String
    val editConfig: String
    val configName: String
    val supportReasoning: String
    val about: String
    val versionLabel: String
    val developer: String
    val githubRepo: String
    val iKnow: String
    val testNotice: String
    val regenerate: String
    val agentRegenConfirmTitle: String
    val agentRegenConfirmBody: String
    val editPrompt: String
    val editPromptHint: String
    val export: String
    val exportMarkdown: String
    val exportPlainText: String
    val exportSuccess: String
    val followSystem: String
    val visionUnsupported: String
    val upload: String
    val uploadImage: String
    /** 29 轮：单条消息图片数超出上限的提示。 */
    val imageLimitHint: String
    val last1Day: String
    val last7Days: String
    val welcomeTitle: String
    val welcomeSubtitle: String
    val next: String
    val skip: String
    val configApiTitle: String
    val apiGuideText: String
    val goDeepSeek: String
    val gotApiKey: String
    val useOtherProvider: String
    val verifyConfig: String
    val configSuccess: String
    val configFail: String
    val quickGuideTitle: String
    val guideMarkdown: String
    val allDone: String
    val backToGuide: String
    val skipHint: String
    val searchWeb: String
    val searching: String
    val searchDone: String
    val configCustomModel: String
    val priceCheap: String
    val priceMedium: String
    val priceHigh: String
    val priceVeryHigh: String
    val searchedPagesFormat: String
    val defaultModeLabel: String
    val defaultModeOff: String
    /** 35 轮：关闭档副标题（原硬编码简中）。 */
    val defaultModeOffHint: String
    /** 35 轮：API 配置无名时的回退名（原硬编码简中）。 */
    val unnamedConfig: String
    /** 36 轮：RC 门禁补的三语键（原硬编码简中）。 */
    val crashExported: String
    val crashExportFailed: String
    val writeFileFailed: String
    val backupExported: String
    val backupExportFailed: String
    val backupImportReadFailed: String
    val backupImportFailed: String
    val backgroundSaveFailed: String
    val cdConversationList: String
    val cdCloseSearch: String
    val cdSend: String
    val cdStopGenerate: String
    val advancedOptions: String
    val newConversationTitle: String
    val createConversation: String
    val modeUserPromptLabel: String
    val customTemperature: String
    val customTopP: String
    val modeLocked: String
    val promptTruncated: String
    val modeLabel: String
    val modeSelectTitle: String
    val searchShort: String
    val thinkingShort: String
    val errGuideAuth: String
    val errGuideBalance: String
    val errGuideRateLimit: String
    val errGuideTimeout: String
    val errGuideNetwork: String
    val errGuideUnknown: String
    val roleplayParenLabel: String
    /** 18 轮：灰色模式只读预览弹窗标题。 */
    val modePreviewTitle: String
    /** 18 轮：只读预览——用户层提示词小节标题。 */
    val modePreviewUserLayer: String
    /** 18 轮：只读预览——角色卡小节标题。 */
    val modePreviewRoleCard: String
    /** 18 轮：只读预览——复制按钮。 */
    val modePreviewCopy: String
    /** 18 轮：只读预览——复制成功反馈。 */
    val modePreviewCopied: String
    /** 19 轮：其他设置——联网搜索开关标题。 */
    val searchSettingLabel: String
    /** 19 轮：其他设置——联网搜索副标题。 */
    val searchProxyHint: String
    /** 19 轮：其他设置——用户称呼输入框标签。 */
    val userNicknameLabel: String
    /** 19 轮：模式编辑——导出按钮。 */
    val modeExport: String
    /** 19 轮：模式编辑——导入按钮。 */
    val modeImport: String
    /** 19 轮：模式编辑——导入失败提示。 */
    val modeImportFailed: String
    /** 20 轮：关于页——下载最新安装包按钮。 */
    val aboutDownload: String
    /** 20 轮：设置页——偏好设置菜单标题。 */
    val preferencesSetting: String
    /** 21 轮：省 Token——终极档标签。 */
    val tokenSavingUltimate: String
    /** 21 轮：省 Token——终极档警示说明。 */
    val tokenSavingUltimateWarning: String
    /** 21 轮：统计页——缓存命中标签。 */
    val tokenCacheHit: String
    /** 21 轮：外观——配色预设标题。 */
    val colorPresetLabel: String
    /** 21 轮：外观——预设名（默认/蓝调/绿调/暖调）。 */
    /** 22 轮：会话导出 JSON 选项。 */
    val exportJson: String
    /** 22 轮：配色预设两组 12 套（浅色/深色组，选预设即定明暗）。 */
    val presetLightGroup: String
    val presetDarkGroup: String
    val presetLightDefault: String
    val presetLightBlue: String
    val presetLightGreen: String
    val presetLightYellow: String
    val presetLightGray: String
    val presetLightPink: String
    val presetDarkDefault: String
    val presetDarkBlue: String
    val presetDarkGreen: String
    val presetDarkBrown: String
    val presetDarkBlack: String
    val presetDarkRed: String
    /** 21 轮：外观——聊天背景图。 */
    val backgroundLabel: String
    /** 21 轮：外观——选择图片按钮。 */
    val pickImage: String
    /** 21 轮：外观——清除背景按钮。 */
    val clearImage: String
    /** 21 轮：上下文统计面板标题。 */
    val contextStatsTitle: String
    /** 21 轮：上下文面板——容量标签。 */
    val contextCapacity: String
    /** 21 轮：上下文面板——已使用标签。 */
    val contextUsed: String
    /** 21 轮：上下文面板——分项：消息。 */
    val segMessages: String
    /** 21 轮：上下文面板——分项：深度思考。 */
    val segReasoning: String
    /** 21 轮：上下文面板——分项：联网搜索。 */
    val segSearch: String
    /** 21 轮：上下文面板——分项：系统提示词。 */
    val segSystem: String
    /** 21 轮：上下文面板——手动压缩按钮。 */
    val manualCompressButton: String
    val tokenSavingLabel: String
    val tokenSavingOff: String
    val tokenSavingOffHint: String
    val tokenSavingQuality: String
    val tokenSavingQualityHint: String
    val tokenSavingMedium: String
    val tokenSavingMediumHint: String
    val tokenSavingMax: String
    val tokenSavingMaxHint: String
    val creditsButton: String
    val creditsTitle: String
    val creditsDev: String
    val creditsPlan: String
    val creditsMainCode: String
    val creditsImpl: String
    val creditsUiDesign: String
    val creditsMentor: String
    val creditsGithub: String
    /** 60 轮：按钮点击震动反馈（偏好设置页开关行）。 */
    val hapticFeedbackLabel: String
    val contextInjectionLabel: String
    val contextInjectionHint: String
    val regionLabel: String
    val regionPlaceholder: String
    /** 23 轮：金额折算（Token 统计页）。 */
    val costThisLabel: String
    val costTotalLabel: String
    /** 23 轮：会话内搜索。 */
    val searchInConversation: String
    val searchHint: String
    val searchEmpty: String
    /** 23 轮：手动压缩预览确认。 */
    val compressPreviewBodyFormat: String
    val compressConfirmBtn: String
    /** 23 轮：跟随系统主题开关说明。 */
    val followSystemHint: String
    val compressLimitLabel: String
    val compressLimitHint: String
    /** 24 轮：置顶与分组。 */
    val pinned: String
    val unpinned: String
    val sectionPinned: String
    val sectionAll: String
    val sectionToday: String
    val section7Days: String
    val section30Days: String
    val sectionEarlier: String
    /** 25 轮：玻璃材质三档滑块（外观设置）。 */
    val glassLabel: String
    val glassLevelOff: String
    val glassLevelTranslucent: String
    val glassLevelFrosted: String
    val glassHint: String

    // ===== 37 轮：Agent 试点（工具调用卡片 / 设置项 / 提示）=====
    /** 智能体按钮 / 模式名（输入栏与标签）。 */
    val agentShort: String
    /** 设置页「偏好设置」Agent 区块。 */
    val agentSectionTitle: String
    val agentEnableLabel: String
    val agentEnableHint: String
    /** 58 轮：有头浏览器开关标签（browser_read 路由到可见 WebView）。 */
    val headedBrowserEnableLabel: String
    /** 61 轮：有头浏览器自动弹出开关（默认关——经「浏览器」chip 手动调出）。 */
    val headedBrowserAutoShowLabel: String
    /** 58 轮：有头浏览器开关说明。 */
    val headedBrowserEnableHint: String
    val agentMaxIterationsLabel: String
    val agentMaxIterationsHint: String
    /** 工具卡片运行态：第 N 轮。 */
    fun agentRoundLabel(round: Int): String
    /** 工具卡片运行态文案（与卡片标题的工具名组合，如「正在调用 web_search…」）。 */
    val agentToolRunning: String
    val agentToolSuccess: String
    val agentToolFailed: String
    /** 工具卡片展开区：参数 / 结果 / 未执行占位。 */
    val agentToolArgs: String
    val agentToolResult: String
    val agentToolNoResult: String
    /** 手动停止后的运行说明（挂在消息上的 agentNote）。 */
    val agentStoppedNote: String
    /** 省钱档位下 Agent 不可用提示。 */
    val agentTierDisabledHint: String
    /** 模型不支持工具调用的降级提示（后接原始错误）。 */
    val agentUnsupportedHint: String
    /** 设置总开关关闭时，智能体模式发送被拒的提示。 */
    val agentDisabledHint: String
    // ===== 62 轮：本地 LLM =====
    /** Agent 模式 + 本地模型生效时发送被拒的降级提示（本地不支持工具调用）。 */
    val agentLocalModelHint: String
    /** 本地模型页标题 / 菜单行。 */
    val localModelTitle: String
    /** 本地模型分流开关行。 */
    val localLlmEnableSwitch: String
    val localLlmEnableHint: String
    val localImportButton: String
    /** 支持格式与体积说明（空状态）。 */
    val localImportHint: String
    val localImporting: String
    val localImportDone: (String) -> String
    val localCancelImport: String
    val localModelListTitle: String
    val localNoModels: String
    val localModelCurrent: String
    val localModelSelect: String
    val localModelLoad: String
    val localModelUnload: String
    val localModelDelete: String
    val localEngineStateIdle: String
    val localEngineStateReady: String
    val localEngineStateLoading: String
    val localEngineStateGenerating: String
    val localEngineStateError: String
    val localModelFileMissing: String
    /** 元数据行标签。 */
    val localMetaArch: String
    val localMetaQuant: String
    val localMetaCtx: String
    val localMetaSize: String
    val localMetaTemplate: String
    val localMetaImportedAt: String
    /** 上下文长度设置。 */
    val localCtxSizeTitle: String
    /** 设备状态卡。 */
    val localDeviceInfoTitle: String
    /** 预估内存占用（参数为格式化后的字节串）。 */
    val localEstRam: (String) -> String
    // ===== 64 轮：模型编辑对话框（改名/上下文/线程）+ SoC 设备行 =====
    /** 模型行「编辑」入口与对话框标题。 */
    val localModelEdit: String
    val localModelEditTitle: String
    /** 编辑字段：显示名 / 上下文长度（复用 localCtxSizeTitle）/ 线程数。 */
    val localModelEditName: String
    val localModelEditThreads: String
    /** 字段提示（留空语义）与校验错误。 */
    val localModelEditCtxHint: String
    val localModelEditThreadsHint: String
    val localModelEditCtxInvalid: String
    val localModelEditThreadsInvalid: (Int) -> String
    /** 已加载模型改参数后的 Toast（重新加载生效）。 */
    val localModelReloadNeeded: String
    // ===== 64 轮补：高级 JSON 参数编辑器 =====
    /** 编辑对话框「高级 JSON 参数」入口 + 编辑器标题。 */
    val localAdvancedJson: String
    /** JSON 配置状态标识（入口行）。 */
    val localAdvancedJsonConfigured: String
    val localAdvancedJsonNotConfigured: String
    /** 校验失败前缀（后接校验器英文技术细节）。 */
    val localAdvancedJsonErrorPrefix: String
    /** 「恢复默认（清空）」按钮。 */
    val localAdvancedJsonRestore: String
    /** 设备状态卡 SoC 取不到时的占位。 */
    val localSocUnknown: String
    /** Agent 降级固定说明（模型管理页底部）。 */
    val localAgentNote: String
    val localDeleteConfirm: (String) -> String
    val localChatTemplateBuiltin: String
    val localChatTemplateNone: String
    // ===== 63 轮：模型菜单本地分区 + 抽屉入口 + 按需装载提示 =====
    /** 模型菜单「本地」分区标题。 */
    val localMenuSection: String
    /** 本地分区空时的导入提示（入口 = 抽屉「本地模型」页）。 */
    val localMenuEmptyHint: String
    /** 发送时按需自动加载本地模型的提示（Toast）。 */
    val localAutoLoadToast: String
    /** 本地引擎错误文案（后端原始错误拼在冒号后）。 */
    val localErrLoadFailed: String
    val localErrUnsupportedArch: String
    val localErrContextOverflow: String
    val localErrOutOfMemory: String
    val localErrFileMissing: String
    val localErrCancelled: String
    val localErrUnknown: String
    // ===== 41 轮：智能体步骤时间线 =====
    /** 时间线折叠头：已执行 N 步。 */
    fun agentStepsHeader(count: Int): String
    /**
     * 52 轮：时间线折叠头运行计时（仅在流式期间显示，追加在折叠头同一行）。
     * seconds < 60 显示秒；≥ 60 转为「分 + 秒」组合。例：45 →「已工作 45 秒」，95 →「已工作 1 分 35 秒」。
     */
    fun agentStepsElapsed(seconds: Int): String
    /** 时间线单步标签。 */
    val agentStepThinking: String
    val agentStepReport: String
    // ===== 53 轮：智能体运行状态栏 =====
    /** 状态栏计划进度：处理中 done/total（绿点运行中且有计划）。 */
    fun statusBarProcessing(done: Int, total: Int): String
    /** 状态栏计划进度：已完成 done/total（灰点历史摘要）。 */
    fun statusBarDone(done: Int, total: Int): String
    /** 状态栏计划进度：已中断 done/total（红点失败且有计划）。 */
    fun statusBarInterrupted(done: Int, total: Int): String
    /** 状态栏无计划时的运行中文案。 */
    val statusBarRunning: String
    /** 状态栏无计划时的中断文案。 */
    val statusBarInterruptedPlain: String
    /** 状态栏文件变更摘要：count 个文件变更 +added −removed（−为 U+2212，UI 按该 token 定位染色）。 */
    fun statusBarFilesChanged(count: Int, added: Int, removed: Int): String
    /** 状态栏 ask_user 挂起等待回答。 */
    val statusBarWaitingAnswer: String
    /** 54 轮：状态栏展开面板标题。 */
    val statusBarPlanTitle: String
    /** 54/55 轮：状态栏文件面板标题。 */
    val statusBarFilesTitle: String
    // ===== 55 轮：智能体最终输出附件卡片（消息底部文件卡片 + 应用内查看器 + 外部打开）=====
    /** 附件类型标签：图片类文件。 */
    val agentAttachmentTypeImage: String
    /** 附件类型标签：代码/文本等其他文件。 */
    val agentAttachmentTypeCode: String
    /** 附件菜单：查看图片（应用内 Dialog）。 */
    val agentAttachmentViewImage: String
    /** 附件菜单：查看代码/文本（应用内滚动预览）。 */
    val agentAttachmentViewCode: String
    /** 附件菜单：使用外部打开（拷贝 cacheDir/shared 后 FileProvider + ACTION_VIEW）。 */
    val agentAttachmentOpenExternal: String
    /** 56 轮：附件卡打开菜单按钮（「打开 ⌄」）。 */
    val agentAttachmentOpen: String
    /** 附件代码预览截断提示：文件较大，仅显示前 limit 字符（55 轮修复改单参数，有界读取拿不到完整字符数）。 */
    fun agentAttachmentTruncated(limit: Int): String
    /** 附件图片解码失败 / 文本读取失败的通用错误文案。 */
    val agentAttachmentLoadFailed: String
    /** 附件外部打开：文件超 50MB 拒绝拷贝。 */
    val agentAttachmentTooLarge: String
    /** 附件外部打开：拷贝/拉起外部应用失败（IO/Security/无处理应用）。 */
    val agentAttachmentOpenFailed: String
    /** 附件操作：工作区相对路径解析失败（文件不存在/已删除/路径非法）。 */
    val agentAttachmentNotFound: String
    // ===== 58 轮：有头浏览器（状态栏浏览器 chip + 全屏浮层 + 附件试运行）=====
    /** 状态栏浏览器 chip：浏览器 · N（N = 活跃有头浏览器数，v1 恒 0/1）。 */
    fun browserChipActive(count: Int): String
    /** 有头浏览器浮层顶栏标题（页面标题为空时兜底显示）。 */
    val browserToolbarTitle: String
    /** 有头浏览器浮层「收回」按钮（浮层缩回 chip，WebView 会话保留）。 */
    val browserHide: String
    /** 附件菜单：在浏览器中打开（网页类附件 LoadHtml 到有头浏览器试运行）。 */
    val attachmentOpenInBrowser: String
    /** 有头浏览器装载失败的横幅主文案（详情由控制器透出）。 */
    val browserLoadFailed: String
    /** 附件试运行：文件超 1MB 拒绝装载。 */
    val browserFileTooLarge: String
    // ===== 37 轮：模式弹窗双标签 + 智能体面板 / 工作区 =====
    /** 模式弹窗顶部标签。 */
    val agentTabChat: String
    val agentTabAgent: String
    /** 智能体面板说明文案。 */
    val agentModeHint: String
    /** 输入栏技能按钮（未选非默认技能时显示）。 */
    val agentSkillLabel: String
    // ===== 40 轮：技能多选（超级菜单二级列表）=====
    /** 多选摘要占位：未启用任何技能。 */
    val agentSkillNone: String
    /** 二级列表底部「清空选择」按钮。 */
    val agentSkillClear: String
    /** 多选超 1 项时的计数后缀（如「等 3 项」）。 */
    fun agentSkillMore(count: Int): String
    /** 43 轮：导入通用 Skill（SKILL.md）——弹窗底部导入按钮 / 成败与删除回执 / 条目删除按钮。 */
    val skillImportButton: String
    val skillImported: String
    val skillImportFailed: String
    val skillDeleted: String
    val skillDelete: String
    /** 工作区：按钮 / 选择弹窗标题 / 新建 / 空列表占位。 */
    val agentWorkspaceLabel: String
    val agentWorkspacePickerTitle: String
    val agentWorkspaceNew: String
    val agentWorkspaceNone: String
    /** 智能体提问（Ask）卡片：任务中途向用户提问。 */
    val agentAskCardTitle: String
    val agentAskSubmit: String
    val agentAskInputHint: String
    val agentAskAnswered: String
    val agentAskWaiting: String
    /** 定时智能体任务：排定一次性后台执行，到点触发并通知。 */
    val scheduleTaskTitle: String
    val scheduleTaskEntry: String
    val scheduleTaskEntryHint: String
    val scheduleTaskPromptLabel: String
    val scheduleTaskTimeLabel: String
    val scheduleDelay15m: String
    val scheduleDelay1h: String
    val scheduleDelayTomorrow8: String
    /** 自定义延迟分钟数（如「45 分钟后」）。 */
    val scheduleDelayCustomMin: (Int) -> String
    /** 排定成功回执（t 为已格式化的执行时间）。 */
    val scheduleTaskDone: (String) -> String
    val scheduleTaskFailed: String
    val scheduleTaskNotifyDone: String
    val scheduleTaskNotifyFail: String

    // ===== 40 轮：工作区存储位置设置（偏好设置 Agent 区块）=====
    /** 「工作区存储位置」行标签。 */
    val workspaceLocationLabel: String
    /** 两档胶囊选项。 */
    val workspaceLocPrivate: String
    val workspaceLocPublic: String
    /** 各档下方小字提示。 */
    val workspaceLocPrivateHint: String
    val workspaceLocPublicHint: String
    /** public 档授权状态。 */
    val workspacePublicPermGranted: String
    val workspacePublicPermMissing: String
    /** 未授权点击 public 档时的 toast 提示。 */
    val workspacePublicPermNeeded: String
    /** 导出当前工作区（SAF zip）按钮与回执。 */
    val workspaceExportCurrent: String
    val workspaceExportDone: String
    val workspaceExportFailed: String
    /** 工作区管理（预览/克隆/导入/导出/删除）。 */
    val workspaceManageTitle: String
    val workspaceManageEntryHint: String
    val workspaceImportButton: String
    val workspaceEmptyList: String
    val workspaceCurrentBadge: String
    val workspacePreviewFiles: String
    val workspaceCloneAction: String
    val workspaceExportAction: String
    val workspaceDeleteAction: String
    val workspaceCloneDialogTitle: String
    val workspaceCloneNameLabel: String
    val workspaceDeleteConfirmTitle: String
    val workspaceDeleteConfirmBody: (String, Int) -> String
    val workspaceClonedDone: (String) -> String
    val workspaceDeletedDone: (String) -> String
    val workspaceImportDone: (String, Int) -> String
    val workspaceImportFailed: String
    val workspaceFilesEmpty: String
    val workspaceFileBinaryHint: String
    val workspaceFileTruncatedHint: String
    val workspaceFileCopied: String
    val workspaceSummaryMeta: (Int, String) -> String

    // ===== 45 轮：执行环境（Termux 开通 + SSH 主机管理）=====
    /** 设置入口（偏好设置内）。 */
    val execEnvTitle: String
    val execEnvEntryHint: String
    /** Termux 区块。 */
    val termuxSectionTitle: String
    val termuxStatusInstalled: String
    val termuxStatusMissing: String
    val termuxOpenApp: String
    val termuxSetupSteps: String
    val termuxSendTest: String
    /** SSH 主机区块。 */
    val sshSectionTitle: String
    val sshAddHost: String
    val sshEmptyList: String
    val sshAliasLabel: String
    val sshHostLabel: String
    val sshPortLabel: String
    val sshUserLabel: String
    val sshPasswordLabel: String
    val sshTestConnection: String
    val sshDefaultBadge: String
    val sshTestOk: String
    val sshTestFailed: String
    /** 保存 SSH 主机回执。 */
    val sshHostSaved: (String) -> String
    /** 50 轮：SSH 别名重复校验提示（保存弹窗红字 / VM 兜底拒绝保存回执共用）。 */
    val sshAliasDuplicate: String

    // ===== 47 轮：智能体设置独立页 + 智能体模式选择器 =====
    /** 设置主页「智能体设置」入口 / AGENT 页标题。 */
    val agentSettingsTitle: String
    /** 智能体面板模式选择行标签。 */
    val agentModeLabel: String
    /** 智能体设置页「模式管理」区块标题与说明。 */
    val agentModeManageTitle: String
    val agentModeManageHint: String
    /** 智能体已开始对话后模式选择行锁定提示。 */
    val agentModeLockedHint: String
    /** 删除自定义模式回执 toast。 */
    val userAgentModeDeleted: String

    // ===== 56 轮：思考强度 / 思考预设 =====
    /** 模型菜单底部「思考强度」子菜单入口（后缀拼当前档位值）。 */
    val agentThinkingEffortMenu: String
    /** 思考强度五档：跟随默认（null）/ 关闭 / 低 / 中 / 高。 */
    val effortDefault: String
    val effortOff: String
    val effortLow: String
    val effortMedium: String
    val effortHigh: String
    /** 模式编辑器智能体面板「思考预设」下拉行标签。 */
    val modeThinkingPresetLabel: String
    /** 四个预设名：跟随默认（"" 不注入）/ 简短直接 / 标准平衡 / 深度规划（id 映射见 ThinkingPresets）。 */
    val presetFollowDefault: String
    val presetShortDirect: String
    val presetStandard: String
    val presetDeepPlan: String
    /** 57 轮：模式专属预设触发行前缀（「专属 · 」+ 摘要）。 */
    val presetPrivatePrefix: String
    /** 内置模式预设由模式定义（不可改）提示。 */
    val modePresetBuiltinHint: String

    // ===== 48 轮：技能管理 / 模式管理三级页（智能体设置内，删除 + 导出）=====
    /** 「技能管理」入口与三级页标题。 */
    val skillManageTitle: String
    /** 智能体设置页技能管理入口说明。 */
    val skillManageEntryHint: String
    /** 技能管理页空态（管理页只列自建/导入技能，内置技能不进此列表）。 */
    val skillManageEmpty: String
    /** 智能体设置页模式管理入口说明。 */
    val modeManageEntryHint: String
    /** 模式管理页空态。 */
    val modeManageEmpty: String
    /** 技能/模式导出成功回执（SAF 写入完成）。 */
    val skillExported: (String) -> String
    val modeExported: (String) -> String
    /** 导出失败回执前缀。 */
    val exportFailed: String
    /** 技能/模式管理删除二次确认正文（条目名插值）。 */
    val deleteEntryConfirm: (String) -> String

    fun thisRound(prompt: Long, completion: Long, total: Long): String =
        String.format(thisRoundFormat, total, prompt, completion)

    fun sessionTokensText(total: Long): String = "$sessionTokens: $total"

    fun netRetryBanner(attempt: Int, max: Int): String =
        String.format(netRetryBannerFormat, attempt, max)

    fun searchedPages(n: Int): String = String.format(searchedPagesFormat, n)

    /** 23 轮：金额折算摘要行（金额已含货币符号）。 */
    fun costSummary(formattedThis: String, formattedTotal: String): String =
        "$costThisLabel $formattedThis / $costTotalLabel $formattedTotal"

    /** 23 轮：压缩预览正文。 */
    fun compressPreviewBody(toCompress: Int, summaryLimit: Int): String =
        String.format(compressPreviewBodyFormat, toCompress, summaryLimit)
}

private val ZhCN = object : AppStrings {
    override val appName = "LLMChatMobile"
    override val newConversation = "开启新对话"
    override val settings = "设置"
    override val emptyConversations = "暂无对话记录"
    override val inputPlaceholder = "给 AI 发送消息"
    override val send = "发送"
    override val thinking = "深度思考"
    override val attachFile = "上传文件"
    override val sessionTokens = "Token"
    override val tokenSummary = "Token 统计"
    override val inputTokens = "输入 Token"
    override val outputTokens = "输出 Token"
    override val totalTokens = "总消耗"
    override val tokenHitRateLabel = "缓存命中率"
    override val tokenCardInput = "输入"
    override val tokenCardOutput = "输出"
    override val thisRoundFormat = "本轮消耗：%1\$d Token（输入 %2\$d + 输出 %3\$d）"
    override val rename = "重命名"
    override val renameTitle = "重命名对话"
    override val cancel = "取消"
    override val save = "保存"
    override val back = "返回"
    override val apiConfig = "API 配置"
    override val appearance = "外观设置"
    override val languageSetting = "语言设置"
    override val provider = "供应商"
    override val custom = "自定义"
    override val baseUrl = "Base URL"
    override val apiKey = "API Key"
    override val model = "模型"
    override val modelHint = "模型名"
    override val systemPrompt = "系统提示词"
    override val darkMode = "深色模式"
    override val lightMode = "浅色模式"
    override val simplifiedChinese = "简体中文"
    override val traditionalChinese = "繁體中文"
    override val english = "English (US)"
    override val requestFailed = "请求失败"
    override val loading = "加载中"
    override val expandMenu = "打开菜单"
    override val otherSettings = "其他设置"
    override val maxContext = "最大上下文 Token"
    override val maxOutput = "最大输出 Token"
    override val autoCompress = "自动压缩上下文"
    override val copy = "复制"
    override val exportCrashLogs = "导出崩溃日志"
    override val quote = "引用"
    override val copied = "已复制"
    override val archive = "归档"
    override val archivedConversations = "恢复对话"
    override val noArchivedConversations = "暂无归档对话"
    override val tutorialLabel = "使用教程"
    override val promptTemplateLibrary = "提示词模板库"
    override val flowTitle = "会话流程图"
    override val flowEmpty = "还没有消息，发送第一条后这里会显示对话流程。"
    override val flowTapToSwitch = "点击切换到这版"
    override val ttsSection = "语音朗读"
    override val ttsVoiceLabel = "音色"
    override val ttsVoiceStella = "海星（女声）"
    override val ttsVoiceTide = "暗潮（男声）"
    override val ttsFailed = "语音合成失败，请稍后再试"
    override val ttsAutoRead = "自动朗读新回复"
    override val ttsCostHint = "自动朗读价格非常昂贵，余额消耗速度极快，谨慎开启"
    override val ttsEngineLabel = "朗读引擎"
    override val ttsEngineDeepseek = "DeepSeek"
    override val ttsEngineQwen = "通义千问"
    override val ttsEngineGlm = "智谱 GLM"
    override val ttsHintQwen = "千问朗读自动使用「通义千问」配置的 API Key，单次最长 600 字"
    override val ttsHintGlm = "GLM 朗读自动使用「智谱 GLM」配置的 API Key，单次最长 1024 字"
    override val ttsMenuSpeak = "朗读这条回复"
    override val ttsMenuStop = "停止朗读"
    override val netRetryLabel = "网络重试次数（0~5，0=不重试）"
    override val netRetryHint = "网络波动或限流时自动重试，次数可调；超过上限后正常报错"
    override val exportAllData = "导出全部数据"
    override val importAllData = "导入全部数据"
    override val backupHint = "备份包含全部设置、API 配置、会话与消息、token 统计；API Key 不会导出，导入后需重新填写"
    override val importConfirmTitle = "确认导入？"
    override val importConfirmBody = "导入将清空并替换现有全部数据（会话、配置、设置），且无法撤销。建议先导出当前数据留底。"
    override val importConfirmConfirm = "导入并替换"
    override val importRestartTitle = "导入完成"
    override val importRestartBody = "数据已恢复。重启应用后生效。"
    override val importRestartButton = "立即重启"
    override val netRetryBannerFormat = "网络异常，正在重试（第 %1\$d 次 / 最多 %2\$d 次）…"
    override val restore = "恢复"
    override val delete = "删除"
    override val deleteConfirmTitle = "确认永久删除？"
    override val addConfig = "新增配置"
    override val edit = "编辑"
    override val setDefault = "设为默认"
    override val defaultLabel = "默认"
    override val noConfig = "暂无配置"
    override val editConfig = "编辑配置"
    override val configName = "配置名称"
    override val supportReasoning = "支持深度思考"
    override val about = "关于"
    override val versionLabel = "版本"
    override val developer = "开发者"
    override val githubRepo = "GitHub 仓库"
    override val iKnow = "我已知晓"
    override val testNotice = "感谢所有用户的反馈与支持。最新版本与源码见 GitHub 仓库。"
    override val regenerate = "重新生成"
    override val agentRegenConfirmTitle = "重新运行智能体任务"
    override val agentRegenConfirmBody = "重新生成会从头再跑一遍整个智能体任务（多轮模型调用与工具执行），消耗较多 Token 与时间。确定继续吗？"
    override val editPrompt = "编辑提示词"
    override val editPromptHint = "留空则使用全局默认提示词"
    override val export = "导出对话"
    override val exportMarkdown = "Markdown 格式"
    override val exportPlainText = "纯文本格式"
    override val exportSuccess = "已导出到"
    override val followSystem = "跟随系统"
    override val visionUnsupported = "当前模型不支持图片输入"
    override val upload = "上传"
    override val uploadImage = "上传图片"
    override val imageLimitHint = "一条消息最多 4 张图片"
    override val last1Day = "近 1 天"
    override val last7Days = "近 7 天"
    override val welcomeTitle = "欢迎使用 LLMChatMobile"
    override val welcomeSubtitle = "轻量原生的多模型 AI 聊天客户端"
    override val next = "下一步"
    override val skip = "跳过"
    override val configApiTitle = "配置你的 AI 服务"
    override val apiGuideText = "1. 打开 DeepSeek 开放平台 platform.deepseek.com 注册账号\n2. 登录后在「API Keys」页面点击创建密钥\n3. 复制生成的 API Key（形如 sk-xxxx），妥善保存\n4. 点击下方「已获取 API Key」填入即可开始使用"
    override val goDeepSeek = "前往 DeepSeek 开放平台"
    override val gotApiKey = "已获取 API Key"
    override val useOtherProvider = "使用其他供应商 API"
    override val verifyConfig = "验证配置"
    override val configSuccess = "配置成功"
    override val configFail = "验证失败，请检查 API Key、网络或余额"
    override val quickGuideTitle = "快速上手指南"
    override val guideMarkdown = "## 模式选择\n新建对话时可选择 8 种模式：聊天、工作、代码开发、角色扮演（支持角色卡快捷表单）、创意写作、自定义、DS 网页版与 Legacy。每个模式绑定不同的回复风格与参数；发送第一条消息后模式锁定，可在回复下方切换多版本。\n\n## 基础对话\n在底部输入框输入内容，点击右侧箭头发送，回复逐字流式显示。生成中可再次点击按钮停止。长按任意消息可复制全文；长按自己发送的消息可编辑后重发。\n\n## 联网搜索与深度思考\n输入栏右侧「搜索」「思考」开关：搜索让回答引用最新网页信息（显示已搜索网页数）；思考展示推理过程（半透明小字，可折叠）。\n\n## 多模态上传\n点输入栏 📎 按钮可附加图片，支持视觉模型识别图片内容。\n\n## 多版本回复\n「重新生成」不再覆盖旧回答：同一提问的多版回答全部保留，回复下方 ‹ 2/3 › 可切换版本，每个版本独立统计 Token 消耗。长按自己的消息可编辑重发，产生新一轮对话。\n\n## 模型与 API\n点击输入栏左侧模型名快速切换已保存的 API 配置；设置 → API 配置可添加多套配置（供应商/地址/密钥/模型），高级选项可单独限制上下文与输出长度。\n\n## Token 统计\n侧边栏底部「Token 统计」查看累计消耗、按日趋势与模型分布。\n\n## 会话管理\n左上角菜单展开会话列表：长按会话可重命名、归档、导出 Markdown 或永久删除；设置里可恢复已归档会话。"
    override val allDone = "完成！"
    override val backToGuide = "返回指引"
    override val skipHint = "跳过后仍可在设置中配置 API"
    override val searchWeb = "联网搜索"
    override val searching = "正在联网搜索..."
    override val searchDone = "已联网搜索"
    override val configCustomModel = "配置自定义模型"
    override val priceCheap = "便宜"
    override val priceMedium = "中等"
    override val priceHigh = "昂贵"
    override val priceVeryHigh = "非常昂贵"
    override val searchedPagesFormat = "已搜索 %d 个网页"
    override val defaultModeLabel = "新对话默认模式"
    override val defaultModeOff = "禁用（新建时手动选择）"
    override val defaultModeOffHint = "新建时手动选择模式"
    override val unnamedConfig = "未命名"
    override val crashExported = "崩溃日志已导出"
    override val crashExportFailed = "崩溃日志导出失败"
    override val writeFileFailed = "无法写入所选文件"
    override val backupExported = "备份已导出"
    override val backupExportFailed = "导出失败："
    override val backupImportReadFailed = "无法读取所选文件"
    override val backupImportFailed = "导入失败："
    override val backgroundSaveFailed = "背景图保存失败"
    override val cdConversationList = "会话列表"
    override val cdCloseSearch = "关闭搜索"
    override val cdSend = "发送"
    override val cdStopGenerate = "停止生成"
    override val advancedOptions = "高级选项"
    override val newConversationTitle = "新建对话"
    override val createConversation = "创建对话"
    override val modeUserPromptLabel = "你的补充提示词"
    override val customTemperature = "温度（随机性）"
    override val customTopP = "Top P（多样性）"
    override val modeLocked = "已发送消息后模式不可修改"
    override val promptTruncated = "系统提示词过长已自动截断"
    override val modeLabel = "模式"
    override val modeSelectTitle = "选择模式"
    override val searchShort = "搜索"
    override val thinkingShort = "思考"
    override val errGuideAuth = "密钥无效 / 密钥填写错误，请检查 API 密钥"
    override val errGuideBalance = "余额不足，请前往服务商充值"
    override val errGuideRateLimit = "请求频率超限，请降低发送速度或稍后重试"
    override val errGuideTimeout = "网络连接超时，请检查网络、代理、API 地址"
    override val errGuideNetwork = "无网络连接，请检查设备网络"
    override val errGuideUnknown = "请求失败，请核对配置或稍后重试"
    override val roleplayParenLabel = "动作、神态、环境描写统一用（）包裹"
    override val modePreviewTitle = "模式预览"
    override val modePreviewUserLayer = "用户层提示词"
    override val modePreviewRoleCard = "角色卡"
    override val modePreviewCopy = "复制全文"
    override val modePreviewCopied = "已复制"
    override val searchSettingLabel = "联网搜索"
    override val searchProxyHint = "DeepSeek 原生联网搜索；其他模型将先由 DeepSeek-Flash 联网搜索，再把结果交给当前模型作答（消息内容会额外发送给 DeepSeek）"
    override val userNicknameLabel = "用户称呼"
    override val modeExport = "导出"
    override val modeImport = "导入"
    override val modeImportFailed = "导入失败：不是有效的模式配置文件"
    override val aboutDownload = "下载最新安装包"
    override val preferencesSetting = "偏好设置"
    override val tokenSavingUltimate = "终极"
    override val tokenSavingUltimateWarning = "⚠ 终极档：输出与上下文极限压缩，并禁用联网搜索与深度思考，只能在省钱模式对话中发送消息。不建议开启，除非余额很少。"
    override val tokenCacheHit = "缓存命中"
    override val colorPresetLabel = "配色预设"
    override val exportJson = "JSON 格式"
    override val presetLightGroup = "浅色预设"
    override val presetDarkGroup = "深色预设"
    override val presetLightDefault = "默认"
    override val presetLightBlue = "浅蓝"
    override val presetLightGreen = "浅绿"
    override val presetLightYellow = "黄"
    override val presetLightGray = "浅灰"
    override val presetLightPink = "浅粉"
    override val presetDarkDefault = "默认"
    override val presetDarkBlue = "蓝"
    override val presetDarkGreen = "绿"
    override val presetDarkBrown = "棕"
    override val presetDarkBlack = "纯黑"
    override val presetDarkRed = "深红"
    override val backgroundLabel = "聊天背景图"
    override val pickImage = "选择图片"
    override val clearImage = "清除"
    override val contextStatsTitle = "上下文统计"
    override val contextCapacity = "上下文容量"
    override val contextUsed = "已使用"
    override val segMessages = "消息"
    override val segReasoning = "深度思考"
    override val segSearch = "联网搜索"
    override val segSystem = "系统提示词"
    override val manualCompressButton = "手动压缩上下文"
    override val tokenSavingLabel = "省 Token 档位"
    override val tokenSavingOff = "关"
    override val tokenSavingOffHint = "不限制输出，不自动压缩上下文"
    override val tokenSavingQuality = "质量"
    override val tokenSavingQualityHint = "单次输出≤4096；上下文达 12 万自动压缩"
    override val tokenSavingMedium = "中等"
    override val tokenSavingMediumHint = "单次输出≤1024；上下文达 5 万自动压缩"
    override val tokenSavingMax = "最大"
    override val tokenSavingMaxHint = "单次输出≤256；上下文达 3 万自动压缩；禁用联网搜索与深度思考"
    override val creditsButton = "开发者名单"
    override val creditsTitle = "开发者名单"
    override val creditsDev = "开发者"
    override val creditsPlan = "策划"
    override val creditsMainCode = "主要代码"
    override val creditsImpl = "功能实现"
    override val creditsUiDesign = "UI 与设计"
    override val creditsMentor = "开发指导"
    override val creditsGithub = "GitHub"
    override val hapticFeedbackLabel = "按钮点击震动"
    override val contextInjectionLabel = "自动注入环境信息"
    override val contextInjectionHint = "在 system 末尾附带当前时间、地区与客户端信息（DS 网页版模式始终开启）"
    override val regionLabel = "地区"
    override val regionPlaceholder = "跟随设备地区，可手动填写城市名"
    override val costThisLabel = "本次"
    override val costTotalLabel = "累计"
    override val searchInConversation = "会话内搜索"
    override val searchHint = "搜索消息"
    override val searchEmpty = "无匹配消息"
    override val compressPreviewBodyFormat = "将保留最近 4 条消息，其余 %1\$d 条压缩为不超过 %2\$d 字的 AI 摘要，原细节不可回溯。确认执行？"
    override val compressConfirmBtn = "确认压缩"
    override val followSystemHint = "开启后按系统深浅自动切换浅色 / 深色预设组"
    override val compressLimitLabel = "压缩摘要上限（字）"
    override val compressLimitHint = "手动压缩时 AI 摘要的字数上限，100~1024（默认 400）"
    override val pinned = "置顶"
    override val unpinned = "取消置顶"
    override val sectionPinned = "置顶"
    override val sectionAll = "会话"
    override val sectionToday = "今天"
    override val section7Days = "7 天内"
    override val section30Days = "30 天内"
    override val sectionEarlier = "更早"
    override val glassLabel = "毛玻璃 / 半透明"
    override val glassLevelOff = "关"
    override val glassLevelTranslucent = "半透明"
    override val glassLevelFrosted = "毛玻璃"
    override val glassHint = "半透明：弹窗与抽屉半透明。毛玻璃：叠加系统背景实时模糊（需 Android 12+ 且系统动画开启；动画关闭、省电模式或部分 ROM 不支持时自动退化为半透明）"

    // ===== 37 轮：Agent 试点 =====
    override val agentShort = "智能体"
    override val agentSectionTitle = "Agent 功能"
    override val agentEnableLabel = "启用 Agent"
    override val agentEnableHint = "开启后，模式弹窗出现「智能体」标签：AI 循环调用模型并使用工具（联网搜索、网页阅读、工作区文件读写）自动完成任务。需要模型支持 Function Calling（DeepSeek V3.2+、GLM、GPT 等均支持）。"
    override val headedBrowserEnableLabel = "有头浏览器"
    override val headedBrowserEnableHint = "开启后，智能体的 browser_read 在可见浏览器中执行：实时看到导航与输入过程，可直接试运行产出的页面。"
    override val headedBrowserAutoShowLabel = "有头浏览器自动弹出"
    override val agentMaxIterationsLabel = "单次任务最大迭代轮次"
    override val agentMaxIterationsHint = "每轮「调用模型 + 执行工具」算一轮，到达上限自动停止（防止循环消耗）"
    override fun agentRoundLabel(round: Int) = "第 $round 轮"
    override val agentToolRunning = "正在调用…"
    override val agentToolSuccess = "完成"
    override val agentToolFailed = "失败"
    override val agentToolArgs = "参数"
    override val agentToolResult = "结果"
    override val agentToolNoResult = "（未执行）"
    override val agentStoppedNote = "已手动停止"
    override val agentTierDisabledHint = "省 Token 档位开启期间智能体不可用：请先到 设置 → 其他设置 关闭省钱档位，或改用对话模式"
    override val agentUnsupportedHint = "当前模型似乎不支持工具调用（Function Calling），智能体循环已中止。请更换支持的模型，或在模式弹窗切回对话模式继续。"
    override val agentDisabledHint = "Agent 功能总开关已关闭：请到 设置 → 智能体设置 → 启用 Agent 打开后再使用智能体模式"

    // ===== 62 轮：本地 LLM =====
    override val agentLocalModelHint = "智能体模式需要工具调用能力，本地模型暂不支持：请切换云端模型，或到模式弹窗切回对话模式"
    override val localModelTitle = "本地模型"
    override val localLlmEnableSwitch = "启用本地模型"
    override val localLlmEnableHint = "开启后普通对话与智能体均使用本地模型（发送时自动加载，也可先手动加载）"
    override val localImportButton = "导入 GGUF 模型"
    override val localImportHint = "从设备选择 .gguf 模型文件（Qwen3 / Gemma / LLaMA 等 llama.cpp 支持的架构）。模型仅存于应用私有目录，不会上传；0.6B~4B 参数的小模型在手机 CPU 上速度可接受，建议 Q4/Q8 量化。"
    override val localImporting = "导入中…"
    override val localImportDone: (String) -> String = { n -> "导入成功：$n" }
    override val localCancelImport = "取消导入"
    override val localModelListTitle = "模型列表"
    override val localNoModels = "尚未导入本地模型。点击上方按钮从设备选择 .gguf 文件导入。"
    override val localModelCurrent = "当前"
    override val localModelSelect = "设为当前"
    override val localModelLoad = "加载"
    override val localModelUnload = "卸载"
    override val localModelDelete = "删除"
    override val localEngineStateIdle = "未加载"
    override val localEngineStateReady = "已加载"
    override val localEngineStateLoading = "加载中"
    override val localEngineStateGenerating = "生成中"
    override val localEngineStateError = "出错"
    override val localModelFileMissing = "文件缺失"
    override val localMetaArch = "架构"
    override val localMetaQuant = "量化"
    override val localMetaCtx = "上下文"
    override val localMetaSize = "大小"
    override val localMetaTemplate = "聊天模板"
    override val localMetaImportedAt = "导入时间"
    override val localCtxSizeTitle = "上下文长度"
    // 64 轮：localCtxAuto 随全局上下文卡移除（留空语义文案改用 localModelEditCtxHint）
    override val localDeviceInfoTitle = "设备状态"
    override val localEstRam: (String) -> String = { v -> "预估内存占用 ~$v" }
    override val localAgentNote = "注意：智能体模式本地运行（63 轮起支持工具调用，<tool_call> 约定）；联网搜索/网页工具需云端或网络环境。0.6B 小模型工具选择可能不稳定，失败时解析器按普通文本兜底。"
    override val localDeleteConfirm: (String) -> String = { n -> "删除模型「$n」？文件将从设备移除，不可恢复。" }
    override val localChatTemplateBuiltin = "内置"
    override val localChatTemplateNone = "无"
    // 63 轮：模型菜单本地分区 + 抽屉入口 + 按需装载提示
    override val localMenuSection = "本地"
    override val localMenuEmptyHint = "在侧边栏 → 本地模型 导入"
    override val localAutoLoadToast = "本地模型加载中，首次需几十秒…"

    override val localErrLoadFailed = "本地模型加载失败"
    override val localErrUnsupportedArch = "模型文件无法识别（损坏或架构不支持）"
    override val localErrContextOverflow = "内容超出本地模型上下文窗口：请缩短对话或调低上下文长度"
    override val localErrOutOfMemory = "设备内存不足：请使用更小的量化模型或调低上下文长度"
    override val localErrFileMissing = "模型文件丢失：请重新导入"
    override val localErrCancelled = "已停止生成"
    override val localErrUnknown = "本地推理出错"
    // 64 轮：模型编辑对话框（改名/上下文/线程）+ SoC 设备行
    override val localModelEdit = "编辑"
    override val localModelEditTitle = "编辑模型"
    override val localModelEditName = "显示名"
    override val localModelEditThreads = "线程数"
    override val localModelEditCtxHint = "留空 = 模型训练上下文（默认）"
    override val localModelEditThreadsHint = "留空 = 自动"
    override val localModelEditCtxInvalid = "上下文至少 256"
    override val localModelEditThreadsInvalid: (Int) -> String = { cores -> "线程数需在 1~$cores" }
    override val localModelReloadNeeded = "参数已保存，重新加载模型后生效"
    override val localSocUnknown = "未知"
    // 64 轮补：高级 JSON 参数编辑器
    override val localAdvancedJson = "高级 JSON 参数"
    override val localAdvancedJsonConfigured = "已配置"
    override val localAdvancedJsonNotConfigured = "未配置"
    override val localAdvancedJsonErrorPrefix = "校验未通过："
    override val localAdvancedJsonRestore = "恢复默认"
    // ===== 41 轮：智能体步骤时间线 =====
    override fun agentStepsHeader(count: Int) = "已执行 $count 步"
    override fun agentStepsElapsed(seconds: Int): String {
        val m = seconds / 60
        val s = seconds % 60
        return if (m > 0) "已工作 $m 分 $s 秒" else "已工作 $seconds 秒"
    }
    override val agentStepThinking = "思考"
    override val agentStepReport = "汇报"
    // ===== 53 轮：智能体运行状态栏 =====
    override fun statusBarProcessing(done: Int, total: Int) = "处理中 $done/$total"
    override fun statusBarDone(done: Int, total: Int) = "已完成 $done/$total"
    override fun statusBarInterrupted(done: Int, total: Int) = "已中断 $done/$total"
    override val statusBarRunning = "运行中"
    override val statusBarInterruptedPlain = "已中断"
    override fun statusBarFilesChanged(count: Int, added: Int, removed: Int) = "$count 个文件变更 +$added −$removed"
    override val statusBarWaitingAnswer = "等待回答"
    override val statusBarPlanTitle = "任务计划"
    override val statusBarFilesTitle = "文件变更"
    // ===== 55 轮：智能体最终输出附件卡片 =====
    override val agentAttachmentTypeImage = "图片"
    override val agentAttachmentTypeCode = "代码"
    override val agentAttachmentViewImage = "查看图片"
    override val agentAttachmentViewCode = "查看代码"
    override val agentAttachmentOpenExternal = "使用外部打开"
    override val agentAttachmentOpen = "打开"
    override fun agentAttachmentTruncated(limit: Int) = "文件较大，仅显示前 $limit 字符"
    override val agentAttachmentLoadFailed = "加载失败"
    override val agentAttachmentTooLarge = "文件过大，无法外部打开"
    override val agentAttachmentOpenFailed = "外部打开失败"
    override val agentAttachmentNotFound = "文件不存在或已被删除"
    // ===== 58 轮：有头浏览器 =====
    override fun browserChipActive(count: Int) = "浏览器 · $count"
    override val browserToolbarTitle = "浏览器"
    override val browserHide = "收回"
    override val attachmentOpenInBrowser = "在浏览器中打开"
    override val browserLoadFailed = "页面加载失败"
    override val browserFileTooLarge = "文件过大，无法在浏览器中打开"
    // ===== 37 轮：模式弹窗双标签 + 智能体面板 / 工作区 =====
    override val agentTabChat = "对话"
    override val agentTabAgent = "智能体"
    override val agentModeHint = "智能体模式：AI 循环调用模型并自主使用工具完成任务——联网搜索（web_search）、网页阅读（web_read）、工作区文件读写（创建/写入/读取/列表/删除）。强制开启深度思考；生成的文件真实写入所选工作区目录。"
    override val agentSkillLabel = "技能"
    override val agentSkillNone = "未启用"
    override val agentSkillClear = "清空选择"
    override fun agentSkillMore(count: Int) = "等 $count 项"
    override val skillImportButton = "导入技能（.md）"
    override val skillImported = "已导入"
    override val skillImportFailed = "导入失败：无法解析该文件"
    override val skillDeleted = "已删除"
    override val skillDelete = "删除"
    override val agentWorkspaceLabel = "工作区"
    override val agentWorkspacePickerTitle = "选择工作区"
    override val agentWorkspaceNew = "新建工作区"
    override val agentWorkspaceNone = "（尚未创建工作区）"
    override val agentAskCardTitle = "智能体提问"
    override val agentAskSubmit = "提交回答"
    override val agentAskInputHint = "输入你的回答…"
    override val agentAskAnswered = "已回答，任务继续中…"
    override val agentAskWaiting = "等待你的回答…"
    override val scheduleTaskTitle = "定时智能体任务"
    override val scheduleTaskEntry = "定时任务"
    override val scheduleTaskEntryHint = "排定一次性智能体任务，到点自动在后台执行"
    override val scheduleTaskPromptLabel = "任务内容（到点发给智能体的消息）"
    override val scheduleTaskTimeLabel = "执行时间"
    override val scheduleDelay15m = "15 分钟后"
    override val scheduleDelay1h = "1 小时后"
    override val scheduleDelayTomorrow8 = "明天 8:00"
    override val scheduleDelayCustomMin: (Int) -> String = { n -> "${n} 分钟后" }
    override val scheduleTaskDone: (String) -> String = { t -> "已排定定时任务，将于 $t 执行" }
    override val scheduleTaskFailed = "排定失败："
    override val scheduleTaskNotifyDone = "定时任务已完成"
    override val scheduleTaskNotifyFail = "定时任务执行失败"

    // ===== 40 轮：工作区存储位置设置 =====
    override val workspaceLocationLabel = "工作区存储位置"
    override val workspaceLocPrivate = "应用私有"
    override val workspaceLocPublic = "根目录 workspace/"
    override val workspaceLocPrivateHint = "应用私有目录，文件管理不可见，卸载会删除；支持导出"
    override val workspaceLocPublicHint = "设备存储根目录 /workspace/，文件管理可见、卸载不删；需要「所有文件访问」权限"
    override val workspacePublicPermGranted = "已授权"
    override val workspacePublicPermMissing = "未授权，点击授权"
    override val workspacePublicPermNeeded = "需要「所有文件访问」权限，授权后再点击一次即可切换"
    override val workspaceExportCurrent = "导出当前工作区"
    override val workspaceExportDone = "工作区已导出"
    override val workspaceExportFailed = "工作区导出失败："
    override val workspaceManageTitle = "工作区管理"
    override val workspaceManageEntryHint = "预览文件、克隆、导入/导出或删除工作区"
    override val workspaceImportButton = "导入工作区 (zip)"
    override val workspaceEmptyList = "暂无工作区"
    override val workspaceCurrentBadge = "当前"
    override val workspacePreviewFiles = "预览文件"
    override val workspaceCloneAction = "克隆"
    override val workspaceExportAction = "导出"
    override val workspaceDeleteAction = "删除"
    override val workspaceCloneDialogTitle = "克隆工作区"
    override val workspaceCloneNameLabel = "新工作区名称"
    override val workspaceDeleteConfirmTitle = "删除整个工作区"
    override val workspaceDeleteConfirmBody: (String, Int) -> String = { name, count -> "确定永久删除工作区「$name」及其中的 $count 个文件吗？此操作不可撤销。" }
    override val workspaceClonedDone: (String) -> String = { name -> "已克隆为工作区：$name" }
    override val workspaceDeletedDone: (String) -> String = { name -> "已删除工作区：$name" }
    override val workspaceImportDone: (String, Int) -> String = { name, count -> "已导入工作区「$name」（共 $count 个文件）" }
    override val workspaceImportFailed = "导入工作区失败："
    override val workspaceFilesEmpty = "该工作区暂无文件"
    override val workspaceFileBinaryHint = "该文件为二进制文件，暂不支持文本预览"
    override val workspaceFileTruncatedHint = "文件较长，已截断展示前 200KB 内容"
    override val workspaceFileCopied = "已复制文件内容"
    override val workspaceSummaryMeta: (Int, String) -> String = { count, size -> "$count 个文件 · $size" }

    // ===== 45 轮：执行环境（Termux 开通 + SSH 主机管理）=====
    override val execEnvTitle = "执行环境"
    override val execEnvEntryHint = "SSH 主机管理与 Termux 开通状态"
    override val termuxSectionTitle = "Termux（本机真实命令）"
    override val termuxStatusInstalled = "已安装"
    override val termuxStatusMissing = "未安装"
    override val termuxOpenApp = "打开 Termux"
    override val termuxSetupSteps =
        "开通三步：1) 在 Termux 内执行 termux-setup-storage 授存储权限；2) Termux 设置里开启「允许外部应用」；3) 回来点「发送测试命令」验证"
    override val termuxSendTest = "发送测试命令"
    override val sshSectionTitle = "SSH 主机（远程电脑/服务器）"
    override val sshAddHost = "添加主机"
    override val sshEmptyList = "暂无 SSH 主机"
    override val sshAliasLabel = "别名（模型调用用，如 mypc）"
    override val sshHostLabel = "主机地址"
    override val sshPortLabel = "端口"
    override val sshUserLabel = "用户名"
    override val sshPasswordLabel = "密码"
    override val sshTestConnection = "测试连接"
    override val sshDefaultBadge = "默认"
    override val sshTestOk = "连接成功"
    override val sshTestFailed = "连接失败："
    override val sshHostSaved: (String) -> String = { alias -> "已保存 SSH 主机：$alias" }
    override val sshAliasDuplicate = "别名已存在"

    // ===== 47 轮：智能体设置独立页 + 智能体模式选择器 =====
    override val agentSettingsTitle = "智能体设置"
    override val agentModeLabel = "模式"
    override val agentModeManageTitle = "模式管理"
    override val agentModeManageHint =
        "标准/开发/文件/最大/节能为内置模式；自定义模式由智能体经 save_agent_mode 创建，可在此删除"
    override val agentModeLockedHint = "已开始对话，模式不可更改"
    override val userAgentModeDeleted = "已删除自定义模式"

    // ===== 56 轮：思考强度 / 思考预设 =====
    override val agentThinkingEffortMenu = "思考强度"
    override val effortDefault = "跟随默认"
    override val effortOff = "关闭"
    override val effortLow = "低"
    override val effortMedium = "中"
    override val effortHigh = "高"
    override val modeThinkingPresetLabel = "思考预设"
    override val presetFollowDefault = "模式预设"
    override val presetShortDirect = "简短直接"
    override val presetStandard = "标准平衡"
    override val presetDeepPlan = "深度规划"
    override val presetPrivatePrefix = "专属 · "
    override val modePresetBuiltinHint = "内置模式的思考预设由模式定义"

    // ===== 48 轮：技能管理 / 模式管理三级页 =====
    override val skillManageTitle = "技能管理"
    override val skillManageEntryHint = "已保存技能的删除与导出（SKILL.md）"
    override val skillManageEmpty = "暂无自建/导入技能：可在对话中让智能体经 save_skill 创建，或导入 SKILL.md"
    override val modeManageEntryHint = "自定义模式的删除与导出（JSON）"
    override val modeManageEmpty = "暂无自定义模式：可在对话中让智能体经 save_agent_mode 创建"
    override val skillExported: (String) -> String = { n -> "已导出技能：$n" }
    override val modeExported: (String) -> String = { n -> "已导出模式：$n" }
    override val exportFailed = "导出失败："
    override val deleteEntryConfirm: (String) -> String = { n -> "确定删除「$n」？此操作不可撤销。" }
}

private val ZhTW = object : AppStrings {
    override val appName = "LLMChatMobile"
    override val newConversation = "開啟新對話"
    override val settings = "設定"
    override val emptyConversations = "尚無對話記錄"
    override val inputPlaceholder = "給 AI 傳送訊息"
    override val send = "傳送"
    override val thinking = "深度思考"
    override val attachFile = "上傳檔案"
    override val sessionTokens = "Token"
    override val tokenSummary = "Token 統計"
    override val inputTokens = "輸入 Token"
    override val outputTokens = "輸出 Token"
    override val totalTokens = "總消耗"
    override val tokenHitRateLabel = "快取命中率"
    override val tokenCardInput = "輸入"
    override val tokenCardOutput = "輸出"
    override val thisRoundFormat = "本輪消耗：%1\$d Token（輸入 %2\$d + 輸出 %3\$d）"
    override val rename = "重新命名"
    override val renameTitle = "重新命名對話"
    override val cancel = "取消"
    override val save = "儲存"
    override val back = "返回"
    override val apiConfig = "API 設定"
    override val appearance = "外觀設定"
    override val languageSetting = "語言設定"
    override val provider = "供應商"
    override val custom = "自訂"
    override val baseUrl = "Base URL"
    override val apiKey = "API Key"
    override val model = "模型"
    override val modelHint = "模型名稱"
    override val systemPrompt = "系統提示詞"
    override val darkMode = "深色模式"
    override val lightMode = "淺色模式"
    override val simplifiedChinese = "简体中文"
    override val traditionalChinese = "繁體中文"
    override val english = "English (US)"
    override val requestFailed = "請求失敗"
    override val loading = "載入中"
    override val expandMenu = "開啟選單"
    override val otherSettings = "其他設定"
    override val maxContext = "最大上下文 Token"
    override val maxOutput = "最大輸出 Token"
    override val autoCompress = "自動壓縮上下文"
    override val copy = "複製"
    override val exportCrashLogs = "匯出崩潰日誌"
    override val quote = "引用"
    override val copied = "已複製"
    override val archive = "歸檔"
    override val archivedConversations = "恢復對話"
    override val noArchivedConversations = "暫無歸檔對話"
    override val tutorialLabel = "使用教學"
    override val promptTemplateLibrary = "提示詞模板庫"
    override val flowTitle = "會話流程圖"
    override val flowEmpty = "還沒有訊息，傳送第一條後這裡會顯示對話流程。"
    override val flowTapToSwitch = "點按切換到這版"
    override val ttsSection = "語音朗讀"
    override val ttsVoiceLabel = "音色"
    override val ttsVoiceStella = "海星（女聲）"
    override val ttsVoiceTide = "暗潮（男聲）"
    override val ttsFailed = "語音合成失敗，請稍後再試"
    override val ttsAutoRead = "自動朗讀新回覆"
    override val ttsCostHint = "自動朗讀價格非常昂貴，餘額消耗速度極快，謹慎開啟"
    override val ttsEngineLabel = "朗讀引擎"
    override val ttsEngineDeepseek = "DeepSeek"
    override val ttsEngineQwen = "通義千問"
    override val ttsEngineGlm = "智譜 GLM"
    override val ttsHintQwen = "千問朗讀自動使用「通義千問」配置的 API Key，單次最長 600 字"
    override val ttsHintGlm = "GLM 朗讀自動使用「智譜 GLM」配置的 API Key，單次最長 1024 字"
    override val ttsMenuSpeak = "朗讀這條回覆"
    override val ttsMenuStop = "停止朗讀"
    override val netRetryLabel = "網路重試次數（0~5，0=不重試）"
    override val netRetryHint = "網路波動或限流時自動重試，次數可調；超過上限後正常報錯"
    override val exportAllData = "匯出全部資料"
    override val importAllData = "匯入全部資料"
    override val backupHint = "備份包含全部設定、API 設定、會話與訊息、token 統計；API Key 不會匯出，匯入後需重新填寫"
    override val importConfirmTitle = "確認匯入？"
    override val importConfirmBody = "匯入將清空並替換現有全部資料（會話、配置、設定），且無法撤銷。建議先匯出目前資料留底。"
    override val importConfirmConfirm = "匯入並替換"
    override val importRestartTitle = "匯入完成"
    override val importRestartBody = "資料已恢復。重啟應用後生效。"
    override val importRestartButton = "立即重啟"
    override val netRetryBannerFormat = "網路異常，正在重試（第 %1\$d 次 / 最多 %2\$d 次）…"
    override val restore = "恢復"
    override val delete = "刪除"
    override val deleteConfirmTitle = "確認永久刪除？"
    override val addConfig = "新增配置"
    override val edit = "編輯"
    override val setDefault = "設為預設"
    override val defaultLabel = "預設"
    override val noConfig = "暫無配置"
    override val editConfig = "編輯配置"
    override val configName = "配置名稱"
    override val supportReasoning = "支援深度思考"
    override val about = "關於"
    override val versionLabel = "版本"
    override val developer = "開發者"
    override val githubRepo = "GitHub 倉庫"
    override val iKnow = "我已知曉"
    override val testNotice = "感謝所有用戶的回饋與支持。最新版本與原始碼見 GitHub 存儲庫。"
    override val regenerate = "重新生成"
    override val agentRegenConfirmTitle = "重新執行智能體任務"
    override val agentRegenConfirmBody = "重新生成會從頭再跑一遍整個智能體任務（多輪模型呼叫與工具執行），消耗較多 Token 與時間。確定繼續嗎？"
    override val editPrompt = "編輯提示詞"
    override val editPromptHint = "留空則使用全域預設提示詞"
    override val export = "匯出對話"
    override val exportMarkdown = "Markdown 格式"
    override val exportPlainText = "純文字格式"
    override val exportSuccess = "已匯出到"
    override val followSystem = "跟隨系統"
    override val visionUnsupported = "目前模型不支援圖片輸入"
    override val upload = "上傳"
    override val uploadImage = "上傳圖片"
    override val imageLimitHint = "一條訊息最多 4 張圖片"
    override val last1Day = "近 1 天"
    override val last7Days = "近 7 天"
    override val welcomeTitle = "歡迎使用 LLMChatMobile"
    override val welcomeSubtitle = "輕量原生的多模型 AI 聊天客戶端"
    override val next = "下一步"
    override val skip = "跳過"
    override val configApiTitle = "設定你的 AI 服務"
    override val apiGuideText = "1. 開啟 DeepSeek 開放平台 platform.deepseek.com 註冊帳號\n2. 登入後在「API Keys」頁面點擊建立金鑰\n3. 複製生成的 API Key（形如 sk-xxxx），妥善儲存\n4. 點擊下方「已取得 API Key」填入即可開始使用"
    override val goDeepSeek = "前往 DeepSeek 開放平台"
    override val gotApiKey = "已取得 API Key"
    override val useOtherProvider = "使用其他供應商 API"
    override val verifyConfig = "驗證設定"
    override val configSuccess = "設定成功"
    override val configFail = "驗證失敗，請檢查 API Key、網路或餘額"
    override val quickGuideTitle = "快速上手指南"
    override val guideMarkdown = "## 模式選擇\n新建對話時可選擇 8 種模式：聊天、工作、代碼開發、角色扮演（支援角色卡快捷表單）、創意寫作、自訂、DS 網頁版與 Legacy。每個模式綁定不同的回覆風格與參數；傳送第一條訊息後模式鎖定，可在回覆下方切換多版本。\n\n## 基礎對話\n在底部輸入框輸入內容，點擊右側箭頭傳送，回覆逐字串流顯示。生成中可再次點擊按鈕停止。長按任意訊息可複製全文；長按自己傳送的訊息可編輯後重送。\n\n## 聯網搜尋與深度思考\n輸入欄右側「搜尋」「思考」開關：搜尋讓回答引用最新網頁資訊（顯示已搜尋網頁數）；思考展示推理過程（半透明小字，可摺疊）。\n\n## 多模態上傳\n點輸入欄 📎 按鈕可附加圖片，支援視覺模型辨識圖片內容。\n\n## 多版本回覆\n「重新生成」不再覆蓋舊回答：同一提問的多版回答全部保留，回覆下方 ‹ 2/3 › 可切換版本，每個版本獨立統計 Token 消耗。長按自己的訊息可編輯重送，產生新一輪對話。\n\n## 模型與 API\n點擊輸入欄左側模型名快速切換已儲存的 API 設定；設定 → API 設定可新增多套設定（供應商/位址/金鑰/模型），進階選項可單獨限制上下文與輸出長度。\n\n## Token 統計\n側邊欄底部「Token 統計」查看累計消耗、按日趨勢與模型分佈。\n\n## 會話管理\n左上角選單展開工作階段列表：長按工作階段可重新命名、封存、匯出 Markdown 或永久刪除；設定裡可恢復已封存工作階段。"
    override val allDone = "完成！"
    override val backToGuide = "返回指引"
    override val skipHint = "跳過後仍可在設定中設定 API"
    override val searchWeb = "連網搜尋"
    override val searching = "正在連網搜尋..."
    override val searchDone = "已連網搜尋"
    override val configCustomModel = "設定自訂模型"
    override val priceCheap = "便宜"
    override val priceMedium = "中等"
    override val priceHigh = "昂貴"
    override val priceVeryHigh = "非常昂貴"
    override val searchedPagesFormat = "已搜尋 %d 個網頁"
    override val defaultModeLabel = "新對話預設模式"
    override val defaultModeOff = "停用（新建時手動選擇）"
    override val defaultModeOffHint = "新建時手動選擇模式"
    override val unnamedConfig = "未命名"
    override val crashExported = "崩潰日誌已匯出"
    override val crashExportFailed = "崩潰日誌匯出失敗"
    override val writeFileFailed = "無法寫入所選文件"
    override val backupExported = "備份已匯出"
    override val backupExportFailed = "匯出失敗："
    override val backupImportReadFailed = "無法讀取所選文件"
    override val backupImportFailed = "匯入失敗："
    override val backgroundSaveFailed = "背景圖儲存失敗"
    override val cdConversationList = "會話列表"
    override val cdCloseSearch = "關閉搜尋"
    override val cdSend = "傳送"
    override val cdStopGenerate = "停止產生"
    override val advancedOptions = "進階選項"
    override val newConversationTitle = "新建對話"
    override val createConversation = "建立對話"
    override val modeUserPromptLabel = "你的補充提示詞"
    override val customTemperature = "溫度（隨機性）"
    override val customTopP = "Top P（多樣性）"
    override val modeLocked = "已傳送訊息後模式不可修改"
    override val promptTruncated = "系統提示詞過長已自動截斷"
    override val modeLabel = "模式"
    override val modeSelectTitle = "選擇模式"
    override val searchShort = "搜尋"
    override val thinkingShort = "思考"
    override val errGuideAuth = "密鑰無效 / 密鑰填寫錯誤，請檢查 API 密鑰"
    override val errGuideBalance = "餘額不足，請前往服務商儲值"
    override val errGuideRateLimit = "請求頻率超限，請降低發送速度或稍後重試"
    override val errGuideTimeout = "網路連線逾時，請檢查網路、代理、API 位址"
    override val errGuideNetwork = "無網路連線，請檢查裝置網路"
    override val errGuideUnknown = "請求失敗，請核對設定或稍後重試"
    override val roleplayParenLabel = "動作、神態、環境描寫統一用（）包裹"
    override val modePreviewTitle = "模式預覽"
    override val modePreviewUserLayer = "用戶層提示詞"
    override val modePreviewRoleCard = "角色卡"
    override val modePreviewCopy = "複製全文"
    override val modePreviewCopied = "已複製"
    override val searchSettingLabel = "聯網搜索"
    override val searchProxyHint = "DeepSeek 原生聯網搜索；其他模型將先由 DeepSeek-Flash 聯網搜索，再把結果交給當前模型作答（消息內容會額外發送給 DeepSeek）"
    override val userNicknameLabel = "用戶稱呼"
    override val modeExport = "導出"
    override val modeImport = "導入"
    override val modeImportFailed = "導入失敗：不是有效的模式配置檔案"
    override val aboutDownload = "下載最新安裝包"
    override val preferencesSetting = "偏好設定"
    override val tokenSavingUltimate = "終極"
    override val tokenSavingUltimateWarning = "⚠ 終極檔：輸出與上下文極限壓縮，並禁用聯網搜索與深度思考，只能在省錢模式對話中發送消息。不建議開啟，除非餘額很少。"
    override val tokenCacheHit = "緩存命中"
    override val colorPresetLabel = "配色預設"
    override val exportJson = "JSON 格式"
    override val presetLightGroup = "淺色配色"
    override val presetDarkGroup = "深色配色"
    override val presetLightDefault = "預設"
    override val presetLightBlue = "淺藍"
    override val presetLightGreen = "淺綠"
    override val presetLightYellow = "黃"
    override val presetLightGray = "淺灰"
    override val presetLightPink = "淺粉"
    override val presetDarkDefault = "預設"
    override val presetDarkBlue = "藍"
    override val presetDarkGreen = "綠"
    override val presetDarkBrown = "棕"
    override val presetDarkBlack = "純黑"
    override val presetDarkRed = "深紅"
    override val backgroundLabel = "聊天背景圖"
    override val pickImage = "選擇圖片"
    override val clearImage = "清除"
    override val contextStatsTitle = "上下文統計"
    override val contextCapacity = "上下文容量"
    override val contextUsed = "已使用"
    override val segMessages = "消息"
    override val segReasoning = "深度思考"
    override val segSearch = "聯網搜索"
    override val segSystem = "系統提示詞"
    override val manualCompressButton = "手動壓縮上下文"
    override val tokenSavingLabel = "省 Token 檔位"
    override val tokenSavingOff = "關"
    override val tokenSavingOffHint = "不限制輸出，不自動壓縮上下文"
    override val tokenSavingQuality = "品質"
    override val tokenSavingQualityHint = "單次輸出≤4096；上下文達 12 萬自動壓縮"
    override val tokenSavingMedium = "中等"
    override val tokenSavingMediumHint = "單次輸出≤1024；上下文達 5 萬自動壓縮"
    override val tokenSavingMax = "最大"
    override val tokenSavingMaxHint = "單次輸出≤256；上下文達 3 萬自動壓縮；禁用聯網搜索與深度思考"
    override val creditsButton = "開發者名單"
    override val creditsTitle = "開發者名單"
    override val creditsDev = "開發者"
    override val creditsPlan = "策劃"
    override val creditsMainCode = "主要代碼"
    override val creditsImpl = "功能實現"
    override val creditsUiDesign = "UI 與設計"
    override val creditsMentor = "開發指導"
    override val creditsGithub = "GitHub"
    override val hapticFeedbackLabel = "按鈕點擊震動"
    override val contextInjectionLabel = "自動注入環境資訊"
    override val contextInjectionHint = "在 system 末尾附帶當前時間、地區與客戶端資訊（DS 網頁版模式始終開啟）"
    override val regionLabel = "地區"
    override val regionPlaceholder = "跟隨裝置地區，可手動填寫城市名"
    override val costThisLabel = "本次"
    override val costTotalLabel = "累計"
    override val searchInConversation = "會話內搜尋"
    override val searchHint = "搜尋訊息"
    override val searchEmpty = "無符合訊息"
    override val compressPreviewBodyFormat = "將保留最近 4 條訊息，其餘 %1\$d 條壓縮為不超過 %2\$d 字的 AI 摘要，原細節不可回溯。確認執行？"
    override val compressConfirmBtn = "確認壓縮"
    override val followSystemHint = "開啟後按系統深淺自動切換淺色 / 深色配色組"
    override val compressLimitLabel = "壓縮摘要上限（字）"
    override val compressLimitHint = "手動壓縮時 AI 摘要的字數上限，100~1024（預設 400）"
    override val pinned = "置頂"
    override val unpinned = "取消置頂"
    override val sectionPinned = "置頂"
    override val sectionAll = "會話"
    override val sectionToday = "今天"
    override val section7Days = "7 天內"
    override val section30Days = "30 天內"
    override val sectionEarlier = "更早"
    override val glassLabel = "毛玻璃 / 半透明"
    override val glassLevelOff = "關"
    override val glassLevelTranslucent = "半透明"
    override val glassLevelFrosted = "毛玻璃"
    override val glassHint = "半透明：彈窗與抽屜半透明。毛玻璃：疊加系統背景即時模糊（需 Android 12+ 且系統動畫開啟；動畫關閉、省電模式或部分 ROM 不支援時自動退化為半透明）"

    // ===== 37 輪：Agent 試點 =====
    override val agentShort = "智能體"
    override val agentSectionTitle = "Agent 功能"
    override val agentEnableLabel = "啟用 Agent"
    override val agentEnableHint = "開啟後，模式彈窗出現「智能體」標籤：AI 循環調用模型並使用工具（聯網搜尋、網頁閱讀、工作區檔案讀寫）自動完成任務。需要模型支援 Function Calling（DeepSeek V3.2+、GLM、GPT 等均支援）。"
    override val headedBrowserEnableLabel = "有頭瀏覽器"
    override val headedBrowserEnableHint = "開啟後，智能體的 browser_read 在可見瀏覽器中執行：即時看到導航與輸入過程，可直接試運行產出的頁面。"
    override val headedBrowserAutoShowLabel = "有頭瀏覽器自動彈出"
    override val agentMaxIterationsLabel = "單次任務最大迭代輪次"
    override val agentMaxIterationsHint = "每輪「調用模型 + 執行工具」算一輪，到達上限自動停止（防止循環消耗）"
    override fun agentRoundLabel(round: Int) = "第 $round 輪"
    override val agentToolRunning = "正在調用…"
    override val agentToolSuccess = "完成"
    override val agentToolFailed = "失敗"
    override val agentToolArgs = "參數"
    override val agentToolResult = "結果"
    override val agentToolNoResult = "（未執行）"
    override val agentStoppedNote = "已手動停止"
    override val agentTierDisabledHint = "省 Token 檔位開啟期間智能體不可用：請先到 設定 → 其他設定 關閉省錢檔位，或改用對話模式"
    override val agentUnsupportedHint = "當前模型似乎不支援工具調用（Function Calling），智能體循環已中止。請更換支援的模型，或在模式彈窗切回對話模式繼續。"
    override val agentDisabledHint = "Agent 功能總開關已關閉：請到 設定 → 智能體設置 → 啟用 Agent 開啟後再使用智能體模式"

    // ===== 62 輪：本地 LLM =====
    override val agentLocalModelHint = "智能體模式需要工具調用能力，本地模型暫不支援：請切換雲端模型，或到模式彈窗切回對話模式"
    override val localModelTitle = "本地模型"
    override val localLlmEnableSwitch = "啟用本地模型"
    override val localLlmEnableHint = "開啟後普通對話與智能體均使用本地模型（發送時自動載入，也可先手動載入）"
    override val localImportButton = "匯入 GGUF 模型"
    override val localImportHint = "從裝置選擇 .gguf 模型檔案（Qwen3 / Gemma / LLaMA 等 llama.cpp 支援的架構）。模型僅存於應用私有目錄，不會上傳；0.6B~4B 參數的小模型在手機 CPU 上速度可接受，建議 Q4/Q8 量化。"
    override val localImporting = "匯入中…"
    override val localImportDone: (String) -> String = { n -> "匯入成功：$n" }
    override val localCancelImport = "取消匯入"
    override val localModelListTitle = "模型列表"
    override val localNoModels = "尚未匯入本地模型。點擊上方按鈕從裝置選擇 .gguf 檔案匯入。"
    override val localModelCurrent = "當前"
    override val localModelSelect = "設為當前"
    override val localModelLoad = "載入"
    override val localModelUnload = "卸載"
    override val localModelDelete = "刪除"
    override val localEngineStateIdle = "未載入"
    override val localEngineStateReady = "已載入"
    override val localEngineStateLoading = "載入中"
    override val localEngineStateGenerating = "生成中"
    override val localEngineStateError = "出錯"
    override val localModelFileMissing = "檔案遺失"
    override val localMetaArch = "架構"
    override val localMetaQuant = "量化"
    override val localMetaCtx = "上下文"
    override val localMetaSize = "大小"
    override val localMetaTemplate = "聊天模板"
    override val localMetaImportedAt = "匯入時間"
    override val localCtxSizeTitle = "上下文長度"
    // 64 輪：localCtxAuto 隨全局上下文卡移除
    override val localDeviceInfoTitle = "裝置狀態"
    override val localEstRam: (String) -> String = { v -> "預估記憶體佔用 ~$v" }
    override val localAgentNote = "注意：智能體模式本地運行（63 輪起支援工具調用，<tool_call> 約定）；聯網搜尋/網頁工具需雲端或網路環境。0.6B 小模型工具選擇可能不穩定，失敗時解析器按普通文本兜底。"
    override val localDeleteConfirm: (String) -> String = { n -> "刪除模型「$n」？檔案將從裝置移除，不可復原。" }
    override val localChatTemplateBuiltin = "內建"
    override val localChatTemplateNone = "無"
    // 63 輪：模型選單本地分區 + 側邊欄入口 + 按需載入提示
    override val localMenuSection = "本地"
    override val localMenuEmptyHint = "在側邊欄 → 本地模型 匯入"
    override val localAutoLoadToast = "本地模型載入中，首次需幾十秒…"

    override val localErrLoadFailed = "本地模型載入失敗"
    override val localErrUnsupportedArch = "模型檔案無法識別（損壞或架構不支援）"
    override val localErrContextOverflow = "內容超出本地模型上下文視窗：請縮短對話或調低上下文長度"
    override val localErrOutOfMemory = "裝置記憶體不足：請使用更小的量化模型或調低上下文長度"
    override val localErrFileMissing = "模型檔案遺失：請重新匯入"
    override val localErrCancelled = "已停止生成"
    override val localErrUnknown = "本地推理出錯"
    // 64 輪：模型編輯對話框（改名/上下文/執行緒）+ SoC 設備行
    override val localModelEdit = "編輯"
    override val localModelEditTitle = "編輯模型"
    override val localModelEditName = "顯示名稱"
    override val localModelEditThreads = "執行緒數"
    override val localModelEditCtxHint = "留空 = 模型訓練上下文（預設）"
    override val localModelEditThreadsHint = "留空 = 自動"
    override val localModelEditCtxInvalid = "上下文至少 256"
    override val localModelEditThreadsInvalid: (Int) -> String = { cores -> "執行緒數需在 1~$cores" }
    override val localModelReloadNeeded = "參數已儲存，重新載入模型後生效"
    override val localSocUnknown = "未知"
    // 64 輪補：進階 JSON 參數編輯器
    override val localAdvancedJson = "進階 JSON 參數"
    override val localAdvancedJsonConfigured = "已配置"
    override val localAdvancedJsonNotConfigured = "未配置"
    override val localAdvancedJsonErrorPrefix = "校驗未通過："
    override val localAdvancedJsonRestore = "恢復預設"
    // ===== 41 輪：智能體步驟時間線 =====
    override fun agentStepsHeader(count: Int) = "已執行 $count 步"
    override fun agentStepsElapsed(seconds: Int): String {
        val m = seconds / 60
        val s = seconds % 60
        return if (m > 0) "已工作 $m 分 $s 秒" else "已工作 $seconds 秒"
    }
    override val agentStepThinking = "思考"
    override val agentStepReport = "匯報"
    // ===== 53 輪：智能體運行狀態欄 =====
    override fun statusBarProcessing(done: Int, total: Int) = "處理中 $done/$total"
    override fun statusBarDone(done: Int, total: Int) = "已完成 $done/$total"
    override fun statusBarInterrupted(done: Int, total: Int) = "已中斷 $done/$total"
    override val statusBarRunning = "執行中"
    override val statusBarInterruptedPlain = "已中斷"
    override fun statusBarFilesChanged(count: Int, added: Int, removed: Int) = "$count 個檔案變更 +$added −$removed"
    override val statusBarWaitingAnswer = "等待回答"
    override val statusBarPlanTitle = "任務計劃"
    override val statusBarFilesTitle = "檔案變更"
    // ===== 55 輪：智能體最終輸出附件卡片 =====
    override val agentAttachmentTypeImage = "圖片"
    override val agentAttachmentTypeCode = "代碼"
    override val agentAttachmentViewImage = "查看圖片"
    override val agentAttachmentViewCode = "查看代碼"
    override val agentAttachmentOpenExternal = "使用外部開啟"
    override val agentAttachmentOpen = "打開"
    override fun agentAttachmentTruncated(limit: Int) = "檔案較大，僅顯示前 $limit 字元"
    override val agentAttachmentLoadFailed = "載入失敗"
    override val agentAttachmentTooLarge = "檔案過大，無法外部開啟"
    override val agentAttachmentOpenFailed = "外部開啟失敗"
    override val agentAttachmentNotFound = "檔案不存在或已被刪除"
    // ===== 58 輪：有頭瀏覽器 =====
    override fun browserChipActive(count: Int) = "瀏覽器 · $count"
    override val browserToolbarTitle = "瀏覽器"
    override val browserHide = "收回"
    override val attachmentOpenInBrowser = "在瀏覽器中開啟"
    override val browserLoadFailed = "頁面載入失敗"
    override val browserFileTooLarge = "檔案過大，無法在瀏覽器中開啟"
    // ===== 37 輪：模式彈窗雙標籤 + 智能體面板 / 工作區 =====
    override val agentTabChat = "對話"
    override val agentTabAgent = "智能體"
    override val agentModeHint = "智能體模式：AI 循環調用模型並自主使用工具完成任務——聯網搜尋（web_search）、網頁閱讀（web_read）、工作區檔案讀寫（建立/寫入/讀取/列表/刪除）。強制開啟深度思考；產生的檔案真實寫入所選工作區目錄。"
    override val agentSkillLabel = "技能"
    override val agentSkillNone = "未選擇"
    override val agentSkillClear = "清空選擇"
    override fun agentSkillMore(count: Int) = "等 $count 項"
    override val skillImportButton = "匯入技能（.md）"
    override val skillImported = "已匯入"
    override val skillImportFailed = "匯入失敗：無法解析該檔案"
    override val skillDeleted = "已刪除"
    override val skillDelete = "刪除"
    override val agentWorkspaceLabel = "工作區"
    override val agentWorkspacePickerTitle = "選擇工作區"
    override val agentWorkspaceNew = "新建工作區"
    override val agentWorkspaceNone = "（尚未建立工作區）"
    override val agentAskCardTitle = "智能體提問"
    override val agentAskSubmit = "提交回答"
    override val agentAskInputHint = "輸入你的回答…"
    override val agentAskAnswered = "已回答，任務繼續中…"
    override val agentAskWaiting = "等待你的回答…"
    override val scheduleTaskTitle = "定時智能體任務"
    override val scheduleTaskEntry = "定時任務"
    override val scheduleTaskEntryHint = "排定一次性智能體任務，到點自動在後台執行"
    override val scheduleTaskPromptLabel = "任務內容（到點發給智能體的訊息）"
    override val scheduleTaskTimeLabel = "執行時間"
    override val scheduleDelay15m = "15 分鐘後"
    override val scheduleDelay1h = "1 小時後"
    override val scheduleDelayTomorrow8 = "明天 8:00"
    override val scheduleDelayCustomMin: (Int) -> String = { n -> "${n} 分鐘後" }
    override val scheduleTaskDone: (String) -> String = { t -> "已排定定時任務，將於 $t 執行" }
    override val scheduleTaskFailed = "排定失敗："
    override val scheduleTaskNotifyDone = "定時任務已完成"
    override val scheduleTaskNotifyFail = "定時任務執行失敗"

    // ===== 40 輪：工作區儲存位置設定 =====
    override val workspaceLocationLabel = "工作區儲存位置"
    override val workspaceLocPrivate = "應用私有"
    override val workspaceLocPublic = "根目錄 workspace/"
    override val workspaceLocPrivateHint = "應用私有目錄，檔案管理不可見，解除安裝會刪除；支援匯出"
    override val workspaceLocPublicHint = "裝置儲存根目錄 /workspace/，檔案管理可見、解除安裝不刪；需要「所有檔案存取」權限"
    override val workspacePublicPermGranted = "已授權"
    override val workspacePublicPermMissing = "未授權，點擊授權"
    override val workspacePublicPermNeeded = "需要「所有檔案存取」權限，授權後再點擊一次即可切換"
    override val workspaceExportCurrent = "匯出目前工作區"
    override val workspaceExportDone = "工作區已匯出"
    override val workspaceExportFailed = "工作區匯出失敗："
    override val workspaceManageTitle = "工作區管理"
    override val workspaceManageEntryHint = "預覽檔案、複製、匯入/匯出或刪除工作區"
    override val workspaceImportButton = "匯入工作區 (zip)"
    override val workspaceEmptyList = "暫無工作區"
    override val workspaceCurrentBadge = "目前"
    override val workspacePreviewFiles = "預覽檔案"
    override val workspaceCloneAction = "複製"
    override val workspaceExportAction = "匯出"
    override val workspaceDeleteAction = "刪除"
    override val workspaceCloneDialogTitle = "複製工作區"
    override val workspaceCloneNameLabel = "新工作區名稱"
    override val workspaceDeleteConfirmTitle = "刪除整個工作區"
    override val workspaceDeleteConfirmBody: (String, Int) -> String = { name, count -> "確定永久刪除工作區「$name」及其中的 $count 個檔案嗎？此操作無法復原。" }
    override val workspaceClonedDone: (String) -> String = { name -> "已複製為工作區：$name" }
    override val workspaceDeletedDone: (String) -> String = { name -> "已刪除工作區：$name" }
    override val workspaceImportDone: (String, Int) -> String = { name, count -> "已匯入工作區「$name」（共 $count 個檔案）" }
    override val workspaceImportFailed = "匯入工作區失敗："
    override val workspaceFilesEmpty = "此工作區暫無檔案"
    override val workspaceFileBinaryHint = "此檔案為二進位檔案，暫不支援文字預覽"
    override val workspaceFileTruncatedHint = "檔案較長，已截斷顯示前 200KB 內容"
    override val workspaceFileCopied = "已複製檔案內容"
    override val workspaceSummaryMeta: (Int, String) -> String = { count, size -> "$count 個檔案 · $size" }

    // ===== 45 輪：執行環境（Termux 開通 + SSH 主機管理）=====
    override val execEnvTitle = "執行環境"
    override val execEnvEntryHint = "SSH 主機管理與 Termux 開通狀態"
    override val termuxSectionTitle = "Termux（本機真實命令）"
    override val termuxStatusInstalled = "已安裝"
    override val termuxStatusMissing = "未安裝"
    override val termuxOpenApp = "打開 Termux"
    override val termuxSetupSteps =
        "開通三步：1) 在 Termux 內執行 termux-setup-storage 授儲存權限；2) Termux 設定裡開啟「允許外部應用」；3) 回來點「發送測試命令」驗證"
    override val termuxSendTest = "發送測試命令"
    override val sshSectionTitle = "SSH 主機（遠端電腦/伺服器）"
    override val sshAddHost = "新增主機"
    override val sshEmptyList = "暫無 SSH 主機"
    override val sshAliasLabel = "別名（模型呼叫用，如 mypc）"
    override val sshHostLabel = "主機地址"
    override val sshPortLabel = "埠"
    override val sshUserLabel = "使用者名稱"
    override val sshPasswordLabel = "密碼"
    override val sshTestConnection = "測試連線"
    override val sshDefaultBadge = "預設"
    override val sshTestOk = "連線成功"
    override val sshTestFailed = "連線失敗："
    override val sshHostSaved: (String) -> String = { alias -> "已儲存 SSH 主機：$alias" }
    override val sshAliasDuplicate = "別名已存在"

    // ===== 47 輪：智能體設置獨立頁 + 智能體模式選擇器 =====
    override val agentSettingsTitle = "智能體設置"
    override val agentModeLabel = "模式"
    override val agentModeManageTitle = "模式管理"
    override val agentModeManageHint =
        "標準/開發/檔案/最大/節能為內建模式；自訂模式由智能體經 save_agent_mode 建立，可在此刪除"
    override val agentModeLockedHint = "已開始對話，模式不可更改"
    override val userAgentModeDeleted = "已刪除自訂模式"

    // ===== 56 輪：思考強度 / 思考預設 =====
    override val agentThinkingEffortMenu = "思考強度"
    override val effortDefault = "跟隨預設"
    override val effortOff = "關閉"
    override val effortLow = "低"
    override val effortMedium = "中"
    override val effortHigh = "高"
    override val modeThinkingPresetLabel = "思考預設"
    override val presetFollowDefault = "模式預設"
    override val presetShortDirect = "簡短直接"
    override val presetStandard = "標準平衡"
    override val presetDeepPlan = "深度規劃"
    override val presetPrivatePrefix = "專屬 · "
    override val modePresetBuiltinHint = "內建模式的思考預設由模式定義"

    // ===== 48 輪：技能管理 / 模式管理三級頁 =====
    override val skillManageTitle = "技能管理"
    override val skillManageEntryHint = "已儲存技能的刪除與匯出（SKILL.md）"
    override val skillManageEmpty = "暫無自建/匯入技能：可在對話中讓智能體經 save_skill 建立，或匯入 SKILL.md"
    override val modeManageEntryHint = "自訂模式的刪除與匯出（JSON）"
    override val modeManageEmpty = "暫無自訂模式：可在對話中讓智能體經 save_agent_mode 建立"
    override val skillExported: (String) -> String = { n -> "已匯出技能：$n" }
    override val modeExported: (String) -> String = { n -> "已匯出模式：$n" }
    override val exportFailed = "匯出失敗："
    override val deleteEntryConfirm: (String) -> String = { n -> "確定刪除「$n」？此操作無法復原。" }
}

private val EnUS = object : AppStrings {
    override val appName = "LLMChatMobile"
    override val newConversation = "New chat"
    override val settings = "Settings"
    override val emptyConversations = "No conversations yet"
    override val inputPlaceholder = "Message AI"
    override val send = "Send"
    override val thinking = "Deep thinking"
    override val attachFile = "Attach file"
    override val sessionTokens = "Tokens"
    override val tokenSummary = "Token usage"
    override val inputTokens = "Input tokens"
    override val outputTokens = "Output tokens"
    override val totalTokens = "Total"
    override val tokenHitRateLabel = "Cache hit rate"
    override val tokenCardInput = "Input"
    override val tokenCardOutput = "Output"
    override val thisRoundFormat = "This turn: %1\$d tokens (in %2\$d + out %3\$d)"
    override val rename = "Rename"
    override val renameTitle = "Rename conversation"
    override val cancel = "Cancel"
    override val save = "Save"
    override val back = "Back"
    override val apiConfig = "API configuration"
    override val appearance = "Appearance"
    override val languageSetting = "Language"
    override val provider = "Provider"
    override val custom = "Custom"
    override val baseUrl = "Base URL"
    override val apiKey = "API Key"
    override val model = "Model"
    override val modelHint = "Model name"
    override val systemPrompt = "System prompt"
    override val darkMode = "Dark mode"
    override val lightMode = "Light mode"
    override val simplifiedChinese = "简体中文"
    override val traditionalChinese = "繁體中文"
    override val english = "English (US)"
    override val requestFailed = "Request failed"
    override val loading = "Loading"
    override val expandMenu = "Open menu"
    override val otherSettings = "Other settings"
    override val maxContext = "Max context tokens"
    override val maxOutput = "Max output tokens"
    override val autoCompress = "Auto-compress context"
    override val copy = "Copy"
    override val exportCrashLogs = "Export crash logs"
    override val quote = "Quote"
    override val copied = "Copied"
    override val archive = "Archive"
    override val archivedConversations = "Restore chats"
    override val noArchivedConversations = "No archived chats"
    override val tutorialLabel = "Tutorial"
    override val promptTemplateLibrary = "Prompt templates"
    override val flowTitle = "Chat flow"
    override val flowEmpty = "No messages yet — the flow appears after your first message."
    override val flowTapToSwitch = "Tap to switch"
    override val ttsSection = "Read aloud"
    override val ttsVoiceLabel = "Voice"
    override val ttsVoiceStella = "Stella (female)"
    override val ttsVoiceTide = "Tide (male)"
    override val ttsFailed = "Speech synthesis failed, try again later"
    override val ttsAutoRead = "Auto read new replies"
    override val ttsCostHint = "Auto-read is extremely expensive and drains balance very fast - enable with caution."
    override val ttsEngineLabel = "TTS engine"
    override val ttsEngineDeepseek = "DeepSeek"
    override val ttsEngineQwen = "Qwen"
    override val ttsEngineGlm = "Zhipu GLM"
    override val ttsHintQwen = "Qwen TTS automatically uses the API key of the Qwen provider config; max 600 characters per request"
    override val ttsHintGlm = "GLM TTS automatically uses the API key of the Zhipu GLM provider config; max 1024 characters per request"
    override val ttsMenuSpeak = "Read this reply"
    override val ttsMenuStop = "Stop reading"
    override val netRetryLabel = "Network retries (0-5, 0 = off)"
    override val netRetryHint = "Auto-retries on network errors or rate limits; normal error after the limit"
    override val exportAllData = "Export all data"
    override val importAllData = "Import all data"
    override val backupHint = "Backup includes settings, API configs, conversations & messages, token stats. API keys are NOT exported - re-enter them after import."
    override val importConfirmTitle = "Import backup?"
    override val importConfirmBody = "Importing replaces ALL existing data (conversations, configs, settings). This cannot be undone - consider exporting a backup first."
    override val importConfirmConfirm = "Import & replace"
    override val importRestartTitle = "Import complete"
    override val importRestartBody = "Data restored. Restart the app to apply."
    override val importRestartButton = "Restart now"
    override val netRetryBannerFormat = "Network error, retrying (attempt %1\$d of %2\$d)..."
    override val restore = "Restore"
    override val delete = "Delete"
    override val deleteConfirmTitle = "Delete permanently?"
    override val addConfig = "Add config"
    override val edit = "Edit"
    override val setDefault = "Set default"
    override val defaultLabel = "Default"
    override val noConfig = "No configs"
    override val editConfig = "Edit config"
    override val configName = "Config name"
    override val supportReasoning = "Supports reasoning"
    override val about = "About"
    override val versionLabel = "Version"
    override val developer = "Developer"
    override val githubRepo = "GitHub Repository"
    override val iKnow = "Got it"
    override val testNotice = "Thanks to all users for feedback and support. See the GitHub repo for the latest release and source code."
    override val regenerate = "Regenerate"
    override val agentRegenConfirmTitle = "Re-run agent task"
    override val agentRegenConfirmBody = "Regenerating re-runs the entire agent task from scratch (multiple model calls and tool executions), consuming more tokens and time. Continue?"
    override val editPrompt = "Edit prompt"
    override val editPromptHint = "Leave blank to use the global default prompt"
    override val export = "Export"
    override val exportMarkdown = "Markdown"
    override val exportPlainText = "Plain text"
    override val exportSuccess = "Exported to"
    override val followSystem = "Follow system"
    override val visionUnsupported = "Current model does not support image input"
    override val upload = "Upload"
    override val uploadImage = "Upload image"
    override val imageLimitHint = "Up to 4 images per message"
    override val last1Day = "Last 1 day"
    override val last7Days = "Last 7 days"
    override val welcomeTitle = "Welcome to LLMChatMobile"
    override val welcomeSubtitle = "A lightweight native multi-model AI chat client"
    override val next = "Next"
    override val skip = "Skip"
    override val configApiTitle = "Set up your AI service"
    override val apiGuideText = "1. Go to platform.deepseek.com and sign up\n2. Open the API Keys page and create a new key\n3. Copy the API Key (starts with sk-) and keep it safe\n4. Tap \"I have an API Key\" below to continue"
    override val goDeepSeek = "Go to DeepSeek Platform"
    override val gotApiKey = "I have an API Key"
    override val useOtherProvider = "Use another provider"
    override val verifyConfig = "Verify"
    override val configSuccess = "Configuration successful"
    override val configFail = "Verification failed. Check your API Key, network or balance"
    override val quickGuideTitle = "Quick Start Guide"
    override val guideMarkdown = "## Pick a mode\nChoose from 8 modes when starting a chat: Chat, Work, Code, Roleplay (with quick role-card form), Creative, Custom, DS Web and Legacy. Each mode binds its own style and parameters. Mode locks after your first message; switch reply versions below a response.\n\n## Basic chat\nType and tap the send arrow; replies stream in. Tap the same button again to stop. Long-press any message to copy; long-press your own message to edit and resend.\n\n## Web search & thinking\nUse the Search / Think toggles in the input bar: search cites fresh web results (shows pages found); thinking reveals the reasoning (dimmed, collapsible).\n\n## Multimodal\nTap the paperclip to attach images; vision models can read them.\n\n## Multi-version replies\nRegenerate keeps old answers: all versions stay under one question, switch with the arrows, each version has its own token usage. Long-press your message to edit and resend for a new round.\n\n## Models & API\nTap the model name to switch saved API configs; Settings -> API Config manages multiple profiles (provider / URL / key / model) with per-config context & output limits under Advanced.\n\n## Token stats\nOpen Token Stats at the drawer bottom for totals, daily trends and per-model breakdown.\n\n## Conversations\nOpen the drawer to manage chats: long-press to rename, archive, export Markdown or delete forever; restore archived chats in Settings."
    override val allDone = "All set!"
    override val backToGuide = "Back to guide"
    override val skipHint = "You can still configure the API in Settings later"
    override val searchWeb = "Web search"
    override val searching = "Searching the web..."
    override val searchDone = "Searched the web"
    override val configCustomModel = "Configure custom models"
    override val priceCheap = "Cheap"
    override val priceMedium = "Medium"
    override val priceHigh = "Pricey"
    override val priceVeryHigh = "Very pricey"
    override val searchedPagesFormat = "Searched %d pages"
    override val defaultModeLabel = "Default mode for new chats"
    override val defaultModeOff = "Off (choose when creating)"
    override val defaultModeOffHint = "Choose a mode manually each time"
    override val unnamedConfig = "Unnamed"
    override val crashExported = "Crash log exported"
    override val crashExportFailed = "Crash log export failed"
    override val writeFileFailed = "Cannot write to the selected file"
    override val backupExported = "Backup exported"
    override val backupExportFailed = "Export failed: "
    override val backupImportReadFailed = "Cannot read the selected file"
    override val backupImportFailed = "Import failed: "
    override val backgroundSaveFailed = "Failed to save background image"
    override val cdConversationList = "Conversation list"
    override val cdCloseSearch = "Close search"
    override val cdSend = "Send"
    override val cdStopGenerate = "Stop generating"
    override val advancedOptions = "Advanced"
    override val newConversationTitle = "New chat"
    override val createConversation = "Create chat"
    override val modeUserPromptLabel = "Your extra prompt"
    override val customTemperature = "Temperature (randomness)"
    override val customTopP = "Top P (diversity)"
    override val modeLocked = "Mode is locked after the first message"
    override val promptTruncated = "System prompt too long, truncated automatically"
    override val modeLabel = "Mode"
    override val modeSelectTitle = "Choose a mode"
    override val searchShort = "Search"
    override val thinkingShort = "Think"
    override val errGuideAuth = "Invalid or incorrect API key — please check your API key"
    override val errGuideBalance = "Insufficient balance — please top up at your provider"
    override val errGuideRateLimit = "Rate limit exceeded — slow down or retry later"
    override val errGuideTimeout = "Connection timed out — check network, proxy or API URL"
    override val errGuideNetwork = "No network connection — check your device network"
    override val errGuideUnknown = "Request failed — check your configuration or retry later"
    override val roleplayParenLabel = "Wrap actions, expressions and scene descriptions in parentheses"
    override val modePreviewTitle = "Mode Preview"
    override val modePreviewUserLayer = "User-layer prompt"
    override val modePreviewRoleCard = "Role card"
    override val modePreviewCopy = "Copy all"
    override val modePreviewCopied = "Copied"
    override val searchSettingLabel = "Web search"
    override val searchProxyHint = "DeepSeek uses native web search; other models search via DeepSeek-Flash first, then answer with the current model (message content is additionally sent to DeepSeek)"
    override val userNicknameLabel = "User nickname"
    override val modeExport = "Export"
    override val modeImport = "Import"
    override val modeImportFailed = "Import failed: not a valid mode config file"
    override val aboutDownload = "Download latest APK"
    override val preferencesSetting = "Preferences"
    override val tokenSavingUltimate = "Ultimate"
    override val tokenSavingUltimateWarning = "⚠ Ultimate tier: extreme output and context compression, web search and thinking disabled; messages are only allowed in Economy mode chats. Not recommended unless your balance is nearly empty."
    override val tokenCacheHit = "Cache hit"
    override val colorPresetLabel = "Color preset"
    override val exportJson = "JSON format"
    override val presetLightGroup = "Light presets"
    override val presetDarkGroup = "Dark presets"
    override val presetLightDefault = "Default"
    override val presetLightBlue = "Light blue"
    override val presetLightGreen = "Light green"
    override val presetLightYellow = "Yellow"
    override val presetLightGray = "Light gray"
    override val presetLightPink = "Light pink"
    override val presetDarkDefault = "Default"
    override val presetDarkBlue = "Blue"
    override val presetDarkGreen = "Green"
    override val presetDarkBrown = "Brown"
    override val presetDarkBlack = "Pure black"
    override val presetDarkRed = "Deep red"
    override val backgroundLabel = "Chat background"
    override val pickImage = "Pick image"
    override val clearImage = "Clear"
    override val contextStatsTitle = "Context stats"
    override val contextCapacity = "Context capacity"
    override val contextUsed = "Used"
    override val segMessages = "Messages"
    override val segReasoning = "Reasoning"
    override val segSearch = "Web search"
    override val segSystem = "System prompt"
    override val manualCompressButton = "Compress context"
    override val tokenSavingLabel = "Token saving"
    override val tokenSavingOff = "Off"
    override val tokenSavingOffHint = "No output cap, no context compression"
    override val tokenSavingQuality = "Quality"
    override val tokenSavingQualityHint = "Output ≤4096; compress context at 120k"
    override val tokenSavingMedium = "Medium"
    override val tokenSavingMediumHint = "Output ≤1024; compress context at 50k"
    override val tokenSavingMax = "Max"
    override val tokenSavingMaxHint = "Output ≤256; compress context at 30k; web search and thinking disabled"
    override val creditsButton = "Credits"
    override val creditsTitle = "Credits"
    override val creditsDev = "Developer"
    override val creditsPlan = "Planning"
    override val creditsMainCode = "Main code"
    override val creditsImpl = "Feature implementation"
    override val creditsUiDesign = "UI & design"
    override val creditsMentor = "Development mentoring"
    override val creditsGithub = "GitHub"
    override val hapticFeedbackLabel = "Vibrate on button taps"
    override val contextInjectionLabel = "Auto-inject context info"
    override val contextInjectionHint = "Append current time, region and client info to the system prompt (always on for DS Web mode)"
    override val regionLabel = "Region"
    override val regionPlaceholder = "Follows device; tap to enter a city"
    override val costThisLabel = "This chat"
    override val costTotalLabel = "Total"
    override val searchInConversation = "Search in chat"
    override val searchHint = "Search messages"
    override val searchEmpty = "No matching messages"
    override val compressPreviewBodyFormat = "Keep the last 4 messages; the other %1\$d will be compressed into an AI digest of at most %2\$d characters. Details cannot be recovered. Continue?"
    override val compressConfirmBtn = "Compress"
    override val followSystemHint = "When on, follows system dark mode to switch between the light / dark preset groups"
    override val compressLimitLabel = "Summary size limit (chars)"
    override val compressLimitHint = "Max characters of the AI digest on manual compress, 100~1024 (default 400)"
    override val pinned = "Pin to top"
    override val unpinned = "Unpin"
    override val sectionPinned = "Pinned"
    override val sectionAll = "Chats"
    override val sectionToday = "Today"
    override val section7Days = "Last 7 days"
    override val section30Days = "Last 30 days"
    override val sectionEarlier = "Earlier"
    override val glassLabel = "Glass material"
    override val glassLevelOff = "Off"
    override val glassLevelTranslucent = "Translucent"
    override val glassLevelFrosted = "Frosted"
    override val glassHint = "Translucent: dialogs and drawer become translucent. Frosted: adds live system background blur (needs Android 12+ with system animations on; degrades to translucent when animations are off, in battery saver, or on ROMs without support)"

    // ===== Round 37: Agent pilot =====
    override val agentShort = "Agent"
    override val agentSectionTitle = "Agent features"
    override val agentEnableLabel = "Enable Agent"
    override val agentEnableHint = "When enabled, an \"Agent\" tab appears in the mode dialog: the AI can call the model in a loop and use tools (web search, page reader, workspace file read/write) to finish tasks automatically. Requires a model with Function Calling (DeepSeek V3.2+, GLM, GPT, etc.)."
    override val headedBrowserEnableLabel = "Headed browser"
    override val headedBrowserAutoShowLabel = "Auto-open headed browser"
    override val headedBrowserEnableHint = "When enabled, the agent's browser_read runs in a visible browser: watch navigation and input live, and preview generated pages yourself."
    override val agentMaxIterationsLabel = "Max iterations per task"
    override val agentMaxIterationsHint = "One \"model call + tool execution\" counts as one iteration; the task stops automatically at the limit (loop protection)"
    override fun agentRoundLabel(round: Int) = "Round $round"
    override val agentToolRunning = "Calling…"
    override val agentToolSuccess = "Done"
    override val agentToolFailed = "Failed"
    override val agentToolArgs = "Args"
    override val agentToolResult = "Result"
    override val agentToolNoResult = "(not executed)"
    override val agentStoppedNote = "Stopped manually"
    override val agentTierDisabledHint = "Agent is unavailable while any token-saving tier is on — turn it off in Settings → Other, or switch back to Chat mode"
    override val agentUnsupportedHint = "The current model doesn't seem to support tool calls (Function Calling); the agent loop has stopped. Switch to a supporting model, or switch back to Chat mode in the mode dialog."
    override val agentDisabledHint = "The Agent master switch is off — enable it in Settings → Agent → Enable Agent before using Agent mode"

    // ===== Round 62: Local LLM =====
    override val agentLocalModelHint = "Agent mode requires tool calling, which local models don't support yet — switch to a cloud model, or switch back to Chat mode in the mode dialog"
    override val localModelTitle = "Local models"
    override val localLlmEnableSwitch = "Use local model"
    override val localLlmEnableHint = "Routes regular chats and agent runs to the local model (auto-loads on send; manual load also available)"
    override val localImportButton = "Import GGUF model"
    override val localImportHint = "Pick a .gguf model file on the device (Qwen3 / Gemma / LLaMA and other llama.cpp-supported architectures). Models stay in the app's private storage and are never uploaded. 0.6B–4B models run acceptably on phone CPUs; Q4/Q8 quants recommended."
    override val localImporting = "Importing…"
    override val localImportDone: (String) -> String = { n -> "Imported: $n" }
    override val localCancelImport = "Cancel import"
    override val localModelListTitle = "Models"
    override val localNoModels = "No local models yet. Tap the button above to pick a .gguf file from the device."
    override val localModelCurrent = "Current"
    override val localModelSelect = "Set as current"
    override val localModelLoad = "Load"
    override val localModelUnload = "Unload"
    override val localModelDelete = "Delete"
    override val localEngineStateIdle = "Not loaded"
    override val localEngineStateReady = "Loaded"
    override val localEngineStateLoading = "Loading"
    override val localEngineStateGenerating = "Generating"
    override val localEngineStateError = "Error"
    override val localModelFileMissing = "File missing"
    override val localMetaArch = "Architecture"
    override val localMetaQuant = "Quant"
    override val localMetaCtx = "Context"
    override val localMetaSize = "Size"
    override val localMetaTemplate = "Chat template"
    override val localMetaImportedAt = "Imported"
    override val localCtxSizeTitle = "Context length"
    // Round 64: localCtxAuto removed with the global context-size card
    override val localDeviceInfoTitle = "Device"
    override val localEstRam: (String) -> String = { v -> "Estimated RAM ~$v" }
    override val localAgentNote = "Note: agent runs locally (tool calling via <tool_call> convention since round 63); web tools still need cloud/network. Small 0.6B models may pick tools unreliably — failed blocks degrade to plain text."
    override val localDeleteConfirm: (String) -> String = { n -> "Delete model \"$n\"? The file will be removed from the device and cannot be recovered." }
    override val localChatTemplateBuiltin = "Built-in"
    override val localChatTemplateNone = "None"
    // 63: model menu local section + drawer entry + auto-load hint
    override val localMenuSection = "Local"
    override val localMenuEmptyHint = "Import in sidebar → Local models"
    override val localAutoLoadToast = "Loading local model, first load may take a while…"

    override val localErrLoadFailed = "Failed to load local model"
    override val localErrUnsupportedArch = "Unrecognized model file (corrupt or unsupported architecture)"
    override val localErrContextOverflow = "Content exceeds the local model's context window — shorten the conversation or lower the context size"
    override val localErrOutOfMemory = "Not enough memory — try a smaller quant or lower context size"
    override val localErrFileMissing = "Model file missing — please re-import"
    override val localErrCancelled = "Generation stopped"
    override val localErrUnknown = "Local inference error"
    // Round 64: model edit dialog (rename / context / threads) + SoC device row
    override val localModelEdit = "Edit"
    override val localModelEditTitle = "Edit model"
    override val localModelEditName = "Display name"
    override val localModelEditThreads = "Threads"
    override val localModelEditCtxHint = "Empty = model training context (default)"
    override val localModelEditThreadsHint = "Empty = auto"
    override val localModelEditCtxInvalid = "Context must be at least 256"
    override val localModelEditThreadsInvalid: (Int) -> String = { cores -> "Threads must be 1~$cores" }
    override val localModelReloadNeeded = "Saved — reload the model to apply"
    override val localSocUnknown = "Unknown"
    // Round 64+: advanced JSON params editor
    override val localAdvancedJson = "Advanced JSON params"
    override val localAdvancedJsonConfigured = "configured"
    override val localAdvancedJsonNotConfigured = "not set"
    override val localAdvancedJsonErrorPrefix = "Validation failed: "
    override val localAdvancedJsonRestore = "Restore defaults"
    // ===== Round 41: agent steps timeline =====
    override fun agentStepsHeader(count: Int) = "$count steps executed"
    override fun agentStepsElapsed(seconds: Int): String {
        val m = seconds / 60
        val s = seconds % 60
        return if (m > 0) "elapsed ${m}m ${s}s" else "elapsed ${s}s"
    }
    override val agentStepThinking = "Thinking"
    override val agentStepReport = "Report"
    // ===== Round 53: agent run status bar =====
    override fun statusBarProcessing(done: Int, total: Int) = "$done/$total in progress"
    override fun statusBarDone(done: Int, total: Int) = "$done/$total completed"
    override fun statusBarInterrupted(done: Int, total: Int) = "interrupted at $done/$total"
    override val statusBarRunning = "running"
    override val statusBarInterruptedPlain = "interrupted"
    override fun statusBarFilesChanged(count: Int, added: Int, removed: Int) = "$count file(s) changed +$added −$removed"
    override val statusBarWaitingAnswer = "waiting for you"
    override val statusBarPlanTitle = "Task plan"
    override val statusBarFilesTitle = "Files changed"
    // ===== Round 55: agent final-output attachment cards =====
    override val agentAttachmentTypeImage = "Image"
    override val agentAttachmentTypeCode = "Code"
    override val agentAttachmentViewImage = "View image"
    override val agentAttachmentViewCode = "View code"
    override val agentAttachmentOpenExternal = "Open externally"
    override val agentAttachmentOpen = "Open"
    override fun agentAttachmentTruncated(limit: Int) = "File too large — showing only the first $limit characters"
    override val agentAttachmentLoadFailed = "Failed to load"
    override val agentAttachmentTooLarge = "File too large to open externally"
    override val agentAttachmentOpenFailed = "Failed to open externally"
    override val agentAttachmentNotFound = "File not found or deleted"
    // ===== Round 58: headed browser =====
    override fun browserChipActive(count: Int) = "Browser · $count"
    override val browserToolbarTitle = "Browser"
    override val browserHide = "Minimize"
    override val attachmentOpenInBrowser = "Open in browser"
    override val browserLoadFailed = "Page failed to load"
    override val browserFileTooLarge = "File too large to open in browser"
    // ===== Round 37: mode dialog tabs + agent panel / workspace =====
    override val agentTabChat = "Chat"
    override val agentTabAgent = "Agent"
    override val agentModeHint = "Agent mode: the AI calls the model in a loop and uses tools autonomously — web search (web_search), page reader (web_read), workspace file operations (create/write/read/list/delete). Deep thinking is always on; generated files are written into the selected workspace directory."
    override val agentSkillLabel = "Skills"
    override val agentSkillNone = "None selected"
    override val agentSkillClear = "Clear selection"
    override fun agentSkillMore(count: Int) = "($count selected)"
    override val skillImportButton = "Import skill (.md)"
    override val skillImported = "Imported"
    override val skillImportFailed = "Import failed: cannot parse this file"
    override val skillDeleted = "Deleted"
    override val skillDelete = "Delete"
    override val agentWorkspaceLabel = "Workspace"
    override val agentWorkspacePickerTitle = "Choose workspace"
    override val agentWorkspaceNew = "New workspace"
    override val agentWorkspaceNone = "(no workspace yet)"
    override val agentAskCardTitle = "Agent question"
    override val agentAskSubmit = "Submit answer"
    override val agentAskInputHint = "Type your answer…"
    override val agentAskAnswered = "Answered; task continuing…"
    override val agentAskWaiting = "Waiting for your answer…"
    override val scheduleTaskTitle = "Scheduled agent task"
    override val scheduleTaskEntry = "Scheduled tasks"
    override val scheduleTaskEntryHint = "Schedule one-shot agent tasks that run automatically in the background"
    override val scheduleTaskPromptLabel = "Task (message sent to the agent when due)"
    override val scheduleTaskTimeLabel = "Run at"
    override val scheduleDelay15m = "In 15 minutes"
    override val scheduleDelay1h = "In 1 hour"
    override val scheduleDelayTomorrow8 = "Tomorrow 8:00"
    override val scheduleDelayCustomMin: (Int) -> String = { n -> "In $n min" }
    override val scheduleTaskDone: (String) -> String = { t -> "Task scheduled for $t" }
    override val scheduleTaskFailed = "Failed to schedule: "
    override val scheduleTaskNotifyDone = "Scheduled task finished"
    override val scheduleTaskNotifyFail = "Scheduled task failed"

    // ===== Round 40: workspace storage location =====
    override val workspaceLocationLabel = "Workspace storage location"
    override val workspaceLocPrivate = "App private"
    override val workspaceLocPublic = "Root workspace/"
    override val workspaceLocPrivateHint = "App-private directory: invisible to file managers and removed on uninstall. Export supported"
    override val workspaceLocPublicHint = "Device storage root /workspace/: visible to file managers and kept after uninstall. Requires the \"All files access\" permission"
    override val workspacePublicPermGranted = "Granted"
    override val workspacePublicPermMissing = "Not granted, tap to grant"
    override val workspacePublicPermNeeded = "Requires the \"All files access\" permission — grant it, then tap again to switch"
    override val workspaceExportCurrent = "Export current workspace"
    override val workspaceExportDone = "Workspace exported"
    override val workspaceExportFailed = "Workspace export failed: "
    override val workspaceManageTitle = "Workspace management"
    override val workspaceManageEntryHint = "Preview files, clone, import/export, or delete workspaces"
    override val workspaceImportButton = "Import workspace (zip)"
    override val workspaceEmptyList = "No workspaces yet"
    override val workspaceCurrentBadge = "Current"
    override val workspacePreviewFiles = "Files"
    override val workspaceCloneAction = "Clone"
    override val workspaceExportAction = "Export"
    override val workspaceDeleteAction = "Delete"
    override val workspaceCloneDialogTitle = "Clone workspace"
    override val workspaceCloneNameLabel = "New workspace name"
    override val workspaceDeleteConfirmTitle = "Delete workspace"
    override val workspaceDeleteConfirmBody: (String, Int) -> String = { name, count -> "Permanently delete workspace \"$name\" and its $count file(s)? This cannot be undone." }
    override val workspaceClonedDone: (String) -> String = { name -> "Cloned to workspace: $name" }
    override val workspaceDeletedDone: (String) -> String = { name -> "Deleted workspace: $name" }
    override val workspaceImportDone: (String, Int) -> String = { name, count -> "Imported workspace \"$name\" ($count file(s))" }
    override val workspaceImportFailed = "Failed to import workspace: "
    override val workspaceFilesEmpty = "No files in this workspace"
    override val workspaceFileBinaryHint = "Binary file; text preview is not supported"
    override val workspaceFileTruncatedHint = "File is large; showing first 200KB only"
    override val workspaceFileCopied = "File content copied"
    override val workspaceSummaryMeta: (Int, String) -> String = { count, size -> "$count file(s) · $size" }

    // ===== Round 45: execution environment (Termux setup + SSH hosts) =====
    override val execEnvTitle = "Execution environment"
    override val execEnvEntryHint = "SSH hosts and Termux setup"
    override val termuxSectionTitle = "Termux (real on-device commands)"
    override val termuxStatusInstalled = "Installed"
    override val termuxStatusMissing = "Not installed"
    override val termuxOpenApp = "Open Termux"
    override val termuxSetupSteps =
        "Three setup steps: 1) run termux-setup-storage in Termux to grant storage access; " +
            "2) enable \"Allow external apps\" in Termux settings; " +
            "3) come back and tap \"Send test command\" to verify"
    override val termuxSendTest = "Send test command"
    override val sshSectionTitle = "SSH hosts (remote machines)"
    override val sshAddHost = "Add host"
    override val sshEmptyList = "No SSH hosts yet"
    override val sshAliasLabel = "Alias (used by the agent, e.g. mypc)"
    override val sshHostLabel = "Host"
    override val sshPortLabel = "Port"
    override val sshUserLabel = "Username"
    override val sshPasswordLabel = "Password"
    override val sshTestConnection = "Test connection"
    override val sshDefaultBadge = "Default"
    override val sshTestOk = "Connected"
    override val sshTestFailed = "Connection failed: "
    override val sshHostSaved: (String) -> String = { alias -> "SSH host saved: $alias" }
    override val sshAliasDuplicate = "Alias already exists"

    // ===== Round 47: standalone agent settings page + agent mode selector =====
    override val agentSettingsTitle = "Agent settings"
    override val agentModeLabel = "Mode"
    override val agentModeManageTitle = "Mode management"
    override val agentModeManageHint =
        "Standard/Dev/File/Max/Eco are built-in modes; custom modes are created by the agent via save_agent_mode and can be deleted here"
    override val agentModeLockedHint = "Mode cannot be changed after conversation starts"
    override val userAgentModeDeleted = "Custom mode deleted"

    // ===== Round 56: thinking effort / thinking preset =====
    override val agentThinkingEffortMenu = "Thinking effort"
    override val effortDefault = "Follow default"
    override val effortOff = "Off"
    override val effortLow = "Low"
    override val effortMedium = "Medium"
    override val effortHigh = "High"
    override val modeThinkingPresetLabel = "Thinking preset"
    override val presetFollowDefault = "Mode preset"
    override val presetShortDirect = "Short & direct"
    override val presetStandard = "Balanced"
    override val presetDeepPlan = "Deep planning"
    override val presetPrivatePrefix = "Private · "
    override val modePresetBuiltinHint = "Built-in modes have fixed thinking presets"

    // ===== Round 48: skill / mode management sub-pages =====
    override val skillManageTitle = "Skill management"
    override val skillManageEntryHint = "Delete or export saved skills (SKILL.md)"
    override val skillManageEmpty = "No custom or imported skills yet: ask the agent to create one via save_skill, or import a SKILL.md"
    override val modeManageEntryHint = "Delete or export custom modes (JSON)"
    override val modeManageEmpty = "No custom modes yet: ask the agent to create one via save_agent_mode"
    override val skillExported: (String) -> String = { n -> "Skill exported: $n" }
    override val modeExported: (String) -> String = { n -> "Mode exported: $n" }
    override val exportFailed = "Export failed: "
    override val deleteEntryConfirm: (String) -> String = { n -> "Delete \"$n\"? This cannot be undone." }
}

fun stringsFor(language: AppLanguage): AppStrings = when (language) {
    AppLanguage.SIMPLIFIED_CHINESE -> ZhCN
    AppLanguage.TRADITIONAL_CHINESE -> ZhTW
    AppLanguage.ENGLISH -> EnUS
}

val LocalAppStrings: ProvidableCompositionLocal<AppStrings> = staticCompositionLocalOf { ZhCN }
