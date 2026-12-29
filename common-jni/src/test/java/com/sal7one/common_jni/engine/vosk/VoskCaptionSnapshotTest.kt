package com.sal7one.common_jni.engine.vosk

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class VoskCaptionSnapshotTest {
    @Test fun keepsRepeatedUtterancesSeparateFromTheNewDraft() {
        val snapshot = parseVoskCaptions("""{"finals":[" sí ","sí","  ","مرحبا"],"partial":" 你好 "}""")
        assertEquals(listOf("sí", "sí", "مرحبا"), snapshot.finals)
        assertEquals("你好", snapshot.partial)
        assertEquals(VoskCaptionSnapshot(emptyList(), ""), parseVoskCaptions("""{"finals":[],"partial":""}"""))
    }

    @Test fun malformedSnapshotsFailInsteadOfPublishingEmptySpeech() {
        for (json in listOf("{}", """{"finals":[4],"partial":""}""", """{"finals":[],"partial":false}""")) {
            assertThrows(IllegalArgumentException::class.java) { parseVoskCaptions(json) }
        }
    }
}
