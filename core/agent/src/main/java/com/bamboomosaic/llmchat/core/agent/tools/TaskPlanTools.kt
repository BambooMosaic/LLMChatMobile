package com.bamboomosaic.llmchat.core.agent.tools

import com.bamboomosaic.llmchat.core.agent.AgentTool
import com.bamboomosaic.llmchat.core.agent.ToolContext
import com.bamboomosaic.llmchat.core.agent.ToolExecutionResult
import com.bamboomosaic.llmchat.core.domain.PlanTask
import com.bamboomosaic.llmchat.core.domain.PlanTaskStatus
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.util.concurrent.ConcurrentHashMap

/**
 * 53 轮：任务计划共享内存 store——create_task_plan / update_task_status / mark_task_completed
 * 三个工具共用同一实例（AgentModule.provideToolRegistry 内局部构造），按会话 id 隔离。
 * 纯内存显示状态（不落盘）：持久化走 AgentStep.Plan 快照随完成消息进数据库，本 store 只服务
 * 工具执行期的 id 合法性校验与会话内状态推进；进程重启后由消息历史重建（协调器侧职责）。
 * 并发约定：值一律是不可变 [List] 快照，读（[get]）无锁直接读 ConcurrentHashMap；
 * 写（replace/updateStatus）用 synchronized 保证「读改写」复合操作的原子性——规模小，简单实现即可。
 */
class TaskPlanStore {

    private val lock = Any()
    private val store = ConcurrentHashMap<String, List<PlanTask>>()

    /** 整体替换该会话的任务计划（create_task_plan 用；重复创建 = 覆盖而非追加）。 */
    fun replace(sessionId: String, tasks: List<PlanTask>) {
        synchronized(lock) { store[sessionId] = tasks.toList() }
    }

    /** 取该会话当前计划快照（无计划返回空列表）。 */
    fun get(sessionId: String): List<PlanTask> = store[sessionId] ?: emptyList()

    /** 按 id 更新某项状态；会话无计划或 id 不存在返回 false（工具层据此引导模型自纠）。 */
    fun updateStatus(sessionId: String, id: String, status: PlanTaskStatus): Boolean =
        synchronized(lock) {
            val current = store[sessionId] ?: return false
            val index = current.indexOfFirst { it.id == id }
            if (index < 0) return false
            store[sessionId] = current.toMutableList().also {
                it[index] = it[index].copy(status = status)
            }
            true
        }

    /** 清空该会话计划（会话结束/重置时调用；无计划时静默）。 */
    fun clear(sessionId: String) {
        store.remove(sessionId)
    }
}

/**
 * 53 轮：任务计划创建工具——把当前任务拆解为可跟踪的步骤清单，整体替换已有计划。
 * id 由本工具按序生成（"1"、"2"…），模型只透传（update/mark 时引用）；全部置 PENDING 起步。
 */
class CreateTaskPlanTool(private val store: TaskPlanStore) : AgentTool {

    override val name = "create_task_plan"

    override val description =
        "把当前任务拆解为可跟踪的步骤清单，整体替换已有计划（再次调用=重排计划，id 重新编号）。" +
            "开工前列计划，复杂任务必用。使用约定：每开始一项先调 update_task_status 置 in_progress，" +
            "完成调 mark_task_completed；某项失败用 update_task_status 置 failed（可附说明后继续后续步骤）。" +
            "任务范围发生实质变化时才重建计划，单纯推进状态请勿重调本工具。"

    override val parametersJson =
        """{"type":"object","properties":{"tasks":{"type":"array","description":"步骤清单（1~20 项，按执行顺序排列）","items":{"type":"object","properties":{"title":{"type":"string","description":"步骤标题（一句话概括该步做什么）"},"description":{"type":"string","description":"可选：该步骤的补充说明"}},"required":["title"]}}},"required":["tasks"]}"""

    override suspend fun execute(argsJson: String, context: ToolContext): ToolExecutionResult = try {
        doExecute(argsJson, context)
    } catch (e: Exception) {
        // 意外异常统一转失败结果，不抛出（与 SaveSkillTool 同款兜底）
        ToolExecutionResult(false, "创建任务计划失败：${e.message ?: e.javaClass.simpleName}")
    }

    private fun doExecute(argsJson: String, context: ToolContext): ToolExecutionResult {
        val obj = parseArgs(argsJson)
            ?: return ToolExecutionResult(false, "参数解析失败，需要 tasks 数组（每项含 title，description 可选）")
        val items = obj["tasks"] as? JsonArray
            ?: return ToolExecutionResult(false, "缺少 tasks 数组：请按执行顺序给出 1~20 个步骤（每项含 title）")
        if (items.isEmpty()) {
            return ToolExecutionResult(false, "tasks 为空：至少需要 1 项任务，请拆解后重试")
        }
        if (items.size > MAX_TASKS) {
            return ToolExecutionResult(false, "任务数过多（${items.size} 项），上限 $MAX_TASKS 项，请合并相近步骤后重试")
        }
        val tasks = ArrayList<PlanTask>(items.size)
        for ((index, element) in items.withIndex()) {
            val item = element as? JsonObject
                ?: return ToolExecutionResult(false, "第 ${index + 1} 项不是对象：每项需为 {\"title\":…} 形式")
            val title = item.scalar("title")
            if (title.isEmpty()) {
                return ToolExecutionResult(false, "第 ${index + 1} 项缺少 title：请为每个步骤提供一句话标题")
            }
            tasks.add(
                PlanTask(
                    id = "${index + 1}",
                    title = title,
                    description = item.scalar("description").ifEmpty { null },
                ),
            )
        }
        store.replace(context.sessionId, tasks)
        val listing = tasks.joinToString("\n") { "${it.id}. ${it.title}" }
        return ToolExecutionResult(true, "已创建 ${tasks.size} 项任务计划：\n$listing")
    }

    private companion object {
        const val MAX_TASKS = 20
    }
}

/**
 * 53 轮：任务状态推进工具——按 id 更新某项状态。
 * status 为小写枚举字符串（与 schema enum 一致；大小写差异宽容处理），非法值失败并列出合法值。
 */
class UpdateTaskStatusTool(private val store: TaskPlanStore) : AgentTool {

    override val name = "update_task_status"

    override val description =
        "更新任务计划中某一项的状态（按 create_task_plan 生成的 id 引用）。" +
            "使用约定：每开始一项先置 in_progress，完成优先用 mark_task_completed；" +
            "某项失败置 failed（不要让单项失败阻塞其余步骤的推进）。"

    override val parametersJson =
        """{"type":"object","properties":{"id":{"type":"string","description":"任务条目 id（如 \"1\"）"},"status":{"type":"string","enum":["pending","in_progress","done","failed","cancelled"],"description":"新状态"}},"required":["id","status"]}"""

    override suspend fun execute(argsJson: String, context: ToolContext): ToolExecutionResult = try {
        doExecute(argsJson, context)
    } catch (e: Exception) {
        ToolExecutionResult(false, "更新任务状态失败：${e.message ?: e.javaClass.simpleName}")
    }

    private fun doExecute(argsJson: String, context: ToolContext): ToolExecutionResult {
        val obj = parseArgs(argsJson)
            ?: return ToolExecutionResult(false, "参数解析失败，需要 id 与 status（合法值：pending、in_progress、done、failed、cancelled）")
        val id = obj.scalar("id")
        if (id.isEmpty()) return ToolExecutionResult(false, "缺少 id：请传入要更新的任务条目 id（如 \"1\"）")
        val status = statusOrNull(obj.scalar("status"))
            ?: return ToolExecutionResult(
                false,
                "非法 status「${obj.scalar("status")}」：合法值 pending、in_progress、done、failed、cancelled",
            )
        if (!store.updateStatus(context.sessionId, id, status)) {
            return notFoundResult(id, store.get(context.sessionId))
        }
        val plan = store.get(context.sessionId)
        return ToolExecutionResult(true, "任务 $id 已更新为${statusLabel(status)}。${progressSuffix(plan)}")
    }
}

/**
 * 53 轮：任务完成标记工具——update_task_status(id, done) 的便捷封装，校验与回执风格完全一致。
 */
class MarkTaskCompletedTool(private val store: TaskPlanStore) : AgentTool {

    override val name = "mark_task_completed"

    override val description =
        "把任务计划中的某一项标记为已完成（等价 update_task_status 置 done）。" +
            "每完成一步立即调用，让用户随时看到整体进度。"

    override val parametersJson =
        """{"type":"object","properties":{"id":{"type":"string","description":"任务条目 id（如 \"1\"）"}},"required":["id"]}"""

    override suspend fun execute(argsJson: String, context: ToolContext): ToolExecutionResult = try {
        doExecute(argsJson, context)
    } catch (e: Exception) {
        ToolExecutionResult(false, "标记任务完成失败：${e.message ?: e.javaClass.simpleName}")
    }

    private fun doExecute(argsJson: String, context: ToolContext): ToolExecutionResult {
        val obj = parseArgs(argsJson)
            ?: return ToolExecutionResult(false, "参数解析失败，需要 id（要标记为完成的任务条目 id）")
        val id = obj.scalar("id")
        if (id.isEmpty()) return ToolExecutionResult(false, "缺少 id：请传入要标记完成的任务条目 id（如 \"1\"）")
        if (!store.updateStatus(context.sessionId, id, PlanTaskStatus.DONE)) {
            return notFoundResult(id, store.get(context.sessionId))
        }
        val plan = store.get(context.sessionId)
        return ToolExecutionResult(true, "任务 $id 已标记为已完成。${progressSuffix(plan)}")
    }
}

// ===== 文件私有 JSON 解析与回执小件（与 SaveSkillTool 同款风格） =====

/** 解析 JSON 对象参数；非法 JSON / 非对象返回 null。 */
private fun parseArgs(argsJson: String): JsonObject? = try {
    Json.parseToJsonElement(argsJson) as? JsonObject
} catch (e: Exception) {
    null
}

/** 取对象某键的标量文本（缺失或 null 返回空串）。 */
private fun JsonObject.scalar(key: String): String =
    (this[key] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()

/** status 字符串 → 枚举（小写归一后查表；非法值返回 null）。 */
private fun statusOrNull(raw: String): PlanTaskStatus? = when (raw.lowercase()) {
    "pending" -> PlanTaskStatus.PENDING
    "in_progress" -> PlanTaskStatus.IN_PROGRESS
    "done" -> PlanTaskStatus.DONE
    "failed" -> PlanTaskStatus.FAILED
    "cancelled" -> PlanTaskStatus.CANCELLED
    else -> null
}

/** 状态的中文标签（回执展示用，模型与用户都直读）。 */
private fun statusLabel(status: PlanTaskStatus): String = when (status) {
    PlanTaskStatus.PENDING -> "待开始"
    PlanTaskStatus.IN_PROGRESS -> "进行中"
    PlanTaskStatus.DONE -> "已完成"
    PlanTaskStatus.FAILED -> "已失败"
    PlanTaskStatus.CANCELLED -> "已取消"
}

/** 当前进度摘要（done 数/总数），附在成功回执尾部。 */
private fun progressSuffix(plan: List<PlanTask>): String {
    val done = plan.count { it.status == PlanTaskStatus.DONE }
    return "完成度 $done/${plan.size}"
}

/** id 未命中时的统一失败回执：引导建计划 + 附当前计划全貌帮助模型自纠。 */
private fun notFoundResult(id: String, plan: List<PlanTask>): ToolExecutionResult {
    val overview = if (plan.isEmpty()) {
        "当前会话还没有任务计划"
    } else {
        "当前计划：\n" + plan.joinToString("\n") { task ->
            "${task.id}. ${task.title}[${statusLabel(task.status)}]"
        }
    }
    return ToolExecutionResult(
        false,
        "未找到对应任务（id=$id），请先用 create_task_plan 建立计划。$overview",
    )
}
