package com.bamboomosaic.llmchat.core.agent.tools

import com.bamboomosaic.llmchat.core.agent.AgentTool
import com.bamboomosaic.llmchat.core.agent.ToolContext
import com.bamboomosaic.llmchat.core.agent.ToolExecutionResult
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File

/**
 * 37 轮：工作区文件五件套——create_file / write_file / read_file / list_files / delete_file。
 * 全部限制在会话绑定的工作区目录内（路径规整 + canonical 校验双保险，防越权读写外部文件）；
 * 所有失败都以 success=false + 原因文本回传给模型，不抛异常不崩溃。
 * 代码执行工具按第 37 轮约定不做（Android 环境无法稳定安全实现，不占位假实现）。
 */

/** 解析并校验工作区内相对路径；非法时返回错误文本（null = 校验通过）。 */
private fun resolveInWorkspace(context: ToolContext, rawPath: String): Pair<File, String?> {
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

private fun args(argsJson: String, vararg keys: String): Map<String, String>? = try {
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
            val bytes = file.inputStream().use { it.readNBytes(1_000_000) }
            if (bytes.size >= 2 && bytes[0] == 0x00.toByte() || bytes.contains(0x00.toByte())) {
                return ToolExecutionResult(false, "${a["path"]} 疑似二进制文件，无法以文本读取。")
            }
            val text = String(bytes, Charsets.UTF_8)
            val capped = text.take(MAX_READ_CHARS)
            ToolExecutionResult(
                true,
                if (text.length > MAX_READ_CHARS) "$capped\n\n[过长已截断，共 ${text.length} 字符]" else capped,
            )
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
private const val MAX_READ_CHARS = 30_000
private const val MAX_DEPTH = 6
private const val MAX_ENTRIES = 200
