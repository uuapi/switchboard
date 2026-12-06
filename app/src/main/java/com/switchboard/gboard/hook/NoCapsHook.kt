/*
 * Ported from lewisdoesstuff/gboard-nocaps (Hook.java).
 * SPDX-License-Identifier: MIT
 * Copyright (c) 2026 lew
 */
package com.switchboard.gboard.hook

import android.inputmethodservice.InputMethodService
import android.os.Build
import android.view.KeyEvent
import android.view.inputmethod.CorrectionInfo
import android.view.inputmethod.InputConnection
import com.switchboard.gboard.hook.nocaps.NoCapsRules
import com.switchboard.gboard.util.MLog
import io.github.libxposed.api.XposedModule
import io.github.libxposed.api.XposedInterface
import java.util.concurrent.ConcurrentHashMap

/**
 * 禁止 Gboard 自作主张加大写（移植自 lewisdoesstuff/gboard-nocaps，MIT）。
 *
 * Gboard 把按键当作单字符 `commitText` 送出；当它改写已输入文本（自动纠错、点选候选词）时，
 * 会用三种方式之一替换编辑器里的一段：
 *  - `replaceText(start, end, text)`
 *  - `deleteSurroundingText(n, 0)` 后跟 `commitText(text)`
 *  - `setComposingRegion(start, end)` 后跟 `commitText(text)`
 * 后两种可能跨多个词（`i think` → `I think `）。本模块先回读原文，只把"原文没有大写"的词降为小写；
 * 用户自己按 Shift 打的大写永远不动（Shift 由 `sendKeyEvent` 观测）。
 *
 * 只用框架类（`InputMethodService` / `InputConnection` / `SurroundingText`），不依赖 Gboard 混淆名。
 * `InputConnection.getSurroundingText` 需要 Android 12+，低版本自动不安装。
 */
object NoCapsHook {
    const val GROUP = "NoCaps"

    private val hooked = ConcurrentHashMap.newKeySet<String>()

    // 所有 InputConnection 调用都在 Gboard 的单条 IC 线程上，普通字段即可。
    private val currentWord = StringBuilder()
    private var shiftPending = false

    /** 本次 batch 里被 deleteSurroundingText 删掉的文本，下一次 commit 会用它替换 */
    private var deleted: String? = null

    /** setComposingRegion 设下的区间，下一次 commit 会用它替换 */
    private var composingStart = -1
    private var composingEnd = -1

    /** 上一次改写前后的文本，供随后的 commitCorrection 复用 */
    private var rewrittenFrom: String? = null
    private var rewrittenTo: String? = null

    /** commitText 重载互相调用的嵌套深度 */
    private var commitDepth = 0

    /** batchEdit 嵌套深度 */
    private var batchDepth = 0

    fun install(module: XposedModule, cl: ClassLoader) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            MLog.w(GROUP, "needs Android 12+ (InputConnection#getSurroundingText), skipped")
            return
        }
        val m = runCatching {
            InputMethodService::class.java.getDeclaredMethod("getCurrentInputConnection")
        }.getOrNull() ?: run {
            MLog.w(GROUP, "getCurrentInputConnection not found")
            return
        }
        module.hook(m).intercept { chain ->
            val result = chain.proceed()
            (result as? InputConnection)?.let { hookConnection(module, it.javaClass) }
            result
        }
        MLog.i(GROUP, "installed")
    }

    private fun hookConnection(module: XposedModule, cls: Class<*>) {
        var c: Class<*>? = cls
        while (c != null && c != Any::class.java) {
            if (hooked.add(c.name)) {
                for (m in c.declaredMethods) {
                    val handler = handlerFor(m.name, m.parameterTypes) ?: continue
                    runCatching {
                        m.isAccessible = true
                        module.hook(m).setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                            .intercept(handler)
                    }.onFailure { MLog.w(GROUP, "hook ${c.name}#${m.name} failed: ${it.message}") }
                }
                MLog.d(GROUP, "hooked ${c.name}")
            }
            c = c.superclass
        }
    }

    private fun handlerFor(
        name: String,
        params: Array<Class<*>>,
    ): ((XposedInterface.Chain) -> Any?)? = when (name) {
        "commitText" -> if (params.isNotEmpty() && CharSequence::class.java.isAssignableFrom(params[0])) {
            { chain -> onCommitText(chain) }
        } else null

        "replaceText" -> if (params.size >= 3 && CharSequence::class.java.isAssignableFrom(params[2])) {
            { chain -> onReplaceText(chain) }
        } else null

        "deleteSurroundingText" -> if (params.size >= 2) {
            { chain -> onDeleteSurroundingText(chain) }
        } else null

        "setComposingRegion" -> if (params.size >= 2) {
            { chain -> onSetComposingRegion(chain) }
        } else null

        "setComposingText", "finishComposingText" -> { chain -> onComposingEnded(chain) }
        "beginBatchEdit" -> { chain -> onBatchEdit(chain, +1) }
        "endBatchEdit" -> { chain -> onBatchEdit(chain, -1) }
        "commitCorrection" -> if (params.isNotEmpty() && params[0] == CorrectionInfo::class.java) {
            { chain -> onCommitCorrection(chain) }
        } else null

        "sendKeyEvent" -> if (params.isNotEmpty() && params[0] == KeyEvent::class.java) {
            { chain -> onSendKeyEvent(chain) }
        } else null

        else -> null
    }

    // ---------- 各个 hook ----------

    private fun onCommitText(chain: XposedInterface.Chain): Any? {
        // commitText(text, pos) 可能转发到 commitText(text, pos, attrs)：只处理最外层。
        // 深度必须成对增减（嵌套调用也要走 finally），否则一次嵌套就会让后续所有 commit 被跳过。
        val nested = commitDepth > 0
        commitDepth++
        try {
            if (nested) return chain.proceed()
            val args = chain.getArgs().toTypedArray()
            val ic = chain.thisObject as? InputConnection
            val text = args.getOrNull(0) as? CharSequence
            if (ic != null && text != null) args[0] = commitText(ic, text)
            return chain.proceedWith(chain.thisObject, args)
        } finally {
            commitDepth--
        }
    }

    private fun onReplaceText(chain: XposedInterface.Chain): Any? {
        val args = chain.getArgs().toTypedArray()
        val ic = chain.thisObject as? InputConnection ?: return chain.proceedWith(chain.thisObject, args)
        val start = args.getOrNull(0) as? Int ?: return chain.proceedWith(chain.thisObject, args)
        val end = args.getOrNull(1) as? Int ?: return chain.proceedWith(chain.thisObject, args)
        val replacement = args.getOrNull(2) as? CharSequence ?: return chain.proceedWith(chain.thisObject, args)
        val original = textInRange(ic, start, end)
        args[2] = rewrite(original, replacement, takeShift())
        clearPending()
        return chain.proceedWith(chain.thisObject, args)
    }

    private fun onDeleteSurroundingText(chain: XposedInterface.Chain): Any? {
        val args = chain.getArgs().toTypedArray()
        val ic = chain.thisObject as? InputConnection
        val before = args.getOrNull(0) as? Int ?: 0
        val after = args.getOrNull(1) as? Int ?: 0
        if (ic != null) {
            val b = if (before > 0) ic.getTextBeforeCursor(before, 0) else ""
            val a = if (after > 0) ic.getTextAfterCursor(after, 0) else ""
            // 只有与 commit 同处一个 batch 的删除才是"替换"；单独的删除是退格
            deleted = if (batchDepth > 0 && b != null && a != null) b.toString() + a else null
        }
        return chain.proceedWith(chain.thisObject, args)
    }

    private fun onSetComposingRegion(chain: XposedInterface.Chain): Any? {
        val args = chain.getArgs().toTypedArray()
        val a = args.getOrNull(0) as? Int
        val b = args.getOrNull(1) as? Int
        if (a != null && b != null) {
            composingStart = minOf(a, b)
            composingEnd = maxOf(a, b)
        }
        return chain.proceedWith(chain.thisObject, args)
    }

    private fun onComposingEnded(chain: XposedInterface.Chain): Any? {
        composingStart = -1
        composingEnd = -1
        return chain.proceed()
    }

    private fun onBatchEdit(chain: XposedInterface.Chain, delta: Int): Any? {
        if (delta > 0) {
            batchDepth++
        } else if (batchDepth > 0 && --batchDepth == 0) {
            deleted = null
        }
        return chain.proceed()
    }

    private fun onCommitCorrection(chain: XposedInterface.Chain): Any? {
        val args = chain.getArgs().toTypedArray()
        val info = args.getOrNull(0) as? CorrectionInfo ?: return chain.proceedWith(chain.thisObject, args)
        val newText = info.newText ?: return chain.proceedWith(chain.thisObject, args)
        val fixed: CharSequence = if (rewrittenFrom != null && rewrittenFrom.contentEquals(newText)) {
            // replaceText 已经走过一遍：跟随它写下的结果
            rewrittenTo ?: newText
        } else {
            // Gboard 现在会先报 correction 再 commit：用与 commit 相同的规则，但不消费 Shift
            val original = pendingOriginal(chain.thisObject as? InputConnection)
            if (original == null) newText else rewrite(original, newText, shiftPending)
        }
        rewrittenFrom = null
        rewrittenTo = null
        if (!fixed.toString().contentEquals(newText)) {
            args[0] = CorrectionInfo(info.offset, info.oldText, fixed)
        }
        return chain.proceedWith(chain.thisObject, args)
    }

    private fun onSendKeyEvent(chain: XposedInterface.Chain): Any? {
        val event = chain.getArg(0) as? KeyEvent
        if (event != null && event.action == KeyEvent.ACTION_DOWN) {
            when (event.keyCode) {
                KeyEvent.KEYCODE_SHIFT_LEFT, KeyEvent.KEYCODE_SHIFT_RIGHT -> shiftPending = true
                KeyEvent.KEYCODE_DEL -> if (currentWord.isNotEmpty()) {
                    currentWord.setLength(currentWord.length - 1)
                }
            }
        }
        return chain.proceed()
    }

    // ---------- 核心规则 ----------

    private fun commitText(ic: InputConnection, text: CharSequence): CharSequence {
        // 单字符 = 按键：只记录，绝不改写
        if (text.length == 1) {
            clearPending()
            shiftPending = false
            val ch = text[0]
            if (ch.isWhitespace()) currentWord.setLength(0) else currentWord.append(ch)
            return text
        }

        val original = pendingOriginal(ic)
        clearPending()
        val shifted = takeShift()
        if (original != null) {
            // 在替换编辑器里已有的文本：纠错或候选词上屏
            return rewrite(original, text, shifted)
        }

        // 其余是 Gboard 替我们插入一个词（点选候选、补全当前词）。多词文本（粘贴、语音）不动。
        val userTypedCaps = NoCapsRules.hasUpperCase(currentWord)
        currentWord.setLength(0)
        return NoCapsRules.lowerPrediction(text, userTypedCaps, shifted)
    }

    /**
     * Gboard 用 [replacement] 替换 [original]：把"原文没有大写"的词去掉大写。
     * 读不到原文时回退到我们观察到的用户输入。
     */
    private fun rewrite(original: CharSequence?, replacement: CharSequence, shifted: Boolean): CharSequence {
        val typed = original ?: currentWord.toString()
        currentWord.setLength(0)
        val result = NoCapsRules.rewrite(typed, replacement, shifted)
        if (result.contentEquals(replacement)) return replacement
        rewrittenFrom = replacement.toString()
        rewrittenTo = result
        MLog.d(GROUP, "correction \"$typed\" -> \"$replacement\" rewritten to \"$result\"")
        return result
    }

    /** 下一次 commitText 将要替换掉的编辑器文本；不替换任何文本时返回 null */
    private fun pendingOriginal(ic: InputConnection?): CharSequence? {
        deleted?.let { return it }
        if (composingStart >= 0 && ic != null) return textInRange(ic, composingStart, composingEnd)
        return null
    }

    private fun clearPending() {
        deleted = null
        composingStart = -1
        composingEnd = -1
    }

    private fun takeShift(): Boolean {
        val shifted = shiftPending
        shiftPending = false
        return shifted
    }

    /** 按绝对偏移读取编辑器文本；取不到返回 null */
    private fun textInRange(ic: InputConnection, start: Int, end: Int): CharSequence? {
        if (start < 0 || end < start) return null
        val len = end - start
        return runCatching {
            val st = ic.getSurroundingText(len + 64, len + 64, 0) ?: return null
            val off = st.offset
            if (off < 0) return null
            val text = st.text ?: return null
            val from = start - off
            val to = end - off
            if (from < 0 || to > text.length) return null
            text.subSequence(from, to)
        }.getOrNull()
    }
}
