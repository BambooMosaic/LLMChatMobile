package com.bamboomosaic.llmchat.core.domain

/**
 * 53 轮：任务计划条目状态。
 * 模型侧传入的是小写字符串（pending/in_progress/done/failed/cancelled），
 * 工具层负责映射到本枚举；持久化用 [name] 原样存取。
 */
enum class PlanTaskStatus {
    PENDING,
    IN_PROGRESS,
    DONE,
    FAILED,
    CANCELLED,
}

/**
 * 53 轮：任务计划条目——智能体把复杂任务拆解出的单一步骤。
 * 纯 Kotlin 展示模型（无序列化依赖，与 [AgentStep] 同级）；持久化 JSON 编解码
 * 收敛在 core/data 持久化层（同 ToolCallInfo/AgentStep 约定）。
 *
 * @property id 步骤序号（"1"、"2"…，由 create_task_plan 工具按序生成，模型只透传）
 * @property title 步骤标题（一句话概括该步做什么）
 * @property description 可选的补充说明
 * @property status 当前状态（创建后默认 [PlanTaskStatus.PENDING]，随 update_task_status 推进）
 */
data class PlanTask(
    val id: String,
    val title: String,
    val description: String? = null,
    val status: PlanTaskStatus = PlanTaskStatus.PENDING,
)
