package com.bamboomosaic.llmchat.core.network

import com.bamboomosaic.llmchat.core.domain.ChatMessage
import com.bamboomosaic.llmchat.core.domain.MessageRole
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/** 37 轮（Agent 试点）：一条拼装完成的工具调用（流式分片在客户端内部按 index 聚合后交付）。 */
data class AssembledToolCall(
    val id: String,
    val name: String,
    val argumentsJson: String,
)

/** 37 轮（Agent 试点）：发给模型的工具声明（OpenAI function calling 格式）。 */
class ToolSpec(
    val name: String,
    val description: String,
    /** JSON Schema 形式的参数定义（已解析的 JsonElement，序列化时内联）。 */
    val parameters: JsonElement,
)

/** network 层内部事件；data 层把 Text 发射给 UI、把 Usage 写入 Room。 */
sealed interface SseEvent {
    data class Text(val chunk: String) : SseEvent

    /** 推理模型的思考内容（reasoning_content）；当前只用于兜底，不直接展示。 */
    data class Reasoning(val chunk: String) : SseEvent

    /** 联网搜索：一次搜索类工具调用开始（DeepSeek server_tool_event）。 */
    data object SearchStarted : SseEvent

    /** 联网搜索：一次搜索类工具调用完成，携带本次返回的网页结果条数。 */
    data class SearchCompleted(val pageCount: Int) : SseEvent

    /**
     * 52 轮：某个工具调用的名字首片已到达（参数 JSON 仍在流式生成中）——聚合期间原本完全静默，
     * 此事件让 UI 在模型生成参数的长静默窗内就能显示「正在调用 name」。每个 buffer 只发一次，
     * 名字与最终 ToolCallsReady 中对应调用的 name 一致。
     */
    data class ToolCallPending(val name: String) : SseEvent

    /** 37 轮（Agent 试点）：finish_reason=tool_calls——模型请求执行工具，携带拼装完成的全部调用。 */
    data class ToolCallsReady(val calls: List<AssembledToolCall>) : SseEvent

    /** 37 轮（Agent 试点）：流结束时的 finish_reason（"stop"/"tool_calls"/"length"…；无则为 null）。 */
    data class Finished(val reason: String?) : SseEvent

    data class Usage(
        val promptTokens: Long,
        val completionTokens: Long,
        /** 20 轮：prompt 中命中缓存的 token 数（DeepSeek 顶层字段或 GLM/OpenAI 嵌套 cached_tokens，取较大值）。 */
        val cacheHitTokens: Long = 0,
        /** 22 轮：深度思考消耗的 token 数（completion_tokens_details.reasoning_tokens；无则为 0）。 */
        val reasoningTokens: Long = 0,
    ) : SseEvent
}

@Serializable
private data class ChatRequestDto(
    val model: String,
    val messages: List<MessageDto>,
    val stream: Boolean = true,
    @SerialName("stream_options") val streamOptions: StreamOptionsDto = StreamOptionsDto(),
    @SerialName("max_tokens") val maxTokens: Int? = null,
    // DeepSeek 系：thinking.type = enabled/disabled。只在开启时才发送，
    // 关闭时不带该字段——部分厂商不认识它会报 400，另一些会因此切进推理通道。
    @SerialName("thinking") val thinking: ThinkingDto? = null,
    // OpenAI 系：reasoning_effort
    @SerialName("reasoning_effort") val reasoningEffort: String? = null,
    // 工具声明：联网搜索（DeepSeek 服务端工具，无 function）或 Agent 的 function calling
    val tools: List<ToolDefDto>? = null,
    // 37 轮：Agent 工具调用模式固定 auto（模型自行决定是否调用）
    @SerialName("tool_choice") val toolChoice: String? = null,
    // 模式绑定的采样参数（模式体系注入；null = 不发，用服务端默认）
    val temperature: Double? = null,
    @SerialName("top_p") val topP: Double? = null,
)

/** 服务端工具（deepseek_web_search）不带 function；Agent 的 function 工具必带。 */
@Serializable
private data class ToolDefDto(val type: String, val function: FunctionDefDto? = null)

@Serializable
private data class FunctionDefDto(
    val name: String,
    val description: String,
    val parameters: JsonElement,
)

/** DeepSeek/智谱系思考开关（thinking.type）。56 轮起 internal：[OpenAiSseClient.thinkingParamsFor] 的返回类型。 */
@Serializable
internal data class ThinkingDto(val type: String)

@Serializable
private data class StreamOptionsDto(
    @SerialName("include_usage") val includeUsage: Boolean = true,
)

/** 回传消息：assistant 带 tool_calls 时展开；TOOL 角色带 tool_call_id。 */
@Serializable
private data class MessageDto(
    val role: String,
    val content: JsonElement,
    // 37 轮：思考模型多轮工具调用要求回传上一轮 assistant 的 reasoning_content（DeepSeek 服务端校验）
    @SerialName("reasoning_content") val reasoningContent: String? = null,
    @SerialName("tool_calls") val toolCalls: List<ToolCallOutDto>? = null,
    @SerialName("tool_call_id") val toolCallId: String? = null,
)

@Serializable
private data class ToolCallOutDto(
    val id: String,
    val type: String = "function",
    val function: FunctionOutDto,
)

@Serializable
private data class FunctionOutDto(val name: String, val arguments: String)

@Serializable
private data class StreamChunkDto(
    val choices: List<ChoiceDto> = emptyList(),
    val usage: UsageDto? = null,
)

@Serializable
private data class ChoiceDto(
    val delta: DeltaDto = DeltaDto(),
    // 37 轮：finish_reason（"stop" / "tool_calls" / "length"…）
    @SerialName("finish_reason") val finishReason: String? = null,
    // DeepSeek 联网搜索事件（与 delta 并列的扩展字段），结构不定，手动解析
    @SerialName("server_tool_event") val serverToolEvent: JsonElement? = null,
)

@Serializable
private data class DeltaDto(
    @SerialName("content") val content: String? = null,
    @SerialName("reasoning_content") val reasoningContent: String? = null,
    // 37 轮：工具调用流式分片（按 index 拼装 id/name/arguments）
    @SerialName("tool_calls") val toolCalls: List<ToolCallDeltaDto>? = null,
)

@Serializable
private data class ToolCallDeltaDto(
    val index: Int = 0,
    val id: String? = null,
    val function: FunctionDeltaDto? = null,
)

@Serializable
private data class FunctionDeltaDto(
    val name: String? = null,
    val arguments: String? = null,
)

    @Serializable
    private data class UsageDto(
        @SerialName("prompt_tokens") val promptTokens: Long = 0,
        @SerialName("completion_tokens") val completionTokens: Long = 0,
        // DeepSeek 系：缓存命中与未命中拆分（顶层字段；实测 GLM 等厂商无此字段，默认 0）
        @SerialName("prompt_cache_hit_tokens") val cacheHitTokens: Long = 0,
        @SerialName("prompt_cache_miss_tokens") val cacheMissTokens: Long = 0,
        // OpenAI 嵌套格式缓存命中：GLM（智谱）实测只返回 usage.prompt_tokens_details.cached_tokens，
        // 无顶层 prompt_cache_hit_tokens——两种格式取较大值，兼容两家
        @SerialName("prompt_tokens_details") val promptTokensDetails: PromptDetailsDto? = null,
        // 22 轮：深度思考 token 明细（OpenAI/DeepSeek 系返回，其他厂商无此字段）
        @SerialName("completion_tokens_details") val completionTokensDetails: CompletionDetailsDto? = null,
    )

    @Serializable
    private data class PromptDetailsDto(
        @SerialName("cached_tokens") val cachedTokens: Long = 0,
    )

    @Serializable
    private data class CompletionDetailsDto(
        @SerialName("reasoning_tokens") val reasoningTokens: Long = 0,
    )

/** 非流式响应（服务端忽略 stream 参数时的兜底格式）。 */
@Serializable
private data class NonStreamResponseDto(
    val choices: List<NonStreamChoiceDto> = emptyList(),
)

@Serializable
private data class NonStreamChoiceDto(
    val message: NonStreamMessageDto = NonStreamMessageDto(),
)

@Serializable
private data class NonStreamMessageDto(
    val content: String? = null,
    @SerialName("tool_calls") val toolCalls: List<ToolCallOutDto>? = null,
)

/**
 * 手写 OkHttp SSE 客户端，调用 OpenAI 兼容的 /v1/chat/completions。
 * 无状态：所有配置通过参数传入；以 SseEvent 流发射文本片段与最终 usage。
 */
class OpenAiSseClient(
    // 34 轮：读超时放宽到 180s——默认 OkHttpClient 读超时 10s，深度思考模型首 token 前、
    // 联网搜索服务端检索期间常有超长静默，10s 会把正常请求误杀为超时（重试也必然再超时）；
    // callTimeout 默认 0（不限总时长），流式回复可持续任意分钟不受影响
    private val okHttpClient: OkHttpClient = OkHttpClient.Builder()
        .readTimeout(180, java.util.concurrent.TimeUnit.SECONDS)
        .build(),
    // encodeDefaults 必须为 true：否则 stream / stream_options 这类"带默认值的字段"会被
    // 序列化时省略，服务端收到普通请求并返回整段 JSON（无 data: 行），流式解析拿不到任何内容。
    // explicitNulls = false：避免把 thinking/max_tokens 的 null 也发给服务端（部分厂商会报 400）。
    private val json: Json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        explicitNulls = false
    },
) {
    fun stream(
        baseUrl: String,
        apiKey: String,
        model: String,
        messages: List<ChatMessage>,
        thinkingEnabled: Boolean = false,
        // 56 轮：API 思考强度（off/low/medium/high）——非 null 时接管 thinking/reasoning_effort 构造；
        // null = 跟随默认不发任何思考参数（走 thinkingEnabled 既有策略，行为逐字不变）
        thinkingEffort: String? = null,
        maxTokens: Int? = null,
        searchEnabled: Boolean = false,
        temperature: Float? = null,
        topP: Float? = null,
        // 37 轮（Agent 试点）：function calling 工具声明；非空时 tool_choice=auto
        tools: List<ToolSpec>? = null,
        // 50 轮：流停滞看门狗上限——搜索代理（DeepSeek 服务端搜索阶段可静默超 60s）传长一点
        stallTimeoutMs: Long = STALL_TIMEOUT_MS,
    ): Flow<SseEvent> = callbackFlow {
        // 各厂商"深度思考"参数不同：DeepSeek 用 thinking.type，OpenAI 系用 reasoning_effort。
        // 注意：DeepSeek 默认就会思考（不传也会返回 reasoning_content），
        // 因此必须显式发 disabled 才能真正关闭；其他厂商不发该字段，避免不认参数报 400。
        val isDeepSeek = baseUrl.contains("deepseek", ignoreCase = true)
        // 51 轮：智谱 GLM 同样支持 thinking.type 开关——此前关闭思考时不发任何参数，
        // GLM 默认开启思考白耗 token（真机 e2e 实测：请求带 thinking=false 但仍返回思考块）
        val isZhipu = baseUrl.contains("bigmodel", ignoreCase = true) ||
            baseUrl.contains("zhipu", ignoreCase = true)
        // 工具声明合并：Agent function 工具优先；联网搜索仅 DeepSeek 原生支持。
        // Agent 模式不带服务端搜索工具（搜索能力由 web_read 工具替代，避免两个 tools 语义打架）。
        val toolDefs = buildList {
            tools?.forEach { spec ->
                add(ToolDefDto("function", FunctionDefDto(spec.name, spec.description, spec.parameters)))
            }
            if (tools.isNullOrEmpty() && searchEnabled && isDeepSeek) {
                add(ToolDefDto("deepseek_web_search"))
            }
        }
        // 56 轮：API 思考强度——非 null 时完全接管 thinking/reasoning_effort 的构造（覆盖 thinkingEnabled
        // 老策略）；null 时 thinkingOverride 为 null，elvis 落回下方原表达式，既有行为逐字不变。
        // 空白串按契约外异常输入兜底为 null（不发参数），防止 reasoning_effort:"" 空串被序列化出去报 400。
        val thinkingOverride = thinkingEffort
            ?.takeIf { it.isNotBlank() }
            ?.let { thinkingParamsFor(it, isDeepSeek, isZhipu) }
        val payload = ChatRequestDto(
            model = model,
            messages = messages.flatMap { it.toWireDtos() },
            // 显式传，不依赖默认值（默认值在 encodeDefaults=false 时会被省略）
            stream = true,
            streamOptions = StreamOptionsDto(includeUsage = true),
            maxTokens = maxTokens,
            thinking = thinkingOverride?.first
                ?: if (isDeepSeek || isZhipu) {
                    ThinkingDto(if (thinkingEnabled) "enabled" else "disabled")
                } else {
                    null
                },
            reasoningEffort = thinkingOverride?.second
                ?: if (thinkingEnabled && !isDeepSeek) "high" else null,
            tools = toolDefs.takeIf { it.isNotEmpty() },
            toolChoice = if (!tools.isNullOrEmpty()) "auto" else null,
            // 模式绑定的采样参数（Float -> Double 序列化）
            temperature = temperature?.toDouble(),
            topP = topP?.toDouble(),
        )
        val body = json.encodeToString(payload).toRequestBody(JSON_MEDIA_TYPE)
        // 37 轮诊断：Agent 请求的消息序列（role + tool_calls 数量），用于定位服务端 400
        if (!tools.isNullOrEmpty()) {
            println(
                "[SSE] payload roles=" + payload.messages.joinToString(",") { dto ->
                    dto.role + (dto.toolCalls?.let { tc -> "(tc=${tc.size})" } ?: "") + (dto.toolCallId?.let { "(id)" } ?: "")
                },
            )
        }
        // baseUrl 约定已包含版本段（如 https://api.openai.com/v1），这里只拼 /chat/completions，
        // 避免出现 /v1/v1/chat/completions。
        val endpoint = "${baseUrl.trimEnd('/')}/chat/completions"
        val request = Request.Builder()
            .url(endpoint)
            .header("Authorization", "Bearer $apiKey")
            .header("Content-Type", "application/json")
            .post(body)
            .build()

        val call = okHttpClient.newCall(request)
        // 50 轮：停滞看门狗开关。onResponse 读循环与 awaitClose 跨线程共享，局部变量不能标 @Volatile，
        // 用 AtomicBoolean 保证可见性；置 false 后看门狗线程在下一个轮询周期（≤5s）自行退出。
        val stallWatchdogActive = AtomicBoolean(true)
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                close(e)
            }

            override fun onResponse(call: Call, response: Response) {
                response.use { resp ->
                    println("[SSE] ${resp.code} $endpoint model=$model thinking=$thinkingEnabled effort=$thinkingEffort maxTokens=$maxTokens temp=$temperature topP=$topP tools=${tools?.size ?: 0}")
                    if (!resp.isSuccessful) {
                        val errBody = runCatching { resp.body?.string() }.getOrNull()
                        println("[SSE] error body=${errBody?.take(500)}")
                        // 34 轮：服务端错误体（欠费/模型不存在/上下文超限的具体原因）拼进异常消息，
                        // 原先只给 "HTTP 4xx: 短语"，用户与 ApiError 都拿不到可操作的提示
                        val detail = errBody?.take(300)?.trim()?.takeIf { it.isNotEmpty() }
                        close(IOException("HTTP ${resp.code}: ${resp.message}" + (detail?.let { " - $it" } ?: "")))
                        return
                    }
                    val source = resp.body?.source()
                    if (source == null) {
                        close(IOException("Empty response body"))
                        return
                    }
                    // 50 轮：流停滞看门狗——真机实测 DeepSeek 高峰期服务端中途停止吐字，OkHttp 180s
                    // 读超时触发前用户界面"光标冻结"最长 3 分钟。60s 未收到任何 SSE 事件（含心跳/
                    // 注释行）即主动 cancel，令阻塞读抛 IOException → 引擎既有重试链（3 次、
                    // 3s/6s/9s 退避）自动恢复。流式与非流式兜底（rawFallback）走同一阻塞读循环，一并生效；
                    // 深度思考会持续发 reasoning delta 每条都刷新计时，不会误杀正常长静默。
                    val lastEventNanos = AtomicLong(System.nanoTime())
                    val watchdogFired = AtomicBoolean(false)
                    val watchdog = Thread({
                        while (stallWatchdogActive.get()) {
                            try {
                                Thread.sleep(STALL_POLL_INTERVAL_MS)
                            } catch (_: InterruptedException) {
                                break
                            }
                            if (!stallWatchdogActive.get()) break
                            val idleMs = (System.nanoTime() - lastEventNanos.get()) / 1_000_000
                            if (idleMs >= stallTimeoutMs) {
                                println("[SSE] 流停滞 ${idleMs}ms 无事件，主动取消以触发重试")
                                watchdogFired.set(true)
                                runCatching { call.cancel() }
                                break
                            }
                        }
                    }, "llmchat-sse-stall-watchdog").apply { isDaemon = true; start() }
                    try {
                        // 用 trySend 的返回值判断下游是否已关闭，避免使用 DelicateCoroutinesApi 的 isClosedForSend
                        var sawDataLine = false
                        var emittedText = false
                        var lastFinishReason: String? = null
                        // 37 轮：工具调用分片拼装缓存（index → id/name/arguments）
                        val toolCallBuffers = LinkedHashMap<Int, ToolCallBuffer>()
                        // 兜底：若服务端忽略了 stream 参数、直接返回整段 JSON，则缓存原文用于解析
                        val rawFallback = StringBuilder()

                        loop@ while (true) {
                            val line = source.readUtf8Line() ?: break@loop
                            // 50 轮：收到任何一行（data: 行、事件间空行、注释心跳行）都算流活跃，刷新停滞计时；
                            // 放在 DATA_PREFIX 判定之前，保证注释行心跳也能续命
                            lastEventNanos.set(System.nanoTime())
                            if (!line.startsWith(DATA_PREFIX)) {
                                // 34 轮：非流式兜底缓存上限 64KB→2MB——CJK 全转义后长回复轻松超 64KB，
                                // 截断的 JSON 解析必败，表现为凭空出现"空回复"
                                if (!sawDataLine && rawFallback.length < 2_000_000) {
                                    rawFallback.append(line).append('\n')
                                }
                                continue@loop
                            }
                            sawDataLine = true
                            val data = line.removePrefix(DATA_PREFIX).trim()
                            if (data == DONE_TOKEN) break@loop
                            if (data.isEmpty()) continue@loop

                            // 单条 chunk 解析失败不应中断整条流（不同厂商会追加自有字段）
                            val chunk = try {
                                json.decodeFromString<StreamChunkDto>(data)
                            } catch (e: Exception) {
                                println("[SSE] decode failed: ${e.message} | data=${data.take(300)}")
                                continue@loop
                            }

                            // usage chunk：choices 为空、usage 非空
                            chunk.usage?.let { usage ->
                                val sent = trySend(
                                    SseEvent.Usage(
                                        promptTokens = usage.promptTokens,
                                        completionTokens = usage.completionTokens,
                                        // 缓存命中双格式取较大值：DeepSeek 顶层 prompt_cache_hit_tokens
                                        // vs OpenAI/GLM 嵌套 prompt_tokens_details.cached_tokens
                                        //（实测两家不会同时非零；DeepSeek 新版会同时带嵌套字段但命中时两者一致）
                                        cacheHitTokens = maxOf(
                                            usage.cacheHitTokens,
                                            usage.promptTokensDetails?.cachedTokens ?: 0L,
                                        ),
                                        reasoningTokens = usage.completionTokensDetails?.reasoningTokens ?: 0,
                                    ),
                                ).isSuccess
                                if (!sent) break@loop
                            }
                            // DeepSeek 联网搜索事件（server_tool_event，与 delta 并列）
                            chunk.choices.firstOrNull()?.serverToolEvent?.let { emitSearchEvents(listOf(it)) }
                            chunk.choices.firstOrNull()?.finishReason?.let { lastFinishReason = it }
                            val delta = chunk.choices.firstOrNull()?.delta ?: continue@loop
                            delta.content?.takeIf { it.isNotEmpty() }?.let { content ->
                                emittedText = true
                                if (!trySend(SseEvent.Text(content)).isSuccess) break@loop
                            }
                            // 推理内容单独走 Reasoning 事件，供上层决定是否展示
                            delta.reasoningContent?.takeIf { it.isNotEmpty() }?.let { reasoning ->
                                if (!trySend(SseEvent.Reasoning(reasoning)).isSuccess) break@loop
                            }
                            // 37 轮：工具调用分片按 index 聚合（id/name 首片到达，arguments 逐片追加）
                            delta.toolCalls?.forEach { tc ->
                                val buf = toolCallBuffers.getOrPut(tc.index) { ToolCallBuffer() }
                                tc.id?.takeIf { it.isNotBlank() && buf.id.isBlank() }?.let { buf.id = it }
                                tc.function?.name?.takeIf { it.isNotBlank() && buf.name.isBlank() }?.let { buf.name = it }
                                // 52 轮：名字首片到达立即发 ToolCallPending（只发一次）——模型逐片生成
                                // 参数 JSON 的整个静默窗内 UI 也能显示「正在调用」；发送失败（下游已关）
                                // 不中断聚合，后续 ToolCallsReady 仍照常尝试交付
                                if (!buf.pendingNotified && buf.name.isNotBlank()) {
                                    buf.pendingNotified = true
                                    trySend(SseEvent.ToolCallPending(buf.name))
                                }
                                tc.function?.arguments?.let { buf.arguments.append(it) }
                            }
                        }

                        // 37 轮：流结束交付拼装完成的工具调用（finish_reason=tool_calls 或分片已出现）。
                        // 顺序在 Finished 之前，保证引擎先拿到调用再拿到结束原因。
                        if (toolCallBuffers.isNotEmpty()) {
                            val assembled = toolCallBuffers.map { (index, buf) ->
                                AssembledToolCall(
                                    id = buf.id.ifBlank { "call_$index" },
                                    name = buf.name,
                                    argumentsJson = buf.arguments.toString(),
                                )
                            }
                            trySend(SseEvent.ToolCallsReady(assembled))
                        }
                        trySend(SseEvent.Finished(lastFinishReason))

                        // 完全没收到 SSE 数据行时，尝试按非流式响应解析
                        if (!sawDataLine && !emittedText && rawFallback.isNotBlank()) {
                            val fallback = runCatching {
                                json.decodeFromString<NonStreamResponseDto>(rawFallback.toString())
                                    .choices.firstOrNull()?.message
                            }.getOrNull()
                            if (fallback != null) {
                                if (!fallback.content.isNullOrEmpty()) {
                                    trySend(SseEvent.Text(fallback.content))
                                }
                                fallback.toolCalls?.let { dtos ->
                                    val assembled = dtos.mapIndexed { i, dto ->
                                        AssembledToolCall(
                                            id = dto.id.ifBlank { "call_$i" },
                                            name = dto.function.name,
                                            argumentsJson = dto.function.arguments,
                                        )
                                    }
                                    if (assembled.isNotEmpty()) trySend(SseEvent.ToolCallsReady(assembled))
                                }
                                if (fallback.content.isNullOrEmpty() && fallback.toolCalls.isNullOrEmpty()) {
                                    println("[SSE] non-stream fallback failed, raw=${rawFallback.take(400)}")
                                }
                            } else {
                                println("[SSE] non-stream fallback failed, raw=${rawFallback.take(400)}")
                            }
                        }
                        close()
                    } catch (e: IOException) {
                        // 50 轮：看门狗 cancel 后阻塞读抛出的 IOException 消息往往只有 "canceled"/
                        // "Socket closed" 这类低信息量文案——仅在看门狗确实触发且原始消息无更多细节时
                        // 包一层可读标记（原始异常保留为 cause）；下游主动取消（用户点停止）时
                        // watchdogFired=false，异常原样透传，不误导为停滞。
                        val msg = e.message
                        val lowDetail = msg.isNullOrBlank() ||
                            msg.equals("canceled", ignoreCase = true) ||
                            msg.equals("timeout", ignoreCase = true) ||
                            msg.equals("Socket closed", ignoreCase = true)
                        close(
                            if (watchdogFired.get() && lowDetail) {
                                IOException("流停滞超过 60 秒已被看门狗取消（将自动重试）", e)
                            } else {
                                e
                            },
                        )
                    } catch (e: Exception) {
                        close(e)
                    } finally {
                        stallWatchdogActive.set(false)
                        // interrupt 打断 5s 轮询 sleep 令看门狗立即退出，避免正常收尾多等一个轮询周期
                        watchdog.interrupt()
                        runCatching { watchdog.join(1_000) }
                    }
                }
            }
        })

        awaitClose {
            stallWatchdogActive.set(false)
            call.cancel()
        }
    }

    /**
     * 解析 DeepSeek 联网搜索事件（choice.server_tool_event，与 delta 并列）：
     * - call_started：搜索类调用开始 → SearchStarted
     * - call_completed：搜索类调用完成 → SearchCompleted（网页结果条数从 sources 提取）
     * read_link（读用户贴的链接）不算搜索，忽略；解析失败静默跳过，不影响正文流。
     */
    private fun kotlinx.coroutines.channels.ProducerScope<SseEvent>.emitSearchEvents(
        events: List<JsonElement>,
    ) {
        for (element in events) {
            val obj = element as? JsonObject ?: continue
            val type = (obj["type"] as? JsonPrimitive)?.content ?: continue
            val call = obj["call"] as? JsonObject ?: continue
            val kind = (call["kind"] as? JsonPrimitive)?.content ?: continue
            val isSearchKind = kind == "search" || kind == "deep_search" || kind == "image_search"
            when (type) {
                "call_started" -> if (isSearchKind) trySend(SseEvent.SearchStarted)
                "call_completed" -> {
                    if (!isSearchKind) continue
                    // "已搜索 N 个网页"：N = 本次调用返回的 url 类型结果条数
                    val sources = call["sources"] as? JsonArray ?: JsonArray(emptyList())
                    val pageCount = sources.count { src ->
                        (src as? JsonObject)?.get("type")?.let { (it as? JsonPrimitive)?.content } == "url"
                    }
                    trySend(SseEvent.SearchCompleted(pageCount))
                }
            }
        }
    }

    private fun MessageRole.wireValue(): String = when (this) {
        MessageRole.SYSTEM -> "system"
        MessageRole.USER -> "user"
        MessageRole.ASSISTANT -> "assistant"
        // 37 轮：工具结果消息（OpenAI role=tool）
        MessageRole.TOOL -> "tool"
    }

    /**
     * 把领域消息转成 wire 格式。纯文本用字符串 content；
     * 带图片（多模态）时用数组 content：[{type:text,text:...},{type:image_url,image_url:{url:data:image/...;base64,...}}]。
     * 37 轮：带 toolCalls 的助手消息展开为「assistant(tool_calls) + 每个调用的 tool 结果消息」，
     * TOOL 角色消息直接映射 role=tool——普通消息恒返回单元素列表，非 Agent 路径行为零变化。
     */
    private fun ChatMessage.toWireDtos(): List<MessageDto> {
        if (role == MessageRole.TOOL) {
            return listOf(MessageDto("tool", JsonPrimitive(content), toolCallId = toolCallId))
        }
        val base = toWireDto()
        if (role != MessageRole.ASSISTANT || toolCalls.isEmpty()) {
            return listOf(base)
        }
        val out = mutableListOf(
            MessageDto(
                role = "assistant",
                // content 为空时发空串（OpenAI 允许 assistant.tool_calls 消息 content 为空）
                content = JsonPrimitive(content),
                reasoningContent = reasoning?.takeIf { it.isNotBlank() },
                toolCalls = toolCalls.map { info ->
                    ToolCallOutDto(
                        id = info.id,
                        function = FunctionOutDto(info.name, info.argumentsJson),
                    )
                },
            ),
        )
        toolCalls.forEach { info ->
            out += MessageDto(
                role = "tool",
                content = JsonPrimitive(info.result ?: "[工具结果缺失]"),
                toolCallId = info.id,
            )
        }
        return out
    }

    private fun ChatMessage.toWireDto(): MessageDto {
        val role = role.wireValue()
        if (images.isEmpty()) {
            return MessageDto(role, JsonPrimitive(content))
        }
        val parts = buildJsonArray {
            if (content.isNotBlank()) {
                add(
                    buildJsonObject {
                        put("type", "text")
                        put("text", content)
                    },
                )
            }
            images.forEach { base64 ->
                add(
                    buildJsonObject {
                        put("type", "image_url")
                        put(
                            "image_url",
                            buildJsonObject {
                                put("url", "data:image/jpeg;base64,$base64")
                            },
                        )
                    },
                )
            }
        }
        return MessageDto(role, parts)
    }

    /**
     * 56 轮：伴生常量容器由 private 放宽为 internal——[thinkingParamsFor] 纯函数供同模块
     * （未来 core/network 测试）直接以 OpenAiSseClient.thinkingParamsFor 调用；
     * 其余常量保持 private 成员可见性，外部不可见。
     */
    internal companion object {

        /**
         * 56 轮：API 思考强度 → 供应商 wire 参数的纯映射（无副作用，便于单测）。
         * - null：原样返回 (null, null)，调用方据此走 thinkingEnabled 既有策略，行为逐字不变。
         * - "off"：DeepSeek/智谱 → thinking=disabled（无 reasoning_effort）；
         *   其他 → reasoning_effort="none"（OpenAI GPT-5.1+ 支持 none），无 thinking 字段。
         * - "low"/"medium"/"high"（及未来透传档位）：DeepSeek → thinking=enabled + reasoning_effort=同值
         *   （DeepSeek 文档接受 low/medium/high 并内部映射档位）；智谱 → 仅 thinking=enabled
         *   （GLM 无档位参数，诚实降级为开）；其他 → reasoning_effort=同值。
         * 返回 (thinking DTO, reasoningEffort)；某分量为 null = 该字段不序列化（explicitNulls=false）。
         */
        internal fun thinkingParamsFor(
            effort: String?,
            isDeepSeek: Boolean,
            isZhipu: Boolean,
        ): Pair<ThinkingDto?, String?> {
            if (effort == null) return null to null
            return when {
                effort == "off" -> when {
                    isDeepSeek || isZhipu -> ThinkingDto("disabled") to null
                    else -> null to "none"
                }
                else -> when {
                    isDeepSeek -> ThinkingDto("enabled") to effort
                    isZhipu -> ThinkingDto("enabled") to null
                    else -> null to effort
                }
            }
        }

        val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        const val DATA_PREFIX = "data:"
        const val DONE_TOKEN = "[DONE]"

        // 50 轮：SSE 停滞看门狗——静默超过 60s 即 cancel 交由引擎重试链恢复；线程每 5s 轮询一次
        const val STALL_TIMEOUT_MS = 60_000L
        const val STALL_POLL_INTERVAL_MS = 5_000L
    }

    /** 37 轮：流式工具调用拼装缓存。 */
    private class ToolCallBuffer {
        var id: String = ""
        var name: String = ""
        val arguments = StringBuilder()

        /** 52 轮：ToolCallPending 已发标记（每个 buffer 只发一次，防参数逐片到达期间重发）。 */
        var pendingNotified = false
    }
}
