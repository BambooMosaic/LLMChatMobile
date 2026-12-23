package com.bamboomosaic.llmchat.core.agent

import com.bamboomosaic.llmchat.core.agent.skill.AgentModes
import com.bamboomosaic.llmchat.core.agent.skill.ThinkingPresets
import com.bamboomosaic.llmchat.core.domain.UserAgentMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 47 轮：智能体模式注册表（内置 5 模式 + user:<uuid> 解析 + 轮次调整）单测。 */
class AgentModesTest {

    // ==================== isBuiltIn ====================

    @Test
    fun isBuiltInFlagsExactlyTheFiveBuiltIns() {
        for (id in listOf(AgentModes.STANDARD, AgentModes.DEV, AgentModes.FILE, AgentModes.MAX, AgentModes.ECON)) {
            assertTrue("应视为内置：$id", AgentModes.isBuiltIn(id))
        }
        assertFalse(AgentModes.isBuiltIn("user:abc-123"))
        assertFalse(AgentModes.isBuiltIn("nope"))
        assertFalse(AgentModes.isBuiltIn(""))
    }

    // ==================== promptFor ====================

    @Test
    fun promptForStandardIsEmptyString() {
        assertEquals("", AgentModes.promptFor(AgentModes.STANDARD, emptyList()))
    }

    @Test
    fun builtInPromptsAreNonBlankDistinctAndMentionOwnTraits() {
        val prompts = listOf(AgentModes.DEV, AgentModes.FILE, AgentModes.MAX, AgentModes.ECON)
            .associateWith { AgentModes.promptFor(it, emptyList()) }
        for ((id, prompt) in prompts) {
            assertTrue("内置模式 $id 提示词不应为空", prompt.isNotBlank())
        }
        assertEquals(prompts.values.size, prompts.values.toSet().size)
        assertTrue(prompts.getValue(AgentModes.DEV).contains("run_code"))
        assertTrue(prompts.getValue(AgentModes.FILE).contains("create_docx"))
        assertTrue(prompts.getValue(AgentModes.MAX).contains("交叉验证"))
        assertTrue(prompts.getValue(AgentModes.ECON).contains("ask_user"))
    }

    @Test
    fun promptForUserModeMatchesPrefixedIdAndFallsBackToEmpty() {
        val weekly = UserAgentMode(id = "abc-123", name = "周报助手", prompt = "每周五生成结构化周报")
        val other = UserAgentMode(id = "def-456", name = "其他", prompt = "别的指令")
        val modes = listOf(weekly, other)
        assertEquals(weekly.prompt, AgentModes.promptFor("user:abc-123", modes))
        // 未匹配的 user id / 未知 id / 空串 → 空提示词
        assertEquals("", AgentModes.promptFor("user:missing", modes))
        assertEquals("", AgentModes.promptFor("user:", modes))
        assertEquals("", AgentModes.promptFor("nope", modes))
        assertEquals("", AgentModes.promptFor("", modes))
        // 用户列表里与某内置 id 同名的 prompt 不影响内置分支
        assertEquals("", AgentModes.promptFor(AgentModes.STANDARD, modes))
    }

    // ==================== adjustedIterations ====================

    @Test
    fun adjustedIterationsDoublesForMaxAndHalvesForEconWithFloor() {
        assertEquals(50, AgentModes.adjustedIterations(25, AgentModes.MAX))
        assertEquals(0, AgentModes.adjustedIterations(0, AgentModes.MAX))
        assertEquals(12, AgentModes.adjustedIterations(25, AgentModes.ECON))
        // 保底 3 轮：base/2 低于 3 时抬到 3
        assertEquals(3, AgentModes.adjustedIterations(4, AgentModes.ECON))
        assertEquals(3, AgentModes.adjustedIterations(1, AgentModes.ECON))
        // 其余模式（含未知）原样返回
        for (id in listOf(AgentModes.STANDARD, AgentModes.DEV, AgentModes.FILE, "user:x", "nope")) {
            assertEquals(25, AgentModes.adjustedIterations(25, id))
        }
        // 52 轮：结果统一封顶 100（max 档 base=80 时 ×2=160 → 100；其余档超 100 同样封顶）
        assertEquals(100, AgentModes.adjustedIterations(80, AgentModes.MAX))
        assertEquals(100, AgentModes.adjustedIterations(100, AgentModes.MAX))
        assertEquals(100, AgentModes.adjustedIterations(300, AgentModes.STANDARD))
        assertEquals(100, AgentModes.adjustedIterations(300, AgentModes.ECON))
    }

    // ==================== modeName ====================

    @Test
    fun modeNameMapsBuiltInsAndReturnsEmptyForOthers() {
        assertEquals("标准模式", AgentModes.modeName(AgentModes.STANDARD))
        assertEquals("开发模式", AgentModes.modeName(AgentModes.DEV))
        assertEquals("文件模式", AgentModes.modeName(AgentModes.FILE))
        assertEquals("最大模式", AgentModes.modeName(AgentModes.MAX))
        assertEquals("节能模式", AgentModes.modeName(AgentModes.ECON))
        assertEquals("", AgentModes.modeName("user:abc"))
        assertEquals("", AgentModes.modeName("nope"))
        // 常量与 id 语义对齐（防止误改常量值）
        assertNotEquals(AgentModes.MAX, AgentModes.ECON)
    }

    // ==================== budgetFor（50 轮：模式内置 Token 预算） ====================

    @Test
    fun budgetForBuiltInModesFollowTieredDefaults() {
        // 标准/开发/文件 5M；最大 20M；节能 1M（硬编码防漂移）
        assertEquals(5_000_000L, AgentModes.budgetFor(AgentModes.STANDARD, emptyList()))
        assertEquals(5_000_000L, AgentModes.budgetFor(AgentModes.DEV, emptyList()))
        assertEquals(5_000_000L, AgentModes.budgetFor(AgentModes.FILE, emptyList()))
        assertEquals(20_000_000L, AgentModes.budgetFor(AgentModes.MAX, emptyList()))
        assertEquals(1_000_000L, AgentModes.budgetFor(AgentModes.ECON, emptyList()))
        // 内置模式预算不受用户模式列表干扰
        val decoy = UserAgentMode(id = AgentModes.STANDARD, name = "伪标准", prompt = "p", budget = 1L)
        assertEquals(5_000_000L, AgentModes.budgetFor(AgentModes.STANDARD, listOf(decoy)))
    }

    @Test
    fun budgetForUserModeUsesOwnBudgetAndFallsBackOnInvalid() {
        val rich = UserAgentMode(id = "rich-1", name = "重型", prompt = "p", budget = 50_000_000L)
        val zero = UserAgentMode(id = "zero-1", name = "坏数据0", prompt = "p", budget = 0L)
        val negative = UserAgentMode(id = "neg-1", name = "坏数据负", prompt = "p", budget = -5L)
        val modes = listOf(rich, zero, negative)
        assertEquals(50_000_000L, AgentModes.budgetFor("user:rich-1", modes))
        // budget ≤ 0 视为非法 → 回退默认 5M
        assertEquals(5_000_000L, AgentModes.budgetFor("user:zero-1", modes))
        assertEquals(5_000_000L, AgentModes.budgetFor("user:neg-1", modes))
        // 未匹配的 user id → 默认 5M
        assertEquals(5_000_000L, AgentModes.budgetFor("user:missing", modes))
        // 与 promptFor 同语义：去前缀的裸 id 也能匹配
        assertEquals(50_000_000L, AgentModes.budgetFor("rich-1", modes))
    }

    @Test
    fun budgetForUnknownIdsFallBackToDefault() {
        assertEquals(5_000_000L, AgentModes.budgetFor("nope", emptyList()))
        assertEquals(5_000_000L, AgentModes.budgetFor("", emptyList()))
    }

    // ==================== allowedToolsFor / readFileMaxCharsFor / workStyleLineFor（50 轮） ====================

    @Test
    fun builtInModesHaveNoToolReadCapOrWorkStyleRestrictions() {
        // 内置五模式三件套全空（预设留空）：不限制工具 / 默认读取上限 / 不附加节奏偏好
        for (id in listOf(AgentModes.STANDARD, AgentModes.DEV, AgentModes.FILE, AgentModes.MAX, AgentModes.ECON)) {
            assertEquals("内置模式 $id 不应限制工具", null, AgentModes.allowedToolsFor(id, emptyList()))
            assertEquals("内置模式 $id 不应收窄 read_file 上限", null, AgentModes.readFileMaxCharsFor(id, emptyList()))
            assertEquals("内置模式 $id 不应附加工作偏好", "", AgentModes.workStyleLineFor(id, emptyList()))
        }
    }

    @Test
    fun userModeRestrictionsAreResolvedFromModeFields() {
        val mode = UserAgentMode(
            id = "limited-1",
            name = "受限模式",
            prompt = "p",
            budget = 1_000_000L,
            allowedTools = listOf("read_file", "run_code", "read_file"),
            readFileMaxChars = 20_000,
            workStyle = AgentModes.WORK_STYLE_ONE_SHOT,
        )
        // 白名单转集合并去重；上限原样；one_shot → 对应提示行（含 [工作偏好] 前缀，供 VM 直接拼接）
        assertEquals(setOf("read_file", "run_code"), AgentModes.allowedToolsFor("user:limited-1", listOf(mode)))
        assertEquals(20_000, AgentModes.readFileMaxCharsFor("user:limited-1", listOf(mode)))
        val oneShot = AgentModes.workStyleLineFor("user:limited-1", listOf(mode))
        assertTrue("one_shot 提示行应含 [工作偏好] 前缀：$oneShot", oneShot.startsWith("\n\n[工作偏好]"))
        assertTrue(oneShot.contains("一次性"))
        // 去前缀裸 id 同语义
        assertEquals(setOf("read_file", "run_code"), AgentModes.allowedToolsFor("limited-1", listOf(mode)))
    }

    @Test
    fun userModeIncrementalStyleProducesSmallStepsLine() {
        val mode = UserAgentMode(id = "inc-1", name = "小步", prompt = "p", workStyle = AgentModes.WORK_STYLE_INCREMENTAL)
        val line = AgentModes.workStyleLineFor("user:inc-1", listOf(mode))
        assertTrue("incremental 提示行应含 [工作偏好] 前缀：$line", line.startsWith("\n\n[工作偏好]"))
        assertTrue(line.contains("小步"))
    }

    @Test
    fun userModeInvalidRestrictionValuesFallBackToNoRestriction() {
        val emptyTools = UserAgentMode(id = "e1", name = "空白名单", prompt = "p", allowedTools = emptyList())
        assertEquals("空白名单视为不限制", null, AgentModes.allowedToolsFor("user:e1", listOf(emptyTools)))
        val overCap = UserAgentMode(id = "e2", name = "超上限", prompt = "p", readFileMaxChars = 200_000)
        assertEquals("越界上限回退默认", null, AgentModes.readFileMaxCharsFor("user:e2", listOf(overCap)))
        val underCap = UserAgentMode(id = "e3", name = "低于下限", prompt = "p", readFileMaxChars = 100)
        assertEquals(null, AgentModes.readFileMaxCharsFor("user:e3", listOf(underCap)))
        val badStyle = UserAgentMode(id = "e4", name = "坏节奏", prompt = "p", workStyle = "rapid")
        assertEquals("非法 workStyle 忽略为不附加", "", AgentModes.workStyleLineFor("user:e4", listOf(badStyle)))
    }

    @Test
    fun restrictionsForUnknownAndMissingModesFallBackToUnrestricted() {
        assertEquals(null, AgentModes.allowedToolsFor("user:missing", emptyList()))
        assertEquals(null, AgentModes.readFileMaxCharsFor("nope", emptyList()))
        assertEquals("", AgentModes.workStyleLineFor("", emptyList()))
    }

    @Test
    fun builtInIdsAreNotHijackedByUserModeRestrictions() {
        // 与内置 id 同 id 的用户模式不得劫持内置模式的限制语义
        val decoy = UserAgentMode(
            id = AgentModes.MAX,
            name = "伪最大",
            prompt = "p",
            allowedTools = listOf("read_file"),
            readFileMaxChars = 5_000,
            workStyle = AgentModes.WORK_STYLE_INCREMENTAL,
        )
        val modes = listOf(decoy)
        assertEquals(null, AgentModes.allowedToolsFor(AgentModes.MAX, modes))
        assertEquals(null, AgentModes.readFileMaxCharsFor(AgentModes.MAX, modes))
        assertEquals("", AgentModes.workStyleLineFor(AgentModes.MAX, modes))
        // 预算同理不被劫持
        assertEquals(20_000_000L, AgentModes.budgetFor(AgentModes.MAX, modes))
    }

    // ==================== 56 轮：思考预设 ====================

    @Test
    fun thinkingPresetRegistryBasics() {
        // 注册表：三个具名预设；NONE 是「未选择」空值不入可选列表
        assertEquals(listOf("short_direct", "standard", "deep_plan"), ThinkingPresets.ALL)
        assertTrue(ThinkingPresets.isValid("short_direct"))
        assertTrue(ThinkingPresets.isValid("standard"))
        assertTrue(ThinkingPresets.isValid("deep_plan"))
        assertFalse("NONE 不是可选预设", ThinkingPresets.isValid(ThinkingPresets.NONE))
        assertFalse(ThinkingPresets.isValid("extreme"))
        // 注入文本：NONE / 未知 → 空串；三个合法值均非空（硬编码 id 防漂移）
        assertEquals("", ThinkingPresets.promptFor(ThinkingPresets.NONE))
        assertEquals("", ThinkingPresets.promptFor("extreme"))
        for (id in ThinkingPresets.ALL) {
            assertTrue("预设 $id 注入文本不应为空", ThinkingPresets.promptFor(id).isNotBlank())
        }
        // 57 轮：双语义——isSharedId 与 isValid 同口径；lineFor 空白→""、共享 id→模板、其他非空→专属原文
        assertTrue(ThinkingPresets.isSharedId("standard"))
        assertFalse("非共享 id 不是非法值，而是专属预设原文", ThinkingPresets.isSharedId("extreme"))
        assertFalse(ThinkingPresets.isSharedId(ThinkingPresets.NONE))
        assertEquals("", ThinkingPresets.lineFor(""))
        assertEquals("", ThinkingPresets.lineFor("   "))
        assertEquals(
            "共享 id 走模板",
            ThinkingPresets.promptFor(ThinkingPresets.DEEP_PLAN),
            ThinkingPresets.lineFor(ThinkingPresets.DEEP_PLAN),
        )
        assertEquals(
            "非共享 id 非空文本 trim 后原样返回（裸正文，前缀由 AgentModes 统一拼）",
            "每次只做一步",
            ThinkingPresets.lineFor("  每次只做一步  "),
        )
    }

    @Test
    fun builtInModesMapToExpectedThinkingPresets() {
        // 内置预设映射（提案值，内置预设可调）：standard 不注入；dev/file/econ 简短直接；max 深度规划
        assertEquals(ThinkingPresets.NONE, AgentModes.thinkingPresetFor(AgentModes.STANDARD, emptyList()))
        assertEquals(ThinkingPresets.SHORT_DIRECT, AgentModes.thinkingPresetFor(AgentModes.DEV, emptyList()))
        assertEquals(ThinkingPresets.SHORT_DIRECT, AgentModes.thinkingPresetFor(AgentModes.FILE, emptyList()))
        assertEquals(ThinkingPresets.DEEP_PLAN, AgentModes.thinkingPresetFor(AgentModes.MAX, emptyList()))
        assertEquals(ThinkingPresets.SHORT_DIRECT, AgentModes.thinkingPresetFor(AgentModes.ECON, emptyList()))
        // 未知 id / 空串 → NONE（不注入）
        assertEquals(ThinkingPresets.NONE, AgentModes.thinkingPresetFor("nope", emptyList()))
        assertEquals(ThinkingPresets.NONE, AgentModes.thinkingPresetFor("", emptyList()))
    }

    @Test
    fun promptForInjectsPresetLineForBuiltIns() {
        // max → [思考预设] 深度规划语义；standard → 无注入行（保持空提示词）
        val maxPrompt = AgentModes.promptFor(AgentModes.MAX, emptyList())
        assertTrue("max 应含 [思考预设] 注入行：$maxPrompt", maxPrompt.contains("\n\n[思考预设] "))
        assertTrue("max 应含深度规划语义：$maxPrompt", maxPrompt.contains("完整方案设计"))
        assertEquals("", AgentModes.promptFor(AgentModes.STANDARD, emptyList()))
        // dev/file/econ → 简短直接语义（注入行拼在原有提示词之后）
        val devPrompt = AgentModes.promptFor(AgentModes.DEV, emptyList())
        assertTrue(devPrompt.contains("[思考预设]"))
        assertTrue("dev 应含简短直接语义：$devPrompt", devPrompt.contains("立即发起工具调用"))
        val econPrompt = AgentModes.promptFor(AgentModes.ECON, emptyList())
        assertTrue(econPrompt.contains("[思考预设]"))
        // 内置提示词正文不被预设行破坏（原有关键词仍在）
        assertTrue(devPrompt.contains("run_code"))
        assertTrue(econPrompt.contains("ask_user"))
    }

    @Test
    fun userModeThinkingPresetInjectsSharedTemplateAndCustomText() {
        // 共享 id → 注入共享模板（deep_plan → 深度规划语义）
        val deep = UserAgentMode(id = "deep-1", name = "深想", prompt = "主体指令", thinkingPreset = "deep_plan")
        val prompt = AgentModes.promptFor("user:deep-1", listOf(deep))
        assertTrue("注入行应拼在用户模式提示词之后：$prompt", prompt.startsWith("主体指令"))
        assertTrue("用户模式应并入 [思考预设] 行：$prompt", prompt.contains("\n\n[思考预设] "))
        assertTrue(prompt.contains("完整方案设计"))
        // 去前缀裸 id 同语义
        assertTrue(AgentModes.promptFor("deep-1", listOf(deep)).contains("[思考预设]"))
        // thinkingPresetFor 原样返回共享 id
        assertEquals("deep_plan", AgentModes.thinkingPresetFor("user:deep-1", listOf(deep)))
        // 57 轮双语义：非共享 id 的非空文本 = 模式专属预设原文，原样注入（不再回退 NONE）
        val custom = UserAgentMode(id = "custom-1", name = "定制", prompt = "主体指令", thinkingPreset = "每次只做一步，做完必须复述结论")
        val customPrompt = AgentModes.promptFor("user:custom-1", listOf(custom))
        assertTrue("专属原文注入行应拼在提示词之后：$customPrompt", customPrompt.startsWith("主体指令"))
        assertTrue(
            "专属原文应原样注入：$customPrompt",
            customPrompt.contains("\n\n[思考预设] 每次只做一步，做完必须复述结论"),
        )
        assertFalse("专属文本不得混入共享模板语义：$customPrompt", customPrompt.contains("完整方案设计"))
        assertEquals(
            "专属文本 thinkingPresetFor 原样返回",
            "每次只做一步，做完必须复述结论",
            AgentModes.thinkingPresetFor("user:custom-1", listOf(custom)),
        )
        // 空白仍归一 NONE（不注入）
        val blank = UserAgentMode(id = "blank-1", name = "空白", prompt = "主体指令", thinkingPreset = "   ")
        assertEquals("空白预设不注入", "主体指令", AgentModes.promptFor("user:blank-1", listOf(blank)))
        assertEquals(ThinkingPresets.NONE, AgentModes.thinkingPresetFor("user:blank-1", listOf(blank)))
    }

    @Test
    fun userModeCustomPresetAndSharedTemplateStayDistinct() {
        // 57 轮：共享 id 与专属文本互不串——各模式只注入自己的语义
        val shared = UserAgentMode(id = "s1", name = "共享派", prompt = "主体", thinkingPreset = ThinkingPresets.SHORT_DIRECT)
        val custom = UserAgentMode(id = "c1", name = "私房派", prompt = "主体", thinkingPreset = "先复述任务再动手")
        val modes = listOf(shared, custom)
        val sharedPrompt = AgentModes.promptFor("user:s1", modes)
        val customPrompt = AgentModes.promptFor("user:c1", modes)
        assertTrue("共享 id 出模板语义：$sharedPrompt", sharedPrompt.contains("立即发起工具调用"))
        assertFalse("共享 id 不得出现别的模式的专属原文：$sharedPrompt", sharedPrompt.contains("先复述任务再动手"))
        assertTrue("专属文本原样注入：$customPrompt", customPrompt.contains("\n\n[思考预设] 先复述任务再动手"))
        assertFalse("专属文本不得混入共享模板：$customPrompt", customPrompt.contains("立即发起工具调用"))
    }

    @Test
    fun builtInPresetOverrideAcceptsSharedIdAndCustomText() {
        // 57 轮：内置模式覆盖表（presetOverrides）同样双语义——共享 id 出对应模板
        val viaShared = AgentModes.promptFor(AgentModes.DEV, emptyList(), presetOverrides = mapOf(AgentModes.DEV to "deep_plan"))
        assertTrue("覆盖共享 id 应出深度规划模板：$viaShared", viaShared.contains("完整方案设计"))
        // 非共享 id 非空文本 = 专属预设原文，原样注入（不再回退 NONE），内置提示词正文不受影响
        val viaCustom = AgentModes.promptFor(
            AgentModes.DEV,
            emptyList(),
            presetOverrides = mapOf(AgentModes.DEV to "一次只改一个文件，改完立刻验证"),
        )
        assertTrue("覆盖自定义文本应原样注入：$viaCustom", viaCustom.contains("\n\n[思考预设] 一次只改一个文件，改完立刻验证"))
        assertTrue(viaCustom.contains("run_code"))
        // 空白覆盖 = 不注入
        assertEquals("", AgentModes.promptFor(AgentModes.STANDARD, emptyList(), presetOverrides = mapOf(AgentModes.STANDARD to "  ")))
    }
}
