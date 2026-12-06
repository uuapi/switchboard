package com.switchboard.gboard

import com.switchboard.gboard.hook.nocaps.NoCapsRules
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 禁止自动大写的纯规则（移植自 gboard-nocaps）。
 * 用例取自上游 README 的行为表：只改 Gboard 自己加的大写，用户打的大写不动。
 */
class NoCapsRulesTest {

    @Test
    fun `prediction capitals are lowered`() {
        // 用户输入 i've，Gboard 候选给 I've → 保持小写
        assertEquals("i've", NoCapsRules.rewrite("i've", "I've", false))
        // 学过的全大写词被自动纠成 BEEN → 保持小写
        assertEquals("been", NoCapsRules.rewrite("been", "BEEN", false))
        assertEquals("i", NoCapsRules.rewrite("i", "I", false))
    }

    @Test
    fun `shift typed capitals survive`() {
        // 按过 Shift：整段不动
        assertEquals("I've", NoCapsRules.rewrite("i've", "I've", true))
        assertEquals("Hello", NoCapsRules.rewrite("hello", "Hello", true))
    }

    @Test
    fun `user typed capitals are kept per word`() {
        // 用户自己打了 World，只把 Gboard 加的 Hello 降下来
        assertEquals("hello World", NoCapsRules.rewrite("hello World", "Hello World", false))
        assertEquals("Hello World", NoCapsRules.rewrite("Hello World", "Hello World", false))
    }

    @Test
    fun `unknown original falls back to lowering`() {
        assertEquals("i", NoCapsRules.rewrite(null, "I", false))
        assertEquals("hello", NoCapsRules.rewrite("", "Hello", false))
    }

    @Test
    fun `no typed capitals means the whole replacement is lowered`() {
        // 原文一个大小写都没有 → 整段降为小写（跨词也一样）
        assertEquals("i think ", NoCapsRules.rewrite("i think", "I think ", false))
    }

    @Test
    fun `word count mismatch leaves replacement alone`() {
        // 原文 2 词、替换 3 词：对不齐就不猜，原样放行
        assertEquals("Hello Big World", NoCapsRules.rewrite("Hello World", "Hello Big World", false))
    }

    @Test
    fun `prediction path only touches single words`() {
        assertEquals("i've", NoCapsRules.lowerPrediction("I've", userTypedCaps = false, shifted = false))
        // 用户打过大写、或按过 Shift → 不动
        assertEquals("I", NoCapsRules.lowerPrediction("I", userTypedCaps = true, shifted = false))
        assertEquals("Hello", NoCapsRules.lowerPrediction("Hello", userTypedCaps = false, shifted = true))
        // 多词（粘贴 / 语音）不动
        assertEquals("Hello world", NoCapsRules.lowerPrediction("Hello world", false, false))
    }

    @Test
    fun `tokenizer keeps whitespace runs`() {
        assertEquals(listOf("a", "  ", "b"), NoCapsRules.tokens("a  b"))
        assertEquals(listOf("Hi", " "), NoCapsRules.tokens("Hi "))
        assertEquals(listOf("Hi"), NoCapsRules.tokens("Hi"))
    }

    @Test
    fun `single word detection`() {
        assertTrue(NoCapsRules.isSingleWord("Hi"))
        assertTrue(NoCapsRules.isSingleWord("Hi "))
        assertFalse(NoCapsRules.isSingleWord("Hi there"))
        assertFalse(NoCapsRules.isSingleWord(""))
    }
}
