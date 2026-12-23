package com.bamboomosaic.llmchat.core.agent.skill

/** 56 轮：思考预设——思考方式+提示词强度合体的命名模板，作为模式规则存储。 */
object ThinkingPresets {

    /** 不注入任何思考偏好（跟随模型默认）。 */
    const val NONE = ""

    /** 简短直接：思考几句话抓要点，立即调工具。 */
    const val SHORT_DIRECT = "short_direct"

    /** 标准平衡：先要点规划再执行。 */
    const val STANDARD = "standard"

    /** 深度规划：思考里完成完整方案与代码推演再落盘。 */
    const val DEEP_PLAN = "deep_plan"

    /** 全部可选预设 id（NONE 是「未选择/不注入」的空值语义，不入可选列表）。 */
    val ALL = listOf(SHORT_DIRECT, STANDARD, DEEP_PLAN)

    /** 是否合法预设 id（仅三个具名预设；NONE/空串与未知 id 均为 false）。57 轮起与 [isSharedId] 同口径。 */
    fun isValid(id: String): Boolean = id in ALL

    // ===== 57 轮：模式专属预设（双语义）=====

    /**
     * 57 轮：共享预设 id 判定（仅三个具名预设）；非共享 id 的非空文本不视为非法，
     * 而是视为该模式的**专属预设原文**（见 [lineFor]），原样注入、与其他模式互不影响。
     */
    fun isSharedId(id: String): Boolean = id in ALL

    /**
     * 57 轮：双语义注入正文（不含 `[思考预设]` 前缀——前缀由 AgentModes 统一拼接成完整注入行）：
     * 共享 id → 对应模板文本（[promptFor]）；其他非空文本 → trim 后的专属原文原样返回；
     * 空白 / NONE → ""（不注入）。
     */
    fun lineFor(value: String): String = when {
        value.isBlank() -> ""
        isSharedId(value) -> promptFor(value)
        else -> value.trim()
    }

    /** 模型侧注入文本（拼进智能体模式指令）。NONE 或未知 id 返回 ""。 */
    fun promptFor(id: String): String = when (id) {
        SHORT_DIRECT ->
            "思考保持极简（不超过三五句话抓要点），严禁在思考里写完整代码或长篇规划；" +
                "确定要点后立即发起工具调用执行，边做边调整。"
        STANDARD ->
            "先以要点形式做简短规划（做什么、顺序），然后逐步用工具执行；不要在思考里写完整代码。"
        DEEP_PLAN ->
            "允许在思考中完成完整方案设计与关键代码推演，但最终交付仍必须通过工具写入文件；" +
                "思考完成后一次性高效执行。"
        else -> ""
    }
}
