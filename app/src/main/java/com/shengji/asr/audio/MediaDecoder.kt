package com.shengji.asr.audio

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.os.Build
import com.shengji.asr.core.FloatBuf
import com.shengji.asr.core.Resampler
import com.shengji.asr.core.SAMPLE_RATE
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Streams the audio track of any media file Android can decode as 16 kHz mono chunks. */
object MediaDecoder {
    /**
     * [onChunk] receives about one second at a time and returns false to stop early.
     * Returns the media duration in seconds (0 if unknown).
     */
    fun decode(context: Context, uri: Uri, onDuration: (Float) -> Unit = {}, onChunk: (FloatArray, Int) -> Boolean) {
        decodeRaw(context, uri, onDuration) { x, n ->
            try { onChunk(x, n) } catch (e: Throwable) { throw SinkError(e) }
        }
    }

    private class SinkError(cause: Throwable) : Exception(cause)

    private fun decodeRaw(context: Context, uri: Uri, onDuration: (Float) -> Unit, onChunk: (FloatArray, Int) -> Boolean) {
        val ex = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            try { ex.setDataSource(context, uri, null) } catch (e: Exception) { throw IOException("无法打开这个文件", e) }
            val track = (0 until ex.trackCount).firstOrNull { ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true }
                ?: throw IOException("这个文件里没有可识别的音轨")
            ex.selectTrack(track)
            val fmt = ex.getTrackFormat(track)
            onDuration(if (fmt.containsKey(MediaFormat.KEY_DURATION)) fmt.getLong(MediaFormat.KEY_DURATION) / 1e6f else 0f)
            val mime = fmt.getString(MediaFormat.KEY_MIME)!!
            codec = try { MediaCodec.createDecoderByType(mime) } catch (e: Exception) { throw IOException("手机不支持解码这种格式（$mime）", e) }
            codec.configure(fmt, null, null, 0)
            codec.start()

            var rate = fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var channels = fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            var encoding = AudioFormat.ENCODING_PCM_16BIT
            var resampler = Resampler(rate)
            val out = FloatBuf(SAMPLE_RATE * 2)
            var mono = FloatArray(4096)
            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var idle = 0

            while (true) {
                if (!inputDone) {
                    val i = codec.dequeueInputBuffer(5000)
                    if (i >= 0) {
                        val n = ex.readSampleData(codec.getInputBuffer(i)!!, 0)
                        if (n < 0) {
                            codec.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            codec.queueInputBuffer(i, 0, n, ex.sampleTime, 0)
                            ex.advance()
                        }
                    }
                }
                val o = codec.dequeueOutputBuffer(info, 5000)
                if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    val f = codec.outputFormat
                    val r = f.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                    channels = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                    if (f.containsKey(MediaFormat.KEY_PCM_ENCODING)) encoding = f.getInteger(MediaFormat.KEY_PCM_ENCODING)
                    if (r != rate) { resampler.flush(out); rate = r; resampler = Resampler(rate) }
                } else if (o >= 0) {
                    idle = 0
                    if (info.size > 0) {
                        val b = codec.getOutputBuffer(o)!!
                        b.position(info.offset); b.limit(info.offset + info.size)
                        b.order(ByteOrder.nativeOrder())
                        val frames = info.size / (bytesPer(encoding) * channels)
                        if (mono.size < frames) mono = FloatArray(frames)
                        downmix(b, encoding, channels, frames, mono)
                        resampler.process(mono, frames, out)
                    }
                    codec.releaseOutputBuffer(o, false)
                    if (out.size >= SAMPLE_RATE) {
                        if (!onChunk(out.data, out.size)) return
                        out.clear()
                    }
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                } else if (inputDone && ++idle > 600) break
            }
            resampler.flush(out)
            if (out.size > 0) onChunk(out.data, out.size)
        } catch (e: SinkError) {
            throw e.cause!!
        } catch (e: IllegalStateException) {
            throw IOException("解码失败，文件可能已损坏", e)
        } catch (e: IllegalArgumentException) {
            throw IOException("手机不支持解码这种格式", e)
        } finally {
            codec?.let { runCatching { it.stop() }; it.release() }
            ex.release()
        }
    }

    private fun bytesPer(enc: Int) = when (enc) {
        AudioFormat.ENCODING_PCM_FLOAT -> 4
        AudioFormat.ENCODING_PCM_8BIT -> 1
        AudioFormat.ENCODING_PCM_24BIT_PACKED -> 3
        AudioFormat.ENCODING_PCM_32BIT -> 4
        else -> 2
    }

    private fun downmix(b: ByteBuffer, enc: Int, ch: Int, frames: Int, out: FloatArray) {
        if (enc == AudioFormat.ENCODING_PCM_16BIT) {
            val s = b.asShortBuffer()
            for (i in 0 until frames) {
                var acc = 0
                for (c in 0 until ch) acc += s.get()
                out[i] = acc / (32768f * ch)
            }
            return
        }
        for (i in 0 until frames) {
            var acc = 0f
            for (c in 0 until ch) acc += when (enc) {
                AudioFormat.ENCODING_PCM_FLOAT -> b.float
                AudioFormat.ENCODING_PCM_8BIT -> ((b.get().toInt() and 0xff) - 128) / 128f
                AudioFormat.ENCODING_PCM_24BIT_PACKED -> {
                    val v = (b.get().toInt() and 0xff) or ((b.get().toInt() and 0xff) shl 8) or (b.get().toInt() shl 16)
                    v / 8388608f
                }
                else -> if (Build.VERSION.SDK_INT >= 31 && enc == AudioFormat.ENCODING_PCM_32BIT) b.int / 2147483648f else b.short / 32768f
            }
            out[i] = (acc / ch).coerceIn(-1f, 1f)
        }
    }
}
