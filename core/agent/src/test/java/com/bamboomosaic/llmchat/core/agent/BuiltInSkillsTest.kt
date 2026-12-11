package com.bamboomosaic.llmchat.core.agent

import com.bamboomosaic.llmchat.core.agent.skill.BuiltInSkills
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 49 轮：内置技能注册表单测——非空、id 唯一且格式合法、allowedTools 全部存在于真实工具名集合、
 * 三语名称/描述与提示词非空、必含技能（用户点名的 8 个方向）齐全。
 * 真实工具名集合硬编码对照（与 di/AgentModule 注册的 20 个工具一致），改名/增删工具时本测试先红。
 */
class BuiltInSkillsTest {

    /** AgentModule 注册表里的全部真实工具名（逐个与 tools/ 目录 override val name 对齐）。 */
    private val realToolNames = setOf(
        "web_search", "web_read", "browser_read", "run_code",
        "create_file", "write_file", "edit_file", "read_file", "list_files", "delete_file",
        "search_files", "download_file", "exec_ssh", "exec_termux",
        "create_docx", "create_xlsx", "svg_to_png", "ask_user",
        "save_skill", "save_agent_mode",
    )

    /** 用户点名的必含技能方向对应的 8 个 id。 */
    private val requiredIds = setOf(
        "find-skills", "skill-creator", "office-docs", "summarizer",
        "ui-design", "html-dev", "polyglot-dev", "research",
    )

    @Test
    fun registryIsNotEmpty() {
        assertTrue("内置技能注册表不应为空（47 轮删除后 49 轮重建）", BuiltInSkills.ALL.isNotEmpty())
        assertTrue("精选集应在 10~12 个", BuiltInSkills.ALL.size in 10..12)
    }

    @Test
    fun idsAreUniqueAndWellFormed() {
        val ids = BuiltInSkills.ALL.map { it.id }
        assertEquals("id 必须唯一：重复=${ids.groupBy { it }.filterValues { it.size > 1 }.keys}", ids.size, ids.toSet().size)
        for (id in ids) {
            assertTrue("id 应为小写短横线英文：$id", id.matches(Regex("[a-z0-9]+(-[a-z0-9]+)*")))
        }
    }

    @Test
    fun requiredSkillDirectionsAreAllPresent() {
        val ids = BuiltInSkills.ALL.map { it.id }.toSet()
        assertEquals("用户点名的必含技能缺失：${requiredIds - ids}", requiredIds, requiredIds intersect ids)
    }

    @Test
    fun allowedToolsOnlyReferenceRealToolNames() {
        for (skill in BuiltInSkills.ALL) {
            val allowed = skill.allowedTools
            assertNotNull("内置技能 ${skill.id} 的 allowedTools 不应为 null（内置技能都应声明白名单）", allowed)
            val unknown = allowed!!.filter { it !in realToolNames }
            assertTrue(
                "技能 ${skill.id} 引用了不存在的工具：$unknown（真实工具名以 AgentModule 注册为准）",
                unknown.isEmpty(),
            )
            assertTrue("技能 ${skill.id} 白名单不应为空集", allowed.isNotEmpty())
        }
    }

    @Test
    fun trilingualFieldsAndPromptAreNonBlank() {
        for (skill in BuiltInSkills.ALL) {
            assertTrue("技能 ${skill.id} nameZhCN 非空", skill.nameZhCN.isNotBlank())
            assertTrue("技能 ${skill.id} nameZhTW 非空", skill.nameZhTW.isNotBlank())
            assertTrue("技能 ${skill.id} nameEn 非空", skill.nameEn.isNotBlank())
            assertTrue("技能 ${skill.id} descZhCN 非空", skill.descZhCN.isNotBlank())
            assertTrue("技能 ${skill.id} descZhTW 非空", skill.descZhTW.isNotBlank())
            assertTrue("技能 ${skill.id} descEn 非空", skill.descEn.isNotBlank())
            assertTrue("技能 ${skill.id} systemPrompt 非空（内置技能必须带行为约束）", skill.systemPrompt.isNotBlank())
        }
    }

    @Test
    fun promptsMentionToolsWorkflowVerificationOrDelivery() {
        // 每个提示词都必须落到「工具/流程/验证/交付」至少一类约束上（改装原则：不凭空引用工具名之外的能力）
        for (skill in BuiltInSkills.ALL) {
            val prompt = skill.systemPrompt
            val hasConstraint = listOf("工具", "流程", "验证", "交付", "ask_user", "run_code", "web_search", "create_file", "save_skill").any { it in prompt }
            assertTrue("技能 ${skill.id} 的提示词缺少工具/流程/验证/交付约束", hasConstraint)
        }
    }

    @Test
    fun byIdReturnsMatchingSkillAndNullForUnknown() {
        for (skill in BuiltInSkills.ALL) {
            assertEquals(skill, BuiltInSkills.byId(skill.id))
        }
        assertEquals(null, BuiltInSkills.byId("no-such-skill"))
        assertNotNull(BuiltInSkills.byId("find-skills"))
    }
}
