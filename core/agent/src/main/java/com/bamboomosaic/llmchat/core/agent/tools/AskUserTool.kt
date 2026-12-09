package com.bamboomosaic.llmchat.core.agent.tools

import com.bamboomosaic.llmchat.core.agent.AgentTool
import com.bamboomosaic.llmchat.core.agent.ToolContext
import com.bamboomosaic.llmchat.core.agent.ToolExecutionResult
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive

/**
 * 45 轮：ask_user——Agent 运行中向用户提问的桥接工具。
 * 运行环境（VM 层）通过 ToolContext.askUser 注入提问实现；本工具挂起等待用户回答后继续。
 * 未注入桥的环境返回失败提示，模型改走自主决策路径。提问桥抛出的 CancellationException
 * （任务被停止）不在本工具内捕获，直接向上抛出。
 */
class AskUserTool : AgentTool {

    override val name = "ask_user"

    override val description =
        "任务遇到关键歧义、信息不足或需要用户决策时，暂停执行并向用户提问（会挂起等待用户回答后继续）。" +
            "提问要清晰具体并尽量附 2~4 个候选项；不要为琐碎小事频繁打断用户。"

    override val parametersJson =
        """{"type":"object","properties":{"prompt":{"type":"string","description":"要问用户的问题（清晰具体，可带背景）"},"options":{"type":"array","items":{"type":"string"},"description":"可选的候选项列表（提供 2~4 个选项方便用户快速选择；开放问题可省略）"}},"required":["prompt"]}"""

    override suspend fun execute(argsJson: String, context: ToolContext): ToolExecutionResult {
        val ask = context.askUser
            ?: return ToolExecutionResult(false, "当前运行环境不支持向用户提问")
        val obj = try {
            Json.parseToJsonElement(argsJson) as? JsonObject
        } catch (e: Exception) {
            null
        } ?: return ToolExecutionResult(false, "参数解析失败，需要 prompt（options 可选）")
        val prompt = (obj["prompt"] as? JsonPrimitive)
            ?.takeIf { it !is JsonNull }
            ?.contentOrNull?.trim().orEmpty()
        if (prompt.isEmpty()) {
            return ToolExecutionResult(false, "缺少 prompt：请提供要问用户的问题")
        }
        // options：字符串数组；非法元素（对象/数组/null）忽略，空串过滤
        val options = (obj["options"] as? JsonArray)?.mapNotNull { el ->
            runCatching { el.jsonPrimitive.contentOrNull }.getOrNull()
        }?.filter { it.isNotBlank() }.orEmpty()
        // 挂起等待用户回答；CancellationException 直接向上抛（任务被停止）
        val answer = ask(prompt, options)
        return ToolExecutionResult(true, "用户回答：$answer")
    }
}
