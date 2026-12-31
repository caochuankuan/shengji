package com.shengji.asr.engine

import com.shengji.asr.core.AsrEvent
import com.shengji.asr.core.AsrJson
import com.shengji.asr.core.FloatBuf
import com.shengji.asr.core.Languages
import com.shengji.asr.core.LiveTranscript
import com.shengji.asr.core.SAMPLE_RATE
import com.shengji.asr.core.Word
import java.io.File

data class EngineOptions(
    val beam: Int = 4,
    val lowCpu: Boolean = false,
    val paragraphs: Boolean = true,
    val hotwords: String = "",
)

data class Detection(val lang: String, val p: Float)

/**
 * Owns the loaded models. Every method must run on one dedicated thread
 * (see App.engineThread); the native sessions are not thread-safe.
 */
class Engine(private val dir: File, private val prepare: (String) -> Unit = {}) {
    private class Loaded(val pack: String, val para: Boolean, val handle: Long, var refs: Int = 0)

    private val loaded = ArrayList<Loaded>()
    private var lid = 0L
    private var threads = 0

    private fun path(name: String): ByteArray {
        prepare(name)
        return File(dir, name).absolutePath.toByteArray()
    }

    private fun threadCount(): Int {
        if (threads == 0) {
            threads = Native.pinToBigCores().takeIf { it > 0 }
                ?: (Runtime.getRuntime().availableProcessors() / 2).coerceIn(1, 4)
        }
        return threads
    }

    private fun acquire(lang: String, para: Boolean): Loaded {
        val pack = Languages.packOf(lang) ?: throw IllegalArgumentException("不支持的语言：$lang")
        var l = loaded.firstOrNull { it.pack == pack.id && it.para == para }
        if (l == null) {
            val h = Native.load(path(pack.file), path(VAD), if (para) path(PARA) else ByteArray(0), threadCount())
            l = Loaded(pack.id, para, h)
        } else loaded.remove(l)
        loaded.add(l)
        l.refs++
        trim(keep = 1)
        return l
    }

    private fun release(l: Loaded) {
        l.refs--
        trim(keep = 1)
    }

    /** Frees idle models beyond the [keep] most recent. */
    fun trim(keep: Int = 0) {
        var idle = loaded.count { it.refs == 0 }
        val it = loaded.iterator()
        while (idle > keep && it.hasNext()) {
            val l = it.next()
            if (l.refs == 0) { Native.free(l.handle); it.remove(); idle-- }
        }
    }

    fun preload(lang: String, opt: EngineOptions) = release(acquire(lang, opt.paragraphs))

    fun languagesOf(file: File): List<String> {
        val h = Native.load(file.absolutePath.toByteArray(), path(VAD), ByteArray(0), 1)
        try { return String(Native.langs(h)).split(',').filter { it.isNotEmpty() } } finally { Native.free(h) }
    }

    inner class Session internal constructor(val lang: String, opt: EngineOptions) : AutoCloseable {
        private val model = acquire(lang, opt.paragraphs)
        private var h: Long = try {
            Native.sessionNew(model.handle, lang.toByteArray(), opt.beam, opt.lowCpu, opt.hotwords.toByteArray())
        } catch (e: Throwable) { release(model); throw e }

        fun push(x: FloatArray, n: Int = x.size): List<AsrEvent> = events(Native.sessionPush(h, x, n))
        fun finish(): List<AsrEvent> = events(Native.sessionFinish(h))
        private fun events(b: ByteArray?) = if (b == null || b.size <= 2) emptyList() else AsrJson.events(String(b))

        override fun close() {
            if (h != 0L) { Native.sessionFree(h); h = 0; release(model) }
        }
    }

    inner class FileJob internal constructor(val lang: String, opt: EngineOptions) : AutoCloseable {
        private val model = acquire(lang, opt.paragraphs)
        private var h: Long = try {
            Native.fileNew(model.handle, lang.toByteArray(), opt.beam, opt.hotwords.toByteArray())
        } catch (e: Throwable) { release(model); throw e }

        val position: Float get() = Native.filePosition(h)

        fun push(x: FloatArray, n: Int = x.size): List<Word> { Native.filePush(h, x, n); return drain() }
        fun finish(): List<Word> { Native.fileFinish(h); return drain() }

        private fun drain(): List<Word> {
            val out = ArrayList<Word>()
            while (true) out.addAll(AsrJson.words(String(Native.fileNext(h) ?: break)))
            return out
        }

        override fun close() {
            if (h != 0L) { Native.fileFree(h); h = 0; release(model) }
        }
    }

    fun session(lang: String, opt: EngineOptions) = Session(lang, opt)
    fun file(lang: String, opt: EngineOptions) = FileJob(lang, opt)

    private fun lid(): Long {
        if (lid == 0L) lid = Native.lidLoad(path(LID), path(VAD), threadCount())
        return lid
    }

    fun speechSeconds(x: FloatArray, n: Int = x.size): Float = Native.lidSpeech(lid(), x, n).coerceAtLeast(0) / SAMPLE_RATE.toFloat()

    /** Detects the spoken language. Empty [candidates] means every language tinylid knows. */
    fun detect(x: FloatArray, n: Int, candidates: List<String>): Detection? {
        val r = Native.lidDetect(lid(), x, n, candidates.joinToString(",").toByteArray()) ?: return null
        val (code, milli) = String(r).split('\t')
        val lang = if (candidates.isEmpty()) code else Languages.resolve(code, candidates) ?: return null
        return Detection(lang, milli.toInt() / 1000f)
    }

    companion object {
        const val VAD = "silero_vad.onnx"
        const val PARA = "tinypar.tpar"
        const val LID = "tinylid.bin"
    }
}

/** Which language to recognize in: a fixed code, or auto-detect among installed packs. */
data class LangChoice(val lang: String, val candidates: List<String> = emptyList()) {
    val auto: Boolean get() = candidates.isNotEmpty()
}

sealed interface LangNote {
    data class Detected(val lang: String, val p: Float) : LangNote
    data class Missing(val lang: String) : LangNote
    data class Unsure(val lang: String) : LangNote
}

object LangPicker {
    private val all = Languages.packs.flatMap { it.langs }

    /**
     * Picks a language for recorded audio. Returns the choice and a note for the user.
     */
    fun pick(engine: Engine, x: FloatArray, n: Int, choice: LangChoice): Pair<String, LangNote?> {
        if (!choice.auto) return choice.lang to null
        val any = engine.detect(x, n, emptyList()) ?: return choice.lang to LangNote.Unsure(choice.lang)
        val d = engine.detect(x, n, choice.candidates)
        if (any.p >= 0.6f && Languages.resolve(any.lang, all) != null &&
            Languages.resolve(any.lang, choice.candidates) == null && (d == null || d.p < 0.6f)
        ) return choice.lang to LangNote.Missing(any.lang)
        return if (d != null && d.p >= 0.4f) d.lang to LangNote.Detected(d.lang, d.p)
        else choice.lang to LangNote.Unsure(choice.lang)
    }
}

/**
 * A live recognition run. In auto mode it starts in the fallback language, checks the
 * spoken language as speech accumulates and replays the buffered audio if it differs.
 */
class LiveRecognizer(private val engine: Engine, private val choice: LangChoice, private val opt: EngineOptions) : AutoCloseable {
    val transcript = LiveTranscript()
    var lang: String = choice.lang
        private set
    var note: LangNote? = null
        private set
    var detecting: Boolean = choice.auto
        private set

    private var session = engine.session(lang, opt)
    private val buffer = FloatBuf(SAMPLE_RATE * 10)
    private var stage = 0
    private var skipped = 0f
    private var nextCheck = SAMPLE_RATE * 2
    private var confirmed = false

    fun push(x: FloatArray, n: Int = x.size): List<AsrEvent> {
        var events = shift(session.push(x, n))
        transcript.apply(events)
        if (detecting) {
            buffer.add(x, n)
            if (buffer.size >= nextCheck) {
                nextCheck = buffer.size + SAMPLE_RATE
                if (check()) events = listOf(AsrEvent.Replace(transcript.committed.toList()), AsrEvent.Partial(transcript.open, transcript.tail))
            }
        }
        return events
    }

    private fun check(): Boolean {
        val speech = engine.speechSeconds(buffer.data, buffer.size)
        if (buffer.size > SAMPLE_RATE * MAX_BUFFER_S) {
            if (speech < 1f) { skipped += buffer.size / SAMPLE_RATE.toFloat(); buffer.clear(); nextCheck = SAMPLE_RATE * 2; stage = 0; return false }
            return decide()
        }
        if (stage >= STAGES.size || speech < STAGES[stage].first) return false
        while (stage < STAGES.size - 1 && speech >= STAGES[stage + 1].first) stage++
        val threshold = STAGES[stage].second
        stage++
        if (stage == STAGES.size) return decide()
        val d = engine.detect(buffer.data, buffer.size, choice.candidates) ?: return false
        if (d.p < threshold) return false
        confirmed = true
        note = LangNote.Detected(d.lang, d.p)
        val switched = switchTo(d.lang)
        if (speech >= 5f && d.p >= 0.8f) stopDetecting()
        return switched
    }

    private fun decide(): Boolean {
        var switched = false
        if (!confirmed && buffer.size > SAMPLE_RATE / 2) {
            val (l, n) = LangPicker.pick(engine, buffer.data, buffer.size, choice)
            note = n
            switched = switchTo(l)
        }
        stopDetecting()
        return switched
    }

    private fun stopDetecting() { detecting = false; buffer.clear() }

    private fun switchTo(l: String): Boolean {
        if (l == lang) return false
        val next = engine.session(l, opt)
        session.close()
        session = next
        lang = l
        offset = skipped
        transcript.reset()
        val chunk = FloatArray(SAMPLE_RATE)
        var off = 0
        while (off < buffer.size) {
            val n = minOf(chunk.size, buffer.size - off)
            System.arraycopy(buffer.data, off, chunk, 0, n)
            transcript.apply(shift(session.push(chunk, n)))
            off += n
        }
        return true
    }

    fun finish(): List<AsrEvent> {
        val switched = detecting && decide()
        val events = shift(session.finish())
        transcript.apply(events)
        return if (switched) listOf(AsrEvent.Replace(transcript.committed.toList())) else events
    }

    private var offset = 0f

    /** Keeps timestamps aligned with the recording after silence was dropped from the replay buffer. */
    private fun shift(events: List<AsrEvent>): List<AsrEvent> {
        if (offset == 0f) return events
        fun s(w: List<Word>) = w.map { it.copy(start = it.start + offset, end = it.end + offset) }
        return events.map {
            when (it) {
                is AsrEvent.Commit -> AsrEvent.Commit(s(it.words))
                is AsrEvent.Replace -> AsrEvent.Replace(s(it.words))
                is AsrEvent.Partial -> AsrEvent.Partial(s(it.open), s(it.tail))
                is AsrEvent.EndOfTurn -> it.copy(at = it.at + offset)
            }
        }
    }

    override fun close() = session.close()

    private companion object {
        const val MAX_BUFFER_S = 40
        val STAGES = listOf(1.5f to 0.8f, 3f to 0.7f, 6f to 0.6f, 12f to 0.6f)
    }
}
