package com.bamboomosaic.llmchat.core.localllm

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 62 轮：<think> 流式标签分流器单测（标签跨 token 切断的各种形态）。 */
class ThinkTagSplitterTest {

    private fun feedAll(splitter: ThinkTagSplitter, pieces: List<String>): Pair<String, String> {
        val text = StringBuilder()
        val reasoning = StringBuilder()
        pieces.forEach { piece ->
            splitter.feed(piece).forEach { part ->
                when (part) {
                    is ThinkTagSplitter.SplitPart.Text -> text.append(part.text)
                    is ThinkTagSplitter.SplitPart.Reasoning -> reasoning.append(part.text)
                }
            }
        }
        splitter.flush().forEach { part ->
            when (part) {
                is ThinkTagSplitter.SplitPart.Text -> text.append(part.text)
                is ThinkTagSplitter.SplitPart.Reasoning -> reasoning.append(part.text)
            }
        }
        return text.toString() to reasoning.toString()
    }

    @Test
    fun `closed think block routes to reasoning`() {
        val sp = ThinkTagSplitter("<think>", "</think>")
        val (text, reasoning) = feedAll(sp, listOf("<think>let me think", " carefully</think>", "Answer: 42"))
        assertEquals("let me think carefully", reasoning)
        assertEquals("Answer: 42", text)
    }

    @Test
    fun `tag split across tokens`() {
        val sp = ThinkTagSplitter("<think>", "</think>")
        val (text, reasoning) = feedAll(sp, listOf("<th", "ink>deep ", "thou", "ght</thi", "nk>ok"))
        assertEquals("deep thought", reasoning)
        assertEquals("ok", text)
    }

    @Test
    fun `unclosed think flushes as reasoning`() {
        val sp = ThinkTagSplitter("<think>", "</think>")
        val (text, reasoning) = feedAll(sp, listOf("<think>", "never closed"))
        assertEquals("", text)
        assertEquals("never closed", reasoning)
    }

    @Test
    fun `plain text without tags passthrough`() {
        val sp = ThinkTagSplitter("<think>", "</think>")
        val (text, reasoning) = feedAll(sp, listOf("你好", "，世界", "！"))
        assertEquals("你好，世界！", text)
        assertEquals("", reasoning)
    }

    @Test
    fun `text looking like partial tag prefix preserved`() {
        val sp = ThinkTagSplitter("<think>", "</think>")
        // 正文里出现 "<think" 字面量但从未闭合 —— flush 后按正文原样保留
        val (text, reasoning) = feedAll(sp, listOf("partial <thi", "nk not a tag"))
        assertEquals("partial <think not a tag", text)
        assertEquals("", reasoning)
    }

    @Test
    fun `disabled splitter passes everything as text`() {
        val sp = ThinkTagSplitter(null, null)
        val (text, reasoning) = feedAll(sp, listOf("<think>a</think>b"))
        assertEquals("<think>a</think>b", text)
        assertEquals("", reasoning)
    }

    @Test
    fun `multiple think blocks`() {
        val sp = ThinkTagSplitter("<think>", "</think>")
        val (text, reasoning) = feedAll(
            sp,
            listOf("<think>one</think>A", "<think>two</think>B"),
        )
        assertEquals("one" + "two", reasoning)
        assertEquals("AB", text)
    }

    @Test
    fun `empty tag pair disables`() {
        val sp = ThinkTagSplitter("", "</think>")
        val (text, _) = feedAll(sp, listOf("x", "y"))
        assertEquals("xy", text)
    }

    @Test
    fun `reasoning before first text never reordered`() {
        val sp = ThinkTagSplitter("<think>", "</think>")
        val parts = mutableListOf<ThinkTagSplitter.SplitPart>()
        listOf("<think>r</think>t").forEach { parts += sp.feed(it) }
        parts += sp.flush()
        assertTrue(parts.first() is ThinkTagSplitter.SplitPart.Reasoning)
        assertTrue(parts.last() is ThinkTagSplitter.SplitPart.Text)
    }

    // ==================== 64 轮：模板预填开始标签（startInside 模式，MiniCPM5 等） ====================

    @Test
    fun `startInside mode folds reasoning until end tag`() {
        // MiniCPM5 形态：prompt 尾部预填 <think> + 换行，模型输出只有思考正文 + </think> + 答案
        val sp = ThinkTagSplitter(startTag = "", endTag = "</think>", startInside = true)
        val (text, reasoning) = feedAll(
            sp,
            listOf("首先分析问题", "，然后给出结论。</think>", "结论是 42"),
        )
        assertEquals("首先分析问题，然后给出结论。", reasoning)
        assertEquals("结论是 42", text)
    }

    @Test
    fun `startInside mode unclosed flushes as reasoning`() {
        val sp = ThinkTagSplitter(startTag = "", endTag = "</think>", startInside = true)
        val (text, reasoning) = feedAll(sp, listOf("整段思考", "没有闭合"))
        assertEquals("", text)
        assertEquals("整段思考没有闭合", reasoning)
    }

    @Test
    fun `end tag only without startInside stays disabled`() {
        // 64 轮回归锚点：无开始标签且未声明预填 = 维持关闭（不误伤旧调用方）
        val sp = ThinkTagSplitter(startTag = "", endTag = "</think>")
        val (text, reasoning) = feedAll(sp, listOf("plain </think> text"))
        assertEquals("plain </think> text", text)
        assertEquals("", reasoning)
    }
}