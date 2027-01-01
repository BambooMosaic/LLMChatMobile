package com.bamboomosaic.llmchat.core.localllm

/**
 * 64 轮：本地模型命名与内存估算的纯函数（无 Android 依赖，JVM 单测直接覆盖）。
 */
internal object QuantNaming {

    /**
     * llama.cpp 量化命名族（大写严格匹配）：
     * - 前缀 IQ|Q + 单个数字（1~8）；
     * - 尾段四族：canonical K（_K、_K_S/_K_M/_K_L）、canonical 数字（_0/_1…）、
     *   canonical 尺寸级（_XXS/_XS/_XXL/_NL/_S/_M/_L，IQ 族常用）、compact K（K/KM/KS/KL，如 Q4KM）；
     * - 量化 token 位于名称末尾，与基名之间可带 `-`、`_`、`.` 分隔符或直接相连；
     * - 小写（q4_k_m）、非量化尾缀（-instruct/-Chat）一律不动；剥完为空保留原名兜底。
     */
    private val QUANT_TAIL = Regex(
        "^(.+?)[-_.]?(?:IQ|Q)[1-8](?:_K(?:_[SML])?|_[0-9]|_(?:XXS|XXL|XS|NL|S|M|L)|K[SML]?)$"
    )

    /**
     * 剥离末尾的量化档位后缀：`Qwen3-0.6B-Q8_0` → `Qwen3-0.6B`、`qwen3.5-0.8B-Q4KM` → `qwen3.5-0.8B`。
     * 不匹配（无量化后缀/全名即量化 token）时原样返回。
     */
    fun stripQuantSuffix(name: String): String {
        val m = QUANT_TAIL.find(name) ?: return name
        return m.groupValues[1]
    }
}

/** 64 轮：KV cache 字节估算（纯函数；导入时算每 token 体积入注册表，预检处纯算术无文件 IO）。 */
object KvCacheEstimate {

    /**
     * 每 context token 的 KV 字节（保守口径 fp16 = 2 字节/元素；q8_0 KV 实际 1~2B/元素
     * 量级，按上限估）：2（K 与 V 两份）× n_layer × n_emb_gqa × bytes_per。
     * 任一维度非正返回 0（元数据缺失时调用方跳过 KV 分项，只按模型体积估算）。
     */
    fun perTokenBytes(nLayer: Int, nEmbGqa: Int, bytesPerElem: Int = 2): Long {
        if (nLayer <= 0 || nEmbGqa <= 0) return 0L
        return 2L * nLayer * nEmbGqa * bytesPerElem
    }

    /** 每 token 字节 × 上下文长度 = KV 总量（任一项非正返回 0）。 */
    fun totalBytes(perToken: Long, ctx: Int): Long =
        if (perToken <= 0 || ctx <= 0) 0L else perToken * ctx

    /** 有效上下文取值口径：显式覆盖优先，否则模型训练上下文，均未知回退 4096（保守中值）。 */
    const val DEFAULT_CTX_FALLBACK = 4096

    fun effectiveContext(ctxOverride: Int?, trainedContext: Int): Int =
        ctxOverride?.takeIf { it > 0 }
            ?: trainedContext.takeIf { it > 0 }
            ?: DEFAULT_CTX_FALLBACK
}
