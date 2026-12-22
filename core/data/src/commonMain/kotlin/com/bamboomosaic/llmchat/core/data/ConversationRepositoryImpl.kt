package com.bamboomosaic.llmchat.core.data

import com.bamboomosaic.llmchat.core.data.db.ConversationDao
import com.bamboomosaic.llmchat.core.data.db.ConversationEntity
import com.bamboomosaic.llmchat.core.data.db.MessageEntity
import com.bamboomosaic.llmchat.core.domain.AgentStep
import com.bamboomosaic.llmchat.core.domain.ChatMessage
import com.bamboomosaic.llmchat.core.domain.Conversation
import com.bamboomosaic.llmchat.core.domain.ConversationRepository
import com.bamboomosaic.llmchat.core.domain.MessageRole
import com.bamboomosaic.llmchat.core.domain.PlanTask
import com.bamboomosaic.llmchat.core.domain.PlanTaskStatus
import com.bamboomosaic.llmchat.core.domain.ToolCallInfo
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import javax.inject.Inject

class ConversationRepositoryImpl @Inject constructor(
    private val dao: ConversationDao,
) : ConversationRepository {

    override fun observeConversations(): Flow<List<Conversation>> =
        dao.observeConversations().map { list -> list.map { it.toDomain() } }

    override fun observeConversationIdsWithMessages(): Flow<Set<String>> =
        dao.observeConversationIdsWithMessages().map { it.toSet() }

    override fun observeArchivedConversations(): Flow<List<Conversation>> =
        dao.observeArchivedConversations().map { list -> list.map { it.toDomain() } }

    override suspend fun ensureConversation(conversationId: String, title: String) {
        val now = kotlin.time.Clock.System.now().toEpochMilliseconds()
        dao.insertConversation(
            ConversationEntity(
                id = conversationId,
                title = title,
                createdAt = now,
                updatedAt = now,
            ),
        )
    }

    override suspend fun appendMessage(conversationId: String, message: ChatMessage) {
        appendVersionedReply(conversationId, message, versionKey = message.versionKey ?: 0L)
    }

    override suspend fun appendVersionedReply(
        conversationId: String,
        message: ChatMessage,
        versionKey: Long,
    ): ChatMessage {
        val now = kotlin.time.Clock.System.now().toEpochMilliseconds()
        // 版本号 = 同组内最大 version + 1（新组从 1 开始）
        val nextVersion = if (versionKey > 0L) {
            (dao.getSiblingVersionsByGroup(conversationId, versionKey).maxOfOrNull { it.version } ?: 0) + 1
        } else {
            1
        }
        // 助手回复未显式指定 usageId 时自动关联该会话最近一条用量记录
        val effectiveUsageId = message.usageId
            ?: if (message.role == MessageRole.ASSISTANT) dao.getLastUsageId(conversationId) else null
        val entityId = dao.insertMessage(
            MessageEntity(
                conversationId = conversationId,
                role = message.role.name,
                content = message.content,
                timestamp = now,
                reasoning = message.reasoning?.takeIf { it.isNotBlank() },
                images = message.images.takeIf { it.isNotEmpty() }?.joinToString(IMAGE_SEPARATOR),
                searchPages = message.searchPages,
                version = if (message.role == MessageRole.USER) 1 else nextVersion,
                versionKey = if (message.role == MessageRole.USER) null else versionKey.takeIf { it > 0 },
                usageId = effectiveUsageId,
                parentId = message.parentId,
                // 37 轮：工具调用记录序列化为 JSON（空列表存 null，历史行零差异）
                toolCalls = message.toolCalls.takeIf { it.isNotEmpty() }?.let { toolCallCodec.encode(it) },
                agentNote = message.agentNote,
                // 41 轮：步骤时间线序列化为 JSON（空列表存 null，旧消息行零差异）
                agentSteps = message.agentSteps.takeIf { it.isNotEmpty() }?.let { agentStepCodec.encode(it) },
            ),
        )
        dao.touch(conversationId, now)
        return message.copy(id = entityId, version = if (message.role == MessageRole.USER) 1 else nextVersion)
    }

    override suspend fun getSiblingVersions(messageId: Long): List<ChatMessage> =
        dao.getSiblingVersions(messageId).map { it.toDomain() }

    override suspend fun getMessageById(messageId: Long): ChatMessage? =
        dao.getMessageById(messageId)?.toDomain()

    override suspend fun getConversationById(conversationId: String): Conversation? =
        dao.getConversation(conversationId)?.toDomain()

    override suspend fun countVersions(conversationId: String, versionKey: Long): Int =
        dao.countVersions(conversationId, versionKey)

    override suspend fun getMessages(conversationId: String): List<ChatMessage> =
        dao.getMessages(conversationId).map { it.toDomain() }

    override suspend fun updateTitleIfPlaceholder(conversationId: String, title: String) {
        val current = dao.getConversation(conversationId) ?: return
        if (current.title == PLACEHOLDER_TITLE || current.title == "新对话" || current.title.isBlank()) {
            dao.updateTitle(conversationId, title, kotlin.time.Clock.System.now().toEpochMilliseconds())
        }
    }

    override suspend fun renameConversation(conversationId: String, title: String) {
        // 24 轮：手动改名走 setTitle，同时关闭自动标题标记
        dao.setTitle(conversationId, title.trim(), kotlin.time.Clock.System.now().toEpochMilliseconds())
    }

    override suspend fun setPinned(conversationId: String, pinned: Boolean) {
        dao.setPinned(conversationId, if (pinned) 1 else 0)
    }

    override suspend fun setAutoTitle(conversationId: String, title: String) {
        dao.setTitle(conversationId, title.take(24), kotlin.time.Clock.System.now().toEpochMilliseconds())
    }

    override suspend fun setArchived(conversationId: String, archived: Boolean) {
        dao.setArchived(conversationId, if (archived) 1 else 0)
    }

    override suspend fun deleteConversation(conversationId: String) {
        // 先删消息再删会话，避免残留孤儿消息
        dao.deleteMessages(conversationId)
        dao.deleteConversation(conversationId)
    }

    override suspend fun setSystemPrompt(conversationId: String, prompt: String?) {
        dao.setSystemPrompt(conversationId, prompt?.takeIf { it.isNotBlank() })
    }

    override fun observeMessages(conversationId: String): Flow<List<ChatMessage>> =
        dao.observeMessages(conversationId).map { list -> list.map { it.toDomain() } }

    override suspend fun ensureConversationWithMode(
        conversationId: String,
        title: String,
        modeId: String,
        userPrompt: String?,
        temperature: Float?,
        topP: Float?,
    ) {
        val now = kotlin.time.Clock.System.now().toEpochMilliseconds()
        val existing = dao.getConversation(conversationId)
        if (existing != null) return
        dao.insertConversation(
            ConversationEntity(
                id = conversationId,
                title = title,
                createdAt = now,
                updatedAt = now,
                modeId = modeId,
                userPrompt = userPrompt?.takeIf { it.isNotBlank() },
                effectiveTemperature = temperature,
                effectiveTopP = topP,
            ),
        )
    }

    override suspend fun updateConversationMode(
        conversationId: String,
        modeId: String,
        userPrompt: String?,
        temperature: Float?,
        topP: Float?,
    ) {
        // 会话不存在（新建后未发消息）时先创建占位记录，避免静默丢失修改
        val entity = dao.getConversation(conversationId)
            ?: ConversationEntity(
                id = conversationId,
                title = "",
                createdAt = kotlin.time.Clock.System.now().toEpochMilliseconds(),
                updatedAt = kotlin.time.Clock.System.now().toEpochMilliseconds(),
            )
        dao.updateConversation(
            entity.copy(
                modeId = modeId,
                userPrompt = userPrompt?.takeIf { it.isNotBlank() },
                effectiveTemperature = temperature,
                effectiveTopP = topP,
                updatedAt = kotlin.time.Clock.System.now().toEpochMilliseconds(),
            ),
        )
    }

    override suspend fun deleteMessagesExceptLast(conversationId: String, keep: Int) {
        dao.deleteMessagesExceptLast(conversationId, keep)
    }

    /** 34 轮：压缩/删除后清理悬空 parentId/versionKey 引用。 */
    override suspend fun fixDanglingMessageReferences() {
        dao.fixDanglingParentIds()
        dao.fixDanglingVersionKeys()
    }

    private fun ConversationEntity.toDomain() = Conversation(
        id = id,
        title = title,
        createdAt = createdAt,
        updatedAt = updatedAt,
        archived = archived == 1,
        systemPrompt = systemPrompt,
        modeId = modeId,
        userPrompt = userPrompt,
        effectiveTemperature = effectiveTemperature,
        effectiveTopP = effectiveTopP,
        pinned = pinned == 1,
        titleAuto = titleAuto == 1,
    )

    private fun MessageEntity.toDomain(): ChatMessage {
        // 37 轮：工具调用记录反序列化（解析失败退化为普通助手消息，不影响会话展示）
        val calls = toolCalls?.let { runCatching { toolCallCodec.decode(it) }.getOrNull() } ?: emptyList()
        return ChatMessage(
            role = runCatching { MessageRole.valueOf(role) }.getOrDefault(MessageRole.USER),
            content = content,
            reasoning = reasoning,
            images = images?.split(IMAGE_SEPARATOR)?.filter { it.isNotBlank() } ?: emptyList(),
            searchPages = searchPages,
            id = id,
            version = version,
            versionKey = versionKey,
            usageId = usageId,
            parentId = parentId,
            toolCalls = calls,
            // 41 轮：步骤时间线反序列化（tool 步按 callId 回查 toolCalls，查不到丢掉该步；
            // 解析失败退化为空 = 旧渲染）
            agentSteps = agentSteps?.let { runCatching { agentStepCodec.decode(it, calls) }.getOrNull() }
                ?: emptyList(),
            agentNote = agentNote,
        )
    }

    /** 37 轮：ToolCallInfo 的 JSON 编解码（core/domain 是纯 Kotlin 无序列化插件，DTO 收敛在此）。 */
    @Serializable
    private data class ToolCallDto(
        val id: String,
        val name: String,
        val argumentsJson: String,
        val result: String? = null,
        val success: Boolean? = null,
    )

    /** 41 轮：AgentStep 的 JSON DTO（t=类型标记；v=文本步内容；id=tool 步的 callId 引用；53 轮 p=plan 步的任务数组 JSON 字符串）。 */
    @Serializable
    private data class AgentStepDto(
        val t: String,
        val v: String? = null,
        val id: String? = null,
        val p: String? = null,
    )

    /** 53 轮：PlanTask 的 JSON DTO（status 存枚举 name，decode 时非法值降级 PENDING）。 */
    @Serializable
    private data class PlanTaskDto(
        val id: String,
        val title: String,
        val description: String? = null,
        val status: String,
    )

    companion object {
        const val PLACEHOLDER_TITLE = "新对话"
        const val IMAGE_SEPARATOR = "\u0001"

        private val toolCallJson = Json { ignoreUnknownKeys = true }

        private val toolCallCodec = object {
            fun encode(list: List<ToolCallInfo>): String =
                toolCallJson.encodeToString(
                    kotlinx.serialization.builtins.ListSerializer(ToolCallDto.serializer()),
                    list.map { ToolCallDto(it.id, it.name, it.argumentsJson, it.result, it.success) },
                )

            fun decode(text: String): List<ToolCallInfo> =
                toolCallJson.decodeFromString(
                    kotlinx.serialization.builtins.ListSerializer(ToolCallDto.serializer()),
                    text,
                ).map { ToolCallInfo(it.id, it.name, it.argumentsJson, it.result, it.success) }
        }

        /**
         * 41 轮：AgentStep 的 JSON 编解码（模式照抄 toolCallCodec）。
         * 格式：[{"t":"think","v":".."},{"t":"tool","id":"call_xx"},{"t":"report","v":".."}]；
         * tool 步只存 callId 引用——[decode] 时按 id 回查消息的 toolCalls，查不到丢掉该步。
         * 53 轮：plan 步存 p=任务数组 JSON 字符串（PlanTaskDto 列表）——解析失败静默丢步（与
         * mapNotNull 既有行为一致），status 非法值降级 PENDING。
         */
        private val agentStepCodec = object {
            private val serializer = kotlinx.serialization.builtins.ListSerializer(AgentStepDto.serializer())
            private val planTasksSerializer = kotlinx.serialization.builtins.ListSerializer(PlanTaskDto.serializer())

            fun encode(list: List<AgentStep>): String =
                toolCallJson.encodeToString(
                    serializer,
                    list.map {
                        when (it) {
                            is AgentStep.Thinking -> AgentStepDto(t = "think", v = it.text)
                            is AgentStep.Tool -> AgentStepDto(t = "tool", id = it.callId)
                            is AgentStep.Report -> AgentStepDto(t = "report", v = it.text)
                            is AgentStep.Plan -> AgentStepDto(
                                t = "plan",
                                p = toolCallJson.encodeToString(
                                    planTasksSerializer,
                                    it.tasks.map { task ->
                                        PlanTaskDto(
                                            id = task.id,
                                            title = task.title,
                                            description = task.description,
                                            status = task.status.name,
                                        )
                                    },
                                ),
                            )
                        }
                    },
                )

            fun decode(text: String, calls: List<ToolCallInfo>): List<AgentStep> =
                toolCallJson.decodeFromString(serializer, text).mapNotNull { dto ->
                    when (dto.t) {
                        "think" -> dto.v?.let { AgentStep.Thinking(it) }
                        "report" -> dto.v?.let { AgentStep.Report(it) }
                        "tool" -> dto.id
                            ?.takeIf { id -> calls.any { it.id == id } }
                            ?.let { AgentStep.Tool(it) }
                        "plan" -> dto.p
                            ?.let { s ->
                                runCatching {
                                    toolCallJson.decodeFromString(planTasksSerializer, s).map { task ->
                                        PlanTask(
                                            id = task.id,
                                            title = task.title,
                                            description = task.description,
                                            status = PlanTaskStatus.entries.firstOrNull { it.name == task.status }
                                                ?: PlanTaskStatus.PENDING,
                                        )
                                    }
                                }.getOrNull()
                            }
                            ?.let { AgentStep.Plan(it) }
                        else -> null
                    }
                }
        }
    }
}
