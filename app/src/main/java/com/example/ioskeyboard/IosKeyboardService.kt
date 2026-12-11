package com.example.ioskeyboard

import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.inputmethodservice.InputMethodService
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.TextView

class IosKeyboardService : InputMethodService() {

    // ---- چیدمان‌ها ----
    private val enRows = listOf("qwertyuiop", "asdfghjkl", "zxcvbnm")
    private val faRows = listOf("ضصثقفغعهخحجچ", "شسیبلاتنمکگ", "ئظطزرذدپوژ")

    private val enSym = listOf(
        "1234567890".map { it.toString() },
        listOf("-", "/", ":", ";", "(", ")", "\$", "&", "@", "\""),
        listOf(".", ",", "?", "!", "'")
    )
    private val faSym = listOf(
        "۱۲۳۴۵۶۷۸۹۰".map { it.toString() },
        listOf("-", "/", ":", "(", ")", "«", "»", "&", "@", "\""),
        listOf("،", ".", "؟", "!", "٪")
    )

    // ---- وضعیت ----
    private var lang = 0          // 0 انگلیسی، 1 فارسی
    private var symbols = false
    private var shift = 0         // 0 خاموش، 1 یک‌بار، 2 کپس‌لاک
    private var lastShiftTap = 0L
    private var dark = false

    private lateinit var root: LinearLayout
    private val handler = Handler(Looper.getMainLooper())
    private var popup: PopupWindow? = null
    private var repeatAction: (() -> Unit)? = null
    private val audio by lazy { getSystemService(AUDIO_SERVICE) as AudioManager }

    private val repeatRunnable = object : Runnable {
        override fun run() {
            repeatAction?.invoke()
            handler.postDelayed(this, 50)
        }
    }

    // ---- رنگ‌ها (شبیه iOS) ----
    private val bgC get() = if (dark) 0xFF2B2B2D.toInt() else 0xFFD1D3D9.toInt()
    private val letterC get() = if (dark) 0xFF6C6C6E.toInt() else 0xFFFFFFFF.toInt()
    private val specialC get() = if (dark) 0xFF47474A.toInt() else 0xFFADB3BC.toInt()
    private val shadowC get() = if (dark) 0xFF1B1B1C.toInt() else 0xFF898A8D.toInt()
    private val textC get() = if (dark) Color.WHITE else Color.BLACK
    private val blueC = 0xFF007AFF.toInt()
    private val bluePressedC = 0xFF0062CC.toInt()

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun dpf(v: Float) = v * resources.displayMetrics.density

    // ---- چرخه عمر ----
    override fun onCreateInputView(): View {
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(3), dp(8), dp(3), dp(6))
        }
        build()
        return root
    }

    override fun onStartInputView(info: EditorInfo?, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        symbols = false
        shift = 0
        if (canAuto() && capsWanted()) shift = 1
        if (::root.isInitialized) build()
    }

    override fun onFinishInputView(finishingInput: Boolean) {
        super.onFinishInputView(finishingInput)
        stopRepeat()
        dismissPreview()
    }

    private fun rebuild() = root.post { build() }

    // ---- ساخت صفحه کلید ----
    private fun build() {
        stopRepeat()
        dismissPreview()
        dark = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
                Configuration.UI_MODE_NIGHT_YES
        root.removeAllViews()
        root.setBackgroundColor(bgC)

        val rows: List<List<String>> = when {
            symbols && lang == 0 -> enSym
            symbols -> faSym
            lang == 0 -> enRows.map { r -> r.map { it.toString() } }
            else -> faRows.map { r -> r.map { it.toString() } }
        }

        rows.forEachIndexed { i, keys ->
            val row = newRow()
            if (!symbols && i == 1) row.addView(spacer(0.5f))
            if (!symbols && i == 2 && lang == 0) row.addView(shiftKey())
            if (symbols && i == 2) row.addView(spacer(0.5f))

            val w = if (symbols && i == 2) 1.6f else 1f
            keys.forEach { k ->
                val shown = if (lang == 0 && !symbols && shift > 0) k.uppercase() else k
                row.addView(makeKey(shown, w, 0, 22f, preview = true) { type(shown) })
            }

            if (!symbols && i == 1) row.addView(spacer(0.5f))
            if (i == 2) row.addView(makeKey("⌫", 1.5f, 1, 20f, repeat = true) { backspace() })
            root.addView(row)
        }

        // ردیف پایین
        val bottom = newRow()
        val modeLabel = if (symbols) (if (lang == 0) "ABC" else "الف‌ب") else (if (lang == 0) "123" else "۱۲۳")
        bottom.addView(makeKey(modeLabel, 1.3f, 1, 16f) {
            symbols = !symbols
            rebuild()
        })
        bottom.addView(makeKey("🌐", 1.1f, 1, 20f) {
            lang = 1 - lang
            symbols = false
            shift = 0
            rebuild()
        })
        bottom.addView(makeKey(if (lang == 0) "space" else "فاصله", 5f, 0, 16f) {
            currentInputConnection?.commitText(" ", 1)
            afterEdit()
        })
        bottom.addView(returnKey())
        root.addView(bottom)
    }

    private fun newRow() = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        layoutDirection = View.LAYOUT_DIRECTION_LTR
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(54))
    }

    private fun spacer(w: Float) = View(this).apply {
        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, w).apply {
            setMargins(dp(3), dp(6), dp(3), dp(6))
        }
    }

    private fun shiftKey(): View {
        val label = if (shift == 2) "⇪" else "⇧"
        return makeKey(label, 1.5f, if (shift > 0) 0 else 1, 20f) {
            val now = System.currentTimeMillis()
            shift = when {
                shift == 2 -> 0
                shift == 1 && now - lastShiftTap < 350 -> 2
                shift == 0 -> 1
                else -> 0
            }
            lastShiftTap = now
            rebuild()
        }
    }

    private fun returnKey(): View {
        val opts = currentInputEditorInfo?.imeOptions ?: 0
        val a = opts and EditorInfo.IME_MASK_ACTION
        val hasAction = a != EditorInfo.IME_ACTION_NONE &&
                a != EditorInfo.IME_ACTION_UNSPECIFIED &&
                (opts and EditorInfo.IME_FLAG_NO_ENTER_ACTION) == 0
        val en = lang == 0
        val label = if (!hasAction) {
            if (en) "return" else "↵"
        } else when (a) {
            EditorInfo.IME_ACTION_GO -> if (en) "go" else "برو"
            EditorInfo.IME_ACTION_SEARCH -> if (en) "search" else "جستجو"
            EditorInfo.IME_ACTION_SEND -> if (en) "send" else "ارسال"
            EditorInfo.IME_ACTION_NEXT -> if (en) "next" else "بعدی"
            EditorInfo.IME_ACTION_DONE -> if (en) "done" else "تمام"
            else -> if (en) "return" else "↵"
        }
        val blue = hasAction && (a == EditorInfo.IME_ACTION_GO ||
                a == EditorInfo.IME_ACTION_SEARCH || a == EditorInfo.IME_ACTION_SEND)
        return makeKey(label, 1.8f, if (blue) 2 else 1, 16f) {
            val ic = currentInputConnection
            if (hasAction && ic != null) ic.performEditorAction(a)
            else sendDownUpKeyEvents(KeyEvent.KEYCODE_ENTER)
            afterEdit()
        }
    }

    // ---- ساخت یک کلید ----
    private fun makeKey(
        label: String, weight: Float, style: Int, sp: Float,
        preview: Boolean = false, repeat: Boolean = false, action: () -> Unit
    ): View {
        val tv = TextView(this).apply {
            text = label
            textSize = sp
            gravity = Gravity.CENTER
            setTextColor(if (style == 2) Color.WHITE else textC)
            background = keyBg(style, false)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, weight).apply {
                setMargins(dp(3), dp(6), dp(3), dp(6))
            }
        }
        tv.setOnTouchListener { v, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    v.background = keyBg(style, true)
                    v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    audio.playSoundEffect(AudioManager.FX_KEYPRESS_STANDARD)
                    if (preview) showPreview(v, label)
                    if (repeat) {
                        action()
                        startRepeat(action)
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    v.background = keyBg(style, false)
                    dismissPreview()
                    stopRepeat()
                    if (!repeat) action()
                    true
                }
                MotionEvent.ACTION_CANCEL -> {
                    v.background = keyBg(style, false)
                    dismissPreview()
                    stopRepeat()
                    true
                }
                else -> true
            }
        }
        return tv
    }

    private fun keyBg(style: Int, pressed: Boolean): Drawable {
        val color = when (style) {
            0 -> if (pressed) specialC else letterC
            1 -> if (pressed) letterC else specialC
            else -> if (pressed) bluePressedC else blueC
        }
        val shadow = GradientDrawable().apply {
            setColor(shadowC)
            cornerRadius = dpf(6f)
        }
        val face = GradientDrawable().apply {
            setColor(color)
            cornerRadius = dpf(6f)
        }
        return LayerDrawable(arrayOf(shadow, face)).apply {
            setLayerInset(1, 0, 0, 0, dp(1))
        }
    }

    // ---- حباب بزرگ حرف (مثل آیفون) ----
    private fun showPreview(anchor: View, text: String) {
        dismissPreview()
        val tv = TextView(this).apply {
            this.text = text
            textSize = 32f
            gravity = Gravity.CENTER
            setTextColor(textC)
            background = GradientDrawable().apply {
                setColor(letterC)
                cornerRadius = dpf(10f)
                setStroke(dp(1), shadowC)
            }
        }
        val w = anchor.width + dp(24)
        val h = dp(64)
        val p = PopupWindow(tv, w, h, false).apply {
            isClippingEnabled = false
            isTouchable = false
        }
        val loc = IntArray(2)
        anchor.getLocationOnScreen(loc)
        try {
            p.showAtLocation(anchor, Gravity.NO_GRAVITY, loc[0] - dp(12), loc[1] - h - dp(2))
            popup = p
        } catch (_: Exception) {
        }
    }

    private fun dismissPreview() {
        try {
            popup?.dismiss()
        } catch (_: Exception) {
        }
        popup = null
    }

    // ---- تکرار حذف با نگه داشتن ----
    private fun startRepeat(a: () -> Unit) {
        repeatAction = a
        handler.postDelayed(repeatRunnable, 400)
    }

    private fun stopRepeat() {
        handler.removeCallbacks(repeatRunnable)
        repeatAction = null
    }

    // ---- ورودی متن ----
    private fun type(s: String) {
        val was = shift
        currentInputConnection?.commitText(s, 1)
        if (shift == 1) shift = 0
        if (canAuto() && capsWanted()) shift = 1
        if (shift != was) rebuild()
    }

    private fun backspace() {
        val ic = currentInputConnection ?: return
        val sel = ic.getSelectedText(0)
        if (!sel.isNullOrEmpty()) ic.commitText("", 1) else ic.deleteSurroundingText(1, 0)
        afterEdit()
    }

    private fun canAuto() = lang == 0 && !symbols && shift != 2

    private fun capsWanted(): Boolean {
        val ic = currentInputConnection ?: return false
        val ei = currentInputEditorInfo ?: return false
        return ic.getCursorCapsMode(ei.inputType) != 0
    }

    private fun afterEdit() {
        if (!canAuto()) return
        val was = shift
        shift = if (capsWanted()) 1 else 0
        if (shift != was) rebuild()
    }
}
