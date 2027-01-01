package com.bamboomosaic.llmchat.core.localllm

import com.bamboomosaic.llmchat.core.domain.LocalChatRouter
import com.bamboomosaic.llmchat.core.domain.LocalEngineState
import com.bamboomosaic.llmchat.core.domain.LocalLlmEngine
import com.bamboomosaic.llmchat.core.domain.LocalLlmErrorKind
import com.bamboomosaic.llmchat.core.domain.LocalLlmException
import com.bamboomosaic.llmchat.core.domain.SettingsRepository
import dagger.Lazy
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeout
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 62 轮：本地分流决策器实现；63 轮改按需装载。
 *
 * 规则：
 * 1. 设置开关 localLlmEnabled = true 且已选择注册表中的模型 id（否则返回 null 走云端）；
 * 2. 引擎可用（ABI 支持）；
 * 3. 已加载同一模型 → 直接返回引擎（Ready/Generating 都可路由，Generating 期间新请求
 *    由单线程派发器排队，不串状态）；
 * 4. **63 轮按需装载**：未加载/加载了别的模型 → 卸载旧模型并加载目标模型（幂等挂起等
 *    加载完成，超时/失败抛 LocalLlmException——由上层既有错误横幅体系透出，不走云端
 *    静默降级）。62 轮的「开关开但未加载不路由」策略就此废弃：63 轮起模型选择经模型
 *    菜单/管理页显式做出 = 明确意图，发送时自动加载；管理页手动「加载/卸载」按钮保留（预热用）。
 *
 * Engine 用 Lazy 注入：桌面外 ABI 不满足时完全不触发 System.loadLibrary。
 */
@Singleton
class DefaultLocalChatRouter @Inject constructor(
    private val engineProvider: Lazy<LocalLlmEngine>,
    private val settingsRepository: SettingsRepository,
) : LocalChatRouter {

    /**
     * 63 轮：按需装载超时（生产默认 180s；internal var 供单测覆写短超时——
     * 不走构造参数是因 Dagger @Inject 构造不认默认值，Long 无绑定会 MissingBinding）。
     */
    internal var autoLoadTimeoutMs: Long = AUTO_LOAD_TIMEOUT_MS

    override suspend fun activeEngine(): LocalLlmEngine? {
        val settings = settingsRepository.observeSettings().first()
        if (!settings.localLlmEnabled) return null
        val modelId = settings.localLlmModelId
        if (modelId.isBlank()) return null
        val engine = engineProvider.get()
        if (!engine.isSupported()) return null
        // 同模型已就绪/生成中：直接路由（快路径，每轮 Agent 迭代都走这里）
        if (engine.loadedModelId.value == modelId) {
            return when (engine.state.value) {
                is LocalEngineState.Ready, is LocalEngineState.Generating -> engine
                else -> null
            }
        }
        // 63 轮按需装载：显式选中的模型未加载（或加载了别的模型）→ 卸旧 + 加载目标。
        // 加载失败/超时抛 LocalLlmException（上层错误横幅透出），绝不静默回云端。
        val model = settingsRepository.observeLocalModels().first().firstOrNull { it.id == modelId }
            ?: throw LocalLlmException(
                LocalLlmErrorKind.MODEL_FILE_MISSING,
                "Selected local model not in registry: $modelId",
            )
        // 挂了别的模型先卸载（2~4GB 常驻不可双持；load 内部也会卸，这里显式语义更清晰）
        if (engine.loadedModelId.value != null) {
            runCatching { engine.unload() }
        }
        try {
            withTimeout(autoLoadTimeoutMs) {
                // 64 轮：上下文/线程逐模型管理；64 轮补：高级 JSON 的 n_ctx/n_threads
                // 覆盖简单字段（LocalAdvancedParams 单一口径，与内存预检/设备卡一致）
                engine.load(
                    model,
                    LocalAdvancedParams.contextSizeOverride(model),
                    LocalAdvancedParams.threadsOverride(model),
                )
            }
        } catch (e: LocalLlmException) {
            throw e
        } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
            // 注意顺序：TimeoutCancellationException 是 CancellationException 子类，必须先捕；
            // 超时转 LOAD_FAILED 横幅透出（外部取消仍是纯 CancellationException，走下一分支重抛）
            throw LocalLlmException(
                LocalLlmErrorKind.LOAD_FAILED,
                "Auto-load timed out after ${autoLoadTimeoutMs / 1000}s",
            )
        } catch (ce: kotlinx.coroutines.CancellationException) {
            throw ce
        }
        return when (engine.state.value) {
            is LocalEngineState.Ready, is LocalEngineState.Generating -> engine
            else -> null
        }
    }

    private companion object {
        /**
         * 自动加载超时：639MB GGUF（Q8_0 0.6B）模拟器实测秒级~几十秒，大模型/慢盘
         * 留足余量 3 分钟；超时视为加载失败（抛 LOAD_FAILED，横幅透出）。
         */
        const val AUTO_LOAD_TIMEOUT_MS = 180_000L
    }
}
