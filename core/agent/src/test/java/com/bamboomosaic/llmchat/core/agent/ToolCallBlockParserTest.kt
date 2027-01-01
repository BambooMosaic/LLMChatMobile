package com.bamboomosaic.llmchat.core.agent

import com.bamboomosaic.llmchat.core.agent.ToolCallBlockParser.Piece
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 63 轮：本地模型 `<tool_call>` 块解析器单测。
 * 覆盖：正常块 / 嵌套花括号 / 多块 / 残缺 JSON / 未闭合块 / 无工具纯文本 /
 * arguments 字符串形 / 缺 arguments / 标签跨片段。
 */
class ToolCallBlockParserTest {

    private fun feedAll(parser: ToolCallBlockParser, pieces: List<String>): List<Piece> =
        pieces.flatMap { parser.feed(it) } + parser.flush()

    private fun toolCalls(pieces: List<Piece>): List<Piece.ToolCall> =
        pieces.filterIsInstance<Piece.ToolCall>()

    private fun text(pieces: List<Piece>): String =
        pieces.filterIsInstance<Piece.Text>().joinToString("") { it.text }

    // ==================== 正常块 ====================

    @Test
    fun normalBlockBetweenNarration() {
        val parser = ToolCallBlockParser()
        val out = parser.feed("好的，我来创建文件。\n") +
            parser.feed("<tool_call>\n{\"name\": \"create_file\", \"arguments\": {\"path\": \"hello.txt\", \"content\": \"hi\"}}\n</tool_call>") +
            parser.flush()
        assertEquals("好的，我来创建文件。\n", text(out))
        val calls = toolCalls(out)
        assertEquals(1, calls.size)
        assertEquals("create_file", calls[0].name)
        assertTrue(calls[0].argumentsJson.contains("hello.txt"))
    }

    @Test
    fun argumentsObjectReserializesCompact() {
        val parser = ToolCallBlockParser()
        val out = feedAll(parser, listOf("""<tool_call>{"name":"write_file","arguments":{"path":"a.md","content":{"nested":[1,2]}}}</tool_call>"""))
        val call = toolCalls(out).single()
        assertEquals("write_file", call.name)
        // arguments 对象重新序列化为紧凑 JSON（嵌套结构保真）
        assertTrue(call.argumentsJson, call.argumentsJson.contains("""[1,2]"""))
        assertEquals("a.md", extractJsonString(call.argumentsJson, "path"))
    }

    @Test
    fun argumentsAsPrimitiveStringKeptVerbatim() {
        val parser = ToolCallBlockParser()
        val out = feedAll(parser, listOf("""<tool_call>{"name":"run_code","arguments":"console.log(1)"}</tool_call>"""))
        val call = toolCalls(out).single()
        assertEquals("run_code", call.name)
        assertEquals("console.log(1)", call.argumentsJson)
    }

    @Test
    fun missingArgumentsDefaultsToEmptyObject() {
        val parser = ToolCallBlockParser()
        val out = feedAll(parser, listOf("""<tool_call>{"name":"list_files"}</tool_call>"""))
        assertEquals("{}", toolCalls(out).single().argumentsJson)
    }

    @Test
    fun parametersKeyAcceptedAsAlias() {
        val parser = ToolCallBlockParser()
        val out = feedAll(parser, listOf("""<tool_call>{"name":"read_file","parameters":{"path":"x"}}</tool_call>"""))
        val call = toolCalls(out).single()
        assertEquals("read_file", call.name)
        assertTrue(call.argumentsJson.contains("path"))
    }

    // ==================== 多块 / 嵌套花括号 ====================

    @Test
    fun multipleConsecutiveBlocks() {
        val parser = ToolCallBlockParser()
        val out = feedAll(
            parser,
            listOf(
                """<tool_call>{"name":"create_file","arguments":{"path":"a.txt","content":"A"}}</tool_call>""",
                "\n",
                """<tool_call>{"name":"create_file","arguments":{"path":"b.txt","content":"B"}}</tool_call>""",
            ),
        )
        val calls = toolCalls(out)
        assertEquals(2, calls.size)
        assertEquals("a.txt", extractJsonString(calls[0].argumentsJson, "path"))
        assertEquals("b.txt", extractJsonString(calls[1].argumentsJson, "path"))
    }

    @Test
    fun nestedBracesInsideStringAndObject() {
        val parser = ToolCallBlockParser()
        // content 值含花括号与转义引号——逐字节累积后整体解析，不受内部花括号干扰
        val out = feedAll(
            parser,
            listOf(
                """<tool_call>{"name":"write_file","arguments":{"path":"x.json","content":"{\"k\": {\"v\": 1}} and }{\" trick"}}</tool_call>""",
            ),
        )
        val call = toolCalls(out).single()
        assertEquals("write_file", call.name)
        assertTrue(call.argumentsJson, call.argumentsJson.contains("\\\"k\\\""))
    }

    @Test
    fun closeTagSuffixHoldbackAcrossFeeds() {
        val parser = ToolCallBlockParser()
        // 闭合标签跨片段（"</tool" + "_call>"）不漏解析
        parser.feed("""<tool_call>{"name":"t","arguments":{}}</tool""")
        val out = parser.feed("_call>") + parser.flush()
        assertEquals("t", toolCalls(out).single().name)
    }

    // ==================== 容错（绝不崩） ====================

    @Test
    fun invalidJsonBlockEmittedAsRawText() {
        val parser = ToolCallBlockParser()
        val raw = """<tool_call>{"name":"create_file","arguments":{"path": }}"""
        val out = feedAll(parser, listOf("$raw</tool_call>"))
        assertEquals(0, toolCalls(out).size)
        // 解析失败原样透传（含起止标签）
        assertEquals("$raw</tool_call>", text(out))
    }

    @Test
    fun blankNameBlockEmittedAsRawText() {
        val parser = ToolCallBlockParser()
        val out = feedAll(parser, listOf("""<tool_call>{"arguments":{}}</tool_call>"""))
        assertEquals(0, toolCalls(out).size)
        assertTrue(text(out).contains("<tool_call>"))
    }

    @Test
    fun unclosedBlockFlushedAsText() {
        val parser = ToolCallBlockParser()
        val raw = """<tool_call>{"name":"t","arguments":{"a":1}}"""
        val out = feedAll(parser, listOf("before ", raw))
        assertEquals(0, toolCalls(out).size)
        assertEquals("before $raw", text(out))
    }

    @Test
    fun noToolPureTextPassthroughWithPartialTagTail() {
        val parser = ToolCallBlockParser()
        // 文中含 <tool_ 疑似前缀但永不闭合 → flush 时原样吐出
        val out = feedAll(parser, listOf("对比一下 <tool_call> 与 <tag> 的区别，以及 <tool_"))
        assertEquals("对比一下 <tool_call> 与 <tag> 的区别，以及 <tool_", text(out))
        assertEquals(0, toolCalls(out).size)
    }

    // ==================== 跨片段喂入（流式） ====================

    @Test
    fun tokenByTokenSplitFeedAssembles() {
        val parser = ToolCallBlockParser()
        val full = """前文<tool_call>
{"name": "create_file", "arguments": {"path": "hello.txt", "content": "hi"}}
</tool_call>后文"""
        // 按 2 字符一片模拟流式（中文/标签/JSON 都被切碎）
        val pieces = full.chunked(2)
        val out = feedAll(parser, pieces)
        val calls = toolCalls(out)
        assertEquals(1, calls.size)
        assertEquals("create_file", calls[0].name)
        assertEquals("前文", textPrefix(out))
        assertTrue(text(out).endsWith("后文"))
    }

    /** 取首段 Text 前缀（流式断言辅助）。 */
    private fun textPrefix(pieces: List<Piece>): String =
        pieces.filterIsInstance<Piece.Text>().firstOrNull()?.text ?: ""

    /** JSON 对象字符串字段提取（kotlinx.serialization，测试专用）。 */
    private fun extractJsonString(json: String, key: String): String {
        val obj = kotlinx.serialization.json.Json.parseToJsonElement(json)
            as kotlinx.serialization.json.JsonObject
        return (obj[key] as kotlinx.serialization.json.JsonPrimitive).content
    }
}
