package com.bamboomosaic.llmchat.core.localllm

import com.bamboomosaic.llmchat.core.domain.ChatMessage
import com.bamboomosaic.llmchat.core.domain.LocalToolSpec
import com.bamboomosaic.llmchat.core.domain.MessageRole
import com.bamboomosaic.llmchat.core.domain.ToolCallInfo
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 63 轮：本地 Agent 路径 OpenAI 格式 wire JSON 构造单测。
 * 与云端 OpenAiSseClient.toWireDtos 语义同构（C++ common_chat_msgs_parse_oaicompat 可解析）。
 */
class LocalWireJsonTest {

    private fun parse(text: String): JsonArray = Json.parseToJsonElement(text) as JsonArray

    private fun obj(e: JsonElement): JsonObject = e as JsonObject

    private fun arr(e: JsonElement): JsonArray = e as JsonArray

    private fun str(e: JsonElement?): String = (e as JsonPrimitive).content

    // ==================== messages ====================

    @Test
    fun plainRolesMapToWireNames() {
        val json = parse(
            LocalWireJson.buildMessagesJson(
                listOf(
                    ChatMessage(MessageRole.SYSTEM, "系统"),
                    ChatMessage(MessageRole.USER, "你好\n世界\"引号\""),
                    ChatMessage(MessageRole.ASSISTANT, "回复"),
                ),
            ),
        )
        assertEquals(3, json.size)
        assertEquals("system", str(obj(json[0])["role"]))
        assertEquals("user", str(obj(json[1])["role"]))
        // 转义正确性：换行与引号 roundtrip 保真
        assertEquals("你好\n世界\"引号\"", str(obj(json[1])["content"]))
        assertEquals("assistant", str(obj(json[2])["role"]))
    }

    @Test
    fun assistantWithToolCallsExpandsToAssistantPlusToolResults() {
        val json = parse(
            LocalWireJson.buildMessagesJson(
                listOf(
                    ChatMessage(MessageRole.USER, "创建文件"),
                    ChatMessage(
                        role = MessageRole.ASSISTANT,
                        content = "好的",
                        toolCalls = listOf(
                            ToolCallInfo(id = "call_0", name = "create_file", argumentsJson = """{"path":"hello.txt"}""", result = "已创建", success = true),
                            ToolCallInfo(id = "call_1", name = "list_files", argumentsJson = "{}", result = null, success = false),
                        ),
                    ),
                ),
            ),
        )
        // 1 user + 1 assistant(tool_calls) + 2 tool = 4
        assertEquals(4, json.size)
        val assistant = obj(json[1])
        assertEquals("assistant", str(assistant["role"]))
        val calls = arr(assistant["tool_calls"]!!)
        assertEquals(2, calls.size)
        assertEquals("call_0", str(obj(calls[0])["id"]))
        assertEquals("function", str(obj(calls[0])["type"]))
        assertEquals("create_file", str(obj(obj(calls[0])["function"]!!)["name"]))
        assertEquals("""{"path":"hello.txt"}""", str(obj(obj(calls[0])["function"]!!)["arguments"]))

        val tool0 = obj(json[2])
        assertEquals("tool", str(tool0["role"]))
        assertEquals("已创建", str(tool0["content"]))
        assertEquals("call_0", str(tool0["tool_call_id"]))

        // result 为 null 的调用回传占位文本（与云端 wire 同款）
        val tool1 = obj(json[3])
        assertEquals("[工具结果缺失]", str(tool1["content"]))
        assertEquals("call_1", str(tool1["tool_call_id"]))
    }

    @Test
    fun standaloneToolRoleMessageMappedDirectly() {
        val json = parse(
            LocalWireJson.buildMessagesJson(
                listOf(
                    ChatMessage(MessageRole.TOOL, "工具输出", toolCallId = "call_9"),
                ),
            ),
        )
        assertEquals(1, json.size)
        assertEquals("tool", str(obj(json[0])["role"]))
        assertEquals("call_9", str(obj(json[0])["tool_call_id"]))
    }

    // ==================== tools ====================

    @Test
    fun toolsJsonHasOpenAiFunctionShape() {
        val json = parse(
            LocalWireJson.buildToolsJson(
                listOf(
                    LocalToolSpec(
                        name = "create_file",
                        description = "创建文件",
                        parametersJson = """{"type":"object","properties":{"path":{"type":"string"}}}""",
                    ),
                ),
            ),
        )
        val tool = obj(json[0])
        assertEquals("function", str(tool["type"]))
        val fn = obj(tool["function"]!!)
        assertEquals("create_file", str(fn["name"]))
        assertEquals("创建文件", str(fn["description"]))
        // parameters 内联为 JSON Schema 对象（非字符串）
        assertEquals("object", str(obj(fn["parameters"]!!)["type"]))
    }

    @Test
    fun invalidSchemaDegradesToEmptyObjectNotCrash() {
        val json = parse(
            LocalWireJson.buildToolsJson(
                listOf(LocalToolSpec("t", "d", "not-a-json{")),
            ),
        )
        val fn = obj(obj(json[0])["function"]!!)
        assertTrue(fn["parameters"]!!.jsonObjectIsEmpty())
    }

    private fun JsonElement.jsonObjectIsEmpty(): Boolean = (this as JsonObject).isEmpty()
}
