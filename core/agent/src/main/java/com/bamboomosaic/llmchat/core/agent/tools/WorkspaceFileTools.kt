package com.bamboomosaic.llmchat.core.agent.tools

import com.bamboomosaic.llmchat.core.agent.AgentTool
import com.bamboomosaic.llmchat.core.agent.ToolContext
import com.bamboomosaic.llmchat.core.agent.ToolExecutionResult
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonPrimitive
import java.io.File

/**
 * 37 轮：工作区文件工具集——create_file / write_file / edit_file / read_file / list_files / delete_file。
 * 全部限制在会话绑定的工作区目录内（路径规整 + canonical 校验双保险，防越权读写外部文件）；
 * 所有失败都以 success=false + 原因文本回传给模型，不抛异常不崩溃。
 * 代码执行工具按第 37 轮约定不做（Android 环境无法稳定安全实现，不占位假实现）。
 */

/** 解析并校验工作区内相对路径；非法时返回错误文本（null = 校验通过）。45 轮起开放 internal 供新工具复用。 */
internal fun resolveInWorkspace(context: ToolContext, rawPath: String): Pair<File, String?> {
    if (context.workspaceRoot.isNullOrBlank()) {
        return File(".") to "未绑定工作区：该会话没有可用的工作区目录，无法进行文件操作。"
    }
    val normalized = rawPath.trim().replace('\\', '/').trimStart('/')
    if (normalized.isEmpty()) {
        return File(context.workspaceRoot) to null
    }
    if (normalized.contains("..") || normalized.contains(':')) {
        return File(".") to "非法路径：不允许包含 .. 或盘符，只能使用工作区内的相对路径（如 src/Main.kt）。"
    }
    val root = File(context.workspaceRoot).canonicalFile
    val target = File(root, normalized).canonicalFile
    if (!target.path.startsWith(root.path + File.separator) && target != root) {
        return File(".") to "非法路径：解析后越出了工作区边界。"
    }
    return target to null
}

internal fun args(argsJson: String, vararg keys: String): Map<String, String>? = try {
    val obj = Json.parseToJsonElement(argsJson) as? JsonObject ?: return null
    keys.associateWith { key -> obj[key]?.jsonPrimitive?.content?.trim().orEmpty() }
} catch (e: Exception) {
    null
}

/** 创建文件（可带初始内容；父目录自动创建；已存在则失败——防止模型覆盖时误用本工具）。 */
class CreateFileTool : AgentTool {
    override val name = "create_file"
    override val description =
        "在工作区内创建一个新文件并写入初始内容（content 可省略则为空文件），父目录自动创建。" +
            "文件已存在时会失败，此时改用 write_file 覆盖。路径为工作区内相对路径，如 src/Main.kt。"
    override val parametersJson =
        """{"type":"object","properties":{"path":{"type":"string","description":"工作区内相对路径，如 src/Main.kt"},"content":{"type":"string","description":"初始文件内容（可选，空 = 空文件）"}},"required":["path"]}"""

    override suspend fun execute(argsJson: String, context: ToolContext): ToolExecutionResult {
        val a = args(argsJson, "path", "content")
            ?: return ToolExecutionResult(false, "参数解析失败，需要 path（content 可选）")
        val (file, err) = resolveInWorkspace(context, a["path"] ?: "")
        if (err != null) return ToolExecutionResult(false, err)
        if (file.exists()) return ToolExecutionResult(false, "文件已存在：${a["path"]}（覆盖请用 write_file）")
        val content = a["content"] ?: ""
        if (content.length > MAX_WRITE_CHARS) {
            return ToolExecutionResult(false, "内容过长（${content.length} 字符，上限 $MAX_WRITE_CHARS），请拆分成多次写入。")
        }
        return try {
            file.parentFile?.mkdirs()
            file.writeText(content)
            ToolExecutionResult(true, "已创建 ${a["path"]}（${content.length} 字符）")
        } catch (e: Exception) {
            ToolExecutionResult(false, "创建失败：${e.message ?: e.javaClass.simpleName}")
        }
    }
}

/** 写入/覆盖文件（完整内容覆写）。 */
class WriteFileTool : AgentTool {
    override val name = "write_file"
    override val description =
        "把完整内容写入工作区内的文件（覆盖已有内容；文件不存在则自动创建，父目录自动创建）。" +
            "追加内容时先 read_file 读取原文件，拼接后再整体写回。路径为工作区内相对路径。"
    override val parametersJson =
        """{"type":"object","properties":{"path":{"type":"string","description":"工作区内相对路径"},"content":{"type":"string","description":"要写入的完整内容（覆盖原文件）"}},"required":["path","content"]}"""

    override suspend fun execute(argsJson: String, context: ToolContext): ToolExecutionResult {
        val a = args(argsJson, "path", "content")
            ?: return ToolExecutionResult(false, "参数解析失败，需要 path 与 content")
        val (file, err) = resolveInWorkspace(context, a["path"] ?: "")
        if (err != null) return ToolExecutionResult(false, err)
        val content = a["content"] ?: ""
        if (content.length > MAX_WRITE_CHARS) {
            return ToolExecutionResult(false, "内容过长（${content.length} 字符，上限 $MAX_WRITE_CHARS），请拆分成多次写入。")
        }
        return try {
            file.parentFile?.mkdirs()
            file.writeText(content)
            ToolExecutionResult(true, "已写入 ${a["path"]}（${content.length} 字符）")
        } catch (e: Exception) {
            ToolExecutionResult(false, "写入失败：${e.message ?: e.javaClass.simpleName}")
        }
    }
}

/** 精准局部替换工作区内已有文本文件（避免大文件反复 write_file 全量覆写导致截断和高 Token 消耗）。 */
class EditFileTool : AgentTool {
    override val name = "edit_file"
    override val description =
        "对工作区内已有文本文件执行精准局部替换（修改大文件时优先使用，避免 write_file 全量覆写导致长度截断）。" +
            "old_text 必须与文件内容完全一致（含缩进与换行）；new_text 可为空串表示删除该片段；" +
            "若 old_text 在文件中出现多处，默认拒绝并提示补充上下文，除非传 replace_all=true。"
    override val parametersJson =
        """{"type":"object","properties":{"path":{"type":"string","description":"工作区内相对路径"},"old_text":{"type":"string","description":"要替换的原文本片段（必须与文件中完全一致，包含缩进和换行）"},"new_text":{"type":"string","description":"替换后的新文本（可为空串表示删除该片段）"},"replace_all":{"type":"boolean","description":"是否替换所有匹配项（可选，默认 false）"}},"required":["path","old_text","new_text"]}"""

    override suspend fun execute(argsJson: String, context: ToolContext): ToolExecutionResult {
        val obj = try {
            Json.parseToJsonElement(argsJson) as? JsonObject
        } catch (e: Exception) {
            null
        } ?: return ToolExecutionResult(false, "参数解析失败，需要 path、old_text 与 new_text")

        val pathElem = obj["path"] as? JsonPrimitive
        if (pathElem == null || pathElem is JsonNull || !pathElem.isString) {
            return ToolExecutionResult(false, "参数解析失败，缺少字符串参数 path")
        }
        val path = pathElem.content.trim()

        // 绝不对 old_text / new_text 调用 trim()，必须完整保留缩进、前导/尾随空格与换行
        val oldElem = obj["old_text"] as? JsonPrimitive
        if (oldElem == null || oldElem is JsonNull || !oldElem.isString) {
            return ToolExecutionResult(false, "参数解析失败，缺少字符串参数 old_text")
        }
        val oldText = oldElem.content

        val newElem = obj["new_text"] as? JsonPrimitive
        if (newElem == null || newElem is JsonNull || !newElem.isString) {
            return ToolExecutionResult(false, "参数解析失败，缺少字符串参数 new_text")
        }
        val newText = newElem.content

        val replaceAll = (obj["replace_all"] as? JsonPrimitive)?.booleanOrNull ?: false

        val (file, err) = resolveInWorkspace(context, path)
        if (err != null) return ToolExecutionResult(false, err)
        if (!file.exists()) return ToolExecutionResult(false, "文件不存在：$path")
        if (file.isDirectory) return ToolExecutionResult(false, "$path 是目录，无法使用 edit_file 编辑。")
        if (oldText.isEmpty()) {
            return ToolExecutionResult(false, "old_text 不能为空，请提供要替换的原文本片段。")
        }

        return try {
            if (file.length() > MAX_WRITE_CHARS * 4L) {
                return ToolExecutionResult(false, "原文件过大（超过 $MAX_WRITE_CHARS 字符上限），拒绝 edit_file 编辑。")
            }
            val original = file.readText(Charsets.UTF_8)
            if (original.length > MAX_WRITE_CHARS) {
                return ToolExecutionResult(
                    false,
                    "原文件过长（${original.length} 字符，上限 $MAX_WRITE_CHARS），拒绝 edit_file 编辑。",
                )
            }

            var count = 0
            var searchFrom = 0
            while (true) {
                val idx = original.indexOf(oldText, searchFrom)
                if (idx < 0) break
                count++
                searchFrom = idx + oldText.length
            }

            if (count == 0) {
                return ToolExecutionResult(false, "未找到匹配的 old_text，请先 read_file 核对精确文本与缩进")
            }
            if (count > 1 && !replaceAll) {
                return ToolExecutionResult(false, "匹配到 $count 处，请提供更多上下文使其唯一，或传 replace_all=true")
            }

            val updated = original.replace(oldText, newText)
            if (updated.length > MAX_WRITE_CHARS) {
                return ToolExecutionResult(
                    false,
                    "替换后内容过长（${updated.length} 字符，上限 $MAX_WRITE_CHARS），请拆分修改。",
                )
            }

            file.writeText(updated, Charsets.UTF_8)
            val delta = updated.length - original.length
            val deltaText = if (delta >= 0) "+$delta" else "$delta"
            ToolExecutionResult(
                true,
                "已编辑 $path：替换 $count 处（字符数 ${original.length} -> ${updated.length}，$deltaText）",
            )
        } catch (e: Exception) {
            ToolExecutionResult(false, "编辑失败：${e.message ?: e.javaClass.simpleName}")
        }
    }
}

/** 读取工作区内文本文件（超长截断；二进制拒绝）。 */
class ReadFileTool : AgentTool {
    override val name = "read_file"
    override val description =
        "读取工作区内一个文本文件的内容（超长自动截断）。路径为工作区内相对路径；" +
            "不确定文件名时先用 list_files 查看目录。"
    override val parametersJson =
        """{"type":"object","properties":{"path":{"type":"string","description":"工作区内相对路径"}},"required":["path"]}"""

    override suspend fun execute(argsJson: String, context: ToolContext): ToolExecutionResult {
        val a = args(argsJson, "path") ?: return ToolExecutionResult(false, "参数解析失败，需要 path")
        val (file, err) = resolveInWorkspace(context, a["path"] ?: "")
        if (err != null) return ToolExecutionResult(false, err)
        if (!file.exists()) return ToolExecutionResult(false, "文件不存在：${a["path"]}")
        if (file.isDirectory) return ToolExecutionResult(false, "${a["path"]} 是目录，请用 list_files 查看。")
        return try {
            // 50 轮：先取文件真实大小——超过单次读取上限（1MB）时，读到的只是文件前部，
            // 截断提示必须报 file.length() 真实字节数，不能拿已读部分长度谎称「全文」
            val fileSizeBytes = file.length()
            val bytes = file.inputStream().use { it.readNBytes(READ_FILE_MAX_BYTES) }
            if (bytes.size >= 2 && bytes[0] == 0x00.toByte() || bytes.contains(0x00.toByte())) {
                return ToolExecutionResult(false, "${a["path"]} 疑似二进制文件，无法以文本读取。")
            }
            val text = String(bytes, Charsets.UTF_8)
            val capped = text.take(MAX_READ_CHARS)
            when {
                fileSizeBytes > READ_FILE_MAX_BYTES -> ToolExecutionResult(
                    true,
                    "$capped\n\n[文件过大已截断：以上仅是文件开头部分（前 $MAX_READ_CHARS 字符），并非全文；" +
                        "文件总大小 $fileSizeBytes 字节（约 ${fileSizeBytes / 1000} KB，注意字符数与字节数不同），" +
                        "单次 read_file 无法返回剩余内容，可用 search_files 按内容检索需要的片段，" +
                        "或评估后告知用户该文件无法在工作区内完整读取]",
                )
                text.length > MAX_READ_CHARS -> ToolExecutionResult(
                    true,
                    "$capped\n\n[文件过长已截断：显示前 $MAX_READ_CHARS 字符，全文共 ${text.length} 字符]",
                )
                else -> ToolExecutionResult(true, capped)
            }
        } catch (e: Exception) {
            ToolExecutionResult(false, "读取失败：${e.message ?: e.javaClass.simpleName}")
        }
    }
}

/** 列出工作区文件（相对路径树，目录带 / 后缀）。 */
class ListFilesTool : AgentTool {
    override val name = "list_files"
    override val description =
        "列出工作区内的文件与目录（相对路径，目录以 / 结尾）。path 可省略 = 列出整个工作区；" +
            "也可传入子目录相对路径只看该目录。"
    override val parametersJson =
        """{"type":"object","properties":{"path":{"type":"string","description":"子目录相对路径（可选，空 = 整个工作区）"}},"required":[]}"""

    override suspend fun execute(argsJson: String, context: ToolContext): ToolExecutionResult {
        val a = args(argsJson, "path")
        val rawPath = a?.get("path").orEmpty()
        val (file, err) = resolveInWorkspace(context, rawPath)
        if (err != null) return ToolExecutionResult(false, err)
        if (!file.exists()) return ToolExecutionResult(false, "路径不存在：${rawPath.ifBlank { "（工作区根目录）" }}")
        if (!file.isDirectory) return ToolExecutionResult(false, "$rawPath 不是目录。")
        return try {
            val root = File(context.workspaceRoot ?: return ToolExecutionResult(false, "未绑定工作区")).canonicalFile
            val entries = file.walkTopDown().maxDepth(MAX_DEPTH)
                .filter { it != file }
                .toList()
                .take(MAX_ENTRIES)
            if (entries.isEmpty()) {
                return ToolExecutionResult(true, "（空）工作区${if (rawPath.isBlank()) "" else " /$rawPath"} 目前没有文件。")
            }
            val lines = entries.map { f ->
                val rel = f.relativeTo(root).path.replace('\\', '/')
                if (f.isDirectory) "$rel/" else rel
            }
            ToolExecutionResult(true, lines.joinToString("\n"))
        } catch (e: Exception) {
            ToolExecutionResult(false, "列举失败：${e.message ?: e.javaClass.simpleName}")
        }
    }
}

/** 删除工作区文件（目录须为空；不可逆，模型侧自行判断）。 */
class DeleteFileTool : AgentTool {
    override val name = "delete_file"
    override val description =
        "删除工作区内的一个文件（目录只有在为空时才能删除）。操作不可恢复，删除前确认路径正确。"
    override val parametersJson =
        """{"type":"object","properties":{"path":{"type":"string","description":"工作区内相对路径"}},"required":["path"]}"""

    override suspend fun execute(argsJson: String, context: ToolContext): ToolExecutionResult {
        val a = args(argsJson, "path") ?: return ToolExecutionResult(false, "参数解析失败，需要 path")
        val (file, err) = resolveInWorkspace(context, a["path"] ?: "")
        if (err != null) return ToolExecutionResult(false, err)
        if (!file.exists()) return ToolExecutionResult(false, "文件不存在：${a["path"]}")
        return try {
            val ok = if (file.isDirectory) file.delete() else file.delete()
            if (ok) {
                ToolExecutionResult(true, "已删除 ${a["path"]}")
            } else {
                ToolExecutionResult(false, "删除失败：目录非空（先删除其中文件）或系统拒绝。")
            }
        } catch (e: Exception) {
            ToolExecutionResult(false, "删除失败：${e.message ?: e.javaClass.simpleName}")
        }
    }
}

private const val MAX_WRITE_CHARS = 200_000
// 49 轮：30_000 → 100_000（内置技能重建后长文总结/深度调研等技能需要整篇读入长文档）
private const val MAX_READ_CHARS = 100_000
/** 50 轮：read_file 单次读取的字节上限（超过即截断并报 file.length() 真实大小）。 */
private const val READ_FILE_MAX_BYTES = 1_000_000
private const val MAX_DEPTH = 6
private const val MAX_ENTRIES = 200
