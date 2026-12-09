package com.bamboomosaic.llmchat.core.agent

import com.bamboomosaic.llmchat.core.agent.tools.AskUserTool
import com.bamboomosaic.llmchat.core.agent.tools.CreateDocxTool
import com.bamboomosaic.llmchat.core.agent.tools.CreateXlsxTool
import com.bamboomosaic.llmchat.core.agent.tools.DownloadFileTool
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.zip.ZipInputStream

/**
 * 45 轮：新工具纯 JVM 单元测试——create_docx / create_xlsx 的 zip 结构与 XML 内容校验，
 * 以及 ask_user 提问桥、download_file URL 协议门禁等无需网络/Android 环境的纯逻辑。
 * exec_ssh / exec_termux / svg_to_png 走集成层（e2e）覆盖。
 */
class OfficeToolsTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    // ==================== 接口契约 ====================

    @Test
    fun askUserBridgeDefaultsToNull() {
        assertNull(ToolContext("ws", "s1").askUser)
        val params = AgentRunParams(baseUrl = "u", apiKey = "k", model = "m", messages = emptyList())
        assertNull(params.onAskUser)
    }

    // ==================== create_docx ====================

    @Test
    fun createDocxProducesMinimalOoxmlWithEscapingAndTable() = runBlocking {
        val workspace = tempFolder.newFolder("ws_docx")
        val args = buildJsonObject {
            put("path", "报告.docx")
            put("title", "季度报告")
            putJsonArray("blocks") {
                add(buildJsonObject {
                    put("type", "heading")
                    put("text", "第一节 & 风险")
                })
                add(buildJsonObject {
                    put("type", "paragraph")
                    put("text", "这是<段落>文本")
                })
                add(buildJsonObject {
                    put("type", "bullet")
                    put("text", "要点一")
                })
                add(buildJsonObject {
                    put("type", "table")
                    putJsonArray("rows") {
                        add(buildJsonArray { add("A&B"); add("B") })
                        add(buildJsonArray { add("1"); add("2") })
                    }
                })
            }
        }.toString()

        val result = CreateDocxTool().execute(args, ToolContext(workspace.absolutePath, "s1"))
        assertTrue(result.output, result.success)
        assertTrue(result.output.contains("1 表格"))

        val entries = readZip(File(workspace, "报告.docx"))
        assertTrue("[Content_Types].xml" in entries)
        assertTrue("word/document.xml" in entries)
        val doc = entries.getValue("word/document.xml")
        // 标题样式与文本
        assertTrue(doc.contains("Heading1"))
        assertTrue(doc.contains("季度报告"))
        // XML 转义正确（含 & 与 <>）
        assertTrue(doc.contains("第一节 &amp; 风险"))
        assertTrue(doc.contains("这是&lt;段落&gt;文本"))
        // bullet 前缀
        assertTrue(doc.contains("• 要点一"))
        // 表格结构与单元格文本
        assertTrue(doc.contains("<w:tbl>"))
        assertTrue(doc.contains("<w:tr>"))
        assertTrue(doc.contains("A&amp;B"))
        // 不存在二次转义
        assertFalse(doc.contains("&amp;amp;"))
    }

    @Test
    fun createDocxRejectsTraversalAndEmptyBlocks() = runBlocking {
        val workspace = tempFolder.newFolder("ws_docx_bad")
        val tool = CreateDocxTool()

        val traversal = tool.execute(
            buildJsonObject {
                put("path", "../evil.docx")
                putJsonArray("blocks") {
                    add(buildJsonObject { put("type", "paragraph"); put("text", "x") })
                }
            }.toString(),
            ToolContext(workspace.absolutePath, "s1"),
        )
        assertFalse(traversal.success)
        assertFalse(File(workspace.parentFile, "evil.docx").exists())

        val emptyBlocks = tool.execute(
            buildJsonObject {
                put("path", "ok.docx")
                putJsonArray("blocks") {}
            }.toString(),
            ToolContext(workspace.absolutePath, "s1"),
        )
        assertFalse(emptyBlocks.success)
    }

    // ==================== create_xlsx ====================

    @Test
    fun createXlsxProducesInlineStringsNumbersAndBooleans() = runBlocking {
        val workspace = tempFolder.newFolder("ws_xlsx")
        val args = buildJsonObject {
            put("path", "数据.xlsx")
            putJsonArray("sheets") {
                add(buildJsonObject {
                    put("name", "数据<1>")
                    putJsonArray("rows") {
                        add(buildJsonArray { add("名称"); add(123); add(true) })
                        add(buildJsonArray { add("a"); add(1.5); add(false) })
                    }
                })
            }
        }.toString()

        val result = CreateXlsxTool().execute(args, ToolContext(workspace.absolutePath, "s1"))
        assertTrue(result.output, result.success)
        assertTrue(result.output.contains("1 工作表"))
        assertTrue(result.output.contains("2 行"))

        val entries = readZip(File(workspace, "数据.xlsx"))
        assertTrue("[Content_Types].xml" in entries)
        assertTrue("xl/workbook.xml" in entries)
        assertTrue("xl/_rels/workbook.xml.rels" in entries)
        assertTrue("xl/worksheets/sheet1.xml" in entries)

        val sheet = entries.getValue("xl/worksheets/sheet1.xml")
        // 内联字符串
        assertTrue(sheet.contains("t=\"inlineStr\""))
        assertTrue(sheet.contains("<t xml:space=\"preserve\">名称</t>"))
        // 数字单元格：无 t 属性，纯 <v>
        assertTrue(sheet.contains("<c r=\"B1\"><v>123</v></c>"))
        assertTrue(sheet.contains("<c r=\"B2\"><v>1.5</v></c>"))
        // 布尔单元格：t="b" + 1/0
        assertTrue(sheet.contains("<c r=\"C1\" t=\"b\"><v>1</v></c>"))
        assertTrue(sheet.contains("<c r=\"C2\" t=\"b\"><v>0</v></c>"))
        assertTrue(sheet.contains("<row r=\"1\">"))
        assertTrue(sheet.contains("<row r=\"2\">"))

        val workbook = entries.getValue("xl/workbook.xml")
        // sheet 名 XML 转义
        assertTrue(workbook.contains("name=\"数据&lt;1&gt;\""))
        assertTrue(workbook.contains("sheetId=\"1\""))
        assertTrue(workbook.contains("r:id=\"rId1\""))
    }

    @Test
    fun createXlsxSupportsMultipleSheetsAndWideColumns() = runBlocking {
        val workspace = tempFolder.newFolder("ws_xlsx_multi")
        val wideRow = buildJsonArray {
            for (c in 0 until 28) add("v$c") // 28 列 → 超出 Z，触发 AA/AB 列标
        }
        val args = buildJsonObject {
            put("path", "multi.xlsx")
            putJsonArray("sheets") {
                add(buildJsonObject {
                    put("name", "First")
                    putJsonArray("rows") { add(wideRow) }
                })
                add(buildJsonObject {
                    put("name", "Second")
                    putJsonArray("rows") {
                        add(buildJsonArray { add("x") })
                    }
                })
            }
        }.toString()

        val result = CreateXlsxTool().execute(args, ToolContext(workspace.absolutePath, "s1"))
        assertTrue(result.output, result.success)
        assertTrue(result.output.contains("2 工作表"))

        val entries = readZip(File(workspace, "multi.xlsx"))
        val sheet1 = entries.getValue("xl/worksheets/sheet1.xml")
        val sheet2 = entries.getValue("xl/worksheets/sheet2.xml")
        // 列标字母：Z 之后 AA/AB
        assertTrue(sheet1.contains("\"Z1\""))
        assertTrue(sheet1.contains("\"AA1\""))
        assertTrue(sheet1.contains("\"AB1\""))
        assertTrue(sheet2.contains("<t xml:space=\"preserve\">x</t>"))
        // 多 sheet 的 workbook 关系链
        val rels = entries.getValue("xl/_rels/workbook.xml.rels")
        assertTrue(rels.contains("Target=\"worksheets/sheet1.xml\""))
        assertTrue(rels.contains("Target=\"worksheets/sheet2.xml\""))
    }

    // ==================== ask_user ====================

    @Test
    fun askUserFailsWhenBridgeMissing() = runBlocking {
        val result = AskUserTool().execute(
            buildJsonObject { put("prompt", "A 还是 B？") }.toString(),
            ToolContext(tempFolder.root.absolutePath, "s1"),
        )
        assertFalse(result.success)
        assertTrue(result.output.contains("不支持向用户提问"))
    }

    @Test
    fun askUserSuspendsAndReturnsUserAnswerWithOptions() = runBlocking {
        var capturedPrompt: String? = null
        var capturedOptions: List<String> = emptyList()
        val bridge: suspend (String, List<String>) -> String = { prompt, options ->
            capturedPrompt = prompt
            capturedOptions = options
            "选 B"
        }
        val result = AskUserTool().execute(
            buildJsonObject {
                put("prompt", "用哪个方案？")
                putJsonArray("options") {
                    add("方案 A")
                    add("") // 空串被过滤
                    add(buildJsonObject { put("x", 1) }) // 非标量元素被忽略
                    add("方案 B")
                }
            }.toString(),
            ToolContext(tempFolder.root.absolutePath, "s1", askUser = bridge),
        )
        assertTrue(result.output, result.success)
        assertEquals("用户回答：选 B", result.output)
        assertEquals("用哪个方案？", capturedPrompt)
        assertEquals(listOf("方案 A", "方案 B"), capturedOptions)
    }

    @Test
    fun askUserRejectsBlankPrompt() = runBlocking {
        val bridge: suspend (String, List<String>) -> String = { _, _ -> "不应被调用" }
        val result = AskUserTool().execute(
            buildJsonObject { put("prompt", "   ") }.toString(),
            ToolContext(tempFolder.root.absolutePath, "s1", askUser = bridge),
        )
        assertFalse(result.success)
        assertTrue(result.output.contains("缺少 prompt"))
    }

    // ==================== download_file（仅协议门禁，不触网） ====================

    @Test
    fun downloadFileRejectsNonHttpUrlWithoutNetwork() = runBlocking {
        val workspace = tempFolder.newFolder("ws_dl")
        val result = DownloadFileTool().execute(
            buildJsonObject {
                put("url", "file:///data/data/com.termux/files/usr/bin/sh")
                put("path", "out.bin")
            }.toString(),
            ToolContext(workspace.absolutePath, "s1"),
        )
        assertFalse(result.success)
        assertTrue(result.output.contains("http"))
        assertFalse(File(workspace, "out.bin").exists())
    }

    // ==================== Helpers ====================

    /** 读取 zip 全部条目为 name → UTF-8 文本（docx/xlsx 均为纯文本 XML 条目）。 */
    private fun readZip(file: File): Map<String, String> {
        val entries = mutableMapOf<String, String>()
        ZipInputStream(file.inputStream().buffered()).use { zin ->
            while (true) {
                val entry = zin.nextEntry ?: break
                entries[entry.name] = zin.readBytes().toString(Charsets.UTF_8)
                zin.closeEntry()
            }
        }
        return entries
    }
}
