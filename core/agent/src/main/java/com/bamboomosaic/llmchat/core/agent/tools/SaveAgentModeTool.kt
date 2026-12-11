package com.bamboomosaic.llmchat.core.agent.tools

import com.bamboomosaic.llmchat.core.agent.AgentTool
import com.bamboomosaic.llmchat.core.agent.ToolContext
import com.bamboomosaic.llmchat.core.agent.ToolExecutionResult
import com.bamboomosaic.llmchat.core.domain.SettingsRepository
import com.bamboomosaic.llmchat.core.domain.UserAgentMode
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.util.UUID

/**
 * 47 轮：DIY 智能体模式工具（save_agent_mode）——Agent 可按用户描述创建自定义模式。
 * 持久化走 SettingsRepository.observeUserAgentModes/setUserAgentModes（DataStore JSON 列表，
 * 与 UI 侧模式管理同源）；同名自动加后缀 _2/_3…去重；id 用 UUID。
 * 创建的模式在模式选择菜单立即可用（UI 直接读同一列表）。
 */
class SaveAgentModeTool(private val settingsRepository: SettingsRepository) : AgentTool {

    override val name = "save_agent_mode"

    override val description =
        "创建一个自定义智能体模式（创建后立即出现在模式选择菜单，用户可一键切换）。" +
            "当用户明确表示「把这套工作方式保存为一个模式」「我想自定义一个智能体模式」" +
            "或描述了一套以后要反复套用的固定工作方式时使用。"

    override val parametersJson =
        """{"type":"object","properties":{"name":{"type":"string","description":"模式名（≤24字，如 周报助手）"},"prompt":{"type":"string","description":"模式提示词（追加在智能体系统说明之后，≤20000字）"}},"required":["name","prompt"]}"""

    override suspend fun execute(argsJson: String, context: ToolContext): ToolExecutionResult = try {
        doExecute(argsJson)
    } catch (e: Exception) {
        ToolExecutionResult(false, "创建智能体模式失败：${e.message ?: e.javaClass.simpleName}")
    }

    private suspend fun doExecute(argsJson: String): ToolExecutionResult {
        val obj = parseArgs(argsJson)
            ?: return ToolExecutionResult(false, "参数解析失败，需要 name 与 prompt")

        val name = obj.scalar("name")
        if (name.isEmpty()) return ToolExecutionResult(false, "缺少 name：请提供模式名（≤24字）")
        if (name.length > MAX_NAME_LENGTH) {
            return ToolExecutionResult(false, "模式名过长（${name.length} 字），上限 $MAX_NAME_LENGTH 字，请缩短后重试")
        }
        val prompt = obj.scalar("prompt")
        if (prompt.isEmpty()) return ToolExecutionResult(false, "缺少 prompt：请提供模式提示词（追加在智能体系统说明之后的行为指令）")
        if (prompt.length > MAX_PROMPT_LENGTH) {
            return ToolExecutionResult(false, "模式提示词过长（${prompt.length} 字），上限 $MAX_PROMPT_LENGTH 字，请精简后重试")
        }

        val existing = runCatching { settingsRepository.observeUserAgentModes().first() }
            .getOrElse { return ToolExecutionResult(false, "读取现有模式列表失败：${it.message ?: it.javaClass.simpleName}") }

        val finalName = dedupeName(existing.map { it.name }, name)
        val next = existing + UserAgentMode(id = UUID.randomUUID().toString(), name = finalName, prompt = prompt)
        runCatching { settingsRepository.setUserAgentModes(next) }
            .getOrElse { return ToolExecutionResult(false, "保存模式列表失败：${it.message ?: it.javaClass.simpleName}") }

        val renameNote = if (finalName != name) "（与现有模式重名，已自动命名）" else ""
        return ToolExecutionResult(true, "已创建智能体模式「$finalName」，在模式选择菜单可用$renameNote。")
    }

    /** 同名去重：desired 未被占用直接用；否则依次尝试 desired_2、desired_3…直到空闲。 */
    internal fun dedupeName(existingNames: List<String>, desired: String): String {
        if (desired !in existingNames) return desired
        var n = 2
        while ("${desired}_$n" in existingNames) n++
        return "${desired}_$n"
    }

    private companion object {
        const val MAX_NAME_LENGTH = 24
        // 49 轮：4000 → 20000（与 SaveSkillTool / SkillImporter 同步放宽）
        const val MAX_PROMPT_LENGTH = 20_000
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
