package com.bamboomosaic.llmchat.core.agent.skill

import com.bamboomosaic.llmchat.core.domain.UserAgentMode

/**
 * 47 轮：智能体模式注册表——5 个内置模式 + 用户 DIY 模式（save_agent_mode 工具创建，
 * 经 core/domain UserAgentMode 持久化）。模式 = 一段附加提示词，由 VM 解析后作为
 * AgentRunParams.agentModePrompt 传入引擎（追加在 AGENT_PREAMBLE + 技能之后）；
 * 另可按模式调整迭代轮次（[adjustedIterations]，VM 侧调用）。
 * 50 轮：模式升级为「提示词 + 预算 + 系统级限制三件套」（allowedTools / readFileMaxChars /
 * workStyle），内部改为数据驱动（[ModeDef]），内置与用户模式统一走 [defFor] 解析。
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

    /** 50 轮：模式预算默认值（用户模式缺省 / 非法回退、standard/dev/file 档位）。 */
    const val DEFAULT_BUDGET = 5_000_000L

    /**
     * 50 轮：模式定义（内置模式用常量，用户模式解析时临时构造）。
     * [allowedTools] 系统级工具白名单（null=不限制）；[readFileMaxChars] read_file 结果回传上限
     * （null=引擎默认）；[workStyle] 工作节奏偏好（""=不附加）。内置五模式三者全空——按约定预设留空。
     */
    private data class ModeDef(
        val id: String,
        val prompt: String,
        val budget: Long,
        val allowedTools: Set<String>? = null,
        val readFileMaxChars: Int? = null,
        val workStyle: String = "",
    )

    private val STANDARD_DEF = ModeDef(id = STANDARD, prompt = "", budget = DEFAULT_BUDGET)

    private val DEV_DEF = ModeDef(
        id = DEV,
        prompt = "你当前处于开发模式，面向代码开发/修改/验证任务：" +
            "动手修改前必须先用 read_file/search_files 摸清现有代码结构与相关实现，不要凭空猜测；" +
            "修改时用 write_file/create_file/edit_file 把代码真实写入工作区；" +
            "改完必须用 run_code 验证（非 JavaScript 语言先翻译成等价 JS 验证算法），" +
            "根据运行输出修正直到验证通过；交付时说明验证方式与运行结果。",
        budget = DEFAULT_BUDGET,
    )

    private val FILE_DEF = ModeDef(
        id = FILE,
        prompt = "你当前处于文件模式，面向文档产出任务：" +
            "优先产出 Markdown 与 Office 文档（write_file/create_file/create_docx/create_xlsx，" +
            "图表可先写 SVG 再用 svg_to_png 转 PNG）；落盘前先列出文档结构大纲，再按结构逐文件写入；" +
            "全部写完后必须用 list_files + read_file 抽查关键文件，确认内容正确完整后再交付。",
        budget = DEFAULT_BUDGET,
    )

    private val MAX_DEF = ModeDef(
        id = MAX,
        prompt = "你当前处于最大模式，请发挥全部能力上限：" +
            "充分思考，把任务拆解到每个环节逐一落实；对关键结论做多角度校验，" +
            "交叉验证产物（写出的文件必须读回检查）；不遗漏边界情况与异常处理；" +
            "可以充分利用更多轮次与工具调用把任务做到位。",
        budget = 20_000_000L,
    )

    private val ECON_DEF = ModeDef(
        id = ECON,
        prompt = "你当前处于节能模式，请最大程度节省 token 与轮次：" +
            "动手前先规划最少步骤，能一步完成绝不拆成两步；避免重复读取同一文件（首次读取记牢内容）；" +
            "压缩思考篇幅，直接执行；遇到无把握的关键决策用一次 ask_user 问清，而不是多次试错浪费轮次。",
        budget = 1_000_000L,
    )

    private val BUILT_IN_DEFS = listOf(STANDARD_DEF, DEV_DEF, FILE_DEF, MAX_DEF, ECON_DEF)

    private val BUILT_IN_IDS = BUILT_IN_DEFS.map { it.id }.toSet()

    /** 是否内置模式 id（user:<uuid> 与未知 id 均为 false）。 */
    fun isBuiltIn(modeId: String): Boolean = modeId in BUILT_IN_IDS

    /**
     * 50 轮：统一解析器——内置 id 返回对应 def；user:<uuid>（或去前缀裸 id）在 [userModes]
     * 中命中则临时构造 def（prompt/budget 照搬，allowedTools/readFileMaxChars/workStyle 取模式自带值）；
     * 未知 / 未匹配 → null。内置 id 优先，不被用户模式同名劫持（与既有语义一致）。
     */
    private fun defFor(modeId: String, userModes: List<UserAgentMode>): ModeDef? {
        BUILT_IN_DEFS.firstOrNull { it.id == modeId }?.let { return it }
        // 与既有语义一致：user:<uuid> 与去前缀裸 id 均可匹配（内置 id 已在上面优先返回，不被劫持）
        val mode = userModes.firstOrNull { modeId == USER_PREFIX + it.id || modeId == it.id }
            ?: return null
        return ModeDef(
            id = modeId,
            prompt = mode.prompt,
            budget = mode.budget.takeIf { it > 0 } ?: DEFAULT_BUDGET,
            allowedTools = mode.allowedTools?.takeIf { it.isNotEmpty() }?.toSet(),
            readFileMaxChars = mode.readFileMaxChars?.takeIf { it in MIN_READ_CAP..MAX_READ_CAP },
            workStyle = mode.workStyle.takeIf { it == WORK_STYLE_ONE_SHOT || it == WORK_STYLE_INCREMENTAL } ?: "",
        )
    }

    /**
     * 按模式 id 取附加提示词：内置 id 返回对应文案（standard 为空串）；
     * user:<uuid> 在 [userModes] 中匹配（去掉前缀的 id 或完整 id 均可）；未知 / 未匹配 → 空串。
     */
    fun promptFor(modeId: String, userModes: List<UserAgentMode>): String =
        defFor(modeId, userModes)?.prompt ?: ""

    /**
     * 按模式调整迭代轮次：max → base×2（发挥上限）；econ → max(3, base/2)（省轮次但保底 3 轮）；
     * 其余模式不调整。结果统一封顶 100（与全局设置上限一致；base 已在设置层钳制 1~100）。
     */
    fun adjustedIterations(base: Int, modeId: String): Int = when (modeId) {
        MAX -> (base * 2).coerceAtMost(100)
        ECON -> maxOf(3, base / 2).coerceAtMost(100)
        else -> base.coerceAtMost(100)
    }

    /**
     * 50 轮：按模式取 Token 预算（AgentRunParams.tokenBudget，引擎累计熔断用）——
     * 标准/开发/文件 = 5,000,000；最大 = 20,000,000；节能 = 1,000,000；
     * user:<uuid> 取该模式自带 budget（≤0 / 缺失回退 5,000,000）；未知 id 回退 5,000,000。
     * 匹配语义与 [promptFor] 一致（user:<uuid> 与去前缀裸 id 均可；内置 id 优先，不被用户模式同名劫持）。
     */
    fun budgetFor(modeId: String, userModes: List<UserAgentMode>): Long =
        defFor(modeId, userModes)?.budget ?: DEFAULT_BUDGET

    /** 内置模式中文名（user:<id> 由 UI 侧自取名称；未知 id 返回空串）。 */
    fun modeName(modeId: String): String = when (modeId) {
        STANDARD -> "标准模式"
        DEV -> "开发模式"
        FILE -> "文件模式"
        MAX -> "最大模式"
        ECON -> "节能模式"
        else -> ""
    }

    // ===== 50 轮：模式级系统限制三件套（VM 组装 AgentRunParams 时消费） =====

    /** workStyle 合法值（save_agent_mode / UserAgentMode.workStyle 共用）。 */
    const val WORK_STYLE_ONE_SHOT = "one_shot"
    const val WORK_STYLE_INCREMENTAL = "incremental"

    /** readFileMaxChars 合法范围（越界视为非法回退引擎默认）。 */
    const val MIN_READ_CAP = 5_000
    const val MAX_READ_CAP = 100_000

    /**
     * 模式级工具白名单（系统级限制）；null = 不限制（全工具）。VM 侧与技能白名单取交集后
     * 传入 AgentRunParams.allowedTools。内置五模式均为 null；未知 id → null（不限制）。
     */
    fun allowedToolsFor(modeId: String, userModes: List<UserAgentMode>): Set<String>? =
        defFor(modeId, userModes)?.allowedTools

    /**
     * 模式级 read_file 结果回传字符上限；null = 引擎默认（100_000）。
     * 合法范围 [MIN_READ_CAP]..[MAX_READ_CAP]，越界值视为非法回退 null；未知 id → null。
     */
    fun readFileMaxCharsFor(modeId: String, userModes: List<UserAgentMode>): Int? =
        defFor(modeId, userModes)?.readFileMaxChars

    /**
     * 模式级工作节奏偏好提示行（VM 拼接在 agentModePrompt 之后；空串 = 不附加）。
     * one_shot → 一次性做完；incremental → 小步多轮；其他/空/未知 id → ""。
     */
    fun workStyleLineFor(modeId: String, userModes: List<UserAgentMode>): String = when (
        defFor(modeId, userModes)?.workStyle
    ) {
        WORK_STYLE_ONE_SHOT ->
            "\n\n[工作偏好] 尽量一次性完成任务：单轮尽可能多做几步（可并行多个工具调用），减少不必要的来回确认。"
        WORK_STYLE_INCREMENTAL ->
            "\n\n[工作偏好] 小步推进：每轮只做少量操作（1~2 个工具调用）并简短汇报进展，通过多轮迭代完成整个任务。"
        else -> ""
    }
}
