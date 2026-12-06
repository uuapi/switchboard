/*
 * Ported from htryban/gboard-emoji-shortcodes (EmojiIndex.java).
 * SPDX-License-Identifier: MIT
 * Copyright (c) 2026 Henry Tryban
 */
package com.switchboard.gboard.hook.emoji

import android.content.SharedPreferences
import com.switchboard.gboard.SwitchboardModule
import com.switchboard.gboard.util.MLog
import java.io.BufferedReader
import java.io.InputStreamReader
import java.util.zip.ZipFile

/**
 * 短码表（模块 APK 里的 assets/emoji.tsv）+ 搜索排序 + 使用频次。
 *
 * 排序由好到差：完全同名 → 名字前缀 → 后面某个词的前缀（`_sm` in `heart_eyes_smile`）→
 * 多词前缀块按顺序（`rolleye` = roll+eye in `face_with_rolling_eyes`，跳过的词越少越好）→
 * 任意顺序的多词块（`eyeroll`）→ 任意子串。同分时用得多的优先，再按 emoji-data 的顺序。
 * 同一个 emoji 只出现一次，取它命中的最好名字。
 */
internal class EmojiIndex internal constructor(private val entries: List<Entry>) {

    class Entry(val name: String, val emoji: String, val order: Int) {
        val words: Array<String> = name.split(Regex("[_\\-]+")).toTypedArray()
    }

    private val byName: MutableMap<String, Entry> = HashMap()
    private var usage: SharedPreferences? = null

    init {
        for (e in entries) byName[e.name] = e
    }

    fun setUsagePrefs(prefs: SharedPreferences?) {
        usage = prefs
    }

    fun exact(name: String): Entry? = byName[name]

    fun recordUse(e: Entry) {
        val u = usage ?: return
        try {
            u.edit().putInt(e.emoji, u.getInt(e.emoji, 0) + 1).apply()
        } catch (t: Throwable) {
            MLog.w(GROUP, "recordUse failed", t)
        }
    }

    fun search(q: String, limit: Int): List<Entry> {
        val score = HashMap<String, Int>()
        val best = HashMap<String, Entry>()
        val compact = q.replace(Regex("[_\\-]+"), "")
        for (e in entries) {
            val tier: Int = when {
                e.name == q -> 0
                e.name.startsWith(q) -> 1
                e.name.contains("_$q") || e.name.contains("-$q") -> 2
                else -> {
                    val skips = if (compact.length >= 2 * MIN_CHUNK) chunkMatch(compact, e.words) else NO_MATCH
                    when {
                        skips != NO_MATCH -> 100 + skips          // 多词、按顺序
                        compact.length >= 2 * MIN_CHUNK && anyOrderMatch(compact, 0, e.words, 0L, 0) -> 500
                        q.length >= 3 && e.name.contains(q) -> 1000
                        else -> continue
                    }
                }
            }
            val prev = score[e.emoji]
            if (prev == null || tier < prev) {
                score[e.emoji] = tier
                best[e.emoji] = e
            }
        }
        val out = ArrayList(best.values)
        out.sortWith(
            Comparator { a, b ->
                var c = (score[a.emoji] ?: Int.MAX_VALUE).compareTo(score[b.emoji] ?: Int.MAX_VALUE)
                if (c != 0) return@Comparator c
                c = uses(b).compareTo(uses(a))
                if (c != 0) return@Comparator c
                a.order.compareTo(b.order)
            }
        )
        return if (out.size > limit) out.subList(0, limit) else out
    }

    private fun uses(e: Entry): Int = try {
        usage?.getInt(e.emoji, 0) ?: 0
    } catch (t: Throwable) {
        0
    }

    companion object {
        private const val GROUP = "Emoji"
        private const val MIN_CHUNK = 2
        private const val NO_MATCH = Int.MAX_VALUE

        @Volatile
        private var instance: EmojiIndex? = null

        fun get(): EmojiIndex {
            instance?.let { return it }
            return synchronized(this) {
                instance ?: EmojiIndex(load()).also { instance = it }
            }
        }

        /**
         * q 能否切成若干块（每块 ≥ MIN_CHUNK 字母，短于 2*MIN_CHUNK 时整串一块），
         * 每块都是按顺序的某个词的前缀，可以跳过词？返回最少跳过数，或 NO_MATCH。
         * 要求至少两块；单词命中走 tier 1-2。
         */
        internal fun chunkMatch(q: String, words: Array<String>): Int {
            val n = q.length
            val m = words.size
            if (m < 2) return NO_MATCH
            // best[i][j]：用 words[j..] 消化 q[i..] 的最少跳过数；chunks[i][j]：用掉的块数
            val best = Array(n + 1) { IntArray(m + 1) }
            val chunks = Array(n + 1) { IntArray(m + 1) }
            for (j in 0..m) best[n][j] = 0
            for (i in 0 until n) best[i][m] = NO_MATCH
            for (i in n - 1 downTo 0) {
                for (j in m - 1 downTo 0) {
                    // 跳过第 j 个词（最后一块之后跳过是免费的：那是前缀匹配）
                    var b = if (best[i][j + 1] == NO_MATCH) NO_MATCH else best[i][j + 1] + 1
                    var c = if (b == NO_MATCH) 0 else chunks[i][j + 1]
                    val w = words[j]
                    val maxK = minOf(w.length, n - i)
                    var k = 1
                    while (k <= maxK && q[i + k - 1] == w[k - 1]) {
                        if (!(k < MIN_CHUNK && i + k < n)) {
                            val rest = best[i + k][j + 1]
                            if (rest != NO_MATCH && (rest < b || (rest == b && chunks[i + k][j + 1] + 1 > c))) {
                                b = rest
                                c = chunks[i + k][j + 1] + 1
                            }
                        }
                        k++
                    }
                    best[i][j] = b
                    chunks[i][j] = c
                }
            }
            return if (best[0][0] != NO_MATCH && chunks[0][0] >= 2) best[0][0] else NO_MATCH
        }

        /**
         * 与 chunkMatch 类似，但块可以按任意顺序命中词，每个词最多用一次
         * （`eyeroll` = eye+roll in `face_with_rolling_eyes`）。至少两块。
         */
        internal fun anyOrderMatch(q: String, i: Int, words: Array<String>, used: Long, chunks: Int): Boolean {
            if (i == q.length) return chunks >= 2
            var j = 0
            while (j < words.size && j < 64) {
                if ((used and (1L shl j)) == 0L) {
                    val w = words[j]
                    val maxK = minOf(w.length, q.length - i)
                    var k = 1
                    while (k <= maxK && q[i + k - 1] == w[k - 1]) {
                        if (!(k < MIN_CHUNK && i + k < q.length)) {
                            if (anyOrderMatch(q, i + k, words, used or (1L shl j), chunks + 1)) return true
                        }
                        k++
                    }
                }
                j++
            }
            return false
        }

        private fun load(): List<Entry> {
            val list = ArrayList<Entry>()
            val path = SwitchboardModule.moduleApkPath ?: run {
                MLog.w(GROUP, "no module path; emoji table unavailable")
                return list
            }
            try {
                ZipFile(path).use { zip ->
                    val ze = zip.getEntry("assets/emoji.tsv") ?: run {
                        MLog.w(GROUP, "assets/emoji.tsv missing")
                        return list
                    }
                    BufferedReader(InputStreamReader(zip.getInputStream(ze), Charsets.UTF_8)).use { r ->
                        var line = r.readLine()
                        while (line != null) {
                            val tab = line.indexOf('\t')
                            if (tab > 0) list.add(Entry(line.substring(0, tab), line.substring(tab + 1), list.size))
                            line = r.readLine()
                        }
                    }
                }
            } catch (t: Throwable) {
                MLog.w(GROUP, "loading emoji table from $path failed", t)
            }
            MLog.i(GROUP, "loaded ${list.size} shortcodes")
            return list
        }
    }
}
