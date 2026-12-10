package com.bamboomosaic.llmchat.core.agent.skill

import com.bamboomosaic.llmchat.core.domain.UserAgentMode

/**
 * 47 轮：智能体模式注册表——5 个内置模式 + 用户 DIY 模式（save_agent_mode 工具创建，
 * 经 core/domain UserAgentMode 持久化）。模式 = 一段附加提示词，由 VM 解析后作为
 * AgentRunParams.agentModePrompt 传入引擎（追加在 AGENT_PREAMBLE + 技能之后）；
 * 另可按模式调整迭代轮次（[adjustedIterations]，VM 侧调用）。
 * 「standard」为空提示词的默认均衡行为，不附加任何指令。
 */
object AgentModes {

    const val STANDARD = "standard"
    const val DEV = "dev"
    const val FILE = "file"
    const val MAX = "max"
    const val ECON = "econ"

    /** 用户 DIY 模式 id 前缀（完整 id 形如 user:<uuid>）。 */
    const val USER_PREFIX = "user:"

    private val BUILT_IN_IDS = setOf(STANDARD, DEV, FILE, MAX, ECON)

    /** 是否内置模式 id（user:<uuid> 与未知 id 均为 false）。 */
    fun isBuiltIn(modeId: String): Boolean = modeId in BUILT_IN_IDS

    /**
     * 按模式 id 取附加提示词：内置 id 返回对应文案（standard 为空串）；
     * user:<uuid> 在 [userModes] 中匹配（去掉前缀的 id 或完整 id 均可）；未知 / 未匹配 → 空串。
     */
    fun promptFor(modeId: String, userModes: List<UserAgentMode>): String = when {
        modeId == STANDARD -> ""
        modeId == DEV -> "你当前处于开发模式，面向代码开发/修改/验证任务：" +
            "动手修改前必须先用 read_file/search_files 摸清现有代码结构与相关实现，不要凭空猜测；" +
            "修改时用 write_file/create_file/edit_file 把代码真实写入工作区；" +
            "改完必须用 run_code 验证（非 JavaScript 语言先翻译成等价 JS 验证算法），" +
            "根据运行输出修正直到验证通过；交付时说明验证方式与运行结果。"
        modeId == FILE -> "你当前处于文件模式，面向文档产出任务：" +
            "优先产出 Markdown 与 Office 文档（write_file/create_file/create_docx/create_xlsx，" +
            "图表可先写 SVG 再用 svg_to_png 转 PNG）；落盘前先列出文档结构大纲，再按结构逐文件写入；" +
            "全部写完后必须用 list_files + read_file 抽查关键文件，确认内容正确完整后再交付。"
        modeId == MAX -> "你当前处于最大模式，请发挥全部能力上限：" +
            "充分思考，把任务拆解到每个环节逐一落实；对关键结论做多角度校验，" +
            "交叉验证产物（写出的文件必须读回检查）；不遗漏边界情况与异常处理；" +
            "可以充分利用更多轮次与工具调用把任务做到位。"
        modeId == ECON -> "你当前处于节能模式，请最大程度节省 token 与轮次：" +
            "动手前先规划最少步骤，能一步完成绝不拆成两步；避免重复读取同一文件（首次读取记牢内容）；" +
            "压缩思考篇幅，直接执行；遇到无把握的关键决策用一次 ask_user 问清，而不是多次试错浪费轮次。"
        modeId.startsWith(USER_PREFIX) ->
            userModes.firstOrNull { modeId == USER_PREFIX + it.id || modeId == it.id }?.prompt ?: ""
        else -> ""
    }

    /**
     * 按模式调整迭代轮次：max → base×2（发挥上限）；econ → max(3, base/2)（省轮次但保底 3 轮）；
     * 其余模式不调整。
     */
    fun adjustedIterations(base: Int, modeId: String): Int = when (modeId) {
        MAX -> base * 2
        ECON -> maxOf(3, base / 2)
        else -> base
    }

    /** 内置模式中文名（user:<id> 由 UI 侧自取名称；未知 id 返回空串）。 */
    fun modeName(modeId: String): String = when (modeId) {
        STANDARD -> "标准模式"
        DEV -> "开发模式"
        FILE -> "文件模式"
        MAX -> "最大模式"
        ECON -> "节能模式"
        else -> ""
    }
}
