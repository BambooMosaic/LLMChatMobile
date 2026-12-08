package com.bamboomosaic.llmchat.core.agent

import com.bamboomosaic.llmchat.core.domain.ApiError
import com.bamboomosaic.llmchat.core.domain.ChatMessage
import com.bamboomosaic.llmchat.core.domain.MessageRole
import com.bamboomosaic.llmchat.core.domain.ToolCallInfo
import com.bamboomosaic.llmchat.core.network.OpenAiSseClient
import com.bamboomosaic.llmchat.core.network.SseEvent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import java.io.IOException
import javax.inject.Inject

/**
 * 37 轮（Agent 试点）：Agent 循环引擎——「调模型 → 解析 tool_calls → 执行工具 → 结果回传 → 再调模型」。
 * 与普通聊天流（ChatViewModel.launchStream）完全解耦；熔断四件套：
 * 1. 最大迭代轮次（maxIterations）
 * 2. 累计 token 预算（tokenBudget）
 * 3. 相同工具+相同参数的重复调用直接复用上次结果（杀循环）
 * 4. 协程取消（停止按钮）在每轮开始 / 每次工具执行前检查
 */
class AgentEngine @Inject constructor(
    private val sseClient: OpenAiSseClient,
    private val toolRegistry: ToolRegistry,
) {

    fun run(params: AgentRunParams): Flow<AgentEvent> = flow {
        val working = params.messages.toMutableList()
        // 追加 Agent 行为说明到首条 system 消息（不污染持久化的历史消息——working 是运行副本）
        val sysIdx = working.indexOfFirst { it.role == MessageRole.SYSTEM }
        if (sysIdx >= 0) {
            // 40 轮：多选技能——skillPrompts 逐个追加（skillNames/skillPrompts 同序一一对应，
            // 数量不一致取 min 防越界；两个列表全空则不追加任何技能标注）
            val skillCount = minOf(params.skillNames.size, params.skillPrompts.size)
            val skillSuffix = buildString {
                for (i in 0 until skillCount) {
                    val prompt = params.skillPrompts[i]
                    if (prompt.isBlank()) continue
                    append("\n\n[技能 ${i + 1}：${params.skillNames[i]}]\n")
                    append(prompt)
                }
            }
            working[sysIdx] = working[sysIdx].copy(content = working[sysIdx].content + AGENT_PREAMBLE + skillSuffix)
        }

        // 39 轮：技能白名单非 null 时只声明子集给模型（模型看不到未授权工具就不会调用）
        val allowedSpecs = params.allowedTools?.let { allowed ->
            toolRegistry.specs().filter { it.name in allowed }
        } ?: toolRegistry.specs()

        val calls = mutableListOf<ToolCallInfo>()
        val texts = mutableListOf<String>()
        val reasonings = mutableListOf<String>()
        var promptTokens = 0L
        var completionTokens = 0L
        // 38 轮：缓存命中 / 深度思考明细同步累加——聚合落库丢掉这两项会导致
        // 每日三色柱状图把 Agent 运行的缓存命中全部并进「输入」段（命中=0 的假象）
        var cacheHitTokens = 0L
        var reasoningTokens = 0L
        var note: String? = null
        var failure: AgentEvent.Failed? = null
        var round = 0
        // 41 轮：最后一轮的正文/思考（每轮成功后更新）——Done/Failed 带出，
        // VM 据此区分「中间汇报」（时间线步骤）与「最终回答」（消息正文）
        var lastRoundText = ""
        var lastRoundReasoning = ""

        while (true) {
            currentCoroutineContext().ensureActive()
            if (round >= params.maxIterations) {
                note = "已达到最大迭代轮次（${params.maxIterations}），自动停止"
                break
            }
            round++
            emit(AgentEvent.IterationStart(round))

            val roundText = StringBuilder()
            val roundReasoning = StringBuilder()
            var roundCalls: List<com.bamboomosaic.llmchat.core.network.AssembledToolCall> = emptyList()
            var roundError: Throwable? = null
            // 38 轮：usage 改为「按 attempt 暂存、流成功才并入总账」——原先直接累加，
            // 失败轮（中途断流）已收到的 usage 在重试成功后会被重复计一次
            var roundPrompt = 0L
            var roundCompletion = 0L
            var roundCacheHit = 0L
            var roundReasoningTokens = 0L

            // 单轮模型调用：网络/限流/超时自动重试（与普通聊天同口径），最多 3 次
            var attempt = 0
            while (true) {
                attempt++
                roundText.setLength(0)
                roundReasoning.setLength(0)
                roundCalls = emptyList()
                roundPrompt = 0L
                roundCompletion = 0L
                roundCacheHit = 0L
                roundReasoningTokens = 0L
                try {
                    sseClient.stream(
                        baseUrl = params.baseUrl,
                        apiKey = params.apiKey,
                        model = params.model,
                        messages = working,
                        thinkingEnabled = params.thinkingEnabled,
                        maxTokens = params.maxTokens,
                        temperature = params.temperature,
                        topP = params.topP,
                        tools = allowedSpecs,
                    ).collect { event ->
                        when (event) {
                            is SseEvent.Text -> {
                                roundText.append(event.chunk)
                                emit(AgentEvent.TextDelta(event.chunk))
                            }
                            is SseEvent.Reasoning -> {
                                roundReasoning.append(event.chunk)
                                emit(AgentEvent.ReasoningDelta(event.chunk))
                            }
                            is SseEvent.ToolCallsReady -> roundCalls = event.calls
                            is SseEvent.Usage -> {
                                roundPrompt += event.promptTokens
                                roundCompletion += event.completionTokens
                                roundCacheHit += event.cacheHitTokens
                                roundReasoningTokens += event.reasoningTokens
                                emit(
                                    AgentEvent.UsageUpdate(
                                        promptTokens = promptTokens + roundPrompt,
                                        completionTokens = completionTokens + roundCompletion,
                                        cacheHitTokens = cacheHitTokens + roundCacheHit,
                                        reasoningTokens = reasoningTokens + roundReasoningTokens,
                                    ),
                                )
                            }
                            else -> Unit
                        }
                    }
                    // 本轮流式成功：attempt 内累计并入总账（失败 attempt 的残缺 usage 随重试被丢弃，不重复计）
                    promptTokens += roundPrompt
                    completionTokens += roundCompletion
                    cacheHitTokens += roundCacheHit
                    reasoningTokens += roundReasoningTokens
                    break
                } catch (ce: CancellationException) {
                    throw ce
                } catch (e: Exception) {
                    val apiErr = ApiError.from(e.message)
                    // SSE 层把所有 HTTP 错误包装成 IOException——"HTTP 4xx"（参数/密钥/不存在等）
                    // 不可重试（重试必然再 400）；只重试限流 / 超时 / 纯网络异常
                    val httpMsg = e.message.orEmpty()
                    val isHttp4xx = httpMsg.contains("HTTP 4") && !httpMsg.contains("HTTP 408")
                    val retryable = !isHttp4xx && (
                        e is IOException ||
                            apiErr.kind == ApiError.Kind.RATE_LIMIT ||
                            apiErr.kind == ApiError.Kind.TIMEOUT
                        )
                    if (!retryable || attempt > MAX_MODEL_RETRIES) {
                        roundError = e
                        break
                    }
                    // 退避：3s → 6s → 9s（封顶 9s）
                    delay((3000L * attempt).coerceAtMost(9000L))
                }
            }

            roundError?.let { e ->
                val apiErr = ApiError.from(e.message)
                // 最终失败的这一 attempt 若已收到 usage，同样并入总账（服务端实际已计费）
                promptTokens += roundPrompt
                completionTokens += roundCompletion
                cacheHitTokens += roundCacheHit
                reasoningTokens += roundReasoningTokens
                failure = AgentEvent.Failed(
                    message = apiErr.raw?.ifBlank { null } ?: e.message ?: e.javaClass.simpleName,
                    text = texts.joinToString("\n\n"),
                    reasoning = reasonings.joinToString("\n"),
                    calls = calls.toList(),
                    promptTokens = promptTokens,
                    completionTokens = completionTokens,
                    cacheHitTokens = cacheHitTokens,
                    reasoningTokens = reasoningTokens,
                    finalText = lastRoundText,
                    finalReasoning = lastRoundReasoning,
                )
                break
            }

            val roundTextStr = roundText.toString()
            if (roundTextStr.isNotBlank()) texts += roundTextStr
            if (roundReasoning.isNotBlank()) reasonings += roundReasoning.toString()
            // 41 轮：本轮成功，记为「最后一轮」产物（失败轮残缺内容不更新）
            lastRoundText = roundTextStr
            lastRoundReasoning = roundReasoning.toString()

            // 模型没有请求工具 → 最终回答，任务结束
            if (roundCalls.isEmpty()) break

            // 工具轮：assistant(tool_calls + 结果) 入上下文——wire 层会把 toolCalls 展开为
            // assistant + 每个调用的 tool 消息，因此不要再追加独立 TOOL 行（否则 tool 消息翻倍，
            // 服务端报 "tool must follow tool_calls"，37 轮排查实锤）
            working += ChatMessage(
                role = MessageRole.ASSISTANT,
                content = roundTextStr,
                reasoning = roundReasoning.toString().takeIf { it.isNotBlank() },
                toolCalls = roundCalls.map { ToolCallInfo(id = it.id, name = it.name, argumentsJson = it.argumentsJson) },
            )
            for (call in roundCalls) {
                currentCoroutineContext().ensureActive()
                if (call.name.isBlank()) {
                    // 极端兜底：分片拼装出空工具名（厂商异常流）——作为失败结果回传，不中断循环
                    val info = ToolCallInfo(call.id, call.name, call.argumentsJson, result = "工具名为空，无法执行", success = false)
                    calls += info
                    appendToolResult(working, info, "工具名为空，无法执行")
                    emit(AgentEvent.ToolFinished(info))
                    continue
                }
                // 39 轮：技能白名单双重约束第二层——模型越权调用未声明工具（幻觉/无视子集声明）时
                // 不执行，直接以失败结果回传，让模型改用白名单内的工具
                if (params.allowedTools != null && call.name !in params.allowedTools) {
                    val info = ToolCallInfo(call.id, call.name, call.argumentsJson, result = TOOL_NOT_IN_SKILL_NOTICE, success = false)
                    calls += info
                    appendToolResult(working, info, TOOL_NOT_IN_SKILL_NOTICE)
                    emit(AgentEvent.ToolStarted(info))
                    emit(AgentEvent.ToolFinished(info))
                    continue
                }
                // 重复调用检测：与上一次调用同名且参数一致 → 直接复用结果并提醒模型（杀死循环）
                val duplicate = calls.lastOrNull {
                    it.name == call.name && it.argumentsJson == call.argumentsJson && it.success == true
                }
                if (duplicate != null) {
                    val info = ToolCallInfo(call.id, call.name, call.argumentsJson, duplicate.result, true)
                    calls += info
                    appendToolResult(working, info, (duplicate.result ?: "") + DUPLICATE_CALL_NOTICE)
                    emit(AgentEvent.ToolStarted(info))
                    emit(AgentEvent.ToolFinished(info))
                    continue
                }

                emit(AgentEvent.ToolStarted(ToolCallInfo(call.id, call.name, call.argumentsJson)))
                val result = toolRegistry.execute(
                    call.name,
                    call.argumentsJson,
                    ToolContext(workspaceRoot = params.workspaceRoot, sessionId = params.sessionId),
                )
                val info = ToolCallInfo(
                    id = call.id,
                    name = call.name,
                    argumentsJson = call.argumentsJson,
                    result = result.output.take(MAX_TOOL_RESULT_CHARS),
                    success = result.success,
                )
                calls += info
                appendToolResult(working, info, info.result ?: "")
                emit(AgentEvent.ToolFinished(info))
            }

            // Token 预算闸（工具轮结束后检查，下一轮不再发起）
            if (promptTokens + completionTokens > params.tokenBudget) {
                note = "已达到 Token 预算上限（${params.tokenBudget}），自动停止"
                break
            }
        }

        val finalText = texts.joinToString("\n\n")
        val finalReasoning = reasonings.joinToString("\n")
        failure?.let {
            emit(
                AgentEvent.Failed(
                    message = it.message,
                    text = it.text,
                    reasoning = it.reasoning,
                    calls = calls.toList(),
                    promptTokens = it.promptTokens,
                    completionTokens = it.completionTokens,
                    finalText = it.finalText,
                    finalReasoning = it.finalReasoning,
                ),
            )
            return@flow
        }
        emit(
            AgentEvent.Done(
                text = finalText,
                reasoning = finalReasoning,
                calls = calls.toList(),
                note = note,
                promptTokens = promptTokens,
                completionTokens = completionTokens,
                cacheHitTokens = cacheHitTokens,
                reasoningTokens = reasoningTokens,
                finalText = lastRoundText,
                finalReasoning = lastRoundReasoning,
            ),
        )
    }

    /**
     * 把执行结果写回 working 中最后一条带 toolCalls 的 assistant 消息（按 tool_call id 匹配）。
     * wire 层据此展开 tool 消息；[wireText] 允许与持久化结果不同（重复调用时附提醒文本）。
     */
    private fun appendToolResult(
        working: MutableList<ChatMessage>,
        info: ToolCallInfo,
        wireText: String,
    ) {
        val idx = working.indexOfLast { it.role == MessageRole.ASSISTANT && it.toolCalls.isNotEmpty() }
        if (idx < 0) return
        val assistant = working[idx]
        working[idx] = assistant.copy(
            toolCalls = assistant.toolCalls.map { c ->
                if (c.id == info.id) c.copy(result = wireText, success = info.success) else c
            },
        )
    }

    private companion object {
        /** 单轮模型调用最大重试次数（同普通聊天 netRetryCount=3）。 */
        const val MAX_MODEL_RETRIES = 3

        /** 单条工具结果回传给模型的长度上限（防超长网页撑爆上下文）。 */
        const val MAX_TOOL_RESULT_CHARS = 6000

        /** Agent 行为说明（追加在 system 提示词末尾；中文与现有提示词体系一致）。 */
        const val AGENT_PREAMBLE = "\n\n[智能体模式说明] 你现在处于智能体模式，可使用的工具：" +
            "web_search（联网搜索，DeepSeek 代理）、" +
            "web_read（静态抓取，速度快）/ browser_read（真实浏览器渲染，SPA/动态页面用这个）、" +
            "run_code（在工作区 JavaScript 沙箱中执行代码，返回 console 输出）、" +
            "create_file / write_file / read_file / list_files / delete_file（工作区文件操作，只能访问当前工作区）。" +
            "规则：写代码/开发类任务必须把文件真实写入工作区（write_file/create_file），不要只贴在回答里；" +
            "写完代码后必须用 run_code 验证核心逻辑（非 JavaScript 语言先翻译成等价 JS 验证算法），" +
            "根据运行输出修正，直到验证通过再交付；交付时说明验证方式与结果；" +
            "回答中的代码用带语言标识的 Markdown 代码块展示；" +
            "需要实时信息先 web_search、需要网页内容先 web_read，严禁编造工具结果；" +
            "可以一次声明多个相互独立的工具调用；拿到结果后继续推理；" +
            "全部工作完成后用简洁的 Markdown 输出最终回答并简述改动。"

        /** 重复调用时附在复用结果后提醒模型停止循环。 */
        const val DUPLICATE_CALL_NOTICE =
            "\n\n[系统提示] 这是与上一次完全相同的调用（同名工具、相同参数），已直接复用上次结果。" +
                "请基于已有结果继续推进任务，不要再重复这个调用。"

        /** 39 轮：模型调用不在当前技能白名单内的工具时，回传给模型的拒绝文本。 */
        const val TOOL_NOT_IN_SKILL_NOTICE = "该工具不在当前技能白名单内，请改用其他工具"
    }
}
