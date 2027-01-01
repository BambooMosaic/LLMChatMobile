package com.bamboomosaic.llmchat.feature.chat

import android.content.Context
import android.widget.Toast
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.bamboomosaic.llmchat.core.agent.skill.BuiltInSkills
import com.bamboomosaic.llmchat.core.domain.AgentStep
import com.bamboomosaic.llmchat.core.domain.ApiConfig
import com.bamboomosaic.llmchat.core.domain.AppLanguage
import com.bamboomosaic.llmchat.core.domain.AppSettings
import com.bamboomosaic.llmchat.core.domain.DailyTokenStats
import com.bamboomosaic.llmchat.core.domain.HourlyTokenStats
import com.bamboomosaic.llmchat.core.domain.ChatMessage
import com.bamboomosaic.llmchat.core.domain.ChatModes
import com.bamboomosaic.llmchat.core.domain.ApiError
import com.bamboomosaic.llmchat.core.domain.ModeConfig
import com.bamboomosaic.llmchat.core.domain.SystemPromptBuilder
import com.bamboomosaic.llmchat.core.domain.ChatRepository
import com.bamboomosaic.llmchat.core.domain.ConfigRepository
import com.bamboomosaic.llmchat.core.domain.ContextWindow
import com.bamboomosaic.llmchat.core.domain.ContextWindowRepository
import com.bamboomosaic.llmchat.core.domain.Conversation
import com.bamboomosaic.llmchat.core.domain.ConversationRepository
import com.bamboomosaic.llmchat.core.domain.MessageRole
import com.bamboomosaic.llmchat.core.domain.PlanTaskStatus
import com.bamboomosaic.llmchat.core.domain.SettingsRepository
import com.bamboomosaic.llmchat.core.domain.ThemeMode
import com.bamboomosaic.llmchat.core.domain.TokenTotals
import com.bamboomosaic.llmchat.core.domain.TokenUsageRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import java.util.UUID
import javax.inject.Inject

data class UiMessage(
    val role: MessageRole,
    val text: String,
    val isStreaming: Boolean = false,
    val promptTokens: Long? = null,
    val completionTokens: Long? = null,
    /** 推理模型的思考内容，展示在正文之前。 */
    val reasoning: String = "",
    /** 思考内容是否折叠。 */
    val reasoningCollapsed: Boolean = false,
    /** 多模态图片 base64（仅用户消息）。 */
    val images: List<String> = emptyList(),
    /** 联网搜索到的网页累计数。null = 本轮未开启搜索；0 = 已发起尚未有结果。 */
    val searchPages: Int? = null,
    /**
     * 52 轮：智能体运行起始锚点（SystemClock.elapsedRealtime 毫秒）——折叠行「已工作 N 秒」
     * 按锚点换算，切会话/切后台后回到本消息时从真实已过时长继续。仅流式中的智能体消息非空。
     */
    val runStartedAtElapsed: Long? = null,
    /** 消息数据库 id（0 = 尚未持久化，如正在流式生成的消息）。 */
    val dbId: Long = 0,
    /** 版本号：同一用户提问下的第 N 版 AI 回复。 */
    val version: Int = 1,
    /** 该组最新版本号（>1 时 UI 显示版本切换标识）。 */
    val latestVersion: Int = 1,
    // ===== 37 轮：Agent 试点 =====
    /** Agent 工具调用记录（含执行结果；流式中实时更新，结束后随消息持久化）。 */
    val toolCalls: List<com.bamboomosaic.llmchat.core.domain.ToolCallInfo> = emptyList(),
    /** Agent 运行说明（迭代上限 / Token 预算 / 手动停止）。 */
    val agentNote: String? = null,
    /** Agent 当前轮次（仅流式中 >0，显示「第 N 轮」）。 */
    val agentRound: Int = 0,
    /**
     * 41 轮：智能体步骤时间线（按轮交错：思考→工具→汇报）。非空 = 走时间线渲染，
     * Tool 步详情运行时从 [toolCalls] 按 callId 回查；空 = 旧消息，走旧平铺渲染。
     */
    val steps: List<AgentStep> = emptyList(),
)

/** 53 轮：智能体运行状态栏的圆点状态（运行中绿 / 失败红 / 历史摘要灰）。 */
enum class StatusBarDot { RUNNING, ERROR, IDLE }

/** 55 轮：单文件变更统计（状态栏文件面板逐行渲染用）。 */
data class FileChangeStat(
    val path: String,      // 工作区相对路径
    val added: Int,        // 累计新增行数（delete_file 记 0）
    val removed: Int,      // 累计移除行数
)

/** 55 轮：文件类工具名全集（附件卡片的渲染门禁与派生口径同源）；56 轮加 svg_to_png（PNG 产物附件/文件面板追踪）。 */
internal val AgentFileToolNames = setOf("create_file", "write_file", "edit_file", "delete_file", "svg_to_png")

/**
 * 55 轮修复：行数统计统一口径——`content.lines()` 对以 \n 结尾的内容会多计 1 个空行
 * （"a\nb\n".lines() = ["a", "b", ""]），先剥掉尾部换行再数；空串按 0 行。
 * 只影响计数显示（状态栏/文件面板），不影响 edit_file 工具层的 old_text 匹配逻辑。
 * 协调器 settleToolResult 与本文件两处派生同用此函数（同包直用，三方口径一致）。
 */
internal fun countContentLines(content: String): Int =
    if (content.isEmpty()) 0 else content.trimEnd('\n', '\r').lines().size

/**
 * 55 轮：从一次消息的 toolCalls 派生文件变更统计（文件级函数，状态栏重建与消息附件共用）。
 * 口径与协调器 settleToolResult 完全一致：success=true 才结算；create_file/write_file 记 +行、
 * edit_file 记 ±行（old_text/new_text 与工具层同口径绝不 trim：行数按原文结算含缩进换行）、
 * delete_file 记文件（行数 0）；去重按 path，顺序 = 首次触及顺序（LinkedHashMap 保序），
 * 汇总值（filesChanged/linesAdded/linesRemoved）直接由结果派生，两边同源天然一致。
 * 55 轮：消息附件不落库，渲染期从 toolCalls 派生（零持久化改动，历史消息自然回显）。
 * 55 轮修复：行数改用 [countContentLines]（结尾换行不再多计 1 空行）。
 */
private fun deriveFileChanges(toolCalls: List<com.bamboomosaic.llmchat.core.domain.ToolCallInfo>): List<FileChangeStat> {
    val fileStats = LinkedHashMap<String, IntArray>()
    for (call in toolCalls) {
        if (call.success != true) continue
        val args = runCatching { org.json.JSONObject(call.argumentsJson) }.getOrNull() ?: continue
        when (call.name) {
            "create_file", "write_file" -> {
                val content = args.optString("content")
                val prev = fileStats[args.optString("path")] ?: IntArray(2)
                prev[0] += countContentLines(content)
                fileStats[args.optString("path")] = prev
            }
            "edit_file" -> {
                // old_text/new_text 与工具层同口径绝不 trim：行数按原文结算（含缩进换行）
                val newText = args.optString("new_text")
                val oldText = args.optString("old_text")
                val prev = fileStats[args.optString("path")] ?: IntArray(2)
                prev[0] += countContentLines(newText)
                prev[1] += countContentLines(oldText)
                fileStats[args.optString("path")] = prev
            }
            "delete_file" -> fileStats.putIfAbsent(args.optString("path"), IntArray(2))
            // 56 轮：svg_to_png 的 PNG 产物登记（二进制不记行数）
            "svg_to_png" -> {
                val svgPath = args.optString("svg_path")
                val pngPath = args.optString("png_path").takeIf { it.isNotBlank() }
                    ?: svgPath.substringBeforeLast('.') + ".png"
                fileStats.putIfAbsent(pngPath, IntArray(2))
            }
        }
    }
    return fileStats.map { FileChangeStat(it.key, it.value[0], it.value[1]) }
}

/**
 * 55 轮：消息附件的工作区相对路径列表（去重保序，按首次触及顺序）——
 * 附件不落库，渲染期从 toolCalls 派生（零持久化改动，历史消息自然回显）。
 * 55 轮修复：按 toolCalls 顺序跟踪每个 path 的最后一次文件操作——create/write/edit
 * 置 keep、delete 置 delete，最终只输出 keep 的 path（LinkedHashMap put 覆盖 value
 * 不改位次，保序按首次登记自然成立）。delete_file 成功后文件已不存在，附件卡点开
 * 必报「文件不存在」，不再出现在附件里；失败调用不结算（与 deriveFileChanges 门禁
 * 同口径：失败的 delete 无副作用，文件仍在，原 keep 维持）。[deriveFileChanges]
 * 保持 private（文件面板仍需含 delete 登记行），本函数是给 ChatScreen 的唯一出口。
 */
internal fun deriveAttachmentPaths(toolCalls: List<com.bamboomosaic.llmchat.core.domain.ToolCallInfo>): List<String> {
    val lastOp = LinkedHashMap<String, Boolean>() // path -> true=keep / false=deleted
    for (call in toolCalls) {
        if (call.success != true) continue
        val args = runCatching { org.json.JSONObject(call.argumentsJson) }.getOrNull() ?: continue
        when (call.name) {
            "create_file", "write_file", "edit_file" -> lastOp[args.optString("path")] = true
            "delete_file" -> lastOp[args.optString("path")] = false
            // 56 轮：svg_to_png 的 PNG 产物视为产出文件
            "svg_to_png" -> {
                val svgPath = args.optString("svg_path")
                val pngPath = args.optString("png_path").takeIf { it.isNotBlank() }
                    ?: svgPath.substringBeforeLast('.') + ".png"
                lastOp[pngPath] = true
            }
        }
    }
    return lastOp.filterValues { it }.keys.toList()
}

/**
 * 53 轮：智能体运行状态栏数据（ZCode 风格 chips）。
 * 来源优先级：运行中 live 快照 → 会话内结束摘要（lastFinalBar）→ 历史消息重建。
 *
 * @property dot 状态圆点颜色语义
 * @property planDone 计划中已完成（DONE）任务数
 * @property planTotal 计划任务总数（0 = 本轮未创建任务计划）
 * @property filesChanged 变更文件数（去重；0 = 无文件操作）
 * @property linesAdded 累计新增行数
 * @property linesRemoved 累计移除行数
 * @property fileChanges 逐文件变更统计（chip② 点击展开的文件面板渲染用，顺序 = 首次触及顺序）
 * @property waitingAnswer 是否正挂起等待用户回答 ask_user 提问
 */
data class AgentStatusBarData(
    val dot: StatusBarDot,
    val planDone: Int,
    val planTotal: Int,
    /** 53 轮：任务计划逐项清单（状态栏点击展开的大悬浮面板渲染用）。 */
    val planTasks: List<com.bamboomosaic.llmchat.core.domain.PlanTask> = emptyList(),
    val filesChanged: Int,
    val linesAdded: Int,
    val linesRemoved: Int,
    /** 55 轮：逐文件变更统计（文件面板渲染用，与 filesChanged 去重口径同源）。 */
    val fileChanges: List<FileChangeStat> = emptyList(),
    val waitingAnswer: Boolean,
) {
    /**
     * 是否存在任一可见 chip（IDLE 且无计划/无文件变更/无等待时不渲染任何 chip，
     * ChatScreen 的 AnimatedVisibility 据此整体隐藏，普通对话绝不出现空状态栏）。
     */
    val hasVisibleChip: Boolean
        get() = dot != StatusBarDot.IDLE || planTotal > 0 || filesChanged > 0 || waitingAnswer
}

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class ChatViewModel @Inject constructor(
    private val chatRepository: ChatRepository,
    private val contextWindowRepository: ContextWindowRepository,
    private val settingsRepository: SettingsRepository,
    private val contextReminderProvider: com.bamboomosaic.llmchat.core.domain.ContextReminderProvider,
    private val conversationRepository: ConversationRepository,
    private val tokenUsageRepository: TokenUsageRepository,
    private val configRepository: ConfigRepository,
    @ApplicationContext private val appContext: Context,
    private val ttsClient: com.bamboomosaic.llmchat.core.network.DeepSeekTtsClient,
    private val qwenTtsClient: com.bamboomosaic.llmchat.core.network.QwenTtsClient,
    private val glmTtsClient: com.bamboomosaic.llmchat.core.network.GlmTtsClient,
    private val backupManager: com.bamboomosaic.llmchat.core.data.backup.BackupManager,
    // 44 轮：后台 Agent 运行协调器（支持切会话/后台前台服务保活/多会话并发）
    private val agentCoordinator: AgentRunCoordinator,
    // 45 轮：定时智能体任务调度器（一次性 WorkManager 任务）
    private val agentScheduleManager: AgentScheduleManager,
    // 58 轮：有头浏览器控制器（应用级单例；agent browser_read 桥 + 附件试运行载体）
    private val headedBrowserController: HeadedBrowserController,
    // 62 轮：本地 LLM 引擎（Lazy 注入——ABI 不支持时永不初始化 native 库）+ 模型仓库
    private val localLlmEngine: dagger.Lazy<com.bamboomosaic.llmchat.core.domain.LocalLlmEngine>,
    private val localModelStore: com.bamboomosaic.llmchat.core.localllm.LocalModelStore,
) : ViewModel() {

    /** 新建对话的初始标题（发送首条消息后被占位标题逻辑替换）。 */
    private suspend fun newConversationTitle() = "新对话"

    private val _currentConversationId = MutableStateFlow(UUID.randomUUID().toString())
    val currentConversationId: StateFlow<String> = _currentConversationId.asStateFlow()

    /** 已保存的全部 API 配置。 */
    val apiConfigs: StateFlow<List<ApiConfig>> = configRepository
        .observeConfigs()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    /** 当前选中的配置（聊天页左下角按钮显示其模型名）。 */
    val currentConfig: StateFlow<ApiConfig?> = configRepository
        .observeCurrentConfig()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    /** 是否首次启动（欢迎弹窗）。 */
    val isFirstLaunch: StateFlow<Boolean> = settingsRepository
        .observeFirstLaunch()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), true)

    fun setFirstLaunchDone() {
        viewModelScope.launch { settingsRepository.setFirstLaunchDone() }
    }

    val conversations: StateFlow<List<Conversation>> = conversationRepository
        .observeConversations()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    /** 已归档会话，供设置里的「恢复对话」使用。 */
    val archivedConversations: StateFlow<List<Conversation>> = conversationRepository
        .observeArchivedConversations()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    /** 当前对话标题（与侧边栏联动）。 */
    val currentTitle: StateFlow<String> = combine(
        conversations,
        _currentConversationId,
    ) { list, id ->
        list.firstOrNull { it.id == id }?.title.orEmpty()
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), "")

    /** 当前会话 token 明细。 */
    val sessionTotals: StateFlow<TokenTotals> = _currentConversationId
        .flatMapLatest { tokenUsageRepository.observeSessionTotals(it) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), TokenTotals())

    /** 全应用 token 明细。 */
    val globalTotals: StateFlow<TokenTotals> = tokenUsageRepository
        .observeGlobalTotals()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), TokenTotals())

    /** Token 统计图表周期（天数）：1 或 7。 */
    private val _tokenStatsDays = MutableStateFlow(7)
    val tokenStatsDays: StateFlow<Int> = _tokenStatsDays.asStateFlow()

    fun setTokenStatsDays(days: Int) {
        _tokenStatsDays.value = days
    }

    /** 按当前周期聚合的每日 token 消耗（供近 7 天柱状图）。 */
    val dailyTokenStats: StateFlow<List<DailyTokenStats>> = _tokenStatsDays
        .flatMapLatest { days ->
            val cal = java.util.Calendar.getInstance()
            cal.set(java.util.Calendar.HOUR_OF_DAY, 0)
            cal.set(java.util.Calendar.MINUTE, 0)
            cal.set(java.util.Calendar.SECOND, 0)
            cal.set(java.util.Calendar.MILLISECOND, 0)
            cal.add(java.util.Calendar.DAY_OF_MONTH, -(days - 1))
            tokenUsageRepository.observeDailyTotals(cal.timeInMillis)
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    /** 今天的 3 小时分段 token 消耗（供近 1 天柱状图）。35 轮修正：since 计算移进
     *  flatMapLatest（随订阅重算）——原先属性初始化时冻结，跨午夜驻留后仍从昨天
     *  00:00 过滤，昨日时段混入今日图表。 */
    val hourlyTokenStats: StateFlow<List<HourlyTokenStats>> = _tokenStatsDays
        .flatMapLatest {
            val cal = java.util.Calendar.getInstance()
            cal.set(java.util.Calendar.HOUR_OF_DAY, 0)
            cal.set(java.util.Calendar.MINUTE, 0)
            cal.set(java.util.Calendar.SECOND, 0)
            cal.set(java.util.Calendar.MILLISECOND, 0)
            tokenUsageRepository.observeHourlyTotals(cal.timeInMillis)
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    /** 临时会话的内存模式配置（未转正前不入库）。声明必须在 init 之前，避免初始化顺序 NPE。 */
    private val _draftModeId = MutableStateFlow(ModeConfig.CHAT)
    private val _draftUserPrompt = MutableStateFlow<String?>(null)

    private val _messages = MutableStateFlow<List<UiMessage>>(emptyList())
    val messages: StateFlow<List<UiMessage>> = _messages.asStateFlow()

    // 48 轮 BUG-1 修复：发送 / 重新生成 / 编辑重发后滚底信号（tick 递增 → ChatScreen 强制滚到
    // 最新回合）。此前只靠 nearBottom 跟随，用户停在顶部/中部时 userScrolledUp 锁死自动滚动。
    private val _scrollToBottomTick = MutableStateFlow(0)
    val scrollToBottomTick: StateFlow<Int> = _scrollToBottomTick.asStateFlow()

    private val _error = MutableStateFlow<ApiError?>(null)
    val error: StateFlow<ApiError?> = _error.asStateFlow()

    val settings: StateFlow<AppSettings> = settingsRepository
        .observeSettings()
        .stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5000),
            AppSettings(
                systemPrompt = AppSettings.defaultSystemPrompt(AppLanguage.SIMPLIFIED_CHINESE),
                model = AppSettings.DEFAULT_MODEL,
                baseUrl = AppSettings.DEFAULT_BASE_URL,
                apiKey = AppSettings.DEFAULT_API_KEY,
            ),
        )

    private var streamJob: Job? = null

    /** 普通聊天流是否正在生成（仅 streamJob 读写；Agent 分支由 agentCoordinator.activeRuns 驱动）。 */
    private val _streamGenerating = MutableStateFlow(false)

    /** 当前会话是否正在生成（控制发送按钮变「停止」；按当前会话隔离，切到其他会话不锁输入）。 */
    val isGenerating: StateFlow<Boolean> = combine(
        _streamGenerating,
        agentCoordinator.activeRuns,
        _currentConversationId,
    ) { streamGen, runs, curId ->
        streamGen || runs.containsKey(curId)
    }.stateIn(viewModelScope, SharingStarted.Eagerly, false)

    /** 44 轮：正在后台运行 Agent 的会话 id 集合（侧边栏圆点指示 + 通知权限请求触发）。 */
    val runningAgentConversationIds: StateFlow<Set<String>> = agentCoordinator.activeRuns
        .map { it.keys }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptySet())

    // ===== 45 轮：ask_user 提问端到端 + 定时任务接线 =====

    /**
     * 45 轮：当前会话待回答的提问（供聊天页渲染提问卡片；null = 无）。
     * combine 已保证只显示当前会话的提问——切到其他会话自动隐藏。
     */
    val pendingAgentQuestion: StateFlow<PendingUserQuestion?> =
        combine(agentCoordinator.activeRuns, _currentConversationId) { runs, curId ->
            runs[curId]?.pendingQuestion
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    // ===== 53 轮：智能体运行状态栏 =====

    /**
     * 53 轮：会话内结束摘要（completion 事件填入；普通 map 即可——VM 内存级缓存，
     * 冷启动后由历史重建兜底）。combine 里 live 快照优先读取，天然「只填不覆盖 RUNNING」。
     */
    private val lastFinalBar = mutableMapOf<String, AgentStatusBarData>()

    /**
     * 53 轮：当前会话的智能体运行状态栏数据（null = 无可展示内容）。
     * 取值优先级：运行中 live 快照（绿点，等待回答单独标志）→ 本会话最近一次结束摘要
     * （红/灰点）→ 从最后一条 assistant 消息的 AgentStep.Plan + toolCalls 历史重建（灰点，
     * 文件/行数与协调器 settleToolResult 同口径从工具参数重算）。
     * _messages 参与 combine 会随消息更新重算——状态栏数据为轻量纯计算，可接受；
     * StateFlow 按 data class 相等去重，无内容变化时不会向 UI 多发。
     */
    val agentStatusBar: StateFlow<AgentStatusBarData?> = combine(
        agentCoordinator.activeRuns,
        _currentConversationId,
        _messages,
    ) { runs, curId, msgs ->
        runs[curId]?.let { live ->
            AgentStatusBarData(
                dot = StatusBarDot.RUNNING,
                planDone = live.planTasks.count { it.status == PlanTaskStatus.DONE },
                planTotal = live.planTasks.size,
                planTasks = live.planTasks,
                filesChanged = live.filesChanged,
                linesAdded = live.linesAdded,
                linesRemoved = live.linesRemoved,
                fileChanges = live.fileChanges,
                waitingAnswer = live.pendingQuestion != null,
            )
        } ?: lastFinalBar[curId] ?: rebuildStatusBarFromMessages(msgs)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    /**
     * 53 轮：从消息列表最后一条 assistant 消息重建状态栏摘要（切回历史会话/冷启动兜底）。
     * 计划取 AgentStep.Plan 快照；文件变更/增删行数从 toolCalls 的文件工具参数重算，
     * 口径与协调器 settleToolResult 完全一致（success=true 才结算、行数 countContentLines、
     * 结尾换行不多计、空串按 0、edit_file 绝不 trim、filesChanged = 去重文件数）。
     * 55 轮：逐文件统计提取为文件级 [deriveFileChanges]（与消息附件共用同一派生口径），
     * 汇总值由结果直接派生（与协调器同源同口径），并随 [AgentStatusBarData.fileChanges]
     * 供文件面板渲染。
     * 无可展示内容时返回 null（普通对话历史绝不出状态栏）。
     */
    private fun rebuildStatusBarFromMessages(msgs: List<UiMessage>): AgentStatusBarData? {
        val last = msgs.lastOrNull { it.role == MessageRole.ASSISTANT } ?: return null
        val plan = last.steps.filterIsInstance<AgentStep.Plan>().lastOrNull()?.tasks.orEmpty()
        val fileChanges = deriveFileChanges(last.toolCalls)
        val data = AgentStatusBarData(
            dot = StatusBarDot.IDLE,
            planDone = plan.count { it.status == PlanTaskStatus.DONE },
            planTotal = plan.size,
            planTasks = plan,
            filesChanged = fileChanges.size,
            linesAdded = fileChanges.sumOf { it.added },
            linesRemoved = fileChanges.sumOf { it.removed },
            fileChanges = fileChanges,
            waitingAnswer = false,
        )
        return data.takeIf { it.hasVisibleChip }
    }

    /** 45 轮：用户回答提问（提交后 Agent 自动继续）。 */
    fun answerAgentQuestion(questionId: Long, answer: String) {
        agentCoordinator.answerQuestion(_currentConversationId.value, questionId, answer)
    }

    /**
     * 45 轮：排定一次性定时智能体任务（ModeEditorDialog 定时任务弹窗用）。
     * 成功经 backupEvent 回执格式化时间；失败回执失败提示。
     */
    fun scheduleAgentTask(
        prompt: String,
        triggerAtMillis: Long,
        formatTime: (Long) -> String = {
            java.text.SimpleDateFormat("MM-dd HH:mm", java.util.Locale.getDefault()).format(java.util.Date(it))
        },
    ) {
        val formatted = agentScheduleManager.scheduleOneShot(prompt, triggerAtMillis)
        val s = com.bamboomosaic.llmchat.feature.chat.i18n.stringsFor(settings.value.language)
        if (formatted != null) {
            _backupEvent.value = s.scheduleTaskDone(formatted)
        } else {
            _backupEvent.value = s.scheduleTaskFailed + "WorkManager enqueue 失败"
        }
    }

    // ===== 37 轮：智能体模式 =====

    /** 44 轮：正在做启动前异步准备的会话 id 集合（防极短时间窗内重复提交）。 */
    private val launchingAgentIds = mutableSetOf<String>()

    /** 44 轮：已收到 completion 但 coordinator.finally 尚未从 activeRuns 移除的会话 id（防竞态回挂幽灵流式气泡）。 */
    private val awaitingRemovalIds = mutableSetOf<String>()

    /** 44 轮：正在切换并从 DB 加载历史的会话 id（防止加载期间 activeRuns/completions 错写旧会话消息列表）。 */
    private var loadingConversationId: String? = null

    /** 将后台运行器快照转为流式助手气泡（切回会话 / 冷启动恢复挂回用）。 */
    private fun LiveAgentRun.toStreamingUiMessage(): UiMessage = UiMessage(
        role = MessageRole.ASSISTANT,
        text = text,
        isStreaming = true,
        reasoning = reasoning,
        toolCalls = toolCalls,
        agentNote = agentNote,
        agentRound = round,
        steps = steps,
        runStartedAtElapsed = startedAtElapsedMillis,
    )

    /**
     * 智能体模式入口：模式弹窗「智能体」标签创建 modeId=agent 的会话，
     * 输入栏据此切换布局；不再有独立的会话内开关（37 轮起）。
     */

    // ===== 37 轮：智能体工作区 =====
    // ===== 40 轮：工作区存储位置可设置（private = 应用私有 / public = 设备存储根 /workspace）=====

    /** 应用私有工作区根（默认档）：filesDir/workspaces。 */
    private fun privateWorkspacesRoot() = java.io.File(appContext.filesDir, "workspaces")

    /** 公共工作区根：设备内部存储根目录 /storage/emulated/0/workspace（不用 Download）。 */
    private fun publicWorkspacesRoot(): java.io.File {
        @Suppress("DEPRECATION")
        val ext = android.os.Environment.getExternalStorageDirectory()
        return java.io.File(ext, "workspace")
    }

    /**
     * 解析当前生效的工作区根目录（读 workspace_location 设置）：
     * private 返回 filesDir/workspaces；public 返回 /storage/emulated/0/workspace 并确保存在。
     * 文件工具（WorkspaceFileTools）只认 AgentRunParams.workspaceRoot 注入的路径，
     * 与根目录物理位置无关——切换位置零改工具。
     */
    private suspend fun resolveWorkspacesRoot(): java.io.File {
        val location = runCatching {
            settingsRepository.observeWorkspaceLocation().first()
        }.getOrDefault("private")
        return if (location == "public") {
            val dir = publicWorkspacesRoot()
            runCatching { dir.mkdirs() } // 无权限时静默失败，后续写入按原路径由工具报错
            dir
        } else {
            privateWorkspacesRoot()
        }
    }

    /** 工作区存储位置设置流（"private" / "public"；缺省 "private"），设置 UI 用。 */
    val workspaceLocation: StateFlow<String> = settingsRepository
        .observeWorkspaceLocation()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), "private")

    /** public 档权限状态：API 30+ 看「所有文件访问」；API 24-29 看 READ_EXTERNAL_STORAGE。 */
    fun publicStorageGranted(): Boolean =
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
            android.os.Environment.isExternalStorageManager()
        } else {
            androidx.core.content.ContextCompat.checkSelfPermission(
                appContext,
                android.Manifest.permission.READ_EXTERNAL_STORAGE,
            ) == android.content.pm.PackageManager.PERMISSION_GRANTED
        }

    /**
     * 切换工作区存储位置并迁移：把旧根下所有工作区子目录整体搬到新根
     * （同名目录递归覆盖合并，搬完删源；任何失败保留源并继续其他目录）。
     * public 档未授权时拒绝切换（UI 已拦截，VM 再兜底）。
     */
    fun setWorkspaceLocationAndMigrate(location: String) {
        if (location != "private" && location != "public") return
        if (location == "public" && !publicStorageGranted()) return
        viewModelScope.launch {
            val oldRoot = resolveWorkspacesRoot()
            settingsRepository.setWorkspaceLocation(location)
            val newRoot = if (location == "public") publicWorkspacesRoot() else privateWorkspacesRoot()
            if (oldRoot.exists() && oldRoot.absolutePath != newRoot.absolutePath) {
                withContext(Dispatchers.IO) { migrateWorkspacesRoot(oldRoot, newRoot) }
            }
            refreshWorkspaceSummaries()
        }
    }

    /** 迁移旧根下每个工作区子目录到新根（单目录失败保留源，继续其余）。 */
    private fun migrateWorkspacesRoot(oldRoot: java.io.File, newRoot: java.io.File) {
        val dirs = oldRoot.listFiles { f -> f.isDirectory } ?: return
        runCatching { newRoot.mkdirs() }
        for (dir in dirs) {
            try {
                mergeMoveDir(dir, java.io.File(newRoot, dir.name))
                dir.deleteRecursively()
            } catch (_: Exception) {
                // 保留源目录，继续搬其他工作区
            }
        }
    }

    /** 递归合并搬移：目标目录不存在则建；同名文件用源覆盖；子目录递归（空目录也建出）。 */
    private fun mergeMoveDir(src: java.io.File, dest: java.io.File) {
        if (!dest.exists()) dest.mkdirs()
        val children = src.listFiles() ?: return
        for (child in children) {
            val target = java.io.File(dest, child.name)
            if (child.isDirectory) {
                mergeMoveDir(child, target)
            } else {
                child.copyTo(target, overwrite = true)
            }
        }
    }

    /** 现有工作区名列表（目录扫描，按名称排序；选择弹窗用）。 */
    suspend fun listWorkspaces(): List<String> =
        resolveWorkspacesRoot().listFiles { f -> f.isDirectory }
            ?.map { it.name }?.sorted().orEmpty()

    /** 创建工作区（名称去路径符、重名自动加序号），返回实际名称。 */
    suspend fun createWorkspace(rawName: String): String {
        val root = resolveWorkspacesRoot()
        val base = rawName.trim()
            .replace(Regex("[\\\\/:*?\"<>|]"), "_")
            .take(24)
            .ifBlank { "工作区" }
        var name = base
        var i = 2
        while (java.io.File(root, name).exists()) {
            name = "$base$i"
            i++
        }
        java.io.File(root, name).mkdirs()
        return name
    }

    /**
     * 输入栏显示的当前会话工作区名：智能体模式 = 会话绑定值回退全局默认；对话模式恒空串。
     * 三个流任一变化（切会话 / 改绑定 / 改全局默认）自动重算。
     * by lazy：声明位置早于 effectiveModeId，首次访问（UI 订阅）时才组装，规避初始化顺序 NPE。
     */
    val agentWorkspaceName: StateFlow<String> by lazy {
        combine(
            effectiveModeId,
            _currentConversationId.flatMapLatest { settingsRepository.observeAgentWorkspaceFor(it) },
            settingsRepository.observeAgentWorkspace(),
        ) { mode, bound, global ->
            if (mode != ModeConfig.AGENT) "" else bound?.takeIf { it.isNotBlank() } ?: global
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), "")
    }

    /**
     * 解析会话绑定的工作区（工具边界目录）：绑定 > 全局默认 > 自动创建「工作区1」，
     * 并把绑定补写回会话（首发送时落定）。确保目录存在。
     */
    private suspend fun resolveAgentWorkspace(conversationId: String): String {
        val bound = settingsRepository.observeAgentWorkspaceFor(conversationId).first()
        val global = settingsRepository.observeAgentWorkspace().first()
        val name = bound?.takeIf { it.isNotBlank() }
            ?: global.takeIf { it.isNotBlank() }
            ?: createWorkspace("工作区1").also { settingsRepository.setAgentWorkspace(it) }
        if (bound != name) settingsRepository.setAgentWorkspaceFor(conversationId, name)
        java.io.File(resolveWorkspacesRoot(), name).mkdirs()
        return name
    }

    /**
     * 55 轮：解析智能体附件的工作区文件（只读，零副作用——历史消息回显绝不触发
     * 建目录/补写绑定，故不走 [resolveAgentWorkspace]）。工作区名口径同源：
     * 会话绑定 > 全局默认 > 根下第一个工作区；相对路径校验与
     * [WorkspaceFileManager.readFilePreview] 同款（拒绝绝对路径 / NUL / 盘符冒号 /
     * `..` 段穿越），再经 canonicalFile 归一并确认仍落在工作区目录内。
     * 工作区永远是真实文件目录（private=filesDir/workspaces，public=/storage 根下
     * workspace，均非 SAF DocumentFile），故三个操作（看图/看码/外部打开）都可用真实 File。
     * 返回 null = 工作区不存在 / 路径非法 / 文件已删除（调用方按「文件不存在」提示）。
     */
    suspend fun resolveAgentAttachmentFile(relativePath: String): java.io.File? = withContext(Dispatchers.IO) {
        val root = resolveWorkspacesRoot()
        val conversationId = _currentConversationId.value
        val bound = settingsRepository.observeAgentWorkspaceFor(conversationId).first()
        val global = settingsRepository.observeAgentWorkspace().first()
        val name = bound?.takeIf { it.isNotBlank() }
            ?: global.takeIf { it.isNotBlank() }
            ?: root.listFiles { f -> f.isDirectory }?.map { it.name }?.sorted()?.firstOrNull()
            ?: return@withContext null
        val dir = WorkspaceFileManager.resolveWorkspaceDir(root, name) ?: return@withContext null
        if (!dir.isDirectory) return@withContext null
        if (relativePath.isBlank()) return@withContext null
        val normalized = relativePath.replace('\\', '/')
        if (normalized.startsWith("/") ||
            normalized.contains('\u0000') ||
            normalized.contains(':') ||
            normalized.split('/').any { it == ".." }
        ) {
            return@withContext null
        }
        val base = dir.canonicalFile
        val file = runCatching { java.io.File(base, normalized).canonicalFile }.getOrNull()
            ?: return@withContext null
        if (!file.path.startsWith(base.path + java.io.File.separator)) return@withContext null
        if (!file.exists() || !file.isFile) return@withContext null
        file
    }

    // ===== 58 轮：有头浏览器（状态栏浏览器 chip + 全屏浮层 + 附件试运行）=====

    /** 有头浏览器 UI 状态（chip 活跃数 = sessionActive，浮层显隐 = visible）。 */
    val headedBrowserState: StateFlow<HeadedBrowserUiState> = headedBrowserController.state

    /** 状态栏浏览器 chip 点击：展示浮层（会话不存在则等首次装载；存在则保留当前页）。 */
    fun showHeadedBrowser() = headedBrowserController.show()

    /** 浮层「收回」：Dialog 消失，WebView 会话保留（chip 仍计 1）。 */
    fun hideHeadedBrowser() = headedBrowserController.hide()

    /** 浮层「✕」：彻底销毁 WebView 与会话状态。 */
    fun closeHeadedBrowser() = headedBrowserController.close()

    /**
     * 58 轮：取有头浏览器 WebView——**仅供 HeadedBrowserDialog 的 AndroidView factory
     * 在组合期（主线程）调用**，转发控制器同名单线程方法；其余路径禁止直接触碰 WebView。
     */
    fun acquireHeadedBrowserWebView(): android.webkit.WebView = headedBrowserController.acquireWebView()

    /**
     * 58 轮：附件「在浏览器中打开」（试运行）——解析工作区文件 → 读文本 →
     * LoadHtml 装载到有头浏览器并自动弹出浮层。SVG 无 HTML 壳直接按 text/html
     * 装载渲染不出，统一包一层最小 HTML 壳内联展示；html/htm 原样装载。
     * 上限 1MB（同 BrowserTool MAX_HTML_BYTES 口径，超大文件拖垮渲染进程）。
     * 返回 null = 成功；非 null = 已本地化的错误文案（调用方 Toast）。
     */
    suspend fun openAttachmentInHeadedBrowser(relativePath: String): String? {
        val strings = com.bamboomosaic.llmchat.feature.chat.i18n.stringsFor(settings.value.language)
        val file = resolveAgentAttachmentFile(relativePath)
            ?: return strings.agentAttachmentNotFound
        if (file.length() > HEADED_BROWSER_MAX_HTML_BYTES) {
            return strings.browserFileTooLarge
        }
        val raw = withContext(Dispatchers.IO) {
            runCatching { file.readText(Charsets.UTF_8) }.getOrNull()
        } ?: return strings.browserLoadFailed
        val ext = relativePath.substringAfterLast('/', "").substringAfterLast('.', "").lowercase()
        val html = if (ext == "svg") {
            // SVG 包最小 HTML 壳内联（SVG 文档按 text/html 装载不渲染；HTML5 内联 svg 无需 xmlns 也能画）
            buildString {
                append("<!DOCTYPE html><html><head><meta name=\"viewport\" content=\"width=device-width,initial-scale=1\">")
                append("<style>html,body{margin:0;padding:0;background:#fff}svg{max-width:100%;height:auto}</style></head><body>")
                append(raw)
                append("</body></html>")
            }
        } else {
            raw
        }
        val result = headedBrowserController.operate(
            // 59 轮：base = 源文件 file:// URL——html 相对引用的 css/js/图片与 svg 内引用的
            // 图片按其所在目录解析到工作区真实文件（此前 about:blank 只能渲染单文件内联）
            com.bamboomosaic.llmchat.core.agent.HeadedBrowserOp.LoadHtml(
                html = html,
                waitMs = 600,
                baseUrl = com.bamboomosaic.llmchat.core.agent.localFileUrl(file),
            ),
        )
        if (!result.success) return strings.browserLoadFailed
        // 61 轮：附件预览是用户显式点击——无视自动弹出开关，直接调出浮层
        headedBrowserController.show()
        return null
    }

    /** 工作区选择弹窗：选中即绑定当前会话并设为全局默认。 */
    fun selectWorkspace(name: String) {
        viewModelScope.launch {
            settingsRepository.setAgentWorkspace(name)
            settingsRepository.setAgentWorkspaceFor(_currentConversationId.value, name)
            refreshWorkspaceSelection()
        }
    }

    /** 新建工作区并选中（自动命名）。 */
    fun createAndSelectWorkspace(rawName: String) {
        viewModelScope.launch {
            val name = createWorkspace(rawName)
            settingsRepository.setAgentWorkspace(name)
            settingsRepository.setAgentWorkspaceFor(_currentConversationId.value, name)
            refreshWorkspaceSelection()
        }
    }

    // ===== 47 轮：智能体模式（DIY 模式）选择 =====

    /**
     * 当前会话生效的智能体模式 id：会话绑定 > 全局默认 > standard。
     * 模式弹窗选择器用；绑定变化 / 改全局 / 切会话自动重算（口径同 agentWorkspaceName）。
     * 47 轮修正：引用的自定义模式被删除时回退 standard（e2e 实测曾显示裸 user:<uuid>）。
     */
    val agentMode: StateFlow<String> = combine(
        _currentConversationId.flatMapLatest { settingsRepository.observeAgentModeFor(it) },
        settingsRepository.observeAgentMode(),
        settingsRepository.observeUserAgentModes(),
    ) { bound, global, userModes ->
        val resolved = bound?.takeIf { it.isNotBlank() } ?: global.ifBlank { "standard" }
        if (com.bamboomosaic.llmchat.core.agent.skill.AgentModes.isBuiltIn(resolved) ||
            userModes.any { "user:${it.id}" == resolved }
        ) {
            resolved
        } else {
            "standard"
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), "standard")

    /** 用户自定义智能体模式列表（智能体设置页「模式管理」/ 模式弹窗选择器用）。 */
    val userAgentModes: StateFlow<List<com.bamboomosaic.llmchat.core.domain.UserAgentMode>> =
        settingsRepository.observeUserAgentModes()
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    /**
     * 56 轮修复：内置模式思考预设的用户覆盖表（modeId → presetId；无覆盖的 id 不在 map 里）。
     * 模式弹窗思考预设下拉的当前值数据源（内置模式 = 覆盖优先，无覆盖回退内置默认）。
     */
    val modeThinkingPresetOverrides: StateFlow<Map<String, String>> =
        settingsRepository.observeModeThinkingPresetOverrides()
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyMap())

    /** 选择智能体模式：绑定当前会话 + 设为全局默认（照抄 selectWorkspace 双写口径）。 */
    fun setAgentMode(modeId: String) {
        viewModelScope.launch {
            settingsRepository.setAgentMode(modeId)
            settingsRepository.setAgentModeFor(_currentConversationId.value, modeId)
        }
    }

    // ===== 56 轮：模式思考预设（用户自定义模式写 UserAgentMode.thinkingPreset 本体；注入由 core AgentModes 完成）=====

    /**
     * 56 轮：设置智能体模式的思考预设（"" = 跟随默认不注入）。模式弹窗智能体面板
     * 「思考预设」选择即时落库。
     * 56 轮修复：内置模式也可选——按 AgentModes.isBuiltIn 路由分流：
     * - 内置 id → 写覆盖存储 setModeThinkingPresetOverride（空串 = 清除覆盖回退内置默认）；
     * - 用户自定义模式 → 照旧写 UserAgentMode.thinkingPreset 本体（整表覆写口径），
     *   列表中找不到该 id 静默返回。
     * modeId 兼容裸 UUID 与 "user:<uuid>" 两种形式（内置 id 直接精确匹配）。
     */
    fun setUserModePreset(modeId: String, presetId: String) {
        viewModelScope.launch {
            if (com.bamboomosaic.llmchat.core.agent.skill.AgentModes.isBuiltIn(modeId)) {
                settingsRepository.setModeThinkingPresetOverride(modeId, presetId)
                return@launch
            }
            val modes = settingsRepository.observeUserAgentModes().first()
            val target = modes.firstOrNull { it.id == modeId || "user:${it.id}" == modeId }
                ?: return@launch
            settingsRepository.setUserAgentModes(
                modes.map { if (it.id == target.id) it.copy(thinkingPreset = presetId) else it },
            )
        }
    }

    /** 删除一个用户自定义模式（智能体设置页「模式管理」删除按钮）；同时清理指向它的默认/会话绑定。 */
    fun deleteUserAgentMode(id: String) {
        viewModelScope.launch {
            val modes = settingsRepository.observeUserAgentModes().first().filterNot { it.id == id }
            settingsRepository.setUserAgentModes(modes)
            val victim = "user:$id"
            if (settingsRepository.observeAgentMode().first() == victim) {
                settingsRepository.setAgentMode("standard")
            }
            conversations.value.forEach { conversation ->
                if (settingsRepository.observeAgentModeFor(conversation.id).first() == victim) {
                    settingsRepository.setAgentModeFor(conversation.id, "")
                }
            }
        }
    }

    /** 一次性解析智能体模式 id（Agent 发送时取值：会话绑定 > 全局默认 > standard；失效引用回退 standard）。 */
    private suspend fun resolveAgentModeId(conversationId: String): String {
        val bound = runCatching { settingsRepository.observeAgentModeFor(conversationId).first() }.getOrNull()
        val global = runCatching { settingsRepository.observeAgentMode().first() }.getOrNull().orEmpty()
        val resolved = bound?.takeIf { it.isNotBlank() } ?: global.ifBlank { "standard" }
        if (com.bamboomosaic.llmchat.core.agent.skill.AgentModes.isBuiltIn(resolved)) return resolved
        val userModes = runCatching { settingsRepository.observeUserAgentModes().first() }.getOrDefault(emptyList())
        return if (userModes.any { "user:${it.id}" == resolved }) resolved else "standard"
    }

    /**
     * 模式弹窗/选择弹窗的工作区 UI 快照（列表 + 当前选中）。
     * 独立于 agentWorkspaceName——草稿会话还是对话模式时弹窗也要能看到实时选中值。
     */
    data class WorkspaceSelection(val workspaces: List<String>, val selected: String?)

    private val _workspaceSelection = MutableStateFlow(WorkspaceSelection(emptyList(), null))
    val workspaceSelection: StateFlow<WorkspaceSelection> = _workspaceSelection.asStateFlow()

    /** 打开弹窗前调用：扫描工作区目录 + 读全局默认选中。 */
    fun refreshWorkspaceSelection() {
        viewModelScope.launch {
            val list = listWorkspaces()
            val current = settingsRepository.observeAgentWorkspace().first().takeIf { it.isNotBlank() }
            _workspaceSelection.value = WorkspaceSelection(list, current)
        }
    }

    // ===== 工作区管理（预览 / 克隆 / 删除 / 按名导出 / zip 导入）=====

    private val _workspaceSummaries = MutableStateFlow<List<WorkspaceSummary>>(emptyList())
    val workspaceSummaries: StateFlow<List<WorkspaceSummary>> = _workspaceSummaries.asStateFlow()

    /** 统一扫描工作区摘要并同步刷新 selection，供列表页及变更操作后复用。 */
    private suspend fun refreshWorkspacesNow() {
        val summaries = withContext(Dispatchers.IO) {
            WorkspaceFileManager.listSummaries(resolveWorkspacesRoot())
        }
        val current = settingsRepository.observeAgentWorkspace().first().takeIf { it.isNotBlank() }
        _workspaceSummaries.value = summaries
        _workspaceSelection.value = WorkspaceSelection(summaries.map { it.name }, current)
    }

    /** 刷新工作区摘要列表，并顺带同步当前工作区选择快照。 */
    fun refreshWorkspaceSummaries() {
        viewModelScope.launch {
            val summaries = withContext(Dispatchers.IO) {
                WorkspaceFileManager.listSummaries(resolveWorkspacesRoot())
            }
            _workspaceSummaries.value = summaries
            refreshWorkspaceSelection()
        }
    }

    /** 列出指定工作区内的全部文件条目（相对路径升序）。 */
    suspend fun listWorkspaceFiles(workspaceName: String): List<WorkspaceFileEntry> =
        withContext(Dispatchers.IO) {
            WorkspaceFileManager.listFiles(resolveWorkspacesRoot(), workspaceName)
        }

    /** 读取指定工作区内单个文件的文本/二进制预览。 */
    suspend fun readWorkspaceFilePreview(
        workspaceName: String,
        relativePath: String,
    ): WorkspaceFilePreview? =
        withContext(Dispatchers.IO) {
            WorkspaceFileManager.readFilePreview(resolveWorkspacesRoot(), workspaceName, relativePath)
        }

    /** 深度克隆指定工作区，完成后刷新摘要与选择并通过 backupEvent 回执。 */
    fun cloneWorkspace(sourceName: String, targetName: String) {
        val s = com.bamboomosaic.llmchat.feature.chat.i18n.stringsFor(settings.value.language)
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    WorkspaceFileManager.cloneWorkspace(resolveWorkspacesRoot(), sourceName, targetName)
                }
            }
            refreshWorkspacesNow()
            _backupEvent.value = result.fold(
                onSuccess = { newName -> s.workspaceClonedDone(newName) },
                onFailure = { e ->
                    val prefix = when (settings.value.language) {
                        AppLanguage.TRADITIONAL_CHINESE -> "複製工作區失敗："
                        AppLanguage.ENGLISH -> "Failed to clone workspace: "
                        else -> "克隆工作区失败："
                    }
                    prefix + (e.message ?: "")
                },
            )
        }
    }

    /** 删除指定工作区；若正好是当前选中/全局默认工作区，自动回退至剩余第一个工作区（无则置空）。 */
    fun deleteWorkspace(workspaceName: String) {
        val s = com.bamboomosaic.llmchat.feature.chat.i18n.stringsFor(settings.value.language)
        viewModelScope.launch {
            val root = resolveWorkspacesRoot()
            val deleted = withContext(Dispatchers.IO) {
                WorkspaceFileManager.deleteWorkspace(root, workspaceName)
            }
            if (deleted) {
                val remaining = withContext(Dispatchers.IO) {
                    WorkspaceFileManager.listSummaries(root)
                }
                val fallback = remaining.firstOrNull()?.name.orEmpty()
                val currentGlobal = settingsRepository.observeAgentWorkspace().first()
                if (currentGlobal == workspaceName) {
                    settingsRepository.setAgentWorkspace(fallback)
                }
                val convId = _currentConversationId.value
                val currentBound = settingsRepository.observeAgentWorkspaceFor(convId).first()
                if (currentBound == workspaceName) {
                    settingsRepository.setAgentWorkspaceFor(convId, fallback.ifBlank { null })
                }
                val updatedGlobal = settingsRepository.observeAgentWorkspace().first().takeIf { it.isNotBlank() }
                _workspaceSummaries.value = remaining
                _workspaceSelection.value = WorkspaceSelection(remaining.map { it.name }, updatedGlobal)
                _backupEvent.value = s.workspaceDeletedDone(workspaceName)
            } else {
                refreshWorkspacesNow()
                _backupEvent.value = when (settings.value.language) {
                    AppLanguage.TRADITIONAL_CHINESE -> "刪除工作區失敗：$workspaceName"
                    AppLanguage.ENGLISH -> "Failed to delete workspace: $workspaceName"
                    else -> "删除工作区失败：$workspaceName"
                }
            }
        }
    }

    /** 按名称导出指定工作区为 zip 到所选 SAF URI，经 backupEvent 回执结果。 */
    fun exportNamedWorkspace(workspaceName: String, uri: android.net.Uri) {
        val s = com.bamboomosaic.llmchat.feature.chat.i18n.stringsFor(settings.value.language)
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val root = resolveWorkspacesRoot()
                    appContext.contentResolver.openOutputStream(uri)?.use { out ->
                        WorkspaceFileManager.exportWorkspaceToStream(root, workspaceName, out)
                    } ?: throw java.io.IOException(s.writeFileFailed)
                }
            }
            _backupEvent.value = result.fold(
                onSuccess = { s.workspaceExportDone },
                onFailure = { s.workspaceExportFailed + (it.message ?: "") },
            )
        }
    }

    /** 从所选 SAF zip 导入新工作区（防 Zip Slip/Zip Bomb + 智能去壳），刷新列表并经 backupEvent 回执。 */
    fun importWorkspaceZip(uri: android.net.Uri, displayNameHint: String? = null) {
        val s = com.bamboomosaic.llmchat.feature.chat.i18n.stringsFor(settings.value.language)
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val suggestedName = resolveZipSuggestedWorkspaceName(uri, displayNameHint)
                    val root = resolveWorkspacesRoot()
                    appContext.contentResolver.openInputStream(uri)?.use { input ->
                        WorkspaceFileManager.importWorkspaceFromZip(root, input, suggestedName)
                    } ?: throw java.io.IOException(s.backupImportReadFailed)
                }
            }
            refreshWorkspacesNow()
            _backupEvent.value = result.fold(
                onSuccess = { (name, count) -> s.workspaceImportDone(name, count) },
                onFailure = { e -> s.workspaceImportFailed + (e.message ?: "") },
            )
        }
    }

    /** 优先取调用方 hint，其次查 SAF DISPLAY_NAME，最后回退 URI 末段并剥离 .zip 后缀。 */
    private fun resolveZipSuggestedWorkspaceName(
        uri: android.net.Uri,
        displayNameHint: String?,
    ): String {
        val hint = displayNameHint?.trim()?.takeIf { it.isNotBlank() }
        val queried = hint ?: runCatching {
            appContext.contentResolver.query(
                uri,
                arrayOf(android.provider.OpenableColumns.DISPLAY_NAME),
                null,
                null,
                null,
            )?.use { cursor ->
                val idx = cursor.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                if (idx >= 0 && cursor.moveToFirst()) cursor.getString(idx) else null
            }
        }.getOrNull()?.trim()?.takeIf { it.isNotBlank() }
        val raw = queried ?: uri.lastPathSegment?.substringAfterLast('/')?.trim().orEmpty()
        return raw.replace(Regex("(?i)\\.zip$"), "").trim()
    }

    // ===== 39 轮：智能体内置技能（模式同工作区：会话绑定 > 全局默认 > default）=====
    // ===== 40 轮：技能多选（agent_skills 双键，值为逗号连接 id 列表）=====
    // ===== 43 轮：导入通用 Skill（SKILL.md）——内置 + 导入合并注册表 =====

    /**
     * 技能选择弹窗条目模型：内置技能 label/description 按界面语言取三语字段；
     * 导入技能直接用其单语 name/description。[deletable] = 导入技能（可删除文件）。
     */
    data class SkillEntry(
        val id: String,
        val label: String,
        val description: String,
        val deletable: Boolean,
    )

    /** 技能超级菜单的 UI 快照：内置 + 导入技能条目 + 当前多选 id 集合。 */
    data class SkillSelection(
        val all: List<SkillEntry>,
        val selectedIds: Set<String>,
    )

    private val _skillSelection = MutableStateFlow(
        SkillSelection(emptyList(), emptySet()),
    )
    val skillSelection: StateFlow<SkillSelection> = _skillSelection.asStateFlow()

    /** 打开模式弹窗技能菜单前调用：内置 + 导入合并快照 + 读当前多选集合（会话绑定 > 全局默认 > 空）。 */
    fun refreshSkillSelection() {
        viewModelScope.launch {
            // 49 轮：恢复内置 + 导入双源（内置为全新精选集）；内置条目 deletable=false，
            // 超级菜单/管理页按该标志隐藏删除（管理页 skillManageEntries 只传 deletable 条目）
            val language = settings.value.language
            val entries = BuiltInSkills.ALL.map {
                SkillEntry(it.id, it.label(language), it.description(language), deletable = false)
            } + importedSkills().map {
                SkillEntry(it.id, it.nameZhCN, it.descZhCN, deletable = true)
            }
            _skillSelection.value = SkillSelection(entries, resolveSelectedSkillIds())
        }
    }

    /**
     * 多选 id 解析：会话绑定 > 全局默认 > 空集合（异常静默回退，口径同工作区）。
     * 每次写都同时落两键，正常不会出现「会话已清空但全局仍有值」的分叉。
     */
    private suspend fun resolveSelectedSkillIds(
        conversationId: String = _currentConversationId.value,
    ): Set<String> {
        val bound = runCatching {
            settingsRepository.observeAgentSkillsFor(conversationId).first()
        }.getOrNull().orEmpty()
        val ids = bound.filter { it.isNotBlank() }.takeIf { it.isNotEmpty() }
            ?: runCatching { settingsRepository.observeAgentSkills().first() }
                .getOrNull().orEmpty()
                .filter { it.isNotBlank() }
        return ids.toSet()
    }

    /**
     * 技能写串行锁：勾选/取消/清空可能并发触发「读集合→改→写回」，Mutex 保证
     * 相邻写入不互相覆盖（清空选择 = 逐项 toggle，靠它收敛到最终空集）。
     */
    private val agentSkillWriteMutex = kotlinx.coroutines.sync.Mutex()

    /** 勾选/取消勾选一个技能：即时持久化（绑定当前会话 + 设为全局默认，与工作区同模式）。 */
    fun toggleAgentSkill(id: String, selected: Boolean) {
        viewModelScope.launch {
            agentSkillWriteMutex.withLock {
                val current = resolveSelectedSkillIds()
                val next = (if (selected) current + id else current - id).toList()
                runCatching {
                    settingsRepository.setAgentSkills(next)
                    settingsRepository.setAgentSkillsFor(_currentConversationId.value, next)
                }
            }
            refreshSkillSelection()
        }
    }

    // ===== 43 轮：导入技能存储（filesDir/skills/<id>.md，应用私有卸载即清，无需迁移）=====

    /** 导入技能目录。 */
    private fun skillsDir() = java.io.File(appContext.filesDir, "skills")

    /** 扫描导入目录逐个解析（原样保存的 SKILL.md 文本）；坏文件跳过。 */
    suspend fun importedSkills(): List<com.bamboomosaic.llmchat.core.agent.skill.AgentSkill> =
        withContext(Dispatchers.IO) {
            val dir = skillsDir()
            if (!dir.isDirectory) return@withContext emptyList()
            dir.listFiles { f -> f.isFile && f.name.endsWith(".md") }
                ?.mapNotNull { file ->
                    runCatching {
                        com.bamboomosaic.llmchat.core.agent.skill.SkillImporter.parse(
                            file.readText(),
                            fallbackName = file.name.removeSuffix(".md"),
                        )
                    }.getOrNull()
                }
                ?.sortedBy { it.id }
                .orEmpty()
        }

    /**
     * 导入技能：contentResolver 读文本 → parse → 以 `<id>.md` 原样保存（重名 id 覆盖）→
     * 刷新弹窗快照；读不到或解析失败返回 false（UI 就地 Toast）。
     * suspend：由 UI 在协程中调用并按返回值提示，磁盘 IO 在 Dispatchers.IO。
     */
    suspend fun importSkill(uri: android.net.Uri): Boolean = withContext(Dispatchers.IO) {
        val text = runCatching {
            appContext.contentResolver.openInputStream(uri)?.use { input ->
                input.readBytes().toString(Charsets.UTF_8)
            }
        }.getOrNull() ?: return@withContext false
        // 用所选文件名（去扩展名）做 fallbackName；读不到显示名时兜底「imported」
        val fallbackName = queryDisplayName(uri)
            ?.removeSuffix(".md")?.removeSuffix(".txt")
            ?.trim()?.ifBlank { null }
            ?: "imported"
        val skill = com.bamboomosaic.llmchat.core.agent.skill.SkillImporter.parse(text, fallbackName)
            ?: return@withContext false
        val saved = runCatching {
            skillsDir().mkdirs()
            java.io.File(skillsDir(), skill.id + ".md").writeText(text)
        }.isSuccess
        if (!saved) return@withContext false
        refreshSkillSelection()
        true
    }

    /** 查 SAF 所选文件的显示名（OpenableColumns.DISPLAY_NAME）；查询失败返回 null。 */
    private fun queryDisplayName(uri: android.net.Uri): String? = runCatching {
        appContext.contentResolver.query(
            uri,
            arrayOf(android.provider.OpenableColumns.DISPLAY_NAME),
            null, null, null,
        )?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        }
    }.getOrNull()

    /**
     * 删除导入技能文件（导入文件不可恢复，UI 直接删 + toast「已删除」）；
     * 多选集合里含该 id 时同步从全局默认 + 当前会话绑定列表移除，并刷新弹窗快照。
     */
    fun deleteImportedSkill(id: String) {
        viewModelScope.launch {
            // 防路径穿越：只接受纯文件名片段（无分隔符、无 ..）
            val safeId = id.isNotBlank() && !id.contains('/') && !id.contains('\\') &&
                !id.contains("..") && java.io.File(id).name == id
            if (safeId) {
                withContext(Dispatchers.IO) {
                    runCatching { java.io.File(skillsDir(), "$id.md").delete() }
                }
            }
            agentSkillWriteMutex.withLock {
                val conv = runCatching {
                    settingsRepository.observeAgentSkillsFor(_currentConversationId.value).first()
                }.getOrNull().orEmpty()
                val global = runCatching {
                    settingsRepository.observeAgentSkills().first()
                }.getOrNull().orEmpty()
                runCatching {
                    settingsRepository.setAgentSkills(global - id)
                    settingsRepository.setAgentSkillsFor(_currentConversationId.value, conv - id)
                }
            }
            refreshSkillSelection()
        }
    }

    /** 技能注册表查找：内置注册表优先，再导入目录；未知/脏 id 返回 null 由调用方跳过。 */
    private suspend fun findSkill(id: String?): com.bamboomosaic.llmchat.core.agent.skill.AgentSkill? {
        if (id.isNullOrBlank()) return null
        // 只依赖契约稳定的 BuiltInSkills.ALL（内置辅助查找函数名在并行实现中为 byId，勿硬绑定）
        return BuiltInSkills.ALL.firstOrNull { it.id == id }
            ?: importedSkills().firstOrNull { it.id == id }
    }

    // ===== 48 轮：技能 / 自定义模式导出（SAF，经 backupEvent 回执）=====

    /** 读取指定技能的 SKILL.md 原文（导出用）；id 非法或文件不存在返回 null（口径同 deleteImportedSkill）。 */
    fun skillMarkdown(id: String): String? {
        val safeId = id.isNotBlank() && !id.contains('/') && !id.contains('\\') &&
            !id.contains("..") && java.io.File(id).name == id
        if (!safeId) return null
        val file = java.io.File(skillsDir(), "$id.md")
        return if (file.isFile) runCatching { file.readText() }.getOrNull() else null
    }

    /** 按 id 查用户自定义智能体模式（模式导出用；stateIn 快照同步读，订阅在 UI 打开设置时活跃）。 */
    fun userAgentModeById(id: String): com.bamboomosaic.llmchat.core.domain.UserAgentMode? =
        userAgentModes.value.firstOrNull { it.id == id }

    /** 导出技能 SKILL.md 到所选 SAF URI；成功回执用技能显示名（从选择快照查，查不到回退 id）。 */
    fun exportSkillTo(id: String, uri: android.net.Uri) {
        val s = com.bamboomosaic.llmchat.feature.chat.i18n.stringsFor(settings.value.language)
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val markdown = skillMarkdown(id) ?: throw java.io.IOException(s.writeFileFailed)
                    appContext.contentResolver.openOutputStream(uri)?.use { out ->
                        out.write(markdown.toByteArray(Charsets.UTF_8))
                    } ?: throw java.io.IOException(s.writeFileFailed)
                }
            }
            val label = _skillSelection.value.all.firstOrNull { it.id == id }?.label ?: id
            _backupEvent.value = result.fold(
                onSuccess = { s.skillExported(label) },
                onFailure = { e -> s.exportFailed + (e.message ?: "") },
            )
        }
    }

    /** 导出用户自定义模式为 JSON（name + prompt）到所选 SAF URI，经 backupEvent 回执。 */
    fun exportModeTo(id: String, uri: android.net.Uri) {
        val s = com.bamboomosaic.llmchat.feature.chat.i18n.stringsFor(settings.value.language)
        viewModelScope.launch {
            val mode = userAgentModeById(id)
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val target = mode ?: throw java.io.IOException(s.writeFileFailed)
                    val json = org.json.JSONObject().apply {
                        put("name", target.name)
                        put("prompt", target.prompt)
                    }.toString()
                    appContext.contentResolver.openOutputStream(uri)?.use { out ->
                        out.write(json.toByteArray(Charsets.UTF_8))
                    } ?: throw java.io.IOException(s.writeFileFailed)
                }
            }
            _backupEvent.value = result.fold(
                onSuccess = { s.modeExported(mode?.name ?: id) },
                onFailure = { e -> s.exportFailed + (e.message ?: "") },
            )
        }
    }

    /**
     * 当前会话生效技能名（多选摘要）：按存储顺序顿号连接（如「代码助手、网页研究员」）；
     * 无选中 = 空串；非 AGENT 模式恒空串。
     * by lazy：声明位置早于 effectiveModeId（同 agentWorkspaceName 的规避初始化顺序原因）。
     */
    val agentSkillName: StateFlow<String> by lazy {
        combine(
            effectiveModeId,
            _currentConversationId.flatMapLatest { settingsRepository.observeAgentSkillsFor(it) },
            settingsRepository.observeAgentSkills(),
            settings,
        ) { mode, bound, global, currentSettings ->
            if (mode != ModeConfig.AGENT) return@combine ""
            // 49 轮：内置 + 导入合并注册表查找，与 resolveAgentSkills 同口径；脏 id 直接跳过
            val names = (bound.filter { it.isNotBlank() }.takeIf { it.isNotEmpty() }
                ?: global.filter { it.isNotBlank() })
                .mapNotNull { id -> findSkill(id) }
                .map { it.label(currentSettings.language) }
            names.joinToString("、")
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), "")
    }

    /**
     * 解析当前会话生效技能列表（多选，绑定 > 全局默认 > 空）；内置 + 导入合并注册表
     * 按 id 逐个查找，未知/脏 id（findSkill 返回 null）直接跳过（含已下线旧内置 id 残留）。
     */
    private suspend fun resolveAgentSkills(
        conversationId: String = _currentConversationId.value,
    ): List<com.bamboomosaic.llmchat.core.agent.skill.AgentSkill> =
        resolveSelectedSkillIds(conversationId).mapNotNull { id ->
            findSkill(id)
        }

    init {
        // 首次启动时把升级前的单条 DataStore 配置迁移成第一条默认 API 配置
        viewModelScope.launch { configRepository.ensureSeeded() }
        // 启动自动恢复上次对话（无任何会话则新建「新对话」）；草稿恢复必须串在后面——
        // 它依赖恢复完成后的真实会话 id
        viewModelScope.launch {
            restoreLastConversation()
            restoreStartupDraft()
        }
        // 44 轮：订阅后台 Agent 运行状态——仅更新当前会话的流式气泡
        viewModelScope.launch {
            agentCoordinator.activeRuns.collect { runs ->
                awaitingRemovalIds.removeAll { it !in runs }
                val curId = _currentConversationId.value
                if (loadingConversationId == curId || curId in awaitingRemovalIds) return@collect
                val live = runs[curId] ?: return@collect
                _messages.update { list ->
                    val last = list.lastOrNull()
                    if (last != null && last.isStreaming) {
                        list.dropLast(1) + last.copy(
                            text = live.text,
                            reasoning = live.reasoning,
                            toolCalls = live.toolCalls,
                            agentRound = live.round,
                            agentNote = live.agentNote,
                            steps = live.steps,
                            runStartedAtElapsed = live.startedAtElapsedMillis,
                            isStreaming = true,
                        )
                    } else {
                        list + live.toStreamingUiMessage()
                    }
                }
            }
        }
        // 44 轮：订阅后台 Agent 完成事件——自动标题无条件触发；当前会话回填完成态或重载兜底
        viewModelScope.launch {
            agentCoordinator.completions.collect { event ->
                if (agentCoordinator.activeRuns.value.containsKey(event.conversationId)) {
                    awaitingRemovalIds.add(event.conversationId)
                }
                // 53 轮：填充会话内结束摘要（任何会话都记，不只当前会话——切回时立即有数据）。
                // 红点条件 = 显式 error 或用户手动停止（stopRun 走 CancellationException
                // 取消路径，error 恒为 null，只能靠 wasCancelled 区分）；
                // 运行中时 combine 先读 live 快照，天然「只填不覆盖 RUNNING」
                lastFinalBar[event.conversationId] = AgentStatusBarData(
                    dot = if (event.error != null || event.wasCancelled) {
                        StatusBarDot.ERROR
                    } else {
                        StatusBarDot.IDLE
                    },
                    planDone = event.planTasks.count { it.status == PlanTaskStatus.DONE },
                    planTotal = event.planTasks.size,
                    planTasks = event.planTasks,
                    filesChanged = event.filesChanged,
                    linesAdded = event.linesAdded,
                    linesRemoved = event.linesRemoved,
                    fileChanges = event.fileChanges,
                    waitingAnswer = false,
                )
                if (event.triggerAutoTitle) {
                    generateAutoTitle(event.conversationId, event.userTextForTitle, event.titleSourceText)
                }
                if (event.conversationId != _currentConversationId.value) return@collect
                if (event.error != null) {
                    _error.value = event.error
                }
                val hasStreamingTail = loadingConversationId != event.conversationId &&
                    _messages.value.lastOrNull()?.isStreaming == true
                if (hasStreamingTail) {
                    _messages.update { list ->
                        val last = list.lastOrNull() ?: return@update list
                        if (!last.isStreaming) return@update list
                        if (event.persistText.isBlank() &&
                            event.persistReasoning.isBlank() &&
                            event.calls.isEmpty() &&
                            event.steps.isEmpty()
                        ) {
                            return@update list.dropLast(1)
                        }
                        list.dropLast(1) + last.copy(
                            text = event.persistText,
                            reasoning = event.persistReasoning,
                            toolCalls = event.calls,
                            agentNote = event.note,
                            steps = event.steps,
                            isStreaming = false,
                            agentRound = 0,
                            promptTokens = event.promptTokens.takeIf { it > 0 },
                            completionTokens = event.completionTokens.takeIf { it > 0 },
                            dbId = event.savedId,
                            version = event.savedVersion,
                            latestVersion = maxOf(event.savedVersion, last.latestVersion),
                        )
                    }
                } else {
                    val refreshed = loadActivePath(event.conversationId)
                    if (_currentConversationId.value == event.conversationId) {
                        _messages.value = refreshed
                    }
                }
            }
        }
    }

    /** 恢复最近更新的会话；一个会话都没有时新建「新对话」（聊天模式）。 */
    private suspend fun restoreLastConversation() {
        // 34 轮修正：不能读 conversations.value——它是 WhileSubscribed 的 StateFlow，
        // init 阶段尚无订阅者恒为空列表，导致冷启动永远新建会话而非恢复上次会话
        val last = conversationRepository.observeConversations().first().maxByOrNull { it.updatedAt }
        if (last != null) {
            val targetId = last.id
            loadingConversationId = targetId
            _currentConversationId.value = targetId
            try {
                val loaded = loadActivePath(targetId)
                if (_currentConversationId.value != targetId) return
                // 44 轮：若该会话后台 Agent 仍在运行（Activity 重建/重新打开），自动挂回流式气泡
                val live = agentCoordinator.activeRuns.value[targetId]
                _messages.value = if (live != null) loaded + live.toStreamingUiMessage() else loaded
            } finally {
                if (loadingConversationId == targetId) loadingConversationId = null
            }
        } else {
            newConversation()
        }
    }

    /** 中断当前流式生成：取消协程，把已生成内容固化到消息里。 */
    fun stopGeneration() {
        // 44 轮：当前会话有后台 Agent 在跑时仅停止该会话（不影响其他后台会话）；
        // 部分产物由 AgentRunCoordinator 取消路径持久化并通过 completions 事件回填 UI
        val curId = _currentConversationId.value
        if (agentCoordinator.isRunning(curId)) {
            agentCoordinator.stopRun(curId)
            return
        }
        val job = streamJob ?: return
        job.cancel()
        streamJob = null
        _streamGenerating.value = false
        // 把当前"流式中"的助手消息转为已完成（保留已生成的部分）
        _messages.update { list ->
            val last = list.lastOrNull() ?: return@update list
            if (!last.isStreaming) return@update list
            // 34 轮：一字未生成就停止时直接移除空气泡（转完成态会留下空白消息且不入库，重载后消失）
            if (last.text.isEmpty() && last.reasoning.isEmpty()) return@update list.dropLast(1)
            list.dropLast(1) + last.copy(isStreaming = false, text = last.text)
        }
        // 51 轮：已生成的部分按与正常完成路径一致的版本化方式入库（appendVersionedReply，
        // versionKey = 触发本次生成的用户消息 dbId）。旧行为 appendMessage 落出
        // parentId/versionKey 双 null 的孤儿行：树模式下孤儿行挂在树入口之后被
        // loadActivePath 的 `if (enteredTree) break` 跳过，触发用户消息名下又没有
        // versionKey==其id 的回复 → 该用户消息之后的整棵子树重载后不可达（界面丢数据）。
        val conversationId = _currentConversationId.value
        val lastMsg = _messages.value.lastOrNull()
        if (lastMsg != null && lastMsg.role == MessageRole.ASSISTANT) {
            // 防双入库：dbId > 0 = 正常完成路径已把回复落库并回填（_streamGenerating 复位前的
            // 毫秒级窗口内点停止），这里只复位状态，不再写一份孤儿副本
            if (lastMsg.dbId > 0) return
            if (lastMsg.text.isEmpty() && lastMsg.reasoning.isBlank()) return
            val target = lastMsg
            viewModelScope.launch {
                // 触发用户消息 dbId 直查库——与正常完成路径 versionKeyOf 同源。
                // 不能查 UI：流式会话里用户消息的 dbId 恒为 0（sendUserMessage 未回填），
                // UI 查询只会命中上一轮的旧用户消息，把部分回复挂错版本组
                val userDbId = conversationRepository.getMessages(conversationId)
                    .lastOrNull { it.role == MessageRole.USER }?.id ?: 0L
                val saved = conversationRepository.appendVersionedReply(
                    conversationId,
                    ChatMessage(
                        role = MessageRole.ASSISTANT,
                        content = target.text,
                        reasoning = target.reasoning.takeIf { it.isNotBlank() },
                        searchPages = target.searchPages,
                        parentId = userDbId.takeIf { it > 0 }, // 父 = 触发的用户消息
                    ),
                    versionKey = userDbId,
                )
                // 回填 dbId/version 到 UI（按实例定位，避免误伤期间新增的气泡）
                _messages.update { list ->
                    val idx = list.indexOfFirst { it === target }
                    if (idx < 0) return@update list
                    val cur = list[idx]
                    if (cur.dbId > 0) return@update list
                    list.toMutableList().also {
                        it[idx] = cur.copy(
                            dbId = saved.id,
                            version = saved.version,
                            latestVersion = maxOf(saved.version, cur.latestVersion),
                        )
                    }
                }
            }
        }
    }

    /** 待发送的图片（base64），发送后清空。 */
    private val _pendingImages = MutableStateFlow<List<String>>(emptyList())
    val pendingImages: StateFlow<List<String>> = _pendingImages.asStateFlow()

    fun setPendingImages(images: List<String>) {
        _pendingImages.value = images
    }

    fun clearPendingImages() {
        _pendingImages.value = emptyList()
    }

    /**
     * 34 轮：拼请求历史时剥离旧图片。原先全量重传所有历史图片，请求体与 token 费用随图片数
     * 线性爆炸。35 轮修正：新消息自带图片时历史图片全部剥掉（避免双图叠加）；纯文本追问时
     * 保留最后一条带图消息（「再详细说说这张图」类追问需要看图）。
     */
    private fun List<ChatMessage>.stripOldImages(keepLastForContext: Boolean): List<ChatMessage> {
        val keepIdx = if (keepLastForContext) {
            indexOfLast { it.role == MessageRole.USER && it.images.isNotEmpty() }
        } else {
            -1
        }
        return mapIndexed { i, m -> if (i == keepIdx) m else m.copy(images = emptyList()) }
    }

    /** 发送用户消息。返回是否受理——门禁拒绝/空输入返回 false，UI 据此保留已输入文本。 */
    fun sendUserMessage(text: String): Boolean {
        if (isGenerating.value) return false
        val images = _pendingImages.value
        if (text.isBlank() && images.isEmpty()) return false
        _error.value = null
        // 21 轮：终极档只能向省钱模式对话发送消息
        if (settings.value.tokenSavingLevel == 4 && effectiveModeId.value != ModeConfig.SAVING) {
            _error.value = ApiError(ApiError.Kind.UNKNOWN, ultimateTierHint(settings.value))
            return false
        }
        // 21 轮：终极档输入上限 1024 字符
        val outgoingText = if (settings.value.tokenSavingLevel == 4) text.take(1024) else text

        val conversationId = _currentConversationId.value
        val currentSettings = settings.value

        // 37 轮：智能体模式（modeId=agent）→ 走独立引擎（循环调模型 + 工具调用），不进 launchStream。
        // 门禁：设置总开关关闭 / 任意省 Token 档位（38 轮起 1~4 档全禁，Agent 是高消耗功能）都拒绝
        val isAgentMode = effectiveModeId.value == ModeConfig.AGENT
        if (isAgentMode) {
            if (!currentSettings.agentEnabled) {
                _error.value = ApiError(ApiError.Kind.UNKNOWN, agentDisabledHint(currentSettings))
                return false
            }
            if (currentSettings.tokenSavingLevel >= 1) {
                _error.value = ApiError(ApiError.Kind.UNKNOWN, agentTierDisabledHint(currentSettings))
                return false
            }
            // 63 轮：本地模型 Agent 开放——62 轮的本地降级拒绝门禁删除
            // （工具调用经 AgentEngine 本地路由 + <tool_call> 块解析落地，见 core/agent LocalAgentTurn）
            if (conversationId in launchingAgentIds || agentCoordinator.isRunning(conversationId)) {
                return false
            }
        }

        // 37 轮：历史映射保留 toolCalls（Agent 消息回传时展开为 assistant(tool_calls)+tool 结果）；
        // 非工具轮消息该字段为空列表，普通路径请求字节完全不变
        val history = _messages.value
            .filter { !it.isStreaming }
            .map {
                ChatMessage(it.role, it.text, images = it.images, toolCalls = it.toolCalls)
            }
            .stripOldImages(keepLastForContext = images.isEmpty())
        val outgoing = history + ChatMessage(MessageRole.USER, outgoingText, images = images)

        _messages.update {
            it + UiMessage(MessageRole.USER, outgoingText, images = images) +
                UiMessage(MessageRole.ASSISTANT, "", isStreaming = true)
        }
        _pendingImages.value = emptyList()
        // 48 轮：发送即滚底（新回合出现在视口外时不再依赖 nearBottom 跟随）
        _scrollToBottomTick.value++

        if (isAgentMode) {
            // 44 轮：走 Agent 分支绝不置 _streamGenerating = true，由 agentCoordinator.startRun 驱动 isGenerating
            startAgentRun(
                conversationId = conversationId,
                history = outgoing,
                currentSettings = currentSettings,
                userTextForTitle = outgoingText,
                userImages = images,
            )
            return true
        }

        _streamGenerating.value = true
        launchStream(
            conversationId = conversationId,
            history = outgoing,
            currentSettings = currentSettings,
            userTextForTitle = outgoingText,
            userImages = images,
            persistUserMessage = true,
            modeId = effectiveModeId.value,
            // 普通发送：用户消息在本流中持久化，versionKey 取该消息 dbId
            versionKeyOf = {
                conversationRepository.getMessages(conversationId)
                    .lastOrNull { it.role == MessageRole.USER }?.id ?: 0L
            },
        )
        return true
    }

    /**
     * 19 轮：还原导入的模式 JSON 携带的对话记录。
     * 写入当前（新）会话；临时会话先按模式转正。消息顺序与导出一致，时间戳为导入时刻。
     */
    fun importConversationMessages(modeId: String, messages: List<ChatMessage>) {
        if (messages.isEmpty()) return
        viewModelScope.launch {
            val id = _currentConversationId.value
            if (conversations.value.none { it.id == id }) {
                conversationRepository.ensureConversationWithMode(
                    conversationId = id,
                    title = "新对话",
                    modeId = modeId,
                    userPrompt = _draftUserPrompt.value,
                    temperature = null,
                    topP = null,
                )
            }
            messages.forEach { conversationRepository.appendMessage(id, it) }
            _messages.value = loadActivePath(id)
        }
    }

    /**
     * 重新生成最后一条助手回复：多版本保留，不覆盖旧版本。
     * versionKey = 被重新生成的助手消息所属版本组（定位不到时回退触发它的用户消息 id）。
     */
    fun regenerateLast() {
        if (isGenerating.value) return
        _error.value = null
        // 21 轮：终极档只能向省钱模式对话发送消息
        if (settings.value.tokenSavingLevel == 4 && effectiveModeId.value != ModeConfig.SAVING) {
            _error.value = ApiError(ApiError.Kind.UNKNOWN, ultimateTierHint(settings.value))
            return
        }
        val conversationId = _currentConversationId.value
        val currentSettings = settings.value

        val msgs = _messages.value
        // 找到最后一条助手消息及其版本组
        val lastAssistant = msgs.lastOrNull()?.takeIf { it.role == MessageRole.ASSISTANT } ?: return
        val lastUser = msgs.filter { it.role == MessageRole.USER }.lastOrNull() ?: return
        // 去掉尾部的助手消息（新版本将追加在原位）
        val withoutLastAssistant = if (msgs.lastOrNull()?.role == MessageRole.ASSISTANT) {
            msgs.dropLast(1)
        } else {
            msgs
        }

        val isAgentMode = effectiveModeId.value == ModeConfig.AGENT
        if (isAgentMode) {
            if (!currentSettings.agentEnabled) {
                _error.value = ApiError(ApiError.Kind.UNKNOWN, agentDisabledHint(currentSettings))
                return
            }
            if (currentSettings.tokenSavingLevel >= 1) {
                _error.value = ApiError(ApiError.Kind.UNKNOWN, agentTierDisabledHint(currentSettings))
                return
            }
            // 63 轮：重生成同发送口径——本地模型 Agent 开放，62 轮降级门禁删除
            if (conversationId in launchingAgentIds || agentCoordinator.isRunning(conversationId)) {
                return
            }
        }

        _messages.update {
            withoutLastAssistant + UiMessage(MessageRole.ASSISTANT, "", isStreaming = true)
        }
        // 48 轮：重新生成后视口切到最新回合（同发送滚底口径）
        _scrollToBottomTick.value++

        // 历史消息（不含最后的助手消息），用于拼请求
        val history = withoutLastAssistant
            .filter { !it.isStreaming }
            .map { ChatMessage(it.role, it.text, images = it.images, toolCalls = it.toolCalls) }
            .stripOldImages(keepLastForContext = true)

        // 重新生成：versionKey 复用原助手消息的版本组
        val versionKeyOf: suspend () -> Long = {
            val dbId = lastAssistant.dbId
            if (dbId > 0) {
                val original = conversationRepository.getMessageById(dbId)
                val key = original?.versionKey
                if (key != null && key > 0) {
                    key
                } else {
                    // 老数据（迁移前）：没有 versionKey，回退用触发它的用户消息 id
                    conversationRepository.getMessages(conversationId)
                        .lastOrNull { it.role == MessageRole.USER }?.id ?: 0L
                }
            } else {
                conversationRepository.getMessages(conversationId)
                    .lastOrNull { it.role == MessageRole.USER }?.id ?: 0L
            }
        }

        if (isAgentMode) {
            startAgentRun(
                conversationId = conversationId,
                history = history,
                currentSettings = currentSettings,
                userTextForTitle = lastUser.text,
                userImages = emptyList(),
                persistUserMessage = false,
                versionKeyOf = versionKeyOf,
            )
            return
        }

        _streamGenerating.value = true
        launchStream(
            conversationId = conversationId,
            history = history,
            currentSettings = currentSettings,
            userTextForTitle = lastUser.text,
            persistUserMessage = false,
            modeId = effectiveModeId.value,
            versionKeyOf = versionKeyOf,
        )
    }

    /** 长按复制消息全文（纯文本）。 */
    fun copyMessage(index: Int) {
        // 复制动作由 UI 层直接读 _messages[index].text 写剪贴板，这里无需处理
    }

    /** 编辑用户消息：回填输入框由 UI 监听 editDraft 事件完成。 */
    private val _editDraft = MutableStateFlow<String?>(null)
    val editDraft: StateFlow<String?> = _editDraft.asStateFlow()

    fun startEditMessage(index: Int) {
        val msg = _messages.value.getOrNull(index) ?: return
        if (msg.role != MessageRole.USER) return
        _editDraft.value = msg.text
    }

    fun consumeEditDraft() {
        _editDraft.value = null
    }

    /**
     * 切换某条助手消息的显示版本（1/N）：[delta] +1 下一版 / -1 上一版，循环滚动。
     */
    fun switchVersion(index: Int, delta: Int) {
        val current = _messages.value.getOrNull(index) ?: return
        if (current.latestVersion <= 1 || current.dbId <= 0) return
        viewModelScope.launch {
            val siblings = conversationRepository.getSiblingVersions(current.dbId)
            if (siblings.size <= 1) return@launch
            val versions = siblings.map { it.version }
            val curIdx = versions.indexOf(current.version).takeIf { it >= 0 } ?: 0
            val nextIdx = ((curIdx + delta) % versions.size + versions.size) % versions.size
            val target = siblings[nextIdx]
            // 27 轮：分支切换 = 记录激活选择 + 整条路径重建（每个版本各自延伸独立子链）
            val key = target.versionKey ?: return@launch
            branchChoice[key] = target.id
            rebuildActivePath(index to target)
        }
    }

    /**
     * 编辑用户消息并重发：内容回填已由 UI 处理；这里用原文触发新一轮生成。
     * 产出的助手回复挂到新的版本组（原组保留），旧消息不入库删除。
     */
    fun editAndResend(messageIndex: Int, newText: String) {
        if (isGenerating.value) return
        if (newText.isBlank()) return
        _error.value = null
        viewModelScope.launch {
            val conversationId = _currentConversationId.value
            val currentSettings = settings.value
            val isAgentMode = effectiveModeId.value == ModeConfig.AGENT

            if (isAgentMode) {
                if (!currentSettings.agentEnabled) {
                    _error.value = ApiError(ApiError.Kind.UNKNOWN, agentDisabledHint(currentSettings))
                    return@launch
                }
                if (currentSettings.tokenSavingLevel >= 1) {
                    _error.value = ApiError(ApiError.Kind.UNKNOWN, agentTierDisabledHint(currentSettings))
                    return@launch
                }
                if (conversationId in launchingAgentIds || agentCoordinator.isRunning(conversationId)) {
                    return@launch
                }
            }

            // 27 轮：新用户消息挂到被编辑用户消息的父下（兄弟分支，上下文隔离）
            // 51 轮：被编辑消息的图片一并继承（截断前捕获；新消息带图时历史图片
            // 由 stripOldImages 既有语义剥离，避免双图叠加）
            val editedMessage = _messages.value.getOrNull(messageIndex)
            val editedDbId = editedMessage?.dbId ?: 0L
            val editedImages = editedMessage?.images ?: emptyList()
            val editedParent = if (editedDbId > 0) {
                withContext(Dispatchers.IO) { conversationRepository.getMessageById(editedDbId)?.parentId }
            } else {
                null
            }
            if (_currentConversationId.value != conversationId) return@launch

            // 截断该用户消息及之后的所有 UI 消息（历史请求历史也截断到此消息之前）
            val originalMessages = _messages.value
            val history = originalMessages.take(messageIndex).filter { !it.isStreaming }
            _messages.value = history

            _messages.update {
                it + UiMessage(MessageRole.USER, newText) +
                    UiMessage(MessageRole.ASSISTANT, "", isStreaming = true)
            }
            // 48 轮：编辑重发后视口切到最新回合（同发送滚底口径）
            _scrollToBottomTick.value++

            val outgoing = history.map { ChatMessage(it.role, it.text, images = it.images, toolCalls = it.toolCalls) }
                .stripOldImages(keepLastForContext = true) +
                ChatMessage(MessageRole.USER, newText, images = editedImages) // 51 轮：带上被编辑消息的图片

            if (isAgentMode) {
                startAgentRun(
                    conversationId = conversationId,
                    history = outgoing,
                    currentSettings = currentSettings,
                    userTextForTitle = newText,
                    userImages = editedImages, // 51 轮：同上，持久化的用户消息不丢图
                    persistUserMessage = true,
                    userParentIdOverride = editedParent,
                )
                return@launch
            }

            _streamGenerating.value = true
            launchStream(
                conversationId = conversationId,
                history = outgoing,
                currentSettings = currentSettings,
                userTextForTitle = newText,
                persistUserMessage = true,
                modeId = effectiveModeId.value,
                userParentIdOverride = editedParent,
                versionKeyOf = {
                    conversationRepository.getMessages(conversationId)
                        .lastOrNull { it.role == MessageRole.USER }?.id ?: 0L
                },
            )
        }
    }

    /** 组装请求消息：system + 历史，可选压缩。 */
    /** 请求组装结果：消息列表 + 模式采样参数 + 用户层是否被截断。 */
    data class RequestBundle(
        val messages: List<ChatMessage>,
        val temperature: Float?,
        val topP: Float?,
        val truncated: Boolean,
    )

    /**
     * 双层系统提示词组装：按当前会话绑定的模式 + 用户提示词拼接（SystemPromptBuilder），
     * temperature/top_p 从会话模式配置读取，最后按最大上下文压缩。
     */
    private suspend fun buildRequestBundle(
        currentSettings: AppSettings,
        history: List<ChatMessage>,
        /** 19 轮：搜索代理返回的带引用结果（非空时注入 system）。 */
        searchDigest: String? = null,
        /** 42 轮：摘要来源 true = 智谱 web_search 直连；false = DeepSeek 代理（注入头部区分）。 */
        searchDigestFromGlm: Boolean = false,
        /** 44 轮：显式会话 id + 草稿兜底（后台 Agent 启动时尚未落库的新会话需读取草稿模式/提示词）。 */
        conversationId: String = _currentConversationId.value,
        fallbackModeId: String = ModeConfig.CUSTOM,
        fallbackUserPrompt: String? = null,
    ): RequestBundle {
        // 直接查库：会话列表 Flow 可能有刷新延迟（新建后立刻发送的场景）
        val conversation = conversationRepository.getConversationById(conversationId)
        val mode = ChatModes.find(conversation?.modeId ?: fallbackModeId, currentSettings.language)
        val userPrompt = if (conversation != null) conversation.userPrompt else fallbackUserPrompt
        // 自定义模式参数：会话冗余值优先，否则用模式默认
        val temperature = conversation?.effectiveTemperature
            ?: (if (mode.modeId == ModeConfig.CUSTOM) mode.temperature else mode.temperature)
        val topP = conversation?.effectiveTopP ?: mode.topP
        // 截断上限 = 最大上下文的 30%（字符数近似）
        val maxChars = (currentSettings.maxContextTokens * 30 / 100).coerceAtLeast(500)
        // 18 轮修复：必须把括号规则开关传入拼装管道，否则参数默认 true，开关关了也不生效
        val sp = SystemPromptBuilder.build(
            mode, userPrompt, maxChars = maxChars,
            language = currentSettings.language,
            roleplayParenRule = currentSettings.roleplayParenRule,
            historySummary = conversation?.systemPrompt,
        )
        // 环境上下文注入：ds_web 强制开启；其他模式跟随「自动注入环境信息」开关；
        // 21 轮：终极档一律不注入环境信息
        val shouldInject = (mode.injectContext || currentSettings.contextInjectionEnabled) &&
            currentSettings.tokenSavingLevel != 4
        // 19 轮：用户称呼注入——DS 网页版提示词固定单句，不注入称呼
        val nickname = if (mode.modeId == ModeConfig.DS_WEB) "" else currentSettings.userNickname
        val systemText = buildString {
            append(sp.prompt)
            // 32 轮：用户称呼是静态偏好——从环境快照拆出归入 system 静态区（门禁不变：
            // 环境/称呼同受 shouldInject 与 DS 网页版排除规则控制）
            if (shouldInject && nickname.isNotBlank()) {
                append("\n\n[用户称呼] ").append(nickname)
            }
            searchDigest?.takeIf { it.isNotBlank() }?.let { digest ->
                append("\n\n")
                append(
                    if (searchDigestFromGlm) {
                        when (currentSettings.language) {
                            AppLanguage.TRADITIONAL_CHINESE -> "[聯網搜索結果（智譜 web_search）]"
                            AppLanguage.ENGLISH -> "[Web Search Results (via Zhipu web_search)]"
                            else -> "[联网搜索结果（智谱 web_search）]"
                        }
                    } else {
                        when (currentSettings.language) {
                            AppLanguage.TRADITIONAL_CHINESE -> "[聯網搜索結果（DeepSeek 代理）]"
                            AppLanguage.ENGLISH -> "[Web Search Results (via DeepSeek)]"
                            else -> "[联网搜索结果（DeepSeek 代理）]"
                        }
                    },
                )
                append('\n').append(digest)
            }
        }
        var withSystem = listOf(ChatMessage(MessageRole.SYSTEM, systemText)) + history
        // 32 轮：环境上下文注入到当前轮用户消息——时间戳实时、随用户输入一起发给 API，
        // 不再拼入 system；历史轮次不重复注入（省 Token 且不污染上下文）。
        // 模式规则保留：ds_web 强制开启 / 「自动注入环境信息」开关 / 终极省钱档一律不注入 / DS 网页版不带称呼
        if (shouldInject) {
            val lastUserIdx = withSystem.indexOfLast { it.role == MessageRole.USER }
            if (lastUserIdx >= 0) {
                val reminder = contextReminderProvider.buildReminder(currentSettings.language)
                val userMessage = withSystem[lastUserIdx]
                withSystem = withSystem.toMutableList().also { list ->
                    list[lastUserIdx] = userMessage.copy(
                        content = "[当前环境] " + reminder + "\n\n" + userMessage.content,
                    )
                }
            }
        }
        // 21 轮：省 Token 档位压缩阈值（1→120k 2→50k 3→30k 4→10k）。
        // DS 网页版 / Legacy 豁免档位压缩（终极档除外，强制 10k）；未开档位时跟随全局自动压缩开关。
        val isTierExemptMode = mode.modeId == ModeConfig.DS_WEB || mode.modeId == ModeConfig.LEGACY
        val savingLevel = currentSettings.tokenSavingLevel
        val tierApplies = savingLevel in 1..4 && !(isTierExemptMode && savingLevel != 4)
        val compressLimitK = if (tierApplies) when (savingLevel) {
            1 -> 120_000
            2 -> 50_000
            3 -> 30_000
            else -> 10_000
        } else 0
        val compressed = if (compressLimitK > 0) {
            contextWindowRepository.compress(withSystem, ContextWindow(maxTokens = compressLimitK))
        } else if (currentSettings.autoCompressEnabled) {
            contextWindowRepository.compress(withSystem, ContextWindow(maxTokens = currentSettings.maxContextTokens))
        } else {
            withSystem
        }
        return RequestBundle(compressed, temperature, topP, sp.userLayerTruncated)
    }

    // ===== 37 轮：Agent 运行主流程（44 轮：委托给后台单例 AgentRunCoordinator）=====

    /**
     * Agent 模式发送：在 ViewModel 中同步捕获草稿态与父节点，在协程内组装提示词/工作区/技能/参数，
     * 构造 [AgentBackgroundRequest] 交由 [agentCoordinator] 在后台单例作用域内执行与落库
     * （切会话、退后台均不中断，结果经 activeRuns / completions 回传 UI）。
     */
    private fun startAgentRun(
        conversationId: String,
        history: List<ChatMessage>,
        currentSettings: AppSettings,
        userTextForTitle: String,
        userImages: List<String>,
        persistUserMessage: Boolean = true,
        userParentIdOverride: Long? = null,
        versionKeyOf: (suspend () -> Long)? = null,
    ) {
        if (!launchingAgentIds.add(conversationId)) return
        awaitingRemovalIds.remove(conversationId)
        // 同步捕获草稿态、父消息与当前配置，避免挂起准备期间切会话污染参数
        val draftModeId = _draftModeId.value
        val draftUserPrompt = _draftUserPrompt.value
        val userParent = (userParentIdOverride
            ?: _messages.value.lastOrNull { !it.isStreaming && it.dbId > 0 }?.dbId)
            ?.takeIf { it > 0 }
        val cfg = currentConfig.value
        val modelName = cfg?.model ?: currentSettings.model

        viewModelScope.launch {
            try {
                val existingConv = conversationRepository.getConversationById(conversationId)
                val conversationExists = existingConv != null
                val titleAuto = existingConv?.titleAuto ?: true

                val bundle = buildRequestBundle(
                    currentSettings = currentSettings,
                    history = history,
                    conversationId = conversationId,
                    fallbackModeId = draftModeId,
                    fallbackUserPrompt = draftUserPrompt,
                )
                if (bundle.truncated) {
                    _truncatedToast.tryEmit(Unit)
                }
                // 37 轮：智能体模式强制深度思考（用户不可关闭）；联网交给模型自主调用 web_search
                val workspaceName = resolveAgentWorkspace(conversationId)
                val workspaceRoot = java.io.File(resolveWorkspacesRoot(), workspaceName).absolutePath
                // 40 轮：多选技能解析（会话绑定 > 全局默认 > 空）；47 轮起仅导入技能注册表逐个查找
                val skills = resolveAgentSkills(conversationId)
                // 47 轮：智能体模式（会话绑定 > 全局默认 > standard）→ 模式提示词 + 轮次档位调整
                val agentModeId = resolveAgentModeId(conversationId)
                val userModes = settingsRepository.observeUserAgentModes().first()
                // 56 轮修复：内置模式思考预设的用户覆盖（发送时挂起读当前值，不依赖 UI 订阅的 StateFlow）
                val modePresetOverrides = settingsRepository.modeThinkingPresetOverrides()
                // 同序双列表：skillNames = 各技能 label（界面语言），skillPrompts = 各 skill.systemPrompt；
                // 跳过空白提示词的技能（内置 default 无提示词，不注入）
                val namedSkills = skills.filter { it.systemPrompt.isNotBlank() }
                val skillNames = namedSkills.map { it.label(currentSettings.language) }
                val skillPrompts = namedSkills.map { it.systemPrompt }
                // 工具白名单：任一选中技能无白名单 → null（全部工具）；
                // 全部有白名单 → 取并集（多技能叠加能力）；未选中任何技能 → null
                val allowedTools: Set<String>? = when {
                    skills.isEmpty() -> null
                    skills.any { it.allowedTools == null } -> null
                    else -> skills.mapNotNull { it.allowedTools }.flatten().toSet()
                }
                // 50 轮：模式级系统限制三件套（allowedTools 交集 / read_file 回传上限 / 工作节奏提示行）。
                // 模式白名单是系统级约束：与技能白名单取交集（两边都非 null）；任一边 null = 该边不限制
                val modeAllowed = com.bamboomosaic.llmchat.core.agent.skill.AgentModes.allowedToolsFor(
                    agentModeId, userModes,
                )
                val modeReadCap = com.bamboomosaic.llmchat.core.agent.skill.AgentModes.readFileMaxCharsFor(
                    agentModeId, userModes,
                )
                val modeWorkStyle = com.bamboomosaic.llmchat.core.agent.skill.AgentModes.workStyleLineFor(
                    agentModeId, userModes,
                )
                // 56 轮：模式思考预设的提示行已由 core AgentModes.promptFor 并入模式提示词返回（feature 不再自行拼接）；
                // 思考强度只透传当前 API 配置档位（模式级思考改由 core preset 注入，null = 引擎跟随服务端默认）
                val mergedAllowed: Set<String>? = when {
                    modeAllowed != null && allowedTools != null -> modeAllowed intersect allowedTools
                    modeAllowed != null -> modeAllowed
                    else -> allowedTools
                }
                // 智能体强制深度思考 + 写代码工具参数，不能被普通聊天默认 4096 截断；
                // 优先尊重当前 API 配置显式设置的输出上限；未单独配置时仅当全局上限 > 8192 才透传，否则传 null 由模型原生上限决定
                val agentMaxTokens = cfg?.maxOutputTokens?.takeIf { it > 0 }
                    ?: currentSettings.maxOutputTokens.takeIf { it > 8192 }

                val request = AgentBackgroundRequest(
                    conversationId = conversationId,
                    draftModeId = draftModeId,
                    draftUserPrompt = draftUserPrompt,
                    currentSettings = currentSettings,
                    modelName = modelName,
                    userTextForTitle = userTextForTitle,
                    userImages = userImages,
                    persistUserMessage = persistUserMessage,
                    userParentId = userParent,
                    versionKeyOf = versionKeyOf,
                    params = com.bamboomosaic.llmchat.core.agent.AgentRunParams(
                        baseUrl = cfg?.baseUrl ?: currentSettings.baseUrl,
                        apiKey = cfg?.apiKey ?: currentSettings.apiKey,
                        model = modelName,
                        messages = bundle.messages,
                        thinkingEnabled = true,
                        maxTokens = agentMaxTokens,
                        temperature = bundle.temperature,
                        topP = bundle.topP,
                        // 47 轮：模式档位调整轮次（最大档 ×2、节能档减半保底 3），adjustedIterations 统一封顶 100
                        maxIterations = com.bamboomosaic.llmchat.core.agent.skill.AgentModes.adjustedIterations(
                            currentSettings.agentMaxIterations, agentModeId,
                        ),
                        // 50 轮：模式内置 Token 预算（标准/开发/文件 5M，最大 20M，节能 1M；用户模式自带）
                        tokenBudget = com.bamboomosaic.llmchat.core.agent.skill.AgentModes.budgetFor(
                            agentModeId, userModes,
                        ),
                        workspaceRoot = workspaceRoot,
                        sessionId = conversationId,
                        skillNames = skillNames,
                        skillPrompts = skillPrompts,
                        // 50 轮：技能白名单与模式级白名单已合并（modeAllowed ∩ 技能并集，任一 null = 该边不限制）
                        allowedTools = mergedAllowed,
                        // 47 轮：智能体模式提示词（内置模式或用户 DIY 模式，空串 = 标准）；
                        // 50 轮：拼接模式工作节奏提示行（one_shot/incremental；空串无影响）；
                        // 56 轮：思考预设提示行已由 core promptFor 内部并入；
                        // 56 轮修复：内置模式预设走用户覆盖表（modePresetOverrides，无覆盖回退内置默认）
                        agentModePrompt = com.bamboomosaic.llmchat.core.agent.skill.AgentModes.promptFor(
                            agentModeId, userModes, modePresetOverrides,
                        ) + modeWorkStyle,
                        // 56 轮：思考强度直传当前 API 配置档位（null = 跟随服务端默认）
                        thinkingEffort = cfg?.thinkingEffort,
                        // 50 轮：模式级 read_file 结果回传上限（null = 引擎默认 10 万）
                        readResultCap = modeReadCap,
                        // 45 轮：SSH 主机表（exec_ssh 别名查表；读出即明文）
                        sshHosts = settingsRepository.observeSshHosts().first().associate {
                            it.alias to com.bamboomosaic.llmchat.core.agent.SshHostCredential(
                                it.host, it.port, it.username, it.password,
                            )
                        },
                        // 45 轮：ask_user 工具回调 → coordinator 挂起中枢（UI 提问卡片回答后继续）
                        onAskUser = { prompt, options -> agentCoordinator.askUser(conversationId, prompt, options) },
                        // 58 轮：有头浏览器——设置开关（core 引擎按需声明 browser_read 有头路由）
                        // + 控制器桥（core 引擎填充 ToolContext.headedBrowser，operate 挂起至页面完成）
                        headedBrowserEnabled = currentSettings.headedBrowserEnabled,
                        headedBrowserBridge = headedBrowserController::operate,
                    ),
                    stoppedNote = agentStoppedNote(currentSettings),
                    emptyResponseErrorText = emptyResponseHint(currentSettings),
                    unsupportedHint = agentUnsupportedHint(currentSettings),
                    shouldClearDraft = persistUserMessage,
                    conversationExists = conversationExists,
                    titleAuto = titleAuto,
                    onPersistUserClearedDraft = { drafts[conversationId] = "" },
                )
                agentCoordinator.startRun(request)
            } catch (ce: kotlinx.coroutines.CancellationException) {
                throw ce
            } catch (e: Exception) {
                if (_currentConversationId.value == conversationId) {
                    _error.value = ApiError.from(e.message)
                    _messages.update { list ->
                        if (list.lastOrNull()?.isStreaming == true) list.dropLast(1) else list
                    }
                }
            } finally {
                launchingAgentIds.remove(conversationId)
            }
        }
    }

    private fun agentStoppedNote(settings: AppSettings): String =
        com.bamboomosaic.llmchat.feature.chat.i18n.stringsFor(settings.language).agentStoppedNote

    private fun agentDisabledHint(settings: AppSettings): String =
        com.bamboomosaic.llmchat.feature.chat.i18n.stringsFor(settings.language).agentDisabledHint

    private fun agentTierDisabledHint(settings: AppSettings): String =
        com.bamboomosaic.llmchat.feature.chat.i18n.stringsFor(settings.language).agentTierDisabledHint

    private fun agentUnsupportedHint(settings: AppSettings): String =
        com.bamboomosaic.llmchat.feature.chat.i18n.stringsFor(settings.language).agentUnsupportedHint

    /** 发起流式请求的核心逻辑（普通发送与重新生成共用）。 */
    private fun launchStream(
        conversationId: String,
        history: List<ChatMessage>,
        currentSettings: AppSettings,
        userTextForTitle: String,
        userImages: List<String> = emptyList(),
        persistUserMessage: Boolean,
        /** 当前会话模式 ID（省 Token 档位豁免判断用）。 */
        modeId: String = ModeConfig.CUSTOM,
        /** 多版本上下文：触发本次回复的用户消息 dbId（0 = 普通新消息，持久化后再取 id）。 */
        versionKeyOf: suspend () -> Long = { 0L },
        /** 27 轮：用户消息父消息 id 覆盖（编辑重发=被编辑用户消息的父；null=自动取激活链尾）。 */
        userParentIdOverride: Long? = null,
    ) {
        // 19 轮：请求组装挪进 streamInternal（需在会话转正之后执行搜索代理前置阶段）
        streamInternal(
            conversationId, history, currentSettings, userTextForTitle,
            userImages, persistUserMessage, modeId, versionKeyOf, userParentIdOverride,
        )
    }

    /** 截断轻提示事件。 */
    private val _truncatedToast = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val truncatedToast: SharedFlow<Unit> = _truncatedToast.asSharedFlow()

    private fun streamInternal(
        conversationId: String,
        history: List<ChatMessage>,
        currentSettings: AppSettings,
        userTextForTitle: String,
        userImages: List<String> = emptyList(),
        persistUserMessage: Boolean,
        modeId: String = ModeConfig.CUSTOM,
        versionKeyOf: suspend () -> Long = { 0L },
        userParentIdOverride: Long? = null,
    ) {
        // 流式渲染节流：正文很长时每个 chunk 都重建列表 + 重新排版会明显闪烁，
        // 这里限制到约 16fps，结束时再强制渲染一次完整内容。
        val reasoningState = MutableStateFlow("")
        // 联网搜索状态：null = 本轮未开启；0 = 已发起未出结果；N = 累计网页数
        // 19 轮：初始 null，搜索前置阶段结束后按路径写入
        val searchPagesState = MutableStateFlow<Int?>(null)

        streamJob?.cancel()
        streamJob = viewModelScope.launch {
            if (persistUserMessage && conversations.value.none { it.id == conversationId }) {
                // 临时空白会话发消息即转正入库（用户层为空也转正——规则 7）。
                // 18 轮修复：必须先带草稿模式建行。原先先 ensureConversation 用实体默认值（custom）建行，
                // 随后 ensureConversationWithMode 对已存在行直接忽略，导致灰色模式重启后漂移成自定义模式。
                conversationRepository.ensureConversationWithMode(
                    conversationId = conversationId,
                    title = "新对话",
                    modeId = _draftModeId.value,
                    userPrompt = _draftUserPrompt.value,
                    temperature = null,
                    topP = null,
                )
            }
            conversationRepository.ensureConversation(conversationId, userTextForTitle.take(MAX_TITLE_LENGTH))
            conversationRepository.updateTitleIfPlaceholder(conversationId, userTextForTitle.take(MAX_TITLE_LENGTH))
            if (persistUserMessage) {
                // 27 轮：分叉树——用户消息父 = 编辑重发指定父，否则当前激活链尾
                val userParent = userParentIdOverride
                    ?: _messages.value.lastOrNull { !it.isStreaming && it.dbId > 0 }?.dbId
                drafts[conversationId] = ""
                settingsRepository.setDraft(conversationId, "")
                conversationRepository.appendMessage(
                    conversationId,
                    ChatMessage(
                        MessageRole.USER,
                        userTextForTitle,
                        images = userImages,
                        parentId = userParent?.takeIf { it > 0 },
                    ),
                )
            }

            var accumulated = ""
            var lastRenderAt = 0L

            fun render(force: Boolean) {
                val now = System.currentTimeMillis()
                if (!force && now - lastRenderAt < RENDER_INTERVAL_MS) return
                lastRenderAt = now
                val textSnapshot = accumulated
                val reasoningSnapshot = reasoningState.value
                _messages.update { list ->
                    val collapsed = list.lastOrNull()?.reasoningCollapsed ?: false
                    list.dropLast(1) + UiMessage(
                        role = MessageRole.ASSISTANT,
                        text = textSnapshot,
                        isStreaming = true,
                        reasoning = reasoningSnapshot,
                        reasoningCollapsed = collapsed,
                        searchPages = searchPagesState.value,
                    )
                }
            }

            // —— 19 轮：DeepSeek-Flash 搜索代理前置阶段 ——
            // 路由：当前模型是 DeepSeek → 原生搜索（SSE 事件累加，零改动）；
            // 非 DeepSeek + 搜索开 → 按供应商选搜索方式（42 轮起多供应商）：
            //   GLM → 智谱 web_search 直连（纯搜索无二次 LLM，摘要直接注入 system）；
            //   Qwen/Kimi/GPT → 仍走 DeepSeek Flash 代理
            //   （TODO: 后续接 DashScope enable_search / Moonshot $web_search / OpenAI 原生搜索）。
            // 51 轮：GLM 原生搜索失败/空结果 → 自动降级 DeepSeek 代理重搜一次
            // （智谱 web_search 余额不足 HTTP 429 code 1113 实测场景）；代理也不可用才报失败。
            // 失败降级：不阻断对话，本轮不带搜索结果，经 _error 提示。
            var searchDigest: String? = null
            // 42 轮：摘要是否来自智谱 web_search（注入 system 时头部标注来源，与 DeepSeek 代理区分）
            var searchDigestFromGlm = false
            val cfg = currentConfig.value
            // 35 轮修正：与 OpenAiSseClient 的原生搜索判定统一为 baseUrl 口径——原先 VM 按
            // provider 或 baseUrl 判 DeepSeek 走原生搜索，SSE 端只认 baseUrl：provider=deepseek
            // + 镜像 baseUrl 时 VM 跳过代理搜索、SSE 却不带搜索工具，联网搜索整体静默失效
            val isDsModel = cfg != null && cfg.baseUrl.contains("deepseek", ignoreCase = true)
            // 42 轮：GLM 判定口径同 GLM 朗读（provider=glm 或 bigmodel 域名，自定义镜像也算）
            val isGlmModel = isGlmConfig(cfg)
            // 35 轮修正：省 Token 3/4 档承诺关闭联网搜索——代理搜索也要禁（原先仍会发起
            // DeepSeek 代理请求烧 token，并把搜索摘要注入终极档 64-token 的省钱提示词）
            val searchActiveThisTurn = currentSettings.searchEnabled &&
                !isDsModel && !tierDisablesFeatures(currentSettings, modeId)
            if (searchActiveThisTurn) {
                // 先置 0，让消息气泡在搜索期间显示「正在搜索」
                searchPagesState.value = 0
                render(force = true)
                val question = history.lastOrNull { it.role == MessageRole.USER }?.content
                    ?.takeIf { it.isNotBlank() } ?: userTextForTitle
                // 42 轮：按供应商取对应配置——GLM 用自己的 key 直连，其余取 DeepSeek 配置走代理；
                // 51 轮：DeepSeek 配置改为无条件查找——GLM 降级重搜也用它
                val glmConfig = if (isGlmModel) apiConfigs.value.firstOrNull {
                    isGlmConfig(it) && it.apiKey.isNotBlank()
                } else null
                val dsConfig = apiConfigs.value.firstOrNull {
                    it.provider.equals("deepseek", ignoreCase = true)
                }
                if (isGlmModel && glmConfig == null) {
                    _error.value = ApiError(ApiError.Kind.UNKNOWN, glmSearchUnavailableHint(currentSettings))
                } else if (!isGlmModel && dsConfig == null) {
                    _error.value = ApiError(ApiError.Kind.UNKNOWN, searchUnavailableHint(currentSettings))
                } else {
                    try {
                        var pages = 0
                        var digest: String? = null
                        var digestFromGlm = false
                        if (isGlmModel) {
                            // —— 51 轮顺序降级：先智谱原生 web_search ——
                            digest = try {
                                chatRepository.glmWebSearch(
                                    config = glmConfig!!,
                                    question = question,
                                    onPages = { p -> pages += p },
                                )
                            } catch (e: kotlinx.coroutines.CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                // 原生搜索异常（实测 web_search 余额不足 HTTP 429 code 1113）
                                // 不直接报失败，落到下方降级重搜
                                null
                            }
                            if (digest.isNullOrBlank()) {
                                // 降级：DeepSeek 代理重搜一次（pages 重新计数，不累加 GLM 残值）
                                println("[LLMChatSearch] glm 搜索失败/空，降级 DeepSeek 代理重搜")
                                pages = 0
                                val fallbackConfig = dsConfig
                                if (fallbackConfig == null) {
                                    // 降级也不可用：无 DeepSeek 配置 → 报搜索失败
                                    _error.value = ApiError(ApiError.Kind.UNKNOWN, searchFailedHint(currentSettings))
                                } else {
                                    digest = chatRepository.searchProxy(
                                        config = fallbackConfig,
                                        question = question,
                                        sessionId = conversationId,
                                        onPages = { p -> pages += p },
                                    )
                                }
                            } else {
                                digestFromGlm = true
                            }
                        } else {
                            digest = chatRepository.searchProxy(
                                config = dsConfig!!,
                                question = question,
                                sessionId = conversationId,
                                onPages = { p -> pages += p },
                            )
                        }
                        if (!digest.isNullOrBlank()) {
                            searchDigest = digest
                            searchDigestFromGlm = digestFromGlm
                        }
                        searchPagesState.value = pages
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        // 35 轮修正：切会话取消流时原样抛出——原先被当普通异常吞掉，
                        // 弹出假的「联网搜索失败」横幅（GLM 内层与代理外层均不再吞）
                        throw e
                    } catch (e: Exception) {
                        // 51 轮：横幅透出服务端真实原因前 120 字（余额不足/限流等），不再只报通用提示
                        _error.value = ApiError(
                            ApiError.Kind.UNKNOWN,
                            searchFailedHint(currentSettings) + "：" +
                                (e.message?.take(120) ?: e.javaClass.simpleName),
                        )
                    }
                }
                render(force = true)
            } else if (searchActiveThisTurn || (currentSettings.searchEnabled && isDsModel &&
                !tierDisablesFeatures(currentSettings, modeId))
            ) {
                // 35 轮：DeepSeek 原生搜索置 0（流内 Search 事件累加）；36 轮复审补档位门禁——
                // 档位禁用搜索时保持 null，否则气泡整轮假显「正在搜索」而实际从未搜索
                searchPagesState.value = 0
            }

            val bundle = buildRequestBundle(currentSettings, history, searchDigest, searchDigestFromGlm)
            if (bundle.truncated) {
                // 35 轮修正：不清空 _error——保留搜索降级 / 无 DeepSeek 配置等已有提示，
                // 原先用户只见截断 toast，不知搜索已降级
                _truncatedToast.tryEmit(Unit)
            }
            // 35 轮：记录流前搜索页数基数——重试重发时据此重置（原先 DeepSeek 原生搜索
            // 的页数在重试后翻倍累加）
            val searchPagesBase = searchPagesState.value

            // 28 轮：流式错误捕获（供重试循环判断）
            var streamError: Throwable? = null
            chatRepository.sendChatStream(
                sessionId = conversationId,
                messages = bundle.messages,
                model = currentConfig.value?.model ?: currentSettings.model,
                // 22 轮：传入生效用户提示词——省钱模式据此把「最多输出 N 字符」变成硬性 max_tokens
                maxTokens = effectiveMaxOutputTokens(
                    currentSettings,
                    modeId,
                    // 35 轮修正：直查库——conversations（WhileSubscribed）首条消息刚转正时可能
                    // 尚未回发，省钱模式首轮硬上限会丢失
                    conversationRepository.getConversationById(conversationId)?.userPrompt,
                ),
                onReasoning = { chunk ->
                    // 回调在 OkHttp 线程，StateFlow 的 update 是线程安全的
                    reasoningState.update { it + chunk }
                    render(force = false)
                },
                searchEnabled = currentSettings.searchEnabled && !tierDisablesFeatures(currentSettings, modeId),
                thinkingEnabled = currentSettings.thinkingEnabled && !tierDisablesFeatures(currentSettings, modeId),
                temperature = bundle.temperature,
                topP = bundle.topP,
                onSearchPages = { count ->
                    // SearchStarted 回调 0（保持累计值不变），SearchCompleted 回调本次网页数（累加）
                    searchPagesState.update { (it ?: 0) + count }
                    render(force = false)
                },
            )
                .catch { e -> streamError = e }
                .collect { chunk ->
                    accumulated += chunk
                    render(force = false)
                }

            // 28 轮：网络 / 429 自动退避重试——失败且可重试（IOException / 限流 / 超时）时从头重发
            if (streamError != null) {
                val cfgAtRetry = currentConfig.value
                val maxRetry = currentSettings.netRetryCount
                var attempt = 0
                while (true) {
                    attempt++
                    val err = streamError
                    // 62 轮：本地引擎异常不重试（OOM/架构不支持/上下文溢出重试只会再失败一次），
                    // 直接用三语分类文案透出
                    if (err is com.bamboomosaic.llmchat.core.domain.LocalLlmException) {
                        _error.value = ApiError(ApiError.Kind.UNKNOWN, localLlmErrorHint(err, currentSettings))
                        break
                    }
                    val apiErr = ApiError.from(err?.message)
                    val retryable = err is java.io.IOException ||
                        apiErr.kind == ApiError.Kind.RATE_LIMIT ||
                        apiErr.kind == ApiError.Kind.TIMEOUT
                    if (!retryable || attempt > maxRetry) {
                        _error.value = apiErr
                        break
                    }
                    _retryState.value = RetryState(attempt, maxRetry)
                    // 退避：3s → 6s → 9s（封顶 9s）
                    kotlinx.coroutines.delay((3000L * attempt).coerceAtMost(9000L))
                    if (_currentConversationId.value != conversationId) break // 期间切走了会话
                    // 重置已渲染内容，从头重发
                    accumulated = ""
                    reasoningState.value = ""
                    searchPagesState.value = searchPagesBase
                    render(force = true)
                    streamError = null
                    // 28 轮：流式错误捕获（供重试循环判断）
            chatRepository.sendChatStream(
                        sessionId = conversationId,
                        messages = bundle.messages,
                        model = currentConfig.value?.model ?: currentSettings.model,
                        maxTokens = effectiveMaxOutputTokens(
                            currentSettings,
                            modeId,
                            // 51 轮修正：与首轮一致直查库——conversations（WhileSubscribed）
                            // Flow 快照可能未回发，重试请求会丢省钱模式「最多输出 N 字符」max_tokens
                            conversationRepository.getConversationById(conversationId)?.userPrompt,
                        ),
                        onReasoning = { chunk ->
                            reasoningState.update { it + chunk }
                            render(force = false)
                        },
                        searchEnabled = currentSettings.searchEnabled && !tierDisablesFeatures(currentSettings, modeId),
                        thinkingEnabled = currentSettings.thinkingEnabled && !tierDisablesFeatures(currentSettings, modeId),
                        temperature = bundle.temperature,
                        topP = bundle.topP,
                        onSearchPages = { count ->
                            searchPagesState.update { (it ?: 0) + count }
                            render(force = false)
                        },
                    )
                        .catch { e -> streamError = e }
                        .collect { chunk ->
                            accumulated += chunk
                            render(force = false)
                        }
                    if (streamError == null) break
                }
            }
            _retryState.value = null

            // 流结束，强制渲染一次完整内容（避免节流丢掉最后一段）
            render(force = true)

            val reasoningText = reasoningState.value
            var savedReplyId = 0L
            var savedVersion = 1
            if (accumulated.isNotEmpty()) {
                val vk = versionKeyOf()
                // usageId 在 data 层写入消息时自动关联最近一条用量记录
                val saved = conversationRepository.appendVersionedReply(
                    conversationId,
                    ChatMessage(
                        role = MessageRole.ASSISTANT,
                        content = accumulated,
                        reasoning = reasoningText.takeIf { it.isNotBlank() },
                        searchPages = searchPagesState.value,
                        parentId = vk.takeIf { it > 0 }, // 27 轮：父 = 触发的用户消息
                    ),
                    versionKey = vk,
                )
                savedReplyId = saved.id
                savedVersion = saved.version
                // 27 轮修正：自动朗读（默认关）——回复落库后自动朗读本条
                if (currentSettings.ttsAutoRead && ttsEngineReady()) {
                    toggleTts(saved.id, accumulated)
                }
            } else if (_error.value == null) {
                // 请求成功（可能消耗了 token）但没有任何正文：给出明确原因，而不是留一个空白气泡
                _error.value = ApiError(ApiError.Kind.UNKNOWN, emptyResponseHint(currentSettings))
            }

            // 本轮消耗：流结束后读取该会话最近一条 usage
            val usage = tokenUsageRepository.getLastUsage(conversationId)
            _messages.update { list ->
                val last = list.lastOrNull()
                list.dropLast(1) + UiMessage(
                    role = MessageRole.ASSISTANT,
                    text = accumulated,
                    promptTokens = usage?.promptTokens,
                    completionTokens = usage?.completionTokens,
                    reasoning = reasoningText,
                    reasoningCollapsed = last?.reasoningCollapsed ?: false,
                    searchPages = searchPagesState.value,
                    dbId = savedReplyId,
                    version = savedVersion,
                    latestVersion = maxOf(savedVersion, last?.latestVersion ?: 1),
                )
            }
            _streamGenerating.value = false

            // 24 轮：首轮回复落库后自动生成简短标题（用户手动改名过的会话跳过；失败保留原标题不再重试）
            // 25 轮：省 Token 最大（3）/ 终极（4）档位禁用自动标题
            if (savedReplyId > 0 && currentSettings.tokenSavingLevel < 3 &&
                conversations.value.firstOrNull { it.id == conversationId }?.titleAuto == true
            ) {
                generateAutoTitle(conversationId, userTextForTitle, accumulated)
            }
        }
        // 34 轮：任何退出路径都复位生成态；35 轮加固：老 job 的完成回调异步触发，
        // 若取消完成前新流已把生成态置 true（快速连发），老回调不得把它错误复位
        val job = streamJob
        job?.invokeOnCompletion { if (streamJob === job) _streamGenerating.value = false }
    }

    /** 24 轮：正在生成标题的会话集合（防重复触发）。 */
    private val autoTitling = mutableSetOf<String>()

    /**
     * 24 轮：用当前模型为对话生成 ≤12 字标题。
     * 成功 → setAutoTitle（titleAuto 置 0）；失败 → 保留现有标题并同样关闭自动标记（避免每轮重试）。
     * 标题轮次会计入 Token 统计（真实消耗），输出上限 32 token，成本可忽略。
     */
    private fun generateAutoTitle(conversationId: String, userText: String, replyText: String) {
        if (!autoTitling.add(conversationId)) return
        viewModelScope.launch {
            try {
                val titlePrompt = "给下面的对话起一个简短标题：不超过12个字，只输出标题本身，" +
                    "不要引号、句号或任何解释。\n用户：${userText.take(80)}\nAI：${replyText.take(120)}"
                val title = StringBuilder()
                chatRepository.sendChatStream(
                    sessionId = conversationId,
                    messages = listOf(ChatMessage(MessageRole.USER, titlePrompt)),
                    model = currentConfig.value?.model ?: settings.value.model,
                    maxTokens = 32,
                    thinkingEnabled = false,
                    temperature = 0.4f,
                ).collect { chunk -> title.append(chunk) }
                val cleaned = title.toString().trim()
                    .trim('"', '“', '”', '「', '」', '。', '.', '！', '？')
                    .take(24)
                if (cleaned.isNotBlank()) {
                    conversationRepository.setAutoTitle(conversationId, cleaned)
                } else {
                    conversationRepository.setAutoTitle(conversationId, userText.take(12))
                }
            } catch (_: Exception) {
                // 失败降级：保留现有标题（首条用户消息截断），不再自动重试
                runCatching { conversationRepository.setAutoTitle(conversationId, userText.take(12)) }
            } finally {
                autoTitling.remove(conversationId)
            }
        }
    }

    /** 折叠 / 展开某条消息的思考内容。 */
    fun toggleReasoning(index: Int) {
        _messages.update { list ->
            if (index !in list.indices) return@update list
            list.toMutableList().also { mutable ->
                val item = mutable[index]
                mutable[index] = item.copy(reasoningCollapsed = !item.reasoningCollapsed)
            }
        }
    }

    /**
     * 新建对话：生成一条「临时空白对话」，仅存在于内存（不入库、侧边栏不显示）。
     * 转正条件（唯一）：用户层提示词有有效内容（补充提示词 / 角色卡输出），或用户发送了消息。
     * 内存临时状态：模式 ID、用户提示词暂存，转正时一并写入。
     */
    fun newConversation() {
        streamJob?.cancel()
        streamJob = null
        _streamGenerating.value = false
        // 44 轮：绝不取消后台 Agent——允许在旧会话后台执行的同时新建并聊其他会话
        loadingConversationId = null
        _error.value = null
        _currentConversationId.value = UUID.randomUUID().toString()
        _messages.value = emptyList()
        // 临时会话内存配置：默认模式设置非 off 用之，否则聊天模式；用户层为空
        val defaultMode = settings.value.defaultModeId
        _draftModeId.value = if (defaultMode != "off") defaultMode else ModeConfig.CHAT
        _draftUserPrompt.value = null
    }

    /** 当前会话生效的模式 ID：正式会话读库，临时会话读内存草稿。 */
    val effectiveModeId: StateFlow<String> = combine(
        conversations,
        _currentConversationId,
        _draftModeId,
    ) { list, id, draft ->
        list.firstOrNull { it.id == id }?.modeId ?: draft
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), ModeConfig.CHAT)

    /** 当前会话生效的用户提示词：正式会话读库，临时会话读内存草稿。 */
    val effectiveUserPrompt: StateFlow<String?> = combine(
        conversations,
        _currentConversationId,
        _draftUserPrompt,
    ) { list, id, draft ->
        list.firstOrNull { it.id == id }?.userPrompt ?: draft
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    /** 25 轮：已有消息的会话 id 集合（侧边栏「编辑提示词」入口显隐）。 */
    val conversationsWithMessages: StateFlow<Set<String>> =
        conversationRepository.observeConversationIdsWithMessages()
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptySet())

    /** 当前会话是否为临时空白（未入库）。 */
    val isDraftConversation: StateFlow<Boolean> = combine(
        conversations,
        _currentConversationId,
    ) { list, id ->
        list.firstOrNull { it.id == id } == null
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

    /**
     * 转正临时会话（唯一入库点）：用户层提示词有内容时调用。
     * 写库 + 清空草稿；用户层为空则什么都不做（保持临时态）。
     */
    private suspend fun promoteDraftIfValid(
        modeId: String,
        userPrompt: String?,
        temperature: Float?,
        topP: Float?,
    ) {
        if (userPrompt.isNullOrBlank()) return
        val id = _currentConversationId.value
        // 已是正式会话则更新配置，否则入库转正
        if (conversations.value.any { it.id == id }) {
            conversationRepository.updateConversationMode(id, modeId, userPrompt, temperature, topP)
        } else {
            conversationRepository.ensureConversationWithMode(id, "新对话", modeId, userPrompt, temperature, topP)
        }
        _draftModeId.value = modeId
        _draftUserPrompt.value = userPrompt
    }

    /** 当前会话是否已锁定模式（发送过消息）。 */
    val currentConversationLocked: Boolean
        get() = _messages.value.any { it.role == MessageRole.ASSISTANT && it.dbId > 0 }

    /**
     * 创建带模式配置的会话并设为当前。
     * [userPrompt] 缓存到模式模板记忆（下次新建同模式自动回填）。
     */
    fun createConversationWithMode(modeId: String, userPrompt: String?, temperature: Float? = null, topP: Float? = null) {
        val mode = ChatModes.find(modeId, settings.value.language)
        val userPromptTrimmed = userPrompt?.trim()?.takeIf { it.isNotBlank() }
        // 模式绑定模型：当前配置不含绑定模型时，自动切换到含该模型的配置
        mode.bindModel?.let { bind ->
            val match = apiConfigs.value.firstOrNull { it.model == bind }
            if (match != null && currentConfig.value?.model != bind) {
                selectConfig(match.id)
            }
        }
        // 草稿记录（临时会话内存态）；仅当用户层有内容时转正入库
        _draftModeId.value = modeId
        _draftUserPrompt.value = userPromptTrimmed
        viewModelScope.launch {
            promoteDraftIfValid(modeId, userPromptTrimmed, temperature, topP)
        }
        saveModeUserPrompt(modeId, userPromptTrimmed)
        if (modeId == ModeConfig.CUSTOM && temperature != null && topP != null) {
            saveModeCustomParams(modeId, temperature, topP)
        }
    }

    /** 更新当前会话的模式配置（仅未发送消息时可调）。41 轮确认：已对话的智能体同样不可改提示词。 */
    fun updateConversationMode(modeId: String, userPrompt: String?, temperature: Float? = null, topP: Float? = null) {
        if (currentConversationLocked) return
        val userPromptTrimmed = userPrompt?.trim()?.takeIf { it.isNotBlank() }
        // 更新内存草稿（临时会话态）
        _draftModeId.value = modeId
        _draftUserPrompt.value = userPromptTrimmed
        viewModelScope.launch {
            // 有用户层内容才转正/更新入库；为空保持临时态
            if (userPromptTrimmed != null) {
                conversationRepository.ensureConversationWithMode(
                    conversationId = _currentConversationId.value,
                    title = "新对话",
                    modeId = modeId,
                    userPrompt = userPromptTrimmed,
                    temperature = temperature,
                    topP = topP,
                )
                conversationRepository.updateConversationMode(
                    conversationId = _currentConversationId.value,
                    modeId = modeId,
                    userPrompt = userPromptTrimmed,
                    temperature = temperature,
                    topP = topP,
                )
            } else {
                // 35 轮修正：已转正会话切模式（用户层留空）也要落库——原先整段跳过，
                // effectiveModeId 读库仍返回旧模式，旧模式 + 旧提示词继续注入请求
                val id = _currentConversationId.value
                if (conversations.value.any { it.id == id }) {
                    conversationRepository.updateConversationMode(
                        conversationId = id,
                        modeId = modeId,
                        userPrompt = null,
                        temperature = null,
                        topP = null,
                    )
                }
            }
        }
        saveModeUserPrompt(modeId, userPromptTrimmed)
        if (modeId == ModeConfig.CUSTOM && temperature != null && topP != null) {
            saveModeCustomParams(modeId, temperature, topP)
        }
    }

    /** 28 轮：会话草稿（运行期内存 + 当前会话持久化到 DataStore，冷启动恢复）。44 轮：ConcurrentHashMap 保证后台 Agent 清理回调线程安全。 */
    private val drafts = java.util.concurrent.ConcurrentHashMap<String, String>()

    private val _draftRestore = MutableStateFlow<String?>(null)
    val draftRestore: StateFlow<String?> = _draftRestore.asStateFlow()

    fun consumeDraftRestore() {
        _draftRestore.value = null
    }

    /** 28 轮：冷启动恢复上次会话的草稿。34 轮修正：改为挂起函数并在 restoreLastConversation
     *  之后调用——原先独立 init 与会话恢复并发，读到的是新建临时会话 id，草稿永远恢复不了。 */
    private suspend fun restoreStartupDraft() {
        val id = _currentConversationId.value
        if (!drafts.containsKey(id)) {
            drafts[id] = settingsRepository.getDraft(id)
            if (drafts[id]?.isNotEmpty() == true) _draftRestore.value = drafts[id]
        }
    }

    private var draftSaveJob: kotlinx.coroutines.Job? = null

    /** 输入变化时同步草稿（内存 + 500ms 防抖写盘——大退/回收后仍可恢复）。 */
    fun updateDraft(text: String) {
        val id = _currentConversationId.value
        drafts[id] = text
        draftSaveJob?.cancel()
        draftSaveJob = viewModelScope.launch {
            kotlinx.coroutines.delay(500)
            settingsRepository.setDraft(id, drafts[id] ?: text)
        }
    }

    fun selectConversation(conversationId: String) {
        if (conversationId == _currentConversationId.value) return
        streamJob?.cancel()
        streamJob = null
        _streamGenerating.value = false
        // 44 轮：绝不取消后台 Agent——允许切换会话，稍后切回自动挂回实时流式气泡
        _error.value = null
        // 切走临时会话：草稿直接丢弃（未转正的不留任何数据）
        _draftModeId.value = ModeConfig.CHAT
        _draftUserPrompt.value = null
        val oldId = _currentConversationId.value
        loadingConversationId = conversationId
        _currentConversationId.value = conversationId
        viewModelScope.launch {
            try {
                // 28 轮：持久化切走会话的草稿；恢复目标会话草稿
                settingsRepository.setDraft(oldId, drafts[oldId] ?: "")
                if (!drafts.containsKey(conversationId)) {
                    drafts[conversationId] = settingsRepository.getDraft(conversationId)
                }
                val loaded = loadActivePath(conversationId)
                if (_currentConversationId.value != conversationId) return@launch
                // 44 轮：目标会话若有后台 Agent 在跑，挂回当前实时快照气泡
                val live = if (conversationId in awaitingRemovalIds) null
                else agentCoordinator.activeRuns.value[conversationId]
                _messages.value = if (live != null) loaded + live.toStreamingUiMessage() else loaded
                _draftRestore.value = drafts[conversationId] ?: ""
            } finally {
                if (loadingConversationId == conversationId) loadingConversationId = null
            }
        }
    }

    /** 分支激活选择：key = 用户分支组的父消息 id / 助手版本组的 versionKey；value = 选中消息 id。 */
    private val branchChoice = mutableMapOf<Long, Long>()

    /**
     * 27 轮：加载会话的「激活路径」——消息分叉树。
     * - 旧数据（parentId 全 null）退化为原线性逻辑（versionKey 组取最新）；
     * - 新数据按树走：用户分支组（编辑重发兄弟）与助手版本组（重新生成）各层选激活分支，
     *   分支间上下文完全隔离（激活路径 = 请求历史）；Token 统计仍按全会话累计（usage 表不动）。
     */
    private suspend fun loadActivePath(conversationId: String): List<UiMessage> {
        val all = conversationRepository.getMessages(conversationId)
        if (all.none { it.parentId != null }) return legacyLinearPath(all)
        val children = all.filter { it.parentId != null }.groupBy { it.parentId!! }
        val latestByKey = HashMap<Long, ChatMessage>()
        all.forEach { m ->
            val k = m.versionKey ?: return@forEach
            val cur = latestByKey[k]
            if (cur == null || m.version > cur.version) latestByKey[k] = m
        }
        val out = mutableListOf<UiMessage>()
        var enteredTree = false
        var lastKey: Long? = null
        for (m in all) {
            if (m.parentId != null) continue
            if (enteredTree) break // 进入树子链后，主线剩余部分（分叉前老链）不再追加
            if (m.role == MessageRole.USER) {
                out += m.toUi()
                lastKey = null
                val kids = children[m.id]
                if (!kids.isNullOrEmpty()) {
                    // 该用户消息下挂有树节点（新回复组 / 编辑分支）→ 进入树
                    out += replyGroupFrom(m.id, all, children)
                    enteredTree = true
                }
            } else {
                val k = m.versionKey
                if (k == null) {
                    out += m.toUi()
                    lastKey = null
                } else if (k != lastKey) {
                    lastKey = k
                    val chosen = branchChoice[k]?.let { id -> all.find { it.id == id } }
                        ?: latestByKey[k]
                        ?: continue
                    val groupSize = all.count { it.versionKey == k }
                    out += chosen.toUi(latestVersion = groupSize)
                    val userKids = children[chosen.id]?.filter { it.role == MessageRole.USER }
                    if (!userKids.isNullOrEmpty()) {
                        out += userBranchFrom(chosen.id, all, children)
                        enteredTree = true
                    }
                }
            }
        }
        return out
    }

    /** 旧数据线性退化：versionKey 组取最新（26 轮前的行为）。 */
    private fun legacyLinearPath(all: List<ChatMessage>): List<UiMessage> {
        val latestById = mutableMapOf<Long, ChatMessage>()
        for (m in all) {
            val k = m.versionKey ?: continue
            val cur = latestById[k]
            if (cur == null || m.version > cur.version) latestById[k] = m
        }
        val out = mutableListOf<UiMessage>()
        var lastKey: Long? = null
        for (m in all) {
            if (m.versionKey == null) {
                out += m.toUi()
                lastKey = null
            } else if (m.versionKey != lastKey) {
                lastKey = m.versionKey
                val latest = latestById[m.versionKey]
                if (latest != null) {
                    val maxV = all.count { it.versionKey == m.versionKey }
                    out += latest.toUi(latestVersion = maxV)
                }
            }
        }
        return out
    }

    /** 树递归：用户消息下的回复组（全量按 versionKey，激活选择生效）→ 回复下的用户分支 → 递归。 */
    private fun replyGroupFrom(
        userId: Long,
        all: List<ChatMessage>,
        children: Map<Long, List<ChatMessage>>,
    ): List<UiMessage> {
        val replies = all.filter { it.role == MessageRole.ASSISTANT && it.versionKey == userId }
        if (replies.isEmpty()) return emptyList()
        val chosen = branchChoice[userId]?.let { id -> replies.find { it.id == id } }
            ?: replies.maxByOrNull { it.version }
            ?: replies.first()
        val maxV = replies.maxOfOrNull { it.version } ?: chosen.version
        val out = mutableListOf(chosen.toUi(latestVersion = maxV))
        out += userBranchFrom(chosen.id, all, children)
        return out
    }

    /** 树递归：某消息下的用户兄弟分支组（编辑重发分叉），激活分支继续递归其回复组。 */
    private fun userBranchFrom(
        parentId: Long,
        all: List<ChatMessage>,
        children: Map<Long, List<ChatMessage>>,
    ): List<UiMessage> {
        val users = children[parentId]?.filter { it.role == MessageRole.USER } ?: return emptyList()
        if (users.isEmpty()) return emptyList()
        val activeUser = branchChoice[parentId]?.let { id -> users.find { it.id == id } }
            ?: users.maxByOrNull { it.id }
            ?: users.first()
        val out = mutableListOf(activeUser.toUi())
        out += replyGroupFrom(activeUser.id, all, children)
        return out
    }

    /** 重建激活路径并刷新 UI；[withUsage] = (目标消息, 数据) 用于切换后补 token 行显示。 */
    private suspend fun rebuildActivePath(withUsage: Pair<Int, ChatMessage>? = null) {
        val list = loadActivePath(_currentConversationId.value)
        val final = if (withUsage != null) {
            val (index, msg) = withUsage
            val i = list.indexOfFirst { it.dbId == msg.id }
            if (i >= 0) {
                val usage = msg.usageId?.let { tokenUsageRepository.getUsageById(it) }
                list.toMutableList().also {
                    it[i] = it[i].copy(
                        promptTokens = usage?.promptTokens,
                        completionTokens = usage?.completionTokens,
                    )
                }
            } else {
                list
            }
        } else {
            list
        }
        _messages.value = final
    }

    private fun ChatMessage.toUi(latestVersion: Int = version): UiMessage = UiMessage(
        role = role,
        text = content,
        reasoning = reasoning.orEmpty(),
        images = images,
        searchPages = searchPages,
        dbId = id,
        version = version,
        latestVersion = latestVersion,
        // 37 轮：Agent 工具调用轨迹随消息回显（重开 App 可回看完整执行过程）
        toolCalls = toolCalls,
        agentNote = agentNote,
        // 41 轮：步骤时间线随消息回显（旧消息 agentSteps 为空 → steps 空 → UI 走旧渲染）
        steps = agentSteps,
    )

    fun renameConversation(conversationId: String, title: String) {
        if (title.isBlank()) return
        viewModelScope.launch { conversationRepository.renameConversation(conversationId, title) }
    }

    /** 设置会话独立系统提示词（空串回退全局默认）。 */
    fun setConversationSystemPrompt(conversationId: String, prompt: String) {
        viewModelScope.launch {
            conversationRepository.setSystemPrompt(conversationId, prompt)
        }
    }

    /** 导出会话（format: "md" / "txt" / "json"）。成功后在 exportMessage 回传提示。 */
    private val _exportMessage = MutableStateFlow<String?>(null)
    val exportMessage: StateFlow<String?> = _exportMessage.asStateFlow()

    /**
     * 34 轮：会话导出改走 SAF（用户经系统文件选择器指定位置）——原先直写公共 Downloads
     * （File API），targetSdk 35 + scoped storage 下 Android 10+ 无权写入必失败，
     * Android 7-9 也因未声明存储权限失败，等于全机型不可用。
     */
    fun exportConversationTo(uri: android.net.Uri, conversationId: String, format: String) {
        viewModelScope.launch(Dispatchers.IO) {
            val conversation = conversations.value.firstOrNull { it.id == conversationId }
            val title = conversation?.title?.ifBlank { "conversation" } ?: "conversation"
            // 导出只包含每组最新版本的回复（不导出历史版本）
            val all = conversationRepository.getMessages(conversationId)
            val latestByKey = all.filter { it.versionKey != null }
                .groupBy { it.versionKey }
                .mapValues { (_, group) -> group.maxByOrNull { it.version }!! }
            val messages = all.filter { it.versionKey == null || latestByKey[it.versionKey]?.id == it.id }
            val content = when (format) {
                // 22 轮：会话导出 JSON（与模式导出同一格式，导入端通用）
                "json" -> buildConversationJson(conversation, messages)
                else -> buildExportContent(title, messages, markdown = format == "md")
            }
            runCatching {
                appContext.contentResolver.openOutputStream(uri)?.use { out ->
                    out.write(content.toByteArray(Charsets.UTF_8))
                } ?: throw java.io.IOException(com.bamboomosaic.llmchat.feature.chat.i18n.stringsFor(settings.value.language).writeFileFailed)
            }.onSuccess {
                _exportMessage.value = exportSuccessLabel
            }.onFailure { e ->
                _exportMessage.value = e.message ?: "export failed"
            }
        }
    }

    /**
     * 22 轮：会话导出 JSON——复用模式导出（app/llmchat-mode v2）的载荷结构，
     * 字段与「灰色模式按钮 → 导出」完全一致，导入端无需区分来源。
     */
    private fun buildConversationJson(
        conversation: com.bamboomosaic.llmchat.core.domain.Conversation?,
        messages: List<ChatMessage>,
    ): String {
        val modeId = conversation?.modeId ?: "custom"
        val modeName = com.bamboomosaic.llmchat.core.domain.ChatModes.find(
            modeId, settings.value.language,
        ).localized(settings.value.language).modeName
        val obj = org.json.JSONObject()
        obj.put("app", "llmchat-mode")
        obj.put("version", 2)
        obj.put("modeId", modeId)
        obj.put("modeName", modeName)
        obj.put("userPrompt", conversation?.userPrompt?.trim().orEmpty())
        obj.put("roleplayParenRule", settings.value.roleplayParenRule)
        obj.put(
            "conversation",
            org.json.JSONArray().apply {
                messages.forEach { m ->
                    put(
                        org.json.JSONObject()
                            .put("role", m.role.name)
                            .put("text", m.content)
                            .putOpt("reasoning", m.reasoning?.takeIf { it.isNotBlank() }),
                    )
                }
            },
        )
        return obj.toString(2)
    }

    fun clearExportMessage() {
        _exportMessage.value = null
    }

    private val exportSuccessLabel: String
        get() = when (settings.value.language) {
            AppLanguage.SIMPLIFIED_CHINESE -> "已导出到"
            AppLanguage.TRADITIONAL_CHINESE -> "已匯出到"
            AppLanguage.ENGLISH -> "Exported to"
        }

    private fun sanitizeFileName(name: String): String =
        name.replace(Regex("[\\\\/:*?\"<>|]"), "_").take(50)

    private fun buildExportContent(title: String, messages: List<ChatMessage>, markdown: Boolean): String {
        val sb = StringBuilder()
        if (markdown) {
            sb.appendLine("# $title")
            sb.appendLine()
        } else {
            sb.appendLine(title)
            sb.appendLine()
        }
        messages.forEach { msg ->
            when (msg.role) {
                MessageRole.SYSTEM -> {
                    sb.appendLine(if (markdown) "### System" else "[System]")
                    sb.appendLine(msg.content)
                }
                MessageRole.USER -> {
                    sb.appendLine(if (markdown) "### User" else "[User]")
                    // 图片以占位符标注，不导出二进制内容
                    if (msg.images.isNotEmpty()) {
                        msg.images.forEach { sb.appendLine(if (markdown) "![图片]" else "[图片]") }
                    }
                    sb.appendLine(msg.content)
                }
                MessageRole.ASSISTANT -> {
                    sb.appendLine(if (markdown) "### Assistant" else "[Assistant]")
                    if (!msg.reasoning.isNullOrBlank()) {
                        sb.appendLine(if (markdown) "> 思考：${msg.reasoning}" else "思考：${msg.reasoning}")
                    }
                    sb.appendLine(msg.content)
                }
                // 37 轮：TOOL 角色不持久化（工具结果并入助手消息），此处仅为穷举兜底
                MessageRole.TOOL -> {
                    sb.appendLine(if (markdown) "### Tool" else "[Tool]")
                    sb.appendLine(msg.content)
                }
            }
            sb.appendLine()
        }
        return sb.toString()
    }

    /** 归档会话：从侧边栏移到「恢复对话」。 */
    fun archiveConversation(conversationId: String) {
        viewModelScope.launch {
            conversationRepository.setArchived(conversationId, true)
            // 归档的是当前会话时，切到一个新会话，避免停留在已归档内容上
            if (conversationId == _currentConversationId.value) {
                newConversation()
            }
        }
    }

    /** 从「恢复对话」里恢复到侧边栏。 */
    fun restoreConversation(conversationId: String) {
        viewModelScope.launch { conversationRepository.setArchived(conversationId, false) }
    }

    /** 永久删除会话及其消息（不可恢复）。 */
    fun deleteConversationPermanently(conversationId: String) {
        if (agentCoordinator.isRunning(conversationId)) {
            agentCoordinator.stopRun(conversationId)
        }
        viewModelScope.launch {
            conversationRepository.deleteConversation(conversationId)
            drafts.remove(conversationId)
            settingsRepository.setDraft(conversationId, "")
            if (conversationId == _currentConversationId.value) {
                newConversation()
            }
        }
    }

    // ---- 多套 API 配置管理 ----

    /** 聊天页切换当前配置（仅影响后续请求）。 */
    fun selectConfig(id: Long) {
        viewModelScope.launch {
            configRepository.select(id)
            // 63 轮：选中云端模型 = 回云端——关本地分流开关并卸载已加载引擎（2~4GB 常驻不可取）
            if (settings.value.localLlmEnabled) {
                settingsRepository.setLocalLlmEnabled(false)
            }
            runCatching {
                if (localLlmEngine.get().loadedModelId.value != null) {
                    localLlmEngine.get().unload()
                }
            }
        }
    }

    fun saveConfig(config: ApiConfig) {
        viewModelScope.launch { configRepository.save(config) }
    }

    /**
     * 56 轮：设置当前 API 配置的思考强度（模型菜单子菜单选择；null = 跟随默认）。
     * 传 apiKey = "" 安全：ConfigRepositoryImpl.save 对已有配置（id != 0）空 Key
     * 不覆盖已存密文（34 轮守卫，原密文回填后再 update）。
     */
    fun setConfigThinkingEffort(effort: String?) {
        val cfg = currentConfig.value ?: return
        viewModelScope.launch { configRepository.save(cfg.copy(thinkingEffort = effort, apiKey = "")) }
    }

    fun deleteConfig(id: Long) {
        viewModelScope.launch { configRepository.delete(id) }
    }

    fun setDefaultConfig(id: Long) {
        viewModelScope.launch { configRepository.setDefault(id) }
    }

    fun seedConfigs() {
        viewModelScope.launch { configRepository.ensureSeeded() }
    }

    fun setSystemPrompt(value: String) {
        viewModelScope.launch { settingsRepository.setSystemPrompt(value) }
    }

    fun setModel(value: String) {
        viewModelScope.launch { settingsRepository.setModel(value) }
    }

    fun setBaseUrl(value: String) {
        viewModelScope.launch { settingsRepository.setBaseUrl(value) }
    }

    fun setApiKey(value: String) {
        viewModelScope.launch { settingsRepository.setApiKey(value) }
    }

    fun setProvider(providerId: String) {
        viewModelScope.launch { settingsRepository.setProvider(providerId) }
    }

    fun setThemeMode(mode: ThemeMode) {
        viewModelScope.launch { settingsRepository.setThemeMode(mode) }
    }

    fun setLanguage(language: AppLanguage) {
        viewModelScope.launch { settingsRepository.setLanguage(language) }
    }

    fun setThinkingEnabled(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setThinkingEnabled(enabled) }
    }

    fun setSearchEnabled(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setSearchEnabled(enabled) }
    }

    // ===== 37 轮：Agent 设置 =====

    fun setAgentEnabled(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setAgentEnabled(enabled) }
    }

    /** 56/58 轮：有头浏览器开关（开启后 agent 的 browser_read 路由到可见 WebView 实时执行）。 */
    fun setHeadedBrowserEnabled(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setHeadedBrowserEnabled(enabled) }
    }

    /** 61 轮：有头浏览器自动弹出开关（默认关——不弹出时经「浏览器」chip 手动调出）。 */
    fun setHeadedBrowserAutoShow(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setHeadedBrowserAutoShow(enabled) }
    }

    /** 60 轮：按钮点击震动反馈开关（偏好设置页）。 */
    fun setHapticFeedbackEnabled(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setHapticFeedbackEnabled(enabled) }
    }

    // ===== 62 轮：本地 LLM =====

    /** 本地引擎是否已生效（开关开 + 已选模型 + 已加载）——Agent 门禁与状态徽标共用。 */
    fun isLocalEngineActive(): Boolean = runCatching {
        settings.value.localLlmEnabled &&
            settings.value.localLlmModelId == localLlmEngine.get().loadedModelId.value &&
            localLlmEngine.get().loadedModelId.value != null
    }.getOrDefault(false)

    /** 本地模型注册表（导入记录；文件状态由 UI 层即时核对）。 */
    val localModels: StateFlow<List<com.bamboomosaic.llmchat.core.domain.LocalModelInfo>> =
        settingsRepository.observeLocalModels()
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    /** 设备是否支持本地引擎（ABI 预判；不支持时设置页隐藏本地入口）。 */
    val localEngineSupported: Boolean = runCatching { localLlmEngine.get().isSupported() }.getOrDefault(false)

    /** 本地引擎状态流（加载中/就绪/生成中/错误）。 */
    val localEngineState: StateFlow<com.bamboomosaic.llmchat.core.domain.LocalEngineState> =
        localLlmEngine.get().state

    /** 本地引擎已加载模型 id。 */
    val localLoadedModelId: StateFlow<String?> = localLlmEngine.get().loadedModelId

    /** 本地引擎已加载模型信息。 */
    val localLoadedModel: StateFlow<com.bamboomosaic.llmchat.core.domain.LocalModelInfo?> =
        localLlmEngine.get().loadedModel

    /** 本地分流开关（StateFlow 化，设置页 Switch 用）。 */
    val localLlmEnabled: StateFlow<Boolean> = settings
        .map { it.localLlmEnabled }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

    /** 当前选中的本地模型 id（StateFlow 化）。 */
    val localLlmModelId: StateFlow<String> = settings
        .map { it.localLlmModelId }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), "")

    // 64 轮：62 轮的 localLlmContextSize 全局 StateFlow 移除——上下文/线程在 LocalModelInfo
    // 逐模型管理（编辑对话框读写注册表；列表/菜单/按钮经注册表流自动刷新）

    /** 本地模型导入进行态（null = 空闲）。 */
    sealed interface LocalImportState {
        data class Copying(val copiedBytes: Long, val totalBytes: Long) : LocalImportState
        data class Done(val displayName: String) : LocalImportState
    }

    private val _localImportState = MutableStateFlow<LocalImportState?>(null)
    val localImportState: StateFlow<LocalImportState?> = _localImportState.asStateFlow()

    private var localImportJob: kotlinx.coroutines.Job? = null

    /** SAF 导入本地模型（复制→校验→注册；取消/失败自动清理半成品文件）。 */
    fun importLocalModel(uri: android.net.Uri) {
        if (localImportJob?.isActive == true) return
        localImportJob = viewModelScope.launch {
            _localImportState.value = LocalImportState.Copying(0, -1)
            try {
                val model = localModelStore.importModel(uri) { copied, total ->
                    _localImportState.value = LocalImportState.Copying(copied, total)
                }
                _localImportState.value = LocalImportState.Done(model.displayName)
            } catch (e: kotlinx.coroutines.CancellationException) {
                _localImportState.value = null
                throw e
            } catch (e: com.bamboomosaic.llmchat.core.domain.LocalLlmException) {
                _localImportState.value = null
                _error.value = ApiError(ApiError.Kind.UNKNOWN, localLlmErrorHint(e, settings.value))
            } catch (e: Exception) {
                _localImportState.value = null
                _error.value = ApiError(
                    ApiError.Kind.UNKNOWN,
                    when (settings.value.language) {
                        AppLanguage.TRADITIONAL_CHINESE -> "本地模型導入失敗：${e.message?.take(120)}"
                        AppLanguage.ENGLISH -> "Local model import failed: ${e.message?.take(120)}"
                        else -> "本地模型导入失败：${e.message?.take(120)}"
                    },
                )
            }
        }
    }

    /** 取消进行中的导入（已复制半文件由 LocalModelStore 回滚删除）。 */
    fun cancelLocalImport() {
        localImportJob?.cancel()
        localImportJob = null
        _localImportState.value = null
    }

    /** 导入完成态消费（UI 展示成功提示后调用复位）。 */
    fun clearLocalImportDone() {
        if (_localImportState.value is LocalImportState.Done) _localImportState.value = null
    }

    fun setLocalLlmEnabled(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.setLocalLlmEnabled(enabled)
            // 63 轮：关开关 = 回云端——卸载已加载引擎释放内存（管理页手动卸载仍可用）
            if (!enabled) {
                runCatching {
                    if (localLlmEngine.get().loadedModelId.value != null) {
                        localLlmEngine.get().unload()
                    }
                }
            }
        }
    }

    /** 62 轮：管理页选择模型（只写 id，不改开关——开关由页面独立控制）。 */
    fun selectLocalModel(id: String) {
        viewModelScope.launch { settingsRepository.setLocalLlmModelId(id) }
    }

    /**
     * 63 轮：模型菜单选中本地模型 = 明确意图——写 id 并置 localLlmEnabled=true；
     * 实际加载在发送时由 DefaultLocalChatRouter 按需装载（管理页手动加载保留作预热）。
     */
    fun selectLocalModelFromMenu(id: String) {
        viewModelScope.launch {
            settingsRepository.setLocalLlmModelId(id)
            settingsRepository.setLocalLlmEnabled(true)
        }
    }

    /**
     * 64 轮：编辑模型（改名/上下文覆盖/线程数）——写注册表，模型列表/菜单/触发按钮
     * 经注册表流自动刷新；上下文/线程改动后需重新加载生效（UI 提示）。
     */
    fun updateLocalModel(id: String, displayName: String, ctxOverride: Int?, threads: Int?) {
        viewModelScope.launch {
            runCatching { localModelStore.updateModelParams(id, displayName, ctxOverride, threads) }
                .onFailure { e ->
                    _error.value = ApiError(
                        ApiError.Kind.UNKNOWN,
                        e.message?.take(120) ?: e.javaClass.simpleName,
                    )
                }
        }
    }

    /**
     * 64 轮补：保存高级 JSON 参数（UI 层 LocalAdvancedParams.validate 已过保存门禁，
     * 此处原样写注册表；已加载模型的生效要重新加载，Toast 由 UI 层提示）。
     */
    fun updateAdvancedParams(id: String, json: String) {
        viewModelScope.launch {
            runCatching { localModelStore.updateAdvancedParams(id, json) }
                .onFailure { e ->
                    _error.value = ApiError(
                        ApiError.Kind.UNKNOWN,
                        e.message?.take(120) ?: e.javaClass.simpleName,
                    )
                }
        }
    }

    /** 加载当前选中的本地模型（幂等；失败透出三语横幅）。 */
    fun loadLocalModel() {
        viewModelScope.launch {
            val model = localModels.value.firstOrNull {
                it.id == settings.value.localLlmModelId
            } ?: localModels.value.firstOrNull() ?: return@launch
            runCatching {
                // 64 轮：上下文/线程逐模型；64 轮补：高级 JSON n_ctx/n_threads 覆盖简单字段
                //（LocalAdvancedParams 单一口径，与按需装载路由/内存预检一致）
                localLlmEngine.get().load(
                    model,
                    com.bamboomosaic.llmchat.core.localllm.LocalAdvancedParams.contextSizeOverride(model),
                    com.bamboomosaic.llmchat.core.localllm.LocalAdvancedParams.threadsOverride(model),
                )
            }
                .onFailure { e ->
                    _error.value = ApiError(
                        ApiError.Kind.UNKNOWN,
                        if (e is com.bamboomosaic.llmchat.core.domain.LocalLlmException) {
                            localLlmErrorHint(e, settings.value)
                        } else {
                            e.message?.take(120) ?: e.javaClass.simpleName
                        },
                    )
                }
        }
    }

    /** 卸载本地模型（生成中先请求取消）。 */
    fun unloadLocalModel() {
        viewModelScope.launch { runCatching { localLlmEngine.get().unload() } }
    }

    /** 删除本地模型（文件 + 注册表；是当前选中时清空选择并关分流）。 */
    fun deleteLocalModel(id: String) {
        viewModelScope.launch {
            runCatching { localModelStore.deleteModel(id) }
                .onFailure { e ->
                    _error.value = ApiError(
                        ApiError.Kind.UNKNOWN,
                        e.message?.take(120) ?: e.javaClass.simpleName,
                    )
                }
        }
    }

    /** 62 轮：设备能力快照（模型管理页「设备状态」卡数据源）。 */
    data class LocalDeviceStatus(
        val totalRamBytes: Long = 0,
        val availableRamBytes: Long = 0,
        val freeStorageBytes: Long = 0,
        val cpuAbi: String = "",
        /** 64 轮：SoC 型号（Build.SOC_MODEL → ro.soc.model → ro.board.platform；空 = 未知）。 */
        val socModel: String = "",
        /** 64 轮：当前选中模型的预估内存（体积×1.25 + KV@有效上下文；0 = 无选中/估算缺失）。 */
        val estimatedRamBytes: Long = 0,
        /** 注册表里文件已丢失的模型 id（UI 红字提示）。 */
        val missingFileIds: List<String> = emptyList(),
    )

    /**
     * 构建设备状态快照（ChatScreen 对 localModels remember 调用，避免每帧读 StatFs/getprop）。
     * selectedModelId 用于「当前选中模型」相关行（64 轮：预估内存按其有效上下文含 KV 分项）。
     */
    fun localDeviceStatusSnapshot(
        models: List<com.bamboomosaic.llmchat.core.domain.LocalModelInfo>,
        selectedModelId: String = "",
    ): LocalDeviceStatus = runCatching {
        val store = localModelStore
        val selected = models.firstOrNull { it.id == selectedModelId }
        // 64 轮补：有效上下文含高级 JSON n_ctx 覆盖（与加载预检同口径）
        val effectiveCtx = selected?.let {
            com.bamboomosaic.llmchat.core.localllm.LocalAdvancedParams.effectiveContextOf(it)
        } ?: 0
        LocalDeviceStatus(
            totalRamBytes = store.totalRamBytes(),
            availableRamBytes = store.availableRamBytes(),
            freeStorageBytes = store.freeStorageBytes(),
            cpuAbi = store.cpuAbi(),
            socModel = store.socModel(),
            estimatedRamBytes = selected?.let { store.estimateRamBytes(it, effectiveCtx) } ?: 0L,
            missingFileIds = models.filter { !store.fileExists(it) }.map { it.id },
        )
    }.getOrDefault(LocalDeviceStatus())

    /** 62 轮：本地引擎异常 → 三语分类文案（横幅/导入失败共用）。 */
    private fun localLlmErrorHint(
        e: com.bamboomosaic.llmchat.core.domain.LocalLlmException,
        settings: AppSettings,
    ): String {
        val s = com.bamboomosaic.llmchat.feature.chat.i18n.stringsFor(settings.language)
        val detail = e.message?.take(100)
        return when (e.kind) {
            com.bamboomosaic.llmchat.core.domain.LocalLlmErrorKind.LOAD_FAILED ->
                s.localErrLoadFailed + (detail?.let { "：$it" } ?: "")
            com.bamboomosaic.llmchat.core.domain.LocalLlmErrorKind.UNSUPPORTED_ARCH ->
                s.localErrUnsupportedArch + (detail?.let { "：$it" } ?: "")
            com.bamboomosaic.llmchat.core.domain.LocalLlmErrorKind.CONTEXT_OVERFLOW -> s.localErrContextOverflow
            com.bamboomosaic.llmchat.core.domain.LocalLlmErrorKind.OUT_OF_MEMORY -> s.localErrOutOfMemory
            com.bamboomosaic.llmchat.core.domain.LocalLlmErrorKind.MODEL_FILE_MISSING -> s.localErrFileMissing
            com.bamboomosaic.llmchat.core.domain.LocalLlmErrorKind.CANCELLED -> s.localErrCancelled
            else -> s.localErrUnknown + (detail?.let { "：$it" } ?: "")
        }
    }

    fun setAgentMaxIterations(value: Int) {
        viewModelScope.launch { settingsRepository.setAgentMaxIterations(value) }
    }

    /** 19 轮：用户称呼（其他设置页，留空不注入）。 */
    fun setUserNickname(value: String) {
        viewModelScope.launch { settingsRepository.setUserNickname(value) }
    }

    // ===== 27 轮：语音朗读（DeepSeek TTS）=====

    /** 朗读状态：空闲 / 合成中 / 播放中（携带消息 dbId，用于按钮态）。 */
    sealed interface TtsState {
        data object Idle : TtsState
        data class Loading(val messageId: Long) : TtsState
        data class Playing(val messageId: Long) : TtsState
    }

    private val _ttsState = MutableStateFlow<TtsState>(TtsState.Idle)
    val ttsState: StateFlow<TtsState> = _ttsState.asStateFlow()

    /** 合成失败计数（UI 收集后弹 toast）。 */
    private val _ttsErrorTick = MutableStateFlow(0)
    val ttsErrorTick: StateFlow<Int> = _ttsErrorTick.asStateFlow()

    // ===== 28 轮：网络 / 429 自动重试 =====

    /** 重试状态（非空 = 正在重试）：当前第 attempt 次 / 上限 max。UI 显示横幅。 */
    data class RetryState(val attempt: Int, val max: Int)

    private val _retryState = MutableStateFlow<RetryState?>(null)
    val retryState: StateFlow<RetryState?> = _retryState.asStateFlow()

    /** 最近一次失败的具体原因（null=无；UI 优先展示它，否则用通用文案）。 */
    private val _ttsErrorMessage = MutableStateFlow<String?>(null)
    val ttsErrorMessage: StateFlow<String?> = _ttsErrorMessage.asStateFlow()

    private var audioTrack: android.media.AudioTrack? = null
    private var mediaPlayer: android.media.MediaPlayer? = null
    private var ttsWavFile: java.io.File? = null
    private var ttsSeq = 0

    override fun onCleared() {
        stopTts()
        super.onCleared()
    } // 防竞态：停止/新请求后，旧的在途响应直接丢弃

    /** 点击消息行喇叭：未在播=合成并播放；正在合成/播放同一条=停止。 */
    fun toggleTts(messageId: Long, text: String) {
        android.util.Log.d("LLMChatTTS", "toggleTts id=$messageId len=${text.length}")
        when (val st = _ttsState.value) {
            is TtsState.Loading -> if (st.messageId == messageId) return stopTts()
            is TtsState.Playing -> if (st.messageId == messageId) return stopTts()
            TtsState.Idle -> {}
        }
        stopTts()
        // 29 轮：按引擎取客户端/key/音色/截断——qwen、glm 的 key 来自对应供应商的已保存配置
        val st = settings.value
        val client: com.bamboomosaic.llmchat.core.network.TtsClient
        val key: String
        val voice: String
        val clipLimit: Int
        when (st.ttsProvider) {
            "qwen" -> {
                val cfg = apiConfigs.value.firstOrNull { isQwenConfig(it) && it.apiKey.isNotBlank() }
                if (cfg == null) {
                    return notifyTtsMissing("请先在设置中添加通义千问 API 配置并填写 Key，才能使用千问朗读")
                }
                client = qwenTtsClient
                key = cfg.apiKey
                voice = st.ttsVoiceQwen
                clipLimit = QWEN_TTS_CLIP
            }
            "glm" -> {
                val cfg = apiConfigs.value.firstOrNull { isGlmConfig(it) && it.apiKey.isNotBlank() }
                if (cfg == null) {
                    return notifyTtsMissing("请先在设置中添加智谱 GLM API 配置并填写 Key，才能使用 GLM 朗读")
                }
                client = glmTtsClient
                key = cfg.apiKey
                voice = st.ttsVoiceGlm
                clipLimit = GLM_TTS_CLIP
            }
            else -> {
                val cfg = currentConfig.value
                if (cfg == null || !isDeepSeekConfig(cfg)) {
                    return notifyTtsMissing("请先在设置中选择 DeepSeek API 配置，才能使用 DeepSeek 朗读")
                }
                client = ttsClient
                key = cfg.apiKey
                voice = st.ttsVoice
                clipLimit = DEEPSEEK_TTS_CLIP
            }
        }
        val clipped = text.take(clipLimit)
        val seq = ++ttsSeq
        _ttsState.value = TtsState.Loading(messageId)
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                client.synthesize(key, clipped, voice)
            }
            if (seq != ttsSeq) return@launch
            result.fold(
                onSuccess = { audio ->
                    // 34 轮：整段 PCM 写入 / WAV 落盘 + prepare 都移到 IO——原先在主线程执行，
                    // 长文本朗读（数千字 ≈ 数 MB PCM）会冻结 UI 乃至 ANR
                    when (audio) {
                        is com.bamboomosaic.llmchat.core.network.TtsAudio.Pcm ->
                            withContext(Dispatchers.IO) { playPcm(messageId, audio.bytes, seq) }
                        is com.bamboomosaic.llmchat.core.network.TtsAudio.Wav ->
                            withContext(Dispatchers.IO) { playWav(messageId, audio.bytes, seq) }
                    }
                },
                onFailure = {
                    android.util.Log.d("LLMChatTTS", "tts failed: ${it.message}")
                    if (seq == ttsSeq) {
                        _ttsState.value = TtsState.Idle
                        // 51 轮：通用文案为前缀 + 服务端真实原因前 120 字（TTS 客户端已把状态码
                        // 映射为可读提示，如余额不足/并发超限），原先只递增 tick 报通用文案
                        _ttsErrorMessage.value =
                            "语音合成失败：" + (it.message?.take(120) ?: it.javaClass.simpleName)
                        _ttsErrorTick.value++
                    }
                },
            )
        }
    }

    /**
     * 27 轮修正：用 AudioTrack 直接播 PCM（24kHz 16bit mono）。
     * 之前 MediaPlayer 播流式 WAV 因长度头不标准 prepare 失败（status=0x1）。
     */
    private fun playPcm(messageId: Long, pcm: ByteArray, seq: Int) {
        stopTtsLocked()
        val sampleRate = 24000
        val minBuf = android.media.AudioTrack.getMinBufferSize(
            sampleRate,
            android.media.AudioFormat.CHANNEL_OUT_MONO,
            android.media.AudioFormat.ENCODING_PCM_16BIT,
        )
        val track = android.media.AudioTrack.Builder()
            .setAudioAttributes(
                android.media.AudioAttributes.Builder()
                    .setUsage(android.media.AudioAttributes.USAGE_MEDIA)
                    .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build(),
            )
            .setAudioFormat(
                android.media.AudioFormat.Builder()
                    .setEncoding(android.media.AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(sampleRate)
                    .setChannelMask(android.media.AudioFormat.CHANNEL_OUT_MONO)
                    .build(),
            )
            .setTransferMode(android.media.AudioTrack.MODE_STATIC)
            .setBufferSizeInBytes(maxOf(minBuf, pcm.size))
            .build()
        try {
            val written = track.write(pcm, 0, pcm.size)
            check(written == pcm.size) { "AudioTrack 写入不完整: $written/${pcm.size}" }
            // 播完标记：帧数 = 16bit mono 字节数 / 2
            track.setNotificationMarkerPosition(pcm.size / 2)
            track.setPlaybackPositionUpdateListener(
                object : android.media.AudioTrack.OnPlaybackPositionUpdateListener {
                    override fun onMarkerReached(t: android.media.AudioTrack?) {
                        println("[LLMChatTTS] playback completed")
                        if (_ttsState.value is TtsState.Playing) stopTts()
                    }

                    override fun onPeriodicNotification(t: android.media.AudioTrack?) = Unit
                },
            )
            // 51 轮：启动前再校验 seq——写缓冲期间用户已点停止（ttsSeq 已变）时，停止路径不会
            // 置 Playing、marker 回调也不会触发 stopTts；若照常 play()，AudioTrack 播完即废弃
            // 且 UI 状态机定位不到它 → 直接释放并放弃启动
            if (seq != ttsSeq) {
                runCatching { track.release() }
                return
            }
            track.play()
            audioTrack = track
            println("[LLMChatTTS] playback started: ${pcm.size} bytes pcm")
            if (seq == ttsSeq) _ttsState.value = TtsState.Playing(messageId)
        } catch (e: Exception) {
            println("[LLMChatTTS] playback FAILED: " + e.javaClass.simpleName + ": " + e.message)
            runCatching { track.release() }
            _ttsErrorMessage.value = e.message
            _ttsState.value = TtsState.Idle
            _ttsErrorTick.value++
        }
    }

    /** 29 轮：TTS 引擎配置缺失时的明确提示（复用朗读失败 toast）。 */
    private fun notifyTtsMissing(hint: String) {
        _ttsErrorMessage.value = hint
        _ttsErrorTick.value++
    }

    /** 29 轮：当前 TTS 引擎是否就绪（对应供应商配置存在且 key 非空）——自动朗读与朗读按钮显隐共用。
     *  34 轮：改为 public——UI 朗读按钮原先只判 DeepSeek，选了千问/智谱引擎时按钮消失。 */
    fun ttsEngineReady(): Boolean = when (settings.value.ttsProvider) {
        "qwen" -> apiConfigs.value.any { isQwenConfig(it) && it.apiKey.isNotBlank() }
        "glm" -> apiConfigs.value.any { isGlmConfig(it) && it.apiKey.isNotBlank() }
        else -> isDeepSeekConfig(currentConfig.value)
    }

    /**
     * 29 轮：播放标准 WAV（Qwen/GLM）——写 cacheDir 临时文件交 MediaPlayer，
     * ttsSeq 防竞态；播完自动释放并清理临时文件。
     */
    private fun playWav(messageId: Long, wav: ByteArray, seq: Int) {
        stopTtsLocked()
        try {
            val file = java.io.File(appContext.cacheDir, "llmchat_tts.wav")
            file.writeBytes(wav)
            val player = android.media.MediaPlayer()
            player.setAudioAttributes(
                android.media.AudioAttributes.Builder()
                    .setUsage(android.media.AudioAttributes.USAGE_MEDIA)
                    .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build(),
            )
            player.setDataSource(file.absolutePath)
            player.setOnCompletionListener {
                println("[LLMChatTTS] wav playback completed")
                runCatching { it.release() }
                runCatching { file.delete() }
                if (_ttsState.value is TtsState.Playing) stopTts()
            }
            player.setOnErrorListener { mp, what, extra ->
                println("[LLMChatTTS] wav playback FAILED: what=$what extra=$extra")
                runCatching { mp.release() }
                runCatching { file.delete() }
                if (seq == ttsSeq) {
                    _ttsErrorMessage.value = "音频播放失败"
                    _ttsState.value = TtsState.Idle
                    _ttsErrorTick.value++
                }
                true
            }
            player.prepare()
            // 51 轮：启动前再校验 seq——竞态窗口内已点停止时 MediaPlayer 字段尚未登记，
            // 停止路径无法释放它 → 直接释放并删除临时文件，放弃启动
            if (seq != ttsSeq) {
                runCatching { player.release() }
                runCatching { file.delete() }
                return
            }
            player.start()
            mediaPlayer = player
            ttsWavFile = file
            println("[LLMChatTTS] wav playback started: ${wav.size} bytes")
            if (seq == ttsSeq) _ttsState.value = TtsState.Playing(messageId)
        } catch (e: Exception) {
            println("[LLMChatTTS] wav playback FAILED: " + e.javaClass.simpleName + ": " + e.message)
            _ttsErrorMessage.value = e.message
            _ttsState.value = TtsState.Idle
            _ttsErrorTick.value++
        }
    }

    /** 停止朗读并释放播放器（后台播完自动停；切换会话不主动打断）。 */
    fun stopTts() {
        ttsSeq++
        stopTtsLocked()
    }

    private fun stopTtsLocked() {
        audioTrack?.let { track ->
            runCatching { track.stop() }
            runCatching { track.release() }
        }
        audioTrack = null
        mediaPlayer?.let { player ->
            runCatching { player.stop() }
            runCatching { player.release() }
        }
        mediaPlayer = null
        runCatching { ttsWavFile?.delete() }
        ttsWavFile = null
        if (_ttsState.value != TtsState.Idle) _ttsState.value = TtsState.Idle
    }

    fun setTtsEnabled(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setTtsEnabled(enabled) }
    }

    fun setTtsVoice(voiceId: String) {
        viewModelScope.launch { settingsRepository.setTtsVoice(voiceId) }
    }

    /** 29 轮：TTS 朗读引擎切换（deepseek / qwen / glm）。 */
    fun setTtsProvider(providerId: String) {
        viewModelScope.launch { settingsRepository.setTtsProvider(providerId) }
    }

    /** 29 轮：通义千问音色。 */
    fun setTtsVoiceQwen(voiceId: String) {
        viewModelScope.launch { settingsRepository.setTtsVoiceQwen(voiceId) }
    }

    /** 29 轮：智谱 GLM 音色。 */
    fun setTtsVoiceGlm(voiceId: String) {
        viewModelScope.launch { settingsRepository.setTtsVoiceGlm(voiceId) }
    }

    /** 27 轮修正：自动朗读开关。 */
    fun setTtsAutoRead(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setTtsAutoRead(enabled) }
    }

    // ===== 45 轮：执行环境（SSH 主机管理 + Termux/SSH 连通性测试）=====

    /** SSH 主机列表（读出即明文；exec_ssh 别名查表与设置页管理共用）。 */
    val sshHosts: StateFlow<List<com.bamboomosaic.llmchat.core.domain.SshHostConfig>> =
        settingsRepository.observeSshHosts()
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    /** 保存（新增或更新）一台 SSH 主机；isDefault=true 时清掉其他主机默认标记，列表为空时第一台自动成默认。 */
    fun saveSshHost(host: com.bamboomosaic.llmchat.core.domain.SshHostConfig) {
        viewModelScope.launch {
            val list = settingsRepository.observeSshHosts().first().toMutableList()
            val s = com.bamboomosaic.llmchat.feature.chat.i18n.stringsFor(settings.value.language)
            // 50 轮兜底二次校验：alias 与其他主机重复 → 拒绝保存（UI 校验遗漏时防 exec_ssh
            // associate 查表后者覆盖前者、命令与凭据静默发往错误主机）
            if (list.any { it.id != host.id && it.alias == host.alias.trim() }) {
                _backupEvent.value = s.sshAliasDuplicate
                return@launch
            }
            val idx = list.indexOfFirst { it.id == host.id }
            var newHost = host
            if (host.isDefault) list.replaceAll { it.copy(isDefault = false) }
            if (idx >= 0) {
                list[idx] = newHost
            } else {
                if (list.isEmpty()) newHost = newHost.copy(isDefault = true)
                list.add(newHost)
            }
            settingsRepository.setSshHosts(list)
            _backupEvent.value = s.sshHostSaved(host.alias)
        }
    }

    /** 删除一台 SSH 主机（免二次确认；删默认主机后剩余主机均不再默认；同步清 TOFU 指纹锚定，删了重加的换钥路径可用）。 */
    fun deleteSshHost(id: String) {
        viewModelScope.launch {
            val victim = settingsRepository.observeSshHosts().first().firstOrNull { it.id == id } ?: return@launch
            com.bamboomosaic.llmchat.core.agent.tools.SshKnownHostsStore.forget(victim.host.lowercase(), victim.port)
            settingsRepository.setSshHosts(
                settingsRepository.observeSshHosts().first().filterNot { it.id == id },
            )
        }
    }

    /** 执行环境连通性测试回执（Termux / SSH 共用一个槽位，页面按最后触发对象回显；页面打开期间不清空）。 */
    private val _execEnvTestResult = MutableStateFlow<String?>(null)
    val execEnvTestResult: StateFlow<String?> = _execEnvTestResult.asStateFlow()

    /** 本机 Termux 连通性测试：经 RUN_COMMAND 跑一条 echo 验证整条链路。 */
    fun testTermux() {
        val s = com.bamboomosaic.llmchat.feature.chat.i18n.stringsFor(settings.value.language)
        viewModelScope.launch(Dispatchers.IO) {
            val result = runCatching {
                com.bamboomosaic.llmchat.core.agent.tools.ExecTermuxTool(appContext).execute(
                    """{"command":"echo llmchat_ok"}""",
                    com.bamboomosaic.llmchat.core.agent.ToolContext(
                        workspaceRoot = null,
                        sessionId = "exec_env_test",
                    ),
                )
            }.getOrNull()
            _execEnvTestResult.value = when {
                result == null -> s.sshTestFailed + "unexpected error"
                result.success -> s.sshTestOk
                else -> s.sshTestFailed + result.output
            }
        }
    }

    /** SSH 主机连通性测试（连接/认证握手，不执行命令）。 */
    fun testSshHost(host: com.bamboomosaic.llmchat.core.domain.SshHostConfig) {
        val s = com.bamboomosaic.llmchat.feature.chat.i18n.stringsFor(settings.value.language)
        viewModelScope.launch(Dispatchers.IO) {
            val (ok, msg) = com.bamboomosaic.llmchat.core.agent.tools.SshProbe.probe(
                host = host.host,
                port = host.port,
                username = host.username,
                password = host.password,
            )
            _execEnvTestResult.value = if (ok) s.sshTestOk else s.sshTestFailed + msg
        }
    }

    /** 拉起本机 Termux 应用（未安装或拉起失败均静默）。 */
    fun openTermux() {
        viewModelScope.launch {
            runCatching {
                appContext.packageManager.getLaunchIntentForPackage("com.termux")?.let { intent ->
                    intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                    appContext.startActivity(intent)
                }
            }
        }
    }

    // ===== 29 轮：一键导出 / 导入全量数据 =====

    /** 备份结果提示（一次性，UI 弹 toast 后消费）。 */
    private val _backupEvent = MutableStateFlow<String?>(null)
    val backupEvent: StateFlow<String?> = _backupEvent.asStateFlow()

    /** 导入完成信号（一次性）：true=成功（UI 弹重启确认）；false=失败（原因见 backupEvent）。 */
    private val _importDone = MutableStateFlow<Boolean?>(null)
    val importDone: StateFlow<Boolean?> = _importDone.asStateFlow()

    fun consumeBackupEvent() {
        _backupEvent.value = null
    }

    fun consumeImportDone() {
        _importDone.value = null
    }

    /** 导出全部数据（设置 + API 配置 + 会话 + 消息 + token 统计）到所选 SAF 文件。 */
    fun exportAllData(uri: android.net.Uri) {
        val s = com.bamboomosaic.llmchat.feature.chat.i18n.stringsFor(settings.value.language)
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val json = backupManager.export()
                    appContext.contentResolver.openOutputStream(uri)?.use { out ->
                        out.write(json.toByteArray(Charsets.UTF_8))
                    } ?: throw java.io.IOException(s.writeFileFailed)
                }
            }
            _backupEvent.value = result.fold(
                onSuccess = { s.backupExported },
                onFailure = { s.backupExportFailed + (it.message ?: "") },
            )
        }
    }

    /** 导入全量数据（全量替换）；完成经 importDone 通知，UI 据此提示重启生效。 */
    fun importAllData(uri: android.net.Uri) {
        val s = com.bamboomosaic.llmchat.feature.chat.i18n.stringsFor(settings.value.language)
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val text = appContext.contentResolver.openInputStream(uri)?.use { input ->
                        input.bufferedReader().readText()
                    } ?: throw java.io.IOException(s.backupImportReadFailed)
                    backupManager.import(text).getOrThrow()
                }
            }
            result.fold(
                onSuccess = { _importDone.value = true },
                onFailure = {
                    _backupEvent.value = s.backupImportFailed + (it.message ?: "")
                    _importDone.value = false
                },
            )
        }
    }

    // ===== 27 轮：会话流程图（平面树）=====

    /**
     * 流程图节点（递归树）：不展示正文，AI 节点标「第 N 次生成」、用户节点标内容摘要；
     * children = 同层兄弟分支（重新生成版本组 / 编辑重发用户分支），点击非激活分支切换。
     */
    data class FlowNodeUi(
        val messageId: Long,
        val isUser: Boolean,
        val label: String,
        val active: Boolean,
        val children: List<FlowNodeUi>,
    )

    private val _flowDiagram = MutableStateFlow<List<FlowNodeUi>?>(null)
    val flowDiagram: StateFlow<List<FlowNodeUi>?> = _flowDiagram.asStateFlow()

    /** 打开流程图面板时构建平面树：老主线（parent==null 的用户消息）作顶层，逐层挂分支。 */
    fun loadFlowDiagram() {
        viewModelScope.launch {
            val all = withContext(Dispatchers.IO) { conversationRepository.getMessages(_currentConversationId.value) }
            val activeIds = _messages.value.map { it.dbId }.toSet()
            val children = all.filter { it.parentId != null }.groupBy { it.parentId }
            val assistantByKey = all
                .filter { it.role == MessageRole.ASSISTANT && it.versionKey != null }
                .groupBy { it.versionKey!! }

            /** 28 轮修正：折叠 AI 节点——只渲染输入内容（用户节点）；每条分支末端（最后一条输出）保留半宽小方块。 */
            fun buildUserNode(
                m: ChatMessage,
                siblings: Int,
                branchIndex: Int,
            ): FlowNodeUi {
                val base = m.content.replace("\n", " ").trim()
                val prefix = if (siblings > 1) "改$branchIndex " else ""
                val label = if (prefix.isNotEmpty()) (prefix + base).take(11).ifBlank { "[图片]" }
                else base.take(10).ifBlank { "[图片]" }

                val sub = mutableListOf<FlowNodeUi>()
                // 该输入下的每个回复版本：无后续对话 = 分支末端半宽小方块；有后续 = 直接挂后续用户分支（继续递归）
                val group = assistantByKey[m.id].orEmpty()
                group.forEach { a ->
                    val kids = children[a.id].orEmpty().filter { it.role == MessageRole.USER }
                    if (kids.isEmpty()) {
                        // 分支末端：标「结果 N」（N = 该分支的生成序号）
                        sub += FlowNodeUi(
                            messageId = a.id,
                            isUser = false,
                            label = "结果 ${a.version}",
                            active = a.id in activeIds,
                            children = emptyList(),
                        )
                    } else {
                        kids.forEachIndexed { i, k ->
                            sub += buildUserNode(k, kids.size, if (kids.size > 1) i + 1 else 0)
                        }
                    }
                }
                // 输入本身的编辑重发分支（兄弟挂在同一父下，不会出现在 children[m.id]，此处只兜底主线外分支）
                return FlowNodeUi(
                    messageId = m.id,
                    isUser = true,
                    label = label,
                    active = m.id in activeIds,
                    children = sub,
                )
            }

            // 顶层 = 每条主线根输入一棵树（第一轮被编辑重发时为多根横排）
            val rootUsers = all.filter { it.role == MessageRole.USER && it.parentId == null }
            val topNodes = rootUsers.mapIndexed { i, r ->
                buildUserNode(r, rootUsers.size, if (rootUsers.size > 1) i + 1 else 0)
            }
            _flowDiagram.value = topNodes
        }
    }

    /** 关闭流程图面板时清空数据。 */
    fun dismissFlowDiagram() {
        _flowDiagram.value = null
    }

    /** 27 轮：流程图分支点击——用户分支按父组 / 助手按版本组记录激活，重建整条路径。 */
    fun selectBranch(messageId: Long) {
        viewModelScope.launch {
            val msg = withContext(Dispatchers.IO) { conversationRepository.getMessageById(messageId) }
                ?: return@launch
            val key = if (msg.role == MessageRole.USER) {
                msg.parentId ?: return@launch
            } else {
                msg.versionKey ?: return@launch
            }
            branchChoice[key] = messageId
            rebuildActivePath()
            loadFlowDiagram() // 面板高亮同步刷新
        }
    }

    /** 32 轮：导出本地崩溃日志（最近 5 条拼合）到所选 SAF 文件。 */
    fun exportCrashLogs(uri: android.net.Uri) {
        val s = com.bamboomosaic.llmchat.feature.chat.i18n.stringsFor(settings.value.language)
        viewModelScope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    val dir = java.io.File(appContext.filesDir, "crash")
                    val files = dir.listFiles()?.sortedByDescending { it.name }.orEmpty()
                    val text = if (files.isEmpty()) {
                        "no crash logs"
                    } else {
                        files.joinToString("\n\n========\n\n") { it.readText() }
                    }
                    appContext.contentResolver.openOutputStream(uri)?.use { out ->
                        out.write(text.toByteArray(Charsets.UTF_8))
                    } ?: throw java.io.IOException(s.writeFileFailed)
                }.isSuccess
            }
            // 35 轮修正：成功失败都给回执（原先静默，用户不知是否导出成功）
            _backupEvent.value = if (ok) s.crashExported else s.crashExportFailed
        }
    }

    // ===== 40 轮：导出当前工作区（整目录 zip → SAF）=====

    /**
     * 导出当前会话绑定的工作区（回退全局默认 / 私有根下第一个工作区）为 zip 写入所选 SAF 文件。
     * 条目为相对路径；空目录跳过；完成经 backupEvent 回执成功/失败（复用 exportAllData 模式）。
     */
    fun exportWorkspace(uri: android.net.Uri) {
        val s = com.bamboomosaic.llmchat.feature.chat.i18n.stringsFor(settings.value.language)
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val conversationId = _currentConversationId.value
                    val bound = settingsRepository.observeAgentWorkspaceFor(conversationId).first()
                    val global = settingsRepository.observeAgentWorkspace().first()
                    val root = resolveWorkspacesRoot()
                    val name = bound?.takeIf { it.isNotBlank() }
                        ?: global.takeIf { it.isNotBlank() }
                        ?: root.listFiles { f -> f.isDirectory }
                            ?.map { it.name }?.sorted()?.firstOrNull()
                        ?: throw java.io.IOException(s.agentWorkspaceNone)
                    val dir = WorkspaceFileManager.resolveWorkspaceDir(root, name)
                    if (dir == null || !dir.isDirectory) throw java.io.IOException(s.agentWorkspaceNone)
                    appContext.contentResolver.openOutputStream(uri)?.use { out ->
                        WorkspaceFileManager.exportWorkspaceToStream(root, name, out)
                    } ?: throw java.io.IOException(s.writeFileFailed)
                }
            }
            _backupEvent.value = result.fold(
                onSuccess = { s.workspaceExportDone },
                onFailure = { s.workspaceExportFailed + (it.message ?: "") },
            )
        }
    }

    /** 20 轮：聊天页自定义背景图（应用内路径；空串 = 默认背景）。 */
    fun setBackgroundImage(path: String) {
        viewModelScope.launch { settingsRepository.setBackgroundImageUri(path) }
    }

    /** 36 轮：选择背景图后经 VM 拷贝入私有目录（原先在弹窗里用脱管协程拷贝，
     *  回调落在已取消的旧作用域时静默丢弃；失败提示走三语）。 */
    fun importBackgroundImage(uri: android.net.Uri) {
        viewModelScope.launch {
            val dest = java.io.File(appContext.filesDir, "chat_background.jpg")
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    appContext.contentResolver.openInputStream(uri)?.use { input ->
                        dest.outputStream().use { output -> input.copyTo(output) }
                    } ?: throw java.io.IOException("empty stream")
                    true
                }.getOrDefault(false)
            }
            if (ok) {
                setBackgroundImage(dest.absolutePath)
            } else {
                showAppToast(
                    when (settings.value.language) {
                        AppLanguage.TRADITIONAL_CHINESE -> "背景圖片儲存失敗"
                        AppLanguage.ENGLISH -> "Failed to save background image"
                        else -> "背景图保存失败"
                    },
                )
            }
        }
    }

    /** 31 轮：选择预设流光背景（空串 = 无预设，回退自定义图片或默认背景）。 */
    fun setBackgroundPreset(id: String) {
        viewModelScope.launch { settingsRepository.setBackgroundPreset(id) }
    }

    /** 20 轮：UI 配色预设（default / ocean / forest / ember）。 */
    fun setColorPreset(preset: String) {
        viewModelScope.launch { settingsRepository.setColorPreset(preset) }
    }

    /** 23 轮：跟随系统明暗开关（开启时在浅色/深色两组预设间自动切换）。 */
    fun setFollowSystemTheme(value: Boolean) {
        viewModelScope.launch { settingsRepository.setFollowSystemTheme(value) }
    }

    /** 23 轮：手动压缩摘要字数上限（100~1024）。 */
    fun setCompressSummaryLimit(value: Int) {
        viewModelScope.launch { settingsRepository.setCompressSummaryLimit(value) }
    }

    /** 25 轮：玻璃材质档位（0 关 / 1 半透明 / 2 毛玻璃）。 */
    fun setGlassLevel(value: Int) {
        viewModelScope.launch { settingsRepository.setGlassLevel(value) }
    }

    /** 24 轮：置顶 / 取消置顶会话。 */
    fun togglePinned(conversationId: String) {
        viewModelScope.launch {
            conversations.value.firstOrNull { it.id == conversationId }?.let {
                conversationRepository.setPinned(conversationId, !it.pinned)
            }
        }
    }

    /**
     * 22 轮：取最新发布版 APK 直链后直接跳浏览器下载。
     * 系统下载器在部分机型/网络下无法连 GitHub（一直 0 进度），浏览器下载更可靠。
     * 取直链失败回退浏览器打开 Releases 页手动下载。
     */
    fun downloadLatestApk() {
        showAppToast(
            when (settings.value.language) {
                AppLanguage.TRADITIONAL_CHINESE -> "正在獲取最新版本…"
                AppLanguage.ENGLISH -> "Checking for the latest version…"
                else -> "正在获取最新版本…"
            },
        )
        viewModelScope.launch {
            val url = runCatching { chatRepository.latestApkDownloadUrl() }.getOrNull()
            openInBrowser(
                url?.takeIf { it.isNotBlank() }
                    ?: "https://github.com/BambooMosaic/LLMChatMobile/releases/latest",
            )
        }
    }

    /** 主线程弹 Toast。 */
    private fun showAppToast(message: String) {
        android.os.Handler(android.os.Looper.getMainLooper()).post {
            android.widget.Toast.makeText(appContext, message, Toast.LENGTH_SHORT).show()
        }
    }

    /** 20 轮：浏览器打开链接（下载兜底入口）。 */
    private fun openInBrowser(url: String) {
        runCatching {
            val intent = android.content.Intent(
                android.content.Intent.ACTION_VIEW,
                android.net.Uri.parse(url),
            ).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
            appContext.startActivity(intent)
        }
    }

    fun setDefaultModeId(modeId: String) {
        viewModelScope.launch { settingsRepository.setDefaultModeId(modeId) }
    }

    fun setContextInjectionEnabled(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setContextInjectionEnabled(enabled) }
    }

    fun setTokenSavingLevel(level: Int) {
        viewModelScope.launch { settingsRepository.setTokenSavingLevel(level) }
    }

    fun setRoleplayParenRule(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setRoleplayParenRule(enabled) }
    }

    /**
     * 实际生效的单次输出上限。
     * 省 Token 档位：1=质量 16384 / 2=中等 8192 / 3=最大 4096；
     * 豁免模式（代码开发 / 创意写作 / Legacy）不受档位限制，回退到全局配置值。
     * 0 或豁免时用 maxOutputTokens（0 = 不限制）。
     */
    /**
     * 21 轮：省 Token 档位下的单次输出上限。
     * - 终极档（4）：所有模式（含 Legacy / DS 网页版）强制 64
     * - 1~3 档：创意写作 / 代码开发 / Legacy / DS 网页版豁免，其余按档位上限
     * - 省钱模式：22 轮起按模板里的「最多输出 N 个字符」设置硬性 max_tokens（此前只是提示词软约束，
     *   模型经常超字；字符近似 token，宁短勿超），并与终极档 / 全局上限取更严格者
     * - 档位上限与用户全局上限取较小值（都设置时以更严格者为准）
     */
    private fun effectiveMaxOutputTokens(
        settings: AppSettings,
        modeId: String,
        userPrompt: String? = null,
    ): Int? {
        if (modeId == ModeConfig.SAVING) {
            val chars = parseSavingMaxChars(userPrompt)
            val caps = listOfNotNull(
                chars,
                64.takeIf { settings.tokenSavingLevel == 4 },
                settings.maxOutputTokens.takeIf { it > 0 },
            )
            return caps.minOrNull()
        }
        val userCap = settings.maxOutputTokens.takeIf { it > 0 }
        fun capped(value: Int): Int = minOf(value, userCap ?: value)
        if (settings.tokenSavingLevel == 4) return capped(64)
        val exempt = modeId == ModeConfig.CODE ||
            modeId == ModeConfig.CREATIVE ||
            modeId == ModeConfig.LEGACY ||
            modeId == ModeConfig.DS_WEB
        if (exempt) return userCap
        return when (settings.tokenSavingLevel) {
            1 -> capped(4096)
            2 -> capped(1024)
            3 -> capped(256)
            else -> userCap
        }
    }

    /** 22 轮：从省钱模式用户层提示词解析「最多输出 N 个字符」的 N（非省钱模板返回 null）。 */
    private fun parseSavingMaxChars(userPrompt: String?): Int? {
        val text = userPrompt?.trim() ?: return null
        if (!text.startsWith("你最多输出")) return null
        return Regex("\\d+").find(text.substringBefore("个字符"))?.value?.toIntOrNull()
            ?.takeIf { it > 0 }
    }

    /** 21 轮：终极档模式门禁提示。 */
    private fun ultimateTierHint(settings: AppSettings): String = when (settings.language) {
        AppLanguage.TRADITIONAL_CHINESE -> "终极档已开启：只能在省钱模式对话中发送消息"
        AppLanguage.ENGLISH -> "Ultimate tier is on — messages are only allowed in Economy mode chats"
        else -> "终极档已开启：只能在省钱模式对话中发送消息"
    }

    /** 21 轮：终极档（所有模式）与 3/最大档（DS 网页版、Legacy 除外）强制关闭联网搜索与深度思考。 */
    private fun tierDisablesFeatures(settings: AppSettings, modeId: String): Boolean =
        settings.tokenSavingLevel == 4 ||
            (settings.tokenSavingLevel == 3 && modeId != ModeConfig.DS_WEB && modeId != ModeConfig.LEGACY)

    /** 21 轮：上下文占用估算（字符数近似，与压缩逻辑同口径）。22 轮起联网搜索内容不进上下文，不再分项统计。 */
    data class ContextUsage(
        val systemChars: Long = 0,
        val messageChars: Long = 0,
        val reasoningChars: Long = 0,
        val capacityTokens: Long = 0,
    ) {
        val usedChars: Long get() = systemChars + messageChars + reasoningChars
        val fraction: Float
            get() = if (capacityTokens <= 0) 0f else (usedChars.toFloat() / capacityTokens).coerceIn(0f, 1f)
    }

    private val _contextUsage = MutableStateFlow(ContextUsage())
    val contextUsage: StateFlow<ContextUsage> = _contextUsage.asStateFlow()

    /** 按当前会话重新估算上下文占用（消息变化与打开面板时调用）。 */
    fun refreshContextUsage() {
        viewModelScope.launch {
            val currentSettings = settings.value
            val history = _messages.value
                .filter { !it.isStreaming }
                .map {
                    ChatMessage(
                        it.role,
                        it.text,
                        reasoning = it.reasoning.takeIf { r -> r.isNotBlank() },
                    )
                }
            val capacity = (currentConfig.value?.maxContextTokens?.takeIf { it > 0 }
                ?: currentSettings.maxContextTokens).toLong()
            if (history.isEmpty()) {
                _contextUsage.value = ContextUsage(capacityTokens = capacity)
                return@launch
            }
            val bundle = runCatching { buildRequestBundle(currentSettings, history) }.getOrNull()
            if (bundle == null) {
                _contextUsage.value = ContextUsage(capacityTokens = capacity)
                return@launch
            }
            var systemChars = 0L
            var messageChars = 0L
            var reasoningChars = 0L
            bundle.messages.forEach { m ->
                if (m.role == MessageRole.SYSTEM) {
                    systemChars += m.content.length.toLong()
                } else {
                    messageChars += m.content.length.toLong()
                    reasoningChars += (m.reasoning?.length ?: 0).toLong()
                }
            }
            _contextUsage.value = ContextUsage(
                systemChars = systemChars,
                messageChars = messageChars,
                reasoningChars = reasoningChars,
                capacityTokens = capacity,
            )
        }
    }

    /** 21 轮：手动压缩系统提示词（按语言）。23 轮：字数上限用户可自定义。 */
    private fun compressSystemPrompt(settings: AppSettings): String = when (settings.language) {
        AppLanguage.TRADITIONAL_CHINESE ->
            "你是对话压缩器。把用户给出的对话历史压缩成简洁摘要：保留关键事实、已做的决定、未完成任务与用户偏好；不超过 ${settings.compressSummaryLimit} 字；只输出摘要本身。"
        AppLanguage.ENGLISH ->
            "You are a conversation compactor. Summarize the provided chat history concisely: keep key facts, decisions, open tasks and user preferences; at most ${settings.compressSummaryLimit} words; output only the summary."
        else ->
            "你是对话压缩器。把用户给出的对话历史压缩成简洁摘要：保留关键事实、已做的决定、未完成任务与用户偏好；不超过 ${settings.compressSummaryLimit} 字；只输出摘要本身。"
    }

    /** 21 轮：手动压缩——用当前模型把较早对话压成摘要存入会话，再物理删除旧消息（保留最近 4 条）。 */
    fun compressContextManually() {
        // 51 轮：生成中禁止手动压缩——流式气泡尚未落库，压缩完成的 loadActivePath 重建
        // 会把气泡连同最后一条真实消息一起顶掉，且压缩删除与流式落库并发写同一会话
        if (isGenerating.value) {
            showAppToast(
                when (settings.value.language) {
                    AppLanguage.TRADITIONAL_CHINESE -> "生成中無法手動壓縮，請先停止"
                    AppLanguage.ENGLISH -> "Cannot compress while generating. Stop first."
                    else -> "生成中无法手动压缩，请先停止"
                },
            )
            return
        }
        viewModelScope.launch {
            val id = _currentConversationId.value
            val msgs = conversationRepository.getMessages(id)
            if (msgs.size <= 6) {
                showAppToast(
                    when (settings.value.language) {
                        AppLanguage.TRADITIONAL_CHINESE -> "对话较短，无需压缩"
                        AppLanguage.ENGLISH -> "This chat is too short to compress"
                        else -> "对话较短，无需压缩"
                    },
                )
                return@launch
            }
            val keep = 4
            val old = msgs.dropLast(keep)
            val historyText = old.joinToString("\n") { m ->
                (if (m.role == MessageRole.USER) "用户" else "AI") + "：" + m.content.take(400)
            }.take(6000)
            showAppToast(
                when (settings.value.language) {
                    AppLanguage.TRADITIONAL_CHINESE -> "正在压缩对话…"
                    AppLanguage.ENGLISH -> "Compressing conversation…"
                    else -> "正在压缩对话…"
                },
            )
            val summary = StringBuilder()
            runCatching {
                chatRepository.sendChatStream(
                    sessionId = id,
                    messages = listOf(
                        ChatMessage(MessageRole.SYSTEM, compressSystemPrompt(settings.value)),
                        ChatMessage(MessageRole.USER, historyText),
                    ),
                    model = currentConfig.value?.model ?: settings.value.model,
                    thinkingEnabled = false,
                    maxTokens = 512,
                ).collect { chunk -> summary.append(chunk) }
            }.onFailure {
                showAppToast(
                    when (settings.value.language) {
                        AppLanguage.TRADITIONAL_CHINESE -> "压缩失败，请稍后重试"
                        AppLanguage.ENGLISH -> "Compression failed — try again later"
                        else -> "压缩失败，请稍后重试"
                    },
                )
                return@launch
            }
            val summaryText = summary.toString().trim()
            if (summaryText.isBlank()) {
                showAppToast(
                    when (settings.value.language) {
                        AppLanguage.TRADITIONAL_CHINESE -> "压缩失败，请稍后重试"
                        AppLanguage.ENGLISH -> "Compression failed — try again later"
                        else -> "压缩失败，请稍后重试"
                    },
                )
                return@launch
            }
            // 摘要写入会话独立提示词列（双层架构下已废弃的旧字段，正好复用）
            val prev = conversationRepository.getConversationById(id)?.systemPrompt.orEmpty()
            conversationRepository.setSystemPrompt(
                id,
                (if (prev.isBlank()) "" else "$prev\n") + summaryText.take(4000),
            )
            conversationRepository.deleteMessagesExceptLast(id, keep)
            // 34 轮：被保留消息的父/版本组行可能刚被删，悬空引用会让分叉树渲染整链跳过
            conversationRepository.fixDanglingMessageReferences()
            _messages.value = loadActivePath(id)
            refreshContextUsage()
            showAppToast(
                when (settings.value.language) {
                    AppLanguage.TRADITIONAL_CHINESE -> "压缩完成，较早对话已转为摘要"
                    AppLanguage.ENGLISH -> "Compressed — earlier messages are now a summary"
                    else -> "压缩完成，较早对话已转为摘要"
                },
            )
        }
    }

    /** 模式模板记忆：保存/清除某模式的用户提示词缓存。 */
    fun saveModeUserPrompt(modeId: String, prompt: String?) {
        viewModelScope.launch { settingsRepository.setModeUserPrompt(modeId, prompt) }
    }

    fun observeModeUserPrompt(modeId: String) = settingsRepository.observeModeUserPrompt(modeId)

    fun observeModeCustomParams(modeId: String) = settingsRepository.observeModeCustomParams(modeId)

    /** 模式缓存回填数据（prompt 为 null = 该模式无缓存）。 */
    data class ModeMemory(val prompt: String?, val temperature: Float?, val topP: Float?)

    /** 35 轮：打开新建对话弹窗前读取模式缓存（上次保存的补充提示词 / 自定义采样参数）——
     *  此前只有写入无任何读取方，注释承诺的「下次自动回填」实际失效。 */
    suspend fun modeMemoryOnce(modeId: String): ModeMemory {
        val params = settingsRepository.observeModeCustomParams(modeId).first()
        return ModeMemory(
            prompt = settingsRepository.observeModeUserPrompt(modeId).first(),
            temperature = params?.first,
            topP = params?.second,
        )
    }

    fun saveModeCustomParams(modeId: String, temperature: Float, topP: Float) {
        viewModelScope.launch { settingsRepository.setModeCustomParams(modeId, temperature, topP) }
    }

    /** 设置页「验证配置」：用表单里的配置发测试请求，不入库不计统计（与引导页一致）。 */
    suspend fun validateConfigRaw(config: ApiConfig): Result<Unit> = chatRepository.validateConfig(config)

    fun setMaxContextTokens(value: Int) {
        viewModelScope.launch { settingsRepository.setMaxContextTokens(value) }
    }

    fun setMaxOutputTokens(value: Int) {
        viewModelScope.launch { settingsRepository.setMaxOutputTokens(value) }
    }

    fun setAutoCompressEnabled(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setAutoCompressEnabled(enabled) }
    }

    /** 请求成功但没有任何正文时的提示（避免只留一个空白气泡）。 */
    /** 19 轮：搜索降级提示——没有可用的 DeepSeek 配置。 */
    private fun searchUnavailableHint(settings: AppSettings): String = when (settings.language) {
        AppLanguage.TRADITIONAL_CHINESE -> "未找到 DeepSeek 配置，本轮回答未使用联网搜索"
        AppLanguage.ENGLISH -> "No DeepSeek config found — this reply skipped web search"
        else -> "未找到 DeepSeek 配置，本轮回答未使用联网搜索"
    }

    /** 42 轮：搜索降级提示——GLM 模型联网搜索但没有可用的智谱配置（key 为空）。 */
    private fun glmSearchUnavailableHint(settings: AppSettings): String = when (settings.language) {
        AppLanguage.TRADITIONAL_CHINESE -> "未找到可用的智谱 GLM 配置（需填写 Key），本轮回答未使用联网搜索"
        AppLanguage.ENGLISH -> "No usable Zhipu GLM config (API key required) — this reply skipped web search"
        else -> "未找到可用的智谱 GLM 配置（需填写 Key），本轮回答未使用联网搜索"
    }

    /** 19 轮：搜索降级提示——搜索调用失败。 */
    private fun searchFailedHint(settings: AppSettings): String = when (settings.language) {
        AppLanguage.TRADITIONAL_CHINESE -> "联网搜索失败，本轮回答未使用搜索结果"
        AppLanguage.ENGLISH -> "Web search failed — this reply was generated without search results"
        else -> "联网搜索失败，本轮回答未使用搜索结果"
    }

    private fun emptyResponseHint(settings: AppSettings): String = when (settings.language) {
        AppLanguage.SIMPLIFIED_CHINESE ->
            "模型没有返回正文内容（token 已消耗）。请确认模型名支持对话，或检查「最大输出」是否过小。"
        AppLanguage.TRADITIONAL_CHINESE ->
            "模型沒有回傳正文內容（token 已消耗）。請確認模型名稱支援對話，或檢查「最大輸出」是否過小。"
        AppLanguage.ENGLISH ->
            "The model returned no content (tokens were consumed). Check the model name supports chat, or whether Max output tokens is too small."
    }

    private companion object {
        const val MAX_TITLE_LENGTH = 24
        const val RENDER_INTERVAL_MS = 60L

        /** 29 轮：TTS 截断上限——DeepSeek 4200 字（≈8400 计费字符）、Qwen 600、GLM 1024。 */
        const val DEEPSEEK_TTS_CLIP = 4200
        const val QWEN_TTS_CLIP = 600
        const val GLM_TTS_CLIP = 1024

        /** 58 轮：附件试运行的文件大小上限（1MB，同 core BrowserTool MAX_HTML_BYTES 口径）。 */
        const val HEADED_BROWSER_MAX_HTML_BYTES = 1_000_000L
    }
}
