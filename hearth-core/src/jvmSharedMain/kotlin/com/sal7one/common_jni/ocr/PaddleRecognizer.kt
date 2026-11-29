package com.sal7one.common_jni.ocr

import java.io.File
import java.util.concurrent.atomic.AtomicLong
import com.sal7one.hearth.core.vision.OcrRegion

data class OcrLine(
    val x: Int, val y: Int, val width: Int, val height: Int,
    val text: String, val confidence: Float, val region: OcrRegion? = null,
)

/** The host loads its platform library before opening the shared JNI recognizer. */
class PaddleRecognizer(detector: File, recognizer: File, private val dictionary: List<String>) : AutoCloseable {
    private val handle = AtomicLong(PaddleNative.create(detector.absolutePath.toByteArray(Charsets.UTF_8), recognizer.absolutePath.toByteArray(Charsets.UTF_8), dictionary.size))
    @Synchronized fun recognize(pixels: IntArray, width: Int, height: Int, maxSide: Int): List<OcrLine> {
        val id = handle.get(); check(id != 0L) { "OCR model is closed" }
        require(width in 1..2048 && height in 1..2048 && pixels.size == width * height)
        return PaddleNative.recognize(id, pixels, width, height, maxSide).map { row ->
            check(row.size >= 5 && row.drop(5).all { it in dictionary.indices }) { "OCR returned invalid dictionary indices" }
            OcrLine(row[0],row[1],row[2],row[3],row.drop(5).joinToString("") { dictionary[it] }.trim(),row[4]/10000f)
        }.filter { it.text.isNotBlank() }
    }
    fun cancel() { handle.get().takeIf { it != 0L }?.let(PaddleNative::cancel) }
    override fun close() { handle.getAndSet(0).takeIf { it != 0L }?.let(PaddleNative::destroy) }
}
object PaddleNative {
    external fun create(detector: ByteArray, recognizer: ByteArray, classes: Int): Long
    external fun recognize(handle: Long, pixels: IntArray, width: Int, height: Int, maxSide: Int): Array<IntArray>
    external fun cancel(handle: Long)
    external fun destroy(handle: Long)
}
