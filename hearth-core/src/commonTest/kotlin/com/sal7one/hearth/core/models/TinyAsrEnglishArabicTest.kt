package com.sal7one.hearth.core.models

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class TinyAsrEnglishArabicTest {
    @Test fun pairUsesTheCatalogPacksAndPreservesArabicDialectSelection() {
        val pair = TinyAsrEnglishArabic
        assertEquals(listOf("en-es-it-pt.tzf.gz", "ar.tzf.gz"), pair.packs.map { it.model.filename })
        assertEquals(pair.english, pair.forLanguage("en"))
        assertEquals(pair.arabic, pair.forLanguage("ar"))
        assertEquals(pair.arabic, pair.forLanguage("AR-Gulf"))
        pair.arabic.languages.forEach { assertEquals(pair.arabic, pair.forLanguage(it)) }
    }

    @Test fun neverSubstituteAnotherLanguageWhenSwitchingPacks() {
        for (tag in listOf("", "auto", "ar-unknown", "es", "zh")) {
            assertNull(TinyAsrEnglishArabic.forLanguage(tag))
        }
    }
}
