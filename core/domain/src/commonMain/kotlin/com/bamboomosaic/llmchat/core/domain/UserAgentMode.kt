package com.bamboomosaic.llmchat.core.domain

/** 用户 DIY 智能体模式（智能体经 save_agent_mode 创建，或后续手动管理）。 */
data class UserAgentMode(
    val id: String,      // UUID
    val name: String,    // ≤24 字（创建时已校验）
    val prompt: String,  // 模式提示词（追加在智能体系统说明之后）
    // 50 轮：模式自带 Token 预算（AgentModes.budgetFor 消费）；默认 5M，旧数据 JSON 缺字段走默认
    val budget: Long = 5_000_000,
    // 50 轮：模式级系统限制三件套（AgentModes.allowedToolsFor / readFileMaxCharsFor / workStyleLineFor 消费）；
    // 旧数据 JSON 缺字段走默认（不限制 / 默认读取上限 / 不附加节奏偏好）
    /** 系统级工具白名单；null = 不限制（全工具）。与技能白名单取交集后在 AgentRunParams.allowedTools 生效。 */
    val allowedTools: List<String>? = null,
    /** 系统级 read_file 结果回传字符上限（5_000..100_000）；null = 引擎默认 100_000。 */
    val readFileMaxChars: Int? = null,
    /** 提示词级工作节奏偏好：""=不附加 / "one_shot"=一次性做完 / "incremental"=小步多轮。 */
    val workStyle: String = "",
    // 56 轮：思考方式与思考强度；旧数据 JSON 缺字段走默认（不注入 / 跟随 ApiConfig）
    /** 56 轮：思考方式——用户自由文本，由引擎拼接进智能体模式指令；空串 = 不注入。 */
    val thinkingStyle: String = "",
    /** 56 轮：思考强度覆盖（off/low/medium/high）；空串 = 跟随 ApiConfig.thinkingEffort。 */
    val thinkingEffort: String = "",
)
