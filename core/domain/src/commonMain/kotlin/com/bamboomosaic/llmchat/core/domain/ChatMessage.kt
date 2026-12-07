package com.bamboomosaic.llmchat.core.domain

// 37 轮（Agent 试点）：新增 TOOL——工具执行结果消息（OpenAI 协议 role=tool）。
// 仅存在于内存中的请求消息列表（回传模型）；持久化时工具结果并入触发它的助手消息
// toolCalls 字段，不落独立行（避免分叉树/版本组/导出全链路为 TOOL 角色做适配）。
enum class MessageRole { SYSTEM, USER, ASSISTANT, TOOL }

data class ChatMessage(
    val role: MessageRole,
    val content: String,
    /** 推理模型的思考内容（reasoning_content）。只用于展示/持久化，不会回传给 API。 */
    val reasoning: String? = null,
    /** 多模态图片：存 base64 编码的图片数据（仅 USER 消息可能非空）。发送时嵌入请求。 */
    val images: List<String> = emptyList(),
    /** 联网搜索到的网页总数（仅助手消息）。null = 本轮未开启搜索；0 = 开启了但未拿到结果。 */
    val searchPages: Int? = null,
    /** 消息 id（数据库主键）。新构造的消息为 0，由持久化层赋值。 */
    val id: Long = 0,
    /** 版本号：同一用户提问下的第 N 版 AI 回复（用户消息恒为 1）。 */
    val version: Int = 1,
    /** 版本组键 = 触发该回复的用户消息 id（多版本互为兄弟）。 */
    val versionKey: Long? = null,
    /** 该版本对应的 token 用量记录 id，用于按版本展示消耗。 */
    val usageId: Long? = null,
    /** 27 轮：父消息 id（消息分叉树）。null=旧数据，按线性逻辑退化处理。 */
    val parentId: Long? = null,
    // ===== 37 轮（Agent 试点）=====
    /** 本条助手消息触发的工具调用记录（含执行结果）；空 = 非工具轮。持久化到 messages.tool_calls 列。 */
    val toolCalls: List<ToolCallInfo> = emptyList(),
    /** TOOL 角色消息关联的 tool_call id（回传模型时作 tool_call_id）。 */
    val toolCallId: String? = null,
    /** Agent 运行说明（达到迭代上限/Token 预算/手动停止），仅展示不入请求。 */
    val agentNote: String? = null,
    /** 41 轮：智能体步骤时间线（思考→工具→汇报 按轮交错）；空 = 旧消息/非智能体消息，UI 走旧渲染。 */
    val agentSteps: List<AgentStep> = emptyList(),
)
