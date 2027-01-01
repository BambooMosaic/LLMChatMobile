package com.bamboomosaic.llmchat.core.localllm

import com.bamboomosaic.llmchat.core.domain.ChatMessage
import com.bamboomosaic.llmchat.core.domain.MessageRole
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 62 轮：本地上下文历史裁剪单测（预算内保留 system + 最近对话，超预算从最旧丢弃）。 */
class LocalContextTrimTest {

    private fun user(t: String) = ChatMessage(MessageRole.USER, t)
    private fun assistant(t: String) = ChatMessage(MessageRole.ASSISTANT, t)

    @Test
    fun `short history untouched`() {
        val msgs = listOf(user("hi"), assistant("hello"))
        val out = LocalContextTrim.trim(msgs, budget = 1000)
        assertEquals(msgs, out)
    }

    @Test
    fun `system always kept`() {
        val msgs = listOf(
            ChatMessage(MessageRole.SYSTEM, "sys prompt"),
            user("a"),
            assistant("b"),
            user("c"),
        )
        val out = LocalContextTrim.trim(msgs, budget = 8)
        assertTrue(out.first().role == MessageRole.SYSTEM)
        assertEquals("sys prompt", out.first().content)
    }

    @Test
    fun `oldest messages dropped first`() {
        val msgs = listOf(
            user("old1 old1 old1 old1"),          // 10 tokens (20 chars / 2)
            assistant("old2 old2 old2 old2"),     // 10
            user("new1 new1"),                    // 4
            assistant("new2 new2"),               // 4
        )
        // 预算 12：装不下全部 28，丢到只剩最近 8（可能再丢一条）
        val out = LocalContextTrim.trim(msgs, budget = 12)
        assertTrue(out.none { it.content.startsWith("old1") })
        assertTrue(out.last().content == "new2 new2")
        // 至少保留最新一条
        assertTrue(out.any { it.content == "new1 new1" || it.content == "new2 new2" })
    }

    @Test
    fun `extreme small budget keeps latest message`() {
        val msgs = listOf(user("12345678"), assistant("87654321"))
        val out = LocalContextTrim.trim(msgs, budget = 2)
        assertTrue(out.size >= 1)
        assertEquals("87654321", out.last().content)
    }

    @Test
    fun `system alone over budget still returned`() {
        val msgs = listOf(
            ChatMessage(MessageRole.SYSTEM, "a very long system prompt that exceeds budget"),
            user("hi"),
        )
        val out = LocalContextTrim.trim(msgs, budget = 2)
        assertEquals(1, out.size)
        assertTrue(out.first().role == MessageRole.SYSTEM)
    }

    @Test
    fun `empty messages returns empty`() {
        assertTrue(LocalContextTrim.trim(emptyList(), budget = 100).isEmpty())
    }

    @Test
    fun `nonpositive budget returns input unchanged for engine-side error path`() {
        val msgs = listOf(user("hi"))
        assertEquals(msgs, LocalContextTrim.trim(msgs, budget = 0))
    }

    @Test
    fun `fixedCost shrinks history budget`() {
        // 63 轮：工具 schema 透传渲染固定成本计入预算——历史被裁得更紧
        val msgs = listOf(
            ChatMessage(MessageRole.SYSTEM, "sys"),
            user("one"),
            user("two"),
            user("three four five six seven eight nine ten eleven twelve"),
        )
        val withoutFixed = LocalContextTrim.trim(msgs, budget = 6)
        val withFixed = LocalContextTrim.trim(msgs, budget = 6, fixedCost = 5)
        assertTrue(withFixed.size <= withoutFixed.size)
        // 极端：固定成本吃满预算 → 只剩 system
        val onlySystem = LocalContextTrim.trim(msgs, budget = 6, fixedCost = 100)
        assertEquals(1, onlySystem.size)
        assertTrue(onlySystem.first().role == MessageRole.SYSTEM)
    }

    @Test
    fun `estimate tokens conservative`() {
        assertTrue(LocalContextTrim.estimateTokens("") >= 1)
        assertEquals(5, LocalContextTrim.estimateTokens("1234567890"))
        // 7 字符 / 2 = 3（保守启发式，纯中文按 2 字符 ≈ 1 token）
        assertEquals(3, LocalContextTrim.estimateTokens("中文内容八个字"))
    }
}
