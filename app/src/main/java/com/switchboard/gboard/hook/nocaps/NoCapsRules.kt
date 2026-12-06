/*
 * Case rules extracted from lewisdoesstuff/gboard-nocaps (Hook.java), MIT.
 * SPDX-License-Identifier: MIT
 * Copyright (c) 2026 lew
 */
package com.switchboard.gboard.hook.nocaps

import java.util.Locale

/**
 * 纯规则层：判断 Gboard 送来的一段文本要不要去掉它自己加的大写。
 * 与 hook/Android API 无关，便于 JVM 单测。
 */
internal object NoCapsRules {

    /** 拆成交替的空白 / 非空白片段 */
    fun tokens(text: CharSequence): List<String> {
        val out = ArrayList<String>()
        val sb = StringBuilder()
        var inSpace = false
        var started = false
        for (ch in text) {
            val space = ch.isWhitespace()
            if (!started) {
                started = true
                inSpace = space
            }
            if (space != inSpace) {
                out.add(sb.toString())
                sb.setLength(0)
                inSpace = space
            }
            sb.append(ch)
        }
        if (sb.isNotEmpty()) out.add(sb.toString())
        return out
    }

    fun words(text: CharSequence): List<String> =
        tokens(text).filter { it.isNotEmpty() && !it[0].isWhitespace() }

    fun countWords(tokens: List<String>): Int =
        tokens.count { it.isNotEmpty() && !it[0].isWhitespace() }

    /** 单个词，后面可跟空白（候选词就是这么送的） */
    fun isSingleWord(text: CharSequence): Boolean = words(text).size == 1

    fun hasUpperCase(text: CharSequence): Boolean {
        for (ch in text) if (ch.isUpperCase()) return true
        return false
    }

    fun lower(text: CharSequence): String = text.toString().lowercase(Locale.getDefault())

    /**
     * Gboard 用 [replacement] 替换编辑器里原有的 [typed]（读不到原文时传用户已输入的词）：
     * 把"原文没有大写"的词去掉大写；[shifted] 表示用户刚按过 Shift，此时一律不动。
     *
     * 词数对不上时不敢猜，原样返回。
     */
    fun rewrite(typed: CharSequence?, replacement: CharSequence, shifted: Boolean): String {
        if (shifted || !hasUpperCase(replacement)) return replacement.toString()
        if (typed == null || typed.isEmpty() || !hasUpperCase(typed)) return lower(replacement)

        // 有部分大写是用户打的：保留这些词，其余降为小写。只有词数一一对应时才敢改。
        val from = words(typed)
        val to = tokens(replacement)
        if (from.size != countWords(to)) return replacement.toString()
        val sb = StringBuilder()
        var w = 0
        for (token in to) {
            if (token[0].isWhitespace()) {
                sb.append(token)
            } else {
                sb.append(if (hasUpperCase(from[w++])) token else lower(token))
            }
        }
        return sb.toString()
    }

    /**
     * Gboard 自己插入一个词（点选候选、补全当前词）：多词文本（粘贴、语音）不动，
     * 用户打过大写或按过 Shift 时也不动。
     */
    fun lowerPrediction(
        text: CharSequence,
        userTypedCaps: Boolean,
        shifted: Boolean,
    ): String {
        if (shifted || userTypedCaps || !isSingleWord(text) || !hasUpperCase(text)) return text.toString()
        return lower(text)
    }
}
