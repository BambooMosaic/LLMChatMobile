package com.bamboomosaic.llmchat.core.agent.skill

import com.bamboomosaic.llmchat.core.domain.AppLanguage

/**
 * 一条技能 = 附加系统提示词 + 工具白名单（原 BuiltInSkills.kt 中的模型定义，47 轮起内置技能
 * 注册表全部移除，技能注册表 = 用户导入（SkillImporter）/ 经 save_skill 工具保存的技能，
 * 二者共用本模型与「skills 目录 <id>.md 文件」持久化机制）。
 * 工具名必须与 tools/ 目录下各 AgentTool 的 name 一致：
 * web_search / web_read / browser_read / run_code / create_file / write_file / edit_file / read_file / list_files / delete_file /
 * search_files / download_file / exec_ssh / exec_termux / create_docx / create_xlsx / svg_to_png / ask_user /
 * save_skill / save_agent_mode。
 */
data class AgentSkill(
    val id: String,
    /** 附加系统提示词（追加在 AGENT_PREAMBLE 之后）。 */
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
