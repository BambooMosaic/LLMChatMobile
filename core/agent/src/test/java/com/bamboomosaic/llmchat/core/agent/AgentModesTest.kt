package com.bamboomosaic.llmchat.core.agent

import com.bamboomosaic.llmchat.core.agent.skill.AgentModes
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
}
