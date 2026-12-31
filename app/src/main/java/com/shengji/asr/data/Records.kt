package com.shengji.asr.data

import com.shengji.asr.core.AsrJson
import com.shengji.asr.core.Json
import com.shengji.asr.core.Text
import com.shengji.asr.core.Word
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.File
import java.util.UUID

enum class Source(val label: String) { MIC("录音"), FILE("文件"), CAPTION("字幕") }

data class RecordMeta(
    val id: String,
    val title: String,
    val created: Long,
    val source: Source,
    val lang: String,
    val duration: Float,
    val preview: String,
    val media: String? = null,
)

data class Record(val meta: RecordMeta, val words: List<Word>)

/** Transcripts stored as one JSON file each, with a small sidecar for the list. */
class Records(private val dir: File) {
    init { dir.mkdirs() }

    private val _list = MutableStateFlow(scan())
    val list: StateFlow<List<RecordMeta>> = _list

    fun newId(): String = UUID.randomUUID().toString().take(12)
    fun audioFile(id: String) = File(dir, "$id.wav")

    private fun scan(): List<RecordMeta> = dir.listFiles { f -> f.name.endsWith(".meta") }.orEmpty()
        .mapNotNull { f -> runCatching { meta(Json.parse(f.readText())) }.getOrNull() }
        .sortedByDescending { it.created }

    @Suppress("UNCHECKED_CAST")
    private fun meta(v: Any?): RecordMeta {
        val m = v as Map<String, Any?>
        return RecordMeta(
            m["id"] as String, m["title"] as String, (m["created"] as Double).toLong(),
            runCatching { Source.valueOf(m["source"] as String) }.getOrDefault(Source.MIC),
            m["lang"] as String, (m["duration"] as Double).toFloat(), m["preview"] as? String ?: "",
            m["media"] as? String,
        )
    }

    private fun encode(m: RecordMeta) = Json.write(
        mapOf(
            "id" to m.id, "title" to m.title, "created" to m.created, "source" to m.source.name,
            "lang" to m.lang, "duration" to m.duration, "preview" to m.preview, "media" to m.media,
        ),
    )

    fun get(id: String): Record? = runCatching {
        Record(meta(Json.parse(File(dir, "$id.meta").readText())), AsrJson.decode(Json.parse(File(dir, "$id.json").readText())))
    }.getOrNull()

    @Synchronized
    fun save(r: Record): Record {
        val meta = r.meta.copy(preview = Text.render(r.words.take(120)).replace(Regex("\\s*\\n+\\s*"), " ").take(100))
        write(File(dir, "${meta.id}.json"), Json.write(AsrJson.encode(r.words)))
        write(File(dir, "${meta.id}.meta"), encode(meta))
        _list.value = (_list.value.filter { it.id != meta.id } + meta).sortedByDescending { it.created }
        return Record(meta, r.words)
    }

    @Synchronized
    fun delete(id: String) {
        for (ext in listOf("meta", "json", "wav")) File(dir, "$id.$ext").delete()
        _list.value = _list.value.filter { it.id != id }
    }

    private fun write(f: File, s: String) {
        val tmp = File(f.path + ".tmp")
        tmp.writeText(s)
        if (!tmp.renameTo(f)) { f.writeText(s); tmp.delete() }
    }
}
