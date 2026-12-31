package com.shengji.asr.core

import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

const val SAMPLE_RATE = 16000

object Pcm {
    fun toFloat(src: ShortArray, n: Int = src.size) = FloatArray(n) { src[it] / 32768f }

    /** 0..1 loudness for meters. */
    fun level(x: FloatArray, n: Int = x.size): Float {
        if (n == 0) return 0f
        var e = 0.0
        for (i in 0 until n) e += x[i] * x[i]
        val db = 20 * log10(sqrt(e / n) + 1e-9)
        return ((db + 60) / 50).toFloat().coerceIn(0f, 1f)
    }
}

/** Growable float buffer. */
class FloatBuf(cap: Int = SAMPLE_RATE) {
    var data = FloatArray(cap.coerceAtLeast(16))
        private set
    var size = 0
        private set

    fun add(x: FloatArray, n: Int = x.size) {
        ensure(size + n)
        System.arraycopy(x, 0, data, size, n)
        size += n
    }

    fun add(v: Float) { ensure(size + 1); data[size++] = v }
    fun clear() { size = 0 }
    fun toArray(): FloatArray = data.copyOf(size)

    private fun ensure(n: Int) {
        if (n > data.size) data = data.copyOf(maxOf(n, data.size * 2))
    }
}

/** Streaming windowed-sinc resampler to 16 kHz mono. */
class Resampler(private val inRate: Int, private val outRate: Int = SAMPLE_RATE) {
    private val step = inRate.toDouble() / outRate
    private val cutoff = min(1.0, outRate.toDouble() / inRate) * 0.92
    private val half = ceil(8 / cutoff).toInt().coerceAtMost(128)
    private val phases = 256
    private val table: Array<FloatArray> = if (inRate == outRate) emptyArray() else Array(phases) { ph ->
        val frac = ph.toDouble() / phases
        val k = DoubleArray(2 * half) { j ->
            val d = (j - half + 1) - frac
            val x = d * cutoff
            val sinc = if (kotlin.math.abs(x) < 1e-9) 1.0 else sin(PI * x) / (PI * x)
            val w = 0.5 + 0.5 * cos(PI * (d / half).coerceIn(-1.0, 1.0))
            sinc * w
        }
        val sum = k.sum()
        FloatArray(k.size) { (k[it] / sum).toFloat() }
    }
    private var buf = FloatArray(0)
    private var len = 0
    private var pos = 0.0

    init {
        if (inRate != outRate) { buf = FloatArray(half * 4 + 4096); len = half; pos = half.toDouble() }
    }

    fun process(input: FloatArray, n: Int, out: FloatBuf) {
        if (inRate == outRate) { out.add(input, n); return }
        if (len + n > buf.size) buf = buf.copyOf(maxOf(len + n, buf.size * 2))
        System.arraycopy(input, 0, buf, len, n)
        len += n
        while (pos + half < len) {
            val i = floor(pos).toInt()
            val k = table[((pos - i) * phases).toInt().coerceIn(0, phases - 1)]
            val base = i - half + 1
            var acc = 0f
            for (j in k.indices) acc += buf[base + j] * k[j]
            out.add(acc.coerceIn(-1f, 1f))
            pos += step
        }
        val drop = (floor(pos).toInt() - half).coerceIn(0, len)
        if (drop > 0) {
            System.arraycopy(buf, drop, buf, 0, len - drop)
            len -= drop
            pos -= drop
        }
    }

    fun flush(out: FloatBuf) {
        if (inRate != outRate) process(FloatArray(half), half, out)
    }
}

/** Writes 16 kHz mono 16-bit WAV incrementally. */
class WavWriter(val file: File) : AutoCloseable {
    private val raf = RandomAccessFile(file, "rw").apply { setLength(0); write(header(0)) }
    private var bytes = 0L
    private var scratch = ByteArray(0)
    val seconds: Float get() = bytes / 2f / SAMPLE_RATE

    fun write(x: FloatArray, n: Int = x.size) {
        if (scratch.size < n * 2) scratch = ByteArray(n * 2)
        for (i in 0 until n) {
            val v = (x[i].coerceIn(-1f, 1f) * 32767f).toInt()
            scratch[2 * i] = v.toByte()
            scratch[2 * i + 1] = (v shr 8).toByte()
        }
        raf.write(scratch, 0, n * 2)
        bytes += n * 2
    }

    override fun close() {
        raf.seek(0)
        raf.write(header(bytes))
        raf.close()
    }

    companion object {
        fun header(dataBytes: Long): ByteArray = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray()); putInt((36 + dataBytes).toInt()); put("WAVE".toByteArray())
            put("fmt ".toByteArray()); putInt(16); putShort(1); putShort(1)
            putInt(SAMPLE_RATE); putInt(SAMPLE_RATE * 2); putShort(2); putShort(16)
            put("data".toByteArray()); putInt(dataBytes.toInt())
        }.array()
    }
}
