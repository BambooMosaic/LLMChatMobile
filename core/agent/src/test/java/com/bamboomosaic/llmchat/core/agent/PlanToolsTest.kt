package com.bamboomosaic.llmchat.core.agent

import com.bamboomosaic.llmchat.core.agent.tools.CreateTaskPlanTool
import com.bamboomosaic.llmchat.core.agent.tools.MarkTaskCompletedTool
import com.bamboomosaic.llmchat.core.agent.tools.TaskPlanStore
import com.bamboomosaic.llmchat.core.agent.tools.UpdateTaskStatusTool
import com.bamboomosaic.llmchat.core.domain.PlanTaskStatus
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 53 轮：任务计划三工具（create_task_plan / update_task_status / mark_task_completed）单测——
 * 参数校验 / 回执内容 / store 状态真实推进 / 会话隔离 / schema 完整性。 */
class PlanToolsTest {

    // JUnit4 每个测试方法新建实例 → 每个测试天然拿到全新 store（无跨测试串扰）
    private val store = TaskPlanStore()
    private val create = CreateTaskPlanTool(store)
    private val update = UpdateTaskStatusTool(store)
    private val mark = MarkTaskCompletedTool(store)

    private val ctx = ToolContext(workspaceRoot = null, sessionId = "s1")
    private val ctxB = ToolContext(workspaceRoot = null, sessionId = "s2")

    // ==================== 参数构造小件 ====================

    private fun createArgs(vararg titles: String): String = buildJsonObject {
        put(
            "tasks",
            buildJsonArray {
                titles.forEach { title -> add(buildJsonObject { put("title", title) }) }
            },
        )
    }.toString()

    private fun updateArgs(id: String, status: String): String = buildJsonObject {
        put("id", id)
        put("status", status)
    }.toString()

    private fun markArgs(id: String): String = buildJsonObject {
        put("id", id)
    }.toString()

    // ==================== Schema ====================

    @Test
    fun schemasParseAndDeclareRequiredFields() {
        listOf(create, update, mark).forEach { tool ->
            val schema = Json.parseToJsonElement(tool.parametersJson).jsonObject
            assertEquals("object", schema["type"]!!.jsonPrimitive.content)
            val properties = schema["properties"]!!.jsonObject
            val required = schema["required"]!!.jsonArray.map { it.jsonPrimitive.content }
            assertTrue(tool.name, required.isNotEmpty())
            required.forEach { key -> assertTrue("${tool.name} required=$key", properties.containsKey(key)) }
        }
        // update_task_status 的 status 必须是五值枚举（协调器拦截参数做 UI 记账依赖该约定）
        val updateProperties = Json.parseToJsonElement(update.parametersJson).jsonObject["properties"]!!.jsonObject
        val statusSchema = updateProperties["status"]!!.jsonObject
        assertEquals(
            listOf("pending", "in_progress", "done", "failed", "cancelled"),
            statusSchema["enum"]!!.jsonArray.map { it.jsonPrimitive.content },
        )
    }

    @Test
    fun toolsRegisterInRegistryWithStableNames() {
        val registry = ToolRegistry(listOf(create, update, mark))
        assertEquals(
            listOf("create_task_plan", "update_task_status", "mark_task_completed"),
            registry.specs().map { it.name },
        )
    }

    // ==================== create_task_plan ====================

    @Test
    fun createReturnsCountAndAllTitlesAndStoreAllPending() = runBlocking {
        val result = create.execute(createArgs("调研需求", "编写实现", "自测验证"), ctx)
        assertTrue(result.output, result.success)
        assertTrue(result.output, result.output.contains("已创建 3 项任务计划"))
        assertTrue(result.output, result.output.contains("1. 调研需求"))
        assertTrue(result.output, result.output.contains("2. 编写实现"))
        assertTrue(result.output, result.output.contains("3. 自测验证"))
        val plan = store.get("s1")
        assertEquals(3, plan.size)
        assertEquals(listOf("1", "2", "3"), plan.map { it.id })
        assertTrue(plan.all { it.status == PlanTaskStatus.PENDING })
    }

    @Test
    fun createRejectsEmptyOrMissingTasks() = runBlocking {
        val empty = create.execute("""{"tasks":[]}""", ctx)
        assertFalse(empty.success)
        assertTrue(empty.output, empty.output.contains("tasks 为空"))

        val missing = create.execute("""{"other":1}""", ctx)
        assertFalse(missing.success)
        assertTrue(missing.output, missing.output.contains("缺少 tasks"))

        // 失败不得写入 store
        assertTrue(store.get("s1").isEmpty())
    }

    @Test
    fun createRejectsMoreThanTwentyTasks() = runBlocking {
        val titles = (1..21).map { "任务$it" }
        val result = create.execute(createArgs(*titles.toTypedArray()), ctx)
        assertFalse(result.success)
        assertTrue(result.output, result.output.contains("上限 20"))
        assertTrue(store.get("s1").isEmpty())
    }

    @Test
    fun createRejectsBlankTitleWithIndexHint() = runBlocking {
        val result = create.execute("""{"tasks":[{"title":"  "},{"title":"有效"}]}""", ctx)
        assertFalse(result.success)
        assertTrue(result.output, result.output.contains("第 1 项"))
        assertTrue(result.output, result.output.contains("title"))
        assertTrue(store.get("s1").isEmpty())
    }

    @Test
    fun recreateReplacesWholePlanNotAppend() = runBlocking {
        assertTrue(create.execute(createArgs("旧步骤一", "旧步骤二", "旧步骤三"), ctx).success)
        val second = create.execute(createArgs("新步骤一", "新步骤二"), ctx)
        assertTrue(second.output, second.success)
        val plan = store.get("s1")
        assertEquals("整体替换而非追加", 2, plan.size)
        assertEquals(listOf("新步骤一", "新步骤二"), plan.map { it.title })
        assertEquals(listOf("1", "2"), plan.map { it.id })
        assertTrue(plan.all { it.status == PlanTaskStatus.PENDING })
    }

    // ==================== update_task_status ====================

    @Test
    fun updateAcceptsAllLegalStatusesAndMutatesStore() = runBlocking {
        create.execute(createArgs("甲", "乙", "丙", "丁", "戊"), ctx)
        listOf(
            "1" to "in_progress",
            "2" to "done",
            "3" to "failed",
            "4" to "cancelled",
            "5" to "pending",
        ).forEach { (id, status) ->
            val result = update.execute(updateArgs(id, status), ctx)
            assertTrue("$id=$status ${result.output}", result.success)
        }
        assertEquals(
            listOf(
                PlanTaskStatus.IN_PROGRESS,
                PlanTaskStatus.DONE,
                PlanTaskStatus.FAILED,
                PlanTaskStatus.CANCELLED,
                PlanTaskStatus.PENDING,
            ),
            store.get("s1").map { it.status },
        )
    }

    @Test
    fun updateRejectsIllegalStatusString() = runBlocking {
        create.execute(createArgs("唯一项"), ctx)
        val result = update.execute(updateArgs("1", "completed"), ctx)
        assertFalse(result.success)
        assertTrue(result.output, result.output.contains("非法 status"))
        assertTrue(result.output, result.output.contains("pending"))
        assertTrue(result.output, result.output.contains("cancelled"))
        // store 未被改动
        assertEquals(PlanTaskStatus.PENDING, store.get("s1").single().status)
    }

    @Test
    fun updateUnknownIdFailsWithNotFoundHintAndPlanOverview() = runBlocking {
        create.execute(createArgs("存在的一步", "存在的两步"), ctx)
        val result = update.execute(updateArgs("9", "done"), ctx)
        assertFalse(result.success)
        assertTrue(result.output, result.output.contains("未找到"))
        assertTrue(result.output, result.output.contains("create_task_plan"))
        // 回执附当前计划全貌帮助模型自纠
        assertTrue(result.output, result.output.contains("当前计划"))
        assertTrue(result.output, result.output.contains("1. 存在的一步"))
        assertTrue(result.output, result.output.contains("2. 存在的两步"))
    }

    @Test
    fun updateWithoutAnyPlanAlsoGuidesToCreateFirst() = runBlocking {
        val result = update.execute(updateArgs("1", "done"), ctx)
        assertFalse(result.success)
        assertTrue(result.output, result.output.contains("未找到"))
        assertTrue(result.output, result.output.contains("还没有任务计划"))
    }

    @Test
    fun updateMissingArgsFailCleanly() = runBlocking {
        create.execute(createArgs("一步"), ctx)
        assertFalse(update.execute("""{"status":"done"}""", ctx).success)
        assertFalse(update.execute("""{"id":"1"}""", ctx).success)
        assertFalse(update.execute("not json", ctx).success)
        assertEquals(PlanTaskStatus.PENDING, store.get("s1").single().status)
    }

    // ==================== mark_task_completed ====================

    @Test
    fun markSetsDoneInStoreAndReportsProgress() = runBlocking {
        create.execute(createArgs("第一步", "第二步", "第三步"), ctx)
        val first = mark.execute(markArgs("1"), ctx)
        assertTrue(first.output, first.success)
        assertEquals(PlanTaskStatus.DONE, store.get("s1").first { it.id == "1" }.status)
        assertTrue(first.output, first.output.contains("1/3"))

        val second = mark.execute(markArgs("3"), ctx)
        assertTrue(second.output, second.success)
        assertEquals(PlanTaskStatus.DONE, store.get("s1").first { it.id == "3" }.status)
        assertTrue(second.output, second.output.contains("2/3"))

        // 未知 id 同款「未找到」引导
        val unknown = mark.execute(markArgs("7"), ctx)
        assertFalse(unknown.success)
        assertTrue(unknown.output, unknown.output.contains("未找到"))
    }

    // ==================== sessionId 隔离 ====================

    @Test
    fun sessionsAreIsolatedInStore() = runBlocking {
        // s1 三项 / s2 一项，计划与状态互不串
        assertTrue(create.execute(createArgs("A一", "A二", "A三"), ctx).success)
        assertTrue(create.execute(createArgs("B一"), ctxB).success)

        assertTrue(update.execute(updateArgs("1", "done"), ctx).success)
        // s2 的 "1" 不受影响（s1 推进不泄漏到 s2）
        assertEquals(PlanTaskStatus.PENDING, store.get("s2").single().status)
        assertEquals(PlanTaskStatus.DONE, store.get("s1").first().status)

        // s2 只有 1 项：引用 s1 才有的 id "3" 未命中
        val missInB = update.execute(updateArgs("3", "done"), ctxB)
        assertFalse(missInB.success)
        assertTrue(missInB.output, missInB.output.contains("未找到"))
        // s1 计划不受 s2 失败调用影响
        assertEquals(3, store.get("s1").size)
    }
}
