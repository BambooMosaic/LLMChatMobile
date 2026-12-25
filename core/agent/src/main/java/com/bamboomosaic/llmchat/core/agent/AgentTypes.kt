package com.bamboomosaic.llmchat.core.agent

import com.bamboomosaic.llmchat.core.domain.ChatMessage
import com.bamboomosaic.llmchat.core.domain.ToolCallInfo

/** SSH 预置主机凭据（应用内「执行环境」设置保存，VM 层解密后注入）。 */
data class SshHostCredential(
    val host: String,
    val port: Int,
    val username: String,
    val password: String,
)

/** 58 轮：有头浏览器操作（headedBrowser 回调非空时，browser_read 路由到可见 WebView 执行）。 */
sealed interface HeadedBrowserOp {
    /** 导航到 URL。 */
    data class Navigate(val url: String, val waitMs: Long) : HeadedBrowserOp

    /**
     * 加载 HTML 文本（工作区 HTML 试运行）。baseUrl = 页面源地址（非 null 时相对引用
     * css/js/图片按它解析到真实文件，多文件页面可完整渲染）；null 保持 about:blank 单文件语义。
     */
    data class LoadHtml(val html: String, val waitMs: Long, val baseUrl: String? = null) : HeadedBrowserOp
}

/**
 * 59 轮：本地文件 → file:// URL（loadDataWithBaseURL 的 base，HTML 相对引用据此落到真实文件）。
 * 纯 JDK 实现（java.net.URI 编码空格/中文，Windows 分隔符归一），JVM 单测可直接跑；
 * 不用 android.net.Uri 是因为 BrowserTool 有头路由单测在 JVM 上执行完整路径分支。
 */
fun localFileUrl(file: java.io.File): String {
    val path = "/" + file.absolutePath.trimStart('/').replace(java.io.File.separatorChar, '/')
    // authority 必须传空串而非 null——null 不产出 "//" 前缀（会得到 file:/C:/… 非典型形式）
    return runCatching { java.net.URI("file", "", path, null, null).toASCIIString() }
        .getOrDefault("file://" + path)
}

/** 58 轮：有头浏览器操作结果（title/text 与无头提取同义）。 */
data class HeadedBrowserResult(
    val title: String,
    val text: String,
    val success: Boolean,
    val error: String? = null,
)

/**
 * 37 轮：工具执行上下文——工作区根目录（文件工具的唯一可及范围，防越权）+
 * 会话 id（联网搜索等需要归属 token 用量的工具使用）。
 */
data class ToolContext(
    /** 当前工作区绝对路径；null = 会话未绑定工作区（文件工具返回错误提示）。 */
    val workspaceRoot: String?,
    /** 归属会话 id（token 统计用）。 */
    val sessionId: String,
    /** ask_user 提问桥：由运行环境注入；null = 当前环境不支持向用户提问。 */
    val askUser: (suspend (prompt: String, options: List<String>) -> String)? = null,
    /** SSH 预置主机表（alias → 凭据），exec_ssh 按 alias 免传密码。 */
    val sshHosts: Map<String, SshHostCredential> = emptyMap(),
    /** 58 轮：有头浏览器操作桥（feature 层持有的可见 WebView 控制器）；null = 无头模式。 */
    val headedBrowser: (suspend (HeadedBrowserOp) -> HeadedBrowserResult)? = null,
)

/**
 * 37 轮（Agent 试点）：工具接口——每个内置工具实现名称/描述/JSON Schema 参数定义与执行体。
 * 描述与参数说明会原样发给模型，直接用中文书写（模型侧提示词，非 UI 文案）。
 */
interface AgentTool {
    val name: String
    val description: String

    /** OpenAI function parameters 的 JSON Schema 字符串。 */
    val parametersJson: String

    /**
     * 执行工具。必须自身保证不抛异常（失败返回 success=false），结果文本已截断到安全长度。
     * [context] 提供工作区边界与会话归属。
     */
    suspend fun execute(argsJson: String, context: ToolContext): ToolExecutionResult
}

data class ToolExecutionResult(
    val success: Boolean,
    val output: String,
)

/**
 * Agent 单次任务的入参：连接信息 + 组装好的请求消息（system + 历史，含尾部用户消息）
 * + 采样参数 + 双重熔断阈值。由 ChatViewModel 从当前配置/设置取值构造。
 */
data class AgentRunParams(
    val baseUrl: String,
    val apiKey: String,
    val model: String,
    val messages: List<ChatMessage>,
    /** 智能体模式强制开启深度思考（37 轮策略：用户不可在该模式关闭）。 */
    val thinkingEnabled: Boolean = true,
    /** 56 轮：API 思考强度覆盖（off/low/medium/high）；null = 按 ApiConfig/现状行为。 */
    val thinkingEffort: String? = null,
    val maxTokens: Int? = null,
    val temperature: Float? = null,
    val topP: Float? = null,
    /** 最大迭代轮次（一次"调模型 → 执行工具"算一轮）；52 轮起默认 100（与设置层上限一致）。 */
    val maxIterations: Int = 100,
    /** 整个任务累计 token 预算（prompt + completion），超出自动停止。50 轮：默认 500k → 5M（实际预算由模式 AgentModes.budgetFor 决定，VM 显式传入）。 */
    val tokenBudget: Long = 5_000_000,
    /** 工作区根目录（文件工具边界）；null = 未绑定。 */
    val workspaceRoot: String? = null,
    /** 归属会话 id（token 用量统计）。 */
    val sessionId: String = "",
    // ===== 39 轮：智能体内置技能；40 轮改为多选 =====
    /** 技能名列表（提示词标注「技能 N」用）；空 = 无技能标注。与 [skillPrompts] 同序一一对应。 */
    val skillNames: List<String> = emptyList(),
    /** 技能附加提示词列表（逐个追加在 AGENT_PREAMBLE 之后）。 */
    val skillPrompts: List<String> = emptyList(),
    /** 工具白名单；null = 全部工具（声明子集 + 越权调用拒绝双重约束）。 */
    val allowedTools: Set<String>? = null,
    /** ask_user 提问桥（透传给 ToolContext.askUser）；null = 不支持提问。 */
    val onAskUser: (suspend (prompt: String, options: List<String>) -> String)? = null,
    /** SSH 预置主机表（alias → 凭据），透传给 ToolContext.sshHosts。 */
    val sshHosts: Map<String, SshHostCredential> = emptyMap(),
    /** 智能体模式附加提示词（VM 按 AgentModes 解析后传入；空串 = 标准模式无附加）。 */
    val agentModePrompt: String = "",
    /** 50 轮：模式级 read_file 结果回传上限（字符）；null = 引擎默认 100_000（上限不得高于默认）。 */
    val readResultCap: Int? = null,
    /** 58 轮：有头浏览器开关（智能体设置「有头浏览器」）；true 且桥非空时 browser_read 走可见 WebView。 */
    val headedBrowserEnabled: Boolean = false,
    /** 58 轮：有头浏览器操作桥（feature 层经 VM 注入的可见 WebView 控制器）；null = 无头。 */
    val headedBrowserBridge: (suspend (HeadedBrowserOp) -> HeadedBrowserResult)? = null,
)

/** 引擎事件流：VM 据此更新流式气泡/工具卡片/用量，Done/Failed 携带落库所需全部数据。 */
sealed interface AgentEvent {
    /** 第 round 轮模型调用开始（1 起）。 */
    data class IterationStart(val round: Int) : AgentEvent

    data class TextDelta(val chunk: String) : AgentEvent

    data class ReasoningDelta(val chunk: String) : AgentEvent

    /**
     * 52 轮：模型已开始请求某个工具调用（工具名已解析、参数 JSON 仍在流式生成中）——
     * 先于 [ToolStarted] 到达，UI 据此立即显示「正在调用」占位卡片；
     * [ToolStarted] 携带正式 ToolCallInfo（含完整参数与服务端 id）随后到达。
     */
    data class ToolCallPending(val toolName: String) : AgentEvent

    /** 工具开始执行（call.success == null，卡片转"执行中"态）。 */
    data class ToolStarted(val call: ToolCallInfo) : AgentEvent

    /** 工具执行完成（result/success 已回填）。 */
    data class ToolFinished(val call: ToolCallInfo) : AgentEvent

    /** 累计用量更新（整个任务累加，含每轮 prompt/completion/缓存命中/深度思考明细）。 */
    data class UsageUpdate(
        val promptTokens: Long,
        val completionTokens: Long,
        /** 38 轮：prompt 中命中缓存的部分（聚合落库用，否则三色柱状图把缓存全算进输入）。 */
        val cacheHitTokens: Long = 0,
        /** 38 轮：深度思考消耗（completion_tokens_details.reasoning_tokens 累计）。 */
        val reasoningTokens: Long = 0,
    ) : AgentEvent

    /** 正常结束（模型给出最终回答，或熔断停止）。 [note] 非空 = 因熔断停止的说明。 */
    data class Done(
        val text: String,
        val reasoning: String,
        val calls: List<ToolCallInfo>,
        val note: String?,
        val promptTokens: Long,
        val completionTokens: Long,
        /** 38 轮：缓存命中 / 深度思考明细，聚合落库用（丢掉会导致 Agent 运行全算进输入段）。 */
        val cacheHitTokens: Long = 0,
        val reasoningTokens: Long = 0,
        /** 41 轮：最后一轮的正文（最终回答；空轮取空串）——VM 区分「中间汇报」与「最终回答」用。 */
        val finalText: String = "",
        /** 41 轮：最后一轮的思考。 */
        val finalReasoning: String = "",
    ) : AgentEvent

    /** 模型调用失败（重试耗尽）。携带全部中间产物供 VM 落库。 */
    data class Failed(
        val message: String,
        val text: String,
        val reasoning: String,
        val calls: List<ToolCallInfo>,
        val promptTokens: Long,
        val completionTokens: Long,
        /** 38 轮：同 Done，失败路径的明细也落库。 */
        val cacheHitTokens: Long = 0,
        val reasoningTokens: Long = 0,
        /** 41 轮：最后一个成功轮的正文 / 思考（失败轮的残缺内容不并入）。 */
        val finalText: String = "",
        val finalReasoning: String = "",
    ) : AgentEvent
}
