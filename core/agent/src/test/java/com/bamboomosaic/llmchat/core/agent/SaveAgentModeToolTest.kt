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
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

/**
 * 47 轮：save_agent_mode 工具单测——校验 / DataStore 列表追加语义。
 * SettingsRepository 是纯接口，测试用内存 Fake（未触达成员 TODO()），不依赖 Android DataStore。
 * 50 轮：构造追加 registryProvider（校验 allowed_tools 用，与 SaveSkillTool 同款 holder 模式）；
 * 新增 allowed_tools / read_file_max_chars / work_style 三参数用例；
 * 同名语义从「新建+后缀去重」改为**幂等更新（upsert）**——同名覆盖 id 不变、
 * 未传可选参数保留原值（重试安全）、返回消息区分创建/更新。
 */
class SaveAgentModeToolTest {

    /** 最小 AgentTool：仅用于构造注册表以校验 allowed_tools（parametersJson 必须是合法 JSON）。 */
    private class FakeTool(override val name: String) : AgentTool {
        override val description = "fake tool for tests"
        override val parametersJson = """{"type":"object","properties":{}}"""
        override suspend fun execute(argsJson: String, context: ToolContext) =
            ToolExecutionResult(true, "ok")
    }

    /** 测试注册表：只含三个真实感工具名，未知工具名校验据此判非法。 */
    private val registry = ToolRegistry(
        listOf(FakeTool("read_file"), FakeTool("run_code"), FakeTool("save_agent_mode")),
    )

    private fun tool(repo: FakeSettingsRepository) = SaveAgentModeTool(repo) { registry }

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

    private fun args(name: String, prompt: String, tokenBudget: Long? = null): String = buildJsonObject {
        put("name", name)
        put("prompt", prompt)
        if (tokenBudget != null) put("token_budget", tokenBudget)
    }.toString()

    // ==================== Schema ====================

    @Test
    fun saveAgentModeSchemaParsesInRegistry() {
        val local = ToolRegistry(listOf(tool(FakeSettingsRepository())))
        assertEquals("save_agent_mode", local.specs().single().name)
    }

    // ==================== 正常创建 ====================

    @Test
    fun saveAppendsUserModeWithUuidAndPersists() = runBlocking {
        val repo = FakeSettingsRepository()
        val result = tool(repo).execute(
            args("周报助手", "每周五自动汇总本周对话要点，生成结构化周报"),
            ToolContext(workspaceRoot = null, sessionId = "s1"),
        )
        assertTrue(result.output, result.success)
        assertTrue(result.output, result.output.contains("已创建智能体模式「周报助手」"))
        assertEquals(1, repo.userModes.value.size)
        val mode = repo.userModes.value.single()
        assertEquals("周报助手", mode.name)
        assertEquals("每周五自动汇总本周对话要点，生成结构化周报", mode.prompt)
        // 50 轮：未传 token_budget → 模式预算落默认 5M
        assertEquals(5_000_000L, mode.budget)
        // id 必须是合法 UUID（UI 侧按 user:<uuid> 引用）
        assertTrue("id 应为 UUID：${mode.id}", runCatching { UUID.fromString(mode.id) }.isSuccess)
    }

    @Test
    fun saveKeepsExistingModesAndAppends() = runBlocking {
        val repo = FakeSettingsRepository()
        repo.userModes.value = listOf(UserAgentMode("old-1", "旧模式", "旧提示词"))
        tool(repo).execute(args("新模式", "新提示词"), ToolContext(null, "s1"))
        assertEquals(2, repo.userModes.value.size)
        assertEquals("旧模式", repo.userModes.value[0].name)
        assertEquals("新模式", repo.userModes.value[1].name)
    }

    // ==================== 同名幂等更新（50 轮修复：upsert 替代「新建+后缀」） ====================

    @Test
    fun sameNameUpdatesInPlaceKeepsIdAndBudgetWhenOmitted() = runBlocking {
        val repo = FakeSettingsRepository()
        val tool = tool(repo)
        val ctx = ToolContext(null, "s1")
        assertTrue(tool.execute(args("周报助手", "旧提示词", tokenBudget = 20_000_000L), ctx).success)
        val created = repo.userModes.value.single()

        // 重试场景：同名再存但未传 token_budget → 原地更新，副本不产生，预算保留原值
        val second = tool.execute(args("周报助手", "新提示词"), ctx)
        assertTrue(second.output, second.success)
        assertTrue(second.output, second.output.contains("已更新已有模式「周报助手」（同名覆盖）"))
        assertEquals("同名更新不得产生副本", 1, repo.userModes.value.size)
        val updated = repo.userModes.value.single()
        assertEquals("id 必须保持不变", created.id, updated.id)
        assertEquals("新提示词", updated.prompt)
        assertEquals("未传 token_budget 应保留原预算", 20_000_000L, updated.budget)
    }

    @Test
    fun sameNameUpdateOverwritesBudgetWhenProvided() = runBlocking {
        val repo = FakeSettingsRepository()
        val tool = tool(repo)
        val ctx = ToolContext(null, "s1")
        // 创建（默认预算 5M）→ 更新时显式传入新预算 → 用新值
        assertTrue(tool.execute(args("重任务", "p1"), ctx).success)
        assertTrue(tool.execute(args("重任务", "p2", tokenBudget = 30_000_000L), ctx).success)
        assertEquals(1, repo.userModes.value.size)
        assertEquals(30_000_000L, repo.userModes.value.single().budget)
        // 越界值更新时同样 clamp 到界内
        assertTrue(tool.execute(args("重任务", "p3", tokenBudget = 1L), ctx).success)
        assertEquals(200_000L, repo.userModes.value.single().budget)
        // 名称匹配前的空白差异按 trim 后相等处理
        repo.userModes.value = listOf(UserAgentMode("id-1", "  空白名  ", "p", budget = 9_000_000L))
        val trimmedHit = tool.execute(args("空白名", "p2"), ToolContext(null, "s1"))
        assertTrue(trimmedHit.output, trimmedHit.success)
        assertTrue(trimmedHit.output, trimmedHit.output.contains("已更新已有模式「  空白名  」（同名覆盖）"))
        assertEquals("trim 后同名命中应原地更新而非新建", 1, repo.userModes.value.size)
        assertEquals(9_000_000L, repo.userModes.value.single().budget)
    }

    @Test
    fun updateKeepsUnspecifiedOptionalFieldsAndAppliesProvidedOnes() = runBlocking {
        val repo = FakeSettingsRepository()
        val tool = tool(repo)
        val ctx = ToolContext(null, "s1")
        assertTrue(
            tool.execute(argsWithExtras("开发专用", allowedTools = "read_file,run_code", readFileMaxChars = 8_000, workStyle = "one_shot"), ctx).success,
        )
        // 更新仅改 prompt（三个可选参数都没传）→ 白名单/读取上限/节奏全部保留
        assertTrue(tool.execute(args("开发专用", "新提示词"), ctx).success)
        val kept = repo.userModes.value.single()
        assertEquals("新提示词", kept.prompt)
        assertEquals(listOf("read_file", "run_code"), kept.allowedTools)
        assertEquals(8_000, kept.readFileMaxChars)
        assertEquals("one_shot", kept.workStyle)

        // 更新显式传入可选参数 → 按新值生效（allowed_tools 置空 = 解除限制）
        assertTrue(
            tool.execute(argsWithExtras("开发专用", "再改提示词", allowedTools = " "), ctx).success,
        )
        val cleared = repo.userModes.value.single()
        assertEquals(null, cleared.allowedTools)
        assertEquals(8_000, cleared.readFileMaxChars)
        assertEquals("one_shot", cleared.workStyle)
        assertTrue(
            tool.execute(argsWithExtras("开发专用", "又改提示词", workStyle = "incremental"), ctx).success,
        )
        assertEquals("incremental", repo.userModes.value.single().workStyle)
    }

    @Test
    fun differentNameStillCreatesAndMessageSaysCreated() = runBlocking {
        val repo = FakeSettingsRepository()
        repo.userModes.value = listOf(UserAgentMode("a", "周报助手", "p1"))
        val result = tool(repo).execute(args("周报助手2", "p2"), ToolContext(null, "s1"))
        assertTrue(result.output, result.success)
        assertTrue(result.output, result.output.contains("已创建智能体模式「周报助手2」"))
        assertFalse(result.output, result.output.contains("同名覆盖"))
        assertEquals(listOf("周报助手", "周报助手2"), repo.userModes.value.map { it.name })
    }

    // ==================== 参数校验 ====================

    @Test
    fun rejectsBlankOrOversizeNameAndPrompt() = runBlocking {
        val repo = FakeSettingsRepository()
        val tool = tool(repo)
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
        val result = tool(repo).execute(args("满长模式", prompt), ToolContext(null, "s1"))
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
        val result = SaveAgentModeTool(throwing) { registry }.execute(args("模式B", "提示词"), ToolContext(null, "s1"))
        assertFalse(result.success)
        assertTrue(result.output, result.output.contains("读取现有模式列表失败"))
    }

    // ==================== token_budget（50 轮：模式内置 Token 预算） ====================

    @Test
    fun tokenBudgetValidValuePersistsToMode() = runBlocking {
        val repo = FakeSettingsRepository()
        val result = tool(repo).execute(
            args("重任务模式", "提示词", tokenBudget = 20_000_000L),
            ToolContext(null, "s1"),
        )
        assertTrue(result.output, result.success)
        assertEquals(1, repo.userModes.value.size)
        assertEquals(20_000_000L, repo.userModes.value.single().budget)
    }

    @Test
    fun tokenBudgetOutOfRangeIsClampedInto200kTo50M() = runBlocking {
        val repo = FakeSettingsRepository()
        val tool = tool(repo)
        tool.execute(args("太大", "p", tokenBudget = 99_999_999L), ToolContext(null, "s1"))
        tool.execute(args("太小", "p", tokenBudget = 1L), ToolContext(null, "s1"))
        assertEquals(listOf("太大", "太小"), repo.userModes.value.map { it.name })
        assertEquals(50_000_000L, repo.userModes.value.single { it.name == "太大" }.budget)
        assertEquals(200_000L, repo.userModes.value.single { it.name == "太小" }.budget)
    }

    @Test
    fun tokenBudgetMissingOrInvalidFallsBackToDefault5M() = runBlocking {
        val repo = FakeSettingsRepository()
        val tool = tool(repo)
        // 未传 → 默认 5M
        assertTrue(tool.execute(args("未传预算", "p"), ToolContext(null, "s1")).success)
        // 非数字字符串 / 非标量 → 默认 5M
        assertTrue(
            tool.execute("""{"name":"非法预算","prompt":"p","token_budget":"abc"}""", ToolContext(null, "s1")).success,
        )
        assertTrue(
            tool.execute("""{"name":"对象预算","prompt":"p","token_budget":{"x":1}}""", ToolContext(null, "s1")).success,
        )
        assertEquals(5_000_000L, repo.userModes.value.single { it.name == "未传预算" }.budget)
        assertEquals(5_000_000L, repo.userModes.value.single { it.name == "非法预算" }.budget)
        assertEquals(5_000_000L, repo.userModes.value.single { it.name == "对象预算" }.budget)
    }

    // ==================== 50 轮：allowed_tools / read_file_max_chars / work_style ====================

    /** 50 轮：带新参数的 args（不传的参数不写入 JSON，验证「可选省略」路径）。 */
    private fun argsWithExtras(
        name: String,
        prompt: String = "提示词",
        allowedTools: String? = null,
        readFileMaxChars: Int? = null,
        workStyle: String? = null,
        thinkingPreset: String? = null,
    ): String {
        val fields = LinkedHashMap<String, kotlinx.serialization.json.JsonElement>()
        fields["name"] = JsonPrimitive(name)
        fields["prompt"] = JsonPrimitive(prompt)
        if (allowedTools != null) fields["allowed_tools"] = JsonPrimitive(allowedTools)
        if (readFileMaxChars != null) fields["read_file_max_chars"] = JsonPrimitive(readFileMaxChars)
        if (workStyle != null) fields["work_style"] = JsonPrimitive(workStyle)
        if (thinkingPreset != null) fields["thinking_preset"] = JsonPrimitive(thinkingPreset)
        return kotlinx.serialization.json.JsonObject(fields).toString()
    }

    @Test
    fun allowedToolsValidListPersistsToMode() = runBlocking {
        val repo = FakeSettingsRepository()
        val result = tool(repo).execute(
            argsWithExtras("开发专用", allowedTools = "read_file, run_code ,read_file"),
            ToolContext(null, "s1"),
        )
        assertTrue(result.output, result.success)
        val mode = repo.userModes.value.single()
        // 拆分去空白后按注册表逐名校验通过，落库（toSet 去重后回 List）
        assertEquals(listOf("read_file", "run_code"), mode.allowedTools)
        assertEquals(null, mode.readFileMaxChars)
        assertEquals("", mode.workStyle)
    }

    @Test
    fun allowedToolsEmptyOrMissingMeansUnrestricted() = runBlocking {
        val repo = FakeSettingsRepository()
        assertTrue(tool(repo).execute(argsWithExtras("无限制", allowedTools = ""), ToolContext(null, "s1")).success)
        assertTrue(tool(repo).execute(argsWithExtras("只空白", allowedTools = " , "), ToolContext(null, "s1")).success)
        assertTrue(tool(repo).execute(argsWithExtras("没传", allowedTools = null), ToolContext(null, "s1")).success)
        assertEquals(
            listOf("无限制", "只空白", "没传"),
            repo.userModes.value.map { it.name },
        )
        assertTrue(repo.userModes.value.all { it.allowedTools == null })
    }

    @Test
    fun allowedToolsUnknownToolIsRejectedAndNothingPersisted() = runBlocking {
        val repo = FakeSettingsRepository()
        val result = tool(repo).execute(
            argsWithExtras("坏白名单", allowedTools = "read_file, not_a_tool"),
            ToolContext(null, "s1"),
        )
        assertFalse(result.success)
        assertTrue(result.output, result.output.contains("未知工具"))
        assertTrue(result.output, result.output.contains("not_a_tool"))
        // 报错信息列出可用工具，便于模型自纠
        assertTrue(result.output, result.output.contains("save_agent_mode"))
        assertTrue("校验失败不得落库", repo.userModes.value.isEmpty())
    }

    @Test
    fun allowedToolsUnavailableRegistryIsRejected() = runBlocking {
        val repo = FakeSettingsRepository()
        // 注册表不可用（holder 未回填）→ 校验失败转失败结果
        val result = SaveAgentModeTool(repo) { null }.execute(
            argsWithExtras("无表模式", allowedTools = "read_file"),
            ToolContext(null, "s1"),
        )
        assertFalse(result.success)
        assertTrue(result.output, result.output.contains("注册表不可用"))
        assertTrue(repo.userModes.value.isEmpty())
    }

    @Test
    fun readFileMaxCharsClampedInto5kTo100k() = runBlocking {
        val repo = FakeSettingsRepository()
        assertTrue(tool(repo).execute(argsWithExtras("超大", readFileMaxChars = 999_999), ToolContext(null, "s1")).success)
        assertTrue(tool(repo).execute(argsWithExtras("太小", readFileMaxChars = 1), ToolContext(null, "s1")).success)
        assertTrue(tool(repo).execute(argsWithExtras("贴下界", readFileMaxChars = 5_000), ToolContext(null, "s1")).success)
        assertTrue(tool(repo).execute(argsWithExtras("贴上界", readFileMaxChars = 100_000), ToolContext(null, "s1")).success)
        assertEquals(100_000, repo.userModes.value.single { it.name == "超大" }.readFileMaxChars)
        assertEquals(5_000, repo.userModes.value.single { it.name == "太小" }.readFileMaxChars)
        assertEquals(5_000, repo.userModes.value.single { it.name == "贴下界" }.readFileMaxChars)
        assertEquals(100_000, repo.userModes.value.single { it.name == "贴上界" }.readFileMaxChars)
        // 未传 → null（引擎默认 10 万）
        assertTrue(tool(repo).execute(argsWithExtras("未传上限"), ToolContext(null, "s1")).success)
        assertEquals(null, repo.userModes.value.single { it.name == "未传上限" }.readFileMaxChars)
        // 非数字字符串 / 非标量 → null
        assertTrue(
            tool(repo).execute("""{"name":"非法上限","prompt":"p","read_file_max_chars":"abc"}""", ToolContext(null, "s1")).success,
        )
        assertTrue(
            tool(repo).execute("""{"name":"对象上限","prompt":"p","read_file_max_chars":{"x":1}}""", ToolContext(null, "s1")).success,
        )
        assertEquals(null, repo.userModes.value.single { it.name == "非法上限" }.readFileMaxChars)
        assertEquals(null, repo.userModes.value.single { it.name == "对象上限" }.readFileMaxChars)
    }

    @Test
    fun validWorkStylePersistsAndInvalidIgnoredAsEmpty() = runBlocking {
        val repo = FakeSettingsRepository()
        assertTrue(
            tool(repo).execute(argsWithExtras("一杆流", workStyle = "one_shot"), ToolContext(null, "s1")).success,
        )
        assertTrue(
            tool(repo).execute(argsWithExtras("小步走", workStyle = "incremental"), ToolContext(null, "s1")).success,
        )
        assertEquals("one_shot", repo.userModes.value.single { it.name == "一杆流" }.workStyle)
        assertEquals("incremental", repo.userModes.value.single { it.name == "小步走" }.workStyle)
        // 非法值（如 rapid）按约定忽略为空（不约束节奏），不报错
        assertTrue(
            tool(repo).execute(argsWithExtras("坏节奏", workStyle = "rapid"), ToolContext(null, "s1")).success,
        )
        assertEquals("", repo.userModes.value.single { it.name == "坏节奏" }.workStyle)
        // 未传 → 空串
        assertTrue(tool(repo).execute(argsWithExtras("没传节奏"), ToolContext(null, "s1")).success)
        assertEquals("", repo.userModes.value.single { it.name == "没传节奏" }.workStyle)
    }

    // ==================== 56 轮：thinking_preset（思考预设） ====================

    @Test
    fun thinkingPresetValidValuesPersistToMode() = runBlocking {
        val repo = FakeSettingsRepository()
        assertTrue(
            tool(repo).execute(argsWithExtras("极简派", thinkingPreset = "short_direct"), ToolContext(null, "s1")).success,
        )
        assertTrue(
            tool(repo).execute(argsWithExtras("均衡派", thinkingPreset = "standard"), ToolContext(null, "s1")).success,
        )
        assertTrue(
            tool(repo).execute(argsWithExtras("深谋派", thinkingPreset = "deep_plan"), ToolContext(null, "s1")).success,
        )
        assertEquals("short_direct", repo.userModes.value.single { it.name == "极简派" }.thinkingPreset)
        assertEquals("standard", repo.userModes.value.single { it.name == "均衡派" }.thinkingPreset)
        assertEquals("deep_plan", repo.userModes.value.single { it.name == "深谋派" }.thinkingPreset)
    }

    @Test
    fun thinkingPresetCustomTextAcceptedAsModePrivatePreset() = runBlocking {
        val repo = FakeSettingsRepository()
        val tool = tool(repo)
        val ctx = ToolContext(null, "s1")
        // 57 轮双语义：非共享 id 的非空文本不再失败——trim 后收下，成为该模式专属预设原文
        val custom = "先想清楚再动手，动手后每一步都报告依据"
        val created = tool.execute(argsWithExtras("私房模式", thinkingPreset = custom), ctx)
        assertTrue(created.output, created.success)
        assertEquals(custom, repo.userModes.value.single { it.name == "私房模式" }.thinkingPreset)
        // upsert 更新：同名再存换成另一段专属文本 → 覆盖成功
        val updated = tool.execute(argsWithExtras("私房模式", prompt = "改提示词", thinkingPreset = "三思而后行"), ctx)
        assertTrue(updated.output, updated.success)
        assertTrue(updated.output, updated.output.contains("已更新已有模式"))
        assertEquals("三思而后行", repo.userModes.value.single { it.name == "私房模式" }.thinkingPreset)
        // 其他模式互不影响：另建一个共享 id 模式，两模式预设各自保留
        assertTrue(tool.execute(argsWithExtras("共享派", thinkingPreset = "deep_plan"), ctx).success)
        assertEquals("deep_plan", repo.userModes.value.single { it.name == "共享派" }.thinkingPreset)
        assertEquals("三思而后行", repo.userModes.value.single { it.name == "私房模式" }.thinkingPreset)
    }

    @Test
    fun thinkingPresetOmittedOrEmptyMeansNone() = runBlocking {
        val repo = FakeSettingsRepository()
        // 未传 → 新建默认 NONE（""，不注入）
        assertTrue(tool(repo).execute(argsWithExtras("没传预设"), ToolContext(null, "s1")).success)
        assertEquals("", repo.userModes.value.single { it.name == "没传预设" }.thinkingPreset)
        // 显式传空串 → 清除为 NONE
        assertTrue(tool(repo).execute(argsWithExtras("清预设", thinkingPreset = " "), ToolContext(null, "s1")).success)
        assertEquals("", repo.userModes.value.single { it.name == "清预设" }.thinkingPreset)
    }

    @Test
    fun thinkingPresetUpsertKeepsOriginalWhenOmittedAndAppliesProvided() = runBlocking {
        val repo = FakeSettingsRepository()
        val tool = tool(repo)
        val ctx = ToolContext(null, "s1")
        assertTrue(tool.execute(argsWithExtras("研究助手", thinkingPreset = "deep_plan"), ctx).success)
        // 重试场景：更新未传 thinking_preset → 沿用原值（重试安全），id 不变
        assertTrue(tool.execute(argsWithExtras("研究助手", prompt = "新提示词"), ctx).success)
        assertEquals("未传预设应保留原值", "deep_plan", repo.userModes.value.single().thinkingPreset)
        // 更新显式传新值 → 覆盖
        assertTrue(tool.execute(argsWithExtras("研究助手", prompt = "又改", thinkingPreset = "short_direct"), ctx).success)
        assertEquals("short_direct", repo.userModes.value.single().thinkingPreset)
        // 更新显式传空串 → 清除为 NONE
        assertTrue(tool.execute(argsWithExtras("研究助手", prompt = "再改", thinkingPreset = ""), ctx).success)
        assertEquals("", repo.userModes.value.single().thinkingPreset)
    }
}
