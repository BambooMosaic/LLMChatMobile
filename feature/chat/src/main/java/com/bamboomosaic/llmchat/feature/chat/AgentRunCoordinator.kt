package com.bamboomosaic.llmchat.feature.chat

import android.content.Context
import com.bamboomosaic.llmchat.core.agent.AgentEngine
import com.bamboomosaic.llmchat.core.agent.AgentEvent
import com.bamboomosaic.llmchat.core.agent.AgentRunParams
import com.bamboomosaic.llmchat.core.domain.AgentStep
import com.bamboomosaic.llmchat.core.domain.ApiError
import com.bamboomosaic.llmchat.core.domain.AppSettings
import com.bamboomosaic.llmchat.core.domain.ChatMessage
import com.bamboomosaic.llmchat.core.domain.ConversationRepository
import com.bamboomosaic.llmchat.core.domain.MessageRole
import com.bamboomosaic.llmchat.core.domain.PlanTask
import com.bamboomosaic.llmchat.core.domain.PlanTaskStatus
import com.bamboomosaic.llmchat.core.domain.SettingsRepository
import com.bamboomosaic.llmchat.core.domain.TokenUsageRecord
import com.bamboomosaic.llmchat.core.domain.TokenUsageRepository
import com.bamboomosaic.llmchat.core.domain.ToolCallInfo
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import javax.inject.Inject
import javax.inject.Singleton

/** 45 轮：ask_user 待回答提问（挂起中的 Agent 请求用户决策；questionId 防旧答案覆盖新问题）。 */
data class PendingUserQuestion(
    val questionId: Long,
    val prompt: String,
    val options: List<String>,
)

data class LiveAgentRun(
    val conversationId: String,
    val round: Int,
    val text: String,
    val reasoning: String,
    val toolCalls: List<ToolCallInfo>,
    val steps: List<AgentStep>,
    val agentNote: String?,
    val promptTokens: Long,
    val completionTokens: Long,
    val statusSummary: String,
    /** 45 轮：当前挂起等待用户回答的提问；null = 无。 */
    val pendingQuestion: PendingUserQuestion? = null,
    /**
     * 52 轮：本次运行起始时刻（SystemClock.elapsedRealtime 毫秒）——折叠行「已工作 N 秒」
     * 的换算锚点。用 elapsedRealtime 保证单调（不受系统时间校准影响）；协调器应用级存活，
     * 切会话/切后台/锁屏后计时不清零。
     */
    val startedAtElapsedMillis: Long = 0L,
    /** 53 轮：当前任务计划快照（create_task_plan 重建，随 update_task_status/mark_task_completed 推进）。 */
    val planTasks: List<PlanTask> = emptyList(),
    /** 53 轮：本次运行已变更（创建/写入/编辑/删除）的去重文件数。 */
    val filesChanged: Int = 0,
    /** 53 轮：本次运行累计新增行数（写工具 content / edit_file new_text 结算；55 轮修复起按 countContentLines 口径，结尾换行不多计）。 */
    val linesAdded: Int = 0,
    /** 53 轮：本次运行累计移除行数（edit_file old_text 结算；55 轮修复起按 countContentLines 口径）。 */
    val linesRemoved: Int = 0,
    /** 55 轮：本次运行逐文件变更统计（文件面板渲染用；快照时转不可变列表防可变泄漏）。 */
    val fileChanges: List<FileChangeStat> = emptyList(),
)

data class AgentRunCompletion(
    val conversationId: String,
    val savedId: Long,
    val savedVersion: Int,
    val persistText: String,
    val persistReasoning: String,
    val calls: List<ToolCallInfo>,
    val note: String?,
    val steps: List<AgentStep>,
    val promptTokens: Long,
    val completionTokens: Long,
    val error: ApiError?,
    val triggerAutoTitle: Boolean,
    val userTextForTitle: String,
    val titleSourceText: String,
    /** 53 轮：最终任务计划快照（供 VM 填充会话内结束摘要状态栏）。 */
    val planTasks: List<PlanTask> = emptyList(),
    /** 53 轮：本次运行变更文件数（去重）。 */
    val filesChanged: Int = 0,
    /** 53 轮：本次运行累计新增行数。 */
    val linesAdded: Int = 0,
    /** 53 轮：本次运行累计移除行数。 */
    val linesRemoved: Int = 0,
    /** 55 轮：本次运行逐文件变更统计（VM 填 lastFinalBar → 文件面板渲染用）。 */
    val fileChanges: List<FileChangeStat> = emptyList(),
    /**
     * 53 轮：本次完成是否来自用户手动停止（stopRun/stopAll 触发的 CancellationException 路径）。
     * 手动停止时 error 为 null（取消路径 explicitError=null），状态栏红点只能靠本标志区分。
     */
    val wasCancelled: Boolean = false,
)

data class AgentBackgroundRequest(
    val conversationId: String,
    val draftModeId: String,
    val draftUserPrompt: String?,
    val currentSettings: AppSettings,
    val modelName: String,
    val userTextForTitle: String,
    val userImages: List<String>,
    val persistUserMessage: Boolean,
    val userParentId: Long?,
    val versionKeyOf: (suspend () -> Long)?,
    val params: AgentRunParams,
    val stoppedNote: String,
    val emptyResponseErrorText: String,
    val unsupportedHint: String,
    val shouldClearDraft: Boolean,
    val conversationExists: Boolean,
    val titleAuto: Boolean,
    val onPersistUserClearedDraft: (() -> Unit)? = null,
)

@Singleton
class AgentRunCoordinator @Inject constructor(
    @ApplicationContext private val appContext: Context,
    private val agentEngine: AgentEngine,
    private val conversationRepository: ConversationRepository,
    private val tokenUsageRepository: TokenUsageRepository,
    private val settingsRepository: SettingsRepository,
) {

    private class AgentFailure(val event: AgentEvent.Failed) : Exception(event.message)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val jobs = ConcurrentHashMap<String, Job>()

    // 45 轮：ask_user 挂起中枢——key = conversationId，value = (questionId, deferred) 的原子槽
    // （AtomicReference 保证 stopRun/stopAll/同会话新任务替换与 answerQuestion 的读写不撕裂）
    private val askDeferreds =
        ConcurrentHashMap<String, AtomicReference<Pair<Long, CompletableDeferred<String>>?>>()
    private val askSeq = AtomicLong(0)

    private val _activeRuns = MutableStateFlow<Map<String, LiveAgentRun>>(emptyMap())
    val activeRuns: StateFlow<Map<String, LiveAgentRun>> = _activeRuns.asStateFlow()

    private val _completions = MutableSharedFlow<AgentRunCompletion>(extraBufferCapacity = 32)
    val completions: SharedFlow<AgentRunCompletion> = _completions.asSharedFlow()

    init {
        AgentForegroundService.onStopAllRequested = { stopAll() }
    }

    fun isRunning(conversationId: String): Boolean =
        jobs[conversationId]?.isActive == true || _activeRuns.value.containsKey(conversationId)

    /**
     * 45 轮：ask_user 挂起中枢。挂起当前会话的 Agent：登记提问并等待用户回答；
     * 任务被停止 / 被同会话新任务替换时抛 CancellationException（引擎协程走正常取消路径）。
     */
    suspend fun askUser(conversationId: String, prompt: String, options: List<String>): String {
        val deferred = CompletableDeferred<String>()
        val qid = askSeq.incrementAndGet()
        val slot = AtomicReference(Pair<Long, CompletableDeferred<String>>(qid, deferred))
        askDeferreds[conversationId] = slot
        // 写入 pendingQuestion 状态（立即 publish，让 UI 渲染提问卡片）
        _activeRuns.update { map ->
            val cur = map[conversationId] ?: return@update map
            map + (conversationId to cur.copy(
                pendingQuestion = PendingUserQuestion(qid, prompt, options),
                statusSummary = "等待你的回答…",
            ))
        }
        AgentForegroundService.startOrUpdate(appContext, "等待你的回答…", _activeRuns.value.size.coerceAtLeast(1))
        // 51 轮：Android 12+ 拒绝后台启动前台服务时（startOrUpdate 被 runCatching 吞掉）用户无感知——
        // 额外发一条普通通知提示用户回来回答（与 FGS 进度通知并存，不同 id）；恢复后撤掉。
        // finally 覆盖全部恢复路径：answerQuestion 完成 / stopRun·stopAll·同会话替换取消，均走此处
        AgentForegroundService.notifyAskUser(appContext, prompt)
        try {
            return deferred.await()
        } finally {
            AgentForegroundService.cancelAskNotification(appContext)
            askDeferreds.remove(conversationId, slot)
            // 清除 pendingQuestion（会话运行态已被移除时 update 自然空转）
            _activeRuns.update { map ->
                val cur = map[conversationId] ?: return@update map
                map + (conversationId to cur.copy(
                    pendingQuestion = null,
                    statusSummary = "第 ${cur.round} 轮 · 思考中",
                ))
            }
        }
    }

    /** 45 轮：用户回答提问（questionId 匹配才生效；防止旧问题覆盖新问题）。 */
    fun answerQuestion(conversationId: String, questionId: Long, answer: String) {
        askDeferreds[conversationId]?.get()?.let { (qid, deferred) ->
            if (qid == questionId) deferred.complete(answer)
        }
    }

    /** 45 轮：以 CancellationException 完成该会话未回答的提问（无提问时静默）。 */
    private fun cancelPendingAsk(conversationId: String) {
        askDeferreds[conversationId]?.get()?.second?.completeExceptionally(
            CancellationException("任务已停止"),
        )
    }

    fun startRun(request: AgentBackgroundRequest) {
        val conversationId = request.conversationId
        // 45 轮：同会话旧任务的未回答提问先以异常完成（挂起的 askUser 立即恢复走取消路径），再取消旧协程
        cancelPendingAsk(conversationId)
        // 仅取消同一会话的旧任务，允许多个不同会话各自独立后台运行
        jobs[conversationId]?.cancel()

        // 同步写入初始运行态并立即拉起前台服务（确保点击发送仍处于前台时满足 Android 12+ FGS 限制）
        _activeRuns.update { map ->
            map + (conversationId to LiveAgentRun(
                conversationId = conversationId,
                round = 0,
                text = "",
                reasoning = "",
                toolCalls = emptyList(),
                steps = emptyList(),
                agentNote = null,
                promptTokens = 0L,
                completionTokens = 0L,
                statusSummary = "准备中...",
                pendingQuestion = null,
                startedAtElapsedMillis = android.os.SystemClock.elapsedRealtime(),
                // 53 轮：状态栏记账初始值（运行中字段随 ToolFinished 结算逐步填充）
                planTasks = emptyList(),
                filesChanged = 0,
                linesAdded = 0,
                linesRemoved = 0,
                fileChanges = emptyList(),
            ))
        }
        AgentForegroundService.startOrUpdate(appContext, "准备中...", _activeRuns.value.size)

        lateinit var currentJob: Job
        currentJob = scope.launch(start = CoroutineStart.LAZY) {
            var text = ""
            var reasoning = ""
            // 52 轮：运行起始锚点（与 startRun 初始写入的取值口径一致），随每次快照发布给 UI
            val startedAtElapsed = android.os.SystemClock.elapsedRealtime()
            val calls = mutableListOf<ToolCallInfo>()
            var round = 0
            var note: String? = null
            var promptTokens = 0L
            var completionTokens = 0L
            var cacheHitTokens = 0L
            var reasoningTokens = 0L
            var statusSummary = "准备中..."
            var lastPublishAt = 0L
            var lastNotifAt = 0L

            // 53 轮：运行状态栏记账——计划任务 / 文件变更数 / 新增与移除行数
            val planTasks = mutableListOf<PlanTask>()
            var filesChanged = 0
            var linesAdded = 0
            var linesRemoved = 0
            // 55 轮：逐文件统计（key=path，value=[added, removed] 累计；LinkedHashMap 保持
            // 首次触及顺序，文件面板按此顺序逐行渲染）——替代原 touchedFiles 去重集合
            val fileStats = LinkedHashMap<String, IntArray>()

            val steps = mutableListOf<AgentStep>()
            var curReasoning = StringBuilder()
            var curText = StringBuilder()
            val roundCallIds = mutableListOf<String>()
            var lastRoundText = ""
            var lastRoundReasoning = ""
            var resolvedVersionKey: Long? = null

            fun flushRound(reportOverride: String? = null) {
                val thinking = curReasoning.toString()
                val report = reportOverride ?: curText.toString()
                if (thinking.isNotBlank()) steps += AgentStep.Thinking(thinking)
                roundCallIds.forEach { steps += AgentStep.Tool(it) }
                if (report.isNotBlank()) steps += AgentStep.Report(report)
                lastRoundText = report
                lastRoundReasoning = thinking
                curReasoning = StringBuilder()
                curText = StringBuilder()
                roundCallIds.clear()
            }

            fun snapshotSteps(): List<AgentStep> {
                val live = mutableListOf<AgentStep>()
                if (curReasoning.isNotEmpty()) live += AgentStep.Thinking(curReasoning.toString())
                roundCallIds.forEach { live += AgentStep.Tool(it) }
                if (curText.isNotEmpty()) live += AgentStep.Report(curText.toString())
                return if (live.isEmpty()) steps.toList() else steps + live
            }

            fun publishLive(force: Boolean) {
                val now = System.currentTimeMillis()
                if (!force && now - lastPublishAt < LIVE_UPDATE_INTERVAL_MS) return
                lastPublishAt = now
                // 45 轮：快照携带当前待回答提问（askUser 与引擎事件同协程顺序执行，读已发布态即可）
                val pendingQuestion = _activeRuns.value[conversationId]?.pendingQuestion
                val snapshot = LiveAgentRun(
                    conversationId = conversationId,
                    round = round,
                    text = text,
                    reasoning = reasoning,
                    toolCalls = calls.toList(),
                    steps = snapshotSteps(),
                    agentNote = note,
                    promptTokens = promptTokens,
                    completionTokens = completionTokens,
                    statusSummary = statusSummary,
                    pendingQuestion = pendingQuestion,
                    startedAtElapsedMillis = startedAtElapsed,
                    // 53 轮：状态栏记账随快照发布（planTasks 防御性拷贝，避免可变列表泄漏）
                    planTasks = planTasks.toList(),
                    filesChanged = filesChanged,
                    linesAdded = linesAdded,
                    linesRemoved = linesRemoved,
                    // 55 轮：逐文件统计转不可变列表快照（防 LinkedHashMap/IntArray 可变泄漏）
                    fileChanges = fileStats.map { FileChangeStat(it.key, it.value[0], it.value[1]) },
                )
                _activeRuns.update { map ->
                    if (jobs[conversationId] === currentJob) map + (conversationId to snapshot) else map
                }
            }

            fun refreshNotification(summary: String) {
                val now = System.currentTimeMillis()
                if (now - lastNotifAt < NOTIF_UPDATE_INTERVAL_MS) return
                lastNotifAt = now
                AgentForegroundService.startOrUpdate(
                    appContext,
                    summary,
                    _activeRuns.value.size.coerceAtLeast(1),
                )
            }

            /**
             * 53 轮：工具完成记账——只结算 success=true 的调用，给运行状态栏喂
             * 计划任务 / 文件变更 / 增删行数。参数解析失败或键缺失一律静默跳过
             * （记账是纯展示增强，绝不影响工具执行主链路）。文件工具参数键名
             * 以 WorkspaceFileTools.kt 真实 schema 为准：path/content/old_text/new_text。
             * 55 轮修复：行数改用 [countContentLines]（ChatViewModel 同包 internal，
             * 结尾换行不再多计 1 空行，与 rebuildStatusBarFromMessages/deriveFileChanges
             * 三方同源同口径）。
             */
            fun settleToolResult(call: ToolCallInfo) {
                if (call.success != true) return
                val args = runCatching { org.json.JSONObject(call.argumentsJson) }.getOrNull() ?: return
                when (call.name) {
                    "create_task_plan" -> {
                        val arr = args.optJSONArray("tasks") ?: return
                        planTasks.clear()
                        for (i in 0 until arr.length()) {
                            val t = arr.optJSONObject(i) ?: continue
                            val title = t.optString("title")
                            if (title.isBlank()) continue
                            val desc = t.optString("description")
                            planTasks += PlanTask(
                                id = (planTasks.size + 1).toString(),
                                title = title,
                                description = desc.takeIf { it.isNotBlank() },
                                status = PlanTaskStatus.PENDING,
                            )
                        }
                    }
                    "update_task_status" -> {
                        val id = args.optString("id")
                        val status = TASK_STATUS_BY_TEXT[args.optString("status")] ?: return
                        val idx = planTasks.indexOfFirst { it.id == id }
                        if (idx >= 0) planTasks[idx] = planTasks[idx].copy(status = status)
                    }
                    "mark_task_completed" -> {
                        val id = args.optString("id")
                        val idx = planTasks.indexOfFirst { it.id == id }
                        if (idx >= 0) planTasks[idx] = planTasks[idx].copy(status = PlanTaskStatus.DONE)
                    }
                    "create_file", "write_file" -> {
                        val content = args.optString("content")
                        val path = args.optString("path")
                        val prev = fileStats[path] ?: IntArray(2)
                        prev[0] += countContentLines(content)
                        fileStats[path] = prev
                    }
                    "edit_file" -> {
                        // old_text/new_text 与工具层同口径绝不 trim：行数按原文结算（含缩进换行）
                        val newText = args.optString("new_text")
                        val oldText = args.optString("old_text")
                        val path = args.optString("path")
                        val prev = fileStats[path] ?: IntArray(2)
                        prev[0] += countContentLines(newText)
                        prev[1] += countContentLines(oldText)
                        fileStats[path] = prev
                    }
                    "delete_file" -> {
                        // 删除行数不可知，仅登记文件（已记过行数的保留原累计）
                        fileStats.putIfAbsent(args.optString("path"), IntArray(2))
                    }
                    // 55 轮：svg_to_png 的 PNG 产物登记为文件变更（二进制不记行数）——
                    // 否则渲染出的图片不进文件面板/附件卡
                    "svg_to_png" -> {
                        val svgPath = args.optString("svg_path")
                        val pngPath = args.optString("png_path").takeIf { it.isNotBlank() }
                            ?: svgPath.substringBeforeLast('.') + ".png"
                        fileStats.putIfAbsent(pngPath, IntArray(2))
                    }
                }
                // 55 轮：每次结算后汇总值全部由 fileStats 派生（与 rebuildStatusBarFromMessages 同源口径）
                filesChanged = fileStats.size
                linesAdded = fileStats.values.sumOf { it[0] }
                linesRemoved = fileStats.values.sumOf { it[1] }
            }

            try {
                if (request.persistUserMessage) {
                    if (!request.conversationExists) {
                        conversationRepository.ensureConversationWithMode(
                            conversationId = conversationId,
                            title = "新对话",
                            modeId = request.draftModeId,
                            userPrompt = request.draftUserPrompt,
                            temperature = null,
                            topP = null,
                        )
                    }
                    conversationRepository.ensureConversation(
                        conversationId,
                        request.userTextForTitle.take(MAX_TITLE_LENGTH),
                    )
                    conversationRepository.updateTitleIfPlaceholder(
                        conversationId,
                        request.userTextForTitle.take(MAX_TITLE_LENGTH),
                    )
                    if (request.shouldClearDraft) {
                        settingsRepository.setDraft(conversationId, "")
                        request.onPersistUserClearedDraft?.invoke()
                    }
                    conversationRepository.appendMessage(
                        conversationId,
                        ChatMessage(
                            MessageRole.USER,
                            request.userTextForTitle,
                            images = request.userImages,
                            parentId = request.userParentId?.takeIf { it > 0 },
                        ),
                    )
                } else {
                    conversationRepository.ensureConversation(
                        conversationId,
                        request.userTextForTitle.take(MAX_TITLE_LENGTH),
                    )
                    conversationRepository.updateTitleIfPlaceholder(
                        conversationId,
                        request.userTextForTitle.take(MAX_TITLE_LENGTH),
                    )
                }
                resolvedVersionKey = request.versionKeyOf?.invoke()

                agentEngine.run(request.params).collect { event ->
                    when (event) {
                        is AgentEvent.IterationStart -> {
                            flushRound()
                            round = event.round
                            statusSummary = "第 $round 轮 · 思考中"
                            publishLive(force = true)
                            refreshNotification(statusSummary)
                        }
                        is AgentEvent.TextDelta -> {
                            text += event.chunk
                            curText.append(event.chunk)
                            publishLive(force = false)
                        }
                        is AgentEvent.ReasoningDelta -> {
                            reasoning += event.chunk
                            curReasoning.append(event.chunk)
                            publishLive(force = false)
                        }
                        is AgentEvent.ToolCallPending -> {
                            // 52 轮：工具名首片到达（参数 JSON 仍在生成中）——先用临时 id 插入占位卡片，
                            // 时间线立即出现「正在调用」态（running 分支因 success==null 自然命中）；
                            // ToolStarted 到达时按前缀+同名匹配替换为正式 id（防双卡片）。
                            // 同名 pending 已存在（同 attempt 不重复发；上一次 attempt 断流重试后
                            // 同名工具再次开始生成）不重复加卡片；最终未产生 ToolCallsReady 的残留
                            // 与既有 ToolStarted 后中断的行为一致，不做特殊清理
                            val hasSamePending = calls.any {
                                it.name == event.toolName && it.success == null &&
                                    it.argumentsJson.isBlank() && it.id.startsWith(PENDING_TOOL_ID_PREFIX)
                            }
                            if (!hasSamePending) {
                                val pendingId = PENDING_TOOL_ID_PREFIX + java.util.UUID.randomUUID()
                                calls += ToolCallInfo(id = pendingId, name = event.toolName, argumentsJson = "")
                                roundCallIds += pendingId
                            }
                            statusSummary = "第 $round 轮 · 正在调用 ${event.toolName}"
                            publishLive(force = true)
                            refreshNotification(statusSummary)
                        }
                        is AgentEvent.ToolStarted -> {
                            // 52 轮：pending 占位替换优先——存在「同名 + 未执行 + 参数为空」的临时条目
                            // 时视为同一次调用的占位（ToolCallPending 先行发出），用正式 id 原位替换
                            // （roundCallIds 同步替换），保证时间线上同一次调用只出现一张卡片
                            val pendingIdx = calls.indexOfFirst {
                                it.name == event.call.name && it.success == null &&
                                    it.argumentsJson.isBlank() && it.id.startsWith(PENDING_TOOL_ID_PREFIX)
                            }
                            if (pendingIdx >= 0) {
                                val replaced = calls[pendingIdx]
                                calls[pendingIdx] = event.call
                                val rid = roundCallIds.indexOf(replaced.id)
                                if (rid >= 0) roundCallIds[rid] = event.call.id
                            } else {
                                val idx = calls.indexOfFirst { it.id == event.call.id }
                                if (idx >= 0) calls[idx] = event.call else calls += event.call
                            }
                            if (roundCallIds.none { it == event.call.id }) roundCallIds += event.call.id
                            statusSummary = "第 $round 轮 · 执行 ${event.call.name}"
                            publishLive(force = true)
                            refreshNotification(statusSummary)
                        }
                        is AgentEvent.ToolFinished -> {
                            val idx = calls.indexOfFirst { it.id == event.call.id }
                            if (idx >= 0) calls[idx] = event.call else calls += event.call
                            // 53 轮：工具成功结算状态栏记账（计划/文件/行数），随后随快照发布
                            settleToolResult(event.call)
                            statusSummary = "第 $round 轮 · 思考中"
                            publishLive(force = true)
                            refreshNotification(statusSummary)
                        }
                        is AgentEvent.UsageUpdate -> {
                            promptTokens = event.promptTokens
                            completionTokens = event.completionTokens
                            cacheHitTokens = event.cacheHitTokens
                            reasoningTokens = event.reasoningTokens
                        }
                        is AgentEvent.Done -> {
                            flushRound(reportOverride = event.finalText)
                            if (event.text.isNotBlank()) text = event.text
                            if (event.reasoning.isNotBlank()) reasoning = event.reasoning
                            calls.clear()
                            calls += event.calls
                            note = event.note
                            promptTokens = event.promptTokens
                            completionTokens = event.completionTokens
                            cacheHitTokens = event.cacheHitTokens
                            reasoningTokens = event.reasoningTokens
                        }
                        is AgentEvent.Failed -> {
                            throw AgentFailure(event)
                        }
                    }
                }

                finalizeRun(
                    request = request,
                    text = text,
                    reasoning = reasoning,
                    calls = calls.toList(),
                    note = note,
                    promptTokens = promptTokens,
                    completionTokens = completionTokens,
                    cacheHitTokens = cacheHitTokens,
                    reasoningTokens = reasoningTokens,
                    finalText = lastRoundText,
                    finalReasoning = lastRoundReasoning,
                    steps = steps.toList(),
                    versionKeyOverride = resolvedVersionKey,
                    explicitError = null,
                    // 53 轮：状态栏记账随完成固化
                    planTasks = planTasks.toList(),
                    filesChanged = filesChanged,
                    linesAdded = linesAdded,
                    linesRemoved = linesRemoved,
                    fileChanges = fileStats.map { FileChangeStat(it.key, it.value[0], it.value[1]) },
                )
            } catch (failure: AgentFailure) {
                val error = classifyAgentError(failure.event.message, request.unsupportedHint)
                finalizeRun(
                    request = request,
                    text = failure.event.text,
                    reasoning = failure.event.reasoning,
                    calls = failure.event.calls,
                    note = null,
                    promptTokens = failure.event.promptTokens,
                    completionTokens = failure.event.completionTokens,
                    cacheHitTokens = failure.event.cacheHitTokens,
                    reasoningTokens = failure.event.reasoningTokens,
                    finalText = failure.event.finalText,
                    finalReasoning = failure.event.finalReasoning,
                    steps = steps.toList(),
                    versionKeyOverride = resolvedVersionKey,
                    explicitError = error,
                    // 53 轮：失败路径同样固化状态栏记账
                    planTasks = planTasks.toList(),
                    filesChanged = filesChanged,
                    linesAdded = linesAdded,
                    linesRemoved = linesRemoved,
                    fileChanges = fileStats.map { FileChangeStat(it.key, it.value[0], it.value[1]) },
                )
            } catch (ce: CancellationException) {
                flushRound()
                withContext(NonCancellable) {
                    finalizeRun(
                        request = request,
                        text = text,
                        reasoning = reasoning,
                        calls = calls.toList(),
                        note = request.stoppedNote,
                        promptTokens = promptTokens,
                        completionTokens = completionTokens,
                        cacheHitTokens = cacheHitTokens,
                        reasoningTokens = reasoningTokens,
                        finalText = lastRoundText,
                        finalReasoning = lastRoundReasoning,
                        steps = steps.toList(),
                        versionKeyOverride = resolvedVersionKey,
                        explicitError = null,
                        wasCancelled = true,
                        // 53 轮：手动停止路径固化状态栏记账（completion.wasCancelled → VM 红点）
                        planTasks = planTasks.toList(),
                        filesChanged = filesChanged,
                        linesAdded = linesAdded,
                        linesRemoved = linesRemoved,
                        fileChanges = fileStats.map { FileChangeStat(it.key, it.value[0], it.value[1]) },
                    )
                }
                throw ce
            } finally {
                withContext(NonCancellable) {
                    // 45 轮：防泄漏——无论取消/完成/替换，都移除本会话的 ask_user 挂起槽
                    askDeferreds.remove(conversationId)
                    if (jobs[conversationId] === currentJob) {
                        jobs.remove(conversationId)
                        _activeRuns.update { it - conversationId }
                    }
                    val remaining = _activeRuns.value
                    if (remaining.isEmpty()) {
                        AgentForegroundService.stop(appContext)
                    } else {
                        val summary = remaining.values.first().statusSummary
                        AgentForegroundService.startOrUpdate(appContext, summary, remaining.size)
                    }
                }
            }
        }
        jobs[conversationId] = currentJob
        currentJob.start()
    }

    fun stopRun(conversationId: String) {
        // 45 轮：取消 job 前先把未回答提问以异常完成——挂起中的 askUser 立即恢复并向上传播
        // CancellationException，引擎协程走正常取消路径（finalizeRun 固化部分产物）
        cancelPendingAsk(conversationId)
        jobs[conversationId]?.cancel()
    }

    fun stopAll() {
        // 45 轮：遍历所有会话的未回答提问逐一异常完成（弱一致 keySet，并发移除安全）
        askDeferreds.keys.forEach { cancelPendingAsk(it) }
        jobs.values.forEach { it.cancel() }
    }

    private suspend fun finalizeRun(
        request: AgentBackgroundRequest,
        text: String,
        reasoning: String,
        calls: List<ToolCallInfo>,
        note: String?,
        promptTokens: Long,
        completionTokens: Long,
        cacheHitTokens: Long,
        reasoningTokens: Long,
        finalText: String,
        finalReasoning: String,
        steps: List<AgentStep>,
        versionKeyOverride: Long?,
        explicitError: ApiError?,
        wasCancelled: Boolean = false,
        planTasks: List<PlanTask> = emptyList(),
        filesChanged: Int = 0,
        linesAdded: Int = 0,
        linesRemoved: Int = 0,
        fileChanges: List<FileChangeStat> = emptyList(),
    ) {
        val conversationId = request.conversationId
        val persistText = finalText.ifBlank { text }
        val persistReasoning = finalReasoning.ifBlank { reasoning }
        // 53 轮：运行级计划快照插到 steps 最前面（重启后从消息 agentSteps 重建状态栏摘要）
        val persistSteps = if (planTasks.isEmpty()) steps else listOf(AgentStep.Plan(planTasks)) + steps

        if (promptTokens + completionTokens > 0) {
            tokenUsageRepository.recordUsage(
                TokenUsageRecord(
                    sessionId = conversationId,
                    model = request.modelName,
                    promptTokens = promptTokens,
                    completionTokens = completionTokens,
                    timestamp = System.currentTimeMillis(),
                    cacheHitTokens = cacheHitTokens,
                    reasoningTokens = reasoningTokens,
                ),
            )
        }

        var savedId = 0L
        var savedVersion = 1
        if (persistText.isNotBlank() || calls.isNotEmpty() || persistReasoning.isNotBlank() ||
            persistSteps.isNotEmpty() || planTasks.isNotEmpty()
        ) {
            val vk = versionKeyOverride?.takeIf { it > 0 }
                ?: conversationRepository.getMessages(conversationId)
                    .lastOrNull { it.role == MessageRole.USER }?.id
                ?: 0L
            val saved = conversationRepository.appendVersionedReply(
                conversationId,
                ChatMessage(
                    role = MessageRole.ASSISTANT,
                    content = persistText,
                    reasoning = persistReasoning.takeIf { it.isNotBlank() },
                    toolCalls = calls,
                    agentNote = note,
                    agentSteps = persistSteps,
                    parentId = vk.takeIf { it > 0 },
                ),
                versionKey = vk,
            )
            savedId = saved.id
            savedVersion = saved.version
        }

        val finalError = explicitError ?: if (!wasCancelled && persistText.isBlank() && calls.isEmpty()) {
            ApiError(ApiError.Kind.UNKNOWN, request.emptyResponseErrorText)
        } else {
            null
        }

        val triggerAutoTitle = savedId > 0 &&
            request.currentSettings.tokenSavingLevel < 3 &&
            request.titleAuto

        _completions.tryEmit(
            AgentRunCompletion(
                conversationId = conversationId,
                savedId = savedId,
                savedVersion = savedVersion,
                persistText = persistText,
                persistReasoning = persistReasoning,
                calls = calls,
                note = note,
                steps = steps,
                promptTokens = promptTokens,
                completionTokens = completionTokens,
                error = finalError,
                triggerAutoTitle = triggerAutoTitle,
                userTextForTitle = request.userTextForTitle,
                titleSourceText = persistText.ifBlank { calls.lastOrNull()?.name ?: "" },
                // 53 轮：状态栏结束摘要数据（VM 填 lastFinalBar 用）
                planTasks = planTasks,
                filesChanged = filesChanged,
                linesAdded = linesAdded,
                linesRemoved = linesRemoved,
                fileChanges = fileChanges,
                wasCancelled = wasCancelled,
            ),
        )
    }

    private fun classifyAgentError(raw: String, unsupportedHint: String): ApiError {
        val lower = raw.lowercase()
        if (lower.contains("tool") || lower.contains("function")) {
            return ApiError(ApiError.Kind.UNKNOWN, unsupportedHint + "\n" + raw.take(160))
        }
        return ApiError.from(raw)
    }

    companion object {
        private const val MAX_TITLE_LENGTH = 24
        private const val LIVE_UPDATE_INTERVAL_MS = 80L
        private const val NOTIF_UPDATE_INTERVAL_MS = 800L

        /** 52 轮：ToolCallPending 占位卡片的临时 id 前缀（ToolStarted 按前缀+同名匹配替换）。 */
        private const val PENDING_TOOL_ID_PREFIX = "pending-"

        /** 53 轮：update_task_status 的 status 文本 → PlanTaskStatus 映射（枚举外文本忽略）。 */
        private val TASK_STATUS_BY_TEXT = mapOf(
            "pending" to PlanTaskStatus.PENDING,
            "in_progress" to PlanTaskStatus.IN_PROGRESS,
            "done" to PlanTaskStatus.DONE,
            "failed" to PlanTaskStatus.FAILED,
            "cancelled" to PlanTaskStatus.CANCELLED,
        )
    }
}
