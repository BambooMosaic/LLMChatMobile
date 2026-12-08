package com.bamboomosaic.llmchat.feature.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class WorkspaceFileManagerTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun newWorkspacesRoot(): File =
        File(tempFolder.root, "workspaces").apply { mkdirs() }

    private fun buildZipBytes(entries: List<Pair<String, ByteArray?>>): ByteArray {
        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zos ->
            for ((name, content) in entries) {
                zos.putNextEntry(ZipEntry(name))
                if (content != null) {
                    zos.write(content)
                }
                zos.closeEntry()
            }
        }
        return baos.toByteArray()
    }

    @Test
    fun sanitizeWorkspaceName_stripsIllegalCharsAndDotDotAndCapsLength() {
        assertEquals("clean_name", WorkspaceFileManager.sanitizeWorkspaceName("clean_name"))
        assertEquals("abcdefghij", WorkspaceFileManager.sanitizeWorkspaceName("a\\b/c:d*e?f\"g<h>i|j"))
        assertEquals("evilpath", WorkspaceFileManager.sanitizeWorkspaceName("../evil/../path"))
        assertEquals("工作区", WorkspaceFileManager.sanitizeWorkspaceName("   "))
        assertEquals("工作区", WorkspaceFileManager.sanitizeWorkspaceName(".."))
        assertEquals("工作区", WorkspaceFileManager.sanitizeWorkspaceName("."))
        assertEquals("导入工作区", WorkspaceFileManager.sanitizeWorkspaceName("...", fallback = "导入工作区"))
        assertEquals("x".repeat(32), WorkspaceFileManager.sanitizeWorkspaceName("x".repeat(50)))
    }

    @Test
    fun uniqueWorkspaceName_incrementsSuffixWhenNameExists() {
        val root = newWorkspacesRoot()
        assertEquals("demo", WorkspaceFileManager.uniqueWorkspaceName(root, "demo"))

        File(root, "demo").mkdirs()
        assertEquals("demo_2", WorkspaceFileManager.uniqueWorkspaceName(root, "demo"))

        File(root, "demo_2").mkdirs()
        assertEquals("demo_3", WorkspaceFileManager.uniqueWorkspaceName(root, "demo"))
    }

    @Test
    fun resolveWorkspaceDir_validatesChildAndRejectsTraversal() {
        val root = newWorkspacesRoot()
        val valid = WorkspaceFileManager.resolveWorkspaceDir(root, "ws1")
        assertNotNull(valid)
        assertEquals(root.canonicalFile, valid!!.parentFile)

        assertNull(WorkspaceFileManager.resolveWorkspaceDir(root, ""))
        assertNull(WorkspaceFileManager.resolveWorkspaceDir(root, "   "))
        assertNull(WorkspaceFileManager.resolveWorkspaceDir(root, "."))
        assertNull(WorkspaceFileManager.resolveWorkspaceDir(root, ".."))
        assertNull(WorkspaceFileManager.resolveWorkspaceDir(root, "../outside"))
        assertNull(WorkspaceFileManager.resolveWorkspaceDir(root, "a/b"))
        assertNull(WorkspaceFileManager.resolveWorkspaceDir(root, "a\\b"))
        assertNull(WorkspaceFileManager.resolveWorkspaceDir(root, "C:evil"))
    }

    @Test
    fun listSummariesAndListFiles_scanRecursivelyAndSort() {
        val root = newWorkspacesRoot()
        // 根目录下的普通文件不应被视作工作区
        File(root, "stray.txt").writeText("ignored")

        val beta = File(root, "beta").apply { mkdirs() }
        File(beta, "z.txt").writeText("hello") // 5 bytes
        val sub = File(beta, "src/main").apply { mkdirs() }
        File(sub, "App.kt").writeText("fun main() {}") // 13 bytes

        val alpha = File(root, "alpha").apply { mkdirs() }
        File(alpha, "readme.md").writeText("# Alpha") // 7 bytes

        File(root, "empty").mkdirs()

        val summaries = WorkspaceFileManager.listSummaries(root)
        assertEquals(listOf("alpha", "beta", "empty"), summaries.map { it.name })

        val alphaSummary = summaries[0]
        assertEquals(1, alphaSummary.fileCount)
        assertEquals(7L, alphaSummary.totalBytes)

        val betaSummary = summaries[1]
        assertEquals(2, betaSummary.fileCount)
        assertEquals(18L, betaSummary.totalBytes)

        val emptySummary = summaries[2]
        assertEquals(0, emptySummary.fileCount)
        assertEquals(0L, emptySummary.totalBytes)

        val betaFiles = WorkspaceFileManager.listFiles(root, "beta")
        assertEquals(listOf("src/main/App.kt", "z.txt"), betaFiles.map { it.relativePath })
        assertEquals(13L, betaFiles[0].sizeBytes)
        assertEquals(5L, betaFiles[1].sizeBytes)
    }

    @Test
    fun readFilePreview_supportsTextTruncationBinaryAndBlocksTraversal() {
        val root = newWorkspacesRoot()
        val ws = File(root, "ws").apply { mkdirs() }
        val other = File(root, "other").apply { mkdirs() }
        File(other, "secret.txt").writeText("top-secret")

        File(ws, "hello.txt").writeText("你好世界\nHello")
        val textPreview = WorkspaceFileManager.readFilePreview(root, "ws", "hello.txt")
        assertNotNull(textPreview)
        assertEquals("hello.txt", textPreview!!.relativePath)
        assertFalse(textPreview.isBinary)
        assertFalse(textPreview.truncated)
        assertEquals("你好世界\nHello", textPreview.content)

        // 超长截断（包含多字节 UTF-8 字符截断边界）
        File(ws, "long.txt").writeText("abcdef0123456789")
        val truncatedPreview = WorkspaceFileManager.readFilePreview(root, "ws", "long.txt", maxBytes = 6)
        assertNotNull(truncatedPreview)
        assertTrue(truncatedPreview!!.truncated)
        assertFalse(truncatedPreview.isBinary)
        assertEquals(16L, truncatedPreview.sizeBytes)
        assertEquals("abcdef", truncatedPreview.content)

        // 恰好等于 maxBytes 时不算截断
        val exactPreview = WorkspaceFileManager.readFilePreview(root, "ws", "long.txt", maxBytes = 16)
        assertNotNull(exactPreview)
        assertFalse(exactPreview!!.truncated)
        assertEquals("abcdef0123456789", exactPreview.content)

        // 中文 UTF-8 截断不产生末尾乱码替换符
        File(ws, "cjk.txt").writeText("你好世界") // 12 bytes
        val cjkTruncated = WorkspaceFileManager.readFilePreview(root, "ws", "cjk.txt", maxBytes = 5)
        assertNotNull(cjkTruncated)
        assertTrue(cjkTruncated!!.truncated)
        assertEquals("你", cjkTruncated.content)

        // 二进制检测（前 8KB 内含 0x00）
        File(ws, "data.bin").writeBytes(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x00, 0x01, 0x02))
        val binPreview = WorkspaceFileManager.readFilePreview(root, "ws", "data.bin")
        assertNotNull(binPreview)
        assertTrue(binPreview!!.isBinary)
        assertEquals("", binPreview.content)
        assertEquals(7L, binPreview.sizeBytes)

        // 目录与不存在的文件返回 null
        File(ws, "subdir").mkdirs()
        assertNull(WorkspaceFileManager.readFilePreview(root, "ws", "subdir"))
        assertNull(WorkspaceFileManager.readFilePreview(root, "ws", "missing.txt"))

        // 路径穿越拦截
        assertNull(WorkspaceFileManager.readFilePreview(root, "ws", "../other/secret.txt"))
        assertNull(WorkspaceFileManager.readFilePreview(root, "ws", "..\\other\\secret.txt"))
        assertNull(WorkspaceFileManager.readFilePreview(root, "ws", "subdir/../../other/secret.txt"))
        assertNull(WorkspaceFileManager.readFilePreview(root, "ws", "/etc/passwd"))
    }

    @Test
    fun cloneWorkspace_deepCopiesFilesAndEmptyDirsAndAvoidsCollision() {
        val root = newWorkspacesRoot()
        val src = File(root, "proj").apply { mkdirs() }
        File(src, "root.txt").writeText("v1")
        File(src, "nested/dir").mkdirs()
        File(src, "nested/dir/code.kt").writeText("val x = 1")
        File(src, "empty_sub").mkdirs()

        // 默认空目标名 -> proj_副本
        val copy1 = WorkspaceFileManager.cloneWorkspace(root, "proj", "")
        assertEquals("proj_副本", copy1)
        val copy1Dir = File(root, copy1)
        assertEquals("v1", File(copy1Dir, "root.txt").readText())
        assertEquals("val x = 1", File(copy1Dir, "nested/dir/code.kt").readText())
        assertTrue(File(copy1Dir, "empty_sub").isDirectory)

        // 修改副本不影响源工作区
        File(copy1Dir, "root.txt").writeText("v2")
        assertEquals("v1", File(src, "root.txt").readText())

        // 重名自动递增
        val copy2 = WorkspaceFileManager.cloneWorkspace(root, "proj", "")
        assertEquals("proj_副本_2", copy2)

        val copy3 = WorkspaceFileManager.cloneWorkspace(root, "proj", "proj")
        assertEquals("proj_2", copy3)

        // 源不存在或路径穿越抛异常
        try {
            WorkspaceFileManager.cloneWorkspace(root, "../proj", "bad")
            fail("Expected IOException for traversal source")
        } catch (_: IOException) {
            // expected
        }
    }

    @Test
    fun deleteWorkspace_deletesTargetAndBlocksTraversal() {
        val root = newWorkspacesRoot()
        val outside = File(tempFolder.root, "outside").apply { mkdirs() }
        val outsideFile = File(outside, "keep.txt").apply { writeText("important") }

        val target = File(root, "temp_ws").apply { mkdirs() }
        File(target, "sub").mkdirs()
        File(target, "sub/a.txt").writeText("bye")

        assertFalse(WorkspaceFileManager.deleteWorkspace(root, "../outside"))
        assertTrue(outside.exists())
        assertTrue(outsideFile.exists())

        assertFalse(WorkspaceFileManager.deleteWorkspace(root, "not_exists"))

        assertTrue(WorkspaceFileManager.deleteWorkspace(root, "temp_ws"))
        assertFalse(target.exists())
    }

    @Test
    fun exportAndImportWorkspace_roundTripPreservesAllFiles() {
        val root = newWorkspacesRoot()
        val src = File(root, "orig").apply { mkdirs() }
        File(src, "README.md").writeText("# Workspace")
        File(src, "src/util").mkdirs()
        File(src, "src/util/Helper.kt").writeText("object Helper")

        val zipStream = ByteArrayOutputStream()
        WorkspaceFileManager.exportWorkspaceToStream(root, "orig", zipStream)

        val (importedName, importedCount) = WorkspaceFileManager.importWorkspaceFromZip(
            root = root,
            inputStream = ByteArrayInputStream(zipStream.toByteArray()),
            suggestedName = "restored",
        )
        assertEquals("restored", importedName)
        assertEquals(2, importedCount)

        val files = WorkspaceFileManager.listFiles(root, "restored")
        assertEquals(listOf("README.md", "src/util/Helper.kt"), files.map { it.relativePath })
        assertEquals("# Workspace", File(root, "restored/README.md").readText())
        assertEquals("object Helper", File(root, "restored/src/util/Helper.kt").readText())
    }

    @Test
    fun importWorkspaceFromZip_unwrapsSingleTopDirAndIgnoresMacOsMetadata() {
        val root = newWorkspacesRoot()
        val wrappedZip = buildZipBytes(
            listOf(
                "__MACOSX/" to null,
                "__MACOSX/._myproj" to byteArrayOf(0, 1, 2),
                "myproj/" to null,
                "myproj/.DS_Store" to byteArrayOf(0, 0),
                "myproj/README.md" to "hello".toByteArray(),
                "myproj/src/Main.kt" to "fun main() {}".toByteArray(),
            ),
        )

        val (name, count) = WorkspaceFileManager.importWorkspaceFromZip(
            root = root,
            inputStream = ByteArrayInputStream(wrappedZip),
            suggestedName = "myproj",
        )
        assertEquals("myproj", name)
        assertEquals(2, count)

        val files = WorkspaceFileManager.listFiles(root, "myproj")
        assertEquals(listOf("README.md", "src/Main.kt"), files.map { it.relativePath })
        assertFalse(File(root, "myproj/myproj").exists())
        assertFalse(File(root, "myproj/__MACOSX").exists())

        // 嵌套同名目录 myproj/myproj/a.txt 只剥离最外一层
        val nestedSameNameZip = buildZipBytes(
            listOf("pkg/pkg/inner.txt" to "nested".toByteArray()),
        )
        val (nestedName, nestedCount) = WorkspaceFileManager.importWorkspaceFromZip(
            root = root,
            inputStream = ByteArrayInputStream(nestedSameNameZip),
            suggestedName = "pkg",
        )
        assertEquals("pkg", nestedName)
        assertEquals(1, nestedCount)
        assertEquals(
            listOf("pkg/inner.txt"),
            WorkspaceFileManager.listFiles(root, "pkg").map { it.relativePath },
        )

        // 同时存在根目录平铺文件时不剥壳
        val mixedZip = buildZipBytes(
            listOf(
                "flat.txt" to "root".toByteArray(),
                "sub/a.txt" to "child".toByteArray(),
            ),
        )
        val (mixedName, mixedCount) = WorkspaceFileManager.importWorkspaceFromZip(
            root = root,
            inputStream = ByteArrayInputStream(mixedZip),
            suggestedName = "mixed",
        )
        assertEquals("mixed", mixedName)
        assertEquals(2, mixedCount)
        assertEquals(
            listOf("flat.txt", "sub/a.txt"),
            WorkspaceFileManager.listFiles(root, "mixed").map { it.relativePath },
        )
    }

    @Test
    fun importWorkspaceFromZip_blocksZipSlipAndCleansUpDirtyDir() {
        val root = newWorkspacesRoot()
        val payloads = listOf(
            "../evil.txt",
            "..\\evil.txt",
            "sub/../../evil.txt",
            "C:/evil.txt",
        )

        for ((index, maliciousPath) in payloads.withIndex()) {
            val zipBytes = buildZipBytes(
                listOf(
                    "good.txt" to "safe".toByteArray(),
                    maliciousPath to "pwned".toByteArray(),
                ),
            )
            val suggested = "attack_$index"
            try {
                WorkspaceFileManager.importWorkspaceFromZip(
                    root = root,
                    inputStream = ByteArrayInputStream(zipBytes),
                    suggestedName = suggested,
                )
                fail("Expected IOException for malicious entry: $maliciousPath")
            } catch (_: IOException) {
                // expected
            }
            assertFalse("Dirty dir should be removed for $suggested", File(root, suggested).exists())
            assertFalse("Escaped file must not exist", File(tempFolder.root, "evil.txt").exists())
            assertFalse("Escaped file must not exist in root", File(root, "evil.txt").exists())
        }
    }

    @Test
    fun importWorkspaceFromZip_rejectsTooManyFilesAndInvalidZip() {
        val root = newWorkspacesRoot()

        // 超过文件数上限（MAX_IMPORT_FILES + 1）
        val manyEntries = (1..(WorkspaceFileManager.MAX_IMPORT_FILES + 1)).map { i ->
            "f_$i.txt" to ByteArray(0)
        }
        val bombZip = buildZipBytes(manyEntries)
        try {
            WorkspaceFileManager.importWorkspaceFromZip(
                root = root,
                inputStream = ByteArrayInputStream(bombZip),
                suggestedName = "bomb",
            )
            fail("Expected IOException when file count exceeds limit")
        } catch (_: IOException) {
            // expected
        }
        assertFalse(File(root, "bomb").exists())

        // 非 zip 流
        try {
            WorkspaceFileManager.importWorkspaceFromZip(
                root = root,
                inputStream = ByteArrayInputStream("not a zip".toByteArray()),
                suggestedName = "notzip",
            )
            fail("Expected IOException for non-zip input")
        } catch (_: IOException) {
            // expected
        }
        assertFalse(File(root, "notzip").exists())
    }

    @Test
    fun formatByteSize_formatsUnitsCorrectly() {
        assertEquals("0 B", WorkspaceFileManager.formatByteSize(0))
        assertEquals("512 B", WorkspaceFileManager.formatByteSize(512))
        assertEquals("1023 B", WorkspaceFileManager.formatByteSize(1023))
        assertEquals("1.0 KB", WorkspaceFileManager.formatByteSize(1024))
        assertEquals("1.5 KB", WorkspaceFileManager.formatByteSize(1536))
        assertEquals("1.0 MB", WorkspaceFileManager.formatByteSize(1024L * 1024L))
        assertEquals("2.5 MB", WorkspaceFileManager.formatByteSize(2L * 1024L * 1024L + 512L * 1024L))
    }
}
