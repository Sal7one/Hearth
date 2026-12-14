package com.sal7one.transiber.ocr

import com.sal7one.common_jni.ocr.OcrLine
import kotlin.math.abs

/** Paddle detects at a reduced size but always reads the letter crops from the original pixels. */
internal object LiveSubtitleOcr {
    private const val FAST_SIDE = 640
    private const val FULL_SIDE = 960

    fun read(
        pixels: IntArray, width: Int, height: Int,
        current: () -> Boolean,
        recognize: (Int) -> List<OcrLine>,
    ): List<OcrLine> {
        val bands = largeTextBands(pixels, width, height)
        if (bands == 0) return recognize(FULL_SIDE)
        val fast = recognize(FAST_SIDE)
        if (fast.size >= bands && fast.all { it.confidence >= .85f }) return fast
        if (!current()) return emptyList()
        return recognize(FULL_SIDE).ifEmpty { fast }
    }

    // Only opt in for one or two distinct bands with enough stroke height at 640.
    // Small lettering, cluttered scenes and uncertain crops keep the full detector.
    private fun largeTextBands(pixels: IntArray, width: Int, height: Int): Int {
        if (width <= FAST_SIDE || height > width / 2 || height < 32) return 0
        var count = 0
        var start = -1
        var end = -1
        for (y in 0 until height step 2) {
            var changes = 0
            var last = 0
            for (x in 0 until width step 3) {
                val pixel = pixels[y * width + x]
                val luma = (pixel shr 16 and 255) * 3 + (pixel shr 8 and 255) * 6 + (pixel and 255)
                if (x > 0 && abs(luma - last) >= 800 && ++changes == 4) break
                last = luma
            }
            if (changes >= 4) {
                if (start < 0) start = y
                end = y
            }
            if (start >= 0 && (y - end >= 6 || y + 2 >= height)) {
                val span = end - start + 2
                if (span * FAST_SIDE < 14 * width || span * 4 > height * 3 || ++count > 2) return 0
                start = -1
            }
        }
        return count
    }

    /** Assemble visual rows before Arabic logical ordering and before limiting the number of captions. */
    fun rows(lines: List<OcrLine>): List<OcrLine> {
        if (lines.size < 2) return lines
        val result = mutableListOf<OcrLine>()
        val sorted = lines.sortedBy { 2 * it.y + it.height }
        var index = 0
        while (index < sorted.size) {
            val start = index++
            val anchor = sorted[start]
            while (index < sorted.size) {
                val next = sorted[index]
                val small = minOf(anchor.height, next.height)
                if (abs((2 * next.y + next.height) - (2 * anchor.y + anchor.height)) > small * 2 / 3) break
                index++
            }
            val ordered = sorted.subList(start, index).sortedBy { it.x }
            var line = ordered.first()
            for (next in ordered.drop(1)) {
                val gap = next.x - (line.x + line.width)
                val h = minOf(line.height, next.height)
                if (gap in -(h / 3)..h && maxOf(line.height, next.height) <= 2 * h &&
                    line.text.length + next.text.length < 400) {
                    val top = minOf(line.y, next.y)
                    line = OcrLine(line.x, top, maxOf(line.x + line.width, next.x + next.width) - line.x,
                        maxOf(line.y + line.height, next.y + next.height) - top,
                        line.text + " " + next.text, minOf(line.confidence, next.confidence))
                } else {
                    result += line
                    line = next
                }
            }
            result += line
        }
        return result
    }
}
