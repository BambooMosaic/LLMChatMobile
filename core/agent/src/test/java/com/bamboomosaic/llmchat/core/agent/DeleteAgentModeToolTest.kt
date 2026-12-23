package com.bamboomosaic.llmchat.core.agent

import com.bamboomosaic.llmchat.core.agent.tools.DeleteAgentModeTool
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
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 50 轮：delete_agent_mode 工具单测——按名精确删除、「name_数字」后缀副本一次清理、
 * 未找到时报错并列出现存清单、存储读写异常转失败结果。
 * SettingsRepository 是纯接口，测试用内存 Fake（未触达成员 TODO()），不依赖 Android DataStore。
 */
class DeleteAgentModeToolTest {

    private fun tool(repo: FakeSettingsRepository) = DeleteAgentModeTool(repo)

    /** 内存 Fake：仅 observeUserAgentModes / setUserAgentModes 有真实行为。 */
    private class FakeSettingsRepository : SettingsRepository {
        val userModes = MutableStateFlow<List<UserAgentMode>>(emptyList())

        override fun observeUserAgentModes(): Flow<List<UserAgentMode>> = userModes

        override suspend fun setUserAgentModes(modes: List<UserAgentMode>) {
            userModes.value = modes.toList()
        }

        // 56 轮修复：内置模式思考预设覆盖（内存表；本工具不触达，与真实存储语义一致防编译缺成员）
        val presetOverrides = MutableStateFlow<Map<String, String>>(emptyMap())

        override suspend fun setModeThinkingPresetOverride(modeId: String, presetId: String) {
            presetOverrides.value =
                if (presetId.isBlank()) presetOverrides.value - modeId
                else presetOverrides.value + (modeId to presetId)
        }

        override suspend fun modeThinkingPresetOverrides(): Map<String, String> = presetOverrides.value

        override fun observeModeThinkingPresetOverrides(): Flow<Map<String, String>> = presetOverrides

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
        // 56 轮：上轮的 4 个思考双写方法桩已随接口方法删除而移除（思考预设收敛进 UserAgentMode.thinkingPreset）
        override suspend fun setDraft(conversationId: String, text: String) = TODO()
        override suspend fun getDraft(conversationId: String): String = TODO()
        override fun observeMajorVersionChanged(): Flow<Boolean> = TODO()
        override suspend fun markMajorVersionNoticeSeen() = TODO()
        override fun observeModeUserPrompt(modeId: String): Flow<String?> = TODO()
        override suspend fun setModeUserPrompt(modeId: String, prompt: String?) = TODO()
        override fun observeModeCustomParams(modeId: String): Flow<Pair<Float, Float>?> = TODO()
        override suspend fun setModeCustomParams(modeId: String, temperature: Float, topP: Float) = TODO()
    }

    private fun args(name: String): String = """{"name":"$name"}"""

    // ==================== Schema ====================

    @Test
    fun deleteAgentModeSchemaParsesInRegistry() {
        val local = ToolRegistry(listOf(tool(FakeSettingsRepository())))
        assertEquals("delete_agent_mode", local.specs().single().name)
    }

    // ==================== 按名删除 ====================

    @Test
    fun deletesExactNameKeepsOthersAndOrder() = runBlocking {
        val repo = FakeSettingsRepository()
        repo.userModes.value = listOf(
            UserAgentMode("id-1", "周报助手", "p1"),
            UserAgentMode("id-2", "别的模式", "p2"),
            UserAgentMode("id-3", "第三个", "p3"),
        )
        val result = tool(repo).execute(args("别的模式"), ToolContext(null, "s1"))
        assertTrue(result.output, result.success)
        assertTrue(result.output, result.output.contains("已删除模式「别的模式」（共 1 个）"))
        assertEquals(listOf("周报助手", "第三个"), repo.userModes.value.map { it.name })
        assertEquals(listOf("id-1", "id-3"), repo.userModes.value.map { it.id })
    }

    @Test
    fun suffixCopiesCleanedInOneCall() = runBlocking {
        val repo = FakeSettingsRepository()
        // 真机 e2e 曾堆积的同名后缀副本场景：精确名 + _2/_3 一次全清
        repo.userModes.value = listOf(
            UserAgentMode("id-1", "周报助手", "p1"),
            UserAgentMode("id-2", "周报助手_2", "p2"),
            UserAgentMode("id-3", "周报助手_3", "p3"),
            UserAgentMode("id-4", "无关模式", "p4"),
        )
        val result = tool(repo).execute(args("周报助手"), ToolContext(null, "s1"))
        assertTrue(result.output, result.success)
        assertTrue(result.output, result.output.contains("共 3 个"))
        assertTrue(result.output, result.output.contains("周报助手、周报助手_2、周报助手_3"))
        assertEquals(listOf("无关模式"), repo.userModes.value.map { it.name })
    }

    @Test
    fun nonNumericTailsAndPrefixMatchesAreNotTreatedAsCopies() = runBlocking {
        val repo = FakeSettingsRepository()
        repo.userModes.value = listOf(
            UserAgentMode("id-1", "周报助手_x", "px"),    // 非数字后缀不算副本
            UserAgentMode("id-2", "前缀周报助手", "pp"),  // 仅前缀包含不算副本
            UserAgentMode("id-3", "周报助手_10x", "p10x"), // 数字后带字符不算副本
        )
        val result = tool(repo).execute(args("周报助手"), ToolContext(null, "s1"))
        assertFalse(result.output, result.success)
        assertTrue(result.output, result.output.contains("未找到模式「周报助手」"))
        assertEquals(
            "非「纯数字后缀」的相近名都不得误删",
            listOf("周报助手_x", "前缀周报助手", "周报助手_10x"),
            repo.userModes.value.map { it.name },
        )
    }

    @Test
    fun deletingExplicitSuffixNameOnlyHitsThatCopy() = runBlocking {
        val repo = FakeSettingsRepository()
        repo.userModes.value = listOf(
            UserAgentMode("id-1", "周报助手", "p1"),
            UserAgentMode("id-2", "周报助手_2", "p2"),
        )
        val result = tool(repo).execute(args("周报助手_2"), ToolContext(null, "s1"))
        assertTrue(result.output, result.success)
        assertEquals(listOf("周报助手"), repo.userModes.value.map { it.name })
    }

    // ==================== 未找到 / 参数校验 ====================

    @Test
    fun notFoundReturnsFailureListingExistingNames() = runBlocking {
        val repo = FakeSettingsRepository()
        repo.userModes.value = listOf(UserAgentMode("id-1", "模式A", "p1"), UserAgentMode("id-2", "模式B", "p2"))
        val result = tool(repo).execute(args("不存在"), ToolContext(null, "s1"))
        assertFalse(result.success)
        assertTrue(result.output, result.output.contains("未找到模式「不存在」"))
        assertTrue(result.output, result.output.contains("模式A、模式B"))
        assertEquals("未找到时不得改动列表", 2, repo.userModes.value.size)
    }

    @Test
    fun emptyListReportsNothingToDelete() = runBlocking {
        val repo = FakeSettingsRepository()
        val result = tool(repo).execute(args("任何"), ToolContext(null, "s1"))
        assertFalse(result.success)
        assertTrue(result.output, result.output.contains("当前没有可删除的自定义模式"))
    }

    @Test
    fun blankOrMissingNameIsRejected() = runBlocking {
        val repo = FakeSettingsRepository()
        assertFalse(tool(repo).execute(args(""), ToolContext(null, "s1")).success)
        assertFalse(tool(repo).execute(args("   "), ToolContext(null, "s1")).success)
        assertFalse(tool(repo).execute("not json", ToolContext(null, "s1")).success)
        assertFalse(tool(repo).execute("""{"prompt":"缺少name"}""", ToolContext(null, "s1")).success)
        assertTrue(repo.userModes.value.isEmpty())
    }

    // ==================== 存储异常 ====================

    @Test
    fun readFailureConvertsToFailedResultInsteadOfThrowing() = runBlocking {
        val repo = FakeSettingsRepository()
        val throwing = object : SettingsRepository by repo {
            override fun observeUserAgentModes(): Flow<List<UserAgentMode>> =
                flow { throw IllegalStateException("store broken") }
        }
        val result = DeleteAgentModeTool(throwing).execute(args("任意"), ToolContext(null, "s1"))
        assertFalse(result.success)
        assertTrue(result.output, result.output.contains("读取现有模式列表失败"))
    }

    @Test
    fun writeFailureConvertsToFailedResultInsteadOfThrowing() = runBlocking {
        val repo = FakeSettingsRepository()
        repo.userModes.value = listOf(UserAgentMode("id-1", "周报助手", "p1"))
        val throwing = object : SettingsRepository by repo {
            override suspend fun setUserAgentModes(modes: List<UserAgentMode>) {
                throw IllegalStateException("disk full")
            }
        }
        val result = DeleteAgentModeTool(throwing).execute(args("周报助手"), ToolContext(null, "s1"))
        assertFalse(result.success)
        assertTrue(result.output, result.output.contains("保存模式列表失败"))
    }
}
