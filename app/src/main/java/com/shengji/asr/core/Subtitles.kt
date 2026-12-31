package com.shengji.asr.core

import java.util.Locale
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToLong

data class Cue(val start: Float, val end: Float, val text: String)

enum class ExportFormat(val ext: String, val mime: String, val label: String) {
    TXT("txt", "text/plain", "纯文本 (.txt)"),
    SRT("srt", "application/x-subrip", "SRT 字幕 (.srt)"),
    VTT("vtt", "text/vtt", "WebVTT 字幕 (.vtt)"),
    LRC("lrc", "text/plain", "LRC 歌词 (.lrc)"),
}

object Subtitles {
    private const val SENTENCE_END = "。！？.!?…؟۔।။።"
    private const val CLAUSE_END = "，、；：,;:،؛"
    private const val CLOSERS = "\"'”’」』）)»"

    private fun lastMark(s: String): Char? = s.trimEnd().trimEnd { it in CLOSERS }.lastOrNull()

    /**
     * Splits timed words into readable cues. [maxWidth] is in half-width columns
     * (a CJK character takes two).
     */
    fun cues(words: List<Word>, maxWidth: Int = 44, maxSeconds: Float = 7f, gap: Float = 1f): List<Cue> {
        val out = ArrayList<Cue>()
        val sentence = ArrayList<Word>()

        fun emit(part: List<Word>) {
            val text = Text.render(part).trim()
            if (text.isNotEmpty()) out.add(Cue(part.first().start, max(part.last().end, part.first().start), text))
        }

        fun fits(part: List<Word>) = width(part) <= maxWidth && part.last().end - part.first().start <= maxSeconds

        fun flush() {
            if (sentence.isEmpty()) return
            if (fits(sentence)) emit(sentence) else {
                // Pack whole clauses into cues; split clauses that are too long on their own.
                var cur = ArrayList<Word>()
                var from = 0
                for (i in sentence.indices) {
                    val mark = lastMark(sentence[i].text)
                    if (i < sentence.size - 1 && (mark == null || mark !in CLAUSE_END)) continue
                    val clause = sentence.subList(from, i + 1)
                    from = i + 1
                    if (cur.isNotEmpty() && fits(cur + clause)) { cur.addAll(clause); continue }
                    if (cur.isNotEmpty()) { emit(cur); cur = ArrayList() }
                    if (fits(clause)) cur.addAll(clause) else splitEvenly(clause, maxWidth, maxSeconds).forEach(::emit)
                }
                if (cur.isNotEmpty()) emit(cur)
            }
            sentence.clear()
        }

        for (w in words) {
            if (w.isBreak) { flush(); continue }
            if (w.text.isBlank()) continue
            if (sentence.isNotEmpty() && w.start - sentence.last().end >= gap) flush()
            sentence.add(w)
            val mark = lastMark(w.text)
            if (mark != null && mark in SENTENCE_END && width(sentence) >= maxWidth / 4) flush()
        }
        flush()

        // Keep each cue on screen briefly without overlapping the next one.
        return out.mapIndexed { i, c ->
            val next = out.getOrNull(i + 1)?.start ?: Float.MAX_VALUE
            val end = min(max(c.end, c.start + 0.8f), max(next, c.start + 0.05f))
            c.copy(end = end)
        }
    }

    private fun width(part: List<Word>) = Text.width(Text.render(part))

    private fun splitEvenly(part: List<Word>, maxWidth: Int, maxSeconds: Float): List<List<Word>> {
        val total = width(part)
        val secs = part.last().end - part.first().start
        val n = max(kotlin.math.ceil(total / maxWidth.toFloat()).toInt(), kotlin.math.ceil(secs / maxSeconds).toInt())
            .coerceIn(1, part.size)
        val out = ArrayList<List<Word>>()
        var from = 0
        var acc = 0
        for (i in part.indices) {
            acc += Text.width(part[i].text) + if (part[i].join || i == 0) 0 else 1
            val target = total.toFloat() * (out.size + 1) / n
            if (out.size < n - 1 && acc >= target && i < part.size - 1) {
                out.add(part.subList(from, i + 1)); from = i + 1
            }
        }
        out.add(part.subList(from, part.size))
        return out
    }

    /** Removes trailing commas and full stops, the usual style for on-screen subtitles. */
    fun tidy(text: String): String {
        val t = text.trim()
        return if (t.endsWith("...") || t.endsWith("…")) t else t.trimEnd('。', '，', '、', ',', '.', '；', ';').ifEmpty { t }
    }

    private fun stamp(t: Float, sep: Char): String {
        val ms = (t.coerceAtLeast(0f) * 1000.0).roundToLong()
        return String.format(Locale.US, "%02d:%02d:%02d%c%03d", ms / 3600000, ms / 60000 % 60, ms / 1000 % 60, sep, ms % 1000)
    }

    fun srt(cues: List<Cue>): String = buildString {
        cues.forEachIndexed { i, c ->
            append(i + 1).append('\n')
            append(stamp(c.start, ',')).append(" --> ").append(stamp(c.end, ',')).append('\n')
            append(c.text).append("\n\n")
        }
    }

    fun vtt(cues: List<Cue>): String = buildString {
        append("WEBVTT\n\n")
        for (c in cues) {
            append(stamp(c.start, '.')).append(" --> ").append(stamp(c.end, '.')).append('\n')
            append(c.text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")).append("\n\n")
        }
    }

    fun lrc(cues: List<Cue>): String = buildString {
        for (c in cues) {
            val cs = (c.start.coerceAtLeast(0f) * 100.0).roundToLong()
            append(String.format(Locale.US, "[%02d:%02d.%02d]", cs / 6000, cs / 100 % 60, cs % 100))
            append(c.text).append('\n')
        }
    }

    fun export(format: ExportFormat, words: List<Word>, maxWidth: Int, tidy: Boolean): String {
        if (format == ExportFormat.TXT) return Text.render(words).trim() + "\n"
        val c = cues(words, maxWidth).map { if (tidy) it.copy(text = tidy(it.text)) else it }
        return when (format) {
            ExportFormat.SRT -> srt(c)
            ExportFormat.VTT -> vtt(c)
            ExportFormat.LRC -> lrc(c)
            ExportFormat.TXT -> ""
        }
    }

    /**
     * Replaces the words of one cue with edited text, spreading the new units evenly
     * over the cue's time span.
     */
    fun retime(text: String, start: Float, end: Float, joinFirst: Boolean): List<Word> {
        val units = ArrayList<Pair<String, Boolean>>()
        val b = StringBuilder()
        var space = false
        fun push(s: String) {
            val prev = units.lastOrNull()?.first
            val join = if (prev == null) joinFirst else !space && (isWide(prev.last()) || isWide(s.first()))
            units.add(s to join)
            space = false
        }
        fun flush() { if (b.isNotEmpty()) { push(b.toString()); b.clear() } }
        var i = 0
        while (i < text.length) {
            val c = text[i]
            val len = if (Character.isHighSurrogate(c) && i + 1 < text.length) 2 else 1
            when {
                c.isWhitespace() -> { flush(); space = true }
                isWide(c) -> {
                    flush()
                    if (!Character.isLetterOrDigit(c) && len == 1 && units.isNotEmpty() && !space) {
                        val (p, j) = units.removeAt(units.size - 1)
                        units.add(p + c to j)
                    } else push(text.substring(i, i + len))
                }
                else -> b.append(text, i, i + len)
            }
            i += len
        }
        flush()
        val step = (end - start).coerceAtLeast(0f) / max(1, units.size)
        return units.mapIndexed { k, (s, j) -> Word(s, start + k * step, start + (k + 1) * step, j) }
    }

    private fun isWide(c: Char) = Text.isWide(c)
}

/** A block of the transcript shown as one row, with the index range of its words. */
data class Segment(val from: Int, val to: Int, val start: Float, val end: Float, val text: String, val paragraph: Boolean)

object Segments {
    fun split(words: List<Word>, maxWidth: Int = 160): List<Segment> {
        val out = ArrayList<Segment>()
        var from = 0
        var width = 0
        var para = false
        fun close(to: Int, nextPara: Boolean) {
            if (to > from) {
                val part = words.subList(from, to)
                out.add(Segment(from, to, part.first().start, part.last().end, Text.render(part), para))
                para = nextPara
            } else if (nextPara) para = true
            width = 0
        }
        for (i in words.indices) {
            val w = words[i]
            if (w.isBreak) { close(i, true); from = i + 1; continue }
            if (i > from && w.start - words[i - 1].end > 2f) { close(i, false); from = i }
            width += Text.width(w.text) + if (w.join) 0 else 1
            val last = w.text.lastOrNull() ?: ' '
            if ((width > maxWidth / 2 && last in "。！？.!?") || width > maxWidth) { close(i + 1, false); from = i + 1 }
        }
        close(words.size, false)
        return out
    }

    fun replace(words: List<Word>, seg: Segment, text: String): List<Word> {
        val first = words[seg.from]
        val repl = Subtitles.retime(text.trim(), seg.start, seg.end, first.join)
        return words.subList(0, seg.from) + repl + words.subList(seg.to, words.size)
    }
}
