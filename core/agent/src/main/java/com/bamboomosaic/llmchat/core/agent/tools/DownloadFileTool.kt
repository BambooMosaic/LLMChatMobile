package com.bamboomosaic.llmchat.core.agent.tools

import com.bamboomosaic.llmchat.core.agent.AgentTool
import com.bamboomosaic.llmchat.core.agent.ToolContext
import com.bamboomosaic.llmchat.core.agent.ToolExecutionResult
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * 45 轮：download_file——下载网络文件到工作区。
 * 只允许 http/https 直链（防 file:///data 越权读取本机文件）；50MB 上限双保险
 * （Content-Length 预检 + 流式累计超限即中止并清理半成品）；流式落盘不占内存。
 * 父目录自动创建；所有失败都以 success=false 回传，不抛异常。
 */
class DownloadFileTool : AgentTool {

    override val name = "download_file"

    override val description =
        "下载网络文件（http/https 直链，支持 GitHub raw/release 链接）到工作区内的指定路径。" +
            "适合下载图片、字体、压缩包、数据文件、代码单文件等；超过 50MB 拒绝下载。路径为工作区内相对路径。"

    override val parametersJson =
        """{"type":"object","properties":{"url":{"type":"string","description":"文件直链地址，必须以 http:// 或 https:// 开头"},"path":{"type":"string","description":"保存到工作区的相对路径，如 assets/logo.png"}},"required":["url","path"]}"""

    /** 自建客户端：15s 连接 / 60s 读取超时，自动跟随重定向。 */
    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    override suspend fun execute(argsJson: String, context: ToolContext): ToolExecutionResult {
        val obj = try {
            Json.parseToJsonElement(argsJson) as? JsonObject
        } catch (e: Exception) {
            null
        } ?: return ToolExecutionResult(false, "参数解析失败，需要 url 与 path")
        fun str(key: String): String = (obj[key] as? JsonPrimitive)
            ?.takeIf { it !is JsonNull }?.contentOrNull?.trim().orEmpty()
        val url = str("url")
        val path = str("path")
        if (url.isEmpty() || path.isEmpty()) {
            return ToolExecutionResult(false, "参数缺失：url 与 path 均为必填")
        }
        if (!url.startsWith("http://") && !url.startsWith("https://")) {
            return ToolExecutionResult(false, "url 必须以 http:// 或 https:// 开头（禁止 file:// 等本地协议）：$url")
        }
        val (file, err) = resolveInWorkspace(context, path)
        if (err != null) return ToolExecutionResult(false, err)

        return try {
            file.parentFile?.mkdirs()
            val request = Request.Builder().url(url).build()
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    return@use ToolExecutionResult(false, "下载失败：HTTP ${response.code}（$url）")
                }
                val body = response.body
                    ?: return@use ToolExecutionResult(false, "下载失败：响应无内容")
                val declared = body.contentLength()
                if (declared > MAX_BYTES) {
                    return@use ToolExecutionResult(false, "文件过大（上限 50MB）：Content-Length $declared 字节，已中止")
                }
                var total = 0L
                var aborted = false
                body.byteStream().use { input ->
                    file.outputStream().use { out ->
                        val buffer = ByteArray(BUFFER_SIZE)
                        while (true) {
                            val n = input.read(buffer)
                            if (n < 0) break
                            total += n
                            if (total > MAX_BYTES) {
                                aborted = true
                                break
                            }
                            out.write(buffer, 0, n)
                        }
                    }
                }
                if (aborted) {
                    file.delete()
                    return@use ToolExecutionResult(false, "文件过大（上限 50MB），已中止下载并清理半成品")
                }
                ToolExecutionResult(true, "已下载 $url → $path（${formatSize(total)}）")
            }
        } catch (e: Exception) {
            // 网络异常/IO 异常统一失败回传，并清理可能的半成品（outputStream 打开即截断旧内容）
            runCatching { if (file.exists()) file.delete() }
            ToolExecutionResult(false, "下载失败：${e.message ?: e.javaClass.simpleName}")
        }
    }

    private fun formatSize(bytes: Long): String = when {
        bytes >= 1024L * 1024L -> String.format(Locale.US, "%.1f MB", bytes / 1024.0 / 1024.0)
        bytes >= 1024L -> String.format(Locale.US, "%.1f KB", bytes / 1024.0)
        else -> "$bytes B"
    }

    private companion object {
        /** 下载上限 50MB（Content-Length 预检与流式累计双保险）。 */
        const val MAX_BYTES = 50L * 1024 * 1024

        /** 流式拷贝缓冲 64KB。 */
        const val BUFFER_SIZE = 64 * 1024
    }
}
