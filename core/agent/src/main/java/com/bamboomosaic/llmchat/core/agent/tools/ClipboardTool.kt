package com.bamboomosaic.llmchat.core.agent.tools

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import com.bamboomosaic.llmchat.core.agent.AgentTool
import com.bamboomosaic.llmchat.core.agent.ToolExecutionResult
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * 37 轮（Agent 试点）：剪贴板读写。
 * clipboard_read：无参，读取当前剪贴板文本（系统限制下可能返回空）。
 * clipboard_write：带 text 参数，写入剪贴板。
 */
class ClipboardReadTool(private val context: Context) : AgentTool {
    override val name = "clipboard_read"
    override val description =
        "读取设备剪贴板的当前文本内容（用户复制的内容）。剪贴板为空或非文本时如实返回。"
    override val parametersJson = """{"type":"object","properties":{},"required":[]}"""

    override suspend fun execute(argsJson: String): ToolExecutionResult {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            ?: return ToolExecutionResult(false, "剪贴板服务不可用")
        val clip = cm.primaryClip
        if (clip == null || clip.itemCount == 0) {
            return ToolExecutionResult(true, "剪贴板为空")
        }
        val text = clip.getItemAt(0).coerceToText(context)?.toString().orEmpty()
        return if (text.isBlank()) {
            ToolExecutionResult(true, "剪贴板为空或不含文本")
        } else {
            val capped = text.take(MAX_CHARS)
            ToolExecutionResult(
                true,
                if (text.length > MAX_CHARS) "剪贴板内容：\n$capped\n\n[过长已截断]" else "剪贴板内容：\n$capped",
            )
        }
    }

    private companion object {
        const val MAX_CHARS = 4000
    }
}

class ClipboardWriteTool(private val context: Context) : AgentTool {
    override val name = "clipboard_write"
    override val description =
        "把一段文本写入设备剪贴板（相当于替用户复制）。之后用户可直接粘贴，或配合 clipboard_read 验证。"
    override val parametersJson =
        """{"type":"object","properties":{"text":{"type":"string","description":"要复制到剪贴板的文本"}},"required":["text"]}"""

    override suspend fun execute(argsJson: String): ToolExecutionResult {
        val text = try {
            (Json.parseToJsonElement(argsJson) as? JsonObject)
                ?.get("text")?.jsonPrimitive?.content
        } catch (e: Exception) {
            return ToolExecutionResult(false, "参数解析失败：${e.message}")
        }
        if (text.isNullOrBlank()) return ToolExecutionResult(false, "text 参数为空")
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            ?: return ToolExecutionResult(false, "剪贴板服务不可用")
        cm.setPrimaryClip(ClipData.newPlainText("llmchat", text))
        return ToolExecutionResult(true, "已复制到剪贴板（${text.length} 字符）")
    }
}
