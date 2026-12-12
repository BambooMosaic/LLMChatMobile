package com.bamboomosaic.llmchat.core.agent.tools

import com.bamboomosaic.llmchat.core.agent.AgentTool
import com.bamboomosaic.llmchat.core.agent.ToolContext
import com.bamboomosaic.llmchat.core.agent.ToolExecutionResult
import com.bamboomosaic.llmchat.core.domain.SettingsRepository
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * 50 轮：自定义智能体模式删除工具（delete_agent_mode）——与 save_agent_mode 的幂等更新配套的
 * 自清理出口（此前智能体只能创建不能删除；真机 e2e 实测重试场景曾堆积同名 _2/_3 副本无法自清理）。
 * 删除口径：name 精确匹配（trim 后相等）或「name_数字」后缀副本一次全删
 * （如删 周报助手 会连带 周报助手_2 / 周报助手_3，返回删除个数）。
 * 找不到时失败并列出现存自定义模式名清单，方便模型自纠正。
 * 会话/全局的模式绑定不做清理——ChatViewModel.resolveAgentModeId 对失效引用已有回退
 * standard 的兜底，删除后引用自动回退，无残留风险。
 */
class DeleteAgentModeTool(
    private val settingsRepository: SettingsRepository,
) : AgentTool {

    override val name = "delete_agent_mode"

    override val description =
        "删除一个自定义智能体模式（同名 _2/_3 后缀副本一并清理）。" +
            "当用户表示「删掉这个模式」「不要这个模式了」，或要求重建前先清理旧模式时使用。"

    override val parametersJson =
        """{"type":"object","properties":{"name":{"type":"string","description":"要删除的自定义模式名（须与创建时的名字完全一致）"}},"required":["name"]}"""

    override suspend fun execute(argsJson: String, context: ToolContext): ToolExecutionResult = try {
        doExecute(argsJson)
    } catch (e: Exception) {
        // 读取失败等意外异常统一转失败结果，不抛出
        ToolExecutionResult(false, "删除智能体模式失败：${e.message ?: e.javaClass.simpleName}")
    }

    private suspend fun doExecute(argsJson: String): ToolExecutionResult {
        val obj = parseArgs(argsJson)
            ?: return ToolExecutionResult(false, "参数解析失败，需要 name")
        val name = obj.scalar("name")
        if (name.isEmpty()) {
            return ToolExecutionResult(false, "缺少 name：请提供要删除的模式名（须与创建时的名字完全一致）")
        }

        val existing = runCatching { settingsRepository.observeUserAgentModes().first() }
            .getOrElse { return ToolExecutionResult(false, "读取现有模式列表失败：${it.message ?: it.javaClass.simpleName}") }

        // 精确匹配 + 「name_数字」后缀副本（Regex.escape 防名称里含正则元字符误匹配）
        val suffixRegex = Regex("^${Regex.escape(name)}_\\d+$")
        val (targets, remaining) = existing.partition {
            val modeName = it.name.trim()
            modeName == name || suffixRegex.matches(modeName)
        }
        if (targets.isEmpty()) {
            val listing = if (existing.isEmpty()) {
                "当前没有可删除的自定义模式"
            } else {
                "现存自定义模式：${existing.joinToString("、") { it.name }}"
            }
            return ToolExecutionResult(false, "未找到模式「$name」。$listing，请核对名称后重试")
        }

        runCatching { settingsRepository.setUserAgentModes(remaining) }
            .getOrElse { return ToolExecutionResult(false, "保存模式列表失败：${it.message ?: it.javaClass.simpleName}") }

        return if (targets.size == 1) {
            ToolExecutionResult(true, "已删除模式「${targets.single().name}」（共 1 个）。")
        } else {
            ToolExecutionResult(
                true,
                "已删除模式「$name」（共 ${targets.size} 个：${targets.joinToString("、") { it.name }}）。",
            )
        }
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
