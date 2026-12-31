package com.shengji.asr.core

/** One recognized unit (a word, or a single CJK character) with times in seconds. */
data class Word(val text: String, val start: Float, val end: Float, val join: Boolean = false) {
    val isBreak: Boolean get() = text.isNotEmpty() && text.all { it == '\n' }
}

sealed interface AsrEvent {
    data class Commit(val words: List<Word>) : AsrEvent
    data class Replace(val words: List<Word>) : AsrEvent
    data class Partial(val open: List<Word>, val tail: List<Word>) : AsrEvent
    data class EndOfTurn(val at: Float, val p: Float) : AsrEvent
}

object AsrJson {
    @Suppress("UNCHECKED_CAST")
    fun words(v: Any?): List<Word> = (v as? List<Any?>).orEmpty().map {
        val m = it as Map<String, Any?>
        Word(
            m["text"] as? String ?: "",
            (m["start"] as? Double)?.toFloat() ?: 0f,
            (m["end"] as? Double)?.toFloat() ?: 0f,
            m["join"] == true,
        )
    }

    fun words(json: String): List<Word> = words(Json.parse(json))

    @Suppress("UNCHECKED_CAST")
    fun events(json: String): List<AsrEvent> {
        if (json.length <= 2) return emptyList()
        return (Json.parse(json) as List<Map<String, Any?>>).mapNotNull { m ->
            when (m["type"]) {
                "commit" -> AsrEvent.Commit(words(m["words"]))
                "replace" -> AsrEvent.Replace(words(m["words"]))
                "partial" -> AsrEvent.Partial(words(m["open"]), words(m["tail"]))
                "eou" -> AsrEvent.EndOfTurn((m["at"] as Double).toFloat(), (m["p"] as Double).toFloat())
                else -> null
            }
        }
    }

    fun encode(words: List<Word>): List<Any> = words.map {
        if (it.join) listOf(it.text, it.start, it.end, 1) else listOf(it.text, it.start, it.end)
    }

    fun decode(v: Any?): List<Word> = (v as? List<*>).orEmpty().map {
        val l = it as List<*>
        Word(l[0] as String, (l[1] as Double).toFloat(), (l[2] as Double).toFloat(), l.size > 3)
    }
}

object Text {
    fun isWide(c: Char): Boolean {
        val x = c.code
        return x in 0x2E80..0x9FFF || x in 0xF900..0xFAFF || x in 0xFF00..0xFFEF ||
            x in 0x3000..0x303F || x in 0x0E00..0x0EFF || x in 0x1000..0x109F || x in 0x1780..0x17FF ||
            x in 0xD840..0xD87F
    }

    /** Whether a space goes between [prev] and [next]. */
    fun needsSpace(prev: Word?, next: Word): Boolean {
        if (prev == null || next.join || next.isBreak || prev.isBreak) return false
        return true
    }

    fun render(words: List<Word>, prev: Word? = null): String {
        val b = StringBuilder()
        var p = prev
        for (w in words) {
            if (needsSpace(p, w)) b.append(' ')
            b.append(w.text)
            p = w
        }
        return b.toString()
    }

    /** Display width: CJK characters count double. */
    fun width(s: String): Int = s.sumOf { if (isWide(it)) 2 else 1 as Int }

    fun isSpaceless(lang: String) = lang.substringBefore('-') in setOf("zh", "yue", "ja", "th", "lo", "my", "km")

    fun clock(seconds: Float): String {
        val t = seconds.toInt().coerceAtLeast(0)
        val h = t / 3600
        val m = t % 3600 / 60
        val s = t % 60
        return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%02d:%02d".format(m, s)
    }
}

/** Accumulates live events into final text plus the still-changing tail. */
class LiveTranscript {
    val committed = ArrayList<Word>()
    var open: List<Word> = emptyList()
        private set
    var tail: List<Word> = emptyList()
        private set

    val partial: List<Word> get() = if (open.isEmpty()) tail else if (tail.isEmpty()) open else open + tail
    val isEmpty: Boolean get() = committed.isEmpty() && open.isEmpty() && tail.isEmpty()

    fun apply(events: List<AsrEvent>) {
        for (e in events) when (e) {
            is AsrEvent.Commit -> { committed.addAll(e.words); open = emptyList(); tail = emptyList() }
            is AsrEvent.Replace -> { committed.clear(); committed.addAll(e.words); open = emptyList(); tail = emptyList() }
            is AsrEvent.Partial -> { open = e.open; tail = e.tail }
            is AsrEvent.EndOfTurn -> {}
        }
    }

    fun reset() { committed.clear(); open = emptyList(); tail = emptyList() }
}
