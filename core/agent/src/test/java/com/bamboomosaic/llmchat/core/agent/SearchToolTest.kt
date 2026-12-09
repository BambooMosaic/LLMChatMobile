package com.bamboomosaic.llmchat.core.agent

import com.bamboomosaic.llmchat.core.agent.tools.SearchTool
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * snapshot.9 轮：search_files 工作区搜索工具纯 JVM 单元测试——
 * content/filename 两种模式、大小写/正则开关、生成物目录与二进制/大文件跳过、
 * 结果上限截断、零匹配「成功 + 调整建议」语义、参数错误与未绑定工作区兜底。
 * exec_ssh alias 与 SshProbe 走集成层（e2e）覆盖（需真实 SSH 服务）。
 */
class SearchToolTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val tool = SearchTool()

    private fun wsContext(root: File) = ToolContext(root.absolutePath, "s1")

    private fun searchArgs(
        pattern: String,
        scope: String? = null,
        regex: Boolean? = null,
        caseSensitive: Boolean? = null,
        maxResults: Int? = null,
    ): String = buildJsonObject {
        put("pattern", pattern)
        scope?.let { put("scope", it) }
        regex?.let { put("regex", it) }
        caseSensitive?.let { put("case_sensitive", it) }
        maxResults?.let { put("max_results", it) }
    }.toString()

    // ==================== content 模式 ====================

    @Test
    fun contentMatchReportsLineNumbersAndAggregateSummary() = runBlocking {
        val ws = tempFolder.newFolder("ws_content")
        File(ws, "a.kt").writeText("line1\nhello world\nline3")
        File(ws, "b.md").writeText("say hello\n")

        val result = tool.execute(searchArgs("hello"), wsContext(ws))
        assertTrue(result.output, result.success)
        assertTrue(result.output, result.output.contains("共 2 个文件 2 处匹配（显示前 2 处）"))
        assertTrue(result.output, result.output.contains("a.kt:2: hello world"))
        assertTrue(result.output, result.output.contains("b.md:1: say hello"))
    }

    @Test
    fun caseInsensitiveByDefaultAndCaseSensitiveOption() = runBlocking {
        val ws = tempFolder.newFolder("ws_case")
        File(ws, "note.txt").writeText("Hello World\n")

        // 默认大小写不敏感
        val insensitive = tool.execute(searchArgs("hello world"), wsContext(ws))
        assertTrue(insensitive.output, insensitive.success)
        assertTrue(insensitive.output, insensitive.output.contains("1 处匹配"))

        // case_sensitive = true 时不命中
        val sensitive = tool.execute(searchArgs("hello world", caseSensitive = true), wsContext(ws))
        assertTrue(sensitive.output, sensitive.success)
        assertTrue(sensitive.output, sensitive.output.contains("未找到匹配"))
    }

    @Test
    fun regexModeMatchesAndInvalidRegexFailsWithParamError() = runBlocking {
        val ws = tempFolder.newFolder("ws_regex")
        File(ws, "code.txt").writeText("val name = \"world\"\nfoo\n")

        val hit = tool.execute(searchArgs("w.r.d", regex = true), wsContext(ws))
        assertTrue(hit.output, hit.success)
        assertTrue(hit.output, hit.output.contains("code.txt:1: val name = \"world\""))

        val bad = tool.execute(searchArgs("(unclosed", regex = true), wsContext(ws))
        assertFalse(bad.output, bad.success)
        assertTrue(bad.output, bad.output.contains("非法正则"))
    }

    // ==================== filename 模式 ====================

    @Test
    fun filenameModeListsRelativePathsOnly() = runBlocking {
        val ws = tempFolder.newFolder("ws_filename")
        File(ws, "src").mkdirs()
        File(ws, "src/Main.kt").writeText("fun main() {}")
        File(ws, "data.csv").writeText("x,y")

        val result = tool.execute(searchArgs("main", scope = "filename"), wsContext(ws))
        assertTrue(result.output, result.success)
        assertTrue(result.output, result.output.contains("共 1 个文件匹配"))
        assertTrue(result.output, result.output.contains("src/Main.kt"))
        assertFalse(result.output, result.output.contains("data.csv"))
    }

    // ==================== 跳过规则 ====================

    @Test
    fun binaryFilesAreSkippedInContentSearch() = runBlocking {
        val ws = tempFolder.newFolder("ws_binary")
        val bytes = ByteArray(16)
        "abc".toByteArray().copyInto(bytes)
        bytes[5] = 0
        "hello".toByteArray().copyInto(bytes, 6)
        File(ws, "bin.dat").writeBytes(bytes)
        File(ws, "text.txt").writeText("hello text\n")

        val result = tool.execute(searchArgs("hello"), wsContext(ws))
        assertTrue(result.output, result.success)
        assertTrue(result.output, result.output.contains("共 1 个文件 1 处匹配"))
        assertFalse(result.output, result.output.contains("bin.dat"))
    }

    @Test
    fun oversizedFilesAreSkippedInContentSearch() = runBlocking {
        val ws = tempFolder.newFolder("ws_oversize")
        File(ws, "huge.log").writeText("x".repeat(1024 * 1024 + 1) + "\nhello in big\n")
        File(ws, "small.txt").writeText("hello small\n")

        val result = tool.execute(searchArgs("hello"), wsContext(ws))
        assertTrue(result.output, result.success)
        assertTrue(result.output, result.output.contains("共 1 个文件 1 处匹配"))
        assertFalse(result.output, result.output.contains("huge.log"))
    }

    @Test
    fun generatedDirectoriesLikeNodeModulesAreExcluded() = runBlocking {
        val ws = tempFolder.newFolder("ws_skip")
        File(ws, "node_modules/pkg").mkdirs()
        File(ws, "node_modules/pkg/index.js").writeText("hello from deps\n")
        File(ws, ".git/hooks").mkdirs()
        File(ws, ".git/hooks/x").writeText("hello git\n")
        File(ws, "app.js").writeText("hello app\n")

        val result = tool.execute(searchArgs("hello"), wsContext(ws))
        assertTrue(result.output, result.success)
        assertTrue(result.output, result.output.contains("共 1 个文件 1 处匹配"))
        assertFalse(result.output, result.output.contains("node_modules"))
        assertFalse(result.output, result.output.contains(".git"))
        assertTrue(result.output, result.output.contains("app.js:1: hello app"))
    }

    // ==================== 结果上限 ====================

    @Test
    fun defaultMaxResultsTruncatesAt50() = runBlocking {
        val ws = tempFolder.newFolder("ws_truncate")
        File(ws, "big.txt").writeText((1..60).joinToString("\n") { "needle $it" })

        val result = tool.execute(searchArgs("needle"), wsContext(ws))
        assertTrue(result.output, result.success)
        assertTrue(result.output, result.output.contains("共 1 个文件 60 处匹配（显示前 50 处）"))
        assertTrue(result.output, result.output.contains("needle 50"))
        assertFalse(result.output, result.output.contains("needle 51"))
    }

    @Test
    fun maxResultsCappedAt200() = runBlocking {
        val ws = tempFolder.newFolder("ws_cap")
        File(ws, "big.txt").writeText((1..250).joinToString("\n") { "needle $it" })

        val result = tool.execute(searchArgs("needle", maxResults = 300), wsContext(ws))
        assertTrue(result.output, result.success)
        assertTrue(result.output, result.output.contains("共 1 个文件 250 处匹配（显示前 200 处）"))
        assertTrue(result.output, result.output.contains("needle 200"))
        assertFalse(result.output, result.output.contains("needle 201"))
    }

    // ==================== 零匹配语义 ====================

    @Test
    fun zeroMatchIsSuccessWithRetryHints() = runBlocking {
        val ws = tempFolder.newFolder("ws_zero")
        File(ws, "a.txt").writeText("nothing special\n")

        val result = tool.execute(searchArgs("quantum"), wsContext(ws))
        assertTrue("搜索无结果不是失败", result.success)
        assertTrue(result.output, result.output.contains("未找到匹配"))
        assertTrue(result.output, result.output.contains("scope"))
        assertTrue(result.output, result.output.contains("case_sensitive"))
    }

    // ==================== 参数错误与工作区边界 ====================

    @Test
    fun invalidParamsAndUnboundWorkspaceFailGracefully() = runBlocking {
        val bound = ToolContext(tempFolder.root.absolutePath, "s1")

        val missingPattern = tool.execute("{}", bound)
        assertFalse(missingPattern.success)
        assertTrue(missingPattern.output, missingPattern.output.contains("缺少 pattern"))

        val badJson = tool.execute("not json", bound)
        assertFalse(badJson.success)
        assertTrue(badJson.output, badJson.output.contains("参数解析失败"))

        val unbound = tool.execute(searchArgs("x"), ToolContext(null, "s1"))
        assertFalse(unbound.success)
        assertTrue(unbound.output, unbound.output.contains("未绑定工作区"))
    }
}
