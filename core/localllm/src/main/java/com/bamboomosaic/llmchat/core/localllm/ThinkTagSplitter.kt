package com.bamboomosaic.llmchat.core.localllm

/**
 * 62 轮：流式 `<think>` 标签分流器（纯 Kotlin，可 JVM 单测）。
 *
 * 不少本地模型（Qwen3 系等）把思考过程以 `<think>...</think>` 直接混在正文流里。
 * 云端路径由服务端 reasoning 字段区分，本地路径用本分流器在流式层面拆开：
 * 思考内容走 Reasoning 通道（对齐现有思考气泡 UI），正文走 Delta。
 *
 * 标签来源：jinja 聊天模板的 thinking_start_tag / thinking_end_tags（ai_chat.cpp
 * 全量渲染时提取）；未识别时构造器传 null = 不分流（原样输出）。
 * [startInside] = 64 轮适配：模板把开始标签预填进 prompt 尾部（MiniCPM5 等
 * enable_thinking 模板）时为 true——模型流不含开始标签、以「已在思考内」启动，
 * 只等 </think> 闭合回正文。标签可能被逐 token 切断（如 "<th" + "ink>"），用尾部回退缓冲处理。
 */
internal class ThinkTagSplitter(
    startTag: String?,
    endTag: String?,
    startInside: Boolean = false,
) {
    /** 分流产物：正文或思考片段（顺序与流一致）。 */
    sealed interface SplitPart {
        data class Text(val text: String) : SplitPart
        data class Reasoning(val text: String) : SplitPart
    }

    private val startTag: String = startTag?.takeIf { it.isNotBlank() } ?: ""
    private val endTag: String = endTag?.takeIf { it.isNotBlank() } ?: ""

    /** 是否启用分流（有完整结束标签 +（开始标签或预填启动）才开启）。 */
    private val enabled: Boolean = this.endTag.isNotEmpty() &&
        (this.startTag.isNotEmpty() || startInside)

    private var inThink = startInside && this.endTag.isNotEmpty()
    private val buffer = StringBuilder()

    /** 喂入一个 token 片段，返回可安全下发的片段列表（尾部可能的半截标签被缓冲）。 */
    fun feed(piece: String): List<SplitPart> {
        if (!enabled) return listOf(SplitPart.Text(piece))
        buffer.append(piece)
        val out = mutableListOf<SplitPart>()
        process(out)
        return out
    }

    /** 流结束时冲刷缓冲（未闭合的思考段按思考内容下发）。 */
    fun flush(): List<SplitPart> {
        if (!enabled) return emptyList()
        val rest = buffer.toString()
        buffer.setLength(0)
        if (rest.isEmpty()) return emptyList()
        return listOf(
            if (inThink) SplitPart.Reasoning(rest) else SplitPart.Text(rest),
        )
    }

    private fun process(out: MutableList<SplitPart>) {
        var scanning = true
        while (scanning) {
            if (inThink) {
                val idx = buffer.indexOf(endTag)
                if (idx >= 0) {
                    if (idx > 0) out += SplitPart.Reasoning(buffer.substring(0, idx))
                    buffer.delete(0, idx + endTag.length)
                    inThink = false
                    continue
                }
                // 无完整结束标签：保留可能是其前缀的尾部，其余下发
                val keep = longestTagPrefixSuffix(buffer, endTag)
                val emitLen = buffer.length - keep
                if (emitLen > 0) {
                    out += SplitPart.Reasoning(buffer.substring(0, emitLen))
                    buffer.delete(0, emitLen)
                }
                scanning = false
            } else if (startTag.isEmpty()) {
                // 64 轮：startInside 已闭合思考后 startTag 为空——indexOf("") 恒 0 会立即
                // 重入思考态，余下内容必须整段按正文下发
                if (buffer.isNotEmpty()) {
                    out += SplitPart.Text(buffer.toString())
                    buffer.setLength(0)
                }
                scanning = false
            } else {
                val idx = buffer.indexOf(startTag)
                if (idx >= 0) {
                    if (idx > 0) out += SplitPart.Text(buffer.substring(0, idx))
                    buffer.delete(0, idx + startTag.length)
                    inThink = true
                    continue
                }
                val keep = longestTagPrefixSuffix(buffer, startTag)
                val emitLen = buffer.length - keep
                if (emitLen > 0) {
                    out += SplitPart.Text(buffer.substring(0, emitLen))
                    buffer.delete(0, emitLen)
                }
                scanning = false
            }
        }
    }

    /** buffer 尾部与 tag 前缀的最长匹配长度（0 = 无匹配；不匹配完整 tag 本身）。 */
    private fun longestTagPrefixSuffix(buffer: StringBuilder, tag: String): Int {
        val maxKeep = minOf(buffer.length, tag.length - 1)
        for (len in maxKeep downTo 1) {
            var match = true
            for (i in 0 until len) {
                if (buffer[buffer.length - len + i] != tag[i]) {
                    match = false
                    break
                }
            }
            if (match) return len
        }
        return 0
    }
}
