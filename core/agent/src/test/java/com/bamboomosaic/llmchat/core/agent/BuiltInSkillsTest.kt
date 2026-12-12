package com.bamboomosaic.llmchat.core.agent

import com.bamboomosaic.llmchat.core.agent.skill.BuiltInSkills
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 49 轮：内置技能注册表单测——非空、id 唯一且格式合法、allowedTools 全部存在于真实工具名集合、
 * 三语名称/描述与提示词非空、必含技能（用户点名的 8 个方向）齐全。
 * 真实工具名集合硬编码对照（与 di/AgentModule 注册的 21 个工具一致），改名/增删工具时本测试先红。
 */
class BuiltInSkillsTest {

    /** AgentModule 注册表里的全部真实工具名（逐个与 tools/ 目录 override val name 对齐）。 */
    private val realToolNames = setOf(
        "web_search", "web_read", "browser_read", "run_code",
        "create_file", "write_file", "edit_file", "read_file", "list_files", "delete_file",
        "search_files", "download_file", "exec_ssh", "exec_termux",
        "create_docx", "create_xlsx", "svg_to_png", "ask_user",
        "save_skill", "save_agent_mode", "delete_agent_mode",
    )

    /** 用户点名的必含技能方向对应的 8 个 id。 */
    private val requiredIds = setOf(
        "find-skills", "skill-creator", "office-docs", "summarizer",
        "ui-design", "html-dev", "polyglot-dev", "research",
    )

    @Test
    fun registryIsNotEmpty() {
        assertTrue("内置技能注册表不应为空（47 轮删除后 49 轮重建）", BuiltInSkills.ALL.isNotEmpty())
        assertTrue("精选集应在 10~13 个（50 轮新增 mode-creator）", BuiltInSkills.ALL.size in 10..13)
    }

    /** 50 轮：模式制作元技能必须存在且引用 save_agent_mode；同名幂等更新 + delete_agent_mode 清理链路。 */
    @Test
    fun modeCreatorSkillExistsAndReferencesSaveAgentMode() {
        val skill = BuiltInSkills.byId("mode-creator")
        assertNotNull("50 轮新增的 mode-creator 技能不应缺失", skill)
        assertEquals(
            setOf("save_agent_mode", "delete_agent_mode", "ask_user", "web_search", "web_read"),
            skill!!.allowedTools,
        )
        assertTrue("提示词应含 save_agent_mode 创建链路", skill.systemPrompt.contains("save_agent_mode"))
        assertTrue("提示词应含 work_style 字段规则", skill.systemPrompt.contains("work_style"))
        assertTrue("提示词应含 read_file_max_chars 字段规则", skill.systemPrompt.contains("read_file_max_chars"))
        assertTrue(
            "提示词应说明同名调用 save_agent_mode 是幂等更新",
            skill.systemPrompt.contains("幂等更新"),
        )
        assertTrue(
            "提示词应含 delete_agent_mode 删除链路（含后缀副本清理）",
            skill.systemPrompt.contains("delete_agent_mode") && skill.systemPrompt.contains("_2/_3"),
        )
    }

    /** 50 轮：制作技能元技能应说明 save_skill 同名覆盖更新的幂等语义。 */
    @Test
    fun skillCreatorPromptMentionsIdempotentOverwrite() {
        val skill = BuiltInSkills.byId("skill-creator")
        assertNotNull("skill-creator 技能不应缺失", skill)
        assertTrue(
            "提示词应说明 save_skill 同名即覆盖更新（幂等，重试安全）",
            skill!!.systemPrompt.contains("覆盖更新") && skill.systemPrompt.contains("幂等"),
        )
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
