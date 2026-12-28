package com.sal7one.transiber.settings

import com.sal7one.transiber.models.SpeechArtifact
import com.sal7one.transiber.models.SpeechArtifactKind
import com.sal7one.transiber.models.SpeechArtifactCatalog
import org.junit.Assert.*
import org.junit.Test

class SpeechBrowserPresentationTest {
    @Test fun livePartialHintsDescribeTheHearthAdapterRatherThanThePublisherName() {
        val groups = SpeechArtifactCatalog.all.groupBy { it.family }
        listOf("vosk", "nemotron", "tinyasr").forEach { family ->
            assertTrue(groups.getValue(family).all { speechDecodeMode(it) == SpeechDecodeMode.STREAMING_PARTIALS })
        }
        assertTrue(groups.getValue("voxtral-realtime").all { speechDecodeMode(it) == SpeechDecodeMode.WINDOWED_PARTIALS && it.supportedAbis == setOf("arm64-v8a") })
        assertTrue(groups.getValue("whisper").all { speechDecodeMode(it) == SpeechDecodeMode.WINDOWED_PARTIALS })
        listOf("moonshine", "qwen3-asr", "omnilingual", "phonon", "transcribepsy", "cohere", "funasr-mlt", "parakeet").forEach { family ->
            assertTrue(groups.getValue(family).all { speechDecodeMode(it) == SpeechDecodeMode.UTTERANCE_FINALS })
        }
    }
    @Test fun parakeetShowsTwoEnglishModelsAndCohereNanoKeepsItsCurrentPrecision() {
        val catalog = SpeechArtifactCatalog.all
        val parakeet = speechCheckpointGroups(catalog, "parakeet", "en", "NVIDIA", false, emptySet())
        assertEquals(2, parakeet.size)
        assertTrue(parakeet.all { it.single().languages == setOf("en") })
        assertTrue(speechCheckpointGroups(catalog, "parakeet", "es", "", false, emptySet()).isEmpty())
        val nano = speechCheckpointGroups(catalog, "cohere-v2", "es", "nano", false, emptySet())
            .single { it.size == 2 }
        assertEquals(setOf("Cohere Transcribe 2 Nano"), nano.map(::speechCheckpointTitle).toSet())
        val q4 = nano.single { it.quant == "Q4_K_M" }
        val q8 = nano.single { it.quant == "Q8_0" }
        assertEquals(q4, preferredSpeechVariant(nano, emptySet(), ""))
        assertEquals(q4, preferredSpeechVariant(nano, setOf(q4.id, q8.id), q4.id))
        assertEquals(q8, preferredSpeechVariant(nano, setOf(q4.id, q8.id), q8.id))
        assertEquals(q8, preferredSpeechVariant(nano, setOf(q4.id), q4.id, "Q8"))
    }

    @Test fun tinyAsrChinesePackAppearsForTheLanguageAndBothWritingSystems() {
        listOf("zh", "zh-hans", "zh-hant").forEach { language ->
            val groups = speechCheckpointGroups(SpeechArtifactCatalog.all, "tinyasr", language, "", false, emptySet())
            assertEquals("tinyasr-zh", groups.single().single().id)
        }
    }
    private fun artifact(id: String, checkpoint: String = "tiny", bytes: Long = 100,
        languages: Set<String> = setOf("en", "ar"), release: String? = "2022-09-21", artifactDate: String? = "2024-10-01") =
        SpeechArtifact(id, "whisper", checkpoint, "Q5_1", "Whisper $checkpoint", SpeechArtifactKind.WHISPER,
            "https://example.com/$id.bin", bytes, "a".repeat(64), "fixed", release, artifactDate,
            languages, "MIT", "https://example.com", installedBytes = bytes)

    @Test fun precisionVariantsShareOneCardAndInstalledFilterContainsOnlyInstalledPrecisions() {
        val models = listOf(artifact("tiny-q5"), artifact("tiny-q8", bytes = 200), artifact("english", "tiny.en", languages = setOf("en")))
        assertEquals(2, speechCheckpointGroups(models, "", "", "", false, emptySet()).size)
        val groups = speechCheckpointGroups(models, "whisper", "ar", "tiny", true, setOf("tiny-q8"))
        assertEquals(1, groups.size)
        assertEquals(setOf("tiny-q8"), groups.single().map { it.id }.toSet())
        assertTrue(speechCheckpointGroups(models, "vosk", "", "", false, emptySet()).isEmpty())
    }

    @Test fun currentAndInstalledPrecisionTakePriorityOverSmallestDownload() {
        val small = artifact("small", bytes = 100)
        val installed = artifact("installed", bytes = 200)
        val current = artifact("current", bytes = 300)
        val variants = listOf(small, installed, current)
        assertEquals(current, preferredSpeechVariant(variants, setOf("installed"), "current"))
        assertEquals(installed, preferredSpeechVariant(variants, setOf("installed"), ""))
        assertEquals(small, preferredSpeechVariant(variants, emptySet(), ""))
    }

    @Test fun installedCardsSortFirstAndDatedArtifactsAreNotLostBehindOlderReleases() {
        val old = artifact("old", "old", release = "2022-09-21")
        val recent = artifact("recent", "recent", release = null, artifactDate = "2026-10-14")
        assertEquals("recent", speechCheckpointGroups(listOf(old, recent), "", "", "", false, emptySet()).first().single().id)
        assertEquals("old", speechCheckpointGroups(listOf(old, recent), "", "", "", false, setOf("old")).first().single().id)
        assertEquals("Whisper Tiny", speechCheckpointTitle(artifact("test", "tiny.en")))
    }

    @Test fun multiwordLanguageAndPrecisionSearchKeepsEveryPrecisionOnTheMatchingCard() {
        val small = artifact("tiny-q5", bytes = 100)
        val larger = small.copy(id = "tiny-q8", quant = "Q8_0", bytes = 200)
        val english = artifact("english", checkpoint = "tiny.en", languages = setOf("en"))
        val groups = speechCheckpointGroups(listOf(small, larger, english), "", "", "Arabic whisper q8", false, emptySet())
        assertEquals(listOf(listOf(small, larger)), groups)
        assertEquals(larger, preferredSpeechVariant(groups.single(), emptySet(), "", "q8"))
        assertEquals(1, speechCheckpointGroups(listOf(small, english), "", "", "English only", false, emptySet()).size)
        assertTrue(speechCheckpointGroups(listOf(english), "", "", "العربية", false, emptySet()).isEmpty())
        assertTrue(speechCheckpointGroups(listOf(small, larger), "", "", "q8", true, setOf(small.id)).isEmpty())
        assertEquals(1, speechCheckpointGroups(listOf(small, larger), "", "", "q8", true, setOf(larger.id)).size)
        assertFalse(speechArtifactMatches(small, "q8"))
        val installedGroup = speechCheckpointGroups(listOf(small, larger), "", "", "", true, setOf(small.id)).single()
        assertFalse(installedGroup.any { it.id == larger.id })
        assertEquals(small, preferredSpeechVariant(installedGroup, setOf(small.id), ""))
    }
}
