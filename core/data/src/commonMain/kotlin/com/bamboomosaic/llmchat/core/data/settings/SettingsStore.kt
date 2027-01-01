package com.bamboomosaic.llmchat.core.data.settings

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import com.bamboomosaic.llmchat.core.data.ApiKeyCrypto
import com.bamboomosaic.llmchat.core.domain.AppLanguage
import com.bamboomosaic.llmchat.core.domain.AppSettings
import com.bamboomosaic.llmchat.core.domain.LocalModelInfo
import com.bamboomosaic.llmchat.core.domain.SettingsRepository
import com.bamboomosaic.llmchat.core.domain.SshHostConfig
import com.bamboomosaic.llmchat.core.domain.ThemeMode
import com.bamboomosaic.llmchat.core.domain.UserAgentMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

/**
 * 系统是否深色模式（桌面端第 2 轮抽象）。
 * Android：读取 uiMode 夜间掩码；Desktop：本轮恒为 false（桌面 UI 暂固定深色，TODO 跟随系统）。
 */
expect fun isSystemDarkMode(): Boolean

/** 当前应用版本名（桌面端第 2 轮抽象；Android=packageInfo.versionName，Desktop=TODO 打包后接 jpackage 版本）。 */
expect fun appVersionName(): String

/** 用 DataStore Preferences 保存全部配置项（dataStore 实例由各端工厂提供）。 */
class SettingsStore(
    private val dataStore: DataStore<Preferences>,
) : SettingsRepository {

    private val systemPromptKey = stringPreferencesKey("system_prompt")
    private val modelKey = stringPreferencesKey("model")
    private val baseUrlKey = stringPreferencesKey("base_url")
    private val apiKeyKey = stringPreferencesKey("api_key")
    private val providerKey = stringPreferencesKey("provider_id")
    private val themeModeKey = stringPreferencesKey("theme_mode")
    private val languageKey = stringPreferencesKey("language")
    private val thinkingKey = booleanPreferencesKey("thinking_enabled")
    private val searchKey = booleanPreferencesKey("search_enabled")
    private val maxContextKey = intPreferencesKey("max_context_tokens")
    private val maxOutputKey = intPreferencesKey("max_output_tokens")
    private val autoCompressKey = booleanPreferencesKey("auto_compress_enabled")
    private val currentConfigIdKey = longPreferencesKey("current_config_id")
    private val firstLaunchKey = booleanPreferencesKey("is_first_launch")
    // 26 轮：完成引导时记录的大版本段（major.minor，如 "0.6"）——大版本变化才重新引导
    private val onboardVersionKey = stringPreferencesKey("onboard_version")
    private val defaultModeIdKey = stringPreferencesKey("default_mode_id")
    private val contextInjectionKey = booleanPreferencesKey("context_injection_enabled")
    private val tokenSavingKey = intPreferencesKey("token_saving_level")
    private val roleplayParenKey = booleanPreferencesKey("roleplay_paren_rule")
    private val userNicknameKey = stringPreferencesKey("user_nickname")
    private val backgroundImageUriKey = stringPreferencesKey("background_image_uri")
    /** 31 轮：预设流光背景 ID。 */
    private val backgroundPresetKey = stringPreferencesKey("background_preset")
    private val colorPresetKey = stringPreferencesKey("color_preset")
    // 23 轮：跟随系统 + 配对索引（浅色组与深色组按位置一一配对：0=默认对默认…5=浅粉对深红）
    private val followSystemKey = booleanPreferencesKey("follow_system_theme")
    private val colorPresetPairKey = intPreferencesKey("color_preset_pair")
    private val compressSummaryLimitKey = intPreferencesKey("compress_summary_limit")
    private val glassLevelKey = intPreferencesKey("glass_level")
    // 27 轮：语音朗读（DeepSeek TTS）
    private val ttsEnabledKey = booleanPreferencesKey("tts_enabled")
    private val ttsVoiceKey = stringPreferencesKey("tts_voice")
    private val ttsAutoReadKey = booleanPreferencesKey("tts_auto_read")
    private val netRetryCountKey = intPreferencesKey("net_retry_count")
    // 29 轮：多引擎 TTS——引擎选择 + 各引擎音色独立记忆
    private val ttsProviderKey = stringPreferencesKey("tts_provider")
    private val ttsVoiceQwenKey = stringPreferencesKey("tts_voice_qwen")
    private val ttsVoiceGlmKey = stringPreferencesKey("tts_voice_glm")
    private val legacyExperimentalGlassKey = booleanPreferencesKey("experimental_glass")
    // 37 轮：Agent 试点——总开关 + 最大迭代轮次
    private val agentEnabledKey = booleanPreferencesKey("agent_enabled")
    private val agentMaxIterationsKey = intPreferencesKey("agent_max_iterations")
    // 58 轮：有头浏览器——agent 的 browser_read 路由到可见 WebView 实时执行
    private val headedBrowserEnabledKey = booleanPreferencesKey("headed_browser_enabled")
    // 61 轮：有头浏览器自动弹出（默认关——不弹出时经「浏览器」chip 手动调出）
    private val headedBrowserAutoShowKey = booleanPreferencesKey("headed_browser_auto_show")
    // 60 轮：按钮点击震动反馈（默认开）
    private val hapticFeedbackEnabledKey = booleanPreferencesKey("haptic_feedback_enabled")
    // 62 轮：本地 LLM——分流开关 / 当前模型 id / 模型注册表（JSON，模式同 ssh_hosts_json）
    // 64 轮：local_llm_context_size 键废弃（上下文/线程改存 LocalModelInfo 逐模型字段；残留键无人读写无副作用）
    private val localLlmEnabledKey = booleanPreferencesKey("local_llm_enabled")
    private val localLlmModelIdKey = stringPreferencesKey("local_llm_model_id")
    private val localModelsJsonKey = stringPreferencesKey("local_models_json")
    // 37 轮：智能体工作区——全局默认 + 会话级绑定（agent_ws_conv_<id>，不新增数据库迁移）
    private val agentWorkspaceKey = stringPreferencesKey("agent_workspace")
    // 40 轮：智能体工作区存储位置（"private" = 应用私有 / "public" = 设备存储根 /workspace）
    private val workspaceLocationKey = stringPreferencesKey("workspace_location")
    // 39 轮：智能体内置技能——全局默认 + 会话级绑定（agent_skill_conv_<id>，命名模式同工作区）
    private val agentSkillKey = stringPreferencesKey("agent_skill")
    // 40 轮：智能体技能多选——agent_skills / agent_skills_conv_<id>，值为逗号连接的技能 id 列表
    private val agentSkillsKey = stringPreferencesKey("agent_skills")
    // 45 轮：SSH 预置主机列表（JSON 数组；密码经 ApiKeyCrypto 加密后入 JSON，Android = Keystore AES-GCM）
    private val sshHostsKey = stringPreferencesKey("ssh_hosts_json")
    // 47 轮：智能体模式——全局默认 + 会话级绑定（agent_mode_conv_<id>，命名模式照抄工作区/技能）
    private val agentModeKey = stringPreferencesKey("agent_mode")
    private val agentModeConvPrefix = "agent_mode_conv_"
    // 47 轮：用户 DIY 智能体模式列表（JSON 数组；name/prompt 非敏感，随备份导出，同技能多选级别）
    private val agentModesUserKey = stringPreferencesKey("agent_modes_user_json")
    // 56 轮：上轮的思考方式 / 思考强度全局+会话级 4 个键已随「思考预设」制废弃删除——
    // 思考偏好收敛为模式规则（UserAgentMode.thinkingPreset），残留键留在 DataStore 中无人读写，无副作用
    // 56 轮修复：内置模式思考预设的用户覆盖表（单 JSON map 键：modeId → presetId，空串=清除回退内置默认）
    private val modePresetOverridesKey = stringPreferencesKey("mode_thinking_preset_overrides_json")

    override fun observeSettings(): Flow<AppSettings> = dataStore.data.map { prefs ->
        val language = AppLanguage.fromTag(prefs[languageKey])
        AppSettings(
            // 未显式设置过提示词时，按当前语言给默认值，实现"AI 语言跟随界面语言"
            systemPrompt = prefs[systemPromptKey] ?: AppSettings.defaultSystemPrompt(language),
            model = prefs[modelKey] ?: AppSettings.DEFAULT_MODEL,
            baseUrl = prefs[baseUrlKey] ?: AppSettings.DEFAULT_BASE_URL,
            apiKey = prefs[apiKeyKey] ?: AppSettings.DEFAULT_API_KEY,
            providerId = prefs[providerKey] ?: "deepseek",
            themeMode = runCatching { ThemeMode.valueOf(prefs[themeModeKey] ?: "") }
                .getOrDefault(ThemeMode.DARK),
            language = language,
            thinkingEnabled = prefs[thinkingKey] ?: false,
            searchEnabled = prefs[searchKey] ?: false,
            maxContextTokens = prefs[maxContextKey] ?: AppSettings.DEFAULT_MAX_CONTEXT_TOKENS,
            maxOutputTokens = prefs[maxOutputKey] ?: AppSettings.DEFAULT_MAX_OUTPUT_TOKENS,
            autoCompressEnabled = prefs[autoCompressKey] ?: true,
            defaultModeId = prefs[defaultModeIdKey] ?: "off",
            contextInjectionEnabled = prefs[contextInjectionKey] ?: true,
            tokenSavingLevel = prefs[tokenSavingKey] ?: 0,
            roleplayParenRule = prefs[roleplayParenKey] ?: true,
            userNickname = prefs[userNicknameKey] ?: "",
            backgroundImageUri = prefs[backgroundImageUriKey] ?: "",
            backgroundPreset = prefs[backgroundPresetKey] ?: "",
            colorPreset = effectiveColorPreset(prefs),
            followSystemTheme = prefs[followSystemKey] ?: false,
            compressSummaryLimit = prefs[compressSummaryLimitKey] ?: 400,
            glassLevel = run {
                prefs[glassLevelKey]?.let { return@run it.coerceIn(0, 2) }
                // 25 轮迁移：旧实验开关 true = 半透明档
                if (prefs[legacyExperimentalGlassKey] == true) 1 else 0
            },
            ttsEnabled = prefs[ttsEnabledKey] ?: true,
            ttsVoice = prefs[ttsVoiceKey]?.takeIf { it == "stella" || it == "tide" } ?: "stella",
            ttsAutoRead = prefs[ttsAutoReadKey] ?: false,
            // 29 轮：重试次数固定 3 次（自定义设置项已移除，历史存储值不再生效）
            netRetryCount = 3,
            ttsProvider = prefs[ttsProviderKey]?.takeIf { it == "deepseek" || it == "qwen" || it == "glm" }
                ?: "deepseek",
            ttsVoiceQwen = prefs[ttsVoiceQwenKey]?.takeIf { it.isNotBlank() } ?: "Cherry",
            ttsVoiceGlm = prefs[ttsVoiceGlmKey]?.takeIf { it.isNotBlank() } ?: "tongtong",
            // 37 轮：Agent 试点（56 轮起默认开——未设置过的用户直接可用；显式关过的用户保持关；迭代轮次钳制 1~100）
            agentEnabled = prefs[agentEnabledKey] ?: true,
            agentMaxIterations = (prefs[agentMaxIterationsKey] ?: 100).coerceIn(1, 100),
            // 58 轮：有头浏览器开关（默认关——开启后 browser_read 路由到可见 WebView）
            headedBrowserEnabled = prefs[headedBrowserEnabledKey] ?: false,
            // 61 轮：有头浏览器自动弹出（默认关）
            headedBrowserAutoShow = prefs[headedBrowserAutoShowKey] ?: false,
            // 60 轮：按钮点击震动反馈（默认开）
            hapticFeedbackEnabled = prefs[hapticFeedbackEnabledKey] ?: true,
            // 62 轮：本地 LLM（默认关 + 未选模型）；64 轮起上下文/线程在 LocalModelInfo 逐模型管理
            localLlmEnabled = prefs[localLlmEnabledKey] ?: false,
            localLlmModelId = prefs[localLlmModelIdKey] ?: "",
        )
    }

    /**
     * 23 轮：生效预设——跟随系统开启时按配对索引取系统深浅对应组的预设
     * （浅色组与深色组按位置一一配对：默认↔默认、黄↔棕、浅灰↔纯黑、浅粉↔深红…），
     * 关闭时取手动选中值。配对索引缺省时由当前选中值的位置推导。
     */
    private fun effectiveColorPreset(prefs: androidx.datastore.preferences.core.Preferences): String {
        val active = migrateColorPreset(prefs)
        val follow = prefs[followSystemKey] ?: false
        if (!follow) return active
        val pair = prefs[colorPresetPairKey] ?: pairIndexOf(active)
        if (pair !in 0..5) return active
        val systemDark = isSystemDarkMode()
        return if (systemDark) darkPairIds().getOrNull(pair) ?: active else lightPairIds().getOrNull(pair) ?: active
    }

    /** 23 轮：配对位置表（与设置页两组色块的顺序一一对应）。 */
    private fun lightPairIds() = listOf(
        "light_default", "light_blue", "light_green", "light_yellow", "light_gray", "light_pink",
    )

    private fun darkPairIds() = listOf(
        "dark_default", "dark_blue", "dark_green", "dark_brown", "dark_black", "dark_red",
    )

    private fun pairIndexOf(presetId: String): Int =
        if (presetId.startsWith("light_")) lightPairIds().indexOf(presetId).coerceAtLeast(0)
        else darkPairIds().indexOf(presetId).coerceAtLeast(0)

    /**
     * 22 轮：配色预设改为自带深浅前缀的 12 套（light_ / dark_）。
     * 21 轮旧 id（default/blue/green/warm）按当时的明暗模式设置迁移到新 id，
     * 跟随系统时读一次系统夜间模式定组，之后明暗完全由所选预设决定。
     */
    private fun migrateColorPreset(prefs: androidx.datastore.preferences.core.Preferences): String {
        val stored = prefs[colorPresetKey] ?: return "dark_default"
        if (stored.startsWith("light_") || stored.startsWith("dark_")) return stored
        val group = when (
            runCatching { ThemeMode.valueOf(prefs[themeModeKey] ?: "") }.getOrDefault(ThemeMode.DARK)
        ) {
            ThemeMode.LIGHT -> "light"
            ThemeMode.DARK -> "dark"
            ThemeMode.SYSTEM -> if (isSystemDarkMode()) "dark" else "light"
        }
        val name = if (group == "light" && stored == "warm") "yellow" else
            if (stored == "warm") "brown" else stored
        return "${group}_$name"
    }

    override suspend fun setSystemPrompt(value: String) {
        dataStore.edit { it[systemPromptKey] = value }
    }

    override suspend fun setModel(value: String) {
        dataStore.edit { it[modelKey] = value }
    }

    override suspend fun setBaseUrl(value: String) {
        dataStore.edit { it[baseUrlKey] = value }
    }

    override suspend fun setApiKey(value: String) {
        dataStore.edit { it[apiKeyKey] = value }
    }

    override suspend fun setProvider(providerId: String) {
        dataStore.edit { it[providerKey] = providerId }
    }

    override suspend fun setThemeMode(mode: ThemeMode) {
        dataStore.edit { it[themeModeKey] = mode.name }
    }

    override suspend fun setLanguage(language: AppLanguage) {
        dataStore.edit { prefs ->
            prefs[languageKey] = language.tag
            // 语言切换时同步重置提示词默认值（用户自定义过的会被覆盖，可在设置里再改）
            prefs[systemPromptKey] = AppSettings.defaultSystemPrompt(language)
        }
    }

    override suspend fun setThinkingEnabled(enabled: Boolean) {
        dataStore.edit { it[thinkingKey] = enabled }
    }

    override suspend fun setSearchEnabled(enabled: Boolean) {
        dataStore.edit { it[searchKey] = enabled }
    }

    override suspend fun setDefaultModeId(modeId: String) {
        dataStore.edit { it[defaultModeIdKey] = modeId }
    }

    override suspend fun setContextInjectionEnabled(enabled: Boolean) {
        dataStore.edit { it[contextInjectionKey] = enabled }
    }

    override suspend fun setTokenSavingLevel(level: Int) {
        dataStore.edit { it[tokenSavingKey] = level.coerceIn(0, 4) }
    }

    override suspend fun setRoleplayParenRule(enabled: Boolean) {
        dataStore.edit { it[roleplayParenKey] = enabled }
    }

    override suspend fun setUserNickname(value: String) {
        dataStore.edit { it[userNicknameKey] = value.trim() }
    }

    override suspend fun setBackgroundImageUri(value: String) {
        dataStore.edit { it[backgroundImageUriKey] = value }
    }

    override suspend fun setBackgroundPreset(value: String) {
        dataStore.edit { it[backgroundPresetKey] = value }
    }

    override suspend fun setColorPreset(value: String) {
        dataStore.edit { prefs ->
            prefs[colorPresetKey] = value
            // 23 轮：同步记录配对索引（跟随系统自动切换时按位置取对应组）
            prefs[colorPresetPairKey] = pairIndexOf(value)
        }
    }

    /** 23 轮：跟随系统明暗开关。开启瞬间由当前选中值推导配对索引。 */
    override suspend fun setFollowSystemTheme(value: Boolean) {
        dataStore.edit { prefs ->
            prefs[followSystemKey] = value
            if (value) {
                val active = migrateColorPreset(prefs)
                prefs[colorPresetPairKey] = pairIndexOf(active)
            }
        }
    }

    /** 23 轮：手动压缩摘要字数上限（100~1024）。 */
    override suspend fun setCompressSummaryLimit(value: Int) {
        dataStore.edit { it[compressSummaryLimitKey] = value.coerceIn(100, 1024) }
    }

    /** 25 轮：玻璃材质档位（0/1/2）。 */
    override suspend fun setGlassLevel(value: Int) {
        dataStore.edit { it[glassLevelKey] = value.coerceIn(0, 2) }
    }

    /** 27 轮：语音朗读开关。 */
    override suspend fun setTtsEnabled(enabled: Boolean) {
        dataStore.edit { it[ttsEnabledKey] = enabled }
    }

    /** 27 轮：TTS 音色（stella / tide）。 */
    override suspend fun setTtsVoice(voiceId: String) {
        dataStore.edit {
            it[ttsVoiceKey] = if (voiceId == "tide") "tide" else "stella"
        }
    }

    /** 27 轮修正：自动朗读开关。 */
    override suspend fun setTtsAutoRead(enabled: Boolean) {
        dataStore.edit { it[ttsAutoReadKey] = enabled }
    }

    /** 29 轮：TTS 朗读引擎（deepseek / qwen / glm）。 */
    override suspend fun setTtsProvider(providerId: String) {
        dataStore.edit {
            it[ttsProviderKey] = if (providerId == "qwen" || providerId == "glm") providerId else "deepseek"
        }
    }

    /** 29 轮：通义千问 TTS 音色。 */
    override suspend fun setTtsVoiceQwen(voiceId: String) {
        dataStore.edit { it[ttsVoiceQwenKey] = voiceId.ifBlank { "Cherry" } }
    }

    /** 29 轮：智谱 GLM TTS 音色。 */
    override suspend fun setTtsVoiceGlm(voiceId: String) {
        dataStore.edit { it[ttsVoiceGlmKey] = voiceId.ifBlank { "tongtong" } }
    }

    // ===== 37 轮：Agent 试点 =====

    /** Agent 功能总开关。 */
    override suspend fun setAgentEnabled(enabled: Boolean) {
        dataStore.edit { it[agentEnabledKey] = enabled }
    }

    /** Agent 单次任务最大迭代轮次（1~100）。 */
    override suspend fun setAgentMaxIterations(value: Int) {
        dataStore.edit { it[agentMaxIterationsKey] = value.coerceIn(1, 100) }
    }

    /** 58 轮：有头浏览器开关（browser_read 路由到可见 WebView 实时执行）。 */
    override suspend fun setHeadedBrowserEnabled(enabled: Boolean) {
        dataStore.edit { it[headedBrowserEnabledKey] = enabled }
    }

    /** 61 轮：有头浏览器自动弹出开关。 */
    override suspend fun setHeadedBrowserAutoShow(enabled: Boolean) {
        dataStore.edit { it[headedBrowserAutoShowKey] = enabled }
    }

    /** 60 轮：按钮点击震动反馈开关（偏好设置页）。 */
    override suspend fun setHapticFeedbackEnabled(enabled: Boolean) {
        dataStore.edit { it[hapticFeedbackEnabledKey] = enabled }
    }

    // ===== 62 轮：本地 LLM =====

    override suspend fun setLocalLlmEnabled(enabled: Boolean) {
        dataStore.edit { it[localLlmEnabledKey] = enabled }
    }

    override suspend fun setLocalLlmModelId(id: String) {
        dataStore.edit { it[localLlmModelIdKey] = id }
    }

    /** LocalModelInfo 的 JSON DTO（core/domain 无序列化插件，DTO 收敛在此，模式同 SshHostDto）。 */
    @Serializable
    private data class LocalModelDto(
        val id: String,
        val displayName: String,
        val fileName: String,
        val sizeBytes: Long = 0,
        val architecture: String = "",
        val quantization: String = "",
        val parameterSize: String = "",
        val contextLength: Int = 0,
        val hasChatTemplate: Boolean = false,
        val chatTemplatePreview: String = "",
        val importedAt: Long = 0,
        val modelDesc: String = "",
        // 64 轮：原始文件名追溯 + 逐模型推理参数（默认值兼容旧 JSON——旧条目 decode 缺省即回旧行为）
        val sourceFileName: String = "",
        val ctxOverride: Int? = null,
        val threads: Int? = null,
        val kvBytesPerToken: Long = 0,
        // 64 轮补：高级 JSON 参数（空串 = 未配置；旧条目 decode 缺省即兼容）
        val advancedParamsJson: String = "",
    )

    private val localModelsJson = Json { ignoreUnknownKeys = true }

    /** 空键或 JSON 损坏 → emptyList()（不抛异常，观察流保持安全）。 */
    override fun observeLocalModels(): Flow<List<LocalModelInfo>> = dataStore.data.map { prefs ->
        prefs[localModelsJsonKey]
            ?.let { stored ->
                runCatching {
                    localModelsJson.decodeFromString(ListSerializer(LocalModelDto.serializer()), stored)
                }.getOrNull()
            }
            ?.map {
                LocalModelInfo(
                    id = it.id,
                    displayName = it.displayName,
                    fileName = it.fileName,
                    sizeBytes = it.sizeBytes,
                    architecture = it.architecture,
                    quantization = it.quantization,
                    parameterSize = it.parameterSize,
                    contextLength = it.contextLength,
                    hasChatTemplate = it.hasChatTemplate,
                    chatTemplatePreview = it.chatTemplatePreview,
                    importedAt = it.importedAt,
                    modelDesc = it.modelDesc,
                    sourceFileName = it.sourceFileName,
                    ctxOverride = it.ctxOverride,
                    threads = it.threads,
                    kvBytesPerToken = it.kvBytesPerToken,
                    advancedParamsJson = it.advancedParamsJson,
                )
            }
            ?: emptyList()
    }

    /** 整表覆写（导入/删除时调用；文件本体不入备份，注册表随备份走）。 */
    override suspend fun setLocalModels(models: List<LocalModelInfo>) {
        dataStore.edit { prefs ->
            prefs[localModelsJsonKey] = localModelsJson.encodeToString(
                ListSerializer(LocalModelDto.serializer()),
                models.map {
                    LocalModelDto(
                        id = it.id,
                        displayName = it.displayName,
                        fileName = it.fileName,
                        sizeBytes = it.sizeBytes,
                        architecture = it.architecture,
                        quantization = it.quantization,
                        parameterSize = it.parameterSize,
                        contextLength = it.contextLength,
                        hasChatTemplate = it.hasChatTemplate,
                        chatTemplatePreview = it.chatTemplatePreview,
                        importedAt = it.importedAt,
                        modelDesc = it.modelDesc,
                        sourceFileName = it.sourceFileName,
                        ctxOverride = it.ctxOverride,
                        threads = it.threads,
                        kvBytesPerToken = it.kvBytesPerToken,
                        advancedParamsJson = it.advancedParamsJson,
                    )
                },
            )
        }
    }

    // ===== 37 轮：智能体工作区 =====

    override fun observeAgentWorkspace(): Flow<String> = dataStore.data.map { prefs ->
        prefs[agentWorkspaceKey].orEmpty()
    }

    override suspend fun setAgentWorkspace(name: String) {
        dataStore.edit { it[agentWorkspaceKey] = name }
    }

    override fun observeAgentWorkspaceFor(conversationId: String): Flow<String?> =
        dataStore.data.map { prefs ->
            prefs[stringPreferencesKey("agent_ws_conv_" + conversationId)]
        }

    override suspend fun setAgentWorkspaceFor(conversationId: String, name: String?) {
        dataStore.edit { prefs ->
            val key = stringPreferencesKey("agent_ws_conv_" + conversationId)
            if (name.isNullOrBlank()) prefs.remove(key) else prefs[key] = name
        }
    }

    // ===== 40 轮：智能体工作区存储位置（键 workspace_location，只允许 private/public 两值）=====

    override fun observeWorkspaceLocation(): Flow<String> = dataStore.data.map { prefs ->
        prefs[workspaceLocationKey]?.takeIf { it == "private" || it == "public" } ?: "private"
    }

    override suspend fun setWorkspaceLocation(value: String) {
        if (value != "private" && value != "public") return
        dataStore.edit { it[workspaceLocationKey] = value }
    }

    // ===== 39 轮：智能体内置技能（照抄工作区键模式：agent_skill + agent_skill_conv_<id>）=====

    override fun observeAgentSkill(): Flow<String> = dataStore.data.map { prefs ->
        prefs[agentSkillKey].orEmpty()
    }

    override suspend fun setAgentSkill(id: String) {
        dataStore.edit { it[agentSkillKey] = id }
    }

    override fun observeAgentSkillFor(conversationId: String): Flow<String?> =
        dataStore.data.map { prefs ->
            prefs[stringPreferencesKey("agent_skill_conv_" + conversationId)]
        }

    override suspend fun setAgentSkillFor(conversationId: String, id: String?) {
        dataStore.edit { prefs ->
            val key = stringPreferencesKey("agent_skill_conv_" + conversationId)
            if (id.isNullOrBlank()) prefs.remove(key) else prefs[key] = id
        }
    }

    // ===== 40 轮：智能体技能多选（照抄工作区双键模式；值为逗号连接的技能 id 列表）=====
    //
    // 升级兼容：读取时新键（agent_skills / agent_skills_conv_<id>）缺失而旧单选键
    // （agent_skill / agent_skill_conv_<id>）有值 → 当作单元素列表返回（ss4 旧数据无损升级）。
    // 写入一律只写新键；且空列表也写空串而不是删键——删键会让旧键值重新“复活”成选中项，
    // 无法表达「用户已显式清空选择」。

    /** 解析多选列表：新键缺失时回退旧单选键（单元素）；按逗号拆分并丢弃空片段。 */
    private fun parseAgentSkillIds(new: String?, legacy: String?): List<String> =
        (new ?: legacy)
            ?.split(',')
            ?.map { it.trim() }
            ?.filter { it.isNotEmpty() }
            ?: emptyList()

    override fun observeAgentSkills(): Flow<List<String>> = dataStore.data.map { prefs ->
        parseAgentSkillIds(prefs[agentSkillsKey], prefs[agentSkillKey])
    }

    override suspend fun setAgentSkills(ids: List<String>) {
        dataStore.edit { prefs ->
            prefs[agentSkillsKey] = ids.filter { it.isNotBlank() }.joinToString(",")
        }
    }

    override fun observeAgentSkillsFor(conversationId: String): Flow<List<String>> =
        dataStore.data.map { prefs ->
            parseAgentSkillIds(
                prefs[stringPreferencesKey("agent_skills_conv_" + conversationId)],
                prefs[stringPreferencesKey("agent_skill_conv_" + conversationId)],
            )
        }

    override suspend fun setAgentSkillsFor(conversationId: String, ids: List<String>) {
        dataStore.edit { prefs ->
            val key = stringPreferencesKey("agent_skills_conv_" + conversationId)
            prefs[key] = ids.filter { it.isNotBlank() }.joinToString(",")
        }
    }

    // ===== 45 轮：SSH 预置主机（列表 JSON 存 stringPreferencesKey；密码复用 ApiKeyCrypto 加密）=====

    /** SshHostConfig 的 JSON DTO（core/domain 是纯 Kotlin 无序列化插件，DTO 收敛在此，模式同 ToolCallDto）。 */
    @Serializable
    private data class SshHostDto(
        val id: String,
        val alias: String,
        val host: String,
        val port: Int = 22,
        val username: String,
        val password: String = "",
        val isDefault: Boolean = false,
    )

    private val sshHostsJson = Json { ignoreUnknownKeys = true }

    /** SSH 主机密码加密决策：复用 [ApiKeyCrypto]（Android = AES-256/GCM + Keystore 不可导出密钥，
     *  桌面端为恒等明文——与 API Key 存储现状一致）；密文带 "enc:v1:" 前缀，历史明文平滑兼容。
     *  Keystore 被清后解密返回空串，用户需在设置页重填密码（与 API Key 同策略）。 */

    override fun observeSshHosts(): Flow<List<SshHostConfig>> = dataStore.data.map { prefs ->
        prefs[sshHostsKey]
            ?.let { stored ->
                runCatching {
                    sshHostsJson.decodeFromString(ListSerializer(SshHostDto.serializer()), stored)
                }.getOrNull()
            }
            ?.map {
                SshHostConfig(
                    id = it.id,
                    alias = it.alias,
                    host = it.host,
                    port = it.port,
                    username = it.username,
                    password = ApiKeyCrypto.decrypt(it.password),
                    isDefault = it.isDefault,
                )
            }
            ?: emptyList()
    }

    override suspend fun setSshHosts(hosts: List<SshHostConfig>) {
        dataStore.edit { prefs ->
            prefs[sshHostsKey] = sshHostsJson.encodeToString(
                ListSerializer(SshHostDto.serializer()),
                hosts.map {
                    SshHostDto(
                        id = it.id,
                        alias = it.alias,
                        host = it.host,
                        port = it.port,
                        username = it.username,
                        password = ApiKeyCrypto.encrypt(it.password),
                        isDefault = it.isDefault,
                    )
                },
            )
        }
    }

    // ===== 47 轮：智能体模式（全局默认 + 会话级绑定，命名模式照抄工作区/技能双键）=====

    override fun observeAgentMode(): Flow<String> = dataStore.data.map { prefs ->
        prefs[agentModeKey] ?: "standard"
    }

    override suspend fun setAgentMode(modeId: String) {
        dataStore.edit { it[agentModeKey] = modeId }
    }

    override fun observeAgentModeFor(conversationId: String): Flow<String?> =
        dataStore.data.map { prefs ->
            prefs[stringPreferencesKey(agentModeConvPrefix + conversationId)]
        }

    /** 会话绑定：空串 = 清除绑定（回退全局默认），同工作区/技能的 null-or-blank 语义。 */
    override suspend fun setAgentModeFor(conversationId: String, modeId: String) {
        dataStore.edit { prefs ->
            val key = stringPreferencesKey(agentModeConvPrefix + conversationId)
            if (modeId.isBlank()) prefs.remove(key) else prefs[key] = modeId
        }
    }

    /** UserAgentMode 的 JSON DTO（core/domain 无序列化插件，DTO 收敛在此，模式同 SshHostDto）。 */
    @Serializable
    private data class UserAgentModeDto(
        val id: String,
        val name: String,
        val prompt: String = "",
        // 50 轮：模式自带 Token 预算；@Serializable 默认值保证旧 JSON 缺字段兼容
        val budget: Long = 5_000_000,
        // 50 轮：模式级系统限制三件套（allowedTools/readFileMaxChars/workStyle）；默认值保证旧 JSON 缺字段兼容
        val allowedTools: List<String>? = null,
        val readFileMaxChars: Int? = null,
        val workStyle: String = "",
        // 56 轮：思考预设 id（"" = 不注入）；默认值保证旧 JSON 缺字段兼容。
        // 上轮的思考方式/强度两旧 JSON 字段由 ignoreUnknownKeys 静默忽略
        val thinkingPreset: String = "",
    )

    private val userAgentModesJson = Json { ignoreUnknownKeys = true }

    /** 空键或 JSON 损坏 → emptyList()（不抛异常，观察流保持安全）。 */
    override fun observeUserAgentModes(): Flow<List<UserAgentMode>> = dataStore.data.map { prefs ->
        prefs[agentModesUserKey]
            ?.let { stored ->
                runCatching {
                    userAgentModesJson.decodeFromString(ListSerializer(UserAgentModeDto.serializer()), stored)
                }.getOrNull()
            }
            ?.map {
                UserAgentMode(
                    id = it.id,
                    name = it.name,
                    prompt = it.prompt,
                    budget = it.budget,
                    allowedTools = it.allowedTools,
                    readFileMaxChars = it.readFileMaxChars,
                    workStyle = it.workStyle,
                    thinkingPreset = it.thinkingPreset,
                )
            }
            ?: emptyList()
    }

    /** prompt 非密钥：不加密、不排除备份（与技能多选同级别，可随备份走）。 */
    override suspend fun setUserAgentModes(modes: List<UserAgentMode>) {
        dataStore.edit { prefs ->
            prefs[agentModesUserKey] = userAgentModesJson.encodeToString(
                ListSerializer(UserAgentModeDto.serializer()),
                modes.map {
                    UserAgentModeDto(
                        id = it.id,
                        name = it.name,
                        prompt = it.prompt,
                        budget = it.budget,
                        allowedTools = it.allowedTools,
                        readFileMaxChars = it.readFileMaxChars,
                        workStyle = it.workStyle,
                        thinkingPreset = it.thinkingPreset,
                    )
                },
            )
        }
    }

    // 56 轮：上轮的思考方式/思考强度 4 个双写实现已随「思考预设」制删除（接口方法同步移除），
    // 思考偏好收敛为模式规则（UserAgentMode.thinkingPreset / 内置模式 ThinkingPresets）

    // ===== 56 轮修复：内置模式思考预设的用户覆盖（单 JSON map 键，照 ssh_hosts_json 读写惯例）=====

    /** 覆盖表序列化器（Map<String, String>；preset id 均为小写蛇形，无嵌套结构）。 */
    private val modePresetOverridesJson = MapSerializer(String.serializer(), String.serializer())

    /** 空键或 JSON 损坏 → emptyMap()（不抛异常，观察流保持安全）。 */
    override fun observeModeThinkingPresetOverrides(): Flow<Map<String, String>> = dataStore.data.map { prefs ->
        prefs[modePresetOverridesKey]
            ?.let { stored ->
                runCatching { Json.decodeFromString(modePresetOverridesJson, stored) }.getOrNull()
            }
            ?: emptyMap()
    }

    override suspend fun modeThinkingPresetOverrides(): Map<String, String> =
        observeModeThinkingPresetOverrides().first()

    /** presetId 空串 = 移除覆盖（回退内置默认）；读改写整表后回写（照 setUserAgentModes 整表覆写口径）。 */
    override suspend fun setModeThinkingPresetOverride(modeId: String, presetId: String) {
        dataStore.edit { prefs ->
            val current = prefs[modePresetOverridesKey]
                ?.let { stored ->
                    runCatching { Json.decodeFromString(modePresetOverridesJson, stored) }.getOrNull()
                }
                ?: emptyMap()
            val next = if (presetId.isBlank()) current - modeId else current + (modeId to presetId)
            prefs[modePresetOverridesKey] = Json.encodeToString(modePresetOverridesJson, next)
        }
    }

    /** 28 轮：会话草稿（空串 = 清除键）。 */
    override suspend fun setDraft(conversationId: String, text: String) {
        dataStore.edit { prefs ->
            val key = stringPreferencesKey("draft_" + conversationId)
            if (text.isBlank()) prefs.remove(key) else prefs[key] = text
        }
    }

    override suspend fun getDraft(conversationId: String): String =
        dataStore.data
            .map { prefs -> prefs[stringPreferencesKey("draft_" + conversationId)] ?: "" }
            .first()

    override fun observeModeUserPrompt(modeId: String): Flow<String?> =
        dataStore.data.map { prefs ->
            prefs[stringPreferencesKey("mode_user_prompt_$modeId")]
        }

    override suspend fun setModeUserPrompt(modeId: String, prompt: String?) {
        dataStore.edit { prefs ->
            val key = stringPreferencesKey("mode_user_prompt_$modeId")
            if (prompt.isNullOrBlank()) prefs.remove(key) else prefs[key] = prompt
        }
    }

    override fun observeModeCustomParams(modeId: String): Flow<Pair<Float, Float>?> =
        dataStore.data.map { prefs ->
            val t = prefs[floatPreferencesKey("mode_temp_$modeId")]
            val p = prefs[floatPreferencesKey("mode_topp_$modeId")]
            if (t != null && p != null) t to p else null
        }

    override suspend fun setModeCustomParams(modeId: String, temperature: Float, topP: Float) {
        dataStore.edit { prefs ->
            prefs[floatPreferencesKey("mode_temp_$modeId")] = temperature
            prefs[floatPreferencesKey("mode_topp_$modeId")] = topP
        }
    }

    override suspend fun setMaxContextTokens(value: Int) {
        dataStore.edit { it[maxContextKey] = value }
    }

    override suspend fun setMaxOutputTokens(value: Int) {
        dataStore.edit { it[maxOutputKey] = value }
    }

    override suspend fun setAutoCompressEnabled(enabled: Boolean) {
        dataStore.edit { it[autoCompressKey] = enabled }
    }

    override fun observeCurrentConfigId(): Flow<Long> = dataStore.data.map { prefs ->
        prefs[currentConfigIdKey] ?: 0L
    }

    override suspend fun setCurrentConfigId(id: Long) {
        dataStore.edit { it[currentConfigIdKey] = id }
    }

    /**
     * 27 轮修正：首次引导只看「从未完成过引导」，更新不再重走大引导；
     * 大版本变化改由 [observeMajorVersionChanged] 触发轻量更新公告。
     */
    override fun observeFirstLaunch(): Flow<Boolean> = dataStore.data.map { prefs ->
        prefs[firstLaunchKey] ?: true
    }

    /**
     * 27 轮修正：大版本更新公告——已完成引导的用户，大版本段（major.minor）变化时返回 true。
     * 旧用户没有版本记录时补记当前段（不打扰），0.7 之后的下一次大版本起正常生效。
     */
    override fun observeMajorVersionChanged(): Flow<Boolean> = dataStore.data.map { prefs ->
        if (prefs[firstLaunchKey] == true) return@map false
        val stored = prefs[onboardVersionKey]
        if (stored == null) {
            dataStore.edit { it[onboardVersionKey] = currentMajorMinor() }
            return@map false
        }
        stored != currentMajorMinor()
    }

    override suspend fun markMajorVersionNoticeSeen() {
        dataStore.edit { it[onboardVersionKey] = currentMajorMinor() }
    }

    override suspend fun setFirstLaunchDone() {
        dataStore.edit {
            it[firstLaunchKey] = false
            it[onboardVersionKey] = currentMajorMinor()
        }
    }

    // ===== 29 轮：全量备份（导出/导入所有设置键）=====

    /** 备份导出：全部设置键编码为字符串映射（"b:/i:/f:/l:/d:/s:" 类型前缀 + 值）。
     *  34 轮：排除 legacy `api_key`（29 轮已迁入配置表但旧键一直残留 DataStore，
     *  原样导出会把明文密钥写进备份 JSON，违背"API Key 不导出"约定）与 `draft_`
     *  前缀键（会话草稿属本机运行态，跨设备无意义）。
     *  45 轮：排除 `ssh_hosts_json`（桌面端密码为明文，导出即泄漏；Android 密文绑 Keystore
     *  跨设备不可解，导入只会得到空密码，导出无意义）。 */
    suspend fun backupSettings(): Map<String, String> {
        val prefs = dataStore.data.first()
        return prefs.asMap().entries
            .filter {
                it.key.name != apiKeyKey.name &&
                    it.key.name != sshHostsKey.name &&
                    !it.key.name.startsWith("draft_")
            }
            .associate { (key, value) ->
                key.name to when (value) {
                    is Boolean -> "b:$value"
                    is Int -> "i:$value"
                    is Float -> "f:$value"
                    is Long -> "l:$value"
                    is Double -> "d:$value"
                    else -> "s:$value"
                }
            }
    }

    /**
     * 备份导入：清空全部设置键后写回备份内容，再按导入语义修正三类例外——
     * is_first_launch 强制置已完成（导入方必是老用户）、onboard_version 用本机现值
     * （不因导入弹更新公告）、背景图跨设备无效强制清空；其余键与导出设备一致。
     */
    suspend fun restoreSettings(backup: Map<String, String>) {
        val currentOnboard = dataStore.data.first()[onboardVersionKey]
        dataStore.edit { target ->
            target.asMap().keys.forEach { target.remove(it) }
            backup.forEach { (name, encoded) -> writeEncodedSetting(target, name, encoded) }
            target[firstLaunchKey] = false
            target[onboardVersionKey] = currentOnboard ?: currentMajorMinor()
            target[backgroundImageUriKey] = ""
            target[backgroundPresetKey] = ""
        }
    }

    /** 按"类型前缀+值"编码写回单个设置键（编码失败静默跳过，不阻塞导入）。 */
    private fun writeEncodedSetting(target: MutablePreferences, name: String, encoded: String) {
        val prefix = encoded.take(2)
        val value = encoded.drop(2)
        runCatching {
            when (prefix) {
                "b:" -> target[booleanPreferencesKey(name)] = value == "true"
                "i:" -> target[intPreferencesKey(name)] = value.toInt()
                "f:" -> target[floatPreferencesKey(name)] = value.toFloat()
                "l:" -> target[longPreferencesKey(name)] = value.toLong()
                "d:" -> target[doublePreferencesKey(name)] = value.toDouble()
                else -> target[stringPreferencesKey(name)] = value
            }
        }
    }

    /** 26 轮：当前版本的大版本段——versionName（如 "beta0.6.5"）取前两段数字，解析失败返回空串（视为同段）。 */
    private fun currentMajorMinor(): String = runCatching {
        val name = appVersionName()
        Regex("(\\d+)\\.(\\d+)").find(name)?.let { m -> "${m.groupValues[1]}.${m.groupValues[2]}" } ?: name
    }.getOrDefault("")
}
