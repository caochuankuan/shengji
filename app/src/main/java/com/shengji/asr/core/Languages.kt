package com.shengji.asr.core

import java.util.Locale

data class LanguagePack(val id: String, val langs: List<String>, val mb: Int) {
    val file: String get() = "$id.tzf"
    val title: String get() = langs.map { Languages.baseName(it) }.distinct().joinToString("、")
}

object Languages {
    const val AUTO = "auto"
    const val DEFAULT = "zh-Hans"
    const val BUNDLED = "zh"

    private fun p(id: String, mb: Int, langs: String) = LanguagePack(id, langs.split(' '), mb)

    val packs = listOf(
        p("zh", 36, "zh-Hans zh-Hant"),
        p("yue", 38, "yue"),
        p("en-ru-uk", 32, "en ru uk"),
        p("ja", 37, "ja ja-Hira ja-Kana"),
        p("ko", 36, "ko"),
        p("fr-de", 31, "fr de"),
        p("en-es-it-pt", 31, "es it pt"),
        p("th-lo", 35, "th lo"),
        p("vi", 35, "vi"),
        p("id-ms", 30, "id ms"),
        p("ar", 30, "ar ar-EG ar-Levantine ar-Gulf ar-IQ ar-MA ar-DZ ar-TN ar-LY ar-SD ar-YE ar-MR"),
        p("tr-az", 30, "tr az"),
        p("hi-mr-ur", 30, "hi hi-Deva mr mr-Deva ur"),
        p("nl-sv-no-da-is-af", 37, "nl sv no-Bokmål no-Nynorsk da is af"),
        p("pl-cs-sk", 30, "pl cs sk"),
        p("hu-fi-et", 36, "hu fi et"),
        p("ro-sq", 35, "ro sq"),
        p("el", 34, "el"),
        p("bg-sr-hr-bs-sl-mk", 35, "bg sr sr_latn hr bs sl mk"),
        p("lt-lv", 35, "lt lv"),
        p("be", 35, "be"),
        p("he", 36, "he"),
        p("fa", 34, "fa"),
        p("ku", 35, "ku-Kurmanji ku-Sorani"),
        p("kk-ky", 36, "kk ky"),
        p("uz", 33, "uz-Latn uz-Latin-Russian uz-Cyrl"),
        p("tg", 35, "tg"),
        p("tk", 35, "tk"),
        p("tt-ba", 36, "tt ba"),
        p("mn", 35, "mn"),
        p("ka-hy", 35, "ka hy"),
        p("my", 34, "my"),
        p("en-km", 29, "km"),
        p("bn", 34, "bn"),
        p("gu-bn-pa-si-or-as", 37, "gu pa si or as"),
        p("ta-te-kn-ml", 37, "ta te kn ml"),
        p("am", 35, "am"),
    )

    private val byLang = packs.flatMap { pk -> pk.langs.map { it to pk } }.toMap()
    private val byId = packs.associateBy { it.id }

    private val names = mapOf(
        "zh-Hans" to "简体中文", "zh-Hant" to "繁体中文", "yue" to "粤语",
        "ja-Hira" to "日语（平假名）", "ja-Kana" to "日语（片假名）",
        "ar-EG" to "阿拉伯语（埃及）", "ar-Levantine" to "阿拉伯语（黎凡特）", "ar-Gulf" to "阿拉伯语（海湾）",
        "ar-IQ" to "阿拉伯语（伊拉克）", "ar-MA" to "阿拉伯语（摩洛哥）", "ar-DZ" to "阿拉伯语（阿尔及利亚）",
        "ar-TN" to "阿拉伯语（突尼斯）", "ar-LY" to "阿拉伯语（利比亚）", "ar-SD" to "阿拉伯语（苏丹）",
        "ar-YE" to "阿拉伯语（也门）", "ar-MR" to "阿拉伯语（毛里塔尼亚）",
        "hi-Deva" to "印地语（纯天城文）", "mr-Deva" to "马拉地语（纯天城文）",
        "no-Bokmål" to "书面挪威语", "no-Nynorsk" to "新挪威语",
        "sr" to "塞尔维亚语（西里尔）", "sr_latn" to "塞尔维亚语（拉丁）",
        "ku-Kurmanji" to "库尔德语（库尔曼吉）", "ku-Sorani" to "库尔德语（索拉尼）",
        "uz-Latn" to "乌兹别克语（拉丁）", "uz-Latin-Russian" to "乌兹别克语（混合）", "uz-Cyrl" to "乌兹别克语（西里尔）",
    )

    fun base(code: String) = code.split('-', '_')[0].lowercase()

    fun packOf(code: String): LanguagePack? = byLang[code]
    fun pack(id: String): LanguagePack? = byId[id]

    fun baseName(code: String): String {
        val b = base(code)
        return when (b) {
            "zh" -> "中文"
            "yue" -> "粤语"
            "ku" -> "库尔德语"
            else -> Locale.forLanguageTag(b).getDisplayLanguage(Locale.SIMPLIFIED_CHINESE).ifEmpty { b }
        }
    }

    fun name(code: String): String = when (code) {
        AUTO -> "自动识别语言"
        else -> names[code] ?: baseName(code)
    }

    /** Grouping key for auto-detect: spelling variants of one spoken language share a key. */
    fun spokenKey(code: String) = if (base(code) == "ku") code else base(code)

    /** One candidate per spoken language among installed packs, preferring the user's chosen variant. */
    fun candidates(installed: Collection<String>, preferred: Map<String, String>): List<String> {
        val out = LinkedHashMap<String, String>()
        for (pk in packs) if (pk.id in installed) for (l in pk.langs) {
            val k = spokenKey(l)
            if (k !in out) out[k] = preferred[k]?.takeIf { it in pk.langs } ?: l
        }
        return out.values.toList()
    }

    /** Maps a code returned by tinylid back to a candidate. */
    fun resolve(detected: String, candidates: List<String>): String? =
        candidates.firstOrNull { it.equals(detected, true) }
            ?: candidates.firstOrNull { spokenKey(it).equals(spokenKey(detected), true) }
            ?: candidates.firstOrNull { base(it) == base(detected) }
}
