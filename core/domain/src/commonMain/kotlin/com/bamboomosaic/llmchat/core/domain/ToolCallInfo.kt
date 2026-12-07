package com.bamboomosaic.llmchat.core.domain

/**
 * 37 轮（Agent 试点）：一次工具调用的完整记录，挂在触发它的助手消息上持久化。
 * id/name/argumentsJson 来自模型 tool_calls 输出；result/success 由 App 执行后回填
 * （success=null 表示尚未执行/执行中）。普通 data class——JSON 序列化由 core/data 持久化层负责。
 */
data class ToolCallInfo(
    /** 服务端返回的 tool_call id（回传 role=tool 消息时用 tool_call_id 关联）。 */
    val id: String,
    val name: String,
    /** 模型给出的 JSON 入参原文（拼装自流式分片）。 */
    val argumentsJson: String,
    /** 工具执行结果文本（已截断到安全长度）；null = 未执行。 */
    val result: String? = null,
    /** 执行是否成功；null = 未执行/执行中。 */
    val success: Boolean? = null,
)
