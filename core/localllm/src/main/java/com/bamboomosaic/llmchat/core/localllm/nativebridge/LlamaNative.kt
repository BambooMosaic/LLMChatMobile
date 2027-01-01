package com.bamboomosaic.llmchat.core.localllm.nativebridge

/**
 * 62 轮：llama.cpp JNI 薄门面（core/localllm 专用）。
 *
 * C++ 侧为 [ai_chat.cpp]（源自 llama.cpp v1.3.0 官方 examples/llama.android/lib，
 * JNI 符号前缀按本类全限定名适配）。上游 10 个函数语义不变；62 轮新增扩展函数
 * （全量对话渲染 / 上下文参数化 / 采样参数 / usage / 思考标签）见文件尾部。
 *
 * 线程约定：所有方法都必须在单线程派发器（Llama llamaDispatcher）上调用——
 * C++ 层静态资源无锁保护。System.loadLibrary 只发生一次（[getInstance]）。
 */
class LlamaNative private constructor(nativeLibDir: String) {

    companion object {
        @Volatile
        private var instance: LlamaNative? = null

        /**
         * 创建或获取单例；首次调用执行 System.loadLibrary + native init（加载 GGML 后端）。
         * @throws UnsatisfiedLinkError so 缺失或 ABI 不匹配（调用方应先做 isSupported 检查）
         */
        fun getInstance(nativeLibDir: String): LlamaNative =
            instance ?: synchronized(this) {
                instance ?: LlamaNative(nativeLibDir).also { instance = it }
            }
    }

    // ===== 上游 JNI（ai_chat.cpp 同名函数，符号前缀按本类适配）=====

    private external fun init(nativeLibDir: String)
    private external fun load(modelPath: String): Int
    private external fun prepare(): Int
    private external fun systemInfo(): String
    private external fun processSystemPrompt(systemPrompt: String): Int
    private external fun processUserPrompt(userPrompt: String, predictLength: Int): Int
    private external fun generateNextToken(): String?
    private external fun unload()
    private external fun shutdown()

    init {
        System.loadLibrary("llmchat-native")
        init(nativeLibDir)
    }

    /** 暴露给模块内部（LocalLlmServiceImpl 单线程派发器上调用）。 */
    internal fun nativeLoad(path: String): Int = load(path)
    internal fun nativePrepare(): Int = prepare()
    internal fun nativeSystemInfo(): String = systemInfo()
    internal fun nativeGenerateNextToken(): String? = generateNextToken()
    internal fun nativeUnload() = unload()
    internal fun nativeShutdown() = shutdown()

    // ===== 62 轮扩展（ai_chat.cpp 尾部新增函数）=====

    /** 设置请求上下文长度（0 = llama.cpp 默认语义：模型训练上下文全量；64 轮起无 8192 钳制）。 */
    external fun setRequestedContextSize(nCtx: Int)

    /** 64 轮：设置推理线程数（0 = 自动 hardware_concurrency 收敛）；prepare() 建 context 时生效。 */
    external fun setRequestedThreads(nThreads: Int)

    /**
     * 64 轮补：下发高级 JSON 参数（llama.cpp 加载期/采样覆盖层，白名单见
     * LocalAdvancedParams）。加载模型前调用；空串 = 清空回默认（防上一模型残留）。
     * n_ctx/n_threads 两键 C++ 侧跳过——与简单字段的合并在 Kotlin 侧完成。
     */
    external fun setAdvancedParams(json: String)

    /** 设置本轮采样参数（top_p <= 0 表示不设置）。 */
    external fun setSamplingParams(temp: Float, topP: Float)

    /** 模型训练上下文长度（未加载返回 0）。 */
    external fun nCtxTrain(): Int

    /** 实际生效上下文长度（load 收敛后的值）。 */
    external fun effectiveContextSize(): Int

    /** 上一轮全量对话渲染后的真实 prompt token 数（usage 统计数据源）。 */
    external fun lastPromptTokens(): Int

    /** 模型描述（llama_model_desc，如 "qwen3 0.6B Q8_0"；未加载返回空串）。 */
    external fun modelDesc(): String

    /**
     * 全量对话渲染 + 预填充。
     * @param systemPrompt 系统提示词（可空串 = 无 system）
     * @param roles 历史消息角色（user/assistant，与 contents 一一对应；不含 system）
     * @param contents 历史消息内容
     * @param nPredict 本轮最大生成 token 数（<=0 取 1024；内部与剩余上下文取小）
     * @return 0 成功 / 1 无模型或消息为空 / 2 超上下文 / 3 decode 或采样器失败
     */
    external fun processFullConversation(
        systemPrompt: String?,
        roles: Array<String>,
        contents: Array<String>,
        nPredict: Int,
    ): Int

    /** 本轮 jinja 模板识别出的思考起始/结束标签（如 "<think>"/"</think>"；空串 = 无）。 */
    fun thinkTags(): Pair<String, String> =
        nativeThinkStartTag() to nativeThinkEndTag()

    /** 64 轮：本轮 prompt 尾部是否预填了思考开始标签（MiniCPM5 等 enable_thinking 模板）。 */
    fun thinkStartsInside(): Boolean =
        nativeThinkStartsInside()

    private external fun nativeThinkStartTag(): String
    private external fun nativeThinkEndTag(): String
    private external fun nativeThinkStartsInside(): Boolean

    /**
     * 63 轮：带工具声明的全量对话渲染 + 预填充（智能体本地路径）。
     * messagesJson = OpenAI chat 格式消息数组（role/content/tool_calls/tool_call_id，
     * 由 [com.bamboomosaic.llmchat.core.localllm.LocalWireJson] 构造，与云端 wire 层同构）；
     * toolsJson = OpenAI tools 数组。jinja（minja）模板原生支持 tools 透传。
     * 返回值同 [processFullConversation]（0 成功 / 1 无模型或 JSON 解析失败 / 2 超上下文 / 3 decode 失败）。
     */
    external fun processFullConversationWithTools(
        systemPrompt: String?,
        messagesJson: String,
        toolsJson: String,
        nPredict: Int,
    ): Int
}
