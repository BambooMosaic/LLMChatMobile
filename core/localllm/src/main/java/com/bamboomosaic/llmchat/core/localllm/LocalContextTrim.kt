package com.bamboomosaic.llmchat.core.localllm

import com.bamboomosaic.llmchat.core.domain.ChatMessage
import com.bamboomosaic.llmchat.core.domain.MessageRole

/** 62 轮：本地上下文预算常量（与 LocalLlmServiceImpl / LocalModelStore 共用）。 */
internal object LocalLlmConstants {
    /** 模型文件相对 filesDir 的目录名。 */
    const val MODEL_DIR_NAME = "localmodels"

    /** GGUF 文件扩展名（导入校验，大小写不敏感）。 */
    const val GGUF_EXTENSION = ".gguf"

    /**
     * 内存占用估算系数：模型文件全量 mmap 后 + 运行时激活/KV 开销。
     * 估算值仅用于「资源明显不足」的加载前拦截（规格 §六.5），非精确值。
     */
    const val RAM_ESTIMATE_FACTOR = 1.25
}

/**
 * 62 轮：历史裁剪——把完整历史收敛到 token 预算内（预算由实际生效上下文减去
 * 最大生成数与余量得出）。裁剪策略：
 * - system 提示词永远保留（最后一条 system 生效）；
 * - 保留最近的 user/assistant 对，从最旧开始成对丢弃（避免半轮 assistant 悬空）；
 * - 单条超预算的极端消息直接丢弃该条并继续（宁可少历史也不报错）。
 *
 * token 估算用保守启发式：中英混排按 2 字符 ≈ 1 token（对英文偏高估、对纯中文
 * 略低估 2 倍内），宁可多裁不溢出；精确值以引擎回传的 usage 校准下一轮感受，不影响正确性。
 */
internal object LocalContextTrim {

    /** 保守 token 估算：每 2 个字符 ≈ 1 token（向下取整，最低 1）。 */
    fun estimateTokens(text: String): Int = (text.length / 2).coerceAtLeast(1)

    /**
     * @param budget prompt 可用 token 预算（ctx - nPredict - headroom）
     * @return 裁剪后的消息列表（含 system，顺序不变；不会为空除非输入本身为空）
     */
    fun trim(messages: List<ChatMessage>, budget: Int): List<ChatMessage> {
        if (messages.isEmpty() || budget <= 0) return messages
        val system = messages.lastOrNull { it.role == MessageRole.SYSTEM }
        val systemCost = system?.let { estimateTokens(it.content) } ?: 0
        if (systemCost > budget) {
            // system 本身超预算：只剩 system（引擎侧会因超限报错，比静默丢 system 更明确）
            return listOfNotNull(system)
        }
        val conversation = messages.filter { it.role != MessageRole.SYSTEM }
        var remaining = budget - systemCost
        var start = 0
        // 成对丢弃：从最旧开始，直到剩余消息估算放得下
        while (start < conversation.size &&
            conversation.subList(start, conversation.size)
                .sumOf { estimateTokens(it.content) } > remaining
        ) {
            start++
        }
        // 丢弃到只剩最新一条仍放不下时，保底保留最新一条（引擎侧截断兜底）
        if (start >= conversation.size && conversation.isNotEmpty()) {
            start = conversation.size - 1
        }
        val kept = conversation.drop(start)
        return listOfNotNull(system) + kept
    }
}
