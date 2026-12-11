package com.bamboomosaic.llmchat.core.agent

import com.bamboomosaic.llmchat.core.agent.tools.SaveAgentModeTool
import com.bamboomosaic.llmchat.core.domain.AppSettings
import com.bamboomosaic.llmchat.core.domain.AppLanguage
import com.bamboomosaic.llmchat.core.domain.SettingsRepository
import com.bamboomosaic.llmchat.core.domain.SshHostConfig
import com.bamboomosaic.llmchat.core.domain.ThemeMode
import com.bamboomosaic.llmchat.core.domain.UserAgentMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

/**
 * 47 轮：save_agent_mode 工具单测——校验 / 同名后缀去重 / DataStore 列表追加语义。
 * SettingsRepository 是纯接口，测试用内存 Fake（未触达成员 TODO()），不依赖 Android DataStore。
 */
class SaveAgentModeToolTest {

    /** 内存 Fake：仅 observeUserAgentModes / setUserAgentModes 有真实行为。 */
    private class FakeSettingsRepository : SettingsRepository {
        val userModes = MutableStateFlow<List<UserAgentMode>>(emptyList())

        override fun observeUserAgentModes(): Flow<List<UserAgentMode>> = userModes

        override suspend fun setUserAgentModes(modes: List<UserAgentMode>) {
            userModes.value = modes.toList()
        }

        // 以下成员本工具不触达，保持 TODO 便于及时发现意外调用
        override fun observeSettings(): Flow<AppSettings> = TODO()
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
    }

    private fun args(name: String, prompt: String): String = buildJsonObject {
        put("name", name)
        put("prompt", prompt)
    }.toString()

    // ==================== Schema ====================

    @Test
    fun saveAgentModeSchemaParsesInRegistry() {
        val registry = ToolRegistry(listOf(SaveAgentModeTool(FakeSettingsRepository())))
        assertEquals("save_agent_mode", registry.specs().single().name)
    }

    // ==================== 正常创建 ====================

    @Test
    fun saveAppendsUserModeWithUuidAndPersists() = runBlocking {
        val repo = FakeSettingsRepository()
        val result = SaveAgentModeTool(repo).execute(
            args("周报助手", "每周五自动汇总本周对话要点，生成结构化周报"),
            ToolContext(workspaceRoot = null, sessionId = "s1"),
        )
        assertTrue(result.output, result.success)
        assertTrue(result.output, result.output.contains("已创建智能体模式「周报助手」"))
        assertEquals(1, repo.userModes.value.size)
        val mode = repo.userModes.value.single()
        assertEquals("周报助手", mode.name)
        assertEquals("每周五自动汇总本周对话要点，生成结构化周报", mode.prompt)
        // id 必须是合法 UUID（UI 侧按 user:<uuid> 引用）
        assertTrue("id 应为 UUID：${mode.id}", runCatching { UUID.fromString(mode.id) }.isSuccess)
    }

    @Test
    fun saveKeepsExistingModesAndAppends() = runBlocking {
        val repo = FakeSettingsRepository()
        repo.userModes.value = listOf(UserAgentMode("old-1", "旧模式", "旧提示词"))
        SaveAgentModeTool(repo).execute(args("新模式", "新提示词"), ToolContext(null, "s1"))
        assertEquals(2, repo.userModes.value.size)
        assertEquals("旧模式", repo.userModes.value[0].name)
        assertEquals("新模式", repo.userModes.value[1].name)
    }

    // ==================== 同名去重 ====================

    @Test
    fun duplicateNameAutoSuffixes_2Then_3() = runBlocking {
        val repo = FakeSettingsRepository()
        repo.userModes.value = listOf(UserAgentMode("a", "周报助手", "p1"))
        val second = SaveAgentModeTool(repo).execute(args("周报助手", "p2"), ToolContext(null, "s1"))
        assertTrue(second.output, second.success)
        assertTrue(second.output, second.output.contains("已创建智能体模式「周报助手_2」"))
        assertTrue(second.output, second.output.contains("重名"))
        val third = SaveAgentModeTool(repo).execute(args("周报助手", "p3"), ToolContext(null, "s1"))
        assertTrue(third.output, third.success)
        assertTrue(third.output, third.output.contains("已创建智能体模式「周报助手_3」"))
        assertEquals(listOf("周报助手", "周报助手_2", "周报助手_3"), repo.userModes.value.map { it.name })
        assertEquals(listOf("p1", "p2", "p3"), repo.userModes.value.map { it.prompt })
    }

    @Test
    fun dedupeNamePureLogicCoversGapsAndFreeNames() {
        val tool = SaveAgentModeTool(FakeSettingsRepository())
        assertEquals("全新", tool.dedupeName(emptyList(), "全新"))
        assertEquals("全新", tool.dedupeName(listOf("别的"), "全新"))
        assertEquals("名字_2", tool.dedupeName(listOf("名字"), "名字"))
        assertEquals("名字_3", tool.dedupeName(listOf("名字", "名字_2"), "名字"))
        // 中间档位被占用也继续顺延（名字_2 存在而名字不存在 → 直接用名字）
        assertEquals("名字", tool.dedupeName(listOf("名字_2"), "名字"))
        assertEquals("名字_4", tool.dedupeName(listOf("名字", "名字_2", "名字_3"), "名字"))
    }

    // ==================== 参数校验 ====================

    @Test
    fun rejectsBlankOrOversizeNameAndPrompt() = runBlocking {
        val repo = FakeSettingsRepository()
        val tool = SaveAgentModeTool(repo)
        val ctx = ToolContext(null, "s1")
        assertFalse(tool.execute(args("", "提示词"), ctx).success)
        assertFalse(tool.execute(args("   ", "提示词"), ctx).success)
        assertFalse(tool.execute(args("模式A", "  "), ctx).success)
        assertFalse(tool.execute(args("长".repeat(25), "提示词"), ctx).success)
        assertFalse(tool.execute(args("模式A", "长".repeat(20_001)), ctx).success)
        assertTrue(repo.userModes.value.isEmpty())
    }

    @Test
    fun maxLengthPromptIsAcceptedAt20k() = runBlocking {
        // 49 轮：prompt 上限 4000 → 20000，边界值必须可保存且完整入库
        val repo = FakeSettingsRepository()
        val prompt = "长".repeat(20_000)
        val result = SaveAgentModeTool(repo).execute(args("满长模式", prompt), ToolContext(null, "s1"))
        assertTrue(result.output, result.success)
        assertEquals(prompt, repo.userModes.value.single { it.name == "满长模式" }.prompt)
    }

    // ==================== 存储异常 ====================

    @Test
    fun readFailureConvertsToFailedResultInsteadOfThrowing() = runBlocking {
        val repo = FakeSettingsRepository()
        val throwing = object : SettingsRepository by repo {
            override fun observeUserAgentModes(): Flow<List<UserAgentMode>> =
                flow { throw IllegalStateException("store broken") }
        }
        val result = SaveAgentModeTool(throwing).execute(args("模式B", "提示词"), ToolContext(null, "s1"))
        assertFalse(result.success)
        assertTrue(result.output, result.output.contains("读取现有模式列表失败"))
    }
}
