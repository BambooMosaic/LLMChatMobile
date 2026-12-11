package com.bamboomosaic.llmchat.core.agent.tools

import com.bamboomosaic.llmchat.core.agent.AgentTool
import com.bamboomosaic.llmchat.core.agent.ToolContext
import com.bamboomosaic.llmchat.core.agent.ToolExecutionResult
import com.bamboomosaic.llmchat.core.agent.ToolRegistry
import com.bamboomosaic.llmchat.core.agent.skill.SkillImporter
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.io.File

/**
 * 47 轮：DIY 技能工具（save_skill）——Agent 可把工作中的可复用流程保存为用户技能。
 * 持久化完全复用 SkillImporter / 导入技能的机制：skills 目录（filesDir/skills）下以
 * `<id>.md` 原样保存 SKILL.md 格式文本，技能菜单扫描时经 SkillImporter.parse 解析回
 * AgentSkill，因此保存的技能与导入技能在 UI/白名单合并逻辑中完全同权。
 * id 按导入同一套规则推导（SkillImporter.idFor）；重名时自动给名称加后缀 _2/_3…去重
 * （后缀进 frontmatter name，保证 parse 回读 id 与文件名一致，不产生同 id 双条目）。
 * allowed_tools 逐个校验必须存在于工具注册表（[registryProvider] 延迟取注册表——本工具
 * 自身也在注册表里，构造期引用会成环，故由 AgentModule 用 holder 回填）。
 * 48 轮：description 改为必填参数，由智能体自己写一句话技能描述，随 frontmatter 落盘
 * 并显示为技能列表副标题（不再使用统一固定文案）。
 */
class SaveSkillTool(
    private val skillsDir: File,
    private val registryProvider: () -> ToolRegistry?,
) : AgentTool {

    override val name = "save_skill"

    override val description =
        "把一组可复用的工作流程保存为用户技能（保存后立即出现在技能菜单，用户可在任意智能体会话勾选启用）。" +
            "当用户明确表示「把刚才的做法保存为技能」「我想自定义一个技能」或描述了一个以后要重复使用的固定流程时使用。"

    override val parametersJson =
        """{"type":"object","properties":{"name":{"type":"string","description":"技能名（≤24字，如 财报分析）"},"description":{"type":"string","description":"一句话描述技能用途（≤120字，显示为技能列表副标题）"},"prompt":{"type":"string","description":"技能提示词（约束 Agent 行为，≤20000字）"},"allowed_tools":{"type":"string","description":"可选：逗号分隔的工具白名单（如 web_search,run_code；省略=不限制工具）"}},"required":["name","description","prompt"]}"""

    override suspend fun execute(argsJson: String, context: ToolContext): ToolExecutionResult = try {
        doExecute(argsJson)
    } catch (e: Exception) {
        // 校验类错误（未知工具/注册表不可用）与意外异常统一转失败结果，不抛出
        ToolExecutionResult(false, "保存技能失败：${e.message ?: e.javaClass.simpleName}")
    }

    private fun doExecute(argsJson: String): ToolExecutionResult {
        val obj = parseArgs(argsJson)
            ?: return ToolExecutionResult(false, "参数解析失败，需要 name、description 与 prompt（allowed_tools 可选）")

        val name = obj.scalar("name")
        if (name.isEmpty()) return ToolExecutionResult(false, "缺少 name：请提供技能名（≤24字）")
        if (name.length > MAX_NAME_LENGTH) {
            return ToolExecutionResult(false, "技能名过长（${name.length} 字），上限 $MAX_NAME_LENGTH 字，请缩短后重试")
        }
        // 48 轮：description 必填——由智能体自己写一句话描述，落盘 frontmatter 后作为技能列表副标题
        val description = obj.scalar("description")
        if (description.isEmpty()) {
            return ToolExecutionResult(false, "description 为必填：一句话描述技能用途")
        }
        if (description.length > MAX_DESC_LENGTH) {
            return ToolExecutionResult(false, "技能描述过长（${description.length} 字），上限 $MAX_DESC_LENGTH 字，请精简后重试")
        }
        val prompt = obj.scalar("prompt")
        if (prompt.isEmpty()) return ToolExecutionResult(false, "缺少 prompt：请提供技能提示词（约束 Agent 在该技能下的行为）")
        if (prompt.length > MAX_PROMPT_LENGTH) {
            return ToolExecutionResult(false, "技能提示词过长（${prompt.length} 字），上限 $MAX_PROMPT_LENGTH 字，请精简后重试")
        }

        // allowed_tools：非空时逐个校验必须存在于注册表（防止保存一个一调用就全被拒的死技能）
        val allowedTools = resolveAllowedTools(obj)

        // 名称需能规整出 id（全标点/符号名无法做文件名）
        val baseId = SkillImporter.idFor(name)
            ?: return ToolExecutionResult(false, "技能名「$name」无法生成有效标识（需包含中文/字母/数字），请换个名字")

        // 重名自动后缀去重：后缀必须进 name（parse 按 frontmatter name 回推 id，保证与文件名一致）
        var finalName = name
        var finalId = baseId
        var renamed = false
        var n = 2
        while (File(skillsDir, "$finalId.md").exists()) {
            if (n > MAX_NAME_SUFFIX) {
                return ToolExecutionResult(false, "与现有技能重名且自动后缀已达上限（_$MAX_NAME_SUFFIX），请换一个技能名")
            }
            finalName = "${name}_$n"
            finalId = SkillImporter.idFor(finalName) ?: baseId
            renamed = true
            n++
        }

        val markdown = SkillImporter.buildMarkdown(
            name = finalName,
            description = description,
            prompt = prompt,
            allowedTools = allowedTools,
        )
        return try {
            skillsDir.mkdirs()
            File(skillsDir, "$finalId.md").writeText(markdown)
            val renameNote = if (renamed) "（与现有技能重名，已自动命名）" else ""
            ToolExecutionResult(true, "已创建技能「$finalName」并加入技能菜单$renameNote。用户可在智能体技能菜单中勾选启用。")
        } catch (e: Exception) {
            ToolExecutionResult(false, "技能写入磁盘失败：${e.message ?: e.javaClass.simpleName}")
        }
    }

    /**
     * 解析 allowed_tools：缺失/空白 → null（不限制工具）；否则拆分后逐个校验，
     * 注册表不可用或存在未知工具名时抛异常（由 execute 统一转失败结果并列出可用工具）。
     */
    private fun resolveAllowedTools(obj: JsonObject): Set<String>? {
        val raw = obj.scalar("allowed_tools")
        if (raw.isEmpty()) return null
        val tools = raw.split(',').map { it.trim() }.filter { it.isNotEmpty() }
        if (tools.isEmpty()) return null
        val known = registryProvider()?.specs()?.map { it.name }?.toSet()
            ?: error("工具注册表不可用，无法校验 allowed_tools")
        val unknown = tools.filter { it !in known }
        check(unknown.isEmpty()) {
            "未知工具：${unknown.joinToString("、")}。可用工具：${known.sorted().joinToString("、")}"
        }
        return tools.toSet()
    }

    private companion object {
        const val MAX_NAME_LENGTH = 24
        const val MAX_DESC_LENGTH = 120
        // 49 轮：4000 → 20000（复杂技能提示词含流程/示例/反例，4000 不够写；与 SkillImporter 同步放宽）
        const val MAX_PROMPT_LENGTH = 20_000
        const val MAX_NAME_SUFFIX = 99
    }
}

// ===== 与 SearchTool 同款文件私有 JSON 解析小件 =====

/** 解析 JSON 对象参数；非法 JSON / 非对象返回 null。 */
private fun parseArgs(argsJson: String): JsonObject? = try {
    Json.parseToJsonElement(argsJson) as? JsonObject
} catch (e: Exception) {
    null
}

/** 取对象某键的标量文本（缺失或 null 返回空串）。 */
private fun JsonObject.scalar(key: String): String =
    (this[key] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
