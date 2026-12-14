package com.bamboomosaic.llmchat.feature.chat

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat

/**
 * 智能体后台运行保活前台服务：
 * - 切对话 / 切后台 / 锁屏时维持进程优先级与 CPU Partial WakeLock（上限 30 分钟防泄漏）
 * - 通知栏展示当前运行状态，提供「停止」快捷操作
 * - 服务已启动时直接原地刷新通知，避免 Android 12+ 后台重复调用 startForegroundService 触发异常
 */
class AgentForegroundService : Service() {

    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP_ALL -> {
                onStopAllRequested?.invoke()
                stopForegroundAndSelf()
                return START_NOT_STICKY
            }
            ACTION_STOP_SERVICE -> {
                stopForegroundAndSelf()
                return START_NOT_STICKY
            }
            ACTION_START_OR_UPDATE, null -> {
                isServiceRunning = true
                acquireWakeLock()
                val statusText = intent?.getStringExtra(EXTRA_STATUS_TEXT).orEmpty().ifBlank { "运行中..." }
                val activeCount = intent?.getIntExtra(EXTRA_ACTIVE_COUNT, 1)?.coerceAtLeast(1) ?: 1
                val notification = buildNotification(this, statusText, activeCount)
                val fgType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
                } else {
                    0
                }
                runCatching {
                    ServiceCompat.startForeground(this, NOTIF_ID, notification, fgType)
                }
                return START_NOT_STICKY
            }
            else -> return START_NOT_STICKY
        }
    }

    override fun onDestroy() {
        isServiceRunning = false
        releaseWakeLock()
        super.onDestroy()
    }

    private fun stopForegroundAndSelf() {
        isServiceRunning = false
        releaseWakeLock()
        runCatching {
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        }
        stopSelf()
    }

    private fun acquireWakeLock() {
        runCatching {
            if (wakeLock == null) {
                val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return
                wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, WAKELOCK_TAG).apply {
                    setReferenceCounted(false)
                }
            }
            if (wakeLock?.isHeld != true) {
                wakeLock?.acquire(WAKELOCK_TIMEOUT_MS)
            }
        }
    }

    private fun releaseWakeLock() {
        runCatching {
            if (wakeLock?.isHeld == true) {
                wakeLock?.release()
            }
        }
        wakeLock = null
    }

    companion object {
        private const val CHANNEL_ID = "agent_background_run"
        private const val NOTIF_ID = 43001
        /** 51 轮：ask_user 挂起提示通知 id（普通通知，固定值防堆积）。 */
        private const val ASK_NOTIF_ID = 43002
        private const val ACTION_START_OR_UPDATE = "com.bamboomosaic.llmchat.action.AGENT_START_OR_UPDATE"
        private const val ACTION_STOP_ALL = "com.bamboomosaic.llmchat.action.AGENT_STOP_ALL"
        private const val ACTION_STOP_SERVICE = "com.bamboomosaic.llmchat.action.AGENT_STOP_SERVICE"
        private const val EXTRA_STATUS_TEXT = "extra_status_text"
        private const val EXTRA_ACTIVE_COUNT = "extra_active_count"
        private const val WAKELOCK_TAG = "llmchat:agent_bg_wakelock"
        private const val WAKELOCK_TIMEOUT_MS = 30L * 60L * 1000L

        @Volatile
        var onStopAllRequested: (() -> Unit)? = null

        @Volatile
        private var isServiceRunning = false

        fun startOrUpdate(context: Context, statusText: String, activeCount: Int) {
            val appCtx = context.applicationContext
            val safeCount = activeCount.coerceAtLeast(1)
            if (isServiceRunning) {
                runCatching {
                    val nm = appCtx.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                        ?: return
                    nm.notify(NOTIF_ID, buildNotification(appCtx, statusText, safeCount))
                }
                return
            }
            val intent = Intent(appCtx, AgentForegroundService::class.java).apply {
                action = ACTION_START_OR_UPDATE
                putExtra(EXTRA_STATUS_TEXT, statusText)
                putExtra(EXTRA_ACTIVE_COUNT, safeCount)
            }
            runCatching {
                ContextCompat.startForegroundService(appCtx, intent)
            }
        }

        fun stop(context: Context) {
            val appCtx = context.applicationContext
            runCatching {
                appCtx.stopService(Intent(appCtx, AgentForegroundService::class.java))
            }
        }

        /**
         * 51 轮：ask_user 后台静默挂起提示——发一条普通通知把用户拉回来回答。
         * 背景：Android 12+ 拒绝后台启动前台服务时 startOrUpdate 被 runCatching 吞掉，
         * 用户对挂起中的任务零感知。此通知不依赖 FGS 能否启动，与 FGS 进度通知并存（不同 id）。
         * 复用 FGS 渠道（agent_background_run，LOW importance），固定 id 防堆积；通知权限未授予时静默。
         */
        fun notifyAskUser(context: Context, questionText: String) {
            val appCtx = context.applicationContext
            runCatching {
                ensureChannel(appCtx)
                val launchIntent = appCtx.packageManager
                    .getLaunchIntentForPackage(appCtx.packageName)?.apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                val contentIntent = launchIntent?.let {
                    PendingIntent.getActivity(
                        appCtx,
                        2,
                        it,
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                    )
                }
                val notification = NotificationCompat.Builder(appCtx, CHANNEL_ID)
                    .setSmallIcon(appCtx.applicationInfo.icon)
                    .setContentTitle("智能体等待你的回答")
                    .setContentText(questionText.take(100))
                    .setAutoCancel(true)
                    .apply {
                        if (contentIntent != null) {
                            setContentIntent(contentIntent)
                        }
                    }
                    .build()
                NotificationManagerCompat.from(appCtx).notify(ASK_NOTIF_ID, notification)
            }
        }

        /** 51 轮：撤掉 ask_user 挂起提示（回答/停止/替换任一路径恢复时调用；未发过时 cancel 无害）。 */
        fun cancelAskNotification(context: Context) {
            runCatching {
                NotificationManagerCompat.from(context.applicationContext).cancel(ASK_NOTIF_ID)
            }
        }

        private fun ensureChannel(context: Context) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                    ?: return
                val channel = NotificationChannel(
                    CHANNEL_ID,
                    "智能体后台运行",
                    NotificationManager.IMPORTANCE_LOW,
                ).apply {
                    setShowBadge(false)
                }
                nm.createNotificationChannel(channel)
            }
        }

        private fun buildNotification(
            context: Context,
            statusText: String,
            activeCount: Int,
        ): Notification {
            ensureChannel(context)
            val title = if (activeCount > 1) {
                "智能体运行中（${activeCount} 个任务）"
            } else {
                "智能体运行中"
            }
            val launchIntent = context.packageManager.getLaunchIntentForPackage(context.packageName)
            val contentPendingIntent = launchIntent?.let {
                PendingIntent.getActivity(
                    context,
                    0,
                    it,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                )
            }
            val stopIntent = Intent(context, AgentForegroundService::class.java).apply {
                action = ACTION_STOP_ALL
            }
            val stopPendingIntent = PendingIntent.getService(
                context,
                1,
                stopIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            return NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(context.applicationInfo.icon)
                .setContentTitle(title)
                .setContentText(statusText)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .apply {
                    if (contentPendingIntent != null) {
                        setContentIntent(contentPendingIntent)
                    }
                }
                .addAction(0, "停止", stopPendingIntent)
                .build()
        }
    }
}
