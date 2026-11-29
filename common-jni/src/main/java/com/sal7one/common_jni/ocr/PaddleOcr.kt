package com.sal7one.common_jni.ocr

import java.io.File

class PaddleOcr(detector: File, recognizer: File, dictionary: List<String>) : OcrEngine {
    init { System.loadLibrary("common_jni") }
    private val native = PaddleRecognizer(detector, recognizer, dictionary)

    override fun recognize(pixels: IntArray, width: Int, height: Int, maxSide: Int) =
        native.recognize(pixels, width, height, maxSide)

    override fun cancel() = native.cancel()
    override fun close() = native.close()
}
