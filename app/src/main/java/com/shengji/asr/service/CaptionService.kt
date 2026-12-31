package com.shengji.asr.service

import android.annotation.SuppressLint
import android.app.Activity
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import com.shengji.asr.app
import com.shengji.asr.audio.RecordSource
import com.shengji.asr.core.AsrEvent
import com.shengji.asr.data.Record
import com.shengji.asr.data.RecordMeta
import com.shengji.asr.data.Source
import com.shengji.asr.describe
import com.shengji.asr.engine.LangNote
import com.shengji.asr.engine.LiveRecognizer

/** Floating live captions for device playback or the microphone. */
class CaptionService : Service() {
    private val main = Handler(Looper.getMainLooper())
    private var projection: MediaProjection? = null
    private var pipeline: LivePipeline? = null
    private var overlay: CaptionOverlay? = null
    private var stopping = false
    private var lastText = ""

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent == null || intent.action == STOP) {
            if (pipeline == null) shutdown() else finish()
            return START_NOT_STICKY
        }
        if (pipeline != null) return START_NOT_STICKY
        val data = IntentCompat.getParcelableExtra(intent, DATA, Intent::class.java)
        val device = data != null && Build.VERSION.SDK_INT >= 29
        val type = when {
            device -> ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            Build.VERSION.SDK_INT >= 30 -> ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            else -> 0
        }
        try {
            val n = Notifications.build(this, "实时字幕已开启", if (device) "正在识别手机播放的声音" else "正在识别麦克风声音",
                Intent(this, CaptionService::class.java).setAction(STOP))
            ServiceCompat.startForeground(this, 2, n, type)
            if (device) {
                val mpm = getSystemService(MediaProjectionManager::class.java)
                projection = mpm.getMediaProjection(intent.getIntExtra(CODE, Activity.RESULT_OK), data!!)?.also {
                    it.registerCallback(object : MediaProjection.Callback() {
                        override fun onStop() = finish()
                    }, main)
                } ?: throw IllegalStateException("未获得录制授权")
            }
            overlay = CaptionOverlay(this, onPause = { togglePause() }, onClose = { finish() })
        } catch (e: Exception) {
            toast("无法开启字幕：${e.message}")
            shutdown()
            return START_NOT_STICKY
        }

        val prefs = app.settings.value
        val proj = projection
        val open = if (proj != null && Build.VERSION.SDK_INT >= 29) ({ RecordSource.playback(proj) }) else app.micFactory
        app.work.captionActive.value = true
        var heard = false
        pipeline = LivePipeline(app, open, prefs.choice(app.models.installed.value), prefs.engine(paragraphs = false), null,
            object : LivePipeline.Listener {
                override fun onReady() = show(if (device) "等待手机播放声音…" else "正在聆听…")
                override fun onLevel(level: Float, seconds: Float) {
                    if (level > 0.05f) heard = true
                    if (!heard && seconds > 8f) {
                        heard = true
                        show(if (device) "没有收到声音。部分应用禁止录制其播放内容，可改用麦克风" else "麦克风没有收到声音")
                    }
                }
                override fun onEvents(events: List<AsrEvent>, r: LiveRecognizer) {
                    val t = r.transcript.recent(160)
                    val note = r.note
                    if (note is LangNote.Missing && lastText.isEmpty()) { lastText = " "; show(note.describe()) }
                    if (t.isNotEmpty() && t != lastText) { lastText = t; show(t) }
                }
                override fun onDone(r: LiveRecognizer, seconds: Float) {
                    val words = r.transcript.committed.toList()
                    if (app.settings.value.saveCaptions && words.isNotEmpty()) {
                        val now = System.currentTimeMillis()
                        app.records.save(Record(RecordMeta(app.records.newId(), "字幕 " + Work.stamp(now), now, Source.CAPTION, r.lang, seconds, ""), words))
                        toast("字幕已保存到记录")
                    }
                    main.post { shutdown() }
                }
                override fun onError(message: String) {
                    toast(message)
                    main.post { shutdown() }
                }
            }).also { it.start() }
        return START_NOT_STICKY
    }

    private fun show(t: String) { main.post { overlay?.setText(t) } }
    private fun toast(t: String) { main.post { Toast.makeText(applicationContext, t, Toast.LENGTH_LONG).show() } }

    private fun togglePause() {
        val p = pipeline ?: return
        p.paused = !p.paused
        overlay?.setPaused(p.paused)
    }

    private fun finish() {
        if (stopping) return
        stopping = true
        overlay?.remove()
        overlay = null
        val p = pipeline
        if (p == null) shutdown() else p.stop()
    }

    private fun shutdown() {
        stopping = true
        overlay?.remove()
        overlay = null
        pipeline = null
        projection?.stop()
        projection = null
        app.work.captionActive.value = false
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        overlay?.remove()
        overlay = null
        pipeline?.stop()
        projection?.stop()
        app.work.captionActive.value = false
        super.onDestroy()
    }

    companion object {
        private const val STOP = "com.shengji.asr.STOP_CAPTION"
        private const val CODE = "code"
        private const val DATA = "data"

        fun start(ctx: Context, code: Int = 0, data: Intent? = null) {
            ContextCompat.startForegroundService(ctx, Intent(ctx, CaptionService::class.java).putExtra(CODE, code).putExtra(DATA, data))
        }

        fun stop(ctx: Context) {
            ctx.startService(Intent(ctx, CaptionService::class.java).setAction(STOP))
        }
    }
}

@SuppressLint("ClickableViewAccessibility", "SetTextI18n")
class CaptionOverlay(private val ctx: Context, onPause: () -> Unit, onClose: () -> Unit) {
    private val wm = ctx.getSystemService(WindowManager::class.java)
    private val prefs = ctx.app.settings.value
    private val density = ctx.resources.displayMetrics.density
    private fun dp(v: Int) = (v * density).toInt()
    private var size = prefs.captionSize
    private var text = ""

    private val caption = TextView(ctx).apply {
        setTextColor(Color.WHITE)
        textSize = size.toFloat()
        setLineSpacing(0f, 1.15f)
        setShadowLayer(4f, 0f, 1f, Color.BLACK)
        maxLines = prefs.captionLines
        minLines = minOf(2, prefs.captionLines)
        ellipsize = null
        text = "正在加载模型…"
    }

    private fun button(label: String, desc: String, click: () -> Unit) = TextView(ctx).apply {
        text = label
        contentDescription = desc
        setTextColor(0xCCFFFFFF.toInt())
        textSize = 13f
        setPadding(dp(10), dp(6), dp(10), dp(6))
        setOnClickListener { click() }
    }

    private val pause = button("暂停", "暂停字幕", onPause)
    private val root = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(14), dp(10), dp(14), dp(4))
        background = GradientDrawable().apply {
            cornerRadius = dp(16).toFloat()
            setColor(Color.argb((prefs.captionOpacity * 255).toInt(), 16, 18, 22))
        }
        addView(caption, LinearLayout.LayoutParams(-1, -2))
        addView(LinearLayout(ctx).apply {
            gravity = Gravity.END
            addView(button("A-", "缩小字号") { resize(-2) })
            addView(button("A+", "放大字号") { resize(2) })
            addView(pause)
            addView(button("关闭", "关闭字幕", onClose))
        }, LinearLayout.LayoutParams(-1, -2))
    }

    private val lp = WindowManager.LayoutParams(
        minOf(ctx.resources.displayMetrics.widthPixels - dp(24), dp(560)),
        WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON,
        PixelFormat.TRANSLUCENT,
    ).apply {
        gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
        y = dp(120)
    }

    init {
        var downY = 0f
        var startY = 0
        root.setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { downY = e.rawY; startY = lp.y }
                MotionEvent.ACTION_MOVE -> {
                    lp.y = (startY - (e.rawY - downY)).toInt().coerceAtLeast(0)
                    if (root.isAttachedToWindow) wm.updateViewLayout(root, lp)
                }
            }
            true
        }
        wm.addView(root, lp)
    }

    val view: View get() = root

    private fun resize(d: Int) {
        size = (size + d).coerceIn(12, 36)
        caption.textSize = size.toFloat()
        ctx.app.settings.update { it.copy(captionSize = size) }
        setText(text)
    }

    fun setPaused(p: Boolean) {
        pause.text = if (p) "继续" else "暂停"
        caption.alpha = if (p) 0.5f else 1f
    }

    /** Shows the tail of [t] that fits in the configured number of lines. */
    fun setText(t: String) {
        text = t
        val width = lp.width - dp(28)
        caption.text = fitTail(t, caption.paint, width, prefs.captionLines)
    }

    fun remove() { if (root.isAttachedToWindow || root.parent != null) runCatching { wm.removeView(root) } }

    companion object {
        fun fitTail(t: String, paint: android.text.TextPaint, width: Int, lines: Int): String {
            if (width <= 0 || t.isEmpty()) return t
            val layout = android.text.StaticLayout.Builder.obtain(t, 0, t.length, paint, width).build()
            if (layout.lineCount <= lines) return t
            return TextUtils.substring(t, layout.getLineStart(layout.lineCount - lines), t.length).trimStart()
        }
    }
}
