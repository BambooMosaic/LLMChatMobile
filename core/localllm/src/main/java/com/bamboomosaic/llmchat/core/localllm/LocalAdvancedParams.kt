package com.bamboomosaic.llmchat.core.localllm

import com.bamboomosaic.llmchat.core.domain.LocalModelInfo
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * 64 轮补：逐模型「高级 JSON 参数」——llama.cpp 加载期/采样参数的白名单解析、校验与
 * 内存预检联动（纯 JVM，无 Android 依赖，单测直接覆盖）。
 *
 * 分层语义（与编辑对话框简单字段的关系）：
 * - 简单字段（上下文输入框/线程数）先套，JSON 有同名键（n_ctx/n_threads）则覆盖简单字段
 *   ——JSON 是高级覆盖层。合并在 Kotlin 侧完成（[contextSizeOverride]/[threadsOverride]），
 *   内存预检与引擎 load 用同一合并值；C++ 适配层跳过这两键避免双写口径分叉。
 * - 其余键（批大小/flash_attn/KV 量化/mmap/rope/采样）JSON 原样下发 C++，加载前/采样器
 *   重建时生效；非法值由 llama.cpp 报错并经既有横幅透出。
 *
 * 校验规则：空串/空白 = 未配置；顶层必须 JSON 对象；≤8KB；值必须是标量（bool/number/
 * string——对象/数组一律拒绝，同时天然满足 ≤4 层深度限制）；未知键拒绝；已知键类型与
 * 轻量数值范围校验。校验失败 UI 禁用保存并显示错误（英文技术细节 + 三语前缀）。
 *
 * 宽松解析（[parseLenient]）：预检/估算路径用——解析失败或类型不符整体回退 null
 * （回退注册表简单字段与 fp16 KV 口径），绝不因坏 JSON 抛异常阻塞加载。
 */
object LocalAdvancedParams {

    // ==================== 白名单 ====================

    /** 已知键集合（校验错误与 UI 支持键说明共用）。 */
    val KNOWN_KEYS: List<String> = listOf(
        "n_ctx", "n_threads", "n_batch", "n_ubatch", "flash_attn",
        "cache_type_k", "cache_type_v", "no_mmap", "mlock",
        "rope_scaling_type", "rope_freq_base", "rope_freq_scale",
        "temperature", "top_k", "top_p", "min_p", "repeat_penalty",
    )

    /** KV cache 量化档位（与 C++ 适配层 ggml_type_from_name 映射一一对应）。 */
    val ALLOWED_CACHE_TYPES: List<String> =
        listOf("f16", "bf16", "q8_0", "q4_0", "q4_1", "q5_0", "q5_1")

    /** RoPE 外推档位（yarn 为 llama.cpp 拼写；yaarn 为别名宽容）。 */
    val ROPE_SCALING_TYPES: List<String> = listOf("none", "linear", "yarn", "yaarn")

    /** 单条文本上限（防滥用；超限直接拒绝）。 */
    const val MAX_TEXT_LENGTH = 8 * 1024

    // ==================== 解析产物 ====================

    /** 全空（未配置任何键）。 */
    val EMPTY: Parsed = Parsed()

    /**
     * 解析产物（全部可空 = 该键未配置）。类型已按白名单收窄：
     * int 键为 Int、bool 键为 Boolean、number 键为 Double、string 键为 String。
     */
    data class Parsed(
        val nCtx: Int? = null,
        val nThreads: Int? = null,
        val nBatch: Int? = null,
        val nUbatch: Int? = null,
        val flashAttn: Boolean? = null,
        val cacheTypeK: String? = null,
        val cacheTypeV: String? = null,
        val noMmap: Boolean? = null,
        val mlock: Boolean? = null,
        val ropeScalingType: String? = null,
        val ropeFreqBase: Double? = null,
        val ropeFreqScale: Double? = null,
        val temperature: Double? = null,
        val topK: Int? = null,
        val topP: Double? = null,
        val minP: Double? = null,
        val repeatPenalty: Double? = null,
    ) {
        /** 是否配置了任一键（UI「已配置」标识；空对象 {} 也算未配置）。
         *  与全新默认实例比较（不能引用外层 EMPTY——其构造期自引用会恒 true）。 */
        val isConfigured: Boolean get() = this != Parsed()
    }

    /** 校验结果：Ok 携带解析产物；Error 携带英文技术细节（UI 加三语前缀展示）。 */
    sealed interface ValidationResult {
        data class Ok(val params: Parsed) : ValidationResult
        data class Error(val detail: String) : ValidationResult
    }

    private val json = Json { ignoreUnknownKeys = true }

    // ==================== 校验（保存门禁） ====================

    /**
     * 保存门禁校验。空串/空白 = 未配置（Ok(EMPTY)）；失败收集全部错误以 "; " 连接。
     * 错误细节为英文技术文案（键名本身即英文，校验器不接 i18n），UI 层加三语前缀。
     */
    fun validate(text: String): ValidationResult {
        if (text.isBlank()) return ValidationResult.Ok(EMPTY)
        if (text.length > MAX_TEXT_LENGTH) {
            return ValidationResult.Error("text exceeds 8 KB limit (${text.length} chars)")
        }
        val root = runCatching { json.parseToJsonElement(text) }.getOrElse {
            return ValidationResult.Error(
                "invalid JSON: ${it.message?.take(160) ?: it.javaClass.simpleName}",
            )
        }
        if (root !is JsonObject) {
            return ValidationResult.Error("top level must be a JSON object")
        }
        val errors = mutableListOf<String>()
        val unknown = root.keys.filterNot { it in KNOWN_KEYS }
        if (unknown.isNotEmpty()) {
            errors += "unknown key(s): ${unknown.joinToString(", ")}"
        }
        for ((key, value) in root) {
            if (key !in KNOWN_KEYS) continue
            validateValue(key, value)?.let { errors += it }
        }
        if (errors.isNotEmpty()) return ValidationResult.Error(errors.joinToString("; "))
        return ValidationResult.Ok(fromObject(root))
    }

    /** 单键校验：类型 + 轻量数值范围；返回 null = 通过。 */
    private fun validateValue(key: String, value: kotlinx.serialization.json.JsonElement): String? {
        if (value is JsonObject || value is JsonArray) {
            return "$key: nested object/array not supported (scalar values only)"
        }
        val prim = value as? JsonPrimitive ?: JsonNull
        return when (key) {
            "n_ctx" -> intRange(key, prim, min = 0)
            "n_threads" -> intRange(key, prim, min = 0, hint = "0 = auto")
            "n_batch", "n_ubatch" -> intRange(key, prim, min = 1)
            "top_k" -> intRange(key, prim, min = 0, hint = "0 = vocab size")
            "flash_attn", "no_mmap", "mlock" ->
                if (boolOf(prim) != null) null else "$key: expected boolean (true/false)"
            "cache_type_k", "cache_type_v" -> strChoice(key, prim, ALLOWED_CACHE_TYPES)
            "rope_scaling_type" -> strChoice(key, prim, ROPE_SCALING_TYPES, display = "none / linear / yarn")
            "rope_freq_base" -> doubleRange(key, prim, min = 0.0, max = null, hint = "0 = from model")
            "rope_freq_scale" -> doubleRange(key, prim, min = 0.0, max = null, hint = "0 = from model")
            "temperature" -> doubleRange(key, prim, min = 0.0, max = 2.0)
            "top_p", "min_p" -> doubleRange(key, prim, min = 0.0, max = 1.0)
            "repeat_penalty" -> doubleRange(key, prim, min = 0.5, max = 2.0)
            else -> null  // KNOWN_KEYS 全覆盖，防御分支
        }
    }

    /** 字符串枚举键校验（类型 + 白名单；display 覆盖默认的 allowed 列表展示）。返回 null = 通过。 */
    private fun strChoice(key: String, prim: JsonPrimitive, allowed: List<String>, display: String? = null): String? {
        val s = strOf(prim) ?: return "$key: expected string"
        if (s !in allowed) {
            return "$key: unsupported value \"$s\" (allowed: ${(display ?: allowed.joinToString(", "))})"
        }
        return null
    }

    /** 整数键校验（类型 + 下限）。返回 null = 通过。 */
    private fun intRange(key: String, prim: JsonPrimitive, min: Long, hint: String = ""): String? {
        val v = intOf(prim) ?: return "$key: expected integer"
        if (v < min) {
            val tail = if (hint.isNotEmpty()) " ($hint)" else ""
            return "$key: must be >= $min$tail"
        }
        return null
    }

    /** 数字键校验（类型 + 闭区间；max null = 不设上限）。返回 null = 通过。 */
    private fun doubleRange(key: String, prim: JsonPrimitive, min: Double, max: Double?, hint: String = ""): String? {
        val v = doubleOf(prim) ?: return "$key: expected number"
        if (v < min || (max != null && v > max)) {
            val bound = if (max != null) "must be in $min ~ $max" else "must be >= $min"
            val tail = if (hint.isNotEmpty()) " ($hint)" else ""
            return "$key: $bound$tail"
        }
        return null
    }

    // ==================== 基础类型判定（自实现，避开 booleanOrNull 的版本差异） ====================

    private fun isBool(p: JsonPrimitive): Boolean =
        !p.isString && (p.content == "true" || p.content == "false")

    private fun boolOf(p: JsonPrimitive): Boolean? =
        if (isBool(p)) p.content == "true" else null

    private fun strOf(p: JsonPrimitive): String? = if (p is JsonNull) null else p.content.takeIf { p.isString }

    /** JSON 整数（或整值 double 如 4096.0）→ Int。 */
    private fun intOf(p: JsonPrimitive): Int? {
        if (p.isString || p is JsonNull) return null
        p.content.toIntOrNull()?.let { return it }
        val d = p.content.toDoubleOrNull() ?: return null
        return if (d == kotlin.math.floor(d) && d >= Int.MIN_VALUE && d <= Int.MAX_VALUE) d.toInt() else null
    }

    /** JSON 数字（整型或浮点，字符串不算）→ Double。 */
    private fun doubleOf(p: JsonPrimitive): Double? {
        if (p.isString || p is JsonNull) return null
        return p.content.toDoubleOrNull()
    }

    /** 已通过校验的 JsonObject → Parsed（与 [validate] 同口径的宽松逐键提取）。 */
    private fun fromObject(root: JsonObject): Parsed {
        fun prim(key: String): JsonPrimitive? = root[key] as? JsonPrimitive
        return Parsed(
            nCtx = prim("n_ctx")?.let { intOf(it) },
            nThreads = prim("n_threads")?.let { intOf(it) },
            nBatch = prim("n_batch")?.let { intOf(it) },
            nUbatch = prim("n_ubatch")?.let { intOf(it) },
            flashAttn = prim("flash_attn")?.let { boolOf(it) },
            cacheTypeK = prim("cache_type_k")?.let { strOf(it) },
            cacheTypeV = prim("cache_type_v")?.let { strOf(it) },
            noMmap = prim("no_mmap")?.let { boolOf(it) },
            mlock = prim("mlock")?.let { boolOf(it) },
            ropeScalingType = prim("rope_scaling_type")?.let { strOf(it) },
            ropeFreqBase = prim("rope_freq_base")?.let { doubleOf(it) },
            ropeFreqScale = prim("rope_freq_scale")?.let { doubleOf(it) },
            temperature = prim("temperature")?.let { doubleOf(it) },
            topK = prim("top_k")?.let { intOf(it) },
            topP = prim("top_p")?.let { doubleOf(it) },
            minP = prim("min_p")?.let { doubleOf(it) },
            repeatPenalty = prim("repeat_penalty")?.let { doubleOf(it) },
        )
    }

    // ==================== 宽松解析（预检/估算路径） ====================

    /**
     * 预检/估算用的宽松解析：任何失败（坏 JSON/顶层非对象）整体返回 null，
     * 调用方回退注册表简单字段与 fp16 KV 口径。单键类型不符时该项为 null（其余键保留）。
     */
    fun parseLenient(text: String): Parsed? {
        if (text.isBlank()) return EMPTY
        val root = runCatching { json.parseToJsonElement(text) }.getOrNull() as? JsonObject ?: return null
        return fromObject(root)
    }

    // ==================== 简单字段 × JSON 覆盖（单一口径） ====================

    /**
     * 引擎 load 的上下文请求值：JSON n_ctx 覆盖编辑对话框简单字段（优先级：JSON > 简单字段）；
     * 均未配置 → 0（llama.cpp 默认语义 = 训练上下文全量）。
     */
    fun contextSizeOverride(model: LocalModelInfo): Int =
        parseLenient(model.advancedParamsJson)?.nCtx ?: model.ctxOverride ?: 0

    /** 引擎 load 的线程请求值：JSON n_threads 覆盖简单字段；均未配置 → 0（自动）。 */
    fun threadsOverride(model: LocalModelInfo): Int =
        parseLenient(model.advancedParamsJson)?.nThreads ?: model.threads ?: 0

    /** 有效上下文（预检/设备卡口径）：JSON n_ctx > 简单字段 > 训练上下文 > 4096 兜底。 */
    fun effectiveContextOf(model: LocalModelInfo): Int =
        KvCacheEstimate.effectiveContext(contextSizeOverride(model).takeIf { it > 0 }, model.contextLength)

    // ==================== KV 量化折减（保守口径） ====================

    /**
     * 每元素毫字节（×1000 向上取整，保守方向）——GGML 官方块结构精确换算：
     * f16/bf16=2.000；q8_0=34B/32=1.0625→1063；q4_0=18B/32=0.5625→563；
     * q4_1=20B/32=0.625；q5_0=22B/32=0.6875→688；q5_1=24B/32=0.75。
     * 未知类型回退 fp16（2000，保守=高估内存）。
     */
    fun bytesPerElemMilli(cacheType: String): Int = when (cacheType) {
        "q8_0" -> 1063
        "q4_0" -> 563
        "q4_1" -> 625
        "q5_0" -> 688
        "q5_1" -> 750
        else -> 2000  // f16 / bf16 / 未知
    }

    private fun ceilDiv(a: Long, b: Long): Long = (a + b - 1) / b

    /**
     * KV cache 每 token 字节的量化折减。baseKvPerToken 为注册表 fp16 口径
     * （K+V 两份 = 2×n_layer×n_emb_gqa×2B）；cache_type_k/v 指定量化时对应半边按
     * [bytesPerElemMilli] 折减，另一侧保持 fp16；全部向上取整（保守=宁高勿低）。
     * base ≤ 0（元数据缺失/旧条目）返回 0，调用方跳过 KV 分项。
     */
    fun kvPerTokenBytes(baseKvPerToken: Long, cacheTypeK: String?, cacheTypeV: String?): Long {
        if (baseKvPerToken <= 0L) return 0L
        if (cacheTypeK == null && cacheTypeV == null) return baseKvPerToken
        val halfFp16 = baseKvPerToken / 2
        val otherFp16 = baseKvPerToken - halfFp16
        val kPart = cacheTypeK?.let { ceilDiv(halfFp16 * bytesPerElemMilli(it), 2000L) } ?: halfFp16
        val vPart = cacheTypeV?.let { ceilDiv(otherFp16 * bytesPerElemMilli(it), 2000L) } ?: otherFp16
        return kPart + vPart
    }

    /** 模型注册条目 × JSON cache 类型 → 折减后每 token KV 字节（无效 JSON 回退注册表值）。 */
    fun effectiveKvPerToken(model: LocalModelInfo): Long {
        val parsed = parseLenient(model.advancedParamsJson)
        return kvPerTokenBytes(model.kvBytesPerToken, parsed?.cacheTypeK, parsed?.cacheTypeV)
    }

    // ==================== UI 提示行 ====================

    /** 支持键说明（编辑器顶部一行；类型标签与校验口径一致）。 */
    fun keysHint(): String = listOf(
        "n_ctx(int)", "n_threads(int)", "n_batch(int)", "n_ubatch(int)", "flash_attn(bool)",
        "cache_type_k/v(str: ${ALLOWED_CACHE_TYPES.joinToString("/")})",
        "no_mmap(bool)", "mlock(bool)",
        "rope_scaling_type(str: none/linear/yarn)",
        "rope_freq_base(num)", "rope_freq_scale(num)",
        "temperature(num)", "top_k(int)", "top_p(num)", "min_p(num)", "repeat_penalty(num)",
    ).joinToString("  ")
}
