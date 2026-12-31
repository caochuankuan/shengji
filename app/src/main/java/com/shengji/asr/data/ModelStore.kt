package com.shengji.asr.data

import android.content.Context
import android.net.Uri
import com.shengji.asr.core.LanguagePack
import com.shengji.asr.core.Languages
import com.shengji.asr.engine.Engine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.BufferedInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.GZIPInputStream
import kotlin.coroutines.coroutineContext

sealed interface PackState {
    data class Downloading(val progress: Float) : PackState
    data class Failed(val message: String) : PackState
}

/** Manages model files on disk: bundled ones come from the APK, the rest are downloaded or imported. */
class ModelStore(private val context: Context, private val scope: CoroutineScope) {
    val dir = File(context.filesDir, "models").apply { mkdirs() }
    private val bundled = setOf("${Languages.BUNDLED}.tzf", Engine.VAD, Engine.PARA, Engine.LID)
    private val jobs = ConcurrentHashMap<String, Job>()

    private val _installed = MutableStateFlow(scan())
    val installed: StateFlow<Set<String>> = _installed
    private val _states = MutableStateFlow<Map<String, PackState>>(emptyMap())
    val states: StateFlow<Map<String, PackState>> = _states

    private fun scan(): Set<String> = Languages.packs.filter { it.id == Languages.BUNDLED || File(dir, it.file).exists() }.map { it.id }.toSet()

    /** Copies a bundled model out of the APK on first use. */
    @Synchronized
    fun prepare(name: String) {
        val f = File(dir, name)
        if (f.exists()) return
        if (name !in bundled) throw IOException("语言包尚未下载")
        val tmp = File(dir, "$name.part")
        context.assets.open("models/$name").use { i -> tmp.outputStream().use { i.copyTo(it, 1 shl 16) } }
        if (!tmp.renameTo(f)) throw IOException("无法写入模型文件")
    }

    fun download(pack: LanguagePack) {
        if (jobs[pack.id]?.isActive == true) return
        set(pack.id, PackState.Downloading(0f))
        jobs[pack.id] = scope.launch(Dispatchers.IO) {
            val tmp = File(dir, "${pack.file}.part")
            try {
                var error: Exception? = null
                for (base in SOURCES) {
                    try {
                        fetch("$base/${pack.file}.gz", tmp, pack)
                        error = null
                        break
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        error = e
                        coroutineContext.ensureActive()
                    }
                }
                if (error != null) throw error
                install(tmp, pack)
                set(pack.id, null)
            } catch (e: CancellationException) {
                set(pack.id, null)
                throw e
            } catch (e: Exception) {
                set(pack.id, PackState.Failed("下载失败，请检查网络后重试，或手动导入模型文件"))
            } finally {
                tmp.delete()
            }
        }
    }

    fun cancel(pack: LanguagePack) {
        jobs.remove(pack.id)?.cancel()
        set(pack.id, null)
    }

    private suspend fun fetch(url: String, tmp: File, pack: LanguagePack) {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 12000
        c.readTimeout = 20000
        try {
            if (c.responseCode != 200) throw IOException("HTTP ${c.responseCode}")
            val total = c.contentLengthLong.takeIf { it > 0 } ?: (pack.mb * 1048576L)
            var read = 0L
            var shown = 0f
            val ctx = coroutineContext
            val counting = object : java.io.FilterInputStream(c.inputStream) {
                override fun read(b: ByteArray, off: Int, len: Int): Int {
                    ctx.ensureActive()
                    val n = super.read(b, off, len)
                    if (n > 0) {
                        read += n
                        val p = (read.toFloat() / total).coerceAtMost(1f)
                        if (p - shown >= 0.01f) { shown = p; set(pack.id, PackState.Downloading(p)) }
                    }
                    return n
                }
            }
            unpack(counting, tmp)
        } finally {
            c.disconnect()
        }
    }

    private fun unpack(input: InputStream, tmp: File) {
        val b = BufferedInputStream(input, 1 shl 16)
        b.mark(2)
        val gz = b.read() == 0x1f && b.read() == 0x8b
        b.reset()
        (if (gz) GZIPInputStream(b, 1 shl 16) else b).use { i -> tmp.outputStream().use { i.copyTo(it, 1 shl 16) } }
    }

    private fun install(tmp: File, pack: LanguagePack) {
        val magic = ByteArray(3)
        tmp.inputStream().use { it.read(magic) }
        if (String(magic) != "TZF") throw IOException("不是有效的模型文件")
        if (!tmp.renameTo(File(dir, pack.file))) throw IOException("无法写入模型文件")
        _installed.value = scan()
    }

    /** Imports a user-provided .tzf or .tzf.gz; [identify] reads its languages with the engine. */
    suspend fun import(uri: Uri, identify: suspend (File) -> List<String>): LanguagePack {
        val tmp = File(dir, "import.part")
        try {
            val input = context.contentResolver.openInputStream(uri) ?: throw IOException("无法读取文件")
            input.use { unpack(it, tmp) }
            val langs = identify(tmp).map { it.lowercase().replace('_', '-') }
            val pack = Languages.packs.firstOrNull { p -> p.langs.all { it.lowercase().replace('_', '-') in langs } }
                ?: throw IOException("无法识别这个语言包")
            if (pack.id != Languages.BUNDLED) install(tmp, pack)
            set(pack.id, null)
            return pack
        } finally {
            tmp.delete()
        }
    }

    fun delete(pack: LanguagePack) {
        if (pack.id == Languages.BUNDLED) return
        File(dir, pack.file).delete()
        _installed.value = scan()
    }

    private fun set(id: String, s: PackState?) = _states.update { if (s == null) it - id else it + (id to s) }

    private companion object {
        val SOURCES = listOf(
            "https://raw.githubusercontent.com/dkaraush/tinyasr/c2e03f26442ab2e4b9e14c3919a85eede2f86d84/models",
            "https://huggingface.co/TelegramMessenger/TinyASR/resolve/main/models",
            "https://hf-mirror.com/TelegramMessenger/TinyASR/resolve/main/models",
        )
    }
}
