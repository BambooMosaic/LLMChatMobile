package com.bamboomosaic.llmchat.core.agent

import com.bamboomosaic.llmchat.core.agent.skill.SkillImporter
import com.bamboomosaic.llmchat.core.agent.tools.AskUserTool
import com.bamboomosaic.llmchat.core.agent.tools.CreateFileTool
import com.bamboomosaic.llmchat.core.agent.tools.SaveSkillTool
import com.bamboomosaic.llmchat.core.agent.tools.SearchTool
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** 47 轮：save_skill 工具单测——校验/白名单检查/落盘格式与 SkillImporter 回读一致性/重名去重。 */
class SaveSkillToolTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun newTool(skillsDir: File, registry: ToolRegistry?): SaveSkillTool =
        SaveSkillTool(skillsDir) { registry }

    /** 纯 JVM 注册表（无 Android 依赖的工具），allowed_tools 校验用。 */
    private fun testRegistry(skillsDir: File): ToolRegistry = ToolRegistry(
        listOf(
            SearchTool(),
            AskUserTool(),
            CreateFileTool(),
            newTool(skillsDir, registry = null),
        ),
    )

    private fun args(name: String, prompt: String, allowedTools: String? = null): String =
        buildJsonObject {
            put("name", name)
            put("prompt", prompt)
            if (allowedTools != null) put("allowed_tools", allowedTools)
        }.toString()

    // ==================== Schema ====================

    @Test
    fun saveSkillSchemaParsesInRegistry() {
        val dir = tempFolder.newFolder("skills_schema")
        val registry = ToolRegistry(listOf(newTool(dir, registry = null)))
        assertEquals("save_skill", registry.specs().single().name)
    }

    // ==================== 正常保存 ====================

    @Test
    fun saveWritesMarkdownFileThatRoundTripsThroughImporter() = runBlocking {
        val dir = tempFolder.newFolder("skills_ok")
        val prompt = "你当前以「财报分析」技能工作：先 web_search 搜集数据，再输出结构化报告。"
        val result = newTool(dir, registry = null).execute(
            args("财报分析", prompt),
            ToolContext(workspaceRoot = null, sessionId = "s1"),
        )
        assertTrue(result.output, result.success)
        assertTrue(result.output.contains("已创建技能「财报分析」"))
        val file = File(dir, "import_财报分析.md")
        assertTrue(file.isFile)
        // 与导入技能同一解析路径回读：id/name/prompt 一致，未传 allowed_tools = 不限制
        val skill = SkillImporter.parse(file.readText(), fallbackName = "whatever")!!
        assertEquals("import_财报分析", skill.id)
        assertEquals("财报分析", skill.nameZhCN)
        assertEquals(prompt, skill.systemPrompt)
        assertEquals(null, skill.allowedTools)
    }

    @Test
    fun saveWithAllowedToolsStoresWhitelistAfterRegistryValidation() = runBlocking {
        val dir = tempFolder.newFolder("skills_allow")
        val registry = testRegistry(dir)
        val tool = newTool(dir, registry = registry)
        val result = tool.execute(
            args("联网搜索", "先搜索再总结", allowedTools = "search_files, ask_user"),
            ToolContext(null, "s1"),
        )
        assertTrue(result.output, result.success)
        val skill = SkillImporter.parse(File(dir, "import_联网搜索.md").readText(), "x")!!
        assertEquals(setOf("search_files", "ask_user"), skill.allowedTools)
    }

    @Test
    fun blankAllowedToolsMeansUnrestricted() = runBlocking {
        val dir = tempFolder.newFolder("skills_blank_allow")
        val result = newTool(dir, registry = testRegistry(dir)).execute(
            args("技能A", "提示词", allowedTools = "  ,  "),
            ToolContext(null, "s1"),
        )
        assertTrue(result.output, result.success)
        val skill = SkillImporter.parse(File(dir, "import_技能A.md").readText(), "x")!!
        assertEquals(null, skill.allowedTools)
    }

    // ==================== allowed_tools 校验 ====================

    @Test
    fun unknownAllowedToolIsRejectedWithAvailableListAndNothingWritten() = runBlocking {
        val dir = tempFolder.newFolder("skills_unknown")
        val result = newTool(dir, registry = testRegistry(dir)).execute(
            args("坏技能", "提示词", allowedTools = "web_search"),
            ToolContext(null, "s1"),
        )
        assertFalse(result.success)
        assertTrue(result.output, result.output.contains("未知工具"))
        assertTrue(result.output, result.output.contains("可用工具"))
        assertEquals(0, dir.listFiles()?.size ?: -1)
    }

    @Test
    fun unavailableRegistryOnlyBlocksWhenWhitelistRequested() = runBlocking {
        val dir = tempFolder.newFolder("skills_no_registry")
        val tool = newTool(dir, registry = null)
        val blocked = tool.execute(
            args("技能B", "提示词", allowedTools = "search_files"),
            ToolContext(null, "s1"),
        )
        assertFalse(blocked.success)
        assertTrue(blocked.output, blocked.output.contains("注册表不可用"))
        // 不带白名单时不依赖注册表，正常保存
        val ok = tool.execute(args("技能B", "提示词"), ToolContext(null, "s1"))
        assertTrue(ok.output, ok.success)
        assertTrue(File(dir, "import_技能B.md").isFile)
    }

    // ==================== 参数校验 ====================

    @Test
    fun rejectsBlankOrOversizeNameAndPrompt() = runBlocking {
        val dir = tempFolder.newFolder("skills_validate")
        val tool = newTool(dir, registry = null)
        val ctx = ToolContext(null, "s1")

        assertFalse(tool.execute(args("", "提示词"), ctx).success)
        assertFalse(tool.execute(args("   ", "提示词"), ctx).success)
        assertFalse(tool.execute(args("技能C", "  "), ctx).success)
        assertFalse(tool.execute(args(" ".repeat(25), "提示词"), ctx).success)
        assertFalse(tool.execute(args("技能C", "长".repeat(4001)), ctx).success)
        assertTrue(dir.listFiles().isNullOrEmpty())
    }

    @Test
    fun punctuationOnlyNameCannotProduceId() = runBlocking {
        val dir = tempFolder.newFolder("skills_punct")
        val result = newTool(dir, registry = null).execute(
            args("???", "提示词"),
            ToolContext(null, "s1"),
        )
        assertFalse(result.success)
        assertTrue(result.output, result.output.contains("无法生成有效标识"))
    }

    // ==================== 重名去重 ====================

    @Test
    fun duplicateNameAutoSuffixesNameAndKeepsIdsDistinct() = runBlocking {
        val dir = tempFolder.newFolder("skills_dedup")
        val tool = newTool(dir, registry = null)
        val ctx = ToolContext(null, "s1")

        val first = tool.execute(args("财报分析", "第一版提示词"), ctx)
        assertTrue(first.output, first.success)
        val second = tool.execute(args("财报分析", "第二版提示词"), ctx)
        assertTrue(second.output, second.success)
        assertTrue(second.output, second.output.contains("已创建技能「财报分析_2」"))
        assertTrue(second.output, second.output.contains("重名"))

        // 两个文件都在，且回读 id / 名称互不相同（不会产生同 id 双条目）
        val skills = dir.listFiles { f -> f.isFile && f.name.endsWith(".md") }
            ?.mapNotNull { SkillImporter.parse(it.readText(), it.name.removeSuffix(".md")) }
            .orEmpty()
        assertEquals(2, skills.size)
        assertEquals(setOf("import_财报分析", "import_财报分析_2"), skills.map { it.id }.toSet())
        assertEquals(setOf("财报分析", "财报分析_2"), skills.map { it.nameZhCN }.toSet())
        assertEquals("第一版提示词", skills.first { it.id == "import_财报分析" }.systemPrompt)
        assertEquals("第二版提示词", skills.first { it.id == "import_财报分析_2" }.systemPrompt)
    }

    @Test
    fun thirdDuplicateAdvancesSuffix() = runBlocking {
        val dir = tempFolder.newFolder("skills_dedup3")
        val tool = newTool(dir, registry = null)
        val ctx = ToolContext(null, "s1")
        tool.execute(args("周报", "v1"), ctx)
        tool.execute(args("周报", "v2"), ctx)
        val third = tool.execute(args("周报", "v3"), ctx)
        assertTrue(third.output, third.success)
        assertTrue(third.output, third.output.contains("已创建技能「周报_3」"))
    }
}
