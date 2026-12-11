package com.bamboomosaic.llmchat.core.agent.skill

/**
 * SKILL.md 格式导入解析器（43 轮）。
 *
 * 格式：可选 YAML frontmatter（首行 `---` 到下一行 `---` 之间），逐行解析 `key: value`，
 * 支持 name / description / allowed-tools（逗号分隔工具名；未知工具名保留——运行时
 * 白名单拒绝机制已存在，越权调用会被引擎拒绝）。frontmatter 之外的其余正文 = systemPrompt；
 * 无 frontmatter 则整篇 = systemPrompt，name 用 [fallbackName]。
 *
 * id 规则：`import_` + name 转小写、空白转下划线、去文件名非法字符、截 40 字符；
 * 规整后为空则用 fallbackName 走同一规则；仍为空则用正文内容哈希兜底（保证可写文件名）。
 *
 * 解析失败（空文件/纯空白文件，或正文与最终 name 全空）返回 null。附加提示词超 100000 字符截断
 * （49 轮：8000 → 100000，与内置技能/自建技能的放宽同步——复杂技能提示词本身可能数千字，
 * 大文档处理类技能需要携带模板与示例）；allowed-tools 为空串/缺失 → null（全部工具）。
 */
object SkillImporter {

    /** 导入技能附加提示词上限（防止单条导入技能撑爆上下文）。 */
    private const val MAX_PROMPT_LENGTH = 100_000

    /** id 后缀（import_ 之外部分）最大长度。 */
    private const val MAX_ID_SUFFIX_LENGTH = 40

    /** 导入技能 id 前缀。 */
    private const val ID_PREFIX = "import_"

    /** 解析一条 SKILL.md 文本；失败返回 null（调用方跳过/提示导入失败）。 */
    fun parse(text: String, fallbackName: String): AgentSkill? {
        // 统一换行符，避免 CRLF 干扰行解析
        val normalized = text.replace("\r\n", "\n").replace("\r", "\n")
        // 空文件/纯空白文件：无 frontmatter 无正文，直接判失败（不能靠 fallbackName 撑场——
        // 否则导入一个空文件会报「已导入」并产生一条空提示词的僵尸技能；39 轮验证发现修正）
        if (normalized.isBlank()) return null
        val lines = normalized.split('\n')

        var name = ""
        var description = ""
        var allowedTools: Set<String>? = null
        val body = StringBuilder()

        // frontmatter 检测：仅当首行 trim 后恰为 "---" 时进入键值区，至下一个 "---" 行止
        var index = 0
        if (lines.firstOrNull()?.trim() == "---") {
            index = 1
            var closed = false
            while (index < lines.size) {
                val line = lines[index]
                if (line.trim() == "---") {
                    index++
                    closed = true
                    break
                }
                val colon = line.indexOf(':')
                if (colon > 0) {
                    val key = line.substring(0, colon).trim().lowercase()
                    val value = line.substring(colon + 1).trim()
                    when (key) {
                        "name" -> name = value
                        "description" -> description = value
                        // 空串/纯逗号 → null（全部工具）；未知工具名保留（运行时白名单拒绝）
                        "allowed-tools", "allowed_tools" -> {
                            val tools = value.split(',')
                                .map { it.trim() }
                                .filter { it.isNotEmpty() }
                            allowedTools = if (tools.isEmpty()) null else tools.toSet()
                        }
                    }
                }
                index++
            }
            // 未闭合的 frontmatter：其余正文自然为空（下方循环 index 已越界）
            if (!closed) index = lines.size
        }

        // frontmatter 之外的其余正文 = systemPrompt（无 frontmatter 时 index=0，整篇即正文）
        for (i in index until lines.size) body.appendLine(lines[i])

        val systemPrompt = body.toString().trim()
        // 附加提示词超长截断（保留 frontmatter 元信息，导入不失败）
        val truncatedPrompt = if (systemPrompt.length > MAX_PROMPT_LENGTH) {
            systemPrompt.take(MAX_PROMPT_LENGTH)
        } else systemPrompt

        val finalName = name.ifBlank { fallbackName }.trim()

        // 正文与最终 name 全空 → 解析失败（如空文件/纯空白文件）
        if (truncatedPrompt.isEmpty() && finalName.isEmpty()) return null

        return AgentSkill(
            id = buildId(finalName, fallbackName, normalized),
            systemPrompt = truncatedPrompt,
            allowedTools = allowedTools,
            // 导入技能只有单语 name/description，三语字段全部填充同一份
            nameZhCN = finalName,
            nameZhTW = finalName,
            nameEn = finalName,
            descZhCN = description,
            descZhTW = description,
            descEn = description,
        )
    }

    /**
     * 47 轮：save_skill 工具用——按导入同一套规则（[sanitizeIdPart]）推导技能 id。
     * 规整后为空（名称全是标点/符号，无法做文件名）返回 null，由调用方拒绝创建；
     * 与 [parse] 的 id 唯一差别是不走内容哈希兜底（save 场景 name 必填，空规整直接报错更明确）。
     */
    fun idFor(name: String): String? {
        val suffix = sanitizeIdPart(name)
        return if (suffix.isEmpty()) null else ID_PREFIX + suffix
    }

    /**
     * 47 轮：save_skill 工具用——组 SKILL.md 格式文本（frontmatter name/description/allowed-tools +
     * 正文提示词），落盘后可被 [parse] 原样解析回 AgentSkill（持久化机制与导入技能完全一致）。
     * [allowedTools] 为 null/空集合时省略 allowed-tools 行（= 不限制工具）。
     */
    fun buildMarkdown(
        name: String,
        description: String,
        prompt: String,
        allowedTools: Set<String>?,
    ): String = buildString {
        appendLine("---")
        appendLine("name: $name")
        if (description.isNotBlank()) appendLine("description: $description")
        if (!allowedTools.isNullOrEmpty()) {
            appendLine("allowed-tools: " + allowedTools.joinToString(","))
        }
        appendLine("---")
        appendLine()
        append(prompt)
    }

    /**
     * id = `import_` + 规整后的 name；name 规整为空 → fallbackName 同规则；仍为空 → 内容哈希兜底。
     */
    private fun buildId(name: String, fallbackName: String, rawText: String): String {
        val suffix = sanitizeIdPart(name).ifEmpty { sanitizeIdPart(fallbackName) }
        if (suffix.isNotEmpty()) return ID_PREFIX + suffix
        // 兜底：两个名字都规整为空（如全为标点）时用正文哈希，保证 id 非空且稳定
        return ID_PREFIX + Integer.toHexString(rawText.hashCode())
    }

    /** 转小写、空白转下划线、去文件名非法字符（保留中文等 Unicode 字母/数字）、截 40 字符。 */
    private fun sanitizeIdPart(name: String): String {
        val lowered = name.trim().lowercase()
        val cleaned = buildString {
            for (ch in lowered) {
                when {
                    ch.isWhitespace() -> append('_')
                    // 文件名/路径非法字符与控制符直接去掉；其余（含中文）保留
                    ch == '/' || ch == '\\' || ch == ':' || ch == '*' ||
                        ch == '?' || ch == '"' || ch == '<' || ch == '>' ||
                        ch == '|' || ch.code < 0x20 -> Unit
                    else -> append(ch)
                }
            }
        }
        val trimmed = cleaned.trim('_', '-')
        return if (trimmed.length > MAX_ID_SUFFIX_LENGTH) {
            trimmed.take(MAX_ID_SUFFIX_LENGTH).trimEnd('_', '-')
        } else trimmed
    }
}
