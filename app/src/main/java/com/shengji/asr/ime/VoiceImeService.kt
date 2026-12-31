package com.shengji.asr.ime

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.inputmethodservice.InputMethodService
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.text.TextUtils
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.shengji.asr.R
import com.shengji.asr.app
import com.shengji.asr.core.AsrEvent
import com.shengji.asr.core.AutoStop
import com.shengji.asr.core.Dictation
import com.shengji.asr.core.Languages
import com.shengji.asr.core.Text
import com.shengji.asr.core.TextSink
import com.shengji.asr.describe
import com.shengji.asr.engine.LiveRecognizer
import com.shengji.asr.service.LivePipeline
import com.shengji.asr.ui.MainActivity

/** Offline voice keyboard. */
class VoiceImeService : InputMethodService() {
    private enum class State { IDLE, LOADING, LISTENING, FINISHING }

    private val main = Handler(Looper.getMainLooper())
    private var state = State.IDLE
    private var pipeline: LivePipeline? = null
    private var dictation: Dictation? = null
    private var generation = 0
    private var autoStop = true
    private var blocked = false

    private var status: TextView? = null
    private var langKey: TextView? = null
    private var enterKey: TextView? = null
    private var mic: ImageView? = null
    private var halo: Halo? = null
    private var langRow: LinearLayout? = null
    private var langScroll: View? = null
    private var punctRow: LinearLayout? = null

    private var bg = 0; private var key = 0; private var fg = 0; private var dim = 0
    private val accent = 0xFF0E7C66.toInt()
    private val red = 0xFFD9483B.toInt()

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun round(color: Int, r: Int = 10) = GradientDrawable().apply { setColor(color); cornerRadius = dp(r).toFloat() }

    override fun onEvaluateFullscreenMode() = false

    override fun onCreateInputView(): View {
        val dark = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
        bg = if (dark) 0xFF17191C.toInt() else 0xFFECEEF0.toInt()
        key = if (dark) 0xFF2C3035.toInt() else Color.WHITE
        fg = if (dark) 0xFFECEEF0.toInt() else 0xFF1B1F23.toInt()
        dim = if (dark) 0xFF9AA1A9.toInt() else 0xFF5F6770.toInt()

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(bg)
            setPadding(dp(8), dp(8), dp(8), dp(10))
            setOnApplyWindowInsetsListener { v, ins ->
                @Suppress("DEPRECATION")
                v.setPadding(dp(8), dp(8), dp(8), dp(10) + if (Build.VERSION.SDK_INT >= 35) ins.systemWindowInsetBottom else 0)
                ins
            }
        }

        val top = row()
        langKey = keyView("") { toggleLangs() }.apply { setPadding(dp(14), 0, dp(14), 0); maxWidth = dp(180) }
        top.addView(langKey, LinearLayout.LayoutParams(-2, dp(38)).apply { setMargins(dp(3), 0, dp(8), 0) })
        status = TextView(this).apply {
            setTextColor(dim); textSize = 14f; maxLines = 2; ellipsize = TextUtils.TruncateAt.END
        }
        top.addView(status, LinearLayout.LayoutParams(0, -2, 1f))
        root.addView(top)

        langRow = row()
        langScroll = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(langRow); visibility = View.GONE }
        root.addView(langScroll, LinearLayout.LayoutParams(-1, dp(48)).apply { topMargin = dp(6) })

        val mid = row().apply { gravity = Gravity.CENTER }
        val frame = android.widget.FrameLayout(this)
        halo = Halo(this)
        frame.addView(halo, android.widget.FrameLayout.LayoutParams(dp(120), dp(120)))
        mic = ImageView(this).apply {
            setImageResource(R.drawable.ic_mic)
            setColorFilter(Color.WHITE)
            setPadding(dp(20), dp(20), dp(20), dp(20))
            contentDescription = "开始或停止语音输入"
            setOnClickListener { if (state == State.IDLE) start() else stop() }
        }
        frame.addView(mic, android.widget.FrameLayout.LayoutParams(dp(76), dp(76), Gravity.CENTER))
        mid.addView(frame)
        root.addView(mid, LinearLayout.LayoutParams(-1, -2))

        punctRow = row()
        root.addView(punctRow, LinearLayout.LayoutParams(-1, dp(46)))

        val bottom = row()
        bottom.addView(keyView("切换") { switchKeyboard() }.apply { contentDescription = "切换输入法" }, cell(1.2f))
        bottom.addView(keyView("空格") { type(" ") }, cell(2.6f))
        bottom.addView(repeatKey("⌫") { backspace() }.apply { contentDescription = "删除" }, cell(1.2f))
        enterKey = keyView("换行") { enter() }.apply { background = round(accent); setTextColor(Color.WHITE) }
        bottom.addView(enterKey, cell(1.4f))
        root.addView(bottom, LinearLayout.LayoutParams(-1, dp(52)))
        refreshLang()
        render(idleHint())
        return root
    }

    private fun row() = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
    private fun cell(w: Float = 1f) = LinearLayout.LayoutParams(0, -1, w).apply { setMargins(dp(3), dp(3), dp(3), dp(3)) }

    private fun keyView(label: String, click: () -> Unit) = TextView(this).apply {
        text = label; gravity = Gravity.CENTER; textSize = 15f; setTextColor(fg); maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
        background = round(key)
        isClickable = true
        setOnClickListener { click() }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun repeatKey(label: String, action: () -> Unit) = keyView(label, action).apply {
        val rep = object : Runnable { override fun run() { action(); main.postDelayed(this, 60) } }
        setOnTouchListener { v, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { v.alpha = 0.6f; action(); main.postDelayed(rep, 400) }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { v.alpha = 1f; main.removeCallbacks(rep) }
            }
            true
        }
    }

    private fun refreshLang() {
        val lang = app.settings.value.lang
        langKey?.text = Languages.name(lang) + " ▾"
        val effective = app.settings.value.choice(app.models.installed.value).lang
        val marks = if (Text.isSpaceless(effective)) listOf("，", "。", "？", "！", "、", "：") else listOf(",", ".", "?", "!", "'", ":")
        punctRow?.removeAllViews()
        for (m in marks) punctRow?.addView(keyView(m) { type(m) }, cell())
    }

    private fun toggleLangs() {
        val s = langScroll ?: return
        if (s.visibility == View.VISIBLE) { s.visibility = View.GONE; return }
        val r = langRow!!
        r.removeAllViews()
        val installed = app.models.installed.value
        val options = listOf(Languages.AUTO) + Languages.packs.filter { it.id in installed }.flatMap { it.langs }
        for (o in options) {
            val v = keyView(Languages.name(o)) {
                abort()
                app.settings.selectLang(o)
                s.visibility = View.GONE
                refreshLang()
                render(idleHint())
            }
            v.setPadding(dp(12), 0, dp(12), 0)
            if (o == app.settings.value.lang) { v.setTextColor(accent); v.setTypeface(null, Typeface.BOLD) }
            r.addView(v, LinearLayout.LayoutParams(-2, -1).apply { setMargins(dp(3), dp(3), dp(3), dp(3)) })
        }
        s.visibility = View.VISIBLE
    }

    override fun onStartInputView(info: EditorInfo, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        blocked = isPassword(info.inputType)
        enterKey?.text = when (action(info)) {
            EditorInfo.IME_ACTION_SEARCH -> "搜索"
            EditorInfo.IME_ACTION_SEND -> "发送"
            EditorInfo.IME_ACTION_GO -> "前往"
            EditorInfo.IME_ACTION_NEXT -> "下一项"
            EditorInfo.IME_ACTION_DONE -> "完成"
            else -> "换行"
        }
        langScroll?.visibility = View.GONE
        refreshLang()
        if (state == State.IDLE) {
            render(idleHint())
            if (!restarting && !blocked && app.settings.value.imeAutoStart && hasMic()) start()
        }
    }

    override fun onFinishInputView(finishingInput: Boolean) {
        abort()
        super.onFinishInputView(finishingInput)
    }

    override fun onDestroy() {
        abort()
        main.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    private fun isPassword(type: Int): Boolean {
        val cls = type and InputType.TYPE_MASK_CLASS
        val v = type and InputType.TYPE_MASK_VARIATION
        return (cls == InputType.TYPE_CLASS_TEXT && v in setOf(InputType.TYPE_TEXT_VARIATION_PASSWORD, InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD, InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD)) ||
            (cls == InputType.TYPE_CLASS_NUMBER && v == InputType.TYPE_NUMBER_VARIATION_PASSWORD)
    }

    private fun action(info: EditorInfo?): Int {
        if (info == null || info.imeOptions and EditorInfo.IME_FLAG_NO_ENTER_ACTION != 0) return EditorInfo.IME_ACTION_NONE
        return info.imeOptions and EditorInfo.IME_MASK_ACTION
    }

    private fun hasMic() = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    private fun idleHint() = when {
        blocked -> "密码输入框不支持语音输入"
        !hasMic() -> "点麦克风授予录音权限"
        else -> "点麦克风开始说话"
    }

    private fun render(msg: String) {
        status?.text = msg
        val on = state == State.LOADING || state == State.LISTENING
        mic?.background = round(if (on) red else if (blocked) dim else accent, 40)
        mic?.setImageResource(if (on) R.drawable.ic_stop else R.drawable.ic_mic)
        mic?.alpha = if (state == State.FINISHING) 0.5f else 1f
        if (!on) halo?.level = 0f
    }

    private val sink = object : TextSink {
        override fun compose(text: String) { currentInputConnection?.setComposingText(text, 1) }
        override fun commit(text: String) { currentInputConnection?.commitText(text, 1) }
    }

    private fun start() {
        if (state != State.IDLE) return
        if (blocked) { render(idleHint()); return }
        if (!hasMic()) {
            startActivity(Intent(this, MainActivity::class.java).setAction(MainActivity.ACTION_MIC_PERMISSION).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return
        }
        if (app.work.state.value.busy && app.work.state.value.source == com.shengji.asr.data.Source.FILE) {
            render("正在转写文件，完成后再使用语音输入"); return
        }
        val prefs = app.settings.value
        val choice = prefs.choice(app.models.installed.value)
        autoStop = prefs.imeAutoStop
        val before = currentInputConnection?.getTextBeforeCursor(1, 0)?.firstOrNull()
        val d = Dictation(sink, choice.auto, before)
        dictation = d
        val gen = ++generation
        state = State.LOADING
        val auto = AutoStop()
        render("正在准备…")
        fun ui(f: () -> Unit) { main.post { if (gen == generation) f() } }
        pipeline = LivePipeline(app, app.micFactory, choice, prefs.engine(paragraphs = false), null, object : LivePipeline.Listener {
            override fun onReady() = ui {
                if (state == State.LOADING) {
                    state = State.LISTENING
                    render(if (choice.auto) "请说话，正在识别语言…" else "请说话…")
                }
            }
            override fun onLevel(level: Float, seconds: Float) = ui {
                halo?.level = level
                if (auto.onAudio(level, seconds, d.hasText, d.hasPartial) && autoStop && state == State.LISTENING) stop()
            }
            override fun onEvents(events: List<AsrEvent>, r: LiveRecognizer) {
                val detecting = r.detecting
                val note = r.note?.describe()
                ui {
                    d.apply(events, hold = detecting)
                    auto.onEvents(events)
                    if (note != null && state == State.LISTENING) status?.text = note
                }
            }
            override fun onDone(r: LiveRecognizer, seconds: Float) = ui {
                d.finish()
                pipeline = null; dictation = null; state = State.IDLE
                render(if (d.hasText) "点麦克风继续说话" else "没有听到声音，点麦克风重试")
            }
            override fun onError(message: String) = ui {
                currentInputConnection?.finishComposingText()
                pipeline = null; dictation = null; state = State.IDLE
                render(message)
            }
        }).also { it.start() }
    }

    private fun stop() {
        if (state != State.LOADING && state != State.LISTENING) return
        state = State.FINISHING
        render("正在整理文字…")
        pipeline?.stop()
    }

    /** Drops the running session, keeping whatever text is already in the field. */
    private fun abort() {
        if (pipeline == null) return
        generation++
        pipeline?.cancel()
        pipeline = null
        dictation = null
        currentInputConnection?.finishComposingText()
        state = State.IDLE
        render(idleHint())
    }

    private fun type(s: String) { abort(); currentInputConnection?.commitText(s, 1) }
    private fun backspace() { abort(); sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL) }
    private fun enter() {
        abort()
        val a = action(currentInputEditorInfo)
        if (a != EditorInfo.IME_ACTION_NONE && a != EditorInfo.IME_ACTION_UNSPECIFIED) currentInputConnection?.performEditorAction(a)
        else sendKeyChar('\n')
    }

    private fun switchKeyboard() {
        abort()
        if (Build.VERSION.SDK_INT >= 28 && switchToPreviousInputMethod()) return
        getSystemService(InputMethodManager::class.java).showInputMethodPicker()
    }

    private inner class Halo(ctx: Context) : View(ctx) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x40D9483B }
        private var shown = 0f
        var level = 0f
            set(v) { field = v; shown = if (v == 0f) 0f else shown * 0.5f + v * 0.5f; invalidate() }

        override fun onDraw(c: Canvas) {
            if (shown <= 0f) return
            val r = dp(38) + (width / 2f - dp(38)) * shown
            c.drawCircle(width / 2f, height / 2f, r, paint)
        }
    }
}
