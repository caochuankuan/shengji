package com.shengji.asr.engine

/** Raw JNI bindings (native/jni.c). Strings travel as UTF-8 bytes. */
object Native {
    init {
        System.loadLibrary("shengji")
    }

    @JvmStatic external fun pinToBigCores(): Int
    @JvmStatic external fun load(asr: ByteArray, vad: ByteArray, para: ByteArray, threads: Int): Long
    @JvmStatic external fun free(m: Long)
    @JvmStatic external fun langs(m: Long): ByteArray
    @JvmStatic external fun sessionNew(m: Long, lang: ByteArray, beam: Int, lowCpu: Boolean, ctx: ByteArray): Long
    @JvmStatic external fun sessionPush(s: Long, pcm: FloatArray, n: Int): ByteArray?
    @JvmStatic external fun sessionFinish(s: Long): ByteArray?
    @JvmStatic external fun sessionFree(s: Long)
    @JvmStatic external fun fileNew(m: Long, lang: ByteArray, beam: Int, ctx: ByteArray): Long
    @JvmStatic external fun filePush(f: Long, pcm: FloatArray, n: Int)
    @JvmStatic external fun fileFinish(f: Long)
    @JvmStatic external fun fileNext(f: Long): ByteArray?
    @JvmStatic external fun filePosition(f: Long): Float
    @JvmStatic external fun fileFree(f: Long)
    @JvmStatic external fun lidLoad(model: ByteArray, vad: ByteArray, threads: Int): Long
    @JvmStatic external fun lidSpeech(m: Long, pcm: FloatArray, n: Int): Int
    @JvmStatic external fun lidDetect(m: Long, pcm: FloatArray, n: Int, candidates: ByteArray): ByteArray?
}
