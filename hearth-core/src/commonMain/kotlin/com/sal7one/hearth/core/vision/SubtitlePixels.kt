package com.sal7one.hearth.core.vision

import kotlin.math.abs

/** Bounded reference pixels for one OCR box, without holding its source frame. */
class SubtitlePixels(private val bounds: OcrRect, read: (Int, Int) -> Int) {
    private val columns = bounds.width.coerceIn(1, 48)
    private val rows = bounds.height.coerceIn(1, 16)
    private val reference = IntArray(columns * rows) { readPixel(read, it) }

    private fun readPixel(read: (Int, Int) -> Int, index: Int): Int =
        read(bounds.x + index % columns * bounds.width / columns, bounds.y + index / columns * bounds.height / rows)

    fun matches(read: (Int, Int) -> Int): Boolean {
        var changed = 0
        var bright = 0
        var dark = 0
        var brightChanges = 0
        var darkChanges = 0
        for (index in reference.indices) {
            val before = reference[index]
            val after = readPixel(read, index)
            val delta = abs((before shr 16 and 255) - (after shr 16 and 255)) +
                abs((before shr 8 and 255) - (after shr 8 and 255)) + abs((before and 255) - (after and 255))
            if (delta > 75) changed++
            val wasBright = isBright(before)
            val wasDark = isDark(before)
            if (wasBright) bright++
            if (wasDark) dark++
            if (wasBright != isBright(after)) brightChanges++
            if (wasDark != isDark(after)) darkChanges++
        }
        if (changed < maxOf(1, reference.size / 8)) return true
        // Keep steady black or white letters over a moving midtone background.
        fun matchesInk(count: Int, differences: Int) = count in maxOf(12, reference.size / 12)..reference.size / 2 &&
            differences <= maxOf(1, count / 40)
        return matchesInk(bright, brightChanges) || matchesInk(dark, darkChanges)
    }

    private fun isBright(rgb: Int) = (rgb shr 16 and 255) >= 232 && (rgb shr 8 and 255) >= 232 && (rgb and 255) >= 232
    private fun isDark(rgb: Int) = (rgb and 0x00e0e0e0) == 0
}
