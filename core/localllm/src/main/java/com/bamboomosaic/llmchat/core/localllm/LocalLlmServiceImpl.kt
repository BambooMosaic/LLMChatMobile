package com.bamboomosaic.llmchat.core.localllm

import android.content.Context
import android.os.Build
import android.util.Log
import com.bamboomosaic.llmchat.core.domain.LocalChatChunk
import com.bamboomosaic.llmchat.core.domain.LocalChatRequest
import com.bamboomosaic.llmchat.core.domain.LocalEngineState
import com.bamboomosaic.llmchat.core.domain.LocalLlmEngine
import com.bamboomosaic.llmchat.core.domain.LocalLlmErrorKind
import com.bamboomosaic.llmchat.core.domain.LocalLlmException
import com.bamboomosaic.llmchat.core.domain.LocalModelInfo
import com.bamboomosaic.llmchat.core.domain.MessageRole
import com.bamboomosaic.llmchat.core.localllm.nativebridge.LlamaNative
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 62 轮：llama.cpp 本地引擎实现（实现 core/domain [LocalLlmEngine]）。
 *
 * 设计要点：
 * - 全部 native 调用收敛到单线程派发器（C++ 静态资源无锁，上游同款约束）；
 * - 每轮「全量对话渲染 + 预填充」（与云端每轮发送完整历史同构）——消息分叉/重生成/
 *   切会话永远正确，代价是每轮重新 prefill（小模型可接受，备案在交付报告）；
 * - 生成循环由收集端驱动（每个 collect 迭代生成一个 token），停止按钮取消收集即停；
 * - <think> 标签分流：jinja 模板识别出 thinking 标签时，思考内容走 Reasoning 块
 *   （对齐云端 reasoning 通道），正文走 Delta。
 */
@OptIn(ExperimentalCoroutinesApi::class)
@Singleton
class LocalLlmServiceImpl @Inject constructor(
    @dagger.hilt.android.qualifiers.ApplicationContext private val appContext: Context,
    private val modelStore: LocalModelStore,
) : LocalLlmEngine {

    companion object {
        private const val TAG = "LocalLlmService"

        /**
         * 防御回退：正常路径下 load 已把 g_context_size 收敛到 ≥256（64 轮起为
         * 「override ?: 训练上下文全量」，不再有 8192 钳制），此值只在引擎未按预期
         * 汇报生效上下文时兜底。
         */
        private const val AUTO_CONTEXT_CAP = 8192

        /** 未显式指定时的默认最大生成 token 数。 */
        private const val DEFAULT_N_PREDICT = 1024

        /** 上下文预算保留（渲染开销/采样余量）。 */
        private const val CONTEXT_HEADROOM = 64

        /**
         * 63 轮：工具透传渲染的脚手架固定成本（jinja 把工具声明包进 <tool_call> 约定
         * 教学/分隔标记的额外 token，估算值取保守常数；仅在带工具请求时计入）。
         */
        private const val TOOLS_RENDER_SCAFFOLD_TOKENS = 256
    }

    private val _state = MutableStateFlow<LocalEngineState>(LocalEngineState.Idle)
    override val state: StateFlow<LocalEngineState> = _state.asStateFlow()

    private val _loadedModelId = MutableStateFlow<String?>(null)
    override val loadedModelId: StateFlow<String?> = _loadedModelId.asStateFlow()

    private val _loadedModel = MutableStateFlow<LocalModelInfo?>(null)
    override val loadedModel: StateFlow<LocalModelInfo?> = _loadedModel.asStateFlow()

    /** 单线程派发器：所有 JNI 调用串行化（上游 InferenceEngineImpl 同款设计）。 */
    private val llamaDispatcher = Dispatchers.IO.limitedParallelism(1)
    private val llamaScope = kotlinx.coroutines.CoroutineScope(llamaDispatcher + SupervisorJob())

    /** 生成取消标志（生成循环每 token 检查一次）。 */
    private val cancelRequested = AtomicBoolean(false)

    @Volatile
    private var native: LlamaNative? = null

    @Volatile
    private var nativeInitFailed = false

    override fun isSupported(): Boolean {
        // release 只出 arm64-v8a；debug 含 x86_64。so 缺失时初始化会 UnsatisfiedLinkError，
        // 此处按 ABI 预判，避免进入不可用路径。
        val abis = Build.SUPPORTED_ABIS ?: return false
        val hasArm64 = abis.any { it == "arm64-v8a" }
        val hasX64 = abis.any { it == "x86_64" }
        return hasArm64 || hasX64
    }

    /** 惰性初始化 native 库（首次 load 时调用；失败记录标志，后续 load 快速失败）。 */
    private fun ensureNative(): LlamaNative {
        native?.let { return it }
        if (nativeInitFailed) {
            throw LocalLlmException(
                LocalLlmErrorKind.LOAD_FAILED,
                "Native library failed to initialize earlier",
            )
        }
        return try {
            val libDir = appContext.applicationInfo.nativeLibraryDir
            LlamaNative.getInstance(libDir).also {
                native = it
                Log.i(TAG, "Native library ready. SystemInfo:\n${it.nativeSystemInfo()}")
            }
        } catch (e: UnsatisfiedLinkError) {
            nativeInitFailed = true
            throw LocalLlmException(LocalLlmErrorKind.LOAD_FAILED, "Native library unavailable: ${e.message}")
        } catch (e: Exception) {
            nativeInitFailed = true
            throw LocalLlmException(LocalLlmErrorKind.LOAD_FAILED, "Native init failed: ${e.message}")
        }
    }

    override suspend fun load(model: LocalModelInfo, contextSize: Int, threads: Int) =
        withContext(llamaDispatcher) {
            val engine = ensureNative()
            if (_loadedModelId.value == model.id &&
                _state.value is LocalEngineState.Ready
            ) {
                return@withContext  // 幂等：同模型已就绪
            }
            // 换模型先卸载旧的
            if (_loadedModelId.value != null) {
                unloadInternal(engine)
            }
            try {
                val file = File(modelFilePath(model))
                if (!file.exists() || !file.canRead()) {
                    throw LocalLlmException(
                        LocalLlmErrorKind.MODEL_FILE_MISSING,
                        "Model file missing: ${file.absolutePath}",
                    )
                }
                // 64 轮：加载前内存预检——模型体积×1.25 + KV cache（每 token 字节×有效上下文，
                // fp16 保守口径）与可用 RAM 比对；不足抛 OUT_OF_MEMORY 走三语横幅，绝不静默 OOM。
                // 有效上下文口径 = 显式覆盖 ?: 模型训练上下文 ?: 4096（与 C++ 收敛一致）。
                val effectiveCtx = KvCacheEstimate.effectiveContext(
                    contextSize.takeIf { it > 0 },
                    model.contextLength,
                )
                val estimated = modelStore.estimateRamBytes(model, effectiveCtx)
                val available = modelStore.availableRamBytes()
                if (available > 0 && estimated > available) {
                    val estGb = String.format(java.util.Locale.US, "%.2f", estimated / 1.0e9)
                    val availGb = String.format(java.util.Locale.US, "%.2f", available / 1.0e9)
                    throw LocalLlmException(
                        LocalLlmErrorKind.OUT_OF_MEMORY,
                        "Estimated memory ${estGb}GB (model ×1.25 + KV cache @ctx=$effectiveCtx) " +
                            "exceeds available RAM ${availGb}GB. " +
                            "Lower the context size in the model editor.",
                    )
                }
                cancelRequested.set(false)
                _state.value = LocalEngineState.Loading
                // 64 轮补：先下发高级 JSON（覆盖层：no_mmap/mlock→load_mode、批大小/FA/KV 量化/
                // rope→context 参数、采样键→采样器重建；n_ctx/n_threads 已在 Kotlin 侧与简单字段
                // 合并进 contextSize/threads 传入，C++ 侧跳过这两键）；空串 = 清残留回默认
                engine.setAdvancedParams(model.advancedParamsJson)
                engine.setRequestedContextSize(contextSize)
                engine.setRequestedThreads(threads)
                if (engine.nativeLoad(file.absolutePath) != 0) {
                    throw LocalLlmException(
                        LocalLlmErrorKind.UNSUPPORTED_ARCH,
                        "llama.cpp refused model (unsupported architecture or corrupt file)",
                    )
                }
                if (engine.nativePrepare() != 0) {
                    engine.nativeUnload()
                    throw LocalLlmException(
                        LocalLlmErrorKind.LOAD_FAILED,
                        "Failed to allocate context (insufficient memory?)",
                    )
                }
                _loadedModelId.value = model.id
                _loadedModel.value = model
                _state.value = LocalEngineState.Ready
                Log.i(
                    TAG,
                    "Model loaded: ${engine.modelDesc()}, ctx=${engine.effectiveContextSize()}" +
                        " (train=${engine.nCtxTrain()}), threads=$threads",
                )
            } catch (e: CancellationException) {
                _state.value = LocalEngineState.Error(
                    "load cancelled", LocalLlmErrorKind.CANCELLED,
                )
                throw e
            } catch (e: LocalLlmException) {
                _state.value = LocalEngineState.Error(e.message ?: "load failed", e.kind)
                throw e
            } catch (e: Throwable) {
                val wrapped = LocalLlmException(
                    LocalLlmErrorKind.LOAD_FAILED,
                    e.message ?: e.javaClass.simpleName,
                )
                _state.value = LocalEngineState.Error(wrapped.message ?: "load failed", wrapped.kind)
                throw wrapped
            }
        }

    override suspend fun unload() {
        // 取消标志必须先于排队写入：生成循环由收集端驱动占据派发线程，
        // withContext 内的写入要等线程释放才会执行，先置位让循环尽快退出
        cancelRequested.set(true)
        withContext(llamaDispatcher) {
            val engine = native ?: return@withContext
            unloadInternal(engine)
        }
    }

    private fun unloadInternal(engine: LlamaNative) {
        try {
            engine.nativeUnload()
        } catch (e: Throwable) {
            Log.e(TAG, "unload failed", e)
        }
        _loadedModelId.value = null
        _loadedModel.value = null
        _state.value = LocalEngineState.Idle
    }

    override suspend fun cancel() {
        cancelRequested.set(true)
    }

    override fun stream(request: LocalChatRequest): Flow<LocalChatChunk> = flow {
        val engine = native ?: throw LocalLlmException(
            LocalLlmErrorKind.LOAD_FAILED, "Engine not initialized",
        )
        val model = _loadedModel.value ?: throw LocalLlmException(
            LocalLlmErrorKind.MODEL_FILE_MISSING, "No model loaded",
        )
        val st = _state.value
        if (st !is LocalEngineState.Ready) {
            throw LocalLlmException(
                LocalLlmErrorKind.UNKNOWN,
                "Engine not ready: ${st.javaClass.simpleName}",
            )
        }
        cancelRequested.set(false)
        _state.value = LocalEngineState.Generating
        val startedAt = System.currentTimeMillis()
        try {
            // 上下文预算与历史裁剪（纯函数，可 JVM 测试）。64 轮口径：load 收敛后的
            // 生效上下文 = 显式覆盖 ?: 模型训练上下文全量（不再有 8192 钳制）；
            // 裁剪预算随之，超限溢出由引擎侧硬校验透出（CONTEXT_OVERFLOW 横幅）
            val effectiveCtx = engine.effectiveContextSize().takeIf { it > 0 } ?: AUTO_CONTEXT_CAP
            val nPredict = (request.maxTokens?.takeIf { it > 0 } ?: DEFAULT_N_PREDICT)
                .coerceAtMost(effectiveCtx / 2)
            val budget = effectiveCtx - nPredict - CONTEXT_HEADROOM
            // 63 轮：工具 schema 透传渲染是固定成本（jinja 把全部工具声明渲染进 prompt），
            // 计入裁剪预算防历史挤爆上下文（e2e 实锤：23 工具未计入 → Prompt tokens exceed context）
            val toolsFixedCost = request.tools?.sumOf { tool ->
                LocalContextTrim.estimateTokens(tool.name + tool.description + tool.parametersJson)
            } ?: 0
            val scaffold = if (toolsFixedCost > 0) TOOLS_RENDER_SCAFFOLD_TOKENS else 0
            val trimmed = LocalContextTrim.trim(
                request.messages,
                budget,
                fixedCost = toolsFixedCost + scaffold,
            )

            val systemPrompt = trimmed.firstOrNull { it.role == MessageRole.SYSTEM }
                ?.content.orEmpty()
            val history = trimmed.filter { it.role != MessageRole.SYSTEM }

            engine.setSamplingParams(request.temperature ?: 0.3f, request.topP ?: 0.0f)
            // 63 轮：Agent 本地路径（带工具声明）走 jinja tools 透传渲染；普通聊天路径
            // 逐字节走 62 轮老路径（tools 为 null 时行为完全不变）
            val requestTools = request.tools
            val resultCode = if (!requestTools.isNullOrEmpty()) {
                engine.processFullConversationWithTools(
                    systemPrompt.ifBlank { null },
                    LocalWireJson.buildMessagesJson(history),
                    LocalWireJson.buildToolsJson(requestTools),
                    nPredict,
                )
            } else {
                val roles = history.map { it.role.wireName() }.toTypedArray()
                val contents = history.map { it.content }.toTypedArray()
                engine.processFullConversation(
                    systemPrompt.ifBlank { null },
                    roles,
                    contents,
                    nPredict,
                )
            }
            if (resultCode != 0) {
                throw mapProcessResult(resultCode, effectiveCtx)
            }

            // <think> 分流器（jinja 模板识别的标签；空 = 关闭分流）。
            // 64 轮：模板预填开始标签（MiniCPM5 等）时以「已在思考内」启动，只等 </think> 闭合
            val tags = engine.thinkTags()
            val splitter = ThinkTagSplitter(
                tags.first.takeIf { it.isNotBlank() },
                tags.second.takeIf { it.isNotBlank() },
                startInside = engine.thinkStartsInside(),
            )

            var genTokens = 0
            while (!cancelRequested.get()) {
                if (genTokens >= nPredict) break
                val piece = engine.nativeGenerateNextToken() ?: break  // null = EOG/停止位置
                genTokens++
                if (piece.isEmpty()) continue  // 多字节 UTF-8 中间态
                val parts = splitter.feed(piece)
                parts.forEach { part ->
                    when (part) {
                        is ThinkTagSplitter.SplitPart.Text -> if (part.text.isNotEmpty()) {
                            emit(LocalChatChunk.Delta(part.text))
                        }
                        is ThinkTagSplitter.SplitPart.Reasoning -> if (part.text.isNotEmpty()) {
                            emit(LocalChatChunk.Reasoning(part.text))
                        }
                    }
                }
            }
            // flush 分流器尾部（可能残留未闭合的半截标签或缓冲正文）
            val tail = splitter.flush()
            tail.forEach { part ->
                when (part) {
                    is ThinkTagSplitter.SplitPart.Text -> if (part.text.isNotEmpty()) {
                        emit(LocalChatChunk.Delta(part.text))
                    }
                    is ThinkTagSplitter.SplitPart.Reasoning -> if (part.text.isNotEmpty()) {
                        emit(LocalChatChunk.Reasoning(part.text))
                    }
                }
            }

            _state.value = LocalEngineState.Ready
            emit(
                LocalChatChunk.Completed(
                    promptTokens = engine.lastPromptTokens(),
                    completionTokens = genTokens,
                    timeMs = System.currentTimeMillis() - startedAt,
                ),
            )
        } catch (e: CancellationException) {
            // 收集端取消（停止按钮/切会话）：状态回 Ready，下一次可继续对话
            cancelRequested.set(true)
            _state.value = LocalEngineState.Ready
            throw e
        } catch (e: LocalLlmException) {
            _state.value = LocalEngineState.Error(e.message ?: "generation failed", e.kind)
            throw e
        } catch (e: Throwable) {
            val wrapped = LocalLlmException(
                LocalLlmErrorKind.UNKNOWN,
                e.message ?: e.javaClass.simpleName,
            )
            _state.value = LocalEngineState.Error(wrapped.message ?: "generation failed", wrapped.kind)
            throw wrapped
        }
    }.flowOn(llamaDispatcher)

    /** llama.cpp 拒绝模型 / 溢出 → 分类异常。 */
    private fun mapProcessResult(code: Int, ctx: Int): LocalLlmException = when (code) {
        2 -> LocalLlmException(
            LocalLlmErrorKind.CONTEXT_OVERFLOW,
            "Prompt tokens exceed context ($ctx). Shorten history or raise context size.",
        )
        1 -> LocalLlmException(
            LocalLlmErrorKind.UNKNOWN,
            "No model loaded or empty conversation",
        )
        else -> LocalLlmException(
            LocalLlmErrorKind.LOAD_FAILED,
            "Prompt decode failed (code $code; possibly out of memory)",
        )
    }

    private fun modelFilePath(model: LocalModelInfo): String =
        File(appContext.filesDir, LocalLlmConstants.MODEL_DIR_NAME).resolve(model.fileName).absolutePath

    /** ChatMessage 角色名映射（与云端 wire 名一致）。 */
    private fun MessageRole.wireName(): String = when (this) {
        MessageRole.SYSTEM -> "system"
        MessageRole.USER -> "user"
        MessageRole.ASSISTANT -> "assistant"
        else -> "tool"  // 本地普通聊天不消费 TOOL 角色，兜底映射防历史残留导致渲染中断
    }
}
