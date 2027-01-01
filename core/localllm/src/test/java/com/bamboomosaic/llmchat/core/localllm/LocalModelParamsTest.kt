package com.bamboomosaic.llmchat.core.localllm

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 64 轮：量化后缀剥离 + KV cache 估算纯函数单测。
 * 覆盖 llama.cpp 量化命名族（Q/IQ 前缀 × K 分级/数字段/尺寸级/compact 形态），
 * 非量化尾缀不剥、剥完为空保原名兜底、KV 每 token 字节与有效上下文口径。
 */
class LocalModelParamsTest {

    // ==================== 剥离：规格示例与量化命名族 ====================

    @Test
    fun stripsSpecExamples() {
        assertEquals("qwen3.5-0.8B", QuantNaming.stripQuantSuffix("qwen3.5-0.8B-Q4KM"))
        assertEquals("Qwen3-0.6B", QuantNaming.stripQuantSuffix("Qwen3-0.6B-Q8_0"))
        assertEquals("model", QuantNaming.stripQuantSuffix("model-Q4_K_M"))
        assertEquals("llama-3.2-1B", QuantNaming.stripQuantSuffix("llama-3.2-1B-IQ4_XS"))
        assertEquals("glm-4", QuantNaming.stripQuantSuffix("glm-4-Q2_K_S"))
        assertEquals("chat", QuantNaming.stripQuantSuffix("chat-Q6_K"))
    }

    @Test
    fun stripsLegacyDigitQuants() {
        assertEquals("gpt-2", QuantNaming.stripQuantSuffix("gpt-2-Q4_0"))
        assertEquals("m", QuantNaming.stripQuantSuffix("m-Q5_1"))
        assertEquals("LLaMA-7B", QuantNaming.stripQuantSuffix("LLaMA-7B-Q8_0"))
    }

    @Test
    fun stripsKQuantGrades() {
        assertEquals("Qwen3-4B", QuantNaming.stripQuantSuffix("Qwen3-4B-Q3_K_L"))
        assertEquals("phi", QuantNaming.stripQuantSuffix("phi-Q4_K_S"))
        assertEquals("base", QuantNaming.stripQuantSuffix("base-Q5_K_M"))
        assertEquals("k", QuantNaming.stripQuantSuffix("k-Q2_K"))
    }

    @Test
    fun stripsIQuantFamily() {
        assertEquals("tiny", QuantNaming.stripQuantSuffix("tiny-IQ1_S"))
        assertEquals("tiny", QuantNaming.stripQuantSuffix("tiny-IQ1_M"))
        assertEquals("xs", QuantNaming.stripQuantSuffix("xs-IQ2_XXS"))
        assertEquals("xs", QuantNaming.stripQuantSuffix("xs-IQ3_S"))
        assertEquals("xs", QuantNaming.stripQuantSuffix("xs-IQ4_NL"))
    }

    @Test
    fun stripsCompactForms() {
        assertEquals("qwen3.5-0.8B", QuantNaming.stripQuantSuffix("qwen3.5-0.8B-Q6K"))
        assertEquals("qwen3.5-0.8B", QuantNaming.stripQuantSuffix("qwen3.5-0.8B-Q4KS"))
    }

    @Test
    fun stripsUnderscoreAndDotSeparatorsAndAttached() {
        assertEquals("Qwen3-0.6B", QuantNaming.stripQuantSuffix("Qwen3-0.6B_Q8_0"))
        assertEquals("model.Q8base", QuantNaming.stripQuantSuffix("model.Q8base.Q8_0"))
        assertEquals("q8base", QuantNaming.stripQuantSuffix("q8baseQ8_0"))
    }

    // ==================== 不剥：非量化尾缀 / 大小写 / 兜底 ====================

    @Test
    fun keepsNonQuantSuffixes() {
        assertEquals("qwen3.5-0.8B-instruct", QuantNaming.stripQuantSuffix("qwen3.5-0.8B-instruct"))
        assertEquals("Qwen3-0.6B-Chat", QuantNaming.stripQuantSuffix("Qwen3-0.6B-Chat"))
        assertEquals("model-fp16", QuantNaming.stripQuantSuffix("model-fp16"))
        assertEquals("story-v2", QuantNaming.stripQuantSuffix("story-v2"))
    }

    @Test
    fun keepsLowercaseQuant() {
        // 大写严格：小写 q4_k_m 不剥（保守，可改名兜底）
        assertEquals("model-q4_k_m", QuantNaming.stripQuantSuffix("model-q4_k_m"))
    }

    @Test
    fun keepsBareQuantTokenWithoutTail() {
        // 无尾段（裸 Q4 / Q8）不剥——避免把产品名当量化
        assertEquals("phone-Q8", QuantNaming.stripQuantSuffix("phone-Q8"))
        assertEquals("chip-Q4", QuantNaming.stripQuantSuffix("chip-Q4"))
    }

    @Test
    fun keepsOriginalWhenStripWouldEmpty() {
        // 全名即量化 token（无基名）→ 保留原名兜底
        assertEquals("Q8_0", QuantNaming.stripQuantSuffix("Q8_0"))
        assertEquals("Q4KM", QuantNaming.stripQuantSuffix("Q4KM"))
    }

    @Test
    fun stripsOnlyTrailingQuant() {
        // 双量化名剥末段；前段含量化 token 不影响
        assertEquals("model-Q8_0", QuantNaming.stripQuantSuffix("model-Q8_0-Q4_K_M"))
    }

    @Test
    fun keepsIncompleteTrailingDigit() {
        assertEquals("model-Q8_00", QuantNaming.stripQuantSuffix("model-Q8_00"))
    }

    @Test
    fun emptyAndPlainNamesPassThrough() {
        assertEquals("", QuantNaming.stripQuantSuffix(""))
        assertEquals("m", QuantNaming.stripQuantSuffix("m"))
    }

    // ==================== KV cache 估算 ====================

    @Test
    fun perTokenBytesMatchesFormula() {
        // Qwen3-0.6B：28 层 × n_emb_gqa=512（key_length 64 × 8 KV 头）→ 2×28×512×2B = 57344 B/token
        assertEquals(57_344L, KvCacheEstimate.perTokenBytes(28, 512))
        // 非法维度返回 0
        assertEquals(0L, KvCacheEstimate.perTokenBytes(0, 512))
        assertEquals(0L, KvCacheEstimate.perTokenBytes(28, 0))
    }

    @Test
    fun totalBytesScalesWithContext() {
        // Qwen3-0.6B @ 训练上下文 40960：57344 × 40960 = 2,348,810,240B ≈ 2.19GiB（默认语义的内存压力实感）
        assertEquals(2_348_810_240L, KvCacheEstimate.totalBytes(57_344L, 40_960))
        assertEquals(0L, KvCacheEstimate.totalBytes(0L, 40_960))
        assertEquals(0L, KvCacheEstimate.totalBytes(57_344L, 0))
    }

    @Test
    fun effectiveContextPrefersOverrideThenTrainedThenFallback() {
        assertEquals(8192, KvCacheEstimate.effectiveContext(8192, 40_960))
        assertEquals(40_960, KvCacheEstimate.effectiveContext(null, 40_960))
        assertEquals(40_960, KvCacheEstimate.effectiveContext(0, 40_960)) // 0 视为未指定 → 训练值
        assertEquals(8192, KvCacheEstimate.effectiveContext(null, 8192))
        assertEquals(4096, KvCacheEstimate.effectiveContext(null, 0)) // 训练值未知 → 4096 兜底
    }
}
