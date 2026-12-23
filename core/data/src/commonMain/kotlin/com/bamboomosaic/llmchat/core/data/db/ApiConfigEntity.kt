package com.bamboomosaic.llmchat.core.data.db

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey
import kotlinx.serialization.Serializable

/** 一套可保存的 API 配置。@Serializable：29 轮全量备份直接序列化实体。 */
@Serializable
@Entity(tableName = "api_configs")
data class ApiConfigEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val provider: String,
    val baseUrl: String,
    val apiKey: String,
    val model: String,
    /** 1 = 支持深度思考 */
    val supportReasoning: Int = 0,
    /** 1 = 默认配置（全局只有一条为 1，由 Dao 的 CASE 语句维护） */
    val isDefault: Int = 0,
    /** 该配置独立的最大上下文长度；null = 用全局默认。 */
    val maxContextTokens: Int? = null,
    /** 该配置独立的最大输出长度；null = 用全局默认。 */
    val maxOutputTokens: Int? = null,
    /**
     * 56 轮：API 思考强度（null = 跟随默认不发参数；off/low/medium/high）。
     * 列名显式定成 MIGRATION_15_16 的 thinking_effort（snake_case，与旧列 camelCase 风格不一致属有意为之，
     * Room 打开时按列名校验 schema，两边必须一致）。@Serializable 默认值保证 29 轮备份兼容。
     */
    @ColumnInfo(name = "thinking_effort")
    val thinkingEffort: String? = null,
)
