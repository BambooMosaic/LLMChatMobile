package com.bamboomosaic.llmchat.feature.chat

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.os.Build
import android.os.Environment
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.bamboomosaic.llmchat.core.agent.AgentRunParams
import com.bamboomosaic.llmchat.core.domain.ChatMessage
import com.bamboomosaic.llmchat.core.domain.ConfigRepository
import com.bamboomosaic.llmchat.core.domain.MessageRole
import com.bamboomosaic.llmchat.core.domain.ModeConfig
import com.bamboomosaic.llmchat.core.domain.SettingsRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.first
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 45 轮（snapshot.8）：定时智能体任务（一次性排程）。
 *
 * ChatViewModel 经 [scheduleOneShot] 把「提示词 + 触发时间」交给 WorkManager 延迟执行；
 * 到点后 [AgentRunWorker] 以全新会话（conversationId 随机生成）经 AgentRunCoordinator
 * 后台启动智能体运行——落库、前台服务保活、Token 统计与普通智能体运行完全一致。
 * 唯一任务名 REPLACE：同一时刻只保留一个待执行的定时任务，重新排定即覆盖旧任务。
 */
@Singleton
class AgentScheduleManager @Inject constructor(
    @ApplicationContext private val appContext: Context,
) {

    /**
     * 排定一次性智能体任务。
     * prompt trim 后必须非空、[triggerAtMillis] 必须晚于当前时间，否则返回 null。
     * 成功返回格式化的执行时间描述（"MM-dd HH:mm"，本地时区）；任何异常吞掉返回 null。
     */
    fun scheduleOneShot(prompt: String, triggerAtMillis: Long): String? {
        val trimmed = prompt.trim()
        if (trimmed.isEmpty()) return null
        val now = System.currentTimeMillis()
        if (triggerAtMillis <= now) return null
        return try {
            val request = OneTimeWorkRequestBuilder<AgentRunWorker>()
                .setInitialDelay(triggerAtMillis - now, TimeUnit.MILLISECONDS)
                .setInputData(workDataOf(KEY_PROMPT to trimmed, KEY_TRIGGER to triggerAtMillis))
                .build()
            WorkManager.getInstance(appContext)
                .enqueueUniqueWork(UNIQUE_WORK_NAME, ExistingWorkPolicy.REPLACE, request)
            SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(triggerAtMillis))
        } catch (e: Exception) {
            null
        }
    }

    companion object {
        const val KEY_PROMPT = "prompt"
        const val KEY_TRIGGER = "trigger_at"

        /** 唯一任务名：同一时刻仅保留一个待执行的定时智能体任务。 */
        const val UNIQUE_WORK_NAME = "llmchat_agent_scheduled_task"

        /** 「任务已开始」本地通知复用智能体后台运行通知渠道（与 AgentForegroundService 同 ID）。 */
        internal const val CHANNEL_ID = "agent_background_run"
    }
}

/**
 * 定时任务到点执行体：从输入数据取提示词，按当前生效配置/设置组装 AgentRunParams，
 * 经 AgentRunCoordinator 后台启动全新会话的智能体运行（persistUserMessage=true 走完整落库链）。
 * 注：运行态在 AgentRunCoordinator 内存中，进程被杀则任务中断（WorkManager 不会重放提示词）。
 * 45 轮集成修正：依赖经 [AgentWorkerDeps] 静态桥获取——@HiltWorker 与 @EntryPoint 两条
 * 注解聚合路线在 e2e 实测中均未生效（NoSuchMethodException 落到默认反射工厂），静态桥在
 * Hilt 构图创建时由 [AgentWorkerDepsRegistrar] 注册，零聚合依赖必中。
 * 50 轮：构造期不再 error() 抛依赖未注册（进程冷启动时 WorkManager 可能早于 Application
 * 完成 Hilt 注入，Worker 创建即失败且无重试、任务静默丢失）——null 检查移入 doWork，
 * 未注册时返回 [Result.retry] 走默认退避重试，注入完成后即可成功。
 */
class AgentRunWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    // 依赖允许为 null（冷启动竞态），使用时在 doWork 内兜底
    private val coordinator: AgentRunCoordinator? = AgentWorkerDeps.coordinator
    private val configRepository: ConfigRepository? = AgentWorkerDeps.configRepository
    private val settingsRepository: SettingsRepository? = AgentWorkerDeps.settingsRepository

    override suspend fun doWork(): Result {
        val prompt = inputData.getString(AgentScheduleManager.KEY_PROMPT)?.trim()
            .takeUnless { it.isNullOrEmpty() } ?: return Result.failure()
        val coordinator = coordinator ?: return retryUntilDepsReady()
        val configRepository = configRepository ?: return retryUntilDepsReady()
        val settingsRepository = settingsRepository ?: return retryUntilDepsReady()
        return try {
            val settings = settingsRepository.observeSettings().first()
            // 当前生效配置（选中 > 默认 > 第一条）；无配置或字段为空时回退设置里的全局端点
            val cfg = configRepository.observeCurrentConfig().first()
            val conversationId = UUID.randomUUID().toString()
            val workspaceName = settingsRepository.observeAgentWorkspace().first()
                .takeIf { it.isNotBlank() } ?: "工作区1"
            val workspaceDir = File(resolveWorkspacesRoot(), workspaceName)
                .apply { runCatching { mkdirs() } }

            val params = AgentRunParams(
                baseUrl = cfg?.baseUrl?.takeIf { it.isNotBlank() } ?: settings.baseUrl,
                apiKey = cfg?.apiKey?.takeIf { it.isNotBlank() } ?: settings.apiKey,
                model = cfg?.model?.takeIf { it.isNotBlank() } ?: settings.model,
                messages = listOf(
                    ChatMessage(MessageRole.SYSTEM, settings.systemPrompt),
                    ChatMessage(MessageRole.USER, prompt),
                ),
                thinkingEnabled = true,
                temperature = 0.3f,
                topP = 0.6f,
                maxIterations = settings.agentMaxIterations,
                workspaceRoot = workspaceDir.absolutePath,
                sessionId = conversationId,
            )
            coordinator.startRun(
                AgentBackgroundRequest(
                    conversationId = conversationId,
                    draftModeId = ModeConfig.AGENT,
                    draftUserPrompt = null,
                    currentSettings = settings,
                    modelName = cfg?.model ?: settings.model,
                    userTextForTitle = prompt.take(24),
                    userImages = emptyList(),
                    persistUserMessage = true,
                    userParentId = null,
                    versionKeyOf = null,
                    params = params,
                    stoppedNote = "任务已停止",
                    emptyResponseErrorText = "定时任务没有产出内容",
                    unsupportedHint = "该模型可能不支持工具调用",
                    shouldClearDraft = true,
                    conversationExists = false,
                    titleAuto = true,
                    onPersistUserClearedDraft = null,
                ),
            )
            notifyTaskStarted(prompt)
            Result.success()
        } catch (e: Exception) {
            Result.failure()
        }
    }

    /** 依赖静态桥尚未注册（进程冷启动竞态）：WorkManager 默认退避重试，注入完成后即成功。 */
    private fun retryUntilDepsReady(): Result {
        android.util.Log.w("AgentRunWorker", "AgentWorkerDeps 未注册（冷启动竞态），返回 retry 待注入完成后重试")
        return Result.retry()
    }

    /**
     * 工作区根目录最小内联（与 ChatViewModel.resolveWorkspacesRoot 一致）：
     * private = 应用私有 filesDir/workspaces；public = 设备存储根 /workspace
     * （无「所有文件访问」权限时 mkdirs 静默失败，文件工具按原路径自行报错）。
     */
    private suspend fun resolveWorkspacesRoot(): File {
        // 50 轮：settingsRepository 允许为 null（doWork 已先行兜底，此处仅编译级安全），null/异常均回退 private
        val location = runCatching {
            settingsRepository?.observeWorkspaceLocation()?.first()
        }.getOrNull() ?: "private"
        return if (location == "public") {
            @Suppress("DEPRECATION")
            File(Environment.getExternalStorageDirectory(), "workspace")
        } else {
            File(applicationContext.filesDir, "workspaces")
        }
    }

    /** 「定时任务已开始」本地通知（渠道同智能体后台运行；点击拉起应用）。 */
    private fun notifyTaskStarted(prompt: String) {
        runCatching {
            val nm = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                ?: return
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                nm.createNotificationChannel(
                    NotificationChannel(AgentScheduleManager.CHANNEL_ID, "智能体后台运行", NotificationManager.IMPORTANCE_LOW),
                )
            }
            val launchIntent = applicationContext.packageManager.getLaunchIntentForPackage(applicationContext.packageName)
            val contentIntent = launchIntent?.let {
                PendingIntent.getActivity(
                    applicationContext,
                    prompt.hashCode(),
                    it,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                )
            }
            val notification = NotificationCompat.Builder(applicationContext, AgentScheduleManager.CHANNEL_ID)
                .setSmallIcon(applicationContext.applicationInfo.icon)
                .setContentTitle("定时任务已开始")
                .setContentText(prompt.take(50))
                .setContentIntent(contentIntent)
                .setAutoCancel(true)
                .build()
            nm.notify(prompt.hashCode(), notification)
        }
    }
}

/**
 * 45 轮：Worker 依赖静态桥——@HiltWorker 与 @EntryPoint 两条注解聚合路线在 e2e 实测中均未
 * 生效（NoSuchMethodException 落到默认反射工厂），改由 [AgentWorkerDepsRegistrar] 在 Hilt
 * 构图创建时注册（MyApplication @Inject 强制 app 启动即完成注册），Worker 端零聚合依赖。
 */
object AgentWorkerDeps {
    @Volatile
    var coordinator: AgentRunCoordinator? = null

    @Volatile
    var configRepository: ConfigRepository? = null

    @Volatile
    var settingsRepository: SettingsRepository? = null
}

/** Hilt 单例：构造即把依赖写入静态桥（MyApplication @Inject 触发创建）。 */
@javax.inject.Singleton
class AgentWorkerDepsRegistrar @javax.inject.Inject constructor(
    coordinator: AgentRunCoordinator,
    configRepository: ConfigRepository,
    settingsRepository: SettingsRepository,
) {
    init {
        AgentWorkerDeps.coordinator = coordinator
        AgentWorkerDeps.configRepository = configRepository
        AgentWorkerDeps.settingsRepository = settingsRepository
    }
}

/**
 * 自定义 WorkerFactory：仅接管 AgentRunWorker（其余 Worker 返回 null 走后续工厂链）。
 * MyApplication 里排在 HiltWorkerFactory 之前。
 */
class AgentRunWorkerFactory : androidx.work.WorkerFactory() {
    override fun createWorker(
        appContext: Context,
        workerClassName: String,
        workerParameters: WorkerParameters,
    ): androidx.work.ListenableWorker? {
        if (workerClassName != AgentRunWorker::class.java.name) return null
        android.util.Log.d("AgentRunWorkerFactory", "接管 AgentRunWorker（静态桥取依赖）")
        return AgentRunWorker(appContext, workerParameters)
    }
}
