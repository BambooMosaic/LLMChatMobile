package com.bamboomosaic.llmchat.core.localllm

import com.bamboomosaic.llmchat.core.domain.LocalModelInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 64 轮补：高级 JSON 参数——白名单解析/校验、简单字段覆盖合并、KV 量化折减单测。
 * 覆盖：合法全量解析 / 空串=未配置 / 未知键拒绝 / 错型拒绝 / 嵌套值拒绝 / 体积上限 /
 * 数值范围 / cache 与 rope 枚举白名单 / 优先级合并（JSON > 简单字段）/ KV 折减保守口径。
 */
class LocalAdvancedParamsTest {

    private fun model(
        ctxOverride: Int? = null,
        threads: Int? = null,
        trained: Int = 40960,
        json: String = "",
        kvPerToken: Long = 57_344L,
    ) = LocalModelInfo(
        id = "m1",
        displayName = "Qwen3-0.6B",
        fileName = "m1.gguf",
        sizeBytes = 639_000_000L,
        architecture = "qwen3",
        quantization = "Q8_0",
        parameterSize = "0.6B",
        contextLength = trained,
        hasChatTemplate = true,
        chatTemplatePreview = "",
        importedAt = 0L,
        modelDesc = "qwen3 0.6B Q8_0",
        ctxOverride = ctxOverride,
        threads = threads,
        kvBytesPerToken = kvPerToken,
        advancedParamsJson = json,
    )

    private fun ok(text: String): LocalAdvancedParams.Parsed =
        (LocalAdvancedParams.validate(text) as LocalAdvancedParams.ValidationResult.Ok).params

    private fun err(text: String): String =
        (LocalAdvancedParams.validate(text) as LocalAdvancedParams.ValidationResult.Error).detail

    // ==================== 空配置 ====================

    @Test
    fun blankMeansNotConfigured() {
        for (text in listOf("", "   ", "\n")) {
            val r = LocalAdvancedParams.validate(text)
            assertTrue(r is LocalAdvancedParams.ValidationResult.Ok)
            val p = (r as LocalAdvancedParams.ValidationResult.Ok).params
            assertEquals(LocalAdvancedParams.EMPTY, p)
            assertFalse(p.isConfigured)
        }
    }

    @Test
    fun emptyObjectMeansNotConfigured() {
        val p = ok("{}")
        assertFalse(p.isConfigured)
    }

    // ==================== 合法解析 ====================

    @Test
    fun parsesAllWhitelistKeys() {
        val p = ok(
            """
            {
              "n_ctx": 8192,
              "n_threads": 4,
              "n_batch": 1024,
              "n_ubatch": 512,
              "flash_attn": true,
              "cache_type_k": "q8_0",
              "cache_type_v": "q4_0",
              "no_mmap": true,
              "mlock": false,
              "rope_scaling_type": "yarn",
              "rope_freq_base": 500000.0,
              "rope_freq_scale": 0.25,
              "temperature": 0.7,
              "top_k": 0,
              "top_p": 0.95,
              "min_p": 0.05,
              "repeat_penalty": 1.1
            }
            """.trimIndent(),
        )
        assertEquals(8192, p.nCtx)
        assertEquals(4, p.nThreads)
        assertEquals(1024, p.nBatch)
        assertEquals(512, p.nUbatch)
        assertEquals(true, p.flashAttn)
        assertEquals("q8_0", p.cacheTypeK)
        assertEquals("q4_0", p.cacheTypeV)
        assertEquals(true, p.noMmap)
        assertEquals(false, p.mlock)
        assertEquals("yarn", p.ropeScalingType)
        assertEquals(500000.0, p.ropeFreqBase!!, 1e-9)
        assertEquals(0.25, p.ropeFreqScale!!, 1e-9)
        assertEquals(0.7, p.temperature!!, 1e-9)
        assertEquals(0, p.topK)
        assertEquals(0.95, p.topP!!, 1e-9)
        assertEquals(0.05, p.minP!!, 1e-9)
        assertEquals(1.1, p.repeatPenalty!!, 1e-9)
        assertTrue(p.isConfigured)
    }

    @Test
    fun wholeNumberDoubleAcceptedForIntKeys() {
        assertEquals(4096, ok("""{"n_ctx": 4096.0}""").nCtx)
    }

    @Test
    fun yaarnAliasAccepted() {
        assertEquals("yaarn", ok("""{"rope_scaling_type": "yaarn"}""").ropeScalingType)
    }

    // ==================== 拒绝路径 ====================

    @Test
    fun unknownKeysRejectedAndListed() {
        val e = err("""{"n_ctx": 4096, "top_kk": 5, "foo": 1}""")
        assertTrue(e.contains("unknown key(s)"))
        assertTrue(e.contains("top_kk"))
        assertTrue(e.contains("foo"))
    }

    @Test
    fun wrongTypesRejected() {
        assertTrue(err("""{"n_ctx": "8192"}""").contains("n_ctx: expected integer"))
        assertTrue(err("""{"flash_attn": 1}""").contains("flash_attn: expected boolean"))
        assertTrue(err("""{"cache_type_k": true}""").contains("cache_type_k: expected string"))
        assertTrue(err("""{"top_p": "0.9"}""").contains("top_p: expected number"))
    }

    @Test
    fun nestedValuesRejected() {
        assertTrue(err("""{"n_ctx": {"a": 1}}""").contains("nested object/array not supported"))
        assertTrue(err("""{"top_k": [1]}""").contains("nested object/array not supported"))
    }

    @Test
    fun topLevelArrayAndBrokenJsonRejected() {
        assertTrue(err("[1,2]").contains("top level must be a JSON object"))
        assertTrue(err("\"bare string\"").contains("top level must be a JSON object"))
        assertTrue(err("""{"n_ctx": """).contains("invalid JSON"))
        assertTrue(err("{").contains("invalid JSON"))
    }

    @Test
    fun sizeLimitEnforced() {
        val big = """{"n_ctx": 1, "pad": "${"x".repeat(LocalAdvancedParams.MAX_TEXT_LENGTH)}"}"""
        // pad 是未知键，但先触达体积上限
        assertTrue(err(big).contains("8 KB limit"))
    }

    @Test
    fun numericRangesEnforced() {
        assertTrue(err("""{"n_ctx": -1}""").contains("n_ctx: must be >= 0"))
        assertTrue(err("""{"n_batch": 0}""").contains("n_batch: must be >= 1"))
        assertTrue(err("""{"temperature": 2.5}""").contains("temperature: must be in 0.0 ~ 2.0"))
        assertTrue(err("""{"top_p": 1.5}""").contains("top_p: must be in 0.0 ~ 1.0"))
        assertTrue(err("""{"min_p": -0.1}""").contains("min_p: must be in 0.0 ~ 1.0"))
        assertTrue(err("""{"repeat_penalty": 0.4}""").contains("repeat_penalty: must be in 0.5 ~ 2.0"))
        assertTrue(err("""{"rope_freq_base": -5}""").contains("rope_freq_base: must be >= 0"))
        // 合法边界不报错
        assertTrue(LocalAdvancedParams.validate("""{"temperature": 2.0, "top_p": 1.0, "repeat_penalty": 0.5, "top_k": 0}""") is LocalAdvancedParams.ValidationResult.Ok)
    }

    @Test
    fun cacheAndRopeEnumsEnforced() {
        assertTrue(err("""{"cache_type_k": "q7_0"}""").contains("cache_type_k: unsupported value"))
        assertTrue(err("""{"cache_type_v": "int8"}""").contains("cache_type_v: unsupported value"))
        assertTrue(err("""{"rope_scaling_type": "none2"}""").contains("rope_scaling_type: unsupported value"))
        // 白名单内全部通过
        for (t in LocalAdvancedParams.ALLOWED_CACHE_TYPES) {
            assertTrue(
                LocalAdvancedParams.validate("""{"cache_type_k": "$t"}""") is LocalAdvancedParams.ValidationResult.Ok,
            )
        }
    }

    @Test
    fun multipleErrorsCollectedTogether() {
        val e = err("""{"unknown_x": 1, "n_ctx": "abc", "top_p": 9}""")
        assertTrue(e.contains("unknown_x"))
        assertTrue(e.contains("n_ctx: expected integer"))
        assertTrue(e.contains("top_p: must be in 0.0 ~ 1.0"))
    }

    // ==================== 宽松解析（预检路径） ====================

    @Test
    fun parseLenientFallbacks() {
        assertNull(LocalAdvancedParams.parseLenient("not json"))
        assertNull(LocalAdvancedParams.parseLenient("[1]"))
        assertEquals(LocalAdvancedParams.EMPTY, LocalAdvancedParams.parseLenient(""))
        // 单键错型：该键 null，其余保留
        val p = LocalAdvancedParams.parseLenient("""{"n_ctx": "x", "mlock": true}""")!!
        assertNull(p.nCtx)
        assertEquals(true, p.mlock)
    }

    // ==================== 简单字段 × JSON 覆盖优先级 ====================

    @Test
    fun contextAndThreadsJsonOverridesSimpleFields() {
        // JSON 有 → 覆盖简单字段
        assertEquals(8192, LocalAdvancedParams.contextSizeOverride(model(ctxOverride = 4096, json = """{"n_ctx": 8192}""")))
        assertEquals(2, LocalAdvancedParams.threadsOverride(model(threads = 6, json = """{"n_threads": 2}""")))
        // JSON 无该键 → 简单字段
        assertEquals(4096, LocalAdvancedParams.contextSizeOverride(model(ctxOverride = 4096, json = """{"mlock": true}""")))
        assertEquals(6, LocalAdvancedParams.threadsOverride(model(threads = 6)))
        // 都无 → 0 哨兵（llama.cpp 默认语义）
        assertEquals(0, LocalAdvancedParams.contextSizeOverride(model()))
        assertEquals(0, LocalAdvancedParams.threadsOverride(model()))
        // JSON 坏 → 宽松回退简单字段
        assertEquals(4096, LocalAdvancedParams.contextSizeOverride(model(ctxOverride = 4096, json = "broken")))
    }

    @Test
    fun effectiveContextFollowsMergedPriority() {
        // JSON n_ctx > 简单字段 > 训练上下文 > 4096 兜底
        assertEquals(8192, LocalAdvancedParams.effectiveContextOf(model(ctxOverride = 4096, json = """{"n_ctx": 8192}""")))
        assertEquals(4096, LocalAdvancedParams.effectiveContextOf(model(ctxOverride = 4096)))
        assertEquals(40960, LocalAdvancedParams.effectiveContextOf(model()))
        assertEquals(4096, LocalAdvancedParams.effectiveContextOf(model(trained = 0)))
    }

    // ==================== KV 量化折减（保守口径） ====================

    @Test
    fun bytesPerElemMilliValues() {
        assertEquals(2000, LocalAdvancedParams.bytesPerElemMilli("f16"))
        assertEquals(2000, LocalAdvancedParams.bytesPerElemMilli("bf16"))
        // GGML 官方块结构精确换算（每 32 元素块）：q8_0=34B、q4_0=18B、q4_1=20B、q5_0=22B、q5_1=24B
        assertEquals(1063, LocalAdvancedParams.bytesPerElemMilli("q8_0"))  // 34/32=1.0625 向上取整
        assertEquals(563, LocalAdvancedParams.bytesPerElemMilli("q4_0"))   // 18/32=0.5625
        assertEquals(625, LocalAdvancedParams.bytesPerElemMilli("q4_1"))   // 20/32=0.625
        assertEquals(688, LocalAdvancedParams.bytesPerElemMilli("q5_0"))   // 22/32=0.6875
        assertEquals(750, LocalAdvancedParams.bytesPerElemMilli("q5_1"))   // 24/32=0.75
        assertEquals(2000, LocalAdvancedParams.bytesPerElemMilli("int8"))  // 未知类型回退 fp16（保守）
    }

    @Test
    fun kvPerTokenPassthroughWhenNoCacheTypes() {
        assertEquals(57_344L, LocalAdvancedParams.kvPerTokenBytes(57_344L, null, null))
        assertEquals(0L, LocalAdvancedParams.kvPerTokenBytes(0L, "q8_0", "q8_0"))
        assertEquals(0L, LocalAdvancedParams.kvPerTokenBytes(-1L, null, "q8_0"))
    }

    @Test
    fun kvPerTokenQuantizedHalvesWithCeiling() {
        // 仅 K 量化：K 半边按 q8_0（0.5315×fp16）折减并向上取整，V 保持 fp16
        val base = 57_344L  // K=28672 + V=28672
        val kOnly = LocalAdvancedParams.kvPerTokenBytes(base, "q8_0", null)
        val expectedK = (28_672L * 1063 + 1999) / 2000  // ceil(28672×0.5315)=15243
        assertEquals(expectedK + 28_672L, kOnly)
        assertTrue(kOnly < base && kOnly > base / 2)  // 确实折减且不越过下界
        // 双侧 q4_0：≈ base × 0.563/2 × 2 = base×0.2815
        val both = LocalAdvancedParams.kvPerTokenBytes(base, "q4_0", "q4_0")
        val expectedEach = (28_672L * 563 + 1999) / 2000  // 8071
        assertEquals(expectedEach * 2, both)
        // 保守性：向上取整不小于精确值
        assertTrue(both >= 57_344L * 563 / 2000)
    }

    @Test
    fun effectiveKvPerTokenReadsModelJson() {
        assertEquals(57_344L, LocalAdvancedParams.effectiveKvPerToken(model()))
        assertEquals(
            LocalAdvancedParams.kvPerTokenBytes(57_344L, "q8_0", "q4_0"),
            LocalAdvancedParams.effectiveKvPerToken(model(json = """{"cache_type_k": "q8_0", "cache_type_v": "q4_0"}""")),
        )
        // 坏 JSON 回退注册表 fp16 口径
        assertEquals(57_344L, LocalAdvancedParams.effectiveKvPerToken(model(json = "broken")))
    }

    @Test
    fun estimateRamBytesUsesReducedKvWhenQuantized() {
        // 经 LocalModelStore.estimateRamBytes 同款公式验证折减进入内存预检：
        // base = size×1.25；KV = kvPerToken × ctx
        val m = model(json = """{"cache_type_k": "q8_0", "cache_type_v": "q8_0"}""")
        val kvReduced = LocalAdvancedParams.effectiveKvPerToken(m)
        val total = (m.sizeBytes * 5 / 4) + KvCacheEstimate.totalBytes(kvReduced, 40960)
        assertTrue(total < (m.sizeBytes * 5 / 4) + KvCacheEstimate.totalBytes(57_344L, 40960))
    }

    // ==================== UI 提示行 ====================

    @Test
    fun keysHintCoversAllKnownKeys() {
        val hint = LocalAdvancedParams.keysHint()
        for (key in LocalAdvancedParams.KNOWN_KEYS) {
            // cache_type_k/v 在提示行合并为「cache_type_k/v」形态
            val token = if (key == "cache_type_v") "cache_type_k/v" else key
            assertTrue("hint missing $key", hint.contains(token))
        }
    }
}
