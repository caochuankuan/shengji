package com.shengji.asr.data

import android.content.Context
import com.shengji.asr.core.Languages
import com.shengji.asr.engine.EngineOptions
import com.shengji.asr.engine.LangChoice
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

data class Prefs(
    val lang: String = Languages.DEFAULT,
    val lastLang: String = Languages.DEFAULT,
    val variants: Map<String, String> = emptyMap(),
    val accurate: Boolean = true,
    val lowCpu: Boolean = false,
    val paragraphs: Boolean = true,
    val hotwords: String = "",
    val keepAudio: Boolean = true,
    val cueWidth: Int = 40,
    val tidyCues: Boolean = false,
    val imeAutoStart: Boolean = true,
    val imeAutoStop: Boolean = true,
    val captionSize: Int = 20,
    val captionOpacity: Float = 0.75f,
    val captionLines: Int = 3,
    val saveCaptions: Boolean = true,
) {
    fun engine(paragraphs: Boolean = this.paragraphs) =
        EngineOptions(beam = if (accurate) 4 else 1, lowCpu = lowCpu, paragraphs = paragraphs, hotwords = hotwords.trim())

    fun choice(installed: Collection<String>, lang: String = this.lang): LangChoice {
        fun usable(l: String) = Languages.packOf(l)?.id in installed
        val fallback = if (usable(lastLang)) lastLang else Languages.DEFAULT
        if (lang == Languages.AUTO) return LangChoice(fallback, Languages.candidates(installed, variants))
        return LangChoice(if (usable(lang)) lang else Languages.DEFAULT)
    }
}

class Settings(context: Context) {
    private val sp = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val _flow = MutableStateFlow(read())
    val flow: StateFlow<Prefs> = _flow
    val value: Prefs get() = _flow.value

    private fun read(): Prefs {
        val d = Prefs()
        return Prefs(
            lang = sp.getString("lang", d.lang)!!,
            lastLang = sp.getString("lastLang", d.lastLang)!!,
            variants = sp.getStringSet("variants", emptySet())!!.associateBy { Languages.spokenKey(it) },
            accurate = sp.getBoolean("accurate", d.accurate),
            lowCpu = sp.getBoolean("lowCpu", d.lowCpu),
            paragraphs = sp.getBoolean("paragraphs", d.paragraphs),
            hotwords = sp.getString("hotwords", d.hotwords)!!,
            keepAudio = sp.getBoolean("keepAudio", d.keepAudio),
            cueWidth = sp.getInt("cueWidth", d.cueWidth),
            tidyCues = sp.getBoolean("tidyCues", d.tidyCues),
            imeAutoStart = sp.getBoolean("imeAutoStart", d.imeAutoStart),
            imeAutoStop = sp.getBoolean("imeAutoStop", d.imeAutoStop),
            captionSize = sp.getInt("captionSize", d.captionSize),
            captionOpacity = sp.getFloat("captionOpacity", d.captionOpacity),
            captionLines = sp.getInt("captionLines", d.captionLines),
            saveCaptions = sp.getBoolean("saveCaptions", d.saveCaptions),
        )
    }

    @Synchronized
    fun update(f: (Prefs) -> Prefs) {
        val p = f(_flow.value)
        _flow.value = p
        sp.edit()
            .putString("lang", p.lang).putString("lastLang", p.lastLang)
            .putStringSet("variants", p.variants.values.toSet())
            .putBoolean("accurate", p.accurate).putBoolean("lowCpu", p.lowCpu)
            .putBoolean("paragraphs", p.paragraphs).putString("hotwords", p.hotwords)
            .putBoolean("keepAudio", p.keepAudio).putInt("cueWidth", p.cueWidth)
            .putBoolean("tidyCues", p.tidyCues).putBoolean("imeAutoStart", p.imeAutoStart)
            .putBoolean("imeAutoStop", p.imeAutoStop).putInt("captionSize", p.captionSize)
            .putFloat("captionOpacity", p.captionOpacity).putInt("captionLines", p.captionLines)
            .putBoolean("saveCaptions", p.saveCaptions)
            .apply()
    }

    fun selectLang(lang: String) = update {
        if (lang == Languages.AUTO) it.copy(lang = lang)
        else it.copy(lang = lang, lastLang = lang, variants = it.variants + (Languages.spokenKey(lang) to lang))
    }

    fun rememberDetected(lang: String) = update { it.copy(lastLang = lang) }
}
