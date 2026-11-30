package com.bamboomosaic.llmchat.core.data.backup

import androidx.room.immediateTransaction
import androidx.room.useWriterConnection
import com.bamboomosaic.llmchat.core.data.db.ApiConfigEntity
import com.bamboomosaic.llmchat.core.data.db.AppDatabase
import com.bamboomosaic.llmchat.core.data.db.ConversationEntity
import com.bamboomosaic.llmchat.core.data.db.MessageEntity
import com.bamboomosaic.llmchat.core.data.db.TokenUsageRecordEntity
import com.bamboomosaic.llmchat.core.data.settings.SettingsStore
import com.bamboomosaic.llmchat.core.data.settings.appVersionName
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** 备份文件载荷（29 轮）。settings 为编码字符串映射，四个表直接序列化实体。 */
@Serializable
data class BackupPayload(
    val schemaVersion: Int = SCHEMA_VERSION,
    val appVersion: String = "",
    val exportedAt: Long = 0,
    val settings: Map<String, String> = emptyMap(),
    val conversations: List<ConversationEntity> = emptyList(),
    val messages: List<MessageEntity> = emptyList(),
    val apiConfigs: List<ApiConfigEntity> = emptyList(),
    val tokenUsage: List<TokenUsageRecordEntity> = emptyList(),
) {
    companion object {
        const val SCHEMA_VERSION = 1
    }
}

/**
 * 29 轮：一键导出/导入全部数据——设置 + API 配置 + 会话 + 消息 + token 统计，一个 JSON 文件。
 * 约定（29 轮已拍板）：
 * - API Key 不导出（导出时全部置空串；导入后需重新填写）
 * - 导入 = 全量替换：事务内清空四表后重插；会话/消息 id 显式保留，parentId 分支树不断链
 * - 设置整体覆盖，但引导状态 / 更新公告游标按本机处理、背景图跨设备无效强制清空
 * 桌面端第 3 轮：迁 commonMain（KMP 事务 useWriterConnection + immediateTransaction；
 * 版本号走 appVersionName expect/actual），两端共用同一套导入导出。
 */
class BackupManager(
    private val db: AppDatabase,
    private val settingsStore: SettingsStore,
) {

    private val json = Json {
        ignoreUnknownKeys = true // 跨版本前后多出的字段互相容忍
        encodeDefaults = true
    }

    /** 导出为 JSON 文本（耗时操作，调用方放 IO 线程）。 */
    suspend fun export(): String = withContext(Dispatchers.IO) {
        // 34 轮：四次 DAO 读取包进同一事务——原先各自独立读，导出期间正在流式落库的
        // 新消息可能与会话行错位（或反之），导入后成为永久不可见的孤儿行
        val payload = db.useWriterConnection { transactor ->
            transactor.immediateTransaction {
                BackupPayload(
                    appVersion = appVersionName(),
                    exportedAt = kotlin.time.Clock.System.now().toEpochMilliseconds(),
                    settings = settingsStore.backupSettings(),
                    conversations = db.conversationDao().getAllConversations(),
                    messages = db.conversationDao().getAllMessages(),
                    // 29 轮约定：API Key 不导出，一律置空
                    apiConfigs = db.apiConfigDao().getAllConfigs().map { it.copy(apiKey = "") },
                    tokenUsage = db.tokenUsageDao().getAllRecords(),
                )
            }
        }
        json.encodeToString(payload)
    }

    /** 从 JSON 文本导入（全量替换）。失败时返回异常（版本不匹配 / 数据损坏），原数据不受影响。 */
    suspend fun import(jsonText: String): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val payload = json.decodeFromString<BackupPayload>(jsonText)
            check(payload.schemaVersion == BackupPayload.SCHEMA_VERSION) {
                "备份文件版本不匹配（schema ${payload.schemaVersion}，当前 ${BackupPayload.SCHEMA_VERSION}），无法导入"
            }
            // 36 轮：设置先于 DB 事务写入——原先设置在 DB 事务提交之后写，失败会留下
            // 「DB 已替换 + 设置还是旧的」的半截状态，违背「失败原数据不受影响」承诺；
            // 现在设置写失败则整个 import 失败且 DB 未动
            settingsStore.restoreSettings(payload.settings)
            // 单事务替换：任一步失败整体回滚，不留半截数据（KMP 事务 API）
            db.useWriterConnection { transactor ->
                transactor.immediateTransaction {
                    db.conversationDao().deleteAllMessages()
                    db.conversationDao().deleteAllConversations()
                    db.tokenUsageDao().deleteAllRecords()
                    db.apiConfigDao().deleteAll()
                    db.conversationDao().insertAllConversations(payload.conversations)
                    db.conversationDao().insertAllMessages(payload.messages)
                    db.tokenUsageDao().insertAllRecords(payload.tokenUsage)
                    db.apiConfigDao().insertAll(payload.apiConfigs)
                }
            }
        }
    }
}
