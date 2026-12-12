package com.bamboomosaic.llmchat.core.agent.tools

import com.bamboomosaic.llmchat.core.agent.AgentTool
import com.bamboomosaic.llmchat.core.agent.ToolContext
import com.bamboomosaic.llmchat.core.agent.ToolExecutionResult
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import java.io.File

/**
 * snapshot.9 轮：工作区全文/文件名搜索工具（search_files）——纯 JVM 实现（无 Android 依赖，可单测）。
 * content 模式逐行匹配文件内容，命中行输出「相对路径:行号: 行内容」（trim 后截前 200 字符）；
 * filename 模式按相对路径匹配文件名。自动跳过 .git/node_modules/build 等生成物目录，
 * content 模式额外跳过 >1MB 大文件与二进制文件（前 8KB 含 0x00）。
 * 搜索零匹配按「正常完成」回传（success=true + 调整建议），让模型自行换关键词/scope 重试而非判定失败。
 * 50 轮：正则回溯防护（防模型传病理正则如 (a+)+ 指数回溯阻塞 IO 线程且不可取消）——
 * pattern 长度上限 200（超长报参数错误）；content 模式维护总扫描字符预算 2,000,000，
 * 超出即停止扫描并在结果注明「搜索范围过大已截断」；单行 >8,000 字符跳过匹配（结果注明 [过长行跳过]）。
 * Regex 无参数化超时引擎，以上组合把最坏情况限制在常数预算内。
 */
class SearchTool : AgentTool {

    override val name = "search_files"

    override val description =
        "在当前工作区内搜索：scope=content（默认）逐行全文搜索文件内容，返回「相对路径:行号: 行内容」；" +
            "scope=filename 按文件名/相对路径匹配返回文件列表。支持正则与大小写开关，" +
            "自动跳过 .git/node_modules/build 等目录与二进制文件。" +
            "写代码/改大项目前先用本工具定位相关文件与符号出处，避免盲目读写。"

    override val parametersJson =
        """{"type":"object","properties":{"pattern":{"type":"string","description":"搜索关键词（内容或文件名）"},"scope":{"type":"string","enum":["content","filename"],"description":"搜索范围：content=文件内容（默认），filename=文件名"},"regex":{"type":"boolean","description":"是否按正则匹配（默认 false）"},"case_sensitive":{"type":"boolean","description":"是否区分大小写（默认 false）"},"max_results":{"type":"integer","description":"最多返回匹配条数（默认 50，上限 200）"}},"required":["pattern"]}"""

    override suspend fun execute(argsJson: String, context: ToolContext): ToolExecutionResult = try {
        doExecute(argsJson, context)
    } catch (e: Exception) {
        // 全程兜底：任何意外异常都转成失败结果，不抛出
        ToolExecutionResult(false, "搜索失败：${e.message ?: e.javaClass.simpleName}")
    }

    private fun doExecute(argsJson: String, context: ToolContext): ToolExecutionResult {
        val obj = parseArgs(argsJson)
            ?: return ToolExecutionResult(false, "参数解析失败，需要 pattern（scope/regex/case_sensitive/max_results 可选）")
        val pattern = obj.scalar("pattern")
        if (pattern.isEmpty()) return ToolExecutionResult(false, "缺少 pattern：请提供要搜索的关键词（内容或文件名）")
        // 50 轮 FIX-4：超长 pattern 既无检索意义也会放大正则编译/回溯成本，超限直接报参数错误
        if (pattern.length > MAX_PATTERN_CHARS) {
            return ToolExecutionResult(
                false,
                "pattern 过长（${pattern.length} 字符，上限 $MAX_PATTERN_CHARS）：请换更短的关键词，或用更精确的短正则",
            )
        }
        val scope = obj.scalar("scope").lowercase()
        val useRegex = obj.booleanArg("regex")
        val caseSensitive = obj.booleanArg("case_sensitive")
        val maxResults = obj.intArg("max_results")?.coerceIn(1, MAX_RESULTS_CAP) ?: DEFAULT_MAX_RESULTS

        // 非法正则提前返回参数错误（不是「无匹配」）
        val regex: Regex? = if (!useRegex) null else try {
            if (caseSensitive) Regex(pattern) else Regex(pattern, RegexOption.IGNORE_CASE)
        } catch (e: Exception) {
            return ToolExecutionResult(
                false,
                "非法正则表达式「$pattern」：${e.message ?: e.javaClass.simpleName}。" +
                    "请检查语法（特殊字符 . ( ) [ ] * 等需转义），或改用普通关键词（regex=false）",
            )
        }

        val (root, err) = resolveInWorkspace(context, "")
        if (err != null) return ToolExecutionResult(false, err)
        if (!root.isDirectory) return ToolExecutionResult(false, "工作区目录不存在：${root.path}")

        return if (scope == SCOPE_FILENAME) {
            searchFilenames(root, pattern, regex, caseSensitive, maxResults)
        } else {
            searchContent(root, pattern, regex, caseSensitive, maxResults)
        }
    }

    // ==================== content 模式 ====================

    private fun searchContent(
        root: File,
        pattern: String,
        regex: Regex?,
        caseSensitive: Boolean,
        maxResults: Int,
    ): ToolExecutionResult {
        val details = StringBuilder()
        var matchCount = 0
        val matchedFiles = mutableSetOf<String>()
        // 50 轮 FIX-4：病理正则（如 (a+)+）在 Regex.containsMatchIn 上指数回溯，阻塞 IO 线程且不可取消
        // （Regex 无参数化超时引擎）——实用防护组合：总扫描字符预算 + 超长行跳过 + pattern 长度上限
        // （doExecute 层拦截），把最坏情况限制在常数预算内。
        var scannedChars = 0L
        var budgetExceeded = false
        var skippedLongLines = 0
        val files = root.walkTopDown()
            .onEnter { it == root || it.name !in SKIPPED_DIRS }
            .filter { it.isFile }
            .iterator()
        while (files.hasNext() && !budgetExceeded) {
            val file = files.next()
            if (file.length() > MAX_FILE_BYTES || isBinary(file)) continue
            val rel = relativePath(root, file)
            var lineNo = 0
            file.useLines { lines ->
                for (line in lines) {
                    lineNo++
                    scannedChars += line.length
                    if (scannedChars >= SCAN_CHAR_BUDGET) {
                        // 预算耗尽：停止扫描（useLines 内 return 关闭当前文件流，外层 while 条件终止遍历）
                        budgetExceeded = true
                        return@useLines
                    }
                    if (line.length > MAX_MATCH_LINE_CHARS) {
                        // 超长行（如压缩后的 JS/JSON）跳过匹配，计数后在结果注明
                        skippedLongLines++
                        continue
                    }
                    if (isMatch(line, pattern, regex, caseSensitive)) {
                        matchCount++
                        matchedFiles.add(rel)
                        if (matchCount <= maxResults) {
                            details.append(rel)
                                .append(':').append(lineNo)
                                .append(": ").append(line.trim().take(MAX_LINE_CHARS))
                                .append('\n')
                        }
                    }
                }
            }
        }
        // 预算/超长行说明：两种情况都可能让结果不完整，必须注明让模型知晓并调整策略
        val notes = buildString {
            if (budgetExceeded) {
                append("\n（搜索范围过大已截断：累计扫描已达 $SCAN_CHAR_BUDGET 字符上限，可换更具体的关键词或从更深层子目录搜索）")
            }
            if (skippedLongLines > 0) {
                append("\n（另有 $skippedLongLines 行长度超过 $MAX_MATCH_LINE_CHARS 字符 [过长行跳过]，未参与匹配）")
            }
        }
        if (matchCount == 0) {
            val base = zeroMatchResult(pattern)
            return if (notes.isEmpty()) base else ToolExecutionResult(true, base.output + notes)
        }
        val shown = minOf(matchCount, maxResults)
        val tail = if (matchCount > maxResults) {
            "\n（结果超过 $maxResults 条已截断，可用更具体的关键词缩小范围）"
        } else {
            ""
        }
        return ToolExecutionResult(
            true,
            "共 ${matchedFiles.size} 个文件 $matchCount 处匹配（显示前 $shown 处）\n" +
                details.toString().trimEnd() + tail + notes,
        )
    }

    // ==================== filename 模式 ====================

    private fun searchFilenames(
        root: File,
        pattern: String,
        regex: Regex?,
        caseSensitive: Boolean,
        maxResults: Int,
    ): ToolExecutionResult {
        val hits = mutableListOf<String>()
        root.walkTopDown()
            .onEnter { it == root || it.name !in SKIPPED_DIRS }
            .filter { it.isFile }
            .forEach { file ->
                val rel = relativePath(root, file)
                if (isMatch(rel, pattern, regex, caseSensitive)) hits.add(rel)
            }
        if (hits.isEmpty()) return zeroMatchResult(pattern)
        val shown = hits.take(maxResults)
        val tail = if (hits.size > maxResults) "\n（结果超过 $maxResults 条已截断）" else ""
        return ToolExecutionResult(
            true,
            "共 ${hits.size} 个文件匹配（显示前 ${shown.size} 个）\n" + shown.joinToString("\n") + tail,
        )
    }

    // ==================== 内部工具函数 ====================

    /** 行文本/相对路径统一匹配入口：regex 优先，否则字符串包含（大小写视参数）。 */
    private fun isMatch(text: String, pattern: String, regex: Regex?, caseSensitive: Boolean): Boolean =
        regex?.containsMatchIn(text) ?: text.contains(pattern, ignoreCase = !caseSensitive)

    /** 相对路径统一用「/」分隔，避免平台差异影响输出格式。 */
    private fun relativePath(root: File, file: File): String = file.relativeTo(root).invariantSeparatorsPath

    /** 前 8KB 含 0x00 视为二进制；读取失败也按二进制跳过。 */
    private fun isBinary(file: File): Boolean = try {
        file.inputStream().use { input ->
            val buf = ByteArray(BINARY_SNIFF_BYTES)
            val read = input.read(buf)
            read > 0 && (0 until read).any { buf[it] == ZERO_BYTE }
        }
    } catch (e: Exception) {
        true
    }

    /** 零匹配 = 正常完成（success=true），附调整建议让模型自行重试。 */
    private fun zeroMatchResult(pattern: String) = ToolExecutionResult(
        true,
        "未找到匹配「$pattern」的结果。可尝试：换更短或更常见的关键词；" +
            "改用另一个 scope（content ↔ filename）；确认 case_sensitive / regex 参数是否符合预期；" +
            "正则模式下记得转义特殊字符（如 . ( ) [ ]）。",
    )

    private companion object {
        const val SCOPE_FILENAME = "filename"
        const val DEFAULT_MAX_RESULTS = 50
        const val MAX_RESULTS_CAP = 200

        /** pattern 长度上限（50 轮 FIX-4：防超长模式放大正则编译/回溯成本）。 */
        const val MAX_PATTERN_CHARS = 200

        /** content 模式总扫描字符预算（50 轮 FIX-4：病理正则防护——累计已扫描字符数超限即停止
         *  扫描并在结果注明「搜索范围过大已截断」）。 */
        const val SCAN_CHAR_BUDGET = 2_000_000L

        /** 单行参与匹配的长度上限（50 轮 FIX-4：>8000 字符的行跳过匹配，结果注明 [过长行跳过]）。 */
        const val MAX_MATCH_LINE_CHARS = 8_000

        /** content 搜索跳过超过 1MB 的文件。 */
        const val MAX_FILE_BYTES = 1L * 1024 * 1024

        /** 二进制嗅探窗口（前 8KB）。 */
        const val BINARY_SNIFF_BYTES = 8 * 1024
        const val ZERO_BYTE = 0.toByte()

        /** 命中行内容截断长度。 */
        const val MAX_LINE_CHARS = 200

        /** 生成物/版本库目录：遍历整树跳过。 */
        val SKIPPED_DIRS = setOf(".git", "node_modules", "build", "dist", "__pycache__", "target", ".gradle", ".idea")
    }
}

/** 解析 JSON 对象参数；非法 JSON / 非对象返回 null（与 ExecTools/OfficeTools 同款文件私有实现）。 */
private fun parseArgs(argsJson: String): JsonObject? = try {
    Json.parseToJsonElement(argsJson) as? JsonObject
} catch (e: Exception) {
    null
}

/** 取对象某键的标量文本（缺失或 null 返回空串）。 */
private fun JsonObject.scalar(key: String): String =
    (this[key] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()

/** 取布尔参数（缺失/类型不符返回 false）。 */
private fun JsonObject.booleanArg(key: String): Boolean =
    (this[key] as? JsonPrimitive)?.booleanOrNull ?: false

/** 取整数参数（缺失/类型不符返回 null）。 */
private fun JsonObject.intArg(key: String): Int? =
    (this[key] as? JsonPrimitive)?.intOrNull
