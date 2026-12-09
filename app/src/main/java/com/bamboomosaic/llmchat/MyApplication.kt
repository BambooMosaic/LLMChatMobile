package com.bamboomosaic.llmchat

import android.app.Application
import androidx.hilt.work.HiltWorkerFactory
import androidx.work.Configuration
import dagger.hilt.android.HiltAndroidApp
import javax.inject.Inject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@HiltAndroidApp
class MyApplication : Application(), Configuration.Provider {

    /** 45 轮：定时智能体任务——WorkManager 自定义初始化 + 静态桥注册（Worker 取依赖用）。 */
    @Inject
    lateinit var workerFactory: HiltWorkerFactory

    @Inject
    lateinit var agentWorkerDepsRegistrar: com.bamboomosaic.llmchat.feature.chat.AgentWorkerDepsRegistrar

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder()
            // 45 轮：自定义工厂优先接管 AgentRunWorker（HiltWorkerFactory 的 @HiltWorker
            // 多绑定实测未收集到该 Worker，触发时 NoSuchMethodException 落到默认反射工厂）
            .setWorkerFactory(
                androidx.work.DelegatingWorkerFactory().apply {
                    addFactory(com.bamboomosaic.llmchat.feature.chat.AgentRunWorkerFactory())
                    addFactory(workerFactory)
                },
            )
            .build()

    override fun onCreate() {
        super.onCreate()
        installCrashLogHandler()
    }

    /**
     * 31 轮：本地崩溃日志——未捕获异常时把堆栈写入应用私有目录（保留最近 5 个），
     * 设置 → 其他设置 → 导出崩溃日志可带走排障（配合发布归档的 mapping.txt 可还原混淆堆栈）。
     * 处理完链回系统默认 handler，崩溃对话框行为不变。
     */
    private fun installCrashLogHandler() {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            runCatching {
                val dir = File(filesDir, "crash").apply { if (!exists()) mkdirs() }
                // 只保留最近 5 个
                dir.listFiles()?.sortedByDescending { it.name }?.drop(4)?.forEach { it.delete() }
                // 35 轮修正：文件名精确到毫秒——同秒级连环崩溃（ANR 后崩溃等）会同名互相覆盖
                val stamp = SimpleDateFormat("yyyy-MM-dd_HH-mm-ss.SSS", Locale.US).format(Date())
                File(dir, "crash_" + stamp + ".txt").writeText(
                    buildString {
                        append("time: ").append(
                            SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date()),
                        )
                        append("\nversion: ")
                        runCatching {
                            val info = packageManager.getPackageInfo(packageName, 0)
                            append(info.versionName).append(" (").append(info.versionCode).append(")")
                        }
                        append("\nthread: ").append(thread.name)
                        append("\n\n")
                        append(android.util.Log.getStackTraceString(throwable))
                    },
                )
            }
            previous?.uncaughtException(thread, throwable)
        }
    }
}
