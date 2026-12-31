package com.shengji.asr.audio

import android.annotation.SuppressLint
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.projection.MediaProjection
import android.os.Build
import androidx.annotation.RequiresApi
import com.shengji.asr.core.Pcm
import com.shengji.asr.core.SAMPLE_RATE
import java.io.IOException

/** A blocking source of 16 kHz mono audio. */
interface AudioSource : AutoCloseable {
    /** Returns the next chunk, or null when the source has ended. */
    fun read(): FloatArray?
}

class RecordSource private constructor(private val rec: AudioRecord) : AudioSource {
    private val buf = ShortArray(SAMPLE_RATE / 10)

    override fun read(): FloatArray? {
        val n = rec.read(buf, 0, buf.size)
        if (n < 0) throw IOException("录音中断（$n）")
        return Pcm.toFloat(buf, n)
    }

    override fun close() {
        runCatching { rec.stop() }
        rec.release()
    }

    companion object {
        private fun bufferSize() = maxOf(
            AudioRecord.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT) * 2,
            SAMPLE_RATE * 2,
        )

        private fun start(rec: AudioRecord): RecordSource {
            if (rec.state != AudioRecord.STATE_INITIALIZED) { rec.release(); throw IOException("无法打开麦克风") }
            rec.startRecording()
            if (rec.recordingState != AudioRecord.RECORDSTATE_RECORDING) { rec.release(); throw IOException("麦克风正被其他应用占用") }
            return RecordSource(rec)
        }

        @SuppressLint("MissingPermission")
        fun mic(): AudioSource = start(
            AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, bufferSize()),
        )

        @SuppressLint("MissingPermission")
        @RequiresApi(Build.VERSION_CODES.Q)
        fun playback(projection: MediaProjection): AudioSource {
            val cfg = AudioPlaybackCaptureConfiguration.Builder(projection)
                .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                .addMatchingUsage(AudioAttributes.USAGE_GAME)
                .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
                .build()
            val fmt = AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(SAMPLE_RATE).setChannelMask(AudioFormat.CHANNEL_IN_MONO).build()
            return start(AudioRecord.Builder().setAudioFormat(fmt).setBufferSizeInBytes(bufferSize()).setAudioPlaybackCaptureConfig(cfg).build())
        }
    }
}
