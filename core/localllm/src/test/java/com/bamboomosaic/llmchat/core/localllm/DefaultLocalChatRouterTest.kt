package com.bamboomosaic.llmchat.core.localllm

import com.bamboomosaic.llmchat.core.domain.AppSettings
import com.bamboomosaic.llmchat.core.domain.AppLanguage
import com.bamboomosaic.llmchat.core.domain.LocalChatChunk
import com.bamboomosaic.llmchat.core.domain.LocalChatRequest
import com.bamboomosaic.llmchat.core.domain.LocalEngineState
import com.bamboomosaic.llmchat.core.domain.LocalLlmEngine
import com.bamboomosaic.llmchat.core.domain.LocalLlmErrorKind
import com.bamboomosaic.llmchat.core.domain.LocalLlmException
import com.bamboomosaic.llmchat.core.domain.LocalModelInfo
import com.bamboomosaic.llmchat.core.domain.SshHostConfig
import com.bamboomosaic.llmchat.core.domain.SettingsRepository
import com.bamboomosaic.llmchat.core.domain.ThemeMode
import com.bamboomosaic.llmchat.core.domain.UserAgentMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 63 轮：本地分流决策器按需装载单测。
 * 覆盖：开关关/未选模型 → null；已加载同模型 → 直返；未加载 → 自动加载后返回；
 * 加载了别的模型 → 卸旧载新；注册表无此模型 → 抛异常；加载超时 → LOAD_FAILED 异常。
 */
class DefaultLocalChatRouterTest {

    private fun model(id: String = "m1") = LocalModelInfo(
        id = id,
        displayName = "Qwen3-0.6B",
        fileName = "$id.gguf",
        sizeBytes = 639_000_000L,
        architecture = "qwen3",
        quantization = "Q8_0",
        parameterSize = "0.6B",
        contextLength = 32768,
        hasChatTemplate = true,
        chatTemplatePreview = "",
        importedAt = 0L,
        modelDesc = "qwen3 0.6B Q8_0",
    )

    /** 内存 Fake 引擎：load 可配置成败/挂起，并录制 64 轮逐模型 ctx/threads 透传值。 */
    private class FakeEngine : LocalLlmEngine {
        val _state = MutableStateFlow<LocalEngineState>(LocalEngineState.Idle)
        val _loadedId = MutableStateFlow<String?>(null)
        var loadCalls = 0
        var unloadCalls = 0
        var lastLoadedCtx = -1
        var lastLoadedThreads = -1
        var loadBehavior: (suspend () -> Unit)? = null

        override val state: StateFlow<LocalEngineState> get() = _state
        override val loadedModelId: StateFlow<String?> get() = _loadedId
        override val loadedModel = MutableStateFlow<LocalModelInfo?>(null)
        override fun isSupported(): Boolean = true
        override suspend fun load(model: LocalModelInfo, contextSize: Int, threads: Int) {
            loadCalls++
            lastLoadedCtx = contextSize
            lastLoadedThreads = threads
            loadBehavior?.invoke()
            _loadedId.value = model.id
            _state.value = LocalEngineState.Ready
        }
        override suspend fun unload() {
            unloadCalls++
            _loadedId.value = null
            _state.value = LocalEngineState.Idle
        }
        override suspend fun cancel() = Unit
        override fun stream(request: LocalChatRequest): Flow<LocalChatChunk> = flowOf()
    }

    private fun daggerLazy(value: FakeEngine): dagger.Lazy<LocalLlmEngine> =
        object : dagger.Lazy<LocalLlmEngine> {
            override fun get(): LocalLlmEngine = value
        }

    private fun router(engine: FakeEngine, settings: MutableStateFlow<AppSettings>, models: List<LocalModelInfo>, timeoutMs: Long = 500L) =
        DefaultLocalChatRouter(
            engineProvider = daggerLazy(engine),
            settingsRepository = FakeSettings(settings, models),
        ).also { it.autoLoadTimeoutMs = timeoutMs }

    private fun settings(enabled: Boolean, modelId: String) = MutableStateFlow(
        AppSettings(
            systemPrompt = "", model = "", baseUrl = "", apiKey = "",
            localLlmEnabled = enabled, localLlmModelId = modelId,
        ),
    )

    // ==================== 62 轮行为保持 ====================

    @Test
    fun disabledSwitchReturnsNullWithoutLoading() = runBlocking {
        val engine = FakeEngine()
        val r = router(engine, settings(enabled = false, modelId = "m1"), listOf(model()))
        assertNull(r.activeEngine())
        assertEquals(0, engine.loadCalls)
    }

    @Test
    fun blankModelIdReturnsNull() = runBlocking {
        val engine = FakeEngine()
        val r = router(engine, settings(enabled = true, modelId = ""), listOf(model()))
        assertNull(r.activeEngine())
        assertEquals(0, engine.loadCalls)
    }

    @Test
    fun readySameModelReturnsEngineDirectly() = runBlocking {
        val engine = FakeEngine()
        engine._loadedId.value = "m1"
        engine._state.value = LocalEngineState.Ready
        val r = router(engine, settings(enabled = true, modelId = "m1"), listOf(model()))
        assertNotNull(r.activeEngine())
        assertEquals(0, engine.loadCalls)
    }

    @Test
    fun generatingSameModelAlsoRoutes() = runBlocking {
        val engine = FakeEngine()
        engine._loadedId.value = "m1"
        engine._state.value = LocalEngineState.Generating
        val r = router(engine, settings(enabled = true, modelId = "m1"), listOf(model()))
        assertNotNull(r.activeEngine())
        assertEquals(0, engine.loadCalls)
    }

    // ==================== 63 轮按需装载 ====================

    @Test
    fun unloadedModelAutoLoadsThenRoutes() = runBlocking {
        val engine = FakeEngine()
        val r = router(engine, settings(enabled = true, modelId = "m1"), listOf(model()))
        val result = r.activeEngine()
        assertNotNull(result)
        assertEquals(1, engine.loadCalls)
        assertEquals("m1", engine._loadedId.value)
    }

    @Test
    fun autoLoadPassesPerModelCtxAndThreads() = runBlocking {
        // 64 轮：ctx/threads 逐模型透传；null = 0 哨兵（llama.cpp 默认 / 自动）
        val engine = FakeEngine()
        val tuned = model("m2").copy(ctxOverride = 4096, threads = 4)
        val r = router(engine, settings(enabled = true, modelId = "m2"), listOf(tuned))
        assertNotNull(r.activeEngine())
        assertEquals(4096, engine.lastLoadedCtx)
        assertEquals(4, engine.lastLoadedThreads)
    }

    @Test
    fun autoLoadPassesZeroSentinelsForNullParams() = runBlocking {
        val engine = FakeEngine()
        val r = router(engine, settings(enabled = true, modelId = "m1"), listOf(model()))
        assertNotNull(r.activeEngine())
        assertEquals(0, engine.lastLoadedCtx)
        assertEquals(0, engine.lastLoadedThreads)
    }

    @Test
    fun advancedJsonNCtxAndThreadsOverrideSimpleFields() = runBlocking {
        // 64 轮补：高级 JSON n_ctx/n_threads 覆盖编辑对话框简单字段（JSON = 高级覆盖层）
        val engine = FakeEngine()
        val tuned = model("m3")
            .copy(ctxOverride = 4096, threads = 6, advancedParamsJson = """{"n_ctx": 8192, "n_threads": 2}""")
        val r = router(engine, settings(enabled = true, modelId = "m3"), listOf(tuned))
        assertNotNull(r.activeEngine())
        assertEquals(8192, engine.lastLoadedCtx)
        assertEquals(2, engine.lastLoadedThreads)
    }

    @Test
    fun advancedJsonWithoutCtxKeysFallsBackToSimpleFields() = runBlocking {
        // JSON 无 n_ctx/n_threads 键 → 简单字段原值；坏 JSON 同样宽松回退
        val engine = FakeEngine()
        val tuned = model("m4")
            .copy(ctxOverride = 4096, threads = 3, advancedParamsJson = """{"mlock": true, "broken""")
        val r = router(engine, settings(enabled = true, modelId = "m4"), listOf(tuned))
        assertNotNull(r.activeEngine())
        assertEquals(4096, engine.lastLoadedCtx)
        assertEquals(3, engine.lastLoadedThreads)
    }

    @Test
    fun differentLoadedModelUnloadsOldThenLoads() = runBlocking {
        val engine = FakeEngine()
        engine._loadedId.value = "m0"
        engine._state.value = LocalEngineState.Ready
        val r = router(engine, settings(enabled = true, modelId = "m1"), listOf(model("m0"), model("m1")))
        assertNotNull(r.activeEngine())
        assertEquals(1, engine.unloadCalls)
        assertEquals(1, engine.loadCalls)
        assertEquals("m1", engine._loadedId.value)
    }

    @Test
    fun missingFromRegistryThrowsNotSilent() {
        val engine = FakeEngine()
        val r = router(engine, settings(enabled = true, modelId = "gone"), listOf(model("m1")))
        val e = assertThrows(LocalLlmException::class.java) {
            runBlocking { r.activeEngine() }
        }
        assertEquals(LocalLlmErrorKind.MODEL_FILE_MISSING, e.kind)
    }

    @Test
    fun loadFailureThrowsMappedException() {
        val engine = FakeEngine()
        engine.loadBehavior = { throw LocalLlmException(LocalLlmErrorKind.OUT_OF_MEMORY, "oom") }
        val r = router(engine, settings(enabled = true, modelId = "m1"), listOf(model()))
        val e = assertThrows(LocalLlmException::class.java) {
            runBlocking { r.activeEngine() }
        }
        assertEquals(LocalLlmErrorKind.OUT_OF_MEMORY, e.kind)
    }

    @Test
    fun loadTimeoutConvertsToLoadFailedException() {
        val engine = FakeEngine()
        engine.loadBehavior = { withContext(Dispatchers.Default) { delay(10_000) } }
        val r = router(engine, settings(enabled = true, modelId = "m1"), listOf(model()), timeoutMs = 80L)
        val e = assertThrows(LocalLlmException::class.java) {
            runBlocking {
                withTimeout(5_000) { r.activeEngine() }
            }
        }
        assertEquals(LocalLlmErrorKind.LOAD_FAILED, e.kind)
        assertTrue(e.message!!.contains("timed out"))
    }

    // ==================== Fake 仓储（仅本地模型两路真实，其余 TODO 桩）====================

    private class FakeSettings(
        private val settingsFlow: MutableStateFlow<AppSettings>,
        private val models: List<LocalModelInfo>,
    ) : SettingsRepository {
        override fun observeSettings(): Flow<AppSettings> = settingsFlow
        override fun observeLocalModels(): Flow<List<LocalModelInfo>> = flowOf(models)

        // 以下成员本路由不触达，保持 TODO 便于及时发现意外调用（62 轮接口面）
        override fun observeCurrentConfigId(): Flow<Long> = TODO()
        override suspend fun setCurrentConfigId(id: Long) = TODO()
        override fun observeFirstLaunch(): Flow<Boolean> = TODO()
        override suspend fun setFirstLaunchDone() = TODO()
        override suspend fun setSystemPrompt(value: String) = TODO()
        override suspend fun setModel(value: String) = TODO()
        override suspend fun setBaseUrl(value: String) = TODO()
        override suspend fun setApiKey(value: String) = TODO()
        override suspend fun setProvider(providerId: String) = TODO()
        override suspend fun setThemeMode(mode: ThemeMode) = TODO()
        override suspend fun setLanguage(language: AppLanguage) = TODO()
        override suspend fun setThinkingEnabled(enabled: Boolean) = TODO()
        override suspend fun setSearchEnabled(enabled: Boolean) = TODO()
        override suspend fun setMaxContextTokens(value: Int) = TODO()
        override suspend fun setMaxOutputTokens(value: Int) = TODO()
        override suspend fun setAutoCompressEnabled(enabled: Boolean) = TODO()
        override suspend fun setDefaultModeId(modeId: String) = TODO()
        override suspend fun setContextInjectionEnabled(enabled: Boolean) = TODO()
        override suspend fun setTokenSavingLevel(level: Int) = TODO()
        override suspend fun setRoleplayParenRule(enabled: Boolean) = TODO()
        override suspend fun setUserNickname(value: String) = TODO()
        override suspend fun setBackgroundImageUri(value: String) = TODO()
        override suspend fun setBackgroundPreset(value: String) = TODO()
        override suspend fun setColorPreset(value: String) = TODO()
        override suspend fun setFollowSystemTheme(value: Boolean) = TODO()
        override suspend fun setCompressSummaryLimit(value: Int) = TODO()
        override suspend fun setGlassLevel(value: Int) = TODO()
        override suspend fun setTtsEnabled(enabled: Boolean) = TODO()
        override suspend fun setTtsVoice(voiceId: String) = TODO()
        override suspend fun setTtsAutoRead(enabled: Boolean) = TODO()
        override suspend fun setTtsProvider(providerId: String) = TODO()
        override suspend fun setTtsVoiceQwen(voiceId: String) = TODO()
        override suspend fun setTtsVoiceGlm(voiceId: String) = TODO()
        override suspend fun setAgentEnabled(enabled: Boolean) = TODO()
        override suspend fun setAgentMaxIterations(value: Int) = TODO()
        override fun observeAgentWorkspace(): Flow<String> = TODO()
        override suspend fun setAgentWorkspace(name: String) = TODO()
        override fun observeAgentWorkspaceFor(conversationId: String): Flow<String?> = TODO()
        override suspend fun setAgentWorkspaceFor(conversationId: String, name: String?) = TODO()
        override fun observeWorkspaceLocation(): Flow<String> = TODO()
        override suspend fun setWorkspaceLocation(value: String) = TODO()
        override fun observeAgentSkill(): Flow<String> = TODO()
        override suspend fun setAgentSkill(id: String) = TODO()
        override fun observeAgentSkillFor(conversationId: String): Flow<String?> = TODO()
        override suspend fun setAgentSkillFor(conversationId: String, id: String?) = TODO()
        override fun observeAgentSkills(): Flow<List<String>> = TODO()
        override suspend fun setAgentSkills(ids: List<String>) = TODO()
        override fun observeAgentSkillsFor(conversationId: String): Flow<List<String>> = TODO()
        override suspend fun setAgentSkillsFor(conversationId: String, ids: List<String>) = TODO()
        override fun observeSshHosts(): Flow<List<SshHostConfig>> = TODO()
        override suspend fun setSshHosts(hosts: List<SshHostConfig>) = TODO()
        override fun observeAgentMode(): Flow<String> = TODO()
        override fun observeAgentModeFor(conversationId: String): Flow<String?> = TODO()
        override suspend fun setAgentMode(modeId: String) = TODO()
        override suspend fun setAgentModeFor(conversationId: String, modeId: String) = TODO()
        override suspend fun setDraft(conversationId: String, text: String) = TODO()
        override suspend fun getDraft(conversationId: String): String = TODO()
        override fun observeMajorVersionChanged(): Flow<Boolean> = TODO()
        override suspend fun markMajorVersionNoticeSeen() = TODO()
        override fun observeModeUserPrompt(modeId: String): Flow<String?> = TODO()
        override suspend fun setModeUserPrompt(modeId: String, prompt: String?) = TODO()
        override fun observeModeCustomParams(modeId: String): Flow<Pair<Float, Float>?> = TODO()
        override suspend fun setModeCustomParams(modeId: String, temperature: Float, topP: Float) = TODO()
        override fun observeUserAgentModes(): Flow<List<UserAgentMode>> = TODO()
        override suspend fun setUserAgentModes(modes: List<UserAgentMode>) = TODO()
        override suspend fun setModeThinkingPresetOverride(modeId: String, presetId: String) = TODO()
        override suspend fun modeThinkingPresetOverrides(): Map<String, String> = TODO()
        override fun observeModeThinkingPresetOverrides(): Flow<Map<String, String>> = TODO()
    }
}
