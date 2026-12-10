package com.bamboomosaic.llmchat.core.domain

/** 用户 DIY 智能体模式（智能体经 save_agent_mode 创建，或后续手动管理）。 */
data class UserAgentMode(
    val id: String,      // UUID
    val name: String,    // ≤24 字（创建时已校验）
    val prompt: String,  // 模式提示词（追加在智能体系统说明之后）
)
