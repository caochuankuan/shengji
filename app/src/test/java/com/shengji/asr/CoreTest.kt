package com.shengji.asr

import com.shengji.asr.core.*
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt

class CoreTest {
    private fun zh(s: String, t0: Float = 0f): List<Word> {
        val out = ArrayList<Word>()
        var t = t0
        for (c in s) {
            if (c in "，。！？") { val l = out.removeAt(out.size - 1); out.add(l.copy(text = l.text + c)); continue }
            out.add(Word(c.toString(), t, t + 0.2f, true)); t += 0.2f
        }
        return out
    }

    @Test fun jsonRoundTrip() {
        val v = mapOf("a" to "引\"号\\n\n😀", "b" to listOf(1.5, true, null))
        assertEquals(v, Json.parse(Json.write(v)))
        val ev = AsrJson.events("""[{"type":"commit","words":[{"text":"你","start":0.10,"end":0.30,"join":true}]},{"type":"eou","at":1.00,"p":0.900}]""")
        assertEquals(Word("你", 0.1f, 0.3f, true), (ev[0] as AsrEvent.Commit).words[0])
        assertEquals(AsrEvent.EndOfTurn(1f, 0.9f), ev[1])
    }

    @Test fun liveTranscript() {
        val t = LiveTranscript()
        val a = Word("Hello", 0f, 1f); val b = Word("world", 1f, 2f)
        t.apply(listOf(AsrEvent.Partial(listOf(a), listOf(b))))
        assertEquals("Hello world", Text.render(t.partial))
        t.apply(listOf(AsrEvent.Commit(listOf(a))))
        assertTrue(t.partial.isEmpty())
        t.apply(listOf(AsrEvent.Replace(listOf(a, b))))
        assertEquals("Hello world", Text.render(t.committed))
    }

    @Test fun subtitles() {
        val w = zh("今天天气很好，我们一起去公园散步吧。明天如果下雨的话我们就待在家里看电影然后一起做晚饭吃。")
        val cues = Subtitles.cues(w, 40)
        assertTrue(cues.size >= 2)
        assertTrue(cues.all { Text.width(it.text) <= 42 })
        assertEquals(Text.render(w), cues.joinToString("") { it.text })
        for (i in 1 until cues.size) assertTrue(cues[i].start >= cues[i - 1].end - 0.001f)
        val srt = Subtitles.srt(listOf(Cue(3661.5f, 3662.25f, "你好")))
        assertEquals("1\n01:01:01,500 --> 01:01:02,250\n你好\n\n", srt)
        assertTrue(Subtitles.vtt(cues).startsWith("WEBVTT\n\n00:00:00.000 --> "))
        assertTrue(Subtitles.lrc(cues).startsWith("[00:00.00]"))
        assertEquals("你好", Subtitles.tidy("你好。"))
    }

    @Test fun segmentsAndEdit() {
        val w = zh("第一段。") + Word("\n\n", 1f, 1f, true) + zh("第二段。", 2f)
        val s = Segments.split(w)
        assertEquals(2, s.size)
        assertTrue(s[1].paragraph)
        val e = Segments.replace(w, s[1], "改成 Android 应用。")
        assertEquals("第一段。\n\n改成 Android 应用。", Text.render(e))
        assertEquals("hello there", Text.render(Subtitles.retime("hello  there", 0f, 1f, false)))
    }

    @Test fun languages() {
        assertEquals("zh", Languages.packOf("zh-Hant")?.id)
        val c = Languages.candidates(listOf("zh", "en-ru-uk"), mapOf("zh" to "zh-Hant"))
        assertEquals(listOf("zh-Hant", "en", "ru", "uk"), c)
        assertEquals("zh-Hant", Languages.resolve("zh", c))
        assertEquals(Languages.packs.size, Languages.packs.map { it.id }.toSet().size)
    }

    @Test fun resampler() {
        for (rate in listOf(8000, 22050, 44100, 48000)) {
            val x = FloatArray(rate) { (0.5 * sin(2 * PI * 440 * it / rate)).toFloat() }
            val r = Resampler(rate)
            val out = FloatBuf()
            var i = 0
            while (i < x.size) { val n = minOf(1000, x.size - i); r.process(x.copyOfRange(i, i + n), n, out); i += n }
            r.flush(out)
            assertTrue("len ${out.size}", abs(out.size - 16000) < 40)
            val rms = sqrt((2000 until 14000).sumOf { (out.data[it] * out.data[it]).toDouble() } / 12000)
            assertEquals(0.3535, rms, 0.01)
        }
        // 12 kHz content at 48 kHz must be filtered out.
        val x = FloatArray(48000) { (0.5 * sin(2 * PI * 12000 * it / 48000)).toFloat() }
        val out = FloatBuf()
        Resampler(48000).process(x, x.size, out)
        val rms = sqrt((2000 until 14000).sumOf { (out.data[it] * out.data[it]).toDouble() } / 12000)
        assertTrue(rms < 0.01)
    }
}
