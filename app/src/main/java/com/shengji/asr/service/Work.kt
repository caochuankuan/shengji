package com.shengji.asr.service

import android.net.Uri
import android.provider.OpenableColumns
import com.shengji.asr.App
import com.shengji.asr.core.AsrEvent
import com.shengji.asr.core.FloatBuf
import com.shengji.asr.core.SAMPLE_RATE
import com.shengji.asr.core.Text
import com.shengji.asr.core.Word
import com.shengji.asr.data.Record
import com.shengji.asr.data.RecordMeta
import com.shengji.asr.data.Source
import com.shengji.asr.describe
import com.shengji.asr.audio.MediaDecoder
import com.shengji.asr.engine.LangNote
import com.shengji.asr.engine.LangPicker
import com.shengji.asr.engine.LiveRecognizer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class Phase { IDLE, LOADING, RUNNING, PAUSED, FINISHING }

data class WorkState(
    val phase: Phase = Phase.IDLE,
    val source: Source = Source.MIC,
    val title: String = "",
    val lang: String = "",
    val detecting: Boolean = false,
    val note: String? = null,
    val committed: String = "",
    val open: String = "",
    val tail: String = "",
    val seconds: Float = 0f,
    val total: Float = 0f,
    val level: Float = 0f,
    val error: String? = null,
    val doneId: String? = null,
    val message: String? = null,
) {
    val busy: Boolean get() = phase != Phase.IDLE
}

/** The single recording or file transcription the app runs at a time. */
class Work(private val app: App) {
    private val _state = MutableStateFlow(WorkState())
    val state: StateFlow<WorkState> = _state
    private var live: LivePipeline? = null
    @Volatile private var cancelFile = false

    val captionActive = MutableStateFlow(false)

    fun consume() = _state.update { it.copy(error = null, doneId = null, message = null) }

    @Synchronized
    fun startRecording() {
        if (_state.value.busy) return
        val prefs = app.settings.value
        val choice = prefs.choice(app.models.installed.value)
        val id = app.records.newId()
        val created = System.currentTimeMillis()
        val title = "录音 " + stamp(created)
        val wav = if (prefs.keepAudio) app.records.audioFile(id) else null
        _state.value = WorkState(Phase.LOADING, Source.MIC, title, choice.lang, choice.auto)
        WorkService.start(app, Source.MIC)
        live = LivePipeline(app, app.micFactory, choice, prefs.engine(), wav, object : LivePipeline.Listener {
            override fun onReady() = _state.update { if (it.phase == Phase.LOADING) it.copy(phase = Phase.RUNNING) else it }
            override fun onLevel(level: Float, seconds: Float) = _state.update { it.copy(level = level, seconds = seconds) }
            override fun onEvents(events: List<AsrEvent>, r: LiveRecognizer) {
                val t = r.transcript
                val last = t.committed.lastOrNull()
                val committed = if (events.any { it is AsrEvent.Commit || it is AsrEvent.Replace }) Text.render(t.committed) else _state.value.committed
                _state.update {
                    it.copy(
                        committed = committed, open = Text.render(t.open, last),
                        tail = Text.render(t.tail, t.open.lastOrNull() ?: last),
                        lang = r.lang, detecting = r.detecting, note = r.note?.describe(),
                    )
                }
            }
            override fun onDone(r: LiveRecognizer, seconds: Float) {
                val words = r.transcript.committed.toList()
                if (words.isEmpty()) {
                    wav?.delete()
                    end(WorkState(message = "没有识别到语音"))
                } else {
                    app.records.save(Record(RecordMeta(id, title, created, Source.MIC, r.lang, seconds, ""), words))
                    end(WorkState(doneId = id, message = (r.note as? LangNote.Missing)?.describe()))
                }
            }
            override fun onError(message: String) {
                wav?.delete()
                end(WorkState(error = message))
            }
        }).also { it.start() }
    }

    fun togglePause() {
        val l = live ?: return
        val pause = !l.paused
        l.paused = pause
        _state.update { it.copy(phase = if (pause) Phase.PAUSED else Phase.RUNNING, level = 0f) }
    }

    fun stop() {
        val s = _state.value
        if (!s.busy) return
        if (s.source == Source.FILE) cancelFile = true else live?.stop()
        _state.update { if (it.busy) it.copy(phase = Phase.FINISHING) else it }
    }

    @Synchronized
    private fun end(s: WorkState) {
        live = null
        _state.value = s
        WorkService.stop()
    }

    @Synchronized
    fun startFile(uri: Uri, lang: String? = null, persist: Boolean = false) {
        if (_state.value.busy) return
        val prefs = app.settings.value
        val choice = prefs.choice(app.models.installed.value, lang ?: prefs.lang)
        val name = displayName(uri)
        val title = name.substringBeforeLast('.').ifBlank { "文件转写" }
        cancelFile = false
        _state.value = WorkState(Phase.LOADING, Source.FILE, title, choice.lang, choice.auto)
        WorkService.start(app, Source.FILE)
        app.engineThread.execute {
            try {
                var total = 0f
                var fed = 0L
                val words = ArrayList<Word>()
                val text = StringBuilder()
                var chosen = choice.lang
                var note: LangNote? = null

                if (choice.auto) {
                    val probe = FloatBuf(SAMPLE_RATE * 30)
                    var checked = 0
                    MediaDecoder.decode(app, uri, { total = it; _state.update { s -> s.copy(total = total) } }) { x, n ->
                        probe.add(x, n)
                        if (cancelFile) return@decode false
                        if (probe.size - checked >= SAMPLE_RATE * 20) {
                            checked = probe.size
                            if (app.engine.speechSeconds(probe.data, probe.size) >= 15f) return@decode false
                        }
                        probe.size < SAMPLE_RATE * 180
                    }
                    if (cancelFile) { end(WorkState(message = "已取消转写")); return@execute }
                    val (l, nt) = LangPicker.pick(app.engine, probe.data, probe.size, choice)
                    chosen = l; note = nt
                    if (nt is LangNote.Detected) app.settings.rememberDetected(l)
                }

                val started = System.nanoTime()
                app.engine.file(chosen, prefs.engine()).use { job ->
                    _state.update { it.copy(phase = if (cancelFile) Phase.FINISHING else Phase.RUNNING, lang = chosen, detecting = false, note = note?.describe()) }
                    fun add(w: List<Word>) {
                        if (w.isEmpty()) return
                        text.append(Text.render(w, words.lastOrNull()))
                        words.addAll(w)
                    }
                    MediaDecoder.decode(app, uri, { total = it }) { x, n ->
                        if (cancelFile) return@decode false
                        fed += n
                        add(job.push(x, n))
                        val secs = fed / SAMPLE_RATE.toFloat()
                        _state.update { it.copy(seconds = secs, total = total, committed = text.toString()) }
                        !cancelFile
                    }
                    add(job.finish())
                }
                val secs = fed / SAMPLE_RATE.toFloat()
                if (words.isEmpty()) {
                    end(WorkState(message = if (cancelFile) "已取消转写" else "没有识别到语音"))
                } else {
                    val id = app.records.newId()
                    app.records.save(Record(RecordMeta(id, title, System.currentTimeMillis(), Source.FILE, chosen, secs, "", if (persist) uri.toString() else null), words))
                    val speed = secs / ((System.nanoTime() - started) / 1e9f)
                    val msg = when {
                        cancelFile -> "已停止，保存了前 ${Text.clock(secs)} 的内容"
                        note is LangNote.Missing -> note!!.describe()
                        else -> "转写完成，速度为 %.0f 倍实时".format(speed)
                    }
                    end(WorkState(doneId = id, message = msg))
                }
            } catch (e: Throwable) {
                end(WorkState(error = describeError(e)))
            }
        }
    }

    private fun displayName(uri: Uri): String {
        if (uri.scheme == "file") return uri.lastPathSegment ?: "文件"
        return runCatching {
            app.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                if (it.moveToFirst()) it.getString(0) else null
            }
        }.getOrNull() ?: uri.lastPathSegment ?: "文件"
    }

    companion object {
        fun stamp(t: Long): String = SimpleDateFormat("MM-dd HH:mm", Locale.CHINA).format(Date(t))
    }
}
