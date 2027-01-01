package com.bamboomosaic.llmchat.core.domain

import kotlinx.coroutines.flow.Flow

/** 应用主题模式。首次启动默认深色。SYSTEM = 跟随系统。 */
enum class ThemeMode { DARK, LIGHT, SYSTEM }

/** 应用语言，切换后界面文案与 AI 回复语言同步。 */
enum class AppLanguage(val tag: String) {
    SIMPLIFIED_CHINESE("zh-CN"),
    TRADITIONAL_CHINESE("zh-TW"),
    ENGLISH("en-US");

    companion object {
        fun fromTag(tag: String?): AppLanguage =
            entries.firstOrNull { it.tag == tag } ?: SIMPLIFIED_CHINESE
    }
}

/** AI 供应商预设。 */
data class ProviderPreset(
    val id: String,
    val displayName: String,
    val baseUrl: String,
    val models: List<String>,
    /** 该供应商的预设模型是否默认支持"深度思考"。 */
    val supportReasoning: Boolean = false,
)

object Providers {
    const val CUSTOM = "custom"

    val all: List<ProviderPreset> = listOf(
        ProviderPreset(
            id = CUSTOM,
            displayName = "自定义",
            baseUrl = "",
            models = emptyList(),
        ),
        ProviderPreset(
            id = "deepseek",
            displayName = "DeepSeek",
            baseUrl = "https://api.deepseek.com",
            models = listOf("deepseek-flash", "deepseek-v4-pro"),
            supportReasoning = true,
        ),
        ProviderPreset(
            id = "openai",
            displayName = "OpenAI ChatGPT",
            baseUrl = "https://api.openai.com/v1",
            models = listOf("gpt-6.2-astra", "gpt-6-astra", "gpt-6.1-sol", "gpt-6-luna"),
            supportReasoning = true,
        ),
        ProviderPreset(
            id = "glm",
            displayName = "智谱 GLM",
            baseUrl = "https://open.bigmodel.cn/api/paas/v4",
            models = listOf("glm-5.3", "glm-5.3-flash"),
            supportReasoning = true,
        ),
        ProviderPreset(
            id = "ollama",
            displayName = "Ollama",
            baseUrl = "http://localhost:11434/v1",
            models = emptyList(),
        ),
        ProviderPreset(
            id = "qwen",
            displayName = "通义千问",
            baseUrl = "https://dashscope.aliyuncs.com/compatible-mode/v1",
            models = listOf("qwen3.8-max", "qwen-plus", "qwen-turbo"),
        ),
        ProviderPreset(
            id = "moonshot",
            displayName = "Moonshot Kimi",
            baseUrl = "https://api.moonshot.cn/v1",
            models = listOf("kimi-k3.1", "kimi-k3.1-turbo"),
            supportReasoning = true,
        ),
    )

    fun find(id: String): ProviderPreset = all.firstOrNull { it.id == id } ?: all.first()

    /**
     * 支持视觉（多模态）的模型集合。图片走 OpenAI 通用 content 数组格式
     * （{"type":"image_url",...}），下列模型（GLM/Qwen/Kimi/GPT 兼容接口）均可识别。
     * DeepSeek 实际可用模型中仅 deepseek-flash 支持 image 输入。
     */
    val visionModels: Set<String> = setOf(
        "deepseek-flash",
        // 智谱 GLM：5.3 全系支持视觉
        "glm-5.3", "glm-5.3-flash",
        // 通义千问：max / plus 支持视觉
        "qwen3.8-max", "qwen-plus",
        // Kimi K3.1 支持视觉
        "kimi-k3.1",
        // OpenAI GPT：Astra / Sol / Luna 支持视觉（gpt-6-astra 为现预设模型名）
        "gpt-6.2-astra", "gpt-6-astra", "gpt-6.1-sol", "gpt-6-luna",
    )

    fun supportsVision(model: String): Boolean = model in visionModels
}

/** 应用设置：提示词、模型、API 端点、主题、语言、思考模式。 */
data class AppSettings(
    val systemPrompt: String,
    val model: String,
    val baseUrl: String,
    val apiKey: String,
    val providerId: String = "deepseek",
    val themeMode: ThemeMode = ThemeMode.DARK,
    val language: AppLanguage = AppLanguage.SIMPLIFIED_CHINESE,
    val thinkingEnabled: Boolean = false,
    /** 联网搜索开关（仅 DeepSeek 支持）。 */
    val searchEnabled: Boolean = false,
    val maxContextTokens: Int = DEFAULT_MAX_CONTEXT_TOKENS,
    val maxOutputTokens: Int = DEFAULT_MAX_OUTPUT_TOKENS,
    val autoCompressEnabled: Boolean = true,
    /** 新对话默认模式 ID；"off" = 禁用（新建时手动选择）。 */
    val defaultModeId: String = "off",
    /** 自动注入环境信息开关（ds_web 强制开启，无视此开关）。 */
    val contextInjectionEnabled: Boolean = true,
    /** 省 Token 档位：0=关 1=质量 2=中等 3=最大。 */
    val tokenSavingLevel: Int = 0,
    /** 角色扮演模式：动作神态环境描写统一用（）包裹。 */
    val roleplayParenRule: Boolean = true,
    /** 用户称呼（可选）；非空时注入环境上下文，DS 网页版模式除外。 */
    val userNickname: String = "",
    /** 20 轮：聊天页面自定义背景图（应用内文件路径；空 = 默认背景）。 */
    val backgroundImageUri: String = "",
    /** 31 轮：预设流光背景 ID（空 = 无预设，回退自定义图片或默认背景；非空时优先于背景图）。 */
    val backgroundPreset: String = "",
    /** 20 轮：UI 配色预设 ID。22 轮起 id 自带 light_/dark_ 前缀；跟随系统关闭时为生效值。 */
    val colorPreset: String = "dark_default",
    /** 23 轮：跟随系统明暗——开启时按系统深浅在浅色/深色两组预设间按位置配对切换（默认↔默认、黄↔棕…）。 */
    val followSystemTheme: Boolean = false,
    /** 23 轮：手动压缩摘要的字数上限（100~1024，默认 400）。 */
    val compressSummaryLimit: Int = 400,
    /** 25 轮：玻璃材质档位 0=关 1=半透明 2=毛玻璃（毛玻璃需设备支持系统模糊）。 */
    val glassLevel: Int = 0,
    /** 27 轮：语音朗读（DeepSeek TTS）入口显示开关。 */
    val ttsEnabled: Boolean = true,
    /** 27 轮：TTS 音色（DeepSeek voice_id：stella=海星女声 / tide=暗潮男声）。 */
    val ttsVoice: String = "stella",
    /** 27 轮修正：AI 回复完成后自动朗读（默认关——DeepSeek TTS 按字符计费，长回复消耗明显）。 */
    val ttsAutoRead: Boolean = false,
    /** 28 轮：网络 / 429 自动重试次数（29 轮起固定 3 次，不再提供设置项）。 */
    val netRetryCount: Int = 3,
    /** 29 轮：TTS 朗读引擎（deepseek / qwen / glm）。 */
    val ttsProvider: String = "deepseek",
    /** 29 轮：通义千问 TTS 音色（预置如 Cherry/Serena/Ethan，大小写敏感）。 */
    val ttsVoiceQwen: String = "Cherry",
    /** 29 轮：智谱 GLM TTS 音色（预置 tongtong/chuichui…）。 */
    val ttsVoiceGlm: String = "tongtong",
    // ===== 37 轮（Agent 试点）56 轮：agent 已是核心功能，总开关默认开（老用户显式关过的仍为关）=====
    /** Agent 功能总开关（默认开；显式关闭过的用户保持关闭。关闭时输入栏不出现 Agent 开关）。 */
    val agentEnabled: Boolean = true,
    /** Agent 单次任务最大迭代轮次（1~100，默认 100）。 */
    val agentMaxIterations: Int = 100,
    /** 58 轮：有头浏览器开关（默认关——开启后 agent 的 browser_read 路由到可见 WebView 实时执行）。 */
    val headedBrowserEnabled: Boolean = false,
    /** 61 轮：有头浏览器自动弹出（默认关——agent 调 browser_read 时浮层不自动弹出，经「浏览器」chip 手动调出）。 */
    val headedBrowserAutoShow: Boolean = false,
    /** 60 轮：按钮点击震动反馈（发送/输入栏工具行/状态栏 chips/附件卡/有头浏览器控件/ask_user 选项），默认开。 */
    val hapticFeedbackEnabled: Boolean = true,
    // ===== 62 轮：本地 LLM（llama.cpp CPU 推理，导入制 GGUF）=====
    /** 本地模型分流开关（开 + 已选模型 + 已加载时普通对话走本地引擎，否则照常云端）。 */
    val localLlmEnabled: Boolean = false,
    /** 当前选中的本地模型注册 id（空 = 未选）。64 轮：上下文/线程改存 LocalModelInfo 逐模型字段。 */
    val localLlmModelId: String = "",
) {
    companion object {
        const val DEFAULT_MODEL = "deepseek-flash"
        const val DEFAULT_BASE_URL = "https://api.deepseek.com"
        const val DEFAULT_API_KEY = ""
        const val DEFAULT_MAX_CONTEXT_TOKENS = 1_000_000
        const val DEFAULT_MAX_OUTPUT_TOKENS = 4096
        const val DEFAULT_MODE_OFF = "off"

        /** 各语言的默认系统提示词（systemPrompt 为空时使用）。 */
        fun defaultSystemPrompt(language: AppLanguage): String = when (language) {
            AppLanguage.SIMPLIFIED_CHINESE -> "你是一个乐于助人的 AI 助手，请用简体中文回答。"
            AppLanguage.TRADITIONAL_CHINESE -> "你是一個樂於助人的 AI 助手，請用繁體中文回答。"
            AppLanguage.ENGLISH -> "You are a helpful AI assistant. Always respond in English."
        }
    }
}

/** 设置仓储，ViewModel 只注入此接口。 */
interface SettingsRepository {
    fun observeSettings(): Flow<AppSettings>

    /** 当前选中的 API 配置 id；0 表示尚未选择（用默认配置兜底）。 */
    fun observeCurrentConfigId(): Flow<Long>

    suspend fun setCurrentConfigId(id: Long)

    /** 是否首次启动（用于欢迎弹窗）。 */
    fun observeFirstLaunch(): Flow<Boolean>

    suspend fun setFirstLaunchDone()

    suspend fun setSystemPrompt(value: String)
    suspend fun setModel(value: String)
    suspend fun setBaseUrl(value: String)
    suspend fun setApiKey(value: String)
    suspend fun setProvider(providerId: String)
    suspend fun setThemeMode(mode: ThemeMode)
    suspend fun setLanguage(language: AppLanguage)
    suspend fun setThinkingEnabled(enabled: Boolean)
    suspend fun setSearchEnabled(enabled: Boolean)
    suspend fun setMaxContextTokens(value: Int)
    suspend fun setMaxOutputTokens(value: Int)
    suspend fun setAutoCompressEnabled(enabled: Boolean)

    /** 新对话默认模式（"off" = 禁用）。 */
    suspend fun setDefaultModeId(modeId: String)

    /** 自动注入环境信息开关。 */
    suspend fun setContextInjectionEnabled(enabled: Boolean)

    /** 省 Token 档位（0-3）。 */
    suspend fun setTokenSavingLevel(level: Int)

    /** 角色扮演模式括号规则开关。 */
    suspend fun setRoleplayParenRule(enabled: Boolean)

    /** 用户称呼（可选，留空不注入）。 */
    suspend fun setUserNickname(value: String)

    /** 20 轮：聊天页自定义背景图（应用内路径；空串 = 使用默认背景）。 */
    suspend fun setBackgroundImageUri(value: String)

    /** 31 轮：预设流光背景 ID（空串 = 无预设）。 */
    suspend fun setBackgroundPreset(value: String)

    /** 20 轮：UI 配色预设 ID。 */
    suspend fun setColorPreset(value: String)

    /** 23 轮：跟随系统明暗开关。 */
    suspend fun setFollowSystemTheme(value: Boolean)

    /** 23 轮：手动压缩摘要字数上限。 */
    suspend fun setCompressSummaryLimit(value: Int)

    /** 25 轮：玻璃材质档位（0/1/2）。 */
    suspend fun setGlassLevel(value: Int)

    /** 27 轮：语音朗读开关。 */
    suspend fun setTtsEnabled(enabled: Boolean)

    /** 27 轮：TTS 音色（stella / tide）。 */
    suspend fun setTtsVoice(voiceId: String)

    /** 27 轮修正：自动朗读开关。 */
    suspend fun setTtsAutoRead(enabled: Boolean)

    /** 29 轮：TTS 朗读引擎（deepseek / qwen / glm）。 */
    suspend fun setTtsProvider(providerId: String)

    /** 29 轮：通义千问 TTS 音色。 */
    suspend fun setTtsVoiceQwen(voiceId: String)

    /** 29 轮：智谱 GLM TTS 音色。 */
    suspend fun setTtsVoiceGlm(voiceId: String)

    // ===== 37 轮（Agent 试点）=====
    /** Agent 功能总开关。 */
    suspend fun setAgentEnabled(enabled: Boolean)

    /** Agent 单次任务最大迭代轮次（1~100）。 */
    suspend fun setAgentMaxIterations(value: Int)

    /**
     * 58 轮：有头浏览器开关（browser_read 路由到可见 WebView 实时执行）。
     * 接口层给默认空实现——真实现只在 SettingsStore；兼容 core/agent 测试 Fake
     * （逐方法显式枚举，新增抽象成员会破坏其编译，此处刻意不设为 abstract）。
     */
    suspend fun setHeadedBrowserEnabled(enabled: Boolean) { /* no-op 默认，见 KDoc */ }

    /** 61 轮：有头浏览器自动弹出开关（默认关）。 */
    suspend fun setHeadedBrowserAutoShow(enabled: Boolean) { /* no-op 默认，见 KDoc */ }

    /**
     * 60 轮：按钮点击震动反馈开关（偏好设置页，默认开）。
     * 接口层给默认空实现，同 setHeadedBrowserEnabled 口径（兼容 core/agent 测试 Fake）。
     */
    suspend fun setHapticFeedbackEnabled(enabled: Boolean) { /* no-op 默认，见 KDoc */ }

    // ===== 62 轮：本地 LLM（全部 no-op 默认，口径同上——真实现只在 SettingsStore）=====

    /** 本地模型分流开关。 */
    suspend fun setLocalLlmEnabled(enabled: Boolean) { /* no-op 默认，见 KDoc */ }

    /** 当前选中的本地模型 id（空串 = 未选）。 */
    suspend fun setLocalLlmModelId(id: String) { /* no-op 默认，见 KDoc */ }

    // 64 轮：62 轮的全局 localLlmContextSize 随「按模型编辑上下文/线程」制移除——
    // 上下文改为 LocalModelInfo.ctxOverride 逐模型管理（null = llama.cpp 默认=训练上下文全量），
    // DataStore 残留键 local_llm_context_size 无人读写无副作用

    /** 本地模型注册表（导入记录；文件状态在 UI 层即时核对）。 */
    fun observeLocalModels(): kotlinx.coroutines.flow.Flow<List<LocalModelInfo>> =
        kotlinx.coroutines.flow.flowOf(emptyList())

    /** 覆盖保存本地模型注册表（导入/删除/改名改参数时整表覆写）。 */
    suspend fun setLocalModels(models: List<LocalModelInfo>) { /* no-op 默认，见 KDoc */ }

    // ===== 37 轮：智能体工作区 =====
    /** 全局默认工作区名（空 = 尚未创建，首次使用智能体时自动建「工作区1」）。 */
    fun observeAgentWorkspace(): kotlinx.coroutines.flow.Flow<String>

    suspend fun setAgentWorkspace(name: String)

    /** 会话绑定的工作区名流（null = 未绑定，回退全局默认）。 */
    fun observeAgentWorkspaceFor(conversationId: String): kotlinx.coroutines.flow.Flow<String?>

    /** 绑定/改绑会话的工作区；name = null 清除绑定。 */
    suspend fun setAgentWorkspaceFor(conversationId: String, name: String?)

    // ===== 40 轮：智能体工作区存储位置 =====
    /** 工作区根目录位置流（"private" = 应用私有 filesDir/workspaces；"public" = 设备存储根 /workspace）。 */
    fun observeWorkspaceLocation(): kotlinx.coroutines.flow.Flow<String>

    /** 写入工作区存储位置；只接受 "private" / "public"，其他值忽略（写入口径化）。 */
    suspend fun setWorkspaceLocation(value: String)

    // ===== 39 轮：智能体内置技能（模式同工作区：全局默认 + 会话级绑定）=====
    /** 全局默认技能 id（空 = 未设置，回退 "default"）。 */
    fun observeAgentSkill(): kotlinx.coroutines.flow.Flow<String>

    suspend fun setAgentSkill(id: String)

    /** 会话绑定的技能 id 流（null = 未绑定，回退全局默认）。 */
    fun observeAgentSkillFor(conversationId: String): kotlinx.coroutines.flow.Flow<String?>

    /** 绑定/改绑会话的技能；id = null 清除绑定。 */
    suspend fun setAgentSkillFor(conversationId: String, id: String?)

    // ===== 40 轮：智能体技能多选（双键模式同工作区，值为逗号连接的技能 id 列表）=====
    /** 全局默认多选技能 id 列表（空 = 未启用任何技能）。 */
    fun observeAgentSkills(): kotlinx.coroutines.flow.Flow<List<String>>

    /** 写全局默认多选技能列表（空列表 = 未启用；写入一律走新键）。 */
    suspend fun setAgentSkills(ids: List<String>)

    /** 会话绑定的多选技能 id 列表流（空 = 未绑定，回退全局默认）。 */
    fun observeAgentSkillsFor(conversationId: String): kotlinx.coroutines.flow.Flow<List<String>>

    /** 写会话绑定的多选技能列表（空列表 = 清除该会话技能选择）。 */
    suspend fun setAgentSkillsFor(conversationId: String, ids: List<String>)

    // ===== 45 轮：SSH 预置主机（「执行环境」设置页；exec_ssh 工具数据源）=====
    /** SSH 预置主机列表（读出为明文；密码在存储层按实现决定加密）。 */
    fun observeSshHosts(): kotlinx.coroutines.flow.Flow<List<SshHostConfig>>

    /** 覆盖保存 SSH 预置主机列表。 */
    suspend fun setSshHosts(hosts: List<SshHostConfig>)

    // ===== 47 轮：智能体模式 =====
    /** 全局默认智能体模式 id（standard/dev/file/max/econ 或 user:<uuid>）。 */
    fun observeAgentMode(): kotlinx.coroutines.flow.Flow<String>

    /** 会话绑定智能体模式（跟随上下文，对话开始后不可改）。 */
    fun observeAgentModeFor(conversationId: String): kotlinx.coroutines.flow.Flow<String?>

    /** 设置全局默认智能体模式。 */
    suspend fun setAgentMode(modeId: String)

    /** 设置会话绑定智能体模式（空串 = 清除该会话绑定，回退全局默认）。 */
    suspend fun setAgentModeFor(conversationId: String, modeId: String)

    /** 用户 DIY 智能体模式列表（智能体经 save_agent_mode 创建）。 */
    fun observeUserAgentModes(): kotlinx.coroutines.flow.Flow<List<UserAgentMode>>

    /** 覆盖保存用户 DIY 智能体模式列表。 */
    suspend fun setUserAgentModes(modes: List<UserAgentMode>)

    // ===== 56 轮修复：内置模式思考预设的用户覆盖（内置预设原本由 core ModeDef 定死不可选）=====
    /** 56 轮修复：内置模式思考预设的用户覆盖（modeId → presetId，覆盖存储空串=清除回退内置默认）。 */
    suspend fun setModeThinkingPresetOverride(modeId: String, presetId: String)

    /** 56 轮修复：内置模式思考预设覆盖表（无覆盖的 id 不在 map 里）。 */
    suspend fun modeThinkingPresetOverrides(): Map<String, String>

    /** 56 轮修复：内置模式思考预设覆盖表流（ChatViewModel StateFlow 数据源；无覆盖的 id 不在 map 里）。 */
    fun observeModeThinkingPresetOverrides(): kotlinx.coroutines.flow.Flow<Map<String, String>>

    // 56 轮：上轮的思考方式/思考强度 4 个双写方法已随「思考预设」制废弃删除——
    // 思考偏好收敛为模式规则（UserAgentMode.thinkingPreset / 内置模式 ThinkingPresets），
    // 不再有全局/会话级独立键

    /** 28 轮：会话草稿（空串清除）。 */
    suspend fun setDraft(conversationId: String, text: String)

    suspend fun getDraft(conversationId: String): String

    /**
     * 27 轮修正：大版本更新公告（已完成后首次运行时观察）——
     * 大版本段（major.minor）变化返回 true；首次引导本身不看这个。
     */
    fun observeMajorVersionChanged(): Flow<Boolean>

    /** 27 轮修正：关闭更新公告后记录当前大版本段。 */
    suspend fun markMajorVersionNoticeSeen()

    /** 模式模板记忆：每个模式下用户最后一次填写的用户提示词。 */
    fun observeModeUserPrompt(modeId: String): kotlinx.coroutines.flow.Flow<String?>

    suspend fun setModeUserPrompt(modeId: String, prompt: String?)

    /** 自定义模式缓存的参数。 */
    fun observeModeCustomParams(modeId: String): kotlinx.coroutines.flow.Flow<Pair<Float, Float>?>

    suspend fun setModeCustomParams(modeId: String, temperature: Float, topP: Float)
}
