package com.bamboomosaic.llmchat.core.agent

import com.bamboomosaic.llmchat.core.agent.tools.CreateFileTool
import com.bamboomosaic.llmchat.core.agent.tools.EditFileTool
import com.bamboomosaic.llmchat.core.agent.tools.ReadFileTool
import com.bamboomosaic.llmchat.core.agent.tools.WriteFileTool
import com.bamboomosaic.llmchat.core.domain.ChatMessage
import com.bamboomosaic.llmchat.core.domain.MessageRole
import com.bamboomosaic.llmchat.core.network.OpenAiSseClient
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class AgentEngineTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    // ==================== AgentRunParams & 模式/技能提示词注入 ====================

    @Test
    fun agentRunParamsDefaultsAreRaised() {
        val params = AgentRunParams(
            baseUrl = "https://example.com/v1",
            apiKey = "test-key",
            model = "test-model",
            messages = emptyList(),
        )
        assertEquals(100, params.maxIterations)
        assertEquals(5_000_000L, params.tokenBudget)
        assertEquals("", params.agentModePrompt)
        // 58 轮：有头浏览器默认关闭（开关 false + 桥 null）→ ToolContext.headedBrowser 恒 null，走无头
        assertFalse(params.headedBrowserEnabled)
        assertNull(params.headedBrowserBridge)
    }

    @Test
    fun engineAppendsAgentModePromptAfterSkillPrompts() = runBlocking {
        val requests = mutableListOf<String>()
        val responses = ArrayDeque(listOf(sseText("已完成。", finishReason = "stop")))
        val engine = AgentEngine(
            sseClient = fakeSseClient(requests, responses),
            toolRegistry = ToolRegistry(listOf(ReadFileTool())),
        )

        engine.run(
            AgentRunParams(
                baseUrl = "https://mock.local/v1",
                apiKey = "k",
                model = "m",
                messages = listOf(
                    ChatMessage(role = MessageRole.SYSTEM, content = "sys"),
                    ChatMessage(role = MessageRole.USER, content = "做一个页面"),
                ),
                skillNames = listOf("代码助手"),
                skillPrompts = listOf("先用 read_file 摸清现状再改"),
                agentModePrompt = "开发模式：改完必须 run_code 验证",
            ),
        ).toList()

        assertTrue(requests[0].contains("[技能 1：代码助手]"))
        assertTrue(requests[0].contains("先用 read_file 摸清现状再改"))
        assertTrue(requests[0].contains("[智能体模式指令]"))
        assertTrue(requests[0].contains("开发模式：改完必须 run_code 验证"))
        // 顺序契约：模式指令追加在技能之后
        assertTrue(requests[0].indexOf("[技能 1") < requests[0].indexOf("[智能体模式指令]"))
    }

    @Test
    fun engineOmitsModeSectionWhenAgentModePromptBlank() = runBlocking {
        val requests = mutableListOf<String>()
        val responses = ArrayDeque(listOf(sseText("已完成。", finishReason = "stop")))
        val engine = AgentEngine(
            sseClient = fakeSseClient(requests, responses),
            toolRegistry = ToolRegistry(listOf(ReadFileTool())),
        )

        engine.run(
            AgentRunParams(
                baseUrl = "https://mock.local/v1",
                apiKey = "k",
                model = "m",
                messages = listOf(
                    ChatMessage(role = MessageRole.SYSTEM, content = "sys"),
                    ChatMessage(role = MessageRole.USER, content = "hi"),
                ),
            ),
        ).toList()

        assertFalse(requests[0].contains("[智能体模式指令]"))
    }

    // ==================== 56 轮：API 思考强度（thinkingEffort 覆盖 wire 参数）====================

    @Test
    fun engineThinkingEffortOffSendsDisabledThinkingOnDeepSeek() = runBlocking {
        val requests = mutableListOf<String>()
        val responses = ArrayDeque(listOf(sseText("已完成。", finishReason = "stop")))
        val engine = AgentEngine(
            sseClient = fakeSseClient(requests, responses),
            toolRegistry = ToolRegistry(listOf(ReadFileTool())),
        )

        // thinkingEnabled 默认 true（智能体策略）：off 覆盖后 DeepSeek 侧必须收到 disabled
        engine.run(
            AgentRunParams(
                baseUrl = "https://api.deepseek.com/v1",
                apiKey = "k",
                model = "m",
                messages = listOf(
                    ChatMessage(role = MessageRole.SYSTEM, content = "sys"),
                    ChatMessage(role = MessageRole.USER, content = "hi"),
                ),
                thinkingEffort = "off",
            ),
        ).toList()

        val payload = Json.parseToJsonElement(requests[0]).jsonObject
        assertEquals("disabled", payload["thinking"]?.jsonObject?.get("type")?.jsonPrimitive?.content)
        // off 档 DeepSeek 不带 reasoning_effort（explicitNulls=false，null 字段不序列化）
        assertNull(payload["reasoning_effort"])
    }

    @Test
    fun engineThinkingEffortLowSendsReasoningEffortOnOpenAiCompatible() = runBlocking {
        val requests = mutableListOf<String>()
        val responses = ArrayDeque(listOf(sseText("已完成。", finishReason = "stop")))
        val engine = AgentEngine(
            sseClient = fakeSseClient(requests, responses),
            toolRegistry = ToolRegistry(listOf(ReadFileTool())),
        )

        // mock.local 非 DeepSeek/智谱：low 直接落 reasoning_effort，不发 thinking 字段
        engine.run(
            AgentRunParams(
                baseUrl = "https://mock.local/v1",
                apiKey = "k",
                model = "m",
                messages = listOf(
                    ChatMessage(role = MessageRole.SYSTEM, content = "sys"),
                    ChatMessage(role = MessageRole.USER, content = "hi"),
                ),
                thinkingEffort = "low",
            ),
        ).toList()

        val payload = Json.parseToJsonElement(requests[0]).jsonObject
        assertEquals("low", payload["reasoning_effort"]?.jsonPrimitive?.content)
        assertNull(payload["thinking"])
    }

    // ==================== EditFileTool ====================

    @Test
    fun editFileToolSchemaParsesInRegistry() {
        val registry = ToolRegistry(listOf(EditFileTool()))
        val spec = registry.specs().single()
        assertEquals("edit_file", spec.name)
    }

    @Test
    fun editFileToolExactReplacementAndPreservesIndentation() = runBlocking {
        val workspace = tempFolder.newFolder("ws_indent")
        val target = File(workspace, "app.js")
        target.writeText("function greet() {\n    const msg = \"hello\";\n    return msg;\n}\n")

        val tool = EditFileTool()
        val args = buildJsonObject {
            put("path", "  app.js  ")
            put("old_text", "    const msg = \"hello\";\n")
            put("new_text", "    const msg = \"hi world\";\n")
        }.toString()

        val result = tool.execute(args, ToolContext(workspace.absolutePath, "s1"))
        assertTrue(result.output, result.success)
        assertTrue(result.output.contains("替换 1 处"))
        assertEquals(
            "function greet() {\n    const msg = \"hi world\";\n    return msg;\n}\n",
            target.readText(),
        )
    }

    @Test
    fun editFileToolAllowsEmptyNewTextToDeleteSnippet() = runBlocking {
        val workspace = tempFolder.newFolder("ws_delete_snippet")
        val target = File(workspace, "note.txt")
        target.writeText("line1\n  // remove me\nline2\n")

        val tool = EditFileTool()
        val args = buildJsonObject {
            put("path", "note.txt")
            put("old_text", "  // remove me\n")
            put("new_text", "")
        }.toString()

        val result = tool.execute(args, ToolContext(workspace.absolutePath, "s1"))
        assertTrue(result.output, result.success)
        assertEquals("line1\nline2\n", target.readText())
    }

    @Test
    fun editFileToolRejectsMultipleMatchesWhenReplaceAllIsFalse() = runBlocking {
        val workspace = tempFolder.newFolder("ws_multi_reject")
        val target = File(workspace, "dup.txt")
        target.writeText("foo = 1\nfoo = 2\nfoo = 3\n")

        val tool = EditFileTool()
        val args = buildJsonObject {
            put("path", "dup.txt")
            put("old_text", "foo")
            put("new_text", "bar")
        }.toString()

        val result = tool.execute(args, ToolContext(workspace.absolutePath, "s1"))
        assertFalse(result.success)
        assertTrue(result.output.contains("匹配到 3 处"))
        assertTrue(result.output.contains("replace_all=true"))
        assertEquals("foo = 1\nfoo = 2\nfoo = 3\n", target.readText())
    }

    @Test
    fun editFileToolReplacesAllWhenReplaceAllIsTrue() = runBlocking {
        val workspace = tempFolder.newFolder("ws_multi_ok")
        val target = File(workspace, "dup.txt")
        target.writeText("foo = 1\nfoo = 2\nfoo = 3\n")

        val tool = EditFileTool()
        val args = buildJsonObject {
            put("path", "dup.txt")
            put("old_text", "foo")
            put("new_text", "bar")
            put("replace_all", true)
        }.toString()

        val result = tool.execute(args, ToolContext(workspace.absolutePath, "s1"))
        assertTrue(result.output, result.success)
        assertTrue(result.output.contains("替换 3 处"))
        assertEquals("bar = 1\nbar = 2\nbar = 3\n", target.readText())
    }

    @Test
    fun editFileToolFailsWhenOldTextNotFound() = runBlocking {
        val workspace = tempFolder.newFolder("ws_not_found")
        val target = File(workspace, "main.kt")
        target.writeText("fun main() {}\n")

        val tool = EditFileTool()
        val args = buildJsonObject {
            put("path", "main.kt")
            put("old_text", "fun missing()")
            put("new_text", "fun other()")
        }.toString()

        val result = tool.execute(args, ToolContext(workspace.absolutePath, "s1"))
        assertFalse(result.success)
        assertTrue(result.output.contains("未找到匹配的 old_text"))
        assertTrue(result.output.contains("read_file"))
    }

    @Test
    fun editFileToolBlocksPathTraversalAndInvalidTargets() = runBlocking {
        val workspace = tempFolder.newFolder("ws_security")
        val outside = File(workspace.parentFile, "outside.txt")
        outside.writeText("secret")
        val subDir = File(workspace, "subdir").apply { mkdirs() }
        val validFile = File(workspace, "ok.txt").apply { writeText("abc") }

        val tool = EditFileTool()
        val ctx = ToolContext(workspace.absolutePath, "s1")

        val traversal = tool.execute(
            buildJsonObject {
                put("path", "../outside.txt")
                put("old_text", "secret")
                put("new_text", "hacked")
            }.toString(),
            ctx,
        )
        assertFalse(traversal.success)
        assertEquals("secret", outside.readText())

        val missing = tool.execute(
            buildJsonObject {
                put("path", "nope.txt")
                put("old_text", "a")
                put("new_text", "b")
            }.toString(),
            ctx,
        )
        assertFalse(missing.success)

        val dirResult = tool.execute(
            buildJsonObject {
                put("path", subDir.name)
                put("old_text", "a")
                put("new_text", "b")
            }.toString(),
            ctx,
        )
        assertFalse(dirResult.success)

        val emptyOld = tool.execute(
            buildJsonObject {
                put("path", validFile.name)
                put("old_text", "")
                put("new_text", "x")
            }.toString(),
            ctx,
        )
        assertFalse(emptyOld.success)
    }

    @Test
    fun editFileToolRejectsFilesExceedingMaxWriteChars() = runBlocking {
        val workspace = tempFolder.newFolder("ws_oversize")
        val huge = File(workspace, "huge.txt")
        huge.writeText("a".repeat(200_001))

        val tool = EditFileTool()
        val result = tool.execute(
            buildJsonObject {
                put("path", "huge.txt")
                put("old_text", "aaa")
                put("new_text", "bbb")
            }.toString(),
            ToolContext(workspace.absolutePath, "s1"),
        )
        assertFalse(result.success)

        val almostHuge = File(workspace, "almost.txt")
        almostHuge.writeText("x".repeat(199_995) + "TOKEN")
        val expandResult = tool.execute(
            buildJsonObject {
                put("path", "almost.txt")
                put("old_text", "TOKEN")
                put("new_text", "LONG_REPLACEMENT")
            }.toString(),
            ToolContext(workspace.absolutePath, "s1"),
        )
        assertFalse(expandResult.success)
        assertEquals(200_000, almostHuge.readText().length)
    }

    // ==================== looksLikeUnfinishedNarration ====================

    @Test
    fun looksLikeUnfinishedNarrationDetectsStepPreviewsAndBlankText() {
        assertTrue(
            AgentEngine.looksLikeUnfinishedNarration(
                "好，我直接做一个能跑的最小页面……\n\n第 1 步：写入文件",
                hasTools = true,
            ),
        )
        assertTrue(AgentEngine.looksLikeUnfinishedNarration("", hasTools = true))
        assertTrue(AgentEngine.looksLikeUnfinishedNarration("   \n\t  ", hasTools = true))
        assertTrue(AgentEngine.looksLikeUnfinishedNarration("接下来我来创建 index.html", hasTools = true))
        assertTrue(AgentEngine.looksLikeUnfinishedNarration("下面先执行以下操作：", hasTools = true))
        assertTrue(AgentEngine.looksLikeUnfinishedNarration("Let me write the file first.", hasTools = true))
        assertTrue(AgentEngine.looksLikeUnfinishedNarration("Step 1: create app.js", hasTools = true))
        assertTrue(AgentEngine.looksLikeUnfinishedNarration("I will now run tests.", hasTools = true))
        assertTrue(AgentEngine.looksLikeUnfinishedNarration("Next, I will verify the code.", hasTools = true))
    }

    @Test
    fun looksLikeUnfinishedNarrationAllowsRealFinalAnswersAndNoToolMode() {
        assertFalse(
            AgentEngine.looksLikeUnfinishedNarration(
                "已完成最小页面开发并验证通过，已写入 index.html。",
                hasTools = true,
            ),
        )
        assertFalse(
            AgentEngine.looksLikeUnfinishedNarration(
                "已完成，总结如下：",
                hasTools = true,
            ),
        )
        assertFalse(
            AgentEngine.looksLikeUnfinishedNarration(
                "All done! Step 1 and Step 2 succeeded.",
                hasTools = true,
            ),
        )
        assertFalse(
            AgentEngine.looksLikeUnfinishedNarration(
                "Completed the implementation.",
                hasTools = true,
            ),
        )
        assertFalse(
            AgentEngine.looksLikeUnfinishedNarration(
                "结果是 42，已经核对无误。",
                hasTools = true,
            ),
        )
        // > 500 字符长回答不误判为过渡预告
        assertFalse(
            AgentEngine.looksLikeUnfinishedNarration(
                "第 1 步说明：" + "详细内容".repeat(150),
                hasTools = true,
            ),
        )
        // 无工具模式绝不触发
        assertFalse(
            AgentEngine.looksLikeUnfinishedNarration(
                "好，我直接做一个能跑的最小页面……\n\n第 1 步：写入文件",
                hasTools = false,
            ),
        )
        assertFalse(AgentEngine.looksLikeUnfinishedNarration("", hasTools = false))
    }

    // ==================== AgentEngine.run end-to-end flows ====================

    @Test
    fun engineAutoContinuesOnLengthTruncationAndCapsAtMax() = runBlocking {
        val requests = mutableListOf<String>()
        val responses = ArrayDeque(
            listOf(
                sseText("第一段被截断的内容", finishReason = "length"),
                sseText("第二段也被截断", finishReason = "length"),
                sseText("第三段也被截断", finishReason = "length"),
                sseText("第四段达到续推上限后停止", finishReason = "length"),
            ),
        )
        val engine = AgentEngine(
            sseClient = fakeSseClient(requests, responses),
            toolRegistry = ToolRegistry(listOf(ReadFileTool(), EditFileTool())),
        )

        val events = engine.run(
            AgentRunParams(
                baseUrl = "https://mock.local/v1",
                apiKey = "k",
                model = "m",
                messages = listOf(
                    ChatMessage(role = MessageRole.SYSTEM, content = "sys"),
                    ChatMessage(role = MessageRole.USER, content = "write project"),
                ),
            ),
        ).toList()

        // 1 轮初始 + 3 轮自动续推 = 4 轮
        assertEquals(4, requests.size)
        assertTrue(requests[1].contains("edit_file"))
        assertTrue(requests[1].contains("截断"))
        val done = events.filterIsInstance<AgentEvent.Done>().single()
        assertTrue(done.finalText.contains("第四段"))
    }

    @Test
    fun engineAutoContinuesOnUnfinishedNarrationAndResetsCounterAfterToolCall() = runBlocking {
        val workspace = tempFolder.newFolder("ws_narration")
        val requests = mutableListOf<String>()
        val writeArgs = buildJsonObject {
            put("path", "index.html")
            put("content", "<h1>OK</h1>")
        }.toString()
        val responses = ArrayDeque(
            listOf(
                // 轮 1~2：连续两次过渡预告 -> autoContinueCount 达到 2
                sseText("好，我直接做一个能跑的最小页面……\n\n第 1 步：写入文件", finishReason = "stop"),
                sseText("接下来我先写入 index.html：", finishReason = "stop"),
                // 轮 3：发出工具调用 -> autoContinueCount 归零
                sseToolCall("c1", "write_file", writeArgs, finishReason = "tool_calls"),
                // 轮 4~5：再次连续两次过渡预告（若未归零会在第 4 轮后超 3 次停止）
                sseText("第 2 步：准备写入样式", finishReason = "stop"),
                sseText("下一步核对页面内容：", finishReason = "stop"),
                // 轮 6：最终交付
                sseText("已完成 index.html 写入并验证通过。", finishReason = "stop"),
            ),
        )
        val engine = AgentEngine(
            sseClient = fakeSseClient(requests, responses),
            toolRegistry = ToolRegistry(listOf(CreateFileTool(), WriteFileTool(), EditFileTool(), ReadFileTool())),
        )

        val events = engine.run(
            AgentRunParams(
                baseUrl = "https://mock.local/v1",
                apiKey = "k",
                model = "m",
                messages = listOf(
                    ChatMessage(role = MessageRole.SYSTEM, content = "sys"),
                    ChatMessage(role = MessageRole.USER, content = "做一个页面"),
                ),
                workspaceRoot = workspace.absolutePath,
            ),
        ).toList()

        assertEquals(6, requests.size)
        assertTrue(requests[1].contains("tool_calls"))
        assertEquals("<h1>OK</h1>", File(workspace, "index.html").readText())
        val done = events.filterIsInstance<AgentEvent.Done>().single()
        assertEquals(1, done.calls.size)
        assertEquals(true, done.calls[0].success)
        assertTrue(done.finalText.contains("已完成"))
    }

    @Test
    fun engineAppendsTruncationNoticeWhenLengthTruncatedToolCallFails() = runBlocking {
        val workspace = tempFolder.newFolder("ws_trunc_tool")
        val requests = mutableListOf<String>()
        val responses = ArrayDeque(
            listOf(
                // 轮 1：length 截断导致 write_file 参数 JSON 残缺 -> 执行失败
                sseToolCall("c1", "write_file", "{\"path\":\"a.js\",\"content\":\"cut off", finishReason = "length"),
                // 轮 2：模型收到截断提醒后结束
                sseText("已完成修正。", finishReason = "stop"),
            ),
        )
        val engine = AgentEngine(
            sseClient = fakeSseClient(requests, responses),
            toolRegistry = ToolRegistry(listOf(WriteFileTool(), EditFileTool())),
        )

        engine.run(
            AgentRunParams(
                baseUrl = "https://mock.local/v1",
                apiKey = "k",
                model = "m",
                messages = listOf(
                    ChatMessage(role = MessageRole.SYSTEM, content = "sys"),
                    ChatMessage(role = MessageRole.USER, content = "write"),
                ),
                workspaceRoot = workspace.absolutePath,
            ),
        ).toList()

        assertEquals(2, requests.size)
        assertTrue(
            "Expected truncation notice in round 2 wire payload, got: ${requests[1]}",
            requests[1].contains("上一轮输出因长度被截断，可能导致工具参数 JSON 不完整"),
        )
    }

    @Test
    fun engineInvalidatesDuplicateCacheAfterMutatingTool() = runBlocking {
        val workspace = tempFolder.newFolder("ws_cache")
        val target = File(workspace, "a.txt")
        target.writeText("version-1")

        val readArgs = buildJsonObject { put("path", "a.txt") }.toString()
        val editArgs = buildJsonObject {
            put("path", "a.txt")
            put("old_text", "version-1")
            put("new_text", "version-2")
        }.toString()

        val requests = mutableListOf<String>()
        val responses = ArrayDeque(
            listOf(
                sseToolCall("c1", "read_file", readArgs, finishReason = "tool_calls"),
                sseToolCall("c2", "read_file", readArgs, finishReason = "tool_calls"),
                sseToolCall("c3", "edit_file", editArgs, finishReason = "tool_calls"),
                sseToolCall("c4", "read_file", readArgs, finishReason = "tool_calls"),
                sseText("已完成读取与修改。", finishReason = "stop"),
            ),
        )
        val engine = AgentEngine(
            sseClient = fakeSseClient(requests, responses),
            toolRegistry = ToolRegistry(listOf(ReadFileTool(), EditFileTool())),
        )

        val events = engine.run(
            AgentRunParams(
                baseUrl = "https://mock.local/v1",
                apiKey = "k",
                model = "m",
                messages = listOf(
                    ChatMessage(role = MessageRole.SYSTEM, content = "sys"),
                    ChatMessage(role = MessageRole.USER, content = "update a.txt"),
                ),
                workspaceRoot = workspace.absolutePath,
            ),
        ).toList()

        val done = events.filterIsInstance<AgentEvent.Done>().single()
        assertEquals(4, done.calls.size)
        assertEquals("version-1", done.calls[0].result)
        // 第二次 read_file 命中重复缓存（请求 3 中应带重复提示）
        assertEquals("version-1", done.calls[1].result)
        assertTrue(requests[2].contains("与上一次完全相同的调用"))
        // 第三次 edit_file 清空缓存
        assertEquals(true, done.calls[2].success)
        // 第四次 read_file 绕过旧缓存，读到新内容 version-2
        assertEquals("version-2", done.calls[3].result)
    }

    // ==================== Token 预算两档闸（51 轮：软线 80% 提前收尾 + 硬线收口）====================

    @Test
    fun engineInjectsSoftWrapUpOnceAtEightyPercentBudget() = runBlocking {
        val workspace = tempFolder.newFolder("ws_soft_budget")
        val requests = mutableListOf<String>()
        val writeArgs = buildJsonObject {
            put("path", "a.txt")
            put("content", "data")
        }.toString()
        val responses = ArrayDeque(
            listOf(
                // 轮 1：工具调用，usage 累计 45 万 > 软线 40 万（预算 50 万的 80%）→ 注入一次提前收尾
                sseToolCallWithUsage("c1", "write_file", writeArgs, promptTokens = 450_000),
                // 轮 2：模型按收尾指令输出纯文本总结 → 正常结束，不再越线
                sseText("已完成的总结如下：产物在 a.txt。", finishReason = "stop"),
            ),
        )
        val engine = AgentEngine(
            sseClient = fakeSseClient(requests, responses),
            toolRegistry = ToolRegistry(listOf(WriteFileTool())),
        )

        val events = engine.run(
            AgentRunParams(
                baseUrl = "https://mock.local/v1",
                apiKey = "k",
                model = "m",
                messages = listOf(
                    ChatMessage(role = MessageRole.SYSTEM, content = "sys"),
                    ChatMessage(role = MessageRole.USER, content = "write"),
                ),
                workspaceRoot = workspace.absolutePath,
                tokenBudget = 500_000,
            ),
        ).toList()

        assertEquals(2, requests.size)
        // 软线收尾指令注入第 2 轮请求，且未混入硬线文案（软线只触发一次）
        assertTrue(requests[1].contains("Token 预算即将用尽"))
        assertFalse(requests[1].contains("Token 预算已达上限"))
        // 模型正常输出总结收尾 → 无熔断 note；usage 只计轮 1
        val done = events.filterIsInstance<AgentEvent.Done>().single()
        assertEquals(null, done.note)
        assertEquals(450_000, done.promptTokens)
    }

    @Test
    fun engineHardBudgetLineStillInjectsThenStops() = runBlocking {
        val workspace = tempFolder.newFolder("ws_hard_budget")
        val requests = mutableListOf<String>()
        val writeArgs = buildJsonObject {
            put("path", "a.txt")
            put("content", "data")
        }.toString()
        val responses = ArrayDeque(
            listOf(
                // 轮 1：单轮直接越过软线与硬线（60 万 > 50 万预算，模拟单轮大幅越界）→ 注入硬线收尾
                sseToolCallWithUsage("c1", "write_file", writeArgs, promptTokens = 600_000),
                // 轮 2：模型无视收尾指令继续发工具调用 → 总量 61 万 > 硬线且收尾已发 → note 收口 break
                sseToolCallWithUsage("c2", "write_file", writeArgs, promptTokens = 10_000),
            ),
        )
        val engine = AgentEngine(
            sseClient = fakeSseClient(requests, responses),
            toolRegistry = ToolRegistry(listOf(WriteFileTool())),
        )

        val events = engine.run(
            AgentRunParams(
                baseUrl = "https://mock.local/v1",
                apiKey = "k",
                model = "m",
                messages = listOf(
                    ChatMessage(role = MessageRole.SYSTEM, content = "sys"),
                    ChatMessage(role = MessageRole.USER, content = "write"),
                ),
                workspaceRoot = workspace.absolutePath,
                tokenBudget = 500_000,
            ),
        ).toList()

        assertEquals(2, requests.size)
        // 第 2 轮请求带硬线收尾指令（单轮跳过软线时由硬线直接接管）
        assertTrue(requests[1].contains("Token 预算已达上限"))
        val done = events.filterIsInstance<AgentEvent.Done>().single()
        // 轮 2 只调工具无正文 → 如实双态「未能完成收尾总结」
        assertNotNull(done.note)
        assertTrue(done.note.orEmpty().contains("已达到 Token 预算上限（500000）"))
        assertTrue(done.note.orEmpty().contains("未能完成收尾总结"))
        assertEquals(610_000, done.promptTokens)
    }

    @Test
    fun engineSoftLineThenHardLineHandsOverToHardLogic() = runBlocking {
        val workspace = tempFolder.newFolder("ws_soft_then_hard")
        val requests = mutableListOf<String>()
        val writeArgs = buildJsonObject {
            put("path", "a.txt")
            put("content", "data")
        }.toString()
        val responses = ArrayDeque(
            listOf(
                // 轮 1：45 万（> 软线 40 万，≤ 硬线 50 万）→ 软线提前收尾注入
                sseToolCallWithUsage("c1", "write_file", writeArgs, promptTokens = 450_000),
                // 轮 2：模型继续调工具，+10 万 → 总 55 万 > 硬线 → 硬线收尾接管（再注入一次）
                sseToolCallWithUsage("c2", "write_file", writeArgs, promptTokens = 100_000),
                // 轮 3：仍调工具，+1 万 → 总 56 万 > 硬线且硬线收尾已发 → note 收口 break
                sseToolCallWithUsage("c3", "write_file", writeArgs, promptTokens = 10_000),
            ),
        )
        val engine = AgentEngine(
            sseClient = fakeSseClient(requests, responses),
            toolRegistry = ToolRegistry(listOf(WriteFileTool())),
        )

        val events = engine.run(
            AgentRunParams(
                baseUrl = "https://mock.local/v1",
                apiKey = "k",
                model = "m",
                messages = listOf(
                    ChatMessage(role = MessageRole.SYSTEM, content = "sys"),
                    ChatMessage(role = MessageRole.USER, content = "write"),
                ),
                workspaceRoot = workspace.absolutePath,
                tokenBudget = 500_000,
            ),
        ).toList()

        assertEquals(3, requests.size)
        assertTrue(requests[1].contains("Token 预算即将用尽"))
        assertTrue(requests[2].contains("Token 预算已达上限"))
        val done = events.filterIsInstance<AgentEvent.Done>().single()
        assertTrue(done.note.orEmpty().contains("已达到 Token 预算上限（500000）"))
        assertEquals(560_000, done.promptTokens)
    }

    // ==================== Helpers ====================

    private fun fakeSseClient(
        capturedRequests: MutableList<String>,
        responses: ArrayDeque<String>,
    ): OpenAiSseClient {
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                val buf = Buffer()
                req.body?.writeTo(buf)
                capturedRequests += buf.readUtf8()
                val body = responses.removeFirst()
                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(body.toResponseBody("text/event-stream".toMediaType()))
                    .build()
            }
            .build()
        return OpenAiSseClient(okHttpClient = client)
    }

    private fun sseText(content: String, finishReason: String): String {
        val escaped = Json.encodeToString(kotlinx.serialization.serializer<String>(), content)
        return buildString {
            append("""data: {"choices":[{"delta":{"content":$escaped}}]}""")
            append('\n')
            append("""data: {"choices":[{"delta":{},"finish_reason":"$finishReason"}]}""")
            append('\n')
            append("data: [DONE]\n")
        }
    }

    private fun sseToolCall(id: String, name: String, argsJson: String, finishReason: String): String {
        val escapedArgs = Json.encodeToString(kotlinx.serialization.serializer<String>(), argsJson)
        return buildString {
            append(
                """data: {"choices":[{"delta":{"tool_calls":[{"index":0,"id":"$id","type":"function","function":{"name":"$name","arguments":$escapedArgs}}]}}]}""",
            )
            append('\n')
            append("""data: {"choices":[{"delta":{},"finish_reason":"$finishReason"}]}""")
            append('\n')
            append("data: [DONE]\n")
        }
    }

    /**
     * 51 轮：工具调用 + usage 的 SSE 响应（预算闸测试用）。usage 以独立 data 块传入
     * （choices 为空由 StreamChunkDto 默认值兜住，OpenAI include_usage 末块格式）。
     */
    private fun sseToolCallWithUsage(
        id: String,
        name: String,
        argsJson: String,
        promptTokens: Long,
        completionTokens: Long = 0,
    ): String {
        val escapedArgs = Json.encodeToString(kotlinx.serialization.serializer<String>(), argsJson)
        return buildString {
            append(
                """data: {"choices":[{"delta":{"tool_calls":[{"index":0,"id":"$id","type":"function","function":{"name":"$name","arguments":$escapedArgs}}]}}]}""",
            )
            append('\n')
            append("""data: {"choices":[{"delta":{},"finish_reason":"tool_calls"}]}""")
            append('\n')
            append("""data: {"usage":{"prompt_tokens":$promptTokens,"completion_tokens":$completionTokens}}""")
            append('\n')
            append("data: [DONE]\n")
        }
    }
}
