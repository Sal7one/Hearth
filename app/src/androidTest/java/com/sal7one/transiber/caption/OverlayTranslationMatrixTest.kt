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
        val ids = if (quick) listOf("1957") else listOf("1871", "1880", "1957")
        val rows = JSONArray()
        val started = SystemClock.elapsedRealtimeNanos()
        val engine: CancellableTextTranslator
        val hash: String
        when (model) {
            "hy-mt2-q4" -> {
                val spec = TranslationCatalog.find(model)
                val file = LocalTranslationModels(File(root, "translation-models")).file(spec)
                hash = spec.sha256
                engine = LocalTranslationSession.open(file, spec)
            }
            "ct2-small100-int8" -> {
                val spec = checkNotNull(Ct2Catalog.find(model))
                hash = spec.files.single { it.name == "model.bin" }.sha256
                engine = Ct2TranslationSession.open(File(root, "ct2-models/${spec.id}"), spec)
            }
            else -> error("Unknown translation probe")
        }
        val openedMs = (SystemClock.elapsedRealtimeNanos() - started) / 1e6
        try {
            val supported = languages.associateWith(engine::captionDirections)
            // Both native engines also enforce a 20 s per-request deadline.
            runBlocking { withTimeout(if (quick) 420_000L else 1_220_000L) {
                // Keep loading, file verification and an unrelated warm-up out of each timing.
                check(engine.translate("Hello, how are you?", TranslationDirection("en", "es")).isNotBlank())
                for (id in ids) {
                    val texts = fixture.getJSONObject(id)
                    for (source in languages) for (target in languages) {
                        if (source == target) continue
                        val direction = TranslationDirection(source, target)
                        val text = texts.getString(source)
                        require(text.length in 1..300 && direction in supported.getValue(target))
                        val before = SystemClock.elapsedRealtimeNanos()
                        val translation = engine.translate(text, direction)
                        val ms = (SystemClock.elapsedRealtimeNanos() - before) / 1e6
                        check(translation.isNotBlank())
                        rows.put(JSONObject().put("id", id).put("source", source).put("target", target)
                            .put("text", text).put("translation", translation).put("ms", ms))
                    }
                }
            } }
            File(root, "matrix-output.json").writeText(JSONObject().put("token", token)
                .put("device", Build.MODEL).put("model", model).put("quick", quick)
                .put("model_sha256", hash).put("execution", engine.executionInfo)
                .put("open_ms", openedMs).put("rows", rows).toString())
        } finally {
            engine.close()
        }
    }
}
