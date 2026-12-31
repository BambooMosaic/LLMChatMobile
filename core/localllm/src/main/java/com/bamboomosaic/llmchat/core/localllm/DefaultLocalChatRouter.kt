package com.bamboomosaic.llmchat.core.localllm

import com.bamboomosaic.llmchat.core.domain.LocalChatRouter
import com.bamboomosaic.llmchat.core.domain.LocalEngineState
import com.bamboomosaic.llmchat.core.domain.LocalLlmEngine
import com.bamboomosaic.llmchat.core.domain.SettingsRepository
import dagger.Lazy
import kotlinx.coroutines.flow.first
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 62 轮：本地分流决策器实现。
 * 规则（全部满足才返回引擎，否则返回 null 走云端）：
 * 1. 设置开关 localLlmEnabled = true；
 * 2. 已选择模型 id 且该 id 在注册表中；
 * 3. 引擎可用（ABI 支持）且模型已加载（state Ready / Generating / Error-可恢复前非加载态）。
 *
 * 「开关开但未加载」不自动路由——避免用户开开关后每条消息都触发大模型加载/OOM 报错；
 * UI 在设置页提示加载动作，聊天页发送经引擎未就绪路径不会走本地。
 * Engine 用 Lazy 注入：桌面外 ABI 不满足时完全不触发 System.loadLibrary。
 */
@Singleton
class DefaultLocalChatRouter @Inject constructor(
    private val engineProvider: Lazy<LocalLlmEngine>,
    private val settingsRepository: SettingsRepository,
) : LocalChatRouter {

    override suspend fun activeEngine(): LocalLlmEngine? {
        val settings = settingsRepository.observeSettings().first()
        if (!settings.localLlmEnabled) return null
        val modelId = settings.localLlmModelId
        if (modelId.isBlank()) return null
        val engine = engineProvider.get()
        if (!engine.isSupported()) return null
        if (engine.loadedModelId.value != modelId) return null
        // Ready / Generating 都可路由（Generating 期间新请求由单线程派发器排队，不串状态）
        return when (engine.state.value) {
            is LocalEngineState.Ready, is LocalEngineState.Generating -> engine
            else -> null
        }
    }
}
