package com.sal7one.hearth.core.models

/** The two independently installable packs used by the English + Arabic caption preset. */
object TinyAsrEnglishArabic {
    val english = checkNotNull(TinyAsrCatalog.find("tinyasr-en-es-it-pt"))
    val arabic = checkNotNull(TinyAsrCatalog.find("tinyasr-ar"))
    val packs = listOf(english, arabic)

    /** TinyASR takes one explicit recognition tag. Keep dialects intact for the decoder. */
    fun forLanguage(language: String): TinyAsrPack? = when (language.lowercase()) {
        "en" -> english
        in arabic.languages -> arabic
        else -> null
    }
}
