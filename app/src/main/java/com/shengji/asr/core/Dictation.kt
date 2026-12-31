package com.shengji.asr.core

/** Target of dictated text (an InputConnection on Android). */
interface TextSink {
    fun compose(text: String)
    fun commit(text: String)
}

/**
 * Turns live events into edits of a text field: final words are committed,
 * tentative words are shown as composing text.
 */
class Dictation(private val sink: TextSink, private val holdUntilFinal: Boolean, before: Char?) {
    private val t = LiveTranscript()
    private var sent = 0
    private var prev: Word? = null
    private var lead = before != null && before.code < 0x250 && (before.isLetterOrDigit() || before in ".,!?;:")
    private var composing = false

    val hasText: Boolean get() = !t.isEmpty
    val hasPartial: Boolean get() = t.partial.isNotEmpty()

    private fun piece(words: List<Word>): String {
        if (words.isEmpty()) return ""
        val body = Text.render(words, prev).replace('\n', ' ')
        val first = words.first()
        val space = prev == null && lead && !first.join && first.text.firstOrNull()?.let { !Text.isWide(it) } == true
        return if (space) " $body" else body
    }

    fun apply(events: List<AsrEvent>, hold: Boolean = holdUntilFinal) {
        t.apply(events)
        if (events.any { it is AsrEvent.Replace } && sent > 0) sent = t.committed.size
        if (!hold && t.committed.size > sent) {
            val w = t.committed.subList(sent, t.committed.size).toList()
            sink.commit(piece(w))
            prev = w.last()
            sent = t.committed.size
            composing = false
        }
        val pending = t.committed.subList(sent, t.committed.size) + t.partial
        if (pending.isNotEmpty()) {
            sink.compose(piece(pending)); composing = true
        } else if (composing) {
            sink.commit(""); composing = false
        }
    }

    fun finish() {
        apply(listOf(AsrEvent.Partial(emptyList(), emptyList())), hold = false)
    }
}

/** Decides when a dictation has ended, measured in seconds of audio. */
class AutoStop {
    private var now = 0f
    private var lastVoice = 0f
    private var turnEnded = false

    fun onEvents(events: List<AsrEvent>) {
        for (e in events) when (e) {
            is AsrEvent.EndOfTurn -> if (e.p > 0.5f) turnEnded = true
            is AsrEvent.Partial -> if (e.open.isNotEmpty() || e.tail.isNotEmpty()) { lastVoice = now; turnEnded = false }
            is AsrEvent.Commit -> lastVoice = now
            is AsrEvent.Replace -> {}
        }
    }

    /** Returns true when listening should stop. */
    fun onAudio(level: Float, seconds: Float, hasText: Boolean, hasPartial: Boolean): Boolean {
        now = seconds
        if (hasPartial && level > 0.45f) lastVoice = now
        val quiet = now - lastVoice
        return when {
            !hasText -> quiet > 10f
            turnEnded && !hasPartial -> quiet > 1.2f
            else -> quiet > 4f
        }
    }
}
