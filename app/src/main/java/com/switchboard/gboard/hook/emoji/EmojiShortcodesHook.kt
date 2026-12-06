/*
 * Ported from htryban/gboard-emoji-shortcodes (Hook.java).
 * SPDX-License-Identifier: MIT
 * Copyright (c) 2026 Henry Tryban
 */
package com.switchboard.gboard.hook.emoji

import android.inputmethodservice.InputMethodService
import android.os.Build
import android.view.KeyEvent
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import com.switchboard.gboard.util.MLog
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import java.lang.reflect.Method
import java.util.WeakHashMap

/**
 * Slack 风格 `:emoji:` 短码（移植自 htryban/gboard-emoji-shortcodes，MIT）。
 *
 * 只 hook Gboard 服务类（`com.android.inputmethod.latin.LatinIME`）的**公开**输入法回调，
 * 不碰 Gboard 混淆内部，所以 Gboard 升级一般不会失效：
 *  - `onUpdateSelection` / `onStartInputView` / `onComputeInsets` 驱动候选条
 *  - 键盘的 `InputConnection`（本进程内的 `RemoteInputConnection`）用于吞掉回车
 */
object EmojiShortcodesHook {
    private const val GROUP = "Emoji"
    private const val IME_CLASS = "com.android.inputmethod.latin.LatinIME"

    private val controllers = WeakHashMap<InputMethodService, EmojiStrip>()

    /** 已 hook 过的 InputConnection 方法（按实现类去重） */
    private val hookedIc = HashSet<Method>()

    /** 回车 key-down 被吞了，key-up 也要吞 */
    @Volatile
    private var swallowEnterUp = false

    @Volatile
    private var moduleRef: XposedModule? = null

    fun install(module: XposedModule, cl: ClassLoader) {
        moduleRef = module
        val ime = runCatching { cl.loadClass(IME_CLASS) }.getOrNull() ?: run {
            MLog.w(GROUP, "$IME_CLASS not found; shortcodes disabled")
            return
        }
        val ints: Array<Class<*>> = arrayOf(
            Int::class.javaPrimitiveType!!, Int::class.javaPrimitiveType!!,
            Int::class.javaPrimitiveType!!, Int::class.javaPrimitiveType!!,
            Int::class.javaPrimitiveType!!, Int::class.javaPrimitiveType!!,
        )
        hookAfter(module, ime, "onUpdateSelection", ints) { chain ->
            strip(chain).onSelectionChanged(chain.getArg(2) as Int, chain.getArg(3) as Int)
        }
        hookAfter(module, ime, "onComputeInsets", arrayOf(InputMethodService.Insets::class.java)) { chain ->
            (chain.getArg(0) as? InputMethodService.Insets)?.let { strip(chain).onInsets(it) }
        }
        hookAfter(module, ime, "onStartInputView", arrayOf(EditorInfo::class.java, Boolean::class.javaPrimitiveType!!)) { chain ->
            strip(chain).onStartInputView()
        }
        val hide = { chain: XposedInterface.Chain -> strip(chain).hide() }
        hookBefore(module, ime, "onFinishInputView", arrayOf(Boolean::class.javaPrimitiveType!!), hide)
        hookBefore(module, ime, "onWindowHidden", emptyArray(), hide)
        hookBefore(module, ime, "onDestroy", emptyArray(), hide)
        MLog.i(GROUP, "installed on $IME_CLASS")
    }

    /**
     * Hook 键盘 InputConnection 的类（通常是框架的 `RemoteInputConnection`，仅本进程），
     * 这样无论 Gboard 用哪种方式发回车都能拦到。
     */
    fun hookInputConnection(ic: InputConnection?) {
        val module = moduleRef ?: return
        if (ic == null) return
        val c = ic.javaClass
        hookIc(module, c, "commitText", arrayOf(CharSequence::class.java, Int::class.javaPrimitiveType!!))
        if (Build.VERSION.SDK_INT >= 33) {
            // 用反射取参数类型，避免在低版本上引用 TextAttribute
            runCatching { Class.forName("android.view.inputmethod.TextAttribute") }.getOrNull()?.let { ta ->
                hookIc(
                    module, c, "commitText",
                    arrayOf(CharSequence::class.java, Int::class.javaPrimitiveType!!, ta),
                )
            }
        }
        hookIc(module, c, "sendKeyEvent", arrayOf(KeyEvent::class.java))
        hookIc(module, c, "performEditorAction", arrayOf(Int::class.javaPrimitiveType!!))
    }

    private fun hookIc(module: XposedModule, c: Class<*>, name: String, params: Array<Class<*>>) {
        val m = runCatching { c.getMethod(name, *params) }.getOrNull() ?: return
        // 默认接口方法只会转发到已 hook 的实现上
        if (m.declaringClass.isInterface) return
        synchronized(hookedIc) { if (!hookedIc.add(m)) return }
        module.hook(m).setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE).intercept { chain ->
            try {
                if (isEnter(name, chain)) return@intercept true
            } catch (t: Throwable) {
                MLog.w(GROUP, "enter $name failed", t)
            }
            chain.proceed()
        }
        MLog.d(GROUP, "hooked ${m.declaringClass.name}.$name/${params.size}")
    }

    /** 这次调用是不是一个被候选条接管的回车 */
    private fun isEnter(name: String, c: XposedInterface.Chain): Boolean = when (name) {
        "commitText" -> {
            val text = c.getArg(0)
            text is CharSequence && "\n".contentEquals(text) && enterToStrip("newline")
        }
        "performEditorAction" -> enterToStrip("action ${c.getArg(0)}")
        "sendKeyEvent" -> {
            val ev = c.getArg(0) as? KeyEvent
            val code = ev?.keyCode ?: 0
            if (code != KeyEvent.KEYCODE_ENTER && code != KeyEvent.KEYCODE_NUMPAD_ENTER) {
                false
            } else if (ev!!.action == KeyEvent.ACTION_DOWN) {
                if (ev.repeatCount > 0) {
                    swallowEnterUp
                } else {
                    val took = enterToStrip("key")
                    swallowEnterUp = took
                    took
                }
            } else if (ev.action == KeyEvent.ACTION_UP && swallowEnterUp) {
                swallowEnterUp = false
                true
            } else {
                false
            }
        }
        else -> false
    }

    private fun enterToStrip(via: String): Boolean {
        val all: Array<EmojiStrip> = synchronized(controllers) { controllers.values.toTypedArray() }
        for (ctl in all) if (ctl.onEnter(via)) return true
        return false
    }

    private fun strip(chain: XposedInterface.Chain): EmojiStrip {
        val ims = chain.thisObject as InputMethodService
        synchronized(controllers) {
            controllers[ims]?.let { return it }
            return EmojiStrip(ims).also { controllers[ims] = it }
        }
    }

    /** Hook 最派生的声明，这样 override 里不调 super 也能拦到 */
    private fun hookAfter(
        module: XposedModule,
        cls: Class<*>,
        name: String,
        params: Array<Class<*>>,
        after: (XposedInterface.Chain) -> Unit,
    ) {
        val m = findMethod(cls, name, params) ?: run {
            MLog.w(GROUP, "method not found: $name")
            return
        }
        module.hook(m).setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE).intercept { chain ->
            val result = chain.proceed()
            runCatching { after(chain) }.onFailure { MLog.w(GROUP, "after $name failed", it) }
            result
        }
    }

    private fun hookBefore(
        module: XposedModule,
        cls: Class<*>,
        name: String,
        params: Array<Class<*>>,
        before: (XposedInterface.Chain) -> Unit,
    ) {
        val m = findMethod(cls, name, params) ?: run {
            MLog.w(GROUP, "method not found: $name")
            return
        }
        module.hook(m).setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE).intercept { chain ->
            runCatching { before(chain) }.onFailure { MLog.w(GROUP, "before $name failed", it) }
            chain.proceed()
        }
    }

    private fun findMethod(cls: Class<*>, name: String, params: Array<Class<*>>): Method? {
        var c: Class<*>? = cls
        while (c != null && c != Any::class.java) {
            runCatching {
                val m = c!!.getDeclaredMethod(name, *params)
                m.isAccessible = true
                return m
            }
            c = c.superclass
        }
        return null
    }
}
