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
import com.bamboomosaic.llmchat.core.domain.SettingsRepository
import com.bamboomosaic.llmchat.core.domain.TokenUsageRecord
import com.bamboomosaic.llmchat.core.domain.TokenUsageRepository
import com.bamboomosaic.llmchat.core.domain.ToolCallInfo
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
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
import javax.inject.Inject
import javax.inject.Singleton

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

    private val _activeRuns = MutableStateFlow<Map<String, LiveAgentRun>>(emptyMap())
    val activeRuns: StateFlow<Map<String, LiveAgentRun>> = _activeRuns.asStateFlow()

    private val _completions = MutableSharedFlow<AgentRunCompletion>(extraBufferCapacity = 32)
    val completions: SharedFlow<AgentRunCompletion> = _completions.asSharedFlow()

    init {
        AgentForegroundService.onStopAllRequested = { stopAll() }
    }

    fun isRunning(conversationId: String): Boolean =
        jobs[conversationId]?.isActive == true || _activeRuns.value.containsKey(conversationId)

    fun startRun(request: AgentBackgroundRequest) {
        val conversationId = request.conversationId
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
            ))
        }
        AgentForegroundService.startOrUpdate(appContext, "准备中...", _activeRuns.value.size)

        lateinit var currentJob: Job
        currentJob = scope.launch(start = CoroutineStart.LAZY) {
            var text = ""
            var reasoning = ""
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
                        is AgentEvent.ToolStarted -> {
                            val idx = calls.indexOfFirst { it.id == event.call.id }
                            if (idx >= 0) calls[idx] = event.call else calls += event.call
                            if (roundCallIds.none { it == event.call.id }) roundCallIds += event.call.id
                            statusSummary = "第 $round 轮 · 执行 ${event.call.name}"
                            publishLive(force = true)
                            refreshNotification(statusSummary)
                        }
                        is AgentEvent.ToolFinished -> {
                            val idx = calls.indexOfFirst { it.id == event.call.id }
                            if (idx >= 0) calls[idx] = event.call else calls += event.call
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
                    )
                }
                throw ce
            } finally {
                withContext(NonCancellable) {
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
        jobs[conversationId]?.cancel()
    }

    fun stopAll() {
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
    ) {
        val conversationId = request.conversationId
        val persistText = finalText.ifBlank { text }
        val persistReasoning = finalReasoning.ifBlank { reasoning }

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
        if (persistText.isNotBlank() || calls.isNotEmpty() || persistReasoning.isNotBlank() || steps.isNotEmpty()) {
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
                    agentSteps = steps,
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
    }
}
