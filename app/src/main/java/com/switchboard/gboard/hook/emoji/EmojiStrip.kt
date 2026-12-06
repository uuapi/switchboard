/*
 * Ported from htryban/gboard-emoji-shortcodes (Controller.java).
 * SPDX-License-Identifier: MIT
 * Copyright (c) 2026 Henry Tryban
 */
package com.switchboard.gboard.hook.emoji

import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Rect
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.inputmethodservice.InputMethodService
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.RelativeSizeSpan
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.TextView
import com.switchboard.gboard.util.MLog
import java.util.Locale

/**
 * 每个输入法实例一份状态：盯着光标前的文本，驱动候选条。
 *
 * 文本形如 `:name` 或 `:name:`，且必须在文本开头或空白/左括号之后。
 */
internal class EmojiStrip(private val ims: InputMethodService) {

    private val main = Handler(Looper.getMainLooper())
    private val checkRunnable = Runnable { check() }

    private var popup: PopupWindow? = null
    private var row: LinearLayout? = null
    private var scroller: HorizontalScrollView? = null

    /** 键盘在 IME 窗口坐标里的范围，来自 onComputeInsets */
    private val kb = Rect()
    private val lastLogged = Rect()

    private var shownQuery: String? = null

    /** 候选条显示时，回车会选第一个；由 InputConnection 的 hook 读取 */
    @Volatile
    private var enterPick: EmojiIndex.Entry? = null

    private var dark = false

    fun onStartInputView() {
        try {
            val dp: Context = ims.createDeviceProtectedStorageContext()
            EmojiIndex.get().setUsagePrefs(
                dp.getSharedPreferences("emoji_shortcodes_usage", Context.MODE_PRIVATE)
            )
        } catch (t: Throwable) {
            MLog.w(GROUP, "usage prefs failed", t)
        }
        EmojiShortcodesHook.hookInputConnection(ims.currentInputConnection)
        scheduleCheck()
    }

    /**
     * 键盘正在发回车（换行 / 按键 / 编辑动作）。候选条显示时吞掉它，改为插入第一个候选。
     * 可能在非主线程、且正处于 Gboard 自己的按键处理中，所以编辑动作 post 到之后执行。
     */
    fun onEnter(via: String): Boolean {
        val e = enterPick ?: return false
        enterPick = null
        main.post {
            hide()
            val ic = ims.currentInputConnection
            if (ic != null && commit(ic, e, true)) {
                MLog.d(GROUP, "enter ($via) -> :${e.name}:")
            }
        }
        return true
    }

    fun onSelectionChanged(selStart: Int, selEnd: Int) {
        if (selStart != selEnd) {
            hide()
            return
        }
        scheduleCheck()
    }

    fun onInsets(insets: InputMethodService.Insets) {
        // 停靠：键盘占满宽度，从 contentTopInsets 往下；浮动/单手：Gboard 用可触区报键盘矩形
        val r = Rect()
        val anchor = anchor()
        val w = anchor?.width ?: 0
        val h = anchor?.height ?: 0
        val region = insets.touchableRegion
        if (insets.touchableInsets == InputMethodService.Insets.TOUCHABLE_INSETS_REGION &&
            region != null && !region.isEmpty
        ) {
            r.set(region.bounds)
        } else {
            r.set(0, maxOf(0, insets.contentTopInsets), w, h)
        }
        if (r != kb) {
            kb.set(r)
            if (r != lastLogged) {
                lastLogged.set(r)
                MLog.d(GROUP, "insets -> keyboard $r (window ${w}x$h)")
            }
            if (popup?.isShowing == true) place()
        }
    }

    /** 等 Gboard 处理完当前事件再跑，突发事件合并 */
    private fun scheduleCheck() {
        main.removeCallbacks(checkRunnable)
        main.post(checkRunnable)
    }

    private fun check() {
        val ic = ims.currentInputConnection
        val ei = ims.currentInputEditorInfo
        if (ic == null || !eligible(ei)) {
            hide()
            return
        }
        val before = ic.getTextBeforeCursor(48, 0) ?: run {
            hide()
            return
        }
        val m = TOKEN.find(before.toString().lowercase(Locale.ROOT)) ?: run {
            hide()
            return
        }
        val name = m.groupValues[2]
        val idx = EmojiIndex.get()
        if (m.groupValues[3].isNotEmpty()) {
            // 闭合的 ":name:"：是真短码就立即替换
            val e = idx.exact(name)
            hide()
            if (e != null) commit(ic, e, false)
            return
        }
        if (name == shownQuery && popup?.isShowing == true) return
        val results = idx.search(name, MAX_RESULTS)
        if (results.isEmpty()) {
            hide()
            return
        }
        show(name, results)
    }

    private fun eligible(ei: EditorInfo?): Boolean {
        if (ei == null) return false
        val cls = ei.inputType and InputType.TYPE_MASK_CLASS
        if (cls != InputType.TYPE_CLASS_TEXT) return false
        val v = ei.inputType and InputType.TYPE_MASK_VARIATION
        return v != InputType.TYPE_TEXT_VARIATION_PASSWORD &&
            v != InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD &&
            v != InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD
    }

    /**
     * 把光标前的 ":token" 换成 emoji；从候选条选时补一个空格（除非后面已经有空白）。
     * token 是现在重新读的，所以点晚了不会删错字，Gboard 期间做的编辑（如自动纠错）也能被替换。
     */
    private fun commit(ic: InputConnection, e: EmojiIndex.Entry, space: Boolean): Boolean {
        var done = false
        ic.beginBatchEdit()
        try {
            ic.finishComposingText()
            val before = ic.getTextBeforeCursor(48, 0)
            val m = before?.let { TOKEN.find(it.toString().lowercase(Locale.ROOT)) }
            if (m != null) {
                var text = e.emoji
                if (space) {
                    val after = ic.getTextAfterCursor(1, 0)
                    if (after == null || after.isEmpty() || !after[0].isWhitespace()) text += " "
                }
                ic.deleteSurroundingText(m.groupValues[1].length, 0)
                ic.commitText(text, 1)
                EmojiIndex.get().recordUse(e)
                done = true
            }
        } finally {
            ic.endBatchEdit()
        }
        return done
    }

    // ---- UI ----

    private fun show(query: String, results: List<EmojiIndex.Entry>) {
        val anchor = anchor() ?: return
        if (anchor.windowToken == null) return
        val nowDark = (ims.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        if (popup == null || nowDark != dark) {
            dark = nowDark
            popup?.dismiss()
            build()
        }
        val r = row ?: return
        r.removeAllViews()
        for (e in results) r.addView(chip(e))
        scroller?.scrollTo(0, 0)
        shownQuery = query
        enterPick = results[0]
        val p = popup ?: return
        if (p.isShowing) {
            place()
        } else {
            val pos = position(anchor)
            p.width = pos[2]
            p.showAtLocation(anchor, Gravity.TOP or Gravity.START, pos[0], pos[1])
        }
    }

    private fun place() {
        val anchor = anchor() ?: return
        val p = popup ?: return
        val pos = position(anchor)
        p.update(pos[0], pos[1], pos[2], p.height)
    }

    /** 候选条位置：贴在键盘上方；没空间就放键盘下方 */
    private fun position(anchor: View): IntArray {
        val loc = IntArray(2)
        anchor.getLocationOnScreen(loc)
        val r = if (kb.isEmpty) Rect(0, 0, anchor.width, anchor.height) else kb
        val strip = dp(STRIP_DP)
        var y = loc[1] + r.top - strip
        if (y < loc[1]) y = loc[1] + r.bottom
        return intArrayOf(loc[0] + r.left, y, r.width())
    }

    fun hide() {
        main.removeCallbacks(checkRunnable)
        shownQuery = null
        enterPick = null
        if (popup?.isShowing == true) {
            runCatching { popup?.dismiss() }
        }
    }

    private fun anchor(): View? = try {
        ims.window?.window?.decorView
    } catch (t: Throwable) {
        null
    }

    private fun build() {
        val c: Context = ims
        val r = LinearLayout(c).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(6), 0, dp(6), 0)
        }
        val s = HorizontalScrollView(c).apply {
            isHorizontalScrollBarEnabled = false
            setBackgroundColor(color(if (dark) android.R.color.system_neutral1_900 else android.R.color.system_neutral1_50))
            addView(r, ViewGroup.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT))
        }
        val p = PopupWindow(s, ViewGroup.LayoutParams.MATCH_PARENT, dp(STRIP_DP), false).apply {
            isTouchable = true
            isOutsideTouchable = false
            isClippingEnabled = false
            inputMethodMode = PopupWindow.INPUT_METHOD_NOT_NEEDED
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            animationStyle = 0
        }
        row = r
        scroller = s
        popup = p
    }

    private fun chip(e: EmojiIndex.Entry): View {
        val sb = SpannableStringBuilder()
        sb.append(e.emoji)
        sb.setSpan(RelativeSizeSpan(1.6f), 0, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        sb.append("  :").append(e.name).append(':')
        val t = TextView(ims).apply {
            text = sb
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            isSingleLine = true
            gravity = Gravity.CENTER_VERTICAL
            setTextColor(color(if (dark) android.R.color.system_neutral1_100 else android.R.color.system_neutral1_900))
            setPadding(dp(12), 0, dp(12), 0)
            background = GradientDrawable().apply {
                cornerRadius = dp(18).toFloat()
                setColor(color(if (dark) android.R.color.system_neutral2_800 else android.R.color.system_neutral1_10))
            }
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(36)).apply {
                setMargins(dp(3), 0, dp(3), 0)
            }
            setOnClickListener {
                val ic = ims.currentInputConnection
                hide()
                if (ic != null) commit(ic, e, true)
            }
        }
        return t
    }

    private fun color(res: Int): Int = ims.getColor(res)

    private fun dp(v: Int): Int = Math.round(v * ims.resources.displayMetrics.density)

    companion object {
        private const val GROUP = "Emoji"
        private const val MAX_RESULTS = 24
        private const val STRIP_DP = 46

        /** 光标前的 `:name` 或 `:name:`，且位于文本开头或空白/左括号之后 */
        private val TOKEN = Regex("(?:^|[\\s(\\[{\"'])(:([a-z0-9_+\\-]{2,40})(:?))\$")
    }
}
