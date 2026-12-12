package com.bamboomosaic.llmchat.core.agent

import com.bamboomosaic.llmchat.core.agent.skill.SkillImporter
import com.bamboomosaic.llmchat.core.agent.tools.AskUserTool
import com.bamboomosaic.llmchat.core.agent.tools.CreateFileTool
import com.bamboomosaic.llmchat.core.agent.tools.SaveSkillTool
import com.bamboomosaic.llmchat.core.agent.tools.SearchTool
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** 47 轮：save_skill 工具单测——校验/白名单检查/落盘格式与 SkillImporter 回读一致性。
 * 48 轮：description 改为必填参数（由智能体自己写、落盘 frontmatter 作技能列表副标题），补校验与落盘断言。
 * 50 轮：同名（经 SkillImporter.idFor 得同 id）从「新建+后缀」改为**幂等覆盖更新**——
 * 覆写原文件（prompt/description 全量生效）、不再产生副本、返回消息区分创建/更新。 */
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

    private fun args(
        name: String,
        prompt: String,
        allowedTools: String? = null,
        description: String = "一句话描述：单元测试技能用途",
    ): String =
        buildJsonObject {
            put("name", name)
            put("description", description)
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

    @Test
    fun saveSkillSchemaRequiresDescription() {
        val tool = newTool(tempFolder.newFolder("skills_schema_desc"), registry = null)
        val schema = Json.parseToJsonElement(tool.parametersJson).jsonObject
        val required = schema["required"]!!.jsonArray.map { it.jsonPrimitive.content }
        assertEquals(listOf("name", "description", "prompt"), required)
        val desc = schema["properties"]!!.jsonObject["description"]!!.jsonObject
        assertEquals("string", desc["type"]!!.jsonPrimitive.content)
    }

    // ==================== 正常保存 ====================

    @Test
    fun saveWritesMarkdownFileThatRoundTripsThroughImporter() = runBlocking {
        val dir = tempFolder.newFolder("skills_ok")
        val prompt = "你当前以「财报分析」技能工作：先 web_search 搜集数据，再输出结构化报告。"
        val description = "分析上市公司财报数据并输出结构化结论"
        val result = newTool(dir, registry = null).execute(
            args("财报分析", prompt, description = description),
            ToolContext(workspaceRoot = null, sessionId = "s1"),
        )
        assertTrue(result.output, result.success)
        assertTrue(result.output.contains("已创建技能「财报分析」"))
        val file = File(dir, "import_财报分析.md")
        assertTrue(file.isFile)
        // 48 轮：description 落盘 frontmatter（技能列表副标题来源），不再使用统一固定文案
        assertTrue(file.readText(), file.readText().contains("description: $description"))
        assertFalse(file.readText().contains("由智能体经 save_skill 创建"))
        // 与导入技能同一解析路径回读：id/name/description/prompt 一致，未传 allowed_tools = 不限制
        val skill = SkillImporter.parse(file.readText(), fallbackName = "whatever")!!
        assertEquals("import_财报分析", skill.id)
        assertEquals("财报分析", skill.nameZhCN)
        assertEquals(description, skill.descZhCN)
        assertEquals(description, skill.descEn)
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
        assertFalse(tool.execute(args("技能C", "长".repeat(20_001)), ctx).success)
        assertTrue(dir.listFiles().isNullOrEmpty())
    }

    @Test
    fun maxLengthPromptIsAcceptedAt20k() = runBlocking {
        // 49 轮：prompt 上限 4000 → 20000，边界值必须可保存且完整落盘
        val dir = tempFolder.newFolder("skills_prompt_max")
        val prompt = "长".repeat(20_000)
        val result = newTool(dir, registry = null).execute(args("满长提示", prompt), ToolContext(null, "s1"))
        assertTrue(result.output, result.success)
        val skill = SkillImporter.parse(File(dir, "import_满长提示.md").readText(), "x")!!
        assertEquals(prompt, skill.systemPrompt)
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

    // ==================== description 校验（48 轮） ====================

    @Test
    fun rejectsMissingBlankOrOversizeDescription() = runBlocking {
        val dir = tempFolder.newFolder("skills_desc_validate")
        val tool = newTool(dir, registry = null)
        val ctx = ToolContext(null, "s1")

        // 缺失 description 键
        val missing = buildJsonObject {
            put("name", "技能D")
            put("prompt", "提示词")
        }.toString()
        val missingResult = tool.execute(missing, ctx)
        assertFalse(missingResult.success)
        assertTrue(missingResult.output, missingResult.output.contains("description 为必填"))
        assertTrue(missingResult.output, missingResult.output.contains("一句话描述技能用途"))

        // 空白 description 同样拒绝
        val blank = tool.execute(args("技能D", "提示词", description = "   "), ctx)
        assertFalse(blank.success)
        assertTrue(blank.output, blank.output.contains("description 为必填"))

        // 超长（121 字）拒绝，与 name/prompt 同风格报错
        val oversize = tool.execute(args("技能D", "提示词", description = "长".repeat(121)), ctx)
        assertFalse(oversize.success)
        assertTrue(oversize.output, oversize.output.contains("上限 120 字"))

        // 全部失败：不落盘
        assertTrue(dir.listFiles().isNullOrEmpty())
    }

    @Test
    fun maxLengthDescriptionIsAcceptedAndPersisted() = runBlocking {
        val dir = tempFolder.newFolder("skills_desc_max")
        val description = "描".repeat(120)
        val result = newTool(dir, registry = null).execute(
            args("满长描述", "提示词", description = description),
            ToolContext(null, "s1"),
        )
        assertTrue(result.output, result.success)
        val file = File(dir, "import_满长描述.md")
        assertTrue(file.isFile)
        val skill = SkillImporter.parse(file.readText(), "x")!!
        assertEquals(description, skill.descZhCN)
    }

    // ==================== 同名幂等覆盖更新（50 轮修复：替代「新建+后缀」） ====================

    @Test
    fun sameNameOverwritesExistingSkillIdempotently() = runBlocking {
        val dir = tempFolder.newFolder("skills_overwrite")
        val tool = newTool(dir, registry = null)
        val ctx = ToolContext(null, "s1")

        assertTrue(tool.execute(args("财报分析", "第一版提示词", description = "旧描述"), ctx).success)
        // 重试/迭代场景：同名再存 → 覆盖原文件，副本不产生
        val second = tool.execute(args("财报分析", "第二版提示词", description = "新描述"), ctx)
        assertTrue(second.output, second.success)
        assertTrue(second.output, second.output.contains("已更新技能「财报分析」（同名覆盖）"))
        val files = dir.listFiles { f -> f.isFile && f.name.endsWith(".md") }.orEmpty()
        assertEquals("同名覆盖不得产生副本文件", 1, files.size)
        // 覆盖后 prompt 与 frontmatter description 都按新值生效（SkillImporter 回读验证）
        val skill = SkillImporter.parse(files.single().readText(), "x")!!
        assertEquals("import_财报分析", skill.id)
        assertEquals("第二版提示词", skill.systemPrompt)
        assertEquals("新描述", skill.descZhCN)
    }

    @Test
    fun idForEquivalentNamesMapToSameFileAndOverwrite() = runBlocking {
        // 重名判定口径与 SkillImporter.idFor 一致：大小写/空白差异规整出同 id → 覆盖同一文件
        val dir = tempFolder.newFolder("skills_idfor_case")
        val tool = newTool(dir, registry = null)
        val ctx = ToolContext(null, "s1")
        assertTrue(tool.execute(args("Skill A", "v1"), ctx).success)
        val second = tool.execute(args("skill a", "v2"), ctx)
        assertTrue(second.output, second.success)
        assertTrue(second.output, second.output.contains("已更新技能「skill a」（同名覆盖）"))
        assertEquals(1, dir.listFiles { f -> f.isFile && f.name.endsWith(".md") }!!.size)
    }

    @Test
    fun differentNameStillCreatesNewFileWithCreatedMessage() = runBlocking {
        val dir = tempFolder.newFolder("skills_still_create")
        val tool = newTool(dir, registry = null)
        val ctx = ToolContext(null, "s1")
        val first = tool.execute(args("财报分析", "v1"), ctx)
        assertTrue(first.output, first.success)
        assertTrue(first.output, first.output.contains("已创建技能「财报分析」"))
        val second = tool.execute(args("周报解读", "v2"), ctx)
        assertTrue(second.output, second.success)
        assertTrue(second.output, second.output.contains("已创建技能「周报解读」"))
        assertFalse(second.output, second.output.contains("同名覆盖"))
        assertEquals(2, dir.listFiles { f -> f.isFile && f.name.endsWith(".md") }!!.size)
    }
}
