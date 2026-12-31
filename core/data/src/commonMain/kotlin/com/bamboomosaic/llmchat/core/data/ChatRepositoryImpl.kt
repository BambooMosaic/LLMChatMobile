package com.bamboomosaic.llmchat.core.data

import com.bamboomosaic.llmchat.core.data.db.TokenUsageDao
import com.bamboomosaic.llmchat.core.data.db.TokenUsageRecordEntity
import com.bamboomosaic.llmchat.core.domain.ApiConfig
import com.bamboomosaic.llmchat.core.domain.ChatMessage
import com.bamboomosaic.llmchat.core.domain.ChatRepository
import com.bamboomosaic.llmchat.core.domain.ConfigRepository
import com.bamboomosaic.llmchat.core.domain.LocalChatChunk
import com.bamboomosaic.llmchat.core.domain.LocalChatRequest
import com.bamboomosaic.llmchat.core.domain.LocalChatRouter
import com.bamboomosaic.llmchat.core.domain.MessageRole
import com.bamboomosaic.llmchat.core.network.GlmWebSearchService
import com.bamboomosaic.llmchat.core.network.OpenAiSseClient
import com.bamboomosaic.llmchat.core.network.SseEvent
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.transform

class ChatRepositoryImpl(
    private val sseClient: OpenAiSseClient,
    private val tokenUsageDao: TokenUsageDao,
    private val configRepository: ConfigRepository,
    // 桌面端第 2 轮：最新版查询平台件（Android=GitHub API 实现；桌面本轮恒 null，无需下载更新）
    private val latestReleaseUrlFetcher: suspend () -> String? = { null },
    // 42 轮：GLM web_search 直连客户端（默认实例兜底——桌面手写 DI 无需改动即自动具备 GLM 搜索）
    private val glmWebSearchService: GlmWebSearchService = GlmWebSearchService(),
    // 62 轮：本地 LLM 分流决策器（null/返回 null = 云端；桌面端手写 DI 不传即恒云端）
    private val localChatRouter: LocalChatRouter? = null,
) : ChatRepository {

    override fun sendChatStream(
        sessionId: String,
        messages: List<ChatMessage>,
        model: String,
        thinkingEnabled: Boolean,
        maxTokens: Int?,
        onReasoning: (String) -> Unit,
        searchEnabled: Boolean,
        onSearchPages: (Int) -> Unit,
        temperature: Float?,
        topP: Float?,
    ): Flow<String> = flow {
        // 62 轮：本地分流——路由器返回引擎即走本地（未启用/未加载/设备不支持时路由器返回 null，
        // 云端链路字节级不变；本地错误以 LocalLlmException 抛出，由上层重试/横幅体系消费）
        val localEngine = localChatRouter?.activeEngine()
        if (localEngine != null) {
            val localModel = localEngine.loadedModel.value
            emitAll(
                localEngine.stream(
                    LocalChatRequest(
                        messages = messages,
                        maxTokens = maxTokens,
                        temperature = temperature,
                        topP = topP,
                    ),
                ).transform { chunk ->
                    when (chunk) {
                        is LocalChatChunk.Delta -> emit(chunk.text)
                        is LocalChatChunk.Reasoning -> onReasoning(chunk.chunk)
                        is LocalChatChunk.Completed -> {
                            // 本地用量与云端同表分桶：模型名固定 "local:" 前缀（Token 统计按模型
                            // 名聚合天然隔离，不与云端输入/输出混淆）；本地 token 计数为引擎
                            // 真实计数（llama.cpp tokenize/生成计数），非估算
                            tokenUsageDao.insert(
                                TokenUsageRecordEntity(
                                    sessionId = sessionId,
                                    model = LOCAL_MODEL_PREFIX +
                                        (localModel?.displayName ?: "model"),
                                    promptTokens = chunk.promptTokens.toLong(),
                                    completionTokens = chunk.completionTokens.toLong(),
                                    timestamp = kotlin.time.Clock.System.now().toEpochMilliseconds(),
                                ),
                            )
                        }
                    }
                },
            )
            return@flow
        }

        // 从「当前选中的 API 配置」读取 URL/Key，不再读单条固定 DataStore 配置
        val config = configRepository.getCurrentConfig()
        val baseUrl = config?.baseUrl.orEmpty()
        val apiKey = config?.apiKey.orEmpty()
        // model 优先用当前配置里的，调用方传入的仅作兜底
        val effectiveModel = config?.model?.takeIf { it.isNotBlank() } ?: model
        emitAll(
            sseClient.stream(
                baseUrl = baseUrl,
                apiKey = apiKey,
                model = effectiveModel,
                messages = messages,
                thinkingEnabled = thinkingEnabled,
                // 56 轮：API 思考强度（当前配置级；null = 旧行为不发思考参数）
                thinkingEffort = config?.thinkingEffort,
                maxTokens = maxTokens,
                searchEnabled = searchEnabled,
                temperature = temperature,
                topP = topP,
            ).transform { event ->
                when (event) {
                    is SseEvent.Text -> emit(event.chunk)
                    is SseEvent.SearchStarted -> onSearchPages(0)
                    is SseEvent.SearchCompleted -> onSearchPages(event.pageCount)
                    is SseEvent.Usage -> {
                        // data 层内部拦截 usage 写入 Room，不暴露给 UI 接口
                        tokenUsageDao.insert(
                            TokenUsageRecordEntity(
                                sessionId = sessionId,
                                model = effectiveModel,
                                promptTokens = event.promptTokens,
                                completionTokens = event.completionTokens,
                                timestamp = kotlin.time.Clock.System.now().toEpochMilliseconds(),
                                cacheHitTokens = event.cacheHitTokens,
                                reasoningTokens = event.reasoningTokens,
                            ),
                        )
                    }
                    // 思考内容通过回调单独送出，不混进正文流
                    is SseEvent.Reasoning -> onReasoning(event.chunk)
                    // 37 轮：普通聊天路径不使用工具调用与结束原因事件（Agent 引擎自行消费）
                    // 52 轮：ToolCallPending 同为 Agent 专属事件，普通聊天路径忽略
                    is SseEvent.ToolCallsReady -> Unit
                    is SseEvent.ToolCallPending -> Unit
                    is SseEvent.Finished -> Unit
                }
            },
        )
    }

    override suspend fun validateConfig(config: ApiConfig): Result<Unit> = runCatching {
        // 用表单里的配置直接发 hello，极短输出；只取第一个事件确认连通，不写任何库
        sseClient.stream(
            baseUrl = config.baseUrl,
            apiKey = config.apiKey,
            model = config.model,
            messages = listOf(ChatMessage(MessageRole.USER, "hello")),
            thinkingEnabled = false,
            maxTokens = 8,
        ).firstOrNull()
        Unit
    }

    override suspend fun searchProxy(
        config: ApiConfig,
        question: String,
        sessionId: String,
        onPages: (Int) -> Unit,
    ): String {
        // 模型优先用该 DeepSeek 配置自己的模型；非 deepseek 系模型名兜底为 deepseek-flash
        val model = config.model.takeIf { it.startsWith("deepseek", ignoreCase = true) }
            ?: SEARCH_PROXY_MODEL
        val answer = StringBuilder()
        sseClient.stream(
            baseUrl = config.baseUrl,
            apiKey = config.apiKey,
            model = model,
            messages = listOf(
                ChatMessage(MessageRole.SYSTEM, SEARCH_SYSTEM_PROMPT),
                ChatMessage(MessageRole.USER, question),
            ),
            searchEnabled = true,
            // 50 轮：DeepSeek 服务端搜索阶段可能静默超 60s（高峰期），放宽看门狗到 180s
            stallTimeoutMs = 180_000L,
        ).collect { event ->
            when (event) {
                is SseEvent.Text -> answer.append(event.chunk)
                is SseEvent.SearchStarted -> onPages(0)
                is SseEvent.SearchCompleted -> onPages(event.pageCount)
                is SseEvent.Usage -> tokenUsageDao.insert(
                    TokenUsageRecordEntity(
                        sessionId = sessionId,
                        model = model,
                        promptTokens = event.promptTokens,
                        completionTokens = event.completionTokens,
                        timestamp = kotlin.time.Clock.System.now().toEpochMilliseconds(),
                        cacheHitTokens = event.cacheHitTokens,
                        reasoningTokens = event.reasoningTokens,
                        // 搜索代理轮次打标，供上下文面板分项统计联网搜索 token
                        isSearch = true,
                    ),
                )
                is SseEvent.Reasoning -> Unit
                // 37 轮：搜索代理不使用工具调用事件（52 轮：ToolCallPending 同样忽略）
                is SseEvent.ToolCallsReady -> Unit
                is SseEvent.ToolCallPending -> Unit
                is SseEvent.Finished -> Unit
            }
        }
        return answer.toString()
    }

    override suspend fun glmWebSearch(
        config: ApiConfig,
        question: String,
        onPages: (Int) -> Unit,
    ): String {
        // 纯搜索无 LLM 参与：直接把 top 5 结果拼成带来源的摘要文本（格式同 searchProxy 返回）
        val results = glmWebSearchService.search(apiKey = config.apiKey, query = question)
        onPages(results.size)
        if (results.isEmpty()) return ""
        return results
            .mapIndexed { index, r ->
                buildString {
                    append("[${index + 1}] ").append(r.title).append('\n')
                    append(r.content).append('\n')
                    append("来源：").append(r.link)
                }
            }
            .joinToString(separator = "\n\n")
    }

    override suspend fun latestApkDownloadUrl(): String? = latestReleaseUrlFetcher()

    private companion object {
        /** 搜索代理固定指令：要求基于联网搜索结果作答并标注来源。 */
        const val SEARCH_SYSTEM_PROMPT =
            "你是联网搜索助手。请先联网搜索，再基于搜索结果回答用户的问题：" +
                "优先给出现状、数据与结论，并标注信息来源（网站名称或链接）；" +
                "如果搜索结果不足以回答，请如实说明。回答保持简洁。"

        /** 搜索代理兜底模型（任务约定固定使用 DeepSeek-Flash）。 */
        const val SEARCH_PROXY_MODEL = "deepseek-flash"

        /** 最新发布版查询端点（Latest 不含 prerelease）。 */
        const val LATEST_RELEASE_API =
            "https://api.github.com/repos/BambooMosaic/LLMChatMobile/releases/latest"

        /** 62 轮：本地模型用量记录的模型名前缀（Token 统计按模型名分桶，与云端天然隔离）。 */
        const val LOCAL_MODEL_PREFIX = "local:"
    }
}
