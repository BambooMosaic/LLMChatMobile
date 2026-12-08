package com.bamboomosaic.llmchat.core.network

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * 42 轮：智谱 GLM 联网搜索直连客户端（web_search 独立 API，纯搜索、无 LLM 参与）。
 * POST https://open.bigmodel.cn/api/paas/v4/web_search
 * Header: Bearer key（与 GLM 聊天 / GLM TTS 共用同一把 key）；
 * Body: {"search_engine":"search_std","search_query":"<查询>"}。
 * 响应 search_result 数组每项含 title/content/link，由调用方取前 [MAX_RESULTS] 条
 * 拼接为带来源的搜索摘要文本（格式同 searchProxy 返回：标题+内容+来源链接）注入对话上下文。
 * 放在 core/network 而非 core/data：OkHttp 依赖仅在 core/network 编译类路径可见。
 */
class GlmWebSearchService {

    /** 单条搜索结果（web_search API 的 search_result 条目字段裁剪）。 */
    data class SearchResult(
        val title: String,
        val content: String,
        val link: String,
    )

    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()

    /**
     * 直连智谱 web_search 查询；返回解析后的结果条目（最多 [maxResults] 条）。
     * 网络 / 鉴权失败抛 IOException，由上层降级处理（不阻断对话）。
     */
    suspend fun search(
        apiKey: String,
        query: String,
        maxResults: Int = MAX_RESULTS,
    ): List<SearchResult> = withContext(Dispatchers.IO) {
        val payload = JsonObject(
            mapOf(
                "search_engine" to JsonPrimitive("search_std"),
                "search_query" to JsonPrimitive(query),
            ),
        ).toString()
        val request = Request.Builder()
            .url(WEB_SEARCH_URL)
            .header("Authorization", "Bearer $apiKey")
            .post(payload.toRequestBody("application/json".toMediaType()))
            .build()
        client.newCall(request).execute().use { response: Response ->
            if (!response.isSuccessful) {
                val raw = runCatching { response.body.string() }.getOrDefault("")
                println("[LLMChatSearch] glm web_search http ${response.code}: $raw")
                throw IOException(errorHint(response.code, raw))
            }
            val raw = runCatching { response.body.string() }.getOrDefault("")
            parseResults(raw).take(maxResults)
        }
    }

    /** 解析 search_result 数组；字段缺失 / 类型不符的条目跳过，整体解析失败返回空列表。 */
    private fun parseResults(raw: String): List<SearchResult> = runCatching {
        val root = Json.parseToJsonElement(raw).jsonObject
        val array = root["search_result"]?.jsonArray ?: emptyList()
        array.mapNotNull { element ->
            val item = element as? JsonObject ?: return@mapNotNull null
            val title = item.str("title")
            val content = item.str("content")
            val link = item.str("link")
            // 标题内容全空视为无效条目（纯广告位 / 占位）
            if (title.isBlank() && content.isBlank()) null
            else SearchResult(title, content, link)
        }
    }.getOrDefault(emptyList())

    /** JsonObject 取字符串字段（缺失 / 非字符串返回空串）。 */
    private fun JsonObject.str(name: String): String =
        runCatching { this[name]?.jsonPrimitive?.content ?: "" }.getOrDefault("")

    /** BigModel 错误体：{"error":{"code":"...","message":"..."}}（口径同 GlmTtsClient）。 */
    private fun errorHint(code: Int, raw: String): String = when (code) {
        401 -> "智谱 API Key 无效"
        429 -> "搜索请求并发超限，请稍后再试"
        else -> {
            val message = runCatching {
                Json.parseToJsonElement(raw).jsonObject["error"]
                    ?.jsonObject?.get("message")?.jsonPrimitive?.content
            }.getOrNull()
            message?.takeIf { it.isNotBlank() } ?: "HTTP $code ${raw.take(120)}"
        }
    }

    private companion object {
        const val WEB_SEARCH_URL = "https://open.bigmodel.cn/api/paas/v4/web_search"

        /** 注入上下文的摘要最多携带的结果条数（任务约定 top 5）。 */
        const val MAX_RESULTS = 5
    }
}
