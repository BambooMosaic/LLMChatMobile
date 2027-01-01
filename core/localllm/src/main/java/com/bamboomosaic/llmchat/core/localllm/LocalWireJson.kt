package com.bamboomosaic.llmchat.core.localllm

import com.bamboomosaic.llmchat.core.domain.ChatMessage
import com.bamboomosaic.llmchat.core.domain.LocalToolSpec
import com.bamboomosaic.llmchat.core.domain.MessageRole
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * 63 轮：本地 Agent 路径的 OpenAI 格式 wire JSON 构造（纯函数，JVM 可测）。
 *
 * 产物与云端 OpenAiSseClient.toWireDtos 语义同构：
 * - assistant 带 toolCalls 时展开为「assistant(tool_calls) + 每个调用的 tool 结果消息」
 *   （工具结果在 ChatMessage.toolCalls[].result 内嵌，无独立 TOOL 消息——AgentEngine 工作副本
 *   的存储形态；独立 TOOL 角色消息也兼容映射）；
 * - tools 为 OpenAI tools 数组（type=function + function{name,description,parameters 对象}），
 *   C++ 侧 common_chat_msgs_parse_oaicompat / common_chat_tools_parse_oaicompat 原生可解析。
 */
internal object LocalWireJson {

    private val json = Json { encodeDefaults = false }

    /** 消息列表 → OpenAI chat 格式数组 JSON（system 也包含在内；引擎侧置首）。 */
    fun buildMessagesJson(messages: List<ChatMessage>): String {
        val out = buildJsonArray {
            messages.forEach { m ->
                when {
                    // 独立 TOOL 角色消息（历史上若存在）：直接映射 role=tool
                    m.role == MessageRole.TOOL -> add(
                        buildJsonObject {
                            put("role", "tool")
                            put("content", m.content)
                            put("tool_call_id", m.toolCallId)
                        },
                    )
                    // assistant 带工具调用：assistant(tool_calls) + 每个调用的 tool 结果消息
                    m.role == MessageRole.ASSISTANT && m.toolCalls.isNotEmpty() -> {
                        add(
                            buildJsonObject {
                                put("role", "assistant")
                                put("content", m.content)
                                put(
                                    "tool_calls",
                                    buildJsonArray {
                                        m.toolCalls.forEach { c ->
                                            add(
                                                buildJsonObject {
                                                    put("id", c.id)
                                                    put("type", "function")
                                                    put(
                                                        "function",
                                                        buildJsonObject {
                                                            put("name", c.name)
                                                            put("arguments", c.argumentsJson)
                                                        },
                                                    )
                                                },
                                            )
                                        }
                                    },
                                )
                            },
                        )
                        m.toolCalls.forEach { c ->
                            add(
                                buildJsonObject {
                                    put("role", "tool")
                                    put("content", c.result ?: "[工具结果缺失]")
                                    put("tool_call_id", c.id)
                                },
                            )
                        }
                    }
                    else -> add(
                        buildJsonObject {
                            put("role", m.role.wireName())
                            put("content", m.content)
                        },
                    )
                }
            }
        }
        return json.encodeToString(JsonArray.serializer(), out)
    }

    /** 工具声明 → OpenAI tools 数组 JSON（parameters 内联为 JSON Schema 对象）。 */
    fun buildToolsJson(tools: List<LocalToolSpec>): String {
        val out = buildJsonArray {
            tools.forEach { t ->
                add(
                    buildJsonObject {
                        put("type", "function")
                        put(
                            "function",
                            buildJsonObject {
                                put("name", t.name)
                                put("description", t.description)
                                // schema 解析失败时退化为空对象（模型只知道无参数，不会崩）
                                put("parameters", runCatching { Json.parseToJsonElement(t.parametersJson) }
                                    .getOrDefault(JsonObject(emptyMap())) as kotlinx.serialization.json.JsonElement)
                            },
                        )
                    },
                )
            }
        }
        return json.encodeToString(JsonArray.serializer(), out)
    }

    /** ChatMessage 角色名映射（与云端 wire 名一致；本地普通聊天路径同款兜底）。 */
    private fun MessageRole.wireName(): String = when (this) {
        MessageRole.SYSTEM -> "system"
        MessageRole.USER -> "user"
        MessageRole.ASSISTANT -> "assistant"
        else -> "tool"
    }

    /** 供单测断言的便捷解析（不参与生产路径）。 */
    internal fun parse(text: String): JsonArray = json.parseToJsonElement(text) as JsonArray

    /** JsonPrimitive 内容读取便捷函数（单测用）。 */
    internal fun str(element: kotlinx.serialization.json.JsonElement?): String? =
        (element as? JsonPrimitive)?.content
}
