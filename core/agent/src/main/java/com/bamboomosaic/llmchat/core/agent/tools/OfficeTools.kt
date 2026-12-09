package com.bamboomosaic.llmchat.core.agent.tools

import com.bamboomosaic.llmchat.core.agent.AgentTool
import com.bamboomosaic.llmchat.core.agent.ToolContext
import com.bamboomosaic.llmchat.core.agent.ToolExecutionResult
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import java.io.BufferedOutputStream
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * 45 轮：Office 文档生成工具集——create_docx / create_xlsx。
 * 纯 Kotlin 手写最小 OOXML / SpreadsheetML 结构（ZipOutputStream 打包，零三方依赖）：
 * Word 只含 [Content_Types].xml + _rels/.rels + word/document.xml（Heading1 样式引用 +
 * 段落 + 表格简单边框；bullet 简化为「• 」文本前缀避免 numbering.xml）；
 * Excel 含 workbook + 多 sheet（inlineStr 字符串 / 数字 <v> / 布尔 t="b"）。
 * Word/WPS/Excel 均可直接打开。文件写入 resolveInWorkspace 校验后的工作区路径。
 */

/** XML 文本转义（& < > " ' 五个保留字符；docx/xlsx 共用）。 */
internal fun escapeXml(text: String): String = buildString {
    for (ch in text) {
        when (ch) {
            '&' -> append("&amp;")
            '<' -> append("&lt;")
            '>' -> append("&gt;")
            '"' -> append("&quot;")
            '\'' -> append("&apos;")
            else -> append(ch)
        }
    }
}

/** 零基列号转 Excel 字母列标（0=A … 25=Z, 26=AA …）。 */
internal fun columnLetters(zeroBased: Int): String {
    var n = zeroBased
    val sb = StringBuilder()
    while (true) {
        sb.insert(0, ('A' + n % 26))
        n = n / 26 - 1
        if (n < 0) break
    }
    return sb.toString()
}

/** 把一条 UTF-8 文本写入 zip 条目。 */
private fun writeZipEntry(zip: ZipOutputStream, name: String, content: String) {
    zip.putNextEntry(ZipEntry(name))
    zip.write(content.toByteArray(Charsets.UTF_8))
    zip.closeEntry()
}

/** 解析 JSON 对象参数；非法 JSON / 非对象返回 null。 */
private fun parseArgs(argsJson: String): JsonObject? = try {
    Json.parseToJsonElement(argsJson) as? JsonObject
} catch (e: Exception) {
    null
}

/** 取对象某键的标量文本；[trim]=false 时保留原始内容（正文文本不 trim，尊重 xml:space="preserve"）。 */
private fun JsonObject.scalar(key: String, trim: Boolean = true): String {
    val raw = (this[key] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content.orEmpty()
    return if (trim) raw.trim() else raw
}

// ==================== create_docx ====================

/** 生成最小 OOXML 的 Word 文档（.docx）。 */
class CreateDocxTool : AgentTool {

    override val name = "create_docx"

    override val description =
        "在工作区内生成 Word 文档（.docx，最小 OOXML 结构，Word/WPS 可打开）。" +
            "传入结构化内容块数组：heading（一级标题）/ paragraph（段落）/ bullet（项目符号）/ table（表格，rows 为二维字符串数组），" +
            "可选 title 作为文档大标题写入开头。路径为工作区内相对路径。"

    override val parametersJson =
        """{"type":"object","properties":{"path":{"type":"string","description":"工作区内相对路径，如 报告.docx"},"title":{"type":"string","description":"可选：文档大标题（作为一级标题写入开头）"},"blocks":{"type":"array","description":"内容块数组，元素如 {\"type\":\"heading\",\"text\":\"...\"} / {\"type\":\"paragraph\",\"text\":\"...\"} / {\"type\":\"bullet\",\"text\":\"...\"} / {\"type\":\"table\",\"rows\":[[\"a\",\"b\"]]}"}},"required":["path","blocks"]}"""

    override suspend fun execute(argsJson: String, context: ToolContext): ToolExecutionResult {
        val obj = parseArgs(argsJson)
            ?: return ToolExecutionResult(false, "参数解析失败，需要 path 与 blocks（title 可选）")
        val path = obj.scalar("path")
        if (path.isEmpty()) return ToolExecutionResult(false, "缺少 path：请提供工作区内相对路径")
        val blocks = obj["blocks"] as? JsonArray
            ?: return ToolExecutionResult(false, "blocks 必须是 JSON 数组（元素为 heading/paragraph/bullet/table 内容块）")
        val title = obj.scalar("title")
        val (file, err) = resolveInWorkspace(context, path)
        if (err != null) return ToolExecutionResult(false, err)

        val body = StringBuilder()
        var paragraphCount = 0
        var tableCount = 0
        if (title.isNotBlank()) {
            body.append(paragraphXml(heading = true, text = title))
            paragraphCount++
        }
        for (block in blocks) {
            val b = block as? JsonObject ?: continue
            when (b.scalar("type").lowercase()) {
                "heading" -> {
                    body.append(paragraphXml(heading = true, text = b.scalar("text", trim = false)))
                    paragraphCount++
                }
                "paragraph" -> {
                    body.append(paragraphXml(heading = false, text = b.scalar("text", trim = false)))
                    paragraphCount++
                }
                "bullet" -> {
                    // 简化实现：不用 numbering.xml，「• 」文本前缀模拟项目符号
                    body.append(paragraphXml(heading = false, text = "• " + b.scalar("text", trim = false)))
                    paragraphCount++
                }
                "table" -> {
                    val rows = b["rows"] as? JsonArray ?: continue
                    body.append(tableXml(rows))
                    tableCount++
                }
            }
        }
        if (paragraphCount == 0 && tableCount == 0) {
            return ToolExecutionResult(false, "blocks 未解析出任何有效内容块（至少需要一个 heading/paragraph/bullet/table）")
        }
        // OOXML 规则：body 里 <w:tbl> 之后必须跟一个 <w:p>（否则 Word 判文档损坏），统一在末尾补空段落兜底
        if (tableCount > 0) body.append("<w:p/>")

        val documentXml = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>" +
            "<w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\">" +
            "<w:body>" + body + "<w:sectPr/></w:body></w:document>"
        return try {
            file.parentFile?.mkdirs()
            ZipOutputStream(BufferedOutputStream(FileOutputStream(file))).use { zip ->
                writeZipEntry(zip, "[Content_Types].xml", DOCX_CONTENT_TYPES)
                writeZipEntry(zip, "_rels/.rels", DOCX_RELS)
                writeZipEntry(zip, "word/document.xml", documentXml)
            }
            ToolExecutionResult(true, "已生成 $path（$paragraphCount 段落/$tableCount 表格）")
        } catch (e: Exception) {
            ToolExecutionResult(false, "生成 docx 失败：${e.message ?: e.javaClass.simpleName}")
        }
    }

    private fun paragraphXml(heading: Boolean, text: String): String {
        val pPr = if (heading) "<w:pPr><w:pStyle w:val=\"Heading1\"/></w:pPr>" else ""
        return "<w:p>$pPr<w:r><w:t xml:space=\"preserve\">${escapeXml(text)}</w:t></w:r></w:p>"
    }

    /** 简单单线边框表格；空行/空行内补空单元格，保证 Word 打开不报损坏。 */
    private fun tableXml(rows: JsonArray): String {
        val sb = StringBuilder()
        sb.append("<w:tbl><w:tblPr><w:tblBorders>")
        for (edge in TABLE_EDGES) {
            sb.append("<w:$edge w:val=\"single\" w:sz=\"4\" w:space=\"0\" w:color=\"auto\"/>")
        }
        sb.append("</w:tblBorders></w:tblPr>")
        var rowCount = 0
        for (row in rows) {
            val cells = row as? JsonArray ?: continue
            sb.append("<w:tr>")
            for (cell in cells) {
                val text = (cell as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content ?: ""
                sb.append("<w:tc><w:p><w:r><w:t xml:space=\"preserve\">")
                    .append(escapeXml(text))
                    .append("</w:t></w:r></w:p></w:tc>")
            }
            if (cells.isEmpty()) sb.append("<w:tc><w:p/></w:tc>")
            sb.append("</w:tr>")
            rowCount++
        }
        if (rowCount == 0) sb.append("<w:tr><w:tc><w:p/></w:tc></w:tr>")
        sb.append("</w:tbl>")
        return sb.toString()
    }

    private companion object {
        val TABLE_EDGES = listOf("top", "left", "bottom", "right", "insideH", "insideV")

        const val DOCX_CONTENT_TYPES =
            "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>" +
                "<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">" +
                "<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>" +
                "<Default Extension=\"xml\" ContentType=\"application/xml\"/>" +
                "<Override PartName=\"/word/document.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml\"/>" +
                "</Types>"

        const val DOCX_RELS =
            "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>" +
                "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">" +
                "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument\" Target=\"word/document.xml\"/>" +
                "</Relationships>"
    }
}

// ==================== create_xlsx ====================

/** 生成最小 SpreadsheetML 的 Excel 工作簿（.xlsx，支持多工作表）。 */
class CreateXlsxTool : AgentTool {

    override val name = "create_xlsx"

    override val description =
        "在工作区内生成 Excel 工作簿（.xlsx，最小 SpreadsheetML 结构，Excel/WPS 可打开）。" +
            "传入工作表数组（含名称与二维行数组），单元格支持字符串/数字/布尔三种类型。路径为工作区内相对路径。"

    override val parametersJson =
        """{"type":"object","properties":{"path":{"type":"string","description":"工作区内相对路径，如 数据.xlsx"},"sheets":{"type":"array","description":"工作表数组，元素如 {\"name\":\"Sheet1\",\"rows\":[[\"名称\",123,true],[\"a\",\"b\",\"c\"]]}"}},"required":["path","sheets"]}"""

    /** 单个工作表解析结果：sheet XML + 行数（统计用）。 */
    private data class Sheet(val name: String, val xml: String, val rowCount: Int)

    override suspend fun execute(argsJson: String, context: ToolContext): ToolExecutionResult {
        val obj = parseArgs(argsJson)
            ?: return ToolExecutionResult(false, "参数解析失败，需要 path 与 sheets")
        val path = obj.scalar("path")
        if (path.isEmpty()) return ToolExecutionResult(false, "缺少 path：请提供工作区内相对路径")
        val sheetsElem = obj["sheets"] as? JsonArray
            ?: return ToolExecutionResult(false, "sheets 必须是 JSON 数组（元素为 {\"name\":...,\"rows\":[[...]]}）")
        if (sheetsElem.isEmpty()) return ToolExecutionResult(false, "sheets 不能为空（至少一个工作表）")
        if (sheetsElem.size > MAX_SHEETS) {
            return ToolExecutionResult(false, "工作表数量超上限（$MAX_SHEETS）")
        }
        val (file, err) = resolveInWorkspace(context, path)
        if (err != null) return ToolExecutionResult(false, err)

        val usedNames = mutableSetOf<String>()
        val sheets = mutableListOf<Sheet>()
        var totalRows = 0
        for ((index, elem) in sheetsElem.withIndex()) {
            val s = elem as? JsonObject ?: continue
            var name = s.scalar("name").ifBlank { "Sheet${index + 1}" }
            // Excel 要求工作表名唯一：重名追加序号去重
            while (!usedNames.add(name)) name += "_${index + 1}"
            val rows = s["rows"] as? JsonArray ?: JsonArray(emptyList())
            val (xml, rowCount) = sheetXml(rows)
            sheets += Sheet(name, xml, rowCount)
            totalRows += rowCount
        }
        if (sheets.isEmpty()) return ToolExecutionResult(false, "sheets 未解析出任何有效工作表")

        val contentTypes = buildString {
            append("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>")
            append("<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">")
            append("<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>")
            append("<Default Extension=\"xml\" ContentType=\"application/xml\"/>")
            append("<Override PartName=\"/xl/workbook.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml\"/>")
            for (i in sheets.indices) {
                append("<Override PartName=\"/xl/worksheets/sheet").append(i + 1)
                    .append(".xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml\"/>")
            }
            append("</Types>")
        }
        val workbookXml = buildString {
            append("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>")
            append("<workbook xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\" xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\"><sheets>")
            sheets.forEachIndexed { i, s ->
                append("<sheet name=\"").append(escapeXml(s.name))
                    .append("\" sheetId=\"").append(i + 1)
                    .append("\" r:id=\"rId").append(i + 1).append("\"/>")
            }
            append("</sheets></workbook>")
        }
        val workbookRels = buildString {
            append("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>")
            append("<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">")
            for (i in sheets.indices) {
                append("<Relationship Id=\"rId").append(i + 1)
                    .append("\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet\" Target=\"worksheets/sheet")
                    .append(i + 1).append(".xml\"/>")
            }
            append("</Relationships>")
        }
        return try {
            file.parentFile?.mkdirs()
            ZipOutputStream(BufferedOutputStream(FileOutputStream(file))).use { zip ->
                writeZipEntry(zip, "[Content_Types].xml", contentTypes)
                writeZipEntry(zip, "_rels/.rels", XLSX_RELS)
                writeZipEntry(zip, "xl/workbook.xml", workbookXml)
                writeZipEntry(zip, "xl/_rels/workbook.xml.rels", workbookRels)
                sheets.forEachIndexed { i, s -> writeZipEntry(zip, "xl/worksheets/sheet${i + 1}.xml", s.xml) }
            }
            ToolExecutionResult(true, "已生成 $path（${sheets.size} 工作表/$totalRows 行）")
        } catch (e: Exception) {
            ToolExecutionResult(false, "生成 xlsx 失败：${e.message ?: e.javaClass.simpleName}")
        }
    }

    /** 行数组 → sheetN.xml；字符串走 inlineStr、数字走 <v>（省略 t）、布尔走 t="b"。返回 (xml, 行数)。 */
    private fun sheetXml(rows: JsonArray): Pair<String, Int> {
        val sb = StringBuilder()
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>")
        sb.append("<worksheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\"><sheetData>")
        var rowCount = 0
        for ((r, rowElem) in rows.withIndex()) {
            val cells = rowElem as? JsonArray ?: continue
            rowCount++
            sb.append("<row r=\"").append(r + 1).append("\">")
            for ((c, cell) in cells.withIndex()) {
                val ref = columnLetters(c) + (r + 1)
                val primitive = cell as? JsonPrimitive
                when {
                    primitive == null || primitive is JsonNull -> Unit
                    primitive.isString -> sb.append("<c r=\"").append(ref)
                        .append("\" t=\"inlineStr\"><is><t xml:space=\"preserve\">")
                        .append(escapeXml(primitive.content)).append("</t></is></c>")
                    primitive.booleanOrNull != null -> sb.append("<c r=\"").append(ref)
                        .append("\" t=\"b\"><v>").append(if (primitive.booleanOrNull == true) "1" else "0")
                        .append("</v></c>")
                    else -> sb.append("<c r=\"").append(ref).append("\"><v>")
                        .append(escapeXml(primitive.content)).append("</v></c>")
                }
            }
            sb.append("</row>")
        }
        sb.append("</sheetData></worksheet>")
        return sb.toString() to rowCount
    }

    private companion object {
        const val MAX_SHEETS = 20

        const val XLSX_RELS =
            "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>" +
                "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">" +
                "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument\" Target=\"xl/workbook.xml\"/>" +
                "</Relationships>"
    }
}
