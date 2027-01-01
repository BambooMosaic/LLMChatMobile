package com.bamboomosaic.llmchat.core.domain

import kotlinx.coroutines.flow.StateFlow

/**
 * 62 轮：本地 GGUF 模型注册条目（导入制，文件在应用私有目录 filesDir/localmodels/）。
 * 纯数据类；序列化 DTO 收敛在 core/data（SettingsStore，模式同 SshHostConfig）。
 */
data class LocalModelInfo(
    /** 注册条目 id（UUID，与文件名绑定：<id>.gguf）。 */
    val id: String,
    /** 展示名（导入时的文件名去扩展名）。 */
    val displayName: String,
    /** 存储文件名（<id>.gguf）。 */
    val fileName: String,
    /** 文件字节数。 */
    val sizeBytes: Long,
    /** 模型架构（GGUF general.architecture，如 qwen3 / llama / gemma3）。 */
    val architecture: String,
    /** 量化类型标签（GGUF general.file_type 映射，如 Q8_0）。 */
    val quantization: String,
    /** 参数量标签（GGUF general.size_label，如 0.6B；空 = 未知）。 */
    val parameterSize: String,
    /** 训练上下文长度（GGUF <arch>.context_length；0 = 未知）。 */
    val contextLength: Int,
    /** 是否自带聊天模板（GGUF tokenizer.chat_template）。 */
    val hasChatTemplate: Boolean,
    /** 聊天模板前若干字符（展示用，防止超长）。 */
    val chatTemplatePreview: String,
    /** 导入时间（epoch millis）。 */
    val importedAt: Long,
    /** 文件描述（llama_model_desc 同源的静态元数据组合，仅展示）。 */
    val modelDesc: String,
    /**
     * 64 轮：导入时的原始文件名（含 .gguf 扩展）。displayName 自 64 轮起为剥离量化
     * 后缀的派生名，原始名另存于此供追溯；旧注册表条目无此字段（decode 默认空串），
     * 此时 displayName 已含量化后缀，不做强制迁移（用户可在编辑对话框自行改名）。
     */
    val sourceFileName: String = "",
    /**
     * 64 轮：上下文长度覆盖（null = 跟随 llama.cpp 默认语义 n_ctx=0 == 模型训练
     * 上下文全量；显式值原样透传 JNI，不再有 62 轮的 8192 自动钳制）。
     */
    val ctxOverride: Int? = null,
    /** 64 轮：推理线程数（null = 自动 hardware_concurrency）。 */
    val threads: Int? = null,
    /**
     * 64 轮：每 context token 的 KV cache 字节（fp16 保守口径，导入时按 GGUF 元数据
     * 算一次：2×n_layer×n_emb_gqa×2B；0 = 元数据缺失/旧条目，预检跳过 KV 分项）。
     */
    val kvBytesPerToken: Long = 0,
    /**
     * 64 轮补：高级 JSON 参数（llama.cpp 加载期/采样覆盖层，白名单见 core/localllm
     * LocalAdvancedParams）。空串 = 未配置；非空经保存门禁校验（合法 JSON 对象 + 白名单
     * 键 + 类型/范围），加载模型时 C++ 适配层逐键映射（n_ctx/n_threads 在 Kotlin 侧
     * 先与简单字段合并，其余键原样透传）。
     */
    val advancedParamsJson: String = "",
)

/** 62 轮：本地引擎状态（UI 在模型管理页与错误横幅消费）。 */
sealed interface LocalEngineState {
    /** 未加载模型（引擎空闲）。 */
    data object Idle : LocalEngineState

    /** 模型加载中（读盘 + 初始化 KV，秒级~几十秒）。 */
    data object Loading : LocalEngineState

    /** 模型就绪，可对话。 */
    data object Ready : LocalEngineState

    /** 正在生成本轮回复。 */
    data object Generating : LocalEngineState

    /** 错误（加载失败/内存不足/文件丢失/架构不支持等，message 为已本地化前的原始描述）。 */
    data class Error(val message: String, val kind: LocalLlmErrorKind) : LocalEngineState
}

/** 62 轮：本地引擎错误分类（UI 按类映射三语文案）。 */
enum class LocalLlmErrorKind {
    /** so 缺失/ABI 不支持/加载失败。 */
    LOAD_FAILED,

    /** 架构不支持（llama.cpp 无法解析的 GGUF）。 */
    UNSUPPORTED_ARCH,

    /** 上下文溢出（裁剪后仍放不下）。 */
    CONTEXT_OVERFLOW,

    /** 内存不足（预检查或加载期失败）。 */
    OUT_OF_MEMORY,

    /** 模型文件丢失/损坏。 */
    MODEL_FILE_MISSING,

    /** 生成被用户取消。 */
    CANCELLED,

    /** 其他未知错误。 */
    UNKNOWN,
}

/** 63 轮：本地 Agent 路径的工具声明（OpenAI function calling 语义；parametersJson = JSON Schema 字符串）。 */
data class LocalToolSpec(
    val name: String,
    val description: String,
    val parametersJson: String,
)

/** 62 轮：本地一轮对话请求（与云端 sendChatStream 参数语义对齐的子集）。 */
data class LocalChatRequest(
    /** 完整历史（含 system；引擎自行裁剪到上下文预算内）。 */
    val messages: List<ChatMessage>,
    /** 最大生成 token 数（null = 默认 1024，内部与剩余上下文取小）。 */
    val maxTokens: Int? = null,
    val temperature: Float? = null,
    val topP: Float? = null,
    /**
     * 63 轮：Agent 本地路径的工具声明；null/空 = 普通聊天不透传（62 轮渲染路径字节不变）。
     * 非 null 时引擎走 jinja tools 透传渲染（minja 模板支持），模型按 <tool_call> 约定输出，
     * 解析在 core/agent 适配层（LocalAgentTurn）完成，domain 保持纯数据。
     */
    val tools: List<LocalToolSpec>? = null,
)

/** 62 轮：本地流式块（Delta 正文流；Reasoning 思考流与正文分开，模式同云端 SseEvent）。 */
sealed interface LocalChatChunk {
    data class Delta(val text: String) : LocalChatChunk
    data class Reasoning(val chunk: String) : LocalChatChunk

    /** 一轮生成完成（promptTokens 为真实计数；completionTokens 为真实 token 计数）。 */
    data class Completed(
        val promptTokens: Int,
        val completionTokens: Int,
        val timeMs: Long,
    ) : LocalChatChunk
}

/** 62 轮：本地引擎异常（sendChatStream 本地分支抛出，上层映射三语横幅）。 */
class LocalLlmException(val kind: LocalLlmErrorKind, message: String) : Exception(message)

/**
 * 62 轮：本地推理引擎抽象（core/localllm 的 llama.cpp 实现；桌面端无实现，永远走云端）。
 * 上层聊天流程（ChatRepositoryImpl 分流）只依赖此接口，不接触 llama.cpp / JNI。
 */
interface LocalLlmEngine {
    /** 引擎状态流。 */
    val state: StateFlow<LocalEngineState>

    /** 当前已加载模型 id（null = 无）。 */
    val loadedModelId: StateFlow<String?>

    /** 当前已加载模型注册信息（null = 无）。 */
    val loadedModel: StateFlow<LocalModelInfo?>

    /** 设备是否具备运行条件（ABI 匹配 + so 存在；不满足时上层永不到引擎）。 */
    fun isSupported(): Boolean

    /**
     * 加载模型（幂等：已加载同一模型直接返回）。加载期间再调用会挂起排队。
     * @param contextSize 请求上下文长度（0 = llama.cpp 默认语义：模型训练上下文全量；
     *   64 轮起不再有 min(8192, 训练值) 自动钳制——64 轮内存预检按有效 ctx 估 KV cache）
     * @param threads 推理线程数（0 = 自动 hardware_concurrency）
     * @throws LocalLlmException 加载失败（含内存预检查不足：模型体积×1.25 + KV cache 估算）
     */
    suspend fun load(model: LocalModelInfo, contextSize: Int = 0, threads: Int = 0)

    /** 卸载当前模型（生成中先取消再卸载）。幂等。 */
    suspend fun unload()

    /** 取消正在进行的生成（由流收集取消路径与停止按钮共用）。幂等。 */
    suspend fun cancel()

    /**
     * 流式生成一轮回复。调用前提 state == Ready（否则抛 NOT_LOADED 类异常）。
     * 收集端取消（stop 按钮）即停止生成；完成后发 [LocalChatChunk.Completed]。
     */
    fun stream(request: LocalChatRequest): FlowLocalChunks
}

/** 62 轮：本地流类型别名（保持 domain 无 coroutines-flow 之外的依赖面）。 */
typealias FlowLocalChunks = kotlinx.coroutines.flow.Flow<LocalChatChunk>

/**
 * 62 轮：本地分流决策器——sendChatStream 每轮先问一次；
 * 返回 null = 本轮走云端（未启用/未选模型/未加载/设备不支持）。
 */
fun interface LocalChatRouter {
    suspend fun activeEngine(): LocalLlmEngine?
}
