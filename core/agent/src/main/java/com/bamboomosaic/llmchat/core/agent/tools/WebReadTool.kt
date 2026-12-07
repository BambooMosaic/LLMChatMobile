package com.bamboomosaic.llmchat.core.agent.tools

import com.bamboomosaic.llmchat.core.agent.AgentTool
import com.bamboomosaic.llmchat.core.agent.ToolExecutionResult
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

/**
 * 37 轮（Agent 试点）：网页阅读——抓取 URL，HTML 去标签转纯文本，截断到安全长度回传。
 * 独立短超时 OkHttpClient（不与聊天客户端共用连接池语义）；无 JS 渲染能力（纯静态内容）。
 */
class WebReadTool : AgentTool {
    override val name = "web_read"
    override val description =
        "读取一个网页的正文内容（静态 HTML，无 JavaScript 渲染）。适合查询资料、新闻、文档等公开网页。" +
            "输入 url 必须以 http:// 或 https:// 开头。返回网页标题与正文纯文本，过长时自动截断。"
    override val parametersJson =
        """{"type":"object","properties":{"url":{"type":"string","description":"要读取的网页地址，以 http(s):// 开头"}},"required":["url"]}"""

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    override suspend fun execute(argsJson: String, context: com.bamboomosaic.llmchat.core.agent.ToolContext): ToolExecutionResult {
        val url = try {
            val obj = Json.parseToJsonElement(argsJson) as? JsonObject
                ?: return ToolExecutionResult(false, "参数不是 JSON 对象")
            obj["url"]?.jsonPrimitive?.content?.trim()
        } catch (e: Exception) {
            return ToolExecutionResult(false, "参数解析失败：${e.message}")
        } ?: return ToolExecutionResult(false, "缺少 url 参数")
        if (!url.startsWith("http://") && !url.startsWith("https://")) {
            return ToolExecutionResult(false, "url 必须以 http:// 或 https:// 开头：$url")
        }

        val request = try {
            Request.Builder()
                .url(url)
                .header(
                    "User-Agent",
                    "Mozilla/5.0 (Linux; Android 10) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Mobile Safari/537.36",
                )
                .build()
        } catch (e: Exception) {
            return ToolExecutionResult(false, "URL 非法：${e.message}")
        }

        return try {
            client.newCall(request).execute().use { resp ->
                if (!resp.isSuccessful) {
                    return ToolExecutionResult(false, "HTTP ${resp.code}：${resp.message}（网页无法访问）")
                }
                val contentType = resp.header("Content-Type") ?: ""
                val bytes = resp.body.byteStream().use { input ->
                    val buf = java.io.ByteArrayOutputStream()
                    val chunk = ByteArray(8192)
                    var n: Int
                    var total = 0
                    while (input.read(chunk).also { n = it } > 0 && total < MAX_RAW_BYTES) {
                        buf.write(chunk, 0, n)
                        total += n
                    }
                    buf.toByteArray()
                }
                val charset = if (contentType.contains("charset=", ignoreCase = true)) {
                    contentType.substringAfter("charset=", "").trim(' ', '"').takeIf { it.isNotBlank() }
                } else {
                    null
                }
                val text = runCatching {
                    String(bytes, charset(charset ?: "UTF-8"))
                }.getOrElse { String(bytes, Charsets.UTF_8) }

                val isHtml = contentType.contains("html", ignoreCase = true) ||
                    text.trimStart().startsWith("<")
                val output = if (isHtml) extractTextFromHtml(text) else text
                val capped = output.take(MAX_OUTPUT_CHARS)
                ToolExecutionResult(
                    true,
                    if (output.length > MAX_OUTPUT_CHARS) "$capped\n\n[内容过长已截断]" else capped,
                )
            }
        } catch (e: Exception) {
            ToolExecutionResult(false, "网页读取失败：${e.message ?: e.javaClass.simpleName}")
        }
    }

    /** 极简 HTML → 纯文本：去 script/style/注释 → 块级标签转换行 → 剥标签 → 解常见实体 → 压空行。 */
    private fun extractTextFromHtml(html: String): String {
        val noScript = html
            .replace(Regex("(?is)<script[\\s\\S]*?</script>"), " ")
            .replace(Regex("(?is)<style[\\s\\S]*?</style>"), " ")
            .replace(Regex("(?is)<noscript[\\s\\S]*?</noscript>"), " ")
            .replace(Regex("(?is)<!--[\\s\\S]*?-->"), " ")
        val title = Regex("(?is)<title[^>]*>([\\s\\S]*?)</title>").find(noScript)
            ?.groupValues?.get(1)?.trim()
        val withBreaks = noScript
            .replace(Regex("(?i)<br\\s*/?>"), "\n")
            .replace(Regex("(?is)</(p|div|li|tr|h[1-6]|section|article|blockquote)>"), "\n")
        val stripped = withBreaks.replace(Regex("<[^>]+>"), " ")
        val decoded = decodeEntities(stripped)
        val collapsed = decoded
            .replace(Regex("[ \\t\\x0B\\f\\r]+"), " ")
            .replace(Regex(" *\n *"), "\n")
            .replace(Regex("\n{3,}"), "\n\n")
            .trim()
        return if (title.isNullOrBlank()) collapsed else "标题：$title\n\n$collapsed"
    }

    private fun decodeEntities(text: String): String = text
        .replace("&nbsp;", " ")
        .replace("&amp;", "&")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&quot;", "\"")
        .replace("&#39;", "'")
        .replace("&apos;", "'")
        .replace(Regex("&#(\\d+);")) { m ->
            m.groupValues[1].toIntOrNull()?.toChar()?.toString() ?: m.value
        }

    private companion object {
        const val MAX_RAW_BYTES = 500_000
        const val MAX_OUTPUT_CHARS = 8000
    }
}
