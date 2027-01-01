package com.bamboomosaic.llmchat.core.agent

import com.bamboomosaic.llmchat.core.domain.LocalChatRequest
import com.bamboomosaic.llmchat.core.domain.LocalChatChunk
import com.bamboomosaic.llmchat.core.domain.LocalLlmEngine
import com.bamboomosaic.llmchat.core.domain.LocalToolSpec
import com.bamboomosaic.llmchat.core.network.AssembledToolCall
import com.bamboomosaic.llmchat.core.network.SseEvent
import com.bamboomosaic.llmchat.core.network.ToolSpec
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * 63 轮：本地模型（llama.cpp）智能体路径的 `<tool_call>` 块解析器（纯 JVM，可单测）。
 *
 * Qwen3 等模型的工具调用约定：文本流中输出
 * `<tool_call>{"name":"create_file","arguments":{...}}</tool_call>`
 * （可连续多个块，块外文本为叙述）。本解析器增量喂入 token 片段：
 * - 块外文本即时透传（局部疑似开标签的后缀先扣留，避免把 `<tool_c` 漏进正文）；
 * - 块完整后解析 JSON → [ParsedPiece.ToolCall]；解析失败（残缺 JSON / 名称为空）→
 *   原样当普通文本透传（Agent 循环按无工具轮走，绝不因解析失败崩溃）；
 * - 流结束仍未闭合的块 → 整块原样当文本（flush）。
 */
internal class ToolCallBlockParser {

    /** 解析产物：块外文本 或 一个完整解析成功的工具调用。 */
    sealed interface Piece {
        data class Text(val text: String) : Piece

        /** [argumentsJson] 恒为合法 JSON（对象或字符串原样）。 */
        data class ToolCall(val name: String, val argumentsJson: String) : Piece
    }

    private companion object {
        const val OPEN = "<tool_call>"
        const val CLOSE = "</tool_call>"

        private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    }

    /** 当前状态：null = 正文态；非 null = 块内累积缓冲。 */
    private var blockBuffer: StringBuilder? = null

    /** 正文态的扣留缓冲（可能包含开标签前缀的尾部）。 */
    private val textHold = StringBuilder()

    /**
     * 喂入一个增量片段，返回本片段产生的解析产物（可能为空/多个）。
     * [piece] 允许为任意长度（token 片或整段），多字节 UTF-8 由上游引擎保证完整性。
     */
    fun feed(piece: String): List<Piece> {
        if (piece.isEmpty()) return emptyList()
        val out = mutableListOf<Piece>()
        var rest = piece
        if (blockBuffer != null) {
            // 块内：累积并寻找闭合标签（扣留疑似闭合前缀）
            blockBuffer!!.append(rest)
            rest = ""
            drainBlock(out)
        } else {
            textHold.append(rest)
            drainText(out)
        }
        return out
    }

    /** 流结束：冲刷扣留缓冲与未闭合块（未闭合块原样当文本）。 */
    fun flush(): List<Piece> {
        val out = mutableListOf<Piece>()
        val block = blockBuffer
        if (block != null) {
            // 未闭合块：原样当文本（含开标签）
            out += Piece.Text(OPEN + block.toString())
            blockBuffer = null
        }
        if (textHold.isNotEmpty()) {
            out += Piece.Text(textHold.toString())
            textHold.setLength(0)
        }
        return out
    }

    /** 正文态处理：透传安全前缀，扣留疑似 `<tool_call>` 前缀的尾部。 */
    private fun drainText(out: MutableList<Piece>) {
        val held = textHold.toString()
        // 完整开标签：透传之前的正文，进入块态
        val openIdx = held.indexOf(OPEN)
        if (openIdx >= 0) {
            if (openIdx > 0) out += Piece.Text(held.substring(0, openIdx))
            textHold.setLength(0)
            blockBuffer = StringBuilder(held.substring(openIdx + OPEN.length))
            drainBlock(out)
            return
        }
        // 无完整开标签：找到可成为 OPEN 前缀的最长尾部扣留
        var keep = 0
        val maxKeep = minOf(held.length, OPEN.length - 1)
        for (k in maxKeep downTo 1) {
            if (held.regionEndsMatch(OPEN, k)) {
                keep = k
                break
            }
        }
        val cut = held.length - keep
        if (cut > 0) {
            out += Piece.Text(held.substring(0, cut))
            textHold.setLength(0)
            if (keep > 0) textHold.append(held.substring(cut))
        }
    }

    /** 块内处理：寻找闭合标签；闭合即解析，失败原样当文本。 */
    private fun drainBlock(out: MutableList<Piece>) {
        val buf = blockBuffer ?: return
        val held = buf.toString()
        val closeIdx = held.indexOf(CLOSE)
        if (closeIdx < 0) {
            // 未闭合：全量留盘继续等（块内不透传，无需扣留前缀计算）
            return
        }
        // 完整块：解析（失败原样当文本）
        val raw = held.substring(0, closeIdx)
        val after = held.substring(closeIdx + CLOSE.length)
        blockBuffer = null
        val piece = parseBlock(raw)
        if (piece != null) {
            out += piece
        } else {
            out += Piece.Text(OPEN + raw + CLOSE)
        }
        // 闭合标签后的残余回到正文态继续处理
        textHold.append(after)
        drainText(out)
    }

    /** 块内 JSON 解析：name 非空即成；arguments 支持对象/字符串/缺失（→"{}"）。 */
    private fun parseBlock(raw: String): Piece.ToolCall? {
        val obj = runCatching { json.parseToJsonElement(raw.trim()) as? JsonObject }.getOrNull()
            ?: return null
        val name = (obj["name"] as? JsonPrimitive)?.content?.trim().orEmpty()
        if (name.isBlank()) return null
        val args = when (val a = obj["arguments"] ?: obj["parameters"]) {
            is JsonObject -> a.toString()
            is JsonPrimitive -> a.content.ifBlank { "{}" }
            else -> "{}"
        }
        return Piece.ToolCall(name, args)
    }

    /** held 末尾 k 个字符是否为 tag 的前缀。 */
    private fun String.regionEndsMatch(tag: String, k: Int): Boolean =
        this.substring(this.length - k) == tag.substring(0, k)
}

/**
 * 63 轮：本地引擎一轮 → 与云端 SseEvent 同构的事件流（AgentEngine 循环零改动消费）。
 *
 * 事件顺序对齐云端：Text/Reasoning 流中即时发射；块完整后 ToolCallPending（UI「正在调用」
 * 占位与云端一致）→ 流末 Usage → ToolCallsReady → Finished（有调用 = "tool_calls"）。
 * 工具 id 用 call_0..N 顺序生成（同轮内唯一即可，引擎按 id 回填结果）。
 */
internal object LocalAgentTurn {

    /** 本地一轮生成 → SseEvent 流。调用前提：引擎 Ready（router 已保证）。 */
    fun stream(
        engine: LocalLlmEngine,
        messages: List<com.bamboomosaic.llmchat.core.domain.ChatMessage>,
        tools: List<ToolSpec>,
        maxTokens: Int?,
        temperature: Float?,
        topP: Float?,
    ): Flow<SseEvent> = flow {
        val request = LocalChatRequest(
            messages = messages,
            maxTokens = maxTokens,
            temperature = temperature,
            topP = topP,
            // 空白名单（白名单过滤后无工具）→ null = 引擎走 62 轮普通渲染路径（不带 tools 键）
            tools = tools.takeIf { it.isNotEmpty() }
                ?.map { LocalToolSpec(it.name, it.description, it.parameters.toString()) },
        )
        val parser = ToolCallBlockParser()
        val calls = mutableListOf<AssembledToolCall>()
        var promptTokens = 0L
        var completionTokens = 0L
        engine.stream(request).collect { chunk ->
            when (chunk) {
                is LocalChatChunk.Delta -> parser.feed(chunk.text).forEach { piece ->
                    when (piece) {
                        is ToolCallBlockParser.Piece.Text -> emit(SseEvent.Text(piece.text))
                        is ToolCallBlockParser.Piece.ToolCall -> {
                            emit(SseEvent.ToolCallPending(piece.name))
                            calls += AssembledToolCall(
                                id = "call_${calls.size}",
                                name = piece.name,
                                argumentsJson = piece.argumentsJson,
                            )
                        }
                    }
                }
                is LocalChatChunk.Reasoning -> emit(SseEvent.Reasoning(chunk.chunk))
                is LocalChatChunk.Completed -> {
                    promptTokens = chunk.promptTokens.toLong()
                    completionTokens = chunk.completionTokens.toLong()
                }
            }
        }
        parser.flush().forEach { piece ->
            when (piece) {
                is ToolCallBlockParser.Piece.Text -> emit(SseEvent.Text(piece.text))
                is ToolCallBlockParser.Piece.ToolCall -> {
                    emit(SseEvent.ToolCallPending(piece.name))
                    calls += AssembledToolCall(
                        id = "call_${calls.size}",
                        name = piece.name,
                        argumentsJson = piece.argumentsJson,
                    )
                }
            }
        }
        // 顺序对齐云端 SSE：Usage → ToolCallsReady → Finished
        emit(SseEvent.Usage(promptTokens = promptTokens, completionTokens = completionTokens))
        if (calls.isNotEmpty()) emit(SseEvent.ToolCallsReady(calls.toList()))
        emit(SseEvent.Finished(if (calls.isNotEmpty()) "tool_calls" else "stop"))
    }
}
