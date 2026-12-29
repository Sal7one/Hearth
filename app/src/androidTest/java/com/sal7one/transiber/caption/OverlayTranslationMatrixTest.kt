package com.sal7one.transiber.caption

import android.os.Build
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.sal7one.common_jni.CommonJni
import com.sal7one.common_jni.speech.TranslationDirection
import com.sal7one.common_jni.translation.CancellableTextTranslator
import com.sal7one.common_jni.translation.Ct2Catalog
import com.sal7one.common_jni.translation.Ct2TranslationSession
import com.sal7one.common_jni.translation.LocalTranslationSession
import com.sal7one.common_jni.translation.TranslationCatalog
import com.sal7one.common_jni.translation.TranslationLanguages
import com.sal7one.transiber.translation.LocalTranslationModels
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Opt-in translation-only probe. See scripts/speech/overlay/translation_matrix.py. */
@RunWith(AndroidJUnit4::class)
class OverlayTranslationMatrixTest {
    private val warmupTexts = mapOf(
        "en" to "Hello, how are you?",
        "es" to "Hola, ¿cómo estás?",
        "ru" to "Привет, как дела?",
        "ar" to "مرحبا، كيف حالك؟",
        "zh" to "你好，你好吗？",
        "ja" to "こんにちは、お元気ですか？",
    )

    private fun parseDirections(raw: String): List<TranslationDirection> {
        val parsed = mutableListOf<TranslationDirection>()
        for (token in raw.split(',').map(String::trim).filter(String::isNotEmpty)) {
            val parts = if ("->" in token) token.split("->", limit = 2) else token.split(":", limit = 2)
            require(parts.size == 2) { "Invalid matrix direction: $token" }
            val source = parts[0].trim()
            val target = parts[1].trim()
            require(TranslationLanguages.isExplicitCode(source) && TranslationLanguages.isExplicitCode(target)) {
                "Non-explicit matrix direction: $source->$target"
            }
            require(source != target) { "Self-translation matrix direction is invalid: $source->$target" }
            val direction = TranslationDirection(source, target)
            require(direction !in parsed) { "Duplicate matrix direction: $source->$target" }
            parsed += direction
        }
        require(parsed.isNotEmpty()) { "matrixDirections must contain at least one direction" }
        return parsed
    }

    @Test fun fiveLanguages() {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue(args.getString("overlayMatrix") == "true")
        val token = checkNotNull(args.getString("token")).also { require(it.isNotBlank()) }
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        check(app.packageName == "com.sal7one.transiber.debug")
        CommonJni.init(app)
        val root = File(app.filesDir, "overlay-replay")
        val fixture = JSONObject(File(root, "matrix-input.json").readText())
        val languages = listOf("en", "es", "ru", "ar", "zh")
        val model = args.getString("matrixModel") ?: "ct2-small100-int8"
        val quick = args.getString("matrixQuick") == "true"
        val requestedDirections = args.getString("matrixDirections")?.takeIf { it.isNotBlank() }
        val ids = if (quick) listOf("1957") else listOf("1871", "1880", "1957")
        val rows = JSONArray()
        val started = SystemClock.elapsedRealtimeNanos()
        val engine: CancellableTextTranslator
        val hash: String
        val ct2Spec = Ct2Catalog.find(model)
        if (ct2Spec != null) {
            hash = ct2Spec.files.single { it.name == "model.bin" }.sha256
            engine = Ct2TranslationSession.open(File(root, "ct2-models/${ct2Spec.id}"), ct2Spec)
        } else {
            val ggufSpec = TranslationCatalog.models.firstOrNull { it.id == model }
                ?: error("Unknown translation probe: $model")
            val file = LocalTranslationModels(File(root, "translation-models")).file(ggufSpec)
            hash = ggufSpec.sha256
            engine = LocalTranslationSession.open(file, ggufSpec)
        }
        val coldOpenMs = (SystemClock.elapsedRealtimeNanos() - started) / 1e6
        try {
            val supportedDirections = languages.flatMap { target -> engine.captionDirections(target) }.toSet()
            val directions = if (requestedDirections != null) {
                parseDirections(requestedDirections).onEach { direction ->
                    require(direction in supportedDirections) {
                        "Advertised direction ${direction.source}->${direction.target} is unsupported by $model"
                    }
                }
            } else {
                buildList {
                    for (source in languages) for (target in languages) {
                        if (source == target) continue
                        val direction = TranslationDirection(source, target)
                        if (direction in supportedDirections) add(direction)
                    }
                }
            }
            require(directions.isNotEmpty()) { "$model advertises no supported directions in $languages" }
            // Verify every advertised direction has non-blank source & target fixtures before timing.
            for (id in ids) {
                require(fixture.has(id)) { "Missing fixture sentence: $id" }
                val texts = fixture.getJSONObject(id)
                for (direction in directions) {
                    val srcText = texts.optString(direction.source, "")
                    val tgtText = texts.optString(direction.target, "")
                    require(srcText.isNotBlank() && srcText.length in 1..300) {
                        "Missing or invalid source fixture for $id (${direction.source})"
                    }
                    require(tgtText.isNotBlank()) {
                        "Missing target reference fixture for $id (${direction.target})"
                    }
                }
            }
            val warmupDirection = directions.first()
            val warmupText = requireNotNull(warmupTexts[warmupDirection.source]) {
                "Missing warmup text for supported source language: ${warmupDirection.source}"
            }
            var warmupMs = 0.0
            // Both native engines also enforce a 20 s per-request deadline.
            runBlocking { withTimeout(if (quick) 420_000L else 1_220_000L) {
                // Warm up on a verified supported explicit direction, separate from cold open and timed rows.
                val warmupStart = SystemClock.elapsedRealtimeNanos()
                check(engine.translate(warmupText, warmupDirection).isNotBlank())
                warmupMs = (SystemClock.elapsedRealtimeNanos() - warmupStart) / 1e6
                for (id in ids) {
                    val texts = fixture.getJSONObject(id)
                    for (direction in directions) {
                        val text = texts.getString(direction.source)
                        val before = SystemClock.elapsedRealtimeNanos()
                        val translation = engine.translate(text, direction)
                        val ms = (SystemClock.elapsedRealtimeNanos() - before) / 1e6
                        check(translation.isNotBlank()) {
                            "Empty translation for $model on $id (${direction.source}->${direction.target})"
                        }
                        rows.put(JSONObject().put("id", id)
                            .put("source", direction.source).put("target", direction.target)
                            .put("text", text).put("translation", translation).put("ms", ms))
                    }
                }
            } }
            val directionsJson = JSONArray().apply {
                directions.forEach { d -> put(JSONObject().put("source", d.source).put("target", d.target)) }
            }
            val warmupJson = JSONObject()
                .put("source", warmupDirection.source)
                .put("target", warmupDirection.target)
                .put("text", warmupText)
                .put("ms", warmupMs)
            File(root, "matrix-output.json").writeText(JSONObject().put("token", token)
                .put("device", Build.MODEL).put("model", model).put("quick", quick)
                .put("model_sha256", hash).put("execution", engine.executionInfo)
                .put("open_ms", coldOpenMs).put("cold_open_ms", coldOpenMs)
                .put("warmup_ms", warmupMs).put("warmup", warmupJson)
                .put("directions", directionsJson).put("rows", rows).toString())
        } finally {
            engine.close()
        }
    }
}
