package com.switchboard.gboard

import com.switchboard.gboard.hook.emoji.EmojiIndex
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 短码搜索排序（移植自 gboard-emoji-shortcodes 的 EmojiIndex）。
 * 只测纯逻辑：完全同名 → 前缀 → 词内前缀 → 多词按序 → 多词乱序 → 子串。
 */
class EmojiIndexTest {

    private val index = EmojiIndex(
        listOf(
            EmojiIndex.Entry("grinning", "😀", 0),
            EmojiIndex.Entry("smile", "😄", 1),
            EmojiIndex.Entry("smiley", "😃", 2),
            EmojiIndex.Entry("heart_eyes", "😍", 3),
            EmojiIndex.Entry("face_with_rolling_eyes", "🙄", 4),
            EmojiIndex.Entry("tada", "🎉", 5),
        )
    )

    @Test
    fun `exact name wins`() {
        assertEquals("tada", index.search("tada", 10).first().name)
        assertEquals("🎉", index.exact("tada")?.emoji)
    }

    @Test
    fun `name prefix beats later matches`() {
        val out = index.search("sm", 10).map { it.name }
        assertEquals(listOf("smile", "smiley"), out)
    }

    @Test
    fun `word prefix inside a compound name matches`() {
        val out = index.search("rolling", 10).map { it.name }
        assertEquals(listOf("face_with_rolling_eyes"), out)
    }

    @Test
    fun `multi word chunks in order match`() {
        // rolleye = roll + eye，中间跳过的词计入 tier 但不影响命中
        val out = index.search("rolleye", 10).map { it.name }
        assertEquals(listOf("face_with_rolling_eyes"), out)
    }

    @Test
    fun `multi word chunks in any order match`() {
        val out = index.search("eyeroll", 10).map { it.name }
        assertEquals(listOf("face_with_rolling_eyes"), out)
    }

    @Test
    fun `no match returns empty`() {
        assertTrue(index.search("zzzz", 10).isEmpty())
    }

    @Test
    fun `chunk matcher needs two chunks and rejects single words`() {
        val words = arrayOf("face", "with", "rolling", "eyes")
        assertTrue(EmojiIndex.chunkMatch("rolleye", words) < 1000)
        // 单块不算多词命中（单字命中走前缀 tier）
        assertEquals(Int.MAX_VALUE, EmojiIndex.chunkMatch("roll", words))
    }

    @Test
    fun `any order matcher requires two chunks`() {
        val words = arrayOf("face", "with", "rolling", "eyes")
        assertTrue(EmojiIndex.anyOrderMatch("eyeroll", 0, words, 0L, 0))
        assertTrue(!EmojiIndex.anyOrderMatch("eye", 0, words, 0L, 0))
    }
}
