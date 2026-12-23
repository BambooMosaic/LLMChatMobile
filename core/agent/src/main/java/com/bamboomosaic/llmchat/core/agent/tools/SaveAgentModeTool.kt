package com.bamboomosaic.llmchat.core.agent.tools

import com.bamboomosaic.llmchat.core.agent.AgentTool
import com.bamboomosaic.llmchat.core.agent.ToolContext
import com.bamboomosaic.llmchat.core.agent.ToolExecutionResult
import com.bamboomosaic.llmchat.core.agent.ToolRegistry
import com.bamboomosaic.llmchat.core.agent.skill.AgentModes
import com.bamboomosaic.llmchat.core.domain.SettingsRepository
import com.bamboomosaic.llmchat.core.domain.UserAgentMode
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import java.util.UUID

/**
 * 47 轮：DIY 智能体模式工具（save_agent_mode）——Agent 可按用户描述创建自定义模式。
 * 持久化走 SettingsRepository.observeUserAgentModes/setUserAgentModes（DataStore JSON 列表，
 * 与 UI 侧模式管理同源）；id 用 UUID。
 * 创建的模式在模式选择菜单立即可用（UI 直接读同一列表）。
 * 50 轮：新增三个可选模式字段——allowed_tools（系统级工具白名单，逐个校验必须存在于
 * 工具注册表，参考 save_skill 同款 registryProvider 延迟注入——本工具自身也在注册表里，
 * 构造期引用会成环，故由 AgentModule 用 holder 回填）/ read_file_max_chars（clamp
 * 5000~100000）/ work_style（仅接受 one_shot/incremental，其他值忽略为空）。
 * 50 轮（修复）：同名模式从「新建+后缀 _2/_3」改为**幂等更新（upsert）**——按 name 精确匹配
 * （trim 后相等）找到现有模式即原地覆盖（id 保持不变；token_budget 等可选参数未传时沿用原值，
 * 重试安全的重复调用不再堆积副本），未找到才走新建。返回消息区分创建/更新供模型自查。
 * 56 轮：新增可选参数 thinking_preset（思考预设：short_direct/standard/deep_plan）——
 * 显式传空串 = 清除为 NONE；未传 = 更新沿用原值、新建 NONE
 * （沿用 50 轮可选参数重试安全约定）。上轮 UI 自由文本方案未给本工具加过参数，本轮首次接入。
 * 57 轮：thinking_preset 升级双语义——接受共享 id **或任意自定义文本**（成为该模式专属预设
 * 原文，trim 后收下，不再非法值失败；只写正在保存的模式，天然不影响其他模式）；
 * 空串仍 = 清除为 NONE、未传仍 = 更新沿用原值。
 */
class SaveAgentModeTool(
    private val settingsRepository: SettingsRepository,
    private val registryProvider: () -> ToolRegistry?,
) : AgentTool {

    override val name = "save_agent_mode"

    override val description =
        "创建一个自定义智能体模式（同名模式已存在时为幂等更新，不会产生 _2/_3 副本；删除用 delete_agent_mode）。" +
            "创建后立即出现在模式选择菜单，用户可一键切换。当用户明确表示「把这套工作方式保存为一个模式」" +
            "「我想自定义一个智能体模式」或描述了一套以后要反复套用的固定工作方式时使用。" +
            "可用 thinking_preset 参数一并指定该模式的思考预设（思考方式与深度的整体基调）。"

    override val parametersJson =
        """{"type":"object","properties":{"name":{"type":"string","description":"模式名（≤24字，如 周报助手）"},"prompt":{"type":"string","description":"模式提示词（追加在智能体系统说明之后，≤20000字）"},"token_budget":{"type":"integer","description":"该模式的 Token 预算（可选，范围 200000~50000000，默认 5000000）。大任务多的模式设大一些，节能类设小一些。同名模式已存在时为更新其预算；未传则保留原预算"},"allowed_tools":{"type":"string","description":"可选：逗号分隔的工具白名单（限制该模式可用的工具，必须从这些真实工具名中选：web_search, web_read, browser_read, search_files, run_code, create_file, write_file, edit_file, read_file, list_files, delete_file, download_file, exec_ssh, exec_termux, create_docx, create_xlsx, svg_to_png, ask_user, save_skill, save_agent_mode, delete_agent_mode；省略=不限制，同名更新时未传则保留原白名单）"},"read_file_max_chars":{"type":"integer","description":"可选：该模式下 read_file 结果的字符上限（5000~100000，默认 100000）。同名更新时未传则保留原值"},"work_style":{"type":"string","enum":["","one_shot","incremental"],"description":"可选：整体工作偏好。one_shot=尽量一次性完成（单轮多工具并行）；incremental=小步多轮（每轮少量操作+简短汇报）；非法值忽略（按不约束处理）"},"thinking_preset":{"type":"string","description":"可选：思考预设——共享 id（short_direct=简短直接 / standard=标准平衡 / deep_plan=深度规划）或本模式专属预设文本（任意非共享 id 的非空文本，将原样作为该模式自己的思考注入，不影响其他模式）；省略=更新沿用原值、新建=跟随默认（不注入思考偏好）；传空串=清除为跟随默认"}},"required":["name","prompt"]}"""

    override suspend fun execute(argsJson: String, context: ToolContext): ToolExecutionResult = try {
        doExecute(argsJson)
    } catch (e: Exception) {
        // 校验类错误（未知工具/注册表不可用）与意外异常统一转失败结果，不抛出
        ToolExecutionResult(false, "创建智能体模式失败：${e.message ?: e.javaClass.simpleName}")
    }

    private suspend fun doExecute(argsJson: String): ToolExecutionResult {
        val obj = parseArgs(argsJson)
            ?: return ToolExecutionResult(false, "参数解析失败，需要 name 与 prompt")

        val name = obj.scalar("name")
        if (name.isEmpty()) return ToolExecutionResult(false, "缺少 name：请提供模式名（≤24字）")
        if (name.length > MAX_NAME_LENGTH) {
            return ToolExecutionResult(false, "模式名过长（${name.length} 字），上限 $MAX_NAME_LENGTH 字，请缩短后重试")
        }
        val prompt = obj.scalar("prompt")
        if (prompt.isEmpty()) return ToolExecutionResult(false, "缺少 prompt：请提供模式提示词（追加在智能体系统说明之后的行为指令）")
        if (prompt.length > MAX_PROMPT_LENGTH) {
            return ToolExecutionResult(false, "模式提示词过长（${prompt.length} 字），上限 $MAX_PROMPT_LENGTH 字，请精简后重试")
        }

        val existing = runCatching { settingsRepository.observeUserAgentModes().first() }
            .getOrElse { return ToolExecutionResult(false, "读取现有模式列表失败：${it.message ?: it.javaClass.simpleName}") }

        // 50 轮：可选参数统一「有效传入才生效」——未传/解析失败时更新路径沿用原值、新建路径取默认。
        // 这是幂等 upsert 的重试安全关键：模型重发同一调用时，没带的可选参数不会把旧配置意外改掉
        val budgetArg = (obj["token_budget"] as? JsonPrimitive)?.longOrNull
        val allowedToolsRequested = obj.containsKey("allowed_tools")
        val allowedToolsResolved = if (allowedToolsRequested) resolveAllowedTools(obj) else null
        val readFileMaxCharsArg = (obj["read_file_max_chars"] as? JsonPrimitive)?.intOrNull
            ?.takeIf { it > 0 }?.coerceIn(MIN_READ_FILE_CHARS, MAX_READ_FILE_CHARS)
        val workStyleRequested = obj.containsKey("work_style")
        val workStyleArg = obj.scalar("work_style").takeIf {
            it == AgentModes.WORK_STYLE_ONE_SHOT || it == AgentModes.WORK_STYLE_INCREMENTAL
        } ?: ""

        // 57 轮：thinking_preset 双语义——共享 id 或任意自定义文本均收下（trim 后由 scalar 完成），
        // 成为该模式专属预设原文；显式传空串 = 清除为 NONE；未传 = 更新路径沿用原值、新建路径 NONE
        // （重试安全，同 50 轮可选参数约定）。只写正在保存的模式，天然不影响其他模式。
        val thinkingPresetRequested = obj.containsKey("thinking_preset")
        val thinkingPresetArg = obj.scalar("thinking_preset")

        // 50 轮（修复）：按 name 精确匹配（trim 后相等）——命中即原地更新（id/name 保持不变），
        // 未命中才新建（UUID id）；不再「同名新建+后缀」（真机 e2e 实测重试会堆积 _2/_3 副本）
        val target = existing.firstOrNull { it.name.trim() == name }
        val next: List<UserAgentMode> = if (target != null) {
            val updated = target.copy(
                prompt = prompt,
                budget = budgetArg?.coerceIn(MIN_TOKEN_BUDGET, MAX_TOKEN_BUDGET) ?: target.budget,
                allowedTools = if (allowedToolsRequested) allowedToolsResolved?.toList() else target.allowedTools,
                readFileMaxChars = readFileMaxCharsArg ?: target.readFileMaxChars,
                workStyle = if (workStyleRequested) workStyleArg else target.workStyle,
                // 57 轮：未传沿用原值；传空串 → NONE（清除）；传非空（共享 id 或专属文本）→ 覆盖
                thinkingPreset = if (thinkingPresetRequested) thinkingPresetArg else target.thinkingPreset,
            )
            existing.map { if (it.id == target.id) updated else it }
        } else {
            existing + UserAgentMode(
                id = UUID.randomUUID().toString(),
                name = name,
                prompt = prompt,
                budget = budgetArg?.coerceIn(MIN_TOKEN_BUDGET, MAX_TOKEN_BUDGET) ?: DEFAULT_TOKEN_BUDGET,
                allowedTools = allowedToolsResolved?.toList(),
                readFileMaxChars = readFileMaxCharsArg,
                workStyle = workStyleArg,
                // 57 轮：未传 / 传空串 → NONE（""）；非空即写入（共享 id 或本模式专属预设文本）
                thinkingPreset = thinkingPresetArg,
            )
        }
        runCatching { settingsRepository.setUserAgentModes(next) }
            .getOrElse { return ToolExecutionResult(false, "保存模式列表失败：${it.message ?: it.javaClass.simpleName}") }

        return if (target != null) {
            ToolExecutionResult(true, "已更新已有模式「${target.name}」（同名覆盖），未传参数沿用原值，在模式选择菜单可用。")
        } else {
            ToolExecutionResult(true, "已创建智能体模式「$name」，在模式选择菜单可用。")
        }
    }

    /**
     * 50 轮：解析 allowed_tools——缺失/空白 → null（不限制工具）；否则拆分后逐个校验，
     * 注册表不可用或存在未知工具名时抛异常（由 execute 统一转失败结果并列出可用工具）。
     * 校验方式与 SaveSkillTool 同款（registryProvider 延迟取注册表，避免构造环）。
     */
    private fun resolveAllowedTools(obj: JsonObject): Set<String>? {
        val raw = obj.scalar("allowed_tools")
        if (raw.isEmpty()) return null
        val tools = raw.split(',').map { it.trim() }.filter { it.isNotEmpty() }
        if (tools.isEmpty()) return null
        val known = registryProvider()?.specs()?.map { it.name }?.toSet()
            ?: error("工具注册表不可用，无法校验 allowed_tools")
        val unknown = tools.filter { it !in known }
        check(unknown.isEmpty()) {
            "未知工具：${unknown.joinToString("、")}。可用工具：${known.sorted().joinToString("、")}"
        }
        return tools.toSet()
    }

    private companion object {
        const val MAX_NAME_LENGTH = 24
        // 49 轮：4000 → 20000（与 SaveSkillTool / SkillImporter 同步放宽）
        const val MAX_PROMPT_LENGTH = 20_000
        // 50 轮：模式 Token 预算边界（token_budget 参数）
        const val MIN_TOKEN_BUDGET = 200_000L
        const val MAX_TOKEN_BUDGET = 50_000_000L
        const val DEFAULT_TOKEN_BUDGET = 5_000_000L
        // 50 轮：read_file_max_chars 边界（与 AgentModes.MIN/MAX_READ_CAP 对齐，clamp 到界内）
        const val MIN_READ_FILE_CHARS = 5_000
        const val MAX_READ_FILE_CHARS = 100_000
    }
}

// ===== 与 SearchTool 同款文件私有 JSON 解析小件 =====

/** 解析 JSON 对象参数；非法 JSON / 非对象返回 null。 */
private fun parseArgs(argsJson: String): JsonObject? = try {
    Json.parseToJsonElement(argsJson) as? JsonObject
} catch (e: Exception) {
    null
}

/** 取对象某键的标量文本（缺失或 null 返回空串）。 */
private fun JsonObject.scalar(key: String): String =
    (this[key] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
