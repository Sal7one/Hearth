package com.sal7one.hearth.bench

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** Optional integration check. Only read publisher archives supplied by the developer. */
class BenchPackagesTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun verifiedArchivesResolveEveryEngineInput() {
        val sources = System.getenv("HEARTH_BENCH_ARCHIVES")?.let(::File)
        assumeTrue("Set HEARTH_BENCH_ARCHIVES to a directory of pinned speech archives", sources != null)
        val archives = BenchArchives(temp.newFolder())
        val selected = Models.all.filter { it.archive != null && File(sources, it.archive!!.name).isFile }
        assertTrue("No recognized speech archives", selected.isNotEmpty())
        for (model in selected) {
            val source = File(sources, model.archive!!.name)
            runBlocking { archives.prepare(model, source) }
            val paths = archives.paths(model)
            val expected = when {
                model.id in setOf("phonon-2", "phonon-2.5") -> setOf("model", "encoder", "decoder", "frontend")
                model.id in setOf("moonshine-tiny-en-v2", "moonshine-base-en-v2") -> setOf("model", "encoder", "decoder")
                model.id == "omnilingual-ctc-300m-v2-int8" -> setOf("model", "tokenizer")
                model.id == "qwen3-asr-0.6b" -> setOf("encoder", "decoder", "frontend", "tokenizer")
                model.id == "vosk-small-en-us-0.15" || model.ct2 != null -> setOf("model")
                else -> error("Specify engine inputs for ${model.id}")
            }
            assertEquals(model.id, expected, paths.keys)
            paths.forEach { (role, input) ->
                if (model.kind == Kind.VOSK || model.ct2 != null || model.id == "qwen3-asr-0.6b" && role == "tokenizer") {
                    assertTrue(input.name, input.isDirectory)
                } else {
                    assertTrue(input.name, input.isFile && input.length() > 0)
                }
            }
            runBlocking { archives.prepare(model, source) }
            assertEquals(paths, archives.paths(model))
        }
    }
}
