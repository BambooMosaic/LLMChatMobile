package com.bamboomosaic.llmchat.core.domain

/**
 * 智能体步骤时间线：一轮智能体任务的展示模型——按轮交错的「思考 → 工具 → 汇报」序列。
 * 纯 Kotlin 展示模型（无序列化依赖，与 [ToolCallInfo] 同级）；持久化 JSON 编解码收敛在
 * core/data 持久化层（Tool 步只存 callId 引用，详情回查 ChatMessage.toolCalls）。
 */
sealed interface AgentStep {
    /** 一轮的思考（该轮模型的 reasoning 输出）。 */
    data class Thinking(val text: String) : AgentStep

    /** 一次工具调用（经 callId 回查消息的 toolCalls 取详情；查不到 id 的步在渲染时跳过）。 */
    data class Tool(val callId: String) : AgentStep

    /** 一轮的文本输出（中间汇报；最后一轮 = 最终汇报，同时作为消息正文渲染）。 */
    data class Report(val text: String) : AgentStep

    /** 53 轮：运行级任务计划快照（随完成消息持久化，用于重启后重建状态栏摘要）。 */
    data class Plan(val tasks: List<PlanTask>) : AgentStep
}
