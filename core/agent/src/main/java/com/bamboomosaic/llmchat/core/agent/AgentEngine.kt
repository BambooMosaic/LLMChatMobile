package com.bamboomosaic.llmchat.core.agent

import com.bamboomosaic.llmchat.core.domain.ApiError
import com.bamboomosaic.llmchat.core.domain.ChatMessage
import com.bamboomosaic.llmchat.core.domain.LocalChatRouter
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
 *
 * 63 轮：本地模型开放——每轮模型调用前先问 [LocalChatRouter]（返回 null = 云端，行为与
 * 62 轮前逐字节一致）；返回引擎时走 [LocalAgentTurn]（本地流 + <tool_call> 块解析 → 同构
 * SseEvent），循环/工具执行/结果回传/熔断全部复用，对本地模型零特殊分支。
 * Hilt 注入非空绑定（LocalLlmModule @Binds）；JVM 测试直接构造时缺省 null = 恒云端。
 */
class AgentEngine @Inject constructor(
    private val sseClient: OpenAiSseClient,
    private val toolRegistry: ToolRegistry,
    private val localChatRouter: LocalChatRouter? = null,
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
            // 47 轮：智能体模式附加提示词（VM 按 AgentModes 解析后传入；空串 = 标准模式不附加）
            val modeSuffix = if (params.agentModePrompt.isNotBlank()) {
                "\n\n[智能体模式指令]\n" + params.agentModePrompt
            } else {
                ""
            }
            working[sysIdx] = working[sysIdx].copy(
                content = working[sysIdx].content + AGENT_PREAMBLE + skillSuffix + modeSuffix,
            )
        }

        // 39 轮：技能白名单非 null 时只声明子集给模型（模型看不到未授权工具就不会调用）
        val allowedSpecs = params.allowedTools?.let { allowed ->
            toolRegistry.specs().filter { it.name in allowed }
        } ?: toolRegistry.specs()

        val calls = mutableListOf<ToolCallInfo>()
        val recentCache = mutableMapOf<Pair<String, String>, ToolCallInfo>()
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
        var autoContinueCount = 0
        // 49 轮：预算首次触顶注入一次收尾指令，之后的轮次才允许硬停
        var budgetWrapUpSent = false
        // 51 轮：软线（预算 80%）提前收尾的「已注入」开关——只注入一次；硬线注入时也置 true
        // （收尾指令只要发过一次就不该再由软线补发），软线先触发后再超硬线则由硬线逻辑接管
        var softWrapUpSent = false
        // 50 轮：标记收尾指令已注入、下一轮是收尾轮——预算检查处据此核对「收尾轮的
        // 模型输出是否非空」，note 如实双态而非一律谎称「已完成收尾总结」
        var wrapUpRound = false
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
            var roundFinishReason: String? = null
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
                roundFinishReason = null
                roundPrompt = 0L
                roundCompletion = 0L
                roundCacheHit = 0L
                roundReasoningTokens = 0L
                try {
                    // 63 轮：本地模型路由（用户显式选中本地模型 = 明确意图，router 侧按需自动加载）。
                    // 返回 null → 云端 SSE 路径（62 轮前行为逐字节不变）；非 null → 本地流 +
                    // <tool_call> 块解析，产出与云端同构的 SseEvent（下方 when 消费零分支差异）。
                    // router 抛 LocalLlmException（自动加载失败/超时）直接落 roundError——
                    // 非限流/超时/IOException 类异常不满足重试条件，快速失败透出横幅。
                    val localEngine = localChatRouter?.activeEngine()
                    val modelEvents = if (localEngine != null) {
                        LocalAgentTurn.stream(
                            engine = localEngine,
                            messages = working,
                            tools = allowedSpecs,
                            maxTokens = params.maxTokens,
                            temperature = params.temperature,
                            topP = params.topP,
                        )
                    } else {
                        sseClient.stream(
                            baseUrl = params.baseUrl,
                            apiKey = params.apiKey,
                            model = params.model,
                            messages = working,
                            thinkingEnabled = params.thinkingEnabled,
                            // 56 轮：API 思考强度覆盖（非 null 时接管 thinking/reasoning_effort 构造）
                            thinkingEffort = params.thinkingEffort,
                            maxTokens = params.maxTokens,
                            temperature = params.temperature,
                            topP = params.topP,
                            tools = allowedSpecs,
                        )
                    }
                    modelEvents.collect { event ->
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
                            // 52 轮：工具名首片到达即透传（参数生成静默期 UI 先显示「正在调用」占位卡片）
                            is SseEvent.ToolCallPending -> emit(AgentEvent.ToolCallPending(event.name))
                            is SseEvent.Finished -> roundFinishReason = event.reason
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

            // 模型没有请求工具：检查是否为长度截断或过渡预告假结束，否则正常结束
            if (roundCalls.isEmpty()) {
                val continuePrompt = when {
                    roundFinishReason.equals("length", ignoreCase = true) &&
                        autoContinueCount < MAX_AUTO_CONTINUES -> AUTO_CONTINUE_LENGTH_PROMPT
                    looksLikeUnfinishedNarration(roundTextStr, allowedSpecs.isNotEmpty()) &&
                        autoContinueCount < MAX_AUTO_CONTINUES -> AUTO_CONTINUE_NARRATION_PROMPT
                    else -> null
                }
                if (continuePrompt != null) {
                    if (promptTokens + completionTokens > params.tokenBudget) {
                        note = "已达到 Token 预算上限（${params.tokenBudget}），自动停止"
                        break
                    }
                    autoContinueCount++
                    working += ChatMessage(
                        role = MessageRole.ASSISTANT,
                        content = roundTextStr,
                        reasoning = roundReasoning.toString().takeIf { it.isNotBlank() },
                    )
                    working += ChatMessage(
                        role = MessageRole.USER,
                        content = continuePrompt,
                    )
                    continue
                }
                // 53 轮：续推额度用尽仍未发起任何工具调用——给用户一句明确的停止原因
                // （此前静默 break，用户只看到「思考了很久啥也没干」不知道发生了什么）
                if (autoContinueCount >= MAX_AUTO_CONTINUES && note == null) {
                    note = "模型连续 $MAX_AUTO_CONTINUES 轮仅输出思考/预告，未发起任何工具调用，已自动停止。" +
                        "可尝试更明确的任务描述，或关闭深度思考后重试。"
                }
                break
            }

            // 本轮正常发起了工具调用，重置连续自动续推计数
            autoContinueCount = 0
            val wasLengthTruncated = roundFinishReason.equals("length", ignoreCase = true)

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
                    val errText = "工具名为空，无法执行"
                    val info = ToolCallInfo(call.id, call.name, call.argumentsJson, result = errText, success = false)
                    calls += info
                    val wireText = if (wasLengthTruncated) errText + TRUNCATED_TOOL_CALL_NOTICE else errText
                    appendToolResult(working, info, wireText)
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
                // 重复调用检测：自上次工作区写变更以来，同名且参数完全一致的只读调用直接复用结果（杀死循环）
                val cacheKey = call.name to call.argumentsJson
                val duplicate = recentCache[cacheKey]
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
                    ToolContext(
                        workspaceRoot = params.workspaceRoot,
                        sessionId = params.sessionId,
                        askUser = params.onAskUser,
                        sshHosts = params.sshHosts,
                        // 58 轮：有头浏览器桥——开关开启且 feature 层注入控制器时才有值；
                        // null = 无头模式（browser_read 行为与既有版本完全一致）
                        headedBrowser = params.headedBrowserEnabled.takeIf { it }?.let { params.headedBrowserBridge },
                    ),
                )
                // 49 轮：read_file 结果上限放宽到与读取上限一致（10 万字符），其余工具维持 6 千
                // 防网页/命令输出撑爆上下文；截断时附提示，模型不再需要盲猜。
                // 50 轮：模式可下发更紧的 readResultCap（AgentModes.readFileMaxCharsFor，minOf 保证不高于默认）
                val maxResultChars = if (call.name == "read_file") {
                    minOf(MAX_READ_RESULT_CHARS, params.readResultCap ?: MAX_READ_RESULT_CHARS)
                } else {
                    MAX_TOOL_RESULT_CHARS
                }
                val trimmedResult = result.output.take(maxResultChars)
                val info = ToolCallInfo(
                    id = call.id,
                    name = call.name,
                    argumentsJson = call.argumentsJson,
                    result = trimmedResult,
                    success = result.success,
                )
                calls += info
                if (result.success) {
                    if (call.name in MUTATING_TOOLS) {
                        // 工作区内容已变，之前的 read_file / list_files / run_code 缓存失效，不得复用
                        recentCache.clear()
                    } else {
                        recentCache[cacheKey] = info
                    }
                }
                val truncationNotice = if (result.output.length > maxResultChars) {
                    "\n\n[工具结果过长已截断：显示前 $maxResultChars 字符，完整共 ${result.output.length} 字符]"
                } else {
                    ""
                }
                val wireText = when {
                    !result.success && wasLengthTruncated -> trimmedResult + truncationNotice + TRUNCATED_TOOL_CALL_NOTICE
                    else -> trimmedResult + truncationNotice
                }
                appendToolResult(working, info, wireText)
                emit(AgentEvent.ToolFinished(info))
            }

            // Token 预算闸（工具轮结束后检查）——51 轮改两档：
            // 软线（预算 80%，BUDGET_SOFT_PERCENT）：提前注入一次收尾指令，把收尾点从硬线提前，
            // 省掉最后一轮的超额消耗（49 轮的收尾逻辑在这里复用）；硬线（100%）：必须停止。
            // 注：单轮本身可能大幅越界（实测单轮 71 万 > 50 万预算、溢出 42% 后才被硬线拦下），
            // 单轮越界无法预测，属设计边界（备案）——软线只能把触闸点提前，不能杜绝单轮溢出。
            // 软线触发后若继续超硬线 → 硬线逻辑接管：未发过硬线收尾则再注入一次，之后 note 双态收口。
            val usage = promptTokens + completionTokens
            if (usage > params.tokenBudget) {
                if (!budgetWrapUpSent) {
                    budgetWrapUpSent = true
                    softWrapUpSent = true // 硬线注入也算收尾已发，防软线随后重复注入
                    wrapUpRound = true
                    working += ChatMessage(
                        role = MessageRole.USER,
                        content = BUDGET_WRAP_UP_PROMPT,
                    )
                    continue
                }
                // 50 轮：如实双态。能再次走到工具轮预算闸，说明刚结束的收尾轮里模型无视
                // 收尾指令仍发了工具调用（纯文本收尾会在上方 roundCalls.isEmpty() 分支结束）；
                // 收尾轮产出过文本则沿用「已完成收尾总结」文案，全程无文本（只调工具或无输出）
                // 则如实改为「未能完成收尾总结」。收尾轮若因 length 截断走入自动续推，上方
                // 分支内的预算闸会以「自动停止」文案先停，不会多跑一轮。
                note = if (wrapUpRound && roundTextStr.isNotBlank()) {
                    "已达到 Token 预算上限（${params.tokenBudget}），已完成收尾总结后自动停止"
                } else {
                    "已达到 Token 预算上限（${params.tokenBudget}），自动停止（未能完成收尾总结）"
                }
                break
            }
            // 软线提前收尾：只触发一次（softWrapUpSent）；触发后再超硬线由上方硬线逻辑接管
            if (usage > params.tokenBudget * BUDGET_SOFT_PERCENT / 100 && !softWrapUpSent) {
                softWrapUpSent = true
                wrapUpRound = true
                working += ChatMessage(
                    role = MessageRole.USER,
                    content = BUDGET_SOFT_WRAP_UP_PROMPT,
                )
                continue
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

    companion object {
        /** 单轮模型调用最大重试次数（同普通聊天 netRetryCount=3）。 */
        private const val MAX_MODEL_RETRIES = 3

        /** 连续自动续推上限（防长度截断 / 过渡预告无限循环；一旦成功调用工具即归零）。 */
        private const val MAX_AUTO_CONTINUES = 3

        /** 单条工具结果回传给模型的长度上限（防超长网页撑爆上下文）。 */
        private const val MAX_TOOL_RESULT_CHARS = 6000

        /** 51 轮：预算软线比例（%）——累计用量达预算 80% 即注入一次提前收尾指令（见工具轮预算闸注释）。 */
        private const val BUDGET_SOFT_PERCENT = 80L

        /** read_file 结果上限（49 轮放宽到与读取上限一致；其余工具仍 6 千防上下文爆炸）。 */
        private const val MAX_READ_RESULT_CHARS = 100_000

        /**
         * 会修改工作区/外部状态或依赖会话现场的工具集合（45 轮扩充）：
         * 执行成功后清空重复调用缓存且自身永不入缓存——保证后续重读/重测看到最新内容，
         * 也防止 download_file（latest 链接内容会变）、exec_ssh/exec_termux（远程有副作用）、
         * ask_user（回答随会话变化）被「同名同参直接复用上次结果」绕过真实执行。
         */
        private val MUTATING_TOOLS = setOf(
            "create_file", "write_file", "edit_file", "delete_file",
            "download_file", "exec_ssh", "exec_termux", "create_docx", "create_xlsx", "svg_to_png", "ask_user",
            // 47 轮：DIY 工具——写技能/模式列表属于外部状态变更，不入只读缓存
            // 50 轮：delete_agent_mode 同为模式列表状态变更
            "save_skill", "save_agent_mode", "delete_agent_mode",
        )

        /** 明显完结信号：命中时视为正常最终回答，不触发过渡预告自动续推。 */
        private val COMPLETION_SIGNALS = listOf(
            "已完成",
            "做完了",
            "全部完成",
            "验证通过",
            "测试通过",
            "已交付",
            "总结如下",
            "All done",
            "Completed",
        )

        /** 过渡话术 / 步骤预告词：短文本未发工具调用且命中时视为假结束，触发自动续推。 */
        private val NARRATION_CUES = listOf(
            "第 1 步",
            "第1步",
            "第一步",
            "第 2 步",
            "第2步",
            "第二步",
            "下一步",
            "接下来我",
            "现在我来",
            "现在开始",
            "开始写入",
            "正在写入",
            "准备写入",
            "先创建",
            "先写入",
            "先读取",
            "立即创建",
            "立即写入",
            "Step 1",
            "Let me ",
            "I will now",
            "Next, I",
        )

        /**
         * 判断模型在未发起 tool_calls 时输出的文本是否像「空承诺 / 过渡预告」而非真正最终交付。
         */
        internal fun looksLikeUnfinishedNarration(text: String, hasTools: Boolean): Boolean {
            if (!hasTools) return false
            val t = text.trim()
            if (t.isEmpty()) return true
            if (t.length > 500) return false
            if (COMPLETION_SIGNALS.any { t.contains(it, ignoreCase = true) }) return false
            if (t.endsWith(':') || t.endsWith('：')) return true
            return NARRATION_CUES.any { t.contains(it, ignoreCase = true) }
        }

        /** Agent 行为说明（追加在 system 提示词末尾；中文与现有提示词体系一致）。 */
        private const val AGENT_PREAMBLE = "\n\n[智能体模式说明] 你现在处于智能体模式，可使用的工具：" +
            "web_search（联网搜索，DeepSeek 代理）、" +
            "web_read（静态抓取，速度快）/ browser_read（真实浏览器渲染，SPA/动态页面用这个；也可传工作区 path 渲染本地 HTML 做自检）、" +
            "download_file（下载网络文件到工作区，支持 GitHub raw/release 直链）、" +
            "exec_ssh（通过 SSH 在远程电脑/服务器执行命令并返回输出，需用户已配置主机）、" +
            "exec_termux（调用设备上已安装的 Termux 执行真实 Linux 命令（python/gcc/git 等），未安装时返回引导）、" +
            "create_docx / create_xlsx（生成 Word/Excel 文档到工作区，传入结构化 JSON）、" +
            "svg_to_png（把工作区 SVG 渲染成 PNG 图片）、" +
            "ask_user（任务遇到歧义/信息不足/需要用户决策时，暂停并向用户提问，等回答后继续；也可在长等待场景用于卡点确认）、" +
            "run_code（在工作区 JavaScript 沙箱中执行代码，返回 console 输出）、" +
            "create_file / write_file / edit_file（精准局部替换已有文件，修改大文件优先使用） / read_file / list_files / delete_file / search_files（工作区全文/文件名搜索，写大项目前先搜再改）（工作区文件操作，只能访问当前工作区）。" +
            "规则：写代码/开发类任务必须把文件真实写入工作区（write_file/create_file/edit_file），不要只贴在回答里；" +
            "生成简单图像：直接用 write_file/create_file 写 .svg 矢量图文件（可用 svg_to_png 转 PNG），不要尝试生成照片级图像；" +
            "写完代码后必须用 run_code 验证核心逻辑（非 JavaScript 语言先翻译成等价 JS 验证算法），" +
            "根据运行输出修正，直到验证通过再交付；交付时说明验证方式与结果；" +
            "核心自动化原则：只要任务还有任何一步未完成（文件未写完、未执行验证、验证失败未修复等），绝对不要输出最终结果、也绝对不要在不调用工具的情况下结束本轮或停下来等用户说「继续」；" +
            "禁止只输出「第 1 步：写入文件」「接下来我来测试」等过渡预告就结束本轮——凡是要执行的操作必须在同一轮直接发出 tool_calls；" +
            "只有全部步骤真实执行完毕且验证通过后，才停止调用工具并输出最终交付总结；" +
            "回答中的代码用带语言标识的 Markdown 代码块展示；" +
            "需要实时信息先 web_search、需要网页内容先 web_read，严禁编造工具结果；" +
            "遇到关键歧义（多种实现方向、缺必要参数、破坏性操作确认）优先用 ask_user 问一次再继续，不要擅自假设；提问要给出可选项；" +
            "当用户想自定义技能或智能体模式时，可用 save_skill / save_agent_mode 直接创建，创建后立即在菜单可用；" +
            "可以一次声明多个相互独立的工具调用；拿到结果后继续推理；" +
            "全部工作完成后用简洁的 Markdown 输出最终回答并简述改动。"

        /** 49 轮：预算首次触顶时注入的收尾指令（让模型总结进度与未完成项，不硬停）。 */
        private const val BUDGET_WRAP_UP_PROMPT =
            "[系统提示] Token 预算已达上限。请立即停止调用任何工具，用一段话总结：1) 已完成的内容与产物位置；" +
                "2) 尚未完成的步骤（供用户后续让你继续）。不要再发起新的操作。"

        /**
         * 51 轮：预算软线（80% = BUDGET_SOFT_PERCENT）提前收尾指令——与硬线收尾同款，
         * 仅开头改为「即将用尽」提示模型尽快收束；若文案改比例，两处需同步。
         */
        private const val BUDGET_SOFT_WRAP_UP_PROMPT =
            "[系统提示] Token 预算即将用尽（已用约 80%）。请立即停止调用任何工具，用一段话总结：1) 已完成的内容与产物位置；" +
                "2) 尚未完成的步骤（供用户后续让你继续）。不要再发起新的操作。"
        private const val AUTO_CONTINUE_LENGTH_PROMPT =
            "[系统提示] 你上一轮输出因长度上限被截断，尚未完成任务。请直接继续调用工具完成未尽工作；" +
                "对于较长文件，请先写入主体骨架，再用 edit_file 分步补充。不要重新进行长篇推理，直接行动。"

        /** 只输出计划/预告话术而未发工具调用时的内部续推提示。 */
        private const val AUTO_CONTINUE_NARRATION_PROMPT =
            "[系统提示] 你上一轮只输出了计划或过渡预告，未发出任何工具调用。请不要停在预告文字上，" +
                "立即在本轮直接发出 tool_calls 执行下一步操作；如果任务确实已经全部完成并验证通过，请给出完整的最终交付总结。" +
                "不要重新进行长篇推理，直接行动。"

        /** 长度截断导致工具参数 JSON 不完整并执行失败时，附在回传结果末尾的提醒。 */
        private const val TRUNCATED_TOOL_CALL_NOTICE =
            "\n（提示：上一轮输出因长度被截断，可能导致工具参数 JSON 不完整，请拆分写入或先写主体再用 edit_file 分步修改）"

        /** 重复调用时附在复用结果后提醒模型停止循环。 */
        private const val DUPLICATE_CALL_NOTICE =
            "\n\n[系统提示] 这是与上一次完全相同的调用（同名工具、相同参数），已直接复用上次结果。" +
                "请基于已有结果继续推进任务，不要再重复这个调用。"

        /** 39 轮：模型调用不在当前技能白名单内的工具时，回传给模型的拒绝文本。 */
        private const val TOOL_NOT_IN_SKILL_NOTICE = "该工具不在当前技能白名单内，请改用其他工具"
    }
}
