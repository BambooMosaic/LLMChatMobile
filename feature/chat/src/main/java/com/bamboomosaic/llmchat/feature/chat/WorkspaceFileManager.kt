package com.bamboomosaic.llmchat.feature.chat

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.io.PushbackInputStream
import java.util.Locale
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

data class WorkspaceSummary(
    val name: String,
    val fileCount: Int,
    val totalBytes: Long,
    val lastModified: Long,
)

data class WorkspaceFileEntry(
    val relativePath: String,
    val sizeBytes: Long,
    val lastModified: Long,
)

data class WorkspaceFilePreview(
    val relativePath: String,
    val sizeBytes: Long,
    val isBinary: Boolean,
    val truncated: Boolean,
    val content: String,
)

/**
 * 纯 JVM 工作区文件管理工具（零 Android 依赖）：
 * 提供工作区摘要统计、文件列表、文本/二进制预览、深拷贝克隆、安全删除、zip 导出与防 Zip Slip / Zip Bomb 导入。
 */
object WorkspaceFileManager {

    const val MAX_IMPORT_BYTES: Long = 100L * 1024 * 1024
    const val MAX_IMPORT_FILES: Int = 2000

    private const val MAX_NAME_LENGTH = 32
    private const val BINARY_CHECK_BYTES = 8 * 1024
    private const val IO_BUFFER_SIZE = 8 * 1024
    private val ILLEGAL_NAME_CHARS = Regex("[\\\\/:*?\"<>|\\u0000-\\u001F]")

    /**
     * 规范化工作区名：移除路径非法字符 `[\\/:*?"<>|]`、控制字符与 `..`，
     * 截断至 32 字符，空串或 `.` 回退到 [fallback]。
     */
    fun sanitizeWorkspaceName(raw: String, fallback: String = "工作区"): String {
        var cleaned = raw.trim().replace(ILLEGAL_NAME_CHARS, "")
        while (cleaned.contains("..")) {
            cleaned = cleaned.replace("..", "")
        }
        cleaned = cleaned.trim().take(MAX_NAME_LENGTH).trimEnd(' ', '.')
        return if (cleaned.isBlank() || cleaned == ".") fallback else cleaned
    }

    /**
     * 在 [root] 下生成不冲突的工作区名：若 [baseName] 已存在则依次尝试 `${baseName}_2`、`${baseName}_3`...
     */
    fun uniqueWorkspaceName(root: File, baseName: String): String {
        val cleanBase = sanitizeWorkspaceName(baseName)
        if (!File(root, cleanBase).exists()) return cleanBase
        var index = 2
        while (true) {
            val suffix = "_$index"
            val prefix = cleanBase.take((MAX_NAME_LENGTH - suffix.length).coerceAtLeast(1)).trimEnd(' ', '.')
            val candidate = if (prefix.isBlank() || prefix == ".") "ws$suffix" else "$prefix$suffix"
            if (!File(root, candidate).exists()) return candidate
            index++
        }
    }

    /**
     * 安全解析工作区目录：拒绝含 `/`、`\`、`..`、`:`、空字节或 `.` 的名称，
     * 并通过 canonicalFile 验证其直接父目录严格等于 `root.canonicalFile`，防止路径穿越。
     */
    fun resolveWorkspaceDir(root: File, workspaceName: String): File? {
        if (workspaceName.isBlank() || workspaceName == ".") return null
        if (workspaceName.contains('/') ||
            workspaceName.contains('\\') ||
            workspaceName.contains("..") ||
            workspaceName.contains(':') ||
            workspaceName.contains('\u0000')
        ) {
            return null
        }
        return runCatching {
            val rootCanonical = root.canonicalFile
            val targetCanonical = File(rootCanonical, workspaceName).canonicalFile
            if (targetCanonical.parentFile == rootCanonical && targetCanonical != rootCanonical) {
                targetCanonical
            } else {
                null
            }
        }.getOrNull()
    }

    /**
     * 扫描 [root] 下所有一级子目录，统计各工作区的文件数、总字节数与最新修改时间，按名称升序返回。
     */
    fun listSummaries(root: File): List<WorkspaceSummary> {
        if (!root.exists() || !root.isDirectory) return emptyList()
        val dirs = root.listFiles { f -> f.isDirectory }?.sortedBy { it.name } ?: return emptyList()
        return dirs.map { dir ->
            var fileCount = 0
            var totalBytes = 0L
            var lastModified = dir.lastModified()
            dir.walkTopDown().forEach { entry ->
                val lm = entry.lastModified()
                if (lm > lastModified) lastModified = lm
                if (entry.isFile) {
                    fileCount++
                    totalBytes += entry.length()
                }
            }
            WorkspaceSummary(
                name = dir.name,
                fileCount = fileCount,
                totalBytes = totalBytes,
                lastModified = lastModified,
            )
        }
    }

    /**
     * 递归列出指定工作区内的全部文件（相对路径统一 `/` 分隔），按 [WorkspaceFileEntry.relativePath] 升序排列。
     */
    fun listFiles(root: File, workspaceName: String): List<WorkspaceFileEntry> {
        val dir = resolveWorkspaceDir(root, workspaceName) ?: return emptyList()
        if (!dir.isDirectory) return emptyList()
        val base = dir.canonicalFile
        return base.walkTopDown()
            .filter { it.isFile }
            .mapNotNull { file ->
                val rel = file.relativeToOrNull(base)?.invariantSeparatorsPath ?: return@mapNotNull null
                WorkspaceFileEntry(
                    relativePath = rel,
                    sizeBytes = file.length(),
                    lastModified = file.lastModified(),
                )
            }
            .sortedBy { it.relativePath }
            .toList()
    }

    /**
     * 安全读取工作区内单个文件预览：
     * - 校验路径不越出工作区 canonicalFile 边界；不存在或为目录返回 `null`；
     * - 最多读取 `maxBytes + 1` 字节，判断 `truncated = file.length() > maxBytes`；
     * - 检测前 8KB 是否含 `0x00` 字节判定二进制（`isBinary = true, content = ""`）；
     * - 否则以 UTF-8 解码返回文本预览。
     */
    fun readFilePreview(
        root: File,
        workspaceName: String,
        relativePath: String,
        maxBytes: Int = 200 * 1024,
    ): WorkspaceFilePreview? {
        val dir = resolveWorkspaceDir(root, workspaceName) ?: return null
        if (!dir.isDirectory) return null
        if (relativePath.isBlank()) return null

        val normalized = relativePath.replace('\\', '/')
        if (normalized.startsWith("/") ||
            normalized.contains('\u0000') ||
            normalized.contains(':') ||
            normalized.split('/').any { it == ".." }
        ) {
            return null
        }

        val base = dir.canonicalFile
        val file = runCatching { File(base, normalized).canonicalFile }.getOrNull() ?: return null
        if (!isDescendantOf(file, base)) return null
        if (!file.exists() || !file.isFile) return null

        val limit = maxBytes.coerceAtLeast(0)
        val fileSize = file.length()
        val buf = ByteArray(limit + 1)
        var totalRead = 0
        file.inputStream().use { input ->
            while (totalRead < buf.size) {
                val n = input.read(buf, totalRead, buf.size - totalRead)
                if (n <= 0) break
                totalRead += n
            }
        }

        val truncated = fileSize > limit || totalRead > limit
        val checkLen = minOf(totalRead, BINARY_CHECK_BYTES)
        var isBinary = false
        for (i in 0 until checkLen) {
            if (buf[i] == 0.toByte()) {
                isBinary = true
                break
            }
        }

        val relPath = file.relativeTo(base).invariantSeparatorsPath
        if (isBinary) {
            return WorkspaceFilePreview(
                relativePath = relPath,
                sizeBytes = fileSize,
                isBinary = true,
                truncated = truncated,
                content = "",
            )
        }

        val effectiveLen = minOf(totalRead, limit)
        val decodeLen = if (truncated) trimIncompleteUtf8Tail(buf, effectiveLen) else effectiveLen
        val content = String(buf, 0, decodeLen, Charsets.UTF_8)
        return WorkspaceFilePreview(
            relativePath = relPath,
            sizeBytes = fileSize,
            isBinary = false,
            truncated = truncated,
            content = content,
        )
    }

    /**
     * 安全删除整个工作区目录（经 [resolveWorkspaceDir] 校验）。
     */
    fun deleteWorkspace(root: File, workspaceName: String): Boolean {
        val dir = resolveWorkspaceDir(root, workspaceName) ?: return false
        if (!dir.exists() || !dir.isDirectory) return false
        return dir.deleteRecursively()
    }

    /**
     * 克隆工作区：校验源目录存在，规范化目标名（空串回退 `"${sourceName}_副本"`）并确保不冲突，
     * 递归深拷贝所有子目录（含空目录）和文件，返回最终创建的工作区名。
     */
    fun cloneWorkspace(root: File, sourceName: String, desiredTargetName: String): String {
        val srcDir = resolveWorkspaceDir(root, sourceName)
        if (srcDir == null || !srcDir.isDirectory) {
            throw IOException("Source workspace not found: $sourceName")
        }
        val defaultTarget = sanitizeWorkspaceName("${sourceName}_副本")
        val targetBase = if (desiredTargetName.isBlank()) {
            defaultTarget
        } else {
            sanitizeWorkspaceName(desiredTargetName, fallback = defaultTarget)
        }
        val finalName = uniqueWorkspaceName(root, targetBase)
        val destDir = resolveWorkspaceDir(root, finalName)
            ?: throw IOException("Invalid target workspace name: $finalName")
        if (!destDir.mkdirs() && !destDir.isDirectory) {
            throw IOException("Failed to create target workspace: $finalName")
        }
        try {
            copyDirectoryRecursively(srcDir, destDir)
        } catch (t: Throwable) {
            runCatching { destDir.deleteRecursively() }
            throw t
        }
        return finalName
    }

    /**
     * 将指定工作区目录下所有文件以相对路径写入 zip 输出流。
     */
    fun exportWorkspaceToStream(root: File, workspaceName: String, outputStream: OutputStream) {
        val dir = resolveWorkspaceDir(root, workspaceName)
            ?: throw IOException("Invalid workspace name: $workspaceName")
        if (!dir.isDirectory) {
            throw IOException("Workspace not found: $workspaceName")
        }
        val base = dir.canonicalFile
        ZipOutputStream(outputStream.buffered()).use { zip ->
            base.walkTopDown()
                .filter { it.isFile }
                .sortedBy { it.relativeToOrNull(base)?.invariantSeparatorsPath ?: "" }
                .forEach { file ->
                    val rel = file.relativeToOrNull(base)?.invariantSeparatorsPath ?: return@forEach
                    val entry = ZipEntry(rel).apply {
                        time = file.lastModified()
                    }
                    zip.putNextEntry(entry)
                    file.inputStream().use { it.copyTo(zip) }
                    zip.closeEntry()
                }
        }
    }

    /**
     * 从 zip 输入流安全导入新工作区：
     * 1. 校验 zip 魔数（PK 头），拒绝非 zip 文件；
     * 2. 防 Zip Slip：规范化路径，拒绝 `..`、盘符 `:`、越界 canonical 路径；忽略 `__MACOSX/` 与 `.DS_Store`；
     * 3. 防 Zip Bomb：限制总解压字节 <= 100MB、总文件数 <= 2000；
     * 4. 智能去壳：若所有有效文件都位于唯一顶层目录下，自动剥离该层目录；
     * 5. 任一异常自动删除半成品目录不留残留。
     *
     * @return `finalWorkspaceName to importedFileCount`
     */
    fun importWorkspaceFromZip(
        root: File,
        inputStream: InputStream,
        suggestedName: String,
    ): Pair<String, Int> {
        val pushback = PushbackInputStream(inputStream.buffered(), 4)
        val header = ByteArray(4)
        val headerRead = readFullyUpTo(pushback, header)
        if (headerRead < 2 || header[0] != 0x50.toByte() || header[1] != 0x4B.toByte()) {
            throw IOException("Invalid zip archive")
        }
        pushback.unread(header, 0, headerRead)

        if (!root.exists() && !root.mkdirs()) {
            throw IOException("Failed to create workspaces root directory")
        }
        val baseName = sanitizeWorkspaceName(suggestedName, fallback = "导入工作区")
        val finalName = uniqueWorkspaceName(root, baseName)
        val targetDir = resolveWorkspaceDir(root, finalName)
            ?: throw IOException("Invalid target workspace name: $finalName")
        if (!targetDir.mkdirs() && !targetDir.isDirectory) {
            throw IOException("Failed to create target workspace: $finalName")
        }

        val targetCanonical = targetDir.canonicalFile
        val extractedFilePaths = mutableListOf<String>()
        var fileCount = 0
        var totalEntries = 0
        var totalBytes = 0L

        try {
            val buffer = ByteArray(IO_BUFFER_SIZE)
            ZipInputStream(pushback).use { zis ->
                while (true) {
                    val entry = zis.nextEntry ?: break
                    val rawName = entry.name
                    if (rawName.contains('\u0000')) {
                        throw IOException("Unsafe zip entry (null byte)")
                    }
                    val unified = rawName.replace('\\', '/')
                    if (unified.contains(':')) {
                        throw IOException("Unsafe zip entry (drive/colon): $rawName")
                    }
                    val isDir = entry.isDirectory || unified.endsWith("/")
                    val trimmed = unified.trimStart('/')
                    val rawSegments = trimmed.split('/')
                    if (rawSegments.any { it == ".." }) {
                        throw IOException("Zip Slip detected: $rawName")
                    }
                    val segments = rawSegments.filter { it.isNotEmpty() && it != "." }
                    if (segments.isEmpty()) {
                        zis.closeEntry()
                        continue
                    }
                    if (segments.first() == "__MACOSX" || segments.last() == ".DS_Store") {
                        zis.closeEntry()
                        continue
                    }

                    totalEntries++
                    if (totalEntries > MAX_IMPORT_FILES * 2) {
                        throw IOException("Too many zip entries (limit exceeded)")
                    }

                    val cleanRel = segments.joinToString("/")
                    val outCanonical = File(targetCanonical, cleanRel).canonicalFile
                    if (!isDescendantOf(outCanonical, targetCanonical)) {
                        throw IOException("Zip Slip detected: $rawName")
                    }

                    if (isDir) {
                        if (!outCanonical.exists() && !outCanonical.mkdirs()) {
                            throw IOException("Failed to create directory: $cleanRel")
                        }
                    } else {
                        fileCount++
                        if (fileCount > MAX_IMPORT_FILES) {
                            throw IOException("Too many files in zip (limit: $MAX_IMPORT_FILES)")
                        }
                        if (entry.size > MAX_IMPORT_BYTES) {
                            throw IOException("Zip entry exceeds uncompressed size limit")
                        }
                        val parent = outCanonical.parentFile
                        if (parent != null && !parent.exists() && !parent.mkdirs()) {
                            throw IOException("Failed to create parent directory for: $cleanRel")
                        }
                        outCanonical.outputStream().use { fos ->
                            while (true) {
                                val n = zis.read(buffer)
                                if (n <= 0) break
                                totalBytes += n
                                if (totalBytes > MAX_IMPORT_BYTES) {
                                    throw IOException("Zip uncompressed size exceeds ${MAX_IMPORT_BYTES / (1024 * 1024)}MB limit")
                                }
                                fos.write(buffer, 0, n)
                            }
                        }
                        extractedFilePaths += cleanRel
                    }
                    zis.closeEntry()
                }
            }

            if (extractedFilePaths.isNotEmpty()) {
                val firstSegments = extractedFilePaths.map { path ->
                    val slash = path.indexOf('/')
                    if (slash > 0) path.substring(0, slash) else null
                }
                val commonTop = firstSegments.first()
                if (commonTop != null && firstSegments.all { it == commonTop }) {
                    val topChildren = targetCanonical.listFiles().orEmpty()
                    if (topChildren.size == 1 && topChildren[0].isDirectory && topChildren[0].name == commonTop) {
                        unwrapSingleTopDir(targetCanonical, topChildren[0])
                    }
                }
            }

            return finalName to fileCount
        } catch (t: Throwable) {
            runCatching { targetDir.deleteRecursively() }
            if (t is IOException) throw t
            throw IOException(t.message ?: "Failed to import workspace zip", t)
        }
    }

    /**
     * 友好格式化字节大小（`<1024` -> `B`，`<1MB` -> `KB`，否则 `MB`）。
     */
    fun formatByteSize(bytes: Long): String {
        val safe = bytes.coerceAtLeast(0L)
        return when {
            safe < 1024L -> "$safe B"
            safe < 1024L * 1024L -> String.format(Locale.US, "%.1f KB", safe / 1024.0)
            else -> String.format(Locale.US, "%.1f MB", safe / (1024.0 * 1024.0))
        }
    }

    private fun isDescendantOf(childCanonical: File, parentCanonical: File): Boolean {
        var cur: File? = childCanonical.parentFile
        while (cur != null) {
            if (cur == parentCanonical) return true
            cur = cur.parentFile
        }
        return false
    }

    private fun copyDirectoryRecursively(src: File, dest: File) {
        if (!dest.exists() && !dest.mkdirs()) {
            throw IOException("Failed to create directory: ${dest.name}")
        }
        val children = src.listFiles() ?: return
        for (child in children) {
            val target = File(dest, child.name)
            if (child.isDirectory) {
                copyDirectoryRecursively(child, target)
            } else if (child.isFile) {
                child.inputStream().use { input ->
                    target.outputStream().use { output ->
                        input.copyTo(output)
                    }
                }
                target.setLastModified(child.lastModified())
            }
        }
    }

    private fun unwrapSingleTopDir(targetRoot: File, wrapperDir: File) {
        val tempDir = File(targetRoot, ".__unwrap_${UUID.randomUUID().toString().replace("-", "")}")
        if (!wrapperDir.renameTo(tempDir)) {
            copyDirectoryRecursively(wrapperDir, tempDir)
            wrapperDir.deleteRecursively()
        }
        tempDir.listFiles()?.forEach { child ->
            val dest = File(targetRoot, child.name)
            if (!child.renameTo(dest)) {
                if (child.isDirectory) {
                    copyDirectoryRecursively(child, dest)
                    child.deleteRecursively()
                } else {
                    child.copyTo(dest, overwrite = true)
                    child.delete()
                }
            }
        }
        tempDir.deleteRecursively()
    }

    private fun readFullyUpTo(input: InputStream, dest: ByteArray): Int {
        var offset = 0
        while (offset < dest.size) {
            val n = input.read(dest, offset, dest.size - offset)
            if (n <= 0) break
            offset += n
        }
        return offset
    }

    /** 截断读取时回退末尾不完整的 UTF-8 多字节序列，避免预览末尾出现乱码替换符。 */
    private fun trimIncompleteUtf8Tail(buf: ByteArray, length: Int): Int {
        if (length <= 0) return 0
        var idx = length - 1
        val minIdx = (length - 4).coerceAtLeast(0)
        while (idx >= minIdx && (buf[idx].toInt() and 0xC0) == 0x80) {
            idx--
        }
        if (idx < minIdx) return length
        val lead = buf[idx].toInt() and 0xFF
        val expected = when {
            (lead and 0x80) == 0 -> 1
            (lead and 0xE0) == 0xC0 -> 2
            (lead and 0xF0) == 0xE0 -> 3
            (lead and 0xF8) == 0xF0 -> 4
            else -> return length
        }
        return if (length - idx < expected) idx else length
    }
}
