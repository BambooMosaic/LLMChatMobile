package com.bamboomosaic.llmchat.core.agent.tools

import com.bamboomosaic.llmchat.core.agent.AgentTool
import com.bamboomosaic.llmchat.core.agent.ToolContext
import com.bamboomosaic.llmchat.core.agent.ToolExecutionResult
import com.bamboomosaic.llmchat.core.domain.ConfigRepository
import com.bamboomosaic.llmchat.core.domain.ChatRepository
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * 37 轮：联网搜索——把 DeepSeek 原生联网搜索能力封装成工具给 Agent 调用
 * （复用既有 searchProxy：用已保存的 DeepSeek 配置执行一次搜索问答，返回带引用的摘要）。
 * 任意模型（GLM/GPT…）的智能体都能借此联网；无 DeepSeek 配置时返回可操作的错误提示。
 */
class WebSearchTool(
    private val chatRepository: ChatRepository,
    private val configRepository: ConfigRepository,
) : AgentTool {
    override val name = "web_search"
    override val description =
        "联网搜索最新信息（通过 DeepSeek 联网搜索代理完成）。适合查询新闻、资料、文档、" +
            "库版本、报错方案等需要实时信息的内容。返回带来源的搜索摘要；" +
            "需要某个网页的完整正文时再用 web_read 读取。"
    override val parametersJson =
        """{"type":"object","properties":{"query":{"type":"string","description":"搜索关键词或问题（可用任何语言）"}},"required":["query"]}"""

    override suspend fun execute(argsJson: String, context: ToolContext): ToolExecutionResult {
        val query = try {
            (Json.parseToJsonElement(argsJson) as? JsonObject)
                ?.get("query")?.jsonPrimitive?.content?.trim()
        } catch (e: Exception) {
            return ToolExecutionResult(false, "参数解析失败：${e.message}")
        } ?: return ToolExecutionResult(false, "缺少 query 参数")
        if (query.isEmpty()) return ToolExecutionResult(false, "query 参数为空")

        // 取已保存的 DeepSeek 配置（provider=deepseek 且 key 非空）；没有则明确告知模型
        val deepseekConfig = runCatching {
            configRepository.observeConfigs().first()
                .firstOrNull { it.provider.equals("deepseek", ignoreCase = true) && it.apiKey.isNotBlank() }
        }.getOrNull()
        if (deepseekConfig == null) {
            return ToolExecutionResult(
                false,
                "联网搜索不可用：未找到已配置 API Key 的 DeepSeek 配置（设置 → API 配置 中添加后即可搜索）。",
            )
        }

        return try {
            val digest = chatRepository.searchProxy(
                config = deepseekConfig,
                question = query,
                sessionId = context.sessionId.ifBlank { "agent_search" },
            )
            if (digest.isBlank()) {
                ToolExecutionResult(false, "联网搜索没有返回内容，请换一个关键词重试或改用 web_read。")
            } else {
                val capped = digest.take(MAX_CHARS)
                ToolExecutionResult(
                    true,
                    if (digest.length > MAX_CHARS) "$capped\n\n[过长已截断]" else capped,
                )
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            ToolExecutionResult(false, "联网搜索失败：${e.message ?: e.javaClass.simpleName}")
        }
    }

    private companion object {
        const val MAX_CHARS = 6000
    }
}
