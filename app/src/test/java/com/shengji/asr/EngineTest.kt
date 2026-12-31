package com.shengji.asr

import com.shengji.asr.core.*
import com.shengji.asr.engine.*
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files

/**
 * Runs the real engine through JNI. Needs `scripts/build-native.sh host` and
 * SHENGJI_TEST_AUDIO pointing at a folder with 16 kHz mono zh.wav (and optionally en.wav).
 */
class EngineTest {
    private val audio = File(System.getProperty("shengji.audio").orEmpty())
    private val extra = System.getProperty("shengji.extra").orEmpty()
    private lateinit var engine: Engine

    @Before fun setUp() {
        assumeTrue(File("../native/build/host/libshengji.so").exists() && File(audio, "zh.wav").exists())
        val dir = Files.createTempDirectory("models").toFile()
        for (src in listOfNotNull(File(System.getProperty("shengji.models")!!), extra.takeIf { it.isNotEmpty() }?.let(::File))) {
            src.listFiles()?.forEach { f ->
                val dst = File(dir, f.name)
                if (!dst.exists()) Files.createSymbolicLink(dst.toPath(), f.absoluteFile.toPath())
            }
        }
        engine = Engine(dir)
    }

    private fun wav(name: String): FloatArray {
        val b = File(audio, name).readBytes()
        var i = 12
        val bb = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN)
        while (String(b, i, 4) != "data") i += 8 + bb.getInt(i + 4)
        val n = bb.getInt(i + 4) / 2
        return FloatArray(n) { bb.getShort(i + 8 + it * 2) / 32768f }
    }

    private fun feed(r: LiveRecognizer, x: FloatArray, mirror: LiveTranscript) {
        var i = 0
        while (i < x.size) {
            val n = minOf(1600, x.size - i)
            mirror.apply(r.push(x.copyOfRange(i, i + n), n)); i += n
        }
        mirror.apply(r.finish())
    }

    @Test fun fileAndLive() {
        val x = wav("zh.wav")
        val words = engine.file("zh-Hans", EngineOptions()).use { j ->
            val out = ArrayList<Word>()
            var i = 0
            while (i < x.size) { val n = minOf(16000, x.size - i); out += j.push(x.copyOfRange(i, i + n), n); i += n }
            out + j.finish()
        }
        val text = Text.render(words)
        println("FILE: $text\n${words.take(8)}\n${Subtitles.export(ExportFormat.SRT, words, 40, false)}")
        assertTrue(text, text.contains("天气"))
        assertTrue(words.zipWithNext().all { (a, b) -> b.start >= a.start - 0.05f })

        LiveRecognizer(engine, LangChoice("zh-Hant"), EngineOptions(hotwords = "会议室")).use { r ->
            val m = LiveTranscript()
            feed(r, x, m)
            println("LIVE: ${Text.render(m.committed)}")
            assertTrue(Text.render(m.committed).contains("天氣"))
            assertEquals(r.transcript.committed, m.committed)
        }
        engine.trim()
    }

    @Test fun chineseHotwords() {
        val x = wav("zh.wav")
        // A homophone of 离线 in the middle of a sentence, listed after other entries.
        val opt = EngineOptions(hotwords = "张三，李四、离县")
        val plain = Text.render(engine.file("zh-Hans", EngineOptions()).use { j -> j.push(x) + j.finish() })
        assertTrue(plain, plain.contains("离线"))
        val biased = Text.render(engine.file("zh-Hans", opt).use { j -> j.push(x) + j.finish() })
        assertTrue(biased, biased.contains("离县"))
        LiveRecognizer(engine, LangChoice("zh-Hans"), opt).use { r ->
            val m = LiveTranscript()
            feed(r, x, m)
            val live = Text.render(m.committed)
            assertTrue(live, live.contains("离县"))
        }
        engine.trim()
    }

    @Test fun autoDetect() {
        assumeTrue(File(extra, "en-ru-uk.tzf").exists() && File(audio, "en.wav").exists())
        val c = listOf("zh-Hans", "en", "ru", "uk")
        val en = wav("en.wav")
        assertEquals("en", LangPicker.pick(engine, en, en.size, LangChoice("zh-Hans", c)).first)
        val miss = LangPicker.pick(engine, en, en.size, LangChoice("zh-Hans", listOf("zh-Hans")))
        assertEquals(LangNote.Missing("en"), miss.second)
        LiveRecognizer(engine, LangChoice("zh-Hans", c), EngineOptions()).use { r ->
            val m = LiveTranscript()
            feed(r, en, m)
            println("AUTO: ${r.lang} ${r.note} ${Text.render(m.committed)}")
            assertEquals("en", r.lang)
            assertEquals(r.transcript.committed, m.committed)
        }
        engine.trim()
    }

    @Test fun longTextParagraphs() {
        val x = wav("zh.wav")
        val words = engine.file("zh-Hans", EngineOptions(beam = 1)).use { j ->
            val out = ArrayList<Word>()
            repeat(10) { out += j.push(x); out += j.push(FloatArray(16000)) }
            out + j.finish()
        }
        println("LONG: ${Text.render(words).take(400)}\nbreaks=${words.count { it.isBreak }} segs=${Segments.split(words).size}")
        assertTrue(Segments.split(words).size > 5)
        engine.trim()
    }
}
