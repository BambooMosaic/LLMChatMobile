package com.bamboomosaic.llmchat.core.agent

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement

/**
 * 37 轮（Agent 试点）：工具注册表——引擎据此生成 tools 声明并执行调用。
 * 工具执行统一切 IO 线程（网页抓取等阻塞操作不得落在收集者的主线程上）。
 */
class ToolRegistry(private val tools: List<AgentTool>) {

    private val byName = tools.associateBy { it.name }

    // 参数 Schema 只解析一次（解析失败的工具不应存在——构造期即校验）
    private val specs: List<com.bamboomosaic.llmchat.core.network.ToolSpec> = tools.map { tool ->
        val parameters: JsonElement = json.parseToJsonElement(tool.parametersJson)
        com.bamboomosaic.llmchat.core.network.ToolSpec(
            name = tool.name,
            description = tool.description,
            parameters = parameters,
        )
    }

    /** 发给模型的工具声明（OpenAI function calling tools 数组内容）。 */
    fun specs(): List<com.bamboomosaic.llmchat.core.network.ToolSpec> = specs

    /** 按名执行；未知工具名不抛异常（失败文本回传给模型自行调整）。 */
    suspend fun execute(name: String, argsJson: String, context: ToolContext): ToolExecutionResult =
        withContext(Dispatchers.IO) {
            val tool = byName[name]
                ?: return@withContext ToolExecutionResult(false, "未知工具：$name（可用工具：${byName.keys.joinToString("、")}）")
            try {
                tool.execute(argsJson, context)
            } catch (ce: CancellationException) {
                // ask_user 挂起中任务被停止：取消必须向上传播，不得吞成失败结果
                throw ce
            } catch (e: Exception) {
                ToolExecutionResult(false, "工具执行异常：${e.message ?: e.javaClass.simpleName}")
            }
        }

    private companion object {
        val json = Json { ignoreUnknownKeys = true }
    }
}
