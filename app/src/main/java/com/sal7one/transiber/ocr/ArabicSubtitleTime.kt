package com.sal7one.transiber.ocr

import com.sal7one.common_jni.ocr.OcrLine

/** The Arabic recognizer sometimes omits a Latin clock at the left edge of an RTL line.
 * A small second crop must independently read the full time. Never generate missing digits.
 */
internal object ArabicSubtitleTime {
    private val clock = Regex("[0-9]{1,2}:[0-5][0-9]")

    fun recover(
        line: OcrLine, pixels: IntArray, width: Int, current: () -> Boolean,
        recognize: (IntArray, Int, Int) -> List<OcrLine>,
    ): OcrLine {
        val h = line.height
        if (h !in 24..200 || line.width < 3 * h || line.text.any { it.isDigit() || it == ':' } ||
            line.text.none { it in 'ء'..'ي' }) return line
        if (width <= 0 || line.x !in 0..width - line.width || line.y !in 0..pixels.size / width - h) return line
        val offset = line.y * width + line.x
        // Look for four or five separated glyphs including a narrow, two-dot colon.
        // Restrict the extra pass to light subtitles on a darker background.
        var glyphs = 0
        var glyphStart = 0
        var dots = 0
        var previous = -1
        val gap = h / 5
        for (x in 0 until minOf(4 * h, line.width)) {
            var hits = 0
            var last = -1
            var parts = 0
            for (y in 0 until h) {
                val rgb = pixels[offset + y * width + x]
                if ((rgb shr 16 and 255) < 172 || (rgb shr 8 and 255) < 172 || (rgb and 255) < 172) continue
                if (last < 0 || y - last > h / 12) parts++
                last = y
                hits++
            }
            if (hits < 2) continue
            if (previous >= 0 && x - previous > gap) {
                if (glyphs !in 4..5 || (dots and (1 shl (glyphs - 2))) == 0 || !current()) return line
                val cropWidth = (x + previous + 1) / 2
                val crop = IntArray(cropWidth * h)
                for (y in 0 until h) {
                    val from = offset + y * width
                    pixels.copyInto(crop, y * cropWidth, from, from + cropWidth)
                }
                val candidate = recognize(crop, cropWidth, h).singleOrNull() ?: return line
                if (candidate.confidence !in .95f..1f || !clock.matches(candidate.text) ||
                    candidate.text.length != glyphs || !current()) return line
                // Still in visual order. OcrText.logical restores the complete RTL line once.
                return line.copy(text = candidate.text + " " + line.text,
                    confidence = minOf(line.confidence, candidate.confidence))
            }
            if (previous < 0 || x - previous > 2) {
                glyphStart = x
                if (++glyphs > 5) return line
            }
            if (glyphs in 2..3) {
                val bit = 1 shl glyphs
                if (x - glyphStart >= gap) dots = dots and bit.inv()
                else if (parts == 2 && hits * 3 < h) dots = dots or bit
            }
            previous = x
        }
        return line
    }
}
