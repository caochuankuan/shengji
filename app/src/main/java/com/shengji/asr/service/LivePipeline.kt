package com.shengji.asr.service

import com.shengji.asr.App
import com.shengji.asr.audio.AudioSource
import com.shengji.asr.core.AsrEvent
import com.shengji.asr.core.FloatBuf
import com.shengji.asr.core.LiveTranscript
import com.shengji.asr.core.Pcm
import com.shengji.asr.core.SAMPLE_RATE
import com.shengji.asr.core.WavWriter
import com.shengji.asr.engine.EngineOptions
import com.shengji.asr.engine.LangChoice
import com.shengji.asr.engine.LangNote
import com.shengji.asr.engine.LiveRecognizer
import java.io.File
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Captures audio on its own thread and feeds the engine on the engine thread.
 * Capture starts immediately, so nothing is lost while the model loads.
 * Listener callbacks arrive on the engine thread, except [Listener.onLevel].
 */
class LivePipeline(
    private val app: App,
    private val open: () -> AudioSource,
    private val choice: LangChoice,
    private val opt: EngineOptions,
    private val wav: File?,
    private val listener: Listener,
) {
    interface Listener {
        fun onReady() {}
        fun onLevel(level: Float, seconds: Float) {}
        fun onEvents(events: List<AsrEvent>, r: LiveRecognizer)
        fun onDone(r: LiveRecognizer, seconds: Float)
        fun onError(message: String)
    }

    private val queue = LinkedBlockingQueue<FloatArray>()
    private val scheduled = AtomicBoolean(false)
    @Volatile private var running = true
    @Volatile private var captured = false
    @Volatile private var cancelled = false
    @Volatile private var failure: String? = null
    @Volatile var paused = false

    private var rec: LiveRecognizer? = null
    private var finished = false
    private var samples = 0L

    fun start() {
        Thread(::captureLoop, "asr-capture").start()
        app.engineThread.execute {
            if (cancelled) return@execute
            try {
                rec = LiveRecognizer(app.engine, choice, opt)
                listener.onReady()
                drain()
            } catch (e: Throwable) { fail(e) }
        }
    }

    /** Stops capturing and finalizes the transcript. */
    fun stop() { running = false }

    /** Stops without delivering a result. */
    fun cancel() {
        cancelled = true
        running = false
        app.engineThread.execute { close() }
    }

    private fun captureLoop() {
        var writer: WavWriter? = null
        try {
            if (wav != null) writer = WavWriter(wav)
            open().use { src ->
                while (running) {
                    val x = src.read() ?: break
                    if (x.isEmpty()) continue
                    if (paused) { listener.onLevel(0f, samples / SAMPLE_RATE.toFloat()); continue }
                    samples += x.size
                    writer?.write(x)
                    listener.onLevel(Pcm.level(x), samples / SAMPLE_RATE.toFloat())
                    queue.add(x)
                    schedule()
                }
            }
        } catch (e: SecurityException) {
            failure = "没有录音权限"
        } catch (e: Exception) {
            failure = e.message ?: "录音失败"
        } finally {
            runCatching { writer?.close() }
            captured = true
            schedule()
        }
    }

    private fun schedule() {
        if (scheduled.compareAndSet(false, true)) app.engineThread.execute { scheduled.set(false); drain() }
    }

    private fun drain() {
        val r = rec ?: return
        if (finished || cancelled) return
        try {
            val ended = captured
            val batch = FloatBuf(SAMPLE_RATE)
            while (batch.size < SAMPLE_RATE * 2) batch.add(queue.poll() ?: break)
            if (batch.size > 0) {
                val before = r.note
                val ev = r.push(batch.data, batch.size)
                if (ev.isNotEmpty() || r.note != before) listener.onEvents(ev, r)
            }
            if (queue.isNotEmpty()) { schedule(); return }
            if (ended) {
                val seconds = samples / SAMPLE_RATE.toFloat()
                if (failure != null && seconds < 0.5f) { close(); listener.onError(failure!!); return }
                listener.onEvents(r.finish(), r)
                (r.note as? LangNote.Detected)?.let { app.settings.rememberDetected(it.lang) }
                finished = true
                listener.onDone(r, seconds)
                r.close()
            }
        } catch (e: Throwable) { fail(e) }
    }

    private fun fail(e: Throwable) {
        running = false
        close()
        if (!cancelled) listener.onError(describeError(e))
    }

    private fun close() {
        finished = true
        rec?.close()
        rec = null
    }
}

fun describeError(e: Throwable): String = when (e) {
    is UnsatisfiedLinkError, is ExceptionInInitializerError, is NoClassDefFoundError -> "这台设备不支持识别引擎（需要 64 位系统）"
    is OutOfMemoryError -> "内存不足"
    else -> e.message ?: e.javaClass.simpleName
}

/** The most recent text of a live transcript, for captions. */
fun LiveTranscript.recent(maxChars: Int): String {
    val tailWords = partial
    val from = (committed.size - maxChars).coerceAtLeast(0)
    val s = com.shengji.asr.core.Text.render(committed.subList(from, committed.size) + tailWords).replace(Regex("\\s*\\n+\\s*"), " ").trim()
    return if (s.length > maxChars) s.takeLast(maxChars) else s
}
