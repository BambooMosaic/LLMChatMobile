package com.bamboomosaic.llmchat.core.agent.skill

import com.bamboomosaic.llmchat.core.domain.AppLanguage

/**
 * 智能体内置技能：一条技能 = 附加系统提示词 + 工具白名单。
 * [systemPrompt] 为空且 [allowedTools] 为 null 的「默认」技能 = 无附加约束（等同原智能体行为）。
 * 工具名必须与 tools/ 目录下各 AgentTool 的 name 一致：
 * web_search / web_read / browser_read / run_code / create_file / write_file / edit_file / read_file / list_files / delete_file /
 * search_files / download_file / exec_ssh / exec_termux / create_docx / create_xlsx / svg_to_png / ask_user。
 */
data class AgentSkill(
    val id: String,
    /** 附加系统提示词（追加在 AGENT_PREAMBLE 之后；默认技能为空串）。 */
    val systemPrompt: String,
    /** 工具白名单；null = 全部工具。引擎侧双重约束：声明子集 + 越权调用拒绝执行。 */
    val allowedTools: Set<String>?,
    // ===== 名称 / 描述三语（UI 侧按 settings.language 显示）=====
    val nameZhCN: String,
    val nameZhTW: String,
    val nameEn: String,
    val descZhCN: String,
    val descZhTW: String,
    val descEn: String,
) {
    /** 按 UI 语言取技能名。 */
    fun label(language: AppLanguage): String = when (language) {
        AppLanguage.TRADITIONAL_CHINESE -> nameZhTW
        AppLanguage.ENGLISH -> nameEn
        else -> nameZhCN
    }

    /** 按 UI 语言取技能描述。 */
    fun description(language: AppLanguage): String = when (language) {
        AppLanguage.TRADITIONAL_CHINESE -> descZhTW
        AppLanguage.ENGLISH -> descEn
        else -> descZhCN
    }
}

/** 内置技能注册表（本轮仅静态内置，不做导入/自定义）。 */
object BuiltInSkills {

    /** 默认技能 id（未绑定任何技能时的兜底值）。 */
    const val DEFAULT_ID = "default"

    /** 默认技能：无附加提示词、全部工具（= 既有智能体行为）。 */
    val DEFAULT = AgentSkill(
        id = DEFAULT_ID,
        systemPrompt = "",
        allowedTools = null,
        nameZhCN = "默认",
        nameZhTW = "預設",
        nameEn = "Default",
        descZhCN = "不附加任何技能约束，可使用全部工具",
        descZhTW = "不附加任何技能約束，可使用全部工具",
        descEn = "No skill constraints; all tools available",
    )

    /** 代码助手：写文件 → 跑代码验证 → 修正 → 交付；禁用联网浏览工具（可 download_file 拉资源、ask_user 问决策）。 */
    val CODER = AgentSkill(
        id = "coder",
        systemPrompt = "你当前以「代码助手」技能工作，必须遵循以下开发流程：" +
            "先用 create_file/write_file 把代码真实写入工作区（不要只贴在回答里）；" +
            "然后用 run_code 验证核心逻辑（非 JavaScript 语言先翻译成等价 JS 验证算法）；" +
            "根据运行输出修正代码，直到验证通过；" +
            "只有验证通过后才交付，交付时说明验证方式与运行结果。",
        allowedTools = setOf(
            "run_code", "create_file", "write_file", "edit_file", "read_file", "list_files", "delete_file",
            "search_files", "download_file", "ask_user",
        ),
        nameZhCN = "代码助手",
        nameZhTW = "程式碼助手",
        nameEn = "Coder",
        descZhCN = "写代码进工作区并用 run_code 验证后交付（不含联网工具）",
        descZhTW = "寫程式碼進工作區並用 run_code 驗證後交付（不含聯網工具）",
        descEn = "Writes code into the workspace, verifies with run_code, then delivers (no web tools)",
    )

    /** 网页研究员：先搜后读、标注来源、输出结构化摘要；不写工作区文件（download_file 可存档资料）。 */
    val RESEARCHER = AgentSkill(
        id = "researcher",
        systemPrompt = "你当前以「网页研究员」技能工作，必须遵循以下研究流程：" +
            "先 web_search 搜索，再 web_read 阅读关键网页获取全文细节（动态/SPA 页面改用 browser_read 真实渲染）；" +
            "回答中的关键结论必须标注来源（网页标题或链接）；" +
            "最终输出结构化的中文摘要（分点/分节，便于阅读）；" +
            "不要写任何文件（重要资料可用 download_file 存档到工作区），研究结论直接在回答中给出。",
        allowedTools = setOf("web_search", "web_read", "browser_read", "download_file", "ask_user"),
        nameZhCN = "网页研究员",
        nameZhTW = "網頁研究員",
        nameEn = "Researcher",
        descZhCN = "先搜索后阅读网页，输出带来源的结构化中文摘要（不写文件）",
        descZhTW = "先搜尋後閱讀網頁，輸出帶來源的結構化中文摘要（不寫檔案）",
        descEn = "Searches then reads pages, outputs a structured sourced summary (no file writes)",
    )

    /** 工作区管家：只用文件工具整理工作区，改动前列出现状并说明计划。 */
    val ORGANIZER = AgentSkill(
        id = "organizer",
        systemPrompt = "你当前以「工作区管家」技能工作，只能使用文件工具整理/重构当前工作区：" +
            "改动前必须先用 list_files 了解工作区现状，并向用户说明整理计划；" +
            "重命名、移动（新建+删除）、内容修订等操作按计划逐步执行；" +
            "不要使用联网与代码运行工具；整理完成后汇报实际改动清单。",
        allowedTools = setOf("list_files", "read_file", "create_file", "write_file", "edit_file", "delete_file", "search_files", "ask_user"),
        nameZhCN = "工作区管家",
        nameZhTW = "工作區管家",
        nameEn = "Organizer",
        descZhCN = "只用文件工具整理/重构工作区，改动前列出现状并说明计划",
        descZhTW = "只用檔案工具整理/重構工作區，改動前列出現狀並說明計劃",
        descEn = "Tidies the workspace with file tools only; lists files and explains the plan first",
    )

    /** 研究员报告：联网调研 → 精读关键网页 → 结构化 md 报告落盘工作区。 */
    val RESEARCH_MD = AgentSkill(
        id = "research_md",
        systemPrompt = "你当前以「研究员报告」技能工作：围绕用户主题先 web_search 搜索、" +
            "再 web_read/browser_read 精读关键网页（重要资料可用 download_file 存档到工作区），" +
            "把结论整合成结构化中文 Markdown 报告（分节、要点、来源链接），" +
            "最后必须用 write_file/create_file 把报告保存到工作区（文件名含主题关键词，如 ai_发展报告.md），" +
            "并在回答中给出文件名与核心结论摘要。遇到关键歧义可用 ask_user 向用户确认方向。",
        allowedTools = setOf(
            "web_search", "web_read", "browser_read", "download_file",
            "write_file", "create_file", "read_file", "edit_file", "list_files", "search_files", "ask_user",
        ),
        nameZhCN = "研究员报告",
        nameZhTW = "研究員報告",
        nameEn = "Research report",
        descZhCN = "联网调研并生成结构化 md 报告保存到工作区",
        descZhTW = "聯網調研並生成結構化 md 報告儲存到工作區",
        descEn = "Researches online and saves a structured Markdown report to the workspace",
    )

    /** 全部内置技能（选择弹窗展示顺序）。 */
    val ALL: List<AgentSkill> = listOf(DEFAULT, CODER, RESEARCHER, ORGANIZER, RESEARCH_MD)

    /**
     * 按 id 查技能；找不到（脏数据/未知 id）回退默认技能（调用方无需再判空）。
     */
    fun find(id: String?): AgentSkill =
        ALL.firstOrNull { it.id == id } ?: DEFAULT
}
