package com.bamboomosaic.llmchat.feature.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import kotlinx.coroutines.delay
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bamboomosaic.llmchat.feature.chat.i18n.LocalAppStrings
import com.mikepenz.markdown.compose.components.MarkdownComponentModel
import com.mikepenz.markdown.compose.components.markdownComponents
import com.mikepenz.markdown.m3.Markdown
import com.mikepenz.markdown.m3.markdownColor
import com.mikepenz.markdown.m3.markdownTypography
import dev.snipme.highlights.Highlights
import dev.snipme.highlights.model.BoldHighlight
import dev.snipme.highlights.model.ColorHighlight
import dev.snipme.highlights.model.SyntaxLanguage
import dev.snipme.highlights.model.SyntaxThemes
import org.intellij.markdown.ast.ASTNode
import org.intellij.markdown.ast.getTextInNode
import org.intellij.markdown.flavours.gfm.GFMElementTypes
import org.intellij.markdown.flavours.gfm.GFMTokenTypes
import org.intellij.markdown.MarkdownTokenTypes

/**
 * Markdown 渲染：
 * - 全局自动换行（标题/列表/引用/正文/代码块内文本），只有表格保留横向滚动；
 * - 代码块：spotlight（dev.snipme:highlights）语法高亮 + 头部复制按钮；
 *   自渲染 AnnotatedString 实现折行（替换库内置的横向滚动版本）；
 * - 表格：网格线 + 表头底色 + 横向滚动。
 */
@Composable
fun MarkdownText(
    content: String,
    modifier: Modifier = Modifier,
    enableHorizontalScroll: Boolean = true,
) {
    val components = markdownComponents(
        codeFence = { model -> CodeBlockWithCopy(model, fence = true) },
        // codeBlock（缩进代码块）不注册：AI 回复中带缩进的编号列表等普通文本
        // 会被误渲染为巨型代码块（超高 item 导致列表滚动二次测量跳变）。
        table = { model -> BorderedTable(model) },
    )
    // 注：0.33+ 的库版本默认异步解析（item 首次组合显示 Loading 占位，解析完成后内容
    // 撑高 → LazyColumn 高度剧变 → 滚动补偿 → 上跳抖动），故固定使用 0.32.0（同步解析，
    // 首次组合即完整渲染，item 高度一次到位，滚动稳定）。
    Markdown(
        content = content,
        colors = markdownColor(),
        typography = markdownTypography(
            h1 = MaterialTheme.typography.titleLarge,
            h2 = MaterialTheme.typography.titleMedium,
            h3 = MaterialTheme.typography.titleSmall,
            h4 = MaterialTheme.typography.titleSmall,
            h5 = MaterialTheme.typography.bodyLarge,
            h6 = MaterialTheme.typography.bodyLarge,
            text = MaterialTheme.typography.bodyMedium,
            paragraph = MaterialTheme.typography.bodyMedium,
            code = MaterialTheme.typography.bodySmall,
            inlineCode = MaterialTheme.typography.bodyMedium,
        ),
        components = components,
        modifier = modifier.fillMaxWidth(),
    )
}

/** 语言名 → highlights 语言（库支持的 18 种；JSON/SQL 等不支持的语言返回 null，回退自动推断）。 */
private fun guessLanguage(name: String?): SyntaxLanguage? {
    val n = name?.trim()?.lowercase() ?: return null
    return when (n) {
        "kotlin", "kt" -> SyntaxLanguage.KOTLIN
        "java" -> SyntaxLanguage.JAVA
        "python", "py" -> SyntaxLanguage.PYTHON
        "javascript", "js" -> SyntaxLanguage.JAVASCRIPT
        "typescript", "ts" -> SyntaxLanguage.TYPESCRIPT
        "shell", "sh", "bash", "zsh" -> SyntaxLanguage.SHELL
        "go", "golang" -> SyntaxLanguage.GO
        "rust", "rs" -> SyntaxLanguage.RUST
        "c" -> SyntaxLanguage.C
        "cpp", "c++" -> SyntaxLanguage.CPP
        "csharp", "cs", "c#" -> SyntaxLanguage.CSHARP
        "ruby", "rb" -> SyntaxLanguage.RUBY
        "php" -> SyntaxLanguage.PHP
        "swift" -> SyntaxLanguage.SWIFT
        "dart" -> SyntaxLanguage.DART
        else -> null
    }
}

/** 从 fence 的语言信息行提取语言名（AST：CODE_FENCE_INFO 总在子节点首位）。 */
private fun fenceLanguage(model: MarkdownComponentModel, fence: Boolean): String? {
    if (!fence) return null
    return try {
        val info = model.node.children.firstOrNull { it.type == MarkdownTokenTypes.FENCE_LANG } ?: return null
        model.content.substring(info.startOffset, info.endOffset).trim().takeIf { it.isNotBlank() }
    } catch (e: Exception) {
        null
    }
}

/** 提取代码纯文本：fence 取 CODE_FENCE_CONTENT 子节点；indent block 取整节点文本。 */
private fun extractCode(model: MarkdownComponentModel, fence: Boolean): String = try {
    if (fence) {
        model.node.children
            .filter { it.type == MarkdownTokenTypes.CODE_FENCE_CONTENT }
            .joinToString("\n") { model.content.substring(it.startOffset, it.endOffset) }
            .ifBlank { model.content }
    } else {
        model.content
    }
} catch (e: Exception) {
    model.content
}

/** 代码文字样式：小号等宽，深浅主题分别用对应文字色。 */
@Composable
private fun codeTextStyle(): TextStyle = TextStyle(
    fontFamily = MaterialTheme.typography.bodySmall.fontFamily,
    fontSize = MaterialTheme.typography.bodySmall.fontSize,
    color = MaterialTheme.colorScheme.onSurface,
)

/**
 * 高亮配色（按主题）：关键字紫、字符串绿、数字橙、注释灰。
 * 用 SyntaxThemes.default(darkMode) 为底，copy 覆盖成应用统一配色。
 */
@Composable
private fun codeHighlightsBuilder(language: String? = null): Pair<Highlights.Builder, SyntaxLanguage?> {
    val dark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    val base = SyntaxThemes.default(darkMode = dark)
    val theme = base.copy(
        keyword = if (dark) 0xFFC792EA.toInt() else 0xFF7B1FA2.toInt(),
        string = if (dark) 0xFFA5D6A7.toInt() else 0xFF2E7D32.toInt(),
        literal = if (dark) 0xFFF78C6C.toInt() else 0xFFE65100.toInt(),
        comment = if (dark) 0xFF7A7A7A.toInt() else 0xFF8A8A8A.toInt(),
        multilineComment = if (dark) 0xFF7A7A7A.toInt() else 0xFF8A8A8A.toInt(),
        metadata = if (dark) 0xFF82AAFF.toInt() else 0xFF1565C0.toInt(),
        // default 主题的标点是透明的（括号/冒号/等号会"消失"），必须显式给色
        punctuation = if (dark) 0xFFB0BEC5.toInt() else 0xFF455A64.toInt(),
        mark = if (dark) 0xFFFFCB6B.toInt() else 0xFFB58900.toInt(),
    )
    val lang = guessLanguage(language)
    val builder = remember(theme, lang) {
        Highlights.Builder(theme = theme).let { b -> if (lang != null) b.language(lang) else b }
    }
    return builder to lang
}

/** 简易亮度估算（0-1），用于判断深浅主题。 */
private fun Color.luminance(): Float = (0.299f * red + 0.587f * green + 0.114f * blue)

/** 代码块：头部（复制按钮）+ 高亮正文（自动折行，不横向滚动）。 */
@Composable
private fun CodeBlockWithCopy(model: MarkdownComponentModel, fence: Boolean) {
    val s = LocalAppStrings.current
    val clipboard = LocalClipboardManager.current
    var copied by remember { mutableStateOf(false) }

    LaunchedEffect(copied) {
        if (copied) {
            delay(1500)
            copied = false
        }
    }

    // 用 AST 精确提取代码文本：fence 的子节点 CODE_FENCE_CONTENT 是纯代码；
    // indent code block（fence=false）直接取整块文本
    val codeText = remember(model.node, model.content) { extractCode(model, fence) }
    val (builder, _) = codeHighlightsBuilder(fenceLanguage(model, fence))
    val highlights = remember(codeText, builder) {
        builder.code(codeText).build()
    }

    // 16 轮重制：圆角 10dp 细边框；顶部栏深灰/浅灰底；代码区底色与全局背景一致；语法高亮保留
    val isDark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    val containerBorder = if (isDark) Color(0xFF3C3C3C) else Color(0xFFDDDDDD)
    val headerBackground = if (isDark) Color(0xFF2B2B2B) else Color(0xFFEFEFEF)
    val codeBackground = MaterialTheme.colorScheme.background

    Surface(
        shape = RoundedCornerShape(10.dp),
        color = codeBackground,
        border = androidx.compose.foundation.BorderStroke(1.dp, containerBorder),
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp),
    ) {
        Column {
            // 顶部栏：语言标签 + 复制按钮（深灰/浅灰底），单行紧凑高度
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(28.dp)
                    .background(headerBackground)
                    .padding(start = 10.dp, end = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = fenceLanguage(model, fence)?.ifBlank { "code" } ?: "code",
                    style = MaterialTheme.typography.labelSmall.copy(lineHeight = 13.sp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                )
                Spacer(Modifier.weight(1f))
                Text(
                    text = if (copied) s.copied else s.copy,
                    style = MaterialTheme.typography.labelSmall.copy(lineHeight = 13.sp),
                    color = if (copied) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.clickable {
                        clipboard.setText(AnnotatedString(codeText))
                        copied = true
                    },
                )
            }
            // 高亮正文：底色与全局背景一致，普通 Text 直接折行
            Text(
                text = buildHighlightedCode(codeText, highlights),
                style = codeTextStyle(),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 12.dp, end = 12.dp, bottom = 8.dp, top = 4.dp),
            )
        }
    }
}

/** 用 highlights 结果构造 AnnotatedString（着色 + 加粗），文本自然折行。 */
private fun buildHighlightedCode(code: String, highlights: Highlights): AnnotatedString =
    buildAnnotatedString {
        append(code)
        highlights.getHighlights()
            .filterIsInstance<ColorHighlight>()
            .forEach {
                if (it.location.end <= code.length) {
                    addStyle(
                        SpanStyle(color = Color(it.rgb)),
                        start = it.location.start,
                        end = it.location.end,
                    )
                }
            }
        highlights.getHighlights()
            .filterIsInstance<BoldHighlight>()
            .forEach {
                if (it.location.end <= code.length) {
                    addStyle(SpanStyle(fontWeight = FontWeight.Bold), start = it.location.start, end = it.location.end)
                }
            }
    }

/**
 * 20 轮：适合聊天的表格——无外框无竖线，行间横线，表头分隔加粗。
 * 列宽按各列内容的自然宽度计算（52~320dp）；自然总宽 ≤ 消息宽度时撑满消息宽度，
 * 超出时保持自然宽度并横向滚动（列宽不被挤压）。
 * 48 轮 BUG-4 重构：滚动容器与表格内容分离——外层容器固定占满消息宽度并持有横向滚动，
 * 表格内容（行/列）按自身宽度测量（widthIn min/max 约束），不再被外层宽度约束压成视口宽，
 * 保证宽表最右列始终经横滑可达。
 * 49 轮：单元格支持常用行内 Markdown（加粗/斜体/行内代码/删除线/链接，链接可点击），
 * 列宽测量改用剥离标记后的可见文本。
 */
@Composable
private fun BorderedTable(model: MarkdownComponentModel) {
    val rows = remember(model.node, model.content) { parseTableRows(model) }
    if (rows.isEmpty()) return
    // 单元格行内 Markdown 一次性解析（token 树），列宽测量与单元格渲染共用；
    // 50 轮：超长单元格（> [MAX_INLINE_PARSE_CHARS]）跳过行内解析——tokenizeInline 每位置
    // matchDelimited 全程 indexOf 呈 O(n²)，数万字符的单格会组合期秒级卡顿，护栏下纯字面量
    // 显示（只损失行内样式），列宽测量走纯文本路径不受影响
    val cellTokens = remember(rows) {
        rows.map { row -> row.map { cell ->
            if (cell.length > MAX_INLINE_PARSE_CHARS) listOf(InlineToken.Plain(cell))
            else tokenizeInline(cell)
        } }
    }
    val columnCount = rows.maxOf { it.size }
    val borderColor = MaterialTheme.colorScheme.outlineVariant
    val cellStyle = MaterialTheme.typography.bodySmall
    val density = LocalDensity.current
    val textMeasurer = rememberTextMeasurer()

    androidx.compose.foundation.layout.BoxWithConstraints {
        val availablePx = with(density) { maxWidth.toPx() }
        val minPx = with(density) { 52.dp.toPx() }
        val maxPx = with(density) { 320.dp.toPx() }
        // 每列自然宽度 = 列内最长单行的像素宽（52~320dp 截断）；测量用剥离行内标记后的可见文本，
        // 避免宽度虚高（链接只计文本长度）
        val naturals = remember(cellTokens, availablePx) {
            (0 until columnCount).map { col ->
                cellTokens.maxOf { row ->
                    cellPlainText(row.getOrElse(col) { emptyList() }).split('\n')
                        .maxOfOrNull { line ->
                            if (line.isBlank()) 0f
                            else textMeasurer.measure(line, cellStyle, maxLines = 1)
                                .size.width.toFloat()
                        } ?: 0f
                }.coerceIn(minPx, maxPx)
            }
        }
        val totalNatural = naturals.sum()
        // 自然总宽超出消息宽度 → 横向滚动模式（列宽保持自然值，不再挤压）
        val scrollable = totalNatural > availablePx
        // 视口宽作为表格内容的最小宽（窄表撑满观感）；无界宽度宿主退化为纯内容宽
        val viewportDp = if (maxWidth.value.isFinite()) maxWidth else Dp.Unspecified
        val scrollState = rememberScrollState()
        // 49 轮：网格线配色与表头底色（BUG-4 重构时竖向分界线与表头底色丢失，此处补回）
        val headerBackground = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
        val gridColor = borderColor
        val gridStroke = with(density) { 0.5.dp.toPx() }

        // 外层：占满消息宽度 + 持有横向滚动（内容可溢出容器，右缘经横滑可达）
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 6.dp)
                .horizontalScroll(scrollState),
        ) {
            // 内层：表格内容按自身宽度测量——宽表保持自然总宽（min 不生效）；
            // 窄表 min/max 钉在视口宽（加权列需要有界宽度才能按比例分配）
            Column(
                modifier = (if (scrollable) {
                    Modifier.widthIn(min = viewportDp)
                } else {
                    Modifier.widthIn(min = viewportDp, max = viewportDp)
                })
                    .border(1.dp, borderColor, RoundedCornerShape(4.dp))
                    .drawBehind {
                        // 列间竖向分界线：按自然列宽比例定位（滚动模式 size.width=自然总宽，精确；
                        // 撑满模式各列按权重分配，比例定位同样精确）
                        if (totalNatural > 0f) {
                            var acc = 0f
                            for (i in 0 until columnCount - 1) {
                                acc += naturals[i]
                                val x = acc * (size.width / totalNatural)
                                drawLine(gridColor, Offset(x, 0f), Offset(x, size.height), gridStroke)
                            }
                        }
                    },
            ) {
                rows.forEachIndexed { rowIndex, row ->
                    val isHeader = rowIndex == 0
                    Row(modifier = if (scrollable) Modifier else Modifier.fillMaxWidth()) {
                        (0 until columnCount).forEach { col ->
                            // 49 轮：第一列（行表头）与第一行（列表头）同等表头底色，
                            // 两类表头形态的观感统一（用户反馈：第一列表头此前无分界/样式）
                            val isHeaderCell = isHeader || col == 0
                            CellText(
                                tokens = cellTokens[rowIndex].getOrElse(col) { emptyList() },
                                style = cellStyle,
                                modifier =
                                    (if (scrollable) {
                                        Modifier
                                            .width(with(density) { naturals[col].toDp() })
                                    } else {
                                        Modifier
                                            .weight(naturals[col])
                                    })
                                        .then(if (isHeaderCell) Modifier.background(headerBackground) else Modifier)
                                        .padding(horizontal = 8.dp, vertical = 10.dp),
                            )
                        }
                    }
                    if (rowIndex < rows.lastIndex) {
                        HorizontalDivider(
                            color = if (rowIndex == 0) borderColor else borderColor.copy(alpha = 0.5f),
                            thickness = if (rowIndex == 0) 1.dp else 0.5.dp,
                        )
                    }
                }
            }
        }
    }
}

/** 从 AST 解析表格行列：GFM 结构 TABLE > ROW > CELL（跳过 HEADER 分隔行）。 */
private fun parseTableRows(model: MarkdownComponentModel): List<List<String>> {
    return try {
        model.node.children
            .filter { it.type == GFMElementTypes.ROW }
            .map { rowNode ->
                rowNode.children
                    .filter { it.type == GFMTokenTypes.CELL }
                    .map { cell ->
                        // 单元格内的 <br>/<br/> 是换行而非分列；还原为真实换行
                        model.content.substring(cell.startOffset, cell.endOffset)
                            .replace(Regex("<br\\s*/?>", RegexOption.IGNORE_CASE), "\n")
                            .trim()
                    }
            }
            .filter { it.isNotEmpty() }
    } catch (e: Exception) {
        emptyList()
    }
}

/**
 * 49 轮：表格单元格行内 Markdown——由 22 轮仅 `**加粗**` 扩展为常用行内语法：
 * 加粗 `**x**`、斜体 `*x*`、行内代码 `` `x` ``（等宽 + 主色调）、删除线 `~~x~~`、
 * 链接 `[x](url)`（主色调 + 下划线，点击经 Text 内建的 LinkAnnotation 处理打开浏览器）。
 * 解析产物为与样式解耦的 token 树（单元格渲染与列宽纯文本测量共用）；
 * 优先级：转义 > 行内代码 > 链接 > 加粗（先于斜体匹配）> 删除线 > 斜体；
 * 未闭合或开合不合法（内容为空、内侧紧贴空格）的标记一律原样保留（延续旧 ** 的口径）；
 * 嵌套：代码内容不再二次解析；其余标记内容可继续嵌套其他标记（链接文本内不再嵌链接）。
 */
private enum class InlineKind { BOLD, ITALIC, CODE, STRIKE }

/** 单元格行内片段：无样式的字面量 / 单种标记包裹的内容 / 链接（children 已继续解析）。 */
private sealed interface InlineToken {
    data class Plain(val text: String) : InlineToken
    data class Styled(val kind: InlineKind, val children: List<InlineToken>) : InlineToken
    data class Link(val url: String, val children: List<InlineToken>) : InlineToken
}

/** 反斜杠可转义为字面量的行内语法字符。 */
private const val INLINE_ESCAPABLE = "*~`[]\\"

/** 50 轮：单元格行内解析长度护栏——超过则跳过 tokenizeInline（防 O(n²) 组合期 jank），整格按纯字面量显示。 */
private const val MAX_INLINE_PARSE_CHARS = 20_000

/** 行内 Markdown 扫描解析（单趟逐字符，标记内容递归展开实现嵌套）。 */
private fun tokenizeInline(text: String, allowLinks: Boolean = true): List<InlineToken> {
    val tokens = mutableListOf<InlineToken>()
    val plain = StringBuilder()

    fun flushPlain() {
        if (plain.isNotEmpty()) {
            tokens += InlineToken.Plain(plain.toString())
            plain.clear()
        }
    }

    var i = 0
    while (i < text.length) {
        val c = text[i]
        // 转义：\ + 语法字符 → 字面量
        if (c == '\\' && i + 1 < text.length && text[i + 1] in INLINE_ESCAPABLE) {
            plain.append(text[i + 1])
            i += 2
            continue
        }
        // 行内代码：成对反引号，内容原样（不再解析其他语法）
        if (c == '`') {
            val end = text.indexOf('`', i + 1)
            if (end > i + 1) {
                flushPlain()
                tokens += InlineToken.Styled(
                    InlineKind.CODE,
                    listOf(InlineToken.Plain(text.substring(i + 1, end))),
                )
                i = end + 1
                continue
            }
        }
        // 链接 [text](url)：优先于加粗/斜体等（旧口径仅解析 **，链接是本次扩展重点）
        if (c == '[' && allowLinks) {
            val link = matchLink(text, i)
            if (link != null) {
                flushPlain()
                tokens += link.first
                i = link.second
                continue
            }
        }
        // 加粗 **（必须先于单星斜体尝试）
        if (c == '*' && i + 1 < text.length && text[i + 1] == '*') {
            val content = matchDelimited(text, i, "**")
            if (content != null) {
                flushPlain()
                tokens += InlineToken.Styled(InlineKind.BOLD, tokenizeInline(content, allowLinks))
                i += 4 + content.length
                continue
            }
        }
        // 删除线 ~~
        if (c == '~' && i + 1 < text.length && text[i + 1] == '~') {
            val content = matchDelimited(text, i, "~~")
            if (content != null) {
                flushPlain()
                tokens += InlineToken.Styled(InlineKind.STRIKE, tokenizeInline(content, allowLinks))
                i += 4 + content.length
                continue
            }
        }
        // 斜体 *（单个星号）
        if (c == '*') {
            val content = matchDelimited(text, i, "*")
            if (content != null) {
                flushPlain()
                tokens += InlineToken.Styled(InlineKind.ITALIC, tokenizeInline(content, allowLinks))
                i += 2 + content.length
                continue
            }
        }
        plain.append(c)
        i += 1
    }
    flushPlain()
    return tokens
}

/**
 * 成对标记匹配：返回内容子串（不含标记）。
 * 内容为空、开/合标记内侧紧贴空格视为不匹配；`***x***` 三连星时紧贴 opening 的 * 不吞进内容。
 * 全部候选失败 → null（未闭合原样保留口径）。
 */
private fun matchDelimited(text: String, open: Int, marker: String): String? {
    val m = marker.length
    var close = text.indexOf(marker, open + m)
    while (close != -1) {
        val content = text.substring(open + m, close)
        val ok = content.isNotEmpty() &&
            content.first() != ' ' &&
            content.last() != ' ' &&
            !(marker == "**" && content.first() == '*')
        if (ok) return content
        close = text.indexOf(marker, close + m)
    }
    return null
}

/**
 * `[text](url)` 匹配：文本非空、url 非空且不含空白；不满足 → null（`[` 字面量保留）。
 * 返回 token 与消费结束下标（`)` 之后）。
 */
private fun matchLink(text: String, open: Int): Pair<InlineToken.Link, Int>? {
    val closeBracket = text.indexOf(']', open + 1)
    if (closeBracket < 0 || closeBracket == open + 1) return null
    if (closeBracket + 1 >= text.length || text[closeBracket + 1] != '(') return null
    val closeParen = text.indexOf(')', closeBracket + 2)
    if (closeParen < 0) return null
    val url = text.substring(closeBracket + 2, closeParen)
    if (url.isEmpty() || url.any { it.isWhitespace() }) return null
    val label = text.substring(open + 1, closeBracket)
    return InlineToken.Link(url, tokenizeInline(label, allowLinks = false)) to closeParen + 1
}

/** token 树的可见纯文本（标记剥除、链接取文本，保留 \n），供列宽测量使用。 */
private fun cellPlainText(tokens: List<InlineToken>): String = buildString {
    fun walk(list: List<InlineToken>) {
        for (t in list) {
            when (t) {
                is InlineToken.Plain -> append(t.text)
                is InlineToken.Styled -> walk(t.children)
                is InlineToken.Link -> walk(t.children)
            }
        }
    }
    walk(tokens)
}

private fun InlineKind.spanStyle(codeStyle: SpanStyle): SpanStyle = when (this) {
    InlineKind.BOLD -> SpanStyle(fontWeight = FontWeight.Bold)
    InlineKind.ITALIC -> SpanStyle(fontStyle = FontStyle.Italic)
    InlineKind.CODE -> codeStyle
    InlineKind.STRIKE -> SpanStyle(textDecoration = TextDecoration.LineThrough)
}

/**
 * token 树 → AnnotatedString。链接用 pushLink(LinkAnnotation.Url) 承载样式与点击：
 * BOM 2024.12.01（Compose UI 1.7.6 ≥ 1.7）下 Text 内建链接手势，点击自动经
 * LocalUriHandler.openUri 打开，无需 pointerInput 兜底（叠加会双开浏览器）。
 */
private fun AnnotatedString.Builder.renderInline(
    tokens: List<InlineToken>,
    linkStyles: TextLinkStyles,
    codeStyle: SpanStyle,
) {
    for (token in tokens) {
        when (token) {
            is InlineToken.Plain -> append(token.text)
            is InlineToken.Styled -> {
                pushStyle(token.kind.spanStyle(codeStyle))
                renderInline(token.children, linkStyles, codeStyle)
                pop()
            }
            is InlineToken.Link -> {
                pushLink(LinkAnnotation.Url(token.url, linkStyles))
                renderInline(token.children, linkStyles, codeStyle)
                pop()
            }
        }
    }
}

/** 表格单元格文本：行内 Markdown 渲染；链接点击由 Text 内建处理（见 renderInline 注）。 */
@Composable
private fun CellText(
    tokens: List<InlineToken>,
    modifier: Modifier = Modifier,
    style: TextStyle,
) {
    // 行内代码：背景色做不进 SpanStyle，降级为等宽 + 主色调文字
    val codeStyle = SpanStyle(
        fontFamily = FontFamily.Monospace,
        color = MaterialTheme.colorScheme.primary,
    )
    val linkStyles = TextLinkStyles(
        style = SpanStyle(
            color = MaterialTheme.colorScheme.primary,
            textDecoration = TextDecoration.Underline,
        ),
    )
    Text(
        text = remember(tokens, codeStyle, linkStyles) {
            buildAnnotatedString { renderInline(tokens, linkStyles, codeStyle) }
        },
        style = style,
        color = MaterialTheme.colorScheme.onSurface,
        modifier = modifier,
    )
}
