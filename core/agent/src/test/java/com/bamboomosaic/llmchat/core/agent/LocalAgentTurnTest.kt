package com.bamboomosaic.llmchat.core.agent

import com.bamboomosaic.llmchat.core.domain.ChatMessage
import com.bamboomosaic.llmchat.core.domain.LocalChatChunk
import com.bamboomosaic.llmchat.core.domain.LocalChatRequest
import com.bamboomosaic.llmchat.core.domain.LocalEngineState
import com.bamboomosaic.llmchat.core.domain.LocalLlmEngine
import com.bamboomosaic.llmchat.core.domain.LocalModelInfo
import com.bamboomosaic.llmchat.core.domain.MessageRole
import com.bamboomosaic.llmchat.core.network.SseEvent
import com.bamboomosaic.llmchat.core.network.ToolSpec
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 63 轮：LocalAgentTurn——本地引擎一轮 → 与云端 SseEvent 同构事件流的适配单测。
 * 覆盖：工具块 → Pending+ToolCallsReady+Finished(tool_calls) / 纯文本 → Finished(stop) /
 * 思考块透传 Reasoning / usage 计数 / tools 透传引擎请求。
 */
class LocalAgentTurnTest {

    /** 录制请求 + 回放预置 chunk 的 Fake 引擎。 */
    private class FakeLocalEngine(
        private val chunks: List<LocalChatChunk>,
    ) : LocalLlmEngine {
        var lastRequest: LocalChatRequest? = null

        override val state: StateFlow<LocalEngineState> = MutableStateFlow(LocalEngineState.Ready)
        override val loadedModelId: StateFlow<String?> = MutableStateFlow("model-1")
        override val loadedModel: StateFlow<LocalModelInfo?> = MutableStateFlow(null)
        override fun isSupported(): Boolean = true
        override suspend fun load(model: LocalModelInfo, contextSize: Int, threads: Int) = Unit
        override suspend fun unload() = Unit
        override suspend fun cancel() = Unit
        override fun stream(request: LocalChatRequest): Flow<LocalChatChunk> {
            lastRequest = request
            return flowOf(*chunks.toTypedArray())
        }
    }

    private fun spec(name: String = "create_file") = ToolSpec(
        name = name,
        description = "desc",
        parameters = Json.parseToJsonElement("""{"type":"object","properties":{"path":{"type":"string"}}}"""),
    )

    private val messages = listOf(
        ChatMessage(MessageRole.SYSTEM, "sys"),
        ChatMessage(MessageRole.USER, "在工作区创建 hello.txt 内容 hi"),
    )

    @Test
    fun toolCallBlockProducesPendingCallsReadyAndFinishedToolCalls() = runBlocking {
        val engine = FakeLocalEngine(
            listOf(
                LocalChatChunk.Delta("好的，我来创建。\n"),
                LocalChatChunk.Delta(
                    """<tool_call>{"name":"create_file","arguments":{"path":"hello.txt","content":"hi"}}</tool_call>""",
                ),
                LocalChatChunk.Completed(promptTokens = 100, completionTokens = 20, timeMs = 5L),
            ),
        )
        val events = LocalAgentTurn.stream(engine, messages, listOf(spec()), null, null, null).toList()

        val pending = events.filterIsInstance<SseEvent.ToolCallPending>()
        assertEquals(1, pending.size)
        assertEquals("create_file", pending[0].name)

        val ready = events.filterIsInstance<SseEvent.ToolCallsReady>().single()
        assertEquals(1, ready.calls.size)
        assertEquals("call_0", ready.calls[0].id)
        assertEquals("create_file", ready.calls[0].name)
        assertTrue(ready.calls[0].argumentsJson.contains("hello.txt"))

        val finished = events.filterIsInstance<SseEvent.Finished>().single()
        assertEquals("tool_calls", finished.reason)

        val usage = events.filterIsInstance<SseEvent.Usage>().single()
        assertEquals(100L, usage.promptTokens)
        assertEquals(20L, usage.completionTokens)

        // 工具块不出现在正文流里
        val text = events.filterIsInstance<SseEvent.Text>().joinToString("") { it.chunk }
        assertEquals("好的，我来创建。\n", text)

        // tools 透传引擎请求（jinja 渲染数据源）
        assertEquals(1, engine.lastRequest?.tools?.size)
        assertEquals("create_file", engine.lastRequest?.tools?.first()?.name)
    }

    @Test
    fun plainTextWithoutToolsFinishesWithStop() = runBlocking {
        val engine = FakeLocalEngine(
            listOf(
                LocalChatChunk.Delta("任务完成，无需工具。"),
                LocalChatChunk.Completed(promptTokens = 10, completionTokens = 5, timeMs = 1L),
            ),
        )
        val events = LocalAgentTurn.stream(engine, messages, listOf(spec()), null, null, null).toList()
        assertTrue(events.filterIsInstance<SseEvent.ToolCallsReady>().isEmpty())
        assertEquals("stop", events.filterIsInstance<SseEvent.Finished>().single().reason)
        assertEquals("任务完成，无需工具。", events.filterIsInstance<SseEvent.Text>().joinToString("") { it.chunk })
    }

    @Test
    fun reasoningChunkPassedThrough() = runBlocking {
        val engine = FakeLocalEngine(
            listOf(
                LocalChatChunk.Reasoning("思考片段"),
                LocalChatChunk.Delta("结论"),
                LocalChatChunk.Completed(1, 1, 1L),
            ),
        )
        val events = LocalAgentTurn.stream(engine, messages, emptyList(), null, null, null).toList()
        assertEquals("思考片段", events.filterIsInstance<SseEvent.Reasoning>().single().chunk)
    }

    @Test
    fun invalidBlockDegradesToTextAndStop() = runBlocking {
        val engine = FakeLocalEngine(
            listOf(
                LocalChatChunk.Delta("""<tool_call>{"name":"create_file","arguments":{"path": }}</tool_call>"""),
                LocalChatChunk.Completed(1, 1, 1L),
            ),
        )
        val events = LocalAgentTurn.stream(engine, messages, listOf(spec()), null, null, null).toList()
        assertTrue(events.filterIsInstance<SseEvent.ToolCallsReady>().isEmpty())
        assertEquals("stop", events.filterIsInstance<SseEvent.Finished>().single().reason)
        val text = events.filterIsInstance<SseEvent.Text>().joinToString("") { it.chunk }
        assertTrue(text, text.contains("<tool_call>"))
    }

    @Test
    fun multipleBlocksGetSequentialIds() = runBlocking {
        val engine = FakeLocalEngine(
            listOf(
                LocalChatChunk.Delta(
                    """<tool_call>{"name":"a","arguments":{}}</tool_call><tool_call>{"name":"b","arguments":{}}</tool_call>""",
                ),
                LocalChatChunk.Completed(1, 1, 1L),
            ),
        )
        val events = LocalAgentTurn.stream(engine, messages, emptyList(), null, null, null).toList()
        val ready = events.filterIsInstance<SseEvent.ToolCallsReady>().single()
        assertEquals(listOf("call_0", "call_1"), ready.calls.map { it.id })
        assertEquals(listOf("a", "b"), ready.calls.map { it.name })
    }

    @Test
    fun nullToolsRequestWhenNoSpecs() = runBlocking {
        val engine = FakeLocalEngine(listOf(LocalChatChunk.Completed(0, 0, 0L)))
        LocalAgentTurn.stream(engine, messages, emptyList(), 512, null, null).toList()
        assertNull(engine.lastRequest?.tools)
        assertEquals(512, engine.lastRequest?.maxTokens)
    }
}
