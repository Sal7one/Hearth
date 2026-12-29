package com.sal7one.hearth.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class CaptionTranslationsTest {
    @Test fun exactSourceTextOnlyAndBoundedToOneTimeline() {
        val cache = CaptionTranslations()
        cache.remember("Hello!", "en", "مرحبا")
        assertNull(cache.lookup("hello!", "en"))
        assertNull(cache.lookup("Hello! ", "en"))
        assertNull(cache.lookup("Hello!", "fr"))
        assertEquals("مرحبا", cache.lookup("Hello!", "en"))
        cache.clear()
        assertNull(cache.lookup("Hello!", "en"))
        cache.remember("Hello!", "en", " ")
        assertNull(cache.lookup("Hello!", "en"))
        cache.remember("Hello!", "en", "a".repeat(4097))
        assertNull(cache.lookup("Hello!", "en"))
        cache.remember("x".repeat(2001), "en", "a")
        assertNull(cache.lookup("x".repeat(2001), "en"))
    }

    @Test fun hitsKeepFrequentlyRepeatedLinesResident() {
        val cache = CaptionTranslations()
        repeat(32) { cache.remember("text $it", "en", "output $it") }
        assertEquals("output 0", cache.lookup("text 0", "en"))
        cache.remember("new", "en", "another")
        assertNull(cache.lookup("text 1", "en"))
        assertEquals("output 0", cache.lookup("text 0", "en"))
    }

    @Test fun rememberExistingKeyRefreshesRecencyBeforeEviction() {
        val cache = CaptionTranslations()
        repeat(32) { cache.remember("text $it", "en", "output $it") }
        cache.remember("text 0", "en", "updated 0")
        cache.remember("new", "en", "another")
        assertEquals("updated 0", cache.lookup("text 0", "en"))
        assertNull(cache.lookup("text 1", "en"))
    }
}
