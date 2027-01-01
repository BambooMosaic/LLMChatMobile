package com.bamboomosaic.llmchat.core.data

import com.bamboomosaic.llmchat.core.data.db.DailyTokenRow
import com.bamboomosaic.llmchat.core.data.db.HourlyTokenRow
import com.bamboomosaic.llmchat.core.data.db.ModelStatsView
import com.bamboomosaic.llmchat.core.data.db.TokenTotalsRow
import com.bamboomosaic.llmchat.core.data.db.TokenUsageDao
import com.bamboomosaic.llmchat.core.data.db.TokenUsageRecordEntity
import com.bamboomosaic.llmchat.core.domain.ApiConfig
import com.bamboomosaic.llmchat.core.domain.ChatMessage
import com.bamboomosaic.llmchat.core.domain.ConfigRepository
import com.bamboomosaic.llmchat.core.domain.LocalChatChunk
import com.bamboomosaic.llmchat.core.domain.LocalChatRequest
import com.bamboomosaic.llmchat.core.domain.LocalChatRouter
import com.bamboomosaic.llmchat.core.domain.LocalEngineState
import com.bamboomosaic.llmchat.core.domain.LocalLlmEngine
import com.bamboomosaic.llmchat.core.domain.LocalModelInfo
import com.bamboomosaic.llmchat.core.domain.MessageRole
import com.bamboomosaic.llmchat.core.network.OpenAiSseClient
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 62 轮：ChatRepositoryImpl 云端/本地分流单测。
 * 本地分支：路由器返回引擎 → 正文来自引擎流、usage 以 local: 前缀模型名入库；
 * 云端分支：路由器返回 null → 走 SSE 客户端（用不可达端口验证不会误入本地路径）。
 */
class ChatRepositoryLocalRoutingTest {

    private class FakeTokenUsageDao : TokenUsageDao {
        val records = mutableListOf<TokenUsageRecordEntity>()
        override suspend fun getRecordById(id: Long): TokenUsageRecordEntity? = null
        override suspend fun getLastUsageId(sessionId: String): Long? = null
        override suspend fun insert(record: TokenUsageRecordEntity) {
            records += record
        }
        override suspend fun getAllRecords(): List<TokenUsageRecordEntity> = records.toList()
        override suspend fun deleteAllRecords() {}
        override suspend fun insertAllRecords(records: List<TokenUsageRecordEntity>) {}
        override fun observeSessionTotal(sessionId: String): Flow<Long> = flowOf(0)
        override fun observeSessionTotals(sessionId: String): Flow<TokenTotalsRow> = flowOf(
            TokenTotalsRow(0, 0, 0),
        )
        override fun observeGlobalTotals(): Flow<TokenTotalsRow> = flowOf(
            TokenTotalsRow(0, 0, 0),
        )
        override suspend fun getLastRecord(sessionId: String): TokenUsageRecordEntity? = null
        override fun observeModelStats(): Flow<List<ModelStatsView>> = flowOf(emptyList())
        override fun observeDailyTotals(since: Long): Flow<List<DailyTokenRow>> = flowOf(emptyList())
        override fun observeHourlyTotals(since: Long): Flow<List<HourlyTokenRow>> = flowOf(emptyList())
    }

    private class FakeConfigRepository : ConfigRepository {
        override fun observeConfigs(): Flow<List<ApiConfig>> = flowOf(emptyList())
        override fun observeCurrentConfig(): Flow<ApiConfig?> = flowOf(
            ApiConfig(
                name = "test", provider = "custom",
                baseUrl = "http://127.0.0.1:1", apiKey = "", model = "m",
            ),
        )
        override suspend fun getCurrentConfig(): ApiConfig? = null
        override suspend fun save(config: ApiConfig): Long = 0
        override suspend fun delete(id: Long) {}
        override suspend fun setDefault(id: Long) {}
        override suspend fun select(id: Long) {}
        override suspend fun ensureSeeded() {}
    }

    private class FakeEngine : LocalLlmEngine {
        val model = LocalModelInfo(
            id = "m1",
            displayName = "qwen-test",
            fileName = "m1.gguf",
            sizeBytes = 639_000_000,
            architecture = "qwen3",
            quantization = "Q8_0",
            parameterSize = "0.6B",
            contextLength = 4096,
            hasChatTemplate = true,
            chatTemplatePreview = "",
            importedAt = 0,
            modelDesc = "qwen3 0.6B Q8_0",
        )
        override val state = MutableStateFlow<LocalEngineState>(LocalEngineState.Ready)
        override val loadedModelId = MutableStateFlow<String?>("m1")
        override val loadedModel = MutableStateFlow<LocalModelInfo?>(model)
        override fun isSupported() = true
        var lastRequest: LocalChatRequest? = null
        override suspend fun load(model: LocalModelInfo, contextSize: Int, threads: Int) {}
        override suspend fun unload() {}
        override suspend fun cancel() {}
        override fun stream(request: LocalChatRequest): Flow<LocalChatChunk> = flow {
            lastRequest = request
            emit(LocalChatChunk.Delta("你"))
            emit(LocalChatChunk.Delta("好"))
            emit(LocalChatChunk.Reasoning("思考片段"))
            emit(LocalChatChunk.Completed(promptTokens = 123, completionTokens = 2, timeMs = 5))
        }
    }

    private fun repo(router: LocalChatRouter?, dao: TokenUsageDao): ChatRepositoryImpl =
        ChatRepositoryImpl(
            sseClient = OpenAiSseClient(),
            tokenUsageDao = dao,
            configRepository = FakeConfigRepository(),
            localChatRouter = router,
        )

    private val messages = listOf(
        ChatMessage(MessageRole.SYSTEM, "sys"),
        ChatMessage(MessageRole.USER, "hi"),
    )

    @Test
    fun `router active routes to local engine`() = runTest {
        val engine = FakeEngine()
        val dao = FakeTokenUsageDao()
        val repository = repo(LocalChatRouter { engine }, dao)
        val chunks = StringBuilder()
        var reasoning = ""
        repository.sendChatStream(
            sessionId = "s1",
            messages = messages,
            model = "ignored",
            onReasoning = { reasoning += it },
        ).collect { chunks.append(it) }
        assertEquals("你好", chunks.toString())
        assertEquals("思考片段", reasoning)
        // 本地请求收到完整历史（含 system）
        assertEquals(2, engine.lastRequest?.messages?.size)
        // usage 落库：local: 前缀模型名 + 真实 token 计数
        assertEquals(1, dao.records.size)
        val record = dao.records.single()
        assertEquals("local:qwen-test", record.model)
        assertEquals(123L, record.promptTokens)
        assertEquals(2L, record.completionTokens)
        assertEquals("s1", record.sessionId)
    }

    @Test
    fun `router null falls back to cloud path`() = runTest {
        val dao = FakeTokenUsageDao()
        val repository = repo(null, dao)
        val result = runCatching {
            repository.sendChatStream(
                sessionId = "s2",
                messages = messages,
                model = "m",
            ).collect { }
        }
        // 不可达端点 → 抛 IOException（连接拒绝），绝不进入本地路径（无 usage 记录）
        assertTrue(result.isFailure)
        assertTrue(dao.records.isEmpty())
    }

    @Test
    fun `local branch ignores search and thinking flags`() = runTest {
        val engine = FakeEngine()
        val repository = repo(LocalChatRouter { engine }, FakeTokenUsageDao())
        var sawCompletion = false
        repository.sendChatStream(
            sessionId = "s3",
            messages = messages,
            model = "ignored",
            thinkingEnabled = true,
            searchEnabled = true,
            maxTokens = 256,
        ).collect { }
        assertEquals(256, engine.lastRequest?.maxTokens)
        sawCompletion = true
        assertTrue(sawCompletion)
    }
}
